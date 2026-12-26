@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.Nana.ui.audio

import android.media.AudioFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import app.Nana.R
import app.Nana.audio.*
import app.Nana.data.Track
import app.Nana.ui.components.PillButton
import app.Nana.ui.components.formatTime
import app.Nana.ui.theme.Nana
import app.Nana.ui.theme.Tabular

@Composable fun qualityName(q: AudioQuality) = stringResource(when (q) { AudioQuality.STANDARD -> R.string.aq_standard; AudioQuality.HIGH -> R.string.aq_high; AudioQuality.LOSSLESS -> R.string.aq_lossless; AudioQuality.HI_RES -> R.string.aq_hires; AudioQuality.UNCOMPRESSED -> R.string.aq_uncompressed; AudioQuality.UNKNOWN -> R.string.aq_unknown })

/** The one-line label: codec, and the number that says most about it. Empty while nothing is known. */
@Composable
fun qualityLabel(i: AudioInfo): String = when (i.quality) {
    AudioQuality.HI_RES -> stringResource(R.string.aq_hires) + " · " + AudioLabels.short(i)
    AudioQuality.LOSSLESS -> i.codec + " · " + stringResource(R.string.aq_lossless)
    AudioQuality.UNCOMPRESSED -> i.codec + if (i.bitDepth > 0) " · " + AudioLabels.short(i) else ""
    AudioQuality.UNKNOWN -> i.codec
    else -> i.codec + " · " + AudioLabels.bitrate(i.bitrate)
}

/** Three strokes of a wave between two grooves: whole for lossless, broken for lossy. Drawn for Nana. */
@Composable
private fun QualityGlyph(whole: Boolean, color: Color, size: Dp = 13.dp) = Box(Modifier.size(size).drawBehind {
    val w = this.size.width; val h = this.size.height; val s = Stroke(w * 0.13f, cap = StrokeCap.Round); val p = Path().apply { moveTo(w * 0.06f, h * 0.5f); cubicTo(w * 0.22f, -h * 0.12f, w * 0.34f, -h * 0.12f, w * 0.5f, h * 0.5f); if (whole) cubicTo(w * 0.66f, h * 1.12f, w * 0.78f, h * 1.12f, w * 0.94f, h * 0.5f) }
    drawPath(p, color, style = s); if (!whole) { drawCircle(color, w * 0.075f, Offset(w * 0.64f, h * 0.84f)); drawCircle(color, w * 0.075f, Offset(w * 0.90f, h * 0.56f)) }
})

/** Now Playing's badge, between the two times under the seek bar. Clear glass over the gradient: tint and rim, no blur. */
@Composable
fun QualityBadge(info: AudioInfo?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    if (info == null || !info.known) return
    val label = qualityLabel(info); val spoken = stringResource(R.string.aq_badge_cd, label); val lossless = info.compression == Compression.LOSSLESS || info.compression == Compression.PCM
    Row(modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = spoken }.drawBehind { val r = CornerRadius(size.height / 2); drawRoundRect(Color.White, cornerRadius = r, alpha = 0.10f); drawRoundRect(Color.White, Offset(0.5f, 0.5f), Size(size.width - 1f, size.height - 1f), r, alpha = 0.20f, style = Stroke(1f)) }.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        QualityGlyph(lossless, Nana.Text); Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium.merge(Tabular).copy(textDirection = TextDirection.Content), color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics { })
    }
}

/** For lists: just the codec, or Hi-Res. */
@Composable
fun FormatTag(i: AudioInfo?) { if (i == null || !i.known) return; Text(if (i.quality == AudioQuality.HI_RES) "Hi-Res" else i.codec, style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr), color = if (i.compression == Compression.LOSSLESS || i.compression == Compression.PCM) Nana.Text else Nana.Muted, maxLines = 1) }

// ---------------- the panel ----------------

@Composable private fun Line(name: String, value: String, strong: Boolean = false) { if (value.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) { Text(name, style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, modifier = Modifier.weight(0.44f)); Text(value, style = MaterialTheme.typography.bodyMedium.merge(Tabular).copy(textDirection = TextDirection.Content), color = if (strong) Nana.Accent else Nana.Text, textAlign = startSide(), modifier = Modifier.weight(0.56f)) } }
/** Latin values keep their own reading direction but stand where the column starts, also in Persian. */
@Composable private fun startSide() = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) androidx.compose.ui.text.style.TextAlign.Right else androidx.compose.ui.text.style.TextAlign.Left
private fun joined(parts: List<String>) = parts.filter { it.isNotEmpty() }.joinToString(" · ") { "\u2068$it\u2069" }

