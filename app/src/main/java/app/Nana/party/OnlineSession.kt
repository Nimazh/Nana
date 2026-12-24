package app.Nana.party

import okhttp3.WebSocket
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Timings of an online party; tests shorten them. */
data class OnlineTiming(
    val attemptMs: Long = 15_000, val retryMs: Long = 25_000, val blipMs: Long = 2_500, val restartWaitMs: Long = 12_000,
    val guestLostMs: Long = 4_000, val graceMs: Long = 60_000, val renewMs: Long = 6_000, val backoffMs: Long = 1_000,
)

/**
 * What host and guest share: one event thread, the signaling socket (reconnects by itself; losing it does not stop
 * music that already flows directly between the phones), relay credentials and their renewal.
 */
abstract class OnlineSession(
    protected val api: OnlineApi,
    private val peerFactory: () -> PeerFactory,
    protected val timing: OnlineTiming,
    private val log: (String) -> Unit,
) {
    private val loop = ScheduledThreadPoolExecutor(1) { r -> Thread(r, "party-online").apply { isDaemon = true } }.apply {
        removeOnCancelPolicy = true; executeExistingDelayedTasksAfterShutdownPolicy = false
    }
    private val io: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "party-api").apply { isDaemon = true } }
    protected val peers: PeerFactory by lazy(peerFactory)
    protected var room: String? = null
    protected var finished = false; private set
    private var socket: WebSocket? = null
    private var socketNo = 0
    protected var signaling = false; private set
    private var failures = 0
    private val outbox = ArrayList<JSONObject>()

    protected fun post(f: () -> Unit) { runCatching { loop.execute { if (!finished) runSafely(f) } } }
    protected fun after(ms: Long, f: () -> Unit): ScheduledFuture<*>? = runCatching { loop.schedule({ if (!finished) runSafely(f) }, ms, TimeUnit.MILLISECONDS) }.getOrNull()
    private fun runSafely(f: () -> Unit) { try { f() } catch (e: Throwable) { log("online: ${e.javaClass.simpleName}"); if (e is LinkageError) finish("unsupported") } }
    /** Runs a blocking service call off the event thread and continues on it. */
    protected fun <T> call(work: () -> T, done: (Result<T>) -> Unit) { runCatching { io.execute { val r = runCatching(work); post { done(r) } } } }
    protected fun note(s: String) = log("online: $s")

    // ---- signaling socket
    protected fun openSocket(refresh: Boolean = false) {
        val id = room ?: return
        val n = ++socketNo
        call({
            api.socket(id, refresh, object : OnlineApi.SocketListener {
                override fun onOpen() = post { if (n == socketNo) { signaling = true; failures = 0; outbox.toList().also { outbox.clear() }.forEach(::sendNow); onSignaling(true) } }
                override fun onMessage(m: JSONObject) = post { if (n == socketNo) route(m) }
                override fun onDown(http: Int, code: String?) = post { if (n == socketNo) down(http, code) }
            })
        }) { r -> r.onSuccess { if (n == socketNo) socket = it else it.cancel() }.onFailure { down(0, (it as? OnlineError)?.takeIf { e -> e.http == 401 }?.code) } }
    }
    private fun down(http: Int, code: String?) {
        socketNo++; socket = null
        if (signaling) { signaling = false; onSignaling(false) }
        when {
            code == "sign_in_required" -> return finish("sign_in_required")
            http == 404 -> return finish("ended")
            http == 403 -> return finish(if (code == "private_beta") code else "not_member")
            http == 503 && code == "online_disabled" -> return finish("online_disabled")
        }
        failures++
        after(minOf(timing.backoffMs shl minOf(failures - 1, 3), 10_000L)) { if (socket == null && !signaling) openSocket(refresh = http == 401) }
    }
    private fun route(m: JSONObject) {
        when (m.optString("t")) {
            "room" -> onRoom(m)
            "signal" -> onSignal(m.optString("from"), m.optInt("epoch"), m.optString("kind"), m)
            // "replaced": this account opened the party on another phone (or this phone's older socket was still there).
            "closed" -> finish(m.optString("reason", "ended"))
            "error" -> note("service: ${m.optString("error")} (${m.optString("ref")})")
        }
    }
    private fun sendNow(m: JSONObject) = socket?.send(m.toString()) == true
    /** Room commands wait for the socket if it is reconnecting; signals never do (they would be stale). */
    protected fun command(type: String, tag: String? = null) {
        val m = JSONObject().put("t", type).apply { tag?.let { put("tag", it) } }
        if (!signaling || !sendNow(m)) outbox.add(m)
    }
    protected fun signal(to: String?, epoch: Int, kind: String, data: Any? = null) {
        if (signaling) sendNow(JSONObject().put("t", "signal").put("epoch", epoch).put("kind", kind).apply { to?.let { put("to", it) }; data?.let { put("data", it) } })
    }
    protected fun JSONObject.ice(): IceInfo? = optJSONObject("data")?.let { IceInfo(it.optString("candidate"), it.optString("mid"), it.optInt("line")) }
    protected fun IceInfo.json() = JSONObject().put("candidate", candidate).put("mid", mid).put("line", line)

    protected abstract fun onSignaling(up: Boolean)
    protected abstract fun onRoom(m: JSONObject)
    protected abstract fun onSignal(from: String, epoch: Int, kind: String, m: JSONObject)
    protected abstract fun onRelayRenewed(servers: List<IceServerInfo>)
    /** Release peers and tell the app. Runs once, on the event thread. */
    protected abstract fun onFinished(reason: String)

    // ---- relay credentials: fetched once, shared by all attempts, renewed before they run out
    private var relay: List<IceServerInfo>? = null
    private var relayUntil = 0L
    private var fetching = false
    private val waiting = ArrayList<(List<IceServerInfo>) -> Unit>()
    protected fun withRelay(then: (List<IceServerInfo>) -> Unit) {
        relay?.takeIf { System.nanoTime() / 1_000_000 < relayUntil }?.let { return then(it) }
        waiting += then
        fetchRelay(renewal = false)
    }
    private fun fetchRelay(renewal: Boolean) {
        if (fetching) return
        val id = room ?: return
        fetching = true
        call({ api.relay(id) }) { r ->
            fetching = false
            val servers = r.getOrNull()
            if (servers == null) note("relay unavailable: ${(r.exceptionOrNull() as? OnlineError)?.code ?: "error"}")
            val refresh = servers?.refreshInMs ?: 30_000L
            if (servers != null) {
                relay = servers.servers; relayUntil = System.nanoTime() / 1_000_000 + refresh
                after(refresh) { fetchRelay(renewal = true) }
                if (renewal) onRelayRenewed(servers.servers)
            } else if (renewal) after(refresh) { fetchRelay(renewal = true) }
            // Without relay access two phones can often still connect directly.
            val use = servers?.servers ?: relay ?: listOf(IceServerInfo(listOf("stun:stun.cloudflare.com:3478")))
            waiting.toList().also { waiting.clear() }.forEach { it(use) }
        }
    }

    // ---- end
    protected fun finish(reason: String) {
        if (finished) return
        finished = true
        socketNo++
        onFinished(reason)
        val s = socket; socket = null
        s?.close(1000, null)
        loop.shutdown(); io.shutdown()
    }
    /** Leaves on purpose. The service is told over the socket, or by one plain request if the socket is down. */
    protected fun leaveRoom(type: String, reason: String) {
        val id = room
        val told = signaling && sendNow(JSONObject().put("t", type))
        if (!told && id != null) runCatching { io.execute { runCatching { api.leave(id) } } }
        finish(reason)
    }
}

