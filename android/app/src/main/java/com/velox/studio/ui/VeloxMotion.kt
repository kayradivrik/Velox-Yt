package com.velox.studio.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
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
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.velox.studio.core.LyricsEngine
import com.velox.studio.data.SearchItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

/**
 * VELOX Studio 120fps Native Motion Kit (GSAP power3.out & Swiper.js Coverflow physics).
 * Built purely with GPU `graphicsLayer` transforms & Compose physics springs — zero layout thrash.
 */
val VeloxEaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * GSAP-style tactile spring press modifier: compresses smoothly on touch down
 * and springs back with subtle overshoot on release without triggering recomposition.
 */
fun Modifier.veloxSpringPress(pressedScale: Float = 0.955f): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = 0.52f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "velox_spring_press"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(Unit) {
            while (true) {
                awaitPointerEventScope {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    waitForUpOrCancellation()
                    pressed = false
                }
            }
        }
}

/**
 * GSAP `stagger` choreographed entrance wrapper: glides up + fades in smoothly
 * using GPU `graphicsLayer` (only animates first appearance per key).
 */
@Composable
fun VeloxStaggeredReveal(
    index: Int,
    key: Any,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val alpha = remember(key) { Animatable(0f) }
    val offsetY = remember(key) { Animatable(24f) }

    LaunchedEffect(key) {
        val staggerMs = (index.coerceIn(0, 8) * 38L)
        if (staggerMs > 0L) delay(staggerMs)
        launch {
            alpha.animateTo(1f, animationSpec = tween(280, easing = VeloxEaseOut))
        }
        offsetY.animateTo(0f, animationSpec = tween(360, easing = VeloxEaseOut))
    }

    Box(
        modifier = modifier.graphicsLayer {
            this.alpha = alpha.value
            this.translationY = offsetY.value
        }
    ) {
        content()
    }
}

/**
 * Fluid 4-bar live audio equalizer animation (Spotify / Apple Music now-playing indicator).
 * Dances organically at 60/120fps while playing and settles smoothly when paused.
 */
