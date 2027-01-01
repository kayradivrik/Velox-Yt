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
        // Spotify-style Flat Editorial Profile Row (56dp avatar + 20sp Bold name + "Profili Görüntüle" + >)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpenProfile() }
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VeloxAvatar(
                avatarPath = settings.profileAvatarPath,
                displayName = settings.profileName,
                ringHex = settings.profileAvatarRingHex,
                size = 56.dp
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = settings.profileName.ifBlank { strings.profileGuestName },
                    color = pal.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (isTr) "Profili Görüntüle" else "View Profile",
                    color = pal.textSecondary,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = pal.textMuted, modifier = Modifier.size(22.dp))
        }

        Spacer(Modifier.height(10.dp))

        // 1. APPEARANCE — Cohesive Native Card (16 Themes Carousel + 3-Col Grid Modal + App Icon + Language)
        var showAllThemesSheet by remember { mutableStateOf(false) }

        SettingsSectionTitle(if (isTr) "Görünüm" else "Appearance")

        SettingsGroupCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (isTr) "Temalar" else "Themes",
                    color = pal.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (isTr) "Tümü (${ThemeId.entries.size})" else "All (${ThemeId.entries.size})",
                    color = pal.accentBg,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            VeloxHaptics.tick(view)
                            showAllThemesSheet = true
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(ThemeId.entries) { tid ->
                    ThemePreviewTile(
                        themeId = tid,
                        active = settings.theme == tid,
                        activeBorderColor = pal.accentBg,
                        activeTextColor = pal.textPrimary,
                        inactiveTextColor = pal.textMuted,
                        modifier = Modifier.width(96.dp),
                        onClick = {
                            VeloxHaptics.tick(view)
                            viewModel.setTheme(tid)
                        }
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = pal.border.copy(alpha = 0.45f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 14.dp))

            Text(
                text = if (isTr) "Uygulama Logosu" else "App Icon",
                color = pal.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 14.dp, top = 12.dp, bottom = 10.dp)
            )

            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp),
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
                            .width(62.dp)
                            .clickable {
                                VeloxHaptics.confirm(view)
                                viewModel.setAppIcon(iconId)
                            },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(iconBg)
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) pal.accentBg else pal.border,
                                    shape = RoundedCornerShape(15.dp)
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
                                    Icon(Icons.Rounded.Check, null, tint = pal.accentFg, modifier = Modifier.size(10.dp))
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
            SettingsInsetDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsIconBadge(Icons.Rounded.Language, Color(0xFF3B82F6))
                Spacer(Modifier.width(12.dp))
                Text(
                    text = if (isTr) "Dil" else "Language",
                    color = pal.textPrimary,
                    fontSize = 14.5.sp,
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

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsIconBadge(Icons.Rounded.Palette, Color(0xFFA855F7))
                Spacer(Modifier.width(12.dp))
                Text(
                    text = if (isTr) "Dinamik Kapak Rengi" else "Adaptive Cover Accent",
                    color = pal.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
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
            SettingsInsetDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsIconBadge(Icons.Rounded.GraphicEq, Color(0xFFEC4899))
                Spacer(Modifier.width(12.dp))
                Text(
                    text = if (isTr) "Canlı Oynatıcı Işığı" else "Ambient Player Glow",
                    color = pal.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = settings.animatedPlayerGlowEnabled,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setAnimatedPlayerGlowEnabled(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = pal.accentFg,
                        checkedTrackColor = pal.accentBg
                    )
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
                                text = if (isTr) "Temalar" else "Themes",
                                color = pal.textPrimary,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (isTr) "${ThemeId.entries.size} tema" else "${ThemeId.entries.size} themes",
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
                                    cardHeight = 78.dp,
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
                    Spacer(Modifier.height(14.dp))
                }
            }
        }

        Spacer(Modifier.height(22.dp))

        // 2. PLAYBACK — Clean 1-Line Rows with Native Tinted Icon Badges
        SettingsSectionTitle(if (isTr) "Oynatma" else "Playback")

        SettingsGroupCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsIconBadge(Icons.Rounded.Radio, Color(0xFFEF4444))
                Spacer(Modifier.width(12.dp))
                Text(strings.autoplayRadio, color = pal.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.autoplayRadioEnabled,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setAutoplayRadio(it)
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = pal.accentFg, checkedTrackColor = pal.accentBg)
                )
            }
            SettingsInsetDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsIconBadge(Icons.Rounded.GraphicEq, Color(0xFF10B981))
                Spacer(Modifier.width(12.dp))
                Text("Crossfade", color = pal.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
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

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsIconBadge(Icons.Rounded.VolumeUp, Color(0xFFF59E0B))
                Spacer(Modifier.width(12.dp))
                Text(if (isTr) "Ses Dengele" else "Normalize Volume", color = pal.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.loudnessNormalizationEnabled,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setLoudnessNormalization(it)
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = pal.accentFg, checkedTrackColor = pal.accentBg)
                )
            }
            SettingsInsetDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsIconBadge(Icons.Rounded.SkipNext, Color(0xFF06B6D4))
                Spacer(Modifier.width(12.dp))
                Text(if (isTr) "Sponsor Atla" else "Skip Sponsors", color = pal.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.sponsorBlockEnabled,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setSponsorBlockEnabled(it)
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = pal.accentFg, checkedTrackColor = pal.accentBg)
                )
            }
            SettingsInsetDivider()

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
                SettingsIconBadge(Icons.Rounded.Bedtime, Color(0xFF6366F1))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(if (isTr) "Uyku" else "Sleep", color = pal.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    if (playback.sleepTimerRemainingSec > 0 || playback.sleepAtEndOfTrack) {
                        Text(
                            text = if (playback.sleepAtEndOfTrack) strings.sleepEndOfTrack else formatDuration(playback.sleepTimerRemainingSec.toLong()),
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

            SettingsNavRow(
                icon = Icons.Rounded.Equalizer,
                badgeColor = Color(0xFFEC4899),
                title = strings.eqTitle,
                trailing = if (settings.eqEnabled) settings.eqPreset.displayName else (if (isTr) "Kapalı" else "Off"),
                onClick = onOpenEqualizer
            )
            SettingsInsetDivider()

            SettingsNavRow(
                icon = Icons.Rounded.BarChart,
                badgeColor = Color(0xFF8B5CF6),
                title = "VELOX Wrapped",
                trailing = "",
                onClick = onOpenStats
            )
        }

        Spacer(Modifier.height(22.dp))

        // 3. OFFLINE & STORAGE — Clean Native Grouped List
        SettingsSectionTitle(if (isTr) "İndirme & Depolama" else "Downloads & Storage")

        SettingsGroupCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsIconBadge(Icons.Rounded.WifiLock, Color(0xFF0EA5E9))
                Spacer(Modifier.width(12.dp))
                Text(
                    text = if (isTr) "Yalnızca Wi-Fi'da İndir" else "Wi-Fi Only Downloads",
                    color = pal.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = settings.wifiOnlyDownloads,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setWifiOnlyDownloads(it)
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = pal.accentFg, checkedTrackColor = pal.accentBg)
                )
            }
            SettingsInsetDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsIconBadge(Icons.Rounded.Wifi, Color(0xFF22C55E))
                Spacer(Modifier.width(12.dp))
                Text(strings.smartSyncTitle, color = pal.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.autoDownloadLikedOnWifi,
                    onCheckedChange = {
                        VeloxHaptics.tick(view)
                        viewModel.setAutoDownloadLikedOnWifi(it)
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = pal.accentFg, checkedTrackColor = pal.accentBg)
                )
            }
            SettingsInsetDivider()

            SettingsNavRow(
                icon = Icons.Rounded.CloudDone,
                badgeColor = Color(0xFF14B8A6),
                title = strings.syncLikedNow,
                trailing = "",
                onClick = {
                    VeloxHaptics.confirm(view)
                    viewModel.syncAllLikedNow()
                }
            )
            SettingsInsetDivider()

            SettingsNavRow(
                icon = Icons.Rounded.Devices,
                badgeColor = Color(0xFF6366F1),
                title = "VELOX Connect",
                trailing = settings.lastConnectPcName.ifBlank { "PC" },
                onClick = {
                    VeloxHaptics.tick(view)
                    showLanSyncSheet = true
                }
            )
            SettingsInsetDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsIconBadge(Icons.Rounded.Backup, Color(0xFFF59E0B))
                Spacer(Modifier.width(12.dp))
                Text(
                    text = if (isTr) "Yedekleme" else "Backup",
                    color = pal.textPrimary,
                    fontSize = 14.5.sp,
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
                    text = if (isTr) "Yükle" else "Import",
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

            val musicTxt = formatBytes(storageSummary.musicBytes).let { if (it == "—") "0 B" else it }
            val videoTxt = formatBytes(storageSummary.videoBytes).let { if (it == "—") "0 B" else it }
            val cacheTxt = formatBytes(storageSummary.cacheBytes).let { if (it == "—") "0 B" else it }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsIconBadge(Icons.Rounded.Storage, Color(0xFF64748B))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isTr) "Depolama" else "Storage",
                        color = pal.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "$musicTxt · $videoTxt · $cacheTxt",
                        color = pal.textMuted,
                        fontSize = 11.5.sp,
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
        color = pal.textPrimary,
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp)
    )
}

