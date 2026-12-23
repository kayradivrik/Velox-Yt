package com.velox.studio.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

class LibraryStore(private val context: Context) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val libraryFile = File(context.filesDir, "velox_library.json")
    private val settingsFile = File(context.filesDir, "velox_settings.json")
    val clientsCacheFile = File(context.filesDir, "clients_cache.json")
    val coversDir: File = File(context.filesDir, "covers").apply { mkdirs() }
    val offlineAudioDir: File = File(context.filesDir, "offline_audio").apply { mkdirs() }
    val offlineVideoDir: File = File(context.filesDir, "offline_video").apply { mkdirs() }

    private val _tracks = MutableStateFlow<List<LibraryTrack>>(emptyList())
    val tracks: StateFlow<List<LibraryTrack>> = _tracks.asStateFlow()

    private val _likedIds = MutableStateFlow<Set<String>>(emptySet())
    val likedIds: StateFlow<Set<String>> = _likedIds.asStateFlow()

    private val _playlists = MutableStateFlow<List<UserPlaylist>>(emptyList())
    val playlists: StateFlow<List<UserPlaylist>> = _playlists.asStateFlow()

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    init {
        loadAll()
    }

    @Synchronized
    private fun loadAll() {
        runCatching {
            if (libraryFile.exists()) {
                val snap = json.decodeFromString<LibrarySnapshot>(libraryFile.readText())
                // Drop stale tracks whose local file was manually deleted
                val valid = snap.tracks.filter { t ->
                    t.localMediaPath.isBlank() || File(t.localMediaPath).exists()
                }
                _tracks.value = valid
                _likedIds.value = snap.likedVideoIds.toSet()
                _playlists.value = snap.playlists
            }
        }
        runCatching {
            if (settingsFile.exists()) {
                _settings.value = json.decodeFromString<AppSettings>(settingsFile.readText())
            }
        }
    }

    @Synchronized
    private fun saveLibrary() {
        val snap = LibrarySnapshot(
            tracks = _tracks.value,
            likedVideoIds = _likedIds.value.toList(),
            playlists = _playlists.value
        )
        atomicWrite(libraryFile, json.encodeToString(snap))
    }

    @Synchronized
    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        atomicWrite(settingsFile, json.encodeToString(next))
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
    fun removeTrack(trackId: String) {
        val target = _tracks.value.find { it.id == trackId }
        if (target != null) {
            if (target.localMediaPath.isNotBlank()) {
                runCatching { File(target.localMediaPath).delete() }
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

    fun findDownloadedAudio(videoId: String): LibraryTrack? {
        return _tracks.value.firstOrNull {
            it.videoId == videoId && !it.isVideo && it.localMediaPath.isNotBlank() &&
                File(it.localMediaPath).exists()
        }
    }

    private fun atomicWrite(target: File, text: String) {
        runCatching {
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
