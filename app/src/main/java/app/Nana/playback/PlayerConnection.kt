package app.Nana.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.Nana.data.Track
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where the song is, without asking the player: the last position it confirmed, when that was, and how fast it moves.
 * Anything that has to look smooth or be on time computes from this. It changes only when playback really changes.
 */
data class PlaybackAnchor(val positionMs: Long = 0, val atMs: Long = 0, val speed: Float = 1f, val advancing: Boolean = false) {
    /** [now] is [android.os.SystemClock.elapsedRealtime]. */
    fun at(now: Long): Long = if (advancing) positionMs + ((now - atMs).coerceAtLeast(0) * speed.toDouble()).toLong() else positionMs
}

data class QueueEntry(val index: Int, val mediaId: String, val title: String, val artist: String)

data class PlayerUiState(
    val connected: Boolean = false,
    val currentId: String? = null,
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val buffering: Boolean = false,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val queue: List<QueueEntry> = emptyList(),
    /** Queue indices Media3 would move to (shuffle and repeat applied; repeat-one navigates like repeat-off). -1 = none. */
    val previousIndex: Int = -1,
    val nextIndex: Int = -1,
    /** False for a guest in a Nana Party: the room's position is not theirs to move. */
    val canSeek: Boolean = true,
)

/** UI-side handle on the service's player. Mini-player, Now Playing and the queue all read [state]. */
class PlayerConnection(private val context: Context) {
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()
    private val _position = MutableStateFlow(0L)
    /** Separate from [state] so only the seek bar and lyrics recompose while playing. */
    val position: StateFlow<Long> = _position.asStateFlow()

    private val _clock = MutableStateFlow(PlaybackAnchor())
    /** Playback position as a clock: seek bar and lyrics compute from it instead of polling. */
    val clock: StateFlow<PlaybackAnchor> = _clock.asStateFlow()
    private fun now() = android.os.SystemClock.elapsedRealtime()

    private val scope = MainScope()
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var ticker: Job? = null
    private val pending = ArrayDeque<(MediaController) -> Unit>()

    private var queueCache: List<QueueEntry> = emptyList()

    private val listener = object : Player.Listener {
        // The queue (O(n)) is rebuilt only when the timeline changes, not on every play/pause/seek/skip event.
        override fun onEvents(player: Player, events: Player.Events) = publish(rebuildQueue = events.contains(Player.EVENT_TIMELINE_CHANGED))
    }

    fun connect() {
        if (future != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val f = MediaController.Builder(context, token).buildAsync()
        future = f
        f.addListener({
            val c = runCatching { f.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(listener)
            publish(rebuildQueue = true)
            while (pending.isNotEmpty()) pending.removeFirst().invoke(c)
        }, ContextCompat.getMainExecutor(context))
    }

    fun release() {
        ticker?.cancel()
        controller?.removeListener(listener)
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
        _state.value = _state.value.copy(connected = false)
    }

    private fun withController(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) block(c) else { pending.addLast(block); connect() }
    }

    private fun publish(rebuildQueue: Boolean) {
        val c = controller ?: return
        if (rebuildQueue || queueCache.size != c.mediaItemCount) {
            queueCache = List(c.mediaItemCount) { i ->
                val m = c.getMediaItemAt(i)
                QueueEntry(i, m.mediaId, m.mediaMetadata.title?.toString().orEmpty(), m.mediaMetadata.artist?.toString().orEmpty())
            }
            app.Nana.perf.PerfTrace.hit("queue.rebuild")
        }
        val queue = queueCache
        _state.value = PlayerUiState(
            connected = true,
            currentId = c.currentMediaItem?.mediaId,
            currentIndex = c.currentMediaItemIndex,
            isPlaying = c.isPlaying,
            playWhenReady = c.playWhenReady,
            buffering = c.playbackState == Player.STATE_BUFFERING,
            durationMs = if (c.duration == C.TIME_UNSET) 0 else c.duration.coerceAtLeast(0),
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            queue = queue,
            previousIndex = c.previousMediaItemIndex,
            nextIndex = c.nextMediaItemIndex,
            canSeek = c.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM),
        )
        val at = c.currentPosition.coerceAtLeast(0)
        _position.value = at
        // Every player event (seek, pause, speed, buffering, next song, reconnect) sets the clock again at once.
        _clock.value = PlaybackAnchor(at, now(), c.playbackParameters.speed, c.isPlaying)
        if (c.isPlaying) {
            if (ticker?.isActive != true) ticker = scope.launch {
                while (isActive) {
                    delay(TICK_MS)
                    val real = controller?.currentPosition?.coerceAtLeast(0) ?: break
                    _position.value = real
                    // The clock runs by itself; it is only corrected when it has really drifted from the player.
                    val a = _clock.value
                    if (kotlin.math.abs(a.at(now()) - real) > DRIFT_MS) _clock.value = a.copy(positionMs = real, atMs = now())
                }
            }
        } else ticker?.cancel()
    }

    fun playTracks(tracks: List<Track>, startIndex: Int, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        withController { c ->
            c.shuffleModeEnabled = shuffle
            val start = if (shuffle) tracks.indices.random() else startIndex.coerceIn(tracks.indices)
            c.setMediaItems(tracks.map { it.toMediaItem() }, start, 0L)
            c.prepare()
            c.play()
        }
    }

    fun togglePlay() = withController { c ->
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
            c.play()
        }
    }

    fun next() = withController { it.seekToNext() }
    fun previous() = withController { it.seekToPrevious() }

    /** A committed swipe: always the adjacent queue item (never "restart this song"), through the fading player. */
    fun skipItem(forward: Boolean) = withController {
        if (forward) { if (it.hasNextMediaItem()) it.seekToNextMediaItem() } else { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() }
    }
    fun seekTo(ms: Long) = withController {
        if (!it.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return@withController
        val to = ms.coerceAtLeast(0)
        it.seekTo(to)
        // Shown at once; the player's own event confirms (or, for a party host, corrects) it.
        _position.value = to; _clock.value = _clock.value.copy(positionMs = to, atMs = now())
    }
    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    fun cycleRepeat() = withController {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun playNext(track: Track) = withController { c ->
        if (c.mediaItemCount == 0) { c.setMediaItem(track.toMediaItem()); c.prepare(); c.play() }
        else c.addMediaItem(c.currentMediaItemIndex + 1, track.toMediaItem())
    }

    fun addToQueue(track: Track) = withController { c ->
        if (c.mediaItemCount == 0) { c.setMediaItem(track.toMediaItem()); c.prepare() }
        else c.addMediaItem(track.toMediaItem())
    }

    fun move(from: Int, to: Int) = withController { c ->
        if (from in 0 until c.mediaItemCount && to in 0 until c.mediaItemCount) c.moveMediaItem(from, to)
    }
    fun remove(index: Int) = withController { c -> if (index in 0 until c.mediaItemCount) c.removeMediaItem(index) }
    fun skipTo(index: Int) = withController { c ->
        if (index in 0 until c.mediaItemCount) { c.seekToDefaultPosition(index); c.prepare(); c.play() }
    }

    private companion object { const val TICK_MS = 500L; const val DRIFT_MS = 15L }
}
