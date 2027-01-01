package com.velox.studio.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.VeloxLog
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.AudioMoodPreset
import com.velox.studio.data.LibraryStore
import com.velox.studio.data.LibraryTrack
import com.velox.studio.data.PlaybackSnapshot
import com.velox.studio.data.SearchItem
import com.velox.studio.widget.VeloxWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
    val volume: Float = 1.0f,
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    val audioMoodPreset: AudioMoodPreset = AudioMoodPreset.NORMAL,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val sleepTimerRemainingSec: Int = 0,
    val sleepAtEndOfTrack: Boolean = false,
    val audioSpecLabel: String = "",
    val playbackError: String = "",
    val recommendedTracks: List<SearchItem> = emptyList(),
    val isLoadingRecommendations: Boolean = false
)

/**
 * Separated Player Controller module.
 * - Persists queue, seek position, volume, shuffle, and repeat atomically.
 * - Handles PlaybackException cleanly (logs codec/HTTP/IO details, marks deleted/corrupt local
 *   tracks as `missing`, and auto-skips to the next playable track without crashing or looping).
 * - Automatically fetches YouTube Radio recommendations for the playing song and supports
 *   seamless Autoplay Radio, Play Next, Add to Queue, and Playback Speed (0.75x–2.0x).
 */
class PlayerController(
    private val context: Context,
    private val ytEngine: YouTubeEngine,
    private val libraryStore: LibraryStore,
    private val togetherClient: TogetherSyncClient? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val persistDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var progressJob: Job? = null
    private var loadJob: Job? = null
    private var loadGeneration: Long = 0L
    private var streamRefreshRetryTrackId: String = ""
    private var sleepTimerJob: Job? = null
    private var relatedJob: Job? = null
    private var lastRelatedVideoId: String = ""
    private var persistDebounceJob: Job? = null
    private var fadeInJob: Job? = null
    private var crossfadeTriggeredForTrackId: String = ""
    private var pendingFadeIn: Boolean = false
    private var lastPersistMs: Long = 0L
    private var lastStatsFlushMs: Long = 0L
    private var lastTogetherHeartbeatMs: Long = 0L
    @Volatile
    private var suppressSyncBroadcastUntilMs: Long = 0L
    @Volatile
    private var pendingAutoPlayAfterLoad: Boolean = true
    @Volatile
    private var pendingSyncTarget: Pair<RemoteSyncState, Long>? = null
    @Volatile
    private var loadingVideoId: String = ""
    @Volatile
    private var loadedVideoId: String = ""
    @Volatile
    private var lastSyncLoadAttemptMs: Long = 0L
    @Volatile
    private var lastPrefetchedSyncNextId: String = ""
    @Volatile
    private var activePllSpeed: Float = 1.0f
    @Volatile
    private var lastAppliedRemoteSeq: Long = 0L
    @Volatile
    private var lastHardSeekAtMs: Long = 0L
    @Volatile
    private var consecutiveLargeDriftCount: Int = 0
    @Volatile
    private var lastLocalTrackChangeAtMs: Long = 0L
    @Volatile
    private var lastLocalCommandVideoId: String = ""
    @Volatile
    var onRemoteVideoSync: ((RemoteSyncState, Long) -> Unit)? = null
    private var accumulatedListenMs: Long = 0L
    private var lastTickMs: Long = 0L
    private var consecutiveFailures: Int = 0
    private var restoredPendingSeekMs: Long = 0L
    private var loadedMediaOnce: Boolean = false
    @Volatile
    private var pendingTogglePlayOnConnect: Boolean = false

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    companion object {
        val SPEED_STEPS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

        /**
         * Pure queue navigator that skips entries marked `isMissing`.
         * Returns -1 when no playable item exists so callers never enter an infinite skip loop.
         */
        fun findNextPlayableIndex(
            queue: List<LibraryTrack>,
            fromIndex: Int,
            isPlayable: (LibraryTrack) -> Boolean
        ): Int {
            if (queue.isEmpty()) return -1
            for (step in 1..queue.size) {
                val candidate = (fromIndex + step).mod(queue.size)
                if (isPlayable(queue[candidate])) return candidate
            }
            return -1
        }

        /**
         * Picks the next unplayed recommendation for Autoplay Radio.
         */
        fun pickNextAutoplayCandidate(
            recommendations: List<SearchItem>,
            existingQueue: List<LibraryTrack>
        ): SearchItem? {
            val playedIds = existingQueue.map { it.videoId }.toSet()
            return recommendations.firstOrNull { !playedIds.contains(it.videoId) }
                ?: recommendations.firstOrNull()
        }

        /**
         * Computes smooth ease-out gain multiplier (0.05..1.0) during the final [crossfadeMs]
         * window of a track, or 1.0 when outside the crossfade zone.
         */
        fun computeCrossfadeGain(remainingMs: Long, crossfadeMs: Long): Float {
            if (crossfadeMs <= 0L || remainingMs >= crossfadeMs) return 1f
            if (remainingMs <= 0L) return 0.05f
            val linear = (remainingMs.toFloat() / crossfadeMs.toFloat()).coerceIn(0f, 1f)
            // Gentle perceptual curve so fade sounds natural to human ears
            return (0.05f + 0.95f * linear * linear).coerceIn(0.05f, 1f)
        }

        fun reorderQueue(
            queue: List<LibraryTrack>,
            currentIndex: Int,
            fromIndex: Int,
            toIndex: Int
        ): Pair<List<LibraryTrack>, Int> {
            if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) {
                return queue to currentIndex
            }
            val nextQ = queue.toMutableList()
            val moved = nextQ.removeAt(fromIndex)
            nextQ.add(toIndex, moved)
            val nextCur = when {
                currentIndex == fromIndex -> toIndex
                fromIndex < currentIndex && toIndex >= currentIndex -> currentIndex - 1
                fromIndex > currentIndex && toIndex <= currentIndex -> currentIndex + 1
                else -> currentIndex
            }
            return nextQ to nextCur
        }
    }

    init {
        restoreSavedSession()
        togetherClient?.onRemoteStateReceived = { remote, clockOffset ->
            scope.launch {
                applyRemoteSyncState(remote, clockOffset)
            }
        }
        togetherClient?.onRoomJoined = { isHost ->
            scope.launch {
                lastAppliedRemoteSeq = 0L
                consecutiveLargeDriftCount = 0
                if (isHost) {
                    // Immediately share the Host's active song upon creating/rejoining a room!
                    broadcastTogetherStateIfAllowed(isHeartbeat = false)
                }
            }
        }
        togetherClient?.onStateRequested = {
            scope.launch {
                // Partner just joined -> push exact live position & play state right away!
                broadcastTogetherStateIfAllowed(isHeartbeat = false)
            }
        }
        togetherClient?.onRoomLeft = {
            scope.launch {
                resetPllSpeedIfNeeded()
                pendingSyncTarget = null
                lastAppliedRemoteSeq = 0L
                consecutiveLargeDriftCount = 0
            }
        }
        togetherClient?.onOnlineConnected = {
            scope.launch {
                pushFriendNowPlayingPresence()
            }
        }
    }

    private fun restoreSavedSession() {
        val snap = libraryStore.loadPlaybackSnapshot() ?: return
        if (snap.queue.isEmpty()) {
            _state.value = _state.value.copy(
                volume = snap.volume.coerceIn(0f, 1f),
                shuffleEnabled = snap.shuffleEnabled,
                repeatMode = snap.repeatMode
            )
            return
        }
        val idx = snap.currentIndex.coerceIn(0, snap.queue.lastIndex)
        val track = snap.queue[idx]
        restoredPendingSeekMs = snap.positionMs.coerceAtLeast(0L)
        _state.value = _state.value.copy(
            queue = snap.queue,
            currentIndex = idx,
            currentTrack = track,
            positionMs = restoredPendingSeekMs,
            durationMs = track.durationSeconds * 1000L,
            volume = snap.volume.coerceIn(0f, 1f),
            shuffleEnabled = snap.shuffleEnabled,
            repeatMode = snap.repeatMode,
            audioSpecLabel = formatTrackSpec(track)
        )
        VeloxLog.info(
            "Player",
            "Restored session: '${track.title}' at ${restoredPendingSeekMs / 1000}s (queue=${snap.queue.size}, vol=${(snap.volume * 100).toInt()}%)",
            "SESSION_RESTORE"
        )
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                consecutiveFailures = 0
                lastTickMs = System.currentTimeMillis()
            } else {
                flushListeningSeconds()
                persistSessionAsync(immediate = true)
            }
            _state.value = _state.value.copy(isPlaying = isPlaying)
            pushWidgetUpdate()
            broadcastTogetherStateIfAllowed(isHeartbeat = false)
            pushFriendNowPlayingPresence()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            val switchingTrack = loadingVideoId.isNotBlank() && loadingVideoId != loadedVideoId
            val ctrl = controller
            val st = ctrl?.playbackState ?: Player.STATE_IDLE
            if (!playWhenReady) {
                _state.value = _state.value.copy(
                    isPlaying = false,
                    isBuffering = if (switchingTrack) _state.value.isBuffering else false
                )
                pushWidgetUpdate()
                if (!switchingTrack) {
                    broadcastTogetherStateIfAllowed(isHeartbeat = false, overrideIsPlaying = false)
                }
            } else {
                val actuallyPlaying = ctrl?.isPlaying == true ||
                    (st == Player.STATE_READY && ctrl?.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE)
                _state.value = _state.value.copy(
                    isPlaying = actuallyPlaying,
                    isBuffering = st == Player.STATE_BUFFERING
                )
                pushWidgetUpdate()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ctrl = controller
            val switchingTrack = loadingVideoId.isNotBlank() && loadingVideoId != loadedVideoId
            val buffering = (playbackState == Player.STATE_BUFFERING && ctrl?.playWhenReady == true) || switchingTrack
            val dur = ctrl?.duration?.takeIf { it > 0 } ?: _state.value.durationMs
            val livePlaying = when (playbackState) {
                Player.STATE_READY -> ctrl?.isPlaying == true ||
                    (ctrl?.playWhenReady == true && ctrl.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE)
                Player.STATE_IDLE, Player.STATE_ENDED -> false
                else -> _state.value.isPlaying
            }
            _state.value = _state.value.copy(
                isPlaying = livePlaying,
                isBuffering = buffering,
                durationMs = dur
            )
            if (playbackState == Player.STATE_READY) {
                consecutiveFailures = 0
                streamRefreshRetryTrackId = ""
                // Compensate for stream extraction + ExoPlayer buffering latency in Listen Together!
                val syncTarget = pendingSyncTarget
                if (syncTarget != null) {
                    val (remote, offsetMs) = syncTarget
                    val ctrl = controller
                    val mediaMatches = ctrl?.currentMediaItem?.mediaId == remote.videoId
                    if (remote.videoId == _state.value.currentTrack?.videoId && mediaMatches && ctrl != null) {
                        pendingSyncTarget = null
                        val freshPos = TogetherSyncClient.computeExpectedPositionMs(
                            basePosMs = remote.positionMs,
                            isPlaying = remote.isPlaying,
                            updatedAtServerTimeMs = remote.updatedAtServerTimeMs,
                            localNowMs = System.currentTimeMillis(),
                            clockOffsetMs = offsetMs
                        )
                        val leadTarget = if (remote.isPlaying) {
                            freshPos + TogetherSyncClient.AUDIO_PIPELINE_LEAD_MS
                        } else {
                            freshPos
                        }
                        val drift = leadTarget - ctrl.currentPosition
                        val delta = kotlin.math.abs(drift)
                        togetherClient?.reportSyncDrift(delta)
                        val now = System.currentTimeMillis()
                        val seekThreshold = if (remote.isHeartbeat) {
                            if (drift >= 0L) TogetherSyncClient.PLL_HEARTBEAT_HARD_SEEK_FORWARD_MS
                            else TogetherSyncClient.PLL_HEARTBEAT_HARD_SEEK_BACKWARD_MS
                        } else {
                            350L
                        }
                        val cooldownOk = !remote.isHeartbeat || (now - lastHardSeekAtMs) >= 4_500L
                        if (delta > seekThreshold && cooldownOk) {
                            suppressSyncBroadcastUntilMs = now + 900L
                            lastHardSeekAtMs = now
                            consecutiveLargeDriftCount = 0
                            ctrl.seekTo(leadTarget)
                            _state.value = _state.value.copy(positionMs = leadTarget)
                            VeloxLog.info("Together", "Post-buffer latency sync -> ${leadTarget}ms (hb=${remote.isHeartbeat})", "SYNC_BUFFER_COMP")
                        } else if (remote.isPlaying && delta > TogetherSyncClient.PLL_DEADZONE_MS) {
                            // Inside PLL zone after micro-rebuffer: glide smoothly without triggering another seek/rebuffer!
                            val corr = TogetherSyncClient.computeSyncCorrection(
                                localPosMs = ctrl.currentPosition,
                                expectedPosMs = freshPos,
                                isPlaying = true,
                                baseSpeed = _state.value.playbackSpeed,
                                isHeartbeat = true
                            )
                            if (kotlin.math.abs(activePllSpeed - corr.targetSpeed) > 0.002f) {
                                activePllSpeed = corr.targetSpeed
                                ctrl.setPlaybackParameters(PlaybackParameters(corr.targetSpeed, _state.value.playbackPitch))
                            }
                        }
                        if (remote.isPlaying && !ctrl.playWhenReady) {
                            suppressSyncBroadcastUntilMs = System.currentTimeMillis() + 900L
                            ctrl.play()
                        } else if (!remote.isPlaying && ctrl.playWhenReady) {
                            suppressSyncBroadcastUntilMs = System.currentTimeMillis() + 900L
                            ctrl.pause()
                        }
                    }
                } else {
                    // Host finished buffering a new track -> broadcast exact playback anchor immediately!
                    broadcastTogetherStateIfAllowed(isHeartbeat = false)
                }
                if (pendingFadeIn) {
                    pendingFadeIn = false
                    startSmoothFadeIn()
                }
            }
            if (playbackState == Player.STATE_ENDED) {
                // Never double-advance if Crossfade already started loading the next track!
                if (loadingVideoId.isNotBlank() && loadingVideoId != loadedVideoId) return
                if (crossfadeTriggeredForTrackId.isNotBlank() && crossfadeTriggeredForTrackId == loadedVideoId) {
                    return
                }
                onTrackEnded()
            }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _state.value = _state.value.copy(repeatMode = repeatMode)
            persistSessionAsync(immediate = true)
        }

        override fun onPlayerError(error: PlaybackException) {
            val cur = _state.value.currentTrack
            val codeName = error.errorCodeName
            val detail = error.cause?.message ?: error.message ?: "Unknown playback failure"
            val msg = "Playback error [$codeName]: $detail"
            VeloxLog.error(
                "Player",
                "Track '${cur?.title ?: "unknown"}' failed ($codeName): $detail",
                codeName,
                error
            )

            if (cur != null && cur.localMediaPath.isNotBlank()) {
                val f = File(cur.localMediaPath)
                val isLocalIoOrDecode = !f.exists() || f.length() == 0L ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED
                if (isLocalIoOrDecode) {
                    libraryStore.markTrackMissing(cur.id, "$codeName: $detail")
                    val updatedQ = _state.value.queue.map {
                        if (it.id == cur.id) it.copy(isMissing = true) else it
                    }
                    _state.value = _state.value.copy(queue = updatedQ)
                }
            } else if (cur != null && cur.videoId.length == 11 &&
                streamRefreshRetryTrackId != cur.videoId &&
                (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            ) {
                // Self-healing: YouTube stream URL expired / 403 gated or transient CDN drop.
                // Deprioritize failing client, force-refresh a CDN-verified URL, and resume seamlessly!
                streamRefreshRetryTrackId = cur.videoId
                val resumeAt = _state.value.positionMs.coerceAtLeast(0L)
                VeloxLog.warn(
                    "Player",
                    "Stream error ($codeName) for '${cur.title}'; rotating client & auto-refreshing URL at ${resumeAt}ms",
                    "STREAM_AUTO_REFRESH"
                )
                ytEngine.deprioritizePreferredClient()
                ytEngine.invalidateCachedMedia(cur.videoId)
                loadAndPlayIndex(_state.value.currentIndex, skipDepth = 0, initialSeekMs = resumeAt, forceFreshExtract = true)
                return
            }

            _state.value = _state.value.copy(
                isPlaying = false,
                isBuffering = false,
                playbackError = msg
            )

            // Guard against infinite skip loops on HTTP/network outages:
            // Local missing files can skip through the queue, while online HTTP errors cap at 2 skips max!
            val q = _state.value.queue
            consecutiveFailures++
            val isLocalTrack = cur != null && cur.localMediaPath.isNotBlank()
            val maxSkips = if (isLocalTrack) q.size else minOf(2, q.size)
            if (q.size > 1 && consecutiveFailures < maxSkips) {
                val nextIdx = findNextPlayableIndex(q, _state.value.currentIndex) { !it.isMissing }
                if (nextIdx >= 0 && nextIdx != _state.value.currentIndex) {
                    VeloxLog.warn("Player", "Auto-skipping broken track -> index $nextIdx (attempt $consecutiveFailures/$maxSkips)", "AUTO_SKIP")
                    loadAndPlayIndex(nextIdx, skipDepth = consecutiveFailures)
                }
            }
        }
    }

    fun connect() {
        if (controller != null) return
        if (controllerFuture?.let { !it.isDone && !it.isCancelled } == true) return
        val token = SessionToken(context, ComponentName(context, VeloxPlaybackService::class.java))
        val future = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    VeloxLog.warn("Player", "MediaController disconnected; auto-reconnecting", "SVC_DISCONN")
                    this@PlayerController.controller = null
                    this@PlayerController.controllerFuture = null
                    loadedMediaOnce = false
                    loadedVideoId = ""
                    restoredPendingSeekMs = _state.value.positionMs.coerceAtLeast(0L)
                    _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
                    // Always auto-reconnect so Play/Pause & lock-screen notification NEVER die after service restarts or icon switches!
                    scope.launch {
                        delay(350L)
                        connect()
                    }
                }
            })
            .buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val ctrl = future.get()
                controller = ctrl
                ctrl.volume = _state.value.volume
                ctrl.setPlaybackParameters(PlaybackParameters(_state.value.playbackSpeed, _state.value.playbackPitch))
                ctrl.addListener(playerListener)
                startProgressTicker()
                VeloxLog.info("Player", "Connected to VeloxPlaybackService", "SVC_CONN")
                // Sync UI immediately if service was already playing in background
                if (ctrl.mediaItemCount > 0) {
                    loadedMediaOnce = true
                    loadedVideoId = ctrl.currentMediaItem?.mediaId.orEmpty().removePrefix(VeloxPlaybackService.PREFIX_TRACK)
                    val dur = ctrl.duration.takeIf { it > 0L } ?: _state.value.durationMs
                    _state.value = _state.value.copy(
                        isPlaying = ctrl.isPlaying,
                        isBuffering = ctrl.playbackState == Player.STATE_BUFFERING && ctrl.playWhenReady,
                        positionMs = ctrl.currentPosition.coerceAtLeast(0L),
                        durationMs = dur
                    )
                }
                if (pendingTogglePlayOnConnect) {
                    pendingTogglePlayOnConnect = false
                    togglePlayPause()
                }
                val pending = pendingSyncTarget
                if (pending != null && loadingVideoId.isBlank()) {
                    applyRemoteSyncState(pending.first, pending.second)
                }
            } catch (t: Throwable) {
                controllerFuture = null
                pendingTogglePlayOnConnect = false
                VeloxLog.error("Player", "Failed to bind MediaSessionService", "SVC_BIND_ERR", t)
                _state.value = _state.value.copy(
                    playbackError = "Audio service unavailable: ${t.message ?: t::class.java.simpleName}"
                )
                scope.launch {
                    delay(1_200L)
                    if (controller == null) connect()
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val ctrl = controller
                val extractingNextTrack = loadingVideoId.isNotBlank() && loadingVideoId != loadedVideoId
                val curTrack = _state.value.currentTrack
                val curVid = curTrack?.videoId.orEmpty()
                val ctrlMediaId = ctrl?.currentMediaItem?.mediaId.orEmpty()
                val mediaMatchesCurrent = curVid.isBlank() ||
                    ctrlMediaId == curVid ||
                    (curTrack != null && ctrlMediaId == "${VeloxPlaybackService.PREFIX_TRACK}${curTrack.id}") ||
                    (loadedMediaOnce && (ctrl?.mediaItemCount ?: 0) > 0 && loadingVideoId.isBlank())
                if (ctrl != null && loadedMediaOnce && !extractingNextTrack && mediaMatchesCurrent) {
                    val pos = ctrl.currentPosition.coerceAtLeast(0L)
                    val dur = ctrl.duration.takeIf { it > 0L }
                        ?: ((curTrack?.durationSeconds ?: 0L) * 1000L)
                    val livePlaying = ctrl.isPlaying
                    val liveBuffering = ctrl.playbackState == Player.STATE_BUFFERING && ctrl.playWhenReady
                    val curState = _state.value
                    if (pos != curState.positionMs ||
                        dur != curState.durationMs ||
                        livePlaying != curState.isPlaying ||
                        liveBuffering != curState.isBuffering
                    ) {
                        _state.value = curState.copy(
                            positionMs = pos,
                            durationMs = dur,
                            isPlaying = livePlaying,
                            isBuffering = liveBuffering
                        )
                    }
                    val now = System.currentTimeMillis()
                    if (ctrl.isPlaying) {
                        if (lastTickMs > 0L) {
                            val delta = (now - lastTickMs).coerceIn(0L, 2000L)
                            accumulatedListenMs += delta
                        }
                        lastTickMs = now

                        // Smooth Crossfade fade-out + seamless early advance before end silence
                        // Never crossfade as a Jam Guest or when Autoplay Radio has no loaded candidates!
                        val cfSec = libraryStore.settings.value.crossfadeSeconds
                        val cfMs = cfSec * 1000L
                        val curTrackId = _state.value.currentTrack?.videoId.orEmpty()
                        val hasNext = !isGuestLockedByHost() && (
                            _state.value.currentIndex + 1 < _state.value.queue.size ||
                                _state.value.repeatMode == Player.REPEAT_MODE_ALL ||
                                (libraryStore.settings.value.autoplayRadioEnabled && _state.value.recommendedTracks.isNotEmpty())
                            )
                        if (cfMs > 0L && dur > cfMs + 2500L && hasNext &&
                            !_state.value.sleepAtEndOfTrack &&
                            _state.value.repeatMode != Player.REPEAT_MODE_ONE
                        ) {
                            val remaining = dur - pos
                            if (remaining in 1L..cfMs) {
                                fadeInJob?.cancel()
                                val gain = computeCrossfadeGain(remaining, cfMs)
                                ctrl.volume = (_state.value.volume * gain).coerceIn(0f, 1f)
                                if (remaining <= 450L && crossfadeTriggeredForTrackId != curTrackId) {
                                    crossfadeTriggeredForTrackId = curTrackId
                                    pendingFadeIn = true
                                    onTrackEnded()
                                }
                            } else if (fadeInJob?.isActive != true) {
                                val targetVol = _state.value.volume
                                if (kotlin.math.abs(ctrl.volume - targetVol) > 0.02f) {
                                    ctrl.volume = targetVol
                                }
                            }
                        } else if (fadeInJob?.isActive != true) {
                            val targetVol = _state.value.volume
                            if (kotlin.math.abs(ctrl.volume - targetVol) > 0.02f) {
                                ctrl.volume = targetVol
                            }
                        }

                        if (now - lastStatsFlushMs >= 10_000L) {
                            lastStatsFlushMs = now
                            flushListeningSeconds()
                        }
                        if (now - lastPersistMs >= 6000L) {
                            lastPersistMs = now
                            persistSessionAsync(immediate = true)
                        }
                        val hasPartner = (togetherClient?.state?.value?.members?.size ?: 0) >= 2
                        val canHeartbeat = togetherClient?.state?.value?.canSendHeartbeat == true
                        if (hasPartner && canHeartbeat && now - lastTogetherHeartbeatMs >= 2500L) {
                            lastTogetherHeartbeatMs = now
                            broadcastTogetherStateIfAllowed(isHeartbeat = true)
                        }
                    } else {
                        lastTickMs = 0L
                        val hasPartner = (togetherClient?.state?.value?.members?.size ?: 0) >= 2
                        val canHeartbeat = togetherClient?.state?.value?.canSendHeartbeat == true
                        if (hasPartner && canHeartbeat && now - lastTogetherHeartbeatMs >= 8000L) {
                            lastTogetherHeartbeatMs = now
                            broadcastTogetherStateIfAllowed(isHeartbeat = true)
                        }
                    }
                }
                delay(180L)
            }
        }
    }

    fun playSingleTrack(track: LibraryTrack, queueContext: List<LibraryTrack> = listOf(track)) {
        if (isGuestLockedByHost()) {
            notifyGuestHostControlled()
            return
        }
        consecutiveFailures = 0
        restoredPendingSeekMs = 0L
        pendingAutoPlayAfterLoad = true
        pendingSyncTarget = null
        val q = if (queueContext.isEmpty()) listOf(track) else queueContext
        val idx = q.indexOfFirst { it.id == track.id || it.videoId == track.videoId }.coerceAtLeast(0)
        _state.value = _state.value.copy(
            queue = q,
            currentIndex = idx,
            currentTrack = q[idx],
            isBuffering = true,
            playbackError = ""
        )
        loadAndPlayIndex(idx, skipDepth = 0)
    }

    /**
     * Seamless VELOX Connect Handoff: starts playing a handed-off PC track at the exact millisecond!
     */
    fun playHandoffTrack(track: LibraryTrack, positionMs: Long, autoPlay: Boolean = true) {
        consecutiveFailures = 0
        restoredPendingSeekMs = 0L
        pendingAutoPlayAfterLoad = autoPlay
        val offline = libraryStore.findDownloadedAudio(track.videoId)
        val resolved = offline ?: track
        _state.value = _state.value.copy(
            queue = listOf(resolved),
            currentIndex = 0,
            currentTrack = resolved,
            isBuffering = true,
            positionMs = positionMs.coerceAtLeast(0L),
            playbackError = ""
        )
        loadAndPlayIndex(0, skipDepth = 0, initialSeekMs = positionMs.coerceAtLeast(0L))
    }

    fun pausePlayback() {
        controller?.pause()
    }

    /**
     * Plays a direct external audio stream (SoundCloud, Bandcamp, direct MP3/M4A/HLS)
     * in VELOX's background Media3 player without polluting YouTube Music Discover history.
     */
    fun playDirectAudioStream(track: LibraryTrack, streamUrl: String, userAgent: String, referer: String = "") {
        if (isGuestLockedByHost()) {
            notifyGuestHostControlled()
            return
        }
        loadJob?.cancel()
        val myGen = ++loadGeneration
        consecutiveFailures = 0
        restoredPendingSeekMs = 0L
        pendingSyncTarget = null
        flushListeningSeconds()
        fadeInJob?.cancel()
        crossfadeTriggeredForTrackId = ""
        loadingVideoId = track.videoId
        _state.value = _state.value.copy(
            queue = listOf(track),
            currentIndex = 0,
            currentTrack = track,
            isBuffering = true,
            positionMs = 0L,
            durationMs = track.durationSeconds * 1000L,
            audioSpecLabel = "STREAM · ${track.qualityLabel}",
            playbackError = ""
        )
        pushWidgetUpdate()

        loadJob = scope.launch {
            if (userAgent.isNotBlank() || referer.isNotBlank()) {
                StreamHeaderRegistry.register(streamUrl, userAgent, referer)
            }
            val (cleanTitle, cleanArtist) = LyricsEngine.cleanDisplayMetadata(track.title, track.artist)
            val artUri = track.thumbnailUrl.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
            val metadata = MediaMetadata.Builder()
                .setTitle(cleanTitle)
                .setArtist(cleanArtist)
                .setArtworkUri(artUri)
                .build()
            val mediaItem = MediaItem.Builder()
                .setMediaId(track.videoId)
                .setUri(Uri.parse(streamUrl))
                .setMediaMetadata(metadata)
                .build()

            var ctrl = controller
            if (ctrl == null) {
                connect()
                delay(450L)
                if (myGen != loadGeneration) return@launch
                ctrl = controller
            }
            if (ctrl != null) {
                loadedMediaOnce = true
                loadedVideoId = track.videoId
                if (loadingVideoId == track.videoId) loadingVideoId = ""
                ctrl.volume = _state.value.volume
                ctrl.setPlaybackParameters(PlaybackParameters(_state.value.playbackSpeed, _state.value.playbackPitch))
                ctrl.setMediaItem(mediaItem)
                ctrl.prepare()
                ctrl.play()
            } else {
                _state.value = _state.value.copy(isBuffering = false, playbackError = "Audio service did not respond")
            }
        }
    }

    fun playFromQueueIndex(index: Int) {
        if (isGuestLockedByHost()) {
            notifyGuestHostControlled()
            return
        }
        if (index !in _state.value.queue.indices) return
        consecutiveFailures = 0
        loadAndPlayIndex(index)
    }

    fun addToQueue(track: LibraryTrack) {
        if (togetherClient?.state?.value?.isInRoom == true) {
            togetherClient.addToSharedQueue(
                videoId = track.videoId,
                title = track.title,
                artist = track.artist,
                durationSeconds = track.durationSeconds,
                thumbnailUrl = track.thumbnailUrl,
                playNext = false
            )
            if (isGuestLockedByHost()) {
                VeloxLog.info("Player", "Added '${track.title}' to shared room queue", "QUEUE_SHARED_ADD")
                return
            }
        }
        val s = _state.value
        if (s.queue.isEmpty() || s.currentTrack == null) {
            playSingleTrack(track, listOf(track))
            return
        }
        val nextQ = s.queue + track
        _state.value = s.copy(queue = nextQ)
        persistSessionAsync(immediate = true)
        if (nextQ.size == s.currentIndex + 2 && track.localMediaPath.isBlank() && track.videoId.length == 11) {
            ytEngine.prefetchMedia(track.videoId)
            broadcastTogetherStateIfAllowed(isHeartbeat = true)
        }
        VeloxLog.info("Player", "Added '${track.title}' to queue (size=${nextQ.size})", "QUEUE_ADD")
    }

    fun playNext(track: LibraryTrack) {
        if (togetherClient?.state?.value?.isInRoom == true) {
            togetherClient.addToSharedQueue(
                videoId = track.videoId,
                title = track.title,
                artist = track.artist,
                durationSeconds = track.durationSeconds,
                thumbnailUrl = track.thumbnailUrl,
                playNext = true
            )
            if (isGuestLockedByHost()) {
                VeloxLog.info("Player", "Added '${track.title}' as Play Next in shared room queue", "QUEUE_SHARED_NEXT")
                return
            }
        }
        val s = _state.value
        if (s.queue.isEmpty() || s.currentTrack == null) {
            playSingleTrack(track, listOf(track))
            return
        }
        val insertAt = (s.currentIndex + 1).coerceIn(0, s.queue.size)
        val nextQ = s.queue.toMutableList().apply { add(insertAt, track) }
        _state.value = s.copy(queue = nextQ)
        persistSessionAsync(immediate = true)
        if (track.localMediaPath.isBlank() && track.videoId.length == 11) {
            ytEngine.prefetchMedia(track.videoId)
        }
        broadcastTogetherStateIfAllowed(isHeartbeat = true)
        VeloxLog.info("Player", "Queued '${track.title}' as Play Next", "QUEUE_NEXT")
    }

    private fun consumeNextSharedQueueTrack(): LibraryTrack? {
        val tc = togetherClient ?: return null
        val st = tc.state.value
        if (!st.isInRoom || st.sharedQueue.isEmpty()) return null
        val next = st.sharedQueue.first()
        tc.removeFromSharedQueue(next.videoId)
        return libraryStore.findDownloadedAudio(next.videoId) ?: LibraryTrack(
            id = "shared_${next.videoId}",
            videoId = next.videoId,
            title = next.title,
            artist = next.artist,
            durationSeconds = next.durationSeconds,
            thumbnailUrl = next.thumbnailUrl
        )
    }

    fun removeFromQueue(index: Int) {
        val s = _state.value
        if (index !in s.queue.indices || index == s.currentIndex) return
        val nextQ = s.queue.toMutableList().apply { removeAt(index) }
        val nextCurIdx = if (index < s.currentIndex) s.currentIndex - 1 else s.currentIndex
        _state.value = s.copy(queue = nextQ, currentIndex = nextCurIdx)
        persistSessionAsync(immediate = true)
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val s = _state.value
        val (nextQ, nextCurIdx) = reorderQueue(s.queue, s.currentIndex, fromIndex, toIndex)
        if (nextQ === s.queue && nextCurIdx == s.currentIndex) return
        _state.value = s.copy(queue = nextQ, currentIndex = nextCurIdx)
        persistSessionAsync(immediate = true)
    }

    fun clearUpcomingQueue() {
        val s = _state.value
        val cur = s.currentTrack ?: return
        if (s.queue.size <= 1) return
        _state.value = s.copy(queue = listOf(cur), currentIndex = 0)
        persistSessionAsync(immediate = true)
    }

    private fun loadAndPlayIndex(
        index: Int,
        skipDepth: Int = 0,
        initialSeekMs: Long = 0L,
        forceFreshExtract: Boolean = false,
        fromRemoteSync: Boolean = false
    ) {
        val q = _state.value.queue
        if (index !in q.indices) return
        val requested = q[index]
        loadJob?.cancel()
        val myGen = ++loadGeneration

        if (requested.localMediaPath.isNotBlank()) {
            val f = File(requested.localMediaPath)
            if (!f.exists() || f.length() <= 0L) {
                libraryStore.markTrackMissing(requested.id, "Local file missing or empty: ${f.name}")
                val updatedQ = q.mapIndexed { i, t -> if (i == index) t.copy(isMissing = true) else t }
                _state.value = _state.value.copy(
                    queue = updatedQ,
                    isBuffering = false,
                    playbackError = "File missing: ${requested.title} — skipping to next track"
                )
                if (skipDepth + 1 < updatedQ.size) {
                    val nextIdx = findNextPlayableIndex(updatedQ, index) { t ->
                        !t.isMissing && (t.localMediaPath.isBlank() ||
                            File(t.localMediaPath).let { it.exists() && it.length() > 0L })
                    }
                    if (nextIdx >= 0 && nextIdx != index) {
                        loadAndPlayIndex(nextIdx, skipDepth = skipDepth + 1)
                    }
                }
                return
            }
        }

        val offline = libraryStore.findDownloadedAudio(requested.videoId)
        val activeTrack = offline ?: requested

        flushListeningSeconds()
        fadeInJob?.cancel()
        // Keep crossfadeTriggeredForTrackId intact while Track A finishes its last ~450ms;
        // it is cleared atomically once ctrl.setMediaItem() swaps in the new track!
        val shouldAutoPlay = pendingAutoPlayAfterLoad
        pendingAutoPlayAfterLoad = true
        loadingVideoId = activeTrack.videoId
        if (!fromRemoteSync) {
            lastLocalTrackChangeAtMs = System.currentTimeMillis()
            lastLocalCommandVideoId = activeTrack.videoId
            consecutiveLargeDriftCount = 0
        }
        // Immediately silence the previous track on an intentional track switch (non-crossfade)
        // so the old song NEVER keeps playing underneath the new track while YouTube extracts!
        if (activeTrack.videoId != loadedVideoId && crossfadeTriggeredForTrackId.isBlank()) {
            controller?.pause()
        }
        _state.value = _state.value.copy(
            currentIndex = index,
            currentTrack = activeTrack,
            isBuffering = true,
            positionMs = initialSeekMs,
            durationMs = activeTrack.durationSeconds * 1000L,
            audioSpecLabel = formatTrackSpec(activeTrack),
            playbackError = ""
        )
        scope.launch(persistDispatcher) {
            if (!activeTrack.isVideo && YouTubeEngine.isLikelyMusicTrack(activeTrack.title, activeTrack.artist, activeTrack.durationSeconds)) {
                libraryStore.recordRecentlyPlayed(activeTrack)
                libraryStore.recordPlayStart(activeTrack)
            }
        }
        persistSessionAsync(immediate = true)
        pushWidgetUpdate()
        refreshRecommendationsForTrack(activeTrack)

        // Zero-Lag Jam Pre-Broadcast: notify partner at t=0ms BEFORE extraction finishes
        // so BOTH phones resolve & buffer the new YouTube track in parallel!
        if (System.currentTimeMillis() >= suppressSyncBroadcastUntilMs &&
            togetherClient?.state?.value?.canControlPlayback == true
        ) {
            togetherClient.broadcastPlaybackState(
                videoId = activeTrack.videoId,
                title = activeTrack.title,
                artist = activeTrack.artist,
                durationSeconds = activeTrack.durationSeconds,
                thumbnailUrl = activeTrack.thumbnailUrl,
                isPlaying = shouldAutoPlay,
                positionMs = initialSeekMs,
                isHeartbeat = false,
                nextVideoId = computeUpcomingNextVideoId(index)
            )
        }

        loadJob = scope.launch {
            try {
            val resolved: Result<Pair<Uri, String?>> = withContext(Dispatchers.IO) {
                val localFile = activeTrack.localMediaPath.takeIf { it.isNotBlank() }?.let { File(it) }
                if (localFile != null && localFile.exists() && localFile.length() > 0L) {
                    Result.success(Uri.fromFile(localFile) to null)
                } else {
                    val firstTry = ytEngine.extract(activeTrack.videoId, forceFresh = forceFreshExtract).mapCatching { extracted ->
                        val bestAudio = extracted.bestAudio
                            ?: error("No playable audio stream for ${activeTrack.videoId}")
                        Uri.parse(bestAudio.url) to bestAudio.userAgent
                    }
                    if (firstTry.isFailure && !forceFreshExtract) {
                        VeloxLog.warn("Player", "First extract failed for '${activeTrack.title}'; auto-retrying fresh", "EXTRACT_RETRY")
                        ytEngine.deprioritizePreferredClient()
                        ytEngine.invalidateCachedMedia(activeTrack.videoId)
                        ytEngine.extract(activeTrack.videoId, forceFresh = true).mapCatching { extracted ->
                            val bestAudio = extracted.bestAudio
                                ?: error("No playable audio stream for ${activeTrack.videoId}")
                            Uri.parse(bestAudio.url) to bestAudio.userAgent
                        }
                    } else {
                        firstTry
                    }
                }
            }

            // Race-condition guard: discard stale extraction if user skipped to another song!
            if (myGen != loadGeneration) return@launch

            if (resolved.isFailure) {
                if (loadingVideoId == activeTrack.videoId) loadingVideoId = ""
                // Pause any previous track so Track A never plays silently under Track B's UI!
                controller?.pause()
                val errMsg = resolved.exceptionOrNull()?.message ?: "Stream unavailable"
                VeloxLog.error("Player", "Could not resolve '${activeTrack.title}': $errMsg", "RESOLVE_ERR")
                _state.value = _state.value.copy(
                    isPlaying = false,
                    isBuffering = false,
                    playbackError = "$errMsg (${activeTrack.title})"
                )
                return@launch
            }

            val (uri, ua) = resolved.getOrThrow()
            if (!ua.isNullOrBlank()) {
                StreamHeaderRegistry.register(uri.toString(), ua)
            }

            val artUri = activeTrack.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
                ?.let { Uri.fromFile(File(it)) }
                ?: activeTrack.thumbnailUrl.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }

            val (cleanTitle, cleanArtist) = LyricsEngine.cleanDisplayMetadata(activeTrack.title, activeTrack.artist)
            val metadata = MediaMetadata.Builder()
                .setTitle(cleanTitle)
                .setArtist(cleanArtist)
                .setArtworkUri(artUri)
                .build()

            val mediaItem = MediaItem.Builder()
                .setMediaId(activeTrack.videoId)
                .setUri(uri)
                .setMediaMetadata(metadata)
                .build()

            var ctrl = controller
            if (ctrl == null) {
                connect()
                var waitedMs = 0L
                while (controller == null && waitedMs < 2_000L) {
                    delay(100L)
                    waitedMs += 100L
                    if (myGen != loadGeneration) return@launch
                }
                ctrl = controller
            }

            if (ctrl != null) {
                loadedMediaOnce = true
                loadedVideoId = activeTrack.videoId
                crossfadeTriggeredForTrackId = ""
                if (loadingVideoId == activeTrack.videoId) loadingVideoId = ""
                ctrl.volume = if (pendingFadeIn) (_state.value.volume * 0.08f) else _state.value.volume
                ctrl.setPlaybackParameters(PlaybackParameters(_state.value.playbackSpeed, _state.value.playbackPitch))
                ctrl.setMediaItem(mediaItem)
                ctrl.prepare()
                if (initialSeekMs > 0L) {
                    ctrl.seekTo(initialSeekMs)
                }
                if (shouldAutoPlay) {
                    ctrl.play()
                } else {
                    ctrl.pause()
                }
                // Pass initialSeekMs explicitly so async MediaController IPC never leaks the previous track's position!
                broadcastTogetherStateIfAllowed(
                    isHeartbeat = false,
                    overridePositionMs = initialSeekMs,
                    overrideIsPlaying = shouldAutoPlay
                )
                pushFriendNowPlayingPresence()
                // Predictive Next-Track Prefetch: pre-warm the next song in queue so Skip Next starts in 0ms!
                val nextInQueue = _state.value.queue.getOrNull(index + 1)
                if (nextInQueue != null && nextInQueue.localMediaPath.isBlank() && nextInQueue.videoId.length == 11) {
                    ytEngine.prefetchMedia(nextInQueue.videoId)
                }
            } else {
                if (loadingVideoId == activeTrack.videoId) loadingVideoId = ""
                VeloxLog.error("Player", "MediaController still null after reconnect", "CTRL_NULL")
                _state.value = _state.value.copy(
                    isBuffering = false,
                    playbackError = "Audio service did not respond"
                )
            }
            } finally {
                if (myGen == loadGeneration && loadingVideoId == activeTrack.videoId) {
                    loadingVideoId = ""
                }
            }
        }
    }

    private fun refreshRecommendationsForTrack(track: LibraryTrack) {
        if (track.videoId.length != 11) return
        if (lastRelatedVideoId == track.videoId && _state.value.recommendedTracks.isNotEmpty()) return
        lastRelatedVideoId = track.videoId
        relatedJob?.cancel()
        _state.value = _state.value.copy(isLoadingRecommendations = true)
        relatedJob = scope.launch {
            val res = ytEngine.fetchRelatedTracks(track.videoId, fallbackArtist = track.artist, musicOnly = true)
            res.onSuccess { items ->
                _state.value = _state.value.copy(
                    recommendedTracks = items,
                    isLoadingRecommendations = false
                )
                // If at end of queue with Autoplay Radio enabled, pre-warm #1 recommended track!
                val st = _state.value
                if (st.currentIndex >= st.queue.lastIndex && libraryStore.settings.value.autoplayRadioEnabled) {
                    pickNextAutoplayCandidate(items, st.queue)?.videoId?.let { vid ->
                        ytEngine.prefetchMedia(vid)
                    }
                }
            }.onFailure { err ->
                VeloxLog.warn("Player", "Related tracks unavailable for ${track.videoId}", "REL_UNAVAIL", err)
                _state.value = _state.value.copy(isLoadingRecommendations = false)
            }
        }
    }

    fun togglePlayPause() {
        if (isGuestLockedByHost()) {
            notifyGuestHostControlled()
            return
        }
        // If a new track is currently extracting, never resume the stale previous MediaItem underneath!
        if (loadingVideoId.isNotBlank() && loadingVideoId != loadedVideoId) {
            pendingAutoPlayAfterLoad = !pendingAutoPlayAfterLoad
            return
        }
        val s = _state.value
        val ctrl = controller
        if (ctrl == null) {
            pendingTogglePlayOnConnect = true
            connect()
            return
        }
        val curTrack = s.currentTrack
        val ctrlMediaId = ctrl.currentMediaItem?.mediaId.orEmpty()
        val mediaMismatch = curTrack != null && ctrlMediaId.isNotBlank() &&
            ctrlMediaId != curTrack.videoId &&
            ctrlMediaId != "${VeloxPlaybackService.PREFIX_TRACK}${curTrack.id}"
        val needsReload = !loadedMediaOnce ||
            ctrl.mediaItemCount == 0 ||
            ctrl.playbackState == Player.STATE_IDLE ||
            mediaMismatch
        if (needsReload && curTrack != null && s.currentIndex in s.queue.indices) {
            val resumeAt = if (restoredPendingSeekMs > 0L) restoredPendingSeekMs else s.positionMs
            restoredPendingSeekMs = 0L
            pendingAutoPlayAfterLoad = true
            loadAndPlayIndex(s.currentIndex, skipDepth = 0, initialSeekMs = resumeAt)
            return
        }
        val shouldPause = ctrl.isPlaying ||
            (ctrl.playWhenReady && ctrl.playbackState != Player.STATE_ENDED) ||
            s.isPlaying
        if (shouldPause) {
            ctrl.pause()
            _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
            persistSessionAsync(immediate = true)
        } else {
            if (ctrl.playbackState == Player.STATE_ENDED) {
                ctrl.seekTo(0L)
            }
            ctrl.play()
            _state.value = _state.value.copy(
                isPlaying = ctrl.playbackState == Player.STATE_READY,
                isBuffering = ctrl.playbackState == Player.STATE_BUFFERING
            )
        }
    }

    /** Pauses background music when the in-app Video Player opens to guarantee zero audio collision. */
    fun pauseIfPlaying(): Boolean {
        val wasPlaying = controller?.isPlaying == true || _state.value.isPlaying
        if (wasPlaying) {
            controller?.pause()
            persistSessionAsync(immediate = true)
        }
        return wasPlaying
    }

    /** Seamlessly resumes background music at the exact timestamp where Video Mode closed. */
    fun resumeAtPosition(positionMs: Long, shouldPlay: Boolean) {
        val clamped = positionMs.coerceAtLeast(0L)
        if (loadedMediaOnce) {
            controller?.seekTo(clamped)
            _state.value = _state.value.copy(positionMs = clamped)
            if (shouldPlay) controller?.play()
        } else if (shouldPlay && _state.value.currentTrack != null && _state.value.currentIndex in _state.value.queue.indices) {
            loadAndPlayIndex(_state.value.currentIndex, skipDepth = 0, initialSeekMs = clamped)
        }
    }

    private fun isGuestLockedByHost(): Boolean {
        val st = togetherClient?.state?.value ?: return false
        return st.isLockedByHostOnly
    }

    private fun notifyGuestHostControlled() {
        val isEn = libraryStore.settings.value.language == "en"
        togetherClient?.onInfoBanner?.invoke(
            if (isEn) "Host controls playback in this Jam" else "Bu Jam oturumunu Host yönetiyor"
        )
    }

    fun seekTo(positionMs: Long) {
        if (isGuestLockedByHost()) {
            notifyGuestHostControlled()
            return
        }
        pendingSyncTarget = null
        val clamped = positionMs.coerceAtLeast(0L)
        controller?.seekTo(clamped)
        _state.value = _state.value.copy(positionMs = clamped)
        persistSessionAsync(immediate = false)
        broadcastTogetherStateIfAllowed(isHeartbeat = false)
    }

    private fun computeUpcomingNextVideoId(fromIndex: Int = _state.value.currentIndex): String {
        val st = _state.value
        val nextInQueue = st.queue.getOrNull(fromIndex + 1)?.videoId.orEmpty()
        if (nextInQueue.length == 11) return nextInQueue
        if (libraryStore.settings.value.autoplayRadioEnabled) {
            val radioNext = pickNextAutoplayCandidate(st.recommendedTracks, st.queue)?.videoId.orEmpty()
            if (radioNext.length == 11) return radioNext
        }
        return ""
    }

    private fun resetPllSpeedIfNeeded() {
        val base = _state.value.playbackSpeed
        if (kotlin.math.abs(activePllSpeed - base) > 0.002f) {
            activePllSpeed = base
            controller?.setPlaybackParameters(PlaybackParameters(base, _state.value.playbackPitch))
        }
    }

    /**
     * Broadcasts current track/position/playState to VELOX Together room when this device
     * has control rights and isn't currently applying an incoming remote command.
     */
    fun broadcastTogetherStateIfAllowed(
        isHeartbeat: Boolean = false,
        overridePositionMs: Long? = null,
        overrideIsPlaying: Boolean? = null
    ) {
        val client = togetherClient ?: return
        val st = client.state.value
        if (isHeartbeat && !st.canSendHeartbeat) return
        if (!isHeartbeat && !st.canControlPlayback) return
        if (System.currentTimeMillis() < suppressSyncBroadcastUntilMs) return
        // Never broadcast Track B's videoId with Track A's old ExoPlayer position while extracting!
        if (loadingVideoId.isNotBlank() && loadingVideoId != loadedVideoId) return
        val cur = _state.value.currentTrack ?: return
        val ctrl = controller
        val mediaMatches = ctrl != null && ctrl.currentMediaItem?.mediaId == cur.videoId
        val pos = overridePositionMs?.coerceAtLeast(0L) ?: if (loadedMediaOnce && mediaMatches) {
            ctrl!!.currentPosition.coerceAtLeast(0L)
        } else {
            _state.value.positionMs
        }
        val playing = overrideIsPlaying ?: if (loadedMediaOnce && mediaMatches) {
            ctrl!!.isPlaying || (ctrl.playWhenReady && ctrl.playbackState == Player.STATE_BUFFERING)
        } else {
            _state.value.isPlaying
        }
        client.broadcastPlaybackState(
            videoId = cur.videoId,
            title = cur.title,
            artist = cur.artist,
            durationSeconds = cur.durationSeconds,
            thumbnailUrl = cur.thumbnailUrl,
            isPlaying = playing,
            positionMs = pos,
            isHeartbeat = isHeartbeat,
            nextVideoId = computeUpcomingNextVideoId()
        )
    }

    private fun pushFriendNowPlayingPresence() {
        val client = togetherClient ?: return
        if (!client.state.value.isOnline) return
        val cur = _state.value.currentTrack ?: return
        val (cleanTitle, cleanArtist) = LyricsEngine.cleanDisplayMetadata(cur.title, cur.artist)
        client.updateNowPlayingPresence(cleanTitle, cleanArtist, _state.value.isPlaying)
    }

    private fun applyRemoteSyncState(remote: RemoteSyncState, clockOffsetMs: Long) {
        val nowMs = System.currentTimeMillis()
        // Monotonic state sequence guard: drop out-of-order or duplicate frames
        if (remote.stateSeq > 0L) {
            if (remote.stateSeq <= lastAppliedRemoteSeq) return
            lastAppliedRemoteSeq = remote.stateSeq
        }

        // Shield freshly tapped local track from being reverted by an in-flight stale HEARTBEAT
        if (remote.isHeartbeat &&
            lastLocalCommandVideoId.isNotBlank() &&
            remote.videoId != lastLocalCommandVideoId &&
            (nowMs - lastLocalTrackChangeAtMs) < 8_000L
        ) {
            return
        }

        suppressSyncBroadcastUntilMs = nowMs + 900L

        // Watch Together routing: if partner is watching a synced video, pause audio and delegate to Video Player!
        if (remote.isVideoMode && remote.videoId.length == 11) {
            pendingSyncTarget = null
            if (controller?.isPlaying == true) {
                controller?.pause()
            }
            onRemoteVideoSync?.invoke(remote, clockOffsetMs)
            return
        } else {
            onRemoteVideoSync?.invoke(remote, clockOffsetMs)
        }

        // Queue-Ahead Prefetch: silently pre-warm Host's NEXT track in RAM for <200ms switches!
        if (remote.nextVideoId.length == 11 && remote.nextVideoId != lastPrefetchedSyncNextId) {
            lastPrefetchedSyncNextId = remote.nextVideoId
            ytEngine.prefetchMedia(remote.nextVideoId)
        }

        val expectedPos = TogetherSyncClient.computeExpectedPositionMs(
            basePosMs = remote.positionMs,
            isPlaying = remote.isPlaying,
            updatedAtServerTimeMs = remote.updatedAtServerTimeMs,
            localNowMs = nowMs,
            clockOffsetMs = clockOffsetMs
        )

        val cur = _state.value.currentTrack
        // Stability guard: if we are ALREADY extracting/loading this exact videoId, NEVER cancel
        // loadJob or seek the old ExoPlayer item! Just refresh pendingSyncTarget so STATE_READY
        // snaps straight to the newest Host timestamp!
        if (loadingVideoId == remote.videoId) {
            pendingAutoPlayAfterLoad = remote.isPlaying
            pendingSyncTarget = remote to clockOffsetMs
            return
        }

        // Self-healing track match: rely on loadedVideoId (set ONLY after MediaItem actually loads!)
        // so a transient 4G extraction error on Song B automatically retries on the next heartbeat!
        val sameTrack = loadedMediaOnce && loadedVideoId == remote.videoId

        if (!sameTrack) {
            if (cur?.videoId == remote.videoId && (nowMs - lastSyncLoadAttemptMs) < 3000L) {
                // Cooldown before retrying a failed extraction so we never spam YouTube
                return
            }
            lastSyncLoadAttemptMs = nowMs
            consecutiveLargeDriftCount = 0
            resetPllSpeedIfNeeded()
            val track = libraryStore.findDownloadedAudio(remote.videoId) ?: LibraryTrack(
                id = "together_${remote.videoId}",
                videoId = remote.videoId,
                title = remote.title,
                artist = remote.artist,
                durationSeconds = remote.durationSeconds,
                thumbnailUrl = remote.thumbnailUrl
            )
            pendingAutoPlayAfterLoad = remote.isPlaying
            pendingSyncTarget = remote to clockOffsetMs
            val q = listOf(track)
            _state.value = _state.value.copy(
                queue = q,
                currentIndex = 0,
                currentTrack = track,
                isBuffering = true,
                playbackError = ""
            )
            VeloxLog.info("Together", "Sync loading '${track.title}' @ ${expectedPos}ms", "SYNC_LOAD")
            loadAndPlayIndex(0, skipDepth = 0, initialSeekMs = expectedPos, fromRemoteSync = true)
            return
        }

        val ctrl = controller
        if (ctrl == null) {
            pendingAutoPlayAfterLoad = remote.isPlaying
            pendingSyncTarget = remote to clockOffsetMs
            connect()
            return
        }
        // If ExoPlayer hasn't finished swapping to this MediaItem or is buffering, refresh pendingSyncTarget
        if (ctrl.playbackState == Player.STATE_BUFFERING || ctrl.currentMediaItem?.mediaId != remote.videoId) {
            pendingAutoPlayAfterLoad = remote.isPlaying
            pendingSyncTarget = remote to clockOffsetMs
            if (remote.isPlaying && !ctrl.playWhenReady) {
                ctrl.play()
            } else if (!remote.isPlaying && ctrl.playWhenReady) {
                ctrl.pause()
            }
            return
        }
        pendingSyncTarget = null
        if (remote.isPlaying && !ctrl.isPlaying) {
            ctrl.play()
        } else if (!remote.isPlaying && ctrl.isPlaying) {
            ctrl.pause()
        }

        val localPos = ctrl.currentPosition.coerceAtLeast(0L)
        val corr = TogetherSyncClient.computeSyncCorrection(
            localPosMs = localPos,
            expectedPosMs = expectedPos,
            isPlaying = remote.isPlaying,
            baseSpeed = _state.value.playbackSpeed,
            isHeartbeat = remote.isHeartbeat
        )
        togetherClient?.reportSyncDrift(kotlin.math.abs(corr.driftMs))

        if (corr.hardSeekToMs != null) {
            if (remote.isHeartbeat) {
                consecutiveLargeDriftCount++
                val absDrift = kotlin.math.abs(corr.driftMs)
                val cooldownMs = if (absDrift >= 3_500L) 2_000L else 4_500L
                val confirmed = absDrift >= 3_500L || consecutiveLargeDriftCount >= 2
                if (!confirmed || (nowMs - lastHardSeekAtMs) < cooldownMs) {
                    // Single-packet 4G jitter or inside cooldown: smoothly nudge speed instead of rewinding!
                    val base = _state.value.playbackSpeed
                    val nudge = (if (corr.driftMs > 0L) base + 0.06f else base - 0.06f).coerceIn(0.5f, 2.0f)
                    if (kotlin.math.abs(activePllSpeed - nudge) > 0.002f) {
                        activePllSpeed = nudge
                        ctrl.setPlaybackParameters(PlaybackParameters(nudge, _state.value.playbackPitch))
                    }
                    return
                }
            }
            consecutiveLargeDriftCount = 0
            lastHardSeekAtMs = nowMs
            resetPllSpeedIfNeeded()
            ctrl.seekTo(corr.hardSeekToMs)
            _state.value = _state.value.copy(positionMs = corr.hardSeekToMs)
            VeloxLog.info(
                "Together",
                "Hard drift sync: local=${localPos}ms -> target=${corr.hardSeekToMs}ms (drift=${corr.driftMs}ms, hb=${remote.isHeartbeat})",
                "TOGETHER_DRIFT_FIX"
            )
        } else {
            consecutiveLargeDriftCount = 0
            if (kotlin.math.abs(activePllSpeed - corr.targetSpeed) > 0.002f) {
                activePllSpeed = corr.targetSpeed
                ctrl.setPlaybackParameters(PlaybackParameters(corr.targetSpeed, _state.value.playbackPitch))
            }
        }
    }

    fun setVolume(volume: Float) {
        fadeInJob?.cancel()
        val clamped = volume.coerceIn(0f, 1f)
        controller?.volume = clamped
        _state.value = _state.value.copy(volume = clamped)
        persistSessionAsync(immediate = false)
    }

    private fun startSmoothFadeIn() {
        val ctrl = controller ?: return
        val cfSec = libraryStore.settings.value.crossfadeSeconds
        if (cfSec <= 0) {
            ctrl.volume = _state.value.volume
            return
        }
        fadeInJob?.cancel()
        val steps = 16
        val totalMs = minOf(cfSec * 450L, 2200L)
        val stepDelay = (totalMs / steps).coerceAtLeast(40L)
        fadeInJob = scope.launch {
            for (i in 1..steps) {
                if (!isActive) break
                val frac = i.toFloat() / steps.toFloat()
                val targetVol = _state.value.volume
                controller?.volume = (targetVol * (0.08f + 0.92f * frac)).coerceIn(0f, 1f)
                delay(stepDelay)
            }
            controller?.volume = _state.value.volume
        }
    }

    fun cyclePlaybackSpeed() {
        val cur = _state.value.playbackSpeed
        val idx = SPEED_STEPS.indexOfFirst { kotlin.math.abs(it - cur) < 0.05f }
        val next = SPEED_STEPS[(idx + 1) % SPEED_STEPS.size]
        setPlaybackSpeed(next)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        val pitch = 1.0f
        controller?.setPlaybackParameters(PlaybackParameters(clamped, pitch))
        _state.value = _state.value.copy(
            playbackSpeed = clamped,
            playbackPitch = pitch,
            audioMoodPreset = AudioMoodPreset.NORMAL
        )
    }

    /** Applies 1-tap Night / Slowed / Nightcore speed+pitch aesthetic smoothly via Media3. */
    fun setAudioMoodPreset(preset: AudioMoodPreset) {
        val s = preset.speed.coerceIn(0.5f, 2.0f)
        val p = preset.pitch.coerceIn(0.5f, 2.0f)
        controller?.setPlaybackParameters(PlaybackParameters(s, p))
        _state.value = _state.value.copy(
            playbackSpeed = s,
            playbackPitch = p,
            audioMoodPreset = preset
        )
    }

    fun skipNext() {
        if (isGuestLockedByHost()) {
            notifyGuestHostControlled()
            return
        }
        val s = _state.value
        if (s.queue.isEmpty()) return
        consecutiveFailures = 0
        pendingAutoPlayAfterLoad = true
        consumeNextSharedQueueTrack()?.let { nextShared ->
            playSingleTrack(nextShared, listOf(nextShared))
            return
        }
        if (!s.shuffleEnabled && s.currentIndex + 1 >= s.queue.size &&
            s.repeatMode == Player.REPEAT_MODE_OFF &&
            libraryStore.settings.value.autoplayRadioEnabled
        ) {
            triggerAutoplayRadioNext()
            return
        }
        val nextIdx = if (s.shuffleEnabled && s.queue.size > 1) {
            val candidates = s.queue.indices.filter { it != s.currentIndex && !s.queue[it].isMissing }
            candidates.randomOrNull() ?: (s.currentIndex + 1) % s.queue.size
        } else {
            findNextPlayableIndex(s.queue, s.currentIndex) { !it.isMissing }
                .takeIf { it >= 0 } ?: (s.currentIndex + 1) % s.queue.size
        }
        loadAndPlayIndex(nextIdx)
    }

    fun skipPrevious() {
        if (isGuestLockedByHost()) {
            notifyGuestHostControlled()
            return
        }
        val s = _state.value
        if (s.queue.isEmpty()) return
        pendingAutoPlayAfterLoad = true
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
        // Single auto-advance authority in a Jam room: only the Host advances when a track ends!
        val jamState = togetherClient?.state?.value
        if (jamState != null && jamState.isInRoom && !jamState.isHost) {
            resetPllSpeedIfNeeded()
            _state.value = s.copy(isPlaying = false)
            return
        }
        if (s.sleepAtEndOfTrack) {
            _state.value = s.copy(sleepAtEndOfTrack = false, isPlaying = false)
            controller?.pause()
            controller?.volume = s.volume
            persistSessionAsync(immediate = true)
            VeloxLog.info("Player", "Sleep timer stopped playback at end of current track", "SLEEP_TRACK_END")
            return
        }
        when (s.repeatMode) {
            Player.REPEAT_MODE_ONE -> {
                seekTo(0L)
                controller?.play()
            }
            Player.REPEAT_MODE_ALL -> skipNext()
            else -> {
                consumeNextSharedQueueTrack()?.let { nextShared ->
                    playSingleTrack(nextShared, listOf(nextShared))
                    return
                }
                if (s.shuffleEnabled && s.queue.size > 1) {
                    val candidates = s.queue.indices.filter { it != s.currentIndex && !s.queue[it].isMissing }
                    val pick = candidates.randomOrNull()
                    if (pick != null) {
                        loadAndPlayIndex(pick)
                        return
                    }
                }
                if (s.currentIndex + 1 < s.queue.size) {
                    loadAndPlayIndex(s.currentIndex + 1)
                } else if (libraryStore.settings.value.autoplayRadioEnabled) {
                    triggerAutoplayRadioNext()
                }
            }
        }
    }

    private fun triggerAutoplayRadioNext() {
        val s = _state.value
        val candidate = pickNextAutoplayCandidate(s.recommendedTracks, s.queue)
        if (candidate != null) {
            appendAndPlayRadioItem(candidate)
            return
        }
        // If recommendations haven't finished loading yet, fetch on demand (strictly music)
        val cur = s.currentTrack ?: return
        scope.launch {
            val fresh = ytEngine.fetchRelatedTracks(cur.videoId, cur.artist, musicOnly = true).getOrDefault(emptyList())
            if (fresh.isNotEmpty()) {
                _state.value = _state.value.copy(recommendedTracks = fresh)
                pickNextAutoplayCandidate(fresh, _state.value.queue)?.let { appendAndPlayRadioItem(it) }
            }
        }
    }

    private fun appendAndPlayRadioItem(item: SearchItem) {
        val track = libraryStore.findDownloadedAudio(item.videoId) ?: LibraryTrack(
            id = "radio_${item.videoId}",
            videoId = item.videoId,
            title = item.title,
            artist = item.artist,
            durationSeconds = item.durationSeconds,
            thumbnailUrl = item.thumbnailUrl
        )
        val nextQ = _state.value.queue + track
        val nextIdx = nextQ.lastIndex
        _state.value = _state.value.copy(queue = nextQ)
        VeloxLog.info("Player", "Autoplay Radio queued '${track.title}'", "AUTOPLAY_NEXT")
        loadAndPlayIndex(nextIdx)
    }

    fun toggleShuffle() {
        _state.value = _state.value.copy(shuffleEnabled = !_state.value.shuffleEnabled)
        persistSessionAsync(immediate = true)
    }

    fun cycleRepeatMode() {
        val next = when (_state.value.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        _state.value = _state.value.copy(repeatMode = next)
        persistSessionAsync(immediate = true)
    }

    fun setSleepAtEndOfTrack(enabled: Boolean) {
        sleepTimerJob?.cancel()
        _state.value = _state.value.copy(
            sleepTimerRemainingSec = 0,
            sleepAtEndOfTrack = enabled
        )
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _state.value = _state.value.copy(sleepTimerRemainingSec = 0, sleepAtEndOfTrack = false)
            return
        }
        var remSec = minutes * 60
        _state.value = _state.value.copy(sleepTimerRemainingSec = remSec, sleepAtEndOfTrack = false)
        sleepTimerJob = scope.launch {
            while (remSec > 0 && isActive) {
                delay(1000L)
                remSec--
                _state.value = _state.value.copy(sleepTimerRemainingSec = remSec)
            }
            if (remSec <= 0) {
                controller?.pause()
                persistSessionAsync(immediate = true)
            }
        }
    }

    private fun flushListeningSeconds() {
        val deltaSec = accumulatedListenMs / 1000L
        if (deltaSec <= 0L) return
        accumulatedListenMs %= 1000L
        val track = _state.value.currentTrack ?: return
        scope.launch(persistDispatcher) {
            libraryStore.addListenedSeconds(track, deltaSec)
        }
    }

    private fun pushWidgetUpdate() {
        val s = _state.value
        val cur = s.currentTrack
        val (cleanTitle, cleanArtist) = if (cur != null) {
            LyricsEngine.cleanDisplayMetadata(cur.title, cur.artist)
        } else {
            "" to ""
        }
        scope.launch(Dispatchers.IO) {
            VeloxWidgetProvider.updateAllWidgets(
                context = context,
                title = cleanTitle,
                artist = cleanArtist,
                localCoverPath = cur?.localCoverPath.orEmpty(),
                isPlaying = s.isPlaying
            )
        }
    }

    /**
     * Serialized off-main-thread atomic session persistence with 300ms debounce for sliders
     * so fd.sync() NEVER blocks UI rendering frames during seek/volume drags.
     */
    private fun persistSessionAsync(immediate: Boolean) {
        val s = _state.value
        val (slicedQueue, adjustedIndex) = if (s.queue.size <= 100) {
            s.queue to s.currentIndex
        } else {
            val curIdx = s.currentIndex.coerceIn(0, s.queue.lastIndex)
            val start = (curIdx - 25).coerceIn(0, s.queue.size - 100)
            s.queue.subList(start, start + 100) to (curIdx - start)
        }
        val snapshot = PlaybackSnapshot(
            queue = slicedQueue,
            currentIndex = adjustedIndex,
            positionMs = s.positionMs,
            volume = s.volume,
            shuffleEnabled = s.shuffleEnabled,
            repeatMode = s.repeatMode
        )
        persistDebounceJob?.cancel()
        persistDebounceJob = scope.launch(persistDispatcher) {
            if (!immediate) delay(300L)
            libraryStore.savePlaybackSnapshot(snapshot)
        }
    }

    private fun formatTrackSpec(track: LibraryTrack): String {
        val source = if (track.isDownloaded) "OFFLINE" else "STREAM"
        val br = if (track.bitrateKbps > 0) " · ${track.bitrateKbps} kbps" else ""
        val tag = if (track.isUntagged) " · UNTAGGED" else ""
        return "$source · ${track.qualityLabel}$br$tag"
    }

    fun release() {
        flushListeningSeconds()
        persistSessionAsync(immediate = true)
        loadJob?.cancel()
        progressJob?.cancel()
        sleepTimerJob?.cancel()
        relatedJob?.cancel()
        fadeInJob?.cancel()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
    }
}
