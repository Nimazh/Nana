package app.Nana.ui.listening

import android.os.Build
import android.view.HapticFeedbackConstants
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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.Nana.R
import app.Nana.audio.AudioLabels
import app.Nana.data.Art
import app.Nana.listening.*
import app.Nana.ui.components.*
import app.Nana.ui.screens.NanaSheet
import app.Nana.ui.theme.LocalPalette
import app.Nana.ui.theme.Nana
import app.Nana.ui.theme.Tabular
import app.Nana.ui.theme.themedBackground
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

class ListeningActions(
    val onBack: () -> Unit = {}, val onSettings: () -> Unit = {}, val onPeriod: (PeriodKind) -> Unit = {}, val onStep: (Boolean) -> Unit = {}, val onDay: (LocalDate) -> Unit = {},
    val onRange: (LocalDate, LocalDate) -> Unit = { _, _ -> }, val onGoal: (Int) -> Unit = {}, val onShare: () -> Unit = {}, val onResume: () -> Unit = {}, val onTrack: (String) -> Unit = {},
)

@Composable fun rememberListeningText(cal: Calendars): ListeningText { val c = LocalContext.current; val k = LocalConfiguration.current; return remember(c, k, cal) { ListeningText(c.resources, cal) } }

/** The whole dashboard. Plain data in, callbacks out; the numbers come from [ListeningAnalytics]. */
@Composable
fun ListeningScreen(ui: ListeningUi?, artOf: (String) -> Art?, actions: ListeningActions, contentPadding: PaddingValues, modifier: Modifier = Modifier, list: LazyListState = rememberLazyListState()) {
    var goalOpen by remember { mutableStateOf(false) }; var rangeOpen by remember { mutableStateOf(false) }
    var allSongs by rememberSaveable { mutableStateOf(false) }; var allArtists by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxSize().themedBackground(), state = list, contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 16.dp)) {
        item(key = "bar") { CenteredTopBar(stringResource(R.string.la_title), Modifier.statusBarsPadding(), onBack = actions.onBack) { CircleIconButton(Icons.Rounded.Tune, stringResource(R.string.la_settings), actions.onSettings) } }
        if (ui == null) return@LazyColumn
        if (!ui.prefs.active) item(key = "off") { InfoCard(stringResource(if (ui.prefs.record) R.string.la_private_on else R.string.la_off), stringResource(R.string.la_set_record_body), icon = Icons.Rounded.VisibilityOff, actions = listOf(stringResource(R.string.la_turn_on) to actions.onResume)) }
        item(key = "ring") { DayRing(ui) { goalOpen = true } }
        if (ui.empty) { item(key = "empty") { StateMessage(Icons.Rounded.GraphicEq, stringResource(R.string.la_empty_title), stringResource(R.string.la_empty_body)) }; item(key = "since") { Since(ui) }; return@LazyColumn }
        item(key = "periods") { Periods(ui, actions) { rangeOpen = true } }
        item(key = "chart") { ChartSection(ui, actions) }
        if (ui.report.totalMs > 0) {
            item(key = "facts") { Facts(ui) }
            if (ui.period.kind == PeriodKind.MONTH) item(key = "calendar") { val t = rememberListeningText(ui.cal); Block(stringResource(R.string.la_calendar)) { MonthCalendar(ui.period.from, ui, t, actions.onDay, nothing = stringResource(R.string.la_nothing), noData = stringResource(R.string.la_no_data)); Spacer(Modifier.height(12.dp)); HeatLegend(stringResource(R.string.la_less), stringResource(R.string.la_more), stringResource(R.string.la_no_data)) } }
            item(key = "words") { Words(ui, actions.onShare) }
            songs(ui, artOf, allSongs, { allSongs = !allSongs }, actions)
            artists(ui, artOf, allArtists) { allArtists = !allArtists }
            item(key = "albums") { Albums(ui, artOf) }
            if (ui.report.genres.isNotEmpty()) item(key = "genres") { Genres(ui) }
            item(key = "habits") { Habits(ui) }
            item(key = "quality") { Quality(ui) }
        } else if (ui.period.kind == PeriodKind.MONTH) item(key = "calendar") { val t = rememberListeningText(ui.cal); Block(stringResource(R.string.la_calendar)) { MonthCalendar(ui.period.from, ui, t, actions.onDay, nothing = stringResource(R.string.la_nothing), noData = stringResource(R.string.la_no_data)) } }
        item(key = "records") { RecordsBlock(ui) }
        item(key = "since") { Since(ui) }
    }
    if (goalOpen && ui != null) GoalSheet(ui, { actions.onGoal(it); goalOpen = false }) { goalOpen = false }
    if (rangeOpen && ui != null) RangeSheet(ui, { a, b -> actions.onRange(a, b); rangeOpen = false }) { rangeOpen = false }
}

