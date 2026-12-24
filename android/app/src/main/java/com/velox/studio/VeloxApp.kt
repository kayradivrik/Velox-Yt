package com.velox.studio

import android.app.Application
import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.MediaDownloadEngine
import com.velox.studio.core.VeloxLog
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.LibraryStore
import com.velox.studio.player.PlayerController
import com.velox.studio.player.TogetherSyncClient
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class VeloxApp : Application() {

    lateinit var httpClient: OkHttpClient
        private set
    lateinit var libraryStore: LibraryStore
        private set
    lateinit var youtubeEngine: YouTubeEngine
        private set
    lateinit var lyricsEngine: LyricsEngine
        private set
    lateinit var downloadEngine: MediaDownloadEngine
        private set
    lateinit var togetherClient: TogetherSyncClient
        private set
    lateinit var playerController: PlayerController
        private set

    override fun onCreate() {
        super.onCreate()
        httpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        libraryStore = LibraryStore(this)
        VeloxLog.init(libraryStore.logFile)
        youtubeEngine = YouTubeEngine(httpClient, libraryStore.clientsCacheFile)
        lyricsEngine = LyricsEngine(httpClient, File(filesDir, "lyrics"))
        downloadEngine = MediaDownloadEngine(this, youtubeEngine, libraryStore)
        downloadEngine.sweepStalePartFiles()
        togetherClient = TogetherSyncClient(httpClient)
        playerController = PlayerController(this, youtubeEngine, libraryStore, togetherClient)
        playerController.connect()
    }
}
