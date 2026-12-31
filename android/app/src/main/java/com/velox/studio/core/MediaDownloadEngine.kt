package com.velox.studio.core

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.velox.studio.data.AtomicFiles
import com.velox.studio.data.DownloadJob
import com.velox.studio.data.DownloadState
import com.velox.studio.data.ExtractedMedia
import com.velox.studio.data.LibraryStore
import com.velox.studio.data.LibraryTrack
import com.velox.studio.data.QualityOption
import com.velox.studio.data.StreamFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * Separated Downloader & Muxer Worker Engine.
 * Hardening invariants:
 * 1. Idempotent queue: checks active jobs AND LibraryStore index before downloading.
 * 2. Strict `.part` staging: partial/in-progress files NEVER enter offline_audio/ or offline_video/.
 * 3. Mandatory MediaValidator verification before atomic `.part` -> final promotion.
 * 4. Bounded retry with exponential backoff on transient network / 429 / 5xx errors, plus 403 URL refresh.
 * 5. Resilient tagging via separated MediaTaggingService: tag/cover failures mark track `isUntagged`
 *    and log cleanly without discarding the verified media file.
 */
class MediaDownloadEngine(
    private val ytEngine: YouTubeEngine,
    private val libraryStore: LibraryStore,
    private val validator: MediaFileValidator,
    private val tagger: MediaTaggingService
) {
    constructor(
        context: Context,
        ytEngine: YouTubeEngine,
        libraryStore: LibraryStore
    ) : this(
        ytEngine = ytEngine,
        libraryStore = libraryStore,
        validator = AndroidMediaFileValidator(),
        tagger = AndroidMediaTagger(context, ytEngine.httpClient, libraryStore.coversDir)
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _jobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val jobs: StateFlow<List<DownloadJob>> = _jobs.asStateFlow()

    companion object {
        private const val CHUNK_SIZE_BYTES = 9L * 1024L * 1024L // 9 MiB adaptive YouTube CDN chunks
        private const val RANGE_PACING_MS = 150L
        private const val MAX_CHUNK_RETRIES = 3
        private const val MAX_403_REFRESHES = 3
        private const val MIN_FREE_SPACE_HEADROOM_BYTES = 24L * 1024L * 1024L // 24 MiB safety cushion

        /** Returns null when sufficient storage is available, or a descriptive error message when low. */
        fun checkSufficientStorage(usableBytes: Long, requiredBytes: Long): String? {
            if (usableBytes <= 0L) return null // Unknown/virtual FS: don't block falsely
            val needed = requiredBytes.coerceAtLeast(0L) + MIN_FREE_SPACE_HEADROOM_BYTES
            if (usableBytes < needed) {
                val availMb = usableBytes / (1024L * 1024L)
                val needMb = needed / (1024L * 1024L)
                return "Insufficient storage (${availMb} MB free, ~${needMb} MB required)"
            }
            return null
        }
    }

    /**
     * Removes orphaned `.part` files left over from a hard crash/power loss on startup.
     */
    fun sweepStalePartFiles(): Int {
        var cleaned = 0
        val dir = libraryStore.stagingDir
        val files = dir.listFiles() ?: return 0
        for (f in files) {
            if (f.name.endsWith(".part") && activeJobs.isEmpty()) {
                try {
                    if (f.delete()) cleaned++
                } catch (t: Throwable) {
                    VeloxLog.warn("Downloader", "Could not sweep stale part ${f.name}", "SWEEP_WARN", t)
                }
            }
        }
        if (cleaned > 0) {
            VeloxLog.info("Downloader", "Cleaned $cleaned stale .part staging file(s)", "SWEEP_OK")
        }
        return cleaned
    }

    fun enqueueQuickAudio(
        videoId: String,
        title: String,
        artist: String,
        thumbnailUrl: String
    ): String {
        // 1. Idempotency check against active in-flight jobs
        findActiveJob(videoId, isAudioOnly = true)?.let { return it.id }

        // 2. Idempotency check against verified local library index
        val alreadyIndexed = libraryStore.findExistingTrack(videoId, isVideo = false)
        if (alreadyIndexed != null) {
            return recordSkippedDuplicate(alreadyIndexed, isAudioOnly = true)
        }

        val jobId = UUID.randomUUID().toString()
        val initial = DownloadJob(
            id = jobId,
            videoId = videoId,
            title = title,
            artist = artist,
            thumbnailUrl = thumbnailUrl,
            qualityLabel = "M4A",
            isAudioOnly = true,
            state = DownloadState.EXTRACTING
        )
        addJob(initial)

        activeJobs[jobId] = scope.launch {
            try {
                val media = ytEngine.extract(videoId).getOrThrow()
                val opt = media.qualityOptions.firstOrNull { it.isAudioOnly }
                    ?: error("No audio stream found for $videoId")
                executeDownload(jobId, media, opt)
            } catch (ce: CancellationException) {
                VeloxLog.info("Downloader", "Cancelled audio job $videoId", "DL_CANCEL")
                updateJob(jobId) { it.copy(state = DownloadState.CANCELLED, speedBps = 0.0) }
            } catch (t: Throwable) {
                VeloxLog.error("Downloader", "Quick audio failed for $videoId", "DL_FAIL", t)
                updateJob(jobId) {
                    it.copy(
                        state = DownloadState.FAILED,
                        speedBps = 0.0,
                        errorMessage = t.message ?: "Download failed"
                    )
                }
            } finally {
                activeJobs.remove(jobId)
            }
        }
        return jobId
    }

    fun enqueueOption(media: ExtractedMedia, option: QualityOption): String {
        // 1. Idempotency check against active in-flight jobs
        findActiveJob(media.videoId, isAudioOnly = option.isAudioOnly)?.let { return it.id }

        // 2. Idempotency check against verified local library index
        val alreadyIndexed = libraryStore.findExistingTrack(media.videoId, isVideo = !option.isAudioOnly)
        if (alreadyIndexed != null) {
            return recordSkippedDuplicate(alreadyIndexed, isAudioOnly = option.isAudioOnly)
        }

        val jobId = UUID.randomUUID().toString()
        val initial = DownloadJob(
            id = jobId,
            videoId = media.videoId,
            title = media.title,
            artist = media.author,
            thumbnailUrl = media.thumbnailUrl,
            qualityLabel = option.label,
            isAudioOnly = option.isAudioOnly,
            state = DownloadState.DOWNLOADING,
            totalBytes = option.estimatedBytes
        )
        addJob(initial)

        activeJobs[jobId] = scope.launch {
            try {
                executeDownload(jobId, media, option)
            } catch (ce: CancellationException) {
                VeloxLog.info("Downloader", "Cancelled job ${media.videoId}", "DL_CANCEL")
                updateJob(jobId) { it.copy(state = DownloadState.CANCELLED, speedBps = 0.0) }
            } catch (t: Throwable) {
                VeloxLog.error("Downloader", "Download failed for ${media.videoId}", "DL_FAIL", t)
                updateJob(jobId) {
                    it.copy(
                        state = DownloadState.FAILED,
                        speedBps = 0.0,
                        errorMessage = t.message ?: "Download failed"
                    )
                }
            } finally {
                activeJobs.remove(jobId)
            }
        }
        return jobId
    }

    /**
     * Pure pipeline finalization step: verifies staged `.part` file, atomically promotes it to the
     * target folder, runs MediaTaggingService (preserving file as `isUntagged` if tagging fails),
     * and commits the track into LibraryStore. Directly testable in batch simulations.
     */
    fun verifyPromoteTagAndIndex(
        stagedPartFile: File,
        finalTargetFile: File,
        videoId: String,
        title: String,
        artist: String,
        durationSeconds: Long,
        thumbnailUrl: String,
        qualityLabel: String,
        isAudioOnly: Boolean,
        ext: String
    ): Result<LibraryTrack> {
        // 1. Strict media validation before promoting `.part` -> final folder
        val validation = validator.verify(
            file = stagedPartFile,
            expectVideo = !isAudioOnly,
            expectedMinBytes = 1024L
        )
        if (!validation.valid) {
            VeloxLog.error(
                "Downloader",
                "Rejected corrupt/partial staged file ${stagedPartFile.name}: ${validation.errorReason}",
                "VERIFY_REJECT"
            )
            // Keep failed file out of final folder and remove broken .part
            try {
                stagedPartFile.delete()
            } catch (delErr: Throwable) {
                VeloxLog.warn("Downloader", "Could not delete rejected .part file", "DEL_PART_WARN", delErr)
            }
            return Result.failure(IllegalStateException(validation.errorReason))
        }

        // 2. Atomic move from `.part` staging -> final target directory
        try {
            AtomicFiles.promoteFileAtomic(stagedPartFile, finalTargetFile)
        } catch (t: Throwable) {
            VeloxLog.error("Downloader", "Atomic promote failed for $videoId", "PROMOTE_ERR", t)
            return Result.failure(t)
        }

        // 3. Tagging & cover art (resilient: NEVER discards the verified media file on tag error!)
        val tagResult = tagger.tagAndPublish(
            mediaFile = finalTargetFile,
            metadata = TagMetadata(
                videoId = videoId,
                title = title,
                artist = artist,
                durationSeconds = durationSeconds,
                thumbnailUrl = thumbnailUrl,
                isAudio = isAudioOnly,
                ext = ext
            )
        )

        val fileSize = finalTargetFile.length()
        val effectiveDurSec = if (durationSeconds > 0L) durationSeconds else (validation.durationMs / 1000L)
        val bitrateKbps = if (validation.bitrateBps > 0) validation.bitrateBps / 1000 else 0

        val track = LibraryTrack(
            id = UUID.randomUUID().toString(),
            videoId = videoId,
            title = title,
            artist = artist,
            durationSeconds = effectiveDurSec,
            thumbnailUrl = thumbnailUrl,
            localCoverPath = tagResult.coverPath,
            localMediaPath = finalTargetFile.absolutePath,
            mediaStoreUri = tagResult.mediaStoreUri,
            isVideo = !isAudioOnly,
            qualityLabel = qualityLabel,
            fileSizeBytes = fileSize,
            bitrateKbps = bitrateKbps,
            isMissing = false,
            isUntagged = tagResult.isUntagged,
            tagError = tagResult.tagError
        )
        libraryStore.upsertTrack(track)
        return Result.success(track)
    }

    fun cancelJob(jobId: String) {
        activeJobs.remove(jobId)?.cancel()
        updateJob(jobId) { it.copy(state = DownloadState.CANCELLED, speedBps = 0.0) }
    }

    fun removeJob(jobId: String) {
        activeJobs.remove(jobId)?.cancel()
        _jobs.update { list -> list.filterNot { it.id == jobId } }
    }

    fun clearFinished() {
        _jobs.update { list ->
            list.filterNot {
                it.state == DownloadState.COMPLETED ||
                    it.state == DownloadState.SKIPPED_DUPLICATE ||
                    it.state == DownloadState.FAILED ||
                    it.state == DownloadState.CANCELLED
            }
        }
    }

    /** Retries a failed or cancelled download job in 1 tap. */
    fun retryJob(jobId: String) {
        val old = _jobs.value.firstOrNull { it.id == jobId } ?: return
        removeJob(jobId)
        if (old.isAudioOnly) {
            enqueueQuickAudio(
                videoId = old.videoId,
                title = old.title,
                artist = old.artist,
                thumbnailUrl = old.thumbnailUrl
            )
        } else {
            val retryId = UUID.randomUUID().toString()
            addJob(
                DownloadJob(
                    id = retryId,
                    videoId = old.videoId,
                    title = old.title,
                    artist = old.artist,
                    thumbnailUrl = old.thumbnailUrl,
                    qualityLabel = old.qualityLabel,
                    isAudioOnly = false,
                    state = DownloadState.EXTRACTING
                )
            )
            activeJobs[retryId] = scope.launch {
                try {
                    val media = ytEngine.extract(old.videoId).getOrThrow()
                    val opt = media.qualityOptions.firstOrNull { !it.isAudioOnly && it.label == old.qualityLabel }
                        ?: media.qualityOptions.firstOrNull { !it.isAudioOnly }
                        ?: error("No video stream found for ${old.videoId}")
                    executeDownload(retryId, media, opt)
                } catch (ce: CancellationException) {
                    updateJob(retryId) { it.copy(state = DownloadState.CANCELLED, speedBps = 0.0) }
                } catch (t: Throwable) {
                    VeloxLog.error("Downloader", "Retry failed for ${old.videoId}", "DL_RETRY_FAIL", t)
                    updateJob(retryId) {
                        it.copy(
                            state = DownloadState.FAILED,
                            speedBps = 0.0,
                            errorMessage = t.message ?: "Retry failed"
                        )
                    }
                } finally {
                    activeJobs.remove(retryId)
                }
            }
        }
    }

    private fun findActiveJob(videoId: String, isAudioOnly: Boolean): DownloadJob? {
        return _jobs.value.firstOrNull {
            it.videoId == videoId && it.isAudioOnly == isAudioOnly &&
                (it.state == DownloadState.QUEUED ||
                    it.state == DownloadState.EXTRACTING ||
                    it.state == DownloadState.DOWNLOADING ||
                    it.state == DownloadState.MUXING ||
                    it.state == DownloadState.VERIFYING)
        }
    }

    private fun recordSkippedDuplicate(existing: LibraryTrack, isAudioOnly: Boolean): String {
        val jobId = UUID.randomUUID().toString()
        VeloxLog.info(
            "Downloader",
            "Idempotent skip: '${existing.title}' (${existing.videoId}) already indexed at ${existing.localMediaPath}",
            "SKIP_DUP"
        )
        addJob(
            DownloadJob(
                id = jobId,
                videoId = existing.videoId,
                title = existing.title,
                artist = existing.artist,
                thumbnailUrl = existing.thumbnailUrl,
                qualityLabel = existing.qualityLabel,
                isAudioOnly = isAudioOnly,
                state = DownloadState.SKIPPED_DUPLICATE,
                progress = 1f,
                downloadedBytes = existing.fileSizeBytes,
                totalBytes = existing.fileSizeBytes,
                outputPath = existing.localMediaPath,
                mediaStoreUri = existing.mediaStoreUri,
                isUntagged = existing.isUntagged
            )
        )
        return jobId
    }

    private suspend fun executeDownload(
        jobId: String,
        media: ExtractedMedia,
        option: QualityOption
    ) {
        updateJob(jobId) {
            it.copy(
                title = media.title,
                artist = media.author,
                qualityLabel = option.label,
                state = DownloadState.DOWNLOADING,
                totalBytes = option.estimatedBytes
            )
        }

        val safeBase = YouTubeEngine.sanitizeFilename(media.title)
        val ext = option.container.ifBlank { if (option.isAudioOnly) "m4a" else "mp4" }
        val targetDir = if (option.isAudioOnly) libraryStore.offlineAudioDir else libraryStore.offlineVideoDir
        // Guard against ENOSPC mid-download (especially for large 1080p/4K muxed videos)
        val requiredSpace = if (option.needsMuxing) option.estimatedBytes * 2L else option.estimatedBytes
        checkSufficientStorage(targetDir.usableSpace, requiredSpace)?.let { spaceErr ->
            error(spaceErr)
        }
        val finalInternalFile = File(targetDir, "${safeBase}_${media.videoId}.$ext")
        val stagedFinalPart = File(libraryStore.stagingDir, "velox_${jobId}_${media.videoId}.$ext.part")

        try {
            if (!option.needsMuxing) {
                val stream = option.videoFormat ?: option.audioFormat ?: error("No stream selected")
                if (stream.isHls || stream.url.lowercase().contains(".m3u8")) {
                    downloadHlsStream(
                        jobId = jobId,
                        format = stream,
                        partOutputFile = stagedFinalPart,
                        progressStart = 0f,
                        progressSpan = 0.92f
                    )
                } else {
                    downloadStreamChunked(
                        jobId = jobId,
                        videoId = media.videoId,
                        initialFormat = stream,
                        partOutputFile = stagedFinalPart,
                        progressStart = 0f,
                        progressSpan = 0.92f
                    )
                }
            } else {
                val vfmt = option.videoFormat ?: error("Missing video stream")
                val afmt = option.audioFormat ?: error("Missing audio stream")
                val tmpVideoPart = File(libraryStore.stagingDir, "velox_${jobId}_v.${vfmt.container}.part")
                val tmpAudioPart = File(libraryStore.stagingDir, "velox_${jobId}_a.${afmt.container}.part")
                try {
                    downloadStreamChunked(
                        jobId = jobId,
                        videoId = media.videoId,
                        initialFormat = vfmt,
                        partOutputFile = tmpVideoPart,
                        progressStart = 0f,
                        progressSpan = 0.74f
                    )
                    downloadStreamChunked(
                        jobId = jobId,
                        videoId = media.videoId,
                        initialFormat = afmt,
                        partOutputFile = tmpAudioPart,
                        progressStart = 0.74f,
                        progressSpan = 0.16f
                    )
                    updateJob(jobId) {
                        it.copy(state = DownloadState.MUXING, progress = 0.92f, speedBps = 0.0)
                    }
                    muxLosslessNative(tmpVideoPart, tmpAudioPart, stagedFinalPart, ext)
                } finally {
                    safeDelete(tmpVideoPart)
                    safeDelete(tmpAudioPart)
                }
            }

            updateJob(jobId) {
                it.copy(state = DownloadState.VERIFYING, progress = 0.96f, speedBps = 0.0)
            }

            val track = verifyPromoteTagAndIndex(
                stagedPartFile = stagedFinalPart,
                finalTargetFile = finalInternalFile,
                videoId = media.videoId,
                title = media.title,
                artist = media.author,
                durationSeconds = media.durationSeconds,
                thumbnailUrl = media.thumbnailUrl,
                qualityLabel = option.label,
                isAudioOnly = option.isAudioOnly,
                ext = ext
            ).getOrThrow()

            updateJob(jobId) {
                it.copy(
                    state = DownloadState.COMPLETED,
                    progress = 1f,
                    downloadedBytes = track.fileSizeBytes,
                    totalBytes = track.fileSizeBytes,
                    speedBps = 0.0,
                    outputPath = track.localMediaPath,
                    mediaStoreUri = track.mediaStoreUri,
                    isUntagged = track.isUntagged
                )
            }
        } catch (t: Throwable) {
            safeDelete(stagedFinalPart)
            throw t
        }
    }

    private suspend fun downloadStreamChunked(
        jobId: String,
        videoId: String,
        initialFormat: StreamFormat,
        partOutputFile: File,
        progressStart: Float,
        progressSpan: Float
    ) {
        var activeFormat = initialFormat
        var offset = 0L
        var totalSize = activeFormat.contentLength
        var refreshAttempts = 0
        var transientRetries = 0
        val startNs = System.nanoTime()

        partOutputFile.parentFile?.mkdirs()
        FileOutputStream(partOutputFile).use { fos ->
            val buf = ByteArray(65536)
            while (coroutineContext.isActive) {
                val rangeHeader = if (totalSize > 0L) {
                    val end = minOf(offset + CHUNK_SIZE_BYTES - 1L, totalSize - 1L)
                    "bytes=$offset-$end"
                } else {
                    "bytes=$offset-"
                }

                val reqBuilder = Request.Builder()
                    .url(activeFormat.url)
                    .header("User-Agent", activeFormat.userAgent)
                    .header("Range", rangeHeader)
                if (activeFormat.referer.isNotBlank()) {
                    reqBuilder.header("Referer", activeFormat.referer)
                }
                val req = reqBuilder.get().build()

                val call = ytEngine.httpClient.newCall(req)
                val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }
                try {
                    val response = call.execute()
                    var completedStream = false
                    var shouldRetryLoop = false

                    response.use { resp ->
                        if (videoId.length == 11 && (resp.code == 403 || resp.code == 410) && refreshAttempts < MAX_403_REFRESHES) {
                            VeloxLog.warn(
                                "Downloader",
                                "HTTP ${resp.code} on $videoId at offset $offset; refreshing stream URL (attempt ${refreshAttempts + 1}/$MAX_403_REFRESHES)",
                                "CDN_403_REFRESH"
                            )
                            val refreshed = ytEngine.refreshStreamFormat(
                                videoId = videoId,
                                targetItag = activeFormat.itag,
                                expectedSize = totalSize,
                                wantVideo = activeFormat.hasVideo,
                                wantAudio = activeFormat.hasAudio,
                                attemptIndex = refreshAttempts
                            ).getOrNull()
                            refreshAttempts++
                            if (refreshed != null) {
                                activeFormat = refreshed
                                shouldRetryLoop = true
                                return@use
                            }
                            error("HTTP ${resp.code} from YouTube CDN after refresh")
                        }

                        if ((resp.code == 429 || resp.code in 500..599) && transientRetries < MAX_CHUNK_RETRIES) {
                            val waitMs = YouTubeEngine.computeBackoffMs(transientRetries)
                            transientRetries++
                            VeloxLog.warn(
                                "Downloader",
                                "Transient HTTP ${resp.code} on $videoId; backoff ${waitMs}ms ($transientRetries/$MAX_CHUNK_RETRIES)",
                                "HTTP_BACKOFF"
                            )
                            shouldRetryLoop = true
                            delay(waitMs)
                            return@use
                        }

                        if (resp.code == 416 && offset > 0L && totalSize <= 0L) {
                            fos.flush()
                            fos.fd.sync()
                            completedStream = true
                            return@use
                        }
                        if (resp.code != 200 && resp.code != 206) {
                            error("Stream HTTP ${resp.code}")
                        }

                        // If server ignored Range and returned 200 OK while resuming, truncate file so we never corrupt it
                        if (resp.code == 200 && offset > 0L) {
                            fos.flush()
                            fos.channel.truncate(0L)
                            fos.channel.position(0L)
                            offset = 0L
                        }

                        if (totalSize <= 0L) {
                            val cr = resp.header("Content-Range")
                            val fromCr = cr?.substringAfter("/", "")?.toLongOrNull()
                            val cl = if (resp.code == 200) resp.header("Content-Length")?.toLongOrNull() else null
                            totalSize = fromCr ?: cl ?: 0L
                        }

                        val body = resp.body ?: error("Empty stream body")
                        val stream = body.byteStream()
                        var lastUiUpdateMs = 0L
                        var bytesThisResp = 0L

                        while (coroutineContext.isActive) {
                            val read = stream.read(buf)
                            if (read <= 0) break
                            fos.write(buf, 0, read)
                            offset += read
                            bytesThisResp += read
                            transientRetries = 0 // Reset transient counter on real byte progress

                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastUiUpdateMs >= 140L) {
                                lastUiUpdateMs = nowMs
                                val elapsedSec = ((System.nanoTime() - startNs) / 1e9).coerceAtLeast(0.05)
                                val bps = offset / elapsedSec
                                val frac = if (totalSize > 0L) {
                                    (offset.toDouble() / totalSize.toDouble()).toFloat().coerceIn(0f, 1f)
                                } else 0.5f
                                updateJob(jobId) {
                                    it.copy(
                                        progress = progressStart + frac * progressSpan,
                                        downloadedBytes = offset,
                                        totalBytes = if (totalSize > 0L) totalSize else it.totalBytes,
                                        speedBps = bps
                                    )
                                }
                            }
                        }

                        if (!coroutineContext.isActive) throw CancellationException("Download cancelled")
                        if (resp.code == 200 && totalSize > 0L && offset < totalSize) {
                            throw IOException("Truncated HTTP 200 stream ($offset/$totalSize bytes)")
                        }
                        if (resp.code == 200 || (totalSize > 0L && offset >= totalSize) || (totalSize <= 0L && bytesThisResp == 0L)) {
                            fos.flush()
                            fos.fd.sync()
                            completedStream = true
                        }
                    }

                    if (!coroutineContext.isActive) throw CancellationException("Download cancelled")
                    if (completedStream) return
                    if (shouldRetryLoop) {
                        delay(250L)
                        continue
                    }
                    delay(RANGE_PACING_MS)
                } catch (io: IOException) {
                    if (!coroutineContext.isActive) throw CancellationException("Download cancelled")
                    if (transientRetries >= MAX_CHUNK_RETRIES) {
                        VeloxLog.error("Downloader", "Chunk IO failed after $MAX_CHUNK_RETRIES retries for $videoId", "IO_EXHAUSTED", io)
                        throw io
                    }
                    val waitMs = YouTubeEngine.computeBackoffMs(transientRetries)
                    transientRetries++
                    VeloxLog.warn(
                        "Downloader",
                        "Network drop on $videoId at offset $offset; retrying in ${waitMs}ms ($transientRetries/$MAX_CHUNK_RETRIES)",
                        "IO_BACKOFF",
                        io
                    )
                    delay(waitMs)
                } finally {
                    cancelHandle?.dispose()
                }
            }
        }
    }

    /**
     * Pure-Kotlin HLS (`.m3u8`) VOD segment downloader for SoundCloud HLS & open web `.m3u8` streams.
     * Resolves master playlist -> highest-bandwidth variant if needed, then downloads all media
     * segments sequentially into [partOutputFile] with live progress and cancellation support.
     */
    private suspend fun downloadHlsStream(
        jobId: String,
        format: StreamFormat,
        partOutputFile: File,
        progressStart: Float,
        progressSpan: Float
    ) {
        fun fetchM3u8(url: String): String {
            val b = Request.Builder().url(url).header("User-Agent", format.userAgent)
            if (format.referer.isNotBlank()) b.header("Referer", format.referer)
            ytEngine.httpClient.newCall(b.get().build()).execute().use { resp ->
                if (!resp.isSuccessful) error("HLS playlist HTTP ${resp.code}")
                return resp.body?.string().orEmpty()
            }
        }

        var activeUrl = format.url
        var parsed = UniversalMediaExtractor.parseHlsPlaylist(fetchM3u8(activeUrl), activeUrl)
        if (parsed.isMaster && parsed.variants.isNotEmpty()) {
            activeUrl = parsed.variants.first().url
            parsed = UniversalMediaExtractor.parseHlsPlaylist(fetchM3u8(activeUrl), activeUrl)
        }
        val segments = parsed.segments
        if (segments.isEmpty()) error("HLS playlist contains no downloadable segments")

        val startNs = System.nanoTime()
        var totalWritten = 0L
        partOutputFile.parentFile?.mkdirs()

        FileOutputStream(partOutputFile).use { fos ->
            val buf = ByteArray(32768)
            segments.forEachIndexed { idx, segUrl ->
                if (!coroutineContext.isActive) throw CancellationException("HLS download cancelled")
                val reqBuilder = Request.Builder().url(segUrl).header("User-Agent", format.userAgent)
                if (format.referer.isNotBlank()) reqBuilder.header("Referer", format.referer)
                val call = ytEngine.httpClient.newCall(reqBuilder.get().build())
                val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }
                try {
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) error("HLS segment #${idx + 1} HTTP ${resp.code}")
                        val body = resp.body ?: error("Empty HLS segment")
                        val stream = body.byteStream()
                        while (coroutineContext.isActive) {
                            val r = stream.read(buf)
                            if (r <= 0) break
                            fos.write(buf, 0, r)
                            totalWritten += r
                        }
                    }
                } finally {
                    cancelHandle?.dispose()
                }
                val elapsedSec = ((System.nanoTime() - startNs) / 1e9).coerceAtLeast(0.05)
                val frac = ((idx + 1).toFloat() / segments.size.toFloat()).coerceIn(0f, 1f)
                updateJob(jobId) {
                    it.copy(
                        progress = progressStart + frac * progressSpan,
                        downloadedBytes = totalWritten,
                        totalBytes = if (frac > 0.05f) (totalWritten / frac).toLong() else totalWritten,
                        speedBps = totalWritten / elapsedSec
                    )
                }
            }
            if (!coroutineContext.isActive) throw CancellationException("HLS download cancelled")
            fos.flush()
            fos.fd.sync()
        }
    }

    /**
     * Pure native Android MediaExtractor + MediaMuxer lossless video+audio remuxer.
     * Writes strictly to [outputPartFile] (`.part`) — never directly into the final library folder.
     */
    private fun muxLosslessNative(
        videoPartFile: File,
        audioPartFile: File,
        outputPartFile: File,
        containerExt: String
    ) {
        val formatFlag = if (containerExt.equals("webm", ignoreCase = true)) {
            MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
        } else {
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        }

        val vExtractor = MediaExtractor()
        val aExtractor = MediaExtractor()
        val muxer = MediaMuxer(outputPartFile.absolutePath, formatFlag)

        try {
            vExtractor.setDataSource(videoPartFile.absolutePath)
            aExtractor.setDataSource(audioPartFile.absolutePath)

            var vTrackIn = -1
            var vFormat: MediaFormat? = null
            for (i in 0 until vExtractor.trackCount) {
                val fmt = vExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                    vTrackIn = i
                    vFormat = fmt
                    break
                }
            }

            var aTrackIn = -1
            var aFormat: MediaFormat? = null
            for (i in 0 until aExtractor.trackCount) {
                val fmt = aExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    aTrackIn = i
                    aFormat = fmt
                    break
                }
            }

            if (vTrackIn < 0 || vFormat == null || aTrackIn < 0 || aFormat == null) {
                error("Could not inspect tracks for native MediaMuxer")
            }

            vExtractor.selectTrack(vTrackIn)
            aExtractor.selectTrack(aTrackIn)

            val vTrackOut = muxer.addTrack(vFormat)
            val aTrackOut = muxer.addTrack(aFormat)
            muxer.start()

            val maxInput = listOfNotNull(
                runCatching { vFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrNull(),
                runCatching { aFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrNull()
            ).maxOrNull()?.coerceIn(1024 * 1024, 4 * 1024 * 1024) ?: (2 * 1024 * 1024)
            val buffer = ByteBuffer.allocate(maxInput) // 2-4 MiB buffer handles 4K keyframes safely
            val info = MediaCodec.BufferInfo()

            fun copyTrack(extractor: MediaExtractor, outTrack: Int) {
                while (true) {
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    val pts = extractor.sampleTime
                    if (pts < 0L) {
                        extractor.advance()
                        continue
                    }
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = pts
                    // Map MediaExtractor flags explicitly to MediaCodec flags (SAMPLE_FLAG_PARTIAL_FRAME == BUFFER_FLAG_END_OF_STREAM!)
                    info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(outTrack, buffer, info)
                    extractor.advance()
                }
            }

            copyTrack(vExtractor, vTrackOut)
            copyTrack(aExtractor, aTrackOut)
            muxer.stop()
        } finally {
            try {
                muxer.release()
            } catch (t: Throwable) {
                VeloxLog.warn("MediaMuxer", "Muxer release warning", "MUX_REL", t)
            }
            try {
                vExtractor.release()
            } catch (t: Throwable) {
                VeloxLog.warn("MediaMuxer", "Video extractor release warning", "VEX_REL", t)
            }
            try {
                aExtractor.release()
            } catch (t: Throwable) {
                VeloxLog.warn("MediaMuxer", "Audio extractor release warning", "AEX_REL", t)
            }
        }
    }

    private fun safeDelete(file: File) {
        try {
            if (file.exists() && !file.delete()) {
                VeloxLog.warn("Downloader", "Could not delete temp file ${file.name}", "DEL_TMP_WARN")
            }
        } catch (t: Throwable) {
            VeloxLog.warn("Downloader", "Temp file delete error ${file.name}", "DEL_TMP_ERR", t)
        }
    }

    private fun addJob(job: DownloadJob) {
        _jobs.update { listOf(job) + it }
    }

    private fun updateJob(jobId: String, transform: (DownloadJob) -> DownloadJob) {
        _jobs.update { list -> list.map { if (it.id == jobId) transform(it) else it } }
    }
}
