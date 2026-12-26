package app.Nana.audio

import android.content.Context
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.decoder.CryptoConfig
import androidx.media3.decoder.DecoderException
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoder
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DecoderAudioRenderer
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * What the output may do right now. Written on the main thread, read on the playback thread.
 *
 * [precise] keeps more than 16 bits on the way to Android (as 32-bit float, which holds every 24-bit value exactly). Media3
 * can't stretch time or skip silence on that path, so it is only allowed while neither is wanted.
 */
class OutputPolicy {
    @Volatile var precise = false
    /** Older or unreliable phones: Android's own software decoders first. */
    @Volatile var softwareFirst = false
    /** The precise path failed on this phone: stay at 16 bits until the output or the mode changes. */
    @Volatile var failed = false
    /** Depth of the file that is being set up, on the playback thread only. */
    internal var sourceBits = 0
    fun wantsPrecise(bits: Int) = precise && !failed && bits > 16
}

/** Bits per sample that a lossless or PCM [Format] says it has; 16 for everything else, because lossy audio has none. */
@UnstableApi
internal fun bitsOf(f: Format): Int = when (f.pcmEncoding) { C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24; C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32; else -> 16 }

/**
 * Sits in front of Media3's sink. With the precise path closed, PCM of more than 16 bits is rounded (not cut) to 16 bits
 * here, so that speed, pitch and silence skipping keep working for it.
 */
@UnstableApi
class PrecisionSink(sink: AudioSink, private val policy: OutputPolicy, private val onConfigured: (decoded: Format, rounded: Boolean) -> Unit = { _, _ -> }) : ForwardingAudioSink(sink) {
    private var from = 0
    private var source: ByteBuffer? = null
    private var small: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())

    override fun getFormatSupport(format: Format): Int {
        val s = super.getFormatSupport(format)
        // This answer decides whether Android's decoders are asked for float output.
        return if (format.sampleMimeType == MimeTypes.AUDIO_RAW && format.pcmEncoding == C.ENCODING_PCM_FLOAT && s == SINK_DIRECT && !policy.wantsPrecise(policy.sourceBits)) AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING else s
    }

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        val raw = inputFormat.sampleMimeType == MimeTypes.AUDIO_RAW
        from = if (raw && bitsOf(inputFormat) > 16 && !policy.wantsPrecise(bitsOf(inputFormat)) && inputFormat.pcmEncoding in ROUNDED) inputFormat.pcmEncoding else 0
        source = null
        super.configure(if (from == 0) inputFormat else inputFormat.buildUpon().setPcmEncoding(C.ENCODING_PCM_16BIT).build(), specifiedBufferSize, outputChannels)
        onConfigured(inputFormat, from != 0)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (from == 0) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        if (source !== buffer) { round(buffer); source = buffer }
        if (!super.handleBuffer(small, presentationTimeUs, encodedAccessUnitCount)) return false
        buffer.position(buffer.limit()); source = null
        return true
    }
    override fun flush() { source = null; super.flush() }
    override fun reset() { source = null; super.reset() }

    private fun round(b: ByteBuffer) {
        val size = if (from == C.ENCODING_PCM_24BIT) 3 else 4; val n = b.remaining() / size
        if (small.capacity() < n * 2) small = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
        small.clear(); val at = b.position()
        val order = b.order(); b.order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) { val o = at + i * size
            small.putShort(when (from) {
                C.ENCODING_PCM_24BIT -> to16((b.get(o + 2).toInt() shl 24) or (b.get(o + 1).toInt() and 255 shl 16) or (b.get(o).toInt() and 255 shl 8))
                C.ENCODING_PCM_32BIT -> to16(b.getInt(o))
                else -> Math.round(b.getFloat(o).coerceIn(-1f, 1f) * 32767f).toShort()
            }) }
        b.order(order); small.flip()
    }
    companion object {
        private const val SINK_DIRECT = AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        private val ROUNDED = setOf(C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT)
        fun to16(v: Int): Short = ((v.toLong() + 0x8000) shr 16).coerceIn(-32768, 32767).toInt().toShort()
    }
}

/** Android's decoders first (with fallback from one to the next), then Nana's own for Apple Lossless. */
@UnstableApi
class NanaRenderersFactory(context: Context, private val policy: OutputPolicy, private val onConfigured: (Format, Boolean) -> Unit) : DefaultRenderersFactory(context) {
    init { setEnableDecoderFallback(true); setMediaCodecSelector(selector(policy)) }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        PrecisionSink(DefaultAudioSink.Builder(context).setEnableFloatOutput(true).setEnableAudioTrackPlaybackParams(false).build(), policy, onConfigured)

