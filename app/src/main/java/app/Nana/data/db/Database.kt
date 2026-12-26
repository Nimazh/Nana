package app.Nana.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey val id: String,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumKey: String,
    val durationMs: Long,
    /** "device" (MediaStore) or "imported" (system file picker). */
    val source: String,
    val dateAdded: Long,
    val displayName: String?,
    // v2 (Nana 0.6.0): sorting and library filters. Defaults keep v1 rows valid after the migration.
    @ColumnInfo(defaultValue = "0") val dateModified: Long = 0,
    @ColumnInfo(defaultValue = "0") val year: Int = 0,
    @ColumnInfo(defaultValue = "0") val trackNumber: Int = 0,
    @ColumnInfo(defaultValue = "") val folder: String = "",
    @ColumnInfo(defaultValue = "") val volume: String = "",
)

@Entity(tableName = "likes")
data class LikeEntity(@PrimaryKey val trackId: String, val likedAt: Long)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "playlist_tracks", indices = [Index("playlistId")])
data class PlaylistTrackEntity(
    @PrimaryKey(autoGenerate = true) val entryId: Long = 0,
    val playlistId: Long,
    val trackId: String,
    val position: Int,
)

@Entity(tableName = "queue_items")
data class QueueItemEntity(@PrimaryKey val position: Int, val trackId: String)

@Entity(tableName = "playback_state")
data class PlaybackStateEntity(
    @PrimaryKey val id: Int = 0,
    val currentIndex: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeatMode: Int,
    val savedAt: Long,
)

@Entity(tableName = "play_stats")
data class PlayStatEntity(@PrimaryKey val trackId: String, val playCount: Int, val lastPlayedAt: Long)

@Entity(tableName = "lyrics")
data class LyricsEntity(@PrimaryKey val trackId: String, val uri: String)

/**
 * What a file really contains, read from its own headers ([app.Nana.audio.AudioProbe]). One row per song; [stamp] tells
 * whether the file has changed since. Zero and empty mean "not known", never a guess.
 */
@Entity(tableName = "audio_info")
data class AudioInfoEntity(
    @PrimaryKey val trackId: String,
    val stamp: String,
    val codec: String,
    val profile: String,
    val container: String,
    val compression: String,
    val quality: String,
    val sampleRate: Int,
    val bitDepth: Int,
    val bitrate: Int,
    val bitrateMode: String,
    val channels: Int,
    val sizeBytes: Long,
    val durationMs: Long,
    val problem: String,
    val scannedAt: Long,
)

@Dao
interface AudioInfoDao {
    @Query("SELECT * FROM audio_info") fun observe(): Flow<List<AudioInfoEntity>>
    @Query("SELECT * FROM audio_info WHERE trackId = :id") suspend fun find(id: String): AudioInfoEntity?
    @Query("SELECT trackId, stamp FROM audio_info") suspend fun stamps(): List<AudioStamp>
    @Upsert suspend fun put(items: List<AudioInfoEntity>)
    @Query("DELETE FROM audio_info WHERE trackId NOT LIKE 'demo:%' AND trackId NOT IN (SELECT id FROM tracks)") suspend fun dropOrphans()
}
data class AudioStamp(val trackId: String, val stamp: String)

@Dao
abstract class LibraryDao {
    @Query("SELECT * FROM tracks") abstract fun observeTracks(): Flow<List<TrackEntity>>
    @Query("SELECT * FROM tracks WHERE id IN (:ids)") abstract suspend fun tracksByIds(ids: List<String>): List<TrackEntity>
    @Query("SELECT id FROM tracks WHERE source = :source") abstract suspend fun idsFor(source: String): List<String>
    @Upsert abstract suspend fun upsertTracks(items: List<TrackEntity>)
    @Query("DELETE FROM tracks WHERE id IN (:ids)") abstract suspend fun deleteTracks(ids: List<String>)

    @Query("SELECT trackId FROM likes ORDER BY likedAt DESC") abstract fun observeLikes(): Flow<List<String>>
    @Query("SELECT COUNT(*) FROM likes WHERE trackId = :id") abstract suspend fun likeCount(id: String): Int
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun like(e: LikeEntity)
    @Query("DELETE FROM likes WHERE trackId = :id") abstract suspend fun unlike(id: String)

