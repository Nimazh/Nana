package app.Nana.ui.player

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.Nana.ui.glass.GlassMood
import app.Nana.ui.glass.GlassPieces
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Every spring, window and threshold of the player's motion. Tune here. */
object MotionSpec {
    const val OPEN_DAMPING = 0.84f; const val OPEN_STIFFNESS = 360f
    const val CLOSE_DAMPING = 0.90f; const val CLOSE_STIFFNESS = 440f
    const val STAGGER_DAMPING = 0.80f
    /** On release: faster than this downwards closes (dp/s); slower, the position decides. */
    const val FLING = 900f
    const val STAY_OPEN = 0.60f
    /** Predictive back previews this much of the way. */
    const val BACK_PREVIEW = 0.24f
    const val PAUSED_COVER = 0.90f
    const val DEPTH_SCALE = 0.94f; const val DEPTH_RADIUS_DP = 24f; const val DEPTH_SCRIM = 0.30f
    const val DOCK_SINK_DP = 12f; const val RISE_DP = 14f; const val SHEET_RADIUS_DP = 38f
    /** Largest smooth-minimum radius of the drop between capsule and dock. */
    const val DROP_DP = 40f; const val LIFT_DP = 4f
    const val REDUCED_MS = 150
    private const val DONE = 0.0005f

    fun open(): AnimationSpec<Float> = spring(OPEN_DAMPING, OPEN_STIFFNESS, DONE)
    fun close(): AnimationSpec<Float> = spring(CLOSE_DAMPING, CLOSE_STIFFNESS, DONE)
    fun reduced(): AnimationSpec<Float> = tween(REDUCED_MS, easing = LinearEasing)
}

/** Pure functions of the progress (0 = capsule in the dock, 1 = full screen), so they can be tested without a screen. */
object MotionMath {
    fun window(from: Float, to: Float, p: Float) = ((p - from) / (to - from)).coerceIn(0f, 1f)
    fun ease(from: Float, to: Float, p: Float): Float { val t = window(from, to, p); return t * t * (3f - 2f * t) }
    fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** Glass turns into the cover's gradient between 0.15 and 0.6, so nothing on the full player sits on glass. */
    fun solid(p: Float) = window(0.15f, 0.60f, p)
    fun miniControls(p: Float) = 1f - window(0f, 0.20f, p)
    fun scrim(p: Float) = MotionSpec.DEPTH_SCRIM * p.coerceIn(0f, 1f)
    fun depth(p: Float) = mix(1f, MotionSpec.DEPTH_SCALE, p.coerceIn(0f, 1f))
    fun dockSink(p: Float) = ease(0f, 0.30f, p)
    fun dockFade(p: Float) = 1f - window(0.16f, 0.38f, p)
    /** The two pieces of glass flow into each other while the capsule leaves (or lands), then let go. */
    fun drop(p: Float) = ease(0f, 0.07f, p) * (1f - ease(0.16f, 0.40f, p))

    const val GROUPS = 5
    /** Where the opening spring is 0, 25, 50, 75 and 100 ms after passing the middle: controls arrive 25 ms apart. */
    internal val ARRIVALS = floatArrayOf(0.50f, 0.667f, 0.79f, 0.877f, 0.935f)
    fun group(i: Int, p: Float): Float { val s = ARRIVALS[i.coerceIn(0, GROUPS - 1)]; return window(s, minOf(s + 0.28f, 1f), p) }
    /** Position of a spring with damping 0.8 at time [t] of its travel, scaled to end exactly at 1. */
    fun settle(t: Float): Float {
        if (t <= 0f) return 0f; if (t >= 1f) return 1f
        val z = MotionSpec.STAGGER_DAMPING; val q = sqrt(1f - z * z); val w = 7f
        fun x(s: Float) = 1f - exp(-z * w * s) * (cos(q * w * s) + z / q * sin(q * w * s))
        return x(t) / x(1f)
    }
    /** The cover may swing 1 to 2 % past its place; text may not. */
    fun coverProgress(p: Float) = if (p <= 1f) p else 1f + (p - 1f) * 2f
    fun textProgress(p: Float) = p.coerceIn(0f, 1f)

