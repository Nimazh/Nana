package app.Nana.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Sleep timer shared by the UI and the playback service (same process). The service does the pausing. */
data class SleepState(val endsAtElapsed: Long? = null, val endOfTrack: Boolean = false, val minutes: Int = 0)

class SleepTimer(private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    private val _state = MutableStateFlow<SleepState?>(null)
    val state: StateFlow<SleepState?> = _state

    fun start(minutes: Int) { _state.value = SleepState(endsAtElapsed = clock() + minutes.coerceIn(1, 240) * 60_000L, minutes = minutes) }
    fun endOfTrack() { _state.value = SleepState(endOfTrack = true) }
    fun cancel() { _state.value = null }
    fun remainingMs(): Long? = _state.value?.endsAtElapsed?.let { (it - clock()).coerceAtLeast(0) }
    fun now(): Long = clock()

    companion object { val Choices = listOf(5, 10, 15, 20, 30, 45, 60, 90, 120) }
}
