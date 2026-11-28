using System;
using System.Collections.Generic;
using System.Diagnostics;
using VoidPlayer.WinUI.Services;
using Xunit;

namespace VoidPlayer.WinUI.Tests;

public sealed class Benchmark20kTests
{
    private sealed class SyntheticTrack
    {
        public required int Id { get; init; }
        public required string Title { get; init; }
        public required string Artist { get; init; }
        public required string Album { get; init; }
    }

    private static List<SyntheticTrack> BuildLibrary(int count = 20_000)
    {
        string[] artists = ["Télépopmusik", "Møme", "Kavinsky", "Ólafur Arnalds", "Bonobo", "Sigur Rós", "Phoenix"];
        string[] albums = ["Chronicle", "Énergie", "Nocturne", "Mirage", "Odyssey", "Solstice"];
        var list = new List<SyntheticTrack>(count);
        for (int i = 0; i < count; i++)
        {
            list.Add(new SyntheticTrack
            {
                Id = i + 1,
                Title = i % 7 == 0 ? $"Track {i + 1} - Café Lumière" : $"Track {i + 1} Midnight Drift",
                Artist = artists[i % artists.Length],
                Album = albums[(i / artists.Length) % albums.Length]
            });
        }
        return list;
    }

    [Fact]
    public void SearchAndBulkReplaceStayUnderTargetAt20kTracks()
    {
        var tracks = BuildLibrary(20_000);
        var collection = new BulkObservableCollection<SyntheticTrack>();

        // Warm search key cache at library load
        foreach (var t in tracks)
            SearchText.KeyFor(t, t.Title, t.Artist, t.Album);

        string query = SearchText.Fold("cafe lumiere");
        var sw = Stopwatch.StartNew();
        var matches = new List<SyntheticTrack>();
        foreach (var t in tracks)
        {
            if (SearchText.Matches(t, t.Title, t.Artist, t.Album, query))
                matches.Add(t);
        }
        int notifyCount = 0;
        collection.CollectionChanged += (_, _) => notifyCount++;
        collection.ReplaceAll(matches);
        sw.Stop();

        Assert.NotEmpty(matches);
        Assert.Equal(1, notifyCount);
        Assert.True(sw.Elapsed.TotalMilliseconds < 200.0, $"20k Windows search+replace regressed: {sw.Elapsed.TotalMilliseconds:F2} ms");
    }
}
