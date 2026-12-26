package app.Nana.listening

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** What the player is playing, as far as statistics care. */
data class ListenTarget(val trackId: String, val durationMs: Long)
data class ListenSource(val codec: String, val quality: String, val sampleRate: Int)

/**
 * Turns player events into listening time. It never looks at positions, so seeking adds nothing; it measures elapsed real
 * time while audio advances, so playback speed changes nothing.
 *
 * Rules
 * - Counted: [update] says playing, on a personal track, with recording allowed.
 * - A stretch ends at every pause, song, speed or output change, at each full local hour (so also at midnight), when the
 *   phone's time zone changes and when somebody sets the clock.
 * - Wall-clock times inside a stretch are derived from the monotonic clock: setting the clock can't create or remove time.
 * - Sessions: silence of [SESSION_GAP_MS] or more starts a new one. Silence is never part of listening time.
 * - A playing qualifies as one play at 30 s or half the song, whichever is shorter.
 *
 * Main thread only. [save] must write in call order; writing the same id again replaces the row.
 */
class ListeningTracker(
    private val elapsed: () -> Long, private val wall: () -> Long, private val zone: () -> ZoneId,
    private val newId: () -> String, private val save: (IntervalEntity) -> Unit,
) {
    private var target: ListenTarget? = null
    private var playId = ""
    private var playMs = 0L
    private var playQualified = false
    private var ended = false
    private var source = ListenSource("", "", 0)
    private var speed = 1f
    private var route = ""

    private var sessionId = ""
    private var quietSince = Long.MIN_VALUE

    private class Open(val id: String, val at: Long, val wallAt: Long, val zone: ZoneId, val hourEnd: Long, val day: Int, val hour: Int, var qualified: Boolean = false)
    private var open: Open? = null

    val currentPlayId: String get() = playId
    val recording: Boolean get() = open != null

    /** After a restart: go on with the last session if it ended moments ago. Downtime itself is never counted. */
    fun resume(last: LastInterval?) {
        if (last == null || sessionId.isNotEmpty()) return
        val gap = wall() - last.endAt
        if (gap in 0 until SESSION_GAP_MS) { sessionId = last.sessionId; quietSince = elapsed() - gap }
    }

    /** A new playing of [t] begins (also when a song repeats). */
    fun onItem(t: ListenTarget?) { close(); target = t; playId = if (t == null) "" else newId(); playMs = 0; playQualified = false; ended = false; source = ListenSource("", "", 0) }
    /** The queue ran out. Playing the same song again is a new playing. */
    fun onEnded() { close(); ended = true }
    fun onDuration(ms: Long) { target = target?.copy(durationMs = ms) }
    fun onSource(s: ListenSource) { source = s; if (open != null) checkpoint() }

    fun update(active: Boolean, speed: Float, route: String) {
        val changed = speed != this.speed || route != this.route
        if (open != null && (!active || changed)) close()
        this.speed = speed; this.route = route
        if (active && open == null && target != null) {
            if (ended) onItem(target)
            start(elapsed(), wall())
        }
    }

    private fun start(at: Long, wallAt: Long, keepSession: Boolean = false) {
        if (!keepSession && (sessionId.isEmpty() || at - quietSince >= SESSION_GAP_MS)) sessionId = newId()
        val z = zone(); val local = Instant.ofEpochMilli(wallAt).atZone(z)
        open = Open(newId(), at, wallAt, z, local.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli(), local.toLocalDate().toEpochDay().toInt(), local.hour)
    }

    /** Saves what has been heard so far. Call every [CHECKPOINT_MS] while playing. */
    fun checkpoint() {
        val now = elapsed(); val zoneNow = zone()
        while (true) {
            val o = open ?: return
            val wallNow = o.wallAt + (now - o.at)
            if (wallNow < o.hourEnd) {
                write(o, now)
                val moved = wall() - wallNow
                if (zoneNow != o.zone || moved > CLOCK_SET_MS || moved < -CLOCK_SET_MS) { finish(o, now); start(now, wall(), keepSession = true) }
                return
            }
            // The hour is full: cut exactly there and go on in the next one.
            val cut = o.at + (o.hourEnd - o.wallAt)
            write(o, cut); finish(o, cut); start(cut, o.hourEnd, keepSession = true)
        }
    }

    fun close() { if (open == null) return; checkpoint(); open?.let { finish(it, elapsed()) } }
    /** Forgets the running stretch without saving it (history was just cleared, or private listening began). */
    fun discard() { open = null; sessionId = ""; quietSince = Long.MIN_VALUE; playMs = 0; playQualified = false }

    private fun finish(o: Open, at: Long) { playMs += at - o.at; quietSince = at; open = null }

    private fun write(o: Open, at: Long) {
        val t = target ?: return; val ms = at - o.at
        if (ms <= 0) return
        if (!playQualified && playMs + ms >= threshold(t.durationMs)) { playQualified = true; o.qualified = true }
        save(IntervalEntity(o.id, sessionId, playId, t.trackId, o.wallAt, o.wallAt + ms, ms, o.day, o.hour, o.zone.id, speed, if (o.qualified) 1 else 0, source.codec, source.quality, source.sampleRate, route))
    }

    companion object {
        const val SESSION_GAP_MS = 5 * 60_000L
        const val CHECKPOINT_MS = 20_000L
        private const val CLOCK_SET_MS = 3_000L
        fun threshold(durationMs: Long) = if (durationMs > 0) minOf(30_000L, durationMs / 2) else 30_000L
    }
}
