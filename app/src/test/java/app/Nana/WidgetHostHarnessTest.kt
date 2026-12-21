package app.Nana

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.widget.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Collections

/**
 * The real providers, receivers, PendingIntents and RemoteViews through Robolectric's AppWidget host: widgets are
 * created, rendered, re-applied, resized, deleted and clicked; each click travels PendingIntent → WidgetActionReceiver →
 * WidgetCommandRunner. Player commands land in a recording executor here (WidgetCommandTest runs the real
 * MediaController path against a real session).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class WidgetHostHarnessTest {
    private val app = ApplicationProvider.getApplicationContext<NanaApplication>()
    private val mgr get() = AppWidgetManager.getInstance(app)
    private val sm get() = shadowOf(mgr)
    private val commands = Collections.synchronizedList(mutableListOf<WidgetCommand>())
    private val likes = Collections.synchronizedList(mutableListOf<Pair<String, Boolean>>())

    @Before fun setUp() {
        WidgetCommandRunner.executor = object : PlayerCommandExecutor {
            override suspend fun execute(context: Context, command: WidgetCommand): CommandResult { commands += command; return CommandResult.Done }
        }
        WidgetCommandRunner.likeWriter = { _, id, liked -> likes += id to liked }
        state("demo:low-tide-letters", "Low Tide Letters", playing = true)
    }

    @After fun tearDown() { WidgetCommandRunner.executor = MediaControllerExecutor(); WidgetRender.failureHook = null }

    private fun state(id: String, title: String, playing: Boolean = true, liked: Boolean = false) = runBlocking {
        WidgetStore.write(app, WidgetState(id, title, "Mira Sol", 146_000, 52_000, SystemClock.elapsedRealtime(), playing, "res:" + R.drawable.art_tidelines, liked = liked))
    }

    private fun settle(ms: Long = 1_500) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(15) }
    }
    private fun refreshAll() { runBlocking { WidgetRender.updateAll(app) }; settle(300) }
    private fun view(id: Int) = sm.getViewFor(id)
    private fun text(id: Int, viewId: Int) = view(id).findViewById<TextView>(viewId)?.text?.toString()
    private fun click(id: Int, viewId: Int) { val v = view(id).findViewById<View>(viewId); assertNotNull("view $viewId", v); assertTrue(v.performClick()); settle() }

    @Test fun placedWidgetsAreNeverBlankAndShowTheSameSong() {
        val dark = sm.createWidget(NanaDarkWidgetReceiver::class.java, R.layout.widget_loading)
        val rec = sm.createWidget(NanaWidgetReceiver::class.java, R.layout.widget_loading)
        settle()
        for (id in listOf(dark, rec)) {
            assertNotNull("rendered, not the loading layout", view(id).findViewById<View>(R.id.w_square))
            assertEquals("Low Tide Letters", text(id, R.id.w_title))
        }
        // The launcher's initial layout itself is not blank either.
        val loading = android.view.LayoutInflater.from(app).inflate(R.layout.widget_loading, null)
        assertTrue(allText(loading).contains("Nana"))
    }

    @Test fun everyButtonRunsItsCommandExactlyOnce() {
        val dark = sm.createWidget(NanaDarkWidgetReceiver::class.java, R.layout.widget_loading)
        val rec = sm.createWidget(NanaWidgetReceiver::class.java, R.layout.widget_loading)
        settle()
        click(dark, R.id.w_play); click(dark, R.id.w_next); click(dark, R.id.w_prev); click(rec, R.id.w_glyph)
        assertEquals(listOf(WidgetCommand.PAUSE, WidgetCommand.NEXT, WidgetCommand.PREVIOUS, WidgetCommand.PAUSE), commands.toList())
        // Paused: the same buttons now send PLAY (explicit, idempotent).
        state("demo:low-tide-letters", "Low Tide Letters", playing = false); refreshAll()
        click(dark, R.id.w_play); click(rec, R.id.w_glyph)
        assertEquals(listOf(WidgetCommand.PLAY, WidgetCommand.PLAY), commands.takeLast(2))
        assertEquals(6, commands.size)
    }

    @Test fun likeAndUnlikeOnlyTheShownTrack() {
        val dark = sm.createWidget(NanaDarkWidgetReceiver::class.java, R.layout.widget_loading)
        settle()
        click(dark, R.id.w_heart)
        assertEquals(listOf("demo:low-tide-letters" to true), likes.toList())
        assertTrue(runBlocking { WidgetStore.read(app)!!.liked })
        click(dark, R.id.w_heart)                                  // re-rendered as "unlike"
        assertEquals("demo:low-tide-letters" to false, likes.last())
        // An outdated PendingIntent for the previous song never likes the new one.
        val old = WidgetActions.intent(app, WidgetCommand.LIKE, dark, "demo:low-tide-letters")
        state("demo:paper-moons", "Paper Moons"); refreshAll()
        app.sendBroadcast(old); settle()
        assertEquals("stale like ignored", 2, likes.size)
    }

    @Test fun coverViewIsPerWidgetAndTransitionsAreNotInterrupted() {
        val a = sm.createWidget(NanaWidgetReceiver::class.java, R.layout.widget_loading)
        val b = sm.createWidget(NanaWidgetReceiver::class.java, R.layout.widget_loading)
        settle()
        app.sendBroadcast(WidgetActions.intent(app, WidgetCommand.TOGGLE_COVER, a))
        settle(300)
        assertTrue(RecordCover.inTransition(a))
        val during = view(a)
        refreshAll()                                               // an ordinary refresh while the cover unfolds…
        assertSame("…leaves that widget alone", during, view(a))
        settle(WidgetRender.TO_COVER_SETTLE_MS + 800)
        assertTrue(runBlocking { WidgetStore.isCover(app, a) }); assertFalse(runBlocking { WidgetStore.isCover(app, b) })
        assertNotNull("cover view", view(a).findViewById<View>(R.id.w_cover)); assertNull(view(a).findViewById<View>(R.id.w_tap_disc))
        assertNotNull("other widget still the record", view(b).findViewById<View>(R.id.w_tap_disc))
        // Two quick taps: the later one wins, the first one's delayed settle can't override it.
        app.sendBroadcast(WidgetActions.intent(app, WidgetCommand.TOGGLE_COVER, a)); settle(150)
        app.sendBroadcast(WidgetActions.intent(app, WidgetCommand.TOGGLE_COVER, a))
        settle(WidgetRender.TO_COVER_SETTLE_MS + 1_200)
        assertTrue(runBlocking { WidgetStore.isCover(app, a) })
        assertNotNull(view(a).findViewById<View>(R.id.w_cover)); assertNull(view(a).findViewById<View>(R.id.w_tap_disc))
    }

    @Test fun resizeDeleteAndEmptyQueue() {
        val r1 = sm.createWidget(NanaWidgetReceiver::class.java, R.layout.widget_loading)
        val r2 = sm.createWidget(NanaWidgetReceiver::class.java, R.layout.widget_loading)
        val d = sm.createWidget(NanaDarkWidgetReceiver::class.java, R.layout.widget_loading)
        settle()
        // Resize to a rectangle: still a centred square.
        val opts = Bundle().apply { putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(220f, 180f))) }
        mgr.updateAppWidgetOptions(d, opts)
        app.sendBroadcast(Intent(AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED).setClass(app, NanaDarkWidgetReceiver::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, d).putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, opts))
        settle()
        val root = view(d).findViewById<View>(R.id.w_root)
        assertTrue("horizontal padding centres the square", root.paddingLeft > 0 && root.paddingTop == 0)
        // Delete one record widget: the others keep working.
        app.sendBroadcast(Intent(AppWidgetManager.ACTION_APPWIDGET_DELETED).setClass(app, NanaWidgetReceiver::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, r1))
        settle()
        click(r2, R.id.w_glyph); click(d, R.id.w_next)
        assertEquals(listOf(WidgetCommand.PAUSE, WidgetCommand.NEXT), commands.toList())
        // Queue cleared: no stale song anywhere.
        runBlocking { WidgetStore.clear(app) }; refreshAll()
        for (id in listOf(r2, d)) assertNotEquals("Low Tide Letters", text(id, R.id.w_title))
        assertEquals(app.getString(R.string.widget_not_playing), text(r2, R.id.w_title))
    }

    @Test fun failedRenderingFallsBackToAWorkingStaticWidget() {
        val d = sm.createWidget(NanaDarkWidgetReceiver::class.java, R.layout.widget_loading)
        settle()
        WidgetRender.failureHook = { _, _ -> throw OutOfMemoryError("Failed to allocate a 2160016 byte allocation (test)") }
        refreshAll()
        assertNull("fallback layout (no artwork layer)", view(d).findViewById<View>(R.id.w_bg)); assertNotNull(view(d).findViewById<View>(R.id.w_open))
        assertEquals("Low Tide Letters", text(d, R.id.w_title))
        click(d, R.id.w_next)
        assertEquals(listOf(WidgetCommand.NEXT), commands.toList())
        val snap = WidgetDiagnostics.snapshot(app)
        assertTrue(snap.lastError!!.contains("OutOfMemoryError")); assertTrue(snap.lastError!!.contains("stage=build"))
        assertFalse("no titles in diagnostics", WidgetDiagnostics.report(app).contains("Low Tide Letters"))
        // Only the full-quality attempt fails: the reduced one is used instead of the fallback.
        WidgetRender.failureHook = { _, q -> if (q == WidgetRender.RenderQuality.FULL) throw IllegalStateException("full failed") }
        refreshAll()
        assertNotNull("the real Dark Player again", view(d).findViewById<View>(R.id.w_bg))
        assertTrue(WidgetDiagnostics.snapshot(app).lastSuccess!!.contains("/reduced"))
    }

    @Test fun refreshesReapplyWithoutRestartingTheRecord() {
        runBlocking { WidgetStore.writeSettings(app, WidgetSettings()) }
        val r = sm.createWidget(NanaWidgetReceiver::class.java, R.layout.widget_loading)
        settle()
        val first = view(r)
        refreshAll(); refreshAll()
        assertSame("same layout → re-applied, the launcher keeps the running rotation", first, view(r))
    }

    private fun allText(v: View): String = if (v is ViewGroup) (0 until v.childCount).joinToString(" ") { allText(v.getChildAt(it)) } else (v as? TextView)?.text?.toString().orEmpty()
}
