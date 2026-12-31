#include "core/lan_sync.hpp"

#include "core/config.hpp"
#include "core/downloader.hpp"
#include "core/logger.hpp"

#include <nlohmann/json.hpp>

#ifdef _WIN32
#include <winsock2.h>
#include <ws2tcpip.h>
using NativeSocket = SOCKET;
static constexpr NativeSocket kInvalidSock = INVALID_SOCKET;
static void close_native_socket(NativeSocket s) { closesocket(s); }
#else
#include <arpa/inet.h>
#include <netdb.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>
using NativeSocket = int;
static constexpr NativeSocket kInvalidSock = -1;
static void close_native_socket(NativeSocket s) { close(s); }
#endif

#include <algorithm>
#include <array>
#include <cctype>
#include <chrono>
#include <cstring>
#include <ctime>
#include <format>
#include <fstream>
#include <map>
#include <random>
#include <sstream>

namespace media::core {

namespace {

// Self-contained FIPS 180-4 SHA-256 streaming hasher (zero external dependencies)
class Sha256Hasher {
public:
    void update(const std::uint8_t* data, std::size_t len) {
        for (std::size_t i = 0; i < len; ++i) {
            buf_[buf_len_++] = data[i];
            if (buf_len_ == 64) {
                compress(buf_.data());
                total_bits_ += 512;
                buf_len_ = 0;
            }
        }
    }

    std::string final_hex() {
        total_bits_ += static_cast<std::uint64_t>(buf_len_) * 8ULL;
        buf_[buf_len_++] = 0x80;
        if (buf_len_ > 56) {
            while (buf_len_ < 64) buf_[buf_len_++] = 0x00;
            compress(buf_.data());
            buf_len_ = 0;
        }
        while (buf_len_ < 56) buf_[buf_len_++] = 0x00;
        for (int i = 7; i >= 0; --i) {
            buf_[buf_len_++] = static_cast<std::uint8_t>((total_bits_ >> (i * 8)) & 0xFF);
        }
        compress(buf_.data());
        std::string out;
        out.reserve(64);
        for (std::uint32_t h : state_) {
            out += std::format("{:08x}", h);
        }
        return out;
    }

private:
    std::array<std::uint32_t, 8> state_{
        0x6a09e667u, 0xbb67ae85u, 0x3c6ef372u, 0xa54ff53au,
        0x510e527fu, 0x9b05688cu, 0x1f83d9abu, 0x5be0cd19u
    };
    std::array<std::uint8_t, 64> buf_{};
    std::size_t buf_len_{0};
    std::uint64_t total_bits_{0};

    static constexpr std::uint32_t rotr(std::uint32_t x, unsigned n) noexcept {
        return (x >> n) | (x << (32u - n));
    }

    void compress(const std::uint8_t* block) {
        static constexpr std::array<std::uint32_t, 64> k = {
            0x428a2f98u, 0x71374491u, 0xb5c0fbcfu, 0xe9b5dba5u, 0x3956c25bu, 0x59f111f1u, 0x923f82a4u, 0xab1c5ed5u,
            0xd807aa98u, 0x12835b01u, 0x243185beu, 0x550c7dc3u, 0x72be5d74u, 0x80deb1feu, 0x9bdc06a7u, 0xc19bf174u,
            0xe49b69c1u, 0xefbe4786u, 0x0fc19dc6u, 0x240ca1ccu, 0x2de92c6fu, 0x4a7484aau, 0x5cb0a9dcu, 0x76f988dau,
            0x983e5152u, 0xa831c66du, 0xb00327c8u, 0xbf597fc7u, 0xc6e00bf3u, 0xd5a79147u, 0x06ca6351u, 0x14292967u,
            0x27b70a85u, 0x2e1b2138u, 0x4d2c6dfcu, 0x53380d13u, 0x650a7354u, 0x766a0abbu, 0x81c2c92eu, 0x92722c85u,
            0xa2bfe8a1u, 0xa81a664bu, 0xc24b8b70u, 0xc76c51a3u, 0xd192e819u, 0xd6990624u, 0xf40e3585u, 0x106aa070u,
            0x19a4c116u, 0x1e376c08u, 0x2748774cu, 0x34b0bcb5u, 0x391c0cb3u, 0x4ed8aa4au, 0x5b9cca4fu, 0x682e6ff3u,
            0x748f82eeu, 0x78a5636fu, 0x84c87814u, 0x8cc70208u, 0x90befffau, 0xa4506cebu, 0xbef9a3f7u, 0xc67178f2u
        };

        std::array<std::uint32_t, 64> w{};
        for (std::size_t i = 0; i < 16; ++i) {
            w[i] = (static_cast<std::uint32_t>(block[i * 4]) << 24) |
                   (static_cast<std::uint32_t>(block[i * 4 + 1]) << 16) |
                   (static_cast<std::uint32_t>(block[i * 4 + 2]) << 8) |
                   static_cast<std::uint32_t>(block[i * 4 + 3]);
        }
        for (std::size_t i = 16; i < 64; ++i) {
            const std::uint32_t s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >> 3);
            const std::uint32_t s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16] + s0 + w[i - 7] + s1;
        }

        std::uint32_t a = state_[0], b = state_[1], c = state_[2], d = state_[3];
        std::uint32_t e = state_[4], f = state_[5], g = state_[6], h = state_[7];
        for (std::size_t i = 0; i < 64; ++i) {
            const std::uint32_t S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
            const std::uint32_t ch = (e & f) ^ ((~e) & g);
            const std::uint32_t temp1 = h + S1 + ch + k[i] + w[i];
            const std::uint32_t S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
            const std::uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
            const std::uint32_t temp2 = S0 + maj;
            h = g; g = f; f = e; e = d + temp1;
            d = c; c = b; b = a; a = temp1 + temp2;
        }
        state_[0] += a; state_[1] += b; state_[2] += c; state_[3] += d;
        state_[4] += e; state_[5] += f; state_[6] += g; state_[7] += h;
    }
};

std::string lower_ascii(std::string_view s) {
    std::string out;
    out.reserve(s.size());
    for (unsigned char c : s) out.push_back(static_cast<char>(std::tolower(c)));
    return out;
}

std::string trim_copy(std::string_view s) {
    std::size_t a = 0;
    while (a < s.size() && std::isspace(static_cast<unsigned char>(s[a]))) ++a;
    std::size_t b = s.size();
    while (b > a && std::isspace(static_cast<unsigned char>(s[b - 1]))) --b;
    return std::string(s.substr(a, b - a));
}

