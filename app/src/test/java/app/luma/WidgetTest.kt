package app.luma

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.luma.data.Art
import app.luma.data.Track
import app.luma.data.TrackSource
import app.luma.widget.*
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.currentTime
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val labels get() = widgetLabels(ctx)
    private val now = 10_000_000L
    private fun state(playing: Boolean = true, pos: Long = 76_000, at: Long = now - 2_000, dur: Long = 146_000, art: String? = "res:1", title: String = "Low Tide Letters", error: Boolean = false) =
        WidgetState("ms:1", title, "Mira Sol", dur, pos, at, playing, art, error)

    @Test fun playingCountsUpFromTheTruePosition() {
        val m = WidgetMapping.model(state(), now, labels)
        assertTrue(m.playing)
        assertEquals(78_000, m.positionMs)                 // 76 s + 2 s since the snapshot
        assertEquals(now - 78_000, m.chronoBase)           // Chronometer shows elapsedRealtime − base = 1:18 and keeps counting
        assertEquals("/ " + WidgetMapping.clock(146_000), m.totalText)
        assertEquals("Low Tide Letters by Mira Sol, playing, 1:18 of 2:26", m.description)
    }

    @Test fun pausedIsStatic() {
        val m = WidgetMapping.model(state(playing = false), now, labels)
        assertFalse("Chronometer must not run", m.playing)
        assertEquals(76_000, m.positionMs)
        assertEquals(now - 76_000, m.chronoBase)
        assertTrue(m.description.contains("paused"))
    }

    @Test fun afterRebootTheLastTrackShowsPaused() {
        // elapsedRealtime restarts at boot, so a snapshot "from the future" is from before the reboot.
        val m = WidgetMapping.model(state(at = now + 5_000_000), now, labels)
        assertFalse(m.playing); assertEquals(76_000, m.positionMs); assertEquals(WidgetModel.Kind.TRACK, m.kind)
    }

    @Test fun staleOrFinishedSnapshotsStop() {
        assertFalse("ended since", WidgetMapping.effectivelyPlaying(state(pos = 140_000, at = now - 60_000), now))
        assertFalse("too old", WidgetMapping.effectivelyPlaying(state(dur = 0, at = now - 7 * 3_600_000L), now))
        assertTrue(WidgetMapping.effectivelyPlaying(state(dur = 0, at = now - 60_000), now))
    }

    @Test fun nothingPlayedYet() {
        val m = WidgetMapping.model(null, now, labels)
        assertEquals(WidgetModel.Kind.EMPTY, m.kind)
        assertEquals("Not playing", m.title); assertEquals("Tap to open Nana", m.artist); assertFalse(m.playing)
    }

    @Test fun missingArtAndErrors() {
        assertNull(WidgetMapping.model(state(art = null), now, labels).artKey)
        val e = WidgetMapping.model(state(error = true), now, labels)
        assertEquals(WidgetModel.Kind.ERROR, e.kind); assertFalse(e.playing); assertEquals("Can't play this file", e.artist)
        assertEquals("Low Tide Letters", e.title)
    }

    @Test fun longAndPersianTitlesPassThroughUntouched() {
        val fa = "شب‌های بی‌پایان و جاده‌ای که هیچ‌وقت تمام نمی‌شود"
        val m = WidgetMapping.model(state(title = fa), now, labels)
        assertEquals(fa, m.title)
        assertTrue(m.description.startsWith(fa))
    }

    @Test fun updaterStateUsesTheLibraryTrack() {
        val t = Track("ms:1", "content://x", "Real title", "Real artist", "Album", "k", 200_000, TrackSource.DEVICE, 0, Art.Audio("content://x"))
        val s = WidgetUpdater.toState(WidgetUpdater.Snapshot("ms:1", "meta", "meta", 0, 5_000, now, true, false), t)
        assertEquals("Real title", s.title); assertEquals(200_000, s.durationMs); assertEquals("audio:content://x", s.artKey)
        assertNull(WidgetUpdater.toState(WidgetUpdater.Snapshot("ms:2", "T", "A", 1, 0, now, false, false), null).artKey)
    }

    @Test fun throttleKeepsTheFirstAndTheLatest() = runTest {
        // 12 rapid skips 50 ms apart → the first at once, then at most one per 300 ms, ending on the last.
        val out = flow { repeat(12) { emit(it); delay(50) } }.throttleLatest(300).toList()
        assertEquals(0, out.first()); assertEquals(11, out.last())
        assertTrue("got ${out.size}", out.size <= 4)
    }

    @Test fun coverViewIsStoredPerWidget() = runBlocking {
        WidgetStore.forget(ctx, intArrayOf(41, 42))
        assertTrue(WidgetStore.toggleCover(ctx, 41))
        assertTrue(WidgetStore.isCover(ctx, 41)); assertFalse(WidgetStore.isCover(ctx, 42))
        assertFalse(WidgetStore.toggleCover(ctx, 41)); assertFalse(WidgetStore.isCover(ctx, 41))
        WidgetStore.toggleCover(ctx, 42); WidgetStore.forget(ctx, intArrayOf(42)); assertFalse(WidgetStore.isCover(ctx, 42))
    }

    @Test fun stateRoundTrips() = runBlocking {
        val s = state()
        WidgetStore.write(ctx, s)
        assertEquals(s, WidgetStore.read(ctx))
        WidgetStore.write(ctx, s.copy(artKey = null, isPlaying = false))
        assertNull(WidgetStore.read(ctx)!!.artKey)
    }

    @Test fun actionIntents() {
        for ((key, name) in listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "play/pause", KeyEvent.KEYCODE_MEDIA_PREVIOUS to "previous", KeyEvent.KEYCODE_MEDIA_NEXT to "next")) {
            val i = WidgetIntents.mediaButton(ctx, key)
            assertEquals(name, Intent.ACTION_MEDIA_BUTTON, i.action)
            assertEquals("androidx.media3.session.MediaButtonReceiver", i.component!!.className)
            @Suppress("DEPRECATION") assertEquals(key, i.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)!!.keyCode)
        }
        assertNotEquals("distinct PendingIntents", WidgetIntents.mediaButton(ctx, KeyEvent.KEYCODE_MEDIA_NEXT).data, WidgetIntents.mediaButton(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS).data)
        val open = WidgetIntents.openNowPlaying(ctx)
        assertEquals(MainActivity::class.java.name, open.component!!.className)
        assertTrue(open.getBooleanExtra(WidgetIntents.EXTRA_OPEN_NOW_PLAYING, false))
        assertTrue(open.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        @Suppress("DEPRECATION") val info = ctx.packageManager.getActivityInfo(open.component!!, 0)
        assertEquals("one task: singleTop", ActivityInfo.LAUNCH_SINGLE_TOP, info.launchMode)
        // The media-button receiver Nana declares handles the broadcast (and playback resumption) with Nana closed.
        val receivers = ctx.packageManager.queryBroadcastReceivers(WidgetIntents.mediaButton(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE), 0)
        assertTrue(receivers.any { it.activityInfo.name == "androidx.media3.session.MediaButtonReceiver" })
    }
}
