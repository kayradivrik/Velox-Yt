#include "core/i18n.hpp"
#include "core/logger.hpp"
#include "gui/velox_app.hpp"
#include "gui/win32_platform.hpp"

#include <imgui.h>
#include <imgui_impl_dx11.h>
#include <imgui_impl_win32.h>

#include <d3d11.h>
#include <ole2.h>
#include <shellscalingapi.h>
#include <windows.h>

#include <memory>

extern IMGUI_IMPL_API LRESULT ImGui_ImplWin32_WndProcHandler(HWND hWnd, UINT msg, WPARAM wParam, LPARAM lParam);

namespace {

ID3D11Device* g_pd3dDevice = nullptr;
ID3D11DeviceContext* g_pd3dDeviceContext = nullptr;
IDXGISwapChain* g_pSwapChain = nullptr;
ID3D11RenderTargetView* g_mainRenderTargetView = nullptr;
UINT g_ResizeWidth = 0;
UINT g_ResizeHeight = 0;

media::gui::VeloxApp* g_app = nullptr;
media::gui::Win32Platform* g_platform = nullptr;
bool g_force_quit = false;

void CreateRenderTarget() {
    ID3D11Texture2D* pBackBuffer = nullptr;
    g_pSwapChain->GetBuffer(0, IID_PPV_ARGS(&pBackBuffer));
    if (pBackBuffer) {
        g_pd3dDevice->CreateRenderTargetView(pBackBuffer, nullptr, &g_mainRenderTargetView);
        pBackBuffer->Release();
    }
}

void CleanupRenderTarget() {
    if (g_mainRenderTargetView) {
        g_mainRenderTargetView->Release();
        g_mainRenderTargetView = nullptr;
    }
}

bool CreateDeviceD3D(HWND hWnd) {
    DXGI_SWAP_CHAIN_DESC sd{};
    sd.BufferCount = 2;
    sd.BufferDesc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
    sd.BufferDesc.RefreshRate.Numerator = 60;
    sd.BufferDesc.RefreshRate.Denominator = 1;
    sd.Flags = DXGI_SWAP_CHAIN_FLAG_ALLOW_MODE_SWITCH;
    sd.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT;
    sd.OutputWindow = hWnd;
    sd.SampleDesc.Count = 1;
    sd.Windowed = TRUE;
    sd.SwapEffect = DXGI_SWAP_EFFECT_DISCARD;

    D3D_FEATURE_LEVEL featureLevel{};
    const D3D_FEATURE_LEVEL featureLevelArray[2] = {D3D_FEATURE_LEVEL_11_0, D3D_FEATURE_LEVEL_10_0};
    HRESULT res = D3D11CreateDeviceAndSwapChain(
        nullptr, D3D_DRIVER_TYPE_HARDWARE, nullptr, 0,
        featureLevelArray, 2, D3D11_SDK_VERSION,
        &sd, &g_pSwapChain, &g_pd3dDevice, &featureLevel, &g_pd3dDeviceContext);
    if (res == DXGI_ERROR_UNSUPPORTED) {
        res = D3D11CreateDeviceAndSwapChain(
            nullptr, D3D_DRIVER_TYPE_WARP, nullptr, 0,
            featureLevelArray, 2, D3D11_SDK_VERSION,
            &sd, &g_pSwapChain, &g_pd3dDevice, &featureLevel, &g_pd3dDeviceContext);
    }
    if (FAILED(res)) return false;

    CreateRenderTarget();
    return true;
}

void CleanupDeviceD3D() {
    CleanupRenderTarget();
    if (g_pSwapChain) { g_pSwapChain->Release(); g_pSwapChain = nullptr; }
    if (g_pd3dDeviceContext) { g_pd3dDeviceContext->Release(); g_pd3dDeviceContext = nullptr; }
    if (g_pd3dDevice) { g_pd3dDevice->Release(); g_pd3dDevice = nullptr; }
}

LRESULT WINAPI WndProc(HWND hWnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    if (ImGui_ImplWin32_WndProcHandler(hWnd, msg, wParam, lParam)) {
        return true;
    }

    switch (msg) {
        case WM_SIZE:
            if (wParam != SIZE_MINIMIZED) {
                g_ResizeWidth = LOWORD(lParam);
                g_ResizeHeight = HIWORD(lParam);
            }
            return 0;

        case WM_HOTKEY:
            if (g_app) {
                if (wParam == media::gui::kHotKeyMediaPlayPause) g_app->on_media_key_play_pause();
                else if (wParam == media::gui::kHotKeyMediaNext) g_app->on_media_key_next();
                else if (wParam == media::gui::kHotKeyMediaPrev) g_app->on_media_key_prev();
                else if (wParam == media::gui::kHotKeyMediaStop) g_app->on_media_key_stop();
            }
            return 0;

        case WM_APPCOMMAND:
            if (g_app) {
                const UINT cmd = GET_APPCOMMAND_LPARAM(lParam);
                if (cmd == APPCOMMAND_MEDIA_PLAY_PAUSE || cmd == APPCOMMAND_MEDIA_PLAY || cmd == APPCOMMAND_MEDIA_PAUSE) {
                    g_app->on_media_key_play_pause();
                    return TRUE;
                }
                if (cmd == APPCOMMAND_MEDIA_NEXTTRACK) {
                    g_app->on_media_key_next();
                    return TRUE;
                }
                if (cmd == APPCOMMAND_MEDIA_PREVIOUSTRACK) {
                    g_app->on_media_key_prev();
                    return TRUE;
                }
                if (cmd == APPCOMMAND_MEDIA_STOP) {
                    g_app->on_media_key_stop();
                    return TRUE;
                }
            }
            break;

        case WM_CLIPBOARDUPDATE:
            if (g_app) {
                g_app->on_clipboard_updated();
            }
            return 0;

        case media::gui::WM_VELOX_TRAY:
            if (lParam == WM_LBUTTONDBLCLK || lParam == WM_LBUTTONUP) {
                ShowWindow(hWnd, SW_RESTORE);
                SetForegroundWindow(hWnd);
            } else if (lParam == WM_RBUTTONUP && g_platform && g_app) {
                g_platform->show_tray_context_menu(
                    g_app->clipboard_watch_enabled(),
                    g_app->has_active_media_track(),
                    g_app->is_media_playing(),
                    [hWnd]() {
                        ShowWindow(hWnd, SW_RESTORE);
                        SetForegroundWindow(hWnd);
                    },
                    []() { if (g_app) g_app->on_media_key_play_pause(); },
                    []() { if (g_app) g_app->on_media_key_next(); },
                    []() { if (g_app) g_app->on_media_key_prev(); },
                    []() {
                        if (g_app) g_app->toggle_clipboard_watch();
                    },
                    [hWnd]() {
                        g_force_quit = true;
                        PostMessageW(hWnd, WM_CLOSE, 0, 0);
                    });
            }
            return 0;

        case WM_CLOSE:
            if (!g_force_quit && g_app && g_app->minimize_to_tray()) {
                ShowWindow(hWnd, SW_HIDE);
                if (g_platform) {
                    g_platform->show_tray_notification(
                        media::core::tr(media::core::StrKey::TrayRunningTitle),
                        media::core::tr(media::core::StrKey::TrayRunningBody));
                }
                return 0;
            }
            DestroyWindow(hWnd);
            return 0;

        case WM_SYSCOMMAND:
            if ((wParam & 0xfff0) == SC_KEYMENU) return 0;
            break;

        case WM_DESTROY:
            PostQuitMessage(0);
            return 0;
    }
    return DefWindowProcW(hWnd, msg, wParam, lParam);
}

} // namespace

