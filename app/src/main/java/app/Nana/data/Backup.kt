package app.Nana.data

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream

/**
 * Backup as one JSON file through the Storage Access Framework: playlists, likes and settings. Songs are written with
 * their id, title and artist, so a restore on another phone can match them by title and artist when ids differ.
 * Settings keep their types. Nothing is sent anywhere; the user picks where the file goes.
 */
class Backup(private val context: Context, private val repo: LibraryRepository, private val prefs: PreferencesStore) {
    data class Exported(val playlists: Int, val likes: Int)
    data class Imported(val playlists: Int, val likes: Int, val missing: Int, val settings: Int)

    suspend fun export(uri: Uri): Exported = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri, "wt")!!.use { export(it) }
    }
    suspend fun import(uri: Uri): Imported = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)!!.use { import(it) }
    }

    suspend fun export(out: OutputStream): Exported {
        val all = repo.tracksForMatching().associateBy { it.id }
        fun song(id: String) = JSONObject().put("id", id).apply { all[id]?.let { put("title", it.title).put("artist", it.artist) } }
        val likes = repo.likesForBackup()
        val playlists = repo.playlistsForBackup()
        val settings = JSONObject()
        prefs.dataStorePrefs().asMap().forEach { (k, v) ->
            if (k.name in SkipKeys) return@forEach
            val (t, value) = when (v) {
                is Boolean -> "b" to v; is Int -> "i" to v; is Long -> "l" to v; is Float -> "f" to v.toDouble(); is Double -> "d" to v
                is String -> "s" to v; is Set<*> -> "ss" to JSONArray(v.map { it.toString() }.sorted())
                else -> return@forEach
            }
            settings.put(k.name, JSONObject().put("t", t).put("v", value))
        }
        val root = JSONObject()
            .put("format", "nana-backup").put("version", 1).put("exportedAt", System.currentTimeMillis())
            .put("likes", JSONArray(likes.map(::song)))
            .put("playlists", JSONArray(playlists.map { (name, ids) -> JSONObject().put("name", name).put("songs", JSONArray(ids.map(::song))) }))
            .put("settings", settings)
        out.write(root.toString(2).toByteArray())
        return Exported(playlists.size, likes.size)
    }

    suspend fun import(input: InputStream): Imported {
        val root = JSONObject(input.readBytes().decodeToString())
        require(root.optString("format") == "nana-backup") { "Not a Nana backup" }
        val all = repo.tracksForMatching()
        val byId = all.associateBy { it.id }
        val byName = all.groupBy { normalizeForSearch(it.title) + "|" + normalizeForSearch(it.artist) }
        var missing = 0
        fun resolve(o: JSONObject): String? {
            val id = o.optString("id")
            if (byId.containsKey(id)) return id
            val key = normalizeForSearch(o.optString("title")) + "|" + normalizeForSearch(o.optString("artist"))
            return byName[key]?.firstOrNull()?.id ?: run { missing++; null }
        }
        val likes = root.optJSONArray("likes") ?: JSONArray()
        var liked = 0
        for (i in 0 until likes.length()) resolve(likes.getJSONObject(i))?.let { repo.setLiked(it); liked++ }
        val existing = repo.playlistNames().toMutableSet()
        val pls = root.optJSONArray("playlists") ?: JSONArray()
        var created = 0
        for (i in 0 until pls.length()) {
            val p = pls.getJSONObject(i)
            val songs = p.optJSONArray("songs") ?: JSONArray()
            val ids = (0 until songs.length()).mapNotNull { resolve(songs.getJSONObject(it)) }
            var name = p.optString("name").ifBlank { "Playlist" }
            if (name in existing) name = "$name (restored)"
            repo.createPlaylist(name, ids); existing += name; created++
        }
        val settings = root.optJSONObject("settings") ?: JSONObject()
        var applied = 0
        prefs.edit { mp ->
            settings.keys().forEach { k ->
                if (k in SkipKeys) return@forEach
                val o = settings.optJSONObject(k) ?: return@forEach
                when (o.optString("t")) {
                    "b" -> mp[booleanPreferencesKey(k)] = o.getBoolean("v")
                    "i" -> mp[intPreferencesKey(k)] = o.getInt("v")
                    "l" -> mp[longPreferencesKey(k)] = o.getLong("v")
                    "f" -> mp[floatPreferencesKey(k)] = o.getDouble("v").toFloat()
                    "d" -> mp[doublePreferencesKey(k)] = o.getDouble("v")
                    "s" -> mp[stringPreferencesKey(k)] = o.getString("v")
                    "ss" -> { val a = o.getJSONArray("v"); mp[stringSetPreferencesKey(k)] = (0 until a.length()).map { a.getString(it) }.toSet() }
                    else -> return@forEach
                }
                applied++
            }
        }
        return Imported(created, liked, missing, applied)
    }

    companion object {
        /** Device-specific: folder grants, the hidden diagnostics overlay, private listening, history limits and USB output don't travel between phones. */
        val SkipKeys = setOf("lyrics_folder", "perf_overlay", "permission_asked", "listening_private", "listening_keep_days", "audio_bit_perfect")
    }
}
