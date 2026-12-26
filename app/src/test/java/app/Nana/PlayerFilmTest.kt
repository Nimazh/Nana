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
    private fun film(name: String, fa: Boolean = false, glass: Boolean = true, tab: Int? = null, id: String = "demo:neon-orchard", run: PlayerKit.(String) -> Unit) {
        assumeTrue(System.getProperty("nana.film") == "1")
        if (fa) RuntimeEnvironment.setQualifiers("+fa-ldrtl")
        val k = PlayerKit(compose); k.launch(id = id, glass = glass, tab = tab); k.stopClock(); n = 0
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
    /** Words written for this test; no real song. The third line has word stamps. */
    private val shab = "[00:02.00]شب آرام است و پنجره باز\n[00:05.20]باد از کوچه‌های خیس می‌آید\n[00:08.40]<00:08.40>چراغی <00:09.00>روشن <00:09.60>مانده <00:10.10>تا <00:10.40>سحر\n[00:11.80]کسی نام مرا آهسته می‌خواند\n[00:15.00]و من، در نیمه‌راهِ خواب و بیداری، به دنبال صدای پای باران می‌روم\n[00:19.00]Stay with me tonight\n[00:22.20]بگو ۱۲ شمع دیگر روشن است\n[00:25.40]شب آرام است و پنجره باز\n[00:28.60]♪\n[00:32.00]صبح از راه می‌رسد\n[00:36.00]بی‌صدا، بی‌عجله"
    private fun lyricSong(fa: Boolean) = if (fa) "demo:shab" else "demo:low-tide-letters"
    private fun words(fa: Boolean, name: String, run: PlayerKit.(String) -> Unit) = film(name, fa, id = lyricSong(fa)) { d ->
        if (fa) { app.container.lyrics.testText = { t -> if (t.id == "demo:shab") shab else null }; play("demo:neon-orchard"); repeat(6) { Thread.sleep(20); frame() }; play("demo:shab") }
        at(if (fa) 6_000 else 24_500); repeat(25) { Thread.sleep(20); frame() }; tapMini(); frames(90); run(d) }
    private fun lyrics(fa: Boolean) = words(fa, "lyrics") { d -> at(if (fa) 6_600 else 27_800, advancing = true); shoot(d)
        desc(R.string.cd_lyrics).performClick(); frames(200) { shoot(d) }; desc(R.string.cd_lyrics).performClick(); frames(40) { shoot(d) } }
    private fun reading(fa: Boolean) = words(fa, "reading") { d -> desc(R.string.cd_lyrics).performClick(); frames(90); at(if (fa) 6_000 else 24_500, advancing = true); shoot(d)
        val z = MotionProbe.latest!!.get()!!.lyricsZone; root.performTouchInput { down(z.center) }; frames(18) { root.performTouchInput { moveBy(Offset(0f, -9f)) }; shoot(d) }; root.performTouchInput { up() }; frames(40) { shoot(d) }
        compose.onNodeWithText(app.getString(R.string.lyrics_return)).performTouchInput { click() }; frames(46) { shoot(d) }
        val target = if (fa) "به دنبال صدای پای باران" else "Every line a little brighter"; compose.onNodeWithText(target, substring = true).performTouchInput { down(center) }; frames(6) { shoot(d) }; compose.onNodeWithText(target, substring = true).performTouchInput { up() }; at(if (fa) 15_000 else 36_500, advancing = true); frames(50) { shoot(d) } }
    private fun panels(fa: Boolean) = words(fa, "panels") { d -> desc(R.string.cd_lyrics).performClick(); frames(90); shoot(d); desc(R.string.cd_queue).performClick(); frames(44) { shoot(d) }; back(); frames(40) { shoot(d) } }
    private fun landing(fa: Boolean) = film("landing", fa, tab = R.string.nav_tracks) { d -> tapMini(); frames(90); shoot(d); back(); frames(46) { shoot(d) } }
    private fun next(fa: Boolean) = film("next", fa, id = "demo:paper-moons") { d -> tapMini(); frames(90); shoot(d); play("demo:low-tide-letters"); frames(44) { shoot(d) }; play("demo:paper-moons"); frames(44) { shoot(d) } }
    private fun nowords(fa: Boolean) = film("nowords", fa) { d -> tapMini(); frames(90); shoot(d); desc(R.string.cd_lyrics).performClick(); frames(60) { shoot(d) } }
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
    @Test fun readingEn() = reading(false)
    @Test fun readingFa() = reading(true)
    @Test fun panelsEn() = panels(false)
    @Test fun landingEn() = landing(false)
    @Test fun landingFa() = landing(true)
    @Test fun nextEn() = next(false)
    @Test fun nowordsEn() = nowords(false)
    @Test fun nowordsFa() = nowords(true)
}
