#include "core/social_extractors.hpp"

#include "core/logger.hpp"

#include <nlohmann/json.hpp>

#include <algorithm>
#include <cctype>
#include <cmath>
#include <iomanip>
#include <regex>
#include <sstream>

namespace media::core {

namespace {

std::string to_lower_ascii(std::string_view s) {
    std::string out(s);
    std::transform(out.begin(), out.end(), out.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return out;
}

std::string extract_host(std::string_view url) {
    auto scheme = url.find("://");
    std::string_view rest = (scheme != std::string_view::npos) ? url.substr(scheme + 3) : url;
    auto slash = rest.find_first_of("/?#");
    std::string_view host_port = (slash != std::string_view::npos) ? rest.substr(0, slash) : rest;
    auto colon = host_port.find(':');
    if (colon != std::string_view::npos) host_port = host_port.substr(0, colon);
    return to_lower_ascii(host_port);
}

bool host_matches(std::string_view host, std::string_view domain) {
    if (host == domain) return true;
    if (host.size() > domain.size() + 1 &&
        host.ends_with(domain) &&
        host[host.size() - domain.size() - 1] == '.') {
        return true;
    }
    return false;
}

std::string make_stable_id(std::string_view prefix, std::string_view source) {
    std::uint64_t h = 14695981039346656037ULL;
    for (unsigned char c : source) {
        h ^= c;
        h *= 1099511628211ULL;
    }
    std::ostringstream oss;
    oss << prefix << "_" << std::hex << std::setw(10) << std::setfill('0') << (h & 0xFFFFFFFFFFULL);
    return oss.str();
}

std::string extract_meta(std::string_view html, std::string_view prop) {
    std::string s(html);
    std::string pat = R"(<meta[^>]+(?:property|name)=["'])" + std::string(prop) +
                      R"(["'][^>]+content=["']([^"']+)["'])";
    std::regex re(pat, std::regex::icase);
    std::smatch m;
    if (std::regex_search(s, m, re) && m.size() >= 2) {
        return SocialMediaExtractor::html_unescape(m[1].str());
    }
    return {};
}

constexpr const char* kBrowserUa =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

} // namespace

SocialMediaExtractor::SocialMediaExtractor(const HttpClient& http) : http_(http) {}

SocialPlatform SocialMediaExtractor::detect_platform(std::string_view url) noexcept {
    const std::string host = extract_host(url);
    if (host_matches(host, "soundcloud.com")) return SocialPlatform::SoundCloud;
    if (host_matches(host, "bandcamp.com")) return SocialPlatform::Bandcamp;
    if (host_matches(host, "x.com") || host_matches(host, "twitter.com") ||
        host_matches(host, "fxtwitter.com") || host_matches(host, "vxtwitter.com") ||
        host_matches(host, "fixupx.com")) {
        return SocialPlatform::TwitterX;
    }
    if (host_matches(host, "reddit.com") || host == "redd.it" || host == "v.redd.it") {
        return SocialPlatform::Reddit;
    }
    if (host_matches(host, "tiktok.com")) return SocialPlatform::TikTok;
    return SocialPlatform::Unknown;
}

bool SocialMediaExtractor::can_handle(std::string_view url) const noexcept {
    return detect_platform(url) != SocialPlatform::Unknown;
}

std::string SocialMediaExtractor::html_unescape(std::string_view raw) {
    std::string s(raw);
    auto replace_all = [&](std::string_view from, std::string_view to) {
        std::size_t pos = 0;
        while ((pos = s.find(from, pos)) != std::string::npos) {
            s.replace(pos, from.size(), to);
            pos += to.size();
        }
    };
    replace_all("&quot;", "\"");
    replace_all("&#34;", "\"");
    replace_all("&apos;", "'");
    replace_all("&#39;", "'");
    replace_all("&amp;", "&");
    replace_all("&lt;", "<");
    replace_all("&gt;", ">");
    return s;
}

Result<MediaInfo> SocialMediaExtractor::extract(std::string_view url, std::stop_token stop) {
    switch (detect_platform(url)) {
        case SocialPlatform::SoundCloud: return extract_soundcloud(url, stop);
        case SocialPlatform::Bandcamp:   return extract_bandcamp(url, stop);
        case SocialPlatform::TwitterX:   return extract_twitter_x(url, stop);
        case SocialPlatform::Reddit:     return extract_reddit(url, stop);
        case SocialPlatform::TikTok:     return extract_tiktok(url, stop);
        default:
            return make_error(ErrorCode::UnsupportedFormat, "Unsupported social media URL");
    }
}

std::optional<MediaInfo> SocialMediaExtractor::parse_bandcamp_html(std::string_view html,
                                                                   std::string_view source_url) {
    std::string s(html);
    std::regex re(R"(data-tralbum=["']([^"']+)["'])");
    std::smatch m;
    if (!std::regex_search(s, m, re) || m.size() < 2) return std::nullopt;

    const std::string raw_json = html_unescape(m[1].str());
    nlohmann::json root = nlohmann::json::parse(raw_json, nullptr, false);
    if (root.is_discarded() || !root.is_object()) return std::nullopt;

    std::string artist = root.value("artist", std::string("Bandcamp"));
    if (!root.contains("trackinfo") || !root["trackinfo"].is_array()) return std::nullopt;

    for (const auto& item : root["trackinfo"]) {
        if (!item.is_object() || !item.contains("file") || !item["file"].is_object()) continue;
        std::string mp3_url = item["file"].value("mp3-128", std::string{});
        if (mp3_url.empty()) continue;
        if (mp3_url.starts_with("//")) mp3_url = "https:" + mp3_url;

        MediaInfo info;
        info.id = make_stable_id("bc", source_url);
        info.title = item.value("title", std::string("Bandcamp Track"));
        info.author = artist;
        info.duration_seconds = static_cast<std::uint64_t>(item.value("duration", 0.0));
        info.thumbnail_url = extract_meta(html, "og:image");
        info.source_url = std::string(source_url);
        info.extractor_name = "Bandcamp";

        MediaFormat fmt;
        fmt.itag = 9101;
        fmt.url = mp3_url;
        fmt.mime_type = "audio/mpeg";
        fmt.container = "mp3";
        fmt.audio_codec = "mp3";
        fmt.quality_label = "Audio MP3 128k";
        fmt.bitrate = 128000;
        fmt.content_length = info.duration_seconds * 16000ULL;
        fmt.has_video = false;
        fmt.has_audio = true;
        fmt.user_agent_override = std::string(kBrowserUa);
        fmt.request_headers["Referer"] = std::string(source_url);
        info.formats.push_back(std::move(fmt));
        return info;
    }
    return std::nullopt;
}

std::optional<MediaInfo> SocialMediaExtractor::parse_twitter_fx_json(std::string_view json_text,
                                                                     std::string_view source_url) {
    nlohmann::json root = nlohmann::json::parse(json_text, nullptr, false);
    if (root.is_discarded() || !root.is_object() || !root.contains("tweet") || !root["tweet"].is_object()) {
        return std::nullopt;
    }
    const auto& tw = root["tweet"];
    std::string author = "X";
    if (tw.contains("author") && tw["author"].is_object()) {
        author = tw["author"].value("name", tw["author"].value("screen_name", std::string("X")));
    }
    std::string text = tw.value("text", std::string("X Video"));
    text = std::regex_replace(text, std::regex(R"(https?://t\.co/\S+)"), "");
    while (!text.empty() && std::isspace(static_cast<unsigned char>(text.back()))) text.pop_back();
    if (text.empty()) text = "X Video";
    if (text.size() > 110) text.resize(110);

    if (!tw.contains("media") || !tw["media"].is_object() ||
        !tw["media"].contains("videos") || !tw["media"]["videos"].is_array() ||
        tw["media"]["videos"].empty()) {
        return std::nullopt;
    }
    const auto& vid = tw["media"]["videos"][0];
    MediaInfo info;
    info.id = make_stable_id("tw", source_url);
    info.title = text;
    info.author = author;
    info.duration_seconds = static_cast<std::uint64_t>(vid.value("duration", 0.0));
    info.thumbnail_url = vid.value("thumbnail_url", std::string{});
    info.source_url = std::string(source_url);
    info.extractor_name = "X/Twitter";

    int def_w = vid.value("width", 1280);
    int def_h = vid.value("height", 720);

    if (vid.contains("variants") && vid["variants"].is_array()) {
        int tag = 9200;
        std::regex res_re(R"(/(\d+)x(\d+)/)");
        for (const auto& v : vid["variants"]) {
            if (!v.is_object()) continue;
            std::string ct = to_lower_ascii(v.value("content_type", std::string{}));
            std::string vurl = v.value("url", std::string{});
            if (ct.find("mp4") == std::string::npos || vurl.empty()) continue;

            MediaFormat f;
            f.itag = tag++;
            f.url = vurl;
            f.mime_type = "video/mp4";
            f.container = "mp4";
            f.video_codec = "avc1";
            f.audio_codec = "mp4a";
            f.width = def_w;
            f.height = def_h;
            std::smatch rm;
            if (std::regex_search(vurl, rm, res_re) && rm.size() >= 3) {
                f.width = std::stoi(rm[1].str());
                f.height = std::stoi(rm[2].str());
            }
            f.fps = 30;
            f.bitrate = v.value("bitrate", static_cast<std::uint64_t>(0));
            f.quality_label = std::to_string(f.height) + "p";
            if (info.duration_seconds > 0 && f.bitrate > 0) {
                f.content_length = (info.duration_seconds * f.bitrate) / 8ULL;
            }
            f.has_video = true;
            f.has_audio = true;
            f.user_agent_override = std::string(kBrowserUa);
            info.formats.push_back(std::move(f));
        }
    }

    if (info.formats.empty()) {
        std::string direct = vid.value("url", std::string{});
        if (!direct.empty()) {
            MediaFormat f;
            f.itag = 9200;
            f.url = direct;
            f.mime_type = "video/mp4";
            f.container = "mp4";
            f.video_codec = "avc1";
            f.audio_codec = "mp4a";
            f.width = def_w;
            f.height = def_h;
            f.fps = 30;
            f.quality_label = std::to_string(def_h) + "p";
            f.has_video = true;
            f.has_audio = true;
            f.user_agent_override = std::string(kBrowserUa);
            info.formats.push_back(std::move(f));
        }
    }

    if (info.formats.empty()) return std::nullopt;
    return info;
}

std::optional<MediaInfo> SocialMediaExtractor::parse_reddit_json(std::string_view json_text,
                                                                 std::string_view source_url,
                                                                 std::string_view resolved_audio_url) {
    nlohmann::json root = nlohmann::json::parse(json_text, nullptr, false);
    if (root.is_discarded()) return std::nullopt;
    const nlohmann::json* listing = nullptr;
    if (root.is_array() && !root.empty() && root[0].is_object()) listing = &root[0];
    else if (root.is_object()) listing = &root;
    if (!listing || !listing->contains("data")) return std::nullopt;

    const auto& children = (*listing)["data"]["children"];
    if (!children.is_array() || children.empty()) return std::nullopt;
    const auto& post = children[0]["data"];
    if (!post.is_object()) return std::nullopt;

    const nlohmann::json* rv = nullptr;
    if (post.contains("secure_media") && post["secure_media"].is_object() &&
        post["secure_media"].contains("reddit_video") && post["secure_media"]["reddit_video"].is_object()) {
        rv = &post["secure_media"]["reddit_video"];
    } else if (post.contains("media") && post["media"].is_object() &&
               post["media"].contains("reddit_video") && post["media"]["reddit_video"].is_object()) {
        rv = &post["media"]["reddit_video"];
    }
    if (!rv) return std::nullopt;

    std::string fallback = html_unescape(rv->value("fallback_url", std::string{}));
    std::string hls = html_unescape(rv->value("hls_url", std::string{}));
    if (fallback.empty() && hls.empty()) return std::nullopt;

    MediaInfo info;
    info.id = make_stable_id("rd", source_url);
    info.title = post.value("title", std::string("Reddit Video"));
    info.author = post.value("subreddit_name_prefixed", post.value("author", std::string("Reddit")));
    info.duration_seconds = rv->value("duration", static_cast<std::uint64_t>(0));
    info.source_url = std::string(source_url);
    info.extractor_name = "Reddit";
    info.hls_manifest_url = hls;
    if (post.contains("thumbnail") && post["thumbnail"].is_string()) {
        std::string t = post["thumbnail"].get<std::string>();
        if (t.starts_with("http")) info.thumbnail_url = t;
    }

    int w = rv->value("width", 1280);
    int h = rv->value("height", 720);
    std::uint64_t kbps = rv->value("bitrate_kbps", static_cast<std::uint64_t>(1500));

    if (!fallback.empty()) {
        const bool has_sep_audio = !resolved_audio_url.empty();
        MediaFormat vf;
        vf.itag = 9301;
        vf.url = fallback;
        vf.mime_type = "video/mp4";
        vf.container = "mp4";
        vf.video_codec = "avc1";
        vf.width = w;
        vf.height = h;
        vf.fps = 30;
        vf.bitrate = kbps * 1000ULL;
        vf.content_length = (info.duration_seconds * vf.bitrate) / 8ULL;
        vf.quality_label = std::to_string(h) + "p";
        vf.has_video = true;
        vf.has_audio = !has_sep_audio;
        vf.user_agent_override = std::string(kBrowserUa);
        info.formats.push_back(std::move(vf));

        if (has_sep_audio) {
            MediaFormat af;
            af.itag = 9302;
            af.url = std::string(resolved_audio_url);
            af.mime_type = "audio/mp4";
            af.container = "m4a";
            af.audio_codec = "mp4a";
            af.bitrate = 128000;
            af.content_length = info.duration_seconds * 16000ULL;
            af.quality_label = "Audio AAC";
            af.has_video = false;
            af.has_audio = true;
            af.user_agent_override = std::string(kBrowserUa);
            info.formats.push_back(std::move(af));
        }
    } else if (!hls.empty()) {
        MediaFormat hf;
        hf.itag = 9303;
        hf.url = hls;
        hf.mime_type = "application/x-mpegURL";
        hf.container = "mp4";
        hf.video_codec = "hls";
        hf.width = w;
        hf.height = h;
        hf.fps = 30;
        hf.quality_label = std::to_string(h) + "p HLS";
        hf.has_video = true;
        hf.has_audio = true;
        hf.manifest_kind = ManifestKind::HlsM3u8;
        hf.user_agent_override = std::string(kBrowserUa);
        info.formats.push_back(std::move(hf));
    }

    return info;
}

std::string SocialMediaExtractor::resolve_soundcloud_client_id(std::string_view html,
                                                               std::stop_token stop) const {
    {
        std::lock_guard lock(sc_mutex_);
        if (!cached_sc_client_id_.empty()) return cached_sc_client_id_;
    }

    std::string s(html);
    std::regex js_re(R"(<script[^>]+src=["'](https://a-v2\.sndcdn\.com/assets/[^"']+\.js)["'])");
    std::vector<std::string> scripts;
    for (std::sregex_iterator it(s.begin(), s.end(), js_re), end; it != end; ++it) {
        scripts.push_back((*it)[1].str());
    }
    std::reverse(scripts.begin(), scripts.end());
    if (scripts.size() > 6) scripts.resize(6);

