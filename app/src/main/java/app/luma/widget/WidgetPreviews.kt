package app.luma.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews

/**
 * Android 15+ generated preview: the widget picker shows the real widget with the song that's playing. The system
 * rate-limits this call, so it is made at most once per app version (static previewImage/previewLayout cover the rest).
 */
object WidgetPreviews {
    @Volatile private var done = false

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    suspend fun publishOnce(context: Context, state: WidgetState) {
        if (Build.VERSION.SDK_INT < 35 || done) return
        val prefs = context.getSharedPreferences("nana_widget_preview", Context.MODE_PRIVATE)
        val version = app.luma.BuildConfig.VERSION_CODE
        if (prefs.getInt("published_for", -1) == version) { done = true; return }
        val art = RecordArt.load(context, state.artKey)
        val accent = NanaWidget.widgetAccent(context)
        val rv = GlanceRemoteViews().compose(context, DpSize(170.dp, 180.dp), null, Bundle()) {
            WidgetContent(state.copy(isPlaying = false), art, cover = false, accent = accent, appWidgetId = 0)
        }.remoteViews
        val ok = runCatching {
            AppWidgetManager.getInstance(context).setWidgetPreview(ComponentName(context, NanaWidgetReceiver::class.java),
                AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, rv)
        }.getOrDefault(false)
        if (ok) { prefs.edit().putInt("published_for", version).apply(); done = true }
    }
}
