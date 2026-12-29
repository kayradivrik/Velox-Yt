#pragma once

#include <imgui.h>
#include <cstdint>

namespace media::gui {

enum class ThemeId : std::uint8_t {
    Obsidian = 0,  // Pure Black & White Dark
    Alabaster = 1, // Pure White & Black Light
    Graphite = 2,  // Warm Charcoal Monochrome
    Crimson = 3,   // Deep Obsidian + Leica Velvet Crimson
    Midnight = 4,  // Deep Sapphire Blue Night
    Emerald = 5,   // Dark Pine Forest Green
    Amethyst = 6,  // Royal Velvet Violet
    Amber = 7      // Warm Studio Gold
};

struct MonochromePalette {
    const char* name;
    bool is_dark;
    std::uint32_t win32_caption_rgb;

    ImVec4 bg_canvas;
    ImVec4 bg_header;
    ImVec4 bg_surface;
    ImVec4 bg_surface_hover;
    ImVec4 bg_input;
    ImVec4 border;
    ImVec4 border_strong;

    ImVec4 text_primary;
    ImVec4 text_secondary;
    ImVec4 text_muted;

    ImVec4 accent_bg;       // Primary CTA background (white in dark, black in light)
    ImVec4 accent_bg_hover;
    ImVec4 accent_fg;       // Primary CTA foreground (black in dark, white in light)

    ImVec4 progress_track;
    ImVec4 progress_fill;
    ImVec4 sparkline_stroke;
    ImVec4 sparkline_fill;

