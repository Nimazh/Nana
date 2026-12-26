package app.Nana.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.Nana.data.Track
import app.Nana.perf.PerfTrace
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** When a release commits to the next (+1) or previous (−1) track. Pure, so it is unit-tested. */
object SwipeDecision {
    const val DISTANCE = 0.25f            // share of the active width
    /** [offset] < 0 = dragged left (next). A fling counts only in the drag's own direction. */
    fun decide(offset: Float, velocity: Float, width: Float, flingVelocity: Float, hasPrevious: Boolean, hasNext: Boolean): Int {
        if (width <= 0f) return 0
        val far = abs(offset) >= width * DISTANCE
        val fling = abs(velocity) >= flingVelocity && velocity * offset > 0f && abs(offset) > width * 0.04f
        return when {
            offset < 0f && (far || fling) && hasNext -> 1
            offset > 0f && (far || fling) && hasPrevious -> -1
            else -> 0
        }
    }
}

/** What the last composition showed. Plain fields: nothing observes them. */
private class Seen(var id: String) { var previous: String? = null; var next: String? = null; var changes = 0 }

/**
 * Swipe left for the next track, right for the previous one, in physical direction (also in RTL). The content follows
 * the finger in the draw phase only and reveals the real neighbour (Media3's queue order). One release commits at most
 * once; the slide then hands over to the new track when Media3 confirms the transition, so nothing jumps. Short or
 * cancelled drags settle back without a command; with no neighbour there is resistance and no command.
 */
@Composable
fun TrackSwipe(
    current: Track,
    previous: Track?,
    next: Track?,
    onCommit: (forward: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    gap: Dp = 0.dp,
    clip: Boolean = true,
    enabled: Boolean = true,
    reduceMotion: Boolean = false,
    content: @Composable (track: Track, isCurrent: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { gap.toPx() }
    val fling = with(density) { 700.dp.toPx() }
    var width by remember { mutableFloatStateOf(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    var pending by remember { mutableIntStateOf(0) }           // committed direction awaiting Media3's confirmation
    var staleUntilUp by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var settle by remember { mutableStateOf<Job?>(null) }
    val latestPrev by rememberUpdatedState(previous)
    val latestNext by rememberUpdatedState(next)
    val latestCommit by rememberUpdatedState(onCommit)
    val showNeighbours by remember { derivedStateOf { drag != 0f } }
    val step = width + gapPx

    fun animateTo(target: Float, velocity: Float = 0f) {
        settle?.cancel()
        settle = scope.launch {
            animate(drag, target, velocity, spring(dampingRatio = 0.86f, stiffness = 380f)) { v, _ -> drag = v }
        }
    }

    // A new song. After a swipe the old neighbour has become the current track, so everything shifts by one slot; after a
    // button or at a song's end it slides in from the same side. Decided while composing, so no frame shows the new cover
    // in the wrong place.
    val seen = remember { Seen(current.id) }
    if (seen.id != current.id) {
        val forward = seen.next == current.id; val back = seen.previous == current.id
        settle?.cancel()
        if (pending != 0) { drag = if (reduceMotion) 0f else drag + pending * step; pending = 0 }
        else if (drag != 0f) { staleUntilUp = true; drag = 0f }   // Playback changed under the finger: drop this gesture.
        else if (!reduceMotion && width > 0f && (forward || back)) drag = if (forward) step else -step
        seen.id = current.id; seen.changes++
    }
    SideEffect { seen.previous = previous?.id; seen.next = next?.id }
    LaunchedEffect(seen.changes) { if (seen.changes > 0 && drag != 0f && pending == 0) animateTo(0f) }
    // A command that Media3 didn't carry out (e.g. the queue changed) settles back.
    LaunchedEffect(pending) { if (pending != 0) { delay(1_500); if (pending != 0) { pending = 0; animateTo(0f) } } }

    Box(
        modifier
            .then(if (clip) Modifier.clipToBounds() else Modifier)
            .onSizeChanged { width = it.width.toFloat() }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val tracker = VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = { tracker.resetTracking(); settle?.cancel(); staleUntilUp = false },
                    onHorizontalDrag = { change, dx ->
                        if (staleUntilUp || pending != 0) return@detectHorizontalDragGestures
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        val towardMissing = (drag + dx < 0f && latestNext == null) || (drag + dx > 0f && latestPrev == null)
                        drag = (drag + if (towardMissing) dx * 0.3f else dx).coerceIn(-step, step)
                        PerfTrace.hit("swipe.drag")
                    },
                    onDragEnd = {
                        if (staleUntilUp || pending != 0) return@detectHorizontalDragGestures
                        val v = tracker.calculateVelocity().x
                        when (SwipeDecision.decide(drag, v, width, fling, latestPrev != null, latestNext != null)) {
                            1 -> { pending = 1; latestCommit(true); if (reduceMotion) drag = -step else animateTo(-step, v) }
                            -1 -> { pending = -1; latestCommit(false); if (reduceMotion) drag = step else animateTo(step, v) }
                            else -> animateTo(0f, v)
                        }
                    },
                    onDragCancel = { if (pending == 0) animateTo(0f) },
                )
            },
    ) {
        Box(Modifier.graphicsLayer { translationX = drag }) { content(current, true) }
        if (showNeighbours) {
            previous?.let { p -> Box(Modifier.graphicsLayer { translationX = drag - step }) { content(p, false) } }
            next?.let { n -> Box(Modifier.graphicsLayer { translationX = drag + step }) { content(n, false) } }
        }
    }
}
