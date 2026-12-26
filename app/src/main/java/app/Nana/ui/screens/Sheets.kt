package app.Nana.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.Nana.R
import app.Nana.data.*
import app.Nana.playback.PlayerUiState
import app.Nana.ui.components.*
import app.Nana.ui.theme.Nana

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.flow.StateFlow

class QueueActions(
    val onSkipTo: (Int) -> Unit = {},
    val onMove: (Int, Int) -> Unit = { _, _ -> },
    val onRemove: (Int) -> Unit = {},
    val onRepeat: () -> Unit = {},
    val onShuffle: () -> Unit = {},
)

/** Queue editor. Pure UI over the player's queue, so opening it never touches playback. */
@Composable
fun QueueContent(player: PlayerUiState, trackFor: (String) -> Track?, actions: QueueActions, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (player.currentIndex - 1).coerceAtLeast(0))
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.queue_title), style = MaterialTheme.typography.titleLarge, color = Nana.Text, modifier = Modifier.weight(1f).semantics { heading() })
            ModePill(
                icon = if (player.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                label = stringResource(when (player.repeatMode) { Player.REPEAT_MODE_ALL -> R.string.repeat_all; Player.REPEAT_MODE_ONE -> R.string.repeat_one; else -> R.string.repeat_off }),
                active = player.repeatMode != Player.REPEAT_MODE_OFF, onClick = actions.onRepeat,
            )
            Spacer(Modifier.width(6.dp))
            ModePill(Icons.Rounded.Shuffle, stringResource(R.string.cd_shuffle), player.shuffle, actions.onShuffle,
                stateDescription = stringResource(if (player.shuffle) R.string.toggle_on else R.string.toggle_off))
        }
        if (player.queue.isEmpty()) {
            StateMessage(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.queue_empty), "")
            return@Column
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
            itemsIndexed(player.queue, key = { i, e -> "$i-${e.mediaId}" }) { i, e ->
                val t = trackFor(e.mediaId)
                val current = i == player.currentIndex
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = { actions.onSkipTo(i) }).padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(t?.art, e.mediaId, Modifier.size(44.dp), RoundedCornerShape(10.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (current) { Icon(Icons.Rounded.GraphicEq, null, tint = Nana.Accent, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(6.dp)) }
                            Text(t?.title ?: e.title, style = MaterialTheme.typography.titleSmall, color = if (current) Nana.Accent else Nana.Text,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text((if (current) stringResource(R.string.now_playing_label) + " · " else "") + (t?.artist ?: e.artist),
                            style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { actions.onMove(i, i - 1) }, enabled = i > 0) {
                        Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.cd_move_up), tint = if (i > 0) Nana.Text.copy(alpha = 0.8f) else Nana.Muted.copy(alpha = 0.25f))
                    }
                    IconButton(onClick = { actions.onMove(i, i + 1) }, enabled = i < player.queue.lastIndex) {
                        Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.cd_move_down), tint = if (i < player.queue.lastIndex) Nana.Text.copy(alpha = 0.8f) else Nana.Muted.copy(alpha = 0.25f))
                    }
                    IconButton(onClick = { actions.onRemove(i) }) { Icon(Icons.Rounded.Close, stringResource(R.string.cd_remove_from_queue), tint = Nana.Muted) }
                }
            }
        }
    }
}

@Composable
private fun ModePill(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, onClick: () -> Unit, stateDescription: String? = null) {
    Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).semantics { if (stateDescription != null) this.stateDescription = stateDescription },
        contentAlignment = Alignment.Center) {
        Row(
            Modifier.background(if (active) Nana.Raised2 else Color.Transparent, CircleShape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = if (active) Nana.Accent else Nana.Muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = if (active) Nana.Text else Nana.Muted)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NanaSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Nana.Sheet,
        contentColor = Nana.Text,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = Nana.Muted.copy(alpha = 0.4f)) },
        content = content,
    )
}

