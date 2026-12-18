package app.luma.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.luma.R
import app.luma.data.*
import app.luma.playback.PlayerUiState
import app.luma.ui.components.*

import android.os.Build
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import app.luma.ui.theme.*

class SettingsActions(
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
    val onTintPlayer: (Boolean) -> Unit = {},
    val onPerfOverlay: (Boolean) -> Unit = {},
)

@Composable
fun SettingsScreen(
    prefs: Prefs,
    library: LibraryState,
    access: MusicAccess,
    version: String,
    actions: SettingsActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
) {
    var name by remember(prefs.userName) { mutableStateOf(prefs.userName) }
    LazyColumn(modifier.fillMaxSize().themedBackground(), state = listState, contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
        item { CenteredTopBar(stringResource(R.string.settings_title), Modifier.statusBarsPadding()) }
        item { Group(stringResource(R.string.settings_you)) {
            Column(Modifier.padding(16.dp)) {
                val label = stringResource(R.string.settings_name_label)
                Text(label, style = MaterialTheme.typography.labelMedium, color = Nana.Muted)
                Spacer(Modifier.height(8.dp))
                BasicTextField(
                    value = name, onValueChange = { name = it.take(40); actions.onName(name) }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = Nana.Text), cursorBrush = SolidColor(Nana.Accent),
                    modifier = Modifier.fillMaxWidth().background(Nana.Raised2, RoundedCornerShape(12.dp)).padding(14.dp).semantics { contentDescription = label },
                )
            }
        } }
        item { Group(stringResource(R.string.settings_library)) {
            val songs = pluralStringResource(R.plurals.songs, library.deviceCount, library.deviceCount)
            SettingRow(
                stringResource(R.string.settings_device_music),
                when (access) {
                    MusicAccess.GRANTED -> stringResource(R.string.settings_access_granted, songs)
                    MusicAccess.DENIED_PERMANENTLY -> stringResource(R.string.settings_access_blocked)
                    else -> stringResource(R.string.settings_access_missing)
                },
            ) {
                when (access) {
                    MusicAccess.GRANTED -> SmallAction(stringResource(R.string.rescan), actions.onRescan)
                    MusicAccess.DENIED_PERMANENTLY -> SmallAction(stringResource(R.string.open_settings), actions.onOpenAppSettings)
                    else -> SmallAction(stringResource(R.string.allow), actions.onGrant, primary = true)
                }
            }
            Divider()
            SettingRow(stringResource(R.string.settings_imported),
                stringResource(R.string.settings_imported_body, pluralStringResource(R.plurals.files, library.importedCount, library.importedCount))) {
                SmallAction(stringResource(R.string.import_files), actions.onImport)
            }
            Divider()
            SwitchRow(stringResource(R.string.settings_demo), stringResource(R.string.settings_demo_body), prefs.showDemo, actions.onShowDemo)
        } }
        item { Group(stringResource(R.string.settings_appearance)) {
            AppearancePreview()
            Divider()
            AccentPicker(prefs.theme, actions.onAccent)
            Divider()
            BackgroundPicker(prefs.theme.background, actions.onBackground)
            Divider()
            SwitchRow(stringResource(R.string.settings_tint_player), stringResource(R.string.settings_tint_player_body), prefs.tintPlayer, actions.onTintPlayer)
            Divider()
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val autoGlass = remember { GlassDefaults.auto(ctx) }
            val glassBody = when {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> stringResource(R.string.settings_glass_unsupported)
                prefs.glassBlur == null -> stringResource(R.string.settings_glass_auto, stringResource(if (autoGlass) R.string.toggle_on else R.string.toggle_off))
                else -> stringResource(R.string.settings_glass_body)
            }
            SwitchRow(stringResource(R.string.settings_glass), glassBody, prefs.glassBlur ?: autoGlass, actions.onGlass)
            Divider()
            SwitchRow(stringResource(R.string.settings_reduce_motion), stringResource(R.string.settings_reduce_motion_body), prefs.reduceMotion, actions.onReduceMotion)
        } }
        item { Group(stringResource(R.string.settings_about)) {
            Column(Modifier.padding(16.dp)) {
                // Tapping the version seven times turns on the hidden Performance overlay.
                var taps by remember { mutableIntStateOf(0) }
                val versionText = stringResource(R.string.settings_version, version)
                Text(
                    versionText, style = MaterialTheme.typography.titleSmall, color = Nana.Text,
                    modifier = Modifier.heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically)
                        .clickable(onClickLabel = versionText) { taps++; if (taps >= 7) { taps = 0; actions.onPerfOverlay(!prefs.perfOverlay) } },
                )
                if (prefs.perfOverlay) Text(stringResource(R.string.perf_overlay_on), style = MaterialTheme.typography.bodySmall, color = Nana.Accent)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.settings_privacy), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.settings_credits), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
            }
        } }
    }
}

/** Live preview of a list row, the tab bar and the play button in the current palette. */
@Composable
private fun AppearancePreview() {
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
private fun AccentPicker(choice: ThemeChoice, onAccent: (AccentPreset, Float?) -> Unit) {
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

private fun accentLabel(p: AccentPreset) = when (p) {
    AccentPreset.RED -> R.string.accent_red; AccentPreset.CRIMSON -> R.string.accent_crimson; AccentPreset.CORAL -> R.string.accent_coral
    AccentPreset.AMBER -> R.string.accent_amber; AccentPreset.BLUE -> R.string.accent_blue; AccentPreset.VIOLET -> R.string.accent_violet
    AccentPreset.CUSTOM -> R.string.accent_custom
}

@Composable
private fun BackgroundPicker(current: BackgroundStyle, onPick: (BackgroundStyle) -> Unit) {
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

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = Nana.Muted, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp).semantics { heading() })
        Column(Modifier.fillMaxWidth().background(Nana.Raised, RoundedCornerShape(20.dp)), content = content)
    }
}

@Composable
private fun Divider() = HorizontalDivider(color = Nana.Hairline, modifier = Modifier.padding(start = 16.dp))

@Composable
private fun SettingRow(title: String, body: String, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Nana.Text)
            Text(body, style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
        }
        trailing()
    }
}

@Composable
private fun SmallAction(text: String, onClick: () -> Unit, primary: Boolean = false) {
    Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = if (primary) Nana.OnAccent else Nana.Text,
            modifier = Modifier.background(if (primary) Nana.Accent else Nana.Raised2, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

@Composable
private fun SwitchRow(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!checked) }.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Nana.Text)
            Text(body, style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
        }
        Switch(
            checked = checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedThumbColor = Nana.OnAccent, checkedTrackColor = Nana.Accent,
                uncheckedThumbColor = Nana.Muted, uncheckedTrackColor = Nana.Raised2, uncheckedBorderColor = Nana.Hairline),
        )
    }
}
