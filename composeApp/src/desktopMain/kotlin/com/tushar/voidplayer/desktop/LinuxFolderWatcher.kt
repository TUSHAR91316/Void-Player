package com.tushar.voidplayer.desktop

import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Watches monitored music directories using [WatchService] (inotify on Linux) with
 * debounced callbacks and a watch-count cap so large trees never exhaust system limits.
 */
internal class LinuxFolderWatcher(
    private val maxWatches: Int = 1024,
    private val debounceMs: Long = 500L
) : AutoCloseable {

    private val running = AtomicBoolean(false)
    private var watchService: WatchService? = null
    private val executor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "VoidPlayer-FolderWatcher").apply { isDaemon = true }
    }
    private var pendingTrigger: ScheduledFuture<*>? = null

    fun start(folders: List<String>, onChanged: () -> Unit): Boolean {
        if (!running.compareAndSet(false, true)) return false
        return try {
            val service = FileSystems.getDefault().newWatchService()
            watchService = service
            var count = 0
            folders.forEach { folder ->
                count = registerRecursive(File(folder), service, count)
            }
            executor.let { } // keep debounce scheduler free for callbacks
            Thread({ pollLoop(service, count, onChanged) }, "VoidPlayer-WatchPoll").apply {
                isDaemon = true
                start()
            }
            true
        } catch (_: Throwable) {
            running.set(false)
            runCatching { watchService?.close() }
            watchService = null
            executor.shutdownNow()
            false
        }
    }

    private fun registerRecursive(dir: File, service: WatchService, currentCount: Int): Int {
        if (currentCount >= maxWatches || !dir.exists() || !dir.isDirectory) return currentCount
        if (dir.name.startsWith(".") || File(dir, ".nomedia").exists()) return currentCount

        var count = currentCount
        val registered = runCatching {
            dir.toPath().register(
                service,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_DELETE,
                StandardWatchEventKinds.ENTRY_MODIFY
            )
        }.isSuccess
        if (!registered) return count
        count++

        val children = dir.listFiles() ?: return count
        for (child in children) {
            if (count >= maxWatches) break
            if (child.isDirectory) {
                count = registerRecursive(child, service, count)
            }
        }
        return count
    }

    private fun pollLoop(service: WatchService, startCount: Int, onChanged: () -> Unit) {
        var count = startCount
        while (running.get()) {
            val key: WatchKey = try {
                service.take()
            } catch (_: Throwable) {
                break
            }
            val events = key.pollEvents()
            // Watch new folders too, or files still being copied into them are missed.
            events.filter { it.kind() == StandardWatchEventKinds.ENTRY_CREATE }.forEach { event ->
                val base = key.watchable() as? Path ?: return@forEach
                val rel = event.context() as? Path ?: return@forEach
                count = registerRecursive(base.resolve(rel).toFile(), service, count)
            }
            // Events that overflowed were lost, so they need a scan as well.
            val hasEvents = events.isNotEmpty()
            key.reset()
            if (hasEvents) {
                pendingTrigger?.cancel(false)
                pendingTrigger = executor.schedule(
                    { if (running.get()) runCatching { onChanged() } },
                    debounceMs,
                    TimeUnit.MILLISECONDS
                )
            }
        }
    }

    override fun close() {
        running.set(false)
        pendingTrigger?.cancel(false)
        runCatching { watchService?.close() }
        executor.shutdownNow()
    }
}
