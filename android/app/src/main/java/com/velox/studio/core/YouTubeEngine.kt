package com.velox.studio.core

import com.velox.studio.data.AtomicFiles
import com.velox.studio.data.ExtractedMedia
import com.velox.studio.data.ExtractedPlaylist
import com.velox.studio.data.QualityOption
import com.velox.studio.data.SearchItem
import com.velox.studio.data.StreamFormat
import com.velox.studio.data.UpdateInfo
import com.velox.studio.data.YouTubeClientProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class YouTubeEngine(
    val httpClient: OkHttpClient,
    private val clientsCacheFile: File? = null
) {
    data class VideoPlaybackPlan(
        val videoUrl: String,
        val audioUrl: String?,
        val userAgent: String,
        val height: Int,
        val fps: Int,
        val codecLabel: String,
        val availableHeights: List<Int>,
        val referer: String = "",
        val isHls: Boolean = false
    )

    data class ArtistReleaseItem(
        val playlistId: String,
        val title: String,
        val subtitle: String,
        val thumbnailUrl: String
    )

    data class RelatedArtistItem(
        val name: String,
        val thumbnailUrl: String
    )

    data class ArtistProfileData(
        val artistName: String,
        val heroImageUrl: String,
        val topTracks: List<SearchItem>,
        val releases: List<ArtistReleaseItem>,
        val similarArtists: List<RelatedArtistItem>
    )

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedProfiles: List<YouTubeClientProfile> = emptyList()

    @Volatile
    private var webBrowseVersion: String = "2.20250925.01.00"

    // Thread-safe 15-minute in-memory LRU cache of ExtractedMedia (48 entries) so switching
    // Song <-> Video, tapping prefetched Hero/Next/Search tracks starts in 0 ms!
    private data class CachedMediaEntry(val media: ExtractedMedia, val fetchedAtMs: Long)
    private val mediaCacheLock = Any()
    private val mediaLruCache = object : LinkedHashMap<String, CachedMediaEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedMediaEntry>?): Boolean {
            return size > 48
        }
    }

    // In-flight extraction deduplication: tapping a song while predictive prefetch is already
    // halfway done awaits the SAME network call instead of firing a duplicate request!
    private val extractInFlight = ConcurrentHashMap<String, CompletableDeferred<Result<ExtractedMedia>>>()

    // Thread-safe 30-minute in-memory LRU cache of ArtistProfileData (24 artists) for 0ms repeat opens!
    private data class CachedArtistEntry(val data: ArtistProfileData, val fetchedAtMs: Long)
    private val artistCacheLock = Any()
    private val artistLruCache = object : LinkedHashMap<String, CachedArtistEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedArtistEntry>?): Boolean {
            return size > 24
        }
    }

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Smart Fast-Path CDN Verification: once a client profile (e.g. IOS_PRODUCER) passes the
    // 1.5 MiB PO-Token CDN probe, skip the extra synchronous 350-600ms probe round-trip for 20 min!
    // Cleared immediately on any ExoPlayer HTTP 403 via deprioritizePreferredClient().
    @Volatile
    private var verifiedFastClientName: String = ""
    @Volatile
    private var verifiedFastClientUntilMs: Long = 0L

    private fun getCachedMedia(videoId: String): ExtractedMedia? {
        val now = System.currentTimeMillis()
        synchronized(mediaCacheLock) {
            val entry = mediaLruCache[videoId] ?: return null
            if (now - entry.fetchedAtMs > 15L * 60L * 1000L) {
                mediaLruCache.remove(videoId)
                return null
            }
            return entry.media
        }
    }

    private fun putCachedMedia(videoId: String, media: ExtractedMedia) {
        synchronized(mediaCacheLock) {
            mediaLruCache[videoId] = CachedMediaEntry(media, System.currentTimeMillis())
        }
    }

    fun invalidateCachedMedia(videoId: String) {
        synchronized(mediaCacheLock) {
            mediaLruCache.remove(videoId)
        }
    }

    fun getCachedArtistProfile(rawArtistName: String, lang: String = "tr"): ArtistProfileData? {
        val clean = LyricsEngine.cleanArtistName(rawArtistName).ifBlank { rawArtistName.trim() }
        if (clean.isBlank()) return null
        val key = "${clean.lowercase()}|$lang"
        val now = System.currentTimeMillis()
        synchronized(artistCacheLock) {
            val entry = artistLruCache[key] ?: return null
            if (now - entry.fetchedAtMs > 30L * 60L * 1000L) {
                artistLruCache.remove(key)
                return null
            }
            return entry.data
        }
    }

    private fun putCachedArtistProfile(artistName: String, lang: String, data: ArtistProfileData) {
        val key = "${artistName.lowercase()}|$lang"
        synchronized(artistCacheLock) {
            artistLruCache[key] = CachedArtistEntry(data, System.currentTimeMillis())
        }
    }

    /**
     * Startup Warmup: primes clients.json, visitorData, and HTTP/2 TLS socket to youtube.com
     * during app launch so the very first song tap / artist open pays zero cold-start penalty!
     */
    fun warmUpAsync() {
        engineScope.launch {
            runCatching {
                getActiveProfiles(false)
                fetchVisitorData(false)
            }
        }
    }

    /**
     * Predictive Background Prefetch: resolves stream URL into 0ms LRU cache ahead of user tap
     * (Discover Hero #1, Next-in-Queue, Search #1, Artist #1).
     */
    fun prefetchMedia(videoId: String) {
        if (videoId.length != 11) return
        if (getCachedMedia(videoId) != null || extractInFlight.containsKey(videoId)) return
        engineScope.launch {
            runCatching { extract(videoId, forceFresh = false) }
        }
    }

    @Volatile
    private var preferredClientName: String = ""

    @Volatile
    private var cachedVisitorData: String = ""

    @Volatile
    private var lastRemoteFetchMs: Long = 0L

    companion object {
        const val REMOTE_CLIENTS_URL =
            "https://raw.githubusercontent.com/kayradivrik/Velox-Yt/main/clients.json"
        const val REMOTE_CLIENTS_MIRROR_URL =
            "https://cdn.jsdelivr.net/gh/kayradivrik/Velox-Yt@main/clients.json"
        const val GITHUB_RELEASES_API =
            "https://api.github.com/repos/kayradivrik/Velox-Yt/releases/latest"
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val VIDEO_ID_PATTERNS = listOf(
            Regex("""(?:youtube\.com|music\.youtube\.com)/watch\?(?:[^#]*&)?v=([a-zA-Z0-9_-]{11})"""),
            Regex("""youtu\.be/([a-zA-Z0-9_-]{11})"""),
            Regex("""youtube\.com/(?:shorts|embed|live|v)/([a-zA-Z0-9_-]{11})"""),
            Regex("""^([a-zA-Z0-9_-]{11})$""")
        )

        private val PLAYLIST_ID_PATTERN = Regex("""[?&]list=([a-zA-Z0-9_-]{10,})""")

        fun extractVideoId(input: String): String? {
            val trimmed = input.trim()
            for (pat in VIDEO_ID_PATTERNS) {
                val match = pat.find(trimmed)
                if (match != null && match.groupValues.size >= 2) {
                    return match.groupValues[1]
                }
            }
            return null
        }

        fun extractPlaylistId(input: String): String? {
            val m = PLAYLIST_ID_PATTERN.find(input.trim())
            return m?.groupValues?.getOrNull(1)
        }

        fun extractFirstUrl(text: String): String? {
            val m = Regex("""(https?://[^\s"'<>]+)""", RegexOption.IGNORE_CASE).find(text)
            return m?.groupValues?.getOrNull(1)?.trimEnd('.', ',', ')', ';')
        }

        fun sanitizeFilename(raw: String): String {
            val cleaned = raw.map { c ->
                if (c.code < 0x20 || c in "<>:\"/\\|?*") '_' else c
            }.joinToString("").trim().trimEnd('.')
            val safe = cleaned.ifBlank { "velox_media" }
            return if (safe.length > 100) safe.take(100).trimEnd(' ', '.') else safe
        }

        fun builtinProfiles(): List<YouTubeClientProfile> = listOf(
            YouTubeClientProfile(
                clientName = "IOS_PRODUCER",
                clientVersion = "0.147.945",
                clientId = "92",
                userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                osName = "iPhone",
                osVersion = "18.3.2.22D82"
            ),
            YouTubeClientProfile(
                clientName = "VISIONOS",
                clientVersion = "1.02",
                clientId = "101",
                userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
                deviceMake = "Apple",
                deviceModel = "RealityDevice17,1",
                osName = "visionOS",
                osVersion = "26.5.23O471"
            ),
            YouTubeClientProfile(
                clientName = "IOS",
                clientVersion = "20.10.4",
                clientId = "5",
                userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                osName = "iPhone",
                osVersion = "18.3.2.22D82"
            ),
            YouTubeClientProfile(
                clientName = "TVHTML5",
                clientVersion = "7.20250923.13.00",
                clientId = "7",
                userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
            ),
            YouTubeClientProfile(
                clientName = "ANDROID",
                clientVersion = "21.26.364",
                clientId = "3",
                userAgent = "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
                osName = "Android",
                osVersion = "11",
                androidSdkVersion = 30
            )
        )

        fun computeBackoffMs(attempt: Int, baseMs: Long = 500L, maxMs: Long = 5000L): Long {
            val safeAttempt = attempt.coerceIn(0, 6)
            val delay = baseMs * (1L shl safeAttempt)
            return delay.coerceAtMost(maxMs)
        }

        fun parseProfilesJson(jsonText: String): Pair<List<YouTubeClientProfile>, String?> {
            val out = mutableListOf<YouTubeClientProfile>()
            var webVer: String? = null
            try {
                val root = Json.parseToJsonElement(jsonText).jsonObject
                webVer = root["web_browse_version"]?.jsonPrimitive?.contentOrNull
                val arr = root["clients"]?.jsonArray ?: return out to webVer
                for (el in arr) {
                    val obj = el.jsonObject
                    val name = obj["clientName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val ver = obj["clientVersion"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val id = obj["clientId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val ua = obj["userAgent"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (name.isNotBlank() && ver.isNotBlank() && id.isNotBlank() && ua.isNotBlank()) {
                        out.add(
                            YouTubeClientProfile(
                                clientName = name,
                                clientVersion = ver,
                                clientId = id,
                                userAgent = ua,
                                deviceMake = obj["deviceMake"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                deviceModel = obj["deviceModel"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                osName = obj["osName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                osVersion = obj["osVersion"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                androidSdkVersion = obj["androidSdkVersion"]?.jsonPrimitive?.intOrNull ?: 0
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                VeloxLog.error("YouTubeEngine", "Failed parsing clients.json", "CLIENTS_PARSE_ERR", t)
            }
            return out to webVer
        }

        fun parseAutocompleteJson(jsonText: String): List<String> {
            return try {
                val arr = Json.parseToJsonElement(jsonText).jsonArray
                val suggestions = arr.getOrNull(1)?.jsonArray ?: return emptyList()
                suggestions.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .take(8)
            } catch (t: Throwable) {
                VeloxLog.warn("YouTubeEngine", "Autocomplete parse warning", "SUGGEST_PARSE", t)
                emptyList()
            }
        }

        fun parseRelatedTracksFromJson(
            jsonText: String,
            excludeVideoId: String = "",
            maxCount: Int = 25
        ): List<SearchItem> {
            val out = mutableListOf<SearchItem>()
            val seen = mutableSetOf<String>()
            if (excludeVideoId.isNotBlank()) seen.add(excludeVideoId)
            try {
                val root = Json.parseToJsonElement(jsonText)
                walkGenericVideoRenderers(
                    node = root,
                    rendererKeys = setOf("playlistPanelVideoRenderer", "compactVideoRenderer", "videoRenderer"),
                    out = out,
                    seen = seen,
                    maxCount = maxCount,
                    includeLockupViewModels = true
                )
            } catch (t: Throwable) {
                VeloxLog.warn("YouTubeEngine", "Failed parsing related tracks JSON", "REL_PARSE_ERR", t)
            }
            return out
        }

        fun parsePlaylistFromJson(
            jsonText: String,
            playlistId: String,
            maxCount: Int = 60
        ): ExtractedPlaylist {
            val out = mutableListOf<SearchItem>()
            val seen = mutableSetOf<String>()
            var title = "YouTube Playlist"
            var author = ""
            try {
                val root = Json.parseToJsonElement(jsonText)
                val meta = findFirstObjectByKey(root, "playlistHeaderRenderer")
                    ?: findFirstObjectByKey(root, "playlistMetadataRenderer")
                if (meta != null) {
                    val t = extractTextStatic(meta["title"]).ifBlank {
                        meta["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    }
                    if (t.isNotBlank()) title = t
                    val a = extractTextStatic(meta["ownerText"])
                    if (a.isNotBlank()) author = a
                }
                val panelTitle = findFirstObjectByKey(root, "playlist")?.get("title")?.jsonPrimitive?.contentOrNull
                if (!panelTitle.isNullOrBlank() && title == "YouTube Playlist") {
                    title = panelTitle
                }
                walkGenericVideoRenderers(
                    node = root,
                    rendererKeys = setOf("playlistVideoRenderer", "playlistPanelVideoRenderer", "videoRenderer"),
                    out = out,
                    seen = seen,
                    maxCount = maxCount
                )
            } catch (t: Throwable) {
                VeloxLog.warn("YouTubeEngine", "Failed parsing playlist JSON", "PL_PARSE_ERR", t)
            }
            return ExtractedPlaylist(
                playlistId = playlistId,
                title = title,
                author = author,
                items = out
            )
        }

        private fun findFirstObjectByKey(node: JsonElement, key: String): JsonObject? {
            when (node) {
                is JsonObject -> {
                    val direct = node[key] as? JsonObject
                    if (direct != null) return direct
                    for (v in node.values) {
                        val found = findFirstObjectByKey(v, key)
                        if (found != null) return found
                    }
                }
                is JsonArray -> {
                    for (el in node) {
                        val found = findFirstObjectByKey(el, key)
                        if (found != null) return found
                    }
                }
                else -> Unit
            }
            return null
        }

        private fun walkGenericVideoRenderers(
            node: JsonElement,
            rendererKeys: Set<String>,
            out: MutableList<SearchItem>,
            seen: MutableSet<String>,
            maxCount: Int,
            includeLockupViewModels: Boolean = false
        ) {
            if (out.size >= maxCount) return
            when (node) {
                is JsonObject -> {
                    for (k in rendererKeys) {
                        val vr = node[k] as? JsonObject ?: continue
                        val vid = vr["videoId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (vid.length == 11 && seen.add(vid)) {
                            val title = extractTextStatic(vr["title"]).ifBlank { "Track $vid" }
                            val artist = extractTextStatic(vr["shortBylineText"])
                                .ifBlank { extractTextStatic(vr["ownerText"]) }
                                .ifBlank { extractTextStatic(vr["longBylineText"]) }
                                .ifBlank { "YouTube" }
                            val durText = extractTextStatic(vr["lengthText"])
                            val views = extractTextStatic(vr["shortViewCountText"])
                            if (durText.isNotBlank()) {
                                out.add(
                                    SearchItem(
                                        videoId = vid,
                                        title = title,
                                        artist = artist,
                                        durationText = durText,
                                        durationSeconds = parseDurationTextToSeconds(durText),
                                        thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                                        viewCountText = views
                                    )
                                )
                            }
                        }
                    }
                    if (includeLockupViewModels) {
                        val lvm = node["lockupViewModel"] as? JsonObject
                        if (lvm != null) {
                            parseLockupViewModel(lvm)?.let { item ->
                                if (item.videoId.length == 11 && seen.add(item.videoId)) {
                                    out.add(item)
                                }
                            }
                        }
                    }
                    for (v in node.values) {
                        if (out.size >= maxCount) return
                        walkGenericVideoRenderers(v, rendererKeys, out, seen, maxCount, includeLockupViewModels)
                    }
                }
                is JsonArray -> {
                    for (el in node) {
                        if (out.size >= maxCount) return
                        walkGenericVideoRenderers(el, rendererKeys, out, seen, maxCount, includeLockupViewModels)
                    }
                }
                else -> Unit
            }
        }

        private fun parseLockupViewModel(lvm: JsonObject): SearchItem? {
            val contentId = lvm["contentId"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (contentId.length != 11) return null
            val contentType = lvm["contentType"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (contentType.isNotBlank() && !contentType.contains("VIDEO", ignoreCase = true)) return null

            val meta = lvm["metadata"]?.jsonObject?.get("lockupMetadataViewModel") as? JsonObject ?: return null
            val title = meta["title"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
            if (title.isBlank()) return null

            val rows = meta["metadata"]?.jsonObject
                ?.get("contentMetadataViewModel")?.jsonObject
                ?.get("metadataRows") as? JsonArray
            val firstRowText = rows?.firstOrNull()?.let { it as? JsonObject }
                ?.get("metadataParts")?.let { it as? JsonArray }
                ?.firstOrNull()?.let { it as? JsonObject }
                ?.get("text")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()

            // Try to find duration badge inside thumbnail overlays
            val durText = findFirstDurationBadge(lvm).orEmpty()
            if (durText.isBlank()) return null

            return SearchItem(
                videoId = contentId,
                title = title,
                artist = firstRowText.ifBlank { "YouTube" },
                durationText = durText,
                durationSeconds = parseDurationTextToSeconds(durText),
                thumbnailUrl = "https://i.ytimg.com/vi/$contentId/hqdefault.jpg"
            )
        }

        private fun findFirstDurationBadge(node: JsonElement): String? {
            when (node) {
                is JsonObject -> {
                    val txt = node["text"]?.jsonPrimitive?.contentOrNull
                    if (!txt.isNullOrBlank() && Regex("""^\d{1,2}:\d{2}(:\d{2})?$""").matches(txt.trim())) {
                        return txt.trim()
                    }
                    for (v in node.values) {
                        val found = findFirstDurationBadge(v)
                        if (found != null) return found
                    }
                }
                is JsonArray -> {
                    for (el in node) {
                        val found = findFirstDurationBadge(el)
                        if (found != null) return found
                    }
                }
                else -> Unit
            }
            return null
        }

        private fun extractTextStatic(el: JsonElement?): String {
            val obj = el as? JsonObject ?: return ""
            obj["simpleText"]?.jsonPrimitive?.contentOrNull?.let { return it }
            val runs = obj["runs"] as? JsonArray ?: return ""
            return runs.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
                .joinToString("")
        }

        fun parseDurationTextToSeconds(text: String): Long {
            val parts = text.trim().split(":").mapNotNull { it.toLongOrNull() }
            return when (parts.size) {
                3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
                2 -> parts[0] * 60 + parts[1]
                1 -> parts[0]
                else -> 0L
            }
        }

        private val STRONG_MUSIC_CHANNEL_RE = Regex(
            """(\bvevo\b|-\s*topic$|\brecords\b|\bmusic\b|\bmüzik\b|\bmuzik\b|\bnetd\b|\bncs\b|\bsoundtrack\b|\bplak\b|\byapım\b|\byapim\b)""",
            RegexOption.IGNORE_CASE
        )
        private val STRONG_MUSIC_TITLE_RE = Regex(
            """(\bofficial\s*(music\s*)?video\b|\bofficial\s*audio\b|\blyrics?\b|\bsözleri\b|\bklip\b|\bremix\b|\bacoustic\b|\bakustik\b|\bcover\b|\bfeat\.?\b|\bft\.?\b|\bprod\.?\b|\bşarkı\b|\bsarki\b|\bmüzik\b|\balbüm\b|\balbum\b|\binstrumental\b|\bost\b|\blive\s*session\b)""",
            RegexOption.IGNORE_CASE
        )
        private val NON_MUSIC_VIDEO_RE = Regex(
            """(\bminecraft\b|\broblox\b|\bvalorant\b|\bcsgo\b|\bcs2\b|\bfortnite\b|\bgta\b|\bpubg\b|\bbrawl\s*stars\b|\bgameplay\b|\bplaythrough\b|\bwalkthrough\b|\bspeedrun\b|\blet'?s\s*play\b|\bhaber\b|\btele1\b|\btele3\b|\bhabertürk\b|\bhalk\s*tv\b|\bsözcü\b|\bcnn\s*türk\b|\bntv\b|\bcanlı\s*yayın\b|\bröportaj\b|\bpodcast\b|\bvlog\b|\breaction\b|\btepki\b|\binceleme\b|\breview\b|\bunboxing\b|\bkutu\s*açılımı\b|\btutorial\b|\bnasıl\s*yapılır\b|\bhow\s*to\b|\bexperiments?\b|\bchallenge\b|\bprank\b|\bbelgesel\b|\bdocumentary\b|\bmaç\s*özeti\b|\bhighlights\b|\bbölüm\s*\d+|\bepisode\s*\d+|\bsomething\s+is\s+wrong\b)""",
            RegexOption.IGNORE_CASE
        )

        /**
         * Classifies whether a YouTube item is a music track vs. a general non-music video
         * (gaming, news, podcast, vlog, documentary, Shorts).
         * Keeps Music Discover, Autoplay Radio, and Recently Played strictly pure music!
         */
        fun isLikelyMusicTrack(
            title: String,
            artist: String,
            durationSeconds: Long
        ): Boolean {
            val combined = "$title $artist"
            val hasStrongMusicSignal =
                STRONG_MUSIC_CHANNEL_RE.containsMatchIn(artist) ||
                    STRONG_MUSIC_TITLE_RE.containsMatchIn(title)

            // Reject non-music gaming / news / podcast / vlog videos immediately
            if (NON_MUSIC_VIDEO_RE.containsMatchIn(combined) && !STRONG_MUSIC_TITLE_RE.containsMatchIn(title)) {
                return false
            }

            // Duration bounds: Shorts (<45s) and long videos (>11 min; >15 min even with music keyword)
            if (durationSeconds in 1L..44L) return false
            if (durationSeconds > 900L) return false
            if (durationSeconds > 660L && !hasStrongMusicSignal) return false

            // Question/clickbait commentary titles over 6.5 min without music markers are vlogs/talks
            if (!hasStrongMusicSignal && durationSeconds > 390L &&
                (title.contains("?") || title.contains("!") || title.length > 72)
            ) {
                return false
            }

            return true
        }

        /**
         * Pure helper that derives clean, deduplicated "Fans Also Like" related artists
         * from YouTube Radio recommendations while excluding the active artist themselves.
         */
        fun extractRelatedArtistsFromTracks(
            selfArtist: String,
            relatedTracks: List<SearchItem>,
            maxCount: Int = 8
        ): List<RelatedArtistItem> {
            val selfNorm = LyricsEngine.cleanArtistName(selfArtist).lowercase()
            val seen = mutableSetOf<String>()
            if (selfNorm.isNotBlank()) seen.add(selfNorm)
            val out = mutableListOf<RelatedArtistItem>()
            for (t in relatedTracks) {
                val clean = LyricsEngine.cleanArtistName(t.artist)
                val key = clean.lowercase()
                if (clean.length < 2 || key == "youtube" || key == "music" || key == "various artists") continue
                if (selfNorm.isNotBlank() && (key.contains(selfNorm) || selfNorm.contains(key))) continue
                if (seen.add(key)) {
                    out.add(RelatedArtistItem(name = clean, thumbnailUrl = t.thumbnailUrl))
                    if (out.size >= maxCount) break
                }
            }
            return out
        }

        /**
         * Selects the cleanest hardware-accelerated video playback stream pair (adaptive H.264 + AAC
         * for ExoPlayer MergingMediaSource, or progressive MP4 fallback) up to [preferredMaxHeight].
         */
        fun selectVideoPlaybackPlan(
            media: ExtractedMedia,
            preferredMaxHeight: Int = 1080
        ): VideoPlaybackPlan? {
            val videoFormats = media.formats.filter { it.hasVideo && it.url.isNotBlank() && it.height in 144..2160 }
            if (videoFormats.isEmpty()) return null

            val availableHeights = videoFormats
                .map { it.height }
                .distinct()
                .sortedDescending()

            val targetHeight = availableHeights.firstOrNull { it <= preferredMaxHeight }
                ?: availableHeights.last()

            val bestAudio = media.bestAudio ?: media.formats
                .filter { it.hasAudio && !it.hasVideo && it.url.isNotBlank() }
                .maxByOrNull { it.bitrate }

            // 1. Prefer adaptive video + audio at targetHeight (H.264/avc1 preferred for universal HW decode)
            val atTarget = videoFormats.filter { it.height == targetHeight }
            val progressiveAtTarget = atTarget.firstOrNull { it.hasAudio }
            val adaptiveAtTarget = atTarget
                .filter { !it.hasAudio }
                .sortedWith(
                    compareByDescending<StreamFormat> { it.videoCodec.contains("avc", ignoreCase = true) || it.container.equals("mp4", ignoreCase = true) }
                        .thenByDescending { it.fps }
                        .thenByDescending { it.bitrate }
                )
                .firstOrNull()

            if (adaptiveAtTarget != null && bestAudio != null) {
                return VideoPlaybackPlan(
                    videoUrl = adaptiveAtTarget.url,
                    audioUrl = bestAudio.url,
                    userAgent = adaptiveAtTarget.userAgent.ifBlank { bestAudio.userAgent },
                    height = adaptiveAtTarget.height,
                    fps = adaptiveAtTarget.fps.coerceAtLeast(24),
                    codecLabel = when {
                        adaptiveAtTarget.videoCodec.contains("avc", true) -> "H.264"
                        adaptiveAtTarget.videoCodec.contains("vp9", true) -> "VP9"
                        adaptiveAtTarget.videoCodec.contains("av01", true) -> "AV1"
                        else -> adaptiveAtTarget.container.uppercase()
                    },
                    availableHeights = availableHeights,
                    referer = adaptiveAtTarget.referer,
                    isHls = adaptiveAtTarget.isHls
                )
            }

            // 2. Fallback to progressive stream (muxed video + audio in one URL)
            val fallbackProg = progressiveAtTarget
                ?: videoFormats.filter { it.hasAudio }.maxByOrNull { it.height }
            if (fallbackProg != null) {
                return VideoPlaybackPlan(
                    videoUrl = fallbackProg.url,
                    audioUrl = null,
                    userAgent = fallbackProg.userAgent,
                    height = fallbackProg.height,
                    fps = fallbackProg.fps.coerceAtLeast(24),
                    codecLabel = if (fallbackProg.isHls) "HLS" else fallbackProg.container.uppercase(),
                    availableHeights = availableHeights,
                    referer = fallbackProg.referer,
                    isHls = fallbackProg.isHls
                )
            }

            return null
        }

        fun buildQualityOptions(formats: List<StreamFormat>): List<QualityOption> {
            val audios = formats.filter { it.hasAudio && !it.hasVideo }
            fun pickAudio(preferMp4: Boolean): StreamFormat? {
                return audios.maxByOrNull { f ->
                    var score = 0L
                    if (preferMp4 && (f.container == "m4a" || f.audioCodec.startsWith("mp4a"))) score += 100_000_000L
                    if (!preferMp4 && (f.container == "webm" || f.audioCodec.startsWith("opus"))) score += 100_000_000L
                    if (f.audioCodec.startsWith("mp4a")) score += 20_000_000L
                    if (f.audioCodec.startsWith("opus")) score += 25_000_000L
                    score + f.bitrate
                }
            }

            val options = mutableListOf<QualityOption>()

            // Best Audio Only option first for Music users (M4A AAC plays everywhere & supports album art)
            val bestM4a = pickAudio(preferMp4 = true)
            if (bestM4a != null) {
                options.add(
                    QualityOption(
                        label = "Audio (M4A)",
                        badge = "MUSIC",
                        container = bestM4a.container.ifBlank { "m4a" },
                        videoCodec = "",
                        audioCodec = prettyAudioCodec(bestM4a.audioCodec),
                        height = 0,
                        fps = 0,
                        estimatedBytes = bestM4a.contentLength,
                        videoFormat = null,
                        audioFormat = bestM4a,
                        needsMuxing = false
                    )
                )
            }

            // Group videos by resolution height (prefer MP4 H.264 for universal Android MediaMuxer compatibility!)
            val byHeight = mutableMapOf<Int, StreamFormat>()
            for (f in formats) {
                if (!f.hasVideo) continue
                val h = if (f.height > 0) f.height else 720
                val prev = byHeight[h]
                if (prev == null || videoRank(f) > videoRank(prev)) {
                    byHeight[h] = f
                }
            }

            val sortedHeights = byHeight.keys.sortedDescending()
            for (h in sortedHeights) {
                val vf = byHeight[h] ?: continue
                val badge = when {
                    h >= 2160 -> "4K UHD"
                    h >= 1440 -> "2K QHD"
                    h == 1080 -> "RECOMMENDED"
                    else -> ""
                }
                if (vf.hasAudio) {
                    options.add(
                        QualityOption(
                            label = "${h}p",
                            badge = badge,
                            container = vf.container.ifBlank { "mp4" },
                            videoCodec = prettyVideoCodec(vf.videoCodec),
                            audioCodec = prettyAudioCodec(vf.audioCodec),
                            height = h,
                            fps = vf.fps,
                            estimatedBytes = vf.contentLength,
                            videoFormat = vf,
                            audioFormat = null,
                            needsMuxing = false
                        )
                    )
                } else {
                    val preferMp4 = vf.container == "mp4"
                    // Strictly pair compatible containers for Android MediaMuxer (mp4+m4a or webm+webm)
                    val matchingAudio = if (preferMp4) {
                        audios.filter { it.container == "m4a" || it.container == "mp4" }.maxByOrNull { it.bitrate }
                    } else {
                        audios.filter { it.container == "webm" }.maxByOrNull { it.bitrate }
                    }
                    val af = matchingAudio ?: pickAudio(preferMp4)
                    val outExt = when {
                        vf.container == "webm" && af?.container == "webm" -> "webm"
                        vf.container == "mp4" && (af == null || af.container == "m4a" || af.container == "mp4") -> "mp4"
                        vf.container == "webm" -> "webm"
                        else -> "mp4"
                    }
                    // Skip mismatched codec pairs that Android MediaMuxer rejects (e.g. VP9+AAC in MP4)
                    if (vf.container == "webm" && af != null && af.container != "webm") continue
                    if (vf.container == "mp4" && af != null && af.container == "webm") continue
                    options.add(
                        QualityOption(
                            label = "${h}p",
                            badge = badge,
                            container = outExt,
                            videoCodec = prettyVideoCodec(vf.videoCodec),
                            audioCodec = af?.let { prettyAudioCodec(it.audioCodec) } ?: "AAC",
                            height = h,
                            fps = vf.fps,
                            estimatedBytes = vf.contentLength + (af?.contentLength ?: 0L),
                            videoFormat = vf,
                            audioFormat = af,
                            needsMuxing = af != null
                        )
                    )
                }
            }
            return options
        }

        private fun videoRank(f: StreamFormat): Long {
            val codecScore = when {
                f.videoCodec.startsWith("avc1") -> 3_000_000_000L
                f.videoCodec.startsWith("vp9") || f.videoCodec.startsWith("vp09") -> 2_000_000_000L
                f.videoCodec.startsWith("av01") -> 1_000_000_000L
                else -> 500_000_000L
            }
            val mp4Bonus = if (f.container == "mp4") 500_000_000L else 0L
            return codecScore + mp4Bonus + f.fps * 1_000_000L + f.bitrate
        }

        fun prettyVideoCodec(raw: String): String = when {
            raw.startsWith("avc1") -> "H.264"
            raw.startsWith("vp9") || raw.startsWith("vp09") -> "VP9"
            raw.startsWith("av01") -> "AV1"
            else -> raw.uppercase().ifBlank { "VIDEO" }
        }

        fun prettyAudioCodec(raw: String): String = when {
            raw.startsWith("mp4a") -> "AAC"
            raw.startsWith("opus") -> "OPUS"
            else -> raw.uppercase().ifBlank { "AUDIO" }
        }
    }

    suspend fun getActiveProfiles(forceRefresh: Boolean = false): List<YouTubeClientProfile> =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            var needRemote = forceRefresh

            if (cachedProfiles.isEmpty()) {
                var loaded = builtinProfiles()
                var cacheFresh = false
                if (clientsCacheFile != null && clientsCacheFile.exists()) {
                    val ageMs = now - clientsCacheFile.lastModified()
                    cacheFresh = ageMs in 0 until TimeUnit.HOURS.toMillis(24)
                    val parsedCache = AtomicFiles.readWithBackupRecovery(clientsCacheFile, "YouTubeEngine") { text ->
                        parseProfilesJson(text)
                    }
                    if (parsedCache != null && parsedCache.first.isNotEmpty()) {
                        loaded = parsedCache.first
                        if (!parsedCache.second.isNullOrBlank()) webBrowseVersion = parsedCache.second!!
                    }
                }
                cachedProfiles = loaded
                if (!cacheFresh) needRemote = true
            }

            // 0. Check permanent local user override (filesDir/clients_override.json)
            //    so VELOX Android stays operational 10+ years from now even with zero remote repo!
            val overrideFile = clientsCacheFile?.parentFile?.let { File(it, "clients_override.json") }
            if (overrideFile != null && overrideFile.exists() && overrideFile.length() > 16L) {
                runCatching {
                    val (parsed, wv) = parseProfilesJson(overrideFile.readText(Charsets.UTF_8))
                    if (parsed.isNotEmpty()) {
                        cachedProfiles = parsed
                        if (!wv.isNullOrBlank()) webBrowseVersion = wv
                        needRemote = false
                    }
                }
            }

            if (needRemote && (forceRefresh || now - lastRemoteFetchMs > TimeUnit.MINUTES.toMillis(10))) {
                lastRemoteFetchMs = now
                val refreshBlock: () -> Unit = {
                    val shortClient = httpClient.newBuilder()
                        .connectTimeout(4, TimeUnit.SECONDS)
                        .readTimeout(4, TimeUnit.SECONDS)
                        .build()
                    var fetchedRemote = false
                    for (manifestUrl in listOf(REMOTE_CLIENTS_URL, REMOTE_CLIENTS_MIRROR_URL)) {
                        try {
                            val req = Request.Builder().url(manifestUrl).get().build()
                            shortClient.newCall(req).execute().use { resp ->
                                if (resp.isSuccessful) {
                                    val body = resp.body?.string().orEmpty()
                                    val (parsed, wv) = parseProfilesJson(body)
                                    if (parsed.isNotEmpty()) {
                                        cachedProfiles = parsed
                                        if (!wv.isNullOrBlank()) webBrowseVersion = wv
                                        clientsCacheFile?.let { AtomicFiles.writeTextAtomic(it, body) }
                                        VeloxLog.info("YouTubeEngine", "Updated clients.json (${parsed.size} profiles)", "CLIENTS_SYNC")
                                        fetchedRemote = true
                                        return@use
                                    }
                                }
                            }
                            if (fetchedRemote) break
                        } catch (t: Throwable) {
                            VeloxLog.warn("YouTubeEngine", "Manifest mirror failed ($manifestUrl)", "CLIENTS_NET", t)
                        }
                    }
                }
                if (forceRefresh) {
                    refreshBlock()
                } else {
                    // Never block playback/search/artist taps on GitHub CDN fetch!
                    engineScope.launch { refreshBlock() }
                }
            }

            val list = cachedProfiles.ifEmpty { builtinProfiles() }.toMutableList()
            val pref = preferredClientName
            if (pref.isNotBlank()) {
                val idx = list.indexOfFirst { it.clientName == pref }
                if (idx > 0) {
                    val item = list.removeAt(idx)
                    list.add(0, item)
                }
            }
            list
        }

    suspend fun forceRefreshProfiles(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            var lastErr: Throwable? = null
            for (manifestUrl in listOf(REMOTE_CLIENTS_URL, REMOTE_CLIENTS_MIRROR_URL)) {
                try {
                    val req = Request.Builder().url(manifestUrl).get().build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) error("HTTP ${resp.code}")
                        val body = resp.body?.string().orEmpty()
                        val (parsed, wv) = parseProfilesJson(body)
                        if (parsed.isEmpty()) error("No valid profiles in clients.json")
                        cachedProfiles = parsed
                        if (!wv.isNullOrBlank()) webBrowseVersion = wv
                        lastRemoteFetchMs = System.currentTimeMillis()
                        clientsCacheFile?.let { AtomicFiles.writeTextAtomic(it, body) }
                        VeloxLog.info("YouTubeEngine", "Force-refreshed clients.json (${parsed.size} profiles)", "CLIENTS_REFRESH")
                        return@runCatching parsed.size
                    }
                } catch (t: Throwable) {
                    lastErr = t
                }
            }
            // Live ytcfg fallback if both remote mirrors are unreachable years from now
            discoverLiveYoutubeConfig()
            throw lastErr ?: IllegalStateException("Mirror refresh failed")
        }
    }

    /**
     * 10-Year Longevity Self-Healer: scrapes live INNERTUBE_CLIENT_VERSION & VISITOR_DATA
     * directly from youtube.com ytcfg.set(...) so search/browse keep working even if
     * bundled client versions expire years from now without any app update.
     */
    fun discoverLiveYoutubeConfig() {
        try {
            val shortClient = httpClient.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url("https://www.youtube.com/")
                .header("User-Agent", WEB_USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()
            shortClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return
                // Read up to 512 KB in a loop (a single read() returns only the first TLS record!)
                val html = resp.body?.byteStream()?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val buf = CharArray(512 * 1024)
                    var total = 0
                    while (total < buf.size) {
                        val r = reader.read(buf, total, buf.size - total)
                        if (r <= 0) break
                        total += r
                    }
                    if (total > 0) String(buf, 0, total) else ""
                }.orEmpty()
                Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"(2\.[0-9.]+)"""").find(html)
                    ?.groupValues?.getOrNull(1)?.let { ver ->
                        webBrowseVersion = ver
                        VeloxLog.info("YouTubeEngine", "Live-discovered WEB clientVersion=$ver", "YTCFG_HEAL")
                    }
                Regex(""""VISITOR_DATA"\s*:\s*"([^"]+)"""").find(html)
                    ?.groupValues?.getOrNull(1)?.let { vd ->
                        if (vd.length > 8) cachedVisitorData = vd
                    }
            }
        } catch (_: Throwable) {
            // Non-fatal; keep existing version
        }
    }

    /**
     * Fetches instant live YouTube autocomplete suggestions while typing (~50ms).
     */
    suspend fun fetchSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext emptyList()
        try {
            val encoded = java.net.URLEncoder.encode(clean, "UTF-8")
            val url = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=$encoded"
            val shortClient = httpClient.newBuilder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", WEB_USER_AGENT)
                .get()
                .build()
            shortClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                parseAutocompleteJson(resp.body?.string().orEmpty())
            }
        } catch (t: Throwable) {
            VeloxLog.warn("YouTubeEngine", "Autocomplete fetch failed", "SUGGEST_NET", t)
            emptyList()
        }
    }

    suspend fun search(query: String, lang: String = "tr"): Result<List<SearchItem>> = withContext(Dispatchers.IO) {
        runCatching {
            if (query.isBlank()) return@runCatching emptyList()
            getActiveProfiles(false)
            val visitor = fetchVisitorData()
            val hl = if (lang == "en") "en" else "tr"
            val gl = if (lang == "en") "US" else "TR"

            val payload = buildJsonObject {
                put("query", query.trim())
                putJsonObject("context") {
                    putJsonObject("client") {
                        put("clientName", "WEB")
                        put("clientVersion", webBrowseVersion)
                        put("hl", hl)
                        put("gl", gl)
                        if (visitor.isNotBlank()) put("visitorData", visitor)
                    }
                }
            }.toString()

            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("User-Agent", WEB_USER_AGENT)
                .header("X-YouTube-Client-Name", "1")
                .header("X-YouTube-Client-Version", webBrowseVersion)
                .header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/")
                .build()

            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Search HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }

            val root = json.parseToJsonElement(body)
            val results = mutableListOf<SearchItem>()
            val seen = mutableSetOf<String>()
            walkGenericVideoRenderers(
                node = root,
                rendererKeys = setOf("videoRenderer"),
                out = results,
                seen = seen,
                maxCount = 30,
                includeLockupViewModels = true
            )
            results
        }
    }

    /**
     * Builds a rich Spotify / YouTube Music style Artist Profile:
     * - Ranked, deduplicated Popular Tracks (strictly music-filtered)
     * - Public Album / Playlist releases by this artist
     * - Co-listened "Fans Also Like" similar artists derived from real YouTube Radio mix
     */
    suspend fun fetchArtistProfile(
        rawArtistName: String,
        lang: String = "tr"
    ): Result<ArtistProfileData> = fetchArtistProfileProgressive(rawArtistName, lang, onPartial = null)

    /**
     * Ultra-Fast Parallel + Progressive Artist Profile Loader:
     * 1. Returns in 0 ms on 30-min LRU cache hit!
     * 2. On cache miss, fires Top Songs search + Albums/Playlists search IN PARALLEL at t=0ms!
     * 3. Emits [onPartial] the instant Top Songs arrive (~350ms) so the Hero + Play + Popular list
     *    render immediately (3x faster!) and pre-warms the #1 song stream in background.
     * 4. Streams in Albums & "Fans Also Like" seamlessly milliseconds later, then caches the result!
     */
    suspend fun fetchArtistProfileProgressive(
        rawArtistName: String,
        lang: String = "tr",
        onPartial: (suspend (ArtistProfileData) -> Unit)? = null
    ): Result<ArtistProfileData> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanArtist = LyricsEngine.cleanArtistName(rawArtistName).ifBlank { rawArtistName.trim() }
            if (cleanArtist.isBlank()) error("Empty artist name")

            // 0. Instant 0ms cache hit
            getCachedArtistProfile(cleanArtist, lang)?.let { cached ->
                cached.topTracks.firstOrNull()?.videoId?.let { prefetchMedia(it) }
                onPartial?.invoke(cached)
                return@runCatching cached
            }

            coroutineScope {
                // 1. Launch Top Songs + Albums/Playlists IN PARALLEL at t=0ms!
                val songsDeferred = async {
                    search("$cleanArtist songs", lang = lang).getOrDefault(emptyList())
                }
                val releasesDeferred = async {
                    runCatching { searchPlaylistsForArtist("$cleanArtist album", lang) }.getOrDefault(emptyList())
                }

                val rawSongs = songsDeferred.await()
                val musicSongs = rawSongs.filter { isLikelyMusicTrack(it.title, it.artist, it.durationSeconds) }
                val candidatePool = if (musicSongs.size >= 3) musicSongs else rawSongs

                val artistLow = cleanArtist.lowercase()
                val prioritized = candidatePool
                    .sortedByDescending { item ->
                        val aMatch = LyricsEngine.cleanArtistName(item.artist).lowercase().contains(artistLow)
                        val tMatch = item.title.lowercase().contains(artistLow)
                        when {
                            aMatch && tMatch -> 3
                            aMatch -> 2
                            tMatch -> 1
                            else -> 0
                        }
                    }
                    .distinctBy { item ->
                        LyricsEngine.cleanDisplayMetadata(item.title, item.artist).first.lowercase()
                    }
                    .take(15)

                if (prioritized.isEmpty()) error("No tracks found for $cleanArtist")

                val topTrack = prioritized.first()
                // Pre-warm #1 artist song so tapping Play on the artist page starts audio instantly!
                prefetchMedia(topTrack.videoId)

                val heroUrl = topTrack.thumbnailUrl
                    .replace("mqdefault.jpg", "hqdefault.jpg")
                    .ifBlank { prioritized.firstOrNull { it.thumbnailUrl.isNotBlank() }?.thumbnailUrl.orEmpty() }

                // Emit Hero + Popular Songs IMMEDIATELY while Albums & Similar Artists finish!
                val partialReleases = if (releasesDeferred.isCompleted) releasesDeferred.await() else emptyList()
                val partialProfile = ArtistProfileData(
                    artistName = cleanArtist,
                    heroImageUrl = heroUrl,
                    topTracks = prioritized,
                    releases = partialReleases,
                    similarArtists = emptyList()
                )
                onPartial?.invoke(partialProfile)

                // Launch Similar Artists in parallel with whatever remains of Releases
                val similarDeferred = async {
                    val relatedTracks = fetchRelatedTracks(topTrack.videoId, fallbackArtist = cleanArtist, musicOnly = true)
                        .getOrDefault(emptyList())
                    extractRelatedArtistsFromTracks(cleanArtist, relatedTracks, maxCount = 8)
                }

                val finalReleases = releasesDeferred.await()
                val similarArtists = similarDeferred.await()

                val full = ArtistProfileData(
                    artistName = cleanArtist,
                    heroImageUrl = heroUrl,
                    topTracks = prioritized,
                    releases = finalReleases,
                    similarArtists = similarArtists
                )
                putCachedArtistProfile(cleanArtist, lang, full)
                VeloxLog.info(
                    "YouTubeEngine",
                    "Loaded Artist Profile '$cleanArtist' (tracks=${prioritized.size}, releases=${finalReleases.size}, similar=${similarArtists.size})",
                    "ARTIST_OK"
                )
                full
            }
        }
    }

    private fun searchPlaylistsForArtist(query: String, lang: String): List<ArtistReleaseItem> {
        val hl = if (lang == "en") "en" else "tr"
        val gl = if (lang == "en") "US" else "TR"
        val payload = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB")
                    put("clientVersion", webBrowseVersion)
                    put("hl", hl)
                    put("gl", gl)
                }
            }
            put("query", query)
            put("params", "EgIQAw%3D%3D") // YouTube official filter: Playlists / Albums only
        }.toString()

        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", WEB_USER_AGENT)
            .header("X-YouTube-Client-Name", "1")
            .header("X-YouTube-Client-Version", webBrowseVersion)
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }

        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<ArtistReleaseItem>()
        val seen = mutableSetOf<String>()

        fun walk(el: JsonElement) {
            if (out.size >= 8) return
            when (el) {
                is JsonObject -> {
                    val pr = el["playlistRenderer"] as? JsonObject
                    if (pr != null) {
                        val pid = pr["playlistId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val title = extractTextField(pr["title"]).trim()
                        val count = pr["videoCount"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val thumb = (pr["thumbnails"] as? JsonArray)?.firstOrNull()?.jsonObject
                            ?.get("thumbnails")?.jsonArray?.lastOrNull()?.jsonObject
                            ?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (pid.length >= 10 && title.isNotBlank() && seen.add(pid)) {
                            val sub = if (count.isNotBlank()) {
                                if (lang == "en") "$count tracks" else "$count parça"
                            } else ""
                            out.add(ArtistReleaseItem(pid, title, sub, thumb))
                        }
                    }
                    // Newer InnerTube lockupViewModel playlist cards
                    val lvm = el["lockupViewModel"] as? JsonObject
                    if (lvm != null) {
                        val pid = lvm["contentId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val ctype = lvm["contentType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (pid.length >= 10 && ctype.contains("PLAYLIST", ignoreCase = true) && seen.add(pid)) {
                            val title = lvm["metadata"]?.jsonObject
                                ?.get("lockupMetadataViewModel")?.jsonObject
                                ?.get("title")?.jsonObject
                                ?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
                            val thumb = lvm["contentImage"]?.jsonObject
                                ?.get("collectionThumbnailViewModel")?.jsonObject
                                ?.get("primaryThumbnail")?.jsonObject
                                ?.get("thumbnailViewModel")?.jsonObject
                                ?.get("image")?.jsonObject
                                ?.get("sources")?.jsonArray?.lastOrNull()?.jsonObject
                                ?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()
                            if (title.isNotBlank()) {
                                out.add(ArtistReleaseItem(pid, title, if (lang == "en") "Album / Mix" else "Albüm / Liste", thumb))
                            }
                        }
                    }
                    for (v in el.values) walk(v)
                }
                is JsonArray -> for (child in el) walk(child)
                else -> {}
            }
        }
        walk(root)
        return out
    }

    /**
     * Fetches YouTube recommendations via InnerTube `/next`.
     * - When [musicOnly] is true (Discover / Autoplay Radio / Similar Songs): uses YouTube's
     *   `RD<videoId>` Radio Mix and filters all candidates through [isLikelyMusicTrack] so
     *   gaming/news/podcast videos NEVER pollute music recommendations.
     * - When [musicOnly] is false (In-App Video Player "Up Next"): returns normal related YouTube videos.
     */
    suspend fun fetchRelatedTracks(
        videoId: String,
        fallbackArtist: String = "",
        musicOnly: Boolean = true
    ): Result<List<SearchItem>> = withContext(Dispatchers.IO) {
        runCatching {
            getActiveProfiles(false)
            val visitor = fetchVisitorData()

            fun callNext(includeRadioMix: Boolean): List<SearchItem> {
                val payload = buildJsonObject {
                    put("videoId", videoId)
                    if (includeRadioMix) put("playlistId", "RD$videoId")
                    putJsonObject("context") {
                        putJsonObject("client") {
                            put("clientName", "WEB")
                            put("clientVersion", webBrowseVersion)
                            put("hl", "en")
                            put("gl", "US")
                            if (visitor.isNotBlank()) put("visitorData", visitor)
                        }
                    }
                }.toString()

                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/next?prettyPrint=false")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .header("User-Agent", WEB_USER_AGENT)
                    .header("X-YouTube-Client-Name", "1")
                    .header("X-YouTube-Client-Version", webBrowseVersion)
                    .header("Origin", "https://www.youtube.com")
                    .header("Referer", "https://www.youtube.com/watch?v=$videoId")
                    .build()

                val body = httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Related HTTP ${resp.code}")
                    resp.body?.string().orEmpty()
                }
                val parsed = parseRelatedTracksFromJson(body, excludeVideoId = videoId, maxCount = 28)
                return if (musicOnly) {
                    parsed.filter { isLikelyMusicTrack(it.title, it.artist, it.durationSeconds) }
                } else {
                    parsed
                }
            }

            if (!musicOnly) {
                val sidebarVideos = try {
                    callNext(includeRadioMix = false)
                } catch (t: Throwable) {
                    VeloxLog.warn("YouTubeEngine", "Video sidebar /next failed for $videoId", "NEXT_ERR", t)
                    emptyList()
                }
                if (sidebarVideos.isNotEmpty()) return@runCatching sidebarVideos
            }

            // 1. Try YouTube Radio Mix (`RD<videoId>`) for music-tuned recommendations
            val radioTracks = try {
                callNext(includeRadioMix = true)
            } catch (t: Throwable) {
                VeloxLog.warn("YouTubeEngine", "Radio Mix /next failed for $videoId", "RADIO_ERR", t)
                emptyList()
            }
            if (radioTracks.size >= 3) {
                VeloxLog.info("YouTubeEngine", "Loaded ${radioTracks.size} Radio music recommendations for $videoId", "RADIO_OK")
                return@runCatching radioTracks
            }

            // 2. Fallback to standard related sidebar `/next` without RD prefix
            val sidebarTracks = try {
                callNext(includeRadioMix = false)
            } catch (t: Throwable) {
                VeloxLog.warn("YouTubeEngine", "Sidebar /next failed for $videoId", "NEXT_ERR", t)
                emptyList()
            }
            val merged = (radioTracks + sidebarTracks).distinctBy { it.videoId }
            if (merged.isNotEmpty()) {
                return@runCatching merged
            }

            // 3. Final fallback: artist music search (strictly music-filtered)
            if (fallbackArtist.isNotBlank()) {
                val cleaned = LyricsEngine.cleanArtistName(fallbackArtist)
                val found = search("$cleaned songs").getOrDefault(emptyList())
                    .filterNot { it.videoId == videoId }
                    .let { list ->
                        if (musicOnly) list.filter { isLikelyMusicTrack(it.title, it.artist, it.durationSeconds) } else list
                    }
                if (found.isNotEmpty()) return@runCatching found
            }
            emptyList()
        }
    }

    /**
     * Extracts a YouTube Playlist (`PL...`, `OL...`, `RD...`) into playable & batch-downloadable tracks.
     */
    suspend fun extractPlaylist(urlOrListId: String): Result<ExtractedPlaylist> = withContext(Dispatchers.IO) {
        runCatching {
            val listId = extractPlaylistId(urlOrListId)
                ?: urlOrListId.trim().takeIf { it.length >= 10 && !it.contains(" ") }
                ?: error("Invalid YouTube playlist URL or ID")
            val seedVideoId = extractVideoId(urlOrListId)

            getActiveProfiles(false)
            val visitor = fetchVisitorData()

            val isRadioMix = listId.startsWith("RD")
            val body = if (isRadioMix) {
                val payload = buildJsonObject {
                    put("playlistId", listId)
                    if (!seedVideoId.isNullOrBlank()) put("videoId", seedVideoId)
                    putJsonObject("context") {
                        putJsonObject("client") {
                            put("clientName", "WEB")
                            put("clientVersion", webBrowseVersion)
                            put("hl", "en")
                            put("gl", "US")
                            if (visitor.isNotBlank()) put("visitorData", visitor)
                        }
                    }
                }.toString()
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/next?prettyPrint=false")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .header("User-Agent", WEB_USER_AGENT)
                    .header("X-YouTube-Client-Name", "1")
                    .header("X-YouTube-Client-Version", webBrowseVersion)
                    .header("Origin", "https://www.youtube.com")
                    .header("Referer", "https://www.youtube.com/")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Mix HTTP ${resp.code}")
                    resp.body?.string().orEmpty()
                }
            } else {
                val browseId = if (listId.startsWith("VL")) listId else "VL$listId"
                val payload = buildJsonObject {
                    put("browseId", browseId)
                    putJsonObject("context") {
                        putJsonObject("client") {
                            put("clientName", "WEB")
                            put("clientVersion", webBrowseVersion)
                            put("hl", "en")
                            put("gl", "US")
                            if (visitor.isNotBlank()) put("visitorData", visitor)
                        }
                    }
                }.toString()
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .header("User-Agent", WEB_USER_AGENT)
                    .header("X-YouTube-Client-Name", "1")
                    .header("X-YouTube-Client-Version", webBrowseVersion)
                    .header("Origin", "https://www.youtube.com")
                    .header("Referer", "https://www.youtube.com/playlist?list=$listId")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Playlist HTTP ${resp.code}")
                    resp.body?.string().orEmpty()
                }
            }

            val parsed = parsePlaylistFromJson(body, listId, maxCount = 60)
            if (parsed.items.isEmpty()) error("No tracks found in playlist $listId")
            VeloxLog.info("YouTubeEngine", "Extracted playlist '${parsed.title}' (${parsed.items.size} tracks)", "PL_OK")
            parsed
        }
    }

    private fun walkSearchResults(
        node: JsonElement,
        out: MutableList<SearchItem>,
        seen: MutableSet<String>
    ) {
        if (out.size >= 30) return
        when (node) {
            is JsonObject -> {
                val vr = node["videoRenderer"] as? JsonObject
                if (vr != null) {
                    val vid = vr["videoId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (vid.length == 11 && seen.add(vid)) {
                        val title = extractTextField(vr["title"]).ifBlank { "Video $vid" }
                        val artist = extractTextField(vr["ownerText"])
                            .ifBlank { extractTextField(vr["longBylineText"]) }
                            .ifBlank { "YouTube" }
                        val durText = extractTextField(vr["lengthText"])
                        val views = extractTextField(vr["shortViewCountText"])
                        // Skip livestreams with no duration text when browsing music
                        if (durText.isNotBlank()) {
                            out.add(
                                SearchItem(
                                    videoId = vid,
                                    title = title,
                                    artist = artist,
                                    durationText = durText,
                                    durationSeconds = parseDurationTextToSeconds(durText),
                                    thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                                    viewCountText = views
                                )
                            )
                        }
                    }
                }
                for (value in node.values) {
                    walkSearchResults(value, out, seen)
                }
            }
            is JsonArray -> {
                for (el in node) {
                    walkSearchResults(el, out, seen)
                }
            }
            else -> Unit
        }
    }

    private fun extractTextField(el: JsonElement?): String {
        val obj = el as? JsonObject ?: return ""
        obj["simpleText"]?.jsonPrimitive?.contentOrNull?.let { return it }
        val runs = obj["runs"] as? JsonArray ?: return ""
        return runs.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
            .joinToString("")
    }

    private suspend fun fetchVisitorData(forceFresh: Boolean = false): String {
        if (!forceFresh && cachedVisitorData.isNotBlank()) return cachedVisitorData
        val profiles = getActiveProfiles(false)
        val p = profiles.firstOrNull() ?: builtinProfiles().first()

        val payload = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", p.clientName)
                    put("clientVersion", p.clientVersion)
                    if (p.deviceMake.isNotBlank()) put("deviceMake", p.deviceMake)
                    if (p.deviceModel.isNotBlank()) put("deviceModel", p.deviceModel)
                    if (p.osName.isNotBlank()) put("osName", p.osName)
                    if (p.osVersion.isNotBlank()) put("osVersion", p.osVersion)
                    if (p.androidSdkVersion > 0) put("androidSdkVersion", p.androidSdkVersion)
                    put("hl", "en")
                    put("gl", "US")
                }
            }
        }.toString()

        try {
            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("User-Agent", p.userAgent)
                .header("X-YouTube-Client-Name", p.clientId)
                .header("X-YouTube-Client-Version", p.clientVersion)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val obj = json.parseToJsonElement(body).jsonObject
                    val vd = obj["responseContext"]?.jsonObject?.get("visitorData")?.jsonPrimitive?.contentOrNull
                    if (!vd.isNullOrBlank()) {
                        cachedVisitorData = vd
                    }
                } else {
                    VeloxLog.warn("YouTubeEngine", "visitor_id returned HTTP ${resp.code}", "VISITOR_HTTP")
                }
            }
        } catch (t: Throwable) {
            VeloxLog.warn("YouTubeEngine", "visitor_id fetch failed (proceeding without fresh visitorData)", "VISITOR_ERR", t)
        }
        return cachedVisitorData
    }

    fun deprioritizePreferredClient() {
        val bad = preferredClientName
        if (bad.isNotBlank()) {
            VeloxLog.warn("YouTubeEngine", "Deprioritizing failing client '$bad' after CDN error", "CLIENT_DEPRIO")
            preferredClientName = ""
        }
        verifiedFastClientName = ""
        verifiedFastClientUntilMs = 0L
    }

    /**
     * Ultra-fast 1-byte CDN probe past YouTube's ~1 MiB PO-Token gate.
     * Prevents ExoPlayer from EVER receiving a HTTP 403 / 410 stream URL: if a client like
     * VISIONOS or IOS returns 403 past byte 1.5 MB, extract() silently skips to IOS_PRODUCER!
     */
    private fun probeStreamPlayable(fmt: StreamFormat): Boolean {
        val url = fmt.url
        if (url.isBlank()) return false
        val probeOffset = if (fmt.contentLength > 1_600_000L) 1_500_000L else 0L
        return try {
            val probeClient = httpClient.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", fmt.userAgent.ifBlank { WEB_USER_AGENT })
                .header("Range", "bytes=$probeOffset-$probeOffset")
                .get()
                .build()
            probeClient.newCall(req).execute().use { resp ->
                val ok = resp.code in 200..299
                if (!ok) {
                    VeloxLog.warn("YouTubeEngine", "CDN probe rejected itag=${fmt.itag} with HTTP ${resp.code}", "CDN_PROBE_FAIL")
                }
                ok
            }
        } catch (t: Throwable) {
            // Transient network blip during probe — don't falsely reject if unreachable
            VeloxLog.warn("YouTubeEngine", "CDN probe skipped (network): ${t.message}", "CDN_PROBE_NET")
            true
        }
    }

    /**
     * Verifies and selects a genuinely playable (non-403) bestAudio format from extracted media.
     * Returns null if every audio stream returned by this profile is PO-token / 403 gated.
     */
    private fun verifyPlayableMedia(media: ExtractedMedia): ExtractedMedia? {
        val audioCandidates = buildList {
            media.bestAudio?.let { add(it) }
            media.formats
                .filter { it.hasAudio && !it.hasVideo && it.url != media.bestAudio?.url }
                .sortedByDescending { it.bitrate }
                .forEach { add(it) }
            media.formats
                .filter { it.hasAudio && it.hasVideo && it.url != media.bestAudio?.url }
                .sortedByDescending { it.bitrate }
                .forEach { add(it) }
        }
        if (audioCandidates.isEmpty()) return media
        for (cand in audioCandidates.take(3)) {
            if (probeStreamPlayable(cand)) {
                return if (cand == media.bestAudio) media else media.copy(bestAudio = cand)
            }
        }
        return null
    }

    suspend fun extract(urlOrId: String, forceFresh: Boolean = false): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        val videoId = extractVideoId(urlOrId)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid YouTube link or video ID"))

        if (!forceFresh) {
            getCachedMedia(videoId)?.let { cached ->
                VeloxLog.info("YouTubeEngine", "Instant cache hit for $videoId (0ms)", "EXTRACT_CACHE")
                return@withContext Result.success(cached)
            }
            // Join any already-in-flight extraction (e.g. predictive prefetch!) instead of duplicating HTTP work
            extractInFlight[videoId]?.let { existing ->
                return@withContext existing.await()
            }
        }

        val deferred = CompletableDeferred<Result<ExtractedMedia>>()
        val registered = if (!forceFresh) (extractInFlight.putIfAbsent(videoId, deferred) == null) else false
        if (!forceFresh && !registered) {
            extractInFlight[videoId]?.let { return@withContext it.await() }
        }

        try {
            val result = extractInternal(videoId, forceFresh)
            if (registered) deferred.complete(result)
            result
        } catch (ce: kotlinx.coroutines.CancellationException) {
            // Never poison other callers waiting on the shared in-flight extraction!
            if (registered) {
                extractInFlight.remove(videoId, deferred)
                deferred.cancel(ce)
            }
            throw ce
        } catch (t: Throwable) {
            val fail = Result.failure<ExtractedMedia>(t)
            if (registered) deferred.complete(fail)
            fail
        } finally {
            if (registered) extractInFlight.remove(videoId, deferred)
        }
    }

    private suspend fun extractInternal(videoId: String, forceFresh: Boolean): Result<ExtractedMedia> {
        val visitor = if (cachedVisitorData.isNotBlank() && !forceFresh) {
            cachedVisitorData
        } else {
            fetchVisitorData(forceFresh = forceFresh)
        }
        val initialProfiles = getActiveProfiles(false)
        val nowMs = System.currentTimeMillis()
        var lastError = "Extraction failed"

        for (profile in initialProfiles) {
            val res = tryProfile(videoId, profile, visitor)
            if (res.isSuccess) {
                val rawMedia = res.getOrThrow()
                // Fast-path: if this exact client already passed the 1.5 MiB CDN probe within the last
                // 20 minutes (and caller did not request forceFresh after an error), skip the extra
                // 350-600ms synchronous CDN round-trip so playback starts IMMEDIATELY!
                val skipProbe = !forceFresh &&
                    verifiedFastClientName == profile.clientName &&
                    nowMs < verifiedFastClientUntilMs
                val verified = if (skipProbe) rawMedia else verifyPlayableMedia(rawMedia)
                if (verified != null) {
                    preferredClientName = profile.clientName
                    if (!skipProbe) {
                        verifiedFastClientName = profile.clientName
                        verifiedFastClientUntilMs = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(20)
                    }
                    putCachedMedia(videoId, verified)
                    VeloxLog.info(
                        "YouTubeEngine",
                        "Extracted $videoId via ${profile.clientName} (${if (skipProbe) "fast-path" else "CDN-verified"})",
                        "EXTRACT_OK"
                    )
                    return Result.success(verified)
                }
                lastError = "Client ${profile.clientName} returned HTTP 403 gated stream"
                VeloxLog.warn("YouTubeEngine", "$lastError for $videoId; trying next client", "CDN_403_SKIP")
                continue
            }
            val msg = res.exceptionOrNull()?.message.orEmpty()
            VeloxLog.warn("YouTubeEngine", "Client ${profile.clientName} failed for $videoId: $msg", "CLIENT_FAIL")
            if (msg.contains("DRM", ignoreCase = true)) return res
            lastError = msg
        }

        // Emergency self-healing remote clients.json refresh if all cached profiles failed
        VeloxLog.warn("YouTubeEngine", "All cached profiles failed for $videoId; triggering remote clients.json refresh", "SELF_HEAL")
        val refreshed = getActiveProfiles(forceRefresh = true)
        for (profile in refreshed) {
            if (initialProfiles.any { it.clientName == profile.clientName && it.clientVersion == profile.clientVersion }) {
                continue
            }
            val res = tryProfile(videoId, profile, visitor)
            if (res.isSuccess) {
                val rawMedia = res.getOrThrow()
                val verified = verifyPlayableMedia(rawMedia)
                if (verified != null) {
                    preferredClientName = profile.clientName
                    verifiedFastClientName = profile.clientName
                    verifiedFastClientUntilMs = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(20)
                    putCachedMedia(videoId, verified)
                    VeloxLog.info("YouTubeEngine", "Self-healed & verified $videoId via ${profile.clientName}", "HEAL_OK")
                    return Result.success(verified)
                }
                lastError = "Refreshed client ${profile.clientName} returned HTTP 403 gated stream"
                continue
            }
            lastError = res.exceptionOrNull()?.message ?: lastError
            VeloxLog.warn("YouTubeEngine", "Refreshed client ${profile.clientName} failed for $videoId: $lastError", "HEAL_FAIL")
        }

        VeloxLog.error("YouTubeEngine", "Extraction exhausted all profiles for $videoId: $lastError", "EXTRACT_FAIL")
        return Result.failure(RuntimeException(lastError))
    }

    suspend fun refreshStreamFormat(
        videoId: String,
        targetItag: Int,
        expectedSize: Long,
        wantVideo: Boolean,
        wantAudio: Boolean,
        attemptIndex: Int
    ): Result<StreamFormat> = withContext(Dispatchers.IO) {
        val visitor = fetchVisitorData(forceFresh = true)
        val order = getActiveProfiles(forceRefresh = attemptIndex >= 2).toMutableList()
        if (order.size >= 2 && attemptIndex % 2 == 1) {
            val first = order[0]
            order[0] = order[1]
            order[1] = first
        }
        var lastErr = "No matching stream found"
        for (profile in order) {
            val res = tryProfile(videoId, profile, visitor)
            val media = res.getOrNull()
            if (media == null) {
                lastErr = res.exceptionOrNull()?.message ?: lastErr
                continue
            }
            val exact = media.formats.firstOrNull { f ->
                f.itag == targetItag && (expectedSize <= 0L || f.contentLength <= 0L || f.contentLength == expectedSize)
            } ?: media.formats.firstOrNull { f ->
                expectedSize > 0L && f.contentLength == expectedSize &&
                    f.hasVideo == wantVideo && f.hasAudio == wantAudio
            }
            if (exact != null) {
                preferredClientName = profile.clientName
                return@withContext Result.success(exact)
            }
        }
        Result.failure(RuntimeException(lastErr))
    }

    private fun tryProfile(
        videoId: String,
        p: YouTubeClientProfile,
        visitorData: String
    ): Result<ExtractedMedia> = runCatching {
        val payload = buildJsonObject {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", p.clientName)
                    put("clientVersion", p.clientVersion)
                    put("userAgent", p.userAgent)
                    put("hl", "en")
                    put("gl", "US")
                    if (visitorData.isNotBlank()) put("visitorData", visitorData)
                    if (p.deviceMake.isNotBlank()) put("deviceMake", p.deviceMake)
                    if (p.deviceModel.isNotBlank()) put("deviceModel", p.deviceModel)
                    if (p.osName.isNotBlank()) put("osName", p.osName)
                    if (p.osVersion.isNotBlank()) put("osVersion", p.osVersion)
                    if (p.androidSdkVersion > 0) put("androidSdkVersion", p.androidSdkVersion)
                }
            }
        }.toString()

        val reqBuilder = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", p.userAgent)
            .header("X-YouTube-Client-Name", p.clientId)
            .header("X-YouTube-Client-Version", p.clientVersion)
        if (visitorData.isNotBlank()) {
            reqBuilder.header("X-Goog-Visitor-Id", visitorData)
        }

        val body = httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) error("InnerTube ${p.clientName} HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }

        parsePlayerResponse(body, videoId, p.userAgent)
    }

    private fun parsePlayerResponse(
        body: String,
        videoId: String,
        streamUa: String
    ): ExtractedMedia {
        val root = json.parseToJsonElement(body).jsonObject
        val playability = root["playabilityStatus"]?.jsonObject
        val status = playability?.get("status")?.jsonPrimitive?.contentOrNull.orEmpty()
        if (status.isNotBlank() && status != "OK") {
            val reason = playability?.get("reason")?.jsonPrimitive?.contentOrNull ?: status
            error("YouTube unavailable: $reason")
        }

        val vd = root["videoDetails"]?.jsonObject
        val title = vd?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Video $videoId" }
        val author = vd?.get("author")?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "YouTube" }
        val durSec = vd?.get("lengthSeconds")?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        val shortDesc = vd?.get("shortDescription")?.jsonPrimitive?.contentOrNull.orEmpty()
        val chapters = VideoChaptersAndSponsor.parseDescriptionChapters(shortDesc, durSec)
        val thumb = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        val sd = root["streamingData"]?.jsonObject ?: error("No streamingData in response")
        val formats = mutableListOf<StreamFormat>()
        var foundDrmOnly = false

        fun ingest(key: String) {
            val arr = sd[key] as? JsonArray ?: return
            for (el in arr) {
                val item = el as? JsonObject ?: continue
                if (item.containsKey("drmFamilies") ||
                    item["isDrm"]?.jsonPrimitive?.contentOrNull == "true"
                ) {
                    foundDrmOnly = true
                    continue
                }
                val directUrl = item["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (directUrl.isBlank()) continue

                val mime = item["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val parsed = parseMime(mime)
                formats.add(
                    StreamFormat(
                        itag = item["itag"]?.jsonPrimitive?.intOrNull ?: 0,
                        url = directUrl,
                        mimeType = mime,
                        container = parsed.container,
                        videoCodec = parsed.vcodec,
                        audioCodec = parsed.acodec,
                        width = item["width"]?.jsonPrimitive?.intOrNull ?: 0,
                        height = item["height"]?.jsonPrimitive?.intOrNull ?: 0,
                        fps = item["fps"]?.jsonPrimitive?.intOrNull ?: 0,
                        bitrate = item["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L,
                        contentLength = item["contentLength"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                        hasVideo = parsed.hasVideo,
                        hasAudio = parsed.hasAudio,
                        userAgent = streamUa
                    )
                )
            }
        }

        ingest("adaptiveFormats")
        ingest("formats")

        if (formats.isEmpty()) {
            if (foundDrmOnly) error("DRM-protected stream cannot be downloaded")
            error("No usable non-DRM streams returned")
        }

        val options = buildQualityOptions(formats)
        val bestAudio = options.firstOrNull { it.isAudioOnly }?.audioFormat
            ?: formats.filter { it.hasAudio }.maxByOrNull { it.bitrate }

        return ExtractedMedia(
            videoId = videoId,
            title = title,
            author = author,
            durationSeconds = durSec,
            thumbnailUrl = thumb,
            sourceUrl = "https://www.youtube.com/watch?v=$videoId",
            formats = formats,
            qualityOptions = options,
            bestAudio = bestAudio,
            chapters = chapters
        )
    }

    private data class ParsedMime(
        val container: String,
        val vcodec: String,
        val acodec: String,
        val hasVideo: Boolean,
        val hasAudio: Boolean
    )

    private fun parseMime(mimeFull: String): ParsedMime {
        val low = mimeFull.lowercase()
        val base = low.substringBefore(";")
        val isVideo = base.startsWith("video/")
        val isAudio = base.startsWith("audio/")
        var container = base.substringAfter("/", "mp4")
        if (container == "mp4" && isAudio) container = "m4a"

        var vcodec = ""
        var acodec = ""
        var hasV = isVideo
        var hasA = isAudio
        val codecsMatch = Regex("""codecs="([^"]+)"""").find(low)
        val codecsStr = codecsMatch?.groupValues?.getOrNull(1).orEmpty()
        if (codecsStr.isNotBlank()) {
            val parts = codecsStr.split(",").map { it.trim() }
            if (parts.size >= 2) {
                vcodec = parts[0]
                acodec = parts[1]
                hasV = true
                hasA = true
            } else if (isVideo) {
                vcodec = parts[0]
                hasV = true
            } else if (isAudio) {
                acodec = parts[0]
                hasA = true
            }
        }
        return ParsedMime(container, vcodec, acodec, hasV, hasA)
    }

    suspend fun checkLatestRelease(currentVersion: String): Result<UpdateInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(GITHUB_RELEASES_API)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "VELOX-Android/$currentVersion")
                    .build()
                val body = httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    resp.body?.string().orEmpty()
                }
                val root = json.parseToJsonElement(body).jsonObject
                val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty().removePrefix("v")
                val htmlUrl = root["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                var apkUrl = ""
                var shaUrl = ""
                val assets = root["assets"] as? JsonArray
                if (assets != null) {
                    for (a in assets) {
                        val ao = a as? JsonObject ?: continue
                        val name = ao["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val dl = ao["browser_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = dl
                        } else if (name.equals("SHA256SUMS-android.txt", ignoreCase = true)) {
                            shaUrl = dl
                        }
                    }
                }
                UpdateInfo(
                    currentVersion = currentVersion,
                    latestVersion = tag.ifBlank { currentVersion },
                    updateAvailable = isNewerVersion(tag, currentVersion),
                    apkDownloadUrl = apkUrl,
                    releaseUrl = htmlUrl,
                    apkSha256Url = shaUrl
                )
            }
        }

    private fun isNewerVersion(latest: String, current: String): Boolean {
        val l = latest.split(".").mapNotNull { it.toIntOrNull() }
        val c = current.split(".").mapNotNull { it.toIntOrNull() }
        for (i in 0 until 3) {
            val lv = l.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (lv != cv) return lv > cv
        }
        return false
    }
}