int WINAPI wWinMain(HINSTANCE hInstance, HINSTANCE, PWSTR lpCmdLine, int nCmdShow) {
    media::core::Logger::install_crash_handler();
    const bool start_minimized_arg =
        (lpCmdLine != nullptr &&
         (wcsstr(lpCmdLine, L"--minimized") != nullptr || wcsstr(lpCmdLine, L"--tray") != nullptr));
    OleInitialize(nullptr);
    ImGui_ImplWin32_EnableDpiAwareness();

    WNDCLASSEXW wc{};
    wc.cbSize = sizeof(wc);
    wc.style = CS_CLASSDC;
    wc.lpfnWndProc = WndProc;
    wc.hInstance = hInstance;
    wc.hIcon = LoadIconW(hInstance, L"IDI_ICON1");
    wc.hIconSm = LoadIconW(hInstance, L"IDI_ICON1");
    wc.lpszClassName = L"VeloxMediaEngineClass";
    RegisterClassExW(&wc);

    HDC screen_dc = GetDC(nullptr);
    const float dpi_scale = screen_dc ? (static_cast<float>(GetDeviceCaps(screen_dc, LOGPIXELSX)) / 96.0f) : 1.0f;
    if (screen_dc) ReleaseDC(nullptr, screen_dc);
    const int init_w = static_cast<int>(1180.0f * dpi_scale);
    const int init_h = static_cast<int>(760.0f * dpi_scale);

    HWND hwnd = CreateWindowExW(
        0,
        wc.lpszClassName,
        L"VELOX Studio",
        WS_OVERLAPPEDWINDOW,
        CW_USEDEFAULT, CW_USEDEFAULT, init_w, init_h,
        nullptr, nullptr, hInstance, nullptr);

    if (!hwnd || !CreateDeviceD3D(hwnd)) {
        CleanupDeviceD3D();
        UnregisterClassW(wc.lpszClassName, hInstance);
        OleUninitialize();
        return 1;
    }

    IMGUI_CHECKVERSION();
    ImGui::CreateContext();
    ImGuiIO& io = ImGui::GetIO();
    io.ConfigFlags |= ImGuiConfigFlags_NavEnableKeyboard;
    io.IniFilename = nullptr; // Clean stateless window layout

    ImGui_ImplWin32_Init(hwnd);
    ImGui_ImplDX11_Init(g_pd3dDevice, g_pd3dDeviceContext);

    media::gui::Win32Platform platform;
    g_platform = &platform;

    auto app = std::make_unique<media::gui::VeloxApp>(g_pd3dDevice, platform);
    g_app = app.get();
    app->load_fonts(dpi_scale);

    platform.attach(hwnd, hInstance, [](std::vector<std::string> urls) {
        if (g_app) g_app->on_external_urls(std::move(urls));
    });
    // Sync initial Windows 11 titlebar, opacity & always-on-top with saved velox.json theme
    app->apply_visual_settings();

    if (start_minimized_arg) {
        ShowWindow(hwnd, SW_HIDE);
    } else {
        ShowWindow(hwnd, nCmdShow);
        UpdateWindow(hwnd);
    }

    ULONGLONG last_input_ms = GetTickCount64();
    bool running = true;
    while (running) {
        MSG msg{};
        bool had_msg = false;
        while (PeekMessageW(&msg, nullptr, 0U, 0U, PM_REMOVE)) {
            had_msg = true;
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
            if (msg.message == WM_QUIT) {
                running = false;
            }
        }
        if (!running) break;

        if (had_msg) {
            last_input_ms = GetTickCount64();
        }

        // Zero GPU burn while hidden in system tray or minimized,
        // while keeping audio auto-advance, sleep timer, Connect & notifications alive!
        if (!IsWindowVisible(hwnd) || IsIconic(hwnd)) {
            try {
                app->tick_background();
            } catch (const std::exception& ex) {
                media::core::Logger::instance().error("MainLoop", "tick_background exception: {}", ex.what());
            } catch (...) {}
            MsgWaitForMultipleObjects(0, nullptr, FALSE, 120, QS_ALLINPUT);
            continue;
        }

        if (g_ResizeWidth != 0 && g_ResizeHeight != 0) {
            CleanupRenderTarget();
            g_pSwapChain->ResizeBuffers(0, g_ResizeWidth, g_ResizeHeight, DXGI_FORMAT_UNKNOWN, 0);
            g_ResizeWidth = 0;
            g_ResizeHeight = 0;
            CreateRenderTarget();
        }

        if (!g_mainRenderTargetView) {
            CreateRenderTarget();
            if (!g_mainRenderTargetView) {
                MsgWaitForMultipleObjects(0, nullptr, FALSE, 85, QS_ALLINPUT);
                continue;
            }
        }

        ImGui_ImplDX11_NewFrame();
        ImGui_ImplWin32_NewFrame();
        ImGui::NewFrame();

        try {
            app->render();
        } catch (const std::exception& ex) {
            media::core::Logger::instance().error("MainLoop", "render exception: {}", ex.what());
        } catch (...) {
            media::core::Logger::instance().error("MainLoop", "render unknown exception");
        }

        ImGui::Render();
        const auto pal = media::gui::get_palette(app->current_theme());
        const float clear_col[4] = {pal.bg_canvas.x, pal.bg_canvas.y, pal.bg_canvas.z, 1.0f};
        g_pd3dDeviceContext->OMSetRenderTargets(1, &g_mainRenderTargetView, nullptr);
        g_pd3dDeviceContext->ClearRenderTargetView(g_mainRenderTargetView, clear_col);
        ImGui_ImplDX11_RenderDrawData(ImGui::GetDrawData());

        g_pSwapChain->Present(1, 0); // VSync 60 FPS when active

        // Smart Idle Frame Pacing: drop to ~12 Hz (~0.1% CPU/GPU) when completely idle,
        // waking up instantaneously (<1ms) on any mouse, keyboard, drop, or clipboard event!
        const bool active_recently = (GetTickCount64() - last_input_ms) < 1200ULL;
        if (!active_recently && !app->needs_high_fps()) {
            MsgWaitForMultipleObjects(0, nullptr, FALSE, 85, QS_ALLINPUT);
        }
    }

    g_app = nullptr;
    platform.detach();
    app.reset();
    g_platform = nullptr;

    ImGui_ImplDX11_Shutdown();
    ImGui_ImplWin32_Shutdown();
    ImGui::DestroyContext();

    CleanupDeviceD3D();
    UnregisterClassW(wc.lpszClassName, hInstance);
    OleUninitialize();
    return 0;
}
