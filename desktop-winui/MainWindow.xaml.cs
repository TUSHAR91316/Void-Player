using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media.Imaging;
using Microsoft.UI.Dispatching;
using Windows.Media;
using Windows.Media.Playback;
using Windows.Storage;
using Windows.Storage.Streams;

namespace VoidPlayer.WinUI;

public sealed partial class MainWindow : Window
{
    private readonly MediaPlayer _transportPlayer = new();
    private SystemMediaTransportControls? _transportControls;
    private readonly List<string> _pendingActivatedFiles = [];
    public string AppVersion => GetType().Assembly.GetName().Version?.ToString(3) ?? "";

    public MainWindow()
    {
        InitializeComponent();

        Title = $"Void Player - Hi-Fi Audio Experience (v{typeof(MainWindow).Assembly.GetName().Version?.ToString(3)})";
        ExtendsContentIntoTitleBar = true;
        SetTitleBar(AppTitleBar);

        // Load Icon & Logo from AppContext.BaseDirectory for reliable unpackaged resolution
        var iconPath = Path.Combine(AppContext.BaseDirectory, "Assets", "AppIcon.ico");
        if (File.Exists(iconPath))
        {
            AppWindow.SetIcon(iconPath);
        }

        var logoPath = Path.Combine(AppContext.BaseDirectory, "Assets", "Square44x44Logo.png");
        if (File.Exists(logoPath))
        {
            TitleBarIconImage.Source = new BitmapImage(new Uri(logoPath));
        }

        // Navigate the root frame to the main page on startup.
        RootFrame.Navigate(typeof(MainPage));
        _transportControls = _transportPlayer.SystemMediaTransportControls;
        _transportControls.IsEnabled = true;
        _transportControls.IsPlayEnabled = true;
        _transportControls.IsPauseEnabled = true;
        _transportControls.IsNextEnabled = true;
        _transportControls.IsPreviousEnabled = true;
        _transportControls.ButtonPressed += OnTransportButtonPressed;
        _transportControls.DisplayUpdater.Type = MediaPlaybackType.Music;
        RootFrame.Loaded += (_, _) =>
        {
            if (RootFrame.Content is MainPage page)
            {
                page.ViewModel.Player.PropertyChanged -= OnPlayerPropertyChanged;
                page.ViewModel.Player.PropertyChanged += OnPlayerPropertyChanged;
                page.ViewModel.Library.SaveError -= OnLibrarySaveError;
                page.ViewModel.Library.SaveError += OnLibrarySaveError;
                page.ViewModel.ListenTogether.Changed -= OnSyncChanged;
                page.ViewModel.ListenTogether.Changed += OnSyncChanged;
                RefreshTransportState(page.ViewModel);
                ProcessActivatedFiles();
            }
        };
        Closed += OnClosed;
    }

    private Microsoft.UI.Xaml.Controls.ContentDialog? _syncDialog;
    private object? _syncDialogFor;

    private void OnSyncChanged() => DispatcherQueue.TryEnqueue(ShowSyncDialog);

    /// <summary>Asks about a device that wants to join, or shows the number to compare. Works on every page.</summary>
    private async void ShowSyncDialog()
    {
        if (RootFrame.Content is not MainPage page) return;
        var sync = page.ViewModel.ListenTogether;
        var join = sync.PendingJoin;
        object? wanted = (object?)join ?? sync.ListenerCode;
        if (Equals(wanted, _syncDialogFor)) return;
        if (_syncDialog != null)
        {
            _syncDialog.Hide(); // Its end below opens the next one.
            return;
        }
        if (wanted == null) return;

        var text = new Microsoft.UI.Xaml.Controls.StackPanel { Spacing = 12 };
        text.Children.Add(new Microsoft.UI.Xaml.Controls.TextBlock { Text = "Check that both screens show the same number:", TextWrapping = TextWrapping.Wrap });
        text.Children.Add(new Microsoft.UI.Xaml.Controls.TextBlock { Text = join?.Code ?? sync.ListenerCode, FontSize = 36, IsTextSelectionEnabled = true });
        _syncDialog = new Microsoft.UI.Xaml.Controls.ContentDialog
        {
            Title = join != null ? $"{join.DeviceName} wants to join" : "Joining",
            Content = text,
            PrimaryButtonText = join != null ? "Allow" : "",
            CloseButtonText = join != null ? "Deny" : "Cancel",
            XamlRoot = RootFrame.XamlRoot
        };
        _syncDialogFor = wanted;
        try
        {
            var result = await _syncDialog.ShowAsync();
            bool stillWanted = Equals(wanted, (object?)sync.PendingJoin ?? sync.ListenerCode);
            if (join != null && stillWanted) sync.Answer(join, result == Microsoft.UI.Xaml.Controls.ContentDialogResult.Primary);
            else if (join == null && stillWanted) sync.Stop();
        }
        catch (Exception)
        {
            await System.Threading.Tasks.Task.Delay(1_000); // Another dialog is open. Try again after it.
        }
        _syncDialog = null;
        _syncDialogFor = null;
        ShowSyncDialog();
    }

