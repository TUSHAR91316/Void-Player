# Changelog

Notable changes to Void Player are recorded here. This file covers source changes; an entry does not imply that a release has been published.

## [2.8.2] — 2027-01-01

### Fixed

- Listen Together: interrupted song transfers can no longer be mistaken for complete files. Downloads are written to a temporary file and verified before they play.
- Listen Together: short or incomplete data chunks are requested again instead of stalling playback.
- Listen Together: multiple devices on the same Wi-Fi network behind one IP address no longer interfere with each other's clock sync.
- Listen Together: improved protection and stability against invalid numbers, bad encryption frames, oversized requests, and IPv6 addresses.
- Listen Together: stopping a host session now closes pending join requests right away instead of waiting for them to time out.
- Android: faster song sharing when hosting Listen Together, stricter media controller verification, and preserved cached songs if a library scan returns empty.
- Android: cover-art picking limits memory usage on large images, and startup only asks for missing permissions.
- Android: improved Wi-Fi lock handling and discovery stability when searching for nearby sessions.
- Linux: followed songs now pause the previous local track during sync start, keep your volume leveling and equalizer settings, and use a monotonic clock so system time changes do not drift playback.
- Linux: safer playlist deletion and folder watching.
- Windows: improved cleanup when stopping or switching Listen Together sessions, revoked tracks are no longer served after leaving the queue, and IPv6 addresses work in manual join.

### Documentation

- Updated `SECURITY.md` and `PRIVACY_POLICY.md` to match current versions and storage paths.

## [2.8.1] — 2026-12-30

### Fixed

- Listen Together: a single slow network reply no longer leaves a device up to a quarter of a second out of sync.
- Listen Together: a device that loses its Wi-Fi no longer holds up the other devices, and on Android and Linux no longer freezes the app when the session is stopped.
- Android: a phone that follows a session keeps its processor and Wi-Fi awake while it plays with the screen off.
- Android and Linux: the host sees the real name of each connected device, and "In sync" now depends on how far off the device is.

### Removed

- Listen Together: the "Show song in join list" switch. No device showed the title, but it was sent before the other device was approved.
- Unused code for remembered devices, playing a song while it loads and Avahi, together with the Flatpak permission for Avahi.

## [2.8.0] — 2026-12-28

### Added

- Listen Together: play the same song at the same time on Android, Windows and Linux devices in the same Wi-Fi. Start a session on one device, join from the other, and check that both show the same 6-digit number. Songs are sent directly between the devices, encrypted, and removed when the session ends unless you choose to keep them.

### Fixed

