using System;
using System.Globalization;
using System.Runtime.CompilerServices;
using System.Text;

namespace VoidPlayer.WinUI.Services;

/// <summary>
/// Accent- and case-insensitive library search. Folded keys are cached per item and rebuilt
/// only when the item's text changes, so a keystroke costs one fold (the query) instead of
/// three per song (P-10).
/// </summary>
public static class SearchText
{
    /// <summary>Lowercases and strips combining marks ("Énergie" → "energie").</summary>
    public static string Fold(string value)
    {
        if (string.IsNullOrEmpty(value)) return string.Empty;

        var lower = value.ToLowerInvariant();
        bool ascii = true;
        foreach (var c in lower)
        {
            if (c >= 0x80) { ascii = false; break; }
        }
        if (ascii) return lower;

        var decomposed = lower.Normalize(NormalizationForm.FormD);
        var builder = new StringBuilder(decomposed.Length);
        foreach (var c in decomposed)
        {
            if (CharUnicodeInfo.GetUnicodeCategory(c) != UnicodeCategory.NonSpacingMark) builder.Append(c);
        }
        return builder.ToString().Normalize(NormalizationForm.FormC);
    }

    private sealed class Entry
    {
        public required string Title;
        public required string Artist;
        public required string Album;
        public required string Key;
    }

    private static readonly ConditionalWeakTable<object, Entry> Cache = new();

    /// <summary>
    /// The folded search key for an item with the given text fields. Fields are joined with a
    /// separator that folded text never contains, so a query cannot match across two fields.
    /// </summary>
    public static string KeyFor(object item, string title, string artist, string album)
    {
        title ??= string.Empty;
        artist ??= string.Empty;
        album ??= string.Empty;
        if (Cache.TryGetValue(item, out var entry) &&
            string.Equals(entry.Title, title, StringComparison.Ordinal) &&
            string.Equals(entry.Artist, artist, StringComparison.Ordinal) &&
            string.Equals(entry.Album, album, StringComparison.Ordinal))
        {
            return entry.Key;
        }

        var fresh = new Entry
        {
            Title = title,
            Artist = artist,
            Album = album,
            Key = Fold(title) + '\u0000' + Fold(artist) + '\u0000' + Fold(album)
        };
        Cache.AddOrUpdate(item, fresh);
        return fresh.Key;
    }

    /// <summary>True when the item matches an already folded, trimmed, non-empty query.</summary>
    public static bool Matches(object item, string title, string artist, string album, string foldedQuery)
        => KeyFor(item, title, artist, album).Contains(foldedQuery, StringComparison.Ordinal);
}
