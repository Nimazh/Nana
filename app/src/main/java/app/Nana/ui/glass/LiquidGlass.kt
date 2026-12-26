package app.Nana.ui.glass

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.*
import app.Nana.ui.theme.LocalPaletteState
import app.Nana.ui.theme.NanaPalette
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/*
 * Nana's Liquid Glass: a small material of its own, no library.
 *
 *  - The content behind the floating layer is recorded once per frame into a GraphicsLayer ([glassSource]).
 *  - A glass surface draws that recording again through a RenderEffect limited to its own bounds ([GlassRenderer]).
 *  - Optics after iyinchao's Liquid Glass Studio and Vaso (both MIT), written new in AGSL: signed distance fields with
 *    a smooth minimum (pieces flow together like drops), a curved bezel that bends the backdrop, a little dispersion,
 *    a rim light with a direction and a darker inner edge.
 *
 * Text never gets bent: labels, icons and covers are drawn above the glass.
 */

/** What a phone gets. LIQUID bends light (Android 13+), FROSTED blurs (Android 12), SOLID is a tinted surface. */
enum class GlassTier { LIQUID, FROSTED, SOLID;
    companion object {
        fun pick(sdk: Int, enabled: Boolean) = when { !enabled || sdk < 31 -> SOLID; sdk >= 33 -> LIQUID; else -> FROSTED }
    }
}

/**
 * How much optics this phone gets, decided from real frames ([FrameWatch]) and only while nothing moves. Motion comes
 * first: a phone that misses frames loses dispersion and blur radius, never responsiveness, shape or contrast.
 */
object GlassQuality {
    const val LEVELS = 3
    /** Blur radius per level. Level 1 also drops dispersion (two of three texture reads at the rim). */
    val BLUR_DP = floatArrayOf(9f, 6f, 3f)
    @Volatile var level = 0; private set
    private var bad = 0; private var good = 0

    /** One finished motion: [frames] drawn, [late] past their deadline. Two bad ones in a row step down, twelve clean ones step up. */
    fun report(frames: Int, late: Int) {
        if (frames < 12) return
        val share = late.toFloat() / frames
        if (share > 0.08f) { good = 0; if (++bad >= 2 && level < LEVELS - 1) { level++; bad = 0 } }
        else { bad = 0; if (share < 0.01f) { if (++good >= 12 && level > 0) { level--; good = 0 } } }
    }
    /** Android says the phone is hot: start at least one step down. */
    fun hot() { if (level == 0) level = 1; good = 0 }
    internal fun reset() { level = 0; bad = 0; good = 0 }
}

/** The tone curve shared by the shader and its tests: whatever is behind, the middle of the glass stays dark enough. */
object GlassTone {
    /** Highest (gamma-2) luminance under text. White text gets over 12:1 and secondary text over 8:1 on it. */
    const val CEILING = 0.030f
    /** At the very rim, where no text sits, the bent backdrop may shine. */
    const val RIM_CEILING = 0.34f
    const val SATURATION = 1.45f
    const val GAIN = 0.66f
    const val LIFT = 0.040f
    /** White fill of the selected tab's lens, on top of the glass. */
    const val LENS_FILL = 0.04f

    /** Kotlin twin of the shader's tone(): [depth] is 1 at the rim and 0 past the bezel. */
    fun apply(c: Color, depth: Float = 0f): Color {
        val l = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
        fun ch(x: Float) = (l + (x - l) * SATURATION).coerceIn(0f, 1f) * GAIN + LIFT
        val r = ch(c.red); val g = ch(c.green); val b = ch(c.blue)
        val y = 0.2126f * r * r + 0.7152f * g * g + 0.0722f * b * b
        val d2 = depth * depth
        val cap = CEILING + (RIM_CEILING - CEILING) * d2 * d2
        val k = min(1f, sqrt(cap / y))
        return Color(r * k, g * k, b * k)
    }
    /** The lightest neutral any of the three looks reaches under a selected icon, lens included: accents must be legible on it. */
    val worst: Color = Color(0.232f, 0.232f, 0.232f)
}

