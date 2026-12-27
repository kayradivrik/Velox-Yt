#include "core/extractor.hpp"
#include "core/social_extractors.hpp"
#include "core/logger.hpp"

#include <nlohmann/json.hpp>

#include <algorithm>
#include <cctype>
#include <chrono>
#include <cstdlib>
#include <format>
#include <fstream>
#include <functional>
#include <mutex>
#include <regex>
#include <set>
#include <sstream>

namespace media::core {

using json = nlohmann::json;

namespace {

std::string to_lower(std::string_view s) {
    std::string out;
    out.reserve(s.size());
    for (unsigned char c : s) {
        out.push_back(static_cast<char>(std::tolower(c)));
    }
    return out;
}

std::string html_unescape(std::string_view input) {
    std::string out(input);
    const std::pair<std::string_view, std::string_view> replacements[] = {
        {"&amp;", "&"},
        {"&quot;", "\""},
        {"&#39;", "'"},
        {"&apos;", "'"},
        {"&lt;", "<"},
        {"&gt;", ">"},
        {"\\u0026", "&"},
        {"\\/", "/"}
    };
    for (const auto& [from, to] : replacements) {
        std::size_t pos = 0;
        while ((pos = out.find(from, pos)) != std::string::npos) {
            out.replace(pos, from.size(), to);
            pos += to.size();
        }
    }
    return out;
}

void parse_mime_type(std::string_view mime_full,
                     std::string& container,
                     std::string& vcodec,
                     std::string& acodec,
                     bool& has_video,
                     bool& has_audio) {
    const auto lower = to_lower(mime_full);
    const auto semi = lower.find(';');
    const auto base = (semi == std::string::npos) ? lower : lower.substr(0, semi);

    const bool is_video = base.starts_with("video/");
    const bool is_audio = base.starts_with("audio/");

    const auto slash = base.find('/');
    if (slash != std::string::npos) {
        container = base.substr(slash + 1);
        if (container == "mp4" && is_audio) {
            container = "m4a";
        } else if (container == "x-matroska") {
            container = "mkv";
        }
    }

    std::string codecs_str;
    if (auto cpos = lower.find("codecs=\""); cpos != std::string::npos) {
        cpos += 8;
        if (auto cend = lower.find('"', cpos); cend != std::string::npos) {
            codecs_str = lower.substr(cpos, cend - cpos);
        }
    }

    if (!codecs_str.empty()) {
        const auto comma = codecs_str.find(',');
        if (comma != std::string::npos) {
            vcodec = codecs_str.substr(0, comma);
            acodec = codecs_str.substr(comma + 1);
            while (!acodec.empty() && acodec.front() == ' ') acodec.erase(acodec.begin());
            has_video = true;
            has_audio = true;
        } else {
            if (is_video) {
                vcodec = codecs_str;
                has_video = true;
            } else if (is_audio) {
                acodec = codecs_str;
                has_audio = true;
            }
        }
    } else {
        has_video = is_video;
        has_audio = is_audio;
    }
}

std::optional<std::string> extract_json_object_after(std::string_view text, std::string_view marker) {
    const auto pos = text.find(marker);
    if (pos == std::string_view::npos) {
        return std::nullopt;
    }
    const auto brace = text.find('{', pos + marker.size());
    if (brace == std::string_view::npos) {
        return std::nullopt;
    }

    int depth = 0;
    bool in_str = false;
    bool escaped = false;
    for (std::size_t i = brace; i < text.size(); ++i) {
        const char c = text[i];
        if (escaped) {
            escaped = false;
            continue;
        }
        if (in_str) {
            if (c == '\\') escaped = true;
            else if (c == '"') in_str = false;
            continue;
        }
        if (c == '"') in_str = true;
        else if (c == '{') ++depth;
        else if (c == '}') {
            --depth;
            if (depth == 0) {
                return std::string(text.substr(brace, i - brace + 1));
            }
        }
    }
    return std::nullopt;
}

std::string resolve_relative_url(std::string_view base_url, std::string_view candidate) {
    if (candidate.starts_with("http://") || candidate.starts_with("https://")) {
        return std::string(candidate);
    }
    const auto scheme_end = base_url.find("://");
    if (scheme_end == std::string_view::npos) {
        return std::string(candidate);
    }
    const auto scheme = base_url.substr(0, scheme_end);
    if (candidate.starts_with("//")) {
        return std::format("{}:{}", scheme, candidate);
    }
    const auto host_start = scheme_end + 3;
    const auto path_start = base_url.find('/', host_start);
    const auto origin = (path_start == std::string_view::npos)
                            ? base_url
                            : base_url.substr(0, path_start);
    if (candidate.starts_with("/")) {
        return std::format("{}{}", origin, candidate);
    }
    const auto last_slash = base_url.rfind('/');
    if (last_slash != std::string_view::npos && last_slash > host_start) {
        return std::format("{}{}", base_url.substr(0, last_slash + 1), candidate);
    }
    return std::format("{}/{}", origin, candidate);
}

int codec_preference_score(const MediaFormat& fmt) {
    // Prefer widely compatible H.264/MP4, then VP9, then AV1 (or tie-break by bitrate)
    if (fmt.video_codec.starts_with("avc1")) return 30;
    if (fmt.video_codec.starts_with("vp9") || fmt.video_codec.starts_with("vp09")) return 20;
    if (fmt.video_codec.starts_with("av01")) return 15;
    return 10;
}

int audio_codec_score(const MediaFormat& fmt, bool prefer_mp4) {
    int score = 0;
    if (prefer_mp4 && (fmt.container == "m4a" || fmt.audio_codec.starts_with("mp4a"))) {
        score += 50;
    } else if (!prefer_mp4 && (fmt.container == "webm" || fmt.audio_codec.starts_with("opus"))) {
        score += 50;
    }
    if (fmt.audio_codec.starts_with("mp4a")) score += 20;
    if (fmt.audio_codec.starts_with("opus")) score += 25;
    return score;
}

} // namespace

std::vector<std::size_t> parse_playlist_items(std::string_view spec, std::size_t total_count) {
    std::vector<std::size_t> result;
    if (total_count == 0) return result;
    if (spec.empty()) {
        result.reserve(total_count);
        for (std::size_t i = 0; i < total_count; ++i) result.push_back(i);
        return result;
    }

    std::set<std::size_t> seen;
    std::string s(spec);
    std::stringstream ss(s);
    std::string token;
    while (std::getline(ss, token, ',')) {
        const auto dash = token.find('-');
        try {
            if (dash == std::string::npos) {
                const long idx = std::stol(token);
                if (idx >= 1 && static_cast<std::size_t>(idx) <= total_count) {
                    const std::size_t z = static_cast<std::size_t>(idx - 1);
                    if (seen.insert(z).second) result.push_back(z);
                }
            } else {
                const std::string a_str = token.substr(0, dash);
                const std::string b_str = token.substr(dash + 1);
                const std::size_t start = a_str.empty() ? 1 : static_cast<std::size_t>(std::max(1L, std::stol(a_str)));
                const std::size_t end = b_str.empty() ? total_count
                    : std::min<std::size_t>(total_count, static_cast<std::size_t>(std::max(1L, std::stol(b_str))));
                for (std::size_t i = start; i <= end; ++i) {
                    const std::size_t z = i - 1;
                    if (seen.insert(z).second) result.push_back(z);
                }
            }
        } catch (...) {}
    }
    return result;
}

std::vector<ChapterMark> parse_chapters_from_description(std::string_view description,
                                                         std::uint64_t duration_seconds) {
    std::vector<ChapterMark> chapters;
    if (description.empty()) return chapters;

    // Match lines like "0:00 Intro", "01:23 - Main Topic", "[1:02:30] Finale"
    static const std::regex kLineTs(
        R"(^\s*[\[\(]?(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[\]\)]?\s*[-–—:|]*\s*(.+?)\s*$)");

    std::istringstream iss{std::string(description)};
    std::string line;
    std::smatch m;
    while (std::getline(iss, line)) {
        if (std::regex_match(line, m, kLineTs) && m.size() >= 5) {
            const std::uint64_t hrs = m[1].matched ? std::stoull(m[1].str()) : 0ULL;
            const std::uint64_t mins = std::stoull(m[2].str());
            const std::uint64_t secs = std::stoull(m[3].str());
            if (mins >= 60 || secs >= 60) continue;
            const std::uint64_t start_ms = (hrs * 3600ULL + mins * 60ULL + secs) * 1000ULL;
            const std::string title = m[4].str();
            if (!title.empty()) {
                chapters.push_back(ChapterMark{title, start_ms, 0});
            }
        }
    }

    if (chapters.size() < 2) {
        chapters.clear();
        return chapters;
    }

    std::sort(chapters.begin(), chapters.end(),
              [](const ChapterMark& a, const ChapterMark& b) { return a.start_ms < b.start_ms; });

    const std::uint64_t total_ms = duration_seconds * 1000ULL;
    for (std::size_t i = 0; i < chapters.size(); ++i) {
        if (i + 1 < chapters.size()) {
            chapters[i].end_ms = chapters[i + 1].start_ms;
        } else {
            chapters[i].end_ms = (total_ms > chapters[i].start_ms)
                ? total_ms
                : (chapters[i].start_ms + 1000ULL);
        }
    }
    return chapters;
}

std::optional<QualityPreference> parse_quality_preference(std::string_view s) {
    const auto low = to_lower(s);
    if (low == "1080p" || low == "1080" || low == "fhd" || low == "default") return QualityPreference::P1080;
    if (low == "best" || low == "max" || low == "full" || low == "highest") return QualityPreference::Best;
    if (low == "2160p" || low == "2160" || low == "4k") return QualityPreference::P2160;
    if (low == "1440p" || low == "1440" || low == "2k") return QualityPreference::P1440;
    if (low == "720p" || low == "720" || low == "hd") return QualityPreference::P720;
    if (low == "480p" || low == "480") return QualityPreference::P480;
    if (low == "360p" || low == "360") return QualityPreference::P360;
    if (low == "audio" || low == "audio-only" || low == "mp3" || low == "m4a") return QualityPreference::AudioOnly;
    return std::nullopt;
}

std::string sanitize_filename(std::string_view raw) {
    std::string out;
    out.reserve(raw.size());
    for (unsigned char c : raw) {
        if (c < 0x20 || c == '<' || c == '>' || c == ':' || c == '"' ||
            c == '/' || c == '\\' || c == '|' || c == '?' || c == '*') {
            out.push_back('_');
        } else {
            out.push_back(static_cast<char>(c));
        }
    }
    while (!out.empty() && (out.back() == ' ' || out.back() == '.')) {
        out.pop_back();
    }
    if (out.empty()) {
        out = "media_download";
    }
    if (out.size() > 140) {
        std::size_t cut = 140;
        // Never slice through the middle of a multi-byte UTF-8 sequence (e.g. Turkish ğ/ş/ı/ü/ö/ç)
        while (cut > 0 && (static_cast<unsigned char>(out[cut]) & 0xC0) == 0x80) {
            --cut;
        }
        out.resize(cut);
        while (!out.empty() && (out.back() == ' ' || out.back() == '.')) {
            out.pop_back();
        }
    }
    if (out.empty()) {
        out = "media_download";
    }
    return out;
}

std::string format_filename_template(std::string_view tmpl,
                                     std::string_view title,
                                     std::string_view channel,
                                     std::string_view resolution,
                                     std::string_view video_id) {
    std::string out = tmpl.empty() ? std::string("{title}") : std::string(tmpl);
    auto replace_all = [&](std::string_view key, std::string_view val) {
        std::size_t pos = 0;
        while ((pos = out.find(key, pos)) != std::string::npos) {
            out.replace(pos, key.size(), val);
            pos += val.size();
        }
    };
    replace_all("{title}", title.empty() ? std::string_view("media_download") : title);
    replace_all("{channel}", channel);
    replace_all("{resolution}", resolution);
    replace_all("{id}", video_id);

    // Clean up empty bracket placeholders or leading separators when optional metadata is missing
    for (std::string_view empty_tok : {" []", "[]", " ()", "()"}) {
        std::size_t pos = 0;
        while ((pos = out.find(empty_tok, pos)) != std::string::npos) {
            out.erase(pos, empty_tok.size());
        }
    }
    while (!out.empty() && (out.front() == ' ' || out.front() == '-')) {
        out.erase(out.begin());
    }
    while (!out.empty() && (out.back() == ' ' || out.back() == '-')) {
        out.pop_back();
    }
    return sanitize_filename(out);
}

std::filesystem::path utf8_to_path(std::string_view utf8) {
    return std::filesystem::path(
        std::u8string(reinterpret_cast<const char8_t*>(utf8.data()), utf8.size()));
}

std::string path_to_utf8(const std::filesystem::path& p) {
    const auto u8 = p.u8string();
    return std::string(reinterpret_cast<const char*>(u8.data()), u8.size());
}

Result<SelectedStreams> MediaInfo::select_streams(QualityPreference pref,
                                                  std::string_view preferred_codec) const {
    if (formats.empty()) {
        return make_error(ErrorCode::NotFound, "No downloadable media formats found");
    }

    auto pick_best_audio = [&](bool prefer_mp4) -> std::optional<MediaFormat> {
        std::optional<MediaFormat> best;
        for (const auto& f : formats) {
            if (!f.has_audio || f.has_video) continue;
            if (!best) {
                best = f;
                continue;
            }
            const int s_new = audio_codec_score(f, prefer_mp4);
            const int s_old = audio_codec_score(*best, prefer_mp4);
            if (s_new != s_old ? (s_new > s_old) : (f.bitrate > best->bitrate)) {
                best = f;
            }
        }
        return best;
    };

    if (pref == QualityPreference::AudioOnly) {
        if (auto audio = pick_best_audio(true)) {
            SelectedStreams sel;
            sel.audio = *audio;
            sel.needs_muxing = false;
            sel.output_extension = audio->container.empty() ? "m4a" : audio->container;
            return sel;
        }
        // Fallback to any format with audio
        for (const auto& f : formats) {
            if (f.has_audio) {
                SelectedStreams sel;
                sel.audio = f;
                sel.needs_muxing = false;
                sel.output_extension = f.container.empty() ? "mp4" : f.container;
                return sel;
            }
        }
        return make_error(ErrorCode::NotFound, "No audio stream available");
    }

    int max_height = 99999;
    switch (pref) {
        case QualityPreference::Best:  max_height = 99999; break;
        case QualityPreference::P2160: max_height = 2160; break;
        case QualityPreference::P1440: max_height = 1440; break;
        case QualityPreference::P1080: max_height = 1080; break;
        case QualityPreference::P720:  max_height = 720; break;
        case QualityPreference::P480:  max_height = 480; break;
        case QualityPreference::P360:  max_height = 360; break;
        case QualityPreference::AudioOnly: break;
    }

    // Rank video candidates (preferring <= max_height, then highest height, fps, codec, bitrate)
    std::vector<const MediaFormat*> video_candidates;
    for (const auto& f : formats) {
        if (f.has_video) {
            video_candidates.push_back(&f);
        }
    }

    if (video_candidates.empty()) {
        // Audio-only fallback
        if (auto audio = pick_best_audio(true)) {
            SelectedStreams sel;
            sel.audio = *audio;
            sel.needs_muxing = false;
            sel.output_extension = audio->container.empty() ? "m4a" : audio->container;
            return sel;
        }
        return make_error(ErrorCode::NotFound, "No video or audio streams available");
    }

    auto within_cap = [&](const MediaFormat* f) {
        return f->height == 0 || f->height <= max_height;
    };

    std::vector<const MediaFormat*> filtered;
    for (const auto* f : video_candidates) {
        if (within_cap(f)) {
            filtered.push_back(f);
        }
    }
    if (filtered.empty()) {
        filtered = video_candidates;
    }

    const auto pref_codec_low = to_lower(preferred_codec);
    auto preferred_codec_bonus = [&](const MediaFormat& f) -> int {
        if (pref_codec_low == "h264" || pref_codec_low == "h.264" || pref_codec_low == "avc") {
            return f.video_codec.starts_with("avc1") ? 100 : 0;
        }
        if (pref_codec_low == "vp9") {
            return (f.video_codec.starts_with("vp9") || f.video_codec.starts_with("vp09")) ? 100 : 0;
        }
        if (pref_codec_low == "av1") {
            return f.video_codec.starts_with("av01") ? 100 : 0;
        }
        return 0;
    };

    auto best_it = std::max_element(filtered.begin(), filtered.end(),
        [&](const MediaFormat* a, const MediaFormat* b) {
            if (a->height != b->height) return a->height < b->height;
            const int pa = preferred_codec_bonus(*a);
            const int pb = preferred_codec_bonus(*b);
            if (pa != pb) return pa < pb;
            if (a->fps != b->fps) return a->fps < b->fps;
            const int ca = codec_preference_score(*a);
            const int cb = codec_preference_score(*b);
            if (ca != cb) return ca < cb;
            return a->bitrate < b->bitrate;
        });

    const MediaFormat chosen_video = **best_it;
    SelectedStreams sel;
    sel.video = chosen_video;

    if (chosen_video.has_audio) {
        sel.needs_muxing = false;
        sel.output_extension = chosen_video.container.empty() ? "mp4" : chosen_video.container;
        return sel;
    }

    const bool prefer_mp4 = (chosen_video.container == "mp4");
    auto chosen_audio = pick_best_audio(prefer_mp4);
    if (!chosen_audio) {
        // Video-only stream with no separate audio found
        sel.needs_muxing = false;
        sel.output_extension = chosen_video.container.empty() ? "mp4" : chosen_video.container;
        return sel;
    }

    sel.audio = *chosen_audio;
    sel.needs_muxing = true;

    // Pick container that natively supports both selected codecs
    if (chosen_video.container == "mp4" && chosen_audio->container == "m4a") {
        sel.output_extension = "mp4";
    } else if (chosen_video.container == "webm" && chosen_audio->container == "webm") {
        sel.output_extension = "webm";
    } else {
        sel.output_extension = "mkv";
    }

    return sel;
}

std::vector<QualityOption> MediaInfo::build_quality_options(
    bool audio_only,
    std::string_view container_filter,
    std::string_view codec_filter) const {

    auto pretty_vcodec = [](std::string_view c) -> std::string {
        if (c.starts_with("avc1")) return "H.264";
        if (c.starts_with("vp9") || c.starts_with("vp09")) return "VP9";
        if (c.starts_with("av01")) return "AV1";
        return c.empty() ? "VIDEO" : std::string(c);
    };
    auto pretty_acodec = [](std::string_view c) -> std::string {
        if (c.starts_with("mp4a")) return "AAC";
        if (c.starts_with("opus")) return "OPUS";
        return c.empty() ? "AUDIO" : std::string(c);
    };

    const auto cfilt = to_lower(container_filter);
    const auto vfilt = to_lower(codec_filter);

    auto pick_audio = [&](bool prefer_mp4) -> std::optional<MediaFormat> {
        std::optional<MediaFormat> best;
        for (const auto& f : formats) {
            if (!f.has_audio || f.has_video) continue;
            if (!best) { best = f; continue; }
            const int sn = audio_codec_score(f, prefer_mp4);
            const int so = audio_codec_score(*best, prefer_mp4);
            if (sn != so ? (sn > so) : (f.bitrate > best->bitrate)) best = f;
        }
        return best;
    };

    std::vector<QualityOption> options;

    if (audio_only) {
        std::vector<const MediaFormat*> audios;
        for (const auto& f : formats) {
            if (!f.has_audio) continue;
            if (f.has_video) continue;
            if (cfilt == "mp4" || cfilt == "m4a") {
                if (f.container != "m4a" && !f.audio_codec.starts_with("mp4a")) continue;
            } else if (cfilt == "webm" || cfilt == "opus") {
                if (f.container != "webm" && !f.audio_codec.starts_with("opus")) continue;
            }
            audios.push_back(&f);
        }
        std::sort(audios.begin(), audios.end(), [](const MediaFormat* a, const MediaFormat* b) {
            return a->bitrate > b->bitrate;
        });
        for (const auto* a : audios) {
            QualityOption opt;
            const auto kbps = a->bitrate / 1000;
            opt.label = kbps > 0 ? std::format("{} kbps", kbps) : "Original Audio";
            opt.badge = options.empty() ? "HIGHEST" : "";
            opt.container = a->container.empty() ? "m4a" : a->container;
            opt.audio_codec = pretty_acodec(a->audio_codec);
            opt.estimated_bytes = a->content_length;
            opt.streams.audio = *a;
            opt.streams.needs_muxing = false;
            opt.streams.output_extension = opt.container;
            options.push_back(std::move(opt));
        }
        if (options.empty()) {
            if (auto sel = select_streams(QualityPreference::AudioOnly)) {
                QualityOption opt;
                opt.label = "Default Audio";
                opt.badge = "AUTO";
                opt.container = sel->output_extension;
                opt.audio_codec = sel->audio ? pretty_acodec(sel->audio->audio_codec) : "AUDIO";
                opt.estimated_bytes = sel->audio ? sel->audio->content_length : 0;
                opt.streams = *sel;
                options.push_back(std::move(opt));
            }
        }
        return options;
    }

    // Group video streams by height (resolution tier), keeping best candidate per tier
    std::map<int, const MediaFormat*, std::greater<int>> best_by_height;
    for (const auto& f : formats) {
        if (!f.has_video) continue;

        if (cfilt == "mp4" && f.container != "mp4") continue;
        if (cfilt == "webm" && f.container != "webm") continue;

        const auto vc = to_lower(pretty_vcodec(f.video_codec));
        if (vfilt == "h.264" || vfilt == "h264" || vfilt == "avc") {
            if (vc != "h.264") continue;
        } else if (vfilt == "vp9") {
            if (vc != "vp9") continue;
        } else if (vfilt == "av1") {
            if (vc != "av1") continue;
        }

        const int h = f.height > 0 ? f.height : 720;
        auto it = best_by_height.find(h);
        if (it == best_by_height.end()) {
            best_by_height[h] = &f;
        } else {
            const MediaFormat* prev = it->second;
            const bool better =
                (f.fps != prev->fps) ? (f.fps > prev->fps) :
                (codec_preference_score(f) != codec_preference_score(*prev))
                    ? (codec_preference_score(f) > codec_preference_score(*prev))
                    : (f.bitrate > prev->bitrate);
            if (better) {
                it->second = &f;
            }
        }
    }

    for (const auto& [h, vf] : best_by_height) {
        QualityOption opt;
        if (h >= 2160) { opt.label = "2160p"; opt.badge = "4K UHD"; }
        else if (h >= 1440) { opt.label = "1440p"; opt.badge = "2K QHD"; }
        else if (h == 1080) { opt.label = "1080p"; opt.badge = "RECOMMENDED"; }
        else { opt.label = std::format("{}p", h); }

        opt.width = vf->width;
        opt.height = vf->height;
        opt.fps = vf->fps;
        opt.video_codec = pretty_vcodec(vf->video_codec);

        SelectedStreams sel;
        sel.video = *vf;
        if (vf->has_audio) {
            sel.needs_muxing = false;
            sel.output_extension = vf->container.empty() ? "mp4" : vf->container;
            opt.audio_codec = pretty_acodec(vf->audio_codec);
            opt.estimated_bytes = vf->content_length;
        } else {
            const bool prefer_mp4 = (vf->container == "mp4");
            if (auto af = pick_audio(prefer_mp4)) {
                sel.audio = *af;
                sel.needs_muxing = true;
                opt.audio_codec = pretty_acodec(af->audio_codec);
                opt.estimated_bytes = vf->content_length + af->content_length;
                if (cfilt == "mkv") {
                    sel.output_extension = "mkv";
                } else if (vf->container == "mp4" && af->container == "m4a") {
                    sel.output_extension = "mp4";
                } else if (vf->container == "webm" && af->container == "webm") {
                    sel.output_extension = "webm";
                } else {
                    sel.output_extension = "mkv";
                }
            } else {
                sel.needs_muxing = false;
                sel.output_extension = vf->container.empty() ? "mp4" : vf->container;
                opt.estimated_bytes = vf->content_length;
            }
        }

        opt.container = sel.output_extension;
        opt.streams = std::move(sel);
        options.push_back(std::move(opt));
    }

    return options;
}

// ============================================================================
// YouTubeExtractor
// ============================================================================

YouTubeExtractor::YouTubeExtractor(const HttpClient& http) : http_(http) {}

std::optional<std::string> YouTubeExtractor::extract_video_id(std::string_view url) {
    static const std::vector<std::regex> kPatterns = {
        std::regex(R"((?:youtube\.com|music\.youtube\.com)/watch\?(?:[^#]*&)?v=([a-zA-Z0-9_-]{11}))"),
        std::regex(R"(youtu\.be/([a-zA-Z0-9_-]{11}))"),
        std::regex(R"(youtube\.com/(?:shorts|embed|live|v)/([a-zA-Z0-9_-]{11}))")
    };
    const std::string s(url);
    std::smatch m;
    for (const auto& pat : kPatterns) {
        if (std::regex_search(s, m, pat) && m.size() >= 2) {
            return m[1].str();
        }
    }
    return std::nullopt;
}

std::optional<std::string> YouTubeExtractor::extract_playlist_id(std::string_view url) {
    static const std::regex kListPat(R"([?&]list=([a-zA-Z0-9_-]{10,}))");
    std::string s(url);
    std::smatch m;
    if (std::regex_search(s, m, kListPat) && m.size() >= 2) {
        return m[1].str();
    }
    return std::nullopt;
}

bool YouTubeExtractor::is_playlist_or_channel_url(std::string_view url) {
    const auto low = to_lower(url);
    if (low.find("youtube.com") == std::string::npos &&
        low.find("youtu.be") == std::string::npos) {
        return false;
    }
    if (low.find("/playlist?") != std::string::npos || extract_playlist_id(url).has_value()) {
        return true;
    }
    return low.find("youtube.com/@") != std::string::npos ||
           low.find("youtube.com/channel/") != std::string::npos ||
           low.find("youtube.com/c/") != std::string::npos ||
           low.find("youtube.com/user/") != std::string::npos;
}

Result<PlaylistInfo> YouTubeExtractor::extract_playlist(std::string_view url,
                                                        std::stop_token stop) {
    PlaylistInfo pl;
    std::set<std::string> seen_ids;

    // Recursive JSON walker for playlistVideoRenderer & videoRenderer objects
    std::function<void(const json&)> collect_videos = [&](const json& node) {
        if (node.is_object()) {
            auto extract_renderer = [&](const char* key) {
                if (node.contains(key) && node[key].is_object()) {
                    const auto& vr = node[key];
                    const std::string vid = vr.value("videoId", "");
                    if (vid.size() == 11 && seen_ids.insert(vid).second) {
                        std::string title = std::format("Video {}", vid);
                        if (vr.contains("title") && vr["title"].is_object()) {
                            const auto& t = vr["title"];
                            if (t.contains("simpleText") && t["simpleText"].is_string()) {
                                title = t["simpleText"].get<std::string>();
                            } else if (t.contains("runs") && t["runs"].is_array() && !t["runs"].empty()) {
                                title = t["runs"][0].value("text", title);
                            }
                        }
                        pl.entries.push_back(PlaylistEntry{
                            vid,
                            std::move(title),
                            std::format("https://www.youtube.com/watch?v={}", vid)
                        });
                    }
                }
            };
            extract_renderer("playlistVideoRenderer");
            extract_renderer("playlistPanelVideoRenderer");
            extract_renderer("videoRenderer");
            extract_renderer("gridVideoRenderer");

            if (pl.title.empty() && node.contains("playlistMetadataRenderer") &&
                node["playlistMetadataRenderer"].is_object()) {
                pl.title = node["playlistMetadataRenderer"].value("title", "");
            }
            if (pl.title.empty() && node.contains("channelMetadataRenderer") &&
                node["channelMetadataRenderer"].is_object()) {
                pl.title = node["channelMetadataRenderer"].value("title", "");
            }

            for (auto it = node.begin(); it != node.end(); ++it) {
                collect_videos(it.value());
            }
        } else if (node.is_array()) {
            for (const auto& el : node) {
                collect_videos(el);
            }
        }
    };

    // 1. If we have a playlist ID, query InnerTube browse API directly using live/cached WEB client version
    if (auto list_id = extract_playlist_id(url)) {
        pl.id = *list_id;
        const std::string visitor = fetch_visitor_data(stop);
        const std::string web_ver = active_web_browse_version(stop);
        json payload = {
            {"browseId", "VL" + *list_id},
            {"context", {
                {"client", {
                    {"clientName", "WEB"},
                    {"clientVersion", web_ver},
                    {"hl", "en"},
                    {"gl", "US"}
                }}
            }}
        };
        if (!visitor.empty()) {
            payload["context"]["client"]["visitorData"] = visitor;
        }
        auto res = http_.post_json(
            "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false",
            payload.dump(),
            {
                {"X-YouTube-Client-Name", "1"},
                {"X-YouTube-Client-Version", web_ver},
                {"Origin", "https://www.youtube.com"},
                {"Referer", "https://www.youtube.com/"}
            },
            stop);
        if (res && res->status_code == 200) {
            try {
                auto root = json::parse(res->body);
                collect_videos(root);
            } catch (...) {}
        }
    }

    // 2. Channel / Playlist HTML page fallback (extracts ytInitialData)
    if (pl.entries.empty()) {
        std::string target_url(url);
        const auto low = to_lower(target_url);
        if ((low.find("youtube.com/@") != std::string::npos ||
             low.find("youtube.com/channel/") != std::string::npos ||
             low.find("youtube.com/c/") != std::string::npos) &&
            low.find("/videos") == std::string::npos) {
            if (!target_url.ends_with('/')) target_url.push_back('/');
            target_url += "videos";
        }

        auto page = http_.get(
            target_url,
            {
                {"Accept-Language", "en-US,en;q=0.9"},
                {"Cookie", "CONSENT=YES+cb.20210328-17-p0.en+FX+478"}
            },
            stop);
        if (!page) return page.error();
        if (page->status_code != 200) {
            return make_error(ErrorCode::HttpError, "Failed to load YouTube playlist/channel page",
                              page->status_code);
        }

        auto init_json = extract_json_object_after(page->body, "var ytInitialData =");
        if (!init_json) {
            init_json = extract_json_object_after(page->body, "ytInitialData =");
        }
        if (init_json) {
            try {
                auto root = json::parse(*init_json);
                collect_videos(root);
            } catch (...) {}
        }
    }

    if (pl.entries.empty()) {
        return make_error(ErrorCode::NotFound, "No videos found in YouTube playlist or channel");
    }
    if (pl.title.empty()) {
        pl.title = pl.id.empty() ? "YouTube Channel" : std::format("Playlist {}", pl.id);
    }
    return pl;
}

bool YouTubeExtractor::can_handle(std::string_view url) const noexcept {
    return extract_video_id(url).has_value();
}

Result<void> YouTubeExtractor::ensure_player_loaded(std::string_view player_url,
                                                    std::stop_token stop) {
    std::string full_url = resolve_relative_url("https://www.youtube.com/", player_url);
    if (full_url == cached_player_url_ &&
        (decipherer_.has_signature_decipher() || decipherer_.has_n_transform())) {
        return ok();
    }

    auto res = http_.get(full_url, {}, stop);
    if (!res) {
        return res.error();
    }
    if (res->status_code != 200) {
        return make_error(ErrorCode::HttpError,
                          "Failed to fetch YouTube player script", res->status_code);
    }

    auto load_res = decipherer_.load_player_script(res->body);
    if (!load_res) {
        return load_res.error();
    }
    cached_player_url_ = std::move(full_url);
    return ok();
}

Result<MediaInfo> YouTubeExtractor::parse_player_response(const std::string& json_text,
                                                          std::string_view video_id,
                                                          std::optional<std::string> stream_ua,
                                                          std::stop_token stop) {
    json root;
    try {
        root = json::parse(json_text);
    } catch (const std::exception& ex) {
        return make_error(ErrorCode::ParseError,
                          std::format("Invalid YouTube player JSON: {}", ex.what()));
    }

    if (root.contains("playabilityStatus") && root["playabilityStatus"].is_object()) {
        const auto& ps = root["playabilityStatus"];
        const std::string status = ps.value("status", "");
        if (status != "OK") {
            const std::string reason = ps.value("reason", status);
            if (to_lower(reason).find("drm") != std::string::npos ||
                to_lower(reason).find("purchase") != std::string::npos) {
                return make_error(ErrorCode::DrmProtected,
                                  std::format("DRM/paid content is not supported: {}", reason));
            }
            return make_error(ErrorCode::ExtractionFailed,
                              std::format("YouTube playability status '{}': {}", status, reason));
        }
    }

    if (!root.contains("streamingData") || !root["streamingData"].is_object()) {
        return make_error(ErrorCode::ExtractionFailed, "Missing streamingData in YouTube response");
    }

    MediaInfo info;
    info.id = std::string(video_id);
    info.source_url = std::format("https://www.youtube.com/watch?v={}", video_id);
    info.extractor_name = "YouTube";

    if (root.contains("videoDetails") && root["videoDetails"].is_object()) {
        const auto& vd = root["videoDetails"];
        info.title = vd.value("title", std::format("youtube_{}", video_id));
        info.author = vd.value("author", "");
        info.description = vd.value("shortDescription", "");
        if (vd.contains("lengthSeconds") && vd["lengthSeconds"].is_string()) {
            try {
                info.duration_seconds = std::stoull(vd["lengthSeconds"].get<std::string>());
            } catch (...) {}
        }
        if (vd.contains("thumbnail") && vd["thumbnail"].is_object() &&
            vd["thumbnail"].contains("thumbnails") && vd["thumbnail"]["thumbnails"].is_array()) {
            int best_w = 0;
            for (const auto& t : vd["thumbnail"]["thumbnails"]) {
                if (!t.is_object()) continue;
                const int w = t.value("width", 0);
                const std::string turl = t.value("url", "");
                if (!turl.empty() && w >= best_w && w <= 1280) {
                    best_w = w;
                    info.thumbnail_url = turl;
                }
            }
        }
    }
    if (info.thumbnail_url.empty()) {
        info.thumbnail_url = std::format("https://i.ytimg.com/vi/{}/hqdefault.jpg", video_id);
    }

    // Parse video chapters from description timestamps
    info.chapters = parse_chapters_from_description(info.description, info.duration_seconds);

    // Extract available subtitle / caption tracks (as WebVTT)
    if (root.contains("captions") && root["captions"].is_object() &&
        root["captions"].contains("playerCaptionsTracklistRenderer") &&
        root["captions"]["playerCaptionsTracklistRenderer"].is_object()) {
        const auto& cap = root["captions"]["playerCaptionsTracklistRenderer"];
        if (cap.contains("captionTracks") && cap["captionTracks"].is_array()) {
            for (const auto& ct : cap["captionTracks"]) {
                if (!ct.is_object()) continue;
                std::string base_url = ct.value("baseUrl", "");
                if (base_url.empty()) continue;
                SubtitleTrack st;
                st.lang_code = ct.value("languageCode", "en");
                st.is_auto_generated = (ct.value("kind", "") == "asr");
                if (ct.contains("name") && ct["name"].is_object()) {
                    const auto& n = ct["name"];
                    if (n.contains("simpleText") && n["simpleText"].is_string()) {
                        st.name = n["simpleText"].get<std::string>();
                    } else if (n.contains("runs") && n["runs"].is_array() && !n["runs"].empty()) {
                        st.name = n["runs"][0].value("text", st.lang_code);
                    }
                }
                if (st.name.empty()) st.name = st.lang_code;
                st.url = HttpClient::replace_or_add_query_param(base_url, "fmt", "vtt");
                info.subtitles.push_back(std::move(st));
            }
        }
    }

    const auto& sd = root["streamingData"];
    if (sd.contains("hlsManifestUrl") && sd["hlsManifestUrl"].is_string()) {
        info.hls_manifest_url = sd["hlsManifestUrl"].get<std::string>();
        info.hls_user_agent = stream_ua;
    }
    bool found_drm_only = false;

    auto ingest_array = [&](const char* key) {
        if (!sd.contains(key) || !sd[key].is_array()) return;
        for (const auto& item : sd[key]) {
            if (!item.is_object()) continue;

            // Explicitly skip DRM-protected formats
            if (item.contains("drmFamilies") || item.value("isDrm", false)) {
                found_drm_only = true;
                continue;
            }

            MediaFormat fmt;
            fmt.itag = item.value("itag", 0);
            fmt.mime_type = item.value("mimeType", "");
            fmt.quality_label = item.value("qualityLabel", "");
            fmt.width = item.value("width", 0);
            fmt.height = item.value("height", 0);
            fmt.fps = item.value("fps", 0);
            fmt.bitrate = item.value("bitrate", 0ULL);
            if (item.contains("contentLength") && item["contentLength"].is_string()) {
                try {
                    fmt.content_length = std::stoull(item["contentLength"].get<std::string>());
                } catch (...) {}
            }
            parse_mime_type(fmt.mime_type, fmt.container, fmt.video_codec, fmt.audio_codec,
                            fmt.has_video, fmt.has_audio);

            if (item.contains("url") && item["url"].is_string()) {
                std::string raw_url = item["url"].get<std::string>();
                if (decipherer_.has_n_transform()) {
                    if (auto n_res = decipherer_.transform_stream_url_n(raw_url)) {
                        raw_url = std::move(*n_res);
                    }
                }
                fmt.url = std::move(raw_url);
            } else if (item.contains("signatureCipher") || item.contains("cipher")) {
                const std::string cipher = item.contains("signatureCipher")
                                               ? item["signatureCipher"].get<std::string>()
                                               : item["cipher"].get<std::string>();
                auto resolved = decipherer_.resolve_signature_cipher(cipher);
                if (!resolved) {
                    continue; // Skip if player JS wasn't loaded for this cipher
                }
                fmt.url = std::move(*resolved);
            } else {
                continue;
            }

            if (stream_ua.has_value()) {
                // Mobile InnerTube clients (IOS / ANDROID_VR / ANDROID): match UA strictly
                // and do NOT attach desktop browser Origin/Referer headers to googlevideo.com.
                fmt.user_agent_override = *stream_ua;
            } else {
                fmt.request_headers["Origin"] = "https://www.youtube.com";
                fmt.request_headers["Referer"] = "https://www.youtube.com/";
            }

            if (!fmt.url.empty()) {
                info.formats.push_back(std::move(fmt));
            }
        }
    };

    ingest_array("adaptiveFormats");
    ingest_array("formats");

    (void)stop;

    if (info.formats.empty()) {
        if (found_drm_only) {
            return make_error(ErrorCode::DrmProtected,
                              "All streams for this video are DRM-protected and cannot be downloaded");
        }
        return make_error(ErrorCode::ExtractionFailed,
                          "No usable non-DRM stream URLs found in player response");
    }

    return info;
}

// ============================================================================
// Self-Healing Evergreen Client Profile Engine (Remote clients.json + 24h Cache + Live Discovery)
// ============================================================================

namespace {

constexpr std::string_view kRemoteClientsManifestUrl =
    "https://raw.githubusercontent.com/kayradivrik/Velox-Yt/main/clients.json";

struct ProfileCacheState {
    std::mutex mutex;
    bool initialized{false};
    std::vector<YouTubeClientProfile> profiles;
    std::string web_browse_version{"2.20250925.01.00"};
    std::string preferred_client;
    std::chrono::steady_clock::time_point last_remote_attempt{};
};

ProfileCacheState& profile_cache() {
    static ProfileCacheState state;
    return state;
}

std::string parse_web_browse_version_from_json(std::string_view json_text) {
    try {
        auto j = json::parse(json_text);
        if (j.is_object()) {
            return j.value("web_browse_version", "");
        }
    } catch (...) {}
    return {};
}

void write_cache_file_atomic(const std::filesystem::path& target, std::string_view content) {
    std::error_code ec;
    if (target.has_parent_path()) {
        std::filesystem::create_directories(target.parent_path(), ec);
    }
    auto tmp = target;
    tmp += ".tmp";
    {
        std::ofstream out(tmp, std::ios::binary | std::ios::trunc);
        if (!out) return;
        out.write(content.data(), static_cast<std::streamsize>(content.size()));
        out.flush();
    }
    std::filesystem::rename(tmp, target, ec);
    if (ec) {
        std::filesystem::remove(target, ec);
        ec.clear();
        std::filesystem::rename(tmp, target, ec);
    }
}

void record_working_client(std::string_view client_name) {
    if (client_name.empty()) return;
    auto& st = profile_cache();
    std::scoped_lock lock(st.mutex);
    st.preferred_client = std::string(client_name);
}

} // namespace

std::filesystem::path YouTubeExtractor::default_profiles_cache_path() {
#ifdef _WIN32
    if (const char* appdata = std::getenv("APPDATA"); appdata && *appdata) {
        return std::filesystem::path(appdata) / "VELOX" / "clients_cache.json";
    }
#else
    if (const char* home = std::getenv("HOME"); home && *home) {
        return std::filesystem::path(home) / ".config" / "velox" / "clients_cache.json";
    }
#endif
    return std::filesystem::current_path() / "velox_clients_cache.json";
}

std::vector<YouTubeClientProfile> YouTubeExtractor::builtin_client_profiles() {
    return {
        YouTubeClientProfile{
            "IOS_PRODUCER", "0.147.945", "92",
            "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            "Apple", "iPhone16,2", "iPhone", "18.3.2.22D82", 0
        },
        YouTubeClientProfile{
            "VISIONOS", "1.02", "101",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            "Apple", "RealityDevice17,1", "visionOS", "26.5.23O471", 0
        },
        YouTubeClientProfile{
            "IOS", "20.10.4", "5",
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            "Apple", "iPhone16,2", "iPhone", "18.3.2.22D82", 0
        },
        YouTubeClientProfile{
            "TVHTML5", "7.20250923.13.00", "7",
            "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            "", "", "", "", 0
        },
        YouTubeClientProfile{
            "ANDROID", "21.26.364", "3",
            "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
            "", "", "Android", "11", 30
        }
    };
}

std::vector<YouTubeClientProfile> YouTubeExtractor::parse_client_profiles_json(std::string_view json_text) {
    std::vector<YouTubeClientProfile> out;
    json root;
    try {
        root = json::parse(json_text);
    } catch (...) {
        return out;
    }
    if (!root.is_object() || !root.contains("clients") || !root["clients"].is_array()) {
        return out;
    }
    for (const auto& item : root["clients"]) {
        if (!item.is_object()) continue;
        YouTubeClientProfile p;
        p.client_name = item.value("clientName", "");
        p.client_version = item.value("clientVersion", "");
        p.client_id = item.value("clientId", "");
        p.user_agent = item.value("userAgent", "");
        p.device_make = item.value("deviceMake", "");
        p.device_model = item.value("deviceModel", "");
        p.os_name = item.value("osName", "");
        p.os_version = item.value("osVersion", "");
        p.android_sdk_version = item.value("androidSdkVersion", 0);
        if (!p.client_name.empty() && !p.client_version.empty() &&
            !p.client_id.empty() && !p.user_agent.empty()) {
            out.push_back(std::move(p));
        }
    }
    return out;
}

std::optional<std::string> YouTubeExtractor::extract_live_client_version(std::string_view html) {
    static const std::regex kPatterns[] = {
        std::regex(R"re("INNERTUBE_CLIENT_VERSION"\s*:\s*"([0-9]+\.[0-9]+\.[0-9]+(?:\.[0-9]+)?)")re"),
        std::regex(R"re("INNERTUBE_CONTEXT_CLIENT_VERSION"\s*:\s*"([0-9]+\.[0-9]+\.[0-9]+(?:\.[0-9]+)?)")re"),
        std::regex(R"re("clientVersion"\s*:\s*"([0-9]+\.[0-9]+\.[0-9]+(?:\.[0-9]+)?)")re")
    };
    const std::string s(html);
    std::smatch m;
    for (const auto& pat : kPatterns) {
        if (std::regex_search(s, m, pat) && m.size() >= 2) {
            return m[1].str();
        }
    }
    return std::nullopt;
}

std::vector<YouTubeClientProfile> YouTubeExtractor::active_client_profiles(
    bool force_remote_refresh,
    std::stop_token stop) {
    auto& st = profile_cache();
    const auto now = std::chrono::steady_clock::now();

    bool need_fetch = false;
    {
        std::scoped_lock lock(st.mutex);
        if (!st.initialized) {
            st.profiles = builtin_client_profiles();
            // 0. Check permanent user-editable local override (%APPDATA%\VELOX\clients_override.json)
            //    so VELOX remains 100% operational 10+ years from now even with zero remote repo!
            const auto override_path = default_profiles_cache_path().parent_path() / "clients_override.json";
            std::error_code ec;
            bool cache_fresh = false;
            if (std::filesystem::exists(override_path, ec)) {
                std::ifstream in(override_path, std::ios::binary);
                if (in) {
                    std::string body((std::istreambuf_iterator<char>(in)),
                                     std::istreambuf_iterator<char>());
                    auto parsed = parse_client_profiles_json(body);
                    if (!parsed.empty()) {
                        st.profiles = std::move(parsed);
                        if (auto wv = parse_web_browse_version_from_json(body); !wv.empty()) {
                            st.web_browse_version = std::move(wv);
                        }
                        cache_fresh = true;
                    }
                }
            }
            // 1. Check 24-hour local disk cache first (zero network latency!)
            const auto cache_path = default_profiles_cache_path();
            if (!cache_fresh && std::filesystem::exists(cache_path, ec)) {
                const auto mtime = std::filesystem::last_write_time(cache_path, ec);
                if (!ec) {
                    const auto age = std::filesystem::file_time_type::clock::now() - mtime;
                    cache_fresh = (age < std::chrono::hours(24));
                }
                std::ifstream in(cache_path, std::ios::binary);
                if (in) {
                    std::string body((std::istreambuf_iterator<char>(in)),
                                     std::istreambuf_iterator<char>());
                    auto parsed = parse_client_profiles_json(body);
                    if (!parsed.empty()) {
                        st.profiles = std::move(parsed);
                        if (auto wv = parse_web_browse_version_from_json(body); !wv.empty()) {
                            st.web_browse_version = std::move(wv);
                        }
                    }
                }
            }
            st.initialized = true;
            need_fetch = !cache_fresh;
        }
        if (force_remote_refresh) {
            const auto since_last = now - st.last_remote_attempt;
            if (st.last_remote_attempt == std::chrono::steady_clock::time_point{} ||
                since_last >= std::chrono::minutes(10)) {
                need_fetch = true;
            }
        }
    }

    if (need_fetch && !stop.stop_requested()) {
        {
            std::scoped_lock lock(st.mutex);
            st.last_remote_attempt = now;
        }
        // Multi-mirror evergreen manifest fetch (Primary GitHub Raw -> Backup jsDelivr CDN)
        static constexpr const char* kMirrors[] = {
            "https://raw.githubusercontent.com/kayradivrik/Velox-Yt/main/clients.json",
            "https://cdn.jsdelivr.net/gh/kayradivrik/Velox-Yt@main/clients.json"
        };
        for (const char* mirror_url : kMirrors) {
            if (stop.stop_requested()) break;
            HttpRequest req;
            req.url = mirror_url;
            req.method = "GET";
            req.timeout_ms = 3500; // Fast timeout so offline use never stalls
            req.send_cookies = false;
            req.send_cookie_file = false;
            if (auto res = http_.request(req, stop); res && res->status_code == 200 && !res->body.empty()) {
                auto parsed = parse_client_profiles_json(res->body);
                if (!parsed.empty()) {
                    Logger::instance().info("YouTube", "Loaded {} self-healing client profiles from {}",
                                            parsed.size(), mirror_url);
                    write_cache_file_atomic(default_profiles_cache_path(), res->body);
                    std::scoped_lock lock(st.mutex);
                    st.profiles = std::move(parsed);
                    if (auto wv = parse_web_browse_version_from_json(res->body); !wv.empty()) {
                        st.web_browse_version = std::move(wv);
                    }
                    break;
                }
            }
        }
    }

    std::vector<YouTubeClientProfile> result;
    std::string pref;
    {
        std::scoped_lock lock(st.mutex);
        result = st.profiles;
        pref = st.preferred_client;
    }

    // Move last-known working client to front so subsequent extractions succeed on attempt #1
    if (!pref.empty() && result.size() > 1) {
        auto it = std::find_if(result.begin(), result.end(),
                               [&](const YouTubeClientProfile& p) { return p.client_name == pref; });
        if (it != result.end() && it != result.begin()) {
            std::rotate(result.begin(), it, it + 1);
        }
    }
    return result;
}

std::string YouTubeExtractor::active_web_browse_version(std::stop_token stop) {
    (void)active_client_profiles(false, stop);
    auto& st = profile_cache();
    std::scoped_lock lock(st.mutex);
    return st.web_browse_version;
}

Result<std::size_t> YouTubeExtractor::force_refresh_client_profiles(const HttpClient& http,
                                                                    std::stop_token stop) {
    HttpRequest req;
    req.url = std::string(kRemoteClientsManifestUrl);
    req.method = "GET";
    req.timeout_ms = 6000;
    req.send_cookies = false;
    req.send_cookie_file = false;

    auto res = http.request(req, stop);
    if (!res) return res.error();
    if (res->status_code != 200 || res->body.empty()) {
        return make_error(ErrorCode::HttpError, "Failed to fetch remote clients.json", res->status_code);
    }

    auto parsed = parse_client_profiles_json(res->body);
    if (parsed.empty()) {
        return make_error(ErrorCode::ParseError, "Remote clients.json contained no valid client profiles");
    }

    const std::size_t count = parsed.size();
    write_cache_file_atomic(default_profiles_cache_path(), res->body);
    {
        auto& st = profile_cache();
        std::scoped_lock lock(st.mutex);
        st.profiles = std::move(parsed);
        st.initialized = true;
        st.last_remote_attempt = std::chrono::steady_clock::now();
        if (auto wv = parse_web_browse_version_from_json(res->body); !wv.empty()) {
            st.web_browse_version = std::move(wv);
        }
    }
    Logger::instance().info("YouTube", "Manually refreshed {} profiles from remote clients.json", count);
    return count;
}

std::string YouTubeExtractor::fetch_visitor_data(std::stop_token stop) {
    if (!cached_visitor_data_.empty()) {
        return cached_visitor_data_;
    }

    // 1. Fast native InnerTube visitor_id JSON endpoint (~300 bytes, ~80 ms) using active profile
    if (auto profiles = active_client_profiles(false, stop); !profiles.empty()) {
        const auto& p = profiles.front();
        json client_obj = {
            {"clientName", p.client_name},
            {"clientVersion", p.client_version},
            {"hl", "en"},
            {"gl", "US"}
        };
        if (!p.device_make.empty()) client_obj["deviceMake"] = p.device_make;
        if (!p.device_model.empty()) client_obj["deviceModel"] = p.device_model;
        if (!p.os_name.empty()) client_obj["osName"] = p.os_name;
        if (!p.os_version.empty()) client_obj["osVersion"] = p.os_version;
        if (p.android_sdk_version > 0) client_obj["androidSdkVersion"] = p.android_sdk_version;

        HttpRequest vreq;
        vreq.url = "https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false";
        vreq.method = "POST";
        vreq.body = json{{"context", {{"client", std::move(client_obj)}}}}.dump();
        vreq.user_agent_override = p.user_agent;
        vreq.send_cookies = false;
        vreq.headers = {
            {"Content-Type", "application/json"},
            {"X-YouTube-Client-Name", p.client_id},
            {"X-YouTube-Client-Version", p.client_version}
        };
        if (auto vres = http_.request(vreq, stop); vres && vres->status_code == 200) {
            try {
                auto j = json::parse(vres->body);
                if (j.contains("responseContext") && j["responseContext"].is_object()) {
                    const std::string vd = j["responseContext"].value("visitorData", "");
                    if (!vd.empty()) {
                        cached_visitor_data_ = vd;
                        return cached_visitor_data_;
                    }
                }
            } catch (...) {}
        }
    }

    // 2. Fallback: sw.js_data
    auto res = http_.get(
        "https://www.youtube.com/sw.js_data",
        {{"Accept", "*/*"}},
        stop);
    if (res && res->status_code == 200) {
        static const std::regex kSwVisitor(R"re(\["(Cg[a-zA-Z0-9_%-]+)")re");
        std::smatch m;
        if (std::regex_search(res->body, m, kSwVisitor) && m.size() >= 2) {
            cached_visitor_data_ = m[1].str();
            return cached_visitor_data_;
        }
    }

    // 3. Fallback: YouTube homepage VISITOR_DATA (also refreshes live WEB browse version!)
    auto page = http_.get("https://www.youtube.com/", {{"Accept-Language", "en-US,en;q=0.9"}}, stop);
    if (page && page->status_code == 200) {
        if (auto live_web = extract_live_client_version(page->body)) {
            auto& st = profile_cache();
            std::scoped_lock lock(st.mutex);
            st.web_browse_version = *live_web;
        }
        static const std::regex kVdPat(R"re("VISITOR_DATA"\s*:\s*"([^"]+)")re");
        std::smatch m;
        if (std::regex_search(page->body, m, kVdPat) && m.size() >= 2) {
            cached_visitor_data_ = m[1].str();
        }
    }
    return cached_visitor_data_;
}

Result<MediaInfo> YouTubeExtractor::try_innertube_profile(std::string_view video_id,
                                                          const YouTubeClientProfile& p,
                                                          std::string_view visitor_data,
                                                          std::stop_token stop) {
    json client_obj = {
        {"clientName", p.client_name},
        {"clientVersion", p.client_version},
        {"userAgent", p.user_agent},
        {"hl", "en"},
        {"gl", "US"}
    };
    if (!visitor_data.empty()) client_obj["visitorData"] = visitor_data;
    if (!p.device_make.empty()) client_obj["deviceMake"] = p.device_make;
    if (!p.device_model.empty()) client_obj["deviceModel"] = p.device_model;
    if (!p.os_name.empty()) client_obj["osName"] = p.os_name;
    if (!p.os_version.empty()) client_obj["osVersion"] = p.os_version;
    if (p.android_sdk_version > 0) client_obj["androidSdkVersion"] = p.android_sdk_version;

    json payload = {
        {"videoId", video_id},
        {"contentCheckOk", true},
        {"racyCheckOk", true},
        {"context", {{"client", std::move(client_obj)}}}
    };

    HttpRequest req;
    req.url = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false";
    req.method = "POST";
    req.body = payload.dump();
    req.user_agent_override = p.user_agent;
    req.send_cookies = false;      // Never leak anonymous sw.js_data web cookies into InnerTube
    req.send_cookie_file = true;   // Honor user-imported cookies.txt when configured in Settings
    req.headers = {
        {"Content-Type", "application/json"},
        {"X-YouTube-Client-Name", p.client_id},
        {"X-YouTube-Client-Version", p.client_version}
    };
    if (!visitor_data.empty()) {
        req.headers["X-Goog-Visitor-Id"] = std::string(visitor_data);
    }

    auto res = http_.request(req, stop);
    if (!res) {
        return res.error();
    }
    if (res->status_code != 200) {
        return make_error(ErrorCode::HttpError,
                          std::format("InnerTube {} ({}) request failed", p.client_name, p.client_version),
                          res->status_code);
    }

    return parse_player_response(res->body, video_id, p.user_agent, stop);
}

Result<MediaInfo> YouTubeExtractor::try_live_tv_discovery(std::string_view video_id,
                                                          std::string_view visitor_data,
                                                          std::stop_token stop) {
    // Self-healing live discovery: fetch YouTube's Smart TV page directly to obtain the
    // current live TVHTML5 clientVersion + base.js player without any hardcoded version strings!
    constexpr const char* kTvUa = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version";
    HttpRequest tv_req;
    tv_req.url = "https://www.youtube.com/tv";
    tv_req.method = "GET";
    tv_req.timeout_ms = 6000;
    tv_req.user_agent_override = kTvUa;
    tv_req.headers = {{"Accept-Language", "en-US,en;q=0.9"}};

    auto tv_page = http_.request(tv_req, stop);
    if (!tv_page || tv_page->status_code != 200) {
        return make_error(ErrorCode::ExtractionFailed, "Live TVHTML5 version discovery unavailable");
    }

    auto live_ver = extract_live_client_version(tv_page->body);
    if (!live_ver) {
        return make_error(ErrorCode::ParseError, "Could not locate live TVHTML5 INNERTUBE_CLIENT_VERSION");
    }

    // Prime QuickJS-ng decipherer with live player base.js if advertised on the TV page
    static const std::regex kPlayerJsPat(R"(/s/player/[a-zA-Z0-9_-]+/player_[a-zA-Z0-9_]+\.vflset/[a-zA-Z_-]+/base\.js)");
    std::smatch m;
    if (std::regex_search(tv_page->body, m, kPlayerJsPat)) {
        (void)ensure_player_loaded(m[0].str(), stop);
    }

    YouTubeClientProfile live_tv;
    live_tv.client_name = "TVHTML5";
    live_tv.client_version = *live_ver;
    live_tv.client_id = "7";
    live_tv.user_agent = kTvUa;

    Logger::instance().info("YouTube", "Live TVHTML5 auto-discovery resolved version {}", *live_ver);
    return try_innertube_profile(video_id, live_tv, visitor_data, stop);
}

Result<MediaInfo> YouTubeExtractor::try_watch_page(std::string_view video_id,
                                                   std::stop_token stop) {
    const std::string watch_url = std::format("https://www.youtube.com/watch?v={}&bpctr=9999999999&has_verified=1",
                                              video_id);
    auto res = http_.get(
        watch_url,
        {
            {"Accept-Language", "en-US,en;q=0.9"},
            {"Cookie", "CONSENT=YES+cb.20210328-17-p0.en+FX+478"}
        },
        stop);
    if (!res) {
        return res.error();
    }
    if (res->status_code != 200) {
        return make_error(ErrorCode::HttpError, "Failed to load YouTube watch page", res->status_code);
    }

    // Update live WEB browse version opportunistically from ytcfg
    if (auto live_web = extract_live_client_version(res->body)) {
        auto& st = profile_cache();
        std::scoped_lock lock(st.mutex);
        st.web_browse_version = *live_web;
    }

    // Locate player base.js URL so QuickJS can decipher signatureCipher and `n` param
    static const std::regex kPlayerJsPat(R"(/s/player/[a-zA-Z0-9_-]+/player_[a-zA-Z0-9_]+\.vflset/[a-zA-Z_-]+/base\.js)");
    std::smatch m;
    if (std::regex_search(res->body, m, kPlayerJsPat)) {
        (void)ensure_player_loaded(m[0].str(), stop);
    } else {
        static const std::regex kAltPlayerPat(R"re("jsUrl"\s*:\s*"([^"]+\.js)")re");
        if (std::regex_search(res->body, m, kAltPlayerPat) && m.size() >= 2) {
            (void)ensure_player_loaded(html_unescape(m[1].str()), stop);
        }
    }

    auto player_json = extract_json_object_after(res->body, "ytInitialPlayerResponse =");
    if (!player_json) {
        player_json = extract_json_object_after(res->body, "var ytInitialPlayerResponse =");
    }
    if (!player_json) {
        return make_error(ErrorCode::ParseError, "Could not find ytInitialPlayerResponse on watch page");
    }

    return parse_player_response(*player_json, video_id, std::nullopt, stop);
}

Result<MediaInfo> YouTubeExtractor::extract(std::string_view url, std::stop_token stop) {
    auto id_opt = extract_video_id(url);
    if (!id_opt) {
        return make_error(ErrorCode::InvalidArgument, "Not a valid YouTube URL");
    }
    const std::string& video_id = *id_opt;
    const std::string visitor_data = fetch_visitor_data(stop);

    std::string last_error;

    // Fast 1-byte CDN probe past YouTube's ~1 MiB PO-Token gate so neither the
    // desktop audio player nor chunked downloader ever receives a 403-gated client URL.
    auto probe_media_playable = [&](const MediaInfo& info) -> bool {
        const MediaFormat* best_audio = nullptr;
        for (const auto& f : info.formats) {
            if (!f.has_audio || f.url.empty() || f.manifest_kind != ManifestKind::None) continue;
            if (!best_audio || (!f.has_video && best_audio->has_video) ||
                (f.has_video == best_audio->has_video && f.bitrate > best_audio->bitrate)) {
                best_audio = &f;
            }
        }
        if (!best_audio) return true;

        const std::uint64_t offset = (best_audio->content_length > 1'600'000ULL) ? 1'500'000ULL : 0ULL;
        HttpRequest probe_req;
        probe_req.url = best_audio->url;
        probe_req.method = "GET";
        probe_req.timeout_ms = 4000;
        probe_req.byte_range = std::pair<std::uint64_t, std::uint64_t>{offset, offset};
        probe_req.send_cookies = false;
        probe_req.send_cookie_file = false;
        if (best_audio->user_agent_override.has_value() && !best_audio->user_agent_override->empty()) {
            probe_req.user_agent_override = best_audio->user_agent_override;
        }
        auto pr = http_.request(probe_req, stop);
        if (!pr) return true; // Do not falsely reject on transient probe timeout
        if (pr->status_code == 403 || pr->status_code == 410) {
            Logger::instance().warn("YouTube", "CDN 1.5MB probe rejected itag={} with HTTP {} — trying next client",
                                    best_audio->itag, pr->status_code);
            return false;
        }
        return true;
    };

    // Pass 1: Dynamic active profiles (24h cached / remote clients.json / built-in evergreen defaults)
    const auto initial_profiles = active_client_profiles(false, stop);
    for (const auto& p : initial_profiles) {
        if (stop.stop_requested()) return make_error(ErrorCode::Cancelled, "Extraction cancelled");
        if (auto res = try_innertube_profile(video_id, p, visitor_data, stop)) {
            if (probe_media_playable(*res)) {
                record_working_client(p.client_name);
                return res;
            }
            last_error = std::format("Client {} returned HTTP 403 PO-token gated stream", p.client_name);
        } else {
            if (res.error().code == ErrorCode::DrmProtected) return res.error();
            last_error = res.error().to_string();
        }
    }

    // Pass 2: Zero-Hardcode Live TVHTML5 Self-Discovery directly from youtube.com/tv
    if (auto tv = try_live_tv_discovery(video_id, visitor_data, stop)) {
        return tv;
    } else {
        if (tv.error().code == ErrorCode::DrmProtected) return tv.error();
        last_error = tv.error().to_string();
    }

    // Pass 3: Live Watch Page HTML + QuickJS-ng dynamic base.js deciphering
    if (auto web = try_watch_page(video_id, stop)) {
        return web;
    } else {
        if (web.error().code == ErrorCode::DrmProtected) return web.error();
        last_error = web.error().to_string();
    }

    // Pass 4: Emergency Remote Hot-Patch Refresh (fetches newest clients.json from GitHub if stale)
    const auto refreshed_profiles = active_client_profiles(true, stop);
    for (const auto& p : refreshed_profiles) {
        if (stop.stop_requested()) return make_error(ErrorCode::Cancelled, "Extraction cancelled");
        const bool already_tried = std::any_of(
            initial_profiles.begin(), initial_profiles.end(),
            [&](const YouTubeClientProfile& old) {
                return old.client_name == p.client_name && old.client_version == p.client_version;
            });
        if (already_tried) continue;
        if (auto res = try_innertube_profile(video_id, p, visitor_data, stop)) {
            record_working_client(p.client_name);
            return res;
        } else {
            if (res.error().code == ErrorCode::DrmProtected) return res.error();
            last_error = res.error().to_string();
        }
    }

    return make_error(ErrorCode::ExtractionFailed,
                      std::format("All YouTube extraction strategies failed. Last error: {}", last_error));
}

Result<MediaFormat> YouTubeExtractor::refresh_stream_format(std::string_view source_url,
                                                            int target_itag,
                                                            std::uint64_t expected_size,
                                                            bool want_video,
                                                            bool want_audio,
                                                            std::size_t attempt_index,
                                                            std::stop_token stop) {
    auto id_opt = extract_video_id(source_url);
    if (!id_opt) {
        return make_error(ErrorCode::InvalidArgument, "Cannot refresh non-YouTube URL");
    }
    const std::string& video_id = *id_opt;

    // Force a fresh visitor session on refresh so YouTube issues a brand-new stream token
    cached_visitor_data_.clear();
    const std::string visitor_data = fetch_visitor_data(stop);

    auto order = active_client_profiles(attempt_index >= 2, stop);
    if (order.size() >= 2 && (attempt_index % 2 == 1)) {
        std::swap(order[0], order[1]); // Alternate primary <-> secondary across refresh attempts
    }

    auto find_matching_format = [&](const MediaInfo& info) -> std::optional<MediaFormat> {
        // 1. Exact itag match (guarantees identical byte layout for Range resume!)
        if (target_itag > 0) {
            for (const auto& f : info.formats) {
                if (f.itag == target_itag) {
                    if (expected_size == 0 || f.content_length == 0 || f.content_length == expected_size) {
                        return f;
                    }
                }
            }
        }
        // 2. Exact content_length + stream role match
        if (expected_size > 0) {
            for (const auto& f : info.formats) {
                if (f.content_length == expected_size &&
                    f.has_video == want_video && f.has_audio == want_audio) {
                    return f;
                }
            }
        }
        return std::nullopt;
    };

    std::string last_err = "No matching stream found during refresh";
    for (const auto& p : order) {
        auto res = try_innertube_profile(video_id, p, visitor_data, stop);
        if (!res) {
            last_err = res.error().to_string();
            continue;
        }
        if (auto match = find_matching_format(*res)) {
            record_working_client(p.client_name);
            return *match;
        }
        last_err = std::format("Client {} did not return matching itag {} (size {})",
                               p.client_name, target_itag, expected_size);
    }

    return make_error(ErrorCode::ExtractionFailed,
                      std::format("Stream URL refresh failed: {}", last_err));
}

// ============================================================================
// GenericWebExtractor
// ============================================================================

GenericWebExtractor::GenericWebExtractor(const HttpClient& http) : http_(http) {}

bool GenericWebExtractor::can_handle(std::string_view url) const noexcept {
    return url.starts_with("http://") || url.starts_with("https://");
}

Result<MediaInfo> GenericWebExtractor::extract(std::string_view url, std::stop_token stop) {
    // 1. Direct HLS (.m3u8) / DASH (.mpd) manifest or direct video/audio file check
    const auto low_input_url = to_lower(url);
    if (low_input_url.find(".m3u8") != std::string::npos ||
        low_input_url.find(".mpd") != std::string::npos) {
        const bool is_hls = (low_input_url.find(".m3u8") != std::string::npos);
        MediaInfo info;
        info.source_url = std::string(url);
        info.extractor_name = is_hls ? "HLS" : "DASH";

        std::string path_part(url);
        if (auto q = path_part.find('?'); q != std::string::npos) path_part.resize(q);
        const auto slash = path_part.rfind('/');
        std::string fname = (slash != std::string::npos) ? path_part.substr(slash + 1) : "stream";
        if (auto dot = fname.rfind('.'); dot != std::string::npos) fname.resize(dot);
        info.title = HttpClient::url_decode(fname);

        MediaFormat fmt;
        fmt.url = std::string(url);
        fmt.container = "mp4";
        fmt.has_video = true;
        fmt.has_audio = true;
        fmt.video_codec = is_hls ? "hls" : "dash";
        fmt.quality_label = is_hls ? "HLS Stream" : "DASH Stream";
        fmt.manifest_kind = is_hls ? ManifestKind::HlsM3u8 : ManifestKind::DashMpd;
        info.formats.push_back(std::move(fmt));
        return info;
    }

    auto probe = http_.probe(std::string(url), {}, stop);
    if (probe && probe->status_code >= 200 && probe->status_code < 400) {
        const auto ct = to_lower(probe->content_type);
        if (ct.find("mpegurl") != std::string::npos || ct.find("dash+xml") != std::string::npos) {
            const bool is_hls = (ct.find("mpegurl") != std::string::npos);
            MediaInfo info;
            info.source_url = probe->effective_url;
            info.extractor_name = is_hls ? "HLS" : "DASH";
            info.title = "stream_video";
            MediaFormat fmt;
            fmt.url = probe->effective_url;
            fmt.container = "mp4";
            fmt.has_video = true;
            fmt.has_audio = true;
            fmt.quality_label = is_hls ? "HLS Stream" : "DASH Stream";
            fmt.manifest_kind = is_hls ? ManifestKind::HlsM3u8 : ManifestKind::DashMpd;
            info.formats.push_back(std::move(fmt));
            return info;
        }
        if (ct.starts_with("video/") || ct.starts_with("audio/") ||
            ct == "application/octet-stream") {
            MediaInfo info;
            info.source_url = probe->effective_url;
            info.extractor_name = "DirectMedia";

            // Derive title from URL filename
            std::string path_part = probe->effective_url;
            if (auto q = path_part.find('?'); q != std::string::npos) path_part.resize(q);
            const auto slash = path_part.rfind('/');
            std::string fname = (slash != std::string::npos) ? path_part.substr(slash + 1) : "media";
            if (auto dot = fname.rfind('.'); dot != std::string::npos) fname.resize(dot);
            info.title = HttpClient::url_decode(fname);

            MediaFormat fmt;
            fmt.url = probe->effective_url;
            fmt.mime_type = probe->content_type;
            fmt.content_length = probe->content_length.value_or(0);
            parse_mime_type(fmt.mime_type, fmt.container, fmt.video_codec, fmt.audio_codec,
                            fmt.has_video, fmt.has_audio);
            if (!fmt.has_video && !fmt.has_audio) {
                fmt.has_video = true;
                fmt.has_audio = true;
            }
            if (fmt.container.empty() || fmt.container == "octet-stream") {
                fmt.container = "mp4";
            }
            fmt.quality_label = "direct";
            info.formats.push_back(std::move(fmt));
            return info;
        }
    }

    // 2. Fetch HTML page and scan for embedded media sources
    auto page = http_.get(std::string(url), {{"Accept", "text/html,application/xhtml+xml,*/*"}}, stop);
    if (!page) {
        return page.error();
    }
    if (page->status_code < 200 || page->status_code >= 400) {
        return make_error(ErrorCode::HttpError, "Failed to fetch target web page", page->status_code);
    }

    MediaInfo info;
    info.source_url = page->effective_url;
    info.extractor_name = "GenericWeb";

    // Extract page title and og:image thumbnail
    static const std::regex kOgTitle(R"(<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["'])",
                                     std::regex::icase);
    static const std::regex kOgImage(R"(<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["'])",
                                     std::regex::icase);
    static const std::regex kHtmlTitle(R"(<title[^>]*>([^<]+)</title>)", std::regex::icase);
    std::smatch m;
    if (std::regex_search(page->body, m, kOgTitle) && m.size() >= 2) {
        info.title = html_unescape(m[1].str());
    } else if (std::regex_search(page->body, m, kHtmlTitle) && m.size() >= 2) {
        info.title = html_unescape(m[1].str());
    } else {
        info.title = "web_video";
    }
    if (std::regex_search(page->body, m, kOgImage) && m.size() >= 2) {
        info.thumbnail_url = resolve_relative_url(page->effective_url, html_unescape(m[1].str()));
    }

    std::set<std::string> seen_urls;
    auto add_candidate = [&](std::string raw_url, std::string label) {
        raw_url = html_unescape(raw_url);
        if (raw_url.empty() || raw_url.starts_with("blob:") || raw_url.starts_with("data:")) {
            return;
        }
        std::string resolved = resolve_relative_url(page->effective_url, raw_url);
        if (!seen_urls.insert(resolved).second) {
            return;
        }

        MediaFormat fmt;
        fmt.url = std::move(resolved);
        fmt.has_video = true;
        fmt.has_audio = true;
        fmt.quality_label = std::move(label);
        fmt.request_headers["Referer"] = page->effective_url;

        const auto low_url = to_lower(fmt.url);
        if (low_url.find(".m3u8") != std::string::npos) {
            fmt.container = "mp4";
            fmt.manifest_kind = ManifestKind::HlsM3u8;
            fmt.video_codec = "hls";
        } else if (low_url.find(".mpd") != std::string::npos) {
            fmt.container = "mp4";
            fmt.manifest_kind = ManifestKind::DashMpd;
            fmt.video_codec = "dash";
        } else if (low_url.find(".webm") != std::string::npos) fmt.container = "webm";
        else if (low_url.find(".mkv") != std::string::npos) fmt.container = "mkv";
        else if (low_url.find(".m4a") != std::string::npos) { fmt.container = "m4a"; fmt.has_video = false; }
        else if (low_url.find(".mp3") != std::string::npos) { fmt.container = "mp3"; fmt.has_video = false; }
        else fmt.container = "mp4";

        info.formats.push_back(std::move(fmt));
    };

    // 2a. OpenGraph / Twitter video meta tags
    static const std::regex kMetaVideo(
        R"(<meta[^>]+(?:property|name)=["'](?:og:video(?::url|:secure_url)?|twitter:player:stream)["'][^>]+content=["']([^"']+)["'])",
        std::regex::icase);
    for (auto it = std::sregex_iterator(page->body.begin(), page->body.end(), kMetaVideo);
         it != std::sregex_iterator(); ++it) {
        add_candidate((*it)[1].str(), "meta-og");
    }

    // 2b. HTML5 <video src="..."> and <source src="...">
    static const std::regex kSourceTag(
        R"(<(?:video|source)[^>]+src=["']([^"']+)["'])",
        std::regex::icase);
    for (auto it = std::sregex_iterator(page->body.begin(), page->body.end(), kSourceTag);
         it != std::sregex_iterator(); ++it) {
        add_candidate((*it)[1].str(), "html5-source");
    }

    // 2c. JSON-LD contentUrl
    static const std::regex kContentUrl(
        R"re("contentUrl"\s*:\s*"(https?:[^"]+\.(?:mp4|webm|mkv|m4a|mp3)[^"]*)")re",
        std::regex::icase);
    for (auto it = std::sregex_iterator(page->body.begin(), page->body.end(), kContentUrl);
         it != std::sregex_iterator(); ++it) {
        add_candidate((*it)[1].str(), "json-ld");
    }

    // 2d. Direct media + HLS (.m3u8) / DASH (.mpd) links inside page scripts/HTML
    static const std::regex kDirectMedia(
        R"((https?://[^\s"'<>\\]+\.(?:m3u8|mpd|mp4|webm|mkv)(?:\?[^\s"'<>\\]*)?))",
        std::regex::icase);
    for (auto it = std::sregex_iterator(page->body.begin(), page->body.end(), kDirectMedia);
         it != std::sregex_iterator(); ++it) {
        add_candidate((*it)[1].str(), "embedded");
        if (info.formats.size() >= 16) break;
    }

    if (info.formats.empty()) {
        return make_error(ErrorCode::NotFound,
                          "No direct or embedded video streams found on this page");
    }

    return info;
}

// ============================================================================
// ExtractorRegistry
// ============================================================================

ExtractorRegistry::ExtractorRegistry(const HttpClient& http) {
    extractors_.push_back(std::make_unique<YouTubeExtractor>(http));
    extractors_.push_back(std::make_unique<SocialMediaExtractor>(http));
    extractors_.push_back(std::make_unique<GenericWebExtractor>(http));
}

Result<MediaInfo> ExtractorRegistry::extract(std::string_view url, std::stop_token stop) const {
    for (const auto& ext : extractors_) {
        if (ext->can_handle(url)) {
            return ext->extract(url, stop);
        }
    }
    return make_error(ErrorCode::UnsupportedFormat, "No extractor available for this URL");
}

} // namespace media::core
