package app.Nana.audio

import java.io.IOException

/** Random access to a file. [read] returns the number of bytes delivered, 0 at the end. */
interface AudioBytes { val size: Long; fun read(at: Long, into: ByteArray, off: Int, n: Int): Int }
class MemoryBytes(private val b: ByteArray) : AudioBytes {
    override val size: Long get() = b.size.toLong()
    override fun read(at: Long, into: ByteArray, off: Int, n: Int): Int { if (at >= b.size) return 0; val k = minOf(n.toLong(), b.size - at).toInt(); b.copyInto(into, off, at.toInt(), at.toInt() + k); return k }
}

/**
 * Finds out what an audio file really is from its own headers: container, codec, sample rate, bit depth, channels and
 * bitrate. Names, extensions and MIME types are not looked at. Reads a few kilobytes; never decodes.
 */
object AudioProbe {
    fun inspect(b: AudioBytes): AudioInfo = try { val i = Reader(b).run(); i.copy(sizeBytes = b.size, sampleRate = i.sampleRate.takeIf { it in 1..12_000_000 } ?: 0, channels = i.channels.takeIf { it in 1..64 } ?: 0) }
        catch (e: IOException) { AudioInfo(problem = AudioInfo.UNREADABLE, sizeBytes = b.size) }
        catch (e: RuntimeException) { AudioInfo(problem = AudioInfo.DAMAGED, sizeBytes = b.size) }

    private class Short_ : RuntimeException()

    private class Reader(val b: AudioBytes) {
        val size = b.size
        private var buf = ByteArray(0); private var at0 = -1L
        /** Bytes [at, at+n): exactly n, or [Short_]. Small reads come from a 16 KB window. */
        fun bytes(at: Long, n: Int): ByteArray { if (at < 0 || n < 0 || at + n > size) throw Short_()
            if (n > 16_384) return fill(at, n)
            if (at0 < 0 || at < at0 || at + n > at0 + buf.size) { buf = fill(at, minOf(16_384L, size - at).toInt()); at0 = at }
            val o = (at - at0).toInt(); return buf.copyOfRange(o, o + n) }
        private fun fill(at: Long, n: Int): ByteArray { val r = ByteArray(n); var k = 0; while (k < n) { val c = b.read(at + k, r, k, n - k); if (c <= 0) throw Short_(); k += c }; return r }
        fun u8(at: Long) = bytes(at, 1)[0].toInt() and 255
        fun be16(at: Long) = bytes(at, 2).let { be(it, 0, 2).toInt() }
        fun be32(at: Long) = be(bytes(at, 4), 0, 4)
        fun be64(at: Long) = be(bytes(at, 8), 0, 8)
        fun le16(at: Long) = le(bytes(at, 2), 0, 2).toInt()
        fun le32(at: Long) = le(bytes(at, 4), 0, 4)
        fun le64(at: Long) = le(bytes(at, 8), 0, 8)
        fun tag(at: Long, n: Int = 4) = if (at + n > size) "" else String(bytes(at, n), Charsets.ISO_8859_1)
        fun be(a: ByteArray, o: Int, n: Int): Long { var v = 0L; for (i in 0 until n) v = v shl 8 or (a[o + i].toLong() and 255); return v }
        fun le(a: ByteArray, o: Int, n: Int): Long { var v = 0L; for (i in n - 1 downTo 0) v = v shl 8 or (a[o + i].toLong() and 255); return v }
        fun average(audioBytes: Long, ms: Long) = if (ms > 0 && audioBytes > 0) (audioBytes * 8000 / ms).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0

