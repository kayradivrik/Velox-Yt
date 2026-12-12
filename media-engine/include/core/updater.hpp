#pragma once

#include "core/http_client.hpp"
#include "core/result.hpp"

#include <compare>
#include <cstdint>
#include <filesystem>
#include <functional>
#include <optional>
#include <stop_token>
#include <string>
#include <string_view>

namespace media::core {

struct SemVer {
    int major{0};
    int minor{0};
    int patch{0};

    [[nodiscard]] auto operator<=>(const SemVer&) const = default;
    [[nodiscard]] std::string to_string() const;
    [[nodiscard]] static std::optional<SemVer> parse(std::string_view tag);
};

struct UpdateCheckResult {
    std::string current_version;
    std::string latest_version;
    bool update_available{false};
    std::string release_url;
    std::string asset_name;
    std::string asset_download_url;
    std::string checksums_download_url;
    std::string release_notes;
};

using UpdateProgressCallback = std::function<void(std::uint64_t downloaded, std::uint64_t total)>;

class UpdateChecker {
public:
    explicit UpdateChecker(const HttpClient& http);

    [[nodiscard]] Result<UpdateCheckResult> check_github_release(
        std::string_view owner_repo,
        std::string_view current_version,
        std::stop_token stop = {}) const;

    // Downloads installer asset to `dest_dir` and verifies SHA-256 against SHA256SUMS.txt (when present)
    [[nodiscard]] Result<std::filesystem::path> download_and_verify_update(
        const UpdateCheckResult& info,
        const std::filesystem::path& dest_dir,
        UpdateProgressCallback on_progress = {},
        std::stop_token stop = {}) const;

    // Cross-platform FIPS 180-4 SHA-256 hex digest (64 lowercase hex chars)
    [[nodiscard]] static Result<std::string> compute_file_sha256(const std::filesystem::path& file_path);
    [[nodiscard]] static std::string compute_sha256_hex(std::string_view data);
    [[nodiscard]] static std::optional<std::string> find_expected_sha256(
        std::string_view sha256sums_text,
        std::string_view filename);

private:
    const HttpClient& http_;
};

} // namespace media::core
