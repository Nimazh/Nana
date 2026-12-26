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
    const val OPEN_DAMPING = 0.68f; const val OPEN_STIFFNESS = 380f
    const val CLOSE_DAMPING = 0.72f; const val CLOSE_STIFFNESS = 460f
    const val PANEL_DAMPING = 0.74f; const val PANEL_STIFFNESS = 360f
    const val PANEL_CLOSE_DAMPING = 0.80f; const val PANEL_CLOSE_STIFFNESS = 420f
    const val STAGGER_DAMPING = 0.80f
    /** On release: faster than this (dp/s) decides the direction; slower, the position does. */
    const val FLING = 900f
    const val STAY_OPEN = 0.60f
    /** Predictive back previews this much of the way. */
    const val BACK_PREVIEW = 0.24f
    const val PAUSED_COVER = 0.91f
    const val DEPTH_SCALE = 0.94f; const val DEPTH_RADIUS_DP = 24f; const val DEPTH_SCRIM = 0.30f
    const val DOCK_SINK_DP = 12f; const val RISE_DP = 14f; const val SHEET_RADIUS_DP = 38f
    /** Largest smooth-minimum radius of the drop between capsule and dock. */
    const val DROP_DP = 40f; const val LIFT_DP = 4f

    /** What the spring's swing past "open" may do at most, as a share of the way. The spring itself is never cut. */
    const val OVER_LIMIT = 0.09f
    /** The player's surface rides up by this much per unit of swing: about 6 dp on a normal open. */
    const val SURFACE_DP = 145f
    /** A normal close swings this far past "closed"; it lands as [LAND_DP] of dip and [LAND_SQUASH] of compression. */
    const val LAND_NOMINAL = 0.0384f
    const val LAND_DP = 6f; const val LAND_SQUASH = 0.027f; const val DOCK_DIP_DP = 2f
    const val PRESS_SQUASH = 0.030f
    /** From this speed (dp/s) the glass starts to stretch; it is fully strained at [STRAIN_FULL]. */
    const val STRAIN_FROM = 600f; const val STRAIN_FULL = 4_200f
    const val REDUCED_MS = 150
    private const val DONE = 0.0005f

    fun open(): AnimationSpec<Float> = spring(OPEN_DAMPING, OPEN_STIFFNESS, DONE)
    fun close(): AnimationSpec<Float> = spring(CLOSE_DAMPING, CLOSE_STIFFNESS, DONE)
    fun panel(open: Boolean): AnimationSpec<Float> = if (open) spring(PANEL_DAMPING, PANEL_STIFFNESS, DONE) else spring(PANEL_CLOSE_DAMPING, PANEL_CLOSE_STIFFNESS, DONE)
    fun reduced(): AnimationSpec<Float> = tween(REDUCED_MS, easing = LinearEasing)
}

/**
 * Pure functions, so they can be tested without a screen. Most take the logical progress (0 = capsule in the dock,
 * 1 = full screen). [swing] and [landing] take what the spring does beyond its ends: that is the visible bounce.
 */
object MotionMath {
    fun window(from: Float, to: Float, p: Float) = ((p - from) / (to - from)).coerceIn(0f, 1f)
    fun ease(from: Float, to: Float, p: Float): Float { val t = window(from, to, p); return t * t * (3f - 2f * t) }
    fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** Swing past "open", soft-limited: small swings pass almost unchanged, hard flings never exceed [MotionSpec.OVER_LIMIT]. */
    fun swing(raw: Float): Float { val o = raw - 1f; return if (o <= 0f) o else MotionSpec.OVER_LIMIT * (1f - exp(-o / MotionSpec.OVER_LIMIT)) }
    /** Swing past "closed" as landing force: 1 on a normal close, 1.5 at most, 0 while the capsule is in the air. */
    fun landing(raw: Float): Float = if (raw >= 0f) 0f else 1.5f * (1f - exp(raw * 1.0986f / MotionSpec.LAND_NOMINAL))
    /** 0..1 strain of the glass at [speed] dp/s. */
    fun strain(speed: Float) = window(MotionSpec.STRAIN_FROM, MotionSpec.STRAIN_FULL, abs(speed))

