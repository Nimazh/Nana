package app.Nana.ui.lyrics

import android.content.Context
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.Nana.R
import app.Nana.data.LyricLine
import app.Nana.data.LyricTimeline
import app.Nana.data.LyricWord
import app.Nana.data.Lyrics
import app.Nana.playback.PlaybackAnchor
import app.Nana.ui.components.PillButton
import app.Nana.ui.glass.LocalReduceMotion
import app.Nana.ui.player.MotionMath
import app.Nana.ui.theme.Nana
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive

/** What is known about a song's words. A song's state never outlives the song. */
sealed interface LyricsUi { data object Loading : LyricsUi; data object None : LyricsUi; data class Ready(val lyrics: Lyrics) : LyricsUi }

/** Null [attach]: this song can't take a file (demo songs, songs of a party). */
class LyricsEmptyActions(val attach: (() -> Unit)?, val folder: () -> Unit)

/**
 * The words of the song, inside the player. Synced lines follow the clock and can be tapped to go there; plain text only
 * scrolls. While the user reads on their own, the list stays theirs. [appear] is the panel's progress, read in the draw
 * phase: lines rise into place one after another.
 */
@Composable
fun LyricsView(
    ui: LyricsUi, clock: StateFlow<PlaybackAnchor>, modifier: Modifier = Modifier, offsetMs: Int = 0, scale: Float = 1f,
    canSeek: Boolean = true, onSeek: (Long) -> Unit = {}, appear: () -> Float = { 1f }, empty: LyricsEmptyActions? = null,
) {
    when (ui) {
        LyricsUi.Loading -> LoadingWords(modifier)
        LyricsUi.None -> NoWords(empty, appear, modifier)
        is LyricsUi.Ready -> key(ui.lyrics) { Words(ui.lyrics, clock, offsetMs, scale, canSeek, onSeek, appear, modifier) }
    }
}