    @Query("SELECT * FROM playlists ORDER BY updatedAt DESC") abstract fun observePlaylists(): Flow<List<PlaylistEntity>>
    @Query("SELECT * FROM playlist_tracks ORDER BY playlistId, position") abstract fun observePlaylistTracks(): Flow<List<PlaylistTrackEntity>>
    @Insert abstract suspend fun insertPlaylist(p: PlaylistEntity): Long
    @Query("UPDATE playlists SET name = :name, updatedAt = :now WHERE id = :id") abstract suspend fun renamePlaylist(id: Long, name: String, now: Long)
    @Query("UPDATE playlists SET updatedAt = :now WHERE id = :id") abstract suspend fun touchPlaylist(id: Long, now: Long)
    @Query("DELETE FROM playlists WHERE id = :id") abstract suspend fun deletePlaylistRow(id: Long)
    @Query("DELETE FROM playlist_tracks WHERE playlistId = :id") abstract suspend fun clearPlaylist(id: Long)
    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlistId = :id") abstract suspend fun maxPosition(id: Long): Int
    @Query("SELECT trackId FROM playlist_tracks WHERE playlistId = :id ORDER BY position") abstract suspend fun playlistTrackIds(id: Long): List<String>
    @Insert abstract suspend fun insertEntries(items: List<PlaylistTrackEntity>)

    @Transaction
    open suspend fun deletePlaylist(id: Long) { clearPlaylist(id); deletePlaylistRow(id) }

    @Transaction
    open suspend fun setPlaylistTracks(id: Long, ids: List<String>, now: Long) {
        clearPlaylist(id)
        if (ids.isNotEmpty()) insertEntries(ids.mapIndexed { i, t -> PlaylistTrackEntity(playlistId = id, trackId = t, position = i) })
        touchPlaylist(id, now)
    }

    @Query("SELECT * FROM queue_items ORDER BY position") abstract suspend fun queue(): List<QueueItemEntity>
    @Query("DELETE FROM queue_items") abstract suspend fun clearQueue()
    @Insert abstract suspend fun insertQueue(items: List<QueueItemEntity>)
    @Query("SELECT * FROM playback_state WHERE id = 0") abstract suspend fun playbackState(): PlaybackStateEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun putPlaybackState(s: PlaybackStateEntity)

    @Transaction
    open suspend fun saveQueue(items: List<QueueItemEntity>, state: PlaybackStateEntity) {
        clearQueue()
        if (items.isNotEmpty()) insertQueue(items)
        putPlaybackState(state)
    }

    @Query("SELECT * FROM play_stats") abstract fun observeStats(): Flow<List<PlayStatEntity>>
    @Query("SELECT * FROM play_stats WHERE trackId = :id") abstract suspend fun stat(id: String): PlayStatEntity?
    @Query("DELETE FROM play_stats") abstract suspend fun clearStats()
    @Query("SELECT * FROM likes") abstract suspend fun allLikes(): List<LikeEntity>
    @Query("SELECT * FROM playlists") abstract suspend fun allPlaylists(): List<PlaylistEntity>
    @Query("SELECT * FROM tracks") abstract suspend fun allTracks(): List<TrackEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun putStat(s: PlayStatEntity)

    @Transaction
    open suspend fun recordPlay(id: String, now: Long) {
        val s = stat(id)
        putStat(PlayStatEntity(id, (s?.playCount ?: 0) + 1, now))
    }

    @Query("SELECT * FROM lyrics") abstract fun observeLyrics(): Flow<List<LyricsEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun putLyrics(l: LyricsEntity)
}

@Database(
    entities = [TrackEntity::class, LikeEntity::class, PlaylistEntity::class, PlaylistTrackEntity::class,
        QueueItemEntity::class, PlaybackStateEntity::class, PlayStatEntity::class, LyricsEntity::class, AudioInfoEntity::class],
    version = 3,
    exportSchema = true,
)
abstract class NanaDatabase : RoomDatabase() {
    abstract fun dao(): LibraryDao
    abstract fun audioInfo(): AudioInfoDao
}

/** 1 → 2: new track columns for sorting and filtering. Existing rows keep every value; new columns start empty. */
val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE tracks ADD COLUMN dateModified INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE tracks ADD COLUMN year INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE tracks ADD COLUMN trackNumber INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE tracks ADD COLUMN folder TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE tracks ADD COLUMN volume TEXT NOT NULL DEFAULT ''")
    }
}

/** 2 → 3 (Nana 0.14.0): a cache of what each audio file contains. No existing table is touched. */
val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS `audio_info` (`trackId` TEXT NOT NULL, `stamp` TEXT NOT NULL, `codec` TEXT NOT NULL, `profile` TEXT NOT NULL, `container` TEXT NOT NULL, `compression` TEXT NOT NULL, `quality` TEXT NOT NULL, `sampleRate` INTEGER NOT NULL, `bitDepth` INTEGER NOT NULL, `bitrate` INTEGER NOT NULL, `bitrateMode` TEXT NOT NULL, `channels` INTEGER NOT NULL, `sizeBytes` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `problem` TEXT NOT NULL, `scannedAt` INTEGER NOT NULL, PRIMARY KEY(`trackId`))""")
    }
}
