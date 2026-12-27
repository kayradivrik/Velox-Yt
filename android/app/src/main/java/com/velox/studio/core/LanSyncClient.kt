package com.velox.studio.core

import com.velox.studio.data.LibraryStore
import com.velox.studio.data.LibraryTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URLEncoder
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
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    suspend fun discoverPcOnLan(): List<DiscoveredPc> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DiscoveredPc>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = 700
            }
            val msg = "VELOX_SYNC_DISCOVER".toByteArray(Charsets.UTF_8)
            val pkt = DatagramPacket(
                msg,
                msg.size,
                InetAddress.getByName("255.255.255.255"),
                DISCOVERY_UDP_PORT
            )
            socket.send(pkt)

            val deadline = System.currentTimeMillis() + 1700L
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
    ): Result<Pair<String, List<RemotePcTrack>>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("http://${ip.trim()}:$port/api/catalog")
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
                host to tracks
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
            val encodedId = URLEncoder.encode(remote.id, "UTF-8")
            val req = Request.Builder()
                .url("http://${ip.trim()}:$port/api/file/$encodedId")
                .header("X-Velox-Pin", pin.trim())
                .get()
                .build()

            val targetDir = if (remote.isVideo) store.offlineVideoDir else store.offlineAudioDir
            targetDir.mkdirs()
            val safeName = remote.filename.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "${remote.id}.m4a" }
            val destFile = File(targetDir, safeName)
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

            val req = Request.Builder()
                .url("http://${ip.trim()}:$port/api/upload")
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
}
