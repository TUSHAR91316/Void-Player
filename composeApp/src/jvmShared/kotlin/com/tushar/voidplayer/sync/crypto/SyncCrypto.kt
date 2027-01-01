package com.tushar.voidplayer.sync.crypto

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic primitives for Listen Together (§6):
 * - Ephemeral ECDH P-256 (works on Android API 26+, Linux JVM, and .NET without extra deps)
 * - Numeric-comparison pairing commitment: cH = HMAC-SHA256(nH, pkH || pkL)
 * - 6-digit code: (SHA-256(pkL || pkH || nL || nH) as u32be) mod 1_000_000
 * - HKDF-SHA256 key derivation -> kHL, kLH, kClock (32 bytes each)
 * - AES-256-GCM frame cipher with 96-bit nonce (direction byte + 3 zero bytes + u64be counter)
 * - Truncated HMAC-SHA256 (16 bytes) for UDP clock packets
 */
object SyncCrypto {
    private const val CURVE_NAME = "secp256r1"
    private const val HKDF_INFO = "voidplayer/sync/v1"
    private const val GCM_TAG_BITS = 128
    const val NONCE_BYTES = 16
    const val KEY_BYTES = 32
    const val CLOCK_TAG_BYTES = 16
    private const val CONTENT_SAMPLE_BYTES = 1024 * 1024

    private val secureRandom = SecureRandom()

    data class SessionKeys(
        val keyHostToListener: ByteArray,
        val keyListenerToHost: ByteArray,
        val keyClock: ByteArray
    )

    fun generateEphemeralKeyPair(): KeyPair {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec(CURVE_NAME), secureRandom)
        return gen.generateKeyPair()
    }

    fun generateNonce(): ByteArray = ByteArray(NONCE_BYTES).also { secureRandom.nextBytes(it) }

    fun decodePublicKey(derBytes: ByteArray): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(derBytes))

    fun computeCommitment(hostNonce: ByteArray, hostPubKeyDer: ByteArray, listenerPubKeyDer: ByteArray): ByteArray =
        hmacSha256(hostNonce, hostPubKeyDer, listenerPubKeyDer)

    fun verifyCommitment(
        expectedCommitment: ByteArray,
        hostNonce: ByteArray,
        hostPubKeyDer: ByteArray,
        listenerPubKeyDer: ByteArray
    ): Boolean {
        val actual = computeCommitment(hostNonce, hostPubKeyDer, listenerPubKeyDer)
        return MessageDigest.isEqual(expectedCommitment, actual)
    }

    fun computeNumericCode(
        listenerPubKeyDer: ByteArray,
        hostPubKeyDer: ByteArray,
        listenerNonce: ByteArray,
        hostNonce: ByteArray
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(listenerPubKeyDer)
        digest.update(hostPubKeyDer)
        digest.update(listenerNonce)
        digest.update(hostNonce)
        val hash = digest.digest()
        val u32 = ((hash[0].toLong() and 0xFFL) shl 24) or
            ((hash[1].toLong() and 0xFFL) shl 16) or
            ((hash[2].toLong() and 0xFFL) shl 8) or
            (hash[3].toLong() and 0xFFL)
        return (u32 % 1_000_000L).toString().padStart(6, '0')
    }

    fun deriveSessionKeys(
        localPrivateKey: PrivateKey,
        peerPublicKeyDer: ByteArray,
        listenerNonce: ByteArray,
        hostNonce: ByteArray
    ): SessionKeys {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(localPrivateKey)
        agreement.doPhase(decodePublicKey(peerPublicKeyDer), true)
        val sharedSecret = agreement.generateSecret()

        val salt = listenerNonce + hostNonce
        val okm = hkdfSha256(
            ikm = sharedSecret,
            salt = salt,
            info = HKDF_INFO.encodeToByteArray(),
            length = KEY_BYTES * 3
        )
        return SessionKeys(
            keyHostToListener = okm.copyOfRange(0, KEY_BYTES),
            keyListenerToHost = okm.copyOfRange(KEY_BYTES, KEY_BYTES * 2),
            keyClock = okm.copyOfRange(KEY_BYTES * 2, KEY_BYTES * 3)
        )
    }

    fun hmacSha256(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        for (p in parts) mac.update(p)
        return mac.doFinal()
    }

    fun signClockPacket(keyClock: ByteArray, packetBody: ByteArray): ByteArray =
        hmacSha256(keyClock, packetBody).copyOf(CLOCK_TAG_BYTES)

    fun verifyClockPacket(keyClock: ByteArray, packetBody: ByteArray, tag: ByteArray): Boolean {
        if (tag.size != CLOCK_TAG_BYTES) return false
        return MessageDigest.isEqual(signClockPacket(keyClock, packetBody), tag)
    }

    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmacSha256(if (salt.isEmpty()) ByteArray(KEY_BYTES) else salt, ikm)
        val out = ByteArrayOutputStream(length)
        var t = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            val block = hmacSha256(prk, t, info, byteArrayOf(counter.toByte()))
            out.write(block)
            t = block
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    /**
     * Computes `contentKey = SHA-256(u64be(size) || first 1 MiB || last 1 MiB)` as lowercase hex (§5.2).
     */
    fun computeContentKey(file: File): String = RandomAccessFile(file, "r").use { computeContentKey(it.channel) }

    fun computeContentKey(channel: FileChannel): String {
        val size = channel.size()
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(ByteBuffer.allocate(8).putLong(size).array())
        digest.update(readFully(channel, 0L, minOf(size, CONTENT_SAMPLE_BYTES.toLong()).toInt()))
        if (size > CONTENT_SAMPLE_BYTES) {
            val tailLen = minOf(size - CONTENT_SAMPLE_BYTES, CONTENT_SAMPLE_BYTES.toLong()).toInt()
            digest.update(readFully(channel, size - tailLen, tailLen))
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readFully(channel: FileChannel, offset: Long, length: Int): ByteArray {
        val buffer = ByteBuffer.allocate(length)
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, offset + buffer.position()) < 0) throw EOFException("File ended early")
        }
        return buffer.array()
    }
}

