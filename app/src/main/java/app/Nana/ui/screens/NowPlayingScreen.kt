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
import app.Nana.ui.glass.*
import app.Nana.ui.player.*
import app.Nana.ui.theme.LocalPalette
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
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
 * With a [motion] it grows out of the mini-player: every part flies from its place there, driven by one progress value
 * that is read only while drawing. Without one (still pictures, tests) everything is simply in place.
 * Only the seek section listens to playback position.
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
    motion: PlayerMotion? = null,
    /** Lyrics or queue, shown inside the player and unfolding from the button that opens it. */
    panel: @Composable (PlayerPanel) -> Unit = {},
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
    val m = motion
    val lyricsOpen = m?.panel == PlayerPanel.LYRICS
    Box(modifier.fillMaxSize().card(m).drawBehind {
        if (m == null || m.reduce) backdrop.draw(this)
        else { val p = m.progress.value; backdrop.draw(this, MotionMath.solid(p), if (p < 1f) m.cardTop(p).coerceAtLeast(0f) else 0f) }
    }, contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 468.dp)
                .fillMaxSize()
                .then(if (m == null) Modifier else Modifier.graphicsLayer { translationY = m.stretch() * 0.6f })
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
        ) {
            TopBar(sourceLabel, actions, m, partyLabel)
            // Cover + track row + seek + transport form one centred group; spare height goes above and below it. The
            // controls are measured first and the cover gets what is left (capped at 420 dp), so on short screens or
            // with large text the cover shrinks before anything else.
            val density = LocalDensity.current
            val gap = with(density) { 24.dp.roundToPx() }
            val cap = with(density) { 420.dp.roundToPx() }
            val bleed = with(density) { 12.dp.roundToPx() }
            val coverDesc = stringResource(R.string.cd_cover_of, track.album.ifBlank { track.title })
            androidx.compose.ui.layout.Layout(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                content = {
                    if (lyricsOpen) Box(Modifier.layoutId("panel").spot(m) { panelZone = it }.unfold(m!!) { m.lyricsButton }.background(Color.Black.copy(alpha = 0.20f))) {
                        panel(PlayerPanel.LYRICS)
                    }
                    // The shadow is its own layer under the cover: softer while paused, gone while the cover is small.
                    Box(Modifier.layoutId("shadow").then(if (m == null) Modifier else Modifier.graphicsLayer {
                        flight(m, size.width); alpha = if (m.p() >= 0.98f) 1f else 0f
                        val lift = ((m.rest.value - MotionSpec.PAUSED_COVER) / (1f - MotionSpec.PAUSED_COVER)).coerceIn(0f, 1f)
                        shape = CoverShape; clip = false; shadowElevation = (5.dp + 17.dp * lift).toPx() * (1f - m.lyricsP()).coerceIn(0f, 1f)
                    }.background(Color.Black, CoverShape)))
                    BoxWithConstraints(Modifier.layoutId("cover").spot(m) { cover = it }.then(if (m == null) Modifier else Modifier.graphicsLayer {
                        val k = flight(m, size.width); val p = m.p().coerceIn(0f, 1f); val w = m.lyricsP().coerceIn(0f, 1f)
                        // From circle to square. The resting cover isn't clipped: its neighbours slide in beside it.
                        if (p < 1f || w > 0f) { clip = true; shape = RoundedCornerShape(MotionMath.mix(m.coverSide / 2f, MotionMath.mix(8.dp.toPx(), 7.dp.toPx(), w), MotionMath.ease(0f, 0.85f, p)) / k) } else clip = false
                    })) {
                        val side = maxWidth
                        // Swipe the cover: left = next, right = previous. Neighbours sit one cover + 32 dp away, so they
                        // enter from the screen edge; only the drag offset changes per frame (draw phase).
                        app.Nana.ui.components.TrackSwipe(track, previousTrack, nextTrack, actions.onSwipeTrack, Modifier.size(side),
                            gap = 32.dp, clip = false, enabled = !lyricsOpen, reduceMotion = reduceMotion) { t, isCurrent ->
                            Artwork(t.art, t.id, Modifier.size(side), CoverShape, iconSize = 64.dp, sizeHint = side, seedHint = if (m != null) 40.dp else null,
                                contentDescription = if (isCurrent) coverDesc else null)
                        }
                    }
                    Column(Modifier.layoutId("controls").fillMaxWidth()) {
                        TrackRow(track, liked, actions, m)
                        Spacer(Modifier.height(8.dp))
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Box(Modifier.arrives(m, 2, withTitle = true)) { SeekSection(player.durationMs, position, actions.onSeek, m) }
                            Spacer(Modifier.height(16.dp))
                            Box(Modifier.arrives(m, 3, withTitle = true)) { Transport(player, actions) }
                        }
                    }
                },
            ) { measurables, c ->
                fun find(id: String) = measurables.firstOrNull { it.layoutId == id }
                val controls = find("controls")!!.measure(c.copy(minHeight = 0))
                val side = minOf(c.maxWidth, cap, (c.maxHeight - controls.height - gap).coerceAtLeast(0))
                val square = androidx.compose.ui.unit.Constraints.fixed(side, side)
                val cover = find("cover")!!.measure(square); val shadow = find("shadow")!!.measure(square)
                val total = side + gap + controls.height
                val top = ((c.maxHeight - total) / 2).coerceAtLeast(0)
                val below = top + side + gap
                val lyricsZone = find("panel")?.measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth + 2 * bleed, (below - bleed).coerceAtLeast(0)))
                layout(c.maxWidth, c.maxHeight) {
                    lyricsZone?.placeRelative(-bleed, 0)
                    shadow.placeRelative((c.maxWidth - side) / 2, top)
                    cover.placeRelative((c.maxWidth - side) / 2, top)
                    controls.placeRelative(0, below)
                }
            }
            Column(Modifier.fillMaxWidth().arrives(m, 4)) {
                Spacer(Modifier.height(16.dp))
                BottomRow(track, lyrics != null, actions, ctx, m)
                Spacer(Modifier.height(8.dp))
            }
        }
        if (m != null) {
            Handle(m)
            if (m.panel == PlayerPanel.QUEUE) {
                val sheet = LocalPalette.current.sheet
                Box(Modifier.widthIn(max = 492.dp).fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 60.dp, bottom = 12.dp)
                    .spot(m) { panelZone = it }.unfold(m) { m.queueButton }.background(sheet).pointerInput(Unit) { detectTapGestures { } }) { panel(PlayerPanel.QUEUE) }
            }
        }
    }
}

