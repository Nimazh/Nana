package app.Nana.playback

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import app.Nana.AppContainer
import app.Nana.audio.*
import app.Nana.data.EqPrefs
import app.Nana.data.Normalization
import app.Nana.data.Prefs
import app.Nana.data.Track
import app.Nana.diag.NanaLog
import app.Nana.listening.ListenSource
import app.Nana.listening.ListenTarget
import app.Nana.listening.ListeningTracker
import app.Nana.party.PartyIds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the audio modes mean for the settings, in one place. */
object AudioModes {
    /** The settings that act. In Pure Audio everything that changes the signal is off; the saved values stay as they are. */
    fun effective(p: Prefs): Prefs = if (p.audio.mode != AudioMode.PURE) p else p.copy(
        playback = p.playback.copy(fadePlayPause = false, fadeSkip = false, speed = 1f, pitch = 1f, skipSilence = false, normalization = Normalization.OFF),
        eq = p.eq.copy(enabled = false),
    )
    /**
     * Whether files of more than 16 bits may keep them. Automatic does it for connected outputs; the phone's own speaker
     * gains nothing and is where vendors' float paths misbehave most. Speed, pitch and silence skipping need the 16-bit path.
     */
    fun precise(p: Prefs, route: RouteKind): Boolean {
        val pb = p.playback
        if (pb.speed != 1f || pb.pitch != 1f || pb.skipSilence) return false
        return when (p.audio.mode) { AudioMode.COMPATIBILITY -> false; AudioMode.AUTOMATIC -> route != RouteKind.SPEAKER && route != RouteKind.UNKNOWN; else -> true }
    }
}

/**
 * Listens to the one player and keeps two records: how long was really listened ([ListeningTracker]) and what the audio
 * path looks like ([AudioPath]). It reads playback; it only interferes to reopen the output when the user changes how
 * audio should leave the app. Main thread, except [onDecoded].
 */
