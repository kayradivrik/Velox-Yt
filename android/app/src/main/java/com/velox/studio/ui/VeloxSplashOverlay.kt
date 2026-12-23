package com.velox.studio.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Bespoke VELOX Studio launch animation:
 * Precision V-Prism vector stroke draw + Leica Crimson apex ignite + Swiss wordmark reveal.
 * Runs non-blockingly (~1.1s total) while Discover recommendations pre-fetch underneath.
 */
@Composable
fun VeloxSplashOverlay(
    onFinished: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val studioEase = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }

    val strokeProgress = remember { Animatable(0f) }
    val apexScale = remember { Animatable(0f) }
    val textAlpha = remember { Animatable(0f) }
    val textOffsetY = remember { Animatable(18f) }
    val lineProgress = remember { Animatable(0f) }
    val exitAlpha = remember { Animatable(1f) }
    val exitScale = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        // Phase 1: Draw geometric V-Prism blades
        strokeProgress.animateTo(1f, animationSpec = tween(420, easing = studioEase))

        // Phase 2: Ignite Crimson inner apex + glide up VELOX wordmark + hairline sweep
        launch { apexScale.animateTo(1f, animationSpec = tween(260, easing = FastOutSlowInEasing)) }
        launch { textAlpha.animateTo(1f, animationSpec = tween(320, easing = FastOutSlowInEasing)) }
        launch { textOffsetY.animateTo(0f, animationSpec = tween(360, easing = studioEase)) }
        launch { lineProgress.animateTo(1f, animationSpec = tween(380, easing = studioEase)) }

        delay(480L)

        // Phase 3: Smooth studio curtain dissolve into already-loaded Discover Home
        launch { exitScale.animateTo(1.045f, animationSpec = tween(260, easing = FastOutSlowInEasing)) }
        exitAlpha.animateTo(0f, animationSpec = tween(260, easing = FastOutSlowInEasing))
        onFinished()
    }

    val crimsonAccent = Color(0xFFDC2626)
    val bladeColor = pal.textPrimary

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
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Precision Geometric V-Prism Emblem
            Canvas(modifier = Modifier.size(96.dp)) {
                val w = size.width
                val h = size.height
                val p = strokeProgress.value

                // Outer V blades drawn symmetrically from top corners down to apex
                val leftStart = Offset(w * 0.16f, h * 0.18f)
                val rightStart = Offset(w * 0.84f, h * 0.18f)
                val apex = Offset(w * 0.50f, h * 0.84f)

                val leftCur = Offset(
                    x = leftStart.x + (apex.x - leftStart.x) * p,
                    y = leftStart.y + (apex.y - leftStart.y) * p
                )
                val rightCur = Offset(
                    x = rightStart.x + (apex.x - rightStart.x) * p,
                    y = rightStart.y + (apex.y - rightStart.y) * p
                )

                val stroke = Stroke(
                    width = w * 0.105f,
                    cap = StrokeCap.Square,
                    join = StrokeJoin.Miter
                )

                val leftPath = Path().apply {
                    moveTo(leftStart.x, leftStart.y)
                    lineTo(leftCur.x, leftCur.y)
                }
                val rightPath = Path().apply {
                    moveTo(rightStart.x, rightStart.y)
                    lineTo(rightCur.x, rightCur.y)
                }
                drawPath(leftPath, color = bladeColor, style = stroke)
                drawPath(rightPath, color = bladeColor, style = stroke)

                // Inner Leica Crimson Precision Diamond Apex
                val a = apexScale.value
                if (a > 0.01f) {
                    val cx = w * 0.50f
                    val cy = h * 0.44f
                    val rx = w * 0.115f * a
                    val ry = h * 0.155f * a
                    val diamond = Path().apply {
                        moveTo(cx, cy - ry)
                        lineTo(cx + rx, cy)
                        lineTo(cx, cy + ry)
                        lineTo(cx - rx, cy)
                        close()
                    }
                    drawPath(diamond, color = crimsonAccent)
                }
            }

            Spacer(Modifier.height(22.dp))

            Text(
                text = "VELOX",
                color = pal.textPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (4f + (1f - textAlpha.value) * 6f).sp,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value
                    translationY = textOffsetY.value
                }
            )

            Spacer(Modifier.height(10.dp))

            // Hairline precision rule sweeping from center
            Canvas(
                modifier = Modifier
                    .width(92.dp)
                    .height(2.dp)
            ) {
                val half = (size.width / 2f) * lineProgress.value
                val mid = size.width / 2f
                drawLine(
                    color = crimsonAccent.copy(alpha = 0.85f),
                    start = Offset(mid - half, size.height / 2f),
                    end = Offset(mid + half, size.height / 2f),
                    strokeWidth = 2.dp.toPx()
                )
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = "STUDIO AUDIO ENGINE",
                color = pal.textMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                letterSpacing = 2.5.sp,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value * 0.85f
                    translationY = textOffsetY.value * 0.6f
                }
            )
        }
    }
}
