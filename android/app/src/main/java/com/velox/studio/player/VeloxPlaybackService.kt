package com.velox.studio.player

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.velox.studio.MainActivity
import com.velox.studio.VeloxApp
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Thread-safe LRU cache mapping active YouTube stream URLs to their exact InnerTube User-Agent.
 * Evicts only the least-recently-used entry when capacity (64) is reached, so an actively
 * playing stream's User-Agent is never wiped mid-playback.
 */
object StreamHeaderRegistry {
    private const val MAX_ENTRIES = 64
    private val lock = Any()
    private val lru = object : LinkedHashMap<String, String>(MAX_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > MAX_ENTRIES
        }
    }

    fun register(url: String, userAgent: String) {
        if (url.isBlank() || userAgent.isBlank()) return
        synchronized(lock) {
            lru[url] = userAgent
        }
    }

    fun lookup(url: String): String? = synchronized(lock) { lru[url] }

    fun size(): Int = synchronized(lock) { lru.size }

    fun clear() = synchronized(lock) { lru.clear() }
}

@OptIn(UnstableApi::class)
class VeloxPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var player: ExoPlayer? = null

    override fun onCreate() {
        super.onCreate()

        val streamHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .addInterceptor { chain ->
                val orig = chain.request()
                val customUa = StreamHeaderRegistry.lookup(orig.url.toString())
                val next = if (!customUa.isNullOrBlank()) {
                    orig.newBuilder().header("User-Agent", customUa).build()
                } else {
                    orig
                }
                chain.proceed(next)
            }
            .build()

        val httpFactory = OkHttpDataSource.Factory(streamHttpClient)
        val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val exo = ExoPlayer.Builder(this)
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
                bassStrength = s.bassBoostStrength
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

        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        mediaSession = MediaSession.Builder(this, exo)
            .setSessionActivity(sessionActivityIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        VeloxAudioEffects.release()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        player = null
        super.onDestroy()
    }
}
