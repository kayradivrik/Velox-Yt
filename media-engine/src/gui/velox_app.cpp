#include "gui/velox_app.hpp"

#define STB_IMAGE_IMPLEMENTATION
#include <stb_image.h>

#include <algorithm>
#include <cmath>
#include <cstring>
#include <format>
#include <fstream>
#include <set>

namespace media::gui {

namespace {

std::string fmt_bytes(std::uint64_t bytes) {
    if (bytes == 0) return "—";
    constexpr double kKiB = 1024.0;
    constexpr double kMiB = 1024.0 * 1024.0;
    constexpr double kGiB = 1024.0 * 1024.0 * 1024.0;
    if (bytes >= static_cast<std::uint64_t>(kGiB))
        return std::format("{:.2f} GB", static_cast<double>(bytes) / kGiB);
    if (bytes >= static_cast<std::uint64_t>(kMiB))
        return std::format("{:.1f} MB", static_cast<double>(bytes) / kMiB);
    if (bytes >= static_cast<std::uint64_t>(kKiB))
        return std::format("{:.0f} KB", static_cast<double>(bytes) / kKiB);
    return std::format("{} B", bytes);
}

std::string fmt_speed(double bps) {
    constexpr double kMiB = 1024.0 * 1024.0;
    constexpr double kKiB = 1024.0;
    if (bps >= kMiB) return std::format("{:.2f} MB/s", bps / kMiB);
    if (bps >= kKiB) return std::format("{:.0f} KB/s", bps / kKiB);
    return "0.0 MB/s";
}

std::string fmt_duration(std::uint64_t sec) {
    if (sec == 0) return "00:00";
    const auto h = sec / 3600;
    const auto m = (sec % 3600) / 60;
    const auto s = sec % 60;
    if (h > 0) return std::format("{}:{:02}:{:02}", h, m, s);
    return std::format("{:02}:{:02}", m, s);
}

std::string fmt_eta(double sec) {
    if (sec <= 0.0 || !std::isfinite(sec)) return "--:--";
    return fmt_duration(static_cast<std::uint64_t>(std::llround(sec)));
}

const char* state_label(JobState st) {
    using K = core::StrKey;
    switch (st) {
        case JobState::Queued:           return core::tr(K::StateQueued);
        case JobState::Extracting:       return core::tr(K::StateExtracting);
        case JobState::DownloadingVideo: return core::tr(K::StateDownloadingVideo);
        case JobState::DownloadingAudio: return core::tr(K::StateDownloadingAudio);
        case JobState::Muxing:           return core::tr(K::StateMuxing);
        case JobState::Transcoding:      return core::tr(K::StateTranscoding);
        case JobState::Paused:           return core::tr(K::StatePaused);
        case JobState::Completed:        return core::tr(K::StateCompleted);
        case JobState::Failed:           return core::tr(K::StateFailed);
        case JobState::Cancelled:        return core::tr(K::StateCancelled);
    }
    return "";
}

std::string to_lower_copy(std::string_view s) {
    std::string out;
    out.reserve(s.size());
    for (unsigned char c : s) out.push_back(static_cast<char>(std::tolower(c)));
    return out;
}

} // namespace

VeloxApp::VeloxApp(ID3D11Device* device, Win32Platform& platform)
    : device_(device),
      platform_(platform),
      output_dir_(Win32Platform::default_downloads_dir()) {
    core::LoggerConfig lcfg;
    lcfg.min_level = core::LogLevel::Info;
    lcfg.file_path = core::Logger::default_log_path();
    core::Logger::instance().configure(lcfg);
    core::Logger::instance().info("GUI", "VELOX Desktop v{} starting", core::kVeloxVersion);

    load_persistent_config();
    manager_.load_queue();
    apply_visual_settings();
}

VeloxApp::~VeloxApp() {
    save_persistent_config();
    bg_wallpaper_tex_.release();
    inspected_thumb_tex_.release();
    for (auto& [_, tex] : job_textures_) {
        tex.release();
    }
    job_textures_.clear();
}

void VeloxApp::load_wallpaper_texture(const std::filesystem::path& path) {
    bg_wallpaper_tex_.release();
    if (path.empty() || !std::filesystem::exists(path)) return;
    std::ifstream in(path, std::ios::binary | std::ios::ate);
    if (!in) return;
    const auto sz = in.tellg();
    if (sz <= 0 || sz > 32 * 1024 * 1024) return; // safety cap 32 MiB
    std::vector<std::uint8_t> bytes(static_cast<std::size_t>(sz));
    in.seekg(0);
    in.read(reinterpret_cast<char*>(bytes.data()), sz);
    bg_wallpaper_tex_ = create_texture_from_memory(bytes);
}

void VeloxApp::draw_wallpaper_background(ImDrawList* dl, ImVec2 pos, ImVec2 size) const {
    const ImVec2 br(pos.x + size.x, pos.y + size.y);
    dl->AddRectFilled(pos, br, to_u32(pal_.bg_canvas));

    if (!bg_wallpaper_tex_.srv || bg_wallpaper_tex_.width <= 0 || bg_wallpaper_tex_.height <= 0 ||
        bg_image_opacity_ <= 0.01f) {
        return;
    }

    // Aspect-ratio preserving "cover" UV crop (zero stretching on any resize!)
    const float win_aspect = size.x / std::max(1.0f, size.y);
    const float img_aspect = static_cast<float>(bg_wallpaper_tex_.width) /
                             static_cast<float>(bg_wallpaper_tex_.height);
    ImVec2 uv0(0.0f, 0.0f);
    ImVec2 uv1(1.0f, 1.0f);
    if (img_aspect > win_aspect) {
        const float keep = win_aspect / img_aspect;
        uv0.x = (1.0f - keep) * 0.5f;
        uv1.x = 1.0f - uv0.x;
    } else {
        const float keep = img_aspect / win_aspect;
        uv0.y = (1.0f - keep) * 0.5f;
        uv1.y = 1.0f - uv0.y;
    }

    const int alpha_u8 = static_cast<int>(std::clamp(bg_image_opacity_, 0.0f, 1.0f) * 255.0f);
    dl->AddImage(reinterpret_cast<ImTextureID>(bg_wallpaper_tex_.srv),
                 pos, br, uv0, uv1, IM_COL32(255, 255, 255, alpha_u8));
}

void VeloxApp::prune_stale_job_textures(const std::vector<DownloadJobSnapshot>& jobs) {
    if (job_textures_.empty()) return;
    std::set<std::uint64_t> live_ids;
    for (const auto& j : jobs) live_ids.insert(j.id);
    for (auto it = job_textures_.begin(); it != job_textures_.end(); ) {
        if (!live_ids.contains(it->first)) {
            it->second.release();
            it = job_textures_.erase(it);
        } else {
            ++it;
        }
    }
}

bool VeloxApp::needs_high_fps() const {
    return manager_.has_active_work() || show_inspector_modal_ || show_settings_modal_ ||
           show_batch_modal_ || show_cmd_palette_ || show_power_countdown_;
}

void VeloxApp::apply_visual_settings() {
    pal_ = get_palette(theme_);
    const float eff_surface_alpha = bg_wallpaper_tex_.srv ? surface_opacity_ : 1.0f;
    apply_imgui_theme(pal_, eff_surface_alpha);
    platform_.set_titlebar_style(pal_.is_dark, pal_.win32_caption_rgb);
    platform_.set_window_opacity(window_opacity_);
    platform_.set_always_on_top(always_on_top_);
}

void VeloxApp::load_persistent_config() {
    auto res = core::VeloxConfig::load();
    if (!res) return;
    const auto& c = *res;
    core::I18n::instance().set_language_code(c.language);
    if (!c.output_dir.empty() && std::filesystem::exists(c.output_dir)) {
        output_dir_ = c.output_dir;
    }
    if (c.theme == "alabaster") theme_ = ThemeId::Alabaster;
    else if (c.theme == "graphite") theme_ = ThemeId::Graphite;
    else if (c.theme == "crimson") theme_ = ThemeId::Crimson;
    else theme_ = ThemeId::Obsidian;

    bg_image_opacity_ = std::clamp(c.bg_image_opacity, 0.0f, 1.0f);
    surface_opacity_ = std::clamp(c.surface_opacity, 0.45f, 1.0f);
    window_opacity_ = std::clamp(c.window_opacity, 0.50f, 1.0f);
    always_on_top_ = c.always_on_top;
    if (!c.bg_image_path.empty() && std::filesystem::exists(c.bg_image_path)) {
        bg_image_path_ = c.bg_image_path;
        load_wallpaper_texture(bg_image_path_);
    }

    if (c.default_quality == "best") smart_quality_idx_ = 1;
    else if (c.default_quality == "720p") smart_quality_idx_ = 2;
    else if (c.default_quality == "audio") smart_quality_idx_ = 3;
    else smart_quality_idx_ = 0;

    if (c.audio_format == "mp3") default_audio_fmt_idx_ = 1;
    else if (c.audio_format == "flac") default_audio_fmt_idx_ = 2;
    else if (c.audio_format == "opus") default_audio_fmt_idx_ = 3;
    else default_audio_fmt_idx_ = 0;

    default_threads_ = static_cast<int>(std::clamp<std::size_t>(c.threads, 1, 16));
    max_concurrent_ = static_cast<int>(std::clamp<std::size_t>(c.max_concurrent_downloads, 1, 6));
    manager_.set_max_concurrent(static_cast<std::size_t>(max_concurrent_));

    rate_limit_mbps_ = static_cast<int>(std::clamp<std::uint64_t>(c.rate_limit_bps / (1024ULL * 1024ULL), 0, 100));
    manager_.set_rate_limit(static_cast<std::uint64_t>(rate_limit_mbps_) * 1024ULL * 1024ULL);
    collision_policy_idx_ = static_cast<int>(c.collision_policy);
    embed_thumbnail_ = c.embed_thumbnail;
    embed_chapters_ = c.embed_chapters;
    enable_resume_ = c.enable_resume;
    clipboard_watch_ = c.clipboard_watch;
    smart_auto_download_ = c.smart_auto_download;
    minimize_to_tray_ = c.minimize_to_tray;
    notify_on_complete_ = c.notify_on_complete;
    post_queue_action_idx_ = std::clamp(static_cast<int>(c.post_queue_action), 0, 3);
    total_downloads_completed_ = c.total_downloads_completed;
    total_bytes_downloaded_ = c.total_bytes_downloaded;

    std::strncpy(proxy_url_buf_, c.proxy_url.c_str(), sizeof(proxy_url_buf_) - 1);
    proxy_url_buf_[sizeof(proxy_url_buf_) - 1] = '\0';
    if (!c.proxy_url.empty()) {
        manager_.set_proxy_url(c.proxy_url);
    }

    if (!c.cookie_file.empty() && std::filesystem::exists(c.cookie_file)) {
        cookie_file_ = c.cookie_file;
        loaded_cookie_count_ = core::HttpClient::count_netscape_cookies(c.cookie_file);
        manager_.set_cookie_file(cookie_file_);
    }
    if (!c.github_repo.empty()) github_repo_ = c.github_repo;
}

void VeloxApp::save_persistent_config() const {
    core::VeloxConfig c;
    c.language = std::string(core::I18n::instance().language_code());
    if (theme_ == ThemeId::Alabaster) c.theme = "alabaster";
    else if (theme_ == ThemeId::Graphite) c.theme = "graphite";
    else if (theme_ == ThemeId::Crimson) c.theme = "crimson";
    else c.theme = "obsidian";

    c.output_dir = output_dir_;
    c.bg_image_path = bg_image_path_;
    c.bg_image_opacity = bg_image_opacity_;
    c.surface_opacity = surface_opacity_;
    c.window_opacity = window_opacity_;
    c.always_on_top = always_on_top_;

    static constexpr const char* kQuals[] = {"1080p", "best", "720p", "audio"};
    static constexpr const char* kAf[] = {"original", "mp3", "flac", "opus"};
    c.default_quality = kQuals[std::clamp(smart_quality_idx_, 0, 3)];
    c.audio_format = kAf[std::clamp(default_audio_fmt_idx_, 0, 3)];

    c.threads = static_cast<std::size_t>(default_threads_);
    c.max_concurrent_downloads = static_cast<std::size_t>(max_concurrent_);
    c.rate_limit_bps = static_cast<std::uint64_t>(rate_limit_mbps_) * 1024ULL * 1024ULL;
    c.collision_policy = static_cast<core::FileCollisionPolicy>(std::clamp(collision_policy_idx_, 0, 2));
    c.proxy_url = proxy_url_buf_;
    c.embed_thumbnail = embed_thumbnail_;
    c.embed_chapters = embed_chapters_;
    c.enable_resume = enable_resume_;
    c.clipboard_watch = clipboard_watch_;
    c.smart_auto_download = smart_auto_download_;
    c.minimize_to_tray = minimize_to_tray_;
    c.notify_on_complete = notify_on_complete_;
    c.post_queue_action = static_cast<core::PostQueueAction>(std::clamp(post_queue_action_idx_, 0, 3));
    c.total_downloads_completed = total_downloads_completed_;
    c.total_bytes_downloaded = total_bytes_downloaded_;
    c.cookie_file = cookie_file_.string();
    c.github_repo = github_repo_;
    (void)c.save();
}

void VeloxApp::load_fonts(float dpi_scale) {
    ImGuiIO& io = ImGui::GetIO();
    io.Fonts->Clear();

    const float scale = std::clamp(dpi_scale, 1.0f, 2.5f);
    ImFontConfig cfg;
    cfg.OversampleH = 3;
    cfg.OversampleV = 2;
    cfg.PixelSnapH = true;

    static const ImWchar kRanges[] = {
        0x0020, 0x00FF, // Basic Latin + Latin-1 Supplement (EN, DE, ES, FR, PT, IT)
        0x0100, 0x024F, // Latin Extended-A/B (Turkish ğ, ş, ı, İ, ö, ü, ç + European)
        0x0400, 0x04FF, // Cyrillic (Russian)
        0x2000, 0x206F, // General Punctuation (·, —, …)
        0,
    };

    const std::filesystem::path win_fonts("C:/Windows/Fonts");
    const auto segoe = win_fonts / "segoeui.ttf";
    const auto segoe_sb = win_fonts / "seguisb.ttf";
    const auto segoe_b = win_fonts / "segoeuib.ttf";
    const auto consola = win_fonts / "consola.ttf";

    if (std::filesystem::exists(segoe)) {
        fonts_.regular = io.Fonts->AddFontFromFileTTF(
            segoe.string().c_str(), std::round(15.5f * scale), &cfg, kRanges);
    }
    if (std::filesystem::exists(segoe_sb)) {
        fonts_.semibold = io.Fonts->AddFontFromFileTTF(
            segoe_sb.string().c_str(), std::round(15.5f * scale), &cfg, kRanges);
        fonts_.title = io.Fonts->AddFontFromFileTTF(
            segoe_sb.string().c_str(), std::round(19.0f * scale), &cfg, kRanges);
    } else if (std::filesystem::exists(segoe_b)) {
        fonts_.semibold = io.Fonts->AddFontFromFileTTF(
            segoe_b.string().c_str(), std::round(15.5f * scale), &cfg, kRanges);
        fonts_.title = io.Fonts->AddFontFromFileTTF(
            segoe_b.string().c_str(), std::round(19.0f * scale), &cfg, kRanges);
    }
    if (std::filesystem::exists(consola)) {
        fonts_.mono = io.Fonts->AddFontFromFileTTF(
            consola.string().c_str(), std::round(13.5f * scale), &cfg, kRanges);
    }

    if (!fonts_.regular) fonts_.regular = io.Fonts->AddFontDefault();
    if (!fonts_.semibold) fonts_.semibold = fonts_.regular;
    if (!fonts_.title) fonts_.title = fonts_.semibold;
    if (!fonts_.mono) fonts_.mono = fonts_.regular;

    io.FontDefault = fonts_.regular;
}

void VeloxApp::set_theme(ThemeId theme) {
    theme_ = theme;
    apply_visual_settings();
}

void VeloxApp::toggle_clipboard_watch() {
    clipboard_watch_ = !clipboard_watch_;
}

core::QualityPreference VeloxApp::current_smart_pref() const {
    switch (smart_quality_idx_) {
        case 1: return core::QualityPreference::Best;
        case 2: return core::QualityPreference::P720;
        case 3: return core::QualityPreference::AudioOnly;
        case 0:
        default: return core::QualityPreference::P1080;
    }
}

EnqueueOptions VeloxApp::build_enqueue_options(std::string custom_name,
                                               core::AudioOutputFormat afmt,
                                               std::optional<core::SubtitleTrack> sub) const {
    EnqueueOptions opts;
    opts.output_dir = output_dir_;
    opts.custom_filename = std::move(custom_name);
    opts.threads = static_cast<std::size_t>(default_threads_);
    opts.audio_format = afmt;
    opts.collision = static_cast<core::FileCollisionPolicy>(std::clamp(collision_policy_idx_, 0, 2));
    opts.embed_thumbnail = embed_thumbnail_;
    opts.embed_chapters = embed_chapters_;
    opts.enable_resume = enable_resume_;
    opts.subtitle_track = std::move(sub);
    return opts;
}

void VeloxApp::on_clipboard_updated() {
    if (!clipboard_watch_) return;
    auto text = Win32Platform::read_clipboard_text();
    if (!text || !Win32Platform::is_supported_media_url(*text)) return;
    auto url = Win32Platform::extract_first_url(*text);
    if (!url || *url == last_clipboard_url_) return;

    last_clipboard_url_ = *url;
    if (smart_auto_download_) {
        manager_.quick_download(*url, current_smart_pref(), build_enqueue_options());
        platform_.show_tray_notification(core::tr(core::StrKey::TraySmartTitle),
                                         core::tr(core::StrKey::TraySmartBody));
    } else {
        pending_clipboard_url_ = *url;
        show_clipboard_banner_ = true;
        platform_.show_tray_notification(
            core::tr(core::StrKey::TrayLinkDetectedTitle),
            core::tr(core::StrKey::TrayLinkDetectedBody));
    }
}

void VeloxApp::on_external_urls(std::vector<std::string> urls) {
    if (urls.empty()) return;
    if (urls.size() == 1) {
        if (smart_auto_download_) {
            manager_.quick_download(std::move(urls[0]), current_smart_pref(), build_enqueue_options());
        } else {
            open_inspector_for_url(std::move(urls[0]));
        }
        return;
    }
    open_batch_modal(urls);
}

void VeloxApp::open_batch_modal(const std::vector<std::string>& initial_urls) {
    if (!initial_urls.empty()) {
        std::string joined;
        for (std::size_t i = 0; i < initial_urls.size(); ++i) {
            if (i > 0) joined.push_back('\n');
            joined += initial_urls[i];
        }
        std::strncpy(batch_text_buf_, joined.c_str(), sizeof(batch_text_buf_) - 1);
        batch_text_buf_[sizeof(batch_text_buf_) - 1] = '\0';
    }
    show_batch_modal_ = true;
}

void VeloxApp::trigger_post_queue_action(core::PostQueueAction action) {
    switch (action) {
        case core::PostQueueAction::None:
            break;
        case core::PostQueueAction::PlaySound:
            Win32Platform::play_completion_sound();
            platform_.show_tray_notification("VELOX — Queue Completed",
                                             "All scheduled downloads have finished.");
            break;
        case core::PostQueueAction::SleepPC:
            pending_power_action_ = action;
            power_countdown_deadline_ = ImGui::GetTime() + 15.0;
            show_power_countdown_ = true;
            Win32Platform::play_completion_sound();
            platform_.show_tray_notification("VELOX — Night Mode",
                                             "Queue finished. Putting PC to sleep in 15 seconds...");
            break;
        case core::PostQueueAction::ShutdownPC:
            pending_power_action_ = action;
            power_countdown_deadline_ = ImGui::GetTime() + 15.0;
            show_power_countdown_ = true;
            Win32Platform::play_completion_sound();
            platform_.show_tray_notification("VELOX — Night Mode",
                                             "Queue finished. Shutting down PC in 15 seconds...");
            break;
    }
}

Texture2D VeloxApp::create_texture_from_memory(const std::vector<std::uint8_t>& bytes) const {
    Texture2D tex;
    if (!device_ || bytes.empty()) return tex;

    int w = 0, h = 0, ch = 0;
    unsigned char* rgba = stbi_load_from_memory(
        bytes.data(), static_cast<int>(bytes.size()), &w, &h, &ch, 4);
    if (!rgba || w <= 0 || h <= 0) {
        if (rgba) stbi_image_free(rgba);
        return tex;
    }

    D3D11_TEXTURE2D_DESC desc{};
    desc.Width = static_cast<UINT>(w);
    desc.Height = static_cast<UINT>(h);
    desc.MipLevels = 1;
    desc.ArraySize = 1;
    desc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
    desc.SampleDesc.Count = 1;
    desc.Usage = D3D11_USAGE_DEFAULT;
    desc.BindFlags = D3D11_BIND_SHADER_RESOURCE;

    D3D11_SUBRESOURCE_DATA init_data{};
    init_data.pSysMem = rgba;
    init_data.SysMemPitch = static_cast<UINT>(w * 4);

    ID3D11Texture2D* pTexture = nullptr;
    if (SUCCEEDED(device_->CreateTexture2D(&desc, &init_data, &pTexture)) && pTexture) {
        D3D11_SHADER_RESOURCE_VIEW_DESC srv_desc{};
        srv_desc.Format = desc.Format;
        srv_desc.ViewDimension = D3D11_SRV_DIMENSION_TEXTURE2D;
        srv_desc.Texture2D.MipLevels = 1;

        if (SUCCEEDED(device_->CreateShaderResourceView(pTexture, &srv_desc, &tex.srv))) {
            tex.width = w;
            tex.height = h;
        }
        pTexture->Release();
    }

    stbi_image_free(rgba);
    return tex;
}

void VeloxApp::open_inspector_for_url(std::string url) {
    if (active_inspection_id_ != 0) {
        manager_.clear_inspection(active_inspection_id_);
    }
    inspected_thumb_tex_.release();
    inspected_thumb_bytes_.clear();
    inspected_info_ = {};
    inspected_playlist_ = {};
    inspector_options_.clear();
    inspection_ready_ = false;
    inspection_is_playlist_ = false;
    inspection_error_.clear();
    inspector_audio_only_ = false;
    inspector_container_idx_ = 0;
    inspector_codec_idx_ = 0;
    inspector_audio_fmt_idx_ = 0;
    inspector_sub_idx_ = 0;
    inspector_selected_option_ = 0;
    inspector_filename_buf_[0] = '\0';

    active_inspection_id_ = manager_.start_inspection(std::move(url));
    show_inspector_modal_ = true;
}

void VeloxApp::rebuild_inspector_options() {
    static constexpr const char* kContainers[] = {"auto", "mp4", "webm", "mkv"};
    static constexpr const char* kCodecs[] = {"auto", "h.264", "vp9", "av1"};

    inspector_options_ = inspected_info_.build_quality_options(
        inspector_audio_only_,
        kContainers[std::clamp(inspector_container_idx_, 0, 3)],
        kCodecs[std::clamp(inspector_codec_idx_, 0, 3)]);

    // Default to 1080p if present, else highest available (index 0)
    inspector_selected_option_ = 0;
    for (std::size_t i = 0; i < inspector_options_.size(); ++i) {
        if (inspector_options_[i].height == 1080) {
            inspector_selected_option_ = static_cast<int>(i);
            break;
        }
    }
}

// ============================================================================
// Bespoke Monochrome Primitives
// ============================================================================

void VeloxApp::draw_velox_mark(ImDrawList* dl, ImVec2 pos, float size) const {
    const ImU32 fg = to_u32(pal_.accent_bg);
    const ImU32 bg = to_u32(pal_.accent_fg);

    // Rounded architectural badge + razor-sharp geometric V-prism
    dl->AddRectFilled(pos, ImVec2(pos.x + size, pos.y + size), fg, size * 0.24f);

    const float pad = size * 0.23f;
    const float x0 = pos.x + pad;
    const float x1 = pos.x + size - pad;
    const float xm = pos.x + size * 0.5f;
    const float y0 = pos.y + pad * 1.05f;
    const float y1 = pos.y + size - pad * 0.92f;
    const float stroke = std::max(2.0f, size * 0.13f);

    dl->AddLine(ImVec2(x0, y0), ImVec2(xm, y1), bg, stroke);
    dl->AddLine(ImVec2(x1, y0), ImVec2(xm, y1), bg, stroke);
    // Inner prism apex tick
    dl->AddTriangleFilled(
        ImVec2(xm - size * 0.10f, y0 + size * 0.04f),
        ImVec2(xm + size * 0.10f, y0 + size * 0.04f),
        ImVec2(xm, y0 + size * 0.22f),
        bg);
}

bool VeloxApp::draw_pill_toggle(const char* id, bool* v) const {
    const float height = 22.0f;
    const float width = 40.0f;
    const ImVec2 p = ImGui::GetCursorScreenPos();
    ImDrawList* dl = ImGui::GetWindowDrawList();

    ImGui::InvisibleButton(id, ImVec2(width, height));
    const bool clicked = ImGui::IsItemClicked();
    if (clicked) *v = !*v;

    const ImU32 bg = *v ? to_u32(pal_.accent_bg) : to_u32(pal_.bg_input);
    const ImU32 border = *v ? to_u32(pal_.accent_bg) : to_u32(pal_.border_strong);
    const ImU32 knob = *v ? to_u32(pal_.accent_fg) : to_u32(pal_.text_secondary);

    dl->AddRectFilled(p, ImVec2(p.x + width, p.y + height), bg, height * 0.5f);
    dl->AddRect(p, ImVec2(p.x + width, p.y + height), border, height * 0.5f, 0, 1.0f);

    const float r = (height - 6.0f) * 0.5f;
    const float cx = *v ? (p.x + width - r - 3.0f) : (p.x + r + 3.0f);
    dl->AddCircleFilled(ImVec2(cx, p.y + height * 0.5f), r, knob, 24);
    return clicked;
}

bool VeloxApp::draw_primary_button(const char* label, ImVec2 size) const {
    ImGui::PushFont(fonts_.semibold);
    ImGui::PushStyleColor(ImGuiCol_Button, pal_.accent_bg);
    ImGui::PushStyleColor(ImGuiCol_ButtonHovered, pal_.accent_bg_hover);
    ImGui::PushStyleColor(ImGuiCol_ButtonActive, pal_.accent_bg_hover);
    ImGui::PushStyleColor(ImGuiCol_Text, pal_.accent_fg);
    ImGui::PushStyleVar(ImGuiStyleVar_FrameBorderSize, 0.0f);
    const bool clicked = ImGui::Button(label, size);
    ImGui::PopStyleVar();
    ImGui::PopStyleColor(4);
    ImGui::PopFont();
    return clicked;
}

bool VeloxApp::draw_ghost_button(const char* label, ImVec2 size) const {
    ImGui::PushStyleColor(ImGuiCol_Button, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_ButtonHovered, pal_.bg_surface_hover);
    ImGui::PushStyleColor(ImGuiCol_ButtonActive, pal_.border_strong);
    ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_primary);
    const bool clicked = ImGui::Button(label, size);
    ImGui::PopStyleColor(4);
    return clicked;
}

