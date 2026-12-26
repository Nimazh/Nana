package app.Nana.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.Nana.R
import app.Nana.data.*
import app.Nana.playback.PlayerUiState
import app.Nana.ui.components.*
import app.Nana.ui.theme.LocalPalette
import app.Nana.ui.theme.Nana
import app.Nana.ui.theme.Tabular
import app.Nana.ui.theme.themedBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

class TracksActions(
    val onPlayList: (List<Track>, Int) -> Unit = { _, _ -> },
    val onShuffle: (List<Track>) -> Unit = {},
    val onSort: (TrackSort, Boolean) -> Unit = { _, _ -> },
    val onTrackActions: (Track) -> Unit = {},
    val onTogglePlay: () -> Unit = {},
    val onPlayNext: (List<Track>) -> Unit = {},
    val onAddToQueue: (List<Track>) -> Unit = {},
    val onAddToPlaylist: (List<Track>) -> Unit = {},
    val onLike: (List<Track>) -> Unit = {},
    val onGrant: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onOpenLibrarySettings: () -> Unit = {},
)

/**
 * Sorts off the main thread. While a new order is computed the previous one stays on screen, so a sort change never
 * blocks input. Play statistics only matter (and only trigger a re-sort) for the two play-count sorts.
 */
@Composable
fun rememberSortedTracks(tracks: List<Track>, sort: TrackSort, ascending: Boolean, stats: Map<String, PlayStat>, audio: Map<String, app.Nana.audio.AudioInfo> = emptyMap(), filter: app.Nana.audio.AudioFilter = app.Nana.audio.AudioFilter()): SortedTracks? {
    val relevantStats = if (sort == TrackSort.MOST_PLAYED || sort == TrackSort.RECENTLY_PLAYED) stats else emptyMap()
    val relevantAudio = if (sort.technical || filter.active) audio else emptyMap()
    val result = produceState<SortedTracks?>(null, tracks, sort, ascending, relevantStats, relevantAudio, filter) {
        value = withContext(Dispatchers.Default) { sortTracksBy(if (filter.active) tracks.filter { filter.matches(relevantAudio[it.id]) } else tracks, sort, ascending, relevantStats, relevantAudio) }
    }
    return result.value
}

