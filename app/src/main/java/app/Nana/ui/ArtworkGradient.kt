package app.Nana.ui

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector4D
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import app.Nana.data.Art
import app.Nana.data.Track
import app.Nana.ui.components.artModel
import app.Nana.ui.theme.GradientColors
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Cover swatches keyed by artwork identity: each cover is decoded (≈96 px) and analysed once. */
object GradientCache {
    private val cache = android.util.LruCache<String, LongArray>(128)
    fun key(art: Art): String = when (art) { is Art.Res -> "res:" + art.id; is Art.Audio -> art.uri }
    fun get(art: Art): Pair<Color, Color?>? = cache.get(key(art))?.let { Color(it[0].toInt()) to if (it[1] == 0L) null else Color(it[1].toInt()) }
    fun put(art: Art, v: Pair<Color, Color?>) { cache.put(key(art), longArrayOf(v.first.toArgb().toLong(), v.second?.toArgb()?.toLong() ?: 0L)) }
    fun clear() = cache.evictAll()
}

/** Dominant (vibrant) and companion (muted/dark) cover colors, or null while loading or when there is no artwork. */
@Composable
fun rememberCoverSwatches(track: Track?): Pair<Color, Color?>? {
    val ctx = LocalContext.current
    val art = track?.art
    var value by remember(art) { mutableStateOf(art?.let { GradientCache.get(it) }) }
    LaunchedEffect(art) {
        if (art == null || value != null) return@LaunchedEffect
        val result = ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(artModel(art)).size(96).allowHardware(false).build())
        val bmp = (result.drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        val swatches = withContext(Dispatchers.Default) {
            val p = Palette.from(bmp).maximumColorCount(16).generate()
            val dom = p.vibrantSwatch ?: p.darkVibrantSwatch ?: p.dominantSwatch
            val comp = p.darkMutedSwatch ?: p.mutedSwatch ?: p.darkVibrantSwatch
            app.Nana.perf.PerfTrace.hit("gradient.compute")
            dom?.let { Color(it.rgb) to comp?.let { c -> Color(c.rgb) } }
        } ?: return@LaunchedEffect
        GradientCache.put(art, swatches)
        value = swatches
    }
    return value
}

/**
 * The Now Playing backdrop. Colors are Animatables read only inside [draw], so a 400 ms cross-fade between covers
 * redraws the background without recomposing the Now Playing screen.
 */
@Stable
class NowPlayingBackdrop internal constructor(
    private val top: Animatable<Color, AnimationVector4D>,
    private val corner: Animatable<Color, AnimationVector4D>,
    private val base: State<Color>,
) {
    /** Current (animated) top color; for tests. */
    val currentTop: Color get() = top.value

    private var fall: Brush? = null; private var glow: Brush? = null
    private var made = Triple(Color.Unspecified, Color.Unspecified, Color.Unspecified); private var madeFor = androidx.compose.ui.geometry.Size.Unspecified

    /** [alpha] and [from] (the card's top edge) move while the player opens; the brushes are made once per cover. */
    fun draw(scope: DrawScope, alpha: Float = 1f, from: Float = 0f) = with(scope) {
        if (alpha <= 0f) return@with
        val b = base.value
        val t = top.value; val c = corner.value
        if (t != b && (made.first != t || made.second != c || made.third != b || madeFor != size)) {
            fall = Brush.verticalGradient(0f to t, 0.65f to b, startY = 0f, endY = size.height)
            glow = Brush.radialGradient(listOf(c.copy(alpha = 0.45f), Color.Transparent), Offset(size.width * 0.9f, 0f), size.width * 0.75f)
            made = Triple(t, c, b); madeFor = size
            app.Nana.perf.PerfTrace.hit("NowPlaying.brush")
        }
        translate(0f, from) {
            drawRect(b, alpha = alpha)
            if (t != b) { drawRect(fall!!, alpha = alpha); drawRect(glow!!, alpha = alpha) }
        }
        app.Nana.perf.PerfTrace.hit("NowPlaying.backdropDraw")
    }
}

@Composable
fun rememberBackdrop(target: GradientColors, base: Color, reduceMotion: Boolean): NowPlayingBackdrop {
    val top = remember { androidx.compose.animation.Animatable(target.top) }
    val corner = remember { androidx.compose.animation.Animatable(target.corner) }
    val baseState = rememberUpdatedState(base)
    LaunchedEffect(target, reduceMotion) {
        if (reduceMotion) { top.snapTo(target.top); corner.snapTo(target.corner); return@LaunchedEffect }
        launch { top.animateTo(target.top, tween(450, easing = androidx.compose.animation.core.EaseInOut)) }
        launch { corner.animateTo(target.corner, tween(450, easing = androidx.compose.animation.core.EaseInOut)) }
    }
    return remember { NowPlayingBackdrop(top, corner, baseState) }
}

@Composable
fun rememberStaticBackdrop(c: Color): NowPlayingBackdrop = rememberBackdrop(GradientColors(c, c), c, true)
