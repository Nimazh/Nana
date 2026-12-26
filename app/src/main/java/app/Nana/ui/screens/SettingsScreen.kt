package app.Nana.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.Nana.R
import app.Nana.data.*
import app.Nana.playback.EffectsCaps
import app.Nana.playback.SleepState
import app.Nana.ui.ScanState
import app.Nana.ui.components.*
import app.Nana.ui.theme.*

enum class SettingsPage { PLAYBACK, AUDIO, SOUND, LISTENING, LIBRARY, LYRICS, APPEARANCE, WIDGETS, NOTIFICATION, BACKUP, DIAGNOSTICS, ABOUT, LICENSES }

/** Everything Settings shows. Plain data, so every screen can be rendered in tests without a view model. */
data class SettingsState(
    val prefs: Prefs,
    val library: LibraryState,
    val access: MusicAccess,
    val version: String,
    val scan: ScanState? = null,
    val sleep: SleepState? = null,
    val sleepRemainingMs: () -> Long? = { null },
    val effects: EffectsCaps? = null,
    val systemEqAvailable: Boolean = false,
    val volumes: List<Pair<String, String>> = emptyList(),
    val logBytes: Long = 0,
    val dynamicColorAvailable: Boolean = Build.VERSION.SDK_INT >= 31,
    val widgets: app.Nana.widget.WidgetSettings = app.Nana.widget.WidgetSettings(),
    /** Settings › Widgets › Diagnostics (null until loaded off the main thread). */
    val widgetDiag: app.Nana.widget.WidgetDiagnostics.Snapshot? = null,
    val playerConnected: Boolean = false,
    val profile: app.Nana.profile.ProfileUi = app.Nana.profile.ProfileUi(name = prefs.userName),
    /** For the widget previews: the real current track, if any. */
    val nowTrack: app.Nana.data.Track? = null,
    val nowPlaying: Boolean = false,
    val nowLiked: Boolean = false,
    val nowPositionMs: Long = 0,
    val widgetMotionSupported: Boolean = Build.VERSION.SDK_INT >= 31,
    val audioPath: app.Nana.audio.AudioPathState = app.Nana.audio.AudioPathState(),
    val audioScan: Pair<Int, Int>? = null,
    /** A USB device that offers a bit-perfect mode is connected. */
    val bitPerfectOffered: Boolean = false,
)

class SettingsActions(
    val onOpenProfile: () -> Unit = {},
    val onWidgets: ((app.Nana.widget.WidgetSettings) -> app.Nana.widget.WidgetSettings) -> Unit = {},
    val onWidgetsReset: () -> Unit = {},
    val onRefreshWidgets: () -> Unit = {},
    val onShareWidgetDiagnostics: () -> Unit = {},
    val onName: (String) -> Unit = {},
    val onGrant: () -> Unit = {},
    val onRescan: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onShowDemo: (Boolean) -> Unit = {},
    val onReduceMotion: (Boolean) -> Unit = {},
    val onGlass: (Boolean) -> Unit = {},
    val onAccent: (AccentPreset, Float?) -> Unit = { _, _ -> },
    val onBackground: (BackgroundStyle) -> Unit = {},
    val onPerfOverlay: (Boolean) -> Unit = {},
    val onOpen: (SettingsPage) -> Unit = {},
    val onBack: () -> Unit = {},
    val onPlayback: ((PlaybackPrefs) -> PlaybackPrefs) -> Unit = {},
    val onEq: ((EqPrefs) -> EqPrefs) -> Unit = {},
    val onLibrary: ((LibraryPrefs) -> LibraryPrefs) -> Unit = {},
    val onLyrics: ((LyricsPrefs) -> LyricsPrefs) -> Unit = {},
    val onPickLyricsFolder: () -> Unit = {},
    val onMaterialYou: (Boolean) -> Unit = {},
    val onPlayerBackground: (PlayerBackground) -> Unit = {},
    val onNotificationActions: (Set<NotificationAction>) -> Unit = {},
    val onOpenSleep: () -> Unit = {},
    val onOpenSystemEq: () -> Unit = {},
    val onExport: () -> Unit = {},
    val onImportBackup: () -> Unit = {},
    val onClearArtwork: () -> Unit = {},
    val onClearHistory: () -> Unit = {},
    val onCrashLog: (Boolean) -> Unit = {},
    val onDebugLog: (Boolean) -> Unit = {},
    val onShareLog: () -> Unit = {},
    val onClearLogs: () -> Unit = {},
    val onOpenGithub: () -> Unit = {},
    val onAudio: ((AudioPrefs) -> AudioPrefs) -> Unit = {},
    val onAudioMode: (app.Nana.audio.AudioMode) -> Unit = {},
    val onBitPerfect: (Boolean) -> Unit = {},
    val onAudioPath: () -> Unit = {},
    val onListening: ((ListeningPrefs) -> ListeningPrefs) -> Unit = {},
    val onKeepHistory: (Int) -> Unit = {},
    val onOpenListening: () -> Unit = {},
    val onExportListening: () -> Unit = {},
    val onClearListening: () -> Unit = {},
)

