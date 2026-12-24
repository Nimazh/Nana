package app.Nana.ui.screens

import android.content.Intent
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.Nana.R
import app.Nana.data.Track
import app.Nana.party.*
import app.Nana.ui.components.Artwork
import app.Nana.ui.components.PillButton
import app.Nana.ui.components.formatTime
import app.Nana.ui.theme.Nana
import app.Nana.ui.theme.Tabular
import kotlinx.coroutines.delay

class PartyActions(
    val onStartHost: (String) -> Unit = {},
    val onStartDiscovery: () -> Unit = {},
    val onStopDiscovery: () -> Unit = {},
    val onJoin: (host: String, port: Int, fingerprint: ByteArray?, name: String) -> Unit = { _, _, _, _ -> },
    val onShare: (Track) -> Unit = {},
    val onApprove: (String) -> Unit = {},
    val onDeny: (String) -> Unit = {},
    val onRemove: (String) -> Unit = {},
    val onEnd: () -> Unit = {},
    val onLeave: () -> Unit = {},
    val onResync: () -> Unit = {},
    val onDone: () -> Unit = {},
    val onStartOnline: (String) -> Unit = {},
    val onJoinOnline: (code: String, name: String) -> Unit = { _, _ -> },
    val onNewCode: () -> Unit = {},
    val onSignIn: () -> Unit = {},
)

/** Whether this phone can use Online now. */
enum class OnlineAccess { READY, SIGNED_OUT, UNAVAILABLE }

/** Wraps digits (codes, addresses, ms) so RTL text never reorders their groups. */
private fun ltr(s: String) = Char(0x2066) + s + Char(0x2069)

/** Parses "192.168.43.1:40123" (IPv4 and port only). */
fun parsePartyAddress(s: String): Pair<String, Int>? {
    val m = Regex("""^\s*(\d{1,3}(?:\.\d{1,3}){3})\s*:\s*(\d{1,5})\s*$""").matchEntire(s.replace('٫', '.').map { c ->
        if (c in '۰'..'۹') '0' + (c - '۰') else if (c in '٠'..'٩') '0' + (c - '٠') else c }.joinToString("")) ?: return null
    val ip = m.groupValues[1]; val port = m.groupValues[2].toInt()
    if (ip.split('.').any { it.toInt() > 255 } || port !in 1..65535) return null
    return ip to port
}

/**
 * Nana Party sheet: start or join, Local or Online; the host's room (address or invite code, song choice, join
 * requests, people) and the guest's status. Flat rows, 48 dp targets.
 */
@Composable
fun PartyContent(state: PartyUiState, defaultName: String, shareable: List<Track>, a: PartyActions, modifier: Modifier = Modifier,
    online: OnlineAccess = OnlineAccess.READY, startOnline: Boolean = false) {
    Column(modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
        when {
            state.phase == PartyPhase.ENDED -> Ended(state, a)
            state.role == PartyRole.HOST -> Host(state, shareable, a)
            state.role == PartyRole.GUEST -> Guest(state, a)
            else -> Landing(defaultName, state, a, online, startOnline)
        }
    }
}

@Composable
private fun Title(text: String, sub: String? = null) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Nana.Text, modifier = Modifier.semantics { heading() })
    if (sub != null) { Spacer(Modifier.height(4.dp)); Text(sub, style = MaterialTheme.typography.bodyMedium, color = Nana.Muted) }
}

