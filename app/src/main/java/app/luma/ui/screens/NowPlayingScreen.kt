package app.luma.ui.screens

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import app.luma.R
import app.luma.data.Lyrics
import app.luma.data.Track
import app.luma.perf.PerfTrace
import app.luma.perf.TraceRecompose
import app.luma.playback.PlayerUiState
import app.luma.ui.components.Artwork
import app.luma.ui.components.formatTime
import app.luma.ui.theme.Mono
import app.luma.ui.theme.Np
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.exp

class NowPlayingActions(
    val onBack: () -> Unit = {},
    val onLike: () -> Unit = {},
    val onToggle: () -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onSeek: (Long) -> Unit = {},
    val onShuffle: () -> Unit = {},
    val onQueue: () -> Unit = {},
    val onLyrics: () -> Unit = {},
    val onRepeat: () -> Unit = {},
    val onSearch: () -> Unit = {},
    val onGoAlbum: () -> Unit = {},
    val onGoArtist: () -> Unit = {},
    val onAddToPlaylist: () -> Unit = {},
)

/** Lets tests render a still record; the app always leaves it on (Reduce motion is handled separately). */
val LocalRecordSpin = staticCompositionLocalOf { true }

private val MonoS = TextStyle(fontFamily = Mono, fontFeatureSettings = "tnum")
private const val DEG_PER_SECOND = 200f // 33⅓ rpm

/**
 * Now Playing after the vinyl reference: flat and matte, near-black, ice-white type in JetBrains Mono, one white
 * record whose label is the track's own cover. No glass, gradients, glow or artwork wash.
 */
@Composable
fun NowPlayingScreen(
    track: Track,
    player: PlayerUiState,
    position: StateFlow<Long>,
    liked: Boolean,
    lyrics: Lyrics?,
    @Suppress("UNUSED_PARAMETER") accent: Color,
    actions: NowPlayingActions,
    modifier: Modifier = Modifier,
    /** Shared-element target: the record label (the mini-player cover grows into it). */
    coverModifier: Modifier = Modifier,
    /** Applied to the header, rows and controls so they can be revealed after the label lands. */
    controlsModifier: Modifier = Modifier,
    /** Applied to the disc around the label; it fades in once the label is in place. */
    discModifier: Modifier = Modifier,
    sourceLabel: String = "",
    reduceMotion: Boolean = false,
) {
    TraceRecompose("NowPlaying.body")
    val ctx = LocalContext.current
    Column(
        modifier
            .fillMaxSize()
            .background(Np.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
    ) {
        Header(actions.onBack, controlsModifier)
        SourceRow(sourceLabel, lyrics != null, actions, controlsModifier)
        Row(controlsModifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            PlainIcon(Icons.Outlined.Share, stringResource(R.string.cd_share), { share(ctx, track) })
        }
        // The record takes whatever height is left, so on short screens it shrinks before anything else.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val d = min(min(maxWidth * 0.82f, maxHeight), 380.dp)
            Record(track, d, player.isPlaying, LocalRecordSpin.current && !reduceMotion, coverModifier, discModifier)
        }
        Column(controlsModifier.fillMaxWidth()) {
            Spacer(Modifier.height(12.dp))
            TrackRow(track, liked, lyrics != null, actions, ctx)
            Spacer(Modifier.height(10.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                SeekSection(player.durationMs, position, actions.onSeek)
                Spacer(Modifier.height(8.dp))
                Transport(player, actions)
                Spacer(Modifier.height(10.dp))
            }
            UtilityRow(player, actions, ctx)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun Header(onBack: () -> Unit, modifier: Modifier) {
    Box(modifier.fillMaxWidth().height(56.dp)) {
        PlainIcon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.cd_back), onBack, Modifier.align(Alignment.CenterStart), iconSize = 30.dp)
        Row(Modifier.align(Alignment.Center).semantics(mergeDescendants = true) { heading() }, verticalAlignment = Alignment.CenterVertically) {
            // Original mark: a tiny record (white ring, blue label). Not the reference's asterisk.
            Box(Modifier.size(14.dp).drawBehind {
                drawCircle(Np.Text, size.minDimension / 2, style = Stroke(1.4.dp.toPx()))
                drawCircle(Np.Label, size.minDimension * 0.2f)
            })
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.np_wordmark), style = MonoS.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp), color = Np.Text)
        }
    }
}

