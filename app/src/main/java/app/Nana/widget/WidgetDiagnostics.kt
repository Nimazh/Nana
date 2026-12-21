package app.Nana.widget

import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local, bounded widget diagnostics (Settings › Widgets › Diagnostics). Records what a support case needs (widget type,
 * id, API level, size, render stage, layout, playback-state category, action, exception type and top frames, whether
 * the fallback worked) and never titles, paths, URIs, account data or tokens. Nothing is uploaded; the user shares it.
 */
object WidgetDiagnostics {
    private const val PREFS = "nana_widget_diag"
    private const val MAX_LINES = 200

    data class Snapshot(
        val installedRecord: Int, val installedDark: Int,
        val lastSuccessAt: Long, val lastSuccess: String?,
        val lastActionAt: Long, val lastAction: String?,
        val lastErrorAt: Long, val lastError: String?,
        val serviceAt: Long, val service: String?,
    )

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun file(c: Context) = File(File(c.applicationContext.filesDir, "diag").apply { mkdirs() }, "widgets.log")

    /** Removes anything that could identify files or people from exception messages. */
    fun sanitize(s: String?): String = (s ?: "")
        .replace(Regex("""(content|file|https?)://\S+"""), "<uri>")
        .replace(Regex("""(/[\w.\-+ ()%]+){2,}"""), "<path>")
        .replace(Regex("""[\w.+-]+@[\w-]+\.[\w.]+"""), "<email>")
        .take(300)

    fun success(c: Context, kind: WidgetKind, id: Int, layout: String, sideDp: Int, bitmapBytes: Long) {
        prefs(c).edit().putLong("ok_at", System.currentTimeMillis())
            .putString("ok", "${kind.name.lowercase()} #$id $layout ${sideDp}dp ${bitmapBytes / 1024} KB").apply()
    }

    fun action(c: Context, action: String, widgetId: Int, result: String) {
        val line = "${action.lowercase()} on #$widgetId → $result"
        prefs(c).edit().putLong("act_at", System.currentTimeMillis()).putString("act", line).apply()
        log(c, "action $line")
    }

    fun service(c: Context, status: String) {
        prefs(c).edit().putLong("svc_at", System.currentTimeMillis()).putString("svc", status).apply()
        log(c, "service $status")
    }

    fun error(c: Context, kind: WidgetKind?, id: Int, stage: String, layout: String?, state: String?, sizeDp: String?, t: Throwable, fallbackOk: Boolean?) {
        val frames = t.stackTrace.take(6).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        val line = "error ${kind?.name?.lowercase() ?: "action"} #$id api${Build.VERSION.SDK_INT} size=${sizeDp ?: "?"} stage=$stage layout=${layout ?: "-"} " +
            "state=${state ?: "-"} ${t.javaClass.simpleName}: ${sanitize(t.message)} [$frames] fallback=${fallbackOk ?: "n/a"}"
        prefs(c).edit().putLong("err_at", System.currentTimeMillis()).putString("err", line).apply()
        log(c, line)
        runCatching { app.Nana.diag.NanaLog.d("Widget", line) }
    }

    fun note(c: Context, text: String) = log(c, text)

    @Synchronized private fun log(c: Context, line: String) {
        runCatching {
            val f = file(c)
            val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            f.appendText("$stamp $line\n")
            val lines = f.readLines()
            if (lines.size > MAX_LINES) f.writeText(lines.takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
        }
    }

    fun snapshot(c: Context): Snapshot {
        val p = prefs(c)
        return Snapshot(
            WidgetRender.ids(c, WidgetKind.RECORD).size, WidgetRender.ids(c, WidgetKind.DARK).size,
            p.getLong("ok_at", 0), p.getString("ok", null), p.getLong("act_at", 0), p.getString("act", null),
            p.getLong("err_at", 0), p.getString("err", null), p.getLong("svc_at", 0), p.getString("svc", null),
        )
    }

    /** Plain-text report for the user to share (device model, API, launcher package, counts, last events, log tail). */
    fun report(c: Context): String {
        val s = snapshot(c)
        val launcher = runCatching {
            c.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        }.getOrNull()
        val version = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull()
        fun t(ms: Long) = if (ms == 0L) "never" else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
        return buildString {
            appendLine("Nana widget diagnostics")
            appendLine("App ${c.packageName} $version · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Launcher: ${launcher ?: "unknown"}")
            appendLine("Widgets placed: Spinning Record ${s.installedRecord}, Dark Player ${s.installedDark}")
            appendLine("Last update: ${t(s.lastSuccessAt)} ${s.lastSuccess.orEmpty()}")
            appendLine("Last action: ${t(s.lastActionAt)} ${s.lastAction.orEmpty()}")
            appendLine("Playback service: ${t(s.serviceAt)} ${s.service.orEmpty()}")
            appendLine("Last error: ${t(s.lastErrorAt)} ${s.lastError.orEmpty()}")
            appendLine(); appendLine("Log (newest last):")
            append(runCatching { file(c).readText() }.getOrDefault(""))
        }
    }

    fun clear(c: Context) { prefs(c).edit().clear().apply(); runCatching { file(c).delete() } }
}
