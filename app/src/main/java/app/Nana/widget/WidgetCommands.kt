package app.Nana.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.Nana.playback.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Everything a widget can ask for. Play and pause are separate (idempotent) so a double tap can't invert intent. */
enum class WidgetCommand { PLAY, PAUSE, NEXT, PREVIOUS, LIKE, UNLIKE, TOGGLE_COVER }

sealed interface CommandResult {
    val label: String
    data object Done : CommandResult { override val label = "done" }
    data object NoMedia : CommandResult { override val label = "nothing to play" }
    data object AtEdge : CommandResult { override val label = "queue edge" }
    data object Stale : CommandResult { override val label = "stale (track changed), ignored" }
    data class Failed(val why: String) : CommandResult { override val label = "failed: $why" }
}

interface PlayerCommandExecutor {
    suspend fun execute(context: Context, command: WidgetCommand): CommandResult
}

/** PendingIntents for widget actions: explicit component, unique per widget id and action, immutable. */
object WidgetActions {
    const val ACTION_PREFIX = "app.Nana.widget.action."
    const val EXTRA_TRACK = "app.Nana.widget.TRACK"

    fun intent(context: Context, command: WidgetCommand, widgetId: Int, trackId: String? = null): Intent =
        Intent(context, WidgetActionReceiver::class.java)
            .setAction(ACTION_PREFIX + command.name)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            .apply { if (trackId != null) putExtra(EXTRA_TRACK, trackId) }
            .setData(Uri.parse("nana-widget://action/${command.name.lowercase()}/$widgetId" + (trackId?.let { "?t=" + Uri.encode(it) } ?: "")))

    fun requestCode(widgetId: Int, command: WidgetCommand) = widgetId * 32 + 16 + command.ordinal

    fun pending(context: Context, command: WidgetCommand, widgetId: Int, trackId: String? = null): PendingIntent =
        PendingIntent.getBroadcast(context, requestCode(widgetId, command), intent(context, command, widgetId, trackId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun parse(intent: Intent): WidgetCommand? =
        intent.action?.takeIf { it.startsWith(ACTION_PREFIX) }?.removePrefix(ACTION_PREFIX)?.let { n -> WidgetCommand.entries.firstOrNull { it.name == n } }
}

/** Not exported: only Nana's own PendingIntents reach it. All work is inside goAsync and always finishes it. */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val command = WidgetActions.parse(intent) ?: return
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val track = intent.getStringExtra(WidgetActions.EXTRA_TRACK)
        val app = context.applicationContext
        val pending = goAsync()
        WidgetCommandRunner.scope.launch {
            try { withTimeout(WidgetCommandRunner.BUDGET_MS) { WidgetCommandRunner.handle(app, command, id, track) } }
            catch (t: Throwable) { runCatching { WidgetDiagnostics.error(app, null, id, "action ${command.name}", null, null, null, t, null) } }
            finally { runCatching { pending.finish() } }
        }
    }
}

