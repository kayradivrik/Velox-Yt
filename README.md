<p align="center">
  <img src="media-engine/assets/velox_logo.png" alt="VELOX Studio" width="108" />
</p>

<h1 align="center">VELOX Studio</h1>

<p align="center">
  <strong>Cross-Platform Native Media Engine &amp; Personal Music Studio</strong><br/>
  Built from scratch in <strong>C++20 / DirectX 11</strong> (Windows &amp; Linux) and <strong>Kotlin / Jetpack Compose / Media3</strong> (Android).<br/>
  Zero external downloader wrappers — no <code>yt-dlp</code>, no <code>youtube-dl</code>, no subprocesses, no telemetry.
</p>

<p align="center">
  <a href="https://github.com/kayradivrik/Velox-Yt/releases/latest"><img src="https://img.shields.io/badge/release-v6.8.0-dc2626?style=flat-square" alt="Release v6.8.0" /></a>
  <a href="https://github.com/kayradivrik/Velox-Yt/actions/workflows/release.yml"><img src="https://img.shields.io/github/actions/workflow/status/kayradivrik/Velox-Yt/release.yml?style=flat-square&label=CI%20%28Win%20%7C%20Linux%20%7C%20Android%29" alt="CI Status" /></a>
  <img src="https://img.shields.io/badge/Desktop-C%2B%2B20%20%2B%20DX11%20%2B%20FFmpeg%208.1-18181b?style=flat-square" alt="C++20" />
  <img src="https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose%20%2B%20Media3-16a34a?style=flat-square" alt="Android" />
  <img src="https://img.shields.io/badge/tests-2%2C776%2B%20assertions-16a34a?style=flat-square" alt="Tests Passing" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-52525b?style=flat-square" alt="MIT License" /></a>
</p>

---

## Downloads (`v6.8.0`)

