#include "gui/velox_app.hpp"

#include <nlohmann/json.hpp>
#include <stb_image.h>

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstring>
#include <ctime>
#include <format>
#include <fstream>
#include <regex>

namespace media::gui {

namespace {

std::string sv_fmt_mmss(std::uint64_t sec) {
    const auto h = sec / 3600;
    const auto m = (sec % 3600) / 60;
    const auto s = sec % 60;
    if (h > 0) return std::format("{}:{:02}:{:02}", h, m, s);
    return std::format("{}:{:02}", m, s);
}

std::string sv_fmt_bytes_short(std::uint64_t b) {
    if (b >= 1024ULL * 1024ULL * 1024ULL) return std::format("{:.1f} GB", static_cast<double>(b) / (1024.0 * 1024.0 * 1024.0));
    if (b >= 1024ULL * 1024ULL) return std::format("{:.1f} MB", static_cast<double>(b) / (1024.0 * 1024.0));
    if (b >= 1024ULL) return std::format("{:.0f} KB", static_cast<double>(b) / 1024.0);
    return std::format("{} B", b);
}

// Handcrafted crisp monochrome vector icons (Zero ASCII pseudo-icons like >, <3, +Q!)
enum class StudioIcon : std::uint8_t {
    Play,
    Pause,
    HeartOutline,
    HeartFilled,
    QueueAdd,
    Download,
    Prev,
    Next,
    Shuffle,
    Repeat,
    RepeatOne,
    Lyrics,
    QueueList,
    Eq,
    More,
    Folder,
    Close
};

void draw_studio_glyph(ImDrawList* dl, ImVec2 c, StudioIcon icon, ImU32 col, float s = 1.0f) {
    const float t = 1.55f * s;
    switch (icon) {
        case StudioIcon::Play: {
            const float ox = 1.1f * s;
            dl->AddTriangleFilled(
                ImVec2(c.x - 4.0f * s + ox, c.y - 5.2f * s),
                ImVec2(c.x - 4.0f * s + ox, c.y + 5.2f * s),
                ImVec2(c.x + 5.2f * s + ox, c.y),
                col);
            break;
        }
        case StudioIcon::Pause: {
            dl->AddRectFilled(ImVec2(c.x - 4.2f * s, c.y - 5.2f * s),
                              ImVec2(c.x - 1.4f * s, c.y + 5.2f * s), col, 1.2f);
            dl->AddRectFilled(ImVec2(c.x + 1.4f * s, c.y - 5.2f * s),
                              ImVec2(c.x + 4.2f * s, c.y + 5.2f * s), col, 1.2f);
            break;
        }
        case StudioIcon::HeartFilled:
        case StudioIcon::HeartOutline: {
            const bool fill = (icon == StudioIcon::HeartFilled);
            const float r = 3.1f * s;
            const ImVec2 l(c.x - 2.6f * s, c.y - 1.5f * s);
            const ImVec2 rr(c.x + 2.6f * s, c.y - 1.5f * s);
            const ImVec2 tip(c.x, c.y + 5.4f * s);
            if (fill) {
                dl->AddCircleFilled(l, r, col, 14);
                dl->AddCircleFilled(rr, r, col, 14);
                dl->AddTriangleFilled(ImVec2(c.x - 5.3f * s, c.y - 0.5f * s),
                                      ImVec2(c.x + 5.3f * s, c.y - 0.5f * s), tip, col);
            } else {
                const ImVec2 pts[7] = {
                    ImVec2(c.x, c.y - 2.4f * s),
                    ImVec2(c.x - 2.8f * s, c.y - 4.6f * s),
                    ImVec2(c.x - 5.6f * s, c.y - 1.6f * s),
                    tip,
                    ImVec2(c.x + 5.6f * s, c.y - 1.6f * s),
                    ImVec2(c.x + 2.8f * s, c.y - 4.6f * s),
                    ImVec2(c.x, c.y - 2.4f * s)
                };
                dl->AddPolyline(pts, 7, col, ImDrawFlags_None, t);
            }
            break;
        }
        case StudioIcon::QueueAdd: {
            dl->AddLine(ImVec2(c.x - 5.5f * s, c.y - 3.8f * s), ImVec2(c.x + 2.5f * s, c.y - 3.8f * s), col, t);
            dl->AddLine(ImVec2(c.x - 5.5f * s, c.y), ImVec2(c.x + 1.5f * s, c.y), col, t);
            dl->AddLine(ImVec2(c.x - 5.5f * s, c.y + 3.8f * s), ImVec2(c.x - 0.5f * s, c.y + 3.8f * s), col, t);
            dl->AddLine(ImVec2(c.x + 3.2f * s, c.y + 0.5f * s), ImVec2(c.x + 3.2f * s, c.y + 6.0f * s), col, t);
            dl->AddLine(ImVec2(c.x + 0.5f * s, c.y + 3.2f * s), ImVec2(c.x + 6.0f * s, c.y + 3.2f * s), col, t);
            break;
        }
        case StudioIcon::Download: {
            dl->AddLine(ImVec2(c.x, c.y - 5.2f * s), ImVec2(c.x, c.y + 2.2f * s), col, t);
            dl->AddLine(ImVec2(c.x - 3.2f * s, c.y - 0.8f * s), ImVec2(c.x, c.y + 2.5f * s), col, t);
            dl->AddLine(ImVec2(c.x + 3.2f * s, c.y - 0.8f * s), ImVec2(c.x, c.y + 2.5f * s), col, t);
            dl->AddLine(ImVec2(c.x - 5.0f * s, c.y + 5.2f * s), ImVec2(c.x + 5.0f * s, c.y + 5.2f * s), col, t);
            break;
        }
        case StudioIcon::Prev: {
            dl->AddRectFilled(ImVec2(c.x - 5.4f * s, c.y - 4.6f * s), ImVec2(c.x - 3.6f * s, c.y + 4.6f * s), col, 0.8f);
            dl->AddTriangleFilled(ImVec2(c.x - 3.0f * s, c.y),
                                  ImVec2(c.x + 4.8f * s, c.y - 4.8f * s),
                                  ImVec2(c.x + 4.8f * s, c.y + 4.8f * s), col);
            break;
        }
        case StudioIcon::Next: {
            dl->AddTriangleFilled(ImVec2(c.x + 3.0f * s, c.y),
                                  ImVec2(c.x - 4.8f * s, c.y - 4.8f * s),
                                  ImVec2(c.x - 4.8f * s, c.y + 4.8f * s), col);
            dl->AddRectFilled(ImVec2(c.x + 3.6f * s, c.y - 4.6f * s), ImVec2(c.x + 5.4f * s, c.y + 4.6f * s), col, 0.8f);
            break;
        }
        case StudioIcon::Shuffle: {
            dl->AddLine(ImVec2(c.x - 5.5f * s, c.y - 3.5f * s), ImVec2(c.x + 5.0f * s, c.y + 3.5f * s), col, t);
            dl->AddLine(ImVec2(c.x - 5.5f * s, c.y + 3.5f * s), ImVec2(c.x + 5.0f * s, c.y - 3.5f * s), col, t);
            dl->AddLine(ImVec2(c.x + 2.4f * s, c.y - 4.2f * s), ImVec2(c.x + 5.2f * s, c.y - 3.6f * s), col, t);
            dl->AddLine(ImVec2(c.x + 2.4f * s, c.y + 4.2f * s), ImVec2(c.x + 5.2f * s, c.y + 3.6f * s), col, t);
            break;
        }
        case StudioIcon::Repeat:
        case StudioIcon::RepeatOne: {
            dl->AddRect(ImVec2(c.x - 5.5f * s, c.y - 3.6f * s), ImVec2(c.x + 5.5f * s, c.y + 3.6f * s), col, 3.0f, 0, t);
            if (icon == StudioIcon::RepeatOne) {
                dl->AddCircleFilled(ImVec2(c.x, c.y), 1.8f * s, col, 10);
            }
            break;
        }
        case StudioIcon::Lyrics: {
            dl->AddLine(ImVec2(c.x - 5.2f * s, c.y - 3.6f * s), ImVec2(c.x + 5.2f * s, c.y - 3.6f * s), col, t);
            dl->AddLine(ImVec2(c.x - 5.2f * s, c.y), ImVec2(c.x + 3.0f * s, c.y), col, t);
            dl->AddLine(ImVec2(c.x - 5.2f * s, c.y + 3.6f * s), ImVec2(c.x + 4.4f * s, c.y + 3.6f * s), col, t);
            break;
        }
        case StudioIcon::QueueList: {
            for (int k = -1; k <= 1; ++k) {
                const float y = c.y + static_cast<float>(k) * 3.6f * s;
                dl->AddCircleFilled(ImVec2(c.x - 4.8f * s, y), 1.2f * s, col, 8);
                dl->AddLine(ImVec2(c.x - 1.8f * s, y), ImVec2(c.x + 5.4f * s, y), col, t);
            }
            break;
        }
        case StudioIcon::Eq: {
            dl->AddRectFilled(ImVec2(c.x - 5.0f * s, c.y - 1.0f * s), ImVec2(c.x - 2.8f * s, c.y + 5.0f * s), col, 1.0f);
            dl->AddRectFilled(ImVec2(c.x - 1.1f * s, c.y - 5.2f * s), ImVec2(c.x + 1.1f * s, c.y + 5.0f * s), col, 1.0f);
            dl->AddRectFilled(ImVec2(c.x + 2.8f * s, c.y - 2.8f * s), ImVec2(c.x + 5.0f * s, c.y + 5.0f * s), col, 1.0f);
            break;
        }
        case StudioIcon::More: {
            dl->AddCircleFilled(ImVec2(c.x - 4.2f * s, c.y), 1.4f * s, col, 10);
            dl->AddCircleFilled(ImVec2(c.x, c.y), 1.4f * s, col, 10);
            dl->AddCircleFilled(ImVec2(c.x + 4.2f * s, c.y), 1.4f * s, col, 10);
            break;
        }
        case StudioIcon::Folder: {
            dl->AddRect(ImVec2(c.x - 5.6f * s, c.y - 3.0f * s), ImVec2(c.x + 5.6f * s, c.y + 4.5f * s), col, 1.5f, 0, t);
            dl->AddLine(ImVec2(c.x - 5.4f * s, c.y - 4.6f * s), ImVec2(c.x - 0.8f * s, c.y - 4.6f * s), col, t);
            break;
        }
        case StudioIcon::Close: {
            dl->AddLine(ImVec2(c.x - 4.2f * s, c.y - 4.2f * s), ImVec2(c.x + 4.2f * s, c.y + 4.2f * s), col, t);
            dl->AddLine(ImVec2(c.x + 4.2f * s, c.y - 4.2f * s), ImVec2(c.x - 4.2f * s, c.y + 4.2f * s), col, t);
            break;
        }
    }
}

bool draw_studio_icon_btn(const char* id,
                          StudioIcon icon,
                          float size,
                          const MonochromePalette& pal,
                          bool primary_circle = false,
                          bool active_accent = false,
                          const char* tooltip = nullptr) {
    const ImVec2 p = ImGui::GetCursorScreenPos();
    ImGui::InvisibleButton(id, ImVec2(size, size));
    const bool hov = ImGui::IsItemHovered();
    const bool clicked = ImGui::IsItemClicked();
    ImDrawList* dl = ImGui::GetWindowDrawList();
    const ImVec2 c(p.x + size * 0.5f, p.y + size * 0.5f);

    if (primary_circle) {
        dl->AddCircleFilled(c, size * 0.5f, to_u32(hov ? pal.accent_bg_hover : pal.accent_bg), 28);
        draw_studio_glyph(dl, c, icon, to_u32(pal.accent_fg), size / 32.0f);
    } else {
        if (hov) {
            dl->AddRectFilled(p, ImVec2(p.x + size, p.y + size), to_u32(pal.bg_surface_hover), size * 0.30f);
        }
        const ImU32 col = active_accent
            ? to_u32(pal.accent_bg)
            : to_u32(hov ? pal.text_primary : pal.text_secondary);
        draw_studio_glyph(dl, c, icon, col, size / 32.0f);
    }
    if (hov && tooltip) {
        ImGui::SetTooltip("%s", tooltip);
    }
    return clicked;
}

bool draw_borderless_chip(const char* label, bool active, const MonochromePalette& pal, float height = 30.0f) {
    const ImVec2 tsz = ImGui::CalcTextSize(label);
    const float w = tsz.x + 24.0f;
    const ImVec2 p = ImGui::GetCursorScreenPos();
    ImGui::InvisibleButton(label, ImVec2(w, height));
    const bool hov = ImGui::IsItemHovered();
    const bool clicked = ImGui::IsItemClicked();
    ImDrawList* dl = ImGui::GetWindowDrawList();

    ImVec4 bg = active
        ? (hov ? pal.accent_bg_hover : pal.accent_bg)
        : (hov ? pal.bg_surface_hover
               : ImVec4(pal.text_primary.x, pal.text_primary.y, pal.text_primary.z, pal.is_dark ? 0.06f : 0.05f));
    dl->AddRectFilled(p, ImVec2(p.x + w, p.y + height), to_u32(bg), height * 0.5f);
    dl->AddText(ImVec2(p.x + 12.0f, p.y + (height - tsz.y) * 0.5f),
                to_u32(active ? pal.accent_fg : (hov ? pal.text_primary : pal.text_secondary)),
                label);
    return clicked;
}

std::string sv_to_lower(std::string_view s) {
    std::string out;
    out.reserve(s.size());
    for (unsigned char c : s) out.push_back(static_cast<char>(std::tolower(c)));
    return out;
}

std::string sv_truncate(const std::string& s, std::size_t max_chars) {
    if (s.size() <= max_chars) return s;
    std::size_t cut = max_chars;
    while (cut > 0 && (static_cast<unsigned char>(s[cut]) & 0xC0) == 0x80) --cut;
    return s.substr(0, cut) + "...";
}

std::string extract_yt_id_from_url(std::string_view url) {
    static const std::regex kRe(R"((?:v=|youtu\.be/|shorts/|embed/)([A-Za-z0-9_-]{11}))");
    std::match_results<std::string_view::const_iterator> m;
    if (std::regex_search(url.begin(), url.end(), m, kRe)) {
        return m[1].str();
    }
    return {};
}

std::string time_of_day_greeting(bool is_tr) {
    const auto now = std::chrono::system_clock::now();
    const std::time_t tt = std::chrono::system_clock::to_time_t(now);
    std::tm tm_local{};
#ifdef _WIN32
    localtime_s(&tm_local, &tt);
#else
    localtime_r(&tt, &tm_local);
#endif
    const int h = tm_local.tm_hour;
    if (is_tr) {
        if (h >= 5 && h < 12) return "Günaydın";
        if (h >= 12 && h < 18) return "İyi Günler";
        if (h >= 18 && h < 22) return "İyi Akşamlar";
        return "İyi Geceler";
    }
    if (h >= 5 && h < 12) return "Good Morning";
    if (h >= 12 && h < 18) return "Good Afternoon";
    if (h >= 18 && h < 22) return "Good Evening";
    return "Good Night";
}

bool is_tr_lang() {
    return core::I18n::instance().language() == core::Language::Tr;
}

struct MoodDef {
    const char* label_tr;
    const char* label_en;
    const char* query;
};

constexpr std::array<MoodDef, 9> kMoods = {{
    {"Sana Özel",     "For You",        ""},
    {"Türkçe Hit",    "Turkish Hits",   "türkçe en çok dinlenen şarkılar 2025 2026"},
    {"Rap & Hip-Hop", "Rap & Hip-Hop",  "türkçe rap hip hop hit şarkılar"},
    {"Chill & Lo-Fi", "Chill & Lo-Fi",  "lofi chill beats indie acoustic"},
    {"Spor",          "Workout",        "workout gym phonk hip hop motivation music"},
    {"Rock",          "Rock",           "türkçe rock alternatif şarkılar"},
    {"Phonk",         "Phonk",          "drift phonk brazilian phonk bass"},
    {"Akustik",       "Acoustic",       "türkçe akustik gitar canlı şarkılar"},
    {"90'lar",        "90s Classics",   "90lar türkçe pop rock klasikleri"}
}};

// Compute dominant vibrant RGB color from JPEG/PNG bytes (for Adaptive Cover Accent)
std::array<float, 3> compute_dominant_rgb(const std::vector<std::uint8_t>& bytes) {
    std::array<float, 3> fallback{0.863f, 0.149f, 0.149f};
    if (bytes.empty()) return fallback;
    int w = 0, h = 0, ch = 0;
    unsigned char* img = stbi_load_from_memory(
        bytes.data(), static_cast<int>(bytes.size()), &w, &h, &ch, 3);
    if (!img || w <= 0 || h <= 0) {
        if (img) stbi_image_free(img);
        return fallback;
    }
    double r_sum = 0.0, g_sum = 0.0, b_sum = 0.0, w_sum = 0.0;
    const int step_x = std::max(1, w / 28);
    const int step_y = std::max(1, h / 28);
    for (int y = 0; y < h; y += step_y) {
        for (int x = 0; x < w; x += step_x) {
            const unsigned char* p = img + (y * w + x) * 3;
            const double r = p[0] / 255.0;
            const double g = p[1] / 255.0;
            const double b = p[2] / 255.0;
            const double mx = std::max({r, g, b});
            const double mn = std::min({r, g, b});
            const double luma = 0.299 * r + 0.587 * g + 0.114 * b;
            const double sat = (mx > 0.001) ? ((mx - mn) / mx) : 0.0;
            if (luma < 0.14 || luma > 0.90) continue;
            const double weight = 0.15 + sat * sat * 3.0;
            r_sum += r * weight;
            g_sum += g * weight;
            b_sum += b * weight;
            w_sum += weight;
        }
    }
    stbi_image_free(img);
    if (w_sum < 0.01) return fallback;
    float r = static_cast<float>(r_sum / w_sum);
    float g = static_cast<float>(g_sum / w_sum);
    float b = static_cast<float>(b_sum / w_sum);
    // Boost vibrancy gently so dark themes pop cleanly
    const float mx = std::max({r, g, b, 0.01f});
    if (mx < 0.65f) {
        const float boost = 0.72f / mx;
        r = std::min(0.95f, r * boost);
        g = std::min(0.95f, g * boost);
        b = std::min(0.95f, b * boost);
    }
    return {std::clamp(r, 0.15f, 0.96f),
            std::clamp(g, 0.15f, 0.96f),
            std::clamp(b, 0.15f, 0.96f)};
}

// Minimal crisp 24-bit BMP writer for instant zero-dependency desktop Lyrics Share Card export
void write_lyrics_card_bmp(const std::filesystem::path& path,
                           const std::array<float, 3>& accent_rgb,
                           const std::string& title,
                           const std::string& artist,
                           const std::vector<std::string>& lines) {
    // Also write a rich HTML card + clean .txt quote right beside it if needed, or clean 1080x1350 SVG!
    // SVG opens sharply in every browser/viewer at infinite Retina resolution and preserves UTF-8 Turkish glyphs!
    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    if (!out) return;

    auto xml_esc = [](std::string_view s) {
        std::string r;
        r.reserve(s.size() + 8);
        for (char c : s) {
            if (c == '&') r += "&amp;";
            else if (c == '<') r += "&lt;";
            else if (c == '>') r += "&gt;";
            else if (c == '"') r += "&quot;";
            else r.push_back(c);
        }
        return r;
    };

    const int ar = std::clamp(static_cast<int>(accent_rgb[0] * 255.0f), 25, 240);
    const int ag = std::clamp(static_cast<int>(accent_rgb[1] * 255.0f), 25, 240);
    const int ab = std::clamp(static_cast<int>(accent_rgb[2] * 255.0f), 25, 240);
    const int dr = std::max(10, ar / 5);
    const int dg = std::max(10, ag / 5);
    const int db = std::max(14, ab / 5);

    out << "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1080\" height=\"1350\" viewBox=\"0 0 1080 1350\">\n"
        << "  <defs>\n"
        << "    <linearGradient id=\"bg\" x1=\"0\" y1=\"0\" x2=\"1\" y2=\"1\">\n"
        << std::format("      <stop offset=\"0%\" stop-color=\"rgb({},{},{})\"/>\n", ar / 2, ag / 2, ab / 2)
        << std::format("      <stop offset=\"55%\" stop-color=\"rgb({},{},{})\"/>\n", dr, dg, db)
        << "      <stop offset=\"100%\" stop-color=\"#09090B\"/>\n"
        << "    </linearGradient>\n"
        << "  </defs>\n"
        << "  <rect width=\"1080\" height=\"1350\" rx=\"48\" fill=\"url(#bg)\"/>\n"
        << "  <rect x=\"64\" y=\"64\" width=\"952\" height=\"1222\" rx=\"36\" fill=\"rgba(12,12,16,0.52)\" "
           "stroke=\"rgba(255,255,255,0.14)\" stroke-width=\"2\"/>\n"
        << "  <text x=\"124\" y=\"158\" fill=\"rgba(255,255,255,0.55)\" font-family=\"Segoe UI, sans-serif\" "
           "font-size=\"26\" font-weight=\"600\" letter-spacing=\"6\">VELOX STUDIO</text>\n";

    int y = 340;
    for (const auto& line : lines) {
        out << std::format(
            "  <text x=\"124\" y=\"{}\" fill=\"#FAFAFB\" font-family=\"Segoe UI, sans-serif\" "
            "font-size=\"52\" font-weight=\"700\">{}</text>\n",
            y, xml_esc(line));
        y += 92;
    }

    out << std::format(
        "  <line x1=\"124\" y1=\"1070\" x2=\"956\" y2=\"1070\" stroke=\"rgba(255,255,255,0.16)\" stroke-width=\"2\"/>\n"
        "  <text x=\"124\" y=\"1146\" fill=\"#FFFFFF\" font-family=\"Segoe UI, sans-serif\" "
        "font-size=\"40\" font-weight=\"700\">{}</text>\n"
        "  <text x=\"124\" y=\"1198\" fill=\"rgba(255,255,255,0.68)\" font-family=\"Segoe UI, sans-serif\" "
        "font-size=\"30\">{}</text>\n"
        "</svg>\n",
        xml_esc(title), xml_esc(artist));
}

} // namespace

// ============================================================================
// Background Sync, Thumbnail Cache & Adaptive Cover Accent
// ============================================================================

void VeloxApp::request_url_thumbnail(const std::string& url) {
    if (url.empty()) return;
    if (url_thumb_textures_.contains(url) || thumb_fetch_inflight_.contains(url)) return;
    if (thumb_fetch_inflight_.size() > 16) return;
    thumb_fetch_inflight_.insert(url);

    auto alive = alive_;
    std::thread([this, alive, url]() {
        std::vector<std::uint8_t> bytes;
        try {
            core::HttpClient h;
            auto res = h.get(url);
            if (res && res->status_code >= 200 && res->status_code < 300 &&
                !res->body.empty() && res->body.size() <= 8ULL * 1024ULL * 1024ULL) {
                bytes.assign(res->body.begin(), res->body.end());
            }
        } catch (...) {
            bytes.clear();
        }
        if (!alive->load()) return;
        std::scoped_lock lk(thumb_pending_mutex_);
        pending_thumbs_.push_back(PendingThumb{url, std::move(bytes)});
    }).detach();
}

ID3D11ShaderResourceView* VeloxApp::get_url_thumbnail(const std::string& url) {
    if (url.empty()) return nullptr;
    if (auto it = url_thumb_textures_.find(url); it != url_thumb_textures_.end()) {
        return it->second.srv;
    }
    request_url_thumbnail(url);
    return nullptr;
}

void VeloxApp::wire_connect_server() {
    if (!lan_sync_) return;
    auto alive = alive_;
    lan_sync_->set_connect_callbacks(
        [this, alive]() -> core::ConnectPlaybackState {
            core::ConnectPlaybackState out;
            if (!alive->load() || !audio_player_) return out;
            const auto snap = audio_player_->snapshot();
            out.has_track = snap.has_track;
            out.is_playing = snap.is_playing;
            out.is_buffering = snap.is_buffering;
            out.position_ms = snap.position_ms;
            out.duration_ms = snap.duration_ms;
            out.volume = snap.volume;
            out.shuffle = snap.shuffle;
            out.repeat = static_cast<int>(snap.repeat);
            out.track_id = snap.current_track.id;
            out.video_id = snap.current_track.video_id;
            out.title = snap.current_track.title;
            out.artist = snap.current_track.artist;
            out.thumbnail_url = snap.current_track.thumbnail_url;
            out.is_video = snap.current_track.is_video;
            out.queue_size = static_cast<int>(snap.queue.size());
            return out;
        },
        [this, alive](const std::string& action, std::int64_t arg_i64,
                      double arg_f64, const std::string& arg_str) -> bool {
            if (!alive->load() || !audio_player_) return false;
            try {
                if (action == "toggle") {
                    const auto s = audio_player_->snapshot();
                    if (s.has_track) {
                        audio_player_->toggle_play_pause();
                    } else {
                        const auto trks = music_library_.tracks();
                        for (const auto& t : trks) {
                            if (!t.is_video) {
                                audio_player_->play_track(t, trks);
                                break;
                            }
                        }
                    }
                    return true;
                }
                if (action == "play") {
                    audio_player_->set_paused(false);
                    return true;
                }
                if (action == "pause") {
                    audio_player_->set_paused(true);
                    return true;
                }
                if (action == "next") {
                    audio_player_->skip_next();
                    return true;
                }
                if (action == "prev") {
                    audio_player_->skip_previous();
                    return true;
                }
                if (action == "seek") {
                    audio_player_->seek_to_ms(static_cast<std::uint64_t>(std::max<std::int64_t>(0, arg_i64)));
                    return true;
                }
                if (action == "volume") {
                    audio_player_->set_volume(static_cast<float>(std::clamp(arg_f64, 0.0, 1.0)));
                    return true;
                }
                if (action == "shuffle") {
                    audio_player_->toggle_shuffle();
                    return true;
                }
                if (action == "repeat") {
                    audio_player_->cycle_repeat();
                    return true;
                }
                if (action == "play_track" || action == "enqueue_track" || action == "handoff_to_pc") {
                    const auto j = nlohmann::json::parse(arg_str);
                    const std::string vid = j.value("video_id", j.value("id", std::string{}));
                    if (vid.empty()) return false;

                    core::LibraryTrack lt;
                    if (auto off = music_library_.find_offline_audio(vid)) {
                        lt = *off;
                    } else {
                        lt.id = j.value("track_id", "yt_" + vid);
                        lt.video_id = vid;
                        lt.title = j.value("title", std::string("Track"));
                        lt.artist = j.value("artist", std::string("VELOX"));
                        lt.duration_seconds = j.value("duration_seconds", static_cast<std::uint64_t>(0));
                        lt.thumbnail_url = j.value("thumbnail_url",
                            vid.size() == 11 ? ("https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg") : std::string{});
                        lt.is_video = false;
                        lt.quality_label = "Connect";
                    }

                    if (action == "enqueue_track") {
                        audio_player_->add_to_queue(lt);
                    } else {
                        const std::uint64_t pos = static_cast<std::uint64_t>(std::max<std::int64_t>(0, arg_i64));
                        const bool start_paused = (action == "handoff_to_pc") ? (arg_f64 < 0.5) : false;
                        audio_player_->play_track_at(lt, pos, start_paused);
                    }
                    return true;
                }
            } catch (...) {
                return false;
            }
            return false;
        });

    if (connect_pin_.size() == 4) {
        lan_sync_->set_custom_pin(connect_pin_);
    }
    if (connect_auto_start_) {
        lan_sync_->set_download_dir(output_dir_);
        if (lan_sync_->start()) {
            const auto st = lan_sync_->status();
            if (connect_pin_ != st.pin && st.pin.size() == 4) {
                connect_pin_ = st.pin;
                save_persistent_config();
            }
        }
    }
}

void VeloxApp::refresh_transfer_file_cache() {
    if (!lan_sync_) return;
    cached_transfer_files_ = lan_sync_->list_transfer_files();
    last_transfer_list_refresh_ = ImGui::GetTime();
}

void VeloxApp::poll_studio_background_work(const std::vector<DownloadJobSnapshot>& jobs) {
    commit_pending_undo_delete_if_expired();

    // 1. Drain completed async thumbnails onto GPU textures & compute dominant color
    std::vector<PendingThumb> ready;
    {
        std::scoped_lock lk(thumb_pending_mutex_);
        ready.swap(pending_thumbs_);
    }
    for (auto& pt : ready) {
        thumb_fetch_inflight_.erase(pt.url);
        if (!url_thumb_textures_.contains(pt.url) && !pt.bytes.empty()) {
            // Keep memory bounded (~180 textures max)
            if (url_thumb_textures_.size() > 180) {
                auto first = url_thumb_textures_.begin();
                first->second.release();
                url_thumb_textures_.erase(first);
            }
            url_dominant_rgb_[pt.url] = compute_dominant_rgb(pt.bytes);
            auto tex = create_texture_from_memory(pt.bytes);
            if (tex.srv) {
                url_thumb_textures_[pt.url] = tex;
            }
        }
    }

    // 2. Adaptive Cover Accent: update theme accent whenever current track cover resolves
    if (dynamic_cover_accent_ && audio_player_) {
        const auto snap = audio_player_->snapshot();
        if (snap.has_track && !snap.current_track.thumbnail_url.empty()) {
            if (auto it = url_dominant_rgb_.find(snap.current_track.thumbnail_url);
                it != url_dominant_rgb_.end() && adaptive_accent_video_id_ != snap.current_track.video_id) {
                adaptive_accent_video_id_ = snap.current_track.video_id;
                adaptive_accent_rgb_[0] = it->second[0];
                adaptive_accent_rgb_[1] = it->second[1];
                adaptive_accent_rgb_[2] = it->second[2];
                has_adaptive_accent_ = true;
                apply_visual_settings();
            }
        }
    } else if (has_adaptive_accent_) {
        has_adaptive_accent_ = false;
        adaptive_accent_video_id_.clear();
        apply_visual_settings();
    }

    // 3. Auto-index completed downloads into PC MusicLibrary so downloaded songs/videos show up immediately!
    for (const auto& j : jobs) {
        if (j.state == JobState::Completed && !j.output_path.empty() &&
            !indexed_completed_jobs_.contains(j.id)) {
            indexed_completed_jobs_.insert(j.id);
            core::LibraryTrack lt;
            lt.video_id = extract_yt_id_from_url(j.source_url);
            if (lt.video_id.empty()) lt.video_id = std::format("dl_{}", j.id);
            auto [ct, ca] = core::clean_display_metadata(j.title, j.author);
            lt.title = ct.empty() ? j.title : ct;
            lt.artist = ca.empty() ? j.author : ca;
            lt.duration_seconds = j.duration_seconds;
            if (lt.video_id.size() == 11) {
                lt.thumbnail_url = "https://i.ytimg.com/vi/" + lt.video_id + "/hqdefault.jpg";
            }
            lt.local_media_path = core::path_to_utf8(j.output_path);
            lt.is_video = !j.is_audio_only;
            lt.quality_label = j.quality_label.empty() ? (j.is_audio_only ? "Audio" : "Video") : j.quality_label;
            lt.file_size_bytes = j.total_bytes;
            music_library_.upsert_track(lt);
        }
    }
}

void VeloxApp::load_profile_avatar_texture(const std::string& path) {
    profile_avatar_tex_.release();
    if (path.empty()) return;
    std::error_code ec;
    const auto fpath = core::utf8_to_path(path);
    if (!std::filesystem::exists(fpath, ec)) return;
    std::ifstream in(fpath, std::ios::binary | std::ios::ate);
    if (!in) return;
    const auto sz = in.tellg();
    if (sz <= 0 || sz > 16 * 1024 * 1024) return;
    std::vector<std::uint8_t> bytes(static_cast<std::size_t>(sz));
    in.seekg(0);
    in.read(reinterpret_cast<char*>(bytes.data()), sz);
    profile_avatar_tex_ = create_texture_from_memory(bytes);
}

void VeloxApp::commit_pending_undo_delete_if_expired() {
    if (pending_undo_delete_.has_value() && ImGui::GetTime() >= undo_delete_deadline_) {
        music_library_.finalize_delete_file(pending_undo_delete_->track);
        pending_undo_delete_.reset();
    }
}

void VeloxApp::start_async_discover(int mood_idx) {
    const int mood_clamped = std::clamp(mood_idx, 0, static_cast<int>(kMoods.size()) - 1);
    discover_mood_idx_.store(mood_clamped);
    if (discover_thread_ && discover_thread_->joinable()) {
        discover_thread_->detach();
    }
    {
        std::scoped_lock lk(studio_async_mutex_);
        discover_loading_ = true;
        discover_error_.clear();
    }

    // Build personalized seed if "For You" selected
    std::string seed_video_id;
    std::string seed_artist;
    if (mood_clamped == 0) {
        const auto rec = music_library_.recently_played();
        for (const auto& t : rec) {
            if (!t.is_video && t.video_id.size() == 11 &&
                core::is_likely_music_track(t.title, t.artist, t.duration_seconds)) {
                seed_video_id = t.video_id;
                seed_artist = t.artist;
                break;
            }
        }
        if (seed_video_id.empty()) {
            const auto trks = music_library_.tracks();
            for (const auto& t : trks) {
                if (!t.is_video && t.video_id.size() == 11) {
                    seed_video_id = t.video_id;
                    seed_artist = t.artist;
                    break;
                }
            }
        }
    }

    const std::string query = kMoods[static_cast<std::size_t>(mood_clamped)].query;
    const std::string lang = std::string(core::I18n::instance().language_code());
    auto alive = alive_;

    discover_thread_ = std::make_unique<std::thread>(
        [this, alive, mood = mood_clamped, seed_video_id, seed_artist, query, lang]() {
            std::vector<core::SearchTrack> out;
            std::string err;
            try {
                core::HttpClient h;
                if (mood == 0 && !seed_video_id.empty()) {
                    auto rel = core::fetch_related_tracks(h, seed_video_id, seed_artist, true);
                    if (rel && !rel->empty()) {
                        out = std::move(*rel);
                    }
                }
                if (out.empty()) {
                    const std::string q = query.empty()
                        ? (lang == "tr" ? "türkçe şarkılar official audio" : "official audio song music 2025")
                        : query;
                    auto res = core::search_youtube(h, q, lang);
                    if (!res) {
                        std::this_thread::sleep_for(std::chrono::milliseconds(350));
                        res = core::search_youtube(h, q, lang);
                    }
                    if (res) {
                        for (auto& item : *res) {
                            if (core::is_likely_music_track(item.title, item.artist, item.duration_seconds)) {
                                out.push_back(std::move(item));
                            }
                        }
                        if (out.size() < 4) out = std::move(*res);
                    } else {
                        err = res.error().message;
                    }
                }
            } catch (const std::exception& ex) {
                err = ex.what();
            } catch (...) {
                err = "Unexpected network error";
            }

            if (!alive->load()) return;
            std::scoped_lock lk(studio_async_mutex_);
            if (discover_mood_idx_.load() == mood) {
                discover_tracks_ = std::move(out);
                discover_error_ = std::move(err);
                discover_loading_ = false;
            }
        });
}

void VeloxApp::start_async_music_search(std::string query) {
    // If the user pasted a direct URL (YouTube / SoundCloud / Bandcamp / X / Reddit / TikTok / MP4 / HLS),
    // route directly into the Format Inspector!
    auto urls = Win32Platform::extract_all_urls(query);
    if (!urls.empty()) {
        if (urls.size() >= 2) open_batch_modal(urls);
        else open_inspector_for_url(std::move(urls[0]));
        return;
    }
    if (query.empty()) return;

    if (search_thread_ && search_thread_->joinable()) {
        search_thread_->detach();
    }
    {
        std::scoped_lock lk(studio_async_mutex_);
        search_loading_ = true;
        search_error_.clear();
    }
    const std::string lang = std::string(core::I18n::instance().language_code());
    auto alive = alive_;
    search_thread_ = std::make_unique<std::thread>([this, alive, q = std::move(query), lang]() {
        std::vector<core::SearchTrack> results;
        std::string err;
        try {
            core::HttpClient h;
            auto res = core::search_youtube(h, q, lang);
            if (res) results = std::move(*res);
            else err = res.error().message;
        } catch (const std::exception& ex) {
            err = ex.what();
        } catch (...) {
            err = "Unexpected search error";
        }
        if (!alive->load()) return;
        std::scoped_lock lk(studio_async_mutex_);
        search_results_ = std::move(results);
        search_error_ = std::move(err);
        search_loading_ = false;
    });
}

void VeloxApp::open_artist_profile(std::string artist_name) {
    const std::string cleaned = core::clean_artist_name(artist_name);
    if (cleaned.empty()) return;
    if (active_page_ != StudioPage::Artist) {
        prev_page_before_artist_ = active_page_;
    }
    if (artist_stack_.empty() || artist_stack_.back() != cleaned) {
        artist_stack_.push_back(cleaned);
    }
    active_page_ = StudioPage::Artist;

    if (artist_thread_ && artist_thread_->joinable()) {
        artist_thread_->detach();
    }
    {
        std::scoped_lock lk(studio_async_mutex_);
        artist_loading_ = true;
        artist_error_.clear();
        artist_profile_ = {};
        artist_profile_.artist_name = cleaned;
    }
    const std::string lang = std::string(core::I18n::instance().language_code());
    auto alive = alive_;
    artist_thread_ = std::make_unique<std::thread>([this, alive, cleaned, lang]() {
        core::ArtistProfile prof;
        std::string err;
        bool ok = false;
        try {
            core::HttpClient h;
            auto res = core::fetch_artist_profile(h, cleaned, lang);
            if (res) {
                prof = std::move(*res);
                ok = true;
            } else {
                err = res.error().message;
            }
        } catch (const std::exception& ex) {
            err = ex.what();
        } catch (...) {
            err = "Unexpected error";
        }
        if (!alive->load()) return;
        std::scoped_lock lk(studio_async_mutex_);
        if (artist_profile_.artist_name == cleaned) {
            if (ok) {
                artist_profile_ = std::move(prof);
                artist_error_.clear();
            } else {
                artist_error_ = std::move(err);
            }
            artist_loading_ = false;
        }
    });
}

void VeloxApp::navigate_artist_back() {
    if (artist_stack_.size() > 1) {
        artist_stack_.pop_back();
        const std::string prev = artist_stack_.back();
        artist_stack_.pop_back();
        open_artist_profile(prev);
    } else {
        artist_stack_.clear();
        active_page_ = prev_page_before_artist_;
    }
}

void VeloxApp::enqueue_track_audio_download(const core::SearchTrack& t) {
    if (t.video_id.empty()) return;
    const std::string url = "https://www.youtube.com/watch?v=" + t.video_id;
    auto opts = build_enqueue_options(
        core::sanitize_filename(t.artist + " - " + t.title),
        static_cast<core::AudioOutputFormat>(std::clamp(default_audio_fmt_idx_, 0, 3)));
    manager_.quick_download(url, core::QualityPreference::AudioOnly, std::move(opts));
    library_status_toast_ = is_tr_lang()
        ? std::format("İndirme kuyruğuna eklendi: {}", t.title)
        : std::format("Queued offline download: {}", t.title);
    library_toast_until_ = ImGui::GetTime() + 3.5;
}

void VeloxApp::start_async_bulk_playlist_import() {
    if (bulk_import_busy_.exchange(true)) return;
    const auto queries = core::parse_bulk_playlist_text(bulk_playlist_text_buf_, 60);
    if (queries.empty()) {
        bulk_import_busy_.store(false);
        bulk_import_status_ = is_tr_lang() ? "Geçerli şarkı satırı bulunamadı." : "No track lines found.";
        return;
    }

    const std::string pl_name = std::strlen(bulk_playlist_name_buf_) > 0
        ? std::string(bulk_playlist_name_buf_)
        : (is_tr_lang() ? "Aktarılan Liste" : "Imported Playlist");
    const bool auto_dl = bulk_auto_download_;
    const std::string lang = std::string(core::I18n::instance().language_code());
    const EnqueueOptions base_dl_opts = build_enqueue_options(
        {}, static_cast<core::AudioOutputFormat>(std::clamp(default_audio_fmt_idx_, 0, 3)));
    auto alive = alive_;

    bulk_import_done_.store(0);
    bulk_import_total_.store(static_cast<int>(queries.size()));
    {
        std::scoped_lock lk(studio_async_mutex_);
        bulk_import_status_ = is_tr_lang() ? "YouTube Music'te eşleştiriliyor..." : "Matching on YouTube Music...";
    }

    if (bulk_import_thread_ && bulk_import_thread_->joinable()) {
        bulk_import_thread_->detach();
    }
    bulk_import_thread_ = std::make_unique<std::thread>(
        [this, alive, queries, pl_name, auto_dl, lang, base_dl_opts]() {
            int matched = 0;
            try {
                core::HttpClient h;
                auto pl = music_library_.create_playlist(pl_name);
                for (std::size_t i = 0; i < queries.size(); ++i) {
                    if (!alive->load()) break;
                    auto res = core::search_youtube(h, queries[i], lang);
                    if (res && !res->empty()) {
                        const core::SearchTrack* pick = &(*res)[0];
                        for (const auto& cand : *res) {
                            if (core::is_likely_music_track(cand.title, cand.artist, cand.duration_seconds)) {
                                pick = &cand;
                                break;
                            }
                        }
                        core::LibraryTrack lt;
                        lt.id = "yt_" + pick->video_id;
                        lt.video_id = pick->video_id;
                        lt.title = pick->title;
                        lt.artist = pick->artist;
                        lt.duration_seconds = pick->duration_seconds;
                        lt.thumbnail_url = pick->thumbnail_url;
                        lt.is_video = false;
                        lt.quality_label = "Stream";
                        music_library_.upsert_track(lt);
                        music_library_.add_track_to_playlist(pl.id, lt.id);
                        if (auto_dl && !pick->video_id.empty()) {
                            EnqueueOptions item_opts = base_dl_opts;
                            item_opts.custom_filename = core::sanitize_filename(pick->artist + " - " + pick->title);
                            manager_.quick_download("https://www.youtube.com/watch?v=" + pick->video_id,
                                                    core::QualityPreference::AudioOnly, std::move(item_opts));
                        }
                        ++matched;
                    }
                    bulk_import_done_.store(static_cast<int>(i + 1));
                }
            } catch (...) {}
            if (!alive->load()) return;
            {
                std::scoped_lock lk(studio_async_mutex_);
                bulk_import_status_ = is_tr_lang()
                    ? std::format("{} / {} şarkı '{}' listesine eklendi.", matched, queries.size(), pl_name)
                    : std::format("Imported {} / {} tracks into '{}'.", matched, queries.size(), pl_name);
            }
            bulk_import_busy_.store(false);
        });
}

void VeloxApp::export_lyrics_share_card(const StudioPlaybackSnapshot& snap) {
    if (!snap.has_track) return;
    std::vector<std::string> lines;
    if (snap.lyrics.has_synced()) {
        for (int idx : selected_lyric_lines_) {
            if (idx >= 0 && idx < static_cast<int>(snap.lyrics.synced_lines.size())) {
                lines.push_back(snap.lyrics.synced_lines[static_cast<std::size_t>(idx)].text);
            }
        }
        if (lines.empty()) {
            const int cur = std::max(0, core::active_lyric_index(snap.lyrics.synced_lines, snap.position_ms));
            for (int i = cur; i < std::min<int>(cur + 4, static_cast<int>(snap.lyrics.synced_lines.size())); ++i) {
                lines.push_back(snap.lyrics.synced_lines[static_cast<std::size_t>(i)].text);
            }
        }
    }
    if (lines.empty()) return;

    std::array<float, 3> accent{pal_.accent_bg.x, pal_.accent_bg.y, pal_.accent_bg.z};
    if (auto it = url_dominant_rgb_.find(snap.current_track.thumbnail_url); it != url_dominant_rgb_.end()) {
        accent = it->second;
    }

    const auto filename = core::sanitize_filename("VELOX_Lyrics_" + snap.current_track.title) + ".svg";
    const auto out_path = output_dir_ / core::utf8_to_path(filename);
    write_lyrics_card_bmp(out_path, accent, snap.current_track.title, snap.current_track.artist, lines);
    Win32Platform::reveal_in_explorer(out_path);
    lyrics_export_notice_ = is_tr_lang()
        ? std::format("Paylaşım kartı kaydedildi: {}", filename)
        : std::format("Lyrics card saved: {}", filename);
}

// ============================================================================
// 1. DISCOVER VIEW (Editorial Zero-AI-Slop Music Home)
// ============================================================================

void VeloxApp::render_discover_view(float width, float height) {
    const bool tr = is_tr_lang();
    ImGui::PushStyleColor(ImGuiCol_ChildBg, ImVec4(0, 0, 0, 0));
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 20.0f));
    ImGui::BeginChild("##discover_scroll", ImVec2(width, height), false);

    const float inner_w = std::max(320.0f, width - 56.0f);
    const auto prof = music_library_.profile();
    const auto play_snap = audio_player_ ? audio_player_->snapshot() : StudioPlaybackSnapshot{};

    // Header: Display Greeting + Local Profile chip + Refresh
    ImGui::PushFont(fonts_.display);
    const std::string greet = prof.name.empty()
        ? time_of_day_greeting(tr)
        : std::format("{}, {}", time_of_day_greeting(tr), prof.name);
    ImGui::TextUnformatted(greet.c_str());
    ImGui::PopFont();

    ImGui::SameLine(inner_w - 204.0f);
    if (draw_ghost_button(tr ? "Profil" : "Profile", ImVec2(92.0f, 34.0f))) {
        std::strncpy(profile_name_buf_, prof.name.c_str(), sizeof(profile_name_buf_) - 1);
        profile_name_buf_[sizeof(profile_name_buf_) - 1] = '\0';
        std::strncpy(profile_bio_buf_, prof.bio.c_str(), sizeof(profile_bio_buf_) - 1);
        profile_bio_buf_[sizeof(profile_bio_buf_) - 1] = '\0';
        profile_avatar_path_ = prof.avatar_path;
        load_profile_avatar_texture(profile_avatar_path_);
        show_profile_modal_ = true;
    }
    ImGui::SameLine(0.0f, 8.0f);
    if (draw_ghost_button(tr ? "Yenile" : "Refresh", ImVec2(96.0f, 34.0f))) {
        start_async_discover(discover_mood_idx_.load());
    }

    ImGui::Dummy(ImVec2(0.0f, 12.0f));

    // Mood Filter Chips (borderless, calm Apple Music / Spotify pill rhythm)
    float row_x = 0.0f;
    const int cur_mood = discover_mood_idx_.load();
    for (int i = 0; i < static_cast<int>(kMoods.size()); ++i) {
        const char* lbl = tr ? kMoods[static_cast<std::size_t>(i)].label_tr
                             : kMoods[static_cast<std::size_t>(i)].label_en;
        const float bw = ImGui::CalcTextSize(lbl).x + 26.0f;
        if (i > 0 && row_x + bw < inner_w) {
            ImGui::SameLine(0.0f, 8.0f);
        } else if (i > 0) {
            row_x = 0.0f;
        }
        const bool sel = (cur_mood == i);
        if (draw_borderless_chip(lbl, sel, pal_, 32.0f)) {
            if (cur_mood != i) {
                start_async_discover(i);
            }
        }
        row_x += bw + 8.0f;
    }

    // Status toast if any
    if (!library_status_toast_.empty() && ImGui::GetTime() < library_toast_until_) {
        ImGui::Dummy(ImVec2(0.0f, 8.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.accent_bg);
        ImGui::TextUnformatted(library_status_toast_.c_str());
        ImGui::PopStyleColor();
    }

    // Snapshot discover state
    bool loading = false;
    std::string err;
    std::vector<core::SearchTrack> tracks;
    {
        std::scoped_lock lk(studio_async_mutex_);
        loading = discover_loading_;
        err = discover_error_;
        tracks = discover_tracks_;
    }

    ImGui::Dummy(ImVec2(0.0f, 14.0f));

    if (loading && tracks.empty()) {
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        ImGui::TextUnformatted(tr ? "Sana özel müzik akışı hazırlanıyor..." : "Loading personalized music feed...");
        ImGui::PopStyleColor();
    } else if (!err.empty() && tracks.empty()) {
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        ImGui::TextWrapped("%s", tr
            ? "Akış geçici olarak yüklenemedi. İnternet bağlantını veya VPN/antivirüs ayarını kontrol edip tekrar deneyebilirsin."
            : "Could not load the feed right now. Check your connection and try again.");
        ImGui::PopStyleColor();
        ImGui::PushFont(fonts_.mono);
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
        ImGui::TextWrapped("%s", err.c_str());
        ImGui::PopStyleColor();
        ImGui::PopFont();
        ImGui::Dummy(ImVec2(0.0f, 10.0f));
        if (draw_primary_button(tr ? "Tekrar Dene" : "Retry", ImVec2(124.0f, 34.0f))) {
            start_async_discover(discover_mood_idx_.load());
        }
    } else if (!tracks.empty()) {
        // Seamless Editorial Hero Spotlight (borderless, generous desktop scale)
        const auto& hero = tracks[0];
        const float hero_h = 212.0f;
        const float glass_a = bg_wallpaper_tex_.srv ? surface_opacity_ : 0.88f;
        ImGui::PushStyleColor(ImGuiCol_ChildBg,
                              ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, glass_a));
        ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 16.0f);
        ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
        ImGui::BeginChild("##discover_hero", ImVec2(inner_w, hero_h), false, ImGuiWindowFlags_NoScrollbar);

        ImDrawList* dl = ImGui::GetWindowDrawList();
        const ImVec2 hp = ImGui::GetWindowPos();
        dl->AddRectFilledMultiColor(
            hp, ImVec2(hp.x + inner_w, hp.y + hero_h),
            to_u32(ImVec4(pal_.accent_bg.x, pal_.accent_bg.y, pal_.accent_bg.z, 0.16f)),
            to_u32(ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, 0.0f)),
            to_u32(ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, 0.0f)),
            to_u32(ImVec4(pal_.bg_canvas.x, pal_.bg_canvas.y, pal_.bg_canvas.z, 0.32f)));

        const ImVec2 c0(hp.x + 22.0f, hp.y + 22.0f);
        const ImVec2 c1(c0.x + 168.0f, c0.y + 168.0f);
        if (auto* srv = get_url_thumbnail(hero.thumbnail_url)) {
            dl->AddImageRounded(reinterpret_cast<ImTextureID>(srv), c0, c1,
                                ImVec2(0.1875f, 0.125f), ImVec2(0.8125f, 0.875f), IM_COL32_WHITE, 12.0f);
            dl->AddRect(c0, c1, to_u32(pal_.border_strong), 12.0f, 0, 1.0f);
        } else {
            dl->AddRectFilled(c0, c1, to_u32(pal_.bg_input), 12.0f);
        }

        const float tx = 214.0f;
        ImGui::SetCursorPos(ImVec2(tx, 24.0f));
        ImGui::PushFont(fonts_.small);
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.accent_bg);
        ImGui::TextUnformatted(tr ? "ÖNE ÇIKAN" : "FEATURED");
        ImGui::PopStyleColor();
        ImGui::PopFont();

        ImGui::SetCursorPos(ImVec2(tx, 48.0f));
        ImGui::PushFont(fonts_.display);
        ImGui::TextUnformatted(sv_truncate(hero.title, 62).c_str());
        ImGui::PopFont();

        ImGui::SetCursorPos(ImVec2(tx, 90.0f));
        ImGui::PushFont(fonts_.semibold);
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        if (ImGui::Selectable(std::format("{}  ·  {}##hero_art", hero.artist, hero.duration_text).c_str(),
                              false, 0, ImVec2(std::min(520.0f, inner_w - tx - 24.0f), 26.0f))) {
            open_artist_profile(hero.artist);
        }
        ImGui::PopStyleColor();
        ImGui::PopFont();

        ImGui::SetCursorPos(ImVec2(tx, 140.0f));
        if (draw_primary_button(tr ? "Şimdi Çal" : "Play Now", ImVec2(142.0f, 44.0f))) {
            if (audio_player_) audio_player_->play_search_track(hero, tracks);
        }
        ImGui::SameLine(0.0f, 10.0f);
        if (draw_ghost_button(tr ? "Çevrimdışı İndir" : "Save Offline", ImVec2(156.0f, 44.0f))) {
            enqueue_track_audio_download(hero);
        }
        ImGui::SameLine(0.0f, 10.0f);
        if (draw_ghost_button(tr ? "Sanatçı" : "Artist", ImVec2(114.0f, 44.0f))) {
            open_artist_profile(hero.artist);
        }

        ImGui::EndChild();
        ImGui::PopStyleVar(2);
        ImGui::PopStyleColor();

        // Recently Played Shelf (horizontal cards)
        const auto recent = music_library_.recently_played();
        if (!recent.empty()) {
            ImGui::Dummy(ImVec2(0.0f, 22.0f));
            ImGui::PushFont(fonts_.title);
            ImGui::TextUnformatted(tr ? "Son Dinlenenler" : "Recently Played");
            ImGui::PopFont();
            ImGui::Dummy(ImVec2(0.0f, 10.0f));

            const int cards = std::min<int>(5, static_cast<int>(recent.size()));
            const float gap = 16.0f;
            const float card_w = std::max(172.0f, (inner_w - gap * (cards - 1)) / static_cast<float>(cards));
            for (int i = 0; i < cards; ++i) {
                if (i > 0) ImGui::SameLine(0.0f, gap);
                const auto& r = recent[static_cast<std::size_t>(i)];
                ImGui::PushID(1000 + i);
                ImGui::PushStyleColor(ImGuiCol_ChildBg,
                                      ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, glass_a));
                ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 14.0f);
                ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 1.0f);
                ImGui::BeginChild("##rec_card", ImVec2(card_w, 228.0f), true, ImGuiWindowFlags_NoScrollbar);
                ImDrawList* rdl = ImGui::GetWindowDrawList();
                const ImVec2 rp = ImGui::GetWindowPos();
                const float img_s = std::min(card_w - 24.0f, 148.0f);
                const ImVec2 a0(rp.x + (card_w - img_s) * 0.5f, rp.y + 12.0f);
                const ImVec2 a1(a0.x + img_s, a0.y + img_s);
                if (auto* srv = get_url_thumbnail(r.thumbnail_url)) {
                    rdl->AddImageRounded(reinterpret_cast<ImTextureID>(srv), a0, a1,
                                         ImVec2(0.1875f, 0.125f), ImVec2(0.8125f, 0.875f), IM_COL32_WHITE, 10.0f);
                    rdl->AddRect(a0, a1, to_u32(pal_.border), 10.0f, 0, 1.0f);
                } else {
                    rdl->AddRectFilled(a0, a1, to_u32(pal_.bg_input), 10.0f);
                }
                ImGui::SetCursorPos(ImVec2(12.0f, 168.0f));
                ImGui::PushFont(fonts_.semibold);
                ImGui::TextUnformatted(sv_truncate(r.title, 22).c_str());
                ImGui::PopFont();
                ImGui::SetCursorPos(ImVec2(12.0f, 194.0f));
                ImGui::PushFont(fonts_.small);
                ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
                ImGui::TextUnformatted(sv_truncate(r.artist, 26).c_str());
                ImGui::PopStyleColor();
                ImGui::PopFont();

                ImGui::SetCursorPos(ImVec2(0, 0));
                if (ImGui::InvisibleButton("##rec_click", ImVec2(card_w, 228.0f))) {
                    if (audio_player_) audio_player_->play_track(r, recent);
                }
                ImGui::EndChild();
                ImGui::PopStyleVar(2);
                ImGui::PopStyleColor();
                ImGui::PopID();
            }
        }

        // Recommended For You Track List (spacious Spotify-style editorial rows with crisp vector icons)
        ImGui::Dummy(ImVec2(0.0f, 22.0f));
        ImGui::PushFont(fonts_.semibold);
        ImGui::TextUnformatted(tr ? "Önerilen Şarkılar" : "Recommended For You");
        ImGui::PopFont();
        ImGui::Dummy(ImVec2(0.0f, 8.0f));

        for (std::size_t i = 1; i < tracks.size(); ++i) {
            const auto& item = tracks[i];
            const bool is_cur = play_snap.has_track && play_snap.current_track.video_id == item.video_id;
            const bool liked = music_library_.is_liked(item.video_id);

            ImGui::PushID(static_cast<int>(2000 + i));
            const float row_h = 74.0f;
            const ImVec2 row_pos = ImGui::GetCursorScreenPos();
            const bool row_hov = ImGui::IsMouseHoveringRect(
                row_pos, ImVec2(row_pos.x + inner_w, row_pos.y + row_h));

            const ImVec4 row_bg = is_cur
                ? ImVec4(pal_.bg_surface_hover.x, pal_.bg_surface_hover.y, pal_.bg_surface_hover.z, 0.88f)
                : (row_hov ? ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, 0.78f)
                           : ImVec4(0.0f, 0.0f, 0.0f, 0.0f));
            ImGui::PushStyleColor(ImGuiCol_ChildBg, row_bg);
            ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 10.0f);
            ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
            ImGui::BeginChild("##disc_row", ImVec2(inner_w, row_h), false, ImGuiWindowFlags_NoScrollbar);

            ImDrawList* rdl = ImGui::GetWindowDrawList();
            const ImVec2 rp = ImGui::GetWindowPos();
            const ImVec2 t0(rp.x + 12.0f, rp.y + 9.0f);
            const ImVec2 t1(t0.x + 56.0f, t0.y + 56.0f);
            if (auto* srv = get_url_thumbnail(item.thumbnail_url)) {
                rdl->AddImageRounded(reinterpret_cast<ImTextureID>(srv), t0, t1,
                                     ImVec2(0.1875f, 0.125f), ImVec2(0.8125f, 0.875f), IM_COL32_WHITE, 7.0f);
                rdl->AddRect(t0, t1, to_u32(pal_.border), 7.0f, 0, 1.0f);
            } else {
                rdl->AddRectFilled(t0, t1, to_u32(pal_.bg_input), 7.0f);
            }

            const float actions_w = 240.0f;
            const float text_w = std::max(160.0f, inner_w - 86.0f - actions_w);

            ImGui::SetCursorPos(ImVec2(84.0f, 13.0f));
            ImGui::PushFont(fonts_.semibold);
            ImGui::PushStyleColor(ImGuiCol_Text, is_cur ? pal_.accent_bg : pal_.text_primary);
            if (ImGui::Selectable(std::format("{}##d_play", sv_truncate(item.title, 78)).c_str(),
                                  false, 0, ImVec2(text_w, 24.0f))) {
                if (audio_player_) audio_player_->play_search_track(item, tracks);
            }
            ImGui::PopStyleColor();
            ImGui::PopFont();

            ImGui::SetCursorPos(ImVec2(84.0f, 41.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            if (ImGui::Selectable(std::format("{}##d_art", item.artist).c_str(),
                                  false, 0, ImVec2(text_w, 22.0f))) {
                open_artist_profile(item.artist);
            }
            ImGui::PopStyleColor();

            // Clean right-aligned duration + crisp vector icon cluster
            const float ax = inner_w - actions_w + 6.0f;
            ImGui::SetCursorPos(ImVec2(ax, 27.0f));
            ImGui::PushFont(fonts_.mono);
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(item.duration_text.c_str());
            ImGui::PopStyleColor();
            ImGui::PopFont();

            ImGui::SetCursorPos(ImVec2(ax + 62.0f, 19.0f));
            if (draw_studio_icon_btn("##d_play_btn",
                                     (is_cur && play_snap.is_playing) ? StudioIcon::Pause : StudioIcon::Play,
                                     36.0f, pal_, is_cur || row_hov, false,
                                     tr ? "Çal / Duraklat" : "Play / Pause")) {
                if (audio_player_) {
                    if (is_cur) audio_player_->toggle_play_pause();
                    else audio_player_->play_search_track(item, tracks);
                }
            }
            ImGui::SameLine(0.0f, 6.0f);
            if (draw_studio_icon_btn("##d_like_btn",
                                     liked ? StudioIcon::HeartFilled : StudioIcon::HeartOutline,
                                     36.0f, pal_, false, liked,
                                     tr ? "Beğen" : "Like")) {
                core::LibraryTrack lt;
                lt.id = "yt_" + item.video_id;
                lt.video_id = item.video_id;
                lt.title = item.title;
                lt.artist = item.artist;
                lt.duration_seconds = item.duration_seconds;
                lt.thumbnail_url = item.thumbnail_url;
                music_library_.upsert_track(lt);
                music_library_.toggle_like(item.video_id);
            }
            ImGui::SameLine(0.0f, 6.0f);
            if (draw_studio_icon_btn("##d_q_btn", StudioIcon::QueueAdd, 36.0f, pal_, false, false,
                                     tr ? "Sıraya Ekle" : "Add to Queue")) {
                core::LibraryTrack lt;
                lt.id = "yt_" + item.video_id;
                lt.video_id = item.video_id;
                lt.title = item.title;
                lt.artist = item.artist;
                lt.duration_seconds = item.duration_seconds;
                lt.thumbnail_url = item.thumbnail_url;
                if (audio_player_) audio_player_->add_to_queue(lt);
            }
            ImGui::SameLine(0.0f, 6.0f);
            if (draw_studio_icon_btn("##d_dl_btn", StudioIcon::Download, 36.0f, pal_, false, false,
                                     tr ? "Çevrimdışı İndir" : "Save Offline")) {
                enqueue_track_audio_download(item);
            }

            if (!row_hov && !is_cur) {
                rdl->AddLine(ImVec2(rp.x + 84.0f, rp.y + row_h - 1.0f), ImVec2(rp.x + inner_w - 10.0f, rp.y + row_h - 1.0f),
                             to_u32(ImVec4(pal_.border.x, pal_.border.y, pal_.border.z, 0.35f)), 1.0f);
            }

            ImGui::EndChild();
            ImGui::PopStyleVar(2);
            ImGui::PopStyleColor();
            ImGui::PopID();
        }
    }

    ImGui::Dummy(ImVec2(0.0f, 20.0f));
    ImGui::EndChild();
    ImGui::PopStyleVar(3);
    ImGui::PopStyleColor();
}

