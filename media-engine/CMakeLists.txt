cmake_minimum_required(VERSION 3.24)
project(media_engine VERSION 6.9.0 LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

include(FetchContent)

# Auto-detect CA bundle on Windows (WinLibs CMake GnuTLS needs CAfile)
if(WIN32 AND NOT DEFINED CMAKE_TLS_CAINFO)
    foreach(_ca_candidate
        "C:/Program Files/Git/ucrt64/etc/ssl/certs/ca-bundle.crt"
        "C:/Program Files/Git/mingw64/etc/ssl/certs/ca-bundle.crt"
        "C:/Program Files/Git/usr/ssl/certs/ca-bundle.crt")
        if(EXISTS "${_ca_candidate}")
            set(CMAKE_TLS_CAINFO "${_ca_candidate}" CACHE FILEPATH "TLS CA bundle")
            break()
        endif()
    endforeach()
endif()

# ------------------------------------------------------------------------------
# 1. nlohmann/json (Header-only JSON parser)
# ------------------------------------------------------------------------------
FetchContent_Declare(
    nlohmann_json
    URL https://github.com/nlohmann/json/releases/download/v3.11.3/json.tar.xz
    DOWNLOAD_EXTRACT_TIMESTAMP TRUE
)
set(JSON_BuildTests OFF CACHE INTERNAL "")
FetchContent_MakeAvailable(nlohmann_json)

# ------------------------------------------------------------------------------
# 2. QuickJS-ng (Embedded modern ES2023 JavaScript engine for deciphering)
# ------------------------------------------------------------------------------
FetchContent_Declare(
    quickjs
    GIT_REPOSITORY https://github.com/quickjs-ng/quickjs.git
    GIT_TAG v0.8.0
    GIT_SHALLOW TRUE
)
set(QJS_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(QJS_BUILD_LIBC OFF CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(quickjs)
if(TARGET qjs AND CMAKE_C_COMPILER_ID MATCHES "GNU|Clang")
    target_compile_options(qjs PRIVATE -Wno-error)
endif()

# ------------------------------------------------------------------------------
# 3. nghttp2 (Native HTTP/2 Multiplexing) + libcurl (HTTP/2 & TLS client)
# ------------------------------------------------------------------------------
# On Windows, ALWAYS build our self-contained static Schannel + nghttp2 libcurl
# (never link MSYS2's dynamic OpenSSL libcurl-4.dll which requires /ucrt64 ca-bundle.crt!).
if(NOT WIN32)
    find_package(CURL QUIET)
else()
    set(CURL_FOUND FALSE)
endif()
if(NOT CURL_FOUND)
    message(STATUS "Fetching nghttp2 for native HTTP/2 multiplexing...")
    FetchContent_Declare(
        nghttp2
        URL https://github.com/nghttp2/nghttp2/releases/download/v1.64.0/nghttp2-1.64.0.tar.xz
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE
    )
    set(ENABLE_LIB_ONLY ON CACHE BOOL "" FORCE)
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(BUILD_STATIC_LIBS ON CACHE BOOL "" FORCE)
    set(ENABLE_DOC OFF CACHE BOOL "" FORCE)
    set(ENABLE_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(ENABLE_FAILMALLOC OFF CACHE BOOL "" FORCE)
    set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
    FetchContent_MakeAvailable(nghttp2)

    # Copy generated nghttp2ver.h into include tree so FindNGHTTP2 detects version cleanly
    if(EXISTS "${nghttp2_BINARY_DIR}/lib/includes/nghttp2/nghttp2ver.h")
        configure_file(
            "${nghttp2_BINARY_DIR}/lib/includes/nghttp2/nghttp2ver.h"
            "${nghttp2_SOURCE_DIR}/lib/includes/nghttp2/nghttp2ver.h"
            COPYONLY
        )
    endif()
    set(NGHTTP2_INCLUDE_DIR "${nghttp2_SOURCE_DIR}/lib/includes" CACHE PATH "" FORCE)
    set(NGHTTP2_LIBRARY "$<TARGET_FILE:nghttp2_static>" CACHE STRING "" FORCE)
    set(NGHTTP2_FOUND TRUE CACHE BOOL "" FORCE)

    message(STATUS "System libcurl not found; fetching libcurl via FetchContent (with HTTP/2 nghttp2)...")
    FetchContent_Declare(
        curl
        URL https://github.com/curl/curl/releases/download/curl-8_11_1/curl-8.11.1.tar.xz
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE
    )
    set(BUILD_CURL_EXE OFF CACHE BOOL "" FORCE)
    set(CURL_DISABLE_INSTALL ON CACHE BOOL "" FORCE)
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
    set(CURL_STATICLIB ON CACHE BOOL "" FORCE)
    set(HTTP_ONLY ON CACHE BOOL "" FORCE)
    set(CURL_USE_LIBPSL OFF CACHE BOOL "" FORCE)
    set(CURL_USE_LIBIDN2 OFF CACHE BOOL "" FORCE)
    set(CURL_USE_LIBSSH2 OFF CACHE BOOL "" FORCE)
    set(CURL_ZSTD OFF CACHE BOOL "" FORCE)
    set(CURL_BROTLI OFF CACHE BOOL "" FORCE)
    set(CURL_ZLIB OFF CACHE BOOL "" FORCE)
    set(ENABLE_UNIX_SOCKETS OFF CACHE BOOL "" FORCE)
    set(ENABLE_ARES OFF CACHE BOOL "" FORCE)
    set(USE_NGHTTP2 ON CACHE BOOL "" FORCE)
    if(WIN32)
        set(CURL_USE_SCHANNEL ON CACHE BOOL "" FORCE)
        set(CURL_USE_OPENSSL OFF CACHE BOOL "" FORCE)
        set(CURL_WINDOWS_SSPI ON CACHE BOOL "" FORCE)
    else()
        set(CURL_USE_OPENSSL ON CACHE BOOL "" FORCE)
    endif()
    FetchContent_MakeAvailable(curl)
    if(TARGET libcurl_object)
        target_compile_definitions(libcurl_object PRIVATE NGHTTP2_STATICLIB)
        target_include_directories(libcurl_object PRIVATE
            "${nghttp2_SOURCE_DIR}/lib/includes"
            "${nghttp2_BINARY_DIR}/lib/includes"
        )
        add_dependencies(libcurl_object nghttp2_static)
    endif()
    if(TARGET libcurl_static)
        add_dependencies(libcurl_static nghttp2_static)
    endif()
endif()

# ------------------------------------------------------------------------------
# 4. FFmpeg (libavformat, libavcodec, libavutil) for lossless remuxing
# ------------------------------------------------------------------------------
set(FFMPEG_FOUND FALSE)
if(DEFINED FFMPEG_ROOT AND EXISTS "${FFMPEG_ROOT}/include/libavformat/avformat.h")
    set(FFMPEG_INCLUDE_DIRS "${FFMPEG_ROOT}/include")
    set(FFMPEG_LIB_DIR "${FFMPEG_ROOT}/lib")
    set(FFMPEG_BIN_DIR "${FFMPEG_ROOT}/bin")
    set(FFMPEG_FOUND TRUE)
else()
    find_package(PkgConfig QUIET)
    if(PkgConfig_FOUND)
        pkg_check_modules(FFMPEG_PKG QUIET IMPORTED_TARGET libavformat libavcodec libavutil libswresample)
        if(FFMPEG_PKG_FOUND)
            set(FFMPEG_INCLUDE_DIRS ${FFMPEG_PKG_INCLUDE_DIRS})
            set(FFMPEG_LIBRARIES PkgConfig::FFMPEG_PKG)
            set(FFMPEG_FOUND TRUE)
        endif()
    endif()
endif()

if(NOT FFMPEG_FOUND AND WIN32)
    message(STATUS "System FFmpeg dev libs not found; fetching FFmpeg 8.1 LGPL shared dev bundle...")
    FetchContent_Declare(
        ffmpeg_prebuilt
        URL https://github.com/FFmpeg-Builds/FFmpeg-Builds/releases/download/latest/ffmpeg-n8.1-latest-win64-lgpl-shared-8.1.zip
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE
    )
    FetchContent_MakeAvailable(ffmpeg_prebuilt)
    set(FFMPEG_INCLUDE_DIRS "${ffmpeg_prebuilt_SOURCE_DIR}/include")
    set(FFMPEG_LIB_DIR "${ffmpeg_prebuilt_SOURCE_DIR}/lib")
    set(FFMPEG_BIN_DIR "${ffmpeg_prebuilt_SOURCE_DIR}/bin")
    set(FFMPEG_FOUND TRUE)
endif()

if(FFMPEG_FOUND AND NOT FFMPEG_LIBRARIES)
    find_library(AVFORMAT_LIB   NAMES avformat   avformat.dll   HINTS "${FFMPEG_LIB_DIR}" REQUIRED)
    find_library(AVCODEC_LIB    NAMES avcodec    avcodec.dll    HINTS "${FFMPEG_LIB_DIR}" REQUIRED)
    find_library(AVUTIL_LIB     NAMES avutil     avutil.dll     HINTS "${FFMPEG_LIB_DIR}" REQUIRED)
    find_library(SWRESAMPLE_LIB NAMES swresample swresample.dll HINTS "${FFMPEG_LIB_DIR}" REQUIRED)
    set(FFMPEG_LIBRARIES ${AVFORMAT_LIB} ${AVCODEC_LIB} ${AVUTIL_LIB} ${SWRESAMPLE_LIB})
endif()

if(NOT FFMPEG_FOUND)
    message(FATAL_ERROR "FFmpeg development libraries (libavformat, libavcodec, libavutil) are required. Set -DFFMPEG_ROOT=<path>.")
endif()

# ------------------------------------------------------------------------------
# 5. Core Library & CLI Executable
# ------------------------------------------------------------------------------
add_library(media_engine_core STATIC
    src/core/http_client.cpp
    src/core/decipher.cpp
    src/core/extractor.cpp
    src/core/social_extractors.cpp
    src/core/music_services.cpp
    src/core/music_library.cpp
    src/core/lan_sync.cpp
    src/core/together_sync.cpp
    src/core/downloader.cpp
    src/core/stream_manifest.cpp
    src/core/muxer.cpp
    src/core/logger.cpp
    src/core/config.cpp
    src/core/i18n.cpp
    src/core/updater.cpp
    src/cli/console_ui.cpp
)

target_include_directories(media_engine_core
    PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/include
        ${FFMPEG_INCLUDE_DIRS}
)

target_link_libraries(media_engine_core
    PUBLIC
        CURL::libcurl
        nlohmann_json::nlohmann_json
        qjs
        ${FFMPEG_LIBRARIES}
)
if(TARGET nghttp2_static)
    target_link_libraries(media_engine_core PUBLIC nghttp2_static)
endif()

if(WIN32)
    target_link_libraries(media_engine_core PUBLIC ws2_32 crypt32 bcrypt advapi32 dbghelp)
    target_compile_definitions(media_engine_core PUBLIC NOMINMAX WIN32_LEAN_AND_MEAN)
endif()

if(CMAKE_CXX_COMPILER_ID MATCHES "GNU|Clang")
    target_compile_options(media_engine_core PRIVATE -Wall -Wextra -Wpedantic)
endif()

if(WIN32 AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/assets/velox.rc")
    add_executable(media_engine src/main.cpp assets/velox.rc)
else()
    add_executable(media_engine src/main.cpp)
endif()
set_target_properties(media_engine PROPERTIES OUTPUT_NAME "velox")
target_link_libraries(media_engine PRIVATE media_engine_core)
if(MINGW)
    target_link_options(media_engine PRIVATE -static-libgcc -static-libstdc++)
    target_link_libraries(media_engine PRIVATE -Wl,-Bstatic -lwinpthread -Wl,-Bdynamic)
endif()

# Copy FFmpeg runtime DLLs next to executable on Windows
if(WIN32 AND DEFINED FFMPEG_BIN_DIR AND EXISTS "${FFMPEG_BIN_DIR}")
    file(GLOB FFMPEG_DLLS "${FFMPEG_BIN_DIR}/*.dll")
    foreach(dll ${FFMPEG_DLLS})
        add_custom_command(TARGET media_engine POST_BUILD
            COMMAND ${CMAKE_COMMAND} -E copy_if_different "${dll}" "$<TARGET_FILE_DIR:media_engine>"
        )
    endforeach()
endif()

# ------------------------------------------------------------------------------
# 6. Native Windows DirectX11 VIP Desktop GUI (velox_gui.exe)
# ------------------------------------------------------------------------------
if(WIN32)
    FetchContent_Declare(
        imgui
        URL https://github.com/ocornut/imgui/archive/refs/tags/v1.91.8.tar.gz
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE
    )
    FetchContent_MakeAvailable(imgui)

    set(STB_INCLUDE_DIR "${CMAKE_BINARY_DIR}/_deps/stb_single")
    if(NOT EXISTS "${STB_INCLUDE_DIR}/stb_image.h")
        file(MAKE_DIRECTORY "${STB_INCLUDE_DIR}")
        file(DOWNLOAD
            "https://raw.githubusercontent.com/nothings/stb/master/stb_image.h"
            "${STB_INCLUDE_DIR}/stb_image.h"
            STATUS _stb_status
        )
        list(GET _stb_status 0 _stb_code)
        if(NOT _stb_code EQUAL 0)
            message(FATAL_ERROR "Failed to download stb_image.h: ${_stb_status}")
        endif()
    endif()

    add_library(velox_imgui STATIC
        ${imgui_SOURCE_DIR}/imgui.cpp
        ${imgui_SOURCE_DIR}/imgui_draw.cpp
        ${imgui_SOURCE_DIR}/imgui_tables.cpp
        ${imgui_SOURCE_DIR}/imgui_widgets.cpp
        ${imgui_SOURCE_DIR}/backends/imgui_impl_win32.cpp
        ${imgui_SOURCE_DIR}/backends/imgui_impl_dx11.cpp
    )
    target_include_directories(velox_imgui PUBLIC
        ${imgui_SOURCE_DIR}
        ${imgui_SOURCE_DIR}/backends
    )

    add_executable(velox_gui WIN32
        src/gui_main.cpp
        src/gui/download_manager.cpp
        src/gui/win32_platform.cpp
        src/gui/audio_player.cpp
        src/gui/video_player.cpp
        src/gui/velox_app.cpp
        src/gui/studio_views.cpp
        assets/velox.rc
    )
    target_include_directories(velox_gui PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/include
        ${STB_INCLUDE_DIR}
    )
    find_library(SWSCALE_LIB NAMES swscale swscale.dll HINTS "${FFMPEG_LIB_DIR}" REQUIRED)
    target_link_libraries(velox_gui PRIVATE
        media_engine_core
        velox_imgui
        ${SWSCALE_LIB}
        d3d11
        d3dcompiler
        dxgi
        dwmapi
        ole32
        shell32
        uuid
        shcore
        winmm
    )
    if(CMAKE_CXX_COMPILER_ID MATCHES "GNU|Clang")
        target_compile_options(velox_gui PRIVATE -Wall -Wextra -municode)
        target_link_options(velox_gui PRIVATE -municode)
        if(MINGW)
            target_link_options(velox_gui PRIVATE -static-libgcc -static-libstdc++)
            target_link_libraries(velox_gui PRIVATE -Wl,-Bstatic -lwinpthread -Wl,-Bdynamic)
        endif()
    endif()
endif()

# ------------------------------------------------------------------------------
# 7. Automated Unit & Integration Tests (CTest + Catch2 v3)
# ------------------------------------------------------------------------------
option(VELOX_BUILD_TESTS "Build VELOX Catch2 + CTest test suite" ON)
if(VELOX_BUILD_TESTS)
    enable_testing()
    FetchContent_Declare(
        Catch2
        URL https://github.com/catchorg/Catch2/archive/refs/tags/v3.7.1.tar.gz
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE
    )
    FetchContent_MakeAvailable(Catch2)

    add_executable(velox_tests tests/test_velox_core.cpp)
    target_link_libraries(velox_tests PRIVATE media_engine_core Catch2::Catch2WithMain)
    if(CMAKE_CXX_COMPILER_ID MATCHES "GNU|Clang")
        target_compile_options(velox_tests PRIVATE -Wall -Wextra)
        if(MINGW)
            target_link_options(velox_tests PRIVATE -static-libgcc -static-libstdc++)
            target_link_libraries(velox_tests PRIVATE -Wl,-Bstatic -lwinpthread -Wl,-Bdynamic)
        endif()
    endif()

    add_test(NAME velox_unit_tests COMMAND velox_tests)
endif()
