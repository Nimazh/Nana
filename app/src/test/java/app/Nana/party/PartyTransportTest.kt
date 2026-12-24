package app.Nana.party

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Real TLS over loopback: pairing, approval, room state, clock pings, authenticated range reads, revocation. */
@RunWith(AndroidJUnit4::class)
class PartyTransportTest {
    private val clock = { System.nanoTime() / 1_000_000 }
    private val mp3: File = fixture("tone_vbr.mp3")
    private val shared = PartyItem("song1", 3, "Tone", "Nana", 12_000, "audio/mpeg")
    @Volatile private var sharedItem: PartyItem? = shared
    private val requests = LinkedBlockingQueue<List<JoinRequest>>()
    private val members = LinkedBlockingQueue<List<Member>>()
    private lateinit var identity: SessionIdentity
    private lateinit var host: LocalPartyHost
    private val guests = CopyOnWriteArrayList<LocalPartyGuest>()

    companion object {
        fun fixture(name: String): File {
            val u = PartyTransportTest::class.java.classLoader!!.getResource("party/$name")!!
            return File(u.toURI())
        }
        fun fileReader(f: File): MediaReader {
            val raf = RandomAccessFile(f, "r")
            return object : MediaReader {
                override val length = raf.length()
                override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int = synchronized(raf) { raf.seek(position); raf.read(buffer, offset, length) }
                override fun close() = raf.close()
            }
        }
    }

    @Before fun start() {
        identity = SessionIdentity.create()
        host = LocalPartyHost(identity, { id, gen -> sharedItem?.takeIf { it.id == id && it.generation == gen }?.let { fileReader(mp3) } },
            object : LocalPartyHost.Listener {
                override fun onJoinRequests(requests: List<JoinRequest>) { this@PartyTransportTest.requests.put(requests) }
                override fun onMembers(members: List<Member>) { this@PartyTransportTest.members.put(members) }
                override fun onLog(message: String) { println("HOST: " + message) }
            }, clock, acceptFilter = { true })
        host.start()
    }

    @After fun stop() { guests.forEach { it.close() }; host.stop() }

    private class Events : LocalPartyGuest.Listener {
        val code = LinkedBlockingQueue<String>(); val welcome = LinkedBlockingQueue<MediaLink>(); val states = LinkedBlockingQueue<RoomState>()
        val closed = LinkedBlockingQueue<String>(); @Volatile var samples = 0
        override fun onVerificationCode(code: String) { this.code.put(code) }
        override fun onWelcome(link: PartyMediaOpener) { welcome.put(link as MediaLink) }
        override fun onState(state: RoomState) { states.put(state) }
        override fun onMembers(members: List<Member>) {}
        override fun onClockSample() { samples++ }
        override fun onClosed(reason: String) { closed.put(reason) }
        override fun onReconnecting() {}
    }

    private fun guest(fp: ByteArray? = identity.fingerprint, name: String = "Sara"): Pair<LocalPartyGuest, Events> {
        val e = Events()
        val g = LocalPartyGuest("127.0.0.1", host.port, fp, name, null, e, clock)
        guests += g; g.connect()
        return g to e
    }

    private fun <T> LinkedBlockingQueue<T>.next(ms: Long = 8_000): T = poll(ms, TimeUnit.MILLISECONDS) ?: throw AssertionError("timed out")
    private fun pendingRequest(): JoinRequest { while (true) { val r = requests.next(); if (r.isNotEmpty()) return r.last() } }

    private fun admit(name: String = "Sara"): Triple<LocalPartyGuest, Events, MediaLink> {
        val (g, e) = guest(name = name)
        val guestCode = e.code.next()
        val req = pendingRequest()
        assertEquals("both phones show the same verification code", guestCode, req.code)
        assertEquals(name, req.name)
        host.approve(req.guestId)
        return Triple(g, e, e.welcome.next())
    }

