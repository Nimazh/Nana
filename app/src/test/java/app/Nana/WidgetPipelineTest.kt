package app.Nana

import android.net.Uri
import android.os.Looper
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.Track
import app.Nana.data.TrackSource
import app.Nana.widget.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** The service → widget pipeline: serialized, latest state wins, the final paused state is authoritative. */
@RunWith(AndroidJUnit4::class)
class WidgetPipelineTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val exo = ExoPlayer.Builder(ctx).build().apply {
        setMediaItems(listOf("a", "b").map { MediaItem.Builder().setMediaId(it).setUri(Uri.parse("file:///n/$it"))
            .setMediaMetadata(MediaMetadata.Builder().setTitle("Song " + it.uppercase()).build()).build() })
    }
    private var playing = true
    private val p = object : ForwardingPlayer(exo) { override fun isPlaying() = playing }
    private fun track(id: String) = Track(id, "", "Song " + id.uppercase(), "Artist", "", "", 120_000, TrackSource.DEMO, 0, null)

    @After fun tearDown() { main.cancel(); exo.release() }

    private fun settle(ms: Long = 900) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) } }
    private fun stored() = runBlocking { WidgetStore.read(ctx) }

    @Test fun theFirstSnapshotIsNeverLost() {
        val u = WidgetUpdater(ctx, main, { track(it) })
        u.onPlayer(p)                     // immediately after construction, before the collector has run
        settle()
        assertEquals("a", stored()?.trackId); assertTrue(stored()!!.isPlaying)
    }

    @Test fun anEmptyQueueClearsTheWidgets() {
        val u = WidgetUpdater(ctx, main, { track(it) })
        u.onPlayer(p); settle()
        exo.clearMediaItems(); u.onPlayer(p); settle()
        assertNull("no stale song", stored())
    }

    @Test fun theFinalPausedStateBeatsAPendingPlayingSnapshot() {
        val u = WidgetUpdater(ctx, main, { delay(600); track(it) })   // slow artwork/track lookup
        playing = true; u.onPlayer(p)
        settle(100)
        u.onStopped(p)                    // the service goes away while the playing snapshot is still in flight
        settle(1_500)
        assertEquals("a", stored()?.trackId)
        assertFalse("paused is authoritative", stored()!!.isPlaying)
    }

    @Test fun aNewerTrackBeatsAnOlderSlowLookup() {
        val u = WidgetUpdater(ctx, main, { id -> if (id == "a") delay(700); track(id) })
        u.onPlayer(p); settle(120)
        exo.seekTo(1, 0); u.onPlayer(p)
        settle(1_500)
        assertEquals("b", stored()?.trackId); assertEquals("Song B", stored()?.title)
    }

    @Test fun placingAWidgetRepublishesTheCurrentState() {
        val u = WidgetUpdater(ctx, main, { track(it) })
        u.onPlayer(p); settle()
        exo.seekTo(1, 0)                  // no player event delivered to the updater
        WidgetBus.hostsChanged(); settle()
        assertEquals("b", stored()?.trackId)
    }
}