@Composable
private fun SourceRow(source: String, hasLyrics: Boolean, a: NowPlayingActions, modifier: Modifier) {
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(6.dp)
    val queueLabel = stringResource(R.string.cd_open_queue)
    val fromLabel = stringResource(R.string.np_playing_from, source)
    Row(modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).height(48.dp).border(1.dp, Np.Text, shape).clip(shape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                source, style = MonoS.copy(fontSize = 14.sp), color = Np.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp).semantics { contentDescription = fromLabel },
            )
            Box(Modifier.width(1.dp).fillMaxHeight().background(Np.Text))
            Box(
                Modifier.width(52.dp).fillMaxHeight().clickable(onClickLabel = queueLabel, role = Role.Button, onClick = a.onQueue)
                    .semantics { contentDescription = queueLabel },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.ExpandMore, null, tint = Np.Text, modifier = Modifier.size(24.dp)) }
        }
        Spacer(Modifier.width(4.dp))
        PlainIcon(Icons.Outlined.Search, stringResource(R.string.cd_search), a.onSearch)
        Box {
            PlainIcon(Icons.Outlined.MoreVert, stringResource(R.string.cd_more), { menu = true })
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.menu_go_album)) }, { menu = false; a.onGoAlbum() })
                DropdownMenuItem({ Text(stringResource(R.string.menu_go_artist)) }, { menu = false; a.onGoArtist() })
                DropdownMenuItem({ Text(stringResource(R.string.menu_add_playlist)) }, { menu = false; a.onAddToPlaylist() })
                if (hasLyrics) DropdownMenuItem({ Text(stringResource(R.string.menu_lyrics)) }, { menu = false; a.onLyrics() })
            }
        }
    }
}

/**
 * The white record. Grooves are built once per size (drawWithCache) and recorded into the disc's layer; rotation is
 * a graphicsLayer property read from a float state, so spinning neither recomposes nor redraws the grooves.
 */
@Composable
private fun Record(track: Track, diameter: Dp, playing: Boolean, spin: Boolean, labelModifier: Modifier, discModifier: Modifier) {
    TraceRecompose("Record")
    val angle = remember { mutableFloatStateOf(0f) }
    val velocity = remember { floatArrayOf(0f) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(playing, spin, lifecycle) {
        if (!spin) { velocity[0] = 0f; return@LaunchedEffect }
        // Only while the screen is visible (RESUMED); eases up to speed and back down to a stop.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!playing && velocity[0] == 0f) return@repeatOnLifecycle
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                val target = if (playing) DEG_PER_SECOND else 0f
                velocity[0] += (target - velocity[0]) * (1f - exp(-dt / 0.45f))
                if (!playing && velocity[0] < 1.5f) { velocity[0] = 0f; break }
                angle.floatValue = (angle.floatValue + velocity[0] * dt) % 360f
                PerfTrace.hit("Record.frame")
            }
        }
    }
    val labelD = diameter * 0.34f
    val cd = stringResource(R.string.cd_record, track.title)
    Box(Modifier.size(diameter).semantics { contentDescription = cd }, contentAlignment = Alignment.Center) {
        Box(
            discModifier
                .matchParentSize()
                .graphicsLayer { rotationZ = angle.floatValue }
                .drawWithCache {
                    PerfTrace.hit("Record.grooves")
                    val r = size.minDimension / 2f
                    val rings = 16
                    val radii = FloatArray(rings) { i -> r * (0.38f + 0.58f * i / (rings - 1)) }
                    val stroke = Stroke(0.8.dp.toPx())
                    onDrawBehind {
                        PerfTrace.hit("Record.draw")
                        drawCircle(Np.Text, r)
                        radii.forEachIndexed { i, gr -> drawCircle(Np.Groove.copy(alpha = if (i % 3 == 0) 0.10f else 0.05f), gr, style = stroke) }
                    }
                },
        )
        Box(labelModifier.size(labelD)) {
            Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle.floatValue }.clip(CircleShape)) {
                if (track.art != null) Artwork(track.art, track.id, Modifier.fillMaxSize(), CircleShape, iconSize = 28.dp, sizeHint = labelD)
                else BlueLabel(track)
            }
            Box(Modifier.align(Alignment.Center).size(diameter * 0.036f).background(Np.Bg, CircleShape))
        }
    }
}

