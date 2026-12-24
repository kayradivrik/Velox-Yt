package com.velox.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velox.studio.core.VeloxLog
import com.velox.studio.player.TogetherConnectionState

/**
 * VELOX Together & Private Friends Sheet.
 * - Tab 0: Private Friends list (VLX-XXXXXX ID, live "Now Playing" activity, 1-tap Invite / Join).
 * - Tab 1: Private Server Connection (ACCESS_KEY protected) & 6-Digit Sync Room Controls.
 */
@Composable
fun TogetherSheet(
    viewModel: VeloxViewModel,
    strings: UiStrings
) {
    val pal = LocalVeloxPalette.current
    val context = LocalContext.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val friends by viewModel.libraryStore.friends.collectAsState()
    val together by viewModel.togetherClient.state.collectAsState()

    // Default to Friends tab when online with friends, otherwise Server/Room setup tab
    var activeTab by remember { mutableIntStateOf(if (together.isOnline || friends.isNotEmpty()) 0 else 1) }

    var serverUrl by remember(settings.togetherServerUrl) { mutableStateOf(settings.togetherServerUrl) }
    var accessKey by remember(settings.togetherAccessKey) { mutableStateOf(settings.togetherAccessKey) }
    var displayName by remember(settings.togetherDisplayName) {
        mutableStateOf(settings.togetherDisplayName.ifBlank { "VELOX" })
    }
    var joinCode by remember { mutableStateOf("") }
    var hostOnlyOnCreate by remember { mutableStateOf(true) }

    var newFriendCode by remember { mutableStateOf("") }
    var newFriendName by remember { mutableStateOf("") }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = pal.bgCanvas,
        unfocusedContainerColor = pal.bgCanvas,
        focusedBorderColor = pal.accentBg,
        unfocusedBorderColor = pal.border,
        focusedTextColor = pal.textPrimary,
        unfocusedTextColor = pal.textPrimary
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header + Live Connection Status Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "VELOX TOGETHER",
                    color = pal.accentBg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    letterSpacing = 2.sp
                )
                Text(
                    text = strings.togetherTitle,
                    color = pal.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (together.isOnline) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x2222C55E))
                        .border(1.dp, Color(0xFF22C55E).copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF22C55E))
                    )
                    Spacer(Modifier.width(6.dp))
                    val statusTxt = if (together.isInRoom) {
                        "${together.members.size} · ${together.rttMs} ms"
                    } else {
                        "${strings.friendsOnline} · ${together.rttMs} ms"
                    }
                    Text(
                        text = statusTxt,
                        color = Color(0xFF4ADE80),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // My Permanent Personal VELOX Friend Code Banner
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(pal.bgCanvas)
                .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = strings.myFriendCodeLabel,
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    letterSpacing = 1.2.sp
                )
                Text(
                    text = settings.myVeloxId,
                    color = pal.textPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    letterSpacing = 1.5.sp
                )
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(pal.bgSurfaceElevated)
                    .clickable {
                        try {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("VELOX ID", settings.myVeloxId))
                            VeloxLog.info("Together", "Copied personal ID ${settings.myVeloxId}", "ID_COPY")
                        } catch (t: Throwable) {
                            VeloxLog.warn("Together", "Copy ID failed", "COPY_ERR", t)
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.ContentCopy, null, tint = pal.accentBg, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(strings.togetherCopyCode, color = pal.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
        }

        // 2-Tab Switcher: Friends | Room & Private Server
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                0 to "${strings.friendsTab} (${friends.size})",
                1 to strings.roomServerTab
            ).forEach { (idx, label) ->
                val active = activeTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) pal.accentBg else pal.bgCanvas)
                        .border(1.dp, if (active) pal.accentBg else pal.border, RoundedCornerShape(10.dp))
                        .clickable { activeTab = idx },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (active) pal.accentFg else pal.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        if (together.errorMessage.isNotBlank()) {
            Text(
                text = together.errorMessage,
                color = pal.danger,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(pal.bgCanvas)
                    .border(1.dp, pal.danger.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .padding(10.dp)
            )
        }

        if (activeTab == 0) {
            // ======================== TAB 0: PRIVATE FRIENDS ========================
            if (!together.isOnline) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(pal.bgCanvas)
                        .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = strings.friendsGoOnlineHint,
                        color = pal.textSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = strings.goOnlineBtn,
                        color = pal.accentFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.accentBg)
                            .clickable {
                                if (serverUrl.isNotBlank()) {
                                    viewModel.connectTogetherOnline(serverUrl, accessKey, displayName)
                                } else {
                                    activeTab = 1
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }

            // Add Friend by VLX-XXXXXX Code
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.bgCanvas)
                    .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = strings.addFriendHeader,
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newFriendCode,
                        onValueChange = { newFriendCode = it.uppercase().take(12) },
                        placeholder = { Text("VLX-7K9M2Q", color = pal.textMuted, fontSize = 12.sp) },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = newFriendName,
                        onValueChange = { newFriendName = it.take(20) },
                        placeholder = { Text(strings.friendNicknameHint, color = pal.textMuted, fontSize = 12.sp) },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(pal.bgSurfaceElevated)
                        .border(1.dp, pal.border, RoundedCornerShape(9.dp))
                        .clickable {
                            if (newFriendCode.isNotBlank()) {
                                viewModel.addVeloxFriend(newFriendCode, newFriendName)
                                newFriendCode = ""
                                newFriendName = ""
                            }
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.PersonAdd, null, tint = pal.accentBg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(strings.addFriendBtn, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Friends List with Live "Now Playing" + 1-Tap Invite / Join
            if (friends.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(strings.noFriendsYet, color = pal.textMuted, fontSize = 12.sp)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    friends.forEach { friend ->
                        val pres = together.friendPresence[friend.veloxId]
                        val isOnline = pres?.online == true
                        val inRoomCode = pres?.roomCode.orEmpty()
                        val nowPlayingText = if (isOnline && !pres?.trackTitle.isNullOrBlank()) {
                            val art = pres?.trackArtist.orEmpty()
                            if (art.isNotBlank()) "♪ ${pres?.trackTitle} — $art" else "♪ ${pres?.trackTitle}"
                        } else if (isOnline) {
                            strings.friendsOnline
                        } else {
                            strings.friendsOffline
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(pal.bgCanvas)
                                .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (isOnline) Color(0xFF22C55E) else pal.textMuted.copy(alpha = 0.4f))
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = friend.nickname,
                                    color = pal.textPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = nowPlayingText,
                                    color = if (isOnline) Color(0xFF4ADE80) else pal.textMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isOnline) {
                                val actionLabel = if (inRoomCode.length == 6 && inRoomCode != together.roomCode) {
                                    strings.togetherJoinRoom
                                } else {
                                    strings.inviteFriendBtn
                                }
                                Text(
                                    text = actionLabel,
                                    color = pal.accentFg,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(pal.accentBg)
                                        .clickable {
                                            if (inRoomCode.length == 6 && inRoomCode != together.roomCode) {
                                                viewModel.joinTogetherRoom(serverUrl, accessKey, inRoomCode, displayName)
                                            } else {
                                                viewModel.inviteFriendToListen(friend.veloxId)
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                            IconButton(
                                onClick = { viewModel.removeVeloxFriend(friend.veloxId) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, null, tint = pal.textMuted, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                }
            }
        } else {
            // ======================== TAB 1: ROOM & PRIVATE SERVER ========================
            when (together.connectionState) {
                TogetherConnectionState.CONNECTING -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(130.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = pal.accentBg, strokeWidth = 2.5.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(strings.togetherConnecting, color = pal.textSecondary, fontSize = 13.sp)
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.bgSurfaceElevated)
                            .clickable { viewModel.disconnectTogetherServer() },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(strings.cancel, color = pal.textSecondary, fontWeight = FontWeight.Medium)
                    }
                }

                TogetherConnectionState.IN_ROOM -> {
                    val formattedCode = if (together.roomCode.length == 6) {
                        "${together.roomCode.substring(0, 3)} ${together.roomCode.substring(3)}"
                    } else together.roomCode

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(pal.bgCanvas)
                            .border(1.dp, pal.border, RoundedCornerShape(14.dp))
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = strings.togetherRoomCodeLabel,
                            color = pal.textMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            letterSpacing = 1.5.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = formattedCode,
                            color = pal.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 4.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(pal.bgSurfaceElevated)
                                .clickable {
                                    try {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("VELOX Room", together.roomCode))
                                    } catch (t: Throwable) {
                                        VeloxLog.warn("Together", "Copy code failed", "COPY_ERR", t)
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.ContentCopy, null, tint = pal.accentBg, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.togetherCopyCode, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "${strings.togetherListeners} (${together.members.size})",
                            color = pal.textMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(together.members, key = { it.id }) { m ->
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (m.isHost) pal.accentBg.copy(alpha = 0.16f) else pal.bgCanvas)
                                        .border(1.dp, if (m.isHost) pal.accentBg else pal.border, RoundedCornerShape(16.dp))
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.Group, null, tint = pal.accentBg, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = if (m.isHost) "${m.name} (Host)" else m.name,
                                        color = pal.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }

                    if (together.isHost) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(pal.bgCanvas)
                                .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(strings.togetherHostOnly, color = pal.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(strings.togetherHostOnlyDesc, color = pal.textSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = together.hostOnlyControl,
                                onCheckedChange = { viewModel.togetherClient.setControlMode(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = pal.accentFg,
                                    checkedTrackColor = pal.accentBg
                                )
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.accentBg)
                                .clickable { viewModel.togetherClient.sendReaction("♥") },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Favorite, null, tint = pal.accentFg, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.togetherSendHeart, color = pal.accentFg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                        Row(
                            modifier = Modifier
                                .height(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.bgCanvas)
                                .border(1.dp, pal.danger.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                .clickable { viewModel.leaveTogetherRoom() }
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(strings.togetherLeave, color = pal.danger, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }

                TogetherConnectionState.ONLINE, TogetherConnectionState.DISCONNECTED -> {
                    Text(
                        text = strings.togetherDesc,
                        color = pal.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text(strings.togetherServerLabel, fontSize = 12.sp) },
                        placeholder = { Text("ws://YOUR_SERVER_IP:8765", color = pal.textMuted, fontSize = 12.sp) },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = accessKey,
                        onValueChange = { accessKey = it },
                        label = { Text(strings.togetherAccessKeyLabel, fontSize = 12.sp) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it.take(24) },
                        label = { Text(strings.togetherNameLabel, fontSize = 12.sp) },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Connect / Disconnect Online Presence Button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.bgCanvas)
                            .border(
                                1.dp,
                                if (together.isOnline) pal.danger.copy(alpha = 0.55f) else Color(0xFF22C55E).copy(alpha = 0.6f),
                                RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                if (together.isOnline) {
                                    viewModel.disconnectTogetherServer()
                                } else {
                                    viewModel.connectTogetherOnline(serverUrl, accessKey, displayName)
                                }
                            },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (together.isOnline) strings.disconnectServerBtn else strings.goOnlineBtn,
                            color = if (together.isOnline) pal.danger else Color(0xFF4ADE80),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings.togetherHostOnly, color = pal.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(strings.togetherHostOnlyDesc, color = pal.textMuted, fontSize = 11.sp)
                        }
                        Switch(
                            checked = hostOnlyOnCreate,
                            onCheckedChange = { hostOnlyOnCreate = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = pal.accentFg,
                                checkedTrackColor = pal.accentBg
                            )
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(pal.accentBg)
                            .clickable {
                                viewModel.createTogetherRoom(serverUrl, accessKey, displayName, hostOnlyOnCreate)
                            },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(strings.togetherCreateRoom, color = pal.accentFg, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = joinCode,
                            onValueChange = { joinCode = it.filter { c -> c.isDigit() }.take(6) },
                            placeholder = { Text("482910", color = pal.textMuted) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = fieldColors,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Row(
                            modifier = Modifier
                                .height(54.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(pal.bgSurfaceElevated)
                                .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                                .clickable {
                                    viewModel.joinTogetherRoom(serverUrl, accessKey, joinCode, displayName)
                                }
                                .padding(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(strings.togetherJoinRoom, color = pal.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
