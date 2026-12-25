package com.velox.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.velox.studio.core.LyricsEngine
import com.velox.studio.data.LibraryTrack

/**
 * Original Ultra-Minimalist Frosted Glass VELOX Wrapped Sheet.
 * - Full-bleed ambient blurred cover atmosphere derived from your #1 song.
 * - Single calm glass hero card (zero chunky KPI tile boxes).
 * - Whisper-thin 2dp glass progress lines for top artists & clean cropped covers for top songs.
 */
@Composable
fun StatsSheet(
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onDismiss: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val stats by viewModel.libraryStore.stats.collectAsState()
    val tracks by viewModel.libraryStore.tracks.collectAsState()
    val isTr = settings.language != "en"

    val offlineCount = tracks.count { !it.isVideo && !it.isMissing }
    val topArtists = stats.artistPlays.entries
        .sortedByDescending { stats.artistSeconds[it.key] ?: (it.value * 180L) }
        .take(5)
    val maxArtistScore = topArtists.firstOrNull()?.let {
        (stats.artistSeconds[it.key] ?: (it.value * 180L)).coerceAtLeast(1L)
    } ?: 1L

    val topTracks = stats.trackStats.values
        .sortedWith(compareByDescending<com.velox.studio.data.TrackStatEntry> { it.playCount }.thenByDescending { it.listenedSeconds })
        .take(10)

    val ambientArtUrl = topTracks.firstOrNull()?.thumbnailUrl.orEmpty()
    val glassSurface = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.09f),
            Color.White.copy(alpha = 0.03f)
        )
    )
    val glassBorder = Color.White.copy(alpha = 0.13f)
    val glassAccent = if (pal.isDark) pal.accentBg else Color.White

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0A0A0E))
    ) {
        // Ambient Blurred Backdrop from #1 Most-Played Track
        if (ambientArtUrl.isNotBlank()) {
            AsyncImage(
                model = ambientArtUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .scale(1.4f)
                    .blur(76.dp)
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xA609090D),
                                Color(0xDC09090D),
                                Color(0xF509090D)
                            )
                        )
                    )
            )
        } else {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                pal.accentBg.copy(alpha = 0.18f),
                                Color(0xFF0A0A0E)
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 14.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            // Minimalist Glass Identity Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                VeloxAvatar(
                    avatarPath = settings.profileAvatarPath,
                    displayName = settings.profileName,
                    size = 44.dp
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = settings.profileName.ifBlank { "VELOX" },
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = settings.profileBio.ifBlank { if (isTr) "Dinleme Özeti" else "Listening Summary" },
                        color = Color.White.copy(alpha = 0.58f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "Wrapped",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.10f))
                        .border(0.5.dp, glassBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 11.dp, vertical = 5.dp)
                )
            }

            // Single Ultra-Calm Frosted Glass Hero Stage
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(glassSurface)
                    .border(0.5.dp, glassBorder, RoundedCornerShape(22.dp))
                    .padding(horizontal = 20.dp, vertical = 22.dp)
            ) {
                Text(
                    text = formatListeningTime(stats.totalListenedSeconds),
                    color = Color.White,
                    fontSize = 42.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1.2).sp
                )
                Spacer(Modifier.height(4.dp))
                val playsWord = if (isTr) "çalma" else "plays"
                val offlineWord = if (isTr) "çevrimdışı" else "offline"
                Text(
                    text = "${stats.totalPlays} $playsWord  ·  $offlineCount $offlineWord",
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal
                )
            }

            if (topArtists.isEmpty() && topTracks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(strings.noStatsYet, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
                }
            } else {
                // Top Artists — Borderless Whisper-Thin Glass Lines
                if (topArtists.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(
                            text = if (isTr) "En Çok Dinlenenler" else "Top Artists",
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        topArtists.forEachIndexed { idx, entry ->
                            val cleanArtist = remember(entry.key) { LyricsEngine.cleanArtistName(entry.key) }
                            val sec = stats.artistSeconds[entry.key] ?: 0L
                            val score = if (sec > 0L) sec else entry.value * 180L
                            val frac = (score.toFloat() / maxArtistScore.toFloat()).coerceIn(0.10f, 1f)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = cleanArtist,
                                        color = Color.White,
                                        fontWeight = if (idx == 0) FontWeight.SemiBold else FontWeight.Normal,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = "${entry.value}×  ·  ${formatListeningTime(sec)}",
                                        color = Color.White.copy(alpha = 0.50f),
                                        fontSize = 12.sp
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(2.dp)
                                        .clip(RoundedCornerShape(1.dp))
                                        .background(Color.White.copy(alpha = 0.10f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(frac)
                                            .height(2.dp)
                                            .clip(RoundedCornerShape(1.dp))
                                            .background(glassAccent.copy(alpha = if (idx == 0) 0.95f else 0.55f))
                                    )
                                }
                            }
                        }
                    }
                }

                // Top Tracks — Clean Glass Floating List with Cleaned Metadata & 1.34x Cropped Art
                if (topTracks.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (isTr) "En Çok Çalan Şarkılar" else "Top Songs",
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                        topTracks.forEachIndexed { idx, entry ->
                            val (cleanTitle, cleanArtist) = remember(entry.title, entry.artist) {
                                LyricsEngine.cleanDisplayMetadata(entry.title, entry.artist)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        val track = viewModel.libraryStore.findDownloadedAudio(entry.videoId)
                                            ?: LibraryTrack(
                                                id = "stat_${entry.videoId}",
                                                videoId = entry.videoId,
                                                title = entry.title,
                                                artist = entry.artist,
                                                durationSeconds = 0L,
                                                thumbnailUrl = entry.thumbnailUrl
                                            )
                                        viewModel.playLibraryTrack(track, listOf(track))
                                        onDismiss()
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${idx + 1}",
                                    color = if (idx == 0) glassAccent else Color.White.copy(alpha = 0.42f),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.width(24.dp)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(Color.White.copy(alpha = 0.08f))
                                ) {
                                    AsyncImage(
                                        model = entry.thumbnailUrl,
                                        contentDescription = cleanTitle,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .scale(1.34f)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = cleanTitle,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = cleanArtist,
                                        color = Color.White.copy(alpha = 0.56f),
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "${entry.playCount}×",
                                    color = Color.White.copy(alpha = 0.48f),
                                    fontSize = 12.sp
                                )
                            }
                            if (idx < topTracks.lastIndex) {
                                HorizontalDivider(
                                    color = Color.White.copy(alpha = 0.07f),
                                    thickness = 0.5.dp,
                                    modifier = Modifier.padding(start = 80.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

fun formatListeningTime(totalSeconds: Long): String {
    if (totalSeconds <= 0L) return "0m"
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    return when {
        hours > 0L -> "${hours}h ${minutes}m"
        minutes > 0L -> "${minutes}m"
        else -> "${totalSeconds}s"
    }
}
