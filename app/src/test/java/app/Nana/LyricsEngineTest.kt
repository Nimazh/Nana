package app.Nana

import app.Nana.data.LrcParser
import app.Nana.data.LyricLine
import app.Nana.data.LyricTimeline
import app.Nana.playback.PlaybackAnchor
import app.Nana.ui.lyrics.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class LyricsEngineTest {
    private fun lines(vararg t: Long) = t.map { LyricLine(it, "line $it") }

    @Test fun theClockRunsWithSpeedAndStopsWhenPaused() {
        val a = PlaybackAnchor(10_000, 1_000, 1.5f, true)
        assertEquals(10_000, a.at(1_000)); assertEquals(13_000, a.at(3_000)); assertEquals("never backwards", 10_000, a.at(500)); assertEquals(10_000, a.copy(advancing = false).at(9_000))
        // Hours into a book: still exact to the millisecond.
        assertEquals(36_000_000L + 7_200_000L, PlaybackAnchor(36_000_000, 0, 1f, true).at(7_200_000))
    }

    @Test fun searchByHalvesAgreesWithScanning() {
        val r = java.util.Random(3); val l = lines(*LongArray(400) { r.nextInt(200_000).toLong() }.sortedArray()); val t = LyricTimeline(l)
        for (ms in 0L..200_500L step 137) { assertEquals(l.indexOfLast { it.timeMs!! <= ms }, t.indexAt(ms)); assertEquals(l.firstOrNull { it.timeMs!! > ms }?.timeMs ?: -1L, t.nextAfter(ms)) }
        val pair = LyricTimeline(lines(1_000, 5_000, 5_000, 9_000)); assertEquals(2, pair.indexAt(6_000)); assertEquals("a line and its translation", 1, pair.groupStart(2)); assertEquals(4_000, pair.gapAfter(2)); assertEquals(-1, pair.indexAt(0)); assertEquals(-1, pair.groupStart(-1))
    }

    /** Real time on this computer's clock: how late does each line light up? */
    @Test fun linesLightUpOnTime() = runBlocking {
        for (speed in listOf(1f, 1.5f, 0.75f)) {
            val t = LyricTimeline(lines(*LongArray(40) { 100L + it * 90L })); val late = ArrayList<Double>(); val t0 = System.nanoTime(); fun now() = (System.nanoTime() - t0) / 1_000_000
            val job = launch(Dispatchers.Default) { followLines(t, kotlinx.coroutines.flow.flowOf(PlaybackAnchor(0, 0, speed, true)), 0, ::now) { i -> if (i >= 0) synchronized(late) { late += (System.nanoTime() - t0) / 1e6 - t.timeOf(i) / speed } } }
            withTimeout(12_000) { job.join() }
            println("LYRICS timing at ${speed}x: ${late.size} lines, mean ${"%.1f".format(late.average())} ms late, worst ${"%.1f".format(late.max())} ms"); assertEquals(40, late.size); assertTrue("${late.min()}", late.min() > -1.5); assertTrue("${late.max()}", late.max() < 50)
        }
    }

    @Test fun everyChangeOfPlaybackStartsAgainFromTheTruth() = runBlocking {
        val t = LyricTimeline(lines(0, 1_000, 2_000, 60_000)); val clock = MutableStateFlow(PlaybackAnchor(500, 0, 1f, false)); val seen = java.util.Collections.synchronizedList(ArrayList<Int>()); var now = 0L
        val job = launch { followLines(t, clock, 200, { now }) { seen += it } }
        suspend fun set(a: PlaybackAnchor) { clock.value = a; delay(20) }
        delay(20); assertEquals(0, seen.last()); set(PlaybackAnchor(1_100, 0, 1f, false)); assertEquals("a positive offset shows lines later", 0, seen.last()); set(PlaybackAnchor(1_201, 0, 1f, false)); assertEquals(1, seen.last())
        set(PlaybackAnchor(60_200, 0, 1f, false)); assertEquals(3, seen.last()); set(PlaybackAnchor(0, 0, 1f, false)); assertEquals("back at the start nothing is sung yet", -1, seen.last())
        now = 5_000; set(PlaybackAnchor(2_300, 5_000, 1f, true)); assertEquals(2, seen.last()); job.cancel()
    }

    /** The same glide at 60, 90, 120 and 144 Hz. */
    @Test fun theScrollSpringIsTheSameAtEveryRefreshRate() {
        fun at(hz: Int, seconds: Float): Float { val s = SpringStep(); var x = -180f; var v = 0f; val n = Math.round(hz * seconds); repeat(n) { s.step(x, v, seconds / n, LyricsSpec.DAMPING, LyricsSpec.STIFFNESS); x = s.x; v = s.v }; return x }
        for (t in listOf(0.05f, 0.1f, 0.2f, 0.35f)) { val r = listOf(60, 90, 120, 144).map { at(it, t) }; assertTrue("$t s: $r", r.max() - r.min() < 0.05f) }
        val s = SpringStep(); var x = -180f; var v = 0f; var peak = 0f; var ms = 0; while (Math.abs(x) > 1f || Math.abs(v) > 20f) { s.step(x, v, 1 / 120f, LyricsSpec.DAMPING, LyricsSpec.STIFFNESS); x = s.x; v = s.v; peak = maxOf(peak, x); ms += 8 }
        println("LYRICS glide of 60 dp: calm after $ms ms, passes the line by ${"%.2f".format(peak)} px"); assertTrue("$ms", ms in 250..450); assertTrue(peak < 2f)
        val c = SpringStep(); c.step(-10f, 0f, 0.1f, 1f, 300f); assertTrue(c.x in -10f..0f)
    }

    @Test fun fastSongsGetAQuickerGlideAndLinesOnlySpread() {
        assertEquals(300f, LyricsSpec.stiffness(3_000), 0f); assertTrue(LyricsSpec.stiffness(200) > 1_400f); assertTrue(LyricsSpec.highlightMs(200) <= 100); assertEquals(220, LyricsSpec.highlightMs(5_000))
        for (n in 0..8) { assertTrue(LyricsSpec.trail(900f, n + 1) >= LyricsSpec.trail(900f, n)); assertTrue(LyricsSpec.trail(-900f, -n - 1) <= LyricsSpec.trail(-900f, -n)) }; assertEquals(0f, LyricsSpec.trail(900f, -3), 0f); assertEquals(0f, LyricsSpec.trail(0f, 4), 0f)
    }

    @Test fun directionComesFromTheLetters() {
        assertEquals(true, LyricsDirection.of("شب‌های بی‌پایان")); assertEquals(false, LyricsDirection.of("Low tide, 12 letters")); assertEquals("mixed: the larger part decides", true, LyricsDirection.of("OK بیا بریم خونه")); assertEquals(false, LyricsDirection.of("Say salam سلام my friend"))
        assertNull(LyricsDirection.of("۱۲۳ … ♪")); assertArrayEquals(booleanArrayOf(true, true, true, false), LyricsDirection.ofAll(listOf("سلام", "♪", "خداحافظ", "bye")))
    }

    @Test fun wordStampsAreReadAndNeverInvented() {
        val l = LrcParser.parse("[00:10.00] <00:10.00>شب <00:10.60>آرام <00:11.20>است\n[00:14.00]Plain line\n[00:20.00][00:30.00]<00:20.00>Twice <00:20.50>sung\n[offset:0]")!!.lines
        assertEquals("شب آرام است", l[0].text); assertEquals(listOf(10_000L, 10_600L, 11_200L), l[0].words.map { it.timeMs }); assertEquals(listOf("شب ", "آرام ", "است"), l[0].words.map { l[0].text.substring(it.start, it.end) })
        assertEquals("Plain line", l[1].text); assertTrue(l[1].words.isEmpty()); assertEquals("Twice sung", l[2].text); assertTrue("stamps of the first time don't fit the second", l[2].words.isEmpty() && l[3].words.isEmpty())
    }

    @Test fun theSeekBarOnlyRedrawsWhenItMoves() {
        assertEquals("a 4 minute song on a 1026 px bar", 116L, app.Nana.ui.screens.seekStepMs(240_000, 1_026, 1f)); assertTrue("a 10 second clip needs every frame", app.Nana.ui.screens.seekStepMs(10_000, 1_026, 1f) < 12); assertEquals(250L, app.Nana.ui.screens.seekStepMs(0, 0, 1f))
    }

    @Test fun glassStepsDownSlowlyAndUpSlower() {
        val q = app.Nana.ui.glass.GlassQuality; q.reset(); q.report(40, 10); assertEquals("one bad motion proves nothing", 0, q.level); q.report(40, 0); q.report(40, 10); assertEquals(0, q.level); q.report(40, 10); assertEquals(1, q.level)
        repeat(11) { q.report(60, 0) }; assertEquals(1, q.level); q.report(60, 0); assertEquals(0, q.level); repeat(20) { q.report(60, 30) }; assertEquals("contrast and shape stay: two steps at most", 2, q.level); q.report(5, 5); q.reset()
    }

    @Test fun percentilesOfFrameTimes() {
        val h = app.Nana.perf.FrameHistogram(); for (i in 1..100) h.add(i / 10f, i > 98); assertEquals(5f, h.percentile(50f), 0.3f); assertEquals(9.9f, h.percentile(99f), 0.3f); assertEquals(2, h.late); assertEquals(100, h.frames); h.clear(); assertEquals(0f, h.percentile(50f), 0f)
    }
}
