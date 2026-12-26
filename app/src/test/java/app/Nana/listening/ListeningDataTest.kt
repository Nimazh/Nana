package app.Nana.listening

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.Track
import app.Nana.data.TrackSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.StringWriter
import java.time.*

/** Reports against a real Room database with known contents. */
@RunWith(AndroidJUnit4::class)
class ListeningDataTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(ctx, ListeningDatabase::class.java).allowMainThreadQueries().build(); private val dao = db.dao()
    private val zone = ZoneId.of("Asia/Tehran"); private var n = 0; private val min = 60_000L; private val h = 60 * min
    private val fa = Calendars(CalendarSystem.PERSIAN, DayOfWeek.SATURDAY); private val now = LocalDateTime.parse("2026-12-23T15:30:00")
    @After fun close() = db.close()
    private fun ms(t: String) = LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()
    private fun add(at: String, len: Long, track: String = "a", session: String = "s$at", plays: Int = 1, codec: String = "FLAC", quality: String = "LOSSLESS", route: String = "WIRED", rate: Int = 44_100) = runBlocking { val t = LocalDateTime.parse(at); dao.put(IntervalEntity("i${n++}", session, "p$n", track, ms(at), ms(at) + len, len, t.toLocalDate().toEpochDay().toInt(), t.hour, zone.id, 1f, plays, codec, quality, rate, route)) }
    private fun song(id: String, artist: String, album: String = "Al", genre: String = "", first: String? = "2026-12-01T00:00:00") = runBlocking { dao.putTrack(ListenedTrackEntity(id, "Song $id", artist, album, "k$album", genre, 200_000, first?.let(::ms) ?: 0)) }
    private fun report(k: PeriodKind, anchor: LocalDate = now.toLocalDate(), goal: Long = h, since: String = "2026-11-01T00:00:00", pauses: List<PauseEntity> = emptyList()) = runBlocking { val days = dao.observeDays().first().associate { it.localDay to it.ms }; ListeningAnalytics.report(fa.period(k, anchor, LocalDate.parse("2026-11-01")), dao, days, Coverage.of(ms(since), pauses, zone), fa, goal, setOf("feat."), now, zone) }

    @Test fun aWeekAddsUp() {
        song("a", "Mira", "One", "Ambient"); song("b", "Kavi feat. Mira", "Two"); song("c", "Kavi", "Two", first = "2026-12-22T09:00:00")
        // This week (Sat 19 Dec to Fri 25): 3 h 30 min. The same stretch of last week: 2 h; its Thursday must not count.
        add("2026-12-19T10:00:00", h, "a", "s1", 3); add("2026-12-19T22:00:00", 30 * min, "b", "s1", 2); add("2026-12-22T09:00:00", 90 * min, "c", "s2", 5, "AAC", "HIGH", "BLUETOOTH"); add("2026-12-23T08:00:00", 30 * min, "a", "s3", 1, "FLAC", "HI_RES", "USB", 96_000)
        add("2026-12-13T10:00:00", 2 * h, "b", "o1", 1); add("2026-12-17T10:00:00", 5 * h, "a", "o2", 1)
        val r = report(PeriodKind.WEEK)
        assertEquals(3 * h + 30 * min, r.totalMs); assertEquals(7, r.bars.size); assertEquals(listOf(90L, 0L, 0L, 90L, 30L, 0L, 0L), r.bars.map { it.ms / min }); assertEquals("Thursday and Friday haven't happened", listOf(true, true, true, true, true, false, false), r.bars.map { it.known })
        assertEquals(5, r.knownDays); assertEquals((3 * h + 30 * min) / 5, r.averageMs); assertEquals(3, r.sessions); assertEquals(90 * min, r.longestSessionMs); assertEquals(3, r.songs); assertEquals(2, r.artists); assertEquals(2, r.goalDays)
        assertEquals(2 * h, r.comparison!!.ms); assertEquals(75, r.comparison!!.percent)
        assertEquals(listOf("c", "a", "b"), r.topTracks.map { it.trackId }); assertEquals(1.0f, r.topTracks.sumOf { it.share.toDouble() }.toFloat(), 0.001f); assertEquals("first last week, second now", -1, r.topTracks[1].moved); assertEquals(-1, r.topTracks[2].moved); assertNull("wasn't there last week", r.topTracks[0].moved)
        val mira = r.topArtists.first { it.name == "Mira" }; assertEquals("a featured song counts for both", 2 * h, mira.ms); assertEquals(2, mira.songs); assertEquals(2 * h, r.topArtists.first { it.name == "Kavi" }.ms); assertEquals(listOf("Two" to 2 * h, "One" to 90 * min), r.topAlbums.map { it.title to it.ms })
        assertEquals(listOf(Slice("Ambient", 90 * min)), r.genres); assertEquals("only the song first heard this week", 90 * min, r.newToYouMs); assertEquals("c", r.mostRepeated!!.trackId)
        assertEquals("no category counts twice", r.totalMs, r.qualities.sumOf { it.ms }); assertEquals(r.totalMs, r.routes.sumOf { it.ms }); assertEquals(30 * min, r.qualities.first { it.key == "HI_RES" }.ms); assertEquals(90 * min, r.hours[9]); assertEquals(9, r.busiestHour)
        assertEquals(longArrayOf(3 * h, 0, 0, 30 * min).toList(), r.dayParts.toList()); assertEquals(0L, r.weekendMs)
    }
    @Test fun withoutEarlierDataThereIsNoComparison() { add("2026-12-22T10:00:00", h); assertNull(report(PeriodKind.WEEK, since = "2026-12-20T00:00:00").comparison); val r = report(PeriodKind.WEEK); assertEquals(0L, r.comparison!!.ms); assertNull("0 gives no percentage", r.comparison!!.percent) }
    @Test fun missingDataIsNotZero() {
        add("2026-12-20T10:00:00", h); add("2026-12-23T10:00:00", h); val off = listOf(PauseEntity(ms("2026-12-20T12:00:00"), ms("2026-12-23T09:00:00"))); val r = report(PeriodKind.WEEK, since = "2026-12-20T08:00:00", pauses = off)
        assertEquals(listOf(false, true, false, false, true, false, false), r.bars.map { it.known }); assertEquals("average over days with data", h, r.averageMs)
        val c = Coverage.of(ms("2026-12-20T08:00:00"), off, zone); assertFalse(c.known(LocalDate.parse("2026-12-19"))); assertTrue("partly recorded", c.known(LocalDate.parse("2026-12-20"))); assertFalse(c.known(LocalDate.parse("2026-12-22")))
    }
    @Test fun everyPeriodHasItsBars() { add("2026-12-23T10:00:00", h); add("2026-04-10T10:00:00", h); assertEquals(24, report(PeriodKind.TODAY).bars.size); assertEquals(30, report(PeriodKind.MONTH).bars.size); val y = report(PeriodKind.YEAR); assertEquals(12, y.bars.size); assertEquals(2 * h, y.bars.sumOf { it.ms }); val e = report(PeriodKind.MONTH, LocalDate.parse("2026-08-01")); assertEquals(0L, e.totalMs); assertTrue(e.bars.none { it.known }); assertNull(e.bestDay); assertEquals(0L, e.averageMs) }
    @Test fun recordsAndMilestones() = runBlocking { song("a", "Mira"); for (d in 10..19) add("2026-12-${d}T10:00:00", 65 * min, plays = 2); add("2026-12-22T10:00:00", 30 * min); add("2026-12-23T10:00:00", 2 * h)
        val days = dao.observeDays().first().associate { it.localDay to it.ms }; val r = ListeningAnalytics.records(dao, days, Coverage.of(ms("2026-12-01T00:00:00"), emptyList(), zone), fa, h, emptySet(), now.toLocalDate())
        assertEquals(Streak(2, 10), r.listening); assertEquals(Streak(1, 10), r.goal); assertEquals(2 * h, r.bestDay!!.ms); assertEquals(LocalDate.parse("2026-12-12").toEpochDay().toInt(), r.bestWeek!!.localDay); assertEquals(7 * 65 * min, r.bestWeek!!.ms); assertEquals(listOf(Milestone.H10, Milestone.D7), r.milestones); assertEquals("a", r.topTrack!!.trackId) }

    @Test fun clearingTrimmingAndPausing() = runBlocking {
        var clock = ms("2026-12-23T12:00:00"); val repo = ListeningRepository(db, this, { clock }); repo.begin(); repo.begin(); assertEquals(clock, dao.meta(ListeningDao.SINCE)); song("a", "Mira"); song("old", "Mira"); add("2026-12-01T10:00:00", h, "old"); add("2026-12-22T10:00:00", h, "a"); dao.putMeta(MetaEntity(ListeningDao.SINCE, ms("2026-11-01T00:00:00")))
        repo.trim(0, zone); assertEquals(2, dao.count()); repo.trim(10, zone); assertEquals(1, dao.count()); assertEquals("names without listening go too", listOf("a"), dao.allTracks().map { it.trackId }); assertEquals("since moves with the limit", ms("2026-12-14T00:00:00"), dao.meta(ListeningDao.SINCE))
        repo.setRecording(false); repo.setRecording(false); clock += h; repo.setRecording(true); assertEquals(1, dao.observePauses().first().size); repo.setRecording(false); var dropped = false; repo.onCleared = { dropped = true }
        repo.clear(); assertTrue("the running stretch is dropped first", dropped); assertEquals(0, dao.count()); assertEquals(0, dao.allTracks().size); assertEquals(clock, dao.meta(ListeningDao.SINCE)); assertEquals("still off after clearing", 1, dao.observePauses().first().count { it.endAt == null })
    }
    @Test fun csvIsCompleteAndSafe() = runBlocking { runBlocking { dao.putTrack(ListenedTrackEntity("x", "=HYPERLINK(\"http://a\")", "A, \"B\"", "شب", "k", "", 1, 1)) }; repeat(4_500) { i -> dao.put(IntervalEntity("r$i", "s", "p", "x", 1_000L * (i / 3), 1_000L * (i / 3) + 10, 10, 20_000, 1, "Asia/Tehran", 1f, 0, "MP3", "HIGH", 44_100, "SPEAKER")) }
        val w = StringWriter(); assertEquals(4_500, ListeningRepository(db, this).exportCsv(w)); val lines = w.toString().trimEnd().lines(); assertEquals(4_501, lines.size); assertTrue(lines[1], lines[1].contains("\"'=HYPERLINK(\"\"http://a\"\")\",\"A, \"\"B\"\"\",شب")) }

    /** 300,000 stretches, about eight years of heavy listening. JVM and SQLite on a computer, not a phone. */
    @Test fun staysFastWithHundredsOfThousandsOfRows() = runBlocking {
        val r = java.util.Random(1); db.runInTransaction { val st = db.compileStatement("INSERT INTO listening_intervals VALUES (?,?,?,?,?,?,?,?,?,?,1.0,?,?,?,44100,'WIRED')"); repeat(300_000) { i -> val day = 17_800 + i / 100; val at = day * 86_400_000L + (i % 100) * 600_000L; st.bindString(1, "$i"); st.bindString(2, "s${i / 8}"); st.bindString(3, "p$i"); st.bindString(4, "t${r.nextInt(3_000)}"); st.bindLong(5, at); st.bindLong(6, at + 200_000); st.bindLong(7, 200_000); st.bindLong(8, day.toLong()); st.bindLong(9, (i % 100 / 6 % 24).toLong()); st.bindString(10, "Asia/Tehran"); st.bindLong(11, 1); st.bindString(12, if (i % 3 == 0) "FLAC" else "MP3"); st.bindString(13, if (i % 3 == 0) "LOSSLESS" else "HIGH"); st.executeInsert() }
            repeat(3_000) { db.openHelper.writableDatabase.execSQL("INSERT INTO listened_tracks VALUES ('t$it','T$it','Artist ${it % 400}','Al ${it % 700}','k${it % 700}','',200000,0)") } }
        fun time(n: String, f: suspend () -> Unit) { runBlocking { f() }; val t0 = System.nanoTime(); runBlocking { f() }; println("LISTENDB $n: ${(System.nanoTime() - t0) / 1_000_000} ms with 300,000 rows") }
        val end = LocalDate.ofEpochDay(17_800L + 2_999); val at = end.atTime(20, 0); lateinit var days: Map<Int, Long>; val cover = Coverage(LocalDate.ofEpochDay(17_800), emptyList())
        time("all days") { days = dao.observeDays().first().associate { it.localDay to it.ms } }; time("today (Home)") { dao.observeDaysFrom(17_800 + 2_998).first() }
        for (k in listOf(PeriodKind.TODAY, PeriodKind.WEEK, PeriodKind.MONTH, PeriodKind.YEAR, PeriodKind.ALL)) time("report $k") { ListeningAnalytics.report(fa.period(k, end, LocalDate.ofEpochDay(17_800)), dao, days, cover, fa, h, emptySet(), at, zone) }
        time("records") { ListeningAnalytics.records(dao, days, cover, fa, h, emptySet(), end) }; assertEquals(300_000 * 200_000L, days.values.sum())
    }
}
