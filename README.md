<p align="center">
  <img src="media-engine/assets/velox_logo.png" alt="VELOX Studio" width="120" />
</p>

<h1 align="center">VELOX Studio</h1>

<p align="center">
  <strong>Native C++20 Media Extraction, Segmented HTTP/2 Downloader & Lossless Remuxing Engine</strong><br/>
  Zero external downloader wrappers — no <code>yt-dlp</code>, no <code>youtube-dl</code>, no subprocesses.
</p>

<p align="center">
  <a href="https://github.com/kayradivrik/Velox-Yt/releases"><img src="https://img.shields.io/badge/release-v2.3.0-dc2626?style=flat-square" alt="Release v2.3.0" /></a>
  <img src="https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose%20%2B%20Media3-16a34a?style=flat-square" alt="Android APK" />
  <img src="https://img.shields.io/badge/C%2B%2B-20-18181b?style=flat-square" alt="C++20" />
  <img src="https://img.shields.io/badge/UI-DirectX%2011%20%2B%20ImGui-18181b?style=flat-square" alt="DirectX 11 + ImGui" />
  <img src="https://img.shields.io/badge/tests-2%2C444%20assertions-16a34a?style=flat-square" alt="Tests Passing" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-52525b?style=flat-square" alt="MIT License" /></a>
</p>

<p align="center">
  <img src="media-engine/assets/screenshot_studio_obsidian.png" alt="VELOX Studio v2.0 — Obsidian Theme" width="92%" />
</p>

<table>
  <tr>
    <td width="50%" align="center">
      <img src="media-engine/assets/screenshot_studio_crimson.png" alt="VELOX Studio v2.0 — Crimson Red Noir Theme" width="100%" /><br/>
      <sub><strong>Crimson (Red Noir)</strong></sub>
    </td>
    <td width="50%" align="center">
      <img src="media-engine/assets/screenshot_studio_alabaster.png" alt="VELOX Studio v2.0 — Alabaster Light Theme" width="100%" /><br/>
      <sub><strong>Alabaster (Light)</strong></sub>
    </td>
  </tr>
</table>

> [!IMPORTANT]
> **Legal & Ethical Use Disclaimer:** VELOX Studio / VELOX Media Engine is an independent, open-source educational and personal-archiving C++20 software project. It is **not** affiliated with, endorsed by, or associated with Google LLC or YouTube. VELOX explicitly refuses DRM-protected streams (`ErrorCode::DrmProtected`) and never decrypts browser cookie databases. Users are solely responsible for ensuring they have the legal right or permission (e.g., own content, Creative Commons, or public-domain media) to download any content and for complying with applicable copyright laws and platform Terms of Service.

---

## Key Highlights (v2.3.0)

- **VELOX Android App (`android/` — `VELOX-v2.3.0-android.apk`):** Pure native Kotlin + Jetpack Compose + AndroidX Media3 (ExoPlayer) personal music player & video/audio downloader sharing the exact same evergreen [`clients.json`](clients.json) profile engine — screen-off background playback, lock-screen cover art, playlists, liked songs, sleep timer, Android Share Sheet (`Paylaş → VELOX`), native hardware-speed `MediaMuxer` lossless 1080p/4K MP4 muxing, and automatic `Music/VELOX` + `Movies/VELOX` export.

- **3-Layer Evergreen Self-Healing YouTube Engine:** Designed for multi-year longevity without recompilation — combines a remote hot-patchable [`clients.json`](clients.json) profile catalog (24h local cache + automatic emergency refresh on total failure), live `INNERTUBE_CLIENT_VERSION` auto-discovery directly from YouTube (`TVHTML5` + Watch Page `QuickJS-ng` `base.js`), and automatic `.m3u8` HLS zero-fail fallback.

- **Pure Native C++20 Performance:** Compiled natively with DirectX 11 + Dear ImGui (~78 MB RAM at idle, ~0.1% idle CPU via smart idle frame pacing, static MinGW runtime with zero external C++ runtime DLL dependencies).
- **Zero External Downloader Dependencies:** Built from the ground up with `libcurl` + `nghttp2` (HTTP/2 ALPN + Windows Schannel TLS 1.3), `nlohmann/json`, embedded `QuickJS-ng`, and direct FFmpeg `libavformat`/`libavcodec`/`libswresample` RAII wrappers.
- **Resilient Download Engine:**
  - Bounded `std::jthread` HTTP Range worker pool (8–10 MB adaptive chunks, 150 ms+ request pacing, automatic HTTP 403/410 stream URL refresh from exact byte offset).
  - **Zero-Fail HLS Auto-Fallback:** Automatically switches to the session's `.m3u8` HLS manifest if direct MP4 Range encounters a CDN HTTP 403 rejection.
  - **Pre-Flight Safety Guards:** Free disk space verification (`std::filesystem::space`) before starting downloads + active duplicate URL/video-ID protection.
  - Persistent atomic checkpoint resume (`.velox.part` + `.velox.meta`), shared `TokenBucketLimiter` bandwidth throttling, smart file collision policy (`AutoRename`, `Overwrite`, `SkipExisting`), and configurable **Filename Templates** (`{title}`, `{channel} - {title}`, `{title} [{resolution}]`, `{title} [{id}]`).
  - Native HLS (`.m3u8`) and DASH (`.mpd`) parallel segment downloader + YouTube Playlist/Channel support.
