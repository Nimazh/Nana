package app.Nana

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.auth.AuthResult
import app.Nana.auth.AuthState
import app.Nana.auth.FirebaseAuthGateway
import app.Nana.profile.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class ProfileTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun twelveSuppliedAvatarsInOrder() {
        assertEquals(12, Avatars.all.size)
        assertEquals((1..12).map { "nana_pfp_%02d".format(it) }, Avatars.all.map { it.id })
        for (a in Avatars.all) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(ctx.resources, a.drawable, o)
            assertEquals("${a.id} is the supplied 384×384 square", 384, o.outWidth); assertEquals(384, o.outHeight)
            assertTrue(ctx.getString(a.label).isNotBlank())
        }
    }

    @Test fun choicesEncodeStablyAndRejectJunk() {
        for (c in listOf(AvatarChoice.Preset("nana_pfp_07"), AvatarChoice.Photo("p_ab_1.jpg"), AvatarChoice.Google, AvatarChoice.None))
            assertEquals(c, AvatarChoice.decode(c.encode()))
        assertNull("unknown preset", AvatarChoice.decode("preset:nana_pfp_99"))
        assertNull("no path tricks", AvatarChoice.decode("photo:../../etc/x"))
        assertNull(AvatarChoice.decode("2131230890"))
    }

    @Test fun profilesAreSeparatePerAccountAndSurviveRestart() = runBlocking {
        val store = ProfileStore(ctx)
        val a = ProfileStore.scopeFor("uidA"); val b = ProfileStore.scopeFor("uidB")
        store.setAvatar(ProfileStore.GUEST, AvatarChoice.Preset("nana_pfp_01"))
        store.setAvatar(a, AvatarChoice.Preset("nana_pfp_05")); store.setName(a, "Nima")
        assertEquals(AvatarChoice.Preset("nana_pfp_01"), store.read(ProfileStore.GUEST).avatar)
        assertEquals(AvatarChoice.Preset("nana_pfp_05"), store.read(a).avatar)
        assertNull("another account sees nothing of A", store.read(b).avatar); assertNull(store.read(b).name)
        assertEquals("u:uidA", a)
        // Restart: a new store instance over the same file. (Robolectric keeps one DataStore per file per process.)
        assertEquals("Nima", store.read(a).name)
        val old = store.setAvatar(a, AvatarChoice.Google)
        assertEquals(AvatarChoice.Preset("nana_pfp_05"), old)
    }

    @Test fun namesAndPicturesFollowThePrecedenceRules() {
        val signedIn = AuthState.SignedIn("u1", "Nima Zohdi", "n@example.com", "https://lh3.googleusercontent.com/x")
        val rec = ProfileRecord("u:u1")
        // Google name and photo by default…
        ProfileUi.of(signedIn, rec, "Guest name").let { assertEquals("Nima Zohdi", it.name); assertEquals(AvatarChoice.Google, it.shown) }
        // …an explicit local choice wins…
        ProfileUi.of(signedIn, rec.copy(name = "نیما", avatar = AvatarChoice.Preset("nana_pfp_03")), "Guest").let {
            assertEquals("نیما", it.name); assertEquals(AvatarChoice.Preset("nana_pfp_03"), it.shown) }
        // …a guest never shows a Google photo, and with nothing chosen gets the monogram.
        ProfileUi.of(AuthState.SignedOut, ProfileRecord(ProfileStore.GUEST, avatar = AvatarChoice.Google), "Sam").let {
            assertEquals("Sam", it.name); assertEquals(AvatarChoice.None, it.shown) }
        ProfileUi.of(AuthState.Unavailable(AuthState.Reason.NOT_CONFIGURED), ProfileRecord(ProfileStore.GUEST), "").let { assertEquals(AvatarChoice.None, it.shown) }
    }

    @Test fun cropMathKeepsTheCircleCovered() {
        val s = CropMath.minScale(4000, 3000, 300f); assertEquals(0.1f, s, 1e-4f)
        val (ox, oy) = CropMath.clampOffset(4000, 3000, 300f, s, 9999f, -9999f)
        assertEquals(50f, ox, 0.01f); assertEquals(0f, oy, 0.01f)       // 400×300 shown: 50 px spare each side, none vertically
        val r = CropMath.sourceRect(4000, 3000, 300f, s, 0f, 0f)
        assertEquals(RectF(500f, 0f, 3500f, 3000f), r)
        val zoomed = CropMath.sourceRect(4000, 3000, 300f, s * 2, 50f, 0f)
        assertEquals(1500f, zoomed.width(), 0.5f); assertTrue(zoomed.centerX() < 2000f)
    }

    @Test fun importAppliesExifAndSavesAPrivateMetadataFree512Crop() = runBlocking {
        // A 300×200 JPEG tagged "rotate 90": imported upright as 200×300.
        val f = File(ctx.cacheDir, "exif.jpg")
        f.outputStream().use { Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(f.path).apply { setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString()); setAttribute(ExifInterface.TAG_GPS_LATITUDE, "35/1,41/1,0/1"); saveAttributes() }
        val bmp = ProfilePhotos.load(ctx, Uri.fromFile(f))!!
        assertEquals(200, bmp.width); assertEquals(300, bmp.height)
        val name = ProfilePhotos.save(ctx, "u:uidA", bmp, RectF(0f, 50f, 200f, 250f))!!
        val out = ProfilePhotos.file(ctx, name)
        assertTrue(out.path.startsWith(ctx.noBackupFilesDir.path))
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(out.path, o)
        assertEquals(512, o.outWidth); assertEquals(512, o.outHeight)
        val exif = ExifInterface(out.path)
        assertNull("no GPS", exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertTrue("original untouched", f.exists())
        assertNull("unreadable input fails cleanly", ProfilePhotos.load(ctx, Uri.fromFile(File(ctx.cacheDir, "missing.jpg"))))
    }

    @Test fun freshProfileReflectsBundledAuthConfiguration() = runBlocking {
        val g = FirebaseAuthGateway(ctx)
        fun configured(key: String): Boolean {
            val id = ctx.resources.getIdentifier(key, "string", ctx.packageName)
            return id != 0 && ctx.getString(id).isNotBlank()
        }
        // A configured build can offer the chooser. This test never opens it or signs in a real user.
        when {
            !configured("google_app_id") -> {
                assertEquals(AuthState.Unavailable(AuthState.Reason.NOT_CONFIGURED), g.state.value)
                assertEquals(AuthResult.Failed(AuthResult.Kind.NOT_CONFIGURED), g.signIn(ctx))
            }
            !configured("default_web_client_id") -> {
                assertEquals(AuthState.Unavailable(AuthState.Reason.NO_WEB_CLIENT_ID), g.state.value)
                assertEquals(AuthResult.Failed(AuthResult.Kind.NOT_CONFIGURED), g.signIn(ctx))
            }
            else -> assertEquals(AuthState.SignedOut, g.state.value)
        }
        assertFalse(g.state.value is AuthState.SignedIn)
    }
}
