package app.Nana.ui.lyrics

import android.os.SystemClock
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import app.Nana.data.LyricTimeline
import app.Nana.playback.PlaybackAnchor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Reports the line being sung. It sleeps until the next timestamp instead of polling, and starts over whenever the clock
 * changes: seek, pause, speed, buffering, another song. A positive [offsetMs] shows every line later.
 */
suspend fun followLines(timeline: LyricTimeline, clock: Flow<PlaybackAnchor>, offsetMs: Int, now: () -> Long = SystemClock::elapsedRealtime, onLine: (Int) -> Unit) = clock.collectLatest { a ->
    while (true) {
        val at = a.at(now()) - offsetMs
        onLine(timeline.indexAt(at))
        val next = timeline.nextAfter(at)
        if (!a.advancing || next < 0 || a.speed <= 0f) break
        delay(((next - at) / a.speed).toLong().coerceAtLeast(0) + 1)
    }
}

/** One exact step of a damped spring towards 0, for any frame length: 60, 90, 120 and 144 Hz end up on the same curve. */
class SpringStep {
    var x = 0f; private set
    var v = 0f; private set
    fun step(x0: Float, v0: Float, dt: Float, damping: Float, stiffness: Float) {
        val w = sqrt(stiffness); val decay = exp(-damping * w * dt)
        if (damping < 1f) {
            val d = w * sqrt(1f - damping * damping); val s = sin(d * dt); val c = cos(d * dt); val k = (v0 + damping * w * x0) / d
            x = decay * (x0 * c + k * s)
            v = decay * ((k * d - damping * w * x0) * c - (x0 * d + damping * w * k) * s)
        } else { val k = v0 + w * x0; x = decay * (x0 + k * dt); v = decay * (v0 - w * k * dt) }
    }
}

/** Numbers of the lyrics' motion, in one place. */
object LyricsSpec {
    const val DAMPING = 0.88f; const val STIFFNESS = 300f
    /** The sung line rests here, from the top of the lyrics area. */
    const val ANCHOR = 0.42f
    const val INACTIVE_SCALE = 0.97f; const val INACTIVE_ALPHA = 0.55f
    const val HIGHLIGHT_MS = 220
    /** Lines further from the sung one follow this many seconds later each, up to [TRAIL_LINES]. */
    const val TRAIL_S = 0.008f; const val TRAIL_LINES = 6
    const val RETURN_MS = 4_000L

    /** Lines that follow each other quickly get a quicker spring, so the scroll never falls behind the song. */
    fun stiffness(gapMs: Long): Float { val r = 450f / gapMs.coerceIn(120, 100_000); return if (r <= 1f) STIFFNESS else (STIFFNESS * r * r).coerceAtMost(2_400f) }
    fun highlightMs(gapMs: Long): Int = minOf(HIGHLIGHT_MS.toLong(), gapMs / 2).toInt().coerceAtLeast(60)
    /** Extra shift of a line while the list glides at [velocity] px/s: lines on the far side trail, so they only ever spread apart. */
    fun trail(velocity: Float, lines: Int): Float = if (velocity > 0f && lines > 0) velocity * TRAIL_S * minOf(lines, TRAIL_LINES) else if (velocity < 0f && lines < 0) velocity * TRAIL_S * minOf(-lines, TRAIL_LINES) else 0f
}

/**
 * Glides the list so that a line comes to rest on the reading position. A new target takes over place and speed from an
 * unfinished glide; the user's finger always wins.
 */
@Stable
class LyricsGlide(val list: LazyListState) {
    /** True while this class moves the list; any other movement is the user's. */
    var gliding = false; private set
    /** px/s, positive while the words move up. */
    var velocity by mutableFloatStateOf(0f); private set
    private val spring = SpringStep()

    fun stop() { velocity = 0f }

    /** Distance the content still has to move up until line [index] rests, measured where possible. [half] is half a one-line row. */
    fun left(index: Int, half: Float): Float {
        val info = list.layoutInfo; val items = info.visibleItemsInfo
        if (items.isEmpty()) return 0f
        var sum = 0
        for (k in items.indices) { val it = items[k]; sum += it.size; if (it.index == index) return rest(it.offset, it.size, half, info.viewportEndOffset - info.viewportStartOffset) }
        val mean = sum.toFloat() / items.size; val first = items.first(); val last = items.last()
        return if (index < first.index) first.offset - (first.index - index) * mean else last.offset + (index - last.index) * mean
    }
    /** Lines are centred on the reading position; very tall ones start above it, so their beginning stays in view. */
    private fun rest(offset: Int, size: Int, half: Float, viewport: Int) = offset + minOf(size / 2f, viewport * 0.25f) - half

    /** Puts the line in place without movement. */
    suspend fun jump(index: Int, half: Float) { gliding = true; try { velocity = 0f; list.scrollToItem(index); list.scroll { scrollBy(left(index, half)) } } finally { gliding = false } }

    suspend fun to(index: Int, half: Float, stiffness: Float) {
        gliding = true; app.Nana.perf.FrameWatch.motion("lyrics scroll")
        try {
            // A far seek starts a few lines away: long lists are never flown through.
            val items = list.layoutInfo.visibleItemsInfo
            if (items.isNotEmpty()) { if (index > items.last().index + FAR) list.scrollToItem(index - 3) else if (index < items.first().index - FAR) list.scrollToItem(index + 3) }
            list.scroll {
                var last = 0L; var begun = 0L; var done = false
                while (!done) withFrameNanos { now ->
                    if (last == 0L) { last = now; begun = now; return@withFrameNanos }
                    val dt = ((now - last) / 1e9f).coerceIn(0f, 0.05f); last = now
                    val from = -left(index, half)
                    spring.step(from, velocity, dt, LyricsSpec.DAMPING, stiffness)
                    val move = spring.x - from
                    // scrollBy counts upwards movement of the content as positive, as velocity does.
                    val used = scrollBy(move); velocity = spring.v
                    if (abs(spring.x) < 0.5f && abs(spring.v) < 12f) { scrollBy(-spring.x); done = true }
                    // At the list's end nothing moves any more, and no glide lives longer than this: never draw frames for nothing.
                    else if (move != 0f && used == 0f || now - begun > 1_500_000_000L) done = true
                }
            }
            velocity = 0f
        } finally { gliding = false; app.Nana.perf.FrameWatch.motion(null) }
    }
    private companion object { const val FAR = 8 }
}

/** Which way a line reads: decided by its letters, not by the app's language. Null when it has none (numbers, "♪", dots). */
object LyricsDirection {
    fun of(text: String): Boolean? {
        var rtl = 0; var ltr = 0; var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i); i += Character.charCount(c)
            when (Character.getDirectionality(c)) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> rtl++
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> ltr++
            }
        }
        return if (rtl == 0 && ltr == 0) null else rtl >= ltr
    }
    /** One direction per line; lines without letters follow the song. */
    fun ofAll(lines: List<String>): BooleanArray {
        val own = lines.map(::of); val song = own.count { it == true } > own.count { it == false }
        return BooleanArray(lines.size) { own[it] ?: song }
    }
}
