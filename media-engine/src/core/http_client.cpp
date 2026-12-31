#include "core/http_client.hpp"

#include <curl/curl.h>

#include <filesystem>

#include <algorithm>
#include <cctype>
#include <charconv>
#include <cstring>
#include <format>
#include <fstream>
#include <limits>
#include <sstream>

namespace media::core {

namespace {

class CurlGlobalGuard {
public:
    static void ensure() {
        static CurlGlobalGuard instance;
        (void)instance;
    }

private:
    CurlGlobalGuard() { curl_global_init(CURL_GLOBAL_DEFAULT); }
    ~CurlGlobalGuard() { curl_global_cleanup(); }
};

struct CurlHandleDeleter {
    void operator()(CURL* handle) const noexcept {
        if (handle) {
            curl_easy_cleanup(handle);
        }
    }
};

struct CurlSlistDeleter {
    void operator()(curl_slist* list) const noexcept {
        if (list) {
            curl_slist_free_all(list);
        }
    }
};

using CurlHandlePtr = std::unique_ptr<CURL, CurlHandleDeleter>;
using CurlSlistPtr = std::unique_ptr<curl_slist, CurlSlistDeleter>;

std::string to_lower_ascii(std::string_view s) {
    std::string out;
    out.reserve(s.size());
    for (unsigned char c : s) {
        out.push_back(static_cast<char>(std::tolower(c)));
    }
    return out;
}

std::string trim_ascii(std::string_view s) {
    std::size_t start = 0;
    while (start < s.size() && std::isspace(static_cast<unsigned char>(s[start]))) {
        ++start;
    }
    std::size_t end = s.size();
    while (end > start && std::isspace(static_cast<unsigned char>(s[end - 1]))) {
        --end;
    }
    return std::string(s.substr(start, end - start));
}

struct StreamContext {
    WriteSink sink;
    std::stop_token stop;
    bool aborted_by_sink{false};
    bool cancelled{false};
    bool discard_error_body{false};
    long* http_status{nullptr};
};

struct HeaderContext {
    std::map<std::string, std::string>* headers{nullptr};
    std::vector<std::string>* set_cookies{nullptr};
    long* http_status{nullptr};
};

std::size_t write_callback(char* ptr, std::size_t size, std::size_t nmemb, void* userdata) {
    const std::size_t total = size * nmemb;
    auto* ctx = static_cast<StreamContext*>(userdata);
    if (!ctx) {
        return 0;
    }
    if (ctx->stop.stop_requested()) {
        ctx->cancelled = true;
        return 0;
    }
    if (total == 0) {
        return 0;
    }
    // Never write HTTP 403/410/5xx HTML error pages into media download files!
    if (ctx->discard_error_body && ctx->http_status && *ctx->http_status >= 300) {
        return total;
    }
    const auto bytes = std::span<const std::byte>(
        reinterpret_cast<const std::byte*>(ptr), total);
    if (!ctx->sink(bytes)) {
        ctx->aborted_by_sink = true;
        return 0;
    }
    return total;
}

std::size_t header_callback(char* buffer, std::size_t size, std::size_t nitems, void* userdata) {
    const std::size_t total = size * nitems;
    auto* ctx = static_cast<HeaderContext*>(userdata);
    if (!ctx || !ctx->headers) {
        return total;
    }
    std::string_view line(buffer, total);
    while (!line.empty() && (line.back() == '\r' || line.back() == '\n')) {
        line.remove_suffix(1);
    }
    if (line.starts_with("HTTP/")) {
        // New response (after redirect) — clear previous response headers & parse HTTP status
        ctx->headers->clear();
        if (ctx->http_status) {
            *ctx->http_status = 0;
            const auto sp = line.find(' ');
            if (sp != std::string_view::npos && sp + 4 <= line.size()) {
                long code = 0;
                std::from_chars(line.data() + sp + 1, line.data() + line.size(), code);
                *ctx->http_status = code;
            }
        }
        return total;
    }
    const auto colon = line.find(':');
    if (colon != std::string_view::npos) {
        auto key = to_lower_ascii(trim_ascii(line.substr(0, colon)));
        auto val = trim_ascii(line.substr(colon + 1));
        if (key == "set-cookie" && ctx->set_cookies) {
            ctx->set_cookies->push_back(val);
        }
        (*ctx->headers)[std::move(key)] = std::move(val);
    }
    return total;
}

int progress_callback(void* clientp, curl_off_t, curl_off_t, curl_off_t, curl_off_t) {
    auto* ctx = static_cast<StreamContext*>(clientp);
    if (ctx && ctx->stop.stop_requested()) {
        ctx->cancelled = true;
        return 1; // abort transfer
    }
    return 0;
}

std::optional<std::uint64_t> parse_uint64(std::string_view s) {
    std::uint64_t value = 0;
    auto [ptr, ec] = std::from_chars(s.data(), s.data() + s.size(), value);
    if (ec == std::errc{} && ptr == s.data() + s.size()) {
        return value;
    }
    return std::nullopt;
}

std::optional<std::uint64_t> parse_total_from_content_range(std::string_view cr) {
    // Format: "bytes 0-0/123456"
    const auto slash = cr.find('/');
    if (slash == std::string_view::npos) {
        return std::nullopt;
    }
    auto total_str = cr.substr(slash + 1);
    if (total_str == "*") {
        return std::nullopt;
    }
    return parse_uint64(total_str);
}

} // namespace

std::optional<std::string> HttpResponse::header(std::string_view key) const {
    const auto lower = to_lower_ascii(key);
    if (auto it = headers.find(lower); it != headers.end()) {
        return it->second;
    }
    return std::nullopt;
}

struct HttpClient::Impl {
    HttpConfig config;
    mutable std::mutex cookie_mutex;
    std::map<std::string, std::string> cookies;

