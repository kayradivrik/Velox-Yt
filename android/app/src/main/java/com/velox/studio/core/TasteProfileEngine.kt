package com.velox.studio.core

import com.velox.studio.data.LibraryTrack
import com.velox.studio.data.ListeningStats
import com.velox.studio.data.SearchItem
import com.velox.studio.data.UserPlaylist
import kotlin.math.ln

/**
 * Multi-Signal Local Taste Profile & Music Recommendation Engine (100% on-device, zero telemetry).
 *
 * Instead of relying on just the last single song played, builds a weighted taste profile across:
 *   1. All-time listening time & play counts (stats.trackStats, stats.artistSeconds, stats.artistPlays)
 *   2. Liked songs (+3.5x affinity)
 *   3. User playlists & offline library tracks (+2.0x affinity)
 *   4. Recent listening mood (last 8 verified music tracks with gentle recency decay)
 *
 * Selects up to 3 diverse seeds (different artists!) for parallel YouTube Music radio fetches,
 * then reranks and blends candidates with:
 *   - Multi-seed co-occurrence consensus boost
 *   - Artist affinity scoring
 *   - Freshness boost (demotes songs played in the last 3 listens)
 *   - Strict artist diversity cap (max 2 songs per artist in top results)
 */
object TasteProfileEngine {

    data class TasteSeed(
        val videoId: String,
        val title: String,
        val artist: String,
        val cleanArtist: String,
        val reasonTag: String, // "top", "liked", "recent", "library"
        val weight: Double
    )

    data class TasteProfile(
        val artistAffinity: Map<String, Double>,
        val topArtistDisplayNames: List<String>,
        val seeds: List<TasteSeed>,
        val veryRecentVideoIds: Set<String>
    )

    private fun normalizeArtistKey(rawArtist: String, rawTitle: String = ""): String {
        val clean = if (rawTitle.isNotBlank()) {
            LyricsEngine.cleanDisplayMetadata(rawTitle, rawArtist).second
        } else {
            LyricsEngine.cleanArtistName(rawArtist)
        }
        return clean.lowercase()
            .replace(Regex("""\b(feat\.?|ft\.?|featuring|with|x)\b.*"""), "")
            .replace(Regex("""[^a-z0-9çğıöşü]+"""), " ")
            .trim()
    }

    private fun normalizeTrackDedupKey(title: String, artist: String): String {
        val (ct, ca) = LyricsEngine.cleanDisplayMetadata(title, artist)
        val t = ct.lowercase().replace(Regex("""[^a-z0-9çğıöşü]+"""), "")
        val a = ca.lowercase().replace(Regex("""[^a-z0-9çğıöşü]+"""), "")
        return "$a::$t"
    }

    private fun isVerifiedMusic(title: String, artist: String, durationSeconds: Long, isVideo: Boolean = false): Boolean {
        if (isVideo) return false
        if (durationSeconds <= 0L) return true // fallback when duration metadata missing in stats
        return YouTubeEngine.isLikelyMusicTrack(title, artist, durationSeconds)
    }

