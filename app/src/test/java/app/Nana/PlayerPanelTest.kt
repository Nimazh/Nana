package app.Nana

import androidx.activity.BackEventCompat
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.ui.player.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One test per class: a song change with a stopped clock only reaches the first test of a process. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class PlayerPanelTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var k: PlayerKit
    private val m get() = MotionProbe.latest!!.get()!!
    private fun start(fa: Boolean = false, reduce: Boolean = false) { if (fa) RuntimeEnvironment.setQualifiers("+fa-ldrtl"); k = PlayerKit(compose); k.launch(reduce = reduce); k.stopClock() }
    private fun open() { k.tapMini(); k.frames(90); assertEquals(1f, m.progress.value, 0f); assertTrue(m.fullyOpen) }
    private fun end() { compose.mainClock.autoAdvance = true; k.scenario.close() }

    @Test fun panelsUnfoldFromTheirButtonsAndBackFoldsThemFirst() {
        start(); k.play("demo:low-tide-letters"); repeat(20) { Thread.sleep(20); k.frame() }; open(); val side = m.coverSide
        k.desc(R.string.cd_lyrics).performClick(); k.frames(90); assertEquals(PlayerPanel.LYRICS, m.panel)
        assertEquals("cover rests in the top bar", m.thumb.width, m.coverSide, 0.5f); assertEquals(m.thumb.center.y, m.coverY(), 0.5f)
        k.back(); k.frames(90); assertEquals(PlayerPanel.NONE, m.panel); assertEquals(side, m.coverSide, 0.5f); assertTrue(m.fullyOpen)
        k.desc(R.string.cd_queue).performClick(); k.frames(90); assertEquals(PlayerPanel.QUEUE, m.panel); compose.onAllNodesWithText(k.app.getString(R.string.queue_title)).onFirst().assertExists()
        k.back(); k.frames(90); assertEquals(PlayerPanel.NONE, m.panel); k.back(); k.frames(90); assertFalse(m.engaged); end()
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class PlayerPauseTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var k: PlayerKit
    private val m get() = MotionProbe.latest!!.get()!!
    private fun start(fa: Boolean = false, reduce: Boolean = false) { if (fa) RuntimeEnvironment.setQualifiers("+fa-ldrtl"); k = PlayerKit(compose); k.launch(reduce = reduce); k.stopClock() }
    private fun open() { k.tapMini(); k.frames(90); assertEquals(1f, m.progress.value, 0f); assertTrue(m.fullyOpen) }
    private fun end() { compose.mainClock.autoAdvance = true; k.scenario.close() }

    @Test fun pausingShrinksTheCoverAndPlayingBringsItBack() {
        start(); open(); val full = m.coverSide; k.play("demo:neon-orchard", false); k.frames(90); assertEquals(full * MotionSpec.PAUSED_COVER, m.coverSide, 0.5f)
        k.play("demo:neon-orchard", true); k.frames(90); assertEquals(full, m.coverSide, 0.5f); end()
    }
}
