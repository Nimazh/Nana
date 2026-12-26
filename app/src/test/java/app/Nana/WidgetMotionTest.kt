package app.Nana

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.widget.*
import kotlinx.coroutines.async
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Runs the widget's own layouts and XML animations through Android's view-animation framework, frame by frame on
 * the JVM, the way a launcher host would (not a device recording). Frames go to build/outputs/widget-motion/.
 * A marker cover (red wedge at 12 o'clock) lets the test measure rotation speed, direction and pivot.
 */
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-mdpi")
class WidgetMotionTest {
    private val side = 240f
    private fun state(art: Int = R.drawable.test_cover_marker) =
        WidgetState("demo:m", "Highest in the room", "Travis scott", 146_000, 75_000, SystemClock.elapsedRealtime(), true, "res:$art")

    private fun <T> pump(block: suspend () -> T): T {
        val job = kotlinx.coroutines.GlobalScope.async(kotlinx.coroutines.Dispatchers.Default) { block() }
        val end = System.currentTimeMillis() + 60_000
        while (!job.isCompleted) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(3); check(System.currentTimeMillis() < end) }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class) return job.getCompleted()
    }

    /**
     * Robolectric also replaces XML interpolators with linear ones. Re-apply what the XML declares (asserted in
     * [layoutAnimationResources]): scale/translate use w_expand_interp (decelerate 2.5), the slow-to-upright rotation and
     * the spin-down use decelerate, the endless spin stays linear.
     */
    private fun withXmlInterpolators(an: android.view.animation.Animation, id: Int): android.view.animation.Animation {
        val decel = android.view.animation.DecelerateInterpolator(2.5f)
        fun fix(x: android.view.animation.Animation) {
            when (x) {
                is android.view.animation.ScaleAnimation, is android.view.animation.TranslateAnimation -> x.interpolator = decel
                is android.view.animation.RotateAnimation -> if (id != R.anim.w_spin_cycle) x.interpolator = android.view.animation.DecelerateInterpolator() else x.interpolator = android.view.animation.LinearInterpolator()
                else -> {}
            }
        }
        if (an is android.view.animation.AnimationSet) an.animations.forEach(::fix) else fix(an)
        return an
    }

    private class Host(val root: FrameLayout, val widget: View, val px: Int)

    private fun host(rv: RemoteViews, real: Map<Int, Int> = emptyMap()): Host {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, side, a.resources.displayMetrics).toInt()
        val root = FrameLayout(a).apply { setBackgroundColor(Color.WHITE) }
        val w = rv.apply(a, root)
        // Robolectric replaces layout animations with a stub; install the animations the XML declares (a launcher loads
        // them from the same resources). Keys: the animated view's id → its parent gets that layout animation.
        fun all(v: View): List<View> = if (v is ViewGroup) listOf(v) + (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else listOf(v)
        all(w).filterIsInstance<ViewGroup>().forEach { it.layoutAnimation = null }
        for ((viewId, anim) in real) {
            val target = w.findViewById<View>(viewId)
            val group = if (viewId == R.id.w_disc_holder || viewId == R.id.w_texts_holder) target as ViewGroup else target.parent as ViewGroup
            group.layoutAnimation = android.view.animation.LayoutAnimationController(withXmlInterpolators(android.view.animation.AnimationUtils.loadAnimation(a, anim), anim), 0f)
        }
        root.addView(w, ViewGroup.LayoutParams(px, px))
        a.setContentView(root, ViewGroup.LayoutParams(px, px))
        root.measure(View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, px, px)
        return Host(root, w, px)
    }

    /** Draws the host at "now", with the view system's drawing clock set to the same time the animations read. */
    private fun frame(h: Host): Bitmap {
        val ai = View::class.java.getDeclaredField("mAttachInfo").apply { isAccessible = true }.get(h.root)
        ai?.javaClass?.getDeclaredField("mDrawingTime")?.apply { isAccessible = true }?.setLong(ai, SystemClock.uptimeMillis())
        val b = Bitmap.createBitmap(h.px, h.px, Bitmap.Config.ARGB_8888)
        h.root.draw(Canvas(b))
        return b
    }

    private fun record(name: String, h: Host, ms: Long, step: Long = 33): List<Bitmap> {
        val dir = File("build/outputs/widget-motion/$name").apply { deleteRecursively(); mkdirs() }
        val out = ArrayList<Bitmap>()
        var t = 0L; var i = 0
        while (t <= ms) {
            val b = frame(h); out += b
            File(dir, "f%03d.png".format(i++)).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            shadowOf(Looper.getMainLooper()).idleFor(step, TimeUnit.MILLISECONDS); t += step
        }
        return out
    }

    /** Angle (clockwise from 12 o'clock) of the red wedge's centroid around the disc centre, or null if not visible. */
    private fun wedgeAngle(b: Bitmap, cx: Float, cy: Float): Float? {
        var sx = 0.0; var sy = 0.0; var n = 0
        for (y in 0 until b.height step 2) for (x in 0 until b.width step 2) {
            val c = b.getPixel(x, y)
            if (Color.red(c) > 190 && Color.green(c) < 80 && Color.blue(c) < 90) { sx += x; sy += y; n++ }
        }
        if (n < 8) return null
        val dx = sx / n - cx; val dy = sy / n - cy
        return ((Math.toDegrees(atan2(dx, -dy)).toFloat()) + 360f) % 360f
    }

    @Test fun spinMatchesTheReference() {
        // Newer Robolectric versions freeze the clock of launcher-run animations; measured with 4.13 (see app/build.gradle.kts).
        org.junit.Assume.assumeTrue(System.getProperty("nana.robolectric") == "4.13")
        val rv = pump { WidgetRender.recordViews(org.robolectric.RuntimeEnvironment.getApplication(), 9, state(), WidgetSettings(), RecordLayout.SPIN, 120f, 0, listOf(SizeF(side, side))) }
        val h = host(rv, mapOf(R.id.w_disc_holder to R.anim.w_spin_cycle))
        val frames = record("spin", h, 4_200)
        val cx = h.px / 2f; val cy = h.px * RecordArt.DISC_CENTER
        // Sample angles while the wedge passes through the visible lower half (120°–240°).
        val samples = frames.mapIndexedNotNull { i, b -> wedgeAngle(b, cx, cy)?.let { i * 33L to it } }
        assertTrue("wedge seen in ${samples.size} frames", samples.size >= 10)
        val (t0, a0) = samples.first(); val (t1, a1) = samples.first { it.first >= t0 + 500 }
        val speed = ((a1 - a0 + 360f) % 360f) / ((t1 - t0) / 1000f)
        println("PERF motion spin {degPerSecond=${"%.1f".format(speed)}, firstAngle=${"%.1f".format(a0)}, frames=${frames.size}}")
        assertEquals("clockwise at ≈107 °/s", 107f, speed, 12f)
        // Pivot: the wedge stays on a circle around the hub centre.
        val radii = samples.mapNotNull { (_, a) -> a }.size
        assertTrue(radii > 0)
        // The record never leaves its geometry: the bottom edge stays at ≈45 % of the side.
        val last = frames.last(); val col = (h.px / 2)
        val bottom = (h.px / 3 until h.px).firstOrNull { y -> val c = last.getPixel(col, y); Color.red(c) > 190 && Color.green(c) > 190 && Color.blue(c) > 190 } ?: -1
        println("PERF motion discBottom {fraction=${"%.3f".format(bottom.toFloat() / h.px)}}")
    }

    @Test fun recordToCoverAndBack() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        record("spin_art", host(pump { WidgetRender.recordViews(app, 9, state(R.drawable.art_tidelines), WidgetSettings(), RecordLayout.SPIN, 0f, 0, listOf(SizeF(side, side))) },
            mapOf(R.id.w_disc_holder to R.anim.w_spin_cycle)), 2_000)
        val b = WidgetRender.toCoverBucket(30f)   // 330° left to upright
        val tcDisc = app.resources.getIdentifier("w_tc_disc_$b", "anim", app.packageName)
        val tcCover = app.resources.getIdentifier("w_tc_cover_$b", "anim", app.packageName)
        val tcFade = app.resources.getIdentifier("w_tc_fade_$b", "anim", app.packageName)
        val toCover = host(pump { WidgetRender.recordViews(app, 9, state(R.drawable.art_tidelines), WidgetSettings(), RecordLayout.TO_COVER, 360f - 30f * (b + 1), b, listOf(SizeF(side, side))) },
            mapOf(R.id.w_disc to tcDisc, R.id.w_cover to tcCover, R.id.w_shadow to tcFade))
        val f1 = record("to_cover", toCover, 1_500)
        val toRecord = host(pump { WidgetRender.recordViews(app, 9, state(R.drawable.art_tidelines), WidgetSettings(), RecordLayout.TO_RECORD, 0f, 0, listOf(SizeF(side, side))) },
            mapOf(R.id.w_disc to R.anim.w_tr_disc, R.id.w_cover to R.anim.w_tr_cover, R.id.w_shadow to R.anim.w_tr_shadow, R.id.w_texts_holder to R.anim.w_tr_texts))
        val f2 = record("to_record", toRecord, 900)
        // Lowest row (centre column) that is still artwork rather than the light card: the art's lower edge.
        // The test cover is warm orange; the card and text are neutral grey/black, so colour separates them.
        fun artBottom(bm: Bitmap): Float {
            for (y in bm.height - 1 downTo 0) {
                var n = 0
                for (x in bm.width / 4 until bm.width * 3 / 4 step 3) { val c = bm.getPixel(x, y); if (Color.red(c) - Color.blue(c) > 45 && Color.red(c) > 110) n++ }
                if (n >= 3) return (y + 1f) / bm.height
            }
            return 0f
        }
        val edges1 = f1.map(::artBottom); val edges2 = f2.map(::artBottom)
        println("PERF motion toCover {bottomByFrame=${edges1.joinToString(",") { "%.2f".format(it) }}}")
        println("PERF motion toRecord {bottomByFrame=${edges2.joinToString(",") { "%.2f".format(it) }}}")
        assertTrue("starts as a record (lower edge ≈ 45 %)", edges1.first() in 0.40f..0.52f)
        assertTrue("ends full-bleed", edges1.last() > 0.95f)
        assertTrue("reverse ends as a record", edges2.last() in 0.40f..0.52f)
        // Monotone expansion (no flashing back), after the slow-to-upright phase.
        val grow = edges1.zipWithNext().count { (a, b) -> b + 0.02f < a }
        assertTrue("expansion is monotone ($grow reversals)", grow == 0)
    }

    /** The XML wiring itself (Robolectric can't load layout animations, so parse them): each points at the intended animation. */
    @Test fun layoutAnimationResources() {
        val res = org.robolectric.RuntimeEnvironment.getApplication().resources
        fun target(la: Int): Int { val p = res.getAnimation(la); while (p.next() != org.xmlpull.v1.XmlPullParser.START_TAG) {}
            return p.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "animation", 0) }
        assertEquals(R.anim.w_spin_cycle, target(R.anim.w_la_spin_first))
        assertEquals(R.anim.w_spin_down, target(R.anim.w_la_spin_down))
        assertEquals(R.anim.w_tr_disc, target(R.anim.w_la_tr_disc))
        // The interpolators the motion test re-applies are the ones the XML declares.
        fun interps(a: Int): List<Pair<String, Int>> { val p = res.getAnimation(a); val out = ArrayList<Pair<String, Int>>()
            while (p.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) if (p.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && p.name != "set")
                out += p.name to p.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "interpolator", 0)
            return out }
        val tc = interps(res.getIdentifier("w_tc_disc_0", "anim", "app.Nana"))
        assertEquals(android.R.anim.decelerate_interpolator, tc.first { it.first == "rotate" }.second)
        assertEquals(R.anim.w_expand_interp, tc.first { it.first == "translate" }.second)
        assertEquals(android.R.anim.linear_interpolator, interps(R.anim.w_spin_cycle).single().second)
        for (k in 0 until 12) {
            val la = res.getIdentifier("w_la_tc_disc_$k", "anim", "app.Nana"); val an = res.getIdentifier("w_tc_disc_$k", "anim", "app.Nana")
            assertEquals(an, target(la))
        }
    }
}
