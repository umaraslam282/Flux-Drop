package com.example

import android.app.Application
import com.example.data.local.FluxDropDatabase
import com.example.data.preferences.CookieStore
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.DownloadRepository
import com.example.engine.FastYouTubeEngine
import com.example.engine.InstagramEngine
import com.example.engine.MediaEngine
import com.example.engine.WebViewYouTubeExtractor

class FluxDropApplication : Application() {

    lateinit var database: FluxDropDatabase
        private set

    lateinit var cookieStore: CookieStore
        private set

    lateinit var mediaEngine: MediaEngine
        private set

    lateinit var fastYouTubeEngine: FastYouTubeEngine
        private set

    lateinit var webViewYouTubeExtractor: WebViewYouTubeExtractor
        private set

    lateinit var instagramEngine: InstagramEngine
        private set

    lateinit var downloadRepository: DownloadRepository
        private set

    lateinit var preferencesRepository: UserPreferencesRepository
        private set

    override fun onCreate() {
        super.onCreate()
        database = FluxDropDatabase.getInstance(this)
        cookieStore = CookieStore(this)
        mediaEngine = MediaEngine(this, cookieStore)
        fastYouTubeEngine = FastYouTubeEngine(this, cookieStore)
        webViewYouTubeExtractor = WebViewYouTubeExtractor(this, fastYouTubeEngine)
        instagramEngine = InstagramEngine(this, cookieStore)
        preferencesRepository = UserPreferencesRepository(this)
        downloadRepository = DownloadRepository(
            context = this,
            dao = database.downloadDao(),
            syncedMediaDao = database.syncedMediaDao(),
            mediaEngine = mediaEngine,
            instagramEngine = instagramEngine,
            fastYouTubeEngine = fastYouTubeEngine,
            webViewYouTubeExtractor = webViewYouTubeExtractor
        )
    }
}
