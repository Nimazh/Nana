package app.Nana.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import app.Nana.R
import app.Nana.ui.theme.Nana
import app.Nana.ui.theme.LocalPalette
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.draw.drawBehind
import app.Nana.ui.glass.GlassPieces
import app.Nana.ui.glass.GlassTone
import app.Nana.ui.player.MotionMath
import app.Nana.ui.player.MotionSpec
import app.Nana.ui.player.PlayerMotion
import app.Nana.ui.theme.legible
import kotlin.math.max
import kotlin.math.min

/*
 * Nana's tab bar, rebuilt in Compose after the behaviour of the iOS 26 Liquid Glass tab bar (not Apple's renderer):
 *  - Home, My Music and Settings share one glass capsule; Search sits alone on a circle at the trailing end.
 *  - The mini-player is a bottom accessory: its own capsule above the bar while a track is loaded.
 *  - Scrolling down minimizes the bar to the selected tab's icon and moves the accessory inline (cover + play/pause).
 *    Scrolling up, reaching the top, or tapping the collapsed tab restores it.
 * The glass itself is drawn by [GlassField] underneath: one surface for all pieces and for the player's capsule, so they
 * can flow together. Geometry comes from one progress value read only in layout and draw.
 */

/** Collapse state for the dock. Written by nested scroll; the dock animates toward it. */
@Stable
class DockState {
    var collapsed by mutableStateOf(false)
        private set
    fun collapse() { collapsed = true }
    fun expand() { collapsed = false }

    private var accumulated = 0f

    /** Minimize on scroll: direction with a small threshold, so tiny movements never flicker the bar. */
    fun connection(density: Density) = object : NestedScrollConnection {
        private val downThreshold = with(density) { 28.dp.toPx() }
        private val upThreshold = with(density) { 20.dp.toPx() }
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            val dy = consumed.y
            if (dy < 0f) {
                accumulated = min(accumulated, 0f) + dy
                if (accumulated < -downThreshold) collapse()
            } else if (dy > 0f) {
                accumulated = max(accumulated, 0f) + dy
                if (accumulated > upThreshold) expand()
            }
            // Pulling past the top of a list (nothing left to consume) restores the bar.
            if (available.y > 0f && dy == 0f) { accumulated = 0f; expand() }
            return Offset.Zero
        }
    }
}

@Composable
fun rememberDockState() = remember { DockState() }

/** Collapse progress of the dock (0 = expanded, 1 = minimized), for content that fades with it. Read it in draw/layout. */
val LocalDockProgress = staticCompositionLocalOf<() -> Float> { { 0f } }

internal object DockMetrics {
    val BarHeight = 62.dp          // expanded tab capsule: icon over one-word label
    val Collapsed = 56.dp          // minimized row: circles and the inline accessory
    val AccessoryHeight = 56.dp
    val Gap = 10.dp
    val LensInset = 4.dp           // lens radius = piece radius - inset: concentric
}

/** Height reserved under content so the last row clears the dock in both states (the expanded one is taller). */
fun dockReserve(hasAccessory: Boolean): Dp =
    DockMetrics.BarHeight + (if (hasAccessory) DockMetrics.AccessoryHeight + DockMetrics.Gap else 0.dp)

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun lerpRect(a: Rect, b: Rect, t: Float) = Rect(lerp(a.left, b.left, t), lerp(a.top, b.top, t), lerp(a.right, b.right, t), lerp(a.bottom, b.bottom, t))

