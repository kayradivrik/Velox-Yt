package com.velox.studio.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.annotation.OptIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.velox.studio.MainActivity
import com.velox.studio.VeloxApp
import com.velox.studio.core.LyricsEngine
import com.velox.studio.data.LibraryTrack
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Thread-safe LRU cache mapping active YouTube stream URLs to their exact InnerTube User-Agent.
 * Evicts only the least-recently-used entry when capacity (64) is reached, so an actively
 * playing stream's User-Agent is never wiped mid-playback.
 */
object StreamHeaderRegistry {
    private const val MAX_ENTRIES = 64
    private val lock = Any()
    private val lru = object : LinkedHashMap<String, Pair<String, String>>(MAX_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, String>>?): Boolean {
            return size > MAX_ENTRIES
        }
    }
    private val sigLru = object : LinkedHashMap<String, Pair<String, String>>(MAX_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, String>>?): Boolean {
            return size > MAX_ENTRIES
        }
    }
    @Volatile
    private var lastYouTubeUa: String? = null

    private val EI_REGEX = Regex("""[?&]ei=([^&]+)""")
    private val ITAG_REGEX = Regex("""[?&]itag=(\d+)""")

    private fun streamSignature(url: String): String? {
        if (!url.contains("googlevideo.com", ignoreCase = true)) return null
        val ei = EI_REGEX.find(url)?.groupValues?.getOrNull(1) ?: return null
        val itag = ITAG_REGEX.find(url)?.groupValues?.getOrNull(1).orEmpty()
        return "$ei:$itag"
    }

    fun register(url: String, userAgent: String, referer: String = "") {
        if (url.isBlank() || (userAgent.isBlank() && referer.isBlank())) return
        synchronized(lock) {
            val entry = userAgent to referer
            lru[url] = entry
            streamSignature(url)?.let { sigLru[it] = entry }
            if (url.contains("googlevideo.com", ignoreCase = true) && userAgent.isNotBlank()) {
                lastYouTubeUa = userAgent
            }
        }
    }

    fun lookupHeaders(url: String): Pair<String, String>? = synchronized(lock) {
        lru[url]
            ?: streamSignature(url)?.let { sigLru[it] }
            ?: if (url.contains("googlevideo.com", ignoreCase = true)) lastYouTubeUa?.let { it to "" } else null
    }

    fun lookup(url: String): String? = lookupHeaders(url)?.first?.takeIf { it.isNotBlank() }

    fun size(): Int = synchronized(lock) { lru.size }

    fun clear() = synchronized(lock) {
        lru.clear()
        sigLru.clear()
        lastYouTubeUa = null
    }
}

/**
 * Media3 MediaLibraryService powering:
 * - Screen-off background audio playback & Bluetooth metadata/controls
 * - Native 5-band Equalizer & BassBoost attachment
 * - Full Android Auto / Car Head-Unit library browsing & voice search
 *   (Offline Music, Liked Songs, Recently Played, and User Playlists)
 */
@OptIn(UnstableApi::class)
class VeloxPlaybackService : MediaLibraryService() {

    private var mediaLibrarySession: MediaLibrarySession? = null
    private var player: ExoPlayer? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var jamWakeLock: PowerManager.WakeLock? = null
    private var jamWifiLock: WifiManager.WifiLock? = null

