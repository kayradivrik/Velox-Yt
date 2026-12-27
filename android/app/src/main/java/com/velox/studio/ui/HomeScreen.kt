package com.velox.studio.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.LibraryTrack
import com.velox.studio.data.SearchItem
import java.io.File
import java.util.Calendar

/**
 * Editorial VELOX Home / Discover screen:
 * Zero URL clutter — opens straight into Personalized Recommendations, Hero Spotlight,
 * Recently Played shelf, and 1-tap Mood Radio mixes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onOpenSearch: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenTogether: () -> Unit = {},
    onOpenConnect: () -> Unit = {},
    onOpenProfile: () -> Unit = {}
) {
    val pal = LocalVeloxPalette.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val playback by viewModel.playerController.state.collectAsState()
    val together by viewModel.togetherClient.state.collectAsState()
    val tracks by viewModel.libraryStore.tracks.collectAsState()
    val activeVideoId = playback.currentTrack?.videoId.orEmpty()
    val rawRecentlyPlayed by viewModel.libraryStore.recentlyPlayed.collectAsState()
    val recentlyPlayed = remember(rawRecentlyPlayed) {
        rawRecentlyPlayed.filter { !it.isVideo && YouTubeEngine.isLikelyMusicTrack(it.title, it.artist, it.durationSeconds) }
    }
    val selectedMoodId by viewModel.selectedMoodId.collectAsState()
    val discoverTracks by viewModel.discoverTracks.collectAsState()
    val isLoadingDiscover by viewModel.isLoadingDiscover.collectAsState()
    val discoverSubtitle by viewModel.discoverSubtitle.collectAsState()
    val discoverError by viewModel.discoverError.collectAsState()

    val downloadedIds = remember(tracks) {
        tracks.filter { !it.isVideo && !it.isMissing }.map { it.videoId }.toSet()
    }
    val isEnglish = settings.language == "en"
    val greeting = remember(isEnglish) { timeGreeting(isEnglish) }
    val displayGreeting = if (settings.profileName.isNotBlank()) "$greeting, ${settings.profileName}" else greeting

    PullToRefreshBox(
        isRefreshing = isLoadingDiscover,
        onRefresh = { viewModel.refreshDiscover() },
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgCanvas)
    ) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp)
    ) {
        // 1. Clean Flagship Greeting Header (Pull down anywhere to refresh!)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = displayGreeting,
                    color = pal.textPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.6).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 10.dp)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 1-Tap VELOX Connect (PC Remote & Continuity Handoff)
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (settings.lastConnectPcIp.isNotBlank()) Color(0x2222C55E) else pal.bgSurfaceElevated
                            )
                            .clickable { onOpenConnect() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Devices,
                            contentDescription = "VELOX Connect",
                            tint = if (settings.lastConnectPcIp.isNotBlank()) Color(0xFF4ADE80) else pal.textSecondary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    if (together.isInRoom) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(0x2222C55E))
                                .clickable { onOpenTogether() }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Group, null, tint = Color(0xFF4ADE80), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "${together.members.size}",
                                color = Color(0xFF4ADE80),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(pal.bgSurfaceElevated)
                                .clickable { onOpenTogether() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Group, contentDescription = strings.togetherTitle, tint = pal.textSecondary, modifier = Modifier.size(19.dp))
                        }
                    }
                    VeloxAvatar(
                        avatarPath = settings.profileAvatarPath,
                        displayName = settings.profileName,
                        size = 36.dp,
                        modifier = Modifier.clickable { onOpenProfile() }
                    )
                }
            }
        }

        // 2. Mood & Genre Tonal Pill Strip (borderless native feel)
        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(VeloxViewModel.MOOD_PRESETS, key = { it.id }) { preset ->
                    val active = selectedMoodId == preset.id
                    val label = if (isEnglish) preset.labelEn else preset.labelTr
                    Text(
                        text = label,
                        color = if (active) pal.accentFg else pal.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier
                            .veloxSpringPress(0.93f)
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (active) pal.accentBg else pal.bgSurfaceElevated)
                            .clickable { viewModel.selectMood(preset.id) }
                            .padding(horizontal = 15.dp, vertical = 8.dp)
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        // 3. Swiper.js 3D Coverflow Hero Carousel (Top 6 Recommended Songs with parallax & morphing dots!)
        if (discoverTracks.isNotEmpty() && !isLoadingDiscover) {
            item(key = "coverflow_${selectedMoodId}_${discoverTracks.first().videoId}") {
                VeloxCoverflowHeroCarousel(
                    items = discoverTracks,
                    eyebrow = if (selectedMoodId == "for_you") {
                        strings.recommendedForYou.uppercase()
                    } else {
                        val p = VeloxViewModel.MOOD_PRESETS.firstOrNull { it.id == selectedMoodId }
                        (if (isEnglish) p?.labelEn else p?.labelTr).orEmpty().uppercase()
                    },
                    downloadedIds = downloadedIds,
                    activeVideoId = activeVideoId,
                    isPlaying = playback.isPlaying,
                    strings = strings,
                    onPlay = { picked -> viewModel.playSearchItem(picked, discoverTracks) },
                    onDownload = { picked -> viewModel.quickDownloadAudio(picked) },
                    onAddQueue = { picked -> viewModel.addToQueueSearchItem(picked) }
                )
                Spacer(Modifier.height(22.dp))
            }
        }

        // 4. Recently Played Horizontal Album-Art Shelf
        if (recentlyPlayed.isNotEmpty()) {
            item {
                Column {
                    Text(
                        text = if (isEnglish) "Recently Played" else "Son Çalınanlar",
                        color = pal.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp,
                        modifier = Modifier.padding(horizontal = 18.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(recentlyPlayed.take(12), key = { it.videoId }) { recent ->
                            EditorialRecentCard(
                                track = recent,
                                onClick = { viewModel.playLibraryTrack(recent, recentlyPlayed) }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
            }
        }

        // 5. Recommended Songs Section Header + Play All / Download All
        item {
            Column(modifier = Modifier.padding(horizontal = 18.dp)) {
                val preset = VeloxViewModel.MOOD_PRESETS.firstOrNull { it.id == selectedMoodId }
                val secTitle = if (selectedMoodId == "for_you") {
                    strings.recommendedForYou
                } else {
                    if (isEnglish) preset?.labelEn.orEmpty() else preset?.labelTr.orEmpty()
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = secTitle,
                        color = pal.textPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (selectedMoodId == "for_you" && discoverSubtitle.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${strings.basedOnTrack}: $discoverSubtitle",
                            color = pal.textMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (discoverTracks.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .veloxSpringPress()
                                    .weight(1f)
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(pal.accentBg)
                                    .clickable { viewModel.playSearchItem(discoverTracks.first(), discoverTracks) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, tint = pal.accentFg, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(strings.playAll, color = pal.accentFg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                            }
                            Row(
                                modifier = Modifier
                                    .veloxSpringPress()
                                    .weight(1f)
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(pal.bgSurface)
                                    .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                                    .clickable { viewModel.downloadBatchAudio(discoverTracks, secTitle) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Rounded.Download, null, tint = pal.textPrimary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(strings.downloadAll, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        // 6. Loading / Offline / Borderless Editorial Track List
        when {
            isLoadingDiscover && discoverTracks.isEmpty() -> {
                item {
                    DiscoverSkeletonPlaceholder()
                }
            }
            discoverTracks.isEmpty() -> {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 20.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(pal.bgSurface)
                            .border(1.dp, pal.border, RoundedCornerShape(14.dp))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = discoverError.ifBlank { strings.offlineHomeHint },
                            color = pal.textSecondary,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = strings.retryBtn,
                                color = pal.accentFg,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(pal.accentBg)
                                    .clickable { viewModel.refreshDiscover() }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                            Text(
                                text = strings.navLibrary,
                                color = pal.textPrimary,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(pal.bgSurfaceElevated)
                                    .clickable { onOpenLibrary() }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
            else -> {
                val listTracks = if (discoverTracks.size > 1) discoverTracks.drop(1) else discoverTracks
                itemsIndexed(listTracks, key = { _, it -> it.videoId }) { idx, item ->
                    VeloxStaggeredReveal(index = idx, key = "${selectedMoodId}_${item.videoId}") {
                        Column {
                            EditorialTrackRow(
                                item = item,
                                isOffline = downloadedIds.contains(item.videoId),
                                isPlayingNow = activeVideoId.isNotBlank() && activeVideoId == item.videoId,
                                isAudioActive = playback.isPlaying,
                                onPlay = { viewModel.playSearchItem(item, discoverTracks) },
                                onAddQueue = { viewModel.addToQueueSearchItem(item) },
                                onQuickAudio = { viewModel.quickDownloadAudio(item) },
                                onInspect = { viewModel.inspectUrl(item.videoId) }
                            )
                            HorizontalDivider(
                                color = pal.border.copy(alpha = 0.45f),
                                thickness = 0.5.dp,
                                modifier = Modifier.padding(start = 82.dp, end = 18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun HeroSpotlightCard(
    item: SearchItem,
    eyebrow: String,
    isOffline: Boolean,
    strings: UiStrings,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onAddQueue: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val (cleanTitle, cleanArtist) = remember(item.title, item.artist) {
        LyricsEngine.cleanDisplayMetadata(item.title, item.artist)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
            .height(232.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(pal.bgSurface)
            .clickable { onPlay() }
    ) {
        AsyncImage(
            model = item.thumbnailUrl,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().scale(1.34f)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x1F09090B),
                            Color(0x8809090B),
                            Color(0xF209090B)
                        )
                    )
                )
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = eyebrow,
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.5.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0x8809090B))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
                if (item.durationText.isNotBlank()) {
                    Text(
                        text = item.durationText,
                        color = Color.White.copy(alpha = 0.85f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            }

            Column {
                Text(
                    text = cleanTitle,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 22.sp
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = cleanArtist,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(pal.accentBg)
                            .clickable { onPlay() }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = pal.accentFg, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.playNowBtn, color = pal.accentFg, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, softWrap = false)
                    }
                    Row(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0x55FFFFFF))
                            .clickable { onDownload() }
                            .padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isOffline) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (isOffline) strings.savedOfflineShort else "M4A",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(0x44FFFFFF))
                            .clickable { onAddQueue() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.QueueMusic, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorialRecentCard(
    track: LibraryTrack,
    onClick: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val (cleanTitle, cleanArtist) = remember(track.title, track.artist) {
        LyricsEngine.cleanDisplayMetadata(track.title, track.artist)
    }
    Column(
        modifier = Modifier
            .veloxSpringPress(0.95f)
            .width(124.dp)
            .clickable { onClick() }
    ) {
        val coverModel: Any = remember(track.localCoverPath, track.thumbnailUrl) {
            track.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
                ?.let { File(it) } ?: track.thumbnailUrl
        }
        Box(
            modifier = Modifier
                .size(124.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(pal.bgSurface)
        ) {
            AsyncImage(
                model = coverModel,
                contentDescription = cleanTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.34f)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(7.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(15.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = cleanTitle,
            color = pal.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = cleanArtist,
            color = pal.textMuted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Clean, borderless Apple-Music-grade track row used across Home, Search, and Similar sheets.
 */