    /** A quadratic path from [a] to [b]; the control point lies a little to the side, so the cover flies a gentle arc. */
    fun arcX(ax: Float, ay: Float, bx: Float, by: Float, t: Float): Float { val cx = (ax + bx) / 2f + abs(by - ay) * 0.07f * if (bx >= ax) 1f else -1f; return bezier(ax, cx, bx, t) }
    fun arcY(ay: Float, by: Float, t: Float): Float = bezier(ay, (ay + by) / 2f + abs(by - ay) * 0.04f, by, t)
    private fun bezier(a: Float, c: Float, b: Float, t: Float) = if (t in 0f..1f) { val u = 1f - t; u * u * a + 2f * u * t * c + t * t * b } else mix(a, b, t)

    /** iOS-style resistance: follows at 55 % first, then ever less, and never passes [limit]. */
    fun rubber(over: Float, limit: Float): Float { if (limit <= 0f || over == 0f) return 0f; val d = abs(over); return (1f - 1f / (d * 0.55f / limit + 1f)) * limit * if (over < 0f) -1f else 1f }

    /** Where a released player goes. [velocity] in dp/s, downwards positive. */
    fun opens(p: Float, velocity: Float, fromOpen: Boolean) = when {
        velocity >= MotionSpec.FLING -> false
        velocity <= -MotionSpec.FLING -> true
        fromOpen -> p >= MotionSpec.STAY_OPEN
        else -> p > 1f - MotionSpec.STAY_OPEN
    }
}

/** A rounded window onto a larger layer: the card while it grows, and the panels while they unfold. */
data class WindowShape(val l: Float, val t: Float, val r: Float, val b: Float, val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(l, t, maxOf(l, r), maxOf(t, b), CornerRadius(radius, radius)))
}

enum class PlayerPanel { NONE, LYRICS, QUEUE }

/**
 * The player as one object between the capsule in the dock and the full screen. [progress] is the only thing that
 * moves; taps, drags, Back and its preview all take it over from each other at any moment, keeping place and speed.
 * Moving values are read while drawing or placing layers only, so nothing recomposes on the way.
 */
@Stable
class PlayerMotion(private val scope: CoroutineScope, val density: Density) {
    val progress = Animatable(0f, 0.0005f)
    /** Pull past either end, already resisted (px, downwards positive). */
    val pull = Animatable(0f, 0.5f)
    /** 1 while playing, 0.9 while paused. */
    val rest = Animatable(1f, 0.0005f)
    val panelProgress = Animatable(0f, 0.0005f)
    var panel by mutableStateOf(PlayerPanel.NONE); private set

    /** Composed and measured, but not placed yet: prepared as soon as a finger lands on the capsule. */
    var ready by mutableStateOf(false); private set
    /** Placed and drawn. Changes only at the two ends of the motion. */
    var engaged by mutableStateOf(false); private set
    var opening = false; private set
    var reduce = false
    var rtl = false
    /** Finger position in root px (unspecified: none), for the light. */
    var finger by mutableStateOf(Offset.Unspecified)
    private var job: Job? = null
    private var cooling: Job? = null

    // Places in root px. Written by layout, read while drawing.
    var root by mutableStateOf(Size.Zero)
    var screenRadius = 0f
    var pill by mutableStateOf(Rect.Zero); var miniCover by mutableStateOf(Rect.Zero); var miniTitle by mutableStateOf(Rect.Zero); var miniArtist by mutableStateOf(Rect.Zero)
    var miniArtistAlpha: () -> Float = { 1f }
    var cover by mutableStateOf(Rect.Zero); var title by mutableStateOf(Rect.Zero); var artist by mutableStateOf(Rect.Zero); var thumb by mutableStateOf(Rect.Zero)
    var seek = Rect.Zero; var panelZone by mutableStateOf(Rect.Zero); var lyricsButton by mutableStateOf(Rect.Zero); var queueButton by mutableStateOf(Rect.Zero)
    var statusTop = 0f

