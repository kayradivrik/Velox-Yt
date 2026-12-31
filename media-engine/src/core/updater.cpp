#include "core/updater.hpp"

#include <nlohmann/json.hpp>

#include <algorithm>
#include <array>
#include <cctype>
#include <cstring>
#include <format>
#include <fstream>
#include <regex>
#include <sstream>

namespace media::core {

using json = nlohmann::json;

namespace {

// Self-contained FIPS 180-4 SHA-256 implementation (cross-platform, zero external crypto deps)
class Sha256Hasher {
public:
    Sha256Hasher() { reset(); }

    void reset() {
        h_ = {0x6a09e667u, 0xbb67ae85u, 0x3c6ef372u, 0xa54ff53au,
              0x510e527fu, 0x9b05688cu, 0x1f83d9abu, 0x5be0cd19u};
        buf_len_ = 0;
        total_bits_ = 0;
    }

    void update(const std::uint8_t* data, std::size_t len) {
        total_bits_ += static_cast<std::uint64_t>(len) * 8ULL;
        std::size_t off = 0;
        if (buf_len_ > 0) {
            const std::size_t take = std::min(len, 64 - buf_len_);
            std::memcpy(buf_.data() + buf_len_, data, take);
            buf_len_ += take;
            off += take;
            if (buf_len_ == 64) {
                compress(buf_.data());
                buf_len_ = 0;
            }
        }
        while (off + 64 <= len) {
            compress(data + off);
            off += 64;
        }
        if (off < len) {
            buf_len_ = len - off;
            std::memcpy(buf_.data(), data + off, buf_len_);
        }
    }

    std::string final_hex() {
        buf_[buf_len_++] = 0x80u;
        if (buf_len_ > 56) {
            std::memset(buf_.data() + buf_len_, 0, 64 - buf_len_);
            compress(buf_.data());
            buf_len_ = 0;
        }
        std::memset(buf_.data() + buf_len_, 0, 56 - buf_len_);
        for (int i = 0; i < 8; ++i) {
            buf_[56 + i] = static_cast<std::uint8_t>((total_bits_ >> (56 - i * 8)) & 0xFFu);
        }
        compress(buf_.data());

        static constexpr char kHex[] = "0123456789abcdef";
        std::string out;
        out.reserve(64);
        for (std::uint32_t w : h_) {
            for (int shift = 28; shift >= 0; shift -= 4) {
                out.push_back(kHex[(w >> shift) & 0xFu]);
            }
        }
        return out;
    }

private:
    static constexpr std::uint32_t rotr(std::uint32_t x, unsigned n) noexcept {
        return (x >> n) | (x << (32u - n));
    }

    void compress(const std::uint8_t block[64]) {
        static constexpr std::array<std::uint32_t, 64> kK = {
            0x428a2f98u, 0x71374491u, 0xb5c0fbcfu, 0xe9b5dba5u, 0x3956c25bu, 0x59f111f1u, 0x923f82a4u, 0xab1c5ed5u,
            0xd807aa98u, 0x12835b01u, 0x243185beu, 0x550c7dc3u, 0x72be5d74u, 0x80deb1feu, 0x9bdc06a7u, 0xc19bf174u,
            0xe49b69c1u, 0xefbe4786u, 0x0fc19dc6u, 0x240ca1ccu, 0x2de92c6fu, 0x4a7484aau, 0x5cb0a9dcu, 0x76f988dau,
            0x983e5152u, 0xa831c66du, 0xb00327c8u, 0xbf597fc7u, 0xc6e00bf3u, 0xd5a79147u, 0x06ca6351u, 0x14292967u,
            0x27b70a85u, 0x2e1b2138u, 0x4d2c6dfcu, 0x53380d13u, 0x650a7354u, 0x766a0abbu, 0x81c2c92eu, 0x92722c85u,
            0xa2bfe8a1u, 0xa81a664bu, 0xc24b8b70u, 0xc76c51a3u, 0xd192e819u, 0xd6990624u, 0xf40e3585u, 0x106aa070u,
            0x19a4c116u, 0x1e376c08u, 0x2748774cu, 0x34b0bcb5u, 0x391c0cb3u, 0x4ed8aa4au, 0x5b9cca4fu, 0x682e6ff3u,
            0x748f82eeu, 0x78a5636fu, 0x84c87814u, 0x8cc70208u, 0x90befffau, 0xa4506cebu, 0xbef9a3f7u, 0xc67178f2u
        };

        std::uint32_t w[64];
        for (int i = 0; i < 16; ++i) {
            w[i] = (static_cast<std::uint32_t>(block[i * 4]) << 24) |
                   (static_cast<std::uint32_t>(block[i * 4 + 1]) << 16) |
                   (static_cast<std::uint32_t>(block[i * 4 + 2]) << 8) |
                   static_cast<std::uint32_t>(block[i * 4 + 3]);
        }
        for (int i = 16; i < 64; ++i) {
            const std::uint32_t s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >> 3);
            const std::uint32_t s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16] + s0 + w[i - 7] + s1;
        }