// ============================================================================
// 2. SEARCH VIEW (YouTube Music Search + Universal Multi-Platform URL Paste)
// ============================================================================

void VeloxApp::render_search_view(float width, float height) {
    const bool tr = is_tr_lang();
    ImGui::PushStyleColor(ImGuiCol_ChildBg, ImVec4(0, 0, 0, 0));
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 20.0f));
    ImGui::BeginChild("##search_scroll", ImVec2(width, height), false);

    const float inner_w = std::max(320.0f, width - 56.0f);
    const auto play_snap = audio_player_ ? audio_player_->snapshot() : StudioPlaybackSnapshot{};

    ImGui::PushFont(fonts_.title);
    ImGui::TextUnformatted(tr ? "Müzik Ara & Evrensel Çözücü" : "Search Music & Universal Extractor");
    ImGui::PopFont();
    ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
    ImGui::TextUnformatted(tr
        ? "Şarkı, sanatçı arat veya YouTube · SoundCloud · Bandcamp · X · Reddit · TikTok · MP4/HLS linki yapıştır"
        : "Search songs/artists or paste any YouTube · SoundCloud · Bandcamp · X · Reddit · TikTok · MP4/HLS URL");
    ImGui::PopStyleColor();
    ImGui::Dummy(ImVec2(0.0f, 10.0f));

    // Search Input + Search Button
    const float btn_w = 112.0f;
    ImGui::SetNextItemWidth(std::max(200.0f, inner_w - btn_w - 10.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_FramePadding, ImVec2(14.0f, 10.0f));
    const bool enter = ImGui::InputTextWithHint(
        "##music_search_in",
        tr ? "Şarkı, sanatçı adı veya video/müzik bağlantısı..." : "Song, artist, or media link...",
        music_search_buf_, sizeof(music_search_buf_),
        ImGuiInputTextFlags_EnterReturnsTrue);
    ImGui::PopStyleVar();
    ImGui::SameLine(0.0f, 10.0f);
    if (draw_primary_button(tr ? "Ara" : "Search", ImVec2(btn_w, 38.0f)) || enter) {
        start_async_music_search(music_search_buf_);
    }

    ImGui::Dummy(ImVec2(0.0f, 10.0f));

    // Filter Pills: All | Songs | Videos
    const char* f_labels[3] = {
        tr ? "Tümü" : "All",
        tr ? "Şarkılar" : "Songs",
        tr ? "Videolar" : "Videos"
    };
    for (int i = 0; i < 3; ++i) {
        if (i > 0) ImGui::SameLine(0.0f, 8.0f);
        if ((search_filter_idx_ == i)
                ? draw_primary_button(f_labels[i], ImVec2(92.0f, 28.0f))
                : draw_ghost_button(f_labels[i], ImVec2(92.0f, 28.0f))) {
            search_filter_idx_ = i;
        }
    }

    ImGui::Dummy(ImVec2(0.0f, 14.0f));

    bool loading = false;
    std::string err;
    std::vector<core::SearchTrack> results;
    {
        std::scoped_lock lk(studio_async_mutex_);
        loading = search_loading_;
        err = search_error_;
        results = search_results_;
    }

    if (loading) {
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        ImGui::TextUnformatted(tr ? "Aranıyor..." : "Searching YouTube Music...");
        ImGui::PopStyleColor();
    } else if (!err.empty()) {
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.danger_fg);
        ImGui::TextWrapped("%s", err.c_str());
        ImGui::PopStyleColor();
    } else if (results.empty()) {
        // Editorial 2-column Genre Quick-Explore grid when idle
        ImGui::PushFont(fonts_.semibold);
        ImGui::TextUnformatted(tr ? "Hızlı Keşfet" : "Quick Genres");
        ImGui::PopFont();
        ImGui::Dummy(ImVec2(0.0f, 8.0f));

        struct GenreCard { const char* title; const char* query; };
        static constexpr std::array<GenreCard, 6> kGenres = {{
            {"Türkçe Rock & Alternatif", "türkçe rock alternatif hit"},
            {"Türkçe Rap & Hip-Hop",     "türkçe rap hit şarkılar"},
            {"Lo-Fi & Focus Beats",      "lofi hip hop study beats"},
            {"Global Top 50",            "top 50 global music hits"},
            {"Phonk & Bass",             "phonk bass boosted hits"},
            {"Akustik & Gece",           "türkçe akustik sakin şarkılar"}
        }};

        const float gap = 12.0f;
        const float gw = (inner_w - gap) * 0.5f;
        for (int i = 0; i < 6; ++i) {
            if (i % 2 == 1) ImGui::SameLine(0.0f, gap);
            ImGui::PushID(3000 + i);
            if (draw_ghost_button(kGenres[static_cast<std::size_t>(i)].title, ImVec2(gw, 54.0f))) {
                std::strncpy(music_search_buf_, kGenres[static_cast<std::size_t>(i)].query,
                             sizeof(music_search_buf_) - 1);
                start_async_music_search(music_search_buf_);
            }
            ImGui::PopID();
            if (i % 2 == 1) ImGui::Dummy(ImVec2(0.0f, 6.0f));
        }
    } else {
        for (std::size_t i = 0; i < results.size(); ++i) {
            const auto& item = results[i];
            const bool is_music = core::is_likely_music_track(item.title, item.artist, item.duration_seconds);
            if (search_filter_idx_ == 1 && !is_music) continue;
            if (search_filter_idx_ == 2 && is_music) continue;

            const bool is_cur = play_snap.has_track && play_snap.current_track.video_id == item.video_id;
            const float row_h = 84.0f;
            const ImVec2 row_pos = ImGui::GetCursorScreenPos();
            const bool row_hov = ImGui::IsMouseHoveringRect(
                row_pos, ImVec2(row_pos.x + inner_w, row_pos.y + row_h));

            ImGui::PushID(static_cast<int>(4000 + i));
            ImGui::PushStyleColor(ImGuiCol_ChildBg,
                                  is_cur ? pal_.bg_surface_hover
                                         : (row_hov
                                                ? ImVec4(pal_.bg_surface_hover.x, pal_.bg_surface_hover.y, pal_.bg_surface_hover.z, 0.72f)
                                                : ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z,
                                                         bg_wallpaper_tex_.srv ? surface_opacity_ : 0.72f)));
            ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 10.0f);
            ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, is_cur ? 1.0f : 0.0f);
            ImGui::BeginChild("##srow", ImVec2(inner_w, row_h), false, ImGuiWindowFlags_NoScrollbar);

            ImDrawList* dl = ImGui::GetWindowDrawList();
            const ImVec2 rp = ImGui::GetWindowPos();
            const ImVec2 t0(rp.x + 12.0f, rp.y + 9.0f);
            const ImVec2 t1(t0.x + 116.0f, t0.y + 66.0f);
            if (auto* srv = get_url_thumbnail(item.thumbnail_url)) {
                // Crop YouTube 4:3 hqdefault top/bottom black letterbox bars -> crisp full-bleed 16:9!
                dl->AddImageRounded(reinterpret_cast<ImTextureID>(srv), t0, t1,
                                    ImVec2(0.0f, 0.125f), ImVec2(1.0f, 0.875f), IM_COL32_WHITE, 8.0f);
                dl->AddRect(t0, t1, to_u32(pal_.border), 8.0f, 0, 1.0f);
            } else {
                dl->AddRectFilled(t0, t1, to_u32(pal_.bg_input), 8.0f);
            }
            if (!item.duration_text.empty()) {
                ImGui::PushFont(fonts_.mono);
                const ImVec2 dsz = ImGui::CalcTextSize(item.duration_text.c_str());
                const ImVec2 dp0(t1.x - dsz.x - 10.0f, t1.y - dsz.y - 6.0f);
                const ImVec2 dp1(t1.x - 4.0f, t1.y - 4.0f);
                dl->AddRectFilled(dp0, dp1, IM_COL32(8, 8, 12, 220), 4.0f);
                dl->AddText(ImVec2(dp0.x + 3.0f, dp0.y + 1.0f), IM_COL32(250, 250, 252, 255),
                            item.duration_text.c_str());
                ImGui::PopFont();
            }

            const float actions_w = 304.0f;
            const float text_w = std::max(160.0f, inner_w - 144.0f - actions_w);

            ImGui::SetCursorPos(ImVec2(142.0f, 16.0f));
            ImGui::PushFont(fonts_.semibold);
            ImGui::PushStyleColor(ImGuiCol_Text, is_cur ? pal_.accent_bg : pal_.text_primary);
            const std::string badge = is_music ? "" : "[VIDEO] ";
            if (ImGui::Selectable(std::format("{}{}##sp", badge, sv_truncate(item.title, 82)).c_str(),
                                  false, 0, ImVec2(text_w, 26.0f))) {
                if (audio_player_) audio_player_->play_search_track(item, results);
            }
            ImGui::PopStyleColor();
            ImGui::PopFont();

            ImGui::SetCursorPos(ImVec2(142.0f, 46.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            if (ImGui::Selectable(std::format("{}  ·  {}##sa", item.artist, item.duration_text).c_str(),
                                  false, 0, ImVec2(text_w, 22.0f))) {
                open_artist_profile(item.artist);
            }
            ImGui::PopStyleColor();

            const float ax = inner_w - actions_w + 8.0f;
            ImGui::SetCursorPos(ImVec2(ax, 24.0f));
            if (draw_primary_button(tr ? "Çal" : "Play", ImVec2(76.0f, 36.0f))) {
                if (audio_player_) audio_player_->play_search_track(item, results);
            }
            ImGui::SameLine(0.0f, 8.0f);
            if (draw_ghost_button(tr ? "MP3/Ses" : "Audio", ImVec2(92.0f, 36.0f))) {
                enqueue_track_audio_download(item);
            }
            ImGui::SameLine(0.0f, 8.0f);
            if (draw_ghost_button(tr ? "Video/Seç" : "Video/HQ", ImVec2(104.0f, 36.0f))) {
                open_inspector_for_url("https://www.youtube.com/watch?v=" + item.video_id);
            }

            ImGui::EndChild();
            ImGui::PopStyleVar(2);
            ImGui::PopStyleColor();
            ImGui::PopID();
            ImGui::Dummy(ImVec2(0.0f, 8.0f));
        }
    }

    ImGui::Dummy(ImVec2(0.0f, 20.0f));
    ImGui::EndChild();
    ImGui::PopStyleVar(3);
    ImGui::PopStyleColor();
}

