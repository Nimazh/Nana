package app.Nana.data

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
    /** name (lower-case, without extension) → document uri, for the user's lyrics folder. Built lazily, off the main thread. */
    @Volatile private var index: Pair<String, Map<String, Uri>>? = null

    fun invalidate() { index = null }

    /**
     * Attached lyrics first, then bundled demo lyrics, then a same-named .lrc (or .txt): in the lyrics folder the user
     * granted, then next to the song via MediaStore where Android lets Nana see it (older versions, or files Nana can
     * read). Plain text stays plain; only timestamped .lrc is ever shown as synced.
     */
    suspend fun load(track: Track, folderUri: String? = null): Lyrics? = withContext(Dispatchers.IO) {
        runCatching {
            val text = when {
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