    /** Glass turns into the cover's gradient early, so nothing on the full player sits on glass and the shader's area stays small. */
    fun solid(p: Float) = window(0.10f, 0.42f, p)
    const val GLASS_UNTIL = 0.46f
    fun miniControls(p: Float) = 1f - window(0f, 0.20f, p)
    fun scrim(p: Float) = MotionSpec.DEPTH_SCRIM * p.coerceIn(0f, 1f)
    fun depth(p: Float) = mix(1f, MotionSpec.DEPTH_SCALE, p.coerceIn(0f, 1f))
    fun dockSink(p: Float) = ease(0f, 0.30f, p)
    fun dockFade(p: Float) = 1f - window(0.16f, 0.38f, p)
    /** The two pieces of glass flow into each other while the capsule leaves, then let go. */
    fun drop(p: Float) = ease(0f, 0.07f, p) * reach(p)
    /** On the way home the drop forms once and stays until the capsule has landed. */
    fun reach(p: Float) = 1f - ease(0.16f, 0.40f, p)

    const val GROUPS = 5
    internal val ARRIVALS = floatArrayOf(0.34f, 0.48f, 0.60f, 0.70f, 0.78f)
    /** Controls arrive one after another and all land with the sheet. */
    fun group(i: Int, p: Float): Float { val s = ARRIVALS[i.coerceIn(0, GROUPS - 1)]; return window(s, minOf(s + 0.34f, 1f), p) }
    /** Position of a spring with damping 0.8 at time [t] of its travel, scaled to end exactly at 1. */
    fun settle(t: Float): Float {
        if (t <= 0f) return 0f; if (t >= 1f) return 1f
        val z = MotionSpec.STAGGER_DAMPING; val q = sqrt(1f - z * z); val w = 7f
        fun x(s: Float) = 1f - exp(-z * w * s) * (cos(q * w * s) + z / q * sin(q * w * s))
        return x(t) / x(1f)
    }

    /** A quadratic path from [a] to [b]; the control point lies a little to the side, so the cover flies a gentle arc. */
    fun arcX(ax: Float, ay: Float, bx: Float, by: Float, t: Float): Float { val cx = (ax + bx) / 2f + abs(by - ay) * 0.07f * if (bx >= ax) 1f else -1f; return bezier(ax, cx, bx, t) }
    fun arcY(ay: Float, by: Float, t: Float): Float = bezier(ay, (ay + by) / 2f + abs(by - ay) * 0.04f, by, t)
    private fun bezier(a: Float, c: Float, b: Float, t: Float) = if (t in 0f..1f) { val u = 1f - t; u * u * a + 2f * u * t * c + t * t * b } else mix(a, b, t)

    /** Where a released player goes. [velocity] in dp/s, downwards positive. */
    fun opens(p: Float, velocity: Float, fromOpen: Boolean) = when {
        velocity >= MotionSpec.FLING -> false
        velocity <= -MotionSpec.FLING -> true
        fromOpen -> p >= MotionSpec.STAY_OPEN
        else -> p > 1f - MotionSpec.STAY_OPEN
    }

    // Lyrics: title and like button leave their row, and appear beside the small cover. Never drawn over the cover.
    fun leavesRow(w: Float) = 1f - window(0.05f, 0.36f, w)
    fun entersHead(w: Float) = window(0.86f, 1f, w)
    /** Words come in from the sung line outwards, once the cover has mostly left their place. */
    fun line(distance: Int, w: Float): Float { val s = 0.46f + 0.045f * abs(distance).coerceAtMost(5); return window(s, s + 0.30f, w) }
}

