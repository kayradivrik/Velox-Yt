package com.velox.studio

import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.StreamFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeEngineTest {

    @Test
    fun extractsVideoIdsFromAllYouTubeUrlFormats() {
        assertEquals("aqz-KE-bpKQ", YouTubeEngine.extractVideoId("https://www.youtube.com/watch?v=aqz-KE-bpKQ"))
        assertEquals("aqz-KE-bpKQ", YouTubeEngine.extractVideoId("https://youtu.be/aqz-KE-bpKQ?si=test"))
        assertEquals("aqz-KE-bpKQ", YouTubeEngine.extractVideoId("https://music.youtube.com/watch?v=aqz-KE-bpKQ&list=RD"))
        assertEquals("aqz-KE-bpKQ", YouTubeEngine.extractVideoId("https://www.youtube.com/shorts/aqz-KE-bpKQ"))
        assertEquals("aqz-KE-bpKQ", YouTubeEngine.extractVideoId("aqz-KE-bpKQ"))
        assertNull(YouTubeEngine.extractVideoId("https://example.com/not-youtube"))
    }

    @Test
    fun parsesSharedClientsJsonSafely() {
        val sample = """
            {
              "schema_version": 1,
              "web_browse_version": "2.20270101.00.00",
              "clients": [
                {
                  "clientName": "VISIONOS",
                  "clientVersion": "1.02",
                  "clientId": "101",
                  "userAgent": "Mozilla/5.0 Test"
                },
                {
                  "clientName": "BROKEN_NO_UA",
                  "clientVersion": "1.0",
                  "clientId": "99"
                }
              ]
            }
        """.trimIndent()
        val (profiles, webVer) = YouTubeEngine.parseProfilesJson(sample)
        assertEquals(1, profiles.size)
        assertEquals("VISIONOS", profiles[0].clientName)
        assertEquals("2.20270101.00.00", webVer)
        assertTrue(YouTubeEngine.parseProfilesJson("{invalid").first.isEmpty())
    }

    @Test
    fun parsesDurationAndSanitizesFilenames() {
        assertEquals(288L, YouTubeEngine.parseDurationTextToSeconds("4:48"))
        assertEquals(3725L, YouTubeEngine.parseDurationTextToSeconds("1:02:05"))
        assertEquals("Levent Yüksel - Bu Gece_ Son_", YouTubeEngine.sanitizeFilename("Levent Yüksel - Bu Gece: Son?"))
    }

    @Test
    fun buildsRankedQualityOptionsWithAudioFirst() {
        val v1080 = StreamFormat(137, "https://x/v1", "video/mp4", "mp4", "avc1.640028", "", 1920, 1080, 30, 3_000_000, 30_000_000, true, false, "UA")
        val v720 = StreamFormat(136, "https://x/v2", "video/mp4", "mp4", "avc1.4d401f", "", 1280, 720, 30, 1_500_000, 15_000_000, true, false, "UA")
        val a140 = StreamFormat(140, "https://x/a1", "audio/mp4", "m4a", "", "mp4a.40.2", 0, 0, 0, 128_000, 4_000_000, false, true, "UA")
        val opts = YouTubeEngine.buildQualityOptions(listOf(v720, v1080, a140))
        assertEquals(3, opts.size)
        assertTrue(opts[0].isAudioOnly)
        assertEquals("1080p", opts[1].label)
        assertEquals("RECOMMENDED", opts[1].badge)
        assertTrue(opts[1].needsMuxing)
        assertNotNull(opts[1].audioFormat)
        assertEquals("720p", opts[2].label)
    }
}
