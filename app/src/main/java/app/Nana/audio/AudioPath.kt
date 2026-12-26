package app.Nana.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class AudioMode { AUTOMATIC, HIGH_FIDELITY, PURE, COMPATIBILITY }
enum class RouteKind { SPEAKER, WIRED, USB, BLUETOOTH, HDMI, OTHER, UNKNOWN }

/** Where Android sends the sound. [certain] is false below Android 13, where the order of devices is an educated guess. */
data class AudioRoute(val kind: RouteKind = RouteKind.UNKNOWN, val name: String = "", val certain: Boolean = false, val id: Int = 0)

enum class BitPerfect { OFF, UNSUPPORTED, AVAILABLE, REQUESTED, ACTIVE, FALLBACK, UNVERIFIED }

/** What changes the samples or their level between decoder and Android, as it is set right now. */
data class Processing(val equalizer: Boolean = false, val bassBoost: Boolean = false, val gain: Float = 1f, val speed: Float = 1f, val pitch: Float = 1f, val skipSilence: Boolean = false, val fades: Boolean = false) {
    /** Fades only act for a moment, so they don't count as changing the signal. */
    val untouched: Boolean get() = !equalizer && !bassBoost && gain == 1f && speed == 1f && pitch == 1f && !skipSilence
}

/** What Media3 reported for one song: its codec as demuxed, and the decoder that was opened for it. */
data class DecodedAs(val mime: String = "", val sampleRate: Int = 0, val channels: Int = 0, val bitrate: Int = 0, val decoder: String = "", val software: Boolean? = null, val pcm: Int = 0, val pcmRate: Int = 0, val rounded: Boolean = false)
/** The AudioTrack that Android accepted. Proof of what Nana hands over, not of what the hardware plays. */
data class TrackOut(val encoding: Int, val sampleRate: Int, val channels: Int)

data class AudioPathState(
    val mediaId: String? = null, val decoded: DecodedAs? = null, val out: TrackOut? = null, val processing: Processing = Processing(), val route: AudioRoute = AudioRoute(),
    /** Native rate of the phone's main mixer, only meaningful for its own speaker. */
    val mixerRate: Int = 0,
    val mode: AudioMode = AudioMode.AUTOMATIC, val bitPerfect: BitPerfect = BitPerfect.OFF, val fellBack: Boolean = false, val error: String? = null, val party: Boolean = false,
)

/** One statement about the current path. The words live in resources; the reasons live here, where they can be tested. */
enum class PathNote { SOURCE_LOSSLESS, SOURCE_LOSSY, SOURCE_DAMAGED, NOT_PLAYABLE, PROCESSED, BLUETOOTH, RATE_LOWER, RATE_CHANGED, BITS_ROUNDED, SPEAKER_MIXER, FINAL_UNKNOWN, USB_ACTIVE, USB_FALLBACK, FELL_BACK, ROUTE_GUESSED, PRECISE }

fun pathNotes(file: AudioInfo?, s: AudioPathState): List<PathNote> = buildList {
    if (file != null) {
        if (!file.playable) { add(PathNote.NOT_PLAYABLE); return@buildList }
        when (file.compression) { Compression.LOSSLESS, Compression.PCM -> add(PathNote.SOURCE_LOSSLESS); Compression.LOSSY -> add(PathNote.SOURCE_LOSSY); else -> Unit }
        if (file.problem == AudioInfo.DAMAGED) add(PathNote.SOURCE_DAMAGED)
    }
    val out = s.out ?: return@buildList
    if (s.fellBack) add(PathNote.FELL_BACK)
    if (!s.processing.untouched) add(PathNote.PROCESSED)
    val rate = s.decoded?.sampleRate ?: 0
    if (rate > 0 && out.sampleRate < rate) add(PathNote.RATE_LOWER) else if (rate > 0 && out.sampleRate != rate) add(PathNote.RATE_CHANGED)
    val bits = file?.bitDepth ?: 0
    if (bits > 16) add(if (out.encoding == AudioFormat.ENCODING_PCM_FLOAT) PathNote.PRECISE else PathNote.BITS_ROUNDED)
    when (s.route.kind) {
        RouteKind.BLUETOOTH -> add(PathNote.BLUETOOTH)
        RouteKind.SPEAKER -> if (s.mixerRate > 0 && s.mixerRate != out.sampleRate) add(PathNote.SPEAKER_MIXER)
        else -> Unit
    }
    when (s.bitPerfect) { BitPerfect.ACTIVE -> add(PathNote.USB_ACTIVE); BitPerfect.FALLBACK -> { add(PathNote.USB_FALLBACK); add(PathNote.FINAL_UNKNOWN) }; else -> if (s.route.kind != RouteKind.BLUETOOTH) add(PathNote.FINAL_UNKNOWN) }
    if (!s.route.certain && s.route.kind != RouteKind.UNKNOWN) add(PathNote.ROUTE_GUESSED)
}

