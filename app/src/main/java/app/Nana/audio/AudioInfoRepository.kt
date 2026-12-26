package app.Nana.audio

import android.content.Context
import android.net.Uri
import app.Nana.data.Track
import app.Nana.data.TrackSource
import app.Nana.data.db.AudioInfoDao
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.FileNotFoundException
import java.nio.ByteBuffer

/**
 * What every file contains, remembered in the database. The song that plays or is looked at goes first; the rest of the
 * library is read quietly in the background, two files at a time, and only when a file is new or has changed.
 */
class AudioInfoRepository(private val context: Context, private val dao: AudioInfoDao, private val scope: CoroutineScope) {
    /** All known files. Collected only while something shows it; during a scan it is refreshed at most twice a second. */
    @OptIn(FlowPreview::class)
    val all: StateFlow<Map<String, AudioInfo>> = flow { emitAll(dao.observe()) }.conflate().map { l -> l.associate { it.trackId to AudioInfo.from(it) }.also { delay(if (scanning.value != null) 500 else 0) } }
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    private val _scanning = MutableStateFlow<Pair<Int, Int>?>(null)
    /** (done, total) while the library is being read. */
    val scanning: StateFlow<Pair<Int, Int>?> = _scanning
    private var job: Job? = null

    fun stamp(t: Track): String = when (t.source) { TrackSource.DEMO -> "demo"; TrackSource.DEVICE -> "$VERSION:${t.dateModified}:${t.uri}"; TrackSource.IMPORTED -> "$VERSION:${t.uri}" }

    /** From the cache when the file is unchanged, else straight from the file. Never throws, never blocks the caller's thread. */
    suspend fun load(t: Track): AudioInfo = withContext(Dispatchers.IO) {
        val old = dao.find(t.id)
        // A picked file has no modification date: its size tells whether it was replaced.
        if (old != null && old.stamp == stamp(t) && (t.source != TrackSource.IMPORTED || size(t.uri).let { it <= 0 || it == old.sizeBytes })) return@withContext AudioInfo.from(old)
        read(t).also { store(listOf(t to it)) }
    }

    fun scan(tracks: List<Track>) {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            delay(START_DELAY_MS)
            dao.dropOrphans()
            val have = dao.stamps().associate { it.trackId to it.stamp }; val todo = tracks.filter { have[it.id] != stamp(it) }
            if (todo.isEmpty()) return@launch
            try {
                _scanning.value = 0 to todo.size; val gate = Semaphore(2); var done = 0
                for (part in todo.chunked(40)) {
                    val rows = coroutineScope { part.map { t -> async { gate.withPermit { t to read(t) } } }.awaitAll() }
                    store(rows); done += part.size; _scanning.value = done to todo.size
                }
            } finally { _scanning.value = null }
        }
    }

    /** Files that can't be opened now (card removed, grant lost) are not remembered, so they are tried again next time. */
    private suspend fun store(rows: List<Pair<Track, AudioInfo>>) { val now = System.currentTimeMillis(); val ok = rows.filter { it.second.problem != AudioInfo.UNREADABLE }.map { (t, i) -> i.toEntity(t.id, stamp(t), now) }; if (ok.isNotEmpty()) runCatching { dao.put(ok) } }

    private fun size(uri: String): Long = runCatching { context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { it.length } }.getOrNull() ?: -1

    internal fun read(t: Track): AudioInfo = try {
        context.contentResolver.openAssetFileDescriptor(Uri.parse(t.uri), "r").use { fd ->
            if (fd == null) AudioInfo(problem = AudioInfo.UNREADABLE)
            else {
                val base = fd.startOffset; val declared = fd.length
                val stream = fd.createInputStream(); val ch = stream.channel
                val seekable = runCatching { ch.position(base); ch.size() > 0 }.getOrDefault(false)
                if (seekable) AudioProbe.inspect(object : AudioBytes {
                    override val size = if (declared >= 0) declared else ch.size() - base
                    override fun read(at: Long, into: ByteArray, off: Int, n: Int) = ch.read(ByteBuffer.wrap(into, off, n), base + at)
                }) else {
                    // A pipe (some cloud providers): the beginning is enough for most files.
                    val head = ByteArray(1 shl 20); var n = 0; while (n < head.size) { val k = stream.read(head, n, head.size - n); if (k <= 0) break; n += k }
                    AudioProbe.inspect(MemoryBytes(head.copyOf(n))).copy(sizeBytes = maxOf(declared, 0), bitrate = 0, bitrateMode = BitrateMode.UNKNOWN)
                }
            }
        }
    } catch (e: FileNotFoundException) { AudioInfo(problem = AudioInfo.UNREADABLE) }
    catch (e: java.io.IOException) { AudioInfo(problem = AudioInfo.UNREADABLE) }
    catch (e: SecurityException) { AudioInfo(problem = AudioInfo.UNREADABLE) }
    catch (e: RuntimeException) { AudioInfo(problem = AudioInfo.UNREADABLE) }

    private companion object { const val START_DELAY_MS = 4_000L; /** Raise when the probe learns something new: every file is read again. */ const val VERSION = 1 }
}

/** The library's quality filter. Empty sets mean "any". */
data class AudioFilter(val kinds: Set<Kind> = emptySet(), val codecs: Set<String> = emptySet(), val rates: Set<Int> = emptySet(), val bits: Set<Int> = emptySet(), val bitrate: BitrateBand? = null) {
    enum class Kind { LOSSLESS, HI_RES, UNCOMPRESSED, LOSSY, UNKNOWN }
    enum class BitrateBand(val from: Int, val to: Int) { LOW(1, 127_999), MIDDLE(128_000, 249_999), HIGH(250_000, 400_000), VERY_HIGH(400_001, Int.MAX_VALUE) }
    val active: Boolean get() = this != AudioFilter()
    fun matches(i: AudioInfo?): Boolean {
        if (!active) return true
        val a = i ?: AudioInfo()
        // "Lossless" includes Hi-Res; that is what people look for.
        val kind = kinds.isEmpty() || kinds.any { when (it) { Kind.LOSSLESS -> a.compression == Compression.LOSSLESS; Kind.HI_RES -> a.quality == AudioQuality.HI_RES; Kind.UNCOMPRESSED -> a.compression == Compression.PCM; Kind.LOSSY -> a.compression == Compression.LOSSY; Kind.UNKNOWN -> !a.known } }
        return kind && (codecs.isEmpty() || a.codec in codecs) && (rates.isEmpty() || a.sampleRate in rates) && (bits.isEmpty() || a.bitDepth in bits) && (bitrate == null || a.bitrate in bitrate.from..bitrate.to)
    }
}
