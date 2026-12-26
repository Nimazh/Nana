package app.Nana

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.*
import app.Nana.data.db.NanaDatabase
import app.Nana.data.db.MIGRATION_1_2
import app.Nana.data.db.TrackEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class BackupAndMigrationTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun entity(id: String, title: String, artist: String) =
        TrackEntity(id, "content://x/$id", title, artist, "Album", "k", 180_000, "device", 0, "$title.mp3")

    @Test fun backupRoundTrip() = runBlocking {
        val prefs = PreferencesStore(ctx)
        val a = Room.inMemoryDatabaseBuilder(ctx, NanaDatabase::class.java).allowMainThreadQueries().build()
        val repoA = LibraryRepository(ctx, a.dao())
        repoA.replaceDeviceTracks(listOf(entity("ms:1", "Paper Moons", "Mira Sol"), entity("ms:2", "Glasshouse", "Atlas Quiet"), entity("ms:3", "شب", "نوا")))
        repoA.toggleLike("ms:1"); repoA.toggleLike("ms:3")
        repoA.createPlaylist("Late Night", listOf("ms:3", "ms:1", "demo:paper-moons"))
        prefs.setPlayback(PlaybackPrefs(fadeSkip = true, speed = 1.25f, normalization = Normalization.ALBUM))
        prefs.setLibrary(LibraryPrefs(excludedFolders = setOf("Recordings/"), minDurationSec = 45))
        prefs.setTracksSort(TrackSort.YEAR, false)
        prefs.setLyrics(LyricsPrefs(offsetMs = 400, folderUri = "content://tree/device-specific"))
        val out = ByteArrayOutputStream()
        val exported = Backup(ctx, repoA, prefs).export(out)
        assertEquals(1, exported.playlists); assertEquals(2, exported.likes)
        val json = JSONObject(out.toString())
        assertEquals("nana-backup", json.getString("format"))
        assertFalse("device-specific folder grant is not exported", json.getJSONObject("settings").has("lyrics_folder"))

        // Another phone: the same songs have different ids (matched by title and artist); one song is missing.
        prefs.edit { it.clear() }
        val b = Room.inMemoryDatabaseBuilder(ctx, NanaDatabase::class.java).allowMainThreadQueries().build()
        val repoB = LibraryRepository(ctx, b.dao())
        repoB.replaceDeviceTracks(listOf(entity("ms:91", "Paper Moons", "Mira Sol"), entity("ms:93", "شب", "نوا")))
        repoB.createPlaylist("Late Night", emptyList())
        val r = Backup(ctx, repoB, prefs).import(ByteArrayInputStream(out.toByteArray()))
        assertEquals(1, r.playlists); assertEquals(2, r.likes); assertEquals(0, r.missing)
        assertEquals(listOf("ms:91", "ms:93"), repoB.likesForBackup().sorted())
        val restored = repoB.playlistsForBackup().first { it.first == "Late Night (restored)" }
        assertEquals(listOf("ms:93", "ms:91", "demo:paper-moons"), restored.second)
        val p = prefs.current()
        assertTrue(p.playback.fadeSkip); assertEquals(1.25f, p.playback.speed); assertEquals(Normalization.ALBUM, p.playback.normalization)
        assertEquals(setOf("Recordings/"), p.library.excludedFolders); assertEquals(45, p.library.minDurationSec)
        assertEquals(TrackSort.YEAR, p.tracksSort); assertFalse(p.tracksAscending)
        assertEquals(400, p.lyrics.offsetMs); assertNull(p.lyrics.folderUri)
        a.close(); b.close()
    }

    @Test fun importRejectsOtherFiles() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ctx, NanaDatabase::class.java).allowMainThreadQueries().build()
        val r = runCatching { Backup(ctx, LibraryRepository(ctx, db.dao()), PreferencesStore(ctx)).import(ByteArrayInputStream("{\"a\":1}".toByteArray())) }
        assertTrue(r.isFailure); db.close()
    }

    /** A real 0.5.1 (schema v1) database, created from the exported schema, migrates to v2 with every row intact. */
    @Test fun migratesVersion1Database() = runBlocking {
        val name = "migrate-test.db"
        ctx.deleteDatabase(name)
        val schema = JSONObject(File("schemas/app.Nana.data.db.NanaDatabase/1.json").readText()).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", e.getString("tableName")))
                val idx = e.optJSONArray("indices")
                if (idx != null) for (j in 0 until idx.length()) db.execSQL(idx.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", e.getString("tableName")))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("INSERT INTO tracks (id, uri, title, artist, album, albumKey, durationMs, source, dateAdded, displayName) VALUES ('ms:7','content://m/7','Old Song','Old Artist','Old Album','ms-album:1',123000,'device',1700000000000,'Old Song.mp3')")
            db.execSQL("INSERT INTO likes (trackId, likedAt) VALUES ('ms:7', 5)")
            db.execSQL("INSERT INTO playlists (id, name, createdAt, updatedAt) VALUES (1, 'Kept', 1, 1)")
            db.execSQL("INSERT INTO playlist_tracks (playlistId, trackId, position) VALUES (1, 'ms:7', 0)")
            db.execSQL("INSERT INTO play_stats (trackId, playCount, lastPlayedAt) VALUES ('ms:7', 4, 99)")
            db.version = 1
        }
        val room = Room.databaseBuilder(ctx, NanaDatabase::class.java, name).addMigrations(MIGRATION_1_2, app.Nana.data.db.MIGRATION_2_3).allowMainThreadQueries().build()
        val repo = LibraryRepository(ctx, room.dao())
        val t = repo.userTracks.first().single()
        assertEquals("Old Song", t.title); assertEquals(123000L, t.durationMs); assertEquals("Old Song.mp3", t.fileName)
        assertEquals(0, t.year); assertEquals("", t.folder)
        assertEquals(listOf("ms:7"), repo.likes.first())
        assertEquals(listOf("ms:7"), repo.playlistTrackIds(1))
        assertEquals(PlayStat(4, 99), repo.stats.first()["ms:7"])
        assertEquals(3, room.openHelper.readableDatabase.version); assertEquals(0, room.audioInfo().stamps().size)
        room.close()
    }

    /** The database of Nana 0.6.0 to 0.13.0 (schema v2), filled in every table, opened by 0.14.0. */
    @Test fun version2KeepsEveryRow() = runBlocking {
        val name = "migrate-2.db"; ctx.deleteDatabase(name); val schema = JSONObject(File("schemas/app.Nana.data.db.NanaDatabase/2.json").readText()).getJSONObject("database"); val before = LinkedHashMap<String, String>()
        fun dump(db: SQLiteDatabase, t: String) = db.rawQuery("SELECT * FROM $t ORDER BY 1", null).use { c -> buildString { while (c.moveToNext()) append((0 until c.columnCount).joinToString("|") { c.getColumnName(it) + "=" + c.getString(it) }).append('\n') } }
        SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null).use { db ->
            val es = schema.getJSONArray("entities"); for (i in 0 until es.length()) { val e = es.getJSONObject(i); val t = e.getString("tableName"); db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", t)); e.optJSONArray("indices")?.let { x -> for (j in 0 until x.length()) db.execSQL(x.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", t)) }
                val f = e.getJSONArray("fields"); repeat(3) { k -> db.execSQL("INSERT INTO $t VALUES (" + (0 until f.length()).joinToString(",") { c -> if (f.getJSONObject(c).getString("affinity") == "TEXT") "'متن $c-$k'" else "${k + 1 + c * 10}" } + ")") }; before[t] = dump(db, t) }
            schema.getJSONArray("setupQueries").let { for (i in 0 until it.length()) db.execSQL(it.getString(i)) }; db.version = 2 }
        val room = Room.databaseBuilder(ctx, NanaDatabase::class.java, name).addMigrations(MIGRATION_1_2, app.Nana.data.db.MIGRATION_2_3).allowMainThreadQueries().build(); assertEquals(3, room.dao().allTracks().size); room.audioInfo().put(listOf(app.Nana.audio.AudioInfo("FLAC").toEntity("ms:1", "s", 1))); assertEquals("FLAC", room.audioInfo().find("ms:1")!!.codec); room.close()
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READONLY).use { db -> assertEquals(3, db.version); assertEquals(8, before.size); for ((t, rows) in before) assertEquals(t, rows, dump(db, t)) }
    }
}