        std::uint32_t a = h_[0], b = h_[1], c = h_[2], d = h_[3];
        std::uint32_t e = h_[4], f = h_[5], g = h_[6], h = h_[7];

        for (int i = 0; i < 64; ++i) {
            const std::uint32_t S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
            const std::uint32_t ch = (e & f) ^ ((~e) & g);
            const std::uint32_t t1 = h + S1 + ch + kK[i] + w[i];
            const std::uint32_t S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
            const std::uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
            const std::uint32_t t2 = S0 + maj;

            h = g; g = f; f = e; e = d + t1;
            d = c; c = b; b = a; a = t1 + t2;
        }

        h_[0] += a; h_[1] += b; h_[2] += c; h_[3] += d;
        h_[4] += e; h_[5] += f; h_[6] += g; h_[7] += h;
    }

    std::array<std::uint32_t, 8> h_{};
    std::array<std::uint8_t, 64> buf_{};
    std::size_t buf_len_{0};
    std::uint64_t total_bits_{0};
};

} // namespace

std::string SemVer::to_string() const {
    return std::format("{}.{}.{}", major, minor, patch);
}

std::optional<SemVer> SemVer::parse(std::string_view tag) {
    static const std::regex kVerPat(R"(v?(\d+)\.(\d+)(?:\.(\d+))?)");
    std::string s(tag);
    std::smatch m;
    if (!std::regex_search(s, m, kVerPat) || m.size() < 3) {
        return std::nullopt;
    }
    SemVer v;
    try {
        v.major = std::stoi(m[1].str());
        v.minor = std::stoi(m[2].str());
        v.patch = (m.size() >= 4 && m[3].matched) ? std::stoi(m[3].str()) : 0;
    } catch (...) {
        return std::nullopt;
    }
    return v;
}

UpdateChecker::UpdateChecker(const HttpClient& http) : http_(http) {}

Result<UpdateCheckResult> UpdateChecker::check_github_release(
    std::string_view owner_repo,
    std::string_view current_version,
    std::stop_token stop) const {

    if (owner_repo.empty() || owner_repo.find('/') == std::string_view::npos) {
        return make_error(ErrorCode::InvalidArgument, "Invalid GitHub repository format (expected owner/repo)");
    }

    HttpRequest req;
    req.url = std::format("https://api.github.com/repos/{}/releases/latest", owner_repo);
    req.method = "GET";
    req.timeout_ms = 8000;
    req.user_agent_override = std::format("VELOX-Media-Engine/{}", current_version);
    req.headers = {
        {"Accept", "application/vnd.github+json"}
    };

    auto res = http_.request(req, stop);
    if (!res) {
        return res.error();
    }
    if (res->status_code == 404) {
        UpdateCheckResult empty;
        empty.current_version = std::string(current_version);
        empty.latest_version = std::string(current_version);
        empty.update_available = false;
        return empty;
    }
    if (res->status_code != 200) {
        return make_error(ErrorCode::HttpError, "GitHub release check failed", res->status_code);
    }

    json j;
    try {
        j = json::parse(res->body);
    } catch (const std::exception& ex) {
        return make_error(ErrorCode::ParseError, std::format("Invalid GitHub JSON: {}", ex.what()));
    }

    UpdateCheckResult out;
    out.current_version = std::string(current_version);
    const std::string tag = j.value("tag_name", "");
    out.latest_version = tag.empty() ? std::string(current_version) : tag;
    out.release_url = j.value("html_url", "");
    out.release_notes = j.value("body", "");

    const auto cur_sv = SemVer::parse(current_version);
    const auto lat_sv = SemVer::parse(tag);
    if (cur_sv && lat_sv) {
        out.update_available = (*lat_sv > *cur_sv);
        out.latest_version = lat_sv->to_string();
    }

    if (j.contains("assets") && j["assets"].is_array()) {
        for (const auto& a : j["assets"]) {
            if (!a.is_object()) continue;
            const std::string name = a.value("name", "");
            const std::string dl = a.value("browser_download_url", "");
            if (name == "SHA256SUMS.txt") {
                out.checksums_download_url = dl;
            } else if (name.find("Setup") != std::string::npos && name.ends_with(".exe")) {
                out.asset_name = name;
                out.asset_download_url = dl;
            } else if (out.asset_download_url.empty() &&
                       (name.ends_with(".exe") || name.ends_with(".zip"))) {
                out.asset_name = name;
                out.asset_download_url = dl;
            }
        }
    }

    return out;
}

std::string UpdateChecker::compute_sha256_hex(std::string_view data) {
    Sha256Hasher h;
    h.update(reinterpret_cast<const std::uint8_t*>(data.data()), data.size());
    return h.final_hex();
}

