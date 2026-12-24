package app.Nana.party

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.SocketFactory

val testClock = { System.nanoTime() / 1_000_000 }
fun <T> LinkedBlockingQueue<T>.next(ms: Long = 10_000): T = poll(ms, TimeUnit.MILLISECONDS) ?: throw AssertionError("timed out")
fun eventually(what: String, ms: Long = 10_000, ok: () -> Boolean) {
    val end = System.nanoTime() + ms * 1_000_000
    while (!ok()) { if (System.nanoTime() > end) throw AssertionError("timed out: $what"); Thread.sleep(20) }
}

/** The real party Worker running locally in workerd. Needs NANA_PARTY_DEV = the backend folder with node_modules. */
object LocalService {
    private val dir: String? = System.getenv("NANA_PARTY_DEV")
    private val http = OkHttpClient()
    private lateinit var control: String
    lateinit var base: String; private set
    private val process: Process? by lazy {
        dir?.let {
            val p = ProcessBuilder("node", "integration/serve.mjs").directory(File(it)).redirectError(File("/tmp/party-service.log")).start()
            val o = JSONObject(p.inputStream.bufferedReader().readLine() ?: error("service did not start"))
            base = o.getString("base"); control = o.getString("control")
            Runtime.getRuntime().addShutdownHook(Thread { p.destroy() })
            p
        }
    }
    fun require() = assumeTrue("NANA_PARTY_DEV not set", process != null)
    private fun get(path: String) = http.newCall(Request.Builder().url(control + path).build()).execute().use { JSONObject(it.body!!.string()) }
    fun token(uid: String): String = get("/token?uid=$uid").getString("token")
    fun turn(status: Int? = null) = get("/turn" + (status?.let { "?status=$it" } ?: ""))
    fun revoked(): List<String> = turn().getJSONArray("revoked").let { a -> List(a.length()) { a.getString(it) } }
}

/** One phone's internet connection to the service, which a test can cut and restore. */
class PhoneNet(val uid: String) {
    private val sockets = CopyOnWriteArrayList<Socket>()
    @Volatile var blocked = false
        set(v) { field = v; if (v) { sockets.forEach { runCatching { it.close() } }; sockets.clear() } }
    val tokens = AtomicInteger()
    private val factory = object : SocketFactory() {
        private fun make(): Socket { if (blocked) throw java.io.IOException("no network"); return Socket().also(sockets::add) }
        override fun createSocket() = make()
        override fun createSocket(h: String, p: Int) = make().apply { connect(java.net.InetSocketAddress(h, p)) }
        override fun createSocket(h: InetAddress, p: Int) = make().apply { connect(java.net.InetSocketAddress(h, p)) }
        override fun createSocket(h: String, p: Int, l: InetAddress, lp: Int) = createSocket(h, p)
        override fun createSocket(h: InetAddress, p: Int, l: InetAddress, lp: Int) = createSocket(h, p)
    }
    val api = OnlineApi(LocalService.base, { tokens.incrementAndGet(); LocalService.token(uid) }, OnlineApi.defaultClient().newBuilder().socketFactory(factory).build())
}

/**
 * An in-memory stand-in for WebRTC. Two endpoints connect only after offer, answer and at least one candidate each way
 * have really travelled through the signaling service, like the real thing. A cut stalls traffic without losing it.
 */
class FakeNet(private val latencyMs: Long = 5, private val bytesPerMs: Long = 2_000, private val clock: () -> Long = testClock) {
    private val ids = AtomicInteger()
    private val byId = java.util.concurrent.ConcurrentHashMap<Int, End>()
    val created = CopyOnWriteArrayList<List<IceServerInfo>>()
    @Volatile var cut = false; private set
    private val timer = Executors.newScheduledThreadPool(2) { r -> Thread(r, "fakenet").apply { isDaemon = true } }
    val factory = PeerFactory { servers, l -> created += servers; End(ids.incrementAndGet(), l).also { byId[it.id] = it } }
    fun later(ms: Long, f: () -> Unit) { timer.schedule(f, ms, TimeUnit.MILLISECONDS) }
    val live get() = byId.values.count { !it.closed }

    /** The path between the phones breaks: both sides notice, and only an ICE restart after [heal] brings it back. */
    fun cut(failAfterMs: Long = 300) { cut = true; ends { it.on(PeerState.DISCONNECTED); later(failAfterMs) { if (cut) it.on(PeerState.FAILED) } } }
    /** ICE keeps checking after a restart, so one negotiated during the outage succeeds once a path exists. */
    fun heal() { cut = false; ends { if (it.restartPending) { it.restartPending = false; it.on(PeerState.CONNECTED) } } }
    private fun ends(f: (End) -> Unit) = byId.values.filter { it.connected && !it.closed }.forEach(f)