@Composable
fun SettingsScreen(
    state: SettingsState,
    actions: SettingsActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
) {
    val prefs = state.prefs
    var name by remember(prefs.userName) { mutableStateOf(prefs.userName) }
    LazyColumn(modifier.fillMaxSize().themedBackground(), state = listState, contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
        item { CenteredTopBar(stringResource(R.string.settings_title), Modifier.statusBarsPadding()) }
        item { SettingsGroup(stringResource(R.string.settings_you)) {
            // Settings > Profile: the same screen as tapping the Home avatar (name, picture, account).
            val p = state.profile
            val label = stringResource(R.string.settings_profile)
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = label, onClick = actions.onOpenProfile).padding(horizontal = 16.dp, vertical = 12.dp)
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProfileAvatar(p.name, p.shown, 44.dp, googlePhoto = p.googlePhoto)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name.ifBlank { label }, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1)
                    Text(p.signedIn?.email ?: stringResource(R.string.profile_guest), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Nana.Muted)
            }
        } }
        item { SettingsGroup(stringResource(R.string.settings_listening)) {
            NavRow(Icons.Rounded.PlayCircle, stringResource(R.string.settings_playback), playbackSummary(state), { actions.onOpen(SettingsPage.PLAYBACK) })
            RowDivider()
            NavRow(Icons.Rounded.HighQuality, stringResource(R.string.aq_title), app.Nana.ui.audio.modeName(prefs.audio.mode), { actions.onOpen(SettingsPage.AUDIO) })
            RowDivider()
            NavRow(Icons.Rounded.GraphicEq, stringResource(R.string.settings_sound), soundSummary(state), { actions.onOpen(SettingsPage.SOUND) })
            RowDivider()
            NavRow(Icons.Rounded.Lyrics, stringResource(R.string.settings_lyrics), lyricsSummary(prefs.lyrics), { actions.onOpen(SettingsPage.LYRICS) })
            RowDivider()
            NavRow(Icons.Rounded.DonutLarge, stringResource(R.string.la_title), listeningSummary(prefs.listening), { actions.onOpen(SettingsPage.LISTENING) })
        } }
        item { SettingsGroup(stringResource(R.string.settings_library)) {
            NavRow(Icons.Rounded.LibraryMusic, stringResource(R.string.settings_library_page), librarySummary(state), { actions.onOpen(SettingsPage.LIBRARY) })
            RowDivider()
            NavRow(Icons.Rounded.SaveAlt, stringResource(R.string.settings_backup), stringResource(R.string.settings_backup_summary), { actions.onOpen(SettingsPage.BACKUP) })
        } }
        item { SettingsGroup(stringResource(R.string.settings_look)) {
            NavRow(Icons.Rounded.Palette, stringResource(R.string.settings_appearance), appearanceSummary(prefs), { actions.onOpen(SettingsPage.APPEARANCE) })
            RowDivider()
            NavRow(Icons.Rounded.Widgets, stringResource(R.string.settings_widgets), stringResource(R.string.settings_widgets_summary), { actions.onOpen(SettingsPage.WIDGETS) })
            RowDivider()
            NavRow(Icons.Rounded.Notifications, stringResource(R.string.settings_notification), notificationSummary(prefs), { actions.onOpen(SettingsPage.NOTIFICATION) })
        } }
        item { SettingsGroup(stringResource(R.string.settings_app)) {
            NavRow(Icons.Rounded.BugReport, stringResource(R.string.settings_diagnostics), diagnosticsSummary(prefs), { actions.onOpen(SettingsPage.DIAGNOSTICS) })
            RowDivider()
            NavRow(Icons.Rounded.Info, stringResource(R.string.settings_about), stringResource(R.string.settings_version, state.version), { actions.onOpen(SettingsPage.ABOUT) })
        } }
    }
}

