package app.Nana.ui.screens

import android.content.Context
import android.content.Intent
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
import app.Nana.playback.PlaybackAnchor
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.lifecycle.repeatOnLifecycle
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
    /** Lyrics or queue, shown inside the player. */
    panel: @Composable (PlayerPanel) -> Unit = {},
    sourceLabel: String = "",
    /** Media3's neighbours (shuffle/repeat applied), revealed while swiping the cover. */
    previousTrack: Track? = null,
    nextTrack: Track? = null,
    reduceMotion: Boolean = false,
    /** "Party · 3" while a Nana Party is active; replaces the source label and opens the party sheet. */
    partyLabel: String? = null,
    /** The playback clock. With it the seek bar moves smoothly by itself; without it (still pictures) it follows [position]. */
    clock: StateFlow<PlaybackAnchor>? = null,
    /** The quality badge between the two times; a slot of its own, so a late answer never moves anything. */
    badge: @Composable () -> Unit = {},
) {
    TraceRecompose("NowPlaying.body")
    val ctx = LocalContext.current
    // On wide screens the whole player is capped to the cover's width plus margins, so cover, text and controls share
    // one left content edge.
    val m = motion
    val lyricsOpen = m?.panel == PlayerPanel.LYRICS
    // The empty pointer input makes the whole card touchable, so nothing falls through to the lists behind it. It sits inside
    // the card's clip: around a landing capsule the dock can be used again at once.
    Box(modifier.fillMaxSize().card(m).then(if (m == null) Modifier else Modifier.onPlaced { m.base = it }.pointerInput(Unit) {}).drawBehind {
        if (m == null || m.reduce) backdrop.draw(this)
        else { val p = m.p(); backdrop.draw(this, MotionMath.solid(p), if (p < 1f) m.cardTop(p) else 0f) }
        // The room gets darker for reading; the cover's colours stay.
        val w = m?.lyricsP() ?: 0f
        if (w > 0f) drawRect(Color.Black, alpha = 0.30f * w * MotionMath.solid(m!!.p()))
    }, contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 468.dp)
                .fillMaxSize()
                .then(if (m == null) Modifier else Modifier.graphicsLayer { translationY = m.surfaceY() })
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
            val headTop = with(density) { 2.dp.roundToPx() }; val headHeight = with(density) { 62.dp.roundToPx() }
            val coverDesc = stringResource(R.string.cd_cover_of, track.album.ifBlank { track.title })
            androidx.compose.ui.layout.Layout(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                content = {
                    // Where the cover rests while the lyrics are open, with title and artist beside it.
                    Spacer(Modifier.layoutId("thumb").size(48.dp).spot(m) { thumb = it })
                    if (m != null) Box(Modifier.layoutId("panel").spot(m) { lyricsZone = it }.graphicsLayer { alpha = MotionMath.window(0.55f, 0.95f, m.p()); compositingStrategy = CompositingStrategy.ModulateAlpha }) {
                        LyricsSlot(m, panel)
                    }
                    // The shadow is its own layer under the cover: softer while paused, gone while the cover is small.
                    Box(Modifier.layoutId("shadow").then(if (m == null) Modifier else Modifier.graphicsLayer {
                        flight(m, size.width); alpha = if (m.p() >= 1f) 1f else 0f
                        val lift = ((m.rest.value - MotionSpec.PAUSED_COVER) / (1f - MotionSpec.PAUSED_COVER)).coerceIn(0f, 1f)
                        shape = CoverShape; clip = false; shadowElevation = (5.dp + 17.dp * lift).toPx() * (1f - m.lyricsP())
                    }.background(Color.Black, CoverShape)))
                    BoxWithConstraints(Modifier.layoutId("cover").spot(m) { cover = it }.then(if (m == null) Modifier else Modifier.graphicsLayer {
                        val k = flight(m, size.width); val p = m.p(); val w = m.lyricsP()
                        // From circle to square. The resting cover isn't clipped: its neighbours slide in beside it.
                        if (p < 1f || w > 0f) { clip = true; shape = RoundedCornerShape(MotionMath.mix(m.coverSide / 2f, MotionMath.mix(8.dp.toPx(), 9.dp.toPx(), w), MotionMath.ease(0f, 0.85f, p)) / k) } else clip = false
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
                    Box(Modifier.layoutId("row").fillMaxWidth()) { TrackRow(track, liked, actions, m) }
                    Column(Modifier.layoutId("controls").fillMaxWidth()) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Box(Modifier.arrives(m, 2, withTitle = true)) { SeekSection(player.durationMs, position, { if (player.canSeek) actions.onSeek(it) }, m, clock, badge) }
                            Spacer(Modifier.height(16.dp))
                            Box(Modifier.arrives(m, 3, withTitle = true)) { Transport(player, actions) }
                        }
                    }
                },
            ) { measurables, c ->
                fun find(id: String) = measurables.firstOrNull { it.layoutId == id }
                val row = find("row")!!.measure(c.copy(minHeight = 0)); val controls = find("controls")!!.measure(c.copy(minHeight = 0))
                val under = row.height + 8.dp.roundToPx()
                val side = minOf(c.maxWidth, cap, (c.maxHeight - under - controls.height - gap).coerceAtLeast(0))
                val square = androidx.compose.ui.unit.Constraints.fixed(side, side)
                val cover = find("cover")!!.measure(square); val shadow = find("shadow")!!.measure(square)
                val thumb = find("thumb")!!.measure(c.copy(minWidth = 0, minHeight = 0))
                val total = side + gap + under + controls.height
                val top = ((c.maxHeight - total) / 2).coerceAtLeast(0)
                val below = top + side + gap
                // Between the small header and the seek bar: the words get the cover's place and the title's.
                val words = find("panel")?.measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth, (below + under - headHeight).coerceAtLeast(0)))
                layout(c.maxWidth, c.maxHeight) {
                    thumb.placeRelative(0, headTop)
                    words?.placeRelative(0, headHeight)
                    shadow.placeRelative((c.maxWidth - side) / 2, top)
                    cover.placeRelative((c.maxWidth - side) / 2, top)
                    row.placeRelative(0, below)
                    controls.placeRelative(0, below + under)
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
            QueueSlot(m, panel)
        }
    }
}

