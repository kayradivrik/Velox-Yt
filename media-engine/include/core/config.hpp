#pragma once

#include "core/downloader.hpp"
#include "core/extractor.hpp"
#include "core/muxer.hpp"
#include "core/result.hpp"

#include <cstdint>
#include <filesystem>
#include <string>

namespace media::core {

inline constexpr std::string_view kVeloxVersion = "6.9.0";

enum class PostQueueAction : std::uint8_t {
    None = 0,
    PlaySound,
    SleepPC,
    ShutdownPC
};

struct VeloxConfig {
    std::string language{"en"};    // en (default), tr, de, es, fr, pt, it, ru
    std::string theme{"obsidian"}; // obsidian, alabaster, graphite, crimson
    bool use_custom_accent{false};
    std::string custom_accent_hex{"#DC2626"};
    float ui_scale{1.0f};          // 0.90 .. 1.25 live UI typography scale
    std::filesystem::path output_dir;
    std::filesystem::path bg_image_path;
    float bg_image_opacity{0.35f}; // 0.0 .. 1.0 wallpaper visibility
    float surface_opacity{0.86f};  // 0.45 .. 1.0 card/panel glass opacity
    float window_opacity{1.0f};    // 0.50 .. 1.0 Win32 window transparency
    bool always_on_top{false};
    std::string default_quality{"1080p"};
    std::string preferred_codec{"auto"};      // auto, h264, vp9, av1
    std::string auto_subtitle_lang{""};       // "", "tr", "en", "auto"
    std::string audio_format{"original"};
    std::string filename_template{"{title}"}; // {title}, {channel} - {title}, {title} [{resolution}]
    std::size_t threads{8};
    std::size_t max_concurrent_downloads{3};
    std::uint64_t rate_limit_bps{0};
    FileCollisionPolicy collision_policy{FileCollisionPolicy::AutoRename};
    PostQueueAction post_queue_action{PostQueueAction::None};
    std::string proxy_url;
    std::string cookie_file;
    bool embed_thumbnail{true};
    bool embed_chapters{true};
    bool enable_resume{true};
    bool clipboard_watch{true};
    bool smart_auto_download{false};
    bool minimize_to_tray{true};
    bool notify_on_complete{true};
    bool launch_at_startup{false};
    bool start_minimized{true};
    std::uint64_t total_downloads_completed{0};
    std::uint64_t total_bytes_downloaded{0};
    std::string github_repo{"kayradivrik/Velox-Yt"};
    std::string connect_pin;         // Persistent 4-digit VELOX Connect PIN (auto-generated once)
    bool connect_auto_start{true};   // Auto-start local Wi-Fi Connect server for 1-tap phone pairing
    std::string together_server_url; // User-provided private Listen Together server URL (empty by default)
    std::string together_access_key; // User-provided private 32-char ACCESS_KEY (stored locally only)

    [[nodiscard]] static std::filesystem::path default_config_path();
    [[nodiscard]] static Result<VeloxConfig> load(const std::filesystem::path& path = {});
    [[nodiscard]] Result<void> save(const std::filesystem::path& path = {}) const;
};

} // namespace media::core
