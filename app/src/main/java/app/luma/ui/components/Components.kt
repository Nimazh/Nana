package app.luma.ui.components

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.R
import app.luma.data.Art
import app.luma.playback.PlayerUiState
import app.luma.ui.theme.Luma
import coil.compose.AsyncImage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeChild
import java.util.Locale

// ---------- glass ----------

data class GlassConfig(val state: HazeState?, val blur: Boolean)
val LocalGlass = staticCompositionLocalOf { GlassConfig(null, false) }
val GlassEdge = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.17f), Color.White.copy(alpha = 0.03f)))
val GlassStyle = HazeStyle(tint = Color(0xA8121219), blurRadius = 24.dp, noiseFactor = 0.03f)

/** Smoked glass for the floating navigation and mini-player only. Falls back to tinted charcoal. */
@Composable
fun Modifier.glass(shape: Shape): Modifier {
    val cfg = LocalGlass.current
    val state = cfg.state
    val surface = if (cfg.blur && state != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        Modifier.hazeChild(state, shape, GlassStyle) else Modifier.background(Luma.Glass, shape)
    return this.then(surface).border(1.dp, GlassEdge, shape).clip(shape)
}

/** Small translucent buttons that sit on the Now Playing colour wash. */
fun Modifier.smoked(shape: Shape = CircleShape): Modifier =
    this.background(Color(0x4D121217), shape).border(1.dp, GlassEdge, shape).clip(shape)

// ---------- helpers ----------

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}

enum class NowState { None, Playing, Paused }

fun nowStateFor(id: String, player: PlayerUiState): NowState = when {
    player.currentId != id -> NowState.None
    player.isPlaying || (player.playWhenReady && player.buffering) -> NowState.Playing
    else -> NowState.Paused
}

fun nowStateForAny(ids: Collection<String>, player: PlayerUiState): NowState {
    val id = player.currentId ?: return NowState.None
    return if (id in ids) nowStateFor(id, player) else NowState.None
}

// ---------- artwork ----------

fun artModel(art: Art): Any = when (art) { is Art.Res -> art.id; is Art.Audio -> art }

@Composable
fun Artwork(
    art: Art?,
    seed: String,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    iconSize: Dp = 20.dp,
    contentDescription: String? = null,
) {
    Box(modifier.clip(shape), contentAlignment = Alignment.Center) {
        // The fallback is always drawn first so a missing or unreadable cover still has a deliberate face.
        if (art !is Art.Res) ArtFallback(seed, iconSize)
        when (art) {
            is Art.Res -> Image(painterResource(art.id), contentDescription, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            is Art.Audio -> AsyncImage(model = art, contentDescription = contentDescription, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            null -> Unit
        }
    }
}

@Composable
fun ArtFallback(seed: String, iconSize: Dp) {
    val hue = ((seed.hashCode() and 0x7fffffff) % 360).toFloat()
    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(listOf(Color.hsl(hue, 0.22f, 0.30f), Color.hsl((hue + 38f) % 360f, 0.18f, 0.15f)))
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.MusicNote, null, tint = Color.White.copy(alpha = 0.55f), modifier = Modifier.size(iconSize))
    }
}

// ---------- buttons ----------

@Composable
fun CircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    container: Color = Luma.Raised,
    tint: Color = Luma.Text,
    iconSize: Dp = 20.dp,
    smoked: Boolean = false,
    stateDescription: String? = null,
) {
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .size(size)
            .then(if (smoked) Modifier.smoked() else Modifier.background(container, CircleShape).clip(CircleShape))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                this.contentDescription = contentDescription
                if (stateDescription != null) this.stateDescription = stateDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

@Composable
fun RoundPlayButton(playing: Boolean, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    CircleIconButton(
        icon = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
        contentDescription = label,
        onClick = onClick,
        modifier = modifier,
        size = 36.dp,
        container = Luma.Raised2,
        iconSize = 19.dp,
    )
}

@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = true,
) {
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(if (primary) Luma.Lime else Luma.Raised)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (primary) Luma.OnLime else Luma.Text, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (primary) Luma.OnLime else Luma.Text)
    }
}