internal const val LIQUID_AGSL = """
uniform shader content;
uniform float4 a;
uniform float4 b;
uniform float4 c;
uniform float3 radius;
uniform float3 fade;
uniform float merge;
uniform float squircle;
uniform float bezel;
uniform float bend;
uniform float split;
uniform float2 light;
uniform float flow;
uniform float glow;
uniform float dp;

float box(float2 p, float4 r, float rad, float sq) {
    float2 q = abs(p - (r.xy + r.zw) * 0.5) - (r.zw - r.xy) * 0.5 + rad;
    float2 m = max(q, float2(0.0));
    float2 s = m * m;
    float corner = mix(length(m), sqrt(sqrt(dot(s, s))), sq);
    return min(max(q.x, q.y), 0.0) + corner - rad;
}
float dock(float2 p) { return min(box(p, a, radius.x, 0.0), box(p, b, radius.y, 0.0)); }
float field(float2 p) {
    float d = dock(p);
    float e = box(p, c, radius.z, squircle);
    float h = clamp(0.5 + 0.5 * (e - d) / merge, 0.0, 1.0);
    return mix(e, d, h) - merge * h * (1.0 - h);
}
float3 tone(float3 k, float depth) {
    float l = dot(k, float3(0.2126, 0.7152, 0.0722));
    k = clamp(l + (k - l) * SATURATION, 0.0, 1.0) * GAIN + LIFT;
    float y = dot(k * k, float3(0.2126, 0.7152, 0.0722));
    float d2 = depth * depth;
    return k * min(1.0, sqrt(mix(CEILING, RIM_CEILING, d2 * d2) / y));
}
half4 main(float2 p) {
    float d = field(p);
    float dd = dock(p);
    float de = box(p, c, radius.z, squircle);
    float near = clamp(0.5 + 0.5 * (dd - de) / max(merge, 1.0), 0.0, 1.0);
    float show = mix(fade.x, fade.z, near);
    if (d > 0.5) {
        float sh = 0.30 * exp(-d / (9.0 * dp)) * (1.0 - smoothstep(10.0 * dp, 22.0 * dp, d)) * show;
        return half4(0.0, 0.0, 0.0, sh);
    }
    float cover = clamp(0.5 - d, 0.0, 1.0);
    float3 k;
    if (d < -bezel) {
        k = tone(float3(content.eval(p).rgb), 0.0);
    } else {
        float2 n = float2(field(p + float2(1.0, 0.0)) - field(p - float2(1.0, 0.0)), field(p + float2(0.0, 1.0)) - field(p - float2(0.0, 1.0)));
        n = n / max(length(n), 0.0001);
        float depth = clamp(1.0 + d / bezel, 0.0, 1.0);
        float2 o = -n * bend * (1.0 - sqrt(max(0.0, 1.0 - depth * depth)));
        o.y += flow * 7.0 * dp * depth;
        if (split > 0.0) {
            k = float3(content.eval(p + o * (1.0 + split)).r, content.eval(p + o).g, content.eval(p + o * (1.0 - split)).b);
        } else {
            k = float3(content.eval(p + o).rgb);
        }
        k = tone(k, depth);
        float facing = dot(n, light);
        float line = smoothstep(-1.7 * dp, -0.5 * dp, d);
        float spec = 0.12 + 0.62 * pow(max(facing, 0.0), 2.0) + 0.34 * pow(max(-facing, 0.0), 3.0);
        k *= 1.0 - 0.22 * depth * depth * (1.0 - line) * max(-facing, 0.0);
        k += 0.05 * depth * depth * depth * depth * depth * glow;
        k += line * spec * glow + 0.10 * depth * depth * depth * max(facing, 0.0) * glow;
    }
    float al = cover * show;
    return half4(half3(clamp(k, 0.0, 1.0)) * al, al);
}
"""

