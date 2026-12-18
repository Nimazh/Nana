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

/** Nana palette: midnight base, matte ink-blue surfaces, electric-blue actions, violet ambience. */
object Nana {
    val Bg = Color(0xFF0B1020)          // midnight
    val Raised = Color(0xFF141C33)      // ink blue, matte surfaces
    val Raised2 = Color(0xFF1C2744)     // pressed / secondary buttons
    val Sheet = Color(0xFF10172B)
    val Text = Color(0xFFF4F7FF)        // ice white
    val Muted = Color(0xFFAAB4CC)       // muted blue-zinc
    val Blue = Color(0xFF86BDFF)        // electric blue: play/pause, seek thumb, active nav, selection
    val OnBlue = Color(0xFF0A1532)      // dark ink on solid blue
    val Violet = Color(0xFFAD92FF)      // ambient light, feature artwork treatments, small accents
    val Periwinkle = Color(0xFFB4C2FF)
    val Ink = Color(0xFF0E1330)         // text on light feature cards
    val Hairline = Color(0x14F4F7FF)
    /** Opaque tinted fallback used when live blur is off or unsupported. */
    val GlassFallback = Color(0xF2152040)
    /** Blue-violet tint laid over the live blur. */
    val GlassTint = Color(0xD9182550)
    /** Secondary text on glass: lighter than Muted so it stays readable even over a white cover. */
    val GlassSecondary = Color(0xFFD3DAEC)
    /** Hairline between the mini-player and tab rows inside the dock. */
    val DockDivider = Color(0x1AF4F7FF)
}

/** Now Playing is flat and matte: no glass, gradients or artwork wash. */
object Np {
    val Bg = Color(0xFF05070D)          // near-black
    val Text = Color(0xFFF4F7FF)        // ice white: text, icons, disc, elapsed track
    val Secondary = Color(0xFF7D879E)   // blue-zinc: secondary text and the unplayed track
    val Label = Nana.Blue               // record label only
    val LabelInk = Color(0xFF0A1532)    // tiny text on the blue label
    val Groove = Color(0x14000000)      // faint grooves on the white disc
}

/** JetBrains Mono (OFL) for the Now Playing wordmark, source button, title, artist and times. */
val Mono = FontFamily(
    Font(R.font.mono_regular, FontWeight.Normal),
    Font(R.font.mono_medium, FontWeight.Medium),
)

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
fun NanaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Nana.Blue, onPrimary = Nana.OnBlue,
            secondary = Nana.Violet, onSecondary = Nana.Ink,
            background = Nana.Bg, onBackground = Nana.Text,
            surface = Nana.Bg, onSurface = Nana.Text,
            surfaceVariant = Nana.Raised, onSurfaceVariant = Nana.Muted,
            surfaceContainer = Nana.Raised, surfaceContainerHigh = Nana.Raised2,
            surfaceContainerHighest = Nana.Raised2, surfaceContainerLow = Nana.Sheet,
            outline = Color(0x33F4F7FF), outlineVariant = Nana.Hairline,
            error = Color(0xFFFF9BB0),
        ),
        typography = NanaTypography,
        content = content,
    )
}