// ---------- chips ----------

@Composable
fun ChipRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(
        modifier.fillMaxWidth().selectableGroup(),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(labels) { i, label ->
            val sel = i == selected
            Box(
                Modifier.heightIn(min = 48.dp).selectable(selected = sel, role = Role.Tab, onClick = { onSelect(i) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .heightIn(min = 36.dp)
                        .background(if (sel) Luma.Lime else Luma.Raised, CircleShape)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (sel) Luma.OnLime else Luma.Text.copy(alpha = 0.86f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

// ---------- rows ----------

@Composable
fun DemoTag(modifier: Modifier = Modifier, dark: Boolean = false) {
    Text(
        stringResource(R.string.demo_tag),
        style = MaterialTheme.typography.labelSmall,
        color = if (dark) Luma.Ink else Luma.Muted,
        modifier = modifier
            .border(1.dp, if (dark) Luma.Ink.copy(alpha = 0.35f) else Luma.Muted.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaRow(
    title: String,
    subtitle: String,
    art: Art?,
    artSeed: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    artShape: Shape = RoundedCornerShape(12.dp),
    demo: Boolean = false,
    nowState: NowState = NowState.None,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    app.luma.perf.TraceRecompose("MediaRow")
    val current = nowState != NowState.None
    Row(
        modifier
            .fillMaxWidth()
            .combinedClickable(onClickLabel = onClickLabel, onLongClick = onLongClick, onClick = onClick)
            .padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
            .heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(art, artSeed, Modifier.size(50.dp), artShape)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (current) {
                    Icon(Icons.Rounded.GraphicEq, null, tint = Luma.Lime, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (current) Luma.Lime else Luma.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (demo) {
                    DemoTag()
                    Spacer(Modifier.width(6.dp))
                }
                val prefix = when (nowState) {
                    NowState.Playing -> stringResource(R.string.playing_label) + " · "
                    NowState.Paused -> stringResource(R.string.paused_label) + " · "
                    NowState.None -> ""
                }
                Text(
                    prefix + subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Luma.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 22.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Luma.Text, modifier = Modifier.weight(1f).semantics { heading() })
        if (action != null && onAction != null) {
            TextButton(onClick = onAction, colors = ButtonDefaults.textButtonColors(contentColor = Luma.Muted)) {
                Text(action, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
fun CenteredTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    trailing: @Composable BoxScope.() -> Unit = {},
) {
    Box(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).heightIn(min = 52.dp)) {
        if (onBack != null) {
            CircleIconButton(
                Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.cd_back), onBack,
                Modifier.align(Alignment.CenterStart),
            )
        }
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = Luma.Text,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 64.dp).semantics { heading() },
        )
        Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
    }
}

// ---------- states ----------

@Composable
fun StateMessage(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    primary: Pair<String, () -> Unit>? = null,
    secondary: Pair<String, () -> Unit>? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(60.dp).background(Luma.Raised, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Luma.Muted, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = Luma.Text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = Luma.Muted, textAlign = TextAlign.Center)
        if (primary != null || secondary != null) Spacer(Modifier.height(20.dp))
        primary?.let { PillButton(it.first, it.second) }
        secondary?.let {
            Spacer(Modifier.height(8.dp))
            PillButton(it.first, it.second, primary = false)
        }
    }
}

/** Compact card used above content (demo notice, access prompts). Matte, not glass. */
@Composable
fun InfoCard(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    actions: List<Pair<String, () -> Unit>> = emptyList(),
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .background(Luma.Raised, RoundedCornerShape(20.dp))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, tint = Luma.Lime, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(title, style = MaterialTheme.typography.titleSmall, color = Luma.Text)
        }
        Spacer(Modifier.height(4.dp))
        Text(body, style = MaterialTheme.typography.bodySmall, color = Luma.Muted)
        if (actions.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                actions.forEachIndexed { i, (label, action) ->
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button, onClick = action),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (i == 0) Luma.OnLime else Luma.Text,
                            modifier = Modifier
                                .background(if (i == 0) Luma.Lime else Luma.Raised2, CircleShape)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
