package app.Nana.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import app.Nana.ui.theme.AccentPreset
import app.Nana.ui.theme.BackgroundStyle
import app.Nana.ui.theme.ThemeChoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

internal val Context.nanaPrefs by preferencesDataStore(name = "luma_prefs")

enum class FocusMode { DUCK, PAUSE }
enum class Normalization { OFF, TRACK, ALBUM }
enum class LyricsSize(val scale: Float) { SMALL(0.85f), MEDIUM(1f), LARGE(1.25f) }
enum class PlayerBackground { ARTWORK_GRADIENT, PLAIN_BLACK, PLAIN_THEME }
enum class NotificationAction { LIKE, SHUFFLE, REPEAT }

data class PlaybackPrefs(
    val fadePlayPause: Boolean = false,
    val fadeSkip: Boolean = false,
    val speed: Float = 1f,
    val pitch: Float = 1f,
    val skipSilence: Boolean = false,
    val normalization: Normalization = Normalization.OFF,
    val focus: FocusMode = FocusMode.DUCK,
    val pauseOnDisconnect: Boolean = true,
    val resumeOnBluetooth: Boolean = false,
)

/** Band levels in millibels, by band index of the device's equalizer. Empty = flat. */
data class EqPrefs(
    val enabled: Boolean = false,
    val preset: String = "flat",
    val bands: List<Int> = emptyList(),
    /** 0–1000, Android BassBoost strength. */
    val bassBoost: Int = 0,
)

data class LibraryPrefs(
    val excludedFolders: Set<String> = emptySet(),
    val excludedVolumes: Set<String> = emptySet(),
    val minDurationSec: Int = 30,
    val separators: Set<String> = DefaultArtistSeparators,
) {
    val filter: LibraryFilter get() = LibraryFilter(excludedFolders, excludedVolumes, minDurationSec * 1000L)
}

data class LyricsPrefs(
    val offsetMs: Int = 0,
    val size: LyricsSize = LyricsSize.MEDIUM,
    /** A folder the user granted (Storage Access Framework) where same-named .lrc files are looked up. */
    val folderUri: String? = null,
)

enum class CalendarChoice { AUTO, GREGORIAN, PERSIAN }
enum class WeekStart { AUTO, SATURDAY, SUNDAY, MONDAY }

data class ListeningPrefs(
    /** Record listening time on this phone. */
    val record: Boolean = true,
    /** A temporary "don't record": the same effect, but shown wherever statistics are. */
    val private: Boolean = false,
    /** Minutes per day; 0 = no goal. */
    val goalMin: Int = 60,
    val calendar: CalendarChoice = CalendarChoice.AUTO,
    val weekStart: WeekStart = WeekStart.AUTO,
    /** Days to keep; 0 = everything. */
    val keepDays: Int = 0,
) { val active: Boolean get() = record && !private }

data class AudioPrefs(
    val mode: app.Nana.audio.AudioMode = app.Nana.audio.AudioMode.AUTOMATIC,
    /** Ask Android 14+ for bit-perfect output on a USB device that offers it. */
    val bitPerfect: Boolean = false,
    /** Format next to songs in lists. */
    val badges: Boolean = false,
)

data class Prefs(
    val onboardingDone: Boolean = false,
    val permissionAsked: Boolean = false,
    val showDemo: Boolean = true,
    val userName: String = "",
    val reduceMotion: Boolean = false,
    /** null = never set: the device default ([GlassDefaults]) decides. */
    val glassBlur: Boolean? = null,
    val sort: SortOrder = SortOrder.TITLE,
    val theme: ThemeChoice = ThemeChoice(),
    val perfOverlay: Boolean = false,
    val materialYou: Boolean = false,
    val playerBackground: PlayerBackground = PlayerBackground.ARTWORK_GRADIENT,
    val playback: PlaybackPrefs = PlaybackPrefs(),
    val eq: EqPrefs = EqPrefs(),
    val library: LibraryPrefs = LibraryPrefs(),
    val lyrics: LyricsPrefs = LyricsPrefs(),
    val notificationActions: Set<NotificationAction> = setOf(NotificationAction.LIKE, NotificationAction.SHUFFLE),
    val crashLog: Boolean = true,
    val debugLog: Boolean = false,
    val tracksSort: TrackSort = TrackSort.TITLE,
    val tracksAscending: Boolean = true,
    val listening: ListeningPrefs = ListeningPrefs(),
    val audio: AudioPrefs = AudioPrefs(),
)