// ============================================================================
// 3. EDITORIAL ARTIST PROFILE VIEW (Zero AI Slop, Stack Navigation)
// ============================================================================

void VeloxApp::render_artist_view(float width, float height) {
    const bool tr = is_tr_lang();
    ImGui::PushStyleColor(ImGuiCol_ChildBg, ImVec4(0, 0, 0, 0));
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 20.0f));
    ImGui::BeginChild("##artist_scroll", ImVec2(width, height), false);

    const float inner_w = std::max(320.0f, width - 56.0f);
    const auto play_snap = audio_player_ ? audio_player_->snapshot() : StudioPlaybackSnapshot{};

    bool loading = false;
    std::string err;
    core::ArtistProfile prof;
    {
        std::scoped_lock lk(studio_async_mutex_);
        loading = artist_loading_;
        err = artist_error_;
        prof = artist_profile_;
    }

    // Back button
    if (draw_ghost_button(tr ? "<- Geri" : "<- Back", ImVec2(92.0f, 30.0f))) {
        navigate_artist_back();
    }
    ImGui::Dummy(ImVec2(0.0f, 12.0f));

    // Full-bleed Editorial Header Banner
    const float hero_h = 160.0f;
    ImGui::PushStyleColor(ImGuiCol_ChildBg, pal_.bg_surface);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 14.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 1.0f);
    ImGui::BeginChild("##artist_hero", ImVec2(inner_w, hero_h), true, ImGuiWindowFlags_NoScrollbar);

    ImDrawList* dl = ImGui::GetWindowDrawList();
    const ImVec2 hp = ImGui::GetWindowPos();
    dl->AddRectFilledMultiColor(
        hp, ImVec2(hp.x + inner_w, hp.y + hero_h),
        to_u32(ImVec4(pal_.accent_bg.x, pal_.accent_bg.y, pal_.accent_bg.z, 0.20f)),
        to_u32(ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, 0.0f)),
        to_u32(ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, 0.0f)),
        to_u32(ImVec4(pal_.bg_canvas.x, pal_.bg_canvas.y, pal_.bg_canvas.z, 0.55f)));

    // Circular Artist Portrait
    const ImVec2 c0(hp.x + 22.0f, hp.y + 22.0f);
    const ImVec2 c1(c0.x + 116.0f, c0.y + 116.0f);
    if (auto* srv = get_url_thumbnail(prof.hero_image_url)) {
        dl->AddImageRounded(reinterpret_cast<ImTextureID>(srv), c0, c1,
                            ImVec2(0.15f, 0.0f), ImVec2(0.85f, 1.0f), IM_COL32_WHITE, 58.0f);
    } else {
        dl->AddCircleFilled(ImVec2(c0.x + 58.0f, c0.y + 58.0f), 58.0f, to_u32(pal_.bg_input), 32);
    }

    ImGui::SetCursorPos(ImVec2(158.0f, 24.0f));
    ImGui::PushFont(fonts_.mono);
    ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
    ImGui::TextUnformatted(tr ? "SANATÇI PROFİLİ" : "ARTIST PROFILE");
    ImGui::PopStyleColor();
    ImGui::PopFont();

    ImGui::SetCursorPos(ImVec2(158.0f, 46.0f));
    ImGui::PushFont(fonts_.title);
    ImGui::TextUnformatted(prof.artist_name.c_str());
    ImGui::PopFont();

    ImGui::SetCursorPos(ImVec2(158.0f, 94.0f));
    if (!prof.top_tracks.empty()) {
        if (draw_primary_button(tr ? "Popülerleri Çal" : "Play Popular", ImVec2(142.0f, 36.0f))) {
            if (audio_player_) audio_player_->play_search_track(prof.top_tracks[0], prof.top_tracks);
        }
        ImGui::SameLine(0.0f, 10.0f);
        if (draw_ghost_button(tr ? "İlk 5'i İndir" : "Save Top 5", ImVec2(124.0f, 36.0f))) {
            const std::size_t n = std::min<std::size_t>(5, prof.top_tracks.size());
            for (std::size_t i = 0; i < n; ++i) enqueue_track_audio_download(prof.top_tracks[i]);
        }
    }

    ImGui::EndChild();
    ImGui::PopStyleVar(2);
    ImGui::PopStyleColor();

    ImGui::Dummy(ImVec2(0.0f, 18.0f));

    if (loading) {
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        ImGui::TextUnformatted(tr ? "Sanatçı kataloğu yükleniyor..." : "Loading artist discography...");
        ImGui::PopStyleColor();
    } else if (!err.empty()) {
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.danger_fg);
        ImGui::TextWrapped("%s", err.c_str());
        ImGui::PopStyleColor();
    } else {
        // Numbered Popular Tracks
        ImGui::PushFont(fonts_.semibold);
        ImGui::TextUnformatted(tr ? "Popüler Şarkılar" : "Popular");
        ImGui::PopFont();
        ImGui::Dummy(ImVec2(0.0f, 8.0f));

        for (std::size_t i = 0; i < prof.top_tracks.size(); ++i) {
            const auto& t = prof.top_tracks[i];
            const bool is_cur = play_snap.has_track && play_snap.current_track.video_id == t.video_id;

            ImGui::PushID(static_cast<int>(5000 + i));
            ImGui::PushStyleColor(ImGuiCol_ChildBg,
                                  is_cur ? pal_.bg_surface_hover
                                         : ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, 0.55f));
            ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 10.0f);
            ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
            ImGui::BeginChild("##arow", ImVec2(inner_w, 68.0f), false, ImGuiWindowFlags_NoScrollbar);

            ImGui::SetCursorPos(ImVec2(14.0f, 24.0f));
            ImGui::PushFont(fonts_.mono);
            ImGui::PushStyleColor(ImGuiCol_Text, is_cur ? pal_.accent_bg : pal_.text_muted);
            ImGui::Text("%2zu", i + 1);
            ImGui::PopStyleColor();
            ImGui::PopFont();

            ImDrawList* rdl = ImGui::GetWindowDrawList();
            const ImVec2 rp = ImGui::GetWindowPos();
            const ImVec2 a0(rp.x + 48.0f, rp.y + 9.0f);
            const ImVec2 a1(a0.x + 50.0f, a0.y + 50.0f);
            if (auto* srv = get_url_thumbnail(t.thumbnail_url)) {
                rdl->AddImageRounded(reinterpret_cast<ImTextureID>(srv), a0, a1,
                                     ImVec2(0.1875f, 0.125f), ImVec2(0.8125f, 0.875f), IM_COL32_WHITE, 7.0f);
                rdl->AddRect(a0, a1, to_u32(pal_.border), 7.0f, 0, 1.0f);
            }

            const float text_w = std::max(160.0f, inner_w - 304.0f);
            ImGui::SetCursorPos(ImVec2(114.0f, 21.0f));
            ImGui::PushFont(fonts_.semibold);
            ImGui::PushStyleColor(ImGuiCol_Text, is_cur ? pal_.accent_bg : pal_.text_primary);
            if (ImGui::Selectable(std::format("{}##ap", sv_truncate(t.title, 76)).c_str(),
                                  false, 0, ImVec2(text_w, 26.0f))) {
                if (audio_player_) audio_player_->play_search_track(t, prof.top_tracks);
            }
            ImGui::PopStyleColor();
            ImGui::PopFont();

            ImGui::SetCursorPos(ImVec2(inner_w - 186.0f, 24.0f));
            ImGui::PushFont(fonts_.mono);
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(t.duration_text.c_str());
            ImGui::PopStyleColor();
            ImGui::PopFont();

            ImGui::SetCursorPos(ImVec2(inner_w - 102.0f, 17.0f));
            if (draw_ghost_button(tr ? "İndir" : "Save", ImVec2(88.0f, 34.0f))) {
                enqueue_track_audio_download(t);
            }

            ImGui::EndChild();
            ImGui::PopStyleVar(2);
            ImGui::PopStyleColor();
            ImGui::PopID();
            ImGui::Dummy(ImVec2(0.0f, 6.0f));
        }

        // Fans Also Like (Circular Artist Portraits)
        if (!prof.similar_artists.empty()) {
            ImGui::Dummy(ImVec2(0.0f, 18.0f));
            ImGui::PushFont(fonts_.semibold);
            ImGui::TextUnformatted(tr ? "Benzer Sanatçılar" : "Fans Also Like");
            ImGui::PopFont();
            ImGui::Dummy(ImVec2(0.0f, 10.0f));

            const int cnt = std::min<int>(6, static_cast<int>(prof.similar_artists.size()));
            for (int i = 0; i < cnt; ++i) {
                if (i > 0) ImGui::SameLine(0.0f, 14.0f);
                const auto& ra = prof.similar_artists[static_cast<std::size_t>(i)];
                ImGui::PushID(6000 + i);
                ImGui::BeginGroup();
                const ImVec2 sp = ImGui::GetCursorScreenPos();
                ImGui::InvisibleButton("##sim_art", ImVec2(104.0f, 128.0f));
                const bool clicked = ImGui::IsItemClicked();
                const bool hov = ImGui::IsItemHovered();
                ImDrawList* adl = ImGui::GetWindowDrawList();
                const ImVec2 p0(sp.x + 12.0f, sp.y + 4.0f);
                const ImVec2 p1(p0.x + 80.0f, p0.y + 80.0f);
                if (auto* srv = get_url_thumbnail(ra.thumbnail_url)) {
                    adl->AddImageRounded(reinterpret_cast<ImTextureID>(srv), p0, p1,
                                         ImVec2(0.15f, 0.0f), ImVec2(0.85f, 1.0f), IM_COL32_WHITE, 40.0f);
                } else {
                    adl->AddCircleFilled(ImVec2(p0.x + 40.0f, p0.y + 40.0f), 40.0f, to_u32(pal_.bg_surface), 24);
                }
                if (hov) {
                    adl->AddCircle(ImVec2(p0.x + 40.0f, p0.y + 40.0f), 41.0f, to_u32(pal_.accent_bg), 28, 2.0f);
                }
                const std::string short_name = sv_truncate(ra.name, 14);
                const ImVec2 nsz = ImGui::CalcTextSize(short_name.c_str());
                adl->AddText(ImVec2(sp.x + (104.0f - nsz.x) * 0.5f, sp.y + 92.0f),
                             to_u32(hov ? pal_.accent_bg : pal_.text_primary), short_name.c_str());
                ImGui::EndGroup();
                if (clicked) open_artist_profile(ra.name);
                ImGui::PopID();
            }
        }
    }

    ImGui::Dummy(ImVec2(0.0f, 20.0f));
    ImGui::EndChild();
    ImGui::PopStyleVar(3);
    ImGui::PopStyleColor();
}

