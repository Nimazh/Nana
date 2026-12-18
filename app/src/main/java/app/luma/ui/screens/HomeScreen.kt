package app.luma.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.luma.R
import app.luma.data.*
import app.luma.playback.PlayerUiState
import app.luma.ui.components.*
import app.luma.ui.theme.Nana
import java.util.Calendar

class HomeActions(
    val onSearch: () -> Unit = {},
    val onLiked: () -> Unit = {},
    val onProfile: () -> Unit = {},
    val onGrant: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onOpenFeature: (FeatureKind) -> Unit = {},
    val onPlayTracks: (List<Track>, Boolean) -> Unit = { _, _ -> },
    val onOpenAlbum: (Album) -> Unit = {},
    val onOpenPlaylist: (Playlist) -> Unit = {},
    val onSeeAllAlbums: () -> Unit = {},
    val onCreatePlaylist: () -> Unit = {},
    val onPlayList: (List<Track>, Int) -> Unit = { _, _ -> },
    val onTrackActions: (Track) -> Unit = {},
    val onTogglePlay: () -> Unit = {},
)

@Composable
fun greeting(name: String, hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): String {
    val base = stringResource(
        when (hour) {
            in 5..11 -> R.string.greeting_morning
            in 12..17 -> R.string.greeting_afternoon
            in 18..22 -> R.string.greeting_evening
            else -> R.string.greeting_night
        }
    )
    return if (name.isBlank()) base else stringResource(R.string.greeting_named, base, name.trim())
}