private inline fun <reified E : Enum<E>> enumOr(v: String?, d: E): E = runCatching { enumValueOf<E>(v ?: return d) }.getOrDefault(d)

class PreferencesStore(private val context: Context) {
    internal object Keys {
        val onboarding = booleanPreferencesKey("onboarding_done")
        val asked = booleanPreferencesKey("permission_asked")
        val demo = booleanPreferencesKey("show_demo")
        val name = stringPreferencesKey("user_name")
        val reduce = booleanPreferencesKey("reduce_motion")
        val glass = booleanPreferencesKey("glass_blur")
        val sort = stringPreferencesKey("sort_order")
        val accent = stringPreferencesKey("accent")
        val hue = floatPreferencesKey("accent_hue")
        val background = stringPreferencesKey("background")
        val perf = booleanPreferencesKey("perf_overlay")
        // 0.6.0
        val materialYou = booleanPreferencesKey("material_you")
        val playerBg = stringPreferencesKey("player_background")
        val fadePlay = booleanPreferencesKey("fade_play_pause")
        val fadeSkip = booleanPreferencesKey("fade_skip")
        val speed = floatPreferencesKey("playback_speed")
        val pitch = floatPreferencesKey("playback_pitch")
        val skipSilence = booleanPreferencesKey("skip_silence")
        val normalization = stringPreferencesKey("normalization")
        val focus = stringPreferencesKey("audio_focus")
        val noisy = booleanPreferencesKey("pause_on_disconnect")
        val btResume = booleanPreferencesKey("resume_on_bluetooth")
        val eqOn = booleanPreferencesKey("eq_enabled")
        val eqPreset = stringPreferencesKey("eq_preset")
        val eqBands = stringPreferencesKey("eq_bands")
        val bass = intPreferencesKey("eq_bass_boost")
        val exFolders = stringSetPreferencesKey("excluded_folders")
        val exVolumes = stringSetPreferencesKey("excluded_volumes")
        val minDuration = intPreferencesKey("min_duration_sec")
        val separators = stringSetPreferencesKey("artist_separators")
        val lyricsOffset = intPreferencesKey("lyrics_offset_ms")
        val lyricsSize = stringPreferencesKey("lyrics_size")
        val lyricsFolder = stringPreferencesKey("lyrics_folder")
        val notifActions = stringSetPreferencesKey("notification_actions")
        val crash = booleanPreferencesKey("crash_log")
        val debug = booleanPreferencesKey("debug_log")
        val tracksSort = stringPreferencesKey("tracks_sort")
        val tracksAsc = booleanPreferencesKey("tracks_ascending")
        // 0.14.0
        val listenRecord = booleanPreferencesKey("listening_record")
        val listenPrivate = booleanPreferencesKey("listening_private")
        val listenGoal = intPreferencesKey("listening_goal_min")
        val listenCalendar = stringPreferencesKey("listening_calendar")
        val listenWeek = stringPreferencesKey("listening_week_start")
        val listenKeep = intPreferencesKey("listening_keep_days")
        val audioMode = stringPreferencesKey("audio_mode")
        val bitPerfect = booleanPreferencesKey("audio_bit_perfect")
        val badges = booleanPreferencesKey("audio_badges")
    }

    val flow: Flow<Prefs> = context.nanaPrefs.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map(::read)

    suspend fun current(): Prefs = flow.first()
    suspend fun dataStorePrefs(): Preferences = context.nanaPrefs.data.first()

    suspend fun edit(block: (MutablePreferences) -> Unit) { context.nanaPrefs.edit { block(it) } }

