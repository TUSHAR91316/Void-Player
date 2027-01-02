package com.tushar.voidplayer.sync.net

import com.tushar.voidplayer.sync.clock.ClockSample
import com.tushar.voidplayer.sync.crypto.SyncCrypto
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Authenticated UDP clock-sync channel (§4, §6.4):
 * Packet format (44 bytes):
 *   u32be seq | i64be t1 | i64be t2 | i64be t3 | 16-byte HMAC-SHA256(kClock, body)
 */
class UdpClockChannel(
    port: Int = 0,
    private val nanoClock: () -> Long = { System.nanoTime() },
    bindAddress: InetAddress? = null
) : Closeable {
    private val socket = if (bindAddress != null) DatagramSocket(port, bindAddress) else DatagramSocket(port)
    val localPort: Int get() = socket.localPort

    private val nextSeq = AtomicInteger(0)
    @Volatile private var lastSentT1 = 0L
    private val lastSeqBySender = ConcurrentHashMap<InetSocketAddress, Int>()

    init {
        socket.soTimeout = 1000
    }

    fun sendPing(host: InetAddress, port: Int, keyClock: ByteArray): Int {
        val seq = nextSeq.incrementAndGet()
        val t1 = nanoClock()
        lastSentT1 = t1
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
     * Supports candidate-key selection so multiple listeners behind the same NAT do not collide.
     */
    fun respondOnce(keyResolver: (InetAddress, Int, ByteArray, ByteArray) -> ByteArray?): Boolean {
        val buf = ByteArray(PACKET_BYTES)
        val dp = DatagramPacket(buf, buf.size)
        socket.receive(dp)
        val t2 = nanoClock()
        if (dp.length != PACKET_BYTES) return false
        val body = buf.copyOfRange(0, BODY_BYTES)
        val tag = buf.copyOfRange(BODY_BYTES, PACKET_BYTES)
        val key = keyResolver(dp.address, dp.port, body, tag) ?: return false

        val bb = ByteBuffer.wrap(body)
        val seq = bb.int
        val t1 = bb.long
        val sender = InetSocketAddress(dp.address, dp.port)
        val prevSeq = lastSeqBySender[sender]
        if (prevSeq != null && seq - prevSeq <= 0) return false
        lastSeqBySender[sender] = seq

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

    fun respondOnce(keyResolver: (InetAddress, Int) -> ByteArray?): Boolean =
        respondOnce { addr, port, body, tag ->
            keyResolver(addr, port)?.takeIf { SyncCrypto.verifyClockPacket(it, body, tag) }
        }

    /**
     * Waits for the answer to the last ping (§6.4). Skips late answers to earlier ones: reading those instead
     * would leave every next answer waiting in the socket, which looks like a slow network.
     */
    fun receivePong(
        keyClock: ByteArray,
        expectedHost: InetAddress? = null,
        expectedPort: Int? = null
    ): ClockSample? {
        val end = nanoClock() + 1_000_000_000L
        while (true) {
            val remainingMs = (end - nanoClock()) / 1_000_000L
            if (remainingMs <= 0L) return null
            socket.soTimeout = remainingMs.coerceIn(1L, 1_000L).toInt()
            receiveLatestPong(keyClock, expectedHost, expectedPort)?.let { return it }
        }
    }

    private fun receiveLatestPong(
        keyClock: ByteArray,
        expectedHost: InetAddress?,
        expectedPort: Int?
    ): ClockSample? {
        val buf = ByteArray(PACKET_BYTES)
        val dp = DatagramPacket(buf, buf.size)
        socket.receive(dp)
        val t4 = nanoClock()
        if (dp.length != PACKET_BYTES) return null
        if (expectedHost != null && dp.address != expectedHost) return null
        if (expectedPort != null && dp.port != expectedPort) return null
        val body = buf.copyOfRange(0, BODY_BYTES)
        val tag = buf.copyOfRange(BODY_BYTES, PACKET_BYTES)
        if (!SyncCrypto.verifyClockPacket(keyClock, body, tag)) return null

        val bb = ByteBuffer.wrap(body)
        if (bb.int != nextSeq.get()) return null
        val t1 = bb.long
        if (t1 != lastSentT1) return null
        val t2 = bb.long
        val t3 = bb.long
        return ClockSample(t1, t2, t3, t4)
    }

    fun forgetSender(address: InetAddress) {
        lastSeqBySender.keys.removeIf { it.address == address }
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        const val BODY_BYTES = 4 + 8 + 8 + 8
        const val PACKET_BYTES = BODY_BYTES + SyncCrypto.CLOCK_TAG_BYTES
    }
}
