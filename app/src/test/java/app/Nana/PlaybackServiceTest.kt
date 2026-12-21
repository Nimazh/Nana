package app.Nana

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.db.TrackEntity
import app.Nana.playback.PlaybackService
import app.Nana.widget.WidgetStore
import app.Nana.widget.CommandResult
import app.Nana.widget.WidgetCommand
import app.Nana.widget.MediaControllerExecutor
import app.Nana.playback.toMediaItem
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class PlaybackServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<NanaApplication>()

    private fun idleUntil(timeoutMs: Long = 10_000, done: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!done() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20))
            Thread.sleep(5)
        }
    }

    @Test fun coldStartRestoresQueueAndPositionWithoutAutoplay() {
        runBlocking {
            app.container.repository.saveQueue(
                listOf("demo:paper-moons", "demo:low-tide-letters", "demo:shab"), 1, 31_000, false, Player.REPEAT_MODE_ALL,
            )
        }
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        val service = controller.get()
        try {
        idleUntil { !service.isRestoring }
        val p = service.playerForTest
        assertEquals(3, p.mediaItemCount)
        assertEquals("demo:low-tide-letters", p.currentMediaItem?.mediaId)
        assertFalse("Restored playback must stay paused", p.playWhenReady)
        assertEquals(31_000.0, p.currentPosition.toDouble(), 1_000.0)
        assertEquals(Player.REPEAT_MODE_ALL, p.repeatMode)
        } finally { controller.destroy() }
    }

    @Test fun unreadableFileIsSkippedAndReported() {
        val broken = TrackEntity("doc:broken", "file:///nonexistent/broken.mp3", "Broken file", "Nobody", "None", "k", 1000, "imported", 0, null)
        runBlocking { app.container.repository.addImported(listOf(broken)) }
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        val service = controller.get()
        try {
        idleUntil { !service.isRestoring }
        val p = service.playerForTest
        val reached = mutableListOf<Int>()
        p.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { reached += p.currentMediaItemIndex }
        })
        val demo = app.container.repository.demoTracks.first()
        val brokenItem = MediaItem.Builder().setMediaId(broken.id).setUri(broken.uri)
            .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(broken.title).build()).build()
        p.setMediaItems(listOf(brokenItem, demo.toMediaItem()), 0, 0)
        p.prepare()
        p.play()
        idleUntil { app.container.playbackNotices.value != null && reached.contains(1) }
        val notice = app.container.playbackNotices.value
        assertNotNull("A playback error notice should be published", notice)
        assertEquals("Broken file", notice!!.title)
        assertTrue("The queue should advance past the broken file", reached.contains(1))
        } finally { controller.destroy() }
    }

    // ---- 0.9.3: widget commands run on this service's own session and player ----

    private fun <T> pumpMain(d: kotlinx.coroutines.Deferred<T>): T {
        idleUntil(15_000) { d.isCompleted }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class) return d.getCompleted()
    }

    @Test fun widgetCommandsRunOnTheServicesOwnSession() {
        runBlocking { app.container.repository.saveQueue(listOf("demo:paper-moons", "demo:low-tide-letters", "demo:shab"), 0, 0, false, Player.REPEAT_MODE_OFF) }
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        val service = controller.get()
        try {
            idleUntil { !service.isRestoring }
            val exec = MediaControllerExecutor { service.sessionTokenForTest }
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate)
            val r = pumpMain(scope.async { exec.execute(app, WidgetCommand.NEXT) })
            idleUntil(2_000) { service.playerForTest.currentMediaItemIndex == 1 }
            assertEquals(CommandResult.Done, r)
            assertEquals("the service's single player moved", "demo:low-tide-letters", service.playerForTest.currentMediaItem?.mediaId)
            pumpMain(scope.async { exec.execute(app, WidgetCommand.PAUSE) })
            assertFalse(service.playerForTest.playWhenReady)
        } finally { controller.destroy() }
    }

    @Test fun stoppingTheServiceLeavesTheWidgetsPausedOnTheSameSong() {
        runBlocking { app.container.repository.saveQueue(listOf("demo:paper-moons", "demo:shab"), 1, 20_000, false, Player.REPEAT_MODE_OFF) }
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        val service = controller.get()
        idleUntil { !service.isRestoring }
        idleUntil(3_000) { runBlocking { WidgetStore.read(app) }?.trackId == "demo:shab" }
        controller.destroy()
        idleUntil(3_000) { runBlocking { WidgetStore.read(app) }?.isPlaying == false }
        val s = runBlocking { WidgetStore.read(app) }
        assertEquals("demo:shab", s?.trackId); assertFalse(s!!.isPlaying)
    }

    @Test fun clearingTheQueueClearsTheWidgets() {
        runBlocking { app.container.repository.saveQueue(listOf("demo:paper-moons"), 0, 0, false, Player.REPEAT_MODE_OFF) }
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        val service = controller.get()
        try {
            idleUntil { !service.isRestoring }
            idleUntil(3_000) { runBlocking { WidgetStore.read(app) } != null }
            service.playerForTest.clearMediaItems()
            idleUntil(3_000) { runBlocking { WidgetStore.read(app) } == null }
            assertNull("no stale song after the queue empties", runBlocking { WidgetStore.read(app) })
        } finally { controller.destroy() }
    }
}
