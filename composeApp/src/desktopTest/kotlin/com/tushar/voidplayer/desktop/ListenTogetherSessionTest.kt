package com.tushar.voidplayer.desktop

import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.sync.net.SyncConnection
import com.tushar.voidplayer.sync.protocol.SyncMessage
import com.tushar.voidplayer.sync.protocol.SyncProtocol
import com.tushar.voidplayer.sync.session.ListenTogetherManager
import com.tushar.voidplayer.sync.session.SyncHandshake
import com.tushar.voidplayer.sync.session.SyncRole
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.io.path.createTempDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** Runs a real host and listener over loopback. Only libVLC is replaced. */
class ListenTogetherSessionTest {

    private val dir = createTempDirectory("void-together").toFile()

    private inner class Device(name: String, onSlice: (Song) -> Unit = {}) {
        val backend = FakeDesktopPlaybackBackend()
        val player = VlcAudioPlayer(backendFactory = { backend }, settingsFile = File(dir, "$name.json"))
        val manager = ListenTogetherManager(
            player = player,
            deviceNameDefault = name,
            platformName = "test",
            appVersion = "test",
            syncDataDir = File(dir, name),
            openTrackSlice = { song, offset, length ->
                onSlice(song)
                val bytes = File(song.uri).readBytes()
                bytes.copyOfRange(offset.toInt(), minOf(bytes.size, offset.toInt() + length))
            },
            bindAddress = InetAddress.getLoopbackAddress()
        )

        fun close() {
            manager.close()
            player.cleanUp()
        }
    }

