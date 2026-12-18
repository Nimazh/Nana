package app.luma.perf

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Counters for recompositions and expensive work. Off in production; enabled by the perf harness tests
 * to compare builds structurally (they do not measure device frame time).
 */
object PerfTrace {
    @Volatile @JvmField var enabled = false
    private val counts = ConcurrentHashMap<String, AtomicInteger>()
    fun hit(name: String) { if (enabled) counts.getOrPut(name) { AtomicInteger() }.incrementAndGet() }
    fun count(name: String): Int = counts[name]?.get() ?: 0
    fun reset() = counts.clear()
}

@Composable
@androidx.compose.runtime.NonRestartableComposable
@androidx.compose.runtime.NonSkippableComposable
fun TraceRecompose(name: String) {
    if (PerfTrace.enabled) SideEffect { PerfTrace.hit(name) }
}
