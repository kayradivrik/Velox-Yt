#pragma once

#include "core/extractor.hpp"
#include "core/http_client.hpp"

#include <mutex>
#include <optional>
#include <string>
#include <string_view>

namespace media::core {

enum class SocialPlatform {
    Unknown = 0,
    SoundCloud,
    Bandcamp,
    TwitterX,
    Reddit,
    TikTok
};

class SocialMediaExtractor final : public IExtractor {
public:
    explicit SocialMediaExtractor(const HttpClient& http);

    [[nodiscard]] std::string_view name() const noexcept override { return "SocialMedia"; }
    [[nodiscard]] bool can_handle(std::string_view url) const noexcept override;
    [[nodiscard]] Result<MediaInfo> extract(std::string_view url,
                                            std::stop_token stop = {}) override;

    [[nodiscard]] static SocialPlatform detect_platform(std::string_view url) noexcept;
    [[nodiscard]] static std::string html_unescape(std::string_view raw);

    // Pure parsers directly covered by Catch2 unit tests
    [[nodiscard]] static std::optional<MediaInfo> parse_bandcamp_html(std::string_view html,
                                                                      std::string_view source_url);
    [[nodiscard]] static std::optional<MediaInfo> parse_twitter_fx_json(std::string_view json_text,
                                                                        std::string_view source_url);
    [[nodiscard]] static std::optional<MediaInfo> parse_reddit_json(std::string_view json_text,
                                                                    std::string_view source_url,
                                                                    std::string_view resolved_audio_url = {});

private:
    const HttpClient& http_;
    mutable std::mutex sc_mutex_;
    mutable std::string cached_sc_client_id_;

    Result<MediaInfo> extract_soundcloud(std::string_view url, std::stop_token stop);
    Result<MediaInfo> extract_bandcamp(std::string_view url, std::stop_token stop);
    Result<MediaInfo> extract_twitter_x(std::string_view url, std::stop_token stop);
    Result<MediaInfo> extract_reddit(std::string_view url, std::stop_token stop);
    Result<MediaInfo> extract_tiktok(std::string_view url, std::stop_token stop);
    std::string resolve_soundcloud_client_id(std::string_view html, std::stop_token stop) const;
};

} // namespace media::core