/** A rounded window onto a larger layer: the card while it grows, and the queue while it unfolds. */
data class WindowShape(val l: Float, val t: Float, val r: Float, val b: Float, val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(l, t, maxOf(l, r), maxOf(t, b), CornerRadius(radius, radius)))
}

enum class PlayerPanel { NONE, LYRICS, QUEUE }

/**
 * The player as one elastic object between the capsule in the dock and the full screen.
 *
 * [progress] is the spring itself and may swing past both ends. [p] is the logical progress made from it (0..1): layout,
 * clipping and opacity use only that, so no gap ever opens at a screen edge. The swing is shown separately, as safe
 * transforms: cover scale, surface ride, landing dip and compression. Taps, drags, Back and its preview all take the same
 * spring over from each other at any moment, keeping place and speed. Moving values are read while drawing or placing
 * layers only, so nothing recomposes on the way.
 */
@Stable
class PlayerMotion(private val scope: CoroutineScope, val density: Density) {
    val progress = Animatable(0f, 0.0005f)
    /** 1 while playing, a little smaller while paused. */
    val rest = Animatable(1f, 0.0005f)
    /** Lyrics and queue each have their own spring, so switching between them crosses over instead of starting again. */
    val lyrics = Animatable(0f, 0.0005f); val queue = Animatable(0f, 0.0005f)
    var panel by mutableStateOf(PlayerPanel.NONE); private set
    var lyricsShown by mutableStateOf(false); private set
    var queueShown by mutableStateOf(false); private set
    /** A finger on the resting capsule. */
    private val press = Animatable(0f, 0.001f)
    /** Surface tension between capsule and dock after the landing. */
    private val bond = Animatable(0f, 0.002f)

    /** Composed and measured, but not placed yet: prepared as soon as a finger lands on the capsule. */
    var ready by mutableStateOf(false); private set
    /** Placed and drawn. Changes only at the two ends of the motion. */
    var engaged by mutableStateOf(false); private set
    /** The card has reached the screen's edges; it stays there while the spring rebounds. */
    var landed by mutableStateOf(false); private set
    var opening = false; private set
    /** Short fades instead of movement; [instant] skips even those (Android's "Remove animations"). */
    var reduce = false; var instant = false
    var rtl = false
    /** Finger position in root px (unspecified: none), for the light. */
    var finger by mutableStateOf(Offset.Unspecified)
    /** Smoothed speed of the card in dp/s, opening positive. Drives the strain of the glass, also under a finger. */
    var flow by mutableFloatStateOf(0f); private set
    private var job: Job? = null
    private var cooling: Job? = null
    private var feeling: Job? = null

    /** The card's own coordinates, inside its transform: places measured against it are never bent by a press or a landing. */
    var base: androidx.compose.ui.layout.LayoutCoordinates? = null
    // Places in root px. Written by layout, read while drawing.
    var root by mutableStateOf(Size.Zero)
    var screenRadius = 0f
    var pill by mutableStateOf(Rect.Zero); var miniCover by mutableStateOf(Rect.Zero); var miniTitle by mutableStateOf(Rect.Zero); var miniArtist by mutableStateOf(Rect.Zero)
    var miniArtistAlpha: () -> Float = { 1f }
    var cover by mutableStateOf(Rect.Zero); var title by mutableStateOf(Rect.Zero); var artist by mutableStateOf(Rect.Zero); var trackRow by mutableStateOf(Rect.Zero); var thumb by mutableStateOf(Rect.Zero)
    var seek = Rect.Zero; var lyricsZone by mutableStateOf(Rect.Zero); var queueZone by mutableStateOf(Rect.Zero); var queueButton by mutableStateOf(Rect.Zero)

