package com.tushar.voidplayer.sync

import com.tushar.voidplayer.sync.schedule.PlaybackTimeline
import com.tushar.voidplayer.sync.schedule.SyncController
import com.tushar.voidplayer.sync.schedule.SyncCorrection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SyncControllerTest {

    @Test
    fun timelineComputesPausedAndPlayingPositions() {
        val paused = PlaybackTimeline(1L, isPlaying = false, anchorHostNanos = 1_000_000_000L, anchorPositionMs = 5_000L)
        assertEquals(5_000L, paused.positionAt(9_000_000_000L))

        val playing = PlaybackTimeline(1L, isPlaying = true, anchorHostNanos = 1_000_000_000L, anchorPositionMs = 5_000L, rate = 1.5f)
        assertEquals(8_000L, playing.positionAt(3_000_000_000L))
    }

    @Test
    fun triggersHardSeekWithCooldownAndNudgeWithHysteresis() {
        val controller = SyncController()
        val timeline = PlaybackTimeline(1L, isPlaying = true, anchorHostNanos = 0L, anchorPositionMs = 10_000L)

        // +200 ms ahead -> hard seek with +150 ms lead
        val seek = controller.evaluate(timeline, hostNowNanos = 0L, localNowNanos = 1_000_000_000L, actualOutputPositionMs = 10_200L)
        assertIs<SyncCorrection.HardSeek>(seek)
        assertEquals(10_150L, seek.targetMs)

        // Inside 1 s cooldown -> Hold
        val cooled = controller.evaluate(timeline, hostNowNanos = 0L, localNowNanos = 1_500_000_000L, actualOutputPositionMs = 10_500L)
        assertIs<SyncCorrection.Hold>(cooled)

        // After cooldown, +50 ms ahead -> nudge slower (< 1.0)
        val nudge = controller.evaluate(timeline, hostNowNanos = 0L, localNowNanos = 2_500_000_000L, actualOutputPositionMs = 10_050L)
        assertIs<SyncCorrection.Nudge>(nudge)
        assertTrue(nudge.factor < 1.0f && nudge.factor >= 0.98f)

        // Dead band hysteresis: at 10 ms error, stays nudging
        val stayNudging = controller.evaluate(timeline, hostNowNanos = 0L, localNowNanos = 2_750_000_000L, actualOutputPositionMs = 10_010L)
        assertIs<SyncCorrection.Nudge>(stayNudging)

        // Reset error window below 8 ms -> Hold
        repeat(4) {
            controller.evaluate(timeline, hostNowNanos = 0L, localNowNanos = 3_000_000_000L + it * 250_000_000L, actualOutputPositionMs = 10_002L)
        }
        val settled = controller.evaluate(timeline, hostNowNanos = 0L, localNowNanos = 4_000_000_000L, actualOutputPositionMs = 10_002L)
        assertIs<SyncCorrection.Hold>(settled)
        assertEquals(1.0f, controller.currentFactor)
    }

    @Test
    fun stopsSeekingHoweverLongASeekTakesOnTheDevice() {
        for (seekTakesMs in listOf(0L, 60L, 150L, 400L)) {
            val controller = SyncController()
            val timeline = PlaybackTimeline(1L, true, 0L, 0L)
            var offsetMs = 30_000L // Actual position minus the host's.
            var seeks = 0
            for (tick in 1L..60L) {
                val nowMs = tick * 250L
                val c = controller.evaluate(timeline, nowMs * 1_000_000L, nowMs * 1_000_000L, nowMs + offsetMs)
                if (c is SyncCorrection.HardSeek) {
                    seeks++
                    offsetMs = c.targetMs - nowMs - seekTakesMs
                }
            }
            assertTrue(seeks <= 2, "a seek of $seekTakesMs ms led to $seeks seeks")
            assertTrue(kotlin.math.abs(offsetMs) <= 120L, "still $offsetMs ms off")
        }
    }
}