    /**
     * Builds the user's weighted taste profile and selects up to [maxSeeds] diverse seeds.
     * Incrementing [refreshNonce] rotates secondary seeds cleanly so pressing Refresh delivers
     * a genuinely fresh personalized mix instead of the exact same list!
     */
    fun buildProfile(
        recentlyPlayed: List<LibraryTrack>,
        libraryTracks: List<LibraryTrack>,
        likedIds: Set<String>,
        playlists: List<UserPlaylist>,
        stats: ListeningStats,
        refreshNonce: Int = 0,
        maxSeeds: Int = 3
    ): TasteProfile {
        val artistScores = mutableMapOf<String, Double>()
        val artistDisplay = mutableMapOf<String, String>()
        val candidateSeeds = linkedMapOf<String, TasteSeed>()

        fun bumpArtist(rawArtist: String, rawTitle: String, score: Double) {
            val clean = if (rawTitle.isNotBlank()) {
                LyricsEngine.cleanDisplayMetadata(rawTitle, rawArtist).second
            } else {
                LyricsEngine.cleanArtistName(rawArtist)
            }
            val key = normalizeArtistKey(rawArtist, rawTitle)
            if (key.length < 2) return
            artistScores[key] = (artistScores[key] ?: 0.0) + score
            if (!artistDisplay.containsKey(key) && clean.isNotBlank()) {
                artistDisplay[key] = clean
            }
        }

        fun registerSeed(
            videoId: String,
            title: String,
            artist: String,
            reason: String,
            score: Double
        ) {
            if (videoId.length != 11) return
            val cleanArtist = LyricsEngine.cleanDisplayMetadata(title, artist).second
            val prev = candidateSeeds[videoId]
            if (prev == null) {
                candidateSeeds[videoId] = TasteSeed(videoId, title, artist, cleanArtist, reason, score)
            } else {
                candidateSeeds[videoId] = prev.copy(
                    weight = prev.weight + score,
                    reasonTag = if (score > prev.weight) reason else prev.reasonTag
                )
            }
        }

        val knownTracksByVid = linkedMapOf<String, LibraryTrack>()
        for (t in libraryTracks) {
            if (t.videoId.length == 11) knownTracksByVid.putIfAbsent(t.videoId, t)
        }
        for (t in recentlyPlayed) {
            if (t.videoId.length == 11) knownTracksByVid.putIfAbsent(t.videoId, t)
        }

        // 1. All-time artist listening seconds & plays (strongest long-term signal!)
        for ((artist, sec) in stats.artistSeconds) {
            if (sec > 0L) bumpArtist(artist, "", 1.5 * ln(1.0 + sec.toDouble() / 60.0))
        }
        for ((artist, plays) in stats.artistPlays) {
            if (plays > 0) bumpArtist(artist, "", 1.2 * ln(1.0 + plays.toDouble()))
        }

        // 2. All-time top listened tracks
        for ((vid, ts) in stats.trackStats) {
            if (vid.length != 11) continue
            val known = knownTracksByVid[vid]
            if (known != null && known.isVideo) continue
            if (!isVerifiedMusic(ts.title, ts.artist, known?.durationSeconds ?: 0L)) continue
            val score = 2.0 * ln(1.0 + ts.playCount.toDouble()) + 1.4 * ln(1.0 + ts.listenedSeconds.toDouble() / 60.0)
            if (score > 0.2) {
                bumpArtist(ts.artist, ts.title, score * 0.5)
                registerSeed(vid, ts.title, ts.artist, "top", score)
            }
        }

        // 3. Liked songs (+3.5 strong explicit signal!)
        for (vid in likedIds) {
            if (vid.length != 11) continue
            val known = knownTracksByVid[vid]
            val st = stats.trackStats[vid]
            if (known != null && known.isVideo) continue
            val title = known?.title ?: st?.title.orEmpty()
            val artist = known?.artist ?: st?.artist.orEmpty()
            if (title.isNotBlank() && !isVerifiedMusic(title, artist, known?.durationSeconds ?: 0L)) continue
            if (artist.isNotBlank()) bumpArtist(artist, title, 3.5)
            registerSeed(vid, title, artist, "liked", 3.5)
        }

        // 4. Playlist tracks & offline library (+2.0 curated signal!)
        val playlistTrackIds = playlists.flatMap { it.trackIds }.toSet()
        for (t in libraryTracks) {
            if (t.isVideo || t.videoId.length != 11) continue
            if (!YouTubeEngine.isLikelyMusicTrack(t.title, t.artist, t.durationSeconds)) continue
            val inPlaylist = playlistTrackIds.contains(t.id) || playlistTrackIds.contains(t.videoId)
            val w = if (inPlaylist) 2.6 else 1.5
            bumpArtist(t.artist, t.title, w * 0.7)
            registerSeed(t.videoId, t.title, t.artist, "library", w)
        }

        // 5. Recent listening mood (last 8 verified music tracks with smooth decay so 1 song never hijacks all!)
        val verifiedRecent = recentlyPlayed.filter {
            !it.isVideo && it.videoId.length == 11 &&
                YouTubeEngine.isLikelyMusicTrack(it.title, it.artist, it.durationSeconds)
        }
        verifiedRecent.take(8).forEachIndexed { idx, t ->
            val recencyWeight = 2.8 * Math.pow(0.76, idx.toDouble())
            bumpArtist(t.artist, t.title, recencyWeight * 0.65)
            registerSeed(t.videoId, t.title, t.artist, "recent", recencyWeight)
        }

        // Select diverse seeds: distinct artists + rotation on refreshNonce!
        val rankedSeeds = candidateSeeds.values.sortedByDescending { it.weight }
        val chosen = mutableListOf<TasteSeed>()
        val usedArtists = mutableSetOf<String>()

        // Slot 1: Strongest overall taste seed (rotates slightly across top 3 on refresh!)
        if (rankedSeeds.isNotEmpty()) {
            val topPool = rankedSeeds.take(minOf(4, rankedSeeds.size))
            val first = topPool[refreshNonce.mod(topPool.size)]
            chosen += first
            val ak = normalizeArtistKey(first.artist, first.title)
            if (ak.isNotBlank()) usedArtists += ak
        }

        // Slot 2: Recent mood seed from a DIFFERENT artist (keeps recommendations responsive to today's mood!)
        val recentCandidates = verifiedRecent.drop(refreshNonce.mod(maxOf(1, minOf(3, verifiedRecent.size))))
            .mapNotNull { candidateSeeds[it.videoId] }
            .filter { normalizeArtistKey(it.artist, it.title) !in usedArtists }
        recentCandidates.firstOrNull()?.let { rec ->
            if (chosen.size < maxSeeds && chosen.none { it.videoId == rec.videoId }) {
                chosen += rec
                val ak = normalizeArtistKey(rec.artist, rec.title)
                if (ak.isNotBlank()) usedArtists += ak
            }
        }

        // Remaining slots: fill with highest-scoring remaining distinct-artist seeds (rotated by refreshNonce)
        val remaining = rankedSeeds.filter { s ->
            chosen.none { it.videoId == s.videoId } &&
                normalizeArtistKey(s.artist, s.title).let { it.isBlank() || it !in usedArtists }
        }
        val offset = if (remaining.isNotEmpty()) (refreshNonce * 2).mod(remaining.size) else 0
        for (i in remaining.indices) {
            if (chosen.size >= maxSeeds) break
            val cand = remaining[(offset + i) % remaining.size]
            val ak = normalizeArtistKey(cand.artist, cand.title)
            if (ak.isNotBlank() && ak in usedArtists) continue
            chosen += cand
            if (ak.isNotBlank()) usedArtists += ak
        }

        val topArtists = artistScores.entries
            .sortedByDescending { it.value }
            .mapNotNull { artistDisplay[it.key] }
            .distinct()
            .take(5)

        return TasteProfile(
            artistAffinity = artistScores,
            topArtistDisplayNames = topArtists,
            seeds = chosen,
            veryRecentVideoIds = verifiedRecent.take(3).map { it.videoId }.toSet()
        )
    }

