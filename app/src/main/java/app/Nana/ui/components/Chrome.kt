package app.Nana.ui.components

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.Nana.R
import app.Nana.data.Track
import app.Nana.ui.theme.Nana
import app.Nana.ui.theme.themedBackground
import app.Nana.ui.theme.LocalPalette
import app.Nana.ui.glass.*
import app.Nana.ui.player.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.delay

enum class Tab(val icon: ImageVector, val label: Int) {
    HOME(Icons.Rounded.Home, R.string.nav_home),
    TRACKS(Icons.Rounded.MusicNote, R.string.nav_tracks),
    LIBRARY(Icons.Rounded.LibraryMusic, R.string.nav_library),
    SEARCH(Icons.Rounded.Search, R.string.nav_search),
    SETTINGS(Icons.Rounded.Settings, R.string.nav_settings),
}

private val DockBottom = 12.dp

/** Height reserved under scrolling content so the last row scrolls fully clear of the dock, expanded or minimized. */
fun chromeReserve(hasMini: Boolean) = dockReserve(hasMini) + DockBottom + 16.dp

/**
 * The bottom accessory: cover, title, artist and play/pause on its own glass capsule. When the bar minimizes it moves
 * inline and keeps the cover, the title and play/pause; only the artist fades (layout and draw phase only).
 */
@Composable
fun MiniPlayer(
    track: Track,
    isPlaying: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    /** Hands its places to the player that grows out of it, and hides behind it. */
    motion: PlayerMotion? = null,
    previous: Track? = null,
    next: Track? = null,
    /** Swipe the cover and title: left = next, right = previous. Null disables it (e.g. screenshots). */
    onSwipe: ((Boolean) -> Unit)? = null,
    reduceMotion: Boolean = false,
) {
    val progress = LocalDockProgress.current
    // Reports a place only while the capsule rests in the dock: the player never chases a moving start.
    fun spot(set: PlayerMotion.(Rect) -> Unit) = if (motion == null) Modifier else Modifier.onPlaced { if (!motion.engaged) motion.set(it.boundsInRoot()) }
    fun fading(f: (Float) -> Float) = if (motion == null) Modifier else Modifier.graphicsLayer { alpha = if (motion.engaged && !motion.reduce) f(motion.p()) else 1f }
    if (motion != null) SideEffect { motion.miniArtistAlpha = { (1f - progress() * 2f).coerceIn(0f, 1f) } }
    Row(
        modifier
            .fillMaxSize()
            .then(spot { pill = it })
            // One soft body with the glass under it: gives way to a finger, and to the landing.
            .then(if (motion == null) Modifier else Modifier.graphicsLayer { scaleX = motion.squashX(); scaleY = motion.squashY(); translationY = motion.dipY() })
            .clip(CircleShape)
            .clickable(onClickLabel = stringResource(R.string.cd_open_now_playing), onClick = onOpen)
            .padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Cover and title swipe together (the play button stays put); the pill clips the neighbour as it slides in.
        TrackSwipe(track, previous, next, onSwipe ?: {}, Modifier.weight(1f).fillMaxHeight(), enabled = onSwipe != null, reduceMotion = reduceMotion) { t, isCurrent ->
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                // The flying cover starts exactly here, at this size, from the same decoded picture.
                Artwork(t.art, t.id, (if (isCurrent) spot { miniCover = it }.then(fading { 0f }) else Modifier).size(40.dp), CircleShape, iconSize = 18.dp, sizeHint = 40.dp)
                // The title always stays visible. As the bar minimizes only the artist fades out, and the title slides to the
                // vertical centre. Both read the dock progress in layout/draw only, so the animation never recomposes this.
                Layout(
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp).then(fading { 0f }),
                    content = {
                        Text(t.title, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = if (isCurrent) spot { miniTitle = it } else Modifier)
                        Text(
                            t.artist, style = MaterialTheme.typography.bodySmall, color = Nana.GlassSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = (if (isCurrent) spot { miniArtist = it } else Modifier).graphicsLayer { alpha = (1f - progress() * 2f).coerceIn(0f, 1f) },
                        )
                    },
                ) { measurables, constraints ->
                    val loose = constraints.copy(minWidth = 0, minHeight = 0)
                    val title = measurables[0].measure(loose)
                    val artist = measurables[1].measure(loose)
                    val height = title.height + artist.height
                    layout(constraints.maxWidth, height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
                        val p = progress().coerceIn(0f, 1f)
                        val y = (artist.height / 2f * p).toInt()
                        title.placeRelative(0, y)
                        artist.placeRelative(0, title.height + y)
                    }
                }
            }
        }
        val press = rememberGlassPress()
        PulseOnChange(isPlaying, press)
        // Clear until touched: a resting disc here would be glass on glass on glass.
        GlassButton(stringResource(if (isPlaying) R.string.cd_pause else R.string.cd_play), onToggle, fading(MotionMath::miniControls), disc = 42.dp, discAtRest = 0f, press = press) {
            PlayPauseGlyph(isPlaying, Nana.Text, 26.dp)
        }
    }
}