        fun run(): AudioInfo {
            if (size < 12) return AudioInfo(problem = if (size == 0L) AudioInfo.DAMAGED else AudioInfo.UNRECOGNIZED)
            var p = 0L
            // ID3v2 may stand before MP3, AAC and even FLAC; sometimes there are two.
            while (tag(p, 3) == "ID3") { val h = bytes(p + 6, 4); p += 10 + ((h[0].toLong() and 127 shl 21) or (h[1].toLong() and 127 shl 14) or (h[2].toLong() and 127 shl 7) or (h[3].toLong() and 127)) + if (u8(p + 5) and 0x10 != 0) 10 else 0 }
            val t = tag(p)
            return when {
                t == "fLaC" -> flac(p, "FLAC", size - p)
                t == "OggS" -> ogg(p)
                t == "RIFF" || t == "RF64" || t == "BW64" -> wav(p)
                t == "FORM" -> aiff(p)
                t == "wvpk" -> wavpack(p)
                t == "MAC " -> ape(p)
                t == "DSD " -> dsf(p)
                t == "FRM8" -> dff(p)
                t == "tBaK" -> AudioInfo("TAK", container = "TAK", compression = Compression.LOSSLESS)
                t == "TTA1" -> AudioInfo("TTA", container = "TTA", compression = Compression.LOSSLESS, channels = le16(p + 6), bitDepth = le16(p + 8), sampleRate = le32(p + 10).toInt(), durationMs = le32(p + 14) * 1000 / le32(p + 10).coerceAtLeast(1)).let { it.copy(bitrate = average(size - p, it.durationMs), bitrateMode = BitrateMode.AVERAGE) }
                t.startsWith("MP+") || t == "MPCK" -> AudioInfo("Musepack", container = "Musepack", compression = Compression.LOSSY)
                t == "#!AM" -> AudioInfo(if (tag(p, 9) == "#!AMR-WB\n") "AMR-WB" else "AMR-NB", container = "AMR", compression = Compression.LOSSY, sampleRate = if (tag(p, 9) == "#!AMR-WB\n") 16_000 else 8_000, channels = 1)
                tag(p + 4) in BOXES -> mp4(p)
                be32(p) == 0x3026B275L -> asf()
                be32(p) == 0x1A45DFA3L -> matroska(p)
                be16(p) == 0x0B77 -> AudioInfo("AC-3", container = "AC-3", compression = Compression.LOSSY)
                else -> adts(p) ?: mpeg(p) ?: AudioInfo(problem = AudioInfo.UNRECOGNIZED)
            }
        }

        // ---- FLAC ----
        fun streamInfo(a: ByteArray, o: Int, codecBytes: Long, container: String): AudioInfo {
            val packed = be(a, o + 10, 8); val rate = (packed ushr 44).toInt(); val ch = (packed ushr 41 and 7).toInt() + 1; val bits = (packed ushr 36 and 31).toInt() + 1; val samples = packed and 0xFFFFFFFFFL
            if (rate == 0 || bits < 4) return AudioInfo("FLAC", container = container, compression = Compression.LOSSLESS, problem = AudioInfo.DAMAGED)
            val ms = samples * 1000 / rate
            return AudioInfo("FLAC", "", container, Compression.LOSSLESS, rate, bits, average(codecBytes, ms), if (ms > 0) BitrateMode.AVERAGE else BitrateMode.UNKNOWN, ch, durationMs = ms)
        }
        fun flac(p: Long, container: String, len: Long): AudioInfo {
            if (u8(p + 4) and 127 != 0) return AudioInfo("FLAC", container = container, compression = Compression.LOSSLESS, problem = AudioInfo.DAMAGED)
            // Average over the audio frames only: a big cover must not raise the bitrate.
            var q = p + 4; var audio = len
            runCatching { while (true) { val h = be32(q); q += 4 + (h and 0xFFFFFF); if (h ushr 31 == 1L) { audio = size - q; break } } }
            return streamInfo(bytes(p + 8, 34), 0, audio, container)
        }

        // ---- Ogg ----
        fun ogg(p: Long): AudioInfo {
            val segs = u8(p + 26); val d = p + 27 + segs; val head = bytes(d, minOf(64L, size - d).toInt())
            fun starts(s: String, o: Int = 0) = head.size >= o + s.length && s.indices.all { head[o + it].toInt() and 255 == s[it].code }
            val base = when {
                starts("OpusHead") -> AudioInfo("Opus", "", "Ogg", Compression.LOSSY, 48_000, channels = head[9].toInt() and 255)
                starts("\u0001vorbis") -> AudioInfo("Vorbis", "", "Ogg", Compression.LOSSY, le(head, 12, 4).toInt(), channels = head[11].toInt() and 255)
                starts("\u007FFLAC") -> streamInfo(head, 17, size - p, "Ogg")
                starts("Speex   ") -> AudioInfo("Speex", "", "Ogg", Compression.LOSSY, le(head, 36, 4).toInt(), channels = le(head, 48, 4).toInt())
                else -> return AudioInfo(container = "Ogg", problem = AudioInfo.UNRECOGNIZED)
            }
            if (base.sampleRate <= 0) return base.copy(problem = AudioInfo.DAMAGED)
            // The last page of this stream says how many samples there are.
            val serial = le32(p + 14); val skip = if (base.codec == "Opus") le(head, 10, 2) else 0L; var end = 0L
            val from = maxOf(p, size - 65_536 - 300); val tail = bytes(from, (size - from).toInt())
            for (i in tail.size - 27 downTo 0) if (tail[i] == 'O'.code.toByte() && tail[i + 1] == 'g'.code.toByte() && tail[i + 2] == 'g'.code.toByte() && tail[i + 3] == 'S'.code.toByte() && le(tail, i + 14, 4) == serial) { end = le(tail, i + 6, 8); break }
            val ms = if (end > skip) (end - skip) * 1000 / base.sampleRate else base.durationMs
            return base.copy(durationMs = ms, bitrate = average(size - p, ms), bitrateMode = if (ms > 0) BitrateMode.AVERAGE else BitrateMode.UNKNOWN)
        }

