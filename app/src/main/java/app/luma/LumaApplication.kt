package app.luma

import android.app.Application
import android.content.Context
import androidx.room.Room
import app.luma.data.*
import app.luma.data.db.LumaDatabase
import app.luma.playback.PlayerConnection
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
    val db: LumaDatabase = Room.databaseBuilder(context, LumaDatabase::class.java, "luma.db").addMigrations(app.luma.data.db.MIGRATION_1_2).build()
    val repository = LibraryRepository(context, db.dao())
    val prefs = PreferencesStore(context)
    val scanner = MediaStoreScanner(context)
    val importer = ImportManager(context)
    val lyrics = LyricsLoader(context)
    val player = PlayerConnection(context)
    /** Written by the playback service, read by the UI. Same process. */
    val playbackNotices = MutableStateFlow<PlaybackNotice?>(null)
    /** Equalizer and bass boost; attached to the player's audio session by the playback service. */
    val effects = app.luma.playback.AudioEffects()
    val sleepTimer = app.luma.playback.SleepTimer()
    val profiles = app.luma.profile.ProfileStore(context)
    /** Optional Google sign-in; Unavailable when this build has no Firebase configuration. Created on first use. */
    val auth: app.luma.auth.AuthGateway by lazy { app.luma.auth.FirebaseAuthGateway(context) }
}

class LumaApplication : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        app.luma.diag.NanaLog.init(this)
        container = AppContainer(this)
        // Diagnostics switches follow the saved settings without blocking startup.
        container.appScope.launch {
            container.prefs.flow.collect { app.luma.diag.NanaLog.crashEnabled = it.crashLog; app.luma.diag.NanaLog.debugEnabled = it.debugLog }
        }
    }

    /** Widget bitmaps bake the light/dark look; when the system theme flips, render them again. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::container.isInitialized && app.luma.widget.WidgetRender.hasAny(this))
            container.appScope.launch { runCatching { app.luma.widget.WidgetRender.updateAll(this@LumaApplication) } }
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(AudioArtKeyer())
            add(AudioArtFetcher.Factory(this@LumaApplication))
        }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.15).build() }
        .crossfade(false)
        .build()
}
