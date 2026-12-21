package app.Nana.widget

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.core.content.ContextCompat
import app.Nana.R
import app.Nana.data.Art
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Every bitmap the two widgets show, rendered off the main thread. Sizes are capped ([MAX_PX]) and each bitmap is
 * shared by all size variants of one update, so a widget update stays within the RemoteViews bitmap budget.
 *
 * Record geometry (fractions of the widget side S, measured from the reference video): the disc is S wide, its centre
 * 4.7 % of S above the top edge, so its lower edge rests at 45.3 %; the hub is 27 % of S across.
 */
object RecordArt {
    const val MAX_PX = 560
    const val DISC_CENTER = -0.047f     // disc centre, fraction of S (negative = above the top edge)
    const val DISC_SHIFT = 0.547f       // the S×S disc view's top sits this far above the widget's top edge
    const val RECORD_RADIUS = 0.14f     // card corner radius, fraction of S
    const val DARK_RADIUS = 0.145f
    private val covers = LruCache<String, Bitmap>(8)
    private val rendered = object : LruCache<String, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount }

    fun keyOf(art: Art?): String? = when (art) { is Art.Res -> "res:" + art.id; is Art.Audio -> "audio:" + art.uri; null -> null }
    private fun artOf(key: String): Art? = when {
        key.startsWith("res:") -> key.removePrefix("res:").toIntOrNull()?.let { Art.Res(it) }
        key.startsWith("audio:") -> Art.Audio(key.removePrefix("audio:"))
        else -> null
    }

    /** The square cover (≤ [MAX_PX]), from memory, the file cache or one decode. Null without usable artwork. */
    suspend fun cover(context: Context, key: String?): Bitmap? = withContext(Dispatchers.IO) {
        if (key == null) return@withContext null
        covers.get(key)?.let { return@withContext it }
        val b = fromDisk(context, key) ?: decode(context, key)?.let { square(it, MAX_PX) }?.also { toDisk(context, key, it) }
        b?.also { covers.put(key, it) }
    }

    private suspend fun decode(context: Context, key: String): Bitmap? {
        val art = artOf(key) ?: return null
        val data: Any = when (art) { is Art.Res -> art.id; is Art.Audio -> art }
        val r = runCatching { context.imageLoader.execute(ImageRequest.Builder(context).data(data).size(MAX_PX).allowHardware(false).build()) }.getOrNull()
        return (r?.drawable as? BitmapDrawable)?.bitmap
    }

    private fun file(context: Context, key: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(File(context.cacheDir, "widget").apply { mkdirs() }, "$h-$MAX_PX.png")
    }
    private fun fromDisk(context: Context, key: String): Bitmap? = file(context, key).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    private fun toDisk(context: Context, key: String, b: Bitmap) = runCatching {
        File(context.cacheDir, "widget").listFiles()?.sortedByDescending { it.lastModified() }?.drop(24)?.forEach { it.delete() }
        file(context, key).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    fun square(src: Bitmap, max: Int): Bitmap {
        val side = minOf(src.width, src.height); val out = minOf(side, max)
        val b = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888)
        Canvas(b).drawBitmap(src, Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2),
            Rect(0, 0, out, out), Paint(Paint.FILTER_BITMAP_FLAG))
        return b
    }

    private inline fun cached(key: String, make: () -> Bitmap): Bitmap = rendered.get(key) ?: make().also { rendered.put(key, it) }
    private val AA = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
    private fun coverShader(cover: Bitmap, left: Float, top: Float, size: Float) =
        BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { val s = size / cover.width; setScale(s, s); postTranslate(left, top) })
        }

    // ---------------- Spinning Record ----------------

    /** Light: #DEDEE0 → #CBCBCD. Dark keeps the composition in charcoal. */
    fun cardColors(dark: Boolean) = if (dark) intArrayOf(0xFF26262A.toInt(), 0xFF141416.toInt()) else intArrayOf(0xFFDEDEE0.toInt(), 0xFFCBCBCD.toInt())

    fun card(px: Int, dark: Boolean, radius: Float = RECORD_RADIUS): Bitmap = cached("card:$px:$dark:$radius") {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = cardColors(dark)
        Canvas(b).drawRoundRect(RectF(0f, 0f, px.toFloat(), px.toFloat()), px * radius, px * radius,
            Paint(AA).apply { shader = LinearGradient(0f, 0f, 0f, px.toFloat(), c[0], c[1], Shader.TileMode.CLAMP) })
        b
    }

    /** The full record (cover face, rim, faint grooves, hub) as an S×S square, rotated clockwise by [angle]. */
    fun disc(cover: Bitmap?, key: String?, px: Int, angle: Float, context: Context): Bitmap = cached("disc:$key:$px:${angle.toInt()}") {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val r = px / 2f
        c.save(); c.rotate(angle, r, r)
        drawFace(c, cover, r, r, r - 1f, context)
        c.restore()
        drawHub(c, r, r, px.toFloat())
        b
    }

    /** No-motion fallback: the disc already cut by the top edge and the card's rounded corners (any API level). */
    fun cutDisc(cover: Bitmap?, key: String?, px: Int, angle: Float, context: Context, radius: Float = RECORD_RADIUS): Bitmap = cached("cut:$key:$px:${angle.toInt()}:$radius") {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val path = Path().apply { addRoundRect(RectF(0f, 0f, px.toFloat(), px.toFloat()), px * radius, px * radius, Path.Direction.CW) }
        c.clipPath(path)
        val cx = px / 2f; val cy = px * DISC_CENTER; val r = px / 2f
        c.save(); c.rotate(angle, cx, cy); drawFace(c, cover, cx, cy, r - 1f, context); c.restore()
        drawHub(c, cx, cy, px.toFloat())
        b
    }

    private fun drawFace(c: Canvas, cover: Bitmap?, cx: Float, cy: Float, r: Float, context: Context) {
        val face = Paint(AA)
        face.shader = if (cover != null) coverShader(cover, cx - r, cy - r, 2 * r)
            else RadialGradient(cx, cy, r, intArrayOf(0xFF3E3E44.toInt(), 0xFF2A2A2F.toInt(), 0xFF1C1C20.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, face)
        val ring = Paint(AA).apply { style = Paint.Style.STROKE }
        ring.strokeWidth = r * 0.004f + 0.8f
        ring.color = Color.argb(26, 255, 255, 255); c.drawCircle(cx, cy, r * 0.70f, ring)
        ring.color = Color.argb(16, 255, 255, 255); c.drawCircle(cx, cy, r * 0.84f, ring)
        // Very subtle dimensional rim.
        ring.strokeWidth = r * 0.028f; ring.color = Color.argb(46, 0, 0, 0); c.drawCircle(cx, cy, r - ring.strokeWidth / 2, ring)
        ring.strokeWidth = r * 0.006f; ring.color = Color.argb(40, 255, 255, 255); c.drawCircle(cx, cy, r - r * 0.03f, ring)
        if (cover == null) ContextCompat.getDrawable(context, R.drawable.ic_widget_note)?.let { g ->
            val s = (r * 0.32f).toInt(); val gy = (cy + r * 0.66f - s / 2).toInt()
            g.setBounds((cx - s / 2).toInt(), gy, (cx + s / 2).toInt(), gy + s); g.setTint(Color.argb(140, 255, 255, 255)); g.draw(c)
        }
    }

    /** Radially symmetric, so it looks still while the disc turns under it. */
    private fun drawHub(c: Canvas, cx: Float, cy: Float, side: Float) {
        c.drawCircle(cx, cy, side * 0.135f, Paint(AA).apply { color = Color.argb(200, 0xDA, 0xDA, 0xDD) })
        c.drawCircle(cx, cy, side * 0.135f, Paint(AA).apply { style = Paint.Style.STROKE; strokeWidth = side * 0.004f; color = Color.argb(90, 255, 255, 255) })
        c.drawCircle(cx, cy, side * 0.095f, Paint(AA).apply { style = Paint.Style.STROKE; strokeWidth = side * 0.006f; color = Color.argb(170, 255, 255, 255) })
        c.drawCircle(cx, cy, side * 0.02f, Paint(AA).apply { color = Color.argb(220, 0x9C, 0x9C, 0xA2) })
    }

    /** Soft diffused shadow under the disc's lower edge (static: it must not turn with the disc). */
    fun shadow(px: Int, dark: Boolean): Bitmap = cached("shadow:$px:$dark") {
        val s = maxOf(48, px / 4)   // blurred anyway: a small bitmap keeps the payload low
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val cx = s / 2f; val cy = s * (DISC_CENTER + 0.03f); val r = s / 2f
        c.drawCircle(cx, cy, r * 0.97f, Paint(AA).apply {
            color = Color.argb(if (dark) 120 else 70, 0, 0, 0); maskFilter = BlurMaskFilter(s * 0.035f, BlurMaskFilter.Blur.NORMAL)
        })
        b
    }

    fun roundedCover(cover: Bitmap?, key: String?, px: Int, radius: Float, context: Context): Bitmap = cached("rcover:$key:$px:$radius") {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(AA)
        p.shader = if (cover != null) coverShader(cover, 0f, 0f, px.toFloat())
            else LinearGradient(0f, 0f, 0f, px.toFloat(), 0xFF3A3A40.toInt(), 0xFF18181B.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(0f, 0f, px.toFloat(), px.toFloat()), px * radius, px * radius, p)
        if (cover == null) ContextCompat.getDrawable(context, R.drawable.ic_widget_note)?.let { g ->
            val s = px / 4; g.setBounds((px - s) / 2, (px - s) / 2, (px + s) / 2, (px + s) / 2); g.setTint(Color.argb(140, 255, 255, 255)); g.draw(c)
        }
        b
    }

    /** A short rounded line: dark elapsed part over a light track (or the dark player's white over charcoal). */
    fun progress(wPx: Int, hPx: Int, fraction: Float, fg: Int, bg: Int): Bitmap {
        val w = wPx.coerceAtLeast(8); val h = hPx.coerceAtLeast(2)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val r = h / 2f
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, Paint(AA).apply { color = bg })
        val x = (w * fraction.coerceIn(0f, 1f)).coerceAtLeast(if (fraction > 0f) h.toFloat() else 0f)
        if (x > 0f) c.drawRoundRect(RectF(0f, 0f, x, h.toFloat()), r, r, Paint(AA).apply { color = fg })
        return b
    }

    // ---------------- Dark Player ----------------

    /**
     * Full-bleed artwork under a controlled dark overlay: darkest behind the header, most visible in the middle,
     * dark again behind the timeline and controls; a soft vignette; a 2.6 % graphite frame with a faint top highlight;
     * corners at 14.5 % of the side. Monochrome regardless of the app's accent.
     */
    fun darkBackground(cover: Bitmap?, key: String?, px: Int, radius: Float = DARK_RADIUS): Bitmap = cached("darkbg:$key:$px:$radius") {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val s = px.toFloat()
        val outer = RectF(0f, 0f, s, s); val rad = s * radius
        c.drawRoundRect(outer, rad, rad, Paint(AA).apply { color = 0xFF1E1E20.toInt() })                    // frame
        val f = s * 0.026f
        val inner = RectF(f, f, s - f, s - f); val irad = rad - f * 0.8f
        val clip = Path().apply { addRoundRect(inner, irad, irad, Path.Direction.CW) }
        c.save(); c.clipPath(clip)
        c.drawColor(0xFF070708.toInt())
        if (cover != null) {
            c.drawRect(inner, Paint(AA).apply { shader = coverShader(cover, inner.left, inner.top, inner.width()) })
            c.drawRect(inner, Paint().apply {
                shader = LinearGradient(0f, inner.top, 0f, inner.bottom,
                    intArrayOf(0xF2050506.toInt(), 0xD9050506.toInt(), 0x8C050506.toInt(), 0x80050506.toInt(), 0xB8050506.toInt(), 0xE0050506.toInt()),
                    floatArrayOf(0f, 0.22f, 0.40f, 0.50f, 0.66f, 1f), Shader.TileMode.CLAMP)
            })
            c.drawRect(inner, Paint().apply {
                shader = RadialGradient(s * 0.58f, s * 0.6f, s * 0.75f, intArrayOf(0x00000000, 0x00000000, 0x99000000.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            })
        } else {
            c.drawRect(inner, Paint().apply {
                shader = RadialGradient(s * 0.62f, s * 0.62f, s * 0.8f, intArrayOf(0xFF1B1B1E.toInt(), 0xFF0E0E10.toInt(), 0xFF070708.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            })
        }
        c.restore()
        // Very subtle edge highlight along the top of the frame.
        c.drawRoundRect(RectF(f / 2, f / 2, s - f / 2, s - f / 2), rad - f / 2, rad - f / 2, Paint(AA).apply {
            style = Paint.Style.STROKE; strokeWidth = maxOf(1f, s * 0.004f)
            shader = LinearGradient(0f, 0f, 0f, s, 0x30FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        })
        b
    }

    fun thumb(cover: Bitmap?, key: String?, px: Int, context: Context): Bitmap = cached("thumb:$key:$px") {
        val p = px.coerceIn(48, 192)
        val b = Bitmap.createBitmap(p, p, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val r = p / 2f
        if (cover != null) c.drawCircle(r, r, r, Paint(AA).apply { shader = coverShader(cover, 0f, 0f, p.toFloat()) })
        else {
            c.drawCircle(r, r, r, Paint(AA).apply { color = 0xFF2A2A2E.toInt() })
            ContextCompat.getDrawable(context, R.drawable.ic_widget_note)?.let { g ->
                val s = (p * 0.46f).toInt(); g.setBounds((p - s) / 2, (p - s) / 2, (p + s) / 2, (p + s) / 2); g.setTint(Color.argb(160, 255, 255, 255)); g.draw(c)
            }
        }
        b
    }

    fun clear() { covers.evictAll(); rendered.evictAll() }
}
