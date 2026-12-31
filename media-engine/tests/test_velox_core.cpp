#include <catch2/catch_approx.hpp>
#include <catch2/catch_test_macros.hpp>

#include "core/config.hpp"
#include "core/decipher.hpp"
#include "core/downloader.hpp"
#include "core/extractor.hpp"
#include "core/http_client.hpp"
#include "core/i18n.hpp"
#include "core/lan_sync.hpp"
#include "core/together_sync.hpp"
#include "core/logger.hpp"
#include "core/music_library.hpp"
#include "core/music_services.hpp"
#include "core/muxer.hpp"
#include "core/social_extractors.hpp"
#include "core/stream_manifest.hpp"
#include "core/updater.hpp"

#include <chrono>
#include <cmath>
#include <cstdint>
#include <filesystem>
#include <format>
#include <fstream>
#include <string>
#include <vector>

using namespace media::core;

namespace {

struct ScopedTempDir {
    std::filesystem::path path;
    explicit ScopedTempDir(std::string_view suffix) {
        path = std::filesystem::temp_directory_path() /
               std::format("velox_test_{}_{}", suffix,
                           std::chrono::steady_clock::now().time_since_epoch().count());
        std::filesystem::create_directories(path);
    }
    ~ScopedTempDir() {
        std::error_code ec;
        std::filesystem::remove_all(path, ec);
    }
};

// Generate a genuine 1-second 440Hz stereo PCM16 WAV file for FFmpeg muxer/transcoder tests
void write_synthetic_wav(const std::filesystem::path& wav_path) {
    constexpr std::uint32_t sample_rate = 44100;
    constexpr std::uint16_t channels = 2;
    constexpr std::uint16_t bits_per_sample = 16;
    constexpr std::uint32_t num_samples = sample_rate; // 1.0 second
    constexpr std::uint32_t data_bytes = num_samples * channels * (bits_per_sample / 8);
    constexpr std::uint32_t riff_size = 36 + data_bytes;
    constexpr std::uint32_t byte_rate = sample_rate * channels * (bits_per_sample / 8);
    constexpr std::uint16_t block_align = channels * (bits_per_sample / 8);

    std::ofstream out(wav_path, std::ios::binary | std::ios::trunc);
    auto write_u16 = [&](std::uint16_t v) { out.write(reinterpret_cast<const char*>(&v), 2); };
    auto write_u32 = [&](std::uint32_t v) { out.write(reinterpret_cast<const char*>(&v), 4); };

    out.write("RIFF", 4);
    write_u32(riff_size);
    out.write("WAVE", 4);
    out.write("fmt ", 4);
    write_u32(16);
    write_u16(1); // PCM
    write_u16(channels);
    write_u32(sample_rate);
    write_u32(byte_rate);
    write_u16(block_align);
    write_u16(bits_per_sample);
    out.write("data", 4);
    write_u32(data_bytes);

    for (std::uint32_t i = 0; i < num_samples; ++i) {
        const double t = static_cast<double>(i) / static_cast<double>(sample_rate);
        const auto sample = static_cast<std::int16_t>(12000.0 * std::sin(2.0 * 3.1415926535 * 440.0 * t));
        out.write(reinterpret_cast<const char*>(&sample), 2);
        out.write(reinterpret_cast<const char*>(&sample), 2);
    }
}

} // namespace

TEST_CASE("HttpClient URL utilities handle encoding and query parameters", "[http]") {
    REQUIRE(HttpClient::url_encode("hello world/a&b=c") == "hello%20world%2Fa%26b%3Dc");
    REQUIRE(HttpClient::url_decode("hello+world%2Fa%26b%3Dc") == "hello world/a&b=c");

    const auto params = HttpClient::parse_query_string("v=aqz-KE-bpKQ&t=42&sp=sig");
    REQUIRE(params.size() == 3);
    REQUIRE(params[0].first == "v");
    REQUIRE(params[0].second == "aqz-KE-bpKQ");
    REQUIRE(params[2].first == "sp");
    REQUIRE(params[2].second == "sig");

    const auto updated = HttpClient::replace_or_add_query_param(
        "https://example.com/video?n=oldval&itag=299", "n", "newval");
    REQUIRE(updated.find("n=newval") != std::string::npos);
    REQUIRE(updated.find("itag=299") != std::string::npos);

    const auto added = HttpClient::replace_or_add_query_param(
        "https://example.com/video", "sig", "abc123");
    REQUIRE(added == "https://example.com/video?sig=abc123");

    ScopedTempDir tmp("cookies");
    const auto cf = tmp.path / "cookies.txt";
    {
        std::ofstream out(cf);
        out << "# Netscape HTTP Cookie File\n"
            << ".youtube.com\tTRUE\t/\tTRUE\t1893456000\tSID\tabc123\n"
            << "#HttpOnly_.youtube.com\tTRUE\t/\tTRUE\t1893456000\tHSID\txyz789\n";
    }
    REQUIRE(HttpClient::count_netscape_cookies(cf.string()) == 2);
}

TEST_CASE("SignatureDecipherer executes QuickJS sandbox safely", "[decipher][quickjs]") {
    SignatureDecipherer dec(std::chrono::milliseconds{250});

    SECTION("Basic ES2023 evaluation") {
        auto r = dec.eval_string("const arr = [1, 2, 3]; arr.map(x => x * 10).join('-');");
        REQUIRE(r.has_value());
        REQUIRE(*r == "10-20-30");
    }

    SECTION("Infinite loop is interrupted by sandbox timeout") {
        auto r = dec.eval_string("while (true) {}");
        REQUIRE_FALSE(r.has_value());
        REQUIRE(r.error().code == ErrorCode::Timeout);
    }

    SECTION("Synthetic YouTube base.js signatureCipher + n-param resolution") {
        const std::string fake_player_js = R"js(
            var HelperObj = {
                rev: function(a) { a.reverse(); },
                swp: function(a, b) { var c = a[0]; a[0] = a[b % a.length]; a[b % a.length] = c; },
                cut: function(a, b) { a.splice(0, b); }
            };
            var Xy = function(a) {
                a = a.split("");
                HelperObj.rev(a);
                HelperObj.cut(a, 2);
                return a.join("");
            };
            c && (c = Xy(decodeURIComponent(c)));
            var nt = function(x) {
                var tag = "enhanced_except_demo";
                return x.split("").reverse().join("") + "_ok";
            };
        )js";

        auto load = dec.load_player_script(fake_player_js);
        REQUIRE(load.has_value());
        REQUIRE(dec.has_signature_decipher());
        REQUIRE(dec.has_n_transform());

        auto sig = dec.decipher_signature("ABCDEF");
        REQUIRE(sig.has_value());
        // reverse("ABCDEF") = "FEDCBA", cut(2) = "DCBA"
        REQUIRE(*sig == "DCBA");

        auto n = dec.decipher_n_param("xyz");
        REQUIRE(n.has_value());
        REQUIRE(*n == "zyx_ok");

        auto resolved = dec.resolve_signature_cipher(
            "s=ABCDEF&sp=sig&url=https%3A%2F%2Fcdn.example.com%2Fvideoplayback%3Fn%3Dxyz");
        REQUIRE(resolved.has_value());
        REQUIRE(resolved->find("sig=DCBA") != std::string::npos);
        REQUIRE(resolved->find("n=zyx_ok") != std::string::npos);
    }
}

