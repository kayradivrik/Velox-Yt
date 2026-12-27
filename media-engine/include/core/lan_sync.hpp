#pragma once

#include "core/music_library.hpp"

#include <atomic>
#include <cstdint>
#include <filesystem>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace media::core {

struct LanSyncStatus {
    bool running{false};
    std::string local_ip;
    std::uint16_t port{48721};
    std::string pin;
    std::string host_name;
    std::uint64_t files_sent{0};
    std::uint64_t files_received{0};
    std::uint64_t bytes_transferred{0};
    std::string last_event;
    std::string error;
};

/**
 * 100% Local Wi-Fi PC <-> Android Sync Server (Zero Cloud, Zero External Server).
 * - Runs on-demand (OFF by default) with a fresh 6-digit PIN per session.
 * - UDP Port 48722 discovery beacon for 1-tap auto-discovery from VELOX Android.
 * - TCP Port 48721 HTTP API: /api/ping, /api/catalog, /api/file/<id>, /api/upload.
 */
class LanSyncServer {
public:
    static constexpr std::uint16_t kDefaultHttpPort = 48721;
    static constexpr std::uint16_t kDiscoveryUdpPort = 48722;

    LanSyncServer(MusicLibrary& library, std::filesystem::path download_dir);
    ~LanSyncServer();

    LanSyncServer(const LanSyncServer&) = delete;
    LanSyncServer& operator=(const LanSyncServer&) = delete;

    bool start(std::uint16_t port = kDefaultHttpPort);
    void stop();
    void set_download_dir(std::filesystem::path dir);

    [[nodiscard]] bool is_running() const noexcept { return running_.load(); }
    [[nodiscard]] LanSyncStatus status() const;

    // Pure helpers (also unit-testable)
    [[nodiscard]] static std::string detect_local_ipv4();
    [[nodiscard]] static std::string generate_pin();
    [[nodiscard]] static std::string sanitize_upload_filename(std::string_view raw);

private:
    MusicLibrary& library_;
    std::filesystem::path download_dir_;
    mutable std::mutex mutex_;
    LanSyncStatus status_;

    std::atomic<bool> running_{false};
    std::atomic<std::intptr_t> listen_sock_{-1};
    std::atomic<std::intptr_t> udp_sock_{-1};
    std::unique_ptr<std::thread> http_thread_;
    std::unique_ptr<std::thread> udp_thread_;

    void http_accept_loop();
    void udp_discovery_loop();
    void handle_http_client(std::intptr_t client_sock);
};

} // namespace media::core