/** The shader source with its constants filled in (AGSL has no preprocessor). */
internal fun liquidSource(): String = LIQUID_AGSL
    .replace("RIM_CEILING", "%.4f".format(java.util.Locale.ROOT, GlassTone.RIM_CEILING)).replace("CEILING", "%.4f".format(java.util.Locale.ROOT, GlassTone.CEILING))
    .replace("SATURATION", "%.4f".format(java.util.Locale.ROOT, GlassTone.SATURATION)).replace("GAIN", "%.4f".format(java.util.Locale.ROOT, GlassTone.GAIN))
    .replace("LIFT", "%.4f".format(java.util.Locale.ROOT, GlassTone.LIFT))

/** What lies behind the glass: one recording of the screen content, shared by every surface. */
@Stable
class GlassBackdrop(internal val layer: GraphicsLayer) {
    internal var origin = Offset.Zero
    internal val surfaces = ArrayList<GlassRenderer>(3)
    /** Set while the player covers the screen: nothing is recorded or refreshed. */
    var paused = false
    /** Runs just before every frame is drawn, so scrolling content shows through without a redraw of the dock. */
    internal fun refresh() { if (!paused) for (i in surfaces.indices) surfaces[i].refresh() }
}

data class GlassConfig(val backdrop: GlassBackdrop?, val enabled: Boolean) {
    val tier: GlassTier get() = GlassTier.pick(Build.VERSION.SDK_INT, enabled && backdrop != null)
}
val LocalGlass = staticCompositionLocalOf { GlassConfig(null, false) }

@Composable
fun rememberGlassBackdrop(): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    val view = LocalView.current
    val backdrop = remember(layer) { GlassBackdrop(layer) }
    DisposableEffect(view, backdrop) {
        val l = android.view.ViewTreeObserver.OnPreDrawListener { backdrop.refresh(); true }
        view.viewTreeObserver.addOnPreDrawListener(l)
        onDispose { view.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(l) }
    }
    return backdrop
}

/** Marks the content the glass sees. */
@Composable
fun Modifier.glassSource(b: GlassBackdrop): Modifier {
    val palette = LocalPaletteState.current
    return this.onPlaced { b.origin = it.positionInRoot() }.drawWithContent {
        b.layer.record { drawRect(palette.value.bg); this@drawWithContent.drawContent() }
        drawLayer(b.layer)
    }
}

/** Up to three glass pieces in root pixels: 0 and 1 belong to the dock, 2 is the player's capsule. Reused every frame. */
class GlassPieces {
    val rect = FloatArray(12); val radius = FloatArray(3); val fade = FloatArray(3)
    fun set(i: Int, l: Float, t: Float, r: Float, b: Float, rad: Float, alpha: Float) {
        rect[i * 4] = l; rect[i * 4 + 1] = t; rect[i * 4 + 2] = r; rect[i * 4 + 3] = b
        radius[i] = min(rad, min(r - l, b - t) / 2f).coerceAtLeast(0f); fade[i] = alpha
    }
    fun set(i: Int, r: Rect, rad: Float, alpha: Float) = set(i, r.left, r.top, r.right, r.bottom, rad, alpha)
    fun clear(i: Int) { for (k in 0..3) rect[i * 4 + k] = FAR; radius[i] = 0f; fade[i] = 0f }
    fun on(i: Int) = fade[i] > 0.003f && rect[i * 4] != FAR
    companion object { const val FAR = -100_000f }
}

/** How the glass feels right now: where the light comes from and how strained the liquid is. */
class GlassMood { var merge = 0f; var lightX = -0.45f; var lightY = -0.89f; var strain = 0f; var moving = false
    /** -1..1: speed of the card, opening positive. What is seen through the rim lags behind it like liquid. */
    var flow = 0f
    /** 0 = round ends (dock, resting capsule), up to 0.2 = Apple's continuous corners (the growing card). */
    var squircle = 0f }

