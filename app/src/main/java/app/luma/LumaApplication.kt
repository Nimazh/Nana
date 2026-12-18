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

data class PlaybackNotice(val title: String, val skipped: Boolean, val at: Long = System.nanoTime())

class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db: LumaDatabase = Room.databaseBuilder(context, LumaDatabase::class.java, "luma.db").build()
    val repository = LibraryRepository(context, db.dao())
    val prefs = PreferencesStore(context)
    val scanner = MediaStoreScanner(context)
    val importer = ImportManager(context)
    val lyrics = LyricsLoader(context)
    val player = PlayerConnection(context)
    /** Written by the playback service, read by the UI. Same process. */
    val playbackNotices = MutableStateFlow<PlaybackNotice?>(null)
}

class LumaApplication : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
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
