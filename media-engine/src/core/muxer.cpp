#include "core/muxer.hpp"

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/audio_fifo.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/dict.h>
#include <libavutil/log.h>
#include <libavutil/mem.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
}

#include <algorithm>
#include <cctype>
#include <cstring>
#include <format>
#include <memory>
#include <string>

namespace media::core {

namespace {

std::string av_err_str(int errnum) {
    char buf[AV_ERROR_MAX_STRING_SIZE] = {};
    av_strerror(errnum, buf, sizeof(buf));
    return std::string(buf);
}

std::string to_lower_str(std::string_view s) {
    std::string out;
    out.reserve(s.size());
    for (unsigned char c : s) out.push_back(static_cast<char>(std::tolower(c)));
    return out;
}

struct AVInputDeleter {
    void operator()(AVFormatContext* ctx) const noexcept {
        if (ctx) avformat_close_input(&ctx);
    }
};

struct AVOutputDeleter {
    void operator()(AVFormatContext* ctx) const noexcept {
        if (ctx) {
            if (ctx->oformat && !(ctx->oformat->flags & AVFMT_NOFILE) && ctx->pb) {
                avio_closep(&ctx->pb);
            }
            avformat_free_context(ctx);
        }
    }
};

struct AVPacketDeleter {
    void operator()(AVPacket* pkt) const noexcept {
        if (pkt) av_packet_free(&pkt);
    }
};

struct AVFrameDeleter {
    void operator()(AVFrame* f) const noexcept {
        if (f) av_frame_free(&f);
    }
};

struct AVCodecCtxDeleter {
    void operator()(AVCodecContext* c) const noexcept {
        if (c) avcodec_free_context(&c);
    }
};

struct SwrDeleter {
    void operator()(SwrContext* s) const noexcept {
        if (s) swr_free(&s);
    }
};

struct AudioFifoDeleter {
    void operator()(AVAudioFifo* f) const noexcept {
        if (f) av_audio_fifo_free(f);
    }
};

using AVInputPtr = std::unique_ptr<AVFormatContext, AVInputDeleter>;
using AVOutputPtr = std::unique_ptr<AVFormatContext, AVOutputDeleter>;
using AVPacketPtr = std::unique_ptr<AVPacket, AVPacketDeleter>;
using AVFramePtr = std::unique_ptr<AVFrame, AVFrameDeleter>;
using AVCodecCtxPtr = std::unique_ptr<AVCodecContext, AVCodecCtxDeleter>;
using SwrPtr = std::unique_ptr<SwrContext, SwrDeleter>;
using AudioFifoPtr = std::unique_ptr<AVAudioFifo, AudioFifoDeleter>;

Result<AVInputPtr> open_input(const std::filesystem::path& path) {
    AVFormatContext* raw = nullptr;
    const std::string path_str = path_to_utf8(path);
    int ret = avformat_open_input(&raw, path_str.c_str(), nullptr, nullptr);
    if (ret < 0) {
        return make_error(ErrorCode::MuxerError,
                          std::format("Failed to open input '{}': {}", path_str, av_err_str(ret)));
    }
    AVInputPtr ptr(raw);
    ret = avformat_find_stream_info(ptr.get(), nullptr);
    if (ret < 0) {
        return make_error(ErrorCode::MuxerError,
                          std::format("Failed to inspect stream '{}': {}", path_str, av_err_str(ret)));
    }
    return ptr;
}

void apply_metadata_and_chapters(AVFormatContext* out_ctx, const MuxMetadata& meta) {
    if (!meta.title.empty()) {
        av_dict_set(&out_ctx->metadata, "title", meta.title.c_str(), 0);
    }
    if (!meta.artist.empty()) {
        av_dict_set(&out_ctx->metadata, "artist", meta.artist.c_str(), 0);
    }
    if (!meta.comment.empty()) {
        av_dict_set(&out_ctx->metadata, "comment", meta.comment.c_str(), 0);
    }

    if (!meta.chapters.empty()) {
        const auto count = static_cast<unsigned int>(meta.chapters.size());
        auto** chaps = static_cast<AVChapter**>(av_malloc_array(count, sizeof(AVChapter*)));
        if (chaps) {
            unsigned int added = 0;
            for (std::size_t i = 0; i < meta.chapters.size(); ++i) {
                auto* ch = static_cast<AVChapter*>(av_mallocz(sizeof(AVChapter)));
                if (!ch) continue;
                ch->id = static_cast<int64_t>(i + 1);
                ch->time_base = AVRational{1, 1000};
                ch->start = static_cast<int64_t>(meta.chapters[i].start_ms);
                ch->end = static_cast<int64_t>(meta.chapters[i].end_ms);
                av_dict_set(&ch->metadata, "title", meta.chapters[i].title.c_str(), 0);
                chaps[added++] = ch;
            }
            out_ctx->chapters = chaps;
            out_ctx->nb_chapters = added;
        }
    }
}

bool container_supports_attached_pic(const std::filesystem::path& out_path) {
    const auto ext = to_lower_str(out_path.extension().string());
    return ext == ".mp4" || ext == ".m4a" || ext == ".mp3" || ext == ".flac" || ext == ".mkv";
}

bool parse_image_dimensions(const std::vector<std::uint8_t>& data,
                            int& width,
                            int& height,
                            bool& is_png) {
    width = 0;
    height = 0;
    is_png = false;
    if (data.size() < 24) return false;

    // PNG IHDR: bytes 0..7 signature, bytes 16..19 width, 20..23 height (big-endian)
    if (data[0] == 0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47) {
        is_png = true;
        width = (static_cast<int>(data[16]) << 24) | (static_cast<int>(data[17]) << 16) |
                (static_cast<int>(data[18]) << 8) | static_cast<int>(data[19]);
        height = (static_cast<int>(data[20]) << 24) | (static_cast<int>(data[21]) << 16) |
                 (static_cast<int>(data[22]) << 8) | static_cast<int>(data[23]);
        return width > 0 && height > 0;
    }

    // JPEG SOF0/SOF1/SOF2 markers (0xFFC0..0xFFC3)
    if (data[0] == 0xFF && data[1] == 0xD8) {
        std::size_t i = 2;
        while (i + 9 < data.size()) {
            if (data[i] != 0xFF) { ++i; continue; }
            while (i < data.size() && data[i] == 0xFF) ++i;
            if (i >= data.size()) break;
            const std::uint8_t marker = data[i++];
            if (marker == 0xD8 || marker == 0xD9 || marker == 0x01 ||
                (marker >= 0xD0 && marker <= 0xD7)) {
                continue;
            }
            if (i + 2 > data.size()) break;
            const std::uint16_t seg_len =
                static_cast<std::uint16_t>((data[i] << 8) | data[i + 1]);
            if (seg_len < 2 || i + seg_len > data.size()) break;
            if (marker == 0xC0 || marker == 0xC1 || marker == 0xC2 || marker == 0xC3) {
                if (i + 7 < data.size()) {
                    height = (static_cast<int>(data[i + 3]) << 8) | static_cast<int>(data[i + 4]);
                    width = (static_cast<int>(data[i + 5]) << 8) | static_cast<int>(data[i + 6]);
                    return width > 0 && height > 0;
                }
            }
            i += seg_len;
        }
    }
    return false;
}

AVStream* add_attached_pic_stream(AVFormatContext* out_ctx,
                                  const std::filesystem::path& out_path,
                                  const std::vector<std::uint8_t>& thumb) {
    if (thumb.size() < 24 || !container_supports_attached_pic(out_path)) {
        return nullptr;
    }

    int img_w = 0, img_h = 0;
    bool is_png = false;
    if (!parse_image_dimensions(thumb, img_w, img_h, is_png)) {
        return nullptr;
    }

    AVStream* pic_st = avformat_new_stream(out_ctx, nullptr);
    if (!pic_st) return nullptr;

    pic_st->codecpar->codec_type = AVMEDIA_TYPE_VIDEO;
    pic_st->codecpar->codec_id = is_png ? AV_CODEC_ID_PNG : AV_CODEC_ID_MJPEG;
    pic_st->codecpar->codec_tag = 0;
    pic_st->codecpar->width = img_w;
    pic_st->codecpar->height = img_h;
    pic_st->codecpar->format = is_png ? AV_PIX_FMT_RGBA : AV_PIX_FMT_YUVJ420P;
    pic_st->disposition |= AV_DISPOSITION_ATTACHED_PIC;
    pic_st->time_base = AVRational{1, 90000};
    av_dict_set(&pic_st->metadata, "title", "Cover", 0);
    return pic_st;
}

void write_attached_pic_packet(AVFormatContext* out_ctx,
                               AVStream* pic_st,
                               const std::vector<std::uint8_t>& thumb) {
    if (!pic_st || thumb.empty()) return;
    AVPacketPtr pkt(av_packet_alloc());
    if (!pkt) return;
    if (av_new_packet(pkt.get(), static_cast<int>(thumb.size())) == 0) {
        std::memcpy(pkt->data, thumb.data(), thumb.size());
        pkt->stream_index = pic_st->index;
        pkt->flags |= AV_PKT_FLAG_KEY;
        pkt->pts = 0;
        pkt->dts = 0;
        (void)av_interleaved_write_frame(out_ctx, pkt.get());
    }
}

struct SubtitleEmbedContext {
    AVInputPtr sub_in;
    int sub_in_idx{-1};
    AVCodecCtxPtr dec_ctx;
    AVCodecCtxPtr enc_ctx;
    AVStream* out_stream{nullptr};
};

std::optional<SubtitleEmbedContext> prepare_subtitle_stream(
    AVFormatContext* out_ctx,
    const std::filesystem::path& out_path,
    const MuxMetadata& meta) {

    if (meta.subtitle_path.empty() || !std::filesystem::exists(meta.subtitle_path)) {
        return std::nullopt;
    }
    const auto ext = to_lower_str(out_path.extension().string());
    AVCodecID target_codec = AV_CODEC_ID_NONE;
    if (ext == ".mp4") target_codec = AV_CODEC_ID_MOV_TEXT;
    else if (ext == ".mkv") target_codec = AV_CODEC_ID_SUBRIP;
    else if (ext == ".webm") target_codec = AV_CODEC_ID_WEBVTT;
    else return std::nullopt;

    auto sin = open_input(meta.subtitle_path);
    if (!sin) return std::nullopt;

    const int sidx = av_find_best_stream(sin->get(), AVMEDIA_TYPE_SUBTITLE, -1, -1, nullptr, 0);
    if (sidx < 0) return std::nullopt;

    const AVCodec* dec = avcodec_find_decoder((*sin)->streams[sidx]->codecpar->codec_id);
    const AVCodec* enc = avcodec_find_encoder(target_codec);
    if (!dec || !enc) return std::nullopt;

    AVCodecCtxPtr dctx(avcodec_alloc_context3(dec));
    AVCodecCtxPtr ectx(avcodec_alloc_context3(enc));
    if (!dctx || !ectx) return std::nullopt;

    if (avcodec_parameters_to_context(dctx.get(), (*sin)->streams[sidx]->codecpar) < 0 ||
        avcodec_open2(dctx.get(), dec, nullptr) < 0) {
        return std::nullopt;
    }

    ectx->time_base = AVRational{1, 1000};
    if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) {
        ectx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    }
    if (avcodec_open2(ectx.get(), enc, nullptr) < 0) {
        return std::nullopt;
    }

