package com.velox.studio

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.MediaDownloadEngine
import com.velox.studio.core.UniversalMediaExtractor
import com.velox.studio.core.VeloxLog
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.AtomicFiles
import com.velox.studio.data.LibraryStore
import com.velox.studio.player.PlayerController
import com.velox.studio.player.TogetherSyncClient
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class VeloxApp : Application(), ImageLoaderFactory {

    companion object {
        @Volatile
        var isAppInForeground: Boolean = false
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .crossfade(true)
            .build()
    }

    lateinit var httpClient: OkHttpClient
        private set
    lateinit var libraryStore: LibraryStore
        private set
    lateinit var youtubeEngine: YouTubeEngine
        private set
    lateinit var universalExtractor: UniversalMediaExtractor
        private set
    lateinit var lyricsEngine: LyricsEngine
        private set
    lateinit var downloadEngine: MediaDownloadEngine
        private set
    lateinit var togetherClient: TogetherSyncClient
        private set
    lateinit var playerController: PlayerController
        private set

    val lastCrashFile: File
        get() = File(filesDir, "velox_last_crash.txt")

    fun readLastCrashReport(): String = runCatching {
        if (lastCrashFile.exists() && lastCrashFile.length() > 0L) {
            lastCrashFile.readText(Charsets.UTF_8).take(8000)
        } else ""
    }.getOrDefault("")

    fun clearLastCrashReport() {
        runCatching { if (lastCrashFile.exists()) lastCrashFile.delete() }
    }

    override fun onCreate() {
        super.onCreate()
        installCrashForensicsHandler()

        val fastDispatcher = Dispatcher().apply {
            maxRequests = 48
            maxRequestsPerHost = 12
        }
        httpClient = OkHttpClient.Builder()
            .dispatcher(fastDispatcher)
            .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url
                // Enforce strict HTTPS for ALL public internet hosts; cleartext HTTP is only allowed
                // for verified RFC 1918 private local Wi-Fi (LAN Sync) hosts!
                if (!url.isHttps && !com.velox.studio.core.LanSyncClient.isPrivateLanHost(url.host)) {
                    throw java.io.IOException("Security: Cleartext HTTP blocked for public host (${url.host})")
                }
                chain.proceed(req)
            }
            .build()

        libraryStore = LibraryStore(this)
        VeloxLog.init(libraryStore.logFile)
        youtubeEngine = YouTubeEngine(httpClient, libraryStore.clientsCacheFile)
        youtubeEngine.warmUpAsync()
        universalExtractor = UniversalMediaExtractor(httpClient, youtubeEngine)
        lyricsEngine = LyricsEngine(httpClient, File(filesDir, "lyrics"))
        downloadEngine = MediaDownloadEngine(this, youtubeEngine, libraryStore)
        downloadEngine.sweepStalePartFiles()
        togetherClient = TogetherSyncClient(httpClient)
        playerController = PlayerController(this, youtubeEngine, libraryStore, togetherClient)
        playerController.connect()
        registerAppNetworkObserver()
    }

    private fun registerAppNetworkObserver() {
        // Application-lifetime network callback so screen-off Wi-Fi <-> 4G handoffs
        // keep Jam sessions alive even if MainActivity is destroyed by the OS!
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    togetherClient.onNetworkAvailable()
                }
            })
        }
    }

    private fun installCrashForensicsHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val report = buildString {
                    appendLine("VELOX Studio Crash Report")
                    appendLine("Time: $ts")
                    appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
                    appendLine("Thread: ${thread.name}")
                    appendLine()
                    appendLine(throwable.stackTraceToString().take(6000))
                }
                AtomicFiles.writeTextAtomic(lastCrashFile, report)
                VeloxLog.error("CrashGuard", "Uncaught exception on ${thread.name}", "UNCAUGHT", throwable)
            } catch (_: Throwable) {
                // Never mask original exception
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }
}
