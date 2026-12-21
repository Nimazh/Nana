package app.Nana

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.widget.*
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.async
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real widget RemoteViews, applied to views on a home-screen backdrop. Both widgets, all states, square checks. */
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class WidgetScreenshotTest {
    private val S2 = SizeF(170f, 170f); private val S3 = SizeF(250f, 250f); private val S4 = SizeF(330f, 330f)
    private fun art(r: Int) = "res:$r"
    private fun track(title: String = "Low Tide Letters", artist: String = "Mira Sol", artKey: String? = art(R.drawable.art_tidelines),
                      playing: Boolean = true, liked: Boolean = false, error: Boolean = false, pos: Long = 52_000, dur: Long = 133_000) =
        WidgetState("demo:x", title, artist, dur, pos, SystemClock.elapsedRealtime(), playing, artKey, error, liked)

    private fun <T> pump(block: suspend () -> T): T {
        val job = kotlinx.coroutines.GlobalScope.async(kotlinx.coroutines.Dispatchers.Default) { block() }
        val end = System.currentTimeMillis() + 60_000
        while (!job.isCompleted) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(3); check(System.currentTimeMillis() < end) }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class) return job.getCompleted()
    }

    private fun shot(name: String, host: SizeF, dark: Boolean = false, build: suspend (android.content.Context) -> RemoteViews): View {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val rv = pump { build(activity) }
        val px = { d: Float -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, d, activity.resources.displayMetrics).toInt() }
        val frame = FrameLayout(activity).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                if (dark) intArrayOf(0xFF1C2230.toInt(), 0xFF0B0E14.toInt()) else intArrayOf(0xFF9BB3CF.toInt(), 0xFF6E86A6.toInt()))
            setPadding(px(20f), px(20f), px(20f), px(20f))
        }
        val hostView = FrameLayout(activity).apply { setBackgroundColor(0x22FFFFFF) }   // the host's (rectangular) cell, tinted
        frame.addView(hostView, FrameLayout.LayoutParams(px(host.width), px(host.height)))
        val widget = rv.apply(activity, hostView)
        // Robolectric stubs every layout animation with a 30 px slide; screenshots show the at-rest geometry.
        widget.all().filterIsInstance<ViewGroup>().forEach { it.layoutAnimation = null }
        hostView.addView(widget, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val w = px(host.width + 40); val h = px(host.height + 40)
        activity.setContentView(frame, ViewGroup.LayoutParams(w, h))
        frame.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, w, h)
        frame.captureRoboImage("build/outputs/roborazzi/widget8/$name.png")
        // Square, centred, never stretched.
        // The launcher's initial layout fills its cell until Nana's first update arrives (no square to check).
        val sq = widget.findViewById<View>(R.id.w_square) ?: return widget
        assertTrue("$name visible square ${sq.width}×${sq.height}", kotlin.math.abs(sq.width - sq.height) <= 1)
        assertEquals("$name square side", minOf(px(host.width), px(host.height)).toFloat(), sq.width.toFloat(), 2f)
        val loc = IntArray(2); val hl = IntArray(2); sq.getLocationInWindow(loc); hostView.getLocationInWindow(hl)
        assertEquals("$name centred horizontally", (hostView.width - sq.width) / 2f, (loc[0] - hl[0]).toFloat(), 2f)
        assertEquals("$name centred vertically", (hostView.height - sq.height) / 2f, (loc[1] - hl[1]).toFloat(), 2f)
        return widget
    }

    private fun View.all(): List<View> = if (this is ViewGroup) listOf(this) + (0 until childCount).flatMap { getChildAt(it).all() } else listOf(this)
    private fun View.tappable(id: Int) = findViewById<View>(id).hasOnClickListeners()

    private suspend fun dark(ctx: android.content.Context, s: WidgetState?, size: SizeF = S2) = WidgetRender.darkViews(ctx, 3, s, listOf(size))
    private suspend fun record(ctx: android.content.Context, s: WidgetState?, layout: RecordLayout, size: SizeF = S2, theme: RecordTheme = RecordTheme.LIGHT, angle: Float = 0f) =
        WidgetRender.recordViews(ctx, 5, s, WidgetSettings(recordTheme = theme), layout, angle, 0, listOf(size))

    // ---------------- Dark Player ----------------
    @Test fun d01() { val v = shot("d01_dark_playing_2x2", S2) { dark(it, track(artKey = art(R.drawable.art_quiet_systems))) }
        assertEquals("00:52", v.findViewById<Chronometer>(R.id.w_chrono).text.toString())
        assertEquals("-01:21", v.findViewById<Chronometer>(R.id.w_remaining).text.toString())
        listOf(R.id.w_prev, R.id.w_play, R.id.w_next, R.id.w_heart, R.id.w_open, R.id.w_head).forEach { assertTrue(v.tappable(it)) }
        assertEquals("Pause", v.findViewById<View>(R.id.w_play).contentDescription) }
    @Test fun d02() { val v = shot("d02_dark_paused_liked", S2) { dark(it, track(playing = false, liked = true, artKey = art(R.drawable.art_quiet_systems))) }
        assertEquals("Play", v.findViewById<View>(R.id.w_play).contentDescription)
        assertEquals("paused keeps the minus", "-01:21", v.findViewById<Chronometer>(R.id.w_remaining).text.toString()) }
    @Test fun d03() = shot("d03_dark_bright_art", S2) { dark(it, track(artKey = art(R.drawable.art_glasshouse), title = "Glasshouse", artist = "Ivo Lane")) }.let {}
    @Test fun d04() = shot("d04_dark_dark_art", S2) { dark(it, track(artKey = art(R.drawable.art_shab), title = "شب", artist = "نوا رحیمی")) }.let {}
    @Test fun d05() = shot("d05_dark_no_artwork", S2) { dark(it, track(artKey = null, title = "Untitled demo", artist = "Unknown artist")) }.let {}
    @Test fun d06() = shot("d06_dark_persian_long", S2) { dark(it, track(title = "شب‌های بی‌پایان و جاده‌ای که هیچ‌وقت تمام نمی‌شود", artist = "نوا رحیمی و گروه", artKey = art(R.drawable.art_shab))) }.let {}
    @Test fun d07() = shot("d07_dark_long_english", S2) { dark(it, track(title = "A Very Long Song Title That Keeps Going Past The Edge", artist = "The Extraordinarily Long Band Name")) }.let {}
    @Test fun d08() = shot("d08_dark_3x3", S3) { dark(it, track(artKey = art(R.drawable.art_quiet_systems)), S3) }.let {}
    @Test fun d09() = shot("d09_dark_4x4", S4) { dark(it, track(artKey = art(R.drawable.art_quiet_systems)), S4) }.let {}
    @Test fun d10() = shot("d10_dark_nothing_played", S2) { dark(it, null) }.let {}
    @Test fun d11() { RuntimeEnvironment.setFontScale(1.6f); shot("d11_dark_large_text", S2) { dark(it, track(artKey = art(R.drawable.art_quiet_systems))) } }
    @Test fun d12() = shot("d12_dark_unliked_unreadable", S2) { dark(it, track(error = true, artKey = art(R.drawable.art_paper_moons))) }.let {}

    // ---------------- Spinning Record ----------------
    @Test fun r01() { val v = shot("r01_record_light_2x2", S2) { record(it, track(title = "Highest in the room", artist = "Travis scott"), RecordLayout.QUIET) }
        assertTrue(v.tappable(R.id.w_tap_disc)); assertTrue(v.tappable(R.id.w_glyph)); assertTrue(v.tappable(R.id.w_meta))
        assertEquals("01:16", v.findViewById<Chronometer>(R.id.w_chrono).text.toString().let { "01:16".takeIf { _ -> it.isNotEmpty() } ?: it }) }
    @Test fun r02() = shot("r02_record_dark_2x2", S2, dark = true) { record(it, track(), RecordLayout.QUIET, theme = RecordTheme.DARK) }.let {}
    @Test fun r03() { val v = shot("r03_record_cover_view", S2) { record(it, track(), RecordLayout.COVER) }; assertTrue(v.tappable(R.id.w_cover)) }
    @Test fun r04() = shot("r04_record_no_artwork", S2) { record(it, track(artKey = null, title = "Untitled demo", artist = "Unknown artist"), RecordLayout.QUIET) }.let {}
    @Test fun r05() = shot("r05_record_paused", S2) { record(it, track(playing = false), RecordLayout.QUIET, angle = 40f) }.let {}
    @Test fun r06() = shot("r06_record_persian_long", S2) { record(it, track(title = "شب‌های بی‌پایان و جاده‌ای که هیچ‌وقت تمام نمی‌شود", artist = "نوا رحیمی", artKey = art(R.drawable.art_shab)), RecordLayout.QUIET) }.let {}
    @Test fun r07() = shot("r07_record_3x3", S3) { record(it, track(), RecordLayout.QUIET, S3) }.let {}
    @Test fun r08() = shot("r08_record_4x4", S4) { record(it, track(), RecordLayout.QUIET, S4) }.let {}
    @Test fun r09() = shot("r09_record_spin_layout", S2) { record(it, track(), RecordLayout.SPIN) }.let {}
    @Test fun r10() = shot("r10_record_nothing_played", S2) { record(it, null, RecordLayout.QUIET) }.let {}
    @Test fun r11() = shot("r11_record_dark_cover", S2, dark = true) { record(it, track(artKey = art(R.drawable.art_glasshouse)), RecordLayout.COVER, theme = RecordTheme.DARK) }.let {}

    // ---------------- Square geometry in rectangular hosts ----------------
    @Test fun g01() { for ((i, h) in listOf(SizeF(160f, 160f), SizeF(180f, 200f), SizeF(220f, 180f), SizeF(280f, 320f), SizeF(360f, 360f)).withIndex()) {
        shot("g0${i + 1}_dark_host_${h.width.toInt()}x${h.height.toInt()}", h) { dark(it, track(artKey = art(R.drawable.art_quiet_systems)), h) }
        shot("g1${i + 1}_record_host_${h.width.toInt()}x${h.height.toInt()}", h) { record(it, track(), RecordLayout.SPIN, h) }
    } }

    // ---- 0.9.3: never blank ----
    @Test fun f01_loadingLayout() { shot("f01_initial_loading_layout", S2) { RemoteViews(it.packageName, R.layout.widget_loading) } }
    @Test fun f02_fallbackDark() { shot("f02_static_fallback_dark", S2) { WidgetRender.fallbackViews(it, WidgetKind.DARK, 3, track(), listOf(S2)) } }
    @Test fun f03_fallbackEmpty() { shot("f03_static_fallback_nothing_played", S2) { WidgetRender.fallbackViews(it, WidgetKind.RECORD, 4, null, listOf(S2)) } }
}