// ---------------- the day ----------------

@Composable
private fun DayRing(ui: ListeningUi, onGoal: () -> Unit) {
    val t = rememberListeningText(ui.cal); val day = if (ui.period.kind == PeriodKind.TODAY) ui.period.from else ui.today; val ms = ui.ms(day); val goal = ui.goalMs; val part = if (goal > 0) ms.toFloat() / goal else 0f; val view = LocalView.current
    // Celebrates only a goal that is reached while looking, once a day.
    var before by remember(day, goal) { mutableFloatStateOf(part) }; var cheers by remember { mutableIntStateOf(0) }; var done by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(part) { if (goal > 0 && day == ui.today && before < 1f && part >= 1f && done != day.toEpochDay()) { done = day.toEpochDay(); cheers++; view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS) }; before = part }
    val title = if (day == ui.today) stringResource(R.string.la_today) else t.dayLong(day); val big = t.duration(ms); val pct = (part * 100).toInt()
    val share = if (goal > 0) stringResource(R.string.la_goal_share, pct, t.duration(goal)) else stringResource(R.string.la_goal_none)
    val rest = if (goal <= 0) null else if (ms < goal) stringResource(R.string.la_goal_left, t.duration(maxOf(60_000, (goal - ms + 59_999) / 60_000 * 60_000))) else if (ms - goal < 60_000) stringResource(R.string.la_goal_done) else stringResource(R.string.la_goal_over, t.duration(ms - goal))
    val label = stringResource(R.string.la_goal)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        VinylRing(part, Modifier.widthIn(max = 300.dp).fillMaxWidth(0.76f).aspectRatio(1f).clip(CircleShape).clickable(onClickLabel = label, onClick = onGoal).semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo(part.coerceIn(0f, 1f), 0f..1f) }, hasGoal = goal > 0, celebrate = cheers) {
            Column(Modifier.fillMaxWidth(0.66f), horizontalAlignment = Alignment.CenterHorizontally) {
                val long = big.length > 9
                Text(big, style = MaterialTheme.typography.headlineMedium.merge(Tabular).copy(fontSize = if (long) 25.sp else 40.sp, lineHeight = if (long) 32.sp else 46.sp, fontWeight = FontWeight.Bold), color = Nana.Text, textAlign = TextAlign.Center)
                Text(title, style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, textAlign = TextAlign.Center, maxLines = 2)
            }
        }
        Spacer(Modifier.height(10.dp)); Text(share, style = MaterialTheme.typography.titleSmall, color = Nana.Text)
        if (rest != null) Text(rest, style = MaterialTheme.typography.bodySmall, color = if (ms >= goal) Nana.Accent else Nana.Muted)
    }
}

// ---------------- periods and chart ----------------