    std::regex cid_re(R"(client_id\s*[:=]\s*["']([a-zA-Z0-9]{24,40})["'])");
    for (const auto& js_url : scripts) {
        auto resp = http_.get(js_url, {}, stop);
        if (!resp || resp->status_code < 200 || resp->status_code >= 300) continue;
        std::smatch m;
        if (std::regex_search(resp->body, m, cid_re) && m.size() >= 2) {
            std::lock_guard lock(sc_mutex_);
            cached_sc_client_id_ = m[1].str();
            return cached_sc_client_id_;
        }
    }
    return {};
}

Result<MediaInfo> SocialMediaExtractor::extract_soundcloud(std::string_view url, std::stop_token stop) {
    auto resp = http_.get(std::string(url), {}, stop);
    if (!resp) return make_error(resp.error().code, resp.error().message);
    if (resp->status_code < 200 || resp->status_code >= 300) {
        return make_error(ErrorCode::HttpError, "SoundCloud HTTP " + std::to_string(resp->status_code));
    }

    const std::string& html = resp->body;
    auto pos = html.find("window.__sc_hydration");
    if (pos == std::string::npos) {
        return make_error(ErrorCode::ParseError, "SoundCloud track metadata not found");
    }
    auto eq = html.find('[', pos);
    auto end = html.find("];</script>", eq);
    if (eq == std::string::npos || end == std::string::npos) {
        return make_error(ErrorCode::ParseError, "Malformed SoundCloud hydration JSON");
    }
    nlohmann::json arr = nlohmann::json::parse(html.substr(eq, end - eq + 1), nullptr, false);
    if (!arr.is_array()) return make_error(ErrorCode::ParseError, "Invalid SoundCloud JSON");

    const nlohmann::json* sound = nullptr;
    for (const auto& entry : arr) {
        if (entry.is_object() && entry.value("hydratable", std::string{}) == "sound" &&
            entry.contains("data") && entry["data"].is_object()) {
            sound = &entry["data"];
            break;
        }
    }
    if (!sound) return make_error(ErrorCode::ParseError, "No playable SoundCloud track found");

    std::string transcode_url;
    bool is_hls = false;
    if (sound->contains("media") && (*sound)["media"].contains("transcodings") &&
        (*sound)["media"]["transcodings"].is_array()) {
        for (const auto& tr : (*sound)["media"]["transcodings"]) {
            if (!tr.is_object()) continue;
            std::string proto = tr.contains("format") ? tr["format"].value("protocol", std::string{}) : "";
            std::string turl = tr.value("url", std::string{});
            if (proto == "progressive" && !turl.empty()) {
                transcode_url = turl;
                is_hls = false;
                break;
            }
            if (transcode_url.empty() && !turl.empty()) {
                transcode_url = turl;
                is_hls = (proto == "hls");
            }
        }
    }
    if (transcode_url.empty()) {
        return make_error(ErrorCode::UnsupportedFormat, "SoundCloud track has no public stream");
    }

    std::string cid = resolve_soundcloud_client_id(html, stop);
    if (cid.empty()) {
        return make_error(ErrorCode::ParseError, "Could not discover SoundCloud public client_id");
    }

    std::string resolve_url = transcode_url + (transcode_url.find('?') == std::string::npos ? "?" : "&") +
                              "client_id=" + cid;
    auto stream_resp = http_.get(resolve_url, {}, stop);
    if (!stream_resp || stream_resp->status_code < 200 || stream_resp->status_code >= 300) {
        return make_error(ErrorCode::HttpError, "SoundCloud stream resolve failed");
    }
    nlohmann::json sj = nlohmann::json::parse(stream_resp->body, nullptr, false);
    std::string media_url = sj.is_object() ? sj.value("url", std::string{}) : std::string{};
    if (media_url.empty()) {
        return make_error(ErrorCode::ParseError, "Empty SoundCloud stream URL");
    }

    MediaInfo info;
    info.id = make_stable_id("sc", resp->effective_url.empty() ? url : std::string_view(resp->effective_url));
    info.title = sound->value("title", std::string("SoundCloud Track"));
    if (sound->contains("user") && (*sound)["user"].is_object()) {
        info.author = (*sound)["user"].value("username", std::string("SoundCloud"));
    } else {
        info.author = "SoundCloud";
    }
    info.duration_seconds = sound->value("duration", static_cast<std::uint64_t>(0)) / 1000ULL;
    info.thumbnail_url = sound->value("artwork_url", std::string{});
    auto large_pos = info.thumbnail_url.find("-large.");
    if (large_pos != std::string::npos) info.thumbnail_url.replace(large_pos, 7, "-t500x500.");
    info.source_url = resp->effective_url.empty() ? std::string(url) : resp->effective_url;
    info.extractor_name = "SoundCloud";

    MediaFormat fmt;
    fmt.itag = 9001;
    fmt.url = media_url;
    fmt.mime_type = is_hls ? "application/x-mpegURL" : "audio/mpeg";
    fmt.container = is_hls ? "m4a" : "mp3";
    fmt.audio_codec = is_hls ? "aac" : "mp3";
    fmt.quality_label = is_hls ? "Audio HLS" : "Audio MP3";
    fmt.bitrate = 128000;
    fmt.content_length = info.duration_seconds * 16000ULL;
    fmt.has_video = false;
    fmt.has_audio = true;
    fmt.manifest_kind = is_hls ? ManifestKind::HlsM3u8 : ManifestKind::None;
    fmt.user_agent_override = std::string(kBrowserUa);
    info.formats.push_back(std::move(fmt));
    return info;
}

