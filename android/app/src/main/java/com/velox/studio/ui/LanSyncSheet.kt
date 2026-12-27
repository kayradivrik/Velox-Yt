package com.velox.studio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velox.studio.core.DiscoveredPc
import com.velox.studio.core.LanSyncClient
import com.velox.studio.core.RemotePcCatalog
import com.velox.studio.core.RemoteSharedFile
import kotlinx.coroutines.launch
import java.io.File

private fun formatFileBytes(bytes: Long): String {
    if (bytes >= 1024L * 1024L * 1024L) return "%.1f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    if (bytes >= 1024L * 1024L) return "%.1f MB".format(bytes / (1024.0 * 1024.0))
    if (bytes >= 1024L) return "%.0f KB".format(bytes / 1024.0)
    return "$bytes B"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanSyncSheet(
    viewModel: VeloxViewModel,
    isTr: Boolean,
    onDismiss: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val localTracks by viewModel.libraryStore.tracks.collectAsState()
    val localOffline = remember(localTracks) { localTracks.filter { it.isDownloaded } }
    val localIds = remember(localOffline) { localOffline.map { it.videoId }.toSet() }

    var ipText by remember { mutableStateOf("") }
    var pinText by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var discovered by remember { mutableStateOf<List<DiscoveredPc>>(emptyList()) }
    var catalog by remember { mutableStateOf<RemotePcCatalog?>(null) }
    var sharedFiles by remember { mutableStateOf<List<RemoteSharedFile>>(emptyList()) }
    var pendingOverwriteFile by remember { mutableStateOf<RemoteSharedFile?>(null) }
    var lastSavedFile by remember { mutableStateOf<File?>(null) }
    var activeTab by remember { mutableIntStateOf(0) } // 0 = PC->Phone Music, 1 = Phone->PC Music, 2 = Files
    var busyMsg by remember { mutableStateOf<String?>(null) }
    var transferProgress by remember { mutableFloatStateOf(0f) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    // Pick ANY file on phone (.kdbx, photo, video, doc) to upload over local Wi-Fi to PC
    val pickFileToUpload = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busyMsg = if (isTr) "Dosya doğrulanıp PC'ye gönderiliyor..." else "Verifying SHA-256 & uploading..."
                val res = LanSyncClient.uploadSharedFileFromUri(
                    context, ipText, LanSyncClient.DEFAULT_PORT, pinText, uri
                )
                busyMsg = null
                res.onSuccess { msg ->
                    statusMsg = if (isTr) "Gönderildi: $msg" else "Uploaded: $msg"
                    LanSyncClient.fetchSharedFiles(ipText, LanSyncClient.DEFAULT_PORT, pinText)
                        .onSuccess { sharedFiles = it }
                }.onFailure { err ->
                    statusMsg = err.message ?: "Gönderilemedi"
                }
            }
        }
    }

    // Pick an existing file on phone (e.g. passwords.kdbx via SAF) to update in-place with automatic .bak backup
    val pickTargetToOverwrite = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val remote = pendingOverwriteFile
        pendingOverwriteFile = null
        if (uri != null && remote != null) {
            scope.launch {
                busyMsg = if (isTr) "Güncelleniyor (SHA-256): ${remote.name}" else "Updating (SHA-256): ${remote.name}"
                val res = LanSyncClient.downloadSharedFile(
                    context, ipText, LanSyncClient.DEFAULT_PORT, pinText, remote, overwriteTargetUri = uri
                )
                busyMsg = null
                res.onSuccess { saved ->
                    lastSavedFile = saved
                    statusMsg = if (isTr) "${remote.name} güvenle güncellendi (SHA-256 ✓ · .bak alındı)"
                    else "${remote.name} updated safely (SHA-256 ✓ · .bak saved)"
                }.onFailure { err ->
                    statusMsg = err.message
                }
            }
        }
    }

    // Pick any file on phone to share via Bluetooth / Nearby Share
    val pickFileForBluetooth = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val name = LanSyncClient.queryDisplayName(context, uri)
                val transferDir = File(context.filesDir, "transfer").apply { mkdirs() }
                val tmp = File(transferDir, name.replace(Regex("""[\\/:*?"<>|]"""), "_"))
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { ins ->
                        tmp.outputStream().use { out -> ins.copyTo(out, 65536) }
                    }
                    LanSyncClient.shareFileViaBluetoothOrSystem(context, tmp)
                }.onFailure { statusMsg = it.message }
            }
        }
    }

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
                        text = if (isTr) "Uygulama & Dosya Transferi" else "Device & File Transfer",
                        color = pal.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isTr) "PC ↔ Telefon · %100 yerel Wi-Fi & Bluetooth"
                        else "PC ↔ Phone · 100% local Wi-Fi & Bluetooth",
                        color = pal.textMuted,
                        fontSize = 12.sp
                    )
                }
                if (catalog != null) {
                    IconButton(onClick = {
                        catalog = null
                        sharedFiles = emptyList()
                        statusMsg = null
                    }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Disconnect", tint = pal.textMuted)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            val activeCatalog = catalog
            if (activeCatalog == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when {
                            scanning -> if (isTr) "Ağdaki bilgisayarlar taranıyor..." else "Scanning local Wi-Fi..."
                            discovered.isNotEmpty() -> if (isTr) "Bulunan Bilgisayarlar" else "Discovered PCs"
                            else -> if (isTr) "PC'de Yerel Transfer'i başlat" else "Start Local Transfer on PC"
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
                            res.onSuccess { cat ->
                                catalog = cat
                                if (cat.fileTransferEnabled) {
                                    LanSyncClient.fetchSharedFiles(ipText, LanSyncClient.DEFAULT_PORT, pinText)
                                        .onSuccess { sharedFiles = it }
                                }
                            }.onFailure { err ->
                                statusMsg = err.message ?: if (isTr) "Bağlantı başarısız" else "Connection failed"
                            }
                            busyMsg = null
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
                        Text(if (isTr) "Wi-Fi ile PC'ye Bağlan" else "Connect to PC via Wi-Fi", fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { pickFileForBluetooth.launch(arrayOf("*/*")) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Icon(Icons.Rounded.Bluetooth, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (isTr) "Wi-Fi olmadan Bluetooth / Paylaş ile Dosya Gönder"
                        else "Send Any File via Bluetooth / Share",
                        fontSize = 12.sp
                    )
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
                        text = activeCatalog.hostName,
                        color = pal.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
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
                                    statusMsg = if (isTr) "Listeler eşitlendi (Tel +$pulled · PC +$pushed)"
                                    else "Synced metadata (Phone +$pulled · PC +$pushed)"
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Sync, null, tint = pal.accentBg, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isTr) "Listeler" else "Playlists", color = pal.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }

                Spacer(Modifier.height(10.dp))

                // 3-Tab Switcher: PC->Tel Music | Tel->PC Music | Dosya Transferi (Photos/Videos/.kdbx/Docs)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val tabs = listOf(
                        if (isTr) "PC → Tel" else "PC → Ph",
                        if (isTr) "Tel → PC" else "Ph → PC",
                        if (isTr) "Dosyalar (${sharedFiles.size})" else "Files (${sharedFiles.size})"
                    )
                    tabs.forEachIndexed { idx, lbl ->
                        val sel = activeTab == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) pal.accentBg else pal.bgSurfaceElevated)
                                .clickable {
                                    activeTab = idx
                                    if (idx == 2) {
                                        scope.launch {
                                            LanSyncClient.fetchSharedFiles(ipText, LanSyncClient.DEFAULT_PORT, pinText)
                                                .onSuccess { sharedFiles = it }
                                                .onFailure { statusMsg = it.message }
                                        }
                                    }
                                }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = lbl,
                                color = if (sel) pal.accentFg else pal.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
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

                when (activeTab) {
                    0 -> {
                        val missing = activeCatalog.tracks.filter { it.videoId !in localIds }
                        if (activeCatalog.tracks.isEmpty()) {
                            Text(
                                text = if (isTr) "PC'de henüz çevrimdışı indirilmiş parça yok."
                                else "No offline tracks on PC yet.",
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
                                                busyMsg = "${i + 1}/${missing.size}: ${item.title}"
                                                if (LanSyncClient.downloadTrackFromPc(
                                                        ipText, LanSyncClient.DEFAULT_PORT, pinText, item, viewModel.libraryStore
                                                    ).isSuccess
                                                ) ok++
                                            }
                                            LanSyncClient.mergeRemoteMetaIntoLocal(activeCatalog, viewModel.libraryStore)
                                            busyMsg = null
                                            transferProgress = 0f
                                            statusMsg = if (isTr) "$ok şarkı telefona alındı." else "Synced $ok tracks."
                                        }
                                    },
                                    enabled = busyMsg == null,
                                    colors = ButtonDefaults.buttonColors(containerColor = pal.accentBg, contentColor = pal.accentFg),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Rounded.CloudDownload, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (isTr) "Eksik ${missing.size} Parçayı Al" else "Pull ${missing.size} Missing")
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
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
                    }

                    1 -> {
                        if (localOffline.isEmpty()) {
                            Text(
                                text = if (isTr) "Telefonda henüz çevrimdışı indirilmiş parça yok."
                                else "No offline tracks on phone yet.",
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
                                            busyMsg = "${i + 1}/${localOffline.size}: ${item.title}"
                                            if (LanSyncClient.uploadTrackToPc(
                                                    ipText, LanSyncClient.DEFAULT_PORT, pinText, item
                                                ).isSuccess
                                            ) ok++
                                        }
                                        LanSyncClient.pushLocalMetaToPc(ipText, LanSyncClient.DEFAULT_PORT, pinText, viewModel.libraryStore)
                                        busyMsg = null
                                        transferProgress = 0f
                                        statusMsg = if (isTr) "$ok parça PC'ye gönderildi." else "Sent $ok tracks to PC."
                                    }
                                },
                                enabled = busyMsg == null,
                                colors = ButtonDefaults.buttonColors(containerColor = pal.accentBg, contentColor = pal.accentFg),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.CloudUpload, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(if (isTr) "Tümünü (${localOffline.size}) PC'ye Gönder" else "Push All (${localOffline.size})")
                            }
                            Spacer(Modifier.height(8.dp))
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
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
                                                            onSuccess = { if (isTr) "Gönderildi: ${item.title}" else "Sent: ${item.title}" },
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

                    else -> {
                        // TAB 2: Optional General File Transfer (Photos, Videos, Documents, .kdbx Vaults)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { pickFileToUpload.launch(arrayOf("*/*")) },
                                enabled = busyMsg == null,
                                colors = ButtonDefaults.buttonColors(containerColor = pal.accentBg, contentColor = pal.accentFg),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (isTr) "PC'ye Dosya Gönder" else "Send File to PC", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        LanSyncClient.fetchSharedFiles(ipText, LanSyncClient.DEFAULT_PORT, pinText)
                                            .onSuccess { sharedFiles = it; statusMsg = null }
                                            .onFailure { statusMsg = it.message }
                                    }
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(18.dp))
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        if (sharedFiles.isEmpty()) {
                            Text(
                                text = if (isTr) "PC'de Dosya Transferi açık olduğunda VELOX Transfer klasöründeki fotoğraf, video, belge ve .kdbx dosyaları burada görünür."
                                else "Enable File Transfer on PC to sync photos, videos, docs, and .kdbx vaults with SHA-256 verification.",
                                color = pal.textMuted,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(sharedFiles, key = { it.name }) { rf ->
                                    val icon = when (rf.extension) {
                                        "kdbx" -> Icons.Rounded.Key
                                        "jpg", "jpeg", "png", "webp", "heic" -> Icons.Rounded.Image
                                        "mp4", "mkv", "mov", "webm" -> Icons.Rounded.Movie
                                        else -> Icons.Rounded.Description
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(pal.bgSurfaceElevated)
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(icon, null, tint = pal.accentBg, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(rf.name, color = pal.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            val hashShort = if (rf.sha256.length >= 8) " · #${rf.sha256.take(8)}" else ""
                                            Text("${formatFileBytes(rf.sizeBytes)}$hashShort", color = pal.textMuted, fontSize = 11.sp)
                                        }
                                        // 1-tap Update existing SAF file (ideal for .kdbx!)
                                        Text(
                                            text = if (isTr) "Güncelle" else "Update",
                                            color = pal.textPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(7.dp))
                                                .background(pal.bgSurface)
                                                .clickable(enabled = busyMsg == null) {
                                                    pendingOverwriteFile = rf
                                                    pickTargetToOverwrite.launch(arrayOf("*/*"))
                                                }
                                                .padding(horizontal = 8.dp, vertical = 5.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Icon(
                                            Icons.Rounded.CloudDownload,
                                            null,
                                            tint = pal.textPrimary,
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clickable(enabled = busyMsg == null) {
                                                    scope.launch {
                                                        busyMsg = if (isTr) "Doğrulanıyor: ${rf.name}" else "Verifying: ${rf.name}"
                                                        val r = LanSyncClient.downloadSharedFile(
                                                            context, ipText, LanSyncClient.DEFAULT_PORT, pinText, rf
                                                        )
                                                        busyMsg = null
                                                        r.onSuccess { f ->
                                                            lastSavedFile = f
                                                            statusMsg = if (isTr) "Downloads/VELOX Transfer/${rf.name} kaydedildi (SHA-256 ✓)"
                                                            else "Saved to Downloads/VELOX Transfer/${rf.name} (SHA-256 ✓)"
                                                        }.onFailure { err ->
                                                            statusMsg = err.message
                                                        }
                                                    }
                                                }
                                        )
                                    }
                                }
                            }
                        }

                        lastSavedFile?.let { saved ->
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { LanSyncClient.shareFileViaBluetoothOrSystem(context, saved) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.Bluetooth, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (isTr) "${saved.name} — Bluetooth / Paylaş" else "Share ${saved.name} via Bluetooth",
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