@Composable
private fun Words(lyrics: Lyrics, clock: StateFlow<PlaybackAnchor>, offsetMs: Int, scale: Float, canSeek: Boolean, onSeek: (Long) -> Unit, appear: () -> Float, modifier: Modifier) {
    val timeline = remember(lyrics) { LyricTimeline(lyrics.lines) }
    val rtl = remember(lyrics) { LyricsDirection.ofAll(lyrics.lines.map { it.text }) }
    val active = remember { mutableIntStateOf(if (lyrics.synced) timeline.indexAt(clock.value.at(SystemClock.elapsedRealtime()) - offsetMs) else -1) }
    if (lyrics.synced) LaunchedEffect(timeline, clock, offsetMs) { followLines(timeline, clock, offsetMs) { active.intValue = it } }

    val still = LocalReduceMotion.current
    val listening = rememberTouchExploration()
    val state = rememberLazyListState(timeline.groupStart(active.intValue).coerceAtLeast(0))
    val glide = remember(state) { LyricsGlide(state) }
    /** The user scrolls: following pauses, the sung line keeps changing. */
    var manual by remember { mutableStateOf(false) }
    val size = 26.sp * scale
    // One style for every line and state: weight and size never change, so no line is ever measured again.
    val base = MaterialTheme.typography.titleLarge
    val style = remember(base, scale) { base.copy(fontSize = size, lineHeight = 1.3.em, fontWeight = FontWeight.Bold, letterSpacing = 0.sp, textAlign = TextAlign.Start) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val row = with(density) { (size * 1.3f).toDp() } + ROW_PAD * 2
        val half = with(density) { row.toPx() } / 2f
        val before = if (lyrics.synced) (maxHeight * LyricsSpec.ANCHOR - row / 2).coerceAtLeast(0.dp) else 12.dp
        val after = if (lyrics.synced) (maxHeight * (1f - LyricsSpec.ANCHOR)).coerceAtLeast(0.dp) else 24.dp

        if (lyrics.synced) {
            val latestStill by rememberUpdatedState(still)
            LaunchedEffect(state, half) {
                glide.jump(timeline.groupStart(active.intValue).coerceAtLeast(0), half)
                snapshotFlow { if (manual) HANDS_OFF else timeline.groupStart(active.intValue).coerceAtLeast(0) }.collectLatest { target ->
                    if (target == HANDS_OFF) { glide.stop(); return@collectLatest }
                    // The finger may take the list in the middle of a glide; that ends the glide, not the following.
                    try { if (latestStill) glide.jump(target, half) else glide.to(target, half, LyricsSpec.stiffness(timeline.gapAfter(active.intValue))) }
                    catch (c: CancellationException) { if (!kotlinx.coroutines.currentCoroutineContext().isActive) throw c }
                }
            }
            val latestListening by rememberUpdatedState(listening)
            LaunchedEffect(state) {
                snapshotFlow { state.isScrollInProgress && !glide.gliding }.collectLatest { byUser ->
                    if (byUser) { manual = true; return@collectLatest }
                    if (!manual) return@collectLatest
                    // Back to the song after a quiet while, but not while it is paused and never away from a TalkBack user.
                    while (true) { delay(LyricsSpec.RETURN_MS); if (clock.value.advancing && !latestListening) break }
                    manual = false
                }
            }
        }

        app.Nana.perf.TraceRecompose("Lyrics.list")
        LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = before, bottom = after)) {
            if (!lyrics.synced) item(key = "note", contentType = "note") {
                Text(stringResource(R.string.lyrics_unsynced), style = MaterialTheme.typography.labelLarge, color = Nana.Muted, modifier = Modifier.padding(bottom = 6.dp).graphicsLayer { alpha = appear().coerceIn(0f, 1f) })
            }
            itemsIndexed(lyrics.lines, key = { i, _ -> i }, contentType = { _, _ -> "line" }) { i, line ->
                val on by remember(timeline) { derivedStateOf { val a = active.intValue; a >= 0 && i <= a && i >= timeline.groupStart(a) } }
                Line(i, line, lyrics.synced, on, rtl[i], style, state, glide, active, { timeline.gapAfter(active.intValue) }, appear, clock, offsetMs,
                    if (lyrics.synced && canSeek) ({ manual = false; onSeek((timeline.timeOf(i) + offsetMs).coerceAtLeast(0)) }) else null)
            }
        }
        if (lyrics.synced) BackToLine(manual, { glide.left(timeline.groupStart(active.intValue).coerceAtLeast(0), half) < 0f }, Modifier.align(Alignment.BottomCenter)) { manual = false }
    }
}

private const val HANDS_OFF = -2
private val ROW_PAD = 9.dp