TEST_CASE("YouTubeExtractor URL, playlist, chapter, and format selection", "[extractor]") {
    REQUIRE(YouTubeExtractor::extract_video_id("https://www.youtube.com/watch?v=aqz-KE-bpKQ") == "aqz-KE-bpKQ");
    REQUIRE(YouTubeExtractor::extract_video_id("https://youtu.be/dQw4w9WgXcQ?t=10") == "dQw4w9WgXcQ");
    REQUIRE(YouTubeExtractor::extract_video_id("https://www.youtube.com/shorts/abcdefghijk") == "abcdefghijk");
    REQUIRE_FALSE(YouTubeExtractor::extract_video_id("https://example.com/video.mp4").has_value());

    REQUIRE(YouTubeExtractor::is_playlist_or_channel_url("https://www.youtube.com/playlist?list=PL1234567890abcd"));
    REQUIRE(YouTubeExtractor::is_playlist_or_channel_url("https://www.youtube.com/@BlenderFoundation"));
    REQUIRE_FALSE(YouTubeExtractor::is_playlist_or_channel_url("https://www.youtube.com/watch?v=aqz-KE-bpKQ"));

    const auto items = parse_playlist_items("1-3,5,8-9", 10);
    REQUIRE(items == std::vector<std::size_t>{0, 1, 2, 4, 7, 8});

    const std::string desc =
        "0:00 Intro\n"
        "01:15 - Architecture Overview\n"
        "05:30 Live Demo\n";
    const auto chapters = parse_chapters_from_description(desc, 480);
    REQUIRE(chapters.size() == 3);
    REQUIRE(chapters[0].title == "Intro");
    REQUIRE(chapters[0].start_ms == 0);
    REQUIRE(chapters[0].end_ms == 75000);
    REQUIRE(chapters[2].start_ms == 330000);
    REQUIRE(chapters[2].end_ms == 480000);

    // Format selection: default 1080p vs Best 4K vs AudioOnly
    MediaInfo info;
    info.title = "Test Video";
    auto add_fmt = [&](int itag, int w, int h, int fps, std::string cont,
                       std::string vc, std::string ac, bool hv, bool ha, std::uint64_t br) {
        MediaFormat f;
        f.itag = itag; f.width = w; f.height = h; f.fps = fps;
        f.container = std::move(cont); f.video_codec = std::move(vc); f.audio_codec = std::move(ac);
        f.has_video = hv; f.has_audio = ha; f.bitrate = br;
        f.url = std::format("https://cdn.example.com/{}", itag);
        info.formats.push_back(std::move(f));
    };
    add_fmt(315, 3840, 2160, 60, "webm", "vp9", "", true, false, 20000000);
    add_fmt(299, 1920, 1080, 60, "mp4",  "avc1.64002a", "", true, false, 4000000);
    add_fmt(136, 1280, 720,  30, "mp4",  "avc1.4d401f", "", true, false, 1500000);
    add_fmt(140, 0,    0,    0,  "m4a",  "", "mp4a.40.2", false, true, 128000);
    add_fmt(251, 0,    0,    0,  "webm", "", "opus",      false, true, 160000);

    auto sel1080 = info.select_streams(QualityPreference::P1080);
    REQUIRE(sel1080.has_value());
    REQUIRE(sel1080->video->itag == 299);
    REQUIRE(sel1080->audio->itag == 140);
    REQUIRE(sel1080->needs_muxing);
    REQUIRE(sel1080->output_extension == "mp4");

    auto selBest = info.select_streams(QualityPreference::Best);
    REQUIRE(selBest.has_value());
    REQUIRE(selBest->video->itag == 315);
    REQUIRE(selBest->audio->itag == 251);
    REQUIRE(selBest->output_extension == "webm");

    auto selAudio = info.select_streams(QualityPreference::AudioOnly);
    REQUIRE(selAudio.has_value());
    REQUIRE_FALSE(selAudio->video.has_value());
    REQUIRE(selAudio->audio.has_value());
}

TEST_CASE("ManifestDownloader parses HLS (.m3u8) and DASH (.mpd) and rejects DRM", "[manifest]") {
    const std::string master =
        "#EXTM3U\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=1280x720,CODECS=\"avc1.4d401f\"\n"
        "720p/index.m3u8\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080,CODECS=\"avc1.64002a\"\n"
        "1080p/index.m3u8\n";

    auto variants = ManifestDownloader::parse_hls_master(master, "https://cdn.example.com/hls/master.m3u8");
    REQUIRE(variants.has_value());
    REQUIRE(variants->size() == 2);
    REQUIRE((*variants)[1].height == 1080);
    REQUIRE((*variants)[1].url == "https://cdn.example.com/hls/1080p/index.m3u8");

    const std::string media_pl =
        "#EXTM3U\n"
        "#EXT-X-MAP:URI=\"init.mp4\"\n"
        "#EXTINF:4.0,\n"
        "seg001.m4s\n"
        "#EXTINF:4.0,\n"
        "seg002.m4s\n";
    auto segs = ManifestDownloader::parse_hls_media(media_pl, "https://cdn.example.com/hls/1080p/index.m3u8");
    REQUIRE(segs.has_value());
    REQUIRE(segs->init_segment_url == "https://cdn.example.com/hls/1080p/init.mp4");
    REQUIRE(segs->segment_urls.size() == 2);
    REQUIRE(segs->container_hint == "mp4");

    const std::string drm_hls =
        "#EXTM3U\n"
        "#EXT-X-KEY:METHOD=AES-128,URI=\"https://license.example.com/key\"\n"
        "#EXTINF:4.0,\nseg001.ts\n";
    auto drm_res = ManifestDownloader::parse_hls_media(drm_hls, "https://cdn.example.com/drm.m3u8");
    REQUIRE_FALSE(drm_res.has_value());
    REQUIRE(drm_res.error().code == ErrorCode::DrmProtected);

    const std::string mpd = R"xml(
        <MPD>
          <Period>
            <AdaptationSet mimeType="video/mp4">
              <SegmentTemplate initialization="init_$RepresentationID$.mp4" media="chunk_$RepresentationID$_$Number%03d$.m4s" startNumber="1">
                <SegmentTimeline><S t="0" d="1000" r="2"/></SegmentTimeline>
              </SegmentTemplate>
              <Representation id="v1080" bandwidth="4000000" width="1920" height="1080"></Representation>
            </AdaptationSet>
            <AdaptationSet mimeType="audio/mp4">
              <SegmentTemplate initialization="init_$RepresentationID$.m4a" media="chunk_$RepresentationID$_$Number$.m4s" startNumber="1">
                <SegmentTimeline><S t="0" d="1000" r="1"/></SegmentTimeline>
              </SegmentTemplate>
              <Representation id="a128" bandwidth="128000"></Representation>
            </AdaptationSet>
          </Period>
        </MPD>
    )xml";
    auto dash = ManifestDownloader::parse_dash_mpd(mpd, "https://cdn.example.com/dash/manifest.mpd", 1080);
    REQUIRE(dash.has_value());
    REQUIRE(dash->first.segment_urls.size() == 3);
    REQUIRE(dash->first.segment_urls[0] == "https://cdn.example.com/dash/chunk_v1080_001.m4s");
    REQUIRE(dash->second.has_value());
    REQUIRE(dash->second->segment_urls.size() == 2);
}

