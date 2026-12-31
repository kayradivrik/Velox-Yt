package com.velox.studio.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * High-speed 2 MiB Chunked HTTP/2 Range DataSource for YouTube CDN (`googlevideo.com`).
 *
 * YouTube's CDN intentionally rate-limits unbounded full-file requests (`Range: bytes=0-`) on
 * adaptive video/audio streams, causing mid-playback buffering spinners even on fast Wi-Fi.
 * Splitting unbounded requests into 2 MiB HTTP Range bursts over a warm HTTP/2 connection pool
 * keeps full CDN throughput while exposing the exact total `clen` length to ExoPlayer so MP4/WebM
 * seeking and duration stay 100% accurate.
 */
@OptIn(UnstableApi::class)
class YouTubeChunkedDataSource(
    private val upstream: DataSource,
    private val chunkSizeBytes: Long = DEFAULT_CHUNK_BYTES
) : DataSource {

    private var activeSpec: DataSpec? = null
    private var chunkedMode: Boolean = false
    private var totalLength: Long = C.LENGTH_UNSET.toLong()
    private var currentPos: Long = 0L
    private var sliceRemaining: Long = 0L
    private var upstreamOpened: Boolean = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        closeQuietly()
        activeSpec = dataSpec
        val uri = dataSpec.uri
        val host = uri.host.orEmpty()
        val clen = extractClenFromUri(uri.toString())

        val shouldChunk = host.contains("googlevideo.com", ignoreCase = true) &&
            dataSpec.length == C.LENGTH_UNSET.toLong() &&
            clen > chunkSizeBytes

        if (!shouldChunk) {
            chunkedMode = false
            val opened = upstream.open(dataSpec)
            upstreamOpened = true
            return opened
        }

        chunkedMode = true
        totalLength = clen
        currentPos = dataSpec.position.coerceAtLeast(0L)
        if (currentPos >= totalLength) {
            sliceRemaining = 0L
            return 0L
        }

        openNextSlice()
        return totalLength - currentPos
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!chunkedMode) {
            return upstream.read(buffer, offset, length)
        }
        if (currentPos >= totalLength) return C.RESULT_END_OF_INPUT

        if (!upstreamOpened || sliceRemaining <= 0L) {
            closeQuietly()
            if (currentPos >= totalLength) return C.RESULT_END_OF_INPUT
            openNextSlice()
            if (sliceRemaining <= 0L) {
                currentPos = totalLength
                return C.RESULT_END_OF_INPUT
            }
        }

        val toRead = minOf(length.toLong(), sliceRemaining).toInt()
        if (toRead <= 0) return C.RESULT_END_OF_INPUT
        val n = upstream.read(buffer, offset, toRead)
        if (n == C.RESULT_END_OF_INPUT) {
            closeQuietly()
            if (currentPos < totalLength) {
                openNextSlice()
                val retryRead = minOf(length.toLong(), sliceRemaining).toInt()
                if (retryRead <= 0) {
                    currentPos = totalLength
                    return C.RESULT_END_OF_INPUT
                }
                val n2 = upstream.read(buffer, offset, retryRead)
                if (n2 > 0) {
                    currentPos += n2
                    sliceRemaining -= n2
                } else if (n2 == 0) {
                    currentPos = totalLength
                    return C.RESULT_END_OF_INPUT
                }
                return n2
            }
            return C.RESULT_END_OF_INPUT
        }
        if (n > 0) {
            currentPos += n
            sliceRemaining -= n
        }
        return n
    }

    override fun getUri(): Uri? = upstream.uri ?: activeSpec?.uri

    override fun getResponseHeaders(): MutableMap<String, MutableList<String>> = upstream.responseHeaders

    override fun close() {
        closeQuietly()
        activeSpec = null
        chunkedMode = false
        totalLength = C.LENGTH_UNSET.toLong()
        currentPos = 0L
        sliceRemaining = 0L
    }

    private fun openNextSlice() {
        val base = activeSpec ?: return
        val sliceLen = computeSliceLength(currentPos, totalLength, chunkSizeBytes)
        if (sliceLen <= 0L) {
            sliceRemaining = 0L
            return
        }
        val sliceSpec = base.buildUpon()
            .setPosition(currentPos)
            .setLength(sliceLen)
            .build()
        val openedLen = upstream.open(sliceSpec)
        upstreamOpened = true
        sliceRemaining = if (openedLen != C.LENGTH_UNSET.toLong() && openedLen >= 0L) {
            minOf(sliceLen, openedLen)
        } else {
            sliceLen
        }
    }

    private fun closeQuietly() {
        if (upstreamOpened) {
            runCatching { upstream.close() }
            upstreamOpened = false
        }
    }

    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val chunkSizeBytes: Long = DEFAULT_CHUNK_BYTES
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            return YouTubeChunkedDataSource(upstreamFactory.createDataSource(), chunkSizeBytes)
        }
    }

    companion object {
        const val DEFAULT_CHUNK_BYTES: Long = 2L * 1024L * 1024L // 2 MiB burst per HTTP/2 Range
        private val CLEN_REGEX = Regex("""[?&]clen=(\d+)""")

        fun extractClenFromUri(url: String): Long {
            val m = CLEN_REGEX.find(url) ?: return -1L
            return m.groupValues[1].toLongOrNull() ?: -1L
        }

        fun computeSliceLength(currentPos: Long, totalLength: Long, chunkSizeBytes: Long = DEFAULT_CHUNK_BYTES): Long {
            if (totalLength <= 0L || currentPos >= totalLength) return 0L
            return minOf(chunkSizeBytes, totalLength - currentPos)
        }
    }
}