@Composable
private fun Line(
    index: Int, line: LyricLine, synced: Boolean, on: Boolean, rtl: Boolean, style: TextStyle, state: LazyListState, glide: LyricsGlide,
    active: State<Int>, gap: () -> Long, appear: () -> Float, clock: StateFlow<PlaybackAnchor>, offsetMs: Int, onClick: (() -> Unit)?,
) {
    app.Nana.perf.TraceRecompose("Lyrics.line")
    val still = LocalReduceMotion.current
    val glow = animateFloatAsState(if (on || !synced) 1f else 0f, tween(if (still) 150 else LyricsSpec.highlightMs(gap())), label = "sung")
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val push = animateFloatAsState(if (pressed) 1f else 0f, if (still) snap() else spring(0.6f, 700f), label = "press")
    val now = stringResource(R.string.lyrics_line_current); val play = stringResource(R.string.lyrics_play_from)
    val words = line.words.size > 1
    val sung = remember { mutableLongStateOf(0L) }
    // Word stamps are real or absent. Only a line that has them, and only while it is sung, needs every frame.
    if (words && on) LaunchedEffect(clock) { clock.collectLatest { a -> do { sung.longValue = a.at(SystemClock.elapsedRealtime()) - offsetMs; if (a.advancing) withFrameNanos { } } while (a.advancing) } }
    var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
    val spoken = remember { Path() }
    Box(
        Modifier.fillMaxWidth()
            .graphicsLayer {
                val a = appear(); val g = glow.value
                val n = index - active.value
                val t = MotionMath.line(n, a)
                alpha = MotionMath.mix(LyricsSpec.INACTIVE_ALPHA, 1f, g) * (if (still) a.coerceIn(0f, 1f) else t) * edge(state, index)
                if (!still) {
                    val k = MotionMath.mix(LyricsSpec.INACTIVE_SCALE, 1f, g) * (1f - 0.015f * push.value)
                    scaleX = k; scaleY = k; transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0.5f)
                    translationY = 26.dp.toPx() * (1f - MotionMath.settle(t)) + LyricsSpec.trail(glide.velocity, n)
                }
                // Text doesn't overlap itself: alpha goes straight to the glyphs, without an extra buffer.
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .then(if (onClick == null) Modifier else Modifier.clickable(source, null, onClickLabel = play, onClick = onClick))
            .semantics { if (synced && on) stateDescription = now }
            .drawBehind { val p = push.value; if (p > 0.01f) { val o = 10.dp.toPx(); drawRoundRect(Color.White, Offset(-o, 0f), Size(size.width + 2 * o, size.height), CornerRadius(14.dp.toPx()), alpha = (0.10f * p).coerceIn(0f, 1f)) } }
            .padding(vertical = ROW_PAD),
    ) {
        Text(
            line.text.ifBlank { "♪" }, style = style.copy(textDirection = if (rtl) TextDirection.Rtl else TextDirection.Ltr), color = Color.White, onTextLayout = { laid = it },
            modifier = Modifier.fillMaxWidth().then(if (!words) Modifier else Modifier.drawWithContent {
                val l = laid; if (l == null) { drawContent(); return@drawWithContent }
                drawText(l, alpha = MotionMath.mix(1f, 0.42f, glow.value))
                if (glow.value > 0.01f) sungPart(l, line.words, sung.longValue, spoken) { drawText(l, alpha = glow.value) }
            }),
        )
    }
}

/** Draws [bright] only over what has been sung. The clip follows the laid-out text, so Persian letters stay joined. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.sungPart(l: TextLayoutResult, words: List<LyricWord>, ms: Long, path: Path, bright: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    val i = words.indexOfLast { it.timeMs <= ms }
    if (i < 0) return
    val w = words[i]; val end = minOf(w.end, l.layoutInput.text.length)
    if (w.start > 0) { path.rewind(); path.addPath(l.getPathForRange(0, minOf(w.start, end))); clipPath(path) { bright() } }
    if (w.start >= end) return
    val box = l.getPathForRange(w.start, end).getBounds(); val until = words.getOrNull(i + 1)?.timeMs ?: (w.timeMs + 400)
    val part = if (until <= w.timeMs) 1f else ((ms - w.timeMs).toFloat() / (until - w.timeMs)).coerceIn(0f, 1f)
    val right = l.getBidiRunDirection(w.start) == androidx.compose.ui.text.style.ResolvedTextDirection.Rtl
    if (right) clipRect(box.right - box.width * part, box.top, box.right, box.bottom) { bright() } else clipRect(box.left, box.top, box.left + box.width * part, box.bottom) { bright() }
}

/** Lines dissolve towards both ends of the lyrics area, line by line: no mask, no offscreen buffer. */
private fun edge(state: LazyListState, index: Int): Float {
    val info = state.layoutInfo; val items = info.visibleItemsInfo
    for (k in items.indices) if (items[k].index == index) {
        val it = items[k]; val height = (info.viewportEndOffset - info.viewportStartOffset).toFloat(); if (height <= 0f) return 1f
        val middle = it.offset - info.viewportStartOffset + it.size / 2f
        val soft = minOf(it.size / 2f, height * 0.25f) + height * 0.06f
        // Nothing further in that direction: the first and last line stay clear.
        return (if (state.canScrollBackward) MotionMath.ease(0f, soft, middle) else 1f) * if (state.canScrollForward) MotionMath.ease(0f, soft, height - middle) else 1f
    }
    return 1f
}

