using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Linq;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Navigation;
using Windows.Storage.Pickers;
using VoidPlayer.WinUI.Services.Sync;
using VoidPlayer.WinUI.ViewModels;

namespace VoidPlayer.WinUI.Views;

public sealed partial class SettingsPage : Page, INotifyPropertyChanged
{
    public MainViewModel? ViewModel { get; private set; }

    public event PropertyChangedEventHandler? PropertyChanged;

    public string MemoryUsageText => ViewModel != null ? $"{ViewModel.CurrentMemoryUsageMB} MB" : "Unavailable";

    public string SleepTimerStatusText => (ViewModel?.IsSleepTimerActive == true)
        ? $"Active ({ViewModel.SleepTimerMinutesRemaining}m remaining)"
        : "";

    public SettingsPage()
    {
        InitializeComponent();
    }

    protected override void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        if (e.Parameter is MainViewModel vm)
        {
            ViewModel = vm;
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(ViewModel)));
            ViewModel.PropertyChanged -= OnViewModelPropertyChanged;
            ViewModel.PropertyChanged += OnViewModelPropertyChanged;
            ViewModel.UpdateMemoryStats();
            ApplySpeedButtonState(ViewModel.Player.PlaybackRate);
            ApplySleepButtonState(ViewModel.IsSleepTimerActive ? ViewModel.SleepTimerMinutesRemaining : 0);
            ApplyThemeSelection(ViewModel.UiTheme);
            ApplyReplayGainSelection(ViewModel.Player.ReplayGainMode);
            ApplyVisualizerSelection(ViewModel.VisualizerMode);
            ApplyEqualizerSliders(ViewModel.Player.EqualizerBands);
            ApplyEqualizerPresetButtonState(ViewModel.Player.EqualizerPreset);
            RefreshCustomEqPresetButtons();
            ViewModel.ListenTogether.Changed -= OnSyncChanged;
            ViewModel.ListenTogether.Changed += OnSyncChanged;
            SyncDelaySlider.Value = ViewModel.ListenTogether.OutputDelayMs;
            RefreshSync();
        }
    }

    private void OnSyncChanged() => DispatcherQueue.TryEnqueue(RefreshSync);

    private void RefreshSync()
    {
        if (ViewModel?.ListenTogether is not { } sync) return;
        string? devices = sync.Devices.Count > 0 ? "Connected: " + string.Join(", ", sync.Devices) : sync.Status;
        SyncStatusText.Text = sync.Role == SyncRole.Host
            ? $"Enter this address on the other device: {sync.HostAddress}\n{devices}"
            : sync.Status ?? "";
        static Visibility When(bool show) => show ? Visibility.Visible : Visibility.Collapsed;
        SyncStatusText.Visibility = When(SyncStatusText.Text.Length > 0);
        SyncOffPanel.Visibility = When(sync.Role == SyncRole.Off);
        SyncDelaySlider.Visibility = When(sync.Role == SyncRole.Listener);
        SyncStopButton.Visibility = When(sync.Role != SyncRole.Off);
        SyncStopButton.Content = sync.Role == SyncRole.Host ? "Stop session" : "Leave";
    }

    private void OnSyncStartClick(object sender, RoutedEventArgs e)
    {
        try { ViewModel?.ListenTogether.StartHost(); }
        catch (Exception ex)
        {
            SyncStatusText.Text = $"Could not start: {ex.Message}";
            SyncStatusText.Visibility = Visibility.Visible;
        }
    }

    private void OnSyncJoinClick(object sender, RoutedEventArgs e)
    {
        string raw = SyncAddressBox.Text.Trim();
        int port = SyncProtocolConstants.DefaultPortStart;
        string host = "";
        bool valid = false;

        if (raw.StartsWith('['))
        {
            int close = raw.IndexOf(']');
            if (close > 1)
            {
                host = raw[1..close].Trim();
                string rest = raw[(close + 1)..];
                if (rest.Length == 0) valid = host.Length > 0;
                else if (rest.StartsWith(':') && int.TryParse(rest[1..], out port) && port is > 0 and < 65536)
                    valid = host.Length > 0;
            }
        }
        else
        {
            int firstColon = raw.IndexOf(':');
            int lastColon = raw.LastIndexOf(':');
            if (firstColon == -1)
            {
                host = raw;
                valid = host.Length > 0;
            }
            else if (firstColon == lastColon)
            {
                host = raw[..firstColon].Trim();
                valid = host.Length > 0 && int.TryParse(raw[(firstColon + 1)..], out port) && port is > 0 and < 65536;
            }
            else
            {
                host = raw;
                valid = host.Length > 0;
            }
        }

        if (!valid)
        {
            SyncStatusText.Text = "Enter the address that the host shows, like 192.168.1.5:47100 or [::1]:47100";
            SyncStatusText.Visibility = Visibility.Visible;
            return;
        }
        ViewModel?.ListenTogether.Join(host, port);
    }

    private void OnSyncStopClick(object sender, RoutedEventArgs e) => ViewModel?.ListenTogether.Stop();

    private void OnSyncDelayChanged(object sender, RangeBaseValueChangedEventArgs e)
    {
        if (ViewModel != null) ViewModel.ListenTogether.OutputDelayMs = (int)e.NewValue;
    }

    private bool _suppressThemeSelection;

    private void ApplyThemeSelection(string themeKey)
    {
        _suppressThemeSelection = true;
        try
        {
            for (int i = 0; i < ThemeComboBox.Items.Count; i++)
            {
                if (ThemeComboBox.Items[i] is ComboBoxItem item &&
                    string.Equals(item.Tag?.ToString(), themeKey, StringComparison.OrdinalIgnoreCase))
                {
                    ThemeComboBox.SelectedIndex = i;
                    return;
                }
            }
            ThemeComboBox.SelectedIndex = 0;
        }
        finally
        {
            _suppressThemeSelection = false;
        }
    }

    private void OnThemeSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_suppressThemeSelection || ViewModel == null) return;
        if (ThemeComboBox.SelectedItem is ComboBoxItem item && item.Tag is string key)
        {
            ViewModel.ApplyTheme(key, persist: true);
        }
    }

    private bool _suppressReplayGainSelection;

    private void ApplyReplayGainSelection(VoidPlayer.WinUI.Services.ReplayGainMode mode)
    {
        _suppressReplayGainSelection = true;
        try
        {
            string tag = mode.ToString();
            for (int i = 0; i < ReplayGainComboBox.Items.Count; i++)
            {
                if (ReplayGainComboBox.Items[i] is ComboBoxItem item &&
                    string.Equals(item.Tag?.ToString(), tag, StringComparison.OrdinalIgnoreCase))
                {
                    ReplayGainComboBox.SelectedIndex = i;
                    return;
                }
            }
            ReplayGainComboBox.SelectedIndex = 0;
        }
        finally
        {
            _suppressReplayGainSelection = false;
        }
    }

    private void OnReplayGainSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_suppressReplayGainSelection || ViewModel == null) return;
        if (ReplayGainComboBox.SelectedItem is ComboBoxItem item && item.Tag is string tag &&
            Enum.TryParse<VoidPlayer.WinUI.Services.ReplayGainMode>(tag, ignoreCase: true, out var mode))
        {
            ViewModel.Player.ReplayGainMode = mode;
            ViewModel.SaveSettings();
        }
    }

    private bool _suppressVisualizerSelection;

    private void ApplyVisualizerSelection(string modeKey)
    {
        _suppressVisualizerSelection = true;
        try
        {
            for (int i = 0; i < VisualizerComboBox.Items.Count; i++)
            {
                if (VisualizerComboBox.Items[i] is ComboBoxItem item &&
                    string.Equals(item.Tag?.ToString(), modeKey, StringComparison.OrdinalIgnoreCase))
                {
                    VisualizerComboBox.SelectedIndex = i;
                    return;
                }
            }
            VisualizerComboBox.SelectedIndex = 0;
        }
        finally
        {
            _suppressVisualizerSelection = false;
        }
    }

    private void OnVisualizerSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_suppressVisualizerSelection || ViewModel == null) return;
        if (VisualizerComboBox.SelectedItem is ComboBoxItem item && item.Tag is string tag)
        {
            ViewModel.VisualizerMode = tag;
            ViewModel.SaveSettings();
        }
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        if (ViewModel != null)
        {
            ViewModel.PropertyChanged -= OnViewModelPropertyChanged;
            ViewModel.ListenTogether.Changed -= OnSyncChanged;
        }
    }

    private void OnViewModelPropertyChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(ViewModel.CurrentMemoryUsageMB))
        {
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(MemoryUsageText)));
        }
        else if (e.PropertyName == nameof(ViewModel.SleepTimerMinutesRemaining) ||
                 e.PropertyName == nameof(ViewModel.IsSleepTimerActive))
        {
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(SleepTimerStatusText)));
        }
    }

    private void OnSpeedOptionClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string tag && double.TryParse(tag, System.Globalization.CultureInfo.InvariantCulture, out double speed))
        {
            ViewModel?.SetPlaybackSpeed(speed);
            ApplySpeedButtonState(speed);
            ViewModel?.SaveSettings();
        }
    }

    private void OnSleepTimerOptionClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string tag && int.TryParse(tag, out int minutes))
        {
            ViewModel?.SetSleepTimer(minutes);
            ApplySleepButtonState(minutes);
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(SleepTimerStatusText)));
        }
    }

    private void OnNormalizationToggled(object sender, RoutedEventArgs e)
    {
        if (ViewModel != null && sender is ToggleSwitch ts)
        {
            ViewModel.Player.IsNormalizationEnabled = ts.IsOn;
            ViewModel.SaveSettings();
        }
    }

    private void OnEqualizerPresetClick(object sender, RoutedEventArgs e)
    {
        if (sender is not Button button || button.Tag is not string preset) return;

        double[] bands = VoidPlayer.WinUI.Services.ReplayGainAndAutoEq.BandsForPreset(preset);

        ViewModel?.Player.SetEqualizerBands(bands, preset);
        ApplyEqualizerSliders(bands);
        SetActiveButton(button, EqFlatButton, EqBassButton, EqVocalButton, EqElectronicButton, EqAcousticButton, EqRockButton);
        ViewModel?.SaveSettings();
    }

    private void OnEqualizerResetClick(object sender, RoutedEventArgs e)
    {
        ViewModel?.Player.ResetEqualizer();
        ApplyEqualizerSliders([0, 0, 0, 0, 0]);
        SetActiveButton(EqFlatButton, EqFlatButton, EqBassButton, EqVocalButton, EqElectronicButton, EqAcousticButton, EqRockButton);
        ViewModel?.SaveSettings();
    }

    private bool _suppressEqualizerChange;

    private void OnEqualizerSliderChanged(object sender, RangeBaseValueChangedEventArgs e)
    {
        if (_suppressEqualizerChange) return;
        if (Eq60Slider == null || Eq230Slider == null || Eq910Slider == null || Eq36kSlider == null || Eq14kSlider == null) return;
        var bands = new[] { Eq60Slider.Value, Eq230Slider.Value, Eq910Slider.Value, Eq36kSlider.Value, Eq14kSlider.Value };
        ViewModel?.Player.SetEqualizerBands(bands, "Custom");
        SetActiveButton(null, EqFlatButton, EqBassButton, EqVocalButton, EqElectronicButton, EqAcousticButton, EqRockButton);
        ViewModel?.SaveSettings();
    }

    private void ApplyEqualizerSliders(IReadOnlyList<double> bands)
    {
        if (bands.Count != 5) return;
        _suppressEqualizerChange = true;
        try
        {
            Eq60Slider.Value = bands[0];
            Eq230Slider.Value = bands[1];
            Eq910Slider.Value = bands[2];
            Eq36kSlider.Value = bands[3];
            Eq14kSlider.Value = bands[4];
        }
        finally
        {
            _suppressEqualizerChange = false;
        }
    }

    private void ApplyEqualizerPresetButtonState(string preset)
    {
        Button? selected = preset switch
        {
            "Bass Boost" => EqBassButton,
            "Vocal Pop" => EqVocalButton,
            "Electronic" => EqElectronicButton,
            "Acoustic" => EqAcousticButton,
            "Rock" => EqRockButton,
            "Flat" => EqFlatButton,
            _ => null
        };
        SetActiveButton(selected, EqFlatButton, EqBassButton, EqVocalButton, EqElectronicButton, EqAcousticButton, EqRockButton);
    }

    private void ApplySpeedButtonState(double speed)
    {
        Button? selected = speed switch
        {
            0.5 => Speed05Button,
            0.75 => Speed075Button,
            1.25 => Speed125Button,
            1.5 => Speed15Button,
            2.0 => Speed20Button,
            _ => Speed10Button
        };
        SetActiveButton(selected, Speed05Button, Speed075Button, Speed10Button, Speed125Button, Speed15Button, Speed20Button);
    }

    private void ApplySleepButtonState(int minutes)
    {
        Button? selected = minutes switch
        {
            15 => Sleep15Button,
            30 => Sleep30Button,
            45 => Sleep45Button,
            60 => Sleep60Button,
            _ => SleepOffButton
        };
        SetActiveButton(selected, SleepOffButton, Sleep15Button, Sleep30Button, Sleep45Button, Sleep60Button);
    }

    private static void SetActiveButton(Button? selected, params Button[] buttons)
    {
        foreach (var button in buttons)
        {
            button.Style = (Style)Application.Current.Resources[
                button == selected ? "VoidActivePillButtonStyle" : "VoidPillButtonStyle"];
        }
    }

    private async void OnAddFolderClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel == null) return;

        try
        {
            var picker = new FolderPicker();
            picker.SuggestedStartLocation = PickerLocationId.MusicLibrary;
            picker.FileTypeFilter.Add("*");

            if (App.CurrentWindow != null)
            {
                var hwnd = WinRT.Interop.WindowNative.GetWindowHandle(App.CurrentWindow);
                WinRT.Interop.InitializeWithWindow.Initialize(picker, hwnd);
            }

            var folder = await picker.PickSingleFolderAsync();
            if (folder != null)
            {
                await ViewModel.Library.AddFolderAndScanAsync(folder.Path);
            }
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Folder picker error: {ex.Message}");
        }
    }

    private async void OnRemoveFolderClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string folderPath && ViewModel != null)
        {
            await ViewModel.Library.RemoveFolderAsync(folderPath);
        }
    }

    private async void OnRescanClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel != null)
        {
            await ViewModel.ScanLibraryAsync();
        }
    }

    private void OnCompactMemoryClick(object sender, RoutedEventArgs e)
    {
        ViewModel?.CompactMemory();
    }

    private void OnRefreshStatsClick(object sender, RoutedEventArgs e)
    {
        ViewModel?.UpdateMemoryStats();
    }

    private async void OnSaveCustomEqPresetClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel == null) return;
        string? name = await PromptTextAsync("Save equalizer preset", "Preset name");
        if (name == null) return;
        ViewModel.Player.SaveCustomEqPreset(name);
        ViewModel.SaveSettings();
        RefreshCustomEqPresetButtons();
    }

    private async void OnImportEqPresetsClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel == null) return;
        string? json = await PromptTextAsync("Import equalizer presets", "Paste preset JSON");
        if (json == null || !ViewModel.Player.ImportCustomEqPresets(json)) return;
        ViewModel.SaveSettings();
        RefreshCustomEqPresetButtons();
    }

    private async void OnExportEqPresetsClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel == null) return;
        await ShowTextAsync("Export equalizer presets", ViewModel.Player.ExportCustomEqPresets());
    }

    private async System.Threading.Tasks.Task<string?> PromptTextAsync(string title, string placeholder)
    {
        var input = new TextBox { PlaceholderText = placeholder };
        var dialog = new ContentDialog
        {
            Title = title,
            Content = input,
            PrimaryButtonText = "Save",
            CloseButtonText = "Cancel",
            XamlRoot = XamlRoot
        };
        return await dialog.ShowAsync() == ContentDialogResult.Primary ? input.Text.Trim() : null;
    }

    private async System.Threading.Tasks.Task ShowTextAsync(string title, string value)
    {
        var input = new TextBox { Text = value, AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, IsReadOnly = true, MinHeight = 160 };
        var dialog = new ContentDialog { Title = title, Content = input, CloseButtonText = "Close", XamlRoot = XamlRoot };
        await dialog.ShowAsync();
    }

    private void RefreshCustomEqPresetButtons()
    {
        if (ViewModel == null || CustomEqPresetsPanel == null) return;
        CustomEqPresetsPanel.Children.Clear();
        foreach (var preset in ViewModel.Player.CustomEqPresets.Keys.ToArray())
        {
            var apply = new Button { Content = preset, Tag = preset, Padding = new Thickness(12, 5, 12, 5) };
            apply.Click += (_, _) =>
            {
                ViewModel.Player.ApplyCustomEqPreset(preset);
                ApplyEqualizerSliders(ViewModel.Player.EqualizerBands);
                ViewModel.SaveSettings();
            };
            var flyout = new MenuFlyout();
            var rename = new MenuFlyoutItem { Text = "Rename" };
            rename.Click += async (_, _) =>
            {
                string? name = await PromptTextAsync("Rename equalizer preset", preset);
                if (name == null) return;
                ViewModel.Player.RenameCustomEqPreset(preset, name);
                ViewModel.SaveSettings();
                RefreshCustomEqPresetButtons();
            };
            var delete = new MenuFlyoutItem { Text = "Delete" };
            delete.Click += (_, _) =>
            {
                ViewModel.Player.DeleteCustomEqPreset(preset);
                ViewModel.SaveSettings();
                RefreshCustomEqPresetButtons();
            };
            flyout.Items.Add(rename);
            flyout.Items.Add(delete);
            apply.ContextFlyout = flyout;
            CustomEqPresetsPanel.Children.Add(apply);
        }
    }

    private static string ReadLocalCrashLog()
    {
        try
        {
            string path = System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "VoidPlayer", "logs", "crash.log");
            if (!System.IO.File.Exists(path)) return "No crash log has been recorded.";
            using var stream = new System.IO.FileStream(path, System.IO.FileMode.Open, System.IO.FileAccess.Read, System.IO.FileShare.ReadWrite);
            const long maxBytes = 64 * 1024;
            if (stream.Length > maxBytes)
            {
                stream.Seek(-maxBytes, System.IO.SeekOrigin.End);
            }
            using var reader = new System.IO.StreamReader(stream);
            return reader.ReadToEnd();
        }
        catch (Exception ex)
        {
            return $"Unable to read crash log: {ex.Message}";
        }
    }

    private async void OnViewCrashLogClick(object sender, RoutedEventArgs e)
    {
        var dialog = new ContentDialog
        {
            Title = "Local crash log",
            Content = new ScrollViewer { Content = new TextBlock { Text = ReadLocalCrashLog(), TextWrapping = TextWrapping.Wrap }, MaxHeight = 500 },
            CloseButtonText = "Close",
            XamlRoot = XamlRoot
        };
        await dialog.ShowAsync();
    }

    private async void OnCopyCrashLogClick(object sender, RoutedEventArgs e)
    {
        var data = new Windows.ApplicationModel.DataTransfer.DataPackage();
        data.SetText(ReadLocalCrashLog());
        Windows.ApplicationModel.DataTransfer.Clipboard.SetContent(data);
        var dialog = new ContentDialog { Title = "Crash log copied", Content = "The local log is on the clipboard. Nothing was sent.", CloseButtonText = "OK", XamlRoot = XamlRoot };
        await dialog.ShowAsync();
    }
}
