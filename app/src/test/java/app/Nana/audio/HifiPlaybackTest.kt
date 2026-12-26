package app.Nana.audio

import android.net.Uri
import android.os.Looper
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAudioTrack
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/** Whole files through the real ExoPlayer into Android's (simulated) AudioTrack: what is written there, bit by bit. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class HifiPlaybackTest {
    @get:Rule val codecs = androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig.forAllSupportedMimeTypes()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun bytes(n: String) = javaClass.classLoader!!.getResourceAsStream("audio/$n")!!.readBytes()
    private fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
    private class Run(val pcm: ByteArray, val out: AudioSink.AudioTrackConfig?, val decoder: String, val error: PlaybackException?, val rounded: Boolean?)
    private fun play(n: String, policy: OutputPolicy, speed: Float = 1f): Run {
        val f = File(ctx.cacheDir, n).apply { writeBytes(bytes(n)) }; val all = ByteArrayOutputStream(); val l = ShadowAudioTrack.OnAudioDataWrittenListener { _, data, _ -> synchronized(all) { all.write(data) } }; ShadowAudioTrack.addAudioDataListener(l)
        var out: AudioSink.AudioTrackConfig? = null; var dec = ""; var err: PlaybackException? = null; var rounded: Boolean? = null
        val p = ExoPlayer.Builder(ctx, NanaRenderersFactory(ctx, policy) { _, r -> rounded = r }).setMediaSourceFactory(DefaultMediaSourceFactory(ctx, AiffExtractor.Factory)).build()
        try { p.addAnalyticsListener(object : AnalyticsListener { override fun onAudioTrackInitialized(e: AnalyticsListener.EventTime, c: AudioSink.AudioTrackConfig) { out = c }; override fun onAudioDecoderInitialized(e: AnalyticsListener.EventTime, name: String, a: Long, b: Long) { dec = name }; override fun onPlayerError(e: AnalyticsListener.EventTime, x: PlaybackException) { err = x } })
            p.setPlaybackSpeed(speed); p.setMediaItem(MediaItem.fromUri(Uri.fromFile(f))); p.prepare(); p.play(); val end = System.currentTimeMillis() + 20_000
            while (p.playbackState != Player.STATE_ENDED && err == null && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20)); Thread.sleep(2) }
            assertTrue("$n finishes: ${p.playbackState} ${p.currentPosition}", p.playbackState == Player.STATE_ENDED || err != null)
        } finally { p.release(); ShadowAudioTrack.removeAudioDataListener(l) }
        return Run(synchronized(all) { all.toByteArray() }, out, dec, err, rounded)
    }
    private fun precise() = OutputPolicy().apply { precise = true }
    private fun reference(n: String): ByteArray { val i = javaClass.classLoader!!.getResourceAsStream("audio/$n")!!.readBytes(); var q = 12; while (String(i, q, 4, Charsets.ISO_8859_1) != "data") { q += 8 + java.nio.ByteBuffer.wrap(i, q + 4, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int }; return i.copyOfRange(q + 8, i.size) }

    @Test fun sixteenBitLosslessReachesAndroidUnchanged() { val ref = JSONObject(String(bytes("ffprobe.json")))
        for (n in listOf("alac_16_44.m4a", "alac_16_mono.m4a", "pcm_16_44.aiff")) for (policy in listOf(OutputPolicy(), precise())) { val r = play(n, policy); assertNull(n, r.error); assertEquals(C.ENCODING_PCM_16BIT, r.out!!.encoding); assertEquals(44_100, r.out.sampleRate); assertEquals("$n: every sample", ref.getJSONObject(n).getString("pcm_md5"), md5(r.pcm)); assertEquals(false, r.rounded) }
        assertEquals("Nana ALAC", play("alac_16_44.m4a", OutputPolicy()).decoder); assertEquals(md5(reference("pcm_16_44.wav")), md5(play("pcm_16_44.wav", precise()).pcm)) }

    @Test fun twentyFourBitsSurviveAsFloat() { for (n in listOf("alac_24_96.m4a", "pcm_24_96.aiff", "pcm_24_96.wav")) { val r = play(n, precise()); assertNull(n, r.error); assertEquals(n, C.ENCODING_PCM_FLOAT, r.out!!.encoding); assertEquals("no resampling", 96_000, r.out.sampleRate)
            // Back to integers: identical to the 24-bit samples that went in.
            val want = when (n) { "pcm_24_96.wav" -> reference(n); else -> null }; val b = java.nio.ByteBuffer.wrap(r.pcm).order(java.nio.ByteOrder.nativeOrder()); val back = ByteArray(r.pcm.size / 4 * 3); for (i in 0 until r.pcm.size / 4) { val v = Math.round(b.getFloat(i * 4).toDouble() * 2147483647.0 / 256.0).toInt(); back[i * 3] = v.toByte(); back[i * 3 + 1] = (v shr 8).toByte(); back[i * 3 + 2] = (v shr 16).toByte() }
            val md = JSONObject(String(bytes("ffprobe.json"))).getJSONObject(n).optString("pcm_md5").ifEmpty { md5(want!!) }; assertEquals("$n: all 24 bits", md, md5(back)); println("HIFI $n → float 96 kHz, ${back.size / 6} frames, 24 bits identical") } }

    @Test fun withoutThePrecisePathItIsRoundedAndSpeedStillWorks() { val r = play("alac_24_96.m4a", OutputPolicy()); assertNull(r.error); assertEquals(C.ENCODING_PCM_16BIT, r.out!!.encoding); assertEquals(true, r.rounded); val w = reference("pcm_24_96.wav"); val s = play("pcm_24_96.wav", OutputPolicy()).pcm; assertEquals(w.size / 3 * 2, s.size); val b = java.nio.ByteBuffer.wrap(s).order(java.nio.ByteOrder.nativeOrder()); var worst = 0
        for (i in 0 until s.size / 2) { val v = (w[i * 3].toInt() and 255) or (w[i * 3 + 1].toInt() and 255 shl 8) or (w[i * 3 + 2].toInt() shl 16); worst = maxOf(worst, Math.abs(v - (b.getShort(i * 2).toInt() shl 8))) }; assertTrue("never off by more than half a 16-bit step: $worst", worst <= 128)
        val fast = play("alac_24_96.m4a", OutputPolicy(), 2f); assertNull(fast.error); assertEquals("twice as fast is half as long", 0.5, fast.pcm.size.toDouble() / r.pcm.size, 0.06) }

    @Test fun aFileNanaCantPlayFailsCleanly() { assertNotNull(play("wavpack.wv", OutputPolicy()).error); assertNotNull(play("noise.mp3", OutputPolicy()).error) }

    @Test fun notesSayWhatIsTrue() {
        val hi = AudioInfo("FLAC", compression = Compression.LOSSLESS, sampleRate = 96_000, bitDepth = 24); val f = android.media.AudioFormat.ENCODING_PCM_FLOAT; val i = android.media.AudioFormat.ENCODING_PCM_16BIT; fun s(enc: Int, rate: Int, k: RouteKind, p: Processing = Processing(), bp: BitPerfect = BitPerfect.OFF) = AudioPathState("x", DecodedAs("audio/flac", 96_000, 2, pcm = 4), TrackOut(enc, rate, 2), p, AudioRoute(k, certain = true), 48_000, bitPerfect = bp)
        assertEquals(listOf(PathNote.SOURCE_LOSSLESS, PathNote.PRECISE, PathNote.BLUETOOTH), pathNotes(hi, s(f, 96_000, RouteKind.BLUETOOTH))); assertEquals(listOf(PathNote.SOURCE_LOSSLESS, PathNote.BITS_ROUNDED, PathNote.SPEAKER_MIXER, PathNote.FINAL_UNKNOWN), pathNotes(hi, s(i, 96_000, RouteKind.SPEAKER)))
        assertTrue(PathNote.RATE_LOWER in pathNotes(hi, s(f, 48_000, RouteKind.WIRED))); assertTrue(PathNote.PROCESSED in pathNotes(hi, s(f, 96_000, RouteKind.WIRED, Processing(gain = 0.8f)))); assertFalse("active only replaces the doubt when it is confirmed", PathNote.FINAL_UNKNOWN in pathNotes(hi, s(f, 96_000, RouteKind.USB, bp = BitPerfect.ACTIVE))); assertTrue(PathNote.FINAL_UNKNOWN in pathNotes(hi, s(f, 96_000, RouteKind.USB, bp = BitPerfect.UNVERIFIED))); assertEquals(listOf(PathNote.NOT_PLAYABLE), pathNotes(AudioInfo("WavPack", compression = Compression.LOSSLESS), AudioPathState()))
        val offers = listOf(UsbMixer.Offer(i, 44_100, 2, false), UsbMixer.Offer(i, 48_000, 2, true), UsbMixer.Offer(i, 44_100, 2, true)); assertEquals(2, UsbMixer.matching(offers, TrackOut(i, 44_100, 2))); assertEquals("never almost", -1, UsbMixer.matching(offers, TrackOut(f, 44_100, 2))); assertEquals(-1, UsbMixer.matching(offers, TrackOut(i, 96_000, 2)))
        assertTrue(AudioFilter(setOf(AudioFilter.Kind.LOSSLESS)).matches(hi)); assertFalse(AudioFilter(setOf(AudioFilter.Kind.LOSSY)).matches(hi)); assertTrue(AudioFilter(setOf(AudioFilter.Kind.UNKNOWN)).matches(null)); assertFalse(AudioFilter(rates = setOf(44_100)).matches(hi))
    }
}