// ---------- summaries (one line, current values) ----------

@Composable
private fun playbackSummary(s: SettingsState): String {
    val p = s.prefs.playback
    val parts = mutableListOf<String>()
    parts += if (p.fadePlayPause || p.fadeSkip) stringResource(R.string.sum_fades_on) else stringResource(R.string.sum_fades_off)
    parts += speedLabel(p.speed)
    if (p.normalization != Normalization.OFF) parts += stringResource(R.string.sum_normalized)
    if (s.sleep != null) parts += stringResource(R.string.sum_sleep_on)
    return parts.joinToString(" · ")
}

@Composable
private fun listeningSummary(l: ListeningPrefs): String = when { !l.record -> stringResource(R.string.toggle_off); l.private -> stringResource(R.string.la_set_private); l.goalMin == 0 -> stringResource(R.string.la_goal_none); else -> stringResource(R.string.la_sum, minutes(l.goalMin)) }
@Composable
internal fun minutes(m: Int): String = if (m < 60) stringResource(R.string.la_m, m) else if (m % 60 == 0) stringResource(R.string.la_h, m / 60) else stringResource(R.string.la_hm, m / 60, m % 60)

@Composable
private fun soundSummary(s: SettingsState): String = when {
    s.effects?.eqSupported == false -> stringResource(R.string.sum_eq_unsupported)
    !s.prefs.eq.enabled -> stringResource(R.string.sum_eq_off)
    else -> stringResource(R.string.sum_eq_on, stringResource(presetLabel(s.prefs.eq.preset)))
}

@Composable
private fun lyricsSummary(l: LyricsPrefs): String =
    stringResource(R.string.sum_lyrics, offsetLabel(l.offsetMs), stringResource(lyricsSizeLabel(l.size)))

@Composable
private fun librarySummary(s: SettingsState): String {
    val n = s.library.userTracks.size
    val songs = pluralStringResource(R.plurals.songs, n, n)
    return if (s.library.hiddenCount > 0) songs + " · " + stringResource(R.string.sum_hidden, s.library.hiddenCount) else songs
}

@Composable
private fun appearanceSummary(p: Prefs): String {
    val accent = if (p.materialYou) stringResource(R.string.material_you) else stringResource(accentLabel(p.theme.accent))
    val bg = stringResource(if (p.theme.background == BackgroundStyle.BLACK) R.string.bg_black else R.string.bg_gray)
    return "$accent · $bg · " + stringResource(playerBackgroundLabel(p.playerBackground))
}

@Composable
private fun notificationSummary(p: Prefs): String =
    if (p.notificationActions.isEmpty()) stringResource(R.string.sum_no_buttons)
    else p.notificationActions.sortedBy { it.ordinal }.map { stringResource(notifLabel(it)) }.joinToString(", ")

@Composable
private fun diagnosticsSummary(p: Prefs): String = stringResource(
    R.string.sum_diagnostics,
    stringResource(if (p.crashLog) R.string.toggle_on else R.string.toggle_off),
    stringResource(if (p.debugLog) R.string.toggle_on else R.string.toggle_off),
)

fun speedLabel(v: Float): String = String.format(java.util.Locale.ROOT, "%.2f×", v).replace(".00×", ".0×")

@Composable
fun offsetLabel(ms: Int): String = when {
    ms == 0 -> stringResource(R.string.offset_none)
    ms > 0 -> stringResource(R.string.offset_later, String.format(java.util.Locale.ROOT, "%.1f", ms / 1000f))
    else -> stringResource(R.string.offset_earlier, String.format(java.util.Locale.ROOT, "%.1f", -ms / 1000f))
}

