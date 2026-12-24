package app.Nana.party

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.Nana.data.Track
import app.Nana.diag.NanaLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.FileInputStream
import java.nio.ByteBuffer
import kotlin.math.abs

enum class PartyRole { NONE, HOST, GUEST }

/** LOCAL: same Wi-Fi or hotspot, no internet. ONLINE: any networks, needs Google sign-in. */
enum class PartyMode { LOCAL, ONLINE }

enum class PartyPhase {
    IDLE, STARTING, HOSTING, CONNECTING, AWAITING_APPROVAL, WAITING_FOR_SONG, BUFFERING, SYNCING, IN_SYNC,
    HOST_PAUSED, LOCAL_PAUSE, RECONNECTING, ENDED,
}

enum class PartyEndReason { LEFT, ENDED_BY_HOST, DENIED, REMOVED, FULL, BUSY, HOST_LOST, UNREACHABLE, IDENTITY, VERSION, PLAYER_GONE, NO_NETWORK, ERROR,
    // Online
    SIGN_IN, BAD_CODE, SLOW_DOWN, NO_INTERNET, ONLINE_OFF, NOT_INVITED, NO_ANSWER, TIME_UP, OTHER_DEVICE, NO_ROUTE, NOT_MEMBER, UNSUPPORTED,
}

enum class ShareError { UNSUPPORTED_FORMAT, UNREADABLE }

/** Online invite; [until] is on this phone's elapsed-time clock. */
data class PartyInvite(val code: String, val until: Long)

data class PartyUiState(
    val role: PartyRole = PartyRole.NONE,
    val phase: PartyPhase = PartyPhase.IDLE,
    val roomName: String = "",
    val addresses: List<String> = emptyList(),
    val port: Int = 0,
    /** Guest: the verification code to compare with the host's screen. */
    val code: String? = null,
    val requests: List<JoinRequest> = emptyList(),
    val members: List<Member> = emptyList(),
    val item: PartyItem? = null,
    val playing: Boolean = false,
    /** Guest: latest measured software timeline error (local - target), ms. */
    val syncErrorMs: Long? = null,
    val rttMs: Long? = null,
    val endReason: PartyEndReason? = null,
    val shareError: ShareError? = null,
    val discovered: List<DiscoveredHost> = emptyList(),
    val discovering: Boolean = false,
    /** Online host: the current invite code, null while there is none (yet). */
    val invite: PartyInvite? = null,
    /** Online guest: the host's name, shown while waiting for approval. */
    val hostName: String = "",
    /** Online guest: true = through a relay, false = directly, null = not known yet. */
    val relayed: Boolean? = null,
    /** Online host: false while the party service is unreachable (music keeps going; nobody new can join). */
    val serviceUp: Boolean = true,
    val mode: PartyMode = PartyMode.LOCAL,
)

/** What the playback service gives the coordinator: its one player, plus entering/leaving party mode safely. */
interface PartyPlayerBinding {
    /** The service's ExoPlayer (application looper = main). The coordinator alone drives it while a party runs. */
    val player: Player
    /** Flush and snapshot the personal queue, stop saving it, apply 1x / no skip-silence / no fades. */
    fun beginParty()
    /** Restore the personal queue PAUSED at its prior position and the user's playback settings. */
    fun endParty()
    /** Re-announce session commands (notification, lock screen, widgets). */
    fun modeChanged()
}

/**
 * Service-owned Nana Party coordinator (one per process). Host: serves the chosen song (over the LAN, or data channels when Online) and keeps the
 * shared timeline (scheduled start, pause, seek, heartbeats re-anchored from the host's real position). Guest:
 * estimates the host clock, schedules its start on that clock, and corrects drift with bounded speed changes or a
 * re-alignment. All player access happens on the main (player application) looper; networking runs on its own threads.
 */
