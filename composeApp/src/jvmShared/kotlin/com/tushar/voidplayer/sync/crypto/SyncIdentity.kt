package com.tushar.voidplayer.sync.crypto

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

data class RememberedPeer(
    val peerId: String,
    val deviceName: String,
    val publicKeyBase64: String,
    val addedEpochMs: Long
) {
    val publicKeyDer: ByteArray get() = Base64.getDecoder().decode(publicKeyBase64)
}

interface SyncIdentity {
    val publicKeyDer: ByteArray
    fun signTranscript(transcript: ByteArray): ByteArray
}

object SyncIdentityCrypto {
    fun verifyPeerSignature(peerPubDer: ByteArray, transcript: ByteArray, signatureBytes: ByteArray): Boolean {
        return runCatching {
            val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerPubDer))
            val sig = Signature.getInstance("SHA256withECDSA")
            sig.initVerify(pub)
            sig.update(transcript)
            sig.verify(signatureBytes)
        }.getOrDefault(false)
    }

    fun fingerprintHex(publicKeyDer: ByteArray): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(publicKeyDer)
        return hash.take(8).joinToString("") { "%02x".format(it) }
    }
}

/**
 * File-backed ECDSA P-256 long-term identity for Linux/JVM (and fallback) with 0600 permissions (§6.2).
 */
class FileSyncIdentity(private val keyDir: File) : SyncIdentity {
    private val keyPair: KeyPair = loadOrCreate()

    override val publicKeyDer: ByteArray get() = keyPair.public.encoded

    override fun signTranscript(transcript: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(keyPair.private)
        sig.update(transcript)
        return sig.sign()
    }

    private fun loadOrCreate(): KeyPair {
        keyDir.mkdirs()
        val privFile = File(keyDir, "identity.key")
        val pubFile = File(keyDir, "identity.pub")
        if (privFile.exists() && pubFile.exists()) {
            val loaded = runCatching {
                val kf = KeyFactory.getInstance("EC")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                val pub = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
                KeyPair(pub, priv)
            }.getOrNull()
            if (loaded != null) return loaded
        }

        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        val created = gen.generateKeyPair()
        privFile.writeBytes(created.private.encoded)
        pubFile.writeBytes(created.public.encoded)
        restrictPermissions(privFile)
        return created
    }

    private fun restrictPermissions(file: File) {
        runCatching {
            val perms = setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
            Files.setPosixFilePermissions(file.toPath(), perms)
        }
    }
}

/**
 * Persisted list of remembered Listen Together devices (§2.3, §6.2).
 */
class RememberedDevicesStore(private val storeFile: File) {
    private val lock = Any()
    private val peers = LinkedHashMap<String, RememberedPeer>()

    init {
        load()
    }

    fun list(): List<RememberedPeer> = synchronized(lock) { peers.values.toList() }

    fun findByPublicKey(publicKeyDer: ByteArray): RememberedPeer? {
        val id = SyncIdentityCrypto.fingerprintHex(publicKeyDer)
        return synchronized(lock) { peers[id] }
    }

    fun remember(deviceName: String, publicKeyDer: ByteArray) {
        val id = SyncIdentityCrypto.fingerprintHex(publicKeyDer)
        val entry = RememberedPeer(
            peerId = id,
            deviceName = deviceName,
            publicKeyBase64 = Base64.getEncoder().encodeToString(publicKeyDer),
            addedEpochMs = System.currentTimeMillis()
        )
        synchronized(lock) {
            peers[id] = entry
            saveLocked()
        }
    }

    fun forget(peerId: String) {
        synchronized(lock) {
            if (peers.remove(peerId) != null) saveLocked()
        }
    }

    private fun load() {
        if (!storeFile.exists()) return
        synchronized(lock) {
            peers.clear()
            runCatching {
                storeFile.readLines(Charsets.UTF_8).forEach { line ->
                    val parts = line.split('\t')
                    if (parts.size >= 4) {
                        val peer = RememberedPeer(
                            peerId = parts[0],
                            deviceName = parts[1],
                            publicKeyBase64 = parts[2],
                            addedEpochMs = parts[3].toLongOrNull() ?: 0L
                        )
                        peers[peer.peerId] = peer
                    }
                }
            }
        }
    }

    private fun saveLocked() {
        storeFile.parentFile?.mkdirs()
        val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
        val content = peers.values.joinToString("\n") { p ->
            val safeName = p.deviceName.replace('\t', ' ').replace('\n', ' ')
            "${p.peerId}\t$safeName\t${p.publicKeyBase64}\t${p.addedEpochMs}"
        }
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(storeFile)) {
            storeFile.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }
}

/**
 * Android Keystore-backed ECDSA P-256 identity (non-exportable private key on API 26+) (§6.2).
 */
object AndroidKeystoreIdentityFactory {
    fun createOrLoad(alias: String = "voidplayer_sync_identity"): SyncIdentity {
        return runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!ks.containsAlias(alias)) {
                val kpg = KeyPairGenerator.getInstance("EC", "AndroidKeyStore")
                val specClass = Class.forName("android.security.keystore.KeyGenParameterSpec\$Builder")
                val purposeSign = 4 // KeyProperties.PURPOSE_SIGN
                val purposeVerify = 8 // KeyProperties.PURPOSE_VERIFY
                val builder = specClass
                    .getConstructor(String::class.java, Int::class.javaPrimitiveType)
                    .newInstance(alias, purposeSign or purposeVerify)
                specClass.getMethod("setDigests", Array<String>::class.java)
                    .invoke(builder, arrayOf("SHA-256"))
                specClass.getMethod("setAlgorithmParameterSpec", java.security.spec.AlgorithmParameterSpec::class.java)
                    .invoke(builder, ECGenParameterSpec("secp256r1"))
                val spec = specClass.getMethod("build").invoke(builder) as java.security.spec.AlgorithmParameterSpec
                kpg.initialize(spec)
                kpg.generateKeyPair()
            }
            val entry = ks.getEntry(alias, null) as KeyStore.PrivateKeyEntry
            val priv: PrivateKey = entry.privateKey
            val pubDer: ByteArray = entry.certificate.publicKey.encoded
            object : SyncIdentity {
                override val publicKeyDer: ByteArray = pubDer
                override fun signTranscript(transcript: ByteArray): ByteArray {
                    val sig = Signature.getInstance("SHA256withECDSA")
                    sig.initSign(priv)
                    sig.update(transcript)
                    return sig.sign()
                }
            }
        }.getOrElse {
            throw IllegalStateException("AndroidKeyStore EC identity unavailable", it)
        }
    }
}
