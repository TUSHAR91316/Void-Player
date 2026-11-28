using System.Collections.Generic;
using System.Collections.Specialized;
using VoidPlayer.WinUI.Services;
using Xunit;

namespace VoidPlayer.WinUI.Tests;

public sealed class SearchTextTests
{
    private sealed class Track { }

    [Theory]
    [InlineData("Café del Mar", "cafe del mar")]
    [InlineData("ÉNERGIE", "energie")]
    [InlineData("Beatles", "beatles")]
    [InlineData("", "")]
    public void FoldLowercasesAndStripsAccents(string input, string expected)
        => Assert.Equal(expected, SearchText.Fold(input));

    [Fact]
    public void MatchesIsCaseAndAccentInsensitive()
    {
        var t = new Track();
        Assert.True(SearchText.Matches(t, "Café", "The Beatles", "Abbey Road", SearchText.Fold("beatles")));
        Assert.True(SearchText.Matches(t, "Café", "The Beatles", "Abbey Road", SearchText.Fold("CAFE")));
        Assert.False(SearchText.Matches(t, "Café", "The Beatles", "Abbey Road", "techno"));
    }

    [Fact]
    public void QueryDoesNotMatchAcrossFields()
    {
        Assert.False(SearchText.Matches(new Track(), "Blue", "Moon", "", "bluemoon"));
    }

    [Fact]
    public void KeyIsRebuiltWhenTextChanges()
    {
        var t = new Track();
        Assert.True(SearchText.Matches(t, "Old Title", "", "", "old"));
        Assert.False(SearchText.Matches(t, "New Title", "", "", "old"));
        Assert.True(SearchText.Matches(t, "New Title", "", "", "new"));
    }

    [Fact]
    public void NullTextFieldsAreHandledSafely()
    {
        var t = new Track();
        Assert.Equal("\u0000\u0000", SearchText.KeyFor(t, null!, null!, null!));
        Assert.False(SearchText.Matches(new Track(), null!, null!, null!, "abc"));
    }
}

public sealed class BulkObservableCollectionTests
{
    [Fact]
    public void ReplaceAllRaisesSingleReset()
    {
        var c = new BulkObservableCollection<int>(new[] { 1, 2 });
        var events = new List<NotifyCollectionChangedAction>();
        c.CollectionChanged += (_, e) => events.Add(e.Action);

        Assert.True(c.ReplaceAll(new[] { 3, 4, 5 }));

        Assert.Equal(new[] { NotifyCollectionChangedAction.Reset }, events);
        Assert.Equal(new[] { 3, 4, 5 }, c);
    }

    [Fact]
    public void ReplaceAllWithSameContentsRaisesNothing()
    {
        var c = new BulkObservableCollection<int>(new[] { 1, 2, 3 });
        int count = 0;
        c.CollectionChanged += (_, _) => count++;

        Assert.False(c.ReplaceAll(new List<int> { 1, 2, 3 }));
        Assert.Equal(0, count);
    }

    [Fact]
    public void ReplaceAllAcceptsItsOwnContents()
    {
        var c = new BulkObservableCollection<int>(new[] { 1, 2, 3 });
        c.ReplaceAll(new List<int>(c) { 4 });
        Assert.Equal(new[] { 1, 2, 3, 4 }, c);
    }

    [Fact]
    public void ReplaceAllHandlesLazyEnumerablesAndEqualLengthDiffs()
    {
        var c = new BulkObservableCollection<int>(new[] { 1, 2, 3 });
        int count = 0;
        c.CollectionChanged += (_, _) => count++;

        // Same length, different element triggers Reset
        Assert.True(c.ReplaceAll(new[] { 1, 9, 3 }));
        Assert.Equal(1, count);

        // Non-IList enumerable exercises ToList() fallback
        IEnumerable<int> lazy = System.Linq.Enumerable.Where(new[] { 10, 20 }, x => x > 0);
        Assert.True(c.ReplaceAll(lazy));
        Assert.Equal(new[] { 10, 20 }, c);
        Assert.Equal(2, count);
    }
}