/** Rects of the three pieces in LTR coordinates (mirrored for RTL by the caller). */
internal class DockGeometry(val width: Float, val bar: Float, val small: Float, val acc: Float, val gap: Float, val hasAccessory: Boolean) {
    fun height(p: Float) = lerp(if (hasAccessory) acc + gap + bar else bar, small, p)
    fun search(p: Float): Rect {
        val h = height(p); val d = lerp(bar, small, p)
        return Rect(width - d, h - d, width, h)
    }
    fun capsule(p: Float): Rect {
        val h = height(p); val rowH = lerp(bar, small, p)
        val expanded = Rect(0f, h - rowH, width - bar - gap, h)
        val collapsed = Rect(0f, h - rowH, small, h)
        return lerpRect(expanded, collapsed, p)
    }
    fun accessory(p: Float): Rect {
        val h = height(p)
        val expanded = Rect(0f, 0f, width, acc)
        val collapsed = Rect(small + gap, h - small, width - small - gap, h)
        return lerpRect(expanded, collapsed, p)
    }
    fun pieces(p: Float): List<Rect> = buildList { add(capsule(p)); add(search(p)); if (hasAccessory) add(accessory(p)) }
}

private fun Rect.mirror(width: Float, rtl: Boolean) = if (!rtl) this else Rect(width - right, top, width - left, bottom)

/** Shared by the dock (which measures) and the glass field (which draws): where the pieces are, in root px. */
@Stable
class DockScene {
    internal var geometry by mutableStateOf<DockGeometry?>(null)
    internal var origin by mutableStateOf(Offset.Zero)
    internal var progress: () -> Float = { 0f }
    internal var alpha: () -> Float = { 1f }
    internal var rtl = false

    /** The dock's glass. While the player is out, its capsule is the player's own piece (2), drawn by [PlayerMotion]. */
    internal fun fill(out: GlassPieces, player: PlayerMotion?) {
        out.clear(0); out.clear(1); out.clear(2)
        val g = geometry ?: return
        val p = progress(); val out01 = player != null && player.engaged && !player.reduce
        val q = if (out01) player!!.p() else 0f
        val dy = MotionSpec.DOCK_SINK_DP * MotionMath.dockSink(q) * (player?.density?.density ?: 1f) + (if (out01) player!!.dockDipY() else 0f)
        val fade = alpha() * MotionMath.dockFade(q)
        fun put(i: Int, r: Rect, y: Float, a: Float) { val m = r.mirror(g.width, rtl); out.set(i, origin.x + m.left, origin.y + m.top + y, origin.x + m.right, origin.y + m.bottom + y, m.height / 2f, a) }
        put(0, g.capsule(p), dy, fade); put(1, g.search(p), dy, fade)
        if (g.hasAccessory && !out01) put(2, g.accessory(p), 0f, alpha())
    }
}

/** All floating glass at the bottom of the screen, drawn once: dock pieces plus the player while it is still a capsule. */
@Composable
internal fun GlassField(scene: DockScene, player: PlayerMotion?, modifier: Modifier = Modifier) {
    val renderer = app.Nana.ui.glass.rememberGlassRenderer()
    val palette = app.Nana.ui.theme.LocalPaletteState.current
    Spacer(modifier.drawBehind {
        scene.fill(renderer.pieces, player)
        player?.fillGlass(renderer.pieces, renderer.mood)
        renderer.draw(this, palette.value)
    })
}

/**
 * The dock: tab capsule, search circle and optional accessory. [accessory] gets a modifier sized by the dock.
 */
