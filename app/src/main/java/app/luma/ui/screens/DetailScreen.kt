package app.luma.ui.screens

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
import app.luma.R
import app.luma.data.*
import app.luma.playback.PlayerUiState
import app.luma.ui.components.*
import app.luma.ui.theme.Nana
import app.luma.ui.theme.themedBackground


enum class DetailKind { ALBUM, ARTIST, PLAYLIST, COLLECTION }

class DetailActions(
    val onBack: () -> Unit = {},
    val onPlay: (shuffle: Boolean) -> Unit = {},
    val onPlayAt: (Int) -> Unit = {},
    val onTrackActions: (Track, Int) -> Unit = { _, _ -> },
    val onTogglePlay: () -> Unit = {},
    val onRename: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onToggleEdit: () -> Unit = {},
    val onMove: (Int, Int) -> Unit = { _, _ -> },
    val onRemoveAt: (Int) -> Unit = {},
)

@Composable
fun DetailScreen(
    kind: DetailKind,
    title: String,
    subtitle: String,
    art: Art?,
    tracks: List<Track>,
    player: PlayerUiState,
    actions: DetailActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    editing: Boolean = false,
) {
    val kindLabel = stringResource(
        when (kind) { DetailKind.ALBUM -> R.string.kind_album; DetailKind.ARTIST -> R.string.kind_artist; DetailKind.PLAYLIST -> R.string.kind_playlist; DetailKind.COLLECTION -> R.string.kind_collection }
    )
    LazyColumn(modifier.fillMaxSize().themedBackground(), contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
        item(key = "top") {
            CenteredTopBar(kindLabel, Modifier.statusBarsPadding(), onBack = actions.onBack) {
                if (kind == DetailKind.PLAYLIST) PlaylistMenu(editing, actions)
            }
        }
        item(key = "hero") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(8.dp))
                Artwork(art, title, Modifier.size(196.dp), if (kind == DetailKind.ARTIST) CircleShape else RoundedCornerShape(24.dp), iconSize = 48.dp)
                Spacer(Modifier.height(18.dp))
                Text(title, style = MaterialTheme.typography.headlineSmall, color = Nana.Text, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, textAlign = TextAlign.Center, maxLines = 2)
                if (tracks.firstOrNull()?.isDemo == true) { Spacer(Modifier.height(8.dp)); DemoTag() }
                Spacer(Modifier.height(18.dp))
                if (tracks.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton(stringResource(R.string.play), { actions.onPlay(false) }, icon = Icons.Rounded.PlayArrow)
                        PillButton(stringResource(R.string.shuffle), { actions.onPlay(true) }, icon = Icons.Rounded.Shuffle, primary = false)
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        if (tracks.isEmpty()) item {
            StateMessage(Icons.AutoMirrored.Rounded.PlaylistAdd, stringResource(R.string.playlist_empty_title), stringResource(R.string.playlist_empty_body))
        }
        itemsIndexed(tracks, key = { i, t -> "$i-${t.id}" }) { i, t ->
            if (editing) EditRow(t, i, tracks.size, actions)
            else TrackRow(t, player, onActions = { actions.onTrackActions(t, i) }, onPlay = { actions.onPlayAt(i) }, onToggle = actions.onTogglePlay,
                subtitle = if (kind == DetailKind.ALBUM) t.artist + " · " + formatTime(t.durationMs) else t.artist + " · " + t.album)
        }
    }
}

@Composable
private fun EditRow(t: Track, i: Int, size: Int, a: DetailActions) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(t.art, t.id, Modifier.size(44.dp))
        Text(t.title, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
        IconButton(onClick = { a.onMove(i, i - 1) }, enabled = i > 0) { Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.cd_move_up), tint = if (i > 0) Nana.Text else Nana.Muted.copy(alpha = 0.3f)) }
        IconButton(onClick = { a.onMove(i, i + 1) }, enabled = i < size - 1) { Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.cd_move_down), tint = if (i < size - 1) Nana.Text else Nana.Muted.copy(alpha = 0.3f)) }
        IconButton(onClick = { a.onRemoveAt(i) }) { Icon(Icons.Rounded.Close, stringResource(R.string.action_remove_from_playlist), tint = Nana.Muted) }
    }
}

@Composable
private fun PlaylistMenu(editing: Boolean, a: DetailActions) {
    var open by remember { mutableStateOf(false) }
    if (editing) {
        TextButton(onClick = a.onToggleEdit, colors = ButtonDefaults.textButtonColors(contentColor = Nana.Accent)) { Text(stringResource(R.string.done)) }
        return
    }
    Box {
        CircleIconButton(Icons.Rounded.MoreHoriz, stringResource(R.string.cd_more), { open = true })
        DropdownMenu(open, { open = false }, Modifier.background(Nana.Raised2)) {
            DropdownMenuItem(text = { Text(stringResource(R.string.edit), color = Nana.Text) }, leadingIcon = { Icon(Icons.Rounded.Edit, null, tint = Nana.Muted) },
                onClick = { open = false; a.onToggleEdit() })
            DropdownMenuItem(text = { Text(stringResource(R.string.rename), color = Nana.Text) }, leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null, tint = Nana.Muted) },
                onClick = { open = false; a.onRename() })
            DropdownMenuItem(text = { Text(stringResource(R.string.delete), color = Nana.Text) }, leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = Nana.Muted) },
                onClick = { open = false; a.onDelete() })
        }
    }
}
