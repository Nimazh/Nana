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

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction

@Composable
fun SearchScreen(
    library: LibraryState,
    player: PlayerUiState,
    query: String,
    onQuery: (String) -> Unit,
    autoFocus: Boolean,
    actions: LibraryActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val results = remember(query, library) { search(library.allTracks, query, library.separators) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(autoFocus) { if (autoFocus) runCatching { focus.requestFocus() } }
    Column(modifier.fillMaxSize().themedBackground()) {
        CenteredTopBar(stringResource(R.string.search_title), Modifier.statusBarsPadding())
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().heightIn(min = 52.dp)
                .background(Nana.Raised, CircleShape).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = Nana.Muted, modifier = Modifier.size(20.dp))
            Box(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                if (query.isEmpty()) Text(stringResource(R.string.search_hint), style = MaterialTheme.typography.bodyLarge, color = Nana.Muted)
                val hint = stringResource(R.string.search_hint)
                BasicTextField(
                    value = query, onValueChange = onQuery, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = Nana.Text),
                    cursorBrush = SolidColor(Nana.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint },
                )
            }
            if (query.isNotEmpty()) CircleIconButton(Icons.Rounded.Close, stringResource(R.string.cd_clear), { onQuery("") }, size = 36.dp, container = Color.Transparent, tint = Nana.Muted)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
            if (query.isBlank()) {
                item { Text(stringResource(R.string.search_empty_hint), style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, modifier = Modifier.padding(20.dp)) }
                val artists = artistsOf(library.browseTracks, library.separators).take(8)
                if (artists.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.section_artists)) }
                    items(artists, key = { "ar-" + it.name }) { ar ->
                        MediaRow(ar.name, pluralStringResource(R.plurals.songs, ar.tracks.size, ar.tracks.size), ar.art, ar.name,
                            onClick = { actions.onOpenArtist(ar) }, artShape = CircleShape, demo = ar.isDemo)
                    }
                }
            } else if (results.isEmpty) {
                item { StateMessage(Icons.Rounded.SearchOff, stringResource(R.string.search_no_results_title, query.trim()), stringResource(R.string.search_no_results_body)) }
            } else {
                if (results.tracks.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.section_songs)) }
                    itemsIndexed(results.tracks, key = { _, t -> "t-" + t.id }) { i, t ->
                        TrackRow(t, player, actions.onTrackActions, onPlay = { actions.onPlayList(results.tracks, i) }, onToggle = actions.onTogglePlay)
                    }
                }
                if (results.albums.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.section_albums)) }
                    items(results.albums, key = { "al-" + it.key }) { al ->
                        AlbumRow(al, player, HomeActions(onOpenAlbum = actions.onOpenAlbum, onPlayList = actions.onPlayList, onTogglePlay = actions.onTogglePlay))
                    }
                }
                if (results.artists.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.section_artists)) }
                    items(results.artists, key = { "ar-" + it.name }) { ar ->
                        MediaRow(ar.name, pluralStringResource(R.plurals.songs, ar.tracks.size, ar.tracks.size), ar.art, ar.name,
                            onClick = { actions.onOpenArtist(ar) }, artShape = CircleShape, demo = ar.isDemo)
                    }
                }
            }
        }
    }
}