    AVStream* ost = avformat_new_stream(out_ctx, nullptr);
    if (!ost) return std::nullopt;
    if (avcodec_parameters_from_context(ost->codecpar, ectx.get()) < 0) {
        return std::nullopt;
    }
    ost->time_base = AVRational{1, 1000};
    if (!meta.subtitle_lang.empty()) {
        av_dict_set(&ost->metadata, "language", meta.subtitle_lang.c_str(), 0);
    }

    SubtitleEmbedContext sctx;
    sctx.sub_in = std::move(*sin);
    sctx.sub_in_idx = sidx;
    sctx.dec_ctx = std::move(dctx);
    sctx.enc_ctx = std::move(ectx);
    sctx.out_stream = ost;
    return sctx;
}

void write_subtitle_packets(AVFormatContext* out_ctx, SubtitleEmbedContext& sctx) {
    AVStream* in_st = sctx.sub_in->streams[sctx.sub_in_idx];
    AVPacketPtr in_pkt(av_packet_alloc());
    if (!in_pkt) return;

    std::vector<uint8_t> enc_buf(64 * 1024);
    while (av_read_frame(sctx.sub_in.get(), in_pkt.get()) >= 0) {
        if (in_pkt->stream_index != sctx.sub_in_idx) {
            av_packet_unref(in_pkt.get());
            continue;
        }
        AVSubtitle sub{};
        int got_sub = 0;
        if (avcodec_decode_subtitle2(sctx.dec_ctx.get(), &sub, &got_sub, in_pkt.get()) >= 0 && got_sub) {
            const int encoded_len = avcodec_encode_subtitle(
                sctx.enc_ctx.get(), enc_buf.data(), static_cast<int>(enc_buf.size()), &sub);
            if (encoded_len > 0) {
                AVPacketPtr out_pkt(av_packet_alloc());
                if (out_pkt && av_new_packet(out_pkt.get(), encoded_len) == 0) {
                    std::memcpy(out_pkt->data, enc_buf.data(), static_cast<std::size_t>(encoded_len));
                    out_pkt->stream_index = sctx.out_stream->index;
                    out_pkt->pts = av_rescale_q(in_pkt->pts, in_st->time_base, sctx.out_stream->time_base);
                    out_pkt->dts = out_pkt->pts;
                    out_pkt->duration = av_rescale_q(in_pkt->duration, in_st->time_base, sctx.out_stream->time_base);
                    (void)av_interleaved_write_frame(out_ctx, out_pkt.get());
                }
            }
            avsubtitle_free(&sub);
        }
        av_packet_unref(in_pkt.get());
    }
}

Result<void> copy_stream_packets(AVFormatContext* in_ctx,
                                 int in_stream_idx,
                                 AVFormatContext* out_ctx,
                                 int out_stream_idx,
                                 AVPacket* pkt,
                                 std::stop_token stop) {
    AVStream* in_stream = in_ctx->streams[in_stream_idx];
    AVStream* out_stream = out_ctx->streams[out_stream_idx];

    while (true) {
        if (stop.stop_requested()) {
            return make_error(ErrorCode::Cancelled, "Muxing cancelled");
        }
        int ret = av_read_frame(in_ctx, pkt);
        if (ret == AVERROR_EOF) break;
        if (ret < 0) {
            return make_error(ErrorCode::MuxerError,
                              std::format("Error reading packet: {}", av_err_str(ret)));
        }
        if (pkt->stream_index != in_stream_idx) {
            av_packet_unref(pkt);
            continue;
        }
        pkt->stream_index = out_stream_idx;
        av_packet_rescale_ts(pkt, in_stream->time_base, out_stream->time_base);
        pkt->pos = -1;

        ret = av_interleaved_write_frame(out_ctx, pkt);
        av_packet_unref(pkt);
        if (ret < 0) {
            return make_error(ErrorCode::MuxerError,
                              std::format("Error writing interleaved packet: {}", av_err_str(ret)));
        }
    }
    return ok();
}

} // namespace

