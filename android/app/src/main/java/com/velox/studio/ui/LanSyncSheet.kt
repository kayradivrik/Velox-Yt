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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VolumeUp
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.velox.studio.core.DiscoveredPc
import com.velox.studio.core.LanSyncClient
import com.velox.studio.core.PcConnectState
import com.velox.studio.core.RemotePcCatalog
import com.velox.studio.core.RemoteSharedFile
import com.velox.studio.data.LibraryTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

private fun formatFileBytes(bytes: Long): String {
    if (bytes >= 1024L * 1024L * 1024L) return "%.1f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    if (bytes >= 1024L * 1024L) return "%.1f MB".format(bytes / (1024.0 * 1024.0))
    if (bytes >= 1024L) return "%.0f KB".format(bytes / 1024.0)
    return "$bytes B"
}

private fun fmtConnectTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val m = totalSec / 60L
    val s = totalSec % 60L
    return "%d:%02d".format(m, s)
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
    val rootView = LocalView.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.libraryStore.settings.collectAsState()
    val phonePlayback by viewModel.playerController.state.collectAsState()
    val localTracks by viewModel.libraryStore.tracks.collectAsState()
    val localOffline = remember(localTracks) { localTracks.filter { it.isDownloaded } }
    val localIds = remember(localOffline) { localOffline.map { it.videoId }.toSet() }

    var ipText by remember { mutableStateOf(settings.lastConnectPcIp) }
    var portNum by remember { mutableIntStateOf(settings.lastConnectPcPort.takeIf { it in 1..65535 } ?: LanSyncClient.DEFAULT_PORT) }
    var pinText by remember { mutableStateOf(settings.lastConnectPcPin) }
    var showManualIp by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var discovered by remember { mutableStateOf<List<DiscoveredPc>>(emptyList()) }

    var pcState by remember { mutableStateOf<PcConnectState?>(null) }
    var catalog by remember { mutableStateOf<RemotePcCatalog?>(null) }
    var sharedFiles by remember { mutableStateOf<List<RemoteSharedFile>>(emptyList()) }
    var pendingOverwriteFile by remember { mutableStateOf<RemoteSharedFile?>(null) }
    var lastSavedFile by remember { mutableStateOf<File?>(null) }

    // 0 = Kumanda & Handoff (VELOX Connect), 1 = Müzik Eşitle, 2 = Dosyalar (.kdbx)
    var activeTab by remember { mutableIntStateOf(0) }
    var musicSubTab by remember { mutableIntStateOf(0) } // 0 = PC->Tel, 1 = Tel->PC
    var busyMsg by remember { mutableStateOf<String?>(null) }
    var transferProgress by remember { mutableFloatStateOf(0f) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var isDraggingVol by remember { mutableStateOf(false) }
    var dragVol by remember { mutableFloatStateOf(0.9f) }
    var isDraggingSeek by remember { mutableStateOf(false) }
    var dragSeekMs by remember { mutableLongStateOf(0L) }

    fun savePairedPc(ip: String, port: Int, pin: String, hostName: String) {
        viewModel.libraryStore.updateSettings { cur ->
            cur.copy(
                lastConnectPcIp = ip.trim(),
                lastConnectPcPort = port,
                lastConnectPcPin = pin.trim(),
                lastConnectPcName = hostName
            )
        }
    }

    suspend fun performConnect(targetIp: String, targetPort: Int, targetPin: String, silentFail: Boolean = false): Boolean {
        val cleanIp = targetIp.trim()
        val cleanPin = targetPin.trim()
        if (cleanIp.isBlank() || cleanPin.length < 4) {
            if (!silentFail) {
                statusMsg = if (isTr) "Önce PC'yi seç ve 4 haneli kodu gir." else "Select a PC and enter the 4-digit PIN."
            }
            return false
        }
        val stateRes = LanSyncClient.fetchConnectState(cleanIp, targetPort, cleanPin)
        return stateRes.fold(
            onSuccess = { st ->
                pcState = st
                ipText = cleanIp
                portNum = targetPort
                pinText = cleanPin
                savePairedPc(cleanIp, targetPort, cleanPin, st.hostName)
                statusMsg = null
                // Warm catalog & shared files quietly in background
                scope.launch {
                    LanSyncClient.fetchCatalog(cleanIp, targetPort, cleanPin).onSuccess { cat ->
                        catalog = cat
                        if (cat.fileTransferEnabled) {
                            LanSyncClient.fetchSharedFiles(cleanIp, targetPort, cleanPin)
                                .onSuccess { sharedFiles = it }
                        }
                    }
                }
                true
            },
            onFailure = { err ->
                if (!silentFail) {
                    statusMsg = err.message ?: if (isTr) "Bağlantı başarısız" else "Connection failed"
                }
                false
            }
        )
    }

    // Auto-reconnect in 0.3s using remembered PC, otherwise auto-scan Wi-Fi!
    LaunchedEffect(Unit) {
        scanning = true
        var connected = false
        if (ipText.isNotBlank() && pinText.length >= 4) {
            connected = performConnect(ipText, portNum, pinText, silentFail = true)
        }
        if (!connected) {
            discovered = LanSyncClient.discoverPcOnLan()
            if (discovered.isNotEmpty()) {
                val first = discovered.first()
                ipText = first.ip
                portNum = first.port
                // If user already paired once before and only IP changed on Wi-Fi, reconnect seamlessly!
                if (pinText.length >= 4) {
                    performConnect(first.ip, first.port, pinText, silentFail = true)
                }
            }
        }
        scanning = false
    }

    // Live 1.1s telemetry polling while connected on Remote tab
    LaunchedEffect(pcState != null, activeTab, ipText, portNum, pinText) {
        if (pcState == null || activeTab != 0) return@LaunchedEffect
        while (isActive) {
            delay(1100L)
            LanSyncClient.fetchConnectState(ipText, portNum, pinText).onSuccess { fresh ->
                pcState = if (isDraggingSeek) fresh.copy(positionMs = dragSeekMs) else fresh
                if (!isDraggingVol) dragVol = fresh.volume
            }
        }
    }

    // Pick ANY file on phone (.kdbx, photo, video, doc) to upload over local Wi-Fi to PC
    val pickFileToUpload = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busyMsg = if (isTr) "Dosya doğrulanıp PC'ye gönderiliyor..." else "Verifying SHA-256 & uploading..."
                val res = LanSyncClient.uploadSharedFileFromUri(context, ipText, portNum, pinText, uri)
                busyMsg = null
                res.onSuccess { msg ->
                    statusMsg = if (isTr) "Gönderildi: $msg" else "Uploaded: $msg"
                    LanSyncClient.fetchSharedFiles(ipText, portNum, pinText)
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
                    context, ipText, portNum, pinText, remote, overwriteTargetUri = uri
                )
                busyMsg = null
                res.onSuccess { saved ->
                    lastSavedFile = saved
                    statusMsg = if (isTr) "${remote.name} güvenle güncellendi (SHA-256 ✓ · .bak alındı)"
                    else "${remote.name} updated safely (SHA-256 ✓ · .bak saved)"
                }.onFailure { err -> statusMsg = err.message }
            }
        }
    }

    val pickFileForBluetooth = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val name = LanSyncClient.queryDisplayName(context, uri)
                val transferDir = File(context.filesDir, "transfer").apply { mkdirs() }
                val tmp = File(transferDir, LanSyncClient.sanitizeSafeFilename(name, "shared.bin"))
                scope.launch {
                    val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.openInputStream(uri)?.use { ins ->
                                tmp.outputStream().use { out -> ins.copyTo(out, 65536) }
                            }
                            tmp
                        }
                    }
                    res.onSuccess { file ->
                        LanSyncClient.shareFileViaBluetoothOrSystem(context, file)
                    }.onFailure { statusMsg = it.message }
                }
            }
        }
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
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "VELOX Connect",
                        color = pal.textPrimary,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp
                    )
                    Text(
                        text = if (pcState != null) {
                            "${pcState!!.hostName} · ${if (isTr) "Bağlı (Yerel Wi-Fi)" else "Connected (Local Wi-Fi)"}"
                        } else {
                            if (isTr) "PC kumandası, tek tıkla aktarım ve dosya transferi"
                            else "PC remote control, 1-tap Handoff & file transfer"
                        },
                        color = if (pcState != null) Color(0xFF4ADE80) else pal.textMuted,
                        fontSize = 12.sp
                    )
                }
                if (pcState != null) {
                    IconButton(onClick = {
                        pcState = null
                        catalog = null
                        sharedFiles = emptyList()
                        statusMsg = null
                    }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Disconnect", tint = pal.textMuted)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            val activePc = pcState
            if (activePc == null) {
                // =============================================================
                // ULTRA-SIMPLE PAIRING VIEW (Zero IP/Port Clutter!)
                // =============================================================
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when {
                            scanning -> if (isTr) "Aynı Wi-Fi'daki PC aranıyor..." else "Looking for your PC on Wi-Fi..."
                            discovered.isNotEmpty() -> if (isTr) "Bulunan Bilgisayarlar" else "Available PCs"
                            else -> if (isTr) "PC'de VELOX açık olsun" else "Open VELOX on your PC"
                        },
                        color = pal.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                scanning = true
                                discovered = LanSyncClient.discoverPcOnLan()
                                if (discovered.isNotEmpty()) {
                                    ipText = discovered.first().ip
                                    portNum = discovered.first().port
                                }
                                scanning = false
                            }
                        },
                        enabled = !scanning,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        if (scanning) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Radar, null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(if (isTr) "Tara" else "Scan", fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(8.dp))

                if (discovered.isNotEmpty()) {
                    discovered.forEach { pc ->
                        val selected = ipText == pc.ip
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) pal.accentBg.copy(alpha = 0.14f) else pal.bgSurfaceElevated)
                                .clickable {
                                    ipText = pc.ip
                                    portNum = pc.port
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) pal.accentBg else pal.bgSurface),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Rounded.Laptop,
                                    null,
                                    tint = if (selected) pal.accentFg else pal.textSecondary,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pc.hostName, color = pal.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${if (isTr) "Hazır" else "Ready"} · ${pc.trackCount} ${if (isTr) "şarkı" else "tracks"}",
                                    color = pal.textMuted,
                                    fontSize = 12.sp
                                )
                            }
                            if (selected) {
                                Icon(Icons.Rounded.CheckCircle, null, tint = pal.accentBg, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                } else if (!scanning) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(pal.bgSurfaceElevated)
                            .padding(14.dp)
                    ) {
                        Text(
                            text = if (isTr) "Bilgisayarınla aynı Wi-Fi'da olduğundan emin ol ve PC'de VELOX'u aç. Sol altta 4 haneli kodu göreceksin."
                            else "Make sure you're on the same Wi-Fi and open VELOX on your PC. You'll see the 4-digit PIN on the bottom-left.",
                            color = pal.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }

                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = pal.accentBg,
                    unfocusedBorderColor = pal.border,
                    focusedTextColor = pal.textPrimary,
                    unfocusedTextColor = pal.textPrimary
                )

                OutlinedTextField(
                    value = pinText,
                    onValueChange = { if (it.length <= 6) pinText = it.filter { ch -> ch.isDigit() } },
                    label = { Text(if (isTr) "PC'deki 4 Haneli Kod" else "4-Digit PIN on PC") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                // Manual IP neatly hidden unless needed
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (showManualIp) {
                        if (isTr) "Manuel IP'yi gizle" else "Hide manual IP"
                    } else {
                        if (isTr) "PC görünmüyor mu? Manuel IP gir" else "PC not listed? Enter IP manually"
                    },
                    color = pal.textMuted,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { showManualIp = !showManualIp }
                        .padding(vertical = 4.dp)
                )

                if (showManualIp || (discovered.isEmpty() && ipText.isNotBlank())) {
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = ipText,
                        onValueChange = { ipText = it },
                        label = { Text(if (isTr) "PC Yerel IP (ör. 192.168.1.42)" else "PC Local IP") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                statusMsg?.let { msg ->
                    Spacer(Modifier.height(8.dp))
                    Text(msg, color = pal.accentBg, fontSize = 12.sp)
                }

                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = {
                        scope.launch {
                            busyMsg = if (isTr) "Bağlanılıyor..." else "Connecting..."
                            statusMsg = null
                            performConnect(ipText, portNum, pinText, silentFail = false)
                            busyMsg = null
                        }
                    },
                    enabled = busyMsg == null && ipText.isNotBlank() && pinText.length >= 4,
                    colors = ButtonDefaults.buttonColors(containerColor = pal.accentBg, contentColor = pal.accentFg),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    if (busyMsg != null) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = pal.accentFg)
                    } else {
                        Text(if (isTr) "PC'ye Bağlan" else "Connect to PC", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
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
                        if (isTr) "Bluetooth / Paylaş ile Dosya Gönder" else "Share File via Bluetooth",
                        fontSize = 12.sp
                    )
                }
            } else {
                // =============================================================
                // CONNECTED VIEW: 3 CLEAN TABS (Kumanda | Müzik | Dosyalar)
                // =============================================================
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val tabs = listOf(
                        if (isTr) "Kumanda" else "Remote",
                        if (isTr) "Müzik" else "Music",
                        if (isTr) "Dosyalar" else "Files"
                    )
                    tabs.forEachIndexed { idx, lbl ->
                        val sel = activeTab == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (sel) pal.accentBg else pal.bgSurfaceElevated)
                                .clickable {
                                    activeTab = idx
                                    if (idx == 1 && catalog == null) {
                                        scope.launch {
                                            LanSyncClient.fetchCatalog(ipText, portNum, pinText).onSuccess { catalog = it }
                                        }
                                    } else if (idx == 2) {
                                        scope.launch {
                                            LanSyncClient.fetchSharedFiles(ipText, portNum, pinText)
                                                .onSuccess { sharedFiles = it; statusMsg = null }
                                                .onFailure { statusMsg = it.message }
                                        }
                                    }
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = lbl,
                                color = if (sel) pal.accentFg else pal.textSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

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
                    // ---------------------------------------------------------
                    // TAB 0: VELOX CONNECT LIVE REMOTE + 1-TAP HANDOFF
                    // ---------------------------------------------------------
                    0 -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                        ) {
                            // Live PC Now Playing Card
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(pal.bgSurfaceElevated)
                                    .padding(14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(pal.bgSurface),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (activePc.thumbnailUrl.isNotBlank()) {
                                            AsyncImage(
                                                model = activePc.thumbnailUrl,
                                                contentDescription = activePc.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.size(56.dp)
                                            )
                                        } else {
                                            Icon(Icons.Rounded.Laptop, null, tint = pal.textMuted, modifier = Modifier.size(26.dp))
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (activePc.hasTrack) activePc.title
                                            else (if (isTr) "PC'de şarkı çalmıyor" else "Nothing playing on PC"),
                                            color = pal.textPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (activePc.hasTrack) activePc.artist
                                            else (if (isTr) "Telefondan PC'ye aktar veya oynat" else "Hand off a song from phone"),
                                            color = pal.textSecondary,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                if (activePc.hasTrack && activePc.durationMs > 0L) {
                                    Spacer(Modifier.height(10.dp))
                                    val frac = (activePc.positionMs.toFloat() / activePc.durationMs.toFloat()).coerceIn(0f, 1f)
                                    Slider(
                                        value = if (isDraggingSeek && activePc.durationMs > 0L) {
                                            (dragSeekMs.toFloat() / activePc.durationMs.toFloat()).coerceIn(0f, 1f)
                                        } else frac,
                                        onValueChange = { f ->
                                            isDraggingSeek = true
                                            val target = (f * activePc.durationMs).toLong()
                                            dragSeekMs = target
                                            pcState = activePc.copy(positionMs = target)
                                        },
                                        onValueChangeFinished = {
                                            val curPos = dragSeekMs
                                            scope.launch {
                                                try {
                                                    LanSyncClient.sendConnectCommand(
                                                        ipText, portNum, pinText, "seek", positionMs = curPos
                                                    ).onSuccess { pcState = it }
                                                } finally {
                                                    isDraggingSeek = false
                                                }
                                            }
                                        },
                                        colors = SliderDefaults.colors(
                                            thumbColor = pal.accentBg,
                                            activeTrackColor = pal.accentBg,
                                            inactiveTrackColor = pal.bgSurface
                                        ),
                                        modifier = Modifier.fillMaxWidth().height(26.dp)
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(fmtConnectTime(activePc.positionMs), color = pal.textMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                        Text(fmtConnectTime(activePc.durationMs), color = pal.textMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                    }
                                }

                                Spacer(Modifier.height(10.dp))

                                // Transport Controls
                                fun sendCmd(action: String) {
                                    VeloxHaptics.tick(rootView)
                                    scope.launch {
                                        LanSyncClient.sendConnectCommand(ipText, portNum, pinText, action)
                                            .onSuccess { pcState = it }
                                            .onFailure { statusMsg = it.message }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(onClick = { sendCmd("shuffle") }) {
                                        Icon(
                                            Icons.Rounded.Shuffle,
                                            null,
                                            tint = if (activePc.shuffle) pal.accentBg else pal.textMuted,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    IconButton(onClick = { sendCmd("prev") }) {
                                        Icon(Icons.Rounded.SkipPrevious, null, tint = pal.textPrimary, modifier = Modifier.size(30.dp))
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(CircleShape)
                                            .background(pal.accentBg)
                                            .clickable { sendCmd("toggle") },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (activePc.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            contentDescription = null,
                                            tint = pal.accentFg,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                    IconButton(onClick = { sendCmd("next") }) {
                                        Icon(Icons.Rounded.SkipNext, null, tint = pal.textPrimary, modifier = Modifier.size(30.dp))
                                    }
                                    IconButton(onClick = { sendCmd("repeat") }) {
                                        Icon(
                                            if (activePc.repeat == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                            null,
                                            tint = if (activePc.repeat != 0) pal.accentBg else pal.textMuted,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                // Smooth PC Volume Slider
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.VolumeUp, null, tint = pal.textMuted, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Slider(
                                        value = if (isDraggingVol) dragVol else activePc.volume,
                                        onValueChange = { v ->
                                            isDraggingVol = true
                                            dragVol = v
                                        },
                                        onValueChangeFinished = {
                                            val targetVol = dragVol
                                            pcState = activePc.copy(volume = targetVol)
                                            scope.launch {
                                                try {
                                                    LanSyncClient.sendConnectCommand(
                                                        ipText, portNum, pinText, "volume", volume = targetVol
                                                    ).onSuccess { pcState = it }
                                                } finally {
                                                    isDraggingVol = false
                                                }
                                            }
                                        },
                                        colors = SliderDefaults.colors(
                                            thumbColor = pal.textPrimary,
                                            activeTrackColor = pal.textPrimary,
                                            inactiveTrackColor = pal.bgSurface
                                        ),
                                        modifier = Modifier.weight(1f).height(26.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "${((if (isDraggingVol) dragVol else activePc.volume) * 100).toInt()}%",
                                        color = pal.textMuted,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }

                            Spacer(Modifier.height(12.dp))

                            // 2 GIANT 1-TAP CONTINUITY HANDOFF BUTTONS!
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                // 1. PC -> Phone Handoff ("Telefona Aktar")
                                Button(
                                    onClick = {
                                        if (!activePc.hasTrack || activePc.videoId.isBlank()) {
                                            statusMsg = if (isTr) "PC'de aktif bir şarkı yok." else "No active song on PC."
                                            return@Button
                                        }
                                        VeloxHaptics.tick(rootView)
                                        scope.launch {
                                            // Pause PC first so both devices don't play simultaneously!
                                            LanSyncClient.sendConnectCommand(ipText, portNum, pinText, "pause")
                                                .onSuccess { pcState = it }
                                            val handoffTrack = LibraryTrack(
                                                id = activePc.trackId.ifBlank { "yt_${activePc.videoId}" },
                                                videoId = activePc.videoId,
                                                title = activePc.title.ifBlank { "Track" },
                                                artist = activePc.artist.ifBlank { "VELOX" },
                                                durationSeconds = (activePc.durationMs / 1000L).coerceAtLeast(0L),
                                                thumbnailUrl = activePc.thumbnailUrl.ifBlank {
                                                    if (activePc.videoId.length == 11) "https://i.ytimg.com/vi/${activePc.videoId}/hqdefault.jpg" else ""
                                                },
                                                isVideo = false,
                                                qualityLabel = "Connect"
                                            )
                                            viewModel.playerController.playHandoffTrack(
                                                track = handoffTrack,
                                                positionMs = activePc.positionMs,
                                                autoPlay = true
                                            )
                                            statusMsg = if (isTr) "Telefona aktarıldı (${fmtConnectTime(activePc.positionMs)})"
                                            else "Switched to phone (${fmtConnectTime(activePc.positionMs)})"
                                        }
                                    },
                                    enabled = activePc.hasTrack,
                                    colors = ButtonDefaults.buttonColors(containerColor = pal.accentBg, contentColor = pal.accentFg),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f).height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.Headphones, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (isTr) "Telefona Aktar" else "Play on Phone",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }

                                // 2. Phone -> PC Handoff ("PC'ye Aktar")
                                OutlinedButton(
                                    onClick = {
                                        val curPhone = phonePlayback.currentTrack
                                        if (curPhone == null) {
                                            statusMsg = if (isTr) "Telefonda aktif şarkı yok." else "No active song on phone."
                                            return@OutlinedButton
                                        }
                                        VeloxHaptics.tick(rootView)
                                        scope.launch {
                                            val pos = phonePlayback.positionMs
                                            viewModel.playerController.pausePlayback()
                                            LanSyncClient.handoffToPc(
                                                ipText, portNum, pinText, curPhone, pos, autoPlay = true
                                            ).onSuccess { fresh ->
                                                pcState = fresh
                                                statusMsg = if (isTr) "PC'ye aktarıldı (${fmtConnectTime(pos)})"
                                                else "Switched to PC (${fmtConnectTime(pos)})"
                                            }.onFailure { err ->
                                                statusMsg = err.message
                                            }
                                        }
                                    },
                                    enabled = phonePlayback.currentTrack != null,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f).height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.Laptop, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (isTr) "PC'ye Aktar" else "Play on PC",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }

                            // Quick "Enqueue phone's song on PC"
                            val phoneTrack = phonePlayback.currentTrack
                            if (phoneTrack != null && phoneTrack.videoId != activePc.videoId) {
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        VeloxHaptics.tick(rootView)
                                        scope.launch {
                                            LanSyncClient.sendConnectCommand(
                                                ipText, portNum, pinText, "enqueue_track", track = phoneTrack
                                            ).onSuccess { fresh ->
                                                pcState = fresh
                                                statusMsg = if (isTr) "PC sırasına eklendi: ${phoneTrack.title}"
                                                else "Queued on PC: ${phoneTrack.title}"
                                            }.onFailure { statusMsg = it.message }
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth().height(40.dp)
                                ) {
                                    Icon(Icons.Rounded.PlaylistAdd, null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (isTr) "\"${phoneTrack.title}\" — PC Sırasına Ekle"
                                        else "Queue \"${phoneTrack.title}\" on PC",
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // ---------------------------------------------------------
                    // TAB 1: MUSIC LIBRARY & PLAYLISTS SYNC (PC <-> Phone)
                    // ---------------------------------------------------------
                    1 -> {
                        val activeCatalog = catalog
                        if (activeCatalog == null) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = pal.accentBg, strokeWidth = 2.dp)
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val subTabs = listOf(if (isTr) "PC → Tel" else "PC → Ph", if (isTr) "Tel → PC" else "Ph → PC")
                                subTabs.forEachIndexed { idx, lbl ->
                                    val sel = musicSubTab == idx
                                    Text(
                                        text = lbl,
                                        color = if (sel) pal.textPrimary else pal.textMuted,
                                        fontSize = 12.sp,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (sel) pal.bgSurfaceElevated else Color.Transparent)
                                            .clickable { musicSubTab = idx }
                                            .padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(pal.bgSurfaceElevated)
                                        .clickable(enabled = busyMsg == null) {
                                            scope.launch {
                                                busyMsg = if (isTr) "Listeler eşitleniyor..." else "Syncing playlists..."
                                                val pulled = LanSyncClient.mergeRemoteMetaIntoLocal(activeCatalog, viewModel.libraryStore)
                                                val pushed = LanSyncClient.pushLocalMetaToPc(
                                                    ipText, portNum, pinText, viewModel.libraryStore
                                                ).getOrDefault(0)
                                                busyMsg = null
                                                statusMsg = if (isTr) "Listeler eşitlendi (Tel +$pulled · PC +$pushed)"
                                                else "Synced playlists (Phone +$pulled · PC +$pushed)"
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.Sync, null, tint = pal.accentBg, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isTr) "Listeleri Eşitle" else "Sync Lists", color = pal.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            if (musicSubTab == 0) {
                                val missing = activeCatalog.tracks.filter { it.videoId !in localIds }
                                if (activeCatalog.tracks.isEmpty()) {
                                    Text(
                                        text = if (isTr) "PC'de henüz çevrimdışı indirilmiş parça yok." else "No offline tracks on PC yet.",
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
                                                                ipText, portNum, pinText, item, viewModel.libraryStore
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
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 250.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        items(activeCatalog.tracks.distinctBy { it.id }, key = { it.id }) { item ->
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
                                                                        ipText, portNum, pinText, item, viewModel.libraryStore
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
                                        text = if (isTr) "Telefonda henüz çevrimdışı indirilmiş parça yok." else "No offline tracks on phone yet.",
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
                                                    if (LanSyncClient.uploadTrackToPc(ipText, portNum, pinText, item).isSuccess) ok++
                                                }
                                                LanSyncClient.pushLocalMetaToPc(ipText, portNum, pinText, viewModel.libraryStore)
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
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 250.dp),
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
                                                                val r = LanSyncClient.uploadTrackToPc(ipText, portNum, pinText, item)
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
                        }
                    }

                    // ---------------------------------------------------------
                    // TAB 2: OPTIONAL GENERAL FILE TRANSFER (.kdbx / Photos / Videos)
                    // ---------------------------------------------------------
                    else -> {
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
                                        LanSyncClient.fetchSharedFiles(ipText, portNum, pinText)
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
                                text = if (isTr) "PC'de Dosya Transferi sekmesini açtığında fotoğraf, video, belge ve .kdbx dosyaları burada görünür."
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
                                items(sharedFiles.distinctBy { it.name }, key = { it.name }) { rf ->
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
                                                            context, ipText, portNum, pinText, rf
                                                        )
                                                        busyMsg = null
                                                        r.onSuccess { f ->
                                                            lastSavedFile = f
                                                            statusMsg = if (isTr) "Downloads/VELOX Transfer/${rf.name} kaydedildi (SHA-256 ✓)"
                                                            else "Saved to Downloads/VELOX Transfer/${rf.name} (SHA-256 ✓)"
                                                        }.onFailure { err -> statusMsg = err.message }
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