std::string url_decode(std::string_view s) {
    std::string out;
    out.reserve(s.size());
    for (std::size_t i = 0; i < s.size(); ++i) {
        if (s[i] == '%' && i + 2 < s.size()) {
            auto hv = [](char c) -> int {
                if (c >= '0' && c <= '9') return c - '0';
                if (c >= 'a' && c <= 'f') return 10 + (c - 'a');
                if (c >= 'A' && c <= 'F') return 10 + (c - 'A');
                return -1;
            };
            const int hi = hv(s[i + 1]);
            const int lo = hv(s[i + 2]);
            if (hi >= 0 && lo >= 0) {
                out.push_back(static_cast<char>((hi << 4) | lo));
                i += 2;
                continue;
            }
        } else if (s[i] == '+') {
            out.push_back(' ');
            continue;
        }
        out.push_back(s[i]);
    }
    return out;
}

bool send_all(NativeSocket s, const char* data, std::size_t len) {
    std::size_t sent = 0;
    while (sent < len) {
        const auto n = send(s, data + sent, static_cast<int>(std::min<std::size_t>(len - sent, 65536)), 0);
        if (n <= 0) return false;
        sent += static_cast<std::size_t>(n);
    }
    return true;
}

void send_json_response(NativeSocket s, int code, std::string_view status_text, const std::string& body) {
    const std::string hdr = std::format(
        "HTTP/1.1 {} {}\r\n"
        "Content-Type: application/json; charset=utf-8\r\n"
        "Content-Length: {}\r\n"
        "Connection: close\r\n\r\n",
        code, status_text, body.size());
    send_all(s, hdr.data(), hdr.size());
    send_all(s, body.data(), body.size());
}

std::string detect_host_name() {
    char buf[128]{};
    if (gethostname(buf, sizeof(buf) - 1) == 0 && buf[0] != '\0') {
        return std::string(buf);
    }
    return "VELOX-PC";
}

std::string make_backup_stamp() {
    const auto now = std::chrono::system_clock::now();
    const std::time_t tt = std::chrono::system_clock::to_time_t(now);
    std::tm tm_local{};
#ifdef _WIN32
    localtime_s(&tm_local, &tt);
#else
    localtime_r(&tt, &tm_local);
#endif
    return std::format("{:04}{:02}{:02}_{:02}{:02}{:02}",
                       tm_local.tm_year + 1900, tm_local.tm_mon + 1, tm_local.tm_mday,
                       tm_local.tm_hour, tm_local.tm_min, tm_local.tm_sec);
}

void create_rolling_backup(const std::filesystem::path& target_file) {
    std::error_code ec;
    if (!std::filesystem::exists(target_file, ec)) return;
    const auto backup_dir = target_file.parent_path() / ".velox_backups";
    std::filesystem::create_directories(backup_dir, ec);
    const std::string base = path_to_utf8(target_file.filename());
    const auto bak_path = backup_dir / utf8_to_path(base + ".bak_" + make_backup_stamp());
    std::filesystem::copy_file(target_file, bak_path, std::filesystem::copy_options::overwrite_existing, ec);

    // Keep at most 5 most recent backups per filename to avoid disk bloat
    std::vector<std::filesystem::path> same_baks;
    const std::string prefix = base + ".bak_";
    for (const auto& entry : std::filesystem::directory_iterator(backup_dir, ec)) {
        if (!entry.is_regular_file()) continue;
        const std::string en = path_to_utf8(entry.path().filename());
        if (en.starts_with(prefix)) same_baks.push_back(entry.path());
    }
    if (same_baks.size() > 5) {
        std::sort(same_baks.begin(), same_baks.end());
        for (std::size_t i = 0; i + 5 < same_baks.size(); ++i) {
            std::filesystem::remove(same_baks[i], ec);
        }
    }
}

std::int64_t file_mtime_ms(const std::filesystem::path& p) {
    std::error_code ec;
    const auto ftime = std::filesystem::last_write_time(p, ec);
    if (ec) return 0;
    const auto sys_tp = std::chrono::clock_cast<std::chrono::system_clock>(ftime);
    return std::chrono::duration_cast<std::chrono::milliseconds>(sys_tp.time_since_epoch()).count();
}

} // namespace

LanSyncServer::LanSyncServer(MusicLibrary& library, std::filesystem::path download_dir)
    : library_(library),
      download_dir_(std::move(download_dir)),
      transfer_dir_(download_dir_ / "VELOX Transfer") {
#ifdef _WIN32
    WSADATA wsa{};
    WSAStartup(MAKEWORD(2, 2), &wsa);
#endif
    status_.transfer_dir = transfer_dir_;
}

LanSyncServer::~LanSyncServer() {
    stop();
}

void LanSyncServer::set_download_dir(std::filesystem::path dir) {
    std::scoped_lock lk(mutex_);
    download_dir_ = std::move(dir);
    if (transfer_dir_.empty()) {
        transfer_dir_ = download_dir_ / "VELOX Transfer";
        status_.transfer_dir = transfer_dir_;
    }
}

void LanSyncServer::set_transfer_dir(std::filesystem::path dir) {
    std::scoped_lock lk(mutex_);
    transfer_dir_ = std::move(dir);
    status_.transfer_dir = transfer_dir_;
}

void LanSyncServer::set_file_transfer_enabled(bool enabled) {
    file_transfer_enabled_.store(enabled);
    std::scoped_lock lk(mutex_);
    status_.file_transfer_enabled = enabled;
    if (enabled && !transfer_dir_.empty()) {
        std::error_code ec;
        std::filesystem::create_directories(transfer_dir_, ec);
    }
}

std::string LanSyncServer::generate_pin() {
    std::random_device rd;
    std::uniform_int_distribution<int> dist(1000, 9999);
    return std::to_string(dist(rd));
}

std::string LanSyncServer::sanitize_upload_filename(std::string_view raw) {
    std::string decoded = url_decode(raw);
    for (char& c : decoded) {
        if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' ||
            c == '"' || c == '<' || c == '>' || c == '|') {
            c = '_';
        }
    }
    while (decoded.starts_with('.')) decoded.erase(decoded.begin());
    if (decoded.empty()) decoded = "velox_transfer_file";
    if (decoded.size() > 160) decoded.resize(160);
    return decoded;
}

std::string LanSyncServer::compute_bytes_sha256(std::string_view data) {
    Sha256Hasher h;
    h.update(reinterpret_cast<const std::uint8_t*>(data.data()), data.size());
    return h.final_hex();
}

bool LanSyncServer::constant_time_equals(std::string_view a, std::string_view b) noexcept {
    const std::size_t max_len = std::max(a.size(), b.size());
    volatile unsigned char diff = (a.size() != b.size()) ? 1u : 0u;
    for (std::size_t i = 0; i < max_len; ++i) {
        const unsigned char ca = (i < a.size()) ? static_cast<unsigned char>(a[i]) : 0u;
        const unsigned char cb = (i < b.size()) ? static_cast<unsigned char>(b[i]) : 0u;
        diff = static_cast<unsigned char>(diff | (ca ^ cb));
    }
    return diff == 0u;
}

