#include "gui/win32_platform.hpp"

#include <dwmapi.h>
#include <ole2.h>
#include <shellapi.h>
#include <shlobj.h>
#include <shobjidl.h>

#include <algorithm>
#include <atomic>
#include <cctype>
#include <cstring>
#include <fstream>
#include <regex>
#include <set>
#include <sstream>

#ifndef DWMWA_USE_IMMERSIVE_DARK_MODE
#define DWMWA_USE_IMMERSIVE_DARK_MODE 20
#endif
#ifndef DWMWA_CAPTION_COLOR
#define DWMWA_CAPTION_COLOR 35
#endif
#ifndef DWMWA_TEXT_COLOR
#define DWMWA_TEXT_COLOR 36
#endif

namespace media::gui {

namespace {

std::wstring utf8_to_wide(std::string_view s) {
    if (s.empty()) return {};
    const int len = MultiByteToWideChar(CP_UTF8, 0, s.data(), static_cast<int>(s.size()), nullptr, 0);
    if (len <= 0) return {};
    std::wstring out(static_cast<std::size_t>(len), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, s.data(), static_cast<int>(s.size()), out.data(), len);
    return out;
}

std::string wide_to_utf8(std::wstring_view ws) {
    if (ws.empty()) return {};
    const int len = WideCharToMultiByte(CP_UTF8, 0, ws.data(), static_cast<int>(ws.size()),
                                        nullptr, 0, nullptr, nullptr);
    if (len <= 0) return {};
    std::string out(static_cast<std::size_t>(len), '\0');
    WideCharToMultiByte(CP_UTF8, 0, ws.data(), static_cast<int>(ws.size()),
                        out.data(), len, nullptr, nullptr);
    return out;
}

class VeloxDropTarget final : public IDropTarget {
public:
    explicit VeloxDropTarget(std::function<void(std::vector<std::string>)> callback)
        : callback_(std::move(callback)) {}

    ULONG STDMETHODCALLTYPE AddRef() override { return ++ref_count_; }
    ULONG STDMETHODCALLTYPE Release() override {
        const ULONG c = --ref_count_;
        if (c == 0) delete this;
        return c;
    }
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void** ppv) override {
        if (!ppv) return E_POINTER;
        if (IsEqualIID(riid, IID_IUnknown) || IsEqualIID(riid, IID_IDropTarget)) {
            *ppv = static_cast<IDropTarget*>(this);
            AddRef();
            return S_OK;
        }
        *ppv = nullptr;
        return E_NOINTERFACE;
    }

    HRESULT STDMETHODCALLTYPE DragEnter(IDataObject* pDataObj, DWORD, POINTL, DWORD* pdwEffect) override {
        FORMATETC fmt_text{CF_UNICODETEXT, nullptr, DVASPECT_CONTENT, -1, TYMED_HGLOBAL};
        FORMATETC fmt_file{CF_HDROP, nullptr, DVASPECT_CONTENT, -1, TYMED_HGLOBAL};
        if (pDataObj && (SUCCEEDED(pDataObj->QueryGetData(&fmt_text)) ||
                         SUCCEEDED(pDataObj->QueryGetData(&fmt_file)))) {
            *pdwEffect = DROPEFFECT_COPY;
        } else {
            *pdwEffect = DROPEFFECT_NONE;
        }
        return S_OK;
    }

    HRESULT STDMETHODCALLTYPE DragOver(DWORD, POINTL, DWORD* pdwEffect) override {
        *pdwEffect = DROPEFFECT_COPY;
        return S_OK;
    }

    HRESULT STDMETHODCALLTYPE DragLeave() override { return S_OK; }

