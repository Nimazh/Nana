package app.Nana.party

import kotlin.math.abs

/**
 * Estimates hostClock - guestClock from ping/pong samples (NTP style): offset = hostTime - (sent + received) / 2.
 * Keeps the recent samples and trusts the ones with the lowest round trip; high-RTT outliers are ignored.
 */
class ClockEstimator(private val window: Int = 16) {
    data class Sample(val offsetMs: Double, val rttMs: Long)
    private val samples = ArrayDeque<Sample>()

    @Synchronized fun add(sentLocal: Long, hostTime: Long, receivedLocal: Long): Sample? {
        val rtt = receivedLocal - sentLocal
        if (rtt < 0 || rtt > 2_000) return null
        val s = Sample(hostTime - (sentLocal + receivedLocal) / 2.0, rtt)
        samples.addLast(s)
        while (samples.size > window) samples.removeFirst()
        return s
    }

    /** Median offset of the samples whose RTT is within max(2 x best, best + 8 ms). Null until 3 samples. */
    @get:Synchronized val offsetMs: Double? get() {
        if (samples.size < 3) return null
        val best = samples.minOf { it.rttMs }
        val good = samples.filter { it.rttMs <= maxOf(best * 2, best + 8) }.map { it.offsetMs }.sorted()
        return good[good.size / 2]
    }
    @get:Synchronized val bestRttMs: Long? get() = samples.minOfOrNull { it.rttMs }
    @Synchronized fun reset() = samples.clear()
    fun hostNow(localNow: Long): Long? = offsetMs?.let { (localNow + it).toLong() }
    fun localAt(hostTime: Long): Long? = offsetMs?.let { (hostTime - it).toLong() }
}

object PartyTimeline {
    /** The shared position at host time [hostNow]; clamped to [0, duration]. Paused rooms stay at the anchor. */
    fun positionAt(s: RoomState, hostNow: Long): Long {
        val raw = if (s.playing && hostNow > s.anchorHostMs) s.anchorPositionMs + (hostNow - s.anchorHostMs) else s.anchorPositionMs
        val d = s.item?.durationMs ?: 0
        return if (d > 0) raw.coerceIn(0, d) else raw.coerceAtLeast(0)
    }

    /** Ignore anything older than what we already applied (reordering, duplicates, a reconnect replay). */
    fun isNewer(candidate: RoomState, applied: RoomState?): Boolean =
        applied == null || candidate.epoch != applied.epoch || candidate.revision > applied.revision
}

/**
 * What a guest does about a measured error (local position - target): nothing inside the dead band, a bounded
 * pitch-preserving speed change for moderate drift, a re-alignment (seek with lead) for large errors.
 */
object DriftPolicy {
    const val DEAD_BAND_MS = 40L
    const val SEEK_ABOVE_MS = 300L
    const val MAX_SPEED_DELTA = 0.03f
    const val IN_SYNC_MS = 80L

    sealed interface Action
    data object Hold : Action
    data class Speed(val speed: Float) : Action
    data object Realign : Action

    fun decide(errorMs: Long): Action = when {
        abs(errorMs) <= DEAD_BAND_MS -> Hold
        abs(errorMs) <= SEEK_ABOVE_MS -> Speed((1f - errorMs / 3000f).coerceIn(1f - MAX_SPEED_DELTA, 1f + MAX_SPEED_DELTA))
        else -> Realign
    }
}
