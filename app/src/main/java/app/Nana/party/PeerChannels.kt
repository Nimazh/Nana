package app.Nana.party

import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer

/** One reliable, ordered data channel. Implemented by WebRTC in the app; tests use an in-memory pair. */
interface PeerChannel {
    interface Listener {
        /** [atMs]: when the bytes arrived, on this phone's clock (taken before any queueing, for clock sync). */
        fun onText(text: String, atMs: Long) {}
        fun onBinary(bytes: ByteArray) {}
        fun onClosed() {}
    }
    /** Messages that arrive before a listener is set are kept and delivered in order. */
    fun setListener(l: Listener)
    /** Bytes accepted by [send] but not yet handed to the network. */
    val bufferedAmount: Long
    /** False when the channel is closed or its buffer is full. */
    fun send(text: String): Boolean
    fun send(bytes: ByteArray): Boolean
    fun close()
}

data class IceServerInfo(val urls: List<String>, val username: String? = null, val credential: String? = null)
data class IceInfo(val candidate: String, val mid: String, val line: Int)
enum class PeerState { CONNECTED, DISCONNECTED, FAILED }

/** One connection attempt between the host and one guest. Callbacks may come from any thread. */
interface PeerEndpoint {
    fun offer(restart: Boolean)
    fun acceptOffer(sdp: String)
    fun acceptAnswer(sdp: String)
    fun addIce(ice: IceInfo)
    fun setIceServers(servers: List<IceServerInfo>)
    fun close()
}

interface PeerListener {
    fun onDescription(kind: String, sdp: String)
    fun onIce(ice: IceInfo)
    /** Both channels are open: [control] carries the party protocol, [media] carries song bytes. */
    fun onChannels(control: PeerChannel, media: PeerChannel)
    fun onState(state: PeerState)
    /** True when the connection currently runs through a relay instead of directly between the phones. */
    fun onRoute(relayed: Boolean) {}
    fun onError(message: String) {}
}

fun interface PeerFactory { fun create(servers: List<IceServerInfo>, listener: PeerListener): PeerEndpoint }

/**
 * Song bytes over the media channel. Requests and headers are JSON text; song data is binary: 4 bytes stream number
 * and up to 16 KiB - 4 bytes of the file. The guest confirms what it has consumed ("ack") and the host never has more
 * than [WINDOW] unconfirmed bytes in flight per stream, so a full player buffer stops the host instead of filling memory.
 */
object ChannelMedia {
    const val MESSAGE = 16 * 1024
    const val PAYLOAD = MESSAGE - 4
    const val WINDOW = 256L * 1024
    const val ACK_EVERY = 64L * 1024
    /** Pause sending above this many buffered bytes and resume below the low mark, so control messages stay quick. */
    const val HIGH_WATER = 192L * 1024
    const val LOW_WATER = 64L * 1024
    const val MAX_STREAMS = 4
}

/** Host side: serves ranges of the one shared song to one guest from its own thread; a slow guest only slows itself. */
class ChannelMediaServer(private val channel: PeerChannel, private val source: PartyMediaSource) : PeerChannel.Listener {
    private class Out(val id: Int, val reader: MediaReader, var position: Long, var left: Long) { var sent = 0L; var acked = 0L }
    private val lock = Object()
    private val opens = ArrayDeque<JSONObject>()
    private val streams = LinkedHashMap<Int, Out>()
    private var stopped = false
    @Volatile var maxInFlight = 0L; private set
    @Volatile var maxBuffered = 0L; private set
    private val thread = Thread({ run() }, "party-media-out").apply { isDaemon = true; start() }

    init { channel.setListener(this) }

    override fun onText(text: String, atMs: Long) {
        val m = runCatching { JSONObject(text) }.getOrNull() ?: return
        synchronized(lock) {
            when (m.optString("t")) {
                "open" -> if (opens.size < 16) opens.addLast(m)
                "ack" -> streams[m.optInt("s")]?.let { it.acked = maxOf(it.acked, minOf(m.optLong("n"), it.sent)) }
                "close" -> { val id = m.optInt("s"); opens.removeAll { it.optInt("s") == id }; streams.remove(id)?.let { runCatching { it.reader.close() } } }
            }
            lock.notifyAll()
        }
    }
    override fun onClosed() = stop()

