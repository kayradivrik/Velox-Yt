package com.velox.studio.core

import com.velox.studio.data.AtomicFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

@Serializable
data class LyricLine(
    val timeMs: Long,
    val text: String
)

@Serializable
data class LyricsData(
    val videoId: String,
    val syncedLines: List<LyricLine> = emptyList(),
    val plainLyrics: String = "",
    val instrumental: Boolean = false
) {
    val hasSynced: Boolean get() = syncedLines.isNotEmpty()
    val hasAny: Boolean get() = syncedLines.isNotEmpty() || plainLyrics.isNotBlank() || instrumental
}

/**
 * 100% Fail-Safe, Non-Blocking Synced Lyrics Engine powered by open LRCLIB API + local atomic cache.
 * - Zero extra SDK dependencies (reuses OkHttp).
 * - Strict 4s timeout: if LRCLIB is unreachable or offline, playback/downloads are NEVER affected.
 * - Caches fetched lyrics in `<filesDir>/lyrics/<videoId>.json` for instant offline viewing.
 */
class LyricsEngine(
    private val httpClient: OkHttpClient,
    private val lyricsCacheDir: File
) {
    private val json = Json { ignoreUnknownKeys = true }

    init {
        lyricsCacheDir.mkdirs()
    }

    companion object {
        private val LRC_LINE_REGEX = Regex("""^\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\]\s*(.*)$""")
        private val NOISE_PARENS = Regex(
            """[\(\[\{][^)\]\}]*(?:official|video|audio|lyrics?|mv|hd|4k|remaster|visualizer|clip|klip|prod\.|feat\.|ft\.)[^)\]\}]*[\)\]\}]""",
            RegexOption.IGNORE_CASE
        )

        private val CAMEL_SPLIT = Regex("""([a-z])([A-Z])""")
        private val TRAILING_NOISE_SUFFIX = Regex(
            """\s*(?:VEVO|Official\s*Channel|Official\s*Music|Official|Music\s*Channel|\s*-\s*Topic)$""",
            RegexOption.IGNORE_CASE
        )

        fun cleanArtistName(raw: String): String {
            var s = raw.trim()
            val hadVevo = s.endsWith("VEVO", ignoreCase = true)
            s = s.replace(" - Topic", "", ignoreCase = true)
            s = TRAILING_NOISE_SUFFIX.replace(s, "").trim()
            // Split CamelCase VEVO/channel handles like "AmyWinehouse" -> "Amy Winehouse"
            if (!s.contains(" ") && (hadVevo || s.count { it.isUpperCase() } >= 2)) {
                s = CAMEL_SPLIT.replace(s, "$1 $2")
            }
            return s.replace(Regex("""\s+"""), " ").trim().ifBlank { raw.trim() }
        }

        /**
         * Returns clean Spotify-style (DisplayTitle, DisplayArtist) pair:
         * - Strips VEVO / - Topic / Official suffixes and splits CamelCase artist handles.
         * - Removes redundant "Artist - " prefix and "(Official Music Video)" noise from title.
         */
        fun cleanDisplayMetadata(rawTitle: String, rawArtist: String): Pair<String, String> {
            val cleanedChannel = cleanArtistName(rawArtist)
            var title = NOISE_PARENS.replace(rawTitle, " ").replace(Regex("""\s+"""), " ").trim()
            var artist = cleanedChannel

            // Handle "Artist - Track Name" format cleanly
            val dashIdx = title.indexOf(" - ")
            if (dashIdx in 2..42) {
                val left = title.substring(0, dashIdx).trim()
                val right = title.substring(dashIdx + 3).trim()
                if (right.length >= 2) {
                    val sameArtist = left.equals(cleanedChannel, ignoreCase = true) ||
                        left.replace(" ", "").equals(cleanedChannel.replace(" ", ""), ignoreCase = true)
                    if (sameArtist) {
                        title = right
                        artist = left // preserve proper spacing/casing from title (e.g. "Amy Winehouse")
                    } else if (cleanedChannel.isBlank() ||
                        cleanedChannel.equals("YouTube", ignoreCase = true) ||
                        !rawArtist.trim().contains(" ")
                    ) {
                        // Reuploader handle like "TheEchelonProject" with "Gotye - Somebody That..."
                        title = right
                        artist = left
                    }
                }
            }
            return title.ifBlank { rawTitle.trim() } to artist.ifBlank { "YouTube" }
        }

        fun cleanTrackTitle(raw: String, artist: String): String {
            return cleanDisplayMetadata(raw, artist).first
        }

        fun parseSyncedLrc(lrc: String): List<LyricLine> {
            val out = mutableListOf<LyricLine>()
            for (rawLine in lrc.lineSequence()) {
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty()) continue
                val m = LRC_LINE_REGEX.matchEntire(trimmed) ?: continue
                val min = m.groupValues[1].toLongOrNull() ?: continue
                val sec = m.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = m.groupValues[3]
                val ms = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val text = m.groupValues[4].trim()
                if (text.isNotEmpty()) {
                    out.add(LyricLine(timeMs = (min * 60L + sec) * 1000L + ms, text = text))
                }
            }
            return out.sortedBy { it.timeMs }
        }

        fun activeLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
            if (lines.isEmpty()) return -1
            var active = -1
            for (i in lines.indices) {
                if (lines[i].timeMs <= positionMs + 250L) {
                    active = i
                } else {
                    break
                }
            }
            return active
        }
    }

    suspend fun getLyrics(
        videoId: String,
        rawTitle: String,
        rawArtist: String,
        durationSeconds: Long
    ): LyricsData? = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext null
        val safeVideoId = videoId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64).ifBlank { return@withContext null }

        // 1. Instant offline cache lookup
        val cacheFile = File(lyricsCacheDir, "$safeVideoId.json")
        if (cacheFile.exists()) {
            val cached = AtomicFiles.readWithBackupRecovery(cacheFile, "LyricsEngine") { text ->
                json.decodeFromString<LyricsData>(text)
            }
            if (cached != null) return@withContext cached
        }

        val artist = cleanArtistName(rawArtist)
        val title = cleanTrackTitle(rawTitle, rawArtist)
        if (title.isBlank()) return@withContext null

        val shortClient = httpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()

        // 2. Exact match lookup on LRCLIB
        val exact = try {
            val encTrack = URLEncoder.encode(title, "UTF-8")
            val encArtist = URLEncoder.encode(artist, "UTF-8")
            val durParam = if (durationSeconds > 0L) "&duration=$durationSeconds" else ""
            val url = "https://lrclib.net/api/get?track_name=$encTrack&artist_name=$encArtist$durParam"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "VELOX-Studio-Android/2.8.0 (https://github.com/kayradivrik/Velox-Yt)")
                .get()
                .build()
            shortClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    parseLrcLibObject(videoId, resp.body?.string().orEmpty())
                } else null
            }
        } catch (t: Throwable) {
            VeloxLog.warn("LyricsEngine", "LRCLIB exact lookup skipped for '$title'", "LYR_EXACT", t)
            null
        }

        val resolved = exact ?: try {
            // 3. Fallback fuzzy search on LRCLIB
            val q = URLEncoder.encode("$artist $title".trim(), "UTF-8")
            val url = "https://lrclib.net/api/search?q=$q"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "VELOX-Studio-Android/2.8.0 (https://github.com/kayradivrik/Velox-Yt)")
                .get()
                .build()
            shortClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    parseLrcLibSearchArray(videoId, resp.body?.string().orEmpty())
                } else null
            }
        } catch (t: Throwable) {
            VeloxLog.warn("LyricsEngine", "LRCLIB search fallback skipped for '$title'", "LYR_SEARCH", t)
            null
        }

        if (resolved != null && resolved.hasAny) {
            try {
                AtomicFiles.writeTextAtomic(cacheFile, json.encodeToString(resolved))
            } catch (t: Throwable) {
                VeloxLog.warn("LyricsEngine", "Could not cache lyrics for $videoId", "LYR_CACHE", t)
            }
            VeloxLog.info(
                "LyricsEngine",
                "Loaded lyrics for '$title' (synced=${resolved.syncedLines.size})",
                "LYR_OK"
            )
        }
        resolved
    }

    private fun parseLrcLibObject(videoId: String, body: String): LyricsData? {
        if (body.isBlank()) return null
        val obj = json.parseToJsonElement(body) as? JsonObject ?: return null
        return extractFromJsonObject(videoId, obj)
    }

    private fun parseLrcLibSearchArray(videoId: String, body: String): LyricsData? {
        if (body.isBlank()) return null
        val arr = json.parseToJsonElement(body) as? JsonArray ?: return null
        // Prefer first item with syncedLyrics, else first with plainLyrics
        var fallbackPlain: LyricsData? = null
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val parsed = extractFromJsonObject(videoId, obj) ?: continue
            if (parsed.hasSynced) return parsed
            if (fallbackPlain == null && parsed.hasAny) fallbackPlain = parsed
        }
        return fallbackPlain
    }

    private fun extractFromJsonObject(videoId: String, obj: JsonObject): LyricsData? {
        val syncedRaw = obj["syncedLyrics"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val plainRaw = obj["plainLyrics"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val instrumental = obj["instrumental"]?.jsonPrimitive?.contentOrNull == "true"
        val synced = if (syncedRaw.isNotBlank()) parseSyncedLrc(syncedRaw) else emptyList()
        if (synced.isEmpty() && plainRaw.isBlank() && !instrumental) return null
        return LyricsData(
            videoId = videoId,
            syncedLines = synced,
            plainLyrics = plainRaw.trim(),
            instrumental = instrumental
        )
    }
}
