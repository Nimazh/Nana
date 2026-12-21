package app.Nana.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.SizeF
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.widget.RemoteViews
import app.Nana.MainActivity
import app.Nana.R
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

enum class WidgetKind { RECORD, DARK }

/** The layouts a Spinning Record widget can show. Changing layout makes the launcher inflate (and animate) anew. */
enum class RecordLayout(val code: Int) { QUIET(0), SPIN(1), STILL(2), COVER(3), TO_COVER(4), TO_RECORD(5), FB_TO_COVER(6) }

object WidgetIntents {
    const val EXTRA_OPEN_NOW_PLAYING = "app.Nana.extra.OPEN_NOW_PLAYING"
    const val ACTION_TOGGLE_COVER = "app.Nana.widget.TOGGLE_COVER"
    const val ACTION_TOGGLE_LIKE = "app.Nana.widget.TOGGLE_LIKE"
    const val EXTRA_TRACK = "app.Nana.widget.TRACK"

    fun openNowPlaying(context: Context): Intent = Intent(context, MainActivity::class.java)
        .setAction("app.Nana.action.OPEN_NOW_PLAYING")
        .putExtra(EXTRA_OPEN_NOW_PLAYING, true)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun openApp(context: Context): Intent = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun toggleCover(context: Context, appWidgetId: Int): Intent = Intent(context, NanaWidgetReceiver::class.java)
        .setAction(ACTION_TOGGLE_COVER).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        .setData(Uri.parse("nana-widget://cover/$appWidgetId"))

    fun toggleLike(context: Context, trackId: String): Intent = Intent(context, NanaDarkWidgetReceiver::class.java)
        .setAction(ACTION_TOGGLE_LIKE).putExtra(EXTRA_TRACK, trackId)
        .setData(Uri.parse("nana-widget://like/" + Uri.encode(trackId)))

    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    /** Request codes are unique per widget id and action, so no two PendingIntents collapse into one. */
    fun pBroadcast(context: Context, code: Int, i: Intent): PendingIntent = PendingIntent.getBroadcast(context, code, i, FLAGS)
    fun pActivity(context: Context, code: Int, i: Intent): PendingIntent = PendingIntent.getActivity(context, code, i, FLAGS)
}

fun widgetLabels(context: Context) = WidgetLabels(
    context.getString(R.string.widget_not_playing), context.getString(R.string.widget_tap_to_open), context.getString(R.string.widget_cant_play),
    context.getString(R.string.unknown_artist), context.getString(R.string.widget_description_format),
    context.getString(R.string.widget_state_playing), context.getString(R.string.widget_state_paused),
)

/** Square geometry: the widget always draws inside a centred square of side min(width, height). */
object SquareGeometry {
    val DEFAULT = SizeF(170f, 170f)

    /** Sizes the launcher reports (Android 12+: every size it may use; older: portrait and landscape). */
    fun hostSizes(options: Bundle?): List<SizeF> {
        if (options == null) return listOf(DEFAULT)
        if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            if (!sizes.isNullOrEmpty()) return sizes.filter { it.width > 0 && it.height > 0 }.distinct().take(8).ifEmpty { listOf(DEFAULT) }
        }
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH); val maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
        val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT); val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        if (minW <= 0 || maxH <= 0) return listOf(DEFAULT)
        return listOf(SizeF(minW.toFloat(), maxH.toFloat()), SizeF(maxW.toFloat().coerceAtLeast(minW.toFloat()), minH.toFloat().coerceAtLeast(1f))).distinct()
    }

    fun side(s: SizeF) = min(s.width, s.height)

    /** Padding (px) that leaves a centred square; the rest stays transparent. */
    fun padding(s: SizeF, density: Float): IntArray {
        val side = side(s)
        val px = ((s.width - side) / 2f * density).roundToInt(); val py = ((s.height - side) / 2f * density).roundToInt()
        return intArrayOf(px, py, px, py)
    }

    /** Android 12+ sized RemoteViews pick a variant per size; older launchers get a portrait/landscape pair. */
    fun assemble(sizes: List<SizeF>, build: (SizeF) -> RemoteViews): RemoteViews = when {
        sizes.size == 1 -> build(sizes[0])
        Build.VERSION.SDK_INT >= 31 -> RemoteViews(sizes.associateWith(build))
        else -> RemoteViews(build(sizes[1]), build(sizes[0]))   // (landscape, portrait)
    }
}