@Composable
private fun Landing(defaultName: String, state: PartyUiState, a: PartyActions, access: OnlineAccess, startOnline: Boolean) {
    var online by rememberSaveable { mutableStateOf(startOnline) }
    var name by rememberSaveable { mutableStateOf(defaultName) }
    var joining by rememberSaveable { mutableStateOf(false) }
    if (joining) return if (online) JoinOnline(name, a) { joining = false } else Join(name, state, a) { joining = false }
    Title(stringResource(R.string.party_title), stringResource(R.string.party_subtitle))
    Spacer(Modifier.height(16.dp))
    NameField(name) { name = it }
    Spacer(Modifier.height(12.dp))
    Column(Modifier.selectableGroup()) {
        ModeRow(Icons.Rounded.Wifi, stringResource(R.string.party_mode_local), stringResource(R.string.party_mode_local_desc), !online) { online = false }
        ModeRow(Icons.Rounded.Public, stringResource(R.string.party_mode_online), stringResource(R.string.party_mode_online_desc), online) { online = true }
    }
    Spacer(Modifier.height(14.dp))
    if (online && access != OnlineAccess.READY) {
        Text(stringResource(if (access == OnlineAccess.SIGNED_OUT) R.string.party_online_signin else R.string.party_online_unavailable),
            style = MaterialTheme.typography.bodyMedium, color = Nana.Text)
        if (access == OnlineAccess.SIGNED_OUT) {
            Spacer(Modifier.height(12.dp))
            PillButton(stringResource(R.string.party_online_signin_button), a.onSignIn, Modifier.fillMaxWidth(), icon = Icons.Rounded.AccountCircle)
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(stringResource(R.string.party_start), { if (online) a.onStartOnline(name) else a.onStartHost(name) }, Modifier.weight(1f), icon = Icons.Rounded.Speaker)
        PillButton(stringResource(R.string.party_join), { joining = true }, Modifier.weight(1f), icon = Icons.Rounded.GroupAdd, primary = false)
    }
    Spacer(Modifier.height(12.dp))
    Text(stringResource(R.string.party_limits) + if (online) " " + stringResource(R.string.party_online_lasts) else "", style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
    if (online) Text(stringResource(R.string.party_online_privacy), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun NameField(name: String, onChange: (String) -> Unit) {
    OutlinedTextField(name, { onChange(it.take(40)) }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(stringResource(R.string.party_your_name)) }, colors = fieldColors())
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Nana.Text, unfocusedTextColor = Nana.Text, focusedBorderColor = Nana.Accent, unfocusedBorderColor = Nana.Hairline,
    focusedLabelColor = Nana.Accent, unfocusedLabelColor = Nana.Muted, cursorColor = Nana.Accent,
)

@Composable
private fun ModeRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, desc: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).selectable(selected, role = Role.RadioButton, onClick = onSelect).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (selected) Nana.Accent else Nana.Muted, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Nana.Text)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
        }
        Icon(if (selected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked, null, tint = if (selected) Nana.Accent else Nana.Muted, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun SheetHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.party_back), tint = Nana.Text)
        }
        Spacer(Modifier.width(4.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Nana.Text, modifier = Modifier.semantics { heading() })
    }
}

@Composable
private fun JoinOnline(name: String, a: PartyActions, onBack: () -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    fun submit() { val c = OnlineApi.normalizeCode(code); if (c == null) bad = true else a.onJoinOnline(c, name) }
    SheetHeader(stringResource(R.string.party_join), onBack)
    Section(stringResource(R.string.party_enter_code))
    OutlinedTextField(code, { code = it.take(20).uppercase(java.util.Locale.ROOT); bad = false }, Modifier.fillMaxWidth(), singleLine = true, isError = bad,
        placeholder = { Text("K7MP-2QXA", color = Nana.Disabled, letterSpacing = 3.sp) },
        supportingText = { Text(stringResource(if (bad) R.string.party_bad_code else R.string.party_enter_code_hint), color = if (bad) Nana.Accent else Nana.Muted) },
        textStyle = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Ltr, letterSpacing = 3.sp),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { submit() }), colors = fieldColors())
    Spacer(Modifier.height(8.dp))
    PillButton(stringResource(R.string.party_ask_host), { submit() }, Modifier.fillMaxWidth())
}

