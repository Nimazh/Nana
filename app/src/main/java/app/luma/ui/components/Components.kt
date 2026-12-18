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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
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
import app.luma.ui.theme.Nana
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeChild
import java.util.Locale

// ---------- glass ----------

data class GlassConfig(val state: HazeState?, val blur: Boolean)
val LocalGlass = staticCompositionLocalOf { GlassConfig(null, false) }

/** Live-blur style for the floating glass. Radius is constant: never animated. */
val GlassStyle = HazeStyle(tint = Nana.GlassTint, blurRadius = 22.dp, noiseFactor = 0.02f)

private val RimOuter = Brush.verticalGradient(
    0f to Color.White.copy(alpha = 0.34f), 0.42f to Color.White.copy(alpha = 0.07f),
    0.6f to Color.Black.copy(alpha = 0.10f), 1f to Color.Black.copy(alpha = 0.48f),
)
private val RimInner = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.16f), 0.3f to Color.Transparent)
private val VioletAmbience = Brush.verticalGradient(0f to Nana.Violet.copy(alpha = 0.10f), 1f to Color.Transparent)

fun liveBlurSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * Floating glass: localized backdrop blur with a blue-violet tint (or an opaque tinted fallback), a faint violet
 * ambience, a brighter upper rim and a darker lower edge. The only "optical" effect is the inner rim highlight;
 * nothing inside (text, icons, art) is distorted. Both modes have identical size, padding and hit targets.
 */
@Composable
fun Modifier.glass(shape: Shape): Modifier {
    val cfg = LocalGlass.current
    val state = cfg.state
    val surface = if (cfg.blur && state != null && liveBlurSupported()) Modifier.hazeChild(state, shape, GlassStyle)
        else Modifier.background(Nana.GlassFallback, shape)
    return this.then(surface).background(VioletAmbience, shape).glassRim(shape).clip(shape)
}

/** Lighter glass for the small buttons that sit on the Now Playing wash. */
fun Modifier.lightGlass(shape: Shape = CircleShape): Modifier =
    this.background(Color(0x2EF4F7FF), shape).background(Color(0x1FAD92FF), shape).glassRim(shape).clip(shape)

private fun Modifier.glassRim(shape: Shape): Modifier = this
    .border(1.dp, RimOuter, shape)
    .drawWithContent {
        drawContent()
        val inset = 1.5.dp.toPx()
        val outline = shape.createOutline(androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2), layoutDirection, this)
        translate(inset, inset) { drawOutline(outline, RimInner, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())) }
    }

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
    /** Rendered size when it is fixed (list rows, mini-player). Lets Coil decode at that size and answer from the
     *  memory cache without first waiting for layout constraints, so recycled rows don't pop in a frame late. */
    sizeHint: Dp? = null,
) {
    // The fallback gradient is a plain background (no extra composables per row); the note glyph is only
    // composed when there is no usable cover, so a missing or unreadable cover still has a deliberate face.
    val brush = remember(seed) { fallbackBrush(seed) }
    var failed by remember(art) { mutableStateOf(art == null) }
    Box(modifier.clip(shape).background(brush), contentAlignment = Alignment.Center) {
        if (art != null) {
            // Coil decodes off the main thread at the rendered slot size (from layout constraints) and caches it.
            val ctx = LocalContext.current
            val px = sizeHint?.let { with(LocalDensity.current) { it.roundToPx() } }
            val model = remember(art, px) {
                if (px == null) artModel(art) else ImageRequest.Builder(ctx).data(artModel(art)).size(px).build()
            }
            AsyncImage(model = model, contentDescription = contentDescription, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, onError = { failed = true })
        }
        if (failed) Icon(Icons.Rounded.MusicNote, null, tint = Color.White.copy(alpha = 0.55f), modifier = Modifier.size(iconSize))
    }
}

fun fallbackBrush(seed: String): Brush {
    val hue = 210f + ((seed.hashCode() and 0x7fffffff) % 70).toFloat()
    return Brush.linearGradient(listOf(Color.hsl(hue, 0.30f, 0.30f), Color.hsl(hue + 25f, 0.28f, 0.15f)))
}

@Composable
fun ArtFallback(seed: String, iconSize: Dp) {
    Box(Modifier.fillMaxSize().background(remember(seed) { fallbackBrush(seed) }), contentAlignment = Alignment.Center) {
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
    container: Color = Nana.Raised,
    tint: Color = Nana.Text,
    iconSize: Dp = 20.dp,
    smoked: Boolean = false,
    stateDescription: String? = null,
) {
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .size(size)
            .then(if (smoked) Modifier.lightGlass() else Modifier.background(container, CircleShape).clip(CircleShape))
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
        container = Nana.Raised2,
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
            .background(if (primary) Nana.Blue else Nana.Raised)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (primary) Nana.OnBlue else Nana.Text, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (primary) Nana.OnBlue else Nana.Text)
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
                        .background(if (sel) Nana.Blue else Nana.Raised, CircleShape)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (sel) Nana.OnBlue else Nana.Text.copy(alpha = 0.86f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

// ---------- rows ----------

/** Plain "Demo" label: honest about sample content without adding a decorative badge. */
@Composable
fun DemoTag(modifier: Modifier = Modifier, dark: Boolean = false) {
    Text(
        stringResource(R.string.demo_tag),
        style = MaterialTheme.typography.labelMedium,
        color = if (dark) Nana.Ink.copy(alpha = 0.7f) else Nana.Muted,
        modifier = modifier,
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
        Artwork(art, artSeed, Modifier.size(50.dp), artShape, sizeHint = 50.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (current) {
                    Icon(Icons.Rounded.GraphicEq, null, tint = Nana.Blue, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (current) Nana.Blue else Nana.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val prefix = when (nowState) {
                    NowState.Playing -> stringResource(R.string.playing_label) + " · "
                    NowState.Paused -> stringResource(R.string.paused_label) + " · "
                    NowState.None -> if (demo) stringResource(R.string.demo_tag) + " · " else ""
                }
                Text(
                    prefix + subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Nana.Muted,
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
        Text(title, style = MaterialTheme.typography.titleMedium, color = Nana.Text, modifier = Modifier.weight(1f).semantics { heading() })
        if (action != null && onAction != null) {
            TextButton(onClick = onAction, colors = ButtonDefaults.textButtonColors(contentColor = Nana.Muted)) {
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
            color = Nana.Text,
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
        Box(Modifier.size(60.dp).background(Nana.Raised, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Nana.Muted, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = Nana.Text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, textAlign = TextAlign.Center)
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
            .background(Nana.Raised, RoundedCornerShape(20.dp))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, tint = Nana.Blue, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(title, style = MaterialTheme.typography.titleSmall, color = Nana.Text)
        }
        Spacer(Modifier.height(4.dp))
        Text(body, style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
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
                            color = if (i == 0) Nana.OnBlue else Nana.Text,
                            modifier = Modifier
                                .background(if (i == 0) Nana.Blue else Nana.Raised2, CircleShape)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
