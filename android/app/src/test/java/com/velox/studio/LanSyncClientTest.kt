package com.velox.studio

import com.velox.studio.core.LanSyncClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanSyncClientTest {

    @Test
    fun parseHostAndPort_handlesBareIpAndCustomPortAndScheme() {
        assertEquals("192.168.1.42" to 48721, LanSyncClient.parseHostAndPort("192.168.1.42"))
        assertEquals("192.168.1.42" to 48721, LanSyncClient.parseHostAndPort(" 192.168.1.42:48721 "))
        assertEquals("10.0.0.15" to 50000, LanSyncClient.parseHostAndPort("http://10.0.0.15:50000/api/ping"))
        assertEquals("192.168.0.7" to 48721, LanSyncClient.parseHostAndPort("https://192.168.0.7/"))
    }

    @Test
    fun isPrivateLanHost_allowsOnlyRfc1918AndLoopback() {
        assertTrue(LanSyncClient.isPrivateLanHost("192.168.1.50"))
        assertTrue(LanSyncClient.isPrivateLanHost("10.0.0.2"))
        assertTrue(LanSyncClient.isPrivateLanHost("172.20.10.3"))
        assertTrue(LanSyncClient.isPrivateLanHost("127.0.0.1"))
        assertTrue(LanSyncClient.isPrivateLanHost("localhost"))
        assertFalse(LanSyncClient.isPrivateLanHost("8.8.8.8"))
        assertFalse(LanSyncClient.isPrivateLanHost("172.32.0.1"))
        assertFalse(LanSyncClient.isPrivateLanHost("evil.example.com"))
    }

    @Test
    fun sanitizeSafeFilename_blocksPathTraversalAndPreservesVaults() {
        assertEquals("passwd", LanSyncClient.sanitizeSafeFilename("../../etc/passwd"))
        assertEquals("secret.kdbx", LanSyncClient.sanitizeSafeFilename("C:\\Users\\test\\secret.kdbx"))
        assertEquals("fallback.bin", LanSyncClient.sanitizeSafeFilename("..", "fallback.bin"))
        assertEquals("hidden.txt", LanSyncClient.sanitizeSafeFilename("...hidden.txt"))
    }

    @Test
    fun sha256Hex_matchesStandardVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            LanSyncClient.sha256Hex("abc".toByteArray(Charsets.UTF_8))
        )
    }

    @Test
    fun parseConnectState_parsesPcPlaybackTelemetryCleanly() {
        val raw = """
            {
              "ok": true,
              "host": "KAYRA-PC",
              "has_track": true,
              "is_playing": true,
              "position_ms": 134500,
              "duration_ms": 218000,
              "volume": 0.82,
              "shuffle": true,
              "repeat": 2,
              "track_id": "yt_abc12345678",
              "video_id": "abc12345678",
              "title": "Mesela Yani",
              "artist": "Kayra",
              "queue_size": 12
            }
        """.trimIndent()
        val st = LanSyncClient.parseConnectState(raw)
        assertEquals("KAYRA-PC", st.hostName)
        assertTrue(st.hasTrack)
        assertTrue(st.isPlaying)
        assertEquals(134500L, st.positionMs)
        assertEquals(218000L, st.durationMs)
        assertEquals(0.82f, st.volume, 0.001f)
        assertTrue(st.shuffle)
        assertEquals(2, st.repeat)
        assertEquals("abc12345678", st.videoId)
        assertEquals("Mesela Yani", st.title)
        assertEquals("Kayra", st.artist)
        assertEquals(12, st.queueSize)
    }
}
