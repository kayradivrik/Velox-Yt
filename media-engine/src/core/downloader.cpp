#include "core/downloader.hpp"
#include "core/logger.hpp"

#include <nlohmann/json.hpp>

#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cmath>
#include <format>
#include <fstream>
#include <limits>
#include <mutex>
#include <thread>
#include <vector>

namespace media::core {

using json = nlohmann::json;

namespace {

using Clock = std::chrono::steady_clock;

bool is_youtube_cdn_url(std::string_view url) {
    return url.find("googlevideo.com") != std::string_view::npos;
}

std::filesystem::path make_part_path(const std::filesystem::path& out) {
    auto p = out;
    p += ".velox.part";
    return p;
}

std::filesystem::path make_meta_path(const std::filesystem::path& out) {
    auto p = out;
    p += ".velox.meta";
    return p;
}

void save_checkpoint_atomic(const std::filesystem::path& meta_path,
                            std::uint64_t total_size,
                            const std::vector<ChunkStatus>& chunks) {
    json j;
    j["version"] = 1;
    j["total_size"] = total_size;
    j["chunks"] = json::array();
    for (const auto& c : chunks) {
        j["chunks"].push_back({
            {"index", c.index},
            {"start", c.start},
            {"end", c.end},
            {"downloaded", c.downloaded},
            {"completed", c.state == ChunkState::Completed}
        });
    }

    auto tmp_path = meta_path;
    tmp_path += ".tmp";
    {
        std::ofstream f(tmp_path, std::ios::binary | std::ios::trunc);
        if (!f) return;
        const std::string dump = j.dump();
        f.write(dump.data(), static_cast<std::streamsize>(dump.size()));
        f.flush();
    }
    std::error_code ec;
    std::filesystem::rename(tmp_path, meta_path, ec);
    if (ec) {
        std::filesystem::remove(meta_path, ec);
        ec.clear();
        std::filesystem::rename(tmp_path, meta_path, ec);
    }
}

bool load_checkpoint(const std::filesystem::path& meta_path,
                     const std::filesystem::path& part_path,
                     std::uint64_t expected_total_size,
                     std::vector<ChunkStatus>& out_chunks,
                     std::uint64_t& out_downloaded) {
    std::error_code ec;
    if (!std::filesystem::exists(meta_path, ec) || !std::filesystem::exists(part_path, ec)) {
        return false;
    }
    const auto part_size = std::filesystem::file_size(part_path, ec);
    if (ec || part_size != expected_total_size) {
        return false;
    }

    std::ifstream f(meta_path, std::ios::binary);
    if (!f) return false;

    json j;
    try {
        f >> j;
    } catch (...) {
        return false;
    }

    if (j.value("version", 0) != 1 ||
        j.value("total_size", 0ULL) != expected_total_size ||
        !j.contains("chunks") || !j["chunks"].is_array() || j["chunks"].empty()) {
        return false;
    }

    std::vector<ChunkStatus> restored;
    std::uint64_t total_dl = 0;
    for (const auto& item : j["chunks"]) {
        if (!item.is_object()) return false;
        ChunkStatus c;
        c.index = item.value("index", static_cast<std::size_t>(0));
        c.start = item.value("start", 0ULL);
        c.end = item.value("end", 0ULL);
        if (c.end < c.start || c.end >= expected_total_size) return false;
        const std::uint64_t max_len = c.end - c.start + 1;
        c.downloaded = std::min<std::uint64_t>(item.value<std::uint64_t>("downloaded", 0), max_len);
        const bool comp = item.value("completed", false) || (c.downloaded >= max_len);
        c.state = comp ? ChunkState::Completed : ChunkState::Pending;
        if (comp) c.downloaded = max_len;
        total_dl += c.downloaded;
        restored.push_back(c);
    }

    out_chunks = std::move(restored);
    out_downloaded = total_dl;
    return true;
}

void commit_part_file(const std::filesystem::path& part_path,
                      const std::filesystem::path& meta_path,
                      const std::filesystem::path& final_path) {
    std::error_code ec;
    std::filesystem::remove(final_path, ec);
    ec.clear();
    std::filesystem::rename(part_path, final_path, ec);
    if (ec) {
        std::filesystem::copy_file(part_path, final_path,
                                   std::filesystem::copy_options::overwrite_existing, ec);
        std::filesystem::remove(part_path, ec);
    }
    std::filesystem::remove(meta_path, ec);
}

} // namespace

// ============================================================================
// TokenBucketLimiter
// ============================================================================

TokenBucketLimiter::TokenBucketLimiter(std::uint64_t bytes_per_second) {
    set_rate(bytes_per_second);
}

void TokenBucketLimiter::set_rate(std::uint64_t bytes_per_second) {
    std::scoped_lock lock(mutex_);
    rate_bps_ = bytes_per_second;
    capacity_ = std::max(65536.0, static_cast<double>(bytes_per_second) * 0.5);
    tokens_ = capacity_;
    last_refill_ = Clock::now();
}

std::uint64_t TokenBucketLimiter::rate() const noexcept {
    std::scoped_lock lock(mutex_);
    return rate_bps_;
}

void TokenBucketLimiter::acquire(std::size_t bytes, std::stop_token stop) {
    if (bytes == 0) return;
    double needed = static_cast<double>(bytes);

    while (!stop.stop_requested()) {
        std::chrono::milliseconds sleep_dur{0};
        {
            std::scoped_lock lock(mutex_);
            if (rate_bps_ == 0) return;

            const auto now = Clock::now();
            const double elapsed = std::chrono::duration<double>(now - last_refill_).count();
            last_refill_ = now;

            tokens_ = std::min(capacity_, tokens_ + elapsed * static_cast<double>(rate_bps_));
            if (tokens_ >= needed) {
                tokens_ -= needed;
                return;
            }
            if (tokens_ > 0.0) {
                needed -= tokens_;
                tokens_ = 0.0;
            }
            const double wait_sec = needed / static_cast<double>(rate_bps_);
            const auto wait_ms = static_cast<long long>(std::ceil(wait_sec * 1000.0));
            sleep_dur = std::chrono::milliseconds(std::clamp<std::int64_t>(wait_ms, 5, 25));
        }
        std::this_thread::sleep_for(sleep_dur);
    }
}

std::optional<std::uint64_t> TokenBucketLimiter::parse_rate_limit(std::string_view spec) {
    if (spec.empty()) return std::nullopt;
    std::string s;
    for (unsigned char c : spec) {
        if (!std::isspace(c)) s.push_back(static_cast<char>(std::tolower(c)));
    }
    if (s.empty() || s == "0" || s == "none" || s == "unlimited") {
        return 0ULL;
    }

    std::size_t num_end = 0;
    while (num_end < s.size() && (std::isdigit(static_cast<unsigned char>(s[num_end])) || s[num_end] == '.')) {
        ++num_end;
    }
    if (num_end == 0) return std::nullopt;

    double val = 0.0;
    try {
        val = std::stod(s.substr(0, num_end));
    } catch (...) {
        return std::nullopt;
    }
    if (val < 0.0 || !std::isfinite(val)) return std::nullopt;

    const std::string suffix = s.substr(num_end);
    double mult = 1.0;
    if (suffix.empty() || suffix == "b" || suffix == "b/s") mult = 1.0;
    else if (suffix == "k" || suffix == "kb" || suffix == "kib" || suffix == "kb/s") mult = 1024.0;
    else if (suffix == "m" || suffix == "mb" || suffix == "mib" || suffix == "mb/s") mult = 1024.0 * 1024.0;
    else if (suffix == "g" || suffix == "gb" || suffix == "gib" || suffix == "gb/s") mult = 1024.0 * 1024.0 * 1024.0;
    else return std::nullopt;

    return static_cast<std::uint64_t>(std::llround(val * mult));
}

// ============================================================================
// Smart File Collision Policy
// ============================================================================

std::optional<std::filesystem::path> resolve_output_path(const std::filesystem::path& desired,
                                                         FileCollisionPolicy policy) {
    std::error_code ec;
    if (!std::filesystem::exists(desired, ec)) {
        return desired;
    }
    if (policy == FileCollisionPolicy::Overwrite) {
        return desired;
    }
    if (policy == FileCollisionPolicy::SkipExisting) {
        return std::nullopt;
    }

    const auto parent = desired.parent_path();
    const auto stem_u8 = desired.stem().u8string();
    const auto ext_u8 = desired.extension().u8string();
    for (int i = 1; i < 10000; ++i) {
        const std::string suffix = std::format(" ({})", i);
        std::u8string name = stem_u8;
        name.append(reinterpret_cast<const char8_t*>(suffix.data()), suffix.size());
        name.append(ext_u8);
        auto candidate = parent / std::filesystem::path(name);
        if (!std::filesystem::exists(candidate, ec)) {
            return candidate;
        }
    }
    return desired;
}

// ============================================================================
// SegmentedDownloader
// ============================================================================

SegmentedDownloader::SegmentedDownloader(const HttpClient& http) : http_(http) {}

Result<std::filesystem::path> SegmentedDownloader::download_single_stream(
    const DownloadTask& task,
    std::uint64_t total_size,
    bool supports_ranges,
    std::shared_ptr<TokenBucketLimiter> limiter,
    const ProgressCallback& on_progress,
    std::stop_token stop) const {

    if (task.output_path.has_parent_path()) {
        std::error_code ec;
        std::filesystem::create_directories(task.output_path.parent_path(), ec);
    }

    const auto part_path = task.enable_resume ? make_part_path(task.output_path) : task.output_path;
    const auto meta_path = make_meta_path(task.output_path);

    std::uint64_t existing_bytes = 0;
    bool resumed = false;
    if (task.enable_resume && supports_ranges && total_size > 0) {
        std::error_code ec;
        if (std::filesystem::exists(part_path, ec)) {
            const auto sz = std::filesystem::file_size(part_path, ec);
            if (!ec && sz > 0 && sz < total_size) {
                existing_bytes = sz;
                resumed = true;
            } else if (!ec && sz == total_size) {
                commit_part_file(part_path, meta_path, task.output_path);
                return task.output_path;
            }
        }
    }

    std::ofstream out(part_path,
                      std::ios::binary | (resumed ? (std::ios::out | std::ios::app) : std::ios::trunc));
    if (!out) {
        return make_error(ErrorCode::IoError,
                          std::format("Cannot open output file: {}", part_path.string()));
    }

    std::uint64_t downloaded = existing_bytes;
    std::uint64_t session_bytes = 0;
    const auto start_time = Clock::now();
    auto last_report = start_time;

    std::string active_url = task.url;
    std::map<std::string, std::string> active_headers = task.headers;
    std::optional<std::string> active_ua = task.user_agent_override;
    std::size_t refresh_count = 0;
    std::size_t net_retries = 0;

    Result<HttpResponse> last_res = make_error(ErrorCode::NetworkError, "Download not started");

    while (!stop.stop_requested()) {
        const bool yt_url = is_youtube_cdn_url(active_url);
        HttpRequest req;
        req.url = active_url;
        req.method = "GET";
        req.headers = active_headers;
        req.user_agent_override = active_ua;
        req.send_cookies = !yt_url;
        req.timeout_ms = 0;
        // YouTube mobile GVS endpoints reject bare Range-less GETs with HTTP 403 at byte 0;
        // always send an explicit byte Range header when Range is supported or on googlevideo.com.
        if (downloaded > 0 || (yt_url && total_size > 0)) {
            const std::uint64_t range_end = (total_size > downloaded)
                ? (total_size - 1)
                : std::numeric_limits<std::uint64_t>::max();
            req.byte_range = std::pair<std::uint64_t, std::uint64_t>{downloaded, range_end};
        }

        req.discard_error_body = true;
        const std::uint64_t before_bytes = downloaded;
        last_res = http_.stream(
            req,
            [&](std::span<const std::byte> data) -> bool {
                if (limiter) {
                    limiter->acquire(data.size(), stop);
                    if (stop.stop_requested()) return false;
                }
                out.write(reinterpret_cast<const char*>(data.data()),
                          static_cast<std::streamsize>(data.size()));
                if (!out) return false;
                downloaded += data.size();
                session_bytes += data.size();

                const auto now = Clock::now();
                if (on_progress &&
                    std::chrono::duration_cast<std::chrono::milliseconds>(now - last_report).count() >= 100) {
                    last_report = now;
                    const double elapsed = std::chrono::duration<double>(now - start_time).count();
                    const double speed = elapsed > 0.01 ? static_cast<double>(session_bytes) / elapsed : 0.0;
                    const double eta = (speed > 1.0 && total_size > downloaded)
                                           ? static_cast<double>(total_size - downloaded) / speed
                                           : 0.0;
                    DownloadProgress prog;
                    prog.label = task.label;
                    prog.total_bytes = total_size;
                    prog.downloaded_bytes = downloaded;
                    prog.speed_bytes_per_sec = speed;
                    prog.eta_seconds = eta;
                    prog.resumed = resumed;
                    prog.chunks.push_back(ChunkStatus{0, 0, total_size > 0 ? total_size - 1 : 0,
                                                      downloaded, ChunkState::Downloading});
                    on_progress(prog);
                }
                return true;
            },
            stop);

        out.flush();

        if (last_res && last_res->status_code >= 200 && last_res->status_code < 300) {
            if (total_size == 0 || downloaded >= total_size) {
                break;
            }
            // Connection closed early mid-stream: resume from exact byte offset if progress was made
            if (downloaded > before_bytes && net_retries < task.max_retries) {
                ++net_retries;
                std::this_thread::sleep_for(std::chrono::milliseconds(task.range_request_delay_ms));
                continue;
            }
            break;
        }

        // HTTP 403 / 410: DO NOT retry dead URL — refresh fresh stream URL and resume from `downloaded`
        if (last_res && (last_res->status_code == 403 || last_res->status_code == 410)) {
            if (task.on_refresh_url && refresh_count < task.max_url_refreshes) {
                Logger::instance().warn(
                    "Downloader",
                    "Single-stream HTTP {} at byte {} — refreshing stream URL (attempt {}/{})",
                    last_res->status_code, downloaded, refresh_count + 1, task.max_url_refreshes);
                auto fresh = task.on_refresh_url(refresh_count, stop);
                ++refresh_count;
                if (fresh && !fresh->url.empty()) {
                    active_url = std::move(fresh->url);
                    active_headers = std::move(fresh->headers);
                    active_ua = std::move(fresh->user_agent_override);
                    std::this_thread::sleep_for(std::chrono::milliseconds(task.range_request_delay_ms));
                    continue;
                }
            }
            break;
        }

        if (!stop.stop_requested() && net_retries < task.max_retries) {
            ++net_retries;
            std::this_thread::sleep_for(std::chrono::milliseconds(400ULL << std::min<std::size_t>(net_retries, 4)));
            continue;
        }
        break;
    }

    out.flush();
    out.close();

    if (!last_res) {
        return last_res.error();
    }
    if (last_res->status_code < 200 || last_res->status_code >= 300) {
        if (last_res->status_code == 403 && is_youtube_cdn_url(active_url)) {
            return make_error(
                ErrorCode::HttpError,
                "YouTube CDN rejected stream (HTTP 403 after URL refresh — track may require cookies.txt)",
                last_res->status_code);
        }
        return make_error(ErrorCode::HttpError, "Single-stream download failed", last_res->status_code);
    }

    if (task.enable_resume) {
        commit_part_file(part_path, meta_path, task.output_path);
    }

    if (on_progress) {
        const double elapsed = std::chrono::duration<double>(Clock::now() - start_time).count();
        DownloadProgress prog;
        prog.label = task.label;
        prog.total_bytes = total_size > 0 ? total_size : downloaded;
        prog.downloaded_bytes = downloaded;
        prog.speed_bytes_per_sec = elapsed > 0.01 ? static_cast<double>(session_bytes) / elapsed : 0.0;
        prog.eta_seconds = 0.0;
        prog.resumed = resumed;
        prog.chunks.push_back(ChunkStatus{0, 0, downloaded > 0 ? downloaded - 1 : 0,
                                          downloaded, ChunkState::Completed});
        on_progress(prog);
    }

    return task.output_path;
}

Result<std::filesystem::path> SegmentedDownloader::download(const DownloadTask& task,
                                                            ProgressCallback on_progress,
                                                            std::stop_token stop) const {
    std::shared_ptr<TokenBucketLimiter> limiter = task.shared_limiter;
    if (!limiter && task.rate_limit_bps > 0) {
        limiter = std::make_shared<TokenBucketLimiter>(task.rate_limit_bps);
    }

    // Shared active stream credentials (updated atomically if HTTP 403 triggers a refresh)
    std::mutex url_mutex;
    std::string active_url = task.url;
    std::map<std::string, std::string> active_headers = task.headers;
    std::optional<std::string> active_ua = task.user_agent_override;
    std::size_t url_generation = 0;
    std::size_t refresh_count = 0;

    // 1. Probe stream for Content-Length and Range support (strictly matching User-Agent!)
    std::uint64_t total_size = task.known_size;
    bool supports_ranges = false;
    const bool yt_cdn = is_youtube_cdn_url(active_url);

    if (yt_cdn && total_size > 0) {
        // googlevideo.com always supports HTTP Range; skip redundant 0-0 probe to avoid extra CDN hit
        supports_ranges = true;
    } else {
        auto probe_res = http_.probe(active_url, active_headers, stop, active_ua, !yt_cdn);
        if (probe_res && (probe_res->status_code == 403 || probe_res->status_code == 410) &&
            task.on_refresh_url && refresh_count < task.max_url_refreshes) {
            Logger::instance().warn("Downloader", "Probe returned HTTP {} — refreshing stream URL",
                                    probe_res->status_code);
            if (auto fresh = task.on_refresh_url(refresh_count, stop); fresh && !fresh->url.empty()) {
                ++refresh_count;
                ++url_generation;
                active_url = std::move(fresh->url);
                active_headers = std::move(fresh->headers);
                active_ua = std::move(fresh->user_agent_override);
                probe_res = http_.probe(active_url, active_headers, stop, active_ua,
                                        !is_youtube_cdn_url(active_url));
            }
        }
        if (probe_res && probe_res->status_code >= 200 && probe_res->status_code < 400) {
            if (probe_res->content_length.has_value() && *probe_res->content_length > 0) {
                total_size = *probe_res->content_length;
            }
            supports_ranges = probe_res->supports_ranges;
        }
    }

    // Clamp target chunk size into 8-10 MiB for YouTube CDN (or respect explicit smaller config for non-YT)
    const std::uint64_t effective_chunk_size = yt_cdn
        ? std::clamp<std::uint64_t>(task.target_chunk_size, 8ULL * 1024ULL * 1024ULL, 10ULL * 1024ULL * 1024ULL)
        : std::max<std::uint64_t>(task.min_chunk_size, task.target_chunk_size);

    const std::size_t requested_workers = std::min<std::size_t>(
        std::max<std::size_t>(1, task.num_threads),
        std::max<std::size_t>(1, task.max_concurrent_workers));

    if (!supports_ranges || total_size == 0 || requested_workers == 1 ||
        total_size <= effective_chunk_size) {
        DownloadTask single_task = task;
        single_task.url = active_url;
        single_task.headers = active_headers;
        single_task.user_agent_override = active_ua;
        return download_single_stream(single_task, total_size, supports_ranges, limiter, on_progress, stop);
    }

    if (task.output_path.has_parent_path()) {
        std::error_code ec;
        std::filesystem::create_directories(task.output_path.parent_path(), ec);
    }

    const auto part_path = task.enable_resume ? make_part_path(task.output_path) : task.output_path;
    const auto meta_path = make_meta_path(task.output_path);

    // 2. Restore checkpoint if resuming, else partition into 8-10 MB byte chunks
    std::vector<ChunkStatus> chunks;
    std::uint64_t initial_downloaded = 0;
    bool resumed = false;

    if (task.enable_resume &&
        load_checkpoint(meta_path, part_path, total_size, chunks, initial_downloaded)) {
        resumed = true;
    } else {
        const std::size_t chunk_count = std::max<std::size_t>(
            2,
            static_cast<std::size_t>((total_size + effective_chunk_size - 1) / effective_chunk_size));

        chunks.resize(chunk_count);
        for (std::size_t i = 0; i < chunk_count; ++i) {
            chunks[i].index = i;
            chunks[i].start = static_cast<std::uint64_t>(i) * effective_chunk_size;
            chunks[i].end = (i + 1 == chunk_count)
                ? (total_size - 1)
                : std::min<std::uint64_t>(total_size - 1,
                                          static_cast<std::uint64_t>(i + 1) * effective_chunk_size - 1);
            chunks[i].downloaded = 0;
            chunks[i].state = ChunkState::Pending;
        }

        // Pre-allocate .velox.part file
        {
            std::ofstream create_file(part_path, std::ios::binary | std::ios::trunc);
            if (!create_file) {
                return make_error(ErrorCode::IoError,
                                  std::format("Cannot create file: {}", part_path.string()));
            }
        }
        {
            std::error_code ec;
            std::filesystem::resize_file(part_path, total_size, ec);
            if (ec) {
                return make_error(ErrorCode::IoError,
                                  std::format("Failed to pre-allocate file ({} bytes): {}",
                                              total_size, ec.message()));
            }
        }
        if (task.enable_resume) {
            save_checkpoint_atomic(meta_path, total_size, chunks);
        }
    }

    const std::size_t chunk_count = chunks.size();
    const std::size_t worker_count = std::min<std::size_t>(chunk_count, requested_workers);

    std::fstream file(part_path, std::ios::in | std::ios::out | std::ios::binary);
    if (!file) {
        return make_error(ErrorCode::IoError,
                          std::format("Cannot open part file: {}", part_path.string()));
    }

    std::mutex file_mutex;
    std::mutex state_mutex;
    std::mutex pace_mutex;
    auto next_allowed_request = Clock::now();
    std::atomic<std::size_t> pace_seq{0};
    std::atomic<std::size_t> next_chunk_idx{0};
    std::atomic<std::uint64_t> total_downloaded{initial_downloaded};
    std::atomic<std::uint64_t> session_downloaded{0};
    std::atomic<bool> any_failed{false};
    Error first_error{ErrorCode::Ok, ""};

    std::stop_source internal_stop;
    std::stop_callback forward_stop(stop, [&internal_stop]() { internal_stop.request_stop(); });

    // Pacing helper: enforces >= 150 ms (+ jitter) between consecutive Range requests across workers
    auto pace_range_request = [&]() {
        if (task.range_request_delay_ms == 0) return;
        Clock::time_point wait_until;
        {
            std::scoped_lock lock(pace_mutex);
            const auto now = Clock::now();
            const std::size_t seq = pace_seq.fetch_add(1, std::memory_order_relaxed);
            const std::uint32_t jitter_ms = static_cast<std::uint32_t>((seq * 37ULL) % 35ULL);
            const auto step = std::chrono::milliseconds(task.range_request_delay_ms + jitter_ms);
            if (now < next_allowed_request) {
                wait_until = next_allowed_request;
                next_allowed_request += step;
            } else {
                wait_until = now;
                next_allowed_request = now + step;
            }
        }
        while (!internal_stop.stop_requested() && Clock::now() < wait_until) {
            const auto rem = std::chrono::duration_cast<std::chrono::milliseconds>(wait_until - Clock::now());
            std::this_thread::sleep_for(std::min(rem, std::chrono::milliseconds(20)));
        }
    };

    // Thread-safe URL refresh helper on HTTP 403/410 (coalesces simultaneous worker refreshes)
    auto try_refresh_stream_url = [&](std::size_t failed_generation) -> bool {
        std::scoped_lock lock(url_mutex);
        if (url_generation > failed_generation) {
            return true; // Another worker already refreshed the URL
        }
        if (!task.on_refresh_url || refresh_count >= task.max_url_refreshes) {
            return false;
        }
        Logger::instance().warn(
            "Downloader",
            "Chunk received HTTP 403/410 — fetching fresh stream URL via InnerTube (refresh {}/{})",
            refresh_count + 1, task.max_url_refreshes);
        auto fresh = task.on_refresh_url(refresh_count, internal_stop.get_token());
        ++refresh_count;
        if (!fresh || fresh->url.empty()) {
            return false;
        }
        active_url = std::move(fresh->url);
        active_headers = std::move(fresh->headers);
        active_ua = std::move(fresh->user_agent_override);
        ++url_generation;
        return true;
    };

    const auto start_time = Clock::now();

    // 3. Progress reporter & periodic checkpoint flusher thread
    std::atomic<bool> workers_done{false};
    std::jthread reporter([&](std::stop_token rstop) {
        auto last_checkpoint = Clock::now();
        while (!workers_done.load() && !rstop.stop_requested()) {
            const auto now = Clock::now();
            std::vector<ChunkStatus> snap_chunks;
            {
                std::scoped_lock lock(state_mutex);
                snap_chunks = chunks;
            }

            if (task.enable_resume &&
                std::chrono::duration_cast<std::chrono::milliseconds>(now - last_checkpoint).count() >= 500) {
                last_checkpoint = now;
                {
                    std::scoped_lock lock(file_mutex);
                    file.flush();
                }
                save_checkpoint_atomic(meta_path, total_size, snap_chunks);
            }

            if (on_progress) {
                DownloadProgress prog;
                prog.label = task.label;
                prog.total_bytes = total_size;
                prog.downloaded_bytes = total_downloaded.load();
                prog.resumed = resumed;
                const double elapsed = std::chrono::duration<double>(now - start_time).count();
                prog.speed_bytes_per_sec = elapsed > 0.05
                                               ? static_cast<double>(session_downloaded.load()) / elapsed
                                               : 0.0;
                prog.eta_seconds = (prog.speed_bytes_per_sec > 1.0 && total_size > prog.downloaded_bytes)
                                       ? static_cast<double>(total_size - prog.downloaded_bytes) /
                                             prog.speed_bytes_per_sec
                                       : 0.0;
                prog.chunks = std::move(snap_chunks);
                on_progress(prog);
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(100));
        }
    });

    // 4. Bounded worker pool (max 2 concurrent workers for YouTube CDN) pulling chunks sequentially
    {
        std::vector<std::jthread> workers;
        workers.reserve(worker_count);

        for (std::size_t w = 0; w < worker_count; ++w) {
            workers.emplace_back([&]() {
                while (!internal_stop.stop_requested()) {
                    const std::size_t idx = next_chunk_idx.fetch_add(1, std::memory_order_relaxed);
                    if (idx >= chunk_count) {
                        return;
                    }

                    std::uint64_t chunk_start = 0;
                    std::uint64_t chunk_end = 0;
                    std::uint64_t chunk_done = 0;
                    {
                        std::scoped_lock lock(state_mutex);
                        if (chunks[idx].state == ChunkState::Completed) {
                            continue; // Already completed in previous resumed session
                        }
                        chunk_start = chunks[idx].start;
                        chunk_end = chunks[idx].end;
                        chunk_done = chunks[idx].downloaded;
                        chunks[idx].state = ChunkState::Downloading;
                    }

                    const std::uint64_t expected_len = chunk_end - chunk_start + 1;
                    const std::size_t max_attempts = task.max_retries + task.max_url_refreshes + 1;

                    for (std::size_t attempt = 0; attempt <= max_attempts; ++attempt) {
                        if (internal_stop.stop_requested()) {
                            return;
                        }
                        if (chunk_done >= expected_len) {
                            std::scoped_lock lock(state_mutex);
                            chunks[idx].state = ChunkState::Completed;
                            break;
                        }

                        // Enforce 150 ms+ spacing between consecutive Range requests
                        pace_range_request();
                        if (internal_stop.stop_requested()) {
                            return;
                        }

                        HttpRequest req;
                        std::size_t req_gen = 0;
                        {
                            std::scoped_lock lock(url_mutex);
                            req.url = active_url;
                            req.headers = active_headers;
                            req.user_agent_override = active_ua;
                            req_gen = url_generation;
                        }
                        req.method = "GET";
                        req.send_cookies = !is_youtube_cdn_url(req.url);
                        req.byte_range = std::pair<std::uint64_t, std::uint64_t>{
                            chunk_start + chunk_done, chunk_end};
                        req.timeout_ms = 0;

                        // Local 64 KiB write buffer per worker to minimize file_mutex contention
                        constexpr std::size_t kWriteBufCap = 64 * 1024;
                        std::vector<char> local_buf;
                        local_buf.reserve(kWriteBufCap);
                        std::uint64_t buf_file_offset = chunk_start + chunk_done;

                        auto flush_local_buf = [&]() -> bool {
                            if (local_buf.empty()) return true;
                            std::scoped_lock lock(file_mutex);
                            file.seekp(static_cast<std::streamoff>(buf_file_offset));
                            file.write(local_buf.data(), static_cast<std::streamsize>(local_buf.size()));
                            if (!file) return false;
                            buf_file_offset += local_buf.size();
                            local_buf.clear();
                            return true;
                        };

                        req.discard_error_body = true;
                        const std::uint64_t done_before = chunk_done;
                        auto res = http_.stream(
                            req,
                            [&](std::span<const std::byte> data) -> bool {
                                if (internal_stop.stop_requested()) return false;
                                const std::uint64_t remaining = expected_len - chunk_done;
                                const std::size_t to_write =
                                    static_cast<std::size_t>(std::min<std::uint64_t>(data.size(), remaining));
                                if (to_write == 0) return true;

                                if (limiter) {
                                    limiter->acquire(to_write, internal_stop.get_token());
                                    if (internal_stop.stop_requested()) return false;
                                }

                                const auto* raw = reinterpret_cast<const char*>(data.data());
                                if (local_buf.size() + to_write > kWriteBufCap) {
                                    if (!flush_local_buf()) return false;
                                }
                                if (to_write >= kWriteBufCap) {
                                    std::scoped_lock lock(file_mutex);
                                    file.seekp(static_cast<std::streamoff>(buf_file_offset));
                                    file.write(raw, static_cast<std::streamsize>(to_write));
                                    if (!file) return false;
                                    buf_file_offset += to_write;
                                } else {
                                    local_buf.insert(local_buf.end(), raw, raw + to_write);
                                }

                                chunk_done += to_write;
                                total_downloaded.fetch_add(to_write, std::memory_order_relaxed);
                                session_downloaded.fetch_add(to_write, std::memory_order_relaxed);
                                {
                                    std::scoped_lock lock(state_mutex);
                                    chunks[idx].downloaded = chunk_done;
                                }
                                return true;
                            },
                            internal_stop.get_token());

                        const bool flushed_ok = flush_local_buf();

                        const bool range_ok = (chunk_start + done_before > 0)
                            ? (res && res->status_code == 206)
                            : (res && (res->status_code == 206 || res->status_code == 200));
                        if (range_ok && flushed_ok && chunk_done >= expected_len) {
                            std::scoped_lock lock(state_mutex);
                            chunks[idx].state = ChunkState::Completed;
                            break;
                        }

                        // HTTP 403 / 410: NEVER retry the dead URL — refresh via InnerTube & resume from chunk_start + chunk_done!
                        if (res && (res->status_code == 403 || res->status_code == 410)) {
                            if (attempt < max_attempts && !internal_stop.stop_requested() &&
                                try_refresh_stream_url(req_gen)) {
                                continue;
                            }
                            std::scoped_lock lock(state_mutex);
                            chunks[idx].state = ChunkState::Failed;
                            if (!any_failed.exchange(true)) {
                                const std::string detail = is_youtube_cdn_url(req.url)
                                    ? std::format("Chunk {} blocked by YouTube CDN after URL refresh (try cookies.txt)", idx)
                                    : std::format("Chunk {} failed after URL refresh", idx);
                                first_error = make_error(ErrorCode::HttpError, detail, res->status_code);
                            }
                            internal_stop.request_stop();
                            return;
                        }

                        // Partial transfer progress or transient network error -> retry from exact byte offset
                        if (attempt < task.max_retries && !internal_stop.stop_requested()) {
                            if (chunk_done == done_before) {
                                std::this_thread::sleep_for(std::chrono::milliseconds(400ULL << std::min<std::size_t>(attempt, 4)));
                            }
                        } else {
                            std::scoped_lock lock(state_mutex);
                            chunks[idx].state = ChunkState::Failed;
                            if (!any_failed.exchange(true)) {
                                first_error = res ? make_error(ErrorCode::HttpError,
                                                               std::format("Chunk {} failed", idx),
                                                               res->status_code)
                                                  : res.error();
                            }
                            internal_stop.request_stop();
                            return;
                        }
                    }
                }
            });
        }
    }

    workers_done.store(true);
    reporter.request_stop();
    if (reporter.joinable()) {
        reporter.join();
    }

    file.flush();
    file.close();

    // Persist exact resume checkpoint if cancelled or failed
    if (stop.stop_requested()) {
        if (task.enable_resume) {
            save_checkpoint_atomic(meta_path, total_size, chunks);
        }
        return make_error(ErrorCode::Cancelled, "Download cancelled (resume checkpoint saved)");
    }
    if (any_failed.load()) {
        if (task.enable_resume) {
            save_checkpoint_atomic(meta_path, total_size, chunks);
        }
        return first_error;
    }

    // Atomically commit .velox.part -> final output_path & clean up .velox.meta
    if (task.enable_resume) {
        commit_part_file(part_path, meta_path, task.output_path);
    }

    if (on_progress) {
        const double elapsed = std::chrono::duration<double>(Clock::now() - start_time).count();
        DownloadProgress prog;
        prog.label = task.label;
        prog.total_bytes = total_size;
        prog.downloaded_bytes = total_downloaded.load();
        prog.resumed = resumed;
        prog.speed_bytes_per_sec = elapsed > 0.01
                                       ? static_cast<double>(session_downloaded.load()) / elapsed
                                       : 0.0;
        prog.eta_seconds = 0.0;
        prog.chunks = chunks;
        on_progress(prog);
    }

    return task.output_path;
}

} // namespace media::core
