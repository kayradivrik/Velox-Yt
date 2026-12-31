#include "core/together_sync.hpp"

#include "core/http_client.hpp"

#include <nlohmann/json.hpp>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdlib>

namespace media::core {

namespace {

std::int64_t now_epoch_ms() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(system_clock::now().time_since_epoch()).count();
}

std::string trim_copy(std::string_view s) {
    std::size_t a = 0;
    std::size_t b = s.size();
    while (a < b && std::isspace(static_cast<unsigned char>(s[a]))) ++a;
    while (b > a && std::isspace(static_cast<unsigned char>(s[b - 1]))) --b;
    return std::string(s.substr(a, b - a));
}

std::string digits_only_6(std::string_view s) {
    std::string out;
    for (char c : s) {
        if (c >= '0' && c <= '9') {
            out.push_back(c);
            if (out.size() == 6) break;
        }
    }
    return out;
}

bool is_6_digits(std::string_view s) {
    if (s.size() != 6) return false;
    for (char c : s) {
        if (c < '0' || c > '9') return false;
    }
    return true;
}

} // namespace

TogetherSyncClient::TogetherSyncClient() = default;

TogetherSyncClient::~TogetherSyncClient() {
    alive_->store(false);
    session_gen_.fetch_add(1);
    stop_poll_thread();
}

std::string TogetherSyncClient::normalize_http_base_url(std::string_view raw) {
    std::string s = trim_copy(raw);
    while (!s.empty() && s.back() == '/') s.pop_back();
    if (s.empty()) return {};

    auto starts_icase = [&](std::string_view prefix) {
        if (s.size() < prefix.size()) return false;
        for (std::size_t i = 0; i < prefix.size(); ++i) {
            if (std::tolower(static_cast<unsigned char>(s[i])) !=
                std::tolower(static_cast<unsigned char>(prefix[i]))) {
                return false;
            }
        }
        return true;
    };

    if (starts_icase("wss://")) return "https://" + s.substr(6);
    if (starts_icase("ws://")) return "http://" + s.substr(5);
    if (starts_icase("https://") || starts_icase("http://")) return s;

    // Bare IP:port defaults to http://, bare domain defaults to https://
    const bool looks_ip = !s.empty() && std::isdigit(static_cast<unsigned char>(s[0]));
    return (looks_ip ? "http://" : "https://") + s;
}

std::string TogetherSyncClient::build_jam_invite_url(std::string_view server_url, std::string_view room_code) {
    const std::string code = extract_room_code(room_code);
    if (code.size() != 6) return {};
    const std::string base = normalize_http_base_url(server_url);
    if (base.empty()) return "velox://jam?room=" + code;
    return base + "/join/" + code;
}

std::string TogetherSyncClient::extract_room_code(std::string_view raw) {
    const std::string s = trim_copy(raw);
    if (s.empty()) return {};
    // 1. Check .../join/XXXXXX
    if (const auto pos = s.find("/join/"); pos != std::string::npos && pos + 12 <= s.size()) {
        const std::string_view cand(s.data() + pos + 6, 6);
        if (is_6_digits(cand)) return std::string(cand);
    }
    // 2. Check room=XXXXXX or code=XXXXXX
    for (const std::string_view needle : {"room=", "code="}) {
        if (const auto pos = s.find(needle); pos != std::string::npos) {
            const std::size_t start = pos + needle.size();
            if (start + 6 <= s.size()) {
                const std::string_view cand(s.data() + start, 6);
                if (is_6_digits(cand)) return std::string(cand);
            }
        }
    }
    // 3. Plain 6-digit code (with optional spaces/dashes like "482 910")
    return digits_only_6(s);
}

std::pair<std::int64_t, std::int64_t> TogetherSyncClient::compute_clock_offset(
    std::int64_t t0_ms, std::int64_t t1_ms, std::int64_t server_time_ms) {
    const std::int64_t rtt = std::max<std::int64_t>(0, t1_ms - t0_ms);
    const std::int64_t offset = server_time_ms - (t0_ms + rtt / 2);
    return {rtt, offset};
}

