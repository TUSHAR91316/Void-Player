using System.Globalization;
using System.Text;

namespace VoidPlayer.WinUI.Services;

public sealed record M3uEntry(string Location, string Title = "", long? DurationSeconds = null);

public static class M3uPlaylistCodec
{
    public static List<M3uEntry> Parse(string text)
    {
        var entries = new List<M3uEntry>();
        string title = "";
        long? duration = null;
        foreach (string raw in (text ?? "").TrimStart('\uFEFF').Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries))
        {
            string line = raw.Trim();
            if (line.Length == 0) continue;
            if (line.StartsWith("#EXTINF:", StringComparison.OrdinalIgnoreCase))
            {
                string payload = line[(line.IndexOf(':') + 1)..];
                int comma = payload.IndexOf(',');
                if (comma >= 0)
                {
                    if (double.TryParse(payload[..comma], NumberStyles.Float, CultureInfo.InvariantCulture, out double seconds) && seconds >= 0)
                        duration = (long)seconds;
                    else duration = null;
                    title = payload[(comma + 1)..].Trim();
                }
                continue;
            }
            if (line.StartsWith('#')) continue;
            entries.Add(new M3uEntry(line, title, duration));
            title = "";
            duration = null;
        }
        return entries;
    }

    public static string Encode(IEnumerable<M3uEntry> entries)
    {
        var output = new StringBuilder("#EXTM3U\n");
        foreach (var entry in entries)
        {
            long seconds = entry.DurationSeconds is >= 0 ? entry.DurationSeconds.Value : -1;
            string safeTitle = (entry.Title ?? "").Replace('\r', ' ').Replace('\n', ' ').Trim();
            output.Append("#EXTINF:").Append(seconds.ToString(CultureInfo.InvariantCulture)).Append(',').AppendLine(safeTitle);
            output.AppendLine((entry.Location ?? "").Trim());
        }
        return output.ToString();
    }

    /// <summary>
    /// Resolves an M3U location against candidate library paths.
    /// Prefers exact full-path match, then case-sensitive filename, then case-insensitive filename;
    /// disambiguates duplicate filenames using up to 2 trailing parent folders.
    /// </summary>
    public static T? ResolveLocation<T>(
        string entryLocation,
        IReadOnlyList<T> items,
        Func<T, string> getPath) where T : class
    {
        if (string.IsNullOrWhiteSpace(entryLocation) || items.Count == 0) return null;

        foreach (var item in items)
        {
            if (string.Equals(getPath(item), entryLocation, StringComparison.Ordinal)) return item;
        }
        foreach (var item in items)
        {
            if (string.Equals(getPath(item), entryLocation, StringComparison.OrdinalIgnoreCase)) return item;
        }

        string entryFileName = Path.GetFileName(entryLocation);
        if (string.IsNullOrEmpty(entryFileName)) return null;

        var exactMatches = items.Where(i => string.Equals(Path.GetFileName(getPath(i)), entryFileName, StringComparison.Ordinal)).ToList();
        var resolvedExact = DisambiguateByParentFolders(entryLocation, exactMatches, getPath, StringComparison.Ordinal);
        if (resolvedExact != null) return resolvedExact;

        var ignoreCaseMatches = items.Where(i => string.Equals(Path.GetFileName(getPath(i)), entryFileName, StringComparison.OrdinalIgnoreCase)).ToList();
        return DisambiguateByParentFolders(entryLocation, ignoreCaseMatches, getPath, StringComparison.OrdinalIgnoreCase);
    }

    private static T? DisambiguateByParentFolders<T>(
        string entryLocation,
        IReadOnlyList<T> candidates,
        Func<T, string> getPath,
        StringComparison comparison) where T : class
    {
        if (candidates.Count == 0) return null;
        if (candidates.Count == 1) return candidates[0];

        var entryParents = GetParentFolders(entryLocation);
        if (entryParents.Count == 0) return null;

        for (int depth = Math.Min(2, entryParents.Count); depth >= 1; depth--)
        {
            var matched = candidates.Where(c =>
            {
                var candParents = GetParentFolders(getPath(c));
                if (candParents.Count < depth) return false;
                for (int i = 0; i < depth; i++)
                {
                    if (!string.Equals(candParents[candParents.Count - depth + i], entryParents[entryParents.Count - depth + i], comparison))
                        return false;
                }
                return true;
            }).ToList();
            if (matched.Count == 1) return matched[0];
        }
        return null;
    }

    private static List<string> GetParentFolders(string path)
    {
        var parts = path.Replace('\\', '/')
            .Split('/', StringSplitOptions.RemoveEmptyEntries)
            .Where(p => !p.EndsWith(':'))
            .ToList();
        if (parts.Count <= 1) return [];
        parts.RemoveAt(parts.Count - 1);
        return parts;
    }
}