/**
 * Directional AES-256-GCM frame cipher with strictly monotonic 64-bit counter (§5.1).
 * Never reuses a nonce; throws [IllegalStateException] if the counter would wrap.
 */
class SyncFrameCipher(
    key: ByteArray,
    private val directionByte: Byte
) {
    private val secretKey = SecretKeySpec(key, "AES")
    private var nextCounter: Long = 0L

    fun encrypt(plaintext: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        val counter = nextCounter
        if (counter == Long.MAX_VALUE) {
            throw IllegalStateException("SyncFrameCipher nonce counter exhausted")
        }
        nextCounter = counter + 1L
        val nonce = buildNonce(directionByte, counter)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, nonce))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        val out = ByteArray(8 + ciphertext.size)
        ByteBuffer.wrap(out).putLong(counter)
        ciphertext.copyInto(out, 8)
        return out
    }

    fun decrypt(framedCiphertext: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        if (framedCiphertext.size < 8 + 16) {
            throw SecurityException("Encrypted frame too short")
        }
        val counter = ByteBuffer.wrap(framedCiphertext, 0, 8).long
        if (counter < nextCounter) {
            throw SecurityException("Replayed or out-of-order frame counter: $counter < $nextCounter")
        }
        val nonce = buildNonce(directionByte, counter)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, nonce))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        val plaintext = cipher.doFinal(framedCiphertext, 8, framedCiphertext.size - 8)
        nextCounter = counter + 1L
        return plaintext
    }

    private fun buildNonce(direction: Byte, counter: Long): ByteArray {
        val nonce = ByteArray(12)
        nonce[0] = direction
        ByteBuffer.wrap(nonce, 4, 8).putLong(counter)
        return nonce
    }

    companion object {
        const val DIR_HOST_TO_LISTENER: Byte = 0x01
        const val DIR_LISTENER_TO_HOST: Byte = 0x02
    }
}
