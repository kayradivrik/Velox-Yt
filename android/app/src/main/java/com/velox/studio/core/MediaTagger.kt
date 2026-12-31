package com.velox.studio.core

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.velox.studio.data.AtomicFiles
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

data class TagMetadata(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSeconds: Long,
    val thumbnailUrl: String,
    val isAudio: Boolean,
    val ext: String
)

data class TagResult(
    val coverPath: String = "",
    val mediaStoreUri: String = "",
    val isUntagged: Boolean = false,
    val tagError: String = ""
)

/**
 * Separated Tagger & Cover Art module.
 * Strict resilience contract: If cover art download or MediaStore metadata tagging fails,
 * this module NEVER deletes or rejects the valid media file — it records the exact failure
 * and marks `isUntagged = true` so the indexer adds it to the "untagged" list and continues.
 */
interface MediaTaggingService {
    fun tagAndPublish(mediaFile: File, metadata: TagMetadata): TagResult
}

class AndroidMediaTagger(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val coversDir: File
) : MediaTaggingService {

    override fun tagAndPublish(mediaFile: File, metadata: TagMetadata): TagResult {
        val errors = mutableListOf<String>()

        // 1. Atomic cover art fetch (.part -> final .jpg)
        val coverPath = fetchCoverArtAtomic(metadata.videoId, metadata.thumbnailUrl, errors)

        // 2. Public MediaStore export with structured metadata tags (TITLE, ARTIST, ALBUM, DURATION)
        val safeBase = YouTubeEngine.sanitizeFilename(metadata.title)
        val mediaStoreUri = exportToMediaStore(
            sourceFile = mediaFile,
            displayName = "$safeBase.${metadata.ext}",
            metadata = metadata,
            errors = errors
        )

        val untagged = errors.isNotEmpty()
        val combinedErr = errors.joinToString("; ")
        if (untagged) {
            VeloxLog.warn(
                "MediaTagger",
                "Saved '${metadata.title}' as untagged (file preserved): $combinedErr",
                "TAG_PARTIAL"
            )
        } else {
            VeloxLog.info("MediaTagger", "Tagged & published '${metadata.title}'", "TAG_OK")
        }

        return TagResult(
            coverPath = coverPath,
            mediaStoreUri = mediaStoreUri,
            isUntagged = untagged,
            tagError = combinedErr
        )
    }

    private fun fetchCoverArtAtomic(
        videoId: String,
        thumbUrl: String,
        errors: MutableList<String>
    ): String {
        val safeId = videoId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64).ifBlank { "cover" }
        val coverFile = File(coversDir, "$safeId.jpg")
        if (coverFile.exists() && coverFile.length() > 1024L) {
            return coverFile.absolutePath
        }
        if (thumbUrl.isBlank()) {
            errors.add("Cover URL blank")
            return ""
        }
        return try {
            val req = Request.Builder().url(thumbUrl).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val msg = "Cover HTTP ${resp.code}"
                    errors.add(msg)
                    VeloxLog.warn("MediaTagger", "$msg for $videoId", "COVER_HTTP")
                    return ""
                }
                val contentLen = resp.body?.contentLength() ?: -1L
                if (contentLen > 8L * 1024L * 1024L) {
                    errors.add("Cover payload too large ($contentLen B)")
                    return ""
                }
                val bytes = resp.body?.bytes()
                if (bytes == null || bytes.size <= 512) {
                    val msg = "Cover payload too small (${bytes?.size ?: 0} B)"
                    errors.add(msg)
                    VeloxLog.warn("MediaTagger", "$msg for $videoId", "COVER_SIZE")
                    return ""
                }
                AtomicFiles.writeBytesAtomic(coverFile, bytes)
                coverFile.absolutePath
            }
        } catch (t: Throwable) {
            val msg = "Cover fetch failed: ${t.message ?: t::class.java.simpleName}"
            errors.add(msg)
            VeloxLog.warn("MediaTagger", "$msg for $videoId", "COVER_ERR", t)
            ""
        }
    }

    private fun exportToMediaStore(
        sourceFile: File,
        displayName: String,
        metadata: TagMetadata,
        errors: MutableList<String>
    ): String {
        val mime = when (metadata.ext.lowercase()) {
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "aac" -> "audio/aac"
            "ogg" -> "audio/ogg"
            "opus" -> "audio/opus"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "webm" -> if (metadata.isAudio) "audio/webm" else "video/webm"
            else -> if (metadata.isAudio) "audio/mp4" else "video/mp4"
        }
        val resolver = context.contentResolver
        val collection = if (metadata.isAudio) {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        var insertedUri: android.net.Uri? = null
        return try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.TITLE, metadata.title)
                if (metadata.durationSeconds > 0L) {
                    put(MediaStore.MediaColumns.DURATION, metadata.durationSeconds * 1000L)
                }
                if (metadata.isAudio) {
                    put(MediaStore.Audio.AudioColumns.ARTIST, metadata.artist)
                    put(MediaStore.Audio.AudioColumns.ALBUM, "VELOX Music")
                    put(MediaStore.Audio.AudioColumns.IS_MUSIC, 1)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val rel = if (metadata.isAudio) {
                        "${Environment.DIRECTORY_MUSIC}/VELOX"
                    } else {
                        "${Environment.DIRECTORY_MOVIES}/VELOX"
                    }
                    put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }

            val uri = resolver.insert(collection, values)
            if (uri == null) {
                errors.add("MediaStore insert returned null")
                VeloxLog.warn("MediaTagger", "MediaStore insert returned null for $displayName", "MS_NULL")
                return ""
            }
            insertedUri = uri

            val os = resolver.openOutputStream(uri)
            if (os == null) {
                errors.add("MediaStore output stream unavailable")
                resolver.delete(uri, null, null)
                return ""
            }
            os.use { out ->
                sourceFile.inputStream().use { inp -> inp.copyTo(out) }
                out.flush()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            uri.toString()
        } catch (t: Throwable) {
            // Roll back half-written MediaStore pending entry so Android Gallery never sees a corrupt stub
            if (insertedUri != null) {
                try {
                    resolver.delete(insertedUri, null, null)
                } catch (delErr: Throwable) {
                    VeloxLog.warn("MediaTagger", "Failed cleaning aborted MediaStore URI", "MS_CLEAN_ERR", delErr)
                }
            }
            val msg = "MediaStore tag/export failed: ${t.message ?: t::class.java.simpleName}"
            errors.add(msg)
            VeloxLog.warn("MediaTagger", msg, "MS_ERR", t)
            ""
        }
    }
}
