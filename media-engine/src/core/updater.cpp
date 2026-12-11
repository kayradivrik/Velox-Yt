#include "core/updater.hpp"

#include <nlohmann/json.hpp>

#include <cctype>
#include <format>
#include <regex>

namespace media::core {

using json = nlohmann::json;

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
            if (name.find("Setup") != std::string::npos || name.ends_with(".exe") || name.ends_with(".zip")) {
                out.asset_download_url = dl;
                if (name.ends_with(".exe")) break;
            }
        }
    }

    return out;
}

} // namespace media::core
