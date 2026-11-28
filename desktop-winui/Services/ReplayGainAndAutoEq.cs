using System;
using System.Globalization;
using System.Text.RegularExpressions;

namespace VoidPlayer.WinUI.Services;

public enum ReplayGainMode
{
    Off,
    Track,
    Album
}

/// <summary>
/// Pure DSP calculations for ReplayGain attenuation and SML Auto-vibe EQ preset mapping.
/// </summary>
public static partial class ReplayGainAndAutoEq
{
    [GeneratedRegex(@"[-+]?\d+(?:\.\d+)?")]
    private static partial Regex GainNumberRegex();

    public static ReplayGainMode ParseMode(string? key)
    {
        if (string.IsNullOrWhiteSpace(key)) return ReplayGainMode.Off;
        return key.Trim().ToLowerInvariant() switch
        {
            "track" => ReplayGainMode.Track,
            "album" => ReplayGainMode.Album,
            _ => ReplayGainMode.Off
        };
    }

    public static double? ParseReplayGainDb(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return null;
        string normalized = raw.Replace('\u2212', '-').Trim();
        var match = GainNumberRegex().Match(normalized);
        if (!match.Success) return null;
        if (!double.TryParse(match.Value, NumberStyles.Float, CultureInfo.InvariantCulture, out double value))
            return null;
        if (!double.IsFinite(value) || value < -30.0 || value > 30.0) return null;
        return value;
    }

    public static double? SelectGainDb(ReplayGainMode mode, double? trackGainDb, double? albumGainDb)
    {
        return mode switch
        {
            ReplayGainMode.Off => null,
            ReplayGainMode.Track => trackGainDb ?? albumGainDb,
            ReplayGainMode.Album => albumGainDb ?? trackGainDb,
            _ => null
        };
    }

    public static double GainDbToVolumeMultiplier(double? gainDb, double preampDb = 0.0, bool preventClipping = true)
    {
        if (gainDb is null || !double.IsFinite(gainDb.Value) || !double.IsFinite(preampDb))
            return 1.0;

        double totalDb = Math.Clamp(gainDb.Value + preampDb, -30.0, 30.0);
        double linear = Math.Pow(10.0, totalDb / 20.0);
        double maxMultiplier = preventClipping ? 1.0 : 2.0;
        return Math.Clamp(linear, 0.05, maxMultiplier);
    }

    public static string AutoVibePresetForCategory(string? categoryTitleOrId)
    {
        string key = (categoryTitleOrId ?? string.Empty).Trim().ToLowerInvariant();
        if (key.Length == 0) return "Flat";
        if (key == "night_vibes" || key.Contains("night", StringComparison.Ordinal) && !key.Contains("drive", StringComparison.Ordinal) || key.Contains("lo-fi", StringComparison.Ordinal) || key.Contains("lofi", StringComparison.Ordinal))
            return "Acoustic";
        if (key == "high_energy" || key.Contains("high energy", StringComparison.Ordinal) || key.Contains("workout", StringComparison.Ordinal))
            return "Bass Boost";
        if (key == "deep_focus" || key.Contains("focus", StringComparison.Ordinal) || key.Contains("study", StringComparison.Ordinal) || key == "acoustic_folk" || key.Contains("acoustic", StringComparison.Ordinal) || key.Contains("folk", StringComparison.Ordinal))
            return "Acoustic";
        if (key == "romance" || key.Contains("romance", StringComparison.Ordinal) || key.Contains("heartfelt", StringComparison.Ordinal) || key == "euphoric_pop" || key.Contains("euphoric", StringComparison.Ordinal) || key.Contains("pop", StringComparison.Ordinal))
            return "Vocal Pop";
        if (key == "late_night_drive" || key.Contains("drive", StringComparison.Ordinal) || key.Contains("synthwave", StringComparison.Ordinal) || key == "extended" || key.Contains("extended", StringComparison.Ordinal))
            return "Electronic";
        if (key == "heavy_metal" || key.Contains("metal", StringComparison.Ordinal) || key.Contains("rock", StringComparison.Ordinal))
            return "Rock";
        return "Flat";
    }

    public static double[] BandsForPreset(string? presetName) => (presetName ?? string.Empty).Trim() switch
    {
        "Bass Boost" => [8, 6, 2, 0, -1],
        "Vocal Pop" => [-2, 1, 5, 4, 2],
        "Electronic" => [6, 3, 0, 4, 7],
        "Acoustic" => [3, 2, 1, 2, 3],
        "Rock" => [5, 3, -1, 3, 5],
        _ => [0, 0, 0, 0, 0]
    };
}