void VeloxApp::draw_sparkline(ImDrawList* dl,
                              ImVec2 pos,
                              ImVec2 size,
                              const std::array<float, 120>& samples,
                              double peak) const {
    const ImVec2 br(pos.x + size.x, pos.y + size.y);
    dl->AddRectFilled(pos, br, to_u32(pal_.bg_input), 6.0f);
    dl->AddRect(pos, br, to_u32(pal_.border), 6.0f, 0, 1.0f);

    // Subtle baseline grid rule
    const float mid_y = pos.y + size.y * 0.5f;
    dl->AddLine(ImVec2(pos.x + 1, mid_y), ImVec2(br.x - 1, mid_y),
                to_u32(ImVec4(pal_.border.x, pal_.border.y, pal_.border.z, 0.45f)), 1.0f);

    const float max_val = std::max(1.0f, static_cast<float>(peak) * 1.15f);
    const std::size_t n = samples.size();
    const float pad_x = 4.0f;
    const float pad_y = 4.0f;
    const float inner_w = size.x - pad_x * 2.0f;
    const float inner_h = size.y - pad_y * 2.0f;

    ImVec2 prev{};
    for (std::size_t i = 0; i < n; ++i) {
        const float t = static_cast<float>(i) / static_cast<float>(n - 1);
        const float norm = std::clamp(samples[i] / max_val, 0.0f, 1.0f);
        const ImVec2 cur(pos.x + pad_x + t * inner_w,
                         pos.y + pad_y + (1.0f - norm) * inner_h);
        if (i > 0) {
            // Area fill quad under segment
            const ImVec2 b0(prev.x, br.y - 2.0f);
            const ImVec2 b1(cur.x, br.y - 2.0f);
            dl->AddQuadFilled(prev, cur, b1, b0, to_u32(pal_.sparkline_fill));
            dl->AddLine(prev, cur, to_u32(pal_.sparkline_stroke), 1.5f);
        }
        prev = cur;
    }
}

// ============================================================================
// Main Frame Render
// ============================================================================

