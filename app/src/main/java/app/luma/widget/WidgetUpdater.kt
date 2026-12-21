package app.luma.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import app.luma.data.Track
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Fed by the playback service (the single source of truth) on media-session events. Writes a small snapshot and
 * updates every widget, at most once per 300 ms. While playing it refreshes the progress line every 30 s; nothing runs
 * while paused, stopped, or when no widget is placed. The time itself ticks in a Chronometer without any updates.
 */
class WidgetUpdater(
    private val context: Context,
    /** The service's main-thread scope: the 30 s refresh reads the player there. */
    private val main: CoroutineScope,
    private val resolve: suspend (String) -> Track?,
    private val isLiked: (String) -> Boolean = { false },
) {
    data class Snapshot(val mediaId: String, val title: String, val artist: String, val durationMs: Long, val positionMs: Long,
                        val elapsedAt: Long, val playing: Boolean, val error: Boolean, val liked: Boolean = false, val speed: Float = 1f)

    /** Not tied to the service: the final "paused" write after onDestroy still completes. */
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val snapshots = MutableSharedFlow<Snapshot>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var ticker: Job? = null
    @Volatile private var lastTrack: Track? = null

    init { io.launch { snapshots.throttleLatest(THROTTLE_MS).collect { runCatching { publish(it) } } } }

    /** Main thread: called from Player.Listener.onEvents for relevant events. Cheap: reads the player, emits, returns. */
    fun onPlayer(p: Player, error: Boolean = p.playerError != null) {
        val item = p.currentMediaItem ?: return
        val md = item.mediaMetadata
        snapshots.tryEmit(Snapshot(item.mediaId, md.title?.toString().orEmpty(), md.artist?.toString().orEmpty(),
            p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L, p.currentPosition.coerceAtLeast(0), SystemClock.elapsedRealtime(),
            p.isPlaying, error, isLiked(item.mediaId), p.playbackParameters.speed))
        if (p.isPlaying && hasWidgets()) startTicker(p) else stopTicker()
    }

    /** The service is going away: show paused at the current position, stop refreshing. */
    fun onStopped(p: Player) {
        stopTicker()
        val item = p.currentMediaItem ?: return
        val md = item.mediaMetadata
        val s = Snapshot(item.mediaId, md.title?.toString().orEmpty(), md.artist?.toString().orEmpty(),
            p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L, p.currentPosition.coerceAtLeast(0), SystemClock.elapsedRealtime(), false, false,
            isLiked(item.mediaId), p.playbackParameters.speed)
        io.launch { runCatching { publish(s) } }
    }

    /**
     * While playing, the progress lines are refreshed so the Dark Player's long bar moves in small steps (every
     * duration/150, 4–15 s); the time itself ticks in Chronometers. At a speed other than 1× the Chronometers can't
     * keep up, so the time is refreshed every second instead. Only while the screen is on.
     */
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

    private fun interactive() = runCatching { context.getSystemService(android.os.PowerManager::class.java).isInteractive }.getOrDefault(true)
    private fun stopTicker() { ticker?.cancel(); ticker = null }

    private fun hasWidgets(): Boolean = WidgetRender.hasAny(context)

    private suspend fun publish(s: Snapshot) {
        val t = lastTrack?.takeIf { it.id == s.mediaId } ?: runCatching { resolve(s.mediaId) }.getOrNull()?.also { lastTrack = it }
        val state = toState(s, t)
        WidgetStore.write(context, state)
        if (hasWidgets()) WidgetRender.updateAll(context)
        WidgetPreviews.publishOnce(context, state)
    }

    companion object {
        const val THROTTLE_MS = 300L
        const val REFRESH_MS = 30_000L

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
