package app.Nana.party

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * The app's real online host and guest against the real Worker (workerd), over real HTTP and WebSockets. Only the
 * phone-to-phone link is simulated here; [OnlineWebRtcTest] repeats the core with a real WebRTC engine.
 */
@RunWith(AndroidJUnit4::class)
class OnlinePartyTest {
    companion object { private val run = AtomicInteger() }
    private val timing = OnlineTiming(attemptMs = 4_000, retryMs = 4_000, blipMs = 200, restartWaitMs = 1_500, guestLostMs = 500, graceMs = 5_000, renewMs = 1_500, backoffMs = 200)
    private val net = FakeNet()
    private val n = run.incrementAndGet()
    private val mp3 = PartyTransportTest.fixture("tone_vbr.mp3")
    private val song = PartyItem("song1", 1, "Tone", "Nana", 12_000, "audio/mpeg")
    @Volatile private var shared: PartyItem? = song
    private val hostNet by lazy { PhoneNet("host$n") }
    private val hl = HostLog()
    private val host by lazy { OnlinePartyHost(hostNet.api, { net.factory }, { id, g -> shared?.takeIf { it.id == id && it.generation == g }?.let { PartyTransportTest.fileReader(mp3) } }, "نیما", hl, testClock, timing) }
    private val guests = ArrayList<OnlinePartyGuest>()

    @Before fun service() = LocalService.require()
    @After fun stop() { guests.forEach { it.close() }; host.stop(); hl.closed.poll(3, java.util.concurrent.TimeUnit.SECONDS) }

    private inner class Guest(uid: String, code: String, name: String = uid) {
        val phone = PhoneNet("$uid-$n"); val log = GuestLog()
        val party = OnlinePartyGuest(phone.api, { net.factory }, code, name, log, testClock, timing).also { guests += it; it.connect() }
        fun admit(): Guest { assertEquals("نیما", log.waiting.next()); eventually("request") { hl.requests.isNotEmpty() }; host.approve(hl.requests.last().guestId); return this }
        fun media() = log.welcome.next()
    }
    private fun open(): String { host.start(); hl.open.next(); return hl.codes.next() }
    private fun state(rev: Long, playing: Boolean = true) = RoomState("ep", rev, song, playing, 1_000 * rev, testClock())

    @Test fun codeApproveStateClockAndSong() {
        val code = open()
        val g = Guest("a", OnlineApi.normalizeCode(" " + OnlineApi.displayCode(code).lowercase() + " ")!!, "سارا").apply { assertEquals("نیما", log.waiting.next()) }
        eventually("request") { hl.requests.singleOrNull()?.name == "سارا" }
        assertNull("no code to compare online", hl.requests.single().code)
        assertTrue("nothing connects before approval", net.created.isEmpty())
        val s = state(3); host.broadcast(s)
        host.approve(hl.requests.single().guestId)
        val media = g.media()
        assertEquals("a late joiner gets the current state", s, g.log.states.next())
        assertArrayEquals(mp3.readBytes(), readAll(media.open("song1", 1, 0, -1)))
        eventually("clock") { g.log.samples.get() >= 6 }
        assertEquals("same machine, same clock", 0.0, g.party.clockEstimator.offsetMs!!, 25.0)
        eventually("connected") { hl.members.singleOrNull()?.connected == true && g.log.members.singleOrNull()?.name == "سارا" }
        assertTrue("relay credentials from the service reach WebRTC", net.created.all { l -> l.any { it.credential != null } })
        assertEquals(0, LocalService.turn().getJSONArray("strange").length())
        host.stop()
        assertEquals("ended", g.log.closed.next()); assertEquals("left", hl.closed.next())
        eventually("relay access revoked") { LocalService.revoked().size >= 2 }
    }

    @Test fun denyBadCodeAndNewCode() {
        val code = open()
        val d = Guest("d", code); d.log.waiting.next(); eventually("request") { hl.requests.isNotEmpty() }
        host.deny(hl.requests.single().guestId); assertEquals("denied", d.log.closed.next())
        assertEquals("invite_unavailable", Guest("e", "22222222").log.closed.next())
        host.newInvite(); val fresh = hl.codes.next(); assertNotEquals(code, fresh)
        assertEquals("invite_unavailable", Guest("f", code).log.closed.next())
        Guest("g", fresh).admit().media()
    }

    @Test fun removalCutsMusicAndBlocksReturn() {
        val code = open()
        val a = Guest("a", code).admit(); val am = a.media(); val b = Guest("b", code).admit(); val bm = b.media()
        eventually("both") { hl.members.count { it.connected } == 2 }
        host.remove(hl.members.first { it.name == "a" }.id)
        assertEquals("removed", a.log.closed.next())
        assertThrows(java.io.IOException::class.java) { am.open("song1", 1, 0, 100) }
        assertEquals(100, readAll(bm.open("song1", 1, 0, 100)).size)
        assertEquals("invite_unavailable", Guest("a", code).log.closed.next())
        assertEquals(1, hl.members.size)
    }

