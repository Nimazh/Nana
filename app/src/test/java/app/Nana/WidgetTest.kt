package app.Nana

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.Art
import app.Nana.data.Track
import app.Nana.data.TrackSource
import app.Nana.widget.*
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
        // Widget buttons go to Nana's own explicit receiver, one PendingIntent identity per widget and action.
        for (c in WidgetCommand.entries) {
            val i = WidgetActions.intent(ctx, c, 5, "ms:1")
            assertEquals(WidgetActionReceiver::class.java.name, i.component!!.className)
            assertEquals(c, WidgetActions.parse(i))
        }
        assertNotEquals(WidgetActions.intent(ctx, WidgetCommand.NEXT, 5).data, WidgetActions.intent(ctx, WidgetCommand.PREVIOUS, 5).data)
        assertNotEquals("per widget", WidgetActions.intent(ctx, WidgetCommand.NEXT, 5).data, WidgetActions.intent(ctx, WidgetCommand.NEXT, 6).data)
        assertNotEquals("per track", WidgetActions.intent(ctx, WidgetCommand.LIKE, 5, "a").data, WidgetActions.intent(ctx, WidgetCommand.LIKE, 5, "b").data)
        val codes = (1..50).flatMap { id -> WidgetCommand.entries.map { WidgetActions.requestCode(id, it) } }
        assertEquals("no request-code collisions", codes.size, codes.toSet().size)
        val open = WidgetIntents.openNowPlaying(ctx)
        assertEquals(MainActivity::class.java.name, open.component!!.className)
        assertTrue(open.getBooleanExtra(WidgetIntents.EXTRA_OPEN_NOW_PLAYING, false))
        assertTrue(open.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        @Suppress("DEPRECATION") val info = ctx.packageManager.getActivityInfo(open.component!!, 0)
        assertEquals("one task: singleTop", ActivityInfo.LAUNCH_SINGLE_TOP, info.launchMode)
        val receivers = ctx.packageManager.queryBroadcastReceivers(WidgetActions.intent(ctx, WidgetCommand.PLAY, 1), 0)
        assertTrue("declared, not exported", receivers.any { it.activityInfo.name == WidgetActionReceiver::class.java.name && !it.activityInfo.exported })
    }

    // ---- 0.8.0: square widgets, motion choices ----

    private val all = WidgetSettings()

    @Test fun recordLayoutChoices() {
        fun pick(t: RecordLayout? = null, cover: Boolean = false, has: Boolean = true, playing: Boolean = true, motion: Boolean = true,
                 s: WidgetSettings = all, prev: Int? = null) = WidgetRender.chooseRecordLayout(t, cover, has, playing, motion, s, prev)
        assertEquals(RecordLayout.SPIN, pick())
        assertEquals("paused after spinning: spin-down", RecordLayout.STILL, pick(playing = false, prev = RecordLayout.SPIN.code))
        assertEquals("paused, never spun: still image", RecordLayout.QUIET, pick(playing = false))
        assertEquals("Android 8–11 / battery saver: no host motion", RecordLayout.QUIET, pick(motion = false))
        assertEquals(RecordLayout.QUIET, pick(s = all.copy(spin = false)))
        assertEquals(RecordLayout.QUIET, pick(s = all.copy(reduceMotion = true)))
        assertEquals(RecordLayout.COVER, pick(cover = true))
        assertEquals("nothing played: no cover view", RecordLayout.SPIN, pick(cover = true, has = false))
        assertEquals(RecordLayout.TO_COVER, pick(t = RecordLayout.TO_COVER, cover = true))
        assertEquals("transition off: instant", RecordLayout.COVER, pick(t = RecordLayout.TO_COVER, cover = true, s = all.copy(coverMotion = false)))
        assertEquals("old Android: fade fallback", RecordLayout.FB_TO_COVER, pick(t = RecordLayout.TO_COVER, cover = true, motion = false))
        assertEquals(RecordLayout.TO_RECORD, pick(t = RecordLayout.TO_RECORD))
        assertEquals(RecordLayout.SPIN, pick(t = RecordLayout.TO_RECORD, s = all.copy(coverMotion = false)))
    }

    @Test fun angleContinuity() {
        // Spinning since t=1000 from 30°: after 1.68 s it has turned 180°.
        val m = SpinMemory(RecordLayout.SPIN.code, 30f, 1_000)
        assertEquals(210f, WidgetRender.currentAngle(m, 1_000 + WidgetRender.SPIN_MS / 2), 0.5f)
        assertEquals("still keeps its angle", 77f, WidgetRender.currentAngle(SpinMemory(RecordLayout.STILL.code, 77f, 0), 99_999), 0.01f)
        assertEquals(0f, WidgetRender.currentAngle(null, 5), 0f)
        assertEquals("107 °/s like the reference", 107.1f, WidgetRender.DEG_PER_MS * 1000, 0.1f)
        // Remaining turn to upright, in 30° buckets: 350° → 10° left → first bucket; 10° → 350° left → last.
        assertEquals(0, WidgetRender.toCoverBucket(350f)); assertEquals(11, WidgetRender.toCoverBucket(10f)); assertEquals(5, WidgetRender.toCoverBucket(180f))
    }

    @Test fun squarePadding() {
        for ((w, h) in listOf(160f to 160f, 180f to 200f, 220f to 180f, 280f to 320f, 360f to 360f)) {
            val p = SquareGeometry.padding(android.util.SizeF(w, h), 2.75f)
            val iw = w * 2.75f - p[0] - p[2]; val ih = h * 2.75f - p[1] - p[3]
            assertEquals("$w×$h", iw, ih, 1.01f)
            assertEquals(p[0], p[2]); assertEquals(p[1], p[3])
        }
    }

    @Test fun refreshIntervals() {
        assertEquals(4_000, WidgetUpdater.refreshInterval(146_000, 1f))        // short songs: the floor
        assertEquals(15_000, WidgetUpdater.refreshInterval(60 * 60_000L, 1f))   // long ones: the ceiling
        assertEquals("speed ≠ 1: text refresh each second", 1_000, WidgetUpdater.refreshInterval(146_000, 1.5f))
    }

    @Test fun speedAndLike() {
        val m = WidgetMapping.model(state().copy(speed = 2f, liked = true), now, labels)
        assertEquals("2 s at 2× = 4 s of song", 80_000, m.positionMs)
        assertTrue(m.liked)
        val like = WidgetActions.intent(ctx, WidgetCommand.LIKE, 3, "ms:7")
        assertEquals(WidgetCommand.LIKE, WidgetActions.parse(like)); assertEquals("ms:7", like.getStringExtra(WidgetActions.EXTRA_TRACK))
        assertNotEquals(WidgetActions.intent(ctx, WidgetCommand.TOGGLE_COVER, 1).data, WidgetActions.intent(ctx, WidgetCommand.TOGGLE_COVER, 2).data)
    }

    @Test fun likeOnlyTouchesTheCurrentTrack() = runBlocking {
        WidgetStore.write(ctx, state())
        WidgetStore.setLiked(ctx, "other", true); assertFalse(WidgetStore.read(ctx)!!.liked)
        WidgetStore.setLiked(ctx, "ms:1", true); assertTrue(WidgetStore.read(ctx)!!.liked)
    }

    @Test fun settingsRoundTrip() = runBlocking {
        val s = WidgetSettings(RecordTheme.DARK, spin = false, coverMotion = true, reduceMotion = true)
        WidgetStore.writeSettings(ctx, s); assertEquals(s, WidgetStore.readSettings(ctx))
        assertFalse(s.spinEnabled); assertFalse(s.coverMotionEnabled)
        WidgetStore.writeSettings(ctx, WidgetSettings()); assertEquals(WidgetSettings(), WidgetStore.readSettings(ctx))
    }

    @Test fun bothProvidersAreRegistered() {
        val pm = ctx.packageManager
        for (c in listOf("app.Nana.widget.NanaWidgetReceiver", "app.Nana.widget.NanaDarkWidgetReceiver")) {
            @Suppress("DEPRECATION") val info = pm.getReceiverInfo(android.content.ComponentName(ctx, c), android.content.pm.PackageManager.GET_META_DATA)
            assertNotNull(c, info.metaData?.getInt("android.appwidget.provider"))
        }
    }
}
