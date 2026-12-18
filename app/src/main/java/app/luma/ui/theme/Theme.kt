package app.luma.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.luma.R

object Luma {
    val Bg = Color(0xFF0C0C12)
    val Raised = Color(0xFF1B1B24)
    val Raised2 = Color(0xFF262631)
    val Sheet = Color(0xFF14141B)
    val Text = Color(0xFFF5F3F2)
    val Muted = Color(0xFFA2A0AB)
    val Lime = Color(0xFFD3E76B)
    val OnLime = Color(0xFF15170B)
    val Lilac = Color(0xFFC9B8F2)
    val Peach = Color(0xFFF1C7AA)
    val Ink = Color(0xFF16141D)
    val Hairline = Color(0x14FFFFFF)
    /** Glass fallback: tinted charcoal with the same silhouette when live blur is off or unsupported. */
    val Glass = Color(0xF21A1A23)
}

val Jakarta = FontFamily(
    Font(R.font.jakarta_regular, FontWeight.Normal),
    Font(R.font.jakarta_medium, FontWeight.Medium),
    Font(R.font.jakarta_semibold, FontWeight.SemiBold),
    Font(R.font.jakarta_bold, FontWeight.Bold),
)

private fun style(size: Int, weight: FontWeight, line: Int, spacing: Double = 0.0) =
    TextStyle(fontFamily = Jakarta, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp)

val LumaTypography = Typography(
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
fun LumaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Luma.Lime, onPrimary = Luma.OnLime,
            secondary = Luma.Lilac, onSecondary = Luma.Ink,
            background = Luma.Bg, onBackground = Luma.Text,
            surface = Luma.Bg, onSurface = Luma.Text,
            surfaceVariant = Luma.Raised, onSurfaceVariant = Luma.Muted,
            surfaceContainer = Luma.Raised, surfaceContainerHigh = Luma.Raised2,
            surfaceContainerHighest = Luma.Raised2, surfaceContainerLow = Luma.Sheet,
            outline = Color(0x33FFFFFF), outlineVariant = Luma.Hairline,
            error = Color(0xFFFF9B8F),
        ),
        typography = LumaTypography,
        content = content,
    )
}