/** Appears only while the user reads elsewhere. */
@Composable
private fun BackToLine(visible: Boolean, above: () -> Boolean, modifier: Modifier, onClick: () -> Unit) {
    val still = LocalReduceMotion.current
    val t = remember { Animatable(0f) }
    LaunchedEffect(visible, still) { val to = if (visible) 1f else 0f; if (still) t.animateTo(to, tween(150)) else t.animateTo(to, spring(0.70f, 420f)) }
    val shown by remember { derivedStateOf { t.value > 0.01f } }
    if (!shown && !visible) return
    val up by remember { derivedStateOf(above) }
    Row(
        modifier.padding(bottom = 6.dp).graphicsLayer { val v = t.value; alpha = v.coerceIn(0f, 1f); if (!still) { translationY = 18.dp.toPx() * (1f - v); val k = 0.94f + 0.06f * v; scaleX = k; scaleY = k } }
            .heightIn(min = 48.dp).clip(CircleShape).background(Color(0xF0262628)).drawBehind { val r = CornerRadius(size.height / 2); drawRoundRect(Color.White, Offset(0.5f, 0.5f), Size(size.width - 1f, size.height - 1f), r, alpha = 0.22f, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())) }
            .clickable(role = Role.Button, enabled = visible, onClick = onClick).padding(start = 12.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (up) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.lyrics_return), style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun LoadingWords(modifier: Modifier) {
    // Files open in a few milliseconds; only a slow one gets a word about it.
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(400); slow = true }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (slow) Text(stringResource(R.string.lyrics_loading), style = MaterialTheme.typography.bodyLarge, color = Nana.Muted) }
}

@Composable
private fun NoWords(actions: LyricsEmptyActions?, appear: () -> Float, modifier: Modifier) {
    val still = LocalReduceMotion.current
    BoxWithConstraints(modifier.fillMaxSize().graphicsLayer { val a = appear(); alpha = MotionMath.window(0.3f, 0.9f, a); if (!still) translationY = 26.dp.toPx() * (1f - MotionMath.settle(MotionMath.window(0.3f, 1f, a))) }) {
        LazyColumn(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { item {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 12.dp)) {
                if (this@BoxWithConstraints.maxHeight > 260.dp) { Icon(Icons.Rounded.Lyrics, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(34.dp)); Spacer(Modifier.height(14.dp)) }
                Text(stringResource(R.string.lyrics_empty_title), style = MaterialTheme.typography.titleLarge, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(6.dp))
                Text(stringResource(if (actions?.attach != null) R.string.lyrics_empty_body else R.string.lyrics_empty_body_fixed), style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, textAlign = TextAlign.Center)
                if (actions?.attach != null) {
                    Spacer(Modifier.height(18.dp)); PillButton(stringResource(R.string.lyrics_empty_attach), actions.attach)
                    Spacer(Modifier.height(8.dp)); PillButton(stringResource(R.string.lyrics_empty_folder), actions.folder, primary = false)
                }
            }
        } }
    }
}

/** TalkBack's "explore by touch". The list must not move away under someone who reads it by ear. */
@Composable
private fun rememberTouchExploration(): Boolean {
    val ctx = LocalContext.current
    val am = remember { ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager }
    var on by remember { mutableStateOf(am?.isTouchExplorationEnabled == true) }
    DisposableEffect(am) { val l = AccessibilityManager.TouchExplorationStateChangeListener { on = it }; am?.addTouchExplorationStateChangeListener(l); onDispose { am?.removeTouchExplorationStateChangeListener(l) } }
    return on
}