fun lyricsSizeLabel(s: LyricsSize) = when (s) { LyricsSize.SMALL -> R.string.size_small; LyricsSize.MEDIUM -> R.string.size_medium; LyricsSize.LARGE -> R.string.size_large }
fun playerBackgroundLabel(b: PlayerBackground) = when (b) {
    PlayerBackground.ARTWORK_GRADIENT -> R.string.pbg_gradient; PlayerBackground.PLAIN_BLACK -> R.string.pbg_black; PlayerBackground.PLAIN_THEME -> R.string.pbg_theme
}
fun notifLabel(a: NotificationAction) = when (a) { NotificationAction.LIKE -> R.string.notif_like; NotificationAction.SHUFFLE -> R.string.notif_shuffle; NotificationAction.REPEAT -> R.string.notif_repeat }
fun presetLabel(p: String) = when (p) {
    "flat" -> R.string.eq_flat; "bass" -> R.string.eq_bass; "treble" -> R.string.eq_treble; "vocal" -> R.string.eq_vocal; "rock" -> R.string.eq_rock
    "pop" -> R.string.eq_pop; "jazz" -> R.string.eq_jazz; "classical" -> R.string.eq_classical; "electronic" -> R.string.eq_electronic
    "acoustic" -> R.string.eq_acoustic; else -> R.string.eq_custom
}

// ---------- shared rows ----------

/** One opaque surface per group, with a title-case header. */
@Composable
fun SettingsGroup(title: String?, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.labelLarge, color = Nana.Muted,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp).semantics { heading() })
        Column(Modifier.fillMaxWidth().background(Nana.Raised, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)), content = content)
        if (footer != null) Text(footer, style = MaterialTheme.typography.bodySmall, color = Nana.Muted, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp))
    }
}

@Composable
fun RowDivider() = HorizontalDivider(color = Nana.Hairline, modifier = Modifier.padding(start = 16.dp))

@Composable
fun NavRow(icon: ImageVector?, title: String, summary: String?, onClick: () -> Unit, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = Nana.Muted, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (enabled) Nana.Text else Nana.Disabled)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Nana.Muted)
    }
}

@Composable
fun SwitchRow(title: String, body: String?, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .semantics { stateDescription = if (checked) "On" else "Off" }
            .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (enabled) Nana.Text else Nana.Disabled)
            if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
        }
        Switch(
            checked = checked, onCheckedChange = null, enabled = enabled,
            colors = SwitchDefaults.colors(checkedThumbColor = Nana.OnAccent, checkedTrackColor = Nana.Accent,
                uncheckedThumbColor = Nana.Muted, uncheckedTrackColor = Nana.Raised2, uncheckedBorderColor = Nana.Hairline),
        )
    }
}

@Composable
fun ActionRow(title: String, body: String?, onClick: () -> Unit, enabled: Boolean = true, icon: ImageVector? = null, destructive: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = when { !enabled -> Nana.Disabled; destructive -> Nana.Accent; else -> Nana.Text })
            if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
        }
        if (icon != null) Icon(icon, null, tint = if (enabled) Nana.Muted else Nana.Disabled)
    }
}

/** A value picked from a short list, shown inline as a segmented choice (no dialogs to dismiss). */
@Composable
fun <T> ChoiceRow(title: String, body: String?, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, enabled: Boolean = true) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = if (enabled) Nana.Text else Nana.Disabled)
        if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (v, label) ->
                val on = v == selected
                Box(
                    Modifier.weight(1f).heightIn(min = 44.dp).clip(CircleShape).background(if (on) Nana.Accent else Nana.Raised2)
                        .selectable(on, enabled = enabled, role = Role.RadioButton) { onSelect(v) }.padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, style = MaterialTheme.typography.labelMedium, color = if (on) Nana.OnAccent else if (enabled) Nana.Text else Nana.Disabled, maxLines = 2) }
            }
        }
    }
}

/** Slider whose value is shown live and saved once when the finger lifts (one DataStore write per change). */
@Composable
fun SliderRow(
    title: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, label: (Float) -> String,
    onCommit: (Float) -> Unit, enabled: Boolean = true, body: String? = null,
) {
    var v by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (enabled) Nana.Text else Nana.Disabled, modifier = Modifier.weight(1f))
            Text(label(v), style = MaterialTheme.typography.labelLarge.merge(Tabular), color = if (enabled) Nana.Text else Nana.Disabled)
        }
        if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
        Slider(
            value = v, onValueChange = { v = it }, valueRange = range, steps = steps, enabled = enabled,
            onValueChangeFinished = { onCommit(v) },
            colors = SliderDefaults.colors(thumbColor = Nana.Text, activeTrackColor = Nana.Accent, inactiveTrackColor = Nana.Raised2,
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
            modifier = Modifier.semantics { contentDescription = title; stateDescription = label(v) },
        )
    }
}

@Composable
fun NoteRow(text: String, icon: ImageVector = Icons.Rounded.Info) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = Nana.Muted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
    }
}

