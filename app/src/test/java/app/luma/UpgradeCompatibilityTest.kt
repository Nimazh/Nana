package app.luma

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.luma.data.db.LumaDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Nana must install over Luma 0.1.0 and keep every user's data: same app id, same database, same prefs file. */
@RunWith(AndroidJUnit4::class)
class UpgradeCompatibilityTest {
    @Test fun applicationIdIsUnchanged() = assertEquals("app.luma", BuildConfig.APPLICATION_ID)

    @Test fun versionCodeMovesForward() = assertTrue(BuildConfig.VERSION_CODE > 1)

    @Test fun databaseSchemaIdentityMatchesLuma010() {
        val schema = File("schemas/app.luma.data.db.LumaDatabase/1.json").readText()
        assertTrue("Room schema changed; a migration would be required", schema.contains("\"identityHash\": \"a1400f5d719441b03097a4a42d353801\""))
    }

    @Test fun lumaDatabaseFileOpensUnderTheSameName() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(ctx, LumaDatabase::class.java, "luma.db").allowMainThreadQueries().build()
        db.openHelper.writableDatabase
        assertTrue(ctx.getDatabasePath("luma.db").exists())
        db.close()
    }

    @Test fun preferencesFileNameIsUnchanged() {
        val src = File("src/main/java/app/luma/data/Preferences.kt").readText()
        assertTrue(src.contains("preferencesDataStore(name = \"luma_prefs\")"))
    }

    @Test fun userFacingNameIsNana() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Nana", ctx.getString(R.string.app_name))
        assertEquals("Nana", ctx.packageManager.getApplicationLabel(ctx.applicationInfo).toString())
    }
}
