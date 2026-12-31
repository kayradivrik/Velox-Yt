#include "core/decipher.hpp"
#include "core/http_client.hpp"

#include <quickjs.h>

#include <atomic>
#include <chrono>
#include <format>
#include <mutex>
#include <optional>
#include <regex>
#include <string>
#include <vector>

namespace media::core {

namespace {

struct JsRuntimeDeleter {
    void operator()(JSRuntime* rt) const noexcept {
        if (rt) {
            JS_FreeRuntime(rt);
        }
    }
};

struct JsContextDeleter {
    void operator()(JSContext* ctx) const noexcept {
        if (ctx) {
            JS_FreeContext(ctx);
        }
    }
};

using JsRuntimePtr = std::unique_ptr<JSRuntime, JsRuntimeDeleter>;
using JsContextPtr = std::unique_ptr<JSContext, JsContextDeleter>;

struct InterruptState {
    std::chrono::steady_clock::time_point deadline;
    bool timed_out{false};
};

int js_interrupt_handler(JSRuntime*, void* opaque) {
    auto* state = static_cast<InterruptState*>(opaque);
    if (state && std::chrono::steady_clock::now() > state->deadline) {
        state->timed_out = true;
        return 1;
    }
    return 0;
}

std::string js_exception_to_string(JSContext* ctx) {
    JSValue exc = JS_GetException(ctx);
    const char* cstr = JS_ToCString(ctx, exc);
    std::string msg = cstr ? cstr : "Unknown QuickJS exception";
    if (cstr) {
        JS_FreeCString(ctx, cstr);
    }
    JS_FreeValue(ctx, exc);
    return msg;
}

std::string js_escape_string_literal(std::string_view s) {
    std::string out;
    out.reserve(s.size() + 8);
    out.push_back('"');
    for (char c : s) {
        switch (c) {
            case '\\': out += "\\\\"; break;
            case '"':  out += "\\\""; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:   out.push_back(c); break;
        }
    }
    out.push_back('"');
    return out;
}

// Extract balanced block starting at open_brace_pos ('{') accounting for strings and escapes
std::optional<std::string> extract_balanced_braces(std::string_view src, std::size_t open_pos) {
    if (open_pos >= src.size() || src[open_pos] != '{') {
        return std::nullopt;
    }
    int depth = 0;
    bool in_single = false;
    bool in_double = false;
    bool in_template = false;
    bool escaped = false;

    for (std::size_t i = open_pos; i < src.size(); ++i) {
        const char c = src[i];
        if (escaped) {
            escaped = false;
            continue;
        }
        if (in_single) {
            if (c == '\\') escaped = true;
            else if (c == '\'') in_single = false;
            continue;
        }
        if (in_double) {
            if (c == '\\') escaped = true;
            else if (c == '"') in_double = false;
            continue;
        }
        if (in_template) {
            if (c == '\\') escaped = true;
            else if (c == '`') in_template = false;
            continue;
        }

        if (c == '\'') in_single = true;
        else if (c == '"') in_double = true;
        else if (c == '`') in_template = true;
        else if (c == '{') ++depth;
        else if (c == '}') {
            --depth;
            if (depth == 0) {
                return std::string(src.substr(open_pos, i - open_pos + 1));
            }
        }
    }
    return std::nullopt;
}

std::string regex_escape(std::string_view s) {
    static constexpr std::string_view kSpecial = R"(\.^$|()[]{}*+?)";
    std::string out;
    out.reserve(s.size() * 2);
    for (char c : s) {
        if (kSpecial.find(c) != std::string_view::npos) {
            out.push_back('\\');
        }
        out.push_back(c);
    }
    return out;
}

// Locate YouTube signature decipher function & helper object in base.js
std::optional<std::string> extract_signature_decipher_snippet(std::string_view js) {
    // Common patterns in YouTube base.js that invoke the signature decipher function:
    // e.g. c && (c = Xy(decodeURIComponent(c)))  or  b.set("alr","yes");c&&(c=Xy(decodeURIComponent(c)))
    static const std::vector<std::regex> kCallPatterns = {
        std::regex(R"(\b[cs]\s*&&\s*[adf]\.set\([^,]+\s*,\s*encodeURIComponent\(([a-zA-Z0-9$]+)\()"),
        std::regex(R"(\b[a-zA-Z0-9]+\s*&&\s*[a-zA-Z0-9]+\.set\([^,]+\s*,\s*encodeURIComponent\(([a-zA-Z0-9$]+)\()"),
        std::regex(R"(\bm=([a-zA-Z0-9$]{2,})\(decodeURIComponent\(h\.s\)\))"),
        std::regex(R"(\bc\s*&&\s*\(c=([a-zA-Z0-9$]{2,})\(decodeURIComponent\(c\)\)\))"),
        std::regex(R"((?:\b|[^a-zA-Z0-9$])([a-zA-Z0-9$]{2,})\s*=\s*function\(\s*a\s*\)\s*\{\s*a\s*=\s*a\.split\(\s*""\s*\))")
    };

    std::string js_str(js);
    std::string func_name;
    std::smatch match;
    for (const auto& pat : kCallPatterns) {
        if (std::regex_search(js_str, match, pat) && match.size() >= 2) {
            func_name = match[1].str();
            break;
        }
    }
    if (func_name.empty()) {
        return std::nullopt;
    }

    const std::string esc = regex_escape(func_name);
    // Find function definition: var fn=function(a){...} or fn=function(a){...} or function fn(a){...}
    const std::vector<std::regex> def_patterns = {
        std::regex(std::format(R"((?:var\s+|const\s+|let\s+|[,;\n])({})\s*=\s*function\s*\(([a-zA-Z0-9_$]+)\)\s*\{{)", esc)),
        std::regex(std::format(R"(function\s+({})\s*\(([a-zA-Z0-9_$]+)\)\s*\{{)", esc))
    };

    std::size_t brace_pos = std::string::npos;
    std::string arg_name = "a";
    for (const auto& pat : def_patterns) {
        if (std::regex_search(js_str, match, pat)) {
            arg_name = match[2].str();
            brace_pos = static_cast<std::size_t>(match.position(0) + match.length(0) - 1);
            break;
        }
    }
    if (brace_pos == std::string::npos) {
        return std::nullopt;
    }

    auto body_opt = extract_balanced_braces(js, brace_pos);
    if (!body_opt) {
        return std::nullopt;
    }

    // Find helper object referenced inside the function body, e.g. `Xy.ab(a, 12)`
    std::string helper_def;
    std::regex helper_ref_pat(R"([;\n\r]\s*([a-zA-Z0-9_$]{2,})\.[a-zA-Z0-9_$]{2,}\()");
    for (auto it = std::sregex_iterator(body_opt->begin(), body_opt->end(), helper_ref_pat);
         it != std::sregex_iterator(); ++it) {
        const std::string helper_name = (*it)[1].str();
        if (helper_name == arg_name || helper_name == "a") continue;
        const std::string esc_helper = regex_escape(helper_name);
        std::regex helper_obj_pat(std::format(R"(var\s+{}\s*=\s*\{{)", esc_helper));
        if (std::regex_search(js_str, match, helper_obj_pat)) {
            const std::size_t h_brace = static_cast<std::size_t>(match.position(0) + match.length(0) - 1);
            if (auto h_body = extract_balanced_braces(js, h_brace)) {
                helper_def = std::format("var {} = {};\n", helper_name, *h_body);
                break;
            }
        }
    }

    return std::format(
        "{}function __media_decipher_sig({}) {}\n",
        helper_def, arg_name, *body_opt);
}

// Locate YouTube `n`-parameter transform function in base.js
std::optional<std::string> extract_n_transform_snippet(std::string_view js) {
    // Look for the distinctive `enhanced_except_` marker inside the n-transform function
    const auto marker = js.find("enhanced_except_");
    if (marker == std::string_view::npos) {
        return std::nullopt;
    }

    // Search backwards from marker for `function(`
    const std::size_t search_start = (marker > 12000) ? (marker - 12000) : 0;
    const auto window = js.substr(search_start, marker - search_start);

    // Find the outermost `function(x){` preceding `enhanced_except_` that contains `.split("")`
    std::size_t fn_pos = window.rfind("function(");
    while (fn_pos != std::string_view::npos) {
        const std::size_t abs_fn = search_start + fn_pos;
        const std::size_t open_brace = js.find('{', abs_fn);
        if (open_brace != std::string_view::npos && open_brace < marker) {
            if (auto body = extract_balanced_braces(js, open_brace)) {
                if (open_brace + body->size() > marker) {
                    // Extract parameter name between '(' and ')'
                    const std::size_t lparen = js.find('(', abs_fn);
                    const std::size_t rparen = js.find(')', lparen);
                    if (lparen != std::string_view::npos && rparen != std::string_view::npos &&
                        rparen < open_brace) {
                        const auto param = js.substr(lparen + 1, rparen - lparen - 1);
                        return std::format("function __media_decipher_n({}) {}\n", param, *body);
                    }
                }
            }
        }
        if (fn_pos == 0) break;
        fn_pos = window.rfind("function(", fn_pos - 1);
    }

    return std::nullopt;
}

} // namespace

struct SignatureDecipherer::Impl {
    JsRuntimePtr runtime;
    JsContextPtr context;
    std::chrono::milliseconds timeout;
    mutable std::mutex mutex;
    bool has_sig{false};
    bool has_n{false};

