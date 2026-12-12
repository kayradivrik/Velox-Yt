#pragma once

#include <cstdint>
#include <filesystem>
#include <format>
#include <fstream>
#include <mutex>
#include <string>
#include <string_view>

namespace media::core {

enum class LogLevel : std::uint8_t {
    Trace = 0,
    Debug,
    Info,
    Warn,
    Error,
    Off
};

struct LoggerConfig {
    LogLevel min_level{LogLevel::Info};
    bool console_echo{false};
    std::filesystem::path file_path;
    std::uint64_t max_file_bytes{5ULL * 1024ULL * 1024ULL}; // 5 MiB per file
    std::size_t max_backups{3};
};

class Logger {
public:
    static Logger& instance();

    void configure(const LoggerConfig& cfg);
    void set_level(LogLevel level);
    [[nodiscard]] LogLevel level() const noexcept;
    [[nodiscard]] std::filesystem::path file_path() const;

    void log(LogLevel level, std::string_view component, std::string_view message);
    void flush();
    void shutdown();

    template <typename... Args>
    void trace(std::string_view comp, std::format_string<Args...> fmt, Args&&... args) {
        if (level() <= LogLevel::Trace) {
            log(LogLevel::Trace, comp, std::format(fmt, std::forward<Args>(args)...));
        }
    }
    template <typename... Args>
    void debug(std::string_view comp, std::format_string<Args...> fmt, Args&&... args) {
        if (level() <= LogLevel::Debug) {
            log(LogLevel::Debug, comp, std::format(fmt, std::forward<Args>(args)...));
        }
    }
    template <typename... Args>
    void info(std::string_view comp, std::format_string<Args...> fmt, Args&&... args) {
        if (level() <= LogLevel::Info) {
            log(LogLevel::Info, comp, std::format(fmt, std::forward<Args>(args)...));
        }
    }
    template <typename... Args>
    void warn(std::string_view comp, std::format_string<Args...> fmt, Args&&... args) {
        if (level() <= LogLevel::Warn) {
            log(LogLevel::Warn, comp, std::format(fmt, std::forward<Args>(args)...));
        }
    }
    template <typename... Args>
    void error(std::string_view comp, std::format_string<Args...> fmt, Args&&... args) {
        if (level() <= LogLevel::Error) {
            log(LogLevel::Error, comp, std::format(fmt, std::forward<Args>(args)...));
        }
    }

    [[nodiscard]] static std::filesystem::path default_log_path();
    [[nodiscard]] static std::filesystem::path crashes_dir();
    static void install_crash_handler();
    // Exports redacted config + recent rotating logs + crash dump summary for production support
    [[nodiscard]] static std::filesystem::path export_diagnostics_report(
        const std::filesystem::path& output_dir);

private:
    Logger() = default;
    ~Logger();

    void rotate_locked();
    void open_file_locked();

    mutable std::mutex mutex_;
    LoggerConfig cfg_;
    std::ofstream file_;
    std::uint64_t current_bytes_{0};
};

} // namespace media::core
