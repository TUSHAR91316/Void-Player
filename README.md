# Void Player

<div align="center">

<a href="https://f-droid.org/en/packages/com.tushar.voidplayer/">
  <img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" alt="Get it on F-Droid" height="65">
</a>
&nbsp;&nbsp;
<a href="https://www.microsoft.com/store/productId/9PCPXRSJ02RS?ocid=libraryshare">
  <img src="https://get.microsoft.com/images/en-us%20dark.svg" alt="Get it from Microsoft Store" height="65">
</a>

<br/><br/>

[![F-Droid](https://img.shields.io/badge/F--Droid-Available-3DDC84?style=flat-square&logo=fdroid&logoColor=white)](https://f-droid.org/en/packages/com.tushar.voidplayer/)
[![Microsoft Store](https://img.shields.io/badge/Microsoft_Store-Void_Player-0078D4?style=flat-square&logo=windows11&logoColor=white)](https://www.microsoft.com/store/productId/9PCPXRSJ02RS?ocid=libraryshare)
[![GitHub Release](https://img.shields.io/github/v/release/TUSHAR91316/Void-Player?style=flat-square&logo=github)](https://github.com/TUSHAR91316/Void-Player/releases/latest)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.3-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Compose Multiplatform](https://img.shields.io/badge/Compose_Multiplatform-1.11-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](https://www.jetbrains.com/lp/compose-multiplatform/)
[![License: MIT](https://img.shields.io/badge/License-MIT-green?style=flat-square)](./LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0+-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Windows](https://img.shields.io/badge/Windows-10%2F11-0078D4?style=flat-square&logo=windows&logoColor=white)](https://www.microsoft.com/store/productId/9PCPXRSJ02RS?ocid=libraryshare)

**A modern, high-fidelity, privacy-first local music player built with Kotlin Multiplatform and Compose Multiplatform.**

100% Free and Open Source (FOSS) — Zero Ads — Zero Trackers — Zero Telemetry — 100% Offline

[Get it on F-Droid](https://f-droid.org/en/packages/com.tushar.voidplayer/) &nbsp;·&nbsp; [Microsoft Store](https://www.microsoft.com/store/productId/9PCPXRSJ02RS?ocid=libraryshare) &nbsp;·&nbsp; [Download APK (GitHub Releases)](https://github.com/TUSHAR91316/Void-Player/releases/latest)

</div>


---

## Screenshots

<div align="center">

| Now Playing | AI Music Hub | Audio Settings | Library |
|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/now_playing.jpg" width="220" alt="Void Player Now Playing Screen" /> | <img src="docs/screenshots/ai_hub.jpg" width="220" alt="Void Player AI Music Hub Screen" /> | <img src="docs/screenshots/settings.jpg" width="220" alt="Void Player Audio Settings and Equalizer Screen" /> | <img src="docs/screenshots/library.jpg" width="220" alt="Void Player Library Screen" /> |

</div>

---

## Features

### Navigation and Playback Controls

Void Player uses a persistent four-tab bottom navigation bar so that the active tab is always reachable without interrupting playback:

- **Library** — All tracks, Favorites, and hierarchical **Folders** view with search across title, artist, and album, sorting (Title / Artist / Duration), folder Play/Shuffle/Queue/Playlist actions, and SAF folder picker.
- **AI Hub** — Void AI Insights ("My Vibe Wrapped"), AI DJ Smart Flow, and automatic mood-based collections.
- **Playlists** — Create, manage, import/export (M3U/M3U8), and play custom playlists backed by local SQLite storage.
- **Now Playing** — Dedicated full-screen player with dynamic accent gradient, gesture controls, lyrics (`LiveRegion` accessibility support), live editable queue, ID3/FLAC tag & cover editor, and speed controls.

A floating Mini-Player Pill sits above the navigation bar, displaying the current track title, artist, a live progress line, quick play/pause and next-track buttons, and expanding to the full Now Playing screen on tap.

### Now Playing Screen

- Dynamic background gradient extracted from album artwork using the Android Palette API.
- Swipe left or right on the album artwork to skip tracks; swipe down or press the system back button to minimize to the Mini-Player Pill.
- Multi-mode slide-up drawer with four panels:
  - **Cover** — Full-resolution album artwork.
  - **Lyrics** — Real-time synchronized LRC lyrics with active-line accent, smooth auto-scroll, and tap-to-seek.
  - **Queue** — Live upcoming track list with one-tap jump-to-song.
  - **Controls** — Playback speed (0.5x to 2.0x, pitch-corrected) and Gentle Sleep Timer with volume fade-out.

### AI Music Intelligence (Fully Offline SML Engine)

Void Player features an embedded Small Machine Learning (SML) audio intelligence engine running 100% on-device. No internet connection, external APIs, or remote neural weights are utilized—ensuring total privacy and zero latency.

- **Multi-Feature Vector Classification** — Analyzes local tracks using multidimensional feature space modeling:
  - **Genre Semantic Centroids**: Categorizes tracks across 12+ genre vector spaces (Night Vibes & Lo-Fi, High Energy & Workout, Deep Focus & Study, Romance & Heartfelt, Euphoric Pop, Late Night Drive & Synthwave, Acoustic Folk, Heavy Metal, and Extended Masterpieces).
  - **Continuous Acoustic Energy Extraction**: Computes normalized intensity scores ($0.08 \dots 0.98$) combining genre baselines, embedded ID3/FLAC tempo (BPM), and duration curve dynamics.
  - **Softmax Probability Calibration**: Normalizes feature distance scores through temperature-scaled softmax ($T=12.0$), yielding calibrated confidence ratings ($45\% \dots 99\%$) and eliminating unclassified fallback buckets.
- **Harmonic DJ Smart Flow** — Generates seamless, harmonic playlist progressions without jarring tempo or energy spikes by evaluating transition compatibility:
  $$\text{FlowScore}(A, B) = \text{MoodContinuity}(A, B) \times 0.45 + (1 - \Delta\text{Energy} \times 1.5) \times 0.35 + \left(1 - \frac{\Delta\text{BPM}}{60}\right) \times 0.20$$
- **Void AI Insights ("My Vibe Wrapped")** — Aggregates library statistics to calculate your musical persona (such as *The Midnight Wanderer*, *The High-Drive Dynamo*, *The Deep Focus Architect*, or *The Neon Cruiser*), vibe breakdown percentages, library-wide acoustic energy averages, total listening duration, and recommended hardware equalizer presets.
- **Smart Mood Collections** — Automatically organizes your local songs into dynamically clustered collections with custom gradient artwork, confidence indicators, and tailored audio DSP curves.

### Audio Quality & Hardware DSP

- **Hardware Audio DSP & Equalizer** — Native integration with Android `android.media.audiofx.Equalizer`, `BassBoost` (0–1000 strength), `DynamicsProcessing` (**Dynamic compressor**), plus WinUI 3 LibVLC 5-band Equalizer and **Dynamic compressor**; custom preset management (save, rename, delete, JSON import/export).
- **ReplayGain & Auto-vibe EQ** — Read-only `REPLAYGAIN_TRACK_GAIN` / `REPLAYGAIN_ALBUM_GAIN` volume scaling (`Off` / `Track` / `Album`) and opt-in Auto-vibe EQ that switches presets to match each track's SML category.
- **Hi-Res Codec Detection** — Identifies FLAC (24-bit/96kHz lossless), WAV (uncompressed PCM), AAC HD, OGG/Opus, and MP3 (up to 320 kbps) directly from file streams and headers.
- **Codec Inspector** — View real measured bitrates, bit depths, sample rates, channels, and container formats powered by native metadata extractors and TagLib.
- **Dual-Engine Synchronized Lyrics** — Real-time LRC synchronized lyrics engine with `[offset:]` support, auto-scroll, and tap-to-seek:
  - Reads local `.lrc` files or embedded `USLT` / `LYRICS` tags.
  - Optional (off by default) privacy-friendly LRCLIB lookup with local offline cache (`lyrics_cache/`).
- **Gentle Sleep Timer** — Set a custom countdown timer or end-of-song stop; the final 20 seconds gently fade volume to zero before pausing.

### Persistence and Data

- Songs, FTS4/FTS5 search indexes, tag caches, favorites, playlists, and listening statistics are stored locally in SQLite (`VoidPlayer_v2.db` on Android; `voidplayer_v2.db` on Windows) alongside app settings.
- Graphites and Classic (high-contrast obsidian) appearance themes are supported on both Android and Windows.
- 100% offline and private: no cloud syncing, no telemetry, no analytics.

### Back Navigation

A cross-platform `PlatformBackHandler` intercepts system back gestures and keys in strict priority order: dismiss open modal sheets and dialogs, clear active search queries, return to previous navigation tabs, and return to the Library before allowing the app to exit.

### Windows Desktop (Native WinUI 3)

- Native Windows App SDK / WinUI 3 application (`desktop-winui`) with Mica material backdrops and smooth window chrome.
- Spotify-style layout featuring a collapsible left navigation rail, center searchable library with column sorting, and split-pane right drawer for synced lyrics, live queue, and codec specifications.
- Persistent full-width bottom player bar with responsive seek slider, volume control, mute toggle, and track artwork thumbnail.
- TagLibSharp metadata extractor delivering precise codec specs without simulated estimates.
- Distributed via the official Microsoft Store (`Byte-Labs.VoidPlayer`, Store ID: `9PCPXRSJ02RS`).

---

## Technology Stack

| Layer | Android Mobile | Windows Desktop |
|---|---|---|
| Language | Kotlin 2.3 | C# / .NET 10 |
| UI Framework | Compose Multiplatform 1.11 (Material 3) | WinUI 3 / Windows App SDK 2.7 |
| Audio Engine | AndroidX Media3 / ExoPlayer 1.11 | LibVLCSharp.WinUI 3.10 |
| Audio DSP | Android AudioFX (`BassBoost`, `Equalizer`, `DynamicsProcessing`) | LibVLC 5-Band Equalizer & Compressor + ReplayGain |
| AI / ML Engine | Embedded SML Vector Space Engine | Embedded SML Vector Space Engine |
| Storage | SQLite + FTS4 (`VoidDatabaseHelper`) | SQLite + FTS5 (`Microsoft.Data.Sqlite`) |
| Metadata Parser | Android `MediaMetadataRetriever` / `jaudiotagger` | `TagLibSharp` (ID3v2, FLAC, Vorbis) |
| Lyrics Provider | Local `.lrc` / Embedded + Optional LRCLIB | Local `.lrc` + Optional LRCLIB |
| Minimum OS Version | Android 8.0 (API 26) | Windows 10 Build 17763+ / Windows 11 |
| Target OS Version | Android 16 (API 36) | Windows 11 (SDK 10.0.26100.0) |
| Packaging | F-Droid APK, Signed Release APK (GitHub) | Microsoft Store MSIX / Portable WinUI Build |

---

## Installation

### Android

<a href="https://f-droid.org/en/packages/com.tushar.voidplayer/">
  <img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" alt="Get it on F-Droid" height="55">
</a>

- **F-Droid** (recommended): Install from the official F-Droid repository at [com.tushar.voidplayer](https://f-droid.org/en/packages/com.tushar.voidplayer/). No proprietary store, no tracking.
- **Direct APK**: Download the signed release APK from [GitHub Releases](https://github.com/TUSHAR91316/Void-Player/releases/latest) and install manually.

### Windows Desktop

<a href="https://www.microsoft.com/store/productId/9PCPXRSJ02RS?ocid=libraryshare">
  <img src="https://get.microsoft.com/images/en-us%20dark.svg" alt="Get it from Microsoft Store" height="55">
</a>

- **Microsoft Store**: Install directly from the official [Microsoft Store](https://www.microsoft.com/store/productId/9PCPXRSJ02RS?ocid=libraryshare) (Product ID: `9PCPXRSJ02RS`) for automatic silent updates, sandbox security, and verified deployment.

---

## Building from Source

Prerequisites:
- **Android**: JDK 21, Android SDK API 36, Android Studio Ladybug or newer.
- **Windows**: .NET 10 SDK and Windows 11 SDK (`10.0.26100.0`).

```bash
# Clone the v2 branch
git clone -b v2 https://github.com/TUSHAR91316/Void-Player.git
cd Void-Player

# Android — run unit tests, lint, and signed release APK
./gradlew :composeApp:testDebugUnitTest :composeApp:lintRelease :composeApp:assembleRelease

# Windows — run domain unit tests
dotnet test desktop-winui.Tests/VoidPlayer.WinUI.Tests.csproj -c Release

# Windows — build Release binary (x64)
dotnet build desktop-winui/VoidPlayer.WinUI.csproj -c Release -p:Platform=x64
```

---

## Repository Structure

```
Void-Player/
├── composeApp/
│   ├── commonMain/
│   │   ├── App.kt                              # Root Compose container, navigation & folder views
│   │   ├── model/                              # Immutable data models (Song, Playlist, AiCategory)
│   │   ├── player/                             # Common AudioPlayer interface & EQ/DSP state
│   │   ├── data/                               # SongRepository, LibraryStore, LegacyMigrationPlanner
│   │   ├── ui/                                 # NowPlayingScreen, FolderBrowser, SettingsDialog, themes
│   │   └── utils/                              # SML AiEngine, AiCategorizer, AudioDspHelpers,
│   │                                           # FolderTreeBuilder, LibraryIndex, LrcParser, ImageCache
│   └── androidMain/                            # ExoPlayer, MediaSession, AudioFX DSP, VoidDatabaseHelper,
│                                               # AndroidTagEditor, SAF scanner
├── desktop-winui/                              # Native WinUI 3 Desktop App (.NET 10 / Windows App SDK)
│   ├── Views/                                  # SongsPage, AlbumsPage, FoldersPage, AIHubPage,
│   │                                           # NowPlayingPage, SettingsPage
│   ├── ViewModels/                             # MainViewModel (search, themes, playback state)
│   └── Services/                               # AudioPlayerService, LibraryService, SqliteLibraryStore,
│                                               # FolderTree, ReplayGainAndAutoEq, AiEngineService
└── desktop-winui.Tests/                        # xUnit domain & SQLite test suite
```

---

## Privacy

Void Player is designed to operate without any internet connection or server dependency:

- All audio parsing, playback, metadata extraction, and AI categorization runs on the user's device.
- No crash reporters, analytics SDKs, advertising networks, or telemetry are included.
- No user account, registration, or cloud service is required.
- All user data (playlists, favorites, settings, folder history) is stored locally in app-private storage.

---

## Contributing

See [CONTRIBUTING.md](./CONTRIBUTING.md) for development setup, architecture guidelines, commit conventions, and the pull request process.

See [CODE_OF_CONDUCT.md](./CODE_OF_CONDUCT.md) for community standards.

See [SECURITY.md](./SECURITY.md) for the responsible disclosure policy.

---

## License

This project is licensed under the MIT License. See [LICENSE](./LICENSE) for details.