    private fun open(m: JSONObject) {
        val id = m.optInt("s")
        fun fail(why: String) { channel.send(JSONObject().put("t", "head").put("s", id).put("ok", false).put("err", why).toString()) }
        val reader = source.open(m.optString("item"), m.optInt("gen", -1)) ?: return fail("gone")
        val total = reader.length; val pos = m.optLong("pos", -1); val asked = m.optLong("len", -1)
        if (total < 0 || pos < 0 || pos > total) { reader.close(); return fail("range") }
        val n = if (asked < 0) total - pos else minOf(asked, total - pos)
        val oldest = synchronized(lock) {
            streams[id] = Out(id, reader, pos, n)
            if (streams.size > ChannelMedia.MAX_STREAMS) streams.remove(streams.keys.first()) else null
        }
        oldest?.let { runCatching { it.reader.close() }; abort(it.id) }
        channel.send(JSONObject().put("t", "head").put("s", id).put("ok", true).put("total", total).put("len", n).toString())
    }
    private fun abort(id: Int) { channel.send(JSONObject().put("t", "abort").put("s", id).toString()) }

    private fun run() {
        val buf = ByteArray(ChannelMedia.MESSAGE)
        var last = -1
        try {
            while (true) {
                var request: JSONObject? = null
                var out: Out? = null
                synchronized(lock) {
                    while (!stopped) {
                        request = opens.removeFirstOrNull()
                        if (request != null) break
                        // Round robin over streams that still have data and window left.
                        val ready = streams.values.filter { it.left > 0 && it.sent - it.acked < ChannelMedia.WINDOW }
                        out = ready.firstOrNull { it.id > last } ?: ready.firstOrNull()
                        if (out != null) break
                        lock.wait()
                    }
                    if (stopped) return
                }
                request?.let { open(it) }
                val o = out ?: continue
                last = o.id
                val buffered = channel.bufferedAmount
                maxBuffered = maxOf(maxBuffered, buffered)
                if (buffered > ChannelMedia.HIGH_WATER) {
                    while (channel.bufferedAmount > ChannelMedia.LOW_WATER) synchronized(lock) { if (stopped) return; lock.wait(15) }
                    continue // a new request (a seek) may have arrived meanwhile
                }
                val want = minOf(ChannelMedia.PAYLOAD.toLong(), o.left, ChannelMedia.WINDOW - (o.sent - o.acked)).toInt()
                val n = try { o.reader.read(o.position, buf, 4, want) } catch (_: Exception) { -1 }
                if (n <= 0) { if (synchronized(lock) { streams.remove(o.id) } != null) { runCatching { o.reader.close() }; abort(o.id) }; continue }
                ByteBuffer.wrap(buf).putInt(o.id)
                if (!channel.send(buf.copyOf(n + 4))) return
                synchronized(lock) {
                    o.position += n; o.left -= n; o.sent += n
                    maxInFlight = maxOf(maxInFlight, o.sent - o.acked)
                    if (o.left == 0L) streams.remove(o.id)?.let { runCatching { it.reader.close() } }
                }
            }
        } catch (_: InterruptedException) {
        } finally { stop() }
    }

    fun stop() {
        synchronized(lock) {
            stopped = true
            streams.values.forEach { runCatching { it.reader.close() } }
            streams.clear(); opens.clear()
            lock.notifyAll()
        }
    }
}

/**
 * Guest side. Outlives a single connection: while the phones reconnect, open() waits briefly for the next channel and
 * running reads fail so Media3 retries from the same byte.
 */
class ChannelMediaClient(private val attachWaitMs: Long = 12_000, private val readTimeoutMs: Long = 20_000) : PartyMediaOpener {
    private val lock = Object()
    private var channel: PeerChannel? = null
    private var closed = false
    private var nextId = 1
    private val streams = HashMap<Int, In>()

