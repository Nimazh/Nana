package app.luma.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LyricLine(val timeMs: Long?, val text: String)

/** [synced] is true only for timestamped .lrc content; plain text is never presented as synced. */
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean)

object LrcParser {
    private val STAMP = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    private val OFFSET = Regex("^\\[offset:\\s*([+-]?\\d+)\\s*]$", RegexOption.IGNORE_CASE)
    private val TAG = Regex("^\\[[a-zA-Z#]+:.*]$")

    fun parse(text: String): Lyrics? {
        var offset = 0L
        val timed = mutableListOf<LyricLine>()
        val plain = mutableListOf<String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim().removePrefix("\uFEFF")
            if (line.isEmpty()) continue
            val off = OFFSET.find(line)
            if (off != null) { offset = off.groupValues[1].toLong(); continue }
            val times = mutableListOf<Long>()
            var rest = line
            while (true) {
                val m = STAMP.find(rest) ?: break
                if (m.range.first != 0) break
                times += toMs(m)
                rest = rest.substring(m.value.length)
            }
            if (times.isNotEmpty()) {
                val words = rest.trim()
                times.forEach { timed += LyricLine((it - offset).coerceAtLeast(0), words) }
            } else if (!TAG.matches(line)) {
                plain += line
            }
        }
        return when {
            timed.isNotEmpty() -> Lyrics(timed.sortedBy { it.timeMs }, synced = true)
            plain.isNotEmpty() -> Lyrics(plain.map { LyricLine(null, it) }, synced = false)
            else -> null
        }
    }

    private fun toMs(m: MatchResult): Long {
        val min = m.groupValues[1].toLong()
        val sec = m.groupValues[2].toLong()
        val frac = m.groupValues[3]
        val fracMs = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
        return min * 60_000 + sec * 1000 + fracMs
    }

    /** Index of the line being sung at [positionMs], or -1 before the first line. */
    fun currentIndex(lines: List<LyricLine>, positionMs: Long): Int =
        lines.indexOfLast { (it.timeMs ?: Long.MAX_VALUE) <= positionMs }
}

class LyricsLoader(private val context: Context) {
    suspend fun load(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        runCatching {
            val text = when {
                track.lyricsUri != null -> context.contentResolver.openInputStream(Uri.parse(track.lyricsUri))
                    ?.bufferedReader()?.use { it.readText().take(512_000) }
                track.lyricsAsset != null -> context.assets.open(track.lyricsAsset).bufferedReader().use { it.readText() }
                else -> null
            }
            text?.let { LrcParser.parse(it) }
        }.getOrNull()
    }
}
