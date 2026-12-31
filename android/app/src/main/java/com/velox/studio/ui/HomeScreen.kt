package com.velox.studio.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
 * Pure Spotify-Grade VELOX Home Screen:
 * - Clean avatar + mood pills top bar (zero downloader clutter)
 * - Spotify 2x3 compact quick-access grid (Liked + Recent / Top Picks)
 * - Borderless 144dp square-art horizontal shelves (zero video-style timestamp overlays!)
 * - Sleek single-menu Spotify track rows (48dp art, clean artist + compact duration, single overflow menu)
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
    val friends by viewModel.libraryStore.friends.collectAsState()
    val likedIds by viewModel.libraryStore.likedIds.collectAsState()
    val friendNickMap = remember(friends) { friends.associate { it.veloxId to it.nickname } }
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
        tracks.filter { !it.isVideo && it.isDownloaded }.map { it.videoId }.toSet()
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
            contentPadding = PaddingValues(bottom = 104.dp)
        ) {
            // 1. Spotify-style Top Bar: Avatar + Greeting + Connect & Together pills
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).padding(end = 10.dp)
                    ) {
                        VeloxAvatar(
                            avatarPath = settings.profileAvatarPath,
                            displayName = settings.profileName,
                            ringHex = settings.profileAvatarRingHex,
                            size = 34.dp,
                            modifier = Modifier.clickable { onOpenProfile() }
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = displayGreeting,
                            color = pal.textPrimary,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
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
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (together.isInRoom || together.onlineUsers.isNotEmpty()) {
                            val badgeCount = if (together.isInRoom) together.members.size else together.onlineUsers.size
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0x2222C55E))
                                    .clickable { onOpenTogether() }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF22C55E))
                                )
                                Spacer(Modifier.width(5.dp))
                                Icon(Icons.Rounded.Group, null, tint = Color(0xFF4ADE80), modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "$badgeCount",
                                    color = Color(0xFF4ADE80),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(pal.bgSurfaceElevated)
                                    .clickable { onOpenTogether() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Group, contentDescription = strings.togetherTitle, tint = pal.textSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            // 2. Spotify Filter Chips (compact, crisp rounded-full pills)
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(VeloxViewModel.MOOD_PRESETS, key = { it.id }) { preset ->
                        val active = selectedMoodId == preset.id
                        val label = if (isEnglish) preset.labelEn else preset.labelTr
                        Text(
                            text = label,
                            color = if (active) pal.accentFg else pal.textPrimary.copy(alpha = 0.85f),
                            fontSize = 12.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier
                                .veloxSpringPress(0.94f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (active) pal.accentBg else pal.bgSurfaceElevated)
                                .clickable { viewModel.selectMood(preset.id) }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            // 2b. Live "Şu An Aktif" Strip (appears automatically when friends are online on your private server!)
            if (together.onlineUsers.isNotEmpty()) {
                item(key = "home_online_strip_${together.onlineUsers.size}_${together.roomCode}") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF22C55E))
                                )
                                Text(
                                    text = if (isEnglish) "Active now" else "Şu an aktif",
                                    color = pal.textSecondary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = if (isEnglish) "See all" else "Tümü",
                                color = pal.textMuted,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onOpenTogether() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val uniqueOnline = together.onlineUsers.distinctBy { it.veloxId }
                            items(uniqueOnline, key = { it.veloxId }) { u ->
                                val shownName = friendNickMap[u.veloxId]?.ifBlank { u.name } ?: u.name.ifBlank { u.veloxId }
                                val sameRoom = together.isInRoom && u.roomCode.isNotBlank() && u.roomCode == together.roomCode
                                val canJoinTheirRoom = u.roomCode.length == 6 && u.roomCode != together.roomCode
                                val subLine = when {
                                    u.trackTitle.isNotBlank() -> "♪ ${u.trackTitle}"
                                    u.statusBadge.isNotBlank() -> u.statusBadge
                                    sameRoom -> if (isEnglish) "In your Jam" else "Seninle odada"
                                    canJoinTheirRoom -> if (isEnglish) "In a Jam room" else "Birlikte dinliyor"
                                    u.bio.isNotBlank() -> u.bio
                                    else -> if (isEnglish) "Online" else "Çevrimiçi"
                                }

                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(pal.bgSurface)
                                        .clickable { onOpenTogether() }
                                        .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box {
                                        VeloxAvatar(
                                            avatarPath = "",
                                            displayName = shownName,
                                            ringHex = u.avatarRingHex,
                                            size = 34.dp,
                                            showBorder = false
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(9.dp)
                                                .align(Alignment.BottomEnd)
                                                .clip(CircleShape)
                                                .background(Color(0xFF22C55E))
                                        )
                                    }
                                    Spacer(Modifier.width(9.dp))
                                    Column(modifier = Modifier.width(116.dp)) {
                                        Text(
                                            text = shownName,
                                            color = pal.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = subLine,
                                            color = if (u.trackTitle.isNotBlank() || sameRoom) Color(0xFF4ADE80) else pal.textMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    if (sameRoom) {
                                        Text(
                                            text = if (isEnglish) "Live" else "Odada",
                                            color = Color(0xFF4ADE80),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color(0x2222C55E))
                                                .padding(horizontal = 9.dp, vertical = 5.dp)
                                        )
                                    } else {
                                        Text(
                                            text = if (canJoinTheirRoom) strings.togetherJoinRoom else strings.inviteFriendBtn,
                                            color = pal.accentFg,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(pal.accentBg)
                                                .clickable {
                                                    if (canJoinTheirRoom) {
                                                        val myName = settings.profileName.ifBlank { settings.togetherDisplayName.ifBlank { "VELOX" } }
                                                        viewModel.joinTogetherRoom(
                                                            settings.togetherServerUrl,
                                                            settings.togetherAccessKey,
                                                            u.roomCode,
                                                            myName
                                                        )
                                                    } else {
                                                        viewModel.inviteFriendToListen(u.veloxId)
                                                    }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                }
            } else {
                item { Spacer(Modifier.height(2.dp)) }
            }

            // 3. Spotify Signature 2-Column Compact Quick-Access Grid (Liked + Recent / Top Picks)
            if (recentlyPlayed.isNotEmpty() || discoverTracks.isNotEmpty()) {
                item(key = "spotify_quick_grid_${selectedMoodId}_${recentlyPlayed.size}_${discoverTracks.size}") {
                    SpotifyQuickAccessGrid(
                        likedCount = likedIds.size,
                        recent = recentlyPlayed,
                        discover = discoverTracks,
                        activeVideoId = activeVideoId,
                        isEnglish = isEnglish,
                        onOpenLiked = onOpenLibrary,
                        onPlayRecent = { r -> viewModel.playLibraryTrack(r, recentlyPlayed) },
                        onPlayDiscover = { s -> viewModel.playSearchItem(s, discoverTracks) }
                    )
                    Spacer(Modifier.height(22.dp))
                }
            }

            // 4. Borderless Spotify Horizontal Square-Art Shelf ("Jump back in" / "Son Çalınanlar")
            if (recentlyPlayed.isNotEmpty()) {
                item {
                    Column {
                        Text(
                            text = if (isEnglish) "Jump back in" else "Kaldığın yerden devam et",
                            color = pal.textPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.4).sp,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(recentlyPlayed.take(12), key = { it.videoId }) { recent ->
                                SpotifyShelfCard(
                                    track = recent,
                                    isActive = activeVideoId.isNotBlank() && activeVideoId == recent.videoId,
                                    onClick = { viewModel.playLibraryTrack(recent, recentlyPlayed) }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }

            // 5. Editorial Featured Carousel (only when mood is active or no recents yet)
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
                    Spacer(Modifier.height(24.dp))
                }
            }

            // 6. Spotify-Style Section Header (Title + Compact Circular Play CTA + Subtle Offline Icon)
            item {
                val preset = VeloxViewModel.MOOD_PRESETS.firstOrNull { it.id == selectedMoodId }
                val secTitle = if (selectedMoodId == "for_you") {
                    strings.recommendedForYou
                } else {
                    if (isEnglish) preset?.labelEn.orEmpty() else preset?.labelTr.orEmpty()
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = secTitle,
                            color = pal.textPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.4).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (selectedMoodId == "for_you" && discoverSubtitle.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "${strings.basedOnTrack}: $discoverSubtitle",
                                color = pal.textMuted,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (discoverTracks.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .veloxSpringPress()
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(pal.bgSurfaceElevated)
                                    .clickable { viewModel.downloadBatchAudio(discoverTracks, secTitle) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = strings.downloadAll, tint = pal.textSecondary, modifier = Modifier.size(18.dp))
                            }
                            Box(
                                modifier = Modifier
                                    .veloxSpringPress()
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(pal.accentBg)
                                    .clickable { viewModel.playSearchItem(discoverTracks.first(), discoverTracks) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = strings.playAll, tint = pal.accentFg, modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                }
            }

            // 7. Loading / Offline / Pure Spotify Borderless Track Rows (Zero Dividers, Zero Clutter!)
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
                                .padding(horizontal = 16.dp, vertical = 18.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(pal.bgSurface)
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
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(pal.accentBg)
                                        .clickable { viewModel.refreshDiscover() }
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                                Text(
                                    text = strings.navLibrary,
                                    color = pal.textPrimary,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(pal.bgSurfaceElevated)
                                        .clickable { onOpenLibrary() }
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
                else -> {
                    val listTracks = if (discoverTracks.size > 1) discoverTracks.drop(1) else discoverTracks
                    itemsIndexed(listTracks, key = { _, it -> it.videoId }) { idx, item ->
                        VeloxStaggeredReveal(index = idx, key = "${selectedMoodId}_${item.videoId}") {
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
                        }
                    }
                }
            }
        }
    }
}

private data class QuickTile(
    val id: String,
    val title: String,
    val coverModel: Any?,
    val isLikedTile: Boolean = false,
    val isActive: Boolean = false,
    val onClick: () -> Unit
)

/**
 * Spotify's signature 2-column compact quick-access grid (54dp tall rounded-6dp tiles).
 */
@Composable
private fun SpotifyQuickAccessGrid(
    likedCount: Int,
    recent: List<LibraryTrack>,
    discover: List<SearchItem>,
    activeVideoId: String,
    isEnglish: Boolean,
    onOpenLiked: () -> Unit,
    onPlayRecent: (LibraryTrack) -> Unit,
    onPlayDiscover: (SearchItem) -> Unit
) {
    val pal = LocalVeloxPalette.current
    val tiles = remember(likedCount, recent, discover, activeVideoId, isEnglish) {
        val list = mutableListOf<QuickTile>()
        list.add(
            QuickTile(
                id = "quick_liked",
                title = if (isEnglish) "Liked Songs" else "Beğenilen Şarkılar",
                coverModel = null,
                isLikedTile = true,
                onClick = onOpenLiked
            )
        )
        val seen = mutableSetOf<String>()
        for (r in recent) {
            if (list.size >= 6) break
            if (!seen.add(r.videoId)) continue
            val (ct, _) = LyricsEngine.cleanDisplayMetadata(r.title, r.artist)
            val model: Any = r.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
                ?.let { File(it) } ?: r.thumbnailUrl
            list.add(
                QuickTile(
                    id = "qr_${r.videoId}",
                    title = ct,
                    coverModel = model,
                    isActive = activeVideoId.isNotBlank() && activeVideoId == r.videoId,
                    onClick = { onPlayRecent(r) }
                )
            )
        }
        for (d in discover) {
            if (list.size >= 6) break
            if (!seen.add(d.videoId)) continue
            val (ct, _) = LyricsEngine.cleanDisplayMetadata(d.title, d.artist)
            list.add(
                QuickTile(
                    id = "qd_${d.videoId}",
                    title = ct,
                    coverModel = d.thumbnailUrl,
                    isActive = activeVideoId.isNotBlank() && activeVideoId == d.videoId,
                    onClick = { onPlayDiscover(d) }
                )
            )
        }
        list
    }

    val rows = tiles.chunked(2)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        rows.forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { tile ->
                    Row(
                        modifier = Modifier
                            .veloxSpringPress(0.96f)
                            .weight(1f)
                            .height(54.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(pal.bgSurfaceElevated)
                            .clickable { tile.onClick() },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (tile.isLikedTile) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Color(0xFF5B4BFF), Color(0xFFA855F7), Color(0xFFEC4899))
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Favorite, null, tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .background(pal.bgSurface)
                            ) {
                                AsyncImage(
                                    model = tile.coverModel,
                                    contentDescription = tile.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().scale(1.34f)
                                )
                            }
                        }
                        Text(
                            text = tile.title,
                            color = if (tile.isActive) pal.accentBg else pal.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 15.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 10.dp)
                        )
                    }
                }
                if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Pure Spotify borderless 144dp square-art horizontal shelf card (zero play-button overlay clutter).
 */
@Composable
private fun SpotifyShelfCard(
    track: LibraryTrack,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val (cleanTitle, cleanArtist) = remember(track.title, track.artist) {
        LyricsEngine.cleanDisplayMetadata(track.title, track.artist)
    }
    Column(
        modifier = Modifier
            .veloxSpringPress(0.95f)
            .width(142.dp)
            .clickable { onClick() }
    ) {
        val coverModel: Any = remember(track.localCoverPath, track.thumbnailUrl) {
            track.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
                ?.let { File(it) } ?: track.thumbnailUrl
        }
        Box(
            modifier = Modifier
                .size(142.dp)
                .clip(RoundedCornerShape(6.dp))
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
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = cleanTitle,
            color = if (isActive) pal.accentBg else pal.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(1.dp))
        Text(
            text = cleanArtist,
            color = pal.textMuted,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Pure Spotify-Grade Track Row used across Home, Search, and Similar sheets:
 * - Clean 48dp rounded-4dp square art (NO YouTube/MYT black duration box stamped over artwork!)
 * - Crisp title + clean artist subtitle + subtle tiny duration (9.5sp) + green offline check icon
 * - Single clean overflow (⋮) menu instead of clunky 3-icon MYT downloader bar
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
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .veloxSpringPress(0.985f)
            .fillMaxWidth()
            .clickable { onPlay() }
            .padding(start = 16.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Crisp enlarged square album cover (56dp, 6dp radius, ZERO black duration rectangle blocking cover art!)
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(6.dp))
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
                        .background(Color.Black.copy(alpha = 0.50f)),
                    contentAlignment = Alignment.Center
                ) {
                    VeloxLiveEqualizerBars(
                        isPlaying = isAudioActive,
                        color = pal.accentBg,
                        modifier = Modifier.size(width = 18.dp, height = 14.dp)
                    )
                }
            }
            if (showVideoBadge) {
                Text(
                    text = "VID",
                    color = Color.White,
                    fontSize = 6.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(3.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(pal.accentBg.copy(alpha = 0.90f))
                        .padding(horizontal = 3.5.dp, vertical = 0.5.dp)
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        // Crisp Spotify Title + Clean Artist & Subtle Compact Duration
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = cleanTitle,
                color = if (isPlayingNow) pal.accentBg else pal.textPrimary,
                fontWeight = FontWeight.Medium,
                fontSize = 14.5.sp,
                letterSpacing = (-0.15).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isOffline) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = Color(0xFF22C55E),
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = cleanArtist,
                    color = pal.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (item.durationText.isNotBlank()) {
                    Text(
                        text = " · ${item.durationText}",
                        color = pal.textMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.5.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Single sleek Spotify-style Overflow Menu (⋮) — keeps the row ultra-clean & readable!
        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = null,
                    tint = pal.textMuted,
                    modifier = Modifier.size(19.dp)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = pal.bgSurfaceElevated
            ) {
                DropdownMenuItem(
                    text = { Text("Sıraya Ekle / Add to Queue", color = pal.textPrimary, fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Rounded.QueueMusic, null, tint = pal.textSecondary, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        menuExpanded = false
                        onAddQueue()
                    }
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            text = if (isOffline) "Çevrimdışı Hazır" else "Çevrimdışı İndir (M4A)",
                            color = if (isOffline) Color(0xFF4ADE80) else pal.textPrimary,
                            fontSize = 13.sp
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (isOffline) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                            contentDescription = null,
                            tint = if (isOffline) Color(0xFF4ADE80) else pal.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onQuickAudio()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Format / Video Seç", color = pal.textPrimary, fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Tune, null, tint = pal.textSecondary, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        menuExpanded = false
                        onInspect()
                    }
                )
            }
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
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        repeat(2) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(2) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(blockColor)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        repeat(5) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(blockColor)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .height(13.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(blockColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.40f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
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
