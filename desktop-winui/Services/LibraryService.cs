using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.IO;
using System.Linq;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using System.Threading.Tasks;
using CommunityToolkit.Mvvm.ComponentModel;
using VoidPlayer.WinUI.Models;

namespace VoidPlayer.WinUI.Services;

public partial class LibraryService : ObservableObject
{
    private static readonly HashSet<string> SupportedExtensions = new(StringComparer.OrdinalIgnoreCase)
    {
        ".mp3", ".flac", ".wav", ".m4a", ".aac", ".ogg", ".wma", ".opus", ".aiff"
    };

    private static readonly string ConfigDir = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "VoidPlayer");

    private static readonly string LibraryFilePath = Path.Combine(ConfigDir, "library.json");
    private static readonly string SettingsFilePath = Path.Combine(ConfigDir, "settings.json");
    private static readonly string SqliteDbPath = Path.Combine(ConfigDir, "voidplayer_v2.db");
    private readonly SemaphoreSlim _scanGate = new(1, 1);
    private CancellationTokenSource? _saveDebounce;
    private SqliteLibraryStore? _sqliteStore;
    private Task? _loadTask;
    // Until the saved library is in memory, saving would replace it with an empty one.
    private bool _loaded;

    internal SqliteLibraryStore EnsureSqliteStore()
    {
        if (_sqliteStore != null) return _sqliteStore;
        Directory.CreateDirectory(ConfigDir);
        _sqliteStore = new SqliteLibraryStore(SqliteDbPath);
        return _sqliteStore;
    }

    public BulkObservableCollection<SongItem> Songs { get; } = [];
    public BulkObservableCollection<AlbumItem> Albums { get; } = [];
    public BulkObservableCollection<ArtistItem> Artists { get; } = [];
    public ObservableCollection<string> MonitoredFolders { get; } = [];

    [ObservableProperty]
    public partial bool IsScanning { get; set; }

    [ObservableProperty]
    public partial string ScanStatus { get; set; } = string.Empty;

    public event EventHandler? ScanCompleted;

    public LibraryService()
    {
        // Library JSON load runs asynchronously in LoadSavedLibraryAsync() so the window paints first (P-13).
    }

    public async Task AddFolderAndScanAsync(string folderPath)
    {
        if (string.IsNullOrWhiteSpace(folderPath) || !Directory.Exists(folderPath)) return;
        await LoadSavedLibraryAsync();

        if (!MonitoredFolders.Contains(folderPath, StringComparer.OrdinalIgnoreCase))
        {
            MonitoredFolders.Add(folderPath);
        }

        await ScanAllFoldersAsync();
    }

    public async Task RemoveFolderAsync(string folderPath)
    {
        await LoadSavedLibraryAsync();
        MonitoredFolders.Remove(folderPath);
        await ScanAllFoldersAsync();
    }

    public async Task<bool> UpdateTagsAsync(string filePath, string title, string artist, string album,
        uint year, string genre, uint track, uint bpm, string initialKey, byte[]? coverArt = null)
    {
        if (string.IsNullOrWhiteSpace(filePath) || !File.Exists(filePath)) return false;
        try
        {
            await Task.Run(() =>
            {
                using var audioFile = TagLib.File.Create(filePath);
                audioFile.Tag.Title = title.Trim();
                audioFile.Tag.Performers = [artist.Trim()];
                audioFile.Tag.Album = album.Trim();
                audioFile.Tag.Year = year;
                audioFile.Tag.Genres = genre.Split([';', ','], StringSplitOptions.TrimEntries | StringSplitOptions.RemoveEmptyEntries);
                audioFile.Tag.Track = track;
                audioFile.Tag.BeatsPerMinute = bpm;
                audioFile.Tag.InitialKey = initialKey.Trim();
                if (coverArt is { Length: > 0 })
                    audioFile.Tag.Pictures = [new TagLib.Picture(new TagLib.ByteVector(coverArt))];
                audioFile.Save();
            });
            await ScanAllFoldersAsync();
            return true;
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Tag update failed: {ex.Message}");
            return false;
        }
    }

    public async Task<List<SongItem>> ImportAudioFilesAsync(IEnumerable<string> filePaths)
    {
        var paths = filePaths.Where(path => File.Exists(path) && SupportedExtensions.Contains(Path.GetExtension(path)))
            .Distinct(StringComparer.OrdinalIgnoreCase).ToArray();
        await LoadSavedLibraryAsync();
        var existingByPath = Songs.GroupBy(song => song.FilePath, StringComparer.OrdinalIgnoreCase)
            .ToDictionary(group => group.Key, group => group.First(), StringComparer.OrdinalIgnoreCase);
        var imported = await Task.Run(() => paths.Select(path =>
        {
            existingByPath.TryGetValue(path, out var previous);
            return ReadSongMetadata(path, previous);
        }).Where(song => song != null).Cast<SongItem>().ToList());
        foreach (var song in imported)
        {
            var existing = Songs.FirstOrDefault(item => string.Equals(item.FilePath, song.FilePath, StringComparison.OrdinalIgnoreCase));
            if (existing == null) Songs.Add(song);
            else
            {
                int index = Songs.IndexOf(existing);
                Songs[index] = song;
            }
        }
        if (imported.Count > 0)
        {
            RebuildAlbumsAndArtists();
            SaveLibrary();
        }
        return imported;
    }

    public async Task ScanAllFoldersAsync()
    {
        await LoadSavedLibraryAsync();
        await _scanGate.WaitAsync();
        IsScanning = true;
        ScanStatus = "Scanning music library...";
        try
        {
            var folders = MonitoredFolders.ToArray();
            var previousByPath = Songs
                .Where(s => !string.IsNullOrWhiteSpace(s.FilePath))
                .GroupBy(s => s.FilePath, StringComparer.OrdinalIgnoreCase)
                .ToDictionary(group => group.Key, group => group.First(), StringComparer.OrdinalIgnoreCase);
            var scannedSongs = new List<SongItem>();
            var unreadFolders = new List<string>();

            await Task.Run(() =>
            {
                foreach (var folder in folders)
                {
                    if (!Directory.Exists(folder))
                    {
                        unreadFolders.Add(folder);
                        continue;
                    }

                    try
                    {
                        var options = new EnumerationOptions
                        {
                            RecurseSubdirectories = true,
                            IgnoreInaccessible = true,
                            ReturnSpecialDirectories = false,
                            AttributesToSkip = FileAttributes.ReparsePoint
                        };
                        var files = Directory.EnumerateFiles(folder, "*.*", options)
                            .Where(f => SupportedExtensions.Contains(Path.GetExtension(f)));

                        foreach (var file in files)
                        {
                            previousByPath.TryGetValue(file, out var previous);
                            var song = ReadSongMetadata(file, previous);
                            if (song != null) scannedSongs.Add(song);
                        }
                    }
                    catch (Exception ex)
                    {
                        unreadFolders.Add(folder);
                        System.Diagnostics.Debug.WriteLine($"Error scanning folder {folder}: {ex.Message}");
                    }
                }
            });

            // An unplugged drive must not remove its songs, because favorites are stored with them.
            scannedSongs.AddRange(LibraryMerge.SongsOfUnreadFolders(Songs, scannedSongs, unreadFolders));

            // Keep favorites, ids and date added for files that were already in the library
            LibraryMerge.CarryOverUserState(Songs, scannedSongs);

            // Update collections on UI thread in a single batch notification (BUG-W3)
            Songs.ReplaceAll(scannedSongs.OrderBy(s => s.Title).ToList());

            RebuildAlbumsAndArtists();
            SaveLibrary();
            ScanStatus = $"Library updated: {Songs.Count} songs loaded.";
            ScanCompleted?.Invoke(this, EventArgs.Empty);
        }
        finally
        {
            IsScanning = false;
            _scanGate.Release();
        }
    }

    private static SongItem? ReadSongMetadata(string filePath, SongItem? previous = null)
    {
        try
        {
            var fileInfo = new FileInfo(filePath);
            if (previous != null && previous.FileSizeBytes == fileInfo.Length &&
                previous.LastWriteTimeUtcTicks == fileInfo.LastWriteTimeUtc.Ticks)
                return previous;

            using var tagFile = TagLib.File.Create(filePath);
            var tag = tagFile.Tag;
            var props = tagFile.Properties;

            string title = !string.IsNullOrWhiteSpace(tag.Title)
                ? tag.Title.Trim()
                : Path.GetFileNameWithoutExtension(filePath);

            string artist = !string.IsNullOrWhiteSpace(tag.FirstPerformer)
                ? tag.FirstPerformer.Trim()
                : (!string.IsNullOrWhiteSpace(tag.FirstAlbumArtist) ? tag.FirstAlbumArtist.Trim() : "Unknown Artist");

            string album = !string.IsNullOrWhiteSpace(tag.Album)
                ? tag.Album.Trim()
                : "Unknown Album";

            // Extract cover art
            string? artPath = null;
            if (tag.Pictures?.Length > 0)
            {
                var pic = tag.Pictures[0];
                string albumKey = $"{artist} - {album}";
                artPath = MemoryOptimizer.SaveArtToCache(pic.Data.Data, albumKey);
            }

            // Extract detailed codec stream information
            string ext = Path.GetExtension(filePath).TrimStart('.').ToUpperInvariant();
            var codecInfo = new AudioCodecInfo
            {
                FormatName = ext,
                CodecDescription = string.IsNullOrWhiteSpace(props.Description) ? $"{ext} stream" : props.Description.Trim(),
                BitrateKbps = props.AudioBitrate,
                SampleRateHz = props.AudioSampleRate,
                Channels = props.AudioChannels,
                BitsPerSample = props.BitsPerSample,
                FileSizeBytes = new FileInfo(filePath).Length,
                FilePath = filePath
            };

            string genre = !string.IsNullOrWhiteSpace(tag.FirstGenre)
                ? tag.FirstGenre.Trim()
                : (tag.Genres?.Length > 0 ? string.Join(", ", tag.Genres) : string.Empty);
            uint bpm = tag.BeatsPerMinute;
            double? rgTrack = !double.IsNaN(tag.ReplayGainTrackGain) && tag.ReplayGainTrackGain is >= -30.0 and <= 30.0
                ? tag.ReplayGainTrackGain
                : null;
            double? rgAlbum = !double.IsNaN(tag.ReplayGainAlbumGain) && tag.ReplayGainAlbumGain is >= -30.0 and <= 30.0
                ? tag.ReplayGainAlbumGain
                : null;

            return new SongItem
            {
                Title = title,
                Artist = artist,
                Album = album,
                Duration = props.Duration,
                FilePath = filePath,
                ArtCachePath = artPath,
                Year = tag.Year,
                TrackNumber = tag.Track,
                Genre = genre,
                Bpm = bpm,
                InitialKey = tag.InitialKey ?? string.Empty,
                ReplayGainTrackDb = rgTrack,
                ReplayGainAlbumDb = rgAlbum,
                CodecInfo = codecInfo,
                LastWriteTimeUtcTicks = fileInfo.LastWriteTimeUtc.Ticks,
                FileSizeBytes = fileInfo.Length
            };
        }
        catch
        {
            // Fallback for corrupted/tagless files
            try
            {
                var fi = new FileInfo(filePath);
                string ext = fi.Extension.TrimStart('.').ToUpperInvariant();
                return new SongItem
                {
                    Title = Path.GetFileNameWithoutExtension(filePath),
                    Artist = "Unknown Artist",
                    Album = "Unknown Album",
                    Duration = TimeSpan.Zero,
                    FilePath = filePath,
                    LastWriteTimeUtcTicks = fi.LastWriteTimeUtc.Ticks,
                    FileSizeBytes = fi.Length,
                    CodecInfo = new AudioCodecInfo
                    {
                        FormatName = ext,
                        FileSizeBytes = fi.Length,
                        FilePath = filePath
                    }
                };
            }
            catch
            {
                return null;
            }
        }
    }

    private void RebuildAlbumsAndArtists()
    {
        var albumGroups = Songs
            .GroupBy(s => $"{s.Album}|{s.Artist}")
            .Select(g => new AlbumItem
            {
                Name = g.First().Album,
                Artist = g.First().Artist,
                ArtCachePath = g.FirstOrDefault(s => !string.IsNullOrEmpty(s.ArtCachePath))?.ArtCachePath,
                Year = g.First().Year,
                Songs = [.. g.OrderBy(s => s.TrackNumber)]
            })
            .OrderBy(a => a.Name)
            .ToList();

        Albums.ReplaceAll(albumGroups);

        var artistGroups = Songs
            .GroupBy(s => s.Artist)
            .Select(g => new ArtistItem
            {
                Name = g.Key,
                Songs = [.. g],
                Albums = [.. g.Select(s => s.Album).Distinct()]
            })
            .OrderBy(a => a.Name)
            .ToList();

        Artists.ReplaceAll(artistGroups);
    }

    public void SaveLibrary()
    {
        if (!_loaded)
        {
            SaveError?.Invoke("The saved library could not be loaded, so changes are not saved");
            return;
        }
        try
        {
            if (!Directory.Exists(ConfigDir)) Directory.CreateDirectory(ConfigDir);

            var data = new LibrarySaveData
            {
                MonitoredFolders = [.. MonitoredFolders],
                Songs = [.. Songs]
            };

            _saveDebounce?.Cancel();
            _saveDebounce?.Dispose();
            _saveDebounce = new CancellationTokenSource();
            _ = SaveLibraryDebouncedAsync(data, _saveDebounce.Token);
        }
        catch (Exception ex)
        {
            App.WriteCrashLog($"LibraryService.SaveLibrary failed: {ex.Message}");
            SaveError?.Invoke("Couldn't save library");
        }
    }

    public event Action<string>? SaveError;

    /// <summary>Cancels any pending debounced save and writes the latest library snapshot synchronously.</summary>
    public void Flush()
    {
        if (!_loaded) return;
        try
        {
            _saveDebounce?.Cancel();
            _saveDebounce?.Dispose();
            _saveDebounce = null;
            if (!Directory.Exists(ConfigDir)) Directory.CreateDirectory(ConfigDir);
            var store = EnsureSqliteStore();
            var records = Songs.Select(ToStoredRecord).ToList();
            store.SaveLibrarySnapshot([.. MonitoredFolders], records);
        }
        catch (Exception ex)
        {
            App.WriteCrashLog($"LibraryService.Flush failed: {ex.Message}");
        }
    }

    private async Task SaveLibraryDebouncedAsync(LibrarySaveData snapshot, CancellationToken cancellationToken)
    {
        try
        {
            await Task.Delay(250, cancellationToken);
            var store = EnsureSqliteStore();
            var records = snapshot.Songs.Select(ToStoredRecord).ToList();
            await Task.Run(() => store.SaveLibrarySnapshot(snapshot.MonitoredFolders, records), cancellationToken);
        }
        catch (OperationCanceledException) { }
        catch (Exception ex)
        {
            App.WriteCrashLog($"LibraryService.SaveLibraryDebouncedAsync failed: {ex.Message}");
            SaveError?.Invoke("Couldn't save library");
        }
    }

    /// <summary>Loads the saved library once. Later calls wait for that same load.</summary>
    public Task LoadSavedLibraryAsync() => _loadTask ??= LoadSavedLibraryCoreAsync();

    private async Task LoadSavedLibraryCoreAsync()
    {
        try
        {
            var store = EnsureSqliteStore();
            if (!store.IsMigrated())
            {
                string? libJson = File.Exists(LibraryFilePath) ? await File.ReadAllTextAsync(LibraryFilePath) : null;
                string? settingsJson = File.Exists(SettingsFilePath) ? await File.ReadAllTextAsync(SettingsFilePath) : null;
                await Task.Run(() => store.MigrateFromLegacyJsonIfNeeded(libJson, settingsJson));
            }

            var snapshot = await Task.Run(store.LoadLibrary);
            if (snapshot.Songs.Count > 0 || snapshot.MonitoredFolders.Count > 0)
            {
                MonitoredFolders.Clear();
                foreach (var f in snapshot.MonitoredFolders) MonitoredFolders.Add(f);

                Songs.ReplaceAll(snapshot.Songs.Select(FromStoredRecord).ToList());
                RebuildAlbumsAndArtists();
            }
            else
            {
                // Default to Windows Music folder
                string musicPath = Environment.GetFolderPath(Environment.SpecialFolder.MyMusic);
                if (Directory.Exists(musicPath))
                {
                    MonitoredFolders.Add(musicPath);
                }
            }
            _loaded = true;
        }
        catch (Exception ex)
        {
            App.WriteCrashLog($"LibraryService.LoadSavedLibraryAsync failed: {ex.Message}");
        }
    }

    private static StoredSongRecord ToStoredRecord(SongItem song) => new()
    {
        Id = song.Id,
        Title = song.Title,
        Artist = song.Artist,
        Album = song.Album,
        DurationTicks = song.Duration.Ticks,
        FilePath = song.FilePath,
        ArtCachePath = song.ArtCachePath,
        Year = song.Year,
        TrackNumber = song.TrackNumber,
        DateAddedTicks = song.DateAdded.Ticks,
        LastWriteTimeUtcTicks = song.LastWriteTimeUtcTicks,
        FileSizeBytes = song.FileSizeBytes,
        Genre = song.Genre,
        Bpm = song.Bpm,
        InitialKey = song.InitialKey,
        AcousticEnergy = song.AcousticEnergy,
        DominantMood = song.DominantMood,
        ReplayGainTrackDb = song.ReplayGainTrackDb,
        ReplayGainAlbumDb = song.ReplayGainAlbumDb,
        IsFavorite = song.IsFavorite,
        CodecJson = JsonSerializer.Serialize(song.CodecInfo, VoidJsonContext.Default.AudioCodecInfo)
    };

    private static SongItem FromStoredRecord(StoredSongRecord record)
    {
        AudioCodecInfo? codec = null;
        if (!string.IsNullOrWhiteSpace(record.CodecJson))
        {
            try
            {
                codec = JsonSerializer.Deserialize(record.CodecJson, VoidJsonContext.Default.AudioCodecInfo);
            }
            catch (Exception ex)
            {
                App.WriteCrashLog($"LibraryService.FromStoredRecord CodecJson parse failed: {ex.Message}");
            }
        }
        return new SongItem
        {
            Id = record.Id,
            Title = record.Title,
            Artist = record.Artist,
            Album = record.Album,
            Duration = TimeSpan.FromTicks(record.DurationTicks),
            FilePath = record.FilePath,
            ArtCachePath = record.ArtCachePath,
            Year = record.Year,
            TrackNumber = record.TrackNumber,
            DateAdded = new DateTime(record.DateAddedTicks, DateTimeKind.Utc),
            LastWriteTimeUtcTicks = record.LastWriteTimeUtcTicks,
            FileSizeBytes = record.FileSizeBytes,
            Genre = record.Genre,
            Bpm = record.Bpm,
            InitialKey = record.InitialKey,
            AcousticEnergy = record.AcousticEnergy,
            DominantMood = record.DominantMood,
            ReplayGainTrackDb = record.ReplayGainTrackDb,
            ReplayGainAlbumDb = record.ReplayGainAlbumDb,
            IsFavorite = record.IsFavorite,
            CodecInfo = codec ?? new AudioCodecInfo { FilePath = record.FilePath }
        };
    }

    public class LibrarySaveData
    {
        public List<string> MonitoredFolders { get; set; } = [];
        public List<SongItem> Songs { get; set; } = [];
    }
}
