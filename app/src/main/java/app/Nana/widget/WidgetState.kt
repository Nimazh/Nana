package app.Nana.widget

import android.content.Context
import android.text.format.DateUtils
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.delay

/**
 * What the playback service last told the widget. Positions are a snapshot: [positionMs] at [elapsedAt]
 * (SystemClock.elapsedRealtime). The widget never polls: a Chronometer extrapolates while playing.
 */
data class WidgetState(
    val trackId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val positionMs: Long,
    val elapsedAt: Long,
    val isPlaying: Boolean,
    /** "res:<drawable id>" or "audio:<uri>", or null without artwork. */
    val artKey: String?,
    val error: Boolean = false,
    val liked: Boolean = false,
    /** Playback speed; the Chronometer only ticks in real time, so ≠ 1 switches to timed text refreshes. */
    val speed: Float = 1f,
)

enum class RecordTheme { SYSTEM, LIGHT, DARK }

/** Widget appearance, independent of the app's theme. Stored with the widget state, never in luma_prefs. */
data class WidgetSettings(
    val recordTheme: RecordTheme = RecordTheme.SYSTEM,
    val spin: Boolean = true,
    val coverMotion: Boolean = true,
    val reduceMotion: Boolean = false,
) {
    val spinEnabled get() = spin && !reduceMotion
    val coverMotionEnabled get() = coverMotion && !reduceMotion
}

/** Where a record widget's disc was when we last sent a layout that the launcher inflates (for angle continuity). */
data class SpinMemory(val layout: Int, val angle: Float, val at: Long)

/** Widget's own small store (not luma_prefs): the playback snapshot and Cover view per widget id. */
private val Context.widgetStore by preferencesDataStore("nana_widget")

object WidgetStore {
    private val ID = stringPreferencesKey("track_id")
    private val TITLE = stringPreferencesKey("title")
    private val ARTIST = stringPreferencesKey("artist")
    private val DURATION = longPreferencesKey("duration")
    private val POSITION = longPreferencesKey("position")
    private val AT = longPreferencesKey("elapsed_at")
    private val PLAYING = booleanPreferencesKey("playing")
    private val ART = stringPreferencesKey("art")
    private val ERROR = booleanPreferencesKey("error")
    private val LIKED = booleanPreferencesKey("liked")
    private val SPEED = androidx.datastore.preferences.core.floatPreferencesKey("speed")
    private val S_THEME = stringPreferencesKey("w_record_theme")
    private val S_SPIN = booleanPreferencesKey("w_spin")
    private val S_COVER = booleanPreferencesKey("w_cover_motion")
    private val S_REDUCE = booleanPreferencesKey("w_reduce_motion")
    private fun coverKey(appWidgetId: Int) = booleanPreferencesKey("cover_$appWidgetId")
    private fun spinLayoutKey(id: Int) = androidx.datastore.preferences.core.intPreferencesKey("spin_layout_$id")
    private fun spinAngleKey(id: Int) = androidx.datastore.preferences.core.floatPreferencesKey("spin_angle_$id")
    private fun spinAtKey(id: Int) = longPreferencesKey("spin_at_$id")

    fun decode(p: Preferences): WidgetState? {
        val id = p[ID] ?: return null
        return WidgetState(id, p[TITLE].orEmpty(), p[ARTIST].orEmpty(), p[DURATION] ?: 0, p[POSITION] ?: 0, p[AT] ?: 0,
            p[PLAYING] ?: false, p[ART], p[ERROR] ?: false, p[LIKED] ?: false, p[SPEED] ?: 1f)
    }

    fun state(context: Context): Flow<WidgetState?> = context.applicationContext.widgetStore.data.map(::decode).distinctUntilChanged()
    suspend fun read(context: Context): WidgetState? = state(context).first()

    suspend fun write(context: Context, s: WidgetState) {
        context.applicationContext.widgetStore.edit {
            it[ID] = s.trackId; it[TITLE] = s.title; it[ARTIST] = s.artist; it[DURATION] = s.durationMs; it[POSITION] = s.positionMs
            it[AT] = s.elapsedAt; it[PLAYING] = s.isPlaying; it[ERROR] = s.error; it[LIKED] = s.liked; it[SPEED] = s.speed
            if (s.artKey != null) it[ART] = s.artKey else it.remove(ART)
        }
    }

    /** The queue is empty: no stale song may stay on a widget. Per-widget view choices are kept. */
    suspend fun clear(context: Context) {
        context.applicationContext.widgetStore.edit { p ->
            listOf(ID, TITLE, ARTIST, DURATION, POSITION, AT, PLAYING, ART, ERROR, LIKED, SPEED).forEach { p.remove(it) }
        }
    }

    fun cover(context: Context, appWidgetId: Int): Flow<Boolean> =
        context.applicationContext.widgetStore.data.map { it[coverKey(appWidgetId)] ?: false }.distinctUntilChanged()
    suspend fun isCover(context: Context, appWidgetId: Int) = cover(context, appWidgetId).first()
    suspend fun toggleCover(context: Context, appWidgetId: Int): Boolean {
        var now = false
        context.applicationContext.widgetStore.edit { now = !(it[coverKey(appWidgetId)] ?: false); it[coverKey(appWidgetId)] = now }
        return now
    }
    suspend fun setCover(context: Context, appWidgetId: Int, cover: Boolean) {
        context.applicationContext.widgetStore.edit { it[coverKey(appWidgetId)] = cover }
    }
    suspend fun forget(context: Context, appWidgetIds: IntArray) {
        context.applicationContext.widgetStore.edit { p -> appWidgetIds.forEach { p.remove(coverKey(it)); p.remove(spinLayoutKey(it)); p.remove(spinAngleKey(it)); p.remove(spinAtKey(it)) } }
    }