    private fun readRange(link: MediaLink, item: PartyItem, pos: Long, len: Long): ByteArray {
        val ds = PartyDataSource { link }
        val spec = DataSpec.Builder().setUri(PartyIds.uri(item)).setPosition(pos).setLength(len).build()
        try {
            val n = ds.open(spec)
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) { val r = ds.read(buf, 0, buf.size); if (r == C.RESULT_END_OF_INPUT) break; out.write(buf, 0, r) }
            assertEquals(n, out.size().toLong())
            return out.toByteArray()
        } finally { ds.close() }
    }

    @Test fun pairApproveStateAndClock() {
        val (_, e, link) = admit()
        assertArrayEquals(identity.fingerprint, link.fingerprint)
        val s = RoomState("ep", 1, shared, true, 5_000, clock() + 1_500)
        host.broadcast(s)
        assertEquals(s, e.states.next())
        val t0 = System.currentTimeMillis()
        while (e.samples < 3 && System.currentTimeMillis() - t0 < 5_000) Thread.sleep(50)
        assertTrue("clock samples arrive", e.samples >= 3)
        assertEquals(1, host.members().size)
    }

    @Test fun lateJoinerReceivesCurrentStateOnWelcome() {
        val s = RoomState("ep", 7, shared, true, 90_000, clock())
        host.broadcast(s)
        val (_, e, _) = admit()
        assertEquals(s, e.states.next())
    }

    @Test fun denyClosesTheGuest() {
        val (_, e) = guest()
        e.code.next()
        host.deny(pendingRequest().guestId)
        assertEquals("denied", e.closed.next())
    }

    @Test fun wrongPinnedIdentityIsRefusedBeforeAnythingIsSent() {
        val (_, e) = guest(fp = PartyProtocol.sha256("not the host".toByteArray()))
        assertEquals("unreachable-or-identity", e.closed.next().let { if (it == "identity" || it == "unreachable") "unreachable-or-identity" else it })
        assertTrue("no join request reaches the host", requests.isEmpty() || requests.all { it.isEmpty() })
    }

    @Test fun manualJoinWithoutPinStillShowsMatchingCode() {
        val (_, e) = guest(fp = null)
        assertEquals(e.code.next(), pendingRequest().code)
    }

    @Test fun rangeReadsReturnExactBytesIncludingTail() {
        val (_, _, link) = admit()
        val bytes = mp3.readBytes()
        assertArrayEquals(bytes.copyOfRange(0, 4096), readRange(link, shared, 0, 4096))
        assertArrayEquals(bytes.copyOfRange(20_000, 30_000), readRange(link, shared, 20_000, 10_000))
        assertArrayEquals("unbounded read to the end (tail)", bytes.copyOfRange(bytes.size - 777, bytes.size), readRange(link, shared, bytes.size - 777L, C.LENGTH_UNSET.toLong()))
        assertArrayEquals(bytes, readRange(link, shared, 0, C.LENGTH_UNSET.toLong()))
    }

    @Test fun staleGenerationUnknownItemAndBadTokenAreRefused() {
        val (_, _, link) = admit()
        fun refused(l: MediaLink, item: PartyItem) = try { readRange(l, item, 0, 100); false } catch (e: java.io.IOException) { true }
        assertTrue("old generation", refused(link, shared.copy(generation = 2)))
        assertTrue("other item", refused(link, shared.copy(id = "../../etc/passwd")))
        assertTrue("forged token", refused(link.copy(token = PartyProtocol.randomId(24)), shared))
        sharedItem = null
        assertTrue("host stopped sharing", refused(link, shared))
    }

    @Test fun removalRevokesTokenAndClosesGuest() {
        val (_, e, link) = admit()
        readRange(link, shared, 0, 100)
        host.remove(host.members().single().id)
        assertEquals("removed", e.closed.next())
        assertThrows(java.io.IOException::class.java) { readRange(link, shared, 0, 100) }
    }

    @Test fun endingThePartyEndsGuests() {
        val (_, e, _) = admit()
        host.stop()
        assertEquals("ended", e.closed.next())
    }

    @Test fun capacityIsFiveIncludingHost() {
        repeat(PartyProtocol.MAX_GUESTS) { admit("G$it") }
        val (_, e) = guest(name = "Sixth")
        assertEquals("full", e.closed.next())
    }
}
