package app.luma.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import app.luma.ui.theme.AccentPreset
import app.luma.ui.theme.BackgroundStyle
import app.luma.ui.theme.ThemeChoice

private val Context.lumaPrefs by preferencesDataStore(name = "luma_prefs")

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
    val tintPlayer: Boolean = false,
    val perfOverlay: Boolean = false,
)

class PreferencesStore(private val context: Context) {
    private object Keys {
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
        val tint = booleanPreferencesKey("tint_player")
        val perf = booleanPreferencesKey("perf_overlay")
    }

    val flow: Flow<Prefs> = context.lumaPrefs.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { p ->
            Prefs(
                onboardingDone = p[Keys.onboarding] ?: false,
                permissionAsked = p[Keys.asked] ?: false,
                showDemo = p[Keys.demo] ?: true,
                userName = p[Keys.name] ?: "",
                reduceMotion = p[Keys.reduce] ?: false,
                glassBlur = p[Keys.glass],
                sort = runCatching { SortOrder.valueOf(p[Keys.sort] ?: "TITLE") }.getOrDefault(SortOrder.TITLE),
                theme = ThemeChoice(
                    accent = runCatching { AccentPreset.valueOf(p[Keys.accent] ?: "RED") }.getOrDefault(AccentPreset.RED),
                    customHue = p[Keys.hue] ?: 356f,
                    background = runCatching { BackgroundStyle.valueOf(p[Keys.background] ?: "BLACK") }.getOrDefault(BackgroundStyle.BLACK),
                ),
                tintPlayer = p[Keys.tint] ?: false,
                perfOverlay = p[Keys.perf] ?: false,
            )
        }

    suspend fun finishOnboarding(permissionAsked: Boolean) = context.lumaPrefs.edit {
        it[Keys.onboarding] = true
        if (permissionAsked) it[Keys.asked] = true
    }
    suspend fun setShowDemo(v: Boolean) = context.lumaPrefs.edit { it[Keys.demo] = v }
    suspend fun setName(v: String) = context.lumaPrefs.edit { it[Keys.name] = v.take(40) }
    suspend fun setReduceMotion(v: Boolean) = context.lumaPrefs.edit { it[Keys.reduce] = v }
    suspend fun setGlassBlur(v: Boolean) = context.lumaPrefs.edit { it[Keys.glass] = v }
    suspend fun setSort(v: SortOrder) = context.lumaPrefs.edit { it[Keys.sort] = v.name }
    suspend fun setAccent(v: AccentPreset, hue: Float? = null) = context.lumaPrefs.edit {
        it[Keys.accent] = v.name
        if (hue != null) it[Keys.hue] = hue
    }
    suspend fun setBackground(v: BackgroundStyle) = context.lumaPrefs.edit { it[Keys.background] = v.name }
    suspend fun setTintPlayer(v: Boolean) = context.lumaPrefs.edit { it[Keys.tint] = v }
    suspend fun setPerfOverlay(v: Boolean) = context.lumaPrefs.edit { it[Keys.perf] = v }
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
        return android.os.Build.VERSION.MEDIA_PERFORMANCE_CLASS >= android.os.Build.VERSION_CODES.S
    }
}