    /** At rest on the full screen. */
    val fullyOpen: Boolean get() = engaged && progress.value == 1f && !progress.isRunning
    /** Everything behind is hidden, even while the player still rebounds: nothing there needs drawing. */
    val covers: Boolean get() = engaged && if (reduce) progress.value >= 1f else landed
    /** What is moving right now, for the frame counters. Changes only at the ends of a motion. */
    val journey: String? by derivedStateOf { if (finger != Offset.Unspecified) "player drag" else if (progress.isRunning) (if (progress.targetValue > 0.5f) "player open" else "player close") else if (lyrics.isRunning) "lyrics panel" else if (queue.isRunning) "queue panel" else null }
    private fun px(v: Float) = v * density.density
    fun from(): Rect = if (pill.width > 0f) pill else Rect(px(16f), root.height - px(150f), root.width - px(16f), root.height - px(94f))
    /** A finger travelling from the capsule's top to the screen's top is the whole motion: 1:1. */
    val travel: Float get() = from().top.coerceAtLeast(1f)

    // ---------------- the spring, split into logic and swing ----------------
    fun p() = if (reduce) (if (engaged) 1f else 0f) else if (landed) 1f else progress.value.coerceIn(0f, 1f)
    /** Around 0; positive while the player swings past "open", very slightly negative in the rebound. */
    fun swing() = if (reduce || !landed) 0f else MotionMath.swing(progress.value)
    /** Landing force of the capsule on the dock. */
    fun landing() = if (reduce) 0f else MotionMath.landing(progress.value)
    /** The surface rides on the swing; the background behind it does not move. */
    fun surfaceY() = -px(MotionSpec.SURFACE_DP) * swing()

    // The capsule as a soft body: pressed by a finger, compressed when it lands. Applied to glass, content and card alike.
    fun dipY() = px(MotionSpec.LAND_DP) * landing()
    fun dockDipY() = px(MotionSpec.DOCK_DIP_DP) * landing()
    private fun pressed() = if (reduce) 0f else press.value * (1f - MotionMath.window(0f, 0.20f, p()))
    fun squashY() = 1f - MotionSpec.LAND_SQUASH * landing() - MotionSpec.PRESS_SQUASH * pressed()
    fun squashX() = 1f + 0.010f * landing() - 0.014f * pressed()

    // ---------------- geometry ----------------
    private fun lag() = MotionMath.strain(flow) * MotionMath.window(0f, 0.12f, p()) * (1f - MotionMath.window(0.5f, 0.9f, p()))
    private fun cardL(p: Float) = MotionMath.mix(from().left, 0f, p)
    private fun cardR(p: Float) = MotionMath.mix(from().right, root.width, p)
    /** Under speed the edge behind the movement trails a little: liquid being pulled. */
    fun cardTop(p: Float = p()) = (MotionMath.mix(from().top, 0f, p) - if (flow < 0f) px(8f) * lag() else 0f).coerceAtLeast(0f)
    /** The lower edge first lifts off the dock like a drop, then runs down to the screen's edge. */
    fun cardBottom(p: Float = p()): Float {
        val lift = px(MotionSpec.LIFT_DP) * MotionMath.ease(0f, 0.14f, p) * (1f - MotionMath.window(0.24f, 0.5f, p))
        val edge = MotionMath.mix(from().bottom, root.height, MotionMath.ease(0.22f, 1f, p)) - lift + if (flow > 0f) px(10f) * lag() else 0f
        // Never cuts through the lines under the cover.
        return if (p <= 0f || p >= 1f || artist.height <= 0f || miniArtist.height <= 0f) edge else maxOf(edge, minOf(textTop(true) + artist.height + px(10f) * MotionMath.window(0f, 0.1f, p), root.height))
    }
    fun cardRadius(p: Float = p()): Float { val start = from().height / 2f; val mid = px(MotionSpec.SHEET_RADIUS_DP)
        return if (p < 0.4f) MotionMath.mix(start, mid, p / 0.4f) else MotionMath.mix(mid, screenRadius, MotionMath.ease(0.86f, 1f, p)) }
    fun cardShape(): WindowShape { val p = p(); return WindowShape(cardL(p), cardTop(p), cardR(p), cardBottom(p), cardRadius(p)) }
    fun cardContains(o: Offset): Boolean { val p = p(); return o.x in cardL(p)..cardR(p) && o.y in cardTop(p)..cardBottom(p) }
    /** On the screen's edges there is nothing to clip. */
    val clips: Boolean get() = !reduce && !landed