/** The invite code, how long it still works, and ways to pass it on. */
@Composable
private fun InviteBlock(invite: PartyInvite?, serviceUp: Boolean, a: PartyActions) {
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(invite) { while (true) { now = SystemClock.elapsedRealtime(); delay(5_000) } }
    Section(stringResource(R.string.party_code_title))
    if (invite != null && invite.until > now) {
        val shown = OnlineApi.displayCode(invite.code)
        val text = stringResource(R.string.party_share_text) + "\n\n" + shown
        Text(shown, style = MaterialTheme.typography.displaySmall.merge(Tabular).copy(textDirection = TextDirection.Ltr, letterSpacing = 3.sp), fontWeight = FontWeight.Bold,
            color = Nana.Text, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.fillMaxWidth().semantics { contentDescription = shown.toList().joinToString(" ") })
        Text(stringResource(R.string.party_code_valid, ((invite.until - now + 59_999) / 60_000).toInt()), style = MaterialTheme.typography.bodySmall, color = Nana.Muted,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(stringResource(R.string.party_code_new), a.onNewCode, Modifier.weight(1f), primary = false)
            PillButton(stringResource(R.string.party_code_share), {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                runCatching { ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }, Modifier.weight(1f), icon = Icons.Rounded.Share)
        }
    } else {
        Text(stringResource(if (serviceUp) R.string.party_code_none else R.string.party_starting), style = MaterialTheme.typography.bodyMedium, color = Nana.Muted)
        Spacer(Modifier.height(8.dp))
        PillButton(stringResource(R.string.party_code_new), a.onNewCode, primary = false)
    }
}

@Composable
private fun Join(name: String, state: PartyUiState, a: PartyActions, onBack: () -> Unit) {
    DisposableEffect(Unit) { a.onStartDiscovery(); onDispose { a.onStopDiscovery() } }
    var address by rememberSaveable { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.party_back), tint = Nana.Text)
        }
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.party_join), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Nana.Text, modifier = Modifier.semantics { heading() })
    }
    Spacer(Modifier.height(8.dp))
    Section(stringResource(R.string.party_nearby))
    if (state.discovered.isEmpty()) {
        Text(stringResource(if (state.discovering) R.string.party_searching else R.string.party_none_found), style = MaterialTheme.typography.bodyMedium, color = Nana.Muted,
            modifier = Modifier.padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite })
    }
    state.discovered.forEach { h ->
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { a.onJoin(h.host, h.port, h.fingerprint, name) }
            .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Speaker, null, tint = Nana.Accent)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(h.name, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${h.host}:${h.port}", style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr), color = Nana.Muted)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = Nana.Muted)
        }
    }
    Spacer(Modifier.height(12.dp))
    Section(stringResource(R.string.party_manual))
    OutlinedTextField(address, { address = it.take(24); bad = false }, Modifier.fillMaxWidth(), singleLine = true,
        placeholder = { Text("192.168.43.1:40123", color = Nana.Disabled) },
        supportingText = { Text(stringResource(if (bad) R.string.party_bad_address else R.string.party_manual_hint), color = if (bad) Nana.Accent else Nana.Muted) },
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), colors = fieldColors())
    Spacer(Modifier.height(8.dp))
    PillButton(stringResource(R.string.party_connect), {
        val p = parsePartyAddress(address)
        if (p == null) bad = true else a.onJoin(p.first, p.second, null, name)
    }, Modifier.fillMaxWidth())
}

@Composable
private fun Section(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = Nana.Muted, letterSpacing = 1.sp,
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp).semantics { heading() })
}

@Composable
private fun Host(state: PartyUiState, shareable: List<Track>, a: PartyActions) {
    var picking by rememberSaveable { mutableStateOf(false) }
    if (picking) return Picker(shareable, { picking = false }) { a.onShare(it); picking = false }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Title(stringResource(R.string.party_hosting), if (state.phase == PartyPhase.STARTING) stringResource(R.string.party_starting) else state.roomName)
        val online = state.mode == PartyMode.ONLINE
        if (online && !state.serviceUp && state.phase != PartyPhase.STARTING) Text(stringResource(R.string.party_service_down), style = MaterialTheme.typography.bodySmall, color = Nana.Accent,
            modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite })
        if (online && state.phase != PartyPhase.STARTING) InviteBlock(state.invite, state.serviceUp, a)
        if (state.port > 0) {
            Spacer(Modifier.height(10.dp))
            state.addresses.forEach { ip ->
                Text(stringResource(R.string.party_address, ltr("$ip:${state.port}")), style = MaterialTheme.typography.titleMedium.merge(Tabular).copy(textDirection = TextDirection.Ltr),
                    color = Nana.Text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.party_address_hint), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
        }
        Section(stringResource(R.string.party_shared_song))
        val item = state.item
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (item == null) Text(stringResource(R.string.party_no_song), style = MaterialTheme.typography.bodyMedium, color = Nana.Muted)
                else {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOf(item.artist, formatTime(item.durationMs)).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1)
                }
            }
            PillButton(stringResource(if (item == null) R.string.party_choose_song else R.string.party_change_song), { picking = true }, primary = item == null,
                icon = Icons.Rounded.LibraryMusic)
        }
        state.shareError?.let {
            Text(stringResource(if (it == ShareError.UNSUPPORTED_FORMAT) R.string.party_share_unsupported else R.string.party_share_unreadable),
                style = MaterialTheme.typography.bodySmall, color = Nana.Accent, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
        }
        if (item != null) Text(stringResource(R.string.party_host_controls), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, modifier = Modifier.padding(top = 4.dp))
        if (state.requests.isNotEmpty()) {
            Section(stringResource(R.string.party_requests))
            state.requests.forEach { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Initials(r.name)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                        Text(r.name, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(r.code?.let { stringResource(R.string.party_request_code, ltr(it)) } ?: stringResource(R.string.party_request_online), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton(stringResource(R.string.party_deny), { a.onDeny(r.guestId) }, Modifier.weight(1f), primary = false)
                    PillButton(stringResource(R.string.party_approve), { a.onApprove(r.guestId) }, Modifier.weight(1f))
                }
            }
        }
        Section(stringResource(R.string.party_people, state.members.size + 1))
        PersonRow(stringResource(R.string.party_you_host), host = true, onRemove = null)
        state.members.forEach { m -> PersonRow(m.name, host = false, connecting = online && !m.connected, onRemove = { a.onRemove(m.id) }) }
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.party_privacy), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
        if (!online) Text(stringResource(R.string.party_isolation_hint), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(14.dp))
        PillButton(stringResource(R.string.party_end), a.onEnd, Modifier.fillMaxWidth(), primary = false, icon = Icons.Rounded.Close)
    }
}

