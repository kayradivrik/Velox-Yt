#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <string_view>
#include <thread>
#include <utility>
#include <vector>

namespace media::core {

struct TogetherMember {
    std::string id;
    std::string name;
    bool is_host{false};
};

struct TogetherTrackState {
    std::string video_id;
    std::string next_video_id;
    std::string title;
    std::string artist;
    std::uint64_t duration_seconds{0};
    std::string thumbnail_url;
    bool is_playing{false};
    std::uint64_t position_ms{0};
    std::int64_t updated_at_server_ms{0};
    std::string sender_id;
    bool is_heartbeat{false};
};

struct TogetherSnapshot {
    bool connecting{false};
    bool in_room{false};
    std::string server_url;
    std::string room_code;
    std::string client_id;
    std::string host_id;
    bool host_only_control{true};
    std::vector<TogetherMember> members;
    std::int64_t rtt_ms{0};
    std::int64_t clock_offset_ms{0};
    std::string error_message;

    [[nodiscard]] bool is_host() const {
        return in_room && !client_id.empty() && client_id == host_id;
    }
    [[nodiscard]] bool can_control() const {
        return in_room && (is_host() || !host_only_control);
    }
};

/**
 * Hardened Cross-Internet Listen Together Client (PC Desktop <-> Android).
 * - Connects to a user-provided private relay server via HTTPS/HTTP + 32-char ACCESS_KEY
 *   (ZERO hardcoded URLs or keys in code!).
 * - Uses NTP-style clock offset calibration + instant-wakeup HTTP long-polling
 *   so PC and Android share the exact same 6-digit room with <50ms reaction time.
 */
class TogetherSyncClient {
public:
    static constexpr std::int64_t kDriftThresholdMs = 400;

    TogetherSyncClient();
    ~TogetherSyncClient();

    TogetherSyncClient(const TogetherSyncClient&) = delete;
    TogetherSyncClient& operator=(const TogetherSyncClient&) = delete;

    // Pure sync math & Jam invite link helpers (matching Android TogetherSyncClient 1:1)
    [[nodiscard]] static std::string normalize_http_base_url(std::string_view raw);
    [[nodiscard]] static std::string build_jam_invite_url(std::string_view server_url, std::string_view room_code);
    [[nodiscard]] static std::string extract_room_code(std::string_view raw);
    [[nodiscard]] static std::pair<std::int64_t, std::int64_t> compute_clock_offset(
        std::int64_t t0_ms, std::int64_t t1_ms, std::int64_t server_time_ms);
    [[nodiscard]] static std::uint64_t compute_expected_position_ms(
        std::uint64_t base_pos_ms,
        bool is_playing,
        std::int64_t updated_at_server_ms,
        std::int64_t local_now_ms,
        std::int64_t clock_offset_ms);
    [[nodiscard]] static bool should_correct_drift(
        std::uint64_t local_pos_ms,
        std::uint64_t expected_pos_ms,
        std::int64_t threshold_ms = kDriftThresholdMs);

    void create_room(std::string server_url,
                     std::string access_key,
                     std::string display_name,
                     bool host_only_control = true);
    void join_room(std::string server_url,
                   std::string access_key,
                   std::string room_code,
                   std::string display_name);
    void leave_room();
    void set_host_only_control(bool host_only);

    void broadcast_state(const TogetherTrackState& state);

    // UI thread drains incoming remote playback updates safely
    [[nodiscard]] std::optional<TogetherTrackState> take_pending_remote_state();
    [[nodiscard]] TogetherSnapshot snapshot() const;

private:
    mutable std::mutex mutex_;
    TogetherSnapshot state_;
    std::string active_base_url_;
    std::string active_key_;
    std::string active_display_name_;
    std::int64_t last_seq_{0};
    std::int64_t last_applied_server_ms_{0};
    std::optional<TogetherTrackState> pending_remote_state_;

    std::atomic<std::uint64_t> session_gen_{0};
    std::shared_ptr<std::atomic<bool>> alive_{std::make_shared<std::atomic<bool>>(true)};
    std::unique_ptr<std::thread> poll_thread_;

    void stop_poll_thread();
    void start_poll_loop(std::shared_ptr<std::atomic<bool>> alive, std::uint64_t gen);
    void calibrate_clock_locked_async(std::uint64_t gen, std::string base_url, std::string key);
    void apply_room_json_locked(const std::string& body, bool deliver_state_if_remote);
};

} // namespace media::core
