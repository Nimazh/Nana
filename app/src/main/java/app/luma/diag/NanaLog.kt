package app.luma.diag

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * On-device diagnostics. Crash capture is on by default (it only writes when the app crashes); the debug log is off
 * by default. Nothing leaves the phone unless the user taps Share log in Settings > Diagnostics.
 */
object NanaLog {
    @Volatile var crashEnabled = true
    @Volatile var debugEnabled = false
    private var dir: File? = null
    private const val MAX_DEBUG = 256 * 1024L
    private val stamp get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date())

    fun init(context: Context) {
        dir = File(context.filesDir, "logs").apply { mkdirs() }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (crashEnabled) runCatching { writeCrash(t, e, context) }
            previous?.uncaughtException(t, e)
        }
    }

    private fun writeCrash(t: Thread, e: Throwable, context: Context) {
        val d = dir ?: return
        val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        File(d, "crash-${System.currentTimeMillis()}.txt").writeText(
            "Nana ${info?.versionName} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                "$stamp thread=${t.name}\n$sw",
        )
        d.listFiles { f -> f.name.startsWith("crash-") }?.sortedByDescending { it.name }?.drop(5)?.forEach { it.delete() }
    }

    fun d(tag: String, msg: String) {
        if (!debugEnabled) return
        val d = dir ?: return
        runCatching {
            val f = File(d, "debug.txt")
            if (f.length() > MAX_DEBUG) { val keep = f.readText().takeLast((MAX_DEBUG / 2).toInt()); f.writeText(keep) }
            f.appendText("$stamp [$tag] $msg\n")
        }
    }

    fun crashFiles(): List<File> = dir?.listFiles { f -> f.name.startsWith("crash-") }?.sortedByDescending { it.name } ?: emptyList()
    fun debugFile(): File? = dir?.let { File(it, "debug.txt") }?.takeIf { it.exists() }
    fun sizeBytes(): Long = (crashFiles() + listOfNotNull(debugFile())).sumOf { it.length() }

    /** One text file with every crash report and the debug log, for sharing. */
    fun bundle(context: Context): File {
        val out = File(context.cacheDir, "shared/nana-log.txt").apply { parentFile?.mkdirs() }
        out.writeText(buildString {
            append("Nana diagnostics · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n\n")
            crashFiles().forEach { append("==== ${it.name}\n").append(it.readText()).append("\n") }
            debugFile()?.let { append("==== debug.txt\n").append(it.readText()) }
            if (crashFiles().isEmpty() && debugFile() == null) append("No crashes recorded; debug log is empty.\n")
        })
        return out
    }

    fun clear() { crashFiles().forEach { it.delete() }; debugFile()?.delete() }
}
