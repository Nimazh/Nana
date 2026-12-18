package app.luma

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import android.content.ComponentName
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.luma.playback.PlaybackService
import org.robolectric.Shadows.shadowOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.Config(qualifiers = "w390dp-h844dp-xxhdpi")
class AppSmokeTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun firstLaunchExplainsAccessThenOpensDemoHome() {
        // Robolectric cannot host the media session over a binder; the controller simply stays disconnected.
        val app = ApplicationProvider.getApplicationContext<LumaApplication>()
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("Your music, in a quiet room."), 10_000)
        compose.onNodeWithText("Allow access to music").assertExists()
        compose.onNodeWithText("Import files").assertExists()
        compose.onNodeWithText("Explore the demo first").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Recently Added"), 10_000)
        compose.onNodeWithText("From the demo library").assertExists()
        compose.onNodeWithContentDescription("My Music").performClick()
        compose.waitUntilAtLeastOneExists(hasText("You're browsing the demo library"), 10_000)
        compose.onAllNodesWithText("Tidelines").onFirst().assertExists()
        // Every song lives in the Tracks tab, sorted off the main thread.
        compose.onNodeWithContentDescription("Tracks").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Low Tide Letters"), 10_000)
        compose.onNodeWithText("Play all").assertExists()
        scenario.close()
    }
}
