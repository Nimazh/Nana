package app.Nana.ui.listening

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.Nana.ui.glass.LocalReduceMotion
import app.Nana.ui.theme.LocalPalette
import app.Nana.ui.theme.Nana
import java.time.LocalDate
import java.time.format.TextStyle as DayStyle
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The day as a record: fine grooves, and the red ring that fills towards the goal. Past 100 % the ring laps itself; the
 * shadow under its head shows where it is. Moves on one spring when the value changes, and draws nothing at rest.
 */
@Composable
fun VinylRing(progress: Float, modifier: Modifier = Modifier, stroke: Dp = 18.dp, hasGoal: Boolean = true, celebrate: Int = 0, content: @Composable BoxScope.() -> Unit = {}) {
    val p = LocalPalette.current; val still = LocalReduceMotion.current
    val shown = remember { Animatable(if (still) progress else 0f) }; val pulse = remember { Animatable(1f) }
    LaunchedEffect(progress, still) { if (still) shown.snapTo(progress) else shown.animateTo(progress, spring(0.78f, 90f, 0.0005f)) }
    LaunchedEffect(celebrate) { if (celebrate > 0 && !still) { pulse.snapTo(0f); pulse.animateTo(1f, tween(900)) } }
    Box(modifier.drawWithCache {
        val w = stroke.toPx(); val c = Offset(size.width / 2, size.height / 2); val r = size.minDimension / 2 - w / 2 - 6.dp.toPx(); val disc = r - w / 2 - 5.dp.toPx(); val hair = 1f
        val sheen = Brush.sweepGradient(0f to Color.White.copy(alpha = 0f), 0.10f to Color.White.copy(alpha = 0.07f), 0.20f to Color.White.copy(alpha = 0f), 0.50f to Color.White.copy(alpha = 0f), 0.60f to Color.White.copy(alpha = 0.05f), 0.70f to Color.White.copy(alpha = 0f), 1f to Color.White.copy(alpha = 0f), center = c)
        val body = Brush.radialGradient(listOf(Color(0xFF1B1B1D), Color(0xFF0D0D0E)), c, disc)
        onDrawBehind {
            drawCircle(body, disc, c); var g = disc - 3.dp.toPx(); val inner = disc * 0.66f; var k = 0
            while (g > inner) { drawCircle(Color.White, g, c, alpha = if (k % 5 == 0) 0.075f else 0.035f, style = Stroke(hair)); g -= 3.dp.toPx(); k++ }
            drawCircle(sheen, disc, c)
            drawCircle(if (hasGoal) p.accent else p.text, r, c, alpha = if (hasGoal) 0.16f else 0.07f, style = Stroke(w))
            if (hasGoal) ring(shown.value.coerceAtLeast(0f), c, r, w, p.accent)
            val b = pulse.value; if (b < 1f) drawCircle(p.accent, r + w / 2 + 14.dp.toPx() * b, c, alpha = 0.5f * (1f - b), style = Stroke(2.dp.toPx() * (1f - b) + 0.5f))
        }
    }, contentAlignment = Alignment.Center, content = content)
}

private fun DrawScope.ring(v: Float, c: Offset, r: Float, w: Float, color: Color) {
    if (v <= 0.0005f) return
    val box = Offset(c.x - r, c.y - r); val s = Size(r * 2, r * 2); val lap = v >= 1f; val part = if (lap) v - kotlin.math.floor(v) else v
    val a = Math.toRadians(-90.0 + 360.0 * part); val head = Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat())
    if (lap) {
        drawCircle(color, r, c, style = Stroke(w))
        // The head of the next lap lies on top of the finished ring.
        val ahead = Math.toRadians(-90.0 + 360.0 * part + 6); drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent), Offset(c.x + r * cos(ahead).toFloat(), c.y + r * sin(ahead).toFloat()), w * 0.75f), w * 0.75f, Offset(c.x + r * cos(ahead).toFloat(), c.y + r * sin(ahead).toFloat()))
        drawArc(color, -90f + 360f * part - 40f, 40f, false, box, s, style = Stroke(w, cap = StrokeCap.Round))
    } else drawArc(color, -90f, 360f * part, false, box, s, style = Stroke(w, cap = StrokeCap.Round))
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0f)), head, w * 0.55f), w * 0.55f, head)
}

