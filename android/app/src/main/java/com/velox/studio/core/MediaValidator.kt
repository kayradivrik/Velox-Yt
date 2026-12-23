package com.velox.studio.core

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File

data class MediaValidationResult(
    val valid: Boolean,
    val hasAudio: Boolean = false,
    val hasVideo: Boolean = false,
    val durationMs: Long = 0L,
    val bitrateBps: Int = 0,
    val sampleRateHz: Int = 0,
    val errorReason: String = ""
)

/**
 * Contract for verifying a staged `.part` media file before promoting it into the final library.
 */
interface MediaFileValidator {
    fun verify(file: File, expectVideo: Boolean, expectedMinBytes: Long = 1024L): MediaValidationResult
}

/**
 * Native Android MediaExtractor validator — replaces external ffmpeg/ffprobe subprocesses.
 * Guarantees a `.part` file has a readable container, valid codec tracks, and at least one
 * decodable media sample before atomic promotion to the library folder.
 */
class AndroidMediaFileValidator : MediaFileValidator {

    override fun verify(
        file: File,
        expectVideo: Boolean,
        expectedMinBytes: Long
    ): MediaValidationResult {
        if (!file.exists()) {
            return MediaValidationResult(false, errorReason = "Staged file missing: ${file.name}")
        }
        val size = file.length()
        if (size < expectedMinBytes) {
            return MediaValidationResult(
                false,
                errorReason = "Staged file too small ($size bytes < $expectedMinBytes)"
            )
        }

        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val count = extractor.trackCount
            if (count <= 0) {
                return MediaValidationResult(false, errorReason = "Container has 0 media tracks")
            }

            var hasAudio = false
            var hasVideo = false
            var maxDurationUs = 0L
            var audioBitrate = 0
            var sampleRate = 0
            var primaryTrackIdx = -1

            for (i in 0 until count) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                    fmt.getLong(MediaFormat.KEY_DURATION)
                } else 0L
                if (durUs > maxDurationUs) maxDurationUs = durUs

                if (mime.startsWith("audio/")) {
                    hasAudio = true
                    if (primaryTrackIdx < 0) primaryTrackIdx = i
                    if (fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
                        audioBitrate = fmt.getInteger(MediaFormat.KEY_BIT_RATE)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                } else if (mime.startsWith("video/")) {
                    hasVideo = true
                    if (expectVideo) primaryTrackIdx = i
                }
            }

            if (expectVideo && !hasVideo) {
                return MediaValidationResult(
                    false,
                    hasAudio = hasAudio,
                    hasVideo = false,
                    errorReason = "Expected video track not found in container"
                )
            }
            if (!expectVideo && !hasAudio) {
                return MediaValidationResult(
                    false,
                    hasAudio = false,
                    hasVideo = hasVideo,
                    errorReason = "Expected audio track not found in container"
                )
            }

            // Probe first encoded packet to ensure container isn't just a bare header
            if (primaryTrackIdx >= 0) {
                extractor.selectTrack(primaryTrackIdx)
                val sampleSize = extractor.sampleSize
                if (sampleSize <= 0L) {
                    return MediaValidationResult(
                        false,
                        hasAudio = hasAudio,
                        hasVideo = hasVideo,
                        errorReason = "Container has no decodable media samples (truncated file)"
                    )
                }
            }

            MediaValidationResult(
                valid = true,
                hasAudio = hasAudio,
                hasVideo = hasVideo,
                durationMs = maxDurationUs / 1000L,
                bitrateBps = audioBitrate,
                sampleRateHz = sampleRate
            )
        } catch (t: Throwable) {
            VeloxLog.error("MediaValidator", "Integrity probe failed for ${file.name}", "VERIFY_FAIL", t)
            MediaValidationResult(
                valid = false,
                errorReason = "Media verification failed: ${t.message ?: t::class.java.simpleName}"
            )
        } finally {
            try {
                extractor.release()
            } catch (relErr: Throwable) {
                VeloxLog.warn("MediaValidator", "Extractor release warning", "REL_WARN", relErr)
            }
        }
    }
}
