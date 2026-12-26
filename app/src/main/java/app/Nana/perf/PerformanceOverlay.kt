package app.Nana.perf

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.metrics.performance.JankStats
import androidx.metrics.performance.PerformanceMetricsState
import app.Nana.R
import app.Nana.ui.NanaViewModel
import app.Nana.ui.components.DockState
import app.Nana.ui.theme.LocalPalette
import java.util.Locale
import kotlinx.coroutines.delay

/** Frames and janky frames per UI state (screen · dock · Now Playing). Written from JankStats on the main thread. */
private class JankTally {
    val counts = LinkedHashMap<String, IntArray>()  // [frames, janky]
    fun add(key: String, jank: Boolean) { val c = counts.getOrPut(key) { IntArray(2) }; c[0]++; if (jank) c[1]++ }
}

/**
 * Labels the current UI state for JankStats. When the overlay is off no JankStats exists, the holder's state is null
 * and these calls are no-ops.
 */
@Composable
fun PerfStates(vm: NanaViewModel, dock: DockState) {
    val view = LocalView.current
    val screen = vm.stack.lastOrNull()?.javaClass?.simpleName ?: "Home"
    val np = vm.nowPlayingOpen
    val collapsed = dock.collapsed
    LaunchedEffect(screen, np, collapsed) {
        val state = PerformanceMetricsState.getHolderForHierarchy(view).state ?: return@LaunchedEffect
        state.putState("screen", if (np) "NowPlaying" else screen)
        state.putState("dock", if (collapsed) "minimized" else "expanded")
    }
}

/**
 * Hidden Performance overlay (Settings > About, tap the version seven times). Shows the display's current refresh
 * rate and jank counts per screen and dock state from androidx.metrics JankStats. Created only while visible.
 */
@Composable
fun PerformanceOverlay(vm: NanaViewModel, onShare: (String) -> Unit = {}, onClose: () -> Unit) {
    val view = LocalView.current
    val p = LocalPalette.current
    val tally = remember { JankTally() }
    var rows by remember { mutableStateOf(emptyList<Triple<String, Int, Int>>()) }
    var hz by remember { mutableFloatStateOf(currentRefreshRate(view)) }
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val stats = window?.let { w -> JankStats.createAndTrack(w) { frame ->
            val states = frame.states.joinToString(" · ") { it.value }.ifBlank { "app" }
            tally.add(states, frame.isJank)
        } }
        val dm = view.context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) {}
            override fun onDisplayRemoved(id: Int) {}
            override fun onDisplayChanged(id: Int) { hz = currentRefreshRate(view) }
        }
        dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        onDispose { stats?.isTrackingEnabled = false; dm.unregisterDisplayListener(listener) }
    }
    // Publish twice a second, so the overlay itself doesn't recompose every frame.
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            rows = tally.counts.entries.map { Triple(it.key, it.value[0], it.value[1]) }.sortedByDescending { it.second }.take(8)
        }
    }
    Box(Modifier.fillMaxSize().statusBarsPadding().padding(8.dp), contentAlignment = Alignment.TopEnd) {
        Column(Modifier.widthIn(max = 300.dp).background(Color(0xE6000000), RoundedCornerShape(12.dp)).padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.perf_title) + " · " + stringResource(R.string.perf_display, String.format(Locale.ROOT, "%.0f", hz)),
                    style = MaterialTheme.typography.labelLarge, color = Color.White, modifier = Modifier.weight(1f))
                val closeLabel = stringResource(R.string.perf_close)
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = closeLabel },
                    contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Close, null, tint = Color.White) }
            }
            if (rows.isEmpty()) Text(stringResource(R.string.perf_none), style = MaterialTheme.typography.bodySmall, color = Color(0xFFBDBDBD))
            rows.forEach { (k, n, j) ->
                Text(stringResource(R.string.perf_row, k, n, j, String.format(Locale.ROOT, "%.1f", if (n == 0) 0f else 100f * j / n)),
                    style = MaterialTheme.typography.bodySmall, color = if (n > 0 && j * 100 > n * 5) p.accent else Color.White)
            }
            FrameWatch.journeys.toSortedMap().forEach { (k, j) ->
                Text("$k  P50 ${"%.1f".format(Locale.ROOT, j.total.percentile(50f))}  P95 ${"%.1f".format(Locale.ROOT, j.total.percentile(95f))}  P99 ${"%.1f".format(Locale.ROOT, j.total.percentile(99f))} ms  late ${j.total.late}/${j.total.frames}".also { rows.size },
                    style = MaterialTheme.typography.bodySmall, color = Color.White)
            }
            Text(stringResource(R.string.perf_share), style = MaterialTheme.typography.labelLarge, color = p.accent,
                modifier = Modifier.heightIn(min = 48.dp).wrapContentHeight().clickable(role = Role.Button) { onShare(FrameWatch.report()) })
            Text(stringResource(R.string.perf_reset), style = MaterialTheme.typography.labelLarge, color = p.accent,
                modifier = Modifier.heightIn(min = 48.dp).wrapContentHeight().clickable(role = Role.Button) { tally.counts.clear(); FrameWatch.journeys.clear(); rows = emptyList() })
        }
    }
}

private fun currentRefreshRate(view: View): Float =
    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) view.display?.refreshRate else null)
        ?: @Suppress("DEPRECATION") (view.context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.refreshRate

/**
 * Asks for the display's highest refresh rate at the current resolution for as long as Nana is in front. It used to ask on
 * the first touch, which switched the panel's mode in the first frames of the very gesture that needed them. One steady
 * request avoids that. It is only a preference: the user's own display setting, battery saver and thermal limits still
 * win, and Nana draws no frames while nothing moves. With battery saver on, nothing is asked for at all.
 */
class RefreshRateBooster(private val activity: Activity) {
    private val highMode: Int? by lazy {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@lazy null
        val display = runCatching { activity.display }.getOrNull() ?: return@lazy null
        val now = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return@lazy null
        if (best.refreshRate <= 61f) null else best.modeId
    }

    fun start() { if (activity.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode != true) highMode?.let(::set) }
    fun stop() = set(0)

    private fun set(modeId: Int) {
        val w = activity.window ?: return
        val lp = w.attributes
        if (lp.preferredDisplayModeId == modeId) return
        lp.preferredDisplayModeId = modeId
        w.attributes = lp
    }
}
