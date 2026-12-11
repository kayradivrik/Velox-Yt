#pragma once

#include "core/result.hpp"

#include <chrono>
#include <memory>
#include <string>
#include <string_view>

namespace media::core {

class SignatureDecipherer {
public:
    explicit SignatureDecipherer(std::chrono::milliseconds eval_timeout = std::chrono::milliseconds{3000});
    ~SignatureDecipherer();

    SignatureDecipherer(const SignatureDecipherer&) = delete;
    SignatureDecipherer& operator=(const SignatureDecipherer&) = delete;
    SignatureDecipherer(SignatureDecipherer&&) noexcept;
    SignatureDecipherer& operator=(SignatureDecipherer&&) noexcept;

    // Parse YouTube player JS (base.js) and compile decipher + n-transform functions into QuickJS
    [[nodiscard]] Result<void> load_player_script(std::string_view player_js);

    [[nodiscard]] bool has_signature_decipher() const noexcept;
    [[nodiscard]] bool has_n_transform() const noexcept;

    // Execute compiled JS functions in QuickJS sandbox
    [[nodiscard]] Result<std::string> decipher_signature(std::string_view obfuscated_sig) const;
    [[nodiscard]] Result<std::string> decipher_n_param(std::string_view n_value) const;

    // Resolve a full YouTube signatureCipher query string ("s=...&sp=sig&url=...")
    [[nodiscard]] Result<std::string> resolve_signature_cipher(std::string_view signature_cipher) const;

    // Resolve or transform the `n` query parameter on an already-built stream URL
    [[nodiscard]] Result<std::string> transform_stream_url_n(std::string_view url) const;

    // Low-level sandboxed JS evaluation (returns string representation of result)
    [[nodiscard]] Result<std::string> eval_string(std::string_view script) const;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace media::core
