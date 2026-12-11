#include "core/stream_manifest.hpp"
#include "core/muxer.hpp"

#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <format>
#include <fstream>
#include <mutex>
#include <regex>
#include <sstream>
#include <thread>

namespace media::core {

namespace {

using Clock = std::chrono::steady_clock;

std::string trim(std::string_view s) {
    std::size_t a = 0;
    while (a < s.size() && std::isspace(static_cast<unsigned char>(s[a]))) ++a;
    std::size_t b = s.size();
    while (b > a && std::isspace(static_cast<unsigned char>(s[b - 1]))) --b;
    return std::string(s.substr(a, b - a));
}

std::string to_lower_ascii(std::string_view s) {
    std::string out;
    out.reserve(s.size());
    for (unsigned char c : s) out.push_back(static_cast<char>(std::tolower(c)));
    return out;
}

std::string get_xml_attr(std::string_view tag, std::string_view attr_name) {
    const std::string pat_str = std::format(R"(\b{}\s*=\s*["']([^"']*)["'])", attr_name);
    const std::regex pat(pat_str, std::regex::icase);
    std::string t(tag);
    std::smatch m;
    if (std::regex_search(t, m, pat) && m.size() >= 2) {
        return m[1].str();
    }
    return {};
}

std::string expand_dash_template(std::string_view tmpl,
                                 std::string_view rep_id,
                                 std::uint64_t number,
                                 std::uint64_t time_val,
                                 std::uint64_t bandwidth) {
    std::string out(tmpl);
    auto replace_all = [&](std::string_view key, const std::string& val) {
        std::size_t pos = 0;
        while ((pos = out.find(key, pos)) != std::string::npos) {
            out.replace(pos, key.size(), val);
            pos += val.size();
        }
    };
    replace_all("$RepresentationID$", std::string(rep_id));
    replace_all("$Bandwidth$", std::to_string(bandwidth));
    replace_all("$Time$", std::to_string(time_val));
    replace_all("$Number$", std::to_string(number));

    // Handle zero-padded $Number%0Nd$
    static const std::regex kFmtNum(R"(\$Number%0(\d+)d\$)");
    std::smatch m;
    while (std::regex_search(out, m, kFmtNum) && m.size() >= 2) {
        const int width = std::stoi(m[1].str());
        std::string num_str = std::to_string(number);
        if (static_cast<int>(num_str.size()) < width) {
            num_str.insert(0, static_cast<std::size_t>(width - static_cast<int>(num_str.size())), '0');
        }
        out.replace(static_cast<std::size_t>(m.position(0)),
                    static_cast<std::size_t>(m.length(0)), num_str);
    }
    return out;
}

} // namespace

ManifestDownloader::ManifestDownloader(const HttpClient& http) : http_(http) {}

std::string ManifestDownloader::resolve_url(std::string_view base_url, std::string_view ref) {
    if (ref.starts_with("http://") || ref.starts_with("https://")) {
        return std::string(ref);
    }
    const auto scheme_end = base_url.find("://");
    if (scheme_end == std::string_view::npos) {
        return std::string(ref);
    }
    const auto scheme = base_url.substr(0, scheme_end);
    if (ref.starts_with("//")) {
        return std::format("{}:{}", scheme, ref);
    }
    const auto host_start = scheme_end + 3;
    const auto path_start = base_url.find('/', host_start);
    const auto origin = (path_start == std::string_view::npos)
                            ? base_url
                            : base_url.substr(0, path_start);
    if (ref.starts_with("/")) {
        return std::format("{}{}", origin, ref);
    }
    // Strip query from base_url before finding directory slash
    const auto qpos = base_url.find('?');
    const auto clean_base = (qpos == std::string_view::npos) ? base_url : base_url.substr(0, qpos);
    const auto last_slash = clean_base.rfind('/');
    if (last_slash != std::string_view::npos && last_slash > host_start) {
        return std::format("{}{}", clean_base.substr(0, last_slash + 1), ref);
    }
    return std::format("{}/{}", origin, ref);
}