    val isMoving: Boolean get() = progress.isRunning || finger != Offset.Unspecified
    /** Pulling the open player further up moves its content a little; the background stays. */
    fun stretch() = if (p() >= 1f) pull.value else 0f
    val fullyOpen: Boolean get() = engaged && progress.value >= 1f && pull.value == 0f && !progress.isRunning
    private fun px(v: Float) = v * density.density
    fun from(): Rect = if (pill.width > 0f) pill else Rect(px(16f), root.height - px(150f), root.width - px(16f), root.height - px(94f))
    /** A finger travelling from the capsule's top to the screen's top is the whole motion: 1:1. */
    val travel: Float get() = from().top.coerceAtLeast(1f)

    // ---------------- geometry ----------------
    fun p() = if (reduce) (if (engaged) 1f else 0f) else progress.value
    private fun cardL(p: Float) = MotionMath.mix(from().left, 0f, p.coerceIn(0f, 1f))
    private fun cardR(p: Float) = MotionMath.mix(from().right, root.width, p.coerceIn(0f, 1f))
    fun cardTop(p: Float = p()) = MotionMath.mix(from().top, 0f, p.coerceIn(-0.03f, 1f)) + (if (p <= 0f) pull.value else 0f)
    /** The lower edge first lifts off the dock like a drop, then runs down to the screen's edge. */
    fun cardBottom(p: Float = p()): Float { val q = p.coerceIn(-0.03f, 1f); val lift = px(MotionSpec.LIFT_DP) * MotionMath.ease(0f, 0.14f, q) * (1f - MotionMath.window(0.24f, 0.5f, q))
        val edge = MotionMath.mix(from().bottom, root.height, MotionMath.ease(0.22f, 1f, q)) - lift + (if (p <= 0f) pull.value else 0f)
        // Never cuts through the lines under the cover.
        return if (q <= 0f || q >= 1f || artist.height <= 0f || miniArtist.height <= 0f) edge else maxOf(edge, minOf(textTop(artist, miniArtist) + artist.height + px(10f) * MotionMath.window(0f, 0.1f, q), root.height)) }
    fun cardRadius(p: Float = p()): Float { val q = p.coerceIn(0f, 1f); val start = from().height / 2f; val mid = px(MotionSpec.SHEET_RADIUS_DP)
        return if (q < 0.4f) MotionMath.mix(start, mid, q / 0.4f) else MotionMath.mix(mid, screenRadius, MotionMath.ease(0.86f, 1f, q)) }
    fun cardShape(): WindowShape { val p = p(); return WindowShape(cardL(p), cardTop(p), cardR(p), cardBottom(p), cardRadius(p)) }
    /** Fully open there is nothing to clip. */
    val clips: Boolean get() = p() < 1f

    val coverSide: Float get() { val p = MotionMath.coverProgress(p()); return MotionMath.mix(miniCoverRect().width, MotionMath.mix(cover.width * rest.value, thumb.width, lyricsP()), p) }
    fun lyricsP() = if (panel == PlayerPanel.LYRICS) panelProgress.value else 0f
    private fun miniCoverRect(): Rect = if (miniCover.width > 0f) miniCover else from().let { Rect(it.left + px(8f), it.top + px(8f), it.left + px(48f), it.top + px(48f)) }
    fun coverX(): Float { val w = lyricsP(); val m = miniCoverRect(); val ex = MotionMath.arcX(cover.center.x, cover.center.y, thumb.center.x, thumb.center.y, w); return MotionMath.arcX(m.center.x, m.center.y, ex, coverEndY(w), MotionMath.coverProgress(p())) }
    fun coverY(): Float { val w = lyricsP(); return MotionMath.arcY(miniCoverRect().center.y, coverEndY(w), MotionMath.coverProgress(p())) + if (p() <= 0f) pull.value else 0f }
    private fun coverEndY(w: Float) = MotionMath.mix(cover.center.y, thumb.center.y, w)

