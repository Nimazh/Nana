package app.Nana

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.LrcParser
import app.Nana.playback.PlaybackAnchor
import app.Nana.ui.glass.LocalReduceMotion
import app.Nana.ui.lyrics.*
import app.Nana.ui.theme.NanaTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The words on their own: following, reading on one's own, tapping, empty and plain lyrics, Persian. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class LyricsViewTest {
    @get:Rule val compose = createComposeRule()
    private val clock = MutableStateFlow(PlaybackAnchor())
    private val seeks = ArrayList<Long>()
    private fun now() = android.os.SystemClock.elapsedRealtime()
    private fun at(ms: Long, run: Boolean = false) { clock.value = PlaybackAnchor(ms, now(), 1f, run) }
    private fun frames(n: Int, each: () -> Unit = {}) = repeat(n) { compose.mainClock.advanceTimeByFrame(); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16)); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); each() }
    private val english = (0 until 40).joinToString("\n") { "[%02d:%02d.00]English line number %d%s".format(it * 4 / 60, it * 4 % 60, it, if (it % 5 == 3) " that is long enough to need a second row on this phone" else "") }
    private var ui by mutableStateOf<LyricsUi>(LyricsUi.Loading)

    private fun show(text: String?, offset: Int = 0, canSeek: Boolean = true, reduce: Boolean = false, scale: Float = 1f, height: Int = 400, empty: LyricsEmptyActions? = null) {
        ui = text?.let { LyricsUi.Ready(LrcParser.parse(it)!!) } ?: LyricsUi.None
        compose.setContent { NanaTheme { CompositionLocalProvider(LocalReduceMotion provides reduce) { Box(Modifier.size(342.dp, height.dp).background(Color(0xFF303030)).testTag("zone")) {
            LyricsView(ui, clock, offsetMs = offset, scale = scale, canSeek = canSeek, onSeek = { seeks += it; clock.value = clock.value.copy(positionMs = it, atMs = now()) }, empty = empty) } } } }
        compose.waitForIdle(); compose.mainClock.autoAdvance = false; frames(30)
    }
    private val current get() = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Current line")
    private fun currentText() = compose.onAllNodes(current, useUnmergedTree = false).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].first().text }
    /** Where the middle of a line rests, as a share of the lyrics area. */
    private fun place(text: String) = compose.onNodeWithText(text, substring = true).fetchSemanticsNode().boundsInRoot.center.y / 800f

    @Test fun theSungLineRestsAtTheReadingPosition() {
        at(20_500); show(english); assertEquals(listOf("English line number 5"), currentText()); assertTrue("${place("number 5")}", place("number 5") in 0.40f..0.45f)
        at(24_100); var calm = 0; var last = -1f; var n = 0; frames(60) { n++; val y = place("number 6"); if (kotlin.math.abs(y - last) > 0.0006f) calm = n; last = y }
        assertEquals(listOf("English line number 6"), currentText()); assertTrue("$last", last in 0.40f..0.45f); println("LYRICS next line: calm after ${calm * 16} ms at ${"%.3f".format(last)}"); assertTrue("$calm", calm * 16 in 200..520)
        at(32_500); frames(60); assertTrue("two rows are centred as one", place("number 8 that") in 0.40f..0.45f)
        at(156_100); frames(80); assertTrue("the last line gets there too", place("number 39") in 0.38f..0.46f); at(0); frames(90); assertTrue("back to the beginning", place("number 0") in 0.38f..0.46f)
    }

    @Test fun beforeTheFirstLineNothingIsSung() { at(100); show("[00:05.00]First\n[00:09.00]Second"); assertTrue(currentText().isEmpty()); assertTrue(place("First") in 0.38f..0.46f); at(5_000); frames(20); assertEquals(listOf("First"), currentText()); at(0); frames(20); assertTrue(currentText().isEmpty()) }

    @Test fun aNewLineTakesOverAnUnfinishedGlideWithoutAJump() {
        at(20_500); show(english); var y = place("number 8 that"); var worst = 0f
        repeat(4) { at(24_100L + it * 4_000); frames(5) { val z = place("number 8 that"); worst = maxOf(worst, kotlin.math.abs(z - y) * 400); y = z } }; frames(50)
        println("LYRICS four lines within 320 ms: largest step ${"%.1f".format(worst)} dp per frame"); assertTrue("$worst", worst < 45f); assertTrue(place("number 9") in 0.38f..0.46f)
    }

    @Test fun readingOnOnesOwnPausesFollowingAndReturnsAfterFourSeconds() {
        at(20_500, run = true); show(english); compose.onNodeWithText("Return to current line").assertDoesNotExist()
        compose.onNodeWithTag("zone").performTouchInput { down(center) }; repeat(12) { compose.onNodeWithTag("zone").performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, -40f)) }; frames(1) }
        frames(300); assertTrue("held still for five seconds: still the user's", place("number 9") < 0.6f); compose.onNodeWithTag("zone").performTouchInput { up() }; frames(20)
        val read = place("number 11"); frames(200); assertEquals("following waits", read, place("number 11"), 0.002f); compose.onNodeWithText("Return to current line").assertIsDisplayed()
        frames(90); val c = currentText().single(); assertTrue("$c ${place(c)}", place(c) in 0.36f..0.48f); frames(40); compose.onNodeWithText("Return to current line").assertDoesNotExist()
    }

    @Test fun whilePausedTheListIsNeverTakenAwayAndTheButtonReturns() {
        at(20_500); show(english); compose.onNodeWithTag("zone").performTouchInput { swipeUp(startY = 700f, endY = 100f, durationMillis = 200) }; frames(500)
        val gone = compose.onAllNodesWithText("English line number 5").fetchSemanticsNodes().isEmpty() || place("number 5") < 0.3f; assertTrue(gone)
        compose.onNodeWithText("Return to current line").performTouchInput { click() }; frames(90); assertTrue(place("number 5") in 0.40f..0.45f); compose.onNodeWithText("Return to current line").assertDoesNotExist()
    }

    @Test fun aTapGoesToTheLineWithTheOffsetAndKeepsThePause() {
        at(20_500); show(english, offset = 300); compose.onNodeWithText("English line number 7").performTouchInput { click() }; frames(6)
        assertEquals(listOf(28_300L), seeks); assertEquals(listOf("English line number 7"), currentText()); assertFalse(clock.value.advancing); frames(60); assertTrue(place("number 7") in 0.40f..0.45f)
    }

    @Test fun aPartyGuestCanReadButNotSeek() { at(20_500); show(english, canSeek = false); compose.onNodeWithText("English line number 6").assertHasNoClickAction(); compose.onNodeWithText("English line number 6").performTouchInput { click() }; frames(5); assertTrue(seeks.isEmpty()) }

    @Test fun aLineAndItsTranslationAreSungTogether() { at(5_200); show("[00:01.00]One\n[00:05.00]Night\n[00:05.00]شب\n[00:09.00]Three"); assertEquals(listOf("Night", "شب"), currentText()) }

    @Test fun missingLyricsExplainAndOfferHelp() {
        var a = 0; var f = 0; show(null, empty = LyricsEmptyActions({ a++ }, { f++ })); compose.onNodeWithText("No lyrics found").assertIsDisplayed(); compose.onNodeWithText("Attach lyrics file").performTouchInput { click() }; compose.onNodeWithText("Lyrics folder settings").performTouchInput { click() }; frames(3); assertEquals(1, a); assertEquals(1, f)
        ui = LyricsUi.Ready(LrcParser.parse(english)!!); frames(20); compose.onNodeWithText("No lyrics found").assertDoesNotExist(); ui = LyricsUi.Loading; frames(2); compose.onAllNodesWithText("English line", substring = true).assertCountEquals(0)
    }

    @Test fun plainTextOnlyScrolls() {
        at(9_000, run = true); show((0 until 30).joinToString("\n") { "بیت شمارهٔ $it" }); assertTrue(currentText().isEmpty()); compose.onNodeWithText("Lyrics · not synced").assertExists(); val y = place("بیت شمارهٔ 4"); frames(300); assertEquals(y, place("بیت شمارهٔ 4"), 0f)
        compose.onNodeWithText("بیت شمارهٔ 4").assertHasNoClickAction(); compose.onNodeWithTag("zone").performTouchInput { swipeUp() }; frames(300); compose.onNodeWithText("Return to current line").assertDoesNotExist()
    }

    @Test fun reducedMotionJumpsToTheLine() { at(20_500); show(english, reduce = true); at(24_100); frames(3); assertTrue(place("number 6") in 0.40f..0.45f) }

    /** Persian, English, numbers, diacritics, half-spaces, long strings and large text: laid out, not cut, on the right side. */
    @Test fun hardLinesAreLaidOutCompletely() {
        val l = listOf("شب‌های بی‌پایان، می‌روم تا سحر", "Hello, my friend (again)!", "گفتی: «Stay با من» تا ۱۴۰۵", "اَلْحَمْدُ لِلّٰهِ وَ بِسْمِهِ", "خیلی‌خیلی‌دورترازآنچه‌فکرمی‌کردیم‌ورفتیم‌تاته‌جهان‌بی‌هیچ‌توقفی", "Supercalifragilisticexpialidociousandthensomemorewithoutanybreak", "۱۲ ۳۴ ۵۶", "پژواکِ چشمِ گرگ‌ومیش")
        at(0); show(l.mapIndexed { i, s -> "[00:%02d.00]%s".format(i * 5, s) }.joinToString("\n"), scale = 1.25f, height = 800)
        val rtl = LyricsDirection.ofAll(l)
        for ((i, s) in l.withIndex()) { at(i * 5_000L + 10); frames(60); val out = ArrayList<androidx.compose.ui.text.TextLayoutResult>(); val n = compose.onNodeWithText(s); n.assertExists()
            n.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(out); val t = out.single()
            assertFalse("$s is cut", t.hasVisualOverflow); assertEquals(s, rtl[i], t.getParagraphDirection(0) == androidx.compose.ui.text.style.ResolvedTextDirection.Rtl)
            for (r in 0 until t.lineCount) { assertTrue(s, t.getLineLeft(r) >= -1f && t.getLineRight(r) <= t.size.width + 1f); if (rtl[i]) assertEquals("$s starts right", t.size.width.toFloat(), t.getLineRight(r), 2f) else assertEquals("$s starts left", 0f, t.getLineLeft(r), 2f) } }
    }
}
