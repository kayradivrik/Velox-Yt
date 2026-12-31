package com.velox.studio.core

import com.velox.studio.data.ExtractedMedia
import com.velox.studio.data.QualityOption
import com.velox.studio.data.StreamFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.math.PI

/**
 * Pure-Kotlin Multi-Platform Universal Web Media Extractor (Zero yt-dlp / Zero Subprocesses).
 *
 * YouTube / YouTube Music remains the primary engine for all music search, Discover, and Radio.
 * This extractor handles pasted or shared URLs from:
 * - YouTube / YouTube Music (delegates directly to [YouTubeEngine])
 * - SoundCloud (public track hydration + dynamic client_id progressive MP3 / HLS)
 * - Bandcamp (public `data-tralbum` MP3 stream + artwork)
 * - X / Twitter (public fxtwitter + official Twitter syndication multi-bitrate MP4)
 * - Reddit (public `.json` adaptive DASH video + audio muxed via native MediaMuxer)
 * - TikTok (public rehydration JSON + clean fallback)
 * - Direct Media Files (`.mp4`, `.m4a`, `.mp3`, `.webm`, `.ogg`, `.wav`, `.flac`)
 * - HLS Streams (`.m3u8` master variant selection + VOD segment download)
 * - Generic Open Web Pages (`og:video`, `twitter:player:stream`, `<video>`, `<source>`)
 */
