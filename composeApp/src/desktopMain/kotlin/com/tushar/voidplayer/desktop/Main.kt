package com.tushar.voidplayer.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.tushar.voidplayer.App
import com.tushar.voidplayer.M3uImportData
import com.tushar.voidplayer.data.JaudioTaggerCodec
import com.tushar.voidplayer.data.LibraryStore
import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.ui.DesktopBackDispatcher
import com.tushar.voidplayer.ui.theme.VoidTheme
import com.tushar.voidplayer.ui.theme.VoidThemeMode
import com.tushar.voidplayer.utils.LrclibApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.Dimension
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

fun main(args: Array<String>) {
    configureHiDpiScale()
    installCrashLogger()
    LrclibApi.appVersion = DesktopBuildInfo.version

    val repository = LinuxSongRepository()
    VoidTheme.mode = VoidThemeMode.fromKey(repository.uiTheme())
    val player = VlcAudioPlayer()
    val libraryStore = LibraryStore(repository)

    val initialFiles = args.mapNotNull { arg ->
        val f = File(arg)
        if (f.exists() && f.isFile) f.absolutePath else null
    }

    var raiseWindowAction: (() -> Unit)? = null

    val mpris = LinuxMprisService(
        player = player,
        onRaiseWindow = { raiseWindowAction?.invoke() },
        onQuit = {
            player.cleanUp()
            System.exit(0)
        },
        onOpenFiles = { paths ->
            openExternalFiles(paths, player, libraryStore)
        }
    )

    if (initialFiles.isNotEmpty() && mpris.tryForwardToRunningInstance(initialFiles)) {
        return
    }
    mpris.start()

    if (initialFiles.isNotEmpty()) {
        openExternalFiles(initialFiles, player, libraryStore)
    }

    application {
        val windowState = rememberWindowState(width = 480.dp, height = 900.dp)
        val pickedFolderUri = remember { mutableStateOf<String?>(null) }
        val libraryPermissionGranted = remember { mutableStateOf(true) }
        val importedM3u = remember { mutableStateOf<M3uImportData?>(null) }
        val ioScope = remember { CoroutineScope(Dispatchers.IO) }
        val listenTogether = remember {
            val db = DesktopSqliteStore(XdgPaths.databaseFile)
            // Reading the file is slow, so the result is kept until the file changes.
            fun contentKey(songId: Long, path: String): String? = db.getContentKey(songId)
                ?: File(path).takeIf { it.isFile }
                    ?.let { com.tushar.voidplayer.sync.crypto.SyncCrypto.computeContentKey(it) }
                    ?.also { db.setContentKey(songId, it) }
            com.tushar.voidplayer.sync.session.ListenTogetherManager(
                player = player,
                deviceNameDefault = runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrDefault("Linux Desktop"),
                platformName = "linux",
                appVersion = DesktopBuildInfo.version,
                syncDataDir = File(XdgPaths.dataDir, "sync"),
                getContentKey = { song -> contentKey(song.id, song.uri) },
                findLocalTrack = { entry ->
                    db.findSongUriByContentKey(entry.contentKey)?.takeIf { File(it).isFile }
                        ?: db.findSongsByTitle(entry.title).firstOrNull { (id, path) -> contentKey(id, path) == entry.contentKey }?.second
                }
            )
        }

        // Runs at startup and again when the user picks another folder.
        DisposableEffect(pickedFolderUri.value) {
            fun rescan() = ioScope.launch {
                if (repository.rescanAll()) libraryStore.ensureLoaded(pickedFolderUri.value, true, force = true)
            }
            val folders = (repository.monitoredFolders() + listOfNotNull(pickedFolderUri.value))
                .ifEmpty { listOf(XdgPaths.musicDir.absolutePath) }.distinct()
            val watcher = LinuxFolderWatcher()
            watcher.start(folders) { rescan() }
            rescan() // Finds what changed while nothing was watching.
            onDispose { watcher.close() }
        }

        DisposableEffect(Unit) {
            onDispose {
                ioScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
                listenTogether.close()
                mpris.stop()
                player.cleanUp()
            }
        }

        Window(
            onCloseRequest = {
                ioScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
                listenTogether.close()
                mpris.stop()
                player.cleanUp()
                exitApplication()
            },
            title = "Void Player",
            state = windowState,
            onPreviewKeyEvent = { event ->
                if (event.type != KeyEventType.KeyDown) return@Window false
                when {
                    event.key == Key.Escape -> DesktopBackDispatcher.dispatchBack()
                    event.key == Key.Spacebar && !event.isCtrlPressed -> {
                        if (player.isPlaying.value) player.pause() else player.resume()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.DirectionRight -> {
                        player.next()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.DirectionLeft -> {
                        player.previous()
                        true
                    }
                    else -> false
                }
            }
        ) {
            window.minimumSize = Dimension(420, 720)
            raiseWindowAction = {
                java.awt.EventQueue.invokeLater {
                    window.toFront()
                    window.requestFocus()
                }
            }

            App(
                repository = repository,
                player = player,
                listenTogether = listenTogether,
                pickedFolderUri = pickedFolderUri,
                statusMessage = "",
                libraryPermissionGranted = libraryPermissionGranted,
                onPickFolder = {
                    ioScope.launch {
                        val folder = LinuxFilePickers.pickFolder()
                        if (folder != null) {
                            pickedFolderUri.value = folder.absolutePath
                        }
                    }
                },
                onPickM3uImport = {
                    ioScope.launch {
                        val file = LinuxFilePickers.pickOpenFile("Import M3U Playlist", listOf("m3u8", "m3u"))
                        if (file != null) {
                            runCatching { file.readText() }.getOrNull()?.let { content ->
                                importedM3u.value = M3uImportData(file.name, content)
                            }
                        }
                    }
                },
                onExportM3uFile = { suggestedName, contents ->
                    ioScope.launch {
                        val target = LinuxFilePickers.pickSaveFile("Export M3U Playlist", suggestedName)
                        if (target != null) {
                            runCatching { target.writeText(contents) }
                        }
                    }
                },
                importedM3u = importedM3u,
                onConsumeM3uImport = { importedM3u.value = null },
                libraryStore = libraryStore,
                onPickCoverArt = { callback ->
                    ioScope.launch {
                        val img = LinuxFilePickers.pickOpenFile("Choose Album Cover", listOf("png", "jpg", "jpeg", "webp"))
                        val bytes = img?.let { runCatching { it.readBytes() }.getOrNull() }
                        callback(bytes)
                    }
                }
            )
        }
    }
}

private fun openExternalFiles(
    paths: List<String>,
    player: VlcAudioPlayer,
    libraryStore: LibraryStore
) {
    val existingSongs = libraryStore.songs.value.associateBy { it.uri }
    val songs = paths.mapNotNull { path ->
        val file = File(path)
        if (!file.exists() || !file.isFile) return@mapNotNull null
        existingSongs[file.absolutePath] ?: run {
            val meta = JaudioTaggerCodec.readMetadata(file)
            Song(
                id = LinuxSongRepository.stablePathId(file.absolutePath),
                title = meta?.title ?: file.nameWithoutExtension,
                artist = meta?.artist ?: "Unknown Artist",
                album = meta?.album ?: "Unknown Album",
                duration = meta?.durationMs ?: 0L,
                uri = file.absolutePath,
                genre = meta?.genre ?: "",
                bpm = meta?.bpm ?: 0,
                musicalKey = meta?.initialKey ?: "",
                replayGainTrackDb = meta?.replayGainTrackDb,
                replayGainAlbumDb = meta?.replayGainAlbumDb,
                folderPath = file.parentFile?.name.orEmpty()
            )
        }
    }
    if (songs.isNotEmpty()) {
        player.playFromList(songs, songs.first())
    }
}

private fun installCrashLogger() {
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        runCatching {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            XdgPaths.crashLogFile.appendText("\n[${java.time.Instant.now()}] Thread=${thread.name}\n$sw\n")
        }
        previous?.uncaughtException(thread, throwable)
    }
}

private fun configureHiDpiScale() {
    if (!System.getProperty("sun.java2d.uiScale").isNullOrBlank()) return
    val scale = System.getenv("GDK_SCALE")?.trim()?.toDoubleOrNull()
        ?: System.getenv("QT_SCALE_FACTOR")?.trim()?.toDoubleOrNull()
    if (scale != null && scale > 1.0 && scale <= 4.0) {
        System.setProperty("sun.java2d.uiScale", scale.toString())
    }
}
