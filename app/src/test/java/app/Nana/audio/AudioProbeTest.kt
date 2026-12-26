package app.Nana.audio

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

/** Real files made with ffmpeg; the expected numbers come from ffprobe, not from Nana. */
@RunWith(AndroidJUnit4::class)
class AudioProbeTest {
    private fun bytes(n: String) = javaClass.classLoader!!.getResourceAsStream("audio/$n")!!.readBytes()
    private fun inspect(n: String) = AudioProbe.inspect(MemoryBytes(bytes(n)))
    private val ref = JSONObject(String(bytes("ffprobe.json")))
    private val names = mapOf("mp3" to "MP3", "aac" to "AAC", "alac" to "ALAC", "flac" to "FLAC", "vorbis" to "Vorbis", "opus" to "Opus", "wavpack" to "WavPack", "adpcm_ms" to "ADPCM")

    @Test fun everyFormatAgreesWithFfprobe() {
        val table = StringBuilder()
        for (n in ref.keys()) { val e = ref.getJSONObject(n); val i = inspect(n); val c = e.getString("codec")
            table.append("FORMAT $n | ${i.codec} ${i.profile} | ${i.container} | ${i.compression} | ${i.quality} | ${i.sampleRate} | ${i.bitDepth}${if (i.float) "f" else ""} | ${i.bitrate} ${i.bitrateMode} | ${i.channels} | ${i.durationMs}\n")
            assertEquals(n, "", i.problem); assertEquals(n, names[c] ?: "PCM", i.codec); assertEquals(n, e.getInt("rate"), i.sampleRate); assertEquals(n, e.getInt("ch"), i.channels)
            val bits = maxOf(e.getInt("raw"), if (c.startsWith("pcm")) e.getInt("bps") else 0); assertEquals(n, bits, i.bitDepth)
            assertEquals("$n duration", e.getInt("dur").toDouble(), i.durationMs.toDouble(), if (n.startsWith("mp3") || n.startsWith("aac")) 40.0 else 15.0)
            val br = e.getInt("stream_br").takeIf { it > 0 && c != "vorbis" && c != "adpcm_ms" } ?: e.getInt("fmt_br"); if (c != "adpcm_ms") assertEquals("$n bitrate", 1.0, i.bitrate.toDouble() / br, if (c == "flac") 0.08 else 0.03)
        }
        println(table)
    }
    @Test fun qualityFollowsTheDocumentedRule() {
        assertEquals(AudioQuality.STANDARD, inspect("mp3_128.mp3").quality); assertEquals(AudioQuality.HIGH, inspect("mp3_320.mp3").quality); assertEquals(AudioQuality.LOSSLESS, inspect("flac_16_44.flac").quality)
        assertEquals("24-bit at 48 kHz is lossless, not Hi-Res", AudioQuality.LOSSLESS, inspect("flac_24_48.flac").quality); assertEquals(AudioQuality.HI_RES, inspect("flac_24_96.flac").quality); assertEquals(AudioQuality.HI_RES, inspect("alac_24_96.m4a").quality)
        assertEquals(AudioQuality.UNCOMPRESSED, inspect("pcm_24_96.wav").quality); assertEquals(AudioQuality.HIGH, inspect("opus.opus").quality)
        assertEquals("unknown numbers never make Hi-Res", AudioQuality.LOSSLESS, AudioInfo.classify("FLAC", Compression.LOSSLESS, 0, 0, 0)); assertEquals(AudioQuality.UNKNOWN, AudioInfo.classify("AAC", Compression.LOSSY, 44_100, 0, 0))
        assertEquals("a lossy file never has a bit depth", 0, inspect("aac_lc.m4a").bitDepth)
    }
    @Test fun constantAndVariableBitrate() { assertEquals(BitrateMode.CONSTANT, inspect("mp3_320.mp3").bitrateMode); assertEquals(320_000, inspect("mp3_320.mp3").bitrate); assertEquals(320_000, inspect("mp3_320_notag.mp3").bitrate); assertEquals(BitrateMode.CONSTANT, inspect("mp3_320_notag.mp3").bitrateMode); assertEquals(BitrateMode.VARIABLE, inspect("mp3_vbr.mp3").bitrateMode) }
    @Test fun containersAreNotCodecs() { assertEquals("MP4", inspect("aac_lc.m4a").container); assertEquals("MP4", inspect("alac_16_44.m4a").container); assertEquals(Compression.LOSSY, inspect("adpcm.wav").compression); assertEquals(Compression.LOSSLESS, inspect("flac.oga").compression); assertEquals(Compression.LOSSY, inspect("vorbis.ogg").compression) }
    @Test fun wrongNamesDontMatter() { assertEquals("FLAC", inspect("really_flac.mp3").codec); assertEquals("MP3", inspect("really_mp3.flac").codec); assertEquals("AAC", inspect("really_aac.wav").codec) }
    @Test fun recognizedIsNotPlayable() { assertFalse(inspect("wavpack.wv").playable); assertTrue(inspect("alac_16_44.m4a").playable) }

