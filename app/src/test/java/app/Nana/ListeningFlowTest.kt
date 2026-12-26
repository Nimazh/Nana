package app.Nana

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.listening.IntervalEntity
import app.Nana.listening.ListenedTrackEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/** The new screens reached the way a user reaches them, in the real activity with its real view models and databases. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class ListeningFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var k: PlayerKit
    private fun s(r: Int, vararg a: Any) = k.app.getString(r, *a)
    private fun wait(text: String) = try { compose.waitUntil(15_000) { k.apply(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() } } catch (e: ComposeTimeoutException) { throw AssertionError("'$text' missing; on screen: " + compose.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().take(40).joinToString { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString("/") { it.text } }, e) }

    @Test fun fromHomeToTheDashboardAndIntoTheSignalPath() {
        k = PlayerKit(compose); k.launch(id = "demo:low-tide-letters")
        wait(s(R.string.la_today)); compose.onNodeWithText(s(R.string.la_home_first)).assertExists()
        runBlocking { val dao = k.app.container.listening.dao; val zone = ZoneId.systemDefault(); val t = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli(); dao.putTrack(ListenedTrackEntity("demo:shab", "شب‌های بی‌پایان", "Nava Rahimi", "شب", "x", "", 60_000, t)); dao.put(IntervalEntity("i", "s", "p", "demo:shab", t, t + 42 * 60_000L, 42 * 60_000L, LocalDate.now().toEpochDay().toInt(), 0, zone.id, 1f, 7, "FLAC", "HI_RES", 96_000, "USB")) }
        wait("42m"); compose.onNodeWithText("42m").performClick(); wait(s(R.string.la_goal_share, 70, "1h")); compose.onNodeWithText(s(R.string.la_goal_left, "18m")).assertExists()
        compose.onNodeWithText(s(R.string.la_p_week)).performClick(); compose.waitForIdle(); compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Nava Rahimi")); compose.onAllNodesWithText("شب‌های بی‌پایان").onFirst().assertExists()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(s(R.string.la_records))); compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0); compose.onNodeWithContentDescription(s(R.string.la_settings)).performClick(); wait(s(R.string.la_set_private)); k.back(); wait(s(R.string.la_p_week)); k.back(); wait(s(R.string.la_today))
        // The badge names what the file is, and opens the path.
        k.tapMini(); compose.waitUntil(15_000) { k.apply(); compose.onAllNodes(hasContentDescription("Opus", substring = true)).fetchSemanticsNodes().isNotEmpty() }; compose.onNode(hasContentDescription("Opus", substring = true)).performClick(); wait(s(R.string.aq_source)); compose.onNodeWithText("48 kHz").assertExists(); compose.onNodeWithText(s(R.string.aq_waiting)).assertExists(); k.scenario.close()
    }
}

/** One test per class: a later test in the same process misses state changes in this environment. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class AudioFilterFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var k: PlayerKit
    private fun s(r: Int, vararg a: Any) = k.app.getString(r, *a)
    private fun wait(text: String) = try { compose.waitUntil(15_000) { k.apply(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() } } catch (e: ComposeTimeoutException) { throw AssertionError("'$text' missing; on screen: " + compose.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().take(40).joinToString { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString("/") { it.text } }, e) }

    @Test fun theLibraryCanBeFilteredByWhatFilesContain() {
        k = PlayerKit(compose); k.launch(tab = R.string.nav_tracks); compose.onNodeWithContentDescription(s(R.string.aq_filter)).performClick(); wait(s(R.string.aq_f_kind)); compose.waitUntil(15_000) { k.apply(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); k.app.container.audioInfo.all.value.size >= 7 }
        compose.onNodeWithText(s(R.string.aq_lossy)).performClick(); wait(s(R.string.aq_show_n, 7)); compose.onNodeWithText(s(R.string.aq_lossy)).performClick(); compose.onNodeWithText(s(R.string.aq_lossless)).performClick(); wait(s(R.string.aq_show_n, 0)); assertTrue(true); k.scenario.close()
    }
}
