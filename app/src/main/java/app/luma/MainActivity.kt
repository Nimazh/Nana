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
import app.luma.ui.theme.NanaTheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: LumaViewModel by viewModels()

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
        setContent { NanaTheme { LumaRoot(vm, actions) } }
    }

    override fun onStart() {
        super.onStart()
        vm.connectPlayer()
        vm.prefs.value?.let { vm.setAccess(computeAccess(it.permissionAsked)) }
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
