package app.luma

import android.content.Context
import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.luma.data.DemoLibrary
import app.luma.ui.components.*
import app.luma.ui.theme.NanaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Regression (0.5.1): the minimized inline mini-player must keep the song title visible, not an empty capsule. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-xxhdpi")
class MiniPlayerMinimizedTest {
    @get:Rule val compose = createComposeRule()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun titleStaysVisibleWhenMinimized() {
        val track = DemoLibrary.tracks(ctx).first()
        val dock = DockState().also { it.collapse() }
        compose.setContent {
            NanaTheme {
                AppChrome(Tab.LIBRARY, {}, track, true, {}, {}, dockState = remember { dock }, reduceMotion = false) { }
            }
        }
        compose.waitForIdle()

        val title = compose.onNodeWithText(track.title, useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        val home = compose.onNodeWithContentDescription("Show tabs. Current: My Music", substring = true, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val search = compose.onNodeWithContentDescription("Search", useUnmergedTree = true).getUnclippedBoundsInRoot()
        // The title sits inline between the minimized tab and the search circle, on the same row, with real width.
        assertTrue("title width ${title.right - title.left}", title.right - title.left > 24.dp)
        assertTrue("title starts after the tab", title.left >= home.right)
        assertTrue("title ends before search", title.right <= search.left)
        val titleMid = (title.top + title.bottom) / 2
        assertTrue("title on the dock row", titleMid > search.top && titleMid < search.bottom)
        // Actually drawn, not faded out: count light text pixels inside the title's bounds.
        val file = java.io.File("build/outputs/roborazzi/_minimized_title_check.png")
        compose.onRoot().captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val img = android.graphics.BitmapFactory.decodeFile(file.absolutePath)
        val d = ctx.resources.displayMetrics.density
        var light = 0
        for (y in (title.top.value * d).toInt() until (title.bottom.value * d).toInt().coerceAtMost(img.height))
            for (x in (title.left.value * d).toInt() until (title.right.value * d).toInt().coerceAtMost(img.width)) {
                val c = img.getPixel(x, y)
                if (((c shr 16) and 255) > 200 && ((c shr 8) and 255) > 200 && (c and 255) > 200) light++
            }
        assertTrue("title pixels drawn: $light", light > 40)
    }
}
