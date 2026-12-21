package app.Nana.playback

import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/**
 * The player the MediaSession exposes. Wraps ExoPlayer so play/pause and skips can ramp the volume, whichever
 * controller sent them (app, notification, lock screen, headset). The output volume is the product of the fade
 * and the ReplayGain factor, so the two never fight. Ramps run on the player's own looper.
 */
@UnstableApi
class FadingPlayer(private val exo: ExoPlayer) : ForwardingPlayer(exo) {
    var fadePlayPause = false
    var fadeSkip = false
    var gain = 1f
        set(v) { field = v.coerceIn(0f, 1f); apply() }
    private var fade = 1f
    private val handler = Handler(exo.applicationLooper)
    private var ramp: Runnable? = null

    private fun apply() { exo.volume = (fade * gain).coerceIn(0f, 1f) }

    private fun cancelRamp() { ramp?.let(handler::removeCallbacks); ramp = null }

    /** Smooth (ease-in-out) ramp of the fade factor to [target] over [ms], then [then]. */
    fun rampTo(target: Float, ms: Long, then: (() -> Unit)? = null) {
        cancelRamp()
        val start = fade
        val t0 = SystemClock.uptimeMillis()
        val r = object : Runnable {
            override fun run() {
                val f = ((SystemClock.uptimeMillis() - t0).toFloat() / ms).coerceIn(0f, 1f)
                val eased = f * f * (3 - 2 * f)
                fade = start + (target - start) * eased
                apply()
                if (f < 1f) handler.postDelayed(this, 16) else { ramp = null; then?.invoke() }
            }
        }
        ramp = r
        handler.post(r)
    }

    override fun play() {
        if (fadePlayPause && !exo.isPlaying) {
            cancelRamp(); fade = 0f; apply(); super.play(); rampTo(1f, 350)
        } else { cancelRamp(); fade = 1f; apply(); super.play() }
    }

    override fun pause() {
        if (fadePlayPause && exo.isPlaying) rampTo(0f, 250) { super.pause(); fade = 1f; apply() }
        else { cancelRamp(); super.pause(); fade = 1f; apply() }
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) { if (playWhenReady) play() else pause() }

    /** Gentle fade then pause, used by the sleep timer whatever the fade setting is. */
    fun fadeOutAndPause(ms: Long = 3_000) { if (exo.isPlaying) rampTo(0f, ms) { super.pause(); fade = 1f; apply() } else super.pause() }

    private inline fun skip(crossinline action: () -> Unit) {
        if (fadeSkip && exo.isPlaying) rampTo(0f, 150) { action(); rampTo(1f, 300) } else action()
    }

    override fun seekToNext() = skip { super.seekToNext() }
    override fun seekToPrevious() = skip { super.seekToPrevious() }
    override fun seekToNextMediaItem() = skip { super.seekToNextMediaItem() }
    override fun seekToPreviousMediaItem() = skip { super.seekToPreviousMediaItem() }
    override fun seekToDefaultPosition(mediaItemIndex: Int) = skip { super.seekToDefaultPosition(mediaItemIndex) }

    fun cancelFades() { cancelRamp(); fade = 1f; apply() }
}
