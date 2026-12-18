package app.luma.ui.components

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.luma.R
import app.luma.data.Track
import app.luma.ui.theme.Nana
import kotlinx.coroutines.delay

enum class Tab(val icon: ImageVector, val label: Int) {
    HOME(Icons.Rounded.Home, R.string.nav_home),
    LIBRARY(Icons.Rounded.LibraryMusic, R.string.nav_library),
    SEARCH(Icons.Rounded.Search, R.string.nav_search),
    SETTINGS(Icons.Rounded.Settings, R.string.nav_settings),
}

/**
 * The playback dock is Nana's only Liquid Glass surface: one floating container that groups the mini-player and the
 * tab bar, so there is a single backdrop capture instead of two stacked translucent pills. Inner shapes are
 * concentric with the dock: radius 30, 8 dp inset -> 22 dp cover and nav capsule radii.
 */
val DockShape = RoundedCornerShape(30.dp)
private val MiniRowHeight = 60.dp
private val NavRowHeight = 60.dp
private val DockBottom = 12.dp

/** Height reserved under scrolling content so the last row scrolls fully clear of the dock. */
fun chromeReserve(hasMini: Boolean) = (if (hasMini) MiniRowHeight + 1.dp else 0.dp) + NavRowHeight + DockBottom + 16.dp

/** Tab row content. Glass comes from the dock that hosts it, never from the row itself. */
@Composable
fun FloatingNav(current: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .height(NavRowHeight)
            .selectableGroup()
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { tab ->
            val sel = tab == current
            val label = stringResource(tab.label)
            // 64 x 48 dp hit target; the visible selection is a 40 dp capsule, concentric with the dock corner.
            Box(
                Modifier
                    .size(64.dp, 48.dp)
                    .clip(CircleShape)
                    .selectable(selected = sel, role = Role.Tab, onClick = { onSelect(tab) })
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(56.dp, 40.dp).background(if (sel) Nana.Blue else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(tab.icon, null, tint = if (sel) Nana.OnBlue else Nana.Text.copy(alpha = 0.74f), modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/** Mini-player row content (cover, title, play/pause). It sits inside the dock and has no glass of its own. */
@Composable
fun MiniPlayer(
    track: Track,
    isPlaying: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(MiniRowHeight)
            .clickable(onClickLabel = stringResource(R.string.cd_open_now_playing), onClick = onOpen)
            .padding(start = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(track.art, track.id, coverModifier.size(44.dp), CircleShape, iconSize = 18.dp, sizeHint = 44.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(track.title, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, style = MaterialTheme.typography.bodySmall, color = Nana.GlassSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        CircleIconButton(
            icon = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = stringResource(if (isPlaying) R.string.cd_pause else R.string.cd_play),
            onClick = onToggle,
            size = 44.dp,
            container = Color.White.copy(alpha = 0.10f),
            iconSize = 22.dp,
        )
    }
}

/**
 * One glass container for playback and navigation. The mini-player slot keeps its height while its content fades
 * (during the Now Playing transition), so the dock never resizes mid-animation.
 */
@Composable
fun PlaybackDock(
    tab: Tab,
    onTab: (Tab) -> Unit,
    modifier: Modifier = Modifier,
    mini: (@Composable () -> Unit)? = null,
) {
    Column(modifier.widthIn(max = 420.dp).fillMaxWidth().glass(DockShape)) {
        if (mini != null) {
            Box(Modifier.fillMaxWidth().height(MiniRowHeight)) { mini() }
            Box(Modifier.padding(horizontal = 18.dp).fillMaxWidth().height(1.dp).background(Nana.DockDivider))
        }
        FloatingNav(tab, onTab)
    }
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
                .glass(RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(last?.text.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Nana.Text)
        }
    }
}

/**
 * Shared layout of the main screens: content underneath, floating mini-player and navigation on top.
 * Used by the app and by the screenshot tests so both render the same geometry.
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
    content: @Composable (PaddingValues) -> Unit,
) {
    val hasMini = miniTrack != null
    Box(modifier.fillMaxSize().background(Nana.Bg)) {
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val reserve = bottomInset + chromeReserve(hasMini)
        Box(contentModifier.fillMaxSize()) {
            content(PaddingValues(bottom = reserve))
        }
        // Scroll edge effect: content fades toward midnight as it passes under the dock, so the dock stays legible
        // over bright artwork. A static gradient: drawn once, nothing animates.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(reserve + 12.dp)
                .background(ScrollEdge),
        )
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
            PlaybackDock(
                tab, onTab,
                mini = if (miniTrack == null) null else {
                    {
                        if (miniPlayer != null) miniPlayer(Modifier)
                        else if (showMini) MiniPlayer(miniTrack, isPlaying, onOpenNowPlaying, onToggle)
                    }
                },
            )
        }
    }
}

private val ScrollEdge = Brush.verticalGradient(0f to Color.Transparent, 0.45f to Nana.Bg.copy(alpha = 0.55f), 1f to Nana.Bg.copy(alpha = 0.82f))
