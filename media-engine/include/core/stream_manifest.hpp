#pragma once

#include "core/downloader.hpp"
#include "core/http_client.hpp"
#include "core/result.hpp"

#include <cstdint>
#include <filesystem>
#include <map>
#include <memory>
#include <optional>
#include <stop_token>
#include <string>
#include <string_view>
#include <vector>

namespace media::core {

enum class ManifestKind : std::uint8_t {
    None = 0,
    HlsM3u8,
    DashMpd
};

struct HlsVariant {
    std::string url;
    std::uint64_t bandwidth{0};
    int width{0};
    int height{0};
    std::string codecs;
};

struct SegmentList {
    std::optional<std::string> init_segment_url;
    std::vector<std::string> segment_urls;
    std::string container_hint{"ts"}; // "ts" or "mp4"
};

struct ManifestDownloadTask {
    std::string manifest_url;
    ManifestKind kind{ManifestKind::HlsM3u8};
    std::filesystem::path output_path;
    std::string label{"Stream"};
    int max_height{1080}; // 0 or >= 99999 means best/unlimited
    std::map<std::string, std::string> headers;
    std::optional<std::string> user_agent_override;
    std::size_t num_threads{8};
    std::size_t max_retries{3};
    std::uint64_t rate_limit_bps{0};
    std::shared_ptr<TokenBucketLimiter> shared_limiter;
};

class ManifestDownloader {
public:
    explicit ManifestDownloader(const HttpClient& http);

    [[nodiscard]] static std::string resolve_url(std::string_view base_url, std::string_view ref);

    // Pure parsers (also directly unit-testable)
    [[nodiscard]] static Result<std::vector<HlsVariant>> parse_hls_master(
        std::string_view content, std::string_view base_url);

    [[nodiscard]] static Result<SegmentList> parse_hls_media(
        std::string_view content, std::string_view base_url);

    [[nodiscard]] static Result<std::pair<SegmentList, std::optional<SegmentList>>> parse_dash_mpd(
        std::string_view xml_content, std::string_view base_url, int max_height = 1080);

    // Parallel segment download + assembly (+ optional remux to target container)
    [[nodiscard]] Result<std::filesystem::path> download(
        const ManifestDownloadTask& task,
        ProgressCallback on_progress = {},
        std::stop_token stop = {}) const;

private:
    const HttpClient& http_;

    Result<std::filesystem::path> download_segments_to_file(
        const SegmentList& segs,
        const std::filesystem::path& target_file,
        const ManifestDownloadTask& task,
        std::shared_ptr<TokenBucketLimiter> limiter,
        const ProgressCallback& on_progress,
        std::stop_token stop) const;
};

} // namespace media::core
