package com.velox.studio.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Silky, minimalist flagship launch animation:
 * Spring-scaled sculpted VELOX acoustic disc + concentric soundwave pulse + clean wordmark fade.
 * Zero clutter, zero monospace tech-slop; dissolves smoothly into Home in ~900ms.
 */
@Composable
fun VeloxSplashOverlay(
    onFinished: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val emblemScale = remember { Animatable(0.72f) }
    val emblemAlpha = remember { Animatable(0f) }
    val ripple1 = remember { Animatable(0f) }
    val ripple2 = remember { Animatable(0f) }
    val wordAlpha = remember { Animatable(0f) }
    val wordOffsetY = remember { Animatable(12f) }
    val exitAlpha = remember { Animatable(1f) }
    val exitScale = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        // Phase 1: Emblem springs in with organic acoustic ripple
        launch { emblemAlpha.animateTo(1f, tween(220, easing = FastOutSlowInEasing)) }
        launch {
            emblemScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
        launch { ripple1.animateTo(1f, tween(680, easing = FastOutSlowInEasing)) }
        launch {
            delay(130L)
            ripple2.animateTo(1f, tween(680, easing = FastOutSlowInEasing))
        }
        launch {
            delay(160L)
            wordAlpha.animateTo(1f, tween(280, easing = FastOutSlowInEasing))
        }
        launch {
            delay(160L)
            wordOffsetY.animateTo(0f, tween(320, easing = FastOutSlowInEasing))
        }

        delay(740L)

        // Phase 2: Effortless dissolve into already-loaded Home screen
        launch { exitScale.animateTo(1.04f, tween(220, easing = FastOutSlowInEasing)) }
        exitAlpha.animateTo(0f, tween(220, easing = FastOutSlowInEasing))
        onFinished()
    }

    val ringAccent = pal.accentBg
    val fgColor = pal.textPrimary

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = exitAlpha.value
                scaleX = exitScale.value
                scaleY = exitScale.value
            }
            .background(pal.bgCanvas),
        contentAlignment = Alignment.Center
    ) {
        // Subtle ambient radial glow behind emblem
        Canvas(modifier = Modifier.size(280.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(ringAccent.copy(alpha = 0.16f * emblemAlpha.value), Color.Transparent),
                    center = center,
                    radius = size.minDimension * 0.5f
                ),
                radius = size.minDimension * 0.5f,
                center = center
            )
            // Concentric acoustic ripple 1
            val r1 = ripple1.value
            if (r1 > 0.01f && r1 < 1f) {
                drawCircle(
                    color = ringAccent.copy(alpha = (1f - r1) * 0.34f),
                    radius = size.minDimension * (0.18f + r1 * 0.32f),
                    center = center,
                    style = Stroke(width = 1.8.dp.toPx())
                )
            }
            // Concentric acoustic ripple 2
            val r2 = ripple2.value
            if (r2 > 0.01f && r2 < 1f) {
                drawCircle(
                    color = fgColor.copy(alpha = (1f - r2) * 0.18f),
                    radius = size.minDimension * (0.18f + r2 * 0.28f),
                    center = center,
                    style = Stroke(width = 1.2.dp.toPx())
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Sculpted VELOX Acoustic Disc Emblem (matches new Launcher Icon!)
            Canvas(
                modifier = Modifier
                    .size(84.dp)
                    .graphicsLayer {
                        alpha = emblemAlpha.value
                        scaleX = emblemScale.value
                        scaleY = emblemScale.value
                    }
            ) {
                val w = size.width
                val h = size.height
                val center = Offset(w / 2f, h / 2f)
                // Outer accent ring
                drawCircle(
                    color = ringAccent,
                    radius = w * 0.48f,
                    center = center,
                    style = Stroke(width = w * 0.07f)
                )
                // Clean sculpted V prism
                val vPath = Path().apply {
                    moveTo(w * 0.27f, h * 0.31f)
                    lineTo(w * 0.39f, h * 0.31f)
                    lineTo(w * 0.50f, h * 0.58f)
                    lineTo(w * 0.61f, h * 0.31f)
                    lineTo(w * 0.73f, h * 0.31f)
                    lineTo(w * 0.54f, h * 0.74f)
                    lineTo(w * 0.46f, h * 0.74f)
                    close()
                }
                drawPath(vPath, color = fgColor)
                // Inner acoustic pulse dot
                drawCircle(
                    color = ringAccent,
                    radius = w * 0.055f,
                    center = Offset(w * 0.50f, h * 0.39f)
                )
            }

            Spacer(Modifier.height(18.dp))

            Text(
                text = "VELOX",
                color = fgColor,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 5.sp,
                modifier = Modifier.graphicsLayer {
                    alpha = wordAlpha.value
                    translationY = wordOffsetY.value
                }
            )
        }
    }
}
