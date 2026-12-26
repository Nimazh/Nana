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

/** Fingers, flings, interruptions and Back on the real activity. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class PlayerGestureTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var k: PlayerKit
    private val m get() = MotionProbe.latest!!.get()!!
    private fun start(fa: Boolean = false, reduce: Boolean = false) { if (fa) RuntimeEnvironment.setQualifiers("+fa-ldrtl"); k = PlayerKit(compose); k.launch(reduce = reduce); k.stopClock() }
    private fun open() { k.tapMini(); k.frames(90); assertEquals(1f, m.progress.value, 0f); assertTrue(m.fullyOpen) }
    private fun end() { compose.mainClock.autoAdvance = true; k.scenario.close() }
    private fun down(o: Offset) = k.root.performTouchInput { down(o) }
    private fun move(dy: Float, dx: Float = 0f) { k.root.performTouchInput { moveBy(Offset(dx, dy)) }; k.frame() }
    private fun up() { k.root.performTouchInput { up() }; k.apply() }
    private val top = Offset(390f, 60f)

    @Test fun draggingFollowsTheFingerOneToOneAndTheThresholdDecides() {
        start(); open()
        down(top); repeat(6) { move(10f) }; val p0 = m.progress.value; val y0 = m.cardTop()
        repeat(20) { move(10f) }
        assertEquals("card edge moves with the finger", 200f, m.cardTop() - y0, 1f); assertTrue(m.progress.value < p0)
        repeat(12) { move(0f) }; up(); k.frames(90)
        assertTrue("a slow short drag springs back", m.fullyOpen)
        down(top); repeat(70) { move(10f) }; assertTrue(m.progress.value < MotionSpec.STAY_OPEN); repeat(12) { move(0f) }; up(); k.frames(90)
        assertFalse("past the line it closes", m.engaged); assertFalse(k.isOpen()); end()
    }

    @Test fun aFlingClosesFromAnywhereAndStartsWithTheFingersSpeed() {
        start(); open()
        down(top); repeat(5) { move(80f) }; val before = m.progress.value; up(); k.frames(4)
        assertTrue("keeps going at once", m.progress.value < before - 0.02f)
        k.frames(80); assertFalse(m.engaged); end()
    }

    @Test fun touchingTheMovingPlayerStopsItWithoutAJump() {
        start(); k.tapMini(); k.frames(7); val p = m.progress.value; assertTrue("$p", p in 0.05f..0.95f)
        val speed = m.progress.velocity; assertTrue(speed > 0.5f)
        down(Offset(390f, m.cardTop() + 60f)); k.frames(4); assertEquals("held", m.progress.value, p, 0.06f)
        val held = m.progress.value; repeat(4) { move(-12f) }; assertTrue(m.progress.value > held); assertTrue(m.progress.value - held < 0.06f)
        up(); k.frames(90); assertTrue(m.fullyOpen); end()
    }

    @Test fun aTouchThatOnlyHoldsGoesOnWithTheOldSpeed() {
        start(); k.tapMini(); k.frames(6); val v = m.progress.velocity
        down(Offset(390f, m.cardTop() + 60f)); up(); k.frames(1); assertTrue("speed kept: $v → ${m.progress.velocity}", m.progress.velocity > v * 0.5f)
        k.frames(90); assertTrue(m.fullyOpen); end()
    }

    @Test fun backInterruptsOpeningAndCarriesTheSpeed() {
        start(); k.tapMini(); k.frames(6); val p = m.progress.value; k.back(); k.frames(2)
        assertEquals("no jump", p, m.progress.value, 0.2f); k.frames(90); assertFalse(m.engaged); end()
    }

    @Test fun draggingUpOpensFromTheCapsuleAndNotFromElsewhere() {
        start()
        down(Offset(390f, 700f)); repeat(12) { move(-20f) }; repeat(20) { move(20f) }; up(); k.frames(60); assertFalse("a list drag is a list drag", m.engaged)
        down(m.pill.center); repeat(10) { move(-30f) }; val y = m.cardTop(); repeat(5) { move(-30f) }; assertEquals(-150f, m.cardTop() - y, 1f)
        repeat(20) { move(-30f) }; repeat(12) { move(0f) }; up(); k.frames(90); assertTrue(m.fullyOpen); end()
    }

    @Test fun bothEndsResistLikeRubber() {
        start(); open(); down(top.copy(y = 100f)); repeat(9) { move(-10f) }
        assertEquals(1f, m.progress.value, 0f); assertTrue(m.pull.value in -72f * 2f..-10f); up(); k.frames(60); assertEquals(0f, m.pull.value, 0.6f); assertTrue(m.fullyOpen)
        k.back(); k.frames(90); val c = m.pill.center
        down(c); repeat(4) { move(-10f) }; repeat(30) { move(12f) }; assertEquals(0f, m.progress.value, 0f); assertTrue("${m.pull.value}", m.pull.value in 5f..52f); up(); k.frames(80); assertFalse(m.engaged); end()
    }

    @Test fun coverAndSeekBarKeepTheirOwnGestures() {
        start(); open()
        for (o in listOf(m.cover.center, m.seek.center)) { down(o); repeat(15) { move(20f) }; assertEquals(1f, m.progress.value, 0f); up(); k.frames(40); assertTrue(m.fullyOpen) }
        end()
    }

    @Test @Config(sdk = [34, 35]) fun theBackSwipePreviewsCancelsAndCloses() {
        start(); open()
        fun ev(p: Float) = BackEventCompat(10f, 600f, p, BackEventCompat.EDGE_LEFT)
        k.scenario.onActivity { it.onBackPressedDispatcher.dispatchOnBackStarted(ev(0f)); it.onBackPressedDispatcher.dispatchOnBackProgressed(ev(0.6f)) }; k.frames(3)
        assertTrue("${m.progress.value}", m.progress.value in 1f - MotionSpec.BACK_PREVIEW..0.9f); assertTrue(m.cardTop() > 100f)
        k.scenario.onActivity { it.onBackPressedDispatcher.dispatchOnBackCancelled() }; k.frames(90); assertTrue("cancel springs back", m.fullyOpen)
        k.scenario.onActivity { it.onBackPressedDispatcher.dispatchOnBackStarted(ev(0f)); it.onBackPressedDispatcher.dispatchOnBackProgressed(ev(0.8f)) }; k.frames(3); val p = m.progress.value
        k.back(); k.frames(1); assertEquals("goes on from the preview", p, m.progress.value, 0.12f); k.frames(90); assertFalse(m.engaged); end()
    }

    @Test fun reducedMotionIsAPlainShortFade() {
        start(reduce = true); k.tapMini(); k.frames(5); val p = m.progress.value; assertTrue("$p", p in 0.05f..0.98f); assertFalse("no window, no flight", m.clips); assertEquals(m.cover.width, m.coverSide, 0.01f)
        k.frames(10); assertEquals("done within about 150 ms", 1f, m.progress.value, 0f); k.back(); k.frames(14); assertFalse(m.engaged); end()
    }

    @Test fun rightToLeftMirrorsPlacesButNotGestures() {
        start(fa = true); assertTrue(m.rtl); assertTrue("cover on the right", m.miniCover.center.x > m.root.width / 2); assertTrue(m.miniTitle.right < m.miniCover.left)
        open(); assertTrue("thumbnail beside the close button", m.thumb.center.x > m.root.width / 2); assertEquals("title keeps its starting edge", m.cover.right, m.title.right, 3f)
        down(top); repeat(80) { move(10f) }; repeat(12) { move(0f) }; up(); k.frames(90); assertFalse(m.engaged)
        down(m.pill.center); repeat(40) { move(-25f) }; repeat(12) { move(0f) }; up(); k.frames(90); assertTrue(m.fullyOpen); end()
    }
}
