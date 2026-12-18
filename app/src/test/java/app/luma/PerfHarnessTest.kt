package app.luma

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.graphics.Color
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.luma.data.*
import app.luma.perf.PerfTrace
import app.luma.playback.PlayerUiState
import app.luma.playback.QueueEntry
import app.luma.ui.components.*
import app.luma.ui.rememberAccent
import app.luma.ui.screens.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Structural performance harness. Runs the real composables under Robolectric and records recomposition
 * counts, seek commands and JVM composition time into build/perf/<label>.json. These are comparable
 * between builds of this project, but they are not device frame timings.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-xxhdpi")
class PerfHarnessTest {
    @get:Rule val compose = createComposeRule()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val demo by lazy { DemoLibrary.tracks(ctx) }
    private val label = System.getProperty("perf.label") ?: "run"

    @Before fun on() { PerfTrace.enabled = true; PerfTrace.reset() }
    @After fun off() { PerfTrace.enabled = false }

    private fun record(name: String, values: Map<String, Any>) {
        val f = File("build/perf/$label.json"); f.parentFile.mkdirs()
        val existing = if (f.exists()) f.readText().trim().removePrefix("{").removeSuffix("}").trim() else ""
        val body = values.entries.joinToString(",") { "\"${it.key}\":${if (it.value is String) "\"${it.value}\"" else it.value}" }
        val entry = "\"$name\":{$body}"
        f.writeText("{" + (if (existing.isEmpty()) entry else "$existing,$entry") + "}")
        println("PERF $label $name $values")
    }

    private fun bigLibrary(n: Int = 200): LibraryState {
        val user = (0 until n).map { i -> val d = demo[i % demo.size]; d.copy(id = "ms:$i", title = d.title + " " + i, source = TrackSource.DEVICE, albumKey = d.albumKey + (i / 7)) }
        return LibraryState(true, user, emptyList())
    }

    private fun state(t: Track, all: List<Track>, playing: Boolean = true, queue: Boolean = true) = PlayerUiState(
        connected = true, currentId = t.id, currentIndex = all.indexOf(t), isPlaying = playing, playWhenReady = playing,
        durationMs = t.durationMs, repeatMode = Player.REPEAT_MODE_OFF,
        queue = if (queue) all.mapIndexed { i, x -> QueueEntry(i, x.id, x.title, x.artist) } else emptyList(),
    )

    @Test fun a_rowRecompositionsOnTrackChange() {
        val lib = bigLibrary()
        val sorted = sortTracks(lib.userTracks, SortOrder.TITLE)
        var player by mutableStateOf(state(sorted[0], sorted))
        compose.setContent { app.luma.ui.theme.NanaTheme { MyMusicScreen(lib, player, MusicAccess.GRANTED, 0, {}, SortOrder.TITLE, false, LibraryActions(), androidx.compose.foundation.layout.PaddingValues()) } }
        compose.waitForIdle(); PerfTrace.reset()
        player = state(sorted[1], sorted); compose.waitForIdle()
        val skip = PerfTrace.count("MediaRow")
        PerfTrace.reset()
        player = player.copy(isPlaying = false, playWhenReady = false); compose.waitForIdle()
        val pause = PerfTrace.count("MediaRow")
        PerfTrace.reset()
        player = player.copy(buffering = true); compose.waitForIdle()
        val unrelated = PerfTrace.count("MediaRow")
        record("rowsOnPlayerChange", mapOf("rowsRecomposedOnSkip" to skip, "rowsRecomposedOnPause" to pause, "rowsRecomposedOnUnrelatedEvent" to unrelated))
    }

    @Test fun b_nowPlayingPositionTicks() {
        val t = demo.first { it.id == "demo:low-tide-letters" }
        val lyrics = LrcParser.parse(ctx.assets.open(t.lyricsAsset!!).bufferedReader().readText())
        val pos = MutableStateFlow(0L)
        compose.setContent { app.luma.ui.theme.NanaTheme { NowPlayingScreen(t, state(t, demo), pos, false, lyrics, Color(0xFF555577), NowPlayingActions()) } }
        compose.waitForIdle(); PerfTrace.reset()
        val ticks = 40 // 10 s of playback at the 250 ms tick, crossing two lyric lines
        for (i in 1..ticks) { pos.value = 2_000L + i * 250L; compose.waitForIdle() }
        record("positionTicks", mapOf("ticks" to ticks, "screenBody" to PerfTrace.count("NowPlaying.body"),
            "lyrics" to PerfTrace.count("Lyrics"), "seek" to PerfTrace.count("Seek")))
    }