@Composable
private fun BlueLabel(track: Track) {
    Box(Modifier.fillMaxSize().background(Np.Label), contentAlignment = Alignment.Center) {
        val tiny = MonoS.copy(fontSize = 8.sp, lineHeight = 10.sp, color = Np.LabelInk)
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth(0.72f)) {
            Text(track.title, style = tiny.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            Spacer(Modifier.height(18.dp))
            Text(track.artist, style = tiny, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun TrackRow(track: Track, liked: Boolean, hasLyrics: Boolean, a: NowPlayingActions, ctx: Context) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(track.title, style = MonoS.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium), color = Np.Text,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, style = MonoS.copy(fontSize = 14.sp, lineHeight = 20.sp), color = Np.Secondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PlainIcon(if (liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            stringResource(if (liked) R.string.cd_unlike else R.string.cd_like), a.onLike,
            stateDescription = stringResource(if (liked) R.string.toggle_on else R.string.toggle_off))
        if (hasLyrics) PlainIcon(Icons.Outlined.Lyrics, stringResource(R.string.cd_lyrics), a.onLyrics)
        else PlainIcon(Icons.Outlined.Speaker, stringResource(R.string.cd_output), { openOutputSwitcher(ctx) })
    }
}

/**
 * Thin 2 dp line with a 2 x 12 dp tick and a 48 dp touch area. The tick is drawn from state read in the draw phase:
 * dragging and ticks redraw without recomposing. One seek on release; the released position is held until the
 * player reports it so the tick never jumps back.
 */
@Composable
private fun SeekSection(durationMs: Long, position: StateFlow<Long>, onSeek: (Long) -> Unit) {
    val pos = position.collectAsStateWithLifecycle()
    var drag by remember { mutableStateOf<Float?>(null) }
    var pending by remember { mutableStateOf<Long?>(null) }
    val fraction: () -> Float = {
        drag ?: run {
            val ms = pending ?: pos.value
            if (durationMs > 0) (ms.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        }
    }
    LaunchedEffect(pending) {
        val target = pending ?: return@LaunchedEffect
        withTimeoutOrNull(2_000) { snapshotFlow { pos.value }.first { kotlin.math.abs(it - target) < 1_200 } }
        pending = null
    }
    val shownSecond by remember(durationMs) { derivedStateOf { (fraction() * durationMs / 1000f).toLong() } }
    TraceRecompose("Seek")
    val shownMs = shownSecond * 1000
    val coarse = if (durationMs > 0) (shownMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val seekLabel = stringResource(R.string.cd_seek)
    val stateText = stringResource(R.string.seek_state, formatTime(shownMs), formatTime(durationMs))
    val commit: (Float) -> Unit = { f ->
        if (durationMs > 0) {
            val target = (f.coerceIn(0f, 1f) * durationMs).toLong()
            pending = target
            onSeek(target)
        }
    }
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .pointerInput(durationMs) { detectTapGestures { o -> commit(o.x / size.width) } }
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f) },
                        onHorizontalDrag = { change, _ -> change.consume(); drag = (change.position.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { drag?.let(commit); drag = null },
                        onDragCancel = { drag = null },
                    )
                }
                .semantics {
                    contentDescription = seekLabel
                    stateDescription = stateText
                    progressBarRangeInfo = ProgressBarRangeInfo(coarse, 0f..1f)
                    setProgress { v -> commit(v); true }
                }
                .drawBehind {
                    val f = fraction()
                    val y = size.height / 2
                    val x = size.width * f
                    val line = 2.dp.toPx()
                    drawLine(Np.Secondary, Offset(x, y), Offset(size.width, y), line)
                    drawLine(Np.Text, Offset(0f, y), Offset(x, y), line)
                    val tickH = (if (drag != null) 16.dp else 12.dp).toPx()
                    drawLine(Np.Text, Offset(x, y - tickH / 2), Offset(x, y + tickH / 2), 2.dp.toPx())
                },
        )
        Row(Modifier.fillMaxWidth().offset(y = (-10).dp)) {
            Text(formatTime(shownMs), style = MonoS.copy(fontSize = 12.sp), color = Np.Text)
            Spacer(Modifier.weight(1f))
            Text(formatTime(durationMs), style = MonoS.copy(fontSize = 12.sp), color = Np.Text)
        }
    }
}

@Composable
private fun Transport(player: PlayerUiState, a: NowPlayingActions) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        PlainIcon(Icons.Rounded.SkipPrevious, stringResource(R.string.cd_previous), a.onPrevious, size = 64.dp, iconSize = 40.dp)
        PlainIcon(
            if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            stringResource(if (player.isPlaying) R.string.cd_pause else R.string.cd_play),
            a.onToggle, size = 80.dp, iconSize = 60.dp,
        )
        PlainIcon(Icons.Rounded.SkipNext, stringResource(R.string.cd_next), a.onNext, size = 64.dp, iconSize = 40.dp)
    }
}