    ImVec4 badge_bg;
    ImVec4 badge_fg;
    ImVec4 backdrop;
    ImVec4 danger_fg;
};

inline MonochromePalette get_palette(ThemeId id) {
    switch (id) {
        case ThemeId::Alabaster:
            return MonochromePalette{
                "Alabaster",
                false,
                0xFFFFFF,
                ImVec4(0.965f, 0.965f, 0.969f, 1.00f), // bg_canvas #F6F6F7
                ImVec4(1.000f, 1.000f, 1.000f, 1.00f), // bg_header #FFFFFF
                ImVec4(1.000f, 1.000f, 1.000f, 1.00f), // bg_surface #FFFFFF
                ImVec4(0.937f, 0.937f, 0.945f, 1.00f), // bg_surface_hover #EFEFF1
                ImVec4(0.953f, 0.953f, 0.961f, 1.00f), // bg_input #F3F3F5
                ImVec4(0.886f, 0.886f, 0.902f, 1.00f), // border #E2E2E6
                ImVec4(0.760f, 0.760f, 0.785f, 1.00f), // border_strong
                ImVec4(0.035f, 0.035f, 0.043f, 1.00f), // text_primary #09090B
                ImVec4(0.322f, 0.322f, 0.357f, 1.00f), // text_secondary #52525B
                ImVec4(0.557f, 0.557f, 0.596f, 1.00f), // text_muted #8E8E98
                ImVec4(0.035f, 0.035f, 0.043f, 1.00f), // accent_bg #09090B
                ImVec4(0.153f, 0.153f, 0.165f, 1.00f), // accent_bg_hover #27272A
                ImVec4(0.980f, 0.980f, 0.980f, 1.00f), // accent_fg #FAFAFA
                ImVec4(0.886f, 0.886f, 0.902f, 1.00f), // progress_track
                ImVec4(0.035f, 0.035f, 0.043f, 1.00f), // progress_fill
                ImVec4(0.035f, 0.035f, 0.043f, 0.95f), // sparkline_stroke
                ImVec4(0.035f, 0.035f, 0.043f, 0.10f), // sparkline_fill
                ImVec4(0.918f, 0.918f, 0.929f, 1.00f), // badge_bg
                ImVec4(0.153f, 0.153f, 0.165f, 1.00f), // badge_fg
                ImVec4(0.035f, 0.035f, 0.043f, 0.36f), // backdrop
                ImVec4(0.720f, 0.180f, 0.180f, 1.00f)  // danger_fg
            };

        case ThemeId::Graphite:
            return MonochromePalette{
                "Graphite",
                true,
                0x171719,
                ImVec4(0.071f, 0.071f, 0.075f, 1.00f), // bg_canvas #121213
                ImVec4(0.090f, 0.090f, 0.098f, 1.00f), // bg_header #171719
                ImVec4(0.114f, 0.114f, 0.122f, 1.00f), // bg_surface #1D1D1F
                ImVec4(0.153f, 0.153f, 0.165f, 1.00f), // bg_surface_hover
                ImVec4(0.086f, 0.086f, 0.094f, 1.00f), // bg_input
                ImVec4(0.180f, 0.180f, 0.196f, 1.00f), // border
                ImVec4(0.280f, 0.280f, 0.300f, 1.00f), // border_strong
                ImVec4(0.957f, 0.953f, 0.933f, 1.00f), // text_primary #F4F3EE
                ImVec4(0.675f, 0.670f, 0.655f, 1.00f), // text_secondary
                ImVec4(0.455f, 0.450f, 0.440f, 1.00f), // text_muted
                ImVec4(0.957f, 0.953f, 0.933f, 1.00f), // accent_bg #F4F3EE
                ImVec4(0.860f, 0.855f, 0.835f, 1.00f), // accent_bg_hover
                ImVec4(0.071f, 0.071f, 0.075f, 1.00f), // accent_fg
                ImVec4(0.180f, 0.180f, 0.196f, 1.00f), // progress_track
                ImVec4(0.957f, 0.953f, 0.933f, 1.00f), // progress_fill
                ImVec4(0.957f, 0.953f, 0.933f, 0.95f), // sparkline_stroke
                ImVec4(0.957f, 0.953f, 0.933f, 0.12f), // sparkline_fill
                ImVec4(0.175f, 0.175f, 0.188f, 1.00f), // badge_bg
                ImVec4(0.880f, 0.875f, 0.855f, 1.00f), // badge_fg
                ImVec4(0.000f, 0.000f, 0.000f, 0.62f), // backdrop
                ImVec4(0.880f, 0.360f, 0.360f, 1.00f)  // danger_fg
            };

        case ThemeId::Crimson:
            return MonochromePalette{
                "Crimson",
                true,
                0x140A0C,
                ImVec4(0.039f, 0.024f, 0.027f, 1.00f), // bg_canvas #0A0607
                ImVec4(0.067f, 0.035f, 0.043f, 1.00f), // bg_header #11090B
                ImVec4(0.094f, 0.051f, 0.059f, 1.00f), // bg_surface #180D0F
                ImVec4(0.145f, 0.075f, 0.086f, 1.00f), // bg_surface_hover #251316
                ImVec4(0.059f, 0.031f, 0.039f, 1.00f), // bg_input #0F080A
                ImVec4(0.216f, 0.106f, 0.125f, 1.00f), // border #371B20
                ImVec4(0.380f, 0.149f, 0.180f, 1.00f), // border_strong #61262E
                ImVec4(0.988f, 0.969f, 0.973f, 1.00f), // text_primary #FCF7F8
                ImVec4(0.718f, 0.616f, 0.635f, 1.00f), // text_secondary #B79DA2
                ImVec4(0.478f, 0.376f, 0.396f, 1.00f), // text_muted #7A6065
                ImVec4(0.863f, 0.149f, 0.149f, 1.00f), // accent_bg #DC2626 (Leica Crimson)
                ImVec4(0.937f, 0.267f, 0.267f, 1.00f), // accent_bg_hover #EF4444
                ImVec4(0.992f, 0.984f, 0.984f, 1.00f), // accent_fg #FDFBFB
                ImVec4(0.184f, 0.086f, 0.102f, 1.00f), // progress_track
                ImVec4(0.863f, 0.149f, 0.149f, 1.00f), // progress_fill #DC2626
                ImVec4(0.937f, 0.267f, 0.267f, 0.95f), // sparkline_stroke #EF4444
                ImVec4(0.863f, 0.149f, 0.149f, 0.16f), // sparkline_fill
                ImVec4(0.240f, 0.082f, 0.102f, 1.00f), // badge_bg
                ImVec4(0.988f, 0.780f, 0.800f, 1.00f), // badge_fg
                ImVec4(0.020f, 0.005f, 0.008f, 0.72f), // backdrop
                ImVec4(0.973f, 0.443f, 0.443f, 1.00f)  // danger_fg
            };

        case ThemeId::Midnight:
            return MonochromePalette{
                "Midnight", true, 0x0A101E,
                ImVec4(0.028f, 0.043f, 0.078f, 1.00f), ImVec4(0.039f, 0.063f, 0.118f, 1.00f),
                ImVec4(0.059f, 0.090f, 0.165f, 1.00f), ImVec4(0.086f, 0.129f, 0.231f, 1.00f),
                ImVec4(0.039f, 0.063f, 0.118f, 1.00f), ImVec4(0.118f, 0.173f, 0.298f, 1.00f),
                ImVec4(0.196f, 0.278f, 0.455f, 1.00f), ImVec4(0.953f, 0.969f, 0.996f, 1.00f),
                ImVec4(0.580f, 0.659f, 0.788f, 1.00f), ImVec4(0.380f, 0.455f, 0.588f, 1.00f),
                ImVec4(0.231f, 0.510f, 0.965f, 1.00f), ImVec4(0.376f, 0.647f, 0.980f, 1.00f),
                ImVec4(1.000f, 1.000f, 1.000f, 1.00f), ImVec4(0.118f, 0.173f, 0.298f, 1.00f),
                ImVec4(0.231f, 0.510f, 0.965f, 1.00f), ImVec4(0.376f, 0.647f, 0.980f, 0.95f),
                ImVec4(0.231f, 0.510f, 0.965f, 0.16f), ImVec4(0.090f, 0.157f, 0.302f, 1.00f),
                ImVec4(0.749f, 0.859f, 0.996f, 1.00f), ImVec4(0.012f, 0.020f, 0.043f, 0.72f),
                ImVec4(0.973f, 0.443f, 0.443f, 1.00f)
            };

        case ThemeId::Emerald:
            return MonochromePalette{
                "Emerald", true, 0x071510,
                ImVec4(0.024f, 0.055f, 0.043f, 1.00f), ImVec4(0.035f, 0.082f, 0.063f, 1.00f),
                ImVec4(0.051f, 0.114f, 0.086f, 1.00f), ImVec4(0.075f, 0.161f, 0.122f, 1.00f),
                ImVec4(0.035f, 0.082f, 0.063f, 1.00f), ImVec4(0.098f, 0.212f, 0.161f, 1.00f),
                ImVec4(0.157f, 0.329f, 0.247f, 1.00f), ImVec4(0.945f, 0.988f, 0.969f, 1.00f),
                ImVec4(0.569f, 0.729f, 0.655f, 1.00f), ImVec4(0.369f, 0.525f, 0.451f, 1.00f),
                ImVec4(0.063f, 0.725f, 0.506f, 1.00f), ImVec4(0.204f, 0.827f, 0.600f, 1.00f),
                ImVec4(0.024f, 0.055f, 0.043f, 1.00f), ImVec4(0.098f, 0.212f, 0.161f, 1.00f),
                ImVec4(0.063f, 0.725f, 0.506f, 1.00f), ImVec4(0.204f, 0.827f, 0.600f, 0.95f),
                ImVec4(0.063f, 0.725f, 0.506f, 0.16f), ImVec4(0.063f, 0.204f, 0.145f, 1.00f),
                ImVec4(0.655f, 0.953f, 0.816f, 1.00f), ImVec4(0.008f, 0.024f, 0.016f, 0.72f),
                ImVec4(0.973f, 0.443f, 0.443f, 1.00f)
            };

        case ThemeId::Amethyst:
            return MonochromePalette{
                "Amethyst", true, 0x130B1E,
                ImVec4(0.047f, 0.028f, 0.075f, 1.00f), ImVec4(0.071f, 0.043f, 0.114f, 1.00f),
                ImVec4(0.102f, 0.063f, 0.161f, 1.00f), ImVec4(0.149f, 0.094f, 0.227f, 1.00f),
                ImVec4(0.071f, 0.043f, 0.114f, 1.00f), ImVec4(0.196f, 0.125f, 0.302f, 1.00f),
                ImVec4(0.314f, 0.204f, 0.467f, 1.00f), ImVec4(0.973f, 0.957f, 0.996f, 1.00f),
                ImVec4(0.710f, 0.624f, 0.824f, 1.00f), ImVec4(0.494f, 0.412f, 0.612f, 1.00f),
                ImVec4(0.659f, 0.333f, 0.969f, 1.00f), ImVec4(0.753f, 0.518f, 0.988f, 1.00f),
                ImVec4(1.000f, 1.000f, 1.000f, 1.00f), ImVec4(0.196f, 0.125f, 0.302f, 1.00f),
                ImVec4(0.659f, 0.333f, 0.969f, 1.00f), ImVec4(0.753f, 0.518f, 0.988f, 0.95f),
                ImVec4(0.659f, 0.333f, 0.969f, 0.16f), ImVec4(0.173f, 0.098f, 0.278f, 1.00f),
                ImVec4(0.886f, 0.788f, 0.996f, 1.00f), ImVec4(0.020f, 0.008f, 0.035f, 0.72f),
                ImVec4(0.973f, 0.443f, 0.443f, 1.00f)
            };

        case ThemeId::Amber:
            return MonochromePalette{
                "Amber", true, 0x161008,
                ImVec4(0.055f, 0.043f, 0.024f, 1.00f), ImVec4(0.086f, 0.067f, 0.035f, 1.00f),
                ImVec4(0.118f, 0.090f, 0.047f, 1.00f), ImVec4(0.169f, 0.129f, 0.067f, 1.00f),
                ImVec4(0.086f, 0.067f, 0.035f, 1.00f), ImVec4(0.235f, 0.176f, 0.090f, 1.00f),
                ImVec4(0.369f, 0.275f, 0.137f, 1.00f), ImVec4(0.992f, 0.976f, 0.945f, 1.00f),
                ImVec4(0.773f, 0.694f, 0.569f, 1.00f), ImVec4(0.553f, 0.478f, 0.369f, 1.00f),
                ImVec4(0.961f, 0.620f, 0.043f, 1.00f), ImVec4(0.984f, 0.749f, 0.141f, 1.00f),
                ImVec4(0.055f, 0.043f, 0.024f, 1.00f), ImVec4(0.235f, 0.176f, 0.090f, 1.00f),
                ImVec4(0.961f, 0.620f, 0.043f, 1.00f), ImVec4(0.984f, 0.749f, 0.141f, 0.95f),
                ImVec4(0.961f, 0.620f, 0.043f, 0.16f), ImVec4(0.231f, 0.161f, 0.055f, 1.00f),
                ImVec4(0.992f, 0.902f, 0.541f, 1.00f), ImVec4(0.024f, 0.016f, 0.008f, 0.72f),
                ImVec4(0.973f, 0.443f, 0.443f, 1.00f)
            };

        case ThemeId::Obsidian:
        default:
            return MonochromePalette{
                "Obsidian",
                true,
                0x030303,
                ImVec4(0.012f, 0.012f, 0.014f, 1.00f), // bg_canvas #030304 (YouTube Music pitch black)
                ImVec4(0.012f, 0.012f, 0.014f, 1.00f), // bg_header #030304 (seamless black sidebar/header)
                ImVec4(0.118f, 0.118f, 0.125f, 1.00f), // bg_surface #1E1E20 (elevated dock / pill surface)
                ImVec4(0.165f, 0.165f, 0.176f, 1.00f), // bg_surface_hover #2A2A2D
                ImVec4(0.094f, 0.094f, 0.102f, 1.00f), // bg_input #18181A (frosted search input)
                ImVec4(0.125f, 0.125f, 0.137f, 1.00f), // border #202023 (whisper-thin hairline)
                ImVec4(0.220f, 0.220f, 0.240f, 1.00f), // border_strong
                ImVec4(1.000f, 1.000f, 1.000f, 1.00f), // text_primary #FFFFFF
                ImVec4(0.667f, 0.667f, 0.678f, 1.00f), // text_secondary #AAAAAD
                ImVec4(0.450f, 0.450f, 0.470f, 1.00f), // text_muted #737378
                ImVec4(1.000f, 1.000f, 1.000f, 1.00f), // accent_bg #FFFFFF (crisp white active pill & play)
                ImVec4(0.890f, 0.890f, 0.900f, 1.00f), // accent_bg_hover #E3E3E6
                ImVec4(0.020f, 0.020f, 0.024f, 1.00f), // accent_fg #050506
                ImVec4(0.200f, 0.200f, 0.215f, 1.00f), // progress_track
                ImVec4(0.937f, 0.145f, 0.227f, 1.00f), // progress_fill #EF253A (YouTube Music red seek bar)
                ImVec4(1.000f, 1.000f, 1.000f, 0.95f), // sparkline_stroke
                ImVec4(1.000f, 1.000f, 1.000f, 0.12f), // sparkline_fill
                ImVec4(0.145f, 0.145f, 0.160f, 1.00f), // badge_bg
                ImVec4(0.900f, 0.900f, 0.920f, 1.00f), // badge_fg
                ImVec4(0.000f, 0.000f, 0.000f, 0.72f), // backdrop
                ImVec4(0.937f, 0.267f, 0.267f, 1.00f)  // danger_fg
            };
    }
}

inline void apply_imgui_theme(const MonochromePalette& p, float surface_alpha = 1.0f) {
    ImGuiStyle& s = ImGui::GetStyle();
    s.WindowPadding = ImVec2(0.0f, 0.0f);
    s.FramePadding = ImVec2(12.0f, 8.0f);
    s.ItemSpacing = ImVec2(10.0f, 8.0f);
    s.ItemInnerSpacing = ImVec2(8.0f, 6.0f);
    s.ScrollbarSize = 8.0f;
    s.WindowRounding = 0.0f;
    s.ChildRounding = 10.0f;
    s.FrameRounding = 8.0f;
    s.PopupRounding = 10.0f;
    s.ScrollbarRounding = 6.0f;
    s.GrabRounding = 6.0f;
    s.WindowBorderSize = 0.0f;
    s.ChildBorderSize = 1.0f;
    s.FrameBorderSize = 1.0f;
    s.PopupBorderSize = 1.0f;

    auto with_a = [](ImVec4 v, float a) { v.w *= a; return v; };

    ImVec4* c = s.Colors;
    c[ImGuiCol_WindowBg] = p.bg_canvas;
    c[ImGuiCol_ChildBg] = with_a(p.bg_surface, surface_alpha);
    c[ImGuiCol_PopupBg] = with_a(p.bg_surface, std::max(surface_alpha, 0.90f));
    c[ImGuiCol_Border] = p.border;
    c[ImGuiCol_BorderShadow] = ImVec4(0, 0, 0, 0);
    c[ImGuiCol_Text] = p.text_primary;
    c[ImGuiCol_TextDisabled] = p.text_muted;
    c[ImGuiCol_FrameBg] = with_a(p.bg_input, surface_alpha);
    c[ImGuiCol_FrameBgHovered] = with_a(p.bg_surface_hover, surface_alpha);
    c[ImGuiCol_FrameBgActive] = with_a(p.bg_surface_hover, surface_alpha);
    c[ImGuiCol_Button] = with_a(p.bg_surface, surface_alpha);
    c[ImGuiCol_ButtonHovered] = with_a(p.bg_surface_hover, surface_alpha);
    c[ImGuiCol_ButtonActive] = p.border_strong;
    c[ImGuiCol_Header] = p.bg_surface_hover;
    c[ImGuiCol_HeaderHovered] = p.bg_surface_hover;
    c[ImGuiCol_HeaderActive] = p.border_strong;
    c[ImGuiCol_Separator] = p.border;
    c[ImGuiCol_ScrollbarBg] = ImVec4(0, 0, 0, 0);
    c[ImGuiCol_ScrollbarGrab] = p.border_strong;
    c[ImGuiCol_ScrollbarGrabHovered] = p.text_muted;
    c[ImGuiCol_ScrollbarGrabActive] = p.text_secondary;
    c[ImGuiCol_CheckMark] = p.accent_bg;
    c[ImGuiCol_SliderGrab] = p.accent_bg;
    c[ImGuiCol_SliderGrabActive] = p.accent_bg_hover;
    c[ImGuiCol_ModalWindowDimBg] = p.backdrop;
}

inline ImU32 to_u32(const ImVec4& col) {
    return ImGui::ColorConvertFloat4ToU32(col);
}

} // namespace media::gui
