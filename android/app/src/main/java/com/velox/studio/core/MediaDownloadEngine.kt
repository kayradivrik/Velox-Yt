package com.velox.studio.core

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

class MediaDownloadEngine(
    private val context: Context,
    private val ytEngine: YouTubeEngine,
    private val libraryStore: LibraryStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _jobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val jobs: StateFlow<List<DownloadJob>> = _jobs.asStateFlow()

    companion object {
        private const val CHUNK_SIZE_BYTES = 9L * 1024L * 1024L // 9 MiB adaptive YouTube CDN chunks
        private const val RANGE_PACING_MS = 150L
    }

    fun enqueueQuickAudio(
        videoId: String,
        title: String,
        artist: String,
        thumbnailUrl: String
    ): String {
        val existing = _jobs.value.firstOrNull {
            it.videoId == videoId && it.isAudioOnly &&
                (it.state == DownloadState.QUEUED || it.state == DownloadState.EXTRACTING ||
                    it.state == DownloadState.DOWNLOADING || it.state == DownloadState.MUXING)
        }
        if (existing != null) return existing.id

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
                    ?: error("No audio stream found")
                executeDownload(jobId, media, opt)
            } catch (ce: CancellationException) {
                updateJob(jobId) { it.copy(state = DownloadState.CANCELLED, speedBps = 0.0) }
            } catch (t: Throwable) {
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
                updateJob(jobId) { it.copy(state = DownloadState.CANCELLED, speedBps = 0.0) }
            } catch (t: Throwable) {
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

    fun cancelJob(jobId: String) {
        activeJobs.remove(jobId)?.cancel()
        updateJob(jobId) { it.copy(state = DownloadState.CANCELLED, speedBps = 0.0) }
    }

    fun removeJob(jobId: String) {
        activeJobs.remove(jobId)?.cancel()
        _jobs.value = _jobs.value.filterNot { it.id == jobId }
    }

    fun clearFinished() {
        _jobs.value = _jobs.value.filterNot {
            it.state == DownloadState.COMPLETED ||
                it.state == DownloadState.FAILED ||
                it.state == DownloadState.CANCELLED
        }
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

        // Cache album artwork locally so offline playback has crisp album cover in Airplane Mode
        val coverPath = downloadCoverArt(media.videoId, media.thumbnailUrl)
        val safeBase = YouTubeEngine.sanitizeFilename(media.title)
        val ext = option.container.ifBlank { if (option.isAudioOnly) "m4a" else "mp4" }
        val targetDir = if (option.isAudioOnly) libraryStore.offlineAudioDir else libraryStore.offlineVideoDir
        val finalInternalFile = File(targetDir, "${safeBase}_${media.videoId}.$ext")

        if (!option.needsMuxing) {
            val stream = option.videoFormat ?: option.audioFormat ?: error("No stream selected")
            downloadStreamChunked(
                jobId = jobId,
                videoId = media.videoId,
                initialFormat = stream,
                outputFile = finalInternalFile,
                progressStart = 0f,
                progressSpan = 0.96f
            )
        } else {
            val vfmt = option.videoFormat ?: error("Missing video stream")
            val afmt = option.audioFormat ?: error("Missing audio stream")
            val tmpVideo = File(context.cacheDir, "velox_${jobId}_v.${vfmt.container}")
            val tmpAudio = File(context.cacheDir, "velox_${jobId}_a.${afmt.container}")
            try {
                downloadStreamChunked(
                    jobId = jobId,
                    videoId = media.videoId,
                    initialFormat = vfmt,
                    outputFile = tmpVideo,
                    progressStart = 0f,
                    progressSpan = 0.78f
                )
                downloadStreamChunked(
                    jobId = jobId,
                    videoId = media.videoId,
                    initialFormat = afmt,
                    outputFile = tmpAudio,
                    progressStart = 0.78f,
                    progressSpan = 0.16f
                )
                updateJob(jobId) {
                    it.copy(state = DownloadState.MUXING, progress = 0.96f, speedBps = 0.0)
                }
                muxLosslessNative(tmpVideo, tmpAudio, finalInternalFile, ext)
            } finally {
                tmpVideo.delete()
                tmpAudio.delete()
            }
        }

        // Also publish a copy into Android public Music/VELOX or Movies/VELOX via MediaStore
        val exportedUri = exportToPublicMediaStore(
            sourceFile = finalInternalFile,
            displayName = "$safeBase.$ext",
            isAudio = option.isAudioOnly,
            ext = ext
        )

        val fileSize = finalInternalFile.length()
        val track = LibraryTrack(
            id = UUID.randomUUID().toString(),
            videoId = media.videoId,
            title = media.title,
            artist = media.author,
            durationSeconds = media.durationSeconds,
            thumbnailUrl = media.thumbnailUrl,
            localCoverPath = coverPath,
            localMediaPath = finalInternalFile.absolutePath,
            mediaStoreUri = exportedUri,
            isVideo = !option.isAudioOnly,
            qualityLabel = option.label,
            fileSizeBytes = fileSize
        )
        libraryStore.upsertTrack(track)

        updateJob(jobId) {
            it.copy(
                state = DownloadState.COMPLETED,
                progress = 1f,
                downloadedBytes = fileSize,
                totalBytes = fileSize,
                speedBps = 0.0,
                outputPath = finalInternalFile.absolutePath,
                mediaStoreUri = exportedUri
            )
        }
    }

    private suspend fun downloadStreamChunked(
        jobId: String,
        videoId: String,
        initialFormat: StreamFormat,
        outputFile: File,
        progressStart: Float,
        progressSpan: Float
    ) {
        var activeFormat = initialFormat
        var offset = 0L
        var totalSize = activeFormat.contentLength
        var refreshAttempts = 0
        val startNs = System.nanoTime()

        outputFile.parentFile?.mkdirs()
        FileOutputStream(outputFile).use { fos ->
            val buf = ByteArray(65536)
            while (coroutineContext.isActive) {
                val rangeHeader = if (totalSize > 0L) {
                    val end = minOf(offset + CHUNK_SIZE_BYTES - 1L, totalSize - 1L)
                    "bytes=$offset-$end"
                } else {
                    "bytes=$offset-"
                }

                val req = Request.Builder()
                    .url(activeFormat.url)
                    .header("User-Agent", activeFormat.userAgent)
                    .header("Range", rangeHeader)
                    .get()
                    .build()

                val response = ytEngine.httpClient.newCall(req).execute()
                response.use { resp ->
                    if ((resp.code == 403 || resp.code == 410) && refreshAttempts < 3) {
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
                            delay(250L)
                            return@use
                        }
                        error("HTTP ${resp.code} from YouTube CDN")
                    }

                    if (resp.code != 200 && resp.code != 206) {
                        error("Stream HTTP ${resp.code}")
                    }

                    if (totalSize <= 0L) {
                        val cr = resp.header("Content-Range")
                        val fromCr = cr?.substringAfter("/", "")?.toLongOrNull()
                        val cl = resp.header("Content-Length")?.toLongOrNull()
                        totalSize = fromCr ?: cl ?: 0L
                    }

                    val body = resp.body ?: error("Empty stream body")
                    val stream = body.byteStream()
                    var lastUiUpdateMs = 0L

                    while (coroutineContext.isActive) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        fos.write(buf, 0, read)
                        offset += read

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

                    if (resp.code == 200 || (totalSize > 0L && offset >= totalSize)) {
                        fos.flush()
                        return
                    }
                }
                delay(RANGE_PACING_MS)
            }
        }
    }

    /**
     * Pure native Android MediaExtractor + MediaMuxer lossless video+audio remuxer.
     * Zero re-encoding, hardware-speed, zero external binaries!
     */
    private fun muxLosslessNative(
        videoFile: File,
        audioFile: File,
        outputFile: File,
        containerExt: String
    ) {
        val formatFlag = if (containerExt.equals("webm", ignoreCase = true)) {
            MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
        } else {
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        }

        val vExtractor = MediaExtractor()
        val aExtractor = MediaExtractor()
        val muxer = MediaMuxer(outputFile.absolutePath, formatFlag)

        try {
            vExtractor.setDataSource(videoFile.absolutePath)
            aExtractor.setDataSource(audioFile.absolutePath)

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

            val buffer = ByteBuffer.allocate(1024 * 1024) // 1 MiB sample buffer (handles 4K keyframes cleanly)
            val info = MediaCodec.BufferInfo()

            fun copyTrack(extractor: MediaExtractor, outTrack: Int) {
                while (true) {
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = extractor.sampleTime
                    info.flags = extractor.sampleFlags
                    muxer.writeSampleData(outTrack, buffer, info)
                    extractor.advance()
                }
            }

            copyTrack(vExtractor, vTrackOut)
            copyTrack(aExtractor, aTrackOut)
            muxer.stop()
        } finally {
            runCatching { muxer.release() }
            runCatching { vExtractor.release() }
            runCatching { aExtractor.release() }
        }
    }

    private fun downloadCoverArt(videoId: String, thumbUrl: String): String {
        val coverFile = File(libraryStore.coversDir, "$videoId.jpg")
        if (coverFile.exists() && coverFile.length() > 1024) return coverFile.absolutePath
        return runCatching {
            val req = Request.Builder().url(thumbUrl).get().build()
            ytEngine.httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val bytes = resp.body?.bytes()
                    if (bytes != null && bytes.size > 512) {
                        coverFile.writeBytes(bytes)
                        return@runCatching coverFile.absolutePath
                    }
                }
            }
            ""
        }.getOrDefault("")
    }

    private fun exportToPublicMediaStore(
        sourceFile: File,
        displayName: String,
        isAudio: Boolean,
        ext: String
    ): String {
        return runCatching {
            val mime = when (ext.lowercase()) {
                "m4a" -> "audio/mp4"
                "mp3" -> "audio/mpeg"
                "webm" -> if (isAudio) "audio/webm" else "video/webm"
                else -> "video/mp4"
            }
            val resolver = context.contentResolver
            val collection = if (isAudio) {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val rel = if (isAudio) {
                        "${Environment.DIRECTORY_MUSIC}/VELOX"
                    } else {
                        "${Environment.DIRECTORY_MOVIES}/VELOX"
                    }
                    put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(collection, values) ?: return ""
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { inp -> inp.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            uri.toString()
        }.getOrDefault("")
    }

    private fun addJob(job: DownloadJob) {
        _jobs.value = listOf(job) + _jobs.value
    }

    private fun updateJob(jobId: String, transform: (DownloadJob) -> DownloadJob) {
        _jobs.value = _jobs.value.map { if (it.id == jobId) transform(it) else it }
    }
}
