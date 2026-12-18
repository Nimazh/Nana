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


class LibraryActions(
    val onBack: () -> Unit = {},
    val onSort: (SortOrder) -> Unit = {},
    val onPlayList: (List<Track>, Int) -> Unit = { _, _ -> },
    val onShuffle: (List<Track>) -> Unit = {},
    val onTrackActions: (Track) -> Unit = {},
    val onTogglePlay: () -> Unit = {},
    val onOpenAlbum: (Album) -> Unit = {},
    val onOpenArtist: (Artist) -> Unit = {},
    val onOpenPlaylist: (Playlist) -> Unit = {},
    val onCreatePlaylist: () -> Unit = {},
    val onGrant: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
)

object LibraryChip { const val ALL = 0; const val ALBUMS = 1; const val ARTISTS = 2; const val PLAYLISTS = 3; const val LIKED = 4; const val DEMO = 5 }

@Composable
fun MyMusicScreen(
    library: LibraryState,
    player: PlayerUiState,
    access: MusicAccess,
    chip: Int,
    onChip: (Int) -> Unit,
    sort: SortOrder,
    showBack: Boolean,
    actions: LibraryActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    app.luma.perf.TraceRecompose("MyMusic.body")
    val showDemoChip = library.hasUserLibrary && library.demoTracks.isNotEmpty()
    val chips = buildList {
        add(stringResource(R.string.chip_all)); add(stringResource(R.string.chip_albums)); add(stringResource(R.string.chip_artists))
        add(stringResource(R.string.chip_playlists)); add(stringResource(R.string.chip_liked))
        if (showDemoChip) add(stringResource(R.string.chip_demo))
    }
    val selected = chip.coerceIn(0, chips.lastIndex)
    val base = library.browseTracks
    val songs = remember(base, sort) { sortTracks(base, sort) }
    val albums = remember(base) { albumsOf(base) }
    val artists = remember(base) { artistsOf(base) }
    val noLibraryAtAll = !library.hasUserLibrary && library.demoTracks.isEmpty()

    Column(modifier.fillMaxSize().themedBackground()) {
        CenteredTopBar(
            stringResource(R.string.my_music),
            Modifier.statusBarsPadding(),
            onBack = if (showBack) actions.onBack else null,
        ) { SortMenu(sort, actions.onSort) }
        ChipRow(chips, selected, onChip)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 6.dp, bottom = contentPadding.calculateBottomPadding())) {
            if (noLibraryAtAll && selected != LibraryChip.PLAYLISTS) {
                item { LibraryAccessState(access, library, actions) }
                return@LazyColumn
            }
            if (library.browsingDemo && selected in listOf(LibraryChip.ALL, LibraryChip.ALBUMS, LibraryChip.ARTISTS)) {
                item(key = "demo-banner") {
                    InfoCard(
                        stringResource(R.string.demo_banner_title), stringResource(R.string.demo_banner_body), icon = Icons.Rounded.Info,
                        actions = if (access == MusicAccess.DENIED_PERMANENTLY)
                            listOf(stringResource(R.string.import_files) to actions.onImport, stringResource(R.string.open_settings) to actions.onOpenAppSettings)
                        else listOf(stringResource(R.string.allow) to actions.onGrant, stringResource(R.string.import_files) to actions.onImport),
                    )
                }
            }
            when (selected) {
                LibraryChip.ALL -> songList(songs, player, actions)
                LibraryChip.ALBUMS -> items(albums, key = { "a-" + it.key }) { album ->
                    AlbumRow(album, player, HomeActions(onOpenAlbum = actions.onOpenAlbum, onPlayList = actions.onPlayList, onTogglePlay = actions.onTogglePlay))
                }
                LibraryChip.ARTISTS -> items(artists, key = { "r-" + it.name }) { artist ->
                    val now = nowStateForAny(artist.tracks.map { it.id }.toSet(), player)
                    MediaRow(
                        title = artist.name,
                        subtitle = pluralStringResource(R.plurals.songs, artist.tracks.size, artist.tracks.size) + " · " +
                            pluralStringResource(R.plurals.albums, artist.albumCount, artist.albumCount),
                        art = artist.art, artSeed = artist.name, artShape = CircleShape, demo = artist.isDemo, nowState = now,
                        onClick = { actions.onOpenArtist(artist) },
                    ) {
                        RoundPlayButton(now == NowState.Playing, stringResource(R.string.cd_play_track, artist.name),
                            { if (now != NowState.None) actions.onTogglePlay() else actions.onPlayList(artist.tracks, 0) })
                    }
                }
                LibraryChip.PLAYLISTS -> {
                    item(key = "new") { NewPlaylistRow(actions.onCreatePlaylist) }
                    if (library.playlists.isEmpty()) item {
                        StateMessage(Icons.AutoMirrored.Rounded.PlaylistAdd, stringResource(R.string.playlists_empty_title), stringResource(R.string.playlist_empty_body))
                    }
                    items(library.playlists, key = { "p-" + it.id }) { PlaylistRow(it, player, actions.onOpenPlaylist, actions.onPlayList, actions.onTogglePlay) }
                }
                LibraryChip.LIKED -> if (library.likedTracks.isEmpty()) item {
                    StateMessage(Icons.Rounded.FavoriteBorder, stringResource(R.string.liked_empty_title), stringResource(R.string.liked_empty_body))
                } else songList(library.likedTracks, player, actions)
                LibraryChip.DEMO -> songList(sortTracks(library.demoTracks, sort), player, actions)
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.songList(songs: List<Track>, player: PlayerUiState, actions: LibraryActions) {
    item(key = "count") {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(pluralStringResource(R.plurals.songs, songs.size, songs.size), style = MaterialTheme.typography.labelMedium, color = Nana.Muted, modifier = Modifier.weight(1f))
            TextButton(onClick = { actions.onShuffle(songs) }, colors = ButtonDefaults.textButtonColors(contentColor = Nana.Text)) {
                Icon(Icons.Rounded.Shuffle, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.shuffle_all), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    itemsIndexed(songs, key = { _, t -> "s-" + t.id }) { i, t ->
        TrackRow(t, player, actions.onTrackActions, onPlay = { actions.onPlayList(songs, i) }, onToggle = actions.onTogglePlay)
    }
}

@Composable
private fun SortMenu(sort: SortOrder, onSort: (SortOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        CircleIconButton(Icons.Rounded.MoreHoriz, stringResource(R.string.cd_sort), { open = true })
        DropdownMenu(open, { open = false }, Modifier.background(Nana.Raised2)) {
            listOf(SortOrder.TITLE to R.string.sort_title, SortOrder.ARTIST to R.string.sort_artist,
                SortOrder.RECENT to R.string.sort_recent, SortOrder.DURATION to R.string.sort_duration).forEach { (o, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label), color = Nana.Text) },
                    onClick = { onSort(o); open = false },
                    leadingIcon = { if (o == sort) Icon(Icons.Rounded.Check, null, tint = Nana.Accent) else Spacer(Modifier.size(24.dp)) },
                    modifier = Modifier.semantics { selected = o == sort },
                )
            }
        }
    }
}

@Composable
fun LibraryAccessState(access: MusicAccess, library: LibraryState, a: LibraryActions) {
    when (access) {
        MusicAccess.DENIED_PERMANENTLY -> StateMessage(Icons.Rounded.Lock, stringResource(R.string.state_denied_title), stringResource(R.string.state_denied_body),
            primary = stringResource(R.string.open_settings) to a.onOpenAppSettings, secondary = stringResource(R.string.import_files) to a.onImport)
        MusicAccess.GRANTED -> StateMessage(Icons.Rounded.FolderOpen, stringResource(R.string.state_empty_title), stringResource(R.string.state_empty_body),
            primary = stringResource(R.string.import_files) to a.onImport)
        else -> StateMessage(Icons.Rounded.LibraryMusic, stringResource(R.string.state_add_title), stringResource(R.string.state_add_body),
            primary = stringResource(R.string.allow) to a.onGrant, secondary = stringResource(R.string.import_files) to a.onImport)
    }
}
