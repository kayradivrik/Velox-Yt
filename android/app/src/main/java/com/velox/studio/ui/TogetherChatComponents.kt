package com.velox.studio.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velox.studio.player.TogetherChatMessage
import com.velox.studio.player.TogetherMember
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val QUICK_CHAT_EMOJIS = listOf("♥", "🔥", "😂", "👏", "😍")

/**
 * Compact collapsible live room chat card for inline use below Video Player or inside TogetherSheet.
 */
@Composable
fun TogetherMiniChatCard(
    messages: List<TogetherChatMessage>,
    myClientId: String,
    unreadCount: Int,
    isTurkish: Boolean,
    members: List<TogetherMember> = emptyList(),
    initiallyExpanded: Boolean = true,
    listMaxHeight: Dp = 175.dp,
    onSendMessage: (String) -> Unit,
    onSendReaction: (String) -> Unit,
    onMarkRead: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalVeloxPalette.current
    val view = LocalView.current
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    var draft by remember { mutableStateOf("") }

    LaunchedEffect(expanded, messages.size) {
        if (expanded && unreadCount > 0) {
            onMarkRead()
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(pal.bgCanvas)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    VeloxHaptics.tick(view)
                    expanded = !expanded
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF22C55E))
                )
                Icon(
                    imageVector = Icons.Rounded.ChatBubbleOutline,
                    contentDescription = null,
                    tint = pal.textPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (isTurkish) "Oda Sohbeti" else "Room Chat",
                    color = pal.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (!expanded && unreadCount > 0) {
                    Text(
                        text = "$unreadCount",
                        color = pal.accentFg,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(pal.accentBg)
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                } else if (messages.isNotEmpty()) {
                    Text(
                        text = "${messages.size}",
                        color = pal.textMuted,
                        fontSize = 11.sp
                    )
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = pal.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TogetherChatMessageList(
                    messages = messages,
                    myClientId = myClientId,
                    members = members,
                    isTurkish = isTurkish,
                    maxHeight = listMaxHeight
                )
                TogetherQuickReactionRow(
                    onSendReaction = { emoji ->
                        VeloxHaptics.tick(view)
                        onSendReaction(emoji)
                    }
                )
                TogetherChatInputRow(
                    draft = draft,
                    onDraftChange = { draft = it.take(240) },
                    isTurkish = isTurkish,
                    onSend = {
                        val trimmed = draft.trim()
                        if (trimmed.isNotBlank()) {
                            VeloxHaptics.tick(view)
                            onSendMessage(trimmed)
                            draft = ""
                        }
                    }
                )
            }
        }
    }
}

/**
 * Sleek half-height ModalBottomSheet body for chatting while listening to music in Full Player.
 */
