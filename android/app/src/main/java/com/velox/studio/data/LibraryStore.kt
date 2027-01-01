package com.velox.studio.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.velox.studio.core.VeloxLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.SecureRandom
import java.util.UUID

/**
 * Separated Indexer & Local Storage module.
 * Single local folder + crash-safe atomic JSON index with `.bak` recovery.
 * Tracks `isMissing` (file moved/deleted/corrupt) and `isUntagged` (tag/cover failed without discarding file).
 */
class LibraryStore(private val baseDir: File) {

    constructor(context: Context) : this(context.filesDir)

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val libraryFile = File(baseDir, "velox_library.json")
    private val settingsFile = File(baseDir, "velox_settings.json")
    private val playbackStateFile = File(baseDir, "velox_player_state.json")
    val clientsCacheFile = File(baseDir, "clients_cache.json")
    val logFile = File(baseDir, "velox_diag.log")
    val coversDir: File = File(baseDir, "covers").apply { mkdirs() }
    val profileDir: File = File(baseDir, "profile").apply { mkdirs() }
    val offlineAudioDir: File = File(baseDir, "offline_audio").apply { mkdirs() }
    val offlineVideoDir: File = File(baseDir, "offline_video").apply { mkdirs() }
    val stagingDir: File = File(baseDir, "staging_part").apply { mkdirs() }

    private val _tracks = MutableStateFlow<List<LibraryTrack>>(emptyList())
    val tracks: StateFlow<List<LibraryTrack>> = _tracks.asStateFlow()

    private val _likedIds = MutableStateFlow<Set<String>>(emptySet())
    val likedIds: StateFlow<Set<String>> = _likedIds.asStateFlow()

    private val _playlists = MutableStateFlow<List<UserPlaylist>>(emptyList())
    val playlists: StateFlow<List<UserPlaylist>> = _playlists.asStateFlow()

    private val _recentSearches = MutableStateFlow<List<String>>(emptyList())
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    private val _recentlyPlayed = MutableStateFlow<List<LibraryTrack>>(emptyList())
    val recentlyPlayed: StateFlow<List<LibraryTrack>> = _recentlyPlayed.asStateFlow()

    private val _friends = MutableStateFlow<List<VeloxFriend>>(emptyList())
    val friends: StateFlow<List<VeloxFriend>> = _friends.asStateFlow()

    private val _stats = MutableStateFlow(ListeningStats())
    val stats: StateFlow<ListeningStats> = _stats.asStateFlow()

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    init {
        baseDir.mkdirs()
        loadAll()
    }

    @Synchronized
    private fun loadAll() {
        val snap = AtomicFiles.readWithBackupRecovery(libraryFile, "LibraryStore") { text ->
            json.decodeFromString<LibrarySnapshot>(text)
        }
        if (snap != null) {
            var missingCount = 0
            val reconciled = snap.tracks.map { t ->
                if (t.localMediaPath.isNotBlank()) {
                    val f = File(t.localMediaPath)
                    val intact = f.exists() && f.length() > 0L
                    if (!intact) missingCount++
                    t.copy(isMissing = !intact)
                } else {
                    t
                }
            }
            _tracks.value = reconciled
            _likedIds.value = snap.likedVideoIds.toSet()
            _playlists.value = snap.playlists
            _recentSearches.value = snap.recentSearches.take(12)
            _recentlyPlayed.value = snap.recentlyPlayed.take(20)
            _friends.value = snap.friends
            _stats.value = snap.stats
            if (missingCount > 0) {
                VeloxLog.warn(
                    "LibraryStore",
                    "Detected $missingCount track(s) with missing or empty local files (marked missing, preserved in index)",
                    "INDEX_MISSING"
                )
            }
        }

        val loadedSettings = AtomicFiles.readWithBackupRecovery(settingsFile, "LibraryStore") { text ->
            json.decodeFromString<AppSettings>(text)
        }
        if (loadedSettings != null) {
            _settings.value = loadedSettings
        }
        // Guarantee every device has a permanent, cryptographically random VLX-XXXXXX friend ID
        if (_settings.value.myVeloxId.isBlank()) {
            val generated = generateVeloxId()
            updateSettings { it.copy(myVeloxId = generated) }
        }
    }

    companion object {
        private val VELOX_ID_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val VELOX_ID_REGEX = Regex("""^VLX-[A-Z0-9]{4,8}$""")

        fun generateVeloxId(): String {
            val rng = SecureRandom()
            val suffix = (1..6).map { VELOX_ID_ALPHABET[rng.nextInt(VELOX_ID_ALPHABET.length)] }.joinToString("")
            return "VLX-$suffix"
        }

        fun normalizeVeloxId(raw: String): String {
            val upper = raw.trim().uppercase().replace(" ", "")
            val withPrefix = if (upper.startsWith("VLX-")) upper else "VLX-$upper"
            return if (VELOX_ID_REGEX.matches(withPrefix)) withPrefix else ""
        }
    }