        // ---- WAV ----
        fun wav(p: Long): AudioInfo {
            if (tag(p + 8) != "WAVE") return AudioInfo(problem = AudioInfo.UNRECOGNIZED)
            var q = p + 12; var i: AudioInfo? = null; var byteRate = 0L; var big = 0L; var data = -1L; var samples = 0L
            while (q + 8 <= size) {
                val id = tag(q); val len = le32(q + 4)
                if (id == "ds64") big = le64(q + 16)
                if (id == "fact" && len >= 4) samples = le32(q + 8)
                if (id == "fmt ") {
                    var f = le16(q + 8); val ch = le16(q + 10); val rate = le32(q + 12).toInt(); byteRate = le32(q + 16); var bits = le16(q + 22)
                    if (f == 0xFFFE && len >= 40) { val valid = le16(q + 26); f = le16(q + 32); if (valid in 1..bits) bits = valid }
                    i = when (f) {
                        1 -> AudioInfo("PCM", "", "WAV", Compression.PCM, rate, bits, channels = ch)
                        3 -> AudioInfo("PCM", "", "WAV", Compression.PCM, rate, bits, channels = ch, float = true)
                        0x55 -> AudioInfo("MP3", "", "WAV", Compression.LOSSY, rate, channels = ch)
                        2, 0x11 -> AudioInfo("ADPCM", if (f == 2) "Microsoft" else "IMA", "WAV", Compression.LOSSY, rate, channels = ch)
                        6 -> AudioInfo("G.711", "A-law", "WAV", Compression.LOSSY, rate, channels = ch); 7 -> AudioInfo("G.711", "µ-law", "WAV", Compression.LOSSY, rate, channels = ch)
                        else -> AudioInfo(container = "WAV", sampleRate = rate, channels = ch, problem = AudioInfo.UNRECOGNIZED)
                    }
                }
                if (id == "data") { data = if (len == 0xFFFFFFFFL) big else minOf(len, size - q - 8); break }
                q += 8 + len + (len and 1)
            }
            val r = i ?: return AudioInfo(container = "WAV", problem = AudioInfo.DAMAGED)
            // Compressed WAV: the byte rate in the header is often wrong; the sample count isn't.
            if (r.compression != Compression.PCM && samples > 0 && data > 0 && r.sampleRate > 0) { val ms = samples * 1000 / r.sampleRate; return r.copy(bitrate = average(data, ms), bitrateMode = BitrateMode.AVERAGE, durationMs = ms) }
            val rate = if (r.compression == Compression.PCM) r.sampleRate.toLong() * r.channels * (byteRate / (r.sampleRate.toLong() * r.channels).coerceAtLeast(1)) * 8 else byteRate * 8
            return r.copy(bitrate = rate.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), bitrateMode = BitrateMode.CONSTANT, durationMs = if (data > 0 && byteRate > 0) data * 1000 / byteRate else 0)
        }

        // ---- AIFF ----
        fun aiff(p: Long): AudioInfo {
            val kind = tag(p + 8); if (kind != "AIFF" && kind != "AIFC") return AudioInfo(problem = AudioInfo.UNRECOGNIZED)
            var q = p + 12
            while (q + 8 <= size) {
                val len = be32(q + 4)
                if (tag(q) == "COMM") {
                    val ch = be16(q + 8); val frames = be32(q + 10); val bits = be16(q + 14); val rate = extended(bytes(q + 16, 10)); val comp = if (kind == "AIFC" && len >= 22) tag(q + 26) else "NONE"
                    val ms = if (rate > 0) frames * 1000 / rate else 0
                    val pcm = comp in setOf("NONE", "twos", "sowt", "in24", "in32", "raw "); val float = comp.lowercase() in setOf("fl32", "fl64")
                    val base = if (pcm || float) AudioInfo("PCM", "", kind, Compression.PCM, rate, bits, rate * ch * ((bits + 7) / 8) * 8, BitrateMode.CONSTANT, ch, float = float) else AudioInfo(if (comp.lowercase() in setOf("alaw", "ulaw")) "G.711" else comp.trim(), "", kind, Compression.LOSSY, rate, channels = ch)
                    return base.copy(durationMs = ms)
                }
                q += 8 + len + (len and 1)
            }
            return AudioInfo(container = kind, problem = AudioInfo.DAMAGED)
        }