@Composable
fun GlassDock(
    current: Tab,
    onTab: (Tab) -> Unit,
    onSearch: () -> Unit,
    state: DockState,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    scene: DockScene = remember { DockScene() },
    player: PlayerMotion? = null,
    accessory: (@Composable () -> Unit)? = null,
) {
    app.Nana.perf.TraceRecompose("Dock")
    val collapsed = state.collapsed
    val progress = remember { Animatable(if (collapsed) 1f else 0f) }
    val alpha = remember { Animatable(1f) }
    LaunchedEffect(collapsed, reduceMotion) {
        val target = if (collapsed) 1f else 0f
        if (progress.value == target) return@LaunchedEffect
        if (reduceMotion) {
            // Remove animations / Reduce motion: a short fade-through instead of moving shapes.
            alpha.animateTo(0f, tween(70)); progress.snapTo(target); alpha.animateTo(1f, tween(90))
        } else {
            // One interruptible spring for every shape; no bounce, so nothing overshoots the inset layout.
            progress.animateTo(target, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f))
        }
    }
    val p: () -> Float = { progress.value.coerceIn(0f, 1f) }
    val density = LocalDensity.current
    val hasAccessory = accessory != null
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    // Plain holder for measuring; the scene's copy is state and changes only when the width or the accessory does.
    val holder = remember { arrayOfNulls<DockGeometry>(1) }
    scene.progress = p; scene.alpha = { alpha.value }; scene.rtl = rtl
    // The dock's own pieces sink and fade when the player leaves; the capsule stays, it is the player.
    val leaving = Modifier.graphicsLayer {
        val out = player != null && player.engaged && !player.reduce; val q = if (out) player!!.p() else 0f
        translationY = MotionSpec.DOCK_SINK_DP.dp.toPx() * MotionMath.dockSink(q) + (if (out) player!!.dockDipY() else 0f); this.alpha = MotionMath.dockFade(q)
    }
    CompositionLocalProvider(LocalDockProgress provides p) {
        Layout(
            modifier = modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .graphicsLayer { this.alpha = alpha.value }
                .onPlaced { scene.origin = it.positionInRoot() },
            content = {
                Box(Modifier.layoutId("capsule").then(leaving)) { TabCapsule(current, onTab, collapsed, { state.expand() }, p) }
                Box(Modifier.layoutId("search").then(leaving)) { SearchCircle(current == Tab.SEARCH, onSearch) }
                if (accessory != null) Box(Modifier.layoutId("accessory"), propagateMinConstraints = true) { accessory() }
            },
        ) { measurables, constraints ->
            val cw = constraints.maxWidth.toFloat()
            val g = holder[0]?.takeIf { it.width == cw && it.hasAccessory == hasAccessory } ?: with(density) {
                DockGeometry(cw, DockMetrics.BarHeight.toPx(), DockMetrics.Collapsed.toPx(), DockMetrics.AccessoryHeight.toPx(), DockMetrics.Gap.toPx(), hasAccessory)
            }.also { holder[0] = it; scene.geometry = it }
            val pv = p()
            val rects = mapOf("capsule" to g.capsule(pv), "search" to g.search(pv), "accessory" to g.accessory(pv))
            val placed = measurables.map { m ->
                val r = rects.getValue(m.layoutId as String)
                val c = androidx.compose.ui.unit.Constraints.fixed(r.width.toInt().coerceAtLeast(0), r.height.toInt().coerceAtLeast(0))
                m.measure(c) to r
            }
            layout(cw.toInt(), g.height(pv).toInt()) {
                // placeRelative mirrors x in RTL, so Search sits at the trailing end in both directions.
                placed.forEach { (pl, r) -> pl.placeRelative(r.left.toInt(), r.top.toInt()) }
            }
        }
    }
}

@Composable
private fun SearchCircle(selected: Boolean, onSearch: () -> Unit) {
    val label = stringResource(R.string.nav_search)
    Box(
        Modifier
            .fillMaxSize()
            .clip(androidx.compose.foundation.shape.CircleShape)
            .selectable(selected = selected, role = Role.Tab, onClick = onSearch)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.fillMaxSize().padding(DockMetrics.LensInset).drawBehind { lens(size) })
        Icon(Tab.SEARCH.icon, null, tint = if (selected) glassAccent() else Nana.Text, modifier = Modifier.size(24.dp))
    }
}

private val LensRim = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.40f), 0.5f to Color.White.copy(alpha = 0.10f), 1f to Color.White.copy(alpha = 0.24f))

/** The clear lens behind the selected tab: a hint of fill and a bright rim, concentric with its piece. */
private fun DrawScope.lens(size: Size, topLeft: Offset = Offset.Zero) {
    val rad = size.height / 2f; val line = 1.dp.toPx()
    drawRoundRect(Color.White, topLeft, size, CornerRadius(rad, rad), alpha = GlassTone.LENS_FILL)
    translate(topLeft.x, topLeft.y) { drawRoundRect(LensRim, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(rad - line / 2), style = Stroke(line)) }
}