    explicit Impl(HttpConfig cfg) : config(std::move(cfg)) {
        CurlGlobalGuard::ensure();
    }
};

HttpClient::HttpClient(HttpConfig config)
    : impl_(std::make_unique<Impl>(std::move(config))) {}

HttpClient::~HttpClient() = default;
HttpClient::HttpClient(HttpClient&&) noexcept = default;
HttpClient& HttpClient::operator=(HttpClient&&) noexcept = default;

const HttpConfig& HttpClient::config() const noexcept {
    return impl_->config;
}

void HttpClient::set_cookie_file(std::string path) {
    std::scoped_lock lock(impl_->cookie_mutex);
    impl_->config.cookie_file = std::move(path);
}

bool HttpClient::has_cookie_file() const noexcept {
    std::scoped_lock lock(impl_->cookie_mutex);
    return !impl_->config.cookie_file.empty();
}

void HttpClient::set_proxy_url(std::string proxy) {
    std::scoped_lock lock(impl_->cookie_mutex);
    impl_->config.proxy_url = std::move(proxy);
}

std::size_t HttpClient::count_netscape_cookies(const std::string& file_path) {
    if (file_path.empty()) return 0;
    const std::filesystem::path fpath(std::u8string_view(
        reinterpret_cast<const char8_t*>(file_path.data()), file_path.size()));
    std::ifstream in(fpath);
    if (!in) return 0;
    std::size_t count = 0;
    std::string line;
    while (std::getline(in, line)) {
        if (line.empty()) continue;
        if (line[0] == '#' && !line.starts_with("#HttpOnly_")) continue;
        // Standard Netscape cookie format has 7 tab-separated fields (6 tabs)
        if (std::count(line.begin(), line.end(), '\t') >= 6) {
            ++count;
        }
    }
    return count;
}

void HttpClient::set_cookie(std::string name, std::string value) {
    std::scoped_lock lock(impl_->cookie_mutex);
    impl_->cookies[std::move(name)] = std::move(value);
}

void HttpClient::set_cookies_from_header(std::string_view set_cookie_value) {
    const auto semi = set_cookie_value.find(';');
    const auto pair = (semi == std::string_view::npos)
                          ? set_cookie_value
                          : set_cookie_value.substr(0, semi);
    const auto eq = pair.find('=');
    if (eq == std::string_view::npos) {
        return;
    }
    auto name = trim_ascii(pair.substr(0, eq));
    auto val = trim_ascii(pair.substr(eq + 1));
    if (!name.empty()) {
        set_cookie(std::move(name), std::move(val));
    }
}

std::string HttpClient::cookie_header() const {
    std::scoped_lock lock(impl_->cookie_mutex);
    std::string out;
    bool first = true;
    for (const auto& [k, v] : impl_->cookies) {
        if (!first) {
            out += "; ";
        }
        first = false;
        out += k;
        out += '=';
        out += v;
    }
    return out;
}

Result<HttpResponse> HttpClient::stream(const HttpRequest& req,
                                        const WriteSink& sink,
                                        std::stop_token stop) const {
    if (stop.stop_requested()) {
        return make_error(ErrorCode::Cancelled, "Request cancelled before start");
    }

    CurlHandlePtr curl(curl_easy_init());
    if (!curl) {
        return make_error(ErrorCode::NetworkError, "Failed to initialize libcurl handle");
    }

    HttpResponse response;
    std::vector<std::string> set_cookies;
    long parsed_status = 0;
    HeaderContext header_ctx{&response.headers, &set_cookies, &parsed_status};
    StreamContext stream_ctx{sink, stop, false, false, req.discard_error_body, &parsed_status};

    curl_easy_setopt(curl.get(), CURLOPT_URL, req.url.c_str());
    curl_easy_setopt(curl.get(), CURLOPT_NOSIGNAL, 1L);
    curl_easy_setopt(curl.get(), CURLOPT_HTTP_VERSION, CURL_HTTP_VERSION_2TLS);
    curl_easy_setopt(curl.get(), CURLOPT_ACCEPT_ENCODING, ""); // auto decompress if supported
    curl_easy_setopt(curl.get(), CURLOPT_CONNECTTIMEOUT_MS, impl_->config.connect_timeout_ms);
    curl_easy_setopt(curl.get(), CURLOPT_TIMEOUT_MS,
                     req.timeout_ms.value_or(impl_->config.timeout_ms));
    curl_easy_setopt(curl.get(), CURLOPT_LOW_SPEED_LIMIT, impl_->config.low_speed_limit);
    curl_easy_setopt(curl.get(), CURLOPT_LOW_SPEED_TIME, impl_->config.low_speed_time_sec);

    if (impl_->config.follow_redirects) {
        curl_easy_setopt(curl.get(), CURLOPT_FOLLOWLOCATION, 1L);
        curl_easy_setopt(curl.get(), CURLOPT_MAXREDIRS, static_cast<long>(impl_->config.max_redirects));
    }

    curl_easy_setopt(curl.get(), CURLOPT_SSL_VERIFYPEER, impl_->config.verify_tls ? 1L : 0L);
    curl_easy_setopt(curl.get(), CURLOPT_SSL_VERIFYHOST, impl_->config.verify_tls ? 2L : 0L);
#ifdef _WIN32
    // Windows Schannel: keep full certificate chain & hostname verification ON,
    // while tolerating unreachable/ISP-blocked OCSP/CRL revocation servers (prevents false
    // "SSL peer certificate or SSH remote key was not OK" errors on Windows!).
    long ssl_opts = 0L;
#ifdef CURLSSLOPT_BEST_EFFORT_REVOCATION
    ssl_opts |= CURLSSLOPT_BEST_EFFORT_REVOCATION;
#elif defined(CURLSSLOPT_NO_REVOKE)
    ssl_opts |= CURLSSLOPT_NO_REVOKE;
#endif
#ifdef CURLSSLOPT_NATIVE_CA
    ssl_opts |= CURLSSLOPT_NATIVE_CA;
#endif
    if (ssl_opts != 0L) {
        curl_easy_setopt(curl.get(), CURLOPT_SSL_OPTIONS, ssl_opts);
    }
#endif

    const std::string& ua = req.user_agent_override.has_value()
                                ? *req.user_agent_override
                                : impl_->config.user_agent;
    curl_easy_setopt(curl.get(), CURLOPT_USERAGENT, ua.c_str());

    std::string active_proxy_url;
    std::string active_cookie_file;
    {
        std::scoped_lock lock(impl_->cookie_mutex);
        active_proxy_url = impl_->config.proxy_url;
        active_cookie_file = impl_->config.cookie_file;
    }
    if (!active_proxy_url.empty()) {
        curl_easy_setopt(curl.get(), CURLOPT_PROXY, active_proxy_url.c_str());
    }
    // Load user-supplied Netscape cookies.txt READ-ONLY (never set CURLOPT_COOKIEJAR,
    // which would race across concurrent threads and corrupt the user's cookie file!).
    if (req.send_cookie_file && !active_cookie_file.empty()) {
        curl_easy_setopt(curl.get(), CURLOPT_COOKIEFILE, active_cookie_file.c_str());
    }

    // Method setup
    if (req.method == "HEAD") {
        curl_easy_setopt(curl.get(), CURLOPT_NOBODY, 1L);
    } else if (req.method == "POST") {
        curl_easy_setopt(curl.get(), CURLOPT_POST, 1L);
        curl_easy_setopt(curl.get(), CURLOPT_POSTFIELDS, req.body.data());
        curl_easy_setopt(curl.get(), CURLOPT_POSTFIELDSIZE_LARGE,
                         static_cast<curl_off_t>(req.body.size()));
    } else if (req.method != "GET") {
        curl_easy_setopt(curl.get(), CURLOPT_CUSTOMREQUEST, req.method.c_str());
    }

    // Headers
    curl_slist* raw_headers = nullptr;
    bool has_cookie_header = false;
    for (const auto& [k, v] : req.headers) {
        if (to_lower_ascii(k) == "cookie") {
            has_cookie_header = true;
        }
        std::string line = std::format("{}: {}", k, v);
        raw_headers = curl_slist_append(raw_headers, line.c_str());
    }
    if (req.send_cookies && !has_cookie_header) {
        if (auto ch = cookie_header(); !ch.empty()) {
            std::string line = std::format("Cookie: {}", ch);
            raw_headers = curl_slist_append(raw_headers, line.c_str());
        }
    }
    if (req.byte_range.has_value()) {
        const auto [start, end] = *req.byte_range;
        std::string range_hdr = (end == std::numeric_limits<std::uint64_t>::max())
            ? std::format("Range: bytes={}-", start)
            : std::format("Range: bytes={}-{}", start, end);
        raw_headers = curl_slist_append(raw_headers, range_hdr.c_str());
    }
    CurlSlistPtr header_list(raw_headers);
    if (header_list) {
        curl_easy_setopt(curl.get(), CURLOPT_HTTPHEADER, header_list.get());
    }

    curl_easy_setopt(curl.get(), CURLOPT_HEADERFUNCTION, header_callback);
    curl_easy_setopt(curl.get(), CURLOPT_HEADERDATA, &header_ctx);
    curl_easy_setopt(curl.get(), CURLOPT_WRITEFUNCTION, write_callback);
    curl_easy_setopt(curl.get(), CURLOPT_WRITEDATA, &stream_ctx);
    curl_easy_setopt(curl.get(), CURLOPT_NOPROGRESS, 0L);
    curl_easy_setopt(curl.get(), CURLOPT_XFERINFOFUNCTION, progress_callback);
    curl_easy_setopt(curl.get(), CURLOPT_XFERINFODATA, &stream_ctx);

    const CURLcode rc = curl_easy_perform(curl.get());

    if (stream_ctx.cancelled || stop.stop_requested()) {
        return make_error(ErrorCode::Cancelled, "Transfer cancelled");
    }

    if (rc != CURLE_OK) {
        if (rc == CURLE_OPERATION_TIMEDOUT) {
            return make_error(ErrorCode::Timeout, curl_easy_strerror(rc));
        }
        if (rc == CURLE_SSL_CONNECT_ERROR || rc == CURLE_PEER_FAILED_VERIFICATION) {
            return make_error(ErrorCode::TlsError, curl_easy_strerror(rc));
        }
        if (stream_ctx.aborted_by_sink) {
            return make_error(ErrorCode::IoError, "Write sink aborted transfer");
        }
        return make_error(ErrorCode::NetworkError,
                          std::format("libcurl error ({}): {}", static_cast<int>(rc),
                                      curl_easy_strerror(rc)));
    }

    curl_easy_getinfo(curl.get(), CURLINFO_RESPONSE_CODE, &response.status_code);
    char* eff_url = nullptr;
    if (curl_easy_getinfo(curl.get(), CURLINFO_EFFECTIVE_URL, &eff_url) == CURLE_OK && eff_url) {
        response.effective_url = eff_url;
    } else {
        response.effective_url = req.url;
    }

    if (auto cl = response.header("content-length")) {
        response.content_length = parse_uint64(*cl);
    }
    if (auto ar = response.header("accept-ranges")) {
        response.accepts_ranges = (to_lower_ascii(*ar).find("bytes") != std::string::npos);
    }
    if (response.status_code == 206) {
        response.accepts_ranges = true;
    }

    // Persist any Set-Cookie headers (only when cookies are enabled for this request)
    if (req.send_cookies) {
        for (const auto& sc : set_cookies) {
            const_cast<HttpClient*>(this)->set_cookies_from_header(sc);
        }
    }

    return response;
}

Result<HttpResponse> HttpClient::request(const HttpRequest& req, std::stop_token stop) const {
    std::string body_buffer;
    const std::size_t cap = req.max_body_bytes;
    auto res = stream(
        req,
        [&body_buffer, cap](std::span<const std::byte> chunk) -> bool {
            if (cap > 0 && body_buffer.size() + chunk.size() > cap) {
                return false;
            }
            const auto old_size = body_buffer.size();
            body_buffer.resize(old_size + chunk.size());
            std::memcpy(body_buffer.data() + old_size, chunk.data(), chunk.size());
            return true;
        },
        stop);
    if (!res) {
        return res.error();
    }
    res->body = std::move(body_buffer);
    return res;
}

Result<HttpResponse> HttpClient::get(std::string url,
                                     std::map<std::string, std::string> headers,
                                     std::stop_token stop) const {
    HttpRequest req;
    req.url = std::move(url);
    req.method = "GET";
    req.headers = std::move(headers);
    return request(req, stop);
}

Result<HttpResponse> HttpClient::post_json(std::string url,
                                           std::string json_body,
                                           std::map<std::string, std::string> headers,
                                           std::stop_token stop) const {
    HttpRequest req;
    req.url = std::move(url);
    req.method = "POST";
    req.headers = std::move(headers);
    req.headers.try_emplace("Content-Type", "application/json");
    req.body = std::move(json_body);
    return request(req, stop);
}

Result<ProbeResult> HttpClient::probe(std::string url,
                                      std::map<std::string, std::string> headers,
                                      std::stop_token stop,
                                      std::optional<std::string> user_agent_override,
                                      bool send_cookies) const {
    // First try a 1-byte Range GET (works even on CDNs that reject HEAD or omit Accept-Ranges)
    HttpRequest range_req;
    range_req.url = url;
    range_req.method = "GET";
    range_req.headers = headers;
    range_req.user_agent_override = user_agent_override;
    range_req.send_cookies = send_cookies;
    range_req.byte_range = std::pair<std::uint64_t, std::uint64_t>{0, 0};

    auto range_res = request(range_req, stop);
    if (range_res && (range_res->status_code == 206 || range_res->status_code == 200)) {
        ProbeResult pr;
        pr.status_code = range_res->status_code;
        pr.effective_url = range_res->effective_url;
        pr.content_type = range_res->header("content-type").value_or("");
        if (range_res->status_code == 206) {
            pr.supports_ranges = true;
            if (auto cr = range_res->header("content-range")) {
                pr.content_length = parse_total_from_content_range(*cr);
            }
        } else {
            pr.supports_ranges = range_res->accepts_ranges;
            pr.content_length = range_res->content_length;
        }
        return pr;
    }

    // Fallback to HEAD
    HttpRequest head_req;
    head_req.url = std::move(url);
    head_req.method = "HEAD";
    head_req.headers = std::move(headers);
    head_req.user_agent_override = std::move(user_agent_override);
    head_req.send_cookies = send_cookies;

    auto head_res = request(head_req, stop);
    if (!head_res) {
        return head_res.error();
    }

    ProbeResult pr;
    pr.status_code = head_res->status_code;
    pr.effective_url = head_res->effective_url;
    pr.content_type = head_res->header("content-type").value_or("");
    pr.content_length = head_res->content_length;
    pr.supports_ranges = head_res->accepts_ranges;
    return pr;
}

std::string HttpClient::url_decode(std::string_view input) {
    std::string out;
    out.reserve(input.size());
    auto hex_val = [](char c) -> int {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return 10 + (c - 'a');
        if (c >= 'A' && c <= 'F') return 10 + (c - 'A');
        return -1;
    };
    for (std::size_t i = 0; i < input.size(); ++i) {
        if (input[i] == '%' && i + 2 < input.size()) {
            const int hi = hex_val(input[i + 1]);
            const int lo = hex_val(input[i + 2]);
            if (hi >= 0 && lo >= 0) {
                out.push_back(static_cast<char>((hi << 4) | lo));
                i += 2;
                continue;
            }
        } else if (input[i] == '+') {
            out.push_back(' ');
            continue;
        }
        out.push_back(input[i]);
    }
    return out;
}

std::string HttpClient::url_encode(std::string_view input) {
    static constexpr char kHex[] = "0123456789ABCDEF";
    std::string out;
    out.reserve(input.size() * 3 / 2);
    for (unsigned char c : input) {
        if (std::isalnum(c) || c == '-' || c == '_' || c == '.' || c == '~') {
            out.push_back(static_cast<char>(c));
        } else {
            out.push_back('%');
            out.push_back(kHex[(c >> 4) & 0x0F]);
            out.push_back(kHex[c & 0x0F]);
        }
    }
    return out;
}

std::vector<std::pair<std::string, std::string>>
HttpClient::parse_query_string(std::string_view query) {
    std::vector<std::pair<std::string, std::string>> params;
    std::size_t pos = 0;
    while (pos < query.size()) {
        const auto amp = query.find('&', pos);
        const auto token = (amp == std::string_view::npos)
                               ? query.substr(pos)
                               : query.substr(pos, amp - pos);
        if (!token.empty()) {
            const auto eq = token.find('=');
            if (eq == std::string_view::npos) {
                params.emplace_back(url_decode(token), "");
            } else {
                params.emplace_back(url_decode(token.substr(0, eq)),
                                    url_decode(token.substr(eq + 1)));
            }
        }
        if (amp == std::string_view::npos) {
            break;
        }
        pos = amp + 1;
    }
    return params;
}

std::string HttpClient::replace_or_add_query_param(std::string_view url,
                                                   std::string_view key,
                                                   std::string_view value) {
    const auto qpos = url.find('?');
    if (qpos == std::string_view::npos) {
        return std::format("{}?{}={}", url, url_encode(key), url_encode(value));
    }

    const auto base = url.substr(0, qpos);
    const auto query = url.substr(qpos + 1);
    auto params = parse_query_string(query);

    bool replaced = false;
    for (auto& [k, v] : params) {
        if (k == key) {
            v = std::string(value);
            replaced = true;
            break;
        }
    }
    if (!replaced) {
        params.emplace_back(std::string(key), std::string(value));
    }

    std::string out(base);
    out.push_back('?');
    for (std::size_t i = 0; i < params.size(); ++i) {
        if (i > 0) out.push_back('&');
        out += url_encode(params[i].first);
        out.push_back('=');
        out += url_encode(params[i].second);
    }
    return out;
}

} // namespace media::core
