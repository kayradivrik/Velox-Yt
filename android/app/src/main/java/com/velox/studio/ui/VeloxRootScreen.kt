package com.velox.studio.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import coil.compose.AsyncImage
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

    val strings = remember(settings.language) { stringsFor(settings.language) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showNowPlaying by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showEqSheet by remember { mutableStateOf(false) }
    var showStatsSheet by remember { mutableStateOf(false) }
    var trackForPlaylistDialog by remember { mutableStateOf<LibraryTrack?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(banner) {
        if (banner.isNotBlank()) {
            snackbarHostState.showSnackbar(banner)
            viewModel.clearBanner()
        }
    }

    val activeDownloadCount = jobs.count {
        it.state == DownloadState.QUEUED || it.state == DownloadState.EXTRACTING ||
            it.state == DownloadState.DOWNLOADING || it.state == DownloadState.MUXING ||
            it.state == DownloadState.VERIFYING
    }

    VeloxTheme(themeId = settings.theme) {
        val pal = LocalVeloxPalette.current
        Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = pal.bgCanvas,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbarHostState) },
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
                            onExpand = { showNowPlaying = true },
                            onTogglePlay = { viewModel.playerController.togglePlayPause() },
                            onNext = { viewModel.playerController.skipNext() }
                        )
                    }
                    HorizontalDivider(color = pal.border.copy(alpha = 0.6f), thickness = 0.5.dp)
                    NavigationBar(
                        containerColor = pal.bgHeader,
                        tonalElevation = 0.dp
                    ) {
                        val itemColors = NavigationBarItemDefaults.colors(
                            selectedIconColor = pal.accentBg,
                            selectedTextColor = pal.textPrimary,
                            unselectedIconColor = pal.textMuted,
                            unselectedTextColor = pal.textMuted,
                            indicatorColor = pal.bgSurfaceElevated
                        )
                        NavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            icon = { Icon(Icons.Rounded.Home, contentDescription = strings.navDiscover) },
                            label = { Text(strings.navDiscover, fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                            colors = itemColors
                        )
                        NavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = { Icon(Icons.Rounded.Search, contentDescription = strings.navSearch) },
                            label = { Text(strings.navSearch, fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                            colors = itemColors
                        )
                        NavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            icon = { Icon(Icons.Rounded.LibraryMusic, contentDescription = strings.navLibrary) },
                            label = { Text(strings.navLibrary, fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                            colors = itemColors
                        )
                        NavigationBarItem(
                            selected = selectedTab == 3,
                            onClick = { selectedTab = 3 },
                            icon = {
                                BadgedBox(badge = {
                                    if (activeDownloadCount > 0) {
                                        Badge(
                                            containerColor = pal.accentBg,
                                            contentColor = pal.accentFg
                                        ) { Text("$activeDownloadCount") }
                                    }
                                }) {
                                    Icon(Icons.Rounded.Download, contentDescription = strings.navDownloads)
                                }
                            },
                            label = { Text(strings.navDownloads, fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                            colors = itemColors
                        )
                        NavigationBarItem(
                            selected = selectedTab == 4,
                            onClick = { selectedTab = 4 },
                            icon = { Icon(Icons.Rounded.Settings, contentDescription = strings.navSettings) },
                            label = { Text(strings.navSettings, fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                            colors = itemColors
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .statusBarsPadding()
            ) {
                when (selectedTab) {
                    0 -> HomeScreen(
                        viewModel = viewModel,
                        strings = strings,
                        onOpenSearch = { selectedTab = 1 },
                        onOpenLibrary = { selectedTab = 2 }
                    )
                    1 -> SearchScreen(viewModel = viewModel, strings = strings)
                    2 -> LibraryScreen(
                        viewModel = viewModel,
                        strings = strings,
                        onAddToPlaylist = { trackForPlaylistDialog = it },
                        onOpenStats = { showStatsSheet = true }
                    )
                    3 -> DownloadsScreen(viewModel = viewModel, strings = strings)
                    4 -> SettingsScreen(
                        viewModel = viewModel,
                        strings = strings,
                        onOpenEqualizer = { showEqSheet = true },
                        onOpenStats = { showStatsSheet = true }
                    )
                }
            }
        }

        // Full-Screen Now Playing Sheet (Responsive, Scroll-Safe Studio Player)
        if (showNowPlaying && playback.currentTrack != null) {
            val curTrack = playback.currentTrack!!
            val isOfflineReady = curTrack.isDownloaded || libraryTracks.any {
                it.videoId == curTrack.videoId && !it.isVideo && !it.isMissing
            }
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showNowPlaying = false },
                sheetState = sheetState,
                containerColor = pal.bgCanvas,
                dragHandle = null
            ) {
                NowPlayingSheet(
                    playback = playback,
                    isLiked = likedIds.contains(curTrack.videoId),
                    isOfflineReady = isOfflineReady,
                    autoplayEnabled = settings.autoplayRadioEnabled,
                    strings = strings,
                    onClose = { showNowPlaying = false },
                    onTogglePlay = { viewModel.playerController.togglePlayPause() },
                    onPrev = { viewModel.playerController.skipPrevious() },
                    onNext = { viewModel.playerController.skipNext() },
                    onSeek = { viewModel.playerController.seekTo(it) },
                    onVolumeChange = { viewModel.playerController.setVolume(it) },
                    onCycleSpeed = { viewModel.playerController.cyclePlaybackSpeed() },
                    onToggleAutoplay = { viewModel.setAutoplayRadio(!settings.autoplayRadioEnabled) },
                    onOpenQueueAndSimilar = { showQueueSheet = true },
                    onOpenEqualizer = { showEqSheet = true },
                    onToggleShuffle = { viewModel.playerController.toggleShuffle() },
                    onCycleRepeat = { viewModel.playerController.cycleRepeatMode() },
                    onToggleLike = { viewModel.toggleLikeWithSmartSync(curTrack) },
                    onDownloadOffline = { viewModel.quickDownloadTrack(curTrack) },
                    onAddToPlaylist = { trackForPlaylistDialog = curTrack },
                    onSetSleepMinutes = { viewModel.playerController.setSleepTimerMinutes(it) }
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

        // VELOX Wrapped Listening Stats Sheet
        if (showStatsSheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showStatsSheet = false },
                sheetState = sheetState,
                containerColor = pal.bgSurface
            ) {
                StatsSheet(
                    viewModel = viewModel,
                    strings = strings,
                    onDismiss = { showStatsSheet = false }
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
                        selectedTab = 3
                    },
                    onClose = { viewModel.dismissPlaylistInspector() }
                )
            }
        }

        // Format & Quality Inspector Sheet (for 1080p/4K/M4A & Share Sheet links)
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
                    onPickOption = { media, opt ->
                        viewModel.startOptionDownload(media, opt)
                        selectedTab = 3
                    },
                    onClose = { viewModel.dismissInspector() }
                )
            }
        }

        // Add-to-Playlist Picker Dialog
        trackForPlaylistDialog?.let { track ->
            AlertDialog(
                onDismissRequest = { trackForPlaylistDialog = null },
                containerColor = pal.bgSurface,
                titleContentColor = pal.textPrimary,
                textContentColor = pal.textSecondary,
                title = { Text(strings.addToPlaylist, fontWeight = FontWeight.SemiBold) },
                text = {
                    if (playlists.isEmpty()) {
                        Text(strings.noPlaylistsYet)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            playlists.forEach { pl ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(pal.bgSurfaceElevated)
                                        .clickable {
                                            viewModel.libraryStore.addTrackToPlaylist(pl.id, track.id)
                                            trackForPlaylistDialog = null
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = pl.name,
                                        color = pal.textPrimary,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${pl.trackIds.size}",
                                        color = pal.textMuted,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { trackForPlaylistDialog = null }) {
                        Text(strings.cancel, color = pal.accentBg)
                    }
                }
            )
        }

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
    onExpand: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val track = playback.currentTrack ?: return
    val progress = if (playback.durationMs > 0L) {
        (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(pal.bgSurfaceElevated)
            .border(1.dp, pal.border, RoundedCornerShape(14.dp))
            .clickable { onExpand() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val coverModel: Any = track.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
                ?.let { File(it) } ?: track.thumbnailUrl
            AsyncImage(
                model = coverModel,
                contentDescription = track.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(pal.bgInput)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = pal.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = track.artist,
                    color = pal.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (playback.isBuffering) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = pal.accentBg,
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
                .height(2.dp),
            color = pal.accentBg,
            trackColor = pal.border.copy(alpha = 0.5f)
        )
    }
}

@Composable
private fun NowPlayingSheet(
    playback: PlaybackUiState,
    isLiked: Boolean,
    isOfflineReady: Boolean,
    autoplayEnabled: Boolean,
    strings: UiStrings,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onCycleSpeed: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onOpenQueueAndSimilar: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleLike: () -> Unit,
    onDownloadOffline: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onSetSleepMinutes: (Int) -> Unit
) {
    val pal = LocalVeloxPalette.current
    val track = playback.currentTrack ?: return
    var showSleepDialog by remember { mutableStateOf(false) }
    val coverModel: Any = track.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
        ?.let { File(it) } ?: track.thumbnailUrl

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(pal.bgCanvas)
    ) {
        // Subtle Ambient Blurred Album Art Backdrop
        AsyncImage(
            model = coverModel,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(300.dp)
                .blur(56.dp)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            pal.bgCanvas.copy(alpha = 0.50f),
                            pal.bgCanvas.copy(alpha = 0.88f),
                            pal.bgCanvas
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Subtle Top Drag Indicator
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(pal.textMuted.copy(alpha = 0.4f))
            )
            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = strings.nowPlaying,
                    color = pal.textMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.5.sp
                )
                IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = pal.textSecondary)
                }
            }

            Spacer(Modifier.height(10.dp))

            // Responsive square cover art — fits every screen cleanly without pushing controls off-screen
            AsyncImage(
                model = coverModel,
                contentDescription = track.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .sizeIn(maxWidth = 256.dp, maxHeight = 256.dp)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .border(1.dp, pal.border.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
                    .background(pal.bgSurface)
            )

            Spacer(Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = pal.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 22.sp
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = track.artist,
                        color = pal.textSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (playback.audioSpecLabel.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = playback.audioSpecLabel,
                            color = pal.textMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = onToggleLike) {
                    Icon(
                        imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = if (isLiked) pal.accentBg else pal.textSecondary
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            val durMs = playback.durationMs.coerceAtLeast(1000L)
            val posFraction = (playback.positionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
            Slider(
                value = posFraction,
                onValueChange = { frac -> onSeek((frac * durMs).toLong()) },
                modifier = Modifier.fillMaxWidth(),
                colors = SliderDefaults.colors(
                    thumbColor = pal.accentBg,
                    activeTrackColor = pal.accentBg,
                    inactiveTrackColor = pal.border
                )
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatDuration(playback.positionMs / 1000L),
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Text(
                    text = formatDuration(durMs / 1000L),
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            }

            Spacer(Modifier.height(8.dp))

            // Primary Transport Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onToggleShuffle) {
                    Icon(
                        imageVector = Icons.Rounded.Shuffle,
                        contentDescription = null,
                        tint = if (playback.shuffleEnabled) pal.accentBg else pal.textMuted
                    )
                }
                IconButton(onClick = onPrev, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = null,
                        tint = pal.textPrimary,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(CircleShape)
                        .background(pal.accentBg)
                        .clickable { onTogglePlay() },
                    contentAlignment = Alignment.Center
                ) {
                    if (playback.isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = pal.accentFg,
                            strokeWidth = 2.5.dp
                        )
                    } else {
                        Icon(
                            imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = pal.accentFg,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }
                IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = null,
                        tint = pal.textPrimary,
                        modifier = Modifier.size(34.dp)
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
                        tint = if (playback.repeatMode != Player.REPEAT_MODE_OFF) pal.accentBg else pal.textMuted
                    )
                }
            }

            if (playback.playbackError.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = playback.playbackError,
                    color = pal.danger,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(pal.bgSurface)
                        .border(1.dp, pal.danger, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }

            Spacer(Modifier.height(8.dp))

            // Slim Volume Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.VolumeUp,
                    contentDescription = strings.volumeLabel,
                    tint = pal.textMuted,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Slider(
                    value = playback.volume,
                    onValueChange = onVolumeChange,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = pal.textPrimary,
                        activeTrackColor = pal.textPrimary,
                        inactiveTrackColor = pal.border
                    )
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${(playback.volume * 100).toInt()}%",
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
            }

            Spacer(Modifier.height(12.dp))

            // Uniform 44dp Studio Action Dock — Row 1 (Queue/Similar | Radio | Speed)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(pal.bgSurface)
                        .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                        .clickable { onOpenQueueAndSimilar() }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Rounded.QueueMusic, null, tint = pal.accentBg, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${strings.upNextTab} / ${strings.similarTracksTab}",
                        color = pal.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (autoplayEnabled) pal.accentBg else pal.bgSurface)
                        .border(
                            1.dp,
                            if (autoplayEnabled) pal.accentBg else pal.border,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { onToggleAutoplay() }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Rounded.Radio,
                        null,
                        tint = if (autoplayEnabled) pal.accentFg else pal.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (autoplayEnabled) strings.radioOn else strings.radioOff,
                        color = if (autoplayEnabled) pal.accentFg else pal.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Box(
                    modifier = Modifier
                        .width(48.dp)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(pal.bgSurface)
                        .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                        .clickable { onCycleSpeed() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${"%.2g".format(playback.playbackSpeed)}x",
                        color = pal.textPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Uniform 44dp Studio Action Dock — Row 2 (Offline Ready / Download | Add to Playlist | Sleep Timer)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isOfflineReady) pal.bgSurfaceElevated else pal.bgSurface)
                        .border(
                            1.dp,
                            if (isOfflineReady) pal.accentBg.copy(alpha = 0.55f) else pal.border,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable(enabled = !isOfflineReady) { onDownloadOffline() }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (isOfflineReady) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                        contentDescription = null,
                        tint = if (isOfflineReady) pal.accentBg else pal.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = if (isOfflineReady) strings.savedOffline else strings.downloadOffline,
                        color = pal.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(pal.bgSurface)
                        .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                        .clickable { onOpenEqualizer() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Equalizer,
                        contentDescription = strings.eqTitle,
                        tint = pal.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(pal.bgSurface)
                        .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                        .clickable { onAddToPlaylist() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.PlaylistAdd,
                        contentDescription = strings.addToPlaylist,
                        tint = pal.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(pal.bgSurface)
                        .border(
                            1.dp,
                            if (playback.sleepTimerRemainingSec > 0) pal.accentBg else pal.border,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { showSleepDialog = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bedtime,
                        contentDescription = strings.sleepTimer,
                        tint = if (playback.sleepTimerRemainingSec > 0) pal.accentBg else pal.textPrimary,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            if (playback.sleepTimerRemainingSec > 0) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "${strings.sleepTimer}: ${formatDuration(playback.sleepTimerRemainingSec.toLong())}",
                    color = pal.accentBg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showSleepDialog) {
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            containerColor = pal.bgSurface,
            titleContentColor = pal.textPrimary,
            title = { Text(strings.sleepTimer) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 15, 30, 45, 60).forEach { mins ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(pal.bgSurfaceElevated)
                                .clickable {
                                    onSetSleepMinutes(mins)
                                    showSleepDialog = false
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = if (mins == 0) strings.sleepOff else "$mins min",
                                color = pal.textPrimary
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSleepDialog = false }) {
                    Text(strings.cancel, color = pal.accentBg)
                }
            }
        )
    }
}

@Composable
private fun QualityInspectorSheet(
    inspector: InspectorState,
    strings: UiStrings,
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
        Text(
            text = strings.selectQuality,
            color = pal.textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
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
                Text(inspector.error, color = pal.danger, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = onClose) { Text(strings.cancel, color = pal.accentBg) }
            }
            inspector.media != null -> {
                val media = inspector.media
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = media.thumbnailUrl,
                        contentDescription = media.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(width = 92.dp, height = 54.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgInput)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = media.title,
                            color = pal.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${media.author} · ${formatDuration(media.durationSeconds)}",
                            color = pal.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                LazyColumn(
                    modifier = Modifier.height(320.dp),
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

@Composable
private fun QueueAndSimilarSheet(
    playback: PlaybackUiState,
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onClose: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val tracks by viewModel.libraryStore.tracks.collectAsState()
    val downloadedIds = tracks.filter { !it.isVideo && !it.isMissing }.map { it.videoId }.toSet()
    var tab by remember { mutableIntStateOf(1) } // Default to Similar / Recommended Songs!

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
            LazyColumn(
                modifier = Modifier.height(380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(playback.queue.indices.toList()) { idx ->
                    val item = playback.queue[idx]
                    val isCurrent = idx == playback.currentIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isCurrent) pal.bgSurfaceElevated else pal.bgCanvas)
                            .border(
                                1.dp,
                                if (isCurrent) pal.accentBg else pal.border,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { viewModel.playerController.playFromQueueIndex(idx) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isCurrent) "▶" else "${idx + 1}",
                            color = if (isCurrent) pal.accentBg else pal.textMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            modifier = Modifier.width(24.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                color = pal.textPrimary,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.artist,
                                color = pal.textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!isCurrent) {
                            IconButton(
                                onClick = { viewModel.playerController.removeFromQueue(idx) },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Rounded.Close, null, tint = pal.textMuted, modifier = Modifier.size(16.dp))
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
                Text(state.error, color = pal.danger, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onClose) { Text(strings.cancel, color = pal.accentBg) }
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
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .background(pal.bgCanvas)
                                .border(1.dp, pal.border, RoundedCornerShape(9.dp))
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AsyncImage(
                                model = item.thumbnailUrl,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 50.dp, height = 38.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(pal.bgInput)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    color = pal.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${item.artist} · ${item.durationText}",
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