    @Test fun leavingFreesThePlace() {
        val code = open(); val a = Guest("a", code).admit(); a.media(); eventually("in") { hl.members.size == 1 }
        a.party.close(); assertEquals("left", a.log.closed.next()); eventually("gone") { hl.members.isEmpty() }
    }

    @Test fun losingTheServiceDoesNotStopTheMusic() {
        val code = open(); val g = Guest("a", code).admit(); val m = g.media()
        g.log.states.clear()
        hostNet.blocked = true; g.phone.blocked = true
        eventually("host sees it") { !hl.service }
        host.broadcast(state(9)); assertEquals("commands still arrive directly", 9L, g.log.states.next().revision)
        assertArrayEquals(mp3.readBytes(), readAll(m.open("song1", 1, 0, -1)))
        Thread.sleep(700)
        hostNet.blocked = false; g.phone.blocked = false
        eventually("host back") { hl.service }
        host.remove(hl.members.single().id); assertEquals("removed", g.log.closed.next())
        assertTrue(g.log.events.isEmpty())
    }

    @Test fun aRemovalMadeOfflineIsDeliveredLater() {
        val code = open(); val g = Guest("a", code).admit(); g.media(); val id = hl.members.single().id
        hostNet.blocked = true; eventually("down") { !hl.service }
        host.remove(id); assertEquals("removed", g.log.closed.next())
        hostNet.blocked = false; eventually("up") { hl.service }
        eventually("the service blocks a return") { val again = Guest("a", code); again.log.closed.next() == "invite_unavailable" }
    }

    @Test fun shortNetworkChangeIsInvisibleAndLongerOneReconnects() {
        val code = open(); val g = Guest("a", code).admit(); val m = g.media()
        val s = m.open("song1", 1, 0, -1); val buf = ByteArray(1000); s.read(buf, 0, 1000)
        net.cut(failAfterMs = 100); Thread.sleep(150); net.heal()
        Thread.sleep(900); assertTrue("bridged by the restart: " + g.log.events, g.log.events.isEmpty())
        net.cut(failAfterMs = 100); assertEquals("reconnecting", g.log.events.next()); net.heal()
        assertEquals("reconnected", g.log.events.next())
        eventually("host shows it") { hl.members.single().connected }
        assertArrayEquals(mp3.readBytes().copyOfRange(20_000, 30_000), readAll(m.open("song1", 1, 20_000, 10_000)))
        g.log.states.clear(); host.broadcast(state(20)); assertEquals(20L, g.log.states.next().revision)
    }

    @Test fun aPathThatNeverReturnsEndsAfterTheGracePeriod() {
        val code = open(); val g = Guest("a", code).admit(); g.media()
        net.cut(failAfterMs = 100); assertEquals("reconnecting", g.log.events.next())
        assertEquals("host_lost", g.log.closed.next(12_000)); eventually("host list") { hl.members.isEmpty() }
    }

    @Test fun phonesThatCannotReachEachOtherGetAClearAnswer() {
        val code = open(); net.cut(); val g = Guest("a", code).admit()
        assertEquals("no_route", g.log.closed.next(12_000)); assertTrue(g.log.welcome.isEmpty())
    }

    @Test fun restartedGuestAppGetsAFreshConnection() {
        val code = open(); val g = Guest("a", code).admit(); g.media()
        val second = Guest("a", code) // same account: the app was killed and joins again
        assertEquals("replaced", g.log.closed.next())
        assertArrayEquals(mp3.readBytes(), readAll(second.media().open("song1", 1, 0, -1)))
        eventually("one member") { hl.members.size == 1 && hl.members.single().connected }
    }

    @Test fun relayOutageStillTriesDirectly() {
        LocalService.turn(500)
        try { val code = open(); Guest("a", code).admit().media(); assertTrue(net.created.all { l -> l.single().urls == listOf("stun:stun.cloudflare.com:3478") }) } finally { LocalService.turn(201) }
    }

    @Test fun signedOutAndOfflineAreToldApart() {
        val out = GuestLog(); OnlinePartyGuest(OnlineApi(LocalService.base, { null }), { net.factory }, "22222222", "x", out, testClock, timing).connect()
        assertEquals("sign_in_required", out.closed.next())
        val phone = PhoneNet("off$n").apply { blocked = true }; val off = GuestLog()
        OnlinePartyGuest(phone.api, { net.factory }, "22222222", "x", off, testClock, timing).connect(); assertEquals("network", off.closed.next())
        open(); val nothing = (hl.log + out.log + off.log).filter { "Bearer" in it || "eyJ" in it || "v=0" in it || "candidate" in it }
        assertTrue("nothing private in the log", nothing.isEmpty())
    }
}
