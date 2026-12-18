package app.luma.ui.screens

import android.os.Build
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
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
import app.luma.ui.theme.Luma
import app.luma.ui.theme.Tabular
import kotlinx.coroutines.flow.StateFlow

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
) {
    app.luma.perf.TraceRecompose("NowPlaying.body")
    BoxWithConstraints(modifier.fillMaxSize().background(Luma.Bg)) {
        val coverSize = min(min(maxWidth * 0.68f, 320.dp), maxHeight * 0.38f)
        Backdrop(track, accent)
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                CircleIconButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.cd_back), actions.onBack, smoked = true)
                Text(
                    stringResource(R.string.now_playing),
                    style = MaterialTheme.typography.titleSmall,
                    color = Luma.Text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                CircleIconButton(
                    if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    stringResource(if (liked) R.string.cd_unlike else R.string.cd_like),
                    actions.onLike,
                    smoked = true,
                    tint = if (liked) Luma.Lime else Luma.Text,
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
                Spacer(Modifier.height(28.dp))
                Text(
                    track.title, style = MaterialTheme.typography.headlineSmall, color = Luma.Text, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 28.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    track.artist, style = MaterialTheme.typography.bodyMedium, color = Luma.Muted, textAlign = TextAlign.Center,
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
                Spacer(Modifier.height(12.dp))
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                SeekSection(player.durationMs, position, actions.onSeek)
                Spacer(Modifier.height(6.dp))
                Transport(player, actions)
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun Backdrop(track: Track, accent: Color) {
    val wash = lerp(accent, Luma.Bg, 0.18f)
    Box(Modifier.fillMaxWidth().fillMaxHeight(0.64f)) {
        if (track.art != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Static blur of the cover: a still light source, never animated.
            Artwork(track.art, track.id, Modifier.fillMaxSize().blur(90.dp, BlurredEdgeTreatment.Rectangle).alpha(0.5f), RectangleShape)
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to wash.copy(alpha = 0.92f), 0.45f to wash.copy(alpha = 0.42f), 1f to Luma.Bg)
            )
        )
    }
}

@Composable
private fun LyricsPreview(lyrics: Lyrics, position: StateFlow<Long>) {
    val muted = Luma.Muted.copy(alpha = 0.62f)
    app.luma.perf.TraceRecompose("Lyrics")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (lyrics.synced) {
            val pos by position.collectAsStateWithLifecycle()
            val idx = LrcParser.currentIndex(lyrics.lines, pos)
            val center = idx.coerceAtLeast(0)
            for (k in -1..1) {
                val line = lyrics.lines.getOrNull(center + k)
                val active = k == 0 && idx >= 0
                Text(
                    line?.text?.ifBlank { "♪" } ?: " ",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    color = if (active) Luma.Text else muted,
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = 3.dp),
                )
            }
        } else {
            Text(stringResource(R.string.lyrics_unsynced), style = MaterialTheme.typography.labelSmall, color = Luma.Muted)
            Spacer(Modifier.height(4.dp))
            lyrics.lines.take(3).forEach {
                Text(it.text, style = MaterialTheme.typography.bodyLarge, color = Luma.Text.copy(alpha = 0.78f),
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 3.dp))
            }
        }
    }
}

@Composable
private fun SeekSection(durationMs: Long, position: StateFlow<Long>, onSeek: (Long) -> Unit) {
    val pos by position.collectAsStateWithLifecycle()
    app.luma.perf.TraceRecompose("Seek")
    var drag by remember { mutableStateOf<Float?>(null) }
    val frac = drag ?: if (durationMs > 0) (pos.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val shown = (frac * durationMs).toLong()
    val seekLabel = stringResource(R.string.cd_seek)
    val stateText = stringResource(R.string.seek_state, formatTime(shown), formatTime(durationMs))
    Column(Modifier.padding(horizontal = 24.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(48.dp) // generous invisible touch target around a 3 dp line
                .pointerInput(durationMs) {
                    detectTapGestures { o -> if (durationMs > 0) onSeek(((o.x / size.width).coerceIn(0f, 1f) * durationMs).toLong()) }
                }
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f) },
                        onHorizontalDrag = { change, _ -> drag = (change.position.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { drag?.let { if (durationMs > 0) onSeek((it * durationMs).toLong()) }; drag = null },
                        onDragCancel = { drag = null },
                    )
                }
                .semantics {
                    contentDescription = seekLabel
                    stateDescription = stateText
                    progressBarRangeInfo = ProgressBarRangeInfo(frac, 0f..1f)
                    setProgress { v -> onSeek((v.coerceIn(0f, 1f) * durationMs).toLong()); true }
                },
        ) {
            val dragging = drag != null
            Canvas(Modifier.fillMaxSize()) {
                val y = size.height / 2
                val x = size.width * frac
                val stroke = 3.dp.toPx()
                drawLine(Color.White.copy(alpha = 0.16f), Offset(0f, y), Offset(size.width, y), stroke, StrokeCap.Round)
                drawLine(Luma.Lime, Offset(0f, y), Offset(x, y), stroke, StrokeCap.Round)
                drawCircle(Luma.Lime, (if (dragging) 9.dp else 7.dp).toPx(), Offset(x, y))
                drawCircle(Luma.Bg.copy(alpha = 0.35f), (if (dragging) 9.dp else 7.dp).toPx(), Offset(x, y), style = Stroke(1.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth().offset(y = (-8).dp)) {
            Text(formatTime(shown), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Luma.Muted)
            Spacer(Modifier.weight(1f))
            Text("-" + formatTime((durationMs - shown).coerceAtLeast(0)), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Luma.Muted)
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
            container = if (player.shuffle) Luma.Raised2 else Color.Transparent,
            tint = if (player.shuffle) Luma.Lime else Luma.Text.copy(alpha = 0.8f),
            stateDescription = if (player.shuffle) on else off,
        )
        CircleIconButton(Icons.Rounded.SkipPrevious, stringResource(R.string.cd_previous), a.onPrevious, size = 52.dp, container = Luma.Raised, iconSize = 24.dp)
        CircleIconButton(
            if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            stringResource(if (player.isPlaying) R.string.cd_pause else R.string.cd_play),
            a.onToggle, size = 74.dp, container = Luma.Lime, tint = Luma.OnLime, iconSize = 34.dp,
        )
        CircleIconButton(Icons.Rounded.SkipNext, stringResource(R.string.cd_next), a.onNext, size = 52.dp, container = Luma.Raised, iconSize = 24.dp)
        CircleIconButton(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.cd_queue), a.onQueue,
            container = Color.Transparent, tint = Luma.Text.copy(alpha = 0.8f),
            stateDescription = when (player.repeatMode) { Player.REPEAT_MODE_ONE -> stringResource(R.string.repeat_one); Player.REPEAT_MODE_ALL -> stringResource(R.string.repeat_all); else -> null })
    }
}
