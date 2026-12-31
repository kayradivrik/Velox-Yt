#include "gui/audio_player.hpp"

#include "core/logger.hpp"

#ifndef NOMINMAX
#define NOMINMAX
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <mmsystem.h>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
}

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <random>

namespace media::gui {

namespace {

constexpr int kOutSampleRate = 44100;
constexpr int kOutChannels = 2;
constexpr int kNumWaveBuffers = 6;
constexpr int kFramesPerBuffer = 2048;
constexpr double kPi = 3.14159265358979323846;

double now_monotonic_sec() {
    using namespace std::chrono;
    return duration<double>(steady_clock::now().time_since_epoch()).count();
}

float mood_rate_for(AudioMood m) {
    switch (m) {
        case AudioMood::Night:     return 0.92f;
        case AudioMood::Slowed:    return 0.85f;
        case AudioMood::Nightcore: return 1.22f;
        case AudioMood::Normal:
        default:                   return 1.00f;
    }
}

std::array<float, 5> eq_curve_for(EqPreset p) {
    switch (p) {
        case EqPreset::BassBoost: return {6.5f, 4.0f, 0.0f, 1.0f, 2.0f};
        case EqPreset::Rock:      return {4.5f, 2.0f, -1.5f, 3.0f, 5.0f};
        case EqPreset::Pop:       return {-1.0f, 2.8f, 4.2f, 2.2f, -1.0f};
        case EqPreset::Vocal:     return {-2.2f, 1.0f, 5.0f, 4.0f, 1.5f};
        case EqPreset::Flat:
        case EqPreset::Custom:
        default:                  return {0.f, 0.f, 0.f, 0.f, 0.f};
    }
}

} // namespace

void StudioAudioPlayer::Biquad::set_peaking(double sample_rate, double freq, double q, double gain_db) {
    if (std::abs(gain_db) < 0.05) {
        b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0;
        return;
    }
    const double a = std::pow(10.0, gain_db / 40.0);
    const double w0 = 2.0 * kPi * freq / sample_rate;
    const double alpha = std::sin(w0) / (2.0 * q);
    const double cw = std::cos(w0);
    const double a0 = 1.0 + alpha / a;
    b0 = (1.0 + alpha * a) / a0;
    b1 = (-2.0 * cw) / a0;
    b2 = (1.0 - alpha * a) / a0;
    a1 = (-2.0 * cw) / a0;
    a2 = (1.0 - alpha / a) / a0;
}

void StudioAudioPlayer::Biquad::set_low_shelf(double sample_rate, double freq, double gain_db) {
    if (std::abs(gain_db) < 0.05) {
        b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0;
        return;
    }
    const double a = std::pow(10.0, gain_db / 40.0);
    const double w0 = 2.0 * kPi * freq / sample_rate;
    const double cw = std::cos(w0);
    const double sw = std::sin(w0);
    const double alpha = sw / 2.0 * std::sqrt(2.0);
    const double sqa2 = 2.0 * std::sqrt(a) * alpha;
    const double a0 = (a + 1.0) + (a - 1.0) * cw + sqa2;
    b0 = (a * ((a + 1.0) - (a - 1.0) * cw + sqa2)) / a0;
    b1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cw)) / a0;
    b2 = (a * ((a + 1.0) - (a - 1.0) * cw - sqa2)) / a0;
    a1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cw)) / a0;
    a2 = ((a + 1.0) + (a - 1.0) * cw - sqa2) / a0;
}

void StudioAudioPlayer::Biquad::process(float& l, float& r) {
    double xl = l;
    double yl = b0 * xl + z1L;
    z1L = b1 * xl - a1 * yl + z2L;
    z2L = b2 * xl - a2 * yl;
    l = static_cast<float>(yl);

    double xr = r;
    double yr = b0 * xr + z1R;
    z1R = b1 * xr - a1 * yr + z2R;
    z2R = b2 * xr - a2 * yr;
    r = static_cast<float>(yr);
}

StudioAudioPlayer::StudioAudioPlayer(core::MusicLibrary& library, const core::HttpClient& http)
    : library_(library), http_(http) {
    last_tick_sec_.store(now_monotonic_sec());
}

StudioAudioPlayer::~StudioAudioPlayer() {
    alive_->store(false);
    stop();
    if (sidecar_thread_ && sidecar_thread_->joinable()) {
        sidecar_thread_->detach();
    }
}

void StudioAudioPlayer::stop_worker_safe() {
    std::unique_ptr<std::thread> wt;
    {
        std::lock_guard lc(worker_lifecycle_mutex_);
        stop_worker_.store(true);
        load_gen_.fetch_add(1);
        wt = std::move(worker_thread_);
    }
    if (wt && wt->joinable()) {
        wt->join();
    }
}

void StudioAudioPlayer::play_track_at(const core::LibraryTrack& track,
                                      std::uint64_t start_pos_ms,
                                      bool start_paused) {
    int start_idx = 0;
    {
        std::lock_guard lock(state_mutex_);
        int existing = -1;
        for (int i = 0; i < static_cast<int>(state_.queue.size()); ++i) {
            if ((!track.video_id.empty() && state_.queue[i].video_id == track.video_id) ||
                (!track.id.empty() && state_.queue[i].id == track.id)) {
                existing = i;
                break;
            }
        }
        if (existing >= 0) {
            start_idx = existing;
        } else {
            state_.queue.push_back(track);
            start_idx = static_cast<int>(state_.queue.size()) - 1;
        }
    }
    start_load_index(start_idx, start_pos_ms, start_paused);
}