    private fun updateJamScreenOffLocks(active: Boolean) {
        if (active) {
            runCatching {
                if (jamWakeLock == null) {
                    val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                    jamWakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "velox:jam_sync")?.apply {
                        setReferenceCounted(false)
                    }
                }
                if (jamWakeLock?.isHeld == false) {
                    // 6-hour safety timeout so a wake lock can never stick indefinitely
                    jamWakeLock?.acquire(6L * 60L * 60L * 1000L)
                }
            }
            runCatching {
                if (jamWifiLock == null) {
                    val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        @Suppress("DEPRECATION")
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    jamWifiLock = wm?.createWifiLock(mode, "velox:jam_wifi")?.apply {
                        setReferenceCounted(false)
                    }
                }
                if (jamWifiLock?.isHeld == false) {
                    jamWifiLock?.acquire()
                }
            }
        } else {
            runCatching { if (jamWakeLock?.isHeld == true) jamWakeLock?.release() }
            runCatching { if (jamWifiLock?.isHeld == true) jamWifiLock?.release() }
        }
    }

    override fun onCreate() {
        super.onCreate()

        val baseBuilder = (application as? VeloxApp)?.youtubeEngine?.httpClient?.newBuilder()
            ?: OkHttpClient.Builder()
        val uaInterceptor = okhttp3.Interceptor { chain ->
            val orig = chain.request()
            val hdrs = StreamHeaderRegistry.lookupHeaders(orig.url.toString())
            val next = if (hdrs != null && (hdrs.first.isNotBlank() || hdrs.second.isNotBlank())) {
                val b = orig.newBuilder()
                if (hdrs.first.isNotBlank()) b.header("User-Agent", hdrs.first)
                if (hdrs.second.isNotBlank()) b.header("Referer", hdrs.second)
                b.build()
            } else {
                orig
            }
            chain.proceed(next)
        }
        val streamHttpClient = baseBuilder
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .addInterceptor(uaInterceptor)
            .addNetworkInterceptor(uaInterceptor)
            .build()

        val httpFactory = OkHttpDataSource.Factory(streamHttpClient)
        val chunkedHttp = YouTubeChunkedDataSource.Factory(httpFactory)
        val dataSourceFactory = DefaultDataSource.Factory(this, chunkedHttp)

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val fastAudioLoadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                20_000, // minBufferMs — generous mobile buffer to eliminate 4G micro-stalls
                50_000, // maxBufferMs
                450,    // fast first audio frame (<0.5s) without starving on cellular jitter
                1_500   // solid rebuffer cushion so playback never enters a stutter loop
            )
            .setBackBuffer(15_000, true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val exo = ExoPlayer.Builder(this)
            .setLoadControl(fastAudioLoadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player = exo

        fun bindEffects(sessionId: Int) {
            val app = application as? VeloxApp ?: return
            val s = app.libraryStore.settings.value
            VeloxAudioEffects.attachToSession(
                audioSessionId = sessionId,
                enabled = s.eqEnabled,
                preset = s.eqPreset,
                bandLevelsMb = s.eqBandLevelsMb,
                bassStrength = s.bassBoostStrength,
                loudnessEnabled = s.loudnessNormalizationEnabled
            )
        }

        if (exo.audioSessionId != C.AUDIO_SESSION_ID_UNSET && exo.audioSessionId > 0) {
            bindEffects(exo.audioSessionId)
        }
        exo.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (audioSessionId != C.AUDIO_SESSION_ID_UNSET && audioSessionId > 0) {
                    bindEffects(audioSessionId)
                }
            }
        })

        val launchIntent = (packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(this, MainActivity::class.java)).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        // Wrap ExoPlayer in a ForwardingPlayer that intercepts BOTH getAvailableCommands() AND
        // Player.Listener.onAvailableCommandsChanged() so Media3 MediaSession & Samsung One UI
        // Lock Screen NEVER strip ACTION_SKIP_TO_NEXT (>|) when ExoPlayer holds a single track!
        val sessionPlayer = object : ForwardingPlayer(exo) {
            private val listenerLock = Any()
            private val wrappedListeners = java.util.IdentityHashMap<Player.Listener, Player.Listener>()

            private fun augmentCommands(base: Player.Commands): Player.Commands {
                return base.buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()
            }

            override fun getAvailableCommands(): Player.Commands = augmentCommands(super.getAvailableCommands())

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun addListener(listener: Player.Listener) {
                val outerPlayer: Player = this
                val proxy = synchronized(listenerLock) {
                    if (wrappedListeners.containsKey(listener)) return
                    object : Player.Listener by listener {
                        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                            listener.onAvailableCommandsChanged(augmentCommands(availableCommands))
                        }

                        override fun onEvents(player: Player, events: Player.Events) {
                            listener.onEvents(outerPlayer, events)
                        }
                    }.also { wrappedListeners[listener] = it }
                }
                super.addListener(proxy)
            }

            override fun removeListener(listener: Player.Listener) {
                val proxy = synchronized(listenerLock) { wrappedListeners.remove(listener) }
                super.removeListener(proxy ?: listener)
            }

            override fun hasNextMediaItem(): Boolean = exo.mediaItemCount > 0 || super.hasNextMediaItem()

            override fun hasPreviousMediaItem(): Boolean = exo.mediaItemCount > 0 || super.hasPreviousMediaItem()

            override fun seekToNext() {
                val ctrl = (application as? VeloxApp)?.playerController
                if (ctrl != null) ctrl.skipNext() else super.seekToNext()
            }

            override fun seekToNextMediaItem() {
                val ctrl = (application as? VeloxApp)?.playerController
                if (ctrl != null) ctrl.skipNext() else super.seekToNextMediaItem()
            }

            override fun seekToPrevious() {
                val ctrl = (application as? VeloxApp)?.playerController
                if (ctrl != null) ctrl.skipPrevious() else super.seekToPrevious()
            }

            override fun seekToPreviousMediaItem() {
                val ctrl = (application as? VeloxApp)?.playerController
                if (ctrl != null) ctrl.skipPrevious() else super.seekToPreviousMediaItem()
            }
        }

        val notifProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId("velox_media_playback")
            .setChannelName(com.velox.studio.R.string.app_name)
            .build()
        notifProvider.setSmallIcon(com.velox.studio.R.drawable.ic_widget_play)
        setMediaNotificationProvider(notifProvider)

        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() {
                com.velox.studio.core.VeloxLog.warn(
                    "Service",
                    "Foreground media notification blocked by OS background policy",
                    "FGS_BLOCKED"
                )
            }
        })

        mediaLibrarySession = MediaLibrarySession.Builder(this, sessionPlayer, VeloxAutoLibraryCallback())
            .setSessionActivity(sessionActivityIntent)
            .build()

        // Keep CPU & Wi-Fi awake while inside an active Jam room so screen-off pauses,
        // track changes, and partner invites NEVER freeze under Android Doze / Samsung One UI!
        (application as? VeloxApp)?.togetherClient?.let { tc ->
            serviceScope.launch {
                tc.state
                    .map { it.isInRoom }
                    .distinctUntilChanged()
                    .collect { inRoom -> updateJamScreenOffLocks(inRoom) }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        val inJamRoom = (application as? VeloxApp)?.togetherClient?.state?.value?.isInRoom == true
        if (!inJamRoom && (p == null || !p.playWhenReady || p.mediaItemCount == 0)) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        updateJamScreenOffLocks(false)
        serviceScope.cancel()
        VeloxAudioEffects.release()
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        player?.release()
        player = null
        super.onDestroy()
    }

    private inner class VeloxAutoLibraryCallback : MediaLibrarySession.Callback {

        private fun libraryStore() = (application as? VeloxApp)?.libraryStore

        private fun isTurkish(): Boolean = libraryStore()?.settings?.value?.language != "en"

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val base = super.onConnect(session, controller)
            val playerCommands = base.availablePlayerCommands.buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(base.availableSessionCommands)
                .setAvailablePlayerCommands(playerCommands)
                .build()
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootItem = buildBrowsableNode(
                id = NODE_ROOT,
                title = "VELOX",
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
            )
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val store = libraryStore()
                ?: return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.of(), params))
            val tr = isTurkish()

            val items: List<MediaItem> = when {
                parentId == NODE_ROOT -> listOf(
                    buildBrowsableNode(NODE_MUSIC, if (tr) "Müzikler" else "Music", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
                    buildBrowsableNode(NODE_LIKED, if (tr) "Beğenilenler" else "Liked", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
                    buildBrowsableNode(NODE_RECENT, if (tr) "Son Çalınanlar" else "Recently Played", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
                    buildBrowsableNode(NODE_PLAYLISTS, if (tr) "Listeler" else "Playlists", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
                )
                parentId == NODE_MUSIC -> offlineAudioTracks().map { it.toCarMediaItem() }
                parentId == NODE_LIKED -> {
                    val likedIds = store.likedIds.value
                    offlineAudioTracks().filter { likedIds.contains(it.videoId) }.map { it.toCarMediaItem() }
                }
                parentId == NODE_RECENT -> {
                    val offlineByVid = offlineAudioTracks().associateBy { it.videoId }
                    store.recentlyPlayed.value.mapNotNull { offlineByVid[it.videoId] }.map { it.toCarMediaItem() }
                }
                parentId == NODE_PLAYLISTS -> {
                    store.playlists.value.map { pl ->
                        buildBrowsableNode(
                            id = "$PREFIX_PLAYLIST${pl.id}",
                            title = pl.name,
                            mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST
                        )
                    }
                }
                parentId.startsWith(PREFIX_PLAYLIST) -> {
                    val plId = parentId.removePrefix(PREFIX_PLAYLIST)
                    val pl = store.playlists.value.firstOrNull { it.id == plId }
                    val byId = offlineAudioTracks().associateBy { it.id }
                    pl?.trackIds?.mapNotNull { byId[it] }?.map { it.toCarMediaItem() }.orEmpty()
                }
                else -> emptyList()
            }

            val fromIdx = (page.coerceAtLeast(0) * pageSize.coerceAtLeast(1)).coerceAtMost(items.size)
            val toIdx = (fromIdx + pageSize.coerceAtLeast(1)).coerceAtMost(items.size)
            val paged = ImmutableList.copyOf(items.subList(fromIdx, toIdx))
            return Futures.immediateFuture(LibraryResult.ofItemList(paged, params))
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val track = findPlayableTrackByMediaId(mediaId)
                ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            return Futures.immediateFuture(LibraryResult.ofItem(track.toCarMediaItem(), null))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val isSelfController = controller.packageName == packageName
            val resolved = mediaItems.mapNotNull { item ->
                // Security: Only our own VELOX app may pass direct localConfiguration URIs;
                // external clients (Android Auto / Bluetooth / 3rd-party) can ONLY play vetted library IDs.
                if (isSelfController && item.localConfiguration != null) {
                    item
                } else {
                    findPlayableTrackByMediaId(item.mediaId)?.toCarMediaItem()
                }
            }.toMutableList()
            return Futures.immediateFuture(resolved)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            val count = searchOfflineTracks(query).size
            session.notifySearchResultChanged(browser, query, count, params)
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val matches = searchOfflineTracks(query).map { it.toCarMediaItem() }
            val fromIdx = (page.coerceAtLeast(0) * pageSize.coerceAtLeast(1)).coerceAtMost(matches.size)
            val toIdx = (fromIdx + pageSize.coerceAtLeast(1)).coerceAtMost(matches.size)
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(matches.subList(fromIdx, toIdx)), params))
        }

        private fun offlineAudioTracks(): List<LibraryTrack> {
            val store = libraryStore() ?: return emptyList()
            return store.tracks.value.filter { t ->
                !t.isVideo && !t.isMissing && t.localMediaPath.isNotBlank() &&
                    File(t.localMediaPath).let { it.exists() && it.length() > 0L }
            }
        }

        private fun findPlayableTrackByMediaId(mediaId: String): LibraryTrack? {
            val cleanId = mediaId.removePrefix(PREFIX_TRACK)
            return offlineAudioTracks().firstOrNull { it.id == cleanId || it.videoId == cleanId }
        }

        private fun searchOfflineTracks(query: String): List<LibraryTrack> {
            val q = query.trim()
            if (q.isBlank()) return offlineAudioTracks().take(25)
            return offlineAudioTracks().filter { t ->
                t.title.contains(q, ignoreCase = true) || t.artist.contains(q, ignoreCase = true)
            }
        }

        private fun buildBrowsableNode(id: String, title: String, mediaType: Int): MediaItem {
            val metadata = MediaMetadata.Builder()
                .setTitle(title)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(mediaType)
                .build()
            return MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(metadata)
                .build()
        }

        private fun LibraryTrack.toCarMediaItem(): MediaItem {
            val (cleanTitle, cleanArtist) = LyricsEngine.cleanDisplayMetadata(title, artist)
            val artUri = when {
                localCoverPath.isNotBlank() && File(localCoverPath).exists() -> Uri.fromFile(File(localCoverPath))
                thumbnailUrl.isNotBlank() -> Uri.parse(thumbnailUrl)
                else -> null
            }
            val meta = MediaMetadata.Builder()
                .setTitle(cleanTitle)
                .setArtist(cleanArtist)
                .setArtworkUri(artUri)
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .build()
            return MediaItem.Builder()
                .setMediaId("$PREFIX_TRACK$id")
                .setUri(Uri.fromFile(File(localMediaPath)))
                .setMediaMetadata(meta)
                .build()
        }
    }

    companion object {
        const val NODE_ROOT = "velox_root"
        const val NODE_MUSIC = "node_music"
        const val NODE_LIKED = "node_liked"
        const val NODE_RECENT = "node_recent"
        const val NODE_PLAYLISTS = "node_playlists"
        const val PREFIX_PLAYLIST = "pl_"
        const val PREFIX_TRACK = "trk_"
    }
}
