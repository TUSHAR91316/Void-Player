package com.tushar.voidplayer.sync

import com.tushar.voidplayer.sync.crypto.SyncCrypto
import com.tushar.voidplayer.sync.crypto.SyncFrameCipher
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncCryptoTest {

    @Test
    fun ecdhHandshakeDerivesMatchingKeysAndNumericCode() {
        val listenerPair = SyncCrypto.generateEphemeralKeyPair()
        val hostPair = SyncCrypto.generateEphemeralKeyPair()
        val pkL = listenerPair.public.encoded
        val pkH = hostPair.public.encoded
        val nL = SyncCrypto.generateNonce()
        val nH = SyncCrypto.generateNonce()

        val commitment = SyncCrypto.computeCommitment(nH, pkH, pkL)
        assertTrue(SyncCrypto.verifyCommitment(commitment, nH, pkH, pkL))
        assertFalse(SyncCrypto.verifyCommitment(commitment, SyncCrypto.generateNonce(), pkH, pkL))

        val listenerCode = SyncCrypto.computeNumericCode(pkL, pkH, nL, nH)
        val hostCode = SyncCrypto.computeNumericCode(pkL, pkH, nL, nH)
        assertEquals(6, listenerCode.length)
        assertEquals(listenerCode, hostCode)

        val listenerKeys = SyncCrypto.deriveSessionKeys(listenerPair.private, pkH, nL, nH)
        val hostKeys = SyncCrypto.deriveSessionKeys(hostPair.private, pkL, nL, nH)
        assertContentEquals(hostKeys.keyHostToListener, listenerKeys.keyHostToListener)
        assertContentEquals(hostKeys.keyListenerToHost, listenerKeys.keyListenerToHost)
        assertContentEquals(hostKeys.keyClock, listenerKeys.keyClock)

        // Encrypted frame round-trip + replay rejection
        val hostTx = SyncFrameCipher(hostKeys.keyHostToListener, SyncFrameCipher.DIR_HOST_TO_LISTENER)
        val listenerRx = SyncFrameCipher(listenerKeys.keyHostToListener, SyncFrameCipher.DIR_HOST_TO_LISTENER)
        val frame = hostTx.encrypt("hello sync".encodeToByteArray())
        assertContentEquals("hello sync".encodeToByteArray(), listenerRx.decrypt(frame))
        assertFailsWith<SecurityException> { listenerRx.decrypt(frame) }

        // Clock packet HMAC
        val body = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val tag = SyncCrypto.signClockPacket(hostKeys.keyClock, body)
        assertEquals(SyncCrypto.CLOCK_TAG_BYTES, tag.size)
        assertTrue(SyncCrypto.verifyClockPacket(listenerKeys.keyClock, body, tag))
        assertFalse(SyncCrypto.verifyClockPacket(listenerKeys.keyClock, body.copyOf().also { it[0] = 9 }, tag))
    }

    @Test
    fun contentKeyIsDeterministicAndChangesWithContent() {
        val f1 = File.createTempFile("void-ck1-", ".bin")
        val f2 = File.createTempFile("void-ck2-", ".bin")
        try {
            f1.writeBytes(ByteArray(4096) { 1 })
            f2.writeBytes(ByteArray(4096) { 1 })
            val k1 = SyncCrypto.computeContentKey(f1)
            val k2 = SyncCrypto.computeContentKey(f2)
            assertEquals(64, k1.length)
            assertEquals(k1, k2)

            f2.writeBytes(ByteArray(4096) { 2 })
            assertTrue(k1 != SyncCrypto.computeContentKey(f2))
        } finally {
            f1.delete()
            f2.delete()
        }
    }

    @Test
    fun forgedFrameDoesNotAdvanceDecryptCounter() {
        val key = ByteArray(SyncCrypto.KEY_BYTES) { it.toByte() }
        val tx = SyncFrameCipher(key, SyncFrameCipher.DIR_HOST_TO_LISTENER)
        val rx = SyncFrameCipher(key, SyncFrameCipher.DIR_HOST_TO_LISTENER)
        val valid = tx.encrypt("authentic".encodeToByteArray())
        val forged = valid.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        assertFailsWith<Exception> { rx.decrypt(forged) }
        assertContentEquals("authentic".encodeToByteArray(), rx.decrypt(valid))
    }

    @Test
    fun diskChunkCacheUsesPartFilesAndValidatesContentKey() {
        val dir = kotlin.io.path.createTempDirectory("void-cache-test").toFile()
        val src = File(dir, "src.bin")
        val cache = com.tushar.voidplayer.sync.session.DiskChunkCache(File(dir, "cache"))
        try {
            val payload = ByteArray(2048) { (it * 7).toByte() }
            src.writeBytes(payload)
            val key = SyncCrypto.computeContentKey(src)
            assertFailsWith<IllegalArgumentException> { cache.fileFor("../escape") }
            cache.writeChunk(key, 0L, payload)
            assertFalse(cache.isComplete(key, payload.size.toLong()))
            assertTrue(cache.markComplete(key, payload.size.toLong()))
            assertTrue(cache.isComplete(key, payload.size.toLong()))
            assertFalse(cache.partFileFor(key).exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
