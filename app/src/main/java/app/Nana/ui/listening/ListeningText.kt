package app.Nana.ui.listening

import android.content.res.Resources
import app.Nana.R
import app.Nana.data.CalendarChoice
import app.Nana.data.ListeningPrefs
import app.Nana.data.WeekStart
import app.Nana.listening.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** Durations, dates and names in the user's language and calendar. Plain functions, shared by screens and shared pictures. */
class ListeningText(private val res: Resources, val cal: Calendars) {
    private val locale: Locale = res.configuration.locales[0]
    private val persian get() = cal.system == CalendarSystem.PERSIAN
    private val months: Array<String> by lazy { res.getStringArray(R.array.la_persian_months) }
    fun number(n: Int): String = String.format(locale, "%d", n)

    fun duration(ms: Long): String { val m = ms / 60_000; return when { ms in 1..59_999 -> res.getString(R.string.la_s, maxOf(1, (ms / 1000).toInt())); m < 60 -> res.getString(R.string.la_m, m.toInt()); m % 60 == 0L -> res.getString(R.string.la_h, (m / 60).toInt()); else -> res.getString(R.string.la_hm, (m / 60).toInt(), (m % 60).toInt()) } }
    /** For axes. */
    fun short(ms: Long): String = if (ms >= 3_600_000) res.getString(R.string.la_h_short, (ms / 3_600_000).toInt()) else res.getString(R.string.la_m_short, (ms / 60_000).toInt())
    fun hour(h: Int): String = java.time.LocalTime.of(h, 0).format(DateTimeFormatter.ofPattern(if (android.text.format.DateFormat.getBestDateTimePattern(locale, "j").contains('a')) "h a" else "HH:mm", locale)).let(::digits)
    fun hours(h: Int) = hour(h) + "–" + hour((h + 1) % 24)