/** Panels come and go in scopes of their own: the player around them is not composed again. */
@Composable
private fun LyricsSlot(m: PlayerMotion, panel: @Composable (PlayerPanel) -> Unit) { if (m.lyricsShown) panel(PlayerPanel.LYRICS) }

@Composable
private fun QueueSlot(m: PlayerMotion, panel: @Composable (PlayerPanel) -> Unit) {
    if (!m.queueShown) return
    val sheet = LocalPalette.current.sheet
    Box(Modifier.widthIn(max = 492.dp).fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 60.dp, bottom = 12.dp)
        .spot(m) { queueZone = it }.unfold(m).background(sheet).pointerInput(Unit) { detectTapGestures { } }) { panel(PlayerPanel.QUEUE) }
}

// ---------- motion: everything below reads the progress in the draw or placement phase only ----------

/**
 * The card: a rounded window that opens from the capsule to the whole screen. Once it has reached the edges nothing is
 * clipped, also during the rebound, so no gap can open there. Near the dock the whole card is one soft body with the glass.
 */
private fun Modifier.card(m: PlayerMotion?) = if (m == null) this else this.graphicsLayer {
    if (m.reduce) { alpha = m.progress.value.coerceIn(0f, 1f); clip = false }
    else if (m.clips) {
        shape = m.cardShape(); clip = true
        val c = m.from().center
        if (size.width > 0f && size.height > 0f) transformOrigin = TransformOrigin(c.x / size.width, c.y / size.height)
        scaleX = m.squashX(); scaleY = m.squashY(); translationY = m.dipY()
    } else clip = false
}

