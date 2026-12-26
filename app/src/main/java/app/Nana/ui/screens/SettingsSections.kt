package app.Nana.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.Nana.R
import app.Nana.data.*
import app.Nana.playback.EqPresets
import app.Nana.ui.components.CenteredTopBar
import app.Nana.ui.components.formatTime
import app.Nana.ui.theme.*
import kotlinx.coroutines.delay
import java.text.NumberFormat
import kotlin.math.roundToInt

/** A Settings detail screen: back button, the status bar respected, then grouped content. */
@Composable
fun SettingsDetail(
    page: SettingsPage,
    state: SettingsState,
    actions: SettingsActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
) {
    val title = stringResource(when (page) {
        SettingsPage.PLAYBACK -> R.string.settings_playback; SettingsPage.AUDIO -> R.string.aq_title; SettingsPage.LISTENING -> R.string.la_title; SettingsPage.SOUND -> R.string.settings_sound
        SettingsPage.LIBRARY -> R.string.settings_library_page; SettingsPage.LYRICS -> R.string.settings_lyrics
        SettingsPage.APPEARANCE -> R.string.settings_appearance; SettingsPage.NOTIFICATION -> R.string.settings_notification
        SettingsPage.WIDGETS -> R.string.settings_widgets
        SettingsPage.BACKUP -> R.string.settings_backup; SettingsPage.DIAGNOSTICS -> R.string.settings_diagnostics
        SettingsPage.ABOUT -> R.string.settings_about; SettingsPage.LICENSES -> R.string.settings_licenses
    })
    LazyColumn(modifier.fillMaxSize().themedBackground(), state = listState, contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
        item { CenteredTopBar(title, Modifier.statusBarsPadding(), onBack = actions.onBack) }
        when (page) {
            SettingsPage.PLAYBACK -> playback(state, actions)
            SettingsPage.AUDIO -> audio(state, actions)
            SettingsPage.LISTENING -> listening(state, actions)
            SettingsPage.SOUND -> sound(state, actions)
            SettingsPage.LIBRARY -> library(state, actions)
            SettingsPage.LYRICS -> lyrics(state, actions)
            SettingsPage.APPEARANCE -> appearance(state, actions)
            SettingsPage.WIDGETS -> widgets(state, actions)
            SettingsPage.NOTIFICATION -> notification(state, actions)
            SettingsPage.BACKUP -> backup(state, actions)
            SettingsPage.DIAGNOSTICS -> diagnostics(state, actions)
            SettingsPage.ABOUT -> about(state, actions)
            SettingsPage.LICENSES -> licenses()
        }
    }
}

// ---------------- Playback ----------------

private fun LazyListScope.playback(s: SettingsState, a: SettingsActions) {
    val p = s.prefs.playback
    item { SettingsGroup(stringResource(R.string.grp_transitions), footer = stringResource(R.string.gapless_note)) {
        SwitchRow(stringResource(R.string.fade_play), stringResource(R.string.fade_play_body), p.fadePlayPause, { v -> a.onPlayback { it.copy(fadePlayPause = v) } })
        RowDivider()
        SwitchRow(stringResource(R.string.fade_skip), stringResource(R.string.fade_skip_body), p.fadeSkip, { v -> a.onPlayback { it.copy(fadeSkip = v) } })
    } }
    item { SettingsGroup(stringResource(R.string.grp_speed)) {
        SliderRow(stringResource(R.string.speed), p.speed, 0.5f..2f, 29, ::speedLabel, { v -> a.onPlayback { it.copy(speed = (v * 20).roundToInt() / 20f) } })
        SliderRow(stringResource(R.string.pitch), p.pitch, 0.5f..2f, 29, ::speedLabel, { v -> a.onPlayback { it.copy(pitch = (v * 20).roundToInt() / 20f) } })
        ActionRow(stringResource(R.string.reset_speed), null, { a.onPlayback { it.copy(speed = 1f, pitch = 1f) } }, enabled = p.speed != 1f || p.pitch != 1f)
        RowDivider()
        SwitchRow(stringResource(R.string.skip_silence), stringResource(R.string.skip_silence_body), p.skipSilence, { v -> a.onPlayback { it.copy(skipSilence = v) } })
    } }
    item { SettingsGroup(stringResource(R.string.grp_volume)) {
        ChoiceRow(stringResource(R.string.normalization), stringResource(R.string.normalization_body),
            listOf(Normalization.OFF to stringResource(R.string.toggle_off), Normalization.TRACK to stringResource(R.string.norm_track), Normalization.ALBUM to stringResource(R.string.norm_album)),
            p.normalization, { v -> a.onPlayback { it.copy(normalization = v) } })
        RowDivider()
        ChoiceRow(stringResource(R.string.focus), stringResource(R.string.focus_body),
            listOf(FocusMode.DUCK to stringResource(R.string.focus_duck), FocusMode.PAUSE to stringResource(R.string.focus_pause)),
            p.focus, { v -> a.onPlayback { it.copy(focus = v) } })
    } }
    item { SettingsGroup(stringResource(R.string.grp_headphones)) {
        SwitchRow(stringResource(R.string.pause_disconnect), stringResource(R.string.pause_disconnect_body), p.pauseOnDisconnect, { v -> a.onPlayback { it.copy(pauseOnDisconnect = v) } })
        RowDivider()
        SwitchRow(stringResource(R.string.resume_bt), stringResource(R.string.resume_bt_body), p.resumeOnBluetooth && p.pauseOnDisconnect,
            { v -> a.onPlayback { it.copy(resumeOnBluetooth = v) } }, enabled = p.pauseOnDisconnect)
    } }
    item { SettingsGroup(null) {
        NavRow(Icons.Rounded.Bedtime, stringResource(R.string.sleep_timer), sleepSummary(s), a.onOpenSleep)
    } }
}

