package app.Nana.ui

import app.Nana.ui.screens.ProfileActions

import app.Nana.ui.screens.ProfileScreen

import androidx.compose.runtime.snapshotFlow

import app.Nana.ui.components.LocalTabPagerPosition

import app.Nana.ui.components.PagerTabs

import androidx.compose.foundation.pager.rememberPagerState

import androidx.compose.foundation.pager.PagerState

import androidx.compose.foundation.pager.HorizontalPager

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
import androidx.compose.ui.graphics.graphicsLayer
import app.Nana.ui.theme.*
import androidx.compose.ui.unit.dp
import app.Nana.perf.PerformanceOverlay
import app.Nana.perf.PerfStates
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import app.Nana.BuildConfig
import app.Nana.R
import app.Nana.data.*
import app.Nana.ui.components.*
import app.Nana.ui.screens.*
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import app.Nana.ui.glass.*
import app.Nana.ui.lyrics.*
import app.Nana.ui.player.*
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ActivityActions(
    val requestAccess: () -> Unit,
    val importFiles: () -> Unit,
    val pickLyrics: () -> Unit,
    val openAppSettings: () -> Unit,
    val pickLyricsFolder: () -> Unit = {},
    val pickProfilePhoto: () -> Unit = {},
    val signIn: () -> Unit = {},
    val signOut: () -> Unit = {},
    val switchAccount: () -> Unit = {},
    val exportBackup: () -> Unit = {},
    val importBackup: () -> Unit = {},
    val shareLog: () -> Unit = {},
    val shareText: (String) -> Unit = {},
    val openUrl: (String) -> Unit = {},
    val openSystemEq: (Int) -> Unit = {},
)

@Composable
fun systemAnimationsOff(): Boolean {
    val ctx = LocalContext.current
    fun read() = runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    var off by remember { mutableStateOf(read()) }
    // Followed live, so switching "Remove animations" on needs no restart.
    DisposableEffect(ctx) {
        val o = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) { override fun onChange(self: Boolean) { off = read() } }
        ctx.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, o)
        onDispose { ctx.contentResolver.unregisterContentObserver(o) }
    }
    return off
}

/** Cover tints keyed by cover, so reopening Now Playing or animating never recomputes a palette. */
object AccentCache {
    private val cache = android.util.LruCache<String, Int>(96)
    fun key(art: Art): String = when (art) { is Art.Res -> "res:" + art.id; is Art.Audio -> art.uri }
    fun get(art: Art): Color? = cache.get(key(art))?.let { Color(it) }
    fun put(art: Art, c: Color) { cache.put(key(art), c.toArgb()) }
    fun clear() = cache.evictAll()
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
        app.Nana.perf.PerfTrace.hit("accent.compute")
        AccentCache.put(art, c)
        color = c
    }
    return color
}

/** Loads lyrics for the current track; null while loading or when the track has none. */
/** The four root destinations that the main pager shows, in dock order. */
private val PagerRoutes = setOf(Route.Home, Route.Tracks, Route.Library, Route.Settings)

/** AnimatedContent key for "one of the pager's tabs" (switching pages is the pager's own motion). */
private data object PagerRoot : Route