bool LanSyncServer::is_private_lan_ipv4(std::string_view ip) noexcept {
    in_addr addr{};
    std::string s(ip);
    if (inet_pton(AF_INET, s.c_str(), &addr) != 1) return false;
    const std::uint32_t host_ip = ntohl(addr.s_addr);
    const std::uint8_t a = static_cast<std::uint8_t>((host_ip >> 24) & 0xFF);
    const std::uint8_t b = static_cast<std::uint8_t>((host_ip >> 16) & 0xFF);
    if (a == 127) return true;                       // 127.0.0.0/8 Loopback
    if (a == 10) return true;                        // 10.0.0.0/8 RFC 1918
    if (a == 192 && b == 168) return true;           // 192.168.0.0/16 RFC 1918
    if (a == 172 && b >= 16 && b <= 31) return true; // 172.16.0.0/12 RFC 1918
    if (a == 169 && b == 254) return true;           // 169.254.0.0/16 Link-local
    return false;
}

std::string LanSyncServer::compute_file_sha256(const std::filesystem::path& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) return {};
    Sha256Hasher h;
    std::array<char, 65536> buf{};
    while (in) {
        in.read(buf.data(), static_cast<std::streamsize>(buf.size()));
        const auto got = in.gcount();
        if (got > 0) {
            h.update(reinterpret_cast<const std::uint8_t*>(buf.data()), static_cast<std::size_t>(got));
        }
    }
    return h.final_hex();
}

std::vector<SharedTransferFile> LanSyncServer::list_transfer_files() const {
    std::filesystem::path tdir;
    {
        std::scoped_lock lk(mutex_);
        tdir = transfer_dir_;
    }
    std::vector<SharedTransferFile> out;
    std::error_code ec;
    if (tdir.empty() || !std::filesystem::exists(tdir, ec)) return out;

    for (const auto& entry : std::filesystem::directory_iterator(tdir, ec)) {
        if (entry.is_symlink(ec) || !entry.is_regular_file(ec)) continue;
        const std::string name = path_to_utf8(entry.path().filename());
        if (name.empty() || name.starts_with('.') || name.ends_with(".part")) continue;

        SharedTransferFile sf;
        sf.name = name;
        std::string ext = path_to_utf8(entry.path().extension());
        if (!ext.empty() && ext[0] == '.') ext.erase(ext.begin());
        sf.extension = lower_ascii(ext);
        sf.size_bytes = entry.file_size(ec);
        sf.modified_ms = file_mtime_ms(entry.path());
        // Hash files <= 100 MB on catalog listing; larger video files hash on transfer
        if (sf.size_bytes <= 100ULL * 1024ULL * 1024ULL) {
            sf.sha256 = compute_file_sha256(entry.path());
        }
        out.push_back(std::move(sf));
    }

    std::sort(out.begin(), out.end(), [](const SharedTransferFile& a, const SharedTransferFile& b) {
        return a.modified_ms > b.modified_ms;
    });
    return out;
}

std::string LanSyncServer::detect_local_ipv4() {
    NativeSocket s = socket(AF_INET, SOCK_DGRAM, 0);
    if (s == kInvalidSock) return "127.0.0.1";

    sockaddr_in remote{};
    remote.sin_family = AF_INET;
    remote.sin_port = htons(53);
    inet_pton(AF_INET, "8.8.8.8", &remote.sin_addr);

    std::string ip = "127.0.0.1";
    if (connect(s, reinterpret_cast<sockaddr*>(&remote), sizeof(remote)) == 0) {
        sockaddr_in local{};
        socklen_t len = sizeof(local);
        if (getsockname(s, reinterpret_cast<sockaddr*>(&local), &len) == 0) {
            char buf[INET_ADDRSTRLEN]{};
            if (inet_ntop(AF_INET, &local.sin_addr, buf, sizeof(buf))) {
                ip = buf;
            }
        }
    }
    close_native_socket(s);
    return ip;
}

bool LanSyncServer::start(std::uint16_t port) {
    if (running_.load()) return true;

    NativeSocket lsock = socket(AF_INET, SOCK_STREAM, 0);
    if (lsock == kInvalidSock) {
        std::scoped_lock lk(mutex_);
        status_.error = "TCP socket acilamadi";
        return false;
    }

    int yes = 1;
    setsockopt(lsock, SOL_SOCKET, SO_REUSEADDR, reinterpret_cast<const char*>(&yes), sizeof(yes));
#ifdef _WIN32
    DWORD accept_tv = 200;
    setsockopt(lsock, SOL_SOCKET, SO_RCVTIMEO, reinterpret_cast<const char*>(&accept_tv), sizeof(accept_tv));
#else
    timeval accept_tv{0, 200000};
    setsockopt(lsock, SOL_SOCKET, SO_RCVTIMEO, &accept_tv, sizeof(accept_tv));
#endif

    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_ANY);
    addr.sin_port = htons(port);

    if (bind(lsock, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) != 0 ||
        listen(lsock, 8) != 0) {
        close_native_socket(lsock);
        std::scoped_lock lk(mutex_);
        status_.error = std::format("Port {} dinlenemedi", port);
        return false;
    }

    listen_sock_.store(static_cast<std::intptr_t>(lsock));
    running_.store(true);

    {
        std::scoped_lock lk(mutex_);
        status_.running = true;
        status_.file_transfer_enabled = file_transfer_enabled_.load();
        status_.port = port;
        status_.local_ip = detect_local_ipv4();
        status_.pin = (custom_pin_.size() == 4) ? custom_pin_ : generate_pin();
        if (custom_pin_.empty()) custom_pin_ = status_.pin;
        status_.host_name = detect_host_name();
        status_.transfer_dir = transfer_dir_;
        status_.error.clear();
        status_.last_event = std::format("VELOX Connect aktif ({}:{})", status_.local_ip, port);
    }

    http_thread_ = std::make_unique<std::thread>(&LanSyncServer::http_accept_loop, this);
    udp_thread_ = std::make_unique<std::thread>(&LanSyncServer::udp_discovery_loop, this);
    return true;
}

void LanSyncServer::stop() {
    if (!running_.exchange(false)) return;

    const auto ls = static_cast<NativeSocket>(listen_sock_.exchange(static_cast<std::intptr_t>(kInvalidSock)));
    if (ls != kInvalidSock) {
#ifdef _WIN32
        shutdown(ls, SD_BOTH);
#else
        shutdown(ls, SHUT_RDWR);
#endif
        close_native_socket(ls);
    }

    const auto us = static_cast<NativeSocket>(udp_sock_.exchange(static_cast<std::intptr_t>(kInvalidSock)));
    if (us != kInvalidSock) {
#ifdef _WIN32
        shutdown(us, SD_BOTH);
#else
        shutdown(us, SHUT_RDWR);
#endif
        close_native_socket(us);
    }

    if (http_thread_ && http_thread_->joinable()) http_thread_->join();
    if (udp_thread_ && udp_thread_->joinable()) udp_thread_->join();
    http_thread_.reset();
    udp_thread_.reset();

    std::scoped_lock lk(mutex_);
    status_.running = false;
}