    /** How far the lines under the cover must step down so the growing cover never runs over them. */
    fun textTop(end: Rect, start: Rect): Float { val p = MotionMath.textProgress(p()); val y = MotionMath.mix(start.top, end.top, p)
        val floor = coverY() + coverSide / 2f + px(12f) + if (end === artist) title.height * MotionMath.mix(0.75f, 1f, p) else 0f
        return y + (floor - y).coerceAtLeast(0f) * MotionMath.ease(0.02f, 0.16f, p) * (1f - MotionMath.window(0.92f, 1f, p)) }
    /** Everything under the cover moves as one block with the title, so nothing slides over anything else. */
    fun blockShift(): Float = if (reduce || title.height <= 0f || miniTitle.height <= 0f || p() >= 1f) 0f else (textTop(title, miniTitle) - title.top).coerceAtLeast(0f)

    // ---------------- glass ----------------
    fun fillGlass(pieces: GlassPieces, mood: GlassMood) {
        val p = p()
        if (!engaged || reduce) { mood.merge = 0f; mood.strain = 0f; mood.moving = false; mood.squircle = 0f; mood.lightX = -0.45f; mood.lightY = -0.89f; return }
        mood.moving = true; mood.squircle = 0.2f * MotionMath.window(0.05f, 0.35f, p)
        mood.merge = px(MotionSpec.DROP_DP) * MotionMath.drop(p)
        val speed = abs(progress.velocity) * travel / density.density
        mood.strain = (speed / 4_000f).coerceIn(0f, 1f)
        if (p < 0.62f) pieces.set(2, cardL(p), cardTop(p), cardR(p), cardBottom(p), cardRadius(p), 1f - MotionMath.window(0.56f, 0.62f, p)) else pieces.clear(2)
        val f = finger
        if (f != Offset.Unspecified) { val dx = f.x - (cardL(p) + cardR(p)) / 2f; val dy = f.y - (cardTop(p) + cardBottom(p)) / 2f - px(80f); val n = sqrt(dx * dx + dy * dy).coerceAtLeast(1f); mood.lightX = dx / n; mood.lightY = dy / n }
        else { mood.lightX = -0.45f; mood.lightY = -0.89f }
    }

    // ---------------- moves ----------------
    fun prepare() { if (ready) return; ready = true; cooling?.cancel(); cooling = scope.launch { delay(500); if (!engaged) ready = false } }

    private fun run(open: Boolean, velocity: Float) {
        opening = open
        if (open) { ready = true; engaged = true }
        job?.cancel()
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (pull.value != 0f) launch { pull.animateTo(0f, spring(MotionSpec.CLOSE_DAMPING, MotionSpec.CLOSE_STIFFNESS, 0.5f)) }
            progress.animateTo(if (open) 1f else 0f, if (reduce) MotionSpec.reduced() else if (open) MotionSpec.open() else MotionSpec.close(), if (reduce) 0f else velocity)
            if (!open) { engaged = false; ready = false; panel = PlayerPanel.NONE; panelProgress.snapTo(0f); docked?.invoke() }
        }
    }
    /** Soft tick when a dragged or dismissed capsule lands. */
    var docked: (() -> Unit)? = null

    /** Follows the app's own open flag. Does nothing when a gesture already sent the player there. */
    fun request(open: Boolean) { if (open != opening || open && !engaged) run(open, progress.velocity) }
    fun release(open: Boolean, velocityPx: Float) = run(open, -velocityPx / travel)
    fun reset() { opening = false; job?.cancel(); job = scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(0f); pull.snapTo(0f); engaged = false; ready = false; panel = PlayerPanel.NONE; panelProgress.snapTo(0f) } }

    /** A finger lands on the moving player: it stops right there. Returns the speed it had (progress per second). */
    fun hold(): Float { val v = progress.velocity; job?.cancel(); scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.stop() }; return v }
    fun drag(value: Float) {
        ready = true; engaged = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(value.coerceIn(0f, 1f)) }
        val over = if (value > 1f) (1f - value) * travel else if (value < 0f) -value * travel else 0f
        val r = if (reduce) 0f else MotionMath.rubber(over, px(if (over < 0f) 72f else 26f))
        if (r != pull.value) scope.launch(start = CoroutineStart.UNDISPATCHED) { pull.snapTo(r) }
    }
    /** Predictive back: the card shrinks toward the dock, quickly first, then slower. */
    fun preview(fraction: Float) {
        if (reduce) return
        val t = 1f - (1f - fraction.coerceIn(0f, 1f)).let { it * it }
        job?.cancel(); scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(1f - MotionSpec.BACK_PREVIEW * t) }
    }

    private var panelJob: Job? = null
    fun showPanel(to: PlayerPanel) {
        panelJob?.cancel()
        if (to != PlayerPanel.NONE && panel != to) { panel = to; scope.launch(start = CoroutineStart.UNDISPATCHED) { panelProgress.snapTo(0f) } }
        if (panel == PlayerPanel.NONE) return
        panelJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            panelProgress.animateTo(if (to == PlayerPanel.NONE) 0f else 1f, if (reduce) MotionSpec.reduced() else if (to == PlayerPanel.NONE) MotionSpec.close() else MotionSpec.open())
            if (to == PlayerPanel.NONE) panel = PlayerPanel.NONE
        }
    }
    suspend fun playing(on: Boolean) { val to = if (on) 1f else MotionSpec.PAUSED_COVER; if (reduce) rest.snapTo(1f) else rest.animateTo(to, spring(MotionSpec.STAGGER_DAMPING, MotionSpec.OPEN_STIFFNESS, 0.0005f)) }
}