    /** The cover's own progress: it does swing past its place, by 3 to 5 %. */
    private fun coverP() = if (reduce) 1f else if (landed) 1f + swing() else p()
    private fun lyricsCoverP(): Float { val w = lyrics.value; return if (w > 1f) 1f + (w - 1f) * 0.35f else w }
    fun lyricsP() = lyrics.value.coerceIn(0f, 1f)
    val coverSide: Float get() = MotionMath.mix(miniCoverRect().width, MotionMath.mix(cover.width * rest.value, thumb.width, lyricsCoverP()), coverP())
    private fun miniCoverRect(): Rect = if (miniCover.width > 0f) miniCover else from().let { Rect(it.left + px(8f), it.top + px(8f), it.left + px(48f), it.top + px(48f)) }
    private fun coverEndX(w: Float) = MotionMath.arcX(cover.center.x, cover.center.y, thumb.center.x, thumb.center.y, w)
    private fun coverEndY(w: Float) = MotionMath.mix(cover.center.y, thumb.center.y, w)
    fun coverX(): Float { val w = lyricsCoverP(); val m = miniCoverRect(); return MotionMath.arcX(m.center.x, m.center.y, coverEndX(w), coverEndY(w), minOf(coverP(), 1f)) }
    fun coverY(): Float = MotionMath.arcY(miniCoverRect().center.y, coverEndY(lyricsCoverP()), minOf(coverP(), 1f))

    // Title and artist: mini-player line → own row → beside the small cover while the lyrics are open.
    private val inHead: Boolean get() = lyrics.value >= 0.5f
    private fun own(isArtist: Boolean) = if (isArtist) artist else title
    private fun mini(isArtist: Boolean) = if (isArtist) miniArtist else miniTitle
    private fun headScale(isArtist: Boolean): Float {
        val room = (trackRow.width - thumb.width - px(12f) - px(84f)).coerceAtLeast(px(60f)); val w = own(isArtist).width
        return minOf(if (isArtist) 0.93f else 0.90f, if (w > 0f) room / w else 1f)
    }
    private fun headTop(isArtist: Boolean): Float { val t = title.height * headScale(false); val a = artist.height * headScale(true); val top = thumb.center.y - (t + a) / 2f; return if (isArtist) top + t else top }
    private fun endTop(isArtist: Boolean) = if (inHead) headTop(isArtist) + px(14f) * (1f - MotionMath.ease(0.5f, 1f, lyricsP())) else own(isArtist).top - px(36f) * lyricsP()
    fun textScale(isArtist: Boolean, start: Float) = MotionMath.mix(start, if (inHead) headScale(isArtist) else 1f, p())
    /** Shift of the line's starting edge (left, or right in RTL). */
    fun textX(isArtist: Boolean): Float {
        val o = own(isArtist); val m = mini(isArtist); val edge = if (rtl) o.right else o.left; val start = if (rtl) m.right else m.left
        val p = p(); var x = MotionMath.mix(start, if (!inHead) edge else if (rtl) thumb.left - px(12f) else thumb.right + px(12f), p)
        // While the line still stands beside the growing cover it keeps its distance; once it has stepped below, it is free.
        val beside = if (inHead || p <= 0f) 0f else 1f - MotionMath.window(0.10f, 0.15f, p)
        if (beside > 0f) { val clear = if (rtl) coverX() - coverSide / 2f - px(12f) else coverX() + coverSide / 2f + px(12f); x += (if (rtl) minOf(clear - x, 0f) else maxOf(clear - x, 0f)) * beside }
        return x - edge
    }
    fun textAlpha(isArtist: Boolean) = headAlpha() * if (isArtist) MotionMath.mix(miniArtistAlpha(), 1f, MotionMath.window(0f, 0.4f, p())) else 1f
    fun headAlpha() = if (inHead) MotionMath.entersHead(lyricsP()) else MotionMath.leavesRow(lyricsP())
    /** Top of the line. Under the cover it steps down far enough that the growing cover never runs over it. */
    fun textTop(isArtist: Boolean): Float {
        val p = p(); val y = MotionMath.mix(mini(isArtist).top, endTop(isArtist), p)
        if (inHead) return y
        val floor = coverY() + coverSide / 2f + px(12f) + if (isArtist) title.height * MotionMath.mix(0.75f, 1f, p) else 0f
        return y + (floor - y).coerceAtLeast(0f) * MotionMath.ease(0.01f, 0.12f, p) * (1f - MotionMath.window(0.92f, 1f, p))
    }
    /** Everything under the cover moves as one block with the title, so nothing slides over anything else. */
    fun blockShift(): Float = if (reduce || inHead || title.height <= 0f || miniTitle.height <= 0f || p() >= 1f) 0f else (textTop(false) - title.top).coerceAtLeast(0f)
    /** Like and more travel with the title. */
    fun rowShift(): Float = if (inHead) thumb.center.y - trackRow.center.y + px(14f) * (1f - MotionMath.ease(0.5f, 1f, lyricsP())) else -px(36f) * lyricsP()

