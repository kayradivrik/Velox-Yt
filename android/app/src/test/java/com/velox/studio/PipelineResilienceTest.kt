package com.velox.studio

import com.velox.studio.core.MediaDownloadEngine
import com.velox.studio.core.MediaFileValidator
import com.velox.studio.core.MediaTaggingService
import com.velox.studio.core.MediaValidationResult
import com.velox.studio.core.TagMetadata
import com.velox.studio.core.TagResult
import com.velox.studio.core.VeloxLog
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.DownloadState
import com.velox.studio.data.LibraryStore
import com.velox.studio.data.LibraryTrack
import com.velox.studio.data.PlaybackSnapshot
import com.velox.studio.player.PlayerController
import com.velox.studio.player.StreamHeaderRegistry
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PipelineResilienceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun batch20TrackPipelineSimulation_idempotency_untagged_corruptRejection_and_missingSkip() {
        val root = tempFolder.newFolder("velox_batch20")
        val store = LibraryStore(root)
        VeloxLog.clear()
        VeloxLog.init(store.logFile)

        val ytEngine = YouTubeEngine(OkHttpClient(), store.clientsCacheFile)

        // Validator rejects files containing "CORRUPT" marker or smaller than 1024 bytes
        val validator = object : MediaFileValidator {
            override fun verify(
                file: File,
                expectVideo: Boolean,
                expectedMinBytes: Long
            ): MediaValidationResult {
                if (!file.exists() || file.length() < expectedMinBytes) {
                    return MediaValidationResult(false, errorReason = "Truncated .part file")
                }
                val head = file.readBytes().take(16).toByteArray().toString(Charsets.UTF_8)
                if (head.startsWith("CORRUPT")) {
                    return MediaValidationResult(false, errorReason = "Corrupt container header")
                }
                return MediaValidationResult(
                    valid = true,
                    hasAudio = true,
                    hasVideo = expectVideo,
                    durationMs = 185_000L,
                    bitrateBps = 128_000,
                    sampleRateHz = 44_100
                )
            }
        }

        // Tagger simulates cover/MediaStore failure on tracks 13..15 without discarding files
        val tagger = object : MediaTaggingService {
            override fun tagAndPublish(mediaFile: File, metadata: TagMetadata): TagResult {
                val failTag = metadata.videoId in setOf("vid00000013", "vid00000014", "vid00000015")
                return if (failTag) {
                    TagResult(
                        coverPath = "",
                        mediaStoreUri = "",
                        isUntagged = true,
                        tagError = "Simulated cover HTTP 404"
                    )
                } else {
                    TagResult(
                        coverPath = File(store.coversDir, "${metadata.videoId}.jpg").absolutePath,
                        mediaStoreUri = "content://media/external/audio/media/${metadata.videoId}",
                        isUntagged = false
                    )
                }
            }
        }

        val engine = MediaDownloadEngine(ytEngine, store, validator, tagger)

        val validPayload = ByteArray(4096) { 0x41 }
        val corruptPayload = ("CORRUPT_PARTIAL_" + "X".repeat(2048)).toByteArray(Charsets.UTF_8)

        // Tracks 1..12: normal clean downloads -> verified, promoted, tagged
        for (i in 1..12) {
            val vid = "vid%08d".format(i)
            val part = File(store.stagingDir, "$vid.m4a.part").apply { writeBytes(validPayload) }
            val target = File(store.offlineAudioDir, "Track_${i}_$vid.m4a")
            val res = engine.verifyPromoteTagAndIndex(
                stagedPartFile = part,
                finalTargetFile = target,
                videoId = vid,
                title = "Track $i",
                artist = "Artist $i",
                durationSeconds = 185L,
                thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                qualityLabel = "M4A",
                isAudioOnly = true,
                ext = "m4a"
            )
            assertTrue("Track $i must succeed", res.isSuccess)
            assertTrue("Promoted target must exist", target.exists())
            assertFalse("Staging .part must be moved out", part.exists())
            assertFalse("Track $i should be cleanly tagged", res.getOrThrow().isUntagged)
        }

        // Tracks 13..15: valid audio, tagger fails -> MUST keep file & record as untagged!
        for (i in 13..15) {
            val vid = "vid%08d".format(i)
            val part = File(store.stagingDir, "$vid.m4a.part").apply { writeBytes(validPayload) }
            val target = File(store.offlineAudioDir, "Track_${i}_$vid.m4a")
            val res = engine.verifyPromoteTagAndIndex(
                stagedPartFile = part,
                finalTargetFile = target,
                videoId = vid,
                title = "Track $i",
                artist = "Artist $i",
                durationSeconds = 185L,
                thumbnailUrl = "",
                qualityLabel = "M4A",
                isAudioOnly = true,
                ext = "m4a"
            )
            assertTrue("Tag failure must NOT discard valid audio", res.isSuccess)
            assertTrue("Target file must still exist", target.exists())
            assertTrue("Track $i must be marked isUntagged", res.getOrThrow().isUntagged)
            assertTrue(res.getOrThrow().tagError.contains("404"))
        }

        // Tracks 16..18: corrupt/partial .part -> MUST be rejected & NEVER enter offline_audio/
        for (i in 16..18) {
            val vid = "vid%08d".format(i)
            val part = File(store.stagingDir, "$vid.m4a.part").apply { writeBytes(corruptPayload) }
            val target = File(store.offlineAudioDir, "Track_${i}_$vid.m4a")
            val res = engine.verifyPromoteTagAndIndex(
                stagedPartFile = part,
                finalTargetFile = target,
                videoId = vid,
                title = "Broken $i",
                artist = "Artist $i",
                durationSeconds = 185L,
                thumbnailUrl = "",
                qualityLabel = "M4A",
                isAudioOnly = true,
                ext = "m4a"
            )
            assertTrue("Corrupt .part must fail validation", res.isFailure)
            assertFalse("Corrupt file MUST NOT enter offline_audio", target.exists())
            assertFalse("Rejected .part should be cleaned up", part.exists())
        }

        // Tracks 19..20: duplicate videoIds already in index -> idempotent skip!
        val dup1Id = engine.enqueueQuickAudio("vid00000001", "Track 1", "Artist 1", "")
        val dup2Id = engine.enqueueQuickAudio("vid00000002", "Track 2", "Artist 2", "")
        val dupJobs = engine.jobs.value.filter { it.id == dup1Id || it.id == dup2Id }
        assertEquals(2, dupJobs.size)
        assertTrue(dupJobs.all { it.state == DownloadState.SKIPPED_DUPLICATE })

        // Verify totals in index: 15 valid tracks (12 tagged + 3 untagged), 0 corrupt tracks
        assertEquals(15, store.tracks.value.size)
        assertEquals(3, store.untaggedTracks().size)

        // Simulate user manually deleting Track 1 from storage -> reconcile marks `isMissing`
        val track1 = store.tracks.value.first { it.videoId == "vid00000001" }
        assertTrue(File(track1.localMediaPath).delete())
        val missingCount = store.reconcileIndexFiles()
        assertEquals(1, missingCount)
        assertEquals(1, store.missingTracks().size)

        // Verify player queue navigator skips missing track cleanly without crashing or looping
        val queue = store.tracks.value
        val missingIdx = queue.indexOfFirst { it.isMissing }
        assertTrue(missingIdx >= 0)
        val nextPlayable = PlayerController.findNextPlayableIndex(queue, missingIdx) { !it.isMissing }
        assertTrue(nextPlayable >= 0 && nextPlayable != missingIdx)
        assertFalse(queue[nextPlayable].isMissing)
    }

    @Test
    fun atomicJsonWriteAndBackupRecovery_survivesCorruptedPrimaryFile() {
        val root = tempFolder.newFolder("velox_atomic")
        val store1 = LibraryStore(root)

        val f1 = File(store1.offlineAudioDir, "a.m4a").apply { writeBytes(ByteArray(2048) { 1 }) }
        val f2 = File(store1.offlineAudioDir, "b.m4a").apply { writeBytes(ByteArray(2048) { 2 }) }

        // First write creates primary; second write creates .bak of first + updates primary
        store1.upsertTrack(
            LibraryTrack(
                id = "t1",
                videoId = "aaaaaaaaaaa",
                title = "First",
                artist = "A",
                durationSeconds = 120L,
                thumbnailUrl = "",
                localMediaPath = f1.absolutePath,
                fileSizeBytes = f1.length()
            )
        )
        store1.upsertTrack(
            LibraryTrack(
                id = "t2",
                videoId = "bbbbbbbbbbb",
                title = "Second",
                artist = "B",
                durationSeconds = 140L,
                thumbnailUrl = "",
                localMediaPath = f2.absolutePath,
                fileSizeBytes = f2.length()
            )
        )

        // Corrupt primary JSON as if power died mid-write
        val primary = File(root, "velox_library.json")
        primary.writeText("{ \"tracks\": [ BROKEN TRUNCATED JSON", Charsets.UTF_8)

        // Reloading store MUST recover from .bak without throwing or returning empty library
        val store2 = LibraryStore(root)
        assertTrue("Backup recovery must restore saved track(s)", store2.tracks.value.isNotEmpty())
        assertTrue(
            "Corrupt primary file should be quarantined",
            root.listFiles()?.any { it.name.startsWith("velox_library.json.corrupt.") } == true
        )
    }

    @Test
    fun playbackSnapshotPersistsQueueSeekVolumeAtomically() {
        val root = tempFolder.newFolder("velox_playback_snap")
        val store = LibraryStore(root)
        val track = LibraryTrack(
            id = "p1",
            videoId = "dQw4w9WgXcQ",
            title = "Snapshot Track",
            artist = "VELOX",
            durationSeconds = 212L,
            thumbnailUrl = ""
        )
        store.savePlaybackSnapshot(
            PlaybackSnapshot(
                queue = listOf(track),
                currentIndex = 0,
                positionMs = 142_500L,
                volume = 0.72f,
                shuffleEnabled = true,
                repeatMode = 2
            )
        )

        val loaded = store.loadPlaybackSnapshot()
        assertNotNull(loaded)
        assertEquals(1, loaded!!.queue.size)
        assertEquals(142_500L, loaded.positionMs)
        assertEquals(0.72f, loaded.volume, 0.001f)
        assertTrue(loaded.shuffleEnabled)
        assertEquals(2, loaded.repeatMode)
    }

    @Test
    fun exponentialBackoffIsBoundedAndLruProtectsActiveStream() {
        assertEquals(500L, YouTubeEngine.computeBackoffMs(0))
        assertEquals(1000L, YouTubeEngine.computeBackoffMs(1))
        assertEquals(2000L, YouTubeEngine.computeBackoffMs(2))
        assertEquals(5000L, YouTubeEngine.computeBackoffMs(10))

        StreamHeaderRegistry.clear()
        StreamHeaderRegistry.register("https://active.stream/0", "ActiveUA")
        for (i in 1..70) {
            // Keep touching the active stream so LRU never evicts it
            StreamHeaderRegistry.lookup("https://active.stream/0")
            StreamHeaderRegistry.register("https://other.stream/$i", "OtherUA/$i")
        }
        assertEquals("ActiveUA", StreamHeaderRegistry.lookup("https://active.stream/0"))
        assertTrue(StreamHeaderRegistry.size() <= 64)

        // Redirected googlevideo.com CDN hop with same ei & itag keeps exact User-Agent
        StreamHeaderRegistry.clear()
        val origUrl = "https://rr1---sn-abc.googlevideo.com/videoplayback?expire=999&ei=TEST_EI_123&itag=140&mime=audio%2Fmp4"
        val redirectedUrl = "https://rr4---sn-xyz.googlevideo.com/videoplayback?expire=999&ei=TEST_EI_123&itag=140&mime=audio/mp4"
        StreamHeaderRegistry.register(origUrl, "IOSProducerUA/1.0")
        assertEquals("IOSProducerUA/1.0", StreamHeaderRegistry.lookup(redirectedUrl))
        assertEquals("IOS_PRODUCER", YouTubeEngine.builtinProfiles().first().clientName)
    }
}
