package app.luma.widget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.TypedValue
import android.view.KeyEvent
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.layout.*
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import app.luma.MainActivity
import app.luma.R
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Colors that follow the system's light/dark setting (day = the reference's light card). */
private object WColors {
    val text = androidx.glance.color.ColorProvider(day = Color(0xFF111114), night = Color(0xFFF2F2F4))
    val muted = androidx.glance.color.ColorProvider(day = Color(0xFF6E6E73), night = Color(0xFF9E9EA4))
    val track = androidx.glance.color.ColorProvider(day = Color(0x26000000), night = Color(0x33FFFFFF))
    val chip = androidx.glance.color.ColorProvider(day = Color(0x14000000), night = Color(0x1FFFFFFF))
}

/** Layout breakpoints (SizeMode.Responsive): one row, square 2×2, wide 4×2. */
object WidgetSizes {
    val ROW = DpSize(180.dp, 56.dp)
    val ROW_WIDE = DpSize(260.dp, 56.dp)
    val SQUARE = DpSize(140.dp, 140.dp)
    val SQUARE_TALL = DpSize(170.dp, 180.dp)
    val WIDE = DpSize(280.dp, 140.dp)
    val all = setOf(ROW, ROW_WIDE, SQUARE, SQUARE_TALL, WIDE)
    fun isRow(s: DpSize) = s.height < 100.dp
    fun isWide(s: DpSize) = !isRow(s) && s.width >= 250.dp
}

object WidgetIntents {
    const val EXTRA_OPEN_NOW_PLAYING = "app.luma.extra.OPEN_NOW_PLAYING"

    /** Media-button broadcast to Media3's MediaButtonReceiver: works with Nana closed and resumes after a reboot. */
    fun mediaButton(context: Context, keyCode: Int): Intent = Intent(Intent.ACTION_MEDIA_BUTTON)
        .setComponent(ComponentName(context.packageName, "androidx.media3.session.MediaButtonReceiver"))
        .setPackage(context.packageName)
        .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        // Distinct data per key so PendingIntents for play/pause, previous and next never collapse into one.
        .setData(android.net.Uri.parse("nana-widget://media/$keyCode"))

    fun openNowPlaying(context: Context): Intent = Intent(context, MainActivity::class.java)
        .setAction("app.luma.action.OPEN_NOW_PLAYING")
        .putExtra(EXTRA_OPEN_NOW_PLAYING, true)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun openApp(context: Context): Intent = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Tapping the record toggles Cover view for that widget (stored per widget id, survives reboot). */
class ToggleCoverAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[WIDGET_ID] ?: GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        WidgetStore.toggleCover(context, id)
        NanaWidget().update(context, glanceId)
    }
    companion object { val WIDGET_ID = ActionParameters.Key<Int>("appWidgetId") }
}

class NanaWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(WidgetSizes.all)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val first = WidgetStore.read(context)
        val firstCover = WidgetStore.isCover(context, appWidgetId)
        val accent = widgetAccent(context)
        val firstArt = RecordArt.cached(first?.artKey) ?: RecordArt.load(context, first?.artKey)
        provideContent {
            val state by WidgetStore.state(context).collectAsState(first)
            val cover by WidgetStore.cover(context, appWidgetId).collectAsState(firstCover)
            // Artwork is rendered off the main thread; changing tracks cancels the previous render.
            var art by remember(state?.artKey) { mutableStateOf(if (firstArt.key == state?.artKey) firstArt else RecordArt.cached(state?.artKey)) }
            LaunchedEffect(state?.artKey) { art = RecordArt.load(context, state?.artKey) }
            WidgetContent(state, art, cover, accent, appWidgetId)
        }
    }

    companion object {
        suspend fun widgetAccent(context: Context): Color = runCatching {
            val c = (context.applicationContext as app.luma.LumaApplication).container.prefs.flow.first().theme
            c.accent.seed ?: app.luma.ui.theme.hsl(c.customHue, 0.88f, 0.60f)
        }.getOrDefault(Color(0xFFFF3B47))
    }
}

class NanaWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NanaWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { WidgetStore.forget(context, appWidgetIds) }
            pending.finish()
        }
    }
}

fun widgetLabels(context: Context) = WidgetLabels(
    context.getString(R.string.widget_not_playing), context.getString(R.string.widget_tap_to_open), context.getString(R.string.widget_cant_play),
    context.getString(R.string.unknown_artist), context.getString(R.string.widget_description_format),
    context.getString(R.string.widget_state_playing), context.getString(R.string.widget_state_paused),
)

