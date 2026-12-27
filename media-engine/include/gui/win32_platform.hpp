#pragma once

#ifdef _WIN32
#include <windows.h>
#endif

#include <cstdint>
#include <filesystem>
#include <functional>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace media::gui {

constexpr UINT WM_VELOX_TRAY = WM_APP + 101;
constexpr int kHotKeyMediaPlayPause = 9101;
constexpr int kHotKeyMediaNext      = 9102;
constexpr int kHotKeyMediaPrev      = 9103;
constexpr int kHotKeyMediaStop      = 9104;

class Win32Platform {
public:
    Win32Platform() = default;
    ~Win32Platform();

    Win32Platform(const Win32Platform&) = delete;
    Win32Platform& operator=(const Win32Platform&) = delete;

    void attach(HWND hwnd,
                HINSTANCE hinst,
                std::function<void(std::vector<std::string>)> on_urls_dropped);
    void detach();

    // Windows 11 native titlebar color, layered opacity & always-on-top synchronization
    void set_titlebar_style(bool dark_mode, std::uint32_t rgb_caption_color) const;
    void set_window_opacity(float alpha) const;
    void set_always_on_top(bool topmost) const;

    // System tray & Windows toast/balloon notifications + Taskbar/Shell Media Integration
    void init_tray();
    void remove_tray();
    void show_tray_notification(std::string_view title, std::string_view body) const;
    void update_now_playing_shell(bool has_track,
                                  bool is_playing,
                                  std::string_view title,
                                  std::string_view artist,
                                  std::uint64_t pos_ms,
                                  std::uint64_t dur_ms) const;
    void show_tray_context_menu(bool clipboard_watch_enabled,
                                bool has_media,
                                bool is_playing,
                                std::function<void()> on_restore,
                                std::function<void()> on_play_pause,
                                std::function<void()> on_next,
                                std::function<void()> on_prev,
                                std::function<void()> on_toggle_clipboard,
                                std::function<void()> on_quit) const;

    // Clipboard utilities
    [[nodiscard]] static std::optional<std::string> read_clipboard_text();
    [[nodiscard]] static bool is_supported_media_url(std::string_view text);
    [[nodiscard]] static std::optional<std::string> extract_first_url(std::string_view text);
    [[nodiscard]] static std::vector<std::string> extract_all_urls(std::string_view text);

    // Native dialogs, Explorer & Night-Mode power actions
    [[nodiscard]] std::optional<std::filesystem::path> pick_folder(
        const std::filesystem::path& initial_dir) const;
    [[nodiscard]] std::optional<std::filesystem::path> pick_cookie_file() const;
    [[nodiscard]] std::optional<std::filesystem::path> pick_text_file() const;
    [[nodiscard]] std::optional<std::filesystem::path> pick_image_file() const;
    [[nodiscard]] std::optional<std::filesystem::path> pick_any_file() const;
    static void open_file(const std::filesystem::path& path);
    static void launch_verified_installer(const std::filesystem::path& installer_path);
    static void open_folder(const std::filesystem::path& dir);
    static void reveal_in_explorer(const std::filesystem::path& path);
    static void play_completion_sound();
    static bool sleep_computer();
    static bool shutdown_computer();
    static bool set_launch_at_startup(bool enabled, bool start_minimized);
    [[nodiscard]] static bool is_launch_at_startup_enabled();
    [[nodiscard]] static std::filesystem::path default_downloads_dir();

private:
    HWND hwnd_{nullptr};
    HINSTANCE hinst_{nullptr};
    bool tray_installed_{false};
    bool clipboard_listening_{false};
    bool media_hotkeys_registered_{false};
    void* drop_target_{nullptr};
    mutable void* taskbar_list_{nullptr};
};

} // namespace media::gui
