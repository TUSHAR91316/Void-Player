using VoidPlayer.WinUI.Services;
using Xunit;

namespace VoidPlayer.WinUI.Tests;

public class FolderTreeTests
{
    private sealed record StubTrack(string Title, string Path);

    [Fact]
    public void NormalizeDirectoryPath_HandlesEmptyAndSlashes()
    {
        Assert.Equal(string.Empty, FolderTree.NormalizeDirectoryPath(null));
        Assert.Equal(string.Empty, FolderTree.NormalizeDirectoryPath(""));
        Assert.Equal(string.Empty, FolderTree.NormalizeDirectoryPath("song.mp3"));
        Assert.Equal("D:/Music/Jazz", FolderTree.NormalizeDirectoryPath(@"D:\Music\Jazz\track.flac"));
    }

    [Fact]
    public void Build_GroupsUnderMonitoredRootsAndCollectsSubtree()
    {
        Assert.Empty(FolderTree.Build<StubTrack>([], t => t.Path, t => t.Title));

        var tracks = new[]
        {
            new StubTrack("B Tune", @"D:\Music\Rock\90s\b.flac"),
            new StubTrack("A Tune", @"D:\Music\Rock\a.mp3"),
            new StubTrack("Solo", @"D:\Music\solo.wav"),
            new StubTrack("External", @"E:\Downloads\ext.mp3"),
            new StubTrack("Relative", "rel.mp3")
        };

        var roots = FolderTree.Build(
            tracks,
            t => t.Path,
            t => t.Title,
            [@"D:\Music"]);

        // Monitored root becomes "Music", external drive becomes "E/Downloads", relative becomes RootLabel
        Assert.Equal(["E", "Music", FolderTree.RootLabel], roots.Select(r => r.Name));

        var musicNode = roots[1];
        Assert.Equal("Music (3)", musicNode.DisplayLabel);
        Assert.Equal(["Solo"], musicNode.DirectItems.Select(t => t.Title));
        Assert.Equal(["Rock"], musicNode.Children.Select(c => c.Name));

        var rockNode = musicNode.Children[0];
        Assert.Equal(2, rockNode.TotalItemCount);
        Assert.Equal(["Solo", "A Tune", "B Tune"], FolderTree.CollectSubtreeItems(musicNode).Select(t => t.Title));
    }
}
