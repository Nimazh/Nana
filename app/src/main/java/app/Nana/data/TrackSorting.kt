package app.Nana.data

import java.text.CollationKey
import java.text.Collator
import java.util.Locale

/**
 * Sort orders for the Tracks tab. [defaultAscending] is the natural first direction (A→Z, newest first, most played
 * first). [alphabetical] sorts get a letter index in the fast scroller; the others get a plain thumb.
 */
enum class TrackSort(val defaultAscending: Boolean, val alphabetical: Boolean) {
    TITLE(true, true), ARTIST(true, true), ALBUM(true, true),
    DATE_ADDED(false, false), DATE_MODIFIED(false, false), DURATION(true, false), YEAR(false, false),
    TRACK_NUMBER(true, false), MOST_PLAYED(false, false), RECENTLY_PLAYED(false, false), FILE_NAME(true, true),
    SAMPLE_RATE(false, false), BIT_DEPTH(false, false), BITRATE(false, false), FILE_SIZE(false, false);
    /** Needs what [app.Nana.audio.AudioProbe] read from the files. */
    val technical: Boolean get() = this >= SAMPLE_RATE
}

/**
 * Locale-aware title ordering for mixed Persian and English libraries.
 * Latin text is compared with java.text.Collator (case- and accent-insensitive). Persian letters are mapped to the
 * Persian alphabet order first, because collator tailorings for Arabic script differ between Android versions and
 * the JVM; the mapped characters sort after Latin everywhere. Arabic letter variants (ي ك ة أ), diacritics and ZWNJ
 * are folded, Persian/Arabic digits read as digits, and a leading "The " is ignored.
 */
object TitleCollation {
    private const val PERSIAN = "ابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی"
    private val collator: Collator = Collator.getInstance(Locale.ENGLISH).apply { strength = Collator.SECONDARY }

