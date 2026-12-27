package com.velox.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velox.studio.core.DiscoveredPc
import com.velox.studio.core.LanSyncClient
import com.velox.studio.core.RemotePcCatalog
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanSyncSheet(
    viewModel: VeloxViewModel,
    isTr: Boolean,
    onDismiss: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val scope = rememberCoroutineScope()
    val localTracks by viewModel.libraryStore.tracks.collectAsState()
    val localOffline = remember(localTracks) { localTracks.filter { it.isDownloaded } }
    val localIds = remember(localOffline) { localOffline.map { it.videoId }.toSet() }

    var ipText by remember { mutableStateOf("") }
    var pinText by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var discovered by remember { mutableStateOf<List<DiscoveredPc>>(emptyList()) }
    var catalog by remember { mutableStateOf<RemotePcCatalog?>(null) }
    var activeTab by remember { mutableIntStateOf(0) } // 0 = PC -> Phone, 1 = Phone -> PC
    var busyMsg by remember { mutableStateOf<String?>(null) }
    var transferProgress by remember { mutableFloatStateOf(0f) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        scanning = true
        discovered = LanSyncClient.discoverPcOnLan()
        if (discovered.isNotEmpty() && ipText.isBlank()) {
            ipText = discovered.first().ip
        }
        scanning = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.bgSurface,
        contentColor = pal.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Wi-Fi LAN Sync",
                        color = pal.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isTr) "PC ↔ Telefon · %100 yerel Wi-Fi, sıfır bulut"
                        else "PC ↔ Phone · 100% local Wi-Fi, zero cloud",
                        color = pal.textMuted,
                        fontSize = 12.sp
                    )
                }
                if (catalog != null) {
                    IconButton(onClick = {
                        catalog = null
                        statusMsg = null
                    }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Disconnect", tint = pal.textMuted)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            val activeCatalog = catalog
            if (activeCatalog == null) {
                // Auto-discovered PCs strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when {
                            scanning -> if (isTr) "Ağdaki bilgisayarlar taranıyor..." else "Scanning local Wi-Fi..."
                            discovered.isNotEmpty() -> if (isTr) "Bulunan Bilgisayarlar" else "Discovered PCs"
                            else -> if (isTr) "PC'de Wi-Fi LAN Sync'i başlat" else "Start Wi-Fi LAN Sync on PC"
                        },
                        color = pal.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                scanning = true
                                discovered = LanSyncClient.discoverPcOnLan()
                                if (discovered.isNotEmpty()) ipText = discovered.first().ip
                                scanning = false
                            }
                        },
                        enabled = !scanning,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Radar, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isTr) "Tara" else "Scan", fontSize = 12.sp)
                    }
                }

                discovered.forEach { pc ->
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(pal.bgSurfaceElevated)
                            .clickable { ipText = pc.ip }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Laptop, null, tint = pal.accentBg, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pc.hostName, color = pal.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${pc.ip}:${pc.port} · ${pc.trackCount} ${if (isTr) "parça" else "tracks"}",
                                color = pal.textMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = pal.accentBg,
                    unfocusedBorderColor = pal.border,
                    focusedTextColor = pal.textPrimary,
                    unfocusedTextColor = pal.textPrimary
                )
                OutlinedTextField(
                    value = ipText,
                    onValueChange = { ipText = it },
                    label = { Text(if (isTr) "PC IP Adresi (ör. 192.168.1.42)" else "PC Local IP") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pinText,
                    onValueChange = { if (it.length <= 6) pinText = it.filter { ch -> ch.isDigit() } },
                    label = { Text(if (isTr) "PC'deki 6 Haneli PIN" else "6-Digit PIN from PC") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                statusMsg?.let { msg ->
                    Spacer(Modifier.height(8.dp))
                    Text(msg, color = pal.accentBg, fontSize = 12.sp)
                }

                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = {
                        if (ipText.isBlank() || pinText.length < 4) {
                            statusMsg = if (isTr) "IP adresi ve 6 haneli PIN gir." else "Enter PC IP and 6-digit PIN."
                            return@Button
                        }
                        scope.launch {
                            busyMsg = if (isTr) "Bağlanılıyor..." else "Connecting..."
                            statusMsg = null
                            val res = LanSyncClient.fetchCatalog(ipText, LanSyncClient.DEFAULT_PORT, pinText)
                            busyMsg = null
                            res.onSuccess { cat ->
                                catalog = cat
                            }.onFailure { err ->
                                statusMsg = err.message ?: if (isTr) "Bağlantı başarısız" else "Connection failed"
                            }
                        }
                    },
                    enabled = busyMsg == null,
                    colors = ButtonDefaults.buttonColors(containerColor = pal.accentBg, contentColor = pal.accentFg),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(46.dp)
                ) {
                    if (busyMsg != null) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = pal.accentFg)
                    } else {
                        Text(if (isTr) "PC'ye Bağlan" else "Connect to PC", fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                // Connected Status Pill + Bidirectional Playlists/Likes Sync Action
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(pal.bgSurfaceElevated)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF22C55E))
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${activeCatalog.hostName} · ${activeCatalog.playlists.size} ${if (isTr) "liste" else "playlists"}",
                        color = pal.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(pal.bgSurface)
                            .clickable(enabled = busyMsg == null) {
                                scope.launch {
                                    busyMsg = if (isTr) "Beğeni ve listeler eşitleniyor..." else "Syncing likes & playlists..."
                                    val pulled = LanSyncClient.mergeRemoteMetaIntoLocal(activeCatalog, viewModel.libraryStore)
                                    val pushed = LanSyncClient.pushLocalMetaToPc(
                                        ipText, LanSyncClient.DEFAULT_PORT, pinText, viewModel.libraryStore
                                    ).getOrDefault(0)
                                    busyMsg = null
                                    statusMsg = if (isTr) "Listeler eşitlendi (Telefona +$pulled · PC'ye +$pushed)"
                                    else "Synced metadata (Phone +$pulled · PC +$pushed)"
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Sync, null, tint = pal.accentBg, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isTr) "Listeleri Eşitle" else "Sync Lists", color = pal.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Bidirectional Direction Switcher
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val tabs = listOf(
                        if (isTr) "PC → Telefon (${activeCatalog.tracks.size})" else "PC → Phone (${activeCatalog.tracks.size})",
                        if (isTr) "Telefon → PC (${localOffline.size})" else "Phone → PC (${localOffline.size})"
                    )
                    tabs.forEachIndexed { idx, lbl ->
                        val sel = activeTab == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) pal.accentBg else pal.bgSurfaceElevated)
                                .clickable { activeTab = idx }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = lbl,
                                color = if (sel) pal.accentFg else pal.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                busyMsg?.let { msg ->
                    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Text(msg, color = pal.textPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        if (transferProgress > 0f) {
                            LinearProgressIndicator(
                                progress = { transferProgress },
                                color = pal.accentBg,
                                trackColor = pal.bgSurfaceElevated,
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                            )
                        } else {
                            LinearProgressIndicator(
                                color = pal.accentBg,
                                trackColor = pal.bgSurfaceElevated,
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                            )
                        }
                    }
                }
                statusMsg?.let { msg ->
                    Text(msg, color = pal.accentBg, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
                }

                if (activeTab == 0) {
                    val missing = activeCatalog.tracks.filter { it.videoId !in localIds }
                    if (activeCatalog.tracks.isEmpty()) {
                        Text(
                            text = if (isTr) "PC'de henüz çevrimdışı indirilmiş dosya yok. Telefon → PC sekmesinden şarkılarını PC'ye gönderebilirsin."
                            else "No offline files on PC yet. You can push your phone's songs from the Phone → PC tab.",
                            color = pal.textMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    } else {
                        if (missing.isNotEmpty()) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        var ok = 0
                                        for ((i, item) in missing.withIndex()) {
                                            transferProgress = (i + 1).toFloat() / missing.size.toFloat()
                                            busyMsg = if (isTr) "Alınıyor (${i + 1}/${missing.size}): ${item.title}"
                                            else "Pulling (${i + 1}/${missing.size}): ${item.title}"
                                            if (LanSyncClient.downloadTrackFromPc(
                                                    ipText, LanSyncClient.DEFAULT_PORT, pinText, item, viewModel.libraryStore
                                                ).isSuccess
                                            ) ok++
                                        }
                                        LanSyncClient.mergeRemoteMetaIntoLocal(activeCatalog, viewModel.libraryStore)
                                        busyMsg = null
                                        transferProgress = 0f
                                        statusMsg = if (isTr) "$ok şarkı telefona aktarıldı." else "Synced $ok tracks to phone."
                                    }
                                },
                                enabled = busyMsg == null,
                                colors = ButtonDefaults.buttonColors(containerColor = pal.accentBg, contentColor = pal.accentFg),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.CloudDownload, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (isTr) "Eksik ${missing.size} Parçayı Telefona Al"
                                    else "Pull ${missing.size} Missing Tracks"
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                        }

                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(activeCatalog.tracks, key = { it.id }) { item ->
                                val exists = item.videoId in localIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(pal.bgSurfaceElevated)
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.title, color = pal.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(item.artist, color = pal.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (exists) {
                                        Icon(Icons.Rounded.CheckCircle, null, tint = pal.accentBg, modifier = Modifier.size(20.dp))
                                    } else {
                                        Icon(
                                            Icons.Rounded.CloudDownload,
                                            null,
                                            tint = pal.textPrimary,
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clickable(enabled = busyMsg == null) {
                                                    scope.launch {
                                                        busyMsg = item.title
                                                        val r = LanSyncClient.downloadTrackFromPc(
                                                            ipText, LanSyncClient.DEFAULT_PORT, pinText, item, viewModel.libraryStore
                                                        )
                                                        busyMsg = null
                                                        statusMsg = r.fold(
                                                            onSuccess = { if (isTr) "Alındı: ${item.title}" else "Synced: ${item.title}" },
                                                            onFailure = { it.message }
                                                        )
                                                    }
                                                }
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (localOffline.isEmpty()) {
                        Text(
                            text = if (isTr) "Telefonda henüz çevrimdışı indirilmiş parça yok."
                            else "No offline downloaded tracks on this phone yet.",
                            color = pal.textMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    } else {
                        Button(
                            onClick = {
                                scope.launch {
                                    var ok = 0
                                    for ((i, item) in localOffline.withIndex()) {
                                        transferProgress = (i + 1).toFloat() / localOffline.size.toFloat()
                                        busyMsg = if (isTr) "PC'ye gönderiliyor (${i + 1}/${localOffline.size}): ${item.title}"
                                        else "Sending (${i + 1}/${localOffline.size}): ${item.title}"
                                        if (LanSyncClient.uploadTrackToPc(
                                                ipText, LanSyncClient.DEFAULT_PORT, pinText, item
                                            ).isSuccess
                                        ) ok++
                                    }
                                    LanSyncClient.pushLocalMetaToPc(ipText, LanSyncClient.DEFAULT_PORT, pinText, viewModel.libraryStore)
                                    busyMsg = null
                                    transferProgress = 0f
                                    statusMsg = if (isTr) "$ok parça PC'ye aktarıldı." else "Sent $ok tracks to PC."
                                }
                            },
                            enabled = busyMsg == null,
                            colors = ButtonDefaults.buttonColors(containerColor = pal.accentBg, contentColor = pal.accentFg),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.CloudUpload, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (isTr) "Tümünü (${localOffline.size}) PC'ye Gönder"
                                else "Push All (${localOffline.size}) to PC"
                            )
                        }
                        Spacer(Modifier.height(8.dp))

                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(localOffline, key = { it.id }) { item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(pal.bgSurfaceElevated)
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.title, color = pal.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(item.artist, color = pal.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Icon(
                                        Icons.Rounded.CloudUpload,
                                        null,
                                        tint = pal.textPrimary,
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clickable(enabled = busyMsg == null) {
                                                scope.launch {
                                                    busyMsg = item.title
                                                    val r = LanSyncClient.uploadTrackToPc(
                                                        ipText, LanSyncClient.DEFAULT_PORT, pinText, item
                                                    )
                                                    busyMsg = null
                                                    statusMsg = r.fold(
                                                        onSuccess = { if (isTr) "PC'ye gönderildi: ${item.title}" else "Sent to PC: ${item.title}" },
                                                        onFailure = { it.message }
                                                    )
                                                }
                                            }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
