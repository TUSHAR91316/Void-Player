using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;

namespace VoidPlayer.WinUI.Services;

public sealed class FolderTreeNode<T>
{
    public string Path { get; init; } = string.Empty;
    public string Name { get; init; } = string.Empty;
    public string ParentPath { get; init; } = string.Empty;
    public List<T> DirectItems { get; } = [];
    public List<FolderTreeNode<T>> Children { get; } = [];
    public int TotalItemCount { get; internal set; }

    public string DisplayLabel => $"{Name} ({TotalItemCount})";
}

/// <summary>
/// Builds a sorted hierarchical directory tree over library tracks, grouping cleanly under
/// monitored folders on Windows (and platform-independent paths in tests).
/// </summary>
public static class FolderTree
{
    public const string RootLabel = "Music Folders";

    public static string NormalizeDirectoryPath(string? filePath)
    {
        if (string.IsNullOrWhiteSpace(filePath)) return string.Empty;
        string trimmed = filePath.Trim();
        string? dir = Path.GetDirectoryName(trimmed.Replace('\\', Path.DirectorySeparatorChar));
        if (string.IsNullOrWhiteSpace(dir)) return string.Empty;
        return dir.Replace('\\', '/').TrimEnd('/');
    }

    public static List<FolderTreeNode<T>> Build<T>(
        IEnumerable<T> items,
        Func<T, string> filePathSelector,
        Func<T, string> titleSelector,
        IEnumerable<string>? monitoredRoots = null)
    {
        ArgumentNullException.ThrowIfNull(items);
        ArgumentNullException.ThrowIfNull(filePathSelector);
        ArgumentNullException.ThrowIfNull(titleSelector);

        var list = items.ToList();
        if (list.Count == 0) return [];

        var normalizedRoots = (monitoredRoots ?? [])
            .Select(r => r.Replace('\\', '/').TrimEnd('/'))
            .Where(r => r.Length > 0)
            .OrderByDescending(r => r.Length)
            .ToArray();

        var directByPath = new Dictionary<string, List<T>>(StringComparer.OrdinalIgnoreCase);
        var allPaths = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        foreach (var item in list)
        {
            string fullDir = NormalizeDirectoryPath(filePathSelector(item));
            string displayPath = ToDisplayPath(fullDir, normalizedRoots);

            if (!directByPath.TryGetValue(displayPath, out var bucket))
            {
                bucket = [];
                directByPath[displayPath] = bucket;
            }
            bucket.Add(item);

            if (displayPath.Length == 0)
            {
                allPaths.Add(string.Empty);
                continue;
            }

            string prefix = string.Empty;
            foreach (string segment in displayPath.Split('/', StringSplitOptions.RemoveEmptyEntries))
            {
                prefix = prefix.Length == 0 ? segment : $"{prefix}/{segment}";
                allPaths.Add(prefix);
            }
        }

        var childrenByParent = new Dictionary<string, List<string>>(StringComparer.OrdinalIgnoreCase);
        var topLevel = new List<string>();

        foreach (string path in allPaths)
        {
            int slash = path.LastIndexOf('/');
            if (slash < 0)
            {
                topLevel.Add(path);
            }
            else
            {
                string parent = path[..slash];
                if (!childrenByParent.TryGetValue(parent, out var kids))
                {
                    kids = [];
                    childrenByParent[parent] = kids;
                }
                kids.Add(path);
            }
        }

        FolderTreeNode<T> BuildNode(string path)
        {
            int slash = path.LastIndexOf('/');
            string parent = slash < 0 ? string.Empty : path[..slash];
            string name = path.Length == 0 ? RootLabel : (slash < 0 ? path : path[(slash + 1)..]);

            var node = new FolderTreeNode<T>
            {
                Path = path,
                Name = name,
                ParentPath = parent
            };

            if (childrenByParent.TryGetValue(path, out var kidPaths))
            {
                foreach (var childPath in kidPaths.OrderBy(p => p, StringComparer.OrdinalIgnoreCase))
                    node.Children.Add(BuildNode(childPath));
            }

            if (directByPath.TryGetValue(path, out var direct))
            {
                node.DirectItems.AddRange(direct.OrderBy(titleSelector, StringComparer.OrdinalIgnoreCase));
            }

            node.TotalItemCount = node.DirectItems.Count + node.Children.Sum(c => c.TotalItemCount);
            return node;
        }

        return topLevel
            .OrderBy(p => p.Length == 0)
            .ThenBy(p => p, StringComparer.OrdinalIgnoreCase)
            .Select(BuildNode)
            .ToList();
    }

    public static List<T> CollectSubtreeItems<T>(FolderTreeNode<T> node)
    {
        var result = new List<T>(node.TotalItemCount);
        result.AddRange(node.DirectItems);
        foreach (var child in node.Children)
            result.AddRange(CollectSubtreeItems(child));
        return result;
    }

    private static string ToDisplayPath(string fullDir, string[] normalizedRoots)
    {
        if (fullDir.Length == 0) return string.Empty;
        foreach (string root in normalizedRoots)
        {
            string rootName = root.Contains('/') ? root[(root.LastIndexOf('/') + 1)..] : root;
            if (string.Equals(fullDir, root, StringComparison.OrdinalIgnoreCase))
                return rootName;
            if (fullDir.StartsWith(root + "/", StringComparison.OrdinalIgnoreCase))
                return $"{rootName}/{fullDir[(root.Length + 1)..]}";
        }
        return fullDir.Replace(":", string.Empty, StringComparison.Ordinal);
    }
}
