using VoidPlayer.WinUI.Services;
using Xunit;

namespace VoidPlayer.WinUI.Tests;

public class SqliteLibraryStoreTests
{
    [Fact]
    public void MigratesV24JsonAtomicallyAndIsIdempotent()
    {
        using var store = new SqliteLibraryStore("Data Source=:memory:");
        Assert.False(store.IsMigrated());

        const string libraryJson = """
        {
          "MonitoredFolders": ["D:\\Music", "D:\\Music\\Lossless"],
          "Songs": [
            {
              "Id": "s1",
              "Title": "Midnight Echo",
              "Artist": "Void Synth",
              "Album": "Nocturne",
              "Duration": "00:03:45",
              "FilePath": "D:\\Music\\midnight.flac",
              "ArtCachePath": "C:\\cache\\art1.jpg",
              "Year": 2024,
              "TrackNumber": 2,
              "DateAdded": "2026-01-15T10:00:00Z",
              "LastWriteTimeUtcTicks": 123456,
              "FileSizeBytes": 40960000,
              "Genre": "Synthwave",
              "Bpm": 114,
              "InitialKey": "Am",
              "AcousticEnergy": 0.65,
              "DominantMood": "Late Night Drive",
              "ReplayGainTrackDb": -4.2,
              "ReplayGainAlbumDb": -5.1,
              "IsFavorite": true,
              "CodecInfo": { "FormatName": "FLAC" }
            }
          ]
        }
        """;

        const string settingsJson = """
        {
          "ListeningStats": {
            "s1": { "Plays": 12, "Completions": 9, "Skips": 1, "Repeats": 3, "LastPlayedEpochMillis": 1700000000000 },
            "ignored": "bad"
          }
        }
        """;

        Assert.True(store.MigrateFromLegacyJsonIfNeeded(libraryJson, settingsJson));
        Assert.True(store.IsMigrated());

        // Second migration attempt must be a safe no-op
        Assert.False(store.MigrateFromLegacyJsonIfNeeded(null, null));

        var snapshot = store.LoadLibrary();
        Assert.Equal(2, snapshot.MonitoredFolders.Count);
        var song = Assert.Single(snapshot.Songs);
        Assert.Equal("Midnight Echo", song.Title);
        Assert.Equal("Void Synth", song.Artist);
        Assert.Equal(-4.2, song.ReplayGainTrackDb!.Value, 2);
        Assert.True(song.IsFavorite);
        Assert.Contains("FLAC", song.CodecJson);

        var stats = store.LoadListeningStats();
        Assert.Equal(12, stats["s1"].Plays);
        Assert.Equal(9, stats["s1"].Completions);

        // FTS5 search + operator sanitization resilience
        Assert.Equal(["s1"], store.SearchSongIds("Midn Synth"));
        Assert.Empty(store.SearchSongIds("   "));
        Assert.Empty(store.SearchSongIds("*** ::: () ^"));
        Assert.Equal(["s1"], store.SearchSongIds("\"Midn\"*"));
        Assert.Empty(store.SearchSongIds("NoMatchXYZ"));
    }

    [Fact]
    public void SaveLibrarySnapshotAndStatsRoundTripThroughDiskFile()
    {
        string dbPath = Path.Combine(Path.GetTempPath(), $"voidplayer-test-{Guid.NewGuid():N}.db");
        try
        {
            using (var store = new SqliteLibraryStore(dbPath))
            {
                store.SaveLibrarySnapshot(
                    [@"C:\Audio", @"C:\Audio"],
                    [
                        new StoredSongRecord
                        {
                            Id = "track-9",
                            Title = "Acoustic Breeze",
                            Artist = "Folk Duo",
                            Album = "Woodland",
                            DurationTicks = TimeSpan.FromMinutes(4).Ticks,
                            FilePath = @"C:\Audio\breeze.mp3",
                            Genre = "Acoustic",
                            Bpm = 92,
                            InitialKey = "C",
                            AcousticEnergy = 0.35,
                            DominantMood = "Deep Focus",
                            IsFavorite = false,
                            CodecJson = "{}"
                        }
                    ]);
                store.SaveListeningStats(new Dictionary<string, SmlV2.ListeningStats>
                {
                    ["track-9"] = new SmlV2.ListeningStats(4, 4, 0, 1, 987654L)
                });
            }

            using (var reopened = new SqliteLibraryStore(dbPath))
            {
                var loaded = reopened.LoadLibrary();
                Assert.Single(loaded.MonitoredFolders);
                Assert.Equal("Acoustic Breeze", Assert.Single(loaded.Songs).Title);
                Assert.Equal(4, reopened.LoadListeningStats()["track-9"].Completions);
            }
        }
        finally
        {
            foreach (string ext in new[] { "", "-wal", "-shm" })
            {
                try { if (File.Exists(dbPath + ext)) File.Delete(dbPath + ext); } catch { }
            }
        }
    }
}