// ---------- 0.5.0 appearance pieces ----------

/** Live preview of a list row, the tab bar and the play button in the current palette. */
@Composable
fun AppearancePreview() {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(16.dp).semantics(mergeDescendants = true) {}) {
        Row(Modifier.fillMaxWidth().background(p.bg, RoundedCornerShape(14.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(p.raised2, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.MusicNote, null, tint = p.muted, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(stringResource(R.string.preview_title), style = MaterialTheme.typography.titleSmall, color = p.accent, maxLines = 1)
                Text(stringResource(R.string.preview_artist), style = MaterialTheme.typography.bodySmall, color = p.muted, maxLines = 1)
            }
            Icon(Icons.Rounded.Favorite, null, tint = p.accent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).height(48.dp).background(p.glassFallback, CircleShape).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(Icons.Rounded.Home, Icons.Rounded.LibraryMusic, Icons.Rounded.Settings).forEachIndexed { i, ic ->
                    Box(Modifier.weight(1f).fillMaxHeight().then(if (i == 0) Modifier.background(Color.White.copy(alpha = 0.11f), CircleShape) else Modifier), contentAlignment = Alignment.Center) {
                        Icon(ic, null, tint = if (i == 0) p.accent else p.text, modifier = Modifier.size(20.dp))
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(48.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Composable
fun AccentPicker(choice: ThemeChoice, onAccent: (AccentPreset, Float?) -> Unit) {
    var hue by remember(choice.customHue) { mutableFloatStateOf(choice.customHue) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
        Text(stringResource(R.string.settings_accent), style = MaterialTheme.typography.titleSmall, color = Nana.Text)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceBetween) {
            AccentPreset.entries.forEach { preset ->
                val selected = choice.accent == preset
                val swatch = NanaPalette.from(choice.copy(accent = preset, customHue = hue)).accent
                val label = stringResource(accentLabel(preset))
                Box(
                    Modifier.size(44.dp).clip(CircleShape)
                        .selectable(selected, role = Role.RadioButton) { onAccent(preset, if (preset == AccentPreset.CUSTOM) hue else null) }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    if (preset == AccentPreset.CUSTOM) Box(Modifier.size(30.dp).background(HueBrush, CircleShape))
                    else Box(Modifier.size(30.dp).background(swatch, CircleShape))
                    if (selected) Box(Modifier.size(40.dp).border(2.dp, Nana.Text, CircleShape))
                }
            }
        }
        if (choice.accent == AccentPreset.CUSTOM) {
            Spacer(Modifier.height(4.dp))
            val hueLabel = stringResource(R.string.settings_hue)
            Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(10.dp).background(HueBrush, CircleShape))
                Slider(
                    value = hue, onValueChange = { hue = it }, valueRange = 0f..360f,
                    // Saved once when the finger lifts, so DataStore is written once per change, not per frame.
                    onValueChangeFinished = { onAccent(AccentPreset.CUSTOM, hue) },
                    colors = SliderDefaults.colors(thumbColor = hsl(hue, 0.88f, 0.6f), activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = hueLabel },
                )
            }
        }
    }
}

private val HueBrush = Brush.horizontalGradient((0..6).map { hsl(it * 60f, 0.88f, 0.6f) })

fun accentLabel(p: AccentPreset) = when (p) {
    AccentPreset.RED -> R.string.accent_red; AccentPreset.CRIMSON -> R.string.accent_crimson; AccentPreset.CORAL -> R.string.accent_coral
    AccentPreset.AMBER -> R.string.accent_amber; AccentPreset.BLUE -> R.string.accent_blue; AccentPreset.VIOLET -> R.string.accent_violet
    AccentPreset.CUSTOM -> R.string.accent_custom
}

@Composable
fun BackgroundPicker(current: BackgroundStyle, onPick: (BackgroundStyle) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text(stringResource(R.string.settings_background), style = MaterialTheme.typography.titleSmall, color = Nana.Text)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(BackgroundStyle.BLACK to R.string.bg_black, BackgroundStyle.DARK_GRAY to R.string.bg_gray).forEach { (style, label) ->
                val selected = current == style
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                        .background(if (selected) Nana.Accent else Nana.Raised2)
                        .selectable(selected, role = Role.RadioButton) { onPick(style) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = if (selected) Nana.OnAccent else Nana.Text)
                }
            }
        }
    }
}