std::optional<AudioOutputFormat> parse_audio_output_format(std::string_view s) {
    const auto low = to_lower_str(s);
    if (low == "original" || low == "auto" || low == "m4a" || low == "copy") return AudioOutputFormat::Original;
    if (low == "mp3") return AudioOutputFormat::Mp3;
    if (low == "flac") return AudioOutputFormat::Flac;
    if (low == "opus") return AudioOutputFormat::Opus;
    return std::nullopt;
}

std::string audio_format_extension(AudioOutputFormat fmt) {
    switch (fmt) {
        case AudioOutputFormat::Mp3:  return "mp3";
        case AudioOutputFormat::Flac: return "flac";
        case AudioOutputFormat::Opus: return "opus";
        case AudioOutputFormat::Original:
        default: return "m4a";
    }
}

Result<std::filesystem::path> MediaMuxer::mux(const std::filesystem::path& video_path,
                                              const std::filesystem::path& audio_path,
                                              const std::filesystem::path& output_path,
                                              const MuxMetadata& meta,
                                              std::stop_token stop) {
    av_log_set_level(AV_LOG_ERROR);

    auto v_in = open_input(video_path);
    if (!v_in) return v_in.error();

    auto a_in = open_input(audio_path);
    if (!a_in) return a_in.error();

    const int v_idx = av_find_best_stream(v_in->get(), AVMEDIA_TYPE_VIDEO, -1, -1, nullptr, 0);
    if (v_idx < 0) {
        return make_error(ErrorCode::MuxerError, "No video stream found in downloaded video file");
    }
    const int a_idx = av_find_best_stream(a_in->get(), AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (a_idx < 0) {
        return make_error(ErrorCode::MuxerError, "No audio stream found in downloaded audio file");
    }

    if (output_path.has_parent_path()) {
        std::error_code ec;
        std::filesystem::create_directories(output_path.parent_path(), ec);
    }

    const std::string out_str = path_to_utf8(output_path);
    AVFormatContext* raw_out = nullptr;
    int ret = avformat_alloc_output_context2(&raw_out, nullptr, nullptr, out_str.c_str());
    if (ret < 0 || !raw_out) {
        return make_error(ErrorCode::MuxerError,
                          std::format("Cannot allocate output context '{}': {}",
                                      out_str, av_err_str(ret)));
    }
    AVOutputPtr out_ctx(raw_out);

    // Output video stream
    AVStream* out_v = avformat_new_stream(out_ctx.get(), nullptr);
    if (!out_v) return make_error(ErrorCode::MuxerError, "Failed to create output video stream");
    ret = avcodec_parameters_copy(out_v->codecpar, (*v_in)->streams[v_idx]->codecpar);
    if (ret < 0) return make_error(ErrorCode::MuxerError, av_err_str(ret));
    out_v->codecpar->codec_tag = 0;
    out_v->time_base = (*v_in)->streams[v_idx]->time_base;

    // Output audio stream
    AVStream* out_a = avformat_new_stream(out_ctx.get(), nullptr);
    if (!out_a) return make_error(ErrorCode::MuxerError, "Failed to create output audio stream");
    ret = avcodec_parameters_copy(out_a->codecpar, (*a_in)->streams[a_idx]->codecpar);
    if (ret < 0) return make_error(ErrorCode::MuxerError, av_err_str(ret));
    out_a->codecpar->codec_tag = 0;
    out_a->time_base = (*a_in)->streams[a_idx]->time_base;

    // Optional embedded subtitle stream + cover art + metadata + chapters
    auto sub_ctx = prepare_subtitle_stream(out_ctx.get(), output_path, meta);
    AVStream* pic_st = add_attached_pic_stream(out_ctx.get(), output_path, meta.thumbnail_bytes);
    apply_metadata_and_chapters(out_ctx.get(), meta);

    if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) {
        ret = avio_open(&out_ctx->pb, out_str.c_str(), AVIO_FLAG_WRITE);
        if (ret < 0) {
            return make_error(ErrorCode::MuxerError,
                              std::format("Failed to open output file '{}': {}",
                                          out_str, av_err_str(ret)));
        }
    }

    AVDictionary* opts = nullptr;
    if (to_lower_str(output_path.extension().string()) == ".mp4") {
        av_dict_set(&opts, "movflags", "+faststart", 0);
    }
    ret = avformat_write_header(out_ctx.get(), &opts);
    av_dict_free(&opts);
    if (ret < 0) {
        return make_error(ErrorCode::MuxerError,
                          std::format("Failed to write container header: {}", av_err_str(ret)));
    }

    write_attached_pic_packet(out_ctx.get(), pic_st, meta.thumbnail_bytes);

    AVPacketPtr pkt(av_packet_alloc());
    if (!pkt) return make_error(ErrorCode::MuxerError, "Failed to allocate AVPacket");

    if (auto vr = copy_stream_packets(v_in->get(), v_idx, out_ctx.get(), out_v->index, pkt.get(), stop);
        !vr) {
        return vr.error();
    }
    if (auto ar = copy_stream_packets(a_in->get(), a_idx, out_ctx.get(), out_a->index, pkt.get(), stop);
        !ar) {
        return ar.error();
    }
    if (sub_ctx.has_value()) {
        write_subtitle_packets(out_ctx.get(), *sub_ctx);
    }

    ret = av_write_trailer(out_ctx.get());
    if (ret < 0) {
        return make_error(ErrorCode::MuxerError,
                          std::format("Failed to write container trailer: {}", av_err_str(ret)));
    }

    return output_path;
}