Result<MediaInfo> SocialMediaExtractor::extract_bandcamp(std::string_view url, std::stop_token stop) {
    auto resp = http_.get(std::string(url), {}, stop);
    if (!resp) return make_error(resp.error().code, resp.error().message);
    if (resp->status_code < 200 || resp->status_code >= 300) {
        return make_error(ErrorCode::HttpError, "Bandcamp HTTP " + std::to_string(resp->status_code));
    }
    auto parsed = parse_bandcamp_html(resp->body, resp->effective_url.empty() ? url : std::string_view(resp->effective_url));
    if (!parsed) return make_error(ErrorCode::ParseError, "No public playable Bandcamp track found");
    return *parsed;
}

Result<MediaInfo> SocialMediaExtractor::extract_twitter_x(std::string_view url, std::stop_token stop) {
    std::string s(url);
    std::regex id_re(R"(/status/(\d{10,22}))");
    std::smatch m;
    if (!std::regex_search(s, m, id_re) || m.size() < 2) {
        return make_error(ErrorCode::InvalidArgument, "Could not find X/Twitter status ID");
    }
    const std::string tweet_id = m[1].str();
    auto resp = http_.get("https://api.fxtwitter.com/status/" + tweet_id, {}, stop);
    if (resp && resp->status_code >= 200 && resp->status_code < 300) {
        if (auto parsed = parse_twitter_fx_json(resp->body, url)) {
            return *parsed;
        }
    }
    return make_error(ErrorCode::HttpError, "Could not extract public video from X/Twitter post");
}

