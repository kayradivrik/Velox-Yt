package com.velox.studio.ui

data class UiStrings(
    val navSearch: String,
    val navLibrary: String,
    val navDownloads: String,
    val navSettings: String,
    val searchHint: String,
    val searchEmptyTitle: String,
    val searchEmptySubtitle: String,
    val pasteLinkBtn: String,
    val libMusic: String,
    val libLiked: String,
    val libPlaylists: String,
    val libVideos: String,
    val playAll: String,
    val shuffle: String,
    val newPlaylist: String,
    val playlistNameHint: String,
    val create: String,
    val cancel: String,
    val delete: String,
    val addToPlaylist: String,
    val noOfflineMusic: String,
    val noLikedYet: String,
    val noPlaylistsYet: String,
    val noVideosYet: String,
    val downloadsTitle: String,
    val clearDone: String,
    val noDownloads: String,
    val stateQueued: String,
    val stateExtracting: String,
    val stateDownloading: String,
    val stateMuxing: String,
    val stateVerifying: String,
    val stateCompleted: String,
    val stateSkippedDuplicate: String,
    val stateFailed: String,
    val stateCancelled: String,
    val badgeMissing: String,
    val badgeUntagged: String,
    val volumeLabel: String,
    val diagLogsHeader: String,
    val rescanIndex: String,
    val clearLogs: String,
    val copyLogs: String,
    val noLogsYet: String,
    val selectQuality: String,
    val resolvingStreams: String,
    val downloadOffline: String,
    val savedOffline: String,
    val nowPlaying: String,
    val sleepTimer: String,
    val sleepOff: String,
    val settingsTitle: String,
    val themeHeader: String,
    val languageHeader: String,
    val engineHeader: String,
    val refreshProfiles: String,
    val checkUpdates: String,
    val upToDate: String,
    val updateAvailable: String,
    val shareTip: String
)

