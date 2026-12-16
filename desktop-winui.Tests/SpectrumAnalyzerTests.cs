using System;
using System.IO;
using System.Text.Json;
using VoidPlayer.WinUI.Services;
using Xunit;

namespace VoidPlayer.WinUI.Tests;

public class SpectrumAnalyzerTests
{
    [Fact]
    public void MatchesSharedSpectrumFixtures()
    {
        string fixturePath = Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "test-fixtures", "spectrum-v27.json");
        using var doc = JsonDocument.Parse(File.ReadAllText(fixturePath));
        int sr = doc.RootElement.GetProperty("sampleRateHz").GetInt32();
        int fftSize = doc.RootElement.GetProperty("fftSize").GetInt32();

        foreach (var c in doc.RootElement.GetProperty("cases").EnumerateArray())
        {
            var analyzer = new SpectrumAnalyzer();
            string type = c.GetProperty("type").GetString()!;
            var samples = new float[fftSize];
            if (type == "sine")
            {
                double freq = c.GetProperty("freqHz").GetDouble();
                double amp = c.GetProperty("amplitude").GetDouble();
                for (int i = 0; i < fftSize; i++)
                {
                    samples[i] = (float)(amp * Math.Sin(2.0 * Math.PI * freq * i / sr));
                }
            }

            float[] bands = analyzer.Analyze(samples, sr, 1f / 30f);
            Assert.Equal(SpectrumAnalyzer.BandCount, bands.Length);

            int expectedPeak = c.GetProperty("peakBand").GetInt32();
            if (expectedPeak < 0)
            {
                float maxVal = c.GetProperty("maxValue").GetSingle();
                Assert.All(bands, b => Assert.True(b <= maxVal));
            }
            else
            {
                int actualPeak = 0;
                for (int i = 1; i < bands.Length; i++)
                {
                    if (bands[i] > bands[actualPeak]) actualPeak = i;
                }
                Assert.InRange(actualPeak, expectedPeak - 1, expectedPeak + 1);
                Assert.True(bands[actualPeak] >= c.GetProperty("minPeakValue").GetSingle());
            }
        }
    }
}
