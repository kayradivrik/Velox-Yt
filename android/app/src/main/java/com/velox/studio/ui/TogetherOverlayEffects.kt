package com.velox.studio.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velox.studio.player.TogetherChatMessage
import com.velox.studio.player.TogetherMember
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Clean native Android top notification pill when partner sends a room chat message
 * while the chat sheet is closed. Tap to jump straight into Room Chat.
 */
@Composable
fun TogetherFloatingChatToast(
    message: TogetherChatMessage?,
    members: List<TogetherMember>,
    visible: Boolean,
    onTapOpenChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalVeloxPalette.current
    val sender = remember(message, members) {
        message?.let { m -> members.firstOrNull { it.id == m.senderId } }
    }

    AnimatedVisibility(
        visible = visible && message != null,
        enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(tween(180)),
        exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(tween(180)),
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        if (message != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(pal.bgSurfaceElevated.copy(alpha = 0.96f))
                    .border(1.dp, pal.border, RoundedCornerShape(16.dp))
                    .clickable { onTapOpenChat() }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                VeloxRemoteAvatar(
                    avatarB64 = sender?.avatarB64.orEmpty(),
                    displayName = message.senderName,
                    ringHex = sender?.avatarRingHex.orEmpty(),
                    size = 32.dp,
                    showOnlineDot = true
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = message.senderName,
                        color = pal.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Text(
                        text = message.text,
                        color = pal.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private data class FloatingParticle(
    val id: Long,
    val emoji: String,
    val xSeed: Float
)

/**
 * Subtle, silky-smooth floating emoji particles along the right edge when partner sends a reaction.
 */
@Composable
fun TogetherFloatingReactionBurst(
    reactionEvent: Pair<Long, String>?,
    modifier: Modifier = Modifier
) {
    val particles = remember { mutableStateListOf<FloatingParticle>() }

    LaunchedEffect(reactionEvent) {
        val ev = reactionEvent ?: return@LaunchedEffect
        val (ts, emoji) = ev
        repeat(4) { idx ->
            val p = FloatingParticle(id = ts + idx, emoji = emoji, xSeed = (idx - 1.5f) * 18f)
            particles.add(p)
            delay(110L)
        }
    }

    if (particles.isEmpty()) return

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(end = 26.dp, bottom = 110.dp),
        contentAlignment = Alignment.BottomEnd
    ) {
        particles.forEach { p ->
            RisingEmojiParticle(
                particle = p,
                onFinished = { particles.remove(p) }
            )
        }
    }
}

@Composable
private fun RisingEmojiParticle(
    particle: FloatingParticle,
    onFinished: () -> Unit
) {
    val progress = remember(particle.id) { Animatable(0f) }
    LaunchedEffect(particle.id) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 1_550, easing = FastOutSlowInEasing)
        )
        onFinished()
    }
    val p = progress.value
    val yOffsetPx = (-p * 420f).roundToInt()
    val xOffsetPx = (particle.xSeed + sin(p * 6.28f) * 18f).roundToInt()
    val alpha = when {
        p < 0.15f -> p / 0.15f
        p > 0.72f -> ((1f - p) / 0.28f).coerceIn(0f, 1f)
        else -> 1f
    }

    Text(
        text = particle.emoji,
        fontSize = (24f + p * 6f).sp,
        modifier = Modifier
            .offset { IntOffset(xOffsetPx, yOffsetPx) }
            .alpha(alpha)
    )
}
