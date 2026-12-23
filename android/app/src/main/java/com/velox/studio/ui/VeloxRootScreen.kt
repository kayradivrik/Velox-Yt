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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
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
import androidx.compose.ui.draw.clip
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
    val likedIds by viewModel.libraryStore.likedIds.collectAsState()
    val playlists by viewModel.libraryStore.playlists.collectAsState()
    val banner by viewModel.statusBanner.collectAsState()

    val strings = remember(settings.language) { stringsFor(settings.language) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showNowPlaying by remember { mutableStateOf(false) }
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
                    HorizontalDivider(color = pal.border, thickness = 1.dp)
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
                            icon = { Icon(Icons.Rounded.Search, contentDescription = strings.navSearch) },
                            label = { Text(strings.navSearch, fontSize = 11.sp) },
                            colors = itemColors
                        )
                        NavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = { Icon(Icons.Rounded.LibraryMusic, contentDescription = strings.navLibrary) },
                            label = { Text(strings.navLibrary, fontSize = 11.sp) },
                            colors = itemColors
                        )
                        NavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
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
                            label = { Text(strings.navDownloads, fontSize = 11.sp) },
                            colors = itemColors
                        )
                        NavigationBarItem(
                            selected = selectedTab == 3,
                            onClick = { selectedTab = 3 },
                            icon = { Icon(Icons.Rounded.Settings, contentDescription = strings.navSettings) },
                            label = { Text(strings.navSettings, fontSize = 11.sp) },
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
                    0 -> SearchScreen(viewModel = viewModel, strings = strings)
                    1 -> LibraryScreen(
                        viewModel = viewModel,
                        strings = strings,
                        onAddToPlaylist = { trackForPlaylistDialog = it }
                    )
                    2 -> DownloadsScreen(viewModel = viewModel, strings = strings)
                    3 -> SettingsScreen(viewModel = viewModel, strings = strings)
                }
            }
        }

        // Full-Screen Now Playing Sheet (Spotify-grade Studio Player)
        if (showNowPlaying && playback.currentTrack != null) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showNowPlaying = false },
                sheetState = sheetState,
                containerColor = pal.bgCanvas,
                dragHandle = null
            ) {
                NowPlayingSheet(
                    playback = playback,
                    isLiked = likedIds.contains(playback.currentTrack!!.videoId),
                    strings = strings,
                    onClose = { showNowPlaying = false },
                    onTogglePlay = { viewModel.playerController.togglePlayPause() },
                    onPrev = { viewModel.playerController.skipPrevious() },
                    onNext = { viewModel.playerController.skipNext() },
                    onSeek = { viewModel.playerController.seekTo(it) },
                    onVolumeChange = { viewModel.playerController.setVolume(it) },
                    onToggleShuffle = { viewModel.playerController.toggleShuffle() },
                    onCycleRepeat = { viewModel.playerController.cycleRepeatMode() },
                    onToggleLike = { viewModel.libraryStore.toggleLike(playback.currentTrack!!.videoId) },
                    onDownloadOffline = { viewModel.quickDownloadTrack(playback.currentTrack!!) },
                    onAddToPlaylist = { trackForPlaylistDialog = playback.currentTrack },
                    onSetSleepMinutes = { viewModel.playerController.setSleepTimerMinutes(it) }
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
                        selectedTab = 2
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
            .background(pal.bgSurface)
            .clickable { onExpand() }
    ) {
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp),
            color = pal.accentBg,
            trackColor = pal.border
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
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
                    .clip(RoundedCornerShape(8.dp))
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
    }
}

@Composable
private fun NowPlayingSheet(
    playback: PlaybackUiState,
    isLiked: Boolean,
    strings: UiStrings,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(pal.bgCanvas)
            .padding(horizontal = 24.dp, vertical = 20.dp)
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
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
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = null, tint = pal.textSecondary)
            }
        }

        Spacer(Modifier.height(12.dp))

        val coverModel: Any = track.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
            ?.let { File(it) } ?: track.thumbnailUrl
        AsyncImage(
            model = coverModel,
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(280.dp)
                .clip(RoundedCornerShape(18.dp))
                .border(1.dp, pal.border, RoundedCornerShape(18.dp))
                .background(pal.bgSurface)
        )

        Spacer(Modifier.height(24.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = pal.textPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = track.artist,
                    color = pal.textSecondary,
                    fontSize = 14.sp,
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
            IconButton(onClick = onToggleLike) {
                Icon(
                    imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = null,
                    tint = if (isLiked) pal.accentBg else pal.textSecondary
                )
            }
        }

        Spacer(Modifier.height(16.dp))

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
                fontSize = 12.sp
            )
            Text(
                text = formatDuration(durMs / 1000L),
                color = pal.textMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp
            )
        }

        Spacer(Modifier.height(14.dp))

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
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(pal.accentBg)
                    .clickable { onTogglePlay() },
                contentAlignment = Alignment.Center
            ) {
                if (playback.isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(26.dp),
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
            Spacer(Modifier.height(10.dp))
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

        Spacer(Modifier.height(12.dp))

        // Player Volume Control (persisted atomically with queue & seek state)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.VolumeUp,
                contentDescription = strings.volumeLabel,
                tint = pal.textMuted,
                modifier = Modifier.size(18.dp)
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
                fontSize = 11.sp
            )
        }

        Spacer(Modifier.height(14.dp))

        // Bottom Studio Action Pills: Offline Download | Add to Playlist | Sleep Timer
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val isOffline = track.isDownloaded
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(pal.bgSurface)
                    .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                    .clickable(enabled = !isOffline) { onDownloadOffline() }
                    .padding(vertical = 10.dp, horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (isOffline) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                    contentDescription = null,
                    tint = if (isOffline) pal.accentBg else pal.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isOffline) strings.savedOffline else strings.downloadOffline,
                    color = pal.textPrimary,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }

            IconButton(
                onClick = onAddToPlaylist,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(pal.bgSurface)
                    .border(1.dp, pal.border, RoundedCornerShape(10.dp))
            ) {
                Icon(Icons.Rounded.PlaylistAdd, contentDescription = null, tint = pal.textPrimary)
            }

            IconButton(
                onClick = { showSleepDialog = true },
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(pal.bgSurface)
                    .border(1.dp, pal.border, RoundedCornerShape(10.dp))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bedtime,
                    contentDescription = null,
                    tint = if (playback.sleepTimerRemainingSec > 0) pal.accentBg else pal.textPrimary
                )
            }
        }

        if (playback.sleepTimerRemainingSec > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "${strings.sleepTimer}: ${formatDuration(playback.sleepTimerRemainingSec.toLong())}",
                color = pal.accentBg,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp
            )
        }
        Spacer(Modifier.height(10.dp))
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