/**
 * Draws one group of glass pieces. The shader, blur and arrays are created once; a frame only updates uniforms. (The
 * platform wraps changed uniforms in a new small RenderEffect; when nothing changed, the old one is kept.)
 */
class GlassRenderer(private val backdrop: GlassBackdrop?, private val layer: GraphicsLayer?, wanted: GlassTier, private val density: Density, private val opaque: Boolean = false) {
    val pieces = GlassPieces()
    val mood = GlassMood()
    private val dp = density.density
    private val liquid: LiquidEffect? = if (wanted == GlassTier.LIQUID && Build.VERSION.SDK_INT >= 33) LiquidEffect.create(dp) else null
    /** A phone whose driver refuses the shader falls back to frosted glass instead of failing. */
    val tier = if (wanted == GlassTier.LIQUID && liquid == null) GlassTier.FROSTED else wanted
    private val frost: RenderEffect? = if (tier == GlassTier.FROSTED && Build.VERSION.SDK_INT >= 31) BlurEffect(22f * dp, 22f * dp, TileMode.Clamp) else null
    private val dockPath = Path(); private val cardPath = Path()
    private var left = 0; private var top = 0; private var size = IntSize.Zero
    private var visible = false
    private val rims = HashMap<Int, Brush>()
    private val fadePaint = Paint()