@UnstableApi
class PlaybackMonitor(
    private val context: Context, private val scope: CoroutineScope, private val container: AppContainer, private val player: ExoPlayer,
    private val policy: OutputPolicy, private val party: () -> Boolean, private val gain: () -> Float,
) : Player.Listener, AnalyticsListener {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val repo = container.listening
    private val path = container.audioPath
    private var prefs: Prefs? = null
    private var ticker: Job? = null
    private var stopped = false

    internal val tracker = ListeningTracker(SystemClock::elapsedRealtime, System::currentTimeMillis, java.time.ZoneId::systemDefault, { java.util.UUID.randomUUID().toString() }, repo::save)

    fun start() {
        player.addListener(this); player.addAnalyticsListener(this)
        path.update { AudioPathState(route = Routes.current(audio), mixerRate = Routes.mixerRate(audio)) }
        repo.onCleared = { tracker.discard(); refresh() }
        scope.launch { runCatching { repo.begin(); tracker.resume(repo.last()) } }
        item(player.currentMediaItem)
    }
    fun stop() {
        stopped = true; tracker.close(); ticker?.cancel(); repo.onCleared = null
        player.removeListener(this); player.removeAnalyticsListener(this)
        if (mixerDevice != 0) { UsbMixer.release(audio, mixerDevice); mixerDevice = 0 }
        path.update { AudioPathState(route = it.route, mixerRate = it.mixerRate, mode = it.mode) }
    }

    // ---------------- listening time ----------------

    private fun refresh() {
        if (stopped) return
        val p = prefs; val id = player.currentMediaItem?.mediaId
        val counts = p != null && p.listening.active && !party() && id != null && !PartyIds.isParty(id) && player.isPlaying
        tracker.update(counts, player.playbackParameters.speed, path.state.value.route.kind.name)
        if (counts && ticker?.isActive != true) ticker = scope.launch { while (isActive) { delay(ListeningTracker.CHECKPOINT_MS); tracker.checkpoint() } }
        else if (!counts) { ticker?.cancel(); ticker = null }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) = refresh()
    override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) { refresh(); processing() }
    override fun onPlaybackStateChanged(playbackState: Int) { if (playbackState == Player.STATE_ENDED) tracker.onEnded(); if (playbackState == Player.STATE_READY && player.duration > 0) tracker.onDuration(player.duration); refresh() }
    /** Also arrives for a repeat of the same song and for gapless transitions, where isPlaying never changes. */
    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { item(mediaItem); refresh() }

    private var loading: Job? = null
    private var track: Track? = null
    private fun item(m: MediaItem?) {
        val id = m?.mediaId; val own = id != null && !PartyIds.isParty(id) && !party()
        tracker.onItem(if (own) ListenTarget(id!!, player.duration.takeIf { it > 0 } ?: 0) else null)
        track = null; loading?.cancel()
        path.update { it.copy(mediaId = id, decoded = decoded[id], error = null, party = party()) }
        decoded.keys.retainAll(setOf(id, player.nextMediaItemIndex.takeIf { it >= 0 && it < player.mediaItemCount }?.let { player.getMediaItemAt(it).mediaId }))
        if (!own) return
        val play = tracker.currentPlayId
        loading = scope.launch {
            val t = container.repository.findTracks(listOf(id!!)).firstOrNull() ?: return@launch
            track = t; if (t.durationMs > 0) tracker.onDuration(t.durationMs)
            describe(t)
            val info = container.audioInfo.load(t)
            // The song may have changed while the file was read; an old answer must not reach the new one.
            if (tracker.currentPlayId != play) return@launch
            val s = ListenSource(info.codec, info.quality.name, info.sampleRate); tracker.onSource(s); if (info.known) repo.saveSource(play, s)
            syncMixer()
        }
    }

    private var genre: Pair<String, String>? = null
    private suspend fun describe(t: Track) {
        if (prefs?.listening?.active != true) return
        val before = container.repository.playCount(t.id)
        repo.saveTrack(t, genre?.takeIf { it.first == t.id }?.second, playedBefore = before > 1)
    }
    /** Genre comes from the file's own tags, or stays unknown. */
    override fun onTracksChanged(tracks: Tracks) {
        val id = player.currentMediaItem?.mediaId ?: return; if (PartyIds.isParty(id)) return
        val g = genreOf(tracks) ?: return; genre = id to g
        track?.takeIf { it.id == id }?.let { t -> scope.launch { describe(t) } }
    }

    fun onParty() { tracker.close(); item(player.currentMediaItem); refresh() }

    // ---------------- audio path ----------------

    private val decoded = HashMap<String?, DecodedAs>()
    private fun change(t: AnalyticsListener.EventTime, f: (DecodedAs) -> DecodedAs) {
        // Media3 prepares the next song early: file every report under the song it belongs to.
        val id = if (t.timeline.isEmpty || t.windowIndex >= t.timeline.windowCount) player.currentMediaItem?.mediaId else t.timeline.getWindow(t.windowIndex, androidx.media3.common.Timeline.Window()).mediaItem.mediaId
        val v = f(decoded[id] ?: DecodedAs()); decoded[id] = v; if (id == path.state.value.mediaId) path.update { it.copy(decoded = v) }
    }
    private var decoderName = ""; private var pcm: Format? = null; private var rounded = false

    override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
        val raw = format.sampleMimeType == MimeTypes.AUDIO_RAW
        change(eventTime) { it.copy(mime = format.sampleMimeType.orEmpty(), sampleRate = maxOf(0, format.sampleRate), channels = maxOf(0, format.channelCount), bitrate = maxOf(0, format.bitrate), decoder = if (raw) "" else decoderName, software = software(decoderName), pcm = pcm?.pcmEncoding ?: 0, pcmRate = pcm?.sampleRate ?: 0, rounded = rounded) }
    }
    override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, name: String, initializedTimestampMs: Long, initializationDurationMs: Long) { decoderName = name; change(eventTime) { it.copy(decoder = name, software = software(name)) } }

    /** From the playback thread, whenever the output is configured for what the decoder really delivers. */
    fun onDecoded(f: Format, cut: Boolean) { main.post { if (stopped) return@post; pcm = f; rounded = cut; val id = path.state.value.mediaId; decoded[id]?.let { d -> val v = d.copy(pcm = f.pcmEncoding, pcmRate = f.sampleRate, rounded = cut); decoded[id] = v; path.update { it.copy(decoded = v) } } } }

    override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, c: AudioSink.AudioTrackConfig) {
        path.update { it.copy(out = TrackOut(Util.getAudioFormat(c.sampleRate, c.channelConfig, c.encoding).encoding, c.sampleRate, Integer.bitCount(c.channelConfig)), fellBack = policy.failed) }
        syncMixer()
    }
    override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) { NanaLog.d("audio", "decoder: ${audioCodecError.message}"); path.update { it.copy(error = audioCodecError.javaClass.simpleName) } }

    fun onPrefs(p: Prefs, gainNow: Float) {
        val old = prefs; prefs = p
        if (old?.listening?.active != p.listening.active) { scope.launch { runCatching { repo.setRecording(p.listening.active) } }; if (p.listening.active) track?.let { t -> scope.launch { describe(t) } } }
        path.update { it.copy(mode = p.audio.mode) }
        onProcessing(p, gainNow); if (old != null && old.audio.mode != p.audio.mode) policy.failed = false
        applyPolicy(); refresh(); syncMixer()
    }
    fun onProcessing(p: Prefs, gainNow: Float) { path.update { it.copy(processing = processingOf(p, gainNow)) } }
    private fun processing() { prefs?.let { onProcessing(it, gain()) } }
    private fun processingOf(p: Prefs, g: Float) = Processing(p.eq.enabled && !flat(p.eq), p.eq.enabled && p.eq.bassBoost > 0, g, player.playbackParameters.speed, player.playbackParameters.pitch, player.skipSilenceEnabled, p.playback.fadePlayPause || p.playback.fadeSkip)
    private fun flat(e: EqPrefs) = if (e.bands.isEmpty()) e.preset == "flat" else e.bands.all { it == 0 }

    private var routed: AudioRoute? = null
    /** Android announces a device a moment before it really sends sound there, so look twice. */
    fun onRoute() { checkRoute(); main.postDelayed({ if (!stopped) checkRoute() }, 800) }
    private fun checkRoute() {
        val now = Routes.current(audio); if (now == routed) return
        val before = routed; routed = now; path.update { it.copy(route = now, mixerRate = Routes.mixerRate(audio)) }
        if (before != null && before.id != now.id) policy.failed = false
        asked = null
        if (mixerDevice != 0 && mixerDevice != now.id) { UsbMixer.release(audio, mixerDevice); mixerDevice = 0 }
        applyPolicy(); refresh(); syncMixer()
    }

    private fun applyPolicy() {
        val p = prefs ?: return
        val precise = AudioModes.precise(p, path.state.value.route.kind); val soft = p.audio.mode == AudioMode.COMPATIBILITY
        if (precise == policy.precise && soft == policy.softwareFirst) return
        policy.precise = precise; val decoders = soft != policy.softwareFirst; policy.softwareFirst = soft
        // Only a file of more than 16 bits sounds different on the other path; everything else picks it up with the next song.
        val d = path.state.value.decoded
        if (decoders || bitsNow() > 16 && d != null) reopen()
    }
    private fun bitsNow(): Int { val g = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected } ?: return 16; return bitsOf(g.getTrackFormat(0)).let { b -> if (b == 16 && g.getTrackFormat(0).sampleMimeType == MimeTypes.AUDIO_ALAC) runCatching { AlacDecoder(g.getTrackFormat(0).initializationData[0]).bitDepth }.getOrDefault(16) else b } }

    /** Closes decoder and output and opens them again at the same place. Short gap; never during a party. */
    private fun reopen() {
        if (party() || player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED || player.mediaItemCount == 0) return
        NanaLog.d("audio", "output reopened: precise=${policy.precise} failed=${policy.failed}")
        val at = player.currentPosition; val i = player.currentMediaItemIndex
        player.stop(); player.seekTo(i, at); player.prepare()
    }
    fun recoverFrom(e: PlaybackException): Boolean {
        if (!policy.precise || policy.failed) return false
        if (e.errorCode != PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED && e.errorCode != PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED && !(e.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED && bitsNow() > 16)) return false
        NanaLog.d("audio", "precise output failed (${e.errorCodeName}); back to 16 bits")
        policy.failed = true; path.update { it.copy(fellBack = true) }; player.prepare()
        return true
    }

    // ---------------- bit-perfect USB (Android 14+) ----------------

    private var mixerDevice = 0
    private var asked: Pair<Int, TrackOut>? = null
    private fun syncMixer() {
        val s = path.state.value; val p = prefs ?: return
        val usb = s.route.kind == RouteKind.USB && UsbMixer.offers(context, s.route.id)
        val state = when {
            !usb -> { if (mixerDevice != 0) { UsbMixer.release(audio, mixerDevice); mixerDevice = 0 }; if (p.audio.bitPerfect) BitPerfect.UNSUPPORTED else if (s.route.kind == RouteKind.USB) BitPerfect.UNSUPPORTED else BitPerfect.OFF }
            !p.audio.bitPerfect -> { if (mixerDevice != 0) { UsbMixer.release(audio, mixerDevice); mixerDevice = 0; reopen() }; BitPerfect.AVAILABLE }
            party() || !s.processing.untouched -> { if (mixerDevice != 0) { UsbMixer.release(audio, mixerDevice); mixerDevice = 0; reopen() }; BitPerfect.FALLBACK }
            s.out == null -> BitPerfect.REQUESTED
            Build.VERSION.SDK_INT >= 34 -> when (UsbMixer.request(audio, s.route.id, s.out)) {
                // Asked once per output format: if Android dropped the request again, reopening forever would only cut the music.
                UsbMixer.Result.SET -> { mixerDevice = s.route.id; if (asked == s.route.id to s.out) BitPerfect.UNVERIFIED else { asked = s.route.id to s.out; reopen(); BitPerfect.REQUESTED } }
                UsbMixer.Result.ALREADY -> { mixerDevice = s.route.id; if (UsbMixer.confirmed(audio, s.route.id, s.out) && s.decoded?.rounded == false && s.decoded.pcmRate == s.out.sampleRate) BitPerfect.ACTIVE else BitPerfect.UNVERIFIED }
                UsbMixer.Result.NO_MATCH -> { if (mixerDevice != 0) { UsbMixer.release(audio, mixerDevice); mixerDevice = 0 }; BitPerfect.FALLBACK }
                UsbMixer.Result.REFUSED -> BitPerfect.FALLBACK
            }
            else -> BitPerfect.UNSUPPORTED
        }
        path.update { it.copy(bitPerfect = state) }
    }

    companion object {
        fun genreOf(tracks: Tracks): String? {
            for (g in tracks.groups) for (i in 0 until g.length) { val md = g.getTrackFormat(i).metadata ?: continue
                for (j in 0 until md.length()) { val v = when (val e = md.get(j)) { is TextInformationFrame -> if (e.id == "TCON") e.values.firstOrNull() else null; is VorbisComment -> if (e.key.equals("GENRE", true)) e.value else null; else -> null } ?: continue
                    return clean(v) ?: continue } }
            return null
        }
        /** ID3 may store "(17)" or "17" for Rock; those numbers are a fixed list. */
        fun clean(v: String): String? { val t = v.trim(); val n = Regex("^\\(?(\\d{1,3})\\)?$").find(t)?.groupValues?.get(1)?.toIntOrNull() ?: return t.replace(Regex("^\\(\\d{1,3}\\)"), "").takeIf { it.isNotBlank() }; return androidx.media3.extractor.metadata.id3.Id3Util.resolveV1Genre(n) }
        fun software(name: String): Boolean? = when { name.isEmpty() -> null; name == AlacMedia3Decoder.NAME || NanaRenderersFactory.isPlatformSoftware(name) -> true
            Build.VERSION.SDK_INT >= 29 -> runCatching { android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { it.name == name }?.isSoftwareOnly }.getOrNull(); else -> null }
    }
}
