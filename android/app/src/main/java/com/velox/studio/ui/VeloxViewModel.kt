package com.velox.studio.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.velox.studio.BuildConfig
import com.velox.studio.VeloxApp
import com.velox.studio.core.VeloxLog
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.ExtractedMedia
import com.velox.studio.data.ExtractedPlaylist
import com.velox.studio.data.LibraryTrack
import com.velox.studio.data.QualityOption
import com.velox.studio.data.SearchItem
import com.velox.studio.data.ThemeId
import com.velox.studio.data.UpdateInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class InspectorState(
    val visible: Boolean = false,
    val loading: Boolean = false,
    val error: String = "",
    val media: ExtractedMedia? = null
)

data class PlaylistInspectorState(
    val visible: Boolean = false,
    val loading: Boolean = false,
    val error: String = "",
    val playlist: ExtractedPlaylist? = null
)

data class MoodPreset(
    val id: String,
    val labelTr: String,
    val labelEn: String,
    val queryTr: String,
    val queryEn: String
)

class VeloxViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as VeloxApp
    val libraryStore = app.libraryStore
    val downloadEngine = app.downloadEngine
    val playerController = app.playerController
    val youtubeEngine = app.youtubeEngine

    companion object {
        val MOOD_PRESETS = listOf(
            MoodPreset("for_you", "Sana Özel", "For You", "", ""),
            MoodPreset("tr_hits", "Türkçe Hit", "Top Hits", "Türkçe pop hit şarkılar 2025", "Top pop hits songs 2025"),
            MoodPreset("rap", "Rap & Hip-Hop", "Hip-Hop", "Türkçe rap en iyi şarkılar", "Best hip hop rap songs"),
            MoodPreset("chill", "Chill & Lo-Fi", "Chill & Lo-Fi", "chill lofi beats relaxing music", "chill lofi hip hop beats"),
            MoodPreset("workout", "Spor & Enerji", "Workout", "gym workout phonk motivation music", "workout gym energy music"),
            MoodPreset("rock", "Rock", "Rock", "Anadolu rock alternatif türkçe rock", "classic modern rock hits"),
            MoodPreset("phonk", "Phonk", "Phonk", "drift phonk brazilian phonk mix", "drift phonk best tracks"),
            MoodPreset("acoustic", "Akustik", "Acoustic", "türkçe akustik şarkılar", "acoustic indie chill songs"),
            MoodPreset("nostalgia", "90'lar & 2000'ler", "90s & 2000s", "90lar 2000ler türkçe pop efsaneler", "90s 2000s greatest hits")
        )
    }

    private val _splashFinished = MutableStateFlow(false)
    val splashFinished: StateFlow<Boolean> = _splashFinished.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchSuggestions = MutableStateFlow<List<String>>(emptyList())
    val searchSuggestions: StateFlow<List<String>> = _searchSuggestions.asStateFlow()

    private val _searchResults = MutableStateFlow<List<SearchItem>>(emptyList())
    val searchResults: StateFlow<List<SearchItem>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _searchError = MutableStateFlow("")
    val searchError: StateFlow<String> = _searchError.asStateFlow()

    private var suggestJob: Job? = null

    // Discover / Home Recommendations Feed
    private val _selectedMoodId = MutableStateFlow("for_you")
    val selectedMoodId: StateFlow<String> = _selectedMoodId.asStateFlow()

    private val _discoverTracks = MutableStateFlow<List<SearchItem>>(emptyList())
    val discoverTracks: StateFlow<List<SearchItem>> = _discoverTracks.asStateFlow()

    private val _isLoadingDiscover = MutableStateFlow(false)
    val isLoadingDiscover: StateFlow<Boolean> = _isLoadingDiscover.asStateFlow()

    private val _discoverSubtitle = MutableStateFlow("")
    val discoverSubtitle: StateFlow<String> = _discoverSubtitle.asStateFlow()

    private val _discoverError = MutableStateFlow("")
    val discoverError: StateFlow<String> = _discoverError.asStateFlow()

    private val _inspector = MutableStateFlow(InspectorState())
    val inspector: StateFlow<InspectorState> = _inspector.asStateFlow()

    private val _playlistInspector = MutableStateFlow(PlaylistInspectorState())
    val playlistInspector: StateFlow<PlaylistInspectorState> = _playlistInspector.asStateFlow()

    private val _statusBanner = MutableStateFlow("")
    val statusBanner: StateFlow<String> = _statusBanner.asStateFlow()

    private val _updateInfo = MutableStateFlow<UpdateInfo?>(null)
    val updateInfo: StateFlow<UpdateInfo?> = _updateInfo.asStateFlow()

    private val _engineStatusMsg = MutableStateFlow("")
    val engineStatusMsg: StateFlow<String> = _engineStatusMsg.asStateFlow()

    init {
        loadDiscoverFeed("for_you")
    }

    fun markSplashFinished() {
        _splashFinished.value = true
    }

    fun updateSearchQuery(q: String) {
        _searchQuery.value = q
        suggestJob?.cancel()
        if (q.isBlank()) {
            _searchResults.value = emptyList()
            _searchSuggestions.value = emptyList()
            _searchError.value = ""
            return
        }
        if (q.trim().startsWith("http", ignoreCase = true)) {
            _searchSuggestions.value = emptyList()
            return
        }
        suggestJob = viewModelScope.launch {
            delay(180L)
            val list = youtubeEngine.fetchSearchSuggestions(q)
            if (_searchQuery.value == q && _searchResults.value.isEmpty()) {
                _searchSuggestions.value = list
            }
        }
    }

    fun selectMood(moodId: String) {
        _selectedMoodId.value = moodId
        loadDiscoverFeed(moodId)
    }

    fun refreshDiscover() {
        loadDiscoverFeed(_selectedMoodId.value)
    }

    private fun loadDiscoverFeed(moodId: String) {
        val lang = libraryStore.settings.value.language
        _isLoadingDiscover.value = true
        _discoverError.value = ""
        viewModelScope.launch {
            if (moodId == "for_you") {
                val recent = libraryStore.recentlyPlayed.value.firstOrNull { it.videoId.length == 11 }
                val likedId = libraryStore.likedIds.value.firstOrNull { it.length == 11 }
                val libTrack = libraryStore.tracks.value.firstOrNull { !it.isVideo && it.videoId.length == 11 }
                val seedTrack = recent ?: libTrack
                val seedVid = seedTrack?.videoId ?: likedId

                if (!seedVid.isNullOrBlank()) {
                    val res = youtubeEngine.fetchRelatedTracks(seedVid, fallbackArtist = seedTrack?.artist.orEmpty())
                    val items = res.getOrDefault(emptyList())
                    if (items.isNotEmpty()) {
                        _discoverTracks.value = items
                        _discoverSubtitle.value = seedTrack?.title ?: ""
                        _isLoadingDiscover.value = false
                        return@launch
                    }
                }
                val fallbackQuery = if (lang == "en") "Top pop hits songs 2025" else "Türkçe hit şarkılar 2025"
                val res = youtubeEngine.search(fallbackQuery, lang = lang)
                res.onSuccess { items ->
                    _discoverTracks.value = items
                    _discoverSubtitle.value = ""
                    if (items.isEmpty()) _discoverError.value = "No recommendations loaded"
                }.onFailure { err ->
                    _discoverError.value = err.message ?: "Offline"
                }
                _isLoadingDiscover.value = false
            } else {
                val preset = MOOD_PRESETS.firstOrNull { it.id == moodId } ?: MOOD_PRESETS[1]
                val q = if (lang == "en") preset.queryEn else preset.queryTr
                val res = youtubeEngine.search(q, lang = lang)
                res.onSuccess { items ->
                    _discoverTracks.value = items
                    _discoverSubtitle.value = ""
                    if (items.isEmpty()) _discoverError.value = "No songs found"
                }.onFailure { err ->
                    _discoverError.value = err.message ?: "Offline"
                }
                _isLoadingDiscover.value = false
            }
        }
    }

    fun submitSearch(rawInput: String = _searchQuery.value) {
        val text = rawInput.trim()
        if (text.isBlank()) {
            _searchResults.value = emptyList()
            _searchError.value = ""
            return
        }

        // Check for YouTube Playlist link first (e.g. youtube.com/playlist?list=... or watch?v=...&list=PL...)
        val maybeUrl = YouTubeEngine.extractFirstUrl(text) ?: text
        val listId = YouTubeEngine.extractPlaylistId(maybeUrl)
        val vidId = YouTubeEngine.extractVideoId(maybeUrl)

        if (listId != null && (vidId == null || listId.startsWith("PL") || listId.startsWith("OL"))) {
            inspectPlaylist(maybeUrl)
            return
        }
        if (vidId != null && (maybeUrl.startsWith("http", ignoreCase = true) || text.length == 11)) {
            inspectUrl(maybeUrl)
            return
        }

        libraryStore.recordSearchQuery(text)
        _searchSuggestions.value = emptyList()
        _isSearching.value = true
        _searchError.value = ""
        val lang = libraryStore.settings.value.language
        viewModelScope.launch {
            val res = youtubeEngine.search(text, lang = lang)
            _isSearching.value = false
            res.onSuccess { items ->
                _searchResults.value = items
                if (items.isEmpty()) _searchError.value = "No results found"
            }.onFailure { err ->
                VeloxLog.error("Search", "Search failed for '$text'", "SEARCH_ERR", err)
                _searchError.value = err.message ?: "Search failed"
            }
        }
    }

    fun inspectUrl(urlOrId: String) {
        // If user shared a pure playlist link from YouTube app, open Playlist Import Sheet!
        val listId = YouTubeEngine.extractPlaylistId(urlOrId)
        val vidId = YouTubeEngine.extractVideoId(urlOrId)
        if (listId != null && vidId == null) {
            inspectPlaylist(urlOrId)
            return
        }
        _inspector.value = InspectorState(visible = true, loading = true)
        viewModelScope.launch {
            val res = youtubeEngine.extract(urlOrId)
            res.onSuccess { media ->
                _inspector.value = InspectorState(visible = true, loading = false, media = media)
            }.onFailure { err ->
                _inspector.value = InspectorState(
                    visible = true,
                    loading = false,
                    error = err.message ?: "Extraction failed"
                )
            }
        }
    }

    fun inspectPlaylist(urlOrListId: String) {
        _playlistInspector.value = PlaylistInspectorState(visible = true, loading = true)
        viewModelScope.launch {
            val res = youtubeEngine.extractPlaylist(urlOrListId)
            res.onSuccess { pl ->
                _playlistInspector.value = PlaylistInspectorState(visible = true, loading = false, playlist = pl)
            }.onFailure { err ->
                _playlistInspector.value = PlaylistInspectorState(
                    visible = true,
                    loading = false,
                    error = err.message ?: "Playlist extraction failed"
                )
            }
        }
    }

    fun dismissInspector() {
        _inspector.value = InspectorState(visible = false)
    }

    fun dismissPlaylistInspector() {
        _playlistInspector.value = PlaylistInspectorState(visible = false)
    }

    fun startOptionDownload(media: ExtractedMedia, option: QualityOption) {
        downloadEngine.enqueueOption(media, option)
        dismissInspector()
        showBanner("${media.title} (${option.label})")
    }

    fun quickDownloadAudio(item: SearchItem) {
        downloadEngine.enqueueQuickAudio(
            videoId = item.videoId,
            title = item.title,
            artist = item.artist,
            thumbnailUrl = item.thumbnailUrl
        )
        showBanner("M4A -> ${item.title}")
    }

    fun downloadBatchAudio(items: List<SearchItem>, label: String = "") {
        if (items.isEmpty()) return
        items.forEach { item ->
            downloadEngine.enqueueQuickAudio(
                videoId = item.videoId,
                title = item.title,
                artist = item.artist,
                thumbnailUrl = item.thumbnailUrl
            )
        }
        val tag = if (label.isNotBlank()) "$label (${items.size})" else "${items.size} tracks"
        showBanner("Batch M4A -> $tag")
    }

    fun quickDownloadTrack(track: LibraryTrack) {
        downloadEngine.enqueueQuickAudio(
            videoId = track.videoId,
            title = track.title,
            artist = track.artist,
            thumbnailUrl = track.thumbnailUrl
        )
        showBanner("M4A -> ${track.title}")
    }

    fun playSearchItem(item: SearchItem, allResults: List<SearchItem>) {
        val queue = allResults.map { it.toStreamTrack() }
        val selected = item.toStreamTrack()
        playerController.playSingleTrack(selected, queue)
    }

    fun playNextSearchItem(item: SearchItem) {
        playerController.playNext(item.toStreamTrack())
        showBanner("Play Next: ${item.title}")
    }

    fun addToQueueSearchItem(item: SearchItem) {
        playerController.addToQueue(item.toStreamTrack())
        showBanner("+ Queue: ${item.title}")
    }

    fun playLibraryTrack(track: LibraryTrack, queue: List<LibraryTrack>) {
        playerController.playSingleTrack(track, queue)
    }

    fun setTheme(theme: ThemeId) {
        libraryStore.updateSettings { it.copy(theme = theme) }
    }

    fun setLanguage(lang: String) {
        libraryStore.updateSettings { it.copy(language = lang) }
        loadDiscoverFeed(_selectedMoodId.value)
    }

    fun setAutoplayRadio(enabled: Boolean) {
        libraryStore.updateSettings { it.copy(autoplayRadioEnabled = enabled) }
    }

    fun refreshRemoteProfiles() {
        _engineStatusMsg.value = "..."
        viewModelScope.launch {
            val res = youtubeEngine.forceRefreshProfiles()
            res.onSuccess { count ->
                _engineStatusMsg.value = "clients.json OK ($count profiles)"
            }.onFailure { err ->
                _engineStatusMsg.value = err.message ?: "Refresh failed"
            }
        }
    }

    fun checkForUpdates() {
        _engineStatusMsg.value = "..."
        viewModelScope.launch {
            val res = youtubeEngine.checkLatestRelease(BuildConfig.VERSION_NAME)
            res.onSuccess { info ->
                _updateInfo.value = info
                _engineStatusMsg.value = if (info.updateAvailable) {
                    "v${info.latestVersion}"
                } else {
                    "v${info.currentVersion} OK"
                }
            }.onFailure { err ->
                _engineStatusMsg.value = err.message ?: "Offline"
            }
        }
    }

    fun clearBanner() {
        _statusBanner.value = ""
    }

    private fun showBanner(msg: String) {
        _statusBanner.value = msg
    }

    fun SearchItem.toStreamTrack(): LibraryTrack {
        return libraryStore.findDownloadedAudio(videoId) ?: LibraryTrack(
            id = "stream_$videoId",
            videoId = videoId,
            title = title,
            artist = artist,
            durationSeconds = durationSeconds,
            thumbnailUrl = thumbnailUrl
        )
    }
}
