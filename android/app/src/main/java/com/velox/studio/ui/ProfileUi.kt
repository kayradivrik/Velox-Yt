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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddAPhoto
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import java.io.File

/**
 * Reusable circular local user avatar.
 * Renders the saved 512x512 local JPEG if present; otherwise shows a clean
 * typographic initial or minimalist person icon.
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
            .background(pal.bgSurfaceElevated)
            .then(
                if (showBorder) {
                    Modifier.border(
                        width = 1.dp,
                        color = pal.border,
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
                fontWeight = FontWeight.SemiBold,
                fontSize = (size.value * 0.42f).sp
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = "Profile",
                tint = pal.textSecondary,
                modifier = Modifier.size(size * 0.5f)
            )
        }
    }
}

/**
 * Minimalist first-launch local profile setup screen.
 * Shown once after launch animation; zero cloud sync, zero visual noise.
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
        unfocusedBorderColor = Color.Transparent,
        focusedTextColor = pal.textPrimary,
        unfocusedTextColor = pal.textPrimary,
        cursorColor = pal.accentBg,
        focusedLabelColor = pal.textSecondary,
        unfocusedLabelColor = pal.textMuted,
        focusedContainerColor = pal.bgSurface,
        unfocusedContainerColor = pal.bgSurface
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgCanvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Quiet Skip button at top-right
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = { viewModel.skipProfileSetup() }) {
                Text(
                    text = strings.profileSkipBtn,
                    color = pal.textMuted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Spacer(Modifier.height(24.dp))

        // Crisp circular photo picker
        Box(
            modifier = Modifier
                .size(120.dp)
                .clickable { imagePicker.launch("image/*") },
            contentAlignment = Alignment.Center
        ) {
            VeloxAvatar(
                avatarPath = settings.profileAvatarPath,
                displayName = name,
                size = 118.dp,
                showBorder = true
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(pal.bgSurfaceElevated)
                    .border(1.5.dp, pal.bgCanvas, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.AddAPhoto,
                    contentDescription = strings.profileAddPhoto,
                    tint = pal.textPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (hasAvatar) strings.profileChangePhoto else strings.profileAddPhoto,
                color = pal.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { imagePicker.launch("image/*") }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
            if (hasAvatar) {
                Text(
                    text = strings.profileRemovePhoto,
                    color = pal.textMuted,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { viewModel.removeProfileAvatar() }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }

        Spacer(Modifier.height(28.dp))

        Text(
            text = strings.profileSetupTitle,
            color = pal.textPrimary,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = strings.profileSetupSubtitle,
            color = pal.textMuted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(28.dp))

        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(28) },
            placeholder = { Text(strings.profileNameHint, color = pal.textMuted) },
            label = { Text(strings.profileNameLabel, fontSize = 12.sp) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = bio,
            onValueChange = { bio = it.take(48) },
            placeholder = { Text(strings.profileBioHint, color = pal.textMuted) },
            label = { Text(strings.profileBioLabel, fontSize = 12.sp) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(28.dp))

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
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(Modifier.height(14.dp))

        // Quiet unboxed caption below CTA
        Text(
            text = strings.profileLocalPrivacyNote,
            color = pal.textMuted,
            fontSize = 11.sp,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(16.dp))
    }
}

/**
 * Clean Modal Bottom Sheet for editing the local profile anytime.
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
        unfocusedBorderColor = Color.Transparent,
        focusedTextColor = pal.textPrimary,
        unfocusedTextColor = pal.textPrimary,
        cursorColor = pal.accentBg,
        focusedLabelColor = pal.textSecondary,
        unfocusedLabelColor = pal.textMuted,
        focusedContainerColor = pal.bgCanvas,
        unfocusedContainerColor = pal.bgCanvas
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 8.dp)
            .navigationBarsPadding()
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = strings.profileSetupTitle,
            color = pal.textPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )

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
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(pal.bgSurfaceElevated)
                    .border(1.5.dp, pal.bgSurface, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.AddAPhoto,
                    contentDescription = strings.profileChangePhoto,
                    tint = pal.textPrimary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (hasAvatar) strings.profileChangePhoto else strings.profileAddPhoto,
                color = pal.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { imagePicker.launch("image/*") }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
            if (hasAvatar) {
                Text(
                    text = strings.profileRemovePhoto,
                    color = pal.textMuted,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { viewModel.removeProfileAvatar() }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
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

        Spacer(Modifier.height(2.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.bgCanvas)
                    .clickable { onDismiss() },
                contentAlignment = Alignment.Center
            ) {
                Text(strings.cancel, color = pal.textSecondary, fontWeight = FontWeight.Medium)
            }
            Box(
                modifier = Modifier
                    .weight(1.4f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.accentBg)
                    .clickable {
                        viewModel.saveLocalProfile(name = name, bio = bio)
                        onDismiss()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(strings.profileSaveBtn, color = pal.accentFg, fontWeight = FontWeight.SemiBold)
            }
        }

        Text(
            text = strings.profileLocalPrivacyNote,
            color = pal.textMuted,
            fontSize = 11.sp,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(4.dp))
    }
}
