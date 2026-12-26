package app.Nana.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One sung word of an enhanced .lrc line: [start]..[end] in the line's text. Only ever read from real word stamps. */
data class LyricWord(val timeMs: Long, val start: Int, val end: Int)

data class LyricLine(val timeMs: Long?, val text: String, val words: List<LyricWord> = emptyList())

/** [synced] is true only for timestamped .lrc content; plain text is never presented as synced. */
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean)

object LrcParser {
    private val STAMP = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    private val WORD = Regex("<(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?>")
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
                val (words, marks) = words(rest.trim(), offset)
                // A repeated line has one set of word stamps, which only fits its first time.
                times.forEach { timed += LyricLine((it - offset).coerceAtLeast(0), words, if (times.size == 1) marks else emptyList()) }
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

    /** Takes `<mm:ss.xx>` word stamps out of a line, remembering which part of the clean text each one starts. */
    private fun words(raw: String, offset: Long): Pair<String, List<LyricWord>> {
        if (!WORD.containsMatchIn(raw)) return raw to emptyList()
        val out = StringBuilder(); val at = mutableListOf<Pair<Long, Int>>(); var last = 0
        for (m in WORD.findAll(raw)) {
            out.append(raw, last, m.range.first); last = m.range.last + 1
            if (out.isEmpty()) while (last < raw.length && raw[last] == ' ') last++
            at += (toMs(m) - offset).coerceAtLeast(0) to out.length
        }
        out.append(raw, last, raw.length)
        val clean = out.toString().trimEnd()
        return clean to at.mapIndexed { i, (t, s) -> LyricWord(t, s.coerceAtMost(clean.length), (at.getOrNull(i + 1)?.second ?: clean.length).coerceAtMost(clean.length)) }.sortedBy { it.timeMs }
    }

    private fun toMs(m: MatchResult): Long {
        val min = m.groupValues[1].toLong()
        val sec = m.groupValues[2].toLong()
        val frac = m.groupValues[3]
        val fracMs = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
        return min * 60_000 + sec * 1000 + fracMs
    }

    /** Index of the line being sung at [positionMs], or -1 before the first line. */
    fun currentIndex(lines: List<LyricLine>, positionMs: Long): Int = LyricTimeline(lines).indexAt(positionMs)
}

/** The timestamps of synced lyrics, searched by halves. Lines with the same stamp (a translation, say) belong together. */
class LyricTimeline(lines: List<LyricLine>) {
    private val times = LongArray(lines.size) { lines[it].timeMs ?: Long.MAX_VALUE }
    val size get() = times.size
    /** How many stamps are at or before [ms]. */
    private fun passed(ms: Long): Int { var lo = 0; var hi = times.size; while (lo < hi) { val mid = (lo + hi) ushr 1; if (times[mid] <= ms) lo = mid + 1 else hi = mid }; return lo }
    /** Last line started at [ms], or -1. */
    fun indexAt(ms: Long) = passed(ms) - 1
    /** First stamp after [ms], or -1 when none is left. */
    fun nextAfter(ms: Long): Long { val i = passed(ms); return if (i < times.size && times[i] != Long.MAX_VALUE) times[i] else -1L }
    /** First line of the group that [i] belongs to. */
    fun groupStart(i: Int): Int { if (i !in times.indices) return i; var k = i; while (k > 0 && times[k - 1] == times[i]) k--; return k }
    fun timeOf(i: Int): Long = times[i]
    /** Time until the next group starts, for lines that follow each other faster than an animation takes. */
    fun gapAfter(i: Int): Long { val n = if (i < 0) times.firstOrNull() ?: -1L else nextAfter(times[i]); return if (n < 0) Long.MAX_VALUE else if (i < 0) n else n - times[i] }
}

class LyricsLoader(private val context: Context) {
    /** name (lower-case, without extension) → document uri, for the user's lyrics folder. Built lazily, off the main thread. */
    @Volatile private var index: Pair<String, Map<String, Uri>>? = null

    fun invalidate() { index = null }

    /** Tests show their own words for a song through this. */
    @androidx.annotation.VisibleForTesting internal var testText: ((Track) -> String?)? = null

    /**
     * Attached lyrics first, then bundled demo lyrics, then a same-named .lrc (or .txt): in the lyrics folder the user
     * granted, then next to the song via MediaStore where Android lets Nana see it (older versions, or files Nana can
     * read). Plain text stays plain; only timestamped .lrc is ever shown as synced.
     */
    suspend fun load(track: Track, folderUri: String? = null): Lyrics? = withContext(Dispatchers.IO) {
        runCatching {
            val text = testText?.invoke(track) ?: when {
                track.lyricsUri != null -> read(Uri.parse(track.lyricsUri))
                track.lyricsAsset != null -> context.assets.open(track.lyricsAsset).bufferedReader().use { it.readText() }
                else -> autoFind(track, folderUri)?.let(::read)
            }
            text?.let { LrcParser.parse(it) }
        }.getOrNull()
    }

    private fun read(u: Uri): String? = context.contentResolver.openInputStream(u)?.bufferedReader()?.use { it.readText().take(512_000) }

    private fun candidates(track: Track): List<String> = listOfNotNull(
        track.fileName?.substringBeforeLast('.'),
        "${track.artist} - ${track.title}",
        track.title,
    ).map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    fun autoFind(track: Track, folderUri: String?): Uri? {
        if (track.isDemo) return null
        val names = candidates(track)
        if (folderUri != null) {
            val idx = index?.takeIf { it.first == folderUri }?.second ?: buildIndex(Uri.parse(folderUri)).also { index = folderUri to it }
            names.firstNotNullOfOrNull { idx[it] }?.let { return it }
        }
        return mediaStoreSibling(track)
    }

    /** Walks the granted folder (three levels deep) for .lrc and .txt files. */
    private fun buildIndex(tree: Uri): Map<String, Uri> {
        val out = HashMap<String, Uri>()
        fun walk(docId: String, depth: Int) {
            val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            context.contentResolver.query(children, arrayOf(
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
            ), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0); val name = c.getString(1) ?: continue; val mime = c.getString(2)
                    if (mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) { if (depth < 3) walk(id, depth + 1); continue }
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext == "lrc" || (ext == "txt" && !out.containsKey(name.substringBeforeLast('.').lowercase())))
                        out[name.substringBeforeLast('.').lowercase()] = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id)
                }
            }
        }
        runCatching { walk(android.provider.DocumentsContract.getTreeDocumentId(tree), 0) }
        return out
    }

    private fun mediaStoreSibling(track: Track): Uri? {
        if (android.os.Build.VERSION.SDK_INT < 29 || track.folder.isEmpty()) return null
        val base = track.fileName?.substringBeforeLast('.') ?: return null
        val files = android.provider.MediaStore.Files.getContentUri(track.volume.ifEmpty { android.provider.MediaStore.VOLUME_EXTERNAL })
        return runCatching {
            context.contentResolver.query(
                files, arrayOf(android.provider.MediaStore.Files.FileColumns._ID),
                "${android.provider.MediaStore.Files.FileColumns.RELATIVE_PATH} = ? AND ${android.provider.MediaStore.Files.FileColumns.DISPLAY_NAME} = ?",
                arrayOf(track.folder, "$base.lrc"), null,
            )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(files, c.getLong(0)) else null }
        }.getOrNull()
    }
}
