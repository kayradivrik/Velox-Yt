package com.velox.studio

import com.velox.studio.core.LyricsEngine
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsEngineTest {

    @Test
    fun cleansYoutubeTopicArtistAndNoisyTrackTitles() {
        assertEquals("Redd", LyricsEngine.cleanArtistName("Redd - Topic"))
        assertEquals("Duman", LyricsEngine.cleanArtistName("Duman Official"))
        assertEquals(
            "Med Cezir",
            LyricsEngine.cleanTrackTitle("CEZA - Med Cezir (Official Audio) [4K]", "CEZA")
        )
        assertEquals(
            "Prensesin Uykusuyum",
            LyricsEngine.cleanTrackTitle("Prensesin Uykusuyum (Official Video)", "Redd - Topic")
        )
    }

    @Test
    fun parsesSyncedLrcTimestampsAndTracksActiveLine() {
        val sampleLrc = """
            [00:12.50] İlk satır sözleri
            [00:18.00] İkinci satır sözleri
            [01:05.250] Nakarat başlıyor
        """.trimIndent()

        val lines = LyricsEngine.parseSyncedLrc(sampleLrc)
        assertEquals(3, lines.size)
        assertEquals(12_500L, lines[0].timeMs)
        assertEquals("İlk satır sözleri", lines[0].text)
        assertEquals(18_000L, lines[1].timeMs)
        assertEquals(65_250L, lines[2].timeMs)

        assertEquals(-1, LyricsEngine.activeLineIndex(lines, 5_000L))
        assertEquals(0, LyricsEngine.activeLineIndex(lines, 13_000L))
        assertEquals(1, LyricsEngine.activeLineIndex(lines, 20_000L))
        assertEquals(2, LyricsEngine.activeLineIndex(lines, 70_000L))
    }
}