    private inner class In(val id: Int, val ch: PeerChannel) : PartyMediaStream {
        var head: JSONObject? = null
        val chunks = ArrayDeque<ByteArray>()
        var offset = 4
        var queued = 0L; var received = 0L; var consumed = 0L; var acked = 0L
        var ended: IOException? = null
        override var length = 0L

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            var ack = 0L
            val n: Int
            synchronized(lock) {
                await(readTimeoutMs, "no data") { chunks.isNotEmpty() || ended != null }
                val c = chunks.firstOrNull() ?: throw ended!!
                n = minOf(length, c.size - this.offset)
                System.arraycopy(c, this.offset, buffer, offset, n)
                this.offset += n; consumed += n; queued -= n
                if (this.offset == c.size) { chunks.removeFirst(); this.offset = 4 }
                if (consumed - acked >= ChannelMedia.ACK_EVERY) { acked = consumed; ack = consumed }
            }
            if (ack > 0) ch.send(JSONObject().put("t", "ack").put("s", id).put("n", ack).toString())
            return n
        }
        override fun close() {
            val known = synchronized(lock) { chunks.clear(); streams.remove(id) != null }
            if (known && received < length) ch.send(JSONObject().put("t", "close").put("s", id).toString())
        }
    }

    /** Must hold [lock]. */
    private fun await(ms: Long, what: String, done: () -> Boolean) {
        val until = System.nanoTime() + ms * 1_000_000
        while (!done()) {
            val left = (until - System.nanoTime()) / 1_000_000
            if (left <= 0) throw IOException("Nana Party: $what")
            try { lock.wait(left) } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException() }
        }
    }

    override fun open(itemId: String, generation: Int, position: Long, length: Long): PartyMediaStream {
        val s = synchronized(lock) {
            await(attachWaitMs, "not connected") { channel != null || closed }
            if (closed) throw IOException("Nana Party: left")
            In(nextId++, channel!!).also { streams[it.id] = it }
        }
        try {
            val sent = s.ch.send(JSONObject().put("t", "open").put("s", s.id).put("item", itemId).put("gen", generation).put("pos", position).put("len", length).toString())
            if (!sent) throw IOException("Nana Party: channel closed")
            synchronized(lock) {
                await(readTimeoutMs, "no answer") { s.head != null || s.ended != null }
                val h = s.head ?: throw s.ended!!
                if (!h.optBoolean("ok")) throw PartyMediaRefused(h.optString("err"))
                s.length = h.getLong("len")
            }
            return s
        } catch (e: IOException) { s.close(); throw e }
    }

    fun attach(ch: PeerChannel) {
        detach()
        ch.setListener(object : PeerChannel.Listener {
            override fun onText(text: String, atMs: Long) {
                val m = runCatching { JSONObject(text) }.getOrNull() ?: return
                synchronized(lock) {
                    val s = streams[m.optInt("s")] ?: return
                    when (m.optString("t")) { "head" -> s.head = m; "abort" -> s.ended = EOFException("host stopped the transfer") }
                    lock.notifyAll()
                }
            }
            override fun onBinary(bytes: ByteArray) {
                if (bytes.size <= 4) return
                synchronized(lock) {
                    val s = streams[ByteBuffer.wrap(bytes).int] ?: return
                    s.received += bytes.size - 4; s.queued += bytes.size - 4
                    // A host that ignores the window cannot fill this phone's memory.
                    if (s.queued > ChannelMedia.WINDOW * 2) { s.chunks.clear(); s.ended = IOException("host sent too much") } else if (s.ended == null) s.chunks.addLast(bytes)
                    lock.notifyAll()
                }
            }
            override fun onClosed() { detach(ch) }
        })
        synchronized(lock) { channel = ch; lock.notifyAll() }
    }

    fun detach(only: PeerChannel? = null) = synchronized(lock) {
        val gone = channel
        if (gone != null && (only == null || only === gone)) {
            channel = null
            streams.values.forEach { if (it.ended == null) it.ended = IOException("Nana Party: reconnecting") }
            lock.notifyAll()
        }
    }

    fun close() { synchronized(lock) { closed = true }; detach(); synchronized(lock) { lock.notifyAll() } }
}
