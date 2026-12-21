package app.luma.ui.components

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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import app.luma.R
import app.luma.ui.theme.Nana
import app.luma.ui.theme.LocalPalette
import dev.chrisbanes.haze.hazeChild
import kotlin.math.max
import kotlin.math.min

/*
 * Nana's tab bar, rebuilt in Compose after the behaviour of the iOS 26 Liquid Glass tab bar (not Apple's renderer):
 *  - Home, My Music and Settings share one glass capsule; Search sits alone on a circle at the trailing end.
 *  - The mini-player is a bottom accessory: its own capsule above the bar while a track is loaded.
 *  - Scrolling down minimizes the bar to the selected tab's icon and moves the accessory inline (cover + play/pause).
 *    Scrolling up, reaching the top, or tapping the collapsed tab restores it.
 * All three pieces are one glass container: a single Haze area whose shape is the union of the pieces, so the
 * backdrop is captured once and blurred once. Geometry comes from one progress value read only in layout and draw.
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

/** Union of the glass pieces as one shape: the single Haze area and the fallback fill both use it. */
private class DockUnionShape(private val geometry: () -> DockGeometry?, private val progress: () -> Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val g = geometry() ?: return Outline.Rectangle(size.toRect())
        val p = progress().coerceIn(0f, 1f)
        val path = Path()
        g.pieces(p).forEach { r ->
            val m = r.mirror(size.width, layoutDirection == LayoutDirection.Rtl)
            val rad = m.height / 2f
            path.addRoundRect(RoundRect(m, CornerRadius(rad, rad)))
        }
        return Outline.Generic(path)
    }
}

private fun DrawScope.piece(r: Rect, fill: Color?) {
    val rad = r.height / 2f
    if (fill != null) drawRoundRect(fill, r.topLeft, r.size, CornerRadius(rad, rad))
    // Rim: brighter upper edge, darker lower edge, drawn in the piece's own height so it stays concentric.
    val stroke = 1.dp.toPx()
    val brush = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.30f), 0.45f to Color.White.copy(alpha = 0.06f),
        0.62f to Color.Black.copy(alpha = 0.10f), 1f to Color.Black.copy(alpha = 0.42f),
        startY = r.top, endY = r.bottom,
    )
    val half = stroke / 2
    drawRoundRect(brush, Offset(r.left + half, r.top + half), Size(r.width - stroke, r.height - stroke), CornerRadius(rad - half, rad - half), style = Stroke(stroke))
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
    accessory: (@Composable () -> Unit)? = null,
) {
    app.luma.perf.TraceRecompose("Dock")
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
    val cfg = LocalGlass.current
    val live = cfg.blur && cfg.state != null && liveBlurSupported()
    val density = LocalDensity.current
    val hasAccessory = accessory != null
    // Plain holder, not state: written in measure, read in draw and by the Haze shape in the same frame.
    val holder = remember { arrayOfNulls<DockGeometry>(1) }
    val shape = remember { DockUnionShape({ holder[0] }, p) }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl

    val fallback = LocalPalette.current.glassFallback
    val glass = if (live) Modifier.hazeChild(cfg.state!!, shape, GlassStyle) else Modifier
    CompositionLocalProvider(LocalDockProgress provides p) {
        Layout(
            modifier = modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .graphicsLayer { this.alpha = alpha.value }
                .then(glass)
                .drawBehind {
                    val g = holder[0] ?: return@drawBehind
                    val pv = p()
                    g.pieces(pv).forEach { piece(it.mirror(size.width, rtl), if (live) null else fallback) }
                },
            content = {
                Box(Modifier.layoutId("capsule")) { TabCapsule(current, onTab, collapsed, { state.expand() }, p) }
                Box(Modifier.layoutId("search")) { SearchCircle(current == Tab.SEARCH, onSearch) }
                if (accessory != null) Box(Modifier.layoutId("accessory"), propagateMinConstraints = true) { accessory() }
            },
        ) { measurables, constraints ->
            val cw = constraints.maxWidth.toFloat()
            val g = holder[0]?.takeIf { it.width == cw && it.hasAccessory == hasAccessory } ?: with(density) {
                DockGeometry(cw, DockMetrics.BarHeight.toPx(), DockMetrics.Collapsed.toPx(), DockMetrics.AccessoryHeight.toPx(), DockMetrics.Gap.toPx(), hasAccessory)
            }.also { holder[0] = it }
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
        Icon(Tab.SEARCH.icon, null, tint = if (selected) Nana.Accent else Nana.Text, modifier = Modifier.size(24.dp))
    }
}

/** The quiet lens behind the selected tab: a clearer fill and a thin rim, concentric with its piece. */
private fun DrawScope.lens(size: Size, topLeft: Offset = Offset.Zero) {
    val rad = size.height / 2f
    drawRoundRect(Color.White.copy(alpha = 0.11f), topLeft, size, CornerRadius(rad, rad))
    drawRoundRect(Color.White.copy(alpha = 0.16f), topLeft, size, CornerRadius(rad, rad), style = Stroke(1.dp.toPx()))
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
    val lensIndex = remember { Animatable(selectedIndex.coerceAtLeast(0).toFloat()) }
    LaunchedEffect(selectedIndex) { if (selectedIndex >= 0) lensIndex.animateTo(selectedIndex.toFloat(), spring(stiffness = 520f, dampingRatio = Spring.DampingRatioNoBouncy)) }
    val shown = if (selectedIndex >= 0) CapsuleTabs[selectedIndex] else Tab.HOME
    val pagerPosition = LocalTabPagerPosition.current
    val expandLabel = stringResource(R.string.cd_show_tabs, stringResource(shown.label))
    val inset = with(LocalDensity.current) { DockMetrics.LensInset.toPx() }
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
                val at = pagerPosition?.invoke()?.coerceIn(0f, (n - 1).toFloat()) ?: lensIndex.value
                val expanded = Rect(at * itemW + inset, inset, (at + 1) * itemW - inset, size.height - inset)
                val small = Rect(inset, inset, size.width - inset, size.height - inset)
                val r = lerpRect(expanded, small, pv)
                val left = if (layoutDirection == LayoutDirection.Rtl) size.width - r.right else r.left
                lens(r.size, Offset(left, r.top))
            },
        content = {
            CapsuleTabs.forEach { tab ->
                TabItem(tab, tab == current, collapsed, { onTab(tab) }, p, isShownWhenCollapsed = tab == shown)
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
private fun TabItem(tab: Tab, selected: Boolean, collapsed: Boolean, onClick: () -> Unit, p: () -> Float, isShownWhenCollapsed: Boolean) {
    val label = stringResource(tab.label)
    // Only the selected icon carries the accent; labels stay white so they read over any backdrop.
    val iconTint = if (selected) Nana.Accent else Nana.Text
    val tint = Nana.Text
    Box(
        Modifier
            .fillMaxSize()
            .then(if (collapsed) Modifier.clearAndSetSemantics {} else Modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick).semantics { contentDescription = label })
            .graphicsLayer { alpha = if (isShownWhenCollapsed) 1f else (1f - p() * 2.2f).coerceIn(0f, 1f) },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(tab.icon, null, tint = iconTint, modifier = Modifier.size(24.dp).graphicsLayer { translationY = p() * 8.dp.toPx() })
            Text(
                label, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp), color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp).graphicsLayer { alpha = (1f - p() * 1.8f).coerceIn(0f, 1f) },
            )
        }
    }
}
