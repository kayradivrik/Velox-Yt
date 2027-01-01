package com.velox.studio.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.velox.studio.MainActivity
import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.SponsorSegment
import com.velox.studio.core.VeloxLog
import com.velox.studio.core.VideoChaptersAndSponsor
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.ExtractedMedia
import com.velox.studio.data.SearchItem
import com.velox.studio.player.YouTubeChunkedDataSource
import kotlinx.coroutines.delay
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class VideoPlayerRequest(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String = "",
    val sourceUrl: String = "",
    val localFilePath: String = "",
    val mediaStoreUri: String = "",
    val initialPositionMs: Long = 0L,
    val resumeAudioOnClose: Boolean = false
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Native Media3 In-App Video Player (Portrait Theater + Immersive Fullscreen Landscape).
 * - Zero audio collision: automatically pauses background music on entry and restores on close.
 * - Supports both offline 1080p/4K local MP4 files AND ad-free live YouTube 1080p adaptive streaming
 *   via ExoPlayer MergingMediaSource with on-the-fly quality switching (1080p/720p/480p/360p).
 * - Custom sleek VELOX Cinema overlay: double-tap +/-10s seek, auto-hide controls, speed, Fit/Zoom.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VeloxVideoPlayerScreen(
    request: VideoPlayerRequest,
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onSwitchRequest: (VideoPlayerRequest) -> Unit,
    onDownloadVideo: (String) -> Unit,
    onClose: (lastPositionMs: Long, wasPlaying: Boolean) -> Unit
) {
    val pal = LocalVeloxPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val activity = remember(context) { context.findActivity() }
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isInPipMode by viewModel.isInPipMode.collectAsState()

    val activeUaRef = remember { AtomicReference("") }
    val activeRefererRef = remember { AtomicReference("") }
    // Share the existing warm HTTP/2 + TLS 1.3 connection pool + 2 MiB chunked Range bursts
    val dataSourceFactory = remember(context) {
        val warmClient = viewModel.youtubeEngine.httpClient.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .addInterceptor { chain ->
                val ua = activeUaRef.get()
                val ref = activeRefererRef.get()
                val orig = chain.request()
                val req = if (ua.isNotBlank() || ref.isNotBlank()) {
                    orig.newBuilder().apply {
                        if (ua.isNotBlank()) header("User-Agent", ua)
                        if (ref.isNotBlank()) header("Referer", ref)
                    }.build()
                } else {
                    orig
                }
                chain.proceed(req)
            }
            .build()
        val httpFactory = OkHttpDataSource.Factory(warmClient)
        val chunkedHttp = YouTubeChunkedDataSource.Factory(httpFactory)
        DefaultDataSource.Factory(context, chunkedHttp)
    }

    val exoPlayer = remember(context) {
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        // Ultra-responsive LoadControl: 450ms first-frame startup + 10s RAM back-buffer for 0ms -10s replay!
        val fastLoadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                12_000, // minBufferMs
                35_000, // maxBufferMs
                450,    // bufferForPlaybackMs (5.5x faster first frame than 2500ms default!)
                1_000   // bufferForPlaybackAfterRebufferMs (5x faster seek recovery!)
            )
            .setBackBuffer(10_000, true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(fastLoadControl)
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setSeekParameters(SeekParameters.CLOSEST_SYNC)
            }
    }

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(request.initialPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var errorMsg by remember { mutableStateOf("") }
    var retryNonce by remember { mutableIntStateOf(0) }

    var controlsVisible by remember { mutableStateOf(true) }
    var doubleTapHint by remember { mutableStateOf("") }
    var zoomFill by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }

    var extractedMedia by remember(request.videoId) { mutableStateOf<ExtractedMedia?>(null) }
    var selectedMaxHeight by remember { mutableIntStateOf(if (viewModel.isOnUnmeteredWifi()) 1080 else 720) }
    var activePlan by remember(request.videoId) { mutableStateOf<YouTubeEngine.VideoPlaybackPlan?>(null) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var relatedVideos by remember(request.videoId) { mutableStateOf<List<SearchItem>>(emptyList()) }
    var isTouchLocked by remember { mutableStateOf(false) }
    var showUnlockPill by remember { mutableStateOf(false) }
    var autoRefreshedVideoId by remember { mutableStateOf("") }
    var resumeOverrideMs by remember { mutableLongStateOf(-1L) }
    var sponsorSegments by remember(request.videoId) { mutableStateOf<List<SponsorSegment>>(emptyList()) }
    var skippedSponsorKeys by remember(request.videoId) { mutableStateOf<Set<Long>>(emptySet()) }
    var sponsorSkipToast by remember { mutableStateOf("") }
    val settings by viewModel.libraryStore.settings.collectAsState()
    val together by viewModel.togetherClient.state.collectAsState()
    val remoteVideoSync by viewModel.remoteVideoSyncState.collectAsState()
    val isTr = settings.language != "en"
    var lastVideoHardSeekAtMs by remember { mutableLongStateOf(0L) }
    var lastVideoHeartbeatAtMs by remember { mutableLongStateOf(0L) }
    var suppressVideoSyncBroadcastUntilMs by remember { mutableLongStateOf(0L) }

    // Watch Together: sync incoming remote video play/pause & position smoothly (with 4.5s seek cooldown!)
    LaunchedEffect(remoteVideoSync, request.videoId) {
        val pair = remoteVideoSync ?: return@LaunchedEffect
        val (remote, offsetMs) = pair
        if (!remote.isVideoMode || remote.videoId != request.videoId) return@LaunchedEffect
        val now = System.currentTimeMillis()
        suppressVideoSyncBroadcastUntilMs = now + 1_200L
        val expectedPos = com.velox.studio.player.TogetherSyncClient.computeExpectedPositionMs(
            basePosMs = remote.positionMs,
            isPlaying = remote.isPlaying,
            updatedAtServerTimeMs = remote.updatedAtServerTimeMs,
            localNowMs = now,
            clockOffsetMs = offsetMs
        )
        if (remote.isPlaying && !exoPlayer.playWhenReady) {
            exoPlayer.play()
        } else if (!remote.isPlaying && exoPlayer.playWhenReady) {
            exoPlayer.pause()
        }
        val localPos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val drift = expectedPos - localPos
        val absDrift = kotlin.math.abs(drift)
        val threshold = if (remote.isHeartbeat) {
            if (drift >= 0L) 1_800L else 2_500L
        } else {
            650L
        }
        val cooldownOk = !remote.isHeartbeat || (now - lastVideoHardSeekAtMs) >= 4_500L
        if (absDrift > threshold && cooldownOk) {
            lastVideoHardSeekAtMs = now
            exoPlayer.seekTo(expectedPos)
        }
    }

    // Watch Together: Host/controller broadcasts video state & 2.5s heartbeats while watching
    LaunchedEffect(request.videoId, isPlaying, together.isInRoom, together.canControlPlayback) {
        if (!together.isInRoom || !together.canControlPlayback || request.videoId.length != 11) return@LaunchedEffect
        val now = System.currentTimeMillis()
        if (now >= suppressVideoSyncBroadcastUntilMs) {
            viewModel.togetherClient.broadcastPlaybackState(
                videoId = request.videoId,
                title = request.title,
                artist = request.artist,
                durationSeconds = (durationMs / 1000L).coerceAtLeast(0L),
                thumbnailUrl = request.thumbnailUrl,
                isPlaying = isPlaying,
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                isHeartbeat = false,
                isVideoMode = true
            )
        }
        while (true) {
            delay(2_500L)
            val tickNow = System.currentTimeMillis()
            if (together.canSendHeartbeat && tickNow >= suppressVideoSyncBroadcastUntilMs && tickNow - lastVideoHeartbeatAtMs >= 2_400L) {
                lastVideoHeartbeatAtMs = tickNow
                viewModel.togetherClient.broadcastPlaybackState(
                    videoId = request.videoId,
                    title = request.title,
                    artist = request.artist,
                    durationSeconds = (durationMs / 1000L).coerceAtLeast(0L),
                    thumbnailUrl = request.thumbnailUrl,
                    isPlaying = exoPlayer.isPlaying,
                    positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                    isHeartbeat = true,
                    isVideoMode = true
                )
            }
        }
    }

    val latestPositionMs by androidx.compose.runtime.rememberUpdatedState(positionMs)
    val latestDurationMs by androidx.compose.runtime.rememberUpdatedState(durationMs)

    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            // Never touch exoPlayer here (LIFO disposal releases exoPlayer first); only notify exit if not resuming audio!
            if (!request.resumeAudioOnClose &&
                viewModel.togetherClient.state.value.canControlPlayback &&
                request.videoId.length == 11
            ) {
                viewModel.togetherClient.broadcastPlaybackState(
                    videoId = request.videoId,
                    title = request.title,
                    artist = request.artist,
                    durationSeconds = (latestDurationMs / 1000L).coerceAtLeast(0L),
                    thumbnailUrl = request.thumbnailUrl,
                    isPlaying = false,
                    positionMs = latestPositionMs.coerceAtLeast(0L),
                    isHeartbeat = false,
                    isVideoMode = false
                )
            }
        }
    }
    val chapters = extractedMedia?.chapters.orEmpty()
    val activeChapter = remember(chapters, positionMs / 1000L) {
        VideoChaptersAndSponsor.activeChapterAt(chapters, positionMs)
    }

    val hasLocalFile = remember(request.localFilePath, request.mediaStoreUri) {
        (request.localFilePath.isNotBlank() && File(request.localFilePath).let { it.exists() && it.length() > 0L }) ||
            request.mediaStoreUri.isNotBlank()
    }

    // Fetch optional SponsorBlock segments asynchronously (never blocks startup!)
    LaunchedEffect(request.videoId, settings.sponsorBlockEnabled, hasLocalFile) {
        if (settings.sponsorBlockEnabled && !hasLocalFile && request.videoId.length == 11) {
            sponsorSegments = VideoChaptersAndSponsor.fetchSponsorSegments(
                viewModel.youtubeEngine.httpClient,
                request.videoId
            )
        } else {
            sponsorSegments = emptyList()
        }
    }

    LaunchedEffect(sponsorSkipToast) {
        if (sponsorSkipToast.isNotBlank()) {
            delay(2200L)
            sponsorSkipToast = ""
        }
    }

    LaunchedEffect(isPlaying) {
        viewModel.setVideoPipEligible(isPlaying)
    }

    LaunchedEffect(isLandscape) {
        if (!isLandscape) {
            isTouchLocked = false
            showUnlockPill = false
        }
    }
    LaunchedEffect(showUnlockPill) {
        if (showUnlockPill) {
            delay(2500L)
            showUnlockPill = false
        }
    }

    val (cleanTitle, cleanArtist) = remember(request.title, request.artist) {
        LyricsEngine.cleanDisplayMetadata(request.title, request.artist)
    }

    fun setFullscreenLandscape(enable: Boolean) {
        activity?.requestedOrientation = if (enable) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    fun exitPlayer() {
        val lastPos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val playing = exoPlayer.isPlaying
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        onClose(lastPos, playing)
    }

    BackHandler {
        if (isTouchLocked) {
            showUnlockPill = true
        } else if (isLandscape) {
            setFullscreenLandscape(false)
        } else {
            exitPlayer()
        }
    }

    // Lifecycle & zero audio collision (with fresh rememberUpdatedState + ON_STOP PiP-aware pause!)
    val latestRequest by androidx.compose.runtime.rememberUpdatedState(request)
    val latestHasLocal by androidx.compose.runtime.rememberUpdatedState(hasLocalFile)
    val latestPosMs by androidx.compose.runtime.rememberUpdatedState(positionMs)
    val latestInPip by androidx.compose.runtime.rememberUpdatedState(isInPipMode)
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        viewModel.playerController.pauseIfPlaying()
        val lifecycleObs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            // Entering PiP only delivers ON_PAUSE; ON_STOP always means either user backgrounded
            // without PiP OR explicitly dismissed the PiP window (X) — pause unconditionally!
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObs)

        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                val dur = exoPlayer.duration
                if (dur > 0L) durationMs = dur
            }
            override fun onPlayerError(error: PlaybackException) {
                // Self-healing: auto-refresh expired YouTube stream URL once before showing error
                val curReq = latestRequest
                val isStreamHttpErr = !latestHasLocal &&
                    curReq.videoId.length == 11 &&
                    autoRefreshedVideoId != curReq.videoId &&
                    (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
                if (isStreamHttpErr) {
                    autoRefreshedVideoId = curReq.videoId
                    resumeOverrideMs = maxOf(latestPosMs, exoPlayer.currentPosition).coerceAtLeast(0L)
                    VeloxLog.warn("VideoPlayer", "Auto-refreshing expired video stream for ${curReq.videoId} @ ${resumeOverrideMs}ms", "VID_AUTO_REFRESH")
                    viewModel.youtubeEngine.deprioritizePreferredClient()
                    viewModel.youtubeEngine.invalidateCachedMedia(curReq.videoId)
                    extractedMedia = null
                    errorMsg = ""
                    isBuffering = true
                    retryNonce++
                    return
                }
                isBuffering = false
                isPlaying = false
                errorMsg = error.cause?.message ?: error.message ?: "Video playback error (${error.errorCodeName})"
                VeloxLog.error("VideoPlayer", "Playback failed: $errorMsg", error.errorCodeName, error)
            }
        }
        exoPlayer.addListener(listener)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObs)
            viewModel.setVideoPipEligible(false)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity?.window?.let { win ->
                WindowCompat.getInsetsController(win, win.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Keep screen awake only while playing
    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Immersive system bars in landscape fullscreen

    LaunchedEffect(isLandscape) {
        val win = activity?.window ?: return@LaunchedEffect
        val ctrl = WindowCompat.getInsetsController(win, win.decorView)
        if (isLandscape) {
            ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctrl.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            ctrl.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // Auto-hide cinema controls after 3.2s when playing
    LaunchedEffect(controlsVisible, isPlaying) {
        if (controlsVisible && isPlaying) {
            delay(3200L)
            controlsVisible = false
        }
    }

    // Clear double-tap seek indicator quickly
    LaunchedEffect(doubleTapHint) {
        if (doubleTapHint.isNotBlank()) {
            delay(650L)
            doubleTapHint = ""
        }
    }

    // Progress ticker + optional SponsorBlock auto-skip
    LaunchedEffect(exoPlayer) {
        while (true) {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val dur = exoPlayer.duration.takeIf { it > 0L } ?: durationMs
            positionMs = pos
            durationMs = dur
            if (exoPlayer.isPlaying && sponsorSegments.isNotEmpty()) {
                val hit = sponsorSegments.firstOrNull { seg ->
                    pos in seg.startMs until (seg.endMs - 400L) && !skippedSponsorKeys.contains(seg.startMs)
                }
                if (hit != null) {
                    skippedSponsorKeys = skippedSponsorKeys + hit.startMs
                    exoPlayer.seekTo(hit.endMs)
                    positionMs = hit.endMs
                    sponsorSkipToast = VideoChaptersAndSponsor.categoryLabel(hit.category, isTr)
                }
            }
            delay(250L)
        }
    }

    // Load video stream (Local MP4 OR YouTube adaptive 1080p MergingMediaSource)
    LaunchedEffect(request.videoId, request.localFilePath, request.mediaStoreUri, selectedMaxHeight, retryNonce) {
        errorMsg = ""
        isBuffering = true
        val isQualitySwitchOnly = extractedMedia != null
        if (!isQualitySwitchOnly) {
            // Stop previous video immediately so old audio never leaks while extracting "Up Next"!
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
        }
        val resumePos = when {
            resumeOverrideMs >= 0L -> resumeOverrideMs.also { resumeOverrideMs = -1L }
            isQualitySwitchOnly && exoPlayer.currentPosition > 1000L -> exoPlayer.currentPosition
            else -> {
                positionMs = request.initialPositionMs
                durationMs = 0L
                request.initialPositionMs
            }
        }

        if (hasLocalFile) {
            val uri = when {
                request.localFilePath.isNotBlank() && File(request.localFilePath).exists() ->
                    Uri.fromFile(File(request.localFilePath))
                else -> Uri.parse(request.mediaStoreUri)
            }
            activeUaRef.set("")
            activePlan = null
            exoPlayer.setMediaItem(MediaItem.fromUri(uri))
            exoPlayer.prepare()
            if (resumePos > 0L) exoPlayer.seekTo(resumePos)
            exoPlayer.setPlaybackSpeed(playbackSpeed)
            exoPlayer.playWhenReady = true
            return@LaunchedEffect
        }

        val media = extractedMedia ?: run {
            val target = request.sourceUrl.ifBlank { request.videoId }
            val res = viewModel.universalExtractor.extractAny(target, forceFresh = retryNonce > 0)
            res.getOrElse { err ->
                isBuffering = false
                errorMsg = err.message ?: "Could not load video stream"
                return@LaunchedEffect
            }.also { extractedMedia = it }
        }

        val plan = YouTubeEngine.selectVideoPlaybackPlan(media, selectedMaxHeight)
        if (plan == null) {
            isBuffering = false
            errorMsg = "No playable video stream available"
            return@LaunchedEffect
        }
        activePlan = plan
        activeUaRef.set(plan.userAgent)
        activeRefererRef.set(plan.referer)

        val isHlsStream = plan.isHls || plan.videoUrl.lowercase().contains(".m3u8")
        val mediaSource = if (isHlsStream) {
            HlsMediaSource.Factory(dataSourceFactory)
                .createMediaSource(MediaItem.fromUri(Uri.parse(plan.videoUrl)))
        } else {
            val videoSource = ProgressiveMediaSource.Factory(dataSourceFactory)
                .createMediaSource(MediaItem.fromUri(Uri.parse(plan.videoUrl)))
            if (!plan.audioUrl.isNullOrBlank()) {
                val audioSource = ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(plan.audioUrl)))
                MergingMediaSource(videoSource, audioSource)
            } else {
                videoSource
            }
        }

        exoPlayer.setMediaSource(mediaSource)
        exoPlayer.prepare()
        if (resumePos > 0L) exoPlayer.seekTo(resumePos)
        exoPlayer.setPlaybackSpeed(playbackSpeed)
        exoPlayer.playWhenReady = true
    }

    // Fetch related videos for Portrait mode panel (general YouTube videos, independent from music feed)
    LaunchedEffect(request.videoId) {
        if (request.videoId.length == 11) {
            viewModel.youtubeEngine.fetchRelatedTracks(request.videoId, request.artist, musicOnly = false)
                .onSuccess { relatedVideos = it }
        } else {
            relatedVideos = emptyList()
        }
    }

    val videoSurfaceModifier = if (isLandscape || isInPipMode) {
        Modifier.fillMaxSize()
    } else {
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isLandscape || isInPipMode) Color.Black else pal.bgCanvas)
            .then(if (!isLandscape && !isInPipMode) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
    ) {
        // 1. Hardware-Accelerated Video Surface + Bespoke VELOX Cinema Overlay
        Box(
            modifier = videoSurfaceModifier
                .background(Color.Black)
                .pointerInput(isTouchLocked) {
                    detectTapGestures(
                        onTap = {
                            if (isTouchLocked) {
                                showUnlockPill = !showUnlockPill
                            } else {
                                controlsVisible = !controlsVisible
                            }
                        },
                        onDoubleTap = { offset ->
                            if (isTouchLocked) {
                                showUnlockPill = true
                                return@detectTapGestures
                            }
                            val isRight = offset.x > size.width / 2f
                            val delta = if (isRight) 10_000L else -10_000L
                            val target = (exoPlayer.currentPosition + delta)
                                .coerceIn(0L, (exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE))
                            exoPlayer.seekTo(target)
                            positionMs = target
                            doubleTapHint = if (isRight) "+10s" else "-10s"
                            VeloxHaptics.tick(view)
                        }
                    )
                }
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        player = exoPlayer
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                update = { pv ->
                    pv.resizeMode = if (zoomFill) {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    } else {
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // Double-tap +/-10s feedback pill
            androidx.compose.animation.AnimatedVisibility(
                visible = doubleTapHint.isNotBlank(),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = doubleTapHint,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
            }

            // Buffering indicator when controls are hidden
            if (isBuffering && !controlsVisible && errorMsg.isBlank()) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(38.dp)
                )
            }

            // Error Overlay with Retry + External fallback
            if (errorMsg.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.85f))
                        .padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = errorMsg,
                        color = Color(0xFFFCA5A5),
                        fontSize = 13.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.accentBg)
                                .clickable {
                                    resumeOverrideMs = maxOf(positionMs, exoPlayer.currentPosition).coerceAtLeast(0L)
                                    viewModel.youtubeEngine.deprioritizePreferredClient()
                    viewModel.youtubeEngine.invalidateCachedMedia(request.videoId)
                                    extractedMedia = null
                                    errorMsg = ""
                                    retryNonce++
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Refresh, null, tint = pal.accentFg, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(strings.retryBtn, color = pal.accentFg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (request.mediaStoreUri.isNotBlank()) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .clickable {
                                        runCatching {
                                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(Uri.parse(request.mediaStoreUri), "video/*")
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(intent)
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.OpenInNew, null, tint = Color.White, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(strings.openExternalBtn, color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // SponsorBlock subtle skip feedback toast
            androidx.compose.animation.AnimatedVisibility(
                visible = sponsorSkipToast.isNotBlank() && !isInPipMode,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp)
            ) {
                Text(
                    text = sponsorSkipToast,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }

            // Touch-Lock Unlock Pill (prevents accidental taps/seeks in fullscreen!)
            androidx.compose.animation.AnimatedVisibility(
                visible = isTouchLocked && showUnlockPill && errorMsg.isBlank(),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 26.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                        .clickable {
                            VeloxHaptics.confirm(view)
                            isTouchLocked = false
                            showUnlockPill = false
                            controlsVisible = true
                        }
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.LockOpen, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isTr) "Ekran Kilidini Aç" else "Unlock Screen",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Sleek Cinema Controls Overlay (hidden cleanly in floating PiP window!)
            androidx.compose.animation.AnimatedVisibility(
                visible = !isInPipMode && !isTouchLocked && controlsVisible && errorMsg.isBlank(),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.72f),
                                    Color.Black.copy(alpha = 0.25f),
                                    Color.Black.copy(alpha = 0.80f)
                                )
                            )
                        )
                        .padding(horizontal = if (isLandscape) 24.dp else 10.dp, vertical = 8.dp)
                ) {
                    // Top Row: Back, Title (in landscape), Quality, Speed, Fit/Zoom
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = {
                            if (isLandscape) setFullscreenLandscape(false) else exitPlayer()
                        }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.ArrowBack, null, tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                        if (isLandscape) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = cleanTitle,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        val plan = activePlan
                        if (plan != null && plan.availableHeights.size > 1) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .clickable { showQualityDialog = true }
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.HighQuality, null, tint = Color.White, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("${plan.height}p", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = "${"%.2g".format(playbackSpeed)}x",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.16f))
                                .clickable {
                                    val steps = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                                    val next = steps[(steps.indexOfFirst { kotlin.math.abs(it - playbackSpeed) < 0.05f } + 1) % steps.size]
                                    playbackSpeed = next
                                    exoPlayer.setPlaybackSpeed(next)
                                    VeloxHaptics.tick(view)
                                }
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                        if (isLandscape) {
                            Spacer(Modifier.width(6.dp))
                            IconButton(
                                onClick = {
                                    zoomFill = !zoomFill
                                    VeloxHaptics.tick(view)
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.AspectRatio, null, tint = if (zoomFill) pal.accentBg else Color.White, modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                onClick = {
                                    VeloxHaptics.confirm(view)
                                    isTouchLocked = true
                                    controlsVisible = false
                                    showUnlockPill = true
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.Lock, null, tint = Color.White, modifier = Modifier.size(19.dp))
                            }
                        }
                    }

                    // Center Transport: -10s | Play/Pause | +10s
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(26.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                exoPlayer.seekTo(target)
                                positionMs = target
                                VeloxHaptics.tick(view)
                            },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(Icons.Rounded.Replay10, null, tint = Color.White, modifier = Modifier.size(30.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(58.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.52f))
                                .clickable {
                                    VeloxHaptics.tick(view)
                                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isBuffering) {
                                CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp, modifier = Modifier.size(26.dp))
                            } else {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                val maxDur = exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                                val target = (exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur)
                                exoPlayer.seekTo(target)
                                positionMs = target
                                VeloxHaptics.tick(view)
                            },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(Icons.Rounded.Forward10, null, tint = Color.White, modifier = Modifier.size(30.dp))
                        }
                    }

                    // Bottom Scrim: SeekBar + Time + Fullscreen Toggle
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                    ) {
                        val frac = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                        VeloxSeekBar(
                            progress = frac,
                            onSeekFraction = { f ->
                                if (durationMs > 0L) {
                                    val target = (f * durationMs).toLong()
                                    exoPlayer.seekTo(target)
                                    positionMs = target
                                }
                            },
                            activeColor = pal.accentBg,
                            trackColor = Color.White.copy(alpha = 0.28f)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${formatDuration(positionMs / 1000L)} / ${formatDuration(durationMs / 1000L)}",
                                    color = Color.White.copy(alpha = 0.88f),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                                if (activeChapter != null) {
                                    Text(
                                        text = "  ·  ${activeChapter.title}",
                                        color = Color.White.copy(alpha = 0.72f),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    VeloxHaptics.tick(view)
                                    (activity as? MainActivity)?.enterVideoPipMode()
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "PiP", tint = Color.White, modifier = Modifier.size(19.dp))
                            }
                            IconButton(
                                onClick = {
                                    VeloxHaptics.tick(view)
                                    setFullscreenLandscape(!isLandscape)
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = if (isLandscape) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Portrait Mode Sleek Info + Actions + Up Next Videos Panel
        if (!isLandscape && !isInPipMode) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                item {
                    Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                        Text(
                            text = cleanTitle,
                            color = pal.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 23.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        val badge = when {
                            hasLocalFile -> "OFFLINE"
                            activePlan != null -> "${activePlan!!.height}p · ${activePlan!!.codecLabel}"
                            else -> strings.videoLoading
                        }
                        Text(
                            text = "$cleanArtist · $badge",
                            color = pal.textSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Spacer(Modifier.height(14.dp))
                        // YouTube Chapters 1-Tap Pill Strip (shown cleanly when video has chapters)
                        if (chapters.isNotEmpty()) {
                            Text(
                                text = if (isTr) "Bölümler" else "Chapters",
                                color = pal.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(8.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(chapters, key = { it.startMs }) { ch ->
                                    val isCurrentCh = activeChapter?.startMs == ch.startMs
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (isCurrentCh) pal.accentBg else pal.bgSurfaceElevated)
                                            .clickable {
                                                VeloxHaptics.tick(view)
                                                exoPlayer.seekTo(ch.startMs)
                                                positionMs = ch.startMs
                                            }
                                            .padding(horizontal = 11.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = formatDuration(ch.startMs / 1000L),
                                            color = if (isCurrentCh) pal.accentFg.copy(alpha = 0.85f) else pal.accentBg,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = ch.title,
                                            color = if (isCurrentCh) pal.accentFg else pal.textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = if (isCurrentCh) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Switch back to Audio Only at exact timestamp
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(pal.bgSurfaceElevated)
                                    .clickable {
                                        VeloxHaptics.tick(view)
                                        exitPlayer()
                                    },
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Headphones, null, tint = pal.textPrimary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.audioOnlyBtn, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }

                            if (!hasLocalFile && request.videoId.length == 11) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(pal.accentBg)
                                        .clickable {
                                            VeloxHaptics.confirm(view)
                                            onDownloadVideo(request.sourceUrl.ifBlank { request.videoId })
                                        },
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.Download, null, tint = pal.accentFg, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(strings.downloadOffline, color = pal.accentFg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                }
                            } else if (request.mediaStoreUri.isNotBlank()) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(pal.bgSurfaceElevated)
                                        .clickable {
                                            runCatching {
                                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                                    setDataAndType(Uri.parse(request.mediaStoreUri), "video/*")
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                context.startActivity(intent)
                                            }
                                        },
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.OpenInNew, null, tint = pal.textPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(strings.openExternalBtn, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                }
                            }

                            if (request.videoId.length == 11) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(pal.bgSurfaceElevated)
                                        .clickable {
                                            runCatching {
                                                val send = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, "https://youtu.be/${request.videoId}")
                                                }
                                                context.startActivity(Intent.createChooser(send, cleanTitle))
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Share, null, tint = pal.textPrimary, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = pal.border.copy(alpha = 0.5f), thickness = 0.5.dp)
                }

                if (together.isInRoom) {
                    item(key = "together_video_chat") {
                        TogetherMiniChatCard(
                            messages = together.chatMessages,
                            myClientId = together.myClientId,
                            unreadCount = together.unreadChatCount,
                            isTurkish = isTr,
                            members = together.members,
                            initiallyExpanded = true,
                            listMaxHeight = 165.dp,
                            onSendMessage = { viewModel.togetherClient.sendChatMessage(it) },
                            onSendReaction = { viewModel.triggerLocalReaction(it) },
                            onMarkRead = { viewModel.togetherClient.markChatRead() },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }
                }

                if (relatedVideos.isNotEmpty()) {
                    item {
                        Text(
                            text = strings.upNextVideos,
                            color = pal.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 8.dp)
                        )
                    }
                    items(relatedVideos, key = { it.videoId }) { rel ->
                        val (rt, ra) = remember(rel.title, rel.artist) {
                            LyricsEngine.cleanDisplayMetadata(rel.title, rel.artist)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    VeloxHaptics.tick(view)
                                    onSwitchRequest(
                                        VideoPlayerRequest(
                                            videoId = rel.videoId,
                                            title = rel.title,
                                            artist = rel.artist,
                                            thumbnailUrl = rel.thumbnailUrl,
                                            initialPositionMs = 0L,
                                            resumeAudioOnClose = false
                                        )
                                    )
                                }
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 112.dp, height = 64.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(pal.bgSurface)
                            ) {
                                AsyncImage(
                                    model = rel.thumbnailUrl,
                                    contentDescription = rt,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().scale(1.34f)
                                )
                                if (rel.durationText.isNotBlank()) {
                                    Text(
                                        text = rel.durationText,
                                        color = Color.White,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 8.5.sp,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(3.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(Color.Black.copy(alpha = 0.68f))
                                            .padding(horizontal = 3.dp, vertical = 0.5.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = rt,
                                    color = pal.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = ra,
                                    color = pal.textMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Sleek YouTube-Style Bottom Sheet Quality Picker (zero chunky boxes!)
    if (showQualityDialog && activePlan != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showQualityDialog = false },
            sheetState = sheetState,
            containerColor = pal.bgSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.qualityLabel,
                        color = pal.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${activePlan!!.height}p · ${activePlan!!.codecLabel}",
                        color = pal.textMuted,
                        fontSize = 12.sp
                    )
                }

                activePlan!!.availableHeights.forEachIndexed { idx, h ->
                    val active = h == activePlan!!.height
                    val tag = when {
                        h >= 2160 -> "4K UHD"
                        h >= 1440 -> "2K QHD"
                        h >= 1080 -> "Full HD"
                        h >= 720 -> "HD"
                        h <= 240 -> "Data Saver"
                        else -> ""
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                selectedMaxHeight = h
                                showQualityDialog = false
                                VeloxHaptics.tick(view)
                            }
                            .padding(horizontal = 6.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${h}p",
                            color = if (active) pal.accentBg else pal.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                        )
                        if (tag.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = tag,
                                color = pal.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        if (active) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = pal.accentBg,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    if (idx < activePlan!!.availableHeights.lastIndex) {
                        HorizontalDivider(
                            color = pal.border.copy(alpha = 0.45f),
                            thickness = 0.5.dp
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}
