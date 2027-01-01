package com.velox.studio.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.velox.studio.BuildConfig
import com.velox.studio.VeloxApp
import com.velox.studio.core.CoverColorExtractor
import com.velox.studio.core.LyricsCardRenderer
import com.velox.studio.core.LyricsData
import com.velox.studio.core.PlaylistTextImporter
import com.velox.studio.core.VeloxLog
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.AtomicFiles
import com.velox.studio.data.AudioMoodPreset
import com.velox.studio.data.DownloadState
import com.velox.studio.data.EqPresetId
import com.velox.studio.data.ExtractedMedia
import com.velox.studio.data.ExtractedPlaylist
import com.velox.studio.data.LibraryStore
import com.velox.studio.data.LibraryTrack
import com.velox.studio.data.QualityOption
import com.velox.studio.data.SearchItem
import com.velox.studio.data.ThemeId
import com.velox.studio.data.UpdateInfo
import com.velox.studio.player.VeloxAudioEffects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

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

data class UndoDeleteEvent(
    val id: Long,
    val title: String
)

data class TextImportState(
    val running: Boolean = false,
    val completed: Boolean = false,
    val total: Int = 0,
    val processed: Int = 0,
    val matchedItems: List<SearchItem> = emptyList(),
    val currentLabel: String = "",
    val error: String = ""
)

class VeloxViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as VeloxApp
    val libraryStore = app.libraryStore
    val downloadEngine = app.downloadEngine
    val playerController = app.playerController
    val togetherClient = app.togetherClient
    val youtubeEngine = app.youtubeEngine
    val universalExtractor = app.universalExtractor
    val lyricsEngine = app.lyricsEngine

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

    private val _pipEligible = MutableStateFlow(false)
    val pipEligible: StateFlow<Boolean> = _pipEligible.asStateFlow()

    private val _isInPipMode = MutableStateFlow(false)
    val isInPipMode: StateFlow<Boolean> = _isInPipMode.asStateFlow()

    private val _dynamicAccentArgb = MutableStateFlow<Int?>(null)
    val dynamicAccentArgb: StateFlow<Int?> = _dynamicAccentArgb.asStateFlow()

    private val _textImportState = MutableStateFlow(TextImportState())
    val textImportState: StateFlow<TextImportState> = _textImportState.asStateFlow()

    private var accentJob: Job? = null
    private var lastAccentVideoId: String = ""
    private var textImportJob: Job? = null

    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _lastCrashReport = MutableStateFlow("")
    val lastCrashReport: StateFlow<String> = _lastCrashReport.asStateFlow()

    private val _pendingUndoDelete = MutableStateFlow<UndoDeleteEvent?>(null)
    val pendingUndoDelete: StateFlow<UndoDeleteEvent?> = _pendingUndoDelete.asStateFlow()

    private var detachedForUndo: LibraryStore.DetachedTrackRecord? = null
    private var undoCommitJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val _storageSummary = MutableStateFlow(LibraryStore.StorageSummary())
    val storageSummary: StateFlow<LibraryStore.StorageSummary> = _storageSummary.asStateFlow()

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
    private var discoverJob: Job? = null
    private var searchJob: Job? = null
    private var inspectJob: Job? = null
    private var playlistInspectJob: Job? = null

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

    private val _updateDownloadProgress = MutableStateFlow<Float?>(null)
    val updateDownloadProgress: StateFlow<Float?> = _updateDownloadProgress.asStateFlow()

    private val _lyrics = MutableStateFlow<LyricsData?>(null)
    val lyrics: StateFlow<LyricsData?> = _lyrics.asStateFlow()

    private val _isLoadingLyrics = MutableStateFlow(false)
    val isLoadingLyrics: StateFlow<Boolean> = _isLoadingLyrics.asStateFlow()

    private val _floatingChatMessage = MutableStateFlow<com.velox.studio.player.TogetherChatMessage?>(null)
    val floatingChatMessage: StateFlow<com.velox.studio.player.TogetherChatMessage?> = _floatingChatMessage.asStateFlow()

    private val _floatingReactionEvent = MutableStateFlow<Pair<Long, String>?>(null)
    val floatingReactionEvent: StateFlow<Pair<Long, String>?> = _floatingReactionEvent.asStateFlow()

    private val _remoteVideoSyncState = MutableStateFlow<Pair<com.velox.studio.player.RemoteSyncState, Long>?>(null)
    val remoteVideoSyncState: StateFlow<Pair<com.velox.studio.player.RemoteSyncState, Long>?> = _remoteVideoSyncState.asStateFlow()

    private var floatingChatClearJob: Job? = null
    private var lastLyricsVideoId: String = ""
    private var lyricsJob: Job? = null
    private var discoverRefreshNonce: Int = 0
    private var eqPersistJob: Job? = null

    @Volatile
    private var userManuallyDisconnectedTogether: Boolean = false

    fun dismissFloatingChat() {
        floatingChatClearJob?.cancel()
        _floatingChatMessage.value = null
    }

    fun triggerLocalReaction(emoji: String) {
        togetherClient.sendReaction(emoji)
        _floatingReactionEvent.value = System.currentTimeMillis() to emoji
    }

    init {
        _lastCrashReport.value = app.readLastCrashReport()
        registerConnectivityMonitor()
        loadDiscoverFeed("for_you")
        togetherClient.onReactionReceived = { label ->
            val emoji = label.substringBefore(" ").ifBlank { "♥" }
            _floatingReactionEvent.value = System.currentTimeMillis() to emoji
            showBanner(label)
        }
        togetherClient.onChatMessageReceived = { msg ->
            val myId = togetherClient.state.value.myClientId
            if (msg.senderId.isNotBlank() && msg.senderId != myId) {
                if (!com.velox.studio.VeloxApp.isAppInForeground) {
                    com.velox.studio.core.TogetherNotifier.notifyChatMessage(app, msg.senderName, msg.text)
                } else {
                    _floatingChatMessage.value = msg
                    floatingChatClearJob?.cancel()
                    floatingChatClearJob = viewModelScope.launch {
                        delay(3_800L)
                        if (_floatingChatMessage.value?.id == msg.id) {
                            _floatingChatMessage.value = null
                        }
                    }
                }
            }
        }
        togetherClient.onInviteReceived = { inv ->
            if (!com.velox.studio.VeloxApp.isAppInForeground) {
                com.velox.studio.core.TogetherNotifier.notifyRoomInvite(
                    app,
                    inv.fromName,
                    inv.trackTitle,
                    inv.roomCode
                )
            }
        }
        playerController.onRemoteVideoSync = { remote, offsetMs ->
            _remoteVideoSyncState.value = if (remote.isVideoMode) {
                remote to offsetMs
            } else {
                null
            }
        }
        togetherClient.onInfoBanner = { msg ->
            showBanner(msg)
        }
        autoConnectTogetherIfConfigured()
    }

    private fun currentPinnedTrackInfo(): com.velox.studio.player.PinnedTrackInfo? {
        val s = libraryStore.settings.value
        if (s.profilePinnedTrackId.isBlank() || s.profilePinnedTrackTitle.isBlank()) return null
        return com.velox.studio.player.PinnedTrackInfo(
            videoId = s.profilePinnedTrackId,
            title = s.profilePinnedTrackTitle,
            artist = s.profilePinnedTrackArtist,
            thumbnailUrl = s.profilePinnedTrackThumb
        )
    }

    fun autoConnectTogetherIfConfigured() {
        if (userManuallyDisconnectedTogether || !_isOnline.value) return
        val s = libraryStore.settings.value
        if (s.togetherServerUrl.isBlank() || s.togetherAccessKey.isBlank()) return
        val cur = togetherClient.state.value
        if (cur.isOnline || cur.connectionState == com.velox.studio.player.TogetherConnectionState.CONNECTING) return
        val name = s.profileName.ifBlank { s.togetherDisplayName.ifBlank { "VELOX" } }
        val friendIds = libraryStore.friends.value.map { it.veloxId }
        togetherClient.connectOnline(
            serverUrl = s.togetherServerUrl,
            accessKey = s.togetherAccessKey,
            myVeloxId = s.myVeloxId,
            displayName = name,
            friendIds = friendIds,
            bio = s.profileBio,
            statusBadge = s.profileStatusBadge,
            avatarRingHex = s.profileAvatarRingHex,
            avatarB64 = libraryStore.loadMiniAvatarBase64(),
            pinnedTrack = currentPinnedTrackInfo()
        )
    }

    private fun registerConnectivityMonitor() {
        runCatching {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val activeCaps = cm.getNetworkCapabilities(cm.activeNetwork)
            _isOnline.value = activeCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val wasOffline = !_isOnline.value
                    _isOnline.value = true
                    togetherClient.onNetworkAvailable()
                    autoConnectTogetherIfConfigured()
                    // Auto-heal Discover if it previously failed while offline
                    if (wasOffline && _discoverTracks.value.isEmpty()) {
                        viewModelScope.launch { refreshDiscover() }
                    }
                }
                override fun onLost(network: Network) {
                    val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                    _isOnline.value = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        }
    }

    override fun onCleared() {
        super.onCleared()
        togetherClient.onReactionReceived = null
        togetherClient.onInfoBanner = null
        networkCallback?.let { cb ->
            runCatching {
                val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(cb)
            }
        }
        networkCallback = null
        // Commit any un-undone deletion file cleanup cleanly
        detachedForUndo?.let { rec ->
            detachedForUndo = null
            libraryStore.finalizeDeleteTrackFile(rec.track)
        }
    }

    fun clearCrashReport() {
        app.clearLastCrashReport()
        _lastCrashReport.value = ""
    }

    /**
     * Accident-proof track deletion: removes track from UI immediately, shows a 6-second
     * "Geri Al / Undo" snackbar, and ONLY deletes the physical file after the window expires.
     */
    fun deleteTrackWithUndo(track: LibraryTrack) {
        // Finalize any earlier pending delete before starting a new one
        undoCommitJob?.cancel()
        detachedForUndo?.let { prev ->
            viewModelScope.launch(Dispatchers.IO) {
                libraryStore.finalizeDeleteTrackFile(prev.track)
            }
            detachedForUndo = null
        }

        val detached = libraryStore.detachTrackForUndo(track.id) ?: return
        detachedForUndo = detached
        val cleanTitle = com.velox.studio.core.LyricsEngine.cleanDisplayMetadata(track.title, track.artist).first
        _pendingUndoDelete.value = UndoDeleteEvent(System.currentTimeMillis(), cleanTitle)

        undoCommitJob = viewModelScope.launch {
            delay(6000L)
            val pending = detachedForUndo
            if (pending != null && pending.track.id == detached.track.id) {
                detachedForUndo = null
                _pendingUndoDelete.value = null
                withContext(Dispatchers.IO) {
                    libraryStore.finalizeDeleteTrackFile(pending.track)
                }
            }
        }
    }

    fun undoLastTrackDelete() {
        undoCommitJob?.cancel()
        val pending = detachedForUndo ?: return
        detachedForUndo = null
        _pendingUndoDelete.value = null
        libraryStore.restoreDetachedTrack(pending)
    }

    fun dismissUndoBanner() {
        _pendingUndoDelete.value = null
    }

    fun markSplashFinished() {
        _splashFinished.value = true
    }

    fun setVideoPipEligible(eligible: Boolean) {
        _pipEligible.value = eligible
    }

    fun setInPipMode(inPip: Boolean) {
        _isInPipMode.value = inPip
    }

    fun updateSearchQuery(q: String) {
        if (q != _searchQuery.value && _searchResults.value.isNotEmpty()) {
            _searchResults.value = emptyList()
        }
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
        discoverRefreshNonce++
        loadDiscoverFeed(_selectedMoodId.value)
    }

    private fun loadDiscoverFeed(moodId: String) {
        val lang = libraryStore.settings.value.language
        discoverJob?.cancel()
        _isLoadingDiscover.value = true
        _discoverError.value = ""
        discoverJob = viewModelScope.launch {
            if (moodId == "for_you") {
                // Multi-Signal Personalization: combines all-time listening seconds, play counts,
                // liked songs, playlists, offline library, and recent mood across up to 3 diverse artists!
                val profile = com.velox.studio.core.TasteProfileEngine.buildProfile(
                    recentlyPlayed = libraryStore.recentlyPlayed.value,
                    libraryTracks = libraryStore.tracks.value,
                    likedIds = libraryStore.likedIds.value,
                    playlists = libraryStore.playlists.value,
                    stats = libraryStore.stats.value,
                    refreshNonce = discoverRefreshNonce,
                    maxSeeds = 3
                )

                if (profile.seeds.isNotEmpty()) {
                    val pools = coroutineScope {
                        profile.seeds.map { seed ->
                            async {
                                youtubeEngine.fetchRelatedTracks(
                                    videoId = seed.videoId,
                                    fallbackArtist = seed.cleanArtist.ifBlank { seed.artist },
                                    musicOnly = true
                                ).getOrDefault(emptyList())
                            }
                        }.awaitAll()
                    }
                    val blended = com.velox.studio.core.TasteProfileEngine.rankAndBlend(
                        seedPools = pools,
                        profile = profile,
                        maxPerArtist = 2,
                        limit = 24
                    )
                    if (blended.size >= 3) {
                        _discoverTracks.value = blended
                        _discoverSubtitle.value = com.velox.studio.core.TasteProfileEngine.buildSubtitle(
                            profile = profile,
                            isEnglish = lang == "en"
                        )
                        _isLoadingDiscover.value = false
                        // Predictive prefetch of Hero #1 song so tapping Discover Hero plays instantaneously!
                        blended.firstOrNull()?.videoId?.let { youtubeEngine.prefetchMedia(it) }
                        return@launch
                    }
                }
                val fallbackQuery = if (lang == "en") "Top pop hits official audio" else "Türkçe en çok dinlenen şarkılar"
                val res = youtubeEngine.search(fallbackQuery, lang = lang)
                res.onSuccess { rawItems ->
                    val musicOnly = rawItems.filter { YouTubeEngine.isLikelyMusicTrack(it.title, it.artist, it.durationSeconds) }
                    val items = if (musicOnly.size >= 3) musicOnly else rawItems
                    _discoverTracks.value = items
                    _discoverSubtitle.value = ""
                    items.firstOrNull()?.videoId?.let { youtubeEngine.prefetchMedia(it) }
                    if (items.isEmpty()) _discoverError.value = "No recommendations loaded"
                }.onFailure { err ->
                    _discoverError.value = err.message ?: "Offline"
                }
                _isLoadingDiscover.value = false
            } else {
                val preset = MOOD_PRESETS.firstOrNull { it.id == moodId } ?: MOOD_PRESETS[1]
                val q = if (lang == "en") preset.queryEn else preset.queryTr
                val res = youtubeEngine.search(q, lang = lang)
                res.onSuccess { rawItems ->
                    val musicOnly = rawItems.filter { YouTubeEngine.isLikelyMusicTrack(it.title, it.artist, it.durationSeconds) }
                    val items = if (musicOnly.size >= 3) musicOnly else rawItems
                    _discoverTracks.value = items
                    _discoverSubtitle.value = ""
                    items.firstOrNull()?.videoId?.let { youtubeEngine.prefetchMedia(it) }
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
        val isHttpUrl = maybeUrl.startsWith("http://", ignoreCase = true) ||
            maybeUrl.startsWith("https://", ignoreCase = true)
        val listId = YouTubeEngine.extractPlaylistId(maybeUrl)
        val vidId = YouTubeEngine.extractVideoId(maybeUrl)

        if (listId != null && (vidId == null || listId.startsWith("PL") || listId.startsWith("OL"))) {
            inspectPlaylist(maybeUrl)
            return
        }
        // Any pasted URL (YouTube, SoundCloud, Bandcamp, X, Reddit, TikTok, MP4/M4A/HLS, open web) opens Inspector
        if (isHttpUrl || (vidId != null && text.length == 11)) {
            inspectUrl(maybeUrl)
            return
        }

        suggestJob?.cancel()
        searchJob?.cancel()
        libraryStore.recordSearchQuery(text)
        _searchSuggestions.value = emptyList()
        _isSearching.value = true
        _searchError.value = ""
        val lang = libraryStore.settings.value.language
        searchJob = viewModelScope.launch {
            val res = youtubeEngine.search(text, lang = lang)
            _isSearching.value = false
            res.onSuccess { items ->
                _searchResults.value = items
                items.firstOrNull()?.videoId?.let { youtubeEngine.prefetchMedia(it) }
                if (items.isEmpty()) _searchError.value = "No results found"
            }.onFailure { err ->
                VeloxLog.error("Search", "Search failed for '$text'", "SEARCH_ERR", err)
                _searchError.value = err.message ?: "Search failed"
            }
        }
    }

    fun inspectUrl(urlOrId: String) {
        // If user shared a pure YouTube playlist link, open Playlist Import Sheet!
        val listId = YouTubeEngine.extractPlaylistId(urlOrId)
        val vidId = YouTubeEngine.extractVideoId(urlOrId)
        if (listId != null && vidId == null &&
            (urlOrId.contains("youtube.com", true) || urlOrId.contains("youtu.be", true))
        ) {
            inspectPlaylist(urlOrId)
            return
        }
        inspectJob?.cancel()
        _inspector.value = InspectorState(visible = true, loading = true)
        inspectJob = viewModelScope.launch {
            val res = universalExtractor.extractAny(urlOrId)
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

    fun playExtractedAudio(media: ExtractedMedia) {
        val audio = media.bestAudio ?: media.formats.firstOrNull { it.hasAudio } ?: return
        val track = LibraryTrack(
            id = "ext_${media.videoId}",
            videoId = media.videoId,
            title = media.title,
            artist = media.author,
            durationSeconds = media.durationSeconds,
            thumbnailUrl = media.thumbnailUrl,
            qualityLabel = audio.container.uppercase()
        )
        playerController.playDirectAudioStream(track, audio.url, audio.userAgent, audio.referer)
    }

    fun inspectPlaylist(urlOrListId: String) {
        playlistInspectJob?.cancel()
        _playlistInspector.value = PlaylistInspectorState(visible = true, loading = true)
        playlistInspectJob = viewModelScope.launch {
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
        inspectJob?.cancel()
        _inspector.value = InspectorState(visible = false)
    }

    fun dismissPlaylistInspector() {
        playlistInspectJob?.cancel()
        _playlistInspector.value = PlaylistInspectorState(visible = false)
    }

    private fun canStartDownloadNow(): Boolean {
        if (!libraryStore.settings.value.wifiOnlyDownloads) return true
        if (isOnUnmeteredWifi()) return true
        val isEn = libraryStore.settings.value.language == "en"
        showBanner(
            if (isEn) "Wi-Fi Only lock active — connect to Wi-Fi to download"
            else "Yalnızca Wi-Fi kilidi aktif — mobil veride indirme engellendi"
        )
        return false
    }

    fun startOptionDownload(media: ExtractedMedia, option: QualityOption) {
        if (!canStartDownloadNow()) return
        downloadEngine.enqueueOption(media, option)
        dismissInspector()
        showBanner("${media.title} (${option.label})")
    }

    fun quickDownloadAudio(item: SearchItem) {
        if (!canStartDownloadNow()) return
        downloadEngine.enqueueQuickAudio(
            videoId = item.videoId,
            title = item.title,
            artist = item.artist,
            thumbnailUrl = item.thumbnailUrl
        )
        showBanner("M4A -> ${item.title}")
    }

    fun downloadBatchAudio(items: List<SearchItem>, label: String = "") {
        if (!canStartDownloadNow()) return
        val uniqueItems = items.distinctBy { it.videoId }
        if (uniqueItems.isEmpty()) return
        uniqueItems.forEach { item ->
            downloadEngine.enqueueQuickAudio(
                videoId = item.videoId,
                title = item.title,
                artist = item.artist,
                thumbnailUrl = item.thumbnailUrl
            )
        }
        val tag = if (label.isNotBlank()) "$label (${uniqueItems.size})" else "${uniqueItems.size} tracks"
        showBanner("Batch M4A -> $tag")
    }

    fun quickDownloadTrack(track: LibraryTrack) {
        if (!canStartDownloadNow()) return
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

    fun setAppIcon(icon: com.velox.studio.data.AppIconId) {
        val ok = com.velox.studio.core.AppIconManager.applyAppIcon(app, icon)
        if (ok) {
            libraryStore.updateSettings { it.copy(appIcon = icon) }
            val isEn = libraryStore.settings.value.language == "en"
            val name = if (isEn) icon.displayNameEn else icon.displayNameTr
            showBanner(if (isEn) "App icon -> $name" else "Uygulama logosu -> $name")
        }
    }

    fun setLanguage(lang: String) {
        libraryStore.updateSettings { it.copy(language = lang) }
        loadDiscoverFeed(_selectedMoodId.value)
    }

    fun setAutoplayRadio(enabled: Boolean) {
        libraryStore.updateSettings { it.copy(autoplayRadioEnabled = enabled) }
    }

    fun setCrossfadeSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(0, 12)
        libraryStore.updateSettings { it.copy(crossfadeSeconds = clamped) }
    }

    fun setSponsorBlockEnabled(enabled: Boolean) {
        libraryStore.updateSettings { it.copy(sponsorBlockEnabled = enabled) }
    }

    fun setDynamicCoverAccentEnabled(enabled: Boolean) {
        libraryStore.updateSettings { it.copy(dynamicCoverAccentEnabled = enabled) }
        if (!enabled) {
            _dynamicAccentArgb.value = null
            lastAccentVideoId = ""
        } else {
            playerController.state.value.currentTrack?.let { updateDynamicAccentForTrack(it) }
        }
    }

    fun setAnimatedPlayerGlowEnabled(enabled: Boolean) {
        libraryStore.updateSettings { it.copy(animatedPlayerGlowEnabled = enabled) }
    }

    fun setWifiOnlyDownloads(enabled: Boolean) {
        libraryStore.updateSettings { it.copy(wifiOnlyDownloads = enabled) }
    }

    /** Extracts a vibrant adaptive accent color from the currently playing track's artwork. */
    fun updateDynamicAccentForTrack(track: LibraryTrack) {
        if (!libraryStore.settings.value.dynamicCoverAccentEnabled) {
            _dynamicAccentArgb.value = null
            return
        }
        if (track.videoId == lastAccentVideoId && _dynamicAccentArgb.value != null) return
        lastAccentVideoId = track.videoId
        accentJob?.cancel()
        accentJob = viewModelScope.launch {
            val argb = withContext(Dispatchers.IO) {
                val bmp = CoverColorExtractor.loadCoverBitmap(app.httpClient, track.localCoverPath, track.thumbnailUrl)
                if (bmp != null) {
                    val col = CoverColorExtractor.extractAccentArgb(bmp)
                    bmp.recycle()
                    col
                } else null
            }
            if (lastAccentVideoId == track.videoId && libraryStore.settings.value.dynamicCoverAccentEnabled) {
                _dynamicAccentArgb.value = argb
            }
        }
    }

    /** Renders a high-res 1080x1920 Spotify-grade Lyrics Share Card PNG on device and opens Share Sheet. */
    fun shareLyricsCard(track: LibraryTrack, selectedLines: List<String>) {
        viewModelScope.launch {
            val res = LyricsCardRenderer.renderAndShareCard(
                context = app,
                httpClient = app.httpClient,
                title = track.title,
                artist = track.artist,
                lines = selectedLines,
                localCoverPath = track.localCoverPath,
                thumbnailUrl = track.thumbnailUrl
            )
            res.onFailure { err ->
                showBanner(err.message ?: "Could not create lyrics card")
            }
        }
    }

    /**
     * Spotify -> VELOX Quick Playlist Importer:
     * Parses pasted lines / `.m3u` / Exportify CSV, resolves each song on YouTube Music,
     * creates a local playlist, and optionally enqueues offline M4A downloads.
     */
    fun startTextPlaylistImport(playlistName: String, rawText: String, downloadOffline: Boolean) {
        val queries = PlaylistTextImporter.parseTrackQueries(rawText)
        if (queries.isEmpty()) {
            val isEn = libraryStore.settings.value.language == "en"
            _textImportState.value = TextImportState(
                error = if (isEn) "Paste at least one song line (Artist - Song)" else "En az bir şarkı satırı yapıştırın (Sanatçı - Şarkı)"
            )
            return
        }
        textImportJob?.cancel()
        _textImportState.value = TextImportState(running = true, total = queries.size)
        val lang = libraryStore.settings.value.language

        textImportJob = viewModelScope.launch {
            val matched = mutableListOf<SearchItem>()
            val seenIds = mutableSetOf<String>()
            queries.forEachIndexed { idx, q ->
                _textImportState.value = _textImportState.value.copy(
                    processed = idx,
                    currentLabel = q
                )
                val found = youtubeEngine.search(q, lang = lang).getOrDefault(emptyList())
                val best = found.firstOrNull { YouTubeEngine.isLikelyMusicTrack(it.title, it.artist, it.durationSeconds) }
                    ?: found.firstOrNull()
                if (best != null && seenIds.add(best.videoId)) {
                    matched.add(best)
                }
            }

            if (matched.isNotEmpty()) {
                val cleanName = playlistName.trim().ifBlank { "Imported Mix" }
                withContext(Dispatchers.IO) {
                    val pl = libraryStore.createPlaylist(cleanName)
                    matched.forEach { item ->
                        val existing = libraryStore.findDownloadedAudio(item.videoId)
                        if (existing != null) {
                            libraryStore.addTrackToPlaylist(pl.id, existing.id)
                        } else {
                            val entry = LibraryTrack(
                                id = "imp_${item.videoId}",
                                videoId = item.videoId,
                                title = item.title,
                                artist = item.artist,
                                durationSeconds = item.durationSeconds,
                                thumbnailUrl = item.thumbnailUrl,
                                qualityLabel = "STREAM"
                            )
                            libraryStore.upsertTrack(entry)
                            libraryStore.addTrackToPlaylist(pl.id, entry.id)
                        }
                    }
                }
                if (downloadOffline && canStartDownloadNow()) {
                    downloadBatchAudio(matched, cleanName)
                }
            }

            _textImportState.value = TextImportState(
                running = false,
                completed = true,
                total = queries.size,
                processed = queries.size,
                matchedItems = matched
            )
        }
    }

    fun resetTextPlaylistImport() {
        textImportJob?.cancel()
        _textImportState.value = TextImportState()
    }

    fun connectTogetherOnline(serverUrl: String, accessKey: String, displayName: String) {
        userManuallyDisconnectedTogether = false
        val cleanName = displayName.trim().ifBlank { libraryStore.settings.value.profileName.ifBlank { "VELOX" } }
        libraryStore.updateSettings {
            it.copy(
                togetherServerUrl = serverUrl.trim(),
                togetherAccessKey = accessKey.trim(),
                togetherDisplayName = cleanName
            )
        }
        val s = libraryStore.settings.value
        val friendIds = libraryStore.friends.value.map { it.veloxId }
        togetherClient.connectOnline(
            serverUrl = serverUrl,
            accessKey = accessKey,
            myVeloxId = s.myVeloxId,
            displayName = cleanName,
            friendIds = friendIds,
            bio = s.profileBio,
            statusBadge = s.profileStatusBadge,
            avatarRingHex = s.profileAvatarRingHex,
            avatarB64 = libraryStore.loadMiniAvatarBase64(),
            pinnedTrack = currentPinnedTrackInfo()
        )
    }

    fun createTogetherRoom(serverUrl: String, accessKey: String, displayName: String, hostOnlyControl: Boolean) {
        userManuallyDisconnectedTogether = false
        val cleanName = displayName.trim().ifBlank { libraryStore.settings.value.profileName.ifBlank { "Host" } }
        libraryStore.updateSettings {
            it.copy(
                togetherServerUrl = serverUrl.trim(),
                togetherAccessKey = accessKey.trim(),
                togetherDisplayName = cleanName
            )
        }
        val s = libraryStore.settings.value
        val friendIds = libraryStore.friends.value.map { it.veloxId }
        togetherClient.updateProfile(cleanName, s.profileBio, s.profileStatusBadge, s.profileAvatarRingHex, libraryStore.loadMiniAvatarBase64(), currentPinnedTrackInfo())
        togetherClient.createRoom(serverUrl, cleanName, accessKey, s.myVeloxId, friendIds, hostOnlyControl)
        viewModelScope.launch {
            delay(800L)
            playerController.broadcastTogetherStateIfAllowed(isHeartbeat = false)
        }
    }

    fun joinTogetherRoom(serverUrl: String, accessKey: String, roomCode: String, displayName: String) {
        userManuallyDisconnectedTogether = false
        val cleanName = displayName.trim().ifBlank { libraryStore.settings.value.profileName.ifBlank { "Guest" } }
        libraryStore.updateSettings {
            it.copy(
                togetherServerUrl = serverUrl.trim(),
                togetherAccessKey = accessKey.trim(),
                togetherDisplayName = cleanName
            )
        }
        val s = libraryStore.settings.value
        val friendIds = libraryStore.friends.value.map { it.veloxId }
        togetherClient.updateProfile(cleanName, s.profileBio, s.profileStatusBadge, s.profileAvatarRingHex, libraryStore.loadMiniAvatarBase64(), currentPinnedTrackInfo())
        togetherClient.joinRoom(serverUrl, roomCode, cleanName, accessKey, s.myVeloxId, friendIds)
    }

    fun pinCurrentTrackToProfile() {
        val cur = playerController.state.value.currentTrack ?: run {
            showBanner(if (libraryStore.settings.value.language == "en") "Play a song first to pin it" else "Sabitlemek için önce bir şarkı aç")
            return
        }
        val (cleanTitle, cleanArtist) = com.velox.studio.core.LyricsEngine.cleanDisplayMetadata(cur.title, cur.artist)
        libraryStore.setPinnedTrack(cur.videoId, cleanTitle, cleanArtist, cur.thumbnailUrl)
        val s = libraryStore.settings.value
        val display = s.profileName.ifBlank { s.togetherDisplayName.ifBlank { "VELOX" } }
        togetherClient.updateProfile(display, s.profileBio, s.profileStatusBadge, s.profileAvatarRingHex, libraryStore.loadMiniAvatarBase64(), currentPinnedTrackInfo())
        showBanner(if (s.language == "en") "Pinned: $cleanTitle" else "Sabitlendi: $cleanTitle")
    }

    fun clearPinnedTrackFromProfile() {
        libraryStore.clearPinnedTrack()
        val s = libraryStore.settings.value
        val display = s.profileName.ifBlank { s.togetherDisplayName.ifBlank { "VELOX" } }
        togetherClient.updateProfile(display, s.profileBio, s.profileStatusBadge, s.profileAvatarRingHex, libraryStore.loadMiniAvatarBase64(), null)
    }

    fun playPinnedTrack(pin: com.velox.studio.player.PinnedTrackInfo) {
        val offline = libraryStore.findDownloadedAudio(pin.videoId)
        val track = offline ?: LibraryTrack(
            id = "pin_${pin.videoId}",
            videoId = pin.videoId,
            title = pin.title,
            artist = pin.artist,
            durationSeconds = 0L,
            thumbnailUrl = pin.thumbnailUrl.ifBlank { "https://i.ytimg.com/vi/${pin.videoId}/hqdefault.jpg" }
        )
        playerController.playSingleTrack(track, listOf(track))
    }

    fun playSharedQueueItem(item: com.velox.studio.player.TogetherQueueItem) {
        if (togetherClient.state.value.isLockedByHostOnly) {
            val isEn = libraryStore.settings.value.language == "en"
            showBanner(if (isEn) "Host controls playback in this Jam" else "Bu Jam oturumunu Host yönetiyor")
            return
        }
        togetherClient.removeFromSharedQueue(item.videoId)
        val offline = libraryStore.findDownloadedAudio(item.videoId)
        val track = offline ?: LibraryTrack(
            id = "shared_${item.videoId}",
            videoId = item.videoId,
            title = item.title,
            artist = item.artist,
            durationSeconds = item.durationSeconds,
            thumbnailUrl = item.thumbnailUrl
        )
        playerController.playSingleTrack(track, listOf(track))
    }

    fun sharePlaylistToRoom(playlistId: String) {
        val pl = libraryStore.playlists.value.firstOrNull { it.id == playlistId } ?: return
        val byId = libraryStore.tracks.value.associateBy { it.id }
        val items = pl.trackIds.mapNotNull { id -> byId[id] }.map { t ->
            com.velox.studio.player.TogetherQueueItem(
                videoId = t.videoId,
                title = t.title,
                artist = t.artist,
                durationSeconds = t.durationSeconds,
                thumbnailUrl = t.thumbnailUrl
            )
        }
        if (items.isEmpty()) {
            showBanner(if (libraryStore.settings.value.language == "en") "Playlist is empty" else "Playlist boş")
            return
        }
        togetherClient.addBatchToSharedQueue(items)
        showBanner(
            if (libraryStore.settings.value.language == "en") "Shared '${pl.name}' (${items.size} tracks)"
            else "'${pl.name}' odaya eklendi (${items.size} şarkı)"
        )
    }

    fun saveSharedQueueAsPlaylist(customName: String = "") {
        val q = togetherClient.state.value.sharedQueue
        val cur = playerController.state.value.currentTrack
        val allTracks = buildList {
            if (cur != null) add(cur)
            q.forEach { item ->
                if (none { it.videoId == item.videoId }) {
                    add(
                        libraryStore.findDownloadedAudio(item.videoId) ?: LibraryTrack(
                            id = "shared_${item.videoId}",
                            videoId = item.videoId,
                            title = item.title,
                            artist = item.artist,
                            durationSeconds = item.durationSeconds,
                            thumbnailUrl = item.thumbnailUrl
                        )
                    )
                }
            }
        }
        if (allTracks.isEmpty()) {
            showBanner(if (libraryStore.settings.value.language == "en") "Shared queue is empty" else "Ortak sıra henüz boş")
            return
        }
        val roomCode = togetherClient.state.value.roomCode.ifBlank { "Jam" }
        val isEn = libraryStore.settings.value.language == "en"
        val plName = customName.trim().ifBlank {
            if (isEn) "Shared Playlist · #$roomCode" else "Ortak Liste · #$roomCode"
        }
        val pl = libraryStore.createPlaylist(plName)
        allTracks.forEach { t ->
            libraryStore.upsertTrack(t)
            libraryStore.addTrackToPlaylist(pl.id, t.id)
        }
        showBanner(
            if (isEn) "Saved '$plName' (${allTracks.size} tracks)"
            else "'$plName' kaydedildi (${allTracks.size} şarkı)"
        )
    }

    fun addVeloxFriend(rawCode: String, nickname: String) {
        val res = libraryStore.addFriend(rawCode, nickname)
        res.onSuccess { friend ->
            togetherClient.updateWatchedFriends(libraryStore.friends.value.map { it.veloxId })
            showBanner("+ ${friend.nickname} (${friend.veloxId})")
        }.onFailure { err ->
            showBanner(err.message ?: "Invalid friend code")
        }
    }

    fun removeVeloxFriend(veloxId: String) {
        libraryStore.removeFriend(veloxId)
        togetherClient.updateWatchedFriends(libraryStore.friends.value.map { it.veloxId })
    }

    fun inviteFriendToListen(targetVeloxId: String) {
        val cur = playerController.state.value.currentTrack
        val title = cur?.let { com.velox.studio.core.LyricsEngine.cleanDisplayMetadata(it.title, it.artist).first }.orEmpty()
        togetherClient.inviteFriend(targetVeloxId, title, hostOnlyControl = true)
        viewModelScope.launch {
            delay(650L)
            playerController.broadcastTogetherStateIfAllowed(isHeartbeat = false)
        }
    }

    private val _openTogetherSignal = MutableStateFlow(0)
    val openTogetherSignal: StateFlow<Int> = _openTogetherSignal.asStateFlow()

    private val _pendingJamJoinCode = MutableStateFlow("")
    val pendingJamJoinCode: StateFlow<String> = _pendingJamJoinCode.asStateFlow()

    fun onAppForegrounded() {
        playerController.connect()
        togetherClient.onAppForegrounded()
        autoConnectTogetherIfConfigured()
    }

    /**
     * Handles 1-Tap Jam Invite links (`velox://jam?room=...` or `https://.../velox-sync/join/123456`).
     * Auto-joins immediately if server password is already configured, otherwise opens TogetherSheet pre-filled!
     */
    fun handleJamDeepLink(rawUri: String) {
        val parsed = com.velox.studio.player.TogetherSyncClient.parseJamInviteUri(rawUri) ?: return
        val curSettings = libraryStore.settings.value
        val resolvedServer = parsed.serverUrl.ifBlank { curSettings.togetherServerUrl }.trim()
        val displayName = curSettings.profileName.ifBlank { curSettings.togetherDisplayName.ifBlank { "VELOX" } }
        val isTr = curSettings.language != "en"

        if (resolvedServer.isNotBlank() && resolvedServer != curSettings.togetherServerUrl) {
            libraryStore.updateSettings { it.copy(togetherServerUrl = resolvedServer) }
        }
        _pendingJamJoinCode.value = parsed.roomCode
        _openTogetherSignal.value = _openTogetherSignal.value + 1

        if (resolvedServer.isNotBlank() && curSettings.togetherAccessKey.isNotBlank()) {
            joinTogetherRoom(resolvedServer, curSettings.togetherAccessKey, parsed.roomCode, displayName)
            showBanner(if (isTr) "Jam oturumuna katılınıyor (#${parsed.roomCode})..." else "Joining Jam session (#${parsed.roomCode})...")
        } else {
            showBanner(if (isTr) "Jam kodu hazır (#${parsed.roomCode}) · Sunucu şifresini gir" else "Jam code ready (#${parsed.roomCode}) · Enter server password")
        }
    }

    fun clearPendingJamJoinCode() {
        _pendingJamJoinCode.value = ""
    }

    fun consumeOpenTogetherSignal() {
        _openTogetherSignal.value = 0
    }

    fun leaveTogetherRoom() {
        togetherClient.leaveRoom()
    }

    fun disconnectTogetherServer() {
        userManuallyDisconnectedTogether = true
        togetherClient.disconnectAll()
    }

    /**
     * In-App 1-Tap APK Self-Updater: enforces HTTPS GitHub Releases origin, downloads the APK
     * atomically into cacheDir/updates/, verifies cryptographic SHA-256 against SHA256SUMS-android.txt,
     * and opens Android's native Package Installer via FileProvider.
     */
    fun downloadAndInstallUpdate(apkUrl: String, version: String, sha256Url: String = "") {
        if (apkUrl.isBlank() || _updateDownloadProgress.value != null) return
        fun isTrustedReleaseUrl(u: String): Boolean =
            u.startsWith("https://github.com/kayradivrik/Velox-Yt/releases/download/") ||
                u.startsWith("https://objects.githubusercontent.com/")

        if (!isTrustedReleaseUrl(apkUrl)) {
            _engineStatusMsg.value = "Blocked untrusted update URL"
            return
        }
        val safeVersion = version.replace(Regex("[^0-9A-Za-z._-]"), "").ifBlank { "latest" }
        _updateDownloadProgress.value = 0f
        _engineStatusMsg.value = "Downloading v$safeVersion..."
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val dir = File(app.cacheDir, "updates").apply { mkdirs() }
                    val partFile = File(dir, "VELOX-v$safeVersion.apk.part")
                    val finalApk = File(dir, "VELOX-v$safeVersion.apk")
                    require(partFile.canonicalFile.parentFile == dir.canonicalFile) {
                        "Invalid update version path"
                    }
                    val req = Request.Builder()
                        .url(apkUrl)
                        .header("User-Agent", "VELOX-Android/${BuildConfig.VERSION_NAME}")
                        .get()
                        .build()

                    app.httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) error("HTTP ${resp.code}")
                        val body = resp.body ?: error("Empty APK body")
                        val total = body.contentLength()
                        var written = 0L
                        val buf = ByteArray(32768)
                        FileOutputStream(partFile).use { fos ->
                            body.byteStream().use { inp ->
                                while (true) {
                                    val r = inp.read(buf)
                                    if (r <= 0) break
                                    fos.write(buf, 0, r)
                                    written += r
                                    if (total > 0L) {
                                        _updateDownloadProgress.value = (written.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                    }
                                }
                            }
                            fos.flush()
                            fos.fd.sync()
                        }
                        if (written < 2L * 1024L * 1024L) {
                            partFile.delete()
                            error("Downloaded APK too small ($written bytes)")
                        }
                    }

                    // Fail-closed cryptographic SHA-256 verification against GitHub Release SHA256SUMS-android.txt
                    val effectiveShaUrl = sha256Url.ifBlank { _updateInfo.value?.apkSha256Url.orEmpty() }
                    if (!isTrustedReleaseUrl(effectiveShaUrl)) {
                        partFile.delete()
                        error("Güvenlik: SHA-256 imza dosyası bulunamadı — güncelleme iptal edildi")
                    }
                    val shaReq = Request.Builder()
                        .url(effectiveShaUrl)
                        .header("User-Agent", "VELOX-Android/${BuildConfig.VERSION_NAME}")
                        .get()
                        .build()
                    val shaText = app.httpClient.newCall(shaReq).execute().use { r ->
                        if (!r.isSuccessful) {
                            partFile.delete()
                            error("SHA-256 doğrulama indirilemedi (HTTP ${r.code})")
                        }
                        r.body?.string().orEmpty()
                    }
                    val expectedHex = Regex("""([a-fA-F0-9]{64})""").find(shaText)?.groupValues?.get(1)?.lowercase()
                    if (expectedHex.isNullOrBlank()) {
                        partFile.delete()
                        error("Geçersiz SHA-256 formatı — güncelleme iptal edildi")
                    }
                    val actualHex = com.velox.studio.core.LanSyncClient.sha256Hex(partFile).lowercase()
                    if (actualHex != expectedHex) {
                        partFile.delete()
                        error("SHA-256 doğrulama uyuşmadı — güncelleme iptal edildi")
                    }
                    VeloxLog.info("Updater", "APK SHA-256 verified OK ($actualHex)", "UPD_SHA_OK")

                    AtomicFiles.promoteFileAtomic(partFile, finalApk)
                    Result.success(finalApk)
                } catch (t: Throwable) {
                    VeloxLog.error("Updater", "In-app APK download failed", "UPD_DL_ERR", t)
                    Result.failure(t)
                }
            }

            _updateDownloadProgress.value = null
            result.onSuccess { apkFile ->
                try {
                    val uri = FileProvider.getUriForFile(
                        app,
                        "${app.packageName}.fileprovider",
                        apkFile
                    )
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    app.startActivity(intent)
                    _engineStatusMsg.value = "Installer opened for v$version"
                } catch (t: Throwable) {
                    VeloxLog.error("Updater", "Failed launching package installer", "UPD_INST_ERR", t)
                    _engineStatusMsg.value = "Installer error: ${t.message}"
                }
            }.onFailure { err ->
                _engineStatusMsg.value = "Update failed: ${err.message}"
            }
        }
    }

    fun setAutoDownloadLikedOnWifi(enabled: Boolean) {
        libraryStore.updateSettings { it.copy(autoDownloadLikedOnWifi = enabled) }
    }

    fun retryDownload(jobId: String) {
        if (!canStartDownloadNow()) return
        downloadEngine.retryJob(jobId)
    }

    /**
     * Smart Offline Sync: toggles Like, indexes streamed metadata so it ALWAYS appears in
     * Library -> Liked, and when Wi-Fi Auto-Download is enabled silently saves offline M4A.
     */
    fun toggleLikeWithSmartSync(track: LibraryTrack) {
        val nowLiked = libraryStore.toggleLike(track.videoId)
        if (nowLiked) {
            libraryStore.ensureStreamTrackIndexed(track)
        }
        if (nowLiked && libraryStore.settings.value.autoDownloadLikedOnWifi) {
            val alreadyOffline = libraryStore.findDownloadedAudio(track.videoId) != null
            if (!alreadyOffline && isOnUnmeteredWifi()) {
                downloadEngine.enqueueQuickAudio(
                    videoId = track.videoId,
                    title = track.title,
                    artist = track.artist,
                    thumbnailUrl = track.thumbnailUrl
                )
                VeloxLog.info("SmartSync", "Auto-queued liked track '${track.title}' on Wi-Fi", "WIFI_SYNC")
                showBanner("Wi-Fi Auto-Save -> ${track.title}")
            }
        }
    }

    fun syncAllLikedNow() {
        if (!canStartDownloadNow()) return
        val liked = libraryStore.likedIds.value
        if (liked.isEmpty()) {
            showBanner("No liked tracks")
            return
        }
        val knownTracks = (libraryStore.tracks.value + libraryStore.recentlyPlayed.value).associateBy { it.videoId }
        var queued = 0
        for (vid in liked) {
            if (libraryStore.findDownloadedAudio(vid) != null) continue
            val t = knownTracks[vid]
            downloadEngine.enqueueQuickAudio(
                videoId = vid,
                title = t?.title ?: "Track $vid",
                artist = t?.artist ?: "YouTube",
                thumbnailUrl = t?.thumbnailUrl ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
            )
            queued++
        }
        VeloxLog.info("SmartSync", "Manual liked sync queued $queued missing track(s)", "SYNC_LIKED")
        showBanner(if (queued > 0) "Syncing $queued liked track(s)" else "All liked tracks already offline")
    }

    fun isOnUnmeteredWifi(): Boolean {
        return try {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } catch (t: Throwable) {
            VeloxLog.warn("SmartSync", "Wi-Fi capability check failed", "NET_CHK", t)
            false
        }
    }

    // Native 5-Band Equalizer, Bass Boost, Loudness Normalization & Slowed/Pitch Controls
    fun setEqEnabled(enabled: Boolean) {
        libraryStore.updateSettings { it.copy(eqEnabled = enabled) }
        val s = libraryStore.settings.value
        VeloxAudioEffects.applySettings(s.eqEnabled, s.eqPreset, s.eqBandLevelsMb, s.bassBoostStrength, s.loudnessNormalizationEnabled)
    }

    fun setLoudnessNormalization(enabled: Boolean) {
        libraryStore.updateSettings { it.copy(loudnessNormalizationEnabled = enabled) }
        val s = libraryStore.settings.value
        VeloxAudioEffects.applySettings(s.eqEnabled, s.eqPreset, s.eqBandLevelsMb, s.bassBoostStrength, s.loudnessNormalizationEnabled)
    }

    fun setAudioMoodPreset(preset: AudioMoodPreset) {
        playerController.setAudioMoodPreset(preset)
    }

    fun selectEqPreset(preset: EqPresetId) {
        val cur = libraryStore.settings.value
        val live = VeloxAudioEffects.state.value
        val (bands, bass) = if (preset == EqPresetId.CUSTOM) {
            val savedBands = live.bandLevelsMb.ifEmpty { cur.eqBandLevelsMb }.take(5).let { b ->
                if (b.size == 5) b else b + List(5 - b.size) { 0 }
            }
            savedBands to live.bassBoostStrength
        } else {
            VeloxAudioEffects.presetCurveFor(preset)
        }
        VeloxAudioEffects.applySettings(true, preset, bands, bass, cur.loudnessNormalizationEnabled)
        eqPersistJob?.cancel()
        eqPersistJob = viewModelScope.launch(Dispatchers.IO) {
            libraryStore.updateSettings {
                it.copy(
                    eqEnabled = true,
                    eqPreset = preset,
                    eqBandLevelsMb = bands,
                    bassBoostStrength = bass
                )
            }
        }
    }

    fun updateEqBand(bandIndex: Int, levelMb: Int) {
        val cur = libraryStore.settings.value
        val live = VeloxAudioEffects.state.value
        val nextBands = live.bandLevelsMb.ifEmpty { cur.eqBandLevelsMb }.toMutableList()
        while (nextBands.size < 5) nextBands.add(0)
        if (bandIndex in 0..4) {
            nextBands[bandIndex] = VeloxAudioEffects.clampBandMb(levelMb)
        }
        val activeBass = live.bassBoostStrength
        // Apply immediately to DSP, debounce disk fsync off main thread for 120fps slider drag!
        VeloxAudioEffects.applySettings(true, EqPresetId.CUSTOM, nextBands, activeBass, cur.loudnessNormalizationEnabled)
        eqPersistJob?.cancel()
        eqPersistJob = viewModelScope.launch(Dispatchers.IO) {
            delay(250L)
            libraryStore.updateSettings {
                it.copy(
                    eqEnabled = true,
                    eqPreset = EqPresetId.CUSTOM,
                    eqBandLevelsMb = nextBands,
                    bassBoostStrength = activeBass
                )
            }
        }
    }

    fun updateBassBoost(strength: Int) {
        val clamped = VeloxAudioEffects.clampBassStrength(strength)
        val cur = libraryStore.settings.value
        val live = VeloxAudioEffects.state.value
        val activeBands = live.bandLevelsMb.ifEmpty { cur.eqBandLevelsMb }
        val activePreset = live.preset
        VeloxAudioEffects.applySettings(true, activePreset, activeBands, clamped, cur.loudnessNormalizationEnabled)
        eqPersistJob?.cancel()
        eqPersistJob = viewModelScope.launch(Dispatchers.IO) {
            delay(250L)
            libraryStore.updateSettings {
                it.copy(
                    eqEnabled = true,
                    eqPreset = activePreset,
                    eqBandLevelsMb = activeBands,
                    bassBoostStrength = clamped
                )
            }
        }
    }

    // Single-File Backup & Restore via Android Storage Access Framework
    fun exportBackupToUri(uri: Uri) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                try {
                    val payload = libraryStore.exportBackupJson()
                    app.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(payload.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("Cannot open output stream")
                    Result.success(payload.length)
                } catch (t: Throwable) {
                    VeloxLog.error("Backup", "Export failed", "EXPORT_ERR", t)
                    Result.failure(t)
                }
            }
            res.onSuccess { bytes ->
                showBanner("Backup saved (${bytes / 1024} KB)")
            }.onFailure { err ->
                showBanner("Backup failed: ${err.message}")
            }
        }
    }

    fun importBackupFromUri(uri: Uri) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                try {
                    val text = app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                        it.readText()
                    } ?: error("Cannot read backup file")
                    libraryStore.importBackupJson(text)
                } catch (t: Throwable) {
                    VeloxLog.error("Backup", "Import read failed", "IMPORT_ERR", t)
                    Result.failure(t)
                }
            }
            res.onSuccess { summary ->
                showBanner("Restored +${summary.addedLikes} likes, +${summary.addedPlaylists} playlists")
            }.onFailure { err ->
                showBanner("Restore failed: ${err.message}")
            }
        }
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

    fun loadLyricsForTrack(track: LibraryTrack) {
        if (track.videoId.isBlank()) return
        if (track.videoId == lastLyricsVideoId && (_lyrics.value != null || _isLoadingLyrics.value)) return
        lastLyricsVideoId = track.videoId
        lyricsJob?.cancel()
        _lyrics.value = null
        _isLoadingLyrics.value = true
        lyricsJob = viewModelScope.launch {
            val data = lyricsEngine.getLyrics(
                videoId = track.videoId,
                rawTitle = track.title,
                rawArtist = track.artist,
                durationSeconds = track.durationSeconds
            )
            if (lastLyricsVideoId == track.videoId) {
                _lyrics.value = data
                _isLoadingLyrics.value = false
            }
        }
    }

    fun clearBanner() {
        _statusBanner.value = ""
    }

    fun notifyUser(msg: String) {
        showBanner(msg)
    }

    fun saveLocalProfile(
        name: String,
        bio: String,
        statusBadge: String = libraryStore.settings.value.profileStatusBadge,
        avatarRingHex: String = libraryStore.settings.value.profileAvatarRingHex,
        markCompleted: Boolean = true
    ) {
        libraryStore.updateProfile(
            name = name,
            bio = bio,
            statusBadge = statusBadge,
            avatarRingHex = avatarRingHex,
            markCompleted = markCompleted
        )
        val s = libraryStore.settings.value
        val display = s.profileName.ifBlank { s.togetherDisplayName.ifBlank { "VELOX" } }
        togetherClient.updateProfile(display, s.profileBio, s.profileStatusBadge, s.profileAvatarRingHex, libraryStore.loadMiniAvatarBase64())
    }

    fun saveServerFromOnboarding(serverUrl: String, accessKey: String, displayName: String) {
        connectTogetherOnline(serverUrl, accessKey, displayName)
    }

    fun finishOnboarding() {
        libraryStore.skipProfileSetup()
        autoConnectTogetherIfConfigured()
    }

    fun skipProfileSetup() {
        libraryStore.skipProfileSetup()
        autoConnectTogetherIfConfigured()
    }

    fun pickProfileAvatar(uri: Uri, onDone: (String?) -> Unit = {}) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                libraryStore.saveProfileAvatarFromUri(app, uri)
            }
            res.onSuccess {
                val miniB64 = withContext(Dispatchers.IO) { libraryStore.loadMiniAvatarBase64() }
                val s = libraryStore.settings.value
                val display = s.profileName.ifBlank { s.togetherDisplayName.ifBlank { "VELOX" } }
                togetherClient.updateProfile(display, s.profileBio, s.profileStatusBadge, s.profileAvatarRingHex, miniB64)
                onDone(null)
            }.onFailure { err ->
                val msg = err.message ?: "Fotoğraf yüklenemedi"
                showBanner(msg)
                onDone(msg)
            }
        }
    }

    fun removeProfileAvatar() {
        libraryStore.clearProfileAvatar()
        val s = libraryStore.settings.value
        val display = s.profileName.ifBlank { s.togetherDisplayName.ifBlank { "VELOX" } }
        togetherClient.updateProfile(display, s.profileBio, s.profileStatusBadge, s.profileAvatarRingHex, "")
    }

    fun refreshStorageSummary() {
        viewModelScope.launch {
            val summary = withContext(Dispatchers.IO) {
                libraryStore.computeStorageSummary(listOf(app.cacheDir))
            }
            _storageSummary.value = summary
        }
    }

    fun clearCacheSafely() {
        val hasActiveDownloads = downloadEngine.jobs.value.any {
            it.state == DownloadState.DOWNLOADING ||
                it.state == DownloadState.EXTRACTING ||
                it.state == DownloadState.MUXING ||
                it.state == DownloadState.VERIFYING ||
                it.state == DownloadState.QUEUED
        }
        if (hasActiveDownloads || _updateDownloadProgress.value != null) {
            val isEn = libraryStore.settings.value.language == "en"
            showBanner(if (isEn) "Wait for active downloads to finish first" else "Önce aktif indirmelerin bitmesini bekle")
            return
        }
        viewModelScope.launch {
            val freed = withContext(Dispatchers.IO) {
                val bytes = libraryStore.clearNonMediaCaches(listOf(app.cacheDir))
                _storageSummary.value = libraryStore.computeStorageSummary(listOf(app.cacheDir))
                bytes
            }
            val msg = if (freed > 0L) {
                "${formatBytes(freed)} cache cleared"
            } else {
                "Cache already clean"
            }
            showBanner(msg)
        }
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