    suspend fun finishOnboarding(permissionAsked: Boolean) = edit {
        it[Keys.onboarding] = true
        if (permissionAsked) it[Keys.asked] = true
    }
    suspend fun setShowDemo(v: Boolean) = edit { it[Keys.demo] = v }
    suspend fun setName(v: String) = edit { it[Keys.name] = v.take(40) }
    suspend fun setReduceMotion(v: Boolean) = edit { it[Keys.reduce] = v }
    suspend fun setGlassBlur(v: Boolean) = edit { it[Keys.glass] = v }
    suspend fun setSort(v: SortOrder) = edit { it[Keys.sort] = v.name }
    suspend fun setAccent(v: AccentPreset, hue: Float? = null) = edit {
        it[Keys.accent] = v.name
        if (hue != null) it[Keys.hue] = hue
    }
    suspend fun setBackground(v: BackgroundStyle) = edit { it[Keys.background] = v.name }
    suspend fun setPerfOverlay(v: Boolean) = edit { it[Keys.perf] = v }
    suspend fun setMaterialYou(v: Boolean) = edit { it[Keys.materialYou] = v }
    suspend fun setPlayerBackground(v: PlayerBackground) = edit { it[Keys.playerBg] = v.name }
    suspend fun setPlayback(p: PlaybackPrefs) = edit {
        it[Keys.fadePlay] = p.fadePlayPause; it[Keys.fadeSkip] = p.fadeSkip
        it[Keys.speed] = p.speed.coerceIn(0.5f, 2f); it[Keys.pitch] = p.pitch.coerceIn(0.5f, 2f)
        it[Keys.skipSilence] = p.skipSilence; it[Keys.normalization] = p.normalization.name; it[Keys.focus] = p.focus.name
        it[Keys.noisy] = p.pauseOnDisconnect; it[Keys.btResume] = p.resumeOnBluetooth
    }
    suspend fun setEq(e: EqPrefs) = edit {
        it[Keys.eqOn] = e.enabled; it[Keys.eqPreset] = e.preset; it[Keys.eqBands] = e.bands.joinToString(","); it[Keys.bass] = e.bassBoost.coerceIn(0, 1000)
    }
    suspend fun setLibrary(l: LibraryPrefs) = edit {
        it[Keys.exFolders] = l.excludedFolders; it[Keys.exVolumes] = l.excludedVolumes
        it[Keys.minDuration] = l.minDurationSec.coerceIn(0, 600); it[Keys.separators] = l.separators
    }
    suspend fun setLyrics(l: LyricsPrefs) = edit {
        it[Keys.lyricsOffset] = l.offsetMs.coerceIn(-10_000, 10_000); it[Keys.lyricsSize] = l.size.name
        if (l.folderUri != null) it[Keys.lyricsFolder] = l.folderUri else it.remove(Keys.lyricsFolder)
    }
    suspend fun setNotificationActions(v: Set<NotificationAction>) = edit { it[Keys.notifActions] = v.map { a -> a.name }.toSet() }
    suspend fun setCrashLog(v: Boolean) = edit { it[Keys.crash] = v }
    suspend fun setDebugLog(v: Boolean) = edit { it[Keys.debug] = v }
    suspend fun setTracksSort(s: TrackSort, ascending: Boolean) = edit { it[Keys.tracksSort] = s.name; it[Keys.tracksAsc] = ascending }

    suspend fun setListening(l: ListeningPrefs) = edit {
        it[Keys.listenRecord] = l.record; it[Keys.listenPrivate] = l.private; it[Keys.listenGoal] = l.goalMin.coerceIn(0, 1440)
        it[Keys.listenCalendar] = l.calendar.name; it[Keys.listenWeek] = l.weekStart.name; it[Keys.listenKeep] = l.keepDays.coerceAtLeast(0)
    }
    suspend fun setAudio(a: AudioPrefs) = edit { it[Keys.audioMode] = a.mode.name; it[Keys.bitPerfect] = a.bitPerfect; it[Keys.badges] = a.badges }

