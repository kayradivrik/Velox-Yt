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
  <a href="https://github.com/kayradivrik/Velox-Yt/releases/latest"><img src="https://img.shields.io/badge/release-v5.4.2-dc2626?style=flat-square" alt="Release v5.4.2" /></a>
  <a href="https://github.com/kayradivrik/Velox-Yt/actions/workflows/release.yml"><img src="https://img.shields.io/github/actions/workflow/status/kayradivrik/Velox-Yt/release.yml?style=flat-square&label=CI%20%28Win%20%7C%20Linux%20%7C%20Android%29" alt="CI Status" /></a>
  <img src="https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose%20%2B%20Media3-16a34a?style=flat-square" alt="Android" />
  <img src="https://img.shields.io/badge/Desktop-C%2B%2B20%20%2B%20DX11%20%2B%20ImGui-18181b?style=flat-square" alt="C++20" />
  <img src="https://img.shields.io/badge/tests-2%2C700%2B%20assertions-16a34a?style=flat-square" alt="Tests Passing" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-52525b?style=flat-square" alt="MIT License" /></a>
</p>

---

## Direct Downloads (`v5.4.2`)

| Platform | Package | Highlights | Download |
|---|---|---|---|
| **Windows x64 (Installer)** | `VELOX-Setup-v5.4.2-win64.exe` | **Unified v5.4.2 PC Music & Video Studio:** Global Hardware Media Keys + Windows Taskbar Integration, Native DX11 + FFmpeg 8.1 In-App Video Preview, Bidirectional **Wi-Fi LAN Sync (PC ↔ Phone)**, Native Audio Player with 5-Band EQ & Slowed/Nightcore, Discover/Search/Artist Profile, Synced Lyrics + Share Card, Spotify/`.m3u` Importer, 8 Themes + Adaptive Cover Accent, VELOX Wrapped & 4K Downloader | [**Download Setup (.exe)**](https://github.com/kayradivrik/Velox-Yt/releases/download/v5.4.2/VELOX-Setup-v5.4.2-win64.exe) |
| **Windows x64 (Portable)** | `VELOX-v5.4.2-win64-portable.zip` | Zero-install portable bundle (`velox_gui.exe` + `velox.exe`) | [**Download Portable (.zip)**](https://github.com/kayradivrik/Velox-Yt/releases/download/v5.4.2/VELOX-v5.4.2-win64-portable.zip) |
| **Android 8.0+ (SDK 26–35)** | `VELOX-v5.4.2-android.apk` | **Bidirectional Wi-Fi LAN Sync (PC ↔ Phone)**, Native PiP Video, Editorial Artist Profile, Spotify/`.m3u` Importer, Lyrics Share Card, Chapters + SponsorBlock, Adaptive Cover Accent, Drive/Car Mode, Wi-Fi Only Guard, 5-Band EQ & 1080p/4K Muxer | [**Download APK**](https://github.com/kayradivrik/Velox-Yt/releases/download/v5.4.2/VELOX-v5.4.2-android.apk) |
| **Linux x64 (CLI)** | `VELOX-v5.4.2-linux-x64.tar.gz` | Native C++20 CLI binary (`velox`) with Multi-Platform Extractors (YouTube/SoundCloud/Bandcamp/X/Reddit/TikTok/HLS), LAN Sync core, HTTP/2, QuickJS-ng & FFmpeg | [**Download Tarball (.tar.gz)**](https://github.com/kayradivrik/Velox-Yt/releases/download/v5.4.2/VELOX-v5.4.2-linux-x64.tar.gz) |

> [!IMPORTANT]
> **Educational & Legal Notice:** VELOX Studio is an independent, non-commercial, open-source systems programming project created strictly for educational, research, and lawful personal archiving purposes (such as user-owned, Creative Commons, or public-domain media). It is **not** affiliated with or endorsed by Google LLC, YouTube, or any third-party media platform. VELOX **explicitly refuses DRM-protected streams**, never bypasses paywalls, and hosts zero copyrighted media. By downloading or using this software, you accept sole responsibility for complying with applicable copyright laws and third-party Terms of Service. See the full [Legal Disclaimer & Compliance Policy](#legal-disclaimer-acceptable-use--compliance) below.

---

## Visual Showcase

### VELOX Android (Music Studio & Downloader)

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

### VELOX Desktop (`v5.4.2` — Windows x64 DirectX 11 Music & Video Studio)

<p align="center">
  <img src="media-engine/assets/screenshot_desktop_v5.png" alt="VELOX Studio v5.4.2 Desktop — Discover, Music Player & LAN Sync" width="94%" />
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

## VELOX Android (`android/` — Personal Music Studio + Downloader)

Built from scratch in **Kotlin + Jetpack Compose + Material 3 + AndroidX Media3 (ExoPlayer)** with zero third-party downloader wrappers — designed as a clean, private, ad-free everyday music studio:

- **Editorial Discover & Live Search (No URL Pasting Required):**
  - Time-aware greeting, **Hero Spotlight Card**, **Recently Played** album shelf, **1-Tap Mood & Genre Radio** (`For You`, `Top Hits`, `Hip-Hop`, `Chill & Lo-Fi`, `Workout`, `Rock`, `Phonk`, `Acoustic`, `90s & 2000s`), and personalized YouTube Radio recommendations (`/youtubei/v1/next`).
  - Dedicated **Search** tab with ~50ms live YouTube autocomplete suggestions, recent search chips, 2-column genre browse grid, and full **YouTube Playlist (`PL...` / `RD...`) Import & Batch Download**.
- **Flagship Full-Screen Player, In-App 1080p Video & Synced Lyrics:**
  - Seamless **`Song | Video | Lyrics`** mode switcher with native Media3 `PlayerView` + `MergingMediaSource` ad-free 1080p/720p streaming, local 1080p/4K MP4 playback, double-tap ±10s seek, quality picker, speed control, Fit/Zoom, and immersive fullscreen landscape mode.
  - Full-bleed seamless blurred cover backdrop, edge-to-edge cropped artwork, custom 3dp `VeloxSeekBar`, translucent pill actions, and minimalist `UP NEXT · LYRICS · SIMILAR` dock.
  - **Fail-Safe Synced Karaoke Lyrics:** Auto-scrolling timed lyrics (tap any line to seek) with offline disk cache — strictly non-blocking so network errors never affect playback.
  - **Autoplay Radio**, **Crossfade (Off / 3s / 5s / 8s)**, **Playback Speed (0.75x–2.0x)**, **Sleep Timer (minutes + End of Current Song)**, **Swipe-to-Remove & Reorderable Queue**, and full **Android Auto (`MediaLibraryService`)** car library browsing & voice search.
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
- **Studio GUI (`velox_gui.exe` — Full Mobile Parity):** Discover, YouTube Music Search, Editorial Artist Profiles, Offline Library & Playlists, Spotify/`.m3u`/CSV Bulk Importer, Synced Karaoke Lyrics + SVG Share Card, **Native FFmpeg 8.1 + Win32 Audio Player** (5-Band RBJ EQ, Bass Boost, Loudness Normalization, Night/Slowed/Nightcore, Crossfade, SponsorBlock), **DirectX 11 In-App Video Preview**, **Global Hardware Media Keys + Windows Taskbar Integration**, **Bidirectional PC ↔ Phone Wi-Fi LAN Sync** (UDP auto-discovery + 6-digit PIN), **8 Luxury Themes** + Adaptive Cover Accent + Custom RGB + UI Scale (`85%–135%`), VELOX Wrapped + Local Profile, Command Palette (`Ctrl+K`), Night Mode, Crash Minidump + SHA-256 Self-Updater, and **8-language i18n**.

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

- **Developer & Legal / Takedown Contact:** [projects.kayra@gmail.com](mailto:projects.kayra@gmail.com)
- **Bug Reports & Feature Requests:** [GitHub Issues](https://github.com/kayradivrik/Velox-Yt/issues) or tap **Report to Developer** directly inside the Android app to send pre-filled diagnostic logs.

---

## Legal Disclaimer, Acceptable Use & Compliance

Please read this section carefully before downloading, compiling, or using **VELOX Studio** (Desktop or Android).

### 1. Educational & Non-Commercial Purpose
VELOX Studio is an independent, non-commercial, open-source software engineering project built to demonstrate modern C++20 network programming (`HTTP/2`, `TLS 1.3`, segmented I/O, FFmpeg remuxing) and native Android media architecture (`Kotlin`, `Jetpack Compose`, `AndroidX Media3`, `MediaMuxer`, `AudioEffect` DSP). This project contains **no advertisements, no paid tiers, no monetization, and no commercial distribution**.

### 2. No Affiliation & Trademark Notice
VELOX Studio is **not** affiliated with, authorized by, maintained by, sponsored by, or endorsed by Google LLC, YouTube, Spotify AB, or any other third-party media platform. All product names, logos, and trademarks mentioned in documentation belong exclusively to their respective owners and are referenced strictly for interoperability and descriptive clarity.

### 3. Strict DRM Refusal & Security Boundaries
- **No DRM Circumvention:** VELOX explicitly checks for and rejects DRM-protected media streams (e.g., Widevine, FairPlay, PlayReady) and does **not** implement, include, or assist with any decryption or circumvention of digital rights management or access-control measures.
- **No Credential / Browser Extraction:** VELOX never decrypts browser credential stores or protected cookie databases and never ships proprietary, leaked, or hardcoded third-party API keys.
- **No Paywall Bypass:** VELOX does not bypass subscription gates, private access controls, or paid content restrictions.

### 4. Zero Content Hosting & User-Initiated Operation
The author and contributors of VELOX Studio do **not** host, store, mirror, index, proxy, stream, or distribute any third-party audio or video files. VELOX is a purely client-side tool that runs exclusively on the user's own device and only processes URLs or media explicitly supplied by the user.

### 5. Acceptable Use & Sole User Responsibility
You may use this software **only** for lawful purposes, including:
- Media that you personally created or own the rights to;
- Public-domain works and media published under permissive licenses (such as **Creative Commons**) that explicitly permit downloading or offline playback;
- Content for which you have obtained explicit permission from the copyright holder or where permitted under applicable local copyright exceptions (e.g., personal archival/private copying where legally allowed).

**Prohibited Uses:** Downloading copyrighted content without authorization, commercial exploitation, piracy, mass scraping, re-uploading, or redistributing third-party copyrighted works is strictly outside the intended purpose of this project. **The end user bears sole and exclusive legal responsibility** for verifying that their use complies with all applicable local, national, and international copyright laws (including DMCA, EU Copyright Directive, and Turkish FSEK No. 5846) as well as any third-party Terms of Service.

### 6. Privacy & Local-Only Data
VELOX Studio collects **zero telemetry, zero analytics, and zero personal data**. There are no user accounts, tracking SDKs, or cloud servers collecting your activity. Your library index, playlists, preferences, and listening statistics remain strictly local on your own device.

### 7. No Warranty & Limitation of Liability
THIS SOFTWARE IS PROVIDED **"AS IS"**, WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE, AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHOR OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES, ACCOUNT SUSPENSION, THIRD-PARTY DISPUTE, OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT, OR OTHERWISE, ARISING FROM, OUT OF, OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR MISUSE OF THE SOFTWARE.

### 8. Copyright / DMCA & Good-Faith Contact
The maintainer respects intellectual property rights and responds promptly to legitimate concerns. If you are a copyright holder, authorized agent, or platform representative and believe any part of this repository raises a valid legal or trademark concern, please contact **[projects.kayra@gmail.com](mailto:projects.kayra@gmail.com)** directly with specific details so the issue can be reviewed and resolved in good faith.

### Türkçe Sorumluluk Reddi Özeti
**VELOX Studio**, tamamen ticari olmayan, açık kaynaklı ve eğitim/yazılım geliştirme amaçlı bağımsız bir projedir. Google LLC, YouTube veya herhangi bir üçüncü parti platformla hiçbir resmi bağı yoktur. Uygulama **DRM korumalı akışları açıkça reddeder**, hiçbir ücretli/kapalı erişim kilidini aşmaz, telifli içerik barındırmaz ve dağıtmaz. Yazılımın telif hakkı mevzuatına (5846 sayılı FSEK ve uluslararası telif yasaları) ve ilgili platformların kullanım koşullarına uygun biçimde (yalnızca kendi içerikleriniz, kamu malı veya izinli/Creative Commons medya için) kullanılmasından **yalnızca kullanıcı sorumludur**. Yazılım "olduğu gibi" (AS IS) sunulur; yanlış veya izinsiz kullanımdan doğabilecek hiçbir hukuki veya teknik sonuçtan geliştirici sorumlu tutulamaz. Hak sahipleri her türlü bildirim için doğrudan **[projects.kayra@gmail.com](mailto:projects.kayra@gmail.com)** adresiyle iletişime geçebilir.

---

## License

Licensed under the [MIT License](LICENSE). See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for third-party attributions including FFmpeg (LGPL v2.1+), QuickJS-ng, libcurl, nghttp2, OkHttp, and AndroidX Media3.
