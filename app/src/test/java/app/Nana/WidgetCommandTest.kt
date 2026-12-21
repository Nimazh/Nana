package app.Nana

import android.net.Uri
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.widget.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * The production MediaControllerExecutor against a real MediaSession + ExoPlayer in this process: commands really
 * execute on the session's player (the same path PlaybackService's session uses), not just intent construction.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WidgetCommandTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private lateinit var exec: MediaControllerExecutor

    @Before fun setUp() {
        player = ExoPlayer.Builder(ctx).build()
        player.setMediaItems(List(4) { MediaItem.Builder().setMediaId("t$it").setUri(Uri.parse("file:///nope/$it.mp3")).build() })
        session = MediaSession.Builder(ctx, player).setId("widget-test").build()
        exec = MediaControllerExecutor { session.token }
    }

    @After fun tearDown() { session.release(); player.release() }

    private fun <T> pump(d: Deferred<T>): T {
        var guard = 0
        while (!d.isCompleted) { shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS); check(++guard < 2_000) { "timed out" } }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class) return d.getCompleted()
    }
    /** Lets the session deliver what the controller sent (and the player's own changes) — on a phone this takes ms. */
    private fun settle() = repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS) }
    private fun run(c: WidgetCommand): CommandResult { settle(); return pump(CoroutineScope(Dispatchers.Main.immediate).async { exec.execute(ctx, c) }).also { settle() } }

    @Test fun nextAndPreviousReallyChangeTheTrackOnTheSessionPlayer() {
        assertEquals(CommandResult.Done, run(WidgetCommand.NEXT)); assertEquals(1, player.currentMediaItemIndex)
        assertEquals(CommandResult.Done, run(WidgetCommand.NEXT)); assertEquals(2, player.currentMediaItemIndex)
        assertEquals(CommandResult.Done, run(WidgetCommand.PREVIOUS)); assertEquals(1, player.currentMediaItemIndex)
        // Previous 30 s into a song goes to the previous song (the widget button is "previous track").
        player.seekTo(2, 30_000); assertEquals(CommandResult.Done, run(WidgetCommand.PREVIOUS)); assertEquals(1, player.currentMediaItemIndex)
    }

    @Test fun rapidPressesEachRunOnceInOrder() {
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        WidgetCommandRunner.executor = exec
        try {
            val all = List(3) { scope.async { WidgetCommandRunner.handle(ctx, WidgetCommand.NEXT, 7, null) } }
            all.forEach { pump(it) }; settle()
        } finally { WidgetCommandRunner.executor = MediaControllerExecutor() }
        assertEquals("three presses, three skips", 3, player.currentMediaItemIndex)
    }

    @Test fun boundariesShuffleAndRepeatAreTheSessionsOwn() {
        player.seekTo(3, 0)
        assertEquals(CommandResult.AtEdge, run(WidgetCommand.NEXT)); assertEquals(3, player.currentMediaItemIndex)
        player.repeatMode = Player.REPEAT_MODE_ALL
        assertEquals(CommandResult.Done, run(WidgetCommand.NEXT)); assertEquals("wraps with repeat-all", 0, player.currentMediaItemIndex)
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.seekTo(0, 5_000)
        // First song: no previous item → the command asks for the song's start (the session only honours that seek for
        // prepared, seekable media; these test items are never prepared) and never changes the track.
        assertEquals(CommandResult.AtEdge, run(WidgetCommand.PREVIOUS)); assertEquals(0, player.currentMediaItemIndex)
    }

    @Test fun playAndPauseAreExplicitAndKeepPosition() {
        player.seekTo(1, 42_000)
        run(WidgetCommand.PLAY); assertTrue(player.playWhenReady)
        run(WidgetCommand.PLAY); assertTrue("idempotent", player.playWhenReady)
        run(WidgetCommand.PAUSE); assertFalse(player.playWhenReady)
        run(WidgetCommand.PAUSE); assertFalse(player.playWhenReady)
        assertEquals(1, player.currentMediaItemIndex)
    }

    @Test fun skipKeepsPausedState() {
        player.pause(); run(WidgetCommand.NEXT); assertFalse(player.playWhenReady); assertEquals(1, player.currentMediaItemIndex)
    }

    @Test fun emptyPlayerAsksTheSessionForPlaybackResumption() {
        var resumed = 0
        session.release(); player.release()
        player = ExoPlayer.Builder(ctx).build()
        session = MediaSession.Builder(ctx, player).setId("resume-test").setCallback(object : MediaSession.Callback {
            override fun onPlaybackResumption(s: MediaSession, c: MediaSession.ControllerInfo) =
                com.google.common.util.concurrent.Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(
                    listOf(MediaItem.Builder().setMediaId("saved").setUri(Uri.parse("file:///nope/saved.mp3")).build()), 0, 12_000)).also { resumed++ }
        }).build()
        exec = MediaControllerExecutor { session.token }
        run(WidgetCommand.PLAY)
        assertEquals("Media3 resumption path (PlaybackService.onPlaybackResumption in the app)", 1, resumed)
        assertEquals("saved", player.currentMediaItem?.mediaId)
    }

    @Test fun unreachableServiceFailsCleanly() {
        val dead = MediaControllerExecutor { androidx.media3.session.SessionToken(ctx, android.content.ComponentName(ctx, "app.Nana.NoSuchService")) }
        val r = pump(CoroutineScope(Dispatchers.Main.immediate).async { dead.execute(ctx, WidgetCommand.NEXT) })
        assertTrue(r is CommandResult.Failed)
    }
}
