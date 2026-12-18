package app.luma.ui

import android.graphics.drawable.BitmapDrawable
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import app.luma.BuildConfig
import app.luma.R
import app.luma.data.*
import app.luma.ui.components.*
import app.luma.ui.screens.*
import app.luma.ui.theme.Nana
import coil.imageLoader
import coil.request.ImageRequest
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ActivityActions(
    val requestAccess: () -> Unit,
    val importFiles: () -> Unit,
    val pickLyrics: () -> Unit,
    val openAppSettings: () -> Unit,
)

@Composable
fun systemAnimationsOff(): Boolean {
    val ctx = LocalContext.current
    return remember { runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
}

/** Cover tints keyed by cover, so reopening Now Playing or animating never recomputes a palette. */
object AccentCache {
    private val cache = android.util.LruCache<String, Int>(96)
    fun key(art: Art): String = when (art) { is Art.Res -> "res:" + art.id; is Art.Audio -> art.uri }
    fun get(art: Art): Color? = cache.get(key(art))?.let { Color(it) }
    fun put(art: Art, c: Color) { cache.put(key(art), c.toArgb()) }
}

/** Dominant colour of the cover for the Now Playing wash. Demo tracks carry a precomputed accent. */
@Composable
fun rememberAccent(track: Track?): Color {
    val ctx = LocalContext.current
    val fallback = Color(0xFF3B3F6E)
    val preset = track?.accent?.let { Color(it) }
    val art = track?.art
    var color by remember(track?.id) { mutableStateOf(preset ?: art?.let { AccentCache.get(it) } ?: fallback) }
    LaunchedEffect(track?.id) {
        if (track == null || preset != null || art == null || AccentCache.get(art) != null) return@LaunchedEffect
        // Small decode on Coil's background dispatchers, palette on Default: nothing heavy on the main thread.
        val result = ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(artModel(art)).size(96).allowHardware(false).build())
        val bmp = (result.drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        val c = withContext(Dispatchers.Default) { Color(Palette.from(bmp).generate().getDominantColor(fallback.toArgb())) }
        app.luma.perf.PerfTrace.hit("accent.compute")
        AccentCache.put(art, c)
        color = c
    }
    return color
}

/** Loads lyrics for the current track; null while loading or when the track has none. */
@Composable
fun rememberLyrics(track: Track?, load: suspend (Track) -> Lyrics?): Lyrics? {
    var lyrics by remember(track?.id, track?.lyricsUri) { mutableStateOf<Lyrics?>(null) }
    LaunchedEffect(track?.id, track?.lyricsUri) { lyrics = track?.let { load(it) } }
    return lyrics
}

/** What Now Playing says it is playing from, derived from the queue so it also survives a restore. */
fun playingFrom(queueIds: List<String>, lib: LibraryState, all: String, liked: String, queue: String): String {
    if (queueIds.isEmpty()) return queue
    val set = queueIds.toSet()
    lib.playlists.firstOrNull { p -> p.tracks.map { it.id } == queueIds || (p.tracks.size == queueIds.size && p.tracks.map { it.id }.toSet() == set) }?.let { return it.name }
    if (lib.likedIds.isNotEmpty() && lib.likedIds.toSet() == set) return liked
    val tracks = queueIds.mapNotNull { lib.byId[it] }
    if (tracks.size == queueIds.size && tracks.isNotEmpty()) {
        if (tracks.size == lib.allTracks.size && lib.allTracks.map { it.id }.toSet() == set) return all
        val albums = tracks.map { it.albumKey }.distinct()
        if (albums.size == 1 && tracks.first().album.isNotBlank()) return tracks.first().album
        val artists = tracks.map { it.artist }.distinct()
        if (artists.size == 1 && artists.first().isNotBlank()) return artists.first()
    }
    return queue
}

private const val COVER_KEY = "now-playing-cover"

@OptIn(ExperimentalSharedTransitionApi::class)
private val CoverBounds = BoundsTransform { _, _ -> tween(280, easing = FastOutSlowInEasing) }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LumaRoot(vm: LumaViewModel, actions: ActivityActions) {
    val prefs = vm.prefs.collectAsStateWithLifecycle().value
    if (prefs == null) { Box(Modifier.fillMaxSize().background(Nana.Bg)); return }
    if (!prefs.onboardingDone) {
        OnboardingScreen(onAllow = actions.requestAccess, onImport = actions.importFiles, onDemo = { vm.finishOnboarding() })
        return
    }
    val lib by vm.library.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    val access by vm.access.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val reduceMotion = prefs.reduceMotion || systemAnimationsOff()
    val hazeState = remember { HazeState() }
    val dockState = rememberDockState()
    val route = vm.stack.lastOrNull()
    // A new section or screen starts with the full bar.
    LaunchedEffect(route) { dockState.expand() }
    val current = vm.currentTrack(lib, player)
    val hasTrack = current != null && player.queue.isNotEmpty()

    LaunchedEffect(hasTrack) { if (!hasTrack) vm.nowPlayingOpen = false }
    BackHandler(enabled = !vm.nowPlayingOpen && (vm.stack.size > 1 || vm.stack.lastOrNull() != Route.Home)) { vm.back() }
    BackHandler(enabled = vm.nowPlayingOpen) { vm.nowPlayingOpen = false }

    CompositionLocalProvider(LocalGlass provides GlassConfig(hazeState, prefs.glassBlur)) {
        SharedTransitionLayout(Modifier.fillMaxSize().background(Nana.Bg)) {
            AppChrome(
                tab = vm.activeTab,
                onTab = vm::selectTab,
                miniTrack = if (hasTrack) current else null,
                isPlaying = player.isPlaying,
                onOpenNowPlaying = { vm.nowPlayingOpen = true },
                onToggle = vm::togglePlay,
                notice = notice,
                onDismissNotice = vm::dismissNotice,
                contentModifier = Modifier.haze(hazeState, GlassStyle),
                onSearch = vm::openSearch,
                dockState = dockState,
                reduceMotion = reduceMotion,
                miniPlayer = { m ->
                    AnimatedVisibility(
                        visible = !vm.nowPlayingOpen,
                        enter = fadeIn(tween(if (reduceMotion) 100 else 180, delayMillis = if (reduceMotion) 0 else 90)),
                        exit = fadeOut(tween(if (reduceMotion) 100 else 120)),
                    ) {
                        val cover = if (reduceMotion) Modifier else Modifier.sharedElement(
                            rememberSharedContentState(COVER_KEY), this@AnimatedVisibility, boundsTransform = CoverBounds,
                        )
                        if (current != null) MiniPlayer(current, player.isPlaying, { vm.nowPlayingOpen = true }, vm::togglePlay, m, cover)
                    }
                },
            ) { padding -> Screens(vm, lib, player, access, prefs, reduceMotion, actions, padding) }

            // Signature transition: the cover travels from the mini-player circle to the large circle (280 ms),
            // the midnight surface fades in, then the bar, metadata and controls rise in. Driven by one
            // AnimatedVisibility, so rapid taps or Back simply reverse it mid-flight; the player is never touched.
            AnimatedVisibility(
                visible = vm.nowPlayingOpen && current != null,
                enter = if (reduceMotion) fadeIn(tween(120)) else fadeIn(tween(200)),
                exit = if (reduceMotion) fadeOut(tween(100)) else fadeOut(tween(220, delayMillis = 40)),
            ) {
                val t = current ?: return@AnimatedVisibility
                val lyrics = rememberLyrics(t, vm::loadLyrics)
                val cover = if (reduceMotion) Modifier else Modifier.sharedElement(
                    rememberSharedContentState(COVER_KEY), this@AnimatedVisibility, boundsTransform = CoverBounds,
                )
                val controls = if (reduceMotion) Modifier else Modifier.animateEnterExit(
                    enter = fadeIn(tween(160, delayMillis = 150)) + slideInVertically(tween(200, delayMillis = 130)) { it / 8 },
                    exit = fadeOut(tween(90)),
                )
                // The label lands first (280 ms shared bounds), then the white disc fades in around it.
                val disc = if (reduceMotion) Modifier else Modifier.animateEnterExit(
                    enter = fadeIn(tween(200, delayMillis = 120)) + scaleIn(tween(260, delayMillis = 100), initialScale = 0.92f),
                    exit = fadeOut(tween(110)) + scaleOut(tween(160), targetScale = 0.94f),
                )
                val all = stringResource(R.string.np_source_all)
                val likedName = stringResource(R.string.np_source_liked)
                val queueName = stringResource(R.string.np_source_queue)
                val source = remember(player.queue, lib) { playingFrom(player.queue.map { it.mediaId }, lib, all, likedName, queueName) }
                NowPlayingScreen(
                    track = t, player = player, position = vm.position, liked = t.id in lib.likedSet, lyrics = lyrics,
                    accent = Color.Unspecified,
                    actions = NowPlayingActions(
                        onBack = { vm.nowPlayingOpen = false }, onLike = { vm.toggleLike(t) }, onToggle = vm::togglePlay,
                        onPrevious = vm::previous, onNext = vm::next, onSeek = vm::seek, onShuffle = vm::toggleShuffle,
                        onQueue = { vm.queueOpen = true }, onLyrics = { vm.lyricsOpen = true }, onRepeat = vm::cycleRepeat,
                        onSearch = { vm.nowPlayingOpen = false; vm.openSearch() },
                        onGoAlbum = { vm.nowPlayingOpen = false; vm.push(Route.AlbumDetail(t.albumKey)) },
                        onGoArtist = { vm.nowPlayingOpen = false; vm.push(Route.ArtistDetail(t.artist)) },
                        onAddToPlaylist = { vm.pickerTrack = t },
                    ),
                    coverModifier = cover,
                    controlsModifier = controls,
                    discModifier = disc,
                    sourceLabel = source,
                    reduceMotion = reduceMotion,
                )
            }
        }
    }

    Overlays(vm, lib, player, current, actions)
}

@Composable
private fun Screens(
    vm: LumaViewModel, lib: LibraryState, player: app.luma.playback.PlayerUiState, access: MusicAccess, prefs: Prefs,
    reduceMotion: Boolean, actions: ActivityActions, padding: PaddingValues,
) {
    val holder = rememberSaveableStateHolder()
    val route = vm.stack.lastOrNull() ?: Route.Home
    val libraryActions = LibraryActions(
        onBack = { vm.back() }, onSort = vm::setSort, onPlayList = vm::playList, onShuffle = vm::playShuffled,
        onTrackActions = { vm.actionTarget = ActionTarget(it) }, onTogglePlay = vm::togglePlay,
        onOpenAlbum = { vm.push(Route.AlbumDetail(it.key)) }, onOpenArtist = { vm.push(Route.ArtistDetail(it.name)) },
        onOpenPlaylist = { vm.push(Route.PlaylistDetail(it.id)) }, onCreatePlaylist = { vm.dialog = DialogState.CreatePlaylist() },
        onGrant = actions.requestAccess, onImport = actions.importFiles, onOpenAppSettings = actions.openAppSettings,
    )
    AnimatedContent(
        targetState = route,
        transitionSpec = { if (reduceMotion) fadeIn(tween(80)) togetherWith fadeOut(tween(80)) else fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
        label = "screens",
    ) { r ->
        holder.SaveableStateProvider(r.toString()) {
            when (r) {
                Route.Home -> HomeScreen(
                    lib, player, prefs.userName, access, vm.homeChip, { vm.homeChip = it },
                    HomeActions(
                        onSearch = vm::openSearch, onLiked = { vm.openLibrary(LibraryChip.LIKED) }, onProfile = { vm.selectTab(Tab.SETTINGS) },
                        onGrant = actions.requestAccess, onImport = actions.importFiles, onOpenAppSettings = actions.openAppSettings,
                        onOpenFeature = { vm.push(Route.CollectionDetail(it)) },
                        onPlayTracks = { ts, sh -> if (sh) vm.playShuffled(ts) else vm.playList(ts, 0) },
                        onOpenAlbum = libraryActions.onOpenAlbum, onOpenPlaylist = libraryActions.onOpenPlaylist,
                        onSeeAllAlbums = { vm.openLibrary(LibraryChip.ALBUMS) }, onCreatePlaylist = libraryActions.onCreatePlaylist,
                        onPlayList = vm::playList, onTrackActions = libraryActions.onTrackActions, onTogglePlay = vm::togglePlay,
                    ),
                    padding,
                )
                Route.Library -> MyMusicScreen(lib, player, access, vm.libraryChip, { vm.libraryChip = it }, prefs.sort,
                    showBack = vm.stack.size > 1, actions = libraryActions, contentPadding = padding)
                Route.Search -> SearchScreen(lib, player, vm.searchQuery, { vm.searchQuery = it }, vm.searchAutoFocus, libraryActions, padding)
                Route.Settings -> SettingsScreen(
                    prefs, lib, access, BuildConfig.VERSION_NAME,
                    SettingsActions(
                        onName = vm::setName, onGrant = actions.requestAccess, onRescan = vm::rescan, onOpenAppSettings = actions.openAppSettings,
                        onImport = actions.importFiles, onShowDemo = vm::setShowDemo, onReduceMotion = vm::setReduceMotion, onGlass = vm::setGlass,
                    ),
                    padding,
                )
                is Route.AlbumDetail -> {
                    val album = remember(lib, r.key) { albumsOf(lib.allTracks).find { it.key == r.key } }
                    if (album == null) MissingDetail(vm) else DetailScreen(
                        DetailKind.ALBUM, album.title,
                        album.artist + " · " + pluralStringResource(R.plurals.songs, album.tracks.size, album.tracks.size),
                        album.art, album.tracks, player, detailActions(vm, album.tracks), padding,
                    )
                }
                is Route.ArtistDetail -> {
                    val artist = remember(lib, r.name) { artistsOf(lib.allTracks).find { it.name == r.name } }
                    if (artist == null) MissingDetail(vm) else DetailScreen(
                        DetailKind.ARTIST, artist.name,
                        pluralStringResource(R.plurals.songs, artist.tracks.size, artist.tracks.size) + " · " +
                            pluralStringResource(R.plurals.albums, artist.albumCount, artist.albumCount),
                        artist.art, artist.tracks, player, detailActions(vm, artist.tracks), padding,
                    )
                }
                is Route.PlaylistDetail -> {
                    val p = lib.playlists.find { it.id == r.id }
                    if (p == null) MissingDetail(vm) else DetailScreen(
                        DetailKind.PLAYLIST, p.name, pluralStringResource(R.plurals.songs, p.tracks.size, p.tracks.size), p.art, p.tracks, player,
                        DetailActions(
                            onBack = { vm.back() }, onPlay = { sh -> if (sh) vm.playShuffled(p.tracks) else vm.playList(p.tracks, 0) },
                            onPlayAt = { vm.playList(p.tracks, it) }, onTrackActions = { t, i -> vm.actionTarget = ActionTarget(t, p.id, i) },
                            onTogglePlay = vm::togglePlay, onRename = { vm.dialog = DialogState.RenamePlaylist(p.id, p.name) },
                            onDelete = { vm.dialog = DialogState.DeletePlaylist(p.id, p.name) },
                            onToggleEdit = { vm.editingPlaylist = if (vm.editingPlaylist == p.id) null else p.id },
                            onMove = { a, b -> vm.movePlaylistTrack(p.id, a, b) }, onRemoveAt = { vm.removePlaylistTrack(p.id, it) },
                        ),
                        padding, editing = vm.editingPlaylist == p.id,
                    )
                }
                is Route.CollectionDetail -> {
                    val f = remember(lib, r.kind) { lib.features(System.currentTimeMillis()).find { it.kind == r.kind } }
                    if (f == null) MissingDetail(vm) else DetailScreen(
                        DetailKind.COLLECTION, featureTitle(f.kind), pluralStringResource(R.plurals.songs, f.tracks.size, f.tracks.size),
                        f.art, f.tracks, player, detailActions(vm, f.tracks), padding,
                    )
                }
            }
        }
    }
}

@Composable
private fun MissingDetail(vm: LumaViewModel) { LaunchedEffect(Unit) { vm.back() } }

private fun detailActions(vm: LumaViewModel, tracks: List<Track>) = DetailActions(
    onBack = { vm.back() },
    onPlay = { sh -> if (sh) vm.playShuffled(tracks) else vm.playList(tracks, 0) },
    onPlayAt = { vm.playList(tracks, it) },
    onTrackActions = { t, _ -> vm.actionTarget = ActionTarget(t) },
    onTogglePlay = vm::togglePlay,
)

@Composable
private fun Overlays(vm: LumaViewModel, lib: LibraryState, player: app.luma.playback.PlayerUiState, current: Track?, actions: ActivityActions) {
    if (vm.queueOpen) LumaSheet({ vm.queueOpen = false }) {
        QueueContent(player, vm::trackFor, QueueActions(vm::skipTo, vm::moveQueue, vm::removeFromQueue, vm::cycleRepeat, vm::toggleShuffle),
            Modifier.fillMaxHeight(0.82f).navigationBarsPadding())
    }
    if (vm.lyricsOpen && current != null) {
        val lyrics = rememberLyrics(current, vm::loadLyrics)
        LumaSheet({ vm.lyricsOpen = false }) { lyrics?.let { LyricsContent(current, it, vm.position) } }
    }
    vm.actionTarget?.let { target ->
        val t = target.track
        val close = { vm.actionTarget = null }
        LumaSheet(close) {
            TrackActionsContent(
                t, t.id in lib.likedSet,
                TrackActionOptions(canLyrics = !t.isDemo, canRemoveImport = t.source == TrackSource.IMPORTED, playlistIndex = target.playlistIndex),
                TrackSheetActions(
                    onPlayNext = { vm.playNext(t); close() },
                    onAddToQueue = { vm.addToQueue(t); close() },
                    onLike = { vm.toggleLike(t, announce = true); close() },
                    onAddToPlaylist = { vm.pickerTrack = t; close() },
                    onGoAlbum = { close(); vm.nowPlayingOpen = false; vm.push(Route.AlbumDetail(t.albumKey)) },
                    onGoArtist = { close(); vm.nowPlayingOpen = false; vm.push(Route.ArtistDetail(t.artist)) },
                    onAttachLyrics = { vm.requestLyricsFor(t); close(); actions.pickLyrics() },
                    onRemoveImport = { vm.removeImported(t); close() },
                    onRemoveFromPlaylist = { target.playlistId?.let { pid -> target.playlistIndex?.let { vm.removePlaylistTrack(pid, it) } }; close() },
                ),
            )
        }
    }
    vm.pickerTrack?.let { t ->
        PlaylistPicker(lib.playlists, onPick = { vm.addToPlaylist(it, t); vm.pickerTrack = null },
            onNew = { vm.pickerTrack = null; vm.dialog = DialogState.CreatePlaylist(t) }, onDismiss = { vm.pickerTrack = null })
    }
    when (val d = vm.dialog) {
        is DialogState.CreatePlaylist -> NameDialog(stringResource(R.string.new_playlist), "", stringResource(R.string.create),
            { vm.createPlaylist(it, d.addTrack); vm.dialog = null }, { vm.dialog = null })
        is DialogState.RenamePlaylist -> NameDialog(stringResource(R.string.rename), d.name, stringResource(R.string.save),
            { vm.renamePlaylist(d.id, it); vm.dialog = null }, { vm.dialog = null })
        is DialogState.DeletePlaylist -> ConfirmDialog(stringResource(R.string.delete_playlist_title, d.name), stringResource(R.string.delete_playlist_body),
            stringResource(R.string.delete), { vm.deletePlaylist(d.id); vm.dialog = null }, { vm.dialog = null })
        null -> Unit
    }
}