    explicit Impl(std::chrono::milliseconds eval_timeout)
        : runtime(JS_NewRuntime()),
          context(runtime ? JS_NewContext(runtime.get()) : nullptr),
          timeout(eval_timeout) {
        if (runtime) {
            JS_SetMemoryLimit(runtime.get(), 64 * 1024 * 1024); // 64 MB sandbox cap
            JS_SetMaxStackSize(runtime.get(), 1024 * 1024);    // 1 MB stack cap
        }
    }

    Result<std::string> eval_locked(std::string_view code, const char* filename) const {
        if (!runtime || !context) {
            return make_error(ErrorCode::JsRuntimeError, "QuickJS runtime not initialized");
        }

        InterruptState interrupt{std::chrono::steady_clock::now() + timeout, false};
        JS_SetInterruptHandler(runtime.get(), js_interrupt_handler, &interrupt);

        // QuickJS requires input[input_len] == '\0'; copy string_view into null-terminated buffer!
        const std::string code_buf(code);
        JSValue val = JS_Eval(context.get(), code_buf.c_str(), code_buf.size(), filename, JS_EVAL_TYPE_GLOBAL);

        JS_SetInterruptHandler(runtime.get(), nullptr, nullptr);

        if (interrupt.timed_out) {
            JS_FreeValue(context.get(), val);
            return make_error(ErrorCode::Timeout, "QuickJS evaluation timed out");
        }

        if (JS_IsException(val)) {
            JS_FreeValue(context.get(), val);
            return make_error(ErrorCode::JsRuntimeError, js_exception_to_string(context.get()));
        }

        std::string result;
        if (!JS_IsUndefined(val) && !JS_IsNull(val)) {
            const char* cstr = JS_ToCString(context.get(), val);
            if (cstr) {
                result = cstr;
                JS_FreeCString(context.get(), cstr);
            }
        }
        JS_FreeValue(context.get(), val);
        return result;
    }
};

SignatureDecipherer::SignatureDecipherer(std::chrono::milliseconds eval_timeout)
    : impl_(std::make_unique<Impl>(eval_timeout)) {}

SignatureDecipherer::~SignatureDecipherer() = default;
SignatureDecipherer::SignatureDecipherer(SignatureDecipherer&&) noexcept = default;
SignatureDecipherer& SignatureDecipherer::operator=(SignatureDecipherer&&) noexcept = default;

Result<void> SignatureDecipherer::load_player_script(std::string_view player_js) {
    std::scoped_lock lock(impl_->mutex);
    impl_->has_sig = false;
    impl_->has_n = false;

    if (auto sig_snippet = extract_signature_decipher_snippet(player_js)) {
        auto res = impl_->eval_locked(*sig_snippet, "<yt_sig_decipher>");
        if (res) {
            impl_->has_sig = true;
        }
    }

    if (auto n_snippet = extract_n_transform_snippet(player_js)) {
        auto res = impl_->eval_locked(*n_snippet, "<yt_n_transform>");
        if (res) {
            impl_->has_n = true;
        }
    }

    if (!impl_->has_sig && !impl_->has_n) {
        return make_error(ErrorCode::DecipherError,
                          "Could not locate signature or n-transform functions in player script");
    }
    return ok();
}

bool SignatureDecipherer::has_signature_decipher() const noexcept {
    return impl_->has_sig;
}

bool SignatureDecipherer::has_n_transform() const noexcept {
    return impl_->has_n;
}

Result<std::string> SignatureDecipherer::decipher_signature(std::string_view obfuscated_sig) const {
    std::scoped_lock lock(impl_->mutex);
    if (!impl_->has_sig) {
        return make_error(ErrorCode::DecipherError, "Signature decipher function not loaded");
    }
    const std::string call = std::format("__media_decipher_sig({})",
                                         js_escape_string_literal(obfuscated_sig));
    return impl_->eval_locked(call, "<decipher_sig>");
}

Result<std::string> SignatureDecipherer::decipher_n_param(std::string_view n_value) const {
    std::scoped_lock lock(impl_->mutex);
    if (!impl_->has_n) {
        return make_error(ErrorCode::DecipherError, "n-transform function not loaded");
    }
    const std::string call = std::format("__media_decipher_n({})",
                                         js_escape_string_literal(n_value));
    return impl_->eval_locked(call, "<decipher_n>");
}

Result<std::string> SignatureDecipherer::resolve_signature_cipher(std::string_view signature_cipher) const {
    auto params = HttpClient::parse_query_string(signature_cipher);
    std::string url;
    std::string s;
    std::string sp = "signature";

    for (const auto& [k, v] : params) {
        if (k == "url") url = v;
        else if (k == "s") s = v;
        else if (k == "sp" && !v.empty()) sp = v;
    }

    if (url.empty()) {
        return make_error(ErrorCode::DecipherError, "signatureCipher missing 'url' parameter");
    }

    if (!s.empty()) {
        auto sig = decipher_signature(s);
        if (!sig) {
            return sig.error();
        }
        url = HttpClient::replace_or_add_query_param(url, sp, *sig);
    }

    return transform_stream_url_n(url);
}

Result<std::string> SignatureDecipherer::transform_stream_url_n(std::string_view url) const {
    if (!impl_->has_n) {
        return std::string(url);
    }
    const auto qpos = url.find('?');
    if (qpos == std::string_view::npos) {
        return std::string(url);
    }
    auto params = HttpClient::parse_query_string(url.substr(qpos + 1));
    for (const auto& [k, v] : params) {
        if (k == "n" && !v.empty()) {
            auto transformed = decipher_n_param(v);
            if (transformed && !transformed->empty()) {
                return HttpClient::replace_or_add_query_param(url, "n", *transformed);
            }
            break;
        }
    }
    return std::string(url);
}

Result<std::string> SignatureDecipherer::eval_string(std::string_view script) const {
    std::scoped_lock lock(impl_->mutex);
    return impl_->eval_locked(script, "<eval>");
}

} // namespace media::core
