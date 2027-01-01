package com.velox.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.velox.studio.player.TogetherConnectionState
import kotlinx.coroutines.delay
import java.io.File

private val PROFILE_RING_SWATCHES = listOf(
    "" to Color(0xFF3F3F46),
    "#EF253A" to Color(0xFFEF253A),
    "#22C55E" to Color(0xFF22C55E),
    "#3B82F6" to Color(0xFF3B82F6),
    "#A855F7" to Color(0xFFA855F7),
    "#F59E0B" to Color(0xFFF59E0B),
    "#EC4899" to Color(0xFFEC4899)
)

private val PROFILE_MOOD_PRESETS_TR = listOf(
    "Dinlemede",
    "Gece Modu",
    "Birlikte",
    "Kahve & Chill",
    "Sürüşte",
    "Enerjik"
)

private val PROFILE_MOOD_PRESETS_EN = listOf(
    "Listening",
    "Night Drive",
    "Together",
    "Coffee & Chill",
    "On the Road",
    "Energetic"
)

fun parseHexRingColor(hex: String): Color? {
    val clean = hex.trim()
    if (!clean.startsWith("#") || clean.length != 7) return null
    return runCatching { Color(android.graphics.Color.parseColor(clean)) }.getOrNull()
}

/**
 * Reusable circular local user avatar.
 * Renders the saved 512x512 local JPEG if present; otherwise shows a clean
 * typographic initial or minimalist person icon. Supports optional personalized accent ring.
 */
