#pragma once

#include <cstdint>
#include <format>
#include <string>
#include <utility>
#include <variant>

namespace media::core {

enum class ErrorCode : std::uint16_t {
    Ok = 0,
    InvalidArgument,
    NetworkError,
    HttpError,
    TlsError,
    Timeout,
    ParseError,
    ExtractionFailed,
    DrmProtected,
    DecipherError,
    JsRuntimeError,
    IoError,
    MuxerError,
    Cancelled,
    UnsupportedFormat,
    NotFound
};

struct Error {
    ErrorCode code{ErrorCode::NetworkError};
    std::string message;
    long http_status{0};

    [[nodiscard]] std::string to_string() const {
        if (http_status != 0) {
            return std::format("[HTTP {}] {}", http_status, message);
        }
        return message;
    }
};

template <typename T, typename E = Error>
class Result {
public:
    Result(T value) : storage_(std::in_place_index<0>, std::move(value)) {}
    Result(E error) : storage_(std::in_place_index<1>, std::move(error)) {}

    [[nodiscard]] bool has_value() const noexcept { return storage_.index() == 0; }
    [[nodiscard]] explicit operator bool() const noexcept { return has_value(); }

    [[nodiscard]] T& value() & { return std::get<0>(storage_); }
    [[nodiscard]] const T& value() const& { return std::get<0>(storage_); }
    [[nodiscard]] T&& value() && { return std::get<0>(std::move(storage_)); }

    [[nodiscard]] E& error() & { return std::get<1>(storage_); }
    [[nodiscard]] const E& error() const& { return std::get<1>(storage_); }
    [[nodiscard]] E&& error() && { return std::get<1>(std::move(storage_)); }

    [[nodiscard]] T* operator->() { return &std::get<0>(storage_); }
    [[nodiscard]] const T* operator->() const { return &std::get<0>(storage_); }
    [[nodiscard]] T& operator*() & { return std::get<0>(storage_); }
    [[nodiscard]] const T& operator*() const& { return std::get<0>(storage_); }

private:
    std::variant<T, E> storage_;
};

template <typename E>
class Result<void, E> {
public:
    Result() : has_value_(true) {}
    Result(E error) : has_value_(false), error_(std::move(error)) {}

    [[nodiscard]] bool has_value() const noexcept { return has_value_; }
    [[nodiscard]] explicit operator bool() const noexcept { return has_value_; }

    [[nodiscard]] E& error() & { return error_; }
    [[nodiscard]] const E& error() const& { return error_; }
    [[nodiscard]] E&& error() && { return std::move(error_); }

private:
    bool has_value_{true};
    E error_{};
};

inline Result<void> ok() {
    return Result<void>{};
}

inline Error make_error(ErrorCode code, std::string message, long http_status = 0) {
    return Error{code, std::move(message), http_status};
}

} // namespace media::core