@Composable
fun VeloxLiveEqualizerBars(
    isPlaying: Boolean,
    color: Color,
    modifier: Modifier = Modifier.size(width = 16.dp, height = 14.dp)
) {
    val transition = rememberInfiniteTransition(label = "velox_eq_bars")
    val b0 by transition.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.96f,
        animationSpec = infiniteRepeatable(
            animation = tween(420, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_b0"
    )
    val b1 by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(340, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_b1"
    )
    val b2 by transition.animateFloat(
        initialValue = 0.30f,
        targetValue = 1.00f,
        animationSpec = infiniteRepeatable(
            animation = tween(510, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_b2"
    )
    val b3 by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 0.20f,
        animationSpec = infiniteRepeatable(
            animation = tween(390, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_b3"
    )
    val activeAmp by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(220, easing = VeloxEaseOut),
        label = "eq_amp"
    )

    Canvas(modifier = modifier) {
        val bars = floatArrayOf(b0, b1, b2, b3)
        val count = bars.size
        val gap = size.width * 0.12f
        val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(1.5f)
        val radius = barW * 0.5f

        for (i in 0 until count) {
            val hFrac = 0.22f + (bars[i] - 0.22f) * activeAmp
            val bh = (size.height * hFrac).coerceAtLeast(barW)
            val x = i * (barW + gap)
            val y = size.height - bh
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barW, bh),
                cornerRadius = CornerRadius(radius, radius)
            )
        }
    }
}

/**
 * Swiper.js 3D Effect-Coverflow Hero Carousel for Discover:
 * Real GPU 3D perspective rotationY, depth scaling, inner cover parallax, and morphing pill dots.
 */
@Composable
fun VeloxCoverflowHeroCarousel(
    items: List<SearchItem>,
    eyebrow: String,
    downloadedIds: Set<String>,
    activeVideoId: String,
    isPlaying: Boolean,
    strings: UiStrings,
    onPlay: (SearchItem) -> Unit,
    onDownload: (SearchItem) -> Unit,
    onAddQueue: (SearchItem) -> Unit
) {
    val featured = remember(items) { items.take(6) }
    if (featured.isEmpty()) return

    val pal = LocalVeloxPalette.current
    val view = LocalView.current
    val pagerState = rememberPagerState(pageCount = { featured.size })

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 24.dp),
            pageSpacing = 12.dp,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxWidth()
        ) { page ->
            val item = featured[page]
            val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
            val absOffset = pageOffset.absoluteValue.coerceIn(0f, 1f)
            val isOffline = downloadedIds.contains(item.videoId)
            val isCurrent = item.videoId == activeVideoId
            val (cleanTitle, cleanArtist) = remember(item.title, item.artist) {
                LyricsEngine.cleanDisplayMetadata(item.title, item.artist)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(228.dp)
                    .graphicsLayer {
                        val scale = 1f - 0.085f * absOffset
                        scaleX = scale
                        scaleY = scale
                        alpha = 1f - 0.34f * absOffset
                        rotationY = (-pageOffset * 13f).coerceIn(-16f, 16f)
                        cameraDistance = 14f * density
                    }
                    .clip(RoundedCornerShape(22.dp))
                    .background(pal.bgSurface)
                    .border(
                        width = if (isCurrent) 1.2.dp else 1.dp,
                        color = if (isCurrent) pal.accentBg.copy(alpha = 0.7f) else pal.border.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(22.dp)
                    )
                    .clickable {
                        VeloxHaptics.tick(view)
                        onPlay(item)
                    }
            ) {
                // Inner artwork with Swiper-style horizontal parallax shift
                AsyncImage(
                    model = item.thumbnailUrl,
                    contentDescription = cleanTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = 1.38f
                            scaleY = 1.38f
                            translationX = (pageOffset * 64f).coerceIn(-80f, 80f)
                        }
                )
                // Cinematic editorial scrim for effortless legibility
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color(0x4509090D),
                                    Color(0x8809090D),
                                    Color(0xEE09090D)
                                )
                            )
                        )
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black.copy(alpha = 0.42f))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            if (isCurrent) {
                                VeloxLiveEqualizerBars(
                                    isPlaying = isPlaying,
                                    color = pal.accentBg,
                                    modifier = Modifier.size(width = 13.dp, height = 11.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = eyebrow,
                                color = Color.White.copy(alpha = 0.90f),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.1.sp,
                                maxLines = 1
                            )
                        }
                        if (item.durationText.isNotBlank()) {
                            Text(
                                text = item.durationText,
                                color = Color.White.copy(alpha = 0.85f),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.Black.copy(alpha = 0.48f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Column {
                        Text(
                            text = cleanTitle,
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.4).sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = cleanArtist,
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .veloxSpringPress()
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(19.dp))
                                    .background(pal.accentBg)
                                    .clickable {
                                        VeloxHaptics.tick(view)
                                        onPlay(item)
                                    }
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, tint = pal.accentFg, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = strings.playNowBtn,
                                    color = pal.accentFg,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .veloxSpringPress()
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(19.dp))
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .clickable {
                                        VeloxHaptics.confirm(view)
                                        if (!isOffline) onDownload(item)
                                    }
                                    .padding(horizontal = 13.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (isOffline) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                                    contentDescription = null,
                                    tint = if (isOffline) Color(0xFF4ADE80) else Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (isOffline) strings.savedOfflineShort else strings.downloadShortLabel,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .veloxSpringPress()
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .clickable {
                                        VeloxHaptics.tick(view)
                                        onAddQueue(item)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.QueueMusic, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // Morphing Swiper Pill Indicator Dots
        if (featured.size > 1) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(featured.size) { i ->
                    val active = pagerState.currentPage == i
                    val dotW by animateDpAsState(
                        targetValue = if (active) 22.dp else 6.dp,
                        animationSpec = spring(
                            dampingRatio = 0.65f,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "dot_w_$i"
                    )
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .height(6.dp)
                            .width(dotW)
                            .clip(CircleShape)
                            .background(
                                if (active) pal.accentBg else pal.textMuted.copy(alpha = 0.32f)
                            )
                    )
                }
            }
        }
    }
}

/**
 * Interactive Apple-Music / Swiper-Style Full-Screen Now Playing Artwork Stage:
 * - Smooth spring bloom on Play (1.0f) and calm settle on Pause (0.91f)
 * - Subtle breathing ambient radial halo matched to track adaptive accent color
 * - Smooth horizontal drag-to-skip cover swipe (swipe left -> Next, right -> Prev) with elastic spring-back!
 */
@Composable
fun VeloxSwipeableArtworkStage(
    trackKey: String,
    coverModel: Any,
    title: String,
    isPlaying: Boolean,
    accentColor: Color,
    artSide: Dp,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    val latestPrev by rememberUpdatedState(onPrev)
    val latestNext by rememberUpdatedState(onNext)
    var rawDragX by remember(trackKey) { mutableFloatStateOf(0f) }

    val animatedDragX by animateFloatAsState(
        targetValue = rawDragX,
        animationSpec = spring(
            dampingRatio = 0.68f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "art_swipe_x"
    )
    val playScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.91f,
        animationSpec = spring(
            dampingRatio = 0.62f,
            stiffness = Spring.StiffnessLow
        ),
        label = "art_play_scale"
    )

    val haloTransition = rememberInfiniteTransition(label = "art_halo")
    val haloPulse by haloTransition.animateFloat(
        initialValue = 0.18f,
        targetValue = 0.34f,
        animationSpec = infiniteRepeatable(
            animation = tween(3200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "halo_alpha"
    )

    Box(
        modifier = Modifier
            .size(artSide + 24.dp)
            .pointerInput(trackKey) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        when {
                            rawDragX < -115f -> latestNext()
                            rawDragX > 115f -> latestPrev()
                        }
                        rawDragX = 0f
                    },
                    onDragCancel = { rawDragX = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        rawDragX = (rawDragX + dragAmount).coerceIn(-220f, 220f)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        // Subtle breathing ambient glow behind artwork when playing
        Canvas(modifier = Modifier.fillMaxSize()) {
            val alpha = if (isPlaying) haloPulse else 0.10f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accentColor.copy(alpha = alpha), Color.Transparent),
                    center = center,
                    radius = size.minDimension * 0.54f
                )
            )
        }

        AnimatedContent(
            targetState = trackKey to coverModel,
            transitionSpec = {
                (fadeIn(tween(260, easing = VeloxEaseOut)) +
                    scaleIn(initialScale = 0.92f, animationSpec = tween(280, easing = VeloxEaseOut)))
                    .togetherWith(
                        fadeOut(tween(180)) +
                            scaleOut(targetScale = 0.94f, animationSpec = tween(180))
                    )
            },
            label = "now_playing_art_switch"
        ) { (_, model) ->
            Box(
                modifier = Modifier
                    .size(artSide)
                    .graphicsLayer {
                        val dragFrac = (animatedDragX / 240f).coerceIn(-1f, 1f)
                        translationX = animatedDragX * 0.65f
                        rotationZ = dragFrac * 4.5f
                        val s = playScale * (1f - dragFrac.absoluteValue * 0.06f)
                        scaleX = s
                        scaleY = s
                        alpha = 1f - dragFrac.absoluteValue * 0.25f
                    }
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black.copy(alpha = 0.35f))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp))
            ) {
                AsyncImage(
                    model = model,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .scale(1.34f)
                )
            }
        }
    }
}

/**
 * GSAP-style directional tab transition Spec for bottom navigation screens.
 */
fun veloxTabTransition(fromTab: Int, toTab: Int) =
    if (toTab >= fromTab) {
        (slideInHorizontally(tween(230, easing = VeloxEaseOut)) { it / 14 } +
            fadeIn(tween(210, easing = VeloxEaseOut))) togetherWith
            (slideOutHorizontally(tween(180, easing = VeloxEaseOut)) { -it / 18 } +
                fadeOut(tween(160)))
    } else {
        (slideInHorizontally(tween(230, easing = VeloxEaseOut)) { -it / 14 } +
            fadeIn(tween(210, easing = VeloxEaseOut))) togetherWith
            (slideOutHorizontally(tween(180, easing = VeloxEaseOut)) { it / 18 } +
                fadeOut(tween(160)))
    }