Result<MediaInfo> SocialMediaExtractor::extract_reddit(std::string_view url, std::stop_token stop) {
    HttpRequest r;
    r.url = std::string(url);
    r.user_agent_override = "windows:com.velox.studio:v5.0 (by /u/velox_open_client)";
    auto redir = http_.request(r, stop);
    std::string canonical = (redir && !redir->effective_url.empty()) ? redir->effective_url : std::string(url);
    auto qpos = canonical.find('?');
    if (qpos != std::string::npos) canonical.resize(qpos);
    while (!canonical.empty() && canonical.back() == '/') canonical.pop_back();
    std::string json_url = canonical.ends_with(".json") ? (canonical + "?raw_json=1") : (canonical + ".json?raw_json=1");

    HttpRequest jr;
    jr.url = json_url;
    jr.user_agent_override = "windows:com.velox.studio:v5.0 (by /u/velox_open_client)";
    auto jresp = http_.request(jr, stop);
    if (!jresp || jresp->status_code < 200 || jresp->status_code >= 300) {
        return make_error(ErrorCode::HttpError, "Reddit JSON HTTP error");
    }

    auto initial = parse_reddit_json(jresp->body, canonical);
    if (!initial) return make_error(ErrorCode::ParseError, "No video found in this Reddit post");

    std::string audio_url;
    if (!initial->formats.empty() && initial->formats[0].url.find("v.redd.it/") != std::string::npos) {
        auto slash = initial->formats[0].url.rfind('/');
        std::string base = initial->formats[0].url.substr(0, slash);
        for (const char* cand : {"CMAF_AUDIO_128.mp4", "DASH_AUDIO_128.mp4", "DASH_AUDIO_64.mp4", "DASH_audio.mp4"}) {
            std::string test_url = base + "/" + cand;
            auto p = http_.probe(test_url, {}, stop, std::string(kBrowserUa), false);
            if (p && p->status_code >= 200 && p->status_code < 300) {
                audio_url = test_url;
                break;
            }
        }
    }
    if (!audio_url.empty()) {
        if (auto with_audio = parse_reddit_json(jresp->body, canonical, audio_url)) {
            return *with_audio;
        }
    }
    return *initial;
}

