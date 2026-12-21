package app.Nana.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Shared plumbing: every callback renders off the main thread inside goAsync (≤ 10 s). */
abstract class NanaWidgetProvider(private val kind: WidgetKind) : AppWidgetProvider() {
    protected fun async(block: suspend () -> Unit) {
        val pending = goAsync()
        scope.launch { try { runCatching { block() } } finally { pending.finish() } }
    }

    protected suspend fun render(context: Context, id: Int) =
        if (kind == WidgetKind.RECORD) WidgetRender.updateRecord(context, id) else WidgetRender.updateDark(context, id)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = async { ids.forEach { render(context, it) } }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) = async { render(context, id) }

    override fun onDeleted(context: Context, ids: IntArray) = async { WidgetStore.forget(context, ids) }

    companion object { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default) }
}

/** "Nana — Spinning Record". Keeps the 0.7.0 class name so widgets already on the home screen survive the upgrade. */
class NanaWidgetReceiver : NanaWidgetProvider(WidgetKind.RECORD) {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WidgetIntents.ACTION_TOGGLE_COVER) {
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            if (id != AppWidgetManager.INVALID_APPWIDGET_ID) async { toggle(context, id) }
            return
        }
        super.onReceive(context, intent)
    }

    /**
     * Record → cover or back: first the transition layout (the launcher runs its one-shot animations on inflation), then,
     * once settled, the plain layout, so later updates never replay the transition.
     */
    private suspend fun toggle(context: Context, id: Int) {
        if (WidgetStore.read(context) == null) { context.startActivity(WidgetIntents.openApp(context)); return }
        val cover = WidgetStore.toggleCover(context, id)
        WidgetRender.updateRecord(context, id, if (cover) RecordLayout.TO_COVER else RecordLayout.TO_RECORD)
        delay(if (cover) WidgetRender.TO_COVER_SETTLE_MS else WidgetRender.TO_RECORD_SETTLE_MS)
        if (WidgetStore.isCover(context, id) == cover) WidgetRender.updateRecord(context, id)
    }
}

/** "Nana — Dark Player". */
class NanaDarkWidgetReceiver : NanaWidgetProvider(WidgetKind.DARK) {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WidgetIntents.ACTION_TOGGLE_LIKE) {
            val track = intent.getStringExtra(WidgetIntents.EXTRA_TRACK) ?: return
            async {
                val repo = (context.applicationContext as app.Nana.NanaApplication).container.repository
                val liked = repo.toggleLike(track)           // Nana's favorites database; the app and notification follow it
                WidgetStore.setLiked(context, track, liked)
                WidgetRender.updateAll(context)
            }
            return
        }
        super.onReceive(context, intent)
    }
}
