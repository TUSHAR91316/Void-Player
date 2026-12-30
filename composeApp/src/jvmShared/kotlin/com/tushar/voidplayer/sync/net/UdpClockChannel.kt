package com.tushar.voidplayer.sync.net

import com.tushar.voidplayer.sync.clock.ClockSample
import com.tushar.voidplayer.sync.crypto.SyncCrypto
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

/**
 * Authenticated UDP clock-sync channel (§4, §6.4):
 * Packet format (44 bytes):
 *   u32be seq | i64be t1 | i64be t2 | i64be t3 | 16-byte HMAC-SHA256(kClock, body)
 */
class UdpClockChannel(
    port: Int = 0,
    private val nanoClock: () -> Long = { System.nanoTime() }
) : Closeable {
    private val socket = DatagramSocket(port)
    val localPort: Int get() = socket.localPort

    private val nextSeq = AtomicInteger(0)

    init {
        socket.soTimeout = 1000
    }

    fun sendPing(host: InetAddress, port: Int, keyClock: ByteArray): Int {
        val seq = nextSeq.incrementAndGet()
        val t1 = nanoClock()
        val body = ByteBuffer.allocate(BODY_BYTES)
            .putInt(seq)
            .putLong(t1)
            .putLong(0L)
            .putLong(0L)
            .array()
        val packet = body + SyncCrypto.signClockPacket(keyClock, body)
        socket.send(DatagramPacket(packet, packet.size, host, port))
        return seq
    }

    /**
     * Receives one ping on the host, stamps `t2` & `t3`, and replies to the sender.
     */
    fun respondOnce(keyResolver: (InetAddress, Int) -> ByteArray?): Boolean {
        val buf = ByteArray(PACKET_BYTES)
        val dp = DatagramPacket(buf, buf.size)
        socket.receive(dp)
        val t2 = nanoClock()
        if (dp.length != PACKET_BYTES) return false
        val body = buf.copyOfRange(0, BODY_BYTES)
        val tag = buf.copyOfRange(BODY_BYTES, PACKET_BYTES)
        val key = keyResolver(dp.address, dp.port) ?: return false
        if (!SyncCrypto.verifyClockPacket(key, body, tag)) return false

        val bb = ByteBuffer.wrap(body)
        val seq = bb.int
        val t1 = bb.long
        val t3 = nanoClock()
        val replyBody = ByteBuffer.allocate(BODY_BYTES)
            .putInt(seq)
            .putLong(t1)
            .putLong(t2)
            .putLong(t3)
            .array()
        val reply = replyBody + SyncCrypto.signClockPacket(key, replyBody)
        socket.send(DatagramPacket(reply, reply.size, dp.address, dp.port))
        return true
    }

    /**
     * Waits for the answer to the last ping (§6.4). Skips late answers to earlier ones: reading those instead
     * would leave every next answer waiting in the socket, which looks like a slow network.
     */
    fun receivePong(keyClock: ByteArray): ClockSample? {
        val end = System.nanoTime() + 1_000_000_000L
        while (System.nanoTime() < end) receiveLatestPong(keyClock)?.let { return it }
        return null
    }

    private fun receiveLatestPong(keyClock: ByteArray): ClockSample? {
        val buf = ByteArray(PACKET_BYTES)
        val dp = DatagramPacket(buf, buf.size)
        socket.receive(dp)
        val t4 = nanoClock()
        if (dp.length != PACKET_BYTES) return null
        val body = buf.copyOfRange(0, BODY_BYTES)
        val tag = buf.copyOfRange(BODY_BYTES, PACKET_BYTES)
        if (!SyncCrypto.verifyClockPacket(keyClock, body, tag)) return null

        val bb = ByteBuffer.wrap(body)
        if (bb.int != nextSeq.get()) return null
        val t1 = bb.long
        val t2 = bb.long
        val t3 = bb.long
        return ClockSample(t1, t2, t3, t4)
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        const val BODY_BYTES = 4 + 8 + 8 + 8
        const val PACKET_BYTES = BODY_BYTES + SyncCrypto.CLOCK_TAG_BYTES
    }
}