fun stringsFor(lang: String): UiStrings = if (lang == "en") {
    UiStrings(
        navSearch = "Search",
        navLibrary = "Library",
        navDownloads = "Queue",
        navSettings = "Settings",
        searchHint = "Search song, artist, or paste YouTube URL...",
        searchEmptyTitle = "VELOX Music & Studio",
        searchEmptySubtitle = "Search any song to stream with screen off, save offline M4A with cover art, or download 1080p/4K MP4 videos.",
        pasteLinkBtn = "Paste URL",
        libMusic = "Music",
        libLiked = "Liked",
        libPlaylists = "Playlists",
        libVideos = "Videos",
        playAll = "Play All",
        shuffle = "Shuffle",
        newPlaylist = "New Playlist",
        playlistNameHint = "Playlist name...",
        create = "Create",
        cancel = "Cancel",
        delete = "Delete",
        addToPlaylist = "Add to Playlist",
        noOfflineMusic = "No offline songs yet. Search and tap Download to listen anywhere without internet.",
        noLikedYet = "Tap the heart icon on any song to save it to Liked.",
        noPlaylistsYet = "Create your own playlists to organize offline music.",
        noVideosYet = "Downloaded 1080p/4K videos appear here and in your Gallery (Movies/VELOX).",
        downloadsTitle = "Downloads",
        clearDone = "Clear Done",
        noDownloads = "No active or recent downloads.",
        stateQueued = "Queued",
        stateExtracting = "Resolving...",
        stateDownloading = "Downloading",
        stateMuxing = "Muxing MP4...",
        stateVerifying = "Verifying...",
        stateCompleted = "Saved",
        stateSkippedDuplicate = "Already in Library",
        stateFailed = "Failed",
        stateCancelled = "Cancelled",
        badgeMissing = "MISSING",
        badgeUntagged = "UNTAGGED",
        volumeLabel = "Volume",
        diagLogsHeader = "PLAYER & PIPELINE DIAGNOSTIC LOGS",
        rescanIndex = "Re-scan Index",
        clearLogs = "Clear",
        copyLogs = "Copy",
        noLogsYet = "No diagnostic events recorded yet.",
        selectQuality = "Select Format & Quality",
        resolvingStreams = "Resolving adaptive streams...",
        downloadOffline = "Download Offline",
        savedOffline = "Offline Ready",
        nowPlaying = "NOW PLAYING",
        sleepTimer = "Sleep Timer",
        sleepOff = "Off",
        settingsTitle = "Preferences",
        themeHeader = "APPEARANCE",
        languageHeader = "LANGUAGE",
        engineHeader = "SELF-HEALING ENGINE & UPDATES",
        refreshProfiles = "Refresh clients.json",
        checkUpdates = "Check Updates",
        upToDate = "Up to date",
        updateAvailable = "Update available",
        shareTip = "Tip: In YouTube app, tap Share -> VELOX to download instantly."
    )
} else {
    UiStrings(
        navSearch = "Ara",
        navLibrary = "Kütüphane",
        navDownloads = "İndirilenler",
        navSettings = "Ayarlar",
        searchHint = "Şarkı, sanatçı ara veya YouTube linki yapıştır...",
        searchEmptyTitle = "VELOX Music & Studio",
        searchEmptySubtitle = "İstediğin şarkıyı ara, ekran kapalı dinle, kapak fotoğraflı offline müzik indir ya da 1080p/4K video kaydet.",
        pasteLinkBtn = "Link Yapıştır",
        libMusic = "Müzikler",
        libLiked = "Beğenilenler",
        libPlaylists = "Listeler",
        libVideos = "Videolar",
        playAll = "Tümünü Çal",
        shuffle = "Karışık",
        newPlaylist = "Yeni Liste",
        playlistNameHint = "Çalma listesi adı...",
        create = "Oluştur",
        cancel = "İptal",
        delete = "Sil",
        addToPlaylist = "Listeye Ekle",
        noOfflineMusic = "Henüz çevrimdışı şarkı yok. Aradan istediğin şarkıyı indirip internetsiz dinleyebilirsin.",
        noLikedYet = "Beğendiğin şarkıları buraya eklemek için kalp simgesine dokun.",
        noPlaylistsYet = "Kendi çalma listelerini oluşturup şarkılarını düzenleyebilirsin.",
        noVideosYet = "İndirdiğin 1080p/4K videolar burada ve Galeride (Movies/VELOX) görünür.",
        downloadsTitle = "İndirme Kuyruğu",
        clearDone = "Bitenleri Sil",
        noDownloads = "Aktif veya tamamlanan indirme yok.",
        stateQueued = "Sırada",
        stateExtracting = "Çözülüyor...",
        stateDownloading = "İndiriliyor",
        stateMuxing = "MP4 Birleştiriliyor...",
        stateVerifying = "Doğrulanıyor...",
        stateCompleted = "Kaydedildi",
        stateSkippedDuplicate = "Zaten Kütüphanede",
        stateFailed = "Hata",
        stateCancelled = "İptal",
        badgeMissing = "KAYIP DOSYA",
        badgeUntagged = "ETİKETSİZ",
        volumeLabel = "Ses",
        diagLogsHeader = "OYNATICI & İNDİRME TEŞHİS LOGLARI",
        rescanIndex = "İndeksi Tara",
        clearLogs = "Temizle",
        copyLogs = "Kopyala",
        noLogsYet = "Henüz teşhis logu kaydedilmedi.",
        selectQuality = "Kalite & Format Seç",
        resolvingStreams = "Adaptif akışlar çözülüyor...",
        downloadOffline = "Offline İndir",
        savedOffline = "Çevrimdışı Hazır",
        nowPlaying = "ŞU AN ÇALIYOR",
        sleepTimer = "Uyku Zamanlayıcısı",
        sleepOff = "Kapalı",
        settingsTitle = "Ayarlar",
        themeHeader = "GÖRÜNÜM TEMASI",
        languageHeader = "DİL / LANGUAGE",
        engineHeader = "KENDİNİ ONARAN MOTOR & GÜNCELLEME",
        refreshProfiles = "Profilleri Tazele",
        checkUpdates = "Güncelleme Kontrol",
        upToDate = "Güncel",
        updateAvailable = "Yeni sürüm var",
        shareTip = "İpucu: YouTube uygulamasında Paylaş -> VELOX diyerek tek tıkla indirebilirsin."
    )
}

fun formatDuration(sec: Long): String {
    if (sec <= 0L) return "0:00"
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "—"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> "%.2f GB".format(bytes / gb)
        bytes >= mb -> "%.1f MB".format(bytes / mb)
        bytes >= kb -> "%.0f KB".format(bytes / kb)
        else -> "$bytes B"
    }
}

fun formatSpeed(bps: Double): String {
    val mb = 1024.0 * 1024.0
    val kb = 1024.0
    return when {
        bps >= mb -> "%.2f MB/s".format(bps / mb)
        bps >= kb -> "%.0f KB/s".format(bps / kb)
        else -> ""
    }
}
