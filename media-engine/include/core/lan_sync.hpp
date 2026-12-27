#pragma once

#include "core/music_library.hpp"

#include <atomic>
#include <cstdint>
#include <filesystem>
#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <thread>
#include <vector>

namespace media::core {

struct SharedTransferFile {
    std::string name;
    std::string extension;
    std::uint64_t size_bytes{0};
    std::int64_t modified_ms{0};
    std::string sha256;
};

struct LanSyncStatus {
    bool running{false};
    bool file_transfer_enabled{false};
    std::string local_ip;
    std::uint16_t port{48721};
    std::string pin;
    std::string host_name;
    std::filesystem::path transfer_dir;
    std::uint64_t files_sent{0};
    std::uint64_t files_received{0};
    std::uint64_t bytes_transferred{0};
    std::string last_event;
    std::string error;
};

/**
 * 100% Local Wi-Fi PC <-> Android Sync & Optional File Transfer Server
 * (Zero Cloud, Zero External Server).
 * - Music & Playlist Sync: /api/ping, /api/catalog, /api/file/<id>, /api/upload, /api/sync-meta.
 * - Optional General File Transfer (OFF by default — photos, videos, documents, .kdbx vaults):
 *   /api/files, /api/files/download/<name>, /api/files/upload (SHA-256 verified + atomic .bak backup).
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
    void set_transfer_dir(std::filesystem::path dir);
    void set_file_transfer_enabled(bool enabled);

    [[nodiscard]] bool is_running() const noexcept { return running_.load(); }
    [[nodiscard]] bool is_file_transfer_enabled() const noexcept { return file_transfer_enabled_.load(); }
    [[nodiscard]] LanSyncStatus status() const;
    [[nodiscard]] std::vector<SharedTransferFile> list_transfer_files() const;

    // Pure helpers (unit-testable)
    [[nodiscard]] static std::string detect_local_ipv4();
    [[nodiscard]] static std::string generate_pin();
    [[nodiscard]] static std::string sanitize_upload_filename(std::string_view raw);
    [[nodiscard]] static std::string compute_file_sha256(const std::filesystem::path& path);
    [[nodiscard]] static std::string compute_bytes_sha256(std::string_view data);
    [[nodiscard]] static bool constant_time_equals(std::string_view a, std::string_view b) noexcept;
    [[nodiscard]] static bool is_private_lan_ipv4(std::string_view ip) noexcept;

private:
    struct AuthThrottle {
        int failed_attempts{0};
        std::int64_t locked_until_sec{0};
    };

    MusicLibrary& library_;
    std::filesystem::path download_dir_;
    std::filesystem::path transfer_dir_;
    mutable std::mutex mutex_;
    std::map<std::string, AuthThrottle> auth_throttle_;
    LanSyncStatus status_;

    std::atomic<bool> running_{false};
    std::atomic<bool> file_transfer_enabled_{false};
    std::atomic<std::intptr_t> listen_sock_{-1};
    std::atomic<std::intptr_t> udp_sock_{-1};
    std::unique_ptr<std::thread> http_thread_;
    std::unique_ptr<std::thread> udp_thread_;

    void http_accept_loop();
    void udp_discovery_loop();
    void handle_http_client(std::intptr_t client_sock, std::string peer_ip);
};

} // namespace media::core