// ============================================================================
// 4. LIBRARY VIEW (Music / Liked / Playlists / Videos + Spotify Importer + Backup)
// ============================================================================

void VeloxApp::render_library_view(float width, float height) {
    const bool tr = is_tr_lang();
    ImGui::PushStyleColor(ImGuiCol_ChildBg, ImVec4(0, 0, 0, 0));
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 20.0f));
    ImGui::BeginChild("##library_scroll", ImVec2(width, height), false);

    const float inner_w = std::max(320.0f, width - 56.0f);
    const auto all_tracks = music_library_.tracks();
    const auto liked_ids = music_library_.liked_ids();
    const auto playlists = music_library_.playlists();
    const auto play_snap = audio_player_ ? audio_player_->snapshot() : StudioPlaybackSnapshot{};

    // Header row: Title + Spotify/M3U Importer + Backup Export/Import
    ImGui::PushFont(fonts_.title);
    ImGui::TextUnformatted(tr ? "Kitaplık" : "Library");
    ImGui::PopFont();

    ImGui::SameLine(std::max(180.0f, inner_w - 506.0f));
    if (draw_ghost_button(tr ? "Wi-Fi Aktar" : "Wi-Fi Sync", ImVec2(104.0f, 32.0f))) {
        if (lan_sync_) lan_sync_->set_download_dir(output_dir_);
        show_lan_sync_modal_ = true;
    }
    ImGui::SameLine(0.0f, 8.0f);
    if (draw_primary_button(tr ? "Spotify / .m3u Aktar" : "Import Spotify/.m3u", ImVec2(174.0f, 32.0f))) {
        show_bulk_playlist_modal_ = true;
    }
    ImGui::SameLine(0.0f, 8.0f);
    if (draw_ghost_button(tr ? "Yedekle" : "Export", ImVec2(98.0f, 32.0f))) {
        const auto bp = output_dir_ / "velox_library_backup.json";
        std::ofstream out(bp, std::ios::binary | std::ios::trunc);
        if (out) {
            out << music_library_.export_backup_json();
            Win32Platform::reveal_in_explorer(bp);
            library_status_toast_ = tr ? "Kitaplık yedeği dışa aktarıldı." : "Library backup exported.";
            library_toast_until_ = ImGui::GetTime() + 4.0;
        }
    }
    ImGui::SameLine(0.0f, 8.0f);
    if (draw_ghost_button(tr ? "Geri Yükle" : "Restore", ImVec2(106.0f, 32.0f))) {
        if (auto p = platform_.pick_text_file()) {
            std::ifstream in(*p, std::ios::binary);
            std::string raw((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
            auto res = music_library_.import_backup_json(raw);
            library_status_toast_ = res
                ? (tr ? std::format("{} parça geri yüklendi.", *res)
                      : std::format("Restored {} tracks.", *res))
                : res.error().message;
            library_toast_until_ = ImGui::GetTime() + 4.5;
        }
    }

    ImGui::Dummy(ImVec2(0.0f, 10.0f));

    // Sub-tabs: Music | Liked | Playlists | Videos
    const char* tabs[4] = {
        tr ? "Müzikler" : "Music",
        tr ? "Beğenilenler" : "Liked",
        tr ? "Listeler" : "Playlists",
        tr ? "Videolar" : "Videos"
    };
    for (int i = 0; i < 4; ++i) {
        if (i > 0) ImGui::SameLine(0.0f, 8.0f);
        if ((library_tab_idx_ == i)
                ? draw_primary_button(tabs[i], ImVec2(106.0f, 30.0f))
                : draw_ghost_button(tabs[i], ImVec2(106.0f, 30.0f))) {
            library_tab_idx_ = i;
            if (i != 2) active_playlist_id_.clear();
        }
    }

    // Filter + Sort controls on right
    ImGui::SameLine(std::max(460.0f, inner_w - 310.0f));
    ImGui::SetNextItemWidth(178.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_FramePadding, ImVec2(10.0f, 6.0f));
    ImGui::InputTextWithHint("##lib_filter", tr ? "Kitaplıkta filtrele..." : "Filter library...",
                             library_filter_buf_, sizeof(library_filter_buf_));
    ImGui::PopStyleVar();
    ImGui::SameLine(0.0f, 8.0f);
    const char* sort_labels[3] = {
        tr ? "En Yeni" : "Newest",
        "A - Z",
        tr ? "Sanatçı" : "Artist"
    };
    ImGui::SetNextItemWidth(116.0f);
    ImGui::Combo("##lib_sort", &library_sort_idx_, sort_labels, 3);

    if (!library_status_toast_.empty() && ImGui::GetTime() < library_toast_until_) {
        ImGui::Dummy(ImVec2(0.0f, 8.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.accent_bg);
        ImGui::TextUnformatted(library_status_toast_.c_str());
        ImGui::PopStyleColor();
    }

    ImGui::Dummy(ImVec2(0.0f, 12.0f));

    // Playlists tab
    if (library_tab_idx_ == 2 && active_playlist_id_.empty()) {
        ImGui::SetNextItemWidth(260.0f);
        ImGui::InputTextWithHint("##new_pl_name", tr ? "Yeni çalma listesi adı..." : "New playlist name...",
                                 new_playlist_name_buf_, sizeof(new_playlist_name_buf_));
        ImGui::SameLine(0.0f, 8.0f);
        if (draw_primary_button(tr ? "+ Liste Oluştur" : "+ Create Playlist", ImVec2(142.0f, 32.0f))) {
            if (std::strlen(new_playlist_name_buf_) > 0) {
                music_library_.create_playlist(new_playlist_name_buf_);
                new_playlist_name_buf_[0] = '\0';
            }
        }
        ImGui::Dummy(ImVec2(0.0f, 12.0f));

        if (playlists.empty()) {
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            ImGui::TextUnformatted(tr ? "Henüz çalma listesi yok. Yukarıdan oluştur veya Spotify'dan aktar."
                                      : "No playlists yet. Create one above or import from Spotify/.m3u.");
            ImGui::PopStyleColor();
        } else {
            for (std::size_t i = 0; i < playlists.size(); ++i) {
                const auto& pl = playlists[i];
                ImGui::PushID(static_cast<int>(7000 + i));
                ImGui::PushStyleColor(ImGuiCol_ChildBg, pal_.bg_surface);
                ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 10.0f);
                ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 1.0f);
                ImGui::BeginChild("##pl_row", ImVec2(inner_w, 60.0f), true, ImGuiWindowFlags_NoScrollbar);

                ImGui::SetCursorPos(ImVec2(16.0f, 10.0f));
                ImGui::PushFont(fonts_.semibold);
                ImGui::TextUnformatted(pl.name.c_str());
                ImGui::PopFont();
                ImGui::SetCursorPos(ImVec2(16.0f, 34.0f));
                ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
                ImGui::Text("%zu %s", pl.track_ids.size(), tr ? "şarkı" : "tracks");
                ImGui::PopStyleColor();

                ImGui::SetCursorPos(ImVec2(inner_w - 196.0f, 14.0f));
                if (draw_primary_button(tr ? "Aç" : "Open", ImVec2(88.0f, 30.0f))) {
                    active_playlist_id_ = pl.id;
                }
                ImGui::SameLine(0.0f, 8.0f);
                if (draw_ghost_button(tr ? "Sil" : "Delete", ImVec2(84.0f, 30.0f))) {
                    music_library_.delete_playlist(pl.id);
                }
                ImGui::EndChild();
                ImGui::PopStyleVar(2);
                ImGui::PopStyleColor();
                ImGui::PopID();
                ImGui::Dummy(ImVec2(0.0f, 6.0f));
            }
        }

        ImGui::EndChild();
        ImGui::PopStyleVar(3);
        ImGui::PopStyleColor();
        return;
    }

    // Build filtered track vector for Music / Liked / Active Playlist / Videos
    std::vector<core::LibraryTrack> list;
    const std::string qf = sv_to_lower(library_filter_buf_);

    if (library_tab_idx_ == 2 && !active_playlist_id_.empty()) {
        // Show playlist header + back button
        std::string pl_title = "Playlist";
        std::set<std::string> member_ids;
        for (const auto& pl : playlists) {
            if (pl.id == active_playlist_id_) {
                pl_title = pl.name;
                member_ids.insert(pl.track_ids.begin(), pl.track_ids.end());
                break;
            }
        }
        if (draw_ghost_button(tr ? "<- Listeler" : "<- Playlists", ImVec2(104.0f, 30.0f))) {
            active_playlist_id_.clear();
        }
        ImGui::SameLine(0.0f, 12.0f);
        ImGui::PushFont(fonts_.semibold);
        ImGui::TextUnformatted(pl_title.c_str());
        ImGui::PopFont();
        ImGui::Dummy(ImVec2(0.0f, 8.0f));

        for (const auto& t : all_tracks) {
            if (member_ids.contains(t.id)) list.push_back(t);
        }
    } else {
        for (const auto& t : all_tracks) {
            if (library_tab_idx_ == 0 && t.is_video) continue;
            if (library_tab_idx_ == 1 && !liked_ids.contains(t.video_id)) continue;
            if (library_tab_idx_ == 3 && !t.is_video) continue;
            if (!qf.empty() &&
                sv_to_lower(t.title).find(qf) == std::string::npos &&
                sv_to_lower(t.artist).find(qf) == std::string::npos) {
                continue;
            }
            list.push_back(t);
        }
    }

    // Apply Sort
    if (library_sort_idx_ == 1) {
        std::sort(list.begin(), list.end(), [](const auto& a, const auto& b) {
            return sv_to_lower(a.title) < sv_to_lower(b.title);
        });
    } else if (library_sort_idx_ == 2) {
        std::sort(list.begin(), list.end(), [](const auto& a, const auto& b) {
            return sv_to_lower(a.artist) < sv_to_lower(b.artist);
        });
    } else {
        std::sort(list.begin(), list.end(), [](const auto& a, const auto& b) {
            return a.added_at_ms > b.added_at_ms;
        });
    }

    if (!list.empty() && library_tab_idx_ != 3) {
        if (draw_primary_button(tr ? "Tümünü Çal" : "Play All", ImVec2(124.0f, 34.0f))) {
            if (audio_player_) audio_player_->play_track(list[0], list);
        }
        ImGui::SameLine(0.0f, 8.0f);
        if (draw_ghost_button(tr ? "Karıştır" : "Shuffle", ImVec2(106.0f, 34.0f))) {
            if (audio_player_) {
                if (!audio_player_->snapshot().shuffle) audio_player_->toggle_shuffle();
                audio_player_->play_track(list[0], list);
            }
        }
        ImGui::Dummy(ImVec2(0.0f, 10.0f));
    }

    if (list.empty()) {
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        ImGui::TextUnformatted(tr ? "Bu sekmede henüz parça yok. Keşfet veya Ara'dan dinleyip indirebilirsin."
                                  : "No tracks here yet. Discover or search songs to play & download.");
        ImGui::PopStyleColor();
    } else {
        for (std::size_t i = 0; i < list.size(); ++i) {
            const auto& t = list[i];
            const bool is_cur = play_snap.has_track && play_snap.current_track.video_id == t.video_id;
            const bool liked = liked_ids.contains(t.video_id);
            std::error_code f_ec;
            const auto local_fp = t.local_media_path.empty() ? std::filesystem::path{} : core::utf8_to_path(t.local_media_path);
            const bool has_local = !local_fp.empty() && std::filesystem::exists(local_fp, f_ec);

            ImGui::PushID(static_cast<int>(8000 + i));
            const ImVec2 row_pos = ImGui::GetCursorScreenPos();
            const bool row_hov = ImGui::IsMouseHoveringRect(
                row_pos, ImVec2(row_pos.x + inner_w, row_pos.y + 74.0f));
            const float row_h = 74.0f;
            const ImVec4 row_bg = is_cur
                ? ImVec4(pal_.bg_surface_hover.x, pal_.bg_surface_hover.y, pal_.bg_surface_hover.z, 0.88f)
                : (row_hov ? ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, 0.78f)
                           : ImVec4(0.0f, 0.0f, 0.0f, 0.0f));
            ImGui::PushStyleColor(ImGuiCol_ChildBg, row_bg);
            ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 10.0f);
            ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
            ImGui::BeginChild("##lib_row", ImVec2(inner_w, row_h), false, ImGuiWindowFlags_NoScrollbar);

            ImDrawList* dl = ImGui::GetWindowDrawList();
            const ImVec2 rp = ImGui::GetWindowPos();
            const ImVec2 a0(rp.x + 12.0f, rp.y + 9.0f);
            const ImVec2 a1(a0.x + 56.0f, a0.y + 56.0f);
            if (auto* srv = get_url_thumbnail(t.thumbnail_url)) {
                dl->AddImageRounded(reinterpret_cast<ImTextureID>(srv), a0, a1,
                                    ImVec2(0.1875f, 0.125f), ImVec2(0.8125f, 0.875f), IM_COL32_WHITE, 7.0f);
                dl->AddRect(a0, a1, to_u32(pal_.border), 7.0f, 0, 1.0f);
            } else {
                dl->AddRectFilled(a0, a1, to_u32(pal_.bg_input), 7.0f);
            }

            const float actions_w = 232.0f;
            const float text_w = std::max(160.0f, inner_w - 86.0f - actions_w);

            ImGui::SetCursorPos(ImVec2(84.0f, 13.0f));
            ImGui::PushFont(fonts_.semibold);
            ImGui::PushStyleColor(ImGuiCol_Text, is_cur ? pal_.accent_bg : pal_.text_primary);
            if (ImGui::Selectable(std::format("{}##lp", sv_truncate(t.title, 78)).c_str(),
                                  false, 0, ImVec2(text_w, 24.0f))) {
                if (t.is_video && has_local) {
                    open_video_preview(local_fp, t.title);
                } else if (audio_player_) {
                    audio_player_->play_track(t, list);
                }
            }
            ImGui::PopStyleColor();
            ImGui::PopFont();

            ImGui::SetCursorPos(ImVec2(84.0f, 41.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            const std::string tag = has_local ? (tr ? "Çevrimdışı" : "Offline") : "Stream";
            if (ImGui::Selectable(std::format("{}  ·  {}##la", t.artist, tag).c_str(),
                                  false, 0, ImVec2(text_w, 22.0f))) {
                open_artist_profile(t.artist);
            }
            ImGui::PopStyleColor();

            const float ax = inner_w - actions_w + 6.0f;
            ImGui::SetCursorPos(ImVec2(ax, 27.0f));
            ImGui::PushFont(fonts_.mono);
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(sv_fmt_mmss(t.duration_seconds).c_str());
            ImGui::PopStyleColor();
            ImGui::PopFont();

            ImGui::SetCursorPos(ImVec2(ax + 58.0f, 19.0f));
            if (draw_studio_icon_btn("##l_play",
                                     (is_cur && play_snap.is_playing) ? StudioIcon::Pause : StudioIcon::Play,
                                     36.0f, pal_, is_cur || row_hov, false,
                                     tr ? "Çal / Duraklat" : "Play / Pause")) {
                if (t.is_video && has_local) open_video_preview(local_fp, t.title);
                else if (audio_player_) {
                    if (is_cur) audio_player_->toggle_play_pause();
                    else audio_player_->play_track(t, list);
                }
            }
            ImGui::SameLine(0.0f, 6.0f);
            if (draw_studio_icon_btn("##l_like",
                                     liked ? StudioIcon::HeartFilled : StudioIcon::HeartOutline,
                                     36.0f, pal_, false, liked, tr ? "Beğen" : "Like")) {
                music_library_.toggle_like(t.video_id);
            }
            ImGui::SameLine(0.0f, 6.0f);
            if (draw_studio_icon_btn("##l_more", StudioIcon::More, 36.0f, pal_, false, false,
                                     tr ? "Diğer" : "More")) {
                ImGui::OpenPopup("##track_ctx");
            }
            if (ImGui::BeginPopup("##track_ctx")) {
                if (ImGui::MenuItem(tr ? "Sıraya Ekle" : "Add to Queue")) {
                    if (audio_player_) audio_player_->add_to_queue(t);
                }
                if (ImGui::MenuItem(tr ? "Sanatçıya Git" : "Go to Artist")) {
                    open_artist_profile(t.artist);
                }
                if (has_local && ImGui::MenuItem(tr ? "Klasörde Göster" : "Show in Explorer")) {
                    Win32Platform::reveal_in_explorer(local_fp);
                }
                if (!playlists.empty() && ImGui::BeginMenu(tr ? "Listeye Ekle" : "Add to Playlist")) {
                    for (const auto& pl : playlists) {
                        if (ImGui::MenuItem(pl.name.c_str())) {
                            music_library_.add_track_to_playlist(pl.id, t.id);
                        }
                    }
                    ImGui::EndMenu();
                }
                ImGui::Separator();
                if (ImGui::MenuItem(tr ? "Sil (5 sn Geri Al)" : "Delete (5s Undo)")) {
                    if (pending_undo_delete_.has_value()) {
                        music_library_.finalize_delete_file(pending_undo_delete_->track);
                    }
                    pending_undo_delete_ = music_library_.detach_for_undo(t.id);
                    undo_delete_deadline_ = ImGui::GetTime() + 5.0;
                }
                ImGui::EndPopup();
            }
            ImGui::SameLine(0.0f, 6.0f);
            if (has_local) {
                if (draw_studio_icon_btn("##l_fld", StudioIcon::Folder, 36.0f, pal_, false, false,
                                         tr ? "Klasörde Göster" : "Show in Explorer")) {
                    Win32Platform::reveal_in_explorer(local_fp);
                }
            } else {
                if (draw_studio_icon_btn("##l_dl", StudioIcon::Download, 36.0f, pal_, false, false,
                                         tr ? "Çevrimdışı İndir" : "Save Offline")) {
                    core::SearchTrack st;
                    st.video_id = t.video_id;
                    st.title = t.title;
                    st.artist = t.artist;
                    enqueue_track_audio_download(st);
                }
            }

            if (!row_hov && !is_cur) {
                dl->AddLine(ImVec2(rp.x + 84.0f, rp.y + row_h - 1.0f), ImVec2(rp.x + inner_w - 10.0f, rp.y + row_h - 1.0f),
                            to_u32(ImVec4(pal_.border.x, pal_.border.y, pal_.border.z, 0.35f)), 1.0f);
            }

            ImGui::EndChild();
            ImGui::PopStyleVar(2);
            ImGui::PopStyleColor();
            ImGui::PopID();
        }
    }

    ImGui::Dummy(ImVec2(0.0f, 20.0f));
    ImGui::EndChild();
    ImGui::PopStyleVar(3);
    ImGui::PopStyleColor();
}

