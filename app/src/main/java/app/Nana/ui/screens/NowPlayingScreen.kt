package app.Nana.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import app.Nana.R
import app.Nana.data.Lyrics
import app.Nana.data.Track
import app.Nana.perf.TraceRecompose
import app.Nana.playback.PlayerUiState
import app.Nana.ui.components.Artwork
import app.Nana.ui.components.formatTime
import app.Nana.ui.theme.LocalPalette
import app.Nana.ui.theme.Nana
import app.Nana.ui.theme.Tabular
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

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
    val onGoAlbum: () -> Unit = {},
    val onGoArtist: () -> Unit = {},
    val onAddToPlaylist: () -> Unit = {},
    val onSleepTimer: () -> Unit = {},
    /** A committed cover swipe: true = next item, false = previous item (never "restart this song"). */
    val onSwipeTrack: (Boolean) -> Unit = {},
    val onParty: () -> Unit = {},
)

private val CoverShape = RoundedCornerShape(8.dp)

/**
 * A calm player: one square cover, the track row, a thin seek bar, five transport controls and three utilities.
 * Flat: no glass, gradients, glow or rotation. Only the seek section listens to playback position.
 */
@Composable
fun NowPlayingScreen(
    track: Track,
    player: PlayerUiState,
    position: StateFlow<Long>,
    liked: Boolean,
    lyrics: Lyrics?,
    /** Artwork gradient, plain black or plain theme; drawn (and cross-faded) in the draw phase only. */
    backdrop: app.Nana.ui.NowPlayingBackdrop,
    actions: NowPlayingActions,
    modifier: Modifier = Modifier,
    /** Shared-element target: the cover (the mini-player cover grows into it). */
    coverModifier: Modifier = Modifier,
    /** Applied to everything except the cover so it can fade in after the cover lands. */
    controlsModifier: Modifier = Modifier,
    sourceLabel: String = "",
    /** Media3's neighbours (shuffle/repeat applied), revealed while swiping the cover. */
    previousTrack: Track? = null,
    nextTrack: Track? = null,
    reduceMotion: Boolean = false,
    /** "Party · 3" while a Nana Party is active; replaces the source label and opens the party sheet. */
    partyLabel: String? = null,
) {
    TraceRecompose("NowPlaying.body")
    val ctx = LocalContext.current
    // On wide screens the whole player is capped to the cover's width plus margins, so cover, text and controls share
    // one left content edge.
    Box(modifier.fillMaxSize().drawBehind { backdrop.draw(this) }, contentAlignment = Alignment.TopCenter) { Column(
        Modifier
            .widthIn(max = 468.dp)
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp),
    ) {
        TopBar(sourceLabel, actions, controlsModifier, partyLabel)
        // Cover + track row + seek + transport form one centred group; spare height goes above and below it. The
        // controls are measured first and the cover gets what is left (capped at 420 dp), so on short screens or
        // with large text the cover shrinks before anything else.
        val gap = with(LocalDensity.current) { 24.dp.roundToPx() }
        val cap = with(LocalDensity.current) { 420.dp.roundToPx() }
        val coverDesc = stringResource(R.string.cd_cover_of, track.album.ifBlank { track.title })
        androidx.compose.ui.layout.Layout(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            content = {
                BoxWithConstraints {
                    val side = maxWidth
                    // Swipe the cover: left = next, right = previous. Neighbours sit one cover + 32 dp away, so they
                    // enter from the screen edge; only the drag offset changes per frame (draw phase).
                    app.Nana.ui.components.TrackSwipe(track, previousTrack, nextTrack, actions.onSwipeTrack, Modifier.size(side),
                        gap = 32.dp, clip = false, reduceMotion = reduceMotion) { t, isCurrent ->
                        Artwork(t.art, t.id, (if (isCurrent) coverModifier else Modifier).size(side), CoverShape, iconSize = 64.dp, sizeHint = side,
                            contentDescription = if (isCurrent) coverDesc else null)
                    }
                }
                Column(controlsModifier.fillMaxWidth()) {
                    TrackRow(track, liked, actions)
                    Spacer(Modifier.height(8.dp))
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        SeekSection(player.durationMs, position, actions.onSeek)
                        Spacer(Modifier.height(16.dp))
                        Transport(player, actions)
                    }
                }
            },
        ) { measurables, c ->
            val controls = measurables[1].measure(c.copy(minHeight = 0))
            val side = minOf(c.maxWidth, cap, (c.maxHeight - controls.height - gap).coerceAtLeast(0))
            val cover = measurables[0].measure(androidx.compose.ui.unit.Constraints.fixed(side, side))
            val total = side + gap + controls.height
            val top = ((c.maxHeight - total) / 2).coerceAtLeast(0)
            layout(c.maxWidth, c.maxHeight) {
                cover.placeRelative((c.maxWidth - side) / 2, top)
                controls.placeRelative(0, top + side + gap)
            }
        }
        Column(controlsModifier.fillMaxWidth()) {
            Spacer(Modifier.height(16.dp))
            BottomRow(track, lyrics != null, actions, ctx)
            Spacer(Modifier.height(8.dp))
        }
    } }
}

