package com.tushar.voidplayer.sync.protocol

/**
 * Binary frame codec for Void Player v2.8 Listen Together (§5).
 *
 * Frame layout on TCP:
 *   u32be length  (bytes of type + payload, <= MAX_FRAME_BYTES)
 *   u8    type    ([SyncMessageType.code])
 *   bytes payload (plaintext before handshake, AES-256-GCM ciphertext after)
 */
object SyncProtocol {
    const val PROTO_VERSION: Int = 1
    const val MAX_FRAME_BYTES: Int = 256 * 1024
    const val MAX_CHUNK_BYTES: Int = 64 * 1024
    const val MAX_STRING_BYTES: Int = 1024
    const val MAX_QUEUE_ITEMS: Int = 1000
    const val DEFAULT_PORT_START: Int = 47100
    const val DEFAULT_PORT_END: Int = 47199
    const val MDNS_SERVICE_TYPE: String = "_voidplayer._tcp."
}

enum class SyncMessageType(val code: Int) {
    HELLO(0x01),
    HELLO_ACK(0x02),
    KEY_EXCHANGE_INIT(0x03),
    KEY_EXCHANGE_RESPONSE(0x04),
    KEY_EXCHANGE_NONCE(0x05),
    KEY_EXCHANGE_REVEAL(0x06),
    JOIN_REQUEST(0x07),
    JOIN_RESULT(0x08),
    STATE(0x10),
    QUEUE(0x11),
    TRACK_OFFER(0x12),
    HAVE_TRACK(0x13),
    CHUNK_REQUEST(0x14),
    CHUNK(0x15),
    READY(0x16),
    REPORT(0x17),
    ARTWORK(0x18),
    KICK(0x20),
    BYE(0x21);

    companion object {
        private val byCode = entries.associateBy { it.code }
        fun fromCode(code: Int): SyncMessageType? = byCode[code]
    }
}

enum class HaveStatus(val code: Int) {
    NONE(0),
    PARTIAL(1),
    FULL(2);

    companion object {
        fun fromCode(code: Int): HaveStatus? = entries.firstOrNull { it.code == code }
    }
}

data class SyncQueueEntry(
    val trackId: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val contentKey: String
)

sealed interface SyncMessage {
    val type: SyncMessageType

    data class Hello(
        val protoVersion: Int,
        val appVersion: String,
        val deviceName: String,
        val platform: String
    ) : SyncMessage {
        override val type = SyncMessageType.HELLO
    }

    data class HelloAck(
        val protoVersion: Int,
        val sessionName: String,
        val isPlaying: Boolean,
        val currentSongTitle: String? = null
    ) : SyncMessage {
        override val type = SyncMessageType.HELLO_ACK
    }

    data class KeyExchangeInit(val publicKeyDer: ByteArray) : SyncMessage {
        override val type = SyncMessageType.KEY_EXCHANGE_INIT
        override fun equals(other: Any?) = other is KeyExchangeInit && publicKeyDer.contentEquals(other.publicKeyDer)
        override fun hashCode() = publicKeyDer.contentHashCode()
    }

    data class KeyExchangeResponse(val publicKeyDer: ByteArray, val commitment: ByteArray) : SyncMessage {
        override val type = SyncMessageType.KEY_EXCHANGE_RESPONSE
        override fun equals(other: Any?) =
            other is KeyExchangeResponse && publicKeyDer.contentEquals(other.publicKeyDer) && commitment.contentEquals(other.commitment)
        override fun hashCode() = 31 * publicKeyDer.contentHashCode() + commitment.contentHashCode()
    }

    data class KeyExchangeNonce(val nonce: ByteArray) : SyncMessage {
        override val type = SyncMessageType.KEY_EXCHANGE_NONCE
        override fun equals(other: Any?) = other is KeyExchangeNonce && nonce.contentEquals(other.nonce)
        override fun hashCode() = nonce.contentHashCode()
    }

    data class KeyExchangeReveal(val nonce: ByteArray) : SyncMessage {
        override val type = SyncMessageType.KEY_EXCHANGE_REVEAL
        override fun equals(other: Any?) = other is KeyExchangeReveal && nonce.contentEquals(other.nonce)
        override fun hashCode() = nonce.contentHashCode()
    }

    data class JoinRequest(val deviceName: String, val rememberToken: ByteArray? = null) : SyncMessage {
        override val type = SyncMessageType.JOIN_REQUEST
        override fun equals(other: Any?) =
            other is JoinRequest && deviceName == other.deviceName &&
                ((rememberToken == null && other.rememberToken == null) ||
                    (rememberToken != null && other.rememberToken != null && rememberToken.contentEquals(other.rememberToken)))
        override fun hashCode() = 31 * deviceName.hashCode() + (rememberToken?.contentHashCode() ?: 0)
    }

