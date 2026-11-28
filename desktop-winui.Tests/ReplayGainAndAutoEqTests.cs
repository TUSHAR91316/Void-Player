using VoidPlayer.WinUI.Services;
using Xunit;

namespace VoidPlayer.WinUI.Tests;

public class ReplayGainAndAutoEqTests
{
    [Theory]
    [InlineData(null, ReplayGainMode.Off)]
    [InlineData("", ReplayGainMode.Off)]
    [InlineData("track", ReplayGainMode.Track)]
    [InlineData("ALBUM", ReplayGainMode.Album)]
    [InlineData("other", ReplayGainMode.Off)]
    public void ParseMode_ReturnsExpectedEnum(string? raw, ReplayGainMode expected)
    {
        Assert.Equal(expected, ReplayGainAndAutoEq.ParseMode(raw));
    }

    [Fact]
    public void ParseReplayGainDb_HandlesValidAndInvalidInputs()
    {
        Assert.Null(ReplayGainAndAutoEq.ParseReplayGainDb(null));
        Assert.Null(ReplayGainAndAutoEq.ParseReplayGainDb("  "));
        Assert.Null(ReplayGainAndAutoEq.ParseReplayGainDb("abc"));
        Assert.Null(ReplayGainAndAutoEq.ParseReplayGainDb("-40 dB"));
        Assert.Null(ReplayGainAndAutoEq.ParseReplayGainDb("+31 dB"));

        Assert.Equal(-4.35, ReplayGainAndAutoEq.ParseReplayGainDb("-4.35 dB")!.Value, 3);
        Assert.Equal(2.5, ReplayGainAndAutoEq.ParseReplayGainDb("+2.50dB")!.Value, 3);
        Assert.Equal(-6.0, ReplayGainAndAutoEq.ParseReplayGainDb("\u22126.0")!.Value, 3);
    }

    [Fact]
    public void SelectGainDb_RespectsModeAndFallbacks()
    {
        Assert.Null(ReplayGainAndAutoEq.SelectGainDb(ReplayGainMode.Off, -5.0, -3.0));
        Assert.Equal(-5.0, ReplayGainAndAutoEq.SelectGainDb(ReplayGainMode.Track, -5.0, -3.0));
        Assert.Equal(-3.0, ReplayGainAndAutoEq.SelectGainDb(ReplayGainMode.Track, null, -3.0));
        Assert.Equal(-3.0, ReplayGainAndAutoEq.SelectGainDb(ReplayGainMode.Album, -5.0, -3.0));
        Assert.Equal(-5.0, ReplayGainAndAutoEq.SelectGainDb(ReplayGainMode.Album, -5.0, null));
        Assert.Null(ReplayGainAndAutoEq.SelectGainDb((ReplayGainMode)99, -5.0, -3.0));
    }

    [Fact]
    public void GainDbToVolumeMultiplier_ScalesAndClampsProperly()
    {
        Assert.Equal(1.0, ReplayGainAndAutoEq.GainDbToVolumeMultiplier(null));
        Assert.Equal(1.0, ReplayGainAndAutoEq.GainDbToVolumeMultiplier(double.NaN));
        Assert.Equal(1.0, ReplayGainAndAutoEq.GainDbToVolumeMultiplier(-2.0, double.PositiveInfinity));
        Assert.InRange(ReplayGainAndAutoEq.GainDbToVolumeMultiplier(-6.0206), 0.49, 0.51);
        Assert.Equal(1.0, ReplayGainAndAutoEq.GainDbToVolumeMultiplier(5.0, preventClipping: true));
        Assert.True(ReplayGainAndAutoEq.GainDbToVolumeMultiplier(5.0, preventClipping: false) > 1.5);
        Assert.Equal(0.05, ReplayGainAndAutoEq.GainDbToVolumeMultiplier(-40.0));
    }

    [Theory]
    [InlineData(null, "Flat")]
    [InlineData("", "Flat")]
    [InlineData("Night Vibes & Lo-Fi", "Acoustic")]
    [InlineData("High Energy & Workout", "Bass Boost")]
    [InlineData("Deep Focus & Study", "Acoustic")]
    [InlineData("Acoustic & Indie Folk", "Acoustic")]
    [InlineData("Romance & Heartfelt", "Vocal Pop")]
    [InlineData("Euphoric & Pop", "Vocal Pop")]
    [InlineData("Late Night Drive & Synthwave", "Electronic")]
    [InlineData("Extended & Masterpieces", "Electronic")]
    [InlineData("Heavy Metal & Hardcore", "Rock")]
    [InlineData("unknown", "Flat")]
    public void AutoVibePresetForCategory_MapsExpectedPresets(string? input, string expected)
    {
        Assert.Equal(expected, ReplayGainAndAutoEq.AutoVibePresetForCategory(input));
    }

    [Fact]
    public void BandsForPreset_Returns5BandProfiles()
    {
        Assert.Equal([8d, 6d, 2d, 0d, -1d], ReplayGainAndAutoEq.BandsForPreset("Bass Boost"));
        Assert.Equal([-2d, 1d, 5d, 4d, 2d], ReplayGainAndAutoEq.BandsForPreset("Vocal Pop"));
        Assert.Equal([6d, 3d, 0d, 4d, 7d], ReplayGainAndAutoEq.BandsForPreset("Electronic"));
        Assert.Equal([3d, 2d, 1d, 2d, 3d], ReplayGainAndAutoEq.BandsForPreset("Acoustic"));
        Assert.Equal([5d, 3d, -1d, 3d, 5d], ReplayGainAndAutoEq.BandsForPreset("Rock"));
        Assert.Equal([0d, 0d, 0d, 0d, 0d], ReplayGainAndAutoEq.BandsForPreset(null));
    }
}
