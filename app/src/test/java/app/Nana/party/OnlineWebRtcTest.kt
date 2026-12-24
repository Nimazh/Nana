package app.Nana.party

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.onvoid.webrtc.*
import dev.onvoid.webrtc.media.audio.AudioDeviceModule
import dev.onvoid.webrtc.media.audio.AudioLayer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * The same online host and guest with a real WebRTC engine (desktop build of libwebrtc: ICE, DTLS, SCTP over this
 * machine's own network) and the real Worker. The adapter mirrors WebRtcPeers, whose Android library cannot load in
 * a JVM. It proves the protocol on real data channels, not the Android library, phones, NATs or the relay.
 */
@RunWith(AndroidJUnit4::class)
class OnlineWebRtcTest {
    companion object {
        private val factory: PeerConnectionFactory? by lazy { try { PeerConnectionFactory(AudioDeviceModule(AudioLayer.kDummyAudio)) } catch (e: Throwable) { System.err.println("WebRTC: $e"); null } }
        private val work = Executors.newSingleThreadExecutor { r -> Thread(r, "webrtc-test").apply { isDaemon = true } }
    }
    val made = CopyOnWriteArrayList<Peer>()

    inner class Peer(private val out: PeerListener) : PeerEndpoint, PeerConnectionObserver {
        private var closed = false; private var remote = false; private val early = ArrayList<RTCIceCandidate>(); private val open = AtomicInteger()
        private lateinit var pc: RTCPeerConnection; private lateinit var c: Chan; private lateinit var m: Chan
        val candidates = AtomicInteger(); val states = CopyOnWriteArrayList<RTCPeerConnectionState>()
        private fun run(f: () -> Unit) = work.execute { if (!closed) f() }
        init { run {
            pc = factory!!.createPeerConnection(RTCConfiguration(), this) // host candidates only: no outside servers in tests
            fun ch(n: String, i: Int) = Chan(pc.createDataChannel(n, RTCDataChannelInit().apply { ordered = true; negotiated = true; id = i })) { if (open.incrementAndGet() == 2) run { out.onChannels(c, m) } }
            c = ch("control", 0); m = ch("media", 1); c.begin(); m.begin()
        } }
        private fun set(f: () -> Unit) = object : SetSessionDescriptionObserver { override fun onSuccess() = run(f); override fun onFailure(e: String?) = out.onError("set $e") }
        private fun made(kind: String) = object : CreateSessionDescriptionObserver {
            override fun onSuccess(d: RTCSessionDescription) = run { pc.setLocalDescription(d, set { out.onDescription(kind, d.sdp) }) }
            override fun onFailure(e: String?) = out.onError("create $e")
        }
        private fun ready() { remote = true; early.forEach { pc.addIceCandidate(it) }; early.clear() }
        override fun offer(restart: Boolean) = run { if (restart) pc.restartIce(); pc.createOffer(RTCOfferOptions(), made("offer")) }
        override fun acceptOffer(sdp: String) = run { pc.setRemoteDescription(RTCSessionDescription(RTCSdpType.OFFER, sdp), set { ready(); pc.createAnswer(RTCAnswerOptions(), made("answer")) }) }
        override fun acceptAnswer(sdp: String) = run { pc.setRemoteDescription(RTCSessionDescription(RTCSdpType.ANSWER, sdp), set { ready() }) }
        override fun addIce(ice: IceInfo) = run { val x = RTCIceCandidate(ice.mid, ice.line, ice.candidate); if (remote) pc.addIceCandidate(x) else early.add(x) }
        override fun setIceServers(servers: List<IceServerInfo>) {}
        override fun close() = run { closed = true; c.release(); m.release(); pc.close() }
        override fun onIceCandidate(x: RTCIceCandidate) { candidates.incrementAndGet(); out.onIce(IceInfo(x.sdp, x.sdpMid ?: "0", x.sdpMLineIndex)) }
        override fun onConnectionChange(s: RTCPeerConnectionState) { states += s; when (s) { RTCPeerConnectionState.CONNECTED -> out.onState(PeerState.CONNECTED); RTCPeerConnectionState.DISCONNECTED -> out.onState(PeerState.DISCONNECTED); RTCPeerConnectionState.FAILED -> out.onState(PeerState.FAILED); else -> {} } }
    }
    private class Chan(private val dc: RTCDataChannel, private val onOpen: () -> Unit) : PeerChannel, RTCDataChannelObserver {
        private val use = Any(); private var gone = false; private val announced = AtomicBoolean(); private val inbox = PeerInbox()
        fun begin() { dc.registerObserver(this); onStateChange() }
        override fun setListener(l: PeerChannel.Listener) = inbox.listen(l)
        override val bufferedAmount get() = synchronized(use) { if (gone) 0 else dc.bufferedAmount }
        private fun send(b: RTCDataChannelBuffer) = synchronized(use) { !gone && dc.state == RTCDataChannelState.OPEN && try { dc.send(b); true } catch (e: Exception) { false } }
        private fun direct(b: ByteArray) = ByteBuffer.allocateDirect(b.size).put(b).apply { flip() }
        override fun send(text: String) = send(RTCDataChannelBuffer(direct(text.toByteArray()), false))
        override fun send(bytes: ByteArray) = send(RTCDataChannelBuffer(direct(bytes), true))
        override fun close() {}
        fun release() { synchronized(use) { if (gone) return; gone = true }; dc.unregisterObserver(); dc.close(); inbox.close() }
        override fun onBufferedAmountChange(p: Long) {}
        override fun onStateChange() { when (dc.state) { RTCDataChannelState.OPEN -> if (announced.compareAndSet(false, true)) onOpen(); RTCDataChannelState.CLOSED -> inbox.close(); else -> {} } }
        override fun onMessage(b: RTCDataChannelBuffer) { val at = testClock(); val x = ByteArray(b.data.remaining()).also { b.data.get(it) }; if (b.binary) inbox.binary(x) else inbox.text(String(x), at) }
    }

    @Before fun ready() { LocalService.require(); assumeTrue("no desktop WebRTC", factory != null) }

    @Test fun songStateAndRestartOverRealDataChannels() {
        val file = File.createTempFile("party", ".bin").apply { writeBytes(Random(3).nextBytes(6_000_000)); deleteOnExit() }
        val hl = HostLog(); val gl = GuestLog(); val peers = { PeerFactory { _, l -> Peer(l).also { made += it } } }
        val host = OnlinePartyHost(PhoneNet("rtc-h").api, peers, { id, g -> if (id == "s" && g == 1) PartyTransportTest.fileReader(file) else null }, "Host", hl, testClock)
        host.start(); hl.open.next()
        val guest = OnlinePartyGuest(PhoneNet("rtc-g").api, peers, hl.codes.next(), "Guest", gl, testClock); guest.connect()
        gl.waiting.next(); eventually("request") { hl.requests.isNotEmpty() }
        val s = RoomState("ep", 1, PartyItem("s", 1, "T", "A", 1, ""), true, 0, testClock()); host.broadcast(s)
        val t0 = testClock(); host.approve(hl.requests.single().guestId)
        val media = gl.welcome.next(20_000); val joined = testClock() - t0
        assertEquals(s, gl.states.next())
        val t1 = testClock(); val got = readAll(media.open("s", 1, 0, -1), 65_536); val ms = testClock() - t1
        assertArrayEquals(file.readBytes(), got)
        eventually("clock") { gl.samples.get() >= 6 }
        assertEquals(0.0, guest.clockEstimator.offsetMs!!, 10.0)
        assertEquals("one connection each, no retries", 2, made.size)
        // The guest asks for a new network path while a song is streaming; the same channels carry on.
        val stream = media.open("s", 1, 0, -1); val first = ByteArray(200_000); var n = 0; while (n < first.size) n += stream.read(first, n, first.size - n)
        val before = made[0].candidates.get(); made[0].offer(restart = true)
        val rest = readAll(object : PartyMediaStream by stream { override val length = stream.length - first.size })
        assertArrayEquals(file.readBytes(), first + rest)
        eventually("new candidates") { made[0].candidates.get() > before }
        assertEquals(2, made.size); assertTrue(gl.events.isEmpty())
        println("WEBRTC joined=${joined}ms 6MB=${ms}ms rtt=${guest.clockEstimator.bestRttMs}ms offset=${guest.clockEstimator.offsetMs}")
        host.stop(); assertEquals("ended", gl.closed.next()); assertEquals("left", hl.closed.next())
    }
}
