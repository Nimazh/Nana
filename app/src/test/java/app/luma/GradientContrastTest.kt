package app.luma

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.palette.graphics.Palette
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.luma.ui.theme.*
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.random.Random

/**
 * The Now Playing gradient keeps white and the secondary grey (#A7A7A7) at 4.5:1 or better everywhere: at the top
 * color, the faint corner glow over it, and every blend down to the theme background, for white, black, bright,
 * dark and busy covers (every bundled cover), random colors, and both backgrounds.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GradientContrastTest {
    private val secondary = Color(0xFFA7A7A7)

    private fun check(g: GradientColors, bg: Color, label: String): Double {
        var worst = 99.0
        for (i in 0..20) {
            val f = i / 20f
            val along = NowPlayingGradient.lerp(g.top, bg, f)
            val withCorner = g.corner.copy(alpha = 0.45f).compositeOver(along)
            for (c in listOf(along, withCorner)) worst = minOf(worst, contrast(Color.White, c), contrast(secondary, c))
        }
        assertTrue("$label: worst %.2f".format(worst), worst >= 4.5)
        return worst
    }

    private fun coverSwatches(): List<Pair<Color, Color?>> {
        val files = File("src/main/res/drawable-nodpi").listFiles { f -> f.name.endsWith(".jpg") }.orEmpty()
        assertTrue(files.isNotEmpty())
        return files.map { f ->
            val p = Palette.from(BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = 8 })).generate()
            val d = (p.vibrantSwatch ?: p.darkVibrantSwatch ?: p.dominantSwatch)!!
            Color(d.rgb) to (p.darkMutedSwatch ?: p.mutedSwatch)?.let { Color(it.rgb) }
        }
    }

    @Test fun everyCoverAndColorStaysLegible() {
        val inputs = coverSwatches() + listOf(Color.White to Color.White, Color.Black to null, Color(0xFFFFF59D) to Color(0xFFFFFFFF),
            Color(0xFFFF0000) to Color(0xFF00FF00), Color(0xFF00E5FF) to null, Color(0xFF808080) to Color(0xFFC0C0C0)) +
            List(300) { val r = Random(it); Color(r.nextFloat(), r.nextFloat(), r.nextFloat()) to Color(r.nextFloat(), r.nextFloat(), r.nextFloat()) }
        var worst = 99.0
        BackgroundStyle.entries.forEach { bgStyle ->
            val bg = NanaPalette.from(ThemeChoice(background = bgStyle)).bg
            inputs.forEachIndexed { i, (d, c) -> worst = minOf(worst, check(NowPlayingGradient.fromCover(d, c, bg), bg, "$bgStyle #$i")) }
            AccentPreset.entries.forEach { a ->
                val p = NanaPalette.from(ThemeChoice(a, background = bgStyle))
                worst = minOf(worst, check(NowPlayingGradient.fromAccent(p.accent, bg), bg, "accent $a $bgStyle"))
            }
        }
        println("GRADIENT ${inputs.size} covers/colors x 2 backgrounds + accents: worst contrast %.2f".format(worst))
    }

    @Test fun brightCoversBecomeDeepTonesNotGrey() {
        val bg = Color.Black
        listOf(Color(0xFFFFEB3B), Color(0xFF4FC3F7), Color(0xFFFF80AB)).forEach { bright ->
            val top = NowPlayingGradient.fromCover(bright, null, bg).top
            val hsl = toHsl(top)
            assertTrue("keeps its hue's color (sat ${hsl[1]})", hsl[1] > 0.3f)
            assertTrue("dark enough (L ${hsl[2]})", hsl[2] < 0.3f)
            assertTrue("hue preserved", kotlin.math.abs(hsl[0] - toHsl(bright)[0]) < 12f)
        }
        val white = NowPlayingGradient.fromCover(Color.White, null, bg).top
        assertTrue("white cover → deep neutral, not light grey", toHsl(white)[2] < 0.25f)
    }
}