// ============================================================================
// 5. VELOX WRAPPED & LOCAL PROFILE SECTION (Inside Stats View)
// ============================================================================

void VeloxApp::render_wrapped_section(float inner_w) {
    const bool tr = is_tr_lang();
    const auto stats = music_library_.stats();
    const auto prof = music_library_.profile();
    const float glass_a = bg_wallpaper_tex_.srv ? surface_opacity_ : 1.0f;

    ImGui::Dummy(ImVec2(0.0f, 18.0f));
    ImGui::PushFont(fonts_.title);
    ImGui::TextUnformatted(tr ? "VELOX Wrapped  ·  Dinleme İstatistikleri" : "VELOX Wrapped  ·  Listening Insights");
    ImGui::PopFont();
    ImGui::Dummy(ImVec2(0.0f, 10.0f));

    // Profile + Listening Summary Strip
    const float gap = 12.0f;
    const float cw = (inner_w - gap * 2.0f) / 3.0f;
    const std::uint64_t mins = stats.total_listened_seconds / 60;
    const std::string time_val = mins >= 60
        ? std::format("{}h {}m", mins / 60, mins % 60)
        : std::format("{} min", mins);

    auto metric = [&](const char* id, const char* lbl, const std::string& val, const std::string& sub) {
        ImGui::PushStyleColor(ImGuiCol_ChildBg,
                              ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, glass_a));
        ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 10.0f);
        ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 1.0f);
        ImGui::BeginChild(id, ImVec2(cw, 98.0f), true, ImGuiWindowFlags_NoScrollbar);
        ImGui::SetCursorPos(ImVec2(14.0f, 12.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
        ImGui::TextUnformatted(lbl);
        ImGui::PopStyleColor();
        ImGui::SetCursorPos(ImVec2(14.0f, 36.0f));
        ImGui::PushFont(fonts_.title);
        ImGui::TextUnformatted(val.c_str());
        ImGui::PopFont();
        ImGui::SetCursorPos(ImVec2(14.0f, 68.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        ImGui::TextUnformatted(sub.c_str());
        ImGui::PopStyleColor();
        ImGui::EndChild();
        ImGui::PopStyleVar(2);
        ImGui::PopStyleColor();
    };

    metric("##wr_time", tr ? "TOPLAM DİNLEME" : "TOTAL LISTENING",
           time_val, tr ? "Yerel cihaz istatistiği" : "100% local on-device");
    ImGui::SameLine(0.0f, gap);
    metric("##wr_plays", tr ? "TOPLAM ÇALMA" : "TOTAL PLAYS",
           std::to_string(stats.total_plays),
           std::format("{} {}", stats.track_stats.size(), tr ? "farklı şarkı" : "unique tracks"));
    ImGui::SameLine(0.0f, gap);
    metric("##wr_prof", tr ? "YEREL PROFİL" : "LOCAL PROFILE",
           prof.name.empty() ? "VELOX" : prof.name,
           prof.bio.empty() ? (tr ? "Yalnızca bu PC'de saklanır" : "Stored locally on this PC") : prof.bio);

    // Top Artists & Top Songs 2-column card
    std::vector<std::pair<std::string, std::uint64_t>> top_artists(stats.artist_plays.begin(), stats.artist_plays.end());
    std::sort(top_artists.begin(), top_artists.end(),
              [](const auto& a, const auto& b) { return a.second > b.second; });

    std::vector<core::TrackStatEntry> top_tracks;
    for (const auto& [_, ts] : stats.track_stats) top_tracks.push_back(ts);
    std::sort(top_tracks.begin(), top_tracks.end(),
              [](const auto& a, const auto& b) { return a.play_count > b.play_count; });

    if (!top_artists.empty() || !top_tracks.empty()) {
        ImGui::Dummy(ImVec2(0.0f, 12.0f));
        const float half = (inner_w - gap) * 0.5f;

        ImGui::PushStyleColor(ImGuiCol_ChildBg,
                              ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, glass_a));
        ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 10.0f);
        ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 1.0f);
        ImGui::BeginChild("##wr_artists", ImVec2(half, 186.0f), true, ImGuiWindowFlags_NoScrollbar);
        ImGui::SetCursorPos(ImVec2(16.0f, 14.0f));
        ImGui::PushFont(fonts_.semibold);
        ImGui::TextUnformatted(tr ? "En Çok Dinlenen Sanatçılar" : "Top Artists");
        ImGui::PopFont();
        const std::size_t na = std::min<std::size_t>(5, top_artists.size());
        for (std::size_t i = 0; i < na; ++i) {
            ImGui::SetCursorPos(ImVec2(16.0f, 44.0f + static_cast<float>(i) * 26.0f));
            if (ImGui::Selectable(std::format("{}. {}  ({}x)##wa", i + 1,
                                              sv_truncate(top_artists[i].first, 28),
                                              top_artists[i].second).c_str(),
                                  false, 0, ImVec2(half - 32.0f, 22.0f))) {
                open_artist_profile(top_artists[i].first);
            }
        }
        ImGui::EndChild();
        ImGui::PopStyleVar(2);
        ImGui::PopStyleColor();

        ImGui::SameLine(0.0f, gap);

        ImGui::PushStyleColor(ImGuiCol_ChildBg,
                              ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, glass_a));
        ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 10.0f);
        ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 1.0f);
        ImGui::BeginChild("##wr_tracks", ImVec2(half, 186.0f), true, ImGuiWindowFlags_NoScrollbar);
        ImGui::SetCursorPos(ImVec2(16.0f, 14.0f));
        ImGui::PushFont(fonts_.semibold);
        ImGui::TextUnformatted(tr ? "En Çok Çalınan Şarkılar" : "Top Tracks");
        ImGui::PopFont();
        const std::size_t nt = std::min<std::size_t>(5, top_tracks.size());
        for (std::size_t i = 0; i < nt; ++i) {
            ImGui::SetCursorPos(ImVec2(16.0f, 44.0f + static_cast<float>(i) * 26.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_primary);
            ImGui::Text("%zu. %s  (%llux)", i + 1, sv_truncate(top_tracks[i].title, 30).c_str(),
                        static_cast<unsigned long long>(top_tracks[i].play_count));
            ImGui::PopStyleColor();
        }
        ImGui::EndChild();
        ImGui::PopStyleVar(2);
        ImGui::PopStyleColor();
    }
}