// ---------- motion: everything below reads the progress in the draw or placement phase only ----------

/** The card: a rounded window that opens from the capsule to the whole screen. Fully open, nothing is clipped. */
private fun Modifier.card(m: PlayerMotion?) = if (m == null) this else this.graphicsLayer {
    if (m.reduce) { alpha = m.progress.value.coerceIn(0f, 1f); clip = false }
    else if (m.clips) { shape = m.cardShape(); clip = true } else clip = false
}

/** Remembers where this part rests (without any of its own movement). */
private fun Modifier.spot(m: PlayerMotion?, set: PlayerMotion.(Rect) -> Unit) = if (m == null) this else this.onPlaced { m.set(Rect(it.positionInRoot(), it.size.toSize())) }

/** Moves the cover's layer to where the cover flies right now. Returns its scale. */
private fun androidx.compose.ui.graphics.GraphicsLayerScope.flight(m: PlayerMotion, width: Float): Float {
    if (width <= 0f || m.cover.width <= 0f) return 1f
    val k = (m.coverSide / width).coerceAtLeast(0.01f)
    scaleX = k; scaleY = k; translationX = m.coverX() - m.cover.center.x; translationY = m.coverY() - m.cover.center.y
    return k
}

/** Controls rise 14 dp and fade in one after another; closing plays the same backwards. */
private fun Modifier.arrives(m: PlayerMotion?, group: Int, withTitle: Boolean = false) = if (m == null) this else this.graphicsLayer {
    if (!m.reduce) {
        val t = MotionMath.group(group, m.progress.value)
        alpha = t; translationY = MotionSpec.RISE_DP.dp.toPx() * (1f - MotionMath.settle(t)) + if (withTitle) m.blockShift() else 0f; compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/** Title and artist travel from the mini-player's lines to their own, scaled as layers (the font never changes). */
private fun Modifier.travels(m: PlayerMotion?, artist: Boolean, startScale: Float): Modifier = if (m == null) this else this
    .spot(m) { if (artist) this.artist = it else title = it }
    .graphicsLayer {
        val from = if (artist) m.miniArtist else m.miniTitle; val to = if (artist) m.artist else m.title
        if (m.reduce || from.height <= 0f || to.height <= 0f) return@graphicsLayer
        val p = MotionMath.textProgress(m.progress.value)
        if (p >= 1f) return@graphicsLayer
        val k = MotionMath.mix(startScale, 1f, p)
        scaleX = k; scaleY = k; transformOrigin = TransformOrigin(if (m.rtl) 1f else 0f, 0f)
        translationX = if (m.rtl) (from.right - to.right) * (1f - p) else (from.left - to.left) * (1f - p)
        translationY = m.textTop(to, from) - to.top
        if (artist) alpha = MotionMath.mix(m.miniArtistAlpha(), 1f, MotionMath.window(0f, 0.4f, p))
    }

/** A panel grows out of [button]: first its outline, then what is in it. */
@Composable
private fun Modifier.unfold(m: PlayerMotion, button: () -> Rect): Modifier = this.graphicsLayer {
    val t = m.panelProgress.value.coerceIn(0f, 1f)
    if (m.reduce) { alpha = t; clip = true; shape = PanelShape; return@graphicsLayer }
    val z = m.panelZone; val b = button()
    val c = if (b.width > 0f) b.translate(-z.left, -z.top) else Rect(size.width / 2, size.height, size.width / 2, size.height)
    alpha = MotionMath.window(0f, 0.18f, t); clip = true
    shape = WindowShape(MotionMath.mix(c.left, 0f, t), MotionMath.mix(c.top, 0f, t), MotionMath.mix(c.right, size.width, t), MotionMath.mix(c.bottom, size.height, t), MotionMath.mix(c.height / 2f, 26.dp.toPx(), t))
}
private val PanelShape = RoundedCornerShape(26.dp)

/** Small glass grab handle: rides on the card's top edge and rests under the status bar. */
@Composable
private fun Handle(m: PlayerMotion) {
    val status = WindowInsets.statusBars.getTop(LocalDensity.current)
    Box(Modifier.size(36.dp, 5.dp).graphicsLayer {
        val p = m.p(); translationY = MotionMath.mix(m.cardTop(p) + 8.dp.toPx(), status + 2.dp.toPx(), MotionMath.window(0.5f, 1f, p))
        alpha = MotionMath.window(0.10f, 0.35f, p)
    }.drawBehind {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Color.White, cornerRadius = r, alpha = 0.26f)
        drawRoundRect(Color.White, Offset(0.5f, 0.5f), Size(size.width - 1f, size.height - 1f), r, alpha = 0.30f, style = Stroke(1f))
    })
}

@Composable
private fun TopBar(source: String, a: NowPlayingActions, m: PlayerMotion?, party: String? = null) {
    val from = stringResource(R.string.np_playing_from, source)
    Box(Modifier.fillMaxWidth().height(56.dp)) {
    // Where the cover rests while the lyrics are open: beside the close button.
    if (m != null) Spacer(Modifier.align(Alignment.CenterStart).padding(start = 44.dp).size(36.dp).spot(m) { thumb = it })
    Row(Modifier.fillMaxSize().arrives(m, 0), verticalAlignment = Alignment.CenterVertically) {
        PlainIcon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.cd_close), a.onBack, iconSize = 28.dp, modifier = Modifier.offset(x = (-12).dp), glass = true)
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
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).then(if (m == null) Modifier else Modifier.graphicsLayer { alpha = 1f - MotionMath.window(0f, 0.5f, m.lyricsP()) }).semantics { contentDescription = from; heading() },
        )
        PlainIcon(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.cd_queue), a.onQueue, modifier = Modifier.offset(x = 12.dp).spot(m) { queueButton = it }, glass = true)
    } }
}

