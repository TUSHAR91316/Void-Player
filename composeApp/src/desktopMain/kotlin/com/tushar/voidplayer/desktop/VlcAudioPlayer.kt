package com.tushar.voidplayer.desktop

import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.player.AudioPlayer
import com.tushar.voidplayer.player.EqPreset
import com.tushar.voidplayer.utils.AiCategorizer
import com.tushar.voidplayer.utils.AiEngine
import com.tushar.voidplayer.utils.AudioDspHelpers
import com.tushar.voidplayer.utils.ListeningStats
import com.tushar.voidplayer.utils.ReplayGainMode
import com.tushar.voidplayer.utils.SleepTimerManager
import com.tushar.voidplayer.utils.SmlV2
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.Equalizer
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlin.random.Random

internal interface DesktopPlaybackBackend {
    fun setCallbacks(
        onTimeChanged: (Long) -> Unit,
        onDurationChanged: (Long) -> Unit,
        onFinished: () -> Unit,
        onError: (String) -> Unit
    )
    fun playUri(uri: String, startPositionMs: Long = 0L)
    fun pause()
    fun resume()
    fun stop()
    fun seekTo(positionMs: Long)
    fun setRate(rate: Float)
    fun setVolumePercent(volumePercent: Int)
    fun applyEqualizer(bandsDb5: List<Float>, bassBoostStrength: Int)
    fun release()
}

internal class VlcPlaybackBackend(
    enableCompressorAtStartup: Boolean
) : DesktopPlaybackBackend {

    private val factory: MediaPlayerFactory
    private val mediaPlayer: MediaPlayer
    private var equalizer: Equalizer? = null

    init {
        val args = mutableListOf("--no-video", "--quiet")
        if (enableCompressorAtStartup) {
            args += "--audio-filter=compressor"
        }
        factory = MediaPlayerFactory(*args.toTypedArray())
        mediaPlayer = factory.mediaPlayers().newMediaPlayer()
        equalizer = runCatching { factory.equalizer().newEqualizer() }.getOrNull()
    }

    override fun setCallbacks(
        onTimeChanged: (Long) -> Unit,
        onDurationChanged: (Long) -> Unit,
        onFinished: () -> Unit,
        onError: (String) -> Unit
    ) {
        mediaPlayer.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) {
                onTimeChanged(newTime)
            }

            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) {
                onDurationChanged(newLength)
            }

            override fun finished(mediaPlayer: MediaPlayer) {
                onFinished()
            }

            override fun error(mediaPlayer: MediaPlayer) {
                onError("libVLC playback error")
            }
        })
    }

    override fun playUri(uri: String, startPositionMs: Long) {
        mediaPlayer.media().play(uri)
        if (startPositionMs > 0L) {
            mediaPlayer.controls().setTime(startPositionMs)
        }
    }

    override fun pause() {
        mediaPlayer.controls().setPause(true)
    }

    override fun resume() {
        mediaPlayer.controls().setPause(false)
    }

    override fun stop() {
        mediaPlayer.controls().stop()
    }

    override fun seekTo(positionMs: Long) {
        mediaPlayer.controls().setTime(positionMs.coerceAtLeast(0L))
    }

    override fun setRate(rate: Float) {
        mediaPlayer.controls().setRate(rate)
    }

    override fun setVolumePercent(volumePercent: Int) {
        mediaPlayer.audio().setVolume(volumePercent.coerceIn(0, 150))
    }

    override fun applyEqualizer(bandsDb5: List<Float>, bassBoostStrength: Int) {
        val eq = equalizer ?: return
        val amps = mapFiveToTenBands(bandsDb5, bassBoostStrength)
        for (i in amps.indices) {
            eq.setAmp(i, amps[i].coerceIn(-20f, 20f))
        }
        mediaPlayer.audio().setEqualizer(eq)
    }

    override fun release() {
        runCatching { mediaPlayer.controls().stop() }
        runCatching { mediaPlayer.release() }
        runCatching { factory.release() }
    }

    companion object {
        /** Maps Void Player's 5 bands (60, 230, 910, 3600, 14000 Hz) onto libVLC's 10-band EQ. */
        internal fun mapFiveToTenBands(bandsDb5: List<Float>, bassBoostStrength: Int): FloatArray {
            val b = FloatArray(5) { idx -> bandsDb5.getOrElse(idx) { 0f } }
            val bassBoostDb = (bassBoostStrength.coerceIn(0, 1000) / 1000f) * 6f
            // VLC 10 bands: 60, 170, 310, 600, 1k, 3k, 6k, 12k, 14k, 16k Hz
            return floatArrayOf(
                b[0] + bassBoostDb,
                (b[0] * 0.4f + b[1] * 0.6f) + bassBoostDb * 0.5f,
                (b[1] * 0.85f + b[2] * 0.15f),
                (b[1] * 0.45f + b[2] * 0.55f),
                b[2],
                (b[2] * 0.25f + b[3] * 0.75f),
                (b[3] * 0.75f + b[4] * 0.25f),
                (b[3] * 0.2f + b[4] * 0.8f),
                b[4],
                b[4]
            )
        }
    }
}

