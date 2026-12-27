#pragma once

#include "core/http_client.hpp"
#include "core/result.hpp"

#include <cstdint>
#include <stop_token>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace media::core {

struct SearchTrack {
    std::string video_id;
    std::string title;
    std::string artist;
    std::string duration_text;
    std::uint64_t duration_seconds{0};
    std::string thumbnail_url;
    std::string view_count_text;
};

struct ArtistRelease {
    std::string playlist_id;
    std::string title;
    std::string subtitle;
    std::string thumbnail_url;
};

struct RelatedArtist {
    std::string name;
    std::string thumbnail_url;
};

struct ArtistProfile {
    std::string artist_name;
    std::string hero_image_url;
    std::vector<SearchTrack> top_tracks;
    std::vector<ArtistRelease> releases;
    std::vector<RelatedArtist> similar_artists;
};

struct LyricLine {
    std::uint64_t time_ms{0};
    std::string text;
};

struct LyricsData {
    bool instrumental{false};
    std::vector<LyricLine> synced_lines;
    std::string plain_lyrics;

    [[nodiscard]] bool has_synced() const noexcept { return !synced_lines.empty(); }
    [[nodiscard]] bool has_any() const noexcept { return !synced_lines.empty() || !plain_lyrics.empty() || instrumental; }
};

struct SponsorSegment {
    std::string category;
    std::uint64_t start_ms{0};
    std::uint64_t end_ms{0};
};

// Pure metadata & music/video classifier utilities (exact parity with Android v4.2.0)
[[nodiscard]] std::string clean_artist_name(std::string_view raw_artist);
[[nodiscard]] std::pair<std::string, std::string> clean_display_metadata(std::string_view raw_title,
                                                                         std::string_view raw_artist);
[[nodiscard]] bool is_likely_music_track(std::string_view title,
                                         std::string_view artist,
                                         std::uint64_t duration_seconds);
[[nodiscard]] std::uint64_t parse_duration_text_seconds(std::string_view text);

// Live YouTube InnerTube Music Search, Radio, Artist Profile, Synced Lyrics & SponsorBlock
[[nodiscard]] Result<std::vector<SearchTrack>> search_youtube(const HttpClient& http,
                                                              std::string_view query,
                                                              std::string_view lang = "tr",
                                                              std::stop_token stop = {});

[[nodiscard]] Result<std::vector<SearchTrack>> fetch_related_tracks(const HttpClient& http,
                                                                    std::string_view video_id,
                                                                    std::string_view fallback_artist = {},
                                                                    bool music_only = true,
                                                                    std::stop_token stop = {});

[[nodiscard]] std::vector<RelatedArtist> extract_related_artists(std::string_view self_artist,
                                                                 const std::vector<SearchTrack>& tracks,
                                                                 std::size_t max_count = 8);

[[nodiscard]] Result<ArtistProfile> fetch_artist_profile(const HttpClient& http,
                                                         std::string_view artist_name,
                                                         std::string_view lang = "tr",
                                                         std::stop_token stop = {});

[[nodiscard]] std::vector<LyricLine> parse_lrc_text(std::string_view lrc);
[[nodiscard]] int active_lyric_index(const std::vector<LyricLine>& lines, std::uint64_t pos_ms);
[[nodiscard]] Result<LyricsData> fetch_synced_lyrics(const HttpClient& http,
                                                     std::string_view raw_title,
                                                     std::string_view raw_artist,
                                                     std::uint64_t duration_seconds = 0,
                                                     std::stop_token stop = {});

[[nodiscard]] std::vector<SponsorSegment> parse_sponsor_segments_json(std::string_view json_text);
[[nodiscard]] std::vector<SponsorSegment> fetch_sponsor_segments(const HttpClient& http,
                                                                 std::string_view video_id,
                                                                 std::stop_token stop = {});

// Spotify / .m3u / Plain Text Bulk Playlist Importer
[[nodiscard]] std::vector<std::string> parse_bulk_playlist_text(std::string_view raw_text,
                                                                std::size_t max_count = 60);

} // namespace media::core
