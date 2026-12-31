#pragma once

#include "core/config.hpp"
#include "core/http_client.hpp"
#include "core/i18n.hpp"
#include "core/lan_sync.hpp"
#include "core/logger.hpp"
#include "core/music_library.hpp"
#include "core/music_services.hpp"
#include "core/together_sync.hpp"
#include "core/updater.hpp"
#include "gui/audio_player.hpp"
#include "gui/download_manager.hpp"
#include "gui/theme.hpp"
#include "gui/video_player.hpp"
#include "gui/win32_platform.hpp"

#include <d3d11.h>
#include <imgui.h>

#include <atomic>
#include <cstdint>
#include <filesystem>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <set>
#include <string>
#include <thread>
#include <vector>

namespace media::gui {

struct Texture2D {
    ID3D11ShaderResourceView* srv{nullptr};
    int width{0};
    int height{0};

    void release() {
        if (srv) {
            srv->Release();
            srv = nullptr;
        }
        width = 0;
        height = 0;
    }
};

struct UiFonts {
    ImFont* small{nullptr};
    ImFont* regular{nullptr};
    ImFont* semibold{nullptr};
    ImFont* title{nullptr};
    ImFont* display{nullptr};
    ImFont* mono{nullptr};
};

class VeloxApp {
public:
    VeloxApp(ID3D11Device* device, Win32Platform& platform);
    ~VeloxApp();

    void load_fonts(float dpi_scale);
    void set_theme(ThemeId theme);
    void apply_visual_settings();
    [[nodiscard]] ThemeId current_theme() const noexcept { return theme_; }
    [[nodiscard]] bool clipboard_watch_enabled() const noexcept { return clipboard_watch_; }
    [[nodiscard]] bool minimize_to_tray() const noexcept { return minimize_to_tray_; }
    [[nodiscard]] bool needs_high_fps() const;

    void toggle_clipboard_watch();
    void on_clipboard_updated();
    void on_external_urls(std::vector<std::string> urls);

    // Global hardware media keys & Tray playback controls
    void on_media_key_play_pause();
    void on_media_key_next();
    void on_media_key_prev();
    void on_media_key_stop();
    [[nodiscard]] bool has_active_media_track() const;
    [[nodiscard]] bool is_media_playing() const;

    // Called every frame inside ImGui::NewFrame()..ImGui::Render()
    void render();
    // GPU-free background tick (runs even when minimized to tray/taskbar so audio auto-advance & Connect stay alive)
    void tick_background();

private:
    enum class QueueFilter : std::uint8_t {
        All = 0,
        Active,
        Video,
        Audio,
        Completed
    };

    enum class StudioPage : std::uint8_t {
        Discover = 0,
        Search = 1,
        Library = 2,
        Queue = 3,
        Stats = 4,
        Artist = 5,
        NowPlaying = 6,
        PlaylistDetail = 7
    };

    ID3D11Device* device_{nullptr};
    Win32Platform& platform_;
    DownloadManager manager_;
    core::HttpClient studio_http_;
    core::MusicLibrary music_library_;
    std::unique_ptr<StudioAudioPlayer> audio_player_;
    std::unique_ptr<StudioVideoPlayer> video_player_;
    std::unique_ptr<core::LanSyncServer> lan_sync_;
    UiFonts fonts_;

    ThemeId theme_{ThemeId::Obsidian};
    MonochromePalette pal_{get_palette(ThemeId::Obsidian)};