TEST_CASE("TokenBucketLimiter and FileCollisionPolicy work accurately", "[downloader]") {
    REQUIRE(TokenBucketLimiter::parse_rate_limit("5M") == 5ULL * 1024ULL * 1024ULL);
    REQUIRE(TokenBucketLimiter::parse_rate_limit("500K") == 500ULL * 1024ULL);
    REQUIRE(TokenBucketLimiter::parse_rate_limit("unlimited") == 0ULL);
    REQUIRE_FALSE(TokenBucketLimiter::parse_rate_limit("invalid").has_value());

    ScopedTempDir tmp("collision");
    const auto f1 = tmp.path / "video.mp4";
    { std::ofstream(f1) << "existing"; }

    auto auto_path = resolve_output_path(f1, FileCollisionPolicy::AutoRename);
    REQUIRE(auto_path.has_value());
    REQUIRE(auto_path->filename().string() == "video (1).mp4");

    auto ov_path = resolve_output_path(f1, FileCollisionPolicy::Overwrite);
    REQUIRE(ov_path.has_value());
    REQUIRE(*ov_path == f1);

    auto skip_path = resolve_output_path(f1, FileCollisionPolicy::SkipExisting);
    REQUIRE_FALSE(skip_path.has_value());
}

TEST_CASE("VeloxConfig persists JSON round-trip cleanly", "[config]") {
    ScopedTempDir tmp("config");
    const auto cfg_file = tmp.path / "velox.json";

    VeloxConfig orig;
    orig.language = "tr";
    orig.theme = "crimson";
    orig.use_custom_accent = true;
    orig.custom_accent_hex = "#10B981";
    orig.ui_scale = 1.15f;
    orig.bg_image_path = "C:/wallpapers/noir.jpg";
    orig.bg_image_opacity = 0.45f;
    orig.surface_opacity = 0.78f;
    orig.window_opacity = 0.92f;
    orig.always_on_top = true;
    orig.max_concurrent_downloads = 4;
    orig.threads = 12;
    orig.rate_limit_bps = 10ULL * 1024ULL * 1024ULL;
    orig.collision_policy = FileCollisionPolicy::SkipExisting;
    orig.smart_auto_download = true;
    orig.audio_format = "flac";
    orig.preferred_codec = "av1";
    orig.auto_subtitle_lang = "tr";
    orig.launch_at_startup = true;
    orig.start_minimized = false;
    orig.filename_template = "{channel} - {title} [{resolution}]";
    orig.post_queue_action = PostQueueAction::SleepPC;
    orig.total_downloads_completed = 42;
    orig.total_bytes_downloaded = 12ULL * 1024ULL * 1024ULL * 1024ULL;

    REQUIRE(orig.save(cfg_file).has_value());

    auto loaded = VeloxConfig::load(cfg_file);
    REQUIRE(loaded.has_value());
    REQUIRE(loaded->language == "tr");
    REQUIRE(loaded->theme == "crimson");
    REQUIRE(loaded->use_custom_accent == true);
    REQUIRE(loaded->custom_accent_hex == "#10B981");
    REQUIRE(loaded->ui_scale == Catch::Approx(1.15f));
    REQUIRE(loaded->bg_image_path == orig.bg_image_path);
    REQUIRE(loaded->bg_image_opacity == Catch::Approx(0.45f));
    REQUIRE(loaded->surface_opacity == Catch::Approx(0.78f));
    REQUIRE(loaded->window_opacity == Catch::Approx(0.92f));
    REQUIRE(loaded->always_on_top == true);
    REQUIRE(loaded->max_concurrent_downloads == 4);
    REQUIRE(loaded->threads == 12);
    REQUIRE(loaded->rate_limit_bps == orig.rate_limit_bps);
    REQUIRE(loaded->collision_policy == FileCollisionPolicy::SkipExisting);
    REQUIRE(loaded->smart_auto_download == true);
    REQUIRE(loaded->audio_format == "flac");
    REQUIRE(loaded->preferred_codec == "av1");
    REQUIRE(loaded->auto_subtitle_lang == "tr");
    REQUIRE(loaded->launch_at_startup == true);
    REQUIRE(loaded->start_minimized == false);
    REQUIRE(loaded->filename_template == "{channel} - {title} [{resolution}]");
    REQUIRE(loaded->post_queue_action == PostQueueAction::SleepPC);
    REQUIRE(loaded->total_downloads_completed == 42);
    REQUIRE(loaded->total_bytes_downloaded == orig.total_bytes_downloaded);
}

TEST_CASE("Logger rotates log files when max size is exceeded", "[logger]") {
    ScopedTempDir tmp("logger");
    const auto log_path = tmp.path / "velox.log";

    LoggerConfig lcfg;
    lcfg.min_level = LogLevel::Debug;
    lcfg.console_echo = false;
    lcfg.file_path = log_path;
    lcfg.max_file_bytes = 256; // Force rapid rotation
    lcfg.max_backups = 2;

    Logger::instance().configure(lcfg);
    for (int i = 0; i < 20; ++i) {
        Logger::instance().info("Test", "Structured rotating log payload entry #{}", i);
    }
    Logger::instance().shutdown();

    auto backup1 = log_path;
    backup1 += ".1";
    REQUIRE(std::filesystem::exists(log_path));
    REQUIRE(std::filesystem::exists(backup1));
}

