package com.tushar.voidplayer.utils

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioDspHelpersTest {

    @Test
    fun parseReplayGainDbHandlesCommonTagFormats() {
        assertNull(AudioDspHelpers.parseReplayGainDb(null))
        assertNull(AudioDspHelpers.parseReplayGainDb("   "))
        assertNull(AudioDspHelpers.parseReplayGainDb("not a number"))
        assertNull(AudioDspHelpers.parseReplayGainDb("-45.0 dB"))
        assertNull(AudioDspHelpers.parseReplayGainDb("+35.0 dB"))

        assertEquals(-4.35f, AudioDspHelpers.parseReplayGainDb("-4.35 dB")!!, 0.001f)
        assertEquals(1.2f, AudioDspHelpers.parseReplayGainDb("+1.2db")!!, 0.001f)
        assertEquals(-6.0f, AudioDspHelpers.parseReplayGainDb("\u22126.0")!!, 0.001f)
        assertEquals(0f, AudioDspHelpers.parseReplayGainDb("0.00 dB")!!, 0.001f)
    }

    @Test
    fun selectReplayGainDbRespectsModeAndFallback() {
        assertNull(AudioDspHelpers.selectReplayGainDb(ReplayGainMode.OFF, -5f, -3f))
        assertEquals(-5f, AudioDspHelpers.selectReplayGainDb(ReplayGainMode.TRACK, -5f, -3f))
        assertEquals(-3f, AudioDspHelpers.selectReplayGainDb(ReplayGainMode.TRACK, null, -3f))
        assertEquals(-3f, AudioDspHelpers.selectReplayGainDb(ReplayGainMode.ALBUM, -5f, -3f))
        assertEquals(-5f, AudioDspHelpers.selectReplayGainDb(ReplayGainMode.ALBUM, -5f, null))
    }

    @Test
    fun replayGainToVolumeMultiplierConvertsDecibelsSafely() {
        assertEquals(1.0f, AudioDspHelpers.replayGainToVolumeMultiplier(null))
        assertEquals(1.0f, AudioDspHelpers.replayGainToVolumeMultiplier(Float.NaN))
        assertEquals(1.0f, AudioDspHelpers.replayGainToVolumeMultiplier(0f))

        // -6 dB is approximately half amplitude (~0.501187)
        val half = AudioDspHelpers.replayGainToVolumeMultiplier(-6.0206f)
        assertTrue(abs(half - 0.5f) < 0.01f)

        // Positive gain is clamped at 1.0f when preventing clipping, allowed above when disabled
        assertEquals(1.0f, AudioDspHelpers.replayGainToVolumeMultiplier(4.0f, preventClipping = true))
        assertTrue(AudioDspHelpers.replayGainToVolumeMultiplier(4.0f, preventClipping = false) > 1.4f)

        // Preamp shifts attenuation cleanly
        val withPreamp = AudioDspHelpers.replayGainToVolumeMultiplier(-3f, preampDb = -3f)
        assertTrue(abs(withPreamp - 0.501f) < 0.02f)

        // Extreme negative gain floors at 0.05f
        assertEquals(0.05f, AudioDspHelpers.replayGainToVolumeMultiplier(-40f))
    }

    @Test
    fun replayGainModeRoundTripsStorageKeys() {
        assertEquals(ReplayGainMode.OFF, ReplayGainMode.fromKey(null))
        assertEquals(ReplayGainMode.TRACK, ReplayGainMode.fromKey("TRACK"))
        assertEquals(ReplayGainMode.ALBUM, ReplayGainMode.fromKey("album"))
        assertEquals(ReplayGainMode.OFF, ReplayGainMode.fromKey("unknown"))
    }

    @Test
    fun autoVibeEqMapsAllSmlCategoriesAndFallbacks() {
        assertEquals("Acoustic", AudioDspHelpers.autoVibeEqPresetForCategory("night_vibes"))
        assertEquals("Acoustic", AudioDspHelpers.autoVibeEqPresetForCategory("Night Vibes & Lo-Fi"))
        assertEquals("Bass Boost", AudioDspHelpers.autoVibeEqPresetForCategory("high_energy"))
        assertEquals("Acoustic", AudioDspHelpers.autoVibeEqPresetForCategory("Deep Focus & Study"))
        assertEquals("Acoustic", AudioDspHelpers.autoVibeEqPresetForCategory("acoustic_folk"))
        assertEquals("Vocal Pop", AudioDspHelpers.autoVibeEqPresetForCategory("Romance & Heartfelt"))
        assertEquals("Vocal Pop", AudioDspHelpers.autoVibeEqPresetForCategory("euphoric_pop"))
        assertEquals("Electronic", AudioDspHelpers.autoVibeEqPresetForCategory("Late Night Drive & Synthwave"))
        assertEquals("Electronic", AudioDspHelpers.autoVibeEqPresetForCategory("extended"))
        assertEquals("Rock", AudioDspHelpers.autoVibeEqPresetForCategory("Heavy Metal & Hardcore"))
        assertEquals("Flat", AudioDspHelpers.autoVibeEqPresetForCategory(""))
        assertEquals("Flat", AudioDspHelpers.autoVibeEqPresetForCategory(null))
        assertEquals("Flat", AudioDspHelpers.autoVibeEqPresetForCategory("unrecognized category"))
    }
}