/**
 * Linux desktop [AudioPlayer] backed by libVLC (`vlcj`), running all native calls on a
 * single-thread [playerDispatcher] to prevent libVLC event-thread deadlocks (L-01).
 */
class VlcAudioPlayer internal constructor(
    private val backendFactory: (Boolean) -> DesktopPlaybackBackend,
    private val settingsFile: File = XdgPaths.settingsFile,
    private val playerDispatcher: CoroutineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VoidPlayer-VLC").apply { isDaemon = true }
    }.asCoroutineDispatcher(),
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L }
) : AudioPlayer, com.tushar.voidplayer.sync.schedule.SyncablePlayer {

    constructor() : this(
        backendFactory = { compressor -> VlcPlaybackBackend(compressor) }
    )

    private val scope = CoroutineScope(SupervisorJob() + playerDispatcher)
    private val backend: DesktopPlaybackBackend

    private val _isPlaying = MutableStateFlow(false)
    override val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentPosition = MutableStateFlow(0L)
    override val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()

    private val _currentSong = MutableStateFlow<Song?>(null)
    override val currentSong: StateFlow<Song?> = _currentSong.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    override val error: StateFlow<String?> = _error.asStateFlow()

    private val _isShuffle = MutableStateFlow(false)
    override val isShuffle: StateFlow<Boolean> = _isShuffle.asStateFlow()

    private val _repeatMode = MutableStateFlow(AudioPlayer.RepeatMode.OFF)
    override val repeatMode: StateFlow<AudioPlayer.RepeatMode> = _repeatMode.asStateFlow()

    private val _equalizerBands = MutableStateFlow(defaultBands())
    override val equalizerBands: StateFlow<List<AudioPlayer.EqualizerBand>> = _equalizerBands.asStateFlow()

    private val _isNormalizationEnabled = MutableStateFlow(false)
    override val isNormalizationEnabled: StateFlow<Boolean> = _isNormalizationEnabled.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    override val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _currentQueue = MutableStateFlow<List<Song>>(emptyList())
    override val currentQueue: StateFlow<List<Song>> = _currentQueue.asStateFlow()

    private val _bassBoostStrength = MutableStateFlow(0)
    override val bassBoostStrength: StateFlow<Int> = _bassBoostStrength.asStateFlow()

    private val _currentEqPreset = MutableStateFlow("Flat")
    override val currentEqPreset: StateFlow<String> = _currentEqPreset.asStateFlow()

    private val _isAiDjFlowEnabled = MutableStateFlow(false)
    override val isAiDjFlowEnabled: StateFlow<Boolean> = _isAiDjFlowEnabled.asStateFlow()

    private val _customEqPresets = MutableStateFlow<List<EqPreset>>(emptyList())
    override val customEqPresets: StateFlow<List<EqPreset>> = _customEqPresets.asStateFlow()

    private val _replayGainMode = MutableStateFlow(ReplayGainMode.OFF)
    override val replayGainMode: StateFlow<ReplayGainMode> = _replayGainMode.asStateFlow()

    private val _isAutoVibeEqEnabled = MutableStateFlow(false)
    override val isAutoVibeEqEnabled: StateFlow<Boolean> = _isAutoVibeEqEnabled.asStateFlow()

    private var userVolume = 1.0f
    private var sleepFadeMultiplier = 1.0f
    private var lastAutoVibeCategoryId: String? = null
    private var currentIndex = -1
    private var uiVisible = true
    private var lastPositionEmitMs = 0L
    private var pendingResumeSongId: Long? = null
    private var pendingResumePositionMs: Long = 0L
    private var hasRestoredPlayback = false
    /** The host's song while following a Listen Together session. */
    @Volatile private var followedSongId: Long? = null
    @Volatile private var followedRate = 1.0f
    /** Last known position and the clock time it was true. */
    @Volatile private var livePosition = 0L to 0L
    private val playHistory = ArrayDeque<Long>()
    private val listeningStats = mutableMapOf<Long, ListeningStats>()

    init {
        loadSettings()
        backend = backendFactory(_isNormalizationEnabled.value)
        backend.setCallbacks(
            onTimeChanged = { newTime ->
                val now = clockMs()
                livePosition = newTime.coerceAtLeast(0L) to now
                if (uiVisible && (now - lastPositionEmitMs >= 250L || newTime == 0L)) {
                    lastPositionEmitMs = now
                    _currentPosition.value = newTime.coerceAtLeast(0L)
                }
            },
            onDurationChanged = { newLength ->
                if (newLength > 0L) {
                    scope.launch {
                        val cur = _currentSong.value
                        if (cur != null && cur.duration <= 0L) {
                            val updated = cur.copy(duration = newLength)
                            _currentSong.value = updated
                            replaceSongInQueue(updated)
                        }
                    }
                }
            },
            onFinished = {
                scope.launch { handleTrackFinished() }
            },
            onError = { msg ->
                scope.launch {
                    _error.value = msg
                    _isPlaying.value = false
                }
            }
        )
        applyCurrentEqualizer()
    }

    override fun setUiVisible(visible: Boolean) {
        uiVisible = visible
    }

    override fun play(song: Song) {
        scope.launch {
            playInternal(song, startPositionMs = 0L, autoPlay = true)
        }
    }

    override fun playFromList(songs: List<Song>, startSong: Song) {
        scope.launch {
            // playInternal finds the current song by ID, so a song may be in the queue only once.
            _currentQueue.value = songs.distinctBy { it.id }
            playInternal(startSong, startPositionMs = 0L, autoPlay = true)
        }
    }

    override fun setPlaylist(songs: List<Song>) {
        scope.launch {
            _currentQueue.value = songs.distinctBy { it.id }
            val cur = _currentSong.value
            currentIndex = if (cur != null) _currentQueue.value.indexOfFirst { it.id == cur.id } else -1
        }
    }

    override fun playNext(song: Song) {
        scope.launch {
            if (_currentSong.value?.id == song.id) return@launch
            val queue = _currentQueue.value.toMutableList()
            val existing = queue.indexOfFirst { it.id == song.id }
            if (existing >= 0) queue.removeAt(existing)
            if (existing in 0 until currentIndex) currentIndex--
            val insertIndex = if (currentIndex in queue.indices) currentIndex + 1 else 0
            queue.add(insertIndex.coerceIn(0, queue.size), song)
            _currentQueue.value = queue
            saveSettings()
        }
    }

    override fun addToQueue(song: Song) {
        scope.launch {
            if (_currentQueue.value.any { it.id == song.id }) return@launch
            _currentQueue.value = _currentQueue.value + song
            saveSettings()
        }
    }

    override fun removeFromQueue(song: Song) {
        scope.launch {
            val queue = _currentQueue.value.toMutableList()
            val idx = queue.indexOfFirst { it.id == song.id }
            if (idx < 0) return@launch
            queue.removeAt(idx)
            _currentQueue.value = queue
            if (idx < currentIndex) {
                currentIndex--
            } else if (idx == currentIndex) {
                if (queue.isEmpty()) {
                    currentIndex = -1
                    _currentSong.value = null
                    _isPlaying.value = false
                    _currentPosition.value = 0L
                    backend.stop()
                } else {
                    currentIndex = currentIndex.coerceIn(0, queue.lastIndex)
                    playInternal(queue[currentIndex], 0L, _isPlaying.value)
                }
            }
            saveSettings()
        }
    }

    override fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        scope.launch {
            val queue = _currentQueue.value.toMutableList()
            if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) return@launch
            val item = queue.removeAt(fromIndex)
            queue.add(toIndex, item)
            _currentQueue.value = queue
            val cur = _currentSong.value
            if (cur != null) {
                currentIndex = queue.indexOfFirst { it.id == cur.id }
            }
            saveSettings()
        }
    }

    override fun restoreLastPlayback(songs: List<Song>) {
        if (hasRestoredPlayback || songs.isEmpty()) return
        hasRestoredPlayback = true
        scope.launch {
            if (_currentSong.value != null) return@launch
            val savedId = pendingResumeSongId ?: return@launch
            val byId = songs.associateBy { it.id }
            val song = byId[savedId] ?: return@launch
            val savedQueue = loadSavedQueueIds().distinct().mapNotNull { byId[it] }
            val queue = if (savedQueue.any { it.id == song.id }) savedQueue else songs
            _currentQueue.value = queue
            currentIndex = queue.indexOfFirst { it.id == song.id }
            _currentSong.value = song
            _currentPosition.value = pendingResumePositionMs.coerceAtLeast(0L)
            _isPlaying.value = false
        }
    }

    override fun pause() {
        scheduledPlayJob?.cancel()
        scope.launch {
            backend.pause()
            livePosition = (livePositionMs() ?: 0L) to clockMs()
            _isPlaying.value = false
            saveSettings()
        }
    }

    override fun resume() {
        scope.launch {
            val song = _currentSong.value ?: return@launch
            if (pendingResumeSongId == song.id) {
                // The song was restored but not loaded into libVLC yet.
                playInternal(song, _currentPosition.value, autoPlay = true)
            } else {
                backend.resume()
                _isPlaying.value = true
            }
        }
    }

    override fun next() {
        if (followedSongId != null) return
        scope.launch {
            advanceTrack(endedNaturally = false)
        }
    }

    override fun previous() {
        if (followedSongId != null) return
        scope.launch {
            val queue = _currentQueue.value
            if (queue.isEmpty()) return@launch
            if (_currentPosition.value > 3000L) {
                backend.seekTo(0L)
                _currentPosition.value = 0L
                return@launch
            }
            val prevIdx = if (_isShuffle.value && queue.size > 1) {
                Random.nextInt(queue.size)
            } else if (currentIndex > 0) {
                currentIndex - 1
            } else {
                queue.lastIndex
            }
            playInternal(queue[prevIdx], 0L, autoPlay = true)
        }
    }

    override fun toggleShuffle() {
        _isShuffle.value = !_isShuffle.value
        scope.launch { saveSettings() }
    }

    override fun toggleRepeat() {
        _repeatMode.value = when (_repeatMode.value) {
            AudioPlayer.RepeatMode.OFF -> AudioPlayer.RepeatMode.ALL
            AudioPlayer.RepeatMode.ALL -> AudioPlayer.RepeatMode.ONE
            AudioPlayer.RepeatMode.ONE -> AudioPlayer.RepeatMode.OFF
        }
        scope.launch { saveSettings() }
    }

    override fun seekTo(position: Long) {
        val clamped = position.coerceAtLeast(0L)
        _currentPosition.value = clamped
        livePosition = clamped to clockMs()
        scope.launch {
            backend.seekTo(clamped)
            saveSettings()
        }
    }

    override fun seekForward(millis: Long) {
        val target = (_currentPosition.value + millis).coerceAtLeast(0L)
        seekTo(target)
    }

    override fun seekBackward(millis: Long) {
        val target = (_currentPosition.value - millis).coerceAtLeast(0L)
        seekTo(target)
    }

    @Volatile private var syncRateNudge: Float = 1.0f
    private var scheduledPlayJob: kotlinx.coroutines.Job? = null

    override fun setPlaybackSpeed(speed: Float) {
        val clamped = if (speed.isFinite()) speed.coerceIn(0.5f, 2.0f) else 1.0f
        _playbackSpeed.value = clamped
        scope.launch {
            backend.setRate(effectiveRate())
            saveSettings()
        }
    }

    override fun playScheduled(song: Song, startAtLocalNanos: Long, positionMs: Long, rate: Float) {
        scheduledPlayJob?.cancel()
        val safeRate = if (rate.isFinite()) rate.coerceIn(0.5f, 2.0f) else 1.0f
        val safePos = positionMs.coerceAtLeast(0L)
        scheduledPlayJob = scope.launch {
            backend.pause()
            _isPlaying.value = false
            followedRate = safeRate
            followedSongId = song.id
            _currentQueue.value = listOf(song)
            _currentSong.value = song
            _currentPosition.value = safePos
            currentIndex = 0
            livePosition = safePos to clockMs()
            val delayMs = (startAtLocalNanos - System.nanoTime()) / 1_000_000L
            if (delayMs > 0L) kotlinx.coroutines.delay(delayMs)
            backend.playUri(song.uri, safePos)
            applyOutputVolume(song)
            applyCurrentEqualizer()
            backend.setRate(effectiveRate())
            livePosition = safePos to clockMs()
            _isPlaying.value = true
        }
    }

    override fun livePositionMs(): Long? {
        if (_currentSong.value == null) return null
        val (position, atMs) = livePosition
        if (!_isPlaying.value) return position
        // libVLC reports the time only every 250 ms or so, so fill in what has passed since.
        val elapsedMs = (clockMs() - atMs).coerceIn(0L, 1_000L)
        return position + (elapsedMs * effectiveRate()).toLong()
    }

    private fun effectiveRate(): Float {
        val base = if (followedSongId != null) followedRate else _playbackSpeed.value
        val product = base * syncRateNudge
        return if (product.isFinite()) product.coerceIn(0.5f, 2.0f) else 1.0f
    }

    override fun setRateNudge(factor: Float) {
        val nudge = if (factor.isFinite()) factor.coerceIn(0.98f, 1.02f) else 1.0f
        if (nudge == syncRateNudge) return
        syncRateNudge = nudge
        scope.launch { backend.setRate(effectiveRate()) }
    }

    override fun stopFollowing(queue: List<Song>, song: Song?, positionMs: Long) {
        scheduledPlayJob?.cancel()
        setRateNudge(1.0f)
        scope.launch {
            if (followedSongId == null) return@launch
            backend.stop()
            _isPlaying.value = false
            _currentQueue.value = queue
            _currentSong.value = song
            currentIndex = queue.indexOfFirst { it.id == song?.id }
            _currentPosition.value = positionMs
            livePosition = positionMs to clockMs()
            pendingResumeSongId = song?.id // resume() loads the file again.
            followedSongId = null
            backend.setRate(effectiveRate())
            saveSettings()
        }
    }

    override fun setVolume(volume: Float) {
        // SleepTimerManager calls setVolume(0..1) while fading out.
        if (SleepTimerManager.isActive.value) {
            sleepFadeMultiplier = volume.coerceIn(0f, 1f)
        } else {
            userVolume = volume.coerceIn(0f, 1f)
            sleepFadeMultiplier = 1.0f
        }
        scope.launch {
            applyOutputVolume(_currentSong.value)
        }
    }

    override fun toggleNormalization() {
        _isNormalizationEnabled.value = !_isNormalizationEnabled.value
        scope.launch { saveSettings() }
    }

    override fun setReplayGainMode(mode: ReplayGainMode) {
        _replayGainMode.value = mode
        scope.launch {
            applyOutputVolume(_currentSong.value)
            saveSettings()
        }
    }

    override fun setAutoVibeEqEnabled(enabled: Boolean) {
        _isAutoVibeEqEnabled.value = enabled
        lastAutoVibeCategoryId = null
        scope.launch {
            if (enabled) {
                _currentSong.value?.let { maybeApplyAutoVibeEq(it) }
            }
            saveSettings()
        }
    }

    override fun setAiDjFlowEnabled(enabled: Boolean) {
        _isAiDjFlowEnabled.value = enabled
        scope.launch { saveSettings() }
    }

    override fun setBassBoostStrength(strength: Int) {
        _bassBoostStrength.value = strength.coerceIn(0, 1000)
        scope.launch {
            applyCurrentEqualizer()
            saveSettings()
        }
    }

    override fun setEqualizerBandLevel(bandIndex: Int, level: Int) {
        val current = _equalizerBands.value.toMutableList()
        if (bandIndex !in current.indices) return
        val band = current[bandIndex]
        current[bandIndex] = band.copy(level = level.coerceIn(band.minLevel, band.maxLevel))
        _equalizerBands.value = current
        _currentEqPreset.value = "Custom"
        scope.launch {
            applyCurrentEqualizer()
            saveSettings()
        }
    }

    override fun resetEqualizer() {
        applyEqPreset("Flat")
    }

    override fun applyEqPreset(presetName: String) {
        val custom = _customEqPresets.value.firstOrNull { it.name.equals(presetName, ignoreCase = true) }
        val levelsMb = if (custom != null) {
            custom.bandsDb.map { (it * 100f).roundToInt() }
        } else {
            builtInPresetsMb[presetName] ?: builtInPresetsMb.entries
                .firstOrNull { it.key.equals(presetName, ignoreCase = true) }?.value
            ?: listOf(0, 0, 0, 0, 0)
        }
        val updated = _equalizerBands.value.mapIndexed { idx, band ->
            val target = levelsMb.getOrElse(idx) { 0 }.coerceIn(band.minLevel, band.maxLevel)
            band.copy(level = target)
        }
        _equalizerBands.value = updated
        _currentEqPreset.value = custom?.name ?: builtInPresetsMb.keys
            .firstOrNull { it.equals(presetName, ignoreCase = true) } ?: "Flat"
        scope.launch {
            applyCurrentEqualizer()
            saveSettings()
        }
    }

    override fun saveCustomEqPreset(name: String) {
        val clean = name.trim()
        if (clean.isBlank()) return
        val bandsDb = _equalizerBands.value.map { it.level / 100f }
        val existing = _customEqPresets.value.toMutableList()
        val idx = existing.indexOfFirst { it.name.equals(clean, ignoreCase = true) }
        val preset = EqPreset(
            id = if (idx >= 0) existing[idx].id else UUID.randomUUID().toString(),
            name = clean,
            bandsDb = bandsDb
        )
        if (idx >= 0) existing[idx] = preset else existing += preset
        _customEqPresets.value = existing
        _currentEqPreset.value = clean
        scope.launch { saveSettings() }
    }

    override fun deleteCustomEqPreset(id: String) {
        _customEqPresets.value = _customEqPresets.value.filterNot { it.id == id }
        scope.launch { saveSettings() }
    }

    override fun renameCustomEqPreset(id: String, name: String) {
        val clean = name.trim()
        if (clean.isBlank()) return
        _customEqPresets.value = _customEqPresets.value.map {
            if (it.id == id) it.copy(name = clean) else it
        }
        scope.launch { saveSettings() }
    }

    override fun exportCustomEqPresets(): String {
        val arr = JSONArray()
        _customEqPresets.value.forEach { preset ->
            arr.put(
                JSONObject().apply {
                    put("id", preset.id)
                    put("name", preset.name)
                    put("bandsDb", JSONArray(preset.bandsDb))
                }
            )
        }
        return arr.toString(2)
    }

    override fun importCustomEqPresets(json: String): Boolean {
        return try {
            val arr = JSONArray(json)
            val parsed = mutableListOf<EqPreset>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val name = obj.optString("name", "").trim()
                val bandsArr = obj.optJSONArray("bandsDb") ?: continue
                if (name.isBlank() || bandsArr.length() != 5) continue
                val bandsDb = (0 until 5).map { bandsArr.getDouble(it).toFloat() }
                parsed += EqPreset(
                    id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                    name = name,
                    bandsDb = bandsDb
                )
            }
            if (parsed.isEmpty()) return false
            _customEqPresets.value = parsed
            scope.launch { saveSettings() }
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun updateSongArt(songId: Long, art: ByteArray) {
        scope.launch {
            val copyBytes = art.copyOf()
            _currentSong.value = _currentSong.value?.let { cur ->
                if (cur.id == songId) cur.copy(coverArt = copyBytes) else cur
            }
            _currentQueue.value = _currentQueue.value.map { s ->
                if (s.id == songId) s.copy(coverArt = copyBytes) else s
            }
        }
    }

    override fun updateSongMetadata(song: Song) {
        scope.launch {
            _currentSong.value = _currentSong.value?.let { cur ->
                if (cur.id == song.id) song.copy(coverArt = song.coverArt ?: cur.coverArt) else cur
            }
            replaceSongInQueue(song)
        }
    }

    override fun updateFavorite(songId: Long, isFavorite: Boolean) {
        scope.launch {
            _currentSong.value = _currentSong.value?.let { cur ->
                if (cur.id == songId) cur.copy(isFavorite = isFavorite) else cur
            }
            _currentQueue.value = _currentQueue.value.map { s ->
                if (s.id == songId) s.copy(isFavorite = isFavorite) else s
            }
        }
    }

    private val cleanedUp = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun cleanUp() {
        if (!cleanedUp.compareAndSet(false, true)) return
        runCatching { saveSettings() }
        runCatching { backend.release() }
        scope.cancel()
    }

    private fun playInternal(song: Song, startPositionMs: Long, autoPlay: Boolean) {
        followedSongId = null
        val queue = _currentQueue.value
        val idx = queue.indexOfFirst { it.id == song.id }
        if (idx >= 0) {
            currentIndex = idx
        } else {
            _currentQueue.value = queue + song
            currentIndex = _currentQueue.value.lastIndex
        }
        _currentSong.value = song
        _currentPosition.value = startPositionMs.coerceAtLeast(0L)
        livePosition = _currentPosition.value to clockMs()
        _error.value = null
        pendingResumeSongId = null
        pendingResumePositionMs = 0L

        applyOutputVolume(song)
        maybeApplyAutoVibeEq(song)
        applyCurrentEqualizer()

        if (autoPlay) {
            backend.playUri(song.uri, startPositionMs)
            backend.setRate(_playbackSpeed.value)
            _isPlaying.value = true
            recordPlayHistory(song.id)
        } else {
            _isPlaying.value = false
        }
        saveSettings()
    }

    private fun handleTrackFinished() {
        if (followedSongId != null) {
            _isPlaying.value = false // The host decides what plays next.
            return
        }
        _currentSong.value?.let { finished ->
            val prev = listeningStats[finished.id] ?: ListeningStats()
            listeningStats[finished.id] = prev.copy(
                completions = prev.completions + 1,
                lastPlayedEpochMillis = clockMs()
            )
        }
        if (SleepTimerManager.stopAtEndOfSong) {
            _isPlaying.value = false
            SleepTimerManager.cancel()
            saveSettings()
            return
        }
        if (_repeatMode.value == AudioPlayer.RepeatMode.ONE) {
            _currentSong.value?.let { playInternal(it, 0L, autoPlay = true) }
            return
        }
        advanceTrack(endedNaturally = true)
    }

    private fun advanceTrack(endedNaturally: Boolean) {
        val queue = _currentQueue.value
        if (queue.isEmpty()) {
            _isPlaying.value = false
            return
        }
        val current = _currentSong.value
        if (_isAiDjFlowEnabled.value && current != null && queue.size > 1) {
            val aiPick = AiEngine.getAiDjNextSong(
                currentSong = current,
                allSongs = queue,
                recentlyPlayedIds = playHistory.toSet(),
                listeningBiases = listeningStats.mapValues { (_, st) -> SmlV2.listeningBias(st, clockMs()) }
            )
            if (aiPick != null) {
                playInternal(aiPick, 0L, autoPlay = true)
                return
            }
        }
        val nextIdx = when {
            _isShuffle.value && queue.size > 1 -> {
                val candidates = queue.indices.filter { it != currentIndex }
                candidates.random()
            }
            currentIndex + 1 < queue.size -> currentIndex + 1
            _repeatMode.value == AudioPlayer.RepeatMode.ALL || !endedNaturally -> 0
            else -> {
                _isPlaying.value = false
                return
            }
        }
        playInternal(queue[nextIdx], 0L, autoPlay = true)
    }

    private fun maybeApplyAutoVibeEq(song: Song) {
        if (!_isAutoVibeEqEnabled.value) return
        val categoryId = AiCategorizer.classifySong(song).first.id
        if (categoryId == lastAutoVibeCategoryId) return
        lastAutoVibeCategoryId = categoryId
        val preset = AudioDspHelpers.autoVibeEqPresetForCategory(categoryId)
        applyEqPreset(preset)
    }

    private fun applyOutputVolume(song: Song?) {
        val gainDb = AudioDspHelpers.selectReplayGainDb(
            mode = _replayGainMode.value,
            trackGainDb = song?.replayGainTrackDb,
            albumGainDb = song?.replayGainAlbumDb
        )
        val rgScale = AudioDspHelpers.replayGainToVolumeMultiplier(gainDb)
        val effective = (userVolume * sleepFadeMultiplier * rgScale).coerceIn(0f, 1.5f)
        backend.setVolumePercent((effective * 100f).roundToInt())
    }

    private fun applyCurrentEqualizer() {
        val bandsDb = _equalizerBands.value.map { it.level / 100f }
        backend.applyEqualizer(bandsDb, _bassBoostStrength.value)
    }

    private fun replaceSongInQueue(updated: Song) {
        _currentQueue.value = _currentQueue.value.map { s ->
            if (s.id == updated.id) updated.copy(coverArt = updated.coverArt ?: s.coverArt) else s
        }
    }

    private fun recordPlayHistory(songId: Long) {
        playHistory.addLast(songId)
        while (playHistory.size > 20) playHistory.removeFirst()
        val prev = listeningStats[songId] ?: ListeningStats()
        listeningStats[songId] = prev.copy(plays = prev.plays + 1, lastPlayedEpochMillis = clockMs())
    }

    private fun loadSettings() {
        if (!settingsFile.exists()) return
        runCatching {
            val json = DesktopSettings.read(settingsFile)
            _isNormalizationEnabled.value = json.optBoolean("normalization", false)
            _playbackSpeed.value = json.optDouble("playbackSpeed", 1.0).toFloat().coerceIn(0.5f, 2.0f)
            _isShuffle.value = json.optBoolean("shuffle", false)
            _repeatMode.value = AudioPlayer.RepeatMode.entries.getOrNull(json.optInt("repeatMode", 0))
                ?: AudioPlayer.RepeatMode.OFF
            _bassBoostStrength.value = json.optInt("bassBoostStrength", 0).coerceIn(0, 1000)
            _currentEqPreset.value = json.optString("eqPreset", "Flat")
            _isAiDjFlowEnabled.value = json.optBoolean("aiDjFlow", false)
            _replayGainMode.value = ReplayGainMode.fromKey(json.optString("replayGainMode", "off"))
            _isAutoVibeEqEnabled.value = json.optBoolean("autoVibeEq", false)
            userVolume = json.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f)
            pendingResumeSongId = if (json.has("lastSongId") && !json.isNull("lastSongId")) json.optLong("lastSongId") else null
            pendingResumePositionMs = json.optLong("lastPositionMs", 0L).coerceAtLeast(0L)

            val bandsArr = json.optJSONArray("eqBands")
            if (bandsArr != null && bandsArr.length() == 5) {
                _equalizerBands.value = _equalizerBands.value.mapIndexed { idx, band ->
                    band.copy(level = bandsArr.optInt(idx, band.level).coerceIn(band.minLevel, band.maxLevel))
                }
            }
            val customJson = json.optString("customEqPresets", "")
            if (customJson.isNotBlank()) {
                importCustomEqPresets(customJson)
            }
        }
    }

    private fun loadSavedQueueIds(): List<Long> {
        if (!settingsFile.exists()) return emptyList()
        return runCatching {
            val json = DesktopSettings.read(settingsFile)
            val arr = json.optJSONArray("lastQueueIds") ?: return emptyList()
            (0 until arr.length()).map { arr.getLong(it) }
        }.getOrDefault(emptyList())
    }

    private fun saveSettings() {
        runCatching {
            DesktopSettings.update(settingsFile) { obj ->
                obj.put("normalization", _isNormalizationEnabled.value)
                obj.put("playbackSpeed", _playbackSpeed.value.toDouble())
                obj.put("shuffle", _isShuffle.value)
                obj.put("repeatMode", _repeatMode.value.ordinal)
                obj.put("bassBoostStrength", _bassBoostStrength.value)
                obj.put("eqPreset", _currentEqPreset.value)
                obj.put("aiDjFlow", _isAiDjFlowEnabled.value)
                obj.put("replayGainMode", _replayGainMode.value.storageKey)
                obj.put("autoVibeEq", _isAutoVibeEqEnabled.value)
                obj.put("volume", userVolume.toDouble())
                obj.put("eqBands", JSONArray(_equalizerBands.value.map { it.level }))
                obj.put("customEqPresets", exportCustomEqPresets())
                if (followedSongId == null) {
                    _currentSong.value?.let { obj.put("lastSongId", it.id) }
                    obj.put("lastPositionMs", _currentPosition.value)
                    obj.put("lastQueueIds", JSONArray(_currentQueue.value.map { it.id }))
                }
            }
        }
    }

    companion object {
        private val builtInPresetsMb: Map<String, List<Int>> = mapOf(
            "Flat" to listOf(0, 0, 0, 0, 0),
            "Bass Boost" to listOf(600, 400, 0, 0, 0),
            "Vocal Pop" to listOf(-200, 200, 500, 300, -100),
            "Electronic" to listOf(500, 300, -100, 300, 500),
            "Rock" to listOf(400, 200, -100, 300, 400),
            "Acoustic" to listOf(200, 300, 200, 300, 200)
        )

        private fun defaultBands(): List<AudioPlayer.EqualizerBand> = listOf(
            AudioPlayer.EqualizerBand(60, 0, -1500, 1500),
            AudioPlayer.EqualizerBand(230, 0, -1500, 1500),
            AudioPlayer.EqualizerBand(910, 0, -1500, 1500),
            AudioPlayer.EqualizerBand(3600, 0, -1500, 1500),
            AudioPlayer.EqualizerBand(14000, 0, -1500, 1500)
        )
    }
}