std::uint64_t TogetherSyncClient::compute_expected_position_ms(
    std::uint64_t base_pos_ms,
    bool is_playing,
    std::int64_t updated_at_server_ms,
    std::int64_t local_now_ms,
    std::int64_t clock_offset_ms) {
    if (!is_playing) return base_pos_ms;
    const std::int64_t est_server_now = local_now_ms + clock_offset_ms;
    const std::int64_t elapsed = std::clamp<std::int64_t>(est_server_now - updated_at_server_ms, 0, 120'000);
    return base_pos_ms + static_cast<std::uint64_t>(elapsed);
}

bool TogetherSyncClient::should_correct_drift(
    std::uint64_t local_pos_ms, std::uint64_t expected_pos_ms, std::int64_t threshold_ms) {
    const std::int64_t diff = static_cast<std::int64_t>(local_pos_ms) - static_cast<std::int64_t>(expected_pos_ms);
    return std::llabs(diff) > threshold_ms;
}

void TogetherSyncClient::stop_poll_thread() {
    if (poll_thread_ && poll_thread_->joinable()) {
        poll_thread_->detach();
    }
    poll_thread_.reset();
}

void TogetherSyncClient::apply_room_json_locked(const std::string& body, bool deliver_state_if_remote) {
    try {
        const auto j = nlohmann::json::parse(body);
        if (j.contains("roomCode")) state_.room_code = j.value("roomCode", std::string{});
        if (j.contains("clientId") && !j.value("clientId", std::string{}).empty()) {
            state_.client_id = j.value("clientId", std::string{});
        }
        if (j.contains("hostId")) state_.host_id = j.value("hostId", std::string{});
        if (j.contains("hostOnlyControl")) state_.host_only_control = j.value("hostOnlyControl", true);
        if (j.contains("seq")) last_seq_ = std::max<std::int64_t>(last_seq_, j.value("seq", static_cast<std::int64_t>(0)));

        if (j.contains("members") && j["members"].is_array()) {
            state_.members.clear();
            for (const auto& m : j["members"]) {
                if (!m.is_object()) continue;
                TogetherMember tm;
                tm.id = m.value("id", std::string{});
                tm.name = m.value("name", std::string("Listener"));
                tm.is_host = m.value("isHost", false);
                state_.members.push_back(std::move(tm));
            }
        }

        if (deliver_state_if_remote && j.contains("state") && j["state"].is_object()) {
            const auto& st = j["state"];
            const std::string vid = st.value("videoId", std::string{});
            const std::string sender = st.value("senderId", std::string{});
            const std::int64_t ts = st.value("updatedAtServerTimeMs", static_cast<std::int64_t>(0));
            if (!vid.empty() && sender != state_.client_id && ts > last_applied_server_ms_) {
                last_applied_server_ms_ = ts;
                TogetherTrackState r;
                r.video_id = vid;
                r.next_video_id = st.value("nextVideoId", std::string{});
                r.title = st.value("title", std::string("Track"));
                r.artist = st.value("artist", std::string("YouTube"));
                r.duration_seconds = st.value("durationSeconds", static_cast<std::uint64_t>(0));
                r.thumbnail_url = st.value("thumbnailUrl", std::string{});
                if (r.thumbnail_url.empty() && vid.size() == 11) {
                    r.thumbnail_url = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
                }
                r.is_playing = st.value("isPlaying", false);
                r.position_ms = st.value("positionMs", static_cast<std::uint64_t>(0));
                r.updated_at_server_ms = ts;
                r.sender_id = sender;
                r.is_heartbeat = st.value("isHeartbeat", false);
                pending_remote_state_ = std::move(r);
            }
        }
    } catch (...) {}
}

void TogetherSyncClient::create_room(std::string server_url,
                                     std::string access_key,
                                     std::string display_name,
                                     bool host_only_control) {
    const std::string base = normalize_http_base_url(server_url);
    const std::string key = trim_copy(access_key);
    if (base.empty() || key.empty()) {
        std::lock_guard lk(mutex_);
        state_.error_message = "Server URL & 32-char password required";
        return;
    }

    const std::uint64_t gen = session_gen_.fetch_add(1) + 1;
    stop_poll_thread();
    {
        std::lock_guard lk(mutex_);
        active_base_url_ = base;
        active_key_ = key;
        active_display_name_ = trim_copy(display_name);
        if (active_display_name_.empty()) active_display_name_ = "VELOX PC";
        last_seq_ = 0;
        last_applied_server_ms_ = 0;
        pending_remote_state_.reset();
        state_ = {};
        state_.connecting = true;
        state_.server_url = base;
    }

    auto alive = alive_;
    std::string dname = trim_copy(display_name);
    if (dname.empty()) dname = "VELOX PC";

    poll_thread_ = std::make_unique<std::thread>(
        [this, alive, gen, base, key, dname, host_only_control]() {
            try {
                HttpClient hc;
                // 1. Calibrate clock offset first (2 fast pings)
                std::int64_t best_rtt = 999999;
                std::int64_t best_offset = 0;
                for (int p = 0; p < 2; ++p) {
                    const std::int64_t t0 = now_epoch_ms();
                    auto pr = hc.get(base + "/api/ping", {{"X-Velox-Key", key}});
                    const std::int64_t t1 = now_epoch_ms();
                    if (!alive->load() || session_gen_.load() != gen) return;
                    if (!pr) {
                        std::lock_guard lk(mutex_);
                        state_.connecting = false;
                        state_.error_message = pr.error().message;
                        return;
                    }
                    if (pr->status_code == 401 || pr->status_code == 403) {
                        std::lock_guard lk(mutex_);
                        state_.connecting = false;
                        state_.error_message = "Unauthorized (check 32-char key)";
                        return;
                    }
                    if (pr->status_code == 429) {
                        std::lock_guard lk(mutex_);
                        state_.connecting = false;
                        state_.error_message = "Temporarily rate-limited (429)";
                        return;
                    }
                    if (pr->status_code == 200) {
                        try {
                            const auto pj = nlohmann::json::parse(pr->body);
                            const auto st = pj.value("serverTimeMs", t1);
                            const auto [rtt, off] = compute_clock_offset(t0, t1, st);
                            if (rtt < best_rtt) { best_rtt = rtt; best_offset = off; }
                        } catch (...) {}
                    }
                }

                // 2. Create room
                HttpRequest req;
                req.method = "POST";
                req.url = base + "/api/room/create";
                req.headers = {{"Content-Type", "application/json"}, {"X-Velox-Key", key}};
                req.body = nlohmann::json{
                    {"displayName", dname},
                    {"hostOnlyControl", host_only_control}
                }.dump();
                auto res = hc.request(req);
                if (!alive->load() || session_gen_.load() != gen) return;
                if (!res || res->status_code != 200) {
                    std::lock_guard lk(mutex_);
                    state_.connecting = false;
                    state_.error_message = res ? ("Server error (" + std::to_string(res->status_code) + ")")
                                               : res.error().message;
                    return;
                }
                {
                    std::lock_guard lk(mutex_);
                    state_.connecting = false;
                    state_.in_room = true;
                    state_.rtt_ms = (best_rtt < 999999) ? best_rtt : 0;
                    state_.clock_offset_ms = best_offset;
                    state_.error_message.clear();
                    apply_room_json_locked(res->body, false);
                }
                start_poll_loop(alive, gen);
            } catch (...) {
                if (!alive->load()) return;
                std::lock_guard lk(mutex_);
                if (session_gen_.load() == gen) {
                    state_.connecting = false;
                    state_.error_message = "Connection failed";
                }
            }
        });
}

void TogetherSyncClient::join_room(std::string server_url,
                                   std::string access_key,
                                   std::string room_code,
                                   std::string display_name) {
    const std::string base = normalize_http_base_url(server_url);
    const std::string key = trim_copy(access_key);
    const std::string code = extract_room_code(room_code);
    if (base.empty() || key.empty()) {
        std::lock_guard lk(mutex_);
        state_.error_message = "Server URL & 32-char password required";
        return;
    }
    if (code.size() != 6) {
        std::lock_guard lk(mutex_);
        state_.error_message = "Enter a 6-digit room code";
        return;
    }

    const std::uint64_t gen = session_gen_.fetch_add(1) + 1;
    stop_poll_thread();
    {
        std::lock_guard lk(mutex_);
        active_base_url_ = base;
        active_key_ = key;
        active_display_name_ = trim_copy(display_name);
        if (active_display_name_.empty()) active_display_name_ = "VELOX PC";
        last_seq_ = 0;
        last_applied_server_ms_ = 0;
        pending_remote_state_.reset();
        state_ = {};
        state_.connecting = true;
        state_.server_url = base;
    }

    auto alive = alive_;
    std::string dname = trim_copy(display_name);
    if (dname.empty()) dname = "VELOX PC";

    poll_thread_ = std::make_unique<std::thread>(
        [this, alive, gen, base, key, code, dname]() {
            try {
                HttpClient hc;
                std::int64_t best_rtt = 999999;
                std::int64_t best_offset = 0;
                for (int p = 0; p < 2; ++p) {
                    const std::int64_t t0 = now_epoch_ms();
                    auto pr = hc.get(base + "/api/ping", {{"X-Velox-Key", key}});
                    const std::int64_t t1 = now_epoch_ms();
                    if (!alive->load() || session_gen_.load() != gen) return;
                    if (!pr) {
                        std::lock_guard lk(mutex_);
                        state_.connecting = false;
                        state_.error_message = pr.error().message;
                        return;
                    }
                    if (pr->status_code == 401 || pr->status_code == 403) {
                        std::lock_guard lk(mutex_);
                        state_.connecting = false;
                        state_.error_message = "Unauthorized (check 32-char key)";
                        return;
                    }
                    if (pr->status_code == 200) {
                        try {
                            const auto pj = nlohmann::json::parse(pr->body);
                            const auto st = pj.value("serverTimeMs", t1);
                            const auto [rtt, off] = compute_clock_offset(t0, t1, st);
                            if (rtt < best_rtt) { best_rtt = rtt; best_offset = off; }
                        } catch (...) {}
                    }
                }

                HttpRequest req;
                req.method = "POST";
                req.url = base + "/api/room/join";
                req.headers = {{"Content-Type", "application/json"}, {"X-Velox-Key", key}};
                req.body = nlohmann::json{
                    {"roomCode", code},
                    {"displayName", dname}
                }.dump();
                auto res = hc.request(req);
                if (!alive->load() || session_gen_.load() != gen) return;
                if (!res || res->status_code != 200) {
                    std::lock_guard lk(mutex_);
                    state_.connecting = false;
                    state_.error_message = (res && res->status_code == 404)
                        ? ("Room " + code + " not found")
                        : (res ? ("Join failed (" + std::to_string(res->status_code) + ")")
                               : res.error().message);
                    return;
                }
                {
                    std::lock_guard lk(mutex_);
                    state_.connecting = false;
                    state_.in_room = true;
                    state_.rtt_ms = (best_rtt < 999999) ? best_rtt : 0;
                    state_.clock_offset_ms = best_offset;
                    state_.error_message.clear();
                    apply_room_json_locked(res->body, true);
                }
                start_poll_loop(alive, gen);
            } catch (...) {
                if (!alive->load()) return;
                std::lock_guard lk(mutex_);
                if (session_gen_.load() == gen) {
                    state_.connecting = false;
                    state_.error_message = "Join connection failed";
                }
            }
        });
}

void TogetherSyncClient::start_poll_loop(std::shared_ptr<std::atomic<bool>> alive, std::uint64_t gen) {
    HttpClient hc;
    int consecutive_errs = 0;
    while (alive->load() && session_gen_.load() == gen) {
        std::string base, key, room, cid, dname;
        std::int64_t since = 0;
        {
            std::lock_guard lk(mutex_);
            if (!state_.in_room || state_.room_code.empty()) return;
            base = active_base_url_;
            key = active_key_;
            dname = active_display_name_.empty() ? "VELOX PC" : active_display_name_;
            room = state_.room_code;
            cid = state_.client_id;
            since = last_seq_;
        }

        const std::string url = base + "/api/room/poll?room=" + room +
                                "&clientId=" + cid +
                                "&since=" + std::to_string(since);
        HttpRequest req;
        req.method = "GET";
        req.url = url;
        req.headers = {{"X-Velox-Key", key}};
        req.timeout_ms = 25000L;
        auto res = hc.request(req);
        if (!alive->load() || session_gen_.load() != gen) return;

        if (!res) {
            ++consecutive_errs;
            const int wait_ms = std::min(6000, 1000 * consecutive_errs);
            {
                std::lock_guard lk(mutex_);
                if (session_gen_.load() == gen) {
                    state_.error_message = "Reconnecting...";
                }
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(wait_ms));
            // After brief Wi-Fi drop, silently re-register HTTP client in the same room!
            if (consecutive_errs >= 2 && alive->load() && session_gen_.load() == gen) {
                HttpRequest rejoin;
                rejoin.method = "POST";
                rejoin.url = base + "/api/room/join";
                rejoin.headers = {{"Content-Type", "application/json"}, {"X-Velox-Key", key}};
                rejoin.timeout_ms = 6000L;
                rejoin.body = nlohmann::json{
                    {"clientId", cid},
                    {"roomCode", room},
                    {"displayName", dname}
                }.dump();
                if (auto rj = hc.request(rejoin); rj && rj->status_code == 200) {
                    consecutive_errs = 0;
                    std::lock_guard lk(mutex_);
                    if (session_gen_.load() == gen) {
                        state_.error_message.clear();
                        apply_room_json_locked(rj->body, !state_.is_host());
                    }
                }
            }
            continue;
        }
        if (res->status_code == 410) {
            // Server swept inactive HTTP client after >45s drop: immediately re-register in room!
            HttpRequest rejoin;
            rejoin.method = "POST";
            rejoin.url = base + "/api/room/join";
            rejoin.headers = {{"Content-Type", "application/json"}, {"X-Velox-Key", key}};
            rejoin.timeout_ms = 6000L;
            rejoin.body = nlohmann::json{
                {"clientId", cid},
                {"roomCode", room},
                {"displayName", dname}
            }.dump();
            if (auto rj = hc.request(rejoin); rj && rj->status_code == 200) {
                consecutive_errs = 0;
                std::lock_guard lk(mutex_);
                if (session_gen_.load() == gen) {
                    state_.error_message.clear();
                    apply_room_json_locked(rj->body, !state_.is_host());
                }
                continue;
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(1500));
            continue;
        }
        if (res->status_code == 404 || res->status_code == 401) {
            std::lock_guard lk(mutex_);
            state_.in_room = false;
            state_.room_code.clear();
            state_.members.clear();
            state_.error_message = (res->status_code == 404) ? "Room closed" : "Unauthorized";
            return;
        }
        if (res->status_code == 200) {
            consecutive_errs = 0;
            std::lock_guard lk(mutex_);
            if (session_gen_.load() == gen) {
                state_.error_message.clear();
                apply_room_json_locked(res->body, true);
            }
        } else {
            std::this_thread::sleep_for(std::chrono::milliseconds(1000));
        }
    }
}

void TogetherSyncClient::broadcast_state(const TogetherTrackState& st) {
    if (st.video_id.empty()) return;
    std::string base, key, cid;
    {
        std::lock_guard lk(mutex_);
        if (!state_.can_control()) return;
        base = active_base_url_;
        key = active_key_;
        cid = state_.client_id;
    }
    auto alive = alive_;
    std::thread([alive, base, key, cid, st]() {
        if (!alive->load()) return;
        try {
            HttpClient hc;
            HttpRequest req;
            req.method = "POST";
            req.url = base + "/api/room/state";
            req.headers = {{"Content-Type", "application/json"}, {"X-Velox-Key", key}};
            req.timeout_ms = 6000L;
            nlohmann::json payload{
                {"clientId", cid},
                {"videoId", st.video_id},
                {"title", st.title},
                {"artist", st.artist},
                {"durationSeconds", st.duration_seconds},
                {"thumbnailUrl", st.thumbnail_url},
                {"isPlaying", st.is_playing},
                {"positionMs", st.position_ms},
                {"isHeartbeat", st.is_heartbeat}
            };
            if (st.next_video_id.size() == 11) {
                payload["nextVideoId"] = st.next_video_id;
            }
            req.body = payload.dump();
            (void)hc.request(req);
        } catch (...) {}
    }).detach();
}

void TogetherSyncClient::set_host_only_control(bool host_only) {
    std::string base, key, cid;
    {
        std::lock_guard lk(mutex_);
        if (!state_.is_host()) return;
        state_.host_only_control = host_only;
        base = active_base_url_;
        key = active_key_;
        cid = state_.client_id;
    }
    auto alive = alive_;
    std::thread([alive, base, key, cid, host_only]() {
        if (!alive->load()) return;
        try {
            HttpClient hc;
            HttpRequest req;
            req.method = "POST";
            req.url = base + "/api/room/control";
            req.headers = {{"Content-Type", "application/json"}, {"X-Velox-Key", key}};
            req.timeout_ms = 6000L;
            req.body = nlohmann::json{{"clientId", cid}, {"hostOnlyControl", host_only}}.dump();
            (void)hc.request(req);
        } catch (...) {}
    }).detach();
}

void TogetherSyncClient::leave_room() {
    session_gen_.fetch_add(1);
    std::string base, key, cid;
    {
        std::lock_guard lk(mutex_);
        base = active_base_url_;
        key = active_key_;
        cid = state_.client_id;
        state_.connecting = false;
        state_.in_room = false;
        state_.room_code.clear();
        state_.host_id.clear();
        state_.members.clear();
        state_.error_message.clear();
        pending_remote_state_.reset();
    }
    stop_poll_thread();
    if (!base.empty() && !cid.empty()) {
        std::thread([base, key, cid]() {
            try {
                HttpClient hc;
                HttpRequest req;
                req.method = "POST";
                req.url = base + "/api/room/leave";
                req.headers = {{"Content-Type", "application/json"}, {"X-Velox-Key", key}};
                req.timeout_ms = 4000L;
                req.body = nlohmann::json{{"clientId", cid}}.dump();
                (void)hc.request(req);
            } catch (...) {}
        }).detach();
    }
}

std::optional<TogetherTrackState> TogetherSyncClient::take_pending_remote_state() {
    std::lock_guard lk(mutex_);
    auto out = std::move(pending_remote_state_);
    pending_remote_state_.reset();
    return out;
}

TogetherSnapshot TogetherSyncClient::snapshot() const {
    std::lock_guard lk(mutex_);
    return state_;
}

} // namespace media::core
