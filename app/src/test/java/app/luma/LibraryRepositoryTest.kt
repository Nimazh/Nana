package app.luma

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.luma.data.LibraryRepository
import app.luma.data.db.LumaDatabase
import app.luma.data.db.TrackEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryRepositoryTest {
    private lateinit var db: LumaDatabase
    private lateinit var repo: LibraryRepository

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, LumaDatabase::class.java).allowMainThreadQueries().build()
        repo = LibraryRepository(ctx, db.dao())
    }

    @After fun tearDown() = db.close()

    private fun e(id: String, src: String) = TrackEntity(id, "content://$id", "T$id", "Artist", "Album", "k", 1000, src, 0, null)

    @Test fun likeToggles() = runBlocking {
        assertTrue(repo.toggleLike("demo:shab"))
        assertEquals(listOf("demo:shab"), repo.likes.first())
        assertFalse(repo.toggleLike("demo:shab"))
        assertTrue(repo.likes.first().isEmpty())
    }

    @Test fun playlistCreateAddReorderRenameDelete() = runBlocking {
        val id = repo.createPlaylist("  Late night  ", listOf("demo:shab"))
        repo.addToPlaylist(id, "demo:glasshouse")
        repo.addToPlaylist(id, "demo:paper-moons")
        assertEquals(listOf("demo:shab", "demo:glasshouse", "demo:paper-moons"), repo.playlistTrackIds(id))
        repo.setPlaylistOrder(id, listOf("demo:paper-moons", "demo:shab"))
        assertEquals(listOf("demo:paper-moons", "demo:shab"), repo.playlistTrackIds(id))
        repo.renamePlaylist(id, "Quiet hours")
        assertEquals("Quiet hours", repo.playlists.first().first.single().name)
        repo.deletePlaylist(id)
        assertTrue(repo.playlists.first().first.isEmpty())
        assertTrue(repo.playlistTrackIds(id).isEmpty())
    }

    @Test fun queueRoundTrip() = runBlocking {
        assertNull(repo.loadQueue())
        repo.saveQueue(listOf("demo:a", "ms:1", "demo:b"), 1, 42_000, true, 2)
        val q = repo.loadQueue()!!
        assertEquals(listOf("demo:a", "ms:1", "demo:b"), q.ids)
        assertEquals(1, q.index); assertEquals(42_000, q.positionMs); assertTrue(q.shuffle); assertEquals(2, q.repeatMode)
    }

    @Test fun deviceScanRemovesVanishedFilesButKeepsImports() = runBlocking {
        repo.replaceDeviceTracks(listOf(e("ms:1", "device"), e("ms:2", "device")))
        repo.addImported(listOf(e("doc:1", "imported")))
        repo.replaceDeviceTracks(listOf(e("ms:2", "device")))
        assertEquals(setOf("ms:2", "doc:1"), repo.userTracks.first().map { it.id }.toSet())
    }

    @Test fun findTracksResolvesDemoAndDatabaseInOrder() = runBlocking {
        repo.addImported(listOf(e("doc:9", "imported")))
        val found = repo.findTracks(listOf("demo:shab", "missing", "doc:9", "demo:paper-moons"))
        assertEquals(listOf("demo:shab", "doc:9", "demo:paper-moons"), found.map { it.id })
    }

    @Test fun playStatsAccumulate() = runBlocking {
        repo.recordPlay("demo:shab"); repo.recordPlay("demo:shab")
        assertEquals(2, repo.stats.first()["demo:shab"]!!.playCount)
    }

    @Test fun demoLibraryAudioAndArtResolve() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val res = ctx.resources
        repo.demoTracks.forEach { t ->
            assertTrue(t.id.startsWith("demo:"))
            val rawId = t.uri.substringAfterLast('/').toInt()
            res.openRawResourceFd(rawId).use { assertTrue("${t.id} audio is empty", it.length > 100_000) }
        }
        assertEquals("Exactly one demo track has no artwork, to exercise the fallback", 1, repo.demoTracks.count { it.art == null })
    }
}
