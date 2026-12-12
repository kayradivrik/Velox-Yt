#pragma once

#include "core/decipher.hpp"
#include "core/http_client.hpp"
#include "core/result.hpp"
#include "core/stream_manifest.hpp"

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

enum class QualityPreference {
    P1080,     // Default & recommended: best video up to 1080p
    Best,      // Maximum available quality (4K / 1440p / 1080p / etc.)
    P2160,
    P1440,
    P720,
    P480,
    P360,
    AudioOnly
};

struct SubtitleTrack {
    std::string lang_code;
    std::string name;
    std::string url;
    bool is_auto_generated{false};
};

struct ChapterMark {
    std::string title;
    std::uint64_t start_ms{0};
    std::uint64_t end_ms{0};
};

struct PlaylistEntry {
    std::string video_id;
    std::string title;
    std::string url;
};

struct PlaylistInfo {
    std::string id;
    std::string title;
    std::string author;
    std::vector<PlaylistEntry> entries;
};

struct MediaFormat {
    int itag{0};
    std::string url;
    std::string mime_type;
    std::string container;    // mp4, webm, m4a, mkv, mp3
    std::string video_codec;
    std::string audio_codec;
    std::string quality_label;
    int width{0};
    int height{0};
    int fps{0};
    std::uint64_t bitrate{0};
    std::uint64_t content_length{0};
    bool has_video{false};
    bool has_audio{false};
    ManifestKind manifest_kind{ManifestKind::None};
    std::map<std::string, std::string> request_headers;
    std::optional<std::string> user_agent_override;
};

struct SelectedStreams {
    std::optional<MediaFormat> video;
    std::optional<MediaFormat> audio;
    bool needs_muxing{false};
    std::string output_extension{"mp4"};
};

struct QualityOption {
    std::string label;        // e.g. "2160p 4K", "1080p", "720p", "Audio Only"
    std::string badge;        // e.g. "RECOMMENDED", "4K UHD", "AUDIO"
    std::string container;    // "mp4", "webm", "mkv", "m4a"
    std::string video_codec;  // "H.264", "VP9", "AV1"
    std::string audio_codec;  // "AAC", "Opus"
    int width{0};
    int height{0};
    int fps{0};
    std::uint64_t estimated_bytes{0};
    SelectedStreams streams;
};

struct MediaInfo {
    std::string id;
    std::string title;
    std::string author;
    std::string description;
    std::string thumbnail_url;
    std::string source_url;
    std::string extractor_name;
    std::uint64_t duration_seconds{0};
    std::string hls_manifest_url;
    std::optional<std::string> hls_user_agent;
    std::vector<MediaFormat> formats;
    std::vector<SubtitleTrack> subtitles;
    std::vector<ChapterMark> chapters;

    [[nodiscard]] Result<SelectedStreams> select_streams(
        QualityPreference pref,
        std::string_view preferred_codec = "auto") const;
    [[nodiscard]] std::vector<QualityOption> build_quality_options(
        bool audio_only = false,
        std::string_view container_filter = "auto",
        std::string_view codec_filter = "auto") const;
};

class IExtractor {
public:
    virtual ~IExtractor() = default;

    [[nodiscard]] virtual std::string_view name() const noexcept = 0;
    [[nodiscard]] virtual bool can_handle(std::string_view url) const noexcept = 0;
    [[nodiscard]] virtual Result<MediaInfo> extract(std::string_view url,
                                                    std::stop_token stop = {}) = 0;
};

struct YouTubeClientProfile {
    std::string client_name;
    std::string client_version;
    std::string client_id;
    std::string user_agent;
    std::string device_make;
    std::string device_model;
    std::string os_name;
    std::string os_version;
    int android_sdk_version{0};
};

class YouTubeExtractor final : public IExtractor {
public:
    explicit YouTubeExtractor(const HttpClient& http);

    [[nodiscard]] std::string_view name() const noexcept override { return "YouTube"; }
    [[nodiscard]] bool can_handle(std::string_view url) const noexcept override;
    [[nodiscard]] Result<MediaInfo> extract(std::string_view url,
                                            std::stop_token stop = {}) override;

