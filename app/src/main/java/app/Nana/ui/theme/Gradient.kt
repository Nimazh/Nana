package app.Nana.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** Two colors for the Now Playing backdrop: the top of the vertical gradient and a faint top-corner glow. */
@Immutable
data class GradientColors(val top: Color, val corner: Color)

/**
 * Turns cover colors into backdrop colors that keep every text color on Now Playing legible:
 * white and the secondary grey (#A7A7A7, used for artist and times) both stay at 4.5:1 or better wherever they sit,
 * because each tone is darkened until the grey passes, and the gradient only blends toward the (darker) background.
 * Saturation is capped so tones stay soft. Near-white or near-grey covers become a deep neutral, not a light grey.
 */
object NowPlayingGradient {
    private val secondary = Color(0xFFA7A7A7)

    fun legibleTone(c: Color, maxSat: Float = 0.62f, maxLight: Float = 0.42f): Color {
        val hsl = toHsl(c)
        val h = hsl[0]
        val s = hsl[1].coerceAtMost(maxSat)
        var l = hsl[2].coerceAtMost(maxLight)
        var out = hsl(h, s, l)
        while ((contrast(secondary, out) < 4.6 || contrast(Color.White, out) < 4.6) && l > 0f) {
            l = (l - 0.01f).coerceAtLeast(0f)
            out = hsl(h, s, l)
        }
        return out
    }

    /** [dominant] usually a vibrant swatch, [companion] a muted or darker swatch (may be null). */
    fun fromCover(dominant: Color, companion: Color?, bg: Color): GradientColors {
        val top = legibleTone(dominant)
        val corner = legibleTone(companion ?: dominant, maxSat = 0.5f, maxLight = 0.32f)
        return GradientColors(blendAtLeastAsDark(top, bg), blendAtLeastAsDark(corner, bg))
    }

    /** No artwork: a low-intensity tone of the theme accent. */
    fun fromAccent(accent: Color, bg: Color): GradientColors {
        val t = legibleTone(accent, maxSat = 0.45f, maxLight = 0.24f)
        val soft = lerp(bg, t, 0.6f)
        return GradientColors(soft, lerp(bg, t, 0.3f))
    }

    fun flat(c: Color) = GradientColors(c, c)

    /** Keeps the tone from being lighter than needed relative to a gray background (dark gray theme). */
    private fun blendAtLeastAsDark(c: Color, bg: Color): Color = if (relativeLuminance(c) < relativeLuminance(bg)) lerp(c, bg, 0.5f) else c

    fun lerp(a: Color, b: Color, t: Float) = Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t)
}