    // ---------------- glass ----------------
    fun fillGlass(pieces: GlassPieces, mood: GlassMood) {
        val r = from(); val sx = squashX(); val sy = squashY(); val dip = dipY()
        fun put(l: Float, t: Float, rr: Float, b: Float, rad: Float, a: Float) { val c = r.center; pieces.set(2, c.x + (l - c.x) * sx, c.y + (t - c.y) * sy + dip, c.x + (rr - c.x) * sx, c.y + (b - c.y) * sy + dip, rad * sy, a) }
        if (!engaged || reduce) {
            mood.merge = 0f; mood.strain = 0f; mood.flow = 0f; mood.moving = false; mood.squircle = 0f; mood.lightX = -0.45f; mood.lightY = -0.89f
            if (press.value != 0f && pieces.on(2)) put(pieces.rect[8], pieces.rect[9], pieces.rect[10], pieces.rect[11], pieces.radius[2], pieces.fade[2])
            return
        }
        val p = p()
        mood.moving = true; mood.squircle = 0.2f * MotionMath.window(0.05f, 0.35f, p)
        mood.merge = px(MotionSpec.DROP_DP) * maxOf(if (opening) MotionMath.drop(p) else if (bond.value > 0f) 0f else MotionMath.reach(p), bond.value)
        mood.strain = MotionMath.strain(flow); mood.flow = if (flow >= 0f) mood.strain else -mood.strain
        if (p < MotionMath.GLASS_UNTIL) put(cardL(p), cardTop(p), cardR(p), cardBottom(p), cardRadius(p), 1f - MotionMath.window(MotionMath.GLASS_UNTIL - 0.06f, MotionMath.GLASS_UNTIL, p)) else pieces.clear(2)
        val f = finger
        if (f != Offset.Unspecified) { val dx = f.x - (cardL(p) + cardR(p)) / 2f; val dy = f.y - (cardTop(p) + cardBottom(p)) / 2f - px(80f); val n = sqrt(dx * dx + dy * dy).coerceAtLeast(1f); mood.lightX = dx / n; mood.lightY = dy / n }
        else { mood.lightX = -0.45f; mood.lightY = -0.89f }
    }

