using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.Json;
using Microsoft.Data.Sqlite;

namespace VoidPlayer.WinUI.Services;

public sealed class StoredSongRecord
{
    public string Id { get; set; } = string.Empty;
    public string Title { get; set; } = "Unknown Title";
    public string Artist { get; set; } = "Unknown Artist";
    public string Album { get; set; } = "Unknown Album";
    public long DurationTicks { get; set; }
    public string FilePath { get; set; } = string.Empty;
    public string? ArtCachePath { get; set; }
    public uint Year { get; set; }
    public uint TrackNumber { get; set; }
    public long DateAddedTicks { get; set; }
    public long LastWriteTimeUtcTicks { get; set; }
    public long FileSizeBytes { get; set; }
    public string Genre { get; set; } = string.Empty;
    public uint Bpm { get; set; }
    public string InitialKey { get; set; } = string.Empty;
    public double AcousticEnergy { get; set; } = 0.5;
    public string DominantMood { get; set; } = "Eclectic";
    public double? ReplayGainTrackDb { get; set; }
    public double? ReplayGainAlbumDb { get; set; }
    public bool IsFavorite { get; set; }
    public string CodecJson { get; set; } = "{}";
}

public sealed record StoredLibrarySnapshot(
    List<string> MonitoredFolders,
    List<StoredSongRecord> Songs
);

/// <summary>
/// Storage v2 SQLite backend for Void Player Windows using <see cref="Microsoft.Data.Sqlite"/>.
/// Keeps zero WinUI UI dependencies so full CRUD, FTS5 search, and v2.4 JSON migration run under xUnit.
/// </summary>
public sealed class SqliteLibraryStore : IDisposable
{
    private const string MetaMigratedKey = "v2_migrated";
    private readonly SqliteConnection _persistentConnection;
    private readonly object _gate = new();

    public SqliteLibraryStore(string databasePathOrConnectionString)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(databasePathOrConnectionString);
        string connString = databasePathOrConnectionString.Contains('=', StringComparison.Ordinal)
            ? databasePathOrConnectionString
            : new SqliteConnectionStringBuilder { DataSource = databasePathOrConnectionString }.ToString();