/** One stage. The rail on the side joins the stages like a signal line. */
@Composable
private fun Stage(title: String, last: Boolean = false, content: @Composable ColumnScope.() -> Unit) { val rail = Nana.Text; val dot = Nana.Accent; val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    Column(Modifier.fillMaxWidth().drawBehind { val x = if (rtl) size.width - 5.dp.toPx() else 5.dp.toPx(); if (!last) drawLine(rail, Offset(x, 18.dp.toPx()), Offset(x, size.height + 4.dp.toPx()), 1.5.dp.toPx(), alpha = 0.22f); drawCircle(dot, 4.dp.toPx(), Offset(x, 10.dp.toPx())) }.padding(start = 24.dp, bottom = 20.dp)) { Text(title, style = MaterialTheme.typography.titleSmall, color = Nana.Text, modifier = Modifier.semantics { heading() }); Spacer(Modifier.height(4.dp)); content() } }

@Composable private fun channels(n: Int) = when (n) { 0 -> ""; 1 -> stringResource(R.string.aq_mono); 2 -> stringResource(R.string.aq_stereo); 6 -> "5.1"; 8 -> "7.1"; else -> stringResource(R.string.aq_n_channels, n) }
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
@Composable private fun pcmName(encoding: Int) = when (encoding) { C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> stringResource(R.string.aq_pcm16); C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> stringResource(R.string.aq_pcm24); C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> stringResource(R.string.aq_pcm32); C.ENCODING_PCM_FLOAT -> stringResource(R.string.aq_float); else -> "" }
@Composable fun routeName(k: RouteKind) = stringResource(when (k) { RouteKind.SPEAKER -> R.string.aq_r_speaker; RouteKind.WIRED -> R.string.aq_r_wired; RouteKind.USB -> R.string.aq_r_usb; RouteKind.BLUETOOTH -> R.string.aq_r_bluetooth; RouteKind.HDMI -> R.string.aq_r_hdmi; RouteKind.OTHER -> R.string.aq_r_other; RouteKind.UNKNOWN -> R.string.aq_r_unknown })
@Composable fun bitPerfectName(b: BitPerfect) = stringResource(when (b) { BitPerfect.OFF -> R.string.aq_bp_off; BitPerfect.UNSUPPORTED -> R.string.aq_bp_unsupported; BitPerfect.AVAILABLE -> R.string.aq_bp_available; BitPerfect.REQUESTED -> R.string.aq_bp_requested; BitPerfect.ACTIVE -> R.string.aq_bp_active; BitPerfect.FALLBACK -> R.string.aq_bp_fallback; BitPerfect.UNVERIFIED -> R.string.aq_bp_unverified })
@Composable fun modeName(m: AudioMode) = stringResource(when (m) { AudioMode.AUTOMATIC -> R.string.aq_m_auto; AudioMode.HIGH_FIDELITY -> R.string.aq_m_hifi; AudioMode.PURE -> R.string.aq_m_pure; AudioMode.COMPATIBILITY -> R.string.aq_m_compat })
@Composable private fun noteText(n: PathNote) = stringResource(when (n) {
    PathNote.SOURCE_LOSSLESS -> R.string.aq_n_lossless; PathNote.SOURCE_LOSSY -> R.string.aq_n_lossy; PathNote.SOURCE_DAMAGED -> R.string.aq_n_damaged; PathNote.NOT_PLAYABLE -> R.string.aq_n_unplayable; PathNote.PROCESSED -> R.string.aq_n_processed; PathNote.BLUETOOTH -> R.string.aq_n_bluetooth
    PathNote.RATE_LOWER -> R.string.aq_n_rate_lower; PathNote.RATE_CHANGED -> R.string.aq_n_rate_changed; PathNote.BITS_ROUNDED -> R.string.aq_n_rounded; PathNote.SPEAKER_MIXER -> R.string.aq_n_mixer; PathNote.FINAL_UNKNOWN -> R.string.aq_n_final; PathNote.USB_ACTIVE -> R.string.aq_n_usb_active; PathNote.USB_FALLBACK -> R.string.aq_n_usb_fallback; PathNote.FELL_BACK -> R.string.aq_n_fell_back; PathNote.ROUTE_GUESSED -> R.string.aq_n_guessed; PathNote.PRECISE -> R.string.aq_n_precise })
private fun times(v: Float) = String.format(java.util.Locale.ROOT, "%.2f×", v)