    private fun bounds(w: Float, h: Float): Boolean {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in 0..2) if (pieces.on(i)) { l = min(l, pieces.rect[i * 4]); t = min(t, pieces.rect[i * 4 + 1]); r = max(r, pieces.rect[i * 4 + 2]); b = max(b, pieces.rect[i * 4 + 3]) }
        if (r <= l || b <= t) return false
        val pad = 24f * dp
        val l0 = floor(max(l - pad, -pad)).toInt(); val r0 = ceil(min(r + pad, w + pad)).toInt(); val b0 = ceil(min(b + pad, h + pad)).toInt()
        var t0 = floor(max(t - pad, -pad)).toInt()
        // While the capsule grows, the surface grows in steps, so the GPU keeps its buffer for several frames.
        if (mood.moving) { val step = (h / 6f).toInt().coerceAtLeast(1); t0 = max(-pad.toInt(), b0 - ((b0 - t0 + step - 1) / step) * step) }
        left = l0; top = t0; size = IntSize(r0 - l0, b0 - t0)
        return size.width > 0 && size.height > 0
    }

    private fun record() {
        val src = backdrop ?: return; val out = layer ?: return
        out.record(density, LayoutDirection.Ltr, size) { translate(src.origin.x - left, src.origin.y - top) { drawLayer(src.layer) } }
    }
    internal fun refresh() { if (visible) record() }
    fun hide() { visible = false }

    /** For a surface whose own size is not the screen's. */
    fun drawFree(scope: DrawScope, palette: NanaPalette) = draw(scope, palette, 100_000f, 100_000f)

    fun draw(scope: DrawScope, palette: NanaPalette, w: Float = scope.size.width, h: Float = scope.size.height) = with(scope) {
        visible = tier != GlassTier.SOLID && bounds(w, h)
        when (tier) {
            GlassTier.LIQUID -> if (visible && Build.VERSION.SDK_INT >= 33) {
                layer!!.topLeft = IntOffset(left, top)
                layer.renderEffect = liquid!!.update(pieces, mood, left, top)
                record(); drawLayer(layer)
            }
            GlassTier.FROSTED -> if (visible) {
                layer!!.topLeft = IntOffset(left, top); layer.renderEffect = frost
                record()
                outline(dockPath, 0, 1); outline(cardPath, 2, 2)
                group(pieces.fade[0], dockPath, palette.glassTint); group(pieces.fade[2], cardPath, palette.glassTint)
                for (i in 0..2) if (pieces.on(i)) rim(i)
            }
            GlassTier.SOLID -> for (i in 0..2) if (pieces.on(i)) {
                shadow(i)
                drawRoundRect(if (opaque) palette.glassFallback.copy(alpha = 1f) else palette.glassFallback, at(i), size(i), corner(i), alpha = pieces.fade[i])
                rim(i)
            }
        }
        app.Nana.perf.PerfTrace.hit("glass.draw")
    }

    private fun at(i: Int) = Offset(pieces.rect[i * 4], pieces.rect[i * 4 + 1])
    private fun size(i: Int) = Size(pieces.rect[i * 4 + 2] - pieces.rect[i * 4], pieces.rect[i * 4 + 3] - pieces.rect[i * 4 + 1])
    private fun corner(i: Int) = CornerRadius(pieces.radius[i], pieces.radius[i])
    private fun outline(p: Path, from: Int, to: Int) {
        p.rewind()
        for (i in from..to) if (pieces.on(i)) p.addRoundRect(RoundRect(Rect(at(i), size(i)), corner(i)))
    }
    private fun DrawScope.group(fade: Float, path: Path, tint: Color) {
        if (fade <= 0.003f || path.isEmpty) return
        val c = drawContext.canvas
        if (fade < 0.997f) { fadePaint.alpha = fade; c.saveLayer(Rect(left.toFloat(), top.toFloat(), (left + this@GlassRenderer.size.width).toFloat(), (top + this@GlassRenderer.size.height).toFloat()), fadePaint) }
        clipPath(path) { drawLayer(layer!!); drawRect(tint, Offset(left.toFloat(), top.toFloat()), this@GlassRenderer.size.toSize()) }
        if (fade < 0.997f) c.restore()
    }
    /** Three quiet steps instead of a blur: works on every version and costs next to nothing. */
    private fun DrawScope.shadow(i: Int) {
        for (s in 1..3) { val g = (s * s) * 0.9f * dp; val a = at(i); val z = size(i)
            drawRoundRect(Color.Black, Offset(a.x - g, a.y - g + s * dp), Size(z.width + 2 * g, z.height + 2 * g), CornerRadius(pieces.radius[i] + g), alpha = (0.17f - s * 0.04f) * pieces.fade[i]) }
    }
    /** Hairline rim: brighter above, darker below. One brush per height, kept. */
    private fun DrawScope.rim(i: Int) {
        val z = size(i); val w = 1.dp.toPx(); val h = z.height.toInt()
        val b = if (mood.moving && i == 2) SolidRim else rims.getOrPut(h) { if (rims.size > 24) rims.clear(); Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.34f), 0.45f to Color.White.copy(alpha = 0.08f), 0.65f to Color.White.copy(alpha = 0.03f), 1f to Color.White.copy(alpha = 0.14f), startY = 0f, endY = h.toFloat()) }
        translate(at(i).x, at(i).y) { drawRoundRect(b, Offset(w / 2, w / 2), Size(z.width - w, z.height - w), CornerRadius((pieces.radius[i] - w / 2).coerceAtLeast(0f)), style = Stroke(w), alpha = pieces.fade[i]) }
    }
    private companion object { val SolidRim: Brush = SolidColor(Color.White.copy(alpha = 0.16f)) }
}

@RequiresApi(33)
internal class LiquidEffect private constructor(private val dp: Float) {
    private val shader = RuntimeShader(liquidSource())
    private val blurs = arrayOfNulls<android.graphics.RenderEffect>(GlassQuality.LEVELS)
    private fun blur(level: Int) = blurs[level] ?: (GlassQuality.BLUR_DP[level] * dp).let { android.graphics.RenderEffect.createBlurEffect(it, it, android.graphics.Shader.TileMode.CLAMP) }.also { blurs[level] = it }
    private val now = FloatArray(29); private val last = FloatArray(29)
    private var effect: RenderEffect? = null

