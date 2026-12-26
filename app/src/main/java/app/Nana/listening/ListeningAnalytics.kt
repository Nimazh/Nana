package app.Nana.listening

import app.Nana.data.splitArtists
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** One bar of a chart. [known] is false for days before recording began or while it was off: no data, not zero. */
data class Bar(val from: LocalDate, val to: LocalDate, val hour: Int, val ms: Long, val known: Boolean, val current: Boolean)

data class RankedTrack(val trackId: String, val title: String, val artist: String, val albumKey: String, val ms: Long, val plays: Int, val share: Float, /** Places gained since the previous period; null when it wasn't there or there is nothing to compare. */ val moved: Int?)
data class RankedArtist(val name: String, val ms: Long, val songs: Int, val plays: Int, val topTrack: String, val topTrackId: String)
data class RankedAlbum(val key: String, val title: String, val artist: String, val ms: Long, val songs: Int, val trackId: String)
data class Slice(val key: String, val ms: Long)

/** [ms] of the comparable part of the previous period; [percent] only when that part had any listening. */
data class Comparison(val ms: Long, val delta: Long, val percent: Int?)

data class Report(
    val period: Period, val totalMs: Long, val elapsedDays: Int, val knownDays: Int, val averageMs: Long, val sessions: Int, val averageSessionMs: Long, val longestSessionMs: Long,
    val songs: Int, val artists: Int, val albums: Int, val bestDay: DaySum?, val goalDays: Int, val comparison: Comparison?, val bars: List<Bar>,
    val topTracks: List<RankedTrack>, val topArtists: List<RankedArtist>, val topAlbums: List<RankedAlbum>, val genres: List<Slice>, val genreKnownMs: Long,
    val hours: LongArray, val weekdayMs: Long, val weekendMs: Long, val favouriteWeekday: DayOfWeek?, val mostRepeated: RankedTrack?, val newToYouMs: Long,
    val qualities: List<Slice>, val codecs: List<Slice>, val routes: List<Slice>, val rates: List<Slice>,
) {
    /** Morning 5-11, afternoon 12-16, evening 17-21, late night 22-4. */
    val dayParts: LongArray get() = longArrayOf((5..11).sumOf { hours[it] }, (12..16).sumOf { hours[it] }, (17..21).sumOf { hours[it] }, (listOf(22, 23) + (0..4)).sumOf { hours[it] })
    val busiestHour: Int? get() = hours.indices.maxByOrNull { hours[it] }?.takeIf { hours[it] > 0 }
}

data class Streak(val current: Int, val longest: Int)
data class Records(val listening: Streak, val goal: Streak, val bestDay: DaySum?, val bestWeek: DaySum?, val longestSessionMs: Long, val topTrack: RankedTrack?, val topArtist: RankedArtist?, val totalMs: Long) {
    /** Hours reached, then streaks reached. */
    val milestones: List<Milestone> get() = Milestone.entries.filter { if (it.hours > 0) totalMs >= it.hours * 3_600_000L else listening.longest >= it.days }
}
enum class Milestone(val hours: Int, val days: Int) { H10(10, 0), H50(50, 0), H100(100, 0), H500(500, 0), H1000(1000, 0), D7(0, 7), D30(0, 30) }

/** Which days have data: from the day recording began, minus days that were switched off from start to end. */
class Coverage(val since: LocalDate, private val pauses: List<Pair<LocalDateTime, LocalDateTime?>>) {
    fun known(d: LocalDate): Boolean = d >= since && pauses.none { (a, b) -> a <= d.atStartOfDay() && (b == null || b >= d.plusDays(1).atStartOfDay()) }
    companion object {
        fun of(since: Long, pauses: List<PauseEntity>, zone: ZoneId): Coverage {
            fun local(ms: Long) = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), zone)
            return Coverage(local(since).toLocalDate(), pauses.map { local(it.startAt) to it.endAt?.let(::local) })
        }
    }
}

/**
 * Every number of the dashboard, computed from recorded intervals only. Pure apart from [report], which reads grouped sums;
 * nothing here runs on the main thread.
 *
 * Definitions: an active day has at least [ACTIVE_DAY_MS] of listening. A streak may end today or yesterday, because today
 * isn't over. Goal days are judged by the goal that is set now. Averages divide by days with data that have begun.
 */
object ListeningAnalytics {
    const val ACTIVE_DAY_MS = 60_000L

    fun day(d: LocalDate) = d.toEpochDay().toInt()
    private fun date(day: Int) = LocalDate.ofEpochDay(day.toLong())

