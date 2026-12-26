package app.Nana

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.ui.player.MotionProbe
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Films of the real app, one picture per 16 ms, drawn by Android's renderer on a computer (not on a phone's GPU). Only with -Dnana.film=1. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-hdpi")
class PlayerFilmTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var n = 0
    private fun film(name: String, fa: Boolean = false, glass: Boolean = true, tab: Int? = null, run: PlayerKit.(String) -> Unit) {
        assumeTrue(System.getProperty("nana.film") == "1")
        if (fa) RuntimeEnvironment.setQualifiers("+fa-ldrtl")
        val k = PlayerKit(compose); k.launch(glass = glass, tab = tab); k.stopClock(); n = 0
        k.run(name + if (fa) "_fa" else ""); compose.mainClock.autoAdvance = true; k.scenario.close()
    }
    private fun PlayerKit.shoot(dir: String) { if (n == 0) { repeat(20) { Thread.sleep(25); compose.waitForIdle() }; frames(12) }; save("$dir/f%03d".format(n++)) }

    private fun open(fa: Boolean) = film("open", fa) { d -> shoot(d); tapMini(); frames(44) { shoot(d) }; shoot(d) }
    private fun drag(fa: Boolean) = film("drag", fa) { d -> tapMini(); frames(90); shoot(d)
        root.performTouchInput { down(Offset(width * 0.5f, 50f)) }
        frames(30) { root.performTouchInput { moveBy(Offset(if (it % 2 == 0) 4f else 1f, height * 0.017f)) }; shoot(d) }
        root.performTouchInput { up() }; frames(36) { shoot(d) } }
    private fun interrupted(fa: Boolean) = film("interrupt", fa) { d -> shoot(d); tapMini(); frames(8) { shoot(d) }
        val m = MotionProbe.latest!!.get()!!
        root.performTouchInput { down(Offset(width * 0.5f, m.cardTop() + 40f)) }; frames(4) { shoot(d) }
        frames(14) { root.performTouchInput { moveBy(Offset(0f, height * 0.018f)) }; shoot(d) }
        frames(8) { root.performTouchInput { moveBy(Offset(0f, -height * 0.05f)) }; shoot(d) }
        root.performTouchInput { up() }; frames(34) { shoot(d) } }
    private fun back(fa: Boolean) = film("back", fa) { d -> tapMini(); frames(90); shoot(d)
        fun ev(p: Float) = androidx.activity.BackEventCompat(10f, 600f, p, androidx.activity.BackEventCompat.EDGE_LEFT)
        scenario.onActivity { it.onBackPressedDispatcher.dispatchOnBackStarted(ev(0f)) }
        frames(26) { i -> scenario.onActivity { it.onBackPressedDispatcher.dispatchOnBackProgressed(ev((i + 1) / 26f)) }; shoot(d) }
        back(); frames(36) { shoot(d) } }
    private fun lyrics(fa: Boolean) = film("lyrics", fa) { d -> play("demo:low-tide-letters"); repeat(25) { Thread.sleep(20); frame() }; tapMini(); frames(90); shoot(d)
        desc(R.string.cd_lyrics).performClick(); frames(40) { shoot(d) }; desc(R.string.cd_lyrics).performClick(); frames(36) { shoot(d) }
        desc(R.string.cd_queue).performClick(); frames(40) { shoot(d) } }
    private fun tabs(fa: Boolean) = film("tabs", fa, tab = R.string.nav_tracks) { d -> shoot(d); desc(R.string.nav_settings).performClick(); frames(34) { shoot(d) }; desc(R.string.nav_home).performClick(); frames(44) { shoot(d) } }
    private fun details(fa: Boolean) = film("details", fa) { d -> tapMini(); frames(90); shoot(d); play("demo:neon-orchard", false); frames(34) { shoot(d) }; play("demo:neon-orchard", true); frames(30) { shoot(d) }
        val s = MotionProbe.latest!!.get()!!.seek
        root.performTouchInput { down(Offset(s.left + s.width * 0.3f, s.top + 30f)) }; frames(26) { root.performTouchInput { moveBy(Offset(s.width * 0.014f, 0f)) }; shoot(d) }
        root.performTouchInput { up() }; frames(28) { shoot(d) } }

    @Test fun openEn() = open(false)
    @Test fun openFa() = open(true)
    @Test fun dragEn() = drag(false)
    @Test fun dragFa() = drag(true)
    @Test fun interruptEn() = interrupted(false)
    @Test fun interruptFa() = interrupted(true)
    @Test fun backEn() = back(false)
    @Test fun backFa() = back(true)
    @Test fun lyricsEn() = lyrics(false)
    @Test fun lyricsFa() = lyrics(true)
    @Test fun tabsEn() = tabs(false)
    @Test fun tabsFa() = tabs(true)
    @Test fun detailsEn() = details(false)
}
