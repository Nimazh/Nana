package app.Nana.party

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** An answer from the party service. [code] is its fixed error id, or "network" / "sign_in_required". */
class OnlineError(val code: String, val http: Int = 0) : IOException(code)

/**
 * The Nana Party service (rooms, invite codes, connection set-up). It never sees the song or its name. [token] returns
 * the current Firebase ID token, is called off the main thread, and nothing here stores or logs it.
 */
class OnlineApi(private val baseUrl: String, private val token: (refresh: Boolean) -> String?, client: OkHttpClient = defaultClient()) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    data class Room(val id: String, val tag: String, val code: String?, val member: Boolean)
    data class Relay(val servers: List<IceServerInfo>, val refreshInMs: Long)

    private fun auth(refresh: Boolean) = token(refresh) ?: throw OnlineError("sign_in_required", 401)

    private fun post(action: String, body: JSONObject): JSONObject {
        for (attempt in 0..1) {
            val request = Request.Builder().url("$baseUrl/v1/$action").header("Authorization", "Bearer " + auth(attempt > 0))
                .post(body.toString().toRequestBody(JSON)).build()
            val (status, text) = try { http.newCall(request).execute().use { it.code to (it.body?.string() ?: "") } }
            catch (e: IOException) { throw OnlineError("network") }
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (status == 200 && json != null) return json
            val error = json?.optString("error")?.ifBlank { null } ?: "service_$status"
            if (status == 401 && attempt == 0) continue // an expired token: refresh it once
            throw OnlineError(error, status)
        }
        throw OnlineError("sign_in_required", 401)
    }

    fun create(alias: String): Room = post("create", JSONObject().put("alias", alias)).let { Room(it.getString("room"), it.getString("tag"), it.getString("code"), true) }
    fun join(code: String, alias: String): Room = post("join", JSONObject().put("code", code).put("alias", alias))
        .let { Room(it.getString("room"), it.getString("tag"), null, it.optString("status") == "member") }
    fun leave(room: String) { post("leave", JSONObject().put("room", room)) }
    fun relay(room: String): Relay {
        val o = post("turn", JSONObject().put("room", room))
        val a = o.getJSONArray("iceServers")
        return Relay(List(a.length()) { i ->
            val s = a.getJSONObject(i); val u = s.getJSONArray("urls")
            IceServerInfo(List(u.length()) { u.getString(it) }, s.optString("username").ifBlank { null }, s.optString("credential").ifBlank { null })
        }, o.getLong("refreshInMs"))
    }

    interface SocketListener {
        fun onOpen()
        fun onMessage(m: JSONObject)
        /** [http]: status of a refused upgrade (401, 403, 404, 503), 0 when the network failed or the socket closed. */
        fun onDown(http: Int, code: String?)
    }

    fun socket(room: String, refresh: Boolean, l: SocketListener): WebSocket {
        val request = Request.Builder().url("$baseUrl/v1/ws/$room").header("Authorization", "Bearer " + auth(refresh)).build()
        return http.newWebSocket(request, object : WebSocketListener() {
            private var down = false
            private fun down(http: Int, code: String?) { if (!down) { down = true; l.onDown(http, code) } }
            override fun onOpen(webSocket: WebSocket, response: Response) = l.onOpen()
            override fun onMessage(webSocket: WebSocket, text: String) { runCatching { JSONObject(text) }.getOrNull()?.let(l::onMessage) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); down(0, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = down(0, null)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val status = response?.code ?: 0
                val code = runCatching { response?.body?.string()?.let { JSONObject(it).optString("error") } }.getOrNull()?.ifBlank { null }
                down(if (status == 101) 0 else status, code)
            }
        })
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()
        private const val ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
        /** Accepts what people type: lower case, spaces, a dash, Persian or Arabic digits. Null if it can't be a code. */
        fun normalizeCode(s: String): String? {
            val c = s.map { ch -> when (ch) { in '۰'..'۹' -> '0' + (ch - '۰'); in '٠'..'٩' -> '0' + (ch - '٠'); else -> ch } }
                .filter { it.isLetterOrDigit() }.joinToString("").uppercase(java.util.Locale.ROOT)
            return c.takeIf { it.length == 8 && it.all(ALPHABET::contains) }
        }
        fun displayCode(c: String) = if (c.length == 8) c.substring(0, 4) + "-" + c.substring(4) else c
    }
}
