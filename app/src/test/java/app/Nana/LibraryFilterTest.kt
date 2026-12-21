package app.Nana

import app.Nana.data.*
import org.junit.Assert.*
import org.junit.Test

class LibraryFilterTest {
    private fun dev(folder: String, dur: Long = 200_000, volume: String = "external_primary", source: TrackSource = TrackSource.DEVICE) =
        Track("x", "", "t", "a", "al", "k", dur, source, 0, null, folder = folder, volume = volume)

    @Test fun folderExclusionCoversSubfoldersOnly() {
        val ex = setOf("Music/WhatsApp/")
        assertTrue(folderExcluded("Music/WhatsApp/", ex))
        assertTrue(folderExcluded("Music/WhatsApp/Audio/", ex))
        assertTrue(folderExcluded("music/whatsapp/audio", ex))
        assertFalse(folderExcluded("Music/WhatsApp Business/", ex))
        assertFalse(folderExcluded("Music/", ex))
        assertFalse(folderExcluded("Music/", emptySet()))
    }

    @Test fun minimumDurationAndVolumes() {
        val f = LibraryFilter(excludedFolders = setOf("Recordings/"), excludedVolumes = setOf("1a2b-3c4d"), minDurationMs = 30_000)
        assertTrue(dev("Music/").passes(f))
        assertFalse(dev("Music/", dur = 12_000).passes(f))
        assertTrue(dev("Music/", dur = 30_000).passes(f))
        assertTrue("unknown duration is kept", dev("Music/", dur = 0).passes(f))
        assertFalse(dev("Recordings/Call/").passes(f))
        assertFalse(dev("Music/", volume = "1a2b-3c4d").passes(f))
        assertTrue("imported files are never filtered", dev("Recordings/", dur = 5_000, source = TrackSource.IMPORTED).passes(f))
        assertTrue("demo is never filtered", dev("", dur = 5_000, source = TrackSource.DEMO).passes(f))
    }

    @Test fun artistSeparators() {
        val raw = "Kavi & The Hours feat. Mira Sol"
        assertEquals(listOf(raw), splitArtists(raw, emptySet()))
        assertEquals(listOf("Kavi & The Hours", "Mira Sol"), splitArtists(raw, setOf("feat.")))
        assertEquals(listOf("Kavi", "The Hours", "Mira Sol"), splitArtists(raw, setOf("&", "feat.")))
        assertEquals(listOf("A", "B", "C"), splitArtists("A; B;C", setOf(";")))
        assertEquals(listOf("AC", "DC"), splitArtists("AC/DC", setOf("/")))
        assertEquals(listOf("AC/DC"), splitArtists("AC/DC", setOf(";")))
        assertEquals(listOf("Singer", "Guest"), splitArtists("Singer (feat. Guest)", setOf("feat.")))
        assertEquals(listOf("Singer", "Guest"), splitArtists("Singer ft. Guest", setOf("feat.")))
        assertEquals(listOf("Left"), splitArtists("Left; ", setOf(";")))
    }

    @Test fun artistsAppearUnderEachSplitName() {
        val ts = listOf(Track("1", "", "t", "Kavi & The Hours feat. Mira Sol", "al", "k1", 1, TrackSource.DEMO, 0, null),
            Track("2", "", "t", "Mira Sol", "al2", "k2", 1, TrackSource.DEMO, 0, null))
        val names = artistsOf(ts, setOf("feat.")).associate { it.name to it.tracks.size }
        assertEquals(mapOf("Kavi & The Hours" to 1, "Mira Sol" to 2), names)
    }
}
