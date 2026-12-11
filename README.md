<p align="center">
  <img src="media-engine/assets/velox_logo.png" alt="VELOX Media Engine" width="128" />
</p>

<h1 align="center">VELOX Media Engine</h1>

<p align="center">
  <strong>Native C++20 Media Extraction, Segmented HTTP/2 Downloader & Lossless Remuxing Engine</strong><br/>
  Zero external downloader wrappers — no <code>yt-dlp</code>, no <code>youtube-dl</code>, no subprocesses.
</p>

> [!IMPORTANT]
> **Legal & Ethical Use Disclaimer:** VELOX Media Engine is an independent, open-source educational and personal-archiving C++20 software project. It is **not** affiliated with, endorsed by, or associated with Google LLC or YouTube. VELOX explicitly refuses DRM-protected streams (`ErrorCode::DrmProtected`) and never decrypts browser cookie databases. Users are solely responsible for ensuring they have the legal right or permission (e.g., own content, Creative Commons, or public-domain media) to download any content and for complying with applicable copyright laws and platform Terms of Service.

---

## Key Highlights

- **Pure Native C++20 Performance:** Compiled natively with DirectX 11 + Dear ImGui (~78 MB RAM at idle, ~0.1% idle CPU via idle frame pacing, zero Electron/Chromium bloat).
- **Zero External Downloader Dependencies:** Built from the ground up with `libcurl` + `nghttp2` (HTTP/2 ALPN + Windows Schannel TLS 1.3), `nlohmann/json`, embedded `QuickJS-ng`, and direct FFmpeg `libavformat`/`libavcodec`/`libswresample` RAII wrappers.
- **Resilient Download Engine:**
  - Bounded `std::jthread` HTTP Range worker pool (8–10 MB adaptive chunks, 150 ms+ request pacing, automatic HTTP 403/410 stream URL refresh from exact byte offset).
  - Persistent atomic checkpoint resume (`.velox.part` + `.velox.meta`), shared `TokenBucketLimiter` bandwidth throttling, and smart file collision policy (`AutoRename`, `Overwrite`, `SkipExisting`).
  - Native HLS (`.m3u8`) and DASH (`.mpd`) parallel segment downloader + YouTube Playlist/Channel support.
- **Lossless Remuxing & Rich Metadata:** Lossless 4K/1080p MP4/MKV/WebM remuxing with `+faststart`, embedded cover art (`attached_pic`), chapter markers, WebVTT/SRT subtitles, and native MP3 320 kbps / FLAC / Opus transcoding — with full UTF-8/Unicode Windows filename support.
- **Desktop GUI (`velox_gui.exe`) VIP Features:**
  - **4 Themes:** *Obsidian* (Dark), *Alabaster* (Light), *Graphite* (Warm Dark), and *Crimson* (Red Noir).
  - **Custom Wallpaper & 3-Layer Glass Opacity:** Background image support with aspect-ratio cover crop, glass panel opacity, Win32 layered window transparency, and *Always on Top*.
  - **Raycast / Linear-Style Command Palette (`Ctrl+K`)** + Lifetime Download Statistics (`velox.json`).
  - **Batch Link Import (`Ctrl+B`):** Paste 20–50 URLs at once or drag-and-drop `.txt` / `.url` files onto VELOX.
  - **Night Mode (Post-Queue Auto Action):** Play Sound / Sleep PC / Shut Down PC with a safe 15-second cancelable countdown.
  - **Universal i18n (8 Languages):** English (default), Türkçe, Español, Deutsch, Français, Português, Italiano, Русский.
  - **Persistent Queue (`queue.json`):** Pause, Resume, 1-click Retry, Clipboard Watcher, and Windows System Tray notifications.

---

## Core Architecture

| Layer | Implementation |
|---|---|
| **Transport** | `libcurl` + `nghttp2` (HTTP/2 ALPN Multiplexing) + Native Windows Schannel TLS 1.3 |
| **Dynamic Runtime** | Embedded `QuickJS-ng` (ES2023 sandbox with memory, stack & execution timeout guards) |
| **Extractors** | `YouTubeExtractor` (InnerTube `VISIONOS`/`IOS_PRODUCER`/`IOS`/`ANDROID` + Playlists/Channels + Chapters + Subtitles) & `GenericWebExtractor` (Direct Media, OpenGraph, JSON-LD, HTML5, HLS `.m3u8`, DASH `.mpd`) |
| **Downloader** | `SegmentedDownloader` (`std::jthread` bounded Range pool, 64 KiB write buffering, `.velox.part`/`.velox.meta` atomic resume, `TokenBucketLimiter`, 403 auto-refresh) |
| **Media Pipeline** | Direct FFmpeg 8.1 `libavformat` / `libavcodec` / `libswresample` RAII wrappers |
| **Desktop GUI** | DirectX 11 + Dear ImGui + native Win32 OLE Drag-and-Drop, DWM dark titlebar & System Tray |
| **Quality Assurance** | `Catch2` v3.7.1 + `CTest` automated test suite (1,708 assertions), rotating file `Logger`, GitHub Actions CI/CD, Inno Setup 6 Windows Installer |

---

## Build & Test (Windows / MinGW-w64 or MSVC)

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
.\media-engine\scripts\package_release.ps1 -Version "1.0.0"
```

Produces `media-engine/dist/VELOX-v1.0.0-win64-portable.zip`, `media-engine/dist/SHA256SUMS.txt`, and `media-engine/dist/VELOX-Setup-v1.0.0-win64.exe` (via Inno Setup 6).

---

## License

Licensed under the [MIT License](LICENSE). See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for third-party library attributions including FFmpeg (LGPL v2.1+).
