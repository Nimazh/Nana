package app.Nana

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.perf.PerfTrace
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Every motion journey in the real activity, counted frame by frame, with real display-list recording. The same file
 * runs on 0.12.0 (git worktree) and on this build. Structural counts and JVM allocations, never device frame time.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class PlayerMotionPerfTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val label = System.getProperty("perf.label") ?: "run"
    private val names = listOf("NowPlaying.body", "Seek", "NowPlaying.background", "Dock", "Root.chrome", "Lyrics.list", "Lyrics.line", "content.redraw")
    /** Work that must not repeat after the first frame of a motion. */
    private val still = names.take(5)
    private val out = LinkedHashMap<String, String>()
    private val strict = label != "v0120"
    private lateinit var k: PlayerKit
    private val node = android.graphics.RenderNode("perf")

    @Before fun on() { PerfTrace.enabled = true; PerfTrace.reset() }
    @After fun off() { PerfTrace.enabled = false }

    private fun draw() = k.scenario.onActivity { a -> val v = a.window.decorView; v.viewTreeObserver.dispatchOnPreDraw(); node.setPosition(0, 0, v.width, v.height); v.draw(node.beginRecording()); node.endRecording() }
    private fun allocated(): Long { val t = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        return Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType).invoke(t, Thread.currentThread().id) as Long }

    private fun position(ms: Long, playing: Boolean = false) {
        val p = k.app.container.player
        fun flow(n: String) = p.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(p) as kotlinx.coroutines.flow.MutableStateFlow<Any?>
        flow("_position").value = ms
        runCatching { flow("_clock") }.getOrNull()?.let { f -> val c = Class.forName("app.Nana.playback.PlaybackAnchor")
            f.value = c.getConstructor(Long::class.java, Long::class.java, Float::class.java, Boolean::class.java).newInstance(ms, android.os.SystemClock.elapsedRealtime(), 1f, playing) }
        k.apply()
    }

    private fun sample(name: String, frames: Int, step: (Int) -> Unit = {}) {
        draw(); var bytes = 0L
        val rows = (0 until frames).map { i -> PerfTrace.reset(); step(i); val a = runCatching { allocated() }.getOrDefault(0); k.frame(); draw(); bytes += runCatching { allocated() }.getOrDefault(0) - a; names.map(PerfTrace::count) }
        val cells = names.mapIndexed { n, s ->
            val first = rows.indexOfFirst { it[n] > 0 }
            val later = if (first < 0) 0 else rows.drop(first + 1).sumOf { it[n] }
            if (strict && s in still) assertEquals("$name: $s after its first frame, at ${rows.indices.filter { rows[it][n] > 0 }}", 0, later)
            "\"$s\":[${if (first < 0) 0 else rows[first][n]},$later]"
        } + "\"jvmKbPerFrame\":${bytes / frames / 1024}"
        out[name] = "{" + cells.joinToString(",") + "}"; println("PERF $label $name $cells")
    }

    @Test fun everyJourney() {
        k = PlayerKit(compose); k.launch(id = "demo:low-tide-letters", tab = R.string.nav_tracks); position(12_000); k.stopClock()
        repeat(10) { Thread.sleep(20); k.frame() }
        sample("open", 40) { if (it == 0) k.tapMini() }; k.frames(80); check(k.isOpen())
        k.root.performTouchInput { down(Offset(width * 0.5f, 60f)) }
        sample("drag", 40) { k.root.performTouchInput { moveBy(Offset(0f, 8f)) } }
        k.root.performTouchInput { up() }; k.frames(90); check(k.isOpen())
        sample("lyricsOpen", 40) { if (it == 0) k.desc(R.string.cd_lyrics).performClick() }; k.frames(80)
        sample("lyricsNextLine", 40) { if (it == 0) position(17_200) }; k.frames(40)
        sample("lyricsPlayingSameLine", 40) { if (it % 16 == 0) position(17_500L + it * 16) }; k.frames(20)
        sample("lyricsSeekBack", 40) { if (it == 0) position(0) }; k.frames(40)
        sample("lyricsToQueue", 40) { if (it == 0) k.desc(R.string.cd_queue).performClick() }; k.frames(80)
        k.back(); k.frames(90); check(k.isOpen())
        // Open and playing, nobody touches anything: only the seek bar may be drawn, and only when it moves by half a pixel.
        if (strict) { position(20_000, playing = true); k.frames(20); draw(); PerfTrace.reset(); repeat(120) { k.frame(); draw() }
            println("PERF $label idlePlaying backdrop=${PerfTrace.count("NowPlaying.backdropDraw")} body=${PerfTrace.count("NowPlaying.body")} glass=${PerfTrace.count("glass.draw")} content=${PerfTrace.count("content.redraw")} seekLabels=${PerfTrace.count("Seek")}")
            assertEquals(0, PerfTrace.count("NowPlaying.backdropDraw") + PerfTrace.count("NowPlaying.body") + PerfTrace.count("glass.draw") + PerfTrace.count("content.redraw")); position(20_000); k.frames(4) }
        sample("flingClose", 40) { i -> when {
            i == 0 -> k.root.performTouchInput { down(Offset(width * 0.5f, 60f)) }
            i in 1..6 -> k.root.performTouchInput { moveBy(Offset(0f, 60f)) }
            i == 7 -> k.root.performTouchInput { up() }
        } }
        k.frames(90); check(!k.isOpen()) { "should be closed" }
        sample("interruptedOpen", 40) { i -> when (i) { 0 -> k.tapMini(); 8 -> k.back() } }
        k.frames(90); check(!k.isOpen())
        File("build/perf/motion-$label.json").apply { parentFile!!.mkdirs() }.writeText("{" + out.entries.joinToString(",\n") { "\"${it.key}\":${it.value}" } + "}")
        compose.mainClock.autoAdvance = true; k.scenario.close()
    }
}