/** Remembers where this part rests (without any of its own movement). */
private fun Modifier.spot(m: PlayerMotion?, set: PlayerMotion.(Rect) -> Unit) = if (m == null) this else this.onPlaced { val b = m.base; m.set(Rect(if (b != null && b.isAttached) b.localPositionOf(it, Offset.Zero) else it.positionInRoot(), it.size.toSize())) }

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
        val t = MotionMath.group(group, m.p())
        alpha = t; translationY = MotionSpec.RISE_DP.dp.toPx() * (1f - MotionMath.settle(t)) + if (withTitle) m.blockShift() else 0f
        // Like and more belong to the title: with the lyrics open they are up beside it.
        if (group == 1) { alpha = t * m.headAlpha(); translationY += m.rowShift() }
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/** Title and artist travel between their three places, scaled as layers (the font never changes). */
private fun Modifier.travels(m: PlayerMotion?, artist: Boolean, startScale: Float): Modifier = if (m == null) this else this
    .spot(m) { if (artist) this.artist = it else title = it }
    .graphicsLayer {
        val from = if (artist) m.miniArtist else m.miniTitle; val to = if (artist) m.artist else m.title
        if (from.height <= 0f && m.p() < 1f || to.height <= 0f) return@graphicsLayer
        if (m.p() >= 1f && m.lyrics.value <= 0f) return@graphicsLayer
        val k = m.textScale(artist, startScale)
        scaleX = k; scaleY = k; transformOrigin = TransformOrigin(if (m.rtl) 1f else 0f, 0f)
        translationX = m.textX(artist); translationY = m.textTop(artist) - to.top; alpha = m.textAlpha(artist)
    }

/** The queue grows out of its button and swings a little when it arrives. */
@Composable
private fun Modifier.unfold(m: PlayerMotion): Modifier = this.graphicsLayer {
    val raw = m.queue.value; val t = raw.coerceIn(0f, 1f); val shown = MotionMath.window(0.55f, 0.95f, m.p())
    if (m.reduce) { alpha = t; clip = true; shape = PanelShape; return@graphicsLayer }
    val z = m.queueZone; val b = m.queueButton
    val c = if (b.width > 0f) b.translate(-z.left, -z.top) else Rect(size.width / 2, size.height, size.width / 2, size.height)
    alpha = MotionMath.window(0f, 0.18f, t) * shown; clip = true
    val k = 1f + 0.5f * (raw - 1f).coerceAtLeast(0f); scaleX = k; scaleY = k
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
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { contentDescription = from; heading() },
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
    Row(Modifier.fillMaxWidth().spot(m) { trackRow = it }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(track.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Nana.Text,
                maxLines = if (big) 2 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.travels(m, false, type.titleSmall.fontSize.value / type.titleLarge.fontSize.value))
            Spacer(Modifier.height(2.dp))
            Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.travels(m, true, type.bodySmall.fontSize.value / type.bodyMedium.fontSize.value))
        }
        LikeButton(liked, a.onLike, Modifier.arrives(m, 1, withTitle = true))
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

/** The heart fills from its middle and gives one short elastic beat. */
@Composable
private fun LikeButton(liked: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val still = LocalReduceMotion.current; val accent = Nana.Accent
    val fill = androidx.compose.animation.core.animateFloatAsState(if (liked) 1f else 0f, if (still) androidx.compose.animation.core.snap() else if (liked) spring(0.52f, 520f) else spring(0.9f, 700f), label = "like")
    GlassButton(stringResource(if (liked) R.string.cd_unlike else R.string.cd_like), onClick, modifier, discAtRest = 0f) {
        Icon(Icons.Rounded.FavoriteBorder, null, tint = Nana.Text, modifier = Modifier.size(24.dp).graphicsLayer { alpha = (1f - fill.value).coerceIn(0f, 1f) })
        Icon(Icons.Rounded.Favorite, null, tint = accent, modifier = Modifier.size(24.dp).graphicsLayer { val f = fill.value; alpha = (f * 3f).coerceIn(0f, 1f); val k = f.coerceIn(0f, 1.25f); scaleX = k; scaleY = k })
    }
}