@Composable
private fun TrackRow(track: Track, liked: Boolean, a: NowPlayingActions, m: PlayerMotion?) {
    var menu by remember { mutableStateOf(false) }
    // Large text may wrap the title onto a second line; it never overlaps the controls below.
    val big = LocalDensity.current.fontScale > 1.3f
    val type = MaterialTheme.typography
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(track.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Nana.Text,
                maxLines = if (big) 2 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.travels(m, false, type.titleSmall.fontSize.value / type.titleLarge.fontSize.value))
            Spacer(Modifier.height(2.dp))
            Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.travels(m, true, type.bodySmall.fontSize.value / type.bodyMedium.fontSize.value))
        }
        PlainIcon(
            if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            stringResource(if (liked) R.string.cd_unlike else R.string.cd_like), a.onLike,
            tint = if (liked) Nana.Accent else Nana.Text, modifier = Modifier.arrives(m, 1, withTitle = true),
        )
        Box(Modifier.arrives(m, 1, withTitle = true)) {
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
private fun SeekSection(durationMs: Long, position: StateFlow<Long>, onSeek: (Long) -> Unit, m: PlayerMotion? = null) {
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
    // 0 at rest, 1 while scrubbing: thickness, knob and labels all follow this one spring in the draw phase.
    val grow = remember { Animatable(0f) }
    val still = LocalReduceMotion.current
    val scrubbing by remember { derivedStateOf { drag != null } }
    LaunchedEffect(scrubbing, still) { val to = if (scrubbing) 1f else 0f; if (still) grow.snapTo(to) else grow.animateTo(to, spring(0.72f, 420f)) }
    val lens = remember { Path() }
    Column(Modifier.spot(m) { seek = it }) {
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
                    val g = grow.value; val x = size.width * fraction(); val y = size.height / 2
                    val line = MotionMath.mix(3f, 7f, g).dp.toPx(); val knob = MotionMath.mix(6f, 13f, g).dp.toPx()
                    track(rest, palette.text, x, y, line)
                    if (g > 0.01f) {
                        // The knob becomes a lens: inside it the same bar is drawn again, magnified around the finger.
                        lens.rewind(); lens.addOval(Rect(Offset(x, y), knob))
                        drawCircle(Color.Black, knob + 2.dp.toPx() * g, Offset(x, y + 1.dp.toPx()), alpha = 0.18f * g)
                        clipPath(lens) {
                            drawCircle(Color.White, knob, Offset(x, y), alpha = 0.16f + 0.84f * (1f - g))
                            scale(1f + 0.45f * g, Offset(x, y)) { track(rest, palette.text, x, y, line) }
                        }
                        drawCircle(LensEdge, knob - 0.75.dp.toPx(), Offset(x, y), alpha = g.coerceIn(0f, 1f), style = Stroke(1.5.dp.toPx()))
                    } else drawCircle(palette.text, knob, Offset(x, y))
                },
        )
        Row(Modifier.fillMaxWidth().offset(y = (-10).dp)) {
            Text(formatTime(shownMs), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Muted,
                modifier = Modifier.graphicsLayer { translationX = -5.dp.toPx() * grow.value; translationY = 6.dp.toPx() * grow.value })
            Spacer(Modifier.weight(1f))
            Text(formatTime(durationMs), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Muted,
                modifier = Modifier.graphicsLayer { translationX = 5.dp.toPx() * grow.value; translationY = 6.dp.toPx() * grow.value })
        }
    }
}

