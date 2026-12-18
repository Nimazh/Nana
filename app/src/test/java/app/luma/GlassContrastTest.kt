package app.luma

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.luma.ui.theme.*
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Legibility of the black & red system and every accent choice (presets and custom hues), on both backgrounds:
 *  - accent text and icons >= 4.5:1 on the background and on raised surfaces, content on the accent >= 4.5:1;
 *  - the glass tab bar over white, black and the brightest/darkest blurred patch of every bundled cover: text and
 *    secondary text >= 4.5:1, the selected (accent) icon >= 3:1, for live blur and the opaque fallback.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlassContrastTest {
    private fun choices(): List<ThemeChoice> = BackgroundStyle.entries.flatMap { bg ->
        AccentPreset.entries.filter { it != AccentPreset.CUSTOM }.map { ThemeChoice(it, background = bg) } +
            (0 until 360 step 15).map { ThemeChoice(AccentPreset.CUSTOM, it.toFloat(), bg) }
    }

    private fun busyBackdrops(): List<Color> {
        val covers = File("src/main/res/drawable-nodpi").listFiles { f -> f.name.endsWith(".jpg") }.orEmpty()
        assertTrue("no covers found", covers.isNotEmpty())
        return covers.flatMap { f ->
            val img = BitmapFactory.decodeFile(f.absolutePath)
            val block = img.width / 12
            val means = mutableListOf<Color>()
            var y = 0
            while (y + block <= img.height) {
                var x = 0
                while (x + block <= img.width) {
                    var r = 0L; var g = 0L; var b = 0L; var n = 0
                    for (yy in y until y + block step 2) for (xx in x until x + block step 2) {
                        val c = img.getPixel(xx, yy); r += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255; n++
                    }
                    means += Color((r / n).toInt(), (g / n).toInt(), (b / n).toInt()); x += block
                }
                y += block
            }
            listOf(means.maxBy { it.luminance() }, means.minBy { it.luminance() })
        }
    }

    @Test fun defaultRedOnBlack() {
        val p = NanaPalette.Default
        println("CONTRAST default accent ${p.accent} on black: %.2f; on raised2: %.2f; content on accent: %.2f (%s); white on accent: %.2f"
            .format(contrast(p.accent, p.bg), contrast(p.accent, p.raised2), contrast(p.onAccent, p.accent),
                if (p.onAccent == Color.Black) "black" else "white", contrast(Color.White, p.accent)))
        assertTrue(p.accent == Color(0xFFFF3B47))
        assertTrue(p.onAccent == Color.Black)
    }

    @Test fun everyAccentIsLegible() {
        var worst = 99.0; var worstOn = 99.0; var worstChoice = ""
        choices().forEach { c ->
            val p = NanaPalette.from(c)
            val a = minOf(contrast(p.accent, p.bg), contrast(p.accent, p.raised), contrast(p.accent, p.raised2))
            val on = contrast(p.onAccent, p.accent)
            if (a < worst) { worst = a; worstChoice = "$c" }
            worstOn = minOf(worstOn, on)
        }
        println("CONTRAST accents: ${choices().size} choices, worst accent %.2f (%s), worst content-on-accent %.2f".format(worst, worstChoice, worstOn))
        assertTrue(worst >= 4.5); assertTrue(worstOn >= 4.5)
    }

    @Test fun textOnBothBackgrounds() {
        BackgroundStyle.entries.forEach { bg ->
            val p = NanaPalette.from(ThemeChoice(background = bg))
            val t = contrast(p.text, p.bg); val m = contrast(p.muted, p.bg); val mr = contrast(p.muted, p.raised2); val sheet = contrast(p.muted, p.sheet)
            println("CONTRAST $bg: text %.2f, secondary %.2f, secondary on raised2 %.2f, secondary on sheet %.2f".format(t, m, mr, sheet))
            assertTrue(t >= 4.5 && m >= 4.5 && mr >= 4.5 && sheet >= 4.5)
        }
        // Now Playing play button: black glyph on a white disc.
        assertTrue(contrast(Color.Black, Color.White) > 20)
    }

    @Test fun glassOverBusyBackdrops() {
        val backdrops = listOf(Color.White, Color.Black) + busyBackdrops()
        listOf("live blur" to { p: NanaPalette, bg: Color -> p.glassTint.compositeOver(bg) },
               "fallback" to { p: NanaPalette, bg: Color -> p.glassFallback.compositeOver(bg) }).forEach { (mode, surface) ->
            var text = 99.0; var sec = 99.0; var icon = 99.0
            choices().forEach { c ->
                val p = NanaPalette.from(c)
                backdrops.forEach { b ->
                    val s = surface(p, b)
                    text = minOf(text, contrast(p.text, s)); sec = minOf(sec, contrast(p.glassSecondary, s)); icon = minOf(icon, contrast(p.accent, s))
                }
            }
            println("CONTRAST glass $mode over ${backdrops.size} backdrops x ${choices().size} themes: text %.2f, secondary %.2f, accent icon %.2f".format(text, sec, icon))
            assertTrue("$mode text", text >= 4.5); assertTrue("$mode secondary", sec >= 4.5); assertTrue("$mode accent icon", icon >= 3.0)
        }
    }

    @Test fun artworkTintKeepsTextLegible() {
        val bg = NanaPalette.Default.bg
        listOf(Color.White, Color.Red, Color.Yellow, Color(0xFF00FFAA), Color(0xFF3355FF), Color(0xFFFF66CC)).forEach { cover ->
            val t = artworkTint(bg, cover)
            assertTrue("tint of $cover too bright", contrast(Color.White, t) >= 12.0 && contrast(Color(0xFFA7A7A7), t) >= 6.0)
        }
    }
}
