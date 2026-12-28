package com.tushar.voidplayer.sync.schedule

import com.tushar.voidplayer.model.Song

/**
 * Optional extension for [com.tushar.voidplayer.player.AudioPlayer] implementations
 * that support scheduled Listen Together playback (§3).
 */
interface SyncablePlayer {
    /**
     * Plays the host's [song] from [positionMs] at [startAtLocalNanos], at the host's [rate]. It becomes the whole
     * queue and stays out of listening stats and the saved resume state.
     */
    fun playScheduled(song: Song, startAtLocalNanos: Long, positionMs: Long, rate: Float)

    /** Position right now, also while the screen is off and `currentPosition` is not updated. */
    fun livePositionMs(): Long?
    fun setRateNudge(factor: Float)

    /** Ends following and puts the user's own [queue] back, paused, unless they already play something else. */
    fun stopFollowing(queue: List<Song>, song: Song?, positionMs: Long)
}

/**
 * Authoritative host playback timeline (§8.1).
 */
data class PlaybackTimeline(
    val trackId: Long,
    val isPlaying: Boolean,
    val anchorHostNanos: Long,
    val anchorPositionMs: Long,
    val rate: Float = 1.0f
) {
    fun positionAt(hostNanos: Long): Long {
        if (!isPlaying) return anchorPositionMs
        val deltaMs = (hostNanos - anchorHostNanos) / 1_000_000.0
        return (anchorPositionMs + deltaMs * rate).toLong().coerceAtLeast(0L)
    }
}

sealed interface SyncCorrection {
    data object Hold : SyncCorrection
    data class Nudge(val factor: Float, val errorMs: Double) : SyncCorrection
    data class HardSeek(val targetMs: Long, val errorMs: Double) : SyncCorrection
}

/**
 * 250 ms playback correction loop (§8.5):
 * - |error| > 120 ms -> hard seek to target + lead (first 150 ms, then learned); ignore errors for 1 s
 * - 15 ms < |error| <= 120 ms -> rate nudge factor = 1 - clamp(error / 2000, -0.02, +0.02)
 * - |error| <= 8 ms (hysteresis) -> return to factor 1.0
 */
class SyncController {
    private val errorWindow = ArrayDeque<Double>()
    private var lastSeekAtLocalNanos: Long = Long.MIN_VALUE / 2
    private var nudging: Boolean = false
    private var seekLeadMs = SEEK_LEAD_MS
    private var checkSeek = false
    var currentFactor: Float = 1.0f
        private set

    fun evaluate(
        timeline: PlaybackTimeline,
        hostNowNanos: Long,
        localNowNanos: Long,
        actualOutputPositionMs: Long,
        outputDelayMs: Int = 0
    ): SyncCorrection {
        if (!timeline.isPlaying) {
            nudging = false
            currentFactor = 1.0f
            errorWindow.clear()
            return SyncCorrection.Hold
        }

        if (localNowNanos - lastSeekAtLocalNanos < SEEK_COOLDOWN_NANOS) {
            return SyncCorrection.Hold
        }

        val targetMs = timeline.positionAt(hostNowNanos) + outputDelayMs
        val rawError = (actualOutputPositionMs - targetMs).toDouble()
        if (checkSeek && kotlin.math.abs(rawError) <= MAX_SEEK_LEAD_MS) {
            // Seek time differs per device. A fixed lead can miss by more than the threshold and seek forever.
            seekLeadMs = (seekLeadMs - rawError.toLong()).coerceIn(0L, MAX_SEEK_LEAD_MS)
        }
        checkSeek = false
        errorWindow.addLast(rawError)
        while (errorWindow.size > MEDIAN_WINDOW) errorWindow.removeFirst()

        val error = median(errorWindow)
        val absError = kotlin.math.abs(error)

        if (absError > HARD_SEEK_THRESHOLD_MS) {
            lastSeekAtLocalNanos = localNowNanos
            errorWindow.clear()
            nudging = false
            currentFactor = 1.0f
            checkSeek = true
            return SyncCorrection.HardSeek(targetMs = (targetMs + seekLeadMs).coerceAtLeast(0L), errorMs = error)
        }

        val enterNudge = absError > NUDGE_ENTER_THRESHOLD_MS
        val exitNudge = nudging && absError <= NUDGE_EXIT_THRESHOLD_MS
        return when {
            enterNudge || (nudging && !exitNudge) -> {
                nudging = true
                val adjustment = (error / 2000.0).coerceIn(-MAX_NUDGE, MAX_NUDGE)
                currentFactor = (1.0 - adjustment).toFloat()
                SyncCorrection.Nudge(factor = currentFactor, errorMs = error)
            }
            else -> {
                nudging = false
                currentFactor = 1.0f
                SyncCorrection.Hold
            }
        }
    }

    fun reset() {
        errorWindow.clear()
        lastSeekAtLocalNanos = Long.MIN_VALUE / 2
        nudging = false
        checkSeek = false
        currentFactor = 1.0f
    }

    private fun median(values: Collection<Double>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    companion object {
        const val HARD_SEEK_THRESHOLD_MS = 120.0
        const val NUDGE_ENTER_THRESHOLD_MS = 15.0
        const val NUDGE_EXIT_THRESHOLD_MS = 8.0
        const val MAX_NUDGE = 0.02
        const val SEEK_LEAD_MS = 150L
        const val MAX_SEEK_LEAD_MS = 1_000L
        const val SEEK_COOLDOWN_NANOS = 1_000_000_000L
        const val MEDIAN_WINDOW = 4
    }
}