    @Synchronized
    fun reconcileIndexFiles(): Int {
        var missingCount = 0
        var changed = false
        val updated = _tracks.value.map { t ->
            if (t.localMediaPath.isNotBlank()) {
                val f = File(t.localMediaPath)
                val nowMissing = !(f.exists() && f.length() > 0L)
                if (nowMissing) missingCount++
                if (nowMissing != t.isMissing) {
                    changed = true
                    t.copy(isMissing = nowMissing)
                } else t
            } else {
                t
            }
        }
        if (changed) {
            _tracks.value = updated
            saveLibrary()
        }
        VeloxLog.info("LibraryStore", "Reconciled index: ${updated.size} total, $missingCount missing", "RECONCILE")
        return missingCount
    }

    @Synchronized
    private fun saveLibrary() {
        val snap = LibrarySnapshot(
            tracks = _tracks.value,
            likedVideoIds = _likedIds.value.toList(),
            playlists = _playlists.value,
            recentSearches = _recentSearches.value.take(12),
            recentlyPlayed = _recentlyPlayed.value.take(20),
            friends = _friends.value,
            stats = _stats.value
        )
        try {
            AtomicFiles.writeTextAtomic(libraryFile, json.encodeToString(snap))
        } catch (t: Throwable) {
            VeloxLog.error("LibraryStore", "Failed to save library index", "SAVE_LIB_ERR", t)
        }
    }