void VeloxApp::render() {
    // Poll Windows Tray notifications from worker threads
    for (const auto& ev : manager_.poll_notifications()) {
        if (notify_on_complete_ || ev.is_error) {
            platform_.show_tray_notification(ev.title, ev.body);
        }
    }

    // Track lifetime download statistics
    if (const auto delta = manager_.poll_completed_delta(); delta.count > 0) {
        total_downloads_completed_ += delta.count;
        total_bytes_downloaded_ += delta.bytes;
        session_had_completion_ = true;
        save_persistent_config();
    }

    // Detect active -> idle transition for Post-Queue Auto Action ("Night Mode")
    {
        const bool active_now = manager_.has_active_work();
        if (had_active_jobs_ && !active_now && session_had_completion_) {
            session_had_completion_ = false;
            trigger_post_queue_action(
                static_cast<core::PostQueueAction>(std::clamp(post_queue_action_idx_, 0, 3)));
        }
        had_active_jobs_ = active_now;
    }

    // Poll async inspection result for Format Inspector Modal
    if (show_inspector_modal_ && active_inspection_id_ != 0 && !inspection_ready_) {
        if (auto res = manager_.get_inspection(active_inspection_id_); res && res->finished) {
            inspection_ready_ = true;
            if (res->ok) {
                inspection_is_playlist_ = res->is_playlist;
                if (res->is_playlist) {
                    inspected_playlist_ = res->playlist;
                } else {
                    inspected_info_ = res->info;
                    inspected_thumb_bytes_ = res->thumbnail_bytes;
                    inspected_thumb_tex_.release();
                    if (!inspected_thumb_bytes_.empty()) {
                        inspected_thumb_tex_ = create_texture_from_memory(inspected_thumb_bytes_);
                    }
                    const auto clean = core::sanitize_filename(inspected_info_.title);
                    std::strncpy(inspector_filename_buf_, clean.c_str(),
                                 sizeof(inspector_filename_buf_) - 1);
                    inspector_filename_buf_[sizeof(inspector_filename_buf_) - 1] = '\0';
                    rebuild_inspector_options();
                }
            } else {
                inspection_error_ = res->error;
            }
            manager_.clear_inspection(active_inspection_id_);
            active_inspection_id_ = 0;
        }
    }

    // Global keyboard shortcuts: Ctrl+K (Command Palette), Ctrl+B (Batch Import), Ctrl+V (Smart Paste)
    const ImGuiIO& io = ImGui::GetIO();
    if (!show_power_countdown_ && io.KeyCtrl && ImGui::IsKeyPressed(ImGuiKey_K, false)) {
        show_cmd_palette_ = !show_cmd_palette_;
        if (show_cmd_palette_) {
            cmd_palette_just_opened_ = true;
            cmd_search_buf_[0] = '\0';
            cmd_selected_idx_ = 0;
        }
    }
    if (!io.WantTextInput && !show_power_countdown_ && io.KeyCtrl && ImGui::IsKeyPressed(ImGuiKey_B, false)) {
        open_batch_modal();
    }
    if (!io.WantTextInput && !show_batch_modal_ && !show_cmd_palette_ && !show_power_countdown_ &&
        io.KeyCtrl && ImGui::IsKeyPressed(ImGuiKey_V, false)) {
        if (auto clip = Win32Platform::read_clipboard_text()) {
            auto urls = Win32Platform::extract_all_urls(*clip);
            if (urls.size() >= 2) {
                open_batch_modal(urls);
            } else if (urls.size() == 1) {
                open_inspector_for_url(std::move(urls[0]));
            }
        }
    }

    const auto jobs = manager_.snapshots();
    prune_stale_job_textures(jobs);

    // Lazily upload thumbnails to GPU textures for new jobs
    for (const auto& j : jobs) {
        if (j.has_thumbnail && !job_textures_.contains(j.id)) {
            auto bytes = manager_.take_thumbnail_bytes(j.id);
            if (!bytes.empty()) {
                auto tex = create_texture_from_memory(bytes);
                if (tex.srv) {
                    job_textures_[j.id] = tex;
                }
            }
        }
    }

    // Full-viewport architectural root window
    const ImGuiViewport* vp = ImGui::GetMainViewport();
    ImGui::SetNextWindowPos(vp->Pos);
    ImGui::SetNextWindowSize(vp->Size);

    constexpr ImGuiWindowFlags kRootFlags =
        ImGuiWindowFlags_NoDecoration | ImGuiWindowFlags_NoMove |
        ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoSavedSettings |
        ImGuiWindowFlags_NoBringToFrontOnFocus;

    ImGui::PushStyleColor(ImGuiCol_WindowBg, ImVec4(0, 0, 0, 0));
    ImGui::Begin("##velox_root", nullptr, kRootFlags);

    // Render custom wallpaper (or crisp solid theme canvas) behind all translucent surfaces
    draw_wallpaper_background(ImGui::GetWindowDrawList(), vp->Pos, vp->Size);

    const float W = vp->Size.x;
    const float H = vp->Size.y;
    const float top_h = 66.0f;
    const float filter_h = 44.0f;
    const float banner_h = show_clipboard_banner_ ? 50.0f : 0.0f;
    const float dock_h = 58.0f;
    const float queue_h = std::max(120.0f, H - top_h - filter_h - banner_h - dock_h);

    render_top_bar(W);
    render_filter_strip(W, jobs);
    if (show_clipboard_banner_) {
        render_clipboard_banner(W);
    }
    render_queue_area(W, queue_h, jobs);
    render_telemetry_dock(W);

    if (show_inspector_modal_) {
        render_inspector_modal();
    }
    if (show_settings_modal_) {
        render_settings_modal();
    }
    if (show_batch_modal_) {
        render_batch_modal();
    }
    if (show_cmd_palette_) {
        render_command_palette();
    }
    if (show_power_countdown_) {
        render_power_countdown_modal();
    }

    ImGui::End();
    ImGui::PopStyleColor();
}

// ============================================================================
// Top Command Bar
// ============================================================================

void VeloxApp::render_top_bar(float width) {
    const float glass_a = bg_wallpaper_tex_.srv ? surface_opacity_ : 1.0f;
    ImGui::PushStyleColor(ImGuiCol_ChildBg,
                          ImVec4(pal_.bg_header.x, pal_.bg_header.y, pal_.bg_header.z, glass_a));
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
    ImGui::BeginChild("##top_bar", ImVec2(width, 66.0f), false, ImGuiWindowFlags_NoScrollbar);

    ImDrawList* dl = ImGui::GetWindowDrawList();
    const ImVec2 wp = ImGui::GetWindowPos();

    // Brand emblem + wordmark
    draw_velox_mark(dl, ImVec2(wp.x + 20.0f, wp.y + 18.0f), 30.0f);
    ImGui::SetCursorPos(ImVec2(58.0f, 22.0f));
    ImGui::PushFont(fonts_.title);
    ImGui::TextUnformatted("VELOX");
    ImGui::PopFont();

    // Primary Paste Link CTA
    ImGui::SetCursorPos(ImVec2(140.0f, 15.0f));
    if (draw_primary_button(core::tr(core::StrKey::PasteLink), ImVec2(124.0f, 36.0f))) {
        if (std::strlen(quick_url_buf_) > 0) {
            auto urls = Win32Platform::extract_all_urls(quick_url_buf_);
            if (urls.size() >= 2) {
                open_batch_modal(urls);
                quick_url_buf_[0] = '\0';
            } else if (urls.size() == 1) {
                open_inspector_for_url(std::move(urls[0]));
                quick_url_buf_[0] = '\0';
            }
        } else if (auto clip = Win32Platform::read_clipboard_text()) {
            auto urls = Win32Platform::extract_all_urls(*clip);
            if (urls.size() >= 2) {
                open_batch_modal(urls);
            } else if (urls.size() == 1) {
                open_inspector_for_url(std::move(urls[0]));
            }
        }
    }

    // Batch Import button (Ctrl+B / multi-URL / .txt drop)
    ImGui::SetCursorPos(ImVec2(272.0f, 15.0f));
    if (draw_ghost_button("Batch", ImVec2(72.0f, 36.0f))) {
        open_batch_modal();
    }
    if (ImGui::IsItemHovered()) {
        ImGui::SetTooltip("Batch Link Import (Ctrl+B) — paste 20-50 links or drop a .txt file");
    }

    // Inline Quick URL input
    const float right_cluster_w = 355.0f;
    const float input_x = 354.0f;
    const float input_w = std::max(140.0f, width - input_x - right_cluster_w);

    ImGui::SetCursorPos(ImVec2(input_x, 15.0f));
    ImGui::SetNextItemWidth(input_w);
    ImGui::PushStyleVar(ImGuiStyleVar_FramePadding, ImVec2(12.0f, 9.0f));
    if (ImGui::InputTextWithHint("##quick_url", core::tr(core::StrKey::QuickUrlHint),
                                 quick_url_buf_, sizeof(quick_url_buf_),
                                 ImGuiInputTextFlags_EnterReturnsTrue)) {
        if (auto u = Win32Platform::extract_first_url(quick_url_buf_)) {
            open_inspector_for_url(*u);
            quick_url_buf_[0] = '\0';
        }
    }
    ImGui::PopStyleVar();

    // Right cluster: Clipboard Watcher Toggle + Theme Switcher + Settings
    float rx = width - right_cluster_w + 14.0f;
    ImGui::SetCursorPos(ImVec2(rx, 22.0f));
    draw_pill_toggle("##clip_watch", &clipboard_watch_);
    if (ImGui::IsItemHovered()) {
        ImGui::SetTooltip("%s", core::tr(core::StrKey::WatchTooltip));
    }

    ImGui::SetCursorPos(ImVec2(rx + 48.0f, 24.0f));
    ImGui::PushStyleColor(ImGuiCol_Text, clipboard_watch_ ? pal_.text_primary : pal_.text_muted);
    ImGui::TextUnformatted(core::tr(core::StrKey::WatchLabel));
    ImGui::PopStyleColor();

    // Theme cycler button (cycles Obsidian -> Alabaster -> Graphite -> Crimson)
    ImGui::SetCursorPos(ImVec2(rx + 108.0f, 16.0f));
    const std::string theme_btn = std::format("{}: {}", core::tr(core::StrKey::ThemePrefix), pal_.name);
    if (draw_ghost_button(theme_btn.c_str(), ImVec2(134.0f, 34.0f))) {
        const int next = (static_cast<int>(theme_) + 1) % 4;
        set_theme(static_cast<ThemeId>(next));
        save_persistent_config();
    }

    // Settings button
    ImGui::SetCursorPos(ImVec2(rx + 250.0f, 16.0f));
    if (draw_ghost_button(core::tr(core::StrKey::SettingsBtn), ImVec2(86.0f, 34.0f))) {
        show_settings_modal_ = true;
    }

    // Bottom hairline rule
    dl->AddLine(ImVec2(wp.x, wp.y + 65.0f), ImVec2(wp.x + width, wp.y + 65.0f),
                to_u32(pal_.border), 1.0f);

    ImGui::EndChild();
    ImGui::PopStyleVar(2);
    ImGui::PopStyleColor();
}

// ============================================================================
// Sub-Navigation Filter Strip
// ============================================================================

