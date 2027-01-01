package com.velox.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velox.studio.player.TogetherConnectionState

/**
 * Calm, Minimalist VELOX Together & Private Friends Sheet.
 * - Progressive disclosure: hides server URL/ACCESS_KEY inside a clean collapsible drawer
 *   so day-to-day usage shows only Create Room / Join Room or Friends.
 * - Zero technical jargon, zero stacked wireframe borders.
 */
@Composable
fun TogetherSheet(
    viewModel: VeloxViewModel,
    strings: UiStrings
) {
    val pal = LocalVeloxPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val friends by viewModel.libraryStore.friends.collectAsState()
    val playlists by viewModel.libraryStore.playlists.collectAsState()
    val together by viewModel.togetherClient.state.collectAsState()
    var showSharePlaylistPicker by remember { mutableStateOf(false) }
    val pendingJamCode by viewModel.pendingJamJoinCode.collectAsState()
    val isTr = settings.language != "en"

    // 0 = Room, 1 = Active & Friends (auto-select Friends tab if anyone is online and user isn't in a room yet!)
    var activeTab by remember {
        mutableIntStateOf(
            if ((together.onlineUsers.isNotEmpty() || friends.isNotEmpty()) && !together.isInRoom && pendingJamCode.isBlank()) 1 else 0
        )
    }
    var showServerDrawer by remember { mutableStateOf(settings.togetherServerUrl.isBlank() || (pendingJamCode.isNotBlank() && settings.togetherAccessKey.isBlank())) }
    var showAddFriend by remember { mutableStateOf(false) }
    var showServerPassword by remember { mutableStateOf(false) }

    var serverUrl by remember(settings.togetherServerUrl) { mutableStateOf(settings.togetherServerUrl) }
    var accessKey by remember(settings.togetherAccessKey) { mutableStateOf(settings.togetherAccessKey) }
    var displayName by remember(settings.togetherDisplayName, settings.profileName) {
        mutableStateOf(settings.profileName.ifBlank { settings.togetherDisplayName.ifBlank { "VELOX" } })
    }
    var joinCode by remember { mutableStateOf(pendingJamCode) }
    var hostOnlyOnCreate by remember { mutableStateOf(true) }

    LaunchedEffect(pendingJamCode) {
        if (pendingJamCode.length == 6) {
            activeTab = 0
            joinCode = pendingJamCode
            if (settings.togetherAccessKey.isBlank()) {
                showServerDrawer = true
            }
            viewModel.clearPendingJamJoinCode()
        }
    }

    var newFriendCode by remember { mutableStateOf("") }
    var newFriendName by remember { mutableStateOf("") }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = pal.bgCanvas,
        unfocusedContainerColor = pal.bgCanvas,
        focusedBorderColor = pal.accentBg,
        unfocusedBorderColor = Color.Transparent,
        focusedTextColor = pal.textPrimary,
        unfocusedTextColor = pal.textPrimary
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 10.dp)
            .navigationBarsPadding()
            .imePadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Minimal Header: Title on left, compact tappable VLX-ID chip on right
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.togetherTitle,
                    color = pal.textPrimary,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp
                )
                if (together.isOnline) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF22C55E))
                    )
                }
            }
            // Compact tappable Friend Code pill (tap to copy!)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(pal.bgCanvas)
                    .clickable {
                        VeloxHaptics.confirm(view)
                        runCatching {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("VELOX ID", settings.myVeloxId))
                        }
                        viewModel.notifyUser(if (isTr) "Kod kopyalandı: ${settings.myVeloxId}" else "Copied: ${settings.myVeloxId}")
                    }
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = settings.myVeloxId,
                    color = pal.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.width(5.dp))
                Icon(Icons.Rounded.ContentCopy, null, tint = pal.textMuted, modifier = Modifier.size(13.dp))
            }
        }

        // Sleek 2-Segment Switcher: Room | Friends
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(pal.bgCanvas)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val friendsTabLabel = if (together.onlineUsers.isNotEmpty()) {
                if (isTr) "Aktif (${together.onlineUsers.size})" else "Active (${together.onlineUsers.size})"
            } else {
                "${strings.friendsTab} (${friends.size})"
            }
            listOf(
                0 to (if (isTr) "Oda" else "Room"),
                1 to friendsTabLabel
            ).forEach { (idx, label) ->
                val active = activeTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (active) pal.bgSurfaceElevated else Color.Transparent)
                        .clickable {
                            VeloxHaptics.tick(view)
                            activeTab = idx
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (active) pal.textPrimary else pal.textMuted,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                    )
                }
            }
        }

        if (together.errorMessage.isNotBlank()) {
            Text(
                text = together.errorMessage,
                color = pal.danger,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(pal.danger.copy(alpha = 0.10f))
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            )
        }

        if (activeTab == 0) {
            // ==================== TAB 0: ROOM ====================
            when (together.connectionState) {
                TogetherConnectionState.CONNECTING -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = pal.accentBg, strokeWidth = 2.5.dp)
                            Spacer(Modifier.height(12.dp))
                            Text(strings.togetherConnecting, color = pal.textSecondary, fontSize = 13.sp)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(pal.bgCanvas)
                            .clickable { viewModel.disconnectTogetherServer() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(strings.cancel, color = pal.textSecondary, fontWeight = FontWeight.Medium)
                    }
                }

                TogetherConnectionState.IN_ROOM -> {
                    val formattedCode = if (together.roomCode.length == 6) {
                        "${together.roomCode.substring(0, 3)} ${together.roomCode.substring(3)}"
                    } else together.roomCode
                    val jamInviteUrl = remember(together.serverUrl, settings.togetherServerUrl, together.roomCode) {
                        com.velox.studio.player.TogetherSyncClient.buildJamInviteUrl(
                            serverUrl = together.serverUrl.ifBlank { settings.togetherServerUrl },
                            roomCode = together.roomCode
                        )
                    }

                    // Clean Room Code Stage
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(pal.bgCanvas)
                            .clickable {
                                VeloxHaptics.confirm(view)
                                runCatching {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("VELOX Room", together.roomCode))
                                }
                                viewModel.notifyUser(if (isTr) "Oda kodu kopyalandı" else "Room code copied")
                            }
                            .padding(vertical = 20.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (together.isReconnecting) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFFF59E0B).copy(alpha = 0.16f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = Color(0xFFF59E0B),
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = if (isTr) "Bağlantı yenileniyor..." else "Reconnecting...",
                                    color = Color(0xFFF59E0B),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                        } else if (together.members.size >= 2 && !together.isHost && together.syncDriftMs > 0L) {
                            val locked = together.isSyncLocked
                            val badgeColor = if (locked) Color(0xFF22C55E) else Color(0xFFF59E0B)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(badgeColor.copy(alpha = 0.15f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(badgeColor)
                                )
                                Text(
                                    text = if (locked) {
                                        if (isTr) "Senkron Kilitli · ±${together.syncDriftMs} ms" else "Sync Locked · ±${together.syncDriftMs} ms"
                                    } else {
                                        if (isTr) "Eşitleniyor · ${together.syncDriftMs} ms" else "Syncing · ${together.syncDriftMs} ms"
                                    },
                                    color = badgeColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                        Text(
                            text = formattedCode,
                            color = pal.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 5.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${together.members.size} ${if (isTr) "dinleyici" else "listening"} · ${together.rttMs} ms · ${strings.togetherCopyCode}",
                            color = pal.textMuted,
                            fontSize = 12.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = when {
                                together.isHost -> if (isTr) "Sen yönetiyorsun · Şarkı değiştirince herkeste anında değişir" else "You're hosting · Track changes sync instantly"
                                else -> if (isTr) "Jam oturumu aktif · Host şarkı açınca anında başlar" else "Jam active · Syncs automatically with host"
                            },
                            color = pal.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // 1-Tap Jam Invite Link Bar: Copy Link | Share Link
                    if (jamInviteUrl.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(pal.bgCanvas)
                                    .clickable {
                                        VeloxHaptics.confirm(view)
                                        runCatching {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("VELOX Jam Link", jamInviteUrl))
                                        }
                                        viewModel.notifyUser(if (isTr) "Jam davet linki kopyalandı!" else "Jam invite link copied!")
                                    }
                                    .padding(horizontal = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Link, null, tint = pal.accentBg, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isTr) "Linki Kopyala" else "Copy Jam Link",
                                    color = pal.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(pal.bgSurfaceElevated)
                                    .clickable {
                                        VeloxHaptics.tick(view)
                                        runCatching {
                                            val shareText = if (isTr) {
                                                "VELOX Jam'e katıl (tek tıkla birlikte dinleyelim):\n$jamInviteUrl"
                                            } else {
                                                "Join my VELOX Jam session:\n$jamInviteUrl"
                                            }
                                            val intent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareText)
                                            }
                                            context.startActivity(Intent.createChooser(intent, if (isTr) "Jam Linkini Paylaş" else "Share Jam Link"))
                                        }
                                    }
                                    .padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Share, null, tint = pal.textPrimary, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isTr) "Paylaş" else "Share",
                                    color = pal.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    // Room Member Profile Cards (Avatar + Ring + Status Badge + Bio + 1-Tap Add Friend!)
                    val savedFriendIds = remember(friends) { friends.map { it.veloxId }.toSet() }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(pal.bgCanvas)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (isTr) "Odadakiler (${together.members.size})" else "In Room (${together.members.size})",
                            color = pal.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.5.sp
                        )
                        together.members.forEachIndexed { idx, m ->
                            val isMe = m.id == together.myClientId || (m.veloxId.isNotBlank() && m.veloxId == settings.myVeloxId)
                            val canAddFriend = !isMe && m.veloxId.isNotBlank() && !savedFriendIds.contains(m.veloxId)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isMe && settings.profileAvatarPath.isNotBlank()) {
                                    Box {
                                        VeloxAvatar(
                                            avatarPath = settings.profileAvatarPath,
                                            displayName = m.name,
                                            ringHex = settings.profileAvatarRingHex.ifBlank { m.avatarRingHex },
                                            size = 44.dp
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(11.dp)
                                                .align(Alignment.BottomEnd)
                                                .clip(CircleShape)
                                                .background(Color(0xFF22C55E))
                                        )
                                    }
                                } else {
                                    VeloxRemoteAvatar(
                                        avatarB64 = m.avatarB64,
                                        displayName = m.name,
                                        ringHex = m.avatarRingHex,
                                        size = 44.dp,
                                        showOnlineDot = true
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = if (isMe) "${m.name} (${if (isTr) "Sen" else "You"})" else m.name,
                                            color = pal.textPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (m.isHost) {
                                            Text(
                                                text = "HOST",
                                                color = pal.accentFg,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(pal.accentBg)
                                                    .padding(horizontal = 6.dp, vertical = 1.5.dp)
                                            )
                                        }
                                        val badge = if (isMe) settings.profileStatusBadge.ifBlank { m.statusBadge } else m.statusBadge
                                        if (badge.isNotBlank()) {
                                            Text(
                                                text = badge,
                                                color = Color(0xFF4ADE80),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(Color(0x1F22C55E))
                                                    .padding(horizontal = 7.dp, vertical = 1.5.dp)
                                            )
                                        }
                                    }
                                    val bioText = if (isMe) settings.profileBio.ifBlank { m.bio } else m.bio
                                    if (bioText.isNotBlank()) {
                                        Text(
                                            text = bioText,
                                            color = pal.textSecondary,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    val pin = m.pinnedTrack
                                    if (pin != null && pin.title.isNotBlank()) {
                                        Text(
                                            text = "♪ ${pin.title}",
                                            color = pal.accentBg,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    VeloxHaptics.tick(view)
                                                    viewModel.playPinnedTrack(pin)
                                                }
                                                .padding(vertical = 2.dp)
                                        )
                                    }
                                }
                                if (canAddFriend) {
                                    Spacer(Modifier.width(8.dp))
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(pal.bgSurfaceElevated)
                                            .clickable {
                                                VeloxHaptics.confirm(view)
                                                viewModel.addVeloxFriend(m.veloxId, m.name)
                                            }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(Icons.Rounded.Add, null, tint = pal.accentBg, modifier = Modifier.size(14.dp))
                                        Text(
                                            text = if (isTr) "Ekle" else "Add",
                                            color = pal.textPrimary,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                            if (idx < together.members.lastIndex) {
                                HorizontalDivider(color = pal.border.copy(alpha = 0.4f), thickness = 0.5.dp)
                            }
                        }
                    }

                    if (together.isHost) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(pal.bgCanvas)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(strings.togetherHostOnly, color = pal.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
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
                                .height(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(pal.accentBg)
                                .clickable {
                                    VeloxHaptics.confirm(view)
                                    viewModel.triggerLocalReaction("♥")
                                },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Favorite, null, tint = pal.accentFg, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.togetherSendHeart, color = pal.accentFg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                        Box(
                            modifier = Modifier
                                .height(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(pal.danger.copy(alpha = 0.14f))
                                .clickable { viewModel.leaveTogetherRoom() }
                                .padding(horizontal = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(strings.togetherLeave, color = pal.danger, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }

                    TogetherMiniChatCard(
                        messages = together.chatMessages,
                        myClientId = together.myClientId,
                        unreadCount = together.unreadChatCount,
                        isTurkish = isTr,
                        members = together.members,
                        initiallyExpanded = true,
                        listMaxHeight = 180.dp,
                        onSendMessage = { viewModel.togetherClient.sendChatMessage(it) },
                        onSendReaction = { viewModel.triggerLocalReaction(it) },
                        onMarkRead = { viewModel.togetherClient.markChatRead() }
                    )

                    // Shared Room Queue & Collaborative Playlist ("Ortak Sıra & Ortak Liste")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(pal.bgCanvas)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (isTr) "Ortak Sıra (${together.sharedQueue.size})" else "Shared Queue (${together.sharedQueue.size})",
                                color = pal.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (playlists.isNotEmpty()) {
                                    Text(
                                        text = if (isTr) "+ Liste" else "+ Playlist",
                                        color = pal.textPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(pal.bgSurfaceElevated)
                                            .clickable {
                                                VeloxHaptics.tick(view)
                                                showSharePlaylistPicker = !showSharePlaylistPicker
                                            }
                                            .padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                                Text(
                                    text = if (isTr) "Kaydet" else "Save",
                                    color = pal.accentFg,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(pal.accentBg)
                                        .clickable {
                                            VeloxHaptics.confirm(view)
                                            viewModel.saveSharedQueueAsPlaylist()
                                        }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }

                        AnimatedVisibility(visible = showSharePlaylistPicker && playlists.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(playlists, key = { it.id }) { pl ->
                                    Text(
                                        text = "${pl.name} (${pl.trackIds.size})",
                                        color = pal.textPrimary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(pal.bgSurfaceElevated)
                                            .clickable {
                                                VeloxHaptics.confirm(view)
                                                viewModel.sharePlaylistToRoom(pl.id)
                                                showSharePlaylistPicker = false
                                            }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        if (together.sharedQueue.isEmpty()) {
                            Text(
                                text = if (isTr) "Herhangi bir şarkıda 'Sıraya Ekle' de veya yukarıdan liste paylaş" else "Tap 'Add to Queue' on any song or share a playlist above",
                                color = pal.textMuted,
                                fontSize = 11.5.sp
                            )
                        } else {
                            together.sharedQueue.take(8).forEachIndexed { qIdx, qItem ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            VeloxHaptics.tick(view)
                                            viewModel.playSharedQueueItem(qItem)
                                        }
                                        .padding(vertical = 4.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = qItem.title,
                                            color = pal.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val addedTag = if (qItem.addedByName.isNotBlank()) {
                                            if (isTr) "${qItem.addedByName} ekledi" else "Added by ${qItem.addedByName}"
                                        } else qItem.artist
                                        Text(
                                            text = addedTag,
                                            color = pal.textMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.togetherClient.removeFromSharedQueue(qItem.videoId) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Rounded.Close, null, tint = pal.textMuted, modifier = Modifier.size(15.dp))
                                    }
                                }
                                if (qIdx < minOf(together.sharedQueue.lastIndex, 7)) {
                                    HorizontalDivider(color = pal.border.copy(alpha = 0.35f), thickness = 0.5.dp)
                                }
                            }
                        }
                    }
                }

                TogetherConnectionState.ONLINE, TogetherConnectionState.DISCONNECTED -> {
                    // Primary Action: Create Room
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(pal.accentBg)
                            .clickable {
                                VeloxHaptics.tick(view)
                                if (serverUrl.isBlank()) {
                                    showServerDrawer = true
                                } else {
                                    viewModel.createTogetherRoom(serverUrl, accessKey, displayName, hostOnlyOnCreate)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(strings.togetherCreateRoom, color = pal.accentFg, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }

                    // Secondary Action: Join by 6-Digit Code
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = joinCode,
                            onValueChange = { raw ->
                                val parsed = com.velox.studio.player.TogetherSyncClient.parseJamInviteUri(raw)
                                joinCode = parsed?.roomCode ?: raw.filter { c -> c.isDigit() }.take(6)
                                if (!parsed?.serverUrl.isNullOrBlank()) {
                                    serverUrl = parsed!!.serverUrl
                                }
                            },
                            placeholder = { Text(if (isTr) "6 haneli kod veya Jam linki" else "6-digit code or Jam link", color = pal.textMuted, fontSize = 13.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = fieldColors,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .height(54.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(pal.bgSurfaceElevated)
                                .clickable {
                                    VeloxHaptics.tick(view)
                                    if (serverUrl.isBlank()) {
                                        showServerDrawer = true
                                    } else {
                                        viewModel.joinTogetherRoom(serverUrl, accessKey, joinCode, displayName)
                                    }
                                }
                                .padding(horizontal = 20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(strings.togetherJoinRoom, color = pal.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }

                    // Collapsible Private Server Drawer (keeps daily screen super calm!)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(pal.bgCanvas)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showServerDrawer = !showServerDrawer }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Tune, null, tint = pal.textMuted, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = if (isTr) "Sunucu Ayarları" else "Server Settings",
                                color = pal.textSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = when {
                                    together.isOnline -> strings.friendsOnline
                                    serverUrl.isNotBlank() -> (if (isTr) "Hazır" else "Ready")
                                    else -> (if (isTr) "Ayarla" else "Setup")
                                },
                                color = if (together.isOnline) Color(0xFF4ADE80) else pal.textMuted,
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = if (showServerDrawer) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = pal.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        AnimatedVisibility(visible = showServerDrawer) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                val innerFieldColors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = pal.bgSurface,
                                    unfocusedContainerColor = pal.bgSurface,
                                    focusedBorderColor = pal.accentBg,
                                    unfocusedBorderColor = Color.Transparent,
                                    focusedTextColor = pal.textPrimary,
                                    unfocusedTextColor = pal.textPrimary
                                )
                                OutlinedTextField(
                                    value = serverUrl,
                                    onValueChange = { serverUrl = it },
                                    placeholder = { Text("wss://sync.example.com", color = pal.textMuted, fontSize = 12.sp) },
                                    label = { Text(if (isTr) "Sunucu" else "Server", fontSize = 11.sp) },
                                    singleLine = true,
                                    colors = innerFieldColors,
                                    shape = RoundedCornerShape(11.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = accessKey,
                                    onValueChange = { accessKey = it },
                                    label = { Text(if (isTr) "Şifre" else "Password", fontSize = 11.sp) },
                                    singleLine = true,
                                    visualTransformation = if (showServerPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showServerPassword = !showServerPassword }) {
                                            Icon(
                                                imageVector = if (showServerPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                contentDescription = null,
                                                tint = pal.textMuted,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    },
                                    colors = innerFieldColors,
                                    shape = RoundedCornerShape(11.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(strings.togetherHostOnly, color = pal.textSecondary, fontSize = 13.sp)
                                    Switch(
                                        checked = hostOnlyOnCreate,
                                        onCheckedChange = { hostOnlyOnCreate = it },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = pal.accentFg,
                                            checkedTrackColor = pal.accentBg
                                        )
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (together.isOnline) pal.danger.copy(alpha = 0.14f) else pal.bgSurfaceElevated)
                                        .clickable {
                                            if (together.isOnline) {
                                                viewModel.disconnectTogetherServer()
                                            } else {
                                                viewModel.connectTogetherOnline(serverUrl, accessKey, displayName)
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (together.isOnline) strings.disconnectServerBtn else strings.goOnlineBtn,
                                        color = if (together.isOnline) pal.danger else pal.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // ==================== TAB 1: FRIENDS ====================
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            if (!together.isOnline) {
                                if (serverUrl.isNotBlank() && accessKey.isNotBlank()) {
                                    viewModel.connectTogetherOnline(serverUrl, accessKey, displayName)
                                } else {
                                    activeTab = 0
                                    showServerDrawer = true
                                }
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (together.isOnline) strings.friendsOnline else (if (isTr) "Bağlı değil · Bağlan" else "Offline · Connect"),
                        color = if (together.isOnline) Color(0xFF4ADE80) else pal.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(pal.bgCanvas)
                        .clickable { showAddFriend = !showAddFriend }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (showAddFriend) Icons.Rounded.Close else Icons.Rounded.Add,
                        contentDescription = null,
                        tint = pal.accentBg,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(strings.addFriendBtn, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }

            AnimatedVisibility(visible = showAddFriend) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(pal.bgCanvas)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val addFieldColors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = pal.bgSurface,
                        unfocusedContainerColor = pal.bgSurface,
                        focusedBorderColor = pal.accentBg,
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = pal.textPrimary,
                        unfocusedTextColor = pal.textPrimary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newFriendCode,
                            onValueChange = { newFriendCode = it.uppercase().take(12) },
                            placeholder = { Text("VLX-7K9M2Q", color = pal.textMuted, fontSize = 12.sp) },
                            singleLine = true,
                            colors = addFieldColors,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = newFriendName,
                            onValueChange = { newFriendName = it.take(20) },
                            placeholder = { Text(strings.friendNicknameHint, color = pal.textMuted, fontSize = 12.sp) },
                            singleLine = true,
                            colors = addFieldColors,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.accentBg)
                            .clickable {
                                if (newFriendCode.isNotBlank()) {
                                    VeloxHaptics.confirm(view)
                                    viewModel.addVeloxFriend(newFriendCode, newFriendName)
                                    newFriendCode = ""
                                    newFriendName = ""
                                    showAddFriend = false
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(strings.addFriendBtn, color = pal.accentFg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            val friendNickMap = remember(friends) { friends.associate { it.veloxId to it.nickname } }
            val onlineUsers = together.onlineUsers
            val onlineIds = remember(onlineUsers) { onlineUsers.map { it.veloxId }.toSet() }
            val offlineSavedFriends = remember(friends, onlineIds) {
                friends.filterNot { onlineIds.contains(it.veloxId) }
            }

            if (onlineUsers.isNotEmpty()) {
                Text(
                    text = if (isTr) "Şu An Aktif (${onlineUsers.size})" else "Active Now (${onlineUsers.size})",
                    color = Color(0xFF4ADE80),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 4.dp)
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(pal.bgCanvas)
                ) {
                    onlineUsers.forEachIndexed { idx, user ->
                        val shownName = friendNickMap[user.veloxId]?.ifBlank { user.name } ?: user.name.ifBlank { user.veloxId }
                        val inRoomCode = user.roomCode
                        val sameRoom = together.isInRoom && inRoomCode.isNotBlank() && inRoomCode == together.roomCode
                        val canJoinRoom = inRoomCode.length == 6 && inRoomCode != together.roomCode
                        val subtitle = when {
                            user.trackTitle.isNotBlank() -> "♪ ${user.trackTitle}"
                            sameRoom -> if (isTr) "Seninle aynı odada" else "In your Jam"
                            canJoinRoom -> if (isTr) "Jam odasında · #$inRoomCode" else "In Jam · #$inRoomCode"
                            user.statusBadge.isNotBlank() && user.bio.isNotBlank() -> "${user.statusBadge} · ${user.bio}"
                            user.statusBadge.isNotBlank() -> user.statusBadge
                            user.bio.isNotBlank() -> user.bio
                            else -> strings.friendsOnline
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            VeloxRemoteAvatar(
                                avatarB64 = user.avatarB64,
                                displayName = shownName,
                                ringHex = user.avatarRingHex,
                                size = 42.dp,
                                showOnlineDot = true
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = shownName,
                                    color = pal.textPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = subtitle,
                                    color = if (user.trackTitle.isNotBlank() || sameRoom) Color(0xFF4ADE80) else pal.textSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val pin = user.pinnedTrack
                                if (pin != null && pin.title.isNotBlank() && user.trackTitle.isBlank()) {
                                    Text(
                                        text = "♪ ${pin.title}",
                                        color = pal.accentBg,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.clickable {
                                            VeloxHaptics.tick(view)
                                            viewModel.playPinnedTrack(pin)
                                        }
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            if (!friendNickMap.containsKey(user.veloxId) && user.veloxId.isNotBlank() && user.veloxId != settings.myVeloxId) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(pal.bgSurfaceElevated)
                                        .clickable {
                                            VeloxHaptics.confirm(view)
                                            viewModel.addVeloxFriend(user.veloxId, shownName)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Add, null, tint = pal.accentBg, modifier = Modifier.size(16.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            if (sameRoom) {
                                Text(
                                    text = if (isTr) "Odadasın" else "In Room",
                                    color = Color(0xFF4ADE80),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0x2222C55E))
                                        .padding(horizontal = 11.dp, vertical = 6.dp)
                                )
                            } else {
                                val actionLabel = if (canJoinRoom) strings.togetherJoinRoom else strings.inviteFriendBtn
                                Text(
                                    text = actionLabel,
                                    color = pal.accentFg,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(pal.accentBg)
                                        .clickable {
                                            VeloxHaptics.confirm(view)
                                            if (canJoinRoom) {
                                                viewModel.joinTogetherRoom(serverUrl, accessKey, inRoomCode, displayName)
                                                activeTab = 0
                                            } else {
                                                viewModel.inviteFriendToListen(user.veloxId)
                                                activeTab = 0
                                            }
                                        }
                                        .padding(horizontal = 13.dp, vertical = 7.dp)
                                )
                            }
                        }
                        if (idx < onlineUsers.lastIndex) {
                            HorizontalDivider(
                                color = pal.border.copy(alpha = 0.45f),
                                thickness = 0.5.dp,
                                modifier = Modifier.padding(start = 66.dp, end = 14.dp)
                            )
                        }
                    }
                }
            }

            if (offlineSavedFriends.isNotEmpty()) {
                if (onlineUsers.isNotEmpty()) {
                    Text(
                        text = if (isTr) "Çevrimdışı" else "Offline",
                        color = pal.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(pal.bgCanvas)
                ) {
                    offlineSavedFriends.forEachIndexed { idx, friend ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box {
                                VeloxAvatar(avatarPath = "", displayName = friend.nickname, size = 38.dp, showBorder = false)
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .align(Alignment.BottomEnd)
                                        .clip(CircleShape)
                                        .background(pal.textMuted.copy(alpha = 0.45f))
                                )
                            }
                            Spacer(Modifier.width(12.dp))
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
                                    text = friend.veloxId,
                                    color = pal.textMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (together.isOnline) {
                                Text(
                                    text = strings.inviteFriendBtn,
                                    color = pal.textPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(pal.bgSurfaceElevated)
                                        .clickable {
                                            VeloxHaptics.confirm(view)
                                            viewModel.inviteFriendToListen(friend.veloxId)
                                            activeTab = 0
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            IconButton(
                                onClick = {
                                    VeloxHaptics.remove(view)
                                    viewModel.removeVeloxFriend(friend.veloxId)
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, null, tint = pal.textMuted, modifier = Modifier.size(17.dp))
                            }
                        }
                        if (idx < offlineSavedFriends.lastIndex) {
                            HorizontalDivider(
                                color = pal.border.copy(alpha = 0.45f),
                                thickness = 0.5.dp,
                                modifier = Modifier.padding(start = 64.dp, end = 14.dp)
                            )
                        }
                    }
                }
            }

            if (onlineUsers.isEmpty() && offlineSavedFriends.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (together.isOnline) {
                            if (isTr) "Şu an sunucuda başka aktif kimse yok" else "No one else is active on your server right now"
                        } else {
                            if (isTr) "Sunucuna bağlandığında aktif kişiler burada görünür" else "Connect your server to see active friends here"
                        },
                        color = pal.textMuted,
                        fontSize = 13.sp
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}