    private bool _saveErrorShown;

    /// <summary>Shown once per run, because every later change would report it again.</summary>
    private void OnLibrarySaveError(string message) => DispatcherQueue.TryEnqueue(async () =>
    {
        if (_saveErrorShown) return;
        _saveErrorShown = true;
        try
        {
            await new Microsoft.UI.Xaml.Controls.ContentDialog
            {
                Title = "Library not saved",
                Content = message,
                CloseButtonText = "OK",
                XamlRoot = RootFrame.XamlRoot
            }.ShowAsync();
        }
        catch (Exception)
        {
            _saveErrorShown = false; // Another dialog was open; the next failed save tries again.
        }
    });

    public void QueueFileActivation(IEnumerable<string> paths)
    {
        _pendingActivatedFiles.AddRange(paths.Where(File.Exists));
        ProcessActivatedFiles();
    }

    private void ProcessActivatedFiles()
    {
        if (_pendingActivatedFiles.Count == 0 || RootFrame.Content is not MainPage page) return;
        var paths = _pendingActivatedFiles.ToArray();
        _pendingActivatedFiles.Clear();
        _ = page.ViewModel.PlayExternalFilesAsync(paths);
    }

    private void OnTransportButtonPressed(SystemMediaTransportControls sender, SystemMediaTransportControlsButtonPressedEventArgs args)
    {
        DispatcherQueue.TryEnqueue(() =>
        {
            if (RootFrame.Content is not MainPage page) return;
            switch (args.Button)
            {
                case SystemMediaTransportControlsButton.Play:
                    if (!page.ViewModel.Player.IsPlaying) page.ViewModel.Player.TogglePlayPause();
                    break;
                case SystemMediaTransportControlsButton.Pause:
                    if (page.ViewModel.Player.IsPlaying) page.ViewModel.Player.TogglePlayPause();
                    break;
                case SystemMediaTransportControlsButton.Next: page.ViewModel.Player.Next(); break;
                case SystemMediaTransportControlsButton.Previous: page.ViewModel.Player.Previous(); break;
            }
        });
    }

    private void OnPlayerPropertyChanged(object? sender, System.ComponentModel.PropertyChangedEventArgs e)
    {
        if (RootFrame.Content is not MainPage page) return;
        if (e.PropertyName == nameof(page.ViewModel.Player.CurrentSong))
            DispatcherQueue.TryEnqueue(() => _ = UpdateTransportMetadataAsync(page.ViewModel));
        else if (e.PropertyName == nameof(page.ViewModel.Player.IsPlaying))
            DispatcherQueue.TryEnqueue(() => RefreshTransportState(page.ViewModel));
    }

    private async System.Threading.Tasks.Task UpdateTransportMetadataAsync(ViewModels.MainViewModel viewModel)
    {
        try
        {
            var song = viewModel.Player.CurrentSong;
            if (song == null) return;
            var updater = _transportControls?.DisplayUpdater;
            if (updater == null) return;
            updater.Type = MediaPlaybackType.Music;
            updater.MusicProperties.Title = song.Title;
            updater.MusicProperties.Artist = song.Artist;
            updater.MusicProperties.AlbumTitle = song.Album;
            updater.Thumbnail = null;
            if (!string.IsNullOrWhiteSpace(song.ArtCachePath) && File.Exists(song.ArtCachePath))
            {
                StorageFile art = await StorageFile.GetFileFromPathAsync(song.ArtCachePath);
                updater.Thumbnail = RandomAccessStreamReference.CreateFromFile(art);
            }
            updater.Update();
        }
        catch (Exception ex) { System.Diagnostics.Debug.WriteLine($"SMTC metadata update failed: {ex.Message}"); }
    }

    private void RefreshTransportState(ViewModels.MainViewModel viewModel)
    {
        if (_transportControls == null) return;
        _transportControls.PlaybackStatus = viewModel.Player.IsPlaying
            ? MediaPlaybackStatus.Playing
            : viewModel.Player.CurrentSong == null ? MediaPlaybackStatus.Stopped : MediaPlaybackStatus.Paused;
        _ = UpdateTransportMetadataAsync(viewModel);
    }

    private void OnClosed(object sender, WindowEventArgs args)
    {
        if (RootFrame.Content is MainPage mainPage)
        {
            mainPage.ViewModel.Player.PropertyChanged -= OnPlayerPropertyChanged;
            mainPage.ViewModel.Dispose();
        }
        _transportControls?.ButtonPressed -= OnTransportButtonPressed;
        _transportPlayer.Dispose();
    }
}