void LanSyncServer::set_custom_pin(std::string pin) {
    if (pin.size() != 4) return;
    for (char c : pin) {
        if (c < '0' || c > '9') return;
    }
    std::scoped_lock lk(mutex_);
    custom_pin_ = pin;
    if (status_.running) {
        status_.pin = pin;
    }
}

std::string LanSyncServer::rotate_pin() {
    const std::string np = generate_pin();
    std::scoped_lock lk(mutex_);
    custom_pin_ = np;
    status_.pin = np;
    status_.last_event = "Yeni 4 haneli Connect PIN uretildi";
    return np;
}

void LanSyncServer::set_connect_callbacks(ConnectStateProvider state_provider,
                                          ConnectCommandHandler command_handler) {
    std::scoped_lock lk(connect_cb_mutex_);
    connect_state_provider_ = std::move(state_provider);
    connect_command_handler_ = std::move(command_handler);
}

LanSyncStatus LanSyncServer::status() const {
    std::scoped_lock lk(mutex_);
    return status_;
}

void LanSyncServer::udp_discovery_loop() {
    NativeSocket us = socket(AF_INET, SOCK_DGRAM, 0);
    if (us == kInvalidSock) return;

    int yes = 1;
    setsockopt(us, SOL_SOCKET, SO_REUSEADDR, reinterpret_cast<const char*>(&yes), sizeof(yes));
#ifdef _WIN32
    DWORD udp_tv = 200;
    setsockopt(us, SOL_SOCKET, SO_RCVTIMEO, reinterpret_cast<const char*>(&udp_tv), sizeof(udp_tv));
#else
    timeval udp_tv{0, 200000};
    setsockopt(us, SOL_SOCKET, SO_RCVTIMEO, &udp_tv, sizeof(udp_tv));
#endif

    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_ANY);
    addr.sin_port = htons(kDiscoveryUdpPort);

    if (bind(us, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) != 0) {
        close_native_socket(us);
        return;
    }
    udp_sock_.store(static_cast<std::intptr_t>(us));

    char buf[256]{};
    while (running_.load()) {
        sockaddr_in peer{};
        socklen_t peer_len = sizeof(peer);
        const int n = recvfrom(us, buf, sizeof(buf) - 1, 0,
                               reinterpret_cast<sockaddr*>(&peer), &peer_len);
        if (n <= 0) {
            if (!running_.load()) break;
            continue;
        }
        buf[n] = '\0';
        char peer_buf[INET_ADDRSTRLEN]{};
        std::string peer_ip = inet_ntop(AF_INET, &peer.sin_addr, peer_buf, sizeof(peer_buf)) ? peer_buf : "";
        if (!is_private_lan_ipv4(peer_ip)) continue;
        if (std::string_view(buf, static_cast<std::size_t>(n)).find("VELOX_SYNC_DISCOVER") != std::string_view::npos) {
            LanSyncStatus st = status();
            nlohmann::json reply;
            reply["velox_sync"] = 1;
            reply["host"] = st.host_name;
            reply["port"] = st.port;
            reply["version"] = std::string(kVeloxVersion);
            reply["tracks"] = library_.tracks().size();
            reply["file_transfer"] = file_transfer_enabled_.load();
            reply["connect"] = true;
            const std::string payload = reply.dump();
            sendto(us, payload.data(), static_cast<int>(payload.size()), 0,
                   reinterpret_cast<sockaddr*>(&peer), peer_len);
        }
    }
    // Always close UDP socket if stop() didn't already exchange & close it (prevents port 48722 leak!)
    const auto remaining = static_cast<NativeSocket>(udp_sock_.exchange(static_cast<std::intptr_t>(kInvalidSock)));
    if (remaining != kInvalidSock) {
        close_native_socket(remaining);
    }
}

void LanSyncServer::http_accept_loop() {
    while (running_.load()) {
        const auto ls = static_cast<NativeSocket>(listen_sock_.load());
        if (ls == kInvalidSock) break;
        sockaddr_in peer{};
        socklen_t peer_len = sizeof(peer);
        NativeSocket cs = accept(ls, reinterpret_cast<sockaddr*>(&peer), &peer_len);
        if (cs == kInvalidSock) {
            if (!running_.load()) break;
            continue;
        }
        char peer_buf[INET_ADDRSTRLEN]{};
        std::string peer_ip = inet_ntop(AF_INET, &peer.sin_addr, peer_buf, sizeof(peer_buf)) ? peer_buf : "";
        std::thread([this, cs, peer_ip = std::move(peer_ip)]() {
            try {
                handle_http_client(static_cast<std::intptr_t>(cs), peer_ip);
            } catch (...) {
                close_native_socket(cs);
            }
        }).detach();
    }
}