data class TrackActionOptions(val canLyrics: Boolean, val canRemoveImport: Boolean, val playlistIndex: Int? = null)

class TrackSheetActions(
    val onPlayNext: () -> Unit = {},
    val onAddToQueue: () -> Unit = {},
    val onLike: () -> Unit = {},
    val onAddToPlaylist: () -> Unit = {},
    val onGoAlbum: () -> Unit = {},
    val onGoArtist: () -> Unit = {},
    val onAttachLyrics: () -> Unit = {},
    val onRemoveImport: () -> Unit = {},
    val onRemoveFromPlaylist: () -> Unit = {},
)

@Composable
fun TrackActionsContent(track: Track, liked: Boolean, options: TrackActionOptions, a: TrackSheetActions) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(track.art, track.id, Modifier.size(56.dp))
            Column(Modifier.padding(start = 14.dp)) {
                Text(track.title, style = MaterialTheme.typography.titleMedium, color = Nana.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (track.isDemo) { DemoTag(); Spacer(Modifier.width(6.dp)) }
                    Text(track.artist, style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        HorizontalDivider(color = Nana.Hairline, modifier = Modifier.padding(vertical = 6.dp))
        ActionRow(Icons.Rounded.QueuePlayNext, stringResource(R.string.action_play_next), a.onPlayNext)
        ActionRow(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.action_add_queue), a.onAddToQueue)
        ActionRow(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, stringResource(if (liked) R.string.action_unlike else R.string.action_like), a.onLike,
            tint = if (liked) Nana.Accent else Nana.Muted)
        ActionRow(Icons.AutoMirrored.Rounded.PlaylistAdd, stringResource(R.string.action_add_playlist), a.onAddToPlaylist)
        if (options.playlistIndex != null) ActionRow(Icons.Rounded.RemoveCircleOutline, stringResource(R.string.action_remove_from_playlist), a.onRemoveFromPlaylist)
        ActionRow(Icons.Rounded.Album, stringResource(R.string.action_go_album), a.onGoAlbum)
        ActionRow(Icons.Rounded.Person, stringResource(R.string.action_go_artist), a.onGoArtist)
        if (options.canLyrics) ActionRow(Icons.AutoMirrored.Rounded.Notes, stringResource(R.string.action_attach_lyrics), a.onAttachLyrics)
        if (options.canRemoveImport) ActionRow(Icons.Rounded.DeleteOutline, stringResource(R.string.action_remove_import), a.onRemoveImport)
    }
}

@Composable
private fun ActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, tint: Color = Nana.Muted) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = Nana.Text, modifier = Modifier.padding(start = 16.dp))
    }
}

