package app.Nana.party

import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import android.util.Base64

/**
 * Nana Party wire protocol, version 1. Both Local (TLS over the LAN) and, later, Online use the same messages:
 * one JSON object per line on the control connection; media connections send one JSON request line and receive one
 * JSON header line followed by raw bytes. Times are milliseconds on the HOST's monotonic clock (elapsedRealtime).
 */
object PartyProtocol {
    const val VERSION = 1
    const val MAX_LINE = 16 * 1024
    const val MAX_PARTICIPANTS = 5 // host included
    const val MAX_GUESTS = MAX_PARTICIPANTS - 1
    const val CHUNK = 16 * 1024
    const val SERVICE_TYPE = "_nanaparty._tcp."
    const val SCHEME = "nanaparty"

    // control: guest -> host
    const val HELLO = "hello"; const val RESUME = "resume"; const val PING = "ping"; const val READY = "ready"; const val BYE = "bye"
    // control: host -> guest
    const val PENDING = "pending"; const val WELCOME = "welcome"; const val DENIED = "denied"; const val PONG = "pong"
    const val STATE = "state"; const val MEMBERS = "members"; const val REMOVED = "removed"; const val END = "end"
    // media
    const val RANGE = "range"

    private val rng = SecureRandom()
    fun randomId(bytes: Int = 12): String = b64(ByteArray(bytes).also(rng::nextBytes))
    fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    fun unb64(s: String): ByteArray = Base64.decode(s, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    fun sha256(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run { parts.forEach(::update); digest() }

    /**
     * Short authentication string both phones show before the host admits a guest. It binds the host certificate the
     * guest actually saw to the guest's nonce, so a machine in the middle (different certificate) shows other digits.
     */
    fun verificationCode(certFingerprint: ByteArray, guestNonce: ByteArray): String {
        val h = sha256("nana-party-sas-v1".toByteArray(), certFingerprint, guestNonce)
        val v = ((h[0].toLong() and 0xff) shl 24 or ((h[1].toLong() and 0xff) shl 16) or ((h[2].toLong() and 0xff) shl 8) or (h[3].toLong() and 0xff)) % 1_000_000
        val s = v.toString().padStart(6, '0')
        return s.substring(0, 3) + " " + s.substring(3)
    }

    fun msg(type: String, build: JSONObject.() -> Unit = {}): JSONObject = JSONObject().put("t", type).put("v", VERSION).apply(build)

    /** Reads one '\n'-terminated UTF-8 line of at most [MAX_LINE] bytes, without buffering past it. */
    fun readLine(input: InputStream, max: Int = MAX_LINE): String? {
        val buf = java.io.ByteArrayOutputStream(256)
        while (true) {
            val b = input.read()
            if (b == -1) { if (buf.size() == 0) return null; throw EOFException("truncated line") }
            if (b == '\n'.code) return buf.toString("UTF-8")
            if (buf.size() >= max) throw IOException("line too long")
            buf.write(b)
        }
    }

    fun readJson(input: InputStream): JSONObject? = readLine(input)?.let { JSONObject(it) }

    fun write(out: OutputStream, o: JSONObject) {
        out.write((o.toString() + "\n").toByteArray(Charsets.UTF_8))
        out.flush()
    }
}

/** Only these items are ever shared, by opaque ID; the host's URI, path and file name never leave the device. */
data class PartyItem(
    val id: String,
    val generation: Int,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val mime: String,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("gen", generation).put("title", title).put("artist", artist)
        .put("dur", durationMs).put("mime", mime)
    companion object {
        fun from(o: JSONObject?): PartyItem? = o?.let {
            PartyItem(it.getString("id"), it.getInt("gen"), it.optString("title"), it.optString("artist"), it.optLong("dur"), it.optString("mime"))
        }
    }
}

/**
 * The room's authoritative timeline. While [playing], the shared position at host time T >= [anchorHostMs] is
 * anchorPositionMs + (T - anchorHostMs); before [anchorHostMs] (a scheduled start) nobody plays yet.
 */
data class RoomState(
    val epoch: String,
    val revision: Long,
    val item: PartyItem?,
    val playing: Boolean,
    val anchorPositionMs: Long,
    val anchorHostMs: Long,
    val ended: Boolean = false,
) {
    fun toJson(): JSONObject = PartyProtocol.msg(PartyProtocol.STATE) {
        put("epoch", epoch); put("rev", revision); item?.let { put("item", it.toJson()) }
        put("playing", playing); put("pos", anchorPositionMs); put("at", anchorHostMs); put("ended", ended)
    }
    companion object {
        fun from(o: JSONObject) = RoomState(
            o.getString("epoch"), o.getLong("rev"), PartyItem.from(o.optJSONObject("item")), o.getBoolean("playing"),
            o.getLong("pos"), o.getLong("at"), o.optBoolean("ended"),
        )
    }
}

data class Member(val id: String, val name: String, val avatar: String?, val host: Boolean, val connected: Boolean = true)

/** Uri for a remote item: nanaparty://item/<id>?g=<generation>. Never contains a host path. */
object PartyIds {
    const val PREFIX = "party:"
    fun isParty(mediaId: String?): Boolean = mediaId?.startsWith(PREFIX) == true
    fun mediaId(item: PartyItem) = PREFIX + item.id
    fun uri(item: PartyItem): android.net.Uri = android.net.Uri.parse("${PartyProtocol.SCHEME}://item/${item.id}?g=${item.generation}")
}
