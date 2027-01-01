package com.velox.studio.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import com.velox.studio.core.LyricsData
import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.SupportHelper
import com.velox.studio.data.AudioMoodPreset
import com.velox.studio.data.DownloadState
import com.velox.studio.data.LibraryTrack
import com.velox.studio.player.PlaybackUiState
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VeloxRootScreen(viewModel: VeloxViewModel) {
    val settings by viewModel.libraryStore.settings.collectAsState()
    val playback by viewModel.playerController.state.collectAsState()
    val jobs by viewModel.downloadEngine.jobs.collectAsState()
    val inspector by viewModel.inspector.collectAsState()
    val playlistInspector by viewModel.playlistInspector.collectAsState()
    val likedIds by viewModel.libraryStore.likedIds.collectAsState()
    val libraryTracks by viewModel.libraryStore.tracks.collectAsState()
    val playlists by viewModel.libraryStore.playlists.collectAsState()
    val banner by viewModel.statusBanner.collectAsState()
    val splashFinished by viewModel.splashFinished.collectAsState()
    val lyrics by viewModel.lyrics.collectAsState()
    val isLoadingLyrics by viewModel.isLoadingLyrics.collectAsState()
    val together by viewModel.togetherClient.state.collectAsState()
    val floatingChatMessage by viewModel.floatingChatMessage.collectAsState()
    val floatingReactionEvent by viewModel.floatingReactionEvent.collectAsState()
    val remoteVideoSync by viewModel.remoteVideoSyncState.collectAsState()
    val isOnline by viewModel.isOnline.collectAsState()
    val pendingUndoDelete by viewModel.pendingUndoDelete.collectAsState()
    val dynamicAccentArgb by viewModel.dynamicAccentArgb.collectAsState()

    val strings = remember(settings.language) { stringsFor(settings.language) }
    val isEnglish = settings.language == "en"
    val rootContext = LocalContext.current
    val rootScope = rememberCoroutineScope()
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showNowPlaying by remember { mutableStateOf(false) }
    var showCarMode by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var queueSheetInitialTab by remember { mutableIntStateOf(1) }
    var showEqSheet by remember { mutableStateOf(false) }
    var showStatsSheet by remember { mutableStateOf(false) }
    var showTogetherSheet by remember { mutableStateOf(false) }
    var showTogetherChatSheet by remember { mutableStateOf(false) }
    var showConnectSheet by remember { mutableStateOf(false) }
    var showProfileSheet by remember { mutableStateOf(false) }
    var activeVideoRequest by remember { mutableStateOf<VideoPlayerRequest?>(null) }
    var artistStack by remember { mutableStateOf<List<String>>(emptyList()) }
    var trackForPlaylistDialog by remember { mutableStateOf<LibraryTrack?>(null) }

    fun openArtist(rawName: String) {
        val clean = LyricsEngine.cleanArtistName(rawName).ifBlank { rawName.trim() }
        if (clean.isBlank()) return
        if (artistStack.lastOrNull()?.equals(clean, ignoreCase = true) == true) return
        artistStack = artistStack + clean
    }

    LaunchedEffect(playback.currentTrack?.videoId, settings.dynamicCoverAccentEnabled) {
        playback.currentTrack?.let {
            viewModel.loadLyricsForTrack(it)
            viewModel.updateDynamicAccentForTrack(it)
        }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val openTogetherSignal by viewModel.openTogetherSignal.collectAsState()

    LaunchedEffect(openTogetherSignal) {
        if (openTogetherSignal > 0) {
            showTogetherSheet = true
            viewModel.consumeOpenTogetherSignal()
        }
    }

    LaunchedEffect(banner) {
        if (banner.isNotBlank()) {
            snackbarHostState.showSnackbar(banner)
            viewModel.clearBanner()
        }
    }

    // Accident-Proof 5-Second Undo Snackbar for Deleted Offline Songs/Videos
    LaunchedEffect(pendingUndoDelete?.id) {
        val evt = pendingUndoDelete ?: return@LaunchedEffect
        val msg = if (isEnglish) "Removed \"${evt.title}\"" else "\"${evt.title}\" silindi"
        val action = if (isEnglish) "Undo" else "Geri Al"
        val res = snackbarHostState.showSnackbar(
            message = msg,
            actionLabel = action,
            duration = SnackbarDuration.Long
        )
        if (res == SnackbarResult.ActionPerformed) {
            viewModel.undoLastTrackDelete()
        } else {
            viewModel.dismissUndoBanner()
        }
    }

    // Accident-Prevention Back Guard: returns to Discover from other tabs, requires double-back on Discover to exit!
    BackHandler(enabled = activeVideoRequest == null && !showCarMode && artistStack.isEmpty() && !showNowPlaying && splashFinished && settings.profileCompleted) {
        if (selectedTab != 0) {
            selectedTab = 0
        } else {
            val now = System.currentTimeMillis()
            if (now - lastBackPressMs < 2000L) {
                (rootContext as? Activity)?.finish()
            } else {
                lastBackPressMs = now
                rootScope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = if (isEnglish) "Press back again to exit" else "Çıkmak için tekrar geri basın",
                        duration = SnackbarDuration.Short
                    )
                }
            }
        }
    }

    val activeDownloadCount = jobs.count {
        it.state == DownloadState.QUEUED || it.state == DownloadState.EXTRACTING ||
            it.state == DownloadState.DOWNLOADING || it.state == DownloadState.MUXING ||
            it.state == DownloadState.VERIFYING
    }

    VeloxTheme(themeId = settings.theme) {
        val pal = LocalVeloxPalette.current
        val rootView = LocalView.current
        val adaptiveAccent by animateColorAsState(
            targetValue = if (settings.dynamicCoverAccentEnabled && dynamicAccentArgb != null) {
                Color(dynamicAccentArgb!!)
            } else {
                pal.accentBg
            },
            animationSpec = tween(durationMillis = 550),
            label = "velox_adaptive_accent"
        )
        Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = pal.bgCanvas,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(pal.bgHeader)
                        .navigationBarsPadding()
                ) {
                    if (playback.currentTrack != null) {
                        MiniPlayerBar(
                            playback = playback,
                            accentColor = adaptiveAccent,
                            onExpand = { showNowPlaying = true },
                            onTogglePlay = {
                                VeloxHaptics.tick(rootView)
                                viewModel.playerController.togglePlayPause()
                            },
                            onPrev = {
                                VeloxHaptics.tick(rootView)
                                viewModel.playerController.skipPrevious()
                            },
                            onNext = {
                                VeloxHaptics.tick(rootView)
                                viewModel.playerController.skipNext()
                            }
                        )
                    }
                    HorizontalDivider(color = pal.border.copy(alpha = 0.35f), thickness = 0.5.dp)
                    // Clean Spotify-grade flat bottom navigation bar (zero chunky Material3 pill ovals!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .background(pal.bgHeader),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val navItems = listOf(
                            Triple(0, Icons.Rounded.Home, strings.navDiscover),
                            Triple(1, Icons.Rounded.Search, strings.navSearch),
                            Triple(2, Icons.Rounded.LibraryMusic, strings.navLibrary),
                            Triple(3, Icons.Rounded.Download, strings.navDownloads),
                            Triple(4, Icons.Rounded.Settings, strings.navSettings)
                        )
                        navItems.forEach { (idx, icon, label) ->
                            val selected = selectedTab == idx
                            val tint = if (selected) pal.textPrimary else pal.textMuted
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        if (selectedTab != idx) VeloxHaptics.tick(rootView)
                                        selectedTab = idx
                                    }
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                if (idx == 3 && activeDownloadCount > 0) {
                                    BadgedBox(badge = {
                                        Badge(containerColor = pal.accentBg, contentColor = pal.accentFg) {
                                            Text("$activeDownloadCount")
                                        }
                                    }) {
                                        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(23.dp))
                                    }
                                } else {
                                    Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(23.dp))
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = label,
                                    color = tint,
                                    fontSize = 10.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .statusBarsPadding()
            ) {
                // Ultra-calm Offline Mode strip (disappears automatically when internet returns)
                if (!isOnline) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(pal.bgSurfaceElevated)
                            .clickable { selectedTab = 2 }
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isEnglish) "Offline · Saved songs are ready" else "Çevrimdışı · Kayıtlı şarkıların hazır",
                            color = pal.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (selectedTab != 2) {
                            Text(
                                text = strings.navLibrary,
                                color = pal.accentBg,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = { veloxTabTransition(initialState, targetState) },
                    label = "velox_tab_transition"
                ) { activeTab ->
                when (activeTab) {
                    0 -> HomeScreen(
                        viewModel = viewModel,
                        strings = strings,
                        onOpenSearch = { selectedTab = 1 },
                        onOpenLibrary = { selectedTab = 2 },
                        onOpenTogether = { showTogetherSheet = true },
                        onOpenConnect = { showConnectSheet = true },
                        onOpenProfile = { showProfileSheet = true }
                    )
                    1 -> SearchScreen(
                        viewModel = viewModel,
                        strings = strings,
                        onWatchVideo = { item ->
                            activeVideoRequest = VideoPlayerRequest(
                                videoId = item.videoId,
                                title = item.title,
                                artist = item.artist,
                                thumbnailUrl = item.thumbnailUrl,
                                initialPositionMs = 0L,
                                resumeAudioOnClose = false
                            )
                        }
                    )
                    2 -> LibraryScreen(
                        viewModel = viewModel,
                        strings = strings,
                        onAddToPlaylist = { trackForPlaylistDialog = it },
                        onOpenStats = { showStatsSheet = true },
                        onOpenVideo = { track ->
                            activeVideoRequest = VideoPlayerRequest(
                                videoId = track.videoId,
                                title = track.title,
                                artist = track.artist,
                                thumbnailUrl = track.thumbnailUrl,
                                localFilePath = track.localMediaPath,
                                mediaStoreUri = track.mediaStoreUri,
                                initialPositionMs = 0L,
                                resumeAudioOnClose = false
                            )
                        },
                        onOpenArtist = { artist -> openArtist(artist) }
                    )
                    3 -> DownloadsScreen(
                        viewModel = viewModel,
                        strings = strings,
                        onOpenVideo = { track ->
                            activeVideoRequest = VideoPlayerRequest(
                                videoId = track.videoId,
                                title = track.title,
                                artist = track.artist,
                                thumbnailUrl = track.thumbnailUrl,
                                localFilePath = track.localMediaPath,
                                mediaStoreUri = track.mediaStoreUri,
                                initialPositionMs = 0L,
                                resumeAudioOnClose = false
                            )
                        }
                    )
                    4 -> SettingsScreen(
                        viewModel = viewModel,
                        strings = strings,
                        onOpenEqualizer = { showEqSheet = true },
                        onOpenStats = { showStatsSheet = true },
                        onOpenProfile = { showProfileSheet = true }
                    )
                }
                }
                }
            }
        }

        // Full-Screen YouTube-Music-Grade Now Playing Sheet
        if (showNowPlaying && playback.currentTrack != null) {
            val curTrack = playback.currentTrack!!
            val isOfflineReady = curTrack.isDownloaded || libraryTracks.any {
                it.videoId == curTrack.videoId && !it.isVideo && it.isDownloaded
            }
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showNowPlaying = false },
                sheetState = sheetState,
                containerColor = Color(0xFF0A0A0D),
                dragHandle = null
            ) {
                NowPlayingSheet(
                    playback = playback,
                    lyrics = lyrics,
                    isLoadingLyrics = isLoadingLyrics,
                    isLiked = likedIds.contains(curTrack.videoId),
                    isOfflineReady = isOfflineReady,
                    autoplayEnabled = settings.autoplayRadioEnabled,
                    loudnessEnabled = settings.loudnessNormalizationEnabled,
                    isEnglish = isEnglish,
                    accentColor = adaptiveAccent,
                    animatedGlowEnabled = settings.animatedPlayerGlowEnabled,
                    togetherActive = together.isInRoom,
                    togetherCount = together.members.size,
                    strings = strings,
                    onClose = { showNowPlaying = false },
                    onOpenCarMode = {
                        showNowPlaying = false
                        showCarMode = true
                    },
                    onShareLyricsCard = { lines ->
                        viewModel.shareLyricsCard(curTrack, lines)
                    },
                    onOpenArtist = { artist ->
                        showNowPlaying = false
                        openArtist(artist)
                    },
                    onToggleLoudness = {
                        VeloxHaptics.tick(rootView)
                        viewModel.setLoudnessNormalization(it)
                    },
                    onSelectAudioMood = { mood ->
                        VeloxHaptics.tick(rootView)
                        viewModel.setAudioMoodPreset(mood)
                    },
                    onTogglePlay = {
                        VeloxHaptics.tick(rootView)
                        viewModel.playerController.togglePlayPause()
                    },
                    onPrev = {
                        VeloxHaptics.tick(rootView)
                        viewModel.playerController.skipPrevious()
                    },
                    onNext = {
                        VeloxHaptics.tick(rootView)
                        viewModel.playerController.skipNext()
                    },
                    onSeek = { viewModel.playerController.seekTo(it) },
                    onVolumeChange = { viewModel.playerController.setVolume(it) },
                    onCycleSpeed = {
                        VeloxHaptics.tick(rootView)
                        viewModel.playerController.cyclePlaybackSpeed()
                    },
                    onToggleAutoplay = {
                        VeloxHaptics.tick(rootView)
                        viewModel.setAutoplayRadio(!settings.autoplayRadioEnabled)
                    },
                    onOpenQueue = {
                        queueSheetInitialTab = 0
                        showQueueSheet = true
                    },
                    onOpenSimilar = {
                        queueSheetInitialTab = 1
                        showQueueSheet = true
                    },
                    onOpenEqualizer = { showEqSheet = true },
                    onOpenTogether = { showTogetherSheet = true },
                    unreadChatCount = together.unreadChatCount,
                    onOpenTogetherChat = { showTogetherChatSheet = true },
                    onWatchVideo = {
                        VeloxHaptics.tick(rootView)
                        val offlineVid = libraryTracks.firstOrNull {
                            it.videoId == curTrack.videoId && it.isVideo && !it.isMissing
                        }
                        showNowPlaying = false
                        activeVideoRequest = VideoPlayerRequest(
                            videoId = curTrack.videoId,
                            title = curTrack.title,
                            artist = curTrack.artist,
                            thumbnailUrl = curTrack.thumbnailUrl,
                            localFilePath = offlineVid?.localMediaPath.orEmpty(),
                            mediaStoreUri = offlineVid?.mediaStoreUri.orEmpty(),
                            initialPositionMs = playback.positionMs,
                            resumeAudioOnClose = true
                        )
                    },
                    onToggleShuffle = {
                        VeloxHaptics.tick(rootView)
                        viewModel.playerController.toggleShuffle()
                    },
                    onCycleRepeat = {
                        VeloxHaptics.tick(rootView)
                        viewModel.playerController.cycleRepeatMode()
                    },
                    onToggleLike = {
                        VeloxHaptics.confirm(rootView)
                        viewModel.toggleLikeWithSmartSync(curTrack)
                    },
                    onDownloadOffline = {
                        VeloxHaptics.confirm(rootView)
                        viewModel.quickDownloadTrack(curTrack)
                    },
                    onAddToPlaylist = { trackForPlaylistDialog = curTrack },
                    onSetSleepMinutes = {
                        VeloxHaptics.tick(rootView)
                        viewModel.playerController.setSleepTimerMinutes(it)
                    },
                    onSetSleepEndOfTrack = {
                        VeloxHaptics.tick(rootView)
                        viewModel.playerController.setSleepAtEndOfTrack(true)
                    },
                    onOpenConnect = {
                        showNowPlaying = false
                        showConnectSheet = true
                    }
                )
            }
        }

        // Up-Next Queue + Live YouTube Similar Songs Radio Sheet
        if (showQueueSheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showQueueSheet = false },
                sheetState = sheetState,
                containerColor = pal.bgSurface
            ) {
                QueueAndSimilarSheet(
                    playback = playback,
                    viewModel = viewModel,
                    initialTab = queueSheetInitialTab,
                    strings = strings,
                    onClose = { showQueueSheet = false }
                )
            }
        }

        // Native 5-Band Equalizer & Bass Boost Sheet
        if (showEqSheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showEqSheet = false },
                sheetState = sheetState,
                containerColor = pal.bgSurface
            ) {
                EqualizerSheet(viewModel = viewModel, strings = strings)
            }
        }

        // VELOX Wrapped Listening Stats Sheet (Original Frosted Glass Canvas)
        if (showStatsSheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showStatsSheet = false },
                sheetState = sheetState,
                containerColor = Color(0xFF0A0A0E)
            ) {
                StatsSheet(
                    viewModel = viewModel,
                    strings = strings,
                    onDismiss = { showStatsSheet = false }
                )
            }
        }

        // VELOX Together (Birlikte Dinle) Real-Time Sync Sheet
        if (showTogetherSheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showTogetherSheet = false },
                sheetState = sheetState,
                containerColor = pal.bgSurface
            ) {
                TogetherSheet(viewModel = viewModel, strings = strings)
            }
        }

        // VELOX Together Live Room Chat Sheet (over Now Playing music screen)
        if (showTogetherChatSheet && together.isInRoom) {
            val chatSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showTogetherChatSheet = false },
                sheetState = chatSheetState,
                containerColor = pal.bgSurface
            ) {
                TogetherChatSheetContent(
                    roomCode = together.roomCode,
                    memberCount = together.members.size.coerceAtLeast(1),
                    messages = together.chatMessages,
                    myClientId = together.myClientId,
                    isTurkish = !isEnglish,
                    members = together.members,
                    onSendMessage = { viewModel.togetherClient.sendChatMessage(it) },
                    onSendReaction = { viewModel.triggerLocalReaction(it) },
                    onMarkRead = { viewModel.togetherClient.markChatRead() }
                )
            }
        }

        // Watch Together Auto-Open: when partner starts a synced YouTube video in the room, open Video Player!
        var openedVideoFromWatchTogether by remember { mutableStateOf(false) }
        var dismissedWatchTogetherVideoId by remember { mutableStateOf("") }
        LaunchedEffect(remoteVideoSync, together.isInRoom) {
            val pair = remoteVideoSync
            if (together.isInRoom && pair != null && pair.first.isVideoMode && pair.first.videoId.length == 11) {
                val (remote, offsetMs) = pair
                if (remote.videoId == dismissedWatchTogetherVideoId) return@LaunchedEffect
                val expectedPos = com.velox.studio.player.TogetherSyncClient.computeExpectedPositionMs(
                    basePosMs = remote.positionMs,
                    isPlaying = remote.isPlaying,
                    updatedAtServerTimeMs = remote.updatedAtServerTimeMs,
                    localNowMs = System.currentTimeMillis(),
                    clockOffsetMs = offsetMs
                )
                if (activeVideoRequest?.videoId != remote.videoId) {
                    showNowPlaying = false
                    openedVideoFromWatchTogether = true
                    activeVideoRequest = VideoPlayerRequest(
                        videoId = remote.videoId,
                        title = remote.title,
                        artist = remote.artist,
                        thumbnailUrl = remote.thumbnailUrl,
                        initialPositionMs = expectedPos,
                        resumeAudioOnClose = false
                    )
                }
            } else {
                dismissedWatchTogetherVideoId = ""
                if (openedVideoFromWatchTogether && pair == null && activeVideoRequest != null) {
                    openedVideoFromWatchTogether = false
                    activeVideoRequest = null
                }
            }
        }

        // VELOX Connect (PC Remote Control, 1-Tap Handoff & Local File Transfer)
        if (showConnectSheet) {
            LanSyncSheet(
                viewModel = viewModel,
                isTr = !isEnglish,
                onDismiss = { showConnectSheet = false }
            )
        }

        // Local Profile Edit Sheet (100% On-Device)
        if (showProfileSheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showProfileSheet = false },
                sheetState = sheetState,
                containerColor = pal.bgSurface
            ) {
                ProfileEditSheet(
                    viewModel = viewModel,
                    strings = strings,
                    onOpenTogether = {
                        showProfileSheet = false
                        showTogetherSheet = true
                    },
                    onDismiss = { showProfileSheet = false }
                )
            }
        }

        // YouTube Playlist Import Sheet (Play All + Batch Offline Download!)
        if (playlistInspector.visible) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { viewModel.dismissPlaylistInspector() },
                sheetState = sheetState,
                containerColor = pal.bgSurface
            ) {
                PlaylistImportSheet(
                    state = playlistInspector,
                    strings = strings,
                    onPlayAll = { pl ->
                        if (pl.items.isNotEmpty()) {
                            viewModel.playSearchItem(pl.items.first(), pl.items)
                            viewModel.dismissPlaylistInspector()
                        }
                    },
                    onDownloadAll = { pl ->
                        viewModel.downloadBatchAudio(pl.items, pl.title)
                        viewModel.dismissPlaylistInspector()
                        artistStack = emptyList()
                        selectedTab = 3
                    },
                    onClose = { viewModel.dismissPlaylistInspector() }
                )
            }
        }

        // Format & Quality Inspector Sheet (YouTube, SoundCloud, Bandcamp, X, Reddit, TikTok, MP4/HLS, Web)
        if (inspector.visible) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { viewModel.dismissInspector() },
                sheetState = sheetState,
                containerColor = pal.bgSurface
            ) {
                QualityInspectorSheet(
                    inspector = inspector,
                    strings = strings,
                    onWatchNow = { media ->
                        viewModel.dismissInspector()
                        activeVideoRequest = VideoPlayerRequest(
                            videoId = media.videoId,
                            title = media.title,
                            artist = media.author,
                            thumbnailUrl = media.thumbnailUrl,
                            sourceUrl = media.sourceUrl,
                            initialPositionMs = 0L,
                            resumeAudioOnClose = false
                        )
                    },
                    onPlayAudio = { media ->
                        viewModel.playExtractedAudio(media)
                        viewModel.dismissInspector()
                    },
                    onPickOption = { media, opt ->
                        viewModel.startOptionDownload(media, opt)
                        artistStack = emptyList()
                        selectedTab = 3
                    },
                    onClose = { viewModel.dismissInspector() }
                )
            }
        }

        // Sleek Bottom Sheet: Add-to-Playlist Picker
        trackForPlaylistDialog?.let { track ->
            val plSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { trackForPlaylistDialog = null },
                sheetState = plSheetState,
                containerColor = pal.bgSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                        .navigationBarsPadding()
                ) {
                    Text(
                        text = strings.addToPlaylist,
                        color = pal.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    if (playlists.isEmpty()) {
                        Text(
                            text = strings.noPlaylistsYet,
                            color = pal.textMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 18.dp)
                        )
                    } else {
                        playlists.forEachIndexed { idx, pl ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        VeloxHaptics.confirm(rootView)
                                        val indexed = viewModel.libraryStore.ensureStreamTrackIndexed(track)
                                        viewModel.libraryStore.addTrackToPlaylist(pl.id, indexed.id)
                                        trackForPlaylistDialog = null
                                    }
                                    .padding(horizontal = 6.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.QueueMusic, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = pl.name,
                                    color = pal.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${pl.trackIds.size}",
                                    color = pal.textMuted,
                                    fontSize = 13.sp
                                )
                            }
                            if (idx < playlists.lastIndex) {
                                HorizontalDivider(color = pal.border.copy(alpha = 0.45f), thickness = 0.5.dp)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }

        // Live Incoming Friend Room Invite Bottom Sheet (1-Tap Join!)
        together.pendingInvite?.let { inv ->
            val inviteSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { viewModel.togetherClient.dismissPendingInvite() },
                sheetState = inviteSheetState,
                containerColor = pal.bgSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 10.dp)
                        .navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box {
                            VeloxAvatar(
                                avatarPath = "",
                                displayName = inv.fromName,
                                ringHex = inv.fromAvatarRingHex,
                                size = 48.dp,
                                showBorder = false
                            )
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .align(Alignment.BottomEnd)
                                    .clip(CircleShape)
                                    .background(Color(0xFF22C55E))
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = inv.fromName,
                                color = pal.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildString {
                                    append(if (isEnglish) "Invited you to listen together" else "Seni birlikte dinlemeye davet etti")
                                    if (inv.fromStatusBadge.isNotBlank()) append(" · ${inv.fromStatusBadge}")
                                },
                                color = pal.textSecondary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (inv.trackTitle.isNotBlank()) {
                        Text(
                            text = "♪ ${inv.trackTitle}",
                            color = Color(0xFF4ADE80),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(pal.bgCanvas)
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(pal.bgSurfaceElevated)
                                .clickable { viewModel.togetherClient.dismissPendingInvite() },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(strings.cancel, color = pal.textSecondary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1.3f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(pal.accentBg)
                                .clickable {
                                    VeloxHaptics.confirm(rootView)
                                    viewModel.togetherClient.acceptPendingInvite()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isEnglish) "Join & Listen" else "Katıl ve Dinle",
                                color = pal.accentFg,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }

        // Editorial Full-Screen Artist Profile Overlay (with multi-hop Back Stack!)
        artistStack.lastOrNull()?.let { currentArtist ->
            ArtistProfileScreen(
                artistName = currentArtist,
                viewModel = viewModel,
                strings = strings,
                onOpenRelatedArtist = { nextArtist -> openArtist(nextArtist) },
                onOpenReleasePlaylist = { playlistUrl -> viewModel.inspectPlaylist(playlistUrl) },
                onBack = {
                    artistStack = if (artistStack.size > 1) artistStack.dropLast(1) else emptyList()
                }
            )
        }

        // High-Contrast Oversized Drive / Car Mode Overlay
        if (showCarMode) {
            CarModeScreen(
                viewModel = viewModel,
                strings = strings,
                accentColor = adaptiveAccent,
                onClose = { showCarMode = false }
            )
        }

        // Full-Screen Native Media3 In-App Video Player (Portrait Theater + Immersive Landscape + PiP)
        activeVideoRequest?.let { vidReq ->
            VeloxVideoPlayerScreen(
                request = vidReq,
                viewModel = viewModel,
                strings = strings,
                onSwitchRequest = { nextReq -> activeVideoRequest = nextReq },
                onDownloadVideo = { vid ->
                    activeVideoRequest = null
                    viewModel.inspectUrl(vid)
                },
                onClose = { lastPos, wasPlaying ->
                    val shouldResumeAudio = vidReq.resumeAudioOnClose
                    if (openedVideoFromWatchTogether) {
                        dismissedWatchTogetherVideoId = vidReq.videoId
                        openedVideoFromWatchTogether = false
                    }
                    activeVideoRequest = null
                    if (shouldResumeAudio) {
                        viewModel.playerController.resumeAtPosition(lastPos, shouldPlay = wasPlaying)
                    }
                }
            )
        }

        // First-launch 100% Local Profile Onboarding (shown once after splash)
        if (splashFinished && !settings.profileCompleted) {
            ProfileSetupScreen(viewModel = viewModel, strings = strings)
        }

        // Top-level SnackbarHost so banners & Undo stay visible above Artist/CarMode/Video/Onboarding overlays!
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        )

        // Floating Room Chat Pill + Rising Reaction Particles (always visible above Music & Video!)
        TogetherFloatingChatToast(
            message = floatingChatMessage,
            members = together.members,
            visible = together.isInRoom && !showTogetherChatSheet,
            onTapOpenChat = {
                viewModel.dismissFloatingChat()
                showTogetherChatSheet = true
            },
            modifier = Modifier.align(Alignment.TopCenter)
        )
        TogetherFloatingReactionBurst(
            reactionEvent = floatingReactionEvent,
            modifier = Modifier.align(Alignment.BottomEnd)
        )

        // Precision VELOX Launch Intro Animation (runs once per cold launch while Home pre-fetches)
        if (!splashFinished) {
            VeloxSplashOverlay(onFinished = { viewModel.markSplashFinished() })
        }
        }
    }
}

