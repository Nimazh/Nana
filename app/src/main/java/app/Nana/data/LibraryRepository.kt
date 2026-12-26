package app.Nana.data

import android.content.Context
import app.Nana.data.db.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

data class SavedQueue(val ids: List<String>, val index: Int, val positionMs: Long, val shuffle: Boolean, val repeatMode: Int)

/** Single owner of library data: demo catalogue (in code) + Room (device, imported, likes, playlists, queue). */
class LibraryRepository(context: Context, private val dao: LibraryDao) {
    val demoTracks: List<Track> = DemoLibrary.tracks(context)
    private val demoById = demoTracks.associateBy { it.id }

    val userTracks: Flow<List<Track>> = combine(dao.observeTracks(), dao.observeLyrics()) { tracks, lyrics ->
        val lyricMap = lyrics.associate { it.trackId to it.uri }
        tracks.map { it.toTrack(lyricMap[it.id]) }
    }
    val likes: Flow<List<String>> = dao.observeLikes()
    val stats: Flow<Map<String, PlayStat>> = dao.observeStats().map { list ->
        list.associate { it.trackId to PlayStat(it.playCount, it.lastPlayedAt) }
    }
    val playlists: Flow<Pair<List<PlaylistEntity>, Map<Long, List<PlaylistTrackEntity>>>> =
        combine(dao.observePlaylists(), dao.observePlaylistTracks()) { ps, es -> ps to es.groupBy { it.playlistId } }

    fun demoTrack(id: String): Track? = demoById[id]

    suspend fun findTracks(ids: List<String>): List<Track> {
        val dbIds = ids.filter { !it.startsWith(DemoLibrary.PREFIX) }.distinct()
        val fromDb = dbIds.chunked(500).flatMap { dao.tracksByIds(it) }.map { it.toTrack(null) }
        val map = fromDb.associateBy { it.id } + demoById
        return ids.mapNotNull { map[it] }
    }

    /** Idempotent like/unlike (widgets send the state they showed, never a blind toggle). */
    suspend fun setLike(id: String, liked: Boolean) {
        val now = dao.likeCount(id) > 0
        if (liked && !now) dao.like(LikeEntity(id, now())) else if (!liked && now) dao.unlike(id)
    }

    // Party items (party:<id>) are session-scoped streams, not library tracks: never liked, counted or saved.
    suspend fun toggleLike(id: String): Boolean {
        if (app.Nana.party.PartyIds.isParty(id)) return false
        return if (dao.likeCount(id) > 0) { dao.unlike(id); false } else { dao.like(LikeEntity(id, now())); true }
    }

    suspend fun createPlaylist(name: String, trackIds: List<String> = emptyList()): Long {
        val t = now()
        val id = dao.insertPlaylist(PlaylistEntity(name = name.trim(), createdAt = t, updatedAt = t))
        val ids = trackIds.filterNot(app.Nana.party.PartyIds::isParty)
        if (ids.isNotEmpty()) dao.setPlaylistTracks(id, ids, t)
        return id
    }
    suspend fun renamePlaylist(id: Long, name: String) = dao.renamePlaylist(id, name.trim(), now())
    suspend fun deletePlaylist(id: Long) = dao.deletePlaylist(id)
    suspend fun addToPlaylist(id: Long, trackId: String) {
        if (app.Nana.party.PartyIds.isParty(trackId)) return
        dao.insertEntries(listOf(PlaylistTrackEntity(playlistId = id, trackId = trackId, position = dao.maxPosition(id) + 1)))
        dao.touchPlaylist(id, now())
    }
    suspend fun playlistTrackIds(id: Long): List<String> = dao.playlistTrackIds(id)
    suspend fun setPlaylistOrder(id: Long, ids: List<String>) = dao.setPlaylistTracks(id, ids, now())

    suspend fun recordPlay(id: String) { if (!app.Nana.party.PartyIds.isParty(id)) dao.recordPlay(id, now()) }
    suspend fun playCount(id: String): Int = dao.stat(id)?.playCount ?: 0
    suspend fun clearPlayHistory() = dao.clearStats()

    // ---- backup ----
    suspend fun likesForBackup(): List<String> = dao.allLikes().sortedBy { it.likedAt }.map { it.trackId }
    suspend fun playlistsForBackup(): List<Pair<String, List<String>>> =
        dao.allPlaylists().sortedBy { it.createdAt }.map { it.name to dao.playlistTrackIds(it.id) }
    suspend fun tracksForMatching(): List<Track> = dao.allTracks().map { it.toTrack(null) } + demoTracks
    suspend fun setLiked(id: String) { if (dao.likeCount(id) == 0) dao.like(LikeEntity(id, now())) }
    suspend fun playlistNames(): Set<String> = dao.allPlaylists().map { it.name }.toSet()

    suspend fun saveQueue(ids: List<String>, index: Int, positionMs: Long, shuffle: Boolean, repeatMode: Int) {
        // Defence in depth: a party item must never become part of the saved personal queue.
        if (ids.any(app.Nana.party.PartyIds::isParty)) return
        dao.saveQueue(ids.mapIndexed { i, t -> QueueItemEntity(i, t) }, PlaybackStateEntity(0, index, positionMs, shuffle, repeatMode, now()))
    }

    /** Cheap save for skips, seeks and periodic position updates when the queue itself is unchanged. */
    suspend fun savePlaybackState(index: Int, positionMs: Long, shuffle: Boolean, repeatMode: Int) =
        dao.putPlaybackState(PlaybackStateEntity(0, index, positionMs, shuffle, repeatMode, now()))

    suspend fun loadQueue(): SavedQueue? {
        val items = dao.queue()
        val st = dao.playbackState() ?: return null
        if (items.isEmpty()) return null
        return SavedQueue(items.map { it.trackId }, st.currentIndex, st.positionMs, st.shuffle, st.repeatMode)
    }

    suspend fun attachLyrics(trackId: String, uri: String) = dao.putLyrics(LyricsEntity(trackId, uri))

    /** Mirrors the latest MediaStore scan: new and changed files are upserted, vanished ones removed. */
    suspend fun replaceDeviceTracks(scanned: List<TrackEntity>) {
        val keep = scanned.mapTo(HashSet()) { it.id }
        dao.idsFor("device").filter { it !in keep }.chunked(500).forEach { dao.deleteTracks(it) }
        scanned.chunked(500).forEach { dao.upsertTracks(it) }
    }
    suspend fun addImported(items: List<TrackEntity>) { if (items.isNotEmpty()) dao.upsertTracks(items) }
    suspend fun removeTrack(id: String) = dao.deleteTracks(listOf(id))

    private fun now() = System.currentTimeMillis()
}

fun TrackEntity.toTrack(lyricsUri: String?): Track = Track(
    id = id, uri = uri, title = title, artist = artist, album = album, albumKey = albumKey,
    durationMs = durationMs,
    source = if (source == "device") TrackSource.DEVICE else TrackSource.IMPORTED,
    dateAdded = dateAdded, art = Art.Audio(uri), lyricsUri = lyricsUri,
    fileName = displayName, folder = folder, volume = volume, year = year, trackNumber = trackNumber, dateModified = dateModified,
)
