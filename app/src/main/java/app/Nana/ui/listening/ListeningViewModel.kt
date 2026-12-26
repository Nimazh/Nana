package app.Nana.ui.listening

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.Nana.NanaApplication
import app.Nana.data.ListeningPrefs
import app.Nana.listening.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** The small summary on Home. */
data class HomeListening(val todayMs: Long, val goalMs: Long, /** Yesterday up to this time of day; null while there is no yesterday to compare with. */ val yesterdayMs: Long?, val recording: Boolean)

data class ListeningUi(
    val now: LocalDateTime, val cal: Calendars, val prefs: ListeningPrefs, val days: Map<Int, Long>, val cover: Coverage, val period: Period, val report: Report, val records: Records, val yesterdayMs: Long?,
) {
    val today: LocalDate get() = now.toLocalDate()
    val goalMs: Long get() = prefs.goalMin * 60_000L
    fun ms(d: LocalDate): Long = days[ListeningAnalytics.day(d)] ?: 0
    val empty: Boolean get() = days.isEmpty()
}

/** Which period is shown. */
data class Selection(val kind: PeriodKind = PeriodKind.TODAY, val anchor: LocalDate? = null, val custom: Pair<LocalDate, LocalDate>? = null)

/** Emits when the local day changes, checked once a minute while somebody looks. */
fun dayFlow(): Flow<LocalDate> = flow { while (true) { emit(LocalDate.now()); delay(minOf(60_000L, java.time.Duration.between(LocalTime.now(), LocalTime.MAX).toMillis() + 500)) } }.distinctUntilChanged()

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
fun homeListening(repo: ListeningRepository, prefs: Flow<ListeningPrefs>): Flow<HomeListening?> = combine(dayFlow().flatMapLatest { d -> repo.dao.observeDaysFrom(ListeningAnalytics.day(d) - 1).map { d to it } }, prefs, repo.since) { (d, sums), p, since ->
    if (!p.record) return@combine null
    val day = ListeningAnalytics.day(d); val zone = ZoneId.systemDefault(); val known = since != null && LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(since), zone).toLocalDate() < d
    HomeListening(sums.firstOrNull { it.localDay == day }?.ms ?: 0, p.goalMin * 60_000L, if (known) repo.dao.sumUntil(day - 1, day - 1, LocalDateTime.now().minusDays(1).atZone(zone).toInstant().toEpochMilli()) else null, p.active)
}.flowOn(Dispatchers.Default)

class ListeningActivityViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as NanaApplication).container
    private val repo = c.listening
    val selection = MutableStateFlow(Selection())

    private data class Base(val day: LocalDate, val days: Map<Int, Long>, val since: Long?, val pauses: List<PauseEntity>)
    /** Everything is computed off the main thread, and only while the screen is visible. New listening arrives with each checkpoint (20 s). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val ui: StateFlow<ListeningUi?> = combine(
        combine(dayFlow(), repo.days, repo.since, repo.pauses, ::Base), selection, c.prefs.flow.map { it.listening to it.library.separators }.distinctUntilChanged(),
    ) { b, s, p -> Triple(b, s, p) }.mapLatest { (b, s, p) -> compute(b, s, p.first, p.second) }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private suspend fun compute(b: Base, s: Selection, prefs: ListeningPrefs, separators: Set<String>): ListeningUi {
        val zone = ZoneId.systemDefault(); val now = LocalDateTime.now(zone); val today = now.toLocalDate()
        val cal = ListeningText.calendars(prefs, getApplication<Application>().resources.configuration.locales[0])
        val cover = Coverage.of(b.since ?: System.currentTimeMillis(), b.pauses, zone); val first = b.days.keys.minOrNull()?.let { LocalDate.ofEpochDay(it.toLong()) } ?: cover.since
        val period = cal.period(s.kind, s.anchor ?: today, minOf(first, cover.since), s.custom); val goal = prefs.goalMin * 60_000L
        val report = ListeningAnalytics.report(period, repo.dao, b.days, cover, cal, goal, separators, now, zone)
        val yesterday = if (cover.since < today) repo.dao.sumUntil(ListeningAnalytics.day(today) - 1, ListeningAnalytics.day(today) - 1, now.minusDays(1).atZone(zone).toInstant().toEpochMilli()) else null
        return ListeningUi(now, cal, prefs, b.days, cover, period, report, ListeningAnalytics.records(repo.dao, b.days, cover, cal, goal, separators, today), yesterday)
    }

    fun choose(kind: PeriodKind) { selection.value = Selection(kind) }
    fun custom(a: LocalDate, b: LocalDate) { selection.value = Selection(PeriodKind.CUSTOM, custom = minOf(a, b) to maxOf(a, b)) }
    fun openDay(d: LocalDate) { selection.value = Selection(PeriodKind.TODAY, d) }
    fun step(forward: Boolean) { val u = ui.value ?: return; val p = (if (forward) u.cal.next(u.period) else u.cal.previous(u.period)) ?: return; selection.value = if (p.kind == PeriodKind.CUSTOM) Selection(p.kind, custom = p.from to p.to) else Selection(p.kind, if (u.today in p) null else p.from) }
    fun setGoal(minutes: Int) = viewModelScope.launch { c.prefs.setListening(c.prefs.current().listening.copy(goalMin = minutes)) }
    fun resume() = viewModelScope.launch { c.prefs.setListening(c.prefs.current().listening.copy(record = true, private = false)) }
}
