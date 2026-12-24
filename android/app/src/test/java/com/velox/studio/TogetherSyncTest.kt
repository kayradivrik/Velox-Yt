package com.velox.studio

import com.velox.studio.core.LyricsEngine
import com.velox.studio.player.TogetherSyncClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TogetherSyncTest {

    @Test
    fun cleansVevoCamelCaseAndRedundantArtistPrefixesLikeSpotify() {
        val (t1, a1) = LyricsEngine.cleanDisplayMetadata(
            "Nirvana - Smells Like Teen Spirit (Official Music Video)",
            "NirvanaVEVO"
        )
        assertEquals("Smells Like Teen Spirit", t1)
        assertEquals("Nirvana", a1)

        val (t2, a2) = LyricsEngine.cleanDisplayMetadata(
            "Amy Winehouse - Back To Black",
            "AmyWinehouseVEVO"
        )
        assertEquals("Back To Black", t2)
        assertEquals("Amy Winehouse", a2)

        val (t3, a3) = LyricsEngine.cleanDisplayMetadata(
            "Gotye - Somebody That I Used To Know (feat. Kimbra)",
            "TheEchelonProject"
        )
        assertEquals("Somebody That I Used To Know", t3)
        assertEquals("Gotye", a3)

        assertEquals("Imagine Dragons", LyricsEngine.cleanArtistName("ImagineDragonsVEVO"))
        assertEquals("Redd", LyricsEngine.cleanArtistName("Redd - Topic"))
    }

    @Test
    fun ntpClockOffsetAndDriftProjectionAreAccurate() {
        // Client sends PING at t0=1000, receives PONG at t1=1060 (RTT=60ms) with serverTime=2030
        // Midpoint client time = 1030, so server is +1000ms ahead of client clock
        val (rtt, offset) = TogetherSyncClient.computeClockOffset(
            t0Ms = 1000L,
            t1Ms = 1060L,
            serverTimeMs = 2030L
        )
        assertEquals(60L, rtt)
        assertEquals(1000L, offset)

        // Track was at 30_000ms at serverTime=2030; 500ms later localNow=1530 -> estServerNow=2530 -> pos=30_500ms
        val expected = TogetherSyncClient.computeExpectedPositionMs(
            basePosMs = 30_000L,
            isPlaying = true,
            updatedAtServerTimeMs = 2030L,
            localNowMs = 1530L,
            clockOffsetMs = offset
        )
        assertEquals(30_500L, expected)

        // Paused track must NOT advance position
        val pausedPos = TogetherSyncClient.computeExpectedPositionMs(
            basePosMs = 30_000L,
            isPlaying = false,
            updatedAtServerTimeMs = 2030L,
            localNowMs = 5530L,
            clockOffsetMs = offset
        )
        assertEquals(30_000L, pausedPos)

        // Drift <= 400ms must not cause stutter; > 400ms triggers correction
        assertFalse(TogetherSyncClient.shouldCorrectDrift(30_250L, 30_500L))
        assertTrue(TogetherSyncClient.shouldCorrectDrift(29_800L, 30_500L))
    }

    @Test
    fun normalizesWebSocketServerUrlsCleanly() {
        assertEquals("ws://1.2.3.4:8765", TogetherSyncClient.normalizeServerUrl("1.2.3.4:8765"))
        assertEquals("wss://sync.example.com", TogetherSyncClient.normalizeServerUrl("https://sync.example.com/"))
        assertEquals("ws://10.0.0.2:8765", TogetherSyncClient.normalizeServerUrl("http://10.0.0.2:8765/"))
        assertEquals("wss://sync.example.com", TogetherSyncClient.normalizeServerUrl("wss://sync.example.com"))
    }
}
