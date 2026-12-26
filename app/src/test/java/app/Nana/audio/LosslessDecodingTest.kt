package app.Nana.audio

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.test.utils.FakeExtractorInput
import androidx.media3.test.utils.FakeExtractorOutput
import androidx.media3.test.utils.FakeTrackOutput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

/** Sample-exact: Nana's ALAC decoder and AIFF reader against the PCM that ffmpeg decodes from the same files. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class LosslessDecodingTest {
    private fun bytes(n: String) = javaClass.classLoader!!.getResourceAsStream("audio/$n")!!.readBytes()
    private val ref = JSONObject(String(bytes("ffprobe.json")))
    private fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
    private fun extract(e: Extractor, data: ByteArray): FakeTrackOutput {
        val out = FakeExtractorOutput(); e.init(out); val input = FakeExtractorInput.Builder().setData(data).build(); val p = PositionHolder()
        while (true) when (e.read(input, p)) { Extractor.RESULT_SEEK -> input.setPosition(p.position.toInt()); Extractor.RESULT_END_OF_INPUT -> break }
        return out.trackOutputs.valueAt(0)
    }
    private fun decode(n: String): Pair<AlacDecoder, ByteArray> {
        val t = extract(Mp4Extractor(), bytes(n)); val d = AlacDecoder(t.lastFormat!!.initializationData[0]); val pcm = ByteArray(d.frameLength * d.channels * d.sampleBytes); val all = java.io.ByteArrayOutputStream()
        for (i in 0 until t.sampleCount) { val s = t.getSampleData(i); all.write(pcm, 0, d.decode(s, 0, s.size, pcm) * d.channels * d.sampleBytes) }
        return d to all.toByteArray()
    }

    @Test fun alacIsBitExact() {
        for (n in listOf("alac_16_44.m4a", "alac_24_96.m4a", "alac_16_mono.m4a", "alac_hard_16.m4a", "alac_hard_24.m4a")) { val (d, pcm) = decode(n); val r = ref.getJSONObject(n)
            assertEquals("$n length", r.getInt("pcm_bytes"), pcm.size); assertEquals("$n samples", r.getString("pcm_md5"), md5(pcm)); println("ALAC $n ${d.bitDepth}-bit ${d.sampleRate} Hz: ${pcm.size} bytes identical to ffmpeg") }
    }
    @Test fun alacIsFastEnough() { val t0 = System.nanoTime(); var sec = 0.0; repeat(20) { val (d, p) = decode("alac_24_96.m4a"); sec += p.size.toDouble() / d.sampleBytes / d.channels / d.sampleRate }; val x = sec / ((System.nanoTime() - t0) / 1e9); println("ALAC 24/96 decodes at ${x.toInt()}x real time on this computer"); assertTrue(x > 10) }
    @Test fun damagedAlacThrowsInsteadOfHanging() {
        val t = extract(Mp4Extractor(), bytes("alac_hard_16.m4a")); val d = AlacDecoder(t.lastFormat!!.initializationData[0]); val pcm = ByteArray(d.frameLength * d.channels * d.sampleBytes); val r = java.util.Random(1); var bad = 0
        repeat(3_000) { val s = t.getSampleData(r.nextInt(t.sampleCount)).clone(); repeat(1 + r.nextInt(6)) { s[r.nextInt(s.size)] = r.nextInt(256).toByte() }; try { d.decode(s, 0, if (it % 2 == 0) s.size else r.nextInt(s.size), pcm) } catch (e: IllegalStateException) { bad++ } }
        assertTrue("$bad", bad > 100)
        for (c in listOf(ByteArray(3), ByteArray(24))) assertTrue(runCatching { AlacDecoder(c) }.isFailure)
    }
    @Test fun aiffIsBitExactAndSeekable() {
        for (n in listOf("pcm_16_44.aiff", "pcm_24_96.aiff")) { val e = AiffExtractor(); assertTrue(AiffExtractor().sniff(FakeExtractorInput.Builder().setData(bytes(n)).build())); val out = FakeExtractorOutput(); e.init(out); val input = FakeExtractorInput.Builder().setData(bytes(n)).build(); while (e.read(input, PositionHolder()) == Extractor.RESULT_CONTINUE) Unit
            val t = out.trackOutputs.valueAt(0); val all = java.io.ByteArrayOutputStream(); for (i in 0 until t.sampleCount) all.write(t.getSampleData(i)); assertEquals(n, ref.getJSONObject(n).getString("pcm_md5"), md5(all.toByteArray()))
            assertEquals(1_300_000.0, out.seekMap!!.durationUs.toDouble(), 50.0); val sp = out.seekMap!!.getSeekPoints(600_000).first; e.seek(sp.position, sp.timeUs); input.setPosition(sp.position.toInt()); val before = t.sampleCount; e.read(input, PositionHolder()); assertEquals("time after a seek", 600_000.0, t.getSampleTimeUs(before).toDouble(), 30.0) }
        assertFalse(AiffExtractor().sniff(FakeExtractorInput.Builder().setData(bytes("pcm_16_44.wav")).build()))
    }
    @Test fun roundingTo16BitsNeverWraps() {
        assertEquals(32767.toShort(), PrecisionSink.to16(Int.MAX_VALUE)); assertEquals((-32768).toShort(), PrecisionSink.to16(Int.MIN_VALUE)); assertEquals(0.toShort(), PrecisionSink.to16(0x7FFF)); assertEquals(1.toShort(), PrecisionSink.to16(0x8000)); assertEquals((-1).toShort(), PrecisionSink.to16(-0x8001))
    }
}
