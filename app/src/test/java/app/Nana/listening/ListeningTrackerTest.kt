package app.Nana.listening

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The tracker with clocks that the test moves. Rows are kept like the database keeps them: by id. */
class ListeningTrackerTest {
    private var up = 5_000_000L; private var wall = 0L; private var zone = ZoneId.of("Asia/Tehran"); private var n = 0
    private val rows = LinkedHashMap<String, IntervalEntity>(); private var writes = 0
    private val t = ListeningTracker({ up }, { wall }, { zone }, { "id${n++}" }) { rows[it.id] = it; writes++ }
    private val total get() = rows.values.sumOf { it.listenedMs }
    private fun at(text: String) { wall = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli() }
    private fun pass(ms: Long, step: Long = 20_000) { var left = ms; while (left > 0) { val d = minOf(step, left); up += d; wall += d; left -= d; t.checkpoint() } }
    private fun idle(ms: Long) { up += ms; wall += ms }
    private fun play(id: String = "a", dur: Long = 200_000, speed: Float = 1f) { t.onItem(ListenTarget(id, dur)); t.update(true, speed, "SPEAKER") }
    private val min = 60_000L

    @Test fun tenMinutesAreTenMinutes() { at("2026-12-20T10:05:00"); play(); pass(10 * min); t.close(); assertEquals(10 * min, total) }
    @Test fun pauseIsNotListening() { at("2026-12-20T10:05:00"); play(); pass(5 * min); t.update(false, 1f, "SPEAKER"); idle(5 * min); t.update(false, 1f, "SPEAKER"); t.close(); assertEquals(5 * min, total) }
    @Test fun speedDoesNotChangeListeningTime() { at("2026-12-20T10:05:00"); play(speed = 2f); pass(10 * min); t.update(true, 0.5f, "SPEAKER"); pass(3 * min); t.close(); assertEquals(13 * min, total); assertEquals(setOf(2f, 0.5f), rows.values.map { it.speed }.toSet()) }
    @Test fun gaplessSongsNeitherLoseNorDoubleTime() { at("2026-12-20T10:05:00"); play("a"); for (id in listOf("b", "a", "a", "c")) { pass(61_234); t.onItem(ListenTarget(id, 200_000)); t.update(true, 1f, "SPEAKER") }; pass(1_000); t.close(); assertEquals(4 * 61_234L + 1_000, total); assertEquals("a repeated and a duplicate song are playings of their own", 3, rows.values.filter { it.trackId == "a" }.map { it.playId }.toSet().size); assertEquals(1, rows.values.map { it.sessionId }.toSet().size) }
    @Test fun midnightIsCutExactly() { at("2026-12-20T23:50:30"); play(); pass(20 * min, step = 17_000); t.close(); assertEquals(20 * min, total); val by = rows.values.groupBy { it.localDay }.mapValues { e -> e.value.sumOf { it.listenedMs } }; assertEquals(9 * min + 30_000, by[LocalDate.parse("2026-12-20").toEpochDay().toInt()]); assertEquals(10 * min + 30_000, by[LocalDate.parse("2026-12-21").toEpochDay().toInt()]); assertEquals("one session across midnight", 1, rows.values.map { it.sessionId }.toSet().size) }
    @Test fun aLateCheckpointStillCutsEveryHour() { at("2026-12-20T21:30:00"); play(); idle(3 * 60 * min); t.close(); assertEquals(3 * 60 * min, total); assertEquals(listOf(21, 22, 23, 0), rows.values.map { it.localHour }); assertEquals(listOf(30 * min, 60 * min, 60 * min, 30 * min), rows.values.map { it.listenedMs }) }
    @Test fun checkpointsRewriteTheSameRow() { at("2026-12-20T10:00:00"); play(); pass(5 * min, 15_000); val w = writes; repeat(50) { t.checkpoint() }; assertEquals(1, rows.size); assertEquals(5 * min, total); assertTrue(w >= 20); t.close(); t.close(); assertEquals(5 * min, total) }
    @Test fun aCrashLosesAtMostOneCheckpointAndNeverAddsDowntime() { at("2026-12-20T10:00:00"); play(); pass(5 * min); idle(13_000); /* killed here */
        val again = ListeningTracker({ up }, { wall }, { zone }, { "id${n++}" }) { rows[it.id] = it }; idle(2 * min); again.resume(rows.values.last().let { LastInterval(it.sessionId, it.endAt) }); assertEquals(5 * min, total)
        again.onItem(ListenTarget("a", 200_000)); again.update(true, 1f, "SPEAKER"); idle(min); again.close(); assertEquals(6 * min, total); assertEquals("same session after a short interruption", 1, rows.values.map { it.sessionId }.toSet().size) }
    @Test fun fiveQuietMinutesStartANewSession() { at("2026-12-20T10:00:00"); play(); pass(min); t.update(false, 1f, ""); idle(4 * min + 59_000); t.update(true, 1f, ""); pass(min); t.update(false, 1f, ""); idle(5 * min); t.update(true, 1f, ""); pass(min); t.close(); assertEquals(2, rows.values.map { it.sessionId }.toSet().size) }
    @Test fun playsQualifyOncePerPlaying() {
        at("2026-12-20T10:00:00"); play("long"); pass(29_000, 1_000); t.close(); assertEquals(0, rows.values.sumOf { it.qualified }); t.update(true, 1f, "SPEAKER"); pass(2_000, 1_000); assertEquals("30 s, over two stretches", 1, rows.values.sumOf { it.qualified }); pass(3 * min); assertEquals(1, rows.values.sumOf { it.qualified })
        play("short", dur = 20_000); pass(9_000, 1_000); assertEquals(1, rows.values.sumOf { it.qualified }); pass(1_000, 1_000); assertEquals("half of a short song", 2, rows.values.sumOf { it.qualified }); t.onItem(ListenTarget("short", 20_000)); t.update(true, 1f, "SPEAKER"); pass(10_000); assertEquals("a repeat counts again", 3, rows.values.sumOf { it.qualified })
    }
    @Test fun playingAgainAfterTheEndIsANewPlaying() { at("2026-12-20T10:00:00"); play("a", 40_000); pass(40_000); t.onEnded(); t.update(false, 1f, "SPEAKER"); t.update(true, 1f, "SPEAKER"); pass(40_000); t.close(); assertEquals(2, rows.values.sumOf { it.qualified }); assertEquals(80_000L, total) }
    @Test fun settingTheClockMovesTimeButMakesNone() { at("2026-12-20T10:00:00"); play(); pass(2 * min); wall += 3 * 3_600_000; pass(2 * min); wall -= 9 * 3_600_000; pass(2 * min); t.close(); assertEquals(6 * min, total); assertEquals(listOf(10, 13, 4), rows.values.map { it.localHour }.distinct()) }
    @Test fun travellingChangesTheLocalDayFromThenOn() { at("2026-12-20T23:00:00"); play(); pass(10 * min); zone = ZoneId.of("Asia/Tokyo"); pass(10 * min); t.close(); assertEquals(20 * min, total); assertEquals(setOf("Asia/Tehran", "Asia/Tokyo"), rows.values.map { it.zone }.toSet()); assertEquals(LocalDate.parse("2026-12-21").toEpochDay().toInt(), rows.values.last().localDay); assertEquals(4, rows.values.last().localHour) }
    @Test fun daylightSavingKeepsTheTrueLength() { zone = ZoneId.of("Europe/Berlin"); at("2026-03-29T01:30:00"); play(); pass(2 * 60 * min); t.close(); assertEquals(2 * 60 * min, total); assertEquals("02:00 doesn't exist that night", listOf(1, 3, 4), rows.values.map { it.localHour }); rows.clear(); at("2026-10-25T01:30:00"); play(); pass(3 * 60 * min); t.close(); assertEquals(3 * 60 * min, total); assertEquals("02:00 happens twice", listOf(1, 2, 2, 3), rows.values.map { it.localHour }) }
    @Test fun nothingWithoutASongAndNothingAfterDiscard() { at("2026-12-20T10:00:00"); t.onItem(null); t.update(true, 1f, ""); pass(min); assertTrue(rows.isEmpty()); play(); pass(40_000); rows.clear(); t.discard(); t.checkpoint(); t.close(); assertTrue("cleared history doesn't come back", rows.isEmpty()); t.update(true, 1f, "SPEAKER"); pass(10_000); assertEquals(10_000L, total) }
}
