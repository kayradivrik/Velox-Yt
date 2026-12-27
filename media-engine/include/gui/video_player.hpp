#pragma once

#include <d3d11.h>

#include <atomic>
#include <cstdint>
#include <filesystem>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace media::gui {

struct VideoPreviewSnapshot {
    bool is_open{false};
    bool is_playing{false};
    bool is_buffering{false};
    std::string title;
    std::filesystem::path file_path;
    int width{0};
    int height{0};
    std::uint64_t position_ms{0};
    std::uint64_t duration_ms{0};
    float volume{0.90f};
    std::string error;
};

/**
 * Native C++20 + FFmpeg 8.1 (libavformat/libavcodec/libswscale/libswresample) +
 * DirectX 11 + Win32 waveOut In-App Video Preview Player for VELOX Studio Desktop.
 */
class StudioVideoPlayer {
public:
    explicit StudioVideoPlayer(ID3D11Device* device);
    ~StudioVideoPlayer();

    StudioVideoPlayer(const StudioVideoPlayer&) = delete;
    StudioVideoPlayer& operator=(const StudioVideoPlayer&) = delete;

    void open_file(const std::filesystem::path& path, std::string title = {});
    void close();
    void toggle_play_pause();
    void seek_to_ms(std::uint64_t target_ms);
    void seek_relative_ms(std::int64_t delta_ms);
    void set_volume(float vol);

    // Must be called on the main DirectX11 render thread once per frame
    ID3D11ShaderResourceView* upload_and_get_srv();
    [[nodiscard]] VideoPreviewSnapshot snapshot() const;

private:
    ID3D11Device* device_{nullptr};
    ID3D11DeviceContext* context_{nullptr};
    ID3D11Texture2D* frame_tex_{nullptr};
    ID3D11ShaderResourceView* frame_srv_{nullptr};
    int tex_w_{0};
    int tex_h_{0};

    mutable std::mutex state_mutex_;
    VideoPreviewSnapshot state_;

    std::mutex frame_mutex_;
    std::vector<std::uint8_t> pending_rgba_;
    int pending_w_{0};
    int pending_h_{0};
    bool frame_dirty_{false};

    std::atomic<std::uint64_t> gen_{0};
    std::atomic<bool> stop_flag_{false};
    std::atomic<bool> paused_{false};
    std::atomic<std::int64_t> pending_seek_ms_{-1};
    std::atomic<float> volume_{0.90f};

    std::unique_ptr<std::thread> decode_thread_;

    void stop_worker();
    void release_d3d_texture();
    void decode_loop(std::uint64_t my_gen, std::filesystem::path path);
};

} // namespace media::gui
