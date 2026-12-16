package com.tushar.voidplayer.utils

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class VisualizerMode(val storageKey: String, val label: String) {
    OFF("off", "Off"),
    BARS("bars", "Bars"),
    LINE("line", "Line");

    companion object {
        fun fromKey(key: String?): VisualizerMode =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: OFF
    }
}

/**
 * 1024-point radix-2 FFT spectrum analyzer producing 32 log-spaced bands (40 Hz–16 kHz)
 * normalized to `0f..1f` with fast attack and ~300 ms exponential decay.
 *
 * Pre-allocates all working buffers so frame updates perform zero heap allocations.
 */
class SpectrumAnalyzer {

    companion object {
        const val FFT_SIZE = 1024
        const val BAND_COUNT = 32
        private const val MIN_FREQ_HZ = 40.0
        private const val MAX_FREQ_HZ = 16000.0
        private const val DECAY_TAU_SEC = 0.30f
        private const val ATTACK_ALPHA = 0.65f
        private const val MIN_DB = -60f
        private const val MAX_DB = 0f
    }

    private val real = FloatArray(FFT_SIZE)
    private val imag = FloatArray(FFT_SIZE)
    private val magnitudes = FloatArray(FFT_SIZE / 2)
    private val smoothed = FloatArray(BAND_COUNT)
    private val output = FloatArray(BAND_COUNT)
    private val hannWindow = FloatArray(FFT_SIZE) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
    }

    private val bandLowBin = IntArray(BAND_COUNT)
    private val bandHighBin = IntArray(BAND_COUNT)
    private var cachedSampleRate = -1

    init {
        recomputeBandBins(44100)
    }

    private fun recomputeBandBins(sampleRateHz: Int) {
        val sr = sampleRateHz.coerceAtLeast(8000)
        if (sr == cachedSampleRate) return
        cachedSampleRate = sr
        val nyquist = sr / 2.0
        val maxFreq = minOf(MAX_FREQ_HZ, nyquist * 0.98)
        val ratio = maxFreq / MIN_FREQ_HZ
        val binHz = sr.toDouble() / FFT_SIZE

        for (b in 0 until BAND_COUNT) {
            val f0 = MIN_FREQ_HZ * ratio.pow(b.toDouble() / BAND_COUNT)
            val f1 = MIN_FREQ_HZ * ratio.pow((b + 1).toDouble() / BAND_COUNT)
            val low = (f0 / binHz).toInt().coerceIn(1, FFT_SIZE / 2 - 1)
            val high = (f1 / binHz).toInt().coerceIn(low, FFT_SIZE / 2 - 1)
            bandLowBin[b] = low
            bandHighBin[b] = high
        }
    }

    /**
     * Analyzes [monoSamples] (up to [FFT_SIZE] samples in `-1f..1f`) and returns a shared
     * [FloatArray] of length [BAND_COUNT] with values in `0f..1f`.
     */
    fun analyze(
        monoSamples: FloatArray,
        sampleCount: Int = monoSamples.size,
        sampleRateHz: Int = 44100,
        dtSeconds: Float = 1f / 30f
    ): FloatArray {
        recomputeBandBins(sampleRateHz)
        val count = minOf(sampleCount, monoSamples.size, FFT_SIZE)
        for (i in 0 until count) {
            real[i] = monoSamples[i] * hannWindow[i]
            imag[i] = 0f
        }
        for (i in count until FFT_SIZE) {
            real[i] = 0f
            imag[i] = 0f
        }

        fftInPlace(real, imag)

        // Coherent gain of Hann window is 0.5, FFT scale is N/2 -> normalize by N/4.
        val scale = 4f / FFT_SIZE
        for (k in 1 until FFT_SIZE / 2) {
            val re = real[k]
            val im = imag[k]
            magnitudes[k] = sqrt(re * re + im * im) * scale
        }

        val decayFactor = exp((-dtSeconds.coerceIn(0.001f, 0.5f) / DECAY_TAU_SEC).toDouble()).toFloat()
        for (b in 0 until BAND_COUNT) {
            var peak = 0f
            val lo = bandLowBin[b]
            val hi = bandHighBin[b]
            for (k in lo..hi) {
                if (magnitudes[k] > peak) peak = magnitudes[k]
            }
            val db = if (peak > 1e-7f) 20f * log10(peak) else MIN_DB
            val target = ((db - MIN_DB) / (MAX_DB - MIN_DB)).coerceIn(0f, 1f)
            val prev = smoothed[b]
            val next = if (target >= prev) {
                prev + ATTACK_ALPHA * (target - prev)
            } else {
                maxOf(target, prev * decayFactor)
            }
            smoothed[b] = next
            output[b] = next
        }
        return output
    }

    fun reset() {
        smoothed.fill(0f)
        output.fill(0f)
    }

    private fun fftInPlace(re: FloatArray, im: FloatArray) {
        val n = FFT_SIZE
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }

        var len = 2
        while (len <= n) {
            val half = len shr 1
            val ang = -2.0 * PI / len
            val wLenRe = cos(ang).toFloat()
            val wLenIm = sin(ang).toFloat()
            var start = 0
            while (start < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until half) {
                    val uRe = re[start + k]
                    val uIm = im[start + k]
                    val vIdx = start + k + half
                    val tRe = re[vIdx] * wRe - im[vIdx] * wIm
                    val tIm = re[vIdx] * wIm + im[vIdx] * wRe
                    re[start + k] = uRe + tRe
                    im[start + k] = uIm + tIm
                    re[vIdx] = uRe - tRe
                    im[vIdx] = uIm - tIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                start += len
            }
            len = len shl 1
        }
    }
}