@Composable
private fun Periods(ui: ListeningUi, a: ListeningActions, openRange: () -> Unit) {
    val names = listOf(PeriodKind.TODAY to R.string.la_p_today, PeriodKind.WEEK to R.string.la_p_week, PeriodKind.MONTH to R.string.la_p_month, PeriodKind.YEAR to R.string.la_p_year, PeriodKind.ALL to R.string.la_p_all, PeriodKind.CUSTOM to R.string.la_p_custom)
    val t = rememberListeningText(ui.cal)
    Column(Modifier.padding(top = 18.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Row(Modifier.background(Nana.Raised, CircleShape).padding(3.dp).selectableGroup()) {
                names.forEach { (k, n) -> val on = ui.period.kind == k; Box(Modifier.heightIn(min = 42.dp).clip(CircleShape).background(if (on) Nana.Raised2 else Color.Transparent).selectable(on, role = Role.Tab) { if (k == PeriodKind.CUSTOM) openRange() else a.onPeriod(k) }.padding(horizontal = 15.dp), contentAlignment = Alignment.Center) { Text(stringResource(n), style = MaterialTheme.typography.labelLarge, color = if (on) Nana.Text else Nana.Muted, maxLines = 1) } }
            }
        }
        val back = ui.period.kind != PeriodKind.ALL && ui.period.from > minOf(ui.cover.since, LocalDate.ofEpochDay((ui.days.keys.minOrNull() ?: Int.MAX_VALUE).toLong())); val forward = ui.period.kind != PeriodKind.ALL && ui.period.to < ui.today
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Step(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.la_prev), back) { a.onStep(false) }
            Text(t.title(ui.period, ui.today), style = MaterialTheme.typography.titleMedium, color = Nana.Text, textAlign = TextAlign.Center, modifier = Modifier.weight(1f).semantics { heading(); liveRegion = LiveRegionMode.Polite })
            Step(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.la_next), forward) { a.onStep(true) }
        }
    }
}
@Composable private fun Step(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, f: () -> Unit) = Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled = on, role = Role.Button, onClick = f).semantics { contentDescription = label }, contentAlignment = Alignment.Center) { Icon(icon, null, tint = if (on) Nana.Text else Nana.Disabled) }

@Composable
private fun ChartSection(ui: ListeningUi, a: ListeningActions) {
    val t = rememberListeningText(ui.cal); val r = ui.report; var picked by remember(ui.period) { mutableIntStateOf(-1) }
    val bars = remember(r.bars, t) { r.bars.map { ChartBar(it.ms, it.known, it.current && it.hour < 0, t.axis(r.period, it), t.bar(it)) } }
    val known = r.bars.any { it.known }; val sel = r.bars.getOrNull(picked)
    val none = stringResource(R.string.la_no_data); val spoken = remember(bars) { bars.filter { it.value > 0 }.joinToString(", ") { it.label + " " + t.duration(it.value) } }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Text(if (sel == null) t.duration(r.totalMs) else if (!sel.known) none else t.duration(sel.ms), style = MaterialTheme.typography.headlineMedium.merge(Tabular).copy(fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp), color = Nana.Text)
        val line = if (sel != null) t.bar(sel) else if (r.totalMs == 0L) stringResource(if (known) R.string.la_empty_period else R.string.la_unknown_period) else t.comparison(r.comparison, r.period, ui.today) ?: (stringResource(R.string.la_average) + " " + t.duration(r.averageMs))
        Row(Modifier.fillMaxWidth().heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(line, style = MaterialTheme.typography.bodyMedium, color = Nana.Muted, modifier = Modifier.weight(1f))
            // A day in a chart is a door to its own report.
            if (sel != null && sel.from == sel.to && sel.hour < 0 && sel.known) Text(stringResource(R.string.la_report), style = MaterialTheme.typography.labelLarge, color = Nana.Accent, modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { a.onDay(sel.from) }.padding(horizontal = 10.dp, vertical = 6.dp))
        }
        Spacer(Modifier.height(6.dp))
        val perDay = r.bars.isNotEmpty() && r.bars.first().hour < 0 && r.bars.all { it.from == it.to }
        BarChart(bars, if (perDay) ui.goalMs else 0, picked, { picked = it }, { t.short(it) }, spoken)
    }
}

// ---------------- facts ----------------

@Composable
private fun Block(title: String, trailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 30.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) { Text(title, style = MaterialTheme.typography.titleLarge, color = Nana.Text, modifier = Modifier.weight(1f).semantics { heading() }); trailing?.invoke() }
    content()
}
/** Label and value, two to a row, separated by hairlines only. */
@Composable
private fun Pairs(items: List<Pair<String, String>>) = Column { items.chunked(2).forEachIndexed { i, row -> if (i > 0) HorizontalDivider(color = Nana.Hairline)
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) { row.forEach { (k, v) -> Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) { Text(k, style = MaterialTheme.typography.bodySmall, color = Nana.Muted); Spacer(Modifier.height(2.dp)); Text(v, style = MaterialTheme.typography.titleMedium.merge(Tabular), color = Nana.Text, maxLines = 2, overflow = TextOverflow.Ellipsis) } }; if (row.size == 1) Spacer(Modifier.weight(1f)) } } }