    fun update(p: GlassPieces, m: GlassMood, left: Int, top: Int): RenderEffect {
        for (i in 0..11) now[i] = p.rect[i] - if (i and 1 == 0) left else top
        for (i in 0..2) { now[12 + i] = p.radius[i]; now[15 + i] = p.fade[i] }
        now[18] = max(m.merge, 0.001f); now[19] = m.squircle; now[20] = 15f * dp
        // Under strain the edge bends a little more, never enough to smear.
        val s = m.strain.coerceIn(0f, 1f)
        now[21] = 20f * dp * (1f + 0.35f * s); now[22] = if (GlassQuality.level == 0) 0.10f + 0.06f * s else 0f; now[27] = m.flow; now[28] = GlassQuality.level.toFloat()
        now[23] = m.lightX; now[24] = m.lightY; now[25] = 1f + 0.25f * s; now[26] = dp
        effect?.let { if (now.contentEquals(last)) return it }
        now.copyInto(last)
        shader.setFloatUniform("a", now[0], now[1], now[2], now[3]); shader.setFloatUniform("b", now[4], now[5], now[6], now[7]); shader.setFloatUniform("c", now[8], now[9], now[10], now[11])
        shader.setFloatUniform("radius", now[12], now[13], now[14]); shader.setFloatUniform("fade", now[15], now[16], now[17])
        shader.setFloatUniform("merge", now[18]); shader.setFloatUniform("squircle", now[19]); shader.setFloatUniform("bezel", now[20]); shader.setFloatUniform("bend", now[21])
        shader.setFloatUniform("split", now[22]); shader.setFloatUniform("light", now[23], now[24]); shader.setFloatUniform("glow", now[25]); shader.setFloatUniform("dp", now[26]); shader.setFloatUniform("flow", now[27])
        return build().also { effect = it }
    }
    private fun build() = android.graphics.RenderEffect.createChainEffect(android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content"), blur(GlassQuality.level)).asComposeRenderEffect()

    companion object {
        /** Null when this phone can't compile or run the shader. */
        fun create(dp: Float): LiquidEffect? = try { LiquidEffect(dp).also { it.update(GlassPieces(), GlassMood(), 0, 0) } } catch (t: Throwable) {
            runCatching { android.util.Log.w("NanaGlass", "no liquid glass here", t) }; null }
    }
}

@Composable
fun rememberGlassRenderer(): GlassRenderer {
    val cfg = LocalGlass.current; val density = androidx.compose.ui.platform.LocalDensity.current
    val tier = cfg.tier
    val layer = if (tier == GlassTier.SOLID) null else rememberGraphicsLayer()
    val r = remember(cfg.backdrop, layer, tier, density, cfg.enabled) { GlassRenderer(cfg.backdrop, layer, tier, density, opaque = !cfg.enabled) }
    DisposableEffect(r) { if (tier != GlassTier.SOLID) cfg.backdrop?.surfaces?.add(r); onDispose { cfg.backdrop?.surfaces?.remove(r) } }
    return r
}

/** A single free-standing piece of glass (notices). Same material and fallbacks as the dock. */
@Composable
fun Modifier.glass(radius: Dp): Modifier {
    val r = rememberGlassRenderer(); val palette = LocalPaletteState.current
    val at = remember { floatArrayOf(0f, 0f) }
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { radius.toPx() }
    return this.onPlaced { val o = it.positionInRoot(); at[0] = o.x; at[1] = o.y }
        .drawBehind {
            r.pieces.clear(1); r.pieces.clear(2); r.pieces.set(0, at[0], at[1], at[0] + size.width, at[1] + size.height, px, 1f)
            translate(-at[0], -at[1]) { r.drawFree(this, palette.value) }
        }
        .clip(androidx.compose.foundation.shape.RoundedCornerShape(radius))
}