        // ---- lossless files Nana can name but not play ----
        fun wavpack(p: Long): AudioInfo {
            val flags = le32(p + 24); val rates = intArrayOf(6000, 8000, 9600, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000, 64000, 88200, 96000, 192000); val rate = rates.getOrElse((flags ushr 23 and 15).toInt()) { 0 }
            val bits = ((flags and 3) + 1).toInt() * 8 - (flags ushr 13 and 31).toInt(); val total = le32(p + 12); val hybrid = flags and 8 != 0L; val ms = if (rate > 0 && total != 0xFFFFFFFFL) total * 1000 / rate else 0
            return AudioInfo("WavPack", if (hybrid) "Hybrid (lossy)" else "", "WavPack", if (hybrid) Compression.LOSSY else Compression.LOSSLESS, rate, if (hybrid) 0 else bits, average(size - p, ms), if (ms > 0) BitrateMode.AVERAGE else BitrateMode.UNKNOWN, if (flags and 4 != 0L) 1 else 2, durationMs = ms, float = flags and 0x80 != 0L)
        }
        fun ape(p: Long): AudioInfo {
            val v = le16(p + 4); if (v < 3980) return AudioInfo("APE", container = "APE", compression = Compression.LOSSLESS)
            val h = p + le32(p + 8); val blocks = le32(h + 4); val last = le32(h + 8); val frames = le32(h + 12); val rate = le32(h + 20).toInt(); val samples = if (frames > 0) (frames - 1) * blocks + last else 0; val ms = if (rate > 0) samples * 1000 / rate else 0
            return AudioInfo("APE", "", "APE", Compression.LOSSLESS, rate, le16(h + 16), average(size - p, ms), if (ms > 0) BitrateMode.AVERAGE else BitrateMode.UNKNOWN, le16(h + 18), durationMs = ms)
        }
        fun dsf(p: Long): AudioInfo { val f = p + 28; if (tag(f) != "fmt ") return AudioInfo("DSD", container = "DSF", compression = Compression.PCM, problem = AudioInfo.DAMAGED)
            val ch = le32(f + 24).toInt(); val rate = le32(f + 28).toInt(); return AudioInfo("DSD", if (rate > 0) "DSD" + Math.round(rate / 44_100.0) else "", "DSF", Compression.PCM, rate, 1, rate * ch, BitrateMode.CONSTANT, ch, durationMs = if (rate > 0) le64(f + 36) * 1000 / rate else 0) }
        fun dff(p: Long): AudioInfo {
            var q = p + 16
            while (q + 12 <= size) { val len = be64(q + 4)
                if (tag(q) == "PROP") { var s = q + 16; val end = q + 12 + len; var rate = 0; var ch = 0; var dst = false
                    while (s + 12 <= end) { when (tag(s)) { "FS  " -> rate = be32(s + 12).toInt(); "CHNL" -> ch = be16(s + 12); "CMPR" -> dst = tag(s + 12) == "DST " }; val l = be64(s + 4); s += 12 + l + (l and 1) }
                    return if (dst) AudioInfo("DST", "", "DFF", Compression.LOSSLESS, rate, 1, channels = ch) else AudioInfo("DSD", if (rate > 0) "DSD" + Math.round(rate / 44_100.0) else "", "DFF", Compression.PCM, rate, 1, rate * ch, BitrateMode.CONSTANT, ch) }
                q += 12 + len + (len and 1) }
            return AudioInfo("DSD", container = "DFF", compression = Compression.PCM)
        }
        fun asf(): AudioInfo {
            // ASF stream properties for audio: the WAVEFORMATEX follows a fixed GUID.
            val h = bytes(0, minOf(size, 16_384L).toInt()); val guid = byteArrayOf(0x40, 0x9E.toByte(), 0x69, 0xF8.toByte(), 0x4D, 0x5B, 0xCF.toByte(), 0x11, 0xA8.toByte(), 0xFD.toByte(), 0x00, 0x80.toByte(), 0x5F, 0x5C, 0x44, 0x2B)
            for (i in 0..h.size - 90) if (h[i] == guid[0] && guid.indices.all { h[i + it] == guid[it] }) { val o = i + 54; val f = le(h, o, 2).toInt(); val ch = le(h, o + 2, 2).toInt(); val rate = le(h, o + 4, 4).toInt(); val br = (le(h, o + 8, 4) * 8).toInt(); val bits = le(h, o + 14, 2).toInt()
                return when (f) { 0x163 -> AudioInfo("WMA Lossless", "", "ASF", Compression.LOSSLESS, rate, bits, br, BitrateMode.AVERAGE, ch); 0x162 -> AudioInfo("WMA Pro", "", "ASF", Compression.LOSSY, rate, 0, br, BitrateMode.AVERAGE, ch); else -> AudioInfo("WMA", "", "ASF", Compression.LOSSY, rate, 0, br, BitrateMode.AVERAGE, ch) } }
            return AudioInfo(container = "ASF", problem = AudioInfo.UNRECOGNIZED)
        }