Result<std::filesystem::path> MediaMuxer::remux_single(const std::filesystem::path& input_path,
                                                       const std::filesystem::path& output_path,
                                                       const MuxMetadata& meta,
                                                       std::stop_token stop) {
    av_log_set_level(AV_LOG_ERROR);

    auto in_ctx = open_input(input_path);
    if (!in_ctx) return in_ctx.error();

    if (output_path.has_parent_path()) {
        std::error_code ec;
        std::filesystem::create_directories(output_path.parent_path(), ec);
    }

    const std::string out_str = path_to_utf8(output_path);
    AVFormatContext* raw_out = nullptr;
    int ret = avformat_alloc_output_context2(&raw_out, nullptr, nullptr, out_str.c_str());
    if (ret < 0 || !raw_out) {
        return make_error(ErrorCode::MuxerError,
                          std::format("Cannot allocate output context '{}': {}", out_str, av_err_str(ret)));
    }
    AVOutputPtr out_ctx(raw_out);

    std::vector<int> stream_map((*in_ctx)->nb_streams, -1);
    for (unsigned int i = 0; i < (*in_ctx)->nb_streams; ++i) {
        AVStream* in_st = (*in_ctx)->streams[i];
        if (in_st->codecpar->codec_type != AVMEDIA_TYPE_VIDEO &&
            in_st->codecpar->codec_type != AVMEDIA_TYPE_AUDIO &&
            in_st->codecpar->codec_type != AVMEDIA_TYPE_SUBTITLE) {
            continue;
        }
        AVStream* out_st = avformat_new_stream(out_ctx.get(), nullptr);
        if (!out_st) return make_error(ErrorCode::MuxerError, "Failed to allocate output stream");
        ret = avcodec_parameters_copy(out_st->codecpar, in_st->codecpar);
        if (ret < 0) return make_error(ErrorCode::MuxerError, av_err_str(ret));
        out_st->codecpar->codec_tag = 0;
        out_st->time_base = in_st->time_base;
        stream_map[i] = out_st->index;
    }

    auto sub_ctx = prepare_subtitle_stream(out_ctx.get(), output_path, meta);
    AVStream* pic_st = add_attached_pic_stream(out_ctx.get(), output_path, meta.thumbnail_bytes);
    apply_metadata_and_chapters(out_ctx.get(), meta);

    if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) {
        ret = avio_open(&out_ctx->pb, out_str.c_str(), AVIO_FLAG_WRITE);
        if (ret < 0) {
            return make_error(ErrorCode::MuxerError,
                              std::format("Cannot open output '{}': {}", out_str, av_err_str(ret)));
        }
    }

    AVDictionary* opts = nullptr;
    if (to_lower_str(output_path.extension().string()) == ".mp4") {
        av_dict_set(&opts, "movflags", "+faststart", 0);
    }
    ret = avformat_write_header(out_ctx.get(), &opts);
    av_dict_free(&opts);
    if (ret < 0) {
        return make_error(ErrorCode::MuxerError,
                          std::format("Failed to write header: {}", av_err_str(ret)));
    }

    write_attached_pic_packet(out_ctx.get(), pic_st, meta.thumbnail_bytes);

    AVPacketPtr pkt(av_packet_alloc());
    if (!pkt) return make_error(ErrorCode::MuxerError, "Failed to allocate AVPacket");

    while (true) {
        if (stop.stop_requested()) return make_error(ErrorCode::Cancelled, "Remux cancelled");
        ret = av_read_frame(in_ctx->get(), pkt.get());
        if (ret == AVERROR_EOF) break;
        if (ret < 0) return make_error(ErrorCode::MuxerError, av_err_str(ret));

        const int out_idx = (pkt->stream_index >= 0 &&
                             static_cast<std::size_t>(pkt->stream_index) < stream_map.size())
                                ? stream_map[static_cast<std::size_t>(pkt->stream_index)]
                                : -1;
        if (out_idx < 0) {
            av_packet_unref(pkt.get());
            continue;
        }
        AVStream* in_st = (*in_ctx)->streams[pkt->stream_index];
        AVStream* out_st = out_ctx->streams[out_idx];
        pkt->stream_index = out_idx;
        av_packet_rescale_ts(pkt.get(), in_st->time_base, out_st->time_base);
        pkt->pos = -1;

        ret = av_interleaved_write_frame(out_ctx.get(), pkt.get());
        av_packet_unref(pkt.get());
        if (ret < 0) return make_error(ErrorCode::MuxerError, av_err_str(ret));
    }

    if (sub_ctx.has_value()) {
        write_subtitle_packets(out_ctx.get(), *sub_ctx);
    }

    ret = av_write_trailer(out_ctx.get());
    if (ret < 0) return make_error(ErrorCode::MuxerError, av_err_str(ret));

    return output_path;
}

