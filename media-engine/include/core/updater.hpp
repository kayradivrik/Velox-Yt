#pragma once

#include "core/http_client.hpp"
#include "core/result.hpp"

#include <compare>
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
    std::string asset_download_url;
    std::string release_notes;
};

class UpdateChecker {
public:
    explicit UpdateChecker(const HttpClient& http);

    [[nodiscard]] Result<UpdateCheckResult> check_github_release(
        std::string_view owner_repo,
        std::string_view current_version,
        std::stop_token stop = {}) const;

private:
    const HttpClient& http_;
};

} // namespace media::core