@Composable
fun EditorialTrackRow(
    item: SearchItem,
    isOffline: Boolean,
    isPlayingNow: Boolean = false,
    isAudioActive: Boolean = true,
    showVideoBadge: Boolean = false,
    onPlay: () -> Unit,
    onAddQueue: () -> Unit,
    onQuickAudio: () -> Unit,
    onInspect: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val (cleanTitle, cleanArtist) = remember(item.title, item.artist) {
        LyricsEngine.cleanDisplayMetadata(item.title, item.artist)
    }
    Row(
        modifier = Modifier
            .veloxSpringPress(0.985f)
            .fillMaxWidth()
            .clickable { onPlay() }
            .padding(horizontal = 18.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(pal.bgSurface)
        ) {
            AsyncImage(
                model = item.thumbnailUrl,
                contentDescription = cleanTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.34f)
            )
            if (isPlayingNow) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.52f)),
                    contentAlignment = Alignment.Center
                ) {
                    VeloxLiveEqualizerBars(
                        isPlaying = isAudioActive,
                        color = pal.accentBg,
                        modifier = Modifier.size(width = 20.dp, height = 16.dp)
                    )
                }
            }
            if (showVideoBadge) {
                Text(
                    text = "VIDEO",
                    color = Color.White,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(3.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(pal.accentBg.copy(alpha = 0.90f))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            if (item.durationText.isNotBlank()) {
                Text(
                    text = item.durationText,
                    color = Color.White,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 8.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(3.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xCC09090B))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = cleanTitle,
                color = if (isPlayingNow) pal.accentBg else pal.textPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (item.viewCountText.isNotBlank()) "$cleanArtist · ${item.viewCountText}" else cleanArtist,
                color = pal.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onAddQueue, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Rounded.QueueMusic, null, tint = pal.textMuted, modifier = Modifier.size(18.dp))
        }
        IconButton(onClick = onQuickAudio, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = if (isOffline) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                contentDescription = null,
                tint = if (isOffline) pal.accentBg else pal.textSecondary,
                modifier = Modifier.size(19.dp)
            )
        }
        IconButton(onClick = onInspect, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Rounded.MoreVert, null, tint = pal.textMuted, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun DiscoverSkeletonPlaceholder() {
    val pal = LocalVeloxPalette.current
    val transition = rememberInfiniteTransition(label = "velox_skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse
        ),
        label = "skeleton_alpha"
    )
    val blockColor = pal.bgSurfaceElevated.copy(alpha = alpha)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(blockColor)
        )
        repeat(4) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(blockColor)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(blockColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.44f)
                            .height(11.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(blockColor.copy(alpha = alpha * 0.75f))
                    )
                }
            }
        }
    }
}

private fun timeGreeting(isEnglish: Boolean): String {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return if (isEnglish) {
        when (hour) {
            in 5..11 -> "Good Morning"
            in 12..17 -> "Good Afternoon"
            in 18..22 -> "Good Evening"
            else -> "Late Night"
        }
    } else {
        when (hour) {
            in 5..11 -> "Günaydın"
            in 12..17 -> "İyi Günler"
            in 18..22 -> "İyi Akşamlar"
            else -> "İyi Geceler"
        }
    }
}