/** Lets tests look at the running motion. */
internal object MotionProbe { var latest: java.lang.ref.WeakReference<PlayerMotion>? = null }

@Composable
fun rememberPlayerMotion(density: Density, reduce: Boolean): PlayerMotion {
    val scope = rememberCoroutineScope()
    return remember(density) { PlayerMotion(scope, density).also { MotionProbe.latest = java.lang.ref.WeakReference(it) } }.also { it.reduce = reduce }
}

/**
 * One detector for the whole screen: up from the capsule, down on the open player. It locks to vertical movement, so
 * song swipes, the seek bar, lists and taps keep their own gestures. Touching the moving player stops it in place.
 */
suspend fun PointerInputScope.playerDrag(m: PlayerMotion, view: View, enabled: () -> Boolean, onSettled: (Boolean) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (!enabled()) return@awaitEachGesture
    val at = down.position
    val wasOpen = m.engaged
    val moving = wasOpen && m.progress.isRunning
    val mine = moving || if (wasOpen) !(m.seek.contains(at) || m.panel != PlayerPanel.NONE && m.panelZone.contains(at) || m.panel == PlayerPanel.NONE && m.cover.contains(at)) else m.pill.contains(at)
    if (!mine) return@awaitEachGesture
    if (!wasOpen) m.prepare()
    val speed = if (moving) m.hold() else 0f
    val fromOpen = m.opening
    val start = m.progress.value
    val tracker = VelocityTracker().apply { addPointerInputChange(down) }
    var dy = 0f
    val first = awaitVerticalTouchSlopOrCancellation(down.id) { change, over -> if (wasOpen || over < 0f) { change.consume(); dy = over } }
    if (first == null) { if (moving) m.release(fromOpen, -speed * m.travel); return@awaitEachGesture }
    var last = start; var ticked = false
    val line = if (fromOpen) MotionSpec.STAY_OPEN else 1f - MotionSpec.STAY_OPEN
    fun follow(position: Offset) {
        val p = start - dy / m.travel
        m.finger = position; m.drag(p)
        // Through the view, so Android's own touch-feedback setting decides whether it is felt.
        if (!ticked && (last - line) * (p - line) < 0f) { ticked = true; view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.CLOCK_TICK) }
        last = p
    }
    tracker.addPointerInputChange(first); follow(first.position)
    val lifted = verticalDrag(first.id) { c -> dy += c.positionChange().y; tracker.addPointerInputChange(c); c.consume(); follow(c.position) }
    m.finger = Offset.Unspecified
    val v = if (lifted) tracker.calculateVelocity().y else 0f
    val open = if (lifted) MotionMath.opens(m.progress.value, v / density, fromOpen) else fromOpen
    m.release(open, v); onSettled(open)
}