    [[nodiscard]] static std::optional<std::string> extract_video_id(std::string_view url);
    [[nodiscard]] static std::optional<std::string> extract_playlist_id(std::string_view url);
    [[nodiscard]] static bool is_playlist_or_channel_url(std::string_view url);
    [[nodiscard]] Result<PlaylistInfo> extract_playlist(std::string_view url,
                                                        std::stop_token stop = {});

    // Self-healing evergreen client profile management (remote clients.json + 24h cache + live ytcfg discovery)
    [[nodiscard]] static std::vector<YouTubeClientProfile> builtin_client_profiles();
    [[nodiscard]] static std::vector<YouTubeClientProfile> parse_client_profiles_json(std::string_view json_text);
    [[nodiscard]] static std::optional<std::string> extract_live_client_version(std::string_view html);
    [[nodiscard]] static std::filesystem::path default_profiles_cache_path();
    [[nodiscard]] static Result<std::size_t> force_refresh_client_profiles(
        const HttpClient& http,
        std::stop_token stop = {});

    // Obtain a fresh stream URL for an existing download after HTTP 403/410,
    // preferring exact itag / content_length match so byte-offset resume stays byte-accurate.
    [[nodiscard]] Result<MediaFormat> refresh_stream_format(std::string_view source_url,
                                                            int target_itag,
                                                            std::uint64_t expected_size,
                                                            bool want_video,
                                                            bool want_audio,
                                                            std::size_t attempt_index,
                                                            std::stop_token stop = {});

private:
    const HttpClient& http_;
    SignatureDecipherer decipherer_;
    std::string cached_player_url_;
    std::string cached_visitor_data_;

    std::vector<YouTubeClientProfile> active_client_profiles(bool force_remote_refresh, std::stop_token stop);
    std::string active_web_browse_version(std::stop_token stop);
    std::string fetch_visitor_data(std::stop_token stop);
    Result<void> ensure_player_loaded(std::string_view player_url, std::stop_token stop);
    Result<MediaInfo> try_innertube_profile(std::string_view video_id,
                                            const YouTubeClientProfile& profile,
                                            std::string_view visitor_data,
                                            std::stop_token stop);
    Result<MediaInfo> try_live_tv_discovery(std::string_view video_id,
                                            std::string_view visitor_data,
                                            std::stop_token stop);
    Result<MediaInfo> try_watch_page(std::string_view video_id, std::stop_token stop);
    Result<MediaInfo> parse_player_response(const std::string& json_text,
                                            std::string_view video_id,
                                            std::optional<std::string> stream_ua,
                                            std::stop_token stop);
};

class GenericWebExtractor final : public IExtractor {
public:
    explicit GenericWebExtractor(const HttpClient& http);

    [[nodiscard]] std::string_view name() const noexcept override { return "GenericWeb"; }
    [[nodiscard]] bool can_handle(std::string_view url) const noexcept override;
    [[nodiscard]] Result<MediaInfo> extract(std::string_view url,
                                            std::stop_token stop = {}) override;

private:
    const HttpClient& http_;
};

class ExtractorRegistry {
public:
    explicit ExtractorRegistry(const HttpClient& http);

    [[nodiscard]] Result<MediaInfo> extract(std::string_view url,
                                            std::stop_token stop = {}) const;

private:
    std::vector<std::unique_ptr<IExtractor>> extractors_;
};

[[nodiscard]] std::optional<QualityPreference> parse_quality_preference(std::string_view s);
[[nodiscard]] std::vector<std::size_t> parse_playlist_items(std::string_view spec, std::size_t total_count);
[[nodiscard]] std::vector<ChapterMark> parse_chapters_from_description(std::string_view description,
                                                                       std::uint64_t duration_seconds);
[[nodiscard]] std::string sanitize_filename(std::string_view raw);
[[nodiscard]] std::string format_filename_template(std::string_view tmpl,
                                                   std::string_view title,
                                                   std::string_view channel,
                                                   std::string_view resolution,
                                                   std::string_view video_id);
[[nodiscard]] std::filesystem::path utf8_to_path(std::string_view utf8);
[[nodiscard]] std::string path_to_utf8(const std::filesystem::path& p);

} // namespace media::core
