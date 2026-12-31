#include "core/logger.hpp"

#ifdef _WIN32
#include <windows.h>
#include <dbghelp.h>
#endif

#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <ctime>
#include <format>
#include <fstream>
#include <iostream>
#include <sstream>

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

std::filesystem::path Logger::crashes_dir() {
    return default_log_path().parent_path().parent_path() / "crashes";
}

#ifdef _WIN32
namespace {

LONG WINAPI velox_unhandled_exception_filter(EXCEPTION_POINTERS* ep) {
    std::error_code ec;
    const auto dir = Logger::crashes_dir();
    std::filesystem::create_directories(dir, ec);

    const std::time_t tt = std::time(nullptr);
    std::tm tm_buf{};
    localtime_s(&tm_buf, &tt);
    const std::string fname = std::format(
        "velox_crash_{:04}{:02}{:02}_{:02}{:02}{:02}.dmp",
        tm_buf.tm_year + 1900, tm_buf.tm_mon + 1, tm_buf.tm_mday,
        tm_buf.tm_hour, tm_buf.tm_min, tm_buf.tm_sec);
    const auto dmp_path = dir / fname;

    HANDLE hFile = CreateFileW(dmp_path.c_str(), GENERIC_WRITE, 0, nullptr,
                               CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (hFile != INVALID_HANDLE_VALUE) {
        MINIDUMP_EXCEPTION_INFORMATION mei{};
        mei.ThreadId = GetCurrentThreadId();
        mei.ExceptionPointers = ep;
        mei.ClientPointers = FALSE;
        MiniDumpWriteDump(GetCurrentProcess(), GetCurrentProcessId(), hFile,
                          MiniDumpWithThreadInfo, ep ? &mei : nullptr, nullptr, nullptr);
        CloseHandle(hFile);
    }

    // Never lock Logger::mutex_ inside SEH crash filter (avoids deadlock if crash occurred inside Logger!)
    return EXCEPTION_EXECUTE_HANDLER;
}

} // namespace
#endif

void Logger::install_crash_handler() {
    std::set_terminate([]() {
        try {
            if (auto ep = std::current_exception()) {
                try {
                    std::rethrow_exception(ep);
                } catch (const std::exception& ex) {
                    Logger::instance().error("Crash", "std::terminate with exception: {}", ex.what());
                } catch (...) {
                    Logger::instance().error("Crash", "std::terminate with unknown exception");
                }
            } else {
                Logger::instance().error("Crash", "std::terminate called without active exception");
            }
            Logger::instance().flush();
        } catch (...) {}
        std::abort();
    });
#ifdef _WIN32
    SetUnhandledExceptionFilter(velox_unhandled_exception_filter);
#endif
}

std::filesystem::path Logger::export_diagnostics_report(const std::filesystem::path& output_dir) {
    std::error_code ec;
    std::filesystem::create_directories(output_dir, ec);

    const std::time_t tt = std::time(nullptr);
    std::tm tm_buf{};
#ifdef _WIN32
    localtime_s(&tm_buf, &tt);
#else
    localtime_r(&tt, &tm_buf);
#endif
    const auto report_path = output_dir / std::format(
        "velox_diagnostics_{:04}{:02}{:02}_{:02}{:02}{:02}.txt",
        tm_buf.tm_year + 1900, tm_buf.tm_mon + 1, tm_buf.tm_mday,
        tm_buf.tm_hour, tm_buf.tm_min, tm_buf.tm_sec);

    Logger::instance().flush();
    std::ofstream out(report_path, std::ios::binary | std::ios::trunc);
    if (!out) return {};

    out << "=== VELOX Media Engine Diagnostics Report ===\n";
    out << "Timestamp: " << format_timestamp() << "\n";
#ifdef _WIN32
    out << "Platform : Windows x64 (DirectX 11 + Schannel TLS 1.3)\n";
#else
    out << "Platform : Linux/POSIX\n";
#endif

    // Crash dump inventory
    out << "\n--- Crash Dumps (" << crashes_dir().string() << ") ---\n";
    if (std::filesystem::exists(crashes_dir(), ec)) {
        std::size_t count = 0;
        for (const auto& entry : std::filesystem::directory_iterator(crashes_dir(), ec)) {
            if (entry.is_regular_file()) {
                out << "  " << entry.path().filename().string()
                    << " (" << entry.file_size(ec) << " bytes)\n";
                ++count;
            }
        }
        if (count == 0) out << "  None\n";
    } else {
        out << "  None\n";
    }

    // Tail of rotating log file (up to last 64 KiB)
    const auto log_p = default_log_path();
    out << "\n--- Recent Log (" << log_p.string() << ") ---\n";
    if (std::ifstream in(log_p, std::ios::binary | std::ios::ate); in) {
        const auto sz = in.tellg();
        if (sz > 0) {
            const std::streamoff tail = std::min<std::streamoff>(sz, 65536);
            in.seekg(sz - tail);
            std::string buf(static_cast<std::size_t>(tail), '\0');
            in.read(buf.data(), tail);
            buf.resize(static_cast<std::size_t>(in.gcount()));
            out << buf << "\n";
        }
    } else {
        out << "  (No log file yet)\n";
    }

    out.flush();
    return report_path;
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
