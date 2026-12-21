package app.Nana

import app.Nana.data.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every Tracks sort order, both directions, Persian/English collation, the leading "The" and fast-scroll sections. */
class TrackSortingTest {
    private fun t(id: String, title: String, artist: String = "A", album: String = "Al", added: Long = 0, mod: Long = 0, dur: Long = 0,
                  year: Int = 0, no: Int = 0, file: String? = null) =
        Track(id, "", title, artist, album, "k:$album", dur, TrackSource.DEVICE, added, null, fileName = file, year = year, trackNumber = no, dateModified = mod)

    private fun titles(s: SortedTracks) = s.tracks.map { it.title }

    @Test fun titleCollationPersianAndEnglish() {
        val input = listOf("یاس", "The Zebra", "گل", "banana", "آرام", "كتاب", "apple", "پرواز", "Écoute", "ماه", "باران", "شب", "123", "ژاله", "Zebra crossing")
            .mapIndexed { i, s -> t("$i", s) }
        val out = titles(sortTracksBy(input, TrackSort.TITLE, true))
        assertEquals(listOf("123", "apple", "banana", "Écoute", "The Zebra", "Zebra crossing",
            "آرام", "باران", "پرواز", "ژاله", "شب", "كتاب", "گل", "ماه", "یاس"), out)
        assertEquals(out.reversed(), titles(sortTracksBy(input, TrackSort.TITLE, false)))
    }

    @Test fun leadingTheIsIgnoredButNotWhenItIsTheWholeTitle() {
        val out = titles(sortTracksBy(listOf(t("1", "The Beatles Song"), t("2", "Abbey"), t("3", "The"), t("4", "Cello")), TrackSort.TITLE, true))
        assertEquals(listOf("Abbey", "The Beatles Song", "Cello", "The"), out)
    }

    @Test fun artistThenAlbumThenTrackNumber() {
        val ts = listOf(t("1", "x", "Zed", "B", no = 1), t("2", "y", "amir", "B", no = 2), t("3", "z", "amir", "A", no = 3), t("4", "w", "amir", "B", no = 1), t("5", "v", "آرش", "C"))
        assertEquals(listOf("3", "4", "2", "1", "5"), sortTracksBy(ts, TrackSort.ARTIST, true).tracks.map { it.id })
    }

    @Test fun albumAndTrackNumber() {
        val ts = listOf(t("1", "a", album = "Night", no = 2), t("2", "b", album = "Day", no = 9), t("3", "c", album = "Night", no = 1), t("4", "d", album = "The Dawn", no = 1))
        assertEquals(listOf("4", "2", "3", "1"), sortTracksBy(ts, TrackSort.ALBUM, true).tracks.map { it.id })
        assertEquals(listOf("4", "2", "3", "1"), sortTracksBy(ts, TrackSort.TRACK_NUMBER, true).tracks.map { it.id })
    }

    @Test fun numericSorts() {
        val ts = listOf(t("1", "a", added = 30, mod = 5, dur = 200, year = 2001), t("2", "b", added = 10, mod = 50, dur = 100, year = 1999), t("3", "c", added = 20, mod = 1, dur = 300, year = 2020))
        assertEquals(listOf("1", "3", "2"), sortTracksBy(ts, TrackSort.DATE_ADDED, false).tracks.map { it.id })
        assertEquals(listOf("2", "3", "1"), sortTracksBy(ts, TrackSort.DATE_ADDED, true).tracks.map { it.id })
        assertEquals(listOf("2", "1", "3"), sortTracksBy(ts, TrackSort.DATE_MODIFIED, false).tracks.map { it.id })
        assertEquals(listOf("2", "1", "3"), sortTracksBy(ts, TrackSort.DURATION, true).tracks.map { it.id })
        assertEquals(listOf("3", "1", "2"), sortTracksBy(ts, TrackSort.YEAR, false).tracks.map { it.id })
    }

    @Test fun playStatSorts() {
        val ts = listOf(t("1", "a"), t("2", "b"), t("3", "c"))
        val stats = mapOf("1" to PlayStat(2, 500), "3" to PlayStat(9, 100))
        assertEquals(listOf("3", "1", "2"), sortTracksBy(ts, TrackSort.MOST_PLAYED, false, stats).tracks.map { it.id })
        assertEquals(listOf("1", "3", "2"), sortTracksBy(ts, TrackSort.RECENTLY_PLAYED, false, stats).tracks.map { it.id })
    }

    @Test fun fileName() {
        val ts = listOf(t("1", "z", file = "03 - b.mp3"), t("2", "y", file = "01 - c.flac"), t("3", "x", file = null))
        assertEquals(listOf("2", "1", "3"), sortTracksBy(ts, TrackSort.FILE_NAME, true).tracks.map { it.id })
    }

    @Test fun sectionsForAlphabeticalOnly() {
        val ts = listOf(t("1", "apple"), t("2", "Avocado"), t("3", "Banana"), t("4", "باران"), t("5", "پرواز"), t("6", "42"))
        val s = sortTracksBy(ts, TrackSort.TITLE, true)
        assertEquals(listOf("#", "A", "B", "ب", "پ"), s.sections.map { it.label })
        assertEquals(listOf(0, 1, 3, 4, 5), s.sections.map { it.index })
        assertTrue(sortTracksBy(ts, TrackSort.DURATION, true).sections.isEmpty())
    }

    @Test fun stableForEqualKeys() {
        val ts = (0 until 50).map { t("id$it", "Same") }
        assertEquals(ts.map { it.id }.sorted(), sortTracksBy(ts.shuffled(), TrackSort.TITLE, true).tracks.map { it.id })
    }
}
