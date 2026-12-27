#include "gui/video_player.hpp"

#include "core/logger.hpp"

#include <windows.h>
#include <mmsystem.h>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/imgutils.h>
#include <libswresample/swresample.h>
#include <libswscale/swscale.h>
}

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>

namespace media::gui {

namespace {

constexpr int kVidAudioRate = 44100;
constexpr int kVidAudioCh = 2;
constexpr int kVidWaveBufs = 6;

std::string path_to_utf8_str(const std::filesystem::path& p) {
    const auto u8 = p.u8string();
    return std::string(reinterpret_cast<const char*>(u8.data()), u8.size());
}

} // namespace

StudioVideoPlayer::StudioVideoPlayer(ID3D11Device* device) : device_(device) {
    if (device_) {
        device_->GetImmediateContext(&context_);
    }
}

StudioVideoPlayer::~StudioVideoPlayer() {
    close();
    release_d3d_texture();
    if (context_) {
        context_->Release();
        context_ = nullptr;
    }
}

void StudioVideoPlayer::release_d3d_texture() {
    if (frame_srv_) {
        frame_srv_->Release();
        frame_srv_ = nullptr;
    }
    if (frame_tex_) {
        frame_tex_->Release();
        frame_tex_ = nullptr;
    }
    tex_w_ = 0;
    tex_h_ = 0;
}

void StudioVideoPlayer::stop_worker() {
    stop_flag_.store(true);
    if (decode_thread_ && decode_thread_->joinable()) {
        decode_thread_->join();
    }
    decode_thread_.reset();
}

void StudioVideoPlayer::open_file(const std::filesystem::path& path, std::string title) {
    stop_worker();
    const auto my_gen = ++gen_;
    stop_flag_.store(false);
    paused_.store(false);
    pending_seek_ms_.store(-1);

    {
        std::scoped_lock lk(state_mutex_);
        state_.is_open = true;
        state_.is_playing = true;
        state_.is_buffering = true;
        state_.file_path = path;
        state_.title = title.empty() ? path.stem().string() : std::move(title);
        state_.position_ms = 0;
        state_.duration_ms = 0;
        state_.width = 0;
        state_.height = 0;
        state_.error.clear();
    }
    {
        std::scoped_lock lk(frame_mutex_);
        pending_rgba_.clear();
        frame_dirty_ = false;
    }

    decode_thread_ = std::make_unique<std::thread>(&StudioVideoPlayer::decode_loop, this, my_gen, path);
}

void StudioVideoPlayer::close() {
    ++gen_;
    stop_worker();
    {
        std::scoped_lock lk(state_mutex_);
        state_.is_open = false;
        state_.is_playing = false;
        state_.is_buffering = false;
        state_.position_ms = 0;
    }
}

void StudioVideoPlayer::toggle_play_pause() {
    const bool now_paused = !paused_.load();
    paused_.store(now_paused);
    std::scoped_lock lk(state_mutex_);
    state_.is_playing = !now_paused;
}

void StudioVideoPlayer::seek_to_ms(std::uint64_t target_ms) {
    pending_seek_ms_.store(static_cast<std::int64_t>(target_ms));
    std::scoped_lock lk(state_mutex_);
    state_.position_ms = target_ms;
}

void StudioVideoPlayer::seek_relative_ms(std::int64_t delta_ms) {
    std::uint64_t cur = 0, dur = 0;
    {
        std::scoped_lock lk(state_mutex_);
        cur = state_.position_ms;
        dur = state_.duration_ms;
    }
    std::int64_t next = static_cast<std::int64_t>(cur) + delta_ms;
    if (next < 0) next = 0;
    if (dur > 0 && static_cast<std::uint64_t>(next) > dur) next = static_cast<std::int64_t>(dur);
    seek_to_ms(static_cast<std::uint64_t>(next));
}

void StudioVideoPlayer::set_volume(float vol) {
    const float v = std::clamp(vol, 0.0f, 1.0f);
    volume_.store(v);
    std::scoped_lock lk(state_mutex_);
    state_.volume = v;
}

VideoPreviewSnapshot StudioVideoPlayer::snapshot() const {
    std::scoped_lock lk(state_mutex_);
    return state_;
}

ID3D11ShaderResourceView* StudioVideoPlayer::upload_and_get_srv() {
    if (!device_ || !context_) return nullptr;

    std::vector<std::uint8_t> pixels;
    int w = 0, h = 0;
    {
        std::scoped_lock lk(frame_mutex_);
        if (!frame_dirty_ || pending_rgba_.empty() || pending_w_ <= 0 || pending_h_ <= 0) {
            return frame_srv_;
        }
        pixels = pending_rgba_;
        w = pending_w_;
        h = pending_h_;
        frame_dirty_ = false;
    }

    if (!frame_tex_ || tex_w_ != w || tex_h_ != h) {
        release_d3d_texture();
        D3D11_TEXTURE2D_DESC desc{};
        desc.Width = static_cast<UINT>(w);
        desc.Height = static_cast<UINT>(h);
        desc.MipLevels = 1;
        desc.ArraySize = 1;
        desc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
        desc.SampleDesc.Count = 1;
        desc.Usage = D3D11_USAGE_DYNAMIC;
        desc.BindFlags = D3D11_BIND_SHADER_RESOURCE;
        desc.CPUAccessFlags = D3D11_CPU_ACCESS_WRITE;

        if (FAILED(device_->CreateTexture2D(&desc, nullptr, &frame_tex_)) || !frame_tex_) {
            return nullptr;
        }
        D3D11_SHADER_RESOURCE_VIEW_DESC srvd{};
        srvd.Format = desc.Format;
        srvd.ViewDimension = D3D11_SRV_DIMENSION_TEXTURE2D;
        srvd.Texture2D.MipLevels = 1;
        if (FAILED(device_->CreateShaderResourceView(frame_tex_, &srvd, &frame_srv_))) {
            release_d3d_texture();
            return nullptr;
        }
        tex_w_ = w;
        tex_h_ = h;
    }

    D3D11_MAPPED_SUBRESOURCE mapped{};
    if (SUCCEEDED(context_->Map(frame_tex_, 0, D3D11_MAP_WRITE_DISCARD, 0, &mapped))) {
        const std::size_t row_bytes = static_cast<std::size_t>(w) * 4ULL;
        auto* dst = static_cast<std::uint8_t*>(mapped.pData);
        for (int y = 0; y < h; ++y) {
            std::memcpy(dst + static_cast<std::size_t>(y) * mapped.RowPitch,
                        pixels.data() + static_cast<std::size_t>(y) * row_bytes,
                        row_bytes);
        }
        context_->Unmap(frame_tex_, 0);
    }

    return frame_srv_;
}

void StudioVideoPlayer::decode_loop(std::uint64_t my_gen, std::filesystem::path path) {
    AVFormatContext* fmt = nullptr;
    const std::string utf8 = path_to_utf8_str(path);
    if (avformat_open_input(&fmt, utf8.c_str(), nullptr, nullptr) < 0 || !fmt) {
        std::scoped_lock lk(state_mutex_);
        state_.error = "Video dosyasi acilamadi";
        state_.is_buffering = false;
        state_.is_playing = false;
        return;
    }

    auto cleanup_fmt = [&]() {
        if (fmt) avformat_close_input(&fmt);
    };

    if (avformat_find_stream_info(fmt, nullptr) < 0) {
        cleanup_fmt();
        std::scoped_lock lk(state_mutex_);
        state_.error = "Video akisi okunamadi";
        state_.is_buffering = false;
        state_.is_playing = false;
        return;
    }

    const int v_idx = av_find_best_stream(fmt, AVMEDIA_TYPE_VIDEO, -1, -1, nullptr, 0);
    const int a_idx = av_find_best_stream(fmt, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (v_idx < 0) {
        cleanup_fmt();
        std::scoped_lock lk(state_mutex_);
        state_.error = "Video katmani bulunamadi";
        state_.is_buffering = false;
        state_.is_playing = false;
        return;
    }

    const AVCodec* v_dec = avcodec_find_decoder(fmt->streams[v_idx]->codecpar->codec_id);
    AVCodecContext* v_ctx = v_dec ? avcodec_alloc_context3(v_dec) : nullptr;
    if (!v_ctx || avcodec_parameters_to_context(v_ctx, fmt->streams[v_idx]->codecpar) < 0 ||
        avcodec_open2(v_ctx, v_dec, nullptr) < 0) {
        if (v_ctx) avcodec_free_context(&v_ctx);
        cleanup_fmt();
        std::scoped_lock lk(state_mutex_);
        state_.error = "Video kodek cozulemedi";
        state_.is_buffering = false;
        state_.is_playing = false;
        return;
    }

    // Optional synchronized audio decoder
    AVCodecContext* a_ctx = nullptr;
    SwrContext* swr = nullptr;
    HWAVEOUT hwo = nullptr;
    std::array<WAVEHDR, kVidWaveBufs> whdrs{};
    std::array<std::vector<std::int16_t>, kVidWaveBufs> abufs{};
    int next_abuf = 0;

    if (a_idx >= 0) {
        const AVCodec* a_dec = avcodec_find_decoder(fmt->streams[a_idx]->codecpar->codec_id);
        a_ctx = a_dec ? avcodec_alloc_context3(a_dec) : nullptr;
        if (a_ctx && avcodec_parameters_to_context(a_ctx, fmt->streams[a_idx]->codecpar) >= 0 &&
            avcodec_open2(a_ctx, a_dec, nullptr) >= 0) {
            AVChannelLayout out_ch{};
            av_channel_layout_default(&out_ch, kVidAudioCh);
            if (swr_alloc_set_opts2(&swr, &out_ch, AV_SAMPLE_FMT_FLT, kVidAudioRate,
                                    &a_ctx->ch_layout, a_ctx->sample_fmt, a_ctx->sample_rate,
                                    0, nullptr) >= 0 && swr_init(swr) >= 0) {
                WAVEFORMATEX wfx{};
                wfx.wFormatTag = WAVE_FORMAT_PCM;
                wfx.nChannels = kVidAudioCh;
                wfx.nSamplesPerSec = kVidAudioRate;
                wfx.wBitsPerSample = 16;
                wfx.nBlockAlign = (wfx.nChannels * wfx.wBitsPerSample) / 8;
                wfx.nAvgBytesPerSec = wfx.nSamplesPerSec * wfx.nBlockAlign;
                if (waveOutOpen(&hwo, WAVE_MAPPER, &wfx, 0, 0, CALLBACK_NULL) != MMSYSERR_NOERROR) {
                    hwo = nullptr;
                }
            }
            av_channel_layout_uninit(&out_ch);
        }
    }

    // Scale video cleanly to <= 1280px wide for silky-smooth DX11 preview
    int out_w = v_ctx->width;
    int out_h = v_ctx->height;
    if (out_w > 1280 && out_w > 0 && out_h > 0) {
        out_h = static_cast<int>((static_cast<double>(out_h) * 1280.0) / static_cast<double>(out_w));
        out_w = 1280;
    }
    out_w = std::max(2, out_w & ~1);
    out_h = std::max(2, out_h & ~1);

    SwsContext* sws = sws_getContext(
        v_ctx->width, v_ctx->height, v_ctx->pix_fmt,
        out_w, out_h, AV_PIX_FMT_RGBA,
        SWS_BILINEAR, nullptr, nullptr, nullptr);

    const std::uint64_t dur_ms = (fmt->duration != AV_NOPTS_VALUE && fmt->duration > 0)
        ? static_cast<std::uint64_t>(fmt->duration / 1000)
        : 0ULL;
    {
        std::scoped_lock lk(state_mutex_);
        state_.width = out_w;
        state_.height = out_h;
        state_.duration_ms = dur_ms;
        state_.is_buffering = false;
    }

    AVPacket* pkt = av_packet_alloc();
    AVFrame* frm = av_frame_alloc();
    std::vector<std::uint8_t> rgba_buf(static_cast<std::size_t>(out_w) * static_cast<std::size_t>(out_h) * 4ULL);
    std::vector<float> audio_flt;

    const double v_tb = av_q2d(fmt->streams[v_idx]->time_base);
    auto wall_anchor = std::chrono::steady_clock::now();
    double pts_anchor_sec = -1.0;

    while (!stop_flag_.load() && gen_.load() == my_gen) {
        if (paused_.load()) {
            if (hwo) waveOutPause(hwo);
            while (paused_.load() && !stop_flag_.load() && gen_.load() == my_gen) {
                if (pending_seek_ms_.load() >= 0) break;
                std::this_thread::sleep_for(std::chrono::milliseconds(16));
            }
            if (hwo && !stop_flag_.load()) waveOutRestart(hwo);
            pts_anchor_sec = -1.0;
        }

        const std::int64_t seek_req = pending_seek_ms_.exchange(-1);
        if (seek_req >= 0) {
            const std::int64_t ts = seek_req * 1000; // AV_TIME_BASE (us)
            av_seek_frame(fmt, -1, ts, AVSEEK_FLAG_BACKWARD);
            avcodec_flush_buffers(v_ctx);
            if (a_ctx) avcodec_flush_buffers(a_ctx);
            if (hwo) {
                waveOutReset(hwo);
                for (auto& wh : whdrs) {
                    if (wh.dwFlags & WHDR_PREPARED) {
                        waveOutUnprepareHeader(hwo, &wh, sizeof(WAVEHDR));
                    }
                    wh = {};
                }
            }
            pts_anchor_sec = -1.0;
        }

        const int rr = av_read_frame(fmt, pkt);
        if (rr < 0) {
            // Reached end of video -> pause at end so user can replay or seek
            paused_.store(true);
            std::scoped_lock lk(state_mutex_);
            state_.is_playing = false;
            continue;
        }

        if (pkt->stream_index == v_idx && sws) {
            if (avcodec_send_packet(v_ctx, pkt) >= 0) {
                while (avcodec_receive_frame(v_ctx, frm) >= 0) {
                    const std::int64_t best_pts = (frm->best_effort_timestamp != AV_NOPTS_VALUE)
                        ? frm->best_effort_timestamp : frm->pts;
                    const double pts_sec = (best_pts != AV_NOPTS_VALUE) ? (static_cast<double>(best_pts) * v_tb) : 0.0;

                    if (pts_anchor_sec < 0.0) {
                        pts_anchor_sec = pts_sec;
                        wall_anchor = std::chrono::steady_clock::now();
                    } else {
                        const double target_elapsed = pts_sec - pts_anchor_sec;
                        const double now_elapsed = std::chrono::duration<double>(
                            std::chrono::steady_clock::now() - wall_anchor).count();
                        const double wait_s = target_elapsed - now_elapsed;
                        if (wait_s > 0.002 && wait_s < 0.50) {
                            std::this_thread::sleep_for(
                                std::chrono::milliseconds(static_cast<int>(wait_s * 1000.0)));
                        } else if (wait_s < -0.25) {
                            // Drop late frame gently to maintain A/V sync
                            av_frame_unref(frm);
                            continue;
                        }
                    }

                    if (sws && frm->width == v_ctx->width && frm->height == v_ctx->height &&
                        frm->format == v_ctx->pix_fmt) {
                        uint8_t* dst_planes[4] = {rgba_buf.data(), nullptr, nullptr, nullptr};
                        int dst_lines[4] = {out_w * 4, 0, 0, 0};
                        sws_scale(sws, frm->data, frm->linesize, 0, v_ctx->height, dst_planes, dst_lines);
                    }

                    {
                        std::scoped_lock lk(frame_mutex_);
                        pending_rgba_ = rgba_buf;
                        pending_w_ = out_w;
                        pending_h_ = out_h;
                        frame_dirty_ = true;
                    }
                    {
                        std::scoped_lock lk(state_mutex_);
                        state_.position_ms = static_cast<std::uint64_t>(std::max(0.0, pts_sec * 1000.0));
                    }
                    av_frame_unref(frm);
                }
            }
        } else if (pkt->stream_index == a_idx && a_ctx && swr && hwo) {
            if (avcodec_send_packet(a_ctx, pkt) >= 0) {
                while (avcodec_receive_frame(a_ctx, frm) >= 0) {
                    if (stop_flag_.load() || pending_seek_ms_.load() >= 0) {
                        av_frame_unref(frm);
                        break;
                    }
                    const int est_out = swr_get_out_samples(swr, frm->nb_samples);
                    if (est_out <= 0 || frm->nb_samples <= 0 || !frm->extended_data) {
                        av_frame_unref(frm);
                        continue;
                    }
                    const int max_out = est_out + 32;
                    audio_flt.resize(static_cast<std::size_t>(max_out) * kVidAudioCh);
                    uint8_t* out_ptr[1] = {reinterpret_cast<uint8_t*>(audio_flt.data())};
                    const int got = swr_convert(swr, out_ptr, max_out,
                                                const_cast<const uint8_t**>(frm->extended_data), frm->nb_samples);
                    if (got > 0) {
                        auto& wh = whdrs[static_cast<std::size_t>(next_abuf)];
                        while ((wh.dwFlags & WHDR_INQUEUE) && !stop_flag_.load() && pending_seek_ms_.load() < 0) {
                            std::this_thread::sleep_for(std::chrono::milliseconds(4));
                        }
                        if (stop_flag_.load() || pending_seek_ms_.load() >= 0) {
                            av_frame_unref(frm);
                            break;
                        }
                        if (wh.dwFlags & WHDR_PREPARED) {
                            waveOutUnprepareHeader(hwo, &wh, sizeof(WAVEHDR));
                        }
                        auto& pcm = abufs[static_cast<std::size_t>(next_abuf)];
                        pcm.resize(static_cast<std::size_t>(got) * kVidAudioCh);
                        const float vol = volume_.load();
                        for (std::size_t i = 0; i < pcm.size(); ++i) {
                            const float s = std::clamp(audio_flt[i] * vol, -1.0f, 1.0f);
                            pcm[i] = static_cast<std::int16_t>(s * 32767.0f);
                        }
                        wh = {};
                        wh.lpData = reinterpret_cast<LPSTR>(pcm.data());
                        wh.dwBufferLength = static_cast<DWORD>(pcm.size() * sizeof(std::int16_t));
                        if (waveOutPrepareHeader(hwo, &wh, sizeof(WAVEHDR)) == MMSYSERR_NOERROR) {
                            if (waveOutWrite(hwo, &wh, sizeof(WAVEHDR)) != MMSYSERR_NOERROR) {
                                waveOutUnprepareHeader(hwo, &wh, sizeof(WAVEHDR));
                                wh = {};
                            } else {
                                next_abuf = (next_abuf + 1) % kVidWaveBufs;
                            }
                        }
                    }
                    av_frame_unref(frm);
                }
            }
        }
        av_packet_unref(pkt);
    }

    if (hwo) {
        waveOutReset(hwo);
        for (auto& wh : whdrs) {
            if (wh.dwFlags & WHDR_PREPARED) {
                waveOutUnprepareHeader(hwo, &wh, sizeof(WAVEHDR));
            }
        }
        waveOutClose(hwo);
    }
    if (swr) swr_free(&swr);
    if (a_ctx) avcodec_free_context(&a_ctx);
    if (sws) sws_freeContext(sws);
    av_frame_free(&frm);
    av_packet_free(&pkt);
    avcodec_free_context(&v_ctx);
    cleanup_fmt();
}

} // namespace media::gui