/** Online host: owns the room and one direct (or relayed) encrypted connection to each approved guest. */
class OnlinePartyHost(
    api: OnlineApi, peerFactory: () -> PeerFactory, private val media: PartyMediaSource, private val alias: String,
    private val listener: Listener, private val clock: () -> Long, timing: OnlineTiming = OnlineTiming(),
) : OnlineSession(api, peerFactory, timing, listener::onLog), PartyHostTransport {
    interface Listener : PartyHostListener {
        fun onOpen()
        /** [code] null: no valid code right now. [expiresInMs] counts from this call. */
        fun onInvite(code: String?, expiresInMs: Long)
        fun onSignalingChanged(up: Boolean) {}
        fun onClosed(reason: String)
    }

    private inner class Link(val tag: String) {
        var epoch = 0
        var peer: PeerEndpoint? = null
        var control: PeerChannel? = null
        var server: ChannelMediaServer? = null
        var up = false
        var tries = 0
        /** False from the moment the connection breaks until WebRTC reports it back. */
        var healthy = false
        var relayed: Boolean? = null
        var timer: ScheduledFuture<*>? = null
        var lastRestart = 0L

        fun drop() { timer?.cancel(false); timer = null; server?.stop(); server = null; control = null; peer?.close(); peer = null; up = false; healthy = false }

        fun start() {
            drop()
            val e = ++epoch
            tries++
            timer = after(if (tries <= 2) timing.attemptMs else timing.retryMs) { if (!up) retry() }
            withRelay { servers ->
                if (links[tag] !== this || epoch != e) return@withRelay
                peer = peers.create(servers, object : PeerListener {
                    private fun on(f: () -> Unit) = post { if (links[tag] === this@Link && epoch == e) f() }
                    override fun onDescription(kind: String, sdp: String) = on { signal(tag, e, kind, sdp) }
                    override fun onIce(ice: IceInfo) = on { signal(tag, e, "ice", ice.json()) }
                    override fun onChannels(control: PeerChannel, media: PeerChannel) = on { opened(control, media) }
                    override fun onState(state: PeerState) = on { state(state) }
                    override fun onRoute(relayed: Boolean) = on { this@Link.relayed = relayed; note(if (relayed) "guest via relay" else "guest direct") }
                    override fun onError(message: String) = on { note("peer: $message") }
                }).also { it.offer(restart = false) }
            }
        }
        /** Another attempt only makes sense while the guest is reachable; otherwise the next room view starts it. */
        fun retry() { if (online[tag] == true && signaling) start() else { drop(); publishMembers() } }

        private fun opened(c: PeerChannel, m: PeerChannel) {
            up = true; healthy = true; tries = 0; timer?.cancel(false); timer = null
            control = c
            server = ChannelMediaServer(m) { id, gen -> if (blocked.contains(tag)) null else media.open(id, gen) }
            c.setListener(object : PeerChannel.Listener {
                override fun onText(text: String, atMs: Long) {
                    val o = runCatching { JSONObject(text) }.getOrNull() ?: return
                    when (o.optString("t")) {
                        // Received and sent times both travel, so time spent queued here does not skew the clock.
                        PartyProtocol.PING -> post { c.send(PartyProtocol.msg(PartyProtocol.PONG) { put("id", o.optLong("id")); put("t0", o.optLong("t0")); put("th", atMs); put("ts", clock()) }.toString()) }
                        PartyProtocol.BYE -> post { if (links[tag] === this@Link) { drop(); publishMembers() } }
                    }
                }
                override fun onClosed() = post { if (links[tag] === this@Link && control === c) state(PeerState.FAILED) }
            })
            c.send(PartyProtocol.msg(PartyProtocol.WELCOME) { put("guest", tag) }.toString())
            last?.let { c.send(it.toJson().toString()) }
            publishMembers()
        }

        private fun state(s: PeerState) {
            when (s) {
                PeerState.CONNECTED -> if (up) { healthy = true; timer?.cancel(false); timer = null }
                PeerState.DISCONNECTED -> if (up) { healthy = false; if (timer == null) timer = after(timing.blipMs) { timer = null; restart() } }
                PeerState.FAILED -> if (up) { healthy = false; timer?.cancel(false); timer = null; restart() }
            }
        }
        /** Same connection, new network path. If that doesn't recover it, start over. */
        fun restart() {
            val now = System.nanoTime() / 1_000_000
            if (peer == null || !up) return
            if (now - lastRestart < 2_000 && timer != null) return
            lastRestart = now
            if (signaling) peer?.offer(restart = true)
            timer?.cancel(false)
            timer = after(timing.restartWaitMs) { timer = null; if (!healthy) { up = false; publishMembers(); retry() } }
        }
    }

    private val links = LinkedHashMap<String, Link>()
    private var online = HashMap<String, Boolean>()
    private var names = LinkedHashMap<String, String>()
    private val blocked = HashSet<String>()
    private var last: RoomState? = null
    private var self = ""

    fun start() = post {
        call({ api.create(alias) }) { r ->
            r.onSuccess { room = it.id; self = it.tag; listener.onOpen(); openSocket() }
                .onFailure { finish((it as? OnlineError)?.code ?: "network") }
        }
    }

    override fun onSignaling(up: Boolean) { listener.onSignalingChanged(up); if (up) links.values.toList().forEach { if (it.up && !it.healthy) it.restart() } }

    override fun onRoom(m: JSONObject) {
        self = m.optString("self")
        val invite = m.optJSONObject("invite")
        listener.onInvite(invite?.optString("code"), invite?.optLong("expiresInMs") ?: 0)
        fun list(key: String) = m.optJSONArray(key).let { a -> List(a?.length() ?: 0) { a!!.getJSONObject(it) } }
        listener.onJoinRequests(list("pending").map { JoinRequest(it.getString("tag"), it.optString("alias"), null, null) })
        val guests = list("members").filter { !it.optBoolean("host") && it.getString("tag") !in blocked }
        names = guests.associateTo(LinkedHashMap()) { it.getString("tag") to it.optString("alias") }
        online = guests.associateTo(HashMap()) { it.getString("tag") to it.optBoolean("online") }
        links.keys.filter { it !in names }.forEach { links.remove(it)?.drop() }
        for (tag in names.keys) {
            val l = links.getOrPut(tag) { Link(tag) }
            if (l.peer == null && l.timer == null && online[tag] == true) l.start()
        }
        publishMembers()
    }

    override fun onSignal(from: String, epoch: Int, kind: String, m: JSONObject) {
        val l = links[from] ?: return
        if (kind == "renew") { // the guest's app has no connection at all (restarted, or the offer got lost)
            if (l.up || l.timer == null || l.peer == null) l.start()
            return
        }
        if (epoch != l.epoch) return
        when (kind) {
            "answer" -> l.peer?.acceptAnswer(m.optString("data"))
            "ice" -> m.ice()?.let { l.peer?.addIce(it) }
            "restart" -> l.restart()
        }
    }

    override fun onRelayRenewed(servers: List<IceServerInfo>) = links.values.forEach { it.peer?.setIceServers(servers); if (it.up) it.restart() }

    private var shownMembers: List<Member>? = null
    private fun publishMembers() {
        val list = names.map { (tag, name) -> Member(tag, name, null, false, links[tag]?.up == true) }
        if (list == shownMembers) return
        shownMembers = list
        listener.onMembers(list)
        toAll(PartyProtocol.msg(PartyProtocol.MEMBERS) {
            put("members", org.json.JSONArray().also { a -> list.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("avatar", "").put("online", it.connected)) } })
        })
    }
    private fun toAll(m: JSONObject) { val s = m.toString(); links.values.forEach { if (it.up) it.control?.send(s) } }

    fun newInvite() = post { command("invite") }
    override fun approve(guestId: String) = post { command("approve", guestId) }
    override fun deny(guestId: String) = post { command("deny", guestId) }
    override fun remove(guestId: String) = post {
        blocked += guestId; names.remove(guestId)
        links.remove(guestId)?.let { l -> l.server?.stop(); l.control?.send(PartyProtocol.msg(PartyProtocol.REMOVED).toString()); after(400) { l.drop() } ?: l.drop() }
        command("remove", guestId)
        publishMembers()
    }
    override fun broadcast(state: RoomState) = post { last = state; toAll(state.toJson()) }

    override fun stop() = post {
        toAll(PartyProtocol.msg(PartyProtocol.END))
        // Let "ended" leave the phone before the connections close.
        after(300) { leaveRoom("end", "left") } ?: leaveRoom("end", "left")
    }

    override fun onFinished(reason: String) {
        links.values.forEach { it.drop() }; links.clear()
        listener.onClosed(reason)
    }
}

