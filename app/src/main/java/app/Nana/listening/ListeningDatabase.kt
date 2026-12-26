package app.Nana.listening

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/**
 * One stretch of real playback: one song, one local clock hour, one speed, one output. [listenedMs] is elapsed real time
 * while audio advanced; the row is rewritten (same [id]) by checkpoints, so nothing can be counted twice.
 */
@Entity(tableName = "listening_intervals", indices = [Index("localDay", "localHour", "listenedMs"), Index("trackId", "listenedMs", "qualified"), Index("sessionId", "listenedMs", "startAt"), Index("startAt")])
data class IntervalEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    /** One playing of the song, from its start to the next song. A repeat is a new one. */
    val playId: String,
    val trackId: String,
    val startAt: Long,
    val endAt: Long,
    val listenedMs: Long,
    /** Day (epoch day) and hour on the wall clock where the user was at the time. Never recomputed later. */
    val localDay: Int,
    val localHour: Int,
    val zone: String,
    val speed: Float,
    /** 1 on exactly one row of a playing: the one in which it reached 30 s or half the song. */
    val qualified: Int,
    val codec: String,
    val quality: String,
    val sampleRate: Int,
    val route: String,
)

/** Names as they were when last played, so reports survive a deleted file. */
@Entity(tableName = "listened_tracks")
data class ListenedTrackEntity(
    @PrimaryKey val trackId: String, val title: String, val artist: String, val album: String, val albumKey: String,
    val genre: String, val durationMs: Long,
    /** First time Nana recorded it; 0 when it had already been played before recording began. */
    val firstAt: Long,
)

/** Times in which recording was switched off or private: "no data", which is not the same as zero. */
@Entity(tableName = "listening_pauses")
data class PauseEntity(@PrimaryKey val startAt: Long, val endAt: Long?)

@Entity(tableName = "listening_meta")
data class MetaEntity(@PrimaryKey val name: String, val value: Long)

data class DaySum(val localDay: Int, val ms: Long)
data class HourSum(val localHour: Int, val ms: Long)
data class TrackSum(val trackId: String, val ms: Long, val plays: Int)
data class SessionSum(val sessionId: String, val ms: Long, val startAt: Long)
data class AudioSum(val codec: String, val quality: String, val sampleRate: Int, val route: String, val ms: Long)
data class LastInterval(val sessionId: String, val endAt: Long)

@Dao
abstract class ListeningDao {
    @Upsert abstract suspend fun put(i: IntervalEntity)
    @Query("SELECT * FROM listened_tracks WHERE trackId = :id") abstract suspend fun track(id: String): ListenedTrackEntity?
    @Upsert abstract suspend fun putTrack(t: ListenedTrackEntity)
    @Query("UPDATE listening_intervals SET codec = :codec, quality = :quality, sampleRate = :rate WHERE playId = :playId AND codec = ''")
    abstract suspend fun fillSource(playId: String, codec: String, quality: String, rate: Int)
    @Query("SELECT sessionId, endAt FROM listening_intervals ORDER BY startAt DESC LIMIT 1") abstract suspend fun last(): LastInterval?