        // ---- Matroska / WebM: only what is needed to name the first audio track ----
        fun matroska(p: Long): AudioInfo {
            fun id(at: Long): Pair<Long, Int> { val f = u8(at); val n = Integer.numberOfLeadingZeros(f) - 23; if (n !in 1..4) throw Short_(); return be(bytes(at, n), 0, n) to n }
            fun len(at: Long): Pair<Long, Int> { val f = u8(at); val n = Integer.numberOfLeadingZeros(f) - 23; if (n !in 1..8) throw Short_(); val v = be(bytes(at, n), 0, n) and (1L shl 7 * n) - 1; return (if (v == (1L shl 7 * n) - 1) Long.MAX_VALUE else v) to n }
            var codec = ""; var rate = 0.0; var ch = 0; var bits = 0; var type = 0L; var found: AudioInfo? = null; var budget = 4_000
            fun num(at: Long, n: Int): Double = if (n == 4) java.lang.Float.intBitsToFloat(be32(at).toInt()).toDouble() else if (n == 8) java.lang.Double.longBitsToDouble(be64(at)) else 0.0
            fun walk(from: Long, to: Long) { var q = from
                while (q < to && found == null && budget-- > 0) { val (i, a) = id(q); val (l, c) = len(q + a); val d = q + a + c; val e = if (l == Long.MAX_VALUE) to else minOf(to, d + l)
                    when (i) {
                        0x18538067L, 0x1654AE6BL, 0xE1L -> walk(d, e)
                        0xAEL -> { codec = ""; rate = 8000.0; ch = 1; bits = 0; type = 0; walk(d, e); if (type == 2L) found = matroskaTrack(codec, rate.toInt(), ch, bits) }
                        0x83L -> type = be(bytes(d, l.toInt()), 0, l.toInt()); 0x86L -> codec = tag(d, l.toInt()).trimEnd('\u0000'); 0xB5L -> rate = num(d, l.toInt()); 0x9FL -> ch = be(bytes(d, l.toInt()), 0, l.toInt()).toInt(); 0x6264L -> bits = be(bytes(d, l.toInt()), 0, l.toInt()).toInt()
                        0x1F43B675L -> return
                    }
                    q = e }
            }
            runCatching { walk(p, size) }
            return found ?: AudioInfo(container = "Matroska", problem = AudioInfo.UNRECOGNIZED)
        }
        private fun matroskaTrack(c: String, rate: Int, ch: Int, bits: Int): AudioInfo { fun lossy(n: String, r: Int = rate) = AudioInfo(n, "", "Matroska", Compression.LOSSY, r, channels = ch)
            return when { c == "A_OPUS" -> lossy("Opus", 48_000); c == "A_VORBIS" -> lossy("Vorbis"); c.startsWith("A_AAC") -> lossy("AAC"); c == "A_MPEG/L3" -> lossy("MP3"); c == "A_AC3" -> lossy("AC-3"); c == "A_EAC3" -> lossy("E-AC-3")
                c == "A_FLAC" -> AudioInfo("FLAC", "", "Matroska", Compression.LOSSLESS, rate, bits, channels = ch); c == "A_ALAC" -> AudioInfo("ALAC", "", "Matroska", Compression.LOSSLESS, rate, bits, channels = ch); c.startsWith("A_PCM") -> AudioInfo("PCM", "", "Matroska", Compression.PCM, rate, bits, channels = ch, float = c.endsWith("FLOAT/IEEE")); else -> AudioInfo(container = "Matroska", problem = AudioInfo.UNRECOGNIZED) } }

