package app.luma.playback

import app.luma.data.Normalization
import kotlin.math.min
import kotlin.math.pow

/**
 * ReplayGain from file tags (ID3 TXXX, Vorbis comments in FLAC/Ogg/Opus, MP4 freeform atoms, Opus R128).
 * Only attenuates: the factor is never above 1, and a positive gain is limited by the peak, so nothing clips.
 * Files without tags get 1 (no change).
 */
object ReplayGain {
    data class Tags(val trackGainDb: Double?, val trackPeak: Double?, val albumGainDb: Double?, val albumPeak: Double?)

    private fun db(v: String?): Double? = v?.trim()?.lowercase()?.removeSuffix("db")?.trim()?.replace(',', '.')?.toDoubleOrNull()

    fun parse(entries: List<Pair<String, String>>): Tags {
        val m = HashMap<String, String>()
        for ((k, v) in entries) {
            val key = k.trim().lowercase().removePrefix("com.apple.itunes:")
            if (key.startsWith("replaygain_") || key.startsWith("r128_")) m.putIfAbsent(key, v)
        }
        // Opus R128 gains are Q7.8 dB relative to −23 LUFS; ReplayGain's reference is about 5 dB louder.
        val r128Track = m["r128_track_gain"]?.trim()?.toIntOrNull()?.let { it / 256.0 + 5.0 }
        val r128Album = m["r128_album_gain"]?.trim()?.toIntOrNull()?.let { it / 256.0 + 5.0 }
        return Tags(
            trackGainDb = db(m["replaygain_track_gain"]) ?: r128Track,
            trackPeak = m["replaygain_track_peak"]?.trim()?.toDoubleOrNull(),
            albumGainDb = db(m["replaygain_album_gain"]) ?: r128Album,
            albumPeak = m["replaygain_album_peak"]?.trim()?.toDoubleOrNull(),
        )
    }

    /** Linear volume factor in (0, 1]. */
    fun factor(tags: Tags?, mode: Normalization): Float {
        if (tags == null || mode == Normalization.OFF) return 1f
        val (gain, peak) = when (mode) {
            Normalization.ALBUM -> (tags.albumGainDb ?: tags.trackGainDb) to (if (tags.albumGainDb != null) tags.albumPeak else tags.trackPeak)
            else -> (tags.trackGainDb ?: tags.albumGainDb) to (if (tags.trackGainDb != null) tags.trackPeak else tags.albumPeak)
        }
        if (gain == null) return 1f
        var linear = 10.0.pow(gain / 20.0)
        if (peak != null && peak > 0) linear = min(linear, 1.0 / peak)
        return min(linear, 1.0).coerceAtLeast(0.01).toFloat()
    }
}
