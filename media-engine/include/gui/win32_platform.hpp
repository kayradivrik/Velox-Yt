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

    // System tray & Windows toast/balloon notifications
    void init_tray();
    void remove_tray();
    void show_tray_notification(std::string_view title, std::string_view body) const;
    void show_tray_context_menu(bool clipboard_watch_enabled,
                                std::function<void()> on_restore,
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
    static void open_file(const std::filesystem::path& path);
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
    void* drop_target_{nullptr};
};

} // namespace media::gui
