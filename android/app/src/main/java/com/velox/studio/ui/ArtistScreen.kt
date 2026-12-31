package com.velox.studio.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.YouTubeEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Editorial Spotify / Apple-Music-grade Artist Profile Screen.
 * Zero boxed stat cards, zero neon borders, zero fake counts:
 * - Full-bleed edge-to-edge hero artwork dissolving seamlessly into the canvas
 * - Single confident Play / Shuffle / Save action strip
 * - Clean numbered Popular tracks list with live active-track indicator
 * - Horizontal Albums & Releases carousel (opens PlaylistImportSheet on tap)
 * - Circular "Fans Also Like" portraits enabling endless artist-to-artist discovery
 */
@Composable
fun ArtistProfileScreen(
    artistName: String,
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onOpenRelatedArtist: (String) -> Unit,
    onOpenReleasePlaylist: (String) -> Unit,
    onBack: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val view = LocalView.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val playback by viewModel.playerController.state.collectAsState()
    val tracks by viewModel.libraryStore.tracks.collectAsState()
    val isEnglish = settings.language == "en"
    val activeVideoId = playback.currentTrack?.videoId.orEmpty()
    val downloadedIds = remember(tracks) {
        tracks.filter { !it.isVideo && it.isDownloaded }.map { it.videoId }.toSet()
    }

    val initialCached = remember(artistName, settings.language) {
        viewModel.youtubeEngine.getCachedArtistProfile(artistName, lang = settings.language)
    }
    var profile by remember(artistName) { mutableStateOf(initialCached) }
    var isLoading by remember(artistName) { mutableStateOf(initialCached == null) }
    var errorMsg by remember(artistName) { mutableStateOf("") }
    var showAllPopular by remember(artistName) { mutableStateOf(false) }

    BackHandler { onBack() }

    LaunchedEffect(artistName) {
        if (profile != null) {
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        errorMsg = ""
        val res = viewModel.youtubeEngine.fetchArtistProfileProgressive(
            rawArtistName = artistName,
            lang = settings.language,
            onPartial = { partial ->
                withContext(Dispatchers.Main.immediate) {
                    profile = partial
                    isLoading = false
                }
            }
        )
        res.onSuccess {
            profile = it
            isLoading = false
        }.onFailure { err ->
            if (profile == null) {
                errorMsg = err.message ?: (if (isEnglish) "Could not load artist" else "Sanatçı yüklenemedi")
            }
            isLoading = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgCanvas)
    ) {
        when {
            isLoading -> {
                ArtistSkeletonPlaceholder(
                    artistName = LyricsEngine.cleanArtistName(artistName),
                    onBack = onBack
                )
            }
            errorMsg.isNotBlank() || profile == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = errorMsg,
                        color = pal.textSecondary,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = strings.cancel,
                        color = pal.accentBg,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onBack() }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
            else -> {
                val data = profile!!
                val visibleTracks = if (showAllPopular) data.topTracks else data.topTracks.take(5)

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 112.dp)
                ) {
                    // 1. Full-Bleed Editorial Hero Banner (seamless dissolve into bgCanvas)
                    item(key = "artist_hero") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(316.dp)
                                .background(pal.bgSurface)
                        ) {
                            AsyncImage(
                                model = data.heroImageUrl,
                                contentDescription = data.artistName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .scale(1.34f)
                            )
                            // Top status-bar scrim for clean back button contrast
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(104.dp)
                                    .align(Alignment.TopCenter)
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color.Black.copy(alpha = 0.55f),
                                                Color.Transparent
                                            )
                                        )
                                    )
                            )
                            // Seamless bottom bleed directly into pal.bgCanvas (zero horizontal seam!)
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            0.0f to Color.Transparent,
                                            0.42f to pal.bgCanvas.copy(alpha = 0.18f),
                                            0.76f to pal.bgCanvas.copy(alpha = 0.78f),
                                            1.0f to pal.bgCanvas
                                        )
                                    )
                            )

                            // Floating translucent Back Button
                            Box(
                                modifier = Modifier
                                    .statusBarsPadding()
                                    .padding(start = 16.dp, top = 10.dp)
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.42f))
                                    .clickable { onBack() }
                                    .align(Alignment.TopStart),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ArrowBack,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            // Confident Editorial Artist Typography
                            Text(
                                text = data.artistName,
                                color = pal.textPrimary,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = (-1.0).sp,
                                lineHeight = 38.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(horizontal = 20.dp, vertical = 14.dp)
                            )
                        }
                    }

                    // 2. Clean Action Strip (Play · Shuffle · Save All)
                    item(key = "artist_actions") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(pal.accentBg)
                                    .clickable {
                                        VeloxHaptics.confirm(view)
                                        data.topTracks.firstOrNull()?.let { first ->
                                            viewModel.playSearchItem(first, data.topTracks)
                                        }
                                    },
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, tint = pal.accentFg, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = strings.playNowBtn,
                                    color = pal.accentFg,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(pal.bgSurfaceElevated)
                                    .clickable {
                                        VeloxHaptics.tick(view)
                                        val sh = data.topTracks.shuffled()
                                        sh.firstOrNull()?.let { first ->
                                            viewModel.playSearchItem(first, sh)
                                        }
                                    },
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Shuffle, null, tint = pal.textPrimary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = strings.shuffle,
                                    color = pal.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(pal.bgSurfaceElevated)
                                    .clickable {
                                        VeloxHaptics.confirm(view)
                                        viewModel.downloadBatchAudio(data.topTracks.take(10), data.artistName)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Download, null, tint = pal.textPrimary, modifier = Modifier.size(20.dp))
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                    }

                    // 3. Popular Tracks Section Header
                    item(key = "popular_header") {
                        Text(
                            text = if (isEnglish) "Popular" else "Popüler",
                            color = pal.textPrimary,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.3).sp,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                        )
                    }

                    // 4. Numbered Popular Tracks (Spotify / Apple Music rhythm)
                    itemsIndexed(visibleTracks, key = { _, item -> item.videoId }) { idx, item ->
                        val (cleanTitle, _) = remember(item.title, item.artist) {
                            LyricsEngine.cleanDisplayMetadata(item.title, item.artist)
                        }
                        val isOffline = downloadedIds.contains(item.videoId)
                        val isNowPlaying = activeVideoId.isNotBlank() && activeVideoId == item.videoId

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    VeloxHaptics.tick(view)
                                    viewModel.playSearchItem(item, data.topTracks)
                                }
                                .padding(start = 18.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${idx + 1}",
                                color = if (isNowPlaying) pal.accentBg else pal.textMuted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                fontWeight = if (isNowPlaying) FontWeight.Bold else FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(24.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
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
                                if (isNowPlaying) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color.Black.copy(alpha = 0.45f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Rounded.GraphicEq, null, tint = pal.accentBg, modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cleanTitle,
                                    color = if (isNowPlaying) pal.accentBg else pal.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                val meta = listOf(item.viewCountText, item.durationText)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(
                                        text = meta,
                                        color = pal.textMuted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    VeloxHaptics.confirm(view)
                                    viewModel.quickDownloadAudio(item)
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = if (isOffline) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                                    contentDescription = null,
                                    tint = if (isOffline) pal.accentBg else pal.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { viewModel.inspectUrl(item.videoId) },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Rounded.MoreVert, null, tint = pal.textMuted, modifier = Modifier.size(18.dp))
                            }
                        }
                        if (idx < visibleTracks.lastIndex) {
                            HorizontalDivider(
                                color = pal.border.copy(alpha = 0.35f),
                                thickness = 0.5.dp,
                                modifier = Modifier.padding(start = 110.dp, end = 18.dp)
                            )
                        }
                    }

                    // Expand / Collapse Popular List
                    if (data.topTracks.size > 5) {
                        item(key = "toggle_more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = if (showAllPopular) {
                                        if (isEnglish) "Show less" else "Daha az göster"
                                    } else {
                                        if (isEnglish) "See all (${data.topTracks.size})" else "Tümünü gör (${data.topTracks.size})"
                                    },
                                    color = pal.textSecondary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { showAllPopular = !showAllPopular }
                                        .padding(vertical = 4.dp, horizontal = 2.dp)
                                )
                            }
                        }
                    }

                    // 5. Albums & Releases Horizontal Carousel
                    if (data.releases.isNotEmpty()) {
                        item(key = "releases_section") {
                            Spacer(Modifier.height(18.dp))
                            Text(
                                text = if (isEnglish) "Albums & Releases" else "Albümler & Listeler",
                                color = pal.textPrimary,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.3).sp,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                items(data.releases, key = { it.playlistId }) { rel ->
                                    Column(
                                        modifier = Modifier
                                            .width(138.dp)
                                            .clickable {
                                                VeloxHaptics.tick(view)
                                                onOpenReleasePlaylist("https://www.youtube.com/playlist?list=${rel.playlistId}")
                                            }
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(138.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(pal.bgSurface)
                                        ) {
                                            AsyncImage(
                                                model = rel.thumbnailUrl,
                                                contentDescription = rel.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .scale(1.34f)
                                            )
                                        }
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = rel.title,
                                            color = pal.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            lineHeight = 17.sp
                                        )
                                        if (rel.subtitle.isNotBlank()) {
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = rel.subtitle,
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

                    // 6. Fans Also Like (Circular Portraits — Tap to Jump Artist!)
                    if (data.similarArtists.isNotEmpty()) {
                        item(key = "similar_artists_section") {
                            Spacer(Modifier.height(26.dp))
                            Text(
                                text = if (isEnglish) "Fans Also Like" else "Benzer Sanatçılar",
                                color = pal.textPrimary,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.3).sp,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            )
                            Spacer(Modifier.height(14.dp))
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                items(data.similarArtists, key = { it.name }) { sim ->
                                    Column(
                                        modifier = Modifier
                                            .width(96.dp)
                                            .clickable {
                                                VeloxHaptics.tick(view)
                                                onOpenRelatedArtist(sim.name)
                                            },
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(92.dp)
                                                .clip(CircleShape)
                                                .background(pal.bgSurface)
                                        ) {
                                            AsyncImage(
                                                model = sim.thumbnailUrl,
                                                contentDescription = sim.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .scale(1.34f)
                                            )
                                        }
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = sim.name,
                                            color = pal.textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            textAlign = TextAlign.Center,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            lineHeight = 16.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistSkeletonPlaceholder(
    artistName: String,
    onBack: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val transition = rememberInfiniteTransition(label = "artist_skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.32f,
        targetValue = 0.68f,
        animationSpec = infiniteRepeatable(
            animation = tween(850),
            repeatMode = RepeatMode.Reverse
        ),
        label = "artist_sk_alpha"
    )
    val block = pal.bgSurfaceElevated.copy(alpha = alpha)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(290.dp)
                .background(block)
        ) {
            Box(
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(start = 16.dp, top = 10.dp)
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.ArrowBack, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Text(
                text = artistName,
                color = pal.textPrimary,
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.8).sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(22.dp)).background(block))
            Box(modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(22.dp)).background(block))
        }
        Spacer(Modifier.height(24.dp))
        Column(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            repeat(5) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(block))
                    Spacer(Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(modifier = Modifier.width(170.dp).height(14.dp).clip(RoundedCornerShape(5.dp)).background(block))
                        Box(modifier = Modifier.width(96.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(block))
                    }
                }
            }
        }
    }
}