    override fun buildAudioRenderers(context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: Handler, eventListener: AudioRendererEventListener, out: ArrayList<Renderer>) {
        out.add(object : MediaCodecAudioRenderer(context, codecAdapterFactory, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, audioSink) {
            override fun getMediaFormat(format: Format, codecMimeType: String, codecMaxInputSize: Int, codecOperatingRate: Float): android.media.MediaFormat {
                policy.sourceBits = bitsOf(format)
                return try { super.getMediaFormat(format, codecMimeType, codecMaxInputSize, codecOperatingRate) } finally { policy.sourceBits = 0 }
            }
        })
        out.add(AlacRenderer(eventHandler, eventListener, audioSink))
    }

    companion object {
        fun selector(policy: OutputPolicy) = MediaCodecSelector { mime, secure, tunneling ->
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
            // Android's own FLAC decoder documents float output; some vendors' decoders lose timing with it.
            if (policy.softwareFirst || mime == MimeTypes.AUDIO_FLAC) all.sortedBy { if (isPlatformSoftware(it.name)) 0 else 1 } else all
        }
        fun isPlatformSoftware(name: String) = name.startsWith("c2.android.") || name.startsWith("OMX.google.")
    }
}

// ---------------- Apple Lossless ----------------

@UnstableApi
class AlacRenderer(handler: Handler?, listener: AudioRendererEventListener?, sink: AudioSink) : DecoderAudioRenderer<AlacMedia3Decoder>(handler, listener, sink) {
    override fun getName() = "AlacRenderer"
    override fun supportsFormatInternal(format: Format): Int {
        if (format.sampleMimeType != MimeTypes.AUDIO_ALAC) return C.FORMAT_UNSUPPORTED_TYPE
        val d = runCatching { AlacDecoder(format.initializationData.first()) }.getOrNull() ?: return C.FORMAT_UNSUPPORTED_SUBTYPE
        return if (sinkSupportsFormat(pcm(d))) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_SUBTYPE
    }
    override fun createDecoder(format: Format, cryptoConfig: CryptoConfig?) = AlacMedia3Decoder(AlacDecoder(format.initializationData.first()))
    override fun getOutputFormat(decoder: AlacMedia3Decoder): Format = pcm(decoder.alac)
    private fun pcm(d: AlacDecoder) = Util.getPcmFormat(when (d.sampleBytes) { 2 -> C.ENCODING_PCM_16BIT; 3 -> C.ENCODING_PCM_24BIT; else -> C.ENCODING_PCM_32BIT }, d.channels, d.sampleRate)
}

/** SimpleDecoder fills these itself. */
@Suppress("UNCHECKED_CAST") private inline fun <reified T> slots(): Array<T> = arrayOfNulls<T>(8) as Array<T>

@UnstableApi
class AlacMedia3Decoder(val alac: AlacDecoder) : SimpleDecoder<DecoderInputBuffer, SimpleDecoderOutputBuffer, DecoderException>(slots(), slots()) {
    private var packet = ByteArray(0); private val pcm = ByteArray(alac.frameLength * alac.channels * alac.sampleBytes)
    init { setInitialInputBufferSize(maxOf(alac.maxFrameBytes, 8_192)) }
    override fun getName() = NAME
    override fun createInputBuffer() = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
    override fun createOutputBuffer() = SimpleDecoderOutputBuffer(this::releaseOutputBuffer)
    override fun createUnexpectedDecodeException(error: Throwable) = DecoderException("ALAC decoding failed", error)
    override fun decode(input: DecoderInputBuffer, output: SimpleDecoderOutputBuffer, reset: Boolean): DecoderException? {
        val data = input.data ?: return DecoderException("Empty packet"); val n = data.remaining()
        if (packet.size < n) packet = ByteArray(n)
        data.get(packet, 0, n)
        return try {
            val bytes = alac.decode(packet, 0, n, pcm) * alac.channels * alac.sampleBytes
            output.init(input.timeUs, bytes).put(pcm, 0, bytes).flip(); null
        } catch (e: RuntimeException) { DecoderException("Damaged ALAC frame", e) }
    }
    companion object { const val NAME = "Nana ALAC" }
}
