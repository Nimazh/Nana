package app.Nana

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.DemoLibrary
import app.Nana.ui.screens.SpinningRecordPreview
import app.Nana.ui.theme.NanaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Frame-by-frame recording of the in-app Compose preview running the reference sequence (not the launcher widget). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-mdpi")
class WidgetPreviewRecordingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun recordReferenceSequence() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val t = DemoLibrary.tracks(ctx).first { it.id == "demo:low-tide-letters" }
        compose.mainClock.autoAdvance = false
        val demo = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent { NanaTheme { Box(Modifier.background(Color.White).padding(12.dp)) {
            SpinningRecordPreview(t, playing = false, positionMs = 76_000, durationMs = 146_000, dark = false, spin = true, coverMotion = true,
                modifier = Modifier.size(240.dp), demo = demo.value)
        } } }
        // Let the cover load first, then start the reference sequence exactly at frame 0.
        repeat(20) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(20) }
        compose.runOnIdle { demo.value = true }
        compose.mainClock.advanceTimeByFrame()
        var i = 0
        while (i <= 186) {
            compose.onRoot().captureRoboImage("build/outputs/preview-motion/f%03d.png".format(i))
            compose.mainClock.advanceTimeBy(33, ignoreFrameDuration = true); i++
        }
    }
}