/** The whole widget; also used for screenshots and the generated preview through GlanceRemoteViews. */
@Composable
fun WidgetContent(state: WidgetState?, art: WidgetArt?, cover: Boolean, accent: Color, appWidgetId: Int, nowElapsed: Long = SystemClock.elapsedRealtime()) {
    val context = LocalContext.current
    val size = LocalSize.current
    val m = WidgetMapping.model(state, nowElapsed, widgetLabels(context))
    val toggle = actionRunCallback<ToggleCoverAction>(actionParametersOf(ToggleCoverAction.WIDGET_ID to appWidgetId))
    val open = if (m.kind == WidgetModel.Kind.EMPTY) actionStartActivity(WidgetIntents.openApp(context)) else actionStartActivity(WidgetIntents.openNowPlaying(context))
    val root = GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(R.dimen.nana_widget_radius).background(ImageProvider(R.drawable.widget_bg))
    when {
        WidgetSizes.isRow(size) -> Row(root.clickable(open).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            art?.let { Image(ImageProvider(it.small), null, GlanceModifier.size(40.dp)) }
            Column(GlanceModifier.defaultWeight().padding(horizontal = 10.dp).semantics { contentDescription = m.description }) {
                Text(m.title, maxLines = 1, style = TextStyle(color = WColors.text, fontSize = 13.sp, fontWeight = FontWeight.Bold))
                Text(m.artist, maxLines = 1, style = TextStyle(color = WColors.muted, fontSize = 11.sp))
            }
            if (m.kind != WidgetModel.Kind.EMPTY) PlayPause(context, m.playing, 40.dp, big = true)
        }
        cover && m.kind != WidgetModel.Kind.EMPTY && art?.cover != null -> Box(root) {
            Image(ImageProvider(art.cover), context.getString(R.string.cd_cover_of, m.title), GlanceModifier.fillMaxSize(), contentScale = ContentScale.Crop)
            // Same hit areas as the record layout: the top (where the record was) toggles back, the rest opens Now Playing.
            Column(GlanceModifier.fillMaxSize()) {
                Spacer(GlanceModifier.fillMaxWidth().defaultWeight().clickable(toggle).semantics { contentDescription = context.getString(R.string.widget_show_record) })
                Spacer(GlanceModifier.fillMaxWidth().defaultWeight().clickable(open).semantics { contentDescription = m.description })
            }
        }
        WidgetSizes.isWide(size) -> Row(root, verticalAlignment = Alignment.Top) {
            Box(GlanceModifier.width((size.width.value * 0.42f).dp).fillMaxHeight().clickable(toggle), contentAlignment = Alignment.TopCenter) {
                art?.let { Image(ImageProvider(it.disc), context.getString(R.string.widget_toggle_cover), GlanceModifier.fillMaxWidth().padding(horizontal = 8.dp), contentScale = ContentScale.Fit) }
            }
            Column(GlanceModifier.defaultWeight().fillMaxHeight().padding(end = 14.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextBlock(context, m, accent, open, align = Alignment.Start, glyph = false)
                Spacer(GlanceModifier.height(6.dp))
                if (m.kind != WidgetModel.Kind.EMPTY) Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Control(context, R.drawable.ic_widget_prev, R.string.cd_previous, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                    Spacer(GlanceModifier.width(4.dp))
                    PlayPause(context, m.playing, 48.dp, big = true, filled = true)
                    Spacer(GlanceModifier.width(4.dp))
                    Control(context, R.drawable.ic_widget_next, R.string.cd_next, KeyEvent.KEYCODE_MEDIA_NEXT)
                }
            }
        }
        else -> Column(root, horizontalAlignment = Alignment.CenterHorizontally) {
            // The record takes what the text leaves; the text block (and the time in it) is never clipped.
            Box(GlanceModifier.fillMaxWidth().defaultWeight().clickable(toggle), contentAlignment = Alignment.TopCenter) {
                art?.let { Image(ImageProvider(it.disc), context.getString(R.string.widget_toggle_cover), GlanceModifier.fillMaxSize().padding(horizontal = 4.dp), contentScale = ContentScale.Fit) }
            }
            TextBlock(context, m, accent, open, align = Alignment.CenterHorizontally, glyph = true)
            Spacer(GlanceModifier.height(9.dp))
        }
    }
}

@Composable
private fun TextBlock(context: Context, m: WidgetModel, accent: Color, open: androidx.glance.action.Action, align: Alignment.Horizontal, glyph: Boolean) {
    val big = context.resources.configuration.fontScale > 1.3f
    val textAlign = if (align == Alignment.Start) TextAlign.Start else TextAlign.Center
    Column(horizontalAlignment = align, modifier = GlanceModifier.fillMaxWidth()) {
        if (glyph) {
            if (m.kind == WidgetModel.Kind.EMPTY) Spacer(GlanceModifier.height(8.dp))
            else Box(
                GlanceModifier.size(48.dp, 24.dp).clickable(actionSendBroadcast(WidgetIntents.mediaButton(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)))
                    .semantics { contentDescription = context.getString(if (m.playing) R.string.cd_pause else R.string.cd_play) },
                contentAlignment = Alignment.Center,
            ) { Image(ImageProvider(if (m.playing) R.drawable.ic_widget_wave else R.drawable.ic_widget_pause), null, GlanceModifier.size(14.dp),
                colorFilter = androidx.glance.ColorFilter.tint(WColors.muted)) }
        }
        Column(horizontalAlignment = align, modifier = GlanceModifier.fillMaxWidth().padding(horizontal = 10.dp).clickable(open).semantics { contentDescription = m.description }) {
            // With very large text the artist line gives way first, so the title and the time always fit.
            if (!(big && glyph)) Text(m.artist, maxLines = 1, style = TextStyle(color = WColors.muted, fontSize = if (glyph) 10.sp else 11.sp, textAlign = textAlign))
            Text(m.title, maxLines = 1, style = TextStyle(color = if (m.kind == WidgetModel.Kind.ERROR) WColors.muted else WColors.text, fontSize = if (glyph) 12.sp else 13.sp,
                fontWeight = FontWeight.Bold, textAlign = textAlign))
            if (m.kind == WidgetModel.Kind.TRACK) {
                Spacer(GlanceModifier.height(4.dp))
                Progress(m.progress, accent)
                Spacer(GlanceModifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AndroidRemoteViews(RemoteViews(context.packageName, R.layout.widget_chrono).apply {
                        setChronometer(R.id.widget_chrono, m.chronoBase, null, m.playing)
                    })
                    Text(" " + m.totalText, maxLines = 1, style = TextStyle(color = WColors.muted, fontSize = 12.sp))
                }
            }
        }
    }
}

/** A short thin line, like the reference: 44 dp, accent part = position. Refreshed on events and every 30 s while playing. */
@Composable
private fun Progress(fraction: Float, accent: Color) {
    val total = 44f
    Box(GlanceModifier.width(total.dp).height(3.dp).cornerRadius(2.dp).background(WColors.track)) {
        val w = (total * fraction).coerceIn(if (fraction > 0f) 3f else 0f, total)
        if (w > 0f) Box(GlanceModifier.width(w.dp).height(3.dp).cornerRadius(2.dp).background(accent)) {}
    }
}

@Composable
private fun PlayPause(context: Context, playing: Boolean, size: Dp, big: Boolean, filled: Boolean = false) {
    Box(
        GlanceModifier.size(size).let { if (filled) it.background(ImageProvider(R.drawable.widget_chip)) else it }
            .clickable(actionSendBroadcast(WidgetIntents.mediaButton(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)))
            .semantics { contentDescription = context.getString(if (playing) R.string.cd_pause else R.string.cd_play) },
        contentAlignment = Alignment.Center,
    ) { Image(ImageProvider(if (playing) R.drawable.ic_widget_pause_big else R.drawable.ic_widget_play), null,
        GlanceModifier.size(if (big) 24.dp else 18.dp), colorFilter = androidx.glance.ColorFilter.tint(WColors.text)) }
}

@Composable
private fun Control(context: Context, icon: Int, label: Int, keyCode: Int) {
    Box(GlanceModifier.size(48.dp).cornerRadius(24.dp).clickable(actionSendBroadcast(WidgetIntents.mediaButton(context, keyCode)))
        .semantics { contentDescription = context.getString(label) }, contentAlignment = Alignment.Center) {
        Image(ImageProvider(icon), null, GlanceModifier.size(22.dp), colorFilter = androidx.glance.ColorFilter.tint(WColors.text))
    }
}
