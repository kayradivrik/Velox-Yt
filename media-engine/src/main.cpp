#include "cli/console_ui.hpp"
#include "core/config.hpp"
#include "core/downloader.hpp"
#include "core/extractor.hpp"
#include "core/http_client.hpp"
#include "core/i18n.hpp"
#include "core/logger.hpp"
#include "core/muxer.hpp"
#include "core/stream_manifest.hpp"
#include "core/updater.hpp"

#include <algorithm>
#include <csignal>
#include <cstring>
#include <filesystem>
#include <format>
#include <fstream>
#include <iostream>
#include <memory>
#include <stop_token>
#include <string>
#include <string_view>
#include <vector>

namespace {

std::stop_source g_stop_source;

void handle_signal(int) {
    g_stop_source.request_stop();
}

struct CliOptions {
    std::string url;
    std::filesystem::path output_dir{std::filesystem::current_path()};
    std::string output_filename;
    media::core::QualityPreference quality{media::core::QualityPreference::P1080};
    media::core::AudioOutputFormat audio_format{media::core::AudioOutputFormat::Original};
    media::core::FileCollisionPolicy collision{media::core::FileCollisionPolicy::AutoRename};
    std::size_t threads{8};
    std::uint64_t rate_limit_bps{0};
    std::string proxy;
    std::string cookies_file;
    std::string playlist_items;
    std::string subtitle_lang;
    std::filesystem::path config_path;
    std::filesystem::path log_file;
    std::string language{"en"};
    std::string github_repo{"kayradivrik/Velox-Yt"};
    bool verbose{false};
    bool save_config{false};
    bool check_update{false};
    bool show_version{false};
    bool embed_thumbnail{true};
    bool embed_chapters{true};
    bool enable_resume{true};
    bool list_formats{false};
    bool show_help{false};
};

void print_usage() {
    std::cout
        << "Usage:\n"
        << "  velox <URL> [options]\n\n"
        << "Options:\n"
        << "  -q, --quality <val>        1080p (default), best/max, 4k, 1440p, 720p, 480p, 360p, audio\n"
        << "  --audio-format <fmt>       Audio transcode format: original, mp3, flac, opus\n"
        << "  -o, --output <path>        Output directory or file path (default: saved or current dir)\n"
        << "  -t, --threads <N>          Concurrent Range/Segment workers (default: 8)\n"
        << "  -r, --rate-limit <speed>   Bandwidth cap (e.g. 5M, 500K, 1.5MB; 0 = unlimited)\n"
        << "  --playlist-items <range>   Playlist/Channel selection (e.g. 1-10, 1,3,5-8)\n"
        << "  --sub-lang <code>          Download & embed subtitle language (e.g. en, tr, auto)\n"
        << "  --overwrite                Overwrite existing files instead of auto-renaming (1)\n"
        << "  --skip-existing            Skip download if target file already exists\n"
        << "  --no-resume                Disable .velox.part/.velox.meta persistent resume\n"
        << "  --no-embed-thumb           Do not embed thumbnail cover art\n"
        << "  --no-embed-chapters        Do not embed video chapters\n"
        << "  -p, --proxy <url>          HTTP/HTTPS/SOCKS5 proxy URL\n"
        << "  -c, --cookies <file>       Netscape cookies file path\n"
        << "  --config <file>            Custom velox.json config path\n"
        << "  --lang <code>              UI/CLI language: en (default), tr, de, es, fr, pt, it, ru\n"
        << "  --save-config              Persist current options to velox.json\n"
        << "  -v, --verbose              Enable debug logging to stderr and log file\n"
        << "  --log-file <path>          Write rotating diagnostic logs to specified file\n"
        << "  --check-update             Check GitHub Releases for a newer VELOX version\n"
        << "  --version                  Print VELOX engine version\n"
        << "  -F, --list-formats         List all available formats, subtitles & chapters\n"
        << "  -h, --help                 Show this help message\n\n"
        << "Examples:\n"
        << "  velox \"https://www.youtube.com/watch?v=aqz-KE-bpKQ\" -q 1080p -r 10M\n"
        << "  velox \"https://www.youtube.com/watch?v=aqz-KE-bpKQ\" -q audio --audio-format mp3\n"
        << "  velox \"https://www.youtube.com/playlist?list=...\" --playlist-items 1-5\n"
        << "  velox \"https://example.com/live/master.m3u8\" -q 1080p --verbose\n";
}

media::core::Result<CliOptions> parse_args(int argc, char* argv[], const media::core::VeloxConfig& base_cfg) {
    CliOptions opts;
    if (!base_cfg.output_dir.empty()) opts.output_dir = base_cfg.output_dir;
    if (auto q = media::core::parse_quality_preference(base_cfg.default_quality)) opts.quality = *q;
    if (auto af = media::core::parse_audio_output_format(base_cfg.audio_format)) opts.audio_format = *af;
    opts.threads = base_cfg.threads;
    opts.rate_limit_bps = base_cfg.rate_limit_bps;
    opts.collision = base_cfg.collision_policy;
    opts.proxy = base_cfg.proxy_url;
    opts.cookies_file = base_cfg.cookie_file;
    opts.embed_thumbnail = base_cfg.embed_thumbnail;
    opts.embed_chapters = base_cfg.embed_chapters;
    opts.enable_resume = base_cfg.enable_resume;
    opts.language = base_cfg.language;
    opts.github_repo = base_cfg.github_repo;

    for (int i = 1; i < argc; ++i) {
        std::string_view arg(argv[i]);
        if (arg == "-h" || arg == "--help") { opts.show_help = true; return opts; }
        if (arg == "--version") { opts.show_version = true; return opts; }
        if (arg == "--check-update") { opts.check_update = true; continue; }
        if (arg == "-v" || arg == "--verbose") { opts.verbose = true; continue; }
        if (arg == "--save-config") { opts.save_config = true; continue; }
        if (arg == "-F" || arg == "--list-formats") { opts.list_formats = true; continue; }
        if (arg == "--overwrite") { opts.collision = media::core::FileCollisionPolicy::Overwrite; continue; }
        if (arg == "--skip-existing") { opts.collision = media::core::FileCollisionPolicy::SkipExisting; continue; }
        if (arg == "--no-resume") { opts.enable_resume = false; continue; }
        if (arg == "--no-embed-thumb") { opts.embed_thumbnail = false; continue; }
        if (arg == "--no-embed-chapters") { opts.embed_chapters = false; continue; }
        if (arg == "--config" && i + 1 < argc) { opts.config_path = argv[++i]; continue; }
        if (arg == "--lang" && i + 1 < argc) { opts.language = argv[++i]; continue; }
        if (arg == "--log-file" && i + 1 < argc) { opts.log_file = argv[++i]; continue; }

        if ((arg == "-q" || arg == "--quality") && i + 1 < argc) {
            auto q = media::core::parse_quality_preference(argv[++i]);
            if (!q) {
                return media::core::make_error(media::core::ErrorCode::InvalidArgument,
                                               std::format("Invalid quality: '{}'", argv[i]));
            }
            opts.quality = *q;
            continue;
        }
        if (arg == "--audio-format" && i + 1 < argc) {
            auto af = media::core::parse_audio_output_format(argv[++i]);
            if (!af) {
                return media::core::make_error(media::core::ErrorCode::InvalidArgument,
                                               std::format("Invalid audio format: '{}'", argv[i]));
            }
            opts.audio_format = *af;
            continue;
        }
        if ((arg == "-r" || arg == "--rate-limit") && i + 1 < argc) {
            auto rl = media::core::TokenBucketLimiter::parse_rate_limit(argv[++i]);
            if (!rl) {
                return media::core::make_error(media::core::ErrorCode::InvalidArgument,
                                               std::format("Invalid rate limit: '{}'", argv[i]));
            }
            opts.rate_limit_bps = *rl;
            continue;
        }
        if (arg == "--playlist-items" && i + 1 < argc) { opts.playlist_items = argv[++i]; continue; }
        if (arg == "--sub-lang" && i + 1 < argc) { opts.subtitle_lang = argv[++i]; continue; }
        if ((arg == "-o" || arg == "--output") && i + 1 < argc) {
            std::filesystem::path p(argv[++i]);
            if (p.has_extension() && !std::filesystem::is_directory(p)) {
                opts.output_dir = p.has_parent_path() ? p.parent_path() : std::filesystem::current_path();
                opts.output_filename = p.filename().string();
            } else {
                opts.output_dir = p;
            }
            continue;
        }
        if ((arg == "-t" || arg == "--threads") && i + 1 < argc) {
            try {
                const long n = std::stol(argv[++i]);
                if (n < 1 || n > 64) {
                    return media::core::make_error(media::core::ErrorCode::InvalidArgument,
                                                   "Threads must be between 1 and 64");
                }
                opts.threads = static_cast<std::size_t>(n);
            } catch (...) {
                return media::core::make_error(media::core::ErrorCode::InvalidArgument, "Invalid thread count");
            }
            continue;
        }
        if ((arg == "-p" || arg == "--proxy") && i + 1 < argc) { opts.proxy = argv[++i]; continue; }
        if ((arg == "-c" || arg == "--cookies") && i + 1 < argc) { opts.cookies_file = argv[++i]; continue; }
        if (!arg.starts_with("-") && opts.url.empty()) { opts.url = std::string(arg); continue; }

        return media::core::make_error(media::core::ErrorCode::InvalidArgument,
                                       std::format("Unknown or incomplete argument: '{}'", arg));
    }

    if (opts.url.empty() && !opts.show_help && !opts.check_update && !opts.save_config && !opts.show_version) {
        opts.show_help = true;
    }
    return opts;
}

int max_height_for_pref(media::core::QualityPreference p) {
    switch (p) {
        case media::core::QualityPreference::Best:  return 99999;
        case media::core::QualityPreference::P2160: return 2160;
        case media::core::QualityPreference::P1440: return 1440;
        case media::core::QualityPreference::P1080: return 1080;
        case media::core::QualityPreference::P720:  return 720;
        case media::core::QualityPreference::P480:  return 480;
        case media::core::QualityPreference::P360:  return 360;
        case media::core::QualityPreference::AudioOnly: return 0;
    }
    return 1080;
}

int process_single_url(const std::string& url,
                       const CliOptions& opts,
                       const media::core::HttpClient& http,
                       const media::core::ExtractorRegistry& registry,
                       std::shared_ptr<media::core::TokenBucketLimiter> limiter,
                       media::cli::ConsoleUI& ui) {
    const auto stop = g_stop_source.get_token();
    ui.print_info(std::format("{}: {}", media::core::tr(media::core::StrKey::CliExtracting), url));
    auto media_res = registry.extract(url, stop);
    if (!media_res) {
        ui.print_error(std::format("Extraction failed: {}", media_res.error().to_string()));
        return 1;
    }

    const auto& info = *media_res;
    ui.print_media_summary(info);

    if (opts.list_formats) {
        ui.print_formats_table(info);
        if (!info.subtitles.empty()) {
            std::string subs = "Subtitles : ";
            for (std::size_t i = 0; i < info.subtitles.size() && i < 12; ++i) {
                if (i > 0) subs += ", ";
                subs += std::format("{} ({})", info.subtitles[i].lang_code, info.subtitles[i].name);
            }
            ui.print_info(subs);
        }
        if (!info.chapters.empty()) {
            ui.print_info(std::format("Chapters  : {} markers detected", info.chapters.size()));
        }
        return 0;
    }

    auto sel_res = info.select_streams(opts.quality);
    if (!sel_res) {
        ui.print_error(sel_res.error().to_string());
        return 1;
    }
    const auto& sel = *sel_res;

    const bool is_audio_transcode =
        (!sel.video.has_value() && opts.audio_format != media::core::AudioOutputFormat::Original);
    const std::string out_ext = is_audio_transcode
        ? media::core::audio_format_extension(opts.audio_format)
        : sel.output_extension;

    const std::string base_name = media::core::sanitize_filename(info.title);
    const std::filesystem::path desired_path =
        opts.output_filename.empty()
            ? (opts.output_dir / media::core::utf8_to_path(std::format("{}.{}", base_name, out_ext)))
            : (opts.output_dir / media::core::utf8_to_path(opts.output_filename));

    auto resolved_opt = media::core::resolve_output_path(desired_path, opts.collision);
    if (!resolved_opt) {
        ui.print_warning(std::format("{}: {}", media::core::tr(media::core::StrKey::CliSkippingExisting), desired_path.string()));
        return 0;
    }
    const std::filesystem::path final_path = *resolved_opt;

    // Prepare rich container metadata (Title, Artist, Cover Art, Chapters, Subtitles)
    media::core::MuxMetadata meta;
    meta.title = info.title;
    meta.artist = info.author;
    meta.comment = info.source_url;
    if (opts.embed_chapters) {
        meta.chapters = info.chapters;
    }
    if (opts.embed_thumbnail && !info.thumbnail_url.empty()) {
        if (auto tres = http.get(info.thumbnail_url, {}, stop);
            tres && tres->status_code == 200 && !tres->body.empty()) {
            meta.thumbnail_bytes.resize(tres->body.size());
            std::memcpy(meta.thumbnail_bytes.data(), tres->body.data(), tres->body.size());
        }
    }

    std::filesystem::path temp_sub_file;
    if (!opts.subtitle_lang.empty() && !info.subtitles.empty()) {
        const media::core::SubtitleTrack* chosen_sub = nullptr;
        for (const auto& st : info.subtitles) {
            if (opts.subtitle_lang == "auto" || st.lang_code.starts_with(opts.subtitle_lang)) {
                chosen_sub = &st;
                if (!st.is_auto_generated) break;
            }
        }
        if (chosen_sub) {
            if (auto sres = http.get(chosen_sub->url, {}, stop);
                sres && sres->status_code == 200 && !sres->body.empty()) {
                temp_sub_file = final_path.parent_path() /
                                std::format(".velox_{}.tmp.vtt", base_name);
                std::ofstream sf(temp_sub_file, std::ios::binary | std::ios::trunc);
                if (sf) {
                    sf.write(sres->body.data(), static_cast<std::streamsize>(sres->body.size()));
                    meta.subtitle_path = temp_sub_file;
                    meta.subtitle_lang = chosen_sub->lang_code;
                    ui.print_info(std::format("Embedding subtitle track: {} ({})",
                                              chosen_sub->name, chosen_sub->lang_code));
                }
            }
        }
    }

    struct SubGuard {
        std::filesystem::path p;
        ~SubGuard() {
            if (!p.empty()) { std::error_code ec; std::filesystem::remove(p, ec); }
        }
    } sub_guard{temp_sub_file};

    // Case A: HLS (.m3u8) or DASH (.mpd) manifest download
    const auto* primary_fmt = sel.video.has_value() ? &(*sel.video) : &(*sel.audio);
    if (primary_fmt->manifest_kind != media::core::ManifestKind::None) {
        ui.print_info(std::format("Downloading {} manifest segments in parallel ({} threads)...",
                                  primary_fmt->manifest_kind == media::core::ManifestKind::HlsM3u8 ? "HLS" : "DASH",
                                  opts.threads));
        media::core::ManifestDownloader mdown(http);
        media::core::ManifestDownloadTask mtask;
        mtask.manifest_url = primary_fmt->url;
        mtask.kind = primary_fmt->manifest_kind;
        mtask.output_path = final_path;
        mtask.label = primary_fmt->manifest_kind == media::core::ManifestKind::HlsM3u8 ? "HLS" : "DASH";
        mtask.max_height = max_height_for_pref(opts.quality);
        mtask.headers = primary_fmt->request_headers;
        mtask.user_agent_override = primary_fmt->user_agent_override;
        mtask.num_threads = opts.threads;
        mtask.shared_limiter = limiter;

        auto dl = mdown.download(
            mtask,
            [&ui](const media::core::DownloadProgress& p) { ui.render_progress(p); },
            stop);
        ui.finish_progress_line();
        if (!dl) {
            ui.print_error(std::format("Manifest download failed: {}", dl.error().to_string()));
            return 1;
        }
        ui.print_success(std::format("Saved to: {}", dl->string()));
        return 0;
    }

    media::core::SegmentedDownloader downloader(http);
    const bool is_yt_source = media::core::YouTubeExtractor::extract_video_id(info.source_url).has_value();
    auto make_yt_refresh_cb = [&](const media::core::MediaFormat& target_fmt) -> media::core::StreamRefreshCallback {
        if (!is_yt_source) return {};
        return [&http, src_url = info.source_url, itag = target_fmt.itag, size = target_fmt.content_length,
                has_v = target_fmt.has_video, has_a = target_fmt.has_audio](
                   std::size_t attempt_idx, std::stop_token st) -> media::core::Result<media::core::RefreshedStream> {
            media::core::YouTubeExtractor yt(http);
            auto refreshed = yt.refresh_stream_format(src_url, itag, size, has_v, has_a, attempt_idx, st);
            if (!refreshed) return refreshed.error();
            return media::core::RefreshedStream{
                std::move(refreshed->url),
                std::move(refreshed->request_headers),
                std::move(refreshed->user_agent_override)
            };
        };
    };

    // Case B: Single stream (or Audio-only with optional MP3/FLAC/Opus transcode)
    if (!sel.needs_muxing) {
        const auto& fmt = *primary_fmt;
        ui.print_info(std::format("Selected stream: itag {} ({}x{} {}fps, {}, {})",
                                  fmt.itag, fmt.width, fmt.height, fmt.fps,
                                  fmt.video_codec.empty() ? fmt.audio_codec : fmt.video_codec,
                                  fmt.container));

        const bool needs_post = is_audio_transcode || !meta.thumbnail_bytes.empty() ||
                                !meta.chapters.empty() || !meta.subtitle_path.empty();
        const auto dl_target = needs_post
            ? (final_path.parent_path() / std::format(".{}.src.tmp.{}", base_name, fmt.container))
            : final_path;

        media::core::DownloadTask task;
        task.url = fmt.url;
        task.output_path = dl_target;
        task.label = sel.video.has_value() ? "Video" : "Audio";
        task.headers = fmt.request_headers;
        task.user_agent_override = fmt.user_agent_override;
        task.known_size = fmt.content_length;
        task.num_threads = opts.threads;
        task.max_concurrent_workers = is_yt_source ? 2 : opts.threads;
        task.target_chunk_size = 9ULL * 1024ULL * 1024ULL;
        task.range_request_delay_ms = is_yt_source ? 150 : 0;
        task.on_refresh_url = make_yt_refresh_cb(fmt);
        task.shared_limiter = limiter;
        task.enable_resume = opts.enable_resume;

        auto dl = downloader.download(
            task,
            [&ui](const media::core::DownloadProgress& p) { ui.render_progress(p); },
            stop);
        ui.finish_progress_line();
        if (!dl) {
            ui.print_error(std::format("Download failed: {}", dl.error().to_string()));
            return 1;
        }

        if (is_audio_transcode) {
            ui.print_info(std::format("Transcoding audio to {} (libavcodec + libswresample)...",
                                      out_ext));
            auto tr = media::core::MediaMuxer::transcode_audio(
                dl_target, final_path, opts.audio_format, meta, stop);
            std::error_code ec;
            std::filesystem::remove(dl_target, ec);
            if (!tr) {
                ui.print_error(std::format("Audio transcode failed: {}", tr.error().to_string()));
                return 1;
            }
            ui.print_success(std::format("Saved transcoded audio: {}", tr->string()));
            return 0;
        }

        if (needs_post) {
            auto rm = media::core::MediaMuxer::remux_single(dl_target, final_path, meta, stop);
            std::error_code ec;
            if (rm) {
                std::filesystem::remove(dl_target, ec);
                ui.print_success(std::format("Saved with metadata/cover: {}", rm->string()));
                return 0;
            }
            std::filesystem::rename(dl_target, final_path, ec);
        }

        ui.print_success(std::format("Saved to: {}", final_path.string()));
        return 0;
    }

    // Case C: Adaptive separate Video + Audio streams -> download both + lossless mux with metadata/chapters/cover/subs
    const auto& vfmt = *sel.video;
    const auto& afmt = *sel.audio;
    ui.print_info(std::format("Selected Video : itag {} ({}x{} @{}fps, {})",
                              vfmt.itag, vfmt.width, vfmt.height, vfmt.fps, vfmt.video_codec));
    ui.print_info(std::format("Selected Audio : itag {} ({}, {} kbps)",
                              afmt.itag, afmt.audio_codec, afmt.bitrate / 1000));

    const auto temp_video = final_path.parent_path() /
                            std::format(".{}.video.tmp.{}", base_name, vfmt.container);
    const auto temp_audio = final_path.parent_path() /
                            std::format(".{}.audio.tmp.{}", base_name, afmt.container);

    media::core::DownloadTask vtask;
    vtask.url = vfmt.url;
    vtask.output_path = temp_video;
    vtask.label = "Video";
    vtask.headers = vfmt.request_headers;
    vtask.user_agent_override = vfmt.user_agent_override;
    vtask.known_size = vfmt.content_length;
    vtask.num_threads = opts.threads;
    vtask.max_concurrent_workers = is_yt_source ? 2 : opts.threads;
    vtask.target_chunk_size = 9ULL * 1024ULL * 1024ULL;
    vtask.range_request_delay_ms = is_yt_source ? 150 : 0;
    vtask.on_refresh_url = make_yt_refresh_cb(vfmt);
    vtask.shared_limiter = limiter;
    vtask.enable_resume = opts.enable_resume;

    auto vdl = downloader.download(
        vtask,
        [&ui](const media::core::DownloadProgress& p) { ui.render_progress(p); },
        stop);
    ui.finish_progress_line();
    if (!vdl) {
        ui.print_error(std::format("Video download failed: {}", vdl.error().to_string()));
        return 1;
    }

    media::core::DownloadTask atask;
    atask.url = afmt.url;
    atask.output_path = temp_audio;
    atask.label = "Audio";
    atask.headers = afmt.request_headers;
    atask.user_agent_override = afmt.user_agent_override;
    atask.known_size = afmt.content_length;
    atask.num_threads = std::min<std::size_t>(opts.threads, 2);
    atask.max_concurrent_workers = 2;
    atask.target_chunk_size = 9ULL * 1024ULL * 1024ULL;
    atask.range_request_delay_ms = is_yt_source ? 150 : 0;
    atask.on_refresh_url = make_yt_refresh_cb(afmt);
    atask.shared_limiter = limiter;
    atask.enable_resume = opts.enable_resume;

    auto adl = downloader.download(
        atask,
        [&ui](const media::core::DownloadProgress& p) { ui.render_progress(p); },
        stop);
    ui.finish_progress_line();
    if (!adl) {
        ui.print_error(std::format("Audio download failed: {}", adl.error().to_string()));
        return 1;
    }

    ui.print_info(std::format("Muxing into {} (libavformat + metadata/chapters/cover)...",
                              final_path.filename().string()));
    auto mux_res = media::core::MediaMuxer::mux(temp_video, temp_audio, final_path, meta, stop);

    std::error_code ec;
    std::filesystem::remove(temp_video, ec);
    std::filesystem::remove(temp_audio, ec);

    if (!mux_res) {
        ui.print_error(std::format("Muxing failed: {}", mux_res.error().to_string()));
        return 1;
    }

    ui.print_success(std::format("Download & mux complete: {}", mux_res->string()));
    return 0;
}

} // namespace

