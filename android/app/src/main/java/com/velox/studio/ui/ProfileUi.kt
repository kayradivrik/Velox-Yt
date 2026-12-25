package com.velox.studio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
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
                        width = 0.75.dp,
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
 * Minimalist first-launch local profile setup screen (Apple Music / iOS grouped style).
 */
@Composable
fun ProfileSetupScreen(
    viewModel: VeloxViewModel,
    strings: UiStrings
) {
    val pal = LocalVeloxPalette.current
    val view = LocalView.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val isTr = settings.language != "en"
    var name by remember { mutableStateOf(settings.profileName) }
    var bio by remember { mutableStateOf(settings.profileBio) }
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgCanvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = { viewModel.skipProfileSetup() }) {
                Text(strings.profileSkipBtn, color = pal.textMuted, fontSize = 14.sp)
            }
        }

        Spacer(Modifier.height(26.dp))

        // Clean Avatar Picker with Subtle Inner Edit Scrim
        ProfileAvatarPickerCircle(
            avatarPath = settings.profileAvatarPath,
            displayName = name,
            size = 112.dp,
            isLoading = isSavingPhoto,
            editLabel = if (isTr) "Düzenle" else "Edit",
            onClick = { launchPhotoPicker() }
        )

        if (hasAvatar) {
            Spacer(Modifier.height(8.dp))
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
            Spacer(Modifier.height(8.dp))
            Text(photoError, color = pal.danger, fontSize = 12.sp, textAlign = TextAlign.Center)
        }

        Spacer(Modifier.height(24.dp))

        Text(
            text = strings.profileSetupTitle,
            color = pal.textPrimary,
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = strings.profileSetupSubtitle,
            color = pal.textMuted,
            fontSize = 13.sp
        )

        Spacer(Modifier.height(26.dp))

        // Single Clean Grouped Form Card (zero bulky floating Material outlines!)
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

        Spacer(Modifier.height(28.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(pal.accentBg)
                .clickable {
                    VeloxHaptics.confirm(view)
                    viewModel.saveLocalProfile(name = name, bio = bio)
                },
            contentAlignment = Alignment.Center
        ) {
            Text(strings.profileStartBtn, color = pal.accentFg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }

        Spacer(Modifier.height(14.dp))
        Text(strings.profileLocalPrivacyNote, color = pal.textMuted, fontSize = 11.sp)
        Spacer(Modifier.height(14.dp))
    }
}

/**
 * Apple Music / iOS-style Minimal Profile Edit Sheet.
 * Clean top navigation bar (Cancel · Profile · Save), zero bottom button wall,
 * single hairline-divided form card, and official Android Photo Picker (PickVisualMedia).
 */
@Composable
fun ProfileEditSheet(
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onDismiss: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val view = LocalView.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val isTr = settings.language != "en"
    var name by remember(settings.profileName) { mutableStateOf(settings.profileName) }
    var bio by remember(settings.profileBio) { mutableStateOf(settings.profileBio) }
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
                .padding(bottom = 18.dp),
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
                        viewModel.saveLocalProfile(name = name, bio = bio)
                        onDismiss()
                    }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
            )
        }

        // Clean Avatar Circle with Integrated Subtle Bottom Edit Label
        ProfileAvatarPickerCircle(
            avatarPath = settings.profileAvatarPath,
            displayName = name,
            size = 96.dp,
            isLoading = isSavingPhoto,
            editLabel = if (isTr) "Değiştir" else "Edit",
            onClick = { launchPhotoPicker() }
        )

        if (hasAvatar) {
            Spacer(Modifier.height(8.dp))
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
            Spacer(Modifier.height(8.dp))
            Text(photoError, color = pal.danger, fontSize = 12.sp, textAlign = TextAlign.Center)
        }

        Spacer(Modifier.height(22.dp))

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

        Text(
            text = strings.profileLocalPrivacyNote,
            color = pal.textMuted.copy(alpha = 0.75f),
            fontSize = 11.sp
        )

        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun ProfileAvatarPickerCircle(
    avatarPath: String,
    displayName: String,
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
            showBorder = true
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
            // Subtle bottom integrated glass edit bar (clean iOS Contacts/Apple Music style)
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