    @Test fun c_scrubbing() {
        val t = demo.first { it.id == "demo:low-tide-letters" }
        val pos = MutableStateFlow(7_000L)
        var seeks = 0; var lastSeek = -1L
        compose.setContent { app.luma.ui.theme.NanaTheme { NowPlayingScreen(t, state(t, demo), pos, false, null, Color(0xFF555577),
            NowPlayingActions(onSeek = { seeks++; lastSeek = it })) } }
        compose.waitForIdle(); PerfTrace.reset()
        val bar = compose.onNodeWithContentDescription("Playback position")
        val moves = 30
        bar.performTouchInput { down(Offset(width * 0.1f, centerY)) }
        compose.waitForIdle()
        for (i in 1..moves) {
            bar.performTouchInput { moveTo(Offset(width * (0.1f + 0.7f * i / moves), centerY)) }
            compose.waitForIdle()
        }
        val duringBody = PerfTrace.count("NowPlaying.body"); val duringSeek = PerfTrace.count("Seek"); val seeksDuring = seeks
        bar.performTouchInput { up() }
        compose.waitForIdle()
        // The player has not reported the new position yet (pos still 7 s). The thumb must not jump back.
        val shown = bar.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        val target = lastSeek.toFloat() / t.durationMs
        val snappedBack = kotlin.math.abs(shown - target) > 0.05f
        record("scrubbing", mapOf("pointerMoves" to moves, "seeksDuringDrag" to seeksDuring, "seeksTotal" to seeks,
            "screenBodyRecompositions" to duringBody, "seekSectionRecompositions" to duringSeek, "thumbSnappedBackAfterRelease" to snappedBack))
    }

    @Test fun d_libraryScroll() {
        val lib = bigLibrary(400)
        val sorted = sortTracks(lib.userTracks, SortOrder.TITLE)
        compose.setContent { app.luma.ui.theme.NanaTheme { MyMusicScreen(lib, state(sorted[3], sorted), MusicAccess.GRANTED, 0, {}, SortOrder.TITLE, false, LibraryActions(), androidx.compose.foundation.layout.PaddingValues()) } }
        compose.waitForIdle()
        val list = compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        // warm-up pass
        for (i in 1..5) { list.performScrollToIndex(i * 15); compose.waitForIdle() }
        list.performScrollToIndex(0); compose.waitForIdle()
        PerfTrace.reset()
        // java.lang.management is not on the Android compile classpath; reach it reflectively on the JVM.
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val cpuNow = { Class.forName("java.lang.management.ThreadMXBean").getMethod("getCurrentThreadCpuTime").invoke(bean) as Long }
        val cpu0 = cpuNow()
        val start = System.nanoTime()
        val steps = 25
        for (i in 1..steps) { list.performScrollToIndex(i * 15); compose.waitForIdle() }
        val ms = (System.nanoTime() - start) / 1_000_000
        val cpuMs = (cpuNow() - cpu0) / 1_000_000
        record("libraryScroll", mapOf("rows" to 400, "jumps" to steps, "jvmMsTotal" to ms, "jvmMsPerJump" to ms / steps, "mainThreadCpuMsPerJump" to cpuMs / steps,
            "rowCompositions" to PerfTrace.count("MediaRow")))
    }

    @Test fun e_accentReuse() {
        val t = demo.first { it.id == "demo:neon-orchard" }.copy(id = "ms:accent", accent = null, source = TrackSource.DEVICE)
        var open by mutableStateOf(false)
        compose.setContent { if (open) { val c = rememberAccent(t); Box {} ; SideEffect { c.hashCode() } } }
        repeat(5) {
            open = true; compose.waitForIdle()
            val end = System.currentTimeMillis() + 3_000
            while (PerfTrace.count("accent.compute") < it + 1 && System.currentTimeMillis() < end) { compose.mainClock.advanceTimeBy(50); Thread.sleep(20) }
            open = false; compose.waitForIdle()
        }
        compose.waitForIdle()
        record("accent", mapOf("opens" to 5, "paletteComputations" to PerfTrace.count("accent.compute")))
    }
}
