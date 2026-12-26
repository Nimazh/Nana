package app.Nana.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.extractor.*
import java.io.EOFException

/** Media3 has no AIFF reader. This one plays AIFF and AIFC with linear PCM of 16, 24 or 32 bits, and hands over little-endian samples. */
@UnstableApi
class AiffExtractor : Extractor {
    private var out: TrackOutput? = null; private var seek: ExtractorOutput? = null
    private var ch = 0; private var rate = 0; private var bits = 0; private var little = false; private var start = -1L; private var end = 0L; private var frames = 0L; private var frameSize = 0
    private var scratch = ParsableByteArray(0)

    override fun sniff(input: ExtractorInput): Boolean { val b = ByteArray(12); return input.peekFully(b, 0, 12, true) && String(b, 0, 4, Charsets.ISO_8859_1) == "FORM" && String(b, 8, 4, Charsets.ISO_8859_1).let { it == "AIFF" || it == "AIFC" } }
    override fun init(output: ExtractorOutput) { seek = output; out = output.track(0, C.TRACK_TYPE_AUDIO); output.endTracks() }
    override fun seek(position: Long, timeUs: Long) { frames = if (start >= 0) (position - start).coerceAtLeast(0) / frameSize else 0 }
    override fun release() {}

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (start < 0) header(input)
        // A frame may straddle nothing: every read is a whole number of frames.
        val left = end - input.position
        if (left < frameSize) return Extractor.RESULT_END_OF_INPUT
        val n = (minOf(left, BLOCK_FRAMES.toLong() * frameSize) / frameSize).toInt(); val size = n * frameSize
        if (scratch.capacity() < size) scratch = ParsableByteArray(size)
        try { input.readFully(scratch.data, 0, size) } catch (e: EOFException) { return Extractor.RESULT_END_OF_INPUT }
        if (!little) swap(scratch.data, size, bits / 8)
        scratch.position = 0; scratch.setLimit(size); out!!.sampleData(scratch, size)
        out!!.sampleMetadata(Util.scaleLargeTimestamp(frames, C.MICROS_PER_SECOND, rate.toLong()), C.BUFFER_FLAG_KEY_FRAME, size, 0, null); frames += n
        return Extractor.RESULT_CONTINUE
    }

    private fun header(input: ExtractorInput) {
        val h = ByteArray(12); input.readFully(h, 0, 12); val aifc = h[11] == 'C'.code.toByte(); val c = ByteArray(8)
        while (true) {
            input.readFully(c, 0, 8); val id = String(c, 0, 4, Charsets.ISO_8859_1); val p = ParsableByteArray(c); p.skipBytes(4); val len = p.readUnsignedInt()
            if (id == "COMM") {
                if (len !in 18..4096) throw ParserException.createForMalformedContainer("AIFF COMM", null)
                val b = ByteArray((len + (len and 1)).toInt()); input.readFully(b, 0, b.size); val q = ParsableByteArray(b)
                ch = q.readUnsignedShort(); q.readUnsignedInt(); bits = q.readUnsignedShort(); rate = AudioProbe.extended(b.copyOfRange(8, 18)); val kind = if (aifc && len >= 22) String(b, 18, 4, Charsets.ISO_8859_1) else "NONE"; little = kind == "sowt"
                if (kind !in setOf("NONE", "twos", "sowt", "in24", "in32") || bits !in setOf(16, 24, 32) || ch !in 1..8 || rate <= 0) throw ParserException.createForUnsupportedContainerFeature("AIFF $kind $bits-bit")
                frameSize = ch * bits / 8
            } else if (id == "SSND") {
                if (frameSize == 0) throw ParserException.createForMalformedContainer("AIFF without COMM", null)
                val o = ByteArray(8); input.readFully(o, 0, 8); val skip = ParsableByteArray(o).readUnsignedInt(); if (skip > 0) input.skipFully(skip.toInt())
                start = input.position; end = start + len - 8 - skip; if (input.length != C.LENGTH_UNSET.toLong()) end = minOf(end, input.length); break
            } else input.skipFully((len + (len and 1)).toInt())
        }
        val bitrate = frameSize * 8 * rate
        out!!.format(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(when (bits) { 16 -> C.ENCODING_PCM_16BIT; 24 -> C.ENCODING_PCM_24BIT; else -> C.ENCODING_PCM_32BIT }).setChannelCount(ch).setSampleRate(rate).setAverageBitrate(bitrate).setPeakBitrate(bitrate).setMaxInputSize(BLOCK_FRAMES * frameSize).build())
        seek!!.seekMap(PcmSeekMap(start, end, frameSize, rate))
    }
    private class PcmSeekMap(val start: Long, val end: Long, val frame: Int, val rate: Int) : SeekMap {
        override fun isSeekable() = true
        override fun getDurationUs() = Util.scaleLargeTimestamp((end - start) / frame, C.MICROS_PER_SECOND, rate.toLong())
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints { val f = Util.scaleLargeTimestamp(timeUs, rate.toLong(), C.MICROS_PER_SECOND).coerceIn(0, maxOf(0, (end - start) / frame - 1)); return SeekMap.SeekPoints(SeekPoint(Util.scaleLargeTimestamp(f, C.MICROS_PER_SECOND, rate.toLong()), start + f * frame)) }
    }
    companion object {
        private const val BLOCK_FRAMES = 2_048
        fun swap(d: ByteArray, n: Int, w: Int) { var i = 0; while (i + w <= n) { var a = i; var b = i + w - 1; while (a < b) { val t = d[a]; d[a++] = d[b]; d[b--] = t }; i += w } }
        val Factory = object : ExtractorsFactory {
            private val base = DefaultExtractorsFactory()
            override fun createExtractors(): Array<Extractor> = arrayOf(*base.createExtractors(), AiffExtractor())
            override fun createExtractors(uri: android.net.Uri, responseHeaders: MutableMap<String, MutableList<String>>): Array<Extractor> = arrayOf(*base.createExtractors(uri, responseHeaders), AiffExtractor())
        }
    }
}