@Composable
fun rememberLyrics(track: Track?, folder: String?, load: suspend (Track) -> Lyrics?): LyricsUi {
    // Keyed by the song: the words of the last one are gone in the same frame. Also looks again after a file or folder was chosen.
    var ui by remember(track?.id, track?.lyricsUri, folder) { mutableStateOf<LyricsUi>(LyricsUi.Loading) }
    LaunchedEffect(track?.id, track?.lyricsUri, folder) {
        val found = track?.let { kotlinx.coroutines.withTimeoutOrNull(8_000) { load(it) } }
        ui = if (found == null || found.lines.isEmpty()) LyricsUi.None else LyricsUi.Ready(found)
    }
    return ui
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

/** The user asked Android for less transparency (Android 16 calls it "Reduce blur effects"). */
@Composable
fun systemReducesBlur(): Boolean {
    val ctx = LocalContext.current
    return remember { runCatching { Settings.Global.getInt(ctx.contentResolver, "disable_window_blurs", 0) == 1 }.getOrDefault(false) }
}

@Composable
fun NanaRoot(vm: NanaViewModel, actions: ActivityActions) {
    val prefs = vm.prefs.collectAsStateWithLifecycle().value
    // One immutable palette for the whole tree; changing it never touches the player or the navigation state.
    val ctx = LocalContext.current
    // Material You (Android 12+): the wallpaper's primary color replaces the accent, still made legible.
    val dynamicSeed = if (prefs?.materialYou == true && android.os.Build.VERSION.SDK_INT >= 31)
        remember { androidx.compose.material3.dynamicDarkColorScheme(ctx).primary } else null
    val palette = remember(prefs?.theme, dynamicSeed) { NanaPalette.from(prefs?.theme ?: ThemeChoice(), dynamicSeed) }
    NanaTheme(palette) {
        if (prefs == null) { Box(Modifier.fillMaxSize().background(palette.bg)); return@NanaTheme }
        if (!prefs.onboardingDone) {
            OnboardingScreen(onAllow = actions.requestAccess, onImport = actions.importFiles, onDemo = { vm.finishOnboarding() })
            return@NanaTheme
        }
        MainUi(vm, prefs, actions)
        if (prefs.perfOverlay) PerformanceOverlay(vm, onShare = actions.shareText, onClose = { vm.setPerfOverlay(false) })
    }
}

@Composable
private fun MainUi(vm: NanaViewModel, prefs: Prefs, actions: ActivityActions) {
    val ctx = LocalContext.current
    val lib by vm.library.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    val access by vm.access.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val instant = systemAnimationsOff()
    val reduceMotion = prefs.reduceMotion || instant
    val autoGlass = remember { GlassDefaults.auto(ctx) }
    val glassOn = (prefs.glassBlur ?: autoGlass) && !systemReducesBlur()
    val backdrop = rememberGlassBackdrop()
    val glass = remember(backdrop, glassOn) { GlassConfig(backdrop, glassOn) }
    val motion = rememberPlayerMotion(LocalDensity.current, reduceMotion, instant)
    motion.rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dockState = rememberDockState()
    val route = vm.stack.lastOrNull()
    // A new section or screen starts with the full bar.
    LaunchedEffect(route) { dockState.expand() }
    val current = vm.currentTrack(lib, player)
    val party by vm.partyState.collectAsStateWithLifecycle()
    val partyLabel = if (party.role != app.Nana.party.PartyRole.NONE && party.phase != app.Nana.party.PartyPhase.ENDED)
        stringResource(R.string.party_indicator, party.members.size + 1) else null
    val hasTrack = current != null && player.queue.isNotEmpty()
    val previousTrack = remember(player.previousIndex, player.queue, lib) { vm.queueTrack(lib, player, player.previousIndex) }
    val nextTrack = remember(player.nextIndex, player.queue, lib) { vm.queueTrack(lib, player, player.nextIndex) }
    // Widget → Now Playing: wait until a track is loaded; give up quietly after 10 s if nothing comes.
    LaunchedEffect(vm.pendingNowPlaying, hasTrack) {
        if (!vm.pendingNowPlaying) return@LaunchedEffect
        if (hasTrack) { vm.nowPlayingOpen = true; vm.consumeNowPlayingRequest() }
        else { kotlinx.coroutines.delay(10_000); vm.consumeNowPlayingRequest() }
    }
    BackToTabs(vm)
    PerfStates(vm, dockState)
    val pagerState = rememberPagerState(initialPage = PagerTabs.indexOf(vm.activeTab).coerceAtLeast(0)) { PagerTabs.size }
    val pagerVisible = vm.stack.size == 1 && vm.stack.lastOrNull() in PagerRoutes
    val pagerPosition: (() -> Float)? = if (pagerVisible) remember(pagerState) { { pagerState.currentPage + pagerState.currentPageOffsetFraction } } else null

    val view = LocalView.current
    // Behind the open player nothing is recorded for the glass either.
    // Names each motion for the frame counters; between motions the glass may adapt to what they measured.
    LaunchedEffect(motion) { snapshotFlow { motion.journey }.collect { app.Nana.perf.FrameWatch.motion(it) } }
    LaunchedEffect(motion, backdrop) { snapshotFlow { motion.covers }.collect { backdrop.paused = it } }
    val open = remember(vm, motion) { { vm.nowPlayingOpen = true; motion.request(true) } }
    CompositionLocalProvider(LocalGlass provides glass, LocalTabPagerPosition provides pagerPosition, LocalReduceMotion provides reduceMotion) {
        Box(Modifier.fillMaxSize().themedBackground().onSizeChanged { motion.root = Size(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(motion, view) { playerDrag(motion, view, { vm.canDragPlayer }) { vm.nowPlayingOpen = it } }) {
            AppChrome(
                tab = vm.activeTab,
                onTab = vm::selectTab,
                miniTrack = if (hasTrack) current else null,
                isPlaying = player.isPlaying,
                onOpenNowPlaying = open,
                onToggle = vm::togglePlay,
                notice = notice,
                onDismissNotice = vm::dismissNotice,
                // The backdrop is only recorded when there is live glass to show it.
                contentModifier = if (glass.tier != GlassTier.SOLID) Modifier.glassSource(backdrop) else Modifier,
                onSearch = vm::openSearch,
                dockState = dockState,
                reduceMotion = reduceMotion,
                motion = motion,
                // Behind the open player nothing is drawn: no overdraw, no blur pass.
                modifier = Modifier.graphicsLayer { alpha = if (motion.covers) 0f else 1f },
                miniPlayer = { m ->
                    if (current != null) MiniPlayer(current, player.isPlaying, open, vm::togglePlay, m, motion,
                        previous = previousTrack, next = nextTrack, onSwipe = vm::skipItem, reduceMotion = reduceMotion)
                },
            ) { padding -> Screens(vm, lib, player, access, prefs, reduceMotion, actions, padding, pagerState) }
            PlayerHost(vm, lib, player, if (hasTrack) current else null, prefs, actions, motion, previousTrack, nextTrack, partyLabel, reduceMotion)
        }
    }

    Overlays(vm, lib, player, current, actions)
}

/** What the file of [t] contains. Keyed by the song, so the answer for the last one is never shown for this one. */
@Composable
private fun rememberAudioInfo(vm: NanaViewModel, t: Track): app.Nana.audio.AudioInfo? {
    var info by remember(t.id, t.uri) { mutableStateOf<app.Nana.audio.AudioInfo?>(null) }
    LaunchedEffect(t.id, t.uri) { if (!app.Nana.party.PartyIds.isParty(t.id)) info = vm.audioInfo(t) }
    return info
}
@Composable
private fun PlayerBadge(vm: NanaViewModel, t: Track) { app.Nana.ui.audio.QualityBadge(rememberAudioInfo(vm, t), { vm.audioPathOpen = true }) }

/** Its own scope: opening the player must not recompose the screens behind it. */
@Composable
private fun BackToTabs(vm: NanaViewModel) = BackHandler(enabled = !vm.nowPlayingOpen && (vm.stack.size > 1 || vm.stack.lastOrNull() != Route.Home)) { vm.back() }

/** Connects the app's state with [PlayerMotion]: open flag, Back and its preview, haptics, and the player itself. */
@Composable
private fun PlayerHost(
    vm: NanaViewModel, lib: LibraryState, player: app.Nana.playback.PlayerUiState, current: Track?, prefs: Prefs, activity: ActivityActions, motion: PlayerMotion,
    previousTrack: Track?, nextTrack: Track?, partyLabel: String?, reduceMotion: Boolean,
) {
    PlayerSignals(vm, player.isPlaying || player.buffering && player.playWhenReady, current != null, motion, reduceMotion)
    val view = LocalView.current
    // Colours and words are looked up when a song starts, not when the player opens: both are there for the first frame.
    val swatches = if (prefs.playerBackground == PlayerBackground.ARTWORK_GRADIENT) rememberCoverSwatches(current) else null
    val words = rememberLyrics(current, prefs.lyrics.folderUri, vm::loadLyrics)
    val lyrics = (words as? LyricsUi.Ready)?.lyrics
    val t = current ?: return
    if (!motion.ready && !motion.engaged) return
    if (android.os.Build.VERSION.SDK_INT >= 31) SideEffect { motion.screenRadius = view.rootWindowInsets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f }
    app.Nana.perf.TraceRecompose("NowPlaying.background")
    val all = stringResource(R.string.np_source_all)
    val likedName = stringResource(R.string.np_source_liked)
    val queueName = stringResource(R.string.np_source_queue)
    val source = remember(player.queue, lib) { playingFrom(player.queue.map { it.mediaId }, lib, all, likedName, queueName) }
    // Backdrop: a soft gradient from the cover (default), plain black or the plain theme background.
    val palette = LocalPalette.current
    val base = if (prefs.playerBackground == PlayerBackground.PLAIN_BLACK) Color.Black else palette.bg
    val target = when {
        prefs.playerBackground != PlayerBackground.ARTWORK_GRADIENT -> NowPlayingGradient.flat(base)
        swatches != null -> remember(swatches, base) { NowPlayingGradient.fromCover(swatches.first, swatches.second, base) }
        t.art == null -> remember(palette.accent, base) { NowPlayingGradient.fromAccent(palette.accent, base) }
        else -> null
    }
    val backdrop = rememberBackdrop(target ?: NowPlayingGradient.flat(base), base, reduceMotion)
    val actions = remember(vm, t.id) { NowPlayingActions(
        onBack = { vm.nowPlayingOpen = false }, onLike = { vm.toggleLike(t) }, onToggle = vm::togglePlay,
        onPrevious = vm::previous, onNext = vm::next, onSeek = vm::seek, onShuffle = vm::toggleShuffle,
        onQueue = { vm.lyricsOpen = false; vm.queueOpen = !vm.queueOpen }, onLyrics = { vm.queueOpen = false; vm.lyricsOpen = !vm.lyricsOpen }, onRepeat = vm::cycleRepeat,
        onGoAlbum = { vm.nowPlayingOpen = false; vm.push(Route.AlbumDetail(t.albumKey)) },
        onSwipeTrack = vm::skipItem,
        onGoArtist = { vm.nowPlayingOpen = false; vm.push(Route.ArtistDetail(t.artist)) },
        onAddToPlaylist = { vm.pickerTrack = t },
        onSleepTimer = { vm.sleepOpen = true },
        onParty = { vm.partyOpen = true },
    ) }
    NowPlayingScreen(
        track = t, player = player, position = vm.position, liked = t.id in lib.likedSet, lyrics = lyrics,
        backdrop = backdrop, actions = actions, partyLabel = partyLabel, motion = motion, sourceLabel = source,
        previousTrack = previousTrack, nextTrack = nextTrack, reduceMotion = reduceMotion, clock = vm.clock, badge = { PlayerBadge(vm, t) },
        // Prepared under the finger, but placed (visible, touchable) only once the player is really on its way.
        modifier = Modifier.layout { measurable, c -> val p = measurable.measure(c); layout(p.width, p.height) { if (motion.engaged) p.place(0, 0) } },
        panel = { which ->
            if (which == PlayerPanel.QUEUE) QueueContent(player, vm::trackFor, QueueActions(vm::skipTo, vm::moveQueue, vm::removeFromQueue, vm::cycleRepeat, vm::toggleShuffle), Modifier.fillMaxSize().padding(top = 16.dp))
            else LyricsPanel(vm, t, words, player.canSeek, motion, activity)
        },
    )
}

/** Flags, Back and haptics in their own scope: a change of direction never recomposes the player. */
@Composable
private fun PlayerSignals(vm: NanaViewModel, playing: Boolean, hasTrack: Boolean, motion: PlayerMotion, reduceMotion: Boolean) {
    val view = LocalView.current
    LaunchedEffect(hasTrack) { if (!hasTrack) { vm.nowPlayingOpen = false; motion.reset() } }
    LaunchedEffect(vm.nowPlayingOpen) { if (hasTrack || !vm.nowPlayingOpen) motion.request(vm.nowPlayingOpen) }
    LaunchedEffect(playing, reduceMotion) { motion.playing(playing) }
    LaunchedEffect(vm.lyricsOpen, vm.queueOpen) { motion.showPanel(if (vm.queueOpen) PlayerPanel.QUEUE else if (vm.lyricsOpen) PlayerPanel.LYRICS else PlayerPanel.NONE) }
    LaunchedEffect(motion.engaged) { if (!motion.engaged) { vm.lyricsOpen = false; vm.queueOpen = false } }
    DisposableEffect(view) {
        motion.docked = { view.performHapticFeedback(if (android.os.Build.VERSION.SDK_INT >= 34) android.view.HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else android.view.HapticFeedbackConstants.CLOCK_TICK) }
        onDispose { motion.docked = null }
    }
    // Android 14+ sends the swipe as it happens; older versions only the final Back, which closes on the spring.
    PredictiveBackHandler(enabled = vm.nowPlayingOpen) { swipe ->
        try {
            val panel = vm.lyricsOpen || vm.queueOpen
            swipe.collect { if (!panel) motion.preview(it.progress) }
            if (panel) { vm.lyricsOpen = false; vm.queueOpen = false } else { vm.nowPlayingOpen = false; motion.release(false, 0f) }
        } catch (c: kotlinx.coroutines.CancellationException) {
            if (vm.nowPlayingOpen) motion.release(true, 0f)
            throw c
        }
    }
}

@Composable
private fun LyricsPanel(vm: NanaViewModel, t: Track, words: LyricsUi, canSeek: Boolean, motion: PlayerMotion, activity: ActivityActions) {
    val lp = vm.prefs.collectAsStateWithLifecycle().value?.lyrics ?: LyricsPrefs()
    val own = !t.isDemo && !app.Nana.party.PartyIds.isParty(t.id)
    val empty = remember(t.id, own) { LyricsEmptyActions(
        attach = if (own) ({ vm.requestLyricsFor(t); activity.pickLyrics() }) else null,
        folder = { vm.nowPlayingOpen = false; vm.push(Route.SettingsSection(SettingsPage.LYRICS)) },
    ) }
    LyricsView(words, vm.clock, offsetMs = lp.offsetMs, scale = lp.size.scale, canSeek = canSeek, onSeek = vm::seek, appear = remember(motion) { { motion.lyrics.value } }, empty = empty)
}

@Composable
private fun Screens(
    vm: NanaViewModel, lib: LibraryState, player: app.Nana.playback.PlayerUiState, access: MusicAccess, prefs: Prefs,
    reduceMotion: Boolean, actions: ActivityActions, padding: PaddingValues, pagerState: PagerState,
) {
    val holder = rememberSaveableStateHolder()
    val route = vm.stack.lastOrNull() ?: Route.Home
    // Remembered so recomposing this screen (e.g. on a theme change) doesn't hand the lists new callbacks.
    val libraryActions = remember(vm, actions) { LibraryActions(
        onBack = { vm.back() }, onSort = vm::setSort, onPlayList = vm::playList, onShuffle = vm::playShuffled,
        onTrackActions = { vm.actionTarget = ActionTarget(it) }, onTogglePlay = vm::togglePlay,
        onOpenAlbum = { vm.push(Route.AlbumDetail(it.key)) }, onOpenArtist = { vm.push(Route.ArtistDetail(it.name)) },
        onOpenPlaylist = { vm.push(Route.PlaylistDetail(it.id)) }, onCreatePlaylist = { vm.dialog = DialogState.CreatePlaylist() },
        onGrant = actions.requestAccess, onImport = actions.importFiles, onOpenAppSettings = actions.openAppSettings,
    ) }
    val homeActions = remember(vm, actions, libraryActions) {
        HomeActions(
            onSearch = vm::openSearch, onLiked = { vm.openLibrary(LibraryChip.LIKED) }, onProfile = { vm.push(Route.Profile) },
            onGrant = actions.requestAccess, onImport = actions.importFiles, onOpenAppSettings = actions.openAppSettings,
            onOpenFeature = { vm.push(Route.CollectionDetail(it)) },
            onPlayTracks = { ts, sh -> if (sh) vm.playShuffled(ts) else vm.playList(ts, 0) },
            onOpenAlbum = libraryActions.onOpenAlbum, onOpenPlaylist = libraryActions.onOpenPlaylist,
            onSeeAllAlbums = { vm.openLibrary(LibraryChip.ALBUMS) }, onCreatePlaylist = libraryActions.onCreatePlaylist,
            onPlayList = vm::playList, onTrackActions = libraryActions.onTrackActions, onTogglePlay = vm::togglePlay,
            onListening = { vm.push(Route.Listening) },
        )
    }

    val tracksActions = remember(vm, actions) {
        TracksActions(
            onPlayList = vm::playList, onShuffle = vm::playShuffled, onSort = { st, asc -> vm.setTracksSort(st, asc) },
            onTrackActions = { vm.actionTarget = ActionTarget(it) }, onTogglePlay = vm::togglePlay,
            onPlayNext = vm::playNextAll, onAddToQueue = vm::addToQueueAll, onAddToPlaylist = { vm.pickerTracks = it }, onLike = { vm.likeAll(it) },
            onGrant = actions.requestAccess, onImport = actions.importFiles, onOpenAppSettings = actions.openAppSettings,
            onOpenLibrarySettings = { vm.push(Route.SettingsSection(SettingsPage.LIBRARY)) },
        )
    }
    val settingsActions = rememberSettingsActions(vm, actions)
    val profile by vm.profileUi.collectAsStateWithLifecycle()
    val profileActions = remember(vm, actions) { ProfileActions(
        onBack = { vm.back() }, onName = vm::setProfileName, onSaveAvatar = { vm.saveAvatar(it) }, onChoosePhoto = actions.pickProfilePhoto,
        onCropSave = { vm.saveCrop(it) }, onCropCancel = vm::cancelCrop, onDiscardPhoto = vm::discardPendingPhoto,
        onSignIn = actions.signIn, onSignOut = actions.signOut, onSwitchAccount = actions.switchAccount,
        onListening = { vm.push(Route.Listening) },
    ) }

    val atRoot = vm.stack.size == 1 && route in PagerRoutes
    // Tap → selectTab → the pager scrolls; swipe → the pager settles → selectTab. One source of truth, no history entries.
    var wasRoot by remember { mutableStateOf(atRoot) }
    LaunchedEffect(atRoot, vm.activeTab) {
        val i = PagerTabs.indexOf(vm.activeTab)
        if (atRoot && i >= 0 && i != pagerState.currentPage) {
            if (!wasRoot || reduceMotion) pagerState.scrollToPage(i) else pagerState.animateScrollToPage(i)
        }
        wasRoot = atRoot
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val tab = PagerTabs[page]
            if (vm.stack.size == 1 && vm.stack.lastOrNull() in PagerRoutes && vm.activeTab != tab) vm.selectTab(tab)
        }
    }
    val routeContent: @Composable (Route) -> Unit = { r ->
            when (r) {
                PagerRoot -> Unit
                Route.Home -> HomeScreen(
                    lib, player, profile.name, access, vm.homeChip, { vm.homeChip = it },
                    homeActions,
                    padding,
                    profile = profile, listening = vm.homeListening.collectAsStateWithLifecycle(),
                )
                Route.Listening -> ListeningRoute(vm, lib, padding)
                Route.Profile -> ProfileScreen(profile, vm.cropSource, vm.pendingPhoto, profileActions, padding)
                Route.Library -> MyMusicScreen(lib, player, access, vm.libraryChip, { vm.libraryChip = it }, prefs.sort,
                    showBack = vm.stack.size > 1, actions = libraryActions, contentPadding = padding)
                Route.Search -> SearchScreen(lib, player, vm.searchQuery, { vm.searchQuery = it }, vm.searchAutoFocus, libraryActions, padding)
                Route.Tracks -> TracksRoute(vm, lib, player, access, prefs, tracksActions, padding)
                Route.Settings -> SettingsScreen(rememberSettingsState(vm, lib, access, prefs), settingsActions, padding)
                is Route.SettingsSection -> SettingsDetail(r.section, rememberSettingsState(vm, lib, access, prefs), settingsActions, padding)
                is Route.AlbumDetail -> {
                    val album = remember(lib, r.key) { albumsOf(lib.allTracks).find { it.key == r.key } }
                    if (album == null) MissingDetail(vm) else DetailScreen(
                        DetailKind.ALBUM, album.title,
                        album.artist + " · " + pluralStringResource(R.plurals.songs, album.tracks.size, album.tracks.size),
                        album.art, album.tracks, player, detailActions(vm, album.tracks), padding,
                    )
                }
                is Route.ArtistDetail -> {
                    val artist = remember(lib, r.name) { artistsOf(lib.allTracks, lib.separators).find { it.name == r.name } }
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
    AnimatedContent(
        targetState = if (atRoot) PagerRoot else route,
        transitionSpec = { if (reduceMotion) fadeIn(tween(80)) togetherWith fadeOut(tween(80)) else fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
        label = "screens",
    ) { r ->
        if (r == PagerRoot) {
            HorizontalPager(
                state = pagerState,
                // Not behind Now Playing, sheets or dialogs; nested horizontal scrollers (the Home carousel, chip rows) go first.
                userScrollEnabled = !vm.overlayOpen,
                key = { PagerTabs[it].name },
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val pr = PagerTabs[page].route()
                holder.SaveableStateProvider(pr.toString()) { routeContent(pr) }
            }
        } else holder.SaveableStateProvider(r.toString()) { routeContent(r) }
    }
}

/** The library with what is known about its files. The files' data is only collected when something shows it. */
@Composable
private fun TracksRoute(vm: NanaViewModel, lib: LibraryState, player: app.Nana.playback.PlayerUiState, access: MusicAccess, prefs: Prefs, actions: TracksActions, padding: PaddingValues) {
    var asked by remember { mutableStateOf(false) }
    val needed = prefs.audio.badges || prefs.tracksSort.technical || vm.audioFilter.active || asked
    val audio = if (needed) vm.audioInfos.collectAsStateWithLifecycle().value else emptyMap()
    TracksScreen(lib, player, access, prefs.tracksSort, prefs.tracksAscending, actions, padding, audio = audio, filter = vm.audioFilter, onFilter = { vm.audioFilter = it }, badges = prefs.audio.badges, onFilterOpened = { asked = true })
}

@Composable
private fun ListeningRoute(vm: NanaViewModel, lib: LibraryState, padding: PaddingValues) {
    val m: app.Nana.ui.listening.ListeningActivityViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val ui by m.ui.collectAsStateWithLifecycle()
    val latest by rememberUpdatedState(lib)
    val actions = remember(vm, m) { app.Nana.ui.listening.ListeningActions(
        onBack = { vm.back() }, onSettings = { vm.push(Route.SettingsSection(SettingsPage.LISTENING)) }, onPeriod = m::choose, onStep = m::step, onDay = m::openDay, onRange = m::custom,
        onGoal = { m.setGoal(it) }, onShare = { vm.shareListening = m.ui.value }, onResume = { m.resume() }, onTrack = { id -> latest.byId[id]?.let { vm.actionTarget = ActionTarget(it) } },
    ) }
    app.Nana.ui.listening.ListeningScreen(ui, { latest.byId[it]?.art }, actions, padding)
}

@Composable
private fun MissingDetail(vm: NanaViewModel) { LaunchedEffect(Unit) { vm.back() } }

@Composable
private fun rememberSettingsState(vm: NanaViewModel, lib: LibraryState, access: MusicAccess, prefs: Prefs): SettingsState {
    val ctx = LocalContext.current
    val scan by vm.scan.collectAsStateWithLifecycle()
    val sleep by vm.sleepTimer.state.collectAsStateWithLifecycle()
    val caps by vm.effectsCaps.collectAsStateWithLifecycle()
    val session by vm.audioSessionId.collectAsStateWithLifecycle()
    val systemEq = remember(session) {
        session != 0 && app.Nana.playback.AudioEffects.panelIntent(session, ctx.packageName).resolveActivity(ctx.packageManager) != null
    }
    val volumes = remember(lib.volumes) { (vm.mountedVolumes() + lib.volumes.keys).distinct().filter { it.isNotEmpty() }.map { it to vm.volumeLabel(it) } }
    var logBytes by remember { mutableLongStateOf(0L) }
    LaunchedEffect(prefs.debugLog, prefs.crashLog) { logBytes = withContext(Dispatchers.IO) { app.Nana.diag.NanaLog.sizeBytes() } }
    val widgets by vm.widgetSettings.collectAsStateWithLifecycle()
    val profileUi by vm.profileUi.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    val now = vm.currentTrack(lib, player)
    val path by vm.audioPath.collectAsStateWithLifecycle()
    val audioScan by vm.audioScan.collectAsStateWithLifecycle()
    var widgetDiag by remember { mutableStateOf<app.Nana.widget.WidgetDiagnostics.Snapshot?>(null) }
    LaunchedEffect(vm.widgetDiagVersion, player.connected) { widgetDiag = withContext(Dispatchers.IO) { app.Nana.widget.WidgetDiagnostics.snapshot(ctx) } }
    return SettingsState(prefs, lib, access, BuildConfig.VERSION_NAME, scan, sleep, { vm.sleepTimer.remainingMs() }, caps, systemEq, volumes, logBytes,
        widgets = widgets, widgetDiag = widgetDiag, playerConnected = player.connected, profile = profileUi, nowTrack = now, nowPlaying = player.isPlaying, nowLiked = now?.id?.let { it in lib.likedSet } == true,
        nowPositionMs = remember(now?.id, player.isPlaying) { vm.position.value }, audioPath = path, audioScan = audioScan,
        bitPerfectOffered = remember(path.route) { path.route.kind == app.Nana.audio.RouteKind.USB && app.Nana.audio.UsbMixer.offers(ctx, path.route.id) })
}

@Composable
private fun rememberSettingsActions(vm: NanaViewModel, actions: ActivityActions): SettingsActions {
    val ctx = LocalContext.current
    return remember(vm, actions) {
        @Suppress("UNUSED_VARIABLE") val _w = Unit
        fun confirm(t: Int, b: Int, a: Int, run: () -> Unit) { vm.dialog = DialogState.Confirm(ctx.getString(t), ctx.getString(b), ctx.getString(a), run) }
        SettingsActions(
            onOpenProfile = { vm.push(Route.Profile) },
            onWidgets = { f -> vm.updateWidgets(f) },
            onWidgetsReset = { vm.resetWidgets() },
            onRefreshWidgets = { vm.refreshWidgets() },
            onShareWidgetDiagnostics = { actions.shareText(app.Nana.widget.WidgetDiagnostics.report(ctx)) },
            onName = vm::setName, onGrant = actions.requestAccess, onRescan = { vm.rescan(manual = true) }, onOpenAppSettings = actions.openAppSettings,
            onImport = actions.importFiles, onShowDemo = vm::setShowDemo, onReduceMotion = vm::setReduceMotion, onGlass = vm::setGlass,
            onAccent = { a, h -> vm.setAccent(a, h) }, onBackground = vm::setBackground, onPerfOverlay = vm::setPerfOverlay,
            onOpen = { vm.push(Route.SettingsSection(it)) }, onBack = { vm.back() },
            onPlayback = { vm.updatePlayback(it) }, onEq = { vm.updateEq(it) }, onLibrary = { vm.updateLibrary(it) }, onLyrics = { vm.updateLyrics(it) },
            onPickLyricsFolder = actions.pickLyricsFolder, onMaterialYou = vm::setMaterialYou, onPlayerBackground = vm::setPlayerBackground,
            onNotificationActions = vm::setNotificationActions, onOpenSleep = { vm.sleepOpen = true },
            onOpenSystemEq = { actions.openSystemEq(vm.audioSessionId.value) },
            onExport = actions.exportBackup, onImportBackup = actions.importBackup,
            onClearArtwork = { confirm(R.string.clear_artwork_confirm, R.string.clear_artwork_confirm_body, R.string.clear) { vm.clearArtworkCache() } },
            onClearHistory = { confirm(R.string.clear_history_confirm, R.string.clear_history_confirm_body, R.string.clear) { vm.clearPlayHistory() } },
            onCrashLog = vm::setCrashLog, onDebugLog = vm::setDebugLog, onShareLog = actions.shareLog,
            onClearLogs = { confirm(R.string.clear_logs_confirm, R.string.clear_logs_confirm_body, R.string.clear) { vm.clearLogs() } },
            onOpenGithub = { actions.openUrl("https://github.com/Nimazh/Nana") },
            onAudio = { vm.updateAudio(it) },
            onAudioMode = { mode -> if (mode == app.Nana.audio.AudioMode.PURE) confirm(R.string.aq_pure_title, R.string.aq_pure_confirm, R.string.aq_switch) { vm.updateAudio { it.copy(mode = mode) } } else vm.updateAudio { it.copy(mode = mode) } },
            onBitPerfect = { on -> if (on) confirm(R.string.aq_bp_confirm_title, R.string.aq_bp_confirm, R.string.aq_switch) { vm.updateAudio { it.copy(bitPerfect = true) } } else vm.updateAudio { it.copy(bitPerfect = false) } },
            onAudioPath = { vm.audioPathOpen = true },
            onListening = { vm.updateListening(it) }, onOpenListening = { vm.push(Route.Listening) },
            onKeepHistory = { d -> if (d == 0) vm.keepHistory(0) else confirm(R.string.la_keep_title, R.string.la_keep_body, R.string.clear) { vm.keepHistory(d) } },
            onExportListening = { vm.exportListening(ctx) },
            onClearListening = { confirm(R.string.la_clear_title, R.string.la_clear_body, R.string.clear) { vm.clearListening() } },
        )
    }
}

private fun detailActions(vm: NanaViewModel, tracks: List<Track>) = DetailActions(
    onBack = { vm.back() },
    onPlay = { sh -> if (sh) vm.playShuffled(tracks) else vm.playList(tracks, 0) },
    onPlayAt = { vm.playList(tracks, it) },
    onTrackActions = { t, _ -> vm.actionTarget = ActionTarget(t) },
    onTogglePlay = vm::togglePlay,
)

@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
@Composable
private fun Overlays(vm: NanaViewModel, lib: LibraryState, player: app.Nana.playback.PlayerUiState, current: Track?, actions: ActivityActions) {
    if (vm.partyOpen) {
        val ps by vm.partyState.collectAsStateWithLifecycle()
        val p = vm.party
        val shareable = remember(lib) { vm.shareableTracks(lib) }
        val close = { vm.partyOpen = false; if (ps.phase == app.Nana.party.PartyPhase.ENDED) p.dismissEnded() }
        NanaSheet(close) {
            val account by vm.profileUi.collectAsStateWithLifecycle()
            val online = when (account.auth) {
                is app.Nana.auth.AuthState.SignedIn -> OnlineAccess.READY
                is app.Nana.auth.AuthState.SignedOut -> OnlineAccess.SIGNED_OUT
                is app.Nana.auth.AuthState.Unavailable -> OnlineAccess.UNAVAILABLE
            }
            PartyContent(ps, vm.partyDisplayName(), shareable, remember(p, actions) { PartyActions(
                onStartHost = p::startHost, onStartDiscovery = p::startDiscovery, onStopDiscovery = p::stopDiscovery,
                onJoin = { h, port, fp, name -> p.join(h, port, fp, name, null) }, onShare = p::shareTrack,
                onApprove = p::approve, onDeny = p::deny, onRemove = p::remove, onEnd = p::endHost, onLeave = p::leave,
                onResync = p::resync, onDone = { p.dismissEnded(); vm.partyOpen = false },
                onStartOnline = p::startOnlineHost, onJoinOnline = p::joinOnline, onNewCode = p::newInvite, onSignIn = actions.signIn,
            ) }, online = online)
        }
    }
    if (vm.audioPathOpen) {
        val path by vm.audioPath.collectAsStateWithLifecycle()
        val info = current?.let { rememberAudioInfo(vm, it) }
        NanaSheet({ vm.audioPathOpen = false }) { app.Nana.ui.audio.AudioPathContent(current, info, path.takeIf { it.mediaId == current?.id } ?: path.copy(out = null, decoded = null), onSettings = { vm.audioPathOpen = false; vm.nowPlayingOpen = false; vm.push(Route.SettingsSection(SettingsPage.AUDIO)) }) }
    }
    vm.audioInfoTrack?.let { t -> val info = rememberAudioInfo(vm, t); NanaSheet({ vm.audioInfoTrack = null }) { app.Nana.ui.audio.AudioPathContent(t, info, null) } }
    vm.shareListening?.let { u -> app.Nana.ui.listening.ShareSheet(u, { lib.byId[it]?.art }) { vm.shareListening = null } }
    if (vm.sleepOpen) {
        val st by vm.sleepTimer.state.collectAsStateWithLifecycle()
        NanaSheet({ vm.sleepOpen = false }) {
            SleepTimerContent(st, { vm.sleepTimer.remainingMs() },
                onStart = { vm.sleepTimer.start(it); vm.sleepOpen = false },
                onEndOfTrack = { vm.sleepTimer.endOfTrack(); vm.sleepOpen = false },
                onCancel = { vm.sleepTimer.cancel() })
        }
    }
    vm.actionTarget?.let { target ->
        val t = target.track
        val close = { vm.actionTarget = null }
        NanaSheet(close) {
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
                    onAudioInfo = { close(); vm.audioInfoTrack = t },
                    onRemoveFromPlaylist = { target.playlistId?.let { pid -> target.playlistIndex?.let { vm.removePlaylistTrack(pid, it) } }; close() },
                ),
            )
        }
    }
    vm.pickerTrack?.let { t ->
        PlaylistPicker(lib.playlists, onPick = { vm.addToPlaylist(it, t); vm.pickerTrack = null },
            onNew = { vm.pickerTrack = null; vm.dialog = DialogState.CreatePlaylist(t) }, onDismiss = { vm.pickerTrack = null })
    }
    if (vm.pickerTracks.isNotEmpty()) {
        val batch = vm.pickerTracks
        PlaylistPicker(lib.playlists, onPick = { vm.addAllToPlaylist(it, batch); vm.pickerTracks = emptyList() },
            onNew = { vm.pickerTracks = emptyList(); vm.dialog = DialogState.CreatePlaylist(addTracks = batch) }, onDismiss = { vm.pickerTracks = emptyList() })
    }
    when (val d = vm.dialog) {
        is DialogState.CreatePlaylist -> NameDialog(stringResource(R.string.new_playlist), "", stringResource(R.string.create),
            { vm.createPlaylist(it, d.addTrack, d.addTracks); vm.dialog = null }, { vm.dialog = null })
        is DialogState.Confirm -> ConfirmDialog(d.title, d.body, d.action, { d.onConfirm(); vm.dialog = null }, { vm.dialog = null })
        is DialogState.RenamePlaylist -> NameDialog(stringResource(R.string.rename), d.name, stringResource(R.string.save),
            { vm.renamePlaylist(d.id, it); vm.dialog = null }, { vm.dialog = null })
        is DialogState.DeletePlaylist -> ConfirmDialog(stringResource(R.string.delete_playlist_title, d.name), stringResource(R.string.delete_playlist_body),
            stringResource(R.string.delete), { vm.deletePlaylist(d.id); vm.dialog = null }, { vm.dialog = null })
        null -> Unit
    }
}
