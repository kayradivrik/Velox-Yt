<p align="center">
  <img src="media-engine/assets/velox_logo.png" alt="VELOX Studio" width="112" />
</p>

<h1 align="center">VELOX Studio</h1>

<p align="center">
  <strong>Cross-Platform Native Media Engine &amp; Personal Music Studio</strong><br/>
  Native <strong>C++20 Desktop</strong> (Windows &amp; Linux) &amp; Native <strong>Kotlin / Compose / Media3 Android App</strong>.<br/>
  Zero external downloader wrappers — no <code>yt-dlp</code>, no <code>youtube-dl</code>, no subprocesses.
</p>

<p align="center">
  <a href="https://github.com/kayradivrik/Velox-Yt/releases/latest"><img src="https://img.shields.io/badge/release-v2.9.1-dc2626?style=flat-square" alt="Release v2.9.1" /></a>
  <a href="https://github.com/kayradivrik/Velox-Yt/actions/workflows/release.yml"><img src="https://img.shields.io/github/actions/workflow/status/kayradivrik/Velox-Yt/release.yml?style=flat-square&label=CI%20%28Win%20%7C%20Linux%20%7C%20Android%29" alt="CI Status" /></a>
  <img src="https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose%20%2B%20Media3-16a34a?style=flat-square" alt="Android" />
  <img src="https://img.shields.io/badge/Desktop-C%2B%2B20%20%2B%20DX11%20%2B%20ImGui-18181b?style=flat-square" alt="C++20" />
  <img src="https://img.shields.io/badge/tests-2%2C645%2B%20assertions-16a34a?style=flat-square" alt="Tests Passing" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-52525b?style=flat-square" alt="MIT License" /></a>
</p>

---

## Direct Downloads (`v2.9.1`)