/** Serializes player commands (rapid presses run in order, each once). Cover toggles don't wait for playback. */
object WidgetCommandRunner {
    const val BUDGET_MS = 9_000L
    /** Last line of defence: an exception escaping widget work is logged instead of crashing the app. */
    val guard = CoroutineExceptionHandler { _, t -> runCatching { android.util.Log.w("NanaWidget", "widget work failed", t) } }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + guard)
    private val mutex = Mutex()
    /** Swappable for tests; production uses a MediaController on PlaybackService's session. */
    @Volatile var executor: PlayerCommandExecutor = MediaControllerExecutor()
    @Volatile var likeWriter: suspend (Context, String, Boolean) -> Unit =
        { c, id, liked -> (c.applicationContext as app.Nana.NanaApplication).container.repository.setLike(id, liked) }

    suspend fun handle(context: Context, command: WidgetCommand, widgetId: Int, trackId: String?): CommandResult {
        if (command == WidgetCommand.TOGGLE_COVER) {
            RecordCover.toggle(context, widgetId)
            WidgetDiagnostics.action(context, command.name, widgetId, "done")
            return CommandResult.Done
        }
        return mutex.withLock {
            val r = try {
                when (command) {
                    WidgetCommand.LIKE, WidgetCommand.UNLIKE -> like(context, trackId, command == WidgetCommand.LIKE)
                    else -> executor.execute(context, command)
                }
            } catch (c: CancellationException) { throw c } catch (t: Throwable) {
                WidgetDiagnostics.error(context, null, widgetId, "command ${command.name}", null, null, null, t, null)
                CommandResult.Failed(t.javaClass.simpleName)
            }
            WidgetDiagnostics.action(context, command.name, widgetId, r.label)
            // Commands that changed nothing still re-render, so the widget shows the real state again.
            if (r != CommandResult.Done) runCatching { withContext(Dispatchers.Default) { WidgetRender.updateAll(context) } }
            r
        }
    }

    /** A like only applies to the track the widget is showing now; an outdated PendingIntent never likes another song. */
    private suspend fun like(context: Context, trackId: String?, liked: Boolean): CommandResult {
        val current = WidgetStore.read(context)?.trackId
        if (trackId == null || trackId != current) return CommandResult.Stale
        likeWriter(context, trackId, liked)
        WidgetStore.setLiked(context, trackId, liked)
        withContext(Dispatchers.Default) { WidgetRender.updateAll(context) }
        return CommandResult.Done
    }
}

/**
 * Sends commands to the existing PlaybackService session through a MediaController on the main looper: the service's
 * single player executes them (fading player, shuffle, repeat, queue). Cold start: binding starts the service, and
 * play() on an empty player makes Media3 call PlaybackService.onPlaybackResumption (the saved queue). The binding is
 * held until a play actually starts (so the service can enter the foreground itself), then released after a short idle.
 */
class MediaControllerExecutor(
    private val tokenFor: (Context) -> SessionToken = { SessionToken(it, ComponentName(it, PlaybackService::class.java)) },
) : PlayerCommandExecutor {
    private var controller: MediaController? = null
    private var releaseJob: Job? = null

    override suspend fun execute(context: Context, command: WidgetCommand): CommandResult = withContext(Dispatchers.Main.immediate) {
        releaseJob?.cancel()
        val c = try { connect(context) } catch (c: CancellationException) { throw c } catch (t: Throwable) {
            WidgetDiagnostics.service(context, "connect failed: ${t.javaClass.simpleName}")
            return@withContext CommandResult.Failed("no connection")
        }
        val r = try { apply(c, command) } catch (t: Throwable) { release(); throw t }
        releaseJob = WidgetCommandRunner.scope.launch { delay(IDLE_RELEASE_MS); release() }
        r
    }

    val isConnected: Boolean get() = controller?.isConnected == true

    private suspend fun connect(context: Context): MediaController {
        controller?.takeIf { it.isConnected }?.let { return it }
        release()
        val t0 = SystemClock.uptimeMillis()
        val future = MediaController.Builder(context.applicationContext, tokenFor(context)).setApplicationLooper(Looper.getMainLooper()).buildAsync()
        val c = try { withTimeout(CONNECT_TIMEOUT_MS) { future.await() } } catch (t: Throwable) { MediaController.releaseFuture(future); throw t }
        controller = c
        WidgetDiagnostics.service(context, "connected in ${SystemClock.uptimeMillis() - t0} ms")
        return c
    }

    private suspend fun apply(c: MediaController, command: WidgetCommand): CommandResult = when (command) {
        WidgetCommand.PLAY -> {
            if (c.playbackState == Player.STATE_IDLE && c.mediaItemCount > 0) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
            c.play()
            awaitWhile(c, PLAY_WAIT_MS) { !it.isPlaying && it.playerError == null }
            if (c.mediaItemCount == 0) CommandResult.NoMedia else CommandResult.Done
        }
        WidgetCommand.PAUSE -> { c.pause(); awaitWhile(c, SHORT_WAIT_MS) { it.playWhenReady }; CommandResult.Done }
        WidgetCommand.NEXT, WidgetCommand.PREVIOUS -> {
            // A cold-started service may still be restoring the saved queue.
            awaitWhile(c, QUEUE_WAIT_MS) { it.mediaItemCount == 0 }
            val forward = command == WidgetCommand.NEXT
            when {
                c.mediaItemCount == 0 -> CommandResult.NoMedia
                forward && !c.hasNextMediaItem() -> CommandResult.AtEdge
                !forward && !c.hasPreviousMediaItem() -> { c.seekTo(0); CommandResult.AtEdge }
                else -> {
                    val before = c.currentMediaItemIndex
                    if (forward) c.seekToNextMediaItem() else c.seekToPreviousMediaItem()
                    awaitWhile(c, SHORT_WAIT_MS) { it.currentMediaItemIndex == before }
                    CommandResult.Done
                }
            }
        }
        else -> CommandResult.Failed("not a player command")
    }

    private fun release() {
        releaseJob?.cancel(); releaseJob = null
        controller?.release(); controller = null
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 4_000L
        const val PLAY_WAIT_MS = 3_000L
        const val QUEUE_WAIT_MS = 2_000L
        const val SHORT_WAIT_MS = 800L
        const val IDLE_RELEASE_MS = 4_000L

        /** Suspends (on the controller's looper) while [cond] holds, up to [ms]. */
        suspend fun awaitWhile(c: Player, ms: Long, cond: (Player) -> Boolean) {
            if (!cond(c)) return
            withTimeoutOrNull(ms) {
                suspendCancellableCoroutine<Unit> { cont ->
                    val l = object : Player.Listener {
                        override fun onEvents(player: Player, events: Player.Events) {
                            if (!cond(player) && cont.isActive) { player.removeListener(this); cont.resume(Unit) }
                        }
                    }
                    c.addListener(l)
                    cont.invokeOnCancellation { c.removeListener(l) }
                }
            }
        }
    }
}

suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { cont ->
    addListener({
        try { cont.resume(get()) } catch (e: java.util.concurrent.ExecutionException) { cont.resumeWithException(e.cause ?: e) }
        catch (t: Throwable) { cont.resumeWithException(t) }
    }, MoreExecutors.directExecutor())
    cont.invokeOnCancellation { cancel(false) }
}

/** Process-wide signal: widgets were added, resized or removed (lets the service start progress refreshes). */
object WidgetBus {
    private val _changes = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    val changes: kotlinx.coroutines.flow.SharedFlow<Unit> = _changes
    fun hostsChanged() { _changes.tryEmit(Unit) }
}

/**
 * Record ⇄ cover per widget. A generation counter makes the delayed "settle" render apply only if no newer tap
 * happened; while a transition runs, ordinary refreshes leave that widget alone so they can't interrupt it.
 */
object RecordCover {
    private val generation = ConcurrentHashMap<Int, Int>()
    private val until = ConcurrentHashMap<Int, Long>()

    fun inTransition(id: Int): Boolean = (until[id] ?: 0L) > SystemClock.uptimeMillis()
    fun forget(ids: IntArray) { ids.forEach { generation.remove(it); until.remove(it) } }

    suspend fun toggle(context: Context, id: Int) {
        val cover = WidgetStore.toggleCover(context, id)
        val gen = generation.merge(id, 1, Int::plus)!!
        val settle = if (cover) WidgetRender.TO_COVER_SETTLE_MS else WidgetRender.TO_RECORD_SETTLE_MS
        until[id] = SystemClock.uptimeMillis() + settle
        withContext(Dispatchers.Default) {
            WidgetRender.updateRecord(context, id, if (cover) RecordLayout.TO_COVER else RecordLayout.TO_RECORD, force = true)
            delay(settle)
            if (generation[id] == gen) { until.remove(id); WidgetRender.updateRecord(context, id, force = true) }
        }
    }
}
