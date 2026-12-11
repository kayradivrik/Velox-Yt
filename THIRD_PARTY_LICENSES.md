# Third-Party Open Source Licenses

VELOX Media Engine links against or embeds the following open-source libraries. Each component retains its respective copyright and license:

| Component | License | Usage in VELOX |
|---|---|---|
| **FFmpeg** (`libavformat`, `libavcodec`, `libavutil`, `libswresample`) | **LGPL v2.1+** | Dynamically linked shared libraries (`.dll` / `.so`) for lossless remuxing, metadata/cover art embedding, and MP3/FLAC/Opus audio transcoding. Built from LGPL-only BtbN binaries (`--disable-gpl`). |
| **libcurl** | curl License (MIT/X-style) | HTTP/2 + TLS transport client (Windows Schannel / OpenSSL). |
| **nghttp2** | MIT License | Native HTTP/2 ALPN multiplexing support for `libcurl`. |
| **QuickJS-ng** | MIT License | Embedded sandboxed ES2023 JavaScript runtime. |
| **nlohmann/json** | MIT License | JSON serialization/deserialization for API responses, `velox.json`, and `queue.json`. |
| **Dear ImGui** | MIT License | Hardware-accelerated DirectX 11 desktop GUI framework. |
| **stb_image** | MIT / Public Domain | In-memory JPEG/PNG decoding for thumbnails and custom wallpapers. |
| **Catch2** | Boost Software License 1.0 | Automated CTest unit and integration test suite. |

### FFmpeg LGPL v2.1+ Notice
This software uses code of [FFmpeg](https://ffmpeg.org) licensed under the [LGPLv2.1](https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html) and its source can be downloaded from the official FFmpeg repository or BtbN FFmpeg-Builds releases. Because FFmpeg is dynamically linked as shared libraries (`avformat-*.dll`, `avcodec-*.dll`, `avutil-*.dll`, `libswresample-*.dll`), end users may replace those shared libraries with compatible custom builds.