int main(int argc, char* argv[]) {
    std::signal(SIGINT, handle_signal);
    std::signal(SIGTERM, handle_signal);

    media::cli::ConsoleUI ui;
    ui.print_banner();

    // Pre-scan for custom --config path before loading defaults
    std::filesystem::path custom_cfg_path;
    for (int i = 1; i + 1 < argc; ++i) {
        if (std::string_view(argv[i]) == "--config") {
            custom_cfg_path = argv[i + 1];
            break;
        }
    }
    auto loaded_cfg = media::core::VeloxConfig::load(custom_cfg_path);
    media::core::VeloxConfig base_cfg = loaded_cfg ? *loaded_cfg : media::core::VeloxConfig{};

    auto opts_res = parse_args(argc, argv, base_cfg);
    if (!opts_res) {
        ui.print_error(opts_res.error().to_string());
        print_usage();
        return 1;
    }
    const auto& opts = *opts_res;
    media::core::I18n::instance().set_language_code(opts.language);
    if (opts.show_version) {
        ui.print_info(std::format("VELOX Media Engine v{} (C++20 · HTTP/2 nghttp2 · QuickJS · FFmpeg libavformat)",
                                  media::core::kVeloxVersion));
        return 0;
    }
    if (opts.show_help) {
        print_usage();
        return 0;
    }

    // Configure structured rotating logger & crash minidump handler
    media::core::Logger::install_crash_handler();
    media::core::LoggerConfig lcfg;
    lcfg.min_level = opts.verbose ? media::core::LogLevel::Debug : media::core::LogLevel::Info;
    lcfg.console_echo = opts.verbose;
    lcfg.file_path = opts.log_file.empty() ? media::core::Logger::default_log_path() : opts.log_file;
    media::core::Logger::instance().configure(lcfg);
    media::core::Logger::instance().info("CLI", "VELOX v{} started (threads={}, rate_limit={})",
                                         media::core::kVeloxVersion, opts.threads, opts.rate_limit_bps);

    if (opts.save_config) {
        media::core::VeloxConfig to_save = base_cfg;
        to_save.language = std::string(media::core::I18n::instance().language_code());
        to_save.output_dir = opts.output_dir;
        to_save.threads = opts.threads;
        to_save.rate_limit_bps = opts.rate_limit_bps;
        to_save.collision_policy = opts.collision;
        to_save.proxy_url = opts.proxy;
        to_save.cookie_file = opts.cookies_file;
        to_save.embed_thumbnail = opts.embed_thumbnail;
        to_save.embed_chapters = opts.embed_chapters;
        to_save.enable_resume = opts.enable_resume;
        to_save.audio_format = media::core::audio_format_extension(opts.audio_format);
        if (auto sr = to_save.save(opts.config_path); !sr) {
            ui.print_error(std::format("Failed to save velox.json: {}", sr.error().to_string()));
            return 1;
        }
        ui.print_success(std::format("Configuration saved to: {}",
                                     (opts.config_path.empty() ? media::core::VeloxConfig::default_config_path()
                                                               : opts.config_path).string()));
        if (opts.url.empty() && !opts.check_update) return 0;
    }

    media::core::HttpConfig http_cfg;
    http_cfg.proxy_url = opts.proxy;
    http_cfg.cookie_file = opts.cookies_file;

    media::core::HttpClient http(std::move(http_cfg));

    if (opts.check_update) {
        ui.print_info(std::format("Checking GitHub Releases ({}) for updates...", opts.github_repo));
        media::core::UpdateChecker updater(http);
        auto up = updater.check_github_release(opts.github_repo, media::core::kVeloxVersion,
                                               g_stop_source.get_token());
        if (!up) {
            ui.print_warning(std::format("Update check unavailable: {}", up.error().to_string()));
        } else if (up->update_available) {
            ui.print_success(std::format("{}: v{} (v{}) — {}",
                                         media::core::tr(media::core::StrKey::CliNewVersion),
                                         up->latest_version, up->current_version, up->release_url));
        } else {
            ui.print_success(std::format("{} (v{}).",
                                         media::core::tr(media::core::StrKey::CliUpToDate),
                                         up->current_version));
        }
        if (opts.url.empty()) return 0;
    }
    media::core::ExtractorRegistry registry(http);
    auto limiter = (opts.rate_limit_bps > 0)
        ? std::make_shared<media::core::TokenBucketLimiter>(opts.rate_limit_bps)
        : nullptr;

    // Playlist / Channel handling when URL is a playlist/channel or --playlist-items is provided
    const bool is_pure_playlist =
        media::core::YouTubeExtractor::is_playlist_or_channel_url(opts.url) &&
        (!media::core::YouTubeExtractor::extract_video_id(opts.url).has_value() ||
         !opts.playlist_items.empty());

    if (is_pure_playlist) {
        media::core::YouTubeExtractor yt(http);
        ui.print_info(std::format("Resolving YouTube playlist / channel: {}", opts.url));
        auto pl_res = yt.extract_playlist(opts.url, g_stop_source.get_token());
        if (!pl_res) {
            ui.print_error(pl_res.error().to_string());
            return 1;
        }
        const auto& pl = *pl_res;
        const auto indices = media::core::parse_playlist_items(opts.playlist_items, pl.entries.size());
        ui.print_info(std::format("Playlist '{}' — {} total videos, processing {} selected item(s)",
                                  pl.title, pl.entries.size(), indices.size()));

        int failures = 0;
        std::size_t counter = 0;
        for (std::size_t idx : indices) {
            if (g_stop_source.stop_requested()) break;
            ++counter;
            const auto& entry = pl.entries[idx];
            ui.print_info(std::format("[{}/{}] {}", counter, indices.size(), entry.title));
            if (process_single_url(entry.url, opts, http, registry, limiter, ui) != 0) {
                ++failures;
            }
        }
        return failures == 0 ? 0 : 1;
    }

    return process_single_url(opts.url, opts, http, registry, limiter, ui);
}