TEST_CASE("I18n provides complete 8-language localization with English default", "[i18n]") {
    auto& i18n = I18n::instance();
    REQUIRE(I18n::supported_languages().size() == 8);
    REQUIRE(i18n.language() == Language::En);
    REQUIRE(std::string_view(tr(StrKey::BtnDownload)) == "Download");

    // Verify every single StrKey is populated across all 8 languages
    for (const auto& lang : I18n::supported_languages()) {
        REQUIRE(i18n.set_language_code(lang.code));
        REQUIRE(i18n.language() == lang.id);
        for (std::uint16_t k = 0; k < static_cast<std::uint16_t>(StrKey::Count); ++k) {
            const char* s = tr(static_cast<StrKey>(k));
            REQUIRE(s != nullptr);
            REQUIRE(std::string_view(s).size() > 0);
        }
    }

    // Spot-check Turkish & German & Russian
    REQUIRE(i18n.set_language_code("tr-TR"));
    REQUIRE(std::string_view(tr(StrKey::BtnDownload)) == "İndir");
    REQUIRE(i18n.set_language_code("de"));
    REQUIRE(std::string_view(tr(StrKey::BtnDownload)) == "Herunterladen");

    // Unknown language safely falls back to English
    REQUIRE_FALSE(i18n.set_language_code("xx"));
    REQUIRE(i18n.language() == Language::En);
    REQUIRE(std::string_view(tr(StrKey::BtnDownload)) == "Download");
}

TEST_CASE("SemVer parses and compares release tags accurately", "[updater]") {
    const auto v1 = SemVer::parse("v1.0.0");
    const auto v2 = SemVer::parse("v1.2.5");
    const auto v3 = SemVer::parse("2.0.0");
    REQUIRE(v1.has_value());
    REQUIRE(v2.has_value());
    REQUIRE(v3.has_value());
    REQUIRE(*v2 > *v1);
    REQUIRE(*v3 > *v2);
}