    fun month(d: LocalDate): String = if (persian) months[cal.system.of(d).month - 1] else d.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
    fun monthShort(d: LocalDate): String = if (persian) month(d) else d.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale)
    fun year(d: LocalDate): String = number(cal.system.of(d).year)
    fun dayNumber(d: LocalDate): String = number(cal.system.of(d).day)
    fun weekday(d: DayOfWeek, style: TextStyle = TextStyle.FULL): String = d.getDisplayName(style, locale)
    fun day(d: LocalDate): String = if (persian) dayNumber(d) + " " + month(d) else digits(d.format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd"), locale)))
    fun dayLong(d: LocalDate): String = weekday(d.dayOfWeek) + (if (locale.language == "fa") "، " else ", ") + day(d)
    fun full(d: LocalDate): String = if (persian) day(d) + " " + year(d) else digits(d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)))
    private fun digits(s: String) = if (locale.language != "fa") s else buildString { for (c in s) append(if (c in '0'..'9') '۰' + (c - '0') else c) }

    fun title(p: Period, today: LocalDate): String = when (p.kind) {
        PeriodKind.TODAY -> if (p.from == today) res.getString(R.string.la_p_today) else dayLong(p.from)
        PeriodKind.MONTH -> month(p.from) + " " + year(p.from)
        PeriodKind.YEAR -> year(p.from)
        PeriodKind.ALL -> res.getString(R.string.la_p_all)
        else -> day(p.from) + " – " + day(p.to)
    }
    fun bar(b: Bar): String = when { b.hour >= 0 -> hours(b.hour); b.from == b.to -> dayLong(b.from); cal.system.of(b.from).let { x -> val y = cal.system.of(b.to); x.year == y.year && x.month == y.month } -> month(b.from) + " " + year(b.from); else -> year(b.from) }
    fun axis(p: Period, b: Bar): String = when { b.hour >= 0 -> if (b.hour % 6 == 0) hour(b.hour) else ""; b.from == b.to && p.days <= 7 -> weekday(b.from.dayOfWeek, if (locale.language == "fa") TextStyle.NARROW else TextStyle.SHORT); b.from == b.to -> cal.system.of(b.from).day.let { if (it == 1 || it % 5 == 0 && it < 30) number(it) else "" }
        p.days > 800 -> year(b.from); else -> monthShort(b.from).take(if (persian && locale.language != "fa") 3 else 4) }
    fun versus(p: Period, today: LocalDate): String = res.getString(if (today !in p) R.string.la_vs_before else when (p.kind) { PeriodKind.TODAY -> R.string.la_vs_day; PeriodKind.WEEK -> R.string.la_vs_week; PeriodKind.MONTH -> R.string.la_vs_month; PeriodKind.YEAR -> R.string.la_vs_year; else -> R.string.la_vs_before })
    fun comparison(c: Comparison?, p: Period, today: LocalDate): String? { c ?: return null; val v = versus(p, today); val pc = c.percent ?: return if (c.delta == 0L) null else res.getString(R.string.la_none_before, v)
        return if (pc > 0) res.getString(R.string.la_more_than, pc, v) else if (pc < 0) res.getString(R.string.la_less_than, -pc, v) else res.getString(R.string.la_same_as, v) }

    /** The report in words: only sentences whose numbers exist. */
    fun sentences(r: Report, today: LocalDate): String = buildList {
        add(res.getString(R.string.la_r_total, duration(r.totalMs)))
        r.comparison?.percent?.takeIf { it != 0 }?.let { add(res.getString(if (it > 0) R.string.la_r_more else R.string.la_r_less, kotlin.math.abs(it), versus(r.period, today))) }
        r.topArtists.firstOrNull()?.let { add(res.getString(R.string.la_r_artist, "\u2068" + it.name + "\u2069")) }
        if (r.period.days > 1 && r.bars.count { it.ms > 0 } > 1) r.bestDay?.let { val d = LocalDate.ofEpochDay(it.localDay.toLong()); add(res.getString(R.string.la_r_day, if (r.period.days <= 7) weekday(d.dayOfWeek) else day(d))) }
    }.joinToString(" ")

    fun quality(key: String): String = res.getString(when (key) { "STANDARD" -> R.string.aq_standard; "HIGH" -> R.string.aq_high; "LOSSLESS" -> R.string.aq_lossless; "HI_RES" -> R.string.aq_hires; "UNCOMPRESSED" -> R.string.aq_uncompressed; else -> R.string.aq_unknown })
    fun route(key: String): String = res.getString(when (key) { "SPEAKER" -> R.string.aq_r_speaker; "WIRED" -> R.string.aq_r_wired; "USB" -> R.string.aq_r_usb; "BLUETOOTH" -> R.string.aq_r_bluetooth; "HDMI" -> R.string.aq_r_hdmi; "OTHER" -> R.string.aq_r_other; else -> R.string.aq_r_unknown })
    fun milestone(m: Milestone): String = if (m.hours > 0) res.getString(R.string.la_ms_hours, String.format(locale, "%,d", m.hours)) else res.getString(R.string.la_ms_days, m.days)

    companion object {
        /** Automatic follows the language: Persian means the Solar Hijri calendar with weeks from Saturday. */
        fun calendars(p: ListeningPrefs, locale: Locale): Calendars { val fa = locale.language == "fa"
            val system = when (p.calendar) { CalendarChoice.GREGORIAN -> CalendarSystem.GREGORIAN; CalendarChoice.PERSIAN -> CalendarSystem.PERSIAN; CalendarChoice.AUTO -> if (fa) CalendarSystem.PERSIAN else CalendarSystem.GREGORIAN }
            return Calendars(system, when (p.weekStart) { WeekStart.SATURDAY -> DayOfWeek.SATURDAY; WeekStart.SUNDAY -> DayOfWeek.SUNDAY; WeekStart.MONDAY -> DayOfWeek.MONDAY; WeekStart.AUTO -> if (fa || system == CalendarSystem.PERSIAN) DayOfWeek.SATURDAY else java.time.temporal.WeekFields.of(locale).firstDayOfWeek }) }
    }
}
