#include "core/music_services.hpp"

#include <nlohmann/json.hpp>

#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <regex>
#include <set>
#include <sstream>

namespace media::core {

namespace {

constexpr const char* kWebUa =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
constexpr const char* kWebClientVer = "2.20250925.01.00";

std::string trim_copy(std::string_view sv) {
    std::size_t a = 0;
    while (a < sv.size() && std::isspace(static_cast<unsigned char>(sv[a]))) ++a;
    std::size_t b = sv.size();
    while (b > a && std::isspace(static_cast<unsigned char>(sv[b - 1]))) --b;
    return std::string(sv.substr(a, b - a));
}

std::string lower_ascii(std::string_view sv) {
    std::string out(sv);
    std::transform(out.begin(), out.end(), out.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return out;
}

std::string extract_text_node(const nlohmann::json& node) {
    if (node.is_string()) return node.get<std::string>();
    if (!node.is_object()) return {};
    if (node.contains("simpleText") && node["simpleText"].is_string()) {
        return node["simpleText"].get<std::string>();
    }
    if (node.contains("runs") && node["runs"].is_array()) {
        std::string acc;
        for (const auto& r : node["runs"]) {
            if (r.is_object() && r.contains("text") && r["text"].is_string()) {
                acc += r["text"].get<std::string>();
            }
        }
        return acc;
    }
    return {};
}

std::vector<std::string> split_csv_row(std::string_view row) {
    std::vector<std::string> out;
    std::string cur;
    bool in_quotes = false;
    for (char ch : row) {
        if (ch == '"') in_quotes = !in_quotes;
        else if (ch == ',' && !in_quotes) {
            out.push_back(cur);
            cur.clear();
        } else {
            cur.push_back(ch);
        }
    }
    out.push_back(cur);
    return out;
}

std::string clean_import_line(std::string_view raw) {
    std::string s = trim_copy(raw);
    if (s.starts_with("http://") || s.starts_with("https://")) return {};
    static const std::regex lead_re(R"(^(?:\d{1,3}[\.\)\-\s]+|[-\*]\s+))");
    s = std::regex_replace(s, lead_re, "");
    // Also strip UTF-8 bullet "• "
    if (s.starts_with("\xE2\x80\xA2 ")) s.erase(0, 4);
    static const std::regex trail_ts_re(R"(\s+\d{1,2}:\d{2}$)");
    s = std::regex_replace(s, trail_ts_re, "");
    static const std::regex ws_re(R"(\s+)");
    s = std::regex_replace(s, ws_re, " ");
    s = trim_copy(s);
    if (s.size() > 110) s.resize(110);
    return (s.size() >= 2) ? s : std::string{};
}

} // namespace

std::uint64_t parse_duration_text_seconds(std::string_view text) {
    std::string s = trim_copy(text);
    if (s.empty()) return 0;
    std::vector<std::uint64_t> parts;
    std::size_t pos = 0;
    while (pos <= s.size()) {
        auto colon = s.find(':', pos);
        std::string_view tok = (colon == std::string::npos) ? std::string_view(s).substr(pos)
                                                            : std::string_view(s).substr(pos, colon - pos);
        try {
            parts.push_back(std::stoull(std::string(tok)));
        } catch (...) {
            return 0;
        }
        if (colon == std::string::npos) break;
        pos = colon + 1;
    }
    if (parts.size() == 2) return parts[0] * 60ULL + parts[1];
    if (parts.size() == 3) return parts[0] * 3600ULL + parts[1] * 60ULL + parts[2];
    return 0;
}

std::string clean_artist_name(std::string_view raw_artist) {
    std::string a = trim_copy(raw_artist);
    static const std::regex topic_re(R"(\s*-\s*Topic$)", std::regex::icase);
    a = std::regex_replace(a, topic_re, "");
    static const std::regex vevo_re(R"(VEVO$)", std::regex::icase);
    if (std::regex_search(a, vevo_re) && a.size() > 4) {
        a = std::regex_replace(a, vevo_re, "");
        // Split CamelCase like AmyWinehouse -> Amy Winehouse
        std::string spaced;
        for (std::size_t i = 0; i < a.size(); ++i) {
            if (i > 0 && std::isupper(static_cast<unsigned char>(a[i])) &&
                std::islower(static_cast<unsigned char>(a[i - 1]))) {
                spaced.push_back(' ');
            }
            spaced.push_back(a[i]);
        }
        a = spaced;
    }
    static const std::regex official_re(R"(\s+(?:Official|Music|Channel)$)", std::regex::icase);
    a = std::regex_replace(a, official_re, "");
    return trim_copy(a);
}

std::pair<std::string, std::string> clean_display_metadata(std::string_view raw_title,
                                                           std::string_view raw_artist) {
    std::string artist = clean_artist_name(raw_artist);
    std::string title = trim_copy(raw_title);

    static const std::regex noise_re(
        R"(\s*[\(\[](?:official\s*(?:music\s*)?(?:video|audio|lyric\s*video|visualizer)|lyrics?|hd|4k|hq|remastered(?:\s*\d{4})?|audio|video\s*clip|klip|feat\.?[^)\]]*|ft\.?[^)\]]*)[\)\]])",
        std::regex::icase);
    title = std::regex_replace(title, noise_re, "");
    title = trim_copy(title);

    // Split "Artist - Track" cleanly when separator exists
    auto dash = title.find(" - ");
    if (dash != std::string::npos && dash > 1 && dash + 3 < title.size()) {
        std::string left = trim_copy(std::string_view(title).substr(0, dash));
        std::string right = trim_copy(std::string_view(title).substr(dash + 3));
        if (!right.empty()) {
            if (artist.empty() || lower_ascii(artist) == "youtube" ||
                lower_ascii(artist).find(lower_ascii(left)) != std::string::npos ||
                lower_ascii(left).find(lower_ascii(artist)) != std::string::npos ||
                artist.find(' ') == std::string::npos) {
                artist = left;
            }
            title = right;
        }
    }

    if (artist.empty()) artist = "YouTube";
    return {trim_copy(title), trim_copy(artist)};
}

bool is_likely_music_track(std::string_view title,
                           std::string_view artist,
                           std::uint64_t duration_seconds) {
    static const std::regex strong_ch(
        R"((\bvevo\b|-\s*topic$|\brecords\b|\bmusic\b|\bmuzik\b|\bnetd\b|\bncs\b|\bsoundtrack\b|\bplak\b))",
        std::regex::icase);
    static const std::regex strong_title(
        R"((\bofficial\s*(music\s*)?video\b|\bofficial\s*audio\b|\blyrics?\b|\bklip\b|\bremix\b|\bacoustic\b|\bakustik\b|\bcover\b|\bfeat\.?\b|\bft\.?\b|\bprod\.?\b|\balbum\b|\binstrumental\b|\bost\b))",
        std::regex::icase);
    static const std::regex non_music(
        R"((\bminecraft\b|\broblox\b|\bvalorant\b|\bcsgo\b|\bcs2\b|\bfortnite\b|\bgta\b|\bpubg\b|\bgameplay\b|\bplaythrough\b|\bwalkthrough\b|\bspeedrun\b|\bhaber\b|\btele1\b|\btele3\b|\bpodcast\b|\bvlog\b|\breaction\b|\btepki\b|\binceleme\b|\breview\b|\bunboxing\b|\btutorial\b|\bhow\s*to\b|\bexperiments?\b|\bchallenge\b|\bprank\b|\bbelgesel\b|\bdocumentary\b|\bhighlights\b|\bepisode\s*\d+))",
        std::regex::icase);

    std::string t(title);
    std::string a(artist);
    std::string combined = t + " " + a;
    const bool has_music_sig = std::regex_search(a, strong_ch) || std::regex_search(t, strong_title);

    if (std::regex_search(combined, non_music) && !std::regex_search(t, strong_title)) {
        return false;
    }
    if (duration_seconds == 0 || (duration_seconds >= 1 && duration_seconds <= 44)) return false;
    if (duration_seconds > 900) return false;
    if (duration_seconds > 660 && !has_music_sig) return false;
    if (!has_music_sig && duration_seconds > 390 &&
        (t.find('?') != std::string::npos || t.find('!') != std::string::npos || t.size() > 72)) {
        return false;
    }
    return true;
}

Result<std::vector<SearchTrack>> search_youtube(const HttpClient& http,
                                                std::string_view query,
                                                std::string_view lang,
                                                std::stop_token stop) {
    std::string hl = "en";
    std::string gl = "US";
    if (lang == "tr") { hl = "tr"; gl = "TR"; }
    else if (lang == "de") { hl = "de"; gl = "DE"; }
    else if (lang == "es") { hl = "es"; gl = "ES"; }
    else if (lang == "fr") { hl = "fr"; gl = "FR"; }
    else if (lang == "pt") { hl = "pt"; gl = "BR"; }
    else if (lang == "it") { hl = "it"; gl = "IT"; }
    else if (lang == "ru") { hl = "ru"; gl = "RU"; }

    nlohmann::json payload = {
        {"context", {
            {"client", {
                {"clientName", "WEB"},
                {"clientVersion", kWebClientVer},
                {"hl", hl},
                {"gl", gl}
            }}
        }},
        {"query", std::string(query)}
    };

    auto resp = http.post_json(
        "https://www.youtube.com/youtubei/v1/search?prettyPrint=false",
        payload.dump(),
        {{"User-Agent", kWebUa}, {"X-YouTube-Client-Name", "1"}, {"X-YouTube-Client-Version", kWebClientVer}},
        stop);
    if (!resp) return make_error(resp.error().code, resp.error().message);
    if (resp->status_code < 200 || resp->status_code >= 300) {
        return make_error(ErrorCode::HttpError, "YouTube search HTTP " + std::to_string(resp->status_code));
    }

    nlohmann::json root = nlohmann::json::parse(resp->body, nullptr, false);
    if (root.is_discarded()) return make_error(ErrorCode::ParseError, "Invalid YouTube search JSON");

    std::vector<SearchTrack> out;
    std::set<std::string> seen;

    auto walk = [&](auto&& self, const nlohmann::json& node) -> void {
        if (out.size() >= 25) return;
        if (node.is_object()) {
            if (node.contains("videoRenderer") && node["videoRenderer"].is_object()) {
                const auto& vr = node["videoRenderer"];
                std::string vid = vr.value("videoId", std::string{});
                std::string title = vr.contains("title") ? extract_text_node(vr["title"]) : "";
                std::string dur = vr.contains("lengthText") ? extract_text_node(vr["lengthText"]) : "";
                if (vid.size() == 11 && !title.empty() && !dur.empty() && seen.insert(vid).second) {
                    SearchTrack tr;
                    tr.video_id = vid;
                    tr.title = title;
                    tr.artist = vr.contains("ownerText") ? extract_text_node(vr["ownerText"])
                                : (vr.contains("longBylineText") ? extract_text_node(vr["longBylineText"]) : "YouTube");
                    tr.duration_text = dur;
                    tr.duration_seconds = parse_duration_text_seconds(dur);
                    tr.thumbnail_url = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
                    tr.view_count_text = vr.contains("shortViewCountText") ? extract_text_node(vr["shortViewCountText"]) : "";
                    out.push_back(std::move(tr));
                }
            }
            for (const auto& [k, v] : node.items()) self(self, v);
        } else if (node.is_array()) {
            for (const auto& el : node) self(self, el);
        }
    };
    walk(walk, root);
    return out;
}

Result<std::vector<SearchTrack>> fetch_related_tracks(const HttpClient& http,
                                                      std::string_view video_id,
                                                      std::string_view fallback_artist,
                                                      bool music_only,
                                                      std::stop_token stop) {
    auto call_next = [&](bool radio_mix) -> std::vector<SearchTrack> {
        nlohmann::json payload = {
            {"context", {
                {"client", {
                    {"clientName", "WEB"},
                    {"clientVersion", kWebClientVer},
                    {"hl", "en"},
                    {"gl", "US"}
                }}
            }},
            {"videoId", std::string(video_id)}
        };
        if (radio_mix) payload["playlistId"] = "RD" + std::string(video_id);

        auto resp = http.post_json(
            "https://www.youtube.com/youtubei/v1/next?prettyPrint=false",
            payload.dump(),
            {{"User-Agent", kWebUa}, {"X-YouTube-Client-Name", "1"}, {"X-YouTube-Client-Version", kWebClientVer}},
            stop);
        if (!resp || resp->status_code < 200 || resp->status_code >= 300) return {};

        nlohmann::json root = nlohmann::json::parse(resp->body, nullptr, false);
        if (root.is_discarded()) return {};

        std::vector<SearchTrack> items;
        std::set<std::string> seen;
        seen.insert(std::string(video_id));

        auto walk = [&](auto&& self, const nlohmann::json& node) -> void {
            if (items.size() >= 25) return;
            if (node.is_object()) {
                for (const char* key : {"playlistPanelVideoRenderer", "compactVideoRenderer"}) {
                    if (node.contains(key) && node[key].is_object()) {
                        const auto& obj = node[key];
                        std::string vid = obj.value("videoId", std::string{});
                        std::string title = obj.contains("title") ? extract_text_node(obj["title"]) : "";
                        std::string dur = obj.contains("lengthText") ? extract_text_node(obj["lengthText"]) : "";
                        if (vid.size() == 11 && !title.empty() && seen.insert(vid).second) {
                            SearchTrack tr;
                            tr.video_id = vid;
                            tr.title = title;
                            tr.artist = obj.contains("shortBylineText") ? extract_text_node(obj["shortBylineText"])
                                        : (obj.contains("longBylineText") ? extract_text_node(obj["longBylineText"]) : "YouTube");
                            tr.duration_text = dur;
                            tr.duration_seconds = parse_duration_text_seconds(dur);
                            tr.thumbnail_url = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
                            if (!music_only || is_likely_music_track(tr.title, tr.artist, tr.duration_seconds)) {
                                items.push_back(std::move(tr));
                            }
                        }
                    }
                }
                for (const auto& [k, v] : node.items()) self(self, v);
            } else if (node.is_array()) {
                for (const auto& el : node) self(self, el);
            }
        };
        walk(walk, root);
        return items;
    };

    if (!music_only) {
        auto vids = call_next(false);
        if (!vids.empty()) return vids;
    }
    auto radio = call_next(true);
    if (radio.size() >= 3) return radio;
    auto side = call_next(false);
    for (auto& s : side) radio.push_back(std::move(s));
    if (!radio.empty()) return radio;

    if (!fallback_artist.empty()) {
        auto sr = search_youtube(http, clean_artist_name(fallback_artist) + " songs", "tr", stop);
        if (sr) {
            std::vector<SearchTrack> filtered;
            for (const auto& t : *sr) {
                if (t.video_id == video_id) continue;
                if (!music_only || is_likely_music_track(t.title, t.artist, t.duration_seconds)) {
                    filtered.push_back(t);
                }
            }
            return filtered;
        }
    }
    return std::vector<SearchTrack>{};
}

std::vector<RelatedArtist> extract_related_artists(std::string_view self_artist,
                                                   const std::vector<SearchTrack>& tracks,
                                                   std::size_t max_count) {
    std::string self_low = lower_ascii(clean_artist_name(self_artist));
    std::set<std::string> seen;
    if (!self_low.empty()) seen.insert(self_low);
    std::vector<RelatedArtist> out;

    for (const auto& t : tracks) {
        std::string clean = clean_artist_name(t.artist);
        std::string key = lower_ascii(clean);
        if (clean.size() < 2 || key == "youtube" || key == "music" || key == "various artists") continue;
        if (!self_low.empty() && (key.find(self_low) != std::string::npos || self_low.find(key) != std::string::npos)) continue;
        if (seen.insert(key).second) {
            out.push_back(RelatedArtist{clean, t.thumbnail_url});
            if (out.size() >= max_count) break;
        }
    }
    return out;
}

Result<ArtistProfile> fetch_artist_profile(const HttpClient& http,
                                           std::string_view artist_name,
                                           std::string_view lang,
                                           std::stop_token stop) {
    std::string clean_artist = clean_artist_name(artist_name);
    if (clean_artist.empty()) return make_error(ErrorCode::InvalidArgument, "Empty artist name");

    auto raw_res = search_youtube(http, clean_artist + " songs", lang, stop);
    if (!raw_res) return make_error(raw_res.error().code, raw_res.error().message);

    std::vector<SearchTrack> pool;
    for (const auto& t : *raw_res) {
        if (is_likely_music_track(t.title, t.artist, t.duration_seconds)) pool.push_back(t);
    }
    if (pool.size() < 3) pool = *raw_res;

    std::string low_a = lower_ascii(clean_artist);
    std::stable_sort(pool.begin(), pool.end(), [&](const SearchTrack& x, const SearchTrack& y) {
        auto score = [&](const SearchTrack& s) {
            bool am = lower_ascii(clean_artist_name(s.artist)).find(low_a) != std::string::npos;
            bool tm = lower_ascii(s.title).find(low_a) != std::string::npos;
            return (am ? 2 : 0) + (tm ? 1 : 0);
        };
        return score(x) > score(y);
    });

    ArtistProfile prof;
    prof.artist_name = clean_artist;
    std::set<std::string> seen_titles;
    for (const auto& t : pool) {
        auto [ct, ca] = clean_display_metadata(t.title, t.artist);
        if (seen_titles.insert(lower_ascii(ct)).second) {
            prof.top_tracks.push_back(t);
            if (prof.top_tracks.size() >= 15) break;
        }
    }
    if (prof.top_tracks.empty()) {
        return make_error(ErrorCode::ParseError, "No tracks found for " + clean_artist);
    }
    prof.hero_image_url = prof.top_tracks.front().thumbnail_url;

    // Fetch real related artists from YouTube Radio on artist's #1 song
    auto rel = fetch_related_tracks(http, prof.top_tracks.front().video_id, clean_artist, true, stop);
    if (rel) {
        prof.similar_artists = extract_related_artists(clean_artist, *rel, 8);
    }
    return prof;
}

std::vector<LyricLine> parse_lrc_text(std::string_view lrc) {
    std::vector<LyricLine> out;
    std::istringstream iss{std::string(lrc)};
    std::string line;
    static const std::regex ts_re(R"(\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\])");
    while (std::getline(iss, line)) {
        std::vector<std::uint64_t> times;
        std::string rest = line;
        std::smatch m;
        while (std::regex_search(rest, m, ts_re)) {
            std::uint64_t mins = std::stoull(m[1].str());
            std::uint64_t secs = std::stoull(m[2].str());
            std::uint64_t ms = 0;
            if (m[3].matched) {
                std::string frac = m[3].str();
                if (frac.size() == 1) ms = std::stoull(frac) * 100ULL;
                else if (frac.size() == 2) ms = std::stoull(frac) * 10ULL;
                else ms = std::stoull(frac.substr(0, 3));
            }
            times.push_back((mins * 60ULL + secs) * 1000ULL + ms);
            rest = m.suffix().str();
        }
        std::string txt = trim_copy(rest);
        if (txt.empty() || times.empty()) continue;
        for (auto tms : times) out.push_back(LyricLine{tms, txt});
    }
    std::sort(out.begin(), out.end(), [](const LyricLine& a, const LyricLine& b) {
        return a.time_ms < b.time_ms;
    });
    return out;
}

int active_lyric_index(const std::vector<LyricLine>& lines, std::uint64_t pos_ms) {
    int active = -1;
    for (std::size_t i = 0; i < lines.size(); ++i) {
        if (lines[i].time_ms <= pos_ms + 150ULL) active = static_cast<int>(i);
        else break;
    }
    return active;
}

namespace {
// 10-year evergreen circuit-breaker for optional external APIs (LRCLIB, SponsorBlock):
// If a third-party host ever goes offline permanently, stop blocking playback after 3 failures for 15 minutes.
struct ApiCircuitBreaker {
    std::atomic<int> failures{0};
    std::atomic<std::int64_t> muted_until_sec{0};

