package com.tushar.voidplayer.desktop

import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.player.AudioPlayer
import com.tushar.voidplayer.utils.ReplayGainMode
import kotlinx.coroutines.asCoroutineDispatcher
import java.io.File
import java.util.concurrent.Executors
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class FakeDesktopPlaybackBackend : DesktopPlaybackBackend {
    var onTimeChanged: ((Long) -> Unit)? = null
    var onDurationChanged: ((Long) -> Unit)? = null
    var onFinished: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    val playedUris: MutableList<Pair<String, Long>> = java.util.concurrent.CopyOnWriteArrayList()
    var lastVolumePercent: Int = 100
    var lastEqBands5: List<Float> = emptyList()
    var lastBassBoost: Int = 0
    var paused: Boolean = false
    var stopped: Boolean = false
    var released: Boolean = false

    override fun setCallbacks(
        onTimeChanged: (Long) -> Unit,
        onDurationChanged: (Long) -> Unit,
        onFinished: () -> Unit,
        onError: (String) -> Unit
    ) {
        this.onTimeChanged = onTimeChanged
        this.onDurationChanged = onDurationChanged
        this.onFinished = onFinished
        this.onError = onError
    }

    override fun playUri(uri: String, startPositionMs: Long) {
        playedUris += uri to startPositionMs
        paused = false
        stopped = false
    }

    override fun pause() { paused = true }
    override fun resume() { paused = false }
    override fun stop() { stopped = true }
    override fun seekTo(positionMs: Long) {}
    override fun setRate(rate: Float) {}
    override fun setVolumePercent(volumePercent: Int) { lastVolumePercent = volumePercent }
    override fun applyEqualizer(bandsDb5: List<Float>, bassBoostStrength: Int) {
        lastEqBands5 = bandsDb5
        lastBassBoost = bassBoostStrength
    }
    override fun release() { released = true }
}

class VlcAudioPlayerTest {

    private fun createPlayer(
        clock: () -> Long = { 1000L }
    ): Pair<VlcAudioPlayer, FakeDesktopPlaybackBackend> {
        val fake = FakeDesktopPlaybackBackend()
        val tempDir = createTempDirectory("voidplayer-vlc-test").toFile()
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val player = VlcAudioPlayer(
            backendFactory = { fake },
            settingsFile = File(tempDir, "settings.json"),
            playerDispatcher = dispatcher,
            clockMs = clock
        )
        return player to fake
    }

    private fun waitForDispatcher() {
        Thread.sleep(80)
    }

    @Test
    fun queueOperationsAndPlayFromListWork() {
        val (player, fake) = createPlayer()
        val s1 = Song(1L, "One", "Artist", duration = 120_000, uri = "/music/1.flac")
        val s2 = Song(2L, "Two", "Artist", duration = 120_000, uri = "/music/2.flac")
        val s3 = Song(3L, "Three", "Artist", duration = 120_000, uri = "/music/3.flac")

        player.playFromList(listOf(s1, s2), s1)
        waitForDispatcher()
        assertEquals(s1.id, player.currentSong.value?.id)
        assertTrue(player.isPlaying.value)
        assertEquals("/music/1.flac", fake.playedUris.last().first)

        player.playNext(s3)
        waitForDispatcher()
        assertEquals(listOf(1L, 3L, 2L), player.currentQueue.value.map { it.id })

        player.moveQueueItem(2, 1)
        waitForDispatcher()
        assertEquals(listOf(1L, 2L, 3L), player.currentQueue.value.map { it.id })

        player.removeFromQueue(s2)
        waitForDispatcher()
        assertEquals(listOf(1L, 3L), player.currentQueue.value.map { it.id })

        player.cleanUp()
    }

