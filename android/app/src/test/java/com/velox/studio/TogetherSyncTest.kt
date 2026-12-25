package com.velox.studio

import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.ExtractedMedia
import com.velox.studio.data.LibraryStore
import com.velox.studio.data.LibraryTrack
import com.velox.studio.data.StreamFormat
import com.velox.studio.player.PlayerController
import com.velox.studio.player.TogetherSyncClient
import com.velox.studio.player.YouTubeChunkedDataSource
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

    @Test
    fun videoPlaybackPlanPrefersHardwareH264AdaptivePairAndSupportsQualitySelection() {
        val audio = StreamFormat(140, "https://cdn/audio.m4a", "audio/mp4", "m4a", "", "mp4a", 0, 0, 0, 128_000L, 4_000_000L, false, true, "VeloxUA")
        val vp9_1080 = StreamFormat(248, "https://cdn/1080.webm", "video/webm", "webm", "vp9", "", 1920, 1080, 30, 2_500_000L, 20_000_000L, true, false, "VeloxUA")
        val avc_1080 = StreamFormat(137, "https://cdn/1080.mp4", "video/mp4", "mp4", "avc1.640028", "", 1920, 1080, 60, 4_000_000L, 30_000_000L, true, false, "VeloxUA")
        val avc_720 = StreamFormat(136, "https://cdn/720.mp4", "video/mp4", "mp4", "avc1.4d401f", "", 1280, 720, 30, 1_500_000L, 12_000_000L, true, false, "VeloxUA")
        val prog_360 = StreamFormat(18, "https://cdn/360.mp4", "video/mp4", "mp4", "avc1", "mp4a", 640, 360, 30, 600_000L, 5_000_000L, true, true, "VeloxUA")

        val media = ExtractedMedia(
            videoId = "dQw4w9WgXcQ",
            title = "Spring",
            author = "Blender Studio",
            durationSeconds = 464L,
            thumbnailUrl = "",
            sourceUrl = "https://youtu.be/dQw4w9WgXcQ",
            formats = listOf(audio, vp9_1080, avc_1080, avc_720, prog_360),
            qualityOptions = emptyList(),
            bestAudio = audio
        )

        val plan1080 = YouTubeEngine.selectVideoPlaybackPlan(media, preferredMaxHeight = 1080)!!
        assertEquals(1080, plan1080.height)
        assertEquals("H.264", plan1080.codecLabel)
        assertEquals("https://cdn/1080.mp4", plan1080.videoUrl)
        assertEquals("https://cdn/audio.m4a", plan1080.audioUrl)
        assertEquals(listOf(1080, 720, 360), plan1080.availableHeights)

        val plan720 = YouTubeEngine.selectVideoPlaybackPlan(media, preferredMaxHeight = 720)!!
        assertEquals(720, plan720.height)
        assertEquals("https://cdn/720.mp4", plan720.videoUrl)
        assertEquals("https://cdn/audio.m4a", plan720.audioUrl)

        // Progressive fallback when no audio-only stream exists
        val progOnly = media.copy(formats = listOf(prog_360), bestAudio = null)
        val planProg = YouTubeEngine.selectVideoPlaybackPlan(progOnly, preferredMaxHeight = 1080)!!
        assertEquals(360, planProg.height)
        assertEquals(null, planProg.audioUrl)
    }

    @Test
    fun chunkedDataSourceParsesClenAndSlices2MiBCorrectly() {
        val url = "https://rr3---sn-4g5e6nsz.googlevideo.com/videoplayback?expire=1799&itag=137&clen=5242880&mime=video/mp4"
        assertEquals(5_242_880L, YouTubeChunkedDataSource.extractClenFromUri(url))
        assertEquals(-1L, YouTubeChunkedDataSource.extractClenFromUri("https://example.com/video.mp4"))

        val chunk = 2L * 1024L * 1024L
        assertEquals(chunk, YouTubeChunkedDataSource.computeSliceLength(0L, 5_242_880L, chunk))
        assertEquals(chunk, YouTubeChunkedDataSource.computeSliceLength(chunk, 5_242_880L, chunk))
        assertEquals(1_048_576L, YouTubeChunkedDataSource.computeSliceLength(2 * chunk, 5_242_880L, chunk))
        assertEquals(0L, YouTubeChunkedDataSource.computeSliceLength(5_242_880L, 5_242_880L, chunk))
    }

    @Test
    fun musicClassifierSeparatesSongsFromGamingNewsAndLongVideos() {
        // Real non-music YouTube videos must be rejected from Music Discover & Autoplay
        assertFalse(YouTubeEngine.isLikelyMusicTrack("GÜROL'a Neden Hiçbir Şey Olmuyor? - Minecraft", "Gürol Çalışkan", 23 * 60 + 12))
        assertFalse(YouTubeEngine.isLikelyMusicTrack("KAYIP ARKADAŞIMI BULDUM - Minecraft", "Gürol Çalışkan", 23 * 60 + 12))
        assertFalse(YouTubeEngine.isLikelyMusicTrack("Merdan Yanardağ: Başı dik girdim başı dik çıktım!", "Tele3 Haber", 62 * 60 + 24))
        assertFalse(YouTubeEngine.isLikelyMusicTrack("I Tested AI Experiments!", "Topper Guild", 28 * 60 + 10))
        assertFalse(YouTubeEngine.isLikelyMusicTrack("SOMETHING IS WRONG WITH THESE BABIES...", "Lia", 27 * 60 + 28))
        assertFalse(YouTubeEngine.isLikelyMusicTrack("En Çok Dinlenen Şarkılar \\ Türkçe Pop Mix", "Müzik Kutusu", 50 * 60 + 40))
        assertFalse(YouTubeEngine.isLikelyMusicTrack("Quick Valorant Clip", "GamerChannel", 28L))

        // Real songs & music channels must always pass
        assertTrue(YouTubeEngine.isLikelyMusicTrack("Pilli Bebek - Bak", "Pilli Bebek", 4 * 60 + 10))
        assertTrue(YouTubeEngine.isLikelyMusicTrack("Kayra - Hikaye Bitti Çoktan", "Kayra", 3 * 60 + 45))
        assertTrue(YouTubeEngine.isLikelyMusicTrack("Prensesin Uykusuyum", "Redd - Topic", 4 * 60 + 26))
        assertTrue(YouTubeEngine.isLikelyMusicTrack("Nirvana - Smells Like Teen Spirit (Official Music Video)", "NirvanaVEVO", 5 * 60 + 1))
        assertTrue(YouTubeEngine.isLikelyMusicTrack("Metallica - Master of Puppets (Official Audio)", "Metallica", 8 * 60 + 36))
    }

    @Test
    fun storagePreCheckRejectsLowDiskAndAllowsHealthyDisk() {
        val mb = 1024L * 1024L
        // 500 MB free for 40 MB video -> OK (null error)
        assertEquals(null, com.velox.studio.core.MediaDownloadEngine.checkSufficientStorage(500L * mb, 40L * mb))
        // 30 MB free for 50 MB video -> Rejects cleanly before ENOSPC
        val err = com.velox.studio.core.MediaDownloadEngine.checkSufficientStorage(30L * mb, 50L * mb)
        assertTrue(err != null && err.contains("Insufficient storage"))
        // Unknown virtual FS (0 bytes reported) -> does not falsely block
        assertEquals(null, com.velox.studio.core.MediaDownloadEngine.checkSufficientStorage(0L, 50L * mb))
    }

    @Test
    fun softDeleteUndoRestoresTrackAndPlaylistsWhilePreservingDiskFile() {
        val tempDir = Files.createTempDirectory("velox_undo_test").toFile()
        try {
            val store = LibraryStore(tempDir)
            val audioFile = File(store.offlineAudioDir, "song_undo.m4a").apply { writeBytes(ByteArray(2048)) }
            val t1 = LibraryTrack("id1", "vid11111111", "Song One", "Artist", 200L, "", localMediaPath = audioFile.absolutePath)
            val t2 = LibraryTrack("id2", "vid22222222", "Song Two", "Artist", 210L, "")
            store.upsertTrack(t1)
            store.upsertTrack(t2)
            val pl = store.createPlaylist("Night Drive")
            store.addTrackToPlaylist(pl.id, t1.id)

            // 1. Detach for Undo -> removed from UI/playlists, physical file STILL preserved!
            val record = store.detachTrackForUndo(t1.id)!!
            assertTrue(store.tracks.value.none { it.id == t1.id })
            assertTrue(store.playlists.value.first().trackIds.isEmpty())
            assertTrue(audioFile.exists())

            // 2. Restore on Undo -> track and playlist membership return intact!
            store.restoreDetachedTrack(record)
            assertTrue(store.tracks.value.any { it.id == t1.id })
            assertTrue(store.playlists.value.first().trackIds.contains(t1.id))
            assertTrue(audioFile.exists())

            // 3. Finalize delete after window -> file removed cleanly
            store.detachTrackForUndo(t1.id)
            store.finalizeDeleteTrackFile(t1)
            assertFalse(audioFile.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun backupImportCreatesSafetySnapshotAndClearsActiveLyricsCache() {
        val tempDir = Files.createTempDirectory("velox_safety_test").toFile()
        try {
            val store = LibraryStore(tempDir)
            store.toggleLike("vidAAAAAAAA")
            val exported = store.exportBackupJson()

            // Oversized (>10MB) accidental file must fail cleanly without throwing OOM
            val oversized = "x".repeat(10 * 1024 * 1024 + 8)
            assertTrue(store.importBackupJson(oversized).isFailure)

            // Valid import writes automatic pre-import safety snapshot
            assertTrue(store.importBackupJson(exported).isSuccess)
            val safetyFile = File(tempDir, "velox_pre_import_safety.json")
            assertTrue(safetyFile.exists() && safetyFile.length() > 0L)

            // Active `lyrics/` folder is both counted in storage summary and cleared safely
            val lyricsDir = File(tempDir, "lyrics").apply { mkdirs() }
            val lrc = File(lyricsDir, "test.json").apply { writeBytes(ByteArray(4096)) }
            assertTrue(store.computeStorageSummary().cacheBytes >= 4096L)
            assertTrue(store.clearNonMediaCaches() >= 4096L)
            assertFalse(lrc.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