/** Accent for icons on glass: the theme's accent, lightened only as far as 4.5:1 on the brightest glass needs. */
@Composable
internal fun glassAccent(): Color { val a = LocalPalette.current.accent; return remember(a) { legible(a, GlassTone.worst, 4.5) } }

/** Shape of the travelling lens for its position [at] and the liquid [trail] behind it, in tab widths. */
internal object LensMath {
    const val MAX_STRETCH = 0.55f; const val MAX_SQUASH = 0.16f
    /** Positive while the tail is behind (moving), negative when it has run past (arriving). [heading] is 1 or -1. */
    private fun behind(at: Float, trail: Float, heading: Float) = ((at - trail) * heading).coerceIn(-MAX_SQUASH, MAX_STRETCH)
    fun left(at: Float, trail: Float, heading: Float = if (at >= trail) 1f else -1f): Float { val b = behind(at, trail, heading); return if (b < 0f) at - b * 0.5f else if (heading > 0f) at - b else at }
    fun right(at: Float, trail: Float, heading: Float = if (at >= trail) 1f else -1f): Float { val b = behind(at, trail, heading); return at + 1f + if (b < 0f) b * 0.5f else if (heading > 0f) 0f else b }
    /** The liquid keeps its volume: longer is thinner, shorter is a little fuller. */
    fun squeeze(at: Float, trail: Float, heading: Float = if (at >= trail) 1f else -1f): Float { val b = behind(at, trail, heading); return if (b >= 0f) 0.10f * b / MAX_STRETCH else 0.05f * b / MAX_SQUASH }
    /** Icons under the lens are magnified a little. */
    fun magnify(tab: Int, at: Float) = 1f + 0.10f * (1f - kotlin.math.abs(tab - at)).coerceIn(0f, 1f)
}

private val CapsuleTabs = listOf(Tab.HOME, Tab.TRACKS, Tab.LIBRARY, Tab.SETTINGS)

/** The tabs the main pager shows, in dock order. */
val PagerTabs: List<Tab> get() = CapsuleTabs

/**
 * While the main pager is on screen: its live position (page + offset fraction), so the lens follows the finger in the
 * draw phase. Null elsewhere (Search, detail screens): the lens animates on its own.
 */
val LocalTabPagerPosition = androidx.compose.runtime.staticCompositionLocalOf<(() -> Float)?> { null }

/**
 * Home, My Music and Settings on one capsule. Expanded: icon over a one-word label, lens behind the selection.
 * Minimized: only the selected tab's icon; tapping it restores the bar. Positions and fades read progress in
 * layout/draw only.
 */
