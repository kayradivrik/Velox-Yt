#pragma once

#include <cstdint>
#include <span>
#include <string_view>

namespace media::core {

enum class Language : std::uint8_t {
    En = 0, // English (Default & Primary)
    Tr,     // Türkçe
    De,     // Deutsch
    Es,     // Español
    Fr,     // Français
    Pt,     // Português
    It,     // Italiano
    Ru,     // Русский
    Count
};

struct LanguageDescriptor {
    Language id;
    std::string_view code;        // ISO 639-1 ("en", "tr", ...)
    std::string_view native_name; // Display name ("English", "Türkçe", ...)
};

enum class StrKey : std::uint16_t {
    // Top Bar & Navigation
    PasteLink = 0,
    QuickUrlHint,
    WatchLabel,
    WatchTooltip,
    ThemePrefix,
    SettingsBtn,
    TabAll,
    TabActive,
    TabVideo,
    TabAudio,
    TabCompleted,
    FilterQueueHint,
    ClearDone,

    // Clipboard Banner
    ClipboardTag,
    Download1080Now,
    DownloadMaxNow,
    InspectBtn,
    DismissBtn,

    // Empty State
    EmptyTitle,
    EmptyNoMatch,
    EmptySubtitle,

    // Job States & Card Actions
    StateQueued,
    StateExtracting,
    StateDownloadingVideo,
    StateDownloadingAudio,
    StateMuxing,
    StateTranscoding,
    StateCompleted,
    StateFailed,
    StateCancelled,
    BtnCancel,
    BtnPlay,
    BtnFolder,
    BtnRemove,
    BtnClose,
    BtnDone,
    BtnDownload,
    BtnQueuePlaylist,
    BtnCheckUpdates,
    BtnChangeFolder,

    // Inspector Modal
    PrepareDownload,
    ExtractingManifest,
    ExtractingSubtitle,
    ModeHeader,
    ModeVideoAudio,
    ModeAudioOnly,
    AudioFormatHeader,
    ContainerCodecHeader,
    SubtitlesHeader,
    SubNone,
    QualityHeader,
    SizeHeader,
    NoMatchingStreams,
    ItemRangeHeader,
    QualityFormatHeader,
    PlaylistSubFormat,

    // Settings Modal
    PreferencesTitle,
    AppearanceHeader,
    LanguageHeader,
    DownloadDirHeader,
    ConnectionsHeader,
    RateLimitHeader,
    UnlimitedLabel,
    CollisionHeader,
    CollisionAutoRename,
    CollisionOverwrite,
    CollisionSkip,
    ToggleEmbedThumb,
    ToggleEmbedChapters,
    ToggleSmartAuto,
    ToggleMinTray,

    // Telemetry & Tray
    PeakLabel,
    ActiveLabel,
    ThreadsLabel,
    CapLabel,
    TrayRunningTitle,
    TrayRunningBody,
    TrayLinkDetectedTitle,
    TrayLinkDetectedBody,
    TrayCompleteTitle,
    TrayFailedTitle,
    TraySmartTitle,
    TraySmartBody,
    UpdateUpToDate,
    UpdateAvailable,
    UpdateUnavailable,

    // CLI Prompts
    CliExtracting,
    CliSavedTo,
    CliSkippingExisting,
    CliUpToDate,
    CliNewVersion,

    // Pause / Resume & Cookies Import
    StatePaused,
    BtnPause,
    BtnResume,
    CookiesHeader,
    BtnImportCookies,
    BtnClearCookies,
    CookiesNoneLoaded,

    // VELOX Studio v2.0 (Navigation, Batch, Night Mode, Appearance, Diagnostics, Stats, Command Palette)
    NavQueue,
    NavBatch,
    NavStats,
    NavSettings,
    BtnRetry,
    BatchTitle,
    BatchSubtitle,
    BtnLoadTxt,
    BtnPasteClip,
    BtnClear,
    BatchQueueAll,
    NightModeHeader,
    NightNone,
    NightSound,
    NightSleep,
    NightShutdown,
    NightCancel,
    NightRunNow,
    TabAppearance,
    TabEngine,
    TabBehavior,
    WallpaperHeader,
    BtnChoosePhoto,
    WallpaperOpacity,
    GlassOpacity,
    WindowOpacity,
    ToggleAlwaysOnTop,
    FilenameTemplateHeader,
    MaxConcurrentHeader,
    SmartQualityHeader,
    ProxyHeader,
    ToggleResume,
    ToggleNotifyDone,
    DiagnosticsHeader,
    BtnOpenLogs,
    BtnExportDiag,
    BtnInstallUpdate,
    UpdateDownloading,
    UpdateVerified,
    StatsTitle,
    StatsTotalFiles,
    StatsTotalVolume,
    StatsPeakSpeed,
    CmdPaletteHint,
    CmdNoMatches,

    // VELOX Studio v2.2 (Startup, Custom Accent, UI Scale, Codec/Sub Defaults, Refresh & Reset)
    CustomAccentHeader,
    ToggleCustomAccent,
    UiScaleHeader,
    PreferredCodecHeader,
    AutoSubLangHeader,
    ToggleLaunchStartup,
    ToggleStartMinimized,
    BtnRefreshProfiles,
    BtnResetDefaults,
    ProfilesRefreshed,
    DefaultsRestored,

    Count
};

class I18n {
public:
    static I18n& instance();

    void set_language(Language lang);
    bool set_language_code(std::string_view code);

    [[nodiscard]] Language language() const noexcept { return current_; }
    [[nodiscard]] std::string_view language_code() const noexcept;
    [[nodiscard]] const char* tr(StrKey key) const noexcept;

    [[nodiscard]] static std::span<const LanguageDescriptor> supported_languages() noexcept;
    [[nodiscard]] static Language parse_language(std::string_view code) noexcept;

private:
    I18n() = default;
    Language current_{Language::En};
};

// Shorthand helper
inline const char* tr(StrKey key) noexcept {
    return I18n::instance().tr(key);
}

} // namespace media::core