@Composable
fun VeloxAvatar(
    avatarPath: String,
    displayName: String,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier,
    showBorder: Boolean = true,
    ringHex: String = ""
) {
    val pal = LocalVeloxPalette.current
    val avatarFile = remember(avatarPath) {
        if (avatarPath.isNotBlank()) File(avatarPath).takeIf { it.exists() && it.length() > 0L } else null
    }
    val initial = remember(displayName) {
        displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: ""
    }
    val ringColor = remember(ringHex) { parseHexRingColor(ringHex) }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(pal.bgSurfaceElevated)
            .then(
                when {
                    ringColor != null -> Modifier.border(
                        width = if (size >= 64.dp) 2.5.dp else 1.75.dp,
                        color = ringColor,
                        shape = CircleShape
                    )
                    showBorder -> Modifier.border(
                        width = 0.75.dp,
                        color = pal.border,
                        shape = CircleShape
                    )
                    else -> Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        if (avatarFile != null) {
            AsyncImage(
                model = avatarFile,
                contentDescription = displayName.ifBlank { "Profile" },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else if (initial.isNotBlank()) {
            Text(
                text = initial,
                color = pal.textPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = (size.value * 0.40f).sp
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = "Profile",
                tint = pal.textSecondary,
                modifier = Modifier.size(size * 0.48f)
            )
        }
    }
}

/**
 * Circular avatar for remote Together room members, Active Friends, and Chat bubbles.
 * Decodes compact 128x128 Base64 JPEG bytes in memory (memoized by Base64 string) and falls back
 * gracefully to clean typographic initials when the peer hasn't set a photo yet.
 */
@Composable
fun VeloxRemoteAvatar(
    avatarB64: String,
    displayName: String,
    size: Dp = 38.dp,
    ringHex: String = "",
    showOnlineDot: Boolean = false,
    modifier: Modifier = Modifier
) {
    val pal = LocalVeloxPalette.current
    val decodedBytes = remember(avatarB64) {
        if (avatarB64.isNotBlank()) {
            runCatching { android.util.Base64.decode(avatarB64, android.util.Base64.DEFAULT) }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
        } else null
    }
    val initial = remember(displayName) {
        displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: ""
    }
    val ringColor = remember(ringHex) { parseHexRingColor(ringHex) }

    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(pal.bgSurfaceElevated)
                .then(
                    if (ringColor != null) {
                        Modifier.border(
                            width = if (size >= 44.dp) 2.2.dp else 1.5.dp,
                            color = ringColor,
                            shape = CircleShape
                        )
                    } else {
                        Modifier.border(0.75.dp, pal.border, CircleShape)
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (decodedBytes != null) {
                AsyncImage(
                    model = decodedBytes,
                    contentDescription = displayName.ifBlank { "Member" },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (initial.isNotBlank()) {
                Text(
                    text = initial,
                    color = pal.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = (size.value * 0.40f).sp
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Person,
                    contentDescription = "Member",
                    tint = pal.textSecondary,
                    modifier = Modifier.size(size * 0.48f)
                )
            }
        }
        if (showOnlineDot) {
            Box(
                modifier = Modifier
                    .size((size.value * 0.27f).coerceIn(8f, 12f).dp)
                    .align(Alignment.BottomEnd)
                    .clip(CircleShape)
                    .background(Color(0xFF22C55E))
                    .border(1.5.dp, pal.bgCanvas, CircleShape)
            )
        }
    }
}

/**
 * Clean 2-Step First-Launch Onboarding:
 * Step 1: Personalized Local Profile (Photo, Name, Bio, Ring Accent, Status Pill)
 * Step 2: Private Sync Server Setup ("Hadi sunucu ayarlarımızı kuralım") with live auth verify & Skip
 */
@Composable
fun ProfileSetupScreen(
    viewModel: VeloxViewModel,
    strings: UiStrings
) {
    val pal = LocalVeloxPalette.current
    val view = LocalView.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val together by viewModel.togetherClient.state.collectAsState()
    val isTr = settings.language != "en"

    var step by remember { mutableIntStateOf(0) } // 0 = Profile, 1 = Server Setup
    var name by remember { mutableStateOf(settings.profileName) }
    var bio by remember { mutableStateOf(settings.profileBio) }
    var statusBadge by remember { mutableStateOf(settings.profileStatusBadge) }
    var ringHex by remember { mutableStateOf(settings.profileAvatarRingHex) }
    var isSavingPhoto by remember { mutableStateOf(false) }
    var photoError by remember { mutableStateOf("") }

    var serverUrl by remember { mutableStateOf(settings.togetherServerUrl) }
    var accessKey by remember { mutableStateOf(settings.togetherAccessKey) }
    var showPassword by remember { mutableStateOf(false) }
    var waitingForAuth by remember { mutableStateOf(false) }
    var connectTimeoutMsg by remember { mutableStateOf("") }

    BackHandler(enabled = step == 1) {
        waitingForAuth = false
        step = 0
    }

    // Auto-complete onboarding smoothly the instant server auth succeeds, or surface timeout cleanly!
    LaunchedEffect(waitingForAuth, together.connectionState, together.errorMessage) {
        if (waitingForAuth && together.isOnline) {
            waitingForAuth = false
            connectTimeoutMsg = ""
            viewModel.notifyUser(if (isTr) "Sunucuya bağlandın · Çevrimiçisin" else "Connected · You're online")
            viewModel.finishOnboarding()
        } else if (waitingForAuth && together.connectionState == TogetherConnectionState.DISCONNECTED && together.errorMessage.isNotBlank()) {
            waitingForAuth = false
        }
    }

    LaunchedEffect(waitingForAuth) {
        if (waitingForAuth) {
            delay(10_000L)
            if (waitingForAuth && !together.isOnline) {
                waitingForAuth = false
                viewModel.disconnectTogetherServer()
                connectTimeoutMsg = if (isTr) {
                    "Sunucuya ulaşılamadı · Adresi ve internetini kontrol et"
                } else {
                    "Could not reach server · Check address and internet"
                }
            }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            isSavingPhoto = true
            photoError = ""
            viewModel.pickProfileAvatar(uri) { err ->
                isSavingPhoto = false
                if (err != null) photoError = err
            }
        }
    }
    val docFallbackPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isSavingPhoto = true
            photoError = ""
            viewModel.pickProfileAvatar(uri) { err ->
                isSavingPhoto = false
                if (err != null) photoError = err
            }
        }
    }

    fun launchPhotoPicker() {
        VeloxHaptics.tick(view)
        try {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: Throwable) {
            runCatching { docFallbackPicker.launch(arrayOf("image/*")) }
        }
    }

    val hasAvatar = settings.profileAvatarPath.isNotBlank() && File(settings.profileAvatarPath).exists()
    val moods = if (isTr) PROFILE_MOOD_PRESETS_TR else PROFILE_MOOD_PRESETS_EN

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgCanvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 24.dp, vertical = 14.dp)
    ) {
        // Minimal Step Top Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (step == 1) {
                IconButton(
                    onClick = {
                        waitingForAuth = false
                        step = 0
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = pal.textPrimary)
                }
            } else {
                Spacer(Modifier.width(36.dp))
            }

            // 2-Segment Minimal Step Dots
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(if (step == 0) 22.dp else 7.dp)
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(if (step == 0) pal.accentBg else pal.border)
                )
                Box(
                    modifier = Modifier
                        .width(if (step == 1) 22.dp else 7.dp)
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(if (step == 1) pal.accentBg else pal.border)
                )
            }

            TextButton(onClick = {
                waitingForAuth = false
                if (step == 0) {
                    viewModel.saveLocalProfile(name = name, bio = bio, statusBadge = statusBadge, avatarRingHex = ringHex, markCompleted = false)
                    step = 1
                } else {
                    viewModel.finishOnboarding()
                }
            }) {
                Text(strings.profileSkipBtn, color = pal.textMuted, fontSize = 14.sp)
            }
        }

        AnimatedContent(
            targetState = step,
            transitionSpec = {
                if (targetState > initialState) {
                    (slideInHorizontally { it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 3 } + fadeOut())
                } else {
                    (slideInHorizontally { -it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { it / 3 } + fadeOut())
                }
            },
            modifier = Modifier.weight(1f),
            label = "onboarding_step"
        ) { activeStep ->
            if (activeStep == 0) {
                // ==================== STEP 1: PROFILE PERSONALIZATION ====================
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(Modifier.height(14.dp))

                    ProfileAvatarPickerCircle(
                        avatarPath = settings.profileAvatarPath,
                        displayName = name,
                        ringHex = ringHex,
                        size = 104.dp,
                        isLoading = isSavingPhoto,
                        editLabel = if (isTr) "Fotoğraf" else "Photo",
                        onClick = { launchPhotoPicker() }
                    )

                    if (hasAvatar) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = strings.profileRemovePhoto,
                            color = pal.textMuted,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { viewModel.removeProfileAvatar() }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }

                    if (photoError.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(photoError, color = pal.danger, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }

                    Spacer(Modifier.height(18.dp))

                    Text(
                        text = strings.profileSetupTitle,
                        color = pal.textPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isTr) "Arkadaşların seni bu profille görecek" else "Friends will see you with this profile",
                        color = pal.textMuted,
                        fontSize = 13.sp
                    )

                    Spacer(Modifier.height(20.dp))

                    ProfileGroupedForm(
                        name = name,
                        onNameChange = { name = it.take(28) },
                        bio = bio,
                        onBioChange = { bio = it.take(48) },
                        nameLabel = strings.profileNameLabel,
                        namePlaceholder = strings.profileNameHint,
                        bioLabel = if (isTr) "Not" else "Bio",
                        bioPlaceholder = strings.profileBioHint,
                        cardBg = pal.bgSurface
                    )

                    Spacer(Modifier.height(18.dp))

                    // Subtle Avatar Ring Color Picker
                    ProfileRingColorPicker(
                        selectedHex = ringHex,
                        label = if (isTr) "Çerçeve Rengi" else "Accent Ring",
                        onSelect = {
                            VeloxHaptics.tick(view)
                            ringHex = it
                        }
                    )

                    Spacer(Modifier.height(14.dp))

                    // Subtle Mood / Status Tag Chips
                    ProfileMoodChipRow(
                        selectedMood = statusBadge,
                        moods = moods,
                        label = if (isTr) "Durum" else "Status",
                        onToggle = { picked ->
                            VeloxHaptics.tick(view)
                            statusBadge = if (statusBadge == picked) "" else picked
                        }
                    )

                    Spacer(Modifier.height(26.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(pal.accentBg)
                            .clickable {
                                VeloxHaptics.confirm(view)
                                viewModel.saveLocalProfile(
                                    name = name,
                                    bio = bio,
                                    statusBadge = statusBadge,
                                    avatarRingHex = ringHex,
                                    markCompleted = false
                                )
                                step = 1
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isTr) "Devam Et" else "Continue",
                            color = pal.accentFg,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                }
            } else {
                // ==================== STEP 2: SERVER SETUP ====================
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(Modifier.height(24.dp))

                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(pal.bgSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Group,
                            contentDescription = null,
                            tint = pal.accentBg,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    Spacer(Modifier.height(20.dp))

                    Text(
                        text = if (isTr) "Hadi sunucu ayarlarını kuralım" else "Set up your private server",
                        color = pal.textPrimary,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (isTr) {
                            "Aynı sunucudaki arkadaşlarını canlı aktif gör, tek tıkla davet et ve aynı saniyede şarkı dinle."
                        } else {
                            "See friends live on your private server, send 1-tap invites, and listen in lockstep."
                        },
                        color = pal.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )

                    Spacer(Modifier.height(26.dp))

                    // Clean Grouped Server Credentials Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(pal.bgSurface)
                    ) {
                        ProfileInlineFieldRow(
                            label = if (isTr) "Sunucu" else "Server",
                            value = serverUrl,
                            placeholder = "wss://...",
                            onValueChange = { serverUrl = it.trim() }
                        )
                        HorizontalDivider(
                            color = pal.border.copy(alpha = 0.55f),
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isTr) "Şifre" else "Password",
                                color = pal.textMuted,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.width(68.dp)
                            )
                            Box(modifier = Modifier.weight(1f)) {
                                if (accessKey.isEmpty()) {
                                    Text(
                                        text = if (isTr) "Sunucu şifresi" else "Server password",
                                        color = pal.textMuted.copy(alpha = 0.6f),
                                        fontSize = 15.sp
                                    )
                                }
                                BasicTextField(
                                    value = accessKey,
                                    onValueChange = { accessKey = it.trim() },
                                    singleLine = true,
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    textStyle = TextStyle(
                                        color = pal.textPrimary,
                                        fontSize = 15.sp,
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    cursorBrush = SolidColor(pal.accentBg),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            IconButton(
                                onClick = { showPassword = !showPassword },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = null,
                                    tint = pal.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    val activeErr = together.errorMessage.ifBlank { connectTimeoutMsg }
                    if (activeErr.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = activeErr,
                            color = pal.danger,
                            fontSize = 12.5.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.danger.copy(alpha = 0.10f))
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }

                    Spacer(Modifier.height(26.dp))

                    val isConnecting = waitingForAuth && !together.isOnline
                    val canConnect = serverUrl.isNotBlank() && accessKey.isNotBlank() && !isConnecting

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (canConnect || isConnecting) pal.accentBg else pal.bgSurfaceElevated)
                            .clickable(enabled = canConnect) {
                                VeloxHaptics.confirm(view)
                                connectTimeoutMsg = ""
                                waitingForAuth = true
                                viewModel.saveServerFromOnboarding(
                                    serverUrl = serverUrl,
                                    accessKey = accessKey,
                                    displayName = name.ifBlank { "VELOX" }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isConnecting) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = pal.accentFg,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (isTr) "Bağlanıyor..." else "Connecting...",
                                    color = pal.accentFg,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        } else {
                            Text(
                                text = if (isTr) "Bağlan & Başla" else "Connect & Start",
                                color = if (canConnect) pal.accentFg else pal.textMuted,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Text(
                        text = if (isTr) "Şimdilik geç, sonra Ayarlar'dan eklerim" else "Skip for now, set up later",
                        color = pal.textMuted,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                waitingForAuth = false
                                viewModel.finishOnboarding()
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )

                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (isTr) "Bilgilerin yalnızca bu cihazda güvenle saklanır." else "Credentials stay securely on this device only.",
                        color = pal.textMuted.copy(alpha = 0.7f),
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(14.dp))
                }
            }
        }
    }
}

/**
 * Apple Music / iOS-style Minimal Profile Edit Sheet.
 * Includes Avatar Photo, Custom Ring Color, Mood Status, Bio, Live Stats Summary, and Server shortcut.
 */
@Composable
fun ProfileEditSheet(
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onOpenTogether: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val stats by viewModel.libraryStore.stats.collectAsState()
    val together by viewModel.togetherClient.state.collectAsState()
    val isTr = settings.language != "en"

    var name by remember(settings.profileName) { mutableStateOf(settings.profileName) }
    var bio by remember(settings.profileBio) { mutableStateOf(settings.profileBio) }
    var statusBadge by remember(settings.profileStatusBadge) { mutableStateOf(settings.profileStatusBadge) }
    var ringHex by remember(settings.profileAvatarRingHex) { mutableStateOf(settings.profileAvatarRingHex) }
    var isSavingPhoto by remember { mutableStateOf(false) }
    var photoError by remember { mutableStateOf("") }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            isSavingPhoto = true
            photoError = ""
            viewModel.pickProfileAvatar(uri) { err ->
                isSavingPhoto = false
                if (err != null) photoError = err
            }
        }
    }
    val docFallbackPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isSavingPhoto = true
            photoError = ""
            viewModel.pickProfileAvatar(uri) { err ->
                isSavingPhoto = false
                if (err != null) photoError = err
            }
        }
    }

    fun launchPhotoPicker() {
        VeloxHaptics.tick(view)
        try {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: Throwable) {
            runCatching { docFallbackPicker.launch(arrayOf("image/*")) }
        }
    }

    val hasAvatar = settings.profileAvatarPath.isNotBlank() && File(settings.profileAvatarPath).exists()
    val moods = if (isTr) PROFILE_MOOD_PRESETS_TR else PROFILE_MOOD_PRESETS_EN
    val listenedMins = (stats.totalListenedSeconds / 60L).coerceAtLeast(0L)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .navigationBarsPadding()
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Native iOS/Apple Sheet Top Bar: Cancel — Title — Save
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = strings.cancel,
                color = pal.textMuted,
                fontSize = 15.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onDismiss() }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
            )
            Text(
                text = strings.profileSetupTitle,
                color = pal.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = strings.profileSaveBtn,
                color = pal.accentBg,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        VeloxHaptics.confirm(view)
                        viewModel.saveLocalProfile(
                            name = name,
                            bio = bio,
                            statusBadge = statusBadge,
                            avatarRingHex = ringHex
                        )
                        onDismiss()
                    }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
            )
        }

        // Clean Avatar Circle with Integrated Subtle Bottom Edit Label
        ProfileAvatarPickerCircle(
            avatarPath = settings.profileAvatarPath,
            displayName = name,
            ringHex = ringHex,
            size = 94.dp,
            isLoading = isSavingPhoto,
            editLabel = if (isTr) "Değiştir" else "Edit",
            onClick = { launchPhotoPicker() }
        )

        if (hasAvatar) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = strings.profileRemovePhoto,
                color = pal.textMuted,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { viewModel.removeProfileAvatar() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        if (photoError.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(photoError, color = pal.danger, fontSize = 12.sp, textAlign = TextAlign.Center)
        }

        Spacer(Modifier.height(12.dp))

        // Compact Identity + Stats Strip (tap ID to copy)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(pal.bgCanvas)
                    .clickable {
                        VeloxHaptics.confirm(view)
                        runCatching {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("VELOX ID", settings.myVeloxId))
                        }
                        viewModel.notifyUser(if (isTr) "ID kopyalandı: ${settings.myVeloxId}" else "Copied: ${settings.myVeloxId}")
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = settings.myVeloxId,
                    color = pal.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Rounded.ContentCopy, null, tint = pal.textMuted, modifier = Modifier.size(12.dp))
            }
            if (stats.totalPlays > 0) {
                Text(
                    text = if (isTr) "${stats.totalPlays} çalma · $listenedMins dk" else "${stats.totalPlays} plays · ${listenedMins}m",
                    color = pal.textMuted,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(pal.bgCanvas)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // Single Clean Hairline-Divided Form Card
        ProfileGroupedForm(
            name = name,
            onNameChange = { name = it.take(28) },
            bio = bio,
            onBioChange = { bio = it.take(48) },
            nameLabel = strings.profileNameLabel,
            namePlaceholder = strings.profileNameHint,
            bioLabel = if (isTr) "Not" else "Bio",
            bioPlaceholder = strings.profileBioHint,
            cardBg = pal.bgCanvas
        )

        Spacer(Modifier.height(16.dp))

        ProfileRingColorPicker(
            selectedHex = ringHex,
            label = if (isTr) "Çerçeve Rengi" else "Accent Ring",
            onSelect = {
                VeloxHaptics.tick(view)
                ringHex = it
            }
        )

        Spacer(Modifier.height(14.dp))

        ProfileMoodChipRow(
            selectedMood = statusBadge,
            moods = moods,
            label = if (isTr) "Durum" else "Status",
            onToggle = { picked ->
                VeloxHaptics.tick(view)
                statusBadge = if (statusBadge == picked) "" else picked
            }
        )

        if (onOpenTogether != null) {
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(pal.bgCanvas)
                    .clickable {
                        VeloxHaptics.tick(view)
                        onOpenTogether()
                    }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (together.isOnline) Color(0xFF22C55E) else pal.textMuted.copy(alpha = 0.5f))
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isTr) "Arkadaşlar & Sunucu" else "Friends & Server",
                        color = pal.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = when {
                            together.isInRoom -> if (isTr) "Jam odasında · #${together.roomCode}" else "In Jam · #${together.roomCode}"
                            together.isOnline -> if (isTr) "Çevrimiçi · ${together.onlineUsers.size} kişi aktif" else "Online · ${together.onlineUsers.size} active"
                            settings.togetherServerUrl.isNotBlank() -> if (isTr) "Sunucu kayıtlı · Bağlan" else "Server saved · Connect"
                            else -> if (isTr) "Özel sunucunu bağla" else "Connect your private server"
                        },
                        color = if (together.isOnline) Color(0xFF4ADE80) else pal.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = pal.textMuted, modifier = Modifier.size(18.dp))
            }
        }

        Spacer(Modifier.height(14.dp))

        // Pinned Song ("Sabitlenen Şarkı") — shown on your Room Profile Card so partner can 1-tap play!
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(pal.bgCanvas)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (isTr) "Sabitlenen Şarkı" else "Pinned Song",
                    color = pal.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (settings.profilePinnedTrackId.isNotBlank()) {
                    Text(
                        text = if (isTr) "Kaldır" else "Clear",
                        color = pal.danger,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                VeloxHaptics.tick(view)
                                viewModel.clearPinnedTrackFromProfile()
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            if (settings.profilePinnedTrackTitle.isNotBlank()) {
                Text(
                    text = "♪ ${settings.profilePinnedTrackTitle}" +
                        if (settings.profilePinnedTrackArtist.isNotBlank()) " — ${settings.profilePinnedTrackArtist}" else "",
                    color = pal.accentBg,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                Text(
                    text = if (isTr) "Profilinde görünecek favori şarkını sabitle" else "Pin your favorite song to your profile card",
                    color = pal.textMuted,
                    fontSize = 12.sp
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(pal.bgSurfaceElevated)
                    .clickable {
                        VeloxHaptics.confirm(view)
                        viewModel.pinCurrentTrackToProfile()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isTr) "Şu An Çalanı Sabitle" else "Pin Currently Playing",
                    color = pal.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Text(
            text = strings.profileLocalPrivacyNote,
            color = pal.textMuted.copy(alpha = 0.75f),
            fontSize = 11.sp
        )

        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun ProfileRingColorPicker(
    selectedHex: String,
    label: String,
    onSelect: (String) -> Unit
) {
    val pal = LocalVeloxPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = pal.textMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PROFILE_RING_SWATCHES.forEach { (hex, color) ->
                val active = selectedHex.equals(hex, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(color)
                        .then(
                            if (active) {
                                Modifier.border(2.dp, pal.textPrimary, CircleShape)
                            } else {
                                Modifier.border(1.dp, pal.border.copy(alpha = 0.6f), CircleShape)
                            }
                        )
                        .clickable { onSelect(hex) },
                    contentAlignment = Alignment.Center
                ) {
                    if (active) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileMoodChipRow(
    selectedMood: String,
    moods: List<String>,
    label: String,
    onToggle: (String) -> Unit
) {
    val pal = LocalVeloxPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = pal.textMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 4.dp)
        ) {
            items(moods, key = { it }) { mood ->
                val active = selectedMood == mood
                Text(
                    text = mood,
                    color = if (active) pal.accentFg else pal.textSecondary,
                    fontSize = 12.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (active) pal.accentBg else pal.bgSurfaceElevated)
                        .clickable { onToggle(mood) }
                        .padding(horizontal = 13.dp, vertical = 7.dp)
                )
            }
        }
    }
}

@Composable
private fun ProfileAvatarPickerCircle(
    avatarPath: String,
    displayName: String,
    ringHex: String,
    size: Dp,
    isLoading: Boolean,
    editLabel: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        VeloxAvatar(
            avatarPath = avatarPath,
            displayName = displayName,
            size = size,
            showBorder = true,
            ringHex = ringHex
        )
        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(Color.Black.copy(alpha = 0.52f))
                    .padding(vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = editLabel,
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun ProfileGroupedForm(
    name: String,
    onNameChange: (String) -> Unit,
    bio: String,
    onBioChange: (String) -> Unit,
    nameLabel: String,
    namePlaceholder: String,
    bioLabel: String,
    bioPlaceholder: String,
    cardBg: Color
) {
    val pal = LocalVeloxPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
    ) {
        ProfileInlineFieldRow(
            label = nameLabel,
            value = name,
            placeholder = namePlaceholder,
            onValueChange = onNameChange
        )
        HorizontalDivider(
            color = pal.border.copy(alpha = 0.55f),
            thickness = 0.5.dp,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        ProfileInlineFieldRow(
            label = bioLabel,
            value = bio,
            placeholder = bioPlaceholder,
            onValueChange = onBioChange
        )
    }
}

@Composable
private fun ProfileInlineFieldRow(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit
) {
    val pal = LocalVeloxPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = pal.textMuted,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(68.dp)
        )
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = pal.textMuted.copy(alpha = 0.6f),
                    fontSize = 15.sp
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = pal.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Normal
                ),
                cursorBrush = SolidColor(pal.accentBg),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