@Composable
private fun sleepSummary(s: SettingsState): String {
    val st = s.sleep ?: return stringResource(R.string.toggle_off)
    if (st.endOfTrack) return stringResource(R.string.sleep_end_of_track_on)
    var left by remember(st) { mutableStateOf(s.sleepRemainingMs()) }
    LaunchedEffect(st) { while (true) { left = s.sleepRemainingMs(); delay(1000) } }
    return stringResource(R.string.sleep_left, formatTime(left ?: 0))
}

// ---------------- Sound ----------------

private fun LazyListScope.sound(s: SettingsState, a: SettingsActions) {
    val caps = s.effects
    val eq = s.prefs.eq
    when {
        caps == null -> item { SettingsGroup(null) { NoteRow(stringResource(R.string.eq_loading)) } }
        !caps.eqSupported -> item { SettingsGroup(null) { NoteRow(stringResource(R.string.eq_unsupported), Icons.Rounded.Block) } }
        else -> {
            item { SettingsGroup(null) {
                SwitchRow(stringResource(R.string.equalizer), stringResource(R.string.equalizer_body), eq.enabled, { v -> a.onEq { it.copy(enabled = v) } })
            } }
            item { SettingsGroup(stringResource(R.string.grp_presets)) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (EqPresets.curves.keys + "custom").forEach { key ->
                        val on = eq.preset == key
                        val label = stringResource(presetLabel(key))
                        Box(
                            Modifier.heightIn(min = 40.dp).clip(CircleShape).background(if (on) Nana.Accent else Nana.Raised2)
                                .clickable(enabled = eq.enabled && key != "custom", role = Role.RadioButton) { a.onEq { it.copy(preset = key, bands = emptyList()) } }
                                .semantics { selected = on }.padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) Nana.OnAccent else if (eq.enabled) Nana.Text else Nana.Disabled) }
                    }
                }
            } }
            item { SettingsGroup(stringResource(R.string.grp_bands)) {
                val levels = if (eq.bands.size == caps.centersHz.size) eq.bands else EqPresets.levels(eq.preset, caps.centersHz, caps.minMb, caps.maxMb)
                caps.centersHz.forEachIndexed { i, hz ->
                    SliderRow(
                        hzLabel(hz), levels[i] / 100f, caps.minMb / 100f..caps.maxMb / 100f, 0,
                        { v -> (if (v > 0.05f) "+" else "") + String.format(java.util.Locale.ROOT, "%.1f dB", v) },
                        { v -> a.onEq { e -> e.copy(preset = "custom", bands = levels.toMutableList().also { it[i] = (v * 100).roundToInt() }) } },
                        enabled = eq.enabled,
                    )
                }
                if (caps.bassSupported) {
                    RowDivider()
                    SliderRow(stringResource(R.string.bass_boost), eq.bassBoost / 10f, 0f..100f, 0, { "${it.roundToInt()} %" },
                        { v -> a.onEq { it.copy(bassBoost = (v * 10).roundToInt()) } }, enabled = eq.enabled)
                }
            } }
        }
    }
    item { SettingsGroup(null) {
        if (s.systemEqAvailable) ActionRow(stringResource(R.string.system_eq), stringResource(R.string.system_eq_body), a.onOpenSystemEq, icon = Icons.AutoMirrored.Rounded.OpenInNew)
        else NoteRow(stringResource(R.string.system_eq_none))
    } }
}

