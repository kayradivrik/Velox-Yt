package com.velox.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.velox.studio.data.LibraryTrack

/**
 * VELOX Wrapped — 100% Local Listening Statistics Sheet.
 * Shows real accumulated listening time, total plays, top 5 artists, and top 10 songs.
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VeloxAvatar(
                avatarPath = settings.profileAvatarPath,
                displayName = settings.profileName,
                size = 46.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "VELOX WRAPPED",
                    color = pal.accentBg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )
                Text(
                    text = if (settings.profileName.isNotBlank()) "${settings.profileName} · ${strings.wrappedTitle}" else strings.wrappedTitle,
                    color = pal.textPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (settings.profileBio.isNotBlank()) {
                    Text(
                        text = settings.profileBio,
                        color = pal.textMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 3 Crisp KPI Tiles
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatKpiTile(
                value = formatListeningTime(stats.totalListenedSeconds),
                label = strings.statListenTime,
                modifier = Modifier.weight(1f)
            )
            StatKpiTile(
                value = "${stats.totalPlays}",
                label = strings.statTotalPlays,
                modifier = Modifier.weight(1f)
            )
            StatKpiTile(
                value = "$offlineCount",
                label = strings.statOfflineTracks,
                modifier = Modifier.weight(1f)
            )
        }

        if (topArtists.isEmpty() && topTracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.bgCanvas)
                    .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(strings.noStatsYet, color = pal.textSecondary, fontSize = 13.sp)
            }
        } else {
            // Top 5 Artists with proportional bars
            if (topArtists.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(pal.bgCanvas)
                        .border(1.dp, pal.border, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = strings.topArtistsHeader,
                        color = pal.textMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        letterSpacing = 1.5.sp
                    )
                    topArtists.forEachIndexed { idx, entry ->
                        val sec = stats.artistSeconds[entry.key] ?: 0L
                        val score = if (sec > 0L) sec else entry.value * 180L
                        val frac = (score.toFloat() / maxArtistScore.toFloat()).coerceIn(0.08f, 1f)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${idx + 1}. ${entry.key}",
                                    color = pal.textPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${entry.value}× · ${formatListeningTime(sec)}",
                                    color = pal.textMuted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(pal.border)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(frac)
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(pal.accentBg)
                                )
                            }
                        }
                    }
                }
            }

            // Top 10 Tracks (tap to play immediately!)
            if (topTracks.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(pal.bgCanvas)
                        .border(1.dp, pal.border, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = strings.topTracksHeader,
                        color = pal.textMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        letterSpacing = 1.5.sp
                    )
                    topTracks.forEachIndexed { idx, entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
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
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${idx + 1}",
                                color = if (idx < 3) pal.accentBg else pal.textMuted,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                modifier = Modifier.width(22.dp)
                            )
                            AsyncImage(
                                model = entry.thumbnailUrl,
                                contentDescription = entry.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(pal.bgSurface)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.title,
                                    color = pal.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = entry.artist,
                                    color = pal.textSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "${entry.playCount}×",
                                color = pal.textMuted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun StatKpiTile(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    val pal = LocalVeloxPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(pal.bgCanvas)
            .border(1.dp, pal.border, RoundedCornerShape(12.dp))
            .padding(vertical = 12.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            color = pal.textPrimary,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = pal.textMuted,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

fun formatListeningTime(totalSeconds: Long): String {
    if (totalSeconds < 60L) return "${totalSeconds}s"
    val mins = totalSeconds / 60L
    val hours = mins / 60L
    val remMins = mins % 60L
    return if (hours > 0L) "${hours}h ${remMins}m" else "${mins}m"
}