    data class JoinResult(val accepted: Boolean, val reason: String, val listenerId: String) : SyncMessage {
        override val type = SyncMessageType.JOIN_RESULT
    }

    data class State(
        val trackId: Long,
        val isPlaying: Boolean,
        val anchorHostNanos: Long,
        val anchorPositionMs: Long,
        val rate: Float,
        val queueVersion: Long
    ) : SyncMessage {
        override val type = SyncMessageType.STATE
    }

    data class Queue(val queueVersion: Long, val items: List<SyncQueueEntry>) : SyncMessage {
        override val type = SyncMessageType.QUEUE
    }

    data class TrackOffer(
        val trackId: Long,
        val contentKey: String,
        val sizeBytes: Long,
        val mimeType: String,
        val replayGainDb: Float? = null
    ) : SyncMessage {
        override val type = SyncMessageType.TRACK_OFFER
    }

    data class HaveTrack(val trackId: Long, val status: HaveStatus, val bytesHave: Long) : SyncMessage {
        override val type = SyncMessageType.HAVE_TRACK
    }

    data class ChunkRequest(val trackId: Long, val offset: Long, val length: Int) : SyncMessage {
        override val type = SyncMessageType.CHUNK_REQUEST
    }

    data class Chunk(val trackId: Long, val offset: Long, val bytes: ByteArray) : SyncMessage {
        override val type = SyncMessageType.CHUNK
        override fun equals(other: Any?) =
            other is Chunk && trackId == other.trackId && offset == other.offset && bytes.contentEquals(other.bytes)
        override fun hashCode() = (31 * trackId.hashCode() + offset.hashCode()) * 31 + bytes.contentHashCode()
    }

    data class Ready(val trackId: Long, val bufferedMs: Long) : SyncMessage {
        override val type = SyncMessageType.READY
    }

    data class Report(val measuredErrorMs: Float, val outputDelayMs: Int, val rttMs: Float) : SyncMessage {
        override val type = SyncMessageType.REPORT
    }

    data class Artwork(val trackId: Long, val jpeg: ByteArray) : SyncMessage {
        override val type = SyncMessageType.ARTWORK
        override fun equals(other: Any?) =
            other is Artwork && trackId == other.trackId && jpeg.contentEquals(other.jpeg)
        override fun hashCode() = 31 * trackId.hashCode() + jpeg.contentHashCode()
    }

    data class Kick(val reason: String) : SyncMessage {
        override val type = SyncMessageType.KICK
    }

    data class Bye(val reason: String) : SyncMessage {
        override val type = SyncMessageType.BYE
    }
}

class SyncCodecException(message: String) : IllegalArgumentException(message)

/**
 * Pure Kotlin binary codec with strict length and enum validation (no allocations beyond bounds).
 */
object SyncCodec {

    fun encodeFrame(message: SyncMessage): ByteArray {
        val payload = encodePayload(message)
        val bodyLen = 1 + payload.size
        if (bodyLen > SyncProtocol.MAX_FRAME_BYTES) {
            throw SyncCodecException("Frame exceeds MAX_FRAME_BYTES: $bodyLen")
        }
        val out = ByteArray(4 + bodyLen)
        writeIntBE(out, 0, bodyLen)
        out[4] = message.type.code.toByte()
        payload.copyInto(out, 5)
        return out
    }

    fun decodeFrame(frameBytes: ByteArray): SyncMessage {
        if (frameBytes.size < 5) throw SyncCodecException("Frame too short: ${frameBytes.size}")
        val bodyLen = readIntBE(frameBytes, 0)
        if (bodyLen < 1 || bodyLen > SyncProtocol.MAX_FRAME_BYTES) {
            throw SyncCodecException("Invalid frame length: $bodyLen")
        }
        if (frameBytes.size != 4 + bodyLen) {
            throw SyncCodecException("Frame length mismatch: header=$bodyLen actual=${frameBytes.size - 4}")
        }
        val typeCode = frameBytes[4].toInt() and 0xFF
        val type = SyncMessageType.fromCode(typeCode)
            ?: throw SyncCodecException("Unknown message type: 0x${typeCode.toString(16)}")
        val payload = frameBytes.copyOfRange(5, frameBytes.size)
        return decodePayload(type, payload)
    }