        // ---- MP4 / M4A: a container. What counts is the sample entry of the sound track. ----
        private fun children(from: Long, to: Long, f: (String, Long, Long) -> Boolean) { var q = from; while (q + 8 <= to) { var len = be32(q); var h = 8L; if (len == 1L) { len = be64(q + 8); h = 16 } else if (len == 0L) len = to - q; if (len < h) return; if (!f(tag(q + 4), q + h, minOf(q + len, to))) return; q += len } }
        private fun child(from: Long, to: Long, vararg path: String): Pair<Long, Long>? { var a = from; var b = to; for (n in path) { var hit: Pair<Long, Long>? = null; children(a, b) { t, x, y -> if (t == n) { hit = x to y; false } else true }; val h = hit ?: return null; a = h.first; b = h.second }; return a to b }
        fun mp4(p: Long): AudioInfo {
            val moov = child(p, size, "moov") ?: return AudioInfo(container = "MP4", problem = AudioInfo.DAMAGED); var out: AudioInfo? = null
            children(moov.first, moov.second) { t, a, b ->
                if (t == "trak") { val hdlr = child(a, b, "mdia", "hdlr"); if (hdlr != null && tag(hdlr.first + 8) == "soun") out = sound(a, b) }
                out == null
            }
            return out ?: AudioInfo(container = "MP4", problem = AudioInfo.UNRECOGNIZED)
        }
        private fun sound(a: Long, b: Long): AudioInfo {
            val mdhd = child(a, b, "mdia", "mdhd"); var ms = 0L
            if (mdhd != null) { val v1 = u8(mdhd.first) == 1; val scale = be32(mdhd.first + if (v1) 20 else 12); val dur = if (v1) be64(mdhd.first + 24) else be32(mdhd.first + 16); if (scale > 0 && dur != 0xFFFFFFFFL) ms = dur * 1000 / scale }
            val stbl = child(a, b, "mdia", "minf", "stbl") ?: return AudioInfo(container = "MP4", problem = AudioInfo.DAMAGED)
            var bytes = 0L
            child(stbl.first, stbl.second, "stsz")?.let { (x, y) -> val same = be32(x + 4); val n = be32(x + 8); if (same > 0) bytes = same * n else { var q = x + 12; val end = minOf(y, q + n * 4); while (q < end) { val k = minOf(16_384L, end - q).toInt() / 4 * 4; if (k == 0) break; val c = bytes(q, k); for (i in 0 until k step 4) bytes += be(c, i, 4); q += k } } }
            val stsd = child(stbl.first, stbl.second, "stsd") ?: return AudioInfo(container = "MP4", problem = AudioInfo.DAMAGED)
            var r = AudioInfo(container = "MP4", problem = AudioInfo.UNRECOGNIZED)
            children(stsd.first + 8, stsd.second) { t, x, y -> r = entry(t, x, y); false }
            val br = average(bytes, ms)
            return r.copy(durationMs = ms, bitrate = if (br > 0) br else r.bitrate, bitrateMode = if (br > 0) BitrateMode.AVERAGE else r.bitrateMode)
        }
        private fun entry(t: String, x: Long, y: Long): AudioInfo {
            val version = be16(x + 8); val ch = be16(x + 16); val bits = be16(x + 18); val rate = (be32(x + 24) ushr 16).toInt(); val kids = x + 28 + if (version == 1) 16 else if (version == 2) 36 else 0
            fun box(n: String) = child(kids, y, n) ?: child(kids, y, "wave", n)
            return when (t) {
                "mp4a" -> { val e = box("esds"); if (e == null) AudioInfo("AAC", "", "MP4", Compression.LOSSY, rate, channels = ch) else esds(e.first + 4, e.second, rate, ch) }
                "alac" -> { val c = box("alac"); if (c == null || c.second - c.first < 28) AudioInfo("ALAC", "", "MP4", Compression.LOSSLESS, rate, channels = ch, problem = AudioInfo.DAMAGED) else { val o = c.first + 4; AudioInfo("ALAC", "", "MP4", Compression.LOSSLESS, be32(o + 20).toInt(), u8(o + 5), channels = u8(o + 9)) } }
                "fLaC" -> { val c = box("dfLa"); if (c == null) AudioInfo("FLAC", "", "MP4", Compression.LOSSLESS, rate, channels = ch) else streamInfo(bytes(c.first + 8, 34), 0, 0, "MP4") }
                "Opus" -> AudioInfo("Opus", "", "MP4", Compression.LOSSY, 48_000, channels = ch)
                "ac-3" -> AudioInfo("AC-3", "", "MP4", Compression.LOSSY, rate, channels = ch); "ec-3" -> AudioInfo("E-AC-3", "", "MP4", Compression.LOSSY, rate, channels = ch); "ac-4" -> AudioInfo("AC-4", "", "MP4", Compression.LOSSY, rate, channels = ch)
                ".mp3" -> AudioInfo("MP3", "", "MP4", Compression.LOSSY, rate, channels = ch)
                "lpcm", "sowt", "twos", "ipcm" -> AudioInfo("PCM", "", "MP4", Compression.PCM, rate, bits, channels = ch)
                "samr" -> AudioInfo("AMR-NB", "", "MP4", Compression.LOSSY, 8_000, channels = 1); "sawb" -> AudioInfo("AMR-WB", "", "MP4", Compression.LOSSY, 16_000, channels = 1)
                "enca" -> AudioInfo("", "", "MP4", problem = "protected")
                else -> AudioInfo(container = "MP4", sampleRate = rate, channels = ch, problem = AudioInfo.UNRECOGNIZED)
            }
        }
        /** MPEG-4 descriptors: the object type says which codec, the AudioSpecificConfig which AAC. */
        private fun esds(from: Long, to: Long, rate: Int, ch: Int): AudioInfo {
            var q = from; var oti = 0; var br = 0
            fun size(): Int { var n = 0; for (i in 0..3) { val c = u8(q++); n = n shl 7 or (c and 127); if (c and 128 == 0) break }; return n }
            while (q < to) { val tag = u8(q++); val n = size()
                when (tag) {
                    3 -> { val f = u8(q + 2); q += 3; if (f and 128 != 0) q += 2; if (f and 64 != 0) q += 1 + u8(q); if (f and 32 != 0) q += 2 }
                    4 -> { oti = u8(q); br = be32(q + 9).toInt(); q += 13 }
                    5 -> { val c = Asc.parse(bytes(q, n)); return AudioInfo("AAC", c.profile, "MP4", Compression.LOSSY, c.rate, 0, br, if (br > 0) BitrateMode.AVERAGE else BitrateMode.UNKNOWN, if (c.channels > 0) c.channels else ch) }
                    else -> q += n
                }
                if (oti == 0x6B || oti == 0x69) return AudioInfo("MP3", "", "MP4", Compression.LOSSY, rate, 0, br, BitrateMode.AVERAGE, ch)
            }
            return AudioInfo("AAC", "", "MP4", Compression.LOSSY, rate, 0, br, channels = ch)
        }

