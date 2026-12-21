package app.Nana.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min

/** Crop geometry for a square viewport over an image: pure, so it is unit-tested. */
object CropMath {
    /** Smallest scale at which the image still covers the whole viewport. */
    fun minScale(imgW: Int, imgH: Int, viewport: Float) = viewport / min(imgW, imgH).toFloat()

    /** Keeps the scaled image covering the viewport: offset is the image centre's shift from the viewport centre (px). */
    fun clampOffset(imgW: Int, imgH: Int, viewport: Float, scale: Float, ox: Float, oy: Float): Pair<Float, Float> {
        val maxX = max(0f, (imgW * scale - viewport) / 2f); val maxY = max(0f, (imgH * scale - viewport) / 2f)
        return ox.coerceIn(-maxX, maxX) to oy.coerceIn(-maxY, maxY)
    }

    /** The source rectangle (image px) shown in the viewport. */
    fun sourceRect(imgW: Int, imgH: Int, viewport: Float, scale: Float, ox: Float, oy: Float): RectF {
        val side = viewport / scale
        val cx = imgW / 2f - ox / scale; val cy = imgH / 2f - oy / scale
        return RectF(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2)
    }
}

/**
 * Personal profile photos: picked through the Photo Picker, decoded off the main thread with bounded sampling and EXIF
 * orientation applied, cropped by the user, saved as a metadata-free 512×512 JPEG in app-private no-backup storage.
 * Never uploaded; the original is never touched.
 */
object ProfilePhotos {
    const val OUT_PX = 512
    private const val MAX_DECODE = 2048

    private fun dir(context: Context) = File(context.noBackupFilesDir, "profile").apply { mkdirs() }
    fun file(context: Context, name: String): File = File(dir(context), name)

    /** Decodes [uri] at most [MAX_DECODE] px on its long side, upright. Null if it can't be read. */
    suspend fun load(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val cr = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_DECODE) sample *= 2
            val bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return@runCatching null
            val orientation = cr.openInputStream(uri)?.use { runCatching { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }.getOrNull() }
                ?: ExifInterface.ORIENTATION_NORMAL
            upright(bmp, orientation)
        }.getOrNull()
    }

    /** Applies an EXIF orientation (rotations and mirrors) to a decoded bitmap. */
    fun upright(bmp: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return bmp
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    /**
     * Writes the crop as a new 512×512 JPEG (re-encoded, so no EXIF/GPS metadata survives) and returns its file name.
     * Written to a temporary file and renamed, so a failure never replaces the current picture.
     */
    suspend fun save(context: Context, scope: String, src: Bitmap, crop: RectF): String? = withContext(Dispatchers.IO) {
        runCatching {
            val out = Bitmap.createBitmap(OUT_PX, OUT_PX, Bitmap.Config.ARGB_8888)
            Canvas(out).apply {
                drawColor(android.graphics.Color.BLACK)
                drawBitmap(src, Rect(crop.left.toInt(), crop.top.toInt(), crop.right.toInt(), crop.bottom.toInt()), Rect(0, 0, OUT_PX, OUT_PX), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            val tag = MessageDigest.getInstance("SHA-1").digest(scope.toByteArray()).take(6).joinToString("") { "%02x".format(it) }
            val name = "p_${tag}_${System.currentTimeMillis()}.jpg"
            val tmp = File(dir(context), "$name.tmp")
            tmp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            check(tmp.renameTo(file(context, name)))
            name
        }.getOrNull()
    }

    fun delete(context: Context, name: String) { runCatching { file(context, name).delete() } }
}