    HRESULT STDMETHODCALLTYPE Drop(IDataObject* pDataObj, DWORD, POINTL, DWORD* pdwEffect) override {
        *pdwEffect = DROPEFFECT_NONE;
        if (!pDataObj || !callback_) return S_OK;

        // 1. Dropped .txt / .url files from Explorer (CF_HDROP)
        FORMATETC fmt_file{CF_HDROP, nullptr, DVASPECT_CONTENT, -1, TYMED_HGLOBAL};
        STGMEDIUM stg_f{};
        if (SUCCEEDED(pDataObj->GetData(&fmt_file, &stg_f))) {
            std::vector<std::string> found;
            if (HDROP hdrop = static_cast<HDROP>(stg_f.hGlobal)) {
                const UINT count = DragQueryFileW(hdrop, 0xFFFFFFFF, nullptr, 0);
                for (UINT i = 0; i < count && i < 16; ++i) {
                    wchar_t wpath[MAX_PATH]{};
                    if (DragQueryFileW(hdrop, i, wpath, MAX_PATH) > 0) {
                        std::filesystem::path p(wpath);
                        std::string ext = p.extension().string();
                        std::transform(ext.begin(), ext.end(), ext.begin(),
                                       [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
                        if (ext != ".txt" && ext != ".url" && ext != ".m3u" && ext != ".m3u8" &&
                            ext != ".csv" && ext != ".json") {
                            continue;
                        }
                        std::error_code ec;
                        const auto fsz = std::filesystem::file_size(p, ec);
                        if (ec || fsz == 0 || fsz > 2ULL * 1024ULL * 1024ULL) continue;
                        std::ifstream in(p, std::ios::binary);
                        if (in) {
                            std::string buf(static_cast<std::size_t>(fsz), '\0');
                            in.read(buf.data(), static_cast<std::streamsize>(fsz));
                            auto urls = Win32Platform::extract_all_urls(buf);
                            for (auto& u : urls) found.push_back(std::move(u));
                        }
                    }
                }
            }
            ReleaseStgMedium(&stg_f);
            if (!found.empty()) {
                callback_(std::move(found));
                *pdwEffect = DROPEFFECT_COPY;
                return S_OK;
            }
        }

        // 2. Dropped URL or multi-line URL text (CF_UNICODETEXT)
        FORMATETC fmt{CF_UNICODETEXT, nullptr, DVASPECT_CONTENT, -1, TYMED_HGLOBAL};
        STGMEDIUM stg{};
        if (SUCCEEDED(pDataObj->GetData(&fmt, &stg))) {
            if (stg.hGlobal) {
                if (const auto* wptr = static_cast<const wchar_t*>(GlobalLock(stg.hGlobal))) {
                    std::string text = wide_to_utf8(wptr);
                    GlobalUnlock(stg.hGlobal);
                    auto urls = Win32Platform::extract_all_urls(text);
                    if (!urls.empty()) {
                        callback_(std::move(urls));
                        *pdwEffect = DROPEFFECT_COPY;
                    }
                }
            }
            ReleaseStgMedium(&stg);
        }
        return S_OK;
    }

private:
    std::atomic<ULONG> ref_count_{1};
    std::function<void(std::vector<std::string>)> callback_;
};

} // namespace

Win32Platform::~Win32Platform() {
    detach();
}

void Win32Platform::attach(HWND hwnd,
                           HINSTANCE hinst,
                           std::function<void(std::vector<std::string>)> on_urls_dropped) {
    hwnd_ = hwnd;
    hinst_ = hinst;

    if (hwnd_) {
        clipboard_listening_ = (AddClipboardFormatListener(hwnd_) != FALSE);
        // Register global keyboard hardware media hotkeys (works even while gaming or minimized in tray!)
        const bool hk1 = RegisterHotKey(hwnd_, kHotKeyMediaPlayPause, MOD_NOREPEAT, VK_MEDIA_PLAY_PAUSE) != FALSE;
        const bool hk2 = RegisterHotKey(hwnd_, kHotKeyMediaNext, MOD_NOREPEAT, VK_MEDIA_NEXT_TRACK) != FALSE;
        const bool hk3 = RegisterHotKey(hwnd_, kHotKeyMediaPrev, MOD_NOREPEAT, VK_MEDIA_PREV_TRACK) != FALSE;
        const bool hk4 = RegisterHotKey(hwnd_, kHotKeyMediaStop, MOD_NOREPEAT, VK_MEDIA_STOP) != FALSE;
        media_hotkeys_registered_ = hk1 || hk2 || hk3 || hk4;

        ITaskbarList3* tb = nullptr;
        if (SUCCEEDED(CoCreateInstance(CLSID_TaskbarList, nullptr, CLSCTX_INPROC_SERVER,
                                       IID_ITaskbarList3, reinterpret_cast<void**>(&tb))) && tb) {
            if (SUCCEEDED(tb->HrInit())) {
                taskbar_list_ = tb;
            } else {
                tb->Release();
            }
        }

        if (on_urls_dropped) {
            auto* dt = new VeloxDropTarget(std::move(on_urls_dropped));
            if (SUCCEEDED(RegisterDragDrop(hwnd_, dt))) {
                drop_target_ = dt;
            } else {
                dt->Release();
            }
        }
    }
    init_tray();
}

void Win32Platform::detach() {
    remove_tray();
    if (hwnd_ && media_hotkeys_registered_) {
        UnregisterHotKey(hwnd_, kHotKeyMediaPlayPause);
        UnregisterHotKey(hwnd_, kHotKeyMediaNext);
        UnregisterHotKey(hwnd_, kHotKeyMediaPrev);
        UnregisterHotKey(hwnd_, kHotKeyMediaStop);
        media_hotkeys_registered_ = false;
    }
    if (taskbar_list_) {
        static_cast<ITaskbarList3*>(taskbar_list_)->Release();
        taskbar_list_ = nullptr;
    }
    if (hwnd_ && clipboard_listening_) {
        RemoveClipboardFormatListener(hwnd_);
        clipboard_listening_ = false;
    }
    if (hwnd_ && drop_target_) {
        RevokeDragDrop(hwnd_);
        static_cast<VeloxDropTarget*>(drop_target_)->Release();
        drop_target_ = nullptr;
    }
    hwnd_ = nullptr;
}

void Win32Platform::set_titlebar_style(bool dark_mode, std::uint32_t rgb_caption_color) const {
    if (!hwnd_) return;
    BOOL dark = dark_mode ? TRUE : FALSE;
    DwmSetWindowAttribute(hwnd_, DWMWA_USE_IMMERSIVE_DARK_MODE, &dark, sizeof(dark));

    // COLORREF is 0x00BBGGRR
    const COLORREF cap = RGB((rgb_caption_color >> 16) & 0xFF,
                             (rgb_caption_color >> 8) & 0xFF,
                             rgb_caption_color & 0xFF);
    const COLORREF txt = dark_mode ? RGB(244, 244, 245) : RGB(9, 9, 11);
    DwmSetWindowAttribute(hwnd_, DWMWA_CAPTION_COLOR, &cap, sizeof(cap));
    DwmSetWindowAttribute(hwnd_, DWMWA_TEXT_COLOR, &txt, sizeof(txt));
}

void Win32Platform::set_window_opacity(float alpha) const {
    if (!hwnd_) return;
    const float clamped = std::clamp(alpha, 0.50f, 1.0f);
    LONG_PTR ex = GetWindowLongPtrW(hwnd_, GWL_EXSTYLE);
    if (clamped >= 0.995f) {
        if (ex & WS_EX_LAYERED) {
            SetWindowLongPtrW(hwnd_, GWL_EXSTYLE, ex & ~WS_EX_LAYERED);
            RedrawWindow(hwnd_, nullptr, nullptr, RDW_ERASE | RDW_INVALIDATE | RDW_FRAME | RDW_ALLCHILDREN);
        }
    } else {
        if (!(ex & WS_EX_LAYERED)) {
            SetWindowLongPtrW(hwnd_, GWL_EXSTYLE, ex | WS_EX_LAYERED);
        }
        const BYTE b_alpha = static_cast<BYTE>(clamped * 255.0f);
        SetLayeredWindowAttributes(hwnd_, 0, b_alpha, LWA_ALPHA);
    }
}

void Win32Platform::set_always_on_top(bool topmost) const {
    if (!hwnd_) return;
    SetWindowPos(hwnd_,
                 topmost ? HWND_TOPMOST : HWND_NOTOPMOST,
                 0, 0, 0, 0,
                 SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE);
}

void Win32Platform::init_tray() {
    if (!hwnd_ || tray_installed_) return;

    NOTIFYICONDATAW nid{};
    nid.cbSize = sizeof(nid);
    nid.hWnd = hwnd_;
    nid.uID = 1;
    nid.uFlags = NIF_ICON | NIF_MESSAGE | NIF_TIP;
    nid.uCallbackMessage = WM_VELOX_TRAY;
    nid.hIcon = LoadIconW(hinst_, L"IDI_ICON1");
    if (!nid.hIcon) {
        nid.hIcon = LoadIconW(nullptr, IDI_APPLICATION);
    }
    wcsncpy(nid.szTip, L"VELOX Media Engine", ARRAYSIZE(nid.szTip) - 1);

    tray_installed_ = (Shell_NotifyIconW(NIM_ADD, &nid) != FALSE);
}

void Win32Platform::remove_tray() {
    if (!hwnd_ || !tray_installed_) return;
    NOTIFYICONDATAW nid{};
    nid.cbSize = sizeof(nid);
    nid.hWnd = hwnd_;
    nid.uID = 1;
    Shell_NotifyIconW(NIM_DELETE, &nid);
    tray_installed_ = false;
}

void Win32Platform::show_tray_notification(std::string_view title, std::string_view body) const {
    if (!hwnd_ || !tray_installed_) return;

    NOTIFYICONDATAW nid{};
    nid.cbSize = sizeof(nid);
    nid.hWnd = hwnd_;
    nid.uID = 1;
    nid.uFlags = NIF_INFO;
    nid.dwInfoFlags = NIIF_INFO | NIIF_NOSOUND;

    const auto wtitle = utf8_to_wide(title);
    const auto wbody = utf8_to_wide(body);
    wcsncpy(nid.szInfoTitle, wtitle.c_str(), ARRAYSIZE(nid.szInfoTitle) - 1);
    wcsncpy(nid.szInfo, wbody.c_str(), ARRAYSIZE(nid.szInfo) - 1);

    Shell_NotifyIconW(NIM_MODIFY, &nid);
}

void Win32Platform::update_now_playing_shell(bool has_track,
                                             bool is_playing,
                                             std::string_view title,
                                             std::string_view artist,
                                             std::uint64_t pos_ms,
                                             std::uint64_t dur_ms) const {
    if (!hwnd_) return;

    std::string caption = "VELOX Studio";
    if (has_track && !title.empty()) {
        caption = std::string(is_playing ? "> " : "|| ") + std::string(title);
        if (!artist.empty()) {
            caption += " - " + std::string(artist);
        }
        caption += " · VELOX Studio";
    }
    const auto wcap = utf8_to_wide(caption);
    SetWindowTextW(hwnd_, wcap.c_str());

    if (tray_installed_) {
        NOTIFYICONDATAW nid{};
        nid.cbSize = sizeof(nid);
        nid.hWnd = hwnd_;
        nid.uID = 1;
        nid.uFlags = NIF_TIP;
        wcsncpy(nid.szTip, wcap.c_str(), ARRAYSIZE(nid.szTip) - 1);
        Shell_NotifyIconW(NIM_MODIFY, &nid);
    }

    if (taskbar_list_) {
        auto* tb = static_cast<ITaskbarList3*>(taskbar_list_);
        if (!has_track || dur_ms == 0) {
            tb->SetProgressState(hwnd_, TBPF_NOPROGRESS);
        } else {
            tb->SetProgressState(hwnd_, is_playing ? TBPF_NORMAL : TBPF_PAUSED);
            tb->SetProgressValue(hwnd_, std::min(pos_ms, dur_ms), dur_ms);
        }
    }
}

void Win32Platform::show_tray_context_menu(bool clipboard_watch_enabled,
                                           bool has_media,
                                           bool is_playing,
                                           std::function<void()> on_restore,
                                           std::function<void()> on_play_pause,
                                           std::function<void()> on_next,
                                           std::function<void()> on_prev,
                                           std::function<void()> on_toggle_clipboard,
                                           std::function<void()> on_quit) const {
    if (!hwnd_) return;
    HMENU menu = CreatePopupMenu();
    if (!menu) return;

    constexpr UINT kCmdRestore   = 1001;
    constexpr UINT kCmdClip      = 1002;
    constexpr UINT kCmdQuit      = 1003;
    constexpr UINT kCmdPlayPause = 1004;
    constexpr UINT kCmdNext      = 1005;
    constexpr UINT kCmdPrev      = 1006;

    AppendMenuW(menu, MF_STRING, kCmdRestore, L"Open VELOX Studio");
    if (has_media) {
        AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
        AppendMenuW(menu, MF_STRING, kCmdPlayPause, is_playing ? L"Pause Music" : L"Play Music");
        AppendMenuW(menu, MF_STRING, kCmdNext, L"Next Track");
        AppendMenuW(menu, MF_STRING, kCmdPrev, L"Previous Track");
    }
    AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
    AppendMenuW(menu,
                MF_STRING | (clipboard_watch_enabled ? MF_CHECKED : MF_UNCHECKED),
                kCmdClip,
                L"Clipboard Watcher");
    AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
    AppendMenuW(menu, MF_STRING, kCmdQuit, L"Exit");

    POINT pt{};
    GetCursorPos(&pt);
    SetForegroundWindow(hwnd_);
    const UINT cmd = static_cast<UINT>(
        TrackPopupMenu(menu, TPM_RETURNCMD | TPM_NONOTIFY, pt.x, pt.y, 0, hwnd_, nullptr));
    DestroyMenu(menu);

    if (cmd == kCmdRestore && on_restore) on_restore();
    else if (cmd == kCmdPlayPause && on_play_pause) on_play_pause();
    else if (cmd == kCmdNext && on_next) on_next();
    else if (cmd == kCmdPrev && on_prev) on_prev();
    else if (cmd == kCmdClip && on_toggle_clipboard) on_toggle_clipboard();
    else if (cmd == kCmdQuit && on_quit) on_quit();
}

std::optional<std::string> Win32Platform::read_clipboard_text() {
    if (!IsClipboardFormatAvailable(CF_UNICODETEXT)) {
        return std::nullopt;
    }
    if (!OpenClipboard(nullptr)) {
        return std::nullopt;
    }
    std::optional<std::string> out;
    if (HANDLE h = GetClipboardData(CF_UNICODETEXT)) {
        if (const auto* wptr = static_cast<const wchar_t*>(GlobalLock(h))) {
            out = wide_to_utf8(wptr);
            GlobalUnlock(h);
        }
    }
    CloseClipboard();
    return out;
}

std::optional<std::string> Win32Platform::extract_first_url(std::string_view text) {
    auto all = extract_all_urls(text);
    if (all.empty()) return std::nullopt;
    return all.front();
}

std::vector<std::string> Win32Platform::extract_all_urls(std::string_view text) {
    static const std::regex kUrlPat(R"((https?://[^\s"'<>]+))", std::regex::icase);
    std::string s(text);
    std::vector<std::string> out;
    std::set<std::string> seen;
    for (auto it = std::sregex_iterator(s.begin(), s.end(), kUrlPat);
         it != std::sregex_iterator(); ++it) {
        std::string u = (*it)[1].str();
        while (!u.empty() && (u.back() == '.' || u.back() == ',' || u.back() == ')' || u.back() == ';')) {
            u.pop_back();
        }
        if (!u.empty() && seen.insert(u).second) {
            out.push_back(std::move(u));
        }
    }
    return out;
}

bool Win32Platform::is_supported_media_url(std::string_view text) {
    auto url = extract_first_url(text);
    if (!url) return false;
    std::string low = *url;
    std::transform(low.begin(), low.end(), low.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return low.find("youtube.com/watch") != std::string::npos ||
           low.find("youtu.be/") != std::string::npos ||
           low.find("youtube.com/shorts/") != std::string::npos ||
           low.find("youtube.com/playlist") != std::string::npos ||
           low.find("youtube.com/@") != std::string::npos ||
           low.find("music.youtube.com/watch") != std::string::npos ||
           low.find("soundcloud.com/") != std::string::npos ||
           low.find("bandcamp.com/") != std::string::npos ||
           low.find("x.com/") != std::string::npos ||
           low.find("twitter.com/") != std::string::npos ||
           low.find("reddit.com/") != std::string::npos ||
           low.find("tiktok.com/") != std::string::npos ||
           low.find(".m3u8") != std::string::npos ||
           low.find(".mpd") != std::string::npos ||
           low.find(".mp4") != std::string::npos ||
           low.find(".webm") != std::string::npos ||
           low.find(".mkv") != std::string::npos;
}

std::optional<std::filesystem::path> Win32Platform::pick_folder(
    const std::filesystem::path& initial_dir) const {
    IFileOpenDialog* dialog = nullptr;
    HRESULT hr = CoCreateInstance(CLSID_FileOpenDialog, nullptr, CLSCTX_ALL,
                                  IID_IFileOpenDialog, reinterpret_cast<void**>(&dialog));
    if (FAILED(hr) || !dialog) {
        return std::nullopt;
    }

    DWORD opts = 0;
    if (SUCCEEDED(dialog->GetOptions(&opts))) {
        dialog->SetOptions(opts | FOS_PICKFOLDERS | FOS_FORCEFILESYSTEM | FOS_PATHMUSTEXIST);
    }
    dialog->SetTitle(L"Select Download Folder — VELOX");

    if (!initial_dir.empty() && std::filesystem::exists(initial_dir)) {
        IShellItem* init_item = nullptr;
        if (SUCCEEDED(SHCreateItemFromParsingName(initial_dir.c_str(), nullptr,
                                                  IID_IShellItem,
                                                  reinterpret_cast<void**>(&init_item)))) {
            dialog->SetFolder(init_item);
            init_item->Release();
        }
    }

    std::optional<std::filesystem::path> result;
    if (SUCCEEDED(dialog->Show(hwnd_))) {
        IShellItem* item = nullptr;
        if (SUCCEEDED(dialog->GetResult(&item)) && item) {
            PWSTR path = nullptr;
            if (SUCCEEDED(item->GetDisplayName(SIGDN_FILESYSPATH, &path)) && path) {
                result = std::filesystem::path(path);
                CoTaskMemFree(path);
            }
            item->Release();
        }
    }

    dialog->Release();
    return result;
}

std::optional<std::filesystem::path> Win32Platform::pick_cookie_file() const {
    IFileOpenDialog* dialog = nullptr;
    HRESULT hr = CoCreateInstance(CLSID_FileOpenDialog, nullptr, CLSCTX_ALL,
                                  IID_IFileOpenDialog, reinterpret_cast<void**>(&dialog));
    if (FAILED(hr) || !dialog) {
        return std::nullopt;
    }

    DWORD opts = 0;
    if (SUCCEEDED(dialog->GetOptions(&opts))) {
        dialog->SetOptions(opts | FOS_FORCEFILESYSTEM | FOS_FILEMUSTEXIST);
    }
    dialog->SetTitle(L"Import Netscape cookies.txt — VELOX");

    const COMDLG_FILTERSPEC filters[] = {
        {L"Netscape Cookie Files (*.txt)", L"*.txt"},
        {L"All Files (*.*)", L"*.*"}
    };
    dialog->SetFileTypes(2, filters);

    std::optional<std::filesystem::path> result;
    if (SUCCEEDED(dialog->Show(hwnd_))) {
        IShellItem* item = nullptr;
        if (SUCCEEDED(dialog->GetResult(&item)) && item) {
            PWSTR path = nullptr;
            if (SUCCEEDED(item->GetDisplayName(SIGDN_FILESYSPATH, &path)) && path) {
                result = std::filesystem::path(path);
                CoTaskMemFree(path);
            }
            item->Release();
        }
    }
    dialog->Release();
    return result;
}

std::optional<std::filesystem::path> Win32Platform::pick_text_file() const {
    IFileOpenDialog* dialog = nullptr;
    HRESULT hr = CoCreateInstance(CLSID_FileOpenDialog, nullptr, CLSCTX_ALL,
                                  IID_IFileOpenDialog, reinterpret_cast<void**>(&dialog));
    if (FAILED(hr) || !dialog) return std::nullopt;

    DWORD opts = 0;
    if (SUCCEEDED(dialog->GetOptions(&opts))) {
        dialog->SetOptions(opts | FOS_FORCEFILESYSTEM | FOS_FILEMUSTEXIST);
    }
    dialog->SetTitle(L"Load Batch Links File (.txt) — VELOX");

    const COMDLG_FILTERSPEC filters[] = {
        {L"Text Link Lists (*.txt;*.url)", L"*.txt;*.url"},
        {L"All Files (*.*)", L"*.*"}
    };
    dialog->SetFileTypes(2, filters);

    std::optional<std::filesystem::path> result;
    if (SUCCEEDED(dialog->Show(hwnd_))) {
        IShellItem* item = nullptr;
        if (SUCCEEDED(dialog->GetResult(&item)) && item) {
            PWSTR path = nullptr;
            if (SUCCEEDED(item->GetDisplayName(SIGDN_FILESYSPATH, &path)) && path) {
                result = std::filesystem::path(path);
                CoTaskMemFree(path);
            }
            item->Release();
        }
    }
    dialog->Release();
    return result;
}

std::optional<std::filesystem::path> Win32Platform::pick_any_file() const {
    IFileOpenDialog* dialog = nullptr;
    HRESULT hr = CoCreateInstance(CLSID_FileOpenDialog, nullptr, CLSCTX_ALL,
                                  IID_IFileOpenDialog, reinterpret_cast<void**>(&dialog));
    if (FAILED(hr) || !dialog) return std::nullopt;

    DWORD opts = 0;
    if (SUCCEEDED(dialog->GetOptions(&opts))) {
        dialog->SetOptions(opts | FOS_FORCEFILESYSTEM | FOS_FILEMUSTEXIST);
    }
    dialog->SetTitle(L"Select File for Local Transfer — VELOX");

    const COMDLG_FILTERSPEC filters[] = {
        {L"All Files (*.*)", L"*.*"},
        {L"Vault / KeePass (*.kdbx)", L"*.kdbx"},
        {L"Images & Video (*.jpg;*.png;*.mp4;*.mkv)", L"*.jpg;*.jpeg;*.png;*.webp;*.mp4;*.mkv;*.mov"}
    };
    dialog->SetFileTypes(3, filters);

    std::optional<std::filesystem::path> result;
    if (SUCCEEDED(dialog->Show(hwnd_))) {
        IShellItem* item = nullptr;
        if (SUCCEEDED(dialog->GetResult(&item)) && item) {
            PWSTR path = nullptr;
            if (SUCCEEDED(item->GetDisplayName(SIGDN_FILESYSPATH, &path)) && path) {
                result = std::filesystem::path(path);
                CoTaskMemFree(path);
            }
            item->Release();
        }
    }
    dialog->Release();
    return result;
}

std::optional<std::filesystem::path> Win32Platform::pick_image_file() const {
    IFileOpenDialog* dialog = nullptr;
    HRESULT hr = CoCreateInstance(CLSID_FileOpenDialog, nullptr, CLSCTX_ALL,
                                  IID_IFileOpenDialog, reinterpret_cast<void**>(&dialog));
    if (FAILED(hr) || !dialog) {
        return std::nullopt;
    }

    DWORD opts = 0;
    if (SUCCEEDED(dialog->GetOptions(&opts))) {
        dialog->SetOptions(opts | FOS_FORCEFILESYSTEM | FOS_FILEMUSTEXIST);
    }
    dialog->SetTitle(L"Select Background Wallpaper — VELOX");

    const COMDLG_FILTERSPEC filters[] = {
        {L"Images (*.png;*.jpg;*.jpeg;*.bmp)", L"*.png;*.jpg;*.jpeg;*.bmp"},
        {L"All Files (*.*)", L"*.*"}
    };
    dialog->SetFileTypes(2, filters);

    std::optional<std::filesystem::path> result;
    if (SUCCEEDED(dialog->Show(hwnd_))) {
        IShellItem* item = nullptr;
        if (SUCCEEDED(dialog->GetResult(&item)) && item) {
            PWSTR path = nullptr;
            if (SUCCEEDED(item->GetDisplayName(SIGDN_FILESYSPATH, &path)) && path) {
                result = std::filesystem::path(path);
                CoTaskMemFree(path);
            }
            item->Release();
        }
    }
    dialog->Release();
    return result;
}

void Win32Platform::open_file(const std::filesystem::path& path) {
    // Security guard: block opening potentially dangerous executable/script files via ShellExecuteW
    std::wstring ext = path.extension().wstring();
    for (wchar_t& ch : ext) ch = static_cast<wchar_t>(towlower(ch));
    static constexpr const wchar_t* kBlocked[] = {
        L".exe", L".bat", L".cmd", L".ps1", L".vbs", L".vbe", L".js", L".jse",
        L".msi", L".msp", L".scr", L".com", L".pif", L".lnk", L".hta", L".reg", L".dll"
    };
    for (const wchar_t* b : kBlocked) {
        if (ext == b) {
            reveal_in_explorer(path);
            return;
        }
    }
    ShellExecuteW(nullptr, L"open", path.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
}

void Win32Platform::launch_verified_installer(const std::filesystem::path& installer_path) {
    // Only called after UpdateChecker verified cryptographic SHA-256 against GitHub Release SHA256SUMS.txt
    ShellExecuteW(nullptr, L"open", installer_path.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
}

void Win32Platform::open_folder(const std::filesystem::path& dir) {
    std::error_code ec;
    std::filesystem::create_directories(dir, ec);
    ShellExecuteW(nullptr, L"explore", dir.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
}

void Win32Platform::reveal_in_explorer(const std::filesystem::path& path) {
    const std::wstring arg = L"/select,\"" + path.wstring() + L"\"";
    ShellExecuteW(nullptr, L"open", L"explorer.exe", arg.c_str(), nullptr, SW_SHOWNORMAL);
}

void Win32Platform::play_completion_sound() {
    MessageBeep(MB_ICONASTERISK);
}

bool Win32Platform::sleep_computer() {
    using SetSuspendFn = BOOLEAN(WINAPI*)(BOOLEAN, BOOLEAN, BOOLEAN);
    HMODULE mod = LoadLibraryW(L"PowrProf.dll");
    if (!mod) return false;
    const FARPROC raw_proc = GetProcAddress(mod, "SetSuspendState");
    SetSuspendFn fn = nullptr;
    if (raw_proc) {
        std::memcpy(&fn, &raw_proc, sizeof(fn));
    }
    bool ok = false;
    if (fn) {
        ok = (fn(FALSE, FALSE, FALSE) != FALSE);
    }
    FreeLibrary(mod);
    return ok;
}

bool Win32Platform::shutdown_computer() {
    HANDLE token = nullptr;
    if (OpenProcessToken(GetCurrentProcess(), TOKEN_ADJUST_PRIVILEGES | TOKEN_QUERY, &token)) {
        TOKEN_PRIVILEGES tkp{};
        if (LookupPrivilegeValueW(nullptr, SE_SHUTDOWN_NAME, &tkp.Privileges[0].Luid)) {
            tkp.PrivilegeCount = 1;
            tkp.Privileges[0].Attributes = SE_PRIVILEGE_ENABLED;
            AdjustTokenPrivileges(token, FALSE, &tkp, 0, nullptr, nullptr);
        }
        CloseHandle(token);
    }
    return ExitWindowsEx(EWX_SHUTDOWN | EWX_POWEROFF, SHTDN_REASON_MAJOR_APPLICATION) != FALSE;
}

bool Win32Platform::set_launch_at_startup(bool enabled, bool start_minimized) {
    HKEY hKey = nullptr;
    const LONG open_res = RegOpenKeyExW(
        HKEY_CURRENT_USER,
        L"Software\\Microsoft\\Windows\\CurrentVersion\\Run",
        0, KEY_SET_VALUE, &hKey);
    if (open_res != ERROR_SUCCESS || !hKey) {
        return false;
    }

    bool ok = false;
    if (!enabled) {
        const LONG del_res = RegDeleteValueW(hKey, L"VELOXStudio");
        ok = (del_res == ERROR_SUCCESS || del_res == ERROR_FILE_NOT_FOUND);
    } else {
        wchar_t exe_buf[MAX_PATH]{};
        const DWORD len = GetModuleFileNameW(nullptr, exe_buf, MAX_PATH);
        if (len > 0 && len < MAX_PATH) {
            std::wstring cmd = L"\"";
            cmd.append(exe_buf, len);
            cmd += L"\"";
            if (start_minimized) {
                cmd += L" --minimized";
            }
            const DWORD bytes = static_cast<DWORD>((cmd.size() + 1) * sizeof(wchar_t));
            ok = (RegSetValueExW(hKey, L"VELOXStudio", 0, REG_SZ,
                                 reinterpret_cast<const BYTE*>(cmd.c_str()), bytes) == ERROR_SUCCESS);
        }
    }

    RegCloseKey(hKey);
    return ok;
}

bool Win32Platform::is_launch_at_startup_enabled() {
    HKEY hKey = nullptr;
    if (RegOpenKeyExW(HKEY_CURRENT_USER,
                      L"Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                      0, KEY_QUERY_VALUE, &hKey) != ERROR_SUCCESS || !hKey) {
        return false;
    }
    DWORD type = 0;
    const bool exists = (RegQueryValueExW(hKey, L"VELOXStudio", nullptr, &type, nullptr, nullptr) == ERROR_SUCCESS);
    RegCloseKey(hKey);
    return exists;
}

std::filesystem::path Win32Platform::default_downloads_dir() {
    PWSTR path = nullptr;
    if (SUCCEEDED(SHGetKnownFolderPath(FOLDERID_Downloads, 0, nullptr, &path)) && path) {
        std::filesystem::path out(path);
        CoTaskMemFree(path);
        return out;
    }
    return std::filesystem::current_path();
}

} // namespace media::gui