private fun hzLabel(hz: Int) = if (hz >= 1000) String.format(java.util.Locale.ROOT, if (hz % 1000 == 0) "%.0f kHz" else "%.1f kHz", hz / 1000f) else "$hz Hz"

// ---------------- Audio quality ----------------

private fun LazyListScope.audio(s: SettingsState, a: SettingsActions) {
    val p = s.prefs.audio
    item { SettingsGroup(stringResource(R.string.aq_mode)) {
        listOf(Triple(app.Nana.audio.AudioMode.AUTOMATIC, R.string.aq_m_auto, R.string.aq_m_auto_body), Triple(app.Nana.audio.AudioMode.HIGH_FIDELITY, R.string.aq_m_hifi, R.string.aq_m_hifi_body), Triple(app.Nana.audio.AudioMode.PURE, R.string.aq_m_pure, R.string.aq_m_pure_body), Triple(app.Nana.audio.AudioMode.COMPATIBILITY, R.string.aq_m_compat, R.string.aq_m_compat_body)).forEachIndexed { i, (m, name, body) ->
            if (i > 0) RowDivider()
            Row(Modifier.fillMaxWidth().selectable(p.mode == m, role = Role.RadioButton) { if (p.mode != m) a.onAudioMode(m) }.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(stringResource(name), style = MaterialTheme.typography.titleSmall, color = Nana.Text); Text(stringResource(body), style = MaterialTheme.typography.bodySmall, color = Nana.Muted) }
                RadioButton(p.mode == m, null, colors = RadioButtonDefaults.colors(selectedColor = Nana.Accent, unselectedColor = Nana.Muted), modifier = Modifier.padding(start = 10.dp))
            }
        }
    } }
    item { SettingsGroup(null) { NavRow(Icons.Rounded.Route, stringResource(R.string.aq_live), stringResource(R.string.aq_live_body), a.onAudioPath) } }
    item { SettingsGroup(stringResource(R.string.aq_usb), footer = stringResource(R.string.aq_bp_body)) {
        val state = s.audioPath.bitPerfect
        SwitchRow(stringResource(R.string.aq_bp_title), if (s.bitPerfectOffered) app.Nana.ui.audio.bitPerfectName(state) else stringResource(R.string.aq_bp_none), p.bitPerfect, a.onBitPerfect, enabled = s.bitPerfectOffered || p.bitPerfect)
    } }
    item { SettingsGroup(null, footer = stringResource(R.string.aq_rule)) {
        SwitchRow(stringResource(R.string.aq_badges), s.audioScan?.let { stringResource(R.string.aq_scan, it.first, it.second) } ?: stringResource(R.string.aq_badges_body), p.badges, { v -> a.onAudio { it.copy(badges = v) } })
    } }
}

// ---------------- Listening activity ----------------