    // ---------------- moves ----------------
    fun prepare() { if (ready) return; ready = true; cooling?.cancel(); cooling = scope.launch { delay(500); if (!engaged) ready = false } }
    /** The capsule gives way under the finger at once, before anybody knows whether it is a tap or a drag. */
    fun touch(down: Boolean) { if (reduce) return; scope.launch(start = CoroutineStart.UNDISPATCHED) { press.animateTo(if (down) 1f else 0f, if (down) spring(0.85f, 1_100f, 0.001f) else spring(0.50f, 420f, 0.001f)) } }

    private fun <T> spec(full: AnimationSpec<T>): AnimationSpec<T> = if (instant) snap() else if (reduce) tween(MotionSpec.REDUCED_MS, easing = LinearEasing) else full

    private fun run(open: Boolean, velocity: Float) {
        opening = open
        if (open) { ready = true; engaged = true } else if (landed) { landed = false; if (progress.value < 1f && progress.value > 0.98f) scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(1f) } }
        job?.cancel()
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var touched = false
            if (open && !reduce) landed = progress.value >= 1f
            progress.animateTo(if (open) 1f else 0f, spec(if (open) MotionSpec.open() else MotionSpec.close()), if (reduce) 0f else velocity.coerceIn(-14f, 14f)) {
                if (reduce) return@animateTo
                if (open && !landed && value >= 1f) landed = true
                if (!open && !touched && value <= 0f) { touched = true; land() }
            }
            if (open) { if (!reduce) landed = true } else {
                engaged = false; ready = false; landed = false; clearPanels()
                if (!touched) docked?.invoke()
            }
        }
        feel()
    }
    private fun land() { docked?.invoke(); scope.launch(start = CoroutineStart.UNDISPATCHED) { bond.snapTo(1f); bond.animateTo(0f, spring(1f, 150f, 0.002f)) } }
    /** Soft tick at the moment the capsule touches the dock. */
    var docked: (() -> Unit)? = null

    /** Follows the card's speed for as long as anything moves, then stops: no frames are produced at rest. */
    private fun feel() {
        if (reduce || feeling?.isActive == true) return
        feeling = scope.launch {
            var last = progress.value; var at = 0L; var quiet = 0
            while (quiet < 4) withFrameNanos { now ->
                val dt = (now - at) / 1e9f
                if (at != 0L && dt > 0f) {
                    val v = (progress.value - last) * travel / density.density / dt
                    flow += (v - flow) * (1f - exp(-dt / 0.045f))
                    quiet = if (v == 0f && abs(flow) < 40f) quiet + 1 else 0
                }
                last = progress.value; at = now
            }
            flow = 0f
        }
    }

    /** Follows the app's own open flag. Does nothing when a gesture already sent the player there. */
    fun request(open: Boolean) { if (open != opening || open && !engaged) run(open, progress.velocity) }
    fun release(open: Boolean, velocityPx: Float) = run(open, -velocityPx / travel)
    fun reset() { opening = false; job?.cancel(); job = scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(0f); bond.snapTo(0f); engaged = false; ready = false; landed = false; clearPanels() } }
    private suspend fun clearPanels() { panelJobs.forEach { it?.cancel() }; panel = PlayerPanel.NONE; lyrics.snapTo(0f); queue.snapTo(0f); lyricsShown = false; queueShown = false }

    /** A finger lands on the moving player: it stops right there. Returns the speed it had (progress per second). */
    fun hold(): Float { val v = progress.velocity; job?.cancel(); scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.stop() }; return v }
    /** [value] is unlimited: beyond the ends the same soft limits that shape the bounce resist the finger. */
    fun drag(value: Float) {
        ready = true; engaged = true
        landed = value >= 1f && !reduce
        scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(if (reduce) value.coerceIn(0f, 1f) else value.coerceIn(-0.6f, 1.6f)) }
        feel()
    }
    /** Predictive back: the card shrinks toward the dock, quickly first, then slower. */
    fun preview(fraction: Float) {
        if (reduce) return
        val t = 1f - (1f - fraction.coerceIn(0f, 1f)).let { it * it }
        job?.cancel(); landed = false; scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(1f - MotionSpec.BACK_PREVIEW * t) }; feel()
    }

    private val panelJobs = arrayOfNulls<Job>(2)
    /** One panel at a time is wanted, but both may be on their way: lyrics fold while the queue unfolds over them. */
    fun showPanel(to: PlayerPanel) {
        if (to == panel) return
        panel = to
        if (to == PlayerPanel.LYRICS) lyricsShown = true; if (to == PlayerPanel.QUEUE) queueShown = true
        move(0, lyrics, to == PlayerPanel.LYRICS, lyricsShown) { lyricsShown = false }
        move(1, queue, to == PlayerPanel.QUEUE, queueShown) { queueShown = false }
    }
    private fun move(i: Int, a: Animatable<Float, AnimationVector1D>, open: Boolean, shown: Boolean, gone: () -> Unit) {
        if (!shown) return
        panelJobs[i]?.cancel()
        panelJobs[i] = scope.launch(start = CoroutineStart.UNDISPATCHED) { a.animateTo(if (open) 1f else 0f, spec(MotionSpec.panel(open))); if (!open) gone() }
    }
    suspend fun playing(on: Boolean) { val to = if (on) 1f else MotionSpec.PAUSED_COVER; if (reduce) rest.snapTo(1f) else rest.animateTo(to, spring(0.62f, MotionSpec.OPEN_STIFFNESS, 0.0005f)) }
}

