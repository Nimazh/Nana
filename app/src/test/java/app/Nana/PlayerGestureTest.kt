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
        start(); open(); down(top.copy(y = 300f / 2)); repeat(14) { move(-10f) }
        assertEquals("the card stays on the edges", 0f, m.cardTop(), 0f); assertFalse(m.clips); assertTrue("${m.swing()}", m.swing() in 0.03f..MotionSpec.OVER_LIMIT); assertTrue("the surface follows a little", m.surfaceY() in -13f * 2..-4f * 2)
        up(); k.frames(60); assertEquals(0f, m.surfaceY(), 0.1f); assertTrue(m.fullyOpen)
        k.back(); k.frames(90)
        down(m.pill.center); repeat(4) { move(-10f) }; repeat(30) { move(12f) }; assertEquals(0f, m.p(), 0f); assertTrue("${m.dipY()}", m.dipY() in 6f..18f); up(); k.frames(90); assertFalse(m.engaged); end()
    }

    @Test fun openingBouncesOnceAndNeverShowsAGap() {
        start(); k.tapMini(); val size = ArrayList<Float>(); val rise = ArrayList<Float>(); var landedAt = -1
        for (i in 0 until 70) { k.frame(); if (m.landed && landedAt < 0) landedAt = i
            if (m.landed) { size += m.coverSide / m.cover.width; rise += -m.surfaceY() / 2f; assertEquals("no gap above", 0f, m.cardTop(), 0f); assertEquals("no gap below", m.root.height, m.cardBottom(), 0f); assertFalse(m.clips) } }
        val top = size.max(); val low = size.subList(size.indexOf(top), size.size).min(); val calm = landedAt + size.indexOfLast { kotlin.math.abs(it - 1f) > 0.002f } + 1
        println("MOTION open: cover peak ${"%.3f".format(top)}, then ${"%.4f".format(low)}, surface ${"%.1f".format(rise.max())} dp, calm after ${calm * 16} ms")
        assertTrue("$top", top in 1.03f..1.05f); assertTrue("$low", low in 0.99f..1f); assertTrue("${rise.max()}", rise.max() in 4f..8f); assertEquals(1f, size.last(), 0f); assertTrue("$calm", calm * 16 in 300..560); end()
    }

    @Test fun closingLandsSoftlyAndRebounds() {
        start(); open(); k.back(); val dip = ArrayList<Float>(); val squash = ArrayList<Float>(); var gone = -1; val pieces = app.Nana.ui.glass.GlassPieces(); val mood = app.Nana.ui.glass.GlassMood(); var merged = 0f
        for (i in 0 until 80) { k.frame(); dip += m.dipY() / 2f; squash += m.squashY(); if (m.dipY() > 1f) { m.fillGlass(pieces, mood); merged = maxOf(merged, mood.merge) }; if (!m.engaged && gone < 0) gone = i }
        assertEquals("the cover lands where it started", m.miniCover.center.y, m.coverY(), 0.5f)
        val calm = dip.indexOfLast { it > 0.25f } + 1
        println("MOTION close: dip ${"%.1f".format(dip.max())} dp, compression ${"%.1f".format((1 - squash.min()) * 100)} %, touches after ${dip.indexOfFirst { it > 0f } * 16} ms, calm after ${calm * 16} ms, handed over after ${gone * 16} ms, drop radius ${"%.0f".format(merged / 2)} dp")
        assertTrue("${dip.max()}", dip.max() in 4f..7f); assertTrue("${squash.min()}", 1f - squash.min() in 0.02f..0.04f); assertTrue("$calm", calm * 16 in 200..480); assertTrue(gone in 1..40)
        assertTrue("glass flows together on contact", merged > 30f); assertEquals(0f, m.dipY(), 0f); assertEquals(1f, m.squashY(), 0f); assertFalse(m.engaged); end()
    }

    /** Places are measured against the card itself: a press or a landing may not bend them. */
    @Test fun placesAreTheSameHoweverThePlayerWasOpened() {
        start(); open(); val a = listOf(m.cover, m.title, m.trackRow, m.thumb, m.seek); k.back(); k.frames(90)
        down(m.pill.center); k.frames(6); up(); k.frames(90); if (!m.engaged) { open() }; assertEquals(a, listOf(m.cover, m.title, m.trackRow, m.thumb, m.seek)); assertEquals(0f, (m.root.width / 2f - m.cover.center.x), 1f); end()
    }

    @Test fun theCapsuleGivesWayUnderTheFingerAtOnce() {
        start(); down(m.pill.center); k.frames(4); assertTrue("${m.squashY()}", m.squashY() < 0.985f); assertFalse(m.engaged)
        k.root.performTouchInput { cancel() }; k.frames(50); assertEquals(1f, m.squashY(), 0.001f); assertFalse(m.engaged); end()
    }

    @Test fun aTapOnTheClosingPlayerSendsItBackUp() {
        start(); open(); k.back(); k.frames(6); val p = m.progress.value; assertTrue("$p", p in 0.1f..0.9f)
        val o = Offset(m.root.width / 2f, (m.cardTop() + m.cardBottom()) / 2f); down(o); up(); k.frames(1); assertEquals("no jump", p, m.progress.value, 0.12f); k.frames(90); assertTrue(m.fullyOpen); end()
    }

    @Test fun anUpwardFlingReopensAPartlyClosedPlayer() {
        start(); open(); down(top); repeat(50) { move(16f) }; assertTrue(m.progress.value < MotionSpec.STAY_OPEN); repeat(5) { move(-50f) }; up(); k.frames(90); assertTrue(m.fullyOpen); end()
    }

    @Test fun rapidTapsAndBacksAlwaysEndInACleanState() {
        start(); val random = java.util.Random(7)
        repeat(30) { n -> if (n % 2 == 0) { if (m.engaged) { val o = Offset(m.root.width / 2f, (m.cardTop() + m.cardBottom()) / 2f); if (!m.landed) { down(o); up() } } else k.tapMini() } else k.back(); k.frames(1 + random.nextInt(9))
            assertTrue("${m.cardTop()}", m.cardTop() in 0f..m.root.height); assertTrue(m.p() in 0f..1f) }
        k.frames(120); assertTrue("${m.progress.value}", m.fullyOpen || !m.engaged && m.progress.value == 0f)
        if (m.engaged) { k.back(); k.frames(90) }; assertFalse(m.engaged); open(); end()
    }

    @Test fun theDockWorksAgainBeforeTheCapsuleHasSettled() {
        start(); open(); k.back(); while (m.progress.value > 0f) k.frame(); assertTrue(m.engaged)
        k.desc(R.string.nav_tracks).performTouchInput { click(center) }; k.frames(60); compose.onNode(hasContentDescription(k.app.getString(R.string.nav_tracks)) and isSelected()).assertExists(); assertFalse(m.engaged); end()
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

    @Test fun removeAnimationsSwitchesAtOnce() {
        android.provider.Settings.Global.putFloat(androidx.test.core.app.ApplicationProvider.getApplicationContext<NanaApplication>().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        start(); assertTrue(m.instant); k.tapMini(); k.frames(3); assertEquals(1f, m.progress.value, 0f); assertTrue(k.isOpen()); assertEquals(m.cover.width, m.coverSide, 0.01f); k.back(); k.frames(4); assertFalse(m.engaged); assertFalse(k.isOpen()); end()
    }

    @Test fun rightToLeftMirrorsPlacesButNotGestures() {
        start(fa = true); assertTrue(m.rtl); assertTrue("cover on the right", m.miniCover.center.x > m.root.width / 2); assertTrue(m.miniTitle.right < m.miniCover.left)
        open(); assertTrue("thumbnail beside the close button", m.thumb.center.x > m.root.width / 2); assertEquals("title keeps its starting edge", m.cover.right, m.title.right, 3f)
        down(top); repeat(80) { move(10f) }; repeat(12) { move(0f) }; up(); k.frames(90); assertFalse(m.engaged)
        down(m.pill.center); repeat(40) { move(-25f) }; repeat(12) { move(0f) }; up(); k.frames(90); assertTrue(m.fullyOpen); end()
    }
}