Result<std::filesystem::path> MediaMuxer::transcode_audio(const std::filesystem::path& input_path,
                                                          const std::filesystem::path& output_path,
                                                          AudioOutputFormat format,
                                                          const MuxMetadata& meta,
                                                          std::stop_token stop) {
    if (format == AudioOutputFormat::Original) {
        return remux_single(input_path, output_path, meta, stop);
    }

    av_log_set_level(AV_LOG_ERROR);

    auto in_ctx = open_input(input_path);
    if (!in_ctx) return in_ctx.error();

    const int a_idx = av_find_best_stream(in_ctx->get(), AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (a_idx < 0) {
        return make_error(ErrorCode::MuxerError, "No audio stream found for transcoding");
    }

    AVStream* in_st = (*in_ctx)->streams[a_idx];
    const AVCodec* dec = avcodec_find_decoder(in_st->codecpar->codec_id);
    if (!dec) return make_error(ErrorCode::MuxerError, "Unsupported input audio codec");

    AVCodecCtxPtr dec_ctx(avcodec_alloc_context3(dec));
    if (!dec_ctx) return make_error(ErrorCode::MuxerError, "Cannot allocate decoder context");
    if (avcodec_parameters_to_context(dec_ctx.get(), in_st->codecpar) < 0 ||
        avcodec_open2(dec_ctx.get(), dec, nullptr) < 0) {
        return make_error(ErrorCode::MuxerError, "Failed to open audio decoder");
    }

    // Choose target encoder
    const AVCodec* enc = nullptr;
    AVSampleFormat target_fmt = AV_SAMPLE_FMT_FLTP;
    int target_sample_rate = dec_ctx->sample_rate > 0 ? dec_ctx->sample_rate : 48000;
    int64_t target_bitrate = 320000;

    switch (format) {
        case AudioOutputFormat::Mp3:
            enc = avcodec_find_encoder_by_name("libmp3lame");
            if (!enc) enc = avcodec_find_encoder(AV_CODEC_ID_MP3);
            target_fmt = AV_SAMPLE_FMT_FLTP;
            target_sample_rate = (target_sample_rate == 44100 || target_sample_rate == 48000)
                                     ? target_sample_rate : 48000;
            target_bitrate = 320000;
            break;
        case AudioOutputFormat::Flac:
            enc = avcodec_find_encoder(AV_CODEC_ID_FLAC);
            target_fmt = AV_SAMPLE_FMT_S16;
            target_bitrate = 0;
            break;
        case AudioOutputFormat::Opus:
            enc = avcodec_find_encoder_by_name("libopus");
            if (!enc) enc = avcodec_find_encoder(AV_CODEC_ID_OPUS);
            target_fmt = AV_SAMPLE_FMT_FLT;
            target_sample_rate = 48000;
            target_bitrate = 192000;
            break;
        case AudioOutputFormat::Original:
            break;
    }

    if (!enc) {
        return make_error(ErrorCode::MuxerError, "Requested audio encoder not available in FFmpeg");
    }

    if (output_path.has_parent_path()) {
        std::error_code ec;
        std::filesystem::create_directories(output_path.parent_path(), ec);
    }

    const std::string out_str = path_to_utf8(output_path);
    AVFormatContext* raw_out = nullptr;
    int ret = avformat_alloc_output_context2(&raw_out, nullptr, nullptr, out_str.c_str());
    if (ret < 0 || !raw_out) {
        return make_error(ErrorCode::MuxerError,
                          std::format("Cannot allocate audio output '{}': {}", out_str, av_err_str(ret)));
    }
    AVOutputPtr out_ctx(raw_out);

    AVCodecCtxPtr enc_ctx(avcodec_alloc_context3(enc));
    if (!enc_ctx) return make_error(ErrorCode::MuxerError, "Cannot allocate audio encoder context");

    av_channel_layout_default(&enc_ctx->ch_layout,
                              std::min(2, std::max(1, dec_ctx->ch_layout.nb_channels)));
    enc_ctx->sample_rate = target_sample_rate;
    enc_ctx->sample_fmt = target_fmt;
    enc_ctx->time_base = AVRational{1, target_sample_rate};
    if (target_bitrate > 0) enc_ctx->bit_rate = target_bitrate;
    if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) {
        enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    }

    ret = avcodec_open2(enc_ctx.get(), enc, nullptr);
    if (ret < 0) {
        return make_error(ErrorCode::MuxerError,
                          std::format("Failed to open audio encoder '{}': {}", enc->name, av_err_str(ret)));
    }

    AVStream* out_st = avformat_new_stream(out_ctx.get(), nullptr);
    if (!out_st) return make_error(ErrorCode::MuxerError, "Failed to create audio output stream");
    ret = avcodec_parameters_from_context(out_st->codecpar, enc_ctx.get());
    if (ret < 0) return make_error(ErrorCode::MuxerError, av_err_str(ret));
    out_st->time_base = enc_ctx->time_base;

    AVStream* pic_st = add_attached_pic_stream(out_ctx.get(), output_path, meta.thumbnail_bytes);
    apply_metadata_and_chapters(out_ctx.get(), meta);

    if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) {
        ret = avio_open(&out_ctx->pb, out_str.c_str(), AVIO_FLAG_WRITE);
        if (ret < 0) {
            return make_error(ErrorCode::MuxerError,
                              std::format("Cannot open audio output '{}': {}", out_str, av_err_str(ret)));
        }
    }

    ret = avformat_write_header(out_ctx.get(), nullptr);
    if (ret < 0) {
        return make_error(ErrorCode::MuxerError,
                          std::format("Failed to write audio header: {}", av_err_str(ret)));
    }
    write_attached_pic_packet(out_ctx.get(), pic_st, meta.thumbnail_bytes);

    // Initialize libswresample context
    SwrContext* raw_swr = nullptr;
    ret = swr_alloc_set_opts2(
        &raw_swr,
        &enc_ctx->ch_layout, enc_ctx->sample_fmt, enc_ctx->sample_rate,
        &dec_ctx->ch_layout, dec_ctx->sample_fmt, dec_ctx->sample_rate,
        0, nullptr);
    if (ret < 0 || !raw_swr || swr_init(raw_swr) < 0) {
        if (raw_swr) swr_free(&raw_swr);
        return make_error(ErrorCode::MuxerError, "Failed to initialize libswresample");
    }
    SwrPtr swr(raw_swr);

    const int enc_frame_size = enc_ctx->frame_size > 0 ? enc_ctx->frame_size : 1152;
    AudioFifoPtr fifo(av_audio_fifo_alloc(enc_ctx->sample_fmt, enc_ctx->ch_layout.nb_channels,
                                          enc_frame_size * 4));
    if (!fifo) return make_error(ErrorCode::MuxerError, "Failed to allocate AVAudioFifo");

    AVPacketPtr in_pkt(av_packet_alloc());
    AVPacketPtr out_pkt(av_packet_alloc());
    AVFramePtr dec_frame(av_frame_alloc());
    AVFramePtr enc_frame(av_frame_alloc());
    int64_t next_pts = 0;

    auto drain_encoder = [&]() -> Result<void> {
        while (true) {
            int r = avcodec_receive_packet(enc_ctx.get(), out_pkt.get());
            if (r == AVERROR(EAGAIN) || r == AVERROR_EOF) break;
            if (r < 0) return make_error(ErrorCode::MuxerError, av_err_str(r));
            out_pkt->stream_index = out_st->index;
            av_packet_rescale_ts(out_pkt.get(), enc_ctx->time_base, out_st->time_base);
            r = av_interleaved_write_frame(out_ctx.get(), out_pkt.get());
            av_packet_unref(out_pkt.get());
            if (r < 0) return make_error(ErrorCode::MuxerError, av_err_str(r));
        }
        return ok();
    };

    auto encode_from_fifo = [&](bool flush_partial) -> Result<void> {
        while (av_audio_fifo_size(fifo.get()) >= enc_frame_size ||
               (flush_partial && av_audio_fifo_size(fifo.get()) > 0)) {
            const int nb = std::min(enc_frame_size, av_audio_fifo_size(fifo.get()));
            av_frame_unref(enc_frame.get());
            enc_frame->nb_samples = nb;
            av_channel_layout_copy(&enc_frame->ch_layout, &enc_ctx->ch_layout);
            enc_frame->format = enc_ctx->sample_fmt;
            enc_frame->sample_rate = enc_ctx->sample_rate;
            if (av_frame_get_buffer(enc_frame.get(), 0) < 0) {
                return make_error(ErrorCode::MuxerError, "Failed to allocate encoder audio frame");
            }
            if (av_audio_fifo_read(fifo.get(), reinterpret_cast<void**>(enc_frame->data), nb) < nb) {
                return make_error(ErrorCode::MuxerError, "Failed to read samples from audio FIFO");
            }
            enc_frame->pts = next_pts;
            next_pts += nb;

            int r = avcodec_send_frame(enc_ctx.get(), enc_frame.get());
            if (r < 0) return make_error(ErrorCode::MuxerError, av_err_str(r));
            if (auto dr = drain_encoder(); !dr) return dr.error();
        }
        return ok();
    };

    auto push_decoded_frames = [&]() -> Result<void> {
        while (true) {
            int r = avcodec_receive_frame(dec_ctx.get(), dec_frame.get());
            if (r == AVERROR(EAGAIN) || r == AVERROR_EOF) break;
            if (r < 0) return make_error(ErrorCode::MuxerError, av_err_str(r));

            const int out_samples = static_cast<int>(av_rescale_rnd(
                swr_get_delay(swr.get(), dec_ctx->sample_rate) + dec_frame->nb_samples,
                enc_ctx->sample_rate, dec_ctx->sample_rate, AV_ROUND_UP));

            uint8_t** converted = nullptr;
            int linesize = 0;
            if (av_samples_alloc_array_and_samples(
                    &converted, &linesize, enc_ctx->ch_layout.nb_channels,
                    out_samples, enc_ctx->sample_fmt, 0) < 0) {
                return make_error(ErrorCode::MuxerError, "Failed to allocate resampled buffer");
            }
            const int got = swr_convert(swr.get(), converted, out_samples,
                                        const_cast<const uint8_t**>(dec_frame->extended_data),
                                        dec_frame->nb_samples);
            if (got > 0) {
                if (av_audio_fifo_realloc(fifo.get(), av_audio_fifo_size(fifo.get()) + got) < 0) {
                    av_freep(&converted[0]);
                    av_freep(&converted);
                    av_frame_unref(dec_frame.get());
                    return make_error(ErrorCode::MuxerError, "Failed to expand AVAudioFifo");
                }
                av_audio_fifo_write(fifo.get(), reinterpret_cast<void**>(converted), got);
            }
            if (converted) {
                av_freep(&converted[0]);
                av_freep(&converted);
            }
            av_frame_unref(dec_frame.get());

            if (auto er = encode_from_fifo(false); !er) return er.error();
        }
        return ok();
    };

    while (true) {
        if (stop.stop_requested()) return make_error(ErrorCode::Cancelled, "Transcode cancelled");
        ret = av_read_frame(in_ctx->get(), in_pkt.get());
        if (ret == AVERROR_EOF) break;
        if (ret < 0) return make_error(ErrorCode::MuxerError, av_err_str(ret));
        if (in_pkt->stream_index != a_idx) {
            av_packet_unref(in_pkt.get());
            continue;
        }
        if (avcodec_send_packet(dec_ctx.get(), in_pkt.get()) >= 0) {
            if (auto pr = push_decoded_frames(); !pr) {
                av_packet_unref(in_pkt.get());
                return pr.error();
            }
        }
        av_packet_unref(in_pkt.get());
    }

    // Flush decoder, FIFO, and encoder
    avcodec_send_packet(dec_ctx.get(), nullptr);
    if (auto pr = push_decoded_frames(); !pr) return pr.error();
    if (auto er = encode_from_fifo(true); !er) return er.error();
    avcodec_send_frame(enc_ctx.get(), nullptr);
    if (auto dr = drain_encoder(); !dr) return dr.error();

    ret = av_write_trailer(out_ctx.get());
    if (ret < 0) return make_error(ErrorCode::MuxerError, av_err_str(ret));

    return output_path;
}

} // namespace media::core