private fun LazyListScope.listening(s: SettingsState, a: SettingsActions) {
    val l = s.prefs.listening
    item { SettingsGroup(null) { NavRow(Icons.Rounded.DonutLarge, stringResource(R.string.la_open), null, a.onOpenListening) } }
    item { SettingsGroup(null) {
        SwitchRow(stringResource(R.string.la_set_record), stringResource(R.string.la_set_record_body), l.record, { v -> a.onListening { it.copy(record = v) } }); RowDivider()
        SwitchRow(stringResource(R.string.la_set_private), stringResource(R.string.la_set_private_body), l.private, { v -> a.onListening { it.copy(private = v) } }, enabled = l.record)
    } }
    item { SettingsGroup(stringResource(R.string.la_goal), footer = stringResource(R.string.la_goal_body)) {
        val none = stringResource(R.string.la_goal_none); val names = (0..48).map { if (it == 0) none else minutes(it * 5) }
        SliderRow(stringResource(R.string.la_goal), l.goalMin.toFloat().coerceAtMost(240f), 0f..240f, 47, { names[(it / 5).roundToInt().coerceIn(0, 48)] }, { v -> a.onListening { it.copy(goalMin = (v / 5).roundToInt() * 5) } })
    } }
    item { SettingsGroup(stringResource(R.string.la_calendar)) {
        ChoiceRow(stringResource(R.string.la_set_calendar), null, listOf(CalendarChoice.AUTO to stringResource(R.string.la_cal_auto), CalendarChoice.GREGORIAN to stringResource(R.string.la_cal_greg), CalendarChoice.PERSIAN to stringResource(R.string.la_cal_fa)), l.calendar, { v -> a.onListening { it.copy(calendar = v) } }); RowDivider()
        ChoiceRow(stringResource(R.string.la_set_week), null, listOf(WeekStart.AUTO to stringResource(R.string.la_cal_auto), WeekStart.SATURDAY to stringResource(R.string.la_sat), WeekStart.SUNDAY to stringResource(R.string.la_sun), WeekStart.MONDAY to stringResource(R.string.la_mon)), l.weekStart, { v -> a.onListening { it.copy(weekStart = v) } })
    } }
    item { SettingsGroup(stringResource(R.string.grp_data), footer = stringResource(R.string.la_backup_note)) {
        ChoiceRow(stringResource(R.string.la_set_keep), null, listOf(0 to stringResource(R.string.la_keep_all), 730 to stringResource(R.string.la_keep_2y), 365 to stringResource(R.string.la_keep_1y), 90 to stringResource(R.string.la_keep_90)), l.keepDays, { v -> if (v != l.keepDays) a.onKeepHistory(v) }); RowDivider()
        ActionRow(stringResource(R.string.la_set_export), stringResource(R.string.la_set_export_body), a.onExportListening, icon = Icons.Rounded.SaveAlt); RowDivider()
        ActionRow(stringResource(R.string.la_set_clear), stringResource(R.string.la_set_clear_body), a.onClearListening, destructive = true)
    } }
    item { SettingsGroup(stringResource(R.string.la_set_how)) { NoteRow(stringResource(R.string.la_set_how_body)) } }
}

// ---------------- Library ----------------

private fun LazyListScope.library(s: SettingsState, a: SettingsActions) {
    val lp = s.prefs.library
    val lib = s.library
    item { SettingsGroup(stringResource(R.string.grp_scanning)) {
        val songs = pluralStringResource(R.plurals.songs, lib.deviceCount, lib.deviceCount)
        val scan = s.scan
        ActionRow(
            stringResource(R.string.rescan_library),
            when {
                s.access != MusicAccess.GRANTED -> stringResource(R.string.settings_access_missing)
                scan?.running == true -> if (scan.total > 0) stringResource(R.string.scan_progress, scan.done, scan.total) else stringResource(R.string.scan_starting)
                scan?.found != null -> stringResource(R.string.scan_done, NumberFormat.getIntegerInstance().format(scan.found))
                else -> stringResource(R.string.settings_access_granted, songs)
            },
            a.onRescan, enabled = s.access == MusicAccess.GRANTED && scan?.running != true, icon = Icons.Rounded.Refresh,
        )
        if (scan?.running == true) LinearProgressIndicator(
            progress = { if (scan.total > 0) scan.done.toFloat() / scan.total else 0f },
            color = Nana.Accent, trackColor = Nana.Raised2, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
        RowDivider()
        when (s.access) {
            MusicAccess.GRANTED -> NoteRow(stringResource(R.string.access_granted_note))
            MusicAccess.DENIED_PERMANENTLY -> ActionRow(stringResource(R.string.settings_device_music), stringResource(R.string.settings_access_blocked), a.onOpenAppSettings, icon = Icons.AutoMirrored.Rounded.OpenInNew)
            else -> ActionRow(stringResource(R.string.settings_device_music), stringResource(R.string.settings_access_missing), a.onGrant)
        }
        RowDivider()
        ActionRow(stringResource(R.string.settings_imported),
            stringResource(R.string.settings_imported_body, pluralStringResource(R.plurals.files, lib.importedCount, lib.importedCount)), a.onImport, icon = Icons.Rounded.Add)
        RowDivider()
        SwitchRow(stringResource(R.string.settings_demo), stringResource(R.string.settings_demo_body), s.prefs.showDemo, a.onShowDemo)
    } }
    item { SettingsGroup(stringResource(R.string.grp_storage), footer = stringResource(R.string.storage_note)) {
        val vols = (s.volumes.map { it.first } + lib.volumes.keys).distinct().filter { it.isNotEmpty() }
        if (vols.isEmpty()) NoteRow(stringResource(R.string.storage_none))
        vols.forEachIndexed { i, v ->
            if (i > 0) RowDivider()
            val label = s.volumes.firstOrNull { it.first == v }?.second ?: v
            val n = lib.volumes[v] ?: 0
            SwitchRow(label, pluralStringResource(R.plurals.songs, n, n), v !in lp.excludedVolumes,
                { on -> a.onLibrary { it.copy(excludedVolumes = if (on) it.excludedVolumes - v else it.excludedVolumes + v) } })
        }
    } }
    item { SettingsGroup(stringResource(R.string.grp_folders), footer = stringResource(R.string.folders_note)) {
        val folders = lib.folders.entries.sortedBy { it.key.lowercase() }
        if (folders.isEmpty()) NoteRow(stringResource(R.string.folders_none))
        folders.forEachIndexed { i, (f, n) ->
            if (i > 0) RowDivider()
            val name = f.trimEnd('/').ifEmpty { "/" }
            SwitchRow(name, pluralStringResource(R.plurals.songs, n, n), !folderExcluded(f, lp.excludedFolders),
                { on -> a.onLibrary { it.copy(excludedFolders = if (on) it.excludedFolders.filterNot { e -> folderExcluded(f, setOf(e)) }.toSet() else it.excludedFolders + f) } })
        }
    } }
    item { SettingsGroup(stringResource(R.string.grp_filters)) {
        val offText = stringResource(R.string.min_duration_off)
        val secFmt = stringResource(R.string.seconds)
        SliderRow(stringResource(R.string.min_duration), lp.minDurationSec.toFloat(), 0f..120f, 23,
            { if (it < 1f) offText else String.format(secFmt, it.roundToInt()) },
            { v -> a.onLibrary { it.copy(minDurationSec = (v / 5).roundToInt() * 5) } }, body = stringResource(R.string.min_duration_body))
    } }
    item { SettingsGroup(stringResource(R.string.grp_artists)) {
        Text(stringResource(R.string.separators_body), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ArtistSeparatorChoices.forEach { sep ->
                val on = sep in lp.separators
                Box(
                    Modifier.weight(1f).heightIn(min = 44.dp).clip(CircleShape).background(if (on) Nana.Accent else Nana.Raised2)
                        .toggleable(on, role = Role.Checkbox) { v -> a.onLibrary { it.copy(separators = if (v) it.separators + sep else it.separators - sep) } },
                    contentAlignment = Alignment.Center,
                ) { Text(sep, style = MaterialTheme.typography.labelLarge, color = if (on) Nana.OnAccent else Nana.Text) }
            }
        }
        val sample = "Kavi & The Hours feat. Mira Sol"
        Text(stringResource(R.string.separators_example, sample, splitArtists(sample, lp.separators).joinToString("  |  ")),
            style = MaterialTheme.typography.bodySmall, color = Nana.Muted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp))
    } }
}

