package app.Nana.audio

import app.Nana.data.db.AudioInfoEntity

enum class Compression { LOSSY, LOSSLESS, PCM, UNKNOWN }

/**
 * The quality of the *file*, never of what reaches the ear.
 *
 * - [HI_RES]: a lossless codec with at least 24 bits and more than 48 kHz, both read from the file.
 * - [LOSSLESS]: any other lossless codec (up to 24-bit / 48 kHz, or numbers that aren't known).
 * - [UNCOMPRESSED]: linear PCM of any size.
 * - [HIGH]: a lossy codec from 256 kbps (Opus: from 160 kbps). [STANDARD]: a lossy codec below that.
 * - [UNKNOWN]: the codec, or a lossy file's bitrate, couldn't be read.
 */
enum class AudioQuality { STANDARD, HIGH, LOSSLESS, HI_RES, UNCOMPRESSED, UNKNOWN }

enum class BitrateMode { CONSTANT, VARIABLE, AVERAGE, UNKNOWN }

/** Zero and empty mean "not known". Nothing here is ever guessed from a name, an extension or a tag. */
data class AudioInfo(
    val codec: String = "",
    val profile: String = "",
    val container: String = "",
    val compression: Compression = Compression.UNKNOWN,
    val sampleRate: Int = 0,
    /** Only for lossless and PCM: lossy codecs have no bit depth. */
    val bitDepth: Int = 0,
    val bitrate: Int = 0,
    val bitrateMode: BitrateMode = BitrateMode.UNKNOWN,
    val channels: Int = 0,
    val sizeBytes: Long = 0,
    val durationMs: Long = 0,
    /** PCM stored as floating point. */
    val float: Boolean = false,
    /** Why the file couldn't be read, or what is wrong with it: "" , [UNREADABLE], [UNRECOGNIZED], [DAMAGED]. */
    val problem: String = "",
) {
    val quality: AudioQuality get() = classify(codec, compression, sampleRate, bitDepth, bitrate)
    val known: Boolean get() = codec.isNotEmpty()
    /** Formats Nana recognizes but has no decoder for. */
    val playable: Boolean get() = codec !in NOT_PLAYABLE

    fun toEntity(id: String, stamp: String, at: Long) = AudioInfoEntity(id, stamp, codec, profile + if (float) "|float" else "", container, compression.name, quality.name, sampleRate, bitDepth, bitrate, bitrateMode.name, channels, sizeBytes, durationMs, problem, at)

    companion object {
        const val UNREADABLE = "unreadable"; const val UNRECOGNIZED = "unrecognized"; const val DAMAGED = "damaged"
        val NOT_PLAYABLE = setOf("WavPack", "APE", "DSD", "DST", "WMA", "WMA Lossless", "WMA Pro", "TAK", "TTA", "Musepack")

        fun classify(codec: String, c: Compression, rate: Int, bits: Int, bitrate: Int): AudioQuality = when {
            codec.isEmpty() -> AudioQuality.UNKNOWN
            c == Compression.PCM -> AudioQuality.UNCOMPRESSED
            c == Compression.LOSSLESS -> if (bits >= 24 && rate > 48_000) AudioQuality.HI_RES else AudioQuality.LOSSLESS
            c == Compression.LOSSY && bitrate > 0 -> if (bitrate >= if (codec == "Opus") 155_000 else 250_000) AudioQuality.HIGH else AudioQuality.STANDARD
            else -> AudioQuality.UNKNOWN
        }
        private inline fun <reified E : Enum<E>> of(v: String, d: E) = runCatching { enumValueOf<E>(v) }.getOrDefault(d)
        fun from(e: AudioInfoEntity) = AudioInfo(e.codec, e.profile.removeSuffix("|float"), e.container, of(e.compression, Compression.UNKNOWN), e.sampleRate, e.bitDepth, e.bitrate, of(e.bitrateMode, BitrateMode.UNKNOWN), e.channels, e.sizeBytes, e.durationMs, e.profile.endsWith("|float"), e.problem)
    }
}

/** The numbers on labels, the same everywhere. Latin digits on purpose: these are technical names. */
object AudioLabels {
    private fun trim(v: Double): String = java.math.BigDecimal(v).setScale(1, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    fun rate(hz: Int) = if (hz <= 0) "" else if (hz >= 1_000_000) trim(hz / 1e6) + " MHz" else trim(hz / 1000.0) + " kHz"
    /** LAME's "320" is 320 000; averages are rounded. */
    fun bitrate(bps: Int) = if (bps <= 0) "" else String.format(java.util.Locale.ROOT, "%,d kbps", Math.round(bps / 1000.0))
    fun bits(i: AudioInfo) = if (i.bitDepth <= 0) "" else "${i.bitDepth}-bit" + if (i.float) " float" else ""
    /** "24/96", for tight places. */
    fun short(i: AudioInfo) = if (i.bitDepth > 0 && i.sampleRate > 0) "${i.bitDepth}/" + trim(i.sampleRate / 1000.0) else ""
}