@Composable
private fun UtilityRow(player: PlayerUiState, a: NowPlayingActions, ctx: Context) {
    val repeatState = when (player.repeatMode) {
        Player.REPEAT_MODE_ONE -> stringResource(R.string.repeat_one)
        Player.REPEAT_MODE_ALL -> stringResource(R.string.repeat_all)
        else -> stringResource(R.string.repeat_off)
    }
    val on = stringResource(R.string.toggle_on); val off = stringResource(R.string.toggle_off)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        PlainIcon(
            if (player.repeatMode == Player.REPEAT_MODE_ONE) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat,
            stringResource(R.string.cd_repeat), a.onRepeat,
            tint = if (player.repeatMode == Player.REPEAT_MODE_OFF) Np.Secondary else Np.Text, stateDescription = repeatState,
        )
        PlainIcon(Icons.Outlined.Speaker, stringResource(R.string.cd_output), { openOutputSwitcher(ctx) })
        PlainIcon(Icons.Outlined.Shuffle, stringResource(R.string.cd_shuffle), a.onShuffle,
            tint = if (player.shuffle) Np.Text else Np.Secondary, stateDescription = if (player.shuffle) on else off)
        PlainIcon(Icons.AutoMirrored.Outlined.QueueMusic, stringResource(R.string.cd_queue), a.onQueue)
    }
}

/** Plain glyph with no fill; the touch target is [size] (at least 48 dp). */
@Composable
private fun PlainIcon(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    size: Dp = 48.dp, iconSize: Dp = 24.dp, tint: Color = Np.Text, stateDescription: String? = null,
) {
    Box(
        modifier.size(size).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label; if (stateDescription != null) this.stateDescription = stateDescription },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = tint, modifier = Modifier.size(iconSize)) }
}

/** Android's share sheet with the title and artist only; the audio file is never shared. */
private fun share(ctx: Context, t: Track) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, ctx.getString(R.string.share_text, t.title, t.artist))
    runCatching { ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.share_title)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Opens the system output switcher: Android 14+ API, the System UI dialog on 12-13, Bluetooth settings before that. */
internal fun openOutputSwitcher(ctx: Context) {
    if (Build.VERSION.SDK_INT >= 34) {
        val shown = runCatching { android.media.MediaRouter2.getInstance(ctx).showSystemOutputSwitcher() }.getOrDefault(false)
        if (shown) return
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val i = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").setPackage("com.android.systemui")
            .putExtra("package_name", ctx.packageName)
        if (runCatching { ctx.sendBroadcast(i) }.isSuccess) return
    }
    runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
