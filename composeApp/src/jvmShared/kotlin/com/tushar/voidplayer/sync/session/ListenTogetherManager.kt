package com.tushar.voidplayer.sync.session

import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.player.AudioPlayer
import com.tushar.voidplayer.sync.clock.ClockSample
import com.tushar.voidplayer.sync.clock.ClockSync
import com.tushar.voidplayer.sync.crypto.SyncCrypto
import com.tushar.voidplayer.sync.net.SyncConnection
import com.tushar.voidplayer.sync.net.SyncServer
import com.tushar.voidplayer.sync.net.UdpClockChannel
import com.tushar.voidplayer.sync.protocol.HaveStatus
import com.tushar.voidplayer.sync.protocol.SyncMessage
import com.tushar.voidplayer.sync.protocol.SyncQueueEntry
import com.tushar.voidplayer.sync.schedule.PlaybackTimeline
import com.tushar.voidplayer.sync.schedule.SyncController
import com.tushar.voidplayer.sync.schedule.SyncCorrection
import com.tushar.voidplayer.sync.schedule.SyncablePlayer
import com.tushar.voidplayer.sync.transfer.ChunkStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs

/**
 * Shared JVM/Android Listen Together session coordinator (§2, §3, §8, §9).
 */
class ListenTogetherManager(
    private val player: AudioPlayer,
    private val deviceNameDefault: String,
    private val platformName: String,
    private val appVersion: String,
    syncDataDir: File,
    private val nanoClock: () -> Long = { System.nanoTime() },
    /** Where the player may be called from. ExoPlayer needs the main thread. */
    private val playerContext: CoroutineContext = EmptyCoroutineContext,
    /** Null when the file cannot be read, and then the song is not offered. */
    private val getContentKey: (Song) -> String? = { song ->
        File(song.uri).takeIf { it.isFile }?.let { SyncCrypto.computeContentKey(it) }
    },
    /** URI of this device's own copy of the host's song, or null. */
    private val findLocalTrack: (SyncQueueEntry) -> String? = { null },
    private val openTrackSlice: (Song, Long, Int) -> ByteArray? = { song, offset, len ->
        val f = File(song.uri)
        if (f.exists() && f.isFile) {
            RandomAccessFile(f, "r").use { raf ->
                raf.seek(offset)
                val avail = minOf(len.toLong(), (raf.length() - offset).coerceAtLeast(0L)).toInt()
                ByteArray(avail).also { raf.readFully(it) }
            }
        } else null
    },
    private val getTrackSizeBytes: (Song) -> Long = { song ->
        val f = File(song.uri)
        if (f.exists() && f.isFile) f.length() else 0L
    },
    private val onAdvertiseHost: (port: Int, sessionName: String, sessionId: String, isPlaying: Boolean) -> Unit = { _, _, _, _ -> },
    private val onUnadvertiseHost: () -> Unit = {},
    private val onStartDiscovery: () -> Unit = {},
    private val onStopDiscovery: () -> Unit = {},
    externalDiscoveredSessions: StateFlow<List<SyncSessionEntry>>? = null,
    private val bindAddress: InetAddress? = null
) : ListenTogetherController, Closeable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncPlayer = player as? SyncablePlayer
    private val diskCache = DiskChunkCache(File(syncDataDir, "cache"))

    private val _role = MutableStateFlow(SyncRole.OFF)
    override val role: StateFlow<SyncRole> = _role.asStateFlow()

    private val _sessionName = MutableStateFlow(deviceNameDefault.take(32).ifBlank { "Void Player" })
    override val sessionName: StateFlow<String> = _sessionName.asStateFlow()

    private val _hostAddressDisplay = MutableStateFlow<String?>(null)
    override val hostAddressDisplay: StateFlow<String?> = _hostAddressDisplay.asStateFlow()

    private val _connectedDevices = MutableStateFlow<List<SyncDeviceStatus>>(emptyList())
    override val connectedDevices: StateFlow<List<SyncDeviceStatus>> = _connectedDevices.asStateFlow()

    override val discoveredSessions: StateFlow<List<SyncSessionEntry>> =
        externalDiscoveredSessions ?: MutableStateFlow(emptyList())

    private val _pendingHostApproval = MutableStateFlow<PendingJoinPrompt?>(null)
    override val pendingHostApproval: StateFlow<PendingJoinPrompt?> = _pendingHostApproval.asStateFlow()

    private val _listenerCode = MutableStateFlow<String?>(null)
    override val listenerCode: StateFlow<String?> = _listenerCode.asStateFlow()

    private val _hostName = MutableStateFlow<String?>(null)
    override val hostName: StateFlow<String?> = _hostName.asStateFlow()

    private val _syncStatusText = MutableStateFlow<String?>(null)
    override val syncStatusText: StateFlow<String?> = _syncStatusText.asStateFlow()

    private val _outputDelayMs = MutableStateFlow(0)
    override val outputDelayMs: StateFlow<Int> = _outputDelayMs.asStateFlow()

    private val _keepReceivedSongs = MutableStateFlow(false)
    override val keepReceivedSongs: StateFlow<Boolean> = _keepReceivedSongs.asStateFlow()

    private val _telemetryHistory = MutableStateFlow<List<SyncTelemetryPoint>>(emptyList())
    override val telemetryHistory: StateFlow<List<SyncTelemetryPoint>> = _telemetryHistory.asStateFlow()

    private val queueVersion = AtomicLong(1L)
    private var server: SyncServer? = null
    private var clockChannel: UdpClockChannel? = null
    private var hostAcceptJob: Job? = null
    private var hostClockJob: Job? = null
    private var listenerJob: Job? = null
    @Volatile private var listenerConn: SyncConnection? = null
    /** Tells a session that ends late that a newer one already owns the UI state. */
    private val sessionCounter = AtomicInteger()

    private class ConnectedListener(val conn: SyncConnection, @Volatile var status: SyncDeviceStatus)

    /** Devices waiting for approval, oldest first. The UI shows one at a time. */
    private val waitingJoins = ArrayList<PendingJoinPrompt>()

    private fun updateWaitingJoins(change: ArrayList<PendingJoinPrompt>.() -> Unit) = synchronized(waitingJoins) {
        waitingJoins.change()
        _pendingHostApproval.value = waitingJoins.firstOrNull()
    }

    private val listeners = ConcurrentHashMap<String, ConnectedListener>()
    private val pendingConnections = ConcurrentHashMap.newKeySet<SyncConnection>()
    private val clockKeysByIp = ConcurrentHashMap<InetAddress, CopyOnWriteArrayList<ByteArray>>()

    override fun startHostSession(name: String?) {
        stopSession()
        if (!name.isNullOrBlank()) _sessionName.value = name.trim().take(32)
        val srv = SyncServer(bindAddress)
        val udp = try {
            UdpClockChannel(srv.port, nanoClock, bindAddress)
        } catch (t: Throwable) {
            srv.close()
            throw t
        }
        server = srv
        clockChannel = udp

        val sessionId = java.util.UUID.randomUUID().toString().replace("-", "").take(8)
        val ip = findLanIpv4Address() ?: "127.0.0.1"
        _hostAddressDisplay.value = "$ip:${srv.port}"
        _role.value = SyncRole.HOST
        _syncStatusText.value = "Waiting for devices…"
        onAdvertiseHost(srv.port, _sessionName.value, sessionId, player.isPlaying.value)

        hostClockJob = scope.launch {
            while (isActive) {
                runCatching {
                    udp.respondOnce { addr, _, body, tag ->
                        clockKeysByIp[addr]?.firstOrNull { SyncCrypto.verifyClockPacket(it, body, tag) }
                    }
                }
            }
        }

        hostAcceptJob = scope.launch {
            while (isActive && !srv.isClosed) {
                val conn = runCatching { srv.acceptIfAllowed() }.getOrNull()
                if (conn == null) {
                    delay(50L) // One refused device must not end the session for the others.
                    continue
                }
                if (listeners.size >= MAX_LISTENERS) {
                    runCatching {
                        conn.send(SyncMessage.JoinResult(false, "Session full (max $MAX_LISTENERS listeners)", ""))
                        conn.close()
                    }
                    srv.releaseConnectionSlot()
                    continue
                }
                launch { handleHostClient(srv, conn) }
            }
        }
    }

    private suspend fun handleHostClient(srv: SyncServer, conn: SyncConnection) {
        var listenerId: String? = null
        var clockKey: ByteArray? = null
        var prompt: PendingJoinPrompt? = null
        var updates: Job? = null
        val remoteIp = conn.remoteAddress
        val ipStr = remoteIp.hostAddress.orEmpty()
        pendingConnections.add(conn)
        try {
            val handshake = SyncHandshake.performHostHandshake(
                conn = conn,
                sessionName = _sessionName.value,
                isPlaying = player.isPlaying.value,
                onApprovalRequired = { pending ->
                    val waiting = PendingJoinPrompt(
                        deviceName = pending.deviceName,
                        code = pending.code,
                        approve = { pending.approve() },
                        deny = { pending.deny() }
                    )
                    prompt = waiting
                    updateWaitingJoins { add(waiting) }
                }
            )
            pendingConnections.remove(conn)
            updateWaitingJoins { remove(prompt) }
            if (handshake == null) {
                if (!srv.isClosed) srv.recordAuthFailure(ipStr)
                conn.close()
                return
            }

            srv.clearAuthFailures(ipStr)
            val (id, keys) = handshake
            listenerId = id
            clockKey = keys.keyClock
            clockKeysByIp.computeIfAbsent(remoteIp) { CopyOnWriteArrayList() }.add(keys.keyClock)

            listeners[id] = ConnectedListener(conn, SyncDeviceStatus(id, prompt?.deviceName.orEmpty(), "Syncing", 0f, 0f, 0))
            publishDeviceList()
            if (srv.isClosed) return // Approved just as the session was stopped.
            updates = scope.launch { sendUpdates(conn) }

            while (!Thread.currentThread().isInterrupted) {
                val msg = conn.receive() ?: break
                when (msg) {
                    is SyncMessage.ChunkRequest -> serveChunk(conn, msg)
                    // The current song has arrived, so send the next one ahead of time.
                    is SyncMessage.Ready -> if (msg.trackId == player.currentSong.value?.id) {
                        upcomingSongs().getOrNull(1)?.let { offerTrack(conn, it) }
                    }
                    is SyncMessage.Report -> {
                        listeners[id]?.let { entry ->
                            entry.status = entry.status.copy(
                                state = if (abs(msg.measuredErrorMs) <= IN_SYNC_MS && msg.rttMs >= 0f && msg.rttMs < IN_SYNC_MS) "In sync" else "Syncing",
                                offsetMs = msg.measuredErrorMs,
                                jitterMs = msg.rttMs, // Listeners send the jitter in this field.
                                outputDelayMs = msg.outputDelayMs
                            )
                            publishDeviceList()
                        }
                    }
                    is SyncMessage.Bye -> break
                    else -> Unit
                }
            }
        } catch (_: Throwable) {
            // Connection dropped
        } finally {
            pendingConnections.remove(conn)
            updateWaitingJoins { remove(prompt) }
            if (listenerId != null) {
                listeners.remove(listenerId)
                publishDeviceList()
            }
            // Only its own key: another device behind the same NAT may still be connected.
            if (clockKey != null) {
                clockKeysByIp[remoteIp]?.let { list ->
                    list.remove(clockKey)
                    if (list.isEmpty()) clockKeysByIp.remove(remoteIp, list)
                }
            }
            conn.close()
            updates?.cancel()
            srv.releaseConnectionSlot()
        }
    }

    /** The current song and the next few. A whole library can be queued, so never send all of it. */
    private fun upcomingSongs(): List<Song> {
        val current = player.currentSong.value ?: return emptyList()
        val queue = player.currentQueue.value
        val index = queue.indexOfFirst { it.id == current.id }
        return if (index < 0) listOf(current) else listOf(current) + queue.drop(index + 1).take(UPCOMING_SONGS)
    }

    private suspend fun sendCurrentTrack(conn: SyncConnection) {
        val songs = upcomingSongs()
        val entries = songs.mapNotNull { s ->
            contentKeyOf(s)?.let { SyncQueueEntry(s.id, s.title, s.artist, s.album, s.duration, it) }
        }
        conn.send(SyncMessage.Queue(queueVersion.incrementAndGet(), entries))
        songs.firstOrNull()?.let { offerTrack(conn, it) }
        conn.send(buildStateMessage())
    }

    private fun offerTrack(conn: SyncConnection, song: Song) {
        val key = contentKeyOf(song) ?: return
        val size = getTrackSizeBytes(song)
        if (size > 0L) conn.send(SyncMessage.TrackOffer(song.id, key, size, "audio/*"))
    }

    private fun contentKeyOf(song: Song): String? = runCatching { getContentKey(song) }.getOrNull()

    private fun serveChunk(conn: SyncConnection, req: SyncMessage.ChunkRequest) {
        val song = player.currentQueue.value.firstOrNull { it.id == req.trackId }
            ?: player.currentSong.value?.takeIf { it.id == req.trackId }
        val bytes = song?.let { runCatching { openTrackSlice(it, req.offset, req.length) }.getOrNull() }
        // An empty chunk says the song is not available, for example because it left the queue.
        conn.send(SyncMessage.Chunk(req.trackId, req.offset, bytes ?: ByteArray(0)))
    }

    /**
     * Keeps one device up to date. Each device has its own loop, because sending to one that lost its
     * Wi-Fi can block for a long time.
     */
    private suspend fun sendUpdates(conn: SyncConnection) {
        var sentTrack = player.currentSong.value?.id
        var sentPlaying = player.isPlaying.value
        try {
            sendCurrentTrack(conn)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
        var tick = 0
        while (true) {
            delay(HOST_TICK_MS) // Also ends the loop once the device is gone.
            val track = player.currentSong.value?.id
            val playing = player.isPlaying.value
            try {
                if (track != sentTrack) {
                    sendCurrentTrack(conn)
                } else if (playing != sentPlaying || ++tick % HOST_TICKS_PER_STATE == 0) {
                    // The regular state also carries seeks and speed changes.
                    conn.send(buildStateMessage())
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
            sentTrack = track
            sentPlaying = playing
        }
    }

    private suspend fun buildStateMessage(): SyncMessage.State = withContext(playerContext) {
        SyncMessage.State(
            trackId = player.currentSong.value?.id ?: -1L,
            isPlaying = player.isPlaying.value,
            anchorHostNanos = nanoClock(),
            anchorPositionMs = syncPlayer?.livePositionMs() ?: player.currentPosition.value,
            rate = player.playbackSpeed.value,
            queueVersion = queueVersion.get()
        )
    }

    private fun publishDeviceList() {
        _connectedDevices.value = listeners.values.map { it.status }.sortedBy { it.listenerId }
    }

    override fun stopSession() {
        if (_role.value == SyncRole.LISTENER) {
            leaveSession()
            return
        }
        sessionCounter.incrementAndGet()
        hostAcceptJob?.cancel()
        hostClockJob?.cancel()
        hostAcceptJob = null
        hostClockJob = null
        server?.close() // Before the devices, so one that joins right now sees it.
        server = null
        // No goodbye: sending one waits for a device that lost its Wi-Fi, and closing already tells the others.
        synchronized(waitingJoins) {
            waitingJoins.forEach { it.deny() }
            waitingJoins.clear()
            _pendingHostApproval.value = null
        }
        pendingConnections.forEach { it.close() }
        pendingConnections.clear()
        listeners.values.forEach { it.conn.close() }
        listeners.clear()
        clockKeysByIp.clear()
        _connectedDevices.value = emptyList()
        _hostAddressDisplay.value = null
        onUnadvertiseHost()
        clockChannel?.close()
        clockChannel = null
        _role.value = SyncRole.OFF
        _syncStatusText.value = null
    }

    override fun setSessionName(name: String) {
        _sessionName.value = name.trim().take(32).ifBlank { "Void Player" }
    }

    override fun removeDevice(listenerId: String) {
        listeners.remove(listenerId)?.let { entry ->
            entry.conn.close()
            publishDeviceList()
        }
    }

    override fun startDiscovery() = onStartDiscovery()
    override fun stopDiscovery() = onStopDiscovery()

    override fun joinSession(host: String, port: Int) {
        stopSession()
        val syncPlayer = syncPlayer ?: return
        val session = sessionCounter.incrementAndGet()
        val previous = listenerJob
        _role.value = SyncRole.LISTENER
        _hostName.value = "$host:$port"
        _syncStatusText.value = "Connecting…"
        listenerJob = scope.launch {
            previous?.join() // Let it finish putting the player back.
            var endMessage: String? = "Session ended"
            try {
                endMessage = follow(host, port, syncPlayer)
            } catch (_: Exception) {
                // Connection lost or left by the user.
            } finally {
                if (sessionCounter.get() == session) resetListenerState(endMessage)
            }
        }
    }

    override fun leaveSession() {
        sessionCounter.incrementAndGet()
        listenerJob?.cancel()
        // Cancelling does not interrupt a blocking read, but closing the socket does.
        runCatching { listenerConn?.close() }
        resetListenerState(null)
    }

    private fun resetListenerState(message: String?) {
        _listenerCode.value = null
        _hostName.value = null
        _role.value = SyncRole.OFF
        _syncStatusText.value = message
    }

    /** Follows a host until the session ends and returns the text to show then. */
    private suspend fun follow(host: String, port: Int, syncPlayer: SyncablePlayer): String {
        val conn = try {
            SyncConnection.connect(host, port)
        } catch (_: java.io.IOException) {
            return "Could not connect to $host:$port"
        }
        listenerConn = conn
        val savedQueue = player.currentQueue.value
        val savedSong = player.currentSong.value
        var savedPosition = player.currentPosition.value
        try {
            withContext(playerContext) { syncPlayer.livePositionMs() }?.let { savedPosition = it }
            currentCoroutineContext().ensureActive()
            val (_, keys) = SyncHandshake.performListenerHandshake(
                conn = conn,
                appVersion = appVersion,
                deviceName = _sessionName.value,
                platform = platformName,
                onNumericCode = { code -> _listenerCode.value = code }
            ) ?: return "The host did not accept this device"
            _listenerCode.value = null
            _syncStatusText.value = "Connected · Syncing clock…"
            return runFollower(Follower(conn, syncPlayer), conn, InetAddress.getByName(host), port, keys.keyClock)
        } finally {
            conn.close()
            withContext(NonCancellable + playerContext) {
                syncPlayer.stopFollowing(savedQueue, savedSong, savedPosition)
            }
            if (!_keepReceivedSongs.value) diskCache.clearAll()
        }
    }

    private suspend fun runFollower(
        follower: Follower, conn: SyncConnection, host: InetAddress, port: Int, keyClock: ByteArray
    ): String = UdpClockChannel(0, nanoClock).use { udp ->
        coroutineScope {
            launch {
                var pings = 0
                while (isActive) {
                    runCatching {
                        udp.sendPing(host, port, keyClock)
                        udp.receivePong(keyClock, host, port)?.let(follower::recordClock)
                    }
                    delay(if (++pings < ClockSync.BURST_SIZE) 30L else 500L)
                }
            }
            launch {
                while (follower.step()) delay(250L)
                conn.close() // The user picked a song of their own.
            }
            launch {
                while (isActive) {
                    delay(2_000L)
                    runCatching { conn.send(follower.report()) }
                }
            }
            try {
                var message: String? = null
                while (message == null) {
                    ensureActive() // A blocking read does not notice that another part failed.
                    message = when (val msg = conn.receive()) {
                        null, is SyncMessage.Bye -> "The host ended the session"
                        is SyncMessage.Kick -> "Removed by the host"
                        else -> { follower.onMessage(msg); null }
                    }
                }
                message
            } finally {
                udp.close() // Ends a clock reply that is still being waited for.
                coroutineContext.cancelChildren()
            }
        }
    }

    private class IncomingTrack(val entry: SyncQueueEntry, val store: ChunkStore?, @Volatile var uri: String?)

    private data class Playing(val trackId: Long, val rate: Float, val settledAtNanos: Long)

    /**
     * Listener side of a session. Messages only update what is known. [step] alone decides what
     * the player does, four times a second, so nothing starts before its file and clock are ready.
     */
    private inner class Follower(private val conn: SyncConnection, private val syncPlayer: SyncablePlayer) {
        private val clockSync = ClockSync()
        private val controller = SyncController()
        private val tracks = ConcurrentHashMap<Long, IncomingTrack>()
        @Volatile private var entries: List<SyncQueueEntry> = emptyList()
        @Volatile private var hostState: SyncMessage.State? = null
        private var playing: Playing? = null
        private var lastSongId: Long? = null

        fun recordClock(sample: ClockSample) = synchronized(clockSync) { clockSync.record(sample) }

        fun report(): SyncMessage.Report {
            val jitterMs = synchronized(clockSync) { clockSync.lastJitterMs.toFloat() }
            return SyncMessage.Report(_telemetryHistory.value.lastOrNull()?.errorMs ?: 0f, _outputDelayMs.value, jitterMs)
        }

        fun onMessage(msg: SyncMessage) {
            when (msg) {
                is SyncMessage.Queue -> entries = msg.items
                is SyncMessage.TrackOffer -> onOffer(msg)
                is SyncMessage.Chunk -> onChunk(msg)
                is SyncMessage.State -> hostState = msg
                else -> Unit
            }
        }

        private fun onOffer(offer: SyncMessage.TrackOffer) {
            val entry = entries.firstOrNull { it.trackId == offer.trackId && it.contentKey == offer.contentKey } ?: return
            if (!diskCache.isValidContentKey(offer.contentKey)) return
            val known = tracks[offer.trackId]
            // Received songs can be deleted again to keep the cache small.
            val deleted = known?.store != null && known.uri?.let { File(it).isFile } == false
            if (known?.entry?.contentKey == offer.contentKey && !deleted) {
                if (known.uri != null) conn.send(SyncMessage.Ready(offer.trackId, entry.durationMs))
                return
            }
            val received = diskCache.fileFor(offer.contentKey)
            val uri = runCatching { findLocalTrack(entry) }.getOrNull()
                ?: received.absolutePath.takeIf { diskCache.isComplete(offer.contentKey, offer.sizeBytes) }
            if (uri != null) {
                tracks[offer.trackId] = IncomingTrack(entry, null, uri)
                conn.send(SyncMessage.HaveTrack(offer.trackId, HaveStatus.FULL, offer.sizeBytes))
                conn.send(SyncMessage.Ready(offer.trackId, entry.durationMs))
                return
            }
            if (offer.sizeBytes !in 1L..DiskChunkCache.MAX_BYTES) return
            diskCache.resetTrack(offer.contentKey)
            // shortcut: waits for the whole file, play while loading if big files take too long
            val track = IncomingTrack(entry, ChunkStore(offer.contentKey, offer.sizeBytes), null)
            tracks[offer.trackId] = track
            conn.send(SyncMessage.HaveTrack(offer.trackId, HaveStatus.NONE, 0L))
            repeat(CHUNKS_IN_FLIGHT) { requestNextChunk(track) }
        }

        private fun onChunk(chunk: SyncMessage.Chunk) {
            val track = tracks[chunk.trackId] ?: return
            val store = track.store ?: return
            if (chunk.bytes.isEmpty()) {
                tracks.remove(chunk.trackId) // Not available now; a later offer starts again.
                return
            }
            if (track.uri != null || chunk.offset < 0L || chunk.offset > store.totalSizeBytes ||
                chunk.bytes.size.toLong() > store.totalSizeBytes - chunk.offset
            ) return
            diskCache.writeChunk(store.contentKey, chunk.offset, chunk.bytes)
            store.markReceived(chunk.offset, chunk.bytes.size)
            if (store.isComplete()) {
                if (diskCache.markComplete(store.contentKey, store.totalSizeBytes)) {
                    track.uri = diskCache.fileFor(store.contentKey).absolutePath
                    conn.send(SyncMessage.Ready(chunk.trackId, track.entry.durationMs))
                } else {
                    tracks.remove(chunk.trackId)
                }
            } else {
                val expectedEnd = minOf(
                    store.totalSizeBytes,
                    ((chunk.offset / com.tushar.voidplayer.sync.protocol.SyncProtocol.MAX_CHUNK_BYTES) + 1L) *
                        com.tushar.voidplayer.sync.protocol.SyncProtocol.MAX_CHUNK_BYTES
                )
                val actualEnd = chunk.offset + chunk.bytes.size
                if (actualEnd < expectedEnd) {
                    val remaining = (expectedEnd - actualEnd).coerceAtMost(
                        com.tushar.voidplayer.sync.protocol.SyncProtocol.MAX_CHUNK_BYTES.toLong()
                    ).toInt()
                    conn.send(SyncMessage.ChunkRequest(chunk.trackId, actualEnd, remaining))
                } else {
                    requestNextChunk(track)
                }
            }
        }

        private fun requestNextChunk(track: IncomingTrack) {
            track.store?.nextRequest()?.let { (offset, length) ->
                conn.send(SyncMessage.ChunkRequest(track.entry.trackId, offset, length))
            }
        }

        private fun hostNanosAt(localNanos: Long): Long? = synchronized(clockSync) {
            if (clockSync.isSynced) clockSync.hostTimeNanos(localNanos) else null
        }

        /** Returns false when the user chose a song of their own, which ends the session. */
        suspend fun step(): Boolean = withContext(playerContext) {
            val state = hostState ?: return@withContext true
            val current = playing
            if (lastSongId != null && player.currentSong.value?.id != lastSongId) return@withContext false

            val now = nanoClock()
            val hostNow = hostNanosAt(now)
            val track = tracks[state.trackId]
            val uri = track?.uri
            if (!state.isPlaying || uri == null || hostNow == null) {
                if (current != null) player.pause()
                playing = null
                _syncStatusText.value = when {
                    !state.isPlaying -> "Paused by the host"
                    uri == null -> "Loading the song…"
                    else -> "Syncing clock…"
                }
                return@withContext true
            }

            val timeline = PlaybackTimeline(state.trackId, true, state.anchorHostNanos, state.anchorPositionMs, state.rate)
            if (current == null || current.trackId != state.trackId || current.rate != state.rate) {
                val position = timeline.positionAt(hostNow + START_LEAD_NANOS) + _outputDelayMs.value
                // The host's IDs mean other songs here, so make one from the content instead.
                val songId = -1L - track.entry.contentKey.take(15).toLong(16)
                val song = Song(
                    id = songId,
                    title = track.entry.title,
                    artist = track.entry.artist,
                    album = track.entry.album,
                    duration = track.entry.durationMs,
                    uri = uri
                )
                syncPlayer.playScheduled(song, now + START_LEAD_NANOS, position, state.rate)
                controller.reset()
                lastSongId = songId
                playing = Playing(state.trackId, state.rate, now + START_LEAD_NANOS + SETTLE_NANOS)
                _syncStatusText.value = "Following"
                return@withContext true
            }

            if (now >= current.settledAtNanos) correct(timeline, hostNow, now)
            true
        }

        private fun correct(timeline: PlaybackTimeline, hostNow: Long, now: Long) {
            val actual = syncPlayer.livePositionMs() ?: return
            val jitterMs = synchronized(clockSync) { clockSync.lastJitterMs.toFloat() }
            when (val corr = controller.evaluate(timeline, hostNow, now, actual, _outputDelayMs.value)) {
                is SyncCorrection.HardSeek -> {
                    syncPlayer.setRateNudge(1.0f)
                    player.seekTo(corr.targetMs)
                    playing = playing?.copy(settledAtNanos = now + SETTLE_NANOS)
                    _syncStatusText.value = "Following"
                    recordTelemetry(corr.errorMs.toFloat(), jitterMs, 1.0f)
                }
                is SyncCorrection.Nudge -> {
                    syncPlayer.setRateNudge(corr.factor)
                    _syncStatusText.value = "Following · ${corr.errorMs.toInt()} ms"
                    recordTelemetry(corr.errorMs.toFloat(), jitterMs, corr.factor)
                }
                SyncCorrection.Hold -> {
                    syncPlayer.setRateNudge(1.0f)
                    _syncStatusText.value = "Following · In sync"
                    recordTelemetry(0f, jitterMs, 1.0f)
                }
            }
        }
    }

    override fun setOutputDelayMs(ms: Int) {
        _outputDelayMs.value = ms.coerceIn(-300, 500)
    }

    override fun setKeepReceivedSongs(enabled: Boolean) {
        _keepReceivedSongs.value = enabled
    }

    private fun recordTelemetry(errorMs: Float, rttMs: Float, nudge: Float) {
        val next = (_telemetryHistory.value + SyncTelemetryPoint(errorMs, rttMs, nudge)).takeLast(60)
        _telemetryHistory.value = next
    }

    private fun findLanIpv4Address(): String? {
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                // Mobile data and VPNs have private addresses too, but other devices cannot reach those.
                .sortedByDescending { "wl" in it.name || it.name.startsWith("wireless") }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }

    override fun close() {
        stopSession()
        scope.cancel()
    }

    companion object {
        const val MAX_LISTENERS = 4
        private const val UPCOMING_SONGS = 5
        private const val CHUNKS_IN_FLIGHT = 8
        private const val IN_SYNC_MS = 15f
        private const val HOST_TICK_MS = 250L
        private const val HOST_TICKS_PER_STATE = 4
        private const val START_LEAD_NANOS = 300_000_000L
        private const val SETTLE_NANOS = 1_000_000_000L
    }
}
