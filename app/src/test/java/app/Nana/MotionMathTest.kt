package app.Nana

import androidx.compose.animation.core.FloatSpringSpec
import app.Nana.ui.components.LensMath
import app.Nana.ui.glass.GlassTier
import app.Nana.ui.player.*
import org.junit.Assert.*
import org.junit.Test

/** The motion's rules as plain numbers. */
class MotionMathTest {
    private val steps = (0..200).map { it / 200f }

    @Test fun everyPartKeepsToItsWindow() {
        assertEquals(0f, MotionMath.solid(0.15f), 0f); assertEquals(1f, MotionMath.solid(0.60f), 0f)
        assertEquals(1f, MotionMath.miniControls(0f), 0f); assertEquals(0f, MotionMath.miniControls(0.20f), 0f)
        assertEquals(0.94f, MotionMath.depth(1f), 1e-4f); assertEquals(0.30f, MotionMath.scrim(1f), 1e-4f)
        // The dock sinks first and fades after that.
        assertTrue(MotionMath.dockSink(0.16f) > 0.4f && MotionMath.dockFade(0.16f) == 1f); assertEquals(0f, MotionMath.dockFade(0.38f), 1e-4f)
        assertEquals(0f, MotionMath.drop(0f), 0f); assertTrue(MotionMath.drop(0.1f) > 0.95f); assertEquals(0f, MotionMath.drop(0.40f), 1e-4f)
    }

    @Test fun controlsArriveOneAfterAnotherBetweenHalfAndFull() {
        for (g in 0 until MotionMath.GROUPS) { assertEquals(0f, MotionMath.group(g, 0.5f), 0f); assertEquals(1f, MotionMath.group(g, 1f), 1e-4f) }
        for (p in steps) for (g in 1 until MotionMath.GROUPS) assertTrue(MotionMath.group(g, p) <= MotionMath.group(g - 1, p))
        // 25 ms apart at the opening spring's own speed, averaged over the window.
        val s = FloatSpringSpec(MotionSpec.OPEN_DAMPING, MotionSpec.OPEN_STIFFNESS, 0.0005f)
        fun reach(p: Float) = generateSequence(0L) { it + 250_000L }.first { s.getValueFromNanos(it, 0f, 1f, 0f) >= p } / 1e6
        val starts = (0 until MotionMath.GROUPS).map { reach(MotionMath.ARRIVALS[it]) }; val gap = (starts.last() - starts.first()) / (MotionMath.GROUPS - 1)
        println("MOTION stagger starts ${starts.map { "%.0f".format(it) }} ms, mean gap ${"%.1f".format(gap)} ms"); assertTrue("$gap", gap in 22.0..28.0)
    }

    @Test fun springsBarelyOvershootAndTextNeverDoes() {
        val open = FloatSpringSpec(MotionSpec.OPEN_DAMPING, MotionSpec.OPEN_STIFFNESS, 0.0005f); val close = FloatSpringSpec(MotionSpec.CLOSE_DAMPING, MotionSpec.CLOSE_STIFFNESS, 0.0005f)
        val top = (0..600).maxOf { open.getValueFromNanos(it * 1_000_000L, 0f, 1f, 0f) }; val low = (0..600).minOf { close.getValueFromNanos(it * 1_000_000L, 1f, 0f, 0f) }
        println("MOTION overshoot open ${(top - 1) * 100} %, cover ${(MotionMath.coverProgress(top) - 1) * 100} %, close ${-low * 100} %; settles in ${open.getDurationNanos(0f, 1f, 0f) / 1_000_000} / ${close.getDurationNanos(1f, 0f, 0f) / 1_000_000} ms")
        assertTrue(MotionMath.coverProgress(top) in 1.01f..1.02f); assertEquals(1f, MotionMath.textProgress(top), 0f); assertTrue(low > -0.01f)
        for (t in steps) assertTrue(MotionMath.settle(t) in -0.001f..1.03f); assertEquals(1f, MotionMath.settle(1f), 0f)
    }

    @Test fun releaseDecision() {
        assertFalse("fling down closes even near the top", MotionMath.opens(0.98f, 900f, true)); assertTrue("fling up opens even near the dock", MotionMath.opens(0.05f, -900f, false))
        assertTrue(MotionMath.opens(0.60f, 899f, true)); assertFalse(MotionMath.opens(0.599f, 0f, true)); assertTrue(MotionMath.opens(0.41f, 0f, false)); assertFalse(MotionMath.opens(0.39f, 0f, false))
    }

    @Test fun rubberBandResistsAndHasALimit() {
        assertEquals(0f, MotionMath.rubber(0f, 72f), 0f); var last = 0f; var step = Float.MAX_VALUE
        for (d in 10..4000 step 10) { val r = MotionMath.rubber(d.toFloat(), 72f); assertTrue(r > last && r < 72f); assertTrue(r - last <= step + 1e-3f); step = r - last; last = r }
        assertEquals(-MotionMath.rubber(50f, 26f), MotionMath.rubber(-50f, 26f), 0f)
    }

    @Test fun theArcStartsAndEndsExactlyAndMirrors() {
        assertEquals(40f, MotionMath.arcX(40f, 700f, 195f, 340f, 0f), 1e-3f); assertEquals(195f, MotionMath.arcX(40f, 700f, 195f, 340f, 1f), 1e-3f)
        assertTrue("bows away from the edge", MotionMath.arcX(40f, 700f, 195f, 340f, 0.5f) > 117.5f + 8f)
        for (t in steps) assertEquals("RTL is the mirror image", 390f - MotionMath.arcX(40f, 700f, 195f, 340f, t), MotionMath.arcX(350f, 700f, 195f, 340f, t), 1e-2f)
    }

    @Test fun theTabLensStretchesTowardsWhereItGoes() {
        assertEquals(1f, LensMath.right(2f, 2f) - LensMath.left(2f, 2f), 0f)
        assertTrue(LensMath.left(2f, 1.7f) < 2f && LensMath.right(2f, 1.7f) == 3f); assertTrue(LensMath.right(1f, 1.4f) > 2f && LensMath.left(1f, 1.4f) == 1f)
        assertEquals(1f + LensMath.MAX_STRETCH, LensMath.right(3f, 0f) - LensMath.left(3f, 0f), 1e-4f); assertEquals(1.1f, LensMath.magnify(2, 2f), 1e-4f); assertEquals(1f, LensMath.magnify(0, 2f), 0f)
    }

    @Test fun everyAndroidVersionGetsItsOwnGlass() {
        for (sdk in 26..30) assertEquals(GlassTier.SOLID, GlassTier.pick(sdk, true)); for (sdk in 31..32) assertEquals(GlassTier.FROSTED, GlassTier.pick(sdk, true)); for (sdk in 33..36) assertEquals(GlassTier.LIQUID, GlassTier.pick(sdk, true))
        for (sdk in 26..36) assertEquals("glass off or less transparency", GlassTier.SOLID, GlassTier.pick(sdk, false))
    }
}