@Composable
private fun Facts(ui: ListeningUi) {
    val t = rememberListeningText(ui.cal); val r = ui.report; val one = r.period.days == 1; val year = r.bars.size > 1 && r.bars.first().let { it.hour < 0 && it.from != it.to }
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) { Pairs(buildList {
        if (!one) add(stringResource(R.string.la_average) to t.duration(r.averageMs))
        if (!one && ui.goalMs > 0) add(stringResource(R.string.la_goal_days) to stringResource(R.string.la_goal_days_of, r.goalDays, r.knownDays))
        add(stringResource(R.string.la_sessions) to t.number(r.sessions)); add(stringResource(R.string.la_longest) to t.duration(r.longestSessionMs))
        add(stringResource(R.string.la_songs) to t.number(r.songs)); add(stringResource(R.string.la_artists) to t.number(r.artists)); add(stringResource(R.string.la_albums) to t.number(r.albums))
        if (!one) r.bestDay?.let { add(stringResource(R.string.la_best_day) to LocalDate.ofEpochDay(it.localDay.toLong()).let { d -> if (r.period.days <= 7) t.weekday(d.dayOfWeek) else t.day(d) }) }
        if (year) { val known = r.bars.filter { it.known }; known.maxByOrNull { it.ms }?.let { add(stringResource(if (r.period.days > 800) R.string.la_p_year else R.string.la_best_month) to t.bar(it)) }; if (known.isNotEmpty() && r.period.days <= 800) add(stringResource(R.string.la_monthly_average) to t.duration(r.totalMs / known.size)) }
    }) }
}

@Composable
private fun Words(ui: ListeningUi, onShare: () -> Unit) { val t = rememberListeningText(ui.cal)
    Block(stringResource(R.string.la_report)) { Text(t.sentences(ui.report, ui.today), style = MaterialTheme.typography.bodyLarge, color = Nana.Text); Spacer(Modifier.height(14.dp)); PillButton(stringResource(R.string.la_share), onShare, icon = Icons.Rounded.IosShare, primary = false) } }

@Composable private fun More(open: Boolean, f: () -> Unit) = Text(stringResource(if (open) R.string.la_show_less else R.string.la_show_all), style = MaterialTheme.typography.labelLarge, color = Nana.Muted, modifier = Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = f).padding(horizontal = 10.dp, vertical = 8.dp))

