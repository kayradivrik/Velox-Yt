package com.velox.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiLock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.res.painterResource
import com.velox.studio.R
import com.velox.studio.data.AppIconId
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velox.studio.BuildConfig
import com.velox.studio.core.LogLevel
import com.velox.studio.core.SupportHelper
import com.velox.studio.core.VeloxLog
import com.velox.studio.data.ThemeId

/**
 * Apple Music / Linear-grade Grouped List Settings Screen.
 * Zero chunky boxed blocks, zero ALL-CAPS monospace headers, clean inset dividers,
 * 8-theme visual preview carousel, and progressive disclosure for diagnostics.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onOpenEqualizer: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    onOpenProfile: () -> Unit = {}
) {
    val pal = LocalVeloxPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val playback by viewModel.playerController.state.collectAsState()
    val statusMsg by viewModel.engineStatusMsg.collectAsState()
    val updateInfo by viewModel.updateInfo.collectAsState()
    val updateProgress by viewModel.updateDownloadProgress.collectAsState()
    val tracks by viewModel.libraryStore.tracks.collectAsState()
    val storageSummary by viewModel.storageSummary.collectAsState()
    val lastCrashReport by viewModel.lastCrashReport.collectAsState()
    val logEntries by VeloxLog.entries.collectAsState()
    val isTr = settings.language != "en"

    var showDiagnostics by remember { mutableStateOf(false) }
    var showLanSyncSheet by remember { mutableStateOf(false) }

    LaunchedEffect(tracks) {
        viewModel.refreshStorageSummary()
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportBackupToUri(uri)
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importBackupFromUri(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgCanvas)
            .verticalScroll(rememberScrollState())
    ) {
        // Clean Flagship Header
        Text(
            text = strings.settingsTitle,
            color = pal.textPrimary,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.6).sp,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 14.dp)
        )

        // 0. Profile Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(pal.bgSurface)
                .clickable { onOpenProfile() }
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VeloxAvatar(
                avatarPath = settings.profileAvatarPath,
                displayName = settings.profileName,
                ringHex = settings.profileAvatarRingHex,
                size = 48.dp
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = settings.profileName.ifBlank { strings.profileGuestName },
                    color = pal.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val profileSub = listOf(settings.profileStatusBadge, settings.profileBio)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                    .ifBlank { strings.profileSectionHeader }
                Text(
                    text = profileSub,
                    color = pal.textMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = pal.textMuted, modifier = Modifier.size(20.dp))
        }

        Spacer(Modifier.height(22.dp))

        // 1. APPEARANCE — 16 Curated Themes Visual Carousel + "Show All" 3-Column Grid + App Icon Switcher
        var showAllThemesSheet by remember { mutableStateOf(false) }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = (if (isTr) "Görünüm" else "Appearance").uppercase(),
                color = pal.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.9.sp
            )
            Text(
                text = if (isTr) "Tümünü Göster (${ThemeId.entries.size})" else "Show All (${ThemeId.entries.size})",
                color = pal.accentBg,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        VeloxHaptics.tick(view)
                        showAllThemesSheet = true
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(ThemeId.entries) { tid ->
                ThemePreviewTile(
                    themeId = tid,
                    active = settings.theme == tid,
                    activeBorderColor = pal.accentBg,
                    activeTextColor = pal.textPrimary,
                    inactiveTextColor = pal.textMuted,
                    modifier = Modifier.width(82.dp),
                    onClick = {
                        VeloxHaptics.tick(view)
                        viewModel.setTheme(tid)
                    }
                )
            }
        }

        if (showAllThemesSheet) {
            val themeSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showAllThemesSheet = false },
                sheetState = themeSheetState,
                containerColor = pal.bgSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 4.dp)
                        .navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = if (isTr) "Tüm Temalar" else "All Themes",
                                color = pal.textPrimary,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (isTr) "${ThemeId.entries.size} özel tasarım tema" else "${ThemeId.entries.size} curated themes",
                                color = pal.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        IconButton(onClick = { showAllThemesSheet = false }) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = pal.textSecondary)
                        }
                    }

                    ThemeId.entries.chunked(3).forEach { rowThemes ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowThemes.forEach { tid ->
                                ThemePreviewTile(
                                    themeId = tid,
                                    active = settings.theme == tid,
                                    activeBorderColor = pal.accentBg,
                                    activeTextColor = pal.textPrimary,
                                    inactiveTextColor = pal.textMuted,
                                    cardHeight = 68.dp,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        VeloxHaptics.confirm(view)
                                        viewModel.setTheme(tid)
                                        showAllThemesSheet = false
                                    }
                                )
                            }
                            repeat(3 - rowThemes.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // App Launcher Icon Picker ("Uygulama Logosu")
        SettingsSectionTitle(if (isTr) "Uygulama Logosu" else "App Icon")
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(AppIconId.entries) { iconId ->
                val selected = settings.appIcon == iconId
                val drawableRes = when (iconId) {
                    AppIconId.CLASSIC -> R.drawable.ic_launcher_foreground
                    AppIconId.CAPTAIN -> R.drawable.ic_launcher_captain_fg
                    AppIconId.STEALTH -> R.drawable.ic_launcher_stealth_fg
                    AppIconId.ROYAL -> R.drawable.ic_launcher_royal_fg
                    AppIconId.EMERALD -> R.drawable.ic_launcher_emerald_fg
                    AppIconId.SAKURA -> R.drawable.ic_launcher_sakura_fg
                }
                val iconBg = when (iconId) {
                    AppIconId.CAPTAIN -> Color(0xFF08142C)
                    AppIconId.ROYAL -> Color(0xFF0D0A06)
                    AppIconId.EMERALD -> Color(0xFF05130D)
                    AppIconId.SAKURA -> Color(0xFF140910)
                    else -> Color(0xFF0A0A0D)
                }
                Column(
                    modifier = Modifier
                        .width(66.dp)
                        .clickable {
                            VeloxHaptics.confirm(view)
                            viewModel.setAppIcon(iconId)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(iconBg)
                            .border(
                                width = if (selected) 2.2.dp else 1.dp,
                                color = if (selected) pal.accentBg else pal.border,
                                shape = RoundedCornerShape(16.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(drawableRes),
                            contentDescription = if (isTr) iconId.displayNameTr else iconId.displayNameEn,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(pal.accentBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Check, null, tint = pal.accentFg, modifier = Modifier.size(11.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = if (isTr) iconId.displayNameTr else iconId.displayNameEn,
                        color = if (selected) pal.textPrimary else pal.textMuted,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        SettingsGroupCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Language, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Text(
                    text = if (isTr) "Dil" else "Language",
                    color = pal.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                CompactSegmentPicker(
                    options = listOf("tr" to "TR", "en" to "EN"),
                    selected = settings.language,
                    onSelect = {
                        VeloxHaptics.tick(view)
                        viewModel.setLanguage(it)
                    }
                )
            }
            SettingsInsetDivider()

            // Dynamic Cover Accent (Adaptive Theme from Album Artwork)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Palette, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isTr) "Dinamik Kapak Rengi" else "Adaptive Cover Accent",
                        color = pal.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (isTr) "Oynatıcı vurgusu çalan şarkının kapağına uyar" else "Adapts player accent to current album art",
                        color = pal.textMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = settings.dynamicCoverAccentEnabled,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setDynamicCoverAccentEnabled(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = pal.accentFg,
                        checkedTrackColor = pal.accentBg
                    )
                )
            }
        }

        Spacer(Modifier.height(22.dp))

        // 2. PLAYBACK — Grouped List
        SettingsSectionTitle(if (isTr) "Oynatma" else "Playback")

        SettingsGroupCard {
            // Autoplay Radio
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Radio, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(strings.autoplayRadio, color = pal.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(strings.autoplayRadioDesc, color = pal.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = settings.autoplayRadioEnabled,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setAutoplayRadio(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = pal.accentFg,
                        checkedTrackColor = pal.accentBg
                    )
                )
            }
            SettingsInsetDivider()

            // Crossfade
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.GraphicEq, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Text(
                    text = "Crossfade",
                    color = pal.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                CompactSegmentPicker(
                    options = listOf(0 to (if (isTr) "Yok" else "Off"), 3 to "3s", 5 to "5s", 8 to "8s"),
                    selected = settings.crossfadeSeconds,
                    onSelect = {
                        VeloxHaptics.tick(view)
                        viewModel.setCrossfadeSeconds(it)
                    }
                )
            }
            SettingsInsetDivider()

            // Loudness Normalization (Android native LoudnessEnhancer)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.VolumeUp, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isTr) "Ses Dengele" else "Normalize Volume",
                        color = pal.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (isTr) "Kısık ve yüksek şarkıların sesini eşitler" else "Balances quiet and loud tracks smoothly",
                        color = pal.textMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = settings.loudnessNormalizationEnabled,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setLoudnessNormalization(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = pal.accentFg,
                        checkedTrackColor = pal.accentBg
                    )
                )
            }
            SettingsInsetDivider()

            // Optional SponsorBlock Auto-Skip for YouTube Videos
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.SkipNext, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isTr) "Sponsor Atla (SponsorBlock)" else "Skip Sponsors (SponsorBlock)",
                        color = pal.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (isTr) "Videolardaki sponsor ve intro bölümlerini atlar" else "Automatically skips sponsor & intro segments in videos",
                        color = pal.textMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = settings.sponsorBlockEnabled,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setSponsorBlockEnabled(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = pal.accentFg,
                        checkedTrackColor = pal.accentBg
                    )
                )
            }
            SettingsInsetDivider()

            // Sleep Timer
            val sleepSel = when {
                playback.sleepAtEndOfTrack -> -1
                playback.sleepTimerRemainingSec > 0 -> ((playback.sleepTimerRemainingSec + 59) / 60).let { m ->
                    when {
                        m <= 15 -> 15
                        m <= 30 -> 30
                        else -> 60
                    }
                }
                else -> 0
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Bedtime, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isTr) "Uyku" else "Sleep",
                        color = pal.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (playback.sleepTimerRemainingSec > 0 || playback.sleepAtEndOfTrack) {
                        Text(
                            text = if (playback.sleepAtEndOfTrack) {
                                strings.sleepEndOfTrack
                            } else {
                                formatDuration(playback.sleepTimerRemainingSec.toLong())
                            },
                            color = pal.accentBg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }
                }
                CompactSegmentPicker(
                    options = listOf(0 to (if (isTr) "Yok" else "Off"), 15 to "15m", 30 to "30m", 60 to "60m"),
                    selected = sleepSel,
                    onSelect = {
                        VeloxHaptics.tick(view)
                        viewModel.playerController.setSleepTimerMinutes(it)
                    }
                )
            }
            SettingsInsetDivider()

            // Equalizer
            SettingsNavRow(
                icon = Icons.Rounded.Equalizer,
                title = strings.eqTitle,
                trailing = if (settings.eqEnabled) settings.eqPreset.displayName else (if (isTr) "Kapalı" else "Off"),
                onClick = onOpenEqualizer
            )
            SettingsInsetDivider()

            // VELOX Wrapped
            SettingsNavRow(
                icon = Icons.Rounded.BarChart,
                title = "VELOX Wrapped",
                trailing = if (isTr) "İstatistikler" else "Stats",
                onClick = onOpenStats
            )
        }

        Spacer(Modifier.height(22.dp))

        // 3. OFFLINE & STORAGE — Grouped List
        SettingsSectionTitle(if (isTr) "Çevrimdışı & Depolama" else "Offline & Storage")

        SettingsGroupCard {
            // Wi-Fi Only Downloads Lock (Mobile Data Guard)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.WifiLock, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isTr) "Yalnızca Wi-Fi'da İndir" else "Wi-Fi Only Downloads",
                        color = pal.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (isTr) "Mobil veride yanlışlıkla indirmeyi engeller" else "Prevents accidental downloads on mobile data",
                        color = pal.textMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = settings.wifiOnlyDownloads,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setWifiOnlyDownloads(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = pal.accentFg,
                        checkedTrackColor = pal.accentBg
                    )
                )
            }
            SettingsInsetDivider()

            // Smart Wi-Fi Auto-Download Liked
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Wifi, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(strings.smartSyncTitle, color = pal.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(strings.smartSyncDesc, color = pal.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = settings.autoDownloadLikedOnWifi,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setAutoDownloadLikedOnWifi(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = pal.accentFg,
                        checkedTrackColor = pal.accentBg
                    )
                )
            }
            SettingsInsetDivider()

            // Sync Liked Now
            SettingsNavRow(
                icon = Icons.Rounded.CloudDone,
                title = strings.syncLikedNow,
                trailing = "",
                onClick = {
                    VeloxHaptics.confirm(view)
                    viewModel.syncAllLikedNow()
                }
            )
            SettingsInsetDivider()

            // VELOX Connect (PC Remote Control, 1-Tap Handoff & Local File Transfer)
            SettingsNavRow(
                icon = Icons.Rounded.Devices,
                title = if (isTr) "VELOX Connect & Dosya Transferi" else "VELOX Connect & File Transfer",
                trailing = settings.lastConnectPcName.ifBlank { if (isTr) "Wi-Fi / BT" else "Wi-Fi / BT" },
                onClick = {
                    VeloxHaptics.tick(view)
                    showLanSyncSheet = true
                }
            )
            SettingsInsetDivider()

            // Backup & Restore (clean inline 2-action row)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Backup, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Text(
                    text = if (isTr) "Yedekleme" else "Backup",
                    color = pal.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (isTr) "Dışa Aktar" else "Export",
                    color = pal.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(pal.bgSurfaceElevated)
                        .clickable { exportBackupLauncher.launch("velox_backup.json") }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isTr) "Geri Yükle" else "Import",
                    color = pal.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(pal.bgCanvas)
                        .clickable { importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
            SettingsInsetDivider()

            // Storage Breakdown + Clear Cache
            val musicTxt = formatBytes(storageSummary.musicBytes).let { if (it == "—") "0 B" else it }
            val videoTxt = formatBytes(storageSummary.videoBytes).let { if (it == "—") "0 B" else it }
            val cacheTxt = formatBytes(storageSummary.cacheBytes).let { if (it == "—") "0 B" else it }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Storage, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isTr) "Depolama" else "Storage",
                        color = pal.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "${strings.storageMusic} $musicTxt · ${strings.storageVideos} $videoTxt · ${strings.storageCache} $cacheTxt",
                        color = pal.textMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isTr) "Temizle" else "Clear",
                    color = pal.accentBg,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(pal.accentBg.copy(alpha = 0.12f))
                        .clickable {
                            VeloxHaptics.confirm(view)
                            viewModel.clearCacheSafely()
                        }
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                )
            }
        }

        Spacer(Modifier.height(22.dp))

        // 4. SYSTEM & SUPPORT — Grouped List
        SettingsSectionTitle(if (isTr) "Sistem" else "System")

        SettingsGroupCard {
            // Check Updates
            SettingsNavRow(
                icon = Icons.Rounded.SystemUpdate,
                title = strings.checkUpdates,
                trailing = statusMsg.ifBlank { "v${BuildConfig.VERSION_NAME}" },
                onClick = { viewModel.checkForUpdates() }
            )

            // Inline In-App Updater progress or 1-Tap Install button when update is found
            val up = updateInfo
            if (up != null && up.updateAvailable) {
                Box(modifier = Modifier.padding(start = 48.dp, end = 14.dp, bottom = 12.dp)) {
                    if (updateProgress != null) {
                        LinearProgressIndicator(
                            progress = { updateProgress!!.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = pal.accentBg,
                            trackColor = pal.border
                        )
                    } else if (up.apkDownloadUrl.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.accentBg)
                                .clickable { viewModel.downloadAndInstallUpdate(up.apkDownloadUrl, up.latestVersion, up.apkSha256Url) },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${strings.installUpdateInApp} (v${up.latestVersion})",
                                color = pal.accentFg,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            SettingsInsetDivider()

            // Refresh clients.json profiles
            SettingsNavRow(
                icon = Icons.Rounded.Refresh,
                title = strings.refreshProfiles,
                trailing = "clients.json",
                onClick = { viewModel.refreshRemoteProfiles() }
            )

            // Automatic Crash Forensic Recovery Row (only shown if a previous crash occurred)
            if (lastCrashReport.isNotBlank()) {
                SettingsInsetDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Terminal, null, tint = pal.danger, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isTr) "Son Çökme Raporu Kaydedildi" else "Last Crash Report Saved",
                            color = pal.danger,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (isTr) "Geliştiriciye gönderip sorunu hızla çözdürebilirsin" else "Send to developer for a quick fix",
                            color = pal.textMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isTr) "Gönder" else "Send",
                        color = pal.accentFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.danger)
                            .clickable {
                                SupportHelper.sendDeveloperEmail(
                                    context = context,
                                    subject = "[VELOX Crash Report] v${BuildConfig.VERSION_NAME}",
                                    errorMessage = lastCrashReport
                                )
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isTr) "Sil" else "Clear",
                        color = pal.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgCanvas)
                            .clickable { viewModel.clearCrashReport() }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
            SettingsInsetDivider()

            // Collapsible Diagnostics Log Drawer (no giant terminal wall by default!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showDiagnostics = !showDiagnostics }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Terminal, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Text(
                    text = if (isTr) "Tanılama Günlüğü" else "Diagnostics Log",
                    color = pal.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${logEntries.size}",
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (showDiagnostics) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = pal.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }

            AnimatedVisibility(visible = showDiagnostics) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = strings.rescanIndex,
                            color = pal.textPrimary,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(pal.bgSurfaceElevated)
                                .clickable { viewModel.libraryStore.reconcileIndexFiles() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                        Text(
                            text = strings.copyLogs,
                            color = pal.textPrimary,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(pal.bgSurfaceElevated)
                                .clickable {
                                    runCatching {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("VELOX Logs", VeloxLog.dumpText()))
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                        Text(
                            text = strings.clearLogs,
                            color = pal.textMuted,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(pal.bgCanvas)
                                .clickable { VeloxLog.clear() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.bgCanvas)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        if (logEntries.isEmpty()) {
                            Text(strings.noLogsYet, color = pal.textMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                        } else {
                            logEntries.takeLast(14).reversed().forEach { entry ->
                                val lineColor = when (entry.level) {
                                    LogLevel.ERROR -> pal.danger
                                    LogLevel.WARN -> pal.accentBg
                                    LogLevel.INFO -> pal.textSecondary
                                }
                                Text(
                                    text = entry.formatLine(),
                                    color = lineColor,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp
                                )
                            }
                        }
                    }
                }
            }

            SettingsInsetDivider()

            // Developer Support Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        SupportHelper.sendDeveloperEmail(
                            context = context,
                            subject = "[VELOX Support] v${BuildConfig.VERSION_NAME}"
                        )
                    }
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.MailOutline, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(strings.messageDeveloper, color = pal.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(SupportHelper.SUPPORT_EMAIL, color = pal.textMuted, fontSize = 11.sp)
                }
                IconButton(onClick = {
                    VeloxHaptics.tick(view)
                    SupportHelper.copySupportEmail(context)
                }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = strings.copyEmailBtn, tint = pal.textMuted, modifier = Modifier.size(17.dp))
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(
            text = "VELOX Studio v${BuildConfig.VERSION_NAME}",
            color = pal.textMuted.copy(alpha = 0.7f),
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 22.dp)
        )
        Spacer(Modifier.height(96.dp))
    }

    if (showLanSyncSheet) {
        LanSyncSheet(
            viewModel = viewModel,
            isTr = isTr,
            onDismiss = { showLanSyncSheet = false }
        )
    }
}

@Composable
private fun SettingsSectionTitle(title: String) {
    val pal = LocalVeloxPalette.current
    Text(
        text = title,
        color = pal.textMuted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 8.dp)
    )
}

@Composable
private fun SettingsGroupCard(content: @Composable () -> Unit) {
    val pal = LocalVeloxPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(pal.bgSurface)
    ) {
        content()
    }
}

@Composable
private fun SettingsInsetDivider() {
    val pal = LocalVeloxPalette.current
    HorizontalDivider(
        color = pal.border.copy(alpha = 0.55f),
        thickness = 0.5.dp,
        modifier = Modifier.padding(start = 48.dp, end = 14.dp)
    )
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    trailing: String,
    onClick: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            color = pal.textPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (trailing.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = trailing,
                color = pal.textMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Rounded.ChevronRight, null, tint = pal.textMuted, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun <T> CompactSegmentPicker(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val pal = LocalVeloxPalette.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(pal.bgCanvas)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { (value, label) ->
            val active = value == selected
            Text(
                text = label,
                color = if (active) pal.accentFg else pal.textMuted,
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) pal.accentBg else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(horizontal = 9.dp, vertical = 5.dp)
            )
        }
    }
}

@Composable
private fun ThemePreviewTile(
    themeId: ThemeId,
    active: Boolean,
    activeBorderColor: Color,
    activeTextColor: Color,
    inactiveTextColor: Color,
    cardHeight: androidx.compose.ui.unit.Dp = 58.dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val previewPal = paletteFor(themeId)
    Column(
        modifier = modifier.clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(cardHeight)
                .clip(RoundedCornerShape(14.dp))
                .background(previewPal.bgCanvas)
                .border(
                    width = if (active) 2.2.dp else 1.dp,
                    color = if (active) activeBorderColor else previewPal.border,
                    shape = RoundedCornerShape(14.dp)
                )
                .padding(8.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 28.dp, height = 5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(previewPal.textPrimary.copy(alpha = 0.78f))
                    )
                    Box(
                        modifier = Modifier
                            .size(11.dp)
                            .clip(CircleShape)
                            .background(previewPal.accentBg)
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(previewPal.bgSurfaceElevated)
                        .padding(horizontal = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 20.dp, height = 3.5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(previewPal.textSecondary.copy(alpha = 0.65f))
                    )
                    Box(
                        modifier = Modifier
                            .size(width = 10.dp, height = 5.dp)
                            .clip(RoundedCornerShape(2.5.dp))
                            .background(previewPal.badgeBg)
                    )
                }
            }
            if (active) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(activeBorderColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = previewPal.accentFg,
                        modifier = Modifier.size(10.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = themeId.displayName,
            color = if (active) activeTextColor else inactiveTextColor,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
