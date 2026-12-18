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
import app.luma.ui.theme.Nana

import android.os.Build
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor

class SettingsActions(
    val onName: (String) -> Unit = {},
    val onGrant: () -> Unit = {},
    val onRescan: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onShowDemo: (Boolean) -> Unit = {},
    val onReduceMotion: (Boolean) -> Unit = {},
    val onGlass: (Boolean) -> Unit = {},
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
) {
    var name by remember(prefs.userName) { mutableStateOf(prefs.userName) }
    LazyColumn(modifier.fillMaxSize().background(Nana.Bg), contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
        item { CenteredTopBar(stringResource(R.string.settings_title), Modifier.statusBarsPadding()) }
        item { Group(stringResource(R.string.settings_you)) {
            Column(Modifier.padding(16.dp)) {
                val label = stringResource(R.string.settings_name_label)
                Text(label, style = MaterialTheme.typography.labelMedium, color = Nana.Muted)
                Spacer(Modifier.height(8.dp))
                BasicTextField(
                    value = name, onValueChange = { name = it.take(40); actions.onName(name) }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = Nana.Text), cursorBrush = SolidColor(Nana.Blue),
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
        item { Group(stringResource(R.string.settings_look)) {
            SwitchRow(stringResource(R.string.settings_reduce_motion), stringResource(R.string.settings_reduce_motion_body), prefs.reduceMotion, actions.onReduceMotion)
            Divider()
            val glassBody = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) stringResource(R.string.settings_glass_body) else stringResource(R.string.settings_glass_unsupported)
            SwitchRow(stringResource(R.string.settings_glass), glassBody, prefs.glassBlur, actions.onGlass)
        } }
        item { Group(stringResource(R.string.settings_about)) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.settings_version, version), style = MaterialTheme.typography.titleSmall, color = Nana.Text)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.settings_privacy), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.settings_credits), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
            }
        } }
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
        Text(text, style = MaterialTheme.typography.labelMedium, color = if (primary) Nana.OnBlue else Nana.Text,
            modifier = Modifier.background(if (primary) Nana.Blue else Nana.Raised2, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp))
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
            colors = SwitchDefaults.colors(checkedThumbColor = Nana.OnBlue, checkedTrackColor = Nana.Blue,
                uncheckedThumbColor = Nana.Muted, uncheckedTrackColor = Nana.Raised2, uncheckedBorderColor = Nana.Hairline),
        )
    }
}