/** One bar to draw. [known] false: a hollow mark instead of a zero. */
data class ChartBar(val value: Long, val known: Boolean, val current: Boolean, val axis: String, val label: String)

/**
 * Bars for hours, days, months or years. Tap or drag to inspect. A change of values grows out of the old picture. Reads
 * from right to left in Persian, like everything around it.
 */
@Composable
fun BarChart(bars: List<ChartBar>, goal: Long, selected: Int, onSelect: (Int) -> Unit, scale: (Long) -> String, summary: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current; val still = LocalReduceMotion.current; val view = LocalView.current; val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val top = niceTop(maxOf(bars.maxOfOrNull { it.value } ?: 0, if (goal > 0 && bars.any { it.value > goal / 3 }) goal else 0))
    val target = remember(bars, top) { FloatArray(bars.size) { bars[it].value.toFloat() / top } }
    val from = remember { mutableStateOf(target) }; val to = remember { mutableStateOf(target) }; val t = remember { Animatable(if (still) 1f else 0f) }; val first = remember { mutableStateOf(true) }
    LaunchedEffect(bars, top) {
        if (first.value) { from.value = FloatArray(target.size); first.value = false } else if (from.value.size != target.size && to.value.size != target.size) from.value = resample(now(from.value, to.value, t.value), target.size) else from.value = now(from.value, to.value, t.value)
        to.value = target; if (still) t.snapTo(1f) else { t.snapTo(0f); t.animateTo(1f, spring(0.82f, 170f, 0.001f)) }
    }
    val cursor = remember { Animatable(-1f) }
    LaunchedEffect(selected, bars.size) { if (selected < 0 || cursor.value < 0 || still) cursor.snapTo(selected.toFloat()) else cursor.animateTo(selected.toFloat(), spring(0.8f, 700f)) }
    val measure = rememberTextMeasurer(); val small = MaterialTheme.typography.labelMedium.copy(color = p.muted)
    val latest by rememberUpdatedState(onSelect); val current by rememberUpdatedState(selected)
    fun pick(x: Float, width: Float) { val i = ((if (rtl) width - x else x) / width * bars.size).toInt().coerceIn(0, maxOf(0, bars.size - 1)); if (i != current) { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); latest(i) } }
    val clear = { if (current >= 0) latest(-1) }
    Box(modifier.fillMaxWidth().height(190.dp)
        .pointerInput(bars.size, rtl) { detectTapGestures { o -> val i = ((if (rtl) size.width - o.x else o.x) / size.width * bars.size).toInt(); if (i == current) clear() else pick(o.x, size.width.toFloat()) } }
        .pointerInput(bars.size, rtl) { detectHorizontalDragGestures(onDragStart = { pick(it.x, size.width.toFloat()) }) { c, _ -> c.consume(); pick(c.position.x, size.width.toFloat()) } }
        .semantics { contentDescription = summary; if (selected in bars.indices) stateDescription = bars[selected].label + ": " + scale(bars[selected].value); progressBarRangeInfo = ProgressBarRangeInfo(maxOf(0, selected).toFloat(), 0f..maxOf(1, bars.size - 1).toFloat(), maxOf(0, bars.size - 2)); setProgress { v -> latest(v.roundToInt().coerceIn(0, maxOf(0, bars.size - 1))); true } }
        .drawWithCache {
            val foot = 22.dp.toPx(); val head = 16.dp.toPx(); val h = size.height - foot - head; val step = size.width / maxOf(1, bars.size); val bw = minOf(step * 0.62f, 26.dp.toPx()); val radius = CornerRadius(minOf(bw / 2, 7.dp.toPx()))
            val labels = bars.map { if (it.axis.isEmpty()) null else measure.measure(it.axis, small, maxLines = 1, softWrap = false) }; val max = measure.measure(scale(top), small)
            fun x(i: Float) = (i + 0.5f) * step.let { if (rtl) -it else it } + if (rtl) size.width else 0f
            onDrawBehind {
                for (k in 0..2) { val y = head + h * k / 2f; drawLine(p.text, Offset(0f, y), Offset(size.width, y), 1f, alpha = if (k == 2) 0.16f else 0.07f) }
                drawText(max, topLeft = Offset(if (rtl) size.width - max.size.width else 0f, 0f))
                val cur = cursor.value; if (cur >= 0) drawRoundRect(p.text, Offset(x(cur) - step / 2, head - 6.dp.toPx()), Size(step, h + 6.dp.toPx()), CornerRadius(8.dp.toPx()), alpha = 0.08f)
                for (i in bars.indices) { val b = bars[i]; val cx = x(i.toFloat()); val v = value(from.value, to.value, t.value, i).coerceIn(0f, 1.04f); val on = selected < 0 && (b.current || bars.none { it.current }) || selected == i
                    if (!b.known) { drawCircle(p.text, 1.5.dp.toPx(), Offset(cx, head + h - 5.dp.toPx()), alpha = 0.22f, style = Stroke(1f)); continue }
                    val bh = if (b.value > 0) maxOf(v * h, 3.dp.toPx()) else 1.5.dp.toPx(); drawRoundRect(if (b.value > 0) p.accent else p.text, Offset(cx - bw / 2, head + h - bh), Size(bw, bh), if (b.value > 0) radius else CornerRadius(1f), alpha = if (b.value <= 0) 0.2f else if (on) 1f else 0.5f) }
                if (goal in 1..top) { val y = head + h * (1f - goal.toFloat() / top); drawLine(p.text, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())), alpha = 0.55f) }
                labels.forEachIndexed { i, l -> if (l != null) drawText(l, topLeft = Offset((x(i.toFloat()) - l.size.width / 2f).coerceIn(0f, maxOf(0f, size.width - l.size.width)), size.height - l.size.height), alpha = if (i == selected || bars[i].current) 1f else 0.75f, color = if (i == selected || bars[i].current) p.text else p.muted) }
            }
        })
}
private fun value(a: FloatArray, b: FloatArray, t: Float, i: Int): Float { val y = b.getOrElse(i) { 0f }; return a.getOrElse(i) { 0f }.let { it + (y - it) * t } }
private fun now(a: FloatArray, b: FloatArray, t: Float) = FloatArray(b.size) { value(a, b, t, it) }
private fun resample(a: FloatArray, n: Int) = FloatArray(n) { if (a.isEmpty()) 0f else a[(it * a.size / n).coerceIn(a.indices)] }
/** Upper end of the axis: a round number of minutes or hours. */
internal fun niceTop(max: Long): Long { val m = 60_000L; val h = 60 * m; for (v in longArrayOf(10 * m, 20 * m, 30 * m, h, 2 * h, 3 * h, 4 * h, 6 * h, 8 * h, 12 * h, 16 * h, 24 * h)) if (max <= v) return v; var s = 20 * h; while (true) { for (k in longArrayOf(1, 2, 5)) if (max <= s * k) return s * k; s *= 10 } }

