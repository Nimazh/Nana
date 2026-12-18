package app.luma

import app.luma.data.LrcParser
import org.junit.Assert.*
import org.junit.Test

class LrcParserTest {
    @Test fun parsesTimestampsAndIgnoresTags() {
        val l = LrcParser.parse("[ti:Song]\n[ar:Someone]\n[00:04.00]First\n[00:10.5]Second\n[01:02.123]Third")!!
        assertTrue(l.synced)
        assertEquals(listOf(4_000L, 10_500L, 62_123L), l.lines.map { it.timeMs })
        assertEquals(listOf("First", "Second", "Third"), l.lines.map { it.text })
    }

    @Test fun repeatedStampsAreExpandedAndSorted() {
        val l = LrcParser.parse("[00:30.00][00:05.00]Chorus\n[00:10.00]Verse")!!
        assertEquals(listOf("Chorus", "Verse", "Chorus"), l.lines.map { it.text })
    }

    @Test fun offsetShiftsLinesEarlier() {
        val l = LrcParser.parse("[offset:+500]\n[00:02.00]Line")!!
        assertEquals(1_500L, l.lines.single().timeMs)
    }

    @Test fun plainTextIsNotMarkedSynced() {
        val l = LrcParser.parse("شب‌های بی‌پایان\nsecond line")!!
        assertFalse(l.synced)
        assertEquals(2, l.lines.size)
        assertNull(l.lines.first().timeMs)
    }

    @Test fun emptyInputHasNoLyrics() {
        assertNull(LrcParser.parse(""))
        assertNull(LrcParser.parse("[ti:Only tags]\n[ar:x]"))
    }

    @Test fun currentIndexFollowsPosition() {
        val lines = LrcParser.parse("[00:01.00]a\n[00:05.00]b\n[00:09.00]c")!!.lines
        assertEquals(-1, LrcParser.currentIndex(lines, 500))
        assertEquals(0, LrcParser.currentIndex(lines, 1_000))
        assertEquals(1, LrcParser.currentIndex(lines, 8_999))
        assertEquals(2, LrcParser.currentIndex(lines, 60_000))
    }
}