    @Query("SELECT localDay, SUM(listenedMs) AS ms FROM listening_intervals GROUP BY localDay ORDER BY localDay") abstract fun observeDays(): Flow<List<DaySum>>
    @Query("SELECT localDay, SUM(listenedMs) AS ms FROM listening_intervals WHERE localDay >= :from GROUP BY localDay") abstract fun observeDaysFrom(from: Int): Flow<List<DaySum>>
    @Query("SELECT localHour, SUM(listenedMs) AS ms FROM listening_intervals WHERE localDay BETWEEN :from AND :to GROUP BY localHour") abstract suspend fun hours(from: Int, to: Int): List<HourSum>
    @Query("SELECT trackId, SUM(listenedMs) AS ms, SUM(qualified) AS plays FROM listening_intervals WHERE localDay BETWEEN :from AND :to GROUP BY trackId") abstract suspend fun tracks(from: Int, to: Int): List<TrackSum>
    @Query("SELECT sessionId, SUM(listenedMs) AS ms, MIN(startAt) AS startAt FROM listening_intervals WHERE localDay BETWEEN :from AND :to GROUP BY sessionId") abstract suspend fun sessions(from: Int, to: Int): List<SessionSum>
    @Query("SELECT codec, quality, sampleRate, route, SUM(listenedMs) AS ms FROM listening_intervals WHERE localDay BETWEEN :from AND :to GROUP BY codec, quality, sampleRate, route") abstract suspend fun audio(from: Int, to: Int): List<AudioSum>
    // The same without a range: answered from the indexes alone, so all of history stays quick.
    @Query("SELECT trackId, SUM(listenedMs) AS ms, SUM(qualified) AS plays FROM listening_intervals GROUP BY trackId") abstract suspend fun allTrackSums(): List<TrackSum>
    @Query("SELECT sessionId, SUM(listenedMs) AS ms, MIN(startAt) AS startAt FROM listening_intervals GROUP BY sessionId") abstract suspend fun allSessions(): List<SessionSum>
    /** Listening between two days up to the instant [cut]; a stretch that crosses it counts in part. */
    @Query("SELECT COALESCE(SUM(CASE WHEN endAt <= :cut THEN listenedMs WHEN startAt >= :cut THEN 0 ELSE MIN(listenedMs, :cut - startAt) END), 0) FROM listening_intervals WHERE localDay BETWEEN :from AND :to")
    abstract suspend fun sumUntil(from: Int, to: Int, cut: Long): Long
    @Query("SELECT * FROM listened_tracks") abstract suspend fun allTracks(): List<ListenedTrackEntity>
    @Query("SELECT * FROM listening_intervals WHERE startAt > :after ORDER BY startAt, id LIMIT :n") abstract suspend fun page(after: Long, n: Int): List<IntervalEntity>
    @Query("SELECT COUNT(*) FROM listening_intervals") abstract suspend fun count(): Int
    @Query("SELECT COALESCE(SUM(listenedMs), 0) FROM listening_intervals") abstract suspend fun total(): Long

    @Query("SELECT * FROM listening_pauses ORDER BY startAt") abstract fun observePauses(): Flow<List<PauseEntity>>
    @Upsert abstract suspend fun putPause(p: PauseEntity)
    @Query("SELECT * FROM listening_pauses WHERE endAt IS NULL LIMIT 1") abstract suspend fun openPause(): PauseEntity?
    @Query("SELECT value FROM listening_meta WHERE name = :name") abstract fun observeMeta(name: String): Flow<Long?>
    @Query("SELECT value FROM listening_meta WHERE name = :name") abstract suspend fun meta(name: String): Long?
    @Upsert abstract suspend fun putMeta(m: MetaEntity)

    @Query("DELETE FROM listening_intervals") abstract suspend fun clearIntervals()
    @Query("DELETE FROM listened_tracks") abstract suspend fun clearTracks()
    @Query("DELETE FROM listening_pauses WHERE endAt IS NOT NULL") abstract suspend fun clearPauses()
    @Query("DELETE FROM listening_intervals WHERE localDay < :day") abstract suspend fun deleteBefore(day: Int)
    @Query("DELETE FROM listened_tracks WHERE trackId NOT IN (SELECT trackId FROM listening_intervals)") abstract suspend fun dropUnusedTracks()

    @Transaction
    open suspend fun clearAll(now: Long) { clearIntervals(); clearTracks(); clearPauses(); openPause()?.let { clearOpenPause(); putPause(PauseEntity(now, null)) }; putMeta(MetaEntity(SINCE, now)) }
    @Query("DELETE FROM listening_pauses") abstract suspend fun clearOpenPause()
    companion object { const val SINCE = "since" }
}

/**
 * Listening history lives in a file of its own: Android's cloud backup skips it (see res/xml/data_extraction_rules.xml),
 * while playlists and likes in luma.db keep being backed up as before.
 */
@Database(entities = [IntervalEntity::class, ListenedTrackEntity::class, PauseEntity::class, MetaEntity::class], version = 1, exportSchema = true)
abstract class ListeningDatabase : RoomDatabase() { abstract fun dao(): ListeningDao }
