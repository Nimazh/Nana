package app.luma

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.luma.widget.*
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.async
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the real widget RemoteViews (GlanceRemoteViews → apply) on a home-screen backdrop. */
@OptIn(ExperimentalGlanceRemoteViewsApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class WidgetScreenshotTest {
    private val square = DpSize(170.dp, 170.dp)
    private val wide = DpSize(350.dp, 170.dp)
    private val row = DpSize(250.dp, 64.dp)
    private val red = Color(0xFFFF3B47)

    private fun track(title: String = "Low Tide Letters", artist: String = "Mira Sol", art: String? = "res:" + R.drawable.art_tidelines, playing: Boolean = true, error: Boolean = false) =
        WidgetState("demo:low-tide-letters", title, artist, 146_000, 76_000, SystemClock.elapsedRealtime(), playing, art, error)

    private fun shot(name: String, size: DpSize, state: WidgetState?, cover: Boolean = false, dark: Boolean = false, rtl: Boolean = false, check: (View) -> Unit = {}) {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ctx = activity
        val art = pump { RecordArt.load(ctx, state?.artKey) }
        val rv = pump { GlanceRemoteViews().compose(ctx, size, null, Bundle()) { WidgetContent(state, art, cover, red, 7) }.remoteViews }
        val px = { d: Float -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, d, ctx.resources.displayMetrics).toInt() }
        val frame = FrameLayout(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                if (dark) intArrayOf(0xFF1C2230.toInt(), 0xFF0B0E14.toInt()) else intArrayOf(0xFFDCE6F2.toInt(), 0xFFB9C7DA.toInt()))
            setPadding(px(24f), px(24f), px(24f), px(24f))
        }
        val host = FrameLayout(ctx)
        if (rtl) { frame.layoutDirection = View.LAYOUT_DIRECTION_RTL; host.layoutDirection = View.LAYOUT_DIRECTION_RTL }
        frame.addView(host, FrameLayout.LayoutParams(px(size.width.value), px(size.height.value)))
        val widget = rv.apply(ctx, host)
        host.addView(widget, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        activity.setContentView(frame, ViewGroup.LayoutParams(px(size.width.value + 48), px(size.height.value + 48)))
        frame.measure(View.MeasureSpec.makeMeasureSpec(px(size.width.value + 48), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(px(size.height.value + 48), View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, frame.measuredWidth, frame.measuredHeight)
        frame.captureRoboImage("build/outputs/roborazzi/widget/$name.png")
        check(widget)
    }

    /** Runs [block] off the main thread while the (paused) main looper keeps draining, so Glance can't deadlock. */
    private fun <T> pump(block: suspend () -> T): T {
        val job = kotlinx.coroutines.GlobalScope.async(kotlinx.coroutines.Dispatchers.Default) { block() }
        val end = System.currentTimeMillis() + 60_000
        while (!job.isCompleted) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(5)
            check(System.currentTimeMillis() < end) { "widget composition timed out" }
        }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class) return job.getCompleted()
    }

    private fun View.all(): List<View> = if (this is ViewGroup) listOf(this) + (0 until childCount).flatMap { getChildAt(it).all() } else listOf(this)
    private fun View.byDesc(d: String) = all().firstOrNull { it.contentDescription?.toString() == d }
    /** Glance may put the click on the labelled view or on its wrapper. */
    private fun View?.tappable(): Boolean = this != null && (hasOnClickListeners() || (parent as? View)?.hasOnClickListeners() == true ||
        (this is ViewGroup && all().any { it.hasOnClickListeners() }))

    @Test fun w01_square() = shot("w01_2x2_light", square, track()) { v ->
        val chrono = v.all().filterIsInstance<Chronometer>().single()
        assertEquals("ticks from the real position", "01:16", chrono.text.toString())
        assertTrue("play/pause is tappable", v.byDesc("Pause").tappable())
        assertTrue(v.all().any { it.contentDescription?.toString() == "Low Tide Letters by Mira Sol, playing, 1:16 of 2:26" && it.tappable() })
    }
    @Config(qualifiers = "+night")
    @Test fun w02_squareDark() = shot("w02_2x2_dark", square, track(), dark = true)
    @Test fun w03_cover() = shot("w03_2x2_cover_view", square, track(), cover = true) { v ->
        assertTrue(v.byDesc("Cover. Tap to show the record").tappable())
        assertTrue(v.all().filterIsInstance<Chronometer>().isEmpty())
    }
    @Test fun w04_paused() = shot("w04_2x2_paused", square, track(playing = false)) { v -> assertNotNull(v.byDesc("Play")) }
    @Test fun w05_noArt() = shot("w05_2x2_no_artwork", square, track(art = null, title = "Untitled demo", artist = "Unknown artist"))
    @Test fun w06_nothing() = shot("w06_2x2_nothing_played", square, null) { v -> assertTrue(v.all().filterIsInstance<Chronometer>().isEmpty()) }
    @Test fun w07_persian() = shot("w07_2x2_long_persian_title", square, track(title = "شب‌های بی‌پایان و جاده‌ای که هیچ‌وقت تمام نمی‌شود", artist = "نوا رحیمی", art = "res:" + R.drawable.art_shab))
    @Config(qualifiers = "+ldrtl")
    @Test fun w08_rtl() = shot("w08_4x2_rtl", wide, track(title = "شب", artist = "نوا رحیمی", art = "res:" + R.drawable.art_shab), rtl = true)
    @Test fun w09_largeText() { RuntimeEnvironment.setFontScale(1.6f); shot("w09_2x2_large_text", square, track()) { v ->
        assertNotNull("the time is never dropped", v.all().filterIsInstance<Chronometer>().singleOrNull()) } }
    @Test fun w10_wide() = shot("w10_4x2", wide, track()) { v ->
        listOf("Previous", "Pause", "Next").forEach { assertTrue(it, v.byDesc(it).tappable()) }
    }
    @Test fun w11_row() = shot("w11_2x1", row, track())
    @Test fun w12_error() = shot("w12_2x2_unreadable", square, track(error = true))
    @Config(qualifiers = "+night")
    @Test fun w13_wideDark() = shot("w13_4x2_dark", wide, track(art = "res:" + R.drawable.art_glasshouse, title = "Glasshouse", artist = "Ivo Lane"), dark = true)
}