void StudioAudioPlayer::play_track(const core::LibraryTrack& track,
                                   const std::vector<core::LibraryTrack>& queue_ctx) {
    int start_idx = 0;
    {
        std::lock_guard lock(state_mutex_);
        state_.queue = queue_ctx.empty() ? std::vector<core::LibraryTrack>{track} : queue_ctx;
        for (int i = 0; i < static_cast<int>(state_.queue.size()); ++i) {
            if ((!track.video_id.empty() && state_.queue[i].video_id == track.video_id) ||
                state_.queue[i].id == track.id) {
                start_idx = i;
                break;
            }
        }
    }
    start_load_index(start_idx);
}

void StudioAudioPlayer::play_search_track(const core::SearchTrack& item,
                                          const std::vector<core::SearchTrack>& list_ctx) {
    auto to_lib = [&](const core::SearchTrack& s) {
        if (auto off = library_.find_offline_audio(s.video_id)) return *off;
        core::LibraryTrack t;
        t.id = "stream_" + s.video_id;
        t.video_id = s.video_id;
        t.title = s.title;
        t.artist = s.artist;
        t.duration_seconds = s.duration_seconds;
        t.thumbnail_url = s.thumbnail_url;
        t.quality_label = "STREAM";
        return t;
    };
    std::vector<core::LibraryTrack> q;
    q.reserve(list_ctx.size());
    for (const auto& s : list_ctx) q.push_back(to_lib(s));
    play_track(to_lib(item), q);
}

void StudioAudioPlayer::play_queue_index(int index) {
    start_load_index(index);
}

void StudioAudioPlayer::add_to_queue(const core::LibraryTrack& track) {
    bool should_play = false;
    {
        std::lock_guard lock(state_mutex_);
        if (!state_.has_track || state_.queue.empty()) {
            state_.queue = {track};
            should_play = true;
        } else {
            state_.queue.push_back(track);
        }
    }
    if (should_play) start_load_index(0);
}

void StudioAudioPlayer::remove_from_queue(int index) {
    std::lock_guard lock(state_mutex_);
    if (index < 0 || index >= static_cast<int>(state_.queue.size()) || index == state_.current_index) return;
    state_.queue.erase(state_.queue.begin() + index);
    if (index < state_.current_index) state_.current_index--;
}

void StudioAudioPlayer::clear_upcoming_queue() {
    std::lock_guard lock(state_mutex_);
    if (!state_.has_track || state_.queue.size() <= 1) return;
    state_.queue = {state_.current_track};
    state_.current_index = 0;
}

void StudioAudioPlayer::start_load_index(int index, std::uint64_t initial_seek_ms, bool start_paused) {
    stop_worker_safe();

    core::LibraryTrack target;
    std::uint64_t gen = 0;
    {
        std::lock_guard lc(worker_lifecycle_mutex_);
        std::lock_guard lock(state_mutex_);
        if (index < 0 || index >= static_cast<int>(state_.queue.size())) return;

        target = state_.queue[index];
        if (auto off = library_.find_offline_audio(target.video_id)) {
            target = *off;
            state_.queue[index] = target;
        }
        gen = load_gen_.fetch_add(1) + 1;
        stop_worker_.store(false);
        paused_.store(start_paused);
        track_finished_flag_.store(false);
        pending_seek_ms_.store(initial_seek_ms > 0 ? static_cast<std::int64_t>(initial_seek_ms) : -1);

        state_.has_track = true;
        state_.current_index = index;
        state_.current_track = target;
        state_.is_playing = !start_paused;
        state_.is_buffering = true;
        state_.position_ms = initial_seek_ms;
        state_.duration_ms = target.duration_seconds * 1000ULL;
        state_.status_error.clear();
        state_.lyrics = {};
        state_.lyrics_loading = true;
        active_sponsors_.clear();

        worker_thread_ = std::make_unique<std::thread>(
            &StudioAudioPlayer::playback_worker, this, gen, target, initial_seek_ms, start_paused);
    }

    library_.record_recently_played(target);
    library_.record_play_start(target);
    fetch_sidecar_async(gen, target);
}

std::optional<StudioAudioPlayer::PrefetchedStream> StudioAudioPlayer::lookup_prefetched_stream(
    const std::string& video_id) {
    if (video_id.empty()) return std::nullopt;
    std::lock_guard lk(prefetch_mutex_);
    auto it = prefetch_cache_.find(video_id);
    if (it == prefetch_cache_.end()) return std::nullopt;
    if (now_monotonic_sec() >= it->second.expires_at_sec) {
        prefetch_cache_.erase(it);
        return std::nullopt;
    }
    return it->second;
}

void StudioAudioPlayer::store_prefetched_stream(const std::string& video_id, PrefetchedStream entry) {
    if (video_id.empty() || entry.url.empty()) return;
    std::lock_guard lk(prefetch_mutex_);
    if (prefetch_cache_.size() >= 32) {
        prefetch_cache_.erase(prefetch_cache_.begin());
    }
    prefetch_cache_[video_id] = std::move(entry);
}

void StudioAudioPlayer::invalidate_prefetched_stream(const std::string& video_id) {
    if (video_id.empty()) return;
    std::lock_guard lk(prefetch_mutex_);
    prefetch_cache_.erase(video_id);
}

void StudioAudioPlayer::prefetch_video_stream(core::HttpClient& local_http, const std::string& video_id) {
    if (video_id.empty() || !alive_->load()) return;
    if (library_.find_offline_audio(video_id).has_value()) return; // already offline 0ms!
    if (lookup_prefetched_stream(video_id).has_value()) return;    // already prefetched & fresh!

    core::ExtractorRegistry registry(local_http);
    const std::string src = (video_id.size() == 11)
        ? ("https://www.youtube.com/watch?v=" + video_id)
        : video_id;
    auto ext = registry.extract(src);
    if (!ext || !alive_->load()) return;
    auto sel = ext->select_streams(core::QualityPreference::AudioOnly);
    if (!sel || !sel->audio.has_value()) return;

    PrefetchedStream entry;
    entry.url = sel->audio->url;
    if (sel->audio->user_agent_override.has_value()) {
        entry.user_agent = *sel->audio->user_agent_override;
    }
    entry.duration_seconds = ext->duration_seconds;
    entry.expires_at_sec = now_monotonic_sec() + 1080.0; // 18-min safe CDN TTL
    store_prefetched_stream(video_id, std::move(entry));
}

