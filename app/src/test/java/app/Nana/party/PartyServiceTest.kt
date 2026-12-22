package app.Nana.party

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.NanaApplication
import app.Nana.playback.PlaybackService
import app.Nana.widget.CommandResult
import app.Nana.widget.MediaControllerExecutor
import app.Nana.widget.WidgetCommand
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** Personal playback is preserved across a party, and the session/widget path cannot drive a guest's room. */
@RunWith(AndroidJUnit4::class)
class PartyServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<NanaApplication>()
    private val personalIds = listOf("demo:paper-moons", "demo:shab", "demo:paper-moons") // duplicate occurrence on purpose

    private fun idleUntil(timeoutMs: Long = 10_000, done: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!done() && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20)); Thread.sleep(5) }
    }
    private fun idle(ms: Long) { val end = System.currentTimeMillis() + ms; idleUntil(ms) { System.currentTimeMillis() >= end } }

    private fun partyItem() = MediaItem.Builder().setMediaId("party:x1").setUri("nanaparty://item/x1?g=1")
        .setMediaMetadata(MediaMetadata.Builder().setTitle("Shared").setArtist("Host").build()).build()

    private fun startService(): org.robolectric.android.controller.ServiceController<PlaybackService> {
        runBlocking { app.container.repository.saveQueue(personalIds, 1, 20_000, false, Player.REPEAT_MODE_ALL) }
        val c = Robolectric.buildService(PlaybackService::class.java).create()
        idleUntil { !c.get().isRestoring }
        return c
    }

    @Test fun personalQueueIsNeverOverwrittenAndComesBackPaused() {
        val controller = startService()
        val service = controller.get()
        try {
            val p = service.playerForTest
            assertEquals(3, p.mediaItemCount)
            val b = service.partyBindingForTest
            b.beginParty()
            assertTrue(service.partyActiveForTest)
            assertEquals("party starts from an empty timeline", 0, p.mediaItemCount)
            assertEquals(Player.REPEAT_MODE_OFF, p.repeatMode)
            p.setMediaItem(partyItem()); p.prepare(); p.play(); idle(300); p.pause(); p.seekTo(5_000); idle(1_200) // pause = immediate save, plus the 600 ms debounce
            runBlocking {
                val saved = app.container.repository.loadQueue()!!
                assertEquals("saved personal queue untouched by the party", personalIds, saved.ids)
                assertEquals(1, saved.index)
                assertEquals(20_000L, saved.positionMs)
                assertFalse("party items are never liked", app.container.repository.toggleLike("party:x1"))
                app.container.repository.saveQueue(listOf("party:x1"), 0, 0, false, 0)
                assertEquals("party ids are refused by the queue store", personalIds, app.container.repository.loadQueue()!!.ids)
            }
            b.endParty()
            idle(200)
            assertFalse(service.partyActiveForTest)
            assertEquals(personalIds, List(p.mediaItemCount) { p.getMediaItemAt(it).mediaId })
            assertEquals(1, p.currentMediaItemIndex)
            assertEquals(20_000.0, p.currentPosition.toDouble(), 1_000.0)
            assertFalse("restored paused", p.playWhenReady)
            assertEquals(Player.REPEAT_MODE_ALL, p.repeatMode)
        } finally { controller.destroy() }
    }

    private fun <T> pumpMain(d: kotlinx.coroutines.Deferred<T>): T {
        idleUntil(15_000) { d.isCompleted }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class) return d.getCompleted()
    }

    @Test fun guestWidgetAndSessionCommandsCannotSkipSeekOrEditTheRoom() {
        val controller = startService()
        val service = controller.get()
        val party = app.container.party
        try {
            val p = service.playerForTest
            service.partyBindingForTest.beginParty()
            p.setMediaItems(listOf(partyItem(), partyItem().buildUpon().setMediaId("party:x2").build())); p.prepare()
            party.testMode = PartyGuardPlayer.Mode.GUEST
            service.partyBindingForTest.modeChanged()
            val exec = MediaControllerExecutor { service.sessionTokenForTest }
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate)
            pumpMain(scope.async { exec.execute(app, WidgetCommand.NEXT) })
            idle(300)
            assertEquals("widget Next is refused for a guest", "party:x1", p.currentMediaItem?.mediaId)
            val before = party.guestPauses
            p.play(); idle(100)
            val r = pumpMain(scope.async { exec.execute(app, WidgetCommand.PAUSE) })
            idle(200)
            assertNotEquals(CommandResult.Failed::class, r::class)
            assertEquals("widget Pause becomes a local guest pause", before + 1, party.guestPauses)
            assertFalse(p.playWhenReady)
            party.testMode = PartyGuardPlayer.Mode.OFF
            service.partyBindingForTest.modeChanged()
            service.partyBindingForTest.endParty()
        } finally { party.testMode = null; controller.destroy() }
    }
}
