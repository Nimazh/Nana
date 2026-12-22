package app.Nana.party

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.OutputStream
import javax.net.ssl.SSLSocket

/** Everything a guest's media requests need. The token is revoked by the host on removal or when the party ends. */
data class MediaLink(val host: String, val port: Int, val fingerprint: ByteArray, val token: String)

/**
 * Local Party guest: one TLS control connection to the host (pinned after the first handshake), clock pings, room
 * state, and automatic resume with the session token after a network blip.
 */
class LocalPartyGuest(
    val host: String,
    val port: Int,
    private val expectedFingerprint: ByteArray?,
    private val name: String,
    private val avatar: String?,
    private val listener: Listener,
    private val clock: () -> Long,
) {
    interface Listener {
        fun onVerificationCode(code: String)
        fun onWelcome(link: MediaLink)
        fun onState(state: RoomState)
        fun onMembers(members: List<Member>)
        fun onClockSample()
        /** [reason]: denied, removed, ended, full, busy, version, expired, unreachable, identity. Final. */
        fun onClosed(reason: String)
        /** Lost the control connection; trying to resume. */
        fun onReconnecting()
        fun onReconnected() {}
    }

    val clockEstimator = ClockEstimator()
    @Volatile private var socket: SSLSocket? = null
    @Volatile private var out: OutputStream? = null
    @Volatile private var closed = false
    @Volatile private var fingerprint: ByteArray? = expectedFingerprint
    @Volatile private var token: String? = null
    private var pingId = 0L

    fun connect() { Thread({ run() }, "party-guest").apply { isDaemon = true; start() } }

    private fun run() {
        var finalReason: String? = null
        var everConnected = false
        var lostAt = 0L
        while (!closed) {
            try {
                val s = PartyTls.connect(host, port, fingerprint) { fp -> if (fingerprint == null) fingerprint = fp }
                s.soTimeout = 12_000
                socket = s
                val o = BufferedOutputStream(s.outputStream)
                out = o
                val input = BufferedInputStream(s.inputStream)
                val t = token
                if (t == null) {
                    val nonce = java.security.SecureRandom().let { r -> ByteArray(16).also(r::nextBytes) }
                    listener.onVerificationCode(PartyProtocol.verificationCode(fingerprint!!, nonce))
                    send(PartyProtocol.msg(PartyProtocol.HELLO) { put("name", name); avatar?.let { put("avatar", it) }; put("nonce", PartyProtocol.b64(nonce)) })
                } else {
                    send(PartyProtocol.msg(PartyProtocol.RESUME) { put("token", t) })
                }
                if (everConnected) listener.onReconnected()
                everConnected = true; lostAt = 0L
                val pinger = Thread({ pingLoop(s) }, "party-ping").apply { isDaemon = true; start() }
                try {
                    while (!closed) {
                        val m = PartyProtocol.readJson(input) ?: break
                        finalReason = handle(m)
                        if (finalReason != null) break
                    }
                } finally { pinger.interrupt(); runCatching { s.close() } }
            } catch (e: javax.net.ssl.SSLHandshakeException) {
                if (e.message?.contains("identity") == true || e.cause is java.security.cert.CertificateException) finalReason = "identity"
            } catch (_: Exception) { }
            if (closed || finalReason != null) break
            // Not yet admitted: nothing to resume. Admitted: retry with the token for up to 30 s.
            if (token == null) { finalReason = if (everConnected) "dropped" else "unreachable"; break }
            if (lostAt == 0L) { lostAt = clock(); clockEstimator.reset(); listener.onReconnecting() }
            if (clock() - lostAt > 30_000) { finalReason = "host_lost"; break }
            try { Thread.sleep(1_500) } catch (_: InterruptedException) { break }
        }
        if (!closed) { closed = true; listener.onClosed(finalReason ?: "ended") }
    }

    private fun handle(m: JSONObject): String? {
        when (m.optString("t")) {
            PartyProtocol.WELCOME -> {
                val t = m.getString("token")
                token = t
                listener.onWelcome(MediaLink(host, port, fingerprint!!, t))
            }
            PartyProtocol.PENDING -> {}
            PartyProtocol.STATE -> listener.onState(RoomState.from(m))
            PartyProtocol.PONG -> if (clockEstimator.add(m.optLong("t0"), m.optLong("th"), clock()) != null) listener.onClockSample()
            PartyProtocol.MEMBERS -> {
                val a = m.optJSONArray("members")
                listener.onMembers(List(a?.length() ?: 0) { i -> a!!.getJSONObject(i).let { Member(it.getString("id"), it.optString("name"), it.optString("avatar").ifBlank { null }, false) } })
            }
            PartyProtocol.DENIED -> return m.optString("reason", "denied").let { if (it == "host") "denied" else it }
            PartyProtocol.REMOVED -> return "removed"
            PartyProtocol.END -> return "ended"
        }
        return null
    }

    private fun pingLoop(s: SSLSocket) {
        var n = 0
        try {
            while (!closed && !s.isClosed) {
                send(PartyProtocol.msg(PartyProtocol.PING) { put("id", ++pingId); put("t0", clock()) })
                Thread.sleep(if (n++ < 8) 150 else 2_000)
            }
        } catch (_: Exception) { }
    }

    @Synchronized private fun send(m: JSONObject) { out?.let { PartyProtocol.write(it, m) } }

    fun close() {
        if (closed) return
        closed = true
        runCatching { send(PartyProtocol.msg(PartyProtocol.BYE)) }
        runCatching { socket?.close() }
    }
}
