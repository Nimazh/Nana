package app.Nana.ui

import app.Nana.auth.AuthResult

import app.Nana.auth.AuthState

import app.Nana.profile.AvatarChoice

import app.Nana.profile.ProfilePhotos

import app.Nana.profile.ProfileStore

import app.Nana.profile.ProfileUi

import kotlinx.coroutines.flow.stateIn

import kotlinx.coroutines.flow.SharingStarted

import kotlinx.coroutines.flow.filterNotNull

import kotlinx.coroutines.flow.combine

import kotlinx.coroutines.flow.flatMapLatest

import app.Nana.widget.WidgetRender
import app.Nana.widget.WidgetSettings
import app.Nana.widget.WidgetStore
import app.Nana.widget.WidgetDiagnostics

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.Nana.NanaApplication
import app.Nana.R
import app.Nana.data.*
import app.Nana.playback.PlayerUiState
import app.Nana.ui.components.Notice
import app.Nana.ui.components.Tab
import app.Nana.audio.AudioFilter
import app.Nana.ui.listening.homeListening
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

sealed interface Route {
    data object Home : Route
    data object Library : Route
    data object Search : Route
    data object Settings : Route
    data object Tracks : Route
    data class SettingsSection(val section: app.Nana.ui.screens.SettingsPage) : Route
    data class AlbumDetail(val key: String) : Route
    data class ArtistDetail(val name: String) : Route
    data class PlaylistDetail(val id: Long) : Route
    data class CollectionDetail(val kind: FeatureKind) : Route
    data object Profile : Route
    data object Listening : Route
}

fun Tab.route(): Route = when (this) {
    Tab.HOME -> Route.Home; Tab.TRACKS -> Route.Tracks; Tab.LIBRARY -> Route.Library; Tab.SEARCH -> Route.Search; Tab.SETTINGS -> Route.Settings
}

/** Library rescan progress for Settings > Library. */
data class ScanState(val running: Boolean, val done: Int, val total: Int, val found: Int? = null)

data class ActionTarget(val track: Track, val playlistId: Long? = null, val playlistIndex: Int? = null)

sealed interface DialogState {
    data class CreatePlaylist(val addTrack: Track? = null, val addTracks: List<Track> = emptyList()) : DialogState
    data class Confirm(val title: String, val body: String, val action: String, val onConfirm: () -> Unit) : DialogState
    data class RenamePlaylist(val id: Long, val name: String) : DialogState
    data class DeletePlaylist(val id: Long, val name: String) : DialogState
}

class NanaViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as NanaApplication).container
    private val repo = c.repository

    val prefs: StateFlow<Prefs?> = c.prefs.flow.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _access = MutableStateFlow(MusicAccess.NOT_ASKED)
    val access: StateFlow<MusicAccess> = _access
    private var scannedThisSession = false
    val permission: String get() = c.scanner.permission

    val library: StateFlow<LibraryState> = combine(
        repo.userTracks, repo.likes, repo.playlists, repo.stats,
        c.prefs.flow.map { it.showDemo to it.library }.distinctUntilChanged(),
    ) { user, likes, pl, stats, (showDemo, lp) ->
        val filter = lp.filter
        val visible = user.filter { it.passes(filter) }
        val device = user.filter { it.source == TrackSource.DEVICE }
        val demo = if (showDemo) repo.demoTracks else emptyList()
        val byId = (visible + demo).associateBy { it.id }
        val playlists = pl.first.map { p -> Playlist(p.id, p.name, pl.second[p.id].orEmpty().mapNotNull { byId[it.trackId] }, p.updatedAt) }
        LibraryState(
            true, visible, demo, likes.filter { byId.containsKey(it) }, playlists, stats, lp.separators,
            folders = device.groupingBy { it.folder }.eachCount(), volumes = device.groupingBy { it.volume }.eachCount(),
            hiddenCount = user.size - visible.size,
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, LibraryState())

    val sleepTimer: app.Nana.playback.SleepTimer get() = c.sleepTimer
    val effectsCaps: StateFlow<app.Nana.playback.EffectsCaps?> get() = c.effects.caps
    val audioSessionId: StateFlow<Int> get() = c.effects.sessionId
    private val _scan = MutableStateFlow<ScanState?>(null)
    val scan: StateFlow<ScanState?> = _scan
    fun volumeLabel(v: String): String = c.scanner.volumeLabel(v)
    fun mountedVolumes(): List<String> = c.scanner.volumes()

    val player: StateFlow<PlayerUiState> = c.player.state
    val position: StateFlow<Long> = c.player.position
    val clock: StateFlow<app.Nana.playback.PlaybackAnchor> = c.player.clock

    // ---- listening activity and audio quality ----
    val homeListening: StateFlow<app.Nana.ui.listening.HomeListening?> = homeListening(c.listening, c.prefs.flow.map { it.listening }.distinctUntilChanged())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val listeningRepo get() = c.listening
    val audioPath: StateFlow<app.Nana.audio.AudioPathState> get() = c.audioPath.state
    val audioInfos: StateFlow<Map<String, app.Nana.audio.AudioInfo>> get() = c.audioInfo.all
    val audioScan: StateFlow<Pair<Int, Int>?> get() = c.audioInfo.scanning
    suspend fun audioInfo(t: Track): app.Nana.audio.AudioInfo = c.audioInfo.load(t)
    var audioFilter by mutableStateOf(AudioFilter())
    /** The signal path of the playing song, or the details of any song from its menu. */
    var audioPathOpen by mutableStateOf(false)
    var audioInfoTrack by mutableStateOf<Track?>(null)
    var shareListening by mutableStateOf<app.Nana.ui.listening.ListeningUi?>(null)

    fun updateAudio(f: (AudioPrefs) -> AudioPrefs) = viewModelScope.launch { c.prefs.setAudio(f(c.prefs.current().audio)) }
    fun updateListening(f: (ListeningPrefs) -> ListeningPrefs) = viewModelScope.launch { c.prefs.setListening(f(c.prefs.current().listening)) }
    fun keepHistory(days: Int) = viewModelScope.launch { c.prefs.setListening(c.prefs.current().listening.copy(keepDays = days)); c.listening.trim(days) }
    fun exportListening(ctx: android.content.Context) = viewModelScope.launch { app.Nana.ui.listening.ReportPicture.shareHistory(ctx, c.listening) }
    fun clearListening() = viewModelScope.launch { c.listening.clear(); notify(str(R.string.la_cleared)) }

    private val _notice = MutableStateFlow<Notice?>(null)
    val notice: StateFlow<Notice?> = _notice

    // UI state that survives configuration changes.
    val stack = mutableStateListOf<Route>(Route.Home)
    var homeChip by mutableIntStateOf(0)
    var libraryChip by mutableIntStateOf(0)
    var nowPlayingOpen by mutableStateOf(false)
    var queueOpen by mutableStateOf(false)
    var lyricsOpen by mutableStateOf(false)
    /** Set by the widget: open Now Playing as soon as a track is loaded (the player may still be connecting). */
    var pendingNowPlaying by mutableStateOf(false)
        private set
    fun requestNowPlaying() { pendingNowPlaying = true }
    fun consumeNowPlayingRequest() { pendingNowPlaying = false }
    var actionTarget by mutableStateOf<ActionTarget?>(null)
    var pickerTrack by mutableStateOf<Track?>(null)
    /** Multi-select "Add to playlist" from the Tracks tab. */
    var pickerTracks by mutableStateOf<List<Track>>(emptyList())
    var sleepOpen by mutableStateOf(false)
    /** Nana Party sheet (Now Playing overflow, or the party indicator). */
    var partyOpen by mutableStateOf(false)
    var dialog by mutableStateOf<DialogState?>(null)
    var searchQuery by mutableStateOf("")
    var searchAutoFocus by mutableStateOf(false)
    var editingPlaylist by mutableStateOf<Long?>(null)
    private var lyricsTarget: Track? = null

    init {
        watchPartyAccount()
        // Reads new and changed files in the background, a few seconds after the library is there.
        viewModelScope.launch { library.filter { it.loaded }.map { it.allTracks }.distinctUntilChanged { a, b -> a.size == b.size && a.map { t -> t.id to t.dateModified } == b.map { t -> t.id to t.dateModified } }.flowOn(Dispatchers.Default).collect { c.audioInfo.scan(it) } }
        viewModelScope.launch { runCatching { c.listening.trim(c.prefs.current().listening.keepDays) } }
        viewModelScope.launch {
            c.playbackNotices.filterNotNull().collect { n ->
                notify(getApplication<Application>().getString(if (n.skipped) R.string.error_skipped else R.string.error_stopped, n.title))
                c.playbackNotices.value = null
            }
        }
    }

    private fun str(id: Int, vararg args: Any) = getApplication<Application>().getString(id, *args)
    fun notify(text: String) { _notice.value = Notice(text) }
    fun dismissNotice() { _notice.value = null }

    // ---- connection & access ----
    fun connectPlayer() = c.player.connect()
    fun disconnectPlayer() = c.player.release()

    fun setAccess(a: MusicAccess) {
        _access.value = a
        if (a == MusicAccess.GRANTED && !scannedThisSession) rescan()
    }

    fun rescan(manual: Boolean = false) {
        scannedThisSession = true
        if (_scan.value?.running == true) return
        viewModelScope.launch {
            if (manual) _scan.value = ScanState(true, 0, 0)
            val found = runCatching {
                val list = c.scanner.scan { done, total -> if (manual) _scan.value = ScanState(true, done, total) }
                repo.replaceDeviceTracks(list)
                list.size
            }.getOrNull()
            app.Nana.diag.NanaLog.d("scan", "scan finished: ${found ?: "failed"} songs")
            c.lyrics.invalidate()
            _scan.value = if (manual) ScanState(false, found ?: 0, found ?: 0, found) else null
        }
    }

    fun onPermissionResult() = viewModelScope.launch { c.prefs.finishOnboarding(permissionAsked = true) }
    fun finishOnboarding() = viewModelScope.launch { c.prefs.finishOnboarding(permissionAsked = false) }

    fun importFiles(uris: List<Uri>) = viewModelScope.launch {
        val r = c.importer.read(uris)
        repo.addImported(r.added)
        c.prefs.finishOnboarding(permissionAsked = false)
        notify(if (r.failed == 0) str(R.string.import_result, r.added.size, uris.size) else str(R.string.import_failed, r.failed))
    }

    fun requestLyricsFor(track: Track) { lyricsTarget = track }
    fun attachLyrics(uri: Uri) {
        val t = lyricsTarget ?: return
        viewModelScope.launch {
            runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            repo.attachLyrics(t.id, uri.toString())
            notify(str(R.string.lyrics_attached))
        }
    }

    suspend fun loadLyrics(track: Track): Lyrics? = c.lyrics.load(track, prefs.value?.lyrics?.folderUri)

    fun trackFor(id: String): Track? = library.value.byId[id] ?: repo.demoTrack(id)

    fun currentTrack(lib: LibraryState, p: PlayerUiState): Track? {
        val id = p.currentId ?: return null
        lib.byId[id]?.let { return it }
        repo.demoTrack(id)?.let { return it }
        val q = p.queue.getOrNull(p.currentIndex) ?: return null
        return Track(id, "", q.title.ifBlank { str(R.string.unknown_track) }, q.artist, "", "", p.durationMs, TrackSource.IMPORTED, 0, null)
    }

    // ---- Nana Party ----
    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    val party: app.Nana.party.PartyCoordinator get() = c.party
    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    val partyState: StateFlow<app.Nana.party.PartyUiState> get() = c.party.state
    /** Songs the host may share: real MP3 / M4A files on this phone (never demo tracks). */
    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    fun shareableTracks(lib: LibraryState): List<Track> = lib.userTracks.filter(c.party::isShareable)
    fun partyDisplayName(): String = profileUi.value.name

    /** Signing out ends an online party (Local needs no account). */
    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    private fun watchPartyAccount() = viewModelScope.launch { c.auth.state.collect { if (it is AuthState.SignedOut) c.party.onSignedOut() } }

    // ---- playback ----
    fun playList(tracks: List<Track>, index: Int) = c.player.playTracks(tracks, index)
    fun playShuffled(tracks: List<Track>) = c.player.playTracks(tracks, 0, shuffle = true)
    fun togglePlay() = c.player.togglePlay()
    fun next() = c.player.next()
    /** Committed track swipe (Now Playing cover, mini-player). */
    fun skipItem(forward: Boolean) = c.player.skipItem(forward)

    /** The library track at a queue position (used for the swipe neighbours). */
    fun queueTrack(lib: LibraryState, p: PlayerUiState, index: Int): Track? {
        val q = p.queue.getOrNull(index) ?: return null
        return lib.byId[q.mediaId] ?: repo.demoTrack(q.mediaId)
            ?: Track(q.mediaId, "", q.title.ifBlank { str(R.string.unknown_track) }, q.artist, "", "", 0, TrackSource.IMPORTED, 0, null)
    }
    fun previous() = c.player.previous()
    fun seek(ms: Long) = c.player.seekTo(ms)
    fun toggleShuffle() = c.player.toggleShuffle()
    fun cycleRepeat() = c.player.cycleRepeat()
    fun playNext(t: Track) { c.player.playNext(t); notify(str(R.string.queued_next, t.title)) }
    fun addToQueue(t: Track) { c.player.addToQueue(t); notify(str(R.string.queued, t.title)) }
    fun moveQueue(from: Int, to: Int) = c.player.move(from, to)
    fun removeFromQueue(i: Int) = c.player.remove(i)
    fun skipTo(i: Int) = c.player.skipTo(i)

    fun toggleLike(t: Track, announce: Boolean = false) = viewModelScope.launch {
        val liked = repo.toggleLike(t.id)
        if (announce) notify(str(if (liked) R.string.liked_toast else R.string.unliked_toast))
    }

    // ---- playlists ----
    fun createPlaylist(name: String, add: Track?, addMany: List<Track> = emptyList()) = viewModelScope.launch {
        val id = repo.createPlaylist(name, listOfNotNull(add?.id) + addMany.map { it.id })
        if (add != null || addMany.isNotEmpty()) notify(str(R.string.added_to_playlist, name.trim()))
        else push(Route.PlaylistDetail(id))
    }
    fun renamePlaylist(id: Long, name: String) = viewModelScope.launch { repo.renamePlaylist(id, name) }
    fun deletePlaylist(id: Long) = viewModelScope.launch {
        repo.deletePlaylist(id)
        if (stack.lastOrNull() == Route.PlaylistDetail(id)) back()
    }
    fun addToPlaylist(p: Playlist, t: Track) = viewModelScope.launch { repo.addToPlaylist(p.id, t.id); notify(str(R.string.added_to_playlist, p.name)) }
    fun movePlaylistTrack(id: Long, from: Int, to: Int) = viewModelScope.launch {
        val ids = repo.playlistTrackIds(id).toMutableList()
        if (from !in ids.indices || to !in ids.indices) return@launch
        ids.add(to, ids.removeAt(from))
        repo.setPlaylistOrder(id, ids)
    }
    fun removePlaylistTrack(id: Long, index: Int) = viewModelScope.launch {
        val ids = repo.playlistTrackIds(id).toMutableList()
        if (index in ids.indices) { ids.removeAt(index); repo.setPlaylistOrder(id, ids) }
    }
    fun removeImported(t: Track) = viewModelScope.launch { repo.removeTrack(t.id) }

    // ---- prefs ----
    fun setName(v: String) = viewModelScope.launch { c.prefs.setName(v) }
    fun setShowDemo(v: Boolean) = viewModelScope.launch { c.prefs.setShowDemo(v) }
    fun setReduceMotion(v: Boolean) = viewModelScope.launch { c.prefs.setReduceMotion(v) }
    fun setGlass(v: Boolean) = viewModelScope.launch { c.prefs.setGlassBlur(v) }
    fun setSort(v: SortOrder) = viewModelScope.launch { c.prefs.setSort(v) }
    fun setAccent(v: app.Nana.ui.theme.AccentPreset, hue: Float? = null) = viewModelScope.launch { c.prefs.setAccent(v, hue) }
    fun setBackground(v: app.Nana.ui.theme.BackgroundStyle) = viewModelScope.launch { c.prefs.setBackground(v) }
    fun setMaterialYou(v: Boolean) = viewModelScope.launch { c.prefs.setMaterialYou(v) }
    fun setPlayerBackground(v: PlayerBackground) = viewModelScope.launch { c.prefs.setPlayerBackground(v) }
    fun updatePlayback(f: (PlaybackPrefs) -> PlaybackPrefs) = viewModelScope.launch { c.prefs.setPlayback(f(c.prefs.current().playback)) }
    fun updateEq(f: (EqPrefs) -> EqPrefs) = viewModelScope.launch { c.prefs.setEq(f(c.prefs.current().eq)) }
    fun updateLibrary(f: (LibraryPrefs) -> LibraryPrefs) = viewModelScope.launch { c.prefs.setLibrary(f(c.prefs.current().library)) }
    fun updateLyrics(f: (LyricsPrefs) -> LyricsPrefs) = viewModelScope.launch { c.prefs.setLyrics(f(c.prefs.current().lyrics)); c.lyrics.invalidate() }
    fun setNotificationActions(v: Set<NotificationAction>) = viewModelScope.launch { c.prefs.setNotificationActions(v) }
    fun setCrashLog(v: Boolean) = viewModelScope.launch { c.prefs.setCrashLog(v) }
    fun setDebugLog(v: Boolean) = viewModelScope.launch { c.prefs.setDebugLog(v) }
    fun setTracksSort(s: TrackSort, asc: Boolean) = viewModelScope.launch { c.prefs.setTracksSort(s, asc) }

    fun setLyricsFolder(uri: Uri) = viewModelScope.launch {
        runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        c.prefs.setLyrics(c.prefs.current().lyrics.copy(folderUri = uri.toString()))
        c.lyrics.invalidate()
        notify(str(R.string.lyrics_folder_set))
    }

    // ---- backup and data ----
    fun exportBackup(uri: Uri) = viewModelScope.launch {
        val r = runCatching { app.Nana.data.Backup(getApplication(), repo, c.prefs).export(uri) }
        notify(r.fold({ str(R.string.backup_exported, it.playlists, it.likes) }, { str(R.string.backup_failed) }))
    }
    fun importBackup(uri: Uri) = viewModelScope.launch {
        val r = runCatching { app.Nana.data.Backup(getApplication(), repo, c.prefs).import(uri) }
        notify(r.fold({ str(R.string.backup_imported, it.playlists, it.likes, it.missing) }, { str(R.string.backup_failed) }))
    }
    fun clearPlayHistory() = viewModelScope.launch { repo.clearPlayHistory(); notify(str(R.string.history_cleared)) }
    fun clearArtworkCache() = viewModelScope.launch {
        val loader = coil.Coil.imageLoader(getApplication())
        loader.memoryCache?.clear()
        kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { loader.diskCache?.clear() } }
        AccentCache.clear(); app.Nana.ui.GradientCache.clear()
        notify(str(R.string.artwork_cache_cleared))
    }
    fun clearLogs() = viewModelScope.launch(Dispatchers.IO) { app.Nana.diag.NanaLog.clear(); kotlinx.coroutines.withContext(Dispatchers.Main) { notify(str(R.string.logs_cleared)) } }

    // ---- home-screen widgets ----
    val widgetSettings: StateFlow<WidgetSettings> = WidgetStore.settings(getApplication())
        .stateIn(viewModelScope, SharingStarted.Eagerly, WidgetSettings())

    fun updateWidgets(f: (WidgetSettings) -> WidgetSettings) = viewModelScope.launch {
        val ctx = getApplication<Application>()
        WidgetStore.writeSettings(ctx, f(widgetSettings.value))
        WidgetRender.updateAll(ctx)
    }

    /** Settings › Widgets › Diagnostics: re-render every widget now (off the main thread). */
    fun refreshWidgets() = viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
        val ctx = getApplication<Application>()
        WidgetStore.read(ctx)   // warms the store
        WidgetDiagnostics.note(ctx, "manual refresh")
        WidgetRender.updateAll(ctx)
        notify(str(R.string.widget_diag_refreshed))
        widgetDiagVersion++
    }
    var widgetDiagVersion by mutableIntStateOf(0)

    fun resetWidgets() = updateWidgets { WidgetSettings() }

    // ---- multi-select (Tracks) ----
    fun playNextAll(ts: List<Track>) { ts.asReversed().forEach { c.player.playNext(it) }; notify(str(R.string.queued_next_many, ts.size)) }
    fun addToQueueAll(ts: List<Track>) { ts.forEach { c.player.addToQueue(it) }; notify(str(R.string.queued_many, ts.size)) }
    fun likeAll(ts: List<Track>) = viewModelScope.launch {
        val liked = library.value.likedSet
        ts.filter { it.id !in liked }.forEach { repo.toggleLike(it.id) }
        notify(str(R.string.liked_many, ts.size))
    }
    fun addAllToPlaylist(p: Playlist, ts: List<Track>) = viewModelScope.launch {
        ts.forEach { repo.addToPlaylist(p.id, it.id) }; notify(str(R.string.added_to_playlist, p.name))
    }
    fun setPerfOverlay(v: Boolean) = viewModelScope.launch { c.prefs.setPerfOverlay(v) }

    // ---- navigation ----
    val activeTab: Tab
        get() = when (stack.lastOrNull { it == Route.Home || it == Route.Tracks || it == Route.Library || it == Route.Search || it == Route.Settings }) {
            Route.Tracks -> Tab.TRACKS; Route.Library -> Tab.LIBRARY; Route.Search -> Tab.SEARCH; Route.Settings -> Tab.SETTINGS; else -> Tab.HOME
        }

    // ---- profile and optional Google sign-in ----
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val profileUi: StateFlow<ProfileUi> = c.auth.state.flatMapLatest { a ->
        val scope = ProfileStore.scopeFor((a as? AuthState.SignedIn)?.uid)
        combine(c.profiles.profile(scope), prefs.filterNotNull()) { rec, p -> ProfileUi.of(a, rec, p.userName) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ProfileUi())

    /** A decoded, upright photo waiting for the user's crop. */
    var cropSource by mutableStateOf<android.graphics.Bitmap?>(null)
        private set
    /** A just-cropped photo not yet committed by the picker's Save. */
    var pendingPhoto by mutableStateOf<String?>(null)
        private set

    fun setProfileName(name: String) = viewModelScope.launch {
        val ui = profileUi.value
        if (ui.signedIn == null) setName(name) else c.profiles.setName(ui.scope, name.ifBlank { null })
    }

    /** Commits the picker's choice atomically; a replaced private photo is deleted after the switch. */
    fun saveAvatar(choice: AvatarChoice?) = viewModelScope.launch {
        val ui = profileUi.value
        val old = c.profiles.setAvatar(ui.scope, choice)
        if (old is AvatarChoice.Photo && old != choice) ProfilePhotos.delete(getApplication(), old.file)
        pendingPhoto = null
    }

    fun importProfilePhoto(uri: android.net.Uri) = viewModelScope.launch {
        val bmp = ProfilePhotos.load(getApplication(), uri)
        if (bmp == null) notify(str(R.string.profile_photo_failed)) else cropSource = bmp
    }

    fun saveCrop(rect: android.graphics.RectF) = viewModelScope.launch {
        val src = cropSource ?: return@launch
        val name = ProfilePhotos.save(getApplication(), profileUi.value.scope, src, rect)
        if (name == null) notify(str(R.string.profile_photo_save_failed)) else { pendingPhoto?.let { ProfilePhotos.delete(getApplication(), it) }; pendingPhoto = name }
        cropSource = null
    }

    fun cancelCrop() { cropSource = null }
    fun discardPendingPhoto(name: String) { ProfilePhotos.delete(getApplication(), name); if (pendingPhoto == name) pendingPhoto = null }

    fun signIn(activity: android.content.Context) = viewModelScope.launch {
        when (val r = c.auth.signIn(activity)) {
            AuthResult.Success -> notify(str(R.string.profile_auth_signed_in, profileUi.value.signedIn?.name ?: profileUi.value.name))
            AuthResult.Cancelled -> Unit
            is AuthResult.Failed -> notify(str(when (r.kind) {
                AuthResult.Kind.NOT_CONFIGURED -> R.string.profile_auth_unconfigured
                AuthResult.Kind.OFFLINE -> R.string.profile_auth_offline
                AuthResult.Kind.NO_ACCOUNT -> R.string.profile_auth_no_account
                else -> R.string.profile_auth_failed
            }))
        }
    }

    fun signOut(context: android.content.Context) = viewModelScope.launch { c.auth.signOut(context); notify(str(R.string.profile_auth_signed_out)) }

    /** Signs out (clearing Credential Manager's state) and shows the account chooser again. */
    fun switchAccount(activity: android.content.Context) = viewModelScope.launch { c.auth.signOut(activity); signIn(activity) }

    /** True while something covers the main screens (Now Playing, sheets, dialogs): the tab pager doesn't page then. */
    val overlayOpen: Boolean
        get() = nowPlayingOpen || queueOpen || lyricsOpen || actionTarget != null || dialog != null || sleepOpen || partyOpen || pickerTrack != null || pickerTracks.isNotEmpty() || audioPathOpen || audioInfoTrack != null || shareListening != null

    /** Sheets and dialogs over the player keep their own gestures. */
    val canDragPlayer: Boolean
        get() = actionTarget == null && dialog == null && !sleepOpen && !partyOpen && pickerTrack == null && pickerTracks.isEmpty() && !audioPathOpen && audioInfoTrack == null

    fun selectTab(t: Tab) {
        editingPlaylist = null
        searchAutoFocus = false
        stack.clear(); stack.add(t.route())
    }
    fun push(r: Route) { if (stack.lastOrNull() != r) stack.add(r) }
    fun openLibrary(chip: Int) { libraryChip = chip; push(Route.Library) }
    fun openSearch() { searchAutoFocus = true; selectTab(Tab.SEARCH); searchAutoFocus = true }
    fun back(): Boolean {
        editingPlaylist = null
        if (stack.size > 1) { stack.removeAt(stack.lastIndex); return true }
        if (stack.lastOrNull() != Route.Home) { selectTab(Tab.HOME); return true }
        return false
    }
}
