using System;
using System.Collections.Generic;
using System.Collections.Specialized;
using System.IO;
using System.Linq;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;
using Windows.Storage.Pickers;
using VoidPlayer.WinUI.Models;
using VoidPlayer.WinUI.Services;
using VoidPlayer.WinUI.ViewModels;

namespace VoidPlayer.WinUI.Views;

public sealed partial class FoldersPage : Page
{
    public MainViewModel? ViewModel { get; private set; }
    private List<FolderTreeNode<SongItem>> _roots = [];
    private FolderTreeNode<SongItem>? _selectedNode;

    public FoldersPage()
    {
        InitializeComponent();
    }

    protected override void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        if (e.Parameter is MainViewModel vm)
        {
            ViewModel = vm;
            ViewModel.Library.Songs.CollectionChanged += OnSongsChanged;
            RebuildTree();
        }
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        if (ViewModel != null)
        {
            ViewModel.Library.Songs.CollectionChanged -= OnSongsChanged;
        }
    }

    private void OnSongsChanged(object? sender, NotifyCollectionChangedEventArgs e)
    {
        RebuildTree();
    }

    private void RebuildTree()
    {
        if (ViewModel == null) return;
        _roots = FolderTree.Build(
            ViewModel.Library.Songs,
            s => s.FilePath,
            s => s.Title,
            ViewModel.Library.MonitoredFolders);

        FolderTreeView.RootNodes.Clear();
        foreach (var root in _roots)
        {
            FolderTreeView.RootNodes.Add(ToTreeViewNode(root));
        }

        _selectedNode = _roots.FirstOrDefault();
        UpdateSelectedTracks();
    }

    private static TreeViewNode ToTreeViewNode(FolderTreeNode<SongItem> node)
    {
        var tv = new TreeViewNode { Content = node, IsExpanded = node.Children.Count <= 6 };
        foreach (var child in node.Children)
        {
            tv.Children.Add(ToTreeViewNode(child));
        }
        return tv;
    }

    private List<SongItem> ActiveFolderSongs()
    {
        if (_selectedNode != null) return FolderTree.CollectSubtreeItems(_selectedNode);
        return ViewModel?.Library.Songs.ToList() ?? [];
    }

    private void UpdateSelectedTracks()
    {
        var tracks = ActiveFolderSongs();
        FolderSongsList.ItemsSource = tracks;
        FolderSubtitleText.Text = _selectedNode != null
            ? $"{_selectedNode.Path} • {tracks.Count} tracks"
            : $"{_roots.Count} folders • {tracks.Count} tracks";
    }

    private void OnFolderTreeItemInvoked(TreeView sender, TreeViewItemInvokedEventArgs args)
    {
        if (args.InvokedItem is TreeViewNode tvNode && tvNode.Content is FolderTreeNode<SongItem> node)
        {
            _selectedNode = node;
            UpdateSelectedTracks();
        }
    }

    private void OnFolderSongClick(object sender, ItemClickEventArgs e)
    {
        if (ViewModel == null || e.ClickedItem is not SongItem song) return;
        var tracks = ActiveFolderSongs();
        ViewModel.Player.PlaySong(song, tracks);
    }

    private void OnPlayFolderClick(object sender, RoutedEventArgs e)
    {
        var tracks = ActiveFolderSongs();
        if (ViewModel != null && tracks.Count > 0) ViewModel.Player.PlaySong(tracks[0], tracks);
    }

    private void OnShuffleFolderClick(object sender, RoutedEventArgs e)
    {
        var tracks = ActiveFolderSongs();
        if (ViewModel == null || tracks.Count == 0) return;
        var shuffled = tracks.OrderBy(_ => Random.Shared.Next()).ToList();
        ViewModel.Player.PlaySong(shuffled[0], shuffled);
    }

    private void OnQueueFolderClick(object sender, RoutedEventArgs e)
    {
        var tracks = ActiveFolderSongs();
        if (ViewModel == null || tracks.Count == 0) return;
        foreach (var track in tracks) ViewModel.Player.AddToQueue(track);
    }

    private async void OnCreatePlaylistFromFolderClick(object sender, RoutedEventArgs e)
    {
        var tracks = ActiveFolderSongs();
        if (tracks.Count == 0 || App.CurrentWindow == null) return;

        var picker = new FileSavePicker();
        picker.FileTypeChoices.Add("M3U8 Playlist", [".m3u8"]);
        picker.SuggestedFileName = string.IsNullOrWhiteSpace(_selectedNode?.Name) ? "Folder Playlist" : _selectedNode.Name;
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(App.CurrentWindow));

        var file = await picker.PickSaveFileAsync();
        if (file == null) return;

        var entries = tracks.Select(s => new M3uEntry(s.FilePath, s.Title, (long)s.Duration.TotalSeconds));
        string m3u = M3uPlaylistCodec.Encode(entries);
        await File.WriteAllTextAsync(file.Path, m3u);
    }
}
