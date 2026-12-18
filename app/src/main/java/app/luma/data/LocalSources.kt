package app.luma.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import app.luma.data.db.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/** Reads on-device audio through MediaStore with the version-appropriate permission. */
class MediaStoreScanner(private val context: Context) {
    val permission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    suspend fun scan(): List<TrackEntity> = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext emptyList()
        val collection = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DISPLAY_NAME,
        )
        val out = ArrayList<TrackEntity>()
        context.contentResolver.query(collection, projection, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val iAlbum = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val iAlbumId = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val iDate = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val iName = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val display = c.getString(iName)
                val rawTitle = c.getString(iTitle)
                val title = if (rawTitle.isNullOrBlank() || rawTitle == display || rawTitle == display?.substringBeforeLast('.'))
                    titleFromFileName(display) else rawTitle
                out += TrackEntity(
                    id = "ms:$id",
                    uri = ContentUris.withAppendedId(collection, id).toString(),
                    title = title,
                    artist = cleanArtist(c.getString(iArtist)),
                    album = cleanAlbum(c.getString(iAlbum)),
                    albumKey = "ms-album:" + c.getLong(iAlbumId),
                    durationMs = c.getLong(iDur),
                    source = "device",
                    dateAdded = c.getLong(iDate) * 1000,
                    displayName = display,
                )
            }
        }
        out
    }
}

/** Files chosen in the system picker. Stores a persistable reference, never a copy of the audio. */
class ImportManager(private val context: Context) {
    data class Result(val added: List<TrackEntity>, val failed: Int)

    suspend fun read(uris: List<Uri>): Result = withContext(Dispatchers.IO) {
        val added = mutableListOf<TrackEntity>()
        var failed = 0
        for (uri in uris) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val name = displayName(uri)
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == null &&
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) == null) { failed++; continue }
                val title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: titleFromFileName(name)
                val artist = cleanArtist(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))
                val album = cleanAlbum(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM))
                val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                added += TrackEntity(
                    id = "doc:" + stableId(uri.toString()), uri = uri.toString(), title = title, artist = artist,
                    album = album, albumKey = "doc-album:" + album.lowercase() + "|" + artist.lowercase(),
                    durationMs = duration, source = "imported", dateAdded = System.currentTimeMillis(), displayName = name,
                )
            } catch (e: Exception) {
                failed++
            } finally {
                runCatching { r.release() }
            }
        }
        Result(added, failed)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    private fun stableId(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
}