@Composable
private fun SettingsGroupCard(content: @Composable () -> Unit) {
    // Authentic Spotify-style open-air flat layout directly on canvas (zero boxed AI-slop cards!)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
    ) {
        content()
    }
}

@Composable
private fun SettingsIconBadge(
    icon: ImageVector,
    tint: Color
) {
    val pal = LocalVeloxPalette.current
    // Clean minimalist monochrome native icon (no gaudy colored square boxes!)
    Icon(icon, contentDescription = null, tint = pal.textSecondary, modifier = Modifier.size(21.dp))
}

@Composable
private fun SettingsInsetDivider() {
    val pal = LocalVeloxPalette.current
    HorizontalDivider(
        color = pal.border.copy(alpha = 0.28f),
        thickness = 0.5.dp,
        modifier = Modifier.padding(horizontal = 14.dp)
    )
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    trailing: String,
    badgeColor: Color? = null,
    onClick: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingsIconBadge(icon, badgeColor ?: pal.textSecondary)
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            color = pal.textPrimary,
            fontSize = 15.5.sp,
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
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Rounded.ChevronRight, null, tint = pal.textMuted, modifier = Modifier.size(20.dp))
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
    cardHeight: androidx.compose.ui.unit.Dp = 68.dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val previewPal = paletteFor(themeId)
    Column(
        modifier = modifier.clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Real mini music-player mockup preview (album square + track bars + accent progress + play circle)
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
                .padding(7.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(previewPal.badgeBg)
                            .border(0.75.dp, previewPal.accentBg.copy(alpha = 0.55f), RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(previewPal.accentBg)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.85f)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(previewPal.textPrimary.copy(alpha = 0.82f))
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(previewPal.textSecondary.copy(alpha = 0.55f))
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(previewPal.bgSurfaceElevated)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.62f)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(previewPal.accentBg)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(previewPal.bgSurface)
                            .padding(horizontal = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 18.dp, height = 3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(previewPal.textMuted.copy(alpha = 0.65f))
                        )
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(previewPal.accentBg)
                        )
                    }
                }
            }
            if (active) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(16.dp)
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
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
