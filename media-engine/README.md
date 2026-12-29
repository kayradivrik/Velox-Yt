<p align="center">
  <img src="assets/velox_logo.png" alt="VELOX Studio Desktop" width="108" />
</p>

<h1 align="center">VELOX Studio — Desktop Engine (`C++20`)</h1>

<p align="center">
  <strong>Native C++20 Media Extraction, Segmented HTTP/2 Downloader, Lossless FFmpeg 8.1 Remuxer &amp; DirectX 11 Music Studio</strong><br/>
  Zero external downloader wrappers (no <code>yt-dlp</code>, no <code>youtube-dl</code>, no subprocesses).
</p>

---

## Architecture Overview

| Layer | Implementation |
|---|---|
| **Transport** | Static `libcurl 8.11` + `nghttp2` (HTTP/2 ALPN) + native Windows Schannel TLS 1.3 (zero external OpenSSL DLLs) |
| **Dynamic Deciphering** | Embedded `QuickJS-ng` ES2023 sandbox with memory, stack & execution timeout guards |
| **Extractors** | `YouTubeExtractor` (InnerTube + Watch Page + Playlists + Chapters + Subtitles) & `GenericWebExtractor` (SoundCloud, Bandcamp, X, Reddit, TikTok, HLS `.m3u8`, DASH `.mpd`) |
| **Segmented Downloader** | `std::jthread` HTTP Range pool, atomic `.velox.part`/`.velox.meta` resume, `TokenBucketLimiter`, duplicate & disk guards |
| **Audio & Video Pipeline** | Direct FFmpeg 8.1 RAII wrappers: 4K/1080p lossless remux (`+faststart`), cover art, chapters, MP3/FLAC/Opus transcoding, native Win32 `waveOut` 5-band RBJ EQ player & DX11 in-app video preview |
| **VELOX Connect (LAN)** | Embedded local Wi-Fi HTTP + UDP discovery server (`RFC 1918` guard, 4-digit persistent PIN, 5-try lockout) for phone remote control, millisecond Handoff & SHA-256 verified file transfer |
| **Desktop GUI** | `velox_gui.exe` — DirectX 11 + Dear ImGui, YouTube Music-style 232px sidebar with live playlists, Split Now Playing (`UP NEXT / LYRICS / RELATED`), 2-column Mosaic Playlist View, 76px edge-to-edge player bar, next-track stream prefetch, 8 themes + Adaptive Cover Accent & `Ctrl+F` / `Ctrl+K` / playback hotkeys |

---

## Build & Test

```powershell
cmake -S media-engine -B media-engine/build -G Ninja -DCMAKE_BUILD_TYPE=Release -DVELOX_BUILD_TESTS=ON
cmake --build media-engine/build --target velox_gui media_engine velox_tests --parallel
ctest --test-dir media-engine/build --output-on-failure
```

## CLI Quick Usage (`velox`)

```powershell
velox "https://example.com/video-url"                         # 1080p MP4 with cover art & chapters
velox "https://example.com/video-url" -q best -r 10M          # Up to 4K with 10 MB/s cap
velox "https://example.com/video-url" -q audio --audio-format flac
velox "https://example.com/stream/master.m3u8" -q 1080p -t 8  # Parallel HLS/DASH download
```

## Packaging a Windows Release

```powershell
.\media-engine\scripts\package_release.ps1 -Version "6.2.0"
```
Produces `dist/VELOX-v6.2.0-win64-portable.zip`, `dist/SHA256SUMS.txt`, and `dist/VELOX-Setup-v6.2.0-win64.exe`.
