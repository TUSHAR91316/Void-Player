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
[![Kotlin](https://img.shields.io/badge/Kotlin-2.5-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Compose Multiplatform](https://img.shields.io/badge/Compose_Multiplatform-1.13-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](https://www.jetbrains.com/lp/compose-multiplatform/)
[![License: MIT](https://img.shields.io/badge/License-MIT-green?style=flat-square)](./LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0+-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Windows](https://img.shields.io/badge/Windows-10%2F11-0078D4?style=flat-square&logo=windows&logoColor=white)](https://www.microsoft.com/store/productId/9PCPXRSJ02RS?ocid=libraryshare)
[![Linux](https://img.shields.io/badge/Linux-Desktop_(v2.6)-FCC624?style=flat-square&logo=linux&logoColor=black)](https://github.com/TUSHAR91316/Void-Player/blob/v2/ROADMAP.md)

**An offline, open-source music player for Android, Windows, and Linux built with Kotlin Multiplatform, Compose Multiplatform, and WinUI 3.**

MIT Licensed · No Ads · No Trackers · No Telemetry · Runs Offline

[Get it on F-Droid](https://f-droid.org/en/packages/com.tushar.voidplayer/) &nbsp;·&nbsp; [Microsoft Store](https://www.microsoft.com/store/productId/9PCPXRSJ02RS?ocid=libraryshare) &nbsp;·&nbsp; [GitHub Releases (APK & MSI)](https://github.com/TUSHAR91316/Void-Player/releases/latest)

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

### Library, Folders, and Playlists

- **Library**: Browse all tracks, Favorites, or hierarchical **Folders** with debounced search (title, artist, album), sorting (`Title`, `Artist`, `Duration`), folder Play/Shuffle/Queue/Playlist actions, and SAF / native folder picking.
- **Playlists**: Create and edit playlists backed by SQLite, with UTF-8 `.m3u` / `.m3u8` import and export (disambiguating duplicate filenames by parent folder).
- **Mini-Player & Back Navigation**: A persistent mini-player pill shows the active track and progress above the navigation bar. `PlatformBackHandler` dismisses dialogs, clears search, and steps back through tabs before exiting.

### Now Playing

- Background gradient sampled from album artwork.
- Swipe left or right on the cover to skip tracks; swipe down or press Back to minimize.
- Interactive drawer panels for full-size **Cover**, synchronized **Lyrics** (LRC with `[offset:]`, auto-scroll, tap-to-seek, and accessibility live regions), editable **Queue**, **Tag & Cover Editor** (ID3/FLAC/Vorbis tags + album art picker), and **Controls** (0.5x–2.0x speed and sleep timer with 20 s fade-out).

### Offline Audio Intelligence (SML v2.1)

Void Player runs a local Small Machine Learning (SML) scoring engine on your device with no network calls or remote weights:

- Classifies tracks across 12+ mood/genre centroids using tags, BPM, duration, and acoustic energy ($0.08 \dots 0.98$) normalized via temperature-scaled softmax ($T = 12.0$).
- **Harmonic DJ Smart Flow**: Sequences upcoming tracks using mood continuity, energy delta, and Camelot-key + half/double-tempo-aware flow scoring:
  $$\text{FlowScore}(A, B) = \text{MoodContinuity}(A, B) \times 0.45 + (1 - \Delta\text{Energy} \times 1.5) \times 0.35 + \left(1 - \frac{\Delta\text{BPM}}{60}\right) \times 0.20$$
- **AI Insights & Collections**: Summarizes listening personas, vibe breakdowns, average energy, and recommended EQ curves from local stats.

### Audio Engine & DSP

- **Equalizer & Dynamics**: Android `Equalizer`, `BassBoost` (0–1000), and `DynamicsProcessing` (**Dynamic compressor**); Windows LibVLC 5-band equalizer and **Dynamic compressor**; Linux `vlcj` 5-to-10-band mapped equalizer. Supports custom presets with save, rename, delete, and JSON import/export.
- **ReplayGain & Auto-vibe EQ**: Read-only `REPLAYGAIN_TRACK_GAIN` / `REPLAYGAIN_ALBUM_GAIN` volume scaling (`Off`, `Track`, `Album`) and opt-in Auto-vibe EQ matched to track mood categories.
- **Codec Inspector**: Reads measured sample rate, bit depth, bitrate, and container format from `MediaExtractor`, `jaudiotagger`, and `TagLibSharp`.
- **Lyrics**: Loads sibling `.lrc` files and embedded `USLT` / `LYRICS` tags offline, with an opt-in LRCLIB lookup (off by default) cached to `lyrics_cache/`.
- **Listen Together (v2.8)**: Play the same song in sync across devices on the same Wi-Fi using ephemeral ECDH P-256 + 6-digit numeric comparison pairing, AES-256-GCM encrypted LAN file transfer, and NTP-style monotonic clock synchronization with a ±2% rate nudge loop.

### Desktop Platforms

- **Windows (WinUI 3)**: Native .NET 10 / Windows App SDK 2.7 desktop app (`desktop-winui`) with Mica backdrops, collapsible navigation rail, media keys / Windows media flyout, file activation, Graphite & Classic themes, and SQLite storage (`voidplayer_v2.db`). Available on the Microsoft Store and as a self-contained x64 `.msi` installer on GitHub Releases.
- **Linux (v2.6 on `v2`)**: Compose Multiplatform Desktop (`desktopMain`) using `vlcj` (`libvlc`) on a single-thread player dispatcher, `jaudiotagger`, SQLite (`sqlite-jdbc`), XDG Base Directory paths, keyboard shortcuts, and MPRIS2 + single-instance D-Bus integration.

---

## Technology Stack

| Layer | Android | Windows Desktop | Linux Desktop (v2.6) |
|---|---|---|---|
| Language | Kotlin 2.5 | C# / .NET 10 | Kotlin 2.5 (JVM 21) |
| UI Framework | Compose Multiplatform 1.13 (M3) | WinUI 3 / Windows App SDK 2.7 | Compose Multiplatform 1.13 (M3) |
| Audio Engine | Media3 / ExoPlayer 1.11 | LibVLCSharp.WinUI 3.10 | vlcj 4.8 (`libvlc`) |
| DSP & ReplayGain | Android AudioFX + ReplayGain | LibVLC EQ/Compressor + ReplayGain | LibVLC 10-band EQ + ReplayGain |
| Storage | SQLite (`VoidDatabaseHelper`) | SQLite (`Microsoft.Data.Sqlite`) | SQLite (`sqlite-jdbc`) |
| Metadata | `MediaMetadataRetriever` / `jaudiotagger` | `TagLibSharp` | `jaudiotagger` |
| System Controls | Media3 `MediaSession` | Windows SMTC | MPRIS2 over D-Bus (`dbus-java`) |
| Target OS | Android 16+ (SDK 37) | Windows 11 (SDK 10.0.26100.0) | Linux desktop |
| Packaging | F-Droid APK, Release APK, Play AAB | Microsoft Store MSIX, x64 MSI | `.deb` / `AppImage` (planned) |

---

## Installation

### Android
- **F-Droid**: Install [com.tushar.voidplayer](https://f-droid.org/en/packages/com.tushar.voidplayer/).
- **GitHub Releases**: Download `VoidPlayer-<version>-release.apk` from [GitHub Releases](https://github.com/TUSHAR91316/Void-Player/releases/latest).

### Windows
- **Microsoft Store**: Install [Void Player](https://www.microsoft.com/store/productId/9PCPXRSJ02RS?ocid=libraryshare) (Store ID `9PCPXRSJ02RS`).
- **MSI Installer**: Download `VoidPlayer-<version>.msi` from [GitHub Releases](https://github.com/TUSHAR91316/Void-Player/releases/latest) (self-contained x64; no separate .NET or Windows App SDK runtime required).

---

## Building from Source

Prerequisites:
- **Android / Linux**: JDK 21, Android SDK API 36 (for Android), `libvlc-dev` + `vlc-plugin-base` (for Linux runtime).
- **Windows**: .NET 10 SDK and Windows 11 SDK (`10.0.26100.0`); WiX Toolset v4 (`wix`) to build the `.msi`.

```bash
git clone -b v2 https://github.com/TUSHAR91316/Void-Player.git
cd Void-Player

# Android: unit tests, release lint, and release APK
./gradlew :composeApp:testAndroidHostTest :androidApp:lintRelease :androidApp:assembleRelease

# Linux Desktop: unit tests (and .deb packaging on Linux)
./gradlew :composeApp:desktopTest

# Windows: domain unit tests and Release x64 build
dotnet test desktop-winui.Tests/VoidPlayer.WinUI.Tests.csproj -c Release
dotnet build desktop-winui/VoidPlayer.WinUI.csproj -c Release -p:Platform=x64
```

---

## Repository Structure

```
Void-Player/
├── composeApp/
│   └── src/
│       ├── commonMain/        # Shared Compose UI, AudioPlayer contract, LibraryStore, SML, M3U, DSP
│       ├── jvmShared/         # Shared JVM HTTP (LRCLIB, GitHub release check) & jaudiotagger codec
│       ├── androidMain/       # Media3 ExoPlayer, MediaSession, AudioFX, VoidDatabaseHelper, SAF
│       ├── desktopMain/       # Linux Compose Desktop, VlcAudioPlayer, SQLite, MPRIS2, XDG
│       ├── commonTest/        # Cross-platform Kotlin domain & benchmark tests
│       └── desktopTest/       # Linux VlcAudioPlayer & SQLite/repository tests
├── desktop-winui/             # Native WinUI 3 Desktop App (.NET 10 / Windows App SDK)
├── desktop-winui.Tests/       # xUnit domain, SQLite, M3U, and benchmark test suite
├── docs/                      # Accessibility checklist and F-Droid release notes
└── test-fixtures/             # Shared SML v2 fixtures and 20k-track benchmark generator
```

---

## Privacy

- All scanning, playback, tag editing, and SML scoring run locally on your device.
- No ads, analytics SDKs, crash telemetry, or user accounts.
- Online LRCLIB lyrics lookups are off by default; when enabled and triggered, only track metadata is sent.

---

## Contributing & License

See [CONTRIBUTING.md](./CONTRIBUTING.md), [CODE_OF_CONDUCT.md](./CODE_OF_CONDUCT.md), and [SECURITY.md](./SECURITY.md).  
Licensed under the MIT License ([LICENSE](./LICENSE)).
