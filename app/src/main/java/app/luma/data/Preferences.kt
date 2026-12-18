package app.luma.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.lumaPrefs by preferencesDataStore(name = "luma_prefs")

data class Prefs(
    val onboardingDone: Boolean = false,
    val permissionAsked: Boolean = false,
    val showDemo: Boolean = true,
    val userName: String = "",
    val reduceMotion: Boolean = false,
    val glassBlur: Boolean = true,
    val sort: SortOrder = SortOrder.TITLE,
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
                glassBlur = p[Keys.glass] ?: true,
                sort = runCatching { SortOrder.valueOf(p[Keys.sort] ?: "TITLE") }.getOrDefault(SortOrder.TITLE),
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
}