object WidgetRender {
    const val SPIN_MS = 3360L                       // one turn: 107.1 °/s, the reference's speed
    const val DEG_PER_MS = 360f / SPIN_MS
    const val TO_COVER_SETTLE_MS = 1400L
    const val TO_RECORD_SETTLE_MS = 900L
    private val TO_COVER_LAYOUTS = intArrayOf(
        R.layout.widget_record_to_cover_0, R.layout.widget_record_to_cover_1, R.layout.widget_record_to_cover_2, R.layout.widget_record_to_cover_3,
        R.layout.widget_record_to_cover_4, R.layout.widget_record_to_cover_5, R.layout.widget_record_to_cover_6, R.layout.widget_record_to_cover_7,
        R.layout.widget_record_to_cover_8, R.layout.widget_record_to_cover_9, R.layout.widget_record_to_cover_10, R.layout.widget_record_to_cover_11,
    )

    fun ids(context: Context, kind: WidgetKind): IntArray = runCatching {
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context,
            if (kind == WidgetKind.RECORD) NanaWidgetReceiver::class.java else NanaDarkWidgetReceiver::class.java))
    }.getOrDefault(IntArray(0))

    fun hasAny(context: Context) = ids(context, WidgetKind.RECORD).isNotEmpty() || ids(context, WidgetKind.DARK).isNotEmpty()

    /** Every placed widget; each one fails (and falls back) on its own, and failures are recorded, never swallowed. */
    suspend fun updateAll(context: Context) {
        for ((kind, id) in ids(context, WidgetKind.RECORD).map { WidgetKind.RECORD to it } + ids(context, WidgetKind.DARK).map { WidgetKind.DARK to it }) {
            try { if (kind == WidgetKind.RECORD) updateRecord(context, id) else updateDark(context, id) }
            catch (c: kotlinx.coroutines.CancellationException) { throw c }
            catch (t: Throwable) { WidgetDiagnostics.error(context, kind, id, "update", null, null, null, t, null) }
        }
    }

    // ------------------------------------------------------------------ safe rendering

    /** Bitmap sizes per attempt. FULL keeps the design; REDUCED is the low-memory retry (no host-side motion). */
    enum class RenderQuality(val cap: Int, val transitionCap: Int) { FULL(400, 340), REDUCED(220, 220) }

    /** Distinct bitmaps one update sends (all size variants share them). Kept well under launcher and binder limits. */
    const val BITMAP_BUDGET = 1_300_000L

    /** Tests can make a render attempt fail to exercise the fallbacks. */
    @Volatile var failureHook: ((WidgetKind, RenderQuality) -> Unit)? = null

    class Plan(val views: RemoteViews, val layout: String, val bitmaps: Set<Bitmap>, val after: suspend () -> Unit = {}) {
        val bytes: Long get() = bitmaps.sumOf { it.allocationByteCount.toLong() }
    }

    private fun bitmapLedger(): MutableSet<Bitmap> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

    fun category(m: WidgetModel) = when (m.kind) { WidgetModel.Kind.EMPTY -> "empty"; WidgetModel.Kind.ERROR -> "error"; else -> if (m.playing) "playing" else "paused" }

    /**
     * FULL → REDUCED → static fallback. A failed build, an over-budget payload or a rejected update never leaves the
     * widget blank: the last step is a bitmap-free layout that still plays, pauses, skips and opens Nana.
     */
    private suspend fun safePush(context: Context, kind: WidgetKind, id: Int, sizes: List<SizeF>, state: String, build: suspend (RenderQuality) -> Plan): Boolean {
        val mgr = AppWidgetManager.getInstance(context)
        val sideDp = sizes.maxOf { SquareGeometry.side(it) }.toInt()
        for (q in RenderQuality.entries) {
            var stage = "build"; var layout: String? = null
            try {
                val plan = build(q); layout = plan.layout
                stage = "budget"
                val bytes = plan.bytes
                if (bytes > BITMAP_BUDGET && q != RenderQuality.entries.last()) {
                    WidgetDiagnostics.note(context, "${kind.name.lowercase()} #$id ${plan.layout} over budget (${bytes / 1024} KB) at ${q.name.lowercase()}")
                    continue
                }
                stage = "push"
                mgr.updateAppWidget(id, plan.views)
                plan.after()
                WidgetDiagnostics.success(context, kind, id, "${plan.layout}/${q.name.lowercase()}", sideDp, bytes)
                return true
            } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (t: Throwable) {
                WidgetDiagnostics.error(context, kind, id, stage, layout, state, "${sideDp}dp", t, null)
            }
        }
        return try {
            mgr.updateAppWidget(id, fallbackViews(context, kind, id, WidgetStore.read(context), sizes))
            WidgetDiagnostics.note(context, "${kind.name.lowercase()} #$id static fallback shown")
            true
        } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (t: Throwable) {
            WidgetDiagnostics.error(context, kind, id, "fallback", "FALLBACK", state, "${sideDp}dp", t, false)
            false
        }
    }

    /** No bitmaps, no animations, no API-31-only calls: title, artist, previous / play-pause / next, tap to open. */
    fun fallbackViews(context: Context, kind: WidgetKind, id: Int, state: WidgetState?, sizes: List<SizeF>): RemoteViews {
        val density = context.resources.displayMetrics.density
        val m = WidgetMapping.model(state, SystemClock.elapsedRealtime(), widgetLabels(context))
        return SquareGeometry.assemble(sizes) { size ->
            RemoteViews(context.packageName, R.layout.widget_fallback).apply {
                val pad = SquareGeometry.padding(size, density)
                setViewPadding(R.id.w_root, pad[0], pad[1], pad[2], pad[3])
                setTextViewText(R.id.w_title, m.title)
                setTextViewText(R.id.w_artist, if (m.kind == WidgetModel.Kind.EMPTY) context.getString(R.string.app_name) else m.artist)
                setImageViewResource(R.id.w_play, if (m.playing) R.drawable.ic_wd_pause else R.drawable.ic_wd_play)
                setContentDescription(R.id.w_play, context.getString(if (m.playing) R.string.cd_pause else R.string.cd_play))
                setOnClickPendingIntent(R.id.w_play, WidgetActions.pending(context, if (m.playing) WidgetCommand.PAUSE else WidgetCommand.PLAY, id))
                setOnClickPendingIntent(R.id.w_prev, WidgetActions.pending(context, WidgetCommand.PREVIOUS, id))
                setOnClickPendingIntent(R.id.w_next, WidgetActions.pending(context, WidgetCommand.NEXT, id))
                setOnClickPendingIntent(R.id.w_open, WidgetIntents.pActivity(context, id * 16 + 3,
                    if (m.kind == WidgetModel.Kind.EMPTY) WidgetIntents.openApp(context) else WidgetIntents.openNowPlaying(context)))
                setContentDescription(R.id.w_open, m.description)
            }
        }
    }

    /** Host-side motion needs Android 12 (sizes and margins at runtime); also off in battery saver or with animations removed. */
    fun motionAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        val pm = context.getSystemService(PowerManager::class.java)
        if (pm?.isPowerSaveMode == true) return false
        val scale = runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)
        return scale > 0f
    }

    fun isDark(context: Context, theme: RecordTheme) = when (theme) {
        RecordTheme.LIGHT -> false
        RecordTheme.DARK -> true
        RecordTheme.SYSTEM -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    /** Where the disc is now, estimated from when the launcher was given the current layout. */
    fun currentAngle(m: SpinMemory?, now: Long): Float = when {
        m == null -> 0f
        m.layout == RecordLayout.SPIN.code -> ((m.angle + (now - m.at).coerceAtLeast(0) * DEG_PER_MS) % 360f + 360f) % 360f
        else -> ((m.angle % 360f) + 360f) % 360f
    }

    /** Remaining clockwise turn to upright, quantised to the 12 prepared transitions (30° steps). */
    fun toCoverBucket(angle: Float): Int {
        val r = ((360f - angle) % 360f + 360f) % 360f
        return ((r / 30f).roundToInt() - 1).coerceIn(0, 11)
    }

    /** Chooses the record layout: pure, so it can be tested. */
    fun chooseRecordLayout(transition: RecordLayout?, coverMode: Boolean, hasTrack: Boolean, playing: Boolean, motion: Boolean,
                           settings: WidgetSettings, previous: Int?): RecordLayout {
        if (transition == RecordLayout.TO_COVER) return when {
            !settings.coverMotionEnabled -> RecordLayout.COVER
            motion -> RecordLayout.TO_COVER
            else -> RecordLayout.FB_TO_COVER
        }
        if (transition == RecordLayout.TO_RECORD && settings.coverMotionEnabled && motion) return RecordLayout.TO_RECORD
        if (coverMode && hasTrack) return RecordLayout.COVER
        val spin = motion && settings.spinEnabled
        return when {
            !spin -> RecordLayout.QUIET
            playing -> RecordLayout.SPIN
            previous == RecordLayout.SPIN.code || previous == RecordLayout.STILL.code -> RecordLayout.STILL
            else -> RecordLayout.QUIET
        }
    }

    // ------------------------------------------------------------------ Spinning Record

    suspend fun updateRecord(context: Context, id: Int, transition: RecordLayout? = null, force: Boolean = false) {
        // An ordinary refresh must not interrupt a cover transition the launcher is animating right now.
        if (!force && transition == null && RecordCover.inTransition(id)) return
        val mgr = AppWidgetManager.getInstance(context)
        val sizes = SquareGeometry.hostSizes(mgr.getAppWidgetOptions(id))
        val state = WidgetStore.read(context)
        val settings = WidgetStore.readSettings(context)
        val coverMode = WidgetStore.isCover(context, id)
        val now = SystemClock.elapsedRealtime()
        val m = WidgetMapping.model(state, now, widgetLabels(context))
        val mem = WidgetStore.spinMemory(context, id)
        safePush(context, WidgetKind.RECORD, id, sizes, category(m)) { q ->
            // Reduced quality drops host-side motion: a still record or cover is always the safe state.
            val chosen = chooseRecordLayout(transition, coverMode, state != null, m.playing, motionAllowed(context), settings, mem?.layout)
            val layout = if (q == RenderQuality.FULL) chosen else if (chosen in setOf(RecordLayout.COVER, RecordLayout.TO_COVER, RecordLayout.FB_TO_COVER) && state != null) RecordLayout.COVER else RecordLayout.QUIET
            val angleNow = currentAngle(mem, now)
            // Pre-rotation of the disc bitmap: unchanged while the launcher keeps the same layout (it only re-applies), so the
            // running animation never jumps; chosen anew when the layout changes so the new animation starts where the old one was.
            val same = mem?.layout == layout.code
            val bucket = toCoverBucket(angleNow)
            val pre = when (layout) {
                RecordLayout.SPIN -> if (same) mem!!.angle else angleNow
                RecordLayout.STILL -> if (same) mem!!.angle else angleNow + 24f
                RecordLayout.QUIET -> if (same) mem!!.angle else angleNow
                RecordLayout.TO_COVER -> 360f - 30f * (bucket + 1)
                else -> 0f
            }
            val ledger = bitmapLedger()
            val views = recordViews(context, id, state, settings, layout, pre, bucket, sizes, now, q, ledger)
            Plan(views, layout.name, ledger) { if (!same) WidgetStore.setSpinMemory(context, id, SpinMemory(layout.code, pre % 360f, now)) }
        }
    }

    suspend fun recordViews(context: Context, id: Int, state: WidgetState?, settings: WidgetSettings, layout: RecordLayout, angle: Float,
                            bucket: Int, sizes: List<SizeF>, now: Long = SystemClock.elapsedRealtime(),
                            quality: RenderQuality = RenderQuality.FULL, ledger: MutableSet<Bitmap>? = null): RemoteViews {
        failureHook?.invoke(WidgetKind.RECORD, quality)
        val density = context.resources.displayMetrics.density
        val maxSide = sizes.maxOf { SquareGeometry.side(it) }
        val transitional = layout == RecordLayout.TO_COVER || layout == RecordLayout.TO_RECORD
        val px = (maxSide * density).roundToInt().coerceIn(96, if (transitional) quality.transitionCap else quality.cap)
        val dark = isDark(context, settings.recordTheme)
        val m = WidgetMapping.model(state, now, widgetLabels(context))
        val cover = RecordArt.cover(context, state?.artKey)
        val radius = radiusFrac(context, maxSide, RecordArt.RECORD_RADIUS)
        val shadow = RecordArt.shadow(px, dark)
        val disc = when (layout) {
            RecordLayout.QUIET, RecordLayout.FB_TO_COVER -> RecordArt.cutDisc(cover, state?.artKey, px, angle, context, radius)
            RecordLayout.COVER -> null
            else -> RecordArt.disc(cover, state?.artKey, px, angle, context)
        }
        val coverBmp = if (layout in setOf(RecordLayout.COVER, RecordLayout.TO_COVER, RecordLayout.TO_RECORD, RecordLayout.FB_TO_COVER))
            RecordArt.roundedCover(cover, state?.artKey, px, radius, context) else null
        val text = if (dark) 0xFFF2F2F4.toInt() else 0xFF111113.toInt()
        val muted = if (dark) 0xFF8E8E93.toInt() else 0xFF737377.toInt()
        val progressBmp = RecordArt.progress((px * 0.087f).roundToInt().coerceAtLeast(24), (px * 0.010f).roundToInt().coerceAtLeast(3), m.progress,
            if (dark) 0xFFEDEDEF.toInt() else 0xFF242426.toInt(), if (dark) 0x33FFFFFF else 0x2E000000)
        ledger?.let { l -> listOfNotNull(shadow, disc, coverBmp, progressBmp).forEach { l.add(it) } }
        val layoutId = when (layout) {
            RecordLayout.SPIN -> R.layout.widget_record_spin
            RecordLayout.STILL -> R.layout.widget_record_still
            RecordLayout.QUIET -> R.layout.widget_record_quiet
            RecordLayout.COVER -> R.layout.widget_record_cover
            RecordLayout.TO_COVER -> TO_COVER_LAYOUTS[bucket]
            RecordLayout.TO_RECORD -> R.layout.widget_record_to_record
            RecordLayout.FB_TO_COVER -> R.layout.widget_record_fb_to_cover
        }
        val fontScale = context.resources.configuration.fontScale.coerceIn(1f, 1.3f)
        return SquareGeometry.assemble(sizes) { size ->
            val side = SquareGeometry.side(size)
            RemoteViews(context.packageName, layoutId).apply {
                val pad = SquareGeometry.padding(size, density)
                setViewPadding(R.id.w_root, pad[0], pad[1], pad[2], pad[3])
                if (Build.VERSION.SDK_INT >= 31) setViewOutlinePreferredRadius(R.id.w_square, side * radius, TypedValue.COMPLEX_UNIT_DIP)
                if (layout == RecordLayout.COVER) {
                    setImageViewBitmap(R.id.w_cover, coverBmp)
                    setContentDescription(R.id.w_cover, context.getString(R.string.widget_show_record))
                    setOnClickPendingIntent(R.id.w_cover, WidgetActions.pending(context, WidgetCommand.TOGGLE_COVER, id))
                    return@apply
                }
                // The card is a drawable resource (no bitmap); Android 12+ clips it to the proportional outline.
                setImageViewResource(R.id.w_card, if (dark) R.drawable.w_card_dark else R.drawable.w_card_light)
                setImageViewBitmap(R.id.w_shadow, shadow)
                when (layout) {
                    RecordLayout.SPIN -> { setImageViewBitmap(R.id.w_disc_a, disc); setImageViewBitmap(R.id.w_disc_b, disc); sizeDisc(this, R.id.w_disc_holder, side) }
                    RecordLayout.STILL -> { setImageViewBitmap(R.id.w_disc, disc); sizeDisc(this, R.id.w_disc_holder, side) }
                    RecordLayout.TO_COVER, RecordLayout.TO_RECORD -> { setImageViewBitmap(R.id.w_disc, disc); sizeDisc(this, R.id.w_disc, side) }
                    else -> setImageViewBitmap(R.id.w_disc, disc)
                }
                if (coverBmp != null) setImageViewBitmap(R.id.w_cover, coverBmp)
                recordTexts(this, context, id, m, side * fontScale, text, muted, progressBmp, now, hasState = state != null)
                if (layout == RecordLayout.TO_COVER || layout == RecordLayout.FB_TO_COVER) {
                    setOnClickPendingIntent(R.id.w_cover, WidgetActions.pending(context, WidgetCommand.TOGGLE_COVER, id))
                }
            }
        }
    }

    /** The disc view is S×S, its top 54.7 % of S above the widget: centre 4.7 % above the top edge, lower edge at 45.3 %. */
    private fun sizeDisc(rv: RemoteViews, viewId: Int, side: Float) {
        if (Build.VERSION.SDK_INT < 31) return
        rv.setViewLayoutWidth(viewId, side, TypedValue.COMPLEX_UNIT_DIP)
        rv.setViewLayoutHeight(viewId, side, TypedValue.COMPLEX_UNIT_DIP)
        rv.setViewLayoutMargin(viewId, RemoteViews.MARGIN_TOP, -side * RecordArt.DISC_SHIFT, TypedValue.COMPLEX_UNIT_DIP)
    }

    private fun recordTexts(rv: RemoteViews, context: Context, id: Int, m: WidgetModel, s: Float, text: Int, muted: Int, progress: Bitmap, now: Long, hasState: Boolean) {
        rv.setTextViewText(R.id.w_artist, m.artist); rv.setTextColor(R.id.w_artist, muted)
        rv.setTextViewTextSize(R.id.w_artist, TypedValue.COMPLEX_UNIT_DIP, s * 0.048f)
        rv.setTextViewText(R.id.w_title, m.title); rv.setTextColor(R.id.w_title, if (m.kind == WidgetModel.Kind.ERROR) muted else text)
        rv.setTextViewTextSize(R.id.w_title, TypedValue.COMPLEX_UNIT_DIP, s * 0.052f)
        rv.setImageViewResource(R.id.w_glyph, if (m.playing) R.drawable.ic_widget_wave else R.drawable.ic_widget_pause)
        rv.setInt(R.id.w_glyph, "setColorFilter", muted)
        rv.setContentDescription(R.id.w_glyph, context.getString(if (m.playing) R.string.cd_pause else R.string.cd_play))
        rv.setOnClickPendingIntent(R.id.w_glyph, WidgetActions.pending(context, if (m.playing) WidgetCommand.PAUSE else WidgetCommand.PLAY, id))
        rv.setContentDescription(R.id.w_tap_disc, context.getString(if (hasState) R.string.widget_toggle_cover else R.string.widget_tap_to_open))
        // Nothing played yet: the record opens Nana directly (an activity PendingIntent, no background start).
        rv.setOnClickPendingIntent(R.id.w_tap_disc, if (hasState) WidgetActions.pending(context, WidgetCommand.TOGGLE_COVER, id)
            else WidgetIntents.pActivity(context, id * 16 + 3, WidgetIntents.openApp(context)))
        rv.setContentDescription(R.id.w_meta, m.description)
        rv.setOnClickPendingIntent(R.id.w_meta, WidgetIntents.pActivity(context, id * 16 + 3,
            if (m.kind == WidgetModel.Kind.EMPTY) WidgetIntents.openApp(context) else WidgetIntents.openNowPlaying(context)))
        val track = m.kind == WidgetModel.Kind.TRACK
        rv.setViewVisibility(R.id.w_time, if (track) View.VISIBLE else View.INVISIBLE)
        rv.setViewVisibility(R.id.w_progress, if (track) View.VISIBLE else View.INVISIBLE)
        rv.setImageViewBitmap(R.id.w_progress, progress)
        val chronoRuns = m.playing && abs(m.speed - 1f) < 0.01f
        rv.setChronometer(R.id.w_chrono, now - m.positionMs, null, chronoRuns)
        rv.setTextColor(R.id.w_chrono, text); rv.setTextViewTextSize(R.id.w_chrono, TypedValue.COMPLEX_UNIT_DIP, s * 0.05f)
        rv.setTextViewText(R.id.w_total, " " + m.totalText); rv.setTextColor(R.id.w_total, muted)
        rv.setTextViewTextSize(R.id.w_total, TypedValue.COMPLEX_UNIT_DIP, s * 0.05f)
    }

    /** Corner radius as a fraction of the side: the design's, or the launcher's own radius if that is larger. */
    fun radiusFrac(context: Context, sideDp: Float, design: Float): Float {
        if (Build.VERSION.SDK_INT < 31 || sideDp <= 0f) return design
        val sys = runCatching { context.resources.getDimension(android.R.dimen.system_app_widget_background_radius) / context.resources.displayMetrics.density }.getOrDefault(0f)
        return maxOf(design, (sys / sideDp).coerceAtMost(0.22f))
    }

    // ------------------------------------------------------------------ Dark Player

    suspend fun updateDark(context: Context, id: Int) {
        val mgr = AppWidgetManager.getInstance(context)
        val sizes = SquareGeometry.hostSizes(mgr.getAppWidgetOptions(id))
        val state = WidgetStore.read(context)
        val m = WidgetMapping.model(state, SystemClock.elapsedRealtime(), widgetLabels(context))
        safePush(context, WidgetKind.DARK, id, sizes, category(m)) { q ->
            val ledger = bitmapLedger()
            Plan(darkViews(context, id, state, sizes, quality = q, ledger = ledger), "DARK", ledger)
        }
    }

    suspend fun darkViews(context: Context, id: Int, state: WidgetState?, sizes: List<SizeF>, now: Long = SystemClock.elapsedRealtime(),
                          quality: RenderQuality = RenderQuality.FULL, ledger: MutableSet<Bitmap>? = null): RemoteViews {
        failureHook?.invoke(WidgetKind.DARK, quality)
        val density = context.resources.displayMetrics.density
        val maxSide = sizes.maxOf { SquareGeometry.side(it) }
        val px = (maxSide * density).roundToInt().coerceIn(96, quality.cap)
        val m = WidgetMapping.model(state, now, widgetLabels(context))
        val cover = RecordArt.cover(context, state?.artKey)
        val radius = radiusFrac(context, maxSide, RecordArt.DARK_RADIUS)
        val bg = RecordArt.darkBackground(cover, state?.artKey, px, radius)
        val thumb = RecordArt.thumb(cover, state?.artKey, (px * 0.13f).roundToInt(), context)
        val progress = RecordArt.progress((px * 0.79f).roundToInt(), (px * 0.014f).roundToInt().coerceAtLeast(3), m.progress, 0xFFFFFFFF.toInt(), 0x40FFFFFF)
        ledger?.let { l -> l.add(bg); l.add(thumb); l.add(progress) }
        val fontScale = context.resources.configuration.fontScale.coerceIn(1f, 1.25f)
        val track = m.kind != WidgetModel.Kind.EMPTY
        return SquareGeometry.assemble(sizes) { size ->
            val side = SquareGeometry.side(size); val s = side * fontScale
            RemoteViews(context.packageName, R.layout.widget_dark).apply {
                val pad = SquareGeometry.padding(size, density)
                setViewPadding(R.id.w_root, pad[0], pad[1], pad[2], pad[3])
                if (Build.VERSION.SDK_INT >= 31) setViewOutlinePreferredRadius(R.id.w_square, side * radius, TypedValue.COMPLEX_UNIT_DIP)
                setImageViewBitmap(R.id.w_bg, bg)
                setImageViewBitmap(R.id.w_thumb, thumb)
                // The reference puts the artist above the title.
                setTextViewText(R.id.w_artist, if (track) m.artist.takeUnless { m.kind == WidgetModel.Kind.ERROR } ?: m.title else context.getString(R.string.app_name))
                setTextViewText(R.id.w_title, if (m.kind == WidgetModel.Kind.TRACK) m.title else if (track) context.getString(R.string.widget_cant_play) else m.title)
                setTextViewTextSize(R.id.w_artist, TypedValue.COMPLEX_UNIT_DIP, s * 0.048f)
                setTextViewTextSize(R.id.w_title, TypedValue.COMPLEX_UNIT_DIP, s * 0.040f)
                val open = WidgetIntents.pActivity(context, id * 16 + 3, if (track) WidgetIntents.openNowPlaying(context) else WidgetIntents.openApp(context))
                setOnClickPendingIntent(R.id.w_head, open); setContentDescription(R.id.w_head, m.description)
                setOnClickPendingIntent(R.id.w_bg, open)
                setOnClickPendingIntent(R.id.w_open, open); setContentDescription(R.id.w_open, context.getString(R.string.widget_open_player))
                setViewVisibility(R.id.w_heart, if (state != null) View.VISIBLE else View.INVISIBLE)
                if (state != null) {
                    setImageViewResource(R.id.w_heart, if (m.liked) R.drawable.ic_wd_heart else R.drawable.ic_wd_heart_outline)
                    setContentDescription(R.id.w_heart, context.getString(if (m.liked) R.string.cd_unlike else R.string.cd_like))
                    // Explicit like/unlike for this exact track (validated against the current track on receipt).
                    setOnClickPendingIntent(R.id.w_heart, WidgetActions.pending(context, if (m.liked) WidgetCommand.UNLIKE else WidgetCommand.LIKE, id, state.trackId))
                }
                setViewVisibility(R.id.w_time, if (m.kind == WidgetModel.Kind.TRACK) View.VISIBLE else View.INVISIBLE)
                val runs = m.playing && abs(m.speed - 1f) < 0.01f
                setChronometer(R.id.w_chrono, now - m.positionMs, null, runs)
                setChronometerCountDown(R.id.w_remaining, true)
                // +999 ms: the countdown truncates; players show remaining time rounded up.
                setChronometer(R.id.w_remaining, now + m.remainingMs + 999, "-%s", runs)
                // A stopped Chronometer only applies a new format on its next text update; setting it again does that now.
                setChronometer(R.id.w_remaining, now + m.remainingMs + 999, "-%s", runs)
                setTextViewTextSize(R.id.w_chrono, TypedValue.COMPLEX_UNIT_DIP, s * 0.042f)
                setTextViewTextSize(R.id.w_remaining, TypedValue.COMPLEX_UNIT_DIP, s * 0.042f)
                setImageViewBitmap(R.id.w_progress, progress)
                setImageViewResource(R.id.w_play, if (m.playing) R.drawable.ic_wd_pause else R.drawable.ic_wd_play)
                setContentDescription(R.id.w_play, context.getString(if (m.playing) R.string.cd_pause else R.string.cd_play))
                setContentDescription(R.id.w_prev, context.getString(R.string.cd_previous))
                setContentDescription(R.id.w_next, context.getString(R.string.cd_next))
                // Explicit commands to Nana's own receiver → MediaController on PlaybackService (not MediaButtonReceiver,
                // which drops previous/next on API 26+ and forces a foreground start for play/pause).
                setOnClickPendingIntent(R.id.w_play, WidgetActions.pending(context, if (m.playing) WidgetCommand.PAUSE else WidgetCommand.PLAY, id))
                setOnClickPendingIntent(R.id.w_prev, WidgetActions.pending(context, WidgetCommand.PREVIOUS, id))
                setOnClickPendingIntent(R.id.w_next, WidgetActions.pending(context, WidgetCommand.NEXT, id))
            }
        }
    }
}