    companion object {
        /** Every key with a value, as plain JSON-friendly values: used by backup export. */
        fun dump(p: Preferences): Map<String, Any> = p.asMap().mapKeys { it.key.name }.mapValues { (_, v) -> if (v is Set<*>) v.map { it.toString() } else v }

        fun read(p: Preferences): Prefs = Prefs(
            onboardingDone = p[Keys.onboarding] ?: false,
            permissionAsked = p[Keys.asked] ?: false,
            showDemo = p[Keys.demo] ?: true,
            userName = p[Keys.name] ?: "",
            reduceMotion = p[Keys.reduce] ?: false,
            glassBlur = p[Keys.glass],
            sort = enumOr(p[Keys.sort], SortOrder.TITLE),
            theme = ThemeChoice(
                accent = enumOr(p[Keys.accent], AccentPreset.RED),
                customHue = p[Keys.hue] ?: 356f,
                background = enumOr(p[Keys.background], BackgroundStyle.BLACK),
            ),
            perfOverlay = p[Keys.perf] ?: false,
            materialYou = p[Keys.materialYou] ?: false,
            playerBackground = enumOr(p[Keys.playerBg], PlayerBackground.ARTWORK_GRADIENT),
            playback = PlaybackPrefs(
                fadePlayPause = p[Keys.fadePlay] ?: false,
                fadeSkip = p[Keys.fadeSkip] ?: false,
                speed = (p[Keys.speed] ?: 1f).coerceIn(0.5f, 2f),
                pitch = (p[Keys.pitch] ?: 1f).coerceIn(0.5f, 2f),
                skipSilence = p[Keys.skipSilence] ?: false,
                normalization = enumOr(p[Keys.normalization], Normalization.OFF),
                focus = enumOr(p[Keys.focus], FocusMode.DUCK),
                pauseOnDisconnect = p[Keys.noisy] ?: true,
                resumeOnBluetooth = p[Keys.btResume] ?: false,
            ),
            eq = EqPrefs(
                enabled = p[Keys.eqOn] ?: false,
                preset = p[Keys.eqPreset] ?: "flat",
                bands = p[Keys.eqBands]?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList(),
                bassBoost = (p[Keys.bass] ?: 0).coerceIn(0, 1000),
            ),
            library = LibraryPrefs(
                excludedFolders = p[Keys.exFolders] ?: emptySet(),
                excludedVolumes = p[Keys.exVolumes] ?: emptySet(),
                minDurationSec = p[Keys.minDuration] ?: 30,
                separators = p[Keys.separators] ?: DefaultArtistSeparators,
            ),
            lyrics = LyricsPrefs(
                offsetMs = p[Keys.lyricsOffset] ?: 0,
                size = enumOr(p[Keys.lyricsSize], LyricsSize.MEDIUM),
                folderUri = p[Keys.lyricsFolder],
            ),
            notificationActions = p[Keys.notifActions]?.mapNotNull { runCatching { NotificationAction.valueOf(it) }.getOrNull() }?.toSet()
                ?: setOf(NotificationAction.LIKE, NotificationAction.SHUFFLE),
            crashLog = p[Keys.crash] ?: true,
            debugLog = p[Keys.debug] ?: false,
            tracksSort = enumOr(p[Keys.tracksSort], TrackSort.TITLE),
            tracksAscending = p[Keys.tracksAsc] ?: true,
            listening = ListeningPrefs(
                record = p[Keys.listenRecord] ?: true, private = p[Keys.listenPrivate] ?: false, goalMin = (p[Keys.listenGoal] ?: 60).coerceIn(0, 1440),
                calendar = enumOr(p[Keys.listenCalendar], CalendarChoice.AUTO), weekStart = enumOr(p[Keys.listenWeek], WeekStart.AUTO), keepDays = (p[Keys.listenKeep] ?: 0).coerceAtLeast(0),
            ),
            audio = AudioPrefs(enumOr(p[Keys.audioMode], app.Nana.audio.AudioMode.AUTOMATIC), p[Keys.bitPerfect] ?: false, p[Keys.badges] ?: false),
        )
    }
}

/**
 * Live blur is a per-frame GPU cost (the content behind the dock is recorded and blurred every frame it changes).
 * When the user has never chosen, it is on only for Android 12+ devices that declare a media performance class
 * (flagship-level GPUs and memory) and are not low-RAM; everything else starts with the opaque fallback.
 */
object GlassDefaults {
    fun auto(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return false
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        if (am?.isLowRamDevice == true) return false
        if (android.os.Build.VERSION.MEDIA_PERFORMANCE_CLASS >= android.os.Build.VERSION_CODES.S) return true
        // Many capable phones never declare a performance class: from Android 13, about 6 GB of memory is enough.
        val memory = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }.totalMem
        return android.os.Build.VERSION.SDK_INT >= 33 && memory >= 5_200_000_000L
    }
}
