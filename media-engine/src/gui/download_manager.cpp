#include "gui/download_manager.hpp"
#include "core/i18n.hpp"

#include <nlohmann/json.hpp>

#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <cstring>
#include <format>
#include <fstream>

namespace media::gui {

using json = nlohmann::json;

DownloadManager::DownloadManager(core::HttpConfig http_cfg)
    : http_(std::move(http_cfg)),
      global_limiter_(std::make_shared<core::TokenBucketLimiter>(0)) {
    telemetry_thread_ = std::jthread([this](std::stop_token stop) {
        while (!stop.stop_requested()) {
            std::this_thread::sleep_for(std::chrono::milliseconds(500));
            if (stop.stop_requested()) break;

            double total_bps = 0.0;
            {
                std::scoped_lock lock(mutex_);
                for (const auto& j : jobs_) {
                    if (j->snap.state == JobState::DownloadingVideo ||
                        j->snap.state == JobState::DownloadingAudio) {
                        total_bps += j->snap.speed_bps;
                    }
                }
                const float mbps = static_cast<float>(total_bps / (1024.0 * 1024.0));
                std::rotate(speed_history_.begin(), speed_history_.begin() + 1, speed_history_.end());
                speed_history_.back() = mbps;
                if (mbps > peak_mbps_) {
                    peak_mbps_ = mbps;
                }
            }
        }
    });
}

DownloadManager::~DownloadManager() {
    telemetry_thread_.request_stop();
    thumb_hydrator_thread_.request_stop();
    {
        std::scoped_lock slock(slot_mutex_);
        shutting_down_ = true;
    }
    slot_cv_.notify_all();
    std::vector<std::shared_ptr<JobInternal>> to_stop;
    {
        std::scoped_lock lock(mutex_);
        to_stop = jobs_;
    }
    for (auto& j : to_stop) {
        if (j->snap.state == JobState::DownloadingVideo ||
            j->snap.state == JobState::DownloadingAudio ||
            j->snap.state == JobState::Extracting ||
            j->snap.state == JobState::Queued) {
            j->pause_requested.store(true);
        }
        j->stop_source.request_stop();
    }
    for (auto& j : to_stop) {
        if (j->worker && j->worker->joinable()) {
            j->worker->join();
        }
    }
    save_queue();
}

void DownloadManager::set_rate_limit(std::uint64_t bytes_per_sec) {
    global_limiter_->set_rate(bytes_per_sec);
}

std::uint64_t DownloadManager::rate_limit() const noexcept {
    return global_limiter_->rate();
}

void DownloadManager::set_max_concurrent(std::size_t max_concurrent) {
    {
        std::scoped_lock lock(slot_mutex_);
        max_concurrent_ = std::clamp<std::size_t>(max_concurrent, 1, 6);
    }
    slot_cv_.notify_all();
}

std::size_t DownloadManager::max_concurrent() const noexcept {
    std::scoped_lock lock(slot_mutex_);
    return max_concurrent_;
}

void DownloadManager::set_proxy_url(std::string proxy) {
    http_.set_proxy_url(std::move(proxy));
}

bool DownloadManager::acquire_download_slot(std::stop_token stop) {
    std::unique_lock lock(slot_mutex_);
    std::stop_callback wake(stop, [this]() { slot_cv_.notify_all(); });
    slot_cv_.wait(lock, [&]() {
        return shutting_down_ || stop.stop_requested() || active_slots_ < max_concurrent_;
    });
    if (shutting_down_ || stop.stop_requested()) {
        return false;
    }
    ++active_slots_;
    return true;
}

void DownloadManager::release_download_slot() {
    {
        std::scoped_lock lock(slot_mutex_);
        if (active_slots_ > 0) --active_slots_;
    }
    slot_cv_.notify_one();
}

bool DownloadManager::has_active_work() const {
    std::scoped_lock lock(mutex_);
    for (const auto& j : jobs_) {
        if (j->snap.state == JobState::DownloadingVideo ||
            j->snap.state == JobState::DownloadingAudio ||
            j->snap.state == JobState::Extracting ||
            j->snap.state == JobState::Muxing ||
            j->snap.state == JobState::Transcoding ||
            j->snap.state == JobState::Queued) {
            return true;
        }
    }
    for (const auto& ins : inspections_) {
        if (!ins->finished) return true;
    }
    return false;
}

void DownloadManager::set_cookie_file(const std::filesystem::path& cookie_file) {
    std::scoped_lock lock(mutex_);
    cookie_file_ = cookie_file;
    http_.set_cookie_file(cookie_file.string());
}

std::filesystem::path DownloadManager::cookie_file() const {
    std::scoped_lock lock(mutex_);
    return cookie_file_;
}

std::filesystem::path DownloadManager::default_queue_path() {
#ifdef _WIN32
    if (const char* appdata = std::getenv("APPDATA"); appdata && *appdata) {
        return std::filesystem::path(appdata) / "VELOX" / "queue.json";
    }
#else
    if (const char* home = std::getenv("HOME"); home && *home) {
        return std::filesystem::path(home) / ".config" / "velox" / "queue.json";
    }
#endif
    return std::filesystem::current_path() / "velox_queue.json";
}

std::filesystem::path DownloadManager::default_thumb_cache_dir() {
#ifdef _WIN32
    if (const char* appdata = std::getenv("APPDATA"); appdata && *appdata) {
        return std::filesystem::path(appdata) / "VELOX" / "thumbs";
    }
#else
    if (const char* home = std::getenv("HOME"); home && *home) {
        return std::filesystem::path(home) / ".config" / "velox" / "thumbs";
    }
#endif
    return std::filesystem::current_path() / "velox_thumbs";
}

std::string DownloadManager::thumbnail_cache_key(std::string_view source_url,
                                                 std::string_view video_id) {
    auto is_safe_id = [](std::string_view s) {
        if (s.empty() || s.size() > 32) return false;
        for (char c : s) {
            if (!std::isalnum(static_cast<unsigned char>(c)) && c != '_' && c != '-') {
                return false;
            }
        }
        return true;
    };
    if (is_safe_id(video_id)) {
        return std::format("id_{}", video_id);
    }
    if (auto yt = core::YouTubeExtractor::extract_video_id(source_url); yt && is_safe_id(*yt)) {
        return std::format("yt_{}", *yt);
    }
    // 64-bit FNV-1a hash for non-YouTube URLs
    std::uint64_t h = 14695981039346656037ULL;
    for (unsigned char c : source_url) {
        h ^= static_cast<std::uint64_t>(c);
        h *= 1099511628211ULL;
    }
    return std::format("url_{:016x}", h);
}

std::string DownloadManager::derive_thumbnail_url(std::string_view source_url,
                                                  std::string_view existing_url) {
    if (!existing_url.empty()) {
        return std::string(existing_url);
    }
    if (auto yt = core::YouTubeExtractor::extract_video_id(source_url); yt && !yt->empty()) {
        return std::format("https://i.ytimg.com/vi/{}/hqdefault.jpg", *yt);
    }
    return {};
}

void DownloadManager::save_cached_thumbnail(std::string_view key,
                                            const std::vector<std::uint8_t>& bytes) const {
    if (key.empty() || bytes.size() < 64 || bytes.size() > 8 * 1024 * 1024) return;
    std::error_code ec;
    const auto dir = default_thumb_cache_dir();
    std::filesystem::create_directories(dir, ec);
    if (ec) return;

    const auto target = dir / std::format("{}.img", key);
    auto tmp = target;
    tmp += ".tmp";
    {
        std::ofstream out(tmp, std::ios::binary | std::ios::trunc);
        if (!out) return;
        out.write(reinterpret_cast<const char*>(bytes.data()),
                  static_cast<std::streamsize>(bytes.size()));
        out.flush();
    }
    std::filesystem::rename(tmp, target, ec);
    if (ec) {
        std::filesystem::remove(target, ec);
        ec.clear();
        std::filesystem::rename(tmp, target, ec);
    }
}

std::vector<std::uint8_t> DownloadManager::load_cached_thumbnail(std::string_view key) const {
    if (key.empty()) return {};
    std::error_code ec;
    const auto target = default_thumb_cache_dir() / std::format("{}.img", key);
    if (!std::filesystem::exists(target, ec)) return {};
    const auto sz = std::filesystem::file_size(target, ec);
    if (ec || sz < 64 || sz > 8 * 1024 * 1024) return {};

    std::ifstream in(target, std::ios::binary);
    if (!in) return {};
    std::vector<std::uint8_t> bytes(static_cast<std::size_t>(sz));
    in.read(reinterpret_cast<char*>(bytes.data()), static_cast<std::streamsize>(sz));
    if (!in) return {};
    return bytes;
}

void DownloadManager::hydrate_missing_thumbnails_async() {
    thumb_hydrator_thread_.request_stop();
    if (thumb_hydrator_thread_.joinable()) {
        thumb_hydrator_thread_.join();
    }

    thumb_hydrator_thread_ = std::jthread([this](std::stop_token stop) {
        struct PendingThumb {
            std::shared_ptr<JobInternal> job;
            std::string url;
            std::string key;
        };
        std::vector<PendingThumb> todo;
        {
            std::scoped_lock lock(mutex_);
            for (const auto& j : jobs_) {
                if (j->snap.has_thumbnail || !j->thumbnail_bytes.empty()) continue;
                const std::string turl = derive_thumbnail_url(j->snap.source_url, j->snap.thumbnail_url);
                if (turl.empty()) continue;
                todo.push_back(PendingThumb{
                    j,
                    turl,
                    thumbnail_cache_key(j->snap.source_url, j->video_id)
                });
            }
        }

        for (const auto& item : todo) {
            if (stop.stop_requested()) return;
            auto bytes = load_cached_thumbnail(item.key);
            if (bytes.empty()) {
                bytes = fetch_thumbnail(item.url, stop);
                if (bytes.empty() && item.url.find("/hqdefault.jpg") != std::string::npos) {
                    std::string fallback = item.url;
                    fallback.replace(fallback.find("/hqdefault.jpg"), 14, "/mqdefault.jpg");
                    bytes = fetch_thumbnail(fallback, stop);
                }
                if (!bytes.empty()) {
                    save_cached_thumbnail(item.key, bytes);
                }
            }
            if (!bytes.empty() && !stop.stop_requested()) {
                std::scoped_lock lock(mutex_);
                item.job->snap.thumbnail_url = item.url;
                item.job->thumbnail_bytes = std::move(bytes);
                item.job->thumbnail_taken = false;
                item.job->snap.has_thumbnail = true;
            }
        }
    });
}

void DownloadManager::save_queue(const std::filesystem::path& path) const {
    const auto target = path.empty() ? (queue_path_.empty() ? default_queue_path() : queue_path_) : path;
    std::error_code ec;
    if (target.has_parent_path()) {
        std::filesystem::create_directories(target.parent_path(), ec);
    }

    json arr = json::array();
    {
        std::scoped_lock lock(mutex_);
        for (const auto& j : jobs_) {
            JobState st = j->snap.state;
            if (st == JobState::DownloadingVideo || st == JobState::DownloadingAudio ||
                st == JobState::Extracting || st == JobState::Muxing ||
                st == JobState::Transcoding || st == JobState::Queued) {
                st = JobState::Paused;
            }
            arr.push_back({
                {"title", j->snap.title},
                {"author", j->snap.author},
                {"source_url", j->snap.source_url},
                {"extractor_name", j->snap.extractor_name},
                {"duration_seconds", j->snap.duration_seconds},
                {"quality_label", j->snap.quality_label},
                {"codec_summary", j->snap.codec_summary},
                {"container", j->snap.container},
                {"is_audio_only", j->snap.is_audio_only},
                {"thumbnail_url", j->snap.thumbnail_url},
                {"state", static_cast<int>(st)},
                {"progress", j->snap.progress},
                {"downloaded_bytes", j->snap.downloaded_bytes},
                {"total_bytes", j->snap.total_bytes},
                {"output_path", [&](){ auto u8 = j->snap.output_path.u8string(); return std::string(reinterpret_cast<const char*>(u8.data()), u8.size()); }()},
                {"output_dir", [&](){ auto u8 = j->opts.output_dir.u8string(); return std::string(reinterpret_cast<const char*>(u8.data()), u8.size()); }()},
                {"custom_filename", j->opts.custom_filename},
                {"filename_template", j->opts.filename_template},
                {"preferred_codec", j->opts.preferred_codec},
                {"auto_subtitle_lang", j->opts.auto_subtitle_lang},
                {"threads", j->opts.threads},
                {"quick_pref", static_cast<int>(j->quick_pref)},
                {"audio_format", static_cast<int>(j->opts.audio_format)},
                {"collision", static_cast<int>(j->opts.collision)},
                {"embed_thumbnail", j->opts.embed_thumbnail},
                {"embed_chapters", j->opts.embed_chapters}
            });
        }
    }

    json root = {{"version", 1}, {"jobs", std::move(arr)}};
    auto tmp = target;
    tmp += ".tmp";
    {
        std::ofstream out(tmp, std::ios::binary | std::ios::trunc);
        if (!out) return;
        const std::string dump = root.dump(2, ' ', false, json::error_handler_t::replace);
        out.write(dump.data(), static_cast<std::streamsize>(dump.size()));
        out.flush();
    }
    std::filesystem::rename(tmp, target, ec);
    if (ec) {
        std::filesystem::remove(target, ec);
        ec.clear();
        std::filesystem::rename(tmp, target, ec);
    }
}

void DownloadManager::load_queue(const std::filesystem::path& path) {
    queue_path_ = path.empty() ? default_queue_path() : path;
    std::error_code ec;
    if (!std::filesystem::exists(queue_path_, ec)) return;

    std::ifstream in(queue_path_, std::ios::binary);
    if (!in) return;

    json root;
    try {
        in >> root;
    } catch (...) {
        return;
    }
    if (!root.is_object() || !root.contains("jobs") || !root["jobs"].is_array()) return;

    {
        std::scoped_lock lock(mutex_);
        for (const auto& item : root["jobs"]) {
            if (!item.is_object()) continue;
            try {
                auto job = std::make_shared<JobInternal>();
                job->snap.id = next_id_.fetch_add(1);
                job->snap.title = item.value("title", "");
                job->snap.author = item.value("author", "");
                job->snap.source_url = item.value("source_url", "");
                job->snap.extractor_name = item.value("extractor_name", "YouTube");
                job->snap.duration_seconds = item.value("duration_seconds", 0ULL);
                job->snap.quality_label = item.value("quality_label", "");
                job->snap.codec_summary = item.value("codec_summary", "");
                job->snap.container = item.value("container", "mp4");
                job->snap.is_audio_only = item.value("is_audio_only", false);
                job->snap.thumbnail_url = derive_thumbnail_url(
                    job->snap.source_url, item.value("thumbnail_url", ""));
                if (auto yt = core::YouTubeExtractor::extract_video_id(job->snap.source_url)) {
                    job->video_id = *yt;
                }
                // Instant 0ms offline load from persistent disk thumbnail cache
                if (auto cached = load_cached_thumbnail(
                        thumbnail_cache_key(job->snap.source_url, job->video_id));
                    !cached.empty()) {
                    job->thumbnail_bytes = std::move(cached);
                    job->snap.has_thumbnail = true;
                }

                const int raw_st = item.value("state", static_cast<int>(JobState::Paused));
                auto st = static_cast<JobState>(std::clamp(raw_st, 0, static_cast<int>(JobState::Cancelled)));
                if (st != JobState::Completed && st != JobState::Failed && st != JobState::Cancelled) {
                    st = JobState::Paused;
                }
                job->snap.state = st;
                job->snap.progress = item.value("progress", 0.0f);
                job->snap.downloaded_bytes = item.value("downloaded_bytes", 0ULL);
                job->snap.total_bytes = item.value("total_bytes", 0ULL);
                job->snap.output_path = core::utf8_to_path(item.value("output_path", ""));

                job->opts.output_dir = core::utf8_to_path(item.value("output_dir", ""));
                job->opts.custom_filename = item.value("custom_filename", "");
                job->opts.filename_template = item.value("filename_template", "{title}");
                job->opts.preferred_codec = item.value("preferred_codec", "auto");
                job->opts.auto_subtitle_lang = item.value("auto_subtitle_lang", "");
                job->opts.threads = std::clamp<std::size_t>(item.value("threads", static_cast<std::size_t>(8)), 1, 64);
                job->quick_pref = static_cast<core::QualityPreference>(item.value("quick_pref", 0));
                job->opts.audio_format = static_cast<core::AudioOutputFormat>(item.value("audio_format", 0));
                job->opts.collision = static_cast<core::FileCollisionPolicy>(item.value("collision", 0));
                job->opts.embed_thumbnail = item.value("embed_thumbnail", true);
                job->opts.embed_chapters = item.value("embed_chapters", true);
                job->needs_extraction = true; // Re-resolve fresh stream URL on resume

                if (!job->snap.source_url.empty()) {
                    jobs_.push_back(std::move(job));
                }
            } catch (...) {}
        }
    }
    // Release mutex_ BEFORE calling hydrate_missing_thumbnails_async() to prevent join() deadlock!
    hydrate_missing_thumbnails_async();
}

std::vector<std::uint8_t> DownloadManager::fetch_thumbnail(std::string_view url,
                                                           std::stop_token stop) const {
    if (url.empty()) return {};
    auto res = http_.get(std::string(url), {}, stop);
    if (!res || res->status_code != 200 || res->body.empty()) {
        return {};
    }
    std::vector<std::uint8_t> bytes(res->body.size());
    std::memcpy(bytes.data(), res->body.data(), res->body.size());
    return bytes;
}

void DownloadManager::push_notification(std::string title, std::string body, bool is_error) {
    std::scoped_lock lock(mutex_);
    notifications_.push_back(TrayNotificationEvent{std::move(title), std::move(body), is_error});
}

std::vector<TrayNotificationEvent> DownloadManager::poll_notifications() {
    std::scoped_lock lock(mutex_);
    auto out = std::move(notifications_);
    notifications_.clear();
    return out;
}

std::uint64_t DownloadManager::start_inspection(std::string url) {
    const auto req_id = next_id_.fetch_add(1);
    auto result = std::make_shared<InspectionResult>();
    result->request_id = req_id;
    result->url = url;

    {
        std::scoped_lock lock(mutex_);
        inspections_.push_back(result);
    }

    std::thread([this, result, url = std::move(url)]() {
        // Check if URL is a pure YouTube playlist or channel URL
        const bool pure_playlist =
            core::YouTubeExtractor::is_playlist_or_channel_url(url) &&
            !core::YouTubeExtractor::extract_video_id(url).has_value();

        if (pure_playlist) {
            core::YouTubeExtractor yt(http_);
            auto pl = yt.extract_playlist(url);
            if (!pl) {
                std::scoped_lock lock(mutex_);
                result->ok = false;
                result->error = pl.error().to_string();
                result->finished = true;
                return;
            }
            std::scoped_lock lock(mutex_);
            result->is_playlist = true;
            result->playlist = std::move(*pl);
            result->ok = true;
            result->finished = true;
            return;
        }

        core::ExtractorRegistry registry(http_);
        auto extracted = registry.extract(url);
        if (!extracted) {
            std::scoped_lock lock(mutex_);
            result->ok = false;
            result->error = extracted.error().to_string();
            result->finished = true;
            return;
        }

        auto thumb = fetch_thumbnail(extracted->thumbnail_url, {});
        {
            std::scoped_lock lock(mutex_);
            result->info = std::move(*extracted);
            result->thumbnail_bytes = std::move(thumb);
            result->ok = true;
            result->finished = true;
        }
    }).detach();

    return req_id;
}

std::optional<InspectionResult> DownloadManager::get_inspection(std::uint64_t req_id) const {
    std::scoped_lock lock(mutex_);
    for (const auto& ins : inspections_) {
        if (ins->request_id == req_id) {
            return *ins;
        }
    }
    return std::nullopt;
}

void DownloadManager::clear_inspection(std::uint64_t req_id) {
    std::scoped_lock lock(mutex_);
    std::erase_if(inspections_, [req_id](const auto& p) { return p->request_id == req_id; });
}

std::optional<std::uint64_t> DownloadManager::find_active_duplicate_locked(std::string_view url) const {
    const auto new_vid = core::YouTubeExtractor::extract_video_id(url);
    for (const auto& j : jobs_) {
        if (j->snap.state == JobState::Completed ||
            j->snap.state == JobState::Failed ||
            j->snap.state == JobState::Cancelled) {
            continue;
        }
        if (j->snap.source_url == url) {
            return j->snap.id;
        }
        if (new_vid.has_value()) {
            const auto existing_vid = core::YouTubeExtractor::extract_video_id(j->snap.source_url);
            if (existing_vid.has_value() && *existing_vid == *new_vid) {
                return j->snap.id;
            }
        }
    }
    return std::nullopt;
}

std::uint64_t DownloadManager::enqueue(const core::MediaInfo& info,
                                       const core::QualityOption& option,
                                       const EnqueueOptions& opts,
                                       std::vector<std::uint8_t> thumbnail_bytes) {
    {
        std::scoped_lock lock(mutex_);
        if (auto dup = find_active_duplicate_locked(info.source_url)) {
            notifications_.push_back(TrayNotificationEvent{
                "VELOX", std::format("Already in queue: {}", info.title), false});
            return *dup;
        }
    }

    auto job = std::make_shared<JobInternal>();
    job->snap.id = next_id_.fetch_add(1);
    job->snap.title = info.title;
    job->snap.author = info.author;
    job->snap.source_url = info.source_url;
    job->snap.extractor_name = info.extractor_name;
    job->snap.duration_seconds = info.duration_seconds;
    job->snap.quality_label = option.label;
    job->snap.is_audio_only = !option.streams.video.has_value();
    job->video_id = info.id;
    job->hls_fallback_url = info.hls_manifest_url;
    job->hls_fallback_ua = info.hls_user_agent;

    const bool audio_transcode =
        (job->snap.is_audio_only && opts.audio_format != core::AudioOutputFormat::Original);
    job->snap.container = audio_transcode
        ? core::audio_format_extension(opts.audio_format)
        : option.container;

    if (job->snap.is_audio_only) {
        job->snap.codec_summary = audio_transcode
            ? core::audio_format_extension(opts.audio_format)
            : option.audio_codec;
    } else {
        job->snap.codec_summary = option.fps > 0
            ? std::format("{} · {} · {}fps", option.video_codec, option.audio_codec, option.fps)
            : std::format("{} · {}", option.video_codec, option.audio_codec);
    }

    job->snap.total_bytes = option.estimated_bytes;
    job->snap.thumbnail_url = derive_thumbnail_url(info.source_url, info.thumbnail_url);
    if (!thumbnail_bytes.empty()) {
        save_cached_thumbnail(thumbnail_cache_key(info.source_url, info.id), thumbnail_bytes);
    }
    job->snap.has_thumbnail = !thumbnail_bytes.empty();
    job->thumbnail_bytes = thumbnail_bytes;
    job->streams = option.streams;
    job->opts = opts;
    job->needs_extraction = false;

    job->metadata.title = info.title;
    job->metadata.artist = info.author;
    job->metadata.comment = info.source_url;
    if (opts.embed_thumbnail) job->metadata.thumbnail_bytes = std::move(thumbnail_bytes);
    if (opts.embed_chapters) job->metadata.chapters = info.chapters;

    const auto id = job->snap.id;
    {
        std::scoped_lock lock(mutex_);
        jobs_.insert(jobs_.begin(), job);
    }

    job->worker = std::make_unique<std::jthread>([this, job]() { run_job(job); });
    save_queue();
    return id;
}

std::uint64_t DownloadManager::quick_download(std::string url,
                                              core::QualityPreference pref,
                                              const EnqueueOptions& opts) {
    {
        std::scoped_lock lock(mutex_);
        if (auto dup = find_active_duplicate_locked(url)) {
            notifications_.push_back(TrayNotificationEvent{
                "VELOX", "URL is already active in the download queue", false});
            return *dup;
        }
    }

    auto job = std::make_shared<JobInternal>();
    job->snap.id = next_id_.fetch_add(1);
    job->snap.title = url;
    job->snap.source_url = std::move(url);
    job->snap.extractor_name = "Analyzing...";
    job->snap.state = JobState::Extracting;
    job->opts = opts;
    job->quick_pref = pref;
    job->needs_extraction = true;

    const auto id = job->snap.id;
    {
        std::scoped_lock lock(mutex_);
        jobs_.insert(jobs_.begin(), job);
    }

    job->worker = std::make_unique<std::jthread>([this, job]() { run_job(job); });
    save_queue();
    return id;
}

void DownloadManager::run_job(std::shared_ptr<JobInternal> job) {
    const auto stop = job->stop_source.get_token();

    {
        std::scoped_lock lock(mutex_);
        job->snap.state = JobState::Queued;
    }

    if (!acquire_download_slot(stop)) {
        std::scoped_lock lock(mutex_);
        job->snap.state = job->pause_requested.load() ? JobState::Paused : JobState::Cancelled;
        return;
    }
    struct SlotGuard {
        DownloadManager* mgr;
        ~SlotGuard() { mgr->release_download_slot(); }
    } slot_guard{this};

    auto set_failed = [&](std::string msg) {
        std::string title;
        const bool paused = job->pause_requested.load();
        {
            std::scoped_lock lock(mutex_);
            if (paused) {
                job->snap.state = JobState::Paused;
                job->snap.error_message.clear();
            } else {
                job->snap.state = stop.stop_requested() ? JobState::Cancelled : JobState::Failed;
                job->snap.error_message = std::move(msg);
            }
            job->snap.speed_bps = 0.0;
            title = job->snap.title;
        }
        save_queue();
        if (!paused && !stop.stop_requested()) {
            push_notification(core::tr(core::StrKey::TrayFailedTitle), title, true);
        }
    };

    // Optional extraction step (for Smart Mode & Playlist items)
    if (job->needs_extraction) {
        core::ExtractorRegistry registry(http_);
        auto extracted = registry.extract(job->snap.source_url, stop);
        if (!extracted) {
            set_failed(extracted.error().to_string());
            return;
        }

        auto sel = extracted->select_streams(job->quick_pref, job->opts.preferred_codec);
        if (!sel) {
            set_failed(sel.error().to_string());
            return;
        }

        // Auto-select subtitle track if user configured a default subtitle language in Settings
        if (!job->opts.subtitle_track.has_value() &&
            !job->opts.auto_subtitle_lang.empty() &&
            !extracted->subtitles.empty()) {
            const core::SubtitleTrack* chosen = nullptr;
            for (const auto& st : extracted->subtitles) {
                if (job->opts.auto_subtitle_lang == "auto" ||
                    st.lang_code.starts_with(job->opts.auto_subtitle_lang)) {
                    chosen = &st;
                    if (!st.is_auto_generated) break;
                }
            }
            if (chosen) {
                job->opts.subtitle_track = *chosen;
            }
        }

        auto thumb = fetch_thumbnail(extracted->thumbnail_url, stop);

        {
            std::scoped_lock lock(mutex_);
            job->snap.title = extracted->title;
            job->snap.author = extracted->author;
            job->snap.extractor_name = extracted->extractor_name;
            job->snap.duration_seconds = extracted->duration_seconds;
            job->snap.is_audio_only = !sel->video.has_value();

            const bool tr = job->snap.is_audio_only &&
                            job->opts.audio_format != core::AudioOutputFormat::Original;
            job->snap.container = tr
                ? core::audio_format_extension(job->opts.audio_format)
                : sel->output_extension;

            if (sel->video) {
                job->snap.quality_label = sel->video->height > 0
                    ? std::format("{}p", sel->video->height)
                    : "Video";
                job->snap.codec_summary = sel->video->fps > 0
                    ? std::format("{} · {}fps", sel->video->video_codec, sel->video->fps)
                    : sel->video->video_codec;
            } else {
                job->snap.quality_label = "Audio";
                job->snap.codec_summary = tr
                    ? core::audio_format_extension(job->opts.audio_format)
                    : (sel->audio ? sel->audio->audio_codec : "Audio");
            }
            job->snap.thumbnail_url = derive_thumbnail_url(
                job->snap.source_url, extracted->thumbnail_url);
            if (!thumb.empty()) {
                save_cached_thumbnail(
                    thumbnail_cache_key(job->snap.source_url, extracted->id), thumb);
                job->thumbnail_bytes = thumb;
                job->thumbnail_taken = false;
                job->snap.has_thumbnail = true;
            }
            job->metadata.title = extracted->title;
            job->metadata.artist = extracted->author;
            job->metadata.comment = extracted->source_url;
            if (job->opts.embed_thumbnail) job->metadata.thumbnail_bytes = std::move(thumb);
            if (job->opts.embed_chapters) job->metadata.chapters = extracted->chapters;
            job->video_id = extracted->id;
            job->hls_fallback_url = extracted->hls_manifest_url;
            job->hls_fallback_ua = extracted->hls_user_agent;
            job->streams = std::move(*sel);
        }
    }

    const bool is_audio_transcode =
        (!job->streams.video.has_value() &&
         job->opts.audio_format != core::AudioOutputFormat::Original);
    const std::string out_ext = is_audio_transcode
        ? core::audio_format_extension(job->opts.audio_format)
        : job->streams.output_extension;

    const std::string base_name = job->opts.custom_filename.empty()
        ? core::format_filename_template(job->opts.filename_template,
                                         job->snap.title,
                                         job->snap.author,
                                         job->snap.quality_label,
                                         job->video_id)
        : core::sanitize_filename(job->opts.custom_filename);

    // Pre-flight free disk space verification (prevents partial corruption on 4K/playlist runs)
    {
        std::error_code sec;
        std::filesystem::create_directories(job->opts.output_dir, sec);
        const auto sp = std::filesystem::space(job->opts.output_dir, sec);
        if (!sec) {
            std::uint64_t est_bytes = 0;
            if (job->streams.video) est_bytes += job->streams.video->content_length;
            if (job->streams.audio) est_bytes += job->streams.audio->content_length;
            const std::uint64_t margin = 64ULL * 1024ULL * 1024ULL;
            const std::uint64_t needed = (est_bytes > 0) ? (est_bytes + margin) : margin;
            if (sp.available < needed) {
                set_failed(std::format(
                    "Insufficient disk space: {:.1f} MB free, {:.1f} MB required",
                    static_cast<double>(sp.available) / (1024.0 * 1024.0),
                    static_cast<double>(needed) / (1024.0 * 1024.0)));
                return;
            }
        }
    }

    std::filesystem::path desired =
        job->opts.output_dir / core::utf8_to_path(std::format("{}.{}", base_name, out_ext));
    if (!job->opts.custom_filename.empty() &&
        core::utf8_to_path(job->opts.custom_filename).has_extension()) {
        desired = job->opts.output_dir / core::utf8_to_path(job->opts.custom_filename);
    }

    auto resolved_opt = core::resolve_output_path(desired, job->opts.collision);
    if (!resolved_opt) {
        std::scoped_lock lock(mutex_);
        job->snap.output_path = desired;
        job->snap.state = JobState::Completed;
        job->snap.progress = 1.0f;
        job->snap.error_message = "Skipped (already exists)";
        return;
    }
    const auto final_path = *resolved_opt;

    {
        std::scoped_lock lock(mutex_);
        job->snap.output_path = final_path;
    }

    // Download optional subtitle track
    std::filesystem::path temp_sub;
    if (job->opts.subtitle_track.has_value()) {
        if (auto sres = http_.get(job->opts.subtitle_track->url, {}, stop);
            sres && sres->status_code == 200 && !sres->body.empty()) {
            temp_sub = final_path.parent_path() / std::format(".velox_{}_sub.vtt", job->snap.id);
            std::ofstream sf(temp_sub, std::ios::binary | std::ios::trunc);
            if (sf) {
                sf.write(sres->body.data(), static_cast<std::streamsize>(sres->body.size()));
                job->metadata.subtitle_path = temp_sub;
                job->metadata.subtitle_lang = job->opts.subtitle_track->lang_code;
            }
        }
    }

    struct SubCleanup {
        std::filesystem::path p;
        ~SubCleanup() { if (!p.empty()) { std::error_code ec; std::filesystem::remove(p, ec); } }
    } sub_guard{temp_sub};

    // Helper: builds a thread-safe HTTP 403 auto-refresh callback for YouTube streams
    const std::string job_source_url = [&]() {
        std::scoped_lock lock(mutex_);
        return job->snap.source_url;
    }();
    const bool is_yt_source = core::YouTubeExtractor::extract_video_id(job_source_url).has_value();
    auto make_yt_refresh_cb = [&](const core::MediaFormat& target_fmt) -> core::StreamRefreshCallback {
        if (!is_yt_source) return {};
        return [this, job_source_url, itag = target_fmt.itag, size = target_fmt.content_length,
                has_v = target_fmt.has_video, has_a = target_fmt.has_audio](
                   std::size_t attempt_idx, std::stop_token st) -> core::Result<core::RefreshedStream> {
            core::YouTubeExtractor yt(http_);
            auto refreshed = yt.refresh_stream_format(
                job_source_url, itag, size, has_v, has_a, attempt_idx, st);
            if (!refreshed) return refreshed.error();
            return core::RefreshedStream{
                std::move(refreshed->url),
                std::move(refreshed->request_headers),
                std::move(refreshed->user_agent_override)
            };
        };
    };

    // Zero-Fail HLS Auto-Fallback helper: if YouTube rejects direct MP4 Range with HTTP 403,
    // transparently switch to the session's hlsManifestUrl (.m3u8) instead of failing!
    auto try_hls_fallback = [&](const core::Error& err) -> bool {
        if (stop.stop_requested() || err.http_status != 403 || job->hls_fallback_url.empty()) {
            return false;
        }
        {
            std::scoped_lock lock(mutex_);
            job->snap.state = JobState::DownloadingVideo;
            job->snap.error_message.clear();
        }
        core::ManifestDownloader mdown(http_);
        core::ManifestDownloadTask mtask;
        mtask.manifest_url = job->hls_fallback_url;
        mtask.kind = core::ManifestKind::HlsM3u8;
        mtask.output_path = final_path;
        mtask.label = "HLS Fallback";
        mtask.user_agent_override = job->hls_fallback_ua;
        mtask.num_threads = std::min<std::size_t>(job->opts.threads, 4);
        mtask.shared_limiter = global_limiter_;

        auto hdl = mdown.download(
            mtask,
            [&](const core::DownloadProgress& p) {
                std::scoped_lock lock(mutex_);
                job->snap.downloaded_bytes = p.downloaded_bytes;
                job->snap.total_bytes = p.total_bytes;
                job->snap.speed_bps = p.speed_bytes_per_sec;
                job->snap.eta_seconds = p.eta_seconds;
                job->snap.progress = (p.total_bytes > 0)
                    ? std::clamp(static_cast<float>(static_cast<double>(p.downloaded_bytes) /
                                                    static_cast<double>(p.total_bytes)), 0.0f, 0.99f)
                    : 0.0f;
            },
            stop);
        return hdl.has_value();
    };

    // Case A: HLS (.m3u8) / DASH (.mpd) Manifest Download
    const auto* primary_fmt = job->streams.video.has_value()
                                  ? &(*job->streams.video)
                                  : &(*job->streams.audio);
    if (primary_fmt->manifest_kind != core::ManifestKind::None) {
        {
            std::scoped_lock lock(mutex_);
            job->snap.state = JobState::DownloadingVideo;
        }
        core::ManifestDownloader mdown(http_);
        core::ManifestDownloadTask mtask;
        mtask.manifest_url = primary_fmt->url;
        mtask.kind = primary_fmt->manifest_kind;
        mtask.output_path = final_path;
        mtask.label = "Stream";
        mtask.headers = primary_fmt->request_headers;
        mtask.user_agent_override = primary_fmt->user_agent_override;
        mtask.num_threads = job->opts.threads;
        mtask.shared_limiter = global_limiter_;

        auto dl = mdown.download(
            mtask,
            [&](const core::DownloadProgress& p) {
                std::scoped_lock lock(mutex_);
                job->snap.downloaded_bytes = p.downloaded_bytes;
                job->snap.total_bytes = p.total_bytes;
                job->snap.speed_bps = p.speed_bytes_per_sec;
                job->snap.eta_seconds = p.eta_seconds;
                job->snap.progress = (p.total_bytes > 0)
                    ? std::clamp(static_cast<float>(static_cast<double>(p.downloaded_bytes) /
                                                    static_cast<double>(p.total_bytes)), 0.0f, 0.99f)
                    : 0.0f;
            },
            stop);
        if (!dl) {
            if (!try_hls_fallback(dl.error())) {
                set_failed(dl.error().to_string());
                return;
            }
            // HLS fallback wrote final_path directly; skip post-muxing
            goto job_completed;
        }
    } else if (!job->streams.needs_muxing) {
        // Case B: Single stream or Audio-only (with optional MP3/FLAC/Opus transcoding + cover art)
        const auto& fmt = *primary_fmt;
        {
            std::scoped_lock lock(mutex_);
            job->snap.state = job->streams.video.has_value()
                                  ? JobState::DownloadingVideo
                                  : JobState::DownloadingAudio;
        }

        const bool needs_post = is_audio_transcode || !job->metadata.thumbnail_bytes.empty() ||
                                !job->metadata.chapters.empty() || !job->metadata.subtitle_path.empty();
        const auto dl_target = needs_post
            ? (final_path.parent_path() / std::format(".velox_{}_src.tmp.{}", job->snap.id, fmt.container))
            : final_path;

        core::SegmentedDownloader downloader(http_);
        core::DownloadTask task;
        task.url = fmt.url;
        task.output_path = dl_target;
        task.label = "Stream";
        task.headers = fmt.request_headers;
        task.user_agent_override = fmt.user_agent_override;
        task.known_size = fmt.content_length;
        task.num_threads = job->opts.threads;
        task.max_concurrent_workers = is_yt_source ? 2 : job->opts.threads;
        task.target_chunk_size = 9ULL * 1024ULL * 1024ULL;
        task.range_request_delay_ms = is_yt_source ? 150 : 0;
        task.on_refresh_url = make_yt_refresh_cb(fmt);
        task.shared_limiter = global_limiter_;
        task.enable_resume = job->opts.enable_resume;

        auto dl = downloader.download(
            task,
            [&](const core::DownloadProgress& p) {
                std::scoped_lock lock(mutex_);
                job->snap.downloaded_bytes = p.downloaded_bytes;
                job->snap.total_bytes = p.total_bytes;
                job->snap.speed_bps = p.speed_bytes_per_sec;
                job->snap.eta_seconds = p.eta_seconds;
                const float frac = (p.total_bytes > 0)
                    ? static_cast<float>(static_cast<double>(p.downloaded_bytes) /
                                         static_cast<double>(p.total_bytes))
                    : 0.0f;
                job->snap.progress = needs_post ? (frac * 0.90f) : frac;
                job->snap.chunks.resize(p.chunks.size());
                for (std::size_t i = 0; i < p.chunks.size(); ++i) {
                    job->snap.chunks[i] = p.chunks[i].state;
                }
            },
            stop);

        if (!dl) {
            if (!try_hls_fallback(dl.error())) {
                set_failed(dl.error().to_string());
                return;
            }
            // HLS fallback wrote final_path directly; skip post-muxing
            goto job_completed;
        }

        if (is_audio_transcode) {
            {
                std::scoped_lock lock(mutex_);
                job->snap.state = JobState::Transcoding;
                job->snap.speed_bps = 0.0;
                job->snap.progress = 0.93f;
            }
            auto tr = core::MediaMuxer::transcode_audio(
                dl_target, final_path, job->opts.audio_format, job->metadata, stop);
            std::error_code ec;
            std::filesystem::remove(dl_target, ec);
            if (!tr) {
                set_failed(tr.error().to_string());
                return;
            }
        } else if (needs_post) {
            {
                std::scoped_lock lock(mutex_);
                job->snap.state = JobState::Muxing;
                job->snap.speed_bps = 0.0;
                job->snap.progress = 0.95f;
            }
            auto rm = core::MediaMuxer::remux_single(dl_target, final_path, job->metadata, stop);
            std::error_code ec;
            if (rm) {
                std::filesystem::remove(dl_target, ec);
            } else {
                std::filesystem::rename(dl_target, final_path, ec);
            }
        }
    } else {
        // Case C: Adaptive Video + Audio streams -> download both with persistent resume + mux
        const auto& vfmt = *job->streams.video;
        const auto& afmt = *job->streams.audio;
        const std::uint64_t est_total = vfmt.content_length + afmt.content_length;

        const auto temp_video = final_path.parent_path() /
            std::format(".velox_{}_v.tmp.{}", job->snap.id, vfmt.container);
        const auto temp_audio = final_path.parent_path() /
            std::format(".velox_{}_a.tmp.{}", job->snap.id, afmt.container);

        core::SegmentedDownloader downloader(http_);

        {
            std::scoped_lock lock(mutex_);
            job->snap.state = JobState::DownloadingVideo;
        }

        core::DownloadTask vtask;
        vtask.url = vfmt.url;
        vtask.output_path = temp_video;
        vtask.label = "Video";
        vtask.headers = vfmt.request_headers;
        vtask.user_agent_override = vfmt.user_agent_override;
        vtask.known_size = vfmt.content_length;
        vtask.num_threads = job->opts.threads;
        vtask.max_concurrent_workers = is_yt_source ? 2 : job->opts.threads;
        vtask.target_chunk_size = 9ULL * 1024ULL * 1024ULL;
        vtask.range_request_delay_ms = is_yt_source ? 150 : 0;
        vtask.on_refresh_url = make_yt_refresh_cb(vfmt);
        vtask.shared_limiter = global_limiter_;
        vtask.enable_resume = true;

        std::uint64_t video_bytes_done = 0;
        auto vdl = downloader.download(
            vtask,
            [&](const core::DownloadProgress& p) {
                video_bytes_done = p.downloaded_bytes;
                std::scoped_lock lock(mutex_);
                job->snap.downloaded_bytes = p.downloaded_bytes;
                job->snap.total_bytes = est_total > 0 ? est_total : p.total_bytes;
                job->snap.speed_bps = p.speed_bytes_per_sec;
                job->snap.eta_seconds = p.eta_seconds;
                const float vfrac = (p.total_bytes > 0)
                    ? static_cast<float>(static_cast<double>(p.downloaded_bytes) /
                                         static_cast<double>(p.total_bytes))
                    : 0.0f;
                job->snap.progress = std::clamp(vfrac * 0.82f, 0.0f, 0.82f);
                job->snap.chunks.resize(p.chunks.size());
                for (std::size_t i = 0; i < p.chunks.size(); ++i) {
                    job->snap.chunks[i] = p.chunks[i].state;
                }
            },
            stop);

        if (!vdl) {
            if (try_hls_fallback(vdl.error())) {
                std::error_code ec;
                std::filesystem::remove(temp_video, ec);
                goto job_completed;
            }
            set_failed(vdl.error().to_string());
            return;
        }

        {
            std::scoped_lock lock(mutex_);
            job->snap.state = JobState::DownloadingAudio;
        }

        core::DownloadTask atask;
        atask.url = afmt.url;
        atask.output_path = temp_audio;
        atask.label = "Audio";
        atask.headers = afmt.request_headers;
        atask.user_agent_override = afmt.user_agent_override;
        atask.known_size = afmt.content_length;
        atask.num_threads = std::min<std::size_t>(job->opts.threads, 2);
        atask.max_concurrent_workers = 2;
        atask.target_chunk_size = 9ULL * 1024ULL * 1024ULL;
        atask.range_request_delay_ms = is_yt_source ? 150 : 0;
        atask.on_refresh_url = make_yt_refresh_cb(afmt);
        atask.shared_limiter = global_limiter_;
        atask.enable_resume = true;

        auto adl = downloader.download(
            atask,
            [&](const core::DownloadProgress& p) {
                std::scoped_lock lock(mutex_);
                job->snap.downloaded_bytes = video_bytes_done + p.downloaded_bytes;
                job->snap.total_bytes = video_bytes_done + p.total_bytes;
                job->snap.speed_bps = p.speed_bytes_per_sec;
                job->snap.eta_seconds = p.eta_seconds;
                const float afrac = (p.total_bytes > 0)
                    ? static_cast<float>(static_cast<double>(p.downloaded_bytes) /
                                         static_cast<double>(p.total_bytes))
                    : 0.0f;
                job->snap.progress = std::clamp(0.82f + afrac * 0.14f, 0.82f, 0.96f);
                job->snap.chunks.resize(p.chunks.size());
                for (std::size_t i = 0; i < p.chunks.size(); ++i) {
                    job->snap.chunks[i] = p.chunks[i].state;
                }
            },
            stop);

        if (!adl) {
            if (try_hls_fallback(adl.error())) {
                std::error_code ec;
                std::filesystem::remove(temp_video, ec);
                std::filesystem::remove(temp_audio, ec);
                goto job_completed;
            }
            set_failed(adl.error().to_string());
            return;
        }

        {
            std::scoped_lock lock(mutex_);
            job->snap.state = JobState::Muxing;
            job->snap.speed_bps = 0.0;
            job->snap.progress = 0.97f;
        }

        auto mux = core::MediaMuxer::mux(temp_video, temp_audio, final_path, job->metadata, stop);
        std::error_code ec;
        std::filesystem::remove(temp_video, ec);
        std::filesystem::remove(temp_audio, ec);
        if (!mux) {
            set_failed(mux.error().to_string());
            return;
        }
    }

job_completed:
    std::string done_title;
    {
        std::scoped_lock lock(mutex_);
        job->snap.state = JobState::Completed;
        job->snap.progress = 1.0f;
        job->snap.speed_bps = 0.0;
        job->snap.eta_seconds = 0.0;
        std::error_code ec;
        if (auto sz = std::filesystem::file_size(final_path, ec); !ec) {
            job->snap.downloaded_bytes = sz;
            job->snap.total_bytes = sz;
            pending_completed_bytes_ += sz;
        }
        ++pending_completed_count_;
        done_title = job->snap.title;
    }

    push_notification(core::tr(core::StrKey::TrayCompleteTitle), done_title, false);
    save_queue();
}

void DownloadManager::pause_job(std::uint64_t job_id) {
    std::scoped_lock lock(mutex_);
    for (auto& j : jobs_) {
        if (j->snap.id == job_id) {
            j->pause_requested.store(true);
            j->stop_source.request_stop();
            break;
        }
    }
}

void DownloadManager::resume_job(std::uint64_t job_id) {
    std::shared_ptr<JobInternal> target;
    {
        std::scoped_lock lock(mutex_);
        for (auto& j : jobs_) {
            if (j->snap.id == job_id &&
                (j->snap.state == JobState::Paused ||
                 j->snap.state == JobState::Failed ||
                 j->snap.state == JobState::Cancelled)) {
                target = j;
                break;
            }
        }
    }
    if (!target) return;
    if (target->worker && target->worker->joinable()) {
        target->worker->join();
    }
    {
        std::scoped_lock lock(mutex_);
        const bool was_failed_or_cancelled =
            (target->snap.state == JobState::Failed || target->snap.state == JobState::Cancelled);
        target->pause_requested.store(false);
        target->stop_source = std::stop_source{};
        target->snap.error_message.clear();
        // Always re-extract fresh InnerTube stream URLs when retrying a failed/cancelled job
        if (was_failed_or_cancelled ||
            (!target->streams.video.has_value() && !target->streams.audio.has_value())) {
            target->needs_extraction = true;
        }
        target->snap.state = target->needs_extraction ? JobState::Extracting : JobState::Queued;
    }
    target->worker = std::make_unique<std::jthread>([this, target]() { run_job(target); });
}

void DownloadManager::pause_all() {
    std::scoped_lock lock(mutex_);
    for (auto& j : jobs_) {
        if (j->snap.state == JobState::Queued || j->snap.state == JobState::Extracting ||
            j->snap.state == JobState::DownloadingVideo || j->snap.state == JobState::DownloadingAudio ||
            j->snap.state == JobState::Muxing || j->snap.state == JobState::Transcoding) {
            j->pause_requested.store(true);
            j->stop_source.request_stop();
        }
    }
}

void DownloadManager::resume_all() {
    std::vector<std::uint64_t> ids;
    {
        std::scoped_lock lock(mutex_);
        for (const auto& j : jobs_) {
            if (j->snap.state == JobState::Paused) {
                ids.push_back(j->snap.id);
            }
        }
    }
    for (auto id : ids) {
        resume_job(id);
    }
}

DownloadManager::CompletedDelta DownloadManager::poll_completed_delta() {
    std::scoped_lock lock(mutex_);
    CompletedDelta d{pending_completed_count_, pending_completed_bytes_};
    pending_completed_count_ = 0;
    pending_completed_bytes_ = 0;
    return d;
}

void DownloadManager::cancel_job(std::uint64_t job_id) {
    std::scoped_lock lock(mutex_);
    for (auto& j : jobs_) {
        if (j->snap.id == job_id) {
            j->pause_requested.store(false);
            j->stop_source.request_stop();
            break;
        }
    }
}

void DownloadManager::remove_job(std::uint64_t job_id) {
    std::shared_ptr<JobInternal> target;
    {
        std::scoped_lock lock(mutex_);
        for (auto it = jobs_.begin(); it != jobs_.end(); ++it) {
            if ((*it)->snap.id == job_id) {
                target = *it;
                jobs_.erase(it);
                break;
            }
        }
    }
    if (target) {
        target->stop_source.request_stop();
        if (target->worker && target->worker->joinable()) {
            target->worker->join();
        }
        // Clean up any orphan .velox_<id>_* temp/checkpoint files for removed incomplete jobs
        if (target->snap.state != JobState::Completed) {
            std::error_code ec;
            const auto dir = target->snap.output_path.has_parent_path()
                ? target->snap.output_path.parent_path()
                : target->opts.output_dir;
            const std::string prefix = std::format(".velox_{}_", target->snap.id);
            if (!dir.empty() && std::filesystem::exists(dir, ec)) {
                for (const auto& entry : std::filesystem::directory_iterator(dir, ec)) {
                    const auto u8 = entry.path().filename().u8string();
                    const std::string fname(reinterpret_cast<const char*>(u8.data()), u8.size());
                    if (fname.starts_with(prefix)) {
                        std::filesystem::remove(entry.path(), ec);
                    }
                }
            }
            if (!target->snap.output_path.empty()) {
                auto p1 = target->snap.output_path; p1 += ".velox.part";
                auto p2 = target->snap.output_path; p2 += ".velox.meta";
                std::filesystem::remove(p1, ec);
                std::filesystem::remove(p2, ec);
            }
        }
    }
    save_queue();
}

void DownloadManager::clear_completed() {
    std::vector<std::shared_ptr<JobInternal>> removed;
    {
        std::scoped_lock lock(mutex_);
        std::erase_if(jobs_, [&removed](const auto& j) {
            if (j->snap.state == JobState::Completed ||
                j->snap.state == JobState::Failed ||
                j->snap.state == JobState::Cancelled) {
                removed.push_back(j);
                return true;
            }
            return false;
        });
    }
    for (auto& j : removed) {
        if (j->worker && j->worker->joinable()) {
            j->worker->join();
        }
        if (j->snap.state != JobState::Completed) {
            std::error_code ec;
            const auto dir = j->snap.output_path.has_parent_path()
                ? j->snap.output_path.parent_path()
                : j->opts.output_dir;
            const std::string prefix = std::format(".velox_{}_", j->snap.id);
            if (!dir.empty() && std::filesystem::exists(dir, ec)) {
                for (const auto& entry : std::filesystem::directory_iterator(dir, ec)) {
                    const auto u8 = entry.path().filename().u8string();
                    const std::string fname(reinterpret_cast<const char*>(u8.data()), u8.size());
                    if (fname.starts_with(prefix)) {
                        std::filesystem::remove(entry.path(), ec);
                    }
                }
            }
        }
    }
    save_queue();
}

std::vector<DownloadJobSnapshot> DownloadManager::snapshots() const {
    std::scoped_lock lock(mutex_);
    std::vector<DownloadJobSnapshot> out;
    out.reserve(jobs_.size());
    for (const auto& j : jobs_) {
        out.push_back(j->snap);
    }
    return out;
}

std::vector<std::uint8_t> DownloadManager::take_thumbnail_bytes(std::uint64_t job_id) {
    std::scoped_lock lock(mutex_);
    for (auto& j : jobs_) {
        if (j->snap.id == job_id && !j->thumbnail_taken && !j->thumbnail_bytes.empty()) {
            j->thumbnail_taken = true;
            return std::move(j->thumbnail_bytes);
        }
    }
    return {};
}

DownloadManager::Telemetry DownloadManager::telemetry() const {
    std::scoped_lock lock(mutex_);
    Telemetry t;
    t.speed_mbps_history = speed_history_;
    t.current_mbps = speed_history_.back();
    t.peak_mbps = peak_mbps_;
    for (const auto& j : jobs_) {
        if (j->snap.state == JobState::DownloadingVideo ||
            j->snap.state == JobState::DownloadingAudio ||
            j->snap.state == JobState::Extracting ||
            j->snap.state == JobState::Muxing ||
            j->snap.state == JobState::Transcoding) {
            ++t.active_count;
        } else if (j->snap.state == JobState::Completed) {
            ++t.completed_count;
        }
    }
    return t;
}

} // namespace media::gui
