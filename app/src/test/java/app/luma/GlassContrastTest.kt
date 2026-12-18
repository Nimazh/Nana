package app.luma

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import app.luma.ui.theme.Nana
import org.junit.Assert.assertTrue
import org.junit.Test

/** Worst case for glass legibility: a pure-white cover blurred under the navigation or mini-player. */
class GlassContrastTest {
    private fun contrast(a: Color, b: Color): Double {
        val l1 = a.luminance() + 0.05; val l2 = b.luminance() + 0.05
        return (maxOf(l1, l2) / minOf(l1, l2)).toDouble()
    }
    private val white = Color.White
    private val violetTop = Nana.Violet.copy(alpha = 0.10f)

    @Test fun liveBlurOverWhiteKeepsTextReadable() {
        val surface = violetTop.compositeOver(Nana.GlassTint.compositeOver(white))
        val title = contrast(Nana.Text, surface); val meta = contrast(Nana.GlassSecondary, surface)
        println("CONTRAST live-blur over white: title=%.2f muted=%.2f".format(title, meta))
        assertTrue("title $title", title >= 4.5)
        assertTrue("secondary $meta", meta >= 4.5)
    }

    @Test fun fallbackOverWhiteKeepsTextReadable() {
        val surface = violetTop.compositeOver(Nana.GlassFallback.compositeOver(white))
        val title = contrast(Nana.Text, surface); val meta = contrast(Nana.Muted, surface)
        println("CONTRAST fallback over white: title=%.2f muted=%.2f".format(title, meta))
        assertTrue(title >= 7.0); assertTrue(meta >= 4.5)
    }

    @Test fun paletteContrast() {
        val pairs = mapOf(
            "text/bg" to contrast(Nana.Text, Nana.Bg), "muted/bg" to contrast(Nana.Muted, Nana.Bg),
            "muted/raised" to contrast(Nana.Muted, Nana.Raised), "onBlue/blue" to contrast(Nana.OnBlue, Nana.Blue),
            "ink/periwinkle" to contrast(Nana.Ink, Nana.Periwinkle), "ink/violet" to contrast(Nana.Ink, Nana.Violet),
            "blue/bg" to contrast(Nana.Blue, Nana.Bg),
        )
        println("CONTRAST " + pairs.mapValues { "%.2f".format(it.value) })
        pairs.forEach { (k, v) -> assertTrue("$k $v", v >= 4.5) }
    }
}
