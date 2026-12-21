package app.luma.profile

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

/** What picture a profile shows. Encoded as a stable string: never a resource integer or a URL to someone else's photo. */
sealed interface AvatarChoice {
    data class Preset(val id: String) : AvatarChoice
    /** A private 512×512 file in no-backup storage (file name only). */
    data class Photo(val file: String) : AvatarChoice
    /** The signed-in Google account's own photo. */
    data object Google : AvatarChoice
    /** Explicitly no picture: the monogram. */
    data object None : AvatarChoice

    fun encode(): String = when (this) { is Preset -> "preset:$id"; is Photo -> "photo:$file"; Google -> "google"; None -> "none" }

    companion object {
        fun decode(s: String?): AvatarChoice? = when {
            s == null -> null
            s.startsWith("preset:") -> s.removePrefix("preset:").takeIf { Avatars.find(it) != null }?.let { Preset(it) }
            s.startsWith("photo:") -> s.removePrefix("photo:").takeIf { it.matches(Regex("[A-Za-z0-9_.-]+")) }?.let { Photo(it) }
            s == "google" -> Google
            s == "none" -> None
            else -> null
        }
    }
}

/** One profile's own settings. [name] / [avatar] null = not set (fall back to the Google name / photo or the monogram). */
data class ProfileRecord(val scope: String, val name: String? = null, val avatar: AvatarChoice? = null)

/**
 * Profiles kept apart per account: "guest" or "u:<Firebase UID>" (never the email). Stored in no-backup storage so a
 * device backup never carries account-specific data, and separate from luma_prefs so nothing existing changes.
 */
class ProfileStore(context: Context) {
    private val app = context.applicationContext
    private val store: DataStore<Preferences> = shared(app)

    private fun nameKey(scope: String) = stringPreferencesKey("name|$scope")
    private fun avatarKey(scope: String) = stringPreferencesKey("avatar|$scope")

    fun profile(scope: String): Flow<ProfileRecord> = store.data.map { p ->
        ProfileRecord(scope, p[nameKey(scope)], AvatarChoice.decode(p[avatarKey(scope)]))
    }.distinctUntilChanged()

    suspend fun read(scope: String): ProfileRecord = profile(scope).first()

    suspend fun setName(scope: String, name: String?) {
        store.edit { if (name.isNullOrBlank()) it.remove(nameKey(scope)) else it[nameKey(scope)] = name.trim().take(40) }
    }

    /** Atomic swap; returns the previous choice so its private file (if any) can be deleted after the switch. */
    suspend fun setAvatar(scope: String, choice: AvatarChoice?): AvatarChoice? {
        var old: AvatarChoice? = null
        store.edit { p -> old = AvatarChoice.decode(p[avatarKey(scope)]); if (choice == null) p.remove(avatarKey(scope)) else p[avatarKey(scope)] = choice.encode() }
        return old
    }

    companion object {
        @Volatile private var instance: DataStore<Preferences>? = null
        /** One DataStore per file per process (DataStore forbids two over the same file). */
        private fun shared(app: Context): DataStore<Preferences> = instance ?: synchronized(this) {
            instance ?: PreferenceDataStoreFactory.create(produceFile = { File(app.noBackupFilesDir, "nana_profile.preferences_pb") }).also { instance = it }
        }

        const val GUEST = "guest"
        fun scopeFor(uid: String?) = if (uid == null) GUEST else "u:$uid"
    }
}
