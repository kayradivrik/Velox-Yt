#pragma once

#include "core/http_client.hpp"
#include "core/result.hpp"

#include <chrono>
#include <cstdint>
#include <filesystem>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <stop_token>
#include <string>
#include <string_view>
#include <vector>

namespace media::core {

enum class FileCollisionPolicy : std::uint8_t {
    AutoRename = 0, // Append (1), (2), ... if file exists
    Overwrite,      // Replace existing file
    SkipExisting    // Skip download if file already exists
};

enum class ChunkState : std::uint8_t {
    Pending,
    Downloading,
    Completed,
    Failed
};

struct ChunkStatus {
    std::size_t index{0};
    std::uint64_t start{0};
    std::uint64_t end{0};
    std::uint64_t downloaded{0};
    ChunkState state{ChunkState::Pending};
};

struct DownloadProgress {
    std::string label;
    std::uint64_t total_bytes{0};
    std::uint64_t downloaded_bytes{0};
    double speed_bytes_per_sec{0.0};
    double eta_seconds{0.0};
    bool resumed{false};
    std::vector<ChunkStatus> chunks;
};

using ProgressCallback = std::function<void(const DownloadProgress&)>;

// Thread-safe Token Bucket Rate Limiter shared across all worker threads
class TokenBucketLimiter {
public:
    explicit TokenBucketLimiter(std::uint64_t bytes_per_second = 0);

    void set_rate(std::uint64_t bytes_per_second);
    [[nodiscard]] std::uint64_t rate() const noexcept;

    // Blocks until `bytes` tokens are available or `stop` is requested
    void acquire(std::size_t bytes, std::stop_token stop = {});

    // Parse human-readable strings like "5M", "2.5MB", "500K", "1000000" -> bytes/sec
    [[nodiscard]] static std::optional<std::uint64_t> parse_rate_limit(std::string_view spec);

private:
    mutable std::mutex mutex_;
    std::uint64_t rate_bps_{0};
    double tokens_{0.0};
    double capacity_{0.0};
    std::chrono::steady_clock::time_point last_refill_{std::chrono::steady_clock::now()};
};

struct RefreshedStream {
    std::string url;
    std::map<std::string, std::string> headers;
    std::optional<std::string> user_agent_override;
};

// Called on HTTP 403/410 to obtain a fresh stream URL from InnerTube instead of retrying a dead URL.
using StreamRefreshCallback = std::function<Result<RefreshedStream>(std::size_t attempt_index,
                                                                    std::stop_token stop)>;

struct DownloadTask {
    std::string url;
    std::filesystem::path output_path;
    std::string label{"Download"};
    std::map<std::string, std::string> headers;
    std::optional<std::string> user_agent_override;
    std::uint64_t known_size{0};
    std::size_t num_threads{8};
    std::size_t max_concurrent_workers{2};             // Max simultaneous Range workers (prevents CDN 403)
    std::size_t max_retries{4};
    std::size_t max_url_refreshes{3};                  // Max fresh URL refreshes on HTTP 403/410
    std::uint64_t min_chunk_size{8ULL * 1024ULL * 1024ULL};    // 8 MiB minimum chunk
    std::uint64_t target_chunk_size{9ULL * 1024ULL * 1024ULL}; // 9 MiB target chunk (8-10 MB range)
    std::uint32_t range_request_delay_ms{150};         // 150 ms pacing + jitter between consecutive Range calls
    std::uint64_t rate_limit_bps{0};                   // 0 = unlimited
    std::shared_ptr<TokenBucketLimiter> shared_limiter;
    StreamRefreshCallback on_refresh_url;
    bool enable_resume{true};                          // Persist .velox.part + .velox.meta checkpoint
};

// Smart file collision resolution (returns nullopt when policy == SkipExisting and file exists)
[[nodiscard]] std::optional<std::filesystem::path> resolve_output_path(
    const std::filesystem::path& desired,
    FileCollisionPolicy policy);

class SegmentedDownloader {
public:
    explicit SegmentedDownloader(const HttpClient& http);

    [[nodiscard]] Result<std::filesystem::path> download(const DownloadTask& task,
                                                         ProgressCallback on_progress = {},
                                                         std::stop_token stop = {}) const;

private:
    const HttpClient& http_;

    Result<std::filesystem::path> download_single_stream(const DownloadTask& task,
                                                         std::uint64_t total_size,
                                                         bool supports_ranges,
                                                         std::shared_ptr<TokenBucketLimiter> limiter,
                                                         const ProgressCallback& on_progress,
                                                         std::stop_token stop) const;
};

} // namespace media::core
