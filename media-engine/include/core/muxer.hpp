#pragma once

#include "core/extractor.hpp"
#include "core/result.hpp"

#include <cstdint>
#include <filesystem>
#include <optional>
#include <stop_token>
#include <string>
#include <string_view>
#include <vector>

namespace media::core {

enum class AudioOutputFormat : std::uint8_t {
    Original = 0, // Keep original audio stream (M4A/Opus) losslessly
    Mp3,          // Transcode to MP3 320 kbps (libmp3lame)
    Flac,         // Transcode to Lossless FLAC
    Opus          // Transcode to Opus 192 kbps (libopus)
};

[[nodiscard]] std::optional<AudioOutputFormat> parse_audio_output_format(std::string_view s);
[[nodiscard]] std::string audio_format_extension(AudioOutputFormat fmt);

struct MuxMetadata {
    std::string title;
    std::string artist;
    std::string comment;
    std::vector<std::uint8_t> thumbnail_bytes; // JPEG or PNG cover art (attached_pic)
    std::vector<ChapterMark> chapters;         // Embedded container chapters
    std::filesystem::path subtitle_path;       // Optional .vtt / .srt file to embed
    std::string subtitle_lang{"eng"};
};

class MediaMuxer {
public:
    // Lossless remux of separate video + audio files with metadata, chapters, cover art & subtitles
    [[nodiscard]] static Result<std::filesystem::path> mux(
        const std::filesystem::path& video_path,
        const std::filesystem::path& audio_path,
        const std::filesystem::path& output_path,
        const MuxMetadata& meta = {},
        std::stop_token stop = {});

    // Lossless remux of a single container (e.g. HLS .ts -> .mp4, or embedding metadata/cover/chapters)
    [[nodiscard]] static Result<std::filesystem::path> remux_single(
        const std::filesystem::path& input_path,
        const std::filesystem::path& output_path,
        const MuxMetadata& meta = {},
        std::stop_token stop = {});

    // Native libavcodec + libswresample audio transcoder (MP3 320k / FLAC / Opus) with cover art & tags
    [[nodiscard]] static Result<std::filesystem::path> transcode_audio(
        const std::filesystem::path& input_path,
        const std::filesystem::path& output_path,
        AudioOutputFormat format,
        const MuxMetadata& meta = {},
        std::stop_token stop = {});
};

} // namespace media::core