@Composable
private fun TabCapsule(current: Tab, onTab: (Tab) -> Unit, collapsed: Boolean, onExpand: () -> Unit, p: () -> Float) {
    val selectedIndex = CapsuleTabs.indexOf(current).let { if (it < 0) -1 else it }
    val still = app.Nana.ui.glass.LocalReduceMotion.current
    val lensIndex = remember { Animatable(selectedIndex.coerceAtLeast(0).toFloat()) }
    LaunchedEffect(selectedIndex, still) { if (selectedIndex >= 0) { if (still) lensIndex.snapTo(selectedIndex.toFloat()) else lensIndex.animateTo(selectedIndex.toFloat(), spring(stiffness = 420f, dampingRatio = 0.82f)) } }
    val shown = if (selectedIndex >= 0) CapsuleTabs[selectedIndex] else Tab.HOME
    val pagerPosition = LocalTabPagerPosition.current
    val expandLabel = stringResource(R.string.cd_show_tabs, stringResource(shown.label))
    val inset = with(LocalDensity.current) { DockMetrics.LensInset.toPx() }
    val lastTab = (CapsuleTabs.size - 1).toFloat()
    val at: () -> Float = { pagerPosition?.invoke()?.coerceIn(0f, lastTab) ?: lensIndex.value }
    // The tail of the lens is pulled along on a softer spring, like liquid rubber. It runs only while something moves,
    // outside composition.
    var trail by remember { mutableFloatStateOf(at()) }
    var heading by remember { mutableFloatStateOf(1f) }
    val tail = remember { app.Nana.ui.lyrics.SpringStep() }
    val latestAt by rememberUpdatedState(at)
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        snapshotFlow { latestAt() }.collect {
            var v = 0f; var last = -1L; var seen = trail
            while (kotlin.math.abs(latestAt() - trail) > 0.002f || kotlin.math.abs(v) > 0.02f) withFrameNanos { now ->
                if (last > 0) {
                    val to = latestAt()
                    if (kotlin.math.abs(to - seen) > 0.0005f) { heading = if (to > seen) 1f else -1f; seen = to }
                    // An exact step for any frame length; a little underdamped, so the lens squeezes once when it arrives.
                    tail.step(trail - to, v, ((now - last) / 1e9f).coerceIn(0f, 0.05f), 0.60f, 300f); trail = to + tail.x; v = tail.v
                }
                last = now
            }
            trail = latestAt()
        }
    }
    Layout(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (collapsed) Modifier.clickable(onClickLabel = expandLabel, role = Role.Button, onClick = onExpand)
                    .clearAndSetSemantics { contentDescription = expandLabel; role = Role.Button; onClick(expandLabel) { onExpand(); true } }
                else Modifier.selectableGroup()
            )
            .drawBehind {
                if (selectedIndex < 0) return@drawBehind
                val pv = p()
                val n = CapsuleTabs.size
                val itemW = size.width / n
                val x = at(); val tail = if (still) x else trail
                val thin = LensMath.squeeze(x, tail, heading) * size.height / 2f
                val expanded = Rect((LensMath.left(x, tail, heading) * itemW + inset).coerceAtLeast(inset), inset + thin, (LensMath.right(x, tail, heading) * itemW - inset).coerceAtMost(size.width - inset), size.height - inset - thin)
                val small = Rect(inset, inset, size.width - inset, size.height - inset)
                val r = lerpRect(expanded, small, pv)
                val left = if (layoutDirection == LayoutDirection.Rtl) size.width - r.right else r.left
                lens(r.size, Offset(left, r.top))
            },
        content = {
            CapsuleTabs.forEachIndexed { i, tab ->
                TabItem(tab, tab == current, collapsed, { onTab(tab) }, p, isShownWhenCollapsed = tab == shown) { if (still || selectedIndex < 0) 1f else LensMath.magnify(i, at()) }
            }
        },
    ) { measurables, constraints ->
        val w = constraints.maxWidth; val h = constraints.maxHeight
        val pv = p()
        val n = measurables.size
        val itemW = w / n
        val placeables = measurables.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(max(itemW, h), h)) }
        layout(w, h) {
            placeables.forEachIndexed { i, pl ->
                val expandedX = i * itemW + (itemW - pl.width) / 2f
                val collapsedX = (w - pl.width) / 2f
                pl.placeRelative(lerp(expandedX, collapsedX, pv).toInt(), 0)
            }
        }
    }
}

@Composable
private fun TabItem(tab: Tab, selected: Boolean, collapsed: Boolean, onClick: () -> Unit, p: () -> Float, isShownWhenCollapsed: Boolean, magnify: () -> Float) {
    val label = stringResource(tab.label)
    // Only the selected icon carries the accent; labels stay white so they read over any backdrop.
    val iconTint = if (selected) glassAccent() else Nana.Text
    val tint = Nana.Text
    Box(
        Modifier
            .fillMaxSize()
            .then(if (collapsed) Modifier.clearAndSetSemantics {} else Modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick).semantics { contentDescription = label })
            .graphicsLayer { alpha = if (isShownWhenCollapsed) 1f else (1f - p() * 2.2f).coerceIn(0f, 1f) },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(tab.icon, null, tint = iconTint, modifier = Modifier.size(24.dp).graphicsLayer { translationY = p() * 8.dp.toPx(); val k = magnify(); scaleX = k; scaleY = k })
            Text(
                label, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp), color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp).graphicsLayer { alpha = (1f - p() * 1.8f).coerceIn(0f, 1f) },
            )
        }
    }
}