@Composable
private fun TopBar(source: String, a: NowPlayingActions, modifier: Modifier, party: String? = null) {
    val from = stringResource(R.string.np_playing_from, source)
    Row(modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        PlainIcon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.cd_close), a.onBack, iconSize = 30.dp, modifier = Modifier.offset(x = (-12).dp))
        if (party != null) {
            // One small active-session indicator with the participant count; opens the party sheet.
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Row(
                    Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = a.onParty).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(8.dp).background(Nana.Accent, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(party, style = MaterialTheme.typography.labelLarge, color = Nana.Text, maxLines = 1)
                }
            }
        } else Text(
            source, style = MaterialTheme.typography.labelLarge, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { contentDescription = from; heading() },
        )
        PlainIcon(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.cd_queue), a.onQueue, modifier = Modifier.offset(x = 12.dp))
    }
}

@Composable
private fun TrackRow(track: Track, liked: Boolean, a: NowPlayingActions) {
    var menu by remember { mutableStateOf(false) }
    // Large text may wrap the title onto a second line; it never overlaps the controls below.
    val big = LocalDensity.current.fontScale > 1.3f
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(track.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Nana.Text,
                maxLines = if (big) 2 else 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PlainIcon(
            if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            stringResource(if (liked) R.string.cd_unlike else R.string.cd_like), a.onLike,
            tint = if (liked) Nana.Accent else Nana.Text,
        )
        Box {
            PlainIcon(Icons.Rounded.MoreVert, stringResource(R.string.cd_more), { menu = true }, modifier = Modifier.offset(x = 12.dp))
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.menu_go_album)) }, { menu = false; a.onGoAlbum() })
                DropdownMenuItem({ Text(stringResource(R.string.menu_go_artist)) }, { menu = false; a.onGoArtist() })
                DropdownMenuItem({ Text(stringResource(R.string.menu_add_playlist)) }, { menu = false; a.onAddToPlaylist() })
                DropdownMenuItem({ Text(stringResource(R.string.sleep_timer)) }, { menu = false; a.onSleepTimer() })
                DropdownMenuItem({ Text(stringResource(R.string.party_title)) }, { menu = false; a.onParty() },
                    leadingIcon = { Icon(Icons.Rounded.Groups, null) })
            }
        }
    }
}