    fun encodePayload(message: SyncMessage): ByteArray {
        val w = ByteWriter()
        when (message) {
            is SyncMessage.Hello -> {
                w.writeInt(message.protoVersion)
                w.writeString(message.appVersion)
                w.writeString(message.deviceName)
                w.writeString(message.platform)
            }
            is SyncMessage.HelloAck -> {
                w.writeInt(message.protoVersion)
                w.writeString(message.sessionName)
                w.writeBool(message.isPlaying)
                w.writeOptionalString(message.currentSongTitle)
            }
            is SyncMessage.KeyExchangeInit -> w.writeBytes(message.publicKeyDer)
            is SyncMessage.KeyExchangeResponse -> {
                w.writeBytes(message.publicKeyDer)
                w.writeBytes(message.commitment)
            }
            is SyncMessage.KeyExchangeNonce -> w.writeBytes(message.nonce)
            is SyncMessage.KeyExchangeReveal -> w.writeBytes(message.nonce)
            is SyncMessage.JoinRequest -> {
                w.writeString(message.deviceName)
                w.writeOptionalBytes(message.rememberToken)
            }
            is SyncMessage.JoinResult -> {
                w.writeBool(message.accepted)
                w.writeString(message.reason)
                w.writeString(message.listenerId)
            }
            is SyncMessage.State -> {
                w.writeLong(message.trackId)
                w.writeBool(message.isPlaying)
                w.writeLong(message.anchorHostNanos)
                w.writeLong(message.anchorPositionMs)
                w.writeFloat(message.rate)
                w.writeLong(message.queueVersion)
            }
            is SyncMessage.Queue -> {
                if (message.items.size > SyncProtocol.MAX_QUEUE_ITEMS) {
                    throw SyncCodecException("Too many queue items: ${message.items.size}")
                }
                w.writeLong(message.queueVersion)
                w.writeInt(message.items.size)
                for (entry in message.items) {
                    w.writeLong(entry.trackId)
                    w.writeString(entry.title)
                    w.writeString(entry.artist)
                    w.writeString(entry.album)
                    w.writeLong(entry.durationMs)
                    w.writeString(entry.contentKey)
                }
            }
            is SyncMessage.TrackOffer -> {
                w.writeLong(message.trackId)
                w.writeString(message.contentKey)
                w.writeLong(message.sizeBytes)
                w.writeString(message.mimeType)
                w.writeBool(message.replayGainDb != null)
                if (message.replayGainDb != null) w.writeFloat(message.replayGainDb)
            }
            is SyncMessage.HaveTrack -> {
                w.writeLong(message.trackId)
                w.writeByte(message.status.code)
                w.writeLong(message.bytesHave)
            }
            is SyncMessage.ChunkRequest -> {
                if (message.offset < 0 || message.length <= 0 || message.length > SyncProtocol.MAX_CHUNK_BYTES) {
                    throw SyncCodecException("Invalid chunk request: offset=${message.offset} len=${message.length}")
                }
                w.writeLong(message.trackId)
                w.writeLong(message.offset)
                w.writeInt(message.length)
            }
            is SyncMessage.Chunk -> {
                if (message.offset < 0 || message.bytes.size > SyncProtocol.MAX_CHUNK_BYTES) {
                    throw SyncCodecException("Invalid chunk: offset=${message.offset} len=${message.bytes.size}")
                }
                w.writeLong(message.trackId)
                w.writeLong(message.offset)
                w.writeBytes(message.bytes)
            }
            is SyncMessage.Ready -> {
                w.writeLong(message.trackId)
                w.writeLong(message.bufferedMs)
            }
            is SyncMessage.Report -> {
                w.writeFloat(message.measuredErrorMs)
                w.writeInt(message.outputDelayMs)
                w.writeFloat(message.rttMs)
            }
            is SyncMessage.Artwork -> {
                w.writeLong(message.trackId)
                w.writeBytes(message.jpeg)
            }
            is SyncMessage.Kick -> w.writeString(message.reason)
            is SyncMessage.Bye -> w.writeString(message.reason)
        }
        return w.toByteArray()
    }

