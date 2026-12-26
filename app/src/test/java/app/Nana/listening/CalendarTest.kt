package app.Nana.listening

import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

class CalendarTest {
    private fun d(s: String) = LocalDate.parse(s); private val P = CalendarSystem.PERSIAN
    @Test fun knownDates() {
        for ((g, j) in listOf("2026-12-27" to Triple(1405, 10, 6), "2026-03-21" to Triple(1405, 1, 1), "2025-03-20" to Triple(1403, 12, 30), "2025-03-21" to Triple(1404, 1, 1), "2024-03-20" to Triple(1403, 1, 1), "2021-03-20" to Triple(1399, 12, 30), "2000-03-20" to Triple(1379, 1, 1), "1979-02-11" to Triple(1357, 11, 22), "2030-01-01" to Triple(1408, 10, 12))) { val y = P.of(d(g)); assertEquals(g, j, Triple(y.year, y.month, y.day)); assertEquals(d(g), P.date(j.first, j.second, j.third)) }
        assertEquals(listOf(1399, 1403, 1408, 1412), (1397..1413).filter(SolarHijri::isLeap))
    }
    @Test fun everyDayOfTwoCenturiesFollowsTheOneBefore() { var g = d("1900-01-01"); var y = P.of(g); repeat(73_000) { g = g.plusDays(1); val n = P.of(g); val next = if (y.day < SolarHijri.monthLength(y.year, y.month)) y.copy(day = y.day + 1) else if (y.month < 12) CalendarSystem.YearMonthDay(y.year, y.month + 1, 1) else CalendarSystem.YearMonthDay(y.year + 1, 1, 1); assertEquals("$g", next, n); assertEquals(g, P.date(n.year, n.month, n.day)); y = n } }
    @Test fun periods() {
        val fa = Calendars(P, DayOfWeek.SATURDAY); val en = Calendars(CalendarSystem.GREGORIAN, DayOfWeek.MONDAY); val day = d("2026-12-27")
        assertEquals(d("2026-12-26") to d("2027-01-01"), fa.period(PeriodKind.WEEK, day).let { it.from to it.to }); assertEquals(d("2026-12-21") to d("2026-12-27"), en.period(PeriodKind.WEEK, day).let { it.from to it.to })
        assertEquals("Dey 1405", d("2026-12-22") to d("2027-01-20"), fa.period(PeriodKind.MONTH, day).let { it.from to it.to }); assertEquals(d("2026-03-21") to d("2027-03-20"), fa.period(PeriodKind.YEAR, day).let { it.from to it.to })
        for (c in listOf(fa, en)) for (k in listOf(PeriodKind.TODAY, PeriodKind.WEEK, PeriodKind.MONTH, PeriodKind.YEAR)) { val p = c.period(k, day); val q = c.previous(p)!!; assertEquals("$k touches", p.from, q.to.plusDays(1)); assertEquals(p, c.next(q)) }
        assertNull(en.previous(en.period(PeriodKind.ALL, day, d("2026-01-01")))); val x = en.period(PeriodKind.CUSTOM, day, custom = d("2026-12-10") to d("2026-12-01")); assertEquals(10, x.days); assertEquals(d("2026-11-21") to d("2026-11-30"), en.previous(x)!!.let { it.from to it.to })
    }
    @Test fun anUnfinishedPeriodIsComparedFairly() {
        val en = Calendars(CalendarSystem.GREGORIAN, DayOfWeek.MONDAY); val now = LocalDateTime.parse("2026-12-23T15:30:00"); fun cut(k: PeriodKind, at: LocalDateTime = now) = en.period(k, at.toLocalDate()).let { ListeningAnalytics.comparableUntil(it, en.previous(it)!!, at) }
        assertEquals("Wednesday 15:30 of last week", LocalDateTime.parse("2026-12-16T15:30:00"), cut(PeriodKind.WEEK)); assertEquals(LocalDateTime.parse("2026-12-22T15:30:00"), cut(PeriodKind.TODAY)); assertEquals("February has no 30th", LocalDateTime.parse("2026-03-01T00:00:00"), cut(PeriodKind.MONTH, LocalDateTime.parse("2026-03-30T12:00:00")))
        val old = en.period(PeriodKind.WEEK, d("2026-12-10")); assertEquals("a finished week against a whole one", LocalDateTime.parse("2026-12-07T00:00:00"), ListeningAnalytics.comparableUntil(old, en.previous(old)!!, now))
        assertNull("no percentage of nothing", ListeningAnalytics.compare(5_000, 0).percent); assertEquals(18, ListeningAnalytics.compare(118, 100).percent); assertEquals(-50, ListeningAnalytics.compare(50, 100).percent)
    }
    @Test fun streaks() {
        fun s(days: List<Int>, today: Int, known: (Int) -> Boolean = { true }) = ListeningAnalytics.streak(days.associateWith { 60_000L }, today, 60_000, known)
        assertEquals(Streak(3, 3), s(listOf(8, 9, 10), 10)); assertEquals("today isn't over", Streak(2, 2), s(listOf(8, 9), 10)); assertEquals(Streak(0, 2), s(listOf(7, 8), 10)); assertEquals(Streak(1, 4), s(listOf(1, 2, 3, 4, 10), 10)); assertEquals(Streak(0, 0), s(emptyList(), 10))
        assertEquals("days without data don't break it", Streak(4, 4), s(listOf(1, 2, 5, 6), 6) { it !in 3..4 }); assertEquals("59 s is no listening day", 0, ListeningAnalytics.streak(mapOf(10 to 59_000L), 10, 60_000).longest)
    }
}