@Composable
fun TracksScreen(
    library: LibraryState,
    player: PlayerUiState,
    access: MusicAccess,
    sort: TrackSort,
    ascending: Boolean,
    actions: TracksActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    /** For screenshots: start with these songs selected, or with the fast-scroller bubble shown at this fraction. */
    initialSelection: Set<String> = emptySet(),
    previewScrollerAt: Float? = null,
    audio: Map<String, app.Nana.audio.AudioInfo> = emptyMap(),
    filter: app.Nana.audio.AudioFilter = app.Nana.audio.AudioFilter(),
    onFilter: ((app.Nana.audio.AudioFilter) -> Unit)? = null,
    badges: Boolean = false,
    onFilterOpened: () -> Unit = {},
) {
    app.Nana.perf.TraceRecompose("Tracks.body")
    val base = library.browseTracks
    val sorted = rememberSortedTracks(base, sort, ascending, library.stats, audio, filter)
    var selected by remember { mutableStateOf(initialSelection) }
    var sortOpen by remember { mutableStateOf(false) }
    var filterOpen by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()
    BackHandler(enabled = selecting) { selected = emptySet() }
    val list = sorted?.tracks.orEmpty()
    val pick = { list.filter { it.id in selected } }
    val rows = remember { RowHandler() }
    rows.list = list; rows.actions = actions; rows.player = player
    rows.selected = selected; rows.setSelected = { selected = it }

    Column(modifier.fillMaxSize().themedBackground()) {
        if (selecting) SelectionBar(selected.size, { selected = emptySet() },
            onPlayNext = { actions.onPlayNext(pick()); selected = emptySet() },
            onQueue = { actions.onAddToQueue(pick()); selected = emptySet() },
            onPlaylist = { actions.onAddToPlaylist(pick()); selected = emptySet() },
            onLike = { actions.onLike(pick()); selected = emptySet() },
        ) else CenteredTopBar(stringResource(R.string.nav_tracks), Modifier.statusBarsPadding()) {
            Row {
                if (onFilter != null) CircleIconButton(Icons.Rounded.FilterList, stringResource(R.string.aq_filter), { filterOpen = true; onFilterOpened() }, tint = if (filter.active) Nana.Accent else Nana.Text)
                CircleIconButton(Icons.Rounded.SwapVert, stringResource(R.string.cd_sort_tracks, stringResource(sortLabel(sort))), { sortOpen = true })
            }
        }
        when {
            !library.loaded -> Unit
            base.isEmpty() && library.hiddenCount > 0 -> StateMessage(Icons.Rounded.FilterAlt, stringResource(R.string.tracks_hidden_title),
                stringResource(R.string.tracks_hidden_body, library.hiddenCount), primary = stringResource(R.string.tracks_hidden_action) to actions.onOpenLibrarySettings)
            base.isEmpty() -> LibraryAccessState(access, library, LibraryActions(onGrant = actions.onGrant, onImport = actions.onImport, onOpenAppSettings = actions.onOpenAppSettings))
            else -> {
                TracksHeader(if (filter.active) list.size else base.size, sorted?.totalDurationMs ?: base.sumOf { it.durationMs }, library.browsingDemo,
                    onPlay = { if (list.isNotEmpty()) actions.onPlayList(list, 0) }, onShuffle = { if (list.isNotEmpty()) actions.onShuffle(list) })
                if (filter.active && sorted != null && list.isEmpty()) StateMessage(Icons.Rounded.FilterList, stringResource(R.string.aq_filter_none), stringResource(R.string.aq_filter_note), primary = stringResource(R.string.aq_filter_clear) to { onFilter?.invoke(app.Nana.audio.AudioFilter()) })
                else Box(Modifier.fillMaxSize()) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
                        itemsIndexed(list, key = { _, t -> t.id }, contentType = { _, _ -> "track" }) { i, t ->
                            val isSelected = t.id in selected
                            val now = when { t.id != player.currentId -> NowState.None; player.isPlaying -> NowState.Playing; else -> NowState.Paused }
                            // Callbacks read live state through stable holders, so a player event re-runs this item but
                            // the row itself is skipped unless its own values (now playing, selected) changed.
                            MediaRow(
                                title = t.title,
                                subtitle = if (t.album.isBlank()) t.artist else t.artist + " · " + t.album,
                                art = t.art, artSeed = t.id, demo = t.isDemo, nowState = now,
                                onClick = remember(t.id, i) { { rows.click(t, i) } },
                                onLongClick = remember(t.id) { { rows.toggle(t.id) } },
                                onClickLabel = stringResource(if (selecting) R.string.cd_select else R.string.cd_play_track, t.title),
                                modifier = if (isSelected) Modifier.background(Nana.Raised2).semantics { this.selected = true } else Modifier,
                            ) {
                                if (selecting) Icon(if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
                                    tint = if (isSelected) Nana.Accent else Nana.Muted, modifier = Modifier.padding(end = 10.dp).size(22.dp))
                                else if (badges) Column(Modifier.padding(end = 12.dp), horizontalAlignment = Alignment.End) {
                                    Text(formatTime(t.durationMs), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Muted)
                                    app.Nana.ui.audio.FormatTag(audio[t.id])
                                }
                                else Text(formatTime(t.durationMs), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Muted,
                                    modifier = Modifier.padding(end = 12.dp))
                            }
                        }
                    }
                    if (list.size > 40) FastScroller(listState, list.size, sorted?.sections.orEmpty(), sort.alphabetical,
                        Modifier.align(Alignment.TopEnd).padding(bottom = contentPadding.calculateBottomPadding()), previewScrollerAt)
                }
            }
        }
    }
    if (sortOpen) SortSheet(sort, ascending, { s, a -> actions.onSort(s, a) }, { sortOpen = false })
    if (filterOpen && onFilter != null) NanaSheet({ filterOpen = false }) { app.Nana.ui.audio.AudioFilterContent(filter, remember(audio, base) { base.mapNotNull { audio[it.id] } }, remember(audio, base, filter) { base.count { filter.matches(audio[it.id]) } }, onFilter) { filterOpen = false } }
}

/** Row callbacks that read the latest list, player and selection at click time. One instance per screen. */
private class RowHandler {
    var list: List<Track> = emptyList()
    var actions: TracksActions = TracksActions()
    var player: PlayerUiState = PlayerUiState()
    var selected: Set<String> = emptySet()
    var setSelected: (Set<String>) -> Unit = {}
    fun toggle(id: String) = setSelected(if (id in selected) selected - id else selected + id)
    fun click(t: Track, i: Int) {
        when {
            selected.isNotEmpty() -> toggle(t.id)
            t.id == player.currentId -> actions.onTogglePlay()
            else -> actions.onPlayList(list, list.indexOfFirst { it.id == t.id }.takeIf { it >= 0 } ?: i)
        }
    }
}