void StudioAudioPlayer::fetch_sidecar_async(std::uint64_t gen, core::LibraryTrack track) {
    if (sidecar_thread_ && sidecar_thread_->joinable()) sidecar_thread_->detach();
    auto alive = alive_;
    sidecar_thread_ = std::make_unique<std::thread>([this, alive, gen, track]() {
        try {
            if (!alive->load()) return;
            core::HttpClient local_http;
            auto lyr = core::fetch_synced_lyrics(local_http, track.title, track.artist, track.duration_seconds);
            if (!alive->load()) return;
            std::vector<core::SearchTrack> related;
            std::vector<core::SponsorSegment> sponsors;
            if (track.video_id.size() == 11) {
                if (auto r = core::fetch_related_tracks(local_http, track.video_id, track.artist, true)) {
                    related = std::move(*r);
                }
                if (!alive->load()) return;
                bool want_sb = false;
                {
                    std::lock_guard lock(state_mutex_);
                    want_sb = state_.sponsor_block;
                }
                if (want_sb) {
                    sponsors = core::fetch_sponsor_segments(local_http, track.video_id);
                }
            }
            if (!alive->load()) return;
            std::string next_video_id;
            {
                std::lock_guard lock(state_mutex_);
                if (load_gen_.load() != gen) return;
                if (lyr) state_.lyrics = std::move(*lyr);
                state_.lyrics_loading = false;
                if (!related.empty()) state_.similar_tracks = std::move(related);
                active_sponsors_ = std::move(sponsors);

                // Pick next upcoming track to pre-resolve in background (0ms Next-track transition!)
                if (!state_.queue.empty() && state_.current_index >= 0) {
                    const int next_i = state_.current_index + 1;
                    if (next_i < static_cast<int>(state_.queue.size())) {
                        next_video_id = state_.queue[static_cast<std::size_t>(next_i)].video_id;
                    } else if (state_.autoplay_radio && !state_.similar_tracks.empty()) {
                        next_video_id = state_.similar_tracks[0].video_id;
                    }
                }
            }
            if (!next_video_id.empty() && alive->load() && load_gen_.load() == gen) {
                prefetch_video_stream(local_http, next_video_id);
            }
        } catch (const std::exception& e) {
            core::Logger::instance().warn("AudioSidecar", "Suppressed sidecar exception: {}", e.what());
        } catch (...) {
            core::Logger::instance().warn("AudioSidecar", "Suppressed unknown sidecar exception");
        }
    });
}

