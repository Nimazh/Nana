package app.Nana

import android.app.Application
import android.content.Context
import androidx.room.Room
import app.Nana.data.*
import app.Nana.data.db.NanaDatabase
import app.Nana.playback.PlayerConnection
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

data class PlaybackNotice(val title: String, val skipped: Boolean, val at: Long = System.nanoTime())

class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db: NanaDatabase = Room.databaseBuilder(context, NanaDatabase::class.java, "luma.db").addMigrations(app.Nana.data.db.MIGRATION_1_2, app.Nana.data.db.MIGRATION_2_3).build()
    val repository = LibraryRepository(context, db.dao())
    val prefs = PreferencesStore(context)
    /** Listening history: its own database file, written by the playback service only. */
    val listening = app.Nana.listening.ListeningRepository.open(context, appScope)
    /** What each audio file contains, read from the files themselves. */
    val audioInfo = app.Nana.audio.AudioInfoRepository(context, db.audioInfo(), appScope)
    /** The live signal path; written by the playback service. */
    val audioPath = app.Nana.audio.AudioPath()
    val scanner = MediaStoreScanner(context)
    val importer = ImportManager(context)
    val lyrics = LyricsLoader(context)
    val player = PlayerConnection(context)
    /** Written by the playback service, read by the UI. Same process. */
    val playbackNotices = MutableStateFlow<PlaybackNotice?>(null)
    /** Equalizer and bass boost; attached to the player's audio session by the playback service. */
    val effects = app.Nana.playback.AudioEffects()
    val sleepTimer = app.Nana.playback.SleepTimer()
    val profiles = app.Nana.profile.ProfileStore(context)
    /** Optional Google sign-in; Unavailable when this build has no Firebase configuration. Created on first use. */
    /** Nana Party (Local and Online): one coordinator per process, attached to the playback service's player. */
    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    val party = app.Nana.party.PartyCoordinator(context, onlineApi = { app.Nana.party.OnlineApi(BuildConfig.PARTY_SERVICE_URL, { refresh -> auth.idToken(refresh) }, partyHttp) })
    private val partyHttp by lazy { app.Nana.party.OnlineApi.defaultClient() }
    val auth: app.Nana.auth.AuthGateway by lazy { app.Nana.auth.FirebaseAuthGateway(context) }
}

class NanaApplication : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        app.Nana.diag.NanaLog.init(this)
        container = AppContainer(this)
        // Diagnostics switches follow the saved settings without blocking startup.
        container.appScope.launch {
            container.prefs.flow.collect { app.Nana.diag.NanaLog.crashEnabled = it.crashLog; app.Nana.diag.NanaLog.debugEnabled = it.debugLog }
        }
    }

    /** Widget bitmaps bake the light/dark look; when the system theme flips, render them again. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::container.isInitialized && app.Nana.widget.WidgetRender.hasAny(this))
            container.appScope.launch { runCatching { app.Nana.widget.WidgetRender.updateAll(this@NanaApplication) } }
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(AudioArtKeyer())
            add(AudioArtFetcher.Factory(this@NanaApplication))
        }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.15).build() }
        .crossfade(false)
        .build()
}