- **Lossless Remuxing & Rich Metadata:** Lossless 4K/1080p MP4/MKV/WebM remuxing with `+faststart`, embedded cover art (`attached_pic`), chapter markers, WebVTT/SRT subtitles, and native MP3 320 kbps / FLAC / Opus transcoding — with full UTF-8/Unicode Windows filename support.
- **VELOX Studio Desktop (`velox_gui.exe`):**
  - **Architectural Studio Workspace:** Slim left vector icon rail (`Queue`, `Batch`, `Stats`, `Theme`, `Settings`), drag-and-drop hero canvas, live per-chunk segment bar, and dedicated **Studio Telemetry & Lifetime Stats** dashboard.
  - **4 Signature Themes + Custom Accent Color & Live UI Scale (85%–135%):** *Obsidian*, *Alabaster*, *Graphite*, and *Crimson* (Red Noir), custom RGB accent picker with automatic WCAG contrast, custom wallpaper & 3-layer glass/window opacity, *Always on Top*, and silent **Launch at Windows Startup** (`--minimized`).
  - **In-App SHA-256 Verified Self-Updater:** Checks GitHub Releases asynchronously, downloads the installer, verifies its SHA-256 digest against `SHA256SUMS.txt` using a built-in FIPS 180-4 implementation, and launches setup in one click.
  - **Crash Minidump & Diagnostics Export:** Automatic Windows `MiniDumpWriteDump` unhandled exception capture (`%APPDATA%\VELOX\crashes\`) and 1-click diagnostic report bundle export.
  - **Raycast / Linear-Style Command Palette (`Ctrl+K`)**, **Batch Link Import (`Ctrl+B` / `.txt` drop)**, and **Night Mode** (Play Sound / Sleep PC / Shut Down PC with a cancelable 15s countdown).
  - **100% Universal i18n (8 Languages):** English (default), Türkçe, Deutsch, Español, Français, Português, Italiano, Русский.

---

## Core Architecture

| Layer | Implementation |
|---|---|
| **Transport** | `libcurl` + `nghttp2` (HTTP/2 ALPN Multiplexing) + Native Windows Schannel TLS 1.3 |
| **Dynamic Runtime** | Embedded `QuickJS-ng` (ES2023 sandbox with memory, stack & execution timeout guards) |
| **Extractors** | `YouTubeExtractor` (InnerTube `VISIONOS`/`IOS_PRODUCER`/`IOS`/`ANDROID` + HLS fallback + Playlists/Channels + Chapters + Subtitles) & `GenericWebExtractor` (Direct Media, OpenGraph, JSON-LD, HTML5, HLS `.m3u8`, DASH `.mpd`) |
| **Downloader** | `SegmentedDownloader` (`std::jthread` bounded Range pool, 64 KiB write buffering, `.velox.part`/`.velox.meta` atomic resume, `TokenBucketLimiter`, 403 auto-refresh, disk-space & duplicate guards) |
| **Media Pipeline** | Direct FFmpeg 8.1 `libavformat` / `libavcodec` / `libswresample` RAII wrappers |
| **Desktop GUI** | DirectX 11 + Dear ImGui + native Win32 OLE Drag-and-Drop, DWM dark titlebar & System Tray |
| **Reliability & QA** | `Catch2` v3.7.1 + `CTest` automated test suite (2,444 assertions), rotating file `Logger`, Windows `MiniDumpWriteDump` crash guard, SHA-256 Self-Updater, GitHub Actions CI/CD, Inno Setup 6 Windows Installer |

---

## Build & Test (Windows / MinGW-w64 or MSVC & Linux)

```powershell
cmake -S media-engine -B media-engine/build -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build media-engine/build --target velox_gui media_engine velox_tests -j 4
ctest --test-dir media-engine/build --output-on-failure
```

## CLI Usage (`velox.exe`)

```powershell
# Recommended 1080p download (with cover art, chapters & metadata):
velox "https://example.com/video-url"

# Maximum available quality (4K / 2160p) with 10 MB/s bandwidth cap:
velox "https://example.com/video-url" -q best -r 10M --sub-lang en

# Lossless FLAC or 320 kbps MP3 audio extraction with cover art:
velox "https://example.com/video-url" -q audio --audio-format mp3
velox "https://example.com/video-url" -q audio --audio-format flac

# Native HLS (.m3u8) / DASH (.mpd) parallel segment download:
velox "https://example.com/stream/master.m3u8" -q 1080p -t 8

# Save defaults to velox.json & check GitHub Releases for updates:
velox -o "D:\Videos" -r 15M --save-config
velox --check-update
```

## Packaging a Windows Release

```powershell
.\media-engine\scripts\package_release.ps1 -Version "2.2.0"
```

Produces `media-engine/dist/VELOX-v2.0.0-win64-portable.zip`, `media-engine/dist/SHA256SUMS.txt`, and `media-engine/dist/VELOX-Setup-v2.0.0-win64.exe` (via Inno Setup 6).

---

## License

Licensed under the [MIT License](LICENSE). See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for third-party library attributions including FFmpeg (LGPL v2.1+).