void LanSyncServer::handle_http_client(std::intptr_t sock_raw, std::string peer_ip) {
    const auto cs = static_cast<NativeSocket>(sock_raw);
    auto guard = [&]() { close_native_socket(cs); };

    // Security Gate 1: Reject any connection not coming from local RFC 1918 Wi-Fi / loopback!
    if (!is_private_lan_ipv4(peer_ip)) {
        send_json_response(cs, 403, "Forbidden", R"({"ok":false,"error":"LAN-only access"})");
        guard();
        return;
    }

#ifdef _WIN32
    DWORD tv = 30000;
    setsockopt(cs, SOL_SOCKET, SO_RCVTIMEO, reinterpret_cast<const char*>(&tv), sizeof(tv));
    setsockopt(cs, SOL_SOCKET, SO_SNDTIMEO, reinterpret_cast<const char*>(&tv), sizeof(tv));
#else
    timeval tv{30, 0};
    setsockopt(cs, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(cs, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
#endif

    std::string req_buf;
    req_buf.reserve(4096);
    std::array<char, 4096> chunk{};
    std::size_t hdr_end = std::string::npos;
    while (hdr_end == std::string::npos && req_buf.size() < 65536) {
        const int n = recv(cs, chunk.data(), static_cast<int>(chunk.size()), 0);
        if (n <= 0) { guard(); return; }
        req_buf.append(chunk.data(), static_cast<std::size_t>(n));
        hdr_end = req_buf.find("\r\n\r\n");
    }
    if (hdr_end == std::string::npos) { guard(); return; }

    const std::string header_block = req_buf.substr(0, hdr_end);
    std::string body_prefix = req_buf.substr(hdr_end + 4);

    std::istringstream iss(header_block);
    std::string req_line;
    std::getline(iss, req_line);
    if (!req_line.empty() && req_line.back() == '\r') req_line.pop_back();

    std::string method, target;
    {
        std::istringstream rl(req_line);
        rl >> method >> target;
    }

    std::map<std::string, std::string> headers;
    std::string hline;
    while (std::getline(iss, hline)) {
        if (!hline.empty() && hline.back() == '\r') hline.pop_back();
        const auto colon = hline.find(':');
        if (colon != std::string::npos) {
            headers[lower_ascii(trim_copy(std::string_view(hline).substr(0, colon)))] =
                trim_copy(std::string_view(hline).substr(colon + 1));
        }
    }

    // Security Gate 2: Per-IP PIN brute-force lockout (5 failures -> 120s lock) + constant-time comparison
    const auto now_sec = std::chrono::duration_cast<std::chrono::seconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
    {
        std::scoped_lock lk(mutex_);
        auto it = auth_throttle_.find(peer_ip);
        if (it != auth_throttle_.end() && now_sec < it->second.locked_until_sec) {
            send_json_response(cs, 429, "Too Many Requests",
                               R"({"ok":false,"error":"Too many wrong PIN attempts. Locked 120s."})");
            guard();
            return;
        }
    }

    const std::string expected_pin = status().pin;
    const auto pin_it = headers.find("x-velox-pin");
    if (pin_it == headers.end() || !constant_time_equals(pin_it->second, expected_pin)) {
        std::scoped_lock lk(mutex_);
        auto& rec = auth_throttle_[peer_ip];
        rec.failed_attempts++;
        if (rec.failed_attempts >= 5) {
            rec.locked_until_sec = now_sec + 120;
            rec.failed_attempts = 0;
            status_.last_event = std::format("Guvenlik: {} 120sn kilitlendi (yanlis PIN)", peer_ip);
        }
        send_json_response(cs, 401, "Unauthorized", R"({"ok":false,"error":"Invalid PIN"})");
        guard();
        return;
    } else {
        std::scoped_lock lk(mutex_);
        auth_throttle_.erase(peer_ip);
    }

    // 1. GET /api/ping
    if (method == "GET" && target == "/api/ping") {
        const auto st = status();
        nlohmann::json j;
        j["ok"] = true;
        j["host"] = st.host_name;
        j["version"] = std::string(kVeloxVersion);
        j["tracks"] = library_.tracks().size();
        j["playlists"] = library_.playlists().size();
        j["file_transfer_enabled"] = file_transfer_enabled_.load();
        j["connect_supported"] = true;
        send_json_response(cs, 200, "OK", j.dump());
        guard();
        return;
    }

    // Helper: serialize ConnectPlaybackState to JSON
    auto build_connect_state_json = [&]() -> nlohmann::json {
        ConnectPlaybackState pst;
        ConnectStateProvider provider;
        {
            std::scoped_lock lk(connect_cb_mutex_);
            provider = connect_state_provider_;
        }
        if (provider) {
            try { pst = provider(); } catch (...) {}
        }
        const auto st = status();
        nlohmann::json j;
        j["ok"] = true;
        j["host"] = st.host_name;
        j["version"] = std::string(kVeloxVersion);
        j["has_track"] = pst.has_track;
        j["is_playing"] = pst.is_playing;
        j["is_buffering"] = pst.is_buffering;
        j["position_ms"] = pst.position_ms;
        j["duration_ms"] = pst.duration_ms;
        j["volume"] = pst.volume;
        j["shuffle"] = pst.shuffle;
        j["repeat"] = pst.repeat;
        j["track_id"] = pst.track_id;
        j["video_id"] = pst.video_id;
        j["title"] = pst.title;
        j["artist"] = pst.artist;
        j["thumbnail_url"] = pst.thumbnail_url;
        j["is_video"] = pst.is_video;
        j["queue_size"] = pst.queue_size;
        return j;
    };

    // Helper: read small JSON body (<= 64 KB)
    auto read_small_body = [&]() -> std::optional<std::string> {
        std::uint64_t content_len = 0;
        if (auto it = headers.find("content-length"); it != headers.end()) {
            try { content_len = std::stoull(it->second); } catch (...) {}
        }
        if (content_len > 65536ULL) return std::nullopt;
        std::string payload = body_prefix;
        std::vector<char> io_buf(4096);
        while (payload.size() < content_len && running_.load()) {
            const auto to_read = static_cast<int>(std::min<std::uint64_t>(io_buf.size(), content_len - payload.size()));
            const int n = recv(cs, io_buf.data(), to_read, 0);
            if (n <= 0) break;
            payload.append(io_buf.data(), static_cast<std::size_t>(n));
        }
        if (payload.size() > content_len) payload.resize(static_cast<std::size_t>(content_len));
        return payload;
    };

    // 1b. GET /api/connect/state (VELOX Connect live PC playback telemetry)
    if (method == "GET" && target == "/api/connect/state") {
        send_json_response(cs, 200, "OK", build_connect_state_json().dump());
        guard();
        return;
    }

    // 1c. POST /api/connect/command (VELOX Connect remote control: play/pause/next/prev/seek/volume/shuffle/repeat)
    if (method == "POST" && target == "/api/connect/command") {
        const auto body_opt = read_small_body();
        if (!body_opt) {
            send_json_response(cs, 400, "Bad Request", R"({"ok":false,"error":"Invalid body"})");
            guard();
            return;
        }
        nlohmann::json jreq;
        try {
            jreq = nlohmann::json::parse(*body_opt);
        } catch (...) {
            send_json_response(cs, 400, "Bad Request", R"({"ok":false,"error":"Invalid JSON"})");
            guard();
            return;
        }
        const std::string action = jreq.value("action", "");
        const std::int64_t arg_i64 = jreq.value("position_ms", jreq.value("arg_i64", static_cast<std::int64_t>(0)));
        const double arg_f64 = jreq.value("volume", jreq.value("arg_f64", 0.0));
        const std::string arg_str = jreq.contains("track") ? jreq["track"].dump() : jreq.value("arg_str", "");

        ConnectCommandHandler handler;
        {
            std::scoped_lock lk(connect_cb_mutex_);
            handler = connect_command_handler_;
        }
        bool handled = false;
        if (handler && !action.empty()) {
            try {
                handled = handler(action, arg_i64, arg_f64, arg_str);
            } catch (...) {
                handled = false;
            }
        }
        {
            std::scoped_lock lk(mutex_);
            status_.last_event = std::format("Connect: {}", action.empty() ? "cmd" : action);
        }
        auto resp = build_connect_state_json();
        resp["ok"] = handled;
        send_json_response(cs, handled ? 200 : 400, handled ? "OK" : "Bad Request", resp.dump());
        guard();
        return;
    }

    // 1d. POST /api/connect/handoff-to-pc (Phone -> PC seamless millisecond handoff)
    if (method == "POST" && target == "/api/connect/handoff-to-pc") {
        const auto body_opt = read_small_body();
        if (!body_opt) {
            send_json_response(cs, 400, "Bad Request", R"({"ok":false,"error":"Invalid body"})");
            guard();
            return;
        }
        nlohmann::json jreq;
        try {
            jreq = nlohmann::json::parse(*body_opt);
        } catch (...) {
            send_json_response(cs, 400, "Bad Request", R"({"ok":false,"error":"Invalid JSON"})");
            guard();
            return;
        }
        const std::int64_t pos_ms = jreq.value("position_ms", static_cast<std::int64_t>(0));
        const double auto_play = jreq.value("auto_play", true) ? 1.0 : 0.0;
        ConnectCommandHandler handler;
        {
            std::scoped_lock lk(connect_cb_mutex_);
            handler = connect_command_handler_;
        }
        bool handled = false;
        if (handler) {
            try {
                handled = handler("handoff_to_pc", pos_ms, auto_play, jreq.dump());
            } catch (...) {
                handled = false;
            }
        }
        {
            std::scoped_lock lk(mutex_);
            status_.last_event = std::format("Telefondan aktarildi: {}", jreq.value("title", "Sarki"));
        }
        auto resp = build_connect_state_json();
        resp["ok"] = handled;
        send_json_response(cs, handled ? 200 : 400, handled ? "OK" : "Bad Request", resp.dump());
        guard();
        return;
    }

    // 2. GET /api/catalog (Music + Playlists + Likes + File Transfer capability flag)
    if (method == "GET" && target == "/api/catalog") {
        nlohmann::json j;
        j["ok"] = true;
        j["host"] = status().host_name;
        j["file_transfer_enabled"] = file_transfer_enabled_.load();
        j["tracks"] = nlohmann::json::array();
        for (const auto& t : library_.tracks()) {
            if (t.local_media_path.empty()) continue;
            std::error_code ec;
            const auto p = utf8_to_path(t.local_media_path);
            if (!std::filesystem::exists(p, ec)) continue;
            const auto fsz = std::filesystem::file_size(p, ec);
            j["tracks"].push_back({
                {"id", t.id},
                {"video_id", t.video_id},
                {"title", t.title},
                {"artist", t.artist},
                {"duration_seconds", t.duration_seconds},
                {"thumbnail_url", t.thumbnail_url},
                {"is_video", t.is_video},
                {"quality_label", t.quality_label},
                {"file_size_bytes", fsz},
                {"filename", path_to_utf8(p.filename())}
            });
        }
        j["liked_ids"] = nlohmann::json::array();
        for (const auto& id : library_.liked_ids()) j["liked_ids"].push_back(id);
        j["playlists"] = nlohmann::json::array();
        for (const auto& pl : library_.playlists()) {
            j["playlists"].push_back({{"id", pl.id}, {"name", pl.name}, {"track_ids", pl.track_ids}});
        }
        send_json_response(cs, 200, "OK", j.dump());
        guard();
        return;
    }

    // 3. GET /api/file/<track_id> (Music library track download)
    if (method == "GET" && target.starts_with("/api/file/")) {
        const std::string req_id = url_decode(target.substr(10));
        std::optional<LibraryTrack> found;
        for (const auto& t : library_.tracks()) {
            if (t.id == req_id || t.video_id == req_id) {
                found = t;
                break;
            }
        }
        if (!found || found->local_media_path.empty()) {
            send_json_response(cs, 404, "Not Found", R"({"ok":false,"error":"Track not found"})");
            guard();
            return;
        }
        const auto fpath = utf8_to_path(found->local_media_path);
        std::error_code ec;
        if (std::filesystem::is_symlink(fpath, ec) || !std::filesystem::is_regular_file(fpath, ec)) {
            send_json_response(cs, 404, "Not Found", R"({"ok":false,"error":"File missing"})");
            guard();
            return;
        }
        // Strict path confinement: only serve media files inside the configured download directory!
        std::filesystem::path allowed_root;
        {
            std::scoped_lock lk(mutex_);
            allowed_root = download_dir_;
        }
        const auto canon_root = std::filesystem::weakly_canonical(allowed_root, ec);
        const auto canon_file = std::filesystem::weakly_canonical(fpath, ec);
        auto is_within = [](const std::filesystem::path& root, const std::filesystem::path& child) {
            std::error_code rec;
            const auto rel = std::filesystem::relative(child, root, rec);
            if (rec || rel.empty()) return false;
            const auto first = rel.begin();
            return first != rel.end() && *first != ".." && !rel.is_absolute();
        };
        if (ec || canon_root.empty() || !is_within(canon_root, canon_file)) {
            send_json_response(cs, 403, "Forbidden", R"({"ok":false,"error":"Access denied"})");
            guard();
            return;
        }
        const auto fsize = std::filesystem::file_size(canon_file, ec);
        std::ifstream in(canon_file, std::ios::binary);
        if (!in) {
            send_json_response(cs, 500, "Internal Server Error", R"({"ok":false,"error":"Open failed"})");
            guard();
            return;
        }
        const std::string hdr = std::format(
            "HTTP/1.1 200 OK\r\n"
            "Content-Type: application/octet-stream\r\n"
            "Content-Length: {}\r\n"
            "Connection: close\r\n\r\n",
            fsize);
        if (!send_all(cs, hdr.data(), hdr.size())) { guard(); return; }

        std::vector<char> io_buf(65536);
        std::uint64_t total_sent = 0;
        while (in && running_.load()) {
            in.read(io_buf.data(), static_cast<std::streamsize>(io_buf.size()));
            const auto got = in.gcount();
            if (got <= 0) break;
            if (!send_all(cs, io_buf.data(), static_cast<std::size_t>(got))) break;
            total_sent += static_cast<std::uint64_t>(got);
        }
        {
            std::scoped_lock lk(mutex_);
            status_.files_sent++;
            status_.bytes_transferred += total_sent;
            status_.last_event = std::format("Gonderildi: {}", found->title);
        }
        guard();
        return;
    }

    // 4. POST /api/sync-meta (Phone -> PC liked songs & playlists sync)
    if (method == "POST" && target == "/api/sync-meta") {
        std::uint64_t content_len = 0;
        if (auto it = headers.find("content-length"); it != headers.end()) {
            try { content_len = std::stoull(it->second); } catch (...) {}
        }
        if (content_len == 0 || content_len > 4ULL * 1024ULL * 1024ULL) {
            send_json_response(cs, 400, "Bad Request", R"({"ok":false,"error":"Invalid payload size"})");
            guard();
            return;
        }
        std::string payload = body_prefix;
        std::vector<char> io_buf(8192);
        while (payload.size() < content_len && running_.load()) {
            const auto to_read = static_cast<int>(std::min<std::uint64_t>(io_buf.size(), content_len - payload.size()));
            const int n = recv(cs, io_buf.data(), to_read, 0);
            if (n <= 0) break;
            payload.append(io_buf.data(), static_cast<std::size_t>(n));
        }
        auto imp = library_.import_backup_json(payload, /*allow_local_paths=*/false);
        if (!imp) {
            send_json_response(cs, 400, "Bad Request", R"({"ok":false,"error":"Invalid JSON"})");
        } else {
            {
                std::scoped_lock lk(mutex_);
                status_.last_event = std::format("Liste/Begeni esitlendi (+{})", *imp);
            }
            send_json_response(cs, 200, "OK", std::format(R"({{"ok":true,"merged":{}}})", *imp));
        }
        guard();
        return;
    }

    // 5. POST /api/upload (Phone -> PC music upload)
    if (method == "POST" && target.starts_with("/api/upload")) {
        std::uint64_t content_len = 0;
        if (auto it = headers.find("content-length"); it != headers.end()) {
            try { content_len = std::stoull(it->second); } catch (...) {}
        }
        if (content_len == 0 || content_len > 2ULL * 1024ULL * 1024ULL * 1024ULL) {
            send_json_response(cs, 400, "Bad Request", R"({"ok":false,"error":"Invalid Content-Length"})");
            guard();
            return;
        }

        auto get_hdr = [&](const char* k, std::string_view def = "") -> std::string {
            auto it = headers.find(k);
            return it != headers.end() ? url_decode(it->second) : std::string(def);
        };

        const std::string fname = sanitize_upload_filename(get_hdr("x-velox-filename", "velox_track.m4a"));
        const std::string title = get_hdr("x-velox-title", fname);
        const std::string artist = get_hdr("x-velox-artist", "VELOX");
        const std::string vid = get_hdr("x-velox-videoid", "");
        const bool is_vid = (get_hdr("x-velox-isvideo", "0") == "1");
        std::uint64_t dur_sec = 0;
        try { dur_sec = std::stoull(get_hdr("x-velox-duration", "0")); } catch (...) {}

        std::filesystem::path target_dir;
        {
            std::scoped_lock lk(mutex_);
            target_dir = download_dir_;
        }
        std::error_code ec;
        std::filesystem::create_directories(target_dir, ec);

        const auto final_path = target_dir / utf8_to_path(fname);
        const auto part_path = target_dir / utf8_to_path(fname + ".part");
        std::ofstream out(part_path, std::ios::binary | std::ios::trunc);
        if (!out) {
            send_json_response(cs, 500, "Internal Server Error", R"({"ok":false,"error":"Cannot create file"})");
            guard();
            return;
        }

        std::uint64_t written = 0;
        if (!body_prefix.empty()) {
            const auto take = std::min<std::uint64_t>(body_prefix.size(), content_len);
            out.write(body_prefix.data(), static_cast<std::streamsize>(take));
            written += take;
        }
        std::vector<char> io_buf(65536);
        while (written < content_len && running_.load()) {
            const auto to_read = static_cast<int>(std::min<std::uint64_t>(io_buf.size(), content_len - written));
            const int n = recv(cs, io_buf.data(), to_read, 0);
            if (n <= 0) break;
            out.write(io_buf.data(), n);
            written += static_cast<std::uint64_t>(n);
        }
        out.close();

        if (written != content_len) {
            std::filesystem::remove(part_path, ec);
            send_json_response(cs, 400, "Bad Request", R"({"ok":false,"error":"Incomplete upload"})");
            guard();
            return;
        }
        std::filesystem::rename(part_path, final_path, ec);
        if (ec) {
            ec.clear();
            std::filesystem::copy_file(part_path, final_path, std::filesystem::copy_options::overwrite_existing, ec);
            std::error_code rm_ec;
            std::filesystem::remove(part_path, rm_ec);
            if (ec) {
                send_json_response(cs, 500, "Internal Server Error", R"({"ok":false,"error":"Could not save file"})");
                guard();
                return;
            }
        }

        LibraryTrack lt;
        lt.id = vid.empty() ? ("lan_" + fname) : ("yt_" + vid);
        lt.video_id = vid.empty() ? lt.id : vid;
        lt.title = title;
        lt.artist = artist;
        lt.duration_seconds = dur_sec;
        if (vid.size() == 11) {
            lt.thumbnail_url = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
        }
        lt.local_media_path = path_to_utf8(final_path);
        lt.is_video = is_vid;
        lt.quality_label = is_vid ? "Video (LAN)" : "Audio (LAN)";
        lt.file_size_bytes = written;
        library_.upsert_track(lt);

        {
            std::scoped_lock lk(mutex_);
            status_.files_received++;
            status_.bytes_transferred += written;
            status_.last_event = std::format("Alindi: {}", title);
        }
        send_json_response(cs, 200, "OK", R"({"ok":true})");
        guard();
        return;
    }

    // =========================================================================
    // 6. OPTIONAL LOCAL FILE TRANSFER (Photos, Videos, Documents, .kdbx Vaults)
    //    Disabled by default unless user explicitly enables File Transfer on PC!
    // =========================================================================

    if (target == "/api/files" || target.starts_with("/api/files/")) {
        if (!file_transfer_enabled_.load()) {
            send_json_response(cs, 403, "Forbidden",
                               R"({"ok":false,"error":"Dosya transferi PC'de kapali"})");
            guard();
            return;
        }

        // 6a. GET /api/files -> list shared transfer folder with SHA-256 & mtime
        if (method == "GET" && target == "/api/files") {
            const auto files = list_transfer_files();
            nlohmann::json j;
            j["ok"] = true;
            j["host"] = status().host_name;
            j["files"] = nlohmann::json::array();
            for (const auto& f : files) {
                j["files"].push_back({
                    {"name", f.name},
                    {"extension", f.extension},
                    {"size_bytes", f.size_bytes},
                    {"modified_ms", f.modified_ms},
                    {"sha256", f.sha256}
                });
            }
            send_json_response(cs, 200, "OK", j.dump());
            guard();
            return;
        }

        // 6b. GET /api/files/download/<name> -> stream file + X-Velox-Sha256 header
        if (method == "GET" && target.starts_with("/api/files/download/")) {
            const std::string safe_name = sanitize_upload_filename(target.substr(20));
            std::filesystem::path tdir;
            {
                std::scoped_lock lk(mutex_);
                tdir = transfer_dir_;
            }
            const auto fpath = tdir / utf8_to_path(safe_name);
            std::error_code ec;
            const auto canon_root = std::filesystem::weakly_canonical(tdir, ec);
            const auto canon_file = std::filesystem::weakly_canonical(fpath, ec);
            if (ec || std::filesystem::is_symlink(fpath, ec) ||
                !std::filesystem::exists(fpath, ec) ||
                !std::filesystem::is_regular_file(fpath, ec) ||
                canon_file.parent_path() != canon_root) {
                send_json_response(cs, 404, "Not Found", R"({"ok":false,"error":"File not found"})");
                guard();
                return;
            }
            const auto fsize = std::filesystem::file_size(fpath, ec);
            const std::string sha = (fsize <= 250ULL * 1024ULL * 1024ULL) ? compute_file_sha256(fpath) : std::string{};
            std::ifstream in(fpath, std::ios::binary);
            if (!in) {
                send_json_response(cs, 500, "Internal Server Error", R"({"ok":false,"error":"Read failed"})");
                guard();
                return;
            }
            const std::string hdr = std::format(
                "HTTP/1.1 200 OK\r\n"
                "Content-Type: application/octet-stream\r\n"
                "Content-Length: {}\r\n"
                "X-Velox-Sha256: {}\r\n"
                "Connection: close\r\n\r\n",
                fsize, sha);
            if (!send_all(cs, hdr.data(), hdr.size())) { guard(); return; }

            std::vector<char> io_buf(65536);
            std::uint64_t total_sent = 0;
            while (in && running_.load()) {
                in.read(io_buf.data(), static_cast<std::streamsize>(io_buf.size()));
                const auto got = in.gcount();
                if (got <= 0) break;
                if (!send_all(cs, io_buf.data(), static_cast<std::size_t>(got))) break;
                total_sent += static_cast<std::uint64_t>(got);
            }
            {
                std::scoped_lock lk(mutex_);
                status_.files_sent++;
                status_.bytes_transferred += total_sent;
                status_.last_event = std::format("Dosya gonderildi: {}", safe_name);
            }
            guard();
            return;
        }

        // 6c. POST /api/files/upload -> SHA-256 verified atomic write + rolling .bak before overwrite!
        if (method == "POST" && target == "/api/files/upload") {
            std::uint64_t content_len = 0;
            if (auto it = headers.find("content-length"); it != headers.end()) {
                try { content_len = std::stoull(it->second); } catch (...) {}
            }
            if (content_len == 0 || content_len > 4ULL * 1024ULL * 1024ULL * 1024ULL) {
                send_json_response(cs, 400, "Bad Request", R"({"ok":false,"error":"Invalid Content-Length"})");
                guard();
                return;
            }
            auto get_hdr = [&](const char* k, std::string_view def = "") -> std::string {
                auto it = headers.find(k);
                return it != headers.end() ? url_decode(it->second) : std::string(def);
            };
            const std::string fname = sanitize_upload_filename(get_hdr("x-velox-filename", "shared_file.bin"));
            const std::string expected_sha = lower_ascii(get_hdr("x-velox-sha256", ""));

            std::filesystem::path tdir;
            {
                std::scoped_lock lk(mutex_);
                tdir = transfer_dir_;
            }
            std::error_code ec;
            std::filesystem::create_directories(tdir, ec);

            const auto final_path = tdir / utf8_to_path(fname);
            const auto part_path = tdir / utf8_to_path("." + fname + ".part");
            std::ofstream out(part_path, std::ios::binary | std::ios::trunc);
            if (!out) {
                send_json_response(cs, 500, "Internal Server Error", R"({"ok":false,"error":"Cannot write file"})");
                guard();
                return;
            }

            Sha256Hasher hasher;
            std::uint64_t written = 0;
            bool write_ok = true;
            if (!body_prefix.empty()) {
                const auto take = std::min<std::uint64_t>(body_prefix.size(), content_len);
                out.write(body_prefix.data(), static_cast<std::streamsize>(take));
                if (!out) write_ok = false;
                hasher.update(reinterpret_cast<const std::uint8_t*>(body_prefix.data()), static_cast<std::size_t>(take));
                written += take;
            }
            std::vector<char> io_buf(65536);
            while (write_ok && written < content_len && running_.load()) {
                const auto to_read = static_cast<int>(std::min<std::uint64_t>(io_buf.size(), content_len - written));
                const int n = recv(cs, io_buf.data(), to_read, 0);
                if (n <= 0) break;
                out.write(io_buf.data(), n);
                if (!out) { write_ok = false; break; }
                hasher.update(reinterpret_cast<const std::uint8_t*>(io_buf.data()), static_cast<std::size_t>(n));
                written += static_cast<std::uint64_t>(n);
            }
            out.flush();
            if (!out) write_ok = false;
            out.close();

            const std::string actual_sha = hasher.final_hex();
            if (!write_ok || written != content_len) {
                std::filesystem::remove(part_path, ec);
                send_json_response(cs, write_ok ? 400 : 507, write_ok ? "Bad Request" : "Insufficient Storage",
                                   write_ok ? R"({"ok":false,"error":"Incomplete transfer"})"
                                            : R"({"ok":false,"error":"Disk write failed - existing file preserved"})");
                guard();
                return;
            }
            if (!expected_sha.empty() && actual_sha != expected_sha) {
                std::filesystem::remove(part_path, ec);
                send_json_response(cs, 422, "Unprocessable Entity",
                                   R"({"ok":false,"error":"SHA-256 mismatch - transfer rejected safely"})");
                guard();
                return;
            }

            // Automatic rolling backup before overwriting any existing file (.kdbx, doc, photo, etc.)
            bool backed_up = false;
            if (std::filesystem::exists(final_path, ec)) {
                create_rolling_backup(final_path);
                backed_up = true;
            }
            std::filesystem::rename(part_path, final_path, ec);
        if (ec) {
            ec.clear();
            std::filesystem::copy_file(part_path, final_path, std::filesystem::copy_options::overwrite_existing, ec);
            std::error_code rm_ec;
            std::filesystem::remove(part_path, rm_ec);
            if (ec) {
                send_json_response(cs, 500, "Internal Server Error", R"({"ok":false,"error":"Could not save file"})");
                guard();
                return;
            }
        }
            if (ec) {
                std::filesystem::copy_file(part_path, final_path, std::filesystem::copy_options::overwrite_existing, ec);
                std::filesystem::remove(part_path, ec);
            }

            {
                std::scoped_lock lk(mutex_);
                status_.files_received++;
                status_.bytes_transferred += written;
                status_.last_event = backed_up
                    ? std::format("Guncellendi (.bak alindi): {}", fname)
                    : std::format("Dosya alindi: {}", fname);
            }
            nlohmann::json okj;
            okj["ok"] = true;
            okj["name"] = fname;
            okj["size_bytes"] = written;
            okj["sha256"] = actual_sha;
            okj["backed_up"] = backed_up;
            send_json_response(cs, 200, "OK", okj.dump());
            guard();
            return;
        }
    }

    send_json_response(cs, 404, "Not Found", R"({"ok":false,"error":"Unknown endpoint"})");
    guard();
}

} // namespace media::core