    fun normalize(raw: String): String {
        var s = raw.trim()
        if (s.length > 4 && s.regionMatches(0, "the ", 0, 4, ignoreCase = true) && s.substring(4).isNotBlank()) s = s.substring(4).trimStart()
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when (ch) {
                '\u200C', '\u200D', '\u0640' -> {}                                   // ZWNJ, ZWJ, tatweel
                in '\u064B'..'\u065F', '\u0670' -> {}                                  // harakat
                '\u064A', '\u0649', '\u0626' -> sb.append('ی')                       // ي ى ئ → ی
                '\u0643' -> sb.append('ک'); '\u0629' -> sb.append('ه')               // ك → ک, ة → ه
                '\u0622', '\u0623', '\u0625' -> sb.append('ا')                       // آ أ إ → ا
                '\u0624' -> sb.append('و')
                in '\u06F0'..'\u06F9' -> sb.append('0' + (ch - '\u06F0'))            // Persian digits
                in '\u0660'..'\u0669' -> sb.append('0' + (ch - '\u0660'))            // Arabic-Indic digits
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun mapped(s: String): String {
        val n = normalize(s)
        val sb = StringBuilder(n.length)
        for (ch in n) { val i = PERSIAN.indexOf(ch); sb.append(if (i >= 0) (0xE000 + i).toChar() else ch) }
        return sb.toString()
    }

    fun key(s: String): CollationKey = synchronized(collator) { collator.getCollationKey(mapped(s)) }
    fun compare(a: String, b: String): Int = key(a).compareTo(key(b))

    /** Letter shown in the fast scroller: A–Z, a Persian letter, or # for digits and symbols. */
    fun section(s: String): String {
        val c = normalize(s).firstOrNull() ?: return "#"
        return when {
            c in 'a'..'z' || c in 'A'..'Z' -> c.uppercaseChar().toString()
            c.isLetter() && Character.UnicodeBlock.of(c) == Character.UnicodeBlock.LATIN_1_SUPPLEMENT -> c.uppercaseChar().toString()
            PERSIAN.indexOf(c) >= 0 -> c.toString()
            else -> "#"
        }
    }
}

data class SortSection(val label: String, val index: Int)
data class SortedTracks(val tracks: List<Track>, val sections: List<SortSection>, val sort: TrackSort, val ascending: Boolean) {
    val totalDurationMs: Long = tracks.sumOf { it.durationMs }
}

/**
 * Sorts [tracks] by [sort]. Pure and allocation-light (one collation key per track); call it off the main thread.
 * Ties fall back to title then id, so the order is stable and deterministic.
 */
fun sortTracksBy(tracks: List<Track>, sort: TrackSort, ascending: Boolean, stats: Map<String, PlayStat> = emptyMap(), audio: Map<String, app.Nana.audio.AudioInfo> = emptyMap()): SortedTracks {
    app.Nana.perf.PerfTrace.sortRan()
    class Row(val t: Track, val title: CollationKey, val text: CollationKey?)
    val rows = tracks.map { t ->
        val text = when (sort) {
            TrackSort.ARTIST -> TitleCollation.key(t.artist)
            TrackSort.ALBUM -> TitleCollation.key(t.album)
            TrackSort.FILE_NAME -> TitleCollation.key(t.fileName ?: t.title)
            else -> null
        }
        Row(t, TitleCollation.key(t.title), text)
    }
    val byTitle = Comparator<Row> { a, b -> a.title.compareTo(b.title) }.thenBy { it.t.id }
    fun num(sel: (Row) -> Long): Comparator<Row> = compareBy(sel)
    val primary: Comparator<Row> = when (sort) {
        TrackSort.TITLE -> Comparator { a, b -> a.title.compareTo(b.title) }
        TrackSort.ARTIST -> Comparator<Row> { a, b -> a.text!!.compareTo(b.text!!) }
            .thenBy { TitleCollation.normalize(it.t.album).lowercase() }.thenBy { it.t.trackNumber }
        TrackSort.ALBUM -> Comparator<Row> { a, b -> a.text!!.compareTo(b.text!!) }.thenBy { it.t.trackNumber }
        TrackSort.FILE_NAME -> Comparator { a, b -> a.text!!.compareTo(b.text!!) }
        TrackSort.DATE_ADDED -> num { it.t.dateAdded }
        TrackSort.DATE_MODIFIED -> num { it.t.dateModified }
        TrackSort.DURATION -> num { it.t.durationMs }
        TrackSort.YEAR -> num { it.t.year.toLong() }
        TrackSort.TRACK_NUMBER -> Comparator<Row> { a, b -> TitleCollation.compare(a.t.album, b.t.album) }.thenBy { it.t.trackNumber }
        TrackSort.MOST_PLAYED -> num { (stats[it.t.id]?.playCount ?: 0).toLong() }
        TrackSort.RECENTLY_PLAYED -> num { stats[it.t.id]?.lastPlayedAt ?: 0L }
        TrackSort.SAMPLE_RATE -> num { audio[it.t.id]?.sampleRate?.toLong() ?: 0L }
        TrackSort.BIT_DEPTH -> num { audio[it.t.id]?.let { a -> a.bitDepth * 10_000_000L + a.sampleRate } ?: 0L }
        TrackSort.BITRATE -> num { audio[it.t.id]?.bitrate?.toLong() ?: 0L }
        TrackSort.FILE_SIZE -> num { audio[it.t.id]?.sizeBytes ?: 0L }
    }
    val ordered = rows.sortedWith((if (ascending) primary else primary.reversed()).then(byTitle)).map { it.t }
    val sections = if (!sort.alphabetical) emptyList() else buildList {
        var last: String? = null
        ordered.forEachIndexed { i, t ->
            val label = TitleCollation.section(when (sort) { TrackSort.ARTIST -> t.artist; TrackSort.ALBUM -> t.album; TrackSort.FILE_NAME -> t.fileName ?: t.title; else -> t.title })
            if (label != last) { add(SortSection(label, i)); last = label }
        }
    }
    return SortedTracks(ordered, sections, sort, ascending)
}