void VeloxApp::render_filter_strip(float width, const std::vector<DownloadJobSnapshot>& jobs) {
    const float glass_a = bg_wallpaper_tex_.srv ? (surface_opacity_ * 0.72f) : 1.0f;
    ImGui::PushStyleColor(ImGuiCol_ChildBg,
                          ImVec4(pal_.bg_canvas.x, pal_.bg_canvas.y, pal_.bg_canvas.z, glass_a));
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
    ImGui::BeginChild("##filter_strip", ImVec2(width, 44.0f), false, ImGuiWindowFlags_NoScrollbar);

    ImDrawList* dl = ImGui::GetWindowDrawList();
    const ImVec2 wp = ImGui::GetWindowPos();

    std::size_t n_all = jobs.size(), n_act = 0, n_vid = 0, n_aud = 0, n_done = 0;
    for (const auto& j : jobs) {
        if (j.state == JobState::DownloadingVideo || j.state == JobState::DownloadingAudio ||
            j.state == JobState::Extracting || j.state == JobState::Muxing ||
            j.state == JobState::Transcoding || j.state == JobState::Paused ||
            j.state == JobState::Queued) {
            ++n_act;
        }
        if (j.is_audio_only) ++n_aud; else ++n_vid;
        if (j.state == JobState::Completed) ++n_done;
    }

    struct TabDef { QueueFilter f; std::string label; };
    const TabDef tabs[] = {
        {QueueFilter::All,       std::format("{} ({})", core::tr(core::StrKey::TabAll), n_all)},
        {QueueFilter::Active,    std::format("{} ({})", core::tr(core::StrKey::TabActive), n_act)},
        {QueueFilter::Video,     std::format("{} ({})", core::tr(core::StrKey::TabVideo), n_vid)},
        {QueueFilter::Audio,     std::format("{} ({})", core::tr(core::StrKey::TabAudio), n_aud)},
        {QueueFilter::Completed, std::format("{} ({})", core::tr(core::StrKey::TabCompleted), n_done)}
    };

    float tx = 20.0f;
    for (const auto& t : tabs) {
        const bool active = (filter_ == t.f);
        ImGui::PushFont(active ? fonts_.semibold : fonts_.regular);
        const ImVec2 sz = ImGui::CalcTextSize(t.label.c_str());
        ImGui::SetCursorPos(ImVec2(tx, 12.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, active ? pal_.text_primary : pal_.text_muted);
        ImGui::TextUnformatted(t.label.c_str());
        ImGui::PopStyleColor();

        ImGui::SetCursorPos(ImVec2(tx - 4.0f, 6.0f));
        ImGui::InvisibleButton(t.label.c_str(), ImVec2(sz.x + 8.0f, 32.0f));
        if (ImGui::IsItemClicked()) {
            filter_ = t.f;
        }
        if (active) {
            dl->AddLine(ImVec2(wp.x + tx, wp.y + 42.0f),
                        ImVec2(wp.x + tx + sz.x, wp.y + 42.0f),
                        to_u32(pal_.accent_bg), 2.0f);
        }
        ImGui::PopFont();
        tx += sz.x + 24.0f;
    }

    // Search filter + Clear Completed on right
    const float clear_w = 112.0f;
    const float search_w = 190.0f;
    ImGui::SetCursorPos(ImVec2(width - clear_w - search_w - 30.0f, 7.0f));
    ImGui::SetNextItemWidth(search_w);
    ImGui::PushStyleVar(ImGuiStyleVar_FramePadding, ImVec2(10.0f, 5.0f));
    ImGui::InputTextWithHint("##search_queue", core::tr(core::StrKey::FilterQueueHint), search_buf_, sizeof(search_buf_));
    ImGui::PopStyleVar();

    ImGui::SetCursorPos(ImVec2(width - clear_w - 20.0f, 7.0f));
    if (draw_ghost_button(core::tr(core::StrKey::ClearDone), ImVec2(clear_w, 29.0f))) {
        manager_.clear_completed();
    }

    dl->AddLine(ImVec2(wp.x, wp.y + 43.0f), ImVec2(wp.x + width, wp.y + 43.0f),
                to_u32(pal_.border), 1.0f);

    ImGui::EndChild();
    ImGui::PopStyleVar(2);
    ImGui::PopStyleColor();
}

// ============================================================================
// Clipboard Watcher Floating Banner
// ============================================================================

void VeloxApp::render_clipboard_banner(float width) {
    ImGui::PushStyleColor(ImGuiCol_ChildBg, pal_.bg_surface);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
    ImGui::BeginChild("##clip_banner", ImVec2(width, 50.0f), false, ImGuiWindowFlags_NoScrollbar);

    ImDrawList* dl = ImGui::GetWindowDrawList();
    const ImVec2 wp = ImGui::GetWindowPos();

    // Accent left indicator strip
    dl->AddRectFilled(ImVec2(wp.x, wp.y), ImVec2(wp.x + 3.0f, wp.y + 50.0f), to_u32(pal_.accent_bg));

    ImGui::SetCursorPos(ImVec2(20.0f, 15.0f));
    ImGui::PushFont(fonts_.semibold);
    ImGui::TextUnformatted(core::tr(core::StrKey::ClipboardTag));
    ImGui::PopFont();

    ImGui::SameLine(0.0f, 12.0f);
    ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
    std::string display_url = pending_clipboard_url_;
    if (display_url.size() > 54) display_url = display_url.substr(0, 51) + "...";
    ImGui::TextUnformatted(display_url.c_str());
    ImGui::PopStyleColor();

    float bx = width - 412.0f;
    ImGui::SetCursorPos(ImVec2(bx, 9.0f));
    if (draw_primary_button(core::tr(core::StrKey::Download1080Now), ImVec2(106.0f, 32.0f))) {
        manager_.quick_download(pending_clipboard_url_, core::QualityPreference::P1080,
                                build_enqueue_options());
        show_clipboard_banner_ = false;
    }

    ImGui::SetCursorPos(ImVec2(bx + 112.0f, 9.0f));
    if (draw_ghost_button(core::tr(core::StrKey::DownloadMaxNow), ImVec2(90.0f, 32.0f))) {
        manager_.quick_download(pending_clipboard_url_, core::QualityPreference::Best,
                                build_enqueue_options());
        show_clipboard_banner_ = false;
    }

    ImGui::SetCursorPos(ImVec2(bx + 208.0f, 9.0f));
    if (draw_ghost_button(core::tr(core::StrKey::InspectBtn), ImVec2(100.0f, 32.0f))) {
        open_inspector_for_url(pending_clipboard_url_);
        show_clipboard_banner_ = false;
    }

    ImGui::SetCursorPos(ImVec2(bx + 314.0f, 9.0f));
    if (draw_ghost_button(core::tr(core::StrKey::DismissBtn), ImVec2(78.0f, 32.0f))) {
        show_clipboard_banner_ = false;
    }

    dl->AddLine(ImVec2(wp.x, wp.y + 49.0f), ImVec2(wp.x + width, wp.y + 49.0f),
                to_u32(pal_.border), 1.0f);

    ImGui::EndChild();
    ImGui::PopStyleVar(2);
    ImGui::PopStyleColor();
}

// ============================================================================
// Queue Canvas & Cards
// ============================================================================

void VeloxApp::render_queue_area(float width,
                                 float height,
                                 const std::vector<DownloadJobSnapshot>& jobs) {
    ImGui::PushStyleColor(ImGuiCol_ChildBg, ImVec4(0.0f, 0.0f, 0.0f, 0.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
    ImGui::BeginChild("##queue_scroll", ImVec2(width, height), false);

    const std::string qsearch = to_lower_copy(search_buf_);
    std::vector<const DownloadJobSnapshot*> visible;
    for (const auto& j : jobs) {
        if (filter_ == QueueFilter::Active &&
            !(j.state == JobState::Queued || j.state == JobState::Extracting ||
              j.state == JobState::DownloadingVideo || j.state == JobState::DownloadingAudio ||
              j.state == JobState::Muxing || j.state == JobState::Transcoding ||
              j.state == JobState::Paused)) continue;
        if (filter_ == QueueFilter::Video && j.is_audio_only) continue;
        if (filter_ == QueueFilter::Audio && !j.is_audio_only) continue;
        if (filter_ == QueueFilter::Completed && j.state != JobState::Completed) continue;

        if (!qsearch.empty() &&
            to_lower_copy(j.title).find(qsearch) == std::string::npos &&
            to_lower_copy(j.author).find(qsearch) == std::string::npos) {
            continue;
        }
        visible.push_back(&j);
    }

    if (visible.empty()) {
        // Minimalist architectural empty state
        const float cx = width * 0.5f;
        const float cy = height * 0.45f;
        ImDrawList* dl = ImGui::GetWindowDrawList();
        const ImVec2 wp = ImGui::GetWindowPos();

        draw_velox_mark(dl, ImVec2(wp.x + cx - 26.0f, wp.y + cy - 68.0f), 52.0f);

        const char* heading = jobs.empty() ? core::tr(core::StrKey::EmptyTitle)
                                           : core::tr(core::StrKey::EmptyNoMatch);
        ImGui::PushFont(fonts_.title);
        const ImVec2 hsz = ImGui::CalcTextSize(heading);
        ImGui::SetCursorPos(ImVec2(cx - hsz.x * 0.5f, cy));
        ImGui::TextUnformatted(heading);
        ImGui::PopFont();

        const char* sub = core::tr(core::StrKey::EmptySubtitle);
        const ImVec2 ssz = ImGui::CalcTextSize(sub);
        ImGui::SetCursorPos(ImVec2(cx - ssz.x * 0.5f, cy + 30.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        ImGui::TextUnformatted(sub);
        ImGui::PopStyleColor();

        ImGui::SetCursorPos(ImVec2(cx - 86.0f, cy + 68.0f));
        if (draw_primary_button(core::tr(core::StrKey::PasteLink), ImVec2(172.0f, 38.0f))) {
            if (auto clip = Win32Platform::read_clipboard_text()) {
                if (auto u = Win32Platform::extract_first_url(*clip)) {
                    open_inspector_for_url(*u);
                }
            }
        }
    } else {
        const float pad = 20.0f;
        const float card_w = width - pad * 2.0f - 8.0f;
        ImGui::SetCursorPos(ImVec2(pad, 16.0f));
        for (const auto* job : visible) {
            ImGui::SetCursorPosX(pad);
            render_job_card(*job, card_w);
            ImGui::Dummy(ImVec2(0.0f, 10.0f));
        }
        ImGui::Dummy(ImVec2(0.0f, 14.0f));
    }

    ImGui::EndChild();
    ImGui::PopStyleVar(2);
    ImGui::PopStyleColor();
}

void VeloxApp::render_job_card(const DownloadJobSnapshot& job, float card_width) {
    const float card_h = 104.0f;
    ImGui::PushID(static_cast<int>(job.id));

    const float glass_a = bg_wallpaper_tex_.srv ? surface_opacity_ : 1.0f;
    ImGui::PushStyleColor(ImGuiCol_ChildBg,
                          ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, glass_a));
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 10.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 1.0f);
    ImGui::BeginChild("##card", ImVec2(card_width, card_h), true, ImGuiWindowFlags_NoScrollbar);

    ImDrawList* dl = ImGui::GetWindowDrawList();
    const ImVec2 cp = ImGui::GetWindowPos();

    // 1. Live 16:9 Video Thumbnail (136 x 76)
    const ImVec2 t0(cp.x + 14.0f, cp.y + 14.0f);
    const ImVec2 t1(t0.x + 136.0f, t0.y + 76.0f);
    if (auto it = job_textures_.find(job.id); it != job_textures_.end() && it->second.srv) {
        dl->AddImageRounded(reinterpret_cast<ImTextureID>(it->second.srv),
                            t0, t1, ImVec2(0, 0), ImVec2(1, 1), IM_COL32_WHITE, 7.0f);
    } else {
        dl->AddRectFilled(t0, t1, to_u32(pal_.bg_input), 7.0f);
        dl->AddRect(t0, t1, to_u32(pal_.border), 7.0f);
        draw_velox_mark(dl, ImVec2(t0.x + 56.0f, t0.y + 26.0f), 24.0f);
    }

    // Duration pill overlaid on thumbnail corner
    if (job.duration_seconds > 0) {
        const std::string dur = fmt_duration(job.duration_seconds);
        ImGui::PushFont(fonts_.mono);
        const ImVec2 dsz = ImGui::CalcTextSize(dur.c_str());
        const ImVec2 p0(t1.x - dsz.x - 12.0f, t1.y - dsz.y - 8.0f);
        const ImVec2 p1(t1.x - 5.0f, t1.y - 4.0f);
        dl->AddRectFilled(p0, p1, IM_COL32(9, 9, 11, 215), 4.0f);
        dl->AddText(ImVec2(p0.x + 4.0f, p0.y + 2.0f), IM_COL32(250, 250, 250, 255), dur.c_str());
        ImGui::PopFont();
    }

    // 2. Title + Metadata + Progress Bar + Chunk Blocks
    const float info_x = 166.0f;
    const float right_w = 210.0f;
    const float info_w = std::max(180.0f, card_width - info_x - right_w - 16.0f);

    ImGui::SetCursorPos(ImVec2(info_x, 14.0f));
    ImGui::PushFont(fonts_.semibold);
    std::string title = job.title;
    if (title.size() > 78) title = title.substr(0, 75) + "...";
    ImGui::TextUnformatted(title.c_str());
    ImGui::PopFont();

    // Subtitle metadata line
    ImGui::SetCursorPos(ImVec2(info_x, 38.0f));
    ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
    std::string meta = job.author.empty() ? job.extractor_name : job.author;
    if (!job.quality_label.empty()) meta += std::format("  ·  {}", job.quality_label);
    if (!job.codec_summary.empty()) meta += std::format("  ·  {}", job.codec_summary);
    if (!job.container.empty()) {
        std::string ext = job.container;
        std::transform(ext.begin(), ext.end(), ext.begin(),
                       [](unsigned char c) { return static_cast<char>(std::toupper(c)); });
        meta += std::format("  ·  {}", ext);
    }
    ImGui::TextUnformatted(meta.c_str());
    ImGui::PopStyleColor();

    // Progress Bar (4px crisp monochrome architectural track)
    const float bar_y = cp.y + 66.0f;
    const ImVec2 b0(cp.x + info_x, bar_y);
    const ImVec2 b1(cp.x + info_x + info_w, bar_y + 4.0f);
    dl->AddRectFilled(b0, b1, to_u32(pal_.progress_track), 2.0f);
    const float fill_w = info_w * std::clamp(job.progress, 0.0f, 1.0f);
    if (fill_w > 1.0f) {
        const ImU32 fill_col = (job.state == JobState::Failed)
                                   ? to_u32(pal_.danger_fg)
                                   : to_u32(pal_.progress_fill);
        dl->AddRectFilled(b0, ImVec2(b0.x + fill_w, b1.y), fill_col, 2.0f);
    }

    // Status + per-chunk telemetry strip
    ImGui::SetCursorPos(ImVec2(info_x, 76.0f));
    ImGui::PushFont(fonts_.mono);
    if (job.state == JobState::Failed) {
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.danger_fg);
        std::string err = job.error_message;
        if (err.size() > 68) err = err.substr(0, 65) + "...";
        ImGui::TextUnformatted(err.c_str());
        ImGui::PopStyleColor();
    } else {
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
        std::string st_str = std::format("{}  ·  {} / {}",
                                         state_label(job.state),
                                         fmt_bytes(job.downloaded_bytes),
                                         fmt_bytes(job.total_bytes));
        ImGui::TextUnformatted(st_str.c_str());
        ImGui::PopStyleColor();
    }
    ImGui::PopFont();

    // Render live multi-threaded Range chunk blocks when actively downloading
    if (!job.chunks.empty() &&
        (job.state == JobState::DownloadingVideo || job.state == JobState::DownloadingAudio)) {
        const float cx0 = cp.x + info_x + info_w - static_cast<float>(job.chunks.size()) * 11.0f;
        const float cy0 = cp.y + 79.0f;
        for (std::size_t i = 0; i < job.chunks.size(); ++i) {
            const ImVec2 r0(cx0 + static_cast<float>(i) * 11.0f, cy0);
            const ImVec2 r1(r0.x + 8.0f, r0.y + 8.0f);
            ImU32 col = to_u32(pal_.progress_track);
            if (job.chunks[i] == core::ChunkState::Completed) col = to_u32(pal_.accent_bg);
            else if (job.chunks[i] == core::ChunkState::Downloading) col = to_u32(pal_.text_secondary);
            else if (job.chunks[i] == core::ChunkState::Failed) col = to_u32(pal_.danger_fg);
            dl->AddRectFilled(r0, r1, col, 2.0f);
        }
    }

    // 3. Right telemetry + action buttons
    const float rx = card_width - right_w;
    const bool is_running =
        (job.state == JobState::Queued || job.state == JobState::Extracting ||
         job.state == JobState::DownloadingVideo || job.state == JobState::DownloadingAudio ||
         job.state == JobState::Muxing || job.state == JobState::Transcoding);

    if (is_running) {
        ImGui::SetCursorPos(ImVec2(rx, 18.0f));
        ImGui::PushFont(fonts_.mono);
        const std::string pct = std::format("{:5.1f}%  {}",
                                            job.progress * 100.0f,
                                            fmt_speed(job.speed_bps));
        ImGui::TextUnformatted(pct.c_str());

        ImGui::SetCursorPos(ImVec2(rx, 38.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
        const std::string eta = std::format("ETA {}", fmt_eta(job.eta_seconds));
        ImGui::TextUnformatted(eta.c_str());
        ImGui::PopStyleColor();
        ImGui::PopFont();

        ImGui::SetCursorPos(ImVec2(rx + 6.0f, 58.0f));
        if (draw_ghost_button(core::tr(core::StrKey::BtnPause), ImVec2(88.0f, 30.0f))) {
            manager_.pause_job(job.id);
        }
        ImGui::SameLine(0.0f, 6.0f);
        if (draw_ghost_button(core::tr(core::StrKey::BtnCancel), ImVec2(88.0f, 30.0f))) {
            manager_.cancel_job(job.id);
        }
    } else if (job.state == JobState::Paused) {
        ImGui::SetCursorPos(ImVec2(rx + 6.0f, 18.0f));
        ImGui::PushFont(fonts_.mono);
        const std::string pct = std::format("{:5.1f}%  {}",
                                            job.progress * 100.0f,
                                            core::tr(core::StrKey::StatePaused));
        ImGui::TextUnformatted(pct.c_str());
        ImGui::PopFont();

        ImGui::SetCursorPos(ImVec2(rx + 6.0f, 54.0f));
        if (draw_primary_button(core::tr(core::StrKey::BtnResume), ImVec2(96.0f, 32.0f))) {
            manager_.resume_job(job.id);
        }
        ImGui::SameLine(0.0f, 6.0f);
        if (draw_ghost_button("X", ImVec2(32.0f, 32.0f))) {
            manager_.remove_job(job.id);
        }
    } else if (job.state == JobState::Completed) {
        ImGui::SetCursorPos(ImVec2(rx + 8.0f, 18.0f));
        ImGui::PushFont(fonts_.mono);
        ImGui::TextUnformatted(fmt_bytes(job.total_bytes).c_str());
        ImGui::PopFont();

        ImGui::SetCursorPos(ImVec2(rx + 4.0f, 54.0f));
        if (draw_primary_button(core::tr(core::StrKey::BtnPlay), ImVec2(66.0f, 32.0f))) {
            Win32Platform::open_file(job.output_path);
        }
        ImGui::SameLine(0.0f, 6.0f);
        if (draw_ghost_button(core::tr(core::StrKey::BtnFolder), ImVec2(72.0f, 32.0f))) {
            Win32Platform::reveal_in_explorer(job.output_path);
        }
        ImGui::SameLine(0.0f, 6.0f);
        if (draw_ghost_button("X", ImVec2(32.0f, 32.0f))) {
            manager_.remove_job(job.id);
        }
    } else {
        ImGui::SetCursorPos(ImVec2(rx + 6.0f, 54.0f));
        if (draw_primary_button("Retry", ImVec2(86.0f, 32.0f))) {
            manager_.resume_job(job.id);
        }
        ImGui::SameLine(0.0f, 6.0f);
        if (draw_ghost_button(core::tr(core::StrKey::BtnRemove), ImVec2(90.0f, 32.0f))) {
            manager_.remove_job(job.id);
        }
    }

    ImGui::EndChild();
    ImGui::PopStyleVar(2);
    ImGui::PopStyleColor();
    ImGui::PopID();
}

// ============================================================================
// Bottom Live Throughput Telemetry Dock
// ============================================================================

void VeloxApp::render_telemetry_dock(float width) {
    const auto t = manager_.telemetry();

    const float glass_a = bg_wallpaper_tex_.srv ? surface_opacity_ : 1.0f;
    ImGui::PushStyleColor(ImGuiCol_ChildBg,
                          ImVec4(pal_.bg_header.x, pal_.bg_header.y, pal_.bg_header.z, glass_a));
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
    ImGui::BeginChild("##telemetry_dock", ImVec2(width, 58.0f), false, ImGuiWindowFlags_NoScrollbar);

    ImDrawList* dl = ImGui::GetWindowDrawList();
    const ImVec2 wp = ImGui::GetWindowPos();
    dl->AddLine(ImVec2(wp.x, wp.y), ImVec2(wp.x + width, wp.y), to_u32(pal_.border), 1.0f);

    // Live 60s Throughput Sparkline Graph
    draw_sparkline(dl, ImVec2(wp.x + 20.0f, wp.y + 12.0f), ImVec2(200.0f, 34.0f),
                   t.speed_mbps_history, t.peak_mbps);

    ImGui::PushFont(fonts_.mono);
    ImGui::SetCursorPos(ImVec2(236.0f, 13.0f));
    const std::string speed_line = std::format("{:.2f} MB/s", t.current_mbps);
    ImGui::TextUnformatted(speed_line.c_str());

    ImGui::SetCursorPos(ImVec2(236.0f, 32.0f));
    ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
    const std::string stats_bytes = total_bytes_downloaded_ > 0 ? fmt_bytes(total_bytes_downloaded_) : "0 MB";
    const std::string peak_line = std::format("{} {:.1f} MB/s  ·  {} {}  ·  {} saved ({})",
                                              core::tr(core::StrKey::PeakLabel),
                                              t.peak_mbps, t.active_count,
                                              core::tr(core::StrKey::ActiveLabel),
                                              total_downloads_completed_, stats_bytes);
    ImGui::TextUnformatted(peak_line.c_str());
    ImGui::PopStyleColor();

    // Right side: engine architecture tag + Ctrl+K Command Palette trigger pill
    const float cmd_btn_w = 76.0f;
    const std::string right_info = (rate_limit_mbps_ > 0)
        ? std::format("{} {}  ·  {} {} MB/s  ·  HTTP/2",
                      default_threads_, core::tr(core::StrKey::ThreadsLabel),
                      core::tr(core::StrKey::CapLabel), rate_limit_mbps_)
        : std::format("{} {}  ·  HTTP/2 · QuickJS",
                      default_threads_, core::tr(core::StrKey::ThreadsLabel));
    const ImVec2 rsz = ImGui::CalcTextSize(right_info.c_str());
    const float cmd_x = width - cmd_btn_w - 20.0f;
    if (cmd_x - rsz.x - 16.0f > 560.0f) {
        ImGui::SetCursorPos(ImVec2(cmd_x - rsz.x - 16.0f, 21.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
        ImGui::TextUnformatted(right_info.c_str());
        ImGui::PopStyleColor();
    }
    ImGui::PopFont();

    ImGui::SetCursorPos(ImVec2(cmd_x, 15.0f));
    ImGui::PushFont(fonts_.mono);
    if (draw_ghost_button("Ctrl+K", ImVec2(cmd_btn_w, 28.0f))) {
        show_cmd_palette_ = true;
        cmd_palette_just_opened_ = true;
        cmd_search_buf_[0] = '\0';
        cmd_selected_idx_ = 0;
    }
    ImGui::PopFont();
    if (ImGui::IsItemHovered()) {
        ImGui::SetTooltip("Open Command Palette & Download Stats (Ctrl+K)");
    }

    ImGui::EndChild();
    ImGui::PopStyleVar(2);
    ImGui::PopStyleColor();
}

// ============================================================================
// VELOX Format Inspector Modal (Bespoke Monochrome Sheet)
// ============================================================================

void VeloxApp::render_inspector_modal() {
    ImGui::OpenPopup("##velox_inspector_modal");

    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 modal_sz(std::min(700.0f, vp->Size.x - 60.0f),
                          std::min(560.0f, vp->Size.y - 60.0f));
    ImGui::SetNextWindowPos(
        ImVec2(vp->Pos.x + (vp->Size.x - modal_sz.x) * 0.5f,
               vp->Pos.y + (vp->Size.y - modal_sz.y) * 0.5f),
        ImGuiCond_Always);
    ImGui::SetNextWindowSize(modal_sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 22.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 12.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.border_strong);

    if (ImGui::BeginPopupModal("##velox_inspector_modal", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize |
                               ImGuiWindowFlags_NoMove)) {
        // Header row
        ImGui::PushFont(fonts_.title);
        ImGui::TextUnformatted(core::tr(core::StrKey::PrepareDownload));
        ImGui::PopFont();

        ImGui::SameLine(modal_sz.x - 56.0f);
        if (draw_ghost_button("X", ImVec2(32.0f, 30.0f))) {
            show_inspector_modal_ = false;
            ImGui::CloseCurrentPopup();
        }

        ImGui::Dummy(ImVec2(0.0f, 10.0f));

        if (!inspection_ready_) {
            ImGui::Dummy(ImVec2(0.0f, 140.0f));
            const char* msg = core::tr(core::StrKey::ExtractingManifest);
            const ImVec2 msz = ImGui::CalcTextSize(msg);
            ImGui::SetCursorPosX((modal_sz.x - msz.x) * 0.5f);
            ImGui::PushFont(fonts_.semibold);
            ImGui::TextUnformatted(msg);
            ImGui::PopFont();

            const char* sub = core::tr(core::StrKey::ExtractingSubtitle);
            const ImVec2 ssz = ImGui::CalcTextSize(sub);
            ImGui::SetCursorPosX((modal_sz.x - ssz.x) * 0.5f);
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            ImGui::TextUnformatted(sub);
            ImGui::PopStyleColor();
        } else if (!inspection_error_.empty()) {
            ImGui::Dummy(ImVec2(0.0f, 40.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.danger_fg);
            ImGui::TextWrapped("%s: %s", core::tr(core::StrKey::StateFailed), inspection_error_.c_str());
            ImGui::PopStyleColor();
            ImGui::Dummy(ImVec2(0.0f, 20.0f));
            if (draw_ghost_button(core::tr(core::StrKey::BtnClose), ImVec2(100.0f, 36.0f))) {
                show_inspector_modal_ = false;
                ImGui::CloseCurrentPopup();
            }
        } else if (inspection_is_playlist_) {
            // Playlist / Channel Queue Selector
            const float inner_w = modal_sz.x - 48.0f;
            ImGui::PushFont(fonts_.semibold);
            ImGui::TextUnformatted(inspected_playlist_.title.c_str());
            ImGui::PopFont();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            const std::string psub = std::format("{} {}",
                                                 inspected_playlist_.entries.size(),
                                                 core::tr(core::StrKey::PlaylistSubFormat));
            ImGui::TextUnformatted(psub.c_str());
            ImGui::PopStyleColor();
            ImGui::Dummy(ImVec2(0.0f, 8.0f));

            const float half_w = (inner_w - 12.0f) * 0.5f;
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::ItemRangeHeader));
            ImGui::PopStyleColor();
            ImGui::SetNextItemWidth(half_w);
            ImGui::InputText("##pl_range", playlist_range_buf_, sizeof(playlist_range_buf_));
            ImGui::EndGroup();

            ImGui::SameLine(0.0f, 12.0f);
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::QualityFormatHeader));
            ImGui::PopStyleColor();
            const char* pl_quals[] = {"1080p (Recommended)", "Best / 4K Max", "720p HD", "Audio Only (MP3 320k)"};
            ImGui::SetNextItemWidth(half_w);
            ImGui::Combo("##pl_qual", &playlist_quality_idx_, pl_quals, 4);
            ImGui::EndGroup();

            ImGui::Dummy(ImVec2(0.0f, 8.0f));
            ImGui::PushStyleColor(ImGuiCol_ChildBg, pal_.bg_input);
            ImGui::BeginChild("##pl_entries", ImVec2(inner_w, 260.0f), true);
            for (std::size_t i = 0; i < inspected_playlist_.entries.size(); ++i) {
                ImGui::PushFont(fonts_.mono);
                ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
                ImGui::Text("%3zu.", i + 1);
                ImGui::PopStyleColor();
                ImGui::PopFont();
                ImGui::SameLine(0.0f, 10.0f);
                ImGui::TextUnformatted(inspected_playlist_.entries[i].title.c_str());
            }
            ImGui::EndChild();
            ImGui::PopStyleColor();

            ImGui::Dummy(ImVec2(0.0f, 12.0f));
            if (draw_ghost_button(core::tr(core::StrKey::BtnCancel), ImVec2(104.0f, 34.0f))) {
                show_inspector_modal_ = false;
                ImGui::CloseCurrentPopup();
            }
            ImGui::SameLine(inner_w - 168.0f);
            if (draw_primary_button(core::tr(core::StrKey::BtnQueuePlaylist), ImVec2(168.0f, 34.0f))) {
                const auto idxs = core::parse_playlist_items(playlist_range_buf_,
                                                             inspected_playlist_.entries.size());
                core::QualityPreference qp = core::QualityPreference::P1080;
                core::AudioOutputFormat af = core::AudioOutputFormat::Original;
                if (playlist_quality_idx_ == 1) qp = core::QualityPreference::Best;
                else if (playlist_quality_idx_ == 2) qp = core::QualityPreference::P720;
                else if (playlist_quality_idx_ == 3) {
                    qp = core::QualityPreference::AudioOnly;
                    af = core::AudioOutputFormat::Mp3;
                }
                for (std::size_t idx : idxs) {
                    manager_.quick_download(inspected_playlist_.entries[idx].url,
                                            qp,
                                            build_enqueue_options({}, af));
                }
                show_inspector_modal_ = false;
                ImGui::CloseCurrentPopup();
            }
        } else {
            // Media Preview Strip
            const float inner_w = modal_sz.x - 48.0f;
            ImDrawList* dl = ImGui::GetWindowDrawList();
            const ImVec2 sp = ImGui::GetCursorScreenPos();
            const ImVec2 t0 = sp;
            const ImVec2 t1(t0.x + 116.0f, t0.y + 65.0f);

            if (inspected_thumb_tex_.srv) {
                dl->AddImageRounded(reinterpret_cast<ImTextureID>(inspected_thumb_tex_.srv),
                                    t0, t1, ImVec2(0, 0), ImVec2(1, 1), IM_COL32_WHITE, 6.0f);
            } else {
                dl->AddRectFilled(t0, t1, to_u32(pal_.bg_input), 6.0f);
            }

            ImGui::SetCursorPosX(24.0f + 130.0f);
            ImGui::BeginGroup();
            ImGui::PushFont(fonts_.semibold);
            std::string ttitle = inspected_info_.title;
            if (ttitle.size() > 64) ttitle = ttitle.substr(0, 61) + "...";
            ImGui::TextUnformatted(ttitle.c_str());
            ImGui::PopFont();

            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            std::string sub = std::format("{}  ·  {}  ·  {} streams",
                                          inspected_info_.author.empty() ? inspected_info_.extractor_name : inspected_info_.author,
                                          fmt_duration(inspected_info_.duration_seconds),
                                          inspected_info_.formats.size());
            if (!inspected_info_.chapters.empty()) {
                sub += std::format("  ·  {} chapters", inspected_info_.chapters.size());
            }
            ImGui::TextUnformatted(sub.c_str());
            ImGui::PopStyleColor();
            ImGui::EndGroup();

            ImGui::SetCursorPosY(sp.y - ImGui::GetWindowPos().y + 76.0f);

            // Filter controls row: Mode + Container/AudioFmt + Codec/Subtitles
            const float third_w = (inner_w - 20.0f) / 3.0f;
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::ModeHeader));
            ImGui::PopStyleColor();
            int mode_idx = inspector_audio_only_ ? 1 : 0;
            const char* modes[] = {
                core::tr(core::StrKey::ModeVideoAudio),
                core::tr(core::StrKey::ModeAudioOnly)
            };
            ImGui::SetNextItemWidth(third_w);
            if (ImGui::Combo("##mode", &mode_idx, modes, 2)) {
                inspector_audio_only_ = (mode_idx == 1);
                rebuild_inspector_options();
            }
            ImGui::EndGroup();

            ImGui::SameLine(0.0f, 10.0f);
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(inspector_audio_only_
                                       ? core::tr(core::StrKey::AudioFormatHeader)
                                       : core::tr(core::StrKey::ContainerCodecHeader));
            ImGui::PopStyleColor();
            if (inspector_audio_only_) {
                const char* afmts[] = {"Original (M4A/Opus)", "MP3 (320 kbps)", "FLAC (Lossless)", "OPUS (192 kbps)"};
                ImGui::SetNextItemWidth(third_w);
                ImGui::Combo("##audio_fmt", &inspector_audio_fmt_idx_, afmts, 4);
            } else {
                const char* containers[] = {"Auto", "MP4", "WEBM", "MKV"};
                const char* codecs[] = {"Auto", "H.264", "VP9", "AV1"};
                ImGui::SetNextItemWidth(third_w * 0.48f);
                if (ImGui::Combo("##container", &inspector_container_idx_, containers, 4)) {
                    rebuild_inspector_options();
                }
                ImGui::SameLine(0.0f, 6.0f);
                ImGui::SetNextItemWidth(third_w * 0.48f);
                if (ImGui::Combo("##codec", &inspector_codec_idx_, codecs, 4)) {
                    rebuild_inspector_options();
                }
            }
            ImGui::EndGroup();

            ImGui::SameLine(0.0f, 10.0f);
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::SubtitlesHeader));
            ImGui::PopStyleColor();
            ImGui::SetNextItemWidth(third_w);
            std::string cur_sub = (inspector_sub_idx_ == 0 ||
                                   inspector_sub_idx_ > static_cast<int>(inspected_info_.subtitles.size()))
                ? std::string(core::tr(core::StrKey::SubNone))
                : std::format("{} ({})",
                              inspected_info_.subtitles[static_cast<std::size_t>(inspector_sub_idx_ - 1)].name,
                              inspected_info_.subtitles[static_cast<std::size_t>(inspector_sub_idx_ - 1)].lang_code);
            if (ImGui::BeginCombo("##subs", cur_sub.c_str())) {
                if (ImGui::Selectable(core::tr(core::StrKey::SubNone), inspector_sub_idx_ == 0)) inspector_sub_idx_ = 0;
                for (std::size_t si = 0; si < inspected_info_.subtitles.size(); ++si) {
                    const std::string lbl = std::format("{} ({})",
                                                        inspected_info_.subtitles[si].name,
                                                        inspected_info_.subtitles[si].lang_code);
                    if (ImGui::Selectable(lbl.c_str(), inspector_sub_idx_ == static_cast<int>(si + 1))) {
                        inspector_sub_idx_ = static_cast<int>(si + 1);
                    }
                }
                ImGui::EndCombo();
            }
            ImGui::EndGroup();

            ImGui::Dummy(ImVec2(0.0f, 8.0f));

            // Column headers
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::QualityHeader));
            ImGui::SameLine(inner_w - 52.0f);
            ImGui::TextUnformatted(core::tr(core::StrKey::SizeHeader));
            ImGui::PopStyleColor();

            // Quality Radio Rows list
            ImGui::PushStyleColor(ImGuiCol_ChildBg, pal_.bg_input);
            ImGui::BeginChild("##quality_list", ImVec2(inner_w, 215.0f), true);

            if (inspector_options_.empty()) {
                ImGui::SetCursorPos(ImVec2(16.0f, 16.0f));
                ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
                ImGui::TextUnformatted(core::tr(core::StrKey::NoMatchingStreams));
                ImGui::PopStyleColor();
            } else {
                for (std::size_t i = 0; i < inspector_options_.size(); ++i) {
                    const auto& opt = inspector_options_[i];
                    const bool selected = (inspector_selected_option_ == static_cast<int>(i));

                    ImGui::PushID(static_cast<int>(i));
                    const ImVec2 rp = ImGui::GetCursorScreenPos();
                    const float row_w = inner_w - 18.0f;
                    const float row_h = 40.0f;

                    ImGui::InvisibleButton("##qrow", ImVec2(row_w, row_h));
                    const bool hovered = ImGui::IsItemHovered();
                    if (ImGui::IsItemClicked()) {
                        inspector_selected_option_ = static_cast<int>(i);
                    }

                    ImDrawList* rdl = ImGui::GetWindowDrawList();
                    if (selected) {
                        rdl->AddRectFilled(rp, ImVec2(rp.x + row_w, rp.y + row_h),
                                           to_u32(pal_.bg_surface_hover), 6.0f);
                    } else if (hovered) {
                        rdl->AddRectFilled(rp, ImVec2(rp.x + row_w, rp.y + row_h),
                                           to_u32(ImVec4(pal_.bg_surface_hover.x, pal_.bg_surface_hover.y,
                                                         pal_.bg_surface_hover.z, 0.55f)), 6.0f);
                    }

                    const ImVec2 rc(rp.x + 20.0f, rp.y + row_h * 0.5f);
                    rdl->AddCircle(rc, 7.5f, to_u32(selected ? pal_.accent_bg : pal_.text_muted), 24, 1.5f);
                    if (selected) {
                        rdl->AddCircleFilled(rc, 3.8f, to_u32(pal_.accent_bg), 20);
                    }

                    ImGui::PushFont(fonts_.semibold);
                    rdl->AddText(ImVec2(rp.x + 38.0f, rp.y + 11.0f),
                                 to_u32(pal_.text_primary), opt.label.c_str());
                    ImGui::PopFont();

                    if (!opt.badge.empty()) {
                        ImGui::PushFont(fonts_.mono);
                        const ImVec2 bsz = ImGui::CalcTextSize(opt.badge.c_str());
                        const ImVec2 bp0(rp.x + 106.0f, rp.y + 10.0f);
                        const ImVec2 bp1(bp0.x + bsz.x + 12.0f, bp0.y + 20.0f);
                        rdl->AddRectFilled(bp0, bp1, to_u32(pal_.badge_bg), 4.0f);
                        rdl->AddText(ImVec2(bp0.x + 6.0f, bp0.y + 3.0f),
                                     to_u32(pal_.badge_fg), opt.badge.c_str());
                        ImGui::PopFont();
                    }

                    std::string ext_up = opt.container;
                    std::transform(ext_up.begin(), ext_up.end(), ext_up.begin(),
                                   [](unsigned char c) { return static_cast<char>(std::toupper(c)); });
                    std::string spec = opt.video_codec.empty()
                        ? std::format("{} · {}", ext_up, opt.audio_codec)
                        : std::format("{} · {} + {} · {}fps",
                                      ext_up, opt.video_codec, opt.audio_codec,
                                      opt.fps > 0 ? opt.fps : 30);
                    ImGui::PushFont(fonts_.mono);
                    rdl->AddText(ImVec2(rp.x + 235.0f, rp.y + 12.0f),
                                 to_u32(pal_.text_secondary), spec.c_str());

                    const std::string sz_txt = fmt_bytes(opt.estimated_bytes);
                    const ImVec2 ssz = ImGui::CalcTextSize(sz_txt.c_str());
                    rdl->AddText(ImVec2(rp.x + row_w - ssz.x - 14.0f, rp.y + 12.0f),
                                 to_u32(pal_.text_primary), sz_txt.c_str());
                    ImGui::PopFont();

                    ImGui::PopID();
                }
            }
            ImGui::EndChild();
            ImGui::PopStyleColor();

            ImGui::Dummy(ImVec2(0.0f, 10.0f));

            // Footer: Output Path + Browse + Cancel + Download
            const float btn_area = 252.0f;
            ImGui::SetNextItemWidth(inner_w - btn_area - 84.0f);
            ImGui::InputText("##out_name", inspector_filename_buf_, sizeof(inspector_filename_buf_));

            ImGui::SameLine(0.0f, 8.0f);
            if (draw_ghost_button(core::tr(core::StrKey::BtnFolder), ImVec2(76.0f, 34.0f))) {
                if (auto dir = platform_.pick_folder(output_dir_)) {
                    output_dir_ = *dir;
                }
            }

            ImGui::SameLine(0.0f, 12.0f);
            if (draw_ghost_button(core::tr(core::StrKey::BtnCancel), ImVec2(98.0f, 34.0f))) {
                show_inspector_modal_ = false;
                ImGui::CloseCurrentPopup();
            }

            ImGui::SameLine(0.0f, 10.0f);
            const bool can_dl = !inspector_options_.empty() &&
                                inspector_selected_option_ >= 0 &&
                                inspector_selected_option_ < static_cast<int>(inspector_options_.size());
            if (!can_dl) ImGui::BeginDisabled();
            if (draw_primary_button(core::tr(core::StrKey::BtnDownload), ImVec2(130.0f, 34.0f)) && can_dl) {
                const auto afmt = inspector_audio_only_
                    ? static_cast<core::AudioOutputFormat>(std::clamp(inspector_audio_fmt_idx_, 0, 3))
                    : core::AudioOutputFormat::Original;
                std::optional<core::SubtitleTrack> sub_opt;
                if (inspector_sub_idx_ > 0 &&
                    inspector_sub_idx_ <= static_cast<int>(inspected_info_.subtitles.size())) {
                    sub_opt = inspected_info_.subtitles[static_cast<std::size_t>(inspector_sub_idx_ - 1)];
                }
                manager_.enqueue(
                    inspected_info_,
                    inspector_options_[static_cast<std::size_t>(inspector_selected_option_)],
                    build_enqueue_options(inspector_filename_buf_, afmt, std::move(sub_opt)),
                    inspected_thumb_bytes_);
                show_inspector_modal_ = false;
                ImGui::CloseCurrentPopup();
            }
            if (!can_dl) ImGui::EndDisabled();
        }

        ImGui::EndPopup();
    }

    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