| Platform | Package | Highlights | Download |
|---|---|---|---|
| **Android 8.0+ (SDK 26–35)** | `VELOX-v2.9.1-android.apk` | Music Player, Synced Lyrics, 5-Band EQ, 4×1 Widget, Crossfade, 1080p/4K Muxer, In-App Updater | [**Download APK**](https://github.com/kayradivrik/Velox-Yt/releases/download/v2.9.1/VELOX-v2.9.1-android.apk) |
| **Windows x64 (Installer)** | `VELOX-Setup-v2.9.1-win64.exe` | Inno Setup installer with Start Menu, Desktop shortcut, PATH & SHA-256 Self-Updater | [**Download Setup (.exe)**](https://github.com/kayradivrik/Velox-Yt/releases/download/v2.9.1/VELOX-Setup-v2.9.1-win64.exe) |
| **Windows x64 (Portable)** | `VELOX-v2.9.1-win64-portable.zip` | Zero-install portable bundle (`velox_gui.exe` + `velox.exe`) | [**Download Portable (.zip)**](https://github.com/kayradivrik/Velox-Yt/releases/download/v2.9.1/VELOX-v2.9.1-win64-portable.zip) |
| **Linux x64 (CLI)** | `VELOX-v2.9.1-linux-x64.tar.gz` | Native C++20 CLI binary (`velox`) with HTTP/2, QuickJS-ng & FFmpeg | [**Download Tarball (.tar.gz)**](https://github.com/kayradivrik/Velox-Yt/releases/download/v2.9.1/VELOX-v2.9.1-linux-x64.tar.gz) |

> [!IMPORTANT]
> **Legal & Ethical Use Disclaimer:** VELOX Studio is an independent, open-source educational and personal-archiving project. It is **not** affiliated with, endorsed by, or associated with Google LLC or YouTube. VELOX explicitly rejects DRM-protected streams and never decrypts browser cookie databases. Users are solely responsible for ensuring they have the legal right or permission to access or archive any media and for complying with applicable copyright laws and platform Terms of Service.

---

## Visual Showcase

<p align="center">
  <img src="media-engine/assets/screenshot_studio_obsidian.png" alt="VELOX Studio Desktop — Obsidian Theme" width="92%" />
</p>

<table>
  <tr>
    <td width="50%" align="center">
      <img src="media-engine/assets/screenshot_studio_crimson.png" alt="VELOX Studio Desktop — Crimson Theme" width="100%" /><br/>
      <sub><strong>Crimson (Red Noir)</strong></sub>
    </td>
    <td width="50%" align="center">
      <img src="media-engine/assets/screenshot_studio_alabaster.png" alt="VELOX Studio Desktop — Alabaster Light Theme" width="100%" /><br/>
      <sub><strong>Alabaster (Light)</strong></sub>
    </td>
  </tr>
</table>

---

## VELOX Android (`android/` — Personal Music Studio + Downloader)

Built from scratch in **Kotlin + Jetpack Compose + Material 3 + AndroidX Media3 (ExoPlayer)** with zero third-party downloader wrappers — designed as a clean, private, ad-free everyday music studio:

- **Editorial Discover & Live Search (No URL Pasting Required):**
  - Time-aware greeting, **Hero Spotlight Card**, **Recently Played** album shelf, **1-Tap Mood & Genre Radio** (`For You`, `Top Hits`, `Hip-Hop`, `Chill & Lo-Fi`, `Workout`, `Rock`, `Phonk`, `Acoustic`, `90s & 2000s`), and personalized YouTube Radio recommendations (`/youtubei/v1/next`).
  - Dedicated **Search** tab with ~50ms live YouTube autocomplete suggestions, recent search chips, 2-column genre browse grid, and full **YouTube Playlist (`PL...` / `RD...`) Import & Batch Download**.
- **Flagship Full-Screen Player & Synced Lyrics:**
  - Full-bleed seamless blurred cover backdrop, edge-to-edge cropped artwork, custom 3dp `VeloxSeekBar`, translucent pill actions, and minimalist `UP NEXT · LYRICS · SIMILAR` dock.
  - **Fail-Safe Synced Karaoke Lyrics:** Auto-scrolling timed lyrics (tap any line to seek) with offline disk cache — strictly non-blocking so network errors never affect playback.
  - **Autoplay Radio**, **Crossfade (Off / 3s / 5s / 8s)**, **Playback Speed (0.75x–2.0x)**, **Sleep Timer**, and screen-off background playback with lock-screen artwork & Bluetooth controls.
- **Native Audio FX, Home Widget & VELOX Wrapped:**
  - **5-Band Equalizer + Bass Boost:** Native Android `Equalizer` & `BassBoost` DSP bound directly to ExoPlayer's `audioSessionId` (`Flat`, `Bass Boost`, `Rock`, `Pop`, `Vocal`, `Custom`).
  - **4×1 Android Home Screen Widget:** Cover art + Previous / Play-Pause / Next controls right on your launcher (downsampled `160×160 RGB_565` bitmaps for zero Binder crashes).
  - **VELOX Wrapped:** 100% local listening telemetry — real listening time, total plays, top 5 artists, and top 10 most-played songs.
- **Smart Offline Sync, Resilience & In-App Self-Updater:**
  - **Wi-Fi Auto-Download Liked:** Silently saves liked songs offline when on unmetered Wi-Fi + **Single-File JSON Backup & Idempotent Restore** via Storage Access Framework.
  - **Zero-Corruption Media Pipeline:** `.part` staging → native `MediaExtractor` integrity validation → atomic move → separated `MediaTagger` (tag failures preserve the file as `untagged`), `fd.sync()` + `.bak` JSON recovery, `missing`-track auto-skip, live in-app **Diagnostics Log Panel**, and **In-App 1-Tap APK Updater** via `FileProvider`.
  - **Android Share Sheet (`Share → VELOX`)** + hardware-speed native `MediaMuxer` 1080p/4K MP4 muxing exporting directly to `Music/VELOX` and `Movies/VELOX`.

---

## VELOX Desktop (`media-engine/` — Native C++20 Engine & DX11 Studio)

Compiled natively in **C++20** with DirectX 11 + Dear ImGui (~78 MB idle RAM, ~0.1% idle CPU via smart idle pacing, zero external C++ runtime DLL dependencies):

- **3-Layer Evergreen Self-Healing Engine:** Shares the remote hot-patchable [`clients.json`](clients.json) profile catalog (24h local cache + emergency refresh), live `INNERTUBE_CLIENT_VERSION` discovery (`TVHTML5` + Watch Page `QuickJS-ng` `base.js`), and automatic `.m3u8` HLS fallback.
- **Segmented HTTP/2 Downloader:** Bounded `std::jthread` HTTP Range pool (8–10 MB adaptive chunks, 150ms+ pacing, automatic HTTP 403/410 URL refresh from exact byte offset), atomic `.velox.part` + `.velox.meta` resume, `TokenBucketLimiter` bandwidth cap, disk-space & duplicate guards, filename templates, and native HLS (`.m3u8`) / DASH (`.mpd`) segment downloading.
- **Lossless Remuxing & Audio Mastering:** Direct FFmpeg `libavformat` / `libavcodec` / `libswresample` RAII wrappers for 4K/1080p MP4/MKV/WebM remuxing (`+faststart`), embedded cover art (`attached_pic`), chapters, WebVTT/SRT auto-subtitles, and MP3 320 kbps / FLAC / Opus transcoding.
- **Studio GUI (`velox_gui.exe`):** 4 themes (*Obsidian*, *Alabaster*, *Graphite*, *Crimson*) + Custom Accent RGB picker + live UI Scale (`85%–135%`), wallpaper & 3-layer glass opacity, Command Palette (`Ctrl+K`), Batch Import (`Ctrl+B` / `.txt` drop), Night Mode (Sound / Sleep / Shutdown), Windows Startup (`--minimized` tray), Crash Minidump + Diagnostics Export, SHA-256 Verified Self-Updater, and **8-language i18n** (`en`, `tr`, `de`, `es`, `fr`, `pt`, `it`, `ru`).

---

## Shared Evergreen Architecture

```mermaid
flowchart LR
    Catalog["clients.json (Remote Hot-Patch Catalog)"]
    Catalog -->|"24h Atomic Cache + Self-Heal"| Desktop["VELOX Desktop (C++20 / libcurl+nghttp2 / QuickJS-ng / FFmpeg)"]
    Catalog -->|"24h Atomic Cache + Self-Heal"| Android["VELOX Android (Kotlin / OkHttp HTTP/2 / Media3 / MediaMuxer)"]
    Desktop --> WinLinux["Windows DX11 Studio + CLI & Linux CLI"]
    Android --> MobileOut["Offline Music Studio + Synced Lyrics + EQ + 4x1 Widget + 4K MP4"]
```

### Repository Structure

```text
Velox-Yt/
├── clients.json                     # Shared evergreen InnerTube client catalog (Desktop + Android)
├── .github/workflows/release.yml    # Automated 4-job CI/CD (Windows x64, Linux x64, Android APK, Release)
├── media-engine/                    # Native C++20 Desktop Engine, DirectX 11 GUI, CLI & Catch2 tests
│   ├── include/core/                # http_client, extractor, decipher, downloader, muxer, config, updater
│   ├── src/gui/                     # DirectX 11 + Dear ImGui Studio workspace & tray integration
│   ├── tests/                       # Catch2 v3 + CTest suite (2,645+ assertions)
│   └── installer/                   # Inno Setup 6 Windows installer script
└── android/                         # Native Kotlin + Jetpack Compose + Media3 Android App
    └── app/src/
        ├── main/java/com/velox/studio/
        │   ├── core/                # YouTubeEngine, MediaDownloadEngine, MediaValidator, MediaTagger, LyricsEngine, VeloxLog
        │   ├── data/                # Models, LibraryStore (atomic JSON + backup/stats), AtomicFiles
        │   ├── player/              # VeloxPlaybackService, PlayerController (Crossfade/Radio), VeloxAudioEffects
        │   ├── widget/              # VeloxWidgetProvider (4x1 Home Screen Widget)
        │   └── ui/                  # HomeScreen, SearchScreen, LibraryScreen, VeloxRootScreen, EqualizerSheet, StatsSheet, VeloxSplashOverlay
        └── test/                    # JUnit resilience, 20-track batch, discovery, lyrics, stats & DSP tests
```

---

## Build & Test From Source

### Desktop (Windows MinGW-w64 / MSVC & Linux)

```powershell
cmake -S media-engine -B media-engine/build -G Ninja -DCMAKE_BUILD_TYPE=Release -DVELOX_BUILD_TESTS=ON
cmake --build media-engine/build --target velox_gui media_engine velox_tests -j 4
ctest --test-dir media-engine/build --output-on-failure
```

### Android APK (JDK 17 + Gradle 8.9)

```bash
cd android
gradle testReleaseUnitTest assembleRelease --no-daemon
# Output: android/app/build/outputs/apk/release/app-release.apk
```

### CLI Quick Usage (`velox`)

```powershell
# Recommended 1080p MP4 with embedded cover art, chapters & metadata:
velox "https://example.com/video-url"

# Best quality (up to 4K/2160p) with 10 MB/s bandwidth cap & English subtitles:
velox "https://example.com/video-url" -q best -r 10M --sub-lang en

# Lossless FLAC or 320 kbps MP3 audio extraction with cover art:
velox "https://example.com/video-url" -q audio --audio-format flac
velox "https://example.com/video-url" -q audio --audio-format mp3

# Native HLS (.m3u8) / DASH (.mpd) parallel segment download:
velox "https://example.com/stream/master.m3u8" -q 1080p -t 8
```

---

## Automated Quality Verification

Every push and release tag automatically runs across GitHub Actions:
- **Windows x64:** CMake + Ninja Release build + Catch2/CTest suite + Inno Setup 6 `.exe` + Portable `.zip` + `SHA256SUMS.txt`.
- **Linux x64:** Native GCC C++20 build + CTest suite + `.tar.gz` + `SHA256SUMS-linux.txt`.
- **Android APK:** JUnit unit & resilience suite (`YouTubeEngineTest`, `PipelineResilienceTest` 20-track batch simulation, `DiscoveryAndPlaylistTest`, `VipFeaturesAndStabilityTest`, `LyricsEngineTest`) + R8 minified release `.apk` + `SHA256SUMS-android.txt`.

---

## Support & Contact

- **Developer Email:** [projects.kayra@gmail.com](mailto:projects.kayra@gmail.com)
- **Bug Reports & Feature Requests:** [GitHub Issues](https://github.com/kayradivrik/Velox-Yt/issues) or tap **Report to Developer** directly inside the Android app to send pre-filled diagnostic logs.

---

## License

Licensed under the [MIT License](LICENSE). See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for third-party attributions including FFmpeg (LGPL v2.1+), QuickJS-ng, libcurl, nghttp2, OkHttp, and AndroidX Media3.