    /**
     * Reranks and blends candidate pools fetched from multiple seeds:
     * - Strictly filters to real music tracks
     * - Boosts consensus hits (recommended by 2+ distinct seeds)
     * - Boosts tracks by user's favorite artists
     * - Softly demotes the last 3 played songs so Home feels fresh
     * - Enforces max [maxPerArtist] songs per artist for balanced variety
     */
    fun rankAndBlend(
        seedPools: List<List<SearchItem>>,
        profile: TasteProfile,
        seedVideoIds: Set<String> = profile.seeds.map { it.videoId }.toSet(),
        maxPerArtist: Int = 2,
        limit: Int = 24
    ): List<SearchItem> {
        data class ScoredCandidate(
            val item: SearchItem,
            val score: Double,
            val artistKey: String
        )

        val appearanceCount = mutableMapOf<String, Int>()
        val bestRankScore = mutableMapOf<String, Double>()
        val itemsByVid = linkedMapOf<String, SearchItem>()

        seedPools.forEachIndexed { poolIdx, pool ->
            val poolWeight = when (poolIdx) {
                0 -> 1.15
                1 -> 1.00
                else -> 0.90
            }
            pool.forEachIndexed { posIdx, item ->
                if (item.videoId.length != 11) return@forEachIndexed
                if (!YouTubeEngine.isLikelyMusicTrack(item.title, item.artist, item.durationSeconds)) return@forEachIndexed
                appearanceCount[item.videoId] = (appearanceCount[item.videoId] ?: 0) + 1
                val posScore = poolWeight * (18.0 - posIdx.coerceAtMost(16)) * 0.35
                bestRankScore[item.videoId] = maxOf(bestRankScore[item.videoId] ?: 0.0, posScore)
                itemsByVid.putIfAbsent(item.videoId, item)
            }
        }

        val maxAff = profile.artistAffinity.values.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val seenTitleArtist = mutableSetOf<String>()
        val scored = mutableListOf<ScoredCandidate>()

        for ((vid, item) in itemsByVid) {
            val dedup = normalizeTrackDedupKey(item.title, item.artist)
            if (!seenTitleArtist.add(dedup)) continue

            val aKey = normalizeArtistKey(item.artist, item.title)
            val affinityNorm = ((profile.artistAffinity[aKey] ?: 0.0) / maxAff).coerceIn(0.0, 1.0)
            val coOccurrence = ((appearanceCount[vid] ?: 1) - 1) * 4.5
            val baseRank = bestRankScore[vid] ?: 0.0
            val alreadyPlayedPenalty = when {
                vid in profile.veryRecentVideoIds -> -6.5
                vid in seedVideoIds -> -3.5
                else -> 0.0
            }
            val totalScore = baseRank + coOccurrence + (affinityNorm * 5.0) + alreadyPlayedPenalty
            scored += ScoredCandidate(item, totalScore, aKey)
        }

        scored.sortByDescending { it.score }

        val result = mutableListOf<SearchItem>()
        val artistCounts = mutableMapOf<String, Int>()
        val overflow = mutableListOf<SearchItem>()

        for (c in scored) {
            if (result.size >= limit) break
            val curCount = if (c.artistKey.isBlank()) 0 else (artistCounts[c.artistKey] ?: 0)
            if (curCount < maxPerArtist) {
                result += c.item
                if (c.artistKey.isNotBlank()) artistCounts[c.artistKey] = curCount + 1
            } else {
                overflow += c.item
            }
        }
        if (result.size < limit) {
            for (extra in overflow) {
                if (result.size >= limit) break
                result += extra
            }
        }
        return result
    }

    /** Formats a clean, human-readable subtitle naming the top artists shaping the feed. */
    fun buildSubtitle(profile: TasteProfile, isEnglish: Boolean): String {
        val names = profile.topArtistDisplayNames.take(3)
        if (names.isEmpty()) return ""
        val joined = names.joinToString(", ")
        return if (isEnglish) "Based on $joined & your taste" else "$joined & zevkine göre"
    }
}
