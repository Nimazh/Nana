package app.luma.widget

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.core.content.ContextCompat
import app.luma.R
import app.luma.data.Art
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Bitmaps the widget shows, rendered once per artwork off the main thread and cached (memory + a small file cache, so
 * a widget redrawn after the process died doesn't decode the cover again). Sizes stay well under the RemoteViews
 * bitmap budget: only one of [disc]/[cover] is attached at a time, plus the small disc for the one-row layout.
 */
class WidgetArt(val key: String?, val disc: Bitmap, val cover: Bitmap?, val small: Bitmap)

object RecordArt {
    const val SIZE = 360            // cover decode ceiling and disc width, px
    const val VISIBLE = 0.5f        // share of the disc's height below the widget's top edge (video ≈ 0.45, brief ≈ 0.6)
    private const val SMALL = 112
    private val mem = LruCache<String, WidgetArt>(6)

    fun keyOf(art: Art?): String? = when (art) { is Art.Res -> "res:" + art.id; is Art.Audio -> "audio:" + art.uri; null -> null }
    private fun artOf(key: String): Art? = when {
        key.startsWith("res:") -> key.removePrefix("res:").toIntOrNull()?.let { Art.Res(it) }
        key.startsWith("audio:") -> Art.Audio(key.removePrefix("audio:"))
        else -> null
    }

    fun cached(key: String?): WidgetArt? = mem.get(key ?: "∅")

    /** Never throws; a missing or unreadable cover gives Nana's neutral disc with the note glyph. */
    suspend fun load(context: Context, key: String?): WidgetArt = withContext(Dispatchers.Default) {
        mem.get(key ?: "∅")?.let { return@withContext it }
        val cover = key?.let { k -> fromDisk(context, k) ?: decode(context, k)?.also { toDisk(context, k, it) } }
        val art = if (cover != null) WidgetArt(key, disc(cover), square(cover), smallDisc(cover))
            else WidgetArt(null, disc(null, context), null, smallDisc(null, context))
        mem.put(key ?: "∅", art)
        art
    }

    private suspend fun decode(context: Context, key: String): Bitmap? {
        val art = artOf(key) ?: return null
        val data: Any = when (art) { is Art.Res -> art.id; is Art.Audio -> art }
        val r = runCatching { context.imageLoader.execute(ImageRequest.Builder(context).data(data).size(SIZE).allowHardware(false).build()) }.getOrNull()
        return (r?.drawable as? BitmapDrawable)?.bitmap
    }

    // ---- file cache: cacheDir/widget/<sha1>.png, the square cover at ≤ 360 px ----
    private fun file(context: Context, key: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(File(context.cacheDir, "widget").apply { mkdirs() }, "$h.png")
    }
    private fun fromDisk(context: Context, key: String): Bitmap? = file(context, key).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    private fun toDisk(context: Context, key: String, b: Bitmap) {
        runCatching {
            val dir = File(context.cacheDir, "widget")
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(24)?.forEach { it.delete() }
            file(context, key).outputStream().use { square(b).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** Centre-cropped square, at most [SIZE] px. */
    fun square(src: Bitmap): Bitmap {
        val side = minOf(src.width, src.height)
        val out = minOf(side, SIZE)
        val b = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888)
        Canvas(b).drawBitmap(src, Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2),
            Rect(0, 0, out, out), Paint(Paint.FILTER_BITMAP_FLAG))
        return b
    }

    /**
     * The record as the widget shows it: a disc [SIZE] px wide whose top 40 % is cut off by the widget's top edge, so
     * the spindle hub sits at the top centre. Cover face, darker rim, faint grooves, grey hub, soft shadow underneath.
     */
    fun disc(cover: Bitmap?, context: Context? = null): Bitmap {
        val d = SIZE.toFloat(); val r = d / 2
        val shadow = 14f
        val h = (d * VISIBLE + shadow).toInt()
        val b = Bitmap.createBitmap(SIZE, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val cx = r; val cy = r - d * (1 - VISIBLE)          // centre above the bitmap's top edge
        drawRecord(c, cx, cy, r - 2f, cover, context, shadow = true)
        return b
    }

    fun smallDisc(cover: Bitmap?, context: Context? = null): Bitmap {
        val b = Bitmap.createBitmap(SMALL, SMALL, Bitmap.Config.ARGB_8888)
        drawRecord(Canvas(b), SMALL / 2f, SMALL / 2f, SMALL / 2f - 2f, cover, context, shadow = false)
        return b
    }

    private fun drawRecord(c: Canvas, cx: Float, cy: Float, r: Float, cover: Bitmap?, context: Context?, shadow: Boolean) {
        val aa = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
        if (shadow) c.drawCircle(cx, cy, r, Paint(aa).apply { color = Color.argb(70, 0, 0, 0); maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL) })
        val face = Paint(aa)
        if (cover != null) {
            val sq = square(cover)
            face.shader = BitmapShader(sq, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { val s = 2 * r / sq.width; setScale(s, s); postTranslate(cx - r, cy - r) })
            }
        } else {
            face.shader = LinearGradient(cx, cy - r, cx, cy + r, Color.rgb(0x4A, 0x4A, 0x52), Color.rgb(0x22, 0x22, 0x27), Shader.TileMode.CLAMP)
        }
        c.drawCircle(cx, cy, r, face)
        // Grooves and rim.
        val ring = Paint(aa).apply { style = Paint.Style.STROKE }
        ring.color = Color.argb(30, 255, 255, 255); ring.strokeWidth = 1.2f
        c.drawCircle(cx, cy, r * 0.72f, ring); c.drawCircle(cx, cy, r * 0.86f, ring.apply { color = Color.argb(18, 255, 255, 255) })
        ring.color = Color.argb(70, 0, 0, 0); ring.strokeWidth = r * 0.05f
        c.drawCircle(cx, cy, r - ring.strokeWidth / 2, ring)
        // The fallback's note glyph sits in the visible part of the disc.
        if (cover == null && context != null) {
            ContextCompat.getDrawable(context, R.drawable.ic_widget_note)?.let { g ->
                val s = (r * 0.4f).toInt(); val gy = (cy + r * 0.62f - s / 2).toInt()
                g.setBounds((cx - s / 2).toInt(), gy, (cx + s / 2).toInt(), gy + s); g.setTint(Color.argb(150, 255, 255, 255)); g.draw(c)
            }
        }
        // Spindle hub.
        c.drawCircle(cx, cy, r * 0.2f, Paint(aa).apply { color = Color.argb(225, 0xD6, 0xD6, 0xDA) })
        c.drawCircle(cx, cy, r * 0.13f, Paint(aa).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f; color = Color.argb(170, 255, 255, 255) })
        c.drawCircle(cx, cy, r * 0.04f, Paint(aa).apply { color = Color.rgb(0x9A, 0x9A, 0xA0) })
    }
}
