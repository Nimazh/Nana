package app.luma

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import app.luma.ui.theme.Nana
import app.luma.ui.theme.Np
import org.junit.Assert.assertTrue
import org.junit.Test
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Dock legibility over the worst backdrops: white, black, and the brightest blurred patch of every bundled cover
 * ("busy covers"). Text must reach 4.5:1 and icons 3:1, for live blur (tint over backdrop) and the opaque fallback.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlassContrastTest {
    private fun contrast(a: Color, b: Color): Double {
        val l1 = a.luminance() + 0.05; val l2 = b.luminance() + 0.05
        return (maxOf(l1, l2) / minOf(l1, l2)).toDouble()
    }

    /** Brightest and darkest 1/12-width block averages per cover: a stand-in for a 22 dp blur over that area. */
    private fun busyBackdrops(): List<Color> {
        val dir = File("src/main/res/drawable-nodpi")
        val covers = dir.listFiles { f -> f.name.endsWith(".jpg") }.orEmpty()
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
                    means += Color((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
                    x += block
                }
                y += block
            }
            listOf(means.maxBy { it.luminance() }, means.minBy { it.luminance() })
        }
    }

    private fun backdrops() = listOf(Color.White, Color.Black) + busyBackdrops()

    private fun check(surfaceOf: (Color) -> Color, mode: String) {
        var worstText = 99.0; var worstSecondary = 99.0; var worstIcon = 99.0; var worstSelected = 99.0
        backdrops().forEach { bg ->
            val s = surfaceOf(bg)
            worstText = minOf(worstText, contrast(Nana.Text, s))
            worstSecondary = minOf(worstSecondary, contrast(Nana.GlassSecondary, s))
            worstIcon = minOf(worstIcon, contrast(Nana.Text, s))
            worstSelected = minOf(worstSelected, contrast(Nana.Blue, s))
        }
        println("CONTRAST $mode: text=%.2f secondary=%.2f icon=%.2f selected=%.2f over %d backdrops".format(worstText, worstSecondary, worstIcon, worstSelected, backdrops().size))
        assertTrue("$mode text $worstText", worstText >= 4.5)
        assertTrue("$mode secondary $worstSecondary", worstSecondary >= 4.5)
        assertTrue("$mode icon $worstIcon", worstIcon >= 3.0)
        // The selected label is blue text, so it must meet the text target too.
        assertTrue("$mode selected $worstSelected", worstSelected >= 4.5)
    }

    @Test fun liveBlur() = check({ bg -> Nana.GlassTint.compositeOver(bg) }, "live blur")

    @Test fun fallback() = check({ bg -> Nana.GlassFallback.compositeOver(bg) }, "fallback")

    @Test fun paletteContrast() {
        val pairs = mapOf(
            "text/bg" to contrast(Nana.Text, Nana.Bg), "muted/bg" to contrast(Nana.Muted, Nana.Bg),
            "muted/raised" to contrast(Nana.Muted, Nana.Raised), "onBlue/blue" to contrast(Nana.OnBlue, Nana.Blue),
            "ink/periwinkle" to contrast(Nana.Ink, Nana.Periwinkle), "blue/bg" to contrast(Nana.Blue, Nana.Bg),
            "np text/bg" to contrast(Np.Text, Np.Bg), "np secondary/bg" to contrast(Np.Secondary, Np.Bg),
            "np labelInk/label" to contrast(Np.LabelInk, Np.Label),
        )
        println("CONTRAST " + pairs.mapValues { "%.2f".format(it.value) })
        pairs.forEach { (k, v) -> assertTrue("$k $v", v >= 4.5) }
    }
}
