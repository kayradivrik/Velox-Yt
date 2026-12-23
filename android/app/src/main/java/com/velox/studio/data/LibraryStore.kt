package com.velox.studio.data

import android.content.Context
import com.velox.studio.core.VeloxLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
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
            recentlyPlayed = _recentlyPlayed.value.take(20)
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
        current.removeAll { it.videoId == track.videoId && it.isVideo == track.isVideo }
        current.add(0, track)
        _tracks.value = current
        saveLibrary()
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

    @Synchronized
    fun removeTrack(trackId: String) {
        val target = _tracks.value.find { it.id == trackId }
        if (target != null) {
            if (target.localMediaPath.isNotBlank()) {
                try {
                    val f = File(target.localMediaPath)
                    if (f.exists() && !f.delete()) {
                        VeloxLog.warn("LibraryStore", "Could not delete file ${f.name}", "DEL_WARN")
                    }
                } catch (t: Throwable) {
                    VeloxLog.warn("LibraryStore", "File delete exception for ${target.title}", "DEL_ERR", t)
                }
            }
            _tracks.value = _tracks.value.filterNot { it.id == trackId }
            _playlists.value = _playlists.value.map { pl ->
                pl.copy(trackIds = pl.trackIds.filterNot { it == trackId })
            }
            saveLibrary()
        }
    }

    @Synchronized
    fun toggleLike(videoId: String) {
        val next = _likedIds.value.toMutableSet()
        if (!next.add(videoId)) {
            next.remove(videoId)
        }
        _likedIds.value = next
        saveLibrary()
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
}
