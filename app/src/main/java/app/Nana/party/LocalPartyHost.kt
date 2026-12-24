package app.Nana.party

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/** Positional reads from one shared file; the host opens it only for the item a guest asked for. */
interface MediaReader : Closeable {
    val length: Long
    fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int
}

fun interface PartyMediaSource {
    /** The currently shared item [itemId] at [generation], or null (unknown, replaced, revoked or unreadable). */
    fun open(itemId: String, generation: Int): MediaReader?
}

data class JoinRequest(val guestId: String, val name: String, val avatar: String?, /** Local: the code both phones show. Online: null, the host decides by name. */ val code: String?)

/**
 * Local Party host: one TLS server socket on the LAN. The first line on a connection decides its kind: a control
 * connection (hello/resume) or a media range request authenticated by the guest's session token. Every guest needs
 * the host's explicit approval after both phones show the same verification code. Media is served only for the
 * item the host chose, by opaque ID and generation; nothing else on the phone is reachable.
 */
class LocalPartyHost(
    private val identity: SessionIdentity,
    private val media: PartyMediaSource,
    private val listener: Listener,
    private val clock: () -> Long,
    /** Only LAN interfaces by default; tests pass loopback. */
    private val acceptFilter: (Socket) -> Boolean = { LanAddresses.isLanSocket(it) },
) : PartyHostTransport {
    interface Listener : PartyHostListener

    private inner class Guest(val id: String, val name: String, val avatar: String?, val code: String) {
        @Volatile var token: String? = null
        @Volatile var control: Conn? = null
        @Volatile var removed = false
        @Volatile var lastSeen = clock()
        val mediaSockets = ConcurrentHashMap.newKeySet<Socket>()
    }

    private inner class Conn(val socket: SSLSocket, val guest: Guest) {
        private val queue = LinkedBlockingQueue<JSONObject>(128)
        private val out = BufferedOutputStream(socket.outputStream)
        @Volatile private var finishing = false
        private val writer = Thread({
            try {
                while (true) { val m = queue.take(); if (m === POISON) break; PartyProtocol.write(out, m) }
                // A final message (denied, removed, end): give the guest time to read it and hang up first. Closing at
                // once while its pings are unread would reset the connection and could drop the final message.
                if (finishing) { val until = System.currentTimeMillis() + 1_500; while (!socket.isClosed && System.currentTimeMillis() < until) Thread.sleep(50) }
            } catch (_: Exception) { }
            close()
        }, "party-w-${guest.id.take(4)}").apply { isDaemon = true; start() }
        /** A guest that cannot keep up with control messages is disconnected rather than slowing the room. */
        fun send(m: JSONObject) { if (!queue.offer(m)) { listener.onLog("guest ${guest.id} too slow"); close() } }
        fun finish(last: JSONObject? = null) { finishing = true; last?.let { queue.offer(it) }; queue.offer(POISON) }
        fun close() { queue.clear(); queue.offer(POISON); runCatching { socket.close() } }
        /** After a final message the writer closes the socket itself once the guest has read it. */
        fun closeUnlessFinishing() { if (!finishing) close() }
    }

    private val guests = ConcurrentHashMap<String, Guest>()
    private val tokens = ConcurrentHashMap<String, Guest>()
    private var server: SSLServerSocket? = null
    @Volatile private var running = false
    @Volatile private var lastState: RoomState? = null
    private val threads = AtomicInteger()
    val port: Int get() = server?.localPort ?: -1
    val fingerprint: ByteArray get() = identity.fingerprint

    fun start(port: Int = 0) {
        val ss = PartyTls.serverSocket(identity, port)
        server = ss
        running = true
        Thread({ acceptLoop(ss) }, "party-accept").apply { isDaemon = true; start() }
    }

    private fun acceptLoop(ss: SSLServerSocket) {
        while (running) {
            val s = try { ss.accept() as SSLSocket } catch (e: IOException) { if (running) listener.onLog("accept: ${e.message}"); continue }
            if (!acceptFilter(s) || threads.get() > MAX_THREADS) { runCatching { s.close() }; continue }
            threads.incrementAndGet()
            Thread({ try { handle(s) } finally { threads.decrementAndGet() } }, "party-conn").apply { isDaemon = true; start() }
        }
    }

    private fun handle(s: SSLSocket) {
        try {
            s.soTimeout = 10_000
            s.tcpNoDelay = true
            s.startHandshake()
            val input = BufferedInputStream(s.inputStream)
            val first = PartyProtocol.readJson(input) ?: return s.close()
            if (first.optInt("v") != PartyProtocol.VERSION) { PartyProtocol.write(s.outputStream, PartyProtocol.msg(PartyProtocol.DENIED) { put("reason", "version") }); return s.close() }
            when (first.optString("t")) {
                PartyProtocol.HELLO -> control(s, input, newGuest(s, first) ?: return)
                PartyProtocol.RESUME -> {
                    val g = tokens[first.optString("token")]
                    if (g == null || g.removed) { PartyProtocol.write(s.outputStream, PartyProtocol.msg(PartyProtocol.DENIED) { put("reason", "expired") }); return s.close() }
                    control(s, input, g)
                }
                PartyProtocol.RANGE -> serveRange(s, first)
                else -> s.close()
            }
        } catch (e: Exception) { listener.onLog("connection closed: ${e.javaClass.simpleName}: ${e.message}"); runCatching { s.close() } }
    }

    private fun newGuest(s: SSLSocket, hello: JSONObject): Guest? {
        val nonce = runCatching { PartyProtocol.unb64(hello.getString("nonce")) }.getOrNull()
        val name = hello.optString("name").replace(Regex("[\\p{Cntrl}]"), "").trim().take(40).ifBlank { "Guest" }
        val avatar = hello.optString("avatar").takeIf { it.matches(Regex("[a-z0-9_]{1,24}")) }
        val active = guests.values.count { !it.removed }
        val pending = guests.values.count { !it.removed && it.token == null }
        val reason = when {
            nonce == null || nonce.size != 16 -> "bad_request"
            active >= PartyProtocol.MAX_GUESTS -> "full"
            pending >= 3 -> "busy"
            else -> null
        }
        if (reason != null) { PartyProtocol.write(s.outputStream, PartyProtocol.msg(PartyProtocol.DENIED) { put("reason", reason) }); s.close(); return null }
        val g = Guest(PartyProtocol.randomId(9), name, avatar, PartyProtocol.verificationCode(identity.fingerprint, nonce!!))
        guests[g.id] = g
        return g
    }

    private fun control(s: SSLSocket, input: BufferedInputStream, g: Guest) {
        val conn = Conn(s, g)
        g.control?.close()
        g.control = conn
        s.soTimeout = 20_000
        if (g.token == null) {
            conn.send(PartyProtocol.msg(PartyProtocol.PENDING) { put("guest", g.id) })
            publishRequests()
        } else welcome(g)
        try {
            while (true) {
                val m = PartyProtocol.readJson(input) ?: break
                if (!running || g.removed || g.control !== conn) continue // draining until the guest hangs up
                g.lastSeen = clock()
                when (m.optString("t")) {
                    PartyProtocol.PING -> conn.send(PartyProtocol.msg(PartyProtocol.PONG) { put("id", m.optLong("id")); put("t0", m.optLong("t0")); put("th", clock()) })
                    PartyProtocol.BYE -> { forget(g); break }
                }
            }
        } catch (_: Exception) {
        } finally {
            if (g.control === conn) g.control = null
            conn.closeUnlessFinishing()
            // A guest that never got approved is gone with its connection; approved guests may resume with their token.
            if (g.token == null && !g.removed) { guests.remove(g.id); publishRequests() }
            publishMembers()
        }
    }

    private fun welcome(g: Guest) {
        val c = g.control ?: return
        c.send(PartyProtocol.msg(PartyProtocol.WELCOME) { put("guest", g.id); put("token", g.token); put("fp", PartyProtocol.b64(identity.fingerprint)) })
        lastState?.let { c.send(it.toJson()) }
        publishMembers()
    }

    override fun approve(guestId: String) {
        val g = guests[guestId] ?: return
        if (g.removed || g.token != null) return
        if (guests.values.count { it.token != null && !it.removed } >= PartyProtocol.MAX_GUESTS) { deny(guestId); return }
        val t = PartyProtocol.randomId(24)
        g.token = t
        tokens[t] = g
        welcome(g)
        publishRequests()
    }

    override fun deny(guestId: String) {
        val g = guests.remove(guestId) ?: return
        g.removed = true
        g.control?.finish(PartyProtocol.msg(PartyProtocol.DENIED) { put("reason", "host") })
        publishRequests()
    }

    /** Revokes the guest's token and closes its control and media connections immediately. */
    override fun remove(guestId: String) {
        val g = guests[guestId] ?: return
        g.control?.finish(PartyProtocol.msg(PartyProtocol.REMOVED))
        forget(g)
    }

    private fun forget(g: Guest) {
        g.removed = true
        guests.remove(g.id)
        g.token?.let(tokens::remove)
        g.mediaSockets.forEach { runCatching { it.close() } }
        g.mediaSockets.clear()
        publishMembers(); publishRequests()
    }

    override fun broadcast(state: RoomState) {
        lastState = state
        val m = state.toJson()
        guests.values.forEach { g -> if (g.token != null && !g.removed) g.control?.send(m) }
    }

    /** Approved guests that resumed within the window stay; silent ones are dropped. */
    override fun expireSilent(maxSilenceMs: Long) {
        val now = clock()
        guests.values.filter { it.token != null && it.control == null && now - it.lastSeen > maxSilenceMs }.forEach(::forget)
    }

    override fun stop() {
        running = false
        val end = PartyProtocol.msg(PartyProtocol.END)
        guests.values.forEach { g -> g.control?.finish(end); g.mediaSockets.forEach { runCatching { it.close() } } }
        guests.clear(); tokens.clear()
        runCatching { server?.close() }
        server = null
    }

    fun members(): List<Member> = guests.values.filter { it.token != null && !it.removed }.map { Member(it.id, it.name, it.avatar, false) }
    fun connected(guestId: String) = guests[guestId]?.control != null

    private fun publishRequests() = listener.onJoinRequests(guests.values.filter { it.token == null && !it.removed && it.control != null }.map { JoinRequest(it.id, it.name, it.avatar, it.code) })
    private fun publishMembers() {
        val list = members()
        listener.onMembers(list)
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("avatar", it.avatar ?: "").put("online", connected(it.id))) }
        val m = PartyProtocol.msg(PartyProtocol.MEMBERS) { put("members", arr) }
        guests.values.forEach { g -> if (g.token != null && !g.removed) g.control?.send(m) }
    }

    private fun serveRange(s: SSLSocket, req: JSONObject) {
        val g = tokens[req.optString("tok")]
        val out = BufferedOutputStream(s.outputStream, PartyProtocol.CHUNK)
        fun fail(err: String) { PartyProtocol.write(out, JSONObject().put("ok", false).put("err", err)); s.close() }
        if (g == null || g.removed) return fail("auth")
        val reader = media.open(req.optString("item"), req.optInt("gen", -1)) ?: return fail("gone")
        reader.use {
            val total = it.length
            val pos = req.optLong("pos", -1)
            if (pos < 0 || (total >= 0 && pos > total)) return fail("range")
            val asked = req.optLong("len", -1)
            val n = if (asked < 0) total - pos else minOf(asked, total - pos)
            // Bound concurrent transfers per guest; the oldest stops first.
            if (g.mediaSockets.size >= 4) g.mediaSockets.firstOrNull()?.let { old -> g.mediaSockets.remove(old); runCatching { old.close() } }
            g.mediaSockets.add(s)
            try {
                PartyProtocol.write(out, JSONObject().put("ok", true).put("total", total).put("len", n))
                val buf = ByteArray(PartyProtocol.CHUNK)
                var p = pos; var left = n
                while (left > 0 && !g.removed && running) {
                    val r = it.read(p, buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (r <= 0) break
                    out.write(buf, 0, r)
                    p += r; left -= r
                }
                out.flush()
            } catch (_: SocketException) {
            } finally { g.mediaSockets.remove(s); runCatching { s.close() } }
        }
    }

    companion object {
        private const val MAX_THREADS = 40
        private val POISON = JSONObject()
    }
}
