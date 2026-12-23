package com.velox.studio.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.LibraryStore
import com.velox.studio.data.LibraryTrack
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
import kotlinx.coroutines.withContext
import java.io.File

data class PlaybackUiState(
    val currentTrack: LibraryTrack? = null,
    val queue: List<LibraryTrack> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val sleepTimerRemainingSec: Int = 0,
    val playbackError: String = ""
)

class PlayerController(
    private val context: Context,
    private val ytEngine: YouTubeEngine,
    private val libraryStore: LibraryStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var progressJob: Job? = null
    private var sleepTimerJob: Job? = null

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.value = _state.value.copy(isPlaying = isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            val dur = controller?.duration?.takeIf { it > 0 } ?: _state.value.durationMs
            _state.value = _state.value.copy(isBuffering = buffering, durationMs = dur)
            if (playbackState == Player.STATE_ENDED) {
                onTrackEnded()
            }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _state.value = _state.value.copy(repeatMode = repeatMode)
        }
    }

    fun connect() {
        if (controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, VeloxPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener({
            runCatching {
                val ctrl = future.get()
                controller = ctrl
                ctrl.addListener(playerListener)
                startProgressTicker()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val ctrl = controller
                if (ctrl != null) {
                    val pos = ctrl.currentPosition.coerceAtLeast(0L)
                    val dur = ctrl.duration.takeIf { it > 0L }
                        ?: ((_state.value.currentTrack?.durationSeconds ?: 0L) * 1000L)
                    if (pos != _state.value.positionMs || dur != _state.value.durationMs) {
                        _state.value = _state.value.copy(positionMs = pos, durationMs = dur)
                    }
                }
                delay(400L)
            }
        }
    }

    fun playSingleTrack(track: LibraryTrack, queueContext: List<LibraryTrack> = listOf(track)) {
        val q = if (queueContext.isEmpty()) listOf(track) else queueContext
        val idx = q.indexOfFirst { it.id == track.id || it.videoId == track.videoId }.coerceAtLeast(0)
        _state.value = _state.value.copy(
            queue = q,
            currentIndex = idx,
            currentTrack = q[idx],
            isBuffering = true,
            playbackError = ""
        )
        loadAndPlayIndex(idx)
    }

    private fun loadAndPlayIndex(index: Int) {
        val q = _state.value.queue
        if (index !in q.indices) return
        val requested = q[index]
        // Prefer offline copy if already downloaded!
        val offline = libraryStore.findDownloadedAudio(requested.videoId)
        val activeTrack = offline ?: requested

        _state.value = _state.value.copy(
            currentIndex = index,
            currentTrack = activeTrack,
            isBuffering = true,
            positionMs = 0L,
            durationMs = activeTrack.durationSeconds * 1000L,
            playbackError = ""
        )

        scope.launch {
            val resolvedUriAndUa: Pair<Uri, String?>? = withContext(Dispatchers.IO) {
                val localFile = activeTrack.localMediaPath.takeIf { it.isNotBlank() }?.let { File(it) }
                if (localFile != null && localFile.exists()) {
                    Uri.fromFile(localFile) to null
                } else {
                    val extracted = ytEngine.extract(activeTrack.videoId).getOrNull()
                    val bestAudio = extracted?.bestAudio
                    if (bestAudio != null) {
                        Uri.parse(bestAudio.url) to bestAudio.userAgent
                    } else {
                        null
                    }
                }
            }

            if (resolvedUriAndUa == null) {
                _state.value = _state.value.copy(
                    isBuffering = false,
                    playbackError = "Stream unavailable for ${activeTrack.title}"
                )
                return@launch
            }

            val (uri, ua) = resolvedUriAndUa
            if (!ua.isNullOrBlank()) {
                StreamHeaderRegistry.register(uri.toString(), ua)
            }

            val artUri = activeTrack.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
                ?.let { Uri.fromFile(File(it)) }
                ?: activeTrack.thumbnailUrl.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }

            val metadata = MediaMetadata.Builder()
                .setTitle(activeTrack.title)
                .setArtist(activeTrack.artist)
                .setArtworkUri(artUri)
                .build()

            val mediaItem = MediaItem.Builder()
                .setMediaId(activeTrack.videoId)
                .setUri(uri)
                .setMediaMetadata(metadata)
                .build()

            val ctrl = controller
            if (ctrl != null) {
                ctrl.setMediaItem(mediaItem)
                ctrl.prepare()
                ctrl.play()
            } else {
                connect()
                delay(450L)
                controller?.apply {
                    setMediaItem(mediaItem)
                    prepare()
                    play()
                }
            }
        }
    }

    fun togglePlayPause() {
        val ctrl = controller ?: return
        if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
        _state.value = _state.value.copy(positionMs = positionMs.coerceAtLeast(0L))
    }

    fun skipNext() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        val nextIdx = if (s.shuffleEnabled && s.queue.size > 1) {
            (s.queue.indices - s.currentIndex).random()
        } else {
            (s.currentIndex + 1) % s.queue.size
        }
        loadAndPlayIndex(nextIdx)
    }

    fun skipPrevious() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        if (s.positionMs > 4000L) {
            seekTo(0L)
            return
        }
        val prevIdx = if (s.currentIndex > 0) s.currentIndex - 1 else s.queue.lastIndex
        loadAndPlayIndex(prevIdx)
    }

    private fun onTrackEnded() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        when (s.repeatMode) {
            Player.REPEAT_MODE_ONE -> {
                seekTo(0L)
                controller?.play()
            }
            Player.REPEAT_MODE_ALL -> skipNext()
            else -> {
                if (s.currentIndex + 1 < s.queue.size) {
                    loadAndPlayIndex(s.currentIndex + 1)
                }
            }
        }
    }

    fun toggleShuffle() {
        _state.value = _state.value.copy(shuffleEnabled = !_state.value.shuffleEnabled)
    }

    fun cycleRepeatMode() {
        val next = when (_state.value.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        _state.value = _state.value.copy(repeatMode = next)
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _state.value = _state.value.copy(sleepTimerRemainingSec = 0)
            return
        }
        var remSec = minutes * 60
        _state.value = _state.value.copy(sleepTimerRemainingSec = remSec)
        sleepTimerJob = scope.launch {
            while (remSec > 0 && isActive) {
                delay(1000L)
                remSec--
                _state.value = _state.value.copy(sleepTimerRemainingSec = remSec)
            }
            if (remSec <= 0) {
                controller?.pause()
            }
        }
    }

    fun release() {
        progressJob?.cancel()
        sleepTimerJob?.cancel()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
    }
}