// ---------------- Lyrics ----------------

private fun LazyListScope.lyrics(s: SettingsState, a: SettingsActions) {
    val l = s.prefs.lyrics
    item { SettingsGroup(stringResource(R.string.grp_lyrics_files), footer = stringResource(R.string.lyrics_files_note)) {
        ActionRow(stringResource(R.string.lyrics_folder), l.folderUri?.let { android.net.Uri.decode(it).substringAfterLast(':').ifBlank { it } } ?: stringResource(R.string.lyrics_folder_none),
            a.onPickLyricsFolder, icon = Icons.Rounded.FolderOpen)
        if (l.folderUri != null) { RowDivider(); ActionRow(stringResource(R.string.lyrics_folder_forget), null, { a.onLyrics { it.copy(folderUri = null) } }) }
    } }
    item { SettingsGroup(stringResource(R.string.grp_lyrics_display), footer = stringResource(R.string.lyrics_plain_note)) {
        SliderRow(stringResource(R.string.lyrics_offset), l.offsetMs / 1000f, -5f..5f, 99, { v -> offsetLabelPlain(v) },
            { v -> a.onLyrics { it.copy(offsetMs = (v * 10).roundToInt() * 100) } }, body = stringResource(R.string.lyrics_offset_body))
        ActionRow(stringResource(R.string.reset), null, { a.onLyrics { it.copy(offsetMs = 0) } }, enabled = l.offsetMs != 0)
        RowDivider()
        ChoiceRow(stringResource(R.string.lyrics_size), null,
            LyricsSize.entries.map { it to stringResource(lyricsSizeLabel(it)) }, l.size, { v -> a.onLyrics { it.copy(size = v) } })
        Text(stringResource(R.string.lyrics_sample), color = Nana.Text,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = MaterialTheme.typography.titleMedium.fontSize * l.size.scale),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp))
    } }
}

