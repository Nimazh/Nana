package app.Nana.perf

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.view.FrameMetrics
import android.view.Window
import app.Nana.ui.glass.GlassQuality

/** Counts frames into buckets of a quarter millisecond: percentiles without keeping (or allocating) anything per frame. */
class FrameHistogram {
    private val bins = IntArray(400)
    var frames = 0; private set
    var late = 0; private set
    @Synchronized fun add(ms: Float, missed: Boolean) { bins[(ms * 4f).toInt().coerceIn(0, bins.size - 1)]++; frames++; if (missed) late++ }
    @Synchronized fun percentile(p: Float): Float { if (frames == 0) return 0f; val want = Math.ceil(frames * p / 100.0).toInt().coerceAtLeast(1); var seen = 0; for (i in bins.indices) { seen += bins[i]; if (seen >= want) return (i + 1) / 4f }; return bins.size / 4f }
    @Synchronized fun clear() { bins.fill(0); frames = 0; late = 0 }
}

/**
 * Android's own frame timings of this window (UI thread, GPU, deadline), counted while something moves. After each motion
 * [GlassQuality] hears how it went. Nothing is stored or sent; the hidden performance overlay can show and share it.
 */
class FrameWatch(private val activity: Activity) {
    class Journey(val total: FrameHistogram = FrameHistogram(), val ui: FrameHistogram = FrameHistogram(), val gpu: FrameHistogram = FrameHistogram())
    private var thread: HandlerThread? = null
    @Volatile private var name: String? = null
    private var frames = 0; private var late = 0

    private val listener = Window.OnFrameMetricsAvailableListener { _, m, dropped ->
        val n = name ?: return@OnFrameMetricsAvailableListener
        val total = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1e6f
        val ui = (m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) + m.getMetric(FrameMetrics.ANIMATION_DURATION) + m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) + m.getMetric(FrameMetrics.DRAW_DURATION)) / 1e6f
        val budget = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.DEADLINE) / 1e6f else 1000f / hz
        val missed = total > budget
        synchronized(this) { frames++; if (missed) late++ }
        val j = journeys.getOrPut(n) { Journey() }
        j.total.add(total, missed); j.ui.add(ui, ui > 1000f / hz)
        if (Build.VERSION.SDK_INT >= 31) j.gpu.add(m.getMetric(FrameMetrics.GPU_DURATION) / 1e6f, false)
        if (dropped > 0) synchronized(this) { late += dropped; frames += dropped }
    }

    fun start() {
        if (thread != null) return
        hz = refreshRate(activity)
        val t = HandlerThread("nana-frames").apply { start() }; thread = t
        activity.window.addOnFrameMetricsAvailableListener(listener, Handler(t.looper))
        if (Build.VERSION.SDK_INT >= 29) { val pm = activity.getSystemService(PowerManager::class.java); if (pm != null && pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) GlassQuality.hot() }
        current = java.lang.ref.WeakReference(this)
    }
    fun stop() { val t = thread ?: return; runCatching { activity.window.removeOnFrameMetricsAvailableListener(listener) }; t.quitSafely(); thread = null; name = null; if (current.get() === this) current.clear() }

    private fun begin(n: String) { synchronized(this) { frames = 0; late = 0 }; name = n }
    private fun end() { val n = name; name = null; val (f, l) = synchronized(this) { frames to late }; if (n?.startsWith("player") == true) GlassQuality.report(f, l) }

    companion object {
        val journeys = java.util.concurrent.ConcurrentHashMap<String, Journey>()
        @Volatile var hz = 60f
        private var current = java.lang.ref.WeakReference<FrameWatch>(null)
        /** Marks a motion. Ending it is what may change the glass: never in the middle. */
        fun motion(name: String?) { val w = current.get() ?: return; if (name != null) { if (w.name != name) { if (w.name != null) w.end(); w.begin(name) } } else if (w.name != null) w.end() }
        fun refreshRate(a: Activity): Float = @Suppress("DEPRECATION") runCatching { (if (Build.VERSION.SDK_INT >= 30) a.display else a.windowManager.defaultDisplay)?.refreshRate }.getOrNull() ?: 60f
        fun report(): String = buildString {
            append("Nana ${app.Nana.BuildConfig.VERSION_NAME} (${app.Nana.BuildConfig.VERSION_CODE}) · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
            append("Display ${"%.0f".format(java.util.Locale.ROOT, hz)} Hz · frame budget ${"%.2f".format(java.util.Locale.ROOT, 1000f / hz)} ms · glass level ${GlassQuality.level}\n")
            val rt = Runtime.getRuntime(); append("App heap ${(rt.totalMemory() - rt.freeMemory()) / 1_048_576} MB · native ${android.os.Debug.getNativeHeapAllocatedSize() / 1_048_576} MB\n\n")
            if (journeys.isEmpty()) append("No motion measured yet.\n")
            for ((k, j) in journeys.toSortedMap()) {
                fun f(h: FrameHistogram) = listOf(50f, 90f, 95f, 99f).joinToString(" / ") { "%.1f".format(java.util.Locale.ROOT, h.percentile(it)) }
                append("$k: ${j.total.frames} frames, ${j.total.late} late (${"%.1f".format(java.util.Locale.ROOT, 100f * j.total.late / j.total.frames.coerceAtLeast(1))} %)\n  total ms P50/90/95/99: ${f(j.total)}\n  UI ms: ${f(j.ui)}\n")
                if (j.gpu.frames > 0) append("  GPU ms: ${f(j.gpu)}\n")
            }
        }
    }
}
