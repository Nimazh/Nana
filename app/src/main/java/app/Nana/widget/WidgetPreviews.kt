package app.Nana.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.SizeF

/**
 * Android 15+ generated previews: the widget picker shows both widgets with the song that's playing. The system
 * rate-limits the call, so it runs at most once per app version (static previewImage/previewLayout cover the rest).
 */
object WidgetPreviews {
    @Volatile private var done = false

    suspend fun publishOnce(context: Context, state: WidgetState) {
        if (Build.VERSION.SDK_INT < 35 || done) return
        val prefs = context.getSharedPreferences("nana_widget_preview", Context.MODE_PRIVATE)
        val version = app.Nana.BuildConfig.VERSION_CODE
        if (prefs.getInt("published_for_v2", -1) == version) { done = true; return }
        val size = listOf(SizeF(170f, 170f))
        val paused = state.copy(isPlaying = false)
        val record = WidgetRender.recordViews(context, 0, paused, WidgetStore.readSettings(context), RecordLayout.QUIET, 0f, 0, size)
        val dark = WidgetRender.darkViews(context, 0, paused, size)
        val mgr = AppWidgetManager.getInstance(context)
        val ok = runCatching {
            mgr.setWidgetPreview(ComponentName(context, NanaWidgetReceiver::class.java), AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, record) &&
                mgr.setWidgetPreview(ComponentName(context, NanaDarkWidgetReceiver::class.java), AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, dark)
        }.getOrDefault(false)
        if (ok) { prefs.edit().putInt("published_for_v2", version).apply(); done = true }
    }
}