TEST_CASE("SHA-256 self-updater integrity primitives match NIST vectors", "[updater]") {
    REQUIRE(UpdateChecker::compute_sha256_hex("") ==
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    REQUIRE(UpdateChecker::compute_sha256_hex("abc") ==
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");

    ScopedTempDir tmp("sha256");
    const auto sample = tmp.path / "sample.bin";
    { std::ofstream out(sample, std::ios::binary); out << "abc"; }
    auto fhash = UpdateChecker::compute_file_sha256(sample);
    REQUIRE(fhash.has_value());
    REQUIRE(*fhash == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");

    const std::string sums =
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad  VELOX-Setup-v2.0.0-win64.exe\n"
        "E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855 *VELOX-v2.0.0-win64-portable.zip\n";
    auto found = UpdateChecker::find_expected_sha256(sums, "VELOX-Setup-v2.0.0-win64.exe");
    REQUIRE(found.has_value());
    REQUIRE(*found == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    auto found2 = UpdateChecker::find_expected_sha256(sums, "VELOX-v2.0.0-win64-portable.zip");
    REQUIRE(found2.has_value());
    REQUIRE(*found2 == "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    REQUIRE_FALSE(UpdateChecker::find_expected_sha256(sums, "missing.exe").has_value());
}

TEST_CASE("Filename templates format and sanitize safely", "[extractor]") {
    REQUIRE(format_filename_template("{channel} - {title} [{resolution}]",
                                     "Demo: Test?", "Blender Studio", "2160p", "aqz-KE-bpKQ") ==
            "Blender Studio - Demo_ Test_ [2160p]");
    REQUIRE(format_filename_template("{channel} - {title} [{resolution}]",
                                     "Clean Clip", "", "", "abc12345678") ==
            "Clean Clip");
    REQUIRE(format_filename_template("{title} [{id}]", "Big Buck Bunny", "Blender", "1080p", "aqz-KE-bpKQ") ==
            "Big Buck Bunny [aqz-KE-bpKQ]");
}

TEST_CASE("Logger exports a structured diagnostics report", "[logger]") {
    ScopedTempDir tmp("diag");
    LoggerConfig lcfg;
    lcfg.min_level = LogLevel::Info;
    lcfg.console_echo = false;
    lcfg.file_path = tmp.path / "velox.log";
    Logger::instance().configure(lcfg);
    Logger::instance().info("DiagTest", "Diagnostics export smoke test");

    auto report = Logger::export_diagnostics_report(tmp.path);
    Logger::instance().shutdown();
    REQUIRE_FALSE(report.empty());
    REQUIRE(std::filesystem::exists(report));
    REQUIRE(std::filesystem::file_size(report) > 100);
}

TEST_CASE("YouTube self-healing profile parser and live ytcfg discovery work", "[extractor]") {
    const auto defaults = YouTubeExtractor::builtin_client_profiles();
    REQUIRE(defaults.size() >= 4);
    REQUIRE(defaults[0].client_name == "IOS_PRODUCER");

    const std::string sample_json = R"json({
        "schema_version": 1,
        "web_browse_version": "2.20290101.00.00",
        "clients": [
            {
                "clientName": "VISIONOS",
                "clientVersion": "2.10",
                "clientId": "101",
                "userAgent": "Mozilla/5.0 Test",
                "deviceMake": "Apple",
                "deviceModel": "RealityDevice18,1",
                "osName": "visionOS",
                "osVersion": "28.0"
            },
            {
                "clientName": "INVALID_MISSING_UA",
                "clientVersion": "1.0",
                "clientId": "99"
            },
            {
                "clientName": "ANDROID",
                "clientVersion": "24.10.1",
                "clientId": "3",
                "userAgent": "com.google.android.youtube/24.10.1",
                "androidSdkVersion": 34
            }
        ]
    })json";

    const auto parsed = YouTubeExtractor::parse_client_profiles_json(sample_json);
    REQUIRE(parsed.size() == 2);
    REQUIRE(parsed[0].client_name == "VISIONOS");
    REQUIRE(parsed[0].client_version == "2.10");
    REQUIRE(parsed[1].client_name == "ANDROID");
    REQUIRE(parsed[1].android_sdk_version == 34);
    REQUIRE(YouTubeExtractor::parse_client_profiles_json("{broken").empty());

    const std::string fake_tv_html = R"html(<script>ytcfg.set({"INNERTUBE_CLIENT_VERSION":"7.20290514.12.00"});</script>)html";
    auto ver1 = YouTubeExtractor::extract_live_client_version(fake_tv_html);
    REQUIRE(ver1.has_value());
    REQUIRE(*ver1 == "7.20290514.12.00");

    const std::string fake_web_html = R"html({"INNERTUBE_CONTEXT_CLIENT_VERSION":"2.20300101.01.00"})html";
    auto ver2 = YouTubeExtractor::extract_live_client_version(fake_web_html);
    REQUIRE(ver2.has_value());
    REQUIRE(*ver2 == "2.20300101.01.00");

    // Verify preferred_codec stream selection (H.264 vs VP9 vs AV1 at 1080p)
    MediaInfo m;
    MediaFormat f_h264; f_h264.itag = 137; f_h264.height = 1080; f_h264.fps = 30; f_h264.has_video = true; f_h264.video_codec = "avc1.640028"; f_h264.container = "mp4"; f_h264.url = "https://x/1";
    MediaFormat f_vp9;  f_vp9.itag = 248;  f_vp9.height = 1080;  f_vp9.fps = 30;  f_vp9.has_video = true;  f_vp9.video_codec = "vp9"; f_vp9.container = "webm"; f_vp9.url = "https://x/2";
    MediaFormat f_av1;  f_av1.itag = 399;  f_av1.height = 1080;  f_av1.fps = 30;  f_av1.has_video = true;  f_av1.video_codec = "av01.0.08M.08"; f_av1.container = "mp4"; f_av1.url = "https://x/3";
    MediaFormat f_aud;  f_aud.itag = 140;  f_aud.has_audio = true; f_aud.audio_codec = "mp4a.40.2"; f_aud.container = "m4a"; f_aud.bitrate = 128000; f_aud.url = "https://x/a";
    m.formats = {f_h264, f_vp9, f_av1, f_aud};

    auto sel_av1 = m.select_streams(QualityPreference::P1080, "av1");
    REQUIRE(sel_av1.has_value());
    REQUIRE(sel_av1->video->itag == 399);

    auto sel_vp9 = m.select_streams(QualityPreference::P1080, "vp9");
    REQUIRE(sel_vp9.has_value());
    REQUIRE(sel_vp9->video->itag == 248);

    auto sel_h264 = m.select_streams(QualityPreference::P1080, "h264");
    REQUIRE(sel_h264.has_value());
    REQUIRE(sel_h264->video->itag == 137);
}

TEST_CASE("MediaMuxer transcodes WAV to MP3 320k and FLAC with metadata", "[muxer][integration]") {
    ScopedTempDir tmp("muxer");
    const auto wav = tmp.path / "tone.wav";
    const auto mp3 = tmp.path / "tone.mp3";
    const auto flac = tmp.path / "tone.flac";
    write_synthetic_wav(wav);

    MuxMetadata meta;
    meta.title = "VELOX Integration Tone";
    meta.artist = "VELOX Test Suite";
    meta.chapters.push_back(ChapterMark{"Start", 0, 500});
    meta.chapters.push_back(ChapterMark{"Second Half", 500, 1000});

    auto r_mp3 = MediaMuxer::transcode_audio(wav, mp3, AudioOutputFormat::Mp3, meta);
    REQUIRE(r_mp3.has_value());
    REQUIRE(std::filesystem::exists(mp3));
    REQUIRE(std::filesystem::file_size(mp3) > 8000);

    auto r_flac = MediaMuxer::transcode_audio(wav, flac, AudioOutputFormat::Flac, meta);
    REQUIRE(r_flac.has_value());
    REQUIRE(std::filesystem::exists(flac));
    REQUIRE(std::filesystem::file_size(flac) > 8000);

    // Verify UTF-8 / Turkish native filename transcoding on Windows (FFmpeg UTF-8 path support)
    const std::string tr_name = "Levent Y\xC3\xBC" "ksel - \xC5\x9E" "ark\xC4\xB1_\xC4\x9F\xC3\xBC\xC5\x9F\xC4\xB1\xC3\xB6\xC3\xA7\xC4\xB0.mp3";
    const auto tr_mp3 = tmp.path / utf8_to_path(tr_name);
    auto r_tr = MediaMuxer::transcode_audio(wav, tr_mp3, AudioOutputFormat::Mp3, meta);
    REQUIRE(r_tr.has_value());
    REQUIRE(std::filesystem::exists(tr_mp3));
    REQUIRE(std::filesystem::file_size(tr_mp3) > 8000);
    REQUIRE(path_to_utf8(tr_mp3.filename()) == tr_name);

    // Verify sanitize_filename never slices mid UTF-8 multi-byte character when truncating >140 bytes
    std::string long_tr;
    for (int i = 0; i < 80; ++i) long_tr += "\xC5\x9E"; // 160 bytes of 2-byte UTF-8 'Ş'
    const std::string clean_tr = sanitize_filename(long_tr);
    REQUIRE(clean_tr.size() <= 140);
    REQUIRE(clean_tr.size() % 2 == 0);

    HttpClient hc;
    REQUIRE_FALSE(hc.has_cookie_file());
    hc.set_cookie_file("cookies.txt");
    REQUIRE(hc.has_cookie_file());
}

TEST_CASE("SocialMediaExtractor detects platforms and parses Bandcamp/X/Reddit payloads", "[social]") {
    REQUIRE(SocialMediaExtractor::detect_platform("https://soundcloud.com/artist/track") == SocialPlatform::SoundCloud);
    REQUIRE(SocialMediaExtractor::detect_platform("https://artist.bandcamp.com/track/demo") == SocialPlatform::Bandcamp);
    REQUIRE(SocialMediaExtractor::detect_platform("https://x.com/user/status/1234567890") == SocialPlatform::TwitterX);
    REQUIRE(SocialMediaExtractor::detect_platform("https://www.reddit.com/r/videos/comments/abc/title/") == SocialPlatform::Reddit);
    REQUIRE(SocialMediaExtractor::detect_platform("https://www.tiktok.com/@user/video/12345") == SocialPlatform::TikTok);
    REQUIRE(SocialMediaExtractor::detect_platform("https://www.youtube.com/watch?v=dQw4w9WgXcQ") == SocialPlatform::Unknown);

    // Bandcamp HTML parser
    const std::string bc_html =
        R"(<html><meta property="og:image" content="https://f4.bcbits.com/img/a123_10.jpg"/>)"
        R"(<script data-tralbum="{&quot;artist&quot;:&quot;Indie Band&quot;,&quot;trackinfo&quot;:[{&quot;title&quot;:&quot;Midnight Tape&quot;,&quot;duration&quot;:214.5,&quot;file&quot;:{&quot;mp3-128&quot;:&quot;https://t4.bcbits.com/stream/abc.mp3&quot;}}]}"></script></html>)";
    auto bc = SocialMediaExtractor::parse_bandcamp_html(bc_html, "https://indie.bandcamp.com/track/midnight-tape");
    REQUIRE(bc.has_value());
    REQUIRE(bc->title == "Midnight Tape");
    REQUIRE(bc->author == "Indie Band");
    REQUIRE(bc->duration_seconds == 214);
    REQUIRE(bc->formats.size() == 1);
    REQUIRE(bc->formats[0].url == "https://t4.bcbits.com/stream/abc.mp3");

    // X / Twitter FxTwitter JSON parser
    const std::string tw_json = R"({
        "tweet": {
            "id": "1899999999999999",
            "text": "Testing native video extraction",
            "author": {"name": "VELOX Studio", "screen_name": "velox"},
            "media": {
                "videos": [{
                    "url": "https://video.twimg.com/ext_tw_video/1/pu/vid/1280x720/clip.mp4",
                    "width": 1280,
                    "height": 720,
                    "duration": 42,
                    "thumbnail_url": "https://pbs.twimg.com/ext_tw_video_thumb/1.jpg"
                }]
            }
        }
    })";
    auto tw = SocialMediaExtractor::parse_twitter_fx_json(tw_json, "https://x.com/velox/status/1899999999999999");
    REQUIRE(tw.has_value());
    REQUIRE(tw->author == "VELOX Studio");
    REQUIRE(tw->formats.size() == 1);
    REQUIRE(tw->formats[0].height == 720);

    // Reddit JSON parser (video + adaptive DASH audio)
    const std::string rd_json = R"([{
        "data": {
            "children": [{
                "data": {
                    "id": "r123",
                    "title": "Cool Demo Clip",
                    "author": "kayra",
                    "subreddit_name_prefixed": "r/programming",
                    "secure_media": {
                        "reddit_video": {
                            "fallback_url": "https://v.redd.it/abc123/DASH_720.mp4?source=fallback",
                            "width": 1280,
                            "height": 720,
                            "duration": 18,
                            "has_audio": true
                        }
                    }
                }
            }]
        }
    }])";
    auto rd = SocialMediaExtractor::parse_reddit_json(
        rd_json,
        "https://www.reddit.com/r/programming/comments/r123/demo/",
        "https://v.redd.it/abc123/DASH_AUDIO_128.mp4");
    REQUIRE(rd.has_value());
    REQUIRE(rd->title == "Cool Demo Clip");
    REQUIRE(rd->formats.size() == 2); // DASH_720 video + DASH_AUDIO_128 audio
}

TEST_CASE("MusicServices metadata cleaning, classifier, LRC lyrics, SponsorBlock and bulk importer", "[music]") {
    auto [t1, a1] = clean_display_metadata("Nirvana - Smells Like Teen Spirit (Official Music Video)", "NirvanaVEVO");
    REQUIRE(t1 == "Smells Like Teen Spirit");
    REQUIRE(a1 == "Nirvana");

    auto [t2, a2] = clean_display_metadata("Prensesin Uykusuyum", "Redd - Topic");
    REQUIRE(t2 == "Prensesin Uykusuyum");
    REQUIRE(a2 == "Redd");

    REQUIRE(is_likely_music_track("Prensesin Uykusuyum", "Redd - Topic", 266));
    REQUIRE_FALSE(is_likely_music_track("Minecraft Survival Episode 42 Gameplay", "GamingChannel", 1840));
    REQUIRE_FALSE(is_likely_music_track("Podcast #190 Full Interview", "TechTalk", 3600));

    // LRC parser + active lyric index
    const auto lines = parse_lrc_text("[00:05.50] First line\n[00:12.00] Second line\n[01:02.25] Third line\n");
    REQUIRE(lines.size() == 3);
    REQUIRE(lines[0].time_ms == 5500);
    REQUIRE(lines[2].time_ms == 62250);
    REQUIRE(active_lyric_index(lines, 3000) == -1);
    REQUIRE(active_lyric_index(lines, 6000) == 0);
    REQUIRE(active_lyric_index(lines, 15000) == 1);
    REQUIRE(active_lyric_index(lines, 70000) == 2);

    // SponsorBlock JSON parser
    const auto segs = parse_sponsor_segments_json(R"([
        {"category": "sponsor", "segment": [12.5, 45.0]},
        {"category": "intro", "segment": [0.0, 8.2]}
    ])");
    REQUIRE(segs.size() == 2);
    REQUIRE(segs[0].category == "intro"); // sorted by start_ms
    REQUIRE(segs[0].end_ms == 8200);
    REQUIRE(segs[1].start_ms == 12500);

    // Spotify / .m3u / Plain Text Bulk Importer
    const auto queries = parse_bulk_playlist_text(
        "#EXTM3U\n"
        "#EXTINF:240,Redd - Prensesin Uykusuyum\n"
        "C:\\Music\\redd.mp3\n"
        "1. Nirvana - Smells Like Teen Spirit\n");
    REQUIRE(queries.size() == 2);
    REQUIRE(queries[0] == "Redd - Prensesin Uykusuyum");
    REQUIRE(queries[1] == "Nirvana - Smells Like Teen Spirit");

    const auto csv_queries = parse_bulk_playlist_text(
        "Track Name,Artist Name(s),Album Name\n"
        "\"Back to Black\",\"Amy Winehouse\",\"Back to Black\"\n");
    REQUIRE(csv_queries.size() == 1);
    REQUIRE(csv_queries[0] == "Amy Winehouse - Back to Black");

    // Related artists extraction
    std::vector<SearchTrack> tracks = {
        {"id1", "Song A", "Redd", "3:30", 210, "https://img/1.jpg", ""},
        {"id2", "Song B", "Duman", "4:10", 250, "https://img/2.jpg", ""},
        {"id3", "Song C", "Mor ve Otesi", "3:50", 230, "https://img/3.jpg", ""},
        {"id4", "Song D", "Duman", "3:40", 220, "https://img/4.jpg", ""}
    };
    const auto related = extract_related_artists("Redd", tracks, 5);
    REQUIRE(related.size() == 2);
    REQUIRE(related[0].name == "Duman");
    REQUIRE(related[1].name == "Mor ve Otesi");
}

TEST_CASE("MusicLibrary atomic persistence, soft-delete undo, playlists, stats and backup", "[library]") {
    ScopedTempDir tmp("musiclib");
    const auto lib_path = tmp.path / "velox_library.json";

    {
        MusicLibrary lib(lib_path);
        LibraryTrack t;
        t.id = "yt_abc12345678";
        t.video_id = "abc12345678";
        t.title = "Prensesin Uykusuyum";
        t.artist = "Redd";
        t.duration_seconds = 266;
        lib.upsert_track(t);
        REQUIRE(lib.toggle_like(t.video_id));
        REQUIRE(lib.is_liked(t.video_id));

        auto pl = lib.create_playlist("Gece Listesi");
        lib.add_track_to_playlist(pl.id, t.id);
        lib.record_play_start(t);
        lib.add_listened_seconds(t, 120);
        lib.update_profile("Kayra", "VELOX Studio", "");

        // Soft delete + Undo restore
        auto detached = lib.detach_for_undo(t.id);
        REQUIRE(detached.has_value());
        REQUIRE(lib.tracks().empty());
        lib.restore_detached(*detached);
        REQUIRE(lib.tracks().size() == 1);
        REQUIRE(lib.playlists()[0].track_ids.size() == 1);
    }

    // Reload from disk and verify atomic JSON persistence
    MusicLibrary reloaded(lib_path);
    REQUIRE(reloaded.tracks().size() == 1);
    REQUIRE(reloaded.tracks()[0].title == "Prensesin Uykusuyum");
    REQUIRE(reloaded.is_liked("abc12345678"));
    REQUIRE(reloaded.playlists().size() == 1);
    REQUIRE(reloaded.stats().total_plays == 1);
    REQUIRE(reloaded.stats().total_listened_seconds == 120);
    REQUIRE(reloaded.profile().name == "Kayra");

    // Export and import backup JSON
    const std::string backup = reloaded.export_backup_json();
    const auto lib2_path = tmp.path / "velox_library_restore.json";
    MusicLibrary lib2(lib2_path);
    auto imp = lib2.import_backup_json(backup);
    REQUIRE(imp.has_value());
    REQUIRE(*imp >= 3); // track + liked_id + playlist
    REQUIRE(lib2.tracks().size() == 1);
    REQUIRE(lib2.is_liked("abc12345678"));
    REQUIRE(lib2.playlists().size() == 1);
}

TEST_CASE("LanSyncServer PIN security, VELOX Connect remote/handoff, filename sanitization, and live HTTP loopback", "[lansync]") {
    const std::string pin = LanSyncServer::generate_pin();
    REQUIRE(pin.size() == 4);
    const std::string safe = LanSyncServer::sanitize_upload_filename("../../etc/passwd");
    REQUIRE(safe.find('/') == std::string::npos);
    REQUIRE(safe.find('\\') == std::string::npos);
    REQUIRE_FALSE(safe.starts_with('.'));
    REQUIRE(LanSyncServer::sanitize_upload_filename("Redd - Song.m4a") == "Redd - Song.m4a");

    ScopedTempDir tmp("lansync");
    MusicLibrary lib(tmp.path / "lib.json");
    LanSyncServer srv(lib, tmp.path / "dl");
    srv.set_custom_pin("4829");
    std::string last_action;
    std::int64_t last_pos = -1;
    double last_vol = -1.0;
    srv.set_connect_callbacks(
        [&]() {
            ConnectPlaybackState s;
            s.has_track = true;
            s.is_playing = true;
            s.position_ms = 84000;
            s.duration_ms = 210000;
            s.volume = 0.75f;
            s.video_id = "dQw4w9WgXcQ";
            s.title = "Never Gonna Give You Up";
            s.artist = "Rick Astley";
            return s;
        },
        [&](const std::string& action, std::int64_t arg_i64, double arg_f64, const std::string&) {
            last_action = action;
            last_pos = arg_i64;
            last_vol = arg_f64;
            return true;
        });

    REQUIRE(srv.start(48739));
    const auto st = srv.status();
    REQUIRE(st.running);
    REQUIRE(st.pin == "4829");

    HttpClient hc;
    // Wrong PIN must be rejected with 401
    auto bad = hc.get("http://127.0.0.1:48739/api/ping", {{"X-Velox-Pin", "000000"}});
    REQUIRE(bad.has_value());
    REQUIRE(bad->status_code == 401);

    // Valid PIN must return 200 OK JSON
    auto good = hc.get("http://127.0.0.1:48739/api/ping", {{"X-Velox-Pin", st.pin}});
    REQUIRE(good.has_value());
    REQUIRE(good->status_code == 200);
    REQUIRE(good->body.find("\"ok\":true") != std::string::npos);
    REQUIRE(good->body.find("\"connect_supported\":true") != std::string::npos);

    // VELOX Connect: live playback telemetry + remote command + phone->PC millisecond handoff
    auto cstate = hc.get("http://127.0.0.1:48739/api/connect/state", {{"X-Velox-Pin", st.pin}});
    REQUIRE(cstate.has_value());
    REQUIRE(cstate->status_code == 200);
    REQUIRE(cstate->body.find("dQw4w9WgXcQ") != std::string::npos);

    auto ccmd = hc.post_json(
        "http://127.0.0.1:48739/api/connect/command",
        R"({"action":"volume","volume":0.55})",
        {{"X-Velox-Pin", st.pin}});
    REQUIRE(ccmd.has_value());
    REQUIRE(ccmd->status_code == 200);
    REQUIRE(last_action == "volume");
    REQUIRE(last_vol == Catch::Approx(0.55));

    auto chandoff = hc.post_json(
        "http://127.0.0.1:48739/api/connect/handoff-to-pc",
        R"({"video_id":"abc12345678","title":"Mesela Yani","artist":"Kayra","position_ms":91500,"auto_play":true})",
        {{"X-Velox-Pin", st.pin}});
    REQUIRE(chandoff.has_value());
    REQUIRE(chandoff->status_code == 200);
    REQUIRE(last_action == "handoff_to_pc");
    REQUIRE(last_pos == 91500);

    // Rotate PIN dynamically
    const std::string rotated = srv.rotate_pin();
    REQUIRE(rotated.size() == 4);
    srv.set_custom_pin(st.pin);

    // Bidirectional playlist/likes metadata sync via POST /api/sync-meta
    auto meta_resp = hc.post_json(
        "http://127.0.0.1:48739/api/sync-meta",
        R"({"schema_version":1,"liked_ids":["vid12345678"],"playlists":[{"id":"pl1","name":"Yolculuk","track_ids":["yt_vid12345678"]}]})",
        {{"X-Velox-Pin", st.pin}});
    REQUIRE(meta_resp.has_value());
    REQUIRE(meta_resp->status_code == 200);
    REQUIRE(lib.is_liked("vid12345678"));
    REQUIRE(lib.playlists().size() == 1);

    // Optional general file transfer must be disabled by default (403)
    auto ft_off = hc.get("http://127.0.0.1:48739/api/files", {{"X-Velox-Pin", st.pin}});
    REQUIRE(ft_off.has_value());
    REQUIRE(ft_off->status_code == 403);

    // Enable optional file transfer and test SHA-256 verified .kdbx upload + rolling .bak overwrite!
    srv.set_transfer_dir(tmp.path / "transfer");
    srv.set_file_transfer_enabled(true);
    const std::string vault_v1 = "KDBX_VAULT_BINARY_PAYLOAD_V1";
    const std::string sha_v1 = LanSyncServer::compute_bytes_sha256(vault_v1);
    REQUIRE(sha_v1.size() == 64);

    // Bad SHA-256 must be rejected with 422
    HttpRequest bad_up;
    bad_up.url = "http://127.0.0.1:48739/api/files/upload";
    bad_up.method = "POST";
    bad_up.body = vault_v1;
    bad_up.headers = {
        {"X-Velox-Pin", st.pin},
        {"X-Velox-Filename", "vault.kdbx"},
        {"X-Velox-Sha256", "0000000000000000000000000000000000000000000000000000000000000000"}
    };
    auto r_bad = hc.request(bad_up);
    REQUIRE(r_bad.has_value());
    REQUIRE(r_bad->status_code == 422);

    // Valid SHA-256 upload v1 -> 200 OK
    HttpRequest up1 = bad_up;
    up1.headers["X-Velox-Sha256"] = sha_v1;
    auto r_up1 = hc.request(up1);
    REQUIRE(r_up1.has_value());
    REQUIRE(r_up1->status_code == 200);
    REQUIRE(srv.list_transfer_files().size() == 1);
    REQUIRE(srv.list_transfer_files()[0].sha256 == sha_v1);

    // Overwrite v2 -> 200 OK + automatic rolling .bak created in .velox_backups!
    const std::string vault_v2 = "KDBX_VAULT_BINARY_PAYLOAD_V2_UPDATED";
    const std::string sha_v2 = LanSyncServer::compute_bytes_sha256(vault_v2);
    HttpRequest up2 = up1;
    up2.body = vault_v2;
    up2.headers["X-Velox-Sha256"] = sha_v2;
    auto r_up2 = hc.request(up2);
    REQUIRE(r_up2.has_value());
    REQUIRE(r_up2->status_code == 200);
    REQUIRE(r_up2->body.find("\"backed_up\":true") != std::string::npos);
    REQUIRE(std::filesystem::exists(tmp.path / "transfer" / ".velox_backups"));

    // Download back and verify exact bytes & X-Velox-Sha256 header
    auto dl = hc.get("http://127.0.0.1:48739/api/files/download/vault.kdbx", {{"X-Velox-Pin", st.pin}});
    REQUIRE(dl.has_value());
    REQUIRE(dl->status_code == 200);
    REQUIRE(dl->body == vault_v2);
    REQUIRE(dl->header("x-velox-sha256").value_or("") == sha_v2);

    // Security checks: constant-time compare, RFC 1918 IPv4 guard, and 5-attempt brute-force lockout (429)
    REQUIRE(LanSyncServer::constant_time_equals("482910", "482910"));
    REQUIRE_FALSE(LanSyncServer::constant_time_equals("482910", "482911"));
    REQUIRE(LanSyncServer::is_private_lan_ipv4("192.168.1.42"));
    REQUIRE(LanSyncServer::is_private_lan_ipv4("10.0.0.5"));
    REQUIRE(LanSyncServer::is_private_lan_ipv4("172.16.25.1"));
    REQUIRE(LanSyncServer::is_private_lan_ipv4("127.0.0.1"));
    REQUIRE_FALSE(LanSyncServer::is_private_lan_ipv4("8.8.8.8"));
    REQUIRE_FALSE(LanSyncServer::is_private_lan_ipv4("172.32.0.1"));

    for (int attempt = 0; attempt < 5; ++attempt) {
        auto r = hc.get("http://127.0.0.1:48739/api/ping", {{"X-Velox-Pin", "999999"}});
        REQUIRE(r.has_value());
        REQUIRE(r->status_code == 401);
    }
    auto locked = hc.get("http://127.0.0.1:48739/api/ping", {{"X-Velox-Pin", st.pin}});
    REQUIRE(locked.has_value());
    REQUIRE(locked->status_code == 429);

    srv.stop();
    REQUIRE_FALSE(srv.is_running());
}

TEST_CASE("MusicLibrary playlist rename and single-track removal persist atomically", "[music_library]") {
    ScopedTempDir tmp("playlist_rename");
    const auto lib_path = tmp.path / "music_library.json";
    {
        MusicLibrary lib(lib_path);
        LibraryTrack t1;
        t1.id = "t_1";
        t1.video_id = "dQw4w9WgXcQ";
        t1.title = "Track One";
        t1.artist = "Artist A";
        LibraryTrack t2;
        t2.id = "t_2";
        t2.video_id = "jNQXAC9IVRw";
        t2.title = "Track Two";
        t2.artist = "Artist B";
        lib.upsert_track(t1);
        lib.upsert_track(t2);

        auto pl = lib.create_playlist("Morning");
        lib.add_track_to_playlist(pl.id, "t_1");
        lib.add_track_to_playlist(pl.id, "t_2");
        REQUIRE(lib.rename_playlist(pl.id, "Night Drive"));
        REQUIRE_FALSE(lib.rename_playlist(pl.id, ""));
        lib.remove_track_from_playlist(pl.id, "t_1");
    }

    MusicLibrary reloaded(lib_path);
    const auto pls = reloaded.playlists();
    REQUIRE(pls.size() == 1);
    REQUIRE(pls[0].name == "Night Drive");
    REQUIRE(pls[0].track_ids.size() == 1);
    REQUIRE(pls[0].track_ids[0] == "t_2");
}

TEST_CASE("TogetherSyncClient URL normalization, NTP clock offset & drift math", "[together_sync]") {
    REQUIRE(TogetherSyncClient::normalize_http_base_url("wss://sync.example.com/velox-sync/") ==
            "https://sync.example.com/velox-sync");
    REQUIRE(TogetherSyncClient::normalize_http_base_url("ws://192.0.2.10:8765/") ==
            "http://192.0.2.10:8765");
    REQUIRE(TogetherSyncClient::normalize_http_base_url("sync.example.com/velox-sync") ==
            "https://sync.example.com/velox-sync");
    REQUIRE(TogetherSyncClient::normalize_http_base_url("192.0.2.10:8765") ==
            "http://192.0.2.10:8765");

    const auto [rtt, off] = TogetherSyncClient::compute_clock_offset(1000, 1080, 2040);
    REQUIRE(rtt == 80);
    REQUIRE(off == 1000);

    // Expected position advances while playing, stays fixed while paused
    REQUIRE(TogetherSyncClient::compute_expected_position_ms(30000, true, 5000, 4500, 1000) == 30500);
    REQUIRE(TogetherSyncClient::compute_expected_position_ms(30000, false, 5000, 4500, 1000) == 30000);

    REQUIRE_FALSE(TogetherSyncClient::should_correct_drift(30250, 30500));
    REQUIRE(TogetherSyncClient::should_correct_drift(29900, 30500));

    // Jam invite URL builder & smart room code parser (ignores port digits like :8765!)
    REQUIRE(TogetherSyncClient::build_jam_invite_url("wss://sync.example.com/velox-sync", "482910") ==
            "https://sync.example.com/velox-sync/join/482910");
    REQUIRE(TogetherSyncClient::extract_room_code("http://192.0.2.10:8765/join/482910") == "482910");
    REQUIRE(TogetherSyncClient::extract_room_code("velox://jam?room=918273&server=wss%3A%2F%2Fsync.example.com") == "918273");
    REQUIRE(TogetherSyncClient::extract_room_code("482 910") == "482910");
}
