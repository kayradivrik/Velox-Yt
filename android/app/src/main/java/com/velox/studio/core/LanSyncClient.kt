package com.velox.studio.core

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.velox.studio.data.LibraryStore
import com.velox.studio.data.LibraryTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class DiscoveredPc(
    val ip: String,
    val port: Int,
    val hostName: String,
    val trackCount: Int
)

data class RemotePcTrack(
    val id: String,
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSeconds: Long,
    val thumbnailUrl: String,
    val isVideo: Boolean,
    val qualityLabel: String,
    val fileSizeBytes: Long,
    val filename: String
)

data class RemotePcPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<String>
)

data class RemoteSharedFile(
    val name: String,
    val extension: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val sha256: String
)

data class RemotePcCatalog(
    val hostName: String,
    val tracks: List<RemotePcTrack>,
    val likedIds: List<String>,
    val playlists: List<RemotePcPlaylist>,
    val fileTransferEnabled: Boolean = false
)

data class PcConnectState(
    val hostName: String = "",
    val hasTrack: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 0.9f,
    val shuffle: Boolean = false,
    val repeat: Int = 0,
    val trackId: String = "",
    val videoId: String = "",
    val title: String = "",
    val artist: String = "",
    val thumbnailUrl: String = "",
    val isVideo: Boolean = false,
    val queueSize: Int = 0
)

/**
 * 100% Local Wi-Fi PC <-> Android Sync Client (Zero Cloud, Zero Mobile Data).
 * Talks directly to VELOX Studio Desktop's embedded LanSyncServer (TCP 48721 + UDP 48722).
 */
object LanSyncClient {
    const val DEFAULT_PORT = 48721
    const val DISCOVERY_UDP_PORT = 48722

    private val json = Json { ignoreUnknownKeys = true }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    private val connectClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Parses "192.168.1.42", "192.168.1.42:48721", or "http://192.168.1.42:48721/" cleanly.
     */
    fun parseHostAndPort(rawInput: String, fallbackPort: Int = DEFAULT_PORT): Pair<String, Int> {
        val cleaned = rawInput.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore('/')
            .trim()
        val colonIdx = cleaned.lastIndexOf(':')
        if (colonIdx > 0) {
            val host = cleaned.substring(0, colonIdx).trim()
            val p = cleaned.substring(colonIdx + 1).trim().toIntOrNull()
            if (host.isNotBlank() && p != null && p in 1..65535) {
                return host to p
            }
        }
        return cleaned to fallbackPort
    }

