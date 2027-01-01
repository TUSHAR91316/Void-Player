package com.tushar.voidplayer.sync

import com.tushar.voidplayer.sync.protocol.HaveStatus
import com.tushar.voidplayer.sync.protocol.SyncCodec
import com.tushar.voidplayer.sync.protocol.SyncCodecException
import com.tushar.voidplayer.sync.protocol.SyncMessage
import com.tushar.voidplayer.sync.protocol.SyncMessageType
import com.tushar.voidplayer.sync.protocol.SyncProtocol
import com.tushar.voidplayer.sync.protocol.SyncQueueEntry
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SyncProtocolTest {

    @Test
    fun roundTripsEveryMessageType() {
        val messages = listOf<SyncMessage>(
            SyncMessage.Hello(SyncProtocol.PROTO_VERSION, "2.8.0", "Pixel 8", "android"),
            SyncMessage.HelloAck(SyncProtocol.PROTO_VERSION, "Tushar's laptop", true, "Track A"),
            SyncMessage.HelloAck(SyncProtocol.PROTO_VERSION, "Living Room", false, null),
            SyncMessage.KeyExchangeInit(byteArrayOf(1, 2, 3, 4)),
            SyncMessage.KeyExchangeResponse(byteArrayOf(5, 6), byteArrayOf(7, 8, 9)),
            SyncMessage.KeyExchangeNonce(ByteArray(16) { it.toByte() }),
            SyncMessage.KeyExchangeReveal(ByteArray(16) { (it + 10).toByte() }),
            SyncMessage.JoinRequest("My Phone", byteArrayOf(9, 8, 7)),
            SyncMessage.JoinRequest("Guest Phone", null),
            SyncMessage.JoinResult(true, "ok", "listener-1"),
            SyncMessage.State(42L, true, 123_456_789_000L, 45_200L, 1.0f, 7L),
            SyncMessage.Queue(
                queueVersion = 3L,
                items = listOf(
                    SyncQueueEntry(1L, "Song 1", "Artist 1", "Album 1", 180_000L, "abc123"),
                    SyncQueueEntry(2L, "Song 2", "Artist 2", "Album 2", 210_000L, "def456")
                )
            ),
            SyncMessage.TrackOffer(1L, "abc123", 12_345_678L, "audio/flac", -4.5f),
            SyncMessage.TrackOffer(2L, "def456", 5_000_000L, "audio/mpeg", null),
            SyncMessage.HaveTrack(1L, HaveStatus.PARTIAL, 131_072L),
            SyncMessage.ChunkRequest(1L, 65_536L, 65_536),
            SyncMessage.Chunk(1L, 0L, ByteArray(128) { it.toByte() }),
            SyncMessage.Ready(1L, 3_200L),
            SyncMessage.Report(-4.2f, 20, 6.8f),
            SyncMessage.Artwork(1L, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())),
            SyncMessage.Kick("Removed by host"),
            SyncMessage.Bye("Leaving")
        )

        for (msg in messages) {
            val encoded = SyncCodec.encodeFrame(msg)
            val decoded = SyncCodec.decodeFrame(encoded)
            assertEquals(msg, decoded, "Round-trip failed for ${msg.type}")
        }
    }

    @Test
    fun rejectsMalformedTruncatedAndOversizedFrames() {
        assertFailsWith<SyncCodecException> { SyncCodec.decodeFrame(byteArrayOf(0, 0)) }
        assertFailsWith<SyncCodecException> { SyncCodec.decodeFrame(byteArrayOf(0, 0, 0, 0, 0x01)) }
        assertFailsWith<SyncCodecException> { SyncCodec.decodeFrame(byteArrayOf(0, 0, 0, 1, 0xFE.toByte())) }
        assertFailsWith<SyncCodecException> {
            SyncCodec.encodeFrame(SyncMessage.ChunkRequest(1L, 0L, SyncProtocol.MAX_CHUNK_BYTES + 1))
        }
        assertFailsWith<SyncCodecException> {
            SyncCodec.decodePayload(SyncMessageType.BYE, byteArrayOf(0, 0, 0, 1, 'a'.code.toByte(), 0))
        }
    }

    @Test
    fun fuzzDecoderNeverCrashesWithUnexpectedException() {
        val rng = Random(42)
        repeat(5_000) {
            val size = rng.nextInt(0, 128)
            val bytes = rng.nextBytes(size)
            try {
                SyncCodec.decodeFrame(bytes)
            } catch (_: SyncCodecException) {
                // Expected for random input
            }
        }
    }

    @Test
    fun rejectsNonFiniteFloatsAndParsesIpv6Addresses() {
        val nanState = SyncCodec.encodePayload(SyncMessage.State(1L, true, 0L, 0L, Float.NaN, 1L))
        assertFailsWith<SyncCodecException> { SyncCodec.decodePayload(SyncMessageType.STATE, nanState) }
        val infReport = SyncCodec.encodePayload(SyncMessage.Report(Float.POSITIVE_INFINITY, 0, 1f))
        assertFailsWith<SyncCodecException> { SyncCodec.decodePayload(SyncMessageType.REPORT, infReport) }

        assertEquals(
            "192.168.1.5" to 47100,
            com.tushar.voidplayer.ui.components.parseHostPort("192.168.1.5:47100")
        )
        assertEquals(
            "::1" to 47105,
            com.tushar.voidplayer.ui.components.parseHostPort("[::1]:47105")
        )
        assertEquals(
            "::1" to 47100,
            com.tushar.voidplayer.ui.components.parseHostPort("::1")
        )
        assertEquals(null, com.tushar.voidplayer.ui.components.parseHostPort("[::1]:99999"))
    }
}
