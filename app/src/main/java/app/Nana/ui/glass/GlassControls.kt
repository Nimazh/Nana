package app.Nana.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** True when the user (or Android) asked for less movement. */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** A press on glass: it swells 6 %, leans up to 2 dp toward the finger and answers a tap with one faint ring. */
@Stable
class GlassPress {
    internal val swell = Animatable(0f); internal val leanX = Animatable(0f); internal val leanY = Animatable(0f)
    internal val ring = Animatable(1f); internal var ringAt = Offset.Zero
    /** 0..1 bump for a state change (play/pause). */
    internal val pulse = Animatable(0f)
    suspend fun bump() { pulse.snapTo(1f); pulse.animateTo(0f, spring(0.5f, 420f)) }
}
@Composable fun rememberGlassPress() = remember { GlassPress() }

private val RimBrush = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.42f), 0.5f to Color.White.copy(alpha = 0.10f), 1f to Color.White.copy(alpha = 0.22f))

/** Follows the finger without taking the click away from whoever handles it. */
fun Modifier.glassPress(s: GlassPress, enabled: Boolean): Modifier = if (!enabled) this else this.pointerInput(s) {
    val lean = 2.dp.toPx()
    kotlinx.coroutines.coroutineScope { awaitEachGesture {
        val d = awaitFirstDown(requireUnconsumed = false)
        launch { s.swell.animateTo(1f, spring(0.62f, 700f)) }
        var up = false; var at = d.position
        while (true) {
            val e = awaitPointerEvent(); val c = e.changes.firstOrNull { it.id == d.id } ?: break
            at = c.position
            val dx = at.x - size.width / 2f; val dy = at.y - size.height / 2f; val n = max(1f, sqrt(dx * dx + dy * dy)); val k = min(1f, n / size.width) * lean
            launch { s.leanX.snapTo(dx / n * k) }; launch { s.leanY.snapTo(dy / n * k) }
            if (!c.pressed) { up = at.x in 0f..size.width.toFloat() && at.y in 0f..size.height.toFloat(); break }
            if (c.isConsumed) break
        }
        launch { s.swell.animateTo(0f, spring(0.55f, 420f)) }; launch { s.leanX.animateTo(0f, spring(0.6f, 500f)) }; launch { s.leanY.animateTo(0f, spring(0.6f, 500f)) }
        if (up) { s.ringAt = at; launch { s.ring.snapTo(0f); s.ring.animateTo(1f, tween(460, easing = FastOutSlowInEasing)) } }
    } }
}
/** Where [glassPress] shows: scale and lean, in the draw phase. */
fun Modifier.glassSwell(s: GlassPress) = graphicsLayer {
    val k = 1f + 0.06f * s.swell.value + 0.05f * s.pulse.value
    scaleX = k; scaleY = k; translationX = s.leanX.value; translationY = s.leanY.value
}

/** A small disc of clear glass over a plain backdrop: tint, rim and the ring of a tap. Never bends text. */
fun DrawScope.glassDisc(s: GlassPress?, strength: Float = 1f, radius: Float = size.minDimension / 2f) {
    if (strength <= 0f) return
    val c = Offset(size.width / 2, size.height / 2)
    drawCircle(Color.White, radius, c, alpha = (0.07f + 0.05f * (s?.swell?.value ?: 0f)) * strength)
    drawCircle(RimBrush, radius - 0.5.dp.toPx(), c, alpha = strength, style = Stroke(1.dp.toPx()))
    val t = s?.ring?.value ?: 1f
    if (t < 1f) drawCircle(Color.White, radius * (0.25f + 0.75f * t), c, alpha = 0.30f * (1f - t) * strength, style = Stroke((3f * (1f - t) + 0.5f).dp.toPx()))
}

/** Round glass button: 48 dp to touch, a smaller disc to see. */
@Composable
fun GlassButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 48.dp, disc: Dp = 40.dp, discAtRest: Float = 1f, press: GlassPress = rememberGlassPress(), content: @Composable () -> Unit) {
    val still = LocalReduceMotion.current
    Box(
        modifier.size(size).glassPress(press, !still)
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.glassSwell(press)
            .drawBehind { val rest = if (still) discAtRest else max(discAtRest, max(press.swell.value, 1f - press.ring.value)); glassDisc(press, rest.coerceIn(0f, 1f), disc.toPx() / 2f) },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Play and pause are one shape: two bars whose inner corners slide into a triangle. Always points right, as on Android. */
@Composable
fun PlayPauseGlyph(playing: Boolean, color: Color, size: Dp, modifier: Modifier = Modifier) {
    val still = LocalReduceMotion.current
    val t = animateFloatAsState(if (playing) 1f else 0f, if (still) snap() else spring(0.78f, 520f), label = "playPause")
    val path = remember { Path() }
    Box(modifier.size(size).drawBehind { playPause(path, t.value, color) })
}

private fun DrawScope.playPause(path: Path, t: Float, color: Color) {
    val u = size.minDimension / 24f
    fun m(a: Float, b: Float) = (a + (b - a) * t) * u
    path.rewind()
    // Left half: triangle's base part ↔ left bar. Right half: triangle's tip ↔ right bar.
    path.moveTo(m(8.6f, 7f), m(6.2f, 6f)); path.lineTo(m(13.2f, 9.4f), m(9.15f, 6f)); path.lineTo(m(13.2f, 9.4f), m(14.85f, 18f)); path.lineTo(m(8.6f, 7f), m(17.8f, 18f)); path.close()
    path.moveTo(m(13.0f, 14.6f), m(9.0f, 6f)); path.lineTo(m(17.8f, 17f), m(12f, 6f)); path.lineTo(m(17.8f, 17f), m(12f, 18f)); path.lineTo(m(13.0f, 14.6f), m(15.0f, 18f)); path.close()
    drawPath(path, color); drawPath(path, color, style = Stroke(1.5f * u, join = StrokeJoin.Round, cap = StrokeCap.Round))
}
