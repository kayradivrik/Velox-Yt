package com.velox.studio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeekFraction(frac)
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
                        onSeekFraction(dragFraction)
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
    modifier: Modifier = Modifier
) {
    val pal = LocalVeloxPalette.current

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
                LaunchedEffect(activeIdx) {
                    if (activeIdx >= 0) {
                        val target = (activeIdx - 2).coerceAtLeast(0)
                        listState.animateScrollToItem(target)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 28.dp, horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    itemsIndexed(lyrics.syncedLines) { idx, line ->
                        val isActive = idx == activeIdx
                        val isPast = activeIdx >= 0 && idx < activeIdx
                        Text(
                            text = line.text,
                            color = when {
                                isActive -> Color.White
                                isPast -> Color.White.copy(alpha = 0.32f)
                                else -> Color.White.copy(alpha = 0.52f)
                            },
                            fontSize = if (isActive) 22.sp else 18.sp,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                            lineHeight = if (isActive) 29.sp else 24.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSeekToMs(line.timeMs) }
                                .padding(vertical = 2.dp)
                        )
                    }
                }
            }
            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 20.dp, horizontal = 4.dp)
                ) {
                    Text(
                        text = lyrics.plainLyrics,
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 28.sp
                    )
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}
