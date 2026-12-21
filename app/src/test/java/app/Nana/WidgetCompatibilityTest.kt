package app.Nana

import android.os.Build
import android.os.SystemClock
import android.util.SizeF
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.widget.*
import kotlinx.coroutines.async
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every widget layout through RemoteViews.apply (which enforces the framework's allow-list of view classes, as a
 * launcher does) and reapply, on Android 8 to 14, plus the bitmap budget at 4×4 on a dense screen.
 */
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetCompatibilityTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val state = WidgetState("demo:x", "شب‌های بی‌پایان", "Mira Sol", 146_000, 52_000, SystemClock.elapsedRealtime(), true, "res:" + R.drawable.art_tidelines, liked = true)
    private val sizes = listOf(SizeF(170f, 170f), SizeF(220f, 180f))

    /** Builders decode artwork through Coil, which needs the (paused) main looper: run them off it and pump it. */
    private fun <T> pump(block: suspend () -> T): T {
        val job = kotlinx.coroutines.GlobalScope.async(kotlinx.coroutines.Dispatchers.Default) { block() }
        val end = System.currentTimeMillis() + 60_000
        while (!job.isCompleted) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(3); check(System.currentTimeMillis() < end) { "timed out" } }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class) return job.getCompleted()
    }

    private fun inflateAndReapply(rv: RemoteViews, name: String) {
        val parent = FrameLayout(ctx)
        val v = try { rv.apply(ctx, parent) } catch (t: Throwable) { throw AssertionError("$name failed to inflate on API ${Build.VERSION.SDK_INT}: $t", t) }
        try { rv.reapply(ctx, v) } catch (t: Throwable) { throw AssertionError("$name failed to re-apply on API ${Build.VERSION.SDK_INT}: $t", t) }
    }

    @Config(sdk = [26, 28, 30, 31, 33, 34])
    @Test fun everyLayoutInflatesAndReappliesOnEachApiLevel() {
        val motion = Build.VERSION.SDK_INT >= 31
        val layouts = buildList {
            add(RecordLayout.QUIET); add(RecordLayout.COVER); add(RecordLayout.FB_TO_COVER)
            if (motion) { add(RecordLayout.SPIN); add(RecordLayout.STILL); add(RecordLayout.TO_RECORD) }
        }
        for (l in layouts) inflateAndReapply(pump { WidgetRender.recordViews(ctx, 1, state, WidgetSettings(), l, 30f, 0, sizes) }, "record $l")
        if (motion) for (b in 0 until 12) inflateAndReapply(pump { WidgetRender.recordViews(ctx, 1, state, WidgetSettings(), RecordLayout.TO_COVER, 30f, b, sizes) }, "to-cover $b")
        inflateAndReapply(pump { WidgetRender.recordViews(ctx, 1, null, WidgetSettings(), RecordLayout.QUIET, 0f, 0, sizes) }, "record empty")
        inflateAndReapply(pump { WidgetRender.darkViews(ctx, 2, state, sizes) }, "dark")
        inflateAndReapply(pump { WidgetRender.darkViews(ctx, 2, null, sizes) }, "dark empty")
        for (k in WidgetKind.entries) inflateAndReapply(WidgetRender.fallbackViews(ctx, k, 3, state, sizes), "fallback $k")
        for (id in listOf(R.layout.widget_loading, R.layout.widget_preview_record_layout, R.layout.widget_preview_dark_layout))
            inflateAndReapply(RemoteViews(ctx.packageName, id), ctx.resources.getResourceEntryName(id))
    }

    @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxxhdpi")
    @Test fun everyUpdateStaysWithinTheBitmapBudgetAt4x4() {
        val big = listOf(SizeF(330f, 330f), SizeF(400f, 330f), SizeF(330f, 420f))
        val report = StringBuilder()
        fun check(name: String, rv: RemoteViews) {
            val bytes = RemoteViewsBudget.bitmapBytes(rv); report.append("$name=${bytes / 1024}KB ")
            assertTrue("$name sends ${bytes / 1024} KB", bytes <= WidgetRender.BITMAP_BUDGET)
        }
        for (l in listOf(RecordLayout.SPIN, RecordLayout.STILL, RecordLayout.QUIET, RecordLayout.COVER, RecordLayout.TO_COVER, RecordLayout.TO_RECORD)) {
            val ledger = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<android.graphics.Bitmap, Boolean>())
            val rv = pump { WidgetRender.recordViews(ctx, 1, state, WidgetSettings(), l, 0f, 5, big, quality = WidgetRender.RenderQuality.FULL, ledger = ledger) }
            report.append("(ledger ${ledger.sumOf { it.allocationByteCount.toLong() } / 1024}KB) ")
            check("record-$l", rv)
        }
        check("dark", pump { WidgetRender.darkViews(ctx, 2, state, big) })
        println("PERF widgetPayload {$report}")
    }
}
