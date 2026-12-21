package app.luma.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.luma.R
import app.luma.data.Track
import app.luma.ui.components.artModel
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.ceil

/** Decelerate(2.5): fast initial expansion, gentle settle. Same curve as the widget's XML animations. */
val ExpandEasing = Easing { t -> 1f - Math.pow((1.0 - t), 5.0).toFloat() }
private val SpinDown = Easing { t -> 1f - (1f - t) * (1f - t) }
private fun smooth(e0: Float, e1: Float, x: Float): Float { val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Motion state of the in-app record preview: one angle and one record→cover progress drive everything. */
class RecordMotion {
    val angle = Animatable(0f)
    val cover = Animatable(0f)
    var spinning by mutableStateOf(false)
}

/**
 * The Spinning Record, animated in Nana with Compose (not the launcher widget): clockwise rotation at 107 °/s
 * around the spindle, a natural spin-down on pause, and a record → cover transformation where the circular mask
 * really becomes the rounded square while the art moves down and grows, the hub and shadow fade, and the art covers
 * the stationary text. Interrupting reverses from the current progress.
 */
@Composable
fun SpinningRecordPreview(
    track: Track?, playing: Boolean, positionMs: Long, durationMs: Long, dark: Boolean, spin: Boolean, coverMotion: Boolean,
    modifier: Modifier = Modifier, motion: RecordMotion = remember { RecordMotion() }, demo: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var coverWanted by remember { mutableStateOf(false) }
    // Continuous rotation while playing (and the record is showing); spin-down when it stops.
    LaunchedEffect(playing && spin, demo) {
        if (demo) return@LaunchedEffect
        if (playing && spin) {
            motion.spinning = true
            var last = withFrameNanosCompat()
            while (isActive) {
                val t = withFrameNanosCompat()
                if (motion.cover.value == 0f && !motion.cover.isRunning) motion.angle.snapTo(motion.angle.value + (t - last) / 1e9f * 107.1f)
                last = t
            }
        } else if (motion.spinning) {
            motion.spinning = false
            motion.angle.animateTo(motion.angle.value + 24f, tween(650, easing = SpinDown))
        }
    }
    suspend fun toCover() {
        if (coverMotion) {
            if (motion.cover.value == 0f) {
                val target = ceil(motion.angle.value / 360f) * 360f
                val r = target - motion.angle.value
                motion.angle.animateTo(target, tween((180 + r * 1.2f).toInt(), easing = SpinDown))
            }
            motion.cover.animateTo(1f, tween((760 * (1f - motion.cover.value)).toInt().coerceAtLeast(1), easing = ExpandEasing))
        } else motion.cover.snapTo(1f)
    }
    suspend fun toRecord() {
        if (coverMotion) motion.cover.animateTo(0f, tween((730 * motion.cover.value).toInt().coerceAtLeast(1), easing = ExpandEasing)) else motion.cover.snapTo(0f)
    }
    // Reference sequence (the video, without its edit): spin ≈ 2 s, slow to upright, expand, hold, reverse, spin.
    LaunchedEffect(demo) {
        if (!demo) return@LaunchedEffect
        while (isActive) {
            motion.cover.snapTo(0f)
            motion.angle.snapTo(motion.angle.value % 360f)
            motion.angle.animateTo(motion.angle.value + 107.1f * 1.97f, tween(1970, easing = LinearEasing))
            toCover(); delay(600); toRecord()
            motion.angle.animateTo(motion.angle.value + 107.1f * 1.2f, tween(1200, easing = LinearEasing))
        }
    }
    BoxWithConstraints(modifier.aspectRatio(1f)) {
        val S = with(LocalDensity.current) { maxWidth.toPx() }
        val side = maxWidth
        val p = motion.cover.value
        val cardTop = if (dark) Color(0xFF26262A) else Color(0xFFDEDEE0)
        val cardBottom = if (dark) Color(0xFF141416) else Color(0xFFCBCBCD)
        val text = if (dark) Color(0xFFF2F2F4) else Color(0xFF111113)
        val muted = if (dark) Color(0xFF8E8E93) else Color(0xFF737377)
        val cardShape = RoundedCornerShape(side * 0.14f)
        Box(Modifier.fillMaxSize().clip(cardShape).background(Brush.verticalGradient(listOf(cardTop, cardBottom)))
            .clickable(role = Role.Button) { scope.launch { coverWanted = !coverWanted; if (coverWanted) toCover() else toRecord() } }
            .semantics { contentDescription = "Spinning Record preview" }) {
            // Shadow under the disc's lower edge.
            Box(Modifier.fillMaxSize().alpha(1f - smooth(0f, 0.3f, p)).drawBehind {
                drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = if (dark) 0.42f else 0.22f), Color.Transparent),
                    center = Offset(size.width / 2, size.height * -0.02f), radius = size.width * 0.56f), radius = size.width * 0.56f, center = Offset(size.width / 2, size.height * -0.02f))
            })
            // Stationary text (covered by the art as it expands).
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(side * 0.545f))
                Image(painterResource(if (playing) R.drawable.ic_widget_wave else R.drawable.ic_widget_pause), null,
                    Modifier.height(side * 0.045f), colorFilter = ColorFilter.tint(muted))
                Spacer(Modifier.height(side * 0.06f))
                val st = TextStyle(textDirection = TextDirection.Content, textAlign = TextAlign.Center)
                Text1(track?.artist ?: "Not playing", st.copy(color = muted, fontSize = (side.value * 0.048f).sp), side)
                Text1(track?.title ?: "Tap to open Nana", st.copy(color = text, fontSize = (side.value * 0.052f).sp, fontWeight = FontWeight.Bold), side)
                Spacer(Modifier.height(side * 0.012f))
                val f = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                Box(Modifier.width(side * 0.087f).height(side * 0.01f).clip(CircleShape).background(if (dark) Color(0x33FFFFFF) else Color(0x2E000000))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(f).clip(CircleShape).background(if (dark) Color(0xFFEDEDEF) else Color(0xFF242426)))
                }
                Spacer(Modifier.height(side * 0.016f))
                Row {
                    androidx.compose.material3.Text(fmt(positionMs), color = text, fontSize = (side.value * 0.05f).sp, fontWeight = FontWeight.Bold)
                    androidx.compose.material3.Text(" / " + fmt(durationMs), color = muted, fontSize = (side.value * 0.05f).sp)
                }
            }
            // The one piece of artwork: a circle (record) that becomes the rounded square (cover).
            val centerY = lerp(-0.047f, 0.5f, p) * S
            val corner = lerp(0.5f, 0.14f, p)
            Box(
                Modifier.size(side).offset { IntOffset(0, (centerY - S / 2).toInt()) }
                    .clip(RoundedCornerShape(percent = (corner * 100).toInt()))
                    .background(Color(0xFF2A2A2F)),
            ) {
                if (track?.art != null) AsyncImage(artModel(track.art), null, Modifier.fillMaxSize().graphicsLayer { rotationZ = motion.angle.value % 360f }, contentScale = ContentScale.Crop)
                else Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF3E3E44), Color(0xFF1C1C20)))))
                // Hub (fades as the record becomes the cover) and rim.
                Box(Modifier.fillMaxSize().alpha(1f - smooth(0.1f, 0.5f, p)).drawBehind {
                    drawCircle(Color.Black.copy(alpha = 0.18f), radius = size.width / 2 - size.width * 0.007f, style = Stroke(size.width * 0.014f))
                    drawCircle(Color(0xC8DADADD), radius = size.width * 0.135f)
                    drawCircle(Color.White.copy(alpha = 0.66f), radius = size.width * 0.095f, style = Stroke(size.width * 0.006f))
                    drawCircle(Color(0xDC9C9CA2), radius = size.width * 0.02f)
                })
            }
        }
    }
}

