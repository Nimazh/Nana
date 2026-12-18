package app.luma.playback

import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import app.luma.data.EqPrefs
import app.luma.diag.NanaLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.ln
import kotlin.math.roundToInt

/** What this phone's audio effects can do, for the Sound screen. */
data class EffectsCaps(
    val eqSupported: Boolean,
    val centersHz: List<Int> = emptyList(),
    val minMb: Int = -1500,
    val maxMb: Int = 1500,
    val bassSupported: Boolean = false,
    val reason: String? = null,
)

/**
 * The built-in equalizer and bass boost, bound to the player's audio session. The playback service attaches it when
 * it creates the player (so it survives track changes, and is re-applied from the saved settings after a service
 * restart) and whenever the audio session changes.
 */
class AudioEffects {
    private val _caps = MutableStateFlow<EffectsCaps?>(null)
    val caps: StateFlow<EffectsCaps?> = _caps
    private val _session = MutableStateFlow(0)
    val sessionId: StateFlow<Int> = _session
    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    private var last: EqPrefs = EqPrefs()

    fun attach(sessionId: Int) {
        if (sessionId == _session.value && eq != null) return
        release()
        _session.value = sessionId
        if (sessionId == 0) return
        val e = runCatching { Equalizer(0, sessionId) }.onFailure { NanaLog.d("eq", "Equalizer unavailable: ${it.message}") }.getOrNull()
        val b = runCatching { BassBoost(0, sessionId).takeIf { it.strengthSupported } }.getOrNull()
        eq = e; bass = b
        _caps.value = if (e == null) EffectsCaps(false, bassSupported = b != null, reason = "unsupported") else {
            val range = e.bandLevelRange
            EffectsCaps(true, (0 until e.numberOfBands).map { e.getCenterFreq(it.toShort()) / 1000 }, range[0].toInt(), range[1].toInt(), b != null)
        }
        apply(last)
    }

    fun apply(p: EqPrefs) {
        last = p
        eq?.let { e ->
            runCatching {
                val caps = _caps.value ?: return@runCatching
                val levels = if (p.bands.size == caps.centersHz.size) p.bands
                    else EqPresets.levels(p.preset, caps.centersHz, caps.minMb, caps.maxMb)
                levels.forEachIndexed { i, mb -> e.setBandLevel(i.toShort(), mb.coerceIn(caps.minMb, caps.maxMb).toShort()) }
                e.enabled = p.enabled
            }.onFailure { NanaLog.d("eq", "apply failed: ${it.message}") }
        }
        bass?.let { b -> runCatching { b.setStrength(p.bassBoost.coerceIn(0, 1000).toShort()); b.enabled = p.enabled && p.bassBoost > 0 } }
    }

    fun release() {
        runCatching { eq?.release() }; runCatching { bass?.release() }
        eq = null; bass = null
    }

    companion object {
        fun closeIntent(session: Int, pkg: String) = android.content.Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
            .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session).putExtra(AudioEffect.EXTRA_PACKAGE_NAME, pkg)
        fun openIntent(session: Int, pkg: String) = android.content.Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session).putExtra(AudioEffect.EXTRA_PACKAGE_NAME, pkg)
            .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        fun panelIntent(session: Int, pkg: String) = android.content.Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
            .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session).putExtra(AudioEffect.EXTRA_PACKAGE_NAME, pkg)
            .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
    }
}

/**
 * Nana's presets, defined as gains (dB) at reference frequencies and interpolated (in log frequency) onto whatever
 * bands the phone's equalizer has, usually five.
 */
object EqPresets {
    private val refs = listOf(60, 230, 910, 3600, 14000)
    val curves: Map<String, List<Double>> = linkedMapOf(
        "flat" to listOf(0.0, 0.0, 0.0, 0.0, 0.0),
        "bass" to listOf(6.0, 3.5, 0.0, 0.0, 0.0),
        "treble" to listOf(0.0, 0.0, 0.0, 3.0, 5.5),
        "vocal" to listOf(-2.0, 0.0, 3.0, 2.5, 0.0),
        "rock" to listOf(4.5, 2.0, -1.5, 2.0, 4.0),
        "pop" to listOf(-1.0, 2.0, 3.5, 2.0, -1.0),
        "jazz" to listOf(3.0, 1.5, -1.0, 1.5, 3.0),
        "classical" to listOf(3.5, 2.0, 0.0, 2.0, 3.0),
        "electronic" to listOf(5.0, 2.0, 0.0, 2.5, 4.5),
        "acoustic" to listOf(3.0, 1.0, 1.5, 2.0, 2.5),
    )

    fun levels(preset: String, centersHz: List<Int>, minMb: Int, maxMb: Int): List<Int> {
        val curve = curves[preset] ?: curves.getValue("flat")
        return centersHz.map { hz ->
            val x = ln(hz.coerceAtLeast(20).toDouble())
            val xs = refs.map { ln(it.toDouble()) }
            val db = when {
                x <= xs.first() -> curve.first()
                x >= xs.last() -> curve.last()
                else -> {
                    val i = xs.indexOfLast { it <= x }
                    val t = (x - xs[i]) / (xs[i + 1] - xs[i])
                    curve[i] + (curve[i + 1] - curve[i]) * t
                }
            }
            (db * 100).roundToInt().coerceIn(minMb, maxMb)
        }
    }
}
