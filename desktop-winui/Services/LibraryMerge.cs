using System;
using System.Collections.Generic;
using System.Linq;

namespace VoidPlayer.WinUI.Services;

/// <summary>
/// The parts of a track that belong to the user rather than to the file's tags,
/// and therefore must survive a library rescan.
/// </summary>
public interface ITrackUserState
{
    string FilePath { get; }
    string Id { get; set; }
    bool IsFavorite { get; set; }
    DateTime DateAdded { get; set; }
}

public static class LibraryMerge
{
    /// <summary>
    /// Copies user-owned state (stable id, favorite flag, date added) from the previous
    /// library onto freshly scanned tracks, matched by file path. A rescan rebuilds every
    /// track from its tags, so without this favorites are lost and "Date Added" resets.
    /// Tracks that are new on disk keep the values they were scanned with.
    /// </summary>
    public static void CarryOverUserState<T>(IEnumerable<T> previous, IEnumerable<T> scanned)
        where T : ITrackUserState
    {
        var previousByPath = new Dictionary<string, T>(StringComparer.OrdinalIgnoreCase);
        foreach (var track in previous)
        {
            previousByPath.TryAdd(NormalizePath(track.FilePath), track);
        }

        foreach (var track in scanned)
        {
            if (previousByPath.TryGetValue(NormalizePath(track.FilePath), out var old))
            {
                track.Id = old.Id;
                track.IsFavorite = old.IsFavorite;
                track.DateAdded = old.DateAdded;
            }
        }
    }

    /// <summary>
    /// The previous tracks inside folders that a scan could not read, such as an unplugged
    /// drive, without the ones the scan did find.
    /// </summary>
    public static List<T> SongsOfUnreadFolders<T>(
        IEnumerable<T> previous, IEnumerable<T> scanned, IReadOnlyCollection<string> unreadFolders)
        where T : ITrackUserState
    {
        if (unreadFolders.Count == 0) return [];
        // The closing separator keeps D:\Music from also matching D:\Music2.
        var prefixes = unreadFolders.Select(folder => NormalizePath(folder).TrimEnd('\\') + '\\').ToArray();
        var found = scanned.Select(track => NormalizePath(track.FilePath)).ToHashSet(StringComparer.OrdinalIgnoreCase);
        return previous.Where(track =>
        {
            string path = NormalizePath(track.FilePath);
            return prefixes.Any(prefix => path.StartsWith(prefix, StringComparison.OrdinalIgnoreCase)) && found.Add(path);
        }).ToList();
    }

    private static string NormalizePath(string path) => path.Trim().Replace('/', '\\');
}
