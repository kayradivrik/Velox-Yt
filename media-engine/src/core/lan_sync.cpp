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
#include <cstring>
#include <format>
#include <fstream>
#include <map>
#include <random>
#include <sstream>

namespace media::core {

namespace {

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

} // namespace

LanSyncServer::LanSyncServer(MusicLibrary& library, std::filesystem::path download_dir)
    : library_(library), download_dir_(std::move(download_dir)) {
#ifdef _WIN32
    WSADATA wsa{};
    WSAStartup(MAKEWORD(2, 2), &wsa);
#endif
}

LanSyncServer::~LanSyncServer() {
    stop();
}

void LanSyncServer::set_download_dir(std::filesystem::path dir) {
    std::scoped_lock lk(mutex_);
    download_dir_ = std::move(dir);
}

std::string LanSyncServer::generate_pin() {
    std::random_device rd;
    std::uniform_int_distribution<int> dist(100000, 999999);
    return std::to_string(dist(rd));
}

std::string LanSyncServer::sanitize_upload_filename(std::string_view raw) {
    std::string decoded = url_decode(raw);
    // Strip any path separators to prevent path traversal
    for (char& c : decoded) {
        if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' ||
            c == '"' || c == '<' || c == '>' || c == '|') {
            c = '_';
        }
    }
    while (decoded.starts_with('.')) decoded.erase(decoded.begin());
    if (decoded.empty()) decoded = "velox_sync_track.m4a";
    if (decoded.size() > 140) decoded.resize(140);
    return decoded;
}

std::string LanSyncServer::detect_local_ipv4() {
    // Route-table UDP trick: connect (no packet sent) to public IP to ask OS which LAN interface is primary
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
        status_.port = port;
        status_.local_ip = detect_local_ipv4();
        status_.pin = generate_pin();
        status_.host_name = detect_host_name();
        status_.error.clear();
        status_.last_event = std::format("Wi-Fi LAN Sync aktif ({}:{})", status_.local_ip, port);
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
        if (std::string_view(buf, static_cast<std::size_t>(n)).find("VELOX_SYNC_DISCOVER") != std::string_view::npos) {
            LanSyncStatus st = status();
            nlohmann::json reply;
            reply["velox_sync"] = 1;
            reply["host"] = st.host_name;
            reply["port"] = st.port;
            reply["version"] = std::string(kVeloxVersion);
            reply["tracks"] = library_.tracks().size();
            const std::string payload = reply.dump();
            sendto(us, payload.data(), static_cast<int>(payload.size()), 0,
                   reinterpret_cast<sockaddr*>(&peer), peer_len);
        }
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
        std::thread([this, cs]() {
            handle_http_client(static_cast<std::intptr_t>(cs));
        }).detach();
    }
}

void LanSyncServer::handle_http_client(std::intptr_t sock_raw) {
    const auto cs = static_cast<NativeSocket>(sock_raw);
    auto guard = [&]() { close_native_socket(cs); };

    // Set 30s socket timeout for large HD/4K file transfers over Wi-Fi
#ifdef _WIN32
    DWORD tv = 30000;
    setsockopt(cs, SOL_SOCKET, SO_RCVTIMEO, reinterpret_cast<const char*>(&tv), sizeof(tv));
    setsockopt(cs, SOL_SOCKET, SO_SNDTIMEO, reinterpret_cast<const char*>(&tv), sizeof(tv));
#else
    timeval tv{30, 0};
    setsockopt(cs, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(cs, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
#endif

    // Read HTTP headers up to \r\n\r\n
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

    // Verify 6-digit session PIN
    const std::string expected_pin = status().pin;
    const auto pin_it = headers.find("x-velox-pin");
    if (pin_it == headers.end() || pin_it->second != expected_pin) {
        send_json_response(cs, 401, "Unauthorized", R"({"ok":false,"error":"Invalid PIN"})");
        guard();
        return;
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
        send_json_response(cs, 200, "OK", j.dump());
        guard();
        return;
    }

    // 2. GET /api/catalog
    if (method == "GET" && target == "/api/catalog") {
        nlohmann::json j;
        j["ok"] = true;
        j["host"] = status().host_name;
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

    // 3. GET /api/file/<track_id>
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
        if (!std::filesystem::exists(fpath, ec)) {
            send_json_response(cs, 404, "Not Found", R"({"ok":false,"error":"File missing"})");
            guard();
            return;
        }
        const auto fsize = std::filesystem::file_size(fpath, ec);
        std::ifstream in(fpath, std::ios::binary);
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

    // 4. POST /api/sync-meta (Phone -> PC liked songs & playlists sync!)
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
        auto imp = library_.import_backup_json(payload);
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

    // 5. POST /api/upload (Phone -> PC wireless transfer!)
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

    send_json_response(cs, 404, "Not Found", R"({"ok":false,"error":"Unknown endpoint"})");
    guard();
}

} // namespace media::core