    @Test fun damagedFilesGiveAnAnswerAndNeverCrash() {
        for (n in listOf("cut.flac", "noise.mp3", "empty.wav", "broken_box.m4a")) { val i = inspect(n); assertTrue("$n: $i", i.problem.isNotEmpty()); assertEquals(AudioQuality.UNKNOWN, if (i.known) AudioQuality.UNKNOWN else i.quality) }
        val r = java.util.Random(5); val t0 = System.nanoTime()
        for (n in ref.keys()) { val good = bytes(n); repeat(60) { k -> val b = good.copyOf(if (k % 3 == 0) 1 + r.nextInt(good.size) else good.size); repeat(1 + r.nextInt(12)) { b[r.nextInt(minOf(b.size, if (k % 2 == 0) 400 else b.size))] = r.nextInt(256).toByte() }; AudioProbe.inspect(MemoryBytes(b)) } }
        println("PROBE ${ref.length() * 60} damaged files in ${(System.nanoTime() - t0) / 1_000_000} ms")
    }
    @Test fun readsOnlyALittle() {
        for (n in listOf("flac_24_192.flac", "pcm_24_96.wav", "alac_24_96.m4a")) { val b = bytes(n); var read = 0L; val m = MemoryBytes(b); AudioProbe.inspect(object : AudioBytes { override val size get() = m.size; override fun read(at: Long, into: ByteArray, off: Int, n: Int) = m.read(at, into, off, n).also { read += it } }); println("PROBE $n read $read of ${b.size} bytes"); assertTrue("$n $read", read < 80_000) }
    }

    /** The AAC family can't be encoded here, so the configs are written by hand after ISO 14496-3. */
    @Test fun aacProfiles() {
        fun cfg(bits: String) = Asc.parse(bits.replace(" ", "").padEnd(((bits.replace(" ", "").length + 7) / 8) * 8, '0').chunked(8).map { it.toInt(2).toByte() }.toByteArray())
        assertEquals(Asc.Config("LC", 44_100, 2), cfg("00010 0100 0010 000")); assertEquals("explicit SBR", Asc.Config("HE-AAC", 44_100, 2), cfg("00101 0111 0010 0100 00010 000")); assertEquals("explicit PS", Asc.Config("HE-AAC v2", 44_100, 2), cfg("11101 0111 0001 0100 00010 000"))
        assertEquals("backward-compatible SBR", Asc.Config("HE-AAC", 48_000, 2), cfg("00010 0110 0010 000 01010110111 00101 1 0011")); assertEquals("with PS", Asc.Config("HE-AAC v2", 44_100, 2), cfg("00010 0111 0001 000 01010110111 00101 1 0100 10101001000 1"))
        assertEquals("silent half rate stays open", Asc.Config("", 22_050, 2), cfg("00010 0111 0010 000")); assertEquals("xHE-AAC", Asc.Config("xHE-AAC", 48_000, 2), cfg("11111 001010 0011 0010 000"))
    }
    @Test fun labels() {
        assertEquals("44.1 kHz", AudioLabels.rate(44_100)); assertEquals("192 kHz", AudioLabels.rate(192_000)); assertEquals("320 kbps", AudioLabels.bitrate(320_000)); assertEquals("2,846 kbps", AudioLabels.bitrate(2_846_300)); assertEquals("24/96", AudioLabels.short(inspect("flac_24_96.flac"))); assertEquals("24/88.2", AudioLabels.short(AudioInfo(bitDepth = 24, sampleRate = 88_200))); assertEquals("32-bit float", AudioLabels.bits(inspect("pcm_f32_48.wav")))
        assertEquals(inspect("pcm_f32_48.wav"), AudioInfo.from(inspect("pcm_f32_48.wav").toEntity("a", "b", 1)))
    }
}
