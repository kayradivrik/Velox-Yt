#pragma once

#include "core/extractor.hpp"
#include "core/http_client.hpp"
#include "core/music_library.hpp"
#include "core/music_services.hpp"

#include <array>
#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

namespace media::gui {

enum class EqPreset : int {
    Flat = 0,
    BassBoost = 1,
    Rock = 2,
    Pop = 3,
    Vocal = 4,
    Custom = 5
};

enum class AudioMood : int {
    Normal = 0,
    Night = 1,     // 0.92x tape tone
    Slowed = 2,    // 0.85x slowed + deep pitch
    Nightcore = 3  // 1.22x bright energy
};

enum class RepeatMode : int {
    Off = 0,
    All = 1,
    One = 2
};

struct StudioPlaybackSnapshot {
    bool has_track{false};
    core::LibraryTrack current_track;
    std::vector<core::LibraryTrack> queue;
    int current_index{-1};
    bool is_playing{false};
    bool is_buffering{false};
    std::uint64_t position_ms{0};
    std::uint64_t duration_ms{0};
    float volume{0.90f};
    bool shuffle{false};
    RepeatMode repeat{RepeatMode::Off};
    bool autoplay_radio{true};
    int crossfade_sec{3};
    bool eq_enabled{false};
    EqPreset eq_preset{EqPreset::Flat};
    std::array<float, 5> eq_bands_db{0.f, 0.f, 0.f, 0.f, 0.f}; // 60, 230, 910, 3.6k, 14k Hz (-12..+12 dB)
    float bass_boost{0.0f}; // 0..1
    bool loudness_normalize{false};
    AudioMood mood{AudioMood::Normal};
    bool sponsor_block{false};
    int sleep_remaining_sec{0};
    bool sleep_end_of_track{false};
    std::string status_error;
    std::string sponsor_toast;
    core::LyricsData lyrics;
    bool lyrics_loading{false};
    std::vector<core::SearchTrack> similar_tracks;
};

/**
 * Native C++20 + FFmpeg 8.1 + Win32 waveOut Studio Audio Player.
 * - Streams live YouTube/SoundCloud/Bandcamp URLs OR plays local offline files seamlessly.
 * - Real-time 5-band RBJ parametric biquad EQ + Bass Boost + Loudness Normalization +
 *   Night/Slowed/Nightcore tape-pitch resampling + Crossfade!
 */
class StudioAudioPlayer {
public:
    StudioAudioPlayer(core::MusicLibrary& library, const core::HttpClient& http);
    ~StudioAudioPlayer();

    StudioAudioPlayer(const StudioAudioPlayer&) = delete;
    StudioAudioPlayer& operator=(const StudioAudioPlayer&) = delete;

    void play_track(const core::LibraryTrack& track, const std::vector<core::LibraryTrack>& queue_ctx);
    void play_track_at(const core::LibraryTrack& track, std::uint64_t start_pos_ms, bool start_paused = false);
    void play_search_track(const core::SearchTrack& item, const std::vector<core::SearchTrack>& list_ctx);
    void play_queue_index(int index);
    void add_to_queue(const core::LibraryTrack& track);
    void remove_from_queue(int index);
    void clear_upcoming_queue();

    void toggle_play_pause();
    void set_paused(bool paused);
    void stop();
    void skip_next();
    void skip_previous();
    void seek_to_ms(std::uint64_t target_ms);

    void set_volume(float vol);
    void toggle_shuffle();
    void cycle_repeat();
    void set_autoplay_radio(bool on);
    void set_crossfade_seconds(int sec);
    void set_eq_enabled(bool on);
    void select_eq_preset(EqPreset preset);
    void set_eq_band_db(int band_idx, float db);
    void set_bass_boost(float amt);
    void set_loudness_normalize(bool on);
    void set_audio_mood(AudioMood mood);
    void set_sponsor_block(bool on);
    void set_sleep_timer_minutes(int mins);
    void set_sleep_end_of_track(bool on);

    // Called from GUI loop once per frame (~60Hz) to update timers & handle auto-advance
    void tick_ui();

    [[nodiscard]] StudioPlaybackSnapshot snapshot() const;

private:
    struct Biquad {
        double b0{1.0}, b1{0.0}, b2{0.0}, a1{0.0}, a2{0.0};
        double z1L{0.0}, z2L{0.0}, z1R{0.0}, z2R{0.0};
        void reset_state() { z1L = z2L = z1R = z2R = 0.0; }
        void set_peaking(double sample_rate, double freq, double q, double gain_db);
        void set_low_shelf(double sample_rate, double freq, double gain_db);
        void process(float& l, float& r);
    };

    core::MusicLibrary& library_;
    const core::HttpClient& http_;

    mutable std::mutex state_mutex_;
    StudioPlaybackSnapshot state_;
    std::atomic<std::uint64_t> load_gen_{0};
    std::atomic<bool> paused_{false};
    std::atomic<bool> stop_worker_{false};
    std::atomic<bool> track_finished_flag_{false};
    std::atomic<std::int64_t> pending_seek_ms_{-1};
    std::atomic<float> volume_atomic_{0.90f};
    std::atomic<float> pitch_speed_atomic_{1.0f};
    std::atomic<bool> eq_dirty_{true};
    std::atomic<bool> eq_enabled_atomic_{false};
    std::atomic<bool> loudness_atomic_{false};
    std::atomic<float> bass_boost_atomic_{0.0f};
    std::atomic<int> crossfade_sec_atomic_{3};

    std::vector<core::SponsorSegment> active_sponsors_;
    std::atomic<double> last_tick_sec_{0.0};
    double listen_accum_sec_{0.0};
    double sleep_accum_sec_{0.0};
    double sponsor_toast_until_{0.0};

    struct PrefetchedStream {
        std::string url;
        std::string user_agent;
        std::uint64_t duration_seconds{0};
        double expires_at_sec{0.0};
    };

    mutable std::mutex prefetch_mutex_;
    std::unordered_map<std::string, PrefetchedStream> prefetch_cache_;

    std::shared_ptr<std::atomic<bool>> alive_{std::make_shared<std::atomic<bool>>(true)};
    std::mutex worker_lifecycle_mutex_;
    std::unique_ptr<std::thread> worker_thread_;
    std::unique_ptr<std::thread> sidecar_thread_;

    [[nodiscard]] std::optional<PrefetchedStream> lookup_prefetched_stream(const std::string& video_id);
    void store_prefetched_stream(const std::string& video_id, PrefetchedStream entry);
    void invalidate_prefetched_stream(const std::string& video_id);
    void prefetch_video_stream(core::HttpClient& local_http, const std::string& video_id);
    void start_load_index(int index, std::uint64_t initial_seek_ms = 0, bool start_paused = false);
    void stop_worker_safe();
    void playback_worker(std::uint64_t gen, core::LibraryTrack track, std::uint64_t initial_seek_ms, bool start_paused);
    void fetch_sidecar_async(std::uint64_t gen, core::LibraryTrack track);
    void on_track_ended();
};

} // namespace media::gui
