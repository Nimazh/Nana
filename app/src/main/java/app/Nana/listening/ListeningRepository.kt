package app.Nana.listening

import android.content.Context
import androidx.room.Room
import app.Nana.data.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.Writer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Writes and reads listening history. All writes go through one queue, in order, off the main thread. */
class ListeningRepository(val db: ListeningDatabase, private val scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) {
    val dao: ListeningDao = db.dao()
    private val order = Mutex()
    private val writer = Dispatchers.IO.limitedParallelism(1)
    /** Set by the service: drops the stretch in progress, so a checkpoint can't bring back what was just cleared. */
    @Volatile var onCleared: (() -> Unit)? = null

    val days: Flow<Map<Int, Long>> = dao.observeDays().map { l -> l.associate { it.localDay to it.ms } }.distinctUntilChanged()
    val since: Flow<Long?> = dao.observeMeta(ListeningDao.SINCE)
    val pauses: Flow<List<PauseEntity>> = dao.observePauses()

    fun save(i: IntervalEntity) { scope.launch(writer) { order.withLock { runCatching { dao.put(i) }.onFailure { app.Nana.diag.NanaLog.d("listening", "not saved: ${it.message}") } } } }
    fun saveSource(playId: String, s: ListenSource) { scope.launch(writer) { order.withLock { runCatching { dao.fillSource(playId, s.codec, s.quality, s.sampleRate) } } } }
    /** [playedBefore]: Nana already had plays of it, so it is not a discovery. A known genre is never replaced by nothing. */
    fun saveTrack(t: Track, genre: String?, playedBefore: Boolean) { scope.launch(writer) { order.withLock { runCatching {
        val old = dao.track(t.id)
        dao.putTrack(ListenedTrackEntity(t.id, t.title, t.artist, t.album, t.albumKey, genre?.takeIf { it.isNotBlank() } ?: old?.genre.orEmpty(), t.durationMs, old?.firstAt ?: if (playedBefore) 0 else now()))
    } } } }
    /** Everything handed in so far is on disk when this returns. */
    suspend fun flush() = kotlinx.coroutines.withContext(writer) { order.withLock { } }

    /** The first call fixes "tracking since". */
    suspend fun begin() = order.withLock { if (dao.meta(ListeningDao.SINCE) == null) dao.putMeta(MetaEntity(ListeningDao.SINCE, now())) }
    suspend fun last(): LastInterval? = dao.last()

    /** Remembers when recording was off, so those days show as "no data". */
    suspend fun setRecording(on: Boolean) = order.withLock { val p = dao.openPause(); if (on && p != null) dao.putPause(p.copy(endAt = now())) else if (!on && p == null) dao.putPause(PauseEntity(now(), null)) }

    suspend fun clear() { onCleared?.let { kotlinx.coroutines.withContext(Dispatchers.Main.immediate) { it() } }; kotlinx.coroutines.withContext(writer) { order.withLock { dao.clearAll(now()) } } }
    /** Deletes days older than [keepDays]; 0 keeps everything. "Since" moves along, so old days read as unknown, not as zero. */
    suspend fun trim(keepDays: Int, zone: ZoneId = ZoneId.systemDefault()) { if (keepDays <= 0) return
        val first = Instant.ofEpochMilli(now()).atZone(zone).toLocalDate().minusDays(keepDays - 1L)
        order.withLock { dao.deleteBefore(first.toEpochDay().toInt()); dao.dropUnusedTracks()
            val start = first.atStartOfDay(zone).toInstant().toEpochMilli(); if ((dao.meta(ListeningDao.SINCE) ?: Long.MAX_VALUE) < start) dao.putMeta(MetaEntity(ListeningDao.SINCE, start)) } }

    /** Every stretch as a CSV row, read in pages. Cells that a spreadsheet would run as a formula are defused. */
    suspend fun exportCsv(out: Writer): Int {
        val names = dao.allTracks().associateBy { it.trackId }; var after = Long.MIN_VALUE; var n = 0
        out.write("\uFEFFstart,end,local_day,time_zone,listened_seconds,title,artist,album,playback_speed,counted_play,codec,source_quality,sample_rate_hz,output,session\n")
        while (true) {
            var page = dao.page(after, PAGE); if (page.isEmpty()) break
            // Rows with the same start must not be split between two pages.
            if (page.size == PAGE && page.first().startAt != page.last().startAt) { val cut = page.last().startAt; page = page.filter { it.startAt < cut } }
            for (i in page) { val t = names[i.trackId]
                out.write(listOf(Instant.ofEpochMilli(i.startAt).toString(), Instant.ofEpochMilli(i.endAt).toString(), LocalDate.ofEpochDay(i.localDay.toLong()).toString(), i.zone, "%.1f".format(java.util.Locale.ROOT, i.listenedMs / 1000.0),
                    t?.title.orEmpty(), t?.artist.orEmpty(), t?.album.orEmpty(), i.speed.toString(), i.qualified.toString(), i.codec, i.quality, if (i.sampleRate > 0) i.sampleRate.toString() else "", i.route, i.sessionId).joinToString(",", postfix = "\n", transform = ::cell)); n++ }
            after = page.last().startAt
        }
        return n
    }

    companion object {
        private const val PAGE = 2_000
        fun cell(s: String): String { val safe = if (s.isNotEmpty() && s[0] in "=+-@\t\r" && s.toDoubleOrNull() == null) "'$s" else s; return if (safe.any { it in ",\"\n\r" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe }
        fun open(context: Context, scope: CoroutineScope) = ListeningRepository(Room.databaseBuilder(context, ListeningDatabase::class.java, "listening.db").build(), scope)
    }
}
