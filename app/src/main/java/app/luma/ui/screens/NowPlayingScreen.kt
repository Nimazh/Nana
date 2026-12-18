package app.luma.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import app.luma.R
import app.luma.data.LrcParser
import app.luma.data.Lyrics
import app.luma.data.Track
import app.luma.playback.PlayerUiState
import app.luma.ui.components.*
import app.luma.ui.theme.Nana
import app.luma.ui.theme.Tabular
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
)

@Composable
fun NowPlayingScreen(
    track: Track,
    player: PlayerUiState,
    position: StateFlow<Long>,
    liked: Boolean,
    lyrics: Lyrics?,
    accent: Color,
    actions: NowPlayingActions,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
    /** Applied to the bar, metadata and controls so they can be revealed after the cover lands. */
    controlsModifier: Modifier = Modifier,
) {
    app.luma.perf.TraceRecompose("NowPlaying.body")
    BoxWithConstraints(modifier.fillMaxSize().background(Nana.Bg)) {
        val coverSize = min(min(maxWidth * 0.68f, 320.dp), maxHeight * 0.38f)
        Backdrop(track, accent)
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(controlsModifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                CircleIconButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.cd_back), actions.onBack, smoked = true)
                Text(
                    stringResource(R.string.now_playing),
                    style = MaterialTheme.typography.titleSmall,
                    color = Nana.Text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                CircleIconButton(
                    if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    stringResource(if (liked) R.string.cd_unlike else R.string.cd_like),
                    actions.onLike,
                    smoked = true,
                    tint = if (liked) Nana.Blue else Nana.Text,
                )
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(18.dp))
                Artwork(
                    track.art, track.id,
                    coverModifier.size(coverSize),
                    CircleShape, iconSize = 64.dp,
                    contentDescription = stringResource(R.string.cd_cover, track.album),
                )
                Column(controlsModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(28.dp))
                    Text(
                        track.title, style = MaterialTheme.typography.headlineSmall, color = Nana.Text, textAlign = TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 28.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        track.artist, style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, textAlign = TextAlign.Center,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 28.dp),
                    )
                    if (track.isDemo) { Spacer(Modifier.height(8.dp)); DemoTag() }
                    if (lyrics != null) {
                        Spacer(Modifier.height(20.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clickable(onClickLabel = stringResource(R.string.cd_open_lyrics), onClick = actions.onLyrics)
                                .padding(horizontal = 28.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) { LyricsPreview(lyrics, position) }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(controlsModifier) {
                    SeekSection(player.durationMs, position, actions.onSeek)
                    Spacer(Modifier.height(6.dp))
                    Transport(player, actions)
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

/**
 * Mostly static blue-violet wash behind the cover. The cover's own colour is pulled toward violet so every album
 * stays in the Nana palette. A 24 px copy of the cover, upscaled with bilinear filtering, gives a soft glow at almost
 * no cost: there is no full-screen live blur and nothing animates.
 */
@Composable
private fun Backdrop(track: Track, accent: Color) {
    val top = lerp(lerp(accent, Nana.Violet, 0.45f), Nana.Bg, 0.15f)
    val mid = lerp(Nana.Blue, Nana.Bg, 0.62f)
    Box(Modifier.fillMaxWidth().fillMaxHeight(0.6f)) {
        if (track.art != null) {
            coil.compose.AsyncImage(
                model = coil.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                    .data(artModel(track.art)).size(24).build(),
                contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                filterQuality = FilterQuality.Low,
                modifier = Modifier.fillMaxSize().alpha(0.42f),
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to top.copy(alpha = 0.86f), 0.42f to mid.copy(alpha = 0.55f), 0.88f to Nana.Bg.copy(alpha = 0.96f), 1f to Nana.Bg)
            )
        )
    }
}

@Composable
private fun LyricsPreview(lyrics: Lyrics, position: StateFlow<Long>) {
    val muted = Nana.Muted.copy(alpha = 0.62f)
    val pos = position.collectAsStateWithLifecycle()
    // Position ticks every 250 ms, but this block only recomposes when the active line changes.
    val idx by remember(lyrics) { derivedStateOf { if (lyrics.synced) LrcParser.currentIndex(lyrics.lines, pos.value) else -1 } }
    app.luma.perf.TraceRecompose("Lyrics")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (lyrics.synced) {
            val center = idx.coerceAtLeast(0)
            for (k in -1..1) {
                val line = lyrics.lines.getOrNull(center + k)
                val active = k == 0 && idx >= 0
                Text(
                    line?.text?.ifBlank { "♪" } ?: " ",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    color = if (active) Nana.Text else muted,
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = 3.dp),
                )
            }
        } else {
            Text(stringResource(R.string.lyrics_unsynced), style = MaterialTheme.typography.labelSmall, color = Nana.Muted)
            Spacer(Modifier.height(4.dp))
            lyrics.lines.take(3).forEach {
                Text(it.text, style = MaterialTheme.typography.bodyLarge, color = Nana.Text.copy(alpha = 0.78f),
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 3.dp))
            }
        }
    }
}

