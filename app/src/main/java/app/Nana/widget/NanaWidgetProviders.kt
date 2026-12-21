package app.Nana.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Shared plumbing: every callback renders off the main thread inside goAsync and always finishes it (success, failure
 * or timeout). Failures are recorded in widget diagnostics, never swallowed. Each update also tells a running playback
 * service that widgets changed, so a widget added during playback starts its progress refreshes at once.
 */
abstract class NanaWidgetProvider(private val kind: WidgetKind) : AppWidgetProvider() {
    protected fun async(context: Context, stage: String, block: suspend () -> Unit) {
        val pending = goAsync()
        val app = context.applicationContext
        scope.launch {
            try { withTimeout(9_000) { block() } }
            catch (t: Throwable) { runCatching { WidgetDiagnostics.error(app, kind, -1, stage, null, null, null, t, null) } }
            finally { runCatching { pending.finish() } }
        }
    }

    protected suspend fun render(context: Context, id: Int) =
        if (kind == WidgetKind.RECORD) WidgetRender.updateRecord(context, id) else WidgetRender.updateDark(context, id)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WidgetBus.hostsChanged()
        async(context, "onUpdate") { ids.forEach { render(context, it) } }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        WidgetBus.hostsChanged()
        async(context, "resize") { render(context, id) }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        RecordCover.forget(ids)
        WidgetBus.hostsChanged()
        async(context, "delete") { WidgetStore.forget(context, ids) }
    }

    /** 0.9.2 PendingIntents can still reach the providers until the launcher applies the new ones: route them safely. */
    protected fun legacy(context: Context, command: WidgetCommand, id: Int, track: String?) {
        async(context, "legacy ${command.name}") { WidgetCommandRunner.handle(context.applicationContext, command, id, track) }
    }

    /** Widget work can never crash Nana: anything that escapes is recorded, not rethrown. */
    companion object { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + WidgetCommandRunner.guard) }
}

/** "Nana — Spinning Record". Keeps the 0.7.0 class name so widgets already on the home screen survive the upgrade. */
class NanaWidgetReceiver : NanaWidgetProvider(WidgetKind.RECORD) {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WidgetIntents.ACTION_TOGGLE_COVER) {
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            if (id != AppWidgetManager.INVALID_APPWIDGET_ID) legacy(context, WidgetCommand.TOGGLE_COVER, id, null)
            return
        }
        super.onReceive(context, intent)
    }
}

/** "Nana — Dark Player". */
class NanaDarkWidgetReceiver : NanaWidgetProvider(WidgetKind.DARK) {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WidgetIntents.ACTION_TOGGLE_LIKE) {
            val track = intent.getStringExtra(WidgetIntents.EXTRA_TRACK) ?: return
            // The old intent was a blind toggle; apply it only to the current track, as the opposite of what it shows.
            async(context, "legacy like") {
                val s = WidgetStore.read(context)
                WidgetCommandRunner.handle(context.applicationContext, if (s?.liked == true) WidgetCommand.UNLIKE else WidgetCommand.LIKE, -1, track)
            }
            return
        }
        super.onReceive(context, intent)
    }
}