| Platform | Package | What's Included | Download |
|---|---|---|---|
| **Windows x64** | `VELOX-Setup-v6.8.0-win64.exe` | Full DirectX 11 Music & Video Studio, CLI, VELOX Connect & Inno Setup installer | [**Installer (.exe)**](https://github.com/kayradivrik/Velox-Yt/releases/download/v6.8.0/VELOX-Setup-v6.8.0-win64.exe) |
| **Windows x64** | `VELOX-v6.8.0-win64-portable.zip` | Zero-install portable bundle (`velox_gui.exe` + `velox.exe`, self-contained TLS) | [**Portable (.zip)**](https://github.com/kayradivrik/Velox-Yt/releases/download/v6.8.0/VELOX-v6.8.0-win64-portable.zip) |
| **Android 8.0+** | `VELOX-v6.8.0-android.apk` | Personal Music Studio, 1080p/4K PiP Video, VELOX Connect, Android Auto & 5-Band EQ | [**Android (.apk)**](https://github.com/kayradivrik/Velox-Yt/releases/download/v6.8.0/VELOX-v6.8.0-android.apk) |
| **Linux x64** | `VELOX-v6.8.0-linux-x64.tar.gz` | Native C++20 CLI binary (`velox`) with HTTP/2, QuickJS-ng & FFmpeg muxing | [**Linux CLI (.tar.gz)**](https://github.com/kayradivrik/Velox-Yt/releases/download/v6.8.0/VELOX-v6.8.0-linux-x64.tar.gz) |

---

## Visual Showcase

### Android Studio (`Kotlin · Jetpack Compose · Media3`)

<table>
  <tr>
    <td width="33%" align="center">
      <img src="android/assets/screenshot_android_discover.png" alt="VELOX Android — Discover & Mood Radio" width="240" /><br/>
      <sub><strong>Discover &amp; Personalized Radio</strong></sub>
    </td>
    <td width="33%" align="center">
      <img src="android/assets/screenshot_android_library.png" alt="VELOX Android — Offline Music Library" width="240" /><br/>
      <sub><strong>Offline Library &amp; Wrapped</strong></sub>
    </td>
    <td width="33%" align="center">
      <img src="android/assets/screenshot_android_player.png" alt="VELOX Android — Full-Screen Player & Lyrics" width="240" /><br/>
      <sub><strong>Full-Screen Player &amp; Synced Lyrics</strong></sub>
    </td>
  </tr>
</table>

### Desktop Studio (`C++20 · DirectX 11 · Dear ImGui · FFmpeg 8.1`)

<p align="center">
  <img src="media-engine/assets/screenshot_desktop_v6.png" alt="VELOX Studio Desktop v6.4.0 — Listen Again, Quick Picks & Live Playlists" width="94%" />
</p>

<table>
  <tr>
    <td width="50%" align="center">
      <img src="media-engine/assets/screenshot_studio_obsidian.png" alt="VELOX Studio Desktop — Download Queue (Obsidian)" width="100%" /><br/>
      <sub><strong>Download Queue &amp; Format Inspector (Obsidian)</strong></sub>
    </td>
    <td width="50%" align="center">
      <img src="media-engine/assets/screenshot_studio_alabaster.png" alt="VELOX Studio Desktop — Alabaster Light Theme" width="100%" /><br/>
      <sub><strong>Alabaster Light Theme</strong></sub>
    </td>
  </tr>
</table>

---

## Engineering Highlights

- **100% Native Stack (Zero Wrappers):** Written directly in **C++20** (`libcurl + nghttp2` HTTP/2, Windows Schannel TLS 1.3, embedded `QuickJS-ng` ES2023 sandbox, FFmpeg 8.1 RAII muxing/DSP) and **Kotlin** (`Jetpack Compose`, `Media3 ExoPlayer`, native `MediaMuxer`, `AudioEffect` DSP). ~95 MB RAM idle on desktop with zero third-party CLI subprocesses.
- **VELOX Connect (100% Local Wi-Fi Continuity):** Control PC playback from your phone (Play/Pause, Seek, Volume, Shuffle, Queue), hand off any track between **PC ↔ Phone at the exact millisecond**, and sync music or `.kdbx`/media files with SHA-256 verification and automatic `.bak` backups. Protected by RFC 1918 private-LAN filtering, constant-time 4-digit PIN verification, and 5-attempt brute-force lockout — zero cloud servers.
- **Sub-Second Mobile Responsiveness:** Startup connection/profile warmup, 200ms ExoPlayer first-frame buffer, predictive background prefetching (Discover Hero, Next-in-Queue, Search #1, Artist #1), 30-minute artist LRU cache, and parallel progressive artist profile loading.
- **Resilient & Self-Healing Design:** Shared remote-patchable [`clients.json`](clients.json) catalog with 24h atomic cache, atomic `.part` + `.bak` storage recovery, fail-closed SHA-256 self-updater, crash minidump guard, and **2,776+ automated Catch2 & JUnit assertions** verified across Windows, Linux, and Android on every push.

---

## Feature Overview

| Capability | Desktop (`C++20 / DX11`) | Android (`Kotlin / Compose`) |
|---|---|---|
| **Music Discovery & Search** | Discover moods, live search, Artist profiles, Spotify/`.m3u` bulk import | 3D Coverflow Discover, voice & live search, progressive cached Artist profiles, playlist import |
| **Audio Engine & DSP** | Native FFmpeg + Win32 `waveOut`, next-track stream prefetch, 5-band RBJ EQ, Slowed/Nightcore, Crossfade, Media Keys | Media3 `MediaLibraryService`, 200ms instant start, native 5-band EQ + BassBoost, Loudness, Crossfade, Android Auto |
| **Video & Lyrics** | DirectX 11 + FFmpeg in-app video preview, synced LRCLIB lyrics + SVG share card | Ad-free 1080p/4K Media3 player with PiP, Chapters, SponsorBlock, synced karaoke lyrics + Story card |
| **VELOX Connect (LAN)** | Auto-start local HTTP + UDP discovery server, persistent 4-digit PIN, SHA-256 file vault sync | Auto-discover & 0.3s auto-reconnect PC remote, 1-tap **Play on Phone / Play on PC** Handoff, Bluetooth share |
| **Downloader & Muxer** | Segmented HTTP/2 Range pool, resume, HLS/DASH, 4K remux (`+faststart`), MP3/FLAC/Opus | Chunked HTTP/2 engine, native `MediaMuxer` 1080p/4K MP4, Wi-Fi-only guard, `MediaStore` export |
| **Personalization & UX** | 232px sidebar with live playlists, Split Now Playing, 2×2 Mosaic playlists, 8 themes, `Ctrl+F`/`Ctrl+K`/player hotkeys, Wrapped | 8 themes + Adaptive Cover Accent, Car Mode, 4×1 Home Widget, 6s Undo delete, VELOX Wrapped |

---

## System Architecture

```mermaid
flowchart LR
    Catalog["clients.json (Evergreen Client Catalog)"]
    Catalog -->|"24h Atomic Cache"| Desktop["VELOX Desktop (C++20 · DX11 · FFmpeg 8.1 · QuickJS-ng)"]
    Catalog -->|"24h Atomic Cache"| Android["VELOX Android (Kotlin · Compose · Media3 · MediaMuxer)"]
    Desktop <-->|"VELOX Connect (RFC 1918 LAN · UDP + HTTP · 4-Digit PIN)"| Android
```

```text
Velox-Yt/
├── clients.json                     # Shared evergreen client profile catalog (Desktop + Android)
├── .github/workflows/release.yml    # 4-job CI/CD: Windows x64, Linux x64, Android APK & GitHub Release
├── media-engine/                    # Native C++20 engine, DirectX 11 Studio GUI, CLI & Catch2 tests
│   ├── include/ & src/core/         # HTTP/2 client, extractors, QuickJS decipher, downloader, muxer, LAN server
│   ├── include/ & src/gui/          # DirectX 11 + Dear ImGui Studio UI, audio/video players, Win32 tray/SMTC
│   ├── tests/                       # Catch2 v3 + CTest suite (2,776+ assertions)
│   └── installer/                   # Inno Setup 6 Windows installer
└── android/                         # Native Kotlin + Jetpack Compose + Media3 Android app
    └── app/src/
        ├── main/java/com/velox/studio/
        │   ├── core/                # YouTubeEngine, UniversalMediaExtractor, MediaDownloadEngine, LanSyncClient, LyricsEngine
        │   ├── data/                # AtomicFiles, LibraryStore, Models
        │   ├── player/              # VeloxPlaybackService (Android Auto), PlayerController, VeloxAudioEffects
        │   ├── widget/              # 4×1 Home Screen Widget
        │   └── ui/                  # Home, Search, Artist, Library, Downloads, Settings, LanSyncSheet, CarMode, VideoPlayer
        └── test/                    # JUnit resilience, extraction, lyrics, LAN Connect & DSP tests
```

---

## Build From Source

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
velox "https://example.com/video-url"                         # 1080p MP4 with cover art & chapters
velox "https://example.com/video-url" -q best -r 10M          # Up to 4K with 10 MB/s bandwidth cap
velox "https://example.com/video-url" -q audio --audio-format flac
velox "https://example.com/stream/master.m3u8" -q 1080p -t 8  # Parallel HLS/DASH stream download
```

---

## Contact & Legal Notice

- **Author & Contact:** Kayra Divrik — [projects.kayra@gmail.com](mailto:projects.kayra@gmail.com) · [GitHub Issues](https://github.com/kayradivrik/Velox-Yt/issues)
- **Privacy:** Zero telemetry, zero analytics, zero cloud accounts. All libraries, playlists, profiles, and statistics stay strictly on-device.

> [!NOTE]
> **Educational & Legal Summary:** VELOX Studio is a non-commercial, open-source systems programming project with no affiliation to Google LLC, YouTube, Spotify AB, or any third-party platform. It **explicitly refuses DRM-protected streams**, never bypasses paywalls, and hosts zero media. Users are solely responsible for complying with applicable copyright laws (including DMCA and Turkish FSEK No. 5846) and third-party Terms of Service.

<details>
<summary><strong>Full Legal Disclaimer, Acceptable Use &amp; Turkish Summary (FSEK / DMCA)</strong></summary>

1. **Educational & Non-Commercial Purpose:** VELOX Studio is an independent open-source software engineering project demonstrating C++20 network/media engineering and native Android Media3 architecture. It contains no ads, no paid tiers, and no monetization.
2. **No Affiliation:** Not affiliated with, endorsed by, or sponsored by Google LLC, YouTube, Spotify AB, or any third-party service. Trademarks belong to their respective owners.
3. **Strict DRM Refusal:** VELOX explicitly detects and rejects DRM-protected streams (Widevine, FairPlay, PlayReady), never decrypts protected browser cookie/credential stores, and does not bypass paywalls or private access controls.
4. **Zero Content Hosting:** The author does not host, mirror, stream, or distribute any media. VELOX runs strictly client-side on user-supplied URLs.
5. **Acceptable Use & Sole User Responsibility:** Intended solely for lawful use (user-owned media, public-domain works, Creative Commons media, or content authorized by the rights holder). Unauthorized downloading or redistribution of copyrighted works is strictly outside the intended scope; the end user assumes sole legal responsibility under applicable laws (DMCA, EU Copyright Directive, Turkish FSEK No. 5846) and platform Terms of Service.
6. **No Warranty:** Provided **"AS IS"** without warranty of any kind. The author is not liable for any damages, account actions, or disputes arising from use or misuse.
7. **Good-Faith Takedown / Legal Contact:** Rights holders may contact **[projects.kayra@gmail.com](mailto:projects.kayra@gmail.com)** directly for prompt review.

**Türkçe Özet:** VELOX Studio ticari olmayan, açık kaynaklı ve eğitim/portföy amaçlı bağımsız bir projedir; hiçbir üçüncü parti platformla resmi bağı yoktur. DRM korumalı akışları açıkça reddeder, telifli içerik barındırmaz ve dağıtmaz. 5846 sayılı FSEK ve ilgili platform kurallarına uygun kullanım (yalnızca kendi içerikleriniz, kamu malı veya izinli/Creative Commons medya) tamamen kullanıcının sorumluluğundadır. Hak sahipleri her türlü bildirim için **[projects.kayra@gmail.com](mailto:projects.kayra@gmail.com)** adresinden doğrudan ulaşabilir.

</details>

---

## License

Licensed under the [MIT License](LICENSE). See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for third-party attributions (FFmpeg LGPL v2.1+, QuickJS-ng, libcurl, nghttp2, OkHttp, AndroidX Media3).