    // User preferences
    std::filesystem::path output_dir_;
    std::filesystem::path cookie_file_;
    std::filesystem::path bg_image_path_;
    std::size_t loaded_cookie_count_{0};
    float bg_image_opacity_{0.35f};
    float surface_opacity_{0.86f};
    float window_opacity_{1.0f};
    float ui_scale_{1.0f};
    bool use_custom_accent_{false};
    float custom_accent_rgb_[3]{0.863f, 0.149f, 0.149f};
    bool always_on_top_{false};
    int default_threads_{8};
    int max_concurrent_{3};
    int rate_limit_mbps_{0}; // 0 = unlimited
    int collision_policy_idx_{0}; // 0=AutoRename, 1=Overwrite, 2=Skip
    int smart_quality_idx_{0};    // 0=1080p, 1=Best/4K, 2=720p, 3=Audio
    int preferred_codec_idx_{0};  // 0=Auto, 1=H.264, 2=VP9, 3=AV1
    int auto_sub_lang_idx_{0};    // 0=None, 1=tr, 2=en, 3=auto
    int default_audio_fmt_idx_{0}; // 0=Original, 1=MP3, 2=FLAC, 3=OPUS
    int filename_template_idx_{0}; // 0={title}, 1={channel} - {title}, 2={title} [{resolution}], 3={channel} - {title} [{resolution}], 4={title} [{id}]
    char proxy_url_buf_[256]{};
    bool embed_thumbnail_{true};
    bool embed_chapters_{true};
    bool enable_resume_{true};
    bool clipboard_watch_{true};
    bool smart_auto_download_{false};
    bool minimize_to_tray_{true};
    bool notify_on_complete_{true};
    bool launch_at_startup_{false};
    bool start_minimized_{true};
    int post_queue_action_idx_{0}; // 0=None, 1=PlaySound, 2=SleepPC, 3=ShutdownPC
    std::uint64_t total_downloads_completed_{0};
    std::uint64_t total_bytes_downloaded_{0};
    std::string github_repo_{"kayradivrik/Velox-Yt"};
    std::string update_status_text_;
    std::string update_release_url_;
    core::UpdateCheckResult latest_update_;
    mutable std::mutex update_mutex_;
    std::atomic<bool> update_busy_{false};
    std::atomic<float> update_progress_{0.0f};
    std::filesystem::path pending_installer_to_launch_;
    std::unique_ptr<std::jthread> update_thread_;
    std::string diag_status_text_;
    int settings_tab_{0}; // 0=Appearance, 1=Engine & Network, 2=Behavior & Updates
    StudioPage active_page_{StudioPage::Discover};
    StudioPage prev_page_before_artist_{StudioPage::Discover};
    StudioPage prev_page_before_now_playing_{StudioPage::Discover};
    int now_playing_tab_{0}; // 0=UP NEXT, 1=LYRICS, 2=RELATED
    bool playlist_detail_is_liked_{false};
    bool show_new_playlist_modal_{false};
    int listen_again_offset_{0};

    // v5.0.0 Unified Desktop Music Studio State (100% parity with Android v4.2.0)
    bool dynamic_cover_accent_{false};
    bool has_adaptive_accent_{false};
    float adaptive_accent_rgb_[3]{0.863f, 0.149f, 0.149f};
    std::string adaptive_accent_video_id_;

    // Discover & Moods
    std::atomic<int> discover_mood_idx_{0};
    mutable std::mutex studio_async_mutex_;
    bool discover_loading_{false};
    std::string discover_error_;
    std::vector<core::SearchTrack> discover_tracks_;
    std::unique_ptr<std::thread> discover_thread_;

    // YouTube Music / Universal Search
    char music_search_buf_[512]{};
    int search_filter_idx_{0}; // 0=All, 1=Songs, 2=Videos
    bool search_loading_{false};
    std::string search_error_;
    std::vector<core::SearchTrack> search_results_;
    std::unique_ptr<std::thread> search_thread_;

    // Editorial Artist Profile (stack navigation)
    std::vector<std::string> artist_stack_;
    bool artist_loading_{false};
    std::string artist_error_;
    core::ArtistProfile artist_profile_;
    std::unique_ptr<std::thread> artist_thread_;

    // Library View & Playlist Management
    int library_tab_idx_{0};  // 0=Music, 1=Liked, 2=Playlists, 3=Videos
    int library_sort_idx_{0}; // 0=Newest, 1=A-Z, 2=Artist
    char library_filter_buf_[256]{};
    std::string active_playlist_id_;
    char new_playlist_name_buf_[128]{};
    bool show_rename_playlist_modal_{false};
    char rename_playlist_buf_[128]{};
    bool focus_search_omnibar_{false};
    float pre_mute_volume_{0.90f};
    std::string add_to_pl_track_id_;
    std::string library_status_toast_;
    double library_toast_until_{0.0};

    // 5-Second Undoable Track Delete
    std::optional<core::DetachedTrack> pending_undo_delete_;
    double undo_delete_deadline_{0.0};

    // Studio Modals (Lyrics, 5-Band EQ, Player Queue/Similar, Spotify/M3U Importer, Profile)
    bool show_lyrics_modal_{false};
    std::set<int> selected_lyric_lines_;
    std::string lyrics_export_notice_;
    bool show_eq_modal_{false};
    bool show_player_queue_modal_{false};
    bool show_bulk_playlist_modal_{false};
    char bulk_playlist_name_buf_[128]{"Imported Playlist"};
    char bulk_playlist_text_buf_[32768]{};
    bool bulk_auto_download_{false};
    std::atomic<bool> bulk_import_busy_{false};
    std::atomic<int> bulk_import_done_{0};
    std::atomic<int> bulk_import_total_{0};
    std::string bulk_import_status_;
    std::unique_ptr<std::thread> bulk_import_thread_;