// ============================================================================
// Settings Modal
// ============================================================================

void VeloxApp::render_settings_modal() {
    ImGui::OpenPopup("##velox_settings_modal");

    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 modal_sz(600.0f, 610.0f);
    ImGui::SetNextWindowPos(
        ImVec2(vp->Pos.x + (vp->Size.x - modal_sz.x) * 0.5f,
               vp->Pos.y + (vp->Size.y - modal_sz.y) * 0.5f),
        ImGuiCond_Always);
    ImGui::SetNextWindowSize(modal_sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 22.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 12.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.border_strong);

    if (ImGui::BeginPopupModal("##velox_settings_modal", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize |
                               ImGuiWindowFlags_NoMove)) {
        const float inner_w = modal_sz.x - 48.0f;

        // Title + Close
        ImGui::PushFont(fonts_.title);
        ImGui::TextUnformatted(core::tr(core::StrKey::PreferencesTitle));
        ImGui::PopFont();
        ImGui::SameLine(modal_sz.x - 56.0f);
        if (draw_ghost_button("X", ImVec2(32.0f, 30.0f))) {
            save_persistent_config();
            show_settings_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        ImGui::Dummy(ImVec2(0.0f, 10.0f));

        // 3 Clean Tab Buttons: Appearance | Engine & Network | Behavior & Updates
        const char* tab_names[] = {"Appearance & Glass", "Engine & Network", "Behavior & System"};
        const float tab_w = (inner_w - 16.0f) / 3.0f;
        for (int ti = 0; ti < 3; ++ti) {
            if (ti > 0) ImGui::SameLine(0.0f, 8.0f);
            const bool active = (settings_tab_ == ti);
            if (active ? draw_primary_button(tab_names[ti], ImVec2(tab_w, 32.0f))
                       : draw_ghost_button(tab_names[ti], ImVec2(tab_w, 32.0f))) {
                settings_tab_ = ti;
            }
        }
        ImGui::Dummy(ImVec2(0.0f, 12.0f));

        // Scrollable settings body
        ImGui::PushStyleColor(ImGuiCol_ChildBg, ImVec4(0, 0, 0, 0));
        ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
        ImGui::BeginChild("##settings_body", ImVec2(inner_w, modal_sz.y - 178.0f), false);

        const float half_w = (inner_w - 12.0f) * 0.5f;

        if (settings_tab_ == 0) {
            // --- TAB 0: APPEARANCE, CRIMSON THEME, WALLPAPER & GLASS ---
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::AppearanceHeader));
            ImGui::PopStyleColor();
            int th = static_cast<int>(theme_);
            const char* themes[] = {
                "Obsidian (Dark)", "Alabaster (Light)", "Graphite (Warm Dark)", "Crimson (Red Noir)"
            };
            ImGui::SetNextItemWidth(half_w);
            if (ImGui::Combo("##theme_sel", &th, themes, 4)) {
                set_theme(static_cast<ThemeId>(th));
                save_persistent_config();
            }
            ImGui::EndGroup();

            ImGui::SameLine(0.0f, 12.0f);
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::LanguageHeader));
            ImGui::PopStyleColor();
            const auto langs = core::I18n::supported_languages();
            const int cur_lang_idx = static_cast<int>(core::I18n::instance().language());
            ImGui::SetNextItemWidth(half_w);
            if (ImGui::BeginCombo("##lang_sel", langs[static_cast<std::size_t>(cur_lang_idx)].native_name.data())) {
                for (const auto& l : langs) {
                    const bool is_sel = (l.id == core::I18n::instance().language());
                    if (ImGui::Selectable(l.native_name.data(), is_sel)) {
                        core::I18n::instance().set_language(l.id);
                        save_persistent_config();
                    }
                }
                ImGui::EndCombo();
            }
            ImGui::EndGroup();

            ImGui::Dummy(ImVec2(0.0f, 12.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("CUSTOM BACKGROUND WALLPAPER");
            ImGui::PopStyleColor();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            if (bg_image_path_.empty()) {
                ImGui::TextUnformatted("None — using solid theme canvas");
            } else {
                ImGui::TextUnformatted(bg_image_path_.filename().string().c_str());
            }
            ImGui::PopStyleColor();
            if (draw_ghost_button("Choose Photo...", ImVec2(148.0f, 32.0f))) {
                if (auto img = platform_.pick_image_file()) {
                    bg_image_path_ = *img;
                    load_wallpaper_texture(bg_image_path_);
                    apply_visual_settings();
                    save_persistent_config();
                }
            }
            if (!bg_image_path_.empty()) {
                ImGui::SameLine(0.0f, 8.0f);
                if (draw_ghost_button("Clear Photo", ImVec2(106.0f, 32.0f))) {
                    bg_image_path_.clear();
                    bg_wallpaper_tex_.release();
                    apply_visual_settings();
                    save_persistent_config();
                }
            }

            ImGui::Dummy(ImVec2(0.0f, 10.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("WALLPAPER BRIGHTNESS / VISIBILITY");
            ImGui::PopStyleColor();
            ImGui::SetNextItemWidth(inner_w);
            int bg_pct = static_cast<int>(std::round(bg_image_opacity_ * 100.0f));
            if (ImGui::SliderInt("##bg_op", &bg_pct, 0, 100, "%d%%")) {
                bg_image_opacity_ = static_cast<float>(bg_pct) / 100.0f;
            }

            ImGui::Dummy(ImVec2(0.0f, 8.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("GLASS PANEL OPACITY (OVER WALLPAPER)");
            ImGui::PopStyleColor();
            ImGui::SetNextItemWidth(inner_w);
            int surf_pct = static_cast<int>(std::round(surface_opacity_ * 100.0f));
            if (ImGui::SliderInt("##surf_op", &surf_pct, 45, 100, "%d%%")) {
                surface_opacity_ = static_cast<float>(surf_pct) / 100.0f;
                apply_visual_settings();
            }

            ImGui::Dummy(ImVec2(0.0f, 8.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("WINDOW TRANSPARENCY (DESKTOP OVERLAY)");
            ImGui::PopStyleColor();
            ImGui::SetNextItemWidth(inner_w);
            int win_pct = static_cast<int>(std::round(window_opacity_ * 100.0f));
            if (ImGui::SliderInt("##win_op", &win_pct, 50, 100, "%d%%")) {
                window_opacity_ = static_cast<float>(win_pct) / 100.0f;
                platform_.set_window_opacity(window_opacity_);
            }

            ImGui::Dummy(ImVec2(0.0f, 10.0f));
            if (draw_pill_toggle("##always_top", &always_on_top_)) {
                platform_.set_always_on_top(always_on_top_);
                save_persistent_config();
            }
            ImGui::SameLine(0.0f, 10.0f);
            ImGui::TextUnformatted("Keep VELOX window Always on Top");
        } else if (settings_tab_ == 1) {
            // --- TAB 1: ENGINE, CONCURRENCY, PROXY, QUALITY & COOKIES ---
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::DownloadDirHeader));
            ImGui::PopStyleColor();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            ImGui::TextWrapped("%s", output_dir_.string().c_str());
            ImGui::PopStyleColor();
            if (draw_ghost_button(core::tr(core::StrKey::BtnChangeFolder), ImVec2(160.0f, 30.0f))) {
                if (auto chosen = platform_.pick_folder(output_dir_)) {
                    output_dir_ = *chosen;
                }
            }

            ImGui::Dummy(ImVec2(0.0f, 10.0f));
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("SMART DEFAULT QUALITY");
            ImGui::PopStyleColor();
            const char* smart_q[] = {"1080p (Recommended)", "Best / 4K Max", "720p HD", "Audio Only"};
            ImGui::SetNextItemWidth(half_w);
            ImGui::Combo("##smart_q", &smart_quality_idx_, smart_q, 4);
            ImGui::EndGroup();

            ImGui::SameLine(0.0f, 12.0f);
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("DEFAULT AUDIO FORMAT");
            ImGui::PopStyleColor();
            const char* def_af[] = {"Original (M4A/Opus)", "MP3 (320 kbps)", "FLAC (Lossless)", "OPUS (192 kbps)"};
            ImGui::SetNextItemWidth(half_w);
            ImGui::Combo("##def_af", &default_audio_fmt_idx_, def_af, 4);
            ImGui::EndGroup();

            ImGui::Dummy(ImVec2(0.0f, 8.0f));
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("MAX CONCURRENT JOBS");
            ImGui::PopStyleColor();
            ImGui::SetNextItemWidth(half_w);
            if (ImGui::SliderInt("##max_conc", &max_concurrent_, 1, 6, "%d active")) {
                manager_.set_max_concurrent(static_cast<std::size_t>(max_concurrent_));
            }
            ImGui::EndGroup();

            ImGui::SameLine(0.0f, 12.0f);
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::ConnectionsHeader));
            ImGui::PopStyleColor();
            ImGui::SetNextItemWidth(half_w);
            const std::string th_fmt = std::format("%d {}", core::tr(core::StrKey::ThreadsLabel));
            ImGui::SliderInt("##threads_slider", &default_threads_, 1, 16, th_fmt.c_str());
            ImGui::EndGroup();

            ImGui::Dummy(ImVec2(0.0f, 8.0f));
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::RateLimitHeader));
            ImGui::PopStyleColor();
            ImGui::SetNextItemWidth(half_w);
            if (ImGui::SliderInt("##rate_slider", &rate_limit_mbps_, 0, 100,
                                 rate_limit_mbps_ == 0 ? core::tr(core::StrKey::UnlimitedLabel) : "%d MB/s")) {
                manager_.set_rate_limit(static_cast<std::uint64_t>(rate_limit_mbps_) * 1024ULL * 1024ULL);
            }
            ImGui::EndGroup();

            ImGui::SameLine(0.0f, 12.0f);
            ImGui::BeginGroup();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::CollisionHeader));
            ImGui::PopStyleColor();
            const char* policies[] = {
                core::tr(core::StrKey::CollisionAutoRename),
                core::tr(core::StrKey::CollisionOverwrite),
                core::tr(core::StrKey::CollisionSkip)
            };
            ImGui::SetNextItemWidth(half_w);
            ImGui::Combo("##collision_sel", &collision_policy_idx_, policies, 3);
            ImGui::EndGroup();

            ImGui::Dummy(ImVec2(0.0f, 8.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("HTTP / SOCKS5 PROXY URL (OPTIONAL)");
            ImGui::PopStyleColor();
            ImGui::SetNextItemWidth(inner_w);
            if (ImGui::InputTextWithHint("##proxy_in", "e.g. http://127.0.0.1:8080 or socks5://127.0.0.1:1080",
                                         proxy_url_buf_, sizeof(proxy_url_buf_))) {
                manager_.set_proxy_url(proxy_url_buf_);
            }

            ImGui::Dummy(ImVec2(0.0f, 8.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(core::tr(core::StrKey::CookiesHeader));
            ImGui::PopStyleColor();
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            if (cookie_file_.empty()) {
                ImGui::TextWrapped("%s", core::tr(core::StrKey::CookiesNoneLoaded));
            } else {
                const std::string cstatus = std::format("{} ({} cookies)",
                                                        cookie_file_.filename().string(),
                                                        loaded_cookie_count_);
                ImGui::TextUnformatted(cstatus.c_str());
            }
            ImGui::PopStyleColor();
            if (draw_ghost_button(core::tr(core::StrKey::BtnImportCookies), ImVec2(176.0f, 30.0f))) {
                if (auto chosen = platform_.pick_cookie_file()) {
                    cookie_file_ = *chosen;
                    loaded_cookie_count_ = core::HttpClient::count_netscape_cookies(cookie_file_.string());
                    manager_.set_cookie_file(cookie_file_);
                    save_persistent_config();
                }
            }
            if (!cookie_file_.empty()) {
                ImGui::SameLine(0.0f, 8.0f);
                if (draw_ghost_button(core::tr(core::StrKey::BtnClearCookies), ImVec2(82.0f, 30.0f))) {
                    cookie_file_.clear();
                    loaded_cookie_count_ = 0;
                    manager_.set_cookie_file({});
                    save_persistent_config();
                }
            }
        } else {
            // --- TAB 2: BEHAVIOR, METADATA, LOGS & UPDATES ---
            draw_pill_toggle("##embed_thumb", &embed_thumbnail_);
            ImGui::SameLine(0.0f, 10.0f);
            ImGui::TextUnformatted(core::tr(core::StrKey::ToggleEmbedThumb));

            ImGui::Dummy(ImVec2(0.0f, 6.0f));
            draw_pill_toggle("##embed_chap", &embed_chapters_);
            ImGui::SameLine(0.0f, 10.0f);
            ImGui::TextUnformatted(core::tr(core::StrKey::ToggleEmbedChapters));

            ImGui::Dummy(ImVec2(0.0f, 6.0f));
            draw_pill_toggle("##enable_res", &enable_resume_);
            ImGui::SameLine(0.0f, 10.0f);
            ImGui::TextUnformatted("Persistent Checkpoint Resume (.velox.part / .velox.meta)");

            ImGui::Dummy(ImVec2(0.0f, 6.0f));
            draw_pill_toggle("##smart_auto", &smart_auto_download_);
            ImGui::SameLine(0.0f, 10.0f);
            ImGui::TextUnformatted(core::tr(core::StrKey::ToggleSmartAuto));

            ImGui::Dummy(ImVec2(0.0f, 6.0f));
            draw_pill_toggle("##min_tray", &minimize_to_tray_);
            ImGui::SameLine(0.0f, 10.0f);
            ImGui::TextUnformatted(core::tr(core::StrKey::ToggleMinTray));

            ImGui::Dummy(ImVec2(0.0f, 6.0f));
            draw_pill_toggle("##notify_done", &notify_on_complete_);
            ImGui::SameLine(0.0f, 10.0f);
            ImGui::TextUnformatted("Show Windows notification when downloads complete");

            ImGui::Dummy(ImVec2(0.0f, 14.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("WHEN QUEUE FINISHES (NIGHT MODE)");
            ImGui::PopStyleColor();
            const char* post_actions[] = {
                "Do Nothing",
                "Play Notification Sound",
                "Sleep Computer (15s warning)",
                "Shut Down Computer (15s warning)"
            };
            ImGui::SetNextItemWidth(inner_w);
            if (ImGui::Combo("##post_queue_act", &post_queue_action_idx_, post_actions, 4)) {
                save_persistent_config();
            }

            ImGui::Dummy(ImVec2(0.0f, 12.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("LIFETIME DOWNLOAD STATISTICS");
            ImGui::PopStyleColor();
            ImGui::PushFont(fonts_.mono);
            const std::string life_str = std::format("{} videos/tracks saved  ·  {} total transferred",
                                                     total_downloads_completed_,
                                                     total_bytes_downloaded_ > 0 ? fmt_bytes(total_bytes_downloaded_) : "0 MB");
            ImGui::TextUnformatted(life_str.c_str());
            ImGui::PopFont();

            ImGui::Dummy(ImVec2(0.0f, 14.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("DIAGNOSTICS & UPDATES");
            ImGui::PopStyleColor();
            ImGui::PushFont(fonts_.mono);
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            ImGui::Text("VELOX Media Engine v%s  ·  C++20 / DirectX 11", core::kVeloxVersion.data());
            ImGui::TextUnformatted("Core: libcurl + nghttp2 HTTP/2 · QuickJS-ng · FFmpeg 8.1");
            ImGui::PopStyleColor();
            ImGui::PopFont();

            ImGui::Dummy(ImVec2(0.0f, 10.0f));
            if (draw_ghost_button("Open Logs Folder", ImVec2(150.0f, 32.0f))) {
                const auto log_dir = core::Logger::default_log_path().parent_path();
                Win32Platform::open_folder(log_dir);
            }
            ImGui::SameLine(0.0f, 8.0f);
            if (draw_ghost_button(core::tr(core::StrKey::BtnCheckUpdates), ImVec2(148.0f, 32.0f))) {
                core::HttpClient upd_http;
                core::UpdateChecker checker(upd_http);
                auto up = checker.check_github_release(github_repo_, core::kVeloxVersion);
                if (!up) {
                    update_status_text_ = core::tr(core::StrKey::UpdateUnavailable);
                    update_release_url_.clear();
                } else if (up->update_available) {
                    update_status_text_ = std::format("{}: v{}", core::tr(core::StrKey::UpdateAvailable), up->latest_version);
                    update_release_url_ = up->release_url;
                } else {
                    update_status_text_ = std::format("v{} — {}", core::kVeloxVersion, core::tr(core::StrKey::UpdateUpToDate));
                    update_release_url_.clear();
                }
            }
            if (!update_status_text_.empty()) {
                ImGui::Dummy(ImVec2(0.0f, 6.0f));
                ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
                ImGui::TextUnformatted(update_status_text_.c_str());
                ImGui::PopStyleColor();
            }
        }

        ImGui::EndChild();
        ImGui::PopStyleVar();
        ImGui::PopStyleColor();

        ImGui::Dummy(ImVec2(0.0f, 10.0f));
        ImGui::SetCursorPosX(modal_sz.x - 134.0f);
        if (draw_primary_button(core::tr(core::StrKey::BtnDone), ImVec2(110.0f, 34.0f))) {
            save_persistent_config();
            show_settings_modal_ = false;
            ImGui::CloseCurrentPopup();
        }

        ImGui::EndPopup();
    }

    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

// ============================================================================
// Batch Link Import Modal (Multi-URL Paste & .txt Drop)
// ============================================================================

void VeloxApp::render_batch_modal() {
    ImGui::OpenPopup("##velox_batch_modal");

    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 modal_sz(std::min(660.0f, vp->Size.x - 60.0f),
                          std::min(520.0f, vp->Size.y - 60.0f));
    ImGui::SetNextWindowPos(
        ImVec2(vp->Pos.x + (vp->Size.x - modal_sz.x) * 0.5f,
               vp->Pos.y + (vp->Size.y - modal_sz.y) * 0.5f),
        ImGuiCond_Always);
    ImGui::SetNextWindowSize(modal_sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 22.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 12.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.border_strong);

    if (ImGui::BeginPopupModal("##velox_batch_modal", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize |
                               ImGuiWindowFlags_NoMove)) {
        const float inner_w = modal_sz.x - 48.0f;

        if (ImGui::IsKeyPressed(ImGuiKey_Escape, false)) {
            show_batch_modal_ = false;
            ImGui::CloseCurrentPopup();
        }

        ImGui::PushFont(fonts_.title);
        ImGui::TextUnformatted("Batch Link Import");
        ImGui::PopFont();
        ImGui::SameLine(modal_sz.x - 56.0f);
        if (draw_ghost_button("X", ImVec2(32.0f, 30.0f))) {
            show_batch_modal_ = false;
            ImGui::CloseCurrentPopup();
        }

        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        ImGui::TextUnformatted("Paste multiple YouTube or web video URLs (one per line) or load a .txt file.");
        ImGui::PopStyleColor();
        ImGui::Dummy(ImVec2(0.0f, 8.0f));

        // Toolbar: Load .txt | Paste Clipboard | Clear
        if (draw_ghost_button("Load .txt File...", ImVec2(142.0f, 30.0f))) {
            if (auto path = platform_.pick_text_file()) {
                std::ifstream in(*path, std::ios::binary);
                if (in) {
                    std::string content((std::istreambuf_iterator<char>(in)),
                                        std::istreambuf_iterator<char>());
                    auto urls = Win32Platform::extract_all_urls(content);
                    if (!urls.empty()) {
                        std::string existing(batch_text_buf_);
                        for (const auto& u : urls) {
                            if (!existing.empty() && existing.back() != '\n') existing.push_back('\n');
                            existing += u;
                        }
                        std::strncpy(batch_text_buf_, existing.c_str(), sizeof(batch_text_buf_) - 1);
                        batch_text_buf_[sizeof(batch_text_buf_) - 1] = '\0';
                    }
                }
            }
        }
        ImGui::SameLine(0.0f, 8.0f);
        if (draw_ghost_button("Paste Clipboard", ImVec2(132.0f, 30.0f))) {
            if (auto clip = Win32Platform::read_clipboard_text()) {
                std::string existing(batch_text_buf_);
                if (!existing.empty() && existing.back() != '\n') existing.push_back('\n');
                existing += *clip;
                std::strncpy(batch_text_buf_, existing.c_str(), sizeof(batch_text_buf_) - 1);
                batch_text_buf_[sizeof(batch_text_buf_) - 1] = '\0';
            }
        }
        ImGui::SameLine(0.0f, 8.0f);
        if (draw_ghost_button("Clear", ImVec2(72.0f, 30.0f))) {
            batch_text_buf_[0] = '\0';
        }

        const auto detected = Win32Platform::extract_all_urls(batch_text_buf_);
        ImGui::SameLine(inner_w - 165.0f);
        ImGui::PushFont(fonts_.mono);
        ImGui::PushStyleColor(ImGuiCol_Text, detected.empty() ? pal_.text_muted : pal_.text_primary);
        const std::string cnt_str = std::format("{} unique link{}", detected.size(), detected.size() == 1 ? "" : "s");
        ImGui::TextUnformatted(cnt_str.c_str());
        ImGui::PopStyleColor();
        ImGui::PopFont();

        ImGui::Dummy(ImVec2(0.0f, 6.0f));

        // Multi-line URL editor
        ImGui::PushFont(fonts_.mono);
        ImGui::InputTextMultiline("##batch_urls", batch_text_buf_, sizeof(batch_text_buf_),
                                  ImVec2(inner_w, modal_sz.y - 246.0f),
                                  ImGuiInputTextFlags_AllowTabInput);
        ImGui::PopFont();

        ImGui::Dummy(ImVec2(0.0f, 10.0f));

        // Quality & Output Folder row
        const float half_w = (inner_w - 12.0f) * 0.5f;
        ImGui::BeginGroup();
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
        ImGui::TextUnformatted("TARGET QUALITY & FORMAT");
        ImGui::PopStyleColor();
        const char* batch_quals[] = {
            "1080p Full HD (Recommended)",
            "Best / 4K Max Quality",
            "720p HD",
            "Audio Only — MP3 (320 kbps)",
            "Audio Only — FLAC (Lossless)",
            "Audio Only — OPUS (192 kbps)"
        };
        ImGui::SetNextItemWidth(half_w);
        ImGui::Combo("##batch_qual", &batch_quality_idx_, batch_quals, 6);
        ImGui::EndGroup();

        ImGui::SameLine(0.0f, 12.0f);
        ImGui::BeginGroup();
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
        ImGui::TextUnformatted("OUTPUT DIRECTORY");
        ImGui::PopStyleColor();
        std::string dir_disp = output_dir_.string();
        if (dir_disp.size() > 30) dir_disp = "..." + dir_disp.substr(dir_disp.size() - 27);
        if (draw_ghost_button(dir_disp.c_str(), ImVec2(half_w, 29.0f))) {
            if (auto chosen = platform_.pick_folder(output_dir_)) {
                output_dir_ = *chosen;
                save_persistent_config();
            }
        }
        ImGui::EndGroup();

        ImGui::Dummy(ImVec2(0.0f, 14.0f));

        if (draw_ghost_button(core::tr(core::StrKey::BtnCancel), ImVec2(104.0f, 34.0f))) {
            show_batch_modal_ = false;
            ImGui::CloseCurrentPopup();
        }

        const std::string queue_lbl = detected.empty()
            ? std::string("Queue All")
            : std::format("Queue All ({})", detected.size());
        ImGui::SameLine(inner_w - 166.0f);
        if (detected.empty()) ImGui::BeginDisabled();
        if (draw_primary_button(queue_lbl.c_str(), ImVec2(166.0f, 34.0f)) && !detected.empty()) {
            core::QualityPreference qp = core::QualityPreference::P1080;
            core::AudioOutputFormat af = core::AudioOutputFormat::Original;
            switch (batch_quality_idx_) {
                case 1: qp = core::QualityPreference::Best; break;
                case 2: qp = core::QualityPreference::P720; break;
                case 3: qp = core::QualityPreference::AudioOnly; af = core::AudioOutputFormat::Mp3; break;
                case 4: qp = core::QualityPreference::AudioOnly; af = core::AudioOutputFormat::Flac; break;
                case 5: qp = core::QualityPreference::AudioOnly; af = core::AudioOutputFormat::Opus; break;
                case 0:
                default: qp = core::QualityPreference::P1080; break;
            }
            for (const auto& url : detected) {
                manager_.quick_download(url, qp, build_enqueue_options({}, af));
            }
            batch_text_buf_[0] = '\0';
            show_batch_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        if (detected.empty()) ImGui::EndDisabled();

        ImGui::EndPopup();
    }

    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

// ============================================================================
// Raycast / Linear-Style Command Palette (Ctrl+K) + Lifetime Stats
// ============================================================================

void VeloxApp::render_command_palette() {
    ImGui::OpenPopup("##velox_cmd_palette");

    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 modal_sz(std::min(580.0f, vp->Size.x - 48.0f),
                          std::min(460.0f, vp->Size.y - 80.0f));
    ImGui::SetNextWindowPos(
        ImVec2(vp->Pos.x + (vp->Size.x - modal_sz.x) * 0.5f,
               vp->Pos.y + std::max(44.0f, vp->Size.y * 0.13f)),
        ImGuiCond_Always);
    ImGui::SetNextWindowSize(modal_sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(18.0f, 16.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 12.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.border_strong);

    if (ImGui::BeginPopupModal("##velox_cmd_palette", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize |
                               ImGuiWindowFlags_NoMove)) {
        const float inner_w = modal_sz.x - 36.0f;

        if (ImGui::IsKeyPressed(ImGuiKey_Escape, false)) {
            show_cmd_palette_ = false;
            ImGui::CloseCurrentPopup();
        }

        // Lifetime Stats Strip at top of palette
        {
            const auto t = manager_.telemetry();
            ImGui::PushFont(fonts_.mono);
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            const std::string stats = std::format("LIFETIME: {} saved · {}  |  ACTIVE: {} ({:.1f} MB/s)",
                                                  total_downloads_completed_,
                                                  total_bytes_downloaded_ > 0 ? fmt_bytes(total_bytes_downloaded_) : "0 MB",
                                                  t.active_count, t.current_mbps);
            ImGui::TextUnformatted(stats.c_str());
            ImGui::PopStyleColor();
            ImGui::SameLine(inner_w - 28.0f);
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("ESC");
            ImGui::PopStyleColor();
            ImGui::PopFont();
        }

        ImGui::Dummy(ImVec2(0.0f, 6.0f));

        // Auto-focused search input
        if (cmd_palette_just_opened_) {
            ImGui::SetKeyboardFocusHere();
            cmd_palette_just_opened_ = false;
        }
        ImGui::SetNextItemWidth(inner_w);
        ImGui::PushStyleVar(ImGuiStyleVar_FramePadding, ImVec2(12.0f, 10.0f));
        ImGui::InputTextWithHint("##cmd_search",
                                 "Type a command (theme, language, rate limit, pause, batch, night mode...)",
                                 cmd_search_buf_, sizeof(cmd_search_buf_));
        ImGui::PopStyleVar();

        struct PaletteCmd {
            std::string category;
            std::string title;
            std::string shortcut;
            std::string keywords;
            std::function<void()> run;
        };

        std::vector<PaletteCmd> all_cmds;
        all_cmds.reserve(32);

        all_cmds.push_back({"Action", "Batch Link Import (Multi-URL / .txt)", "Ctrl+B", "batch import txt links multi", [this]() {
            open_batch_modal();
        }});
        all_cmds.push_back({"Action", "Paste Link from Clipboard", "Ctrl+V", "paste url clipboard download", [this]() {
            if (auto clip = Win32Platform::read_clipboard_text()) {
                auto urls = Win32Platform::extract_all_urls(*clip);
                if (urls.size() >= 2) open_batch_modal(urls);
                else if (urls.size() == 1) open_inspector_for_url(std::move(urls[0]));
            }
        }});
        all_cmds.push_back({"Queue", "Pause All Active Downloads", "", "pause stop hold queue", [this]() {
            manager_.pause_all();
        }});
        all_cmds.push_back({"Queue", "Resume All Paused Downloads", "", "resume continue start queue", [this]() {
            manager_.resume_all();
        }});
        all_cmds.push_back({"Queue", "Clear Completed Jobs", "", "clear clean done completed", [this]() {
            manager_.clear_completed();
        }});

        all_cmds.push_back({"Theme", "Switch Theme -> Obsidian (Dark)", theme_ == ThemeId::Obsidian ? "Active" : "", "theme dark obsidian black", [this]() {
            set_theme(ThemeId::Obsidian);
            save_persistent_config();
        }});
        all_cmds.push_back({"Theme", "Switch Theme -> Alabaster (Light)", theme_ == ThemeId::Alabaster ? "Active" : "", "theme light alabaster white", [this]() {
            set_theme(ThemeId::Alabaster);
            save_persistent_config();
        }});
        all_cmds.push_back({"Theme", "Switch Theme -> Graphite (Warm Dark)", theme_ == ThemeId::Graphite ? "Active" : "", "theme graphite gray warm", [this]() {
            set_theme(ThemeId::Graphite);
            save_persistent_config();
        }});
        all_cmds.push_back({"Theme", "Switch Theme -> Crimson (Red Noir)", theme_ == ThemeId::Crimson ? "Active" : "", "theme crimson red noir kirmizi", [this]() {
            set_theme(ThemeId::Crimson);
            save_persistent_config();
        }});

        // Bandwidth Rate Limits
        const int limits[] = {0, 2, 5, 10, 25};
        for (int lim : limits) {
            const std::string title = (lim == 0)
                ? "Rate Limit -> Unlimited"
                : std::format("Rate Limit -> {} MB/s", lim);
            all_cmds.push_back({"Speed", title, rate_limit_mbps_ == lim ? "Active" : "",
                                "rate limit speed throttle bandwidth hiz", [this, lim]() {
                rate_limit_mbps_ = lim;
                manager_.set_rate_limit(static_cast<std::uint64_t>(lim) * 1024ULL * 1024ULL);
                save_persistent_config();
            }});
        }

        // Night Mode (Post-Queue Auto Action)
        const std::pair<int, const char*> night_opts[] = {
            {0, "Night Mode -> Do Nothing when done"},
            {1, "Night Mode -> Play Sound when done"},
            {2, "Night Mode -> Sleep Computer when done"},
            {3, "Night Mode -> Shut Down Computer when done"}
        };
        for (const auto& [idx, label] : night_opts) {
            all_cmds.push_back({"Night", label, post_queue_action_idx_ == idx ? "Active" : "",
                                "night mode sleep shutdown power queue finish gece uyku kapat", [this, idx]() {
                post_queue_action_idx_ = idx;
                save_persistent_config();
            }});
        }

        // Quick Toggles & Folders
        all_cmds.push_back({"Toggle", "Toggle Clipboard Watcher", clipboard_watch_ ? "ON" : "OFF", "clipboard watch pano", [this]() {
            clipboard_watch_ = !clipboard_watch_;
            save_persistent_config();
        }});
        all_cmds.push_back({"Toggle", "Toggle Always on Top", always_on_top_ ? "ON" : "OFF", "always top pin window", [this]() {
            always_on_top_ = !always_on_top_;
            platform_.set_always_on_top(always_on_top_);
            save_persistent_config();
        }});
        all_cmds.push_back({"System", "Open Downloads Folder", "", "folder downloads directory open", [this]() {
            Win32Platform::open_folder(output_dir_);
        }});
        all_cmds.push_back({"System", "Open Logs Folder", "", "logs diagnostics debug folder", []() {
            Win32Platform::open_folder(core::Logger::default_log_path().parent_path());
        }});
        all_cmds.push_back({"System", "Open Preferences", "", "settings preferences config ayarlar", [this]() {
            show_settings_modal_ = true;
        }});

        // Universal Languages (all 8)
        for (const auto& lang : core::I18n::supported_languages()) {
            const bool is_cur = (lang.id == core::I18n::instance().language());
            all_cmds.push_back({"Lang",
                                std::format("Language -> {}", lang.native_name),
                                is_cur ? "Active" : "",
                                std::format("language dil {} {}", lang.code, lang.native_name),
                                [this, id = lang.id]() {
                core::I18n::instance().set_language(id);
                save_persistent_config();
            }});
        }

        // Filter commands by query
        const std::string q = to_lower_copy(cmd_search_buf_);
        std::vector<std::size_t> filtered;
        for (std::size_t i = 0; i < all_cmds.size(); ++i) {
            if (q.empty() ||
                to_lower_copy(all_cmds[i].title).find(q) != std::string::npos ||
                to_lower_copy(all_cmds[i].category).find(q) != std::string::npos ||
                to_lower_copy(all_cmds[i].keywords).find(q) != std::string::npos) {
                filtered.push_back(i);
            }
        }

        if (filtered.empty()) {
            cmd_selected_idx_ = 0;
        } else {
            if (ImGui::IsKeyPressed(ImGuiKey_DownArrow, true)) {
                cmd_selected_idx_ = (cmd_selected_idx_ + 1) % static_cast<int>(filtered.size());
            }
            if (ImGui::IsKeyPressed(ImGuiKey_UpArrow, true)) {
                cmd_selected_idx_ = (cmd_selected_idx_ - 1 + static_cast<int>(filtered.size())) %
                                    static_cast<int>(filtered.size());
            }
            cmd_selected_idx_ = std::clamp(cmd_selected_idx_, 0, static_cast<int>(filtered.size()) - 1);
        }

        int exec_index = -1;
        if (!filtered.empty() && ImGui::IsKeyPressed(ImGuiKey_Enter, false)) {
            exec_index = static_cast<int>(filtered[static_cast<std::size_t>(cmd_selected_idx_)]);
        }

        ImGui::Dummy(ImVec2(0.0f, 8.0f));
        ImGui::PushStyleColor(ImGuiCol_ChildBg, pal_.bg_input);
        ImGui::BeginChild("##cmd_results", ImVec2(inner_w, modal_sz.y - 122.0f), true);

        if (filtered.empty()) {
            ImGui::SetCursorPos(ImVec2(14.0f, 14.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted("No matching commands.");
            ImGui::PopStyleColor();
        } else {
            for (std::size_t fi = 0; fi < filtered.size(); ++fi) {
                const auto& cmd = all_cmds[filtered[fi]];
                const bool selected = (static_cast<int>(fi) == cmd_selected_idx_);

                ImGui::PushID(static_cast<int>(fi));
                const ImVec2 rp = ImGui::GetCursorScreenPos();
                const float row_w = inner_w - 18.0f;
                const float row_h = 34.0f;

                ImGui::InvisibleButton("##cmd_row", ImVec2(row_w, row_h));
                if (ImGui::IsItemHovered()) {
                    cmd_selected_idx_ = static_cast<int>(fi);
                }
                if (ImGui::IsItemClicked()) {
                    exec_index = static_cast<int>(filtered[fi]);
                }

                ImDrawList* rdl = ImGui::GetWindowDrawList();
                if (selected) {
                    rdl->AddRectFilled(rp, ImVec2(rp.x + row_w, rp.y + row_h),
                                       to_u32(pal_.bg_surface_hover), 6.0f);
                    rdl->AddRectFilled(rp, ImVec2(rp.x + 3.0f, rp.y + row_h),
                                       to_u32(pal_.accent_bg), 2.0f);
                }

                // Category badge
                ImGui::PushFont(fonts_.mono);
                const ImVec2 csz = ImGui::CalcTextSize(cmd.category.c_str());
                const ImVec2 bp0(rp.x + 12.0f, rp.y + 7.0f);
                const ImVec2 bp1(bp0.x + 58.0f, bp0.y + 20.0f);
                rdl->AddRectFilled(bp0, bp1, to_u32(pal_.badge_bg), 4.0f);
                rdl->AddText(ImVec2(bp0.x + (58.0f - csz.x) * 0.5f, bp0.y + 3.0f),
                             to_u32(pal_.badge_fg), cmd.category.c_str());
                ImGui::PopFont();

                // Command title
                ImGui::PushFont(selected ? fonts_.semibold : fonts_.regular);
                rdl->AddText(ImVec2(rp.x + 82.0f, rp.y + 9.0f),
                             to_u32(pal_.text_primary), cmd.title.c_str());
                ImGui::PopFont();

                // Right shortcut / Active badge
                if (!cmd.shortcut.empty()) {
                    ImGui::PushFont(fonts_.mono);
                    const ImVec2 ssz = ImGui::CalcTextSize(cmd.shortcut.c_str());
                    rdl->AddText(ImVec2(rp.x + row_w - ssz.x - 12.0f, rp.y + 9.0f),
                                 to_u32(cmd.shortcut == "Active" || cmd.shortcut == "ON"
                                            ? pal_.accent_bg
                                            : pal_.text_muted),
                                 cmd.shortcut.c_str());
                    ImGui::PopFont();
                }

                ImGui::PopID();
            }
        }
        ImGui::EndChild();
        ImGui::PopStyleColor();

        if (exec_index >= 0) {
            show_cmd_palette_ = false;
            ImGui::CloseCurrentPopup();
            all_cmds[static_cast<std::size_t>(exec_index)].run();
        }

        ImGui::EndPopup();
    }

    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

// ============================================================================
// Night Mode Safe 15-Second Countdown Modal (Sleep / Shutdown)
// ============================================================================

void VeloxApp::render_power_countdown_modal() {
    ImGui::OpenPopup("##velox_power_modal");

    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 modal_sz(460.0f, 220.0f);
    ImGui::SetNextWindowPos(
        ImVec2(vp->Pos.x + (vp->Size.x - modal_sz.x) * 0.5f,
               vp->Pos.y + (vp->Size.y - modal_sz.y) * 0.5f),
        ImGuiCond_Always);
    ImGui::SetNextWindowSize(modal_sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 22.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 12.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.accent_bg);

    if (ImGui::BeginPopupModal("##velox_power_modal", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize |
                               ImGuiWindowFlags_NoMove)) {
        const double remaining = power_countdown_deadline_ - ImGui::GetTime();
        const int secs = std::max(0, static_cast<int>(std::ceil(remaining)));
        const bool is_shutdown = (pending_power_action_ == core::PostQueueAction::ShutdownPC);

        ImGui::PushFont(fonts_.title);
        ImGui::TextUnformatted(is_shutdown ? "Night Mode — Shutting Down" : "Night Mode — Entering Sleep");
        ImGui::PopFont();

        ImGui::Dummy(ImVec2(0.0f, 10.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        const std::string msg = std::format(
            "All queued downloads have completed.\nYour computer will {} in {} second{}.",
            is_shutdown ? "shut down" : "enter sleep mode", secs, secs == 1 ? "" : "s");
        ImGui::TextWrapped("%s", msg.c_str());
        ImGui::PopStyleColor();

        ImGui::Dummy(ImVec2(0.0f, 14.0f));
        // Progress bar counting down
        const float frac = std::clamp(static_cast<float>(remaining / 15.0), 0.0f, 1.0f);
        ImDrawList* dl = ImGui::GetWindowDrawList();
        const ImVec2 p0 = ImGui::GetCursorScreenPos();
        const float bar_w = modal_sz.x - 48.0f;
        dl->AddRectFilled(p0, ImVec2(p0.x + bar_w, p0.y + 5.0f), to_u32(pal_.progress_track), 3.0f);
        dl->AddRectFilled(p0, ImVec2(p0.x + bar_w * frac, p0.y + 5.0f), to_u32(pal_.accent_bg), 3.0f);
        ImGui::Dummy(ImVec2(bar_w, 16.0f));

        auto execute_now = [&]() {
            show_power_countdown_ = false;
            ImGui::CloseCurrentPopup();
            save_persistent_config();
            if (is_shutdown) {
                (void)Win32Platform::shutdown_computer();
            } else {
                (void)Win32Platform::sleep_computer();
            }
        };

        if (draw_primary_button("Cancel (Esc)", ImVec2(148.0f, 36.0f)) ||
            ImGui::IsKeyPressed(ImGuiKey_Escape, false)) {
            show_power_countdown_ = false;
            pending_power_action_ = core::PostQueueAction::None;
            ImGui::CloseCurrentPopup();
        }
        ImGui::SameLine(modal_sz.x - 48.0f - 128.0f);
        if (draw_ghost_button(is_shutdown ? "Shut Down Now" : "Sleep Now", ImVec2(128.0f, 36.0f))) {
            execute_now();
        } else if (remaining <= 0.0) {
            execute_now();
        }

        ImGui::EndPopup();
    }

    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

} // namespace media::gui
