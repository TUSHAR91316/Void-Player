# Void Player Accessibility Checklist

Repeatable accessibility verification guide for Android (TalkBack / Switch Access) and Windows (Narrator / keyboard navigation).

## 1. Screen Reader & Content Labels
- **Android**:
  - Every `Icon` / `IconButton` either sets a descriptive `contentDescription` (interactive buttons) or explicitly passes `contentDescription = null` (decorative icons inside labeled buttons or list rows).
  - Verify active synchronized lyric lines announce updates politely (`LiveRegionMode.Polite`) without stealing focus.
  - Verify mini-player, play/pause, favorite, queue, tag editor, and folder controls read concise action names.
- **Windows (WinUI 3)**:
  - Every icon-only `Button`, `ToggleSwitch`, and `ComboBox` defines `AutomationProperties.Name`.
  - Verify WinUI XAML Accessibility Insights reports zero missing Name errors across `MainPage`, `SongsPage`, `AlbumsPage`, `FoldersPage`, `AIHubPage`, `NowPlayingPage`, and `SettingsPage`.

## 2. Touch & Click Target Sizes
- **Android**: Interactive icon buttons (`IconButton`, lyric search, overflow actions, close buttons) maintain at least `48.dp x 48.dp` touch target area.
- **Windows**: Transport & navigation buttons meet minimum `40x40` / `44x44` hit targets with visible hover/focus states.

## 3. Contrast & Visual Legibility
- **Graphite Theme**: Lightened/accented text over dark surfaces respects readable luminance separation (`VoidTheme.readableAccent` / `AccentContrast.EnsureContrast`).
- **Classic Theme**: Deep black / obsidian surfaces maintain crisp contrast ratios for primary text, secondary metadata, and focused outlines.
- Check scaled font sizes (Android Font Scale 1.3x / 1.5x and Windows Text Scaling 150%) to verify zero clipped button labels in `SettingsDialog` and `SettingsPage`.

## 4. Keyboard & Focus Navigation
- **Windows**: `Tab` / `Shift+Tab` traverses transport controls, sidebar items, search box, song list, and settings controls in visual order without focus traps.
- Global playback shortcuts (`Space`, `Left/Right` seek) never hijack text input inside `AutoSuggestBox` or `TextBox` dialogs.
