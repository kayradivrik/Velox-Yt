#pragma once

#include "core/downloader.hpp"
#include "core/extractor.hpp"
#include "core/http_client.hpp"
#include "core/muxer.hpp"
#include "core/stream_manifest.hpp"

#include <array>
#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <filesystem>
#include <memory>
#include <mutex>
#include <optional>
#include <stop_token>
#include <string>
#include <thread>
#include <vector>

namespace media::gui {

enum class JobState : std::uint8_t {
    Queued,
    Extracting,
    DownloadingVideo,
    DownloadingAudio,
    Muxing,
    Transcoding,
    Paused,
    Completed,
    Failed,
    Cancelled
};

struct InspectionResult {
    std::uint64_t request_id{0};
    std::string url;
    bool finished{false};
    bool ok{false};
    bool is_playlist{false};
    std::string error;
    core::MediaInfo info;
    core::PlaylistInfo playlist;
    std::vector<std::uint8_t> thumbnail_bytes;
};

struct EnqueueOptions {
    std::filesystem::path output_dir;
    std::string custom_filename;
    std::string filename_template{"{title}"};
    std::string preferred_codec{"auto"};
    std::string auto_subtitle_lang;
    std::size_t threads{8};
    core::AudioOutputFormat audio_format{core::AudioOutputFormat::Original};
    core::FileCollisionPolicy collision{core::FileCollisionPolicy::AutoRename};
    bool embed_thumbnail{true};
    bool embed_chapters{true};
    bool enable_resume{true};
    std::optional<core::SubtitleTrack> subtitle_track;
};

struct DownloadJobSnapshot {
    std::uint64_t id{0};
    std::string title;
    std::string author;
    std::string source_url;
    std::string extractor_name;
    std::uint64_t duration_seconds{0};

    std::string quality_label;
    std::string codec_summary;
    std::string container;
    bool is_audio_only{false};
    std::string thumbnail_url;

    JobState state{JobState::Queued};
    float progress{0.0f};
    std::uint64_t downloaded_bytes{0};
    std::uint64_t total_bytes{0};
    double speed_bps{0.0};
    double eta_seconds{0.0};
    std::vector<core::ChunkState> chunks;

    std::filesystem::path output_path;
    std::string error_message;
    bool has_thumbnail{false};
};

struct TrayNotificationEvent {
    std::string title;
    std::string body;
    bool is_error{false};
};

class DownloadManager {
public:
    explicit DownloadManager(core::HttpConfig http_cfg = {});
    ~DownloadManager();

    DownloadManager(const DownloadManager&) = delete;
    DownloadManager& operator=(const DownloadManager&) = delete;

    // Global bandwidth cap (0 = unlimited), concurrency limit, proxy & Netscape cookie file applied live
    void set_rate_limit(std::uint64_t bytes_per_sec);
    [[nodiscard]] std::uint64_t rate_limit() const noexcept;
    void set_max_concurrent(std::size_t max_concurrent);
    [[nodiscard]] std::size_t max_concurrent() const noexcept;
    void set_proxy_url(std::string proxy);
    void set_cookie_file(const std::filesystem::path& cookie_file);
    [[nodiscard]] std::filesystem::path cookie_file() const;
    [[nodiscard]] bool has_active_work() const;

    // Persistent queue save/restore (%APPDATA%\VELOX\queue.json) & disk thumbnail cache
    [[nodiscard]] static std::filesystem::path default_queue_path();
    [[nodiscard]] static std::filesystem::path default_thumb_cache_dir();
    void load_queue(const std::filesystem::path& path = {});
    void save_queue(const std::filesystem::path& path = {}) const;

    // Async URL inspection (automatically handles single videos, HLS/DASH, and YouTube Playlists/Channels)
    std::uint64_t start_inspection(std::string url);
    [[nodiscard]] std::optional<InspectionResult> get_inspection(std::uint64_t req_id) const;
    void clear_inspection(std::uint64_t req_id);