/**
 * The way of the sound from file to device. [path] is null for a song that isn't playing: then only the file is described.
 * Every line is something that was read or reported; what Android doesn't say is named as unknown.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
@Composable
fun AudioPathContent(track: Track?, info: AudioInfo?, path: AudioPathState?, onSettings: (() -> Unit)? = null) {
    val live = path?.out != null
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
        Text(stringResource(if (path != null) R.string.aq_title else R.string.aq_info), style = MaterialTheme.typography.titleLarge, color = Nana.Text, modifier = Modifier.semantics { heading() })
        if (track != null) Text(track.title + " · " + track.artist, style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(18.dp))
        Stage(stringResource(R.string.aq_source), last = !live) {
            if (info == null || !info.known) Text(stringResource(when (info?.problem) { AudioInfo.UNREADABLE -> R.string.aq_p_unreadable; AudioInfo.DAMAGED -> R.string.aq_p_damaged; null -> R.string.aq_unknown; else -> R.string.aq_p_unrecognized }), style = MaterialTheme.typography.bodyMedium, color = Nana.Muted)
            if (info != null) {
                if (info.known) Line(stringResource(R.string.aq_quality), qualityName(info.quality), strong = true)
                Line(stringResource(R.string.aq_codec), listOf(info.codec, info.profile).filter { it.isNotEmpty() }.joinToString(" ")); Line(stringResource(R.string.aq_container), info.container)
                Line(stringResource(R.string.aq_bits), AudioLabels.bits(info)); Line(stringResource(R.string.aq_rate), AudioLabels.rate(info.sampleRate)); Line(stringResource(R.string.aq_channels), channels(info.channels))
                val mode = when (info.bitrateMode) { BitrateMode.CONSTANT -> stringResource(R.string.aq_cbr); BitrateMode.VARIABLE -> stringResource(R.string.aq_vbr); BitrateMode.AVERAGE -> stringResource(R.string.aq_avg); else -> "" }
                Line(stringResource(R.string.aq_bitrate), AudioLabels.bitrate(info.bitrate).let { if (it.isEmpty() || mode.isEmpty()) it else "$it ($mode)" })
                if (!live) { Line(stringResource(R.string.aq_duration), if (info.durationMs > 0) formatTime(info.durationMs) else ""); if (info.sizeBytes > 0) Line(stringResource(R.string.aq_size), String.format(java.util.Locale.ROOT, "%.1f MB", info.sizeBytes / 1e6)) }
            }
        }
        if (path != null && live) {
            val d = path.decoded; val out = path.out!!; val x = path.processing
            Stage(stringResource(R.string.aq_decoder)) {
                val name = when { d == null -> stringResource(R.string.aq_unknown); d.decoder.isEmpty() && d.pcm != 0 -> stringResource(R.string.aq_no_decoder); d.decoder == AlacMedia3Decoder.NAME -> stringResource(R.string.aq_nana_alac); else -> d.decoder.ifEmpty { stringResource(R.string.aq_unknown) } }
                Text(name + when (d?.software) { true -> if (d.decoder == AlacMedia3Decoder.NAME) "" else " · " + stringResource(R.string.aq_software); false -> " · " + stringResource(R.string.aq_hardware); null -> "" }, style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content), color = Nana.Text)
                if (d != null && d.pcm != 0) Text(stringResource(R.string.aq_decodes_to, pcmName(d.pcm)) + if (d.rounded) " · " + stringResource(R.string.aq_rounded) else "", style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
                path.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Nana.Accent) }
            }
            Stage(stringResource(R.string.aq_processing)) {
                if (x.untouched && !x.fades) Text(stringResource(R.string.aq_none), style = MaterialTheme.typography.bodyMedium, color = Nana.Text) else { val on = stringResource(R.string.aq_on)
                    if (x.equalizer) Line(stringResource(R.string.aq_eq), on); if (x.bassBoost) Line(stringResource(R.string.aq_bass), on); if (x.gain != 1f) Line(stringResource(R.string.aq_gain), String.format(java.util.Locale.ROOT, "%.1f dB", 20 * kotlin.math.log10(x.gain.coerceAtLeast(0.001f))))
                    if (x.speed != 1f) Line(stringResource(R.string.aq_speed), times(x.speed)); if (x.pitch != 1f) Line(stringResource(R.string.aq_pitch), times(x.pitch)); if (x.skipSilence) Line(stringResource(R.string.aq_silence), on); if (x.fades) Line(stringResource(R.string.aq_fades), on) }
            }
            Stage(stringResource(R.string.aq_output)) { Line(stringResource(R.string.aq_mode), modeName(path.mode)); Text(joined(listOf(pcmName(if (out.encoding == AudioFormat.ENCODING_PCM_FLOAT) C.ENCODING_PCM_FLOAT else out.encoding), AudioLabels.rate(out.sampleRate), channels(out.channels))), style = MaterialTheme.typography.bodyMedium.merge(Tabular), color = Nana.Text) }
            Stage(stringResource(R.string.aq_device), last = true) {
                Text(routeName(path.route.kind) + if (path.route.name.isNotEmpty()) " · " + path.route.name else "", style = MaterialTheme.typography.bodyMedium, color = Nana.Text)
                if (path.route.kind == RouteKind.SPEAKER && path.mixerRate > 0) Text(stringResource(R.string.aq_mixer, AudioLabels.rate(path.mixerRate)), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
                if (path.route.kind == RouteKind.BLUETOOTH) Line(stringResource(R.string.aq_bt_codec), stringResource(R.string.aq_bt_hidden)); if (path.route.kind == RouteKind.USB) Line(stringResource(R.string.aq_bp), bitPerfectName(path.bitPerfect), strong = path.bitPerfect == BitPerfect.ACTIVE)
                if (path.bitPerfect != BitPerfect.ACTIVE) Line(stringResource(R.string.aq_final), stringResource(R.string.aq_final_unknown))
            }
        } else if (path != null) Text(stringResource(R.string.aq_waiting), style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, modifier = Modifier.padding(bottom = 14.dp))
        val notes = pathNotes(info, path ?: AudioPathState())
        if (notes.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 2.dp, bottom = 12.dp)) { notes.forEach { Text(noteText(it), style = MaterialTheme.typography.bodySmall, color = Nana.Muted) } }
        if (onSettings != null) { Spacer(Modifier.height(4.dp)); PillButton(stringResource(R.string.aq_mode) + ": " + modeName(path?.mode ?: AudioMode.AUTOMATIC), onSettings, primary = false) }
    }
}

// ---------------- library filter ----------------

@Composable private fun Chip(label: String, on: Boolean, f: (Boolean) -> Unit) = Box(Modifier.heightIn(min = 42.dp).clip(CircleShape).background(if (on) Nana.Accent else Nana.Raised2).toggleable(on, role = Role.Checkbox, onValueChange = f).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) Nana.OnAccent else Nana.Text) }
@Composable private fun Chips(title: String, content: @Composable FlowRowScope.() -> Unit) { Text(title, style = MaterialTheme.typography.bodySmall, color = Nana.Muted, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)); FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) }
private fun <T> Set<T>.with(v: T, on: Boolean) = if (on) this + v else this - v

/** Offers only what the library really contains. */
@Composable
fun AudioFilterContent(filter: AudioFilter, infos: List<AudioInfo>, matches: Int, onChange: (AudioFilter) -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
        Text(stringResource(R.string.aq_filter), style = MaterialTheme.typography.titleLarge, color = Nana.Text, modifier = Modifier.semantics { heading() })
        Chips(stringResource(R.string.aq_f_kind)) { listOf(AudioFilter.Kind.LOSSLESS to R.string.aq_lossless, AudioFilter.Kind.HI_RES to R.string.aq_hires, AudioFilter.Kind.UNCOMPRESSED to R.string.aq_uncompressed, AudioFilter.Kind.LOSSY to R.string.aq_lossy, AudioFilter.Kind.UNKNOWN to R.string.aq_unknown).forEach { (k, n) -> Chip(stringResource(n), k in filter.kinds) { onChange(filter.copy(kinds = filter.kinds.with(k, it))) } } }
        val codecs = remember(infos) { infos.filter { it.known }.groupingBy { it.codec }.eachCount().entries.sortedByDescending { it.value }.map { it.key } }; val rates = remember(infos) { infos.map { it.sampleRate }.filter { it > 0 }.distinct().sorted() }; val bits = remember(infos) { infos.map { it.bitDepth }.filter { it > 0 }.distinct().sorted() }
        if (codecs.size > 1) Chips(stringResource(R.string.aq_codec)) { codecs.forEach { c -> Chip(c, c in filter.codecs) { onChange(filter.copy(codecs = filter.codecs.with(c, it))) } } }
        if (rates.size > 1) Chips(stringResource(R.string.aq_rate)) { rates.forEach { c -> Chip(AudioLabels.rate(c), c in filter.rates) { onChange(filter.copy(rates = filter.rates.with(c, it))) } } }
        if (bits.size > 1) Chips(stringResource(R.string.aq_bits)) { bits.forEach { c -> Chip("$c-bit", c in filter.bits) { onChange(filter.copy(bits = filter.bits.with(c, it))) } } }
        Chips(stringResource(R.string.aq_bitrate)) { listOf(AudioFilter.BitrateBand.LOW to "< 128 kbps", AudioFilter.BitrateBand.MIDDLE to "128–249 kbps", AudioFilter.BitrateBand.HIGH to "250–400 kbps", AudioFilter.BitrateBand.VERY_HIGH to "> 400 kbps").forEach { (k, n) -> Chip(n, filter.bitrate == k) { onChange(filter.copy(bitrate = if (it) k else null)) } } }
        Spacer(Modifier.height(12.dp)); Text(stringResource(R.string.aq_filter_note), style = MaterialTheme.typography.bodySmall, color = Nana.Muted); Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { PillButton(stringResource(R.string.aq_show_n, matches), onDone, Modifier.weight(1f)); if (filter.active) PillButton(stringResource(R.string.aq_filter_clear), { onChange(AudioFilter()) }, primary = false) }
    }
}