/** Online guest: asks to join with a code, waits for the host, then plays over the connection the host opens. */
class OnlinePartyGuest(
    api: OnlineApi, peerFactory: () -> PeerFactory, private val code: String, private val alias: String,
    private val listener: Listener, private val clock: () -> Long, timing: OnlineTiming = OnlineTiming(),
) : OnlineSession(api, peerFactory, timing, listener::onLog), PartyGuestTransport {
    interface Listener : PartyGuestListener {
        fun onWaiting(hostName: String)
        fun onAdmitted() {}
        fun onRoute(relayed: Boolean) {}
        fun onLog(message: String) {}
    }

    override val clockEstimator = ClockEstimator()
    private val media = ChannelMediaClient()
    private var epoch = 0
    private var peer: PeerEndpoint? = null
    private var control: PeerChannel? = null
    private var member = false
    private var welcomed = false
    private var up = false
    private var lost = false
    private var lostTimer: ScheduledFuture<*>? = null
    private var giveUp: ScheduledFuture<*>? = null
    private var renew: ScheduledFuture<*>? = null
    private var pingTimer: ScheduledFuture<*>? = null
    private var pingId = 0L
    private var lastRestart = 0L

    override fun connect() = post {
        call({ api.join(code, alias) }) { r ->
            r.onSuccess { room = it.id; openSocket() }.onFailure { finish((it as? OnlineError)?.code ?: "network") }
        }
    }

    override fun onSignaling(up: Boolean) { if (up && this.up && lostTimer != null) askRestart() }

    override fun onRoom(m: JSONObject) {
        if (m.optString("status") == "waiting") { member = false; listener.onWaiting(m.optString("hostAlias")); return }
        if (!member) { member = true; listener.onAdmitted(); if (!welcomed) startGrace() }
        if (peer == null) scheduleRenew()
    }
    private fun scheduleRenew() {
        renew?.cancel(false)
        renew = after(timing.renewMs) { if (!up) { signal(null, 1, "renew"); scheduleRenew() } }
    }

    override fun onSignal(from: String, epoch: Int, kind: String, m: JSONObject) {
        when (kind) {
            "offer" -> {
                val sdp = m.optString("data")
                if (epoch < this.epoch) return
                if (epoch == this.epoch && peer != null) { peer?.acceptOffer(sdp); return } // same connection, new network path
                begin(epoch, sdp)
            }
            "ice" -> if (epoch == this.epoch) m.ice()?.let { i -> peer?.addIce(i) ?: early.add(i) }
        }
    }
    private val early = ArrayList<IceInfo>()

    private fun begin(e: Int, sdp: String) {
        if (up) wentDown()
        up = false
        peer?.close(); peer = null; control = null
        epoch = e; early.clear()
        scheduleRenew()
        withRelay { servers ->
            if (epoch != e || peer != null) return@withRelay
            peer = peers.create(servers, object : PeerListener {
                private fun on(f: () -> Unit) = post { if (epoch == e) f() }
                override fun onDescription(kind: String, sdp: String) = on { signal(null, e, kind, sdp) }
                override fun onIce(ice: IceInfo) = on { signal(null, e, "ice", ice.json()) }
                override fun onChannels(control: PeerChannel, media: PeerChannel) = on { opened(control, media) }
                override fun onState(state: PeerState) = on { state(state) }
                override fun onRoute(relayed: Boolean) = on { listener.onRoute(relayed); note(if (relayed) "via relay" else "direct") }
                override fun onError(message: String) = on { note("peer: $message") }
            }).also { p -> p.acceptOffer(sdp); early.forEach(p::addIce); early.clear() }
        }
    }

    private fun opened(c: PeerChannel, m: PeerChannel) {
        control = c
        media.attach(m)
        clockEstimator.reset()
        c.setListener(object : PeerChannel.Listener {
            override fun onText(text: String, atMs: Long) {
                val o = runCatching { JSONObject(text) }.getOrNull() ?: return
                if (o.optString("t") == PartyProtocol.PONG) {
                    if (clockEstimator.add(o.optLong("t0"), (o.optLong("th") + o.optLong("ts")) / 2, atMs) != null) listener.onClockSample()
                } else post { if (control === c) handle(o) }
            }
            override fun onClosed() = post { if (control === c) { control = null; state(PeerState.FAILED) } }
        })
        up = true
        renew?.cancel(false); renew = null
        ping(0, c)
        cameBack()
    }

    private fun handle(o: JSONObject) {
        when (o.optString("t")) {
            PartyProtocol.WELCOME -> if (!welcomed) { welcomed = true; listener.onWelcome(media) }
            PartyProtocol.STATE -> runCatching { RoomState.from(o) }.getOrNull()?.let(listener::onState)
            PartyProtocol.MEMBERS -> o.optJSONArray("members")?.let { a ->
                listener.onMembers(List(a.length()) { i -> a.getJSONObject(i).let { Member(it.getString("id"), it.optString("name"), null, false, it.optBoolean("online", true)) } })
            }
            PartyProtocol.REMOVED -> finish("removed")
            PartyProtocol.END -> finish("ended")
        }
    }

    private fun ping(n: Int, c: PeerChannel) {
        if (control !== c) return
        c.send(PartyProtocol.msg(PartyProtocol.PING) { put("id", ++pingId); put("t0", clock()) }.toString())
        pingTimer?.cancel(false)
        pingTimer = after(if (n < 8) 150 else 2_000) { ping(n + 1, c) }
    }

    private fun state(s: PeerState) {
        when (s) {
            PeerState.CONNECTED -> if (control != null) cameBack()
            PeerState.DISCONNECTED -> wentDown()
            PeerState.FAILED -> { wentDown(); askRestart() }
        }
    }
    private fun askRestart() {
        val now = System.nanoTime() / 1_000_000
        if (now - lastRestart < 3_000) return
        lastRestart = now
        signal(null, epoch, "restart")
    }
    /** A short network change is bridged by the player's buffer; only a longer one is shown and pauses the music. */
    private fun wentDown() {
        if (!welcomed || lostTimer != null || lost) return
        lostTimer = after(timing.guestLostMs) { lostTimer = null; lost = true; up = false; listener.onReconnecting(); startGrace(); askRestart(); scheduleRenew() }
    }
    private fun cameBack() {
        lostTimer?.cancel(false); lostTimer = null
        giveUp?.cancel(false); giveUp = null
        up = true
        if (lost) { lost = false; listener.onReconnected(); control?.let { ping(0, it) } }
    }
    private fun startGrace() { giveUp?.cancel(false); giveUp = after(timing.graceMs) { leaveRoom("leave", if (welcomed) "host_lost" else "no_route") } }

    override fun onRelayRenewed(servers: List<IceServerInfo>) { peer?.setIceServers(servers); if (up) { lastRestart = 0; askRestart() } }

    override fun close() = post {
        control?.send(PartyProtocol.msg(PartyProtocol.BYE).toString())
        after(150) { leaveRoom("leave", "left") } ?: leaveRoom("leave", "left")
    }

    override fun onFinished(reason: String) {
        media.close(); peer?.close(); peer = null; control = null
        listener.onClosed(reason)
    }
}