/** A soft, localized violet light at the top-left. Static, never animated. */
fun Modifier.warmGlow(): Modifier = drawBehind {
    drawRect(
        Brush.radialGradient(
            listOf(Color(0x4DAD92FF), Color(0x1F86BDFF), Color.Transparent),
            center = Offset(size.width * 0.12f, 0f),
            radius = size.width * 0.95f,
        )
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    library: LibraryState,
    player: PlayerUiState,
    userName: String,
    access: MusicAccess,
    chip: Int,
    onChip: (Int) -> Unit,
    actions: HomeActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    now: Long = System.currentTimeMillis(),
) {
    val features = remember(library, now / 3_600_000) { library.features(now) }
    val albums = remember(library) { albumsOf(library.browseTracks) }
    val chips = listOf(
        stringResource(R.string.chip_all), stringResource(R.string.chip_albums),
        stringResource(R.string.chip_playlists), stringResource(R.string.chip_liked),
    )
    Box(modifier.fillMaxSize().background(Nana.Bg)) {
        Box(Modifier.fillMaxWidth().height(420.dp).warmGlow())
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
        ) {
            item(key = "header") {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 14.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Monogram(userName, actions.onProfile)
                    Spacer(Modifier.weight(1f))
                    CircleIconButton(Icons.Rounded.Search, stringResource(R.string.cd_search), actions.onSearch)
                    CircleIconButton(Icons.Rounded.FavoriteBorder, stringResource(R.string.cd_favorites), actions.onLiked)
                }
            }
            item(key = "greeting") {
                Text(
                    greeting(userName, hour),
                    style = MaterialTheme.typography.headlineMedium,
                    color = Nana.Text,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 10.dp).semantics { heading() },
                )
            }
            item(key = "chips") { ChipRow(chips, chip, onChip) }

            if (chip == 0 && features.isNotEmpty()) {
                item(key = "features-title") {
                    SectionHeader(stringResource(if (library.browsingDemo) R.string.section_from_demo else R.string.section_from_library))
                }
                item(key = "features") {
                    val pager = rememberPagerState { features.size }
                    HorizontalPager(
                        state = pager,
                        contentPadding = PaddingValues(start = 20.dp, end = if (features.size > 1) 52.dp else 20.dp),
                        pageSpacing = 12.dp,
                        modifier = Modifier.padding(top = 4.dp),
                    ) { page -> FeatureCard(features[page], actions) }
                }
            }

            if (!library.hasUserLibrary && chip == 0) {
                item(key = "access") { Spacer(Modifier.height(10.dp)); AccessPrompt(library, access, actions) }
            }

            when (chip) {
                0 -> {
                    if (albums.isNotEmpty()) {
                        item(key = "albums-title") {
                            SectionHeader(stringResource(R.string.section_albums), action = stringResource(R.string.see_all), onAction = actions.onSeeAllAlbums)
                        }
                        items(albums.take(5), key = { "a-" + it.key }) { AlbumRow(it, player, actions) }
                    }
                    if (library.playlists.isNotEmpty()) {
                        item(key = "pl-title") { SectionHeader(stringResource(R.string.section_playlists)) }
                        items(library.playlists.take(5), key = { "p-" + it.id }) { PlaylistRow(it, player, actions.onOpenPlaylist, actions.onPlayList, actions.onTogglePlay) }
                    }
                }
                1 -> {
                    item { Spacer(Modifier.height(8.dp)) }
                    items(albums, key = { "a-" + it.key }) { AlbumRow(it, player, actions) }
                }
                2 -> {
                    item { Spacer(Modifier.height(8.dp)) }
                    item(key = "new-pl") { NewPlaylistRow(actions.onCreatePlaylist) }
                    items(library.playlists, key = { "p-" + it.id }) { PlaylistRow(it, player, actions.onOpenPlaylist, actions.onPlayList, actions.onTogglePlay) }
                }
                3 -> {
                    if (library.likedTracks.isEmpty()) {
                        item { StateMessage(Icons.Rounded.FavoriteBorder, stringResource(R.string.liked_empty_title), stringResource(R.string.liked_empty_body)) }
                    } else {
                        item { Spacer(Modifier.height(8.dp)) }
                        val liked = library.likedTracks
                        items(liked.size, key = { "l-" + liked[it].id }) { i ->
                            TrackRow(liked[i], player, onActions = actions.onTrackActions,
                                onPlay = { actions.onPlayList(liked, i) }, onToggle = actions.onTogglePlay)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Monogram(name: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.cd_profile), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(44.dp).background(Brush.linearGradient(listOf(Nana.Blue, Nana.Violet)), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val initial = name.trim().firstOrNull()?.uppercase()
            if (initial != null) Text(initial, style = MaterialTheme.typography.titleMedium, color = Nana.Ink)
            else Icon(Icons.Rounded.Person, stringResource(R.string.cd_profile), tint = Nana.Ink, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun AccessPrompt(library: LibraryState, access: MusicAccess, a: HomeActions) {
    when {
        access == MusicAccess.DENIED_PERMANENTLY -> InfoCard(
            stringResource(R.string.state_denied_title), stringResource(R.string.state_denied_body), icon = Icons.Rounded.Lock,
            actions = listOf(stringResource(R.string.open_settings) to a.onOpenAppSettings, stringResource(R.string.import_files) to a.onImport),
        )
        access == MusicAccess.GRANTED -> InfoCard(
            stringResource(R.string.state_empty_title), stringResource(R.string.state_empty_body), icon = Icons.Rounded.FolderOpen,
            actions = listOf(stringResource(R.string.import_files) to a.onImport),
        )
        else -> InfoCard(
            stringResource(R.string.state_add_title), stringResource(R.string.state_add_body), icon = Icons.Rounded.LibraryMusic,
            actions = listOf(stringResource(R.string.allow) to a.onGrant, stringResource(R.string.import_files) to a.onImport),
        )
    }
}

@Composable
fun featureTitle(kind: FeatureKind) = stringResource(
    when (kind) { FeatureKind.RECENT -> R.string.feature_recent; FeatureKind.REPEAT -> R.string.feature_repeat; FeatureKind.REDISCOVER -> R.string.feature_rediscover }
)

@Composable
private fun FeatureCard(f: Feature, a: HomeActions) {
    // Localized periwinkle-to-violet wash on the card itself; the page behind stays midnight.
    val (from, to) = when (f.kind) {
        FeatureKind.RECENT -> Nana.Periwinkle to Nana.Violet
        FeatureKind.REPEAT -> Color(0xFF9CCBFF) to Color(0xFF9DA8FF)
        FeatureKind.REDISCOVER -> Color(0xFFC8BCFF) to Color(0xFF9A84F0)
    }
    val wash = Brush.linearGradient(listOf(from, to))
    val title = featureTitle(f.kind)
    val body = stringResource(
        when (f.kind) {
            FeatureKind.RECENT -> if (f.demo) R.string.feature_recent_demo_body else R.string.feature_recent_body
            FeatureKind.REPEAT -> R.string.feature_repeat_body
            FeatureKind.REDISCOVER -> R.string.feature_rediscover_body
        }
    )
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(wash)
            .clickable(onClickLabel = title, onClick = { a.onOpenFeature(f.kind) }),
    ) {
        if (f.art != null) {
            Box(Modifier.matchParentSize()) {
                Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.46f)) {
                    Artwork(f.art, f.kind.name, Modifier.fillMaxSize(), RectangleShape)
                    // Violet treatment where the artwork meets the wash; the art itself stays sharp.
                    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to to, 0.34f to to.copy(alpha = 0f))))
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Nana.Violet.copy(alpha = 0.28f))))
                }
            }
        }
        Column(
            Modifier.fillMaxWidth(0.6f).heightIn(min = 180.dp).padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                if (f.demo) { DemoTag(dark = true); Spacer(Modifier.height(8.dp)) }
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Nana.Ink, maxLines = 2)
                Spacer(Modifier.height(4.dp))
                Text(body, style = MaterialTheme.typography.bodySmall, color = Nana.Ink.copy(alpha = 0.72f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircleIconButton(Icons.Rounded.PlayArrow, stringResource(R.string.cd_play_collection, title),
                    { a.onPlayTracks(f.tracks, false) }, size = 46.dp, container = Nana.Ink, tint = Nana.Blue, iconSize = 24.dp)
                CircleIconButton(Icons.Rounded.Shuffle, stringResource(R.string.cd_shuffle_collection, title),
                    { a.onPlayTracks(f.tracks, true) }, size = 40.dp, container = Color.Transparent, tint = Nana.Ink)
                Text(pluralStringResource(R.plurals.songs, f.tracks.size, f.tracks.size),
                    style = MaterialTheme.typography.labelMedium, color = Nana.Ink.copy(alpha = 0.7f), maxLines = 2,
                    modifier = Modifier.weight(1f, fill = false))
            }
        }
    }
}