object Routes {
    fun kind(type: Int): RouteKind = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> RouteKind.SPEAKER
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_AUX_LINE -> RouteKind.WIRED
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> RouteKind.USB
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26, 27, 30, AudioDeviceInfo.TYPE_HEARING_AID -> RouteKind.BLUETOOTH
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, 29 -> RouteKind.HDMI
        AudioDeviceInfo.TYPE_REMOTE_SUBMIX, AudioDeviceInfo.TYPE_TELEPHONY -> RouteKind.UNKNOWN
        else -> RouteKind.OTHER
    }
    /** Android's usual order when several outputs are connected. */
    private val ORDER = listOf(RouteKind.BLUETOOTH, RouteKind.USB, RouteKind.WIRED, RouteKind.HDMI, RouteKind.OTHER, RouteKind.SPEAKER)
    fun device(am: AudioManager?): Pair<AudioDeviceInfo?, Boolean> {
        am ?: return null to false
        if (Build.VERSION.SDK_INT >= 33) runCatching { am.getAudioDevicesForAttributes(MUSIC).firstOrNull() }.getOrNull()?.let { return it to true }
        val all = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
        return all.filter { kind(it.type) != RouteKind.UNKNOWN && it.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }.minByOrNull { ORDER.indexOf(kind(it.type)) } to false
    }
    fun current(am: AudioManager?): AudioRoute { val (d, sure) = device(am); d ?: return AudioRoute(); val k = kind(d.type); return AudioRoute(k, if (k == RouteKind.SPEAKER) "" else d.productName?.toString().orEmpty().takeIf { it != Build.MODEL }.orEmpty(), sure, d.id) }
    fun mixerRate(am: AudioManager?): Int = am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 0
    val MUSIC: android.media.AudioAttributes = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build()
}

/** Shared state between the playback service, which writes it, and the screens, which show it. */
class AudioPath {
    private val _state = MutableStateFlow(AudioPathState())
    val state: StateFlow<AudioPathState> = _state
    fun update(f: (AudioPathState) -> AudioPathState) { _state.value = f(_state.value) }
}

/**
 * Bit-perfect output to a USB device (Android 14+). Nana opens 16-bit and float tracks, so only a mixer mode of exactly the
 * running track's format is ever asked for; there is no silent "almost".
 */
object UsbMixer {
    /** The mode that matches [out] sample by sample, if the DAC offers it. Pure, so it can be tested. */
    data class Offer(val encoding: Int, val rate: Int, val channels: Int, val bitPerfect: Boolean)
    fun matching(offers: List<Offer>, out: TrackOut): Int = offers.indexOfFirst { it.bitPerfect && it.encoding == out.encoding && it.rate == out.sampleRate && it.channels == out.channels }

    fun offers(context: Context, id: Int): Boolean = Build.VERSION.SDK_INT >= 34 && runCatching { modes(context.getSystemService(AudioManager::class.java), id).any { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT } }.getOrDefault(false)

    @RequiresApi(34) private fun find(am: AudioManager, id: Int) = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == id && Routes.kind(it.type) == RouteKind.USB }
    @RequiresApi(34) private fun modes(am: AudioManager, id: Int): List<AudioMixerAttributes> = find(am, id)?.let { am.getSupportedMixerAttributes(it) }.orEmpty()

    enum class Result { SET, ALREADY, NO_MATCH, REFUSED }
    @RequiresApi(34)
    fun request(am: AudioManager, id: Int, out: TrackOut): Result {
        val device = find(am, id) ?: return Result.NO_MATCH; val modes = modes(am, id)
        val i = matching(modes.map { Offer(it.format.encoding, it.format.sampleRate, it.format.channelCount, it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT) }, out)
        if (i < 0) return Result.NO_MATCH
        if (am.getPreferredMixerAttributes(Routes.MUSIC, device) == modes[i]) return Result.ALREADY
        return if (runCatching { am.setPreferredMixerAttributes(Routes.MUSIC, device, modes[i]) }.getOrDefault(false)) Result.SET else Result.REFUSED
    }
    /** Android confirms that exactly this format runs bit-perfect for music on this device. */
    @RequiresApi(34)
    fun confirmed(am: AudioManager, id: Int, out: TrackOut): Boolean { val d = find(am, id) ?: return false; val m = am.getPreferredMixerAttributes(Routes.MUSIC, d) ?: return false
        return m.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT && m.format.encoding == out.encoding && m.format.sampleRate == out.sampleRate && m.format.channelCount == out.channels }
    fun release(am: AudioManager?, id: Int) { if (Build.VERSION.SDK_INT >= 34 && am != null) runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { Routes.kind(it.type) == RouteKind.USB && (id == 0 || it.id == id) }.forEach { am.clearPreferredMixerAttributes(Routes.MUSIC, it) } } }
}
