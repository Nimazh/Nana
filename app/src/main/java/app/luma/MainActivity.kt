package app.luma

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.luma.data.MusicAccess
import app.luma.ui.ActivityActions
import app.luma.ui.LumaRoot
import app.luma.ui.LumaViewModel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: LumaViewModel by viewModels()
    private val refreshRate by lazy { app.luma.perf.RefreshRateBooster(this) }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { vm.onPermissionResult() }
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importFiles(uris)
    }
    private val lyricsLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::attachLyrics) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        benchmarkSetup(intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.prefs.filterNotNull().collect { vm.setAccess(computeAccess(it.permissionAsked)) }
            }
        }
        val actions = ActivityActions(
            requestAccess = { permissionLauncher.launch(vm.permission) },
            importFiles = { importLauncher.launch(arrayOf("audio/*")) },
            pickLyrics = { lyricsLauncher.launch(arrayOf("*/*")) },
            openAppSettings = {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            },
        )
        setContent { LumaRoot(vm, actions) }
    }

    /**
     * Benchmark builds only: `nana.glass` (on/off) sets the glass preference, `nana.skipOnboarding` opens the demo
     * library and `nana.syntheticTracks` (e.g. 320) fills the library with that many playable demo-backed tracks, so Macrobenchmark can compare both rendering paths on identical journeys. No effect in debug/release.
     */
    private fun benchmarkSetup(i: Intent?) {
        if (BuildConfig.BUILD_TYPE != "benchmark" || i == null) return
        val prefs = (application as LumaApplication).container.prefs
        lifecycleScope.launch {
            i.getStringExtra("nana.glass")?.let { prefs.setGlassBlur(it == "on") }
            if (i.getBooleanExtra("nana.skipOnboarding", false)) prefs.finishOnboarding(permissionAsked = false)
            // A large library for the fling journey without needing the tester's own music (benchmark builds only).
            val n = i.getIntExtra("nana.syntheticTracks", 0)
            if (n > 0) {
                val c = (application as LumaApplication).container
                val demo = c.repository.demoTracks
                c.repository.replaceDeviceTracks((0 until n).map { k ->
                    val d = demo[k % demo.size]
                    app.luma.data.db.TrackEntity("ms:bench$k", d.uri, d.title + " " + (k + 1), d.artist, d.album + " " + (k / 12 + 1),
                        "ms-album:bench" + (k / 12), d.durationMs, "device", System.currentTimeMillis() - k * 60_000L, null)
                })
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.connectPlayer()
        vm.prefs.value?.let { vm.setAccess(computeAccess(it.permissionAsked)) }
    }

    /** Any touch asks for the display's highest refresh rate for the next 2.5 s (Android 11+). */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        refreshRate.onInteraction()
        return super.dispatchTouchEvent(ev)
    }

    override fun onPause() {
        refreshRate.stop()
        super.onPause()
    }

    override fun onStop() {
        vm.disconnectPlayer()
        super.onStop()
    }

    private fun computeAccess(asked: Boolean): MusicAccess {
        val p = vm.permission
        return when {
            ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED -> MusicAccess.GRANTED
            !asked -> MusicAccess.NOT_ASKED
            shouldShowRequestPermissionRationale(p) -> MusicAccess.DENIED
            else -> MusicAccess.DENIED_PERMANENTLY
        }
    }
}
