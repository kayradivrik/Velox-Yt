package com.velox.studio

import com.velox.studio.data.EqPresetId
import com.velox.studio.data.LibraryStore
import com.velox.studio.data.LibraryTrack
import com.velox.studio.player.VeloxAudioEffects
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VipFeaturesAndStabilityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun listeningStatsAccumulatesRealPlaysAndSecondsAtomically() {
        val dir = tempFolder.newFolder("velox_stats")
        val store1 = LibraryStore(dir)

        val t1 = LibraryTrack("1", "vid00000001", "Song One", "Duman - Topic", 210L, "")
        val t2 = LibraryTrack("2", "vid00000002", "Song Two", "Ceza", 190L, "")

        store1.recordPlayStart(t1)
        store1.addListenedSeconds(t1, 180L)
        store1.recordPlayStart(t1)
        store1.addListenedSeconds(t1, 200L)
        store1.recordPlayStart(t2)
        store1.addListenedSeconds(t2, 95L)

        // Reload fresh instance to confirm atomic disk persistence
        val store2 = LibraryStore(dir)
        val stats = store2.stats.value
        assertEquals(3, stats.totalPlays)
        assertEquals(475L, stats.totalListenedSeconds)
        assertEquals(2, stats.trackStats["vid00000001"]?.playCount)
        assertEquals(380L, stats.trackStats["vid00000001"]?.listenedSeconds)
        // " - Topic" should be stripped cleanly
        assertEquals(380L, stats.artistSeconds["Duman"])
        assertEquals(2, stats.artistPlays["Duman"])
    }

    @Test
    fun backupExportAndIdempotentRestoreMergesWithoutDuplicatesOrDataLoss() {
        val dirA = tempFolder.newFolder("velox_backup_src")
        val src = LibraryStore(dirA)
        src.toggleLike("vid00000001")
        src.toggleLike("vid00000002")
        val pl = src.createPlaylist("Night Drive")
        src.addTrackToPlaylist(pl.id, "track_a")
        src.addTrackToPlaylist(pl.id, "track_b")
        src.recordPlayStart(LibraryTrack("track_a", "vid00000001", "Drive", "Artist", 200L, ""))

        val exportedJson = src.exportBackupJson()

        // Restore into a second store that already has 1 overlapping like and playlist
        val dirB = tempFolder.newFolder("velox_backup_dst")
        val dst = LibraryStore(dirB)
        dst.toggleLike("vid00000001")
        val existingPl = dst.createPlaylist("Night Drive")
        dst.addTrackToPlaylist(existingPl.id, "track_c")

        val res1 = dst.importBackupJson(exportedJson)
        assertTrue(res1.isSuccess)
        assertEquals(1, res1.getOrThrow().addedLikes) // only vid00000002 was new
        assertEquals(0, res1.getOrThrow().addedPlaylists) // merged into existing "Night Drive"
        assertEquals(setOf("vid00000001", "vid00000002"), dst.likedIds.value)
        assertEquals(1, dst.playlists.value.size)
        assertEquals(setOf("track_a", "track_b", "track_c"), dst.playlists.value.first().trackIds.toSet())

        // Re-importing same backup MUST be 100% idempotent
        val res2 = dst.importBackupJson(exportedJson)
        assertTrue(res2.isSuccess)
        assertEquals(0, res2.getOrThrow().addedLikes)
        assertEquals(0, res2.getOrThrow().addedPlaylists)

        // Corrupt backup JSON MUST fail safely without touching current library
        val badRes = dst.importBackupJson("{ broken json !!!")
        assertTrue(badRes.isFailure)
        assertEquals(2, dst.likedIds.value.size)
        assertEquals(1, dst.playlists.value.size)
    }

    @Test
    fun equalizerPresetsAndClampingAreAlwaysWithinSafeDspBounds() {
        for (preset in EqPresetId.entries) {
            val (bands, bass) = VeloxAudioEffects.presetCurveFor(preset)
            assertEquals("Preset $preset must have 5 bands", 5, bands.size)
            assertTrue(bands.all { it in -1500..1500 })
            assertTrue(bass in 0..1000)
        }
        assertEquals(-1500, VeloxAudioEffects.clampBandMb(-9999))
        assertEquals(1500, VeloxAudioEffects.clampBandMb(9999))
        assertEquals(0, VeloxAudioEffects.clampBassStrength(-50))
        assertEquals(1000, VeloxAudioEffects.clampBassStrength(2500))
    }

    @Test
    fun crossfadeGainCurveFadesSmoothlyWithinWindow() {
        assertEquals(1.0f, com.velox.studio.player.PlayerController.computeCrossfadeGain(10_000L, 5_000L), 0.001f)
        val mid = com.velox.studio.player.PlayerController.computeCrossfadeGain(2_500L, 5_000L)
        assertTrue("Mid-fade gain should be between 0.2 and 0.6", mid in 0.2f..0.6f)
        assertEquals(0.05f, com.velox.studio.player.PlayerController.computeCrossfadeGain(0L, 5_000L), 0.001f)
        assertEquals(1.0f, com.velox.studio.player.PlayerController.computeCrossfadeGain(1_000L, 0L), 0.001f)
    }
}