@Composable
private fun TracksHeader(count: Int, totalMs: Long, demo: Boolean, onPlay: () -> Unit, onShuffle: () -> Unit) {
    val n = NumberFormat.getIntegerInstance().format(count)
    val mins = totalMs / 60_000
    val dur = if (mins >= 60) stringResource(R.string.duration_hours, mins / 60, mins % 60) else stringResource(R.string.duration_minutes, mins)
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, bottom = 8.dp)) {
        // Its own line, with direction from its content, so it never wraps beside the buttons or reorders in RTL.
        Text(pluralStringResource(R.plurals.tracks_count, count, n) + " · " + dur + if (demo) " · " + stringResource(R.string.demo_tag) else "",
            style = MaterialTheme.typography.labelMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content),
            color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton(stringResource(R.string.play_all), onPlay, icon = Icons.Rounded.PlayArrow)
            Spacer(Modifier.width(8.dp))
            PillButton(stringResource(R.string.cd_shuffle), onShuffle, icon = Icons.Rounded.Shuffle, primary = false)
        }
    }
}

@Composable
private fun SelectionBar(count: Int, onClose: () -> Unit, onPlayNext: () -> Unit, onQueue: () -> Unit, onPlaylist: () -> Unit, onLike: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(Icons.Rounded.Close, stringResource(R.string.cd_clear_selection), onClose, container = androidx.compose.ui.graphics.Color.Transparent)
        Text(pluralStringResource(R.plurals.selected_count, count, count), style = MaterialTheme.typography.titleMedium, color = Nana.Text,
            modifier = Modifier.weight(1f).padding(start = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
        CircleIconButton(Icons.AutoMirrored.Rounded.PlaylistPlay, stringResource(R.string.play_next), onPlayNext, container = androidx.compose.ui.graphics.Color.Transparent)
        CircleIconButton(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.add_to_queue), onQueue, container = androidx.compose.ui.graphics.Color.Transparent)
        CircleIconButton(Icons.AutoMirrored.Rounded.PlaylistAdd, stringResource(R.string.cd_add_playlist), onPlaylist, container = androidx.compose.ui.graphics.Color.Transparent)
        CircleIconButton(Icons.Rounded.FavoriteBorder, stringResource(R.string.cd_like), onLike, container = androidx.compose.ui.graphics.Color.Transparent)
    }
}

fun sortLabel(s: TrackSort) = when (s) {
    TrackSort.TITLE -> R.string.sort_title; TrackSort.ARTIST -> R.string.sort_artist; TrackSort.ALBUM -> R.string.sort_album
    TrackSort.DATE_ADDED -> R.string.sort_date_added; TrackSort.DATE_MODIFIED -> R.string.sort_date_modified
    TrackSort.DURATION -> R.string.sort_duration_label; TrackSort.YEAR -> R.string.sort_year; TrackSort.TRACK_NUMBER -> R.string.sort_track_number
    TrackSort.MOST_PLAYED -> R.string.sort_most_played; TrackSort.RECENTLY_PLAYED -> R.string.sort_recently_played; TrackSort.FILE_NAME -> R.string.sort_file_name
    TrackSort.SAMPLE_RATE -> R.string.sort_sample_rate; TrackSort.BIT_DEPTH -> R.string.sort_bit_depth; TrackSort.BITRATE -> R.string.sort_bitrate; TrackSort.FILE_SIZE -> R.string.sort_file_size
}

private fun directionLabels(s: TrackSort): Pair<Int, Int> = when (s) {
    TrackSort.TITLE, TrackSort.ARTIST, TrackSort.ALBUM, TrackSort.FILE_NAME -> R.string.dir_az to R.string.dir_za
    TrackSort.DATE_ADDED, TrackSort.DATE_MODIFIED, TrackSort.YEAR, TrackSort.RECENTLY_PLAYED -> R.string.dir_oldest to R.string.dir_newest
    TrackSort.DURATION -> R.string.dir_shortest to R.string.dir_longest
    TrackSort.TRACK_NUMBER -> R.string.dir_first to R.string.dir_last
    TrackSort.MOST_PLAYED -> R.string.dir_fewest to R.string.dir_most
    TrackSort.SAMPLE_RATE, TrackSort.BIT_DEPTH, TrackSort.BITRATE, TrackSort.FILE_SIZE -> R.string.dir_lowest to R.string.dir_highest
}