    bool show_profile_modal_{false};
    bool show_lan_sync_modal_{false};
    bool show_together_modal_{false};
    bool together_show_server_drawer_{false};
    bool together_host_only_create_{true};
    char together_server_buf_[256]{};
    char together_key_buf_[128]{};
    char together_room_code_buf_[256]{};
    core::TogetherSyncClient together_sync_;
    double suppress_together_broadcast_until_{0.0};
    double last_together_heartbeat_sec_{0.0};
    std::string last_together_video_id_;
    bool last_together_playing_{false};
    std::uint64_t last_together_pos_ms_{0};
    int connect_modal_tab_{0}; // 0=VELOX Connect, 1=File Transfer (.kdbx/Media)
    std::string connect_pin_;
    bool connect_auto_start_{true};
    std::vector<core::TransferFileInfo> cached_transfer_files_;
    double last_transfer_list_refresh_{-10.0};
    std::string lyrics_track_id_;
    std::shared_ptr<std::atomic<bool>> alive_{std::make_shared<std::atomic<bool>>(true)};
    double last_shell_sync_time_{0.0};
    std::string last_shell_caption_key_;
    char profile_name_buf_[128]{};
    char profile_bio_buf_[256]{};
    std::string profile_avatar_path_;
    Texture2D profile_avatar_tex_;

    // Async URL Thumbnail Cache for Discover / Search / Artist / Library / Player
    std::map<std::string, Texture2D> url_thumb_textures_;
    std::map<std::string, std::array<float, 3>> url_dominant_rgb_;
    std::set<std::string> thumb_fetch_inflight_;
    std::mutex thumb_pending_mutex_;
    struct PendingThumb {
        std::string url;
        std::vector<std::uint8_t> bytes;
    };
    std::vector<PendingThumb> pending_thumbs_;
    std::set<std::uint64_t> indexed_completed_jobs_;

    Texture2D bg_wallpaper_tex_;

    void load_persistent_config();
    void save_persistent_config() const;
    void load_wallpaper_texture(const std::filesystem::path& path);
    void draw_wallpaper_background(ImDrawList* dl, ImVec2 pos, ImVec2 size) const;
    void prune_stale_job_textures(const std::vector<DownloadJobSnapshot>& jobs);

    // UI state
    QueueFilter filter_{QueueFilter::All};
    char quick_url_buf_[1024]{};
    char search_buf_[256]{};
    std::string last_clipboard_url_;
    std::string pending_clipboard_url_;
    bool show_clipboard_banner_{false};
    bool show_settings_modal_{false};

    // Batch Link Import Modal state
    bool show_batch_modal_{false};
    char batch_text_buf_[32768]{};
    int batch_quality_idx_{0}; // 0=1080p, 1=Best/4K, 2=720p, 3=MP3, 4=FLAC, 5=OPUS

    // Raycast / Linear Command Palette (Ctrl+K) state
    bool show_cmd_palette_{false};
    bool cmd_palette_just_opened_{false};
    char cmd_search_buf_[128]{};
    int cmd_selected_idx_{0};

    // Post-Queue Auto Action ("Night Mode") state
    bool had_active_jobs_{false};
    bool session_had_completion_{false};
    bool show_power_countdown_{false};
    core::PostQueueAction pending_power_action_{core::PostQueueAction::None};
    double power_countdown_deadline_{0.0};

    // Format Inspector Modal state
    bool show_inspector_modal_{false};
    std::uint64_t active_inspection_id_{0};
    bool inspection_ready_{false};
    bool inspection_is_playlist_{false};
    std::string inspection_error_;
    core::MediaInfo inspected_info_;
    core::PlaylistInfo inspected_playlist_;
    char playlist_range_buf_[64]{"1-10"};
    int playlist_quality_idx_{0}; // 0=1080p, 1=Best/4K, 2=720p, 3=Audio MP3
    std::vector<std::uint8_t> inspected_thumb_bytes_;
    Texture2D inspected_thumb_tex_;
    bool inspector_audio_only_{false};
    int inspector_container_idx_{0}; // 0=Auto, 1=MP4, 2=WEBM, 3=MKV
    int inspector_codec_idx_{0};     // 0=Auto, 1=H.264, 2=VP9, 3=AV1
    int inspector_audio_fmt_idx_{0}; // 0=Original, 1=MP3 320k, 2=FLAC, 3=OPUS
    int inspector_sub_idx_{0};       // 0=None, 1..N = subtitle tracks
    std::vector<core::QualityOption> inspector_options_;
    int inspector_selected_option_{0};
    char inspector_filename_buf_[512]{};