private fun offsetLabelPlain(v: Float): String = when {
    kotlin.math.abs(v) < 0.05f -> "0.0 s"
    v > 0 -> String.format(java.util.Locale.ROOT, "+%.1f s", v)
    else -> String.format(java.util.Locale.ROOT, "%.1f s", v)
}

// ---------------- Appearance ----------------

private fun LazyListScope.appearance(s: SettingsState, a: SettingsActions) {
    val p = s.prefs
    item { SettingsGroup(null) { AppearancePreview() } }
    item { SettingsGroup(stringResource(R.string.grp_colors)) {
        if (s.dynamicColorAvailable) {
            SwitchRow(stringResource(R.string.material_you), stringResource(R.string.material_you_body), p.materialYou, a.onMaterialYou)
            RowDivider()
        }
        Box(Modifier.alpha(if (p.materialYou) 0.4f else 1f).then(if (p.materialYou) Modifier.clearAndSetSemantics {} else Modifier)) {
            AccentPicker(p.theme) { preset, hue -> if (!p.materialYou) a.onAccent(preset, hue) }
        }
    } }
    item { SettingsGroup(stringResource(R.string.grp_backgrounds)) {
        BackgroundPicker(p.theme.background, a.onBackground)
        RowDivider()
        ChoiceRow(stringResource(R.string.player_background), stringResource(R.string.player_background_body),
            PlayerBackground.entries.map { it to stringResource(playerBackgroundLabel(it)) }, p.playerBackground, a.onPlayerBackground)
    } }
    item { SettingsGroup(stringResource(R.string.grp_motion)) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val autoGlass = remember { GlassDefaults.auto(ctx) }
        val glassBody = when {
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S -> stringResource(R.string.settings_glass_unsupported)
            p.glassBlur == null -> stringResource(R.string.settings_glass_auto, stringResource(if (autoGlass) R.string.toggle_on else R.string.toggle_off))
            else -> stringResource(R.string.settings_glass_body)
        }
        SwitchRow(stringResource(R.string.settings_glass), glassBody, p.glassBlur ?: autoGlass, a.onGlass)
        RowDivider()
        SwitchRow(stringResource(R.string.settings_reduce_motion), stringResource(R.string.settings_reduce_motion_body), p.reduceMotion, a.onReduceMotion)
    } }
}

// ---------------- Widgets ----------------

