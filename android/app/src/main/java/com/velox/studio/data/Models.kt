package com.velox.studio.data

import kotlinx.serialization.Serializable

@Serializable
enum class ThemeId(val displayName: String) {
    OBSIDIAN("Obsidian"),
    CRIMSON("Crimson"),
    CAPTAIN("Kaptan"),
    IRON("Stark"),
    GOTHAM("Gotham"),
    SPIDER("Spider"),
    MIDNIGHT("Midnight"),
    EMERALD("Emerald"),
    AMETHYST("Amethyst"),
    SAKURA("Sakura"),
    AMBER("Amber"),
    CYBER("Matrix"),
    FOREST("Nordic"),
    GRAPHITE("Graphite"),
    ARCTIC("Arctic"),
    ALABASTER("Alabaster")
}

@Serializable
enum class AppIconId(
    val displayNameTr: String,
    val displayNameEn: String,
    val aliasClassName: String
) {
    CLASSIC("Klasik", "Classic", "com.velox.studio.LauncherClassic"),
    CAPTAIN("Kaptan", "Captain", "com.velox.studio.LauncherCaptain"),
    STEALTH("Stealth", "Stealth", "com.velox.studio.LauncherStealth"),
    ROYAL("Altın", "Royal Gold", "com.velox.studio.LauncherRoyal"),
    EMERALD("Zümrüt", "Emerald", "com.velox.studio.LauncherEmerald"),
    SAKURA("Sakura", "Sakura", "com.velox.studio.LauncherSakura")
}

@Serializable
enum class EqPresetId(val displayName: String) {
    FLAT("Flat"),
    BASS_BOOST("Bass Boost"),
    ROCK("Rock"),
    POP("Pop"),
    VOCAL("Vocal"),
    CUSTOM("Custom")
}

@Serializable
enum class AudioMoodPreset(
    val labelTr: String,
    val labelEn: String,
    val speed: Float,
    val pitch: Float
) {
    NORMAL("Normal", "Normal", 1.0f, 1.0f),
    NIGHT("Gece", "Night", 0.92f, 0.95f),
    SLOWED("Slowed", "Slowed", 0.85f, 0.88f),
    NIGHTCORE("Nightcore", "Nightcore", 1.22f, 1.15f)
}

@Serializable
data class AppSettings(
    val theme: ThemeId = ThemeId.OBSIDIAN,
    val appIcon: AppIconId = AppIconId.CLASSIC,
    val language: String = "tr", // "tr" or "en"
    val defaultQuality: String = "1080p", // "1080p", "best", "720p", "audio"
    val preferredAudioOnly: Boolean = true,
    val autoplayRadioEnabled: Boolean = true,
    val crossfadeSeconds: Int = 3, // 0 = Off, 3 / 5 / 8 seconds smooth fade transition
    val autoDownloadLikedOnWifi: Boolean = false,
    val eqEnabled: Boolean = false,
    val eqPreset: EqPresetId = EqPresetId.FLAT,
    val eqBandLevelsMb: List<Int> = listOf(0, 0, 0, 0, 0), // 5-band millibels (-1500..1500)
    val bassBoostStrength: Int = 0, // 0..1000
    val loudnessNormalizationEnabled: Boolean = false,
    val sponsorBlockEnabled: Boolean = false,
    val dynamicCoverAccentEnabled: Boolean = true,
    val animatedPlayerGlowEnabled: Boolean = true,
    val wifiOnlyDownloads: Boolean = false,
    val togetherServerUrl: String = "",
    val togetherAccessKey: String = "",
    val togetherDisplayName: String = "VELOX",
    val myVeloxId: String = "",
    val profileName: String = "",
    val profileBio: String = "",
    val profileStatusBadge: String = "",
    val profileAvatarRingHex: String = "",
    val profileAvatarPath: String = "",
    val profilePinnedTrackId: String = "",
    val profilePinnedTrackTitle: String = "",
    val profilePinnedTrackArtist: String = "",
    val profilePinnedTrackThumb: String = "",
    val profileCompleted: Boolean = false,
    val lastConnectPcIp: String = "",
    val lastConnectPcPort: Int = 48721,
    val lastConnectPcPin: String = "",
    val lastConnectPcName: String = ""
)

@Serializable
data class VeloxFriend(
    val veloxId: String,
    val nickname: String,
    val addedAtEpochMs: Long = System.currentTimeMillis()
)

@Serializable
data class YouTubeClientProfile(
    val clientName: String,
    val clientVersion: String,
    val clientId: String,
    val userAgent: String,
    val deviceMake: String = "",
    val deviceModel: String = "",
    val osName: String = "",
    val osVersion: String = "",
    val androidSdkVersion: Int = 0
)