void StudioAudioPlayer::playback_worker(std::uint64_t gen,
                                        core::LibraryTrack track,
                                        std::uint64_t initial_seek_ms,
                                        bool start_paused) {
    try {
    (void)initial_seek_ms;
    (void)start_paused;
    std::string media_url;
    std::string user_agent;

    if (!track.local_media_path.empty()) {
        std::error_code ec;
        if (std::filesystem::exists(core::utf8_to_path(track.local_media_path), ec)) {
            media_url = track.local_media_path;
        }
    }

    bool used_prefetch = false;
    auto resolve_fresh_stream = [&]() -> bool {
        core::ExtractorRegistry registry(http_);
        std::string src = (track.video_id.size() == 11)
            ? ("https://www.youtube.com/watch?v=" + track.video_id)
            : track.video_id;
        auto ext = registry.extract(src);
        if (load_gen_.load() != gen || stop_worker_.load()) return false;
        if (!ext) {
            std::lock_guard lock(state_mutex_);
            if (load_gen_.load() == gen) {
                state_.is_buffering = false;
                state_.is_playing = false;
                state_.status_error = ext.error().message;
            }
            return false;
        }
        auto sel = ext->select_streams(core::QualityPreference::AudioOnly);
        if (!sel || !sel->audio.has_value()) {
            std::lock_guard lock(state_mutex_);
            if (load_gen_.load() == gen) {
                state_.is_buffering = false;
                state_.is_playing = false;
                state_.status_error = "No playable audio stream found";
            }
            return false;
        }
        media_url = sel->audio->url;
        user_agent = sel->audio->user_agent_override.value_or(std::string{});
        if (ext->duration_seconds > 0) {
            std::lock_guard lock(state_mutex_);
            if (load_gen_.load() == gen && state_.duration_ms == 0) {
                state_.duration_ms = ext->duration_seconds * 1000ULL;
            }
        }
        store_prefetched_stream(track.video_id, PrefetchedStream{
            media_url, user_agent, ext->duration_seconds, now_monotonic_sec() + 1080.0
        });
        return true;
    };

    if (media_url.empty()) {
        if (auto cached = lookup_prefetched_stream(track.video_id)) {
            media_url = cached->url;
            user_agent = cached->user_agent;
            used_prefetch = true;
            if (cached->duration_seconds > 0) {
                std::lock_guard lock(state_mutex_);
                if (load_gen_.load() == gen && state_.duration_ms == 0) {
                    state_.duration_ms = cached->duration_seconds * 1000ULL;
                }
            }
        } else if (!resolve_fresh_stream()) {
            return;
        }
    }

    if (load_gen_.load() != gen || stop_worker_.load()) return;

    AVFormatContext* fmt_ctx = nullptr;
    auto open_input_url = [&]() -> bool {
        AVDictionary* opts = nullptr;
        if (media_url.starts_with("http://") || media_url.starts_with("https://")) {
            if (!user_agent.empty()) av_dict_set(&opts, "user_agent", user_agent.c_str(), 0);
            av_dict_set(&opts, "reconnect", "1", 0);
            av_dict_set(&opts, "reconnect_streamed", "1", 0);
            av_dict_set(&opts, "reconnect_delay_max", "4", 0);
            av_dict_set(&opts, "rw_timeout", "10000000", 0);
        }
        fmt_ctx = avformat_alloc_context();
        if (fmt_ctx) {
            fmt_ctx->interrupt_callback.callback = [](void* opaque) -> int {
                auto* flag = static_cast<std::atomic<bool>*>(opaque);
                return (flag && flag->load(std::memory_order_relaxed)) ? 1 : 0;
            };
            fmt_ctx->interrupt_callback.opaque = &stop_worker_;
        }
        const int rc = avformat_open_input(&fmt_ctx, media_url.c_str(), nullptr, &opts);
        av_dict_free(&opts);
        return rc >= 0;
    };

    if (!open_input_url()) {
        // If a prefetched URL expired or was rejected, transparently refresh once!
        if (used_prefetch && !stop_worker_.load() && load_gen_.load() == gen) {
            invalidate_prefetched_stream(track.video_id);
            media_url.clear();
            user_agent.clear();
            if (!resolve_fresh_stream() || !open_input_url()) {
                std::lock_guard lock(state_mutex_);
                if (load_gen_.load() == gen) {
                    state_.is_buffering = false;
                    state_.is_playing = false;
                    state_.status_error = "Could not open audio stream";
                }
                return;
            }
        } else {
            std::lock_guard lock(state_mutex_);
            if (load_gen_.load() == gen) {
                state_.is_buffering = false;
                state_.is_playing = false;
                state_.status_error = "Could not open audio stream";
            }
            return;
        }
    }

    auto fail_init = [&](const char* msg) {
        std::lock_guard lock(state_mutex_);
        if (load_gen_.load() == gen) {
            state_.is_buffering = false;
            state_.is_playing = false;
            state_.status_error = msg;
        }
    };

    if (avformat_find_stream_info(fmt_ctx, nullptr) < 0) {
        avformat_close_input(&fmt_ctx);
        fail_init("Could not read audio stream info");
        return;
    }

    int audio_idx = av_find_best_stream(fmt_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (audio_idx < 0) {
        avformat_close_input(&fmt_ctx);
        fail_init("No playable audio track in stream");
        return;
    }

    AVStream* st = fmt_ctx->streams[audio_idx];
    const AVCodec* dec = avcodec_find_decoder(st->codecpar->codec_id);
    if (!dec) {
        avformat_close_input(&fmt_ctx);
        fail_init("Unsupported audio codec");
        return;
    }

    AVCodecContext* dec_ctx = avcodec_alloc_context3(dec);
    if (!dec_ctx) {
        avformat_close_input(&fmt_ctx);
        fail_init("Failed to allocate audio decoder");
        return;
    }
    avcodec_parameters_to_context(dec_ctx, st->codecpar);
    if (avcodec_open2(dec_ctx, dec, nullptr) < 0) {
        avcodec_free_context(&dec_ctx);
        avformat_close_input(&fmt_ctx);
        fail_init("Failed to open audio decoder");
        return;
    }

    if (fmt_ctx->duration > 0) {
        std::uint64_t dur_ms = static_cast<std::uint64_t>(fmt_ctx->duration / 1000LL);
        std::lock_guard lock(state_mutex_);
        if (load_gen_.load() == gen && dur_ms > 0) state_.duration_ms = dur_ms;
    }

    SwrContext* swr = nullptr;
    AVChannelLayout out_layout = AV_CHANNEL_LAYOUT_STEREO;
    AVChannelLayout in_layout = dec_ctx->ch_layout;
    if (in_layout.nb_channels <= 0) av_channel_layout_default(&in_layout, 2);
    const int in_rate = (dec_ctx->sample_rate > 0) ? dec_ctx->sample_rate : kOutSampleRate;
    if (swr_alloc_set_opts2(&swr, &out_layout, AV_SAMPLE_FMT_FLT, kOutSampleRate,
                            &in_layout, dec_ctx->sample_fmt, in_rate, 0, nullptr) < 0 ||
        !swr || swr_init(swr) < 0) {
        if (swr) swr_free(&swr);
        avcodec_free_context(&dec_ctx);
        avformat_close_input(&fmt_ctx);
        std::lock_guard lock(state_mutex_);
        if (load_gen_.load() == gen) {
            state_.is_buffering = false;
            state_.is_playing = false;
            state_.status_error = "Audio resampler init failed";
        }
        return;
    }

    // Open Win32 waveOut stereo 16-bit PCM device
    WAVEFORMATEX wfx{};
    wfx.wFormatTag = WAVE_FORMAT_PCM;
    wfx.nChannels = kOutChannels;
    wfx.nSamplesPerSec = kOutSampleRate;
    wfx.wBitsPerSample = 16;
    wfx.nBlockAlign = wfx.nChannels * (wfx.wBitsPerSample / 8);
    wfx.nAvgBytesPerSec = wfx.nSamplesPerSec * wfx.nBlockAlign;

    HWAVEOUT hwo = nullptr;
    HANDLE wave_evt = CreateEventW(nullptr, FALSE, FALSE, nullptr);
    if (waveOutOpen(&hwo, WAVE_MAPPER, &wfx, reinterpret_cast<DWORD_PTR>(wave_evt), 0, CALLBACK_EVENT) != MMSYSERR_NOERROR) {
        CloseHandle(wave_evt);
        swr_free(&swr);
        avcodec_free_context(&dec_ctx);
        avformat_close_input(&fmt_ctx);
        std::lock_guard lock(state_mutex_);
        if (load_gen_.load() == gen) {
            state_.is_buffering = false;
            state_.is_playing = false;
            state_.status_error = "No Windows audio output device available";
        }
        return;
    }

    std::array<std::vector<std::int16_t>, kNumWaveBuffers> pcm_bufs;
    std::array<WAVEHDR, kNumWaveBuffers> hdrs{};
    for (int i = 0; i < kNumWaveBuffers; ++i) {
        pcm_bufs[i].resize(kFramesPerBuffer * kOutChannels, 0);
        hdrs[i].lpData = reinterpret_cast<LPSTR>(pcm_bufs[i].data());
        hdrs[i].dwBufferLength = static_cast<DWORD>(pcm_bufs[i].size() * sizeof(std::int16_t));
        hdrs[i].dwFlags = WHDR_DONE;
    }

    // 5-band parametric EQ + Low-shelf Bass Boost filters
    static constexpr double kBandFreqs[5] = {60.0, 230.0, 910.0, 3600.0, 14000.0};
    std::array<Biquad, 5> eq_filters{};
    Biquad bass_filter{};

    {
        std::lock_guard lock(state_mutex_);
        if (load_gen_.load() == gen) state_.is_buffering = false;
    }

    AVPacket* pkt = av_packet_alloc();
    AVFrame* frame = av_frame_alloc();
    std::vector<float> float_fifo;
    float_fifo.reserve(kFramesPerBuffer * 8);
    double resample_cursor = 0.0;
    int next_buf = 0;
    bool eof_reached = false;
    bool was_paused = false;

    auto flush_wave_and_fifo = [&]() {
        waveOutReset(hwo);
        for (int i = 0; i < kNumWaveBuffers; ++i) {
            if (hdrs[i].dwFlags & WHDR_PREPARED) waveOutUnprepareHeader(hwo, &hdrs[i], sizeof(WAVEHDR));
            hdrs[i].dwFlags = WHDR_DONE;
        }
        float_fifo.clear();
        resample_cursor = 0.0;
        for (auto& f : eq_filters) f.reset_state();
        bass_filter.reset_state();
    };

    while (!stop_worker_.load() && load_gen_.load() == gen) {
        // Handle Pause/Resume cleanly
        const bool is_p = paused_.load();
        if (is_p != was_paused) {
            if (is_p) waveOutPause(hwo);
            else waveOutRestart(hwo);
            was_paused = is_p;
        }
        if (is_p) {
            Sleep(25);
            continue;
        }

        // Handle Seek requests
        std::int64_t seek_req = pending_seek_ms_.exchange(-1);
        if (seek_req >= 0) {
            std::int64_t ts = av_rescale_q(seek_req, AVRational{1, 1000}, st->time_base);
            av_seek_frame(fmt_ctx, audio_idx, ts, AVSEEK_FLAG_BACKWARD);
            avcodec_flush_buffers(dec_ctx);
            flush_wave_and_fifo();
            eof_reached = false;
            std::lock_guard lock(state_mutex_);
            if (load_gen_.load() == gen) state_.position_ms = static_cast<std::uint64_t>(seek_req);
        }

        // Refresh biquad coefficients when user moves an EQ slider
        if (eq_dirty_.exchange(false)) {
            std::array<float, 5> bands{};
            {
                std::lock_guard lock(state_mutex_);
                bands = state_.eq_bands_db;
            }
            for (int b = 0; b < 5; ++b) {
                eq_filters[b].set_peaking(kOutSampleRate, kBandFreqs[b], 1.1, bands[b]);
            }
            bass_filter.set_low_shelf(kOutSampleRate, 110.0, bass_boost_atomic_.load() * 8.0);
        }

        // Decode enough float stereo samples into float_fifo
        const float rate = pitch_speed_atomic_.load();
        const std::size_t needed_in = static_cast<std::size_t>(kFramesPerBuffer * rate + 8) * kOutChannels;
        while (!eof_reached && float_fifo.size() < needed_in && !stop_worker_.load()) {
            int ret = av_read_frame(fmt_ctx, pkt);
            if (ret < 0) {
                eof_reached = true;
                break;
            }
            if (pkt->stream_index == audio_idx) {
                if (avcodec_send_packet(dec_ctx, pkt) == 0) {
                    while (avcodec_receive_frame(dec_ctx, frame) == 0) {
                        if (frame->pts != AV_NOPTS_VALUE) {
                            std::uint64_t p_ms = static_cast<std::uint64_t>(
                                std::max<std::int64_t>(0, av_rescale_q(frame->pts, st->time_base, AVRational{1, 1000})));
                            std::lock_guard lock(state_mutex_);
                            if (load_gen_.load() == gen) state_.position_ms = p_ms;
                        }
                        if (frame->nb_samples <= 0 || !frame->extended_data) continue;
                        const int src_rate = (dec_ctx->sample_rate > 0) ? dec_ctx->sample_rate : kOutSampleRate;
                        const int64_t max_out_64 = av_rescale_rnd(
                            swr_get_delay(swr, src_rate) + frame->nb_samples,
                            kOutSampleRate, src_rate, AV_ROUND_UP);
                        if (max_out_64 <= 0 || max_out_64 > 1'048'576) continue;
                        const int max_out = static_cast<int>(max_out_64);
                        std::vector<float> tmp(static_cast<std::size_t>(max_out) * kOutChannels);
                        uint8_t* out_ptrs[1] = {reinterpret_cast<uint8_t*>(tmp.data())};
                        int converted = swr_convert(swr, out_ptrs, max_out,
                                                    const_cast<const uint8_t**>(frame->extended_data), frame->nb_samples);
                        if (converted > 0 && converted <= max_out) {
                            float_fifo.insert(float_fifo.end(), tmp.begin(),
                                              tmp.begin() + static_cast<std::size_t>(converted) * kOutChannels);
                        }
                    }
                }
            }
            av_packet_unref(pkt);
        }

        const std::size_t avail_frames = float_fifo.size() / kOutChannels;
        if (avail_frames < 2 && eof_reached) {
            track_finished_flag_.store(true);
            break;
        }
        if (avail_frames < 2) {
            Sleep(10);
            continue;
        }

        // Wait for next waveOut buffer slot to finish playing
        WAVEHDR& hdr = hdrs[next_buf];
        while ((hdr.dwFlags & WHDR_DONE) == 0 && !stop_worker_.load()) {
            WaitForSingleObject(wave_evt, 30);
        }
        if (stop_worker_.load()) break;
        if (hdr.dwFlags & WHDR_PREPARED) {
            waveOutUnprepareHeader(hwo, &hdr, sizeof(WAVEHDR));
        }

        // Compute effective gain (volume + loudness leveling + smooth crossfade tail!)
        float vol = volume_atomic_.load();
        const bool norm = loudness_atomic_.load();
        const bool use_eq = eq_enabled_atomic_.load();
        const float gain_mult = vol * (norm ? 1.55f : 1.0f);

        float cf_gain = 1.0f;
        int cf_s = crossfade_sec_atomic_.load();
        if (cf_s > 0) {
            std::uint64_t pos_ms = 0, dur_ms = 0;
            {
                std::lock_guard lock(state_mutex_);
                pos_ms = state_.position_ms;
                dur_ms = state_.duration_ms;
            }
            if (dur_ms > static_cast<std::uint64_t>(cf_s) * 1000ULL + 2000ULL && pos_ms < dur_ms) {
                std::uint64_t rem = dur_ms - pos_ms;
                std::uint64_t cf_ms = static_cast<std::uint64_t>(cf_s) * 1000ULL;
                if (rem < cf_ms) {
                    float lin = static_cast<float>(rem) / static_cast<float>(cf_ms);
                    cf_gain = std::clamp(0.06f + 0.94f * lin * lin, 0.06f, 1.0f);
                }
            }
        }

        // Resample (Pitch+Speed) + DSP (5-band EQ + Bass Boost + Soft Limiter) -> Int16 PCM
        auto& out_pcm = pcm_bufs[next_buf];
        int produced = 0;
        while (produced < kFramesPerBuffer) {
            std::size_t idx0 = static_cast<std::size_t>(resample_cursor);
            if (idx0 + 1 >= avail_frames) break;
            float frac = static_cast<float>(resample_cursor - static_cast<double>(idx0));
            float l = float_fifo[idx0 * 2] * (1.0f - frac) + float_fifo[(idx0 + 1) * 2] * frac;
            float r = float_fifo[idx0 * 2 + 1] * (1.0f - frac) + float_fifo[(idx0 + 1) * 2 + 1] * frac;

            if (use_eq) {
                for (int b = 0; b < 5; ++b) eq_filters[b].process(l, r);
                if (bass_boost_atomic_.load() > 0.01f) bass_filter.process(l, r);
            }

            l *= gain_mult * cf_gain;
            r *= gain_mult * cf_gain;
            // Clean studio tanh soft-limiter prevents digital harsh clipping even with +6dB bass boost!
            l = std::tanh(l);
            r = std::tanh(r);

            out_pcm[produced * 2] = static_cast<std::int16_t>(std::clamp(l * 32767.0f, -32767.0f, 32767.0f));
            out_pcm[produced * 2 + 1] = static_cast<std::int16_t>(std::clamp(r * 32767.0f, -32767.0f, 32767.0f));
            resample_cursor += static_cast<double>(rate);
            produced++;
        }

        std::size_t consumed_frames = static_cast<std::size_t>(resample_cursor);
        if (consumed_frames > 0 && consumed_frames <= avail_frames) {
            float_fifo.erase(float_fifo.begin(), float_fifo.begin() + static_cast<std::ptrdiff_t>(consumed_frames * 2));
            resample_cursor -= static_cast<double>(consumed_frames);
        }

        if (produced > 0) {
            hdr.dwBufferLength = static_cast<DWORD>(produced * kOutChannels * sizeof(std::int16_t));
            hdr.dwFlags = 0;
            if (waveOutPrepareHeader(hwo, &hdr, sizeof(WAVEHDR)) != MMSYSERR_NOERROR ||
                waveOutWrite(hwo, &hdr, sizeof(WAVEHDR)) != MMSYSERR_NOERROR) {
                // Prevent infinite wait on WHDR_DONE if audio device disconnected mid-track!
                hdr.dwFlags = WHDR_DONE;
                fail_init("Audio output device disconnected");
                break;
            }
            next_buf = (next_buf + 1) % kNumWaveBuffers;
        }
    }

    // Drain cleanly on normal EOF, then ALWAYS call waveOutReset(hwo) unconditionally
    // so Windows winmm NEVER DMA-reads freed stack pcm_bufs (eliminates 0xC0000005 crash!).
    if (track_finished_flag_.load() && !stop_worker_.load()) {
        for (int w = 0; w < 35; ++w) {
            bool all_done = true;
            for (int i = 0; i < kNumWaveBuffers; ++i) {
                if ((hdrs[i].dwFlags & WHDR_DONE) == 0) all_done = false;
            }
            if (all_done || stop_worker_.load()) break;
            Sleep(25);
        }
    }
    waveOutReset(hwo);

    for (int i = 0; i < kNumWaveBuffers; ++i) {
        if (hdrs[i].dwFlags & WHDR_PREPARED) {
            waveOutUnprepareHeader(hwo, &hdrs[i], sizeof(WAVEHDR));
        }
    }
    waveOutClose(hwo);
    CloseHandle(wave_evt);
    av_frame_free(&frame);
    av_packet_free(&pkt);
    swr_free(&swr);
    avcodec_free_context(&dec_ctx);
    avformat_close_input(&fmt_ctx);
    } catch (const std::exception& e) {
        core::Logger::instance().error("AudioPlayer", "Playback worker exception: {}", e.what());
        if (alive_->load()) {
            std::lock_guard lock(state_mutex_);
            if (load_gen_.load() == gen) {
                state_.is_buffering = false;
                state_.is_playing = false;
                state_.status_error = e.what();
            }
        }
    } catch (...) {
        core::Logger::instance().error("AudioPlayer", "Playback worker unknown exception");
        if (alive_->load()) {
            std::lock_guard lock(state_mutex_);
            if (load_gen_.load() == gen) {
                state_.is_buffering = false;
                state_.is_playing = false;
                state_.status_error = "Playback error";
            }
        }
    }
}

void StudioAudioPlayer::toggle_play_pause() {
    std::lock_guard lock(state_mutex_);
    if (!state_.has_track) return;
    bool next_p = !paused_.load();
    paused_.store(next_p);
    state_.is_playing = !next_p;
}

void StudioAudioPlayer::set_paused(bool paused) {
    std::lock_guard lock(state_mutex_);
    if (!state_.has_track) return;
    paused_.store(paused);
    state_.is_playing = !paused;
}

void StudioAudioPlayer::stop() {
    stop_worker_safe();
    std::lock_guard lock(state_mutex_);
    state_.is_playing = false;
    state_.is_buffering = false;
}

void StudioAudioPlayer::skip_next() {
    int next_idx = -1;
    core::SearchTrack radio_pick;
    bool use_radio = false;
    {
        std::lock_guard lock(state_mutex_);
        if (state_.queue.empty()) return;
        if (state_.shuffle && state_.queue.size() > 1) {
            static thread_local std::mt19937 rng{std::random_device{}()};
            std::uniform_int_distribution<int> dist(0, static_cast<int>(state_.queue.size()) - 1);
            next_idx = dist(rng);
            if (next_idx == state_.current_index) next_idx = (next_idx + 1) % static_cast<int>(state_.queue.size());
        } else if (state_.current_index + 1 < static_cast<int>(state_.queue.size())) {
            next_idx = state_.current_index + 1;
        } else if (state_.repeat == RepeatMode::All) {
            next_idx = 0;
        } else if (state_.autoplay_radio && !state_.similar_tracks.empty()) {
            for (const auto& s : state_.similar_tracks) {
                bool in_q = std::any_of(state_.queue.begin(), state_.queue.end(), [&](const core::LibraryTrack& t) {
                    return t.video_id == s.video_id;
                });
                if (!in_q) {
                    radio_pick = s;
                    use_radio = true;
                    break;
                }
            }
            if (!use_radio) {
                radio_pick = state_.similar_tracks.front();
                use_radio = true;
            }
        }
    }
    if (use_radio) {
        core::LibraryTrack t;
        t.id = "radio_" + radio_pick.video_id;
        t.video_id = radio_pick.video_id;
        t.title = radio_pick.title;
        t.artist = radio_pick.artist;
        t.duration_seconds = radio_pick.duration_seconds;
        t.thumbnail_url = radio_pick.thumbnail_url;
        t.quality_label = "STREAM";
        int idx = 0;
        {
            std::lock_guard lock(state_mutex_);
            state_.queue.push_back(t);
            idx = static_cast<int>(state_.queue.size()) - 1;
        }
        start_load_index(idx);
    } else if (next_idx >= 0) {
        start_load_index(next_idx);
    }
}

void StudioAudioPlayer::skip_previous() {
    int prev_idx = -1;
    {
        std::lock_guard lock(state_mutex_);
        if (state_.queue.empty()) return;
        if (state_.position_ms > 4000ULL) {
            pending_seek_ms_.store(0);
            state_.position_ms = 0;
            return;
        }
        prev_idx = (state_.current_index > 0) ? (state_.current_index - 1) : static_cast<int>(state_.queue.size()) - 1;
    }
    start_load_index(prev_idx);
}

void StudioAudioPlayer::seek_to_ms(std::uint64_t target_ms) {
    pending_seek_ms_.store(static_cast<std::int64_t>(target_ms));
    std::lock_guard lock(state_mutex_);
    state_.position_ms = target_ms;
}

void StudioAudioPlayer::set_volume(float vol) {
    vol = std::clamp(vol, 0.0f, 1.0f);
    volume_atomic_.store(vol);
    std::lock_guard lock(state_mutex_);
    state_.volume = vol;
}

void StudioAudioPlayer::toggle_shuffle() {
    std::lock_guard lock(state_mutex_);
    state_.shuffle = !state_.shuffle;
}

void StudioAudioPlayer::cycle_repeat() {
    std::lock_guard lock(state_mutex_);
    state_.repeat = static_cast<RepeatMode>((static_cast<int>(state_.repeat) + 1) % 3);
}

void StudioAudioPlayer::set_autoplay_radio(bool on) {
    std::lock_guard lock(state_mutex_);
    state_.autoplay_radio = on;
}

void StudioAudioPlayer::set_crossfade_seconds(int sec) {
    sec = std::clamp(sec, 0, 12);
    crossfade_sec_atomic_.store(sec);
    std::lock_guard lock(state_mutex_);
    state_.crossfade_sec = sec;
}

void StudioAudioPlayer::set_eq_enabled(bool on) {
    eq_enabled_atomic_.store(on);
    eq_dirty_.store(true);
    std::lock_guard lock(state_mutex_);
    state_.eq_enabled = on;
}

void StudioAudioPlayer::select_eq_preset(EqPreset preset) {
    auto curve = eq_curve_for(preset);
    float bb = (preset == EqPreset::BassBoost) ? 0.65f : (preset == EqPreset::Rock ? 0.30f : 0.0f);
    eq_enabled_atomic_.store(true);
    bass_boost_atomic_.store(bb);
    {
        std::lock_guard lock(state_mutex_);
        state_.eq_enabled = true;
        state_.eq_preset = preset;
        state_.eq_bands_db = curve;
        state_.bass_boost = bb;
    }
    eq_dirty_.store(true);
}

void StudioAudioPlayer::set_eq_band_db(int band_idx, float db) {
    if (band_idx < 0 || band_idx >= 5) return;
    db = std::clamp(db, -12.0f, 12.0f);
    eq_enabled_atomic_.store(true);
    {
        std::lock_guard lock(state_mutex_);
        state_.eq_enabled = true;
        state_.eq_preset = EqPreset::Custom;
        state_.eq_bands_db[band_idx] = db;
    }
    eq_dirty_.store(true);
}

void StudioAudioPlayer::set_bass_boost(float amt) {
    amt = std::clamp(amt, 0.0f, 1.0f);
    bass_boost_atomic_.store(amt);
    eq_enabled_atomic_.store(true);
    {
        std::lock_guard lock(state_mutex_);
        state_.eq_enabled = true;
        state_.bass_boost = amt;
    }
    eq_dirty_.store(true);
}

void StudioAudioPlayer::set_loudness_normalize(bool on) {
    loudness_atomic_.store(on);
    std::lock_guard lock(state_mutex_);
    state_.loudness_normalize = on;
}

void StudioAudioPlayer::set_audio_mood(AudioMood mood) {
    pitch_speed_atomic_.store(mood_rate_for(mood));
    std::lock_guard lock(state_mutex_);
    state_.mood = mood;
}

void StudioAudioPlayer::set_sponsor_block(bool on) {
    std::lock_guard lock(state_mutex_);
    state_.sponsor_block = on;
}

void StudioAudioPlayer::set_sleep_timer_minutes(int mins) {
    std::lock_guard lock(state_mutex_);
    state_.sleep_end_of_track = false;
    state_.sleep_remaining_sec = std::max(0, mins * 60);
    sleep_accum_sec_ = 0.0;
}

void StudioAudioPlayer::set_sleep_end_of_track(bool on) {
    std::lock_guard lock(state_mutex_);
    state_.sleep_end_of_track = on;
    state_.sleep_remaining_sec = 0;
}

void StudioAudioPlayer::on_track_ended() {
    RepeatMode rep = RepeatMode::Off;
    bool stop_at_end = false;
    {
        std::lock_guard lock(state_mutex_);
        rep = state_.repeat;
        stop_at_end = state_.sleep_end_of_track;
        if (stop_at_end) {
            state_.sleep_end_of_track = false;
            state_.is_playing = false;
            paused_.store(true);
            return;
        }
    }
    if (rep == RepeatMode::One) {
        int cur = 0;
        {
            std::lock_guard lock(state_mutex_);
            cur = state_.current_index;
        }
        start_load_index(cur);
    } else {
        skip_next();
    }
}

void StudioAudioPlayer::tick_ui() {
    double now = now_monotonic_sec();
    double dt = std::clamp(now - last_tick_sec_.exchange(now), 0.0, 1.0);

    bool ended = track_finished_flag_.exchange(false);
    if (ended) {
        on_track_ended();
        return;
    }

    core::LibraryTrack cur_for_stats;
    std::uint64_t flush_sec = 0;
    {
        std::lock_guard lock(state_mutex_);
        if (now > sponsor_toast_until_ && !state_.sponsor_toast.empty()) {
            state_.sponsor_toast.clear();
        }
        if (state_.is_playing && !state_.is_buffering && state_.has_track) {
            listen_accum_sec_ += dt;
            if (listen_accum_sec_ >= 5.0) {
                flush_sec = static_cast<std::uint64_t>(listen_accum_sec_);
                listen_accum_sec_ -= static_cast<double>(flush_sec);
                cur_for_stats = state_.current_track;
            }
            // SponsorBlock auto-skip
            if (state_.sponsor_block && !active_sponsors_.empty()) {
                for (auto it = active_sponsors_.begin(); it != active_sponsors_.end(); ++it) {
                    if (state_.position_ms >= it->start_ms && state_.position_ms + 300ULL < it->end_ms) {
                        pending_seek_ms_.store(static_cast<std::int64_t>(it->end_ms));
                        state_.position_ms = it->end_ms;
                        state_.sponsor_toast = "Skipped " + it->category;
                        sponsor_toast_until_ = now + 2.5;
                        active_sponsors_.erase(it);
                        break;
                    }
                }
            }
        }
        if (state_.sleep_remaining_sec > 0) {
            sleep_accum_sec_ += dt;
            if (sleep_accum_sec_ >= 1.0) {
                int dec = static_cast<int>(sleep_accum_sec_);
                sleep_accum_sec_ -= static_cast<double>(dec);
                state_.sleep_remaining_sec = std::max(0, state_.sleep_remaining_sec - dec);
                if (state_.sleep_remaining_sec == 0) {
                    paused_.store(true);
                    state_.is_playing = false;
                }
            }
        }
    }
    if (flush_sec > 0) {
        library_.add_listened_seconds(cur_for_stats, flush_sec);
    }
}

StudioPlaybackSnapshot StudioAudioPlayer::snapshot() const {
    std::lock_guard lock(state_mutex_);
    return state_;
}

} // namespace media::gui
