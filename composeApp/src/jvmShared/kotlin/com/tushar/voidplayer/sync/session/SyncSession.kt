package com.tushar.voidplayer.sync.session

import com.tushar.voidplayer.sync.crypto.SyncCrypto
import com.tushar.voidplayer.sync.crypto.SyncFrameCipher
import com.tushar.voidplayer.sync.net.SyncConnection
import com.tushar.voidplayer.sync.protocol.SyncMessage
import com.tushar.voidplayer.sync.protocol.SyncProtocol
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

data class PendingPairApproval(
    val deviceName: String,
    val code: String,
    private val decision: CompletableFuture<Boolean>
) {
    fun approve() = decision.complete(true)
    fun deny() = decision.complete(false)
}

/**
 * Performs the host-side ECDH P-256 + numeric-comparison handshake over [SyncConnection] (§6.1).
 * Returns derived [SyncCrypto.SessionKeys] and enables encrypted transport, or `null` if denied/invalid.
 */
object SyncHandshake {
    private const val APPROVAL_WAIT_MS = 70_000
    private const val SESSION_TIMEOUT_MS = 30_000

    fun performHostHandshake(
        conn: SyncConnection,
        sessionName: String,
        isPlaying: Boolean,
        onApprovalRequired: (PendingPairApproval) -> Unit,
        approvalTimeoutSec: Long = 60L
    ): Pair<String, SyncCrypto.SessionKeys>? {
        val hello = conn.receive() as? SyncMessage.Hello ?: return null
        conn.send(SyncMessage.HelloAck(SyncProtocol.PROTO_VERSION, sessionName, isPlaying))
        if (hello.protoVersion != SyncProtocol.PROTO_VERSION) return null

        val init = conn.receive() as? SyncMessage.KeyExchangeInit ?: return null
        val hostPair = SyncCrypto.generateEphemeralKeyPair()
        val pkH = hostPair.public.encoded
        val pkL = init.publicKeyDer
        val nH = SyncCrypto.generateNonce()
        val commitment = SyncCrypto.computeCommitment(nH, pkH, pkL)
        conn.send(SyncMessage.KeyExchangeResponse(pkH, commitment))

        val nonceMsg = conn.receive() as? SyncMessage.KeyExchangeNonce ?: return null
        val nL = nonceMsg.nonce
        if (nL.size != SyncCrypto.NONCE_BYTES) return null
        conn.send(SyncMessage.KeyExchangeReveal(nH))

        val code = SyncCrypto.computeNumericCode(pkL, pkH, nL, nH)
        val keys = SyncCrypto.deriveSessionKeys(hostPair.private, pkL, nL, nH)
        conn.enableEncryption(
            rxKey = keys.keyListenerToHost,
            rxDir = SyncFrameCipher.DIR_LISTENER_TO_HOST,
            txKey = keys.keyHostToListener,
            txDir = SyncFrameCipher.DIR_HOST_TO_LISTENER
        )

        val joinReq = conn.receive() as? SyncMessage.JoinRequest ?: return null
        val decision = CompletableFuture<Boolean>()
        onApprovalRequired(PendingPairApproval(joinReq.deviceName, code, decision))
        val accepted = runCatching { decision.get(approvalTimeoutSec, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!accepted) {
            conn.send(SyncMessage.JoinResult(false, "Denied by host", ""))
            return null
        }
        val listenerId = "listener-${java.util.UUID.randomUUID().toString().take(8)}"
        conn.send(SyncMessage.JoinResult(true, "Accepted", listenerId))
        return listenerId to keys
    }

    fun performListenerHandshake(
        conn: SyncConnection,
        appVersion: String,
        deviceName: String,
        platform: String,
        onNumericCode: (String) -> Unit
    ): Pair<SyncMessage.JoinResult, SyncCrypto.SessionKeys>? {
        conn.send(SyncMessage.Hello(SyncProtocol.PROTO_VERSION, appVersion, deviceName, platform))
        val ack = conn.receive() as? SyncMessage.HelloAck ?: return null
        if (ack.protoVersion != SyncProtocol.PROTO_VERSION) return null

        val listenerPair = SyncCrypto.generateEphemeralKeyPair()
        val pkL = listenerPair.public.encoded
        val nL = SyncCrypto.generateNonce()
        conn.send(SyncMessage.KeyExchangeInit(pkL))

        val resp = conn.receive() as? SyncMessage.KeyExchangeResponse ?: return null
        val pkH = resp.publicKeyDer
        val commitment = resp.commitment
        conn.send(SyncMessage.KeyExchangeNonce(nL))

        val reveal = conn.receive() as? SyncMessage.KeyExchangeReveal ?: return null
        val nH = reveal.nonce
        if (nH.size != SyncCrypto.NONCE_BYTES) {
            throw SecurityException("Invalid host nonce length: ${nH.size}")
        }
        if (!SyncCrypto.verifyCommitment(commitment, nH, pkH, pkL)) {
            throw SecurityException("Host commitment verification failed")
        }

        // Comparing this number on both screens is what proves who the host is.
        onNumericCode(SyncCrypto.computeNumericCode(pkL, pkH, nL, nH))

        val keys = SyncCrypto.deriveSessionKeys(listenerPair.private, pkH, nL, nH)
        conn.enableEncryption(
            rxKey = keys.keyHostToListener,
            rxDir = SyncFrameCipher.DIR_HOST_TO_LISTENER,
            txKey = keys.keyListenerToHost,
            txDir = SyncFrameCipher.DIR_LISTENER_TO_HOST
        )

        conn.send(SyncMessage.JoinRequest(deviceName))
        conn.setReadTimeout(APPROVAL_WAIT_MS) // Longer than the host's approval dialog stays open.
        val result = conn.receive() as? SyncMessage.JoinResult ?: return null
        conn.setReadTimeout(SESSION_TIMEOUT_MS)
        return if (result.accepted) result to keys else null
    }
}

/**
 * Disk-backed LRU cache for received tracks under `cache/sync/<contentKey>.bin` (§5.3).
 * In-flight downloads write to `<contentKey>.bin.part` and are atomically renamed on completion
 * after verifying the content key, so interrupted transfers are never mistaken for complete files.
 */
class DiskChunkCache(
    private val cacheDir: File,
    private val maxCacheBytes: Long = MAX_BYTES
) {
    init {
        cacheDir.mkdirs()
    }

    fun isValidContentKey(contentKey: String): Boolean =
        contentKey.length == 64 && contentKey.all { it in '0'..'9' || it in 'a'..'f' }

    fun fileFor(contentKey: String): File {
        require(isValidContentKey(contentKey)) { "Invalid contentKey" }
        return File(cacheDir, "$contentKey.bin")
    }

    fun partFileFor(contentKey: String): File {
        require(isValidContentKey(contentKey)) { "Invalid contentKey" }
        return File(cacheDir, "$contentKey.bin.part")
    }

    fun isComplete(contentKey: String, sizeBytes: Long): Boolean {
        if (!isValidContentKey(contentKey) || sizeBytes <= 0L) return false
        val file = fileFor(contentKey)
        return file.isFile && file.length() == sizeBytes && runCatching {
            SyncCrypto.computeContentKey(file) == contentKey
        }.getOrDefault(false)
    }

    fun resetTrack(contentKey: String) {
        if (!isValidContentKey(contentKey)) return
        runCatching { fileFor(contentKey).delete() }
        runCatching { partFileFor(contentKey).delete() }
    }

    fun writeChunk(contentKey: String, offset: Long, bytes: ByteArray) {
        val target = partFileFor(contentKey)
        RandomAccessFile(target, "rw").use { raf ->
            raf.seek(offset)
            raf.write(bytes)
        }
    }

    fun markComplete(contentKey: String, expectedSizeBytes: Long): Boolean {
        if (!isValidContentKey(contentKey) || expectedSizeBytes <= 0L) return false
        val part = partFileFor(contentKey)
        val final = fileFor(contentKey)
        if (!part.isFile || part.length() != expectedSizeBytes) {
            runCatching { part.delete() }
            return false
        }
        val matches = runCatching { SyncCrypto.computeContentKey(part) == contentKey }.getOrDefault(false)
        if (!matches) {
            runCatching { part.delete() }
            return false
        }
        val moved = try {
            java.nio.file.Files.move(
                part.toPath(),
                final.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
            true
        } catch (_: Exception) {
            try {
                java.nio.file.Files.move(
                    part.toPath(),
                    final.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
                true
            } catch (_: Exception) {
                part.renameTo(final)
            }
        }
        if (!moved) return false
        final.setLastModified(System.currentTimeMillis())
        enforceLruLimit(exclude = final)
        return true
    }

    fun clearAll() {
        cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    companion object {
        const val MAX_BYTES = 500L * 1024L * 1024L
    }

    private fun enforceLruLimit(exclude: File) {
        val files = cacheDir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxCacheBytes) return
        for (old in files.sortedBy { it.lastModified() }) {
            if (old == exclude) continue
            val len = old.length()
            if (old.delete()) {
                total -= len
                if (total <= maxCacheBytes) break
            }
        }
    }
}
