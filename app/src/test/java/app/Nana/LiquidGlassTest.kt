package app.Nana

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.DemoLibrary
import app.Nana.ui.components.*
import app.Nana.ui.glass.*
import app.Nana.ui.theme.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The glass itself: tone, contrast, and the real AGSL drawn by Android 15's renderer on the CPU. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h420dp-xhdpi")
class LiquidGlassTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun samples(): List<Color> {
        val covers = File("src/main/res/drawable-nodpi").listFiles { f -> f.name.endsWith(".jpg") }.orEmpty().flatMap { f ->
            val b = Bitmap.createScaledBitmap(BitmapFactory.decodeFile(f.path), 8, 8, true); (0 until 64).map { Color(b.getPixel(it % 8, it / 8)) } }
        val wheel = (0 until 360 step 6).flatMap { h -> listOf(0.25f, 0.5f, 0.75f, 0.92f).map { hsl(h.toFloat(), 1f, it) } }
        return covers + wheel + listOf(Color.White, Color.Black, Color.Gray)
    }
    private val themes = BackgroundStyle.entries.flatMap { bg -> AccentPreset.entries.map { NanaPalette.from(ThemeChoice(it, background = bg)) } + (0 until 360 step 15).map { NanaPalette.from(ThemeChoice(AccentPreset.CUSTOM, it.toFloat(), bg)) } }
    private fun lens(c: Color) = Color.White.copy(alpha = GlassTone.LENS_FILL).compositeOver(c)

    @Test fun textAndIconsStayLegibleOverEveryCover() {
        val all = samples(); assertTrue("${all.size}", all.size >= 300)
        var text = 99.0; var second = 99.0; var icon = 99.0
        for (s in all) for (depth in listOf(0f, 0.2f)) { val g = GlassTone.apply(s, depth)
            text = minOf(text, contrast(Color.White, lens(g))); second = minOf(second, contrast(NanaPalette.Default.glassSecondary, g))
            if (depth == 0f) for (p in themes) icon = minOf(icon, contrast(legible(p.accent, GlassTone.worst, 4.5), lens(g))) }
        println("CONTRAST liquid glass over ${all.size} samples x ${themes.size} themes: text %.2f, secondary %.2f, accent icon %.2f".format(text, second, icon))
        assertTrue(text >= 4.5); assertTrue(second >= 4.5); assertTrue("$icon", icon >= 4.5)
        // The other two looks: tint over blur and the solid surface.
        for (p in themes) for (s in all) for (g in listOf(p.glassTint.compositeOver(s), p.glassFallback.compositeOver(s))) {
            assertTrue(contrast(Color.White, lens(g)) >= 4.5); assertTrue(contrast(p.glassSecondary, g) >= 4.5); assertTrue("${contrast(legible(p.accent, GlassTone.worst, 4.5), lens(g))}", contrast(legible(p.accent, GlassTone.worst, 4.5), lens(g)) >= 4.5) }
    }

    @Test fun theToneIsAdaptive() {
        assertTrue("dark content gets a little lighter", relativeLuminance(GlassTone.apply(Color.Black)) > 0.0)
        assertTrue("bright content gets darker", relativeLuminance(GlassTone.apply(Color.White)) < 0.031)
        val red = GlassTone.apply(Color(0xFFE02020)); assertTrue("colour survives", red.red > red.green * 2.5f)
        assertTrue("the rim may shine", relativeLuminance(GlassTone.apply(Color.White, 1f)) > 0.2)
    }

    private fun show(tier: Boolean, paint: DrawScopeBlock) {
        compose.setContent { NanaTheme { val b = rememberGlassBackdrop()
            androidx.compose.runtime.CompositionLocalProvider(LocalGlass provides GlassConfig(b, tier)) {
                AppChrome(Tab.HOME, {}, DemoLibrary.tracks(compose.activity)[1], true, {}, {}, contentModifier = Modifier.glassSource(b)) { Box(Modifier.fillMaxSize().drawBehind { paint() }) } } } }
        repeat(20) { Thread.sleep(15); compose.waitForIdle() }
    }

    /** Real pixels: over white, a busy stripe pattern and a colourful cover, the glass under the labels stays dark enough. */
    @Test fun renderedGlassKeepsContrastBendsLightAndIsNeverBlank() {
        val cover = BitmapFactory.decodeFile(File("src/main/res/drawable-nodpi").listFiles { f -> f.name.endsWith(".jpg") }!!.minByOrNull { it.name }!!.path).asImageBitmap()
        var which by androidx.compose.runtime.mutableStateOf(0)
        show(true) { when (which) {
            0 -> drawRect(Color.White)
            1 -> { drawRect(Color.White); for (i in 0..60) drawRect(if (i % 2 == 0) Color(0xFFFF2030) else Color(0xFF10D0FF), androidx.compose.ui.geometry.Offset(i * 26f, 0f), Size(13f, size.height)) }
            else -> drawImage(cover, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        } }
        val names = listOf("white", "stripes", "cover")
        for (i in names.indices) { which = i; compose.waitForIdle()
            val p = WindowPicture.of(compose.activity); File("build/outputs/glass/tone").mkdirs(); File("build/outputs/glass/tone/${names[i]}.png").outputStream().use { p.compress(Bitmap.CompressFormat.PNG, 100, it) }
            // The gap between "My Music" and "Settings", and the middle of the mini-player: glass only, no letters.
            val h = p.height; var worst = 99.0; var lit = 0
            for (x in 420..600 step 6) { val c = Color(p.getPixel(x, h - 2 * (12 + 62 + 10 + 28))); worst = minOf(worst, contrast(Color.White, c)); if (relativeLuminance(c) > 0.0005) lit++ }
            println("CONTRAST rendered ${names[i]}: worst %.2f, lit $lit/31".format(worst)); assertTrue("${names[i]} $worst", worst >= 4.5); assertTrue("${names[i]} shows something", lit > 15)
        }
    }

    @Test fun theShaderIsAcceptedAndReused() {
        val e = LiquidEffect.create(2f); assertNotNull(e)
        val p = GlassPieces().apply { set(0, 0f, 0f, 200f, 100f, 50f, 1f); clear(1); clear(2) }; val m = GlassMood()
        val a = e!!.update(p, m, 0, 0); assertSame("nothing changed, nothing made", a, e.update(p, m, 0, 0)); m.merge = 5f; assertNotSame(a, e.update(p, m, 0, 0))
    }

}
private typealias DrawScopeBlock = androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit
