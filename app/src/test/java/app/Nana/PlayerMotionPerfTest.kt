package app.Nana

import android.content.ComponentName
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.DemoLibrary
import app.Nana.perf.PerfTrace
import app.Nana.playback.PlaybackService
import app.Nana.playback.PlayerUiState
import app.Nana.playback.QueueEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Player open, drag, fling close and interrupted open in the real activity, counted frame by frame. The same file runs
 * on 0.11.0 (git worktree) and on this build. Structural counts on the JVM, not device frame time.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class PlayerMotionPerfTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<NanaApplication>()
    private val label = System.getProperty("perf.label") ?: "run"
    private val names = listOf("NowPlaying.body", "Seek", "NowPlaying.background", "Dock", "Root.chrome")

    @Before fun on() { PerfTrace.enabled = true; PerfTrace.reset() }
    @After fun off() { PerfTrace.enabled = false }

    private fun inject(s: PlayerUiState) {
        val f = app.container.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (f.get(app.container.player) as MutableStateFlow<PlayerUiState>).value = s
    }
    private fun frame() { compose.mainClock.advanceTimeByFrame(); shadowOf(android.os.Looper.getMainLooper()).idle(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
    private val root get() = compose.onAllNodes(isRoot()).onFirst()

    private fun sample(name: String, frames: Int, strict: Boolean, step: (Int) -> Unit = {}) {
        val rows = (0 until frames).map { i -> PerfTrace.reset(); step(i); frame(); names.map(PerfTrace::count) }
        val out = names.mapIndexed { k, n ->
            val first = rows.indexOfFirst { it[k] > 0 }
            val later = if (first < 0) 0 else rows.drop(first + 1).sumOf { it[k] }
            if (strict) assertEquals("$name: $n after its first frame, at ${rows.indices.filter { rows[it][k] > 0 }}", 0, later)
            "\"$n\":[${if (first < 0) 0 else rows[first][k]},$later]"
        }
        val f = File("build/perf/motion-$label.json"); f.parentFile!!.mkdirs()
        val old = if (f.exists()) f.readText().trim().removeSuffix("}").removePrefix("{") + "," else ""
        f.writeText("{$old\"$name\":{${out.joinToString(",")}}}")
        println("PERF $label $name $out")
    }

    @Test fun openDragFlingAndInterrupt() {
        File("build/perf/motion-$label.json").delete()
        val strict = label != "v0110"
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking { app.container.prefs.finishOnboarding(permissionAsked = false) }
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("Recently Added"), 20_000)
        val demo = DemoLibrary.tracks(app); val t = demo.first { it.id == "demo:neon-orchard" }
        inject(PlayerUiState(connected = true, currentId = t.id, currentIndex = demo.indexOf(t), isPlaying = true, playWhenReady = true, durationMs = t.durationMs,
            queue = demo.mapIndexed { i, x -> QueueEntry(i, x.id, x.title, x.artist) }, previousIndex = demo.indexOf(t) - 1, nextIndex = demo.indexOf(t) + 1))
        val mini = SemanticsMatcher("opens Now Playing") { n -> n.config.contains(SemanticsActions.OnClick) && n.config[SemanticsActions.OnClick].label == app.getString(R.string.cd_open_now_playing) }
        compose.waitUntil(10_000) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); compose.onAllNodes(mini).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle(); repeat(20) { Thread.sleep(20); compose.waitForIdle() }
        compose.mainClock.autoAdvance = false
        repeat(30) { frame() }
        fun back() = scenario.onActivity { it.onBackPressedDispatcher.onBackPressed(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        fun isOpen() = compose.onAllNodesWithContentDescription(app.getString(R.string.cd_queue)).fetchSemanticsNodes().isNotEmpty()

        sample("open", 30, strict) { if (it == 0) compose.onAllNodes(mini).onFirst().performTouchInput { click(center) } }
        repeat(80) { frame() }; check(isOpen())
        // Between the top bar's icons: free of the cover and the seek bar.
        root.performTouchInput { down(Offset(width * 0.5f, 60f)) }
        sample("drag", 40, strict) { root.performTouchInput { moveBy(Offset(0f, 8f)) } }
        root.performTouchInput { up() }; repeat(80) { frame() }
        if (!isOpen()) { compose.onAllNodes(mini).onFirst().performTouchInput { click(center) }; repeat(80) { frame() } }
        sample("flingClose", 40, strict) { i -> when {
            i == 0 -> root.performTouchInput { down(Offset(width * 0.5f, 60f)) }
            i in 1..6 -> root.performTouchInput { moveBy(Offset(0f, 60f)) }
            i == 7 -> { root.performTouchInput { up() }; if (!strict) back() }
        } }
        repeat(80) { frame() }; check(!isOpen()) { "should be closed" }
        sample("interruptedOpen", 40, strict) { i -> when (i) {
            0 -> compose.onAllNodes(mini).onFirst().performTouchInput { click(center) }
            8 -> back()
            16 -> scenario.onActivity { (it as? MainActivity)?.let { _ -> compose.onAllNodes(mini).fetchSemanticsNodes().firstOrNull() } }
        } }
        repeat(80) { frame() }; check(!isOpen())
        compose.mainClock.autoAdvance = true
        scenario.close()
    }
}