    fun streak(days: Map<Int, Long>, today: Int, atLeast: Long, known: (Int) -> Boolean = { true }): Streak {
        val hits = days.filterValues { it >= atLeast }.keys.sorted()
        var longest = 0; var run = 0; var last = Int.MIN_VALUE
        for (d in hits) { run = if (last != Int.MIN_VALUE && gapIsUnknown(last, d, known)) run + 1 else 1; longest = maxOf(longest, run); last = d }
        val alive = hits.isNotEmpty() && (last == today || last == today - 1 || last < today && gapIsUnknown(last, today, known))
        return Streak(if (alive) run else 0, longest)
    }
    /** Days without data neither count nor break a streak. */
    private fun gapIsUnknown(a: Int, b: Int, known: (Int) -> Boolean): Boolean { if (b - a > 400) return false; for (d in a + 1 until b) if (known(d)) return false; return true }

    fun bars(p: Period, days: Map<Int, Long>, hours: LongArray, cal: Calendars, cover: Coverage, now: LocalDateTime): List<Bar> {
        val today = now.toLocalDate()
        fun span(a: LocalDate, b: LocalDate): Bar { var ms = 0L; var known = false; var d = a; while (d <= b) { ms += days[day(d)] ?: 0; if (d <= today && cover.known(d)) known = true; d = d.plusDays(1) }; return Bar(a, b, -1, ms, known || ms > 0, today in a..b) }
        return when {
            p.days == 1 -> (0..23).map { h -> Bar(p.from, p.from, h, hours[h], cover.known(p.from) && (p.from < today || p.from == today && h <= now.hour), p.from == today && h == now.hour) }
            p.kind == PeriodKind.YEAR || p.kind != PeriodKind.MONTH && p.days in 63..800 -> months(p, cal).map { (a, b) -> span(a, b) }
            p.days > 800 -> { val years = LinkedHashMap<Int, Pair<LocalDate, LocalDate>>(); for ((a, b) in months(p, cal)) { val y = cal.system.of(a).year; years[y] = (years[y]?.first ?: a) to b }; years.values.map { (a, b) -> span(a, b) } }
            else -> (0 until p.days).map { p.from.plusDays(it.toLong()).let { d -> span(d, d) } }
        }
    }
    private fun months(p: Period, cal: Calendars): List<Pair<LocalDate, LocalDate>> = buildList {
        var start = cal.system.monthStart(p.from)
        while (start <= p.to) { val next = cal.system.nextMonth(start); add(maxOf(start, p.from) to minOf(next.minusDays(1), p.to)); start = next }
    }

    /** The instant up to which the previous period is comparable: as far into it as now is into [p]. */
    fun comparableUntil(p: Period, previous: Period, now: LocalDateTime): LocalDateTime =
        if (now.toLocalDate() > p.to) previous.to.plusDays(1).atStartOfDay()
        else minOf(previous.from.plusDays(now.toLocalDate().toEpochDay() - p.from.toEpochDay()).atTime(now.toLocalTime()), previous.to.plusDays(1).atStartOfDay())

    fun compare(current: Long, before: Long): Comparison = Comparison(before, current - before, if (before <= 0) null else Math.round((current - before) * 100.0 / before).toInt())

    fun rankTracks(sums: List<TrackSum>, names: Map<String, ListenedTrackEntity>, before: List<TrackSum>?): List<RankedTrack> {
        val total = sums.sumOf { it.ms }.coerceAtLeast(1)
        val old = before?.sortedWith(ORDER)?.withIndex()?.associate { it.value.trackId to it.index }.orEmpty()
        return sums.sortedWith(ORDER).mapIndexed { i, s -> val t = names[s.trackId]
            RankedTrack(s.trackId, t?.title ?: s.trackId, t?.artist.orEmpty(), t?.albumKey.orEmpty(), s.ms, s.plays, s.ms.toFloat() / total, old[s.trackId]?.let { it - i }) }
    }
    private val ORDER = compareByDescending<TrackSum> { it.ms }.thenByDescending { it.plays }.thenBy { it.trackId }

    /** A song by two artists counts in full for both, as in the artist list of the library. */
    fun rankArtists(tracks: List<RankedTrack>, separators: Set<String>): List<RankedArtist> {
        val by = LinkedHashMap<String, MutableList<RankedTrack>>()
        for (t in tracks) if (t.artist.isNotBlank()) for (a in splitArtists(t.artist, separators)) by.getOrPut(a) { ArrayList() } += t
        return by.map { (n, ts) -> val top = ts.maxBy { it.ms }; RankedArtist(n, ts.sumOf { it.ms }, ts.size, ts.sumOf { it.plays }, top.title, top.trackId) }.sortedWith(compareByDescending<RankedArtist> { it.ms }.thenBy { it.name })
    }

    private fun slices(rows: List<AudioSum>, key: (AudioSum) -> String) = rows.groupBy(key).map { (k, v) -> Slice(k, v.sumOf { it.ms }) }.filter { it.ms > 0 }.sortedByDescending { it.ms }

