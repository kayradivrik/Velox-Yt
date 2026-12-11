#pragma once

#include "core/downloader.hpp"
#include "core/extractor.hpp"

#include <mutex>
#include <string_view>

namespace media::cli {

class ConsoleUI {
public:
    ConsoleUI();

    void print_banner() const;
    void print_info(std::string_view msg) const;
    void print_success(std::string_view msg) const;
    void print_warning(std::string_view msg) const;
    void print_error(std::string_view msg) const;

    void print_media_summary(const core::MediaInfo& info) const;
    void print_formats_table(const core::MediaInfo& info) const;

    void render_progress(const core::DownloadProgress& progress);
    void finish_progress_line();

private:
    mutable std::mutex io_mutex_;
    bool ansi_enabled_{true};
    bool progress_active_{false};
};

} // namespace media::cli