        // ---- raw AAC ----
        fun adts(p: Long): AudioInfo? {
            var q = p; var n = 0; var total = 0L; var first: ByteArray? = null
            while (n < 200 && q + 7 <= size) { val h = bytes(q, 7); if (h[0].toInt() and 255 != 0xFF || h[1].toInt() and 0xF6 != 0xF0) break; val len = (h[3].toInt() and 3 shl 11) or (h[4].toInt() and 255 shl 3) or (h[5].toInt() and 255 shr 5); if (len < 7) break; if (first == null) first = h; q += len; total += len; n++ }
            val f = first ?: return null; if (n < 3 && q < size) return null
            val type = (f[2].toInt() and 255 shr 6) + 1; val rate = Asc.RATES.getOrElse(f[2].toInt() and 255 shr 2 and 15) { 0 }; if (rate == 0) return null
            val ch = (f[2].toInt() and 1 shl 2) or (f[3].toInt() and 255 shr 6); val br = (total * 8 * rate / (1024L * n)).toInt()
            // Raw streams can carry SBR without saying so; at these rates "LC" can't be promised.
            return AudioInfo("AAC", if (type == 2 && rate > 24_000) "LC" else if (type == 1) "Main" else "", "ADTS", Compression.LOSSY, rate, 0, br, BitrateMode.AVERAGE, if (ch == 7) 8 else ch, durationMs = if (br > 0) (size - p) * 8000 / br else 0)
        }