@Composable
private fun MiniPlayerBar(
    playback: PlaybackUiState,
    accentColor: Color,
    onExpand: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val track = playback.currentTrack ?: return
    val progress = if (playback.durationMs > 0L) {
        (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    val smoothDragX by animateFloatAsState(
        targetValue = (dragOffsetX * 0.34f).coerceIn(-64f, 64f),
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "mini_drag_x"
    )
    val latestPrev by rememberUpdatedState(onPrev)
    val latestNext by rememberUpdatedState(onNext)

    val coverModel: Any = remember(track.localCoverPath, track.thumbnailUrl) {
        track.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
            ?.let { File(it) } ?: track.thumbnailUrl
    }
    val (miniTitle, miniArtist) = remember(track.title, track.artist) {
        LyricsEngine.cleanDisplayMetadata(track.title, track.artist)
    }

    Box(
        modifier = Modifier
            .veloxSpringPress(0.985f)
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .graphicsLayer { translationX = smoothDragX }
            .clip(RoundedCornerShape(16.dp))
            .background(pal.bgSurfaceElevated)
            .pointerInput(track.videoId) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (dragOffsetX < -90f) {
                            latestNext()
                        } else if (dragOffsetX > 90f) {
                            latestPrev()
                        }
                        dragOffsetX = 0f
                    },
                    onDragCancel = { dragOffsetX = 0f },
                    onHorizontalDrag = { _, dragAmount -> dragOffsetX += dragAmount }
                )
            }
            .clickable { onExpand() }
    ) {
        // Subtle ambient cover color tint (dark themes only so light theme stays crisp)
        if (pal.isDark) {
            AsyncImage(
                model = coverModel,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .scale(1.5f)
                    .blur(32.dp)
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(pal.bgSurfaceElevated.copy(alpha = 0.80f))
            )
        }
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(pal.bgInput)
                ) {
                    AsyncImage(
                        model = coverModel,
                        contentDescription = miniTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .scale(1.34f)
                    )
                    if (playback.isPlaying) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.36f)),
                            contentAlignment = Alignment.Center
                        ) {
                            VeloxLiveEqualizerBars(
                                isPlaying = true,
                                color = accentColor,
                                modifier = Modifier.size(width = 16.dp, height = 13.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = miniTitle,
                        color = pal.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = miniArtist,
                        color = pal.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (playback.isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = accentColor,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                } else {
                    IconButton(onClick = onTogglePlay) {
                        Icon(
                            imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = pal.textPrimary
                        )
                    }
                }
                IconButton(onClick = onNext) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = null,
                        tint = pal.textSecondary
                    )
                }
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp),
                color = accentColor,
                trackColor = pal.textPrimary.copy(alpha = 0.12f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NowPlayingSheet(
    playback: PlaybackUiState,
    lyrics: LyricsData?,
    isLoadingLyrics: Boolean,
    isLiked: Boolean,
    isOfflineReady: Boolean,
    autoplayEnabled: Boolean,
    loudnessEnabled: Boolean,
    isEnglish: Boolean,
    accentColor: Color,
    animatedGlowEnabled: Boolean = true,
    togetherActive: Boolean,
    togetherCount: Int,
    strings: UiStrings,
    onClose: () -> Unit,
    onOpenCarMode: () -> Unit,
    onShareLyricsCard: (List<String>) -> Unit,
    onOpenArtist: (String) -> Unit,
    onToggleLoudness: (Boolean) -> Unit,
    onSelectAudioMood: (AudioMoodPreset) -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onCycleSpeed: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSimilar: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenTogether: () -> Unit,
    unreadChatCount: Int = 0,
    onOpenTogetherChat: () -> Unit = {},
    onWatchVideo: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleLike: () -> Unit,
    onDownloadOffline: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onSetSleepMinutes: (Int) -> Unit,
    onSetSleepEndOfTrack: () -> Unit,
    onOpenConnect: () -> Unit = {}
) {
    val pal = LocalVeloxPalette.current
    val track = playback.currentTrack ?: return
    var showLyricsInline by remember { mutableStateOf(false) }
    var showMoreOptions by remember { mutableStateOf(false) }
    var showSleepDialog by remember { mutableStateOf(false) }

    val coverModel: Any = remember(track.localCoverPath, track.thumbnailUrl) {
        track.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
            ?.let { File(it) } ?: track.thumbnailUrl
    }
    val (cleanTitle, cleanArtist) = remember(track.title, track.artist) {
        LyricsEngine.cleanDisplayMetadata(track.title, track.artist)
    }
    val pillBg = Color.White.copy(alpha = 0.11f)
    val activePillBg = Color.White.copy(alpha = 0.22f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0D))
    ) {
        // Full-Screen Seamless Ambient Blurred Cover Backdrop
        AsyncImage(
            model = coverModel,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .scale(1.28f)
                .blur(80.dp)
        )
        // Apple Music-inspired ultra-soft breathing Ambient Mesh Glow (only inside Now Playing!)
        if (animatedGlowEnabled) {
            val glowColor by animateColorAsState(
                targetValue = accentColor,
                animationSpec = tween(900),
                label = "ambient_glow_color"
            )
            val glowAlpha by animateFloatAsState(
                targetValue = if (playback.isPlaying) 1f else 0.42f,
                animationSpec = tween(700),
                label = "ambient_glow_alpha"
            )
            val inf = rememberInfiniteTransition(label = "apple_ambient_mesh")
            val phase1 by inf.animateFloat(
                initialValue = 0f,
                targetValue = (Math.PI * 2.0).toFloat(),
                animationSpec = infiniteRepeatable(tween(15_000, easing = LinearEasing), RepeatMode.Restart),
                label = "mesh_p1"
            )
            val phase2 by inf.animateFloat(
                initialValue = 0f,
                targetValue = (Math.PI * 2.0).toFloat(),
                animationSpec = infiniteRepeatable(tween(22_000, easing = LinearEasing), RepeatMode.Restart),
                label = "mesh_p2"
            )
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val c1 = androidx.compose.ui.geometry.Offset(
                    x = w * (0.28f + 0.18f * kotlin.math.cos(phase1)),
                    y = h * (0.26f + 0.12f * kotlin.math.sin(phase1))
                )
                val c2 = androidx.compose.ui.geometry.Offset(
                    x = w * (0.74f + 0.16f * kotlin.math.sin(phase2)),
                    y = h * (0.64f + 0.14f * kotlin.math.cos(phase2))
                )
                val c3 = androidx.compose.ui.geometry.Offset(
                    x = w * (0.50f + 0.20f * kotlin.math.cos(phase2 * 0.8f)),
                    y = h * (0.45f + 0.15f * kotlin.math.sin(phase1 * 0.7f))
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glowColor.copy(alpha = 0.26f * glowAlpha), Color.Transparent),
                        center = c1,
                        radius = w * 0.85f
                    ),
                    radius = w * 0.85f,
                    center = c1
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glowColor.copy(alpha = 0.20f * glowAlpha), Color.Transparent),
                        center = c2,
                        radius = w * 0.90f
                    ),
                    radius = w * 0.90f,
                    center = c2
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.06f * glowAlpha), Color.Transparent),
                        center = c3,
                        radius = w * 0.70f
                    ),
                    radius = w * 0.70f,
                    center = c3
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x880A0B10),
                            Color(0xBD0A0B10),
                            Color(0xEE08090D)
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(6.dp))

            // 1. Sleek YouTube-Music-Style Top Bar: [⌄]   [ Şarkı | Video | Sözler ]   [EQ] [⋮]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }

                // Segmented Song | Video | Lyrics Pill Switcher (guaranteed single-line even on 320dp phones)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.35f))
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.musicTabLabel,
                        color = if (!showLyricsInline) Color.White else Color.White.copy(alpha = 0.55f),
                        fontSize = 11.sp,
                        fontWeight = if (!showLyricsInline) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(17.dp))
                            .background(if (!showLyricsInline) Color.White.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable { showLyricsInline = false }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                    if (track.videoId.length == 11) {
                        Text(
                            text = strings.videoTabLabel,
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(17.dp))
                                .clickable { onWatchVideo() }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                    Text(
                        text = strings.lyricsLabel,
                        color = if (showLyricsInline) Color.White else Color.White.copy(alpha = 0.55f),
                        fontSize = 11.sp,
                        fontWeight = if (showLyricsInline) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(17.dp))
                            .background(if (showLyricsInline) Color.White.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable { showLyricsInline = true }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onOpenCarMode, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DirectionsCar,
                            contentDescription = "Drive Mode",
                            tint = Color.White.copy(alpha = 0.88f),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(onClick = onOpenEqualizer, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Equalizer,
                            contentDescription = strings.eqTitle,
                            tint = Color.White.copy(alpha = 0.9f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = { showMoreOptions = true }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.9f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 2. Main Stage: Mathematically Bounded 1:1 Artwork OR Live Synced Karaoke Lyrics
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                if (showLyricsInline) {
                    SyncedLyricsView(
                        lyrics = lyrics,
                        isLoading = isLoadingLyrics,
                        positionMs = playback.positionMs,
                        onSeekToMs = onSeek,
                        emptyText = strings.noLyricsFound,
                        instrumentalText = strings.instrumentalTrack,
                        isEnglish = isEnglish,
                        onShareLyricsCard = onShareLyricsCard,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val artSide = minOf(maxWidth, maxHeight, 336.dp)
                    VeloxSwipeableArtworkStage(
                        trackKey = track.videoId,
                        coverModel = coverModel,
                        title = cleanTitle,
                        isPlaying = playback.isPlaying,
                        accentColor = accentColor,
                        artSide = artSide,
                        onPrev = onPrev,
                        onNext = onNext
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // 3. Bold Editorial Title + Clean Artist (stripped VEVO / - Topic / duplicate prefix)
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = cleanTitle,
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    letterSpacing = (-0.3).sp
                )
                Spacer(Modifier.height(3.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenArtist(cleanArtist) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = cleanArtist,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.45f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // 4. Single Sleek Translucent Pill Strip (Zero heavy boxes, exact YouTube Music ergonomics!)
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    TranslucentActionPill(
                        icon = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        label = if (isLiked) strings.likedLabel else strings.likeLabel,
                        active = isLiked,
                        bg = if (isLiked) activePillBg else pillBg,
                        iconTint = if (isLiked) Color(0xFFEF4444) else Color.White,
                        onClick = onToggleLike
                    )
                }
                item {
                    TranslucentActionPill(
                        icon = Icons.Rounded.FormatQuote,
                        label = strings.lyricsLabel,
                        active = showLyricsInline,
                        bg = if (showLyricsInline) activePillBg else pillBg,
                        iconTint = Color.White,
                        onClick = { showLyricsInline = !showLyricsInline }
                    )
                }
                item {
                    TranslucentActionPill(
                        icon = if (isOfflineReady) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                        label = if (isOfflineReady) strings.savedOfflineShort else strings.downloadShortLabel,
                        active = isOfflineReady,
                        bg = if (isOfflineReady) activePillBg else pillBg,
                        iconTint = if (isOfflineReady) Color(0xFF4ADE80) else Color.White,
                        onClick = { if (!isOfflineReady) onDownloadOffline() }
                    )
                }
                item {
                    TranslucentActionPill(
                        icon = Icons.Rounded.Group,
                        label = if (togetherActive) "${strings.togetherPillShort} ($togetherCount)" else strings.togetherPillShort,
                        active = togetherActive,
                        bg = if (togetherActive) Color(0x4422C55E) else pillBg,
                        iconTint = if (togetherActive) Color(0xFF4ADE80) else Color.White,
                        onClick = onOpenTogether
                    )
                }
                if (togetherActive) {
                    item {
                        val chatLabel = when {
                            unreadChatCount > 0 -> if (isEnglish) "Chat ($unreadChatCount)" else "Sohbet ($unreadChatCount)"
                            else -> if (isEnglish) "Chat" else "Sohbet"
                        }
                        TranslucentActionPill(
                            icon = Icons.Rounded.ChatBubbleOutline,
                            label = chatLabel,
                            active = unreadChatCount > 0,
                            bg = if (unreadChatCount > 0) accentColor.copy(alpha = 0.45f) else pillBg,
                            iconTint = Color.White,
                            onClick = onOpenTogetherChat
                        )
                    }
                }
                item {
                    TranslucentActionPill(
                        icon = Icons.Rounded.PlaylistAdd,
                        label = strings.addListShortLabel,
                        active = false,
                        bg = pillBg,
                        iconTint = Color.White,
                        onClick = onAddToPlaylist
                    )
                }
                item {
                    TranslucentActionPill(
                        icon = Icons.Rounded.Radio,
                        label = if (autoplayEnabled) strings.radioOn else strings.radioOff,
                        active = autoplayEnabled,
                        bg = if (autoplayEnabled) activePillBg else pillBg,
                        iconTint = if (autoplayEnabled) Color.White else Color.White.copy(alpha = 0.6f),
                        onClick = onToggleAutoplay
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // 5. Razor-Thin 3dp Seek Bar with Adaptive Cover Accent!
            val durMs = playback.durationMs.coerceAtLeast(1000L)
            val posFraction = (playback.positionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
            VeloxSeekBar(
                progress = posFraction,
                onSeekFraction = { frac -> onSeek((frac * durMs).toLong()) },
                activeColor = accentColor,
                trackColor = Color.White.copy(alpha = 0.22f)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatDuration(playback.positionMs / 1000L),
                    color = Color.White.copy(alpha = 0.62f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Text(
                    text = formatDuration(durMs / 1000L),
                    color = Color.White.copy(alpha = 0.62f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            }

            Spacer(Modifier.height(10.dp))

            // 6. Clean Flagship Transport Row (Large Pure White Center Play/Pause!)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onToggleShuffle) {
                    Icon(
                        imageVector = Icons.Rounded.Shuffle,
                        contentDescription = null,
                        tint = if (playback.shuffleEnabled) Color.White else Color.White.copy(alpha = 0.45f),
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(onClick = onPrev, modifier = Modifier.size(50.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(36.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable { onTogglePlay() },
                    contentAlignment = Alignment.Center
                ) {
                    if (playback.isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            color = Color(0xFF0A0A0D),
                            strokeWidth = 2.5.dp
                        )
                    } else {
                        Icon(
                            imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color(0xFF0A0A0D),
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
                IconButton(onClick = onNext, modifier = Modifier.size(50.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(36.dp)
                    )
                }
                IconButton(onClick = onCycleRepeat) {
                    Icon(
                        imageVector = if (playback.repeatMode == Player.REPEAT_MODE_ONE) {
                            Icons.Rounded.RepeatOne
                        } else {
                            Icons.Rounded.Repeat
                        },
                        contentDescription = null,
                        tint = if (playback.repeatMode != Player.REPEAT_MODE_OFF) Color.White else Color.White.copy(alpha = 0.45f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            if (playback.playbackError.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = playback.playbackError,
                    color = Color(0xFFFCA5A5),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0x44DC2626))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            Spacer(Modifier.height(18.dp))

            // 7. Minimalist Bottom YouTube-Music Dock: SIRADAKİ · SÖZLER · BENZERLER
            Box(
                modifier = Modifier
                    .width(34.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.25f))
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.upNextTab.uppercase(),
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenQueue() }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
                Text(
                    text = strings.lyricsLabel.uppercase(),
                    color = if (showLyricsInline) Color.White else Color.White.copy(alpha = 0.78f),
                    fontSize = 12.sp,
                    fontWeight = if (showLyricsInline) FontWeight.Bold else FontWeight.SemiBold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showLyricsInline = !showLyricsInline }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
                Text(
                    text = strings.similarTracksTab.uppercase(),
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenSimilar() }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
                IconButton(
                    onClick = onOpenConnect,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Devices,
                        contentDescription = "VELOX Connect",
                        tint = Color.White.copy(alpha = 0.84f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    // Sleek Bottom Sheet: Secondary Player Options (Volume, Speed, Sleep Timer)
    if (showMoreOptions) {
        val optSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showMoreOptions = false },
            sheetState = optSheetState,
            containerColor = pal.bgSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.playerOptionsTitle,
                        color = pal.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (playback.audioSpecLabel.isNotBlank()) {
                        Text(
                            text = playback.audioSpecLabel,
                            color = pal.textMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                // App Volume
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(strings.volumeLabel, color = pal.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("${(playback.volume * 100).toInt()}%", color = pal.textMuted, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    VeloxSeekBar(
                        progress = playback.volume,
                        onSeekFraction = onVolumeChange,
                        activeColor = pal.accentBg,
                        trackColor = pal.border
                    )
                }

                HorizontalDivider(color = pal.border.copy(alpha = 0.45f), thickness = 0.5.dp)

                // Go to Artist Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            showMoreOptions = false
                            onOpenArtist(cleanArtist)
                        }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Person, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = if (isEnglish) "Go to Artist · $cleanArtist" else "Sanatçıya Git · $cleanArtist",
                        color = pal.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(Icons.Rounded.ChevronRight, null, tint = pal.textMuted, modifier = Modifier.size(18.dp))
                }

                HorizontalDivider(color = pal.border.copy(alpha = 0.45f), thickness = 0.5.dp)

                // Night / Slowed / Nightcore Atmosphere Mood Strip
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isEnglish) "Sound Atmosphere" else "Ses Modu",
                            color = pal.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (loudnessEnabled) {
                                if (isEnglish) "Normalize ON" else "Ses Denge AÇIK"
                            } else {
                                if (isEnglish) "Normalize OFF" else "Ses Denge KAPALI"
                            },
                            color = if (loudnessEnabled) pal.accentBg else pal.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (loudnessEnabled) pal.accentBg.copy(alpha = 0.14f) else pal.bgSurfaceElevated)
                                .clickable { onToggleLoudness(!loudnessEnabled) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(AudioMoodPreset.entries) { mood ->
                            val active = playback.audioMoodPreset == mood
                            Text(
                                text = if (isEnglish) mood.labelEn else mood.labelTr,
                                color = if (active) pal.accentFg else pal.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (active) pal.accentBg else pal.bgSurfaceElevated)
                                    .clickable { onSelectAudioMood(mood) }
                                    .padding(horizontal = 13.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = pal.border.copy(alpha = 0.45f), thickness = 0.5.dp)

                // Speed Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onCycleSpeed() }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.playbackSpeedLabel,
                        color = pal.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${"%.2g".format(playback.playbackSpeed)}x",
                        color = pal.accentBg,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                HorizontalDivider(color = pal.border.copy(alpha = 0.45f), thickness = 0.5.dp)

                // Sleep Timer Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            showMoreOptions = false
                            showSleepDialog = true
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Bedtime, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = strings.sleepTimer,
                        color = pal.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = when {
                            playback.sleepAtEndOfTrack -> strings.sleepEndOfTrack
                            playback.sleepTimerRemainingSec > 0 -> formatDuration(playback.sleepTimerRemainingSec.toLong())
                            else -> strings.sleepOff
                        },
                        color = if (playback.sleepAtEndOfTrack || playback.sleepTimerRemainingSec > 0) pal.accentBg else pal.textMuted,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.ChevronRight, null, tint = pal.textMuted, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    // Sleek Bottom Sheet: Sleep Timer Picker (clean borderless rows + Checkmark!)
    if (showSleepDialog) {
        val sleepSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSleepDialog = false },
            sheetState = sleepSheetState,
            containerColor = pal.bgSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .navigationBarsPadding()
            ) {
                Text(
                    text = strings.sleepTimer,
                    color = pal.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 12.dp)
                )

                val sleepChoices: List<Triple<String, Boolean, () -> Unit>> = listOf(
                    Triple(strings.sleepEndOfTrack, playback.sleepAtEndOfTrack) { onSetSleepEndOfTrack() },
                    Triple("15 min", !playback.sleepAtEndOfTrack && playback.sleepTimerRemainingSec in 1..900) { onSetSleepMinutes(15) },
                    Triple("30 min", !playback.sleepAtEndOfTrack && playback.sleepTimerRemainingSec in 901..1800) { onSetSleepMinutes(30) },
                    Triple("45 min", !playback.sleepAtEndOfTrack && playback.sleepTimerRemainingSec in 1801..2700) { onSetSleepMinutes(45) },
                    Triple("60 min", !playback.sleepAtEndOfTrack && playback.sleepTimerRemainingSec > 2700) { onSetSleepMinutes(60) },
                    Triple(strings.sleepOff, !playback.sleepAtEndOfTrack && playback.sleepTimerRemainingSec == 0) { onSetSleepMinutes(0) }
                )

                sleepChoices.forEachIndexed { idx, (label, active, action) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                action()
                                showSleepDialog = false
                            }
                            .padding(horizontal = 6.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            color = if (active) pal.accentBg else pal.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.weight(1f)
                        )
                        if (active) {
                            Icon(Icons.Rounded.Check, null, tint = pal.accentBg, modifier = Modifier.size(20.dp))
                        }
                    }
                    if (idx < sleepChoices.lastIndex) {
                        HorizontalDivider(color = pal.border.copy(alpha = 0.45f), thickness = 0.5.dp)
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun TranslucentActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    bg: Color,
    iconTint: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .height(38.dp)
            .clip(RoundedCornerShape(19.dp))
            .background(bg)
            .clickable { onClick() }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun QualityInspectorSheet(
    inspector: InspectorState,
    strings: UiStrings,
    onWatchNow: (com.velox.studio.data.ExtractedMedia) -> Unit,
    onPlayAudio: (com.velox.studio.data.ExtractedMedia) -> Unit,
    onPickOption: (com.velox.studio.data.ExtractedMedia, com.velox.studio.data.QualityOption) -> Unit,
    onClose: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.selectQuality,
                color = pal.textPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            inspector.media?.let { m ->
                val hasVideo = m.formats.any { it.hasVideo }
                val canStreamAudio = !hasVideo && (m.bestAudio != null || m.formats.any { it.hasAudio })
                if (hasVideo || canStreamAudio) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(pal.accentBg)
                            .clickable { if (hasVideo) onWatchNow(m) else onPlayAudio(m) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = pal.accentFg, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (hasVideo) strings.watchNowBtn else strings.playNowBtn,
                            color = pal.accentFg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        when {
            inspector.loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = pal.accentBg)
                        Spacer(Modifier.height(12.dp))
                        Text(strings.resolvingStreams, color = pal.textSecondary, fontSize = 13.sp)
                    }
                }
            }
            inspector.error.isNotBlank() -> {
                val ctx = LocalContext.current
                Text(inspector.error, color = pal.danger, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(onClick = {
                        SupportHelper.sendDeveloperEmail(
                            context = ctx,
                            subject = "[VELOX Extraction Error]",
                            errorMessage = inspector.error
                        )
                    }) {
                        Text(strings.reportToDev, color = pal.danger, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = onClose) { Text(strings.cancel, color = pal.accentBg) }
                }
            }
            inspector.media != null -> {
                val media = inspector.media
                val (cleanMediaTitle, cleanMediaAuthor) = remember(media.title, media.author) {
                    LyricsEngine.cleanDisplayMetadata(media.title, media.author)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 92.dp, height = 54.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgInput)
                    ) {
                        AsyncImage(
                            model = media.thumbnailUrl,
                            contentDescription = cleanMediaTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .scale(1.34f)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = cleanMediaTitle,
                            color = pal.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "$cleanMediaAuthor · ${formatDuration(media.durationSeconds)}",
                            color = pal.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(media.qualityOptions) { opt ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.bgSurfaceElevated)
                                .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                                .clickable { onPickOption(media, opt) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = opt.label,
                                        color = pal.textPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp
                                    )
                                    if (opt.badge.isNotBlank()) {
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = opt.badge,
                                            color = pal.badgeFg,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(pal.badgeBg)
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                val codecDesc = if (opt.isAudioOnly) {
                                    "${opt.container.uppercase()} · ${opt.audioCodec}"
                                } else {
                                    "${opt.container.uppercase()} · ${opt.videoCodec} + ${opt.audioCodec} · ${opt.fps}fps"
                                }
                                Text(
                                    text = codecDesc,
                                    color = pal.textSecondary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                            }
                            Text(
                                text = formatBytes(opt.estimatedBytes),
                                color = pal.textPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueAndSimilarSheet(
    playback: PlaybackUiState,
    viewModel: VeloxViewModel,
    initialTab: Int,
    strings: UiStrings,
    onClose: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val tracks by viewModel.libraryStore.tracks.collectAsState()
    val downloadedIds = remember(tracks) {
        tracks.filter { !it.isVideo && it.isDownloaded }.map { it.videoId }.toSet()
    }
    var tab by remember(initialTab) { mutableIntStateOf(initialTab) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                0 to "${strings.upNextTab} (${playback.queue.size})",
                1 to "${strings.similarTracksTab} (${playback.recommendedTracks.size})"
            ).forEach { (idx, label) ->
                val active = tab == idx
                Text(
                    text = label,
                    color = if (active) pal.accentFg else pal.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) pal.accentBg else pal.bgSurfaceElevated)
                        .border(1.dp, if (active) pal.accentBg else pal.border, RoundedCornerShape(8.dp))
                        .clickable { tab = idx }
                        .padding(vertical = 9.dp, horizontal = 10.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Close, null, tint = pal.textSecondary)
            }
        }

        Spacer(Modifier.height(12.dp))

        if (tab == 0) {
            val queueView = LocalView.current
            if (playback.queue.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        text = strings.clearLogs,
                        color = pal.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                VeloxHaptics.remove(queueView)
                                viewModel.playerController.clearUpcomingQueue()
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.height(380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = playback.queue.mapIndexed { i, t -> i to t },
                    key = { (i, t) -> "${i}_${t.id}_${t.videoId}" }
                ) { (idx, item) ->
                    val isCurrent = idx == playback.currentIndex
                    val (cleanTitle, cleanArtist) = remember(item.title, item.artist) {
                        LyricsEngine.cleanDisplayMetadata(item.title, item.artist)
                    }
                    val thumbModel: Any = remember(item.localCoverPath, item.thumbnailUrl) {
                        item.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
                            ?.let { File(it) } ?: item.thumbnailUrl
                    }
                    val latestIsCurrent by rememberUpdatedState(isCurrent)
                    val latestIdx by rememberUpdatedState(idx)
                    val dismissState = rememberSwipeToDismissBoxState(
                        confirmValueChange = { value ->
                            if (value == SwipeToDismissBoxValue.EndToStart && !latestIsCurrent) {
                                VeloxHaptics.remove(queueView)
                                viewModel.playerController.removeFromQueue(latestIdx)
                                true
                            } else {
                                false
                            }
                        }
                    )
                    SwipeToDismissBox(
                        state = dismissState,
                        enableDismissFromStartToEnd = false,
                        enableDismissFromEndToStart = !isCurrent,
                        backgroundContent = {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(pal.danger.copy(alpha = 0.85f))
                                    .padding(horizontal = 18.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = strings.delete,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isCurrent) pal.accentBg.copy(alpha = 0.14f) else pal.bgSurfaceElevated)
                                .clickable { viewModel.playerController.playFromQueueIndex(idx) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(pal.bgInput)
                            ) {
                                AsyncImage(
                                    model = thumbModel,
                                    contentDescription = cleanTitle,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .scale(1.34f)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cleanTitle,
                                    color = if (isCurrent) pal.accentBg else pal.textPrimary,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = cleanArtist,
                                    color = pal.textSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (playback.queue.size > 1) {
                                IconButton(
                                    onClick = {
                                        VeloxHaptics.tick(queueView)
                                        viewModel.playerController.moveQueueItem(idx, idx - 1)
                                    },
                                    enabled = idx > 0,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.KeyboardArrowUp,
                                        contentDescription = "Move up",
                                        tint = if (idx > 0) pal.textSecondary else pal.textMuted.copy(alpha = 0.25f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        VeloxHaptics.tick(queueView)
                                        viewModel.playerController.moveQueueItem(idx, idx + 1)
                                    },
                                    enabled = idx < playback.queue.lastIndex,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = "Move down",
                                        tint = if (idx < playback.queue.lastIndex) pal.textSecondary else pal.textMuted.copy(alpha = 0.25f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            if (!isCurrent) {
                                IconButton(
                                    onClick = {
                                        VeloxHaptics.remove(queueView)
                                        viewModel.playerController.removeFromQueue(idx)
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Rounded.Close, null, tint = pal.textMuted, modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                    }
                }
            }
        } else {
            if (playback.isLoadingRecommendations && playback.recommendedTracks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = pal.accentBg)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.height(380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(playback.recommendedTracks, key = { it.videoId }) { rec ->
                        EditorialTrackRow(
                            item = rec,
                            isOffline = downloadedIds.contains(rec.videoId),
                            onPlay = {
                                viewModel.playSearchItem(rec, playback.recommendedTracks)
                            },
                            onAddQueue = { viewModel.addToQueueSearchItem(rec) },
                            onQuickAudio = { viewModel.quickDownloadAudio(rec) },
                            onInspect = { viewModel.inspectUrl(rec.videoId) }
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PlaylistImportSheet(
    state: PlaylistInspectorState,
    strings: UiStrings,
    onPlayAll: (com.velox.studio.data.ExtractedPlaylist) -> Unit,
    onDownloadAll: (com.velox.studio.data.ExtractedPlaylist) -> Unit,
    onClose: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .navigationBarsPadding()
    ) {
        Text(
            text = strings.playlistImportTitle,
            color = pal.textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(10.dp))

        when {
            state.loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = pal.accentBg)
                        Spacer(Modifier.height(10.dp))
                        Text(strings.resolvingPlaylist, color = pal.textSecondary, fontSize = 13.sp)
                    }
                }
            }
            state.error.isNotBlank() -> {
                val ctx = LocalContext.current
                Text(state.error, color = pal.danger, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(onClick = {
                        SupportHelper.sendDeveloperEmail(
                            context = ctx,
                            subject = "[VELOX Playlist Error]",
                            errorMessage = state.error
                        )
                    }) {
                        Text(strings.reportToDev, color = pal.danger, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = onClose) { Text(strings.cancel, color = pal.accentBg) }
                }
            }
            state.playlist != null -> {
                val pl = state.playlist
                Text(
                    text = pl.title,
                    color = pal.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${pl.items.size} tracks${if (pl.author.isNotBlank()) " · ${pl.author}" else ""}",
                    color = pal.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.accentBg)
                            .clickable { onPlayAll(pl) }
                            .padding(vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = pal.accentFg, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(strings.playAll, color = pal.accentFg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.bgSurfaceElevated)
                            .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                            .clickable { onDownloadAll(pl) }
                            .padding(vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Download, null, tint = pal.textPrimary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(strings.downloadAll, color = pal.textPrimary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    modifier = Modifier.height(300.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(pl.items, key = { it.videoId }) { item ->
                        val (cleanPlTitle, cleanPlArtist) = remember(item.title, item.artist) {
                            LyricsEngine.cleanDisplayMetadata(item.title, item.artist)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.bgSurfaceElevated)
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(pal.bgInput)
                            ) {
                                AsyncImage(
                                    model = item.thumbnailUrl,
                                    contentDescription = cleanPlTitle,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .scale(1.34f)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cleanPlTitle,
                                    color = pal.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$cleanPlArtist · ${item.durationText}",
                                    color = pal.textMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