data class SearchItem(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationText: String,
    val durationSeconds: Long,
    val thumbnailUrl: String,
    val viewCountText: String = ""
) {
    val watchUrl: String get() = "https://www.youtube.com/watch?v=$videoId"
}

data class StreamFormat(
    val itag: Int,
    val url: String,
    val mimeType: String,
    val container: String,
    val videoCodec: String,
    val audioCodec: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrate: Long,
    val contentLength: Long,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val userAgent: String,
    val referer: String = "",
    val isHls: Boolean = false
)

data class QualityOption(
    val label: String,
    val badge: String,
    val container: String,
    val videoCodec: String,
    val audioCodec: String,
    val height: Int,
    val fps: Int,
    val estimatedBytes: Long,
    val videoFormat: StreamFormat?,
    val audioFormat: StreamFormat?,
    val needsMuxing: Boolean
) {
    val isAudioOnly: Boolean get() = videoFormat == null
}

data class ExtractedPlaylist(
    val playlistId: String,
    val title: String,
    val author: String = "",
    val items: List<SearchItem> = emptyList()
)

data class VideoChapter(
    val title: String,
    val startMs: Long
)

data class ExtractedMedia(
    val videoId: String,
    val title: String,
    val author: String,
    val durationSeconds: Long,
    val thumbnailUrl: String,
    val sourceUrl: String,
    val formats: List<StreamFormat>,
    val qualityOptions: List<QualityOption>,
    val bestAudio: StreamFormat?,
    val chapters: List<VideoChapter> = emptyList()
)

@Serializable
data class LibraryTrack(
    val id: String,
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSeconds: Long,
    val thumbnailUrl: String,
    val localCoverPath: String = "",
    val localMediaPath: String = "",
    val mediaStoreUri: String = "",
    val isVideo: Boolean = false,
    val qualityLabel: String = "M4A",
    val fileSizeBytes: Long = 0L,
    val bitrateKbps: Int = 0,
    val isMissing: Boolean = false,
    val isUntagged: Boolean = false,
    val tagError: String = "",
    val addedAtEpochMs: Long = System.currentTimeMillis()
) {
    val isDownloaded: Boolean get() = (localMediaPath.isNotBlank() || mediaStoreUri.isNotBlank()) && !isMissing
}

@Serializable
data class UserPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<String> = emptyList(),
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

@Serializable
data class TrackStatEntry(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String = "",
    val playCount: Int = 0,
    val listenedSeconds: Long = 0L
)

@Serializable
data class ListeningStats(
    val totalPlays: Int = 0,
    val totalListenedSeconds: Long = 0L,
    val trackStats: Map<String, TrackStatEntry> = emptyMap(),
    val artistSeconds: Map<String, Long> = emptyMap(),
    val artistPlays: Map<String, Int> = emptyMap()
)

@Serializable
data class LibrarySnapshot(
    val tracks: List<LibraryTrack> = emptyList(),
    val likedVideoIds: List<String> = emptyList(),
    val playlists: List<UserPlaylist> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val recentlyPlayed: List<LibraryTrack> = emptyList(),
    val friends: List<VeloxFriend> = emptyList(),
    val stats: ListeningStats = ListeningStats()
)

@Serializable
data class VeloxBackupPayload(
    val schemaVersion: Int = 1,
    val exportedAtEpochMs: Long = System.currentTimeMillis(),
    val likedVideoIds: List<String> = emptyList(),
    val playlists: List<UserPlaylist> = emptyList(),
    val tracksMetadata: List<LibraryTrack> = emptyList(),
    val stats: ListeningStats = ListeningStats()
)

@Serializable
data class PlaybackSnapshot(
    val queue: List<LibraryTrack> = emptyList(),
    val currentIndex: Int = -1,
    val positionMs: Long = 0L,
    val volume: Float = 1.0f,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = 0
)

enum class DownloadState {
    QUEUED,
    EXTRACTING,
    DOWNLOADING,
    MUXING,
    VERIFYING,
    COMPLETED,
    SKIPPED_DUPLICATE,
    FAILED,
    CANCELLED
}

data class DownloadJob(
    val id: String,
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String,
    val qualityLabel: String,
    val isAudioOnly: Boolean,
    val state: DownloadState = DownloadState.QUEUED,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBps: Double = 0.0,
    val outputPath: String = "",
    val mediaStoreUri: String = "",
    val isUntagged: Boolean = false,
    val errorMessage: String = ""
)

data class UpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val updateAvailable: Boolean,
    val apkDownloadUrl: String,
    val releaseUrl: String,
    val apkSha256Url: String = ""
)
