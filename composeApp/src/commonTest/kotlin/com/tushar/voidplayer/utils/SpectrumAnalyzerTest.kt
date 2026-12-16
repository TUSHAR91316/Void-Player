package com.tushar.voidplayer.utils

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpectrumAnalyzerTest {

    @Test
    fun silenceProducesZeroBands() {
        val analyzer = SpectrumAnalyzer()
        val bands = analyzer.analyze(FloatArray(SpectrumAnalyzer.FFT_SIZE))
        assertEquals(SpectrumAnalyzer.BAND_COUNT, bands.size)
        assertTrue(bands.all { it == 0f })
    }

    @Test
    fun pureSine440HzPeaksAroundBand12AndDecaysSmoothly() {
        val analyzer = SpectrumAnalyzer()
        val sr = 44100
        val samples = FloatArray(SpectrumAnalyzer.FFT_SIZE) { i ->
            (0.8 * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
        }
        val bands = analyzer.analyze(samples, sampleRateHz = sr, dtSeconds = 1f / 30f)
        val peakIdx = bands.indices.maxByOrNull { bands[it] } ?: -1
        assertTrue(peakIdx in 11..13, "Expected 440Hz peak near band 12, got $peakIdx")
        val peakBefore = bands[peakIdx]
        assertTrue(peakBefore > 0.55f, "Expected strong peak, got $peakBefore")

        val afterSilence = analyzer.analyze(FloatArray(SpectrumAnalyzer.FFT_SIZE), sr, dtSeconds = 1f / 30f)
        assertTrue(afterSilence[peakIdx] < peakBefore && afterSilence[peakIdx] > 0.3f)
    }

    @Test
    fun pureSine4000HzPeaksInUpperMidBand() {
        val analyzer = SpectrumAnalyzer()
        val sr = 44100
        val samples = FloatArray(SpectrumAnalyzer.FFT_SIZE) { i ->
            (0.8 * sin(2.0 * PI * 4000.0 * i / sr)).toFloat()
        }
        val bands = analyzer.analyze(samples, sampleRateHz = sr, dtSeconds = 1f / 30f)
        val peakIdx = bands.indices.maxByOrNull { bands[it] } ?: -1
        assertTrue(peakIdx in 23..25, "Expected 4kHz peak near band 24, got $peakIdx")
        assertTrue(bands[peakIdx] > 0.55f)
    }
}
