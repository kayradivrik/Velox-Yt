#include "core/config.hpp"

#include <nlohmann/json.hpp>

#include <algorithm>
#include <cstdlib>
#include <format>
#include <fstream>

namespace media::core {

using json = nlohmann::json;

namespace {

std::string policy_to_str(FileCollisionPolicy p) {
    switch (p) {
        case FileCollisionPolicy::Overwrite:    return "overwrite";
        case FileCollisionPolicy::SkipExisting: return "skip";
        case FileCollisionPolicy::AutoRename:
        default:                                return "auto_rename";
    }
}

FileCollisionPolicy str_to_policy(std::string_view s) {
    if (s == "overwrite") return FileCollisionPolicy::Overwrite;
    if (s == "skip" || s == "skip_existing") return FileCollisionPolicy::SkipExisting;
    return FileCollisionPolicy::AutoRename;
}

std::string post_action_to_str(PostQueueAction a) {
    switch (a) {
        case PostQueueAction::PlaySound:  return "sound";
        case PostQueueAction::SleepPC:    return "sleep";
        case PostQueueAction::ShutdownPC: return "shutdown";
        case PostQueueAction::None:
        default:                          return "none";
    }
}

PostQueueAction str_to_post_action(std::string_view s) {
    if (s == "sound") return PostQueueAction::PlaySound;
    if (s == "sleep") return PostQueueAction::SleepPC;
    if (s == "shutdown") return PostQueueAction::ShutdownPC;
    return PostQueueAction::None;
}

} // namespace

std::filesystem::path VeloxConfig::default_config_path() {
    // Portable mode: if velox.json exists in current working directory, use it
    std::error_code ec;
    const auto portable = std::filesystem::current_path() / "velox.json";
    if (std::filesystem::exists(portable, ec)) {
        return portable;
    }

#ifdef _WIN32
    if (const char* appdata = std::getenv("APPDATA"); appdata && *appdata) {
        return std::filesystem::path(appdata) / "VELOX" / "velox.json";
    }
#else
    if (const char* home = std::getenv("HOME"); home && *home) {
        return std::filesystem::path(home) / ".config" / "velox" / "velox.json";
    }
#endif
    return portable;
}

Result<VeloxConfig> VeloxConfig::load(const std::filesystem::path& path) {
    const auto target = path.empty() ? default_config_path() : path;
    VeloxConfig cfg;

    std::error_code ec;
    if (!std::filesystem::exists(target, ec)) {
        return cfg; // Fresh default configuration
    }

    std::ifstream in(target, std::ios::binary);
    if (!in) {
        return make_error(ErrorCode::IoError,
                          std::format("Cannot open config file: {}", target.string()));
    }

    json j;
    try {
        in >> j;
    } catch (const std::exception& ex) {
        return make_error(ErrorCode::ParseError,
                          std::format("Invalid JSON in '{}': {}", target.string(), ex.what()));
    }

    if (!j.is_object()) {
        return make_error(ErrorCode::ParseError, "Config root must be a JSON object");
    }

    cfg.language = j.value("language", cfg.language);
    cfg.theme = j.value("theme", cfg.theme);
    cfg.use_custom_accent = j.value("use_custom_accent", cfg.use_custom_accent);
    cfg.custom_accent_hex = j.value("custom_accent_hex", cfg.custom_accent_hex);
    if (cfg.custom_accent_hex.size() != 7 || cfg.custom_accent_hex[0] != '#') {
        cfg.custom_accent_hex = "#DC2626";
    }
    cfg.ui_scale = std::clamp(j.value("ui_scale", cfg.ui_scale), 0.85f, 1.35f);
    if (const std::string od = j.value("output_dir", ""); !od.empty()) {
        std::u8string u8(reinterpret_cast<const char8_t*>(od.data()), od.size());
        cfg.output_dir = std::filesystem::path(u8);
    }
    if (const std::string bg = j.value("bg_image_path", ""); !bg.empty()) {
        std::u8string u8(reinterpret_cast<const char8_t*>(bg.data()), bg.size());
        cfg.bg_image_path = std::filesystem::path(u8);
    }
    cfg.bg_image_opacity = std::clamp(j.value("bg_image_opacity", cfg.bg_image_opacity), 0.0f, 1.0f);
    cfg.surface_opacity = std::clamp(j.value("surface_opacity", cfg.surface_opacity), 0.45f, 1.0f);
    cfg.window_opacity = std::clamp(j.value("window_opacity", cfg.window_opacity), 0.50f, 1.0f);
    cfg.always_on_top = j.value("always_on_top", cfg.always_on_top);
    cfg.default_quality = j.value("default_quality", cfg.default_quality);
    cfg.preferred_codec = j.value("preferred_codec", cfg.preferred_codec);
    cfg.auto_subtitle_lang = j.value("auto_subtitle_lang", cfg.auto_subtitle_lang);
    cfg.audio_format = j.value("audio_format", cfg.audio_format);
    cfg.filename_template = j.value("filename_template", cfg.filename_template);
    if (cfg.filename_template.empty()) cfg.filename_template = "{title}";
    cfg.threads = std::clamp<std::size_t>(j.value("threads", cfg.threads), 1, 64);
    cfg.max_concurrent_downloads = std::clamp<std::size_t>(
        j.value("max_concurrent_downloads", cfg.max_concurrent_downloads), 1, 6);
    cfg.rate_limit_bps = j.value("rate_limit_bps", cfg.rate_limit_bps);
    cfg.collision_policy = str_to_policy(j.value("collision_policy", "auto_rename"));
    cfg.post_queue_action = str_to_post_action(j.value("post_queue_action", "none"));
    cfg.proxy_url = j.value("proxy_url", cfg.proxy_url);
    cfg.cookie_file = j.value("cookie_file", cfg.cookie_file);
    cfg.embed_thumbnail = j.value("embed_thumbnail", cfg.embed_thumbnail);
    cfg.embed_chapters = j.value("embed_chapters", cfg.embed_chapters);
    cfg.enable_resume = j.value("enable_resume", cfg.enable_resume);
    cfg.clipboard_watch = j.value("clipboard_watch", cfg.clipboard_watch);
    cfg.smart_auto_download = j.value("smart_auto_download", cfg.smart_auto_download);
    cfg.minimize_to_tray = j.value("minimize_to_tray", cfg.minimize_to_tray);
    cfg.notify_on_complete = j.value("notify_on_complete", cfg.notify_on_complete);
    cfg.launch_at_startup = j.value("launch_at_startup", cfg.launch_at_startup);
    cfg.start_minimized = j.value("start_minimized", cfg.start_minimized);
    cfg.total_downloads_completed = j.value("total_downloads_completed", cfg.total_downloads_completed);
    cfg.total_bytes_downloaded = j.value("total_bytes_downloaded", cfg.total_bytes_downloaded);
    cfg.github_repo = j.value("github_repo", cfg.github_repo);
    cfg.connect_pin = j.value("connect_pin", cfg.connect_pin);
    cfg.connect_auto_start = j.value("connect_auto_start", cfg.connect_auto_start);
    cfg.together_server_url = j.value("together_server_url", cfg.together_server_url);
    cfg.together_access_key = j.value("together_access_key", cfg.together_access_key);
    return cfg;
}

Result<void> VeloxConfig::save(const std::filesystem::path& path) const {
    const auto target = path.empty() ? default_config_path() : path;
    std::error_code ec;
    if (target.has_parent_path()) {
        std::filesystem::create_directories(target.parent_path(), ec);
    }

    auto path_u8 = [](const std::filesystem::path& p) -> std::string {
        const auto u8 = p.u8string();
        return std::string(reinterpret_cast<const char*>(u8.data()), u8.size());
    };
    json j = {
        {"version", 1},
        {"language", language},
        {"theme", theme},
        {"use_custom_accent", use_custom_accent},
        {"custom_accent_hex", custom_accent_hex},
        {"ui_scale", ui_scale},
        {"output_dir", path_u8(output_dir)},
        {"bg_image_path", path_u8(bg_image_path)},
        {"bg_image_opacity", bg_image_opacity},
        {"surface_opacity", surface_opacity},
        {"window_opacity", window_opacity},
        {"always_on_top", always_on_top},
        {"default_quality", default_quality},
        {"preferred_codec", preferred_codec},
        {"auto_subtitle_lang", auto_subtitle_lang},
        {"audio_format", audio_format},
        {"filename_template", filename_template},
        {"threads", threads},
        {"max_concurrent_downloads", max_concurrent_downloads},
        {"rate_limit_bps", rate_limit_bps},
        {"collision_policy", policy_to_str(collision_policy)},
        {"post_queue_action", post_action_to_str(post_queue_action)},
        {"proxy_url", proxy_url},
        {"cookie_file", cookie_file},
        {"embed_thumbnail", embed_thumbnail},
        {"embed_chapters", embed_chapters},
        {"enable_resume", enable_resume},
        {"clipboard_watch", clipboard_watch},
        {"smart_auto_download", smart_auto_download},
        {"minimize_to_tray", minimize_to_tray},
        {"notify_on_complete", notify_on_complete},
        {"launch_at_startup", launch_at_startup},
        {"start_minimized", start_minimized},
        {"total_downloads_completed", total_downloads_completed},
        {"total_bytes_downloaded", total_bytes_downloaded},
        {"github_repo", github_repo},
        {"connect_pin", connect_pin},
        {"connect_auto_start", connect_auto_start},
        {"together_server_url", together_server_url},
        {"together_access_key", together_access_key}
    };

    auto tmp = target;
    tmp += ".tmp";
    {
        std::ofstream out(tmp, std::ios::binary | std::ios::trunc);
        if (!out) {
            return make_error(ErrorCode::IoError,
                              std::format("Cannot write config file: {}", tmp.string()));
        }
        const std::string body = j.dump(2, ' ', false, json::error_handler_t::replace);
        out.write(body.data(), static_cast<std::streamsize>(body.size()));
        out.flush();
        if (!out) {
            return make_error(ErrorCode::IoError, "Failed to flush config file");
        }
    }

    std::filesystem::rename(tmp, target, ec);
    if (ec) {
        std::filesystem::remove(target, ec);
        ec.clear();
        std::filesystem::rename(tmp, target, ec);
        if (ec) {
            return make_error(ErrorCode::IoError,
                              std::format("Failed to commit config file: {}", ec.message()));
        }
    }
    return ok();
}

} // namespace media::core
