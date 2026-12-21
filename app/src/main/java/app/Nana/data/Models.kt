package app.Nana.data

import androidx.annotation.DrawableRes

enum class TrackSource { DEMO, DEVICE, IMPORTED }

/** Where a cover comes from. A missing cover is `null` and renders the neutral fallback. */
sealed interface Art {
    data class Res(@DrawableRes val id: Int) : Art
    /** Embedded picture or MediaStore thumbnail of an audio file, loaded by AudioArtFetcher. */
    data class Audio(val uri: String) : Art
}

data class Track(
    val id: String,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumKey: String,
    val durationMs: Long,
    val source: TrackSource,
    val dateAdded: Long,
    val art: Art?,
    val artworkUri: String? = null,
    val accent: Long? = null,
    val lyricsAsset: String? = null,
    val lyricsUri: String? = null,
    /** File name as stored (e.g. "Song.mp3"); used for the File name sort and matching a same-named .lrc. */
    val fileName: String? = null,
    /** Folder relative to its storage volume, e.g. "Music/Albums/" (MediaStore RELATIVE_PATH). Empty if unknown. */
    val folder: String = "",
    /** MediaStore volume name, e.g. "external_primary" or an SD card id. Empty for imported and demo tracks. */
    val volume: String = "",
    val year: Int = 0,
    val trackNumber: Int = 0,
    val dateModified: Long = 0,
) {
    val isDemo: Boolean get() = source == TrackSource.DEMO
}

data class Album(val key: String, val title: String, val artist: String, val tracks: List<Track>, val art: Art?) {
    val isDemo: Boolean get() = tracks.firstOrNull()?.isDemo == true
}

data class Artist(val name: String, val tracks: List<Track>, val albumCount: Int, val art: Art?) {
    val isDemo: Boolean get() = tracks.firstOrNull()?.isDemo == true
}

data class Playlist(val id: Long, val name: String, val tracks: List<Track>, val updatedAt: Long) {
    val art: Art? get() = tracks.firstNotNullOfOrNull { it.art }
}

data class PlayStat(val playCount: Int, val lastPlayedAt: Long)

enum class SortOrder { TITLE, ARTIST, RECENT, DURATION }

enum class MusicAccess { GRANTED, NOT_ASKED, DENIED, DENIED_PERMANENTLY }

enum class FeatureKind { RECENT, REPEAT, REDISCOVER }

data class Feature(val kind: FeatureKind, val tracks: List<Track>, val art: Art?, val demo: Boolean)

fun albumsOf(tracks: List<Track>): List<Album> = tracks.groupBy { it.albumKey }.map { (key, ts) ->
    val artists = ts.map { it.artist }.distinct()
    Album(key, ts.first().album, if (artists.size == 1) artists[0] else ts.first().artist, ts, ts.firstNotNullOfOrNull { it.art })
}.sortedBy { it.title.lowercase() }

/** Artists, with multi-artist credits split by the user's separators (a track then appears under each artist). */
fun artistsOf(tracks: List<Track>, separators: Set<String> = emptySet()): List<Artist> {
    val groups = LinkedHashMap<String, MutableList<Track>>()
    for (t in tracks) for (name in splitArtists(t.artist, separators)) groups.getOrPut(name) { mutableListOf() } += t
    return groups.map { (name, ts) -> Artist(name, ts, ts.map { it.albumKey }.distinct().size, ts.firstNotNullOfOrNull { it.art }) }
        .sortedBy { it.name.lowercase() }
}

fun sortTracks(tracks: List<Track>, order: SortOrder): List<Track> = when (order) {
    SortOrder.TITLE -> tracks.sortedBy { it.title.lowercase() }
    SortOrder.ARTIST -> tracks.sortedWith(compareBy({ it.artist.lowercase() }, { it.album.lowercase() }, { it.title.lowercase() }))
    SortOrder.RECENT -> tracks.sortedByDescending { it.dateAdded }
    SortOrder.DURATION -> tracks.sortedByDescending { it.durationMs }
}

