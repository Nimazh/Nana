package app.Nana

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.ui.player.MotionProbe
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The whole journey on each Android generation with glass on and off: opens, drags, closes, never fails to draw. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-hdpi")
class PlayerFallbackTest {
    @get:Rule val compose = createEmptyComposeRule()
    private fun journey(name: String, glass: Boolean) {
        val k = PlayerKit(compose); k.launch(glass = glass); k.stopClock(); val m = MotionProbe.latest!!.get()!!; val hw = android.os.Build.VERSION.SDK_INT >= 29
        fun shot(n: Int) { if (hw) k.save("fallback/${name}_$n") }
        shot(0); k.tapMini(); k.frames(3); shot(1); k.frames(2); shot(2); k.frames(90); Thread.sleep(300); k.frames(10); shot(3); assertTrue(m.fullyOpen)
        k.root.performTouchInput { down(Offset(width / 2f, 50f)) }; repeat(24) { k.root.performTouchInput { moveBy(Offset(0f, height * 0.03f)) }; k.frame() }; shot(4)
        k.root.performTouchInput { up() }; k.frames(90); assertFalse(m.engaged); compose.mainClock.autoAdvance = true; k.scenario.close()
    }
    @Test @Config(sdk = [26]) fun android8() = journey("sdk26", true)
    @Test @Config(sdk = [30]) fun android11() = journey("sdk30", true)
    @Test @Config(sdk = [31]) fun android12() = journey("sdk31", true)
    @Test @Config(sdk = [33]) fun android13() = journey("sdk33", true)
    @Test @Config(sdk = [35]) fun android15() = journey("sdk35", true)
    @Test @Config(sdk = [35]) fun android15GlassOff() = journey("sdk35_off", false)
}
