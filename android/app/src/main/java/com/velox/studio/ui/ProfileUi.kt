package com.velox.studio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import java.io.File

/**
 * Reusable circular local user avatar.
 * Renders the saved 512x512 local JPEG if present; otherwise shows a crisp
 * monogram initial or minimalist person icon.
 */
@Composable
fun VeloxAvatar(
    avatarPath: String,
    displayName: String,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier,
    showBorder: Boolean = true
) {
    val pal = LocalVeloxPalette.current
    val avatarFile = remember(avatarPath) {
        if (avatarPath.isNotBlank()) File(avatarPath).takeIf { it.exists() && it.length() > 0L } else null
    }
    val initial = remember(displayName) {
        displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: ""
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(pal.bgSurfaceElevated, pal.bgSurface)
                )
            )
            .then(
                if (showBorder) {
                    Modifier.border(
                        width = if (size >= 64.dp) 1.5.dp else 1.dp,
                        color = if (avatarFile != null) pal.accentBg.copy(alpha = 0.55f) else pal.border,
                        shape = CircleShape
                    )
                } else Modifier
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
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.42f).sp
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = "Profile",
                tint = pal.textSecondary,
                modifier = Modifier.size(size * 0.52f)
            )
        }
    }
}

/**
 * First-launch 100% Local Profile onboarding screen.
 * Shown once right after the launch animation until the user taps Start or Skip.
 */
@Composable
fun ProfileSetupScreen(
    viewModel: VeloxViewModel,
    strings: UiStrings
) {
    val pal = LocalVeloxPalette.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    var name by remember { mutableStateOf(settings.profileName) }
    var bio by remember { mutableStateOf(settings.profileBio) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) viewModel.pickProfileAvatar(uri)
    }

    val hasAvatar = settings.profileAvatarPath.isNotBlank() && File(settings.profileAvatarPath).exists()

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = pal.accentBg,
        unfocusedBorderColor = pal.border,
        focusedTextColor = pal.textPrimary,
        unfocusedTextColor = pal.textPrimary,
        cursorColor = pal.accentBg,
        focusedLabelColor = pal.accentBg,
        unfocusedLabelColor = pal.textMuted,
        focusedContainerColor = pal.bgSurface,
        unfocusedContainerColor = pal.bgSurface
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgCanvas)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        pal.accentBg.copy(alpha = 0.14f),
                        Color.Transparent,
                        Color.Transparent
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar with subtle Skip action
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.profileWelcomeBadge,
                    color = pal.accentBg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = { viewModel.skipProfileSetup() }) {
                    Text(
                        text = strings.profileSkipBtn,
                        color = pal.textMuted,
                        fontSize = 13.sp
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            Text(
                text = strings.profileSetupTitle,
                color = pal.textPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = strings.profileSetupSubtitle,
                color = pal.textSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 8.dp)
            )

            Spacer(Modifier.height(30.dp))

            // Interactive Circular Photo Picker
            Box(
                modifier = Modifier
                    .size(118.dp)
                    .clickable { imagePicker.launch("image/*") },
                contentAlignment = Alignment.Center
            ) {
                VeloxAvatar(
                    avatarPath = settings.profileAvatarPath,
                    displayName = name,
                    size = 116.dp,
                    showBorder = true
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(pal.accentBg)
                        .border(2.5.dp, pal.bgCanvas, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddAPhoto,
                        contentDescription = strings.profileAddPhoto,
                        tint = pal.accentFg,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (hasAvatar) strings.profileChangePhoto else strings.profileAddPhoto,
                    color = pal.accentBg,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { imagePicker.launch("image/*") }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
                if (hasAvatar) {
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
            }

            Spacer(Modifier.height(26.dp))

            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(28) },
                label = { Text(strings.profileNameLabel, fontSize = 12.sp) },
                placeholder = { Text(strings.profileNameHint, color = pal.textMuted) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = bio,
                onValueChange = { bio = it.take(48) },
                label = { Text(strings.profileBioLabel, fontSize = 12.sp) },
                placeholder = { Text(strings.profileBioHint, color = pal.textMuted) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(18.dp))

            // 100% Local Privacy Guarantee Badge
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.bgSurface)
                    .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = Color(0xFF4ADE80),
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = strings.profileLocalPrivacyNote,
                    color = pal.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(28.dp))

            // Primary Start Button
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(pal.accentBg)
                    .clickable {
                        viewModel.saveLocalProfile(name = name, bio = bio)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = strings.profileStartBtn,
                    color = pal.accentFg,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.height(14.dp))
        }
    }
}

/**
 * Modal Bottom Sheet for editing the local profile anytime (Home header avatar or Settings).
 */
@Composable
fun ProfileEditSheet(
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onDismiss: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    var name by remember(settings.profileName) { mutableStateOf(settings.profileName) }
    var bio by remember(settings.profileBio) { mutableStateOf(settings.profileBio) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) viewModel.pickProfileAvatar(uri)
    }

    val hasAvatar = settings.profileAvatarPath.isNotBlank() && File(settings.profileAvatarPath).exists()

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = pal.accentBg,
        unfocusedBorderColor = pal.border,
        focusedTextColor = pal.textPrimary,
        unfocusedTextColor = pal.textPrimary,
        cursorColor = pal.accentBg,
        focusedLabelColor = pal.accentBg,
        unfocusedLabelColor = pal.textMuted,
        focusedContainerColor = pal.bgCanvas,
        unfocusedContainerColor = pal.bgCanvas
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .navigationBarsPadding()
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = strings.profileSectionHeader,
                color = pal.accentBg,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                letterSpacing = 1.8.sp
            )
            Text(
                text = strings.profileSetupTitle,
                color = pal.textPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Box(
            modifier = Modifier
                .size(100.dp)
                .clickable { imagePicker.launch("image/*") },
            contentAlignment = Alignment.Center
        ) {
            VeloxAvatar(
                avatarPath = settings.profileAvatarPath,
                displayName = name,
                size = 98.dp,
                showBorder = true
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(pal.accentBg)
                    .border(2.dp, pal.bgSurface, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.AddAPhoto,
                    contentDescription = strings.profileChangePhoto,
                    tint = pal.accentFg,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (hasAvatar) strings.profileChangePhoto else strings.profileAddPhoto,
                color = pal.accentBg,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { imagePicker.launch("image/*") }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
            if (hasAvatar) {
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
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(28) },
            label = { Text(strings.profileNameLabel, fontSize = 12.sp) },
            placeholder = { Text(strings.profileNameHint, color = pal.textMuted) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = bio,
            onValueChange = { bio = it.take(48) },
            label = { Text(strings.profileBioLabel, fontSize = 12.sp) },
            placeholder = { Text(strings.profileBioHint, color = pal.textMuted) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(pal.bgCanvas)
                .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Rounded.Lock, null, tint = Color(0xFF4ADE80), modifier = Modifier.size(14.dp))
            Text(
                text = strings.profileLocalPrivacyNote,
                color = pal.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.bgCanvas)
                    .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                    .clickable { onDismiss() },
                contentAlignment = Alignment.Center
            ) {
                Text(strings.cancel, color = pal.textSecondary, fontWeight = FontWeight.Medium)
            }
            Box(
                modifier = Modifier
                    .weight(1.4f)
                    .height(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.accentBg)
                    .clickable {
                        viewModel.saveLocalProfile(name = name, bio = bio)
                        onDismiss()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(strings.profileSaveBtn, color = pal.accentFg, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(Modifier.height(6.dp))
    }
}
