package app.luma.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Accent presets. Custom uses a hue from the picker. Stored by name in DataStore. */
enum class AccentPreset(val seed: Color?) {
    RED(Color(0xFFFF3B47)),
    CRIMSON(Color(0xFFDC143C)),
    CORAL(Color(0xFFFF7A66)),
    AMBER(Color(0xFFFFB020)),
    BLUE(Color(0xFF4D9DFF)),
    VIOLET(Color(0xFFA67CFF)),
    CUSTOM(null),
}

enum class BackgroundStyle { BLACK, DARK_GRAY }

/** What the user chose; [NanaPalette.from] turns it into colors that are guaranteed legible. */
@Immutable
data class ThemeChoice(
    val accent: AccentPreset = AccentPreset.RED,
    val customHue: Float = 356f,
    val background: BackgroundStyle = BackgroundStyle.BLACK,
)

/**
 * The whole UI palette as one immutable value. Provided once through [LocalPalette]; a theme change replaces the value,
 * so each composable that reads a color recomposes once. Draw-phase code captures the palette and reads it in draw.
 */
@Immutable
data class NanaPalette(
    val bg: Color,
    val raised: Color,
    val raised2: Color,
    val sheet: Color,
    val hairline: Color,
    val text: Color,
    val muted: Color,
    val disabled: Color,
    /** Accent adjusted to at least 4.5:1 against [bg] (and against [raised] for chips and buttons). */
    val accent: Color,
    /** Black or white, whichever contrasts more with [accent]. */
    val onAccent: Color,
    /** Neutral smoked-black tint over live blur; the opaque fallback has the same hue. */
    val glassTint: Color,
    val glassFallback: Color,
    val glassSecondary: Color,
    val choice: ThemeChoice,
) {
    companion object {
        fun from(choice: ThemeChoice = ThemeChoice()): NanaPalette {
            val black = choice.background == BackgroundStyle.BLACK
            val bg = if (black) Color(0xFF000000) else Color(0xFF121212)
            val raised = if (black) Color(0xFF121212) else Color(0xFF1E1E1E)
            val raised2 = if (black) Color(0xFF1F1F1F) else Color(0xFF2A2A2A)
            val sheet = if (black) Color(0xFF1A1A1A) else Color(0xFF242424)
            val seed = choice.accent.seed ?: hsl(choice.customHue, 0.88f, 0.60f)
            // Accent text and icons sit on bg, raised surfaces and chips; meet 4.5:1 on the lightest of them.
            val accent = legible(seed, raised2, 4.5)
            return NanaPalette(
                bg = bg, raised = raised, raised2 = raised2, sheet = sheet,
                hairline = Color.White.copy(alpha = 0.08f),
                text = Color.White, muted = Color(0xFFA7A7A7), disabled = Color.White.copy(alpha = 0.40f),
                accent = accent, onAccent = onColorFor(accent),
                glassTint = Color(0xD90E0E0E), glassFallback = if (black) Color(0xF2141414) else Color(0xF21C1C1C),
                glassSecondary = Color(0xFFD2D2D2),
                choice = choice,
            )
        }
        val Default = from()
    }
}

val LocalPalette = compositionLocalOf { NanaPalette.Default }

/**
 * The same palette as a State, for draw-phase reads: a background painted with [themedBackground] updates on a
 * theme change by redrawing, without recomposing the screen that owns it.
 */
val LocalPaletteState = staticCompositionLocalOf<State<NanaPalette>> { mutableStateOf(NanaPalette.Default) }

@Composable
fun Modifier.themedBackground(pick: (NanaPalette) -> Color = { it.bg }): Modifier {
    val state = LocalPaletteState.current
    return this.drawBehind { drawRect(pick(state.value)) }
}

// ---------- color maths (pure Kotlin, so JVM tests can check it) ----------

private fun channel(c: Float): Double { val v = c.toDouble(); return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
fun relativeLuminance(c: Color): Double = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
fun contrast(a: Color, b: Color): Double {
    val la = relativeLuminance(a) + 0.05; val lb = relativeLuminance(b) + 0.05
    return max(la, lb) / min(la, lb)
}

/** Content on an accent: black or white, chosen by contrast, never by hue. */
fun onColorFor(c: Color): Color = if (contrast(Color.Black, c) >= contrast(Color.White, c)) Color.Black else Color.White

fun hsl(h: Float, s: Float, l: Float): Color {
    val c = (1f - abs(2 * l - 1f)) * s
    val hp = ((h % 360f + 360f) % 360f) / 60f
    val x = c * (1f - abs(hp % 2f - 1f))
    val (r, g, b) = when {
        hp < 1 -> Triple(c, x, 0f); hp < 2 -> Triple(x, c, 0f); hp < 3 -> Triple(0f, c, x)
        hp < 4 -> Triple(0f, x, c); hp < 5 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
    }
    val m = l - c / 2
    return Color((r + m).coerceIn(0f, 1f), (g + m).coerceIn(0f, 1f), (b + m).coerceIn(0f, 1f))
}

fun toHsl(c: Color): FloatArray {
    val r = c.red; val g = c.green; val b = c.blue
    val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val l = (mx + mn) / 2
    if (mx == mn) return floatArrayOf(0f, 0f, l)
    val d = mx - mn
    val s = if (l > 0.5f) d / (2 - mx - mn) else d / (mx + mn)
    val h = when (mx) { r -> (g - b) / d + (if (g < b) 6 else 0); g -> (b - r) / d + 2; else -> (r - g) / d + 4 } * 60f
    return floatArrayOf(h, s, l)
}

/**
 * Raises (on dark surfaces) or lowers (on light ones) lightness in small steps, keeping hue and saturation, until
 * [color] reaches [target] contrast against [surface].
 */
fun legible(color: Color, surface: Color, target: Double = 4.5): Color {
    if (contrast(color, surface) >= target) return color
    val (h, s, l0) = toHsl(color).let { Triple(it[0], it[1], it[2]) }
    val lighten = relativeLuminance(surface) < 0.18
    var l = l0
    repeat(100) {
        l = if (lighten) (l + 0.01f).coerceAtMost(1f) else (l - 0.01f).coerceAtLeast(0f)
        val c = hsl(h, s, l)
        if (contrast(c, surface) >= target) return c
    }
    return if (lighten) Color.White else Color.Black
}

/** Very subtle, static background tint from a cover: darkened and desaturated so text keeps full contrast. */
fun artworkTint(bg: Color, cover: Color): Color {
    val (h, s, _) = toHsl(cover).let { Triple(it[0], it[1], it[2]) }
    val dim = hsl(h, (s * 0.55f).coerceAtMost(0.45f), 0.16f)
    return Color(
        red = bg.red + (dim.red - bg.red) * 0.55f,
        green = bg.green + (dim.green - bg.green) * 0.55f,
        blue = bg.blue + (dim.blue - bg.blue) * 0.55f,
    )
}
