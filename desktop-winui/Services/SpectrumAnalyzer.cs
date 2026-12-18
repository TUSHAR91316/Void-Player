using System;

namespace VoidPlayer.WinUI.Services;

/// <summary>
/// 1024-point radix-2 FFT spectrum analyzer producing 32 log-spaced bands (40 Hz–16 kHz)
/// normalized to 0..1 with fast attack and ~300 ms exponential decay.
/// Mirrors composeApp/src/commonMain/.../SpectrumAnalyzer.kt.
/// </summary>
public sealed class SpectrumAnalyzer
{
    public const int FftSize = 1024;
    public const int BandCount = 32;
    private const double MinFreqHz = 40.0;
    private const double MaxFreqHz = 16000.0;
    private const float DecayTauSec = 0.30f;
    private const float AttackAlpha = 0.65f;
    private const float MinDb = -60f;
    private const float MaxDb = 0f;

    private readonly float[] _real = new float[FftSize];
    private readonly float[] _imag = new float[FftSize];
    private readonly float[] _magnitudes = new float[FftSize / 2];
    private readonly float[] _smoothed = new float[BandCount];
    private readonly float[] _output = new float[BandCount];
    private readonly float[] _hannWindow = new float[FftSize];
    private readonly int[] _bandLowBin = new int[BandCount];
    private readonly int[] _bandHighBin = new int[BandCount];
    private int _cachedSampleRate = -1;

    public SpectrumAnalyzer()
    {
        for (int i = 0; i < FftSize; i++)
        {
            _hannWindow[i] = (float)(0.5 * (1.0 - Math.Cos(2.0 * Math.PI * i / (FftSize - 1))));
        }
        RecomputeBandBins(44100);
    }

    private void RecomputeBandBins(int sampleRateHz)
    {
        int sr = Math.Max(sampleRateHz, 8000);
        if (sr == _cachedSampleRate) return;
        _cachedSampleRate = sr;

        double nyquist = sr / 2.0;
        double maxFreq = Math.Min(MaxFreqHz, nyquist * 0.98);
        double ratio = maxFreq / MinFreqHz;
        double binHz = (double)sr / FftSize;

        for (int b = 0; b < BandCount; b++)
        {
            double f0 = MinFreqHz * Math.Pow(ratio, (double)b / BandCount);
            double f1 = MinFreqHz * Math.Pow(ratio, (double)(b + 1) / BandCount);
            int low = Math.Clamp((int)(f0 / binHz), 1, FftSize / 2 - 1);
            int high = Math.Clamp((int)(f1 / binHz), low, FftSize / 2 - 1);
            _bandLowBin[b] = low;
            _bandHighBin[b] = high;
        }
    }

    public float[] Analyze(ReadOnlySpan<float> monoSamples, int sampleRateHz = 44100, float dtSeconds = 1f / 30f)
    {
        RecomputeBandBins(sampleRateHz);
        int count = Math.Min(monoSamples.Length, FftSize);
        for (int i = 0; i < count; i++)
        {
            float sample = monoSamples[i];
            _real[i] = float.IsFinite(sample) ? sample * _hannWindow[i] : 0f;
            _imag[i] = 0f;
        }
        for (int i = count; i < FftSize; i++)
        {
            _real[i] = 0f;
            _imag[i] = 0f;
        }

        FftInPlace(_real, _imag);

        float scale = 4f / FftSize;
        for (int k = 1; k < FftSize / 2; k++)
        {
            float re = _real[k];
            float im = _imag[k];
            _magnitudes[k] = MathF.Sqrt(re * re + im * im) * scale;
        }

        float dt = float.IsFinite(dtSeconds) ? Math.Clamp(dtSeconds, 0.001f, 0.5f) : 1f / 30f;
        float decayFactor = MathF.Exp(-dt / DecayTauSec);

        for (int b = 0; b < BandCount; b++)
        {
            float peak = 0f;
            int lo = _bandLowBin[b];
            int hi = _bandHighBin[b];
            for (int k = lo; k <= hi; k++)
            {
                if (_magnitudes[k] > peak) peak = _magnitudes[k];
            }
            float db = peak > 1e-7f ? 20f * MathF.Log10(peak) : MinDb;
            float target = Math.Clamp((db - MinDb) / (MaxDb - MinDb), 0f, 1f);
            float prev = _smoothed[b];
            float next = target >= prev
                ? prev + AttackAlpha * (target - prev)
                : MathF.Max(target, prev * decayFactor);
            _smoothed[b] = next;
            _output[b] = next;
        }

        return _output;
    }

    public void Reset()
    {
        Array.Clear(_smoothed);
        Array.Clear(_output);
    }

    private static void FftInPlace(float[] re, float[] im)
    {
        int n = FftSize;
        int j = 0;
        for (int i = 1; i < n; i++)
        {
            int bit = n >> 1;
            while ((j & bit) != 0)
            {
                j ^= bit;
                bit >>= 1;
            }
            j ^= bit;
            if (i < j)
            {
                (re[i], re[j]) = (re[j], re[i]);
                (im[i], im[j]) = (im[j], im[i]);
            }
        }

        for (int len = 2; len <= n; len <<= 1)
        {
            int half = len >> 1;
            double ang = -2.0 * Math.PI / len;
            float wLenRe = (float)Math.Cos(ang);
            float wLenIm = (float)Math.Sin(ang);
            for (int start = 0; start < n; start += len)
            {
                float wRe = 1f;
                float wIm = 0f;
                for (int k = 0; k < half; k++)
                {
                    float uRe = re[start + k];
                    float uIm = im[start + k];
                    int vIdx = start + k + half;
                    float tRe = re[vIdx] * wRe - im[vIdx] * wIm;
                    float tIm = re[vIdx] * wIm + im[vIdx] * wRe;
                    re[start + k] = uRe + tRe;
                    im[start + k] = uIm + tIm;
                    re[vIdx] = uRe - tRe;
                    im[vIdx] = uIm - tIm;
                    float nextWRe = wRe * wLenRe - wIm * wLenIm;
                    wIm = wRe * wLenIm + wIm * wLenRe;
                    wRe = nextWRe;
                }
            }
        }
    }
}
