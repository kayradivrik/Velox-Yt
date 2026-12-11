<p align="center">
  <img src="assets/velox_logo.png" alt="VELOX Media Engine" width="128" />
</p>

<h1 align="center">VELOX Media Engine</h1>

<p align="center">
  <strong>Native C++20 Media Extraction, Segmented HTTP/2 Downloader & Lossless Remuxing Engine</strong><br/>
  Zero external downloader wrappers (no <code>yt-dlp</code>, no <code>youtube-dl</code>, no subprocesses).
</p>

---

## Core Architecture

| Layer | Implementation |
|---|---|
| **Transport** | `libcurl` + `nghttp2` (HTTP/2 ALPN Multiplexing) + Native Windows Schannel TLS 1.3 |
| **Dynamic Deciphering** | Embedded `QuickJS-ng` (ES2023 sandbox with memory, stack & execution timeout guards) |
| **Extractors** | `YouTubeExtractor` (InnerTube + Watch Page + Playlists/Channels + Chapters + Subtitles) & `GenericWebExtractor` (Direct Media, OpenGraph, JSON-LD, HTML5, HLS `.m3u8`, DASH `.mpd`) |
| **Segmented Downloader** | `std::jthread` HTTP Range worker pool, persistent `.velox.part`/`.velox.meta` atomic resume, shared `TokenBucketLimiter`, Smart Collision Policy |
| **Media Pipeline** | Direct FFmpeg `libavformat` / `libavcodec` / `libswresample` RAII integration: lossless 4K/1080p remuxing, `+faststart`, embedded Cover Art (`attached_pic`), Chapters, Subtitles (`mov_text`/`subrip`), and native MP3 320k / FLAC / Opus transcoding |
| **Desktop GUI** | `velox_gui.exe` — DirectX 11 + Dear ImGui, 3 Swiss Monochrome themes (*Obsidian*, *Alabaster*, *Graphite*), live GPU thumbnails, 60s throughput sparkline, Clipboard Watcher, OLE Drag-and-Drop, Windows System Tray |
| **Production Suite** | `VeloxConfig` (`velox.json`), rotating file `Logger`, GitHub Releases `UpdateChecker`, `Catch2` + `CTest` automated test suite, Inno Setup 6 Windows installer |

---

## Build & Test

```powershell
cmake -S media-engine -B media-engine/build -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build media-engine/build --target velox_gui media_engine velox_tests --parallel
ctest --test-dir media-engine/build --output-on-failure
```

## CLI Usage (`velox.exe`)

```powershell
# Recommended 1080p YouTube download (with cover art, chapters & metadata):
velox "https://www.youtube.com/watch?v=VIDEO_ID"

# Maximum available quality (4K / 2160p) with 10 MB/s cap & English subtitles:
velox "https://www.youtube.com/watch?v=VIDEO_ID" -q best -r 10M --sub-lang en

# Lossless FLAC or 320 kbps MP3 audio extraction with cover art:
velox "https://www.youtube.com/watch?v=VIDEO_ID" -q audio --audio-format mp3
velox "https://www.youtube.com/watch?v=VIDEO_ID" -q audio --audio-format flac

# YouTube Playlist / Channel batch download:
velox "https://www.youtube.com/playlist?list=PLAYLIST_ID" --playlist-items 1-10

# Native HLS (.m3u8) / DASH (.mpd) parallel segment download:
velox "https://example.com/stream/master.m3u8" -q 1080p -t 12

# Save current defaults to velox.json & check for updates:
velox -o "D:\Videos" -t 12 -r 15M --save-config
velox --check-update
```

## Packaging a Windows Release

```powershell
.\media-engine\scripts\package_release.ps1 -Version "1.0.0"
```
Produces `dist/VELOX-v1.0.0-win64-portable.zip`, `dist/SHA256SUMS.txt`, and (when Inno Setup 6 is installed) `dist/VELOX-Setup-v1.0.0-win64.exe`.