@Composable
fun AlbumRow(album: Album, player: PlayerUiState, a: HomeActions) {
    val now = nowStateForAny(album.tracks.map { it.id }.toSet(), player)
    MediaRow(
        title = album.title,
        subtitle = stringResource(R.string.by_artist, album.artist) + " · " + pluralStringResource(R.plurals.songs, album.tracks.size, album.tracks.size),
        art = album.art, artSeed = album.key, demo = album.isDemo, nowState = now,
        onClick = { a.onOpenAlbum(album) },
    ) {
        RoundPlayButton(now == NowState.Playing, stringResource(if (now == NowState.Playing) R.string.cd_pause_track else R.string.cd_play_track, album.title),
            { if (now != NowState.None) a.onTogglePlay() else a.onPlayList(album.tracks, 0) })
    }
}

@Composable
fun PlaylistRow(p: Playlist, player: PlayerUiState, onOpen: (Playlist) -> Unit, onPlay: (List<Track>, Int) -> Unit, onToggle: () -> Unit) {
    val now = nowStateForAny(p.tracks.map { it.id }.toSet(), player)
    MediaRow(
        title = p.name, subtitle = pluralStringResource(R.plurals.songs, p.tracks.size, p.tracks.size),
        art = p.art, artSeed = "pl" + p.id, nowState = now, onClick = { onOpen(p) },
    ) {
        if (p.tracks.isNotEmpty()) RoundPlayButton(now == NowState.Playing, stringResource(R.string.cd_play_track, p.name),
            { if (now != NowState.None) onToggle() else onPlay(p.tracks, 0) })
    }
}

@Composable
fun NewPlaylistRow(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 6.dp).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(50.dp).background(Nana.Raised, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Add, null, tint = Nana.Blue)
        }
        Text(stringResource(R.string.new_playlist), style = MaterialTheme.typography.titleSmall, color = Nana.Text, modifier = Modifier.padding(start = 14.dp))
    }
}

/** Song row: tapping the row opens its actions; the round button plays or pauses. */
@Composable
fun TrackRow(
    track: Track,
    player: PlayerUiState,
    onActions: (Track) -> Unit,
    onPlay: () -> Unit,
    onToggle: () -> Unit,
    subtitle: String = track.artist + " · " + track.album,
) {
    val now = nowStateFor(track.id, player)
    MediaRow(
        title = track.title, subtitle = subtitle, art = track.art, artSeed = track.id, demo = track.isDemo, nowState = now,
        onClick = { onActions(track) }, onLongClick = { onActions(track) }, onClickLabel = stringResource(R.string.cd_more),
    ) {
        RoundPlayButton(
            now == NowState.Playing,
            stringResource(if (now == NowState.Playing) R.string.cd_pause_track else R.string.cd_play_track, track.title),
            { if (now != NowState.None) onToggle() else onPlay() },
        )
    }
}
