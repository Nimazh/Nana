package app.Nana.party

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PartySyncMathTest {
    private val item = PartyItem("i1", 1, "T", "A", 200_000, "audio/mpeg")
    private fun st(rev: Long, playing: Boolean, pos: Long, at: Long, epoch: String = "e") = RoomState(epoch, rev, item, playing, pos, at)

    @Test fun clockOffsetFromSymmetricSamples() {
        val c = ClockEstimator()
        // host = guest + 5000; one-way delay 10 ms
        for (i in 0 until 5) { val t0 = 1_000L + i * 100; c.add(t0, t0 + 10 + 5_000, t0 + 20) }
        assertEquals(5_000.0, c.offsetMs!!, 0.5)
        assertEquals(6_000L, c.hostNow(1_000))
        assertEquals(1_000L, c.localAt(6_000))
    }

    @Test fun highRttOutliersAreIgnored() {
        val c = ClockEstimator()
        repeat(4) { i -> val t0 = 100L * i; c.add(t0, t0 + 5 + 5_000, t0 + 10) }
        // A sample delayed 400 ms in one direction would skew the offset by ~200 ms.
        c.add(1_000, 1_000 + 5 + 5_000, 1_410)
        assertEquals(5_000.0, c.offsetMs!!, 1.0)
    }

    @Test fun noEstimateUntilThreeSamplesAndNegativeRttRejected() {
        val c = ClockEstimator()
        assertNull(c.add(10, 20, 5))
        c.add(0, 5_000, 10); c.add(100, 5_100, 110)
        assertNull(c.offsetMs)
        c.add(200, 5_200, 210)
        assertNotNull(c.offsetMs)
    }

    @Test fun timelinePositionPlayingScheduledAndPaused() {
        val playing = st(1, true, 10_000, at = 50_000)
        assertEquals(10_000, PartyTimeline.positionAt(playing, 40_000)) // scheduled start: nobody moves before it
        assertEquals(12_500, PartyTimeline.positionAt(playing, 52_500))
        assertEquals(200_000, PartyTimeline.positionAt(playing, 10_000_000)) // clamped to duration
        val paused = st(2, false, 33_000, at = 50_000)
        assertEquals(33_000, PartyTimeline.positionAt(paused, 99_000))
    }

    @Test fun staleDuplicateAndNewEpochOrdering() {
        val applied = st(5, true, 0, 0)
        assertFalse("duplicate", PartyTimeline.isNewer(st(5, false, 9, 9), applied))
        assertFalse("stale", PartyTimeline.isNewer(st(4, false, 9, 9), applied))
        assertTrue(PartyTimeline.isNewer(st(6, false, 9, 9), applied))
        assertTrue("a new room epoch restarts revisions", PartyTimeline.isNewer(st(1, false, 0, 0, epoch = "f"), applied))
        assertTrue(PartyTimeline.isNewer(applied, null))
    }

    @Test fun driftPolicyBands() {
        assertEquals(DriftPolicy.Hold, DriftPolicy.decide(0))
        assertEquals(DriftPolicy.Hold, DriftPolicy.decide(-40))
        val ahead = DriftPolicy.decide(120) as DriftPolicy.Speed
        assertTrue("ahead slows down", ahead.speed < 1f && ahead.speed >= 0.97f)
        val behind = DriftPolicy.decide(-120) as DriftPolicy.Speed
        assertTrue("behind speeds up", behind.speed > 1f && behind.speed <= 1.03f)
        assertEquals(0.97f, (DriftPolicy.decide(299) as DriftPolicy.Speed).speed, 0.0001f)
        assertEquals(DriftPolicy.Realign, DriftPolicy.decide(301))
        assertEquals(DriftPolicy.Realign, DriftPolicy.decide(-5_000))
    }

    @Test fun roomStateJsonRoundTrip() {
        val s = st(9, true, 1234, 98765)
        assertEquals(s, RoomState.from(s.toJson()))
        assertEquals(s.copy(item = null), RoomState.from(s.copy(item = null).toJson()))
    }

    @Test fun verificationCodeBindsCertificateAndNonce() {
        val fp = PartyProtocol.sha256("cert".toByteArray()); val other = PartyProtocol.sha256("mitm".toByteArray())
        val nonce = ByteArray(16) { it.toByte() }
        val code = PartyProtocol.verificationCode(fp, nonce)
        assertTrue(code.matches(Regex("\\d{3} \\d{3}")))
        assertEquals(code, PartyProtocol.verificationCode(fp, nonce.copyOf()))
        assertNotEquals("a different host certificate shows a different code", code, PartyProtocol.verificationCode(other, nonce))
    }

    @Test fun lineReaderIsBounded() {
        val big = ByteArray(PartyProtocol.MAX_LINE + 10) { 'a'.code.toByte() }
        try { PartyProtocol.readLine(big.inputStream()); fail() } catch (_: java.io.IOException) {}
        assertEquals("x", PartyProtocol.readLine("x\nrest".byteInputStream()))
        assertNull(PartyProtocol.readLine(ByteArray(0).inputStream()))
    }

    @Test fun partyIdsAndUris() {
        assertTrue(PartyIds.isParty(PartyIds.mediaId(item)))
        assertFalse(PartyIds.isParty("ms:12")); assertFalse(PartyIds.isParty(null))
        val u = PartyIds.uri(item)
        assertEquals("nanaparty", u.scheme); assertEquals("i1", u.pathSegments.single()); assertEquals("1", u.getQueryParameter("g"))
    }

    @Test fun addressParsingAcceptsPersianDigits() {
        assertEquals("192.168.43.1" to 40123, app.Nana.ui.screens.parsePartyAddress(" 192.168.43.1:40123 "))
        assertEquals("192.168.43.1" to 40123, app.Nana.ui.screens.parsePartyAddress("۱۹۲.۱۶۸.۴۳.۱:۴۰۱۲۳"))
        assertNull(app.Nana.ui.screens.parsePartyAddress("192.168.1.300:80"))
        assertNull(app.Nana.ui.screens.parsePartyAddress("example.com:80"))
        assertNull(app.Nana.ui.screens.parsePartyAddress("10.0.0.1:70000"))
    }
}
