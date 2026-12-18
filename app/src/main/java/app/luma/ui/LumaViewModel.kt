package app.luma.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.luma.LumaApplication
import app.luma.R
import app.luma.data.*
import app.luma.playback.PlayerUiState
import app.luma.ui.components.Notice
import app.luma.ui.components.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

sealed interface Route {
    data object Home : Route
    data object Library : Route
    data object Search : Route
    data object Settings : Route
    data class AlbumDetail(val key: String) : Route
    data class ArtistDetail(val name: String) : Route
    data class PlaylistDetail(val id: Long) : Route
    data class CollectionDetail(val kind: FeatureKind) : Route
}

fun Tab.route(): Route = when (this) { Tab.HOME -> Route.Home; Tab.LIBRARY -> Route.Library; Tab.SEARCH -> Route.Search; Tab.SETTINGS -> Route.Settings }

data class ActionTarget(val track: Track, val playlistId: Long? = null, val playlistIndex: Int? = null)

sealed interface DialogState {
    data class CreatePlaylist(val addTrack: Track? = null) : DialogState
    data class RenamePlaylist(val id: Long, val name: String) : DialogState
    data class DeletePlaylist(val id: Long, val name: String) : DialogState
}

class LumaViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as LumaApplication).container
    private val repo = c.repository

    val prefs: StateFlow<Prefs?> = c.prefs.flow.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _access = MutableStateFlow(MusicAccess.NOT_ASKED)
    val access: StateFlow<MusicAccess> = _access
    private var scannedThisSession = false
    val permission: String get() = c.scanner.permission

    val library: StateFlow<LibraryState> = combine(
        repo.userTracks, repo.likes, repo.playlists, repo.stats,
        c.prefs.flow.map { it.showDemo }.distinctUntilChanged(),
    ) { user, likes, pl, stats, showDemo ->
        val demo = if (showDemo) repo.demoTracks else emptyList()
        val byId = (user + demo).associateBy { it.id }
        val playlists = pl.first.map { p -> Playlist(p.id, p.name, pl.second[p.id].orEmpty().mapNotNull { byId[it.trackId] }, p.updatedAt) }
        LibraryState(true, user, demo, likes.filter { byId.containsKey(it) }, playlists, stats)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, LibraryState())

    val player: StateFlow<PlayerUiState> = c.player.state
    val position: StateFlow<Long> = c.player.position

    private val _notice = MutableStateFlow<Notice?>(null)
    val notice: StateFlow<Notice?> = _notice

    // UI state that survives configuration changes.
    val stack = mutableStateListOf<Route>(Route.Home)
    var homeChip by mutableIntStateOf(0)
    var libraryChip by mutableIntStateOf(0)
    var nowPlayingOpen by mutableStateOf(false)
    var queueOpen by mutableStateOf(false)
    var lyricsOpen by mutableStateOf(false)
    var actionTarget by mutableStateOf<ActionTarget?>(null)
    var pickerTrack by mutableStateOf<Track?>(null)
    var dialog by mutableStateOf<DialogState?>(null)
    var searchQuery by mutableStateOf("")
    var searchAutoFocus by mutableStateOf(false)
    var editingPlaylist by mutableStateOf<Long?>(null)
    private var lyricsTarget: Track? = null

    init {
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

    fun rescan() {
        scannedThisSession = true
        viewModelScope.launch {
            runCatching { repo.replaceDeviceTracks(c.scanner.scan()) }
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

    suspend fun loadLyrics(track: Track): Lyrics? = c.lyrics.load(track)

    fun trackFor(id: String): Track? = library.value.byId[id] ?: repo.demoTrack(id)

    fun currentTrack(lib: LibraryState, p: PlayerUiState): Track? {
        val id = p.currentId ?: return null
        lib.byId[id]?.let { return it }
        repo.demoTrack(id)?.let { return it }
        val q = p.queue.getOrNull(p.currentIndex) ?: return null
        return Track(id, "", q.title.ifBlank { str(R.string.unknown_track) }, q.artist, "", "", p.durationMs, TrackSource.IMPORTED, 0, null)
    }

    // ---- playback ----
    fun playList(tracks: List<Track>, index: Int) = c.player.playTracks(tracks, index)
    fun playShuffled(tracks: List<Track>) = c.player.playTracks(tracks, 0, shuffle = true)
    fun togglePlay() = c.player.togglePlay()
    fun next() = c.player.next()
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
    fun createPlaylist(name: String, add: Track?) = viewModelScope.launch {
        val id = repo.createPlaylist(name, listOfNotNull(add?.id))
        if (add != null) notify(str(R.string.added_to_playlist, name.trim()))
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
    fun setAccent(v: app.luma.ui.theme.AccentPreset, hue: Float? = null) = viewModelScope.launch { c.prefs.setAccent(v, hue) }
    fun setBackground(v: app.luma.ui.theme.BackgroundStyle) = viewModelScope.launch { c.prefs.setBackground(v) }
    fun setTintPlayer(v: Boolean) = viewModelScope.launch { c.prefs.setTintPlayer(v) }
    fun setPerfOverlay(v: Boolean) = viewModelScope.launch { c.prefs.setPerfOverlay(v) }

    // ---- navigation ----
    val activeTab: Tab
        get() = when (stack.lastOrNull { it == Route.Home || it == Route.Library || it == Route.Search || it == Route.Settings }) {
            Route.Library -> Tab.LIBRARY; Route.Search -> Tab.SEARCH; Route.Settings -> Tab.SETTINGS; else -> Tab.HOME
        }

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
