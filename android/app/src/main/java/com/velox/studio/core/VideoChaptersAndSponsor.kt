package com.velox.studio.core

import com.velox.studio.data.VideoChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class SponsorSegment(
    val category: String,
    val startMs: Long,
    val endMs: Long
)

/**
 * Pure YouTube Description Chapters parser + Optional SponsorBlock segment fetcher.
 * - Zero overhead when SponsorBlock is disabled; strict 3s timeout & silent fallback if unreachable.
 */
object VideoChaptersAndSponsor {

    private val json = Json { ignoreUnknownKeys = true }
    private val TIMESTAMP_LINE_RE = Regex(
        """^\s*(?:[\[\(]?)(\d{1,2}:\d{2}(?::\d{2})?)(?:[\]\)]?)\s*(?:[-–—|:\u2022]\s*)?(.+?)\s*$"""
    )

    /**
     * Parses standard YouTube timestamp chapters from a video description
     * (e.g. `0:00 Intro`, `04:15 Gameplay`, `1:02:30 Final`).
     */
    fun parseDescriptionChapters(
        description: String,
        durationSeconds: Long = 0L
    ): List<VideoChapter> {
        if (description.isBlank()) return emptyList()
        val found = mutableListOf<VideoChapter>()
        for (line in description.lines()) {
            val m = TIMESTAMP_LINE_RE.find(line) ?: continue
            val ts = m.groupValues[1]
            val title = m.groupValues[2].trim().trim('-', '–', '—', ':', '|', ' ').take(72)
            if (title.isBlank()) continue
            val startSec = YouTubeEngine.parseDurationTextToSeconds(ts)
            if (durationSeconds > 0L && startSec >= durationSeconds) continue
            found.add(VideoChapter(title = title, startMs = startSec * 1000L))
        }
        val sorted = found.sortedBy { it.startMs }.distinctBy { it.startMs }
        // Real YouTube chapter lists contain at least 2 timestamps
        return if (sorted.size >= 2) sorted else emptyList()
    }

    /** Returns the active chapter at [positionMs], or null if no chapters exist. */
    fun activeChapterAt(chapters: List<VideoChapter>, positionMs: Long): VideoChapter? {
        if (chapters.isEmpty()) return null
        return chapters.lastOrNull { it.startMs <= positionMs + 500L } ?: chapters.first()
    }

    /** Pure parser for SponsorBlock `/api/skipSegments` JSON response. */
    fun parseSponsorSegmentsJson(jsonText: String): List<SponsorSegment> {
        return runCatching {
            val arr = json.parseToJsonElement(jsonText).jsonArray
            arr.mapNotNull { el ->
                val obj = el.jsonObject
                val cat = obj["category"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val seg = obj["segment"]?.jsonArray ?: return@mapNotNull null
                val startSec = seg.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                val endSec = seg.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                if (endSec <= startSec + 0.5) return@mapNotNull null
                SponsorSegment(
                    category = cat.ifBlank { "sponsor" },
                    startMs = (startSec * 1000.0).toLong(),
                    endMs = (endSec * 1000.0).toLong()
                )
            }.sortedBy { it.startMs }
        }.getOrDefault(emptyList())
    }

    /** Fetches public SponsorBlock segments with a tight 3s timeout; never blocks or throws. */
    suspend fun fetchSponsorSegments(
        httpClient: OkHttpClient,
        videoId: String
    ): List<SponsorSegment> = withContext(Dispatchers.IO) {
        if (videoId.length != 11) return@withContext emptyList()
        runCatching {
            val fastClient = httpClient.newBuilder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .build()
            val url = "https://sponsor.ajay.app/api/skipSegments?videoID=$videoId" +
                "&categories=%5B%22sponsor%22,%22selfpromo%22,%22intro%22,%22outro%22%5D"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "VELOX-Studio-Android")
                .get()
                .build()
            fastClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                parseSponsorSegmentsJson(resp.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
    }

    fun categoryLabel(category: String, isTurkish: Boolean): String = when (category.lowercase()) {
        "sponsor" -> if (isTurkish) "Sponsor atlandı" else "Skipped sponsor"
        "selfpromo" -> if (isTurkish) "Tanıtım atlandı" else "Skipped self-promo"
        "intro" -> if (isTurkish) "Giriş atlandı" else "Skipped intro"
        "outro" -> if (isTurkish) "Kapanış atlandı" else "Skipped outro"
        else -> if (isTurkish) "Bölüm atlandı" else "Skipped segment"
    }
}