    suspend fun report(p: Period, dao: ListeningDao, days: Map<Int, Long>, cover: Coverage, cal: Calendars, goalMs: Long, separators: Set<String>, now: LocalDateTime, zone: ZoneId): Report {
        val a = day(p.from); val b = day(p.to); val today = now.toLocalDate()
        val whole = days.keys.all { it in a..b }; val sums = if (whole) dao.allTrackSums() else dao.tracks(a, b); val names = dao.allTracks().associateBy { it.trackId }
        val prev = cal.previous(p)?.takeIf { cover.known(it.from) && it.from >= cover.since }
        val hours = LongArray(24).also { for (h in dao.hours(a, b)) it[h.localHour] = h.ms }
        val inside = days.filterKeys { it in a..b }; val total = inside.values.sum()
        val elapsed = (a..minOf(b, day(today))).filter { cover.known(date(it)) || (inside[it] ?: 0) > 0 }
        val sessions = if (whole) dao.allSessions() else dao.sessions(a, b); val audio = dao.audio(a, b)
        val tracks = rankTracks(sums, names, prev?.let { dao.tracks(day(it.from), day(it.to)) }); val artists = rankArtists(tracks, separators)
        val albums = tracks.filter { names[it.trackId]?.album?.isNotBlank() == true }.groupBy { it.albumKey }.map { (k, ts) -> val t = names.getValue(ts.first().trackId); RankedAlbum(k, t.album, if (ts.map { it.artist }.distinct().size == 1) t.artist else ts.maxBy { it.ms }.artist, ts.sumOf { it.ms }, ts.size, ts.first().trackId) }.sortedByDescending { it.ms }
        val genres = tracks.groupBy { names[it.trackId]?.genre.orEmpty() }.filterKeys { it.isNotBlank() }.map { (g, ts) -> Slice(g, ts.sumOf { it.ms }) }.sortedByDescending { it.ms }
        val byWeekday = inside.entries.groupBy { date(it.key).dayOfWeek }.mapValues { e -> e.value.sumOf { it.value } }
        val weekend = if (cal.system == CalendarSystem.PERSIAN) setOf(DayOfWeek.THURSDAY, DayOfWeek.FRIDAY) else setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        val fresh = names.values.filter { it.firstAt > 0 && LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it.firstAt), zone).toLocalDate() in p }.mapTo(HashSet()) { it.trackId }
        val comparison = prev?.let { q -> compare(total, dao.sumUntil(day(q.from), day(q.to), comparableUntil(p, q, now).atZone(zone).toInstant().toEpochMilli())) }
        return Report(
            p, total, (minOf(b, day(today)) - a + 1).coerceAtLeast(0), elapsed.size, if (elapsed.isEmpty()) 0 else total / elapsed.size, sessions.size, if (sessions.isEmpty()) 0 else sessions.sumOf { it.ms } / sessions.size, sessions.maxOfOrNull { it.ms } ?: 0,
            tracks.size, artists.size, albums.size, inside.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.let { DaySum(it.key, it.value) }, if (goalMs <= 0) 0 else inside.count { it.value >= goalMs }, comparison,
            bars(p, days, hours, cal, cover, now), tracks, artists, albums, genres, genres.sumOf { it.ms },
            hours, byWeekday.filterKeys { it !in weekend }.values.sum(), byWeekday.filterKeys { it in weekend }.values.sum(), byWeekday.maxByOrNull { it.value }?.takeIf { it.value > 0 && inside.size >= 7 }?.key,
            tracks.filter { it.plays >= 2 }.maxWithOrNull(compareBy<RankedTrack> { it.plays }.thenBy { it.ms }), sums.filter { it.trackId in fresh }.sumOf { it.ms },
            slices(audio) { it.quality }, slices(audio) { it.codec }, slices(audio) { it.route }, slices(audio.filter { it.sampleRate > 0 }) { it.sampleRate.toString() },
        )
    }

    suspend fun records(dao: ListeningDao, days: Map<Int, Long>, cover: Coverage, cal: Calendars, goalMs: Long, separators: Set<String>, today: LocalDate): Records {
        val known = { d: Int -> cover.known(date(d)) }
        val weeks = days.entries.groupBy { day(cal.weekStart(date(it.key))) }.mapValues { e -> e.value.sumOf { it.value } }
        val tracks = rankTracks(dao.allTrackSums(), dao.allTracks().associateBy { it.trackId }, null)
        fun best(m: Map<Int, Long>) = m.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.let { DaySum(it.key, it.value) }
        return Records(streak(days, day(today), ACTIVE_DAY_MS, known), if (goalMs > 0) streak(days, day(today), goalMs, known) else Streak(0, 0), best(days), best(weeks),
            dao.allSessions().maxOfOrNull { it.ms } ?: 0, tracks.maxWithOrNull(compareBy<RankedTrack> { it.plays }.thenBy { it.ms })?.takeIf { it.plays > 0 }, rankArtists(tracks, separators).firstOrNull(), days.values.sum())
    }
}
