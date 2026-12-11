#include "core/logger.hpp"

#include <chrono>
#include <cstdlib>
#include <ctime>
#include <iostream>

namespace media::core {

namespace {

const char* level_tag(LogLevel lvl) {
    switch (lvl) {
        case LogLevel::Trace: return "TRACE";
        case LogLevel::Debug: return "DEBUG";
        case LogLevel::Info:  return "INFO ";
        case LogLevel::Warn:  return "WARN ";
        case LogLevel::Error: return "ERROR";
        case LogLevel::Off:   return "OFF  ";
    }
    return "INFO ";
}

std::string format_timestamp() {
    using namespace std::chrono;
    const auto now = system_clock::now();
    const auto ms = duration_cast<milliseconds>(now.time_since_epoch()) % 1000;
    const std::time_t tt = system_clock::to_time_t(now);
    std::tm tm_buf{};
#ifdef _WIN32
    localtime_s(&tm_buf, &tt);
#else
    localtime_r(&tt, &tm_buf);
#endif
    return std::format("{:04}-{:02}-{:02} {:02}:{:02}:{:02}.{:03}",
                       tm_buf.tm_year + 1900, tm_buf.tm_mon + 1, tm_buf.tm_mday,
                       tm_buf.tm_hour, tm_buf.tm_min, tm_buf.tm_sec,
                       static_cast<int>(ms.count()));
}

} // namespace

Logger& Logger::instance() {
    static Logger inst;
    return inst;
}

Logger::~Logger() {
    shutdown();
}

std::filesystem::path Logger::default_log_path() {
#ifdef _WIN32
    if (const char* appdata = std::getenv("APPDATA"); appdata && *appdata) {
        return std::filesystem::path(appdata) / "VELOX" / "logs" / "velox.log";
    }
#else
    if (const char* home = std::getenv("HOME"); home && *home) {
        return std::filesystem::path(home) / ".config" / "velox" / "logs" / "velox.log";
    }
#endif
    return std::filesystem::current_path() / "velox.log";
}

void Logger::configure(const LoggerConfig& cfg) {
    std::scoped_lock lock(mutex_);
    if (file_.is_open()) {
        file_.flush();
        file_.close();
    }
    cfg_ = cfg;
    current_bytes_ = 0;
    if (!cfg_.file_path.empty()) {
        open_file_locked();
    }
}

void Logger::set_level(LogLevel level) {
    std::scoped_lock lock(mutex_);
    cfg_.min_level = level;
}

LogLevel Logger::level() const noexcept {
    std::scoped_lock lock(mutex_);
    return cfg_.min_level;
}

std::filesystem::path Logger::file_path() const {
    std::scoped_lock lock(mutex_);
    return cfg_.file_path;
}

void Logger::open_file_locked() {
    if (cfg_.file_path.empty()) return;
    std::error_code ec;
    if (cfg_.file_path.has_parent_path()) {
        std::filesystem::create_directories(cfg_.file_path.parent_path(), ec);
    }
    if (std::filesystem::exists(cfg_.file_path, ec)) {
        current_bytes_ = std::filesystem::file_size(cfg_.file_path, ec);
    } else {
        current_bytes_ = 0;
    }
    file_.open(cfg_.file_path, std::ios::out | std::ios::app | std::ios::binary);
}

void Logger::rotate_locked() {
    if (cfg_.file_path.empty() || cfg_.max_backups == 0) return;
    if (file_.is_open()) {
        file_.flush();
        file_.close();
    }

    std::error_code ec;
    // Remove oldest backup
    auto oldest = cfg_.file_path;
    oldest += std::format(".{}", cfg_.max_backups);
    std::filesystem::remove(oldest, ec);

    // Shift backups: .(N-1) -> .N
    for (std::size_t i = cfg_.max_backups; i > 1; --i) {
        auto src = cfg_.file_path;
        src += std::format(".{}", i - 1);
        auto dst = cfg_.file_path;
        dst += std::format(".{}", i);
        if (std::filesystem::exists(src, ec)) {
            std::filesystem::rename(src, dst, ec);
        }
    }

    // Current log -> .1
    auto first_backup = cfg_.file_path;
    first_backup += ".1";
    if (std::filesystem::exists(cfg_.file_path, ec)) {
        std::filesystem::rename(cfg_.file_path, first_backup, ec);
    }

    current_bytes_ = 0;
    file_.open(cfg_.file_path, std::ios::out | std::ios::trunc | std::ios::binary);
}

void Logger::log(LogLevel lvl, std::string_view component, std::string_view message) {
    std::scoped_lock lock(mutex_);
    if (lvl < cfg_.min_level || cfg_.min_level == LogLevel::Off) {
        return;
    }

    const std::string line = std::format("[{}] [{}] [{}] {}\n",
                                         format_timestamp(), level_tag(lvl), component, message);

    if (cfg_.console_echo) {
        std::cerr << line << std::flush;
    }

    if (file_.is_open()) {
        if (cfg_.max_file_bytes > 0 && current_bytes_ + line.size() > cfg_.max_file_bytes) {
            rotate_locked();
        }
        if (file_.is_open()) {
            file_.write(line.data(), static_cast<std::streamsize>(line.size()));
            file_.flush();
            current_bytes_ += line.size();
        }
    }
}

void Logger::flush() {
    std::scoped_lock lock(mutex_);
    if (file_.is_open()) {
        file_.flush();
    }
}

void Logger::shutdown() {
    std::scoped_lock lock(mutex_);
    if (file_.is_open()) {
        file_.flush();
        file_.close();
    }
}

} // namespace media::core
