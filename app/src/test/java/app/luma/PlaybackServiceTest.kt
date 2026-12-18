package app.luma

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.luma.data.db.TrackEntity
import app.luma.playback.PlaybackService
import app.luma.playback.toMediaItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class PlaybackServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<LumaApplication>()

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
}
