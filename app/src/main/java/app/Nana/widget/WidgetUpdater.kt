package app.Nana.widget

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import app.Nana.data.Track
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull

/**
 * Fed by the playback service (the single source of truth). One serialized, latest-state-wins pipeline:
 * every player event replaces the pending snapshot (a StateFlow, so nothing emitted before the collector starts is
 * lost), and a newer snapshot cancels any in-flight artwork/render work for an older one. Track changes and play/pause
 * are published after a 60 ms debounce, never throttled away. While playing (screen on, widgets placed) a light refresh
 * moves the progress lines; the time ticks in Chronometers. Nothing runs while paused or without widgets.
 */
class WidgetUpdater(
    context: Context,
    /** The service's main-thread scope (cancelled with the service): the refresh reads the player there. */
    private val main: CoroutineScope,
    private val resolve: suspend (String) -> Track?,
    private val isLiked: (String) -> Boolean = { false },
) {
    /** [mediaId] empty = the queue is empty. */
    data class Snapshot(val mediaId: String, val title: String, val artist: String, val durationMs: Long, val positionMs: Long,
                        val elapsedAt: Long, val playing: Boolean, val error: Boolean, val liked: Boolean = false, val speed: Float = 1f)

    private val app = context.applicationContext
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val latest = MutableStateFlow<Snapshot?>(null)
    private val collector: Job = io.launch { latest.filterNotNull().collectLatest { s -> delay(DEBOUNCE_MS); publishSafely(s) } }
    private var ticker: Job? = null
    private var lastPlayer: Player? = null
    private val hostWatch: Job = main.launch { WidgetBus.changes.collect { lastPlayer?.let { onPlayer(it) } } }
    @Volatile private var lastTrack: Track? = null

    private fun snapshot(p: Player, playing: Boolean = p.isPlaying, error: Boolean = p.playerError != null): Snapshot {
        val item = p.currentMediaItem ?: return Snapshot("", "", "", 0, 0, SystemClock.elapsedRealtime(), false, false)
        val md = item.mediaMetadata
        return Snapshot(item.mediaId, md.title?.toString().orEmpty(), md.artist?.toString().orEmpty(),
            p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L, p.currentPosition.coerceAtLeast(0), SystemClock.elapsedRealtime(),
            playing, error, isLiked(item.mediaId), p.playbackParameters.speed)
    }

    /** Main thread, from Player.Listener.onEvents: cheap (reads the player, replaces the pending snapshot). */
    fun onPlayer(p: Player) {
        lastPlayer = p
        latest.value = snapshot(p)
        if (p.isPlaying && WidgetRender.hasAny(app)) startTicker(p) else stopTicker()
    }

    /**
     * The service is going away: the final paused state is authoritative. The collector is cancelled first (so a
     * pending "playing" snapshot can't land afterwards), then the final state is written, then nothing is left running.
     */
    fun onStopped(p: Player) {
        stopTicker(); hostWatch.cancel(); lastPlayer = null
        val final = snapshot(p, playing = false, error = false)
        io.launch {
            collector.cancelAndJoin()
            withContext(NonCancellable) { publishSafely(final) }
            io.cancel()
        }
    }

    private fun startTicker(p: Player) {
        if (ticker?.isActive == true) return
        ticker = main.launch {
            while (isActive) {
                delay(refreshInterval(p.duration, p.playbackParameters.speed))
                if (!p.isPlaying) break
                if (interactive()) onPlayer(p)
            }
        }
    }

    private fun interactive() = runCatching { app.getSystemService(android.os.PowerManager::class.java).isInteractive }.getOrDefault(true)
    private fun stopTicker() { ticker?.cancel(); ticker = null }

    private suspend fun publishSafely(s: Snapshot) {
        try { publish(s) } catch (c: CancellationException) { throw c } catch (t: Throwable) {
            WidgetDiagnostics.error(app, null, -1, "publish", null, if (s.mediaId.isEmpty()) "empty" else if (s.playing) "playing" else "paused", null, t, null)
        }
    }

    private suspend fun publish(s: Snapshot) {
        if (s.mediaId.isEmpty()) {
            WidgetStore.clear(app)
        } else {
            val t = lastTrack?.takeIf { it.id == s.mediaId } ?: runCatching { resolve(s.mediaId) }.getOrNull()?.also { lastTrack = it }
            WidgetStore.write(app, toState(s, t))
        }
        if (WidgetRender.hasAny(app)) WidgetRender.updateAll(app)
        WidgetStore.read(app)?.let { WidgetPreviews.publishOnce(app, it) }
    }

    companion object {
        const val DEBOUNCE_MS = 60L

        fun refreshInterval(durationMs: Long, speed: Float): Long =
            if (kotlin.math.abs(speed - 1f) > 0.01f) 1_000L else (durationMs / 150).coerceIn(4_000L, 15_000L)

        fun toState(s: Snapshot, t: Track?) = WidgetState(
            trackId = s.mediaId,
            title = t?.title ?: s.title,
            artist = t?.artist ?: s.artist,
            durationMs = s.durationMs.takeIf { it > 0 } ?: t?.durationMs ?: 0L,
            positionMs = s.positionMs,
            elapsedAt = s.elapsedAt,
            isPlaying = s.playing,
            artKey = RecordArt.keyOf(t?.art),
            error = s.error,
            liked = s.liked,
            speed = s.speed,
        )
    }
}