private fun LazyListScope.songs(ui: ListeningUi, artOf: (String) -> Art?, open: Boolean, toggle: () -> Unit, a: ListeningActions) {
    val all = ui.report.topTracks; item(key = "songs-title") { Block(stringResource(R.string.la_top_songs), if (all.size > 5) ({ More(open, toggle) }) else null) {} }
    val shown = all.take(if (open) 50 else 5)
    items(shown.size, key = { "song-" + shown[it].trackId }) { i -> val s = shown[i]; val t = rememberListeningText(ui.cal)
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = s.title) { a.onTrack(s.trackId) }.padding(horizontal = 20.dp, vertical = 7.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Rank(t.number(i + 1), s.moved); Artwork(artOf(s.trackId), s.trackId, Modifier.size(48.dp), RoundedCornerShape(10.dp), sizeHint = 48.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Text(s.title, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(s.artist, style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp)); Box(Modifier.fillMaxWidth().height(3.dp).background(Nana.Raised2, CircleShape)) { Box(Modifier.fillMaxWidth((s.ms.toFloat() / all.first().ms).coerceIn(0.02f, 1f)).fillMaxHeight().background(Nana.Accent, CircleShape)) } }
            Column(horizontalAlignment = Alignment.End) { Text(t.duration(s.ms), style = MaterialTheme.typography.labelLarge.merge(Tabular), color = Nana.Text); Text(pluralStringResource(R.plurals.la_plays, s.plays, s.plays) + " · " + percent(s.share, t), style = MaterialTheme.typography.bodySmall, color = Nana.Muted) }
        } }
}
private fun percent(f: Float, t: ListeningText) = (f * 100).let { if (it > 0 && it < 1) "<" + t.number(1) else t.number(it.roundToInt()) } + if (t.number(1) == "1") "%" else "٪"
@Composable private fun Rank(n: String, moved: Int?) = Column(Modifier.width(34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Text(n, style = MaterialTheme.typography.titleSmall.merge(Tabular), color = Nana.Muted)
    if (moved != null && moved != 0) { val d = stringResource(if (moved > 0) R.string.la_up else R.string.la_down, abs(moved)); Icon(if (moved > 0) Icons.Rounded.ArrowDropUp else Icons.Rounded.ArrowDropDown, d, tint = if (moved > 0) Nana.Accent else Nana.Muted, modifier = Modifier.size(20.dp)) }
}

private fun LazyListScope.artists(ui: ListeningUi, artOf: (String) -> Art?, open: Boolean, toggle: () -> Unit) {
    val all = ui.report.topArtists; if (all.isEmpty()) return
    item(key = "artists-title") { Block(stringResource(R.string.la_top_artists), if (all.size > 5) ({ More(open, toggle) }) else null) {} }
    val shown = all.take(if (open) 50 else 5)
    items(shown.size, key = { "artist-" + shown[it].name }) { i -> val s = shown[i]; val t = rememberListeningText(ui.cal)
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 7.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Rank(t.number(i + 1), null); Artwork(artOf(s.topTrackId), s.name, Modifier.size(48.dp), CircleShape, sizeHint = 48.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Text(s.name, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(stringResource(R.string.la_top_track_is, s.topTrack), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Column(horizontalAlignment = Alignment.End) { Text(t.duration(s.ms), style = MaterialTheme.typography.labelLarge.merge(Tabular), color = Nana.Text); Text(pluralStringResource(R.plurals.la_n_songs, s.songs, s.songs) + " · " + pluralStringResource(R.plurals.la_plays, s.plays, s.plays), style = MaterialTheme.typography.bodySmall, color = Nana.Muted) }
        } }
}

@Composable
private fun Albums(ui: ListeningUi, artOf: (String) -> Art?) { val all = ui.report.topAlbums.take(10); if (all.isEmpty()) return; val t = rememberListeningText(ui.cal)
    Column(Modifier.padding(top = 30.dp)) { Text(stringResource(R.string.la_top_albums), style = MaterialTheme.typography.titleLarge, color = Nana.Text, modifier = Modifier.padding(horizontal = 20.dp).semantics { heading() }); Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { all.forEach { s -> Column(Modifier.width(124.dp).semantics(mergeDescendants = true) {}) { Artwork(artOf(s.trackId), s.key, Modifier.size(124.dp), RoundedCornerShape(14.dp), sizeHint = 124.dp); Spacer(Modifier.height(8.dp)); Text(s.title, style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(s.artist, style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(t.duration(s.ms) + " · " + pluralStringResource(R.plurals.la_n_songs, s.songs, s.songs), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 2) } } } } }

/** Name, thin bar, time. */
@Composable
private fun ShareRow(name: String, ms: Long, of: Long, t: ListeningText, swatch: Color? = null, onClick: (() -> Unit)? = null, dim: Boolean = false) = Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick) else Modifier).padding(vertical = 9.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
    if (swatch != null) { Box(Modifier.size(10.dp).background(swatch, CircleShape)); Spacer(Modifier.width(12.dp)) }
    Text(name, style = MaterialTheme.typography.bodyLarge, color = if (dim) Nana.Muted else Nana.Text, modifier = Modifier.weight(1f).padding(end = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(t.duration(ms), style = MaterialTheme.typography.labelLarge.merge(Tabular), color = if (dim) Nana.Muted else Nana.Text); Text(percent(ms.toFloat() / of.coerceAtLeast(1), t), style = MaterialTheme.typography.bodySmall.merge(Tabular), color = Nana.Muted, textAlign = TextAlign.End, modifier = Modifier.width(44.dp))
}

@Composable
private fun Genres(ui: ListeningUi) { val t = rememberListeningText(ui.cal); val r = ui.report
    Block(stringResource(R.string.la_genres)) { r.genres.take(6).forEach { ShareRow(it.key, it.ms, r.genreKnownMs, t) }; Text(stringResource(R.string.la_genres_note, (r.genreKnownMs * 100 / r.totalMs.coerceAtLeast(1)).toInt()), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, modifier = Modifier.padding(top = 6.dp)) } }

@Composable
private fun Habits(ui: ListeningUi) { val t = rememberListeningText(ui.cal); val r = ui.report; val parts = r.dayParts
    Block(stringResource(R.string.la_habits)) {
        val names = listOf(R.string.la_morning, R.string.la_afternoon, R.string.la_evening, R.string.la_night); val max = parts.max().coerceAtLeast(1)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) { names.forEachIndexed { i, n -> Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) { Box(Modifier.fillMaxWidth().height(5.dp).background(Nana.Raised2, CircleShape)) { if (parts[i] > 0) Box(Modifier.fillMaxWidth((parts[i].toFloat() / max).coerceIn(0.04f, 1f)).fillMaxHeight().background(if (parts[i] == max) Nana.Accent else Nana.Accent.copy(alpha = 0.5f), CircleShape)) }; Spacer(Modifier.height(8.dp)); Text(stringResource(n), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1); Text(percent(parts[i].toFloat() / r.totalMs.coerceAtLeast(1), t), style = MaterialTheme.typography.titleSmall.merge(Tabular), color = Nana.Text) } } }
        Spacer(Modifier.height(10.dp))
        Pairs(buildList {
            r.busiestHour?.let { add(stringResource(R.string.la_busiest) to t.hours(it)) }; add(stringResource(R.string.la_avg_session) to t.duration(r.averageSessionMs))
            if (r.period.days >= 7) { add(stringResource(R.string.la_weekdays) to t.duration(r.weekdayMs)); add(stringResource(R.string.la_weekend) to t.duration(r.weekendMs)) }
            if (r.period.days > 7) r.favouriteWeekday?.let { add(stringResource(R.string.la_fav_day) to t.weekday(it)) }
            r.mostRepeated?.let { add(stringResource(R.string.la_repeated) to it.title + " · " + pluralStringResource(R.plurals.la_plays, it.plays, it.plays)) }
            add(stringResource(R.string.la_new_share) to percent(r.newToYouMs.toFloat() / r.totalMs.coerceAtLeast(1), t))
        })
        Text(stringResource(R.string.la_new_note), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
    } }

@Composable
private fun Quality(ui: ListeningUi) { val t = rememberListeningText(ui.cal); val r = ui.report; var by by rememberSaveable { mutableIntStateOf(0) }; var picked by remember(by, r.period) { mutableIntStateOf(-1) }; val p = LocalPalette.current; val unknown = stringResource(R.string.aq_unknown)
    val slices = when (by) { 0 -> r.qualities.map { t.quality(it.key) to it.ms }; 1 -> r.codecs.map { it.key.ifEmpty { unknown } to it.ms }; 2 -> r.routes.map { t.route(it.key) to it.ms }; else -> r.rates.map { AudioLabels.rate(it.key.toInt()) to it.ms } }.groupBy { it.first }.map { (k, v) -> k to v.sumOf { it.second } }
    val shades = listOf(p.accent, p.accent.copy(alpha = 0.62f), p.accent.copy(alpha = 0.36f), p.text.copy(alpha = 0.55f), p.text.copy(alpha = 0.34f), p.text.copy(alpha = 0.18f)); val total = slices.sumOf { it.second }
    Block(stringResource(R.string.la_quality)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(R.string.la_by_quality, R.string.la_by_codec, R.string.la_by_output, R.string.la_by_rate).forEachIndexed { i, n -> val on = by == i; Box(Modifier.heightIn(min = 40.dp).clip(CircleShape).background(if (on) Nana.Raised2 else Color.Transparent).selectable(on, role = Role.Tab) { by = i }.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) { Text(stringResource(n), style = MaterialTheme.typography.labelLarge, color = if (on) Nana.Text else Nana.Muted) } } }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Donut(slices.map { it.second }, shades, picked, Modifier.size(100.dp).clearAndSetSemantics { }) { val s = slices.getOrNull(if (picked >= 0) picked else 0); if (s != null) Text(percent(s.second.toFloat() / total.coerceAtLeast(1), t), style = MaterialTheme.typography.titleLarge.merge(Tabular), color = Nana.Text) }
            Spacer(Modifier.width(14.dp)); Column(Modifier.weight(1f)) { slices.take(6).forEachIndexed { i, (n, ms) -> ShareRow(n, ms, total, t, shades[i % shades.size], { picked = if (picked == i) -1 else i }, picked >= 0 && picked != i) } }
        }
        Spacer(Modifier.height(10.dp)); Text(stringResource(R.string.la_quality_note), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
    } }

@Composable
private fun RecordsBlock(ui: ListeningUi) { val t = rememberListeningText(ui.cal); val r = ui.records
    Block(stringResource(R.string.la_records)) {
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.semantics(mergeDescendants = true) {}) { Text(t.number(r.listening.current), style = MaterialTheme.typography.headlineMedium.merge(Tabular).copy(fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Bold), color = Nana.Accent); Spacer(Modifier.width(10.dp)); Column(Modifier.padding(bottom = 6.dp)) { Text(stringResource(R.string.la_streak), style = MaterialTheme.typography.titleSmall, color = Nana.Text); Text(stringResource(R.string.la_streak_note), style = MaterialTheme.typography.bodySmall, color = Nana.Muted) } }
        Spacer(Modifier.height(4.dp))
        Pairs(buildList {
            add(stringResource(R.string.la_streak_best) to pluralStringResource(R.plurals.la_n_days, r.listening.longest, r.listening.longest)); if (ui.goalMs > 0) add(stringResource(R.string.la_goal_streak) to pluralStringResource(R.plurals.la_n_days, r.goal.current, r.goal.current))
            r.bestDay?.let { add(stringResource(R.string.la_day_record) to t.duration(it.ms) + " · " + t.day(LocalDate.ofEpochDay(it.localDay.toLong()))) }; r.bestWeek?.let { add(stringResource(R.string.la_best_week) to t.duration(it.ms) + " · " + t.day(LocalDate.ofEpochDay(it.localDay.toLong()))) }
            if (r.longestSessionMs > 0) add(stringResource(R.string.la_longest) to t.duration(r.longestSessionMs)); r.topTrack?.let { add(stringResource(R.string.la_most_played) to it.title) }; r.topArtist?.let { add(stringResource(R.string.la_top_artist) to it.name) }
        })
        if (r.milestones.isNotEmpty()) { Spacer(Modifier.height(10.dp)); Text(stringResource(R.string.la_milestones), style = MaterialTheme.typography.bodySmall, color = Nana.Muted); Spacer(Modifier.height(4.dp)); Text(r.milestones.joinToString("  ·  ") { t.milestone(it) }, style = MaterialTheme.typography.titleSmall, color = Nana.Text) }
    } }

@Composable private fun Since(ui: ListeningUi) { val t = rememberListeningText(ui.cal); Text(stringResource(R.string.la_since, t.full(ui.cover.since)), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp)) }

// ---------------- sheets ----------------

val GoalChoices = listOf(15, 30, 45, 60, 90, 120, 180)

@Composable
fun GoalSheet(ui: ListeningUi, onPick: (Int) -> Unit, onDismiss: () -> Unit) = NanaSheet(onDismiss) { val t = rememberListeningText(ui.cal); GoalContent(ui.prefs.goalMin, t, onPick) }

@Composable
fun GoalContent(current: Int, t: ListeningText, onPick: (Int) -> Unit) {
    var custom by remember { mutableIntStateOf(if (current > 0) current else 60) }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
        Text(stringResource(R.string.la_goal), style = MaterialTheme.typography.titleLarge, color = Nana.Text, modifier = Modifier.semantics { heading() }); Spacer(Modifier.height(4.dp)); Text(stringResource(R.string.la_goal_body), style = MaterialTheme.typography.bodySmall, color = Nana.Muted); Spacer(Modifier.height(14.dp))
        (GoalChoices + 0).chunked(2).forEach { row -> Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { m -> val on = m == current; Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape).background(if (on) Nana.Accent else Nana.Raised2).selectable(on, role = Role.RadioButton) { onPick(m) }.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) { Text(if (m == 0) stringResource(R.string.la_goal_none) else t.duration(m * 60_000L), style = MaterialTheme.typography.labelLarge, color = if (on) Nana.OnAccent else Nana.Text, textAlign = TextAlign.Center) } } } }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.la_goal_custom), style = MaterialTheme.typography.titleSmall, color = Nana.Text, modifier = Modifier.weight(1f))
            CircleIconButton(Icons.Rounded.Remove, "−5", { custom = (custom - 5).coerceAtLeast(5) }, container = Nana.Raised2); Text(t.duration(custom * 60_000L), style = MaterialTheme.typography.titleSmall.merge(Tabular), color = Nana.Text, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 92.dp).padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }); CircleIconButton(Icons.Rounded.Add, "+5", { custom = (custom + 5).coerceAtMost(720) }, container = Nana.Raised2)
        }
        Spacer(Modifier.height(10.dp)); PillButton(stringResource(R.string.la_goal_save), { onPick(custom) }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun RangeSheet(ui: ListeningUi, onPick: (LocalDate, LocalDate) -> Unit, onDismiss: () -> Unit) = NanaSheet(onDismiss) {
    val t = rememberListeningText(ui.cal); var month by remember { mutableStateOf(ui.cal.system.monthStart(ui.today)) }; var a by remember { mutableStateOf<LocalDate?>(null) }; var b by remember { mutableStateOf<LocalDate?>(null) }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
        Text(stringResource(R.string.la_pick_range), style = MaterialTheme.typography.titleLarge, color = Nana.Text, modifier = Modifier.semantics { heading() }); Text(if (a == null) stringResource(R.string.la_pick_hint) else t.full(a!!) + " – " + (b?.let(t::full) ?: "…"), style = MaterialTheme.typography.bodyMedium, color = Nana.Muted)
        Row(verticalAlignment = Alignment.CenterVertically) { Step(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.la_prev), true) { month = ui.cal.system.previousMonth(month) }; Text(t.month(month) + " " + t.year(month), style = MaterialTheme.typography.titleMedium, color = Nana.Text, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)); Step(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.la_next), ui.cal.system.nextMonth(month) <= ui.today) { month = ui.cal.system.nextMonth(month) } }
        MonthCalendar(month, ui, t, { d -> if (a == null || b != null) { a = d; b = null } else { b = maxOf(a!!, d); a = minOf(a!!, d) } }, range = a?.let { it to (b ?: it) }, showHeat = false, nothing = stringResource(R.string.la_nothing), noData = stringResource(R.string.la_no_data)); Spacer(Modifier.height(14.dp))
        PillButton(stringResource(R.string.la_apply), { a?.let { onPick(it, b ?: it) } }, Modifier.fillMaxWidth(), primary = a != null)
    }
}

