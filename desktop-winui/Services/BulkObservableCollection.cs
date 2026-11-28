using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.Collections.Specialized;
using System.ComponentModel;
using System.Linq;

namespace VoidPlayer.WinUI.Services;

/// <summary>
/// An <see cref="ObservableCollection{T}"/> that can replace its whole contents with a single
/// <see cref="NotifyCollectionChangedAction.Reset"/>. <c>Clear()</c> followed by N <c>Add()</c>
/// calls raises N + 1 notifications, and each one makes a bound ListView update; on a
/// 10k-song library that froze the window on every keystroke (P-10, P-12).
/// </summary>
public class BulkObservableCollection<T> : ObservableCollection<T>
{
    public BulkObservableCollection() { }

    public BulkObservableCollection(IEnumerable<T> items) : base(items) { }

    /// <summary>
    /// Replaces the contents. Raises nothing when the new sequence is identical (same items,
    /// same order, compared by the default equality), otherwise raises one Reset.
    /// </summary>
    /// <returns>True when the contents changed.</returns>
    public bool ReplaceAll(IEnumerable<T> items)
    {
        var next = items as IList<T> ?? items.ToList();
        if (next.Count == Items.Count)
        {
            var comparer = EqualityComparer<T>.Default;
            bool same = true;
            for (int i = 0; i < next.Count; i++)
            {
                if (!comparer.Equals(Items[i], next[i])) { same = false; break; }
            }
            if (same) return false;
        }

        CheckReentrancy();
        Items.Clear();
        foreach (var item in next) Items.Add(item);

        OnPropertyChanged(new PropertyChangedEventArgs(nameof(Count)));
        OnPropertyChanged(new PropertyChangedEventArgs("Item[]"));
        OnCollectionChanged(new NotifyCollectionChangedEventArgs(NotifyCollectionChangedAction.Reset));
        return true;
    }
}