private fun LazyListScope.widgets(s: SettingsState, a: SettingsActions) {
    val w = s.widgets
    val t = s.nowTrack
    item { SettingsGroup(null) {
        val dark = when (w.recordTheme) {
            app.Nana.widget.RecordTheme.LIGHT -> false; app.Nana.widget.RecordTheme.DARK -> true
            app.Nana.widget.RecordTheme.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
        }
        var demo by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f)) {
                    DarkPlayerPreview(t, s.nowPlaying, s.nowLiked, s.nowPositionMs, t?.durationMs ?: 0, Modifier.fillMaxWidth())
                    Text(stringResource(R.string.widget_dark_name), style = MaterialTheme.typography.labelMedium, color = Nana.Muted, modifier = Modifier.padding(top = 8.dp))
                }
                Column(Modifier.weight(1f)) {
                    SpinningRecordPreview(t, s.nowPlaying || demo, s.nowPositionMs, t?.durationMs ?: 0, dark, w.spinEnabled, w.coverMotionEnabled,
                        Modifier.fillMaxWidth(), demo = demo)
                    Text(stringResource(R.string.widget_record_name), style = MaterialTheme.typography.labelMedium, color = Nana.Muted, modifier = Modifier.padding(top = 8.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.widgets_preview_note), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
            Spacer(Modifier.height(10.dp))
            app.Nana.ui.components.PillButton(stringResource(if (demo) R.string.widgets_stop_demo else R.string.widgets_play_demo), { demo = !demo }, primary = false)
        }
    } }
    item { SettingsGroup(stringResource(R.string.grp_record_widget)) {
        ChoiceRow(stringResource(R.string.widget_theme), stringResource(R.string.widget_theme_body),
            app.Nana.widget.RecordTheme.entries.map { it to stringResource(when (it) {
                app.Nana.widget.RecordTheme.SYSTEM -> R.string.widget_theme_system; app.Nana.widget.RecordTheme.LIGHT -> R.string.widget_theme_light
                app.Nana.widget.RecordTheme.DARK -> R.string.widget_theme_dark }) },
            w.recordTheme, onSelect = { v -> a.onWidgets { it.copy(recordTheme = v) } })
        RowDivider()
        val unsupported = if (s.widgetMotionSupported) null else stringResource(R.string.widget_motion_unsupported)
        SwitchRow(stringResource(R.string.widget_spin), unsupported ?: stringResource(R.string.widget_spin_body), w.spin, onChange = { v -> a.onWidgets { it.copy(spin = v) } })
        RowDivider()
        SwitchRow(stringResource(R.string.widget_cover_motion), unsupported ?: stringResource(R.string.widget_cover_motion_body), w.coverMotion, onChange = { v -> a.onWidgets { it.copy(coverMotion = v) } })
        RowDivider()
        SwitchRow(stringResource(R.string.widget_reduce_motion), stringResource(R.string.widget_reduce_motion_body), w.reduceMotion, onChange = { v -> a.onWidgets { it.copy(reduceMotion = v) } })
    } }
    item { SettingsGroup(null) {
        app.Nana.ui.components.PillButton(stringResource(R.string.widget_reset), a.onWidgetsReset, primary = false, modifier = Modifier.padding(16.dp))
    } }
    item { SettingsGroup(stringResource(R.string.widget_diag_title), footer = stringResource(R.string.widget_diag_footer)) {
        val d = s.widgetDiag
        val fmt = remember { java.text.SimpleDateFormat("d MMM, HH:mm:ss", java.util.Locale.getDefault()) }
        fun at(ms: Long) = if (ms == 0L) null else fmt.format(java.util.Date(ms))
        val never = stringResource(R.string.widget_diag_never)
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DiagRow(stringResource(R.string.widget_diag_installed), d?.let { stringResource(R.string.widget_diag_installed_value, it.installedRecord, it.installedDark) } ?: "…")
            DiagRow(stringResource(R.string.widget_diag_last_update), d?.let { at(it.lastSuccessAt)?.let { t -> "$t · ${it.lastSuccess.orEmpty()}" } } ?: never)
            DiagRow(stringResource(R.string.widget_diag_last_action), d?.let { at(it.lastActionAt)?.let { t -> "$t · ${it.lastAction.orEmpty()}" } } ?: never)
            DiagRow(stringResource(R.string.widget_diag_service), stringResource(if (s.playerConnected) R.string.widget_diag_service_connected else R.string.widget_diag_service_idle) +
                (d?.let { at(it.serviceAt)?.let { t -> " · $t ${it.service.orEmpty()}" } } ?: ""))
            DiagRow(stringResource(R.string.widget_diag_last_error), d?.let { at(it.lastErrorAt)?.let { t -> "$t · ${it.lastError.orEmpty()}" } } ?: stringResource(R.string.widget_diag_none))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                app.Nana.ui.components.PillButton(stringResource(R.string.widget_diag_refresh), a.onRefreshWidgets, primary = false)
                app.Nana.ui.components.PillButton(stringResource(R.string.widget_diag_share), a.onShareWidgetDiagnostics, primary = false)
            }
        }
    } }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Nana.Muted)
        Text(value, style = MaterialTheme.typography.bodySmall, color = Nana.Text)
    }
}

// ---------------- Lock screen and notification ----------------

private fun LazyListScope.notification(s: SettingsState, a: SettingsActions) {
    val on = s.prefs.notificationActions
    item { SettingsGroup(stringResource(R.string.grp_buttons), footer = stringResource(R.string.notif_note)) {
        NotificationAction.entries.forEachIndexed { i, act ->
            if (i > 0) RowDivider()
            SwitchRow(stringResource(notifLabel(act)), stringResource(when (act) {
                NotificationAction.LIKE -> R.string.notif_like_body; NotificationAction.SHUFFLE -> R.string.notif_shuffle_body; NotificationAction.REPEAT -> R.string.notif_repeat_body
            }), act in on, { v -> a.onNotificationActions(if (v) on + act else on - act) })
        }
    } }
}

// ---------------- Backup and data ----------------

private fun LazyListScope.backup(s: SettingsState, a: SettingsActions) {
    item { SettingsGroup(stringResource(R.string.grp_backup), footer = stringResource(R.string.backup_note)) {
        ActionRow(stringResource(R.string.backup_export), stringResource(R.string.backup_export_body), a.onExport, icon = Icons.Rounded.SaveAlt)
        RowDivider()
        ActionRow(stringResource(R.string.backup_import), stringResource(R.string.backup_import_body), a.onImportBackup, icon = Icons.Rounded.FileOpen)
    } }
    item { SettingsGroup(stringResource(R.string.grp_data)) {
        ActionRow(stringResource(R.string.clear_artwork), stringResource(R.string.clear_artwork_body), a.onClearArtwork, destructive = true)
        RowDivider()
        ActionRow(stringResource(R.string.clear_history), stringResource(R.string.clear_history_body), a.onClearHistory, destructive = true)
    } }
}

