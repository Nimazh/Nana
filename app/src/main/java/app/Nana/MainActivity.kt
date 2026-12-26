package app.Nana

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
import app.Nana.R
import app.Nana.data.MusicAccess
import app.Nana.ui.ActivityActions
import app.Nana.ui.NanaRoot
import app.Nana.ui.NanaViewModel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: NanaViewModel by viewModels()
    private val refreshRate by lazy { app.Nana.perf.RefreshRateBooster(this) }
    private val frames by lazy { app.Nana.perf.FrameWatch(this) }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { vm.onPermissionResult() }
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importFiles(uris)
    }
    private val lyricsLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::attachLyrics) }
    private val lyricsFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::setLyricsFolder) }
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let(vm::exportBackup) }
    private val importBackupLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importBackup) }
    // Android Photo Picker (no storage permission); the document picker where the Photo Picker isn't available.
    private val profilePhotoLauncher = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(vm::importProfilePhoto) }
    private val profileDocLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importProfilePhoto) }
    private val systemEqLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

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
            pickLyricsFolder = { lyricsFolderLauncher.launch(null) },
            pickProfilePhoto = {
                if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this))
                    profilePhotoLauncher.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                else profileDocLauncher.launch(arrayOf("image/*"))
            },
            // Credential Manager needs an Activity context; it only runs when the user taps.
            signIn = { vm.signIn(this) },
            signOut = { vm.signOut(this) },
            switchAccount = { vm.switchAccount(this) },
            exportBackup = { exportLauncher.launch("nana-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()) + ".json") },
            importBackup = { importBackupLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
            shareLog = { shareLog() },
            shareText = { text ->
                runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)) }
            },
            openUrl = { url -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } },
            openSystemEq = { session -> runCatching { systemEqLauncher.launch(app.Nana.playback.AudioEffects.panelIntent(session, packageName)) } },
        )
        setContent { NanaRoot(vm, actions) }
        handleWidgetIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetIntent(intent)
    }

    /** The home-screen widget opens Nana on Now Playing (single task, singleTop). */
    private fun handleWidgetIntent(i: Intent?) {
        if (i?.getBooleanExtra(app.Nana.widget.WidgetIntents.EXTRA_OPEN_NOW_PLAYING, false) == true) {
            i.removeExtra(app.Nana.widget.WidgetIntents.EXTRA_OPEN_NOW_PLAYING)
            vm.requestNowPlaying()
        }
    }

    /**
     * Benchmark builds only: `nana.glass` (on/off) sets the glass preference, `nana.skipOnboarding` opens the demo
     * library and `nana.syntheticTracks` (e.g. 320) fills the library with that many playable demo-backed tracks, so Macrobenchmark can compare both rendering paths on identical journeys. No effect in debug/release.
     */
    private fun benchmarkSetup(i: Intent?) {
        if (BuildConfig.BUILD_TYPE != "benchmark" || i == null) return
        val prefs = (application as NanaApplication).container.prefs
        lifecycleScope.launch {
            i.getStringExtra("nana.glass")?.let { prefs.setGlassBlur(it == "on") }
            if (i.getBooleanExtra("nana.skipOnboarding", false)) prefs.finishOnboarding(permissionAsked = false)
            // A large library for the fling journey without needing the tester's own music (benchmark builds only).
            val n = i.getIntExtra("nana.syntheticTracks", 0)
            if (n == 0 && i.hasExtra("nana.syntheticTracks")) (application as NanaApplication).container.repository.replaceDeviceTracks(emptyList())
            if (n > 0) {
                val c = (application as NanaApplication).container
                val demo = c.repository.demoTracks
                c.repository.replaceDeviceTracks((0 until n).map { k ->
                    val d = demo[k % demo.size]
                    app.Nana.data.db.TrackEntity("ms:bench$k", d.uri, d.title + " " + (k + 1), d.artist, d.album + " " + (k / 12 + 1),
                        "ms-album:bench" + (k / 12), d.durationMs, "device", System.currentTimeMillis() - k * 60_000L, null)
                })
            }
        }
    }

    /** The user chose to share: one text file with crash reports and the debug log, through the share sheet. */
    private fun shareLog() {
        lifecycleScope.launch {
            val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.Nana.diag.NanaLog.bundle(this@MainActivity) }
            val uri = androidx.core.content.FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, "Nana log").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { startActivity(Intent.createChooser(send, getString(R.string.share_log))) }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.connectPlayer()
        vm.prefs.value?.let { vm.setAccess(computeAccess(it.permissionAsked)) }
    }

    override fun onResume() {
        super.onResume()
        refreshRate.start(); frames.start()
    }

    override fun onPause() {
        refreshRate.stop(); frames.stop()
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