    fun decodePayload(type: SyncMessageType, payload: ByteArray): SyncMessage {
        if (payload.size >= SyncProtocol.MAX_FRAME_BYTES) {
            throw SyncCodecException("Payload exceeds MAX_FRAME_BYTES: ${payload.size}")
        }
        val r = ByteReader(payload)
        val msg = when (type) {
            SyncMessageType.HELLO -> SyncMessage.Hello(
                protoVersion = r.readInt(),
                appVersion = r.readString(),
                deviceName = r.readString(),
                platform = r.readString()
            )
            SyncMessageType.HELLO_ACK -> SyncMessage.HelloAck(
                protoVersion = r.readInt(),
                sessionName = r.readString(),
                isPlaying = r.readBool(),
                currentSongTitle = r.readOptionalString()
            )
            SyncMessageType.KEY_EXCHANGE_INIT -> SyncMessage.KeyExchangeInit(r.readBytes(4096))
            SyncMessageType.KEY_EXCHANGE_RESPONSE -> SyncMessage.KeyExchangeResponse(
                publicKeyDer = r.readBytes(4096),
                commitment = r.readBytes(128)
            )
            SyncMessageType.KEY_EXCHANGE_NONCE -> SyncMessage.KeyExchangeNonce(r.readBytes(128))
            SyncMessageType.KEY_EXCHANGE_REVEAL -> SyncMessage.KeyExchangeReveal(r.readBytes(128))
            SyncMessageType.JOIN_REQUEST -> SyncMessage.JoinRequest(
                deviceName = r.readString(),
                rememberToken = r.readOptionalBytes(512)
            )
            SyncMessageType.JOIN_RESULT -> SyncMessage.JoinResult(
                accepted = r.readBool(),
                reason = r.readString(),
                listenerId = r.readString()
            )
            SyncMessageType.STATE -> SyncMessage.State(
                trackId = r.readLong(),
                isPlaying = r.readBool(),
                anchorHostNanos = r.readLong(),
                anchorPositionMs = r.readLong(),
                rate = r.readFloat(),
                queueVersion = r.readLong()
            )
            SyncMessageType.QUEUE -> {
                val version = r.readLong()
                val count = r.readInt()
                if (count < 0 || count > SyncProtocol.MAX_QUEUE_ITEMS) {
                    throw SyncCodecException("Invalid queue count: $count")
                }
                val items = ArrayList<SyncQueueEntry>(minOf(count, 64))
                repeat(count) {
                    items += SyncQueueEntry(
                        trackId = r.readLong(),
                        title = r.readString(),
                        artist = r.readString(),
                        album = r.readString(),
                        durationMs = r.readLong(),
                        contentKey = r.readString()
                    )
                }
                SyncMessage.Queue(version, items)
            }
            SyncMessageType.TRACK_OFFER -> {
                val trackId = r.readLong()
                val key = r.readString()
                val size = r.readLong()
                if (size < 0) throw SyncCodecException("Negative track size: $size")
                val mime = r.readString()
                val hasGain = r.readBool()
                val gain = if (hasGain) r.readFloat() else null
                SyncMessage.TrackOffer(trackId, key, size, mime, gain)
            }
            SyncMessageType.HAVE_TRACK -> {
                val trackId = r.readLong()
                val statusCode = r.readByte()
                val status = HaveStatus.fromCode(statusCode)
                    ?: throw SyncCodecException("Invalid HaveStatus: $statusCode")
                val bytesHave = r.readLong()
                if (bytesHave < 0) throw SyncCodecException("Negative bytesHave: $bytesHave")
                SyncMessage.HaveTrack(trackId, status, bytesHave)
            }
            SyncMessageType.CHUNK_REQUEST -> {
                val trackId = r.readLong()
                val offset = r.readLong()
                val length = r.readInt()
                if (offset < 0 || length <= 0 || length > SyncProtocol.MAX_CHUNK_BYTES) {
                    throw SyncCodecException("Invalid chunk request: offset=$offset len=$length")
                }
                SyncMessage.ChunkRequest(trackId, offset, length)
            }
            SyncMessageType.CHUNK -> {
                val trackId = r.readLong()
                val offset = r.readLong()
                if (offset < 0) throw SyncCodecException("Negative chunk offset: $offset")
                val bytes = r.readBytes(SyncProtocol.MAX_CHUNK_BYTES)
                SyncMessage.Chunk(trackId, offset, bytes)
            }
            SyncMessageType.READY -> SyncMessage.Ready(r.readLong(), r.readLong())
            SyncMessageType.REPORT -> SyncMessage.Report(r.readFloat(), r.readInt(), r.readFloat())
            SyncMessageType.ARTWORK -> SyncMessage.Artwork(r.readLong(), r.readBytes(SyncProtocol.MAX_FRAME_BYTES - 16))
            SyncMessageType.KICK -> SyncMessage.Kick(r.readString())
            SyncMessageType.BYE -> SyncMessage.Bye(r.readString())
        }
        if (r.remaining() != 0) {
            throw SyncCodecException("Trailing bytes (${r.remaining()}) in $type payload")
        }
        return msg
    }