- Android: favorites, playlists and listening stats stay with the right song when Android changes song IDs after a rescan (#8).
- Android: a failed tag edit no longer damages the song file.
- Android: playback recovers after a song that cannot be played.
- Android: rescans of large libraries no longer read the tags of every song again.
- Windows: closing the app while it is still starting no longer saves an empty library.
- Windows: songs on an unplugged or unreachable drive stay in the library after a scan.
- Windows: listening stats no longer go back to older numbers at startup.
- Windows: a message now appears when the library cannot be saved.
- Linux: the packaged app starts again. It closed at once because parts of the Java runtime were missing, and then crashed while drawing its window.
- Linux: "Play next" no longer makes the queue repeat songs.
- Linux: rescans read only changed files, watch every chosen folder, and also run at startup.
- Linux: theme, equalizer and lyrics settings no longer reset at random.
- Linux: the app no longer always reports that an update is available.

### Removed

- The old Flutter app (`legacy_flutter`), which was no longer used.

## [2.6.0] — 2026-12-08

### Added

- Linux Desktop support (`desktopMain` in `composeApp`) reusing the Compose Multiplatform UI, SML engine, folder browser, and M3U8 playlist codec alongside a new `vlcj` (`libvlc`) audio backend (`VlcAudioPlayer`).
- Linux SQLite Storage v2 (`DesktopSqliteStore` with WAL + FTS5 via `sqlite-jdbc`), XDG Base Directory layout, `.nomedia`/hidden/symlink-safe library scanning (`LinuxSongRepository`), and debounced `WatchService` folder watching (`LinuxFolderWatcher`).
- Linux system integration: MPRIS2 + single-instance D-Bus (`LinuxMprisService`), portal-backed file/folder pickers (`LinuxFilePickers`), keyboard shortcuts (`Space`, `Ctrl+Left/Right`, `Esc`), crash logging to `$XDG_STATE_HOME/voidplayer/crash.log`, `.desktop` entry, and `.github/workflows/linux.yml` CI.
- Shared `jvmShared` source set for `LrclibApi`, `GitHubReleaseChecker`, and `JaudioTaggerCodec` across Android and Linux.

### Changed

- Upgraded to Gradle `9.9.0`, AGP `9.1.1`, Kotlin `2.5.0`, Compose Multiplatform `1.13.0`, and `compileSdk = 37`, splitting `:androidApp` (`com.android.application`) from `:composeApp` (`com.android.kotlin.multiplatform.library`) and updating the F-Droid `subdir: androidApp` guide.
- Note: Like Windows (`LibVLCSharp`), Linux `libvlc` 3 playback does not provide true gapless transitions between tracks.

## [2.5.1] — 2026-12-08

### Fixed

- Rebuilt Android Equalizer, BassBoost, and DynamicsProcessing audio effects when ExoPlayer switches audio sessions, preventing silent DSP loss on output changes.
- Logged unreadable Android lyrics cache errors and skipped falling through to LRCLIB so locked cache files are not overwritten.
- Flushed debounced Windows library snapshots synchronously on app exit (`LibraryService.Flush()`) and logged previously swallowed library and player exceptions to the crash log.
- Disambiguated duplicate filenames during M3U/M3U8 playlist import using up to two trailing parent folders, preferring case-sensitive filename matches before case-insensitive ones on both Android and Windows.

## [2.5.0-pre] — 2026-11-28

### Added

- Read-only ReplayGain (`Off`, `Track`, `Album`) tag parsing for `REPLAYGAIN_TRACK_GAIN` and `REPLAYGAIN_ALBUM_GAIN` with playback volume scaling on Android (`jaudiotagger`) and Windows (`TagLibSharp`).
- Opt-in Auto-vibe EQ that matches track mood categories to equalizer presets on track transitions.
- Android tag editor album cover picker (`PickVisualMedia`) with preview and revert controls.
- Folder Browser view on Android (`Folders` Library filter with breadcrumb navigation) and Windows (`Folders` sidebar tree), supporting Play, Shuffle, Add to Queue, and Create Playlist.
- SQLite Storage v2 (`VoidDatabaseHelper` with FTS4 on Android; `SqliteLibraryStore` via `Microsoft.Data.Sqlite` with FTS5 on Windows) with one-time migration from v2.4 SharedPreferences and JSON stores.
- Windows Classic obsidian appearance theme option alongside Graphite in Settings.
- Accessibility audit checklist (`docs/ACCESSIBILITY.md`), screen-reader improvements (48 dp lyric search targets, polite live-region announcements, WinUI automation labels), and localization resource scaffolds (`composeResources/values/strings.xml`, `desktop-winui/Strings/en-US/Resources.resw`).
- 20,000-track benchmark fixtures and expanded unit tests across domain, storage, folder tree, and DSP modules.

### Changed

- Library and UI performance pass: application-scoped `LibraryStore` with O(1) ID updates on Android, batched `BulkObservableCollection` updates and async startup loading on Windows, artwork miss sentinels, 128 px thumbnail downsampling, and isolated SeekBar/LiveWaveform recomposition scopes.
- Renamed "Audio Normalization" / "Dynamic Audio Leveling & Normalization" to "Dynamic compressor" on both platforms.
- Updated stable AndroidX and WinUI SDK dependencies while keeping AGP `8.13.2`, Kotlin `2.3.21`, Compose Multiplatform `1.11.1`, and Media3 `1.11.1` for reproducible F-Droid builds.

### Fixed

- Android playback queue favorite sync, lyrics cache invalidation after tag edits, and paused waveform animation overhead.
- Windows sleep-timer fade multiplier decoupling, page navigation event listener cleanup, and library collection churn.
- Android `lintRelease` MediaStore API-30 guard and ExoPlayer `@OptIn(UnstableApi)` compliance.
- Security hardening: HTTPS and host allowlist validation for update downloads, 512 KiB/1 MiB response size caps on update and lyrics requests, Android backup exclusions for local databases and metadata, `MediaSession` caller validation in `PlaybackService`, FTS5 query sanitization, and bounded atomic artwork caching on Windows.

## [2.4.0] — 2026-11-08

### Added

- Android F-Droid and full product flavors, plus CI workflows for Android and Windows builds.
- Optional online lyrics on Android and Windows. Network lyrics are off by default; F-Droid update messaging leaves updates to the F-Droid client.
- Secure content-URI artwork delivery for Android lock-screen and notification metadata, with bounded artwork caching.
- Custom equalizer preset management on Android and Windows, including save, rename, delete, and JSON import/export.
- Audio tag editing on Windows and Android. Both support title, artist, album, year, genre, track, BPM, and key; Windows also replaces the cover and Android also edits lyrics. Android MediaStore writes request runtime consent.
- SLM v2 scoring on Android/common Kotlin and Windows, with Camelot key parsing, harmonic and half/double-tempo-aware scoring, time-of-day energy targets, and persisted listening preference history.
- Windows media transport controls, audio-file activation, and local crash-log viewing.
- Android queue controls to add, remove, and reorder tracks.
- M3U/M3U8 playlist import and export on Android and Windows, with UTF-8 support and matching against the current library.
- Android cached SAF/MediaStore audio tags and BPM/key extraction for the library.
- Shared Kotlin/C# SLM fixtures covering key conversion, scoring, bias, and radio deduplication.
- Paused queue and position restoration after the music library loads on Android and Windows.
- Accent-insensitive debounced library search on both platforms.
- Internal v2.4 codebase audit and implementation tracking.

### Changed

- SLM v2.1 on Android and Windows: wider key-tag support (note names with major/minor, Open Key), a stricter harmonic and tempo score, whole-word mood matching, and a texture term in the flow score. Radio picks avoid tempo jumps over 25 BPM and only vary among near-equal candidates.
- Android Graphite theme matching Windows, with Settings → Appearance to switch back to the Classic (2.3) theme at any time.
- Windows interface redesign: neutral graphite theme with one accent, search in the navigation pane, a segmented Songs filter, a quieter player bar with inline volume, and no glow effects. The album-art accent is kept readable against the background.

- Android Compose Multiplatform dependencies are pinned to a version compatible with the project's Android Gradle Plugin and API level.
- Android release builds use R8 minification, resource shrinking, and release lint checks.
- The F-Droid and GitHub builds keep the package `com.tushar.voidplayer`; only the Play (`full`) flavor uses `com.orbitwork.VoidPlayer`. CI builds the F-Droid release and verifies its package, tag, and changelog.
- Android playlists use JSON storage, with migration from the legacy delimiter format.
- Android SAF file identifiers use negative 64-bit SHA-256-derived IDs, with migration for existing favorites, playlists, and cached lyrics.
- Android SAF folder enumeration uses `DocumentsContract` child-document queries; queried names and modification times are carried through the scan.
- Android UI identifies SLM feature values as metadata-based estimates, not waveform analysis.
- Release and privacy metadata now describe v2.4.0 preparation and optional online requests.

### Fixed

- Favorite changes, lazily loaded artwork, and refined song metadata now propagate through observable state.
- Android sleep-timer actions run on the player-safe thread, and manual track skips no longer trigger natural-end behavior.
- Android playback queues follow the visible library list when starting a track.
- Android equalizer band levels and presets persist across restarts.
- Granting Android library permission reloads the library without requiring an app restart.
- Android artwork loading is downsampled and cached; notification artwork uses readable content URIs instead of private `file://` paths.
- Android seeking before media preparation is guarded, and lyrics timestamp parsing and online search matching are more robust.
- Windows library rescans preserve favorites and stable track metadata; playback advances past missing or corrupt files with a failure limit.
- Windows equalizer resources are reused and disposed correctly; shuffle uses a random order.
- Windows library scans skip unchanged files, tolerate inaccessible directories, and serialize scan requests.
- Windows library persistence is debounced and written atomically.
- Android tag reading and editing work for MediaStore (default library) songs. Before this fix the missing file extension made every read and write fail.
- Saving tags on Android no longer erases the existing year, track number, and embedded lyrics. The editor reads the file's current tags before it allows saving.
- Removing a migrated SAF track from favorites now persists across library reloads.
- Android listening statistics count skips and completions for the track that actually played.
- Removing the playing song from the Android queue updates the current track; "Play next" on the playing song no longer interrupts it.
- LRC `[offset:]` tags are applied in the documented direction on both platforms, and Windows keeps empty timestamped lines as instrumental gaps.
- Android M3U export keeps dots in playlist names, and import uses the real file name and matches percent-encoded SAF names and "Artist - Title" entries.

### Validation completed during preparation

- Android F-Droid debug unit tests pass (54 tests); F-Droid and full minified Release APKs assemble with release lint enabled.
- Windows Release build succeeds with no warnings; 32 desktop unit tests pass.
- The reproducible clean-build APK hash comparison has not been repeated after the latest changes.

### Still pending before a full 2.4.x scope is complete

- Physical-device checks for Android permissions, lock-screen artwork, sleep timer, tag-write consent, and long-running radio behavior.
- Manual Windows checks for media keys, Explorer file activation, favorites after rescan, and playback resume.
- ReplayGain, auto-vibe EQ, accessibility audit/fixes, localization scaffold, folder view, visualizer, and Android Auto.
- Physical-device and interactive desktop acceptance, including Android permission and artwork behavior, tag-write consent, sleep timers, queue restoration, Windows media keys/file activation, and clean-build reproducibility.

## [2.3.0]

Convergence & SML Audio Intelligence release for Android 16 and Windows WinUI 3 Desktop.