    // Enqueue from inspected MediaInfo + selected QualityOption
    std::uint64_t enqueue(const core::MediaInfo& info,
                          const core::QualityOption& option,
                          const EnqueueOptions& opts,
                          std::vector<std::uint8_t> thumbnail_bytes);

    // 1-click Smart Mode or Playlist entry download directly from URL
    std::uint64_t quick_download(std::string url,
                                 core::QualityPreference pref,
                                 const EnqueueOptions& opts);

    void pause_job(std::uint64_t job_id);
    void resume_job(std::uint64_t job_id);
    void pause_all();
    void resume_all();
    void cancel_job(std::uint64_t job_id);
    void remove_job(std::uint64_t job_id);
    void clear_completed();

    struct CompletedDelta {
        std::uint64_t count{0};
        std::uint64_t bytes{0};
    };
    [[nodiscard]] CompletedDelta poll_completed_delta();

    [[nodiscard]] std::vector<DownloadJobSnapshot> snapshots() const;
    [[nodiscard]] std::vector<std::uint8_t> take_thumbnail_bytes(std::uint64_t job_id);

    struct Telemetry {
        std::array<float, 120> speed_mbps_history{};
        double current_mbps{0.0};
        double peak_mbps{0.0};
        std::size_t active_count{0};
        std::size_t completed_count{0};
    };
    [[nodiscard]] Telemetry telemetry() const;

    [[nodiscard]] std::vector<TrayNotificationEvent> poll_notifications();

private:
    struct JobInternal {
        DownloadJobSnapshot snap;
        core::SelectedStreams streams;
        core::MuxMetadata metadata;
        EnqueueOptions opts;
        core::QualityPreference quick_pref{core::QualityPreference::P1080};
        bool needs_extraction{false};
        std::string video_id;
        std::string hls_fallback_url;
        std::optional<std::string> hls_fallback_ua;
        std::vector<std::uint8_t> thumbnail_bytes;
        bool thumbnail_taken{false};
        std::stop_source stop_source;
        std::atomic<bool> pause_requested{false};
        std::unique_ptr<std::jthread> worker;
    };

    core::HttpClient http_;
    std::filesystem::path cookie_file_;
    std::filesystem::path queue_path_;
    std::shared_ptr<core::TokenBucketLimiter> global_limiter_;
    mutable std::mutex mutex_;
    std::vector<std::shared_ptr<JobInternal>> jobs_;
    std::vector<std::shared_ptr<InspectionResult>> inspections_;
    std::vector<TrayNotificationEvent> notifications_;
    std::uint64_t pending_completed_count_{0};
    std::uint64_t pending_completed_bytes_{0};
    std::atomic<std::uint64_t> next_id_{1};

    std::array<float, 120> speed_history_{};
    double peak_mbps_{0.0};
    std::jthread telemetry_thread_;
    std::jthread thumb_hydrator_thread_;

    mutable std::mutex slot_mutex_;
    std::condition_variable slot_cv_;
    std::size_t max_concurrent_{3};
    std::size_t active_slots_{0};
    bool shutting_down_{false};

    bool acquire_download_slot(std::stop_token stop);
    void release_download_slot();
    [[nodiscard]] std::optional<std::uint64_t> find_active_duplicate_locked(std::string_view url) const;

    void run_job(std::shared_ptr<JobInternal> job);
    std::vector<std::uint8_t> fetch_thumbnail(std::string_view url, std::stop_token stop) const;
    [[nodiscard]] static std::string thumbnail_cache_key(std::string_view source_url, std::string_view video_id);
    [[nodiscard]] static std::string derive_thumbnail_url(std::string_view source_url, std::string_view existing_url);
    void save_cached_thumbnail(std::string_view key, const std::vector<std::uint8_t>& bytes) const;
    [[nodiscard]] std::vector<std::uint8_t> load_cached_thumbnail(std::string_view key) const;
    void hydrate_missing_thumbnails_async();
    void push_notification(std::string title, std::string body, bool is_error = false);
};

} // namespace media::gui