/**
 * Thin track with a small round thumb and a 48 dp touch area. The thumb and track are drawn from state read in the
 * draw phase: drag moves and position ticks redraw without recomposing; only the time labels recompose, once per
 * shown second. One seek on release; the released position is held until the player confirms it.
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
    val palette = LocalPalette.current
    val rest = palette.text.copy(alpha = 0.24f)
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
                    val line = 3.dp.toPx()
                    drawLine(rest, Offset(0f, y), Offset(size.width, y), line, StrokeCap.Round)
                    drawLine(palette.text, Offset(0f, y), Offset(x, y), line, StrokeCap.Round)
                    drawCircle(palette.text, (if (drag != null) 8.dp else 6.dp).toPx(), Offset(x, y))
                },
        )
        Row(Modifier.fillMaxWidth().offset(y = (-10).dp)) {
            Text(formatTime(shownMs), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Muted)
            Spacer(Modifier.weight(1f))
            Text(formatTime(durationMs), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Muted)
        }
    }
}

@Composable
private fun Transport(player: PlayerUiState, a: NowPlayingActions) {
    val repeatOn = player.repeatMode != Player.REPEAT_MODE_OFF
    val repeatState = stringResource(
        when (player.repeatMode) { Player.REPEAT_MODE_ONE -> R.string.repeat_one; Player.REPEAT_MODE_ALL -> R.string.repeat_all; else -> R.string.repeat_off },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        StateIcon(
            if (player.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            stringResource(R.string.cd_repeat), repeatOn, repeatState, a.onRepeat, Modifier.offset(x = (-12).dp),
        )
        PlainIcon(Icons.Rounded.SkipPrevious, stringResource(R.string.cd_previous), a.onPrevious, size = 56.dp, iconSize = 36.dp)
        PlayButton(player.isPlaying, a.onToggle)
        PlainIcon(Icons.Rounded.SkipNext, stringResource(R.string.cd_next), a.onNext, size = 56.dp, iconSize = 36.dp)
        StateIcon(
            Icons.Rounded.Shuffle, stringResource(R.string.cd_shuffle), player.shuffle,
            stringResource(if (player.shuffle) R.string.toggle_on else R.string.toggle_off), a.onShuffle, Modifier.offset(x = 12.dp),
        )
    }
}

/** Solid white circle with a black glyph, as in the reference; 72 dp target, 64 dp disc. */
@Composable
private fun PlayButton(playing: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (playing) R.string.cd_pause else R.string.cd_play)
    Box(
        Modifier.size(72.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(64.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
            Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(36.dp))
        }
    }
}

/** Repeat and shuffle: accent color and a small dot under the icon when on, so state never relies on color alone. */
@Composable
private fun StateIcon(icon: ImageVector, label: String, on: Boolean, state: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = Nana.Accent
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label; stateDescription = state },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = if (on) accent else Nana.Text, modifier = Modifier.size(24.dp))
        if (on) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(4.dp).background(accent, CircleShape))
    }
}

@Composable
private fun BottomRow(track: Track, hasLyrics: Boolean, a: NowPlayingActions, ctx: Context) {
    var explain by remember { mutableStateOf(false) }
    LaunchedEffect(explain) { if (explain) { delay(3_500); explain = false } }
    val noLyrics = stringResource(R.string.np_no_lyrics)
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            PlainIcon(Icons.Rounded.Share, stringResource(R.string.cd_share), { share(ctx, track) }, modifier = Modifier.offset(x = (-12).dp))
            PlainIcon(
                Icons.Rounded.Lyrics, stringResource(R.string.cd_lyrics),
                if (hasLyrics) a.onLyrics else ({ explain = true }),
                tint = if (hasLyrics) Nana.Text else Nana.Disabled,
                stateDescription = if (hasLyrics) null else noLyrics,
            )
            PlainIcon(Icons.AutoMirrored.Rounded.PlaylistAdd, stringResource(R.string.cd_add_playlist), a.onAddToPlaylist, modifier = Modifier.offset(x = 12.dp))
        }
        AnimatedVisibility(explain, enter = fadeIn(), exit = fadeOut()) {
            Text(
                noLyrics, style = MaterialTheme.typography.bodySmall, color = Nana.Muted, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** Plain glyph with no fill; the touch target is [size] (at least 48 dp). */
@Composable
private fun PlainIcon(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    size: Dp = 48.dp, iconSize: Dp = 24.dp, tint: Color = Nana.Text, stateDescription: String? = null,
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
