package app.Nana

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.Track
import app.Nana.data.TrackSource
import app.Nana.perf.PerfTrace
import app.Nana.ui.components.SwipeDecision
import app.Nana.ui.components.TrackSwipe
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SwipeQueueTest {
    @get:Rule val compose = createComposeRule()
    @org.junit.Before fun on() { PerfTrace.enabled = true; PerfTrace.reset() }
    @org.junit.After fun off() { PerfTrace.enabled = false }

    @Test fun decisionRules() {
        val w = 1000f; val fv = 2000f
        assertEquals("short drag", 0, SwipeDecision.decide(-200f, 0f, w, fv, true, true))
        assertEquals("25 % left = next", 1, SwipeDecision.decide(-250f, 0f, w, fv, true, true))
        assertEquals("25 % right = previous", -1, SwipeDecision.decide(260f, 0f, w, fv, true, true))
        assertEquals("decisive fling", 1, SwipeDecision.decide(-80f, -2500f, w, fv, true, true))
        assertEquals("fling against the drag", 0, SwipeDecision.decide(-80f, 2500f, w, fv, true, true))
        assertEquals("no next track", 0, SwipeDecision.decide(-600f, -3000f, w, fv, true, false))
        assertEquals("no previous track", 0, SwipeDecision.decide(600f, 3000f, w, fv, false, true))
    }

    // ---- Media3's own neighbour logic, which the swipe uses (via the controller) ----
    private fun player(n: Int): ExoPlayer {
        val p = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        p.setMediaItems(List(n) { MediaItem.Builder().setMediaId("t$it").setUri(Uri.parse("file:///nope/$it.mp3")).build() })
        return p
    }

    @Test fun neighboursFollowQueueShuffleRepeatAndBoundaries() {
        val p = player(4)
        assertEquals(C.INDEX_UNSET, p.previousMediaItemIndex); assertEquals(1, p.nextMediaItemIndex)
        p.seekTo(3, 0); assertEquals("end of queue, repeat off", C.INDEX_UNSET, p.nextMediaItemIndex)
        p.repeatMode = Player.REPEAT_MODE_ALL; assertEquals(0, p.nextMediaItemIndex)
        p.repeatMode = Player.REPEAT_MODE_ONE; assertEquals("repeat-one still swipes to another song", C.INDEX_UNSET, p.nextMediaItemIndex)
        p.seekTo(1, 0); assertEquals(2, p.nextMediaItemIndex)
        p.repeatMode = Player.REPEAT_MODE_OFF
        p.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(intArrayOf(2, 0, 3, 1), 7L)); p.shuffleModeEnabled = true
        p.seekTo(0, 0); assertEquals("shuffle order, not list order", 3, p.nextMediaItemIndex); assertEquals(2, p.previousMediaItemIndex)
        p.release()
    }

    @Test fun previousItemChangesSongEvenThirtySecondsIn() {
        val p = player(3); p.seekTo(1, 30_000)
        p.seekToPreviousMediaItem()
        assertEquals("previous song, not a restart", 0, p.currentMediaItemIndex)
        p.seekTo(1, 30_000); p.seekToPrevious()
        assertEquals("the button's seekToPrevious restarts instead (kept for the button)", 1, p.currentMediaItemIndex)
        p.release()
    }

    @Test fun duplicateEntriesAreDistinctNeighbours() {
        val p = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        p.setMediaItems(listOf("a", "b", "a").map { MediaItem.Builder().setMediaId(it).setUri(Uri.parse("file:///n/$it")).build() })
        p.seekTo(1, 0); assertEquals(0, p.previousMediaItemIndex); assertEquals(2, p.nextMediaItemIndex)
        p.release()
    }

    // ---- gesture ownership and commit-once ----
    private fun t(i: Int) = Track("t$i", "", "Song $i", "Artist", "", "", 1000, TrackSource.DEMO, 0, null)

    @Test fun coverSwipeChangesSongNotTabAndContentSwipeChangesTab() {
        val commits = mutableListOf<Boolean>()
        var index by mutableIntStateOf(1)
        var page = -1
        compose.setContent {
            val pager = rememberPagerState { 3 }
            page = pager.currentPage
            HorizontalPager(pager, Modifier.fillMaxSize()) { pg ->
                Box(Modifier.fillMaxSize().testTag("page$pg")) {
                    if (pg == 0) TrackSwipe(t(index), t(index - 1), t(index + 1), { commits += it; index += if (it) 1 else -1 }, Modifier.size(240.dp).testTag("cover")) { tr, _ ->
                        Text(tr.title, Modifier.size(240.dp))
                    }
                }
            }
        }
        compose.onNodeWithTag("cover").performTouchInput { swipeLeft(startX = right - 10f, endX = left + 10f, durationMillis = 200) }
        compose.waitForIdle()
        assertEquals("one commit, forward", listOf(true), commits)
        assertEquals("the tab stayed", 0, page)
        // A short drag commits nothing.
        compose.onNodeWithTag("cover").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(-30f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(-20f, 0f)); up() }
        compose.waitForIdle(); assertEquals(1, commits.size)
        // Below the cover: the pager pages.
        compose.onNodeWithTag("page0").performTouchInput { swipe(androidx.compose.ui.geometry.Offset(right - 10f, bottom - 20f), androidx.compose.ui.geometry.Offset(left + 10f, bottom - 20f), 250) }
        compose.waitForIdle()
        assertEquals("content swipe changes the tab", 1, page)
    }

    @Test fun noNeighbourMeansNoCommandAndDragDoesNotRecompose() {
        val commits = mutableListOf<Boolean>()
        var compositions = 0
        compose.setContent {
            TrackSwipe(t(0), null, t(1), { commits += it }, Modifier.size(240.dp).testTag("cover")) { tr, cur -> if (cur) SideEffect { compositions++ }; Text(tr.title) }
        }
        compose.waitForIdle()
        val before = compositions
        compose.onNodeWithTag("cover").performTouchInput { swipeRight(startX = left + 10f, endX = right - 10f, durationMillis = 300) }
        compose.waitForIdle()
        assertTrue("no previous track: settles back", commits.isEmpty())
        PerfTrace.reset()
        compose.onNodeWithTag("cover").performTouchInput { down(center); repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(-4f, 0f)) } }
        compose.waitForIdle()
        println("PERF swipe {dragEvents=${PerfTrace.count("swipe.drag")}, currentRecompositions=${compositions - before}}")
        assertTrue("the drag really happened", PerfTrace.count("swipe.drag") > 5)
        assertTrue("current content recomposes at most when neighbours appear", compositions - before <= 2)
        compose.onNodeWithTag("cover").performTouchInput { up() }
    }

    /** Dragging the Now Playing cover only moves pixels: the screen body and the seek bar don't recompose. */
    @Test fun nowPlayingDragDoesNotRecomposeTheScreen() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val tracks = app.Nana.data.DemoLibrary.tracks(ctx)
        val t = tracks[1]
        compose.setContent { app.Nana.ui.theme.NanaTheme {
            app.Nana.ui.screens.NowPlayingScreen(t, app.Nana.playback.PlayerUiState(connected = true, currentId = t.id, durationMs = t.durationMs),
                kotlinx.coroutines.flow.MutableStateFlow(30_000L), false, null, app.Nana.ui.rememberStaticBackdrop(androidx.compose.ui.graphics.Color.Black),
                app.Nana.ui.screens.NowPlayingActions(), previousTrack = tracks[0], nextTrack = tracks[2])
        } }
        compose.waitForIdle(); PerfTrace.reset()
        val cover = compose.onAllNodes(hasContentDescription("Cover of", substring = true)).onFirst()
        cover.performTouchInput { down(center); repeat(30) { moveBy(androidx.compose.ui.geometry.Offset(-3f, 0f)) } }
        compose.waitForIdle()
        val body = PerfTrace.count("NowPlaying.body"); val seek = PerfTrace.count("Seek")
        println("PERF npDrag {moves=30, screenBody=$body, seek=$seek, dragEvents=${PerfTrace.count("swipe.drag")}}")
        cover.performTouchInput { up() }
        assertTrue("the drag really happened", PerfTrace.count("swipe.drag") > 10)
        assertEquals(0, body); assertEquals(0, seek)
    }
}