/** Case-insensitive, and folds Arabic Yeh/Kaf and ZWNJ so Persian queries match either spelling. */
fun normalizeForSearch(s: String): String =
    s.lowercase().replace('\u064A', '\u06CC').replace('\u0643', '\u06A9').replace('\u200C', ' ').trim()

data class SearchResults(val tracks: List<Track>, val albums: List<Album>, val artists: List<Artist>) {
    val isEmpty: Boolean get() = tracks.isEmpty() && albums.isEmpty() && artists.isEmpty()
}

fun search(all: List<Track>, query: String, separators: Set<String> = emptySet()): SearchResults {
    val q = normalizeForSearch(query)
    if (q.isEmpty()) return SearchResults(emptyList(), emptyList(), emptyList())
    fun hit(s: String) = normalizeForSearch(s).contains(q)
    return SearchResults(
        tracks = all.filter { hit(it.title) || hit(it.artist) || hit(it.album) }.take(40),
        albums = albumsOf(all).filter { hit(it.title) || hit(it.artist) }.take(20),
        artists = artistsOf(all, separators).filter { hit(it.name) }.take(20),
    )
}

data class LibraryState(
    val loaded: Boolean = false,
    val userTracks: List<Track> = emptyList(),
    val demoTracks: List<Track> = emptyList(),
    val likedIds: List<String> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val stats: Map<String, PlayStat> = emptyMap(),
    /** Separators used to split multi-artist credits (Settings > Library). */
    val separators: Set<String> = emptySet(),
    /** Device folders and storage volumes with their song counts, before the user's exclusions are applied. */
    val folders: Map<String, Int> = emptyMap(),
    val volumes: Map<String, Int> = emptyMap(),
    /** Device songs hidden by folder, volume or minimum-length filters. */
    val hiddenCount: Int = 0,
) {
    val hasUserLibrary: Boolean get() = userTracks.isNotEmpty()
    /** With no music of their own, the user browses the demo library, always labelled as such. */
    val browsingDemo: Boolean get() = !hasUserLibrary && demoTracks.isNotEmpty()
    val browseTracks: List<Track> get() = if (hasUserLibrary) userTracks else demoTracks
    val allTracks: List<Track> = userTracks + demoTracks
    val byId: Map<String, Track> = allTracks.associateBy { it.id }
    val likedSet: Set<String> = likedIds.toHashSet()
    val likedTracks: List<Track> = likedIds.mapNotNull { byId[it] }
    val importedCount: Int get() = userTracks.count { it.source == TrackSource.IMPORTED }
    val deviceCount: Int get() = userTracks.count { it.source == TrackSource.DEVICE }

    /** Collections derived only from local data: no recommendations, no trends. */
    fun features(now: Long): List<Feature> {
        val base = browseTracks
        if (base.isEmpty()) return emptyList()
        val demo = !hasUserLibrary
        val out = mutableListOf<Feature>()
        val recent = base.sortedByDescending { it.dateAdded }.take(12)
        out += Feature(FeatureKind.RECENT, recent, recent.firstNotNullOfOrNull { it.art }, demo)
        val repeat = base.mapNotNull { t -> stats[t.id]?.takeIf { it.playCount >= 2 }?.let { t to it.playCount } }
            .sortedByDescending { it.second }.map { it.first }.take(12)
        if (repeat.isNotEmpty()) out += Feature(FeatureKind.REPEAT, repeat, repeat.firstNotNullOfOrNull { it.art }, demo)
        val cutoff = now - 14L * 24 * 3600 * 1000
        val rediscover = base.filter { t ->
            val s = stats[t.id]
            (s != null && s.lastPlayedAt < cutoff) || (s == null && t.id in likedSet)
        }.take(12)
        if (rediscover.isNotEmpty()) out += Feature(FeatureKind.REDISCOVER, rediscover, rediscover.firstNotNullOfOrNull { it.art }, demo)
        return out
    }
}
