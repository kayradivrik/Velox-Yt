package com.velox.studio.ui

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.SupportHelper
import com.velox.studio.data.DownloadJob
import com.velox.studio.data.DownloadState
import com.velox.studio.data.LibraryTrack

@Composable
fun DownloadsScreen(
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onOpenVideo: (LibraryTrack) -> Unit = {}
) {
    val pal = LocalVeloxPalette.current
    val view = LocalView.current
    val jobs by viewModel.downloadEngine.jobs.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgCanvas)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(pal.bgHeader)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.downloadsTitle,
                color = pal.textPrimary,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )
            if (jobs.isNotEmpty()) {
                TextButton(onClick = { viewModel.downloadEngine.clearFinished() }) {
                    Text(strings.clearDone, color = pal.accentBg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (jobs.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.DownloadDone,
                        contentDescription = null,
                        tint = pal.textMuted.copy(alpha = 0.5f),
                        modifier = Modifier.size(38.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(strings.noDownloads, color = pal.textSecondary, fontSize = 14.sp)
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(jobs, key = { it.id }) { job ->
                    DownloadJobCard(
                        job = job,
                        strings = strings,
                        onCancelOrRemove = {
                            if (job.state == DownloadState.DOWNLOADING ||
                                job.state == DownloadState.EXTRACTING ||
                                job.state == DownloadState.MUXING ||
                                job.state == DownloadState.VERIFYING ||
                                job.state == DownloadState.QUEUED
                            ) {
                                viewModel.downloadEngine.cancelJob(job.id)
                            } else {
                                viewModel.downloadEngine.removeJob(job.id)
                            }
                        },
                        onRetry = {
                            VeloxHaptics.tick(view)
                            viewModel.downloadEngine.retryJob(job.id)
                        },
                        onPlay = {
                            val track = if (job.isAudioOnly) {
                                viewModel.libraryStore.findDownloadedAudio(job.videoId)
                            } else {
                                viewModel.libraryStore.findExistingTrack(job.videoId, isVideo = true)
                            } ?: LibraryTrack(
                                id = job.id,
                                videoId = job.videoId,
                                title = job.title,
                                artist = job.artist,
                                durationSeconds = 0L,
                                thumbnailUrl = job.thumbnailUrl,
                                localMediaPath = job.outputPath,
                                mediaStoreUri = job.mediaStoreUri,
                                isVideo = !job.isAudioOnly,
                                qualityLabel = job.qualityLabel,
                                fileSizeBytes = job.totalBytes
                            )
                            if (track.isVideo) {
                                onOpenVideo(track)
                            } else {
                                viewModel.playLibraryTrack(track, listOf(track))
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadJobCard(
    job: DownloadJob,
    strings: UiStrings,
    onCancelOrRemove: () -> Unit,
    onRetry: () -> Unit,
    onPlay: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val context = LocalContext.current
    val stateLabel = when (job.state) {
        DownloadState.QUEUED -> strings.stateQueued
        DownloadState.EXTRACTING -> strings.stateExtracting
        DownloadState.DOWNLOADING -> strings.stateDownloading
        DownloadState.MUXING -> strings.stateMuxing
        DownloadState.VERIFYING -> strings.stateVerifying
        DownloadState.COMPLETED -> if (job.isUntagged) "${strings.stateCompleted} (${strings.badgeUntagged})" else strings.stateCompleted
        DownloadState.SKIPPED_DUPLICATE -> strings.stateSkippedDuplicate
        DownloadState.FAILED -> strings.stateFailed
        DownloadState.CANCELLED -> strings.stateCancelled
    }

    val (cleanTitle, cleanArtist) = remember(job.title, job.artist) {
        LyricsEngine.cleanDisplayMetadata(job.title, job.artist)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(pal.bgSurface)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(width = 62.dp, height = 46.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(pal.bgInput)
            ) {
                AsyncImage(
                    model = job.thumbnailUrl,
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
                    color = pal.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$cleanArtist · ${job.qualityLabel}",
                    color = pal.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (job.state == DownloadState.COMPLETED || job.state == DownloadState.SKIPPED_DUPLICATE) {
                IconButton(onClick = onPlay) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = pal.accentBg)
                }
            }
            IconButton(onClick = onCancelOrRemove) {
                Icon(Icons.Rounded.Close, null, tint = pal.textMuted)
            }
        }

        Spacer(Modifier.height(10.dp))

        LinearProgressIndicator(
            progress = { job.progress.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = if (job.state == DownloadState.FAILED) pal.danger else pal.accentBg,
            trackColor = pal.border
        )

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val left = if (job.state == DownloadState.FAILED && job.errorMessage.isNotBlank()) {
                job.errorMessage
            } else {
                "$stateLabel · ${formatBytes(job.downloadedBytes)} / ${formatBytes(job.totalBytes)}"
            }
            Text(
                text = left,
                color = if (job.state == DownloadState.FAILED) pal.danger else pal.textMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            val spd = formatSpeed(job.speedBps)
            if (spd.isNotBlank()) {
                Text(
                    text = spd,
                    color = pal.textPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            }
        }

        if (job.state == DownloadState.FAILED || job.state == DownloadState.CANCELLED) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(pal.accentBg)
                        .clickable { onRetry() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Rounded.Refresh, null, tint = pal.accentFg, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = strings.retryBtn,
                        color = pal.accentFg,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
                if (job.state == DownloadState.FAILED) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.bgSurfaceElevated)
                            .clickable {
                                SupportHelper.sendDeveloperEmail(
                                    context = context,
                                    subject = "[VELOX Download Failed] ${job.title}",
                                    failedItemInfo = "${job.title} (${job.videoId}) · ${job.qualityLabel}",
                                    errorMessage = job.errorMessage
                                )
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Rounded.Email, null, tint = pal.danger, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = strings.reportToDev,
                            color = pal.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
