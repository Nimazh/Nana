package app.luma

import android.content.ComponentName
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.luma.data.DemoLibrary
import app.luma.playback.PlaybackService
import app.luma.playback.PlayerUiState
import app.luma.ui.screens.NowPlayingActions
import app.luma.ui.screens.NowPlayingScreen
import app.luma.ui.theme.NanaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Frame-by-frame recordings of the gestures (JVM rendering, not a device capture). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-mdpi")
class SwipeDemoRecordingTest {
    @get:Rule val compose = createComposeRule()
    private var frame = 0
    private fun cap(dir: String) = compose.onRoot().captureRoboImage("build/outputs/swipe-demo/$dir/f%03d.png".format(frame++))

    @Test fun nowPlayingCoverSwipe() {
        val tracks = DemoLibrary.tracks(ApplicationProvider.getApplicationContext())
        var index by mutableIntStateOf(1)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val scope = rememberCoroutineScope()
            val t = tracks[index]
            NanaTheme {
                NowPlayingScreen(t, PlayerUiState(connected = true, currentId = t.id, isPlaying = true, durationMs = t.durationMs), MutableStateFlow(30_000L), false, null,
                    app.luma.ui.rememberStaticBackdrop(androidx.compose.ui.graphics.Color(0xFF3A2A24)),
                    // Media3 confirms the transition ~120 ms after the command, like the real controller.
                    NowPlayingActions(onSwipeTrack = { fwd -> scope.launch { delay(120); index += if (fwd) 1 else -1 } }),
                    previousTrack = tracks.getOrNull(index - 1), nextTrack = tracks.getOrNull(index + 1))
            }
        }
        repeat(10) { compose.mainClock.advanceTimeByFrame() }
        val cover = compose.onAllNodes(hasContentDescription("Cover of", substring = true)).onFirst()
        frame = 0
        repeat(8) { cap("np"); compose.mainClock.advanceTimeBy(33) }
        // Drag left ~40 % of the cover, then release: commits "next" once, the next cover settles in.
        cover.performTouchInput { down(center) }
        repeat(14) { cover.performTouchInput { moveBy(Offset(-width * 0.03f, 0f)) }; compose.mainClock.advanceTimeBy(16); cap("np") }
        cover.performTouchInput { up() }
        repeat(26) { compose.mainClock.advanceTimeBy(33); cap("np") }
        // A short drag to the right (≈12 %): no command, it settles back.
        val cover2 = compose.onAllNodes(hasContentDescription("Cover of", substring = true)).onFirst()
        cover2.performTouchInput { down(center) }
        repeat(6) { cover2.performTouchInput { moveBy(Offset(width * 0.02f, 0f)) }; compose.mainClock.advanceTimeBy(16); cap("np") }
        cover2.performTouchInput { up() }
        repeat(20) { compose.mainClock.advanceTimeBy(33); cap("np") }
    }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-mdpi")
class TabSwipeDemoRecordingTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun homeToTracks() {
        val app = ApplicationProvider.getApplicationContext<LumaApplication>()
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val s = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Explore the demo first").fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodesWithText("Recently Added").fetchSemanticsNodes().isNotEmpty() }
        if (compose.onAllNodesWithText("Explore the demo first").fetchSemanticsNodes().isNotEmpty())
            compose.onNodeWithText("Explore the demo first").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Recently Added"), 10_000)
        compose.mainClock.autoAdvance = false
        val y = compose.onAllNodesWithContentDescription("Search").fetchSemanticsNodes().minOf { it.boundsInRoot.center.y }
        var f = 0
        fun cap() = compose.onRoot().captureRoboImage("build/outputs/swipe-demo/tabs/f%03d.png".format(f++))
        repeat(6) { cap(); compose.mainClock.advanceTimeBy(33) }
        compose.onRoot().performTouchInput { down(Offset(width * 0.8f, y)) }
        repeat(16) { compose.onRoot().performTouchInput { moveBy(Offset(-width * 0.035f, 0f)) }; compose.mainClock.advanceTimeBy(16); cap() }
        compose.onRoot().performTouchInput { up() }
        repeat(24) { compose.mainClock.advanceTimeBy(33); cap() }
        compose.mainClock.autoAdvance = true
        s.close()
    }
}