/** Ascending means the first label of [directionLabels]. For recency sorts "newest first" is descending. */
@Composable
private fun SortSheet(sort: TrackSort, ascending: Boolean, onSort: (TrackSort, Boolean) -> Unit, onDismiss: () -> Unit) {
    NanaSheet(onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Text(stringResource(R.string.sort_by), style = MaterialTheme.typography.titleLarge, color = Nana.Text,
                modifier = Modifier.padding(start = 20.dp, bottom = 8.dp).semantics { heading() })
            val (a, d) = directionLabels(sort)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(true to a, false to d).forEach { (asc, label) ->
                    val on = asc == ascending
                    Box(
                        Modifier.weight(1f).heightIn(min = 44.dp).clip(CircleShape).background(if (on) Nana.Accent else Nana.Raised2)
                            .selectable(on, role = Role.RadioButton) { onSort(sort, asc) },
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = if (on) Nana.OnAccent else Nana.Text) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState()).selectableGroup()) {
                TrackSort.entries.forEach { s ->
                    val on = s == sort
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(on, role = Role.RadioButton) { onSort(s, if (s == sort) ascending else s.defaultAscending) }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(sortLabel(s)), style = MaterialTheme.typography.bodyLarge, color = if (on) Nana.Accent else Nana.Text, modifier = Modifier.weight(1f))
                        if (on) Icon(Icons.Rounded.Check, null, tint = Nana.Accent)
                    }
                }
            }
        }
    }
}

/**
 * Draggable fast scroller. The thumb follows the list in the layout/draw phases only (no recomposition while
 * scrolling). Alphabetical sorts show the current letter in a bubble while dragging; other sorts show a plain thumb.
 * Hidden from TalkBack, which scrolls the list itself.
 */
@Composable
fun FastScroller(state: LazyListState, total: Int, sections: List<SortSection>, letters: Boolean, modifier: Modifier = Modifier, preview: Float? = null) {
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(preview != null) }
    var dragFraction by remember { mutableFloatStateOf(preview ?: 0f) }
    val p = LocalPalette.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val thumbH = 44.dp
    fun fractionNow(): Float {
        if (dragging) return dragFraction
        val info = state.layoutInfo
        val visible = info.visibleItemsInfo.size.coerceAtLeast(1)
        val max = (total - visible).coerceAtLeast(1)
        return (state.firstVisibleItemIndex.toFloat() / max).coerceIn(0f, 1f)
    }
    fun jump(f: Float) {
        dragFraction = f.coerceIn(0f, 1f)
        val idx = (dragFraction * (total - 1)).toInt()
        scope.launch { state.scrollToItem(idx) }
    }
    val active = dragging || state.isScrollInProgress
    Box(modifier.fillMaxHeight().width(if (letters) 72.dp else 28.dp).clearAndSetSemantics {}) {
        Box(
            Modifier.align(Alignment.TopEnd).fillMaxHeight().width(28.dp)
                .pointerInput(total) { detectTapGestures { o -> jump(o.y / size.height) } }
                .pointerInput(total) {
                    detectVerticalDragGestures(
                        onDragStart = { o -> dragging = true; jump(o.y / size.height) },
                        onDragEnd = { dragging = false }, onDragCancel = { dragging = false },
                        onVerticalDrag = { change, _ -> change.consume(); jump(change.position.y / size.height) },
                    )
                }
                .drawBehind {
                    val h = thumbH.toPx()
                    val y = (size.height - h) * fractionNow()
                    val w = if (dragging) 6.dp.toPx() else 4.dp.toPx()
                    drawRoundRect(if (dragging) p.accent else p.text.copy(alpha = if (active) 0.55f else 0.22f),
                        Offset(size.width - w - 6.dp.toPx(), y), Size(w, h), CornerRadius(w / 2))
                },
        )
        if (letters) AnimatedVisibility(dragging, Modifier.align(Alignment.TopStart), enter = fadeIn(), exit = fadeOut()) {
            val idx = (dragFraction * (total - 1)).toInt()
            val label = sections.lastOrNull { it.index <= idx }?.label ?: "#"
            Box(
                Modifier
                    .offsetFraction { (it - thumbH.roundToPx()) * dragFraction }
                    .size(48.dp).background(p.accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = MaterialTheme.typography.titleLarge, color = p.onAccent, maxLines = 1, overflow = TextOverflow.Clip) }
        }
    }
}

/** Places the content at a y offset computed from the parent's height, in the layout phase. */
private fun Modifier.offsetFraction(y: androidx.compose.ui.unit.Density.(Int) -> Float): Modifier = this.then(
    Modifier.layout { m, c ->
        val pl = m.measure(c.copy(minHeight = 0))
        val parentH = if (c.hasBoundedHeight) c.maxHeight else pl.height
        layout(pl.width, pl.height) { pl.placeRelative(0, y(parentH).toInt().coerceAtLeast(0)) }
    },
)