    /**
     * Strict RFC 1918 Private-LAN & Loopback guard:
     * Prevents PINs, .kdbx vaults, photos or documents from EVER being transmitted
     * over cleartext HTTP to a public Internet IP address.
     */
    fun isPrivateLanHost(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h == "localhost") return true
        val parts = h.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val a = octets[0]
        val b = octets[1]
        return a == 127 ||
            a == 10 ||
            (a == 192 && b == 168) ||
            (a == 172 && b in 16..31) ||
            (a == 169 && b == 254)
    }

    private fun buildBaseUrl(rawIp: String, fallbackPort: Int): String {
        val (host, port) = parseHostAndPort(rawIp, fallbackPort)
        require(isPrivateLanHost(host)) {
            "Güvenlik: Yerel transfer yalnızca özel Wi-Fi (LAN) IP adresleriyle çalışır ($host reddedildi)"
        }
        return "http://$host:$port"
    }

    suspend fun discoverPcOnLan(): List<DiscoveredPc> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DiscoveredPc>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = 600
            }
            val msg = "VELOX_SYNC_DISCOVER".toByteArray(Charsets.UTF_8)

            // Collect global broadcast + every active local Wi-Fi directed subnet broadcast
            val targets = LinkedHashSet<InetAddress>()
            runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces()
                while (ifaces != null && ifaces.hasMoreElements()) {
                    val nif = ifaces.nextElement()
                    if (!nif.isUp || nif.isLoopback) continue
                    for (ia in nif.interfaceAddresses) {
                        val bcast = ia.broadcast
                        if (bcast != null) targets.add(bcast)
                    }
                }
            }
            for (addr in targets) {
                runCatching {
                    socket.send(DatagramPacket(msg, msg.size, addr, DISCOVERY_UDP_PORT))
                }
            }

            val deadline = System.currentTimeMillis() + 1800L
            val buf = ByteArray(1024)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val reply = DatagramPacket(buf, buf.size)
                    socket.receive(reply)
                    val text = String(reply.data, 0, reply.length, Charsets.UTF_8)
                    val obj = json.parseToJsonElement(text).jsonObject
                    if (obj["velox_sync"]?.jsonPrimitive?.intOrNull == 1) {
                        val ip = reply.address?.hostAddress ?: continue
                        val port = obj["port"]?.jsonPrimitive?.intOrNull ?: DEFAULT_PORT
                        val host = obj["host"]?.jsonPrimitive?.content ?: "VELOX-PC"
                        val cnt = obj["tracks"]?.jsonPrimitive?.intOrNull ?: 0
                        found[ip] = DiscoveredPc(ip, port, host, cnt)
                    }
                } catch (_: Throwable) {
                    // Timeout tick; continue until deadline
                }
            }
        } catch (t: Throwable) {
            VeloxLog.warn("LanSync", "UDP discovery skipped: ${t.message}", "LAN_UDP")
        } finally {
            runCatching { socket?.close() }
        }
        found.values.toList()
    }

    suspend fun fetchCatalog(
        ip: String,
        port: Int,
        pin: String
    ): Result<RemotePcCatalog> = withContext(Dispatchers.IO) {
        runCatching {
            val base = buildBaseUrl(ip, port)
            val req = Request.Builder()
                .url("$base/api/catalog")
                .header("X-Velox-Pin", pin.trim())
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 401) error("PIN yanlış (401)")
                if (!resp.isSuccessful) error("Bağlantı hatası (HTTP ${resp.code})")
                val body = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(body).jsonObject
                val host = root["host"]?.jsonPrimitive?.content ?: ip
                val arr = root["tracks"]?.jsonArray ?: emptyList()
                val tracks = arr.mapNotNull { el ->
                    val o = el.jsonObject
                    val id = o["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    RemotePcTrack(
                        id = id,
                        videoId = o["video_id"]?.jsonPrimitive?.content ?: id,
                        title = o["title"]?.jsonPrimitive?.content ?: "Track",
                        artist = o["artist"]?.jsonPrimitive?.content ?: "VELOX",
                        durationSeconds = o["duration_seconds"]?.jsonPrimitive?.longOrNull ?: 0L,
                        thumbnailUrl = o["thumbnail_url"]?.jsonPrimitive?.content ?: "",
                        isVideo = o["is_video"]?.jsonPrimitive?.booleanOrNull ?: false,
                        qualityLabel = o["quality_label"]?.jsonPrimitive?.content ?: "LAN",
                        fileSizeBytes = o["file_size_bytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                        filename = o["filename"]?.jsonPrimitive?.content ?: "$id.m4a"
                    )
                }
                val liked = root["liked_ids"]?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.content.takeIf { s -> s.isNotBlank() } }
                    ?: emptyList()
                val playlists = root["playlists"]?.jsonArray?.mapNotNull { el ->
                    val o = el.jsonObject
                    val pid = o["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val pname = o["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val tids = o["track_ids"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.content.takeIf { s -> s.isNotBlank() } }
                        ?: emptyList()
                    RemotePcPlaylist(pid, pname, tids)
                } ?: emptyList()
                val ftEnabled = root["file_transfer_enabled"]?.jsonPrimitive?.booleanOrNull ?: false
                RemotePcCatalog(host, tracks, liked, playlists, ftEnabled)
            }
        }
    }

    fun mergeRemoteMetaIntoLocal(catalog: RemotePcCatalog, store: LibraryStore): Int {
        var merged = 0
        val existingLiked = store.likedIds.value
        for (vid in catalog.likedIds) {
            if (vid !in existingLiked) {
                store.toggleLike(vid)
                merged++
            }
        }
        val existingPlaylists = store.playlists.value
        for (rpl in catalog.playlists) {
            val match = existingPlaylists.firstOrNull { it.name.equals(rpl.name, ignoreCase = true) }
                ?: store.createPlaylist(rpl.name).also { merged++ }
            for (tid in rpl.trackIds) {
                store.addTrackToPlaylist(match.id, tid)
            }
        }
        return merged
    }

    suspend fun pushLocalMetaToPc(
        ip: String,
        port: Int,
        pin: String,
        store: LibraryStore
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put("schema_version", 1)
                put("liked_ids", buildJsonArray {
                    store.likedIds.value.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                })
                put("playlists", buildJsonArray {
                    store.playlists.value.forEach { pl ->
                        add(buildJsonObject {
                            put("id", pl.id)
                            put("name", pl.name)
                            put("track_ids", buildJsonArray {
                                pl.trackIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                            })
                        })
                    }
                })
            }.toString()

            val base = buildBaseUrl(ip, port)
            val req = Request.Builder()
                .url("$base/api/sync-meta")
                .header("X-Velox-Pin", pin.trim())
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 401) error("PIN yanlış (401)")
                if (!resp.isSuccessful) error("Eşitleme hatası (HTTP ${resp.code})")
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                obj["merged"]?.jsonPrimitive?.intOrNull ?: 0
            }
        }
    }

    suspend fun downloadTrackFromPc(
        ip: String,
        port: Int,
        pin: String,
        remote: RemotePcTrack,
        store: LibraryStore
    ): Result<LibraryTrack> = withContext(Dispatchers.IO) {
        runCatching {
            val base = buildBaseUrl(ip, port)
            val encodedId = URLEncoder.encode(remote.id, "UTF-8")
            val req = Request.Builder()
                .url("$base/api/file/$encodedId")
                .header("X-Velox-Pin", pin.trim())
                .get()
                .build()

            val targetDir = if (remote.isVideo) store.offlineVideoDir else store.offlineAudioDir
            targetDir.mkdirs()
            val safeName = sanitizeSafeFilename(remote.filename, "${remote.id}.m4a")
            val destFile = File(targetDir, safeName)
            require(destFile.canonicalFile.parentFile == targetDir.canonicalFile) { "Geçersiz dosya yolu" }
            val partFile = File(store.stagingDir, "$safeName.part")
            store.stagingDir.mkdirs()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("İndirilemedi (HTTP ${resp.code})")
                val body = resp.body ?: error("Boş yanıt")
                partFile.outputStream().use { out ->
                    body.byteStream().copyTo(out, bufferSize = 65536)
                }
            }
            if (destFile.exists()) destFile.delete()
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }

            val track = LibraryTrack(
                id = remote.id,
                videoId = remote.videoId,
                title = remote.title,
                artist = remote.artist,
                durationSeconds = remote.durationSeconds,
                thumbnailUrl = remote.thumbnailUrl,
                localMediaPath = destFile.absolutePath,
                isVideo = remote.isVideo,
                qualityLabel = "${remote.qualityLabel} · LAN",
                fileSizeBytes = destFile.length()
            )
            store.upsertTrack(track)
            track
        }
    }

    suspend fun uploadTrackToPc(
        ip: String,
        port: Int,
        pin: String,
        local: LibraryTrack
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(local.localMediaPath)
            if (!file.exists() || file.length() <= 0L) error("Yerel dosya bulunamadı")

            fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
            val base = buildBaseUrl(ip, port)

            val req = Request.Builder()
                .url("$base/api/upload")
                .header("X-Velox-Pin", pin.trim())
                .header("X-Velox-Title", enc(local.title))
                .header("X-Velox-Artist", enc(local.artist))
                .header("X-Velox-VideoId", enc(local.videoId))
                .header("X-Velox-Filename", enc(file.name))
                .header("X-Velox-Duration", local.durationSeconds.toString())
                .header("X-Velox-IsVideo", if (local.isVideo) "1" else "0")
                .post(file.asRequestBody("application/octet-stream".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                if (resp.code == 401) error("PIN yanlış (401)")
                if (!resp.isSuccessful) error("Gönderilemedi (HTTP ${resp.code})")
            }
        }
    }

    // =========================================================================
    // General Local File Transfer (Photos, Videos, Documents, .kdbx Vaults)
    // SHA-256 Verified + Automatic .bak Backup + SAF In-Place Update + Bluetooth
    // =========================================================================

    /**
     * Strict traversal-safe filename sanitizer: strips directory separators, `..`,
     * control characters, and leading dots so remote filenames can never escape targetDir.
     */
    fun sanitizeSafeFilename(raw: String, fallback: String = "shared_file.bin"): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base
            .replace(Regex("""[\u0000-\u001F\\/:*?"<>|]"""), "_")
            .replace("..", "")
            .trim()
            .trimStart('.')
            .take(140)
        return if (cleaned.isBlank() || cleaned == "." || cleaned == "_") fallback else cleaned
    }

    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(65536)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    fun queryDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "velox_file.bin" } ?: "velox_file.bin"
    }

    suspend fun fetchSharedFiles(
        ip: String,
        port: Int,
        pin: String
    ): Result<List<RemoteSharedFile>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = buildBaseUrl(ip, port)
            val req = Request.Builder()
                .url("$base/api/files")
                .header("X-Velox-Pin", pin.trim())
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 403) error("PC'de Dosya Transferi kapalı (isteğe bağlı olarak PC'den aç)")
                if (resp.code == 401) error("PIN yanlış (401)")
                if (!resp.isSuccessful) error("Dosya listesi alınamadı (HTTP ${resp.code})")
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val arr = root["files"]?.jsonArray ?: emptyList()
                arr.mapNotNull { el ->
                    val o = el.jsonObject
                    val name = o["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    RemoteSharedFile(
                        name = name,
                        extension = o["extension"]?.jsonPrimitive?.content ?: "",
                        sizeBytes = o["size_bytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                        modifiedMs = o["modified_ms"]?.jsonPrimitive?.longOrNull ?: 0L,
                        sha256 = o["sha256"]?.jsonPrimitive?.content ?: ""
                    )
                }
            }
        }
    }

    suspend fun uploadSharedFileFromUri(
        context: Context,
        ip: String,
        port: Int,
        pin: String,
        uri: Uri
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = queryDisplayName(context, uri)
            val staging = File(context.cacheDir, "upload_${System.currentTimeMillis()}.tmp")
            try {
                context.contentResolver.openInputStream(uri)?.use { ins ->
                    staging.outputStream().use { out -> ins.copyTo(out, 65536) }
                } ?: error("Dosya okunamadı")

                val sha = sha256Hex(staging)
                val base = buildBaseUrl(ip, port)
                val encodedName = URLEncoder.encode(displayName, "UTF-8")
                val req = Request.Builder()
                    .url("$base/api/files/upload")
                    .header("X-Velox-Pin", pin.trim())
                    .header("X-Velox-Filename", encodedName)
                    .header("X-Velox-Sha256", sha)
                    .post(staging.asRequestBody("application/octet-stream".toMediaType()))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code == 403) error("PC'de Dosya Transferi kapalı")
                    if (resp.code == 422) error("SHA-256 doğrulama uyuşmadı — aktarım reddedildi")
                    if (resp.code == 401) error("PIN yanlış (401)")
                    if (!resp.isSuccessful) error("Gönderilemedi (HTTP ${resp.code})")
                    val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                    val backedUp = root["backed_up"]?.jsonPrimitive?.booleanOrNull ?: false
                    if (backedUp) "$displayName (PC güncellendi · otomatik .bak alındı)" else displayName
                }
            } finally {
                staging.delete()
            }
        }
    }

    suspend fun downloadSharedFile(
        context: Context,
        ip: String,
        port: Int,
        pin: String,
        remote: RemoteSharedFile,
        overwriteTargetUri: Uri? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val base = buildBaseUrl(ip, port)
            val encName = URLEncoder.encode(remote.name, "UTF-8").replace("+", "%20")
            val req = Request.Builder()
                .url("$base/api/files/download/$encName")
                .header("X-Velox-Pin", pin.trim())
                .get()
                .build()

            val transferDir = File(context.filesDir, "transfer").apply { mkdirs() }
            // Keep rolling .bak backups OUTSIDE FileProvider's transfer/ root so old .kdbx vaults are never exposed
            val backupsDir = File(context.filesDir, "transfer_backups").apply { mkdirs() }
            val safeName = sanitizeSafeFilename(remote.name, "shared_file.bin")
            val partFile = File(transferDir, ".$safeName.part")
            val localCopy = File(transferDir, safeName)
            require(localCopy.canonicalFile.parentFile == transferDir.canonicalFile) {
                "Güvenlik: Geçersiz transfer dosya adı"
            }

            var headerSha = ""
            client.newCall(req).execute().use { resp ->
                if (resp.code == 403) error("PC'de Dosya Transferi kapalı")
                if (resp.code == 401) error("PIN yanlış (401)")
                if (!resp.isSuccessful) error("İndirilemedi (HTTP ${resp.code})")
                headerSha = resp.header("X-Velox-Sha256").orEmpty().lowercase()
                val body = resp.body ?: error("Boş yanıt")
                partFile.outputStream().use { out -> body.byteStream().copyTo(out, 65536) }
            }

            // Security: always prefer catalog SHA-256 first (never let response header weaken catalog hash)
            val expectedSha = remote.sha256.lowercase().ifBlank { headerSha }
            if (expectedSha.isNotBlank()) {
                val actualSha = sha256Hex(partFile)
                if (actualSha != expectedSha) {
                    partFile.delete()
                    error("SHA-256 doğrulama hatası — dosya bozulmaya karşı iptal edildi")
                }
            }

            if (localCopy.exists()) {
                val bak = File(backupsDir, "${safeName}.bak_${System.currentTimeMillis()}")
                runCatching { localCopy.copyTo(bak, overwrite = true) }
                // Rolling retention: keep only the 5 newest backups per filename
                runCatching {
                    val siblings = backupsDir.listFiles { f -> f.name.startsWith("$safeName.bak_") }
                        ?.sortedByDescending { it.lastModified() }
                        .orEmpty()
                    siblings.drop(5).forEach { it.delete() }
                }
                localCopy.delete()
            }
            if (!partFile.renameTo(localCopy)) {
                partFile.copyTo(localCopy, overwrite = true)
                partFile.delete()
            }

            if (overwriteTargetUri != null) {
                // Save a local backup of the existing SAF document before updating it in-place
                runCatching {
                    val safBak = File(backupsDir, "saf_${safeName}.bak_${System.currentTimeMillis()}")
                    context.contentResolver.openInputStream(overwriteTargetUri)?.use { ins ->
                        safBak.outputStream().use { out -> ins.copyTo(out, 65536) }
                    }
                }
                context.contentResolver.openOutputStream(overwriteTargetUri, "wt")?.use { out ->
                    localCopy.inputStream().use { ins -> ins.copyTo(out, 65536) }
                } ?: error("Hedef dosya güncellenemedi")
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Also export cleanly to Downloads/VELOX Transfer so any app (Gallery, KeePassDX, Files) sees it!
                runCatching {
                    val cv = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/VELOX Transfer")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                    if (uri != null) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            localCopy.inputStream().use { ins -> ins.copyTo(out, 65536) }
                        }
                        cv.clear()
                        cv.put(MediaStore.Downloads.IS_PENDING, 0)
                        context.contentResolver.update(uri, cv, null, null)
                    }
                }
            }
            localCopy
        }
    }

    fun shareFileViaBluetoothOrSystem(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Bluetooth / Paylaş"))
    }

    // =========================================================================
    // VELOX Connect (Spotify Connect / Apple Continuity over 100% Local Wi-Fi)
    // =========================================================================

    fun parseConnectState(body: String, fallbackHost: String = "VELOX-PC"): PcConnectState {
        val o = json.parseToJsonElement(body).jsonObject
        return PcConnectState(
            hostName = o["host"]?.jsonPrimitive?.content ?: fallbackHost,
            hasTrack = o["has_track"]?.jsonPrimitive?.booleanOrNull ?: false,
            isPlaying = o["is_playing"]?.jsonPrimitive?.booleanOrNull ?: false,
            isBuffering = o["is_buffering"]?.jsonPrimitive?.booleanOrNull ?: false,
            positionMs = o["position_ms"]?.jsonPrimitive?.longOrNull ?: 0L,
            durationMs = o["duration_ms"]?.jsonPrimitive?.longOrNull ?: 0L,
            volume = (o["volume"]?.jsonPrimitive?.doubleOrNull ?: 0.9).toFloat().coerceIn(0f, 1f),
            shuffle = o["shuffle"]?.jsonPrimitive?.booleanOrNull ?: false,
            repeat = o["repeat"]?.jsonPrimitive?.intOrNull ?: 0,
            trackId = o["track_id"]?.jsonPrimitive?.content ?: "",
            videoId = o["video_id"]?.jsonPrimitive?.content ?: "",
            title = o["title"]?.jsonPrimitive?.content ?: "",
            artist = o["artist"]?.jsonPrimitive?.content ?: "",
            thumbnailUrl = o["thumbnail_url"]?.jsonPrimitive?.content ?: "",
            isVideo = o["is_video"]?.jsonPrimitive?.booleanOrNull ?: false,
            queueSize = o["queue_size"]?.jsonPrimitive?.intOrNull ?: 0
        )
    }

    suspend fun fetchConnectState(
        ip: String,
        port: Int,
        pin: String
    ): Result<PcConnectState> = withContext(Dispatchers.IO) {
        runCatching {
            val base = buildBaseUrl(ip, port)
            val req = Request.Builder()
                .url("$base/api/connect/state")
                .header("X-Velox-Pin", pin.trim())
                .get()
                .build()
            connectClient.newCall(req).execute().use { resp ->
                if (resp.code == 401) error("PIN yanlış (401)")
                if (resp.code == 429) error("Çok fazla yanlış PIN denemesi (120sn kilit)")
                if (!resp.isSuccessful) error("PC erişilemiyor (HTTP ${resp.code})")
                parseConnectState(resp.body?.string().orEmpty(), ip)
            }
        }
    }

    suspend fun sendConnectCommand(
        ip: String,
        port: Int,
        pin: String,
        action: String,
        positionMs: Long = 0L,
        volume: Float = 0f,
        track: LibraryTrack? = null
    ): Result<PcConnectState> = withContext(Dispatchers.IO) {
        runCatching {
            val base = buildBaseUrl(ip, port)
            val payload = buildJsonObject {
                put("action", action)
                if (action == "seek" || action == "play_track") put("position_ms", positionMs)
                if (action == "volume") put("volume", volume.toDouble())
                if (track != null) {
                    put("track", buildJsonObject {
                        put("track_id", track.id)
                        put("video_id", track.videoId)
                        put("title", track.title)
                        put("artist", track.artist)
                        put("duration_seconds", track.durationSeconds)
                        put("thumbnail_url", track.thumbnailUrl)
                    })
                }
            }.toString()

            val req = Request.Builder()
                .url("$base/api/connect/command")
                .header("X-Velox-Pin", pin.trim())
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            connectClient.newCall(req).execute().use { resp ->
                if (resp.code == 401) error("PIN yanlış (401)")
                if (!resp.isSuccessful) error("Komut iletilemedi (HTTP ${resp.code})")
                parseConnectState(resp.body?.string().orEmpty(), ip)
            }
        }
    }

    suspend fun handoffToPc(
        ip: String,
        port: Int,
        pin: String,
        track: LibraryTrack,
        positionMs: Long,
        autoPlay: Boolean = true
    ): Result<PcConnectState> = withContext(Dispatchers.IO) {
        runCatching {
            val base = buildBaseUrl(ip, port)
            val payload = buildJsonObject {
                put("track_id", track.id)
                put("video_id", track.videoId)
                put("title", track.title)
                put("artist", track.artist)
                put("duration_seconds", track.durationSeconds)
                put("thumbnail_url", track.thumbnailUrl)
                put("position_ms", positionMs.coerceAtLeast(0L))
                put("auto_play", autoPlay)
            }.toString()

            val req = Request.Builder()
                .url("$base/api/connect/handoff-to-pc")
                .header("X-Velox-Pin", pin.trim())
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            connectClient.newCall(req).execute().use { resp ->
                if (resp.code == 401) error("PIN yanlış (401)")
                if (!resp.isSuccessful) error("PC'ye aktarılamadı (HTTP ${resp.code})")
                parseConnectState(resp.body?.string().orEmpty(), ip)
            }
        }
    }
}