Result<std::string> UpdateChecker::compute_file_sha256(const std::filesystem::path& file_path) {
    std::ifstream in(file_path, std::ios::binary);
    if (!in) {
        return make_error(ErrorCode::IoError,
                          std::format("Cannot open file for SHA-256 verification: {}", file_path.string()));
    }
    Sha256Hasher hasher;
    std::array<char, 65536> buf{};
    while (in.read(buf.data(), static_cast<std::streamsize>(buf.size())) || in.gcount() > 0) {
        hasher.update(reinterpret_cast<const std::uint8_t*>(buf.data()),
                      static_cast<std::size_t>(in.gcount()));
    }
    return hasher.final_hex();
}

std::optional<std::string> UpdateChecker::find_expected_sha256(std::string_view sha256sums_text,
                                                               std::string_view filename) {
    std::istringstream iss{std::string(sha256sums_text)};
    std::string line;
    while (std::getline(iss, line)) {
        while (!line.empty() && (line.back() == '\r' || line.back() == '\n' || line.back() == ' ')) {
            line.pop_back();
        }
        if (line.size() < 66) continue;
        std::string hash = line.substr(0, 64);
        std::transform(hash.begin(), hash.end(), hash.begin(),
                       [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
        std::string rest = line.substr(64);
        while (!rest.empty() && (rest.front() == ' ' || rest.front() == '\t' || rest.front() == '*')) {
            rest.erase(rest.begin());
        }
        if (rest == filename) {
            return hash;
        }
    }
    return std::nullopt;
}

Result<std::filesystem::path> UpdateChecker::download_and_verify_update(
    const UpdateCheckResult& info,
    const std::filesystem::path& dest_dir,
    UpdateProgressCallback on_progress,
    std::stop_token stop) const {

    if (info.asset_download_url.empty()) {
        return make_error(ErrorCode::NotFound, "Release has no downloadable installer asset");
    }

    std::error_code ec;
    std::filesystem::create_directories(dest_dir, ec);
    const std::string raw_fname = info.asset_name.empty()
        ? std::format("VELOX-Setup-v{}-win64.exe", info.latest_version)
        : info.asset_name;
    // Strip any directory traversal components from remote JSON asset_name
    const std::string fname = std::filesystem::path(raw_fname).filename().string();
    if (fname.empty() || fname == "." || fname == "..") {
        return make_error(ErrorCode::IoError, "Invalid update asset filename");
    }
    const auto out_path = dest_dir / fname;

    // 1. Download expected SHA256SUMS.txt alongside release (STRICT FAIL-CLOSED!)
    if (info.checksums_download_url.empty()) {
        return make_error(ErrorCode::TlsError, "Release is missing required SHA256SUMS.txt");
    }
    HttpRequest csum_req;
    csum_req.url = info.checksums_download_url;
    csum_req.method = "GET";
    csum_req.timeout_ms = 10000;
    auto cres = http_.request(csum_req, stop);
    if (!cres || cres->status_code != 200) {
        return make_error(ErrorCode::TlsError, "Could not fetch SHA256SUMS.txt for update verification");
    }
    const auto expected_sha = find_expected_sha256(cres->body, fname);
    if (!expected_sha.has_value()) {
        return make_error(ErrorCode::TlsError, "Update asset missing from SHA256SUMS.txt");
    }

    // 2. Stream installer directly to disk while computing SHA-256 on the fly
    std::ofstream out(out_path, std::ios::binary | std::ios::trunc);
    if (!out) {
        return make_error(ErrorCode::IoError,
                          std::format("Cannot write update file: {}", out_path.string()));
    }

    Sha256Hasher hasher;
    std::uint64_t downloaded = 0;
    HttpRequest dl_req;
    dl_req.url = info.asset_download_url;
    dl_req.method = "GET";
    dl_req.timeout_ms = 0;

    auto probe = http_.probe(info.asset_download_url, {}, stop);
    const std::uint64_t total_bytes = (probe && probe->content_length) ? *probe->content_length : 0;

    auto res = http_.stream(
        dl_req,
        [&](std::span<const std::byte> data) -> bool {
            if (stop.stop_requested()) return false;
            out.write(reinterpret_cast<const char*>(data.data()),
                      static_cast<std::streamsize>(data.size()));
            if (!out) return false;
            hasher.update(reinterpret_cast<const std::uint8_t*>(data.data()), data.size());
            downloaded += data.size();
            if (on_progress) on_progress(downloaded, total_bytes);
            return true;
        },
        stop);

    out.flush();
    out.close();

    if (!res || res->status_code < 200 || res->status_code >= 300) {
        std::filesystem::remove(out_path, ec);
        return res ? make_error(ErrorCode::HttpError, "Update download failed", res->status_code)
                   : res.error();
    }

    const std::string actual_sha = hasher.final_hex();
    if (expected_sha.has_value() && actual_sha != *expected_sha) {
        std::filesystem::remove(out_path, ec);
        return make_error(
            ErrorCode::TlsError,
            std::format("SHA-256 verification failed! Expected {}, got {}", *expected_sha, actual_sha));
    }

    return out_path;
}

} // namespace media::core
