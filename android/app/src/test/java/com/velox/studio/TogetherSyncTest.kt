package com.velox.studio

import com.velox.studio.core.LyricsEngine
import com.velox.studio.data.LibraryStore
import com.velox.studio.data.LibraryTrack
import com.velox.studio.player.PlayerController
import com.velox.studio.player.TogetherSyncClient
import com.velox.studio.ui.LibrarySortMode
import com.velox.studio.ui.sortLibraryTracks
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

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

    @Test
    fun generatesAndNormalizesVeloxFriendIdsCorrectly() {
        val id1 = LibraryStore.generateVeloxId()
        val id2 = LibraryStore.generateVeloxId()
        assertTrue(id1.matches(Regex("^VLX-[A-Z0-9]{6}$")))
        assertTrue(id2.matches(Regex("^VLX-[A-Z0-9]{6}$")))

        assertEquals("VLX-7K9M2Q", LibraryStore.normalizeVeloxId("vlx-7k9m2q"))
        assertEquals("VLX-7K9M2Q", LibraryStore.normalizeVeloxId(" 7k9m2q "))
        assertEquals("VLX-AB12CD", LibraryStore.normalizeVeloxId("VLX-AB 12 CD"))
        assertEquals("", LibraryStore.normalizeVeloxId("bad!"))
        assertEquals("", LibraryStore.normalizeVeloxId("12"))
    }

    @Test
    fun localFriendsListPersistsAtomicallyAndRejectsSelfOrInvalidIds() {
        val tempDir = Files.createTempDirectory("velox_friends_test").toFile()
        try {
            val store = LibraryStore(tempDir)
            val myId = store.settings.value.myVeloxId
            assertTrue(myId.matches(Regex("^VLX-[A-Z0-9]{6}$")))

            // Self-add must fail
            assertTrue(store.addFriend(myId, "Me").isFailure)

            // Invalid code must fail
            assertTrue(store.addFriend("!!invalid!!", "Bad").isFailure)

            // Valid friend add (without prefix, lowercase) must normalize and persist
            val friendCode = if (myId == "VLX-7K9M2Q") "VLX-8P4R3T" else "VLX-7K9M2Q"
            val rawSuffix = friendCode.removePrefix("VLX-").lowercase()
            val added = store.addFriend(rawSuffix, "Sevgilim")
            assertTrue(added.isSuccess)
            assertEquals(friendCode, added.getOrThrow().veloxId)
            assertEquals("Sevgilim", added.getOrThrow().nickname)
            assertEquals(1, store.friends.value.size)

            // Reload from disk to verify atomic persistence of both myVeloxId and friends
            val reloaded = LibraryStore(tempDir)
            assertEquals(myId, reloaded.settings.value.myVeloxId)
            assertEquals(1, reloaded.friends.value.size)
            assertEquals(friendCode, reloaded.friends.value.first().veloxId)
            assertEquals("Sevgilim", reloaded.friends.value.first().nickname)

            // Remove friend and confirm persistence
            reloaded.removeFriend(friendCode)
            assertEquals(0, reloaded.friends.value.size)
            val reloadedAfterRemove = LibraryStore(tempDir)
            assertEquals(0, reloadedAfterRemove.friends.value.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun localProfilePersistsAtomicallyAndSyncsDisplayName() {
        val tempDir = Files.createTempDirectory("velox_profile_test").toFile()
        try {
            val store = LibraryStore(tempDir)
            assertFalse(store.settings.value.profileCompleted)
            assertEquals("", store.settings.value.profileName)

            // Save local profile with extra whitespace
            store.updateProfile("  Kayra   Divrik  ", "  Gece sürüşü & rock  ")
            assertTrue(store.settings.value.profileCompleted)
            assertEquals("Kayra Divrik", store.settings.value.profileName)
            assertEquals("Gece sürüşü & rock", store.settings.value.profileBio)
            assertEquals("Kayra Divrik", store.settings.value.togetherDisplayName)

            // Reload from disk and verify 100% local atomic persistence
            val reloaded = LibraryStore(tempDir)
            assertTrue(reloaded.settings.value.profileCompleted)
            assertEquals("Kayra Divrik", reloaded.settings.value.profileName)
            assertEquals("Gece sürüşü & rock", reloaded.settings.value.profileBio)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun queueReorderUpdatesOrderAndCurrentIndexAccurately() {
        val tracks = (0..3).map { i ->
            LibraryTrack(
                id = "t$i",
                videoId = "vid0000000$i",
                title = "Track $i",
                artist = "Artist",
                durationSeconds = 180L,
                thumbnailUrl = ""
            )
        }

        // Move currently playing track (idx 1) down to idx 2
        val (q1, cur1) = PlayerController.reorderQueue(tracks, currentIndex = 1, fromIndex = 1, toIndex = 2)
        assertEquals(listOf("t0", "t2", "t1", "t3"), q1.map { it.id })
        assertEquals(2, cur1)

        // Move track after current (idx 3) above current (to idx 0) -> current shifts +1
        val (q2, cur2) = PlayerController.reorderQueue(q1, currentIndex = cur1, fromIndex = 3, toIndex = 0)
        assertEquals(listOf("t3", "t0", "t2", "t1"), q2.map { it.id })
        assertEquals(3, cur2)

        // Move track before current (idx 0) after current (to idx 3) -> current shifts -1
        val (q3, cur3) = PlayerController.reorderQueue(q2, currentIndex = cur2, fromIndex = 0, toIndex = 3)
        assertEquals(listOf("t0", "t2", "t1", "t3"), q3.map { it.id })
        assertEquals(2, cur3)

        // Out-of-bounds guard returns unchanged
        val (q4, cur4) = PlayerController.reorderQueue(q3, currentIndex = cur3, fromIndex = 0, toIndex = 99)
        assertEquals(q3, q4)
        assertEquals(cur3, cur4)
    }

    @Test
    fun librarySortModesOrderCleanTitlesAndArtistsCorrectly() {
        val t1 = LibraryTrack("1", "v1", "Nirvana - Smells Like Teen Spirit", "NirvanaVEVO", 200, "", addedAtEpochMs = 100L)
        val t2 = LibraryTrack("2", "v2", "Amy Winehouse - Back To Black", "AmyWinehouseVEVO", 240, "", addedAtEpochMs = 300L)
        val t3 = LibraryTrack("3", "v3", "Radiohead - Creep", "Radiohead", 230, "", addedAtEpochMs = 200L)

        assertEquals(listOf("2", "3", "1"), sortLibraryTracks(listOf(t1, t2, t3), LibrarySortMode.NEWEST).map { it.id })
        assertEquals(listOf("2", "3", "1"), sortLibraryTracks(listOf(t1, t2, t3), LibrarySortMode.TITLE_AZ).map { it.id })
        assertEquals(listOf("2", "1", "3"), sortLibraryTracks(listOf(t1, t2, t3), LibrarySortMode.ARTIST_AZ).map { it.id })
    }

    @Test
    fun clearNonMediaCachesPreservesOfflineAudioAndActiveCovers() {
        val tempDir = Files.createTempDirectory("velox_storage_test").toFile()
        val extraCache = Files.createTempDirectory("velox_extra_cache").toFile()
        try {
            val store = LibraryStore(tempDir)
            val audioFile = File(store.offlineAudioDir, "song1.m4a").apply { writeBytes(ByteArray(4096)) }
            val activeCover = File(store.coversDir, "active.jpg").apply { writeBytes(ByteArray(2048)) }
            val orphanCover = File(store.coversDir, "orphan.jpg").apply { writeBytes(ByteArray(1024)) }
            val stalePart = File(store.stagingDir, "broken.part").apply { writeBytes(ByteArray(3072)) }
            val coilCache = File(extraCache, "thumb_cache.bin").apply { writeBytes(ByteArray(5120)) }

            store.upsertTrack(
                LibraryTrack(
                    id = "s1",
                    videoId = "vid12345678",
                    title = "Spring",
                    artist = "Blender Studio",
                    durationSeconds = 180L,
                    thumbnailUrl = "",
                    localCoverPath = activeCover.absolutePath,
                    localMediaPath = audioFile.absolutePath
                )
            )

            val before = store.computeStorageSummary(listOf(extraCache))
            assertEquals(4096L, before.musicBytes)
            assertEquals(1, before.musicCount)
            assertTrue(before.cacheBytes >= 1024L + 3072L + 5120L)

            val freed = store.clearNonMediaCaches(listOf(extraCache))
            assertEquals(1024L + 3072L + 5120L, freed)
            assertTrue(audioFile.exists())
            assertTrue(activeCover.exists())
            assertFalse(orphanCover.exists())
            assertFalse(stalePart.exists())
            assertFalse(coilCache.exists())
        } finally {
            tempDir.deleteRecursively()
            extraCache.deleteRecursively()
        }
    }
}