/** Lets tests look at the running motion. */
internal object MotionProbe { var latest: java.lang.ref.WeakReference<PlayerMotion>? = null }

@Composable
fun rememberPlayerMotion(density: Density, reduce: Boolean, instant: Boolean = false): PlayerMotion {
    val scope = rememberCoroutineScope()
    return remember(density) { PlayerMotion(scope, density).also { MotionProbe.latest = java.lang.ref.WeakReference(it) } }.also { it.reduce = reduce || instant; it.instant = instant }
}

/**
 * One detector for the whole screen: up from the capsule, down on the open player. It locks to vertical movement, so
 * song swipes, the seek bar, lists and taps keep their own gestures. Touching the moving player stops it in place; a
 * quick tap on a closing player sends it back up.
 */
suspend fun PointerInputScope.playerDrag(m: PlayerMotion, view: View, enabled: () -> Boolean, onSettled: (Boolean) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (!enabled()) return@awaitEachGesture
    val at = down.position
    val wasOpen = m.engaged
    // Once the card is on the screen's edges, only its last soft rebound is left: buttons, lists and the cover work again.
    val moving = wasOpen && m.progress.isRunning && !m.landed
    val mine = if (moving) m.cardContains(at) else if (wasOpen) !(m.seek.contains(at) || m.panel == PlayerPanel.LYRICS && m.lyricsZone.contains(at) || m.panel == PlayerPanel.QUEUE && m.queueZone.contains(at) || m.panel == PlayerPanel.NONE && m.cover.contains(at)) else m.pill.contains(at)
    if (!mine) return@awaitEachGesture
    if (!wasOpen) { m.prepare(); m.touch(true) }
    try {
        val speed = if (moving) m.hold() else 0f
        val fromOpen = m.opening
        val tracker = VelocityTracker().apply { addPointerInputChange(down) }
        var dy = 0f
        val first = awaitVerticalTouchSlopOrCancellation(down.id) { change, over -> if (wasOpen || over < 0f) { change.consume(); dy = over } }
        if (first == null) {
            if (moving) {
                val c = currentEvent.changes.firstOrNull { it.id == down.id }
                val tap = c != null && !c.pressed && c.uptimeMillis - down.uptimeMillis < 300
                val open = fromOpen || tap
                m.release(open, -speed * m.travel); if (open != fromOpen) onSettled(open)
            }
            return@awaitEachGesture
        }
        m.hold()
        val start = m.progress.value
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
    } finally { if (!wasOpen) m.touch(false) }
}