@UnstableApi
class PartyCoordinator(
    private val context: Context,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    /** Null in builds without the online service. */
    private val onlineApi: (() -> OnlineApi)? = null,
    private val peerFactory: () -> PeerFactory = { WebRtcPeers.get(context) },
) : PartyGuardPlayer.Policy {
    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(PartyUiState())
    val state: StateFlow<PartyUiState> = _state.asStateFlow()
    private val nsd by lazy { PartyNsd(context) }

    private var binding: PartyPlayerBinding? = null
    private var role = PartyRole.NONE
    private var inParty = false
    /** Events from a party that is already over must not touch the next one. */
    private var session = 0

    // host
    private var host: PartyHostTransport? = null
    private data class Shared(val item: PartyItem, val uri: Uri)
    @Volatile private var shared: Shared? = null
    private var generation = 0
    private var epoch = ""
    private var revision = 0L
    private var pendingStart: Runnable? = null

    // guest
    private var guest: PartyGuestTransport? = null
    private var room: RoomState? = null
    private var localPaused = false
    private data class Align(val positionMs: Long, val startHostMs: Long, val attempt: Int, val sinceLocal: Long)
    private var aligning: Align? = null
    private var scheduledPlay: Runnable? = null
    private var inSyncTicks = 0
    private var reconnectPause: Runnable? = null
    /** Software timeline errors while playing in sync (for diagnostics; not acoustic measurement). */
    val errorSamples = ArrayDeque<Long>()
    @androidx.annotation.VisibleForTesting internal var guestPauses = 0

    /** Tests force a session-policy mode to exercise the real MediaSession/widget path. */
    @androidx.annotation.VisibleForTesting internal var testMode: PartyGuardPlayer.Mode? = null

    override val mode: PartyGuardPlayer.Mode
        get() = testMode ?: when {
            !inParty -> PartyGuardPlayer.Mode.OFF
            role == PartyRole.HOST -> PartyGuardPlayer.Mode.HOST
            role == PartyRole.GUEST -> PartyGuardPlayer.Mode.GUEST
            else -> PartyGuardPlayer.Mode.OFF
        }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (!inParty) return
            if (role == PartyRole.HOST && events.containsAny(
                    Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                )) publishFromPlayer()
            if (role == PartyRole.GUEST && events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) checkAligned()
        }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!inParty || role != PartyRole.GUEST) return
            // Audio focus or headphones: a local pause only. When the system resumes us, rejoin the host's position.
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS || reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                if (!playWhenReady) { localPaused = true; cancelGuestSchedule(); update { copy(phase = PartyPhase.LOCAL_PAUSE) } }
                else { localPaused = false; main.post { realign() } }
            }
        }
        override fun onPlayerError(error: PlaybackException) { if (inParty) onPartyPlayerError(error) }
    }

    fun attach(b: PartyPlayerBinding) { binding = b; b.player.addListener(playerListener) }

    fun detach(b: PartyPlayerBinding) {
        if (binding !== b) return
        b.player.removeListener(playerListener)
        // Without the player there is no party: end it cleanly (nothing to restore, the service is going away).
        when (role) {
            PartyRole.HOST -> stopHost(PartyEndReason.PLAYER_GONE, restore = false)
            PartyRole.GUEST -> stopGuest(PartyEndReason.PLAYER_GONE, restore = false)
            PartyRole.NONE -> {}
        }
        binding = null
    }

    private inline fun update(f: PartyUiState.() -> PartyUiState) { _state.value = _state.value.f() }

    fun dismissEnded() { if (role == PartyRole.NONE) _state.value = PartyUiState() }

    // ================= host =================

    fun startHost(roomName: String) {
        if (role != PartyRole.NONE) return
        val b = binding ?: return update { PartyUiState(phase = PartyPhase.ENDED, endReason = PartyEndReason.PLAYER_GONE) }
        val lan = LanAddresses.candidates()
        if (lan.isEmpty()) return update { PartyUiState(phase = PartyPhase.ENDED, endReason = PartyEndReason.NO_NETWORK) }
        role = PartyRole.HOST
        val n = ++session
        epoch = PartyProtocol.randomId(8); revision = 0; shared = null
        val name = roomName.trim().take(40).ifBlank { "Nana" }
        _state.value = PartyUiState(PartyRole.HOST, PartyPhase.STARTING, roomName = name, addresses = lan.map { it.address })
        b.beginParty(); inParty = true; b.modeChanged()
        Thread({
            try {
                val identity = SessionIdentity.create()
                val h = LocalPartyHost(identity, ::openShared, HostEvents(n), clock)
                h.start()
                main.post {
                    if (n != session) { h.stop(); return@post }
                    host = h
                    nsd.advertise("Nana · $name", h.port, identity.fingerprint)
                    update { copy(phase = PartyPhase.HOSTING, port = h.port) }
                    publish(playing = false, positionMs = 0, atHost = clock())
                    main.postDelayed(heartbeat, HEARTBEAT_MS)
                }
            } catch (e: Exception) {
                NanaLog.d("party", "host start failed: ${e.message}")
                main.post { if (n == session) stopHost(PartyEndReason.ERROR) }
            }
        }, "party-host-start").start()
    }

    /** Hosts over the internet: the party service hands out a code and introduces the phones; music flows between them. */
    fun startOnlineHost(displayName: String) {
        if (role != PartyRole.NONE) return
        val b = binding ?: return update { PartyUiState(mode = PartyMode.ONLINE, phase = PartyPhase.ENDED, endReason = PartyEndReason.PLAYER_GONE) }
        val api = onlineApi?.invoke() ?: return update { PartyUiState(mode = PartyMode.ONLINE, phase = PartyPhase.ENDED, endReason = PartyEndReason.ONLINE_OFF) }
        role = PartyRole.HOST
        val n = ++session
        epoch = PartyProtocol.randomId(8); revision = 0; shared = null
        val name = cleanName(displayName, "Nana")
        _state.value = PartyUiState(PartyRole.HOST, PartyPhase.STARTING, roomName = name, mode = PartyMode.ONLINE)
        b.beginParty(); inParty = true; b.modeChanged()
        val h = OnlinePartyHost(api, peerFactory, ::openShared, name, HostEvents(n), clock)
        host = h
        h.start()
    }

    /** Replaces the invite code; the old one stops working. */
    fun newInvite() { (host as? OnlinePartyHost)?.newInvite() }

    private inner class HostEvents(private val n: Int) : LocalPartyHost.Listener, OnlinePartyHost.Listener {
        private fun on(f: () -> Unit) { main.post { if (n == session && role == PartyRole.HOST) f() } }
        override fun onJoinRequests(requests: List<JoinRequest>) = on { update { copy(requests = requests) } }
        override fun onMembers(members: List<Member>) = on { update { copy(members = members) } }
        override fun onLog(message: String) = NanaLog.d("party", message)
        override fun onOpen() = on {
            update { copy(phase = PartyPhase.HOSTING) }
            publish(playing = false, positionMs = 0, atHost = clock())
            main.postDelayed(heartbeat, HEARTBEAT_MS)
        }
        override fun onInvite(code: String?, expiresInMs: Long) { val until = clock() + expiresInMs; on { update { copy(invite = code?.let { PartyInvite(it, until) }) } } }
        override fun onSignalingChanged(up: Boolean) = on { update { copy(serviceUp = up) } }
        // "ended" from the service: this account started another party, perhaps on another phone.
        override fun onClosed(reason: String) = on { stopHost(if (reason == "ended") PartyEndReason.OTHER_DEVICE else endReason(reason)) }
    }

    private fun cleanName(s: String, fallback: String) = s.filterNot { it.isISOControl() || it.category == CharCategory.FORMAT && it != '\u200c' }.trim().take(40).ifBlank { fallback }

    private fun endReason(reason: String): PartyEndReason = when (reason) {
        "left" -> PartyEndReason.LEFT
        "denied" -> PartyEndReason.DENIED; "removed" -> PartyEndReason.REMOVED; "ended" -> PartyEndReason.ENDED_BY_HOST
        "full", "room_full" -> PartyEndReason.FULL; "busy", "room_busy" -> PartyEndReason.BUSY; "version" -> PartyEndReason.VERSION
        "identity" -> PartyEndReason.IDENTITY
        "unreachable" -> PartyEndReason.UNREACHABLE
        "sign_in_required", "invalid_session", "google_required" -> PartyEndReason.SIGN_IN
        "invite_unavailable" -> PartyEndReason.BAD_CODE
        "slow_down" -> PartyEndReason.SLOW_DOWN
        "network" -> PartyEndReason.NO_INTERNET
        "private_beta" -> PartyEndReason.NOT_INVITED
        "expired" -> if (inParty) PartyEndReason.TIME_UP else PartyEndReason.NO_ANSWER
        "replaced" -> PartyEndReason.OTHER_DEVICE
        "no_route" -> PartyEndReason.NO_ROUTE
        "not_member" -> PartyEndReason.NOT_MEMBER
        "unsupported" -> PartyEndReason.UNSUPPORTED
        "host_lost", "dropped" -> PartyEndReason.HOST_LOST
        else -> PartyEndReason.ONLINE_OFF // service_full, online_disabled, temporarily_unavailable, service_5xx ...
    }

    fun approve(guestId: String) { val h = host ?: return; Thread { h.approve(guestId) }.start() }
    fun deny(guestId: String) { val h = host ?: return; Thread { h.deny(guestId) }.start() }
    fun remove(guestId: String) { val h = host ?: return; Thread { h.remove(guestId) }.start() }

    /** MP3 and AAC in MP4/M4A are verified; other formats are refused rather than half-working. */
    fun mimeFor(track: Track): String? {
        val uri = runCatching { Uri.parse(track.uri) }.getOrNull() ?: return null
        val declared = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.lowercase()
        val ext = (track.fileName ?: uri.lastPathSegment ?: "").substringAfterLast('.', "").lowercase()
        return when {
            declared in MP3 || (declared == null && ext == "mp3") -> "audio/mpeg"
            declared in MP4 || (declared == null && ext in setOf("m4a", "mp4")) -> "audio/mp4"
            declared == null || declared == "application/octet-stream" -> when (ext) { "mp3" -> "audio/mpeg"; "m4a", "mp4" -> "audio/mp4"; else -> null }
            else -> null
        }
    }

    fun isShareable(track: Track): Boolean = !track.isDemo && (track.fileName ?: track.uri).substringAfterLast('.', "").lowercase().let { it in setOf("mp3", "m4a", "mp4") || track.fileName == null }

    /** Host explicitly chooses one song. Never the personal queue. A new generation invalidates every old transfer. */
    fun shareTrack(track: Track) {
        if (role != PartyRole.HOST || !inParty) return
        val b = binding ?: return
        val mime = mimeFor(track) ?: return update { copy(shareError = ShareError.UNSUPPORTED_FORMAT) }
        val uri = Uri.parse(track.uri)
        val readable = runCatching { openReader(uri)?.use { it.length > 0 } == true }.getOrDefault(false)
        if (!readable) return update { copy(shareError = ShareError.UNREADABLE) }
        cancelPendingStart()
        val item = PartyItem(PartyProtocol.randomId(), ++generation, track.title.take(200), track.artist.take(200), track.durationMs, mime)
        shared = Shared(item, uri)
        val p = b.player
        p.pause()
        p.setMediaItem(
            MediaItem.Builder().setMediaId(PartyIds.mediaId(item)).setUri(uri)
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
                .setMediaMetadata(MediaMetadata.Builder().setTitle(item.title).setArtist(item.artist).setAlbumTitle(track.album)
                    .setArtworkUri(track.artworkUri?.let(Uri::parse)).setIsPlayable(true).setIsBrowsable(false).build())
                .build(),
        )
        p.prepare()
        update { copy(item = item, shareError = null) }
        publish(playing = false, positionMs = 0, atHost = clock())
    }

    private fun openShared(itemId: String, gen: Int): MediaReader? {
        val s = shared ?: return null
        if (s.item.id != itemId || s.item.generation != gen) return null
        return runCatching { openReader(s.uri) }.getOrNull()
    }

    private fun openReader(uri: Uri): MediaReader? {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        val stream = FileInputStream(pfd.fileDescriptor)
        val ch = stream.channel
        val len = pfd.statSize.takeIf { it >= 0 } ?: runCatching { ch.size() }.getOrDefault(-1L)
        if (len < 0) { stream.close(); pfd.close(); return null }
        return object : MediaReader {
            override val length = len
            override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int = ch.read(ByteBuffer.wrap(buffer, offset, length), position)
            override fun close() { runCatching { stream.close() }; runCatching { pfd.close() } }
        }
    }

    private fun publish(playing: Boolean, positionMs: Long, atHost: Long, ended: Boolean = false) {
        val s = RoomState(epoch, ++revision, shared?.item, playing, positionMs.coerceAtLeast(0), atHost, ended)
        room = s
        host?.broadcast(s)
        update { copy(playing = playing) }
    }

    private fun publishFromPlayer() {
        if (pendingStart != null || shared == null) return
        val p = binding?.player ?: return
        if (p.currentMediaItem?.mediaId != shared?.item?.let(PartyIds::mediaId)) return
        val playing = p.playWhenReady && p.playbackState == Player.STATE_READY
        val ended = p.playbackState == Player.STATE_ENDED
        val pos = p.currentPosition
        val now = clock()
        val prev = room
        if (prev != null && prev.playing == playing && prev.ended == ended && prev.item?.id == shared?.item?.id &&
            abs(PartyTimeline.positionAt(prev, now) - pos) < 25) return
        publish(playing, pos, now, ended)
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            if (role != PartyRole.HOST) return
            val p = binding?.player
            // Re-anchor from the host's real playback position: the timeline follows what the host actually plays.
            if (pendingStart == null && p != null && shared != null && p.isPlaying) publish(true, p.currentPosition, clock())
            host?.let { h -> Thread { h.expireSilent() }.start() }
            main.postDelayed(this, HEARTBEAT_MS)
        }
    }

    override fun hostPlay() {
        val p = binding?.player ?: return
        if (shared == null || pendingStart != null) return
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        val startAt = clock() + START_LEAD_MS
        publish(true, p.currentPosition, startAt)
        val r = Runnable { pendingStart = null; p.play() }
        pendingStart = r
        main.postDelayed(r, START_LEAD_MS)
    }

    override fun hostPause() {
        val p = binding?.player ?: return
        cancelPendingStart()
        p.pause()
        publish(false, p.currentPosition, clock())
    }

    override fun hostSeek(positionMs: Long) {
        val p = binding?.player ?: return
        if (shared == null) return
        val wasPlaying = p.playWhenReady || pendingStart != null
        cancelPendingStart()
        p.pause()
        val d = shared?.item?.durationMs ?: 0
        p.seekTo(if (d > 0) positionMs.coerceIn(0, d) else positionMs.coerceAtLeast(0))
        if (wasPlaying) hostPlay() else publish(false, p.currentPosition, clock())
    }

    private fun cancelPendingStart() { pendingStart?.let(main::removeCallbacks); pendingStart = null }

    fun endHost() = stopHost(PartyEndReason.LEFT)

    private fun stopHost(reason: PartyEndReason, restore: Boolean = true) {
        if (role != PartyRole.HOST) return
        main.removeCallbacks(heartbeat)
        cancelPendingStart()
        val h = host; host = null
        if (h != null) Thread { h.stop() }.start()
        runCatching { nsd.stopAdvertising() }
        shared = null; room = null
        role = PartyRole.NONE
        val was = inParty; inParty = false
        binding?.let { if (was && restore) it.endParty(); it.modeChanged() }
        _state.value = PartyUiState(phase = PartyPhase.ENDED, endReason = reason, mode = _state.value.mode)
    }

    // ================= guest =================

    fun startDiscovery() {
        update { copy(discovering = true, discovered = emptyList()) }
        nsd.discover { list -> update { copy(discovered = list) } }
    }

    fun stopDiscovery() { runCatching { nsd.stopDiscovery() }; update { copy(discovering = false) } }

    fun join(hostAddress: String, port: Int, fingerprint: ByteArray?, displayName: String, avatar: String?) {
        if (role != PartyRole.NONE) return
        if (binding == null) return update { PartyUiState(phase = PartyPhase.ENDED, endReason = PartyEndReason.PLAYER_GONE) }
        stopDiscovery()
        val n = enterAsGuest()
        _state.value = PartyUiState(PartyRole.GUEST, PartyPhase.CONNECTING, addresses = listOf(hostAddress), port = port)
        val g = LocalPartyGuest(hostAddress, port, fingerprint, displayName.trim().take(40).ifBlank { "Guest" }, avatar, GuestEvents(n), clock)
        guest = g
        g.connect()
    }

    private fun enterAsGuest(): Int {
        role = PartyRole.GUEST
        room = null; localPaused = false; aligning = null; errorSamples.clear()
        return ++session
    }

    /** Joins over the internet with the host's code. The host still has to approve. */
    fun joinOnline(code: String, displayName: String) {
        if (role != PartyRole.NONE) return
        if (binding == null) return update { PartyUiState(mode = PartyMode.ONLINE, phase = PartyPhase.ENDED, endReason = PartyEndReason.PLAYER_GONE) }
        val api = onlineApi?.invoke() ?: return update { PartyUiState(mode = PartyMode.ONLINE, phase = PartyPhase.ENDED, endReason = PartyEndReason.ONLINE_OFF) }
        stopDiscovery()
        val n = enterAsGuest()
        _state.value = PartyUiState(PartyRole.GUEST, PartyPhase.CONNECTING, mode = PartyMode.ONLINE)
        val g = OnlinePartyGuest(api, peerFactory, code, cleanName(displayName, "Guest"), GuestEvents(n), clock)
        guest = g
        g.connect()
    }

    /** Signing out ends an online party; a Local one needs no account. */
    fun onSignedOut() {
        if (_state.value.mode != PartyMode.ONLINE) return
        if (role == PartyRole.HOST) stopHost(PartyEndReason.SIGN_IN) else if (role == PartyRole.GUEST) stopGuest(PartyEndReason.SIGN_IN)
    }

    private inner class GuestEvents(private val n: Int) : LocalPartyGuest.Listener, OnlinePartyGuest.Listener {
        private fun post(f: () -> Unit) { main.post { if (n == session && role == PartyRole.GUEST) f() } }
        override fun onVerificationCode(code: String) = post { update { copy(phase = PartyPhase.AWAITING_APPROVAL, code = code) } }
        override fun onWelcome(link: PartyMediaOpener) = post {
            PartyMediaRouter.link = link
            if (!inParty) {
                val b = binding ?: return@post stopGuest(PartyEndReason.PLAYER_GONE, restore = false)
                b.beginParty(); inParty = true; b.modeChanged()
                update { copy(phase = PartyPhase.WAITING_FOR_SONG) }
                main.postDelayed(tick, TICK_MS)
            }
        }
        override fun onWaiting(hostName: String) = post { update { copy(phase = PartyPhase.AWAITING_APPROVAL, hostName = hostName) } }
        override fun onAdmitted() = post { if (!inParty) update { copy(phase = PartyPhase.CONNECTING) } }
        override fun onRoute(relayed: Boolean) = post { update { copy(relayed = relayed) } }
        override fun onLog(message: String) = NanaLog.d("party", message)
        override fun onState(state: RoomState) = post { applyState(state) }
        override fun onMembers(members: List<Member>) = post { update { copy(members = members) } }
        override fun onClockSample() = post {
            update { copy(rttMs = guest?.clockEstimator?.bestRttMs) }
            if (aligning == null && scheduledPlay == null && room?.playing == true && !localPaused && binding?.player?.isPlaying == false) realign()
        }
        override fun onClosed(reason: String) = post {
            // Local: an expired session token means the host dropped this phone.
            stopGuest(if (reason == "expired" && _state.value.mode == PartyMode.LOCAL) PartyEndReason.HOST_LOST else endReason(reason))
        }
        override fun onReconnecting() = post {
            update { copy(phase = PartyPhase.RECONNECTING) }
            // Short grace period, then stop playing until the host is back.
            val r = Runnable { if (_state.value.phase == PartyPhase.RECONNECTING) { cancelGuestSchedule(); binding?.player?.pause() } }
            reconnectPause = r
            main.postDelayed(r, 3_000)
        }
        override fun onReconnected() = post {
            reconnectPause?.let(main::removeCallbacks); reconnectPause = null
            // Apply the last known room again: right status, and playback re-aligned to the host. Newer states follow.
            if (_state.value.phase == PartyPhase.RECONNECTING) room?.let { room = null; applyState(it) }
        }
    }

    private fun applyState(s: RoomState) {
        if (!inParty) return
        if (!PartyTimeline.isNewer(s, room)) return
        val prev = room
        room = s
        val p = binding?.player ?: return
        val item = s.item
        update { copy(item = item, playing = s.playing) }
        if (item == null) {
            cancelGuestSchedule(); p.pause()
            return update { copy(phase = PartyPhase.WAITING_FOR_SONG) }
        }
        val changedItem = p.currentMediaItem?.mediaId != PartyIds.mediaId(item) // every share gets a new random id
        if (changedItem) loadItem(item)
        if (!s.playing || s.ended) {
            cancelGuestSchedule()
            p.pause(); setSpeed(1f)
            if (abs(p.currentPosition - s.anchorPositionMs) > DriftPolicy.DEAD_BAND_MS) p.seekTo(s.anchorPositionMs)
            return update { copy(phase = PartyPhase.HOST_PAUSED, syncErrorMs = null) }
        }
        if (localPaused) return update { copy(phase = PartyPhase.LOCAL_PAUSE) }
        val discontinuity = changedItem || prev == null || !prev.playing || prev.epoch != s.epoch ||
            abs(PartyTimeline.positionAt(prev, s.anchorHostMs) - s.anchorPositionMs) > 150
        if (discontinuity || (aligning == null && scheduledPlay == null && !p.isPlaying)) realign()
    }

    private fun loadItem(item: PartyItem) {
        val p = binding?.player ?: return
        cancelGuestSchedule()
        val uri = PartyIds.uri(item)
        p.pause()
        p.setMediaItem(
            MediaItem.Builder().setMediaId(PartyIds.mediaId(item)).setUri(uri)
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
                .setMediaMetadata(MediaMetadata.Builder().setTitle(item.title).setArtist(item.artist).setIsPlayable(true).setIsBrowsable(false).build())
                .build(),
        )
        p.prepare()
    }

    /**
     * Seek ahead of the shared position by a lead, wait until buffered, then start exactly when the shared timeline
     * reaches that point (on the estimated host clock). A start that would be late retries with a longer lead.
     */
    private fun realign(attempt: Int = 0) {
        val s = room ?: return
        val p = binding?.player ?: return
        if (s.item == null || !s.playing || s.ended || localPaused) return
        cancelGuestSchedule()
        val est = guest?.clockEstimator ?: return
        val hostNow = est.hostNow(clock()) ?: return update { copy(phase = PartyPhase.SYNCING) } // waits for clock samples
        val lead = minOf(ALIGN_LEAD_MS shl attempt, 6_000L)
        val startHost = maxOf(hostNow + lead, s.anchorHostMs)
        val pos = PartyTimeline.positionAt(s, startHost)
        val d = s.item.durationMs
        if (d > 0 && pos >= d - 250) { p.pause(); return update { copy(phase = PartyPhase.HOST_PAUSED) } }
        p.pause(); setSpeed(1f)
        p.seekTo(pos)
        aligning = Align(pos, startHost, attempt, clock())
        inSyncTicks = 0
        update { copy(phase = PartyPhase.BUFFERING, syncErrorMs = null) }
        checkAligned()
    }

    private fun checkAligned() {
        val a = aligning ?: return
        val p = binding?.player ?: return
        if (p.playbackState != Player.STATE_READY || scheduledPlay != null) return
        val est = guest?.clockEstimator ?: return
        val startLocal = est.localAt(a.startHostMs) ?: return
        val delay = startLocal - clock()
        if (delay < 15) { aligning = null; realign(a.attempt + 1); return }
        val r = Runnable {
            scheduledPlay = null; aligning = null
            if (room?.playing == true && !localPaused) { p.play(); update { copy(phase = PartyPhase.SYNCING) } }
        }
        scheduledPlay = r
        main.postDelayed(r, delay)
    }

    private fun cancelGuestSchedule() {
        scheduledPlay?.let(main::removeCallbacks); scheduledPlay = null; aligning = null
    }

    private fun setSpeed(speed: Float) {
        val p = binding?.player ?: return
        if (abs(p.playbackParameters.speed - speed) > 0.0005f) p.playbackParameters = PlaybackParameters(speed)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (role != PartyRole.GUEST || !inParty) return
            main.postDelayed(this, TICK_MS)
            val s = room ?: return
            val p = binding?.player ?: return
            aligning?.let { a ->
                checkAligned()
                if (scheduledPlay == null && clock() - a.sinceLocal > 10_000) realign(a.attempt + 1) // never wait forever
                return
            }
            if (!s.playing || localPaused || scheduledPlay != null || _state.value.phase == PartyPhase.RECONNECTING) return
            if (!p.isPlaying) { if (p.playbackState == Player.STATE_BUFFERING) update { copy(phase = PartyPhase.BUFFERING) } else realign(); return }
            val hostNow = guest?.clockEstimator?.hostNow(clock()) ?: return
            val err = p.currentPosition - PartyTimeline.positionAt(s, hostNow)
            when (val action = DriftPolicy.decide(err)) {
                DriftPolicy.Hold -> setSpeed(1f)
                is DriftPolicy.Speed -> setSpeed(action.speed)
                DriftPolicy.Realign -> { realign(); return }
            }
            if (abs(err) < DriftPolicy.IN_SYNC_MS) { inSyncTicks++; errorSamples.addLast(err); while (errorSamples.size > 600) errorSamples.removeFirst() } else inSyncTicks = 0
            update { copy(phase = if (inSyncTicks >= 2) PartyPhase.IN_SYNC else PartyPhase.SYNCING, syncErrorMs = err) }
        }
    }

    override fun guestPlay() {
        if (room?.playing != true) return
        localPaused = false
        realign()
    }

    override fun guestPause() {
        localPaused = true
        guestPauses++
        cancelGuestSchedule()
        binding?.player?.pause()
        update { copy(phase = PartyPhase.LOCAL_PAUSE) }
    }

    /** Guest "Resync": drop any local pause and rejoin the host's current position. */
    fun resync() { if (role == PartyRole.GUEST) { localPaused = false; realign() } }

    fun leave() = stopGuest(PartyEndReason.LEFT)

    private fun stopGuest(reason: PartyEndReason, restore: Boolean = true) {
        if (role != PartyRole.GUEST) return
        main.removeCallbacks(tick)
        reconnectPause?.let(main::removeCallbacks); reconnectPause = null
        cancelGuestSchedule()
        val g = guest; guest = null
        if (g != null) Thread { g.close() }.start()
        PartyMediaRouter.link = null
        room = null; localPaused = false
        role = PartyRole.NONE
        val was = inParty; inParty = false
        binding?.let { b ->
            if (was) {
                b.player.pause(); b.player.clearMediaItems() // drop the remote item and its in-memory buffers
                b.player.playbackParameters = PlaybackParameters.DEFAULT
                if (restore) b.endParty()
            }
            b.modeChanged()
        }
        _state.value = PartyUiState(phase = PartyPhase.ENDED, endReason = reason, mode = _state.value.mode)
    }

    private fun onPartyPlayerError(error: PlaybackException) {
        NanaLog.d("party", "player error ${error.errorCodeName}")
        when (role) {
            PartyRole.GUEST -> { cancelGuestSchedule(); main.postDelayed({ if (role == PartyRole.GUEST) { binding?.player?.prepare(); realign() } }, 1_500) }
            PartyRole.HOST -> { cancelPendingStart(); publish(false, binding?.player?.currentPosition ?: 0, clock()); update { copy(shareError = ShareError.UNREADABLE) } }
            PartyRole.NONE -> {}
        }
    }

    companion object {
        const val START_LEAD_MS = 1_500L
        const val ALIGN_LEAD_MS = 1_200L
        const val HEARTBEAT_MS = 2_000L
        const val TICK_MS = 500L
        private val MP3 = setOf("audio/mpeg", "audio/mp3", "audio/mpeg3", "audio/x-mpeg")
        private val MP4 = setOf("audio/mp4", "audio/x-m4a", "audio/m4a", "audio/mp4a-latm", "audio/aac-mp4", "video/mp4")
    }
}
