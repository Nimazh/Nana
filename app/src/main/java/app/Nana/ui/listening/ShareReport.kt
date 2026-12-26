package app.Nana.ui.listening

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import app.Nana.R
import app.Nana.data.Art
import app.Nana.ui.components.PillButton
import app.Nana.ui.components.artModel
import app.Nana.ui.screens.NanaSheet
import app.Nana.ui.theme.Nana
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import kotlin.math.roundToInt

/** Draws a report as a picture for sharing: 1080 × 1920 or 1080 × 1080. Real numbers and local covers only. */
object ReportPicture {
    const val W = 1080
    fun draw(ctx: Context, ui: ListeningUi, story: Boolean, covers: Map<String, Bitmap>, accent: Int = 0xFFFF3B47.toInt()): Bitmap {
        val h = if (story) 1920 else 1080; val b = Bitmap.createBitmap(W, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(Color.BLACK)
        val rtl = ctx.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL; val t = ListeningText(ctx.resources, ui.cal); val r = ui.report; val m = 84f
        val bold = ResourcesCompat.getFont(ctx, R.font.jakarta_bold); val medium = ResourcesCompat.getFont(ctx, R.font.jakarta_medium)
        fun paint(size: Float, color: Int, strong: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = if (strong) bold else medium }
        val white = Color.WHITE; val grey = 0xFFA7A7A7.toInt()
        /** One or more lines inside [x0]..[x1]; returns the bottom. */
        fun text(s: String, x0: Float, x1: Float, y: Float, p: TextPaint, lines: Int = 1, center: Boolean = false, end: Boolean = false): Float { val l = StaticLayout.Builder.obtain(s, 0, s.length, p, (x1 - x0).toInt()).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).setTextDirection(if (rtl) android.text.TextDirectionHeuristics.RTL else android.text.TextDirectionHeuristics.LTR).setAlignment(if (center) Layout.Alignment.ALIGN_CENTER else if (end) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL).build(); c.save(); c.translate(x0, y); l.draw(c); c.restore(); return y + l.height }
        // Record with the ring around it.
        val cx = W / 2f; val cy = if (story) 505f else 372f; val rad = if (story) 268f else 226f; val sw = rad * 0.115f; val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = sw; strokeCap = Paint.Cap.ROUND; color = accent }
        val disc = rad - sw; c.drawCircle(cx, cy, disc, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(cx, cy, disc, 0xFF1D1D1F.toInt(), 0xFF0C0C0D.toInt(), Shader.TileMode.CLAMP) }); val g = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f; color = white }; var q = disc - 8; var k = 0; while (q > disc * 0.66f) { g.alpha = if (k % 5 == 0) 24 else 11; c.drawCircle(cx, cy, q, g); q -= 8; k++ }
        val share = if (ui.goalMs > 0 && r.knownDays > 0) r.totalMs.toFloat() / (ui.goalMs * r.knownDays) else 1f; ring.alpha = 40; c.drawCircle(cx, cy, rad, ring); ring.alpha = 255; c.drawArc(cx - rad, cy - rad, cx + rad, cy + rad, -90f, 360f * share.coerceIn(0.002f, 1f), false, ring)
        val big = t.duration(r.totalMs); val bp = paint(if (story) 88f else 74f, white, true); while (bp.measureText(big) > disc * 1.36f && bp.textSize > 34f) bp.textSize -= 2f
        val bh = bp.fontMetrics.let { it.descent - it.ascent }; text(big, cx - disc, cx + disc, cy - bh / 2 - 12, bp, center = true); text(ctx.getString(R.string.la_title), cx - disc * 0.7f, cx + disc * 0.7f, cy + bh / 2 - 4, paint(if (story) 32f else 25f, grey, false), center = true)
        text(t.title(ui.period, ui.today), m, W - m, if (story) 104f else 46f, paint(if (story) 54f else 42f, white, true), center = true)
        var y = cy + rad + sw + if (story) 30f else 26f
        t.comparison(r.comparison, r.period, ui.today)?.let { y = text(it, m, W - m, y, paint(if (story) 36f else 28f, grey, false), center = true) + if (story) 34f else 24f }
        // Top songs with covers, then artists.
        val songs = r.topTracks.take(if (story) 5 else 3); val cover = if (story) 92f else 74f
        if (story) y = text(ctx.getString(R.string.la_top_songs), m, W - m, y, paint(34f, grey, false)) + 20
        val space = (h - (if (story) 366f else 128f) - y) / songs.size.coerceAtLeast(1); val step = minOf(space, cover + if (story) 28f else 16f)
        songs.forEach { s -> val x = if (rtl) W - m - cover else m; val box = RectF(x, y, x + cover, y + cover); val clip = Path().apply { addRoundRect(box, 18f, 18f, Path.Direction.CW) }; c.save(); c.clipPath(clip); val bmp = covers[s.trackId]; if (bmp != null) { val side = minOf(bmp.width, bmp.height); c.drawBitmap(bmp, Rect((bmp.width - side) / 2, (bmp.height - side) / 2, (bmp.width + side) / 2, (bmp.height + side) / 2), box, Paint(Paint.FILTER_BITMAP_FLAG)) } else c.drawColor(0xFF232325.toInt()); c.restore()
            val time = t.duration(s.ms); val tp = paint(if (story) 32f else 27f, white, false); val tw = tp.measureText(time) + 8; val a = if (rtl) m + tw + 24 else m + cover + 26; val z = if (rtl) W - m - cover - 26 else W - m - tw - 24
            val nb = text(s.title, a, z, y + if (story) 8f else 6f, paint(if (story) 36f else 29f, white, true)); text(s.artist, a, z, nb + 4, paint(if (story) 29f else 23f, grey, false)); if (rtl) text(time, m, m + tw, y + cover / 2 - tp.textSize * 0.62f, tp, end = true) else text(time, W - m - tw, W - m, y + cover / 2 - tp.textSize * 0.62f, tp, end = true); y += step }
        if (story) { val f = buildList { r.topArtists.firstOrNull()?.let { add(ctx.getString(R.string.la_top_artist) to it.name) }; add(ctx.getString(R.string.la_streak) to ctx.resources.getQuantityString(R.plurals.la_n_days, ui.records.listening.current, ui.records.listening.current)); val best = r.qualities.filter { it.key == "LOSSLESS" || it.key == "HI_RES" || it.key == "UNCOMPRESSED" }.sumOf { it.ms }; if (best > 0) add(ctx.getString(R.string.aq_lossless) to t.number((best * 100 / r.totalMs.coerceAtLeast(1)).toInt()) + if (rtl) "٪" else "%") else r.bestDay?.takeIf { r.period.days > 1 }?.let { add(ctx.getString(R.string.la_best_day) to t.day(LocalDate.ofEpochDay(it.localDay.toLong()))) } }
            val w = (W - 2 * m) / f.size; f.forEachIndexed { i, (n, v) -> val a = if (rtl) W - m - w * (i + 1) else m + w * i; val e = text(n, a + 6, a + w - 6, 1590f, paint(27f, grey, false), 2); text(v, a + 6, a + w - 6, e + 8, paint(35f, white, true), 2) } }
        // Nana's mark.
        val my = h - if (story) 104f else 62f; val wm = paint(38f, white, true); val ww = wm.measureText("Nana"); val mx = cx - (ww + 58) / 2 + 20; c.drawCircle(mx, my, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }); c.drawCircle(mx, my, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }); c.drawText("Nana", mx + 38, my + 13, wm)
        return b
    }

    suspend fun covers(ctx: Context, ids: List<String>, artOf: (String) -> Art?): Map<String, Bitmap> = ids.mapNotNull { id -> artOf(id)?.let { a -> runCatching { (ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(artModel(a)).size(256).allowHardware(false).build()).drawable as? BitmapDrawable)?.bitmap }.getOrNull()?.let { id to it } } }.toMap()

    private fun shared(ctx: Context, name: String): File = File(ctx.cacheDir, "shared").apply { mkdirs() }.let { File(it, name) }
    /** Opens Android's share sheet. The file sits in Nana's cache and is readable only by the app the user picks. */
    private fun send(ctx: Context, f: File, type: String) { val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f); val i = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(null, uri) }; ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    suspend fun sharePicture(ctx: Context, b: Bitmap) { val f = withContext(Dispatchers.IO) { shared(ctx, "nana-listening.png").also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }; send(ctx, f, "image/png") }
    suspend fun shareHistory(ctx: Context, repo: app.Nana.listening.ListeningRepository) { val f = withContext(Dispatchers.IO) { repo.flush(); shared(ctx, "nana-listening-history.csv").also { f -> f.bufferedWriter().use { w -> repo.exportCsv(w) } } }; send(ctx, f, "text/csv") }
    /** The shown period as a small table. */
    fun csv(ui: ListeningUi, t: ListeningText): String = buildString {
        fun row(vararg v: Any) { append(v.joinToString(",") { app.Nana.listening.ListeningRepository.cell(it.toString()) }); append('\n') }
        fun min(ms: Long) = String.format(java.util.Locale.ROOT, "%.1f", ms / 60_000.0)
        val r = ui.report
        append('\uFEFF'); row("section", "name", "detail", "minutes", "plays"); row("total", r.period.from, r.period.to, min(r.totalMs), r.topTracks.sumOf { it.plays }); r.bars.forEach { row("time", if (it.hour >= 0) "%02d:00".format(java.util.Locale.ROOT, it.hour) else it.from, if (it.known) "" else "no data", if (it.known) min(it.ms) else "", "") }
        r.topTracks.forEach { row("song", it.title, it.artist, min(it.ms), it.plays) }; r.topArtists.forEach { row("artist", it.name, "", min(it.ms), it.plays) }; r.topAlbums.forEach { row("album", it.title, it.artist, min(it.ms), "") }; r.qualities.forEach { row("source quality", it.key, "", min(it.ms), "") }; r.codecs.forEach { row("codec", it.key.ifEmpty { "unknown" }, "", min(it.ms), "") }; r.routes.forEach { row("output", it.key, "", min(it.ms), "") } }
    suspend fun shareTable(ctx: Context, ui: ListeningUi) { val f = withContext(Dispatchers.IO) { shared(ctx, "nana-listening-report.csv").also { it.writeText(csv(ui, ListeningText(ctx.resources, ui.cal))) } }; send(ctx, f, "text/csv") }
}

