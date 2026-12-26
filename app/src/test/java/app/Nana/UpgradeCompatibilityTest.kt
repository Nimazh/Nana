package app.Nana

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.db.NanaDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** New Android identity. Keep the storage format stable; another package cannot read an old install directly. */
@RunWith(AndroidJUnit4::class)
class UpgradeCompatibilityTest {
    @Test fun applicationIdMatchesFirebaseExactly() = assertEquals("app.Nana", BuildConfig.APPLICATION_ID)

    @Test fun versionCodeMovesForward() = assertTrue(BuildConfig.VERSION_CODE >= 11)

    @Test fun databaseSchemaV1IsUnchangedAndV2HasAMigration() {
        val v1 = File("schemas/app.Nana.data.db.NanaDatabase/1.json").readText()
        assertTrue("schema 1 must stay exactly as shipped in 0.1.0–0.5.1", v1.contains("\"identityHash\": \"a1400f5d719441b03097a4a42d353801\""))
        assertTrue(File("schemas/app.Nana.data.db.NanaDatabase/2.json").exists())
        assertEquals(1, app.Nana.data.db.MIGRATION_1_2.startVersion); assertEquals(2, app.Nana.data.db.MIGRATION_1_2.endVersion)
        assertTrue(File("src/main/java/app/Nana/NanaApplication.kt").readText().contains("addMigrations(app.Nana.data.db.MIGRATION_1_2, app.Nana.data.db.MIGRATION_2_3)"))
        assertTrue("schema 2 must stay exactly as shipped in 0.6.0–0.13.0", File("schemas/app.Nana.data.db.NanaDatabase/2.json").readText().contains("\"identityHash\": \"2859c684a8b80a639dfdcba1d5ef592f\""))
        assertEquals(2, app.Nana.data.db.MIGRATION_2_3.startVersion); assertEquals(3, app.Nana.data.db.MIGRATION_2_3.endVersion)
    }

    @Test fun nanaDatabaseFileOpensUnderTheSameName() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(ctx, NanaDatabase::class.java, "luma.db").addMigrations(app.Nana.data.db.MIGRATION_1_2, app.Nana.data.db.MIGRATION_2_3).allowMainThreadQueries().build()
        db.openHelper.writableDatabase
        assertTrue(ctx.getDatabasePath("luma.db").exists())
        db.close()
    }

    @Test fun preferencesFileNameIsUnchanged() {
        val src = File("src/main/java/app/Nana/data/Preferences.kt").readText()
        assertTrue(src.contains("preferencesDataStore(name = \"luma_prefs\")"))
    }

    @Test fun userFacingNameIsNana() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Nana", ctx.getString(R.string.app_name))
        assertEquals("Nana", ctx.packageManager.getApplicationLabel(ctx.applicationInfo).toString())
    }
}