    private fun waitFor(what: String, seconds: Int = 8, condition: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!condition()) {
            if (System.nanoTime() > end) fail("Timed out waiting for: $what")
            Thread.sleep(20)
        }
    }

    private fun song(id: Long, sizeBytes: Int): Song {
        val file = File(dir, "host-$id.bin").apply { writeBytes(Random(id).nextBytes(sizeBytes)) }
        return Song(id, "Song $id", "Artist", duration = 200_000, uri = file.absolutePath)
    }

    @Test
    fun listenerPlaysTheHostsSongsAndGetsItsOwnQueueBack() {
        val chunksSent = AtomicInteger()
        val host = Device("host") { if (it.id == 1L) chunksSent.incrementAndGet() }
        val listener = Device("listener")
        try {
            val first = song(1, sizeBytes = 40 * 65_536 - 10)
            val second = song(2, sizeBytes = 100_000)
            // More songs than one queue message may hold.
            val rest = (3L..1_500L).map { Song(it, "Song $it", "Artist", duration = 1_000, uri = File(dir, "none-$it").path) }
            host.player.playFromList(listOf(first, second) + rest, first)
            // The same ID as the host's song, but another file.
            val own = Song(1L, "My song", "Me", duration = 100_000, uri = "/mine/1.flac")
            listener.player.playFromList(listOf(own), own)
            waitFor("both devices playing") { host.player.isPlaying.value && listener.player.isPlaying.value }

            host.manager.startHostSession("Host")
            val port = host.manager.hostAddressDisplay.value!!.substringAfterLast(':').toInt()

            // Another device fails three times and is then refused. Others must still be able to join.
            repeat(5) {
                Socket().use { stranger ->
                    stranger.bind(InetSocketAddress("127.0.0.2", 0))
                    stranger.connect(InetSocketAddress("127.0.0.1", port))
                }
                Thread.sleep(100)
            }

            listener.manager.joinSession("127.0.0.1", port)
            waitFor("host approval") { host.manager.pendingHostApproval.value != null }
            val prompt = host.manager.pendingHostApproval.value!!
            waitFor("same number on both screens") { listener.manager.listenerCode.value == prompt.code }
            assertEquals(1, listener.backend.playedUris.size, "nothing may start before approval")
            prompt.approve()

            waitFor("first song on the listener") { listener.backend.playedUris.size == 2 }
            val received = File(listener.backend.playedUris[1].first)
            assertContentEquals(File(first.uri).readBytes(), received.readBytes(), "it starts only with the whole file")
            assertEquals(40, chunksSent.get(), "each part is sent once")
            assertTrue(listener.player.currentSong.value!!.id < 0L, "host IDs must not mean local songs")

            host.player.pause()
            waitFor("pause") { listener.backend.paused && !listener.player.isPlaying.value }
            host.player.resume()
            waitFor("resume") { listener.backend.playedUris.size == 3 && listener.player.isPlaying.value }

            host.player.next()
            waitFor("second song") { listener.player.currentSong.value?.title == "Song 2" && listener.backend.playedUris.size == 4 }
            assertContentEquals(File(second.uri).readBytes(), File(listener.backend.playedUris[3].first).readBytes())

            listener.manager.leaveSession()
            waitFor("own queue back") { listener.player.currentSong.value == own }
            assertEquals(listOf(own), listener.player.currentQueue.value)
            assertEquals(SyncRole.OFF, listener.manager.role.value)
            waitFor("received songs deleted") { File(dir, "listener/cache").listFiles().isNullOrEmpty() }
        } finally {
            listener.close()
            host.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun aDeviceThatStopsReadingDoesNotHoldUpTheOthersOrTheEnd() {
        val chunksSent = AtomicInteger()
        val host = Device("host4") { chunksSent.incrementAndGet() }
        val listener = Device("listener4")
        var stuck: SyncConnection? = null
        try {
            val hostSong = song(1, sizeBytes = 100_000)
            host.player.playFromList(listOf(hostSong), hostSong)
            waitFor("host playing") { host.player.isPlaying.value }
            host.manager.startHostSession("Host")
            val port = host.manager.hostAddressDisplay.value!!.substringAfterLast(':').toInt()

            val conn = SyncConnection.connect("127.0.0.1", port).also { stuck = it }
            thread {
                SyncHandshake.performListenerHandshake(conn, "test", "Stuck", "test") {}
                while (conn.receive() !is SyncMessage.TrackOffer) Unit
                repeat(400) { conn.send(SyncMessage.ChunkRequest(1L, 0L, SyncProtocol.MAX_CHUNK_BYTES)) }
            }
            waitFor("stuck device") { host.manager.pendingHostApproval.value != null }
            host.manager.pendingHostApproval.value!!.approve()
            waitFor("song transfer") { chunksSent.get() > 0 }
            var before = -1
            while (before != chunksSent.get()) {
                before = chunksSent.get()
                Thread.sleep(500)
            }
            assertTrue(before < 400, "the host must be waiting for the device")

            listener.manager.joinSession("127.0.0.1", port)
            waitFor("request") { host.manager.pendingHostApproval.value != null }
            host.manager.pendingHostApproval.value!!.approve()
            waitFor("following") { listener.player.isPlaying.value }
            host.player.pause()
            waitFor("pause") { !listener.player.isPlaying.value }
            assertEquals(setOf("Stuck", "listener4"), host.manager.connectedDevices.value.map { it.deviceName }.toSet())

            val end = thread { host.manager.stopSession() }
            end.join(2_000)
            assertFalse(end.isAlive, "stopping must not wait for the device")
        } finally {
            stuck?.close()
            listener.close()
            host.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun devicesThatJoinTogetherAreApprovedOneByOne() {
        val host = Device("host2")
        val listeners = listOf(Device("anna"), Device("ben"))
        try {
            host.manager.startHostSession("Host")
            val port = host.manager.hostAddressDisplay.value!!.substringAfterLast(':').toInt()
            listeners.forEach { it.manager.joinSession("127.0.0.1", port) }
            waitFor("both waiting") { listeners.all { it.manager.listenerCode.value != null } }

            // Someone else's failed connection must not remove a waiting request.
            Socket("127.0.0.1", port).close()
            Thread.sleep(300)

            val approved = mutableSetOf<String>()
            repeat(2) {
                waitFor("request ${it + 1}") { host.manager.pendingHostApproval.value?.code?.let { code -> code !in approved } == true }
                val prompt = host.manager.pendingHostApproval.value!!
                approved += prompt.code
                prompt.approve()
            }
            waitFor("both joined") { host.manager.connectedDevices.value.size == 2 }
            assertEquals(null, host.manager.pendingHostApproval.value)
        } finally {
            listeners.forEach { it.close() }
            host.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun pickingAnotherSongWhileTheHostIsPausedLeavesAndKeepsThatSong() {
        val host = Device("host3")
        val listener = Device("listener3")
        try {
            val hostSong = song(1, sizeBytes = 1_000)
            host.player.playFromList(listOf(hostSong), hostSong)
            waitFor("host playing") { host.player.isPlaying.value }
            host.manager.startHostSession("Host")
            listener.manager.joinSession("127.0.0.1", host.manager.hostAddressDisplay.value!!.substringAfterLast(':').toInt())
            waitFor("request") { host.manager.pendingHostApproval.value != null }
            host.manager.pendingHostApproval.value!!.approve()
            waitFor("following") { listener.player.isPlaying.value }

            host.player.pause()
            waitFor("paused") { !listener.player.isPlaying.value }
            val own = Song(9L, "Mine", "Me", duration = 100_000, uri = "/mine/9.flac")
            listener.player.playFromList(listOf(own), own)

            waitFor("left the session") { listener.manager.role.value == SyncRole.OFF }
            assertEquals(own, listener.player.currentSong.value)
            assertTrue(listener.player.isPlaying.value)
        } finally {
            listener.close()
            host.close()
            dir.deleteRecursively()
        }
    }
}