    bool is_open() const noexcept {
        const auto now = std::chrono::duration_cast<std::chrono::seconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count();
        return now < muted_until_sec.load();
    }
    void record_success() noexcept {
        failures.store(0);
        muted_until_sec.store(0);
    }
    void record_failure() noexcept {
        if (++failures >= 3) {
            const auto now = std::chrono::duration_cast<std::chrono::seconds>(
                std::chrono::steady_clock::now().time_since_epoch()).count();
            muted_until_sec.store(now + 900); // 15 min backoff
            failures.store(0);
        }
    }
};

ApiCircuitBreaker& lrclib_cb() { static ApiCircuitBreaker cb; return cb; }
ApiCircuitBreaker& sponsor_cb() { static ApiCircuitBreaker cb; return cb; }
} // namespace

Result<LyricsData> fetch_synced_lyrics(const HttpClient& http,
                                       std::string_view raw_title,
                                       std::string_view raw_artist,
                                       std::uint64_t duration_seconds,
                                       std::stop_token stop) {
    if (lrclib_cb().is_open()) return LyricsData{};
    auto [title, artist] = clean_display_metadata(raw_title, raw_artist);
    std::string url = "https://lrclib.net/api/get?track_name=" + HttpClient::url_encode(title) +
                      "&artist_name=" + HttpClient::url_encode(artist);
    if (duration_seconds > 0) url += "&duration=" + std::to_string(duration_seconds);

    auto parse_obj = [](const nlohmann::json& obj) -> LyricsData {
        LyricsData d;
        d.instrumental = obj.value("instrumental", false);
        if (obj.contains("syncedLyrics") && obj["syncedLyrics"].is_string()) {
            d.synced_lines = parse_lrc_text(obj["syncedLyrics"].get<std::string>());
        }
        if (obj.contains("plainLyrics") && obj["plainLyrics"].is_string()) {
            d.plain_lyrics = obj["plainLyrics"].get<std::string>();
        }
        return d;
    };

    HttpRequest req;
    req.url = url;
    req.timeout_ms = 6000;
    req.headers["User-Agent"] = "VELOX-Studio-Desktop/5.3";
    auto resp = http.request(req, stop);
    if (!resp) {
        lrclib_cb().record_failure();
        return LyricsData{};
    }
    lrclib_cb().record_success();
    if (resp->status_code == 200) {
        auto j = nlohmann::json::parse(resp->body, nullptr, false);
        if (j.is_object()) {
            auto d = parse_obj(j);
            if (d.has_any()) return d;
        }
    }

    // Fallback: LRCLIB search endpoint
    HttpRequest sreq;
    sreq.url = "https://lrclib.net/api/search?q=" + HttpClient::url_encode(artist + " " + title);
    sreq.timeout_ms = 6000;
    sreq.headers["User-Agent"] = "VELOX-Studio-Desktop/5.3";
    if (auto sresp = http.request(sreq, stop); sresp && sresp->status_code == 200) {
        auto arr = nlohmann::json::parse(sresp->body, nullptr, false);
        if (arr.is_array() && !arr.empty() && arr[0].is_object()) {
            auto d = parse_obj(arr[0]);
            if (d.has_any()) return d;
        }
    }
    return LyricsData{};
}

std::vector<SponsorSegment> parse_sponsor_segments_json(std::string_view json_text) {
    std::vector<SponsorSegment> out;
    auto arr = nlohmann::json::parse(json_text, nullptr, false);
    if (!arr.is_array()) return out;
    for (const auto& el : arr) {
        if (!el.is_object() || !el.contains("segment") || !el["segment"].is_array() || el["segment"].size() < 2) continue;
        double a = el["segment"][0].get<double>();
        double b = el["segment"][1].get<double>();
        if (b <= a + 0.5) continue;
        out.push_back(SponsorSegment{
            el.value("category", std::string("sponsor")),
            static_cast<std::uint64_t>(a * 1000.0),
            static_cast<std::uint64_t>(b * 1000.0)
        });
    }
    std::sort(out.begin(), out.end(), [](const SponsorSegment& x, const SponsorSegment& y) {
        return x.start_ms < y.start_ms;
    });
    return out;
}

std::vector<SponsorSegment> fetch_sponsor_segments(const HttpClient& http,
                                                   std::string_view video_id,
                                                   std::stop_token stop) {
    if (video_id.size() != 11 || sponsor_cb().is_open()) return {};
    HttpRequest req;
    req.url = "https://sponsor.ajay.app/api/skipSegments?videoID=" + std::string(video_id) +
              "&categories=%5B%22sponsor%22,%22selfpromo%22,%22intro%22,%22outro%22%5D";
    req.timeout_ms = 3000;
    req.headers["User-Agent"] = "VELOX-Studio-Desktop/5.3";
    auto resp = http.request(req, stop);
    if (!resp) {
        sponsor_cb().record_failure();
        return {};
    }
    sponsor_cb().record_success();
    if (resp->status_code != 200) return {};
    return parse_sponsor_segments_json(resp->body);
}

std::vector<std::string> parse_bulk_playlist_text(std::string_view raw_text, std::size_t max_count) {
    std::istringstream iss{std::string(raw_text)};
    std::vector<std::string> lines;
    std::string ln;
    while (std::getline(iss, ln)) {
        ln = trim_copy(ln);
        if (!ln.empty()) lines.push_back(ln);
    }
    if (lines.empty()) return {};

    // Exportify / CSV detection
    std::string hlow = lower_ascii(lines.front());
    if (hlow.find("track name") != std::string::npos && hlow.find("artist") != std::string::npos) {
        auto hdr = split_csv_row(lines.front());
        int track_idx = -1, artist_idx = -1;
        for (int i = 0; i < static_cast<int>(hdr.size()); ++i) {
            std::string col = lower_ascii(trim_copy(hdr[i]));
            if (track_idx < 0 && (col.find("track name") != std::string::npos || col == "track" || col == "title")) track_idx = i;
            if (artist_idx < 0 && col.find("artist") != std::string::npos) artist_idx = i;
        }
        if (track_idx < 0) return {};
        std::vector<std::string> out;
        std::set<std::string> seen;
        for (std::size_t r = 1; r < lines.size() && out.size() < max_count; ++r) {
            auto cols = split_csv_row(lines[r]);
            std::string t = (track_idx < static_cast<int>(cols.size())) ? trim_copy(cols[track_idx]) : "";
            std::string a = (artist_idx >= 0 && artist_idx < static_cast<int>(cols.size())) ? trim_copy(cols[artist_idx]) : "";
            std::string combined = (!a.empty() && !t.empty()) ? (a + " - " + t) : t;
            std::string cleaned = clean_import_line(combined);
            if (!cleaned.empty() && seen.insert(lower_ascii(cleaned)).second) out.push_back(cleaned);
        }
        return out;
    }

    bool is_m3u = false;
    for (const auto& l : lines) {
        if (l.starts_with("#EXTM3U") || l.starts_with("#EXTINF:")) {
            is_m3u = true;
            break;
        }
    }

    std::vector<std::string> out;
    std::set<std::string> seen;
    for (const auto& l : lines) {
        if (out.size() >= max_count) break;
        if (l.starts_with("#EXTINF:")) {
            auto comma = l.find(',');
            if (comma != std::string::npos) {
                std::string cleaned = clean_import_line(std::string_view(l).substr(comma + 1));
                if (!cleaned.empty() && seen.insert(lower_ascii(cleaned)).second) out.push_back(cleaned);
            }
        } else if (l.starts_with("#")) {
            continue;
        } else if (is_m3u && (l.find('/') != std::string::npos || l.find('\\') != std::string::npos)) {
            continue;
        } else {
            std::string cleaned = clean_import_line(l);
            if (!cleaned.empty() && seen.insert(lower_ascii(cleaned)).second) out.push_back(cleaned);
        }
    }
    return out;
}

} // namespace media::core