// ---------------- Home ----------------

/** One quiet line on Home: a small record, today's time, and how it compares with yesterday. */
@Composable
fun HomeListeningRow(h: HomeListening, onOpen: () -> Unit) {
    val t = rememberListeningText(remember { Calendars(CalendarSystem.GREGORIAN, java.time.DayOfWeek.MONDAY) }); val part = if (h.goalMs > 0) h.todayMs.toFloat() / h.goalMs else 0f; val label = stringResource(R.string.la_open)
    val second = when { !h.recording -> stringResource(R.string.la_set_private); h.yesterdayMs == null -> stringResource(R.string.la_home_first); else -> { val d = h.todayMs - h.yesterdayMs; if (abs(d) < 60_000) stringResource(R.string.la_home_same) else stringResource(if (d > 0) R.string.la_home_more else R.string.la_home_less, t.duration(abs(d))) } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).clip(RoundedCornerShape(20.dp)).background(Nana.Raised).clickable(onClickLabel = label, role = Role.Button, onClick = onOpen).padding(12.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        VinylRing(part, Modifier.size(56.dp), stroke = 5.dp, hasGoal = h.goalMs > 0) { if (h.goalMs > 0) Text((part * 100).toInt().coerceAtMost(999).let { t.number(it) }, style = MaterialTheme.typography.labelMedium.merge(Tabular), color = Nana.Text, modifier = Modifier.clearAndSetSemantics { }) }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(stringResource(R.string.la_today), style = MaterialTheme.typography.bodySmall, color = Nana.Muted); Text(t.duration(h.todayMs), style = MaterialTheme.typography.titleLarge.merge(Tabular), color = Nana.Text); Text(second, style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Nana.Muted)
    }
}