// ============================================================================
// 6. PERSISTENT SPOTIFY-GRADE BOTTOM PLAYER BAR (74px)
// ============================================================================

void VeloxApp::render_undo_delete_banner(float width) {
    if (!pending_undo_delete_.has_value()) return;
    const bool tr = is_tr_lang();
    const int secs = std::max(1, static_cast<int>(std::ceil(undo_delete_deadline_ - ImGui::GetTime())));

    ImGui::PushStyleColor(ImGuiCol_ChildBg, pal_.bg_surface);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
    ImGui::BeginChild("##undo_del_bar", ImVec2(width, 40.0f), false, ImGuiWindowFlags_NoScrollbar);
    ImDrawList* dl = ImGui::GetWindowDrawList();
    const ImVec2 wp = ImGui::GetWindowPos();
    dl->AddLine(wp, ImVec2(wp.x + width, wp.y), to_u32(pal_.accent_bg), 1.5f);

    ImGui::SetCursorPos(ImVec2(20.0f, 11.0f));
    const std::string msg = tr
        ? std::format("Silindi: {} ({}s)", sv_truncate(pending_undo_delete_->track.title, 48), secs)
        : std::format("Deleted: {} ({}s)", sv_truncate(pending_undo_delete_->track.title, 48), secs);
    ImGui::TextUnformatted(msg.c_str());

    ImGui::SetCursorPos(ImVec2(width - 120.0f, 5.0f));
    if (draw_primary_button(tr ? "Geri Al" : "Undo", ImVec2(98.0f, 28.0f))) {
        music_library_.restore_detached(*pending_undo_delete_);
        pending_undo_delete_.reset();
    }
    ImGui::EndChild();
    ImGui::PopStyleVar(2);
    ImGui::PopStyleColor();
}