@Composable
private fun Text1(s: String, style: TextStyle, side: Dp) =
    androidx.compose.material3.Text(s, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = side * 0.06f))

private fun fmt(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }

private suspend fun withFrameNanosCompat(): Long = withFrameNanos { it }

/** The Dark Player at the reference's proportions, with the current track. Static (the widget itself has no motion). */
@Composable
fun DarkPlayerPreview(track: Track?, playing: Boolean, liked: Boolean, positionMs: Long, durationMs: Long, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.aspectRatio(1f)) {
        val side = maxWidth
        val shape = RoundedCornerShape(side * 0.145f)
        Box(Modifier.fillMaxSize().clip(shape).background(Color(0xFF1E1E20)).padding(side * 0.026f).clip(RoundedCornerShape(side * 0.125f)).background(Color(0xFF070708))) {
            if (track?.art != null) AsyncImage(artModel(track.art), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0xF2050506), 0.22f to Color(0xD9050506), 0.45f to Color(0x8C050506),
                0.5f to Color(0x80050506), 0.66f to Color(0xB8050506), 1f to Color(0xE0050506))))
        }
        val s = side.value
        Row(Modifier.fillMaxWidth().padding(top = side * 0.071f, start = side * 0.084f, end = side * 0.073f).height(side * 0.155f), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(side * 0.129f).clip(CircleShape).background(Color(0xFF2A2A2E))) {
                if (track?.art != null) AsyncImage(artModel(track.art), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Spacer(Modifier.width(side * 0.028f))
            Column(Modifier.weight(1f)) {
                androidx.compose.material3.Text(track?.artist ?: "Nana", color = Color.White, fontWeight = FontWeight.Bold, fontSize = (s * 0.048f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                androidx.compose.material3.Text(track?.title ?: "Not playing", color = Color.White.copy(alpha = 0.65f), fontSize = (s * 0.04f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Image(painterResource(R.drawable.ic_wd_open), null, Modifier.size(side * 0.152f))
            Spacer(Modifier.width(side * 0.022f))
            Image(painterResource(if (liked) R.drawable.ic_wd_heart else R.drawable.ic_wd_heart_outline), null, Modifier.size(side * 0.155f))
        }
        Row(Modifier.fillMaxWidth().padding(start = side * 0.112f, end = side * 0.122f).offset(y = side * 0.522f)) {
            androidx.compose.material3.Text(fmt(positionMs), color = Color.White, fontSize = (s * 0.042f).sp)
            Spacer(Modifier.weight(1f))
            androidx.compose.material3.Text("-" + fmt((durationMs - positionMs).coerceAtLeast(0)), color = Color.White, fontSize = (s * 0.042f).sp)
        }
        val f = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        Box(Modifier.padding(start = side * 0.105f).offset(y = side * 0.601f).width(side * 0.79f).height(side * 0.014f).clip(CircleShape).background(Color(0x40FFFFFF))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(f).clip(CircleShape).background(Color.White))
        }
        Row(Modifier.fillMaxWidth().offset(y = side * 0.671f).height(side * 0.254f), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(side * 0.121f))
            Image(painterResource(R.drawable.ic_wd_prev), null, Modifier.size(side * 0.202f))
            Spacer(Modifier.width(side * 0.0565f))
            Image(painterResource(if (playing) R.drawable.ic_wd_pause else R.drawable.ic_wd_play), null, Modifier.size(side * 0.253f))
            Spacer(Modifier.width(side * 0.049f))
            Image(painterResource(R.drawable.ic_wd_next), null, Modifier.size(side * 0.197f))
        }
    }
}