private val LensEdge = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.95f), 1f to Color.White.copy(alpha = 0.55f))

private fun androidx.compose.ui.graphics.drawscope.DrawScope.track(rest: Color, on: Color, x: Float, y: Float, line: Float) {
    drawLine(rest, Offset(0f, y), Offset(size.width, y), line, StrokeCap.Round)
    drawLine(on, Offset(0f, y), Offset(x, y), line, StrokeCap.Round)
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
    val press = rememberGlassPress()
    app.Nana.ui.components.PulseOnChange(playing, press)
    Box(
        Modifier.size(72.dp).glassPress(press, !LocalReduceMotion.current).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.glassSwell(press),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(64.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) { PlayPauseGlyph(playing, Color.Black, 36.dp) }
        Box(Modifier.size(72.dp).drawBehind { val t = press.ring.value; if (t < 1f) drawCircle(Color.White, size.minDimension / 2f * (0.88f + 0.22f * t), alpha = 0.35f * (1f - t), style = Stroke(1.5.dp.toPx())) })
    }
}

/** Repeat and shuffle: accent color and a small dot under the icon when on, so state never relies on color alone. */
@Composable
private fun StateIcon(icon: ImageVector, label: String, on: Boolean, state: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = Nana.Accent
    GlassButton(label, onClick, modifier.semantics { stateDescription = state }, discAtRest = 0f) { Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = if (on) accent else Nana.Text, modifier = Modifier.size(24.dp))
        if (on) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(4.dp).background(accent, CircleShape))
    } }
}

@Composable
private fun BottomRow(track: Track, hasLyrics: Boolean, a: NowPlayingActions, ctx: Context, m: PlayerMotion? = null) {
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
                modifier = Modifier.spot(m) { lyricsButton = it },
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

/** A glyph with a [size] touch target (at least 48 dp). [glass] shows its disc at rest; the others show it when touched. */
@Composable
private fun PlainIcon(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    size: Dp = 48.dp, iconSize: Dp = 24.dp, tint: Color = Nana.Text, stateDescription: String? = null, glass: Boolean = false,
) = GlassButton(label, onClick, if (stateDescription == null) modifier else modifier.semantics { this.stateDescription = stateDescription }, size = size, disc = size - 8.dp, discAtRest = if (glass) 1f else 0f) {
    Icon(icon, null, tint = tint, modifier = Modifier.size(iconSize))
}

/** Android's share sheet with the title and artist only; the audio file is never shared. */
private fun share(ctx: Context, t: Track) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, ctx.getString(R.string.share_text, t.title, t.artist))
    runCatching { ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.share_title)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
