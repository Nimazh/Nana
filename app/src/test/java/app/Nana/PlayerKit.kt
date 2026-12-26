package app.Nana

import android.content.ComponentName
import android.graphics.Bitmap
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.Nana.data.DemoLibrary
import app.Nana.data.Track
import app.Nana.playback.PlaybackAnchor
import app.Nana.playback.PlaybackService
import app.Nana.playback.PlayerUiState
import app.Nana.playback.QueueEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf

/** Drives the real activity for the player's motion tests and films. */
@OptIn(ExperimentalTestApi::class)
class PlayerKit(val compose: ComposeTestRule) {
    val app: NanaApplication get() = ApplicationProvider.getApplicationContext()
    lateinit var scenario: ActivityScenario<MainActivity>
    val demo: List<Track> by lazy { DemoLibrary.tracks(app) }
    val mini = SemanticsMatcher("opens Now Playing") { n -> n.config.contains(SemanticsActions.OnClick) && n.config[SemanticsActions.OnClick].label == app.getString(R.string.cd_open_now_playing) }
    val root get() = compose.onAllNodes(isRoot()).onFirst()

    fun launch(id: String = "demo:neon-orchard", glass: Boolean? = null, reduce: Boolean = false, tab: Int? = null) {
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking { app.container.prefs.finishOnboarding(permissionAsked = false); if (glass != null) app.container.prefs.setGlassBlur(glass); app.container.prefs.setReduceMotion(reduce) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        settle { compose.onAllNodes(isSelectable()).fetchSemanticsNodes().size >= 5 }
        if (tab != null) { compose.onNodeWithContentDescription(app.getString(tab)).performClick(); compose.waitForIdle() }
        play(id); settle { compose.onAllNodes(mini).fetchSemanticsNodes().isNotEmpty() }
        // Covers decode on background threads: give them real time before the clock is stopped.
        repeat(30) { Thread.sleep(20); compose.waitForIdle() }
    }
    fun settle(ms: Long = 20_000, until: () -> Boolean) = compose.waitUntil(ms) { apply(); until() }
    fun apply() = Snapshot.sendApplyNotifications()
    fun state(id: String, playing: Boolean = true): PlayerUiState { val t = demo.first { it.id == id }; val i = demo.indexOf(t)
        return PlayerUiState(connected = true, currentId = t.id, currentIndex = i, isPlaying = playing, playWhenReady = playing, durationMs = t.durationMs,
            queue = demo.mapIndexed { n, x -> QueueEntry(n, x.id, x.title, x.artist) }, previousIndex = i - 1, nextIndex = i + 1) }
    fun play(id: String, playing: Boolean = true) {
        val f = app.container.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (f.get(app.container.player) as MutableStateFlow<PlayerUiState>).value = state(id, playing); apply()
    }
    /** Playback position, as the service would confirm it. */
    fun at(ms: Long, advancing: Boolean = false, speed: Float = 1f) {
        val f = app.container.player.javaClass.getDeclaredField("_clock").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (f.get(app.container.player) as MutableStateFlow<PlaybackAnchor>).value = PlaybackAnchor(ms, android.os.SystemClock.elapsedRealtime(), speed, advancing); apply()
    }
    fun frame() { compose.mainClock.advanceTimeByFrame(); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16)); apply() }
    fun frames(n: Int, each: (Int) -> Unit = {}) = repeat(n) { each(it); frame() }
    fun stopClock() { compose.waitForIdle(); compose.mainClock.autoAdvance = false; frames(20) }
    fun tapMini() = compose.onAllNodes(mini).onFirst().performTouchInput { click(center) }
    fun desc(r: Int) = compose.onNodeWithContentDescription(app.getString(r))
    fun isOpen() = compose.onAllNodesWithContentDescription(app.getString(R.string.cd_queue)).fetchSemanticsNodes().isNotEmpty()
    fun back() { scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }; apply() }

    fun picture(): Bitmap { var out: Bitmap? = null; scenario.onActivity { out = WindowPicture.of(it) }; return out!! }
    fun save(path: String) { val b = picture(); java.io.File("build/outputs/glass/$path.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
}

/** The window as the platform's renderer draws it, effects and shaders included (shaders need SDK 35 in Robolectric). */
object WindowPicture {
    fun of(a: android.app.Activity): Bitmap {
        val v = a.window.decorView
        v.viewTreeObserver.dispatchOnPreDraw()
        val node = android.graphics.RenderNode("film").apply { setPosition(0, 0, v.width, v.height) }
        v.draw(node.beginRecording()); node.endRecording()
        val reader = android.media.ImageReader.newInstance(v.width, v.height, android.graphics.PixelFormat.RGBA_8888, 1)
        val r = android.graphics.HardwareRenderer().apply { setSurface(reader.surface); setContentRoot(node); setOpaque(true) }
        r.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        val img = reader.acquireLatestImage(); val p = img.planes[0]
        val b = Bitmap.createBitmap(p.rowStride / p.pixelStride, v.height, Bitmap.Config.ARGB_8888)
        b.copyPixelsFromBuffer(p.buffer); img.close(); r.destroy(); reader.close()
        return if (b.width == v.width) b else Bitmap.createBitmap(b, 0, 0, v.width, v.height)
    }
}