        _persistentConnection = new SqliteConnection(connString);
        _persistentConnection.Open();
        EnsureSchema();
    }

    private void EnsureSchema()
    {
        lock (_gate)
        {
            using var cmd = _persistentConnection.CreateCommand();
            cmd.CommandText = """
                PRAGMA journal_mode = WAL;
                CREATE TABLE IF NOT EXISTS monitored_folders (
                    path TEXT PRIMARY KEY COLLATE NOCASE
                );
                CREATE TABLE IF NOT EXISTS songs (
                    id TEXT PRIMARY KEY,
                    title TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    album TEXT NOT NULL,
                    duration_ticks INTEGER NOT NULL,
                    file_path TEXT NOT NULL,
                    art_cache_path TEXT,
                    year INTEGER NOT NULL,
                    track_number INTEGER NOT NULL,
                    date_added_ticks INTEGER NOT NULL,
                    last_write_ticks INTEGER NOT NULL,
                    file_size INTEGER NOT NULL,
                    genre TEXT NOT NULL,
                    bpm INTEGER NOT NULL,
                    initial_key TEXT NOT NULL,
                    acoustic_energy REAL NOT NULL,
                    dominant_mood TEXT NOT NULL,
                    rg_track REAL,
                    rg_album REAL,
                    is_favorite INTEGER NOT NULL,
                    codec_json TEXT NOT NULL
                );
                CREATE VIRTUAL TABLE IF NOT EXISTS songs_fts USING fts5(
                    id UNINDEXED,
                    title,
                    artist,
                    album,
                    genre
                );
                CREATE TABLE IF NOT EXISTS listening_stats (
                    song_id TEXT PRIMARY KEY,
                    plays INTEGER NOT NULL,
                    completions INTEGER NOT NULL,
                    skips INTEGER NOT NULL,
                    repeats INTEGER NOT NULL,
                    last_played_ms INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS meta (
                    key TEXT PRIMARY KEY,
                    value TEXT NOT NULL
                );
                """;
            cmd.ExecuteNonQuery();
        }
    }

    public bool IsMigrated()
    {
        lock (_gate)
        {
            using var cmd = _persistentConnection.CreateCommand();
            cmd.CommandText = "SELECT value FROM meta WHERE key = $key;";
            cmd.Parameters.AddWithValue("$key", MetaMigratedKey);
            return string.Equals(cmd.ExecuteScalar()?.ToString(), "1", StringComparison.Ordinal);
        }
    }

    /// <summary>
    /// Atomically imports v2.4 <c>library.json</c> and <c>settings.json</c> listening stats into SQLite once.
    /// Idempotent when already migrated.
    /// </summary>
    public bool MigrateFromLegacyJsonIfNeeded(string? libraryJson, string? settingsJson)
    {
        lock (_gate)
        {
            if (IsMigrated()) return false;

            var folders = new List<string>();
            var songs = new List<StoredSongRecord>();
            var stats = new Dictionary<string, SmlV2.ListeningStats>(StringComparer.Ordinal);

            if (!string.IsNullOrWhiteSpace(libraryJson))
            {
                using var doc = JsonDocument.Parse(libraryJson);
                if (doc.RootElement.TryGetProperty("MonitoredFolders", out var mfEl) && mfEl.ValueKind == JsonValueKind.Array)
                {
                    foreach (var item in mfEl.EnumerateArray())
                    {
                        string? folder = item.GetString();
                        if (!string.IsNullOrWhiteSpace(folder)) folders.Add(folder);
                    }
                }
                if (doc.RootElement.TryGetProperty("Songs", out var songsEl) && songsEl.ValueKind == JsonValueKind.Array)
                {
                    foreach (var el in songsEl.EnumerateArray())
                    {
                        songs.Add(ParseSongElement(el));
                    }
                }
            }

            if (!string.IsNullOrWhiteSpace(settingsJson))
            {
                using var doc = JsonDocument.Parse(settingsJson);
                if (doc.RootElement.TryGetProperty("ListeningStats", out var stEl) && stEl.ValueKind == JsonValueKind.Object)
                {
                    foreach (var prop in stEl.EnumerateObject())
                    {
                        if (prop.Value.ValueKind != JsonValueKind.Object) continue;
                        stats[prop.Name] = new SmlV2.ListeningStats(
                            Plays: prop.Value.TryGetProperty("Plays", out var p) ? p.GetInt32() : 0,
                            Completions: prop.Value.TryGetProperty("Completions", out var c) ? c.GetInt32() : 0,
                            Skips: prop.Value.TryGetProperty("Skips", out var s) ? s.GetInt32() : 0,
                            Repeats: prop.Value.TryGetProperty("Repeats", out var r) ? r.GetInt32() : 0,
                            LastPlayedEpochMillis: prop.Value.TryGetProperty("LastPlayedEpochMillis", out var l) ? l.GetInt64() : 0L
                        );
                    }
                }
            }

            using var tx = _persistentConnection.BeginTransaction();
            WriteLibraryInTransaction(tx, folders, songs);
            WriteListeningStatsInTransaction(tx, stats);

            using var metaCmd = _persistentConnection.CreateCommand();
            metaCmd.Transaction = tx;
            metaCmd.CommandText = "INSERT OR REPLACE INTO meta (key, value) VALUES ($key, '1');";
            metaCmd.Parameters.AddWithValue("$key", MetaMigratedKey);
            metaCmd.ExecuteNonQuery();

            tx.Commit();
            return true;
        }
    }

    public void SaveLibrarySnapshot(IReadOnlyList<string> monitoredFolders, IReadOnlyList<StoredSongRecord> songs)
    {
        lock (_gate)
        {
            using var tx = _persistentConnection.BeginTransaction();
            WriteLibraryInTransaction(tx, monitoredFolders, songs);
            tx.Commit();
        }
    }

    public StoredLibrarySnapshot LoadLibrary()
    {
        lock (_gate)
        {
            var folders = new List<string>();
            using (var cmd = _persistentConnection.CreateCommand())
            {
                cmd.CommandText = "SELECT path FROM monitored_folders ORDER BY path;";
                using var reader = cmd.ExecuteReader();
                while (reader.Read()) folders.Add(reader.GetString(0));
            }

            var songs = new List<StoredSongRecord>();
            using (var cmd = _persistentConnection.CreateCommand())
            {
                cmd.CommandText = """
                    SELECT id, title, artist, album, duration_ticks, file_path, art_cache_path, year,
                           track_number, date_added_ticks, last_write_ticks, file_size, genre, bpm,
                           initial_key, acoustic_energy, dominant_mood, rg_track, rg_album,
                           is_favorite, codec_json
                    FROM songs
                    ORDER BY LOWER(title);
                    """;
                using var reader = cmd.ExecuteReader();
                while (reader.Read())
                {
                    songs.Add(new StoredSongRecord
                    {
                        Id = reader.GetString(0),
                        Title = reader.GetString(1),
                        Artist = reader.GetString(2),
                        Album = reader.GetString(3),
                        DurationTicks = reader.GetInt64(4),
                        FilePath = reader.GetString(5),
                        ArtCachePath = reader.IsDBNull(6) ? null : reader.GetString(6),
                        Year = (uint)reader.GetInt64(7),
                        TrackNumber = (uint)reader.GetInt64(8),
                        DateAddedTicks = reader.GetInt64(9),
                        LastWriteTimeUtcTicks = reader.GetInt64(10),
                        FileSizeBytes = reader.GetInt64(11),
                        Genre = reader.GetString(12),
                        Bpm = (uint)reader.GetInt64(13),
                        InitialKey = reader.GetString(14),
                        AcousticEnergy = reader.GetDouble(15),
                        DominantMood = reader.GetString(16),
                        ReplayGainTrackDb = reader.IsDBNull(17) ? null : reader.GetDouble(17),
                        ReplayGainAlbumDb = reader.IsDBNull(18) ? null : reader.GetDouble(18),
                        IsFavorite = reader.GetInt32(19) != 0,
                        CodecJson = reader.GetString(20)
                    });
                }
            }

            return new StoredLibrarySnapshot(folders, songs);
        }
    }

    public List<string> SearchSongIds(string query)
    {
        if (string.IsNullOrWhiteSpace(query)) return [];
        var tokens = query.Trim()
            .Split(' ', StringSplitOptions.RemoveEmptyEntries)
            .Select(SanitizeFtsToken)
            .Where(t => t.Length > 0)
            .Select(t => $"\"{t}\"*")
            .ToArray();
        if (tokens.Length == 0) return [];
        string ftsQuery = string.Join(" ", tokens);

        lock (_gate)
        {
            var ids = new List<string>();
            try
            {
                using var cmd = _persistentConnection.CreateCommand();
                cmd.CommandText = "SELECT id FROM songs_fts WHERE songs_fts MATCH $q LIMIT 250;";
                cmd.Parameters.AddWithValue("$q", ftsQuery);
                using var reader = cmd.ExecuteReader();
                while (reader.Read()) ids.Add(reader.GetString(0));
            }
            catch (SqliteException)
            {
                return [];
            }
            return ids;
        }
    }

    private static string SanitizeFtsToken(string token)
    {
        Span<char> buffer = stackalloc char[Math.Min(token.Length, 128)];
        int len = 0;
        foreach (char c in token)
        {
            if (len >= buffer.Length) break;
            if (char.IsLetterOrDigit(c) || c == '_' || c == '-')
            {
                buffer[len++] = c;
            }
        }
        return new string(buffer[..len]);
    }

    public void SaveListeningStats(IReadOnlyDictionary<string, SmlV2.ListeningStats> stats)
    {
        lock (_gate)
        {
            using var tx = _persistentConnection.BeginTransaction();
            WriteListeningStatsInTransaction(tx, stats);
            tx.Commit();
        }
    }

    public Dictionary<string, SmlV2.ListeningStats> LoadListeningStats()
    {
        lock (_gate)
        {
            var result = new Dictionary<string, SmlV2.ListeningStats>(StringComparer.Ordinal);
            using var cmd = _persistentConnection.CreateCommand();
            cmd.CommandText = "SELECT song_id, plays, completions, skips, repeats, last_played_ms FROM listening_stats;";
            using var reader = cmd.ExecuteReader();
            while (reader.Read())
            {
                result[reader.GetString(0)] = new SmlV2.ListeningStats(
                    reader.GetInt32(1),
                    reader.GetInt32(2),
                    reader.GetInt32(3),
                    reader.GetInt32(4),
                    reader.GetInt64(5));
            }
            return result;
        }
    }

    private void WriteLibraryInTransaction(
        SqliteTransaction tx,
        IReadOnlyList<string> monitoredFolders,
        IReadOnlyList<StoredSongRecord> songs)
    {
        using (var del = _persistentConnection.CreateCommand())
        {
            del.Transaction = tx;
            del.CommandText = "DELETE FROM monitored_folders; DELETE FROM songs; DELETE FROM songs_fts;";
            del.ExecuteNonQuery();
        }

        using (var fCmd = _persistentConnection.CreateCommand())
        {
            fCmd.Transaction = tx;
            fCmd.CommandText = "INSERT OR IGNORE INTO monitored_folders (path) VALUES ($p);";
            var pParam = fCmd.Parameters.Add("$p", SqliteType.Text);
            foreach (string folder in monitoredFolders.Distinct(StringComparer.OrdinalIgnoreCase))
            {
                pParam.Value = folder;
                fCmd.ExecuteNonQuery();
            }
        }

        using (var sCmd = _persistentConnection.CreateCommand())
        using (var ftsCmd = _persistentConnection.CreateCommand())
        {
            sCmd.Transaction = tx;
            sCmd.CommandText = """
                INSERT OR REPLACE INTO songs (
                    id, title, artist, album, duration_ticks, file_path, art_cache_path, year,
                    track_number, date_added_ticks, last_write_ticks, file_size, genre, bpm,
                    initial_key, acoustic_energy, dominant_mood, rg_track, rg_album,
                    is_favorite, codec_json
                ) VALUES (
                    $id, $title, $artist, $album, $dur, $path, $art, $year,
                    $track, $added, $write, $size, $genre, $bpm,
                    $key, $energy, $mood, $rgt, $rga, $fav, $codec
                );
                """;
            var pId = sCmd.Parameters.Add("$id", SqliteType.Text);
            var pTitle = sCmd.Parameters.Add("$title", SqliteType.Text);
            var pArtist = sCmd.Parameters.Add("$artist", SqliteType.Text);
            var pAlbum = sCmd.Parameters.Add("$album", SqliteType.Text);
            var pDur = sCmd.Parameters.Add("$dur", SqliteType.Integer);
            var pPath = sCmd.Parameters.Add("$path", SqliteType.Text);
            var pArt = sCmd.Parameters.Add("$art", SqliteType.Text);
            var pYear = sCmd.Parameters.Add("$year", SqliteType.Integer);
            var pTrack = sCmd.Parameters.Add("$track", SqliteType.Integer);
            var pAdded = sCmd.Parameters.Add("$added", SqliteType.Integer);
            var pWrite = sCmd.Parameters.Add("$write", SqliteType.Integer);
            var pSize = sCmd.Parameters.Add("$size", SqliteType.Integer);
            var pGenre = sCmd.Parameters.Add("$genre", SqliteType.Text);
            var pBpm = sCmd.Parameters.Add("$bpm", SqliteType.Integer);
            var pKey = sCmd.Parameters.Add("$key", SqliteType.Text);
            var pEnergy = sCmd.Parameters.Add("$energy", SqliteType.Real);
            var pMood = sCmd.Parameters.Add("$mood", SqliteType.Text);
            var pRgt = sCmd.Parameters.Add("$rgt", SqliteType.Real);
            var pRga = sCmd.Parameters.Add("$rga", SqliteType.Real);
            var pFav = sCmd.Parameters.Add("$fav", SqliteType.Integer);
            var pCodec = sCmd.Parameters.Add("$codec", SqliteType.Text);

            ftsCmd.Transaction = tx;
            ftsCmd.CommandText = "INSERT INTO songs_fts (id, title, artist, album, genre) VALUES ($id, $title, $artist, $album, $genre);";
            var fId = ftsCmd.Parameters.Add("$id", SqliteType.Text);
            var fTitle = ftsCmd.Parameters.Add("$title", SqliteType.Text);
            var fArtist = ftsCmd.Parameters.Add("$artist", SqliteType.Text);
            var fAlbum = ftsCmd.Parameters.Add("$album", SqliteType.Text);
            var fGenre = ftsCmd.Parameters.Add("$genre", SqliteType.Text);

            foreach (var s in songs)
            {
                pId.Value = s.Id;
                pTitle.Value = s.Title;
                pArtist.Value = s.Artist;
                pAlbum.Value = s.Album;
                pDur.Value = s.DurationTicks;
                pPath.Value = s.FilePath;
                pArt.Value = (object?)s.ArtCachePath ?? DBNull.Value;
                pYear.Value = (long)s.Year;
                pTrack.Value = (long)s.TrackNumber;
                pAdded.Value = s.DateAddedTicks;
                pWrite.Value = s.LastWriteTimeUtcTicks;
                pSize.Value = s.FileSizeBytes;
                pGenre.Value = s.Genre;
                pBpm.Value = (long)s.Bpm;
                pKey.Value = s.InitialKey;
                pEnergy.Value = s.AcousticEnergy;
                pMood.Value = s.DominantMood;
                pRgt.Value = s.ReplayGainTrackDb.HasValue ? s.ReplayGainTrackDb.Value : DBNull.Value;
                pRga.Value = s.ReplayGainAlbumDb.HasValue ? s.ReplayGainAlbumDb.Value : DBNull.Value;
                pFav.Value = s.IsFavorite ? 1 : 0;
                pCodec.Value = s.CodecJson;
                sCmd.ExecuteNonQuery();

                fId.Value = s.Id;
                fTitle.Value = s.Title;
                fArtist.Value = s.Artist;
                fAlbum.Value = s.Album;
                fGenre.Value = s.Genre;
                ftsCmd.ExecuteNonQuery();
            }
        }
    }

    private void WriteListeningStatsInTransaction(
        SqliteTransaction tx,
        IReadOnlyDictionary<string, SmlV2.ListeningStats> stats)
    {
        using var cmd = _persistentConnection.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT OR REPLACE INTO listening_stats (song_id, plays, completions, skips, repeats, last_played_ms)
            VALUES ($id, $plays, $comp, $skips, $reps, $last);
            """;
        var pId = cmd.Parameters.Add("$id", SqliteType.Text);
        var pPlays = cmd.Parameters.Add("$plays", SqliteType.Integer);
        var pComp = cmd.Parameters.Add("$comp", SqliteType.Integer);
        var pSkips = cmd.Parameters.Add("$skips", SqliteType.Integer);
        var pReps = cmd.Parameters.Add("$reps", SqliteType.Integer);
        var pLast = cmd.Parameters.Add("$last", SqliteType.Integer);

        foreach (var (songId, st) in stats)
        {
            pId.Value = songId;
            pPlays.Value = st.Plays;
            pComp.Value = st.Completions;
            pSkips.Value = st.Skips;
            pReps.Value = st.Repeats;
            pLast.Value = st.LastPlayedEpochMillis;
            cmd.ExecuteNonQuery();
        }
    }

    private static StoredSongRecord ParseSongElement(JsonElement el)
    {
        TimeSpan duration = TimeSpan.Zero;
        if (el.TryGetProperty("Duration", out var durEl) && durEl.ValueKind == JsonValueKind.String)
            TimeSpan.TryParse(durEl.GetString(), out duration);
        DateTime dateAdded = DateTime.UtcNow;
        if (el.TryGetProperty("DateAdded", out var dtEl) && dtEl.ValueKind == JsonValueKind.String)
            DateTime.TryParse(dtEl.GetString(), out dateAdded);

        return new StoredSongRecord
        {
            Id = el.TryGetProperty("Id", out var idEl) ? idEl.GetString() ?? Guid.NewGuid().ToString("N") : Guid.NewGuid().ToString("N"),
            Title = el.TryGetProperty("Title", out var tEl) ? tEl.GetString() ?? "Unknown Title" : "Unknown Title",
            Artist = el.TryGetProperty("Artist", out var aEl) ? aEl.GetString() ?? "Unknown Artist" : "Unknown Artist",
            Album = el.TryGetProperty("Album", out var alEl) ? alEl.GetString() ?? "Unknown Album" : "Unknown Album",
            DurationTicks = duration.Ticks,
            FilePath = el.TryGetProperty("FilePath", out var fpEl) ? fpEl.GetString() ?? string.Empty : string.Empty,
            ArtCachePath = el.TryGetProperty("ArtCachePath", out var acEl) && acEl.ValueKind == JsonValueKind.String ? acEl.GetString() : null,
            Year = el.TryGetProperty("Year", out var yEl) ? yEl.GetUInt32() : 0u,
            TrackNumber = el.TryGetProperty("TrackNumber", out var trEl) ? trEl.GetUInt32() : 0u,
            DateAddedTicks = dateAdded.Ticks,
            LastWriteTimeUtcTicks = el.TryGetProperty("LastWriteTimeUtcTicks", out var lwEl) ? lwEl.GetInt64() : 0L,
            FileSizeBytes = el.TryGetProperty("FileSizeBytes", out var fsEl) ? fsEl.GetInt64() : 0L,
            Genre = el.TryGetProperty("Genre", out var gEl) ? gEl.GetString() ?? string.Empty : string.Empty,
            Bpm = el.TryGetProperty("Bpm", out var bEl) ? bEl.GetUInt32() : 0u,
            InitialKey = el.TryGetProperty("InitialKey", out var kEl) ? kEl.GetString() ?? string.Empty : string.Empty,
            AcousticEnergy = el.TryGetProperty("AcousticEnergy", out var eEl) ? eEl.GetDouble() : 0.5,
            DominantMood = el.TryGetProperty("DominantMood", out var mEl) ? mEl.GetString() ?? "Eclectic" : "Eclectic",
            ReplayGainTrackDb = el.TryGetProperty("ReplayGainTrackDb", out var rgtEl) && rgtEl.ValueKind == JsonValueKind.Number ? rgtEl.GetDouble() : null,
            ReplayGainAlbumDb = el.TryGetProperty("ReplayGainAlbumDb", out var rgaEl) && rgaEl.ValueKind == JsonValueKind.Number ? rgaEl.GetDouble() : null,
            IsFavorite = el.TryGetProperty("IsFavorite", out var fEl) && fEl.ValueKind == JsonValueKind.True,
            CodecJson = el.TryGetProperty("CodecInfo", out var ciEl) ? ciEl.GetRawText() : "{}"
        };
    }

    public void Dispose()
    {
        _persistentConnection.Dispose();
    }
}
