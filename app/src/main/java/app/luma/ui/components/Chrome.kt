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

/** Height reserved under scrolling content so the last row clears the floating elements. */
fun chromeReserve(hasMini: Boolean) = if (hasMini) 64.dp + 8.dp + 60.dp + 12.dp + 16.dp else 64.dp + 12.dp + 16.dp

@Composable
fun FloatingNav(current: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .height(64.dp)
            .glass(CircleShape)
            .selectableGroup()
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { tab ->
            val sel = tab == current
            val label = stringResource(tab.label)
            // 48 dp hit target; the visible selection is a compact capsule inside it.
            Box(
                Modifier
                    .size(56.dp, 48.dp)
                    .clip(CircleShape)
                    .selectable(selected = sel, role = Role.Tab, onClick = { onSelect(tab) })
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(48.dp, 34.dp).background(if (sel) Nana.Blue else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(tab.icon, null, tint = if (sel) Nana.OnBlue else Nana.Text.copy(alpha = 0.78f), modifier = Modifier.size(21.dp))
                }
            }
        }
    }
}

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
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .height(60.dp)
            .glass(CircleShape)
            .clickable(onClickLabel = stringResource(R.string.cd_open_now_playing), onClick = onOpen)
            .padding(start = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(track.art, track.id, coverModifier.size(44.dp), CircleShape, iconSize = 18.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(track.title, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, style = MaterialTheme.typography.bodySmall, color = Nana.GlassSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        CircleIconButton(
            icon = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = stringResource(if (isPlaying) R.string.cd_pause else R.string.cd_play),
            onClick = onToggle,
            size = 40.dp,
            container = Color.White.copy(alpha = 0.12f),
            iconSize = 22.dp,
        )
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
        Box(contentModifier.fillMaxSize()) {
            content(PaddingValues(bottom = bottomInset + chromeReserve(hasMini)))
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            NoticePill(notice, onDismissNotice, Modifier.padding(bottom = 10.dp))
            if (miniTrack != null) {
                if (miniPlayer != null) miniPlayer(Modifier)
                else if (showMini) MiniPlayer(miniTrack, isPlaying, onOpenNowPlaying, onToggle)
                Spacer(Modifier.height(8.dp))
            }
            FloatingNav(tab, onTab)
        }
    }
}
