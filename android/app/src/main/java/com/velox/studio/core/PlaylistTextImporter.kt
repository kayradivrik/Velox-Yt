package com.velox.studio.core

/**
 * Pure parser for Spotify -> VELOX quick playlist import.
 * Accepts:
 * - Plain `Artist - Track` or `Track - Artist` lines (with optional numbering/bullets `1.`, `-`, `•`)
 * - Standard `.m3u` / `.m3u8` playlists (`#EXTINF:215,Artist - Title`)
 * - Spotify Exportify CSV exports (`Track URI,Track Name,Artist Name(s),...`)
 */
object PlaylistTextImporter {

    private const val MAX_IMPORT_TRACKS = 60

    fun parseTrackQueries(rawText: String, maxCount: Int = MAX_IMPORT_TRACKS): List<String> {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()

        // 1. Detect Exportify / CSV header (`Track Name` + `Artist`)
        val headerLow = lines.first().lowercase()
        if (headerLow.contains("track name") && headerLow.contains("artist")) {
            return parseCsvLines(lines, maxCount)
        }

        val out = linkedSetOf<String>()
        val isM3u = lines.any { it.startsWith("#EXTM3U", true) || it.startsWith("#EXTINF:", true) }
        var sawExtInfForNext = false

        for (line in lines) {
            if (out.size >= maxCount) break
            when {
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    val label = line.substringAfter(",", "").trim()
                    cleanQueryLine(label)?.let { out.add(it) }
                    sawExtInfForNext = true
                }
                line.startsWith("#") -> continue
                isM3u && (line.contains("/") || line.contains("\\") || line.endsWith(".mp3", true) || line.endsWith(".m4a", true) || line.endsWith(".flac", true)) -> {
                    // Fallback when an M3U entry has no preceding #EXTINF line
                    if (!sawExtInfForNext) {
                        val base = line.substringAfterLast("/").substringAfterLast("\\").substringBeforeLast(".")
                        cleanQueryLine(base)?.let { out.add(it) }
                    }
                    sawExtInfForNext = false
                }
                else -> {
                    cleanQueryLine(line)?.let { out.add(it) }
                    sawExtInfForNext = false
                }
            }
        }
        return out.toList()
    }

    private fun parseCsvLines(lines: List<String>, maxCount: Int): List<String> {
        val headerCols = splitCsvRow(lines.first()).map { it.trim().lowercase() }
        val trackIdx = headerCols.indexOfFirst { it.contains("track name") || it == "track" || it == "title" }
        val artistIdx = headerCols.indexOfFirst { it.contains("artist") }
        if (trackIdx < 0) return emptyList()

        val out = linkedSetOf<String>()
        for (row in lines.drop(1)) {
            if (out.size >= maxCount) break
            val cols = splitCsvRow(row)
            val title = cols.getOrNull(trackIdx)?.trim().orEmpty()
            val artist = if (artistIdx >= 0) cols.getOrNull(artistIdx)?.trim().orEmpty() else ""
            val combined = when {
                artist.isNotBlank() && title.isNotBlank() -> "$artist - $title"
                title.isNotBlank() -> title
                else -> ""
            }
            cleanQueryLine(combined)?.let { out.add(it) }
        }
        return out.toList()
    }

    private fun splitCsvRow(row: String): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        for (ch in row) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    result.add(cur.toString())
                    cur.clear()
                }
                else -> cur.append(ch)
            }
        }
        result.add(cur.toString())
        return result
    }

    private fun cleanQueryLine(raw: String): String? {
        var s = raw.trim()
        if (s.startsWith("http://", true) || s.startsWith("https://", true)) return null
        // Strip leading numbering/bullets: "1. ", "02) ", "- ", "• "
        s = s.replace(Regex("""^(?:\d{1,3}[\.\)\-\s]+|[•·\-\*]\s+)"""), "").trim()
        // Strip trailing timestamps like "3:45"
        s = s.replace(Regex("""\s+\d{1,2}:\d{2}$"""), "").trim()
        s = s.replace(Regex("""\s+"""), " ")
        return s.take(110).takeIf { it.length >= 2 }
    }
}