@Composable
fun TogetherChatSheetContent(
    roomCode: String,
    memberCount: Int,
    messages: List<TogetherChatMessage>,
    myClientId: String,
    isTurkish: Boolean,
    members: List<TogetherMember> = emptyList(),
    onSendMessage: (String) -> Unit,
    onSendReaction: (String) -> Unit,
    onMarkRead: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val view = LocalView.current
    var draft by remember { mutableStateOf("") }

    LaunchedEffect(messages.size) {
        onMarkRead()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .navigationBarsPadding()
            .imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF22C55E))
                )
                Text(
                    text = if (isTurkish) "Oda Sohbeti" else "Room Chat",
                    color = pal.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "#$roomCode · $memberCount",
                color = pal.textMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }

        TogetherChatMessageList(
            messages = messages,
            myClientId = myClientId,
            members = members,
            isTurkish = isTurkish,
            maxHeight = 290.dp
        )

        TogetherQuickReactionRow(
            onSendReaction = { emoji ->
                VeloxHaptics.tick(view)
                onSendReaction(emoji)
            }
        )

        TogetherChatInputRow(
            draft = draft,
            onDraftChange = { draft = it.take(240) },
            isTurkish = isTurkish,
            onSend = {
                val trimmed = draft.trim()
                if (trimmed.isNotBlank()) {
                    VeloxHaptics.tick(view)
                    onSendMessage(trimmed)
                    draft = ""
                }
            }
        )
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun TogetherChatMessageList(
    messages: List<TogetherChatMessage>,
    myClientId: String,
    members: List<TogetherMember>,
    isTurkish: Boolean,
    maxHeight: Dp
) {
    val pal = LocalVeloxPalette.current
    val listState = rememberLazyListState()
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val memberById = remember(members) { members.associateBy { it.id } }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    if (messages.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(pal.bgSurface),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (isTurkish) "İlk mesajı yaz, anlık sohbet başlasın" else "Send the first message to start chatting",
                color = pal.textMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp, max = maxHeight),
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(messages, key = { it.id }) { msg ->
            val isMine = myClientId.isNotBlank() && msg.senderId == myClientId
            val senderMember = memberById[msg.senderId]
            val timeStr = remember(msg.timestampMs) {
                runCatching { timeFmt.format(Date(msg.timestampMs)) }.getOrDefault("")
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = if (isMine) Alignment.End else Alignment.Start
            ) {
                if (!isMine) {
                    Text(
                        text = msg.senderName,
                        color = pal.textMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 34.dp, bottom = 2.dp)
                    )
                }
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!isMine) {
                        VeloxRemoteAvatar(
                            avatarB64 = senderMember?.avatarB64.orEmpty(),
                            displayName = msg.senderName,
                            ringHex = senderMember?.avatarRingHex.orEmpty(),
                            size = 26.dp
                        )
                    }
                    if (isMine && timeStr.isNotBlank()) {
                        Text(text = timeStr, color = pal.textMuted, fontSize = 9.5.sp)
                    }
                    Box(
                        modifier = Modifier
                            .widthIn(max = 240.dp)
                            .clip(
                                RoundedCornerShape(
                                    topStart = 14.dp,
                                    topEnd = 14.dp,
                                    bottomStart = if (isMine) 14.dp else 4.dp,
                                    bottomEnd = if (isMine) 4.dp else 14.dp
                                )
                            )
                            .background(if (isMine) pal.accentBg else pal.bgSurfaceElevated)
                            .padding(horizontal = 11.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = msg.text,
                            color = if (isMine) pal.accentFg else pal.textPrimary,
                            fontSize = 13.sp,
                            lineHeight = 17.sp
                        )
                    }
                    if (!isMine && timeStr.isNotBlank()) {
                        Text(text = timeStr, color = pal.textMuted, fontSize = 9.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun TogetherQuickReactionRow(
    onSendReaction: (String) -> Unit
) {
    val pal = LocalVeloxPalette.current
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(QUICK_CHAT_EMOJIS) { emoji ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(pal.bgSurfaceElevated)
                    .clickable { onSendReaction(emoji) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(text = emoji, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun TogetherChatInputRow(
    draft: String,
    onDraftChange: (String) -> Unit,
    isTurkish: Boolean,
    onSend: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            modifier = Modifier.weight(1f),
            placeholder = {
                Text(
                    text = if (isTurkish) "Mesaj yaz..." else "Type a message...",
                    color = pal.textMuted,
                    fontSize = 13.sp
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = pal.bgSurface,
                unfocusedContainerColor = pal.bgSurface,
                focusedBorderColor = pal.accentBg,
                unfocusedBorderColor = Color.Transparent,
                focusedTextColor = pal.textPrimary,
                unfocusedTextColor = pal.textPrimary
            )
        )
        val canSend = draft.trim().isNotEmpty()
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (canSend) pal.accentBg else pal.bgSurfaceElevated)
                .clickable(enabled = canSend, onClick = onSend),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = if (isTurkish) "Gönder" else "Send",
                tint = if (canSend) pal.accentFg else pal.textMuted,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}