@Composable
fun LyricsContent(track: Track, lyrics: Lyrics, position: StateFlow<Long>, offsetMs: Int = 0, scale: Float = 1f,
    /** Inside the player the title is already on screen, so only the words are shown. */
    inPlayer: Boolean = false) {
    val pos by position.collectAsStateWithLifecycle()
    // A positive offset shows each line later.
    val idx = if (lyrics.synced) LrcParser.currentIndex(lyrics.lines, pos - offsetMs) else -1
    val lineStyle = MaterialTheme.typography.titleMedium.let { it.copy(fontSize = it.fontSize * scale, lineHeight = it.lineHeight * scale) }
    Column(if (inPlayer) Modifier.fillMaxSize().padding(horizontal = 22.dp) else Modifier.fillMaxWidth().fillMaxHeight(0.8f).padding(horizontal = 24.dp)) {
        if (inPlayer) { if (!lyrics.synced) Text(stringResource(R.string.lyrics_unsynced), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, modifier = Modifier.padding(top = 16.dp)) }
        else { Text(stringResource(R.string.lyrics_title), style = MaterialTheme.typography.titleLarge, color = Nana.Text, modifier = Modifier.semantics { heading() })
        Text(track.title + " · " + track.artist + if (!lyrics.synced) " · " + stringResource(R.string.lyrics_unsynced) else "",
            style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 2)
        Spacer(Modifier.height(16.dp)) }
        val state = rememberLazyListState()
        LaunchedEffect(idx) { if (idx > 1) state.animateScrollToItem(idx - 1) }
        LazyColumn(state = state, modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = if (inPlayer) 18.dp else 0.dp)) {
            itemsIndexed(lyrics.lines) { i, line ->
                Text(line.text.ifBlank { "♪" }, style = lineStyle,
                    fontWeight = if (i == idx) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (!lyrics.synced) Nana.Text.copy(alpha = 0.85f) else if (i == idx) Nana.Text else Nana.Muted.copy(alpha = 0.6f),
                    modifier = Modifier.padding(vertical = 7.dp))
            }
            item { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
        }
    }
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Nana.Raised,
        title = { Text(title, color = Nana.Text) },
        text = {
            val label = stringResource(R.string.playlist_name)
            BasicTextField(text, { text = it.take(60) }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Nana.Text), cursorBrush = SolidColor(Nana.Accent),
                modifier = Modifier.fillMaxWidth().background(Nana.Raised2, RoundedCornerShape(12.dp)).padding(14.dp).semantics { contentDescription = label })
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank(), colors = ButtonDefaults.textButtonColors(contentColor = Nana.Accent)) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = Nana.Muted)) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Nana.Raised,
        title = { Text(title, color = Nana.Text) }, text = { Text(body, color = Nana.Muted) },
        confirmButton = { TextButton(onClick = onConfirm, colors = ButtonDefaults.textButtonColors(contentColor = Nana.Accent)) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = Nana.Muted)) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun PlaylistPicker(playlists: List<Playlist>, onPick: (Playlist) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Nana.Raised,
        title = { Text(stringResource(R.string.add_to_playlist), color = Nana.Text) },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item { NewPlaylistRow(onNew) }
                items(playlists, key = { it.id }) { p ->
                    MediaRow(p.name, pluralStringResource(R.plurals.songs, p.tracks.size, p.tracks.size), p.art, "pl" + p.id, onClick = { onPick(p) })
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = Nana.Muted)) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Sleep timer: minutes or end of the current song; shows what's set and lets the user turn it off. */
@Composable
fun SleepTimerContent(state: app.Nana.playback.SleepState?, remainingMs: () -> Long?, onStart: (Int) -> Unit, onEndOfTrack: () -> Unit, onCancel: () -> Unit) {
    var left by remember(state) { mutableStateOf(remainingMs()) }
    LaunchedEffect(state) { while (state?.endsAtElapsed != null) { left = remainingMs(); kotlinx.coroutines.delay(1000) } }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
        Text(stringResource(R.string.sleep_title), style = MaterialTheme.typography.titleLarge, color = Nana.Text, modifier = Modifier.semantics { heading() })
        if (state != null) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (state.endOfTrack) stringResource(R.string.sleep_end_of_track_on) else stringResource(R.string.sleep_active, formatTime(left ?: 0)),
                    style = MaterialTheme.typography.titleMedium.merge(app.Nana.ui.theme.Tabular), color = Nana.Accent,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                )
                PillButton(stringResource(R.string.sleep_cancel), onCancel, primary = false)
            }
        }
        Spacer(Modifier.height(14.dp))
        val choices = app.Nana.playback.SleepTimer.Choices
        choices.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { m ->
                    Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape).background(Nana.Raised2).clickable(role = Role.Button) { onStart(m) },
                        contentAlignment = Alignment.Center) { Text(stringResource(R.string.sleep_minutes, m), style = MaterialTheme.typography.labelLarge, color = Nana.Text) }
                }
            }
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(CircleShape).background(Nana.Raised2).clickable(role = Role.Button, onClick = onEndOfTrack),
            contentAlignment = Alignment.Center) { Text(stringResource(R.string.sleep_end_of_track), style = MaterialTheme.typography.labelLarge, color = Nana.Text) }
    }
}