Result<std::vector<HlsVariant>> ManifestDownloader::parse_hls_master(std::string_view content,
                                                                     std::string_view base_url) {
    std::vector<HlsVariant> variants;
    std::istringstream iss{std::string(content)};
    std::string line;
    std::optional<HlsVariant> pending;

    static const std::regex kBwPat(R"(BANDWIDTH=(\d+))", std::regex::icase);
    static const std::regex kResPat(R"(RESOLUTION=(\d+)x(\d+))", std::regex::icase);
    static const std::regex kCodPat(R"re(CODECS="([^"]+)")re", std::regex::icase);

    while (std::getline(iss, line)) {
        line = trim(line);
        if (line.empty()) continue;

        if (line.starts_with("#EXT-X-STREAM-INF:")) {
            HlsVariant v;
            std::smatch m;
            if (std::regex_search(line, m, kBwPat) && m.size() >= 2) {
                v.bandwidth = std::stoull(m[1].str());
            }
            if (std::regex_search(line, m, kResPat) && m.size() >= 3) {
                v.width = std::stoi(m[1].str());
                v.height = std::stoi(m[2].str());
            }
            if (std::regex_search(line, m, kCodPat) && m.size() >= 2) {
                v.codecs = m[1].str();
            }
            pending = std::move(v);
        } else if (!line.starts_with("#") && pending.has_value()) {
            pending->url = resolve_url(base_url, line);
            variants.push_back(std::move(*pending));
            pending.reset();
        }
    }

    if (variants.empty()) {
        return make_error(ErrorCode::ParseError, "No variants found in HLS master playlist");
    }
    return variants;
}

Result<SegmentList> ManifestDownloader::parse_hls_media(std::string_view content,
                                                        std::string_view base_url) {
    SegmentList list;
    std::istringstream iss{std::string(content)};
    std::string line;

    static const std::regex kKeyMethod(R"(METHOD=([^,\s]+))", std::regex::icase);
    static const std::regex kMapUri(R"re(URI="([^"]+)")re", std::regex::icase);

    while (std::getline(iss, line)) {
        line = trim(line);
        if (line.empty()) continue;

        if (line.starts_with("#EXT-X-KEY:")) {
            std::smatch m;
            if (std::regex_search(line, m, kKeyMethod) && m.size() >= 2) {
                const auto method = to_lower_ascii(m[1].str());
                if (method != "none") {
                    return make_error(ErrorCode::DrmProtected,
                                      std::format("Encrypted HLS stream ({}) is not supported", m[1].str()));
                }
            }
        } else if (line.starts_with("#EXT-X-MAP:")) {
            std::smatch m;
            if (std::regex_search(line, m, kMapUri) && m.size() >= 2) {
                list.init_segment_url = resolve_url(base_url, m[1].str());
                list.container_hint = "mp4";
            }
        } else if (!line.starts_with("#")) {
            std::string resolved = resolve_url(base_url, line);
            const auto low = to_lower_ascii(resolved);
            if (low.find(".m4s") != std::string::npos || low.find(".mp4") != std::string::npos) {
                list.container_hint = "mp4";
            }
            list.segment_urls.push_back(std::move(resolved));
        }
    }

    if (list.segment_urls.empty()) {
        return make_error(ErrorCode::ParseError, "No media segments found in HLS playlist");
    }
    return list;
}

Result<std::pair<SegmentList, std::optional<SegmentList>>> ManifestDownloader::parse_dash_mpd(
    std::string_view xml_content,
    std::string_view base_url,
    int max_height) {

    const std::string xml(xml_content);
    if (to_lower_ascii(xml).find("contentprotection") != std::string::npos &&
        to_lower_ascii(xml).find("cenc") != std::string::npos) {
        return make_error(ErrorCode::DrmProtected,
                          "DRM-encrypted DASH MPD (CENC/Widevine) is not supported");
    }

    // Optional top-level <BaseURL>
    std::string mpd_base(base_url);
    {
        static const std::regex kBaseUrlPat(R"(<BaseURL[^>]*>([^<]+)</BaseURL>)", std::regex::icase);
        std::smatch bm;
        if (std::regex_search(xml, bm, kBaseUrlPat) && bm.size() >= 2) {
            mpd_base = resolve_url(base_url, trim(bm[1].str()));
        }
    }

    struct DashRep {
        std::string id;
        bool is_video{false};
        bool is_audio{false};
        int height{0};
        std::uint64_t bandwidth{0};
        SegmentList segs;
    };

    std::vector<DashRep> reps;

    // Parse each <AdaptationSet ...> ... </AdaptationSet>
    static const std::regex kAdaptPat(R"(<AdaptationSet\b([^>]*)>([\s\S]*?)</AdaptationSet>)",
                                      std::regex::icase);
    static const std::regex kRepPat(R"(<Representation\b([^>]*)>([\s\S]*?)</Representation>)",
                                    std::regex::icase);
    static const std::regex kSegTmplPat(
        R"(<SegmentTemplate\b([^>]*?)(?:/>|>([\s\S]*?)</SegmentTemplate>))",
        std::regex::icase);
    static const std::regex kTimelineS(R"(<S\b([^>]*)/?>)", std::regex::icase);
    static const std::regex kSegUrlPat(R"(<SegmentURL\b[^>]*media=["']([^"']+)["'])", std::regex::icase);
    static const std::regex kRepBaseUrl(R"(<BaseURL[^>]*>([^<]+)</BaseURL>)", std::regex::icase);

    for (auto ait = std::sregex_iterator(xml.begin(), xml.end(), kAdaptPat);
         ait != std::sregex_iterator(); ++ait) {
        const std::string adapt_attrs = (*ait)[1].str();
        const std::string adapt_body = (*ait)[2].str();
        const std::string adapt_mime = to_lower_ascii(get_xml_attr(adapt_attrs, "mimeType") +
                                                      " " + get_xml_attr(adapt_attrs, "contentType"));

        // Shared SegmentTemplate at AdaptationSet level (if present)
        std::string shared_tmpl_attrs;
        std::string shared_tmpl_body;
        std::smatch stm;
        if (std::regex_search(adapt_body, stm, kSegTmplPat)) {
            shared_tmpl_attrs = stm[1].str();
            shared_tmpl_body = stm[2].str();
        }

        for (auto rit = std::sregex_iterator(adapt_body.begin(), adapt_body.end(), kRepPat);
             rit != std::sregex_iterator(); ++rit) {
            const std::string rep_attrs = (*rit)[1].str();
            const std::string rep_body = (*rit)[2].str();

            DashRep rep;
            rep.id = get_xml_attr(rep_attrs, "id");
            const std::string bw_s = get_xml_attr(rep_attrs, "bandwidth");
            const std::string h_s = get_xml_attr(rep_attrs, "height");
            if (!bw_s.empty()) rep.bandwidth = std::stoull(bw_s);
            if (!h_s.empty()) rep.height = std::stoi(h_s);

            const std::string rep_mime = to_lower_ascii(get_xml_attr(rep_attrs, "mimeType")) + " " + adapt_mime;
            rep.is_video = (rep_mime.find("video") != std::string::npos || rep.height > 0);
            rep.is_audio = (rep_mime.find("audio") != std::string::npos && !rep.is_video);
            rep.segs.container_hint = (rep_mime.find("webm") != std::string::npos) ? "webm" : "mp4";

            std::string rep_base = mpd_base;
            std::smatch rbm;
            if (std::regex_search(rep_body, rbm, kRepBaseUrl) && rbm.size() >= 2) {
                rep_base = resolve_url(mpd_base, trim(rbm[1].str()));
            }

            // Use Representation-level SegmentTemplate or fallback to AdaptationSet-level
            std::string tmpl_attrs = shared_tmpl_attrs;
            std::string tmpl_body = shared_tmpl_body;
            std::smatch rtm;
            if (std::regex_search(rep_body, rtm, kSegTmplPat)) {
                tmpl_attrs = rtm[1].str();
                tmpl_body = rtm[2].str();
            }

            if (!tmpl_attrs.empty()) {
                const std::string init_t = get_xml_attr(tmpl_attrs, "initialization");
                const std::string media_t = get_xml_attr(tmpl_attrs, "media");
                const std::string sn_s = get_xml_attr(tmpl_attrs, "startNumber");
                std::uint64_t start_num = sn_s.empty() ? 1ULL : std::stoull(sn_s);

                if (!init_t.empty()) {
                    rep.segs.init_segment_url = resolve_url(
                        rep_base, expand_dash_template(init_t, rep.id, start_num, 0, rep.bandwidth));
                }

                // Expand <SegmentTimeline>
                std::uint64_t cur_time = 0;
                std::uint64_t cur_num = start_num;
                for (auto sit = std::sregex_iterator(tmpl_body.begin(), tmpl_body.end(), kTimelineS);
                     sit != std::sregex_iterator(); ++sit) {
                    const std::string sattrs = (*sit)[1].str();
                    const std::string t_s = get_xml_attr(sattrs, "t");
                    const std::string d_s = get_xml_attr(sattrs, "d");
                    const std::string r_s = get_xml_attr(sattrs, "r");
                    if (!t_s.empty()) cur_time = std::stoull(t_s);
                    const std::uint64_t dur = d_s.empty() ? 0ULL : std::stoull(d_s);
                    const long long repeat = r_s.empty() ? 0LL : std::stoll(r_s);
                    const std::uint64_t count = (repeat >= 0) ? static_cast<std::uint64_t>(repeat + 1) : 1ULL;

                    for (std::uint64_t k = 0; k < count && rep.segs.segment_urls.size() < 20000; ++k) {
                        rep.segs.segment_urls.push_back(resolve_url(
                            rep_base, expand_dash_template(media_t, rep.id, cur_num, cur_time, rep.bandwidth)));
                        ++cur_num;
                        cur_time += dur;
                    }
                }
            }

            // Fallback: <SegmentList><SegmentURL media="..."/>
            if (rep.segs.segment_urls.empty()) {
                for (auto uit = std::sregex_iterator(rep_body.begin(), rep_body.end(), kSegUrlPat);
                     uit != std::sregex_iterator(); ++uit) {
                    rep.segs.segment_urls.push_back(resolve_url(rep_base, (*uit)[1].str()));
                }
            }

            // Fallback: single direct <BaseURL> media file
            if (rep.segs.segment_urls.empty() && rep_base != mpd_base) {
                rep.segs.segment_urls.push_back(rep_base);
            }

            if (!rep.segs.segment_urls.empty()) {
                reps.push_back(std::move(rep));
            }
        }
    }

    if (reps.empty()) {
        return make_error(ErrorCode::ParseError, "No downloadable representations found in DASH MPD");
    }

    const int cap = (max_height <= 0) ? 99999 : max_height;
    const DashRep* best_video = nullptr;
    const DashRep* best_audio = nullptr;

    for (const auto& r : reps) {
        if (r.is_video) {
            if (!best_video) {
                best_video = &r;
            } else {
                const bool r_ok = (r.height <= cap);
                const bool b_ok = (best_video->height <= cap);
                if (r_ok && !b_ok) best_video = &r;
                else if (r_ok == b_ok) {
                    if (r.height != best_video->height ? (r.height > best_video->height)
                                                       : (r.bandwidth > best_video->bandwidth)) {
                        best_video = &r;
                    }
                }
            }
        } else if (r.is_audio) {
            if (!best_audio || r.bandwidth > best_audio->bandwidth) {
                best_audio = &r;
            }
        }
    }

    if (best_video) {
        std::optional<SegmentList> audio_opt;
        if (best_audio) audio_opt = best_audio->segs;
        return std::pair<SegmentList, std::optional<SegmentList>>{best_video->segs, std::move(audio_opt)};
    }
    if (best_audio) {
        return std::pair<SegmentList, std::optional<SegmentList>>{best_audio->segs, std::nullopt};
    }
    return make_error(ErrorCode::NotFound, "No video or audio tracks found in DASH MPD");
}

Result<std::filesystem::path> ManifestDownloader::download_segments_to_file(
    const SegmentList& segs,
    const std::filesystem::path& target_file,
    const ManifestDownloadTask& task,
    std::shared_ptr<TokenBucketLimiter> limiter,
    const ProgressCallback& on_progress,
    std::stop_token stop) const {

    // Build ordered list of URLs (init segment + media segments)
    std::vector<std::string> all_urls;
    all_urls.reserve(segs.segment_urls.size() + 1);
    if (segs.init_segment_url.has_value()) {
        all_urls.push_back(*segs.init_segment_url);
    }
    for (const auto& u : segs.segment_urls) {
        all_urls.push_back(u);
    }
    const std::size_t total_segs = all_urls.size();
    if (total_segs == 0) {
        return make_error(ErrorCode::ParseError, "Empty segment list");
    }

    // Store per-segment files in a temporary directory for persistent resume & zero RAM bloat
    auto seg_dir = target_file;
    seg_dir += ".velox_segs";
    std::error_code ec;
    std::filesystem::create_directories(seg_dir, ec);

    std::atomic<std::size_t> next_index{0};
    std::atomic<std::size_t> completed_segs{0};
    std::atomic<std::uint64_t> bytes_downloaded{0};
    std::atomic<bool> any_failed{false};
    std::mutex err_mutex;
    Error first_error{ErrorCode::Ok, ""};

    std::stop_source internal_stop;
    std::stop_callback forward_stop(stop, [&internal_stop]() { internal_stop.request_stop(); });

    const auto start_time = Clock::now();
    const std::size_t worker_count = std::min<std::size_t>(std::max<std::size_t>(1, task.num_threads), total_segs);

    std::atomic<bool> done_flag{false};
    std::jthread reporter([&](std::stop_token rstop) {
        while (!done_flag.load() && !rstop.stop_requested()) {
            if (on_progress) {
                const auto comp = completed_segs.load();
                const auto bytes = bytes_downloaded.load();
                const double elapsed = std::chrono::duration<double>(Clock::now() - start_time).count();
                const double speed = elapsed > 0.05 ? static_cast<double>(bytes) / elapsed : 0.0;
                const std::uint64_t est_total = (comp > 0)
                    ? static_cast<std::uint64_t>((static_cast<double>(bytes) / static_cast<double>(comp)) *
                                                 static_cast<double>(total_segs))
                    : 0ULL;
                const double eta = (speed > 1.0 && est_total > bytes)
                    ? static_cast<double>(est_total - bytes) / speed
                    : 0.0;

                DownloadProgress prog;
                prog.label = std::format("{} ({}/{})", task.label, comp, total_segs);
                prog.downloaded_bytes = bytes;
                prog.total_bytes = est_total;
                prog.speed_bytes_per_sec = speed;
                prog.eta_seconds = eta;
                on_progress(prog);
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(150));
        }
    });

    {
        std::vector<std::jthread> workers;
        workers.reserve(worker_count);
        for (std::size_t w = 0; w < worker_count; ++w) {
            workers.emplace_back([&]() {
                while (!internal_stop.stop_requested()) {
                    const std::size_t idx = next_index.fetch_add(1);
                    if (idx >= total_segs) break;

                    const auto seg_path = seg_dir / std::format("{:06}.seg", idx);
                    std::error_code lec;
                    if (std::filesystem::exists(seg_path, lec) &&
                        std::filesystem::file_size(seg_path, lec) > 0) {
                        // Already downloaded from a previous interrupted run (resume!)
                        bytes_downloaded.fetch_add(std::filesystem::file_size(seg_path, lec),
                                                   std::memory_order_relaxed);
                        completed_segs.fetch_add(1, std::memory_order_relaxed);
                        continue;
                    }

                    bool seg_ok = false;
                    Error seg_err{ErrorCode::NetworkError, "Segment failed"};

                    for (std::size_t attempt = 0; attempt <= task.max_retries; ++attempt) {
                        if (internal_stop.stop_requested()) return;

                        auto tmp_seg = seg_path;
                        tmp_seg += ".tmp";
                        std::ofstream out(tmp_seg, std::ios::binary | std::ios::trunc);
                        if (!out) {
                            seg_err = make_error(ErrorCode::IoError, "Cannot write segment file");
                            break;
                        }

                        HttpRequest req;
                        req.url = all_urls[idx];
                        req.method = "GET";
                        req.headers = task.headers;
                        req.user_agent_override = task.user_agent_override;
                        req.timeout_ms = 30000;

                        std::uint64_t seg_bytes = 0;
                        auto res = http_.stream(
                            req,
                            [&](std::span<const std::byte> data) -> bool {
                                if (internal_stop.stop_requested()) return false;
                                if (limiter) {
                                    limiter->acquire(data.size(), internal_stop.get_token());
                                    if (internal_stop.stop_requested()) return false;
                                }
                                out.write(reinterpret_cast<const char*>(data.data()),
                                          static_cast<std::streamsize>(data.size()));
                                if (!out) return false;
                                seg_bytes += data.size();
                                bytes_downloaded.fetch_add(data.size(), std::memory_order_relaxed);
                                return true;
                            },
                            internal_stop.get_token());

                        out.close();
                        if (res && res->status_code >= 200 && res->status_code < 300 && seg_bytes > 0) {
                            std::filesystem::rename(tmp_seg, seg_path, lec);
                            completed_segs.fetch_add(1, std::memory_order_relaxed);
                            seg_ok = true;
                            break;
                        }
                        std::filesystem::remove(tmp_seg, lec);
                        seg_err = res ? make_error(ErrorCode::HttpError,
                                                   std::format("Segment {} HTTP error", idx),
                                                   res->status_code)
                                      : res.error();
                        if (attempt < task.max_retries && !internal_stop.stop_requested()) {
                            std::this_thread::sleep_for(std::chrono::milliseconds(300ULL << attempt));
                        }
                    }

                    if (!seg_ok) {
                        std::scoped_lock lock(err_mutex);
                        if (!any_failed.exchange(true)) {
                            first_error = seg_err;
                        }
                        internal_stop.request_stop();
                        return;
                    }
                }
            });
        }
    }

    done_flag.store(true);
    reporter.request_stop();
    if (reporter.joinable()) reporter.join();

    if (stop.stop_requested()) {
        return make_error(ErrorCode::Cancelled, "Manifest download cancelled (segments cached for resume)");
    }
    if (any_failed.load()) {
        return first_error;
    }

    // Assemble ordered segments into target_file
    if (target_file.has_parent_path()) {
        std::filesystem::create_directories(target_file.parent_path(), ec);
    }
    std::ofstream final_out(target_file, std::ios::binary | std::ios::trunc);
    if (!final_out) {
        return make_error(ErrorCode::IoError,
                          std::format("Cannot open assembled target file: {}", target_file.string()));
    }

    std::vector<char> copy_buf(256 * 1024);
    for (std::size_t idx = 0; idx < total_segs; ++idx) {
        const auto seg_path = seg_dir / std::format("{:06}.seg", idx);
        std::ifstream in(seg_path, std::ios::binary);
        if (!in) {
            return make_error(ErrorCode::IoError,
                              std::format("Missing segment {} during assembly", idx));
        }
        while (in) {
            in.read(copy_buf.data(), static_cast<std::streamsize>(copy_buf.size()));
            const auto got = in.gcount();
            if (got > 0) {
                final_out.write(copy_buf.data(), got);
            }
        }
    }
    final_out.close();

    // Cleanup temporary segment cache on success
    std::filesystem::remove_all(seg_dir, ec);
    return target_file;
}

Result<std::filesystem::path> ManifestDownloader::download(const ManifestDownloadTask& task,
                                                           ProgressCallback on_progress,
                                                           std::stop_token stop) const {
    std::shared_ptr<TokenBucketLimiter> limiter = task.shared_limiter;
    if (!limiter && task.rate_limit_bps > 0) {
        limiter = std::make_shared<TokenBucketLimiter>(task.rate_limit_bps);
    }

    HttpRequest req;
    req.url = task.manifest_url;
    req.method = "GET";
    req.headers = task.headers;
    req.user_agent_override = task.user_agent_override;

    auto mres = http_.request(req, stop);
    if (!mres) return mres.error();
    if (mres->status_code < 200 || mres->status_code >= 300) {
        return make_error(ErrorCode::HttpError, "Failed to fetch manifest", mres->status_code);
    }

    if (task.kind == ManifestKind::HlsM3u8) {
        std::string media_body = mres->body;
        std::string media_url = mres->effective_url;

        // If this is a Master Playlist, select best variant up to max_height
        if (media_body.find("#EXT-X-STREAM-INF:") != std::string::npos) {
            auto variants = parse_hls_master(media_body, media_url);
            if (!variants) return variants.error();

            const int cap = (task.max_height <= 0) ? 99999 : task.max_height;
            const HlsVariant* best = &(*variants)[0];
            for (const auto& v : *variants) {
                const bool v_ok = (v.height == 0 || v.height <= cap);
                const bool b_ok = (best->height == 0 || best->height <= cap);
                if (v_ok && !b_ok) best = &v;
                else if (v_ok == b_ok) {
                    if (v.height != best->height ? (v.height > best->height)
                                                 : (v.bandwidth > best->bandwidth)) {
                        best = &v;
                    }
                }
            }

            HttpRequest vreq = req;
            vreq.url = best->url;
            auto vres = http_.request(vreq, stop);
            if (!vres) return vres.error();
            if (vres->status_code < 200 || vres->status_code >= 300) {
                return make_error(ErrorCode::HttpError, "Failed to fetch HLS variant playlist", vres->status_code);
            }
            media_body = std::move(vres->body);
            media_url = std::move(vres->effective_url);
        }

        auto segs = parse_hls_media(media_body, media_url);
        if (!segs) return segs.error();

        auto raw_tmp = task.output_path;
        raw_tmp += std::format(".raw.{}", segs->container_hint);
        auto dl = download_segments_to_file(*segs, raw_tmp, task, limiter, on_progress, stop);
        if (!dl) return dl.error();

        // Remux MPEG-TS / fMP4 into clean final container via libavformat
        auto remux = MediaMuxer::remux_single(raw_tmp, task.output_path, {}, stop);
        std::error_code ec;
        if (remux) {
            std::filesystem::remove(raw_tmp, ec);
            return *remux;
        }
        // Fallback: keep assembled file cleanly
        std::filesystem::rename(raw_tmp, task.output_path, ec);
        return task.output_path;
    }

    // DASH (.mpd)
    auto parsed = parse_dash_mpd(mres->body, mres->effective_url, task.max_height);
    if (!parsed) return parsed.error();

    const auto& [video_segs, audio_segs_opt] = *parsed;
    if (!audio_segs_opt.has_value()) {
        auto raw_tmp = task.output_path;
        raw_tmp += std::format(".raw.{}", video_segs.container_hint);
        auto dl = download_segments_to_file(video_segs, raw_tmp, task, limiter, on_progress, stop);
        if (!dl) return dl.error();

        auto remux = MediaMuxer::remux_single(raw_tmp, task.output_path, {}, stop);
        std::error_code ec;
        if (remux) {
            std::filesystem::remove(raw_tmp, ec);
            return *remux;
        }
        std::filesystem::rename(raw_tmp, task.output_path, ec);
        return task.output_path;
    }

    auto v_tmp = task.output_path;
    v_tmp += std::format(".dash_v.{}", video_segs.container_hint);
    auto a_tmp = task.output_path;
    a_tmp += std::format(".dash_a.{}", audio_segs_opt->container_hint);

    struct Guard {
        std::filesystem::path p1, p2;
        ~Guard() {
            std::error_code ec;
            std::filesystem::remove(p1, ec);
            std::filesystem::remove(p2, ec);
        }
    } guard{v_tmp, a_tmp};

    ManifestDownloadTask vt = task;
    vt.label = "DASH Video";
    auto vdl = download_segments_to_file(video_segs, v_tmp, vt, limiter, on_progress, stop);
    if (!vdl) return vdl.error();

    ManifestDownloadTask at = task;
    at.label = "DASH Audio";
    auto adl = download_segments_to_file(*audio_segs_opt, a_tmp, at, limiter, on_progress, stop);
    if (!adl) return adl.error();

    return MediaMuxer::mux(v_tmp, a_tmp, task.output_path, {}, stop);
}

} // namespace media::core
