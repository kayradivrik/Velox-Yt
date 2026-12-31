#pragma once

#include "core/result.hpp"

#include <cstddef>
#include <cstdint>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <span>
#include <stop_token>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace media::core {

struct HttpConfig {
    std::string user_agent{
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    };
    std::string proxy_url;
    std::string cookie_file;
    long connect_timeout_ms{15000};
    long timeout_ms{60000};
    long low_speed_limit{1024};      // bytes/sec
    long low_speed_time_sec{30};     // seconds
    bool verify_tls{true};
    bool follow_redirects{true};
    int max_redirects{10};
};

struct HttpRequest {
    std::string url;
    std::string method{"GET"};
    std::map<std::string, std::string> headers;
    std::string body;
    std::optional<std::pair<std::uint64_t, std::uint64_t>> byte_range; // inclusive [start, end]; end=UINT64_MAX => open-ended "bytes=start-"
    std::optional<long> timeout_ms;
    std::optional<std::string> user_agent_override;
    bool send_cookies{true};
    bool send_cookie_file{true};
    bool discard_error_body{false};
    std::size_t max_body_bytes{32ULL * 1024ULL * 1024ULL};
};

struct HttpResponse {
    long status_code{0};
    std::string effective_url;
    std::map<std::string, std::string> headers; // lower-cased keys
    std::string body;
    std::optional<std::uint64_t> content_length;
    bool accepts_ranges{false};

    [[nodiscard]] std::optional<std::string> header(std::string_view key) const;
};

struct ProbeResult {
    long status_code{0};
    std::string effective_url;
    std::string content_type;
    std::optional<std::uint64_t> content_length;
    bool supports_ranges{false};
};

// Streaming sink callback: return false to abort transfer
using WriteSink = std::function<bool(std::span<const std::byte>)>;

class HttpClient {
public:
    explicit HttpClient(HttpConfig config = {});
    ~HttpClient();

    HttpClient(const HttpClient&) = delete;
    HttpClient& operator=(const HttpClient&) = delete;
    HttpClient(HttpClient&&) noexcept;
    HttpClient& operator=(HttpClient&&) noexcept;

    [[nodiscard]] const HttpConfig& config() const noexcept;
    void set_cookie_file(std::string path);
    [[nodiscard]] bool has_cookie_file() const noexcept;
    void set_proxy_url(std::string proxy);
    void set_cookie(std::string name, std::string value);
    void set_cookies_from_header(std::string_view set_cookie_value);
    [[nodiscard]] std::string cookie_header() const;
    [[nodiscard]] static std::size_t count_netscape_cookies(const std::string& file_path);

    // Synchronous HTTP requests (thread-safe across concurrent workers)
    [[nodiscard]] Result<HttpResponse> request(const HttpRequest& req,
                                               std::stop_token stop = {}) const;

    [[nodiscard]] Result<HttpResponse> get(std::string url,
                                           std::map<std::string, std::string> headers = {},
                                           std::stop_token stop = {}) const;

    [[nodiscard]] Result<HttpResponse> post_json(std::string url,
                                                 std::string json_body,
                                                 std::map<std::string, std::string> headers = {},
                                                 std::stop_token stop = {}) const;

    [[nodiscard]] Result<ProbeResult> probe(std::string url,
                                            std::map<std::string, std::string> headers = {},
                                            std::stop_token stop = {},
                                            std::optional<std::string> user_agent_override = std::nullopt,
                                            bool send_cookies = true) const;

    // Stream response body directly to sink without buffering whole payload in RAM
    [[nodiscard]] Result<HttpResponse> stream(const HttpRequest& req,
                                              const WriteSink& sink,
                                              std::stop_token stop = {}) const;

    // URL utility helpers
    [[nodiscard]] static std::string url_decode(std::string_view input);
    [[nodiscard]] static std::string url_encode(std::string_view input);
    [[nodiscard]] static std::vector<std::pair<std::string, std::string>>
    parse_query_string(std::string_view query);
    [[nodiscard]] static std::string
    replace_or_add_query_param(std::string_view url,
                               std::string_view key,
                               std::string_view value);

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace media::core