    EnqueueOptions build_enqueue_options(std::string custom_name = {},
                                         core::AudioOutputFormat afmt = core::AudioOutputFormat::Original,
                                         std::optional<core::SubtitleTrack> sub = std::nullopt) const;

    // Per-job GPU thumbnail textures
    std::map<std::uint64_t, Texture2D> job_textures_;

    // Helpers
    Texture2D create_texture_from_memory(const std::vector<std::uint8_t>& bytes) const;
    void open_inspector_for_url(std::string url);
    void open_batch_modal(const std::vector<std::string>& initial_urls = {});
    void trigger_post_queue_action(core::PostQueueAction action);
    void start_async_update_check();
    void start_async_self_update();
    void start_async_profiles_refresh();
    void reset_to_defaults();
    void export_diagnostics_action();
    void rebuild_inspector_options();
    core::QualityPreference current_smart_pref() const;
    [[nodiscard]] std::string current_filename_template() const;
    [[nodiscard]] std::string current_preferred_codec() const;
    [[nodiscard]] std::string current_auto_sub_lang() const;

    // UI Sections
    void render_side_rail(float width, float height, const std::vector<DownloadJobSnapshot>& jobs);
    void render_top_bar(float width);
    void render_filter_strip(float width, const std::vector<DownloadJobSnapshot>& jobs);
    void render_clipboard_banner(float width);
    void render_queue_area(float width, float height, const std::vector<DownloadJobSnapshot>& jobs);
    void render_stats_view(float width, float height);
    void render_job_card(const DownloadJobSnapshot& job, float card_width);
    void render_telemetry_dock(float width);
    void render_inspector_modal();
    void render_settings_modal();
    void render_batch_modal();
    void render_command_palette();
    void render_power_countdown_modal();

    // v5.0.0 Unified Music Studio Views & Helpers (implemented in studio_views.cpp)
    void poll_studio_background_work(const std::vector<DownloadJobSnapshot>& jobs);
    void request_url_thumbnail(const std::string& url);
    ID3D11ShaderResourceView* get_url_thumbnail(const std::string& url);
    void start_async_discover(int mood_idx);
    void start_async_music_search(std::string query);
    void open_artist_profile(std::string artist_name);
    void navigate_artist_back();
    void enqueue_track_audio_download(const core::SearchTrack& t);
    void start_async_bulk_playlist_import();
    void load_profile_avatar_texture(const std::string& path);
    void commit_pending_undo_delete_if_expired();
    void export_lyrics_share_card(const StudioPlaybackSnapshot& snap);
    void wire_connect_server();
    void refresh_transfer_file_cache();

    void render_discover_view(float width, float height);
    void render_search_view(float width, float height);
    void render_artist_view(float width, float height);
    void render_library_view(float width, float height);
    void render_now_playing_view(float width, float height);
    void render_playlist_detail_view(float width, float height);
    void render_new_playlist_modal();
    void render_rename_playlist_modal();
    void render_wrapped_section(float inner_w);
    void render_player_dock(float width);
    void render_undo_delete_banner(float width);
    void render_lyrics_modal();
    void render_eq_modal();
    void render_player_queue_modal();
    void render_bulk_playlist_modal();
    void render_profile_modal();
    void render_lan_sync_modal();
    void render_together_modal();
    void tick_together_sync(double now_s);
    void render_video_preview_modal();
    void open_video_preview(const std::filesystem::path& path, std::string title);

    // Bespoke monochrome vector primitives
    void draw_velox_mark(ImDrawList* dl, ImVec2 pos, float size) const;
    void draw_rail_icon(ImDrawList* dl, ImVec2 center, int kind, ImU32 col) const;
    bool draw_pill_toggle(const char* id, bool* v) const;
    bool draw_primary_button(const char* label, ImVec2 size = ImVec2(0, 0)) const;
    bool draw_ghost_button(const char* label, ImVec2 size = ImVec2(0, 0)) const;
    void draw_sparkline(ImDrawList* dl, ImVec2 pos, ImVec2 size,
                        const std::array<float, 120>& samples, double peak) const;
};

} // namespace media::gui
