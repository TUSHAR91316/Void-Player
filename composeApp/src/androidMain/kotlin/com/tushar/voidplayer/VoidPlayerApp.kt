package com.tushar.voidplayer

import android.app.Application
import com.tushar.voidplayer.player.AndroidAudioPlayer
import com.tushar.voidplayer.data.AndroidSongRepository
import com.tushar.voidplayer.data.LibraryStore
import kotlinx.coroutines.launch

class VoidPlayerApp : Application() {
    
    lateinit var player: AndroidAudioPlayer
        private set
        
    lateinit var repository: AndroidSongRepository
        private set

    lateinit var libraryStore: LibraryStore
        private set

    lateinit var listenTogether: com.tushar.voidplayer.sync.session.ListenTogetherManager
        private set

    private lateinit var nsdDiscovery: com.tushar.voidplayer.sync.NsdDiscovery

    override fun onCreate() {
        super.onCreate()
        instance = this
        AndroidBuildInfo.init(this)
        com.tushar.voidplayer.utils.LrclibApi.appVersion = AndroidBuildInfo.versionName
        player = AndroidAudioPlayer(this)
        repository = AndroidSongRepository(this, onSongLinksMoved = player::reloadListeningStats)
        libraryStore = LibraryStore(repository)
        nsdDiscovery = com.tushar.voidplayer.sync.NsdDiscovery(this)
        val db = com.tushar.voidplayer.data.VoidDatabaseHelper.getInstance(this)
        val discoveredFlow = kotlinx.coroutines.flow.MutableStateFlow<List<com.tushar.voidplayer.sync.session.SyncSessionEntry>>(emptyList())
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch {
            nsdDiscovery.sessions.collect { list ->
                discoveredFlow.value = list.map { s ->
                    com.tushar.voidplayer.sync.session.SyncSessionEntry(
                        id = s.sessionId.ifBlank { s.serviceName },
                        sessionName = s.sessionName,
                        hostAddress = s.host.hostAddress.orEmpty(),
                        port = s.port,
                        isPlaying = s.isPlaying
                    )
                }
            }
        }
        /** Reading the file is slow, so the result is kept until the next library scan. */
        fun contentKey(songId: Long, uri: String): String? = db.getContentKey(songId) ?: runCatching {
            contentResolver.openFileDescriptor(android.net.Uri.parse(uri), "r")?.use { fd ->
                java.io.FileInputStream(fd.fileDescriptor).use { com.tushar.voidplayer.sync.crypto.SyncCrypto.computeContentKey(it.channel) }
            }
        }.getOrNull()?.also { db.setContentKey(songId, it) }
        listenTogether = com.tushar.voidplayer.sync.session.ListenTogetherManager(
            player = player,
            deviceNameDefault = android.os.Build.MODEL ?: "Android",
            platformName = "android",
            appVersion = AndroidBuildInfo.versionName,
            syncDataDir = java.io.File(cacheDir, "sync"),
            nanoClock = { android.os.SystemClock.elapsedRealtimeNanos() },
            playerContext = kotlinx.coroutines.Dispatchers.Main.immediate,
            getContentKey = { song -> contentKey(song.id, song.uri) },
            findLocalTrack = { entry ->
                val cached = db.findSongUriByContentKey(entry.contentKey)?.takeIf { uriStr ->
                    runCatching {
                        contentResolver.openFileDescriptor(android.net.Uri.parse(uriStr), "r")?.use { true } ?: false
                    }.getOrDefault(false)
                }
                cached ?: db.findSongsByTitle(entry.title)
                    .firstOrNull { (id, uri) -> contentKey(id, uri) == entry.contentKey }?.second
            },
            getTrackSizeBytes = { song ->
                runCatching {
                    val uri = android.net.Uri.parse(song.uri)
                    contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
                }.getOrDefault(0L)
            },
            openTrackSlice = { song, offset, len ->
                runCatching {
                    val uri = android.net.Uri.parse(song.uri)
                    contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        java.io.FileInputStream(pfd.fileDescriptor).use { fis ->
                            val channel = fis.channel
                            val buf = java.nio.ByteBuffer.allocate(len)
                            var pos = offset
                            while (buf.hasRemaining()) {
                                val r = channel.read(buf, pos)
                                if (r <= 0) break
                                pos += r
                            }
                            if (buf.position() == len) buf.array() else buf.array().copyOf(buf.position())
                        }
                    }
                }.getOrNull()
            },
            onAdvertiseHost = { port, name, id, playing ->
                nsdDiscovery.registerHost(port, name, id, playing)
            },
            onUnadvertiseHost = { nsdDiscovery.unregisterHost() },
            onStartDiscovery = { nsdDiscovery.startDiscovery() },
            onStopDiscovery = { nsdDiscovery.stopDiscovery() },
            externalDiscoveredSessions = discoveredFlow
        )
    }

    companion object {
        lateinit var instance: VoidPlayerApp
            private set
    }
}