    @Test
    fun queuedSongsStayUniqueSoTheQueueDoesNotLoop() {
        val (player, fake) = createPlayer()
        val songs = (1L..4L).map { Song(it, "S$it", "Artist", duration = 120_000, uri = "/music/$it.flac") }

        player.playFromList(songs, songs[2])
        player.playNext(songs[0]) // Already queued, before the current song.
        player.addToQueue(songs[1])
        player.playNext(songs[2]) // The current song stays where it is.
        waitForDispatcher()
        assertEquals(listOf(2L, 3L, 1L, 4L), player.currentQueue.value.map { it.id })

        player.next()
        player.next()
        waitForDispatcher()
        assertEquals(listOf("/music/3.flac", "/music/1.flac", "/music/4.flac"), fake.playedUris.map { it.first })

        player.cleanUp()
    }

    @Test
    fun livePositionMovesWhileTheUiIsHidden() {
        var now = 1000L
        val (player, fake) = createPlayer { now }
        player.play(Song(1L, "One", "Artist", duration = 120_000, uri = "/music/1.flac"))
        waitForDispatcher()
        player.setUiVisible(false)
        fake.onTimeChanged?.invoke(60_000L)
        now += 200L
        assertEquals(60_200L, player.livePositionMs())
        assertEquals(0L, player.currentPosition.value)
        player.cleanUp()
    }

    @Test
    fun timeChangedHonorsUiVisibilityAnd250msThrottle() {
        var now = 1000L
        val (player, fake) = createPlayer { now }
        waitForDispatcher()

        fake.onTimeChanged?.invoke(500L)
        assertEquals(500L, player.currentPosition.value)

        now = 1100L // < 250ms
        fake.onTimeChanged?.invoke(600L)
        assertEquals(500L, player.currentPosition.value)

        now = 1300L // >= 250ms
        fake.onTimeChanged?.invoke(800L)
        assertEquals(800L, player.currentPosition.value)

        player.setUiVisible(false)
        now = 2000L
        fake.onTimeChanged?.invoke(1500L)
        assertEquals(800L, player.currentPosition.value)

        player.cleanUp()
    }

    @Test
    fun replayGainScalesOutputVolumeWithoutRebuildingPlayer() {
        val (player, fake) = createPlayer()
        val s = Song(
            id = 5L,
            title = "Quiet",
            artist = "A",
            duration = 60_000,
            uri = "/music/q.flac",
            replayGainTrackDb = -6.0f
        )
        player.setReplayGainMode(ReplayGainMode.TRACK)
        player.play(s)
        waitForDispatcher()

        // -6 dB ≈ 0.501 -> ~50%
        assertTrue(fake.lastVolumePercent in 49..51, "Expected ~50%, got ${fake.lastVolumePercent}")
        player.cleanUp()
    }

    @Test
    fun eqPresetsAndCustomImportExportRoundTrip() {
        val (player, fake) = createPlayer()
        player.applyEqPreset("Rock")
        waitForDispatcher()
        assertEquals("Rock", player.currentEqPreset.value)
        assertEquals(4.0f, fake.lastEqBands5[0])

        player.saveCustomEqPreset("Late Night")
        waitForDispatcher()
        val json = player.exportCustomEqPresets()
        assertTrue(json.contains("Late Night"))

        player.deleteCustomEqPreset(player.customEqPresets.value.first().id)
        waitForDispatcher()
        assertFalse(player.customEqPresets.value.any { it.name == "Late Night" })

        assertTrue(player.importCustomEqPresets(json))
        waitForDispatcher()
        assertTrue(player.customEqPresets.value.any { it.name == "Late Night" })

        player.cleanUp()
    }

    @Test
    fun fiveToTenBandMappingIncludesBassBoostShelf() {
        val mapped = VlcPlaybackBackend.mapFiveToTenBands(listOf(2f, 0f, 0f, 0f, 0f), bassBoostStrength = 500)
        assertEquals(10, mapped.size)
        // 500/1000 * 6dB = +3dB added to band 0 (+2dB -> +5dB)
        assertEquals(5.0f, mapped[0], 0.01f)
    }
}