@Composable
private fun PersonRow(name: String, host: Boolean, connecting: Boolean = false, onRemove: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Initials(name, host)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (connecting) Text(stringResource(R.string.party_person_connecting), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
        }
        if (onRemove != null) Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onRemove), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PersonRemove, stringResource(R.string.party_remove) + " " + name, tint = Nana.Muted)
        }
    }
}

@Composable
private fun Initials(name: String, host: Boolean = false) {
    val letter = name.trim().firstOrNull()?.uppercase() ?: "?"
    Box(Modifier.size(36.dp).clip(CircleShape).background(if (host) Nana.Accent else Nana.Raised2), contentAlignment = Alignment.Center) {
        Text(letter, style = MaterialTheme.typography.labelLarge, color = if (host) Nana.OnAccent else Nana.Text)
    }
}

@Composable
private fun Picker(tracks: List<Track>, onBack: () -> Unit, onPick: (Track) -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    val shown = remember(tracks, q) { if (q.isBlank()) tracks else tracks.filter { it.title.contains(q, true) || it.artist.contains(q, true) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.party_back), tint = Nana.Text)
        }
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.party_choose_song), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Nana.Text, modifier = Modifier.semantics { heading() })
    }
    Text(stringResource(R.string.party_formats), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Nana.Muted) },
        placeholder = { Text(stringResource(R.string.party_search_hint), color = Nana.Disabled) }, colors = fieldColors())
    Spacer(Modifier.height(6.dp))
    if (shown.isEmpty()) Text(stringResource(R.string.party_no_files), style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, modifier = Modifier.padding(vertical = 12.dp))
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
        items(shown, key = { it.id }) { t ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onPick(t) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(t.art, t.id, Modifier.size(44.dp), RoundedCornerShape(6.dp), sizeHint = 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(formatTime(t.durationMs), style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Muted)
            }
        }
    }
}

