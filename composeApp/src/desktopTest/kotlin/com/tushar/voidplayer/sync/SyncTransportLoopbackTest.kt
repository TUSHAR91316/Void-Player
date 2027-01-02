package com.tushar.voidplayer.sync

import com.tushar.voidplayer.sync.clock.ClockSync
import com.tushar.voidplayer.sync.net.SyncConnection
import com.tushar.voidplayer.sync.net.SyncServer
import com.tushar.voidplayer.sync.net.UdpClockChannel
import com.tushar.voidplayer.sync.protocol.HaveStatus
import com.tushar.voidplayer.sync.protocol.SyncMessage
import com.tushar.voidplayer.sync.session.DiskChunkCache
import com.tushar.voidplayer.sync.session.SyncHandshake
import com.tushar.voidplayer.sync.transfer.ChunkStore
import java.io.File
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SyncTransportLoopbackTest {

    @Test
    fun encryptedTcpHandshakeClockSyncAndChunkTransferOverLoopback() {
        val executor = Executors.newCachedThreadPool()
        val cacheDir = File.createTempFile("void-sync-cache-", "").apply {
            delete()
            mkdirs()
        }
        try {
            val server = SyncServer(InetAddress.getLoopbackAddress(), 0..0)
            val hostClock = UdpClockChannel(0)
            val listenerClock = UdpClockChannel(0)
            val sampleTrack = ByteArray(100_000) { (it % 251).toByte() }
            val sampleFile = File(cacheDir, "source.bin").apply { writeBytes(sampleTrack) }
            val sampleContentKey = com.tushar.voidplayer.sync.crypto.SyncCrypto.computeContentKey(sampleFile)

            var hostCode: String? = null
            var listenerCode: String? = null
            lateinit var hostKeysCopy: ByteArray

            val hostFuture = executor.submit<Unit> {
                val conn = server.acceptIfAllowed() ?: error("Expected connection")
                conn.use {
                    val result = SyncHandshake.performHostHandshake(
                        conn = it,
                        sessionName = "Test Host",
                        isPlaying = true,
                        onApprovalRequired = { pending ->
                            hostCode = pending.code
                            pending.approve()
                        }
                    ) ?: error("Host handshake failed")

                    hostKeysCopy = result.second.keyClock
                    it.send(SyncMessage.TrackOffer(1L, sampleContentKey, sampleTrack.size.toLong(), "audio/flac", -3.0f))
                    val have = it.receive() as SyncMessage.HaveTrack
                    assertEquals(HaveStatus.NONE, have.status)

                    while (true) {
                        when (val msg = it.receive()) {
                            is SyncMessage.ChunkRequest -> {
                                val end = minOf(sampleTrack.size, (msg.offset + msg.length).toInt())
                                val slice = sampleTrack.copyOfRange(msg.offset.toInt(), end)
                                it.send(SyncMessage.Chunk(msg.trackId, msg.offset, slice))
                            }
                            is SyncMessage.Ready -> {
                                it.send(SyncMessage.Bye("done"))
                                break
                            }
                            else -> break
                        }
                    }
                }
            }

            val clockFuture = executor.submit<Unit> {
                repeat(4) {
                    hostClock.respondOnce { _, _ -> hostKeysCopy }
                }
            }

            SyncConnection.connect("127.0.0.1", server.port).use { conn ->
                val (_, keys) = SyncHandshake.performListenerHandshake(
                    conn = conn,
                    appVersion = "2.8.0",
                    deviceName = "Pixel Test",
                    platform = "android",
                    onNumericCode = { listenerCode = it }
                ) ?: error("Listener handshake failed")

                assertNotNull(listenerCode)
                assertEquals(listenerCode, hostCode)

                val clockSync = ClockSync()
                repeat(4) {
                    listenerClock.sendPing(InetAddress.getLoopbackAddress(), hostClock.localPort, keys.keyClock)
                    val sample = listenerClock.receivePong(keys.keyClock)
                    assertNotNull(sample)
                    clockSync.record(sample)
                }
                assertTrue(clockSync.isSynced)

                val offer = conn.receive() as SyncMessage.TrackOffer
                assertEquals(sampleContentKey, offer.contentKey)
                conn.send(SyncMessage.HaveTrack(offer.trackId, HaveStatus.NONE, 0L))

                val chunkStore = ChunkStore(offer.contentKey, offer.sizeBytes)
                val diskCache = DiskChunkCache(cacheDir)
                for ((offset, len) in generateSequence { chunkStore.nextRequest() }) {
                    conn.send(SyncMessage.ChunkRequest(offer.trackId, offset, len))
                    val chunk = conn.receive() as SyncMessage.Chunk
                    diskCache.writeChunk(offer.contentKey, chunk.offset, chunk.bytes)
                    chunkStore.markReceived(chunk.offset, chunk.bytes.size)
                }
                assertTrue(chunkStore.isComplete())
                assertTrue(diskCache.markComplete(offer.contentKey, offer.sizeBytes))
                val restored = diskCache.fileFor(offer.contentKey).readBytes()
                assertContentEquals(sampleTrack, restored)

                conn.send(SyncMessage.Ready(offer.trackId, 3000L))
                val bye = conn.receive() as SyncMessage.Bye
                assertEquals("done", bye.reason)
            }

            hostFuture.get(10, TimeUnit.SECONDS)
            clockFuture.get(10, TimeUnit.SECONDS)
            hostClock.close()
            listenerClock.close()
            server.close()
        } finally {
            executor.shutdownNow()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun syncServerRateLimitsRepeatedAuthFailures() {
        val server = SyncServer(InetAddress.getLoopbackAddress(), 0..0)
        try {
            val ip = "192.168.1.99"
            assertFalse(server.isBlocked(ip, nowMs = 1000L))
            server.recordAuthFailure(ip, nowMs = 1000L)
            server.recordAuthFailure(ip, nowMs = 2000L)
            assertFalse(server.isBlocked(ip, nowMs = 2500L))
            server.recordAuthFailure(ip, nowMs = 3000L)
            assertTrue(server.isBlocked(ip, nowMs = 4000L))
            assertFalse(server.isBlocked(ip, nowMs = 3000L + SyncServer.BAN_DURATION_MS + 1L))
        } finally {
            server.close()
        }
    }

    @Test
    fun lateClockReplyDoesNotShiftTheNextOnes() {
        val key = ByteArray(32)
        val loopback = InetAddress.getLoopbackAddress()
        UdpClockChannel(0).use { host ->
            UdpClockChannel(0).use { listener ->
                listener.sendPing(loopback, host.localPort, key)
                val secondPing = System.nanoTime()
                listener.sendPing(loopback, host.localPort, key)
                repeat(2) { host.respondOnce { _, _ -> key } }

                assertTrue(assertNotNull(listener.receivePong(key)).t1LocalSendNanos >= secondPing)
            }
        }
    }

    @Test
    fun framesSentFromTwoThreadsAllDecryptInOrder() {
        val executor = Executors.newCachedThreadPool()
        val server = SyncServer(InetAddress.getLoopbackAddress(), 0..0)
        try {
            val accepted = executor.submit<SyncConnection?> { server.acceptIfAllowed() }
            val sender = SyncConnection.connect("127.0.0.1", server.port)
            val receiver = assertNotNull(accepted.get(5, TimeUnit.SECONDS))
            val (keyA, keyB) = ByteArray(32) { 1 } to ByteArray(32) { 2 }
            sender.enableEncryption(rxKey = keyA, rxDir = 1, txKey = keyB, txDir = 2)
            receiver.enableEncryption(rxKey = keyB, rxDir = 2, txKey = keyA, txDir = 1)

            repeat(2) { executor.submit { repeat(2_000) { sender.send(SyncMessage.Ready(it.toLong(), 0L)) } } }

            // A reused or swapped frame number makes receive() throw.
            repeat(4_000) { assertNotNull(receiver.receive()) }
            sender.close()
            receiver.close()
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }
}
