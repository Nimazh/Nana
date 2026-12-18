package app.luma

import app.luma.data.*
import org.junit.Assert.*
import org.junit.Test

class LibraryLogicTest {
    private fun t(id: String, title: String, artist: String = "A", album: String = "Al", added: Long = 0, src: TrackSource = TrackSource.DEVICE) =
        Track(id, "content://$id", title, artist, album, "k-$album", 1000, src, added, null)

    @Test fun titleFallbackFromFileName() {
        assertEquals("Late Train", titleFromFileName("03 - Late_Train.mp3"))
        assertEquals("Late Train", titleFromFileName("/storage/x/Late Train.flac"))
        assertEquals("1999", titleFromFileName("1999.mp3"))
        assertEquals("Unknown track", titleFromFileName(null))
        assertEquals("Unknown artist", cleanArtist("<unknown>"))
    }

    @Test fun searchMatchesPersianYehAndKafVariants() {
        val tracks = listOf(t("1", "شب‌های بی‌پایان", artist = "نوا"), t("2", "Paper Moons"))
        assertEquals(listOf("1"), search(tracks, "شب\u200cهاي").tracks.map { it.id })
        assertEquals(listOf("2"), search(tracks, "paper").tracks.map { it.id })
        assertTrue(search(tracks, "zzz").isEmpty)
    }

    @Test fun albumsGroupByKeyAndArtists() {
        val tracks = listOf(t("1", "x", album = "One"), t("2", "y", album = "One"), t("3", "z", artist = "B", album = "Two"))
        assertEquals(listOf("One", "Two"), albumsOf(tracks).map { it.title })
        assertEquals(2, albumsOf(tracks).first().tracks.size)
        assertEquals(listOf("A", "B"), artistsOf(tracks).map { it.name })
    }

    @Test fun featuresComeOnlyFromLocalData() {
        val now = 100L * 24 * 3600 * 1000
        val user = listOf(t("1", "a", added = 3), t("2", "b", added = 2), t("3", "c", added = 1))
        val lib = LibraryState(true, user, emptyList(), likedIds = listOf("3"),
            stats = mapOf("1" to PlayStat(5, now), "2" to PlayStat(1, now - 30L * 24 * 3600 * 1000)))
        val f = lib.features(now).associateBy { it.kind }
        assertEquals(listOf("1", "2", "3"), f[FeatureKind.RECENT]!!.tracks.map { it.id })
        assertEquals(listOf("1"), f[FeatureKind.REPEAT]!!.tracks.map { it.id })
        assertEquals(setOf("2", "3"), f[FeatureKind.REDISCOVER]!!.tracks.map { it.id }.toSet())
        assertFalse(f.values.any { it.demo })
    }

    @Test fun demoIsBrowsedOnlyWithoutUserMusic() {
        val demo = listOf(t("demo:1", "d", src = TrackSource.DEMO))
        assertTrue(LibraryState(true, emptyList(), demo).browsingDemo)
        val withUser = LibraryState(true, listOf(t("1", "u")), demo)
        assertFalse(withUser.browsingDemo)
        assertEquals(listOf("1"), withUser.browseTracks.map { it.id })
        assertTrue(withUser.features(0).none { it.demo })
    }

    @Test fun sortOrders() {
        val tracks = listOf(t("1", "b", artist = "Z", added = 1), t("2", "a", artist = "Y", added = 2))
        assertEquals(listOf("2", "1"), sortTracks(tracks, SortOrder.TITLE).map { it.id })
        assertEquals(listOf("2", "1"), sortTracks(tracks, SortOrder.ARTIST).map { it.id })
        assertEquals(listOf("2", "1"), sortTracks(tracks, SortOrder.RECENT).map { it.id })
    }
}