@Composable
private fun Guest(state: PartyUiState, a: PartyActions) {
    Title(stringResource(R.string.party_title), state.addresses.firstOrNull()?.let { "$it:${state.port}" })
    Spacer(Modifier.height(14.dp))
    when (state.phase) {
        PartyPhase.CONNECTING -> Status(stringResource(if (state.hostName.isBlank()) R.string.party_connecting else R.string.party_connecting_host))
        PartyPhase.AWAITING_APPROVAL -> if (state.mode == PartyMode.ONLINE) {
            Status(stringResource(R.string.party_waiting_host, state.hostName.ifBlank { stringResource(R.string.party_host_badge) }))
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.party_waiting_host_hint), style = MaterialTheme.typography.bodyMedium, color = Nana.Muted)
        } else {
            Status(stringResource(R.string.party_waiting_approval))
            Spacer(Modifier.height(10.dp))
            Text(state.code ?: "", style = MaterialTheme.typography.displaySmall.merge(Tabular).copy(textDirection = TextDirection.Ltr), color = Nana.Text,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
            Text(stringResource(R.string.party_check_code), style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        else -> {
            val status = when (state.phase) {
                PartyPhase.WAITING_FOR_SONG -> stringResource(R.string.party_status_waiting_song)
                PartyPhase.BUFFERING -> stringResource(R.string.party_status_buffering)
                PartyPhase.SYNCING -> if (state.rttMs == null) stringResource(R.string.party_latency) else stringResource(R.string.party_status_syncing)
                PartyPhase.IN_SYNC -> state.syncErrorMs?.let { stringResource(R.string.party_status_in_sync_ms, ltr((if (it >= 0) "+" else "−") + String.format(LocalConfiguration.current.locales[0], "%d", kotlin.math.abs(it)))) } ?: stringResource(R.string.party_status_in_sync)
                PartyPhase.HOST_PAUSED -> stringResource(R.string.party_status_host_paused)
                PartyPhase.LOCAL_PAUSE -> stringResource(R.string.party_status_local_pause)
                PartyPhase.RECONNECTING -> stringResource(R.string.party_status_reconnecting)
                else -> ""
            }
            Status(status, accent = state.phase == PartyPhase.IN_SYNC)
            state.rttMs?.let { Text(stringResource(R.string.party_rtt, it.toInt()), style = MaterialTheme.typography.bodySmall, color = Nana.Muted) }
            state.relayed?.let { Text(stringResource(if (it) R.string.party_route_relay else R.string.party_route_direct), style = MaterialTheme.typography.bodySmall, color = Nana.Muted) }
            state.item?.let { item ->
                Section(stringResource(R.string.party_shared_song))
                Text(item.title, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.artist, style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1)
            }
            Section(stringResource(R.string.party_people, state.members.size + 1))
            PersonRow(stringResource(R.string.party_host_badge), host = true, onRemove = null)
            state.members.forEach { PersonRow(it.name, host = false, onRemove = null) }
            Spacer(Modifier.height(12.dp))
            PillButton(stringResource(R.string.party_resync), a.onResync, Modifier.fillMaxWidth(), primary = false, icon = Icons.Rounded.Sync)
        }
    }
    Spacer(Modifier.height(10.dp))
    PillButton(stringResource(R.string.party_leave), a.onLeave, Modifier.fillMaxWidth(), primary = false, icon = Icons.AutoMirrored.Rounded.ArrowBack)
}

@Composable
private fun Status(text: String, accent: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        if (accent) { Box(Modifier.size(8.dp).background(Nana.Accent, CircleShape)); Spacer(Modifier.width(8.dp)) }
        Text(text, style = MaterialTheme.typography.titleMedium, color = Nana.Text)
    }
}

@Composable
private fun Ended(state: PartyUiState, a: PartyActions) {
    Title(stringResource(R.string.party_ended))
    Spacer(Modifier.height(8.dp))
    val msg = when (state.endReason) {
        PartyEndReason.ENDED_BY_HOST -> R.string.party_end_host
        PartyEndReason.DENIED -> R.string.party_end_denied
        PartyEndReason.REMOVED -> R.string.party_end_removed
        PartyEndReason.FULL -> R.string.party_end_full
        PartyEndReason.BUSY -> R.string.party_end_busy
        PartyEndReason.HOST_LOST -> if (state.mode == PartyMode.ONLINE) R.string.party_end_host_lost_online else R.string.party_end_host_lost
        PartyEndReason.UNREACHABLE -> R.string.party_end_unreachable
        PartyEndReason.IDENTITY -> R.string.party_end_identity
        PartyEndReason.VERSION -> R.string.party_end_version
        PartyEndReason.PLAYER_GONE -> R.string.party_end_player
        PartyEndReason.NO_NETWORK -> R.string.party_end_no_network
        PartyEndReason.ERROR -> R.string.party_end_error
        PartyEndReason.SIGN_IN -> R.string.party_end_signin
        PartyEndReason.BAD_CODE -> R.string.party_end_code
        PartyEndReason.SLOW_DOWN -> R.string.party_end_slow
        PartyEndReason.NO_INTERNET -> R.string.party_end_no_internet
        PartyEndReason.ONLINE_OFF -> R.string.party_end_online_off
        PartyEndReason.NOT_INVITED -> R.string.party_end_not_invited
        PartyEndReason.NO_ANSWER -> R.string.party_end_no_answer
        PartyEndReason.TIME_UP -> R.string.party_end_time
        PartyEndReason.OTHER_DEVICE -> R.string.party_end_other
        PartyEndReason.NO_ROUTE -> R.string.party_end_no_route
        PartyEndReason.NOT_MEMBER -> R.string.party_end_not_member
        PartyEndReason.UNSUPPORTED -> R.string.party_end_unsupported
        else -> R.string.party_end_left
    }
    Text(stringResource(msg), style = MaterialTheme.typography.bodyLarge, color = Nana.Text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    Spacer(Modifier.height(14.dp))
    PillButton(stringResource(R.string.party_done), a.onDone, Modifier.fillMaxWidth())
}
