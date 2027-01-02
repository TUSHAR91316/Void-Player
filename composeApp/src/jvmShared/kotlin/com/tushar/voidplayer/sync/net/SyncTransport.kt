package com.tushar.voidplayer.sync.net

import com.tushar.voidplayer.sync.crypto.SyncFrameCipher
import com.tushar.voidplayer.sync.protocol.SyncCodec
import com.tushar.voidplayer.sync.protocol.SyncCodecException
import com.tushar.voidplayer.sync.protocol.SyncMessage
import com.tushar.voidplayer.sync.protocol.SyncMessageType
import com.tushar.voidplayer.sync.protocol.SyncProtocol
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Framed TCP transport for Listen Together (§5.1).
 * Plaintext until [enableEncryption] is called, then AES-256-GCM with monotonic nonces.
 */
class SyncConnection(private val socket: Socket) : Closeable {
    private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
    private val writeLock = Any()
    private val readLock = Any()

    @Volatile private var rxCipher: SyncFrameCipher? = null
    @Volatile private var txCipher: SyncFrameCipher? = null

    val remoteAddress: InetAddress get() = socket.inetAddress

    init {
        socket.tcpNoDelay = true
        socket.soTimeout = UNAUTHENTICATED_TIMEOUT_MS
    }

    fun enableEncryption(
        rxKey: ByteArray,
        rxDir: Byte,
        txKey: ByteArray,
        txDir: Byte,
        authenticatedTimeoutMs: Int = 30_000
    ) {
        rxCipher = SyncFrameCipher(rxKey, rxDir)
        txCipher = SyncFrameCipher(txKey, txDir)
        socket.soTimeout = authenticatedTimeoutMs
    }

    fun setReadTimeout(timeoutMs: Int) {
        socket.soTimeout = timeoutMs
    }

    fun send(message: SyncMessage) {
        val typeCode = message.type.code
        val plainPayload = SyncCodec.encodePayload(message)
        // The cipher numbers each frame, so frames must be encrypted in the order they are sent.
        synchronized(writeLock) {
            val wirePayload = txCipher?.encrypt(plainPayload, aad = byteArrayOf(typeCode.toByte())) ?: plainPayload
            val bodyLen = 1 + wirePayload.size
            if (bodyLen > SyncProtocol.MAX_FRAME_BYTES) {
                throw SyncCodecException("Outgoing frame exceeds MAX_FRAME_BYTES: $bodyLen")
            }
            output.writeInt(bodyLen)
            output.writeByte(typeCode)
            output.write(wirePayload)
            output.flush()
        }
    }

    fun receive(): SyncMessage? {
        synchronized(readLock) {
            val bodyLen = try {
                input.readInt()
            } catch (_: EOFException) {
                return null
            }
            if (bodyLen < 1 || bodyLen > SyncProtocol.MAX_FRAME_BYTES) {
                throw SyncCodecException("Invalid incoming frame length: $bodyLen")
            }
            val typeCode = input.readUnsignedByte()
            val type = SyncMessageType.fromCode(typeCode)
                ?: throw SyncCodecException("Unknown incoming message type: 0x${typeCode.toString(16)}")
            val wirePayload = ByteArray(bodyLen - 1)
            input.readFully(wirePayload)

            val cipher = rxCipher
            val plainPayload = if (cipher != null) {
                cipher.decrypt(wirePayload, aad = byteArrayOf(typeCode.toByte()))
            } else {
                wirePayload
            }
            return SyncCodec.decodePayload(type, plainPayload)
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        const val UNAUTHENTICATED_TIMEOUT_MS = 15_000

        fun connect(host: String, port: Int, timeoutMs: Int = 5_000): SyncConnection {
            val socket = Socket()
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            return SyncConnection(socket)
        }
    }
}

/**
 * Host TCP server socket enforcing port range, max concurrent connections, and per-IP rate limiting (§6.3).
 */
class SyncServer(
    bindAddress: InetAddress? = null,
    portRange: IntRange = SyncProtocol.DEFAULT_PORT_START..SyncProtocol.DEFAULT_PORT_END
) : Closeable {
    val serverSocket: ServerSocket = openInRange(bindAddress, portRange)
    val port: Int get() = serverSocket.localPort

    private val activeConnections = AtomicInteger(0)
    private val failedAttemptsByIp = ConcurrentHashMap<String, IpPenalty>()

    private data class IpPenalty(val failures: Int, val lastAttemptMs: Long, val blockedUntilMs: Long)

    val isClosed: Boolean get() = serverSocket.isClosed

    /** Waits for a device. Returns null when that one device was refused; the server stays open. */
    fun acceptIfAllowed(): SyncConnection? {
        val socket = serverSocket.accept()
        val ip = socket.inetAddress?.hostAddress.orEmpty()
        if (isBlocked(ip) || activeConnections.get() >= MAX_CONNECTIONS) {
            runCatching { socket.close() }
            return null
        }
        return SyncConnection(socket).also { activeConnections.incrementAndGet() }
    }

    fun releaseConnectionSlot() {
        activeConnections.updateAndGet { (it - 1).coerceAtLeast(0) }
    }

    fun recordAuthFailure(ip: String, nowMs: Long = System.currentTimeMillis()) {
        if (ip.isBlank()) return
        pruneExpiredPenalties(nowMs)
        failedAttemptsByIp.compute(ip) { _, prev ->
            val current = if (prev == null || nowMs - prev.lastAttemptMs > BAN_DURATION_MS) {
                1
            } else {
                prev.failures + 1
            }
            val blockedUntil = if (current >= MAX_FAILURES) nowMs + BAN_DURATION_MS else 0L
            IpPenalty(current, nowMs, blockedUntil)
        }
    }

    fun clearAuthFailures(ip: String) {
        if (ip.isNotBlank()) failedAttemptsByIp.remove(ip)
    }

    fun isBlocked(ip: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val entry = failedAttemptsByIp[ip] ?: return false
        if (entry.blockedUntilMs > nowMs) return true
        if (entry.blockedUntilMs in 1..nowMs || nowMs - entry.lastAttemptMs > BAN_DURATION_MS) {
            failedAttemptsByIp.remove(ip)
        }
        return false
    }

    private fun pruneExpiredPenalties(nowMs: Long) {
        failedAttemptsByIp.entries.removeIf { (_, entry) ->
            entry.blockedUntilMs <= nowMs && nowMs - entry.lastAttemptMs > BAN_DURATION_MS
        }
    }

    override fun close() {
        runCatching { serverSocket.close() }
    }

    companion object {
        const val MAX_CONNECTIONS = 8
        const val MAX_FAILURES = 3
        const val BAN_DURATION_MS = 10 * 60 * 1000L

        private fun openInRange(bindAddress: InetAddress?, range: IntRange): ServerSocket {
            for (p in range) {
                try {
                    return ServerSocket(p, 16, bindAddress)
                } catch (_: Throwable) {
                    // try next port
                }
            }
            return ServerSocket(0, 16, bindAddress)
        }
    }
}
