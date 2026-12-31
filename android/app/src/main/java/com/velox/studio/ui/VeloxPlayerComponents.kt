package com.velox.studio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velox.studio.core.LyricsData
import com.velox.studio.core.LyricsEngine

/**
 * Sleek YouTube-Music / Apple-Music-grade 3dp seek bar with smooth drag & tap seeking.
 * Replaces Material 3's chunky default slider with a razor-sharp studio progress rail.
 */
@Composable
fun VeloxSeekBar(
    progress: Float,
    onSeekFraction: (Float) -> Unit,
    activeColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(progress) }
    val displayFraction = if (isDragging) dragFraction else progress.coerceIn(0f, 1f)
    val latestOnSeek by rememberUpdatedState(onSeekFraction)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    latestOnSeek(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        dragFraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        dragFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        isDragging = false
                        latestOnSeek(dragFraction)
                    },
                    onDragCancel = {
                        isDragging = false
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
        ) {
            val cy = size.height / 2f
            val trackHeight = if (isDragging) 4.dp.toPx() else 2.8.dp.toPx()
            val thumbRadius = if (isDragging) 7.5.dp.toPx() else 5.5.dp.toPx()
            val xEnd = (size.width * displayFraction).coerceIn(0f, size.width)

            // Inactive hairline rail
            drawLine(
                color = trackColor,
                start = Offset(0f, cy),
                end = Offset(size.width, cy),
                strokeWidth = trackHeight,
                cap = StrokeCap.Round
            )
            // Active played rail
            if (xEnd > 0f) {
                drawLine(
                    color = activeColor,
                    start = Offset(0f, cy),
                    end = Offset(xEnd, cy),
                    strokeWidth = trackHeight,
                    cap = StrokeCap.Round
                )
            }
            // Crisp circular thumb
            drawCircle(
                color = activeColor,
                radius = thumbRadius,
                center = Offset(xEnd, cy)
            )
        }
    }
}

/**
 * Synchronized Karaoke Lyrics View (Apple Music / YouTube Music style).
 * Auto-scrolls to the currently sung lyric line; tap ANY line to seek directly to it!
 */
@Composable
fun SyncedLyricsView(
    lyrics: LyricsData?,
    isLoading: Boolean,
    positionMs: Long,
    onSeekToMs: (Long) -> Unit,
    emptyText: String,
    instrumentalText: String,
    isEnglish: Boolean = false,
    onShareLyricsCard: ((List<String>) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val pal = LocalVeloxPalette.current
    var selectMode by remember(lyrics) { mutableStateOf(false) }
    var selectedIndices by remember(lyrics) { mutableStateOf<Set<Int>>(emptySet()) }

    val allTextLines = remember(lyrics) {
        when {
            lyrics == null -> emptyList()
            lyrics.hasSynced -> lyrics.syncedLines.map { it.text }
            lyrics.plainLyrics.isNotBlank() -> lyrics.plainLyrics.lines().map { it.trim() }.filter { it.isNotBlank() }
            else -> emptyList()
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        when {
            isLoading -> {
                CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
            }
            lyrics == null || !lyrics.hasAny -> {
                Text(
                    text = emptyText,
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp)
                )
            }
            lyrics.instrumental && !lyrics.hasSynced && lyrics.plainLyrics.isBlank() -> {
                Text(
                    text = instrumentalText,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
            }
            lyrics.hasSynced -> {
                val activeIdx = remember(lyrics.syncedLines, positionMs / 250L) {
                    LyricsEngine.activeLineIndex(lyrics.syncedLines, positionMs)
                }
                val listState = rememberLazyListState()
                LaunchedEffect(activeIdx, selectMode) {
                    if (!selectMode && activeIdx >= 0) {
                        val target = (activeIdx - 2).coerceAtLeast(0)
                        listState.animateScrollToItem(target)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 48.dp, bottom = 34.dp, start = 4.dp, end = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    itemsIndexed(lyrics.syncedLines) { idx, line ->
                        val isActive = idx == activeIdx
                        val isPast = activeIdx >= 0 && idx < activeIdx
                        val isPicked = selectedIndices.contains(idx)
                        Text(
                            text = line.text,
                            color = when {
                                selectMode && isPicked -> Color.White
                                selectMode -> Color.White.copy(alpha = 0.45f)
                                isActive -> Color.White
                                isPast -> Color.White.copy(alpha = 0.32f)
                                else -> Color.White.copy(alpha = 0.52f)
                            },
                            fontSize = if (!selectMode && isActive) 22.sp else 18.sp,
                            fontWeight = if (isPicked || (!selectMode && isActive)) FontWeight.Bold else FontWeight.SemiBold,
                            lineHeight = if (!selectMode && isActive) 29.sp else 25.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selectMode && isPicked) pal.accentBg.copy(alpha = 0.42f) else Color.Transparent)
                                .clickable {
                                    if (selectMode) {
                                        selectedIndices = if (isPicked) {
                                            selectedIndices - idx
                                        } else if (selectedIndices.size < 4) {
                                            selectedIndices + idx
                                        } else selectedIndices
                                    } else {
                                        onSeekToMs(line.timeMs)
                                    }
                                }
                                .padding(horizontal = if (selectMode) 10.dp else 0.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 48.dp, bottom = 34.dp, start = 4.dp, end = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(allTextLines) { idx, line ->
                        val isPicked = selectedIndices.contains(idx)
                        Text(
                            text = line,
                            color = if (selectMode && !isPicked) Color.White.copy(alpha = 0.48f) else Color.White.copy(alpha = 0.90f),
                            fontSize = 18.sp,
                            fontWeight = if (isPicked) FontWeight.Bold else FontWeight.Medium,
                            lineHeight = 26.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selectMode && isPicked) pal.accentBg.copy(alpha = 0.42f) else Color.Transparent)
                                .clickable(enabled = selectMode) {
                                    selectedIndices = if (isPicked) {
                                        selectedIndices - idx
                                    } else if (selectedIndices.size < 4) {
                                        selectedIndices + idx
                                    } else selectedIndices
                                }
                                .padding(horizontal = if (selectMode) 10.dp else 0.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        // Discreet Spotify-Grade Lyrics Share Card Bar
        if (onShareLyricsCard != null && allTextLines.isNotEmpty() && !isLoading) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectMode) {
                    Text(
                        text = if (isEnglish) "Cancel" else "İptal",
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black.copy(alpha = 0.42f))
                            .clickable {
                                selectMode = false
                                selectedIndices = emptySet()
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selectedIndices.isNotEmpty()) pal.accentBg else Color.White.copy(alpha = 0.16f))
                            .clickable(enabled = selectedIndices.isNotEmpty()) {
                                val chosen = selectedIndices.sorted().mapNotNull { allTextLines.getOrNull(it) }
                                if (chosen.isNotEmpty()) {
                                    onShareLyricsCard(chosen)
                                    selectMode = false
                                    selectedIndices = emptySet()
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val shareFg = if (selectedIndices.isNotEmpty()) pal.accentFg else Color.White
                        Icon(Icons.Rounded.Share, null, tint = shareFg, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (isEnglish) "Share (${selectedIndices.size}/4)" else "Paylaş (${selectedIndices.size}/4)",
                            color = shareFg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable {
                                selectMode = true
                                selectedIndices = emptySet()
                            }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Share, null, tint = Color.White, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (isEnglish) "Share Card" else "Kart Paylaş",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