    internal fun writeIntBE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value ushr 24).toByte()
        buf[offset + 1] = (value ushr 16).toByte()
        buf[offset + 2] = (value ushr 8).toByte()
        buf[offset + 3] = value.toByte()
    }

    internal fun readIntBE(buf: ByteArray, offset: Int): Int =
        ((buf[offset].toInt() and 0xFF) shl 24) or
            ((buf[offset + 1].toInt() and 0xFF) shl 16) or
            ((buf[offset + 2].toInt() and 0xFF) shl 8) or
            (buf[offset + 3].toInt() and 0xFF)

    private class ByteWriter {
        private var buf = ByteArray(128)
        private var pos = 0

        private fun ensure(extra: Int) {
            if (extra < 0 || extra > SyncProtocol.MAX_FRAME_BYTES - pos) {
                throw SyncCodecException("Encoded payload exceeds MAX_FRAME_BYTES")
            }
            val needed = pos + extra
            if (needed <= buf.size) return
            var next = buf.size
            while (next < needed && next < SyncProtocol.MAX_FRAME_BYTES) next *= 2
            buf = buf.copyOf(minOf(maxOf(next, needed), SyncProtocol.MAX_FRAME_BYTES))
        }

        fun writeByte(v: Int) {
            ensure(1)
            buf[pos++] = (v and 0xFF).toByte()
        }

        fun writeBool(v: Boolean) = writeByte(if (v) 1 else 0)

        fun writeInt(v: Int) {
            ensure(4)
            writeIntBE(buf, pos, v)
            pos += 4
        }

        fun writeLong(v: Long) {
            ensure(8)
            for (i in 7 downTo 0) {
                buf[pos++] = ((v ushr (i * 8)) and 0xFFL).toByte()
            }
        }

        fun writeFloat(v: Float) = writeInt(v.toRawBits())

        fun writeBytes(bytes: ByteArray) {
            writeInt(bytes.size)
            ensure(bytes.size)
            bytes.copyInto(buf, pos)
            pos += bytes.size
        }

        fun writeOptionalBytes(bytes: ByteArray?) {
            writeBool(bytes != null)
            if (bytes != null) writeBytes(bytes)
        }

        fun writeString(s: String) {
            val bytes = s.encodeToByteArray()
            if (bytes.size > SyncProtocol.MAX_STRING_BYTES) {
                throw SyncCodecException("String exceeds MAX_STRING_BYTES: ${bytes.size}")
            }
            writeBytes(bytes)
        }

        fun writeOptionalString(s: String?) {
            writeBool(s != null)
            if (s != null) writeString(s)
        }

        fun toByteArray(): ByteArray = buf.copyOf(pos)
    }

    private class ByteReader(private val buf: ByteArray) {
        private var pos = 0

        fun remaining(): Int = buf.size - pos

        private fun require(n: Int) {
            if (n < 0 || n > remaining()) {
                throw SyncCodecException("Truncated payload: need $n bytes, have ${remaining()}")
            }
        }

        fun readByte(): Int {
            require(1)
            return buf[pos++].toInt() and 0xFF
        }

        fun readBool(): Boolean = when (val b = readByte()) {
            0 -> false
            1 -> true
            else -> throw SyncCodecException("Invalid boolean byte: $b")
        }

        fun readInt(): Int {
            require(4)
            val v = readIntBE(buf, pos)
            pos += 4
            return v
        }

        fun readLong(): Long {
            require(8)
            var v = 0L
            repeat(8) {
                v = (v shl 8) or (buf[pos++].toLong() and 0xFFL)
            }
            return v
        }

        fun readFloat(): Float {
            val v = Float.fromBits(readInt())
            if (!v.isFinite()) throw SyncCodecException("Non-finite float value: $v")
            return v
        }

        fun readBytes(maxLen: Int): ByteArray {
            val len = readInt()
            if (len < 0 || len > maxLen) {
                throw SyncCodecException("Invalid byte array length: $len (max=$maxLen)")
            }
            require(len)
            val out = buf.copyOfRange(pos, pos + len)
            pos += len
            return out
        }

        fun readOptionalBytes(maxLen: Int): ByteArray? = if (readBool()) readBytes(maxLen) else null

        fun readString(): String = readBytes(SyncProtocol.MAX_STRING_BYTES).decodeToString()

        fun readOptionalString(): String? = if (readBool()) readString() else null
    }
}
