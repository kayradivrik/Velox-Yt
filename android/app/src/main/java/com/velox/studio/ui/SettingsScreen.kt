package com.velox.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velox.studio.BuildConfig
import com.velox.studio.core.LogLevel
import com.velox.studio.core.SupportHelper
import com.velox.studio.core.VeloxLog
import com.velox.studio.data.ThemeId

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
    val logEntries by VeloxLog.entries.collectAsState()

    LaunchedEffect(tracks.size) {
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(pal.bgHeader)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.settingsTitle,
                color = pal.textPrimary,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )
        }

        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 0. 100% Local Profile Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(pal.bgSurface)
                    .clickable { onOpenProfile() }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                VeloxAvatar(
                    avatarPath = settings.profileAvatarPath,
                    displayName = settings.profileName,
                    size = 52.dp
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
                    Text(
                        text = settings.profileBio.ifBlank { strings.profileSectionHeader },
                        color = pal.textMuted,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = strings.profileEditBtn,
                    tint = pal.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }

            // 1. Theme Selector (2x2 Clean Tonal Grid)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.themeHeader,
                    color = pal.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                ThemeId.entries.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { tid ->
                            val active = settings.theme == tid
                            val swatch = when (tid) {
                                ThemeId.OBSIDIAN -> Color(0xFF09090B)
                                ThemeId.CRIMSON -> Color(0xFFDC2626)
                                ThemeId.ALABASTER -> Color(0xFFFAFAFA)
                                ThemeId.GRAPHITE -> Color(0xFF3F3F46)
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) pal.accentBg else pal.bgSurface)
                                    .clickable { viewModel.setTheme(tid) }
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                        .border(1.dp, pal.border, CircleShape)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = tid.displayName,
                                    color = if (active) pal.accentFg else pal.textPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            // 2. Language Selector (Türkçe / English)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.languageHeader,
                    color = pal.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    listOf("tr" to "Türkçe", "en" to "English").forEach { (code, name) ->
                        val active = settings.language == code
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) pal.accentBg else pal.bgSurface)
                                .clickable { viewModel.setLanguage(code) }
                                .padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = name,
                                color = if (active) pal.accentFg else pal.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }

            // 3. Autoplay Radio Toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.bgSurface)
                    .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(strings.autoplayRadio, color = pal.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(strings.autoplayRadioDesc, color = pal.textSecondary, fontSize = 11.sp)
                }
                Switch(
                    checked = settings.autoplayRadioEnabled,
                    onCheckedChange = { viewModel.setAutoplayRadio(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = pal.accentFg,
                        checkedTrackColor = pal.accentBg
                    )
                )
            }

            // 3b. Crossfade Smooth Track Transition Selector (Off / 3s / 5s / 8s)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.crossfadeHeader,
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(0, 3, 5, 8).forEach { sec ->
                        val active = settings.crossfadeSeconds == sec
                        val lbl = if (sec == 0) strings.sleepOff else "${sec}s"
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) pal.accentBg else pal.bgSurface)
                                .border(1.dp, if (active) pal.accentBg else pal.border, RoundedCornerShape(10.dp))
                                .clickable { viewModel.setCrossfadeSeconds(sec) },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lbl,
                                color = if (active) pal.accentFg else pal.textPrimary,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }

            // 4. Audio FX (Equalizer + Bass Boost) & VELOX Wrapped Stats
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.audioToolsHeader,
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.bgSurface)
                            .border(
                                1.dp,
                                if (settings.eqEnabled) pal.accentBg else pal.border,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { onOpenEqualizer() }
                            .padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (settings.eqEnabled) "EQ · ${settings.eqPreset.displayName}" else strings.eqTitle,
                            color = pal.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.bgSurface)
                            .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                            .clickable { onOpenStats() }
                            .padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "VELOX Wrapped",
                            color = pal.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            // 5. Smart Offline Sync & Single-File Backup / Restore
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.bgSurface)
                    .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.backupHeader,
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(strings.smartSyncTitle, color = pal.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(strings.smartSyncDesc, color = pal.textSecondary, fontSize = 11.sp)
                    }
                    Switch(
                        checked = settings.autoDownloadLikedOnWifi,
                        onCheckedChange = { viewModel.setAutoDownloadLikedOnWifi(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = pal.accentFg,
                            checkedTrackColor = pal.accentBg
                        )
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(pal.bgSurfaceElevated)
                        .border(1.dp, pal.border, RoundedCornerShape(8.dp))
                        .clickable { viewModel.syncAllLikedNow() },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.syncLikedNow, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgSurfaceElevated)
                            .border(1.dp, pal.border, RoundedCornerShape(8.dp))
                            .clickable { exportBackupLauncher.launch("velox_backup.json") },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(strings.exportBackup, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgSurfaceElevated)
                            .border(1.dp, pal.border, RoundedCornerShape(8.dp))
                            .clickable { importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(strings.importBackup, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // 6. Sleep Timer Quick Presets
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val activeLabel = if (playback.sleepTimerRemainingSec > 0) {
                    "${strings.sleepTimer} (${formatDuration(playback.sleepTimerRemainingSec.toLong())})"
                } else {
                    strings.sleepTimer
                }
                Text(
                    text = activeLabel.uppercase(),
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(0, 15, 30, 60).forEach { mins ->
                        val lbl = if (mins == 0) strings.sleepOff else "${mins}m"
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.bgSurface)
                                .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                                .clickable { viewModel.playerController.setSleepTimerMinutes(mins) }
                                .padding(vertical = 11.dp),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(lbl, color = pal.textPrimary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                        }
                    }
                }
            }

            // 6.5. Storage & Safe Cache Breakdown
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.bgSurface)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.storageHeader,
                    color = pal.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        strings.storageMusic to formatBytes(storageSummary.musicBytes),
                        strings.storageVideos to formatBytes(storageSummary.videoBytes),
                        strings.storageCache to formatBytes(storageSummary.cacheBytes)
                    ).forEach { (label, value) ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.bgCanvas)
                                .padding(horizontal = 10.dp, vertical = 9.dp)
                        ) {
                            Text(
                                text = if (value == "—") "0 B" else value,
                                color = pal.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                maxLines = 1
                            )
                            Text(
                                text = label,
                                color = pal.textMuted,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(pal.bgSurfaceElevated)
                        .clickable {
                            VeloxHaptics.confirm(view)
                            viewModel.clearCacheSafely()
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.clearCacheBtn,
                        color = pal.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = strings.storageUpdateNote,
                    color = pal.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }

            // 4. Self-Healing Engine (clients.json) & Updates
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.bgSurface)
                    .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.engineHeader,
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Text(
                    text = "VELOX Android v${BuildConfig.VERSION_NAME} · Media3 · OkHttp HTTP/2 · MediaMuxer",
                    color = pal.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgSurfaceElevated)
                            .border(1.dp, pal.border, RoundedCornerShape(8.dp))
                            .clickable { viewModel.refreshRemoteProfiles() }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(strings.refreshProfiles, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgSurfaceElevated)
                            .border(1.dp, pal.border, RoundedCornerShape(8.dp))
                            .clickable { viewModel.checkForUpdates() }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(strings.checkUpdates, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }

                if (statusMsg.isNotBlank()) {
                    Text(
                        text = statusMsg,
                        color = pal.accentBg,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                }

                val up = updateInfo
                if (up != null && up.updateAvailable) {
                    if (updateProgress != null) {
                        LinearProgressIndicator(
                            progress = { updateProgress!!.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = pal.accentBg,
                            trackColor = pal.border
                        )
                    } else if (up.apkDownloadUrl.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.accentBg)
                                .clickable { viewModel.downloadAndInstallUpdate(up.apkDownloadUrl, up.latestVersion) },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${strings.installUpdateInApp} (v${up.latestVersion})",
                                color = pal.accentFg,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    } else if (up.releaseUrl.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.accentBg)
                                .clickable {
                                    try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(up.releaseUrl)))
                                    } catch (err: Throwable) {
                                        VeloxLog.error("SettingsUI", "Could not open release URL", "OPEN_URL_ERR", err)
                                    }
                                },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${strings.updateAvailable}: v${up.latestVersion}",
                                color = pal.accentFg,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }

            // 5. Diagnostics & Player Log Panel + Index Integrity Summary
            val missingCount = tracks.count { it.isMissing }
            val untaggedCount = tracks.count { it.isUntagged }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.bgSurface)
                    .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.diagLogsHeader,
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Text(
                    text = "Index: ${tracks.size} · ${strings.badgeMissing}: $missingCount · ${strings.badgeUntagged}: $untaggedCount",
                    color = if (missingCount > 0) pal.danger else pal.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgSurfaceElevated)
                            .border(1.dp, pal.border, RoundedCornerShape(8.dp))
                            .clickable { viewModel.libraryStore.reconcileIndexFiles() }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(strings.rescanIndex, color = pal.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgSurfaceElevated)
                            .border(1.dp, pal.border, RoundedCornerShape(8.dp))
                            .clickable {
                                try {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("VELOX Logs", VeloxLog.dumpText()))
                                    VeloxLog.info("SettingsUI", "Copied ${logEntries.size} log lines to clipboard", "LOG_COPY")
                                } catch (err: Throwable) {
                                    VeloxLog.error("SettingsUI", "Clipboard copy failed", "CLIP_ERR", err)
                                }
                            }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(strings.copyLogs, color = pal.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgSurfaceElevated)
                            .border(1.dp, pal.border, RoundedCornerShape(8.dp))
                            .clickable { VeloxLog.clear() }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(strings.clearLogs, color = pal.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(pal.bgCanvas)
                        .border(1.dp, pal.border, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (logEntries.isEmpty()) {
                        Text(
                            text = strings.noLogsYet,
                            color = pal.textMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp
                        )
                    } else {
                        logEntries.takeLast(18).reversed().forEach { entry ->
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

            // 8. Developer Support & Contact (projects.kayra@gmail.com)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.bgSurface)
                    .border(1.dp, pal.border, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.supportHeader,
                    color = pal.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Text(
                    text = strings.supportDesc,
                    color = pal.textSecondary,
                    fontSize = 12.sp
                )
                Text(
                    text = SupportHelper.SUPPORT_EMAIL,
                    color = pal.accentBg,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.accentBg)
                            .clickable {
                                SupportHelper.sendDeveloperEmail(
                                    context = context,
                                    subject = "[VELOX Support] v${BuildConfig.VERSION_NAME}"
                                )
                            },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(strings.messageDeveloper, color = pal.accentFg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Row(
                        modifier = Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgSurfaceElevated)
                            .border(1.dp, pal.border, RoundedCornerShape(8.dp))
                            .clickable { SupportHelper.copySupportEmail(context) }
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(strings.copyEmailBtn, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            Text(
                text = strings.shareTip,
                color = pal.textMuted,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}
