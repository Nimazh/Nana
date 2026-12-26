package app.Nana.listening

import java.time.DayOfWeek
import java.time.LocalDate

/** Months and years as the user counts them. Days are always [LocalDate]; only their grouping and names differ. */
enum class CalendarSystem { GREGORIAN, PERSIAN;
    data class YearMonthDay(val year: Int, val month: Int, val day: Int)
    fun of(d: LocalDate): YearMonthDay = if (this == GREGORIAN) YearMonthDay(d.year, d.monthValue, d.dayOfMonth) else SolarHijri.of(d)
    fun date(year: Int, month: Int, day: Int): LocalDate = if (this == GREGORIAN) LocalDate.of(year, month, day) else SolarHijri.date(year, month, day)
    fun monthStart(d: LocalDate): LocalDate = d.minusDays(of(d).day - 1L)
    fun nextMonth(start: LocalDate): LocalDate { val (y, m) = of(start); return if (m == 12) date(y + 1, 1, 1) else date(y, m + 1, 1) }
    fun previousMonth(start: LocalDate): LocalDate = monthStart(start.minusDays(1))
    fun yearStart(d: LocalDate): LocalDate = date(of(d).year, 1, 1)
}

/** Solar Hijri dates, by the leap-year breaks of the astronomical calendar (valid for the years 1 to 3177). */
object SolarHijri {
    private val BREAKS = intArrayOf(-61, 9, 38, 199, 426, 686, 756, 818, 1111, 1181, 1210, 1635, 2060, 2097, 2192, 2262, 2324, 2394, 2456, 3178)
    private class Year(val leap: Int, val march: Int)
    /** Years since the last leap year (0 = leap) and the day of March on which the year begins. */
    private fun year(jy: Int): Year {
        val gy = jy + 621; var leapJ = -14; var jp = BREAKS[0]; var jump = 0
        for (i in 1 until BREAKS.size) { val jm = BREAKS[i]; jump = jm - jp; if (jy < jm) break; leapJ += jump / 33 * 8 + jump % 33 / 4; jp = jm }
        var n = jy - jp
        leapJ += n / 33 * 8 + (n % 33 + 3) / 4
        if (jump % 33 == 4 && jump - n == 4) leapJ++
        val leapG = gy / 4 - (gy / 100 + 1) * 3 / 4 - 150
        val march = 20 + leapJ - leapG
        if (jump - n < 6) n = n - jump + (jump + 4) / 33 * 33
        var leap = ((n + 1) % 33 - 1) % 4
        if (leap == -1) leap = 4
        return Year(leap, march)
    }
    fun isLeap(jy: Int) = year(jy).leap == 0
    fun monthLength(jy: Int, m: Int) = if (m <= 6) 31 else if (m <= 11) 30 else if (isLeap(jy)) 30 else 29
    fun date(jy: Int, m: Int, d: Int): LocalDate = LocalDate.of(jy + 621, 3, year(jy).march).plusDays(((m - 1) * 31 - m / 7 * (m - 7) + d - 1).toLong())
    fun of(d: LocalDate): CalendarSystem.YearMonthDay {
        var jy = d.year - 621; var start = date(jy, 1, 1)
        if (d < start) { jy--; start = date(jy, 1, 1) }
        val k = (d.toEpochDay() - start.toEpochDay()).toInt()
        return if (k < 186) CalendarSystem.YearMonthDay(jy, k / 31 + 1, k % 31 + 1) else CalendarSystem.YearMonthDay(jy, (k - 186) / 30 + 7, (k - 186) % 30 + 1)
    }
}

enum class PeriodKind { TODAY, WEEK, MONTH, YEAR, ALL, CUSTOM }

/** A run of whole local days, both ends included. */
data class Period(val kind: PeriodKind, val from: LocalDate, val to: LocalDate) {
    val days: Int get() = (to.toEpochDay() - from.toEpochDay()).toInt() + 1
    operator fun contains(d: LocalDate) = d in from..to
}

/** The calendar settings, and the arithmetic of periods that follows from them. */
data class Calendars(val system: CalendarSystem, val weekStart: DayOfWeek) {
    fun weekStart(d: LocalDate): LocalDate = d.minusDays(((d.dayOfWeek.value - weekStart.value + 7) % 7).toLong())
    fun period(kind: PeriodKind, anchor: LocalDate, since: LocalDate = anchor, custom: Pair<LocalDate, LocalDate>? = null): Period = when (kind) {
        PeriodKind.TODAY -> Period(kind, anchor, anchor)
        PeriodKind.WEEK -> weekStart(anchor).let { Period(kind, it, it.plusDays(6)) }
        PeriodKind.MONTH -> system.monthStart(anchor).let { Period(kind, it, system.nextMonth(it).minusDays(1)) }
        PeriodKind.YEAR -> system.yearStart(anchor).let { Period(kind, it, system.date(system.of(it).year + 1, 1, 1).minusDays(1)) }
        PeriodKind.ALL -> Period(kind, minOf(since, anchor), anchor)
        PeriodKind.CUSTOM -> { val (a, b) = custom ?: (anchor to anchor); Period(kind, minOf(a, b), maxOf(a, b)) }
    }
    /** The equivalent period before [p]; null for all time. */
    fun previous(p: Period): Period? = when (p.kind) {
        PeriodKind.ALL -> null
        PeriodKind.CUSTOM -> Period(p.kind, p.from.minusDays(p.days.toLong()), p.from.minusDays(1))
        else -> period(p.kind, p.from.minusDays(1))
    }
    fun next(p: Period): Period? = when (p.kind) { PeriodKind.ALL -> null; PeriodKind.CUSTOM -> Period(p.kind, p.to.plusDays(1), p.to.plusDays(p.days.toLong())); else -> period(p.kind, p.to.plusDays(1)) }
}
