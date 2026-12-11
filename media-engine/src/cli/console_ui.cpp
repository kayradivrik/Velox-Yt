#include "cli/console_ui.hpp"

#include <algorithm>
#include <cmath>
#include <format>
#include <iostream>
#include <string>

#ifdef _WIN32
#include <windows.h>
#endif

namespace media::cli {

namespace {

std::string format_bytes(std::uint64_t bytes) {
    constexpr double kKiB = 1024.0;
    constexpr double kMiB = 1024.0 * 1024.0;
    constexpr double kGiB = 1024.0 * 1024.0 * 1024.0;

    if (bytes >= static_cast<std::uint64_t>(kGiB)) {
        return std::format("{:.2f} GiB", static_cast<double>(bytes) / kGiB);
    }
    if (bytes >= static_cast<std::uint64_t>(kMiB)) {
        return std::format("{:.2f} MiB", static_cast<double>(bytes) / kMiB);
    }
    if (bytes >= static_cast<std::uint64_t>(kKiB)) {
        return std::format("{:.1f} KiB", static_cast<double>(bytes) / kKiB);
    }
    return std::format("{} B", bytes);
}

std::string format_speed(double bps) {
    constexpr double kMiB = 1024.0 * 1024.0;
    constexpr double kKiB = 1024.0;
    if (bps >= kMiB) {
        return std::format("{:.2f} MB/s", bps / kMiB);
    }
    if (bps >= kKiB) {
        return std::format("{:.1f} KB/s", bps / kKiB);
    }
    return std::format("{:.0f} B/s", bps);
}

std::string format_eta(double seconds) {
    if (seconds <= 0.0 || !std::isfinite(seconds)) {
        return "00:00";
    }
    const auto total = static_cast<std::uint64_t>(std::llround(seconds));
    const auto hrs = total / 3600;
    const auto mins = (total % 3600) / 60;
    const auto secs = total % 60;
    if (hrs > 0) {
        return std::format("{:02}:{:02}:{:02}", hrs, mins, secs);
    }
    return std::format("{:02}:{:02}", mins, secs);
}

std::string format_duration(std::uint64_t seconds) {
    if (seconds == 0) return "unknown";
    const auto hrs = seconds / 3600;
    const auto mins = (seconds % 3600) / 60;
    const auto secs = seconds % 60;
    if (hrs > 0) {
        return std::format("{}:{:02}:{:02}", hrs, mins, secs);
    }
    return std::format("{}:{:02}", mins, secs);
}

} // namespace

ConsoleUI::ConsoleUI() {
#ifdef _WIN32
    SetConsoleOutputCP(CP_UTF8);
    HANDLE hOut = GetStdHandle(STD_OUTPUT_HANDLE);
    if (hOut != INVALID_HANDLE_VALUE) {
        DWORD mode = 0;
        if (GetConsoleMode(hOut, &mode)) {
            mode |= ENABLE_VIRTUAL_TERMINAL_PROCESSING;
            ansi_enabled_ = (SetConsoleMode(hOut, mode) != 0);
        }
    }
#endif
}

void ConsoleUI::print_banner() const {
    std::scoped_lock lock(io_mutex_);
    if (ansi_enabled_) {
        std::cout
            << "\033[1;36m"
            << "  ██╗   ██╗███████╗██╗      ██████╗ ██╗  ██╗\n"
            << "  ██║   ██║██╔════╝██║     ██╔═══██╗╚██╗██╔╝\n"
            << "  ██║   ██║█████╗  ██║     ██║   ██║ ╚███╔╝ \n"
            << "\033[1;33m"
            << "  ╚██╗ ██╔╝██╔══╝  ██║     ██║   ██║ ██╔██╗ \n"
            << "   ╚████╔╝ ███████╗███████╗╚██████╔╝██╔╝ ██╗\n"
            << "    ╚═══╝  ╚══════╝╚══════╝ ╚═════╝ ╚═╝  ╚═╝\033[0m\n"
            << "  \033[1;37mVELOX MEDIA ENGINE\033[0m \033[90m| C++20 Native Core v1.0\033[0m\n"
            << "  \033[90m─────────────────────────────────────────────────────────\033[0m\n";
    } else {
        std::cout
            << "  __     _______ _     _____  __\n"
            << "  \\ \\   / / ____| |   / _ \\ \\/ /\n"
            << "   \\ \\ / /|  _| | |  | | | \\  / \n"
            << "    \\ V / | |___| |__| |_| /  \\ \n"
            << "     \\_/  |_____|_____\\___/_/\\_\\\n"
            << "  VELOX MEDIA ENGINE | C++20 Native Core v1.0\n"
            << "  ---------------------------------------------------------\n";
    }
}

void ConsoleUI::print_info(std::string_view msg) const {
    std::scoped_lock lock(io_mutex_);
    if (ansi_enabled_) {
        std::cout << "\033[36m[INFO]\033[0m " << msg << '\n';
    } else {
        std::cout << "[INFO] " << msg << '\n';
    }
}

void ConsoleUI::print_success(std::string_view msg) const {
    std::scoped_lock lock(io_mutex_);
    if (ansi_enabled_) {
        std::cout << "\033[1;32m[OK]\033[0m " << msg << '\n';
    } else {
        std::cout << "[OK] " << msg << '\n';
    }
}

void ConsoleUI::print_warning(std::string_view msg) const {
    std::scoped_lock lock(io_mutex_);
    if (ansi_enabled_) {
        std::cout << "\033[33m[WARN]\033[0m " << msg << '\n';
    } else {
        std::cout << "[WARN] " << msg << '\n';
    }
}

void ConsoleUI::print_error(std::string_view msg) const {
    std::scoped_lock lock(io_mutex_);
    if (ansi_enabled_) {
        std::cerr << "\033[1;31m[ERR]\033[0m " << msg << '\n';
    } else {
        std::cerr << "[ERR] " << msg << '\n';
    }
}

void ConsoleUI::print_media_summary(const core::MediaInfo& info) const {
    std::scoped_lock lock(io_mutex_);
    std::cout << std::format("  Extractor : {}\n", info.extractor_name);
    std::cout << std::format("  Title     : {}\n", info.title);
    if (!info.author.empty()) {
        std::cout << std::format("  Channel   : {}\n", info.author);
    }
    if (info.duration_seconds > 0) {
        std::cout << std::format("  Duration  : {}\n", format_duration(info.duration_seconds));
    }
    std::cout << std::format("  Streams   : {} available\n", info.formats.size());
}

void ConsoleUI::print_formats_table(const core::MediaInfo& info) const {
    std::scoped_lock lock(io_mutex_);
    std::cout << "\n";
    std::cout << std::format("{:<6} {:<7} {:<12} {:<6} {:<16} {:<14} {:<10}\n",
                             "ITAG", "EXT", "RESOLUTION", "FPS", "VIDEO CODEC", "AUDIO CODEC", "SIZE");
    std::cout << std::string(78, '-') << "\n";

    auto sorted = info.formats;
    std::sort(sorted.begin(), sorted.end(), [](const core::MediaFormat& a, const core::MediaFormat& b) {
        if (a.has_video != b.has_video) return a.has_video > b.has_video;
        if (a.height != b.height) return a.height > b.height;
        return a.bitrate > b.bitrate;
    });

    for (const auto& f : sorted) {
        std::string res = f.has_video
                              ? (f.height > 0 ? std::format("{}x{}", f.width, f.height) : f.quality_label)
                              : "audio only";
        std::string size_str = f.content_length > 0 ? format_bytes(f.content_length) : "unknown";
        std::cout << std::format("{:<6} {:<7} {:<12} {:<6} {:<16} {:<14} {:<10}\n",
                                 f.itag,
                                 f.container.empty() ? "?" : f.container,
                                 res,
                                 f.fps > 0 ? std::to_string(f.fps) : "-",
                                 f.video_codec.empty() ? "-" : f.video_codec.substr(0, 15),
                                 f.audio_codec.empty() ? "-" : f.audio_codec.substr(0, 13),
                                 size_str);
    }
    std::cout << "\n";
}

void ConsoleUI::render_progress(const core::DownloadProgress& p) {
    std::scoped_lock lock(io_mutex_);
    progress_active_ = true;

    const double pct = (p.total_bytes > 0)
                           ? std::min(100.0, 100.0 * static_cast<double>(p.downloaded_bytes) /
                                                 static_cast<double>(p.total_bytes))
                           : 0.0;

    constexpr int kBarWidth = 28;
    const int filled = static_cast<int>(std::round((pct / 100.0) * kBarWidth));
    std::string bar;
    bar.reserve(kBarWidth);
    for (int i = 0; i < kBarWidth; ++i) {
        bar.push_back(i < filled ? '#' : '-');
    }

    // Compact per-chunk status indicator
    std::string chunk_summary;
    if (p.chunks.size() > 1) {
        chunk_summary = " | Chunks:[";
        for (std::size_t i = 0; i < p.chunks.size(); ++i) {
            const auto& c = p.chunks[i];
            if (c.state == core::ChunkState::Completed) chunk_summary.push_back('=');
            else if (c.state == core::ChunkState::Downloading) chunk_summary.push_back('>');
            else if (c.state == core::ChunkState::Failed) chunk_summary.push_back('!');
            else chunk_summary.push_back('.');
        }
        chunk_summary.push_back(']');
    }

    const std::string line = std::format(
        "{:<7} [{}] {:5.1f}% | {}/{} | {:>10} | ETA {}{}",
        p.label,
        bar,
        pct,
        format_bytes(p.downloaded_bytes),
        p.total_bytes > 0 ? format_bytes(p.total_bytes) : "?",
        format_speed(p.speed_bytes_per_sec),
        format_eta(p.eta_seconds),
        chunk_summary);

    if (ansi_enabled_) {
        std::cout << "\r\033[2K" << line << std::flush;
    } else {
        std::cout << "\r" << line << "   " << std::flush;
    }
}

void ConsoleUI::finish_progress_line() {
    std::scoped_lock lock(io_mutex_);
    if (progress_active_) {
        std::cout << '\n' << std::flush;
        progress_active_ = false;
    }
}

} // namespace media::cli
