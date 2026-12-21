package app.Nana

import android.content.ComponentName
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.playback.PlaybackService
import app.Nana.profile.AvatarChoice
import app.Nana.profile.ProfileStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** The real activity: tab swipes, tab taps, scroll restoration, and the Profile → picker → Save flow. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.Config(qualifiers = "w390dp-h844dp-xxhdpi")
class NavigationGestureTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun launchDemo(): ActivityScenario<MainActivity> {
        val app = ApplicationProvider.getApplicationContext<NanaApplication>()
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val s = ActivityScenario.launch(MainActivity::class.java)
        // First run shows onboarding; later tests in the same process start on Home (settings persist per process).
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Explore the demo first").fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodesWithText("Recently Added").fetchSemanticsNodes().isNotEmpty() }
        if (compose.onAllNodesWithText("Explore the demo first").fetchSemanticsNodes().isNotEmpty())
            compose.onNodeWithText("Explore the demo first").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Recently Added"), 10_000)
        return s
    }

    private fun selected(label: String) = compose.onNode(hasContentDescription(label) and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))

    @Test fun swipeBetweenTabsAndKeepEachTabsState() {
        val s = launchDemo()
        // Swipe left on Home content → Tracks (pager), and the dock follows.
        // (The "Recently Added" card is Home's own feature carousel, which keeps its swipes; swipe on the header row.)
        val headerY = compose.onAllNodesWithContentDescription("Search").fetchSemanticsNodes().minOf { it.boundsInRoot.center.y }
        compose.onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width * 0.7f, headerY), androidx.compose.ui.geometry.Offset(width * 0.05f, headerY), 250) }
        compose.waitUntilAtLeastOneExists(hasText("Play all"), 10_000)
        selected("Tracks").assertExists()
        // Swipe left again → My Music; right twice → Home. No looping past the ends.
        val rowY = compose.onAllNodesWithText("Low Tide Letters").fetchSemanticsNodes().first().boundsInRoot.center.y
        // (Start left of the fast-scroll strip at the right edge, which owns its own drags.)
        compose.onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width * 0.72f, rowY), androidx.compose.ui.geometry.Offset(width * 0.04f, rowY), 250) }
        compose.waitForIdle()
        compose.waitUntilAtLeastOneExists(hasText("You're browsing the demo library"), 10_000)
        selected("My Music").assertExists()
        compose.onNodeWithContentDescription("Home").performClick()     // a tap scrolls the pager too
        compose.waitUntilAtLeastOneExists(hasText("Recently Added"), 10_000)
        selected("Home").assertExists()
        compose.onNodeWithText("Recently Added").performTouchInput { swipeRight(startX = right * 0.1f, endX = right * 0.9f, durationMillis = 250) }
        compose.waitForIdle()
        selected("Home").assertExists()
        // Back from a tab returns Home without extra history: Tracks → Back → Home.
        compose.onNodeWithContentDescription("Tracks").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Play all"), 10_000)
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntilAtLeastOneExists(hasText("Recently Added"), 10_000)
        selected("Home").assertExists()
        s.close()
    }

    @Test fun profileFromHomeAvatarPicksAvatarAndPersists() {
        val s = launchDemo()
        compose.onAllNodesWithContentDescription("Profile").onFirst().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Change picture"), 10_000)
        val context = ApplicationProvider.getApplicationContext<NanaApplication>()
        val google = context.getString(R.string.profile_sign_in_google)
        val unavailable = context.getString(R.string.profile_auth_unconfigured)
        val ready = listOf("google_app_id", "default_web_client_id").all { name ->
            val id = context.resources.getIdentifier(name, "string", context.packageName)
            id != 0 && context.getString(id).isNotBlank()
        }
        if (ready) {
            compose.onNodeWithContentDescription(google).performScrollTo().assertIsDisplayed().assertHasClickAction()
            compose.onNodeWithText(unavailable).assertDoesNotExist()
        } else {
            compose.onNodeWithText(unavailable).performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription(google).assertDoesNotExist()
        }
        compose.onNodeWithText("Change picture").performScrollTo()
        compose.onNodeWithText("Change picture").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Moon"), 10_000)
        listOf("Rubber Duck", "Moon", "Vinyl", "Red Collar", "Space Cat", "Pink Van", "Yawning Cat", "Coffee Bird", "Black Cat", "Paws", "Mystery Box", "Soda Cat")
            .forEach { compose.onNodeWithContentDescription(it).assertExists() }
        compose.onNodeWithContentDescription("Moon").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        val app = ApplicationProvider.getApplicationContext<NanaApplication>()
        var saved: AvatarChoice? = null
        compose.waitUntil(5_000) { saved = runBlocking(kotlinx.coroutines.Dispatchers.IO) { app.container.profiles.read(ProfileStore.GUEST).avatar }; saved != null }
        assertEquals(AvatarChoice.Preset("nana_pfp_02"), saved)
        s.close()
    }
}