    @Synchronized
    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        try {
            AtomicFiles.writeTextAtomic(settingsFile, json.encodeToString(next))
        } catch (t: Throwable) {
            VeloxLog.error("LibraryStore", "Failed to save settings", "SAVE_SET_ERR", t)
        }
    }

    @Synchronized
    fun savePlaybackSnapshot(snapshot: PlaybackSnapshot) {
        try {
            AtomicFiles.writeTextAtomic(playbackStateFile, json.encodeToString(snapshot))
        } catch (t: Throwable) {
            VeloxLog.error("LibraryStore", "Failed to save playback state", "SAVE_PLAY_ERR", t)
        }
    }

    @Synchronized
    fun loadPlaybackSnapshot(): PlaybackSnapshot? {
        return AtomicFiles.readWithBackupRecovery(playbackStateFile, "LibraryStore") { text ->
            json.decodeFromString<PlaybackSnapshot>(text)
        }
    }

    @Synchronized
    fun upsertTrack(track: LibraryTrack) {
        val current = _tracks.value.toMutableList()
        val replacedIds = current
            .filter { it.videoId == track.videoId && it.isVideo == track.isVideo && it.id != track.id }
            .map { it.id }
            .toSet()
        current.removeAll { it.videoId == track.videoId && it.isVideo == track.isVideo }
        current.add(0, track)
        _tracks.value = current

        // Remap any playlist entries pointing to the old track ID (e.g. stream_ / imp_ -> downloaded UUID)
        if (replacedIds.isNotEmpty()) {
            _playlists.value = _playlists.value.map { pl ->
                if (pl.trackIds.any { it in replacedIds }) {
                    pl.copy(trackIds = pl.trackIds.map { if (it in replacedIds) track.id else it }.distinct())
                } else pl
            }
        }
        saveLibrary()
    }

    /**
     * Ensures a streamed track has a lightweight metadata entry in `tracks` when Liked or
     * added to a Playlist (without overwriting an existing offline download!).
     */
    @Synchronized
    fun ensureStreamTrackIndexed(track: LibraryTrack): LibraryTrack {
        val existing = _tracks.value.firstOrNull { it.videoId == track.videoId && it.isVideo == track.isVideo }
        if (existing != null) return existing
        val current = _tracks.value.toMutableList()
        current.add(0, track)
        _tracks.value = current
        saveLibrary()
        return track
    }

    @Synchronized
    fun markTrackMissing(trackId: String, reason: String) {
        var found = false
        _tracks.value = _tracks.value.map { t ->
            if (t.id == trackId || t.videoId == trackId) {
                found = true
                t.copy(isMissing = true)
            } else t
        }
        if (found) {
            VeloxLog.warn("LibraryStore", "Marked track '$trackId' as missing: $reason", "TRACK_MISSING")
            saveLibrary()
        }
    }

    data class DetachedTrackRecord(
        val track: LibraryTrack,
        val originalIndex: Int,
        val playlistIds: List<String>
    )

    /**
     * Soft-deletes a track from index & playlists WITHOUT deleting its physical media file yet,
     * allowing a 5-second Undo window to restore it cleanly with zero re-download!
     */
    @Synchronized
    fun detachTrackForUndo(trackId: String): DetachedTrackRecord? {
        val idx = _tracks.value.indexOfFirst { it.id == trackId }
        if (idx < 0) return null
        val target = _tracks.value[idx]
        val memberPlaylists = _playlists.value.filter { it.trackIds.contains(trackId) }.map { it.id }
        _tracks.value = _tracks.value.filterNot { it.id == trackId }
        _playlists.value = _playlists.value.map { pl ->
            pl.copy(trackIds = pl.trackIds.filterNot { it == trackId })
        }
        saveLibrary()
        return DetachedTrackRecord(target, idx, memberPlaylists)
    }

    /** Restores a soft-deleted track and its exact playlist memberships on Undo. */
    @Synchronized
    fun restoreDetachedTrack(record: DetachedTrackRecord) {
        val current = _tracks.value.toMutableList()
        if (current.none { it.id == record.track.id }) {
            val insertAt = record.originalIndex.coerceIn(0, current.size)
            current.add(insertAt, record.track)
            _tracks.value = current
        }
        if (record.playlistIds.isNotEmpty()) {
            val idSet = record.playlistIds.toSet()
            _playlists.value = _playlists.value.map { pl ->
                if (idSet.contains(pl.id) && !pl.trackIds.contains(record.track.id)) {
                    pl.copy(trackIds = pl.trackIds + record.track.id)
                } else pl
            }
        }
        saveLibrary()
    }

    /** Physically removes the media file after the Undo window expires without restore. */
    fun finalizeDeleteTrackFile(track: LibraryTrack) {
        if (track.localMediaPath.isNotBlank()) {
            try {
                val f = File(track.localMediaPath)
                if (f.exists() && !f.delete()) {
                    VeloxLog.warn("LibraryStore", "Could not delete file ${f.name}", "DEL_WARN")
                }
            } catch (t: Throwable) {
                VeloxLog.warn("LibraryStore", "File delete exception for ${track.title}", "DEL_ERR", t)
            }
        }
    }

    @Synchronized
    fun removeTrack(trackId: String) {
        val record = detachTrackForUndo(trackId) ?: return
        finalizeDeleteTrackFile(record.track)
    }

    @Synchronized
    fun toggleLike(videoId: String): Boolean {
        val next = _likedIds.value.toMutableSet()
        val nowLiked = if (next.add(videoId)) {
            true
        } else {
            next.remove(videoId)
            false
        }
        _likedIds.value = next
        saveLibrary()
        return nowLiked
    }

    @Synchronized
    fun createPlaylist(name: String): UserPlaylist {
        val clean = name.trim().ifBlank { "Playlist" }
        val pl = UserPlaylist(id = UUID.randomUUID().toString(), name = clean)
        _playlists.value = listOf(pl) + _playlists.value
        saveLibrary()
        return pl
    }

    @Synchronized
    fun deletePlaylist(playlistId: String) {
        _playlists.value = _playlists.value.filterNot { it.id == playlistId }
        saveLibrary()
    }

    @Synchronized
    fun addTrackToPlaylist(playlistId: String, trackId: String) {
        _playlists.value = _playlists.value.map { pl ->
            if (pl.id == playlistId && !pl.trackIds.contains(trackId)) {
                pl.copy(trackIds = pl.trackIds + trackId)
            } else {
                pl
            }
        }
        saveLibrary()
    }

    @Synchronized
    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        _playlists.value = _playlists.value.map { pl ->
            if (pl.id == playlistId) {
                pl.copy(trackIds = pl.trackIds.filterNot { it == trackId })
            } else {
                pl
            }
        }
        saveLibrary()
    }

    /**
     * Idempotent index lookup: returns existing intact track for [videoId] and media kind.
     */
    @Synchronized
    fun recordSearchQuery(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        val next = listOf(clean) + _recentSearches.value.filterNot { it.equals(clean, ignoreCase = true) }
        _recentSearches.value = next.take(10)
        saveLibrary()
    }

    @Synchronized
    fun removeSearchQuery(query: String) {
        _recentSearches.value = _recentSearches.value.filterNot { it.equals(query, ignoreCase = true) }
        saveLibrary()
    }

    @Synchronized
    fun recordRecentlyPlayed(track: LibraryTrack) {
        val next = listOf(track) + _recentlyPlayed.value.filterNot { it.videoId == track.videoId }
        _recentlyPlayed.value = next.take(20)
        saveLibrary()
    }

    @Synchronized
    fun recordPlayStart(track: LibraryTrack) {
        if (track.videoId.isBlank()) return
        val cur = _stats.value
        val prev = cur.trackStats[track.videoId]
        val updatedEntry = TrackStatEntry(
            videoId = track.videoId,
            title = track.title,
            artist = track.artist,
            thumbnailUrl = track.thumbnailUrl,
            playCount = (prev?.playCount ?: 0) + 1,
            listenedSeconds = prev?.listenedSeconds ?: 0L
        )
        val cleanArtist = track.artist.replace(" - Topic", "", ignoreCase = true).trim().ifBlank { "YouTube" }
        val nextTrackStats = cur.trackStats.toMutableMap().apply { put(track.videoId, updatedEntry) }
        val nextArtistPlays = cur.artistPlays.toMutableMap().apply {
            put(cleanArtist, (get(cleanArtist) ?: 0) + 1)
        }
        _stats.value = cur.copy(
            totalPlays = cur.totalPlays + 1,
            trackStats = nextTrackStats,
            artistPlays = nextArtistPlays
        )
        saveLibrary()
    }

    @Synchronized
    fun addListenedSeconds(track: LibraryTrack, deltaSeconds: Long) {
        if (deltaSeconds <= 0L || track.videoId.isBlank()) return
        val cur = _stats.value
        val prev = cur.trackStats[track.videoId]
        val updatedEntry = TrackStatEntry(
            videoId = track.videoId,
            title = track.title,
            artist = track.artist,
            thumbnailUrl = track.thumbnailUrl,
            playCount = prev?.playCount ?: 1,
            listenedSeconds = (prev?.listenedSeconds ?: 0L) + deltaSeconds
        )
        val cleanArtist = track.artist.replace(" - Topic", "", ignoreCase = true).trim().ifBlank { "YouTube" }
        val nextTrackStats = cur.trackStats.toMutableMap().apply { put(track.videoId, updatedEntry) }
        val nextArtistSec = cur.artistSeconds.toMutableMap().apply {
            put(cleanArtist, (get(cleanArtist) ?: 0L) + deltaSeconds)
        }
        _stats.value = cur.copy(
            totalListenedSeconds = cur.totalListenedSeconds + deltaSeconds,
            trackStats = nextTrackStats,
            artistSeconds = nextArtistSec
        )
        saveLibrary()
    }

    @Synchronized
    fun exportBackupJson(): String {
        val payload = VeloxBackupPayload(
            schemaVersion = 1,
            exportedAtEpochMs = System.currentTimeMillis(),
            likedVideoIds = _likedIds.value.toList(),
            playlists = _playlists.value,
            tracksMetadata = _tracks.value,
            stats = _stats.value
        )
        return json.encodeToString(payload)
    }

    data class BackupImportSummary(
        val addedLikes: Int,
        val addedPlaylists: Int,
        val mergedStatsPlays: Int
    )

    @Synchronized
    fun importBackupJson(rawJson: String): Result<BackupImportSummary> {
        return try {
            // OOM safety guard: refuse absurdly huge accidental files (> 10 MB)
            if (rawJson.length > 10 * 1024 * 1024) {
                return Result.failure(IllegalArgumentException("Backup file too large (> 10 MB)"))
            }
            val payload = json.decodeFromString<VeloxBackupPayload>(rawJson)
            if (payload.schemaVersion <= 0) {
                return Result.failure(IllegalArgumentException("Unsupported backup schema"))
            }

            // Accident prevention: save automatic safety snapshot before merging external data
            runCatching {
                val safetyFile = File(baseDir, "velox_pre_import_safety.json")
                AtomicFiles.writeTextAtomic(safetyFile, exportBackupJson())
            }

            // 1. Idempotent merge of Liked IDs
            val curLikes = _likedIds.value
            val mergedLikes = curLikes + payload.likedVideoIds.filter { it.isNotBlank() }
            val addedLikes = mergedLikes.size - curLikes.size
            _likedIds.value = mergedLikes

            // 1b. Merge tracksMetadata from backup (never overwriting existing downloaded local files!)
            val idRemap = mutableMapOf<String, String>()
            if (payload.tracksMetadata.isNotEmpty()) {
                val existingTracks = _tracks.value.toMutableList()
                val existingByKey = existingTracks.associateBy { "${it.videoId}:${it.isVideo}" }.toMutableMap()
                val usedTrackIds = existingTracks.map { it.id }.toMutableSet()
                for (inTrack in payload.tracksMetadata) {
                    val key = "${inTrack.videoId}:${inTrack.isVideo}"
                    val cur = existingByKey[key]
                    if (cur != null) {
                        if (inTrack.id != cur.id) idRemap[inTrack.id] = cur.id
                    } else {
                        val safeId = if (usedTrackIds.add(inTrack.id)) {
                            inTrack.id
                        } else {
                            UUID.randomUUID().toString().also { newId ->
                                idRemap[inTrack.id] = newId
                                usedTrackIds.add(newId)
                            }
                        }
                        val sanitized = inTrack.copy(id = safeId, localMediaPath = "", localCoverPath = "", isMissing = false)
                        existingTracks.add(sanitized)
                        existingByKey[key] = sanitized
                    }
                }
                _tracks.value = existingTracks
                if (idRemap.isNotEmpty()) {
                    _playlists.value = _playlists.value.map { pl ->
                        pl.copy(trackIds = pl.trackIds.map { idRemap[it] ?: it }.distinct())
                    }
                }
            }

            // 2. Idempotent merge of Playlists by name (remapping incoming trackIds and preventing duplicate playlist IDs!)
            val existingByName = _playlists.value.associateBy { it.name.lowercase() }.toMutableMap()
            val usedPlaylistIds = _playlists.value.map { it.id }.toMutableSet()
            var addedPlaylists = 0
            for (inPl in payload.playlists) {
                val key = inPl.name.trim().lowercase()
                if (key.isBlank()) continue
                val remappedTrackIds = inPl.trackIds.map { idRemap[it] ?: it }.distinct()
                val existing = existingByName[key]
                if (existing == null) {
                    val safePlId = if (usedPlaylistIds.add(inPl.id)) inPl.id else UUID.randomUUID().toString().also { usedPlaylistIds.add(it) }
                    existingByName[key] = inPl.copy(id = safePlId, trackIds = remappedTrackIds)
                    addedPlaylists++
                } else {
                    existingByName[key] = existing.copy(
                        trackIds = (existing.trackIds + remappedTrackIds).distinct()
                    )
                }
            }
            _playlists.value = existingByName.values.toList()

            // 3. Merge Listening Stats (keep higher counts per track/artist so re-import is idempotent)
            val curStats = _stats.value
            val mergedTrackStats = curStats.trackStats.toMutableMap()
            for ((vid, incoming) in payload.stats.trackStats) {
                val prev = mergedTrackStats[vid]
                if (prev == null) {
                    mergedTrackStats[vid] = incoming
                } else {
                    mergedTrackStats[vid] = prev.copy(
                        playCount = maxOf(prev.playCount, incoming.playCount),
                        listenedSeconds = maxOf(prev.listenedSeconds, incoming.listenedSeconds)
                    )
                }
            }
            val mergedArtistSec = curStats.artistSeconds.toMutableMap()
            for ((artist, sec) in payload.stats.artistSeconds) {
                mergedArtistSec[artist] = maxOf(mergedArtistSec[artist] ?: 0L, sec)
            }
            val mergedArtistPlays = curStats.artistPlays.toMutableMap()
            for ((artist, cnt) in payload.stats.artistPlays) {
                mergedArtistPlays[artist] = maxOf(mergedArtistPlays[artist] ?: 0, cnt)
            }
            val mergedStats = ListeningStats(
                totalPlays = maxOf(curStats.totalPlays, payload.stats.totalPlays),
                totalListenedSeconds = maxOf(curStats.totalListenedSeconds, payload.stats.totalListenedSeconds),
                trackStats = mergedTrackStats,
                artistSeconds = mergedArtistSec,
                artistPlays = mergedArtistPlays
            )
            _stats.value = mergedStats

            saveLibrary()
            VeloxLog.info(
                "LibraryStore",
                "Imported backup: +$addedLikes likes, +$addedPlaylists playlists",
                "BACKUP_IMPORT"
            )
            Result.success(BackupImportSummary(addedLikes, addedPlaylists, mergedStats.totalPlays))
        } catch (t: Throwable) {
            VeloxLog.error("LibraryStore", "Backup import failed (current library untouched)", "BACKUP_ERR", t)
            Result.failure(t)
        }
    }

    @Synchronized
    fun addFriend(rawVeloxId: String, nickname: String): Result<VeloxFriend> {
        val cleanId = normalizeVeloxId(rawVeloxId)
        if (cleanId.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid friend code (e.g. VLX-7K9M2Q)"))
        }
        if (cleanId.equals(_settings.value.myVeloxId, ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Cannot add your own code"))
        }
        val cleanNick = nickname.trim().take(24).ifBlank { cleanId }
        val existing = _friends.value.filterNot { it.veloxId.equals(cleanId, ignoreCase = true) }
        val added = VeloxFriend(veloxId = cleanId, nickname = cleanNick)
        _friends.value = listOf(added) + existing
        saveLibrary()
        return Result.success(added)
    }

    @Synchronized
    fun removeFriend(veloxId: String) {
        _friends.value = _friends.value.filterNot { it.veloxId.equals(veloxId, ignoreCase = true) }
        saveLibrary()
    }

    @Synchronized
    fun updateProfile(
        name: String,
        bio: String,
        statusBadge: String = _settings.value.profileStatusBadge,
        avatarRingHex: String = _settings.value.profileAvatarRingHex,
        markCompleted: Boolean = true
    ) {
        val cleanName = name.trim().replace(Regex("\\s+"), " ").take(28)
        val cleanBio = bio.trim().replace(Regex("\\s+"), " ").take(48)
        val cleanBadge = statusBadge.trim().take(28)
        val cleanRing = avatarRingHex.trim().uppercase().takeIf { Regex("^#[0-9A-F]{6}$").matches(it) }.orEmpty()
        updateSettings { cur ->
            val syncDisplay = if (cleanName.isNotBlank() && (cur.togetherDisplayName.isBlank() || cur.togetherDisplayName == "VELOX" || cur.togetherDisplayName == cur.profileName)) {
                cleanName.take(24)
            } else {
                cur.togetherDisplayName
            }
            cur.copy(
                profileName = cleanName,
                profileBio = cleanBio,
                profileStatusBadge = cleanBadge,
                profileAvatarRingHex = cleanRing,
                profileCompleted = cur.profileCompleted || markCompleted,
                togetherDisplayName = syncDisplay
            )
        }
    }

    @Synchronized
    fun skipProfileSetup() {
        updateSettings { it.copy(profileCompleted = true) }
    }

    @Synchronized
    fun setPinnedTrack(videoId: String, title: String, artist: String, thumbnailUrl: String) {
        updateSettings { cur ->
            cur.copy(
                profilePinnedTrackId = videoId.trim().take(64),
                profilePinnedTrackTitle = title.trim().take(140),
                profilePinnedTrackArtist = artist.trim().take(100),
                profilePinnedTrackThumb = thumbnailUrl.trim().take(260)
            )
        }
    }

    @Synchronized
    fun clearPinnedTrack() {
        setPinnedTrack("", "", "", "")
    }

    @Synchronized
    fun clearProfileAvatar() {
        val prev = _settings.value.profileAvatarPath
        if (prev.isNotBlank()) {
            runCatching { File(prev).delete() }
        }
        updateSettings { it.copy(profileAvatarPath = "") }
    }

    /**
     * Imports a user-selected image URI into local app-private storage as a
     * center-cropped 512x512 JPEG (100% local, survives reboot, supports HEIC/WebP/EXIF).
     * Uses ImageDecoder on Android 9+ (single-pass, handles Samsung OneUI Photo Picker & EXIF rotation)
     * and single-read ByteArray fallback on Android 8.
     */
    fun saveProfileAvatarFromUri(context: Context, uri: Uri): Result<String> {
        return try {
            // Preserve animated GIFs directly so Discord-Nitro-style animated PPs work!
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty().lowercase()
            if (mime == "image/gif" || uri.toString().lowercase().endsWith(".gif")) {
                val rawGif = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return Result.failure(IllegalStateException("Cannot read GIF"))
                if (rawGif.size in 64..(4 * 1024 * 1024)) {
                    profileDir.mkdirs()
                    val target = File(profileDir, "avatar_${System.currentTimeMillis()}.gif")
                    val part = File(profileDir, "${target.name}.part")
                    part.outputStream().use { fos ->
                        fos.write(rawGif)
                        fos.flush()
                        fos.fd.sync()
                    }
                    AtomicFiles.promoteFileAtomic(part, target)
                    profileDir.listFiles()?.forEach { f ->
                        if (f.name.startsWith("avatar_") && f.absolutePath != target.absolutePath) {
                            runCatching { f.delete() }
                        }
                    }
                    updateSettings { it.copy(profileAvatarPath = target.absolutePath) }
                    VeloxLog.info("Profile", "Saved animated GIF avatar (${target.length() / 1024} KB)", "PROFILE_AVATAR_GIF")
                    return Result.success(target.absolutePath)
                }
            }

            val decoded: Bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val maxDim = maxOf(w, h)
                    if (maxDim > 1024) {
                        val scale = 1024f / maxDim.toFloat()
                        decoder.setTargetSize(
                            (w * scale).toInt().coerceAtLeast(1),
                            (h * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            } else {
                // Single-pass stream read so one-shot ContentResolver pipes never fail on reopen
                val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return Result.failure(IllegalStateException("Cannot open selected image"))
                if (rawBytes.isEmpty()) {
                    return Result.failure(IllegalArgumentException("Empty image file"))
                }
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
                val srcW = boundsOpts.outWidth
                val srcH = boundsOpts.outHeight
                if (srcW <= 0 || srcH <= 0) {
                    return Result.failure(IllegalArgumentException("Unsupported image format"))
                }
                var sampleSize = 1
                while ((srcW / sampleSize) > 1024 && (srcH / sampleSize) > 1024) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                    ?: return Result.failure(IllegalStateException("Failed to decode image"))
            }

            // Center-crop square and scale to 512x512
            val side = minOf(decoded.width, decoded.height).coerceAtLeast(1)
            val cropX = ((decoded.width - side) / 2).coerceAtLeast(0)
            val cropY = ((decoded.height - side) / 2).coerceAtLeast(0)
            val cropped = Bitmap.createBitmap(decoded, cropX, cropY, side, side)
            if (cropped !== decoded) decoded.recycle()
            val scaled = if (side != 512) {
                Bitmap.createScaledBitmap(cropped, 512, 512, true).also {
                    if (it !== cropped) cropped.recycle()
                }
            } else {
                cropped
            }

            profileDir.mkdirs()
            val target = File(profileDir, "avatar_${System.currentTimeMillis()}.jpg")
            val part = File(profileDir, "${target.name}.part")
            part.outputStream().use { fos ->
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, 88, fos)) {
                    error("JPEG compression failed")
                }
                fos.flush()
                fos.fd.sync()
            }
            scaled.recycle()

            AtomicFiles.promoteFileAtomic(part, target)

            // Remove old avatar files so storage stays clean
            profileDir.listFiles()?.forEach { f ->
                if (f.name.startsWith("avatar_") && f.absolutePath != target.absolutePath) {
                    runCatching { f.delete() }
                }
            }

            updateSettings { it.copy(profileAvatarPath = target.absolutePath) }
            VeloxLog.info("Profile", "Saved local avatar (${target.length() / 1024} KB)", "PROFILE_AVATAR")
            Result.success(target.absolutePath)
        } catch (t: Throwable) {
            VeloxLog.error("Profile", "Failed saving local avatar", "PROFILE_AVATAR_ERR", t)
            Result.failure(t)
        }
    }

    @Volatile
    private var cachedMiniAvatarKey: String = ""
    @Volatile
    private var cachedMiniAvatarB64: String = ""

    /**
     * Produces a compact 128x128 JPEG Base64 string (~6-12 KB) of the user's local profile photo
     * for ephemeral live sharing in Together rooms, chat bubbles, and Active Friends (zero DB/disk on server).
     */
    fun loadMiniAvatarBase64(): String {
        val path = _settings.value.profileAvatarPath
        if (path.isBlank()) {
            cachedMiniAvatarKey = ""
            cachedMiniAvatarB64 = ""
            return ""
        }
        val f = File(path)
        if (!f.exists() || f.length() <= 0L) return ""
        val key = "${f.absolutePath}:${f.lastModified()}"
        if (key == cachedMiniAvatarKey && cachedMiniAvatarB64.isNotBlank()) {
            return cachedMiniAvatarB64
        }
        return runCatching {
            // If avatar is an animated GIF <= 160 KB, share the raw animated GIF bytes directly!
            if (f.name.endsWith(".gif", ignoreCase = true) && f.length() <= 160L * 1024L) {
                val encodedGif = android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)
                if (encodedGif.length <= 218_000) {
                    cachedMiniAvatarKey = key
                    cachedMiniAvatarB64 = encodedGif
                    return encodedGif
                }
            }
            val src = BitmapFactory.decodeFile(f.absolutePath) ?: return ""
            val mini = Bitmap.createScaledBitmap(src, 128, 128, true)
            if (mini !== src) src.recycle()
            var quality = 74
            var b64 = ""
            while (quality >= 42) {
                val baos = java.io.ByteArrayOutputStream()
                mini.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                val encoded = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
                if (encoded.length <= 17_500) {
                    b64 = encoded
                    break
                }
                quality -= 12
            }
            mini.recycle()
            cachedMiniAvatarKey = key
            cachedMiniAvatarB64 = b64
            b64
        }.getOrDefault("")
    }

    fun findExistingTrack(videoId: String, isVideo: Boolean): LibraryTrack? {
        return _tracks.value.firstOrNull { t ->
            t.videoId == videoId && t.isVideo == isVideo && !t.isMissing &&
                t.localMediaPath.isNotBlank() &&
                File(t.localMediaPath).let { it.exists() && it.length() > 0L }
        }
    }

    fun findDownloadedAudio(videoId: String): LibraryTrack? = findExistingTrack(videoId, isVideo = false)

    fun untaggedTracks(): List<LibraryTrack> = _tracks.value.filter { it.isUntagged }

    fun missingTracks(): List<LibraryTrack> = _tracks.value.filter { it.isMissing }

    data class StorageSummary(
        val musicBytes: Long = 0L,
        val videoBytes: Long = 0L,
        val cacheBytes: Long = 0L,
        val musicCount: Int = 0,
        val videoCount: Int = 0
    ) {
        val totalBytes: Long get() = musicBytes + videoBytes + cacheBytes
    }

    /**
     * Computes exact on-device storage breakdown without blocking UI.
     */
    fun computeStorageSummary(extraCacheDirs: List<File> = emptyList()): StorageSummary {
        val musicFiles = offlineAudioDir.listFiles()?.filter { it.isFile }.orEmpty()
        val videoFiles = offlineVideoDir.listFiles()?.filter { it.isFile }.orEmpty()
        val musicBytes = musicFiles.sumOf { it.length() }
        val videoBytes = videoFiles.sumOf { it.length() }

        val lyricsDir = File(baseDir, "lyrics")
        val legacyLyricsDir = File(baseDir, "lyrics_cache")
        var cacheBytes = dirSizeBytes(stagingDir) + dirSizeBytes(lyricsDir) +
            dirSizeBytes(legacyLyricsDir) + dirSizeBytes(coversDir)
        for (extra in extraCacheDirs) {
            cacheBytes += dirSizeBytes(extra)
        }

        return StorageSummary(
            musicBytes = musicBytes,
            videoBytes = videoBytes,
            cacheBytes = cacheBytes,
            musicCount = musicFiles.size,
            videoCount = videoFiles.size
        )
    }

    /**
     * Safely clears ONLY non-essential caches:
     * - Leftover `.part` staging files
     * - Lyrics text cache (automatically re-fetched on demand)
     * - Orphaned cover images not linked to any track in the library
     * - App cacheDir (Coil image cache & old installer APKs)
     * NEVER deletes downloaded songs, videos, profile avatar, playlists, or settings.
     */
    fun clearNonMediaCaches(extraCacheDirs: List<File> = emptyList()): Long {
        var freed = 0L

        // 1. Leftover staging .part files
        stagingDir.listFiles()?.forEach { f ->
            if (f.isFile) {
                val len = f.length()
                if (runCatching { f.delete() }.getOrDefault(false)) freed += len
            }
        }

        // 2. Lyrics disk cache (both active `lyrics/` and legacy `lyrics_cache/`)
        listOf(File(baseDir, "lyrics"), File(baseDir, "lyrics_cache")).forEach { ldir ->
            ldir.listFiles()?.forEach { f ->
                if (f.isFile) {
                    val len = f.length()
                    if (runCatching { f.delete() }.getOrDefault(false)) freed += len
                }
            }
        }

        // 3. Orphaned covers (keep every cover currently used by any library track)
        val activeCoverPaths = _tracks.value.mapNotNull { it.localCoverPath.takeIf { p -> p.isNotBlank() } }.toSet()
        coversDir.listFiles()?.forEach { f ->
            if (f.isFile && !activeCoverPaths.contains(f.absolutePath)) {
                val len = f.length()
                if (runCatching { f.delete() }.getOrDefault(false)) freed += len
            }
        }

        // 4. Extra cache directories (e.g., Android context.cacheDir: Coil cache + old downloaded APK)
        for (extra in extraCacheDirs) {
            freed += deleteDirContents(extra)
        }

        VeloxLog.info("Storage", "Cleared ${freed / 1024} KB of non-media cache", "CACHE_CLEAR")
        return freed
    }

    private fun dirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }

    private fun deleteDirContents(dir: File): Long {
        if (!dir.exists() || !dir.isDirectory) return 0L
        var freed = 0L
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                freed += deleteDirContents(child)
                runCatching { child.delete() }
            } else if (child.isFile) {
                val len = child.length()
                if (runCatching { child.delete() }.getOrDefault(false)) freed += len
            }
        }
        return freed
    }
}