@Composable
fun ShareSheet(ui: ListeningUi, artOf: (String) -> Art?, onDismiss: () -> Unit) = NanaSheet(onDismiss) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); var story by remember { mutableStateOf(true) }; val accent = Nana.Accent; val color = remember(accent) { android.graphics.Color.argb(255, (accent.red * 255).roundToInt(), (accent.green * 255).roundToInt(), (accent.blue * 255).roundToInt()) }
    val shot = remember { ui }; var picture by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(story) { picture = withContext(Dispatchers.Default) { ReportPicture.draw(ctx, shot, story, ReportPicture.covers(ctx, shot.report.topTracks.take(5).map { it.trackId }, artOf), color) } }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.la_share), style = MaterialTheme.typography.titleLarge, color = Nana.Text, modifier = Modifier.fillMaxWidth().semantics { heading() }); Spacer(Modifier.height(12.dp))
        Row(Modifier.background(Nana.Raised2, CircleShape).padding(3.dp)) { listOf(true to R.string.la_share_story, false to R.string.la_share_square).forEach { (v, n) -> val on = v == story; Box(Modifier.heightIn(min = 40.dp).clip(CircleShape).background(if (on) Nana.Accent else androidx.compose.ui.graphics.Color.Transparent).selectable(on, role = Role.Tab) { story = v }.padding(horizontal = 20.dp), contentAlignment = Alignment.Center) { Text(stringResource(n), style = MaterialTheme.typography.labelLarge, color = if (on) Nana.OnAccent else Nana.Text) } } }
        Spacer(Modifier.height(14.dp)); Box(Modifier.height(380.dp), contentAlignment = Alignment.Center) { picture?.let { Image(it.asImageBitmap(), stringResource(R.string.la_share_image), Modifier.fillMaxHeight().aspectRatio(it.width.toFloat() / it.height, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(18.dp)), contentScale = ContentScale.Fit) } }
        Spacer(Modifier.height(14.dp)); PillButton(stringResource(R.string.la_share_image), { picture?.let { b -> scope.launch { ReportPicture.sharePicture(ctx, b) } } }, Modifier.fillMaxWidth(), icon = Icons.Rounded.IosShare); Spacer(Modifier.height(8.dp)); PillButton(stringResource(R.string.la_share_csv), { scope.launch { ReportPicture.shareTable(ctx, shot) } }, Modifier.fillMaxWidth(), primary = false); Spacer(Modifier.height(10.dp)); Text(stringResource(R.string.la_share_note), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
    }
}