/** A small pulse of the disc whenever [value] changes (not on first show). */
@Composable
fun PulseOnChange(value: Boolean, press: GlassPress) {
    val still = LocalReduceMotion.current
    var before by remember { mutableStateOf(value) }
    LaunchedEffect(value) { if (before != value) { before = value; if (!still) press.bump() } }
}

data class Notice(val text: String, val id: Long = System.nanoTime())

@Composable
fun NoticePill(notice: Notice?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    var last by remember { mutableStateOf(notice) }
    if (notice != null) last = notice
    LaunchedEffect(notice?.id) {
        if (notice != null) { delay(3800); onDismiss() }
    }
    AnimatedVisibility(notice != null, modifier, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .glass(18.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(last?.text.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Nana.Text)
        }
    }
}

/**
 * Shared layout of the main screens: content underneath, the floating glass dock on top. Used by the app and by the
 * screenshot tests so both render the same geometry. Nested scroll from any content list drives minimize-on-scroll.
 */
@Composable
fun AppChrome(
    tab: Tab,
    onTab: (Tab) -> Unit,
    miniTrack: Track?,
    isPlaying: Boolean,
    onOpenNowPlaying: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    showMini: Boolean = true,
    notice: Notice? = null,
    onDismissNotice: () -> Unit = {},
    contentModifier: Modifier = Modifier,
    miniPlayer: (@Composable (Modifier) -> Unit)? = null,
    onSearch: () -> Unit = { onTab(Tab.SEARCH) },
    dockState: DockState = rememberDockState(),
    reduceMotion: Boolean = false,
    /** The player that opens out of the mini-player; null in still pictures. */
    motion: PlayerMotion? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    app.Nana.perf.TraceRecompose("Root.chrome")
    val hasMini = miniTrack != null
    val density = LocalDensity.current
    val scroll = remember(dockState, density) { dockState.connection(density) }
    Box(modifier.fillMaxSize().themedBackground()) {
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // Reserve the expanded height in both states: the list never re-lays out when the bar minimizes.
        val reserve = bottomInset + chromeReserve(hasMini)
        // Steps back while the player comes forward: smaller, rounder, dimmer. [contentModifier] wraps this, so the glass
        // sees the content exactly as it looks.
        Box(contentModifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().behindPlayer(motion).drawBehind { app.Nana.perf.PerfTrace.hit("content.redraw") }.nestedScroll(scroll)) {
                content(PaddingValues(bottom = reserve))
            }
            // The dimming is a layer of its own: only its opacity changes per frame, the lists behind are not drawn again.
            if (motion != null) Spacer(Modifier.fillMaxSize().graphicsLayer { val p = if (motion.engaged && !motion.reduce) motion.p() else 0f; alpha = MotionMath.scrim(p); stepBack(p) }.background(Color.Black))
        }
        // Scroll edge effect: content fades toward midnight as it passes under the dock, so labels stay legible
        // over bright artwork. A static gradient: drawn once, nothing animates.
        ScrollEdgeBox(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(reserve + 12.dp))
        val scene = remember { DockScene() }
        GlassField(scene, motion, Modifier.fillMaxSize())
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = DockBottom),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            NoticePill(notice, onDismissNotice, Modifier.padding(bottom = 10.dp))
            GlassDock(
                current = tab, onTab = { dockState.expand(); onTab(it) }, onSearch = { dockState.expand(); onSearch() },
                state = dockState, reduceMotion = reduceMotion, scene = scene, player = motion,
                accessory = if (miniTrack == null) null else {
                    {
                        if (miniPlayer != null) miniPlayer(Modifier)
                        else if (showMini) MiniPlayer(miniTrack, isPlaying, onOpenNowPlaying, onToggle)
                    }
                },
            )
        }
    }
}

private fun Modifier.behindPlayer(m: PlayerMotion?): Modifier = if (m == null) this else this.graphicsLayer { stepBack(if (m.engaged && !m.reduce) m.p() else 0f) }
private fun androidx.compose.ui.graphics.GraphicsLayerScope.stepBack(p: Float) {
    val k = MotionMath.depth(p); scaleX = k; scaleY = k
    if (p > 0f) { shape = RoundedCornerShape(MotionSpec.DEPTH_RADIUS_DP.dp.toPx() * MotionMath.window(0f, 0.3f, p)); clip = true } else clip = false
}

/** Its own scope, so a theme change redraws the edge without recomposing the chrome around it. */
@Composable
private fun ScrollEdgeBox(modifier: Modifier) = Box(modifier.background(ScrollEdge))

private val ScrollEdge: Brush
    @Composable get() {
        val bg = LocalPalette.current.bg
        return remember(bg) { Brush.verticalGradient(0f to Color.Transparent, 0.45f to bg.copy(alpha = 0.55f), 1f to bg.copy(alpha = 0.82f)) }
    }