/**
 * Thin seek line with a 48 dp touch area. The thumb is drawn from state read in the draw phase, so dragging
 * and playback ticks redraw the line without recomposing anything. Only the time labels recompose, once per
 * second. One seek is sent on release, and the released position is held until the player reports it so the
 * thumb never jumps back to a stale value.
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
    app.luma.perf.TraceRecompose("Seek")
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
    Column(Modifier.padding(horizontal = 24.dp)) {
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
                    val dragging = drag != null
                    val y = size.height / 2
                    val x = size.width * f
                    val stroke = 3.dp.toPx()
                    drawLine(Color.White.copy(alpha = 0.16f), Offset(0f, y), Offset(size.width, y), stroke, StrokeCap.Round)
                    drawLine(Nana.Blue, Offset(0f, y), Offset(x, y), stroke, StrokeCap.Round)
                    val r = (if (dragging) 9.dp else 7.dp).toPx()
                    drawCircle(Nana.Blue, r, Offset(x, y))
                    drawCircle(Nana.Bg.copy(alpha = 0.35f), r, Offset(x, y), style = Stroke(1.dp.toPx()))
                },
        )
        Row(Modifier.fillMaxWidth().offset(y = (-8).dp)) {
            Text(formatTime(shownMs), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Muted)
            Spacer(Modifier.weight(1f))
            Text("-" + formatTime((durationMs - shownMs).coerceAtLeast(0)), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Muted)
        }
    }
}

@Composable
private fun Transport(player: PlayerUiState, a: NowPlayingActions) {
    val on = stringResource(R.string.toggle_on)
    val off = stringResource(R.string.toggle_off)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(
            Icons.Rounded.Shuffle, stringResource(R.string.cd_shuffle), a.onShuffle,
            container = if (player.shuffle) Nana.Raised2 else Color.Transparent,
            tint = if (player.shuffle) Nana.Blue else Nana.Text.copy(alpha = 0.8f),
            stateDescription = if (player.shuffle) on else off,
        )
        CircleIconButton(Icons.Rounded.SkipPrevious, stringResource(R.string.cd_previous), a.onPrevious, size = 52.dp, container = Nana.Raised, iconSize = 24.dp)
        CircleIconButton(
            if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            stringResource(if (player.isPlaying) R.string.cd_pause else R.string.cd_play),
            a.onToggle, size = 74.dp, container = Nana.Blue, tint = Nana.OnBlue, iconSize = 34.dp,
        )
        CircleIconButton(Icons.Rounded.SkipNext, stringResource(R.string.cd_next), a.onNext, size = 52.dp, container = Nana.Raised, iconSize = 24.dp)
        CircleIconButton(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.cd_queue), a.onQueue,
            container = Color.Transparent, tint = Nana.Text.copy(alpha = 0.8f),
            stateDescription = when (player.repeatMode) { Player.REPEAT_MODE_ONE -> stringResource(R.string.repeat_one); Player.REPEAT_MODE_ALL -> stringResource(R.string.repeat_all); else -> null })
    }
}