        // ---- MP3 ----
        private class Frame(val len: Int, val rate: Int, val kbps: Int, val channels: Int, val samples: Int, val layer: Int, val side: Int)
        private fun frame(h: Long): Frame? {
            if (h ushr 21 != 0x7FFL) return null
            val v = (h ushr 19 and 3).toInt(); val layer = 4 - (h ushr 17 and 3).toInt(); val bi = (h ushr 12 and 15).toInt(); val ri = (h ushr 10 and 3).toInt(); if (v == 1 || layer == 4 || bi == 0 || bi == 15 || ri == 3) return null
            val rate = intArrayOf(44100, 48000, 32000)[ri] shr when (v) { 3 -> 0; 2 -> 1; else -> 2 }
            val kbps = when { v == 3 && layer == 1 -> bi * 32; v == 3 && layer == 2 -> L2[bi]; v == 3 -> L3[bi]; layer == 1 -> M2L1[bi]; else -> M2L23[bi] }
            val samples = if (layer == 1) 384 else if (layer == 2 || v == 3) 1152 else 576; val pad = (h ushr 9 and 1).toInt(); val mono = h ushr 6 and 3 == 3L
            return Frame(if (layer == 1) (12 * kbps * 1000 / rate + pad) * 4 else samples / 8 * kbps * 1000 / rate + pad, rate, kbps, if (mono) 1 else 2, samples, layer, if (v == 3) (if (mono) 17 else 32) else if (mono) 9 else 17)
        }
        fun mpeg(p: Long): AudioInfo? {
            // Encoders may pad after the tags; look for a frame that is followed by two more of the same kind.
            var q = p; val limit = minOf(size - 4, p + 131_072)
            while (q < limit) {
                val f = frame(be32(q))
                if (f != null) { var ok = 1; var r = q + f.len; while (ok < 3 && r + 4 <= size) { val g = frame(be32(r)); if (g == null || g.rate != f.rate || g.layer != f.layer) break; ok++; r += g.len }; if (ok == 3 || ok >= 1 && r >= size - 128 && q == p) return mpegAt(q, f) }
                q++
            }
            return null
        }
        private fun mpegAt(q: Long, f: Frame): AudioInfo {
            val base = AudioInfo(if (f.layer == 3) "MP3" else "MPEG-1 Layer ${"I".repeat(f.layer)}", "", "MPEG", Compression.LOSSY, f.rate, channels = f.channels)
            var end = size; if (size > 128 && tag(size - 128, 3) == "TAG") end -= 128
            val x = q + 4 + f.side; val t = tag(x); val vbri = q + 36
            if (t == "Xing" || t == "Info") { val flags = be32(x + 4); var o = x + 8; var frames = 0L; var bytes = 0L; if (flags and 1 != 0L) { frames = be32(o); o += 4 }; if (flags and 2 != 0L) bytes = be32(o)
                val ms = frames * f.samples * 1000 / f.rate
                // "Info" is LAME's way of saying constant; then the frames themselves carry the exact number.
                if (t == "Info") { val g = frame(be32(q + f.len)); if (g != null) return base.copy(bitrate = g.kbps * 1000, bitrateMode = BitrateMode.CONSTANT, durationMs = ms) }
                return base.copy(bitrate = average(if (bytes > 0) bytes else end - q, ms), bitrateMode = BitrateMode.VARIABLE, durationMs = ms) }
            if (tag(vbri) == "VBRI") { val bytes = be32(vbri + 10); val frames = be32(vbri + 14); val ms = frames * f.samples * 1000 / f.rate; return base.copy(bitrate = average(bytes, ms), bitrateMode = BitrateMode.VARIABLE, durationMs = ms) }
            // No tag: compare frames from the start and from later in the file.
            var same = true; var sum = 0L; var n = 0; var len = 0L; var samples = 0L
            for (part in longArrayOf(0, (end - q) / 3, (end - q) * 2 / 3)) { var r = q + part; if (part > 0) { var k = 0; while (k < 4_096 && r + 4 < end) { val g = frame(be32(r)); if (g != null && g.rate == f.rate && r + g.len + 4 <= end && frame(be32(r + g.len))?.rate == f.rate) break; r++; k++ } }
                var i = 0; while (i < 60 && r + 4 <= end) { val g = frame(be32(r)) ?: break; if (g.rate != f.rate) break; if (g.kbps != f.kbps) same = false; sum += g.kbps; n++; len += g.len; samples += g.samples; r += g.len; i++ } }
            val br = if (same) f.kbps * 1000 else (len * 8 * f.rate / samples.coerceAtLeast(1)).toInt()
            return base.copy(bitrate = br, bitrateMode = if (same) BitrateMode.CONSTANT else BitrateMode.VARIABLE, durationMs = (end - q) * 8000 / br.coerceAtLeast(1))
        }
        private companion object {
            val BOXES = setOf("ftyp", "moov", "mdat", "free", "skip", "wide", "pnot")
            val L2 = intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384); val L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
            val M2L1 = intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256); val M2L23 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
        }
    }

    /** 80-bit IEEE number, as AIFF stores its sample rate. */
    internal fun extended(b: ByteArray): Int { val e = ((b[0].toInt() and 127 shl 8) or (b[1].toInt() and 255)) - 16383; var m = 0L; for (i in 2..9) m = m shl 8 or (b[i].toLong() and 255); return if (e in 0..30) (m ushr 63 - e).toInt() else 0 }
}

/** AudioSpecificConfig: which member of the AAC family this is. */
internal object Asc {
    val RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
    data class Config(val profile: String, val rate: Int, val channels: Int)
    private class Bits(val b: ByteArray) { var at = 0; val left get() = b.size * 8 - at; fun get(n: Int): Int { var v = 0; repeat(n) { val i = at++; v = v shl 1 or if (i / 8 < b.size) b[i / 8].toInt() shr 7 - i % 8 and 1 else 0 }; return v } }
    private fun Bits.type(): Int { val t = get(5); return if (t == 31) 32 + get(6) else t }
    private fun Bits.rate(): Int { val i = get(4); return if (i == 15) get(24) else RATES.getOrElse(i) { 0 } }
    fun parse(a: ByteArray): Config {
        val b = Bits(a); var type = b.type(); var rate = b.rate(); val cc = b.get(4); val ch = if (cc == 7) 8 else cc
        if (type == 5 || type == 29) return Config(if (type == 29) "HE-AAC v2" else "HE-AAC", b.rate(), if (type == 29) 2 else ch)
        if (type == 42) return Config("xHE-AAC", rate, ch)
        // Backward-compatible signalling: an extension after the LC config announces SBR (and parametric stereo).
        if (type == 2) { b.get(3); while (b.left >= 16) { val mark = b.at; if (b.get(11) == 0x2B7) { type = b.type(); if (type == 5 && b.get(1) == 1) { rate = b.rate(); val ps = b.left >= 12 && b.get(11) == 0x548 && b.get(1) == 1; return Config(if (ps) "HE-AAC v2" else "HE-AAC", rate, if (ps) 2 else ch) }; break }; b.at = mark + 1 }
            // Older encoders say nothing at all at half rate: then the profile stays open.
            return Config(if (rate > 24_000) "LC" else "", rate, ch) }
        return Config(when (type) { 1 -> "Main"; 3 -> "SSR"; 4 -> "LTP"; 23 -> "LD"; 39 -> "ELD"; else -> "" }, rate, ch)
    }
}
