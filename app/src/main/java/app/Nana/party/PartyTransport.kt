package app.Nana.party

import java.io.Closeable
import java.io.IOException

/**
 * What Local (TLS over the LAN) and Online (WebRTC data channels) have in common. The coordinator, clock, drift
 * correction, session guard and [PartyDataSource] only ever see these types.
 */
interface PartyMediaStream : Closeable {
    /** Bytes this stream will deliver from the requested position. */
    val length: Long
    /** Blocks until some bytes arrive. -1 = the host stopped before [length] bytes. */
    @Throws(IOException::class) fun read(buffer: ByteArray, offset: Int, length: Int): Int
}

/** The host answered and refused: "auth", "gone" or "range". Anything else is a plain IOException (network). */
class PartyMediaRefused(val reason: String) : IOException("Nana Party: $reason")

fun interface PartyMediaOpener {
    /** [length] -1 = to the end. Only the song shared now, by its opaque id and generation. */
    @Throws(IOException::class) fun open(itemId: String, generation: Int, position: Long, length: Long): PartyMediaStream
}

interface PartyHostListener {
    fun onJoinRequests(requests: List<JoinRequest>)
    fun onMembers(members: List<Member>)
    fun onLog(message: String) {}
}

interface PartyHostTransport {
    fun approve(guestId: String)
    fun deny(guestId: String)
    fun remove(guestId: String)
    fun broadcast(state: RoomState)
    /** Drops approved guests that have been silent too long (Local; Online leaves this to the room service). */
    fun expireSilent(maxSilenceMs: Long = 45_000) {}
    fun stop()
}

interface PartyGuestListener {
    fun onVerificationCode(code: String)
    fun onWelcome(link: PartyMediaOpener)
    fun onState(state: RoomState)
    fun onMembers(members: List<Member>)
    fun onClockSample()
    /** Final. Local: denied, removed, ended, full, busy, version, expired, unreachable, identity, host_lost, dropped. Online adds [OnlineError] codes. */
    fun onClosed(reason: String)
    fun onReconnecting()
    fun onReconnected() {}
}

interface PartyGuestTransport {
    val clockEstimator: ClockEstimator
    fun connect()
    fun close()
}