void VeloxApp::render_player_dock(float width) {
    if (!audio_player_) return;
    const auto snap = audio_player_->snapshot();
    if (!snap.has_track) return;
    const bool tr = is_tr_lang();

    const float glass_a = bg_wallpaper_tex_.srv ? std::max(surface_opacity_, 0.90f) : 1.0f;
    ImGui::PushStyleColor(ImGuiCol_ChildBg,
                          ImVec4(pal_.bg_surface.x, pal_.bg_surface.y, pal_.bg_surface.z, glass_a));
    ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 0.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_ChildBorderSize, 0.0f);
    ImGui::BeginChild("##player_dock", ImVec2(width, 90.0f), false,
                      ImGuiWindowFlags_NoScrollbar | ImGuiWindowFlags_NoScrollWithMouse);

    ImDrawList* dl = ImGui::GetWindowDrawList();
    const ImVec2 wp = ImGui::GetWindowPos();
    dl->AddLine(wp, ImVec2(wp.x + width, wp.y), to_u32(pal_.border_strong), 1.0f);

    // LEFT: Cover Art (62x62) + Title + Clickable Artist + Like
    const ImVec2 a0(wp.x + 18.0f, wp.y + 14.0f);
    const ImVec2 a1(a0.x + 62.0f, a0.y + 62.0f);
    if (auto* srv = get_url_thumbnail(snap.current_track.thumbnail_url)) {
        dl->AddImageRounded(reinterpret_cast<ImTextureID>(srv), a0, a1,
                            ImVec2(0.1875f, 0.125f), ImVec2(0.8125f, 0.875f), IM_COL32_WHITE, 10.0f);
        dl->AddRect(a0, a1, to_u32(pal_.border), 10.0f, 0, 1.0f);
    } else {
        dl->AddRectFilled(a0, a1, to_u32(pal_.bg_input), 10.0f);
    }

    const float left_text_w = std::clamp(width * 0.25f, 175.0f, 300.0f);
    ImGui::SetCursorPos(ImVec2(92.0f, 18.0f));
    ImGui::PushFont(fonts_.semibold);
    ImGui::TextUnformatted(sv_truncate(snap.current_track.title, 34).c_str());
    ImGui::PopFont();

    ImGui::SetCursorPos(ImVec2(92.0f, 47.0f));
    ImGui::PushFont(fonts_.small);
    ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
    if (ImGui::Selectable(std::format("{}##pl_art", sv_truncate(snap.current_track.artist, 30)).c_str(),
                          false, 0, ImVec2(left_text_w - 44.0f, 22.0f))) {
        open_artist_profile(snap.current_track.artist);
    }
    ImGui::PopStyleColor();
    ImGui::PopFont();

    const bool liked = music_library_.is_liked(snap.current_track.video_id);
    ImGui::SetCursorPos(ImVec2(92.0f + left_text_w - 36.0f, 28.0f));
    if (draw_studio_icon_btn("##pl_like",
                             liked ? StudioIcon::HeartFilled : StudioIcon::HeartOutline,
                             34.0f, pal_, false, liked, tr ? "Beğen" : "Like")) {
        music_library_.upsert_track(snap.current_track);
        music_library_.toggle_like(snap.current_track.video_id);
    }

    // CENTER: Handcrafted Vector Transport Controls + Interactive Seek Bar
    const float center_x = width * 0.5f;
    ImGui::SetCursorPos(ImVec2(center_x - 106.0f, 12.0f));
    if (draw_studio_icon_btn("##pl_shf", StudioIcon::Shuffle, 34.0f, pal_, false, snap.shuffle,
                             tr ? "Karıştır" : "Shuffle")) {
        audio_player_->toggle_shuffle();
    }
    ImGui::SameLine(0.0f, 8.0f);
    if (draw_studio_icon_btn("##pl_prev", StudioIcon::Prev, 34.0f, pal_, false, false,
                             tr ? "Önceki" : "Previous")) {
        audio_player_->skip_previous();
    }
    ImGui::SameLine(0.0f, 10.0f);
    ImGui::SetCursorPosY(8.0f);
    if (draw_studio_icon_btn("##pl_play",
                             snap.is_playing ? StudioIcon::Pause : StudioIcon::Play,
                             42.0f, pal_, true, false,
                             tr ? "Oynat / Duraklat (Space)" : "Play / Pause (Space)")) {
        audio_player_->toggle_play_pause();
    }
    ImGui::SameLine(0.0f, 10.0f);
    ImGui::SetCursorPosY(12.0f);
    if (draw_studio_icon_btn("##pl_next", StudioIcon::Next, 34.0f, pal_, false, false,
                             tr ? "Sonraki" : "Next")) {
        audio_player_->skip_next();
    }
    ImGui::SameLine(0.0f, 8.0f);
    if (draw_studio_icon_btn("##pl_rep",
                             snap.repeat == RepeatMode::One ? StudioIcon::RepeatOne : StudioIcon::Repeat,
                             34.0f, pal_, false, snap.repeat != RepeatMode::Off,
                             tr ? "Tekrarla" : "Repeat")) {
        audio_player_->cycle_repeat();
    }

    // Seek Bar + Timestamps
    const float seek_w = std::clamp(width * 0.36f, 200.0f, 480.0f);
    const float seek_x = center_x - seek_w * 0.5f;
    ImGui::PushFont(fonts_.mono);
    ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
    const std::string cur_t = sv_fmt_mmss(snap.position_ms / 1000);
    const std::string tot_t = sv_fmt_mmss(snap.duration_ms / 1000);
    ImGui::SetCursorPos(ImVec2(seek_x - 48.0f, 58.0f));
    ImGui::TextUnformatted(cur_t.c_str());
    ImGui::SetCursorPos(ImVec2(seek_x + seek_w + 10.0f, 58.0f));
    ImGui::TextUnformatted(tot_t.c_str());
    ImGui::PopStyleColor();
    ImGui::PopFont();

    // Custom crisp clickable seek track
    ImGui::SetCursorPos(ImVec2(seek_x, 55.0f));
    ImGui::InvisibleButton("##seek_track", ImVec2(seek_w, 20.0f));
    const ImVec2 sb0(wp.x + seek_x, wp.y + 63.0f);
    const ImVec2 sb1(sb0.x + seek_w, sb0.y + 4.5f);
    const float frac = snap.duration_ms > 0
        ? std::clamp(static_cast<float>(snap.position_ms) / static_cast<float>(snap.duration_ms), 0.0f, 1.0f)
        : 0.0f;
    dl->AddRectFilled(sb0, sb1, to_u32(pal_.progress_track), 2.5f);
    dl->AddRectFilled(sb0, ImVec2(sb0.x + seek_w * frac, sb1.y), to_u32(pal_.accent_bg), 2.5f);
    if (ImGui::IsItemHovered() || ImGui::IsItemActive()) {
        dl->AddCircleFilled(ImVec2(sb0.x + seek_w * frac, sb0.y + 2.2f), 6.5f, to_u32(pal_.accent_bg), 16);
        if (ImGui::IsItemClicked() || (ImGui::IsItemActive() && ImGui::IsMouseDragging(0))) {
            const float mx = ImGui::GetIO().MousePos.x;
            const float p = std::clamp((mx - sb0.x) / seek_w, 0.0f, 1.0f);
            if (snap.duration_ms > 0) {
                audio_player_->seek_to_ms(static_cast<std::uint64_t>(p * static_cast<float>(snap.duration_ms)));
            }
        }
    }

    // Status error or SponsorBlock toast subtly above right cluster if present
    if (!snap.sponsor_toast.empty()) {
        ImGui::SetCursorPos(ImVec2(center_x + 124.0f, 14.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.accent_bg);
        ImGui::TextUnformatted(snap.sponsor_toast.c_str());
        ImGui::PopStyleColor();
    } else if (!snap.status_error.empty()) {
        ImGui::SetCursorPos(ImVec2(center_x + 124.0f, 14.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.danger_fg);
        ImGui::TextUnformatted(sv_truncate(snap.status_error, 26).c_str());
        ImGui::PopStyleColor();
    }

    // RIGHT: Crisp Vector Lyrics | Queue | EQ | Slim Volume Bar
    const float right_w = 270.0f;
    const float rx = std::max(center_x + seek_w * 0.5f + 56.0f, width - right_w - 18.0f);
    ImGui::SetCursorPos(ImVec2(rx, 24.0f));
    if (draw_studio_icon_btn("##pl_lyr", StudioIcon::Lyrics, 34.0f, pal_, false, show_lyrics_modal_,
                             tr ? "Şarkı Sözleri" : "Synced Lyrics")) {
        show_lyrics_modal_ = !show_lyrics_modal_;
        lyrics_export_notice_.clear();
    }
    ImGui::SameLine(0.0f, 6.0f);
    if (draw_studio_icon_btn("##pl_q", StudioIcon::QueueList, 34.0f, pal_, false, show_player_queue_modal_,
                             tr ? "Sıradakiler & Radyo" : "Queue & Radio")) {
        show_player_queue_modal_ = !show_player_queue_modal_;
    }
    ImGui::SameLine(0.0f, 6.0f);
    const bool fx_active = snap.eq_enabled || snap.loudness_normalize || snap.mood != AudioMood::Normal;
    if (draw_studio_icon_btn("##pl_eq", StudioIcon::Eq, 34.0f, pal_, false, fx_active || show_eq_modal_,
                             tr ? "5-Bant Ekolayzer & Atmosfer" : "5-Band EQ & Mood")) {
        show_eq_modal_ = !show_eq_modal_;
    }

    // Custom sleek volume bar (no clunky default slider box)
    const float vol_x = rx + 128.0f;
    const float vol_w = std::max(74.0f, width - vol_x - 22.0f);
    ImGui::SetCursorPos(ImVec2(vol_x, 32.0f));
    ImGui::InvisibleButton("##pl_vol_bar", ImVec2(vol_w, 18.0f));
    const ImVec2 vb0(wp.x + vol_x, wp.y + 39.0f);
    const ImVec2 vb1(vb0.x + vol_w, vb0.y + 4.5f);
    dl->AddRectFilled(vb0, vb1, to_u32(pal_.progress_track), 2.5f);
    dl->AddRectFilled(vb0, ImVec2(vb0.x + vol_w * snap.volume, vb1.y), to_u32(pal_.text_primary), 2.5f);
    if (ImGui::IsItemHovered() || ImGui::IsItemActive()) {
        dl->AddCircleFilled(ImVec2(vb0.x + vol_w * snap.volume, vb0.y + 2.2f), 6.0f, to_u32(pal_.accent_bg), 14);
        if (ImGui::IsItemClicked() || (ImGui::IsItemActive() && ImGui::IsMouseDragging(0))) {
            const float nv = std::clamp((ImGui::GetIO().MousePos.x - vb0.x) / vol_w, 0.0f, 1.0f);
            audio_player_->set_volume(nv);
        }
    }

    ImGui::EndChild();
    ImGui::PopStyleVar(2);
    ImGui::PopStyleColor();
}

// ============================================================================
// 7. SYNCED KARAOKE LYRICS MODAL + SHARE CARD EXPORTER
// ============================================================================

void VeloxApp::render_lyrics_modal() {
    if (!audio_player_) { show_lyrics_modal_ = false; return; }
    const auto snap = audio_player_->snapshot();
    const bool tr = is_tr_lang();

    ImGui::OpenPopup("##velox_lyrics_modal");
    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 sz(std::min(620.0f, vp->Size.x - 60.0f), std::min(600.0f, vp->Size.y - 80.0f));
    ImGui::SetNextWindowPos(ImVec2(vp->Pos.x + (vp->Size.x - sz.x) * 0.5f,
                                   vp->Pos.y + (vp->Size.y - sz.y) * 0.5f), ImGuiCond_Always);
    ImGui::SetNextWindowSize(sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 22.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 14.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.border_strong);

    if (ImGui::BeginPopupModal("##velox_lyrics_modal", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove)) {
        if (ImGui::IsKeyPressed(ImGuiKey_Escape, false)) {
            show_lyrics_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        if (snap.current_track.video_id != lyrics_track_id_) {
            lyrics_track_id_ = snap.current_track.video_id;
            selected_lyric_lines_.clear();
        }
        ImGui::PushFont(fonts_.title);
        ImGui::TextUnformatted(sv_truncate(snap.current_track.title, 44).c_str());
        ImGui::PopFont();
        ImGui::SameLine(sz.x - 56.0f);
        if (draw_ghost_button("X", ImVec2(32.0f, 30.0f))) {
            show_lyrics_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        ImGui::TextUnformatted(snap.current_track.artist.c_str());
        ImGui::PopStyleColor();
        ImGui::Dummy(ImVec2(0.0f, 8.0f));

        ImGui::BeginChild("##lyrics_body", ImVec2(sz.x - 48.0f, sz.y - 154.0f), false);
        if (snap.lyrics_loading) {
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            ImGui::TextUnformatted(tr ? "Canlı sözler getiriliyor (LRCLIB)..." : "Fetching synced lyrics (LRCLIB)...");
            ImGui::PopStyleColor();
        } else if (snap.lyrics.instrumental) {
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            ImGui::TextUnformatted(tr ? "Enstrümantal parça." : "Instrumental track.");
            ImGui::PopStyleColor();
        } else if (snap.lyrics.has_synced()) {
            const int active = core::active_lyric_index(snap.lyrics.synced_lines, snap.position_ms);
            for (int i = 0; i < static_cast<int>(snap.lyrics.synced_lines.size()); ++i) {
                const auto& ln = snap.lyrics.synced_lines[static_cast<std::size_t>(i)];
                const bool is_act = (i == active);
                const bool is_sel = selected_lyric_lines_.contains(i);
                ImGui::PushID(i);
                ImGui::PushFont(is_act ? fonts_.title : fonts_.semibold);
                ImGui::PushStyleColor(ImGuiCol_Text,
                                      is_sel ? pal_.accent_bg : (is_act ? pal_.text_primary : pal_.text_muted));
                if (ImGui::Selectable(ln.text.c_str(), is_sel)) {
                    if (ImGui::GetIO().KeyShift) {
                        if (is_sel) selected_lyric_lines_.erase(i);
                        else if (selected_lyric_lines_.size() < 4) selected_lyric_lines_.insert(i);
                    } else {
                        audio_player_->seek_to_ms(ln.time_ms);
                    }
                }
                ImGui::PopStyleColor();
                ImGui::PopFont();
                ImGui::PopID();
                ImGui::Dummy(ImVec2(0.0f, 4.0f));
            }
        } else if (!snap.lyrics.plain_lyrics.empty()) {
            ImGui::TextWrapped("%s", snap.lyrics.plain_lyrics.c_str());
        } else {
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(tr ? "Bu parça için şarkı sözü bulunamadı." : "No lyrics available for this track.");
            ImGui::PopStyleColor();
        }
        ImGui::EndChild();

        ImGui::Dummy(ImVec2(0.0f, 8.0f));
        if (!lyrics_export_notice_.empty()) {
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.accent_bg);
            ImGui::TextUnformatted(lyrics_export_notice_.c_str());
            ImGui::PopStyleColor();
        } else {
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(tr ? "Tıkla: saniyeye atla  ·  Shift+Tıkla: kart için satır seç (1-4)"
                                      : "Click: seek  ·  Shift+Click: pick 1-4 lines for Share Card");
            ImGui::PopStyleColor();
        }

        if (snap.lyrics.has_synced()) {
            if (draw_primary_button(tr ? "Söz Paylaşım Kartı Oluştur (SVG)" : "Export Lyrics Share Card (SVG)",
                                    ImVec2(268.0f, 32.0f))) {
                export_lyrics_share_card(snap);
            }
        }
        ImGui::EndPopup();
    }
    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

// ============================================================================
// 8. 5-BAND STUDIO EQ + BASS BOOST + NORMALIZE + NIGHT/SLOWED/NIGHTCORE MODAL
// ============================================================================

void VeloxApp::render_eq_modal() {
    if (!audio_player_) { show_eq_modal_ = false; return; }
    const auto snap = audio_player_->snapshot();
    const bool tr = is_tr_lang();

    ImGui::OpenPopup("##velox_eq_modal");
    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 sz(560.0f, 540.0f);
    ImGui::SetNextWindowPos(ImVec2(vp->Pos.x + (vp->Size.x - sz.x) * 0.5f,
                                   vp->Pos.y + (vp->Size.y - sz.y) * 0.5f), ImGuiCond_Always);
    ImGui::SetNextWindowSize(sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 22.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 14.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.border_strong);

    if (ImGui::BeginPopupModal("##velox_eq_modal", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove)) {
        if (ImGui::IsKeyPressed(ImGuiKey_Escape, false)) {
            show_eq_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        ImGui::PushFont(fonts_.title);
        ImGui::TextUnformatted(tr ? "Ses Stüdyosu  ·  5-Bant EQ & Atmosfer" : "Audio Studio  ·  5-Band EQ & Mood");
        ImGui::PopFont();
        ImGui::SameLine(sz.x - 56.0f);
        if (draw_ghost_button("X", ImVec2(32.0f, 30.0f))) {
            show_eq_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        ImGui::Dummy(ImVec2(0.0f, 10.0f));

        // Master EQ Toggle + Presets
        bool eq_on = snap.eq_enabled;
        if (draw_pill_toggle("##eq_on", &eq_on)) audio_player_->set_eq_enabled(eq_on);
        ImGui::SameLine(0.0f, 10.0f);
        ImGui::TextUnformatted(tr ? "5-Bant Ekolayzer Aktif" : "Enable 5-Band Equalizer");

        ImGui::Dummy(ImVec2(0.0f, 8.0f));
        const char* p_names[5] = {"Flat", "Bass", "Rock", "Pop", "Vocal"};
        for (int i = 0; i < 5; ++i) {
            if (i > 0) ImGui::SameLine(0.0f, 6.0f);
            const bool active = static_cast<int>(snap.eq_preset) == i;
            if (active ? draw_primary_button(p_names[i], ImVec2(94.0f, 28.0f))
                       : draw_ghost_button(p_names[i], ImVec2(94.0f, 28.0f))) {
                audio_player_->select_eq_preset(static_cast<EqPreset>(i));
            }
        }

        // 5 Vertical Band Sliders
        ImGui::Dummy(ImVec2(0.0f, 12.0f));
        static constexpr const char* kFreqLabels[5] = {"60Hz", "230Hz", "910Hz", "3.6k", "14k"};
        for (int b = 0; b < 5; ++b) {
            if (b > 0) ImGui::SameLine(0.0f, 28.0f);
            ImGui::BeginGroup();
            float db = snap.eq_bands_db[static_cast<std::size_t>(b)];
            ImGui::PushID(b);
            if (ImGui::VSliderFloat("##band", ImVec2(48.0f, 118.0f), &db, -12.0f, 12.0f, "%.0f")) {
                audio_player_->set_eq_band_db(b, db);
            }
            ImGui::PopID();
            ImGui::PushFont(fonts_.mono);
            ImGui::TextUnformatted(kFreqLabels[b]);
            ImGui::PopFont();
            ImGui::EndGroup();
        }

        ImGui::Dummy(ImVec2(0.0f, 12.0f));
        float bass = snap.bass_boost * 100.0f;
        ImGui::SetNextItemWidth(sz.x - 48.0f);
        if (ImGui::SliderFloat(tr ? "##bass_s" : "##bass_en", &bass, 0.0f, 100.0f,
                               tr ? "Bass Boost: %.0f%%" : "Bass Boost: %.0f%%")) {
            audio_player_->set_bass_boost(bass / 100.0f);
        }

        ImGui::Dummy(ImVec2(0.0f, 10.0f));
        bool norm = snap.loudness_normalize;
        if (draw_pill_toggle("##loud_norm", &norm)) audio_player_->set_loudness_normalize(norm);
        ImGui::SameLine(0.0f, 10.0f);
        ImGui::TextUnformatted(tr ? "Ses Dengeleyici (Loudness Normalization)" : "Normalize Volume (Loudness)");

        ImGui::Dummy(ImVec2(0.0f, 12.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
        ImGui::TextUnformatted(tr ? "ATMOSFER / HIZ & TON (TAPE PITCH)" : "AUDIO MOOD / TAPE PITCH");
        ImGui::PopStyleColor();
        const char* moods[4] = {
            "Normal (1.0x)",
            tr ? "Gece (0.92x)" : "Night (0.92x)",
            "Slowed (0.85x)",
            "Nightcore (1.22x)"
        };
        for (int i = 0; i < 4; ++i) {
            if (i > 0) ImGui::SameLine(0.0f, 6.0f);
            const bool active = static_cast<int>(snap.mood) == i;
            if (active ? draw_primary_button(moods[i], ImVec2(122.0f, 30.0f))
                       : draw_ghost_button(moods[i], ImVec2(122.0f, 30.0f))) {
                audio_player_->set_audio_mood(static_cast<AudioMood>(i));
            }
        }

        ImGui::Dummy(ImVec2(0.0f, 12.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
        ImGui::TextUnformatted(tr ? "CROSSFADE & UYKU ZAMANLAYICI" : "CROSSFADE & SLEEP TIMER");
        ImGui::PopStyleColor();
        static constexpr int kCf[4] = {0, 3, 5, 8};
        const char* cf_lbl[4] = {tr ? "Kapalı" : "Off", "3s", "5s", "8s"};
        for (int i = 0; i < 4; ++i) {
            if (i > 0) ImGui::SameLine(0.0f, 6.0f);
            if ((snap.crossfade_sec == kCf[i])
                    ? draw_primary_button(cf_lbl[i], ImVec2(64.0f, 28.0f))
                    : draw_ghost_button(cf_lbl[i], ImVec2(64.0f, 28.0f))) {
                audio_player_->set_crossfade_seconds(kCf[i]);
            }
        }
        ImGui::SameLine(0.0f, 16.0f);
        if (snap.sleep_end_of_track
                ? draw_primary_button(tr ? "Şarkı Bitince Dur" : "End of Track", ImVec2(138.0f, 28.0f))
                : draw_ghost_button(tr ? "Şarkı Bitince Dur" : "End of Track", ImVec2(138.0f, 28.0f))) {
            audio_player_->set_sleep_end_of_track(!snap.sleep_end_of_track);
        }
        ImGui::SameLine(0.0f, 6.0f);
        const std::string sl_lbl = snap.sleep_remaining_sec > 0
            ? std::format("{}m", (snap.sleep_remaining_sec + 59) / 60)
            : "30m";
        if (snap.sleep_remaining_sec > 0
                ? draw_primary_button(sl_lbl.c_str(), ImVec2(54.0f, 28.0f))
                : draw_ghost_button("30m", ImVec2(54.0f, 28.0f))) {
            audio_player_->set_sleep_timer_minutes(snap.sleep_remaining_sec > 0 ? 0 : 30);
        }

        ImGui::EndPopup();
    }
    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

// ============================================================================
// 9. PLAYER QUEUE & SIMILAR RADIO MODAL
// ============================================================================

void VeloxApp::render_player_queue_modal() {
    if (!audio_player_) { show_player_queue_modal_ = false; return; }
    const auto snap = audio_player_->snapshot();
    const bool tr = is_tr_lang();

    ImGui::OpenPopup("##velox_pqueue_modal");
    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 sz(560.0f, 540.0f);
    ImGui::SetNextWindowPos(ImVec2(vp->Pos.x + (vp->Size.x - sz.x) * 0.5f,
                                   vp->Pos.y + (vp->Size.y - sz.y) * 0.5f), ImGuiCond_Always);
    ImGui::SetNextWindowSize(sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 22.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 14.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.border_strong);

    if (ImGui::BeginPopupModal("##velox_pqueue_modal", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove)) {
        if (ImGui::IsKeyPressed(ImGuiKey_Escape, false)) {
            show_player_queue_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        ImGui::PushFont(fonts_.title);
        ImGui::TextUnformatted(tr ? "Sıradakiler & Benzer Radyo" : "Up Next & Similar Radio");
        ImGui::PopFont();
        ImGui::SameLine(sz.x - 56.0f);
        if (draw_ghost_button("X", ImVec2(32.0f, 30.0f))) {
            show_player_queue_modal_ = false;
            ImGui::CloseCurrentPopup();
        }

        bool radio = snap.autoplay_radio;
        if (draw_pill_toggle("##pq_radio", &radio)) audio_player_->set_autoplay_radio(radio);
        ImGui::SameLine(0.0f, 8.0f);
        ImGui::TextUnformatted(tr ? "Otomatik Radyo" : "Autoplay Radio");
        ImGui::SameLine(sz.x - 160.0f);
        if (draw_ghost_button(tr ? "Sırayı Temizle" : "Clear Upcoming", ImVec2(134.0f, 28.0f))) {
            audio_player_->clear_upcoming_queue();
        }
        ImGui::Dummy(ImVec2(0.0f, 8.0f));

        ImGui::BeginChild("##pq_list", ImVec2(sz.x - 48.0f, sz.y - 122.0f), false);
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
        ImGui::TextUnformatted(tr ? "ÇALMA SIRASI" : "CURRENT QUEUE");
        ImGui::PopStyleColor();
        for (int i = 0; i < static_cast<int>(snap.queue.size()); ++i) {
            const auto& t = snap.queue[static_cast<std::size_t>(i)];
            const bool cur = (i == snap.current_index);
            ImGui::PushID(i);
            ImGui::PushStyleColor(ImGuiCol_Text, cur ? pal_.accent_bg : pal_.text_primary);
            if (ImGui::Selectable(std::format("{}  ·  {}##qi", sv_truncate(t.title, 38),
                                              sv_truncate(t.artist, 18)).c_str(),
                                  cur, 0, ImVec2(sz.x - 98.0f, 24.0f))) {
                audio_player_->play_queue_index(i);
            }
            ImGui::PopStyleColor();
            if (!cur) {
                ImGui::SameLine(sz.x - 84.0f);
                if (draw_ghost_button("x", ImVec2(26.0f, 22.0f))) {
                    audio_player_->remove_from_queue(i);
                }
            }
            ImGui::PopID();
        }

        if (!snap.similar_tracks.empty()) {
            ImGui::Dummy(ImVec2(0.0f, 14.0f));
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
            ImGui::TextUnformatted(tr ? "BENZER ÖNERİLEN ŞARKILAR" : "SIMILAR TRACKS");
            ImGui::PopStyleColor();
            for (std::size_t i = 0; i < snap.similar_tracks.size(); ++i) {
                const auto& st = snap.similar_tracks[i];
                ImGui::PushID(9000 + static_cast<int>(i));
                if (ImGui::Selectable(std::format("{}  ·  {}##simt", sv_truncate(st.title, 38),
                                                  sv_truncate(st.artist, 18)).c_str(),
                                      false, 0, ImVec2(sz.x - 98.0f, 24.0f))) {
                    audio_player_->play_search_track(st, snap.similar_tracks);
                }
                ImGui::SameLine(sz.x - 84.0f);
                if (draw_ghost_button("+", ImVec2(26.0f, 22.0f))) {
                    core::LibraryTrack lt;
                    lt.id = "yt_" + st.video_id;
                    lt.video_id = st.video_id;
                    lt.title = st.title;
                    lt.artist = st.artist;
                    lt.duration_seconds = st.duration_seconds;
                    lt.thumbnail_url = st.thumbnail_url;
                    audio_player_->add_to_queue(lt);
                }
                ImGui::PopID();
            }
        }
        ImGui::EndChild();
        ImGui::EndPopup();
    }
    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

// ============================================================================
// 10. SPOTIFY / .M3U / CSV BULK PLAYLIST IMPORTER MODAL
// ============================================================================

void VeloxApp::render_bulk_playlist_modal() {
    const bool tr = is_tr_lang();
    ImGui::OpenPopup("##velox_bulk_pl_modal");
    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 sz(640.0f, 520.0f);
    ImGui::SetNextWindowPos(ImVec2(vp->Pos.x + (vp->Size.x - sz.x) * 0.5f,
                                   vp->Pos.y + (vp->Size.y - sz.y) * 0.5f), ImGuiCond_Always);
    ImGui::SetNextWindowSize(sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 22.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 14.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.border_strong);

    if (ImGui::BeginPopupModal("##velox_bulk_pl_modal", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove)) {
        if (ImGui::IsKeyPressed(ImGuiKey_Escape, false)) {
            show_bulk_playlist_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        const float inner_w = sz.x - 48.0f;

        ImGui::PushFont(fonts_.title);
        ImGui::TextUnformatted(tr ? "Spotify / .m3u / Metin Liste Aktarıcı" : "Spotify / .m3u / Text Playlist Importer");
        ImGui::PopFont();
        ImGui::SameLine(sz.x - 56.0f);
        if (draw_ghost_button("X", ImVec2(32.0f, 30.0f))) {
            show_bulk_playlist_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        ImGui::TextUnformatted(tr ? "Satır satır 'Sanatçı - Şarkı', .m3u veya Exportify CSV yapıştır."
                                  : "Paste 'Artist - Track' lines, .m3u playlist, or Spotify CSV export.");
        ImGui::PopStyleColor();
        ImGui::Dummy(ImVec2(0.0f, 8.0f));

        ImGui::SetNextItemWidth(inner_w - 150.0f);
        ImGui::InputTextWithHint("##bpl_name", tr ? "Çalma listesi adı..." : "Playlist name...",
                                 bulk_playlist_name_buf_, sizeof(bulk_playlist_name_buf_));
        ImGui::SameLine(0.0f, 8.0f);
        if (draw_ghost_button(tr ? ".m3u/.txt Yükle" : "Load File", ImVec2(142.0f, 32.0f))) {
            if (auto p = platform_.pick_text_file()) {
                std::ifstream in(*p, std::ios::binary);
                std::string raw((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
                std::strncpy(bulk_playlist_text_buf_, raw.c_str(), sizeof(bulk_playlist_text_buf_) - 1);
                bulk_playlist_text_buf_[sizeof(bulk_playlist_text_buf_) - 1] = '\0';
            }
        }
        ImGui::Dummy(ImVec2(0.0f, 8.0f));

        ImGui::InputTextMultiline("##bpl_text", bulk_playlist_text_buf_, sizeof(bulk_playlist_text_buf_),
                                  ImVec2(inner_w, 252.0f));

        ImGui::Dummy(ImVec2(0.0f, 8.0f));
        draw_pill_toggle("##bpl_dl", &bulk_auto_download_);
        ImGui::SameLine(0.0f, 10.0f);
        ImGui::TextUnformatted(tr ? "Eşleşen tüm şarkıları otomatik çevrimdışı indir"
                                  : "Automatically download matched tracks offline");

        const bool busy = bulk_import_busy_.load();
        std::string st_copy;
        {
            std::scoped_lock lk(studio_async_mutex_);
            st_copy = bulk_import_status_;
        }
        if (busy) {
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.accent_bg);
            ImGui::Text("%s (%d / %d)", st_copy.c_str(), bulk_import_done_.load(), bulk_import_total_.load());
            ImGui::PopStyleColor();
        } else if (!st_copy.empty()) {
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            ImGui::TextUnformatted(st_copy.c_str());
            ImGui::PopStyleColor();
        }

        ImGui::Dummy(ImVec2(0.0f, 8.0f));
        if (busy) ImGui::BeginDisabled();
        if (draw_primary_button(tr ? "Eşleştir & Liste Oluştur" : "Match & Create Playlist", ImVec2(210.0f, 34.0f))) {
            start_async_bulk_playlist_import();
        }
        if (busy) ImGui::EndDisabled();

        ImGui::EndPopup();
    }
    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

// ============================================================================
// 11. LOCAL PROFILE MODAL (100% On-Device)
// ============================================================================

void VeloxApp::render_profile_modal() {
    const bool tr = is_tr_lang();
    ImGui::OpenPopup("##velox_profile_modal");
    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 sz(440.0f, 370.0f);
    ImGui::SetNextWindowPos(ImVec2(vp->Pos.x + (vp->Size.x - sz.x) * 0.5f,
                                   vp->Pos.y + (vp->Size.y - sz.y) * 0.5f), ImGuiCond_Always);
    ImGui::SetNextWindowSize(sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 22.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 14.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.border_strong);

    if (ImGui::BeginPopupModal("##velox_profile_modal", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove)) {
        if (ImGui::IsKeyPressed(ImGuiKey_Escape, false)) {
            show_profile_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        const float inner_w = sz.x - 48.0f;

        ImGui::PushFont(fonts_.title);
        ImGui::TextUnformatted(tr ? "Yerel Profilin" : "Your Local Profile");
        ImGui::PopFont();
        ImGui::SameLine(sz.x - 56.0f);
        if (draw_ghost_button("X", ImVec2(32.0f, 30.0f))) {
            show_profile_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        ImGui::Dummy(ImVec2(0.0f, 10.0f));

        // Avatar circle preview + picker
        const ImVec2 sp = ImGui::GetCursorScreenPos();
        ImDrawList* dl = ImGui::GetWindowDrawList();
        const ImVec2 a0(sp.x + (inner_w - 76.0f) * 0.5f, sp.y);
        const ImVec2 a1(a0.x + 76.0f, a0.y + 76.0f);
        if (profile_avatar_tex_.srv) {
            dl->AddImageRounded(reinterpret_cast<ImTextureID>(profile_avatar_tex_.srv), a0, a1,
                                ImVec2(0, 0), ImVec2(1, 1), IM_COL32_WHITE, 38.0f);
        } else {
            dl->AddCircleFilled(ImVec2(a0.x + 38.0f, a0.y + 38.0f), 38.0f, to_u32(pal_.bg_input), 28);
            const char initial[2] = {profile_name_buf_[0] ? static_cast<char>(std::toupper(static_cast<unsigned char>(profile_name_buf_[0]))) : 'V', '\0'};
            ImGui::PushFont(fonts_.title);
            const ImVec2 isz = ImGui::CalcTextSize(initial);
            dl->AddText(ImVec2(a0.x + 38.0f - isz.x * 0.5f, a0.y + 38.0f - isz.y * 0.5f),
                        to_u32(pal_.text_primary), initial);
            ImGui::PopFont();
        }
        ImGui::Dummy(ImVec2(0.0f, 84.0f));
        ImGui::SetCursorPosX((sz.x - 134.0f) * 0.5f);
        if (draw_ghost_button(tr ? "Fotoğraf Seç" : "Choose Photo", ImVec2(134.0f, 28.0f))) {
            if (auto img = platform_.pick_image_file()) {
                profile_avatar_path_ = core::path_to_utf8(*img);
                load_profile_avatar_texture(profile_avatar_path_);
            }
        }
        ImGui::Dummy(ImVec2(0.0f, 10.0f));

        ImGui::SetNextItemWidth(inner_w);
        ImGui::InputTextWithHint("##prof_name", tr ? "Adın" : "Display Name",
                                 profile_name_buf_, sizeof(profile_name_buf_));
        ImGui::Dummy(ImVec2(0.0f, 6.0f));
        ImGui::SetNextItemWidth(inner_w);
        ImGui::InputTextWithHint("##prof_bio", tr ? "Kısa not (isteğe bağlı)" : "Short note (optional)",
                                 profile_bio_buf_, sizeof(profile_bio_buf_));

        ImGui::Dummy(ImVec2(0.0f, 14.0f));
        if (draw_primary_button(tr ? "Kaydet" : "Save", ImVec2(inner_w, 34.0f))) {
            music_library_.update_profile(profile_name_buf_, profile_bio_buf_, profile_avatar_path_);
            show_profile_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        ImGui::Dummy(ImVec2(0.0f, 6.0f));
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
        ImGui::TextUnformatted(tr ? "Yalnızca bu bilgisayarda yerel olarak saklanır." : "Stored 100% locally on this PC.");
        ImGui::PopStyleColor();
        ImGui::EndPopup();
    }
    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

// ============================================================================
// 12. PC <-> ANDROID DEVICE & OPTIONAL FILE TRANSFER MODAL (%100 Local Wi-Fi)
// ============================================================================

void VeloxApp::render_lan_sync_modal() {
    if (!lan_sync_) { show_lan_sync_modal_ = false; return; }
    const bool tr = is_tr_lang();
    const auto st = lan_sync_->status();

    ImGui::OpenPopup("##velox_lan_sync_modal");
    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 sz(560.0f, st.file_transfer_enabled ? 570.0f : 430.0f);
    ImGui::SetNextWindowPos(ImVec2(vp->Pos.x + (vp->Size.x - sz.x) * 0.5f,
                                   vp->Pos.y + (vp->Size.y - sz.y) * 0.5f), ImGuiCond_Always);
    ImGui::SetNextWindowSize(sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(24.0f, 22.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 14.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_surface);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.border_strong);

    if (ImGui::BeginPopupModal("##velox_lan_sync_modal", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove)) {
        if (ImGui::IsKeyPressed(ImGuiKey_Escape, false)) {
            show_lan_sync_modal_ = false;
            ImGui::CloseCurrentPopup();
        }
        const float inner_w = sz.x - 48.0f;

        ImGui::PushFont(fonts_.title);
        ImGui::TextUnformatted("VELOX Connect");
        ImGui::PopFont();
        ImGui::SameLine(sz.x - 56.0f);
        if (draw_studio_icon_btn("##lan_close", StudioIcon::Close, 30.0f, pal_, false, false)) {
            show_lan_sync_modal_ = false;
            ImGui::CloseCurrentPopup();
        }

        ImGui::PushFont(fonts_.small);
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        ImGui::TextWrapped("%s", tr
            ? "Telefonundan PC müziğini yönet, tek tıkla cihaz değiştir veya dosya aktar — %100 yerel Wi-Fi."
            : "Control PC playback from phone, 1-tap Handoff, or transfer files — 100% local Wi-Fi.");
        ImGui::PopStyleColor();
        ImGui::PopFont();
        ImGui::Dummy(ImVec2(0.0f, 12.0f));

        // Clean 2-tab pill switcher
        if (draw_borderless_chip(tr ? "Telefon Bağlantısı" : "Phone Connect", connect_modal_tab_ == 0, pal_, 32.0f)) {
            connect_modal_tab_ = 0;
        }
        ImGui::SameLine(0.0f, 8.0f);
        if (draw_borderless_chip(tr ? "Dosya Transferi (.kdbx / Medya)" : "File Transfer (.kdbx / Media)",
                                 connect_modal_tab_ == 1, pal_, 32.0f)) {
            connect_modal_tab_ = 1;
            refresh_transfer_file_cache();
        }
        ImGui::Dummy(ImVec2(0.0f, 14.0f));

        if (connect_modal_tab_ == 0) {
            if (!st.running) {
                ImGui::PushStyleColor(ImGuiCol_ChildBg, pal_.bg_input);
                ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 12.0f);
                ImGui::BeginChild("##lan_idle", ImVec2(inner_w, 126.0f), false, ImGuiWindowFlags_NoScrollbar);
                ImGui::SetCursorPos(ImVec2(18.0f, 18.0f));
                ImGui::PushFont(fonts_.semibold);
                ImGui::TextUnformatted(tr ? "VELOX Connect kapalı" : "VELOX Connect is paused");
                ImGui::PopFont();
                ImGui::SetCursorPos(ImVec2(18.0f, 48.0f));
                ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
                ImGui::TextWrapped("%s", tr
                    ? "Başlattığında telefonun aynı Wi-Fi'da bu bilgisayarı otomatik görür."
                    : "When enabled, your phone auto-discovers this PC on the same Wi-Fi.");
                ImGui::PopStyleColor();
                if (!st.error.empty()) {
                    ImGui::SetCursorPos(ImVec2(18.0f, 94.0f));
                    ImGui::PushStyleColor(ImGuiCol_Text, pal_.danger_fg);
                    ImGui::TextUnformatted(st.error.c_str());
                    ImGui::PopStyleColor();
                }
                ImGui::EndChild();
                ImGui::PopStyleVar();
                ImGui::PopStyleColor();

                ImGui::Dummy(ImVec2(0.0f, 12.0f));
                if (draw_primary_button(tr ? "VELOX Connect'i Başlat" : "Enable VELOX Connect", ImVec2(inner_w, 42.0f))) {
                    lan_sync_->set_download_dir(output_dir_);
                    if (connect_pin_.size() == 4) lan_sync_->set_custom_pin(connect_pin_);
                    if (lan_sync_->start()) {
                        connect_pin_ = lan_sync_->status().pin;
                        save_persistent_config();
                    }
                }
            } else {
                // Ultra-clean Hero PIN Card
                ImGui::PushStyleColor(ImGuiCol_ChildBg, pal_.bg_input);
                ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 14.0f);
                ImGui::BeginChild("##lan_live", ImVec2(inner_w, 178.0f), false, ImGuiWindowFlags_NoScrollbar);

                ImDrawList* cdl = ImGui::GetWindowDrawList();
                const ImVec2 cp = ImGui::GetWindowPos();
                cdl->AddCircleFilled(ImVec2(cp.x + 22.0f, cp.y + 24.0f), 5.0f, IM_COL32(34, 197, 94, 255), 14);
                ImGui::SetCursorPos(ImVec2(36.0f, 15.0f));
                ImGui::PushFont(fonts_.semibold);
                ImGui::TextUnformatted(tr ? "Bağlantıya Hazır" : "Ready to Connect");
                ImGui::PopFont();

                ImGui::SetCursorPos(ImVec2(20.0f, 48.0f));
                ImGui::PushFont(fonts_.small);
                ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
                ImGui::TextUnformatted(tr ? "4 HANELİ EŞLEŞTİRME KODU (BİR KEZ GİRİLİR)" : "4-DIGIT PAIRING PIN (REMEMBERED)");
                ImGui::PopStyleColor();
                ImGui::PopFont();

                ImGui::SetCursorPos(ImVec2(20.0f, 70.0f));
                ImGui::PushFont(fonts_.display);
                ImGui::PushStyleColor(ImGuiCol_Text, pal_.accent_bg);
                std::string spaced_pin;
                for (std::size_t i = 0; i < st.pin.size(); ++i) {
                    if (i > 0) spaced_pin += "  ";
                    spaced_pin.push_back(st.pin[i]);
                }
                ImGui::TextUnformatted(spaced_pin.c_str());
                ImGui::PopStyleColor();
                ImGui::PopFont();

                ImGui::SetCursorPos(ImVec2(20.0f, 114.0f));
                ImGui::PushFont(fonts_.small);
                ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
                ImGui::TextUnformatted(tr
                    ? "Telefonda VELOX Connect ikonuna bas -> Bu PC'ye tıkla -> Hazır!"
                    : "Tap the Connect icon on your phone -> Tap this PC -> Done!");
                ImGui::PopStyleColor();
                ImGui::PopFont();

                ImGui::SetCursorPos(ImVec2(20.0f, 144.0f));
                ImGui::PushFont(fonts_.mono);
                ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
                const std::string foot = std::format("{}  ·  {}:{}  {}",
                    st.host_name, st.local_ip, st.port,
                    st.last_event.empty() ? "" : ("·  " + sv_truncate(st.last_event, 26)));
                ImGui::TextUnformatted(foot.c_str());
                ImGui::PopStyleColor();
                ImGui::PopFont();

                ImGui::EndChild();
                ImGui::PopStyleVar();
                ImGui::PopStyleColor();

                ImGui::Dummy(ImVec2(0.0f, 10.0f));
                const float third = (inner_w - 16.0f) / 3.0f;
                if (draw_ghost_button(tr ? "PIN Kopyala" : "Copy PIN", ImVec2(third, 34.0f))) {
                    ImGui::SetClipboardText(st.pin.c_str());
                }
                ImGui::SameLine(0.0f, 8.0f);
                if (draw_ghost_button(tr ? "PIN Yenile" : "New PIN", ImVec2(third, 34.0f))) {
                    connect_pin_ = lan_sync_->rotate_pin();
                    save_persistent_config();
                }
                ImGui::SameLine(0.0f, 8.0f);
                if (draw_ghost_button(tr ? "Durdur" : "Pause", ImVec2(third, 34.0f))) {
                    lan_sync_->stop();
                }
            }

            ImGui::Dummy(ImVec2(0.0f, 14.0f));
            if (draw_pill_toggle("##connect_autostart", &connect_auto_start_)) {
                save_persistent_config();
            }
            ImGui::SameLine(0.0f, 10.0f);
            ImGui::TextUnformatted(tr ? "Uygulama açılınca VELOX Connect otomatik hazır olsun"
                                      : "Auto-start VELOX Connect on launch");
        } else {
            // Tab 2: Optional General File Transfer (.kdbx, Photos, Videos, Docs — Cached, ZERO 60fps disk hashing!)
            bool ft_on = lan_sync_->is_file_transfer_enabled();
            if (draw_pill_toggle("##opt_file_transfer", &ft_on)) {
                lan_sync_->set_file_transfer_enabled(ft_on);
                if (ft_on) refresh_transfer_file_cache();
            }
            ImGui::SameLine(0.0f, 10.0f);
            ImGui::PushFont(fonts_.semibold);
            ImGui::TextUnformatted(tr ? "Genel Dosya Transferini Aç" : "Enable General File Transfer");
            ImGui::PopFont();

            ImGui::PushFont(fonts_.small);
            ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
            ImGui::TextWrapped("%s", tr
                ? "Fotoğraf, video, belge ve .kdbx kasalarını SHA-256 doğrulaması ve otomatik .bak yedeğiyle telefonunla eşitle."
                : "Transfer photos, videos, documents & .kdbx vaults with SHA-256 verification and automatic .bak backups.");
            ImGui::PopStyleColor();
            ImGui::PopFont();

            if (ft_on) {
                ImGui::Dummy(ImVec2(0.0f, 10.0f));
                const float btn4 = (inner_w - 24.0f) / 4.0f;
                if (draw_primary_button(tr ? "Dosya Ekle" : "Add File", ImVec2(btn4, 34.0f))) {
                    if (auto picked = platform_.pick_any_file()) {
                        std::error_code ec;
                        std::filesystem::create_directories(st.transfer_dir, ec);
                        const auto dest = st.transfer_dir / picked->filename();
                        std::filesystem::copy_file(*picked, dest, std::filesystem::copy_options::overwrite_existing, ec);
                        refresh_transfer_file_cache();
                    }
                }
                ImGui::SameLine(0.0f, 8.0f);
                if (draw_ghost_button(tr ? "Klasör Seç" : "Pick Folder", ImVec2(btn4, 34.0f))) {
                    if (auto dir = platform_.pick_folder(st.transfer_dir)) {
                        lan_sync_->set_transfer_dir(*dir);
                        refresh_transfer_file_cache();
                    }
                }
                ImGui::SameLine(0.0f, 8.0f);
                if (draw_ghost_button(tr ? "Klasörü Aç" : "Open Folder", ImVec2(btn4, 34.0f))) {
                    std::error_code ec;
                    std::filesystem::create_directories(st.transfer_dir, ec);
                    Win32Platform::open_folder(st.transfer_dir);
                }
                ImGui::SameLine(0.0f, 8.0f);
                if (draw_ghost_button(tr ? "Yenile" : "Refresh", ImVec2(btn4, 34.0f))) {
                    refresh_transfer_file_cache();
                }

                ImGui::Dummy(ImVec2(0.0f, 10.0f));
                ImGui::PushStyleColor(ImGuiCol_ChildBg, pal_.bg_input);
                ImGui::PushStyleVar(ImGuiStyleVar_ChildRounding, 10.0f);
                ImGui::BeginChild("##lan_files_list", ImVec2(inner_w, 160.0f), false);
                if (cached_transfer_files_.empty()) {
                    ImGui::SetCursorPos(ImVec2(14.0f, 14.0f));
                    ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
                    ImGui::TextWrapped("%s", tr
                        ? "Henüz paylaşılan dosya yok. 'Dosya Ekle' ile herhangi bir fotoğraf, video veya .kdbx dosyasını koyabilirsin."
                        : "No shared files yet. Click 'Add File' to place photos, videos, docs, or .kdbx vaults here.");
                    ImGui::PopStyleColor();
                } else {
                    for (const auto& f : cached_transfer_files_) {
                        ImGui::SetCursorPosX(14.0f);
                        ImGui::PushFont(fonts_.semibold);
                        ImGui::TextUnformatted(sv_truncate(f.name, 42).c_str());
                        ImGui::PopFont();
                        ImGui::SameLine(inner_w - 154.0f);
                        ImGui::PushFont(fonts_.mono);
                        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_muted);
                        const std::string meta = f.sha256.size() >= 6
                            ? std::format("{} · #{}", sv_fmt_bytes_short(f.size_bytes), f.sha256.substr(0, 6))
                            : sv_fmt_bytes_short(f.size_bytes);
                        ImGui::TextUnformatted(meta.c_str());
                        ImGui::PopStyleColor();
                        ImGui::PopFont();
                    }
                }
                ImGui::EndChild();
                ImGui::PopStyleVar();
                ImGui::PopStyleColor();
            }
        }

        ImGui::EndPopup();
    }
    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

// ============================================================================
// 13. NATIVE DIRECTX 11 + FFMPEG 8.1 IN-APP VIDEO PREVIEW MODAL
// ============================================================================

void VeloxApp::open_video_preview(const std::filesystem::path& path, std::string title) {
    if (!video_player_ || !std::filesystem::exists(path)) {
        Win32Platform::open_file(path);
        return;
    }
    // Pause background music if currently playing
    if (audio_player_ && audio_player_->snapshot().is_playing) {
        audio_player_->toggle_play_pause();
    }
    video_player_->open_file(path, std::move(title));
}

void VeloxApp::render_video_preview_modal() {
    if (!video_player_) return;
    const auto snap = video_player_->snapshot();
    if (!snap.is_open) return;
    const bool tr = is_tr_lang();

    ImGui::OpenPopup("##velox_video_preview");
    const ImGuiViewport* vp = ImGui::GetMainViewport();
    const ImVec2 sz(std::min(960.0f, vp->Size.x - 48.0f), std::min(660.0f, vp->Size.y - 48.0f));
    ImGui::SetNextWindowPos(ImVec2(vp->Pos.x + (vp->Size.x - sz.x) * 0.5f,
                                   vp->Pos.y + (vp->Size.y - sz.y) * 0.5f), ImGuiCond_Always);
    ImGui::SetNextWindowSize(sz, ImGuiCond_Always);

    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding, ImVec2(18.0f, 16.0f));
    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding, 14.0f);
    ImGui::PushStyleVar(ImGuiStyleVar_WindowBorderSize, 1.0f);
    ImGui::PushStyleColor(ImGuiCol_PopupBg, pal_.bg_canvas);
    ImGui::PushStyleColor(ImGuiCol_Border, pal_.border_strong);

    if (ImGui::BeginPopupModal("##velox_video_preview", nullptr,
                               ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove)) {
        if (ImGui::IsKeyPressed(ImGuiKey_Escape, false)) {
            video_player_->close();
            ImGui::CloseCurrentPopup();
        }
        const float inner_w = sz.x - 36.0f;

        // Top bar: Title + Open External + Close
        ImGui::PushFont(fonts_.semibold);
        ImGui::TextUnformatted(sv_truncate(snap.title, 62).c_str());
        ImGui::PopFont();
        ImGui::SameLine(sz.x - 216.0f);
        if (draw_ghost_button(tr ? "Harici Oynatıcı" : "External Player", ImVec2(150.0f, 30.0f))) {
            const auto p = snap.file_path;
            video_player_->close();
            ImGui::CloseCurrentPopup();
            Win32Platform::open_file(p);
        }
        ImGui::SameLine(0.0f, 8.0f);
        if (draw_ghost_button("X", ImVec2(32.0f, 30.0f))) {
            video_player_->close();
            ImGui::CloseCurrentPopup();
        }

        ImGui::Dummy(ImVec2(0.0f, 8.0f));

        // 16:9 DirectX 11 Video Canvas
        const float vid_h = sz.y - 144.0f;
        const ImVec2 p0 = ImGui::GetCursorScreenPos();
        const ImVec2 p1(p0.x + inner_w, p0.y + vid_h);
        ImDrawList* dl = ImGui::GetWindowDrawList();
        dl->AddRectFilled(p0, p1, IM_COL32(6, 6, 8, 255), 10.0f);

        if (auto* srv = video_player_->upload_and_get_srv(); srv && snap.width > 0 && snap.height > 0) {
            const float box_asp = inner_w / std::max(1.0f, vid_h);
            const float vid_asp = static_cast<float>(snap.width) / static_cast<float>(snap.height);
            float rw = inner_w, rh = vid_h;
            if (vid_asp > box_asp) rh = inner_w / vid_asp;
            else rw = vid_h * vid_asp;
            const ImVec2 v0(p0.x + (inner_w - rw) * 0.5f, p0.y + (vid_h - rh) * 0.5f);
            const ImVec2 v1(v0.x + rw, v0.y + rh);
            dl->AddImageRounded(reinterpret_cast<ImTextureID>(srv), v0, v1,
                                ImVec2(0, 0), ImVec2(1, 1), IM_COL32_WHITE, 8.0f);
        } else if (!snap.error.empty()) {
            dl->AddText(ImVec2(p0.x + 24.0f, p0.y + vid_h * 0.5f), to_u32(pal_.danger_fg), snap.error.c_str());
        } else {
            dl->AddText(ImVec2(p0.x + 24.0f, p0.y + vid_h * 0.5f), to_u32(pal_.text_muted),
                        tr ? "Video kareleri hazırlanıyor..." : "Decoding video stream...");
        }

        // Click video area to toggle play/pause
        ImGui::InvisibleButton("##vid_canvas_click", ImVec2(inner_w, vid_h));
        if (ImGui::IsItemClicked()) {
            video_player_->toggle_play_pause();
        }

        ImGui::Dummy(ImVec2(0.0f, 8.0f));

        // Interactive Seek Bar
        const ImVec2 sp0 = ImGui::GetCursorScreenPos();
        const float frac = snap.duration_ms > 0
            ? std::clamp(static_cast<float>(snap.position_ms) / static_cast<float>(snap.duration_ms), 0.0f, 1.0f)
            : 0.0f;
        ImGui::InvisibleButton("##vid_seek", ImVec2(inner_w, 14.0f));
        dl->AddRectFilled(ImVec2(sp0.x, sp0.y + 5.0f), ImVec2(sp0.x + inner_w, sp0.y + 9.0f),
                          to_u32(pal_.progress_track), 2.0f);
        dl->AddRectFilled(ImVec2(sp0.x, sp0.y + 5.0f), ImVec2(sp0.x + inner_w * frac, sp0.y + 9.0f),
                          to_u32(pal_.accent_bg), 2.0f);
        if (ImGui::IsItemClicked() || (ImGui::IsItemActive() && ImGui::IsMouseDragging(0))) {
            const float p = std::clamp((ImGui::GetIO().MousePos.x - sp0.x) / inner_w, 0.0f, 1.0f);
            if (snap.duration_ms > 0) {
                video_player_->seek_to_ms(static_cast<std::uint64_t>(p * static_cast<float>(snap.duration_ms)));
            }
        }

        // Transport Controls Row
        if (draw_ghost_button("-10s", ImVec2(58.0f, 32.0f))) video_player_->seek_relative_ms(-10000);
        ImGui::SameLine(0.0f, 8.0f);
        if (draw_primary_button(snap.is_playing ? (tr ? "Duraklat" : "Pause") : (tr ? "Oynat" : "Play"),
                                ImVec2(96.0f, 32.0f))) {
            video_player_->toggle_play_pause();
        }
        ImGui::SameLine(0.0f, 8.0f);
        if (draw_ghost_button("+10s", ImVec2(58.0f, 32.0f))) video_player_->seek_relative_ms(10000);

        ImGui::SameLine(0.0f, 18.0f);
        ImGui::PushFont(fonts_.mono);
        ImGui::PushStyleColor(ImGuiCol_Text, pal_.text_secondary);
        const std::string tstr = std::format("{} / {}",
                                             sv_fmt_mmss(snap.position_ms / 1000),
                                             sv_fmt_mmss(snap.duration_ms / 1000));
        ImGui::TextUnformatted(tstr.c_str());
        ImGui::PopStyleColor();
        ImGui::PopFont();

        ImGui::SameLine(inner_w - 150.0f);
        float vol = snap.volume;
        ImGui::SetNextItemWidth(150.0f);
        if (ImGui::SliderFloat("##vid_vol", &vol, 0.0f, 1.0f, "Ses %.0f%%")) {
            video_player_->set_volume(vol);
        }

        ImGui::EndPopup();
    }
    ImGui::PopStyleColor(2);
    ImGui::PopStyleVar(3);
}

} // namespace media::gui