    inner class End(val id: Int, private val l: PeerListener) : PeerEndpoint {
        var peer: End? = null
        @Volatile var connected = false
        @Volatile var closed = false
        private var local = false; private var remote = false; private var ice = 0; private var round = 0
        val control = Chan("control"); val media = Chan("media")
        val restarts = AtomicInteger()
        @Volatile var restartPending = false
        fun on(s: PeerState) { if (!closed) l.onState(s) }

        inner class Chan(private val name: String) : PeerChannel {
            val inbox = PeerInbox(); val buffered = AtomicLong(); val maxBuffered = AtomicLong(); val messages = AtomicLong()
            private val order = Executors.newSingleThreadExecutor { r -> Thread(r, "fakechan").apply { isDaemon = true } }
            override fun setListener(l: PeerChannel.Listener) = inbox.listen(l)
            override val bufferedAmount get() = buffered.get()
            private fun out(size: Int, deliver: (Chan) -> Unit): Boolean {
                val to = peer ?: return false
                if (closed || to.closed || !connected) return false
                messages.incrementAndGet()
                maxBuffered.accumulateAndGet(buffered.addAndGet(size.toLong()), ::maxOf)
                order.execute {
                    while (cut && !closed) Thread.sleep(5)
                    if (size > bytesPerMs) Thread.sleep(size / bytesPerMs)
                    buffered.addAndGet(-size.toLong())
                    if (!to.closed) { Thread.sleep(0, 200_000); deliver(if (name == "control") to.control else to.media) }
                }
                return true
            }
            override fun send(text: String) = out(text.length) { it.inbox.text(text, clock()) }
            override fun send(bytes: ByteArray): Boolean { require(bytes.size <= 16 * 1024); return out(bytes.size) { it.inbox.binary(bytes) } }
            override fun close() = this@End.close()
        }

        private fun describe(kind: String) = "v=0\r\ns=fake $kind $id ${++round}\r\n"
        private fun who(sdp: String) = byId[Regex("fake \\w+ (\\d+)").find(sdp)!!.groupValues[1].toInt()]
        private fun candidate() = l.onIce(IceInfo("candidate:$id 1 udp 1 192.0.2.$id 9 typ host", "0", 0))
        override fun offer(restart: Boolean) { if (restart) restarts.incrementAndGet(); local = true; l.onDescription("offer", describe("offer")); candidate() }
        override fun acceptOffer(sdp: String) { peer = who(sdp); remote = true; local = true; l.onDescription("answer", describe("answer")); candidate(); check(); recover() }
        override fun acceptAnswer(sdp: String) { peer = who(sdp); remote = true; check(); recover() }
        override fun addIce(ice: IceInfo) { this.ice++; check() }
        override fun setIceServers(servers: List<IceServerInfo>) {}
        /** A completed restart negotiation finds the new path if there is one. */
        private fun recover() { if (connected) { if (cut) restartPending = true else later(latencyMs) { on(PeerState.CONNECTED) } } }
        private fun ready() = local && remote && ice > 0 && !closed
        private fun check() {
            val p = peer ?: return
            synchronized(this@FakeNet) {
                if (connected || !ready() || !p.ready() || p.peer !== this || cut) return
                connected = true; p.connected = true
            }
            for (e in listOf(this, p)) later(latencyMs) { e.on(PeerState.CONNECTED); e.l.onRoute(false); e.l.onChannels(e.control, e.media) }
        }
        override fun close() {
            if (closed) return
            closed = true
            val p = peer
            control.inbox.close(); media.inbox.close()
            // The other phone's channels close too, as SCTP does when one side goes away in an orderly way.
            if (p != null && !p.closed && connected) later(latencyMs) { p.control.inbox.close(); p.media.inbox.close() }
        }
    }
}

class HostLog : OnlinePartyHost.Listener {
    val open = LinkedBlockingQueue<Unit>(); val codes = LinkedBlockingQueue<String>(); val closed = LinkedBlockingQueue<String>()
    @Volatile var requests: List<JoinRequest> = emptyList(); @Volatile var members: List<Member> = emptyList(); @Volatile var service = false
    val log = CopyOnWriteArrayList<String>()
    override fun onOpen() { open.put(Unit) }
    override fun onInvite(code: String?, expiresInMs: Long) { if (code != null && code != lastCode) { lastCode = code; codes.put(code) } }
    private var lastCode: String? = null
    override fun onSignalingChanged(up: Boolean) { service = up }
    override fun onClosed(reason: String) { closed.put(reason) }
    override fun onJoinRequests(requests: List<JoinRequest>) { this.requests = requests }
    override fun onMembers(members: List<Member>) { this.members = members }
    override fun onLog(message: String) { log += message }
}

class GuestLog : OnlinePartyGuest.Listener {
    val waiting = LinkedBlockingQueue<String>(); val welcome = LinkedBlockingQueue<PartyMediaOpener>(); val states = LinkedBlockingQueue<RoomState>()
    val closed = LinkedBlockingQueue<String>(); val events = LinkedBlockingQueue<String>(); val samples = AtomicInteger()
    @Volatile var members: List<Member> = emptyList(); @Volatile var relayed: Boolean? = null
    val log = CopyOnWriteArrayList<String>()
    override fun onVerificationCode(code: String) {}
    override fun onWaiting(hostName: String) { waiting.put(hostName) }
    override fun onWelcome(link: PartyMediaOpener) { welcome.put(link) }
    override fun onState(state: RoomState) { states.put(state) }
    override fun onMembers(members: List<Member>) { this.members = members }
    override fun onClockSample() { samples.incrementAndGet() }
    override fun onClosed(reason: String) { closed.put(reason) }
    override fun onReconnecting() { events.put("reconnecting") }
    override fun onReconnected() { events.put("reconnected") }
    override fun onRoute(relayed: Boolean) { this.relayed = relayed }
    override fun onLog(message: String) { log += message }
}

fun readAll(s: PartyMediaStream, chunk: Int = 8192): ByteArray {
    val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(chunk)
    s.use { while (out.size() < s.length) { val n = s.read(buf, 0, minOf(chunk.toLong(), s.length - out.size()).toInt()); if (n < 0) break; out.write(buf, 0, n) } }
    return out.toByteArray()
}