// ---------------- Diagnostics ----------------

private fun LazyListScope.diagnostics(s: SettingsState, a: SettingsActions) {
    item { SettingsGroup(null, footer = stringResource(R.string.logs_note)) {
        SwitchRow(stringResource(R.string.crash_log), stringResource(R.string.crash_log_body), s.prefs.crashLog, a.onCrashLog)
        RowDivider()
        SwitchRow(stringResource(R.string.debug_log), stringResource(R.string.debug_log_body), s.prefs.debugLog, a.onDebugLog)
    } }
    item { SettingsGroup(null) {
        ActionRow(stringResource(R.string.share_log), if (s.logBytes > 0) stringResource(R.string.log_size, (s.logBytes + 1023) / 1024) else stringResource(R.string.log_empty),
            a.onShareLog, enabled = s.logBytes > 0, icon = Icons.Rounded.Share)
        RowDivider()
        ActionRow(stringResource(R.string.clear_logs), null, a.onClearLogs, enabled = s.logBytes > 0, destructive = true)
    } }
}

// ---------------- About ----------------

private fun LazyListScope.about(s: SettingsState, a: SettingsActions) {
    item { SettingsGroup(null) {
        Column(Modifier.padding(16.dp)) {
            var taps by remember { mutableIntStateOf(0) }
            val versionText = stringResource(R.string.settings_version, s.version)
            // Tapping the version seven times turns the hidden Performance overlay on or off.
            Text(versionText, style = MaterialTheme.typography.titleSmall, color = Nana.Text,
                modifier = Modifier.heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically)
                    .clickable(onClickLabel = versionText) { taps++; if (taps >= 7) { taps = 0; a.onPerfOverlay(!s.prefs.perfOverlay) } })
            if (s.prefs.perfOverlay) Text(stringResource(R.string.perf_overlay_on), style = MaterialTheme.typography.bodySmall, color = Nana.Accent)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.settings_privacy), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.settings_credits), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
        }
    } }
    item { SettingsGroup(null) {
        NavRow(Icons.Rounded.Description, stringResource(R.string.settings_licenses), stringResource(R.string.licenses_summary), { a.onOpen(SettingsPage.LICENSES) })
        RowDivider()
        ActionRow(stringResource(R.string.github), "github.com/Nimazh/Nana", a.onOpenGithub, icon = Icons.AutoMirrored.Rounded.OpenInNew)
    } }
}

private val Licenses = listOf(
    "AndroidX, Jetpack Compose, Material 3, Room, DataStore, Palette, Metrics" to "Apache License 2.0 · The Android Open Source Project",
    "AndroidX Media3 (ExoPlayer, MediaSession)" to "Apache License 2.0 · The Android Open Source Project",
    "Kotlin, kotlinx.coroutines" to "Apache License 2.0 · JetBrains",
    "Coil" to "Apache License 2.0 · Coil Contributors",
    "Liquid Glass Studio (shader ideas)" to "MIT License · iyinchao",
    "Vaso (glass interaction ideas)" to "MIT License · huozhi",
    "OkHttp" to "Apache License 2.0 · Square, Inc.",
    "WebRTC (webrtc-sdk Android build)" to "BSD 3-Clause License · The WebRTC project authors, webrtc-sdk contributors",
    "Guava" to "Apache License 2.0 · Google",
    "Material Icons" to "Apache License 2.0 · Google",
    "Apple Lossless reference decoder (bitstream; Nana's decoder is its own)" to "Apache License 2.0 · Apple Inc.",
    "Plus Jakarta Sans" to "SIL Open Font License 1.1 · Tokotype",
)

private fun LazyListScope.licenses() {
    item { SettingsGroup(null, footer = "Full license texts: apache.org/licenses/LICENSE-2.0 and openfontlicense.org") {
        Licenses.forEachIndexed { i, (name, lic) ->
            if (i > 0) RowDivider()
            Column(Modifier.fillMaxWidth().padding(16.dp).semantics(mergeDescendants = true) {}) {
                Text(name, style = MaterialTheme.typography.titleSmall, color = Nana.Text)
                Text(lic, style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
            }
        }
    } }
}