class UniversalMediaExtractor(
    private val httpClient: OkHttpClient,
    private val youtubeEngine: YouTubeEngine
) {
    enum class Platform(val label: String, val idPrefix: String) {
        YOUTUBE("YouTube", "yt"),
        SOUNDCLOUD("SoundCloud", "sc"),
        BANDCAMP("Bandcamp", "bc"),
        TWITTER_X("X / Twitter", "tw"),
        REDDIT("Reddit", "rd"),
        TIKTOK("TikTok", "tt"),
        DIRECT_HLS("HLS Stream", "hls"),
        DIRECT_MEDIA("Direct Media", "dir"),
        GENERIC_WEB("Web Video", "web")
    }

    data class HlsVariant(
        val url: String,
        val bandwidth: Long,
        val width: Int,
        val height: Int
    )

    data class ParsedHls(
        val isMaster: Boolean,
        val variants: List<HlsVariant> = emptyList(),
        val segments: List<String> = emptyList()
    )

    @Volatile
    private var cachedSoundCloudClientId: String = ""

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val REDDIT_UA = "android:com.velox.studio:v4.0 (by /u/velox_open_client)"
        private const val MAX_HTML_BYTES = 600 * 1024

        private val DIRECT_MEDIA_EXTS = setOf("mp4", "m4a", "mp3", "webm", "ogg", "opus", "wav", "flac", "aac", "mov", "mkv")
        private val AUDIO_EXTS = setOf("m4a", "mp3", "ogg", "opus", "wav", "flac", "aac")

        fun detectPlatform(rawInput: String): Platform {
            val trimmed = rawInput.trim()
            if (YouTubeEngine.extractVideoId(trimmed) != null) return Platform.YOUTUBE
            val host = runCatching { URI(trimmed).host?.lowercase().orEmpty() }.getOrDefault("")
            val pathLower = runCatching { URI(trimmed).path?.lowercase().orEmpty() }.getOrDefault(trimmed.lowercase())

            return when {
                host.endsWith("youtube.com") || host.endsWith("youtu.be") || host == "music.youtube.com" ->
                    Platform.YOUTUBE
                host.endsWith("soundcloud.com") ->
                    Platform.SOUNDCLOUD
                host.endsWith("bandcamp.com") ->
                    Platform.BANDCAMP
                host.endsWith("x.com") || host.endsWith("twitter.com") ||
                    host.endsWith("vxtwitter.com") || host.endsWith("fxtwitter.com") || host.endsWith("fixupx.com") ->
                    Platform.TWITTER_X
                host.endsWith("reddit.com") || host == "redd.it" || host == "v.redd.it" ->
                    Platform.REDDIT
                host.endsWith("tiktok.com") ->
                    Platform.TIKTOK
                pathLower.endsWith(".m3u8") || trimmed.lowercase().contains(".m3u8?") ->
                    Platform.DIRECT_HLS
                DIRECT_MEDIA_EXTS.any { ext -> pathLower.endsWith(".$ext") } ->
                    Platform.DIRECT_MEDIA
                else -> Platform.GENERIC_WEB
            }
        }

        /**
         * Stable non-11-char ID (13+ chars) so external URLs NEVER accidentally hit
         * YouTube's 11-char `/next` Radio endpoint or pollute Music Discover!
         */
        fun stableId(prefix: String, source: String): String {
            val md = MessageDigest.getInstance("SHA-256").digest(source.toByteArray(Charsets.UTF_8))
            val hex = md.take(5).joinToString("") { "%02x".format(it) }
            return "${prefix}_$hex"
        }

        fun resolveRelativeUrl(baseUrl: String, relativeOrAbsolute: String): String {
            val clean = relativeOrAbsolute.trim()
            if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) return clean
            if (clean.startsWith("//")) return "https:$clean"
            return baseUrl.toHttpUrlOrNull()?.resolve(clean)?.toString() ?: clean
        }

        fun htmlUnescape(raw: String): String {
            return raw
                .replace("&quot;", "\"")
                .replace("&#34;", "\"")
                .replace("&apos;", "'")
                .replace("&#39;", "'")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
        }

        fun parseHlsPlaylist(m3u8Text: String, baseUrl: String): ParsedHls {
            val lines = m3u8Text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.any { it.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) }) {
                val variants = mutableListOf<HlsVariant>()
                var i = 0
                while (i < lines.size) {
                    val line = lines[i]
                    if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                        val bw = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                        val resMatch = Regex("""RESOLUTION=(\d+)x(\d+)""").find(line)
                        val w = resMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        val h = resMatch?.groupValues?.get(2)?.toIntOrNull() ?: 0
                        // Next non-comment line is the variant URL
                        var j = i + 1
                        while (j < lines.size && lines[j].startsWith("#")) j++
                        if (j < lines.size) {
                            variants.add(HlsVariant(resolveRelativeUrl(baseUrl, lines[j]), bw, w, h))
                        }
                        i = j + 1
                    } else {
                        i++
                    }
                }
                return ParsedHls(
                    isMaster = true,
                    variants = variants.sortedWith(compareByDescending<HlsVariant> { it.height }.thenByDescending { it.bandwidth })
                )
            }

            val initSegments = lines
                .filter { it.startsWith("#EXT-X-MAP:", ignoreCase = true) }
                .mapNotNull { line ->
                    Regex("""URI="([^"]+)"""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)
                        ?.takeIf { it.isNotBlank() }
                        ?.let { resolveRelativeUrl(baseUrl, it) }
                }
            val mediaSegments = lines
                .filterNot { it.startsWith("#") }
                .map { resolveRelativeUrl(baseUrl, it) }
            return ParsedHls(isMaster = false, segments = initSegments + mediaSegments)
        }

        /** Pure parser for Bandcamp HTML (`data-tralbum` JSON + `og:image`). */
        fun parseBandcampTralbumHtml(html: String, sourceUrl: String): ExtractedMedia? {
            val attrMatch = Regex("""data-tralbum=["']([^"']+)["']""").find(html) ?: return null
            val rawJson = htmlUnescape(attrMatch.groupValues[1])
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
            val artist = root["artist"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "Bandcamp" }
            val trackInfo = root["trackinfo"]?.jsonArray ?: return null
            val firstPlayable = trackInfo.firstOrNull { el ->
                val f = el.jsonObject["file"] as? JsonObject
                f?.get("mp3-128")?.jsonPrimitive?.contentOrNull?.isNotBlank() == true
            }?.jsonObject ?: return null

            val title = firstPlayable["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "Bandcamp Track" }
            val durationSec = firstPlayable["duration"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: 0L
            val mp3Url = (firstPlayable["file"] as? JsonObject)
                ?.get("mp3-128")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (mp3Url.isBlank()) return null

            val thumb = extractMetaTag(html, "og:image").orEmpty()
            val resolvedMp3 = resolveRelativeUrl(sourceUrl, mp3Url)
            val estBytes = if (durationSec > 0L) durationSec * 16_000L else 0L

            val fmt = StreamFormat(
                itag = 9101,
                url = resolvedMp3,
                mimeType = "audio/mpeg",
                container = "mp3",
                videoCodec = "",
                audioCodec = "mp3",
                width = 0,
                height = 0,
                fps = 0,
                bitrate = 128_000L,
                contentLength = estBytes,
                hasVideo = false,
                hasAudio = true,
                userAgent = BROWSER_UA,
                referer = sourceUrl
            )
            val opt = QualityOption(
                label = "Audio (MP3)",
                badge = "BANDCAMP · 128k",
                container = "mp3",
                videoCodec = "",
                audioCodec = "mp3",
                height = 0,
                fps = 0,
                estimatedBytes = estBytes,
                videoFormat = null,
                audioFormat = fmt,
                needsMuxing = false
            )
            return ExtractedMedia(
                videoId = stableId(Platform.BANDCAMP.idPrefix, sourceUrl),
                title = title,
                author = artist,
                durationSeconds = durationSec,
                thumbnailUrl = thumb,
                sourceUrl = sourceUrl,
                formats = listOf(fmt),
                qualityOptions = listOf(opt),
                bestAudio = fmt
            )
        }

        /** Pure parser for fxtwitter / vxtwitter JSON response. */
        fun parseTwitterFxJson(jsonText: String, sourceUrl: String): ExtractedMedia? {
            val root = runCatching { json.parseToJsonElement(jsonText).jsonObject }.getOrNull() ?: return null
            val tweet = root["tweet"]?.jsonObject ?: return null
            val author = tweet["author"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                ?: tweet["author"]?.jsonObject?.get("screen_name")?.jsonPrimitive?.contentOrNull
                ?: "X"
            val text = tweet["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                .replace(Regex("""https?://t\.co/\S+"""), "").trim()
                .ifBlank { "X Video" }
                .take(110)

            val videos = tweet["media"]?.jsonObject?.get("videos")?.jsonArray ?: return null
            val firstVideo = videos.firstOrNull()?.jsonObject ?: return null
            val thumb = firstVideo["thumbnail_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val durationSec = firstVideo["duration"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: 0L
            val fallbackW = firstVideo["width"]?.jsonPrimitive?.intOrNull ?: 1280
            val fallbackH = firstVideo["height"]?.jsonPrimitive?.intOrNull ?: 720

            val parsedFormats = mutableListOf<StreamFormat>()
            val variants = firstVideo["variants"] as? JsonArray
            if (variants != null) {
                var tag = 9200
                for (v in variants) {
                    val obj = v.jsonObject
                    val ct = obj["content_type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val vUrl = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (!ct.contains("mp4", true) || vUrl.isBlank()) continue
                    val br = obj["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L
                    val resMatch = Regex("""/(\d+)x(\d+)/""").find(vUrl)
                    val w = resMatch?.groupValues?.get(1)?.toIntOrNull() ?: fallbackW
                    val h = resMatch?.groupValues?.get(2)?.toIntOrNull() ?: fallbackH
                    parsedFormats.add(
                        StreamFormat(
                            itag = tag++,
                            url = vUrl,
                            mimeType = "video/mp4",
                            container = "mp4",
                            videoCodec = "h264",
                            audioCodec = "aac",
                            width = w,
                            height = h,
                            fps = 30,
                            bitrate = br,
                            contentLength = if (durationSec > 0 && br > 0) (durationSec * br) / 8L else 0L,
                            hasVideo = true,
                            hasAudio = true,
                            userAgent = BROWSER_UA
                        )
                    )
                }
            }

            if (parsedFormats.isEmpty()) {
                val directUrl = firstVideo["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (directUrl.isNotBlank()) {
                    parsedFormats.add(
                        StreamFormat(
                            itag = 9200,
                            url = directUrl,
                            mimeType = "video/mp4",
                            container = "mp4",
                            videoCodec = "h264",
                            audioCodec = "aac",
                            width = fallbackW,
                            height = fallbackH,
                            fps = 30,
                            bitrate = 0L,
                            contentLength = 0L,
                            hasVideo = true,
                            hasAudio = true,
                            userAgent = BROWSER_UA
                        )
                    )
                }
            }
            if (parsedFormats.isEmpty()) return null

            val sorted = parsedFormats
                .sortedWith(compareByDescending<StreamFormat> { it.height }.thenByDescending { it.bitrate })
                .distinctBy { "${it.height}_${it.bitrate}" }

            val options = sorted.map { f ->
                QualityOption(
                    label = if (f.height > 0) "${f.height}p MP4" else "MP4 Video",
                    badge = "X · MP4",
                    container = "mp4",
                    videoCodec = "h264",
                    audioCodec = "aac",
                    height = f.height,
                    fps = 30,
                    estimatedBytes = f.contentLength,
                    videoFormat = f,
                    audioFormat = null,
                    needsMuxing = false
                )
            }

            return ExtractedMedia(
                videoId = stableId(Platform.TWITTER_X.idPrefix, sourceUrl),
                title = text,
                author = author,
                durationSeconds = durationSec,
                thumbnailUrl = thumb,
                sourceUrl = sourceUrl,
                formats = sorted,
                qualityOptions = options,
                bestAudio = null
            )
        }

        /** Pure parser for Reddit post `.json` response. */
        fun parseRedditJson(jsonText: String, sourceUrl: String, resolvedAudioUrl: String? = null): ExtractedMedia? {
            val rootEl = runCatching { json.parseToJsonElement(jsonText) }.getOrNull() ?: return null
            val listing = when (rootEl) {
                is JsonArray -> rootEl.firstOrNull()?.jsonObject
                is JsonObject -> rootEl
                else -> null
            } ?: return null

            val post = listing["data"]?.jsonObject
                ?.get("children")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("data")?.jsonObject ?: return null

            val title = post["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "Reddit Video" }
            val sub = post["subreddit_name_prefixed"]?.jsonPrimitive?.contentOrNull
                ?: post["author"]?.jsonPrimitive?.contentOrNull
                ?: "Reddit"
            val thumb = post["preview"]?.jsonObject
                ?.get("images")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("source")?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                ?.let { htmlUnescape(it) }
                ?: post["thumbnail"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") }.orEmpty()

            val redditVid = post["secure_media"]?.jsonObject?.get("reddit_video")?.jsonObject
                ?: post["media"]?.jsonObject?.get("reddit_video")?.jsonObject
                ?: post["crosspost_parent_list"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("secure_media")?.jsonObject?.get("reddit_video")?.jsonObject
                ?: return null

            val fallbackUrl = redditVid["fallback_url"]?.jsonPrimitive?.contentOrNull?.let { htmlUnescape(it) }.orEmpty()
            val hlsUrl = redditVid["hls_url"]?.jsonPrimitive?.contentOrNull?.let { htmlUnescape(it) }.orEmpty()
            if (fallbackUrl.isBlank() && hlsUrl.isBlank()) return null

            val width = redditVid["width"]?.jsonPrimitive?.intOrNull ?: 1280
            val height = redditVid["height"]?.jsonPrimitive?.intOrNull ?: 720
            val durationSec = redditVid["duration"]?.jsonPrimitive?.longOrNull ?: 0L
            val bitrateKbps = redditVid["bitrate_kbps"]?.jsonPrimitive?.longOrNull ?: 1500L

            val formats = mutableListOf<StreamFormat>()
            val options = mutableListOf<QualityOption>()

            if (fallbackUrl.isNotBlank()) {
                val hasSeparateAudio = !resolvedAudioUrl.isNullOrBlank()
                val vFmt = StreamFormat(
                    itag = 9301,
                    url = fallbackUrl,
                    mimeType = "video/mp4",
                    container = "mp4",
                    videoCodec = "h264",
                    audioCodec = "",
                    width = width,
                    height = height,
                    fps = 30,
                    bitrate = bitrateKbps * 1000L,
                    contentLength = if (durationSec > 0) (durationSec * bitrateKbps * 1000L) / 8L else 0L,
                    hasVideo = true,
                    hasAudio = !hasSeparateAudio,
                    userAgent = BROWSER_UA
                )
                formats.add(vFmt)

                val aFmt = if (hasSeparateAudio) {
                    StreamFormat(
                        itag = 9302,
                        url = resolvedAudioUrl!!,
                        mimeType = "audio/mp4",
                        container = "m4a",
                        videoCodec = "",
                        audioCodec = "aac",
                        width = 0,
                        height = 0,
                        fps = 0,
                        bitrate = 128_000L,
                        contentLength = if (durationSec > 0) durationSec * 16_000L else 0L,
                        hasVideo = false,
                        hasAudio = true,
                        userAgent = BROWSER_UA
                    ).also { formats.add(it) }
                } else null

                options.add(
                    QualityOption(
                        label = if (height > 0) "${height}p MP4" else "Reddit MP4",
                        badge = if (hasSeparateAudio) "REDDIT · HD+AUDIO" else "REDDIT · MP4",
                        container = "mp4",
                        videoCodec = "h264",
                        audioCodec = if (hasSeparateAudio) "aac" else "",
                        height = height,
                        fps = 30,
                        estimatedBytes = vFmt.contentLength + (aFmt?.contentLength ?: 0L),
                        videoFormat = vFmt,
                        audioFormat = aFmt,
                        needsMuxing = hasSeparateAudio
                    )
                )
                if (aFmt != null) {
                    options.add(
                        QualityOption(
                            label = "Audio (M4A)",
                            badge = "REDDIT · AAC",
                            container = "m4a",
                            videoCodec = "",
                            audioCodec = "aac",
                            height = 0,
                            fps = 0,
                            estimatedBytes = aFmt.contentLength,
                            videoFormat = null,
                            audioFormat = aFmt,
                            needsMuxing = false
                        )
                    )
                }
            } else if (hlsUrl.isNotBlank()) {
                val hlsFmt = StreamFormat(
                    itag = 9303,
                    url = hlsUrl,
                    mimeType = "application/x-mpegURL",
                    container = "mp4",
                    videoCodec = "h264",
                    audioCodec = "aac",
                    width = width,
                    height = height,
                    fps = 30,
                    bitrate = bitrateKbps * 1000L,
                    contentLength = 0L,
                    hasVideo = true,
                    hasAudio = true,
                    userAgent = BROWSER_UA,
                    isHls = true
                )
                formats.add(hlsFmt)
                options.add(
                    QualityOption(
                        label = "${height.takeIf { it > 0 } ?: 720}p HLS",
                        badge = "REDDIT · HLS",
                        container = "mp4",
                        videoCodec = "h264",
                        audioCodec = "aac",
                        height = height,
                        fps = 30,
                        estimatedBytes = 0L,
                        videoFormat = hlsFmt,
                        audioFormat = null,
                        needsMuxing = false
                    )
                )
            }

            return ExtractedMedia(
                videoId = stableId(Platform.REDDIT.idPrefix, sourceUrl),
                title = title,
                author = sub,
                durationSeconds = durationSec,
                thumbnailUrl = thumb,
                sourceUrl = sourceUrl,
                formats = formats,
                qualityOptions = options,
                bestAudio = formats.firstOrNull { !it.hasVideo && it.hasAudio }
            )
        }

        /** Pure parser for Generic Open Web pages (`og:video`, `twitter:player:stream`, `<video>`, `<source>`). */
        fun parseGenericWebHtml(html: String, sourceUrl: String): ExtractedMedia? {
            val candidates = linkedSetOf<String>()

            listOf("og:video:secure_url", "og:video:url", "og:video", "twitter:player:stream").forEach { tag ->
                extractMetaTag(html, tag)?.let { candidates.add(resolveRelativeUrl(sourceUrl, it)) }
            }
            Regex("""<(?:video|source|audio)[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .findAll(html).forEach { m ->
                    candidates.add(resolveRelativeUrl(sourceUrl, htmlUnescape(m.groupValues[1])))
                }
            Regex("""https?://[^\s"'<>\\]+?\.(?:mp4|m3u8|m4a|mp3|webm)(?:\?[^\s"'<>\\]*)?""", RegexOption.IGNORE_CASE)
                .findAll(html).take(8).forEach { m ->
                    candidates.add(htmlUnescape(m.value))
                }

            val mediaUrls = candidates.filter { url ->
                val low = url.lowercase()
                low.startsWith("http") && !low.contains("youtube.com/embed") &&
                    (low.contains(".mp4") || low.contains(".m3u8") || low.contains(".m4a") ||
                        low.contains(".mp3") || low.contains(".webm") || low.contains("video"))
            }.take(5)

            if (mediaUrls.isEmpty()) return null

            val title = extractMetaTag(html, "og:title")
                ?: Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)?.let { htmlUnescape(it).trim() }
                ?: runCatching { URI(sourceUrl).host }.getOrNull().orEmpty().ifBlank { "Web Media" }
            val thumb = extractMetaTag(html, "og:image")?.let { resolveRelativeUrl(sourceUrl, it) }.orEmpty()
            val host = runCatching { URI(sourceUrl).host?.removePrefix("www.") }.getOrNull().orEmpty().ifBlank { "Web" }

            val formats = mutableListOf<StreamFormat>()
            val options = mutableListOf<QualityOption>()
            mediaUrls.forEachIndexed { idx, mediaUrl ->
                val low = mediaUrl.lowercase()
                val isHls = low.contains(".m3u8")
                val ext = when {
                    isHls -> "mp4"
                    low.contains(".m4a") -> "m4a"
                    low.contains(".mp3") -> "mp3"
                    low.contains(".webm") -> "webm"
                    else -> "mp4"
                }
                val isAudio = ext in AUDIO_EXTS
                val fmt = StreamFormat(
                    itag = 9500 + idx,
                    url = mediaUrl,
                    mimeType = when {
                        isHls -> "application/x-mpegURL"
                        ext == "mp3" -> "audio/mpeg"
                        ext == "m4a" -> "audio/mp4"
                        ext == "webm" -> "video/webm"
                        else -> "video/mp4"
                    },
                    container = ext,
                    videoCodec = if (isAudio) "" else if (ext == "webm") "vp9" else "h264",
                    audioCodec = if (ext == "mp3") "mp3" else "aac",
                    width = if (isAudio) 0 else 1280,
                    height = if (isAudio) 0 else 720,
                    fps = if (isAudio) 0 else 30,
                    bitrate = 0L,
                    contentLength = 0L,
                    hasVideo = !isAudio,
                    hasAudio = true,
                    userAgent = BROWSER_UA,
                    referer = sourceUrl,
                    isHls = isHls
                )
                formats.add(fmt)
                options.add(
                    QualityOption(
                        label = when {
                            isHls -> "HLS Stream #${idx + 1}"
                            isAudio -> "Audio (${ext.uppercase()})"
                            else -> "Web Video (${ext.uppercase()})"
                        },
                        badge = if (isHls) "WEB · HLS" else "WEB · ${ext.uppercase()}",
                        container = ext,
                        videoCodec = fmt.videoCodec,
                        audioCodec = fmt.audioCodec,
                        height = fmt.height,
                        fps = fmt.fps,
                        estimatedBytes = 0L,
                        videoFormat = if (isAudio) null else fmt,
                        audioFormat = if (isAudio) fmt else null,
                        needsMuxing = false
                    )
                )
            }

            return ExtractedMedia(
                videoId = stableId(Platform.GENERIC_WEB.idPrefix, sourceUrl),
                title = title.take(120),
                author = host,
                durationSeconds = 0L,
                thumbnailUrl = thumb,
                sourceUrl = sourceUrl,
                formats = formats,
                qualityOptions = options,
                bestAudio = formats.firstOrNull { !it.hasVideo && it.hasAudio }
            )
        }

        private fun extractMetaTag(html: String, propertyOrName: String): String? {
            val escaped = Regex.escape(propertyOrName)
            val p1 = Regex(
                """<meta[^>]+(?:property|name)=["']$escaped["'][^>]+content=["']([^"']+)["']""",
                RegexOption.IGNORE_CASE
            )
            val p2 = Regex(
                """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']$escaped["']""",
                RegexOption.IGNORE_CASE
            )
            val raw = p1.find(html)?.groupValues?.get(1) ?: p2.find(html)?.groupValues?.get(1) ?: return null
            return htmlUnescape(raw).trim().takeIf { it.isNotBlank() }
        }
    }

    /**
     * Master entry point: routes YouTube URLs directly to [YouTubeEngine] and resolves all
     * other supported platforms (SoundCloud, Bandcamp, X, Reddit, TikTok, Direct MP4/M4A/HLS, Web).
     */
    suspend fun extractAny(urlOrId: String, forceFresh: Boolean = false): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        val cleaned = YouTubeEngine.extractFirstUrl(urlOrId) ?: urlOrId.trim()
        when (detectPlatform(cleaned)) {
            Platform.YOUTUBE -> youtubeEngine.extract(cleaned, forceFresh = forceFresh)
            Platform.SOUNDCLOUD -> runCatching { extractSoundCloud(cleaned) }
            Platform.BANDCAMP -> runCatching { extractBandcamp(cleaned) }
            Platform.TWITTER_X -> runCatching { extractTwitterX(cleaned) }
            Platform.REDDIT -> runCatching { extractReddit(cleaned) }
            Platform.TIKTOK -> runCatching { extractTikTok(cleaned) }
            Platform.DIRECT_HLS -> runCatching { extractDirectHls(cleaned) }
            Platform.DIRECT_MEDIA -> runCatching { extractDirectMedia(cleaned) }
            Platform.GENERIC_WEB -> runCatching { extractGenericOrDirect(cleaned) }
        }
    }

    private fun extractSoundCloud(url: String): ExtractedMedia {
        val (finalUrl, html) = fetchTextWithFinalUrl(url, BROWSER_UA)
        // Extract __sc_hydration JSON array embedded in public SoundCloud pages
        val hydMatch = Regex("""window\.__sc_hydration\s*=\s*(\[.*?\]);</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html) ?: error("SoundCloud track data not found (may be private or geo-restricted)")
        val hydArray = json.parseToJsonElement(hydMatch.groupValues[1]).jsonArray
        val soundObj = hydArray.firstOrNull {
            it.jsonObject["hydratable"]?.jsonPrimitive?.contentOrNull == "sound"
        }?.jsonObject?.get("data")?.jsonObject
            ?: error("Could not locate SoundCloud track metadata")

        val title = soundObj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "SoundCloud Track" }
        val artist = soundObj["user"]?.jsonObject?.get("username")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .ifBlank { "SoundCloud" }
        val durationSec = (soundObj["duration"]?.jsonPrimitive?.longOrNull ?: 0L) / 1000L
        val thumb = soundObj["artwork_url"]?.jsonPrimitive?.contentOrNull
            ?.replace("-large.", "-t500x500.")
            ?: soundObj["user"]?.jsonObject?.get("avatar_url")?.jsonPrimitive?.contentOrNull.orEmpty()

        val transcodings = soundObj["media"]?.jsonObject?.get("transcodings")?.jsonArray
            ?: error("No playable SoundCloud audio streams found")

        // Prefer progressive MP3 over HLS; fall back to HLS if progressive unavailable
        val picked = transcodings.firstOrNull { el ->
            val obj = el.jsonObject
            val proto = obj["format"]?.jsonObject?.get("protocol")?.jsonPrimitive?.contentOrNull
            val preset = obj["preset"]?.jsonPrimitive?.contentOrNull.orEmpty()
            proto == "progressive" && preset.contains("mp3", true)
        } ?: transcodings.firstOrNull { el ->
            el.jsonObject["format"]?.jsonObject?.get("protocol")?.jsonPrimitive?.contentOrNull == "progressive"
        } ?: transcodings.firstOrNull()
            ?: error("SoundCloud track has no public stream")

        val transcodeUrl = picked.jsonObject["url"]?.jsonPrimitive?.contentOrNull
            ?: error("Missing SoundCloud stream locator")
        val isHls = picked.jsonObject["format"]?.jsonObject?.get("protocol")?.jsonPrimitive?.contentOrNull == "hls"
        val clientId = resolveSoundCloudClientId(html)

        val sep = if (transcodeUrl.contains("?")) "&" else "?"
        val resolveResp = try {
            fetchText("$transcodeUrl${sep}client_id=$clientId", BROWSER_UA)
        } catch (t: Throwable) {
            // Auto-invalidate rotated SoundCloud client_id on 401/403 and retry once!
            val msg = t.message.orEmpty()
            if (msg.contains("401") || msg.contains("403")) {
                cachedSoundCloudClientId = ""
                val freshId = resolveSoundCloudClientId(html)
                fetchText("$transcodeUrl${sep}client_id=$freshId", BROWSER_UA)
            } else {
                throw t
            }
        }
        val mediaUrl = json.parseToJsonElement(resolveResp).jsonObject["url"]?.jsonPrimitive?.contentOrNull
            ?: error("SoundCloud CDN did not return stream URL")

        val estBytes = if (durationSec > 0L) durationSec * 16_000L else 0L
        val ext = if (isHls) "aac" else "mp3"
        val fmt = StreamFormat(
            itag = 9001,
            url = mediaUrl,
            mimeType = if (isHls) "application/x-mpegURL" else "audio/mpeg",
            container = ext,
            videoCodec = "",
            audioCodec = if (isHls) "aac" else "mp3",
            width = 0,
            height = 0,
            fps = 0,
            bitrate = 128_000L,
            contentLength = estBytes,
            hasVideo = false,
            hasAudio = true,
            userAgent = BROWSER_UA,
            referer = finalUrl,
            isHls = isHls
        )
        val opt = QualityOption(
            label = if (isHls) "Audio (HLS)" else "Audio (MP3)",
            badge = "SOUNDCLOUD",
            container = ext,
            videoCodec = "",
            audioCodec = fmt.audioCodec,
            height = 0,
            fps = 0,
            estimatedBytes = estBytes,
            videoFormat = null,
            audioFormat = fmt,
            needsMuxing = false
        )
        VeloxLog.info("Universal", "Resolved SoundCloud '$title' by $artist (hls=$isHls)", "SC_OK")
        return ExtractedMedia(
            videoId = stableId(Platform.SOUNDCLOUD.idPrefix, finalUrl),
            title = title,
            author = artist,
            durationSeconds = durationSec,
            thumbnailUrl = thumb,
            sourceUrl = finalUrl,
            formats = listOf(fmt),
            qualityOptions = listOf(opt),
            bestAudio = fmt
        )
    }

    private fun resolveSoundCloudClientId(html: String): String {
        val existing = cachedSoundCloudClientId
        if (existing.isNotBlank()) return existing

        val scriptUrls = Regex("""<script[^>]+src=["'](https://a-v2\.sndcdn\.com/assets/[^"']+\.js)["']""")
            .findAll(html)
            .map { it.groupValues[1] }
            .toList()
            .reversed() // App bundle containing client_id is usually near the end
            .take(6)

        val cidRe = Regex("""client_id\s*[:=]\s*["']([a-zA-Z0-9]{24,40})["']""")
        for (jsUrl in scriptUrls) {
            val js = runCatching { fetchText(jsUrl, BROWSER_UA, maxBytes = 1_500_000) }.getOrNull() ?: continue
            val m = cidRe.find(js)
            if (m != null) {
                val found = m.groupValues[1]
                cachedSoundCloudClientId = found
                return found
            }
        }
        error("Could not discover SoundCloud public client_id")
    }

    private fun extractBandcamp(url: String): ExtractedMedia {
        val (finalUrl, html) = fetchTextWithFinalUrl(url, BROWSER_UA)
        return parseBandcampTralbumHtml(html, finalUrl)
            ?: error("No public playable Bandcamp track found on this page")
    }

    private fun extractTwitterX(url: String): ExtractedMedia {
        val idMatch = Regex("""/status/(\d{10,22})""").find(url)
            ?: error("Could not find tweet status ID in URL")
        val tweetId = idMatch.groupValues[1]

        // 1. Primary: fxtwitter public API (clean multi-bitrate MP4 variants)
        val fxResult = runCatching {
            val body = fetchText("https://api.fxtwitter.com/status/$tweetId", BROWSER_UA)
            parseTwitterFxJson(body, url)
        }.getOrNull()
        if (fxResult != null) {
            VeloxLog.info("Universal", "Resolved X/Twitter video $tweetId via fxtwitter", "TW_OK")
            return fxResult
        }

        // 2. Fallback: Twitter official public syndication endpoint
        val token = ((tweetId.toDouble() / 1e15) * PI)
            .toString()
            .replace(".", "")
            .replace("0", "")
            .take(12)
        val synBody = fetchText(
            "https://cdn.syndication.twimg.com/tweet-result?id=$tweetId&lang=en&token=$token",
            BROWSER_UA
        )
        val synRoot = json.parseToJsonElement(synBody).jsonObject
        val text = synRoot["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .replace(Regex("""https?://t\.co/\S+"""), "").trim().ifBlank { "X Video" }.take(110)
        val author = synRoot["user"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull ?: "X"
        val mediaDetails = synRoot["mediaDetails"]?.jsonArray
            ?: error("No public video found in this X/Twitter post")
        val vidDetail = mediaDetails.firstOrNull {
            it.jsonObject["video_info"] != null
        }?.jsonObject ?: error("This X/Twitter post does not contain a video")

        val thumb = vidDetail["media_url_https"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val variants = vidDetail["video_info"]?.jsonObject?.get("variants")?.jsonArray.orEmpty()
        val formats = variants.mapIndexedNotNull { idx, el ->
            val obj = el.jsonObject
            val ct = obj["content_type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val vUrl = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (!ct.contains("mp4", true) || vUrl.isBlank()) return@mapIndexedNotNull null
            val br = obj["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L
            val res = Regex("""/(\d+)x(\d+)/""").find(vUrl)
            val w = res?.groupValues?.get(1)?.toIntOrNull() ?: 1280
            val h = res?.groupValues?.get(2)?.toIntOrNull() ?: 720
            StreamFormat(
                itag = 9250 + idx,
                url = vUrl,
                mimeType = "video/mp4",
                container = "mp4",
                videoCodec = "h264",
                audioCodec = "aac",
                width = w,
                height = h,
                fps = 30,
                bitrate = br,
                contentLength = 0L,
                hasVideo = true,
                hasAudio = true,
                userAgent = BROWSER_UA
            )
        }.sortedByDescending { it.bitrate }

        if (formats.isEmpty()) error("No MP4 video stream available in X/Twitter post")
        val options = formats.map { f ->
            QualityOption(
                label = "${f.height}p MP4",
                badge = "X · MP4",
                container = "mp4",
                videoCodec = "h264",
                audioCodec = "aac",
                height = f.height,
                fps = 30,
                estimatedBytes = 0L,
                videoFormat = f,
                audioFormat = null,
                needsMuxing = false
            )
        }
        return ExtractedMedia(
            videoId = stableId(Platform.TWITTER_X.idPrefix, url),
            title = text,
            author = author,
            durationSeconds = 0L,
            thumbnailUrl = thumb,
            sourceUrl = url,
            formats = formats,
            qualityOptions = options,
            bestAudio = null
        )
    }

    private fun extractReddit(url: String): ExtractedMedia {
        // Resolve short links (redd.it, /s/...) to canonical post URL
        val resolvedUrl = resolveRedirectUrl(url, REDDIT_UA)
        val cleanBase = resolvedUrl.substringBefore("?").trimEnd('/')
        val jsonUrl = if (cleanBase.endsWith(".json")) "$cleanBase?raw_json=1" else "$cleanBase.json?raw_json=1"
        val body = fetchText(jsonUrl, REDDIT_UA)

        // First pass to get video fallback URL so we can probe for matching Reddit DASH audio track
        val initial = parseRedditJson(body, resolvedUrl, resolvedAudioUrl = null)
            ?: error("No video found in this Reddit post")
        val vUrl = initial.formats.firstOrNull()?.url.orEmpty()
        val audioUrl = if (vUrl.contains("v.redd.it/")) {
            val baseDir = vUrl.substringBeforeLast("/")
            listOf("CMAF_AUDIO_128.mp4", "DASH_AUDIO_128.mp4", "DASH_AUDIO_64.mp4", "DASH_audio.mp4")
                .map { "$baseDir/$it" }
                .firstOrNull { headExists(it, BROWSER_UA) }
        } else null

        val finalMedia = if (audioUrl != null) {
            parseRedditJson(body, resolvedUrl, resolvedAudioUrl = audioUrl) ?: initial
        } else {
            initial
        }
        VeloxLog.info("Universal", "Resolved Reddit video '${finalMedia.title}' (audio=${audioUrl != null})", "RD_OK")
        return finalMedia
    }

    private fun extractTikTok(url: String): ExtractedMedia {
        val resolvedUrl = resolveRedirectUrl(url, MOBILE_UA)
        // 1. Primary: Public tikwm JSON endpoint (watermark-free HD/SD MP4 + audio MP3)
        val encoded = URLEncoder.encode(resolvedUrl, "UTF-8")
        val tikwm = runCatching {
            val body = fetchText("https://www.tikwm.com/api/?url=$encoded&hd=1", BROWSER_UA)
            val root = json.parseToJsonElement(body).jsonObject
            if (root["code"]?.jsonPrimitive?.intOrNull != 0) return@runCatching null
            val data = root["data"]?.jsonObject ?: return@runCatching null
            val title = data["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "TikTok Video" }.take(120)
            val author = data["author"]?.jsonObject?.get("nickname")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                .ifBlank { "TikTok" }
            val thumb = data["cover"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val durSec = data["duration"]?.jsonPrimitive?.longOrNull ?: 0L
            val hdUrl = data["hdplay"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val sdUrl = data["play"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val musicUrl = data["music"]?.jsonPrimitive?.contentOrNull.orEmpty()

            val formats = mutableListOf<StreamFormat>()
            val options = mutableListOf<QualityOption>()

            if (hdUrl.startsWith("http")) {
                val f = StreamFormat(9401, hdUrl, "video/mp4", "mp4", "h264", "aac", 1080, 1920, 30, 0L,
                    data["hd_size"]?.jsonPrimitive?.longOrNull ?: 0L, true, true, BROWSER_UA)
                formats.add(f)
                options.add(QualityOption("1080p HD MP4", "TIKTOK · HD", "mp4", "h264", "aac", 1080, 30, f.contentLength, f, null, false))
            }
            if (sdUrl.startsWith("http") && sdUrl != hdUrl) {
                val f = StreamFormat(9402, sdUrl, "video/mp4", "mp4", "h264", "aac", 720, 1280, 30, 0L,
                    data["size"]?.jsonPrimitive?.longOrNull ?: 0L, true, true, BROWSER_UA)
                formats.add(f)
                options.add(QualityOption("720p MP4", "TIKTOK · MP4", "mp4", "h264", "aac", 720, 30, f.contentLength, f, null, false))
            }
            val aFmt = if (musicUrl.startsWith("http")) {
                StreamFormat(9403, musicUrl, "audio/mpeg", "mp3", "", "mp3", 0, 0, 0, 128_000L, 0L, false, true, BROWSER_UA).also { f ->
                    formats.add(f)
                    options.add(QualityOption("Audio (MP3)", "TIKTOK · SOUND", "mp3", "", "mp3", 0, 0, 0L, null, f, false))
                }
            } else null

            if (formats.isEmpty()) return@runCatching null
            ExtractedMedia(
                videoId = stableId(Platform.TIKTOK.idPrefix, resolvedUrl),
                title = title,
                author = author,
                durationSeconds = durSec,
                thumbnailUrl = thumb,
                sourceUrl = resolvedUrl,
                formats = formats,
                qualityOptions = options,
                bestAudio = aFmt
            )
        }.getOrNull()

        if (tikwm != null) {
            VeloxLog.info("Universal", "Resolved TikTok '${tikwm.title}'", "TT_OK")
            return tikwm
        }

        // 2. Fallback: Public TikTok page HTML rehydration JSON
        val (_, html) = fetchTextWithFinalUrl(resolvedUrl, BROWSER_UA)
        val rehydMatch = Regex("""<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html) ?: error("Could not extract public TikTok video (may require login)")
        val root = json.parseToJsonElement(rehydMatch.groupValues[1]).jsonObject
        val item = root["__DEFAULT_SCOPE__"]?.jsonObject
            ?.get("webapp.video-detail")?.jsonObject
            ?.get("itemInfo")?.jsonObject
            ?.get("itemStruct")?.jsonObject
            ?: error("TikTok video is unavailable or private")

        val title = item["desc"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "TikTok Video" }.take(120)
        val author = item["author"]?.jsonObject?.get("nickname")?.jsonPrimitive?.contentOrNull ?: "TikTok"
        val videoObj = item["video"]?.jsonObject ?: error("No video block in TikTok response")
        val playUrl = videoObj["playAddr"]?.jsonPrimitive?.contentOrNull
            ?: videoObj["downloadAddr"]?.jsonPrimitive?.contentOrNull
            ?: error("No playable TikTok stream URL found")
        val thumb = videoObj["cover"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val dur = videoObj["duration"]?.jsonPrimitive?.longOrNull ?: 0L
        val h = videoObj["height"]?.jsonPrimitive?.intOrNull ?: 1080
        val w = videoObj["width"]?.jsonPrimitive?.intOrNull ?: 720

        val fmt = StreamFormat(
            itag = 9410,
            url = playUrl,
            mimeType = "video/mp4",
            container = "mp4",
            videoCodec = "h264",
            audioCodec = "aac",
            width = w,
            height = h,
            fps = 30,
            bitrate = 0L,
            contentLength = 0L,
            hasVideo = true,
            hasAudio = true,
            userAgent = BROWSER_UA,
            referer = "https://www.tiktok.com/"
        )
        val opt = QualityOption("${minOf(w, h)}p MP4", "TIKTOK", "mp4", "h264", "aac", minOf(w, h), 30, 0L, fmt, null, false)
        return ExtractedMedia(
            videoId = stableId(Platform.TIKTOK.idPrefix, resolvedUrl),
            title = title,
            author = author,
            durationSeconds = dur,
            thumbnailUrl = thumb,
            sourceUrl = resolvedUrl,
            formats = listOf(fmt),
            qualityOptions = listOf(opt),
            bestAudio = null
        )
    }

    private fun extractDirectHls(url: String): ExtractedMedia {
        val m3u8 = fetchText(url, BROWSER_UA)
        val parsed = parseHlsPlaylist(m3u8, url)
        val host = runCatching { URI(url).host?.removePrefix("www.") }.getOrNull().orEmpty().ifBlank { "HLS" }
        val fileName = runCatching {
            URI(url).path?.substringAfterLast("/")?.substringBeforeLast(".")?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "HLS Stream"

        val formats = mutableListOf<StreamFormat>()
        val options = mutableListOf<QualityOption>()

        if (parsed.isMaster && parsed.variants.isNotEmpty()) {
            parsed.variants.take(5).forEachIndexed { idx, v ->
                val label = if (v.height > 0) "${v.height}p HLS" else "${v.bandwidth / 1000}k HLS"
                val f = StreamFormat(
                    itag = 9600 + idx,
                    url = v.url,
                    mimeType = "application/x-mpegURL",
                    container = "mp4",
                    videoCodec = "h264",
                    audioCodec = "aac",
                    width = v.width,
                    height = v.height.takeIf { it > 0 } ?: 720,
                    fps = 30,
                    bitrate = v.bandwidth,
                    contentLength = 0L,
                    hasVideo = true,
                    hasAudio = true,
                    userAgent = BROWSER_UA,
                    referer = url,
                    isHls = true
                )
                formats.add(f)
                options.add(QualityOption(label, "HLS · M3U8", "mp4", "h264", "aac", f.height, 30, 0L, f, null, false))
            }
        } else {
            val f = StreamFormat(
                itag = 9600,
                url = url,
                mimeType = "application/x-mpegURL",
                container = "mp4",
                videoCodec = "h264",
                audioCodec = "aac",
                width = 1280,
                height = 720,
                fps = 30,
                bitrate = 0L,
                contentLength = 0L,
                hasVideo = true,
                hasAudio = true,
                userAgent = BROWSER_UA,
                isHls = true
            )
            formats.add(f)
            options.add(QualityOption("HLS Stream", "HLS · M3U8", "mp4", "h264", "aac", 720, 30, 0L, f, null, false))
        }

        return ExtractedMedia(
            videoId = stableId(Platform.DIRECT_HLS.idPrefix, url),
            title = fileName,
            author = host,
            durationSeconds = 0L,
            thumbnailUrl = "",
            sourceUrl = url,
            formats = formats,
            qualityOptions = options,
            bestAudio = null
        )
    }

    private fun extractDirectMedia(url: String, contentTypeHint: String = "", contentLengthHint: Long = 0L): ExtractedMedia {
        var contentType = contentTypeHint
        var contentLength = contentLengthHint
        if (contentType.isBlank() || contentLength <= 0L) {
            runCatching {
                val headReq = Request.Builder().url(url).header("User-Agent", BROWSER_UA).head().build()
                httpClient.newCall(headReq).execute().use { resp ->
                    if (contentType.isBlank()) contentType = resp.header("Content-Type").orEmpty()
                    if (contentLength <= 0L) contentLength = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                }
            }
        }
        val path = runCatching { URI(url).path.orEmpty() }.getOrDefault("")
        val rawName = path.substringAfterLast("/").substringBefore("?").ifBlank { "media_file" }
        val extFromPath = rawName.substringAfterLast(".", "").lowercase().takeIf { it in DIRECT_MEDIA_EXTS }
        val ext = extFromPath ?: when {
            contentType.contains("mpeg", true) && contentType.startsWith("audio") -> "mp3"
            contentType.contains("mp4", true) && contentType.startsWith("audio") -> "m4a"
            contentType.contains("webm", true) -> "webm"
            contentType.contains("ogg", true) -> "ogg"
            contentType.contains("flac", true) -> "flac"
            contentType.contains("wav", true) -> "wav"
            else -> "mp4"
        }
        val isAudio = ext in AUDIO_EXTS || contentType.lowercase().startsWith("audio/")
        val host = runCatching { URI(url).host?.removePrefix("www.") }.getOrNull().orEmpty().ifBlank { "Direct" }
        val title = rawName.substringBeforeLast(".").ifBlank { rawName }

        val fmt = StreamFormat(
            itag = 9700,
            url = url,
            mimeType = contentType.substringBefore(";").ifBlank { if (isAudio) "audio/mp4" else "video/mp4" },
            container = ext,
            videoCodec = if (isAudio) "" else if (ext == "webm") "vp9" else "h264",
            audioCodec = if (ext == "mp3") "mp3" else "aac",
            width = if (isAudio) 0 else 1280,
            height = if (isAudio) 0 else 720,
            fps = if (isAudio) 0 else 30,
            bitrate = 0L,
            contentLength = contentLength,
            hasVideo = !isAudio,
            hasAudio = true,
            userAgent = BROWSER_UA
        )
        val opt = QualityOption(
            label = if (isAudio) "Audio (${ext.uppercase()})" else "Direct (${ext.uppercase()})",
            badge = "DIRECT · ${ext.uppercase()}",
            container = ext,
            videoCodec = fmt.videoCodec,
            audioCodec = fmt.audioCodec,
            height = fmt.height,
            fps = fmt.fps,
            estimatedBytes = contentLength,
            videoFormat = if (isAudio) null else fmt,
            audioFormat = if (isAudio) fmt else null,
            needsMuxing = false
        )
        return ExtractedMedia(
            videoId = stableId(Platform.DIRECT_MEDIA.idPrefix, url),
            title = title,
            author = host,
            durationSeconds = 0L,
            thumbnailUrl = "",
            sourceUrl = url,
            formats = listOf(fmt),
            qualityOptions = listOf(opt),
            bestAudio = if (isAudio) fmt else null
        )
    }

    private fun extractGenericOrDirect(url: String): ExtractedMedia {
        // Probe HEAD first in case URL is a direct MP4/M4A/M3U8 without file extension
        val headInfo = runCatching {
            val req = Request.Builder().url(url).header("User-Agent", BROWSER_UA).head().build()
            httpClient.newCall(req).execute().use { resp ->
                Triple(
                    resp.request.url.toString(),
                    resp.header("Content-Type").orEmpty().lowercase(),
                    resp.header("Content-Length")?.toLongOrNull() ?: 0L
                )
            }
        }.getOrNull()

        if (headInfo != null) {
            val (finalUrl, ct, cl) = headInfo
            if (ct.contains("mpegurl") || finalUrl.lowercase().contains(".m3u8")) {
                return extractDirectHls(finalUrl)
            }
            if (ct.startsWith("video/") || ct.startsWith("audio/")) {
                return extractDirectMedia(finalUrl, ct, cl)
            }
        }

        val (finalUrl, html) = fetchTextWithFinalUrl(url, BROWSER_UA)
        return parseGenericWebHtml(html, finalUrl)
            ?: error("No public video or audio stream found on this web page")
    }

    private fun resolveRedirectUrl(url: String, ua: String): String {
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", ua).get().build()
            httpClient.newCall(req).execute().use { resp -> resp.request.url.toString() }
        }.getOrDefault(url)
    }

    private fun headExists(url: String, ua: String): Boolean {
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", ua).head().build()
            httpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    private fun fetchText(url: String, ua: String, maxBytes: Int = MAX_HTML_BYTES): String {
        return fetchTextWithFinalUrl(url, ua, maxBytes).second
    }

    private fun fetchTextWithFinalUrl(url: String, ua: String, maxBytes: Int = MAX_HTML_BYTES): Pair<String, String> {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", ua)
            .header("Accept", "text/html,application/json,application/xhtml+xml,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9,tr;q=0.8")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} from ${resp.request.url.host}")
            val body = resp.body ?: error("Empty response body")
            val stream = body.byteStream()
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16384)
            var total = 0
            while (total < maxBytes) {
                val r = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (r <= 0) break
                out.write(buf, 0, r)
                total += r
            }
            return resp.request.url.toString() to out.toString(Charsets.UTF_8.name())
        }
    }
}
