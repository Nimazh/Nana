package app.Nana.party

import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.NanaApplication
import app.Nana.playback.PlaybackService
import app.Nana.playback.PlayerConnection
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The clock behind seek bar and lyrics, connected to the real service through a real MediaController. */
@RunWith(AndroidJUnit4::class)
class PlaybackClockTest {
    private val app get() = ApplicationProvider.getApplicationContext<NanaApplication>()
    private fun idle(ms: Long) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(5)); Thread.sleep(5) } }
    private fun field(o: Any, n: String) = o.javaClass.getDeclaredField(n).apply { isAccessible = true }

    private fun connected(block: (PlaybackService, PlayerConnection, MediaController) -> Unit) {
        runBlocking { app.container.repository.saveQueue(listOf("demo:paper-moons", "demo:shab"), 0, 20_000, false, Player.REPEAT_MODE_OFF) }
        val s = Robolectric.buildService(PlaybackService::class.java).create(); while (s.get().isRestoring) idle(30)
        val f = MediaController.Builder(app, s.get().sessionTokenForTest).setApplicationLooper(Looper.getMainLooper()).buildAsync(); while (!f.isDone) idle(20)
        val c = f.get(); val conn = PlayerConnection(app)
        try {
            field(conn, "controller").set(conn, c); c.addListener(field(conn, "listener").get(conn) as Player.Listener)
            conn.javaClass.getDeclaredMethod("publish", Boolean::class.java).apply { isAccessible = true }.invoke(conn, true); block(s.get(), conn, c)
        } finally { c.release(); s.destroy() }
    }

    @Test fun seekSpeedAndSongChangesSetTheClockAtOnce() = connected { _, conn, c ->
        // The restored song becomes seekable a moment after the controller connects.
        val end = System.currentTimeMillis() + 4_000; while (!conn.state.value.canSeek && System.currentTimeMillis() < end) idle(10)
        assertEquals(20_000.0, conn.clock.value.at(SystemClock.elapsedRealtime()).toDouble(), 50.0); assertFalse(conn.clock.value.advancing); assertTrue(conn.state.value.canSeek)
        conn.seekTo(41_250); assertEquals("in the same moment", 41_250L, conn.clock.value.positionMs); idle(300); assertEquals("and confirmed", 41_250L, conn.clock.value.positionMs); assertFalse("still paused", conn.state.value.playWhenReady)
        conn.seekTo(-5); assertEquals(0L, conn.clock.value.positionMs)
        c.setPlaybackSpeed(1.5f); idle(200); assertEquals(1.5f, conn.clock.value.speed, 0f)
        conn.seekTo(30_000); idle(100); c.seekToNextMediaItem(); idle(300); assertEquals("demo:shab", conn.state.value.currentId); assertEquals("a new song starts at its beginning", 0.0, conn.clock.value.positionMs.toDouble(), 50.0)
    }

    @Test fun aPartyGuestsTapMovesNothing() = connected { service, conn, _ ->
        val party = app.container.party
        try {
            service.partyBindingForTest.beginParty(); service.playerForTest.setMediaItem(MediaItem.Builder().setMediaId("party:x1").setUri("nanaparty://item/x1?g=1").build(), 7_000); party.testMode = PartyGuardPlayer.Mode.GUEST; service.partyBindingForTest.modeChanged(); idle(400)
            assertFalse("the interface knows", conn.state.value.canSeek); val before = conn.clock.value.positionMs; conn.seekTo(30_000); idle(300)
            assertEquals("not even for a moment", before, conn.clock.value.positionMs); assertEquals(7_000L, service.playerForTest.currentPosition)
            party.testMode = PartyGuardPlayer.Mode.HOST; service.partyBindingForTest.modeChanged(); idle(300); assertEquals("a host seeks for the room as soon as the song can be sought", service.playerForTest.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM), conn.state.value.canSeek)
        } finally { party.testMode = null; service.partyBindingForTest.modeChanged(); service.partyBindingForTest.endParty() }
    }
}