/** Shade of a day in the calendar, 0 to 5. */
internal fun heat(ms: Long): Int { val m = ms / 60_000; return when { ms <= 0 -> 0; m < 15 -> 1; m < 30 -> 2; m < 60 -> 3; m < 120 -> 4; else -> 5 } }
private val HEAT = floatArrayOf(0f, 0.20f, 0.36f, 0.54f, 0.76f, 1f)

/** One month. Days without data are outlined, days without listening are dark, the rest is red by how long. */
@Composable
fun MonthCalendar(start: LocalDate, ui: ListeningUi, text: ListeningText, onDay: (LocalDate) -> Unit, modifier: Modifier = Modifier, range: Pair<LocalDate, LocalDate>? = null, showHeat: Boolean = true, nothing: String, noData: String) {
    val days = (ui.cal.system.nextMonth(start).toEpochDay() - start.toEpochDay()).toInt(); val lead = (start.toEpochDay() - ui.cal.weekStart(start).toEpochDay()).toInt(); val rows = (lead + days + 6) / 7
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.clearAndSetSemantics { }) { for (i in 0..6) Text(text.weekday(ui.cal.weekStart.plus(i.toLong()), DayStyle.NARROW), style = MaterialTheme.typography.labelMedium, color = Nana.Muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f)) }
        for (r in 0 until rows) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (c in 0..6) { val n = r * 7 + c - lead
                if (n !in 0 until days) Spacer(Modifier.weight(1f)) else { val d = start.plusDays(n.toLong()); val ms = ui.ms(d); val future = d > ui.today; val known = ms > 0 || ui.cover.known(d); val level = heat(ms); val picked = range != null && d in range.first..range.second
                    val fill = if (picked) Nana.Accent else if (!showHeat || future || !known) Color.Transparent else if (level == 0) Nana.Raised else Nana.Accent.copy(alpha = HEAT[level])
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(9.dp)).background(fill)
                        .then(if (d == ui.today) Modifier.border(1.5.dp, Nana.Text, RoundedCornerShape(9.dp)) else if (showHeat && !known && !future) Modifier.border(1.dp, Nana.Hairline, RoundedCornerShape(9.dp)) else Modifier)
                        .clickable(enabled = !future, role = Role.Button) { onDay(d) }.semantics { contentDescription = text.dayLong(d) + ", " + if (!known) noData else if (ms == 0L) nothing else text.duration(ms) }, contentAlignment = Alignment.Center) {
                        Text(text.dayNumber(d), style = MaterialTheme.typography.labelMedium, color = if (future) Nana.Disabled else if (picked || showHeat && level >= 5) Nana.OnAccent else if (level >= 1 || !showHeat) Nana.Text else Nana.Muted, modifier = Modifier.clearAndSetSemantics { })
                    } } }
        }
    }
}
@Composable
fun HeatLegend(less: String, more: String, noData: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.clearAndSetSemantics { }) {
    Text(less, style = MaterialTheme.typography.labelMedium, color = Nana.Muted)
    for (i in 0..5) Box(Modifier.size(13.dp).background(if (i == 0) Nana.Raised else Nana.Accent.copy(alpha = HEAT[i]), RoundedCornerShape(4.dp)))
    Text(more, style = MaterialTheme.typography.labelMedium, color = Nana.Muted); Spacer(Modifier.weight(1f))
    Box(Modifier.size(13.dp).border(1.dp, Nana.Hairline, RoundedCornerShape(4.dp))); Text(noData, style = MaterialTheme.typography.labelMedium, color = Nana.Muted)
}

/** Shares of a whole. The order of [shades] is the order of the list beside it. */
@Composable
fun Donut(values: List<Long>, shades: List<Color>, selected: Int, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit = {}) {
    val still = LocalReduceMotion.current; val t = remember { Animatable(if (still) 1f else 0f) }; LaunchedEffect(values) { if (!still) { t.snapTo(0f); t.animateTo(1f, spring(0.9f, 120f)) } }
    val total = values.sum().coerceAtLeast(1)
    Box(modifier.drawBehind { val w = 16.dp.toPx(); val s = Size(size.width - w, size.height - w); val gap = if (values.count { it > 0 } > 1) 4f else 0f; var a = -90f
        values.forEachIndexed { i, v -> val sweep = 360f * v / total * t.value; if (sweep > 0) drawArc(shades[i % shades.size], a + gap / 2, maxOf(sweep - gap, 1f), false, Offset(w / 2, w / 2), s, style = Stroke(w), alpha = if (selected < 0 || selected == i) 1f else 0.3f); a += sweep } }, contentAlignment = Alignment.Center, content = content)
}