    /** Only the like flag, so a widget tap shows the new heart before the service (if any) publishes. */
    suspend fun setLiked(context: Context, trackId: String, liked: Boolean) {
        context.applicationContext.widgetStore.edit { if (it[ID] == trackId) it[LIKED] = liked }
    }

    fun settings(context: Context): Flow<WidgetSettings> = context.applicationContext.widgetStore.data.map { p ->
        WidgetSettings(
            recordTheme = p[S_THEME]?.let { n -> RecordTheme.entries.firstOrNull { it.name == n } } ?: RecordTheme.SYSTEM,
            spin = p[S_SPIN] ?: true, coverMotion = p[S_COVER] ?: true, reduceMotion = p[S_REDUCE] ?: false,
        )
    }.distinctUntilChanged()
    suspend fun readSettings(context: Context): WidgetSettings = settings(context).first()
    suspend fun writeSettings(context: Context, s: WidgetSettings) {
        context.applicationContext.widgetStore.edit {
            it[S_THEME] = s.recordTheme.name; it[S_SPIN] = s.spin; it[S_COVER] = s.coverMotion; it[S_REDUCE] = s.reduceMotion
        }
    }

    suspend fun spinMemory(context: Context, id: Int): SpinMemory? = context.applicationContext.widgetStore.data.first().let { p ->
        val l = p[spinLayoutKey(id)] ?: return@let null
        SpinMemory(l, p[spinAngleKey(id)] ?: 0f, p[spinAtKey(id)] ?: 0L)
    }
    suspend fun setSpinMemory(context: Context, id: Int, m: SpinMemory) {
        context.applicationContext.widgetStore.edit { it[spinLayoutKey(id)] = m.layout; it[spinAngleKey(id)] = m.angle; it[spinAtKey(id)] = m.at }
    }
}

/** What one widget shows, computed from a [WidgetState] at a given moment. Pure, so it can be unit-tested. */
data class WidgetModel(
    val kind: Kind,
    val title: String,
    val artist: String,
    val playing: Boolean,
    /** Chronometer base (elapsedRealtime − position): counts up from the true position while [playing]. */
    val chronoBase: Long,
    val positionMs: Long,
    val durationMs: Long,
    /** "/ 02:26" in the same format the Chronometer uses. */
    val totalText: String,
    val progress: Float,
    val artKey: String?,
    val description: String,
    val liked: Boolean = false,
    val speed: Float = 1f,
) {
    val remainingMs: Long get() = (durationMs - positionMs).coerceAtLeast(0)
    enum class Kind { EMPTY, TRACK, ERROR }
}

class WidgetLabels(
    val notPlaying: String,
    val tapToOpen: String,
    val cantPlay: String,
    val unknownArtist: String,
    /** %1$s title, %2$s artist, %3$s state, %4$s position, %5$s duration */
    val description: String,
    val playing: String,
    val paused: String,
)

object WidgetMapping {
    /** A "playing" snapshot older than this is not trusted (the service would have refreshed it within 30 s). */
    private const val STALE_MS = 6 * 60 * 60 * 1000L

    /**
     * Playing only if the snapshot says so, it was taken since the last boot (elapsedRealtime restarts at 0), it is not
     * stale, and the track can't have ended since. After a reboot the last track shows paused at its saved position.
     */
    fun effectivelyPlaying(s: WidgetState, nowElapsed: Long): Boolean {
        if (!s.isPlaying || s.error) return false
        val since = nowElapsed - s.elapsedAt
        if (since < 0 || since > STALE_MS) return false
        return s.durationMs <= 0 || s.positionMs + (since * s.speed).toLong() < s.durationMs + 2_000
    }

    fun model(s: WidgetState?, nowElapsed: Long, l: WidgetLabels): WidgetModel {
        if (s == null) return WidgetModel(WidgetModel.Kind.EMPTY, l.notPlaying, l.tapToOpen, false, nowElapsed, 0, 0, "", 0f, null,
            l.notPlaying + ". " + l.tapToOpen)
        val playing = effectivelyPlaying(s, nowElapsed)
        val pos = if (playing) (s.positionMs + ((nowElapsed - s.elapsedAt) * s.speed).toLong()).coerceAtMost(if (s.durationMs > 0) s.durationMs else Long.MAX_VALUE)
            else s.positionMs.coerceAtLeast(0)
        val artist = s.artist.ifBlank { l.unknownArtist }
        val kind = if (s.error) WidgetModel.Kind.ERROR else WidgetModel.Kind.TRACK
        val desc = if (kind == WidgetModel.Kind.ERROR) s.title + ", " + l.cantPlay
            else String.format(l.description, s.title, artist, if (playing) l.playing else l.paused, spoken(pos), spoken(s.durationMs))
        return WidgetModel(kind, s.title, if (kind == WidgetModel.Kind.ERROR) l.cantPlay else artist, playing, nowElapsed - pos, pos,
            s.durationMs, if (s.durationMs > 0) "/ " + clock(s.durationMs) else "", if (s.durationMs > 0) (pos.toFloat() / s.durationMs).coerceIn(0f, 1f) else 0f,
            s.artKey, desc, s.liked, s.speed)
    }

    /** Same format as Chronometer (DateUtils.formatElapsedTime), so elapsed and total match. */
    fun clock(ms: Long): String = DateUtils.formatElapsedTime(ms / 1000)

    /** "1:16" style for TalkBack. */
    fun spoken(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
}

/** Emits the first value at once, then at most one value (the latest) per [periodMs]. Rapid skips → one update per period. */
fun <T> Flow<T>.throttleLatest(periodMs: Long): Flow<T> = conflate().transform { emit(it); delay(periodMs) }
