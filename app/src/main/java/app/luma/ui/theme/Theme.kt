package app.luma.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.luma.R

/**
 * Palette accessors. Each reads the single immutable [NanaPalette] from [LocalPalette] during composition, so a theme
 * change recomposes exactly the composables that read a color, once. Code that draws (drawBehind, Canvas) should
 * capture `LocalPalette.current` and read it in the draw lambda instead.
 */
object Nana {
    val Bg: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.bg
    val Raised: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.raised
    val Raised2: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.raised2
    val Sheet: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.sheet
    val Hairline: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.hairline
    val Text: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.text
    val Muted: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.muted
    val Disabled: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.disabled
    val Accent: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.accent
    val OnAccent: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.onAccent
    val GlassFallback: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.glassFallback
    val GlassSecondary: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.glassSecondary
}

val Jakarta = FontFamily(
    Font(R.font.jakarta_regular, FontWeight.Normal),
    Font(R.font.jakarta_medium, FontWeight.Medium),
    Font(R.font.jakarta_semibold, FontWeight.SemiBold),
    Font(R.font.jakarta_bold, FontWeight.Bold),
)

private fun style(size: Int, weight: FontWeight, line: Int, spacing: Double = 0.0) =
    TextStyle(fontFamily = Jakarta, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp)

val NanaTypography = Typography(
    headlineMedium = style(26, FontWeight.SemiBold, 32, -0.4),
    headlineSmall = style(23, FontWeight.SemiBold, 29, -0.3),
    titleLarge = style(20, FontWeight.SemiBold, 26, -0.2),
    titleMedium = style(16, FontWeight.SemiBold, 22),
    titleSmall = style(14, FontWeight.SemiBold, 19),
    bodyLarge = style(15, FontWeight.Normal, 22),
    bodyMedium = style(14, FontWeight.Normal, 20),
    bodySmall = style(12, FontWeight.Normal, 16),
    labelLarge = style(14, FontWeight.SemiBold, 18),
    labelMedium = style(12, FontWeight.Medium, 16),
    labelSmall = style(10, FontWeight.SemiBold, 14, 0.6),
)

/** Tabular figures so playback times don't jitter. */
val Tabular = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun NanaTheme(palette: NanaPalette = NanaPalette.Default, content: @Composable () -> Unit) {
    val p = palette
    // Material's scheme is a static CompositionLocal: changing it recomposes everything below without skipping.
    // Every Material component in Nana gets explicit palette colors, so the scheme only follows the background
    // (a rare change) and never the accent.
    val scheme = remember(p.choice.background) {
        darkColorScheme(
            primary = Color.White, onPrimary = Color.Black,
            secondary = Color.White, onSecondary = Color.Black,
            background = p.bg, onBackground = p.text,
            surface = p.bg, onSurface = p.text,
            surfaceVariant = p.raised, onSurfaceVariant = p.muted,
            surfaceContainer = p.raised, surfaceContainerHigh = p.raised2,
            surfaceContainerHighest = p.raised2, surfaceContainerLow = p.sheet,
            outline = Color.White.copy(alpha = 0.20f), outlineVariant = p.hairline,
            error = Color(0xFFFF8A8A),
        )
    }
    val state = remember { mutableStateOf(p) }
    SideEffect { state.value = p }
    CompositionLocalProvider(LocalPalette provides p, LocalPaletteState provides state) {
        MaterialTheme(colorScheme = scheme, typography = NanaTypography, content = content)
    }
}
