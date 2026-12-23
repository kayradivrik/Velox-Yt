package com.velox.studio.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.velox.studio.BuildConfig
import com.velox.studio.VeloxApp
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.ExtractedMedia
import com.velox.studio.data.LibraryTrack
import com.velox.studio.data.QualityOption
import com.velox.studio.data.SearchItem
import com.velox.studio.data.ThemeId
import com.velox.studio.data.UpdateInfo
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

class VeloxViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as VeloxApp
    val libraryStore = app.libraryStore
    val downloadEngine = app.downloadEngine
    val playerController = app.playerController
    val youtubeEngine = app.youtubeEngine

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<SearchItem>>(emptyList())
    val searchResults: StateFlow<List<SearchItem>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _searchError = MutableStateFlow("")
    val searchError: StateFlow<String> = _searchError.asStateFlow()

    private val _inspector = MutableStateFlow(InspectorState())
    val inspector: StateFlow<InspectorState> = _inspector.asStateFlow()

    private val _statusBanner = MutableStateFlow("")
    val statusBanner: StateFlow<String> = _statusBanner.asStateFlow()

    private val _updateInfo = MutableStateFlow<UpdateInfo?>(null)
    val updateInfo: StateFlow<UpdateInfo?> = _updateInfo.asStateFlow()

    private val _engineStatusMsg = MutableStateFlow("")
    val engineStatusMsg: StateFlow<String> = _engineStatusMsg.asStateFlow()

    fun updateSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun submitSearch(rawInput: String = _searchQuery.value) {
        val text = rawInput.trim()
        if (text.isBlank()) return

        // If user pasted a direct YouTube link, open Quality Inspector directly!
        val maybeUrl = YouTubeEngine.extractFirstUrl(text)
        if (maybeUrl != null && YouTubeEngine.extractVideoId(maybeUrl) != null) {
            inspectUrl(maybeUrl)
            return
        }

        _isSearching.value = true
        _searchError.value = ""
        viewModelScope.launch {
            val res = youtubeEngine.search(text)
            _isSearching.value = false
            res.onSuccess { items ->
                _searchResults.value = items
                if (items.isEmpty()) _searchError.value = "No results found"
            }.onFailure { err ->
                _searchError.value = err.message ?: "Search failed"
            }
        }
    }

    fun inspectUrl(urlOrId: String) {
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

    fun dismissInspector() {
        _inspector.value = InspectorState(visible = false)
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

    fun playLibraryTrack(track: LibraryTrack, queue: List<LibraryTrack>) {
        playerController.playSingleTrack(track, queue)
    }

    fun setTheme(theme: ThemeId) {
        libraryStore.updateSettings { it.copy(theme = theme) }
    }

    fun setLanguage(lang: String) {
        libraryStore.updateSettings { it.copy(language = lang) }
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

    private fun SearchItem.toStreamTrack(): LibraryTrack {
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
