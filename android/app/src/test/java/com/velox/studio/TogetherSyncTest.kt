package com.velox.studio

import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.UniversalMediaExtractor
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
        assertEquals("wss://sync.example.com/velox-sync", TogetherSyncClient.normalizeServerUrl("sync.example.com/velox-sync"))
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

    @Test
    fun universalExtractorDetectsAllPlatformsAndIsolatesExternalIds() {
        assertEquals(UniversalMediaExtractor.Platform.YOUTUBE, UniversalMediaExtractor.detectPlatform("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(UniversalMediaExtractor.Platform.YOUTUBE, UniversalMediaExtractor.detectPlatform("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals(UniversalMediaExtractor.Platform.SOUNDCLOUD, UniversalMediaExtractor.detectPlatform("https://soundcloud.com/artist/track-name"))
        assertEquals(UniversalMediaExtractor.Platform.BANDCAMP, UniversalMediaExtractor.detectPlatform("https://artist.bandcamp.com/track/underground"))
        assertEquals(UniversalMediaExtractor.Platform.TWITTER_X, UniversalMediaExtractor.detectPlatform("https://x.com/user/status/1823456789012345678"))
        assertEquals(UniversalMediaExtractor.Platform.REDDIT, UniversalMediaExtractor.detectPlatform("https://www.reddit.com/r/videos/comments/abc123/test/"))
        assertEquals(UniversalMediaExtractor.Platform.TIKTOK, UniversalMediaExtractor.detectPlatform("https://www.tiktok.com/@creator/video/7345678901234567890"))
        assertEquals(UniversalMediaExtractor.Platform.DIRECT_HLS, UniversalMediaExtractor.detectPlatform("https://cdn.example.com/live/master.m3u8?token=abc"))
        assertEquals(UniversalMediaExtractor.Platform.DIRECT_MEDIA, UniversalMediaExtractor.detectPlatform("https://cdn.example.com/clips/demo.mp4"))
        assertEquals(UniversalMediaExtractor.Platform.DIRECT_MEDIA, UniversalMediaExtractor.detectPlatform("https://cdn.example.com/audio/beat.m4a"))
        assertEquals(UniversalMediaExtractor.Platform.GENERIC_WEB, UniversalMediaExtractor.detectPlatform("https://example.org/watch/open-film"))

        // External stable IDs must never be 11 chars so YouTube /next Radio is never triggered accidentally
        assertTrue(UniversalMediaExtractor.stableId("sc", "https://soundcloud.com/a/b").length != 11)
        assertTrue(UniversalMediaExtractor.stableId("tw", "https://x.com/a/status/123").length != 11)
    }

    @Test
    fun universalExtractorParsesBandcampTwitterRedditWebAndHlsCleanly() {
        // 1. Bandcamp data-tralbum HTML
        val bcHtml = """
            <html><head><meta property="og:image" content="https://f4.bcbits.com/img/a123.jpg"></head>
            <body><script data-tralbum="{&quot;artist&quot;:&quot;Kayra&quot;,&quot;trackinfo&quot;:[{&quot;title&quot;:&quot;Mesela Yani&quot;,&quot;duration&quot;:215.4,&quot;file&quot;:{&quot;mp3-128&quot;:&quot;https://t4.bcbits.com/stream/abc.mp3&quot;}}]}"></script></body></html>
        """.trimIndent()
        val bc = UniversalMediaExtractor.parseBandcampTralbumHtml(bcHtml, "https://kayra.bandcamp.com/track/mesela-yani")!!
        assertEquals("Mesela Yani", bc.title)
        assertEquals("Kayra", bc.author)
        assertEquals(215L, bc.durationSeconds)
        assertEquals("https://t4.bcbits.com/stream/abc.mp3", bc.bestAudio?.url)

        // 2. X / Twitter fxtwitter JSON
        val twJson = """
            {"tweet":{"text":"Amazing launch clip https://t.co/xyz","author":{"name":"SpaceDev"},"media":{"videos":[{"thumbnail_url":"https://pbs.twimg.com/t.jpg","duration":42.0,"width":1920,"height":1080,"variants":[{"content_type":"video/mp4","bitrate":2176000,"url":"https://video.twimg.com/ext/1280x720/a.mp4"},{"content_type":"video/mp4","bitrate":832000,"url":"https://video.twimg.com/ext/640x360/b.mp4"}]}]}}}
        """.trimIndent()
        val tw = UniversalMediaExtractor.parseTwitterFxJson(twJson, "https://x.com/spacedev/status/1823456789012345678")!!
        assertEquals("Amazing launch clip", tw.title)
        assertEquals(2, tw.qualityOptions.size)
        assertEquals(720, tw.qualityOptions.first().height)

        // 3. Reddit JSON with separate DASH audio -> muxed option
        val rdJson = """
            [{"data":{"children":[{"data":{"title":"Cool Robot","subreddit_name_prefixed":"r/robotics","secure_media":{"reddit_video":{"fallback_url":"https://v.redd.it/abc/DASH_1080.mp4","width":1920,"height":1080,"duration":30,"bitrate_kbps":2400}}}}]}}]
        """.trimIndent()
        val rd = UniversalMediaExtractor.parseRedditJson(rdJson, "https://reddit.com/r/robotics/comments/1/cool", "https://v.redd.it/abc/CMAF_AUDIO_128.mp4")!!
        assertEquals("Cool Robot", rd.title)
        assertTrue(rd.qualityOptions.first().needsMuxing)
        assertEquals("https://v.redd.it/abc/CMAF_AUDIO_128.mp4", rd.bestAudio?.url)

        // 4. Generic Open Web og:video HTML
        val webHtml = """
            <html><head>
            <meta property="og:title" content="Open Documentary" />
            <meta property="og:video" content="/media/doc_720p.mp4" />
            </head><body></body></html>
        """.trimIndent()
        val web = UniversalMediaExtractor.parseGenericWebHtml(webHtml, "https://archive.example.org/films/doc")!!
        assertEquals("Open Documentary", web.title)
        assertEquals("https://archive.example.org/media/doc_720p.mp4", web.formats.first().url)

        // 5. HLS Master + Media Playlist parser
        val masterM3u8 = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080
            hd/index.m3u8
        """.trimIndent()
        val parsedMaster = UniversalMediaExtractor.parseHlsPlaylist(masterM3u8, "https://cdn.example.com/stream/master.m3u8")
        assertTrue(parsedMaster.isMaster)
        assertEquals(1080, parsedMaster.variants.first().height)
        assertEquals("https://cdn.example.com/stream/hd/index.m3u8", parsedMaster.variants.first().url)
    }

    @Test
    fun artistProfileExtractsCleanUniqueSimilarArtistsAndAudioMoodBoundsAreSafe() {
        val related = listOf(
            com.velox.studio.data.SearchItem("v1", "Song A", "Kayra - Topic", "3:40", 220, "https://img/1.jpg"),
            com.velox.studio.data.SearchItem("v2", "Song B", "FaraziVEVO", "3:10", 190, "https://img/2.jpg"),
            com.velox.studio.data.SearchItem("v3", "Song C", "Farazi - Topic", "3:20", 200, "https://img/3.jpg"),
            com.velox.studio.data.SearchItem("v4", "Song D", "Da Poet", "4:00", 240, "https://img/4.jpg"),
            com.velox.studio.data.SearchItem("v5", "Song E", "Various Artists", "3:00", 180, "https://img/5.jpg")
        )
        val sims = YouTubeEngine.extractRelatedArtistsFromTracks("Kayra", related, maxCount = 6)
        assertEquals(listOf("Farazi", "Da Poet"), sims.map { it.name })

        // Verify all Night / Slowed / Nightcore presets stay strictly inside Media3 safe bounds
        for (preset in com.velox.studio.data.AudioMoodPreset.entries) {
            assertTrue(preset.speed in 0.5f..2.0f)
            assertTrue(preset.pitch in 0.5f..2.0f)
        }
    }

    @Test
    fun playlistTextImporterParsesPlainM3uAndSpotifyCsvCleanly() {
        val plain = """
            1. Kayra - Mesela Yani 3:45
            2) Pilli Bebek - Bak
            • Nirvana - Smells Like Teen Spirit
            1. Kayra - Mesela Yani 3:45
        """.trimIndent()
        val parsedPlain = com.velox.studio.core.PlaylistTextImporter.parseTrackQueries(plain)
        assertEquals(
            listOf("Kayra - Mesela Yani", "Pilli Bebek - Bak", "Nirvana - Smells Like Teen Spirit"),
            parsedPlain
        )

        val m3u = """
            #EXTM3U
            #EXTINF:215,Redd - Prensesin Uykusuyum
            /music/redd.mp3
            #EXTINF:190,Duman - Senden Daha Güzel
            /music/duman.mp3
        """.trimIndent()
        assertEquals(
            listOf("Redd - Prensesin Uykusuyum", "Duman - Senden Daha Güzel"),
            com.velox.studio.core.PlaylistTextImporter.parseTrackQueries(m3u)
        )

        val csv = """
            Track URI,Track Name,Artist Name(s),Album Name
            spotify:track:1,"Back To Black","Amy Winehouse","Back To Black"
            spotify:track:2,"Creep","Radiohead","Pablo Honey"
        """.trimIndent()
        assertEquals(
            listOf("Amy Winehouse - Back To Black", "Radiohead - Creep"),
            com.velox.studio.core.PlaylistTextImporter.parseTrackQueries(csv)
        )
    }

    @Test
    fun videoChaptersAndSponsorBlockParsersHandleTimestampsAndSegments() {
        val desc = """
            Welcome to the video!
            0:00 Giriş
            02:30 - Kurulum & Ayarlar
            1:05:10 Final Değerlendirme
            Thanks for watching
        """.trimIndent()
        val chapters = com.velox.studio.core.VideoChaptersAndSponsor.parseDescriptionChapters(desc, durationSeconds = 4500L)
        assertEquals(3, chapters.size)
        assertEquals("Giriş", chapters[0].title)
        assertEquals(150_000L, chapters[1].startMs)
        assertEquals(3_910_000L, chapters[2].startMs)
        assertEquals("Kurulum & Ayarlar", com.velox.studio.core.VideoChaptersAndSponsor.activeChapterAt(chapters, 200_000L)?.title)

        val sbJson = """
            [{"category":"sponsor","segment":[30.5,75.0]},{"category":"intro","segment":[0.0,12.2]}]
        """.trimIndent()
        val segs = com.velox.studio.core.VideoChaptersAndSponsor.parseSponsorSegmentsJson(sbJson)
        assertEquals(2, segs.size)
        assertEquals("intro", segs[0].category)
        assertEquals(30_500L, segs[1].startMs)
        assertEquals(75_000L, segs[1].endMs)
    }

    @Test
    fun togetherReconnectBackoffCapsSmoothlyAndGuardsReconnectingControl() {
        assertEquals(1_000L, TogetherSyncClient.computeReconnectDelayMs(1))
        assertEquals(2_000L, TogetherSyncClient.computeReconnectDelayMs(2))
        assertEquals(4_000L, TogetherSyncClient.computeReconnectDelayMs(3))
        assertEquals(8_000L, TogetherSyncClient.computeReconnectDelayMs(4))
        assertEquals(12_000L, TogetherSyncClient.computeReconnectDelayMs(5))
        assertEquals(15_000L, TogetherSyncClient.computeReconnectDelayMs(6))
        assertEquals(15_000L, TogetherSyncClient.computeReconnectDelayMs(20))

        val activeHost = com.velox.studio.player.TogetherUiState(
            connectionState = com.velox.studio.player.TogetherConnectionState.IN_ROOM,
            isReconnecting = false,
            roomCode = "482910",
            myClientId = "c1",
            hostId = "c1"
        )
        assertTrue(activeHost.isInRoom)
        assertTrue(activeHost.isHost)
        assertTrue(activeHost.canControlPlayback)

        // While socket is reconnecting, UI stays in room but playback broadcast pauses until REJOIN finishes
        val reconnectingHost = activeHost.copy(isReconnecting = true)
        assertTrue(reconnectingHost.isInRoom)
        assertFalse(reconnectingHost.canControlPlayback)
    }

    @Test
    fun jamInviteLinksBuildAndParseCleanlyWithoutSecrets() {
        val link = TogetherSyncClient.buildJamInviteUrl("wss://sync.example.com/velox-sync", "482910")
        assertEquals("https://sync.example.com/velox-sync/join/482910", link)

        val parsedHttp = TogetherSyncClient.parseJamInviteUri("Gel birlikte dinleyelim: $link")
        assertEquals("482910", parsedHttp?.roomCode)
        assertEquals("wss://sync.example.com/velox-sync", parsedHttp?.serverUrl)

        val parsedScheme = TogetherSyncClient.parseJamInviteUri(
            "velox://jam?room=918273&server=wss%3A%2F%2Fsync.example.com%2Fvelox-sync"
        )
        assertEquals("918273", parsedScheme?.roomCode)
        assertEquals("wss://sync.example.com/velox-sync", parsedScheme?.serverUrl)

        assertEquals(null, TogetherSyncClient.parseJamInviteUri("https://youtube.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun audioPllSyncCorrectionLocksSub55msNudgesMicroDriftAndHardSeeksLargeGaps() {
        // Inside +-55ms deadzone: locked at 1.0x, zero hard seek
        val locked = TogetherSyncClient.computeSyncCorrection(localPosMs = 30_000L, expectedPosMs = 30_040L, isPlaying = true)
        assertEquals(null, locked.hardSeekToMs)
        assertEquals(1.0f, locked.targetSpeed, 0.001f)

        // Behind by 260ms: gentle speedup (1.02x..1.05x), zero hard seek glitch!
        val behind = TogetherSyncClient.computeSyncCorrection(localPosMs = 30_000L, expectedPosMs = 30_260L, isPlaying = true)
        assertEquals(null, behind.hardSeekToMs)
        assertTrue(behind.targetSpeed in 1.015f..1.055f)

        // Ahead by 260ms: gentle slowdown (0.95x..0.985x), zero hard seek glitch!
        val ahead = TogetherSyncClient.computeSyncCorrection(localPosMs = 30_260L, expectedPosMs = 30_000L, isPlaying = true)
        assertEquals(null, ahead.hardSeekToMs)
        assertTrue(ahead.targetSpeed in 0.945f..0.985f)

        // Large jump (>650ms): instant hard seek with +60ms audio pipeline lead compensation!
        val jump = TogetherSyncClient.computeSyncCorrection(localPosMs = 10_000L, expectedPosMs = 45_000L, isPlaying = true)
        assertEquals(45_000L + TogetherSyncClient.AUDIO_PIPELINE_LEAD_MS, jump.hardSeekToMs)
        assertEquals(1.0f, jump.targetSpeed, 0.001f)

        // Paused drift > 200ms seeks without lead compensation
        val paused = TogetherSyncClient.computeSyncCorrection(localPosMs = 10_000L, expectedPosMs = 10_500L, isPlaying = false)
        assertEquals(10_500L, paused.hardSeekToMs)

        // Heartbeat with 1.4s behind or 1.9s ahead must NEVER hard-rewind/seek; uses smooth PLL nudge!
        val hbBehind = TogetherSyncClient.computeSyncCorrection(
            localPosMs = 30_000L,
            expectedPosMs = 31_400L,
            isPlaying = true,
            isHeartbeat = true
        )
        assertEquals(null, hbBehind.hardSeekToMs)
        assertTrue(hbBehind.targetSpeed in 1.02f..1.065f)

        val hbAhead = TogetherSyncClient.computeSyncCorrection(
            localPosMs = 31_900L,
            expectedPosMs = 30_000L,
            isPlaying = true,
            isHeartbeat = true
        )
        assertEquals(null, hbAhead.hardSeekToMs)
        assertTrue(hbAhead.targetSpeed in 0.935f..0.98f)

        // Heartbeat > 2.5s ahead finally hard-seeks
        val hbFarAhead = TogetherSyncClient.computeSyncCorrection(
            localPosMs = 33_000L,
            expectedPosMs = 30_000L,
            isPlaying = true,
            isHeartbeat = true
        )
        assertEquals(30_000L + TogetherSyncClient.AUDIO_PIPELINE_LEAD_MS, hbFarAhead.hardSeekToMs)
    }

    @Test
    fun singleHeartbeatAuthorityAndReconnectNonLockingGuardsWork() {
        val hostOpenControl = com.velox.studio.player.TogetherUiState(
            connectionState = com.velox.studio.player.TogetherConnectionState.IN_ROOM,
            isReconnecting = false,
            roomCode = "482910",
            myClientId = "host1",
            hostId = "host1",
            hostOnlyControl = false
        )
        val guestOpenControl = hostOpenControl.copy(myClientId = "guest1")
        val guestLocked = guestOpenControl.copy(hostOnlyControl = true)
        val hostReconnecting = hostOpenControl.copy(isReconnecting = true, hostOnlyControl = true)

        // Only Host emits periodic heartbeats, even when everyone can control!
        assertTrue(hostOpenControl.canSendHeartbeat)
        assertFalse(guestOpenControl.canSendHeartbeat)
        assertTrue(guestOpenControl.canControlPlayback)

        // Host must NEVER be locked out from tapping a new song during a brief reconnect blip!
        assertFalse(hostReconnecting.isLockedByHostOnly)
        assertFalse(guestOpenControl.isLockedByHostOnly)
        assertTrue(guestLocked.isLockedByHostOnly)
    }

    @Test
    fun tasteProfileEngineBlendsMultiSignalHistoryAndCapsArtistRepetition() {
        val recent = listOf(
            LibraryTrack(id = "r1", videoId = "vidRecent01", title = "One Off Song", artist = "RandomArtist", durationSeconds = 200L, thumbnailUrl = ""),
            LibraryTrack(id = "r2", videoId = "vidKayra001", title = "Mesela Yani", artist = "Kayra", durationSeconds = 218L, thumbnailUrl = "")
        )
        val lib = listOf(
            LibraryTrack(id = "l1", videoId = "vidRedd0001", title = "Prensesin Uykusuyum", artist = "Redd", durationSeconds = 215L, thumbnailUrl = "")
        )
        val stats = com.velox.studio.data.ListeningStats(
            totalPlays = 50,
            totalListenedSeconds = 9000L,
            trackStats = mapOf(
                "vidKayra001" to com.velox.studio.data.TrackStatEntry("vidKayra001", "Mesela Yani", "Kayra", playCount = 25, listenedSeconds = 4500L),
                "vidRedd0001" to com.velox.studio.data.TrackStatEntry("vidRedd0001", "Prensesin Uykusuyum", "Redd", playCount = 18, listenedSeconds = 3200L)
            ),
            artistSeconds = mapOf("Kayra" to 4500L, "Redd" to 3200L),
            artistPlays = mapOf("Kayra" to 25, "Redd" to 18)
        )
        val profile = com.velox.studio.core.TasteProfileEngine.buildProfile(
            recentlyPlayed = recent,
            libraryTracks = lib,
            likedIds = setOf("vidKayra001", "vidRedd0001"),
            playlists = emptyList(),
            stats = stats,
            refreshNonce = 0,
            maxSeeds = 3
        )
        // Must pick diverse seeds across distinct artists (not just the 1 random recent click!)
        assertEquals(3, profile.seeds.size)
        assertTrue(profile.topArtistDisplayNames.first() == "Kayra")

        // Candidate pools: 4 songs by Kayra + 2 consensus hits by Farazi + 1 by Duman
        val pool1 = listOf(
            com.velox.studio.data.SearchItem("vidCand0001", "Track 1", "Kayra", "3:20", 200L, ""),
            com.velox.studio.data.SearchItem("vidCand0002", "Track 2", "Kayra", "3:20", 200L, ""),
            com.velox.studio.data.SearchItem("vidCand0003", "Track 3", "Kayra", "3:20", 200L, ""),
            com.velox.studio.data.SearchItem("vidConsen01", "Tortu", "Farazi", "4:00", 240L, "")
        )
        val pool2 = listOf(
            com.velox.studio.data.SearchItem("vidConsen01", "Tortu", "Farazi", "4:00", 240L, ""),
            com.velox.studio.data.SearchItem("vidDuman001", "Senden Daha Güzel", "Duman", "3:30", 210L, "")
        )
        val blended = com.velox.studio.core.TasteProfileEngine.rankAndBlend(
            seedPools = listOf(pool1, pool2),
            profile = profile,
            maxPerArtist = 2,
            limit = 4
        )
        assertEquals(4, blended.size)
        // Diversity cap: at most 2 songs from Kayra in top 4!
        assertTrue(blended.count { it.artist == "Kayra" } <= 2)
        // Co-occurrence consensus hit ("Tortu") must be included near the top!
        assertTrue(blended.any { it.videoId == "vidConsen01" })
    }

    @Test
    fun playlistTextImporterImportsAllM3uPathsWithoutExtInf() {
        val m3u = """
            #EXTM3U
            /music/Kayra - Mesela Yani.mp3
            /music/Redd - Nefes Bile Almadan.m4a
            /music/Duman - Kufi.flac
        """.trimIndent()
        assertEquals(
            listOf("Kayra - Mesela Yani", "Redd - Nefes Bile Almadan", "Duman - Kufi"),
            com.velox.studio.core.PlaylistTextImporter.parseTrackQueries(m3u)
        )
    }

    @Test
    fun richProfileCustomizationPersistsStatusBadgeAndRingColorSafely() {
        val tempDir = Files.createTempDirectory("velox_rich_profile_test").toFile()
        try {
            val store = LibraryStore(tempDir)
            store.updateProfile(
                name = "Hazal",
                bio = "Gece müzikleri",
                statusBadge = "Birlikte",
                avatarRingHex = "#ef253a",
                markCompleted = true
            )
            assertEquals("Hazal", store.settings.value.profileName)
            assertEquals("Birlikte", store.settings.value.profileStatusBadge)
            assertEquals("#EF253A", store.settings.value.profileAvatarRingHex)

            // Invalid hex must be sanitized to empty string
            store.updateProfile(
                name = "Hazal",
                bio = "Gece müzikleri",
                statusBadge = "Birlikte",
                avatarRingHex = "not-a-color",
                markCompleted = true
            )
            assertEquals("", store.settings.value.profileAvatarRingHex)

            // Re-save valid hex and reload from disk
            store.updateProfile(
                name = "Hazal",
                bio = "Gece müzikleri",
                statusBadge = "Dinlemede",
                avatarRingHex = "#22C55E",
                markCompleted = true
            )
            val reloaded = LibraryStore(tempDir)
            assertEquals("Dinlemede", reloaded.settings.value.profileStatusBadge)
            assertEquals("#22C55E", reloaded.settings.value.profileAvatarRingHex)
            assertTrue(reloaded.settings.value.profileCompleted)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