Result<MediaInfo> SocialMediaExtractor::extract_tiktok(std::string_view url, std::stop_token stop) {
    std::string encoded = HttpClient::url_encode(url);
    auto resp = http_.get("https://www.tikwm.com/api/?url=" + encoded + "&hd=1", {}, stop);
    if (!resp || resp->status_code < 200 || resp->status_code >= 300) {
        return make_error(ErrorCode::HttpError, "TikTok resolve failed");
    }
    nlohmann::json root = nlohmann::json::parse(resp->body, nullptr, false);
    if (!root.is_object() || root.value("code", -1) != 0 || !root.contains("data") || !root["data"].is_object()) {
        return make_error(ErrorCode::ParseError, "TikTok video unavailable or private");
    }
    const auto& data = root["data"];
    MediaInfo info;
    info.id = make_stable_id("tt", url);
    info.title = data.value("title", std::string("TikTok Video"));
    if (info.title.empty()) info.title = "TikTok Video";
    if (info.title.size() > 120) info.title.resize(120);
    info.author = (data.contains("author") && data["author"].is_object())
        ? data["author"].value("nickname", std::string("TikTok"))
        : std::string("TikTok");
    info.duration_seconds = data.value("duration", static_cast<std::uint64_t>(0));
    info.thumbnail_url = data.value("cover", std::string{});
    info.source_url = std::string(url);
    info.extractor_name = "TikTok";

    std::string hd = data.value("hdplay", std::string{});
    std::string sd = data.value("play", std::string{});
    std::string music = data.value("music", std::string{});

    if (hd.starts_with("http")) {
        MediaFormat f;
        f.itag = 9401;
        f.url = hd;
        f.mime_type = "video/mp4";
        f.container = "mp4";
        f.video_codec = "avc1";
        f.audio_codec = "mp4a";
        f.width = 1080;
        f.height = 1920;
        f.fps = 30;
        f.quality_label = "1080p HD";
        f.content_length = data.value("hd_size", static_cast<std::uint64_t>(0));
        f.has_video = true;
        f.has_audio = true;
        f.user_agent_override = std::string(kBrowserUa);
        info.formats.push_back(std::move(f));
    }
    if (sd.starts_with("http") && sd != hd) {
        MediaFormat f;
        f.itag = 9402;
        f.url = sd;
        f.mime_type = "video/mp4";
        f.container = "mp4";
        f.video_codec = "avc1";
        f.audio_codec = "mp4a";
        f.width = 720;
        f.height = 1280;
        f.fps = 30;
        f.quality_label = "720p";
        f.content_length = data.value("size", static_cast<std::uint64_t>(0));
        f.has_video = true;
        f.has_audio = true;
        f.user_agent_override = std::string(kBrowserUa);
        info.formats.push_back(std::move(f));
    }
    if (music.starts_with("http")) {
        MediaFormat f;
        f.itag = 9403;
        f.url = music;
        f.mime_type = "audio/mpeg";
        f.container = "mp3";
        f.audio_codec = "mp3";
        f.bitrate = 128000;
        f.quality_label = "Audio MP3";
        f.has_video = false;
        f.has_audio = true;
        f.user_agent_override = std::string(kBrowserUa);
        info.formats.push_back(std::move(f));
    }
    if (info.formats.empty()) return make_error(ErrorCode::ParseError, "No playable TikTok stream found");
    return info;
}

} // namespace media::core