/**
 * Thin track with a small round thumb and a 48 dp touch area. The thumb and track are drawn from state read in the
 * draw phase: drag moves and position ticks redraw without recomposing; only the time labels recompose, once per
 * shown second. One seek on release; the released position is held until the player confirms it.
 */
@Composable
private fun SeekSection(durationMs: Long, position: StateFlow<Long>, onSeek: (Long) -> Unit, m: PlayerMotion? = null, clock: StateFlow<PlaybackAnchor>? = null, badge: @Composable () -> Unit = {}) {
    val width = remember { mutableIntStateOf(0) }
    val pos = if (clock == null) position.collectAsStateWithLifecycle() else rememberSmoothPosition(clock, durationMs, width)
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
                .onSizeChanged { width.intValue = it.width }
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
        Box(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().offset(y = (-10).dp)) {
            Text(formatTime(shownMs), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Muted,
                modifier = Modifier.graphicsLayer { translationX = -5.dp.toPx() * grow.value; translationY = 6.dp.toPx() * grow.value })
            Spacer(Modifier.weight(1f))
            Text(formatTime(durationMs), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Muted,
                modifier = Modifier.graphicsLayer { translationX = 5.dp.toPx() * grow.value; translationY = 6.dp.toPx() * grow.value })
        }
            // Takes no height of its own: the row of times decides, with or without a badge.
            Box(Modifier.align(Alignment.TopCenter).layout { x, c -> val b = x.measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = (c.maxWidth * 0.62f).toInt())); layout(b.width, 0) { b.place(0, -(14.dp.roundToPx())) } }) { badge() }
        }
    }
}

/**
 * The song's position for drawing. The clock is read again whenever the bar has moved by half a pixel: on a short song at
 * the display's full rate, on a long one a few times per second. More would draw the same picture again.
 */
@Composable
private fun rememberSmoothPosition(clock: StateFlow<PlaybackAnchor>, durationMs: Long, width: IntState): State<Long> {
    val out = remember { mutableLongStateOf(clock.value.at(android.os.SystemClock.elapsedRealtime())) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(clock, durationMs, owner) {
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            clock.collectLatest { a ->
                while (true) {
                    out.longValue = a.at(android.os.SystemClock.elapsedRealtime())
                    if (!a.advancing) break
                    val step = seekStepMs(durationMs, width.intValue, a.speed)
                    if (step < 12) withFrameNanos { } else delay(step)
                }
            }
        }
    }
    return out
}
internal fun seekStepMs(durationMs: Long, widthPx: Int, speed: Float): Long = if (durationMs <= 0 || widthPx <= 0) 250 else (durationMs / (2.0 * widthPx) / speed.coerceAtLeast(0.1f)).toLong().coerceIn(1, 250)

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
    val noLyrics = stringResource(R.string.lyrics_empty_title)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        PlainIcon(Icons.Rounded.Share, stringResource(R.string.cd_share), { share(ctx, track) }, modifier = Modifier.offset(x = (-12).dp))
        // Always opens: without words the panel says so and offers to add some.
        PlainIcon(
            Icons.Rounded.Lyrics, stringResource(R.string.cd_lyrics), a.onLyrics,
            tint = if (m?.panel == PlayerPanel.LYRICS) Nana.Accent else if (hasLyrics) Nana.Text else Nana.Muted,
            stateDescription = if (hasLyrics) null else noLyrics,
        )
        PlainIcon(Icons.AutoMirrored.Rounded.PlaylistAdd, stringResource(R.string.cd_add_playlist), a.onAddToPlaylist, modifier = Modifier.offset(x = 12.dp))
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
