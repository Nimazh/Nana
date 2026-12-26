package app.Nana

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.audio.*
import app.Nana.data.*
import app.Nana.listening.*
import app.Nana.ui.audio.*
import app.Nana.ui.glass.LocalReduceMotion
import app.Nana.ui.listening.*
import app.Nana.ui.screens.*
import app.Nana.ui.theme.NanaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.*

/** Sample data made for these pictures, computed by the real analytics. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class ListeningScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val demo by lazy { DemoLibrary.tracks(ctx) }; private val now = LocalDateTime.parse("2026-12-23T21:10:00"); private val zone = ZoneId.of("Asia/Tehran")

    @Before fun images() { RuntimeEnvironment.setFontScale(1f); coil.Coil.setImageLoader(coil.ImageLoader.Builder(ctx).dispatcher(kotlinx.coroutines.Dispatchers.Unconfined).allowHardware(false).crossfade(false).build()) }

    private fun sample(kind: PeriodKind, fa: Boolean, empty: Boolean = false, goal: Int = 120, todayMin: Int = 96, prefs: ListeningPrefs = ListeningPrefs()): ListeningUi = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ctx, ListeningDatabase::class.java).allowMainThreadQueries().build(); val dao = db.dao(); val r = java.util.Random(11); val today = now.toLocalDate(); var n = 0
        if (!empty) { demo.forEachIndexed { i, t -> dao.putTrack(ListenedTrackEntity(t.id, t.title, t.artist, t.album, t.albumKey, listOf("Ambient", "Folk", "", "Electronic")[i % 4], t.durationMs, if (i < 5) 1L else today.minusDays(3).atStartOfDay(zone).toInstant().toEpochMilli())) }
            suspend fun add(d: LocalDate, hour: Int, min: Int, t: Track, s: String, plays: Int) { val at = d.atTime(hour, 5).atZone(zone).toInstant().toEpochMilli(); val q = when (demo.indexOf(t) % 4) { 0 -> Triple("FLAC", "HI_RES", 96_000); 1 -> Triple("FLAC", "LOSSLESS", 44_100); 2 -> Triple("AAC", "HIGH", 44_100); else -> Triple("MP3", "HIGH", 44_100) }; dao.put(IntervalEntity("i${n++}", s, "p$n", t.id, at, at + min * 60_000L, min * 60_000L, d.toEpochDay().toInt(), hour, zone.id, 1f, plays, q.first, q.second, q.third, listOf("BLUETOOTH", "WIRED", "SPEAKER")[demo.indexOf(t) % 3])) }
            for (back in 1L..200L) { val d = today.minusDays(back); if (r.nextInt(7) == 0 && back > 6) continue; repeat(1 + r.nextInt(3)) { k -> add(d, listOf(8, 17, 21, 22)[r.nextInt(4)], 8 + r.nextInt(55), demo[minOf(r.nextInt(7), r.nextInt(7))], "s$back-$k", 1 + r.nextInt(6)) } }
            var left = todayMin; for ((h, m) in listOf(8 to 26, 13 to 12, 18 to 34, 20 to 500)) { val x = minOf(m, left); if (x > 0) add(today, h, x, demo[h % 5], "t$h", 3); left -= x } }
        val p = prefs.copy(goalMin = goal, calendar = if (fa) CalendarChoice.PERSIAN else CalendarChoice.GREGORIAN, weekStart = if (fa) WeekStart.SATURDAY else WeekStart.MONDAY); val cal = ListeningText.calendars(p, java.util.Locale(if (fa) "fa" else "en")); val sums = dao.tracks(Int.MIN_VALUE, Int.MAX_VALUE); val days = if (empty) emptyMap() else dao.sessions(Int.MIN_VALUE, Int.MAX_VALUE).let { kotlinx.coroutines.flow.flow { emit(0) }; var m: Map<Int, Long> = emptyMap(); dao.page(Long.MIN_VALUE, 5_000).groupBy { it.localDay }.mapValues { e -> e.value.sumOf { it.listenedMs } }.also { m = it }; m }
        val since = today.minusDays(if (empty) 0 else 206); val cover = Coverage(since, emptyList()); val period = cal.period(kind, today, since, today.minusDays(19) to today); val out = ListeningUi(now, cal, p, days, cover, period, ListeningAnalytics.report(period, dao, days, cover, cal, goal * 60_000L, setOf("feat."), now, zone), ListeningAnalytics.records(dao, days, cover, cal, goal * 60_000L, setOf("feat."), today), 100 * 60_000L); assertTrue(empty || sums.isNotEmpty()); db.close(); out }

    private fun shot(name: String, fa: Boolean = false, content: @Composable () -> Unit) { if (fa) RuntimeEnvironment.setQualifiers("+fa-ldrtl"); compose.setContent { NanaTheme { CompositionLocalProvider(LocalReduceMotion provides true) { content() } } }; compose.waitForIdle(); compose.onRoot().captureRoboImage("build/outputs/roborazzi/la_$name.png") }
    @Composable private fun Screen(ui: ListeningUi, at: Int = 0, off: Int = 0) = ListeningScreen(ui, { id -> demo.firstOrNull { it.id == id }?.art }, ListeningActions(), PaddingValues(bottom = 24.dp), list = rememberLazyListState(at, off))
    @Composable private fun Sheet(c: @Composable () -> Unit) = Box(Modifier.fillMaxSize().background(app.Nana.ui.theme.Nana.Sheet).padding(top = 24.dp)) { c() }

    @Test fun todayEn() { val u = sample(PeriodKind.TODAY, false); shot("01_today_en") { Screen(u) } }
    @Test fun todayFa() { val u = sample(PeriodKind.TODAY, true); shot("02_today_fa", true) { Screen(u) } }
    @Test fun overGoal() { val u = sample(PeriodKind.TODAY, false, goal = 60, todayMin = 88); shot("03_over_goal") { Screen(u) } }
    @Test fun weekEn() { val u = sample(PeriodKind.WEEK, false); shot("04_week_en") { Screen(u, 2) } }
    @Test fun weekFa() { val u = sample(PeriodKind.WEEK, true); shot("05_week_fa", true) { Screen(u, 2) } }
    @Test fun monthFa() { val u = sample(PeriodKind.MONTH, true); shot("06_month_fa", true) { Screen(u, 3) } }
    @Test fun monthCalendarFa() { val u = sample(PeriodKind.MONTH, true); shot("07_calendar_fa", true) { Screen(u, 5) } }
    @Test fun yearEn() { val u = sample(PeriodKind.YEAR, false); shot("08_year_en") { Screen(u, 2) } }
    @Test fun songsEn() { val u = sample(PeriodKind.WEEK, false); shot("09_songs_en") { Screen(u, 5) } }
    @Test fun lowerFa() { val u = sample(PeriodKind.MONTH, true); shot("10_quality_fa", true) { Screen(u, 21) } }
    @Test fun recordsEn() { val u = sample(PeriodKind.ALL, false); shot("11_records_en") { Screen(u, 22) } }
    @Test fun emptyFa() { val u = sample(PeriodKind.TODAY, true, empty = true); shot("12_empty_fa", true) { Screen(u) } }
    @Test fun home() { shot("13_home_row") { Column(Modifier.background(Color.Black).padding(vertical = 30.dp)) { HomeListeningRow(HomeListening(48 * 60_000L, 60 * 60_000L, 60 * 60_000L, true)) {}; HomeListeningRow(HomeListening(130 * 60_000L, 60 * 60_000L, 60 * 60_000L, true)) {}; HomeListeningRow(HomeListening(0, 0, null, true)) {} } } }
    @Test fun goal() { shot("14_goal_fa", true) { Sheet { GoalContent(60, rememberListeningText(Calendars(CalendarSystem.PERSIAN, DayOfWeek.SATURDAY))) {} } } }

    @Test fun pictures() { val u = sample(PeriodKind.WEEK, false); val c = runBlocking { ReportPicture.covers(ctx, u.report.topTracks.take(5).map { it.trackId }) { id -> demo.first { it.id == id }.art } }; assertTrue(c.isNotEmpty())
        for ((n, story) in listOf("story_en" to true, "square_en" to false)) { val b = ReportPicture.draw(ctx, u, story, c); assertEquals(1080, b.width); assertEquals(if (story) 1920 else 1080, b.height); java.io.File("build/outputs/roborazzi/la_$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }; val csv = ReportPicture.csv(u, ListeningText(ctx.resources, u.cal)); assertTrue(csv.lines().size > 15) }
    @Test fun picturesFa() { RuntimeEnvironment.setQualifiers("+fa-ldrtl"); val u = sample(PeriodKind.MONTH, true); val c = runBlocking { ReportPicture.covers(ctx, u.report.topTracks.take(5).map { it.trackId }) { id -> demo.first { it.id == id }.art } }; val b = ReportPicture.draw(ctx, u, true, c); java.io.File("build/outputs/roborazzi/la_story_fa.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    private val hi = AudioInfo("FLAC", "", "FLAC", Compression.LOSSLESS, 96_000, 24, 2_846_000, BitrateMode.AVERAGE, 2, 84_000_000, 236_000)
    private fun path(k: RouteKind, name: String, enc: Int, p: Processing = Processing(), bp: BitPerfect = BitPerfect.OFF) = AudioPathState(demo[2].id, DecodedAs("audio/flac", 96_000, 2, 0, "c2.android.flac.decoder", true, if (enc == 4) 4 else androidx.media3.common.C.ENCODING_PCM_24BIT, 96_000, enc != 4), TrackOut(enc, 96_000, 2), p, AudioRoute(k, name, true, 3), 48_000, AudioMode.AUTOMATIC, bp)
    @Test fun pathUsb() = shot("20_path_usb_en") { Sheet { AudioPathContent(demo[2], hi, path(RouteKind.USB, "USB DAC", 4, bp = BitPerfect.FALLBACK), {}) } }
    @Test fun pathBluetoothFa() = shot("21_path_bt_fa", true) { Sheet { AudioPathContent(demo[2], hi, path(RouteKind.BLUETOOTH, "WH-1000", 2, Processing(equalizer = true, gain = 0.7f, speed = 1.25f)), {}) } }
    @Test fun infoOnly() = shot("22_info_en") { Sheet { AudioPathContent(demo[1], AudioInfo("MP3", "", "MPEG", Compression.LOSSY, 44_100, 0, 189_000, BitrateMode.VARIABLE, 2, 5_600_000, 236_000), null) } }
    @Test fun filter() = shot("23_filter_en") { Sheet { AudioFilterContent(AudioFilter(setOf(AudioFilter.Kind.LOSSLESS), setOf("FLAC")), listOf(hi, AudioInfo("MP3", compression = Compression.LOSSY, sampleRate = 44_100, bitrate = 320_000), AudioInfo("AAC", compression = Compression.LOSSY, sampleRate = 48_000, bitrate = 256_000), AudioInfo("ALAC", compression = Compression.LOSSLESS, sampleRate = 44_100, bitDepth = 16)), 128, {}, {}) } }

    @Composable private fun Player(t: Track, i: AudioInfo?) = NowPlayingScreen(t, app.Nana.playback.PlayerUiState(connected = true, currentId = t.id, isPlaying = true, durationMs = t.durationMs), MutableStateFlow(25_000L), true, null, app.Nana.ui.rememberBackdrop(app.Nana.ui.theme.NowPlayingGradient.fromAccent(Color(t.accent ?: 0xFF884444), Color.Black), Color.Black, true), NowPlayingActions(), sourceLabel = "All songs", badge = { QualityBadge(i, {}) })
    @Test fun badgeHiRes() = shot("30_np_badge") { Player(demo[2], hi) }
    @Test fun badgeFa() = shot("31_np_badge_fa", true) { Player(demo[4], AudioInfo("AAC", "LC", "MP4", Compression.LOSSY, 44_100, 0, 256_000, BitrateMode.AVERAGE, 2)) }
    @Test fun badgeNever() = shot("32_np_no_badge") { Player(demo[2], null) }
    private fun state(l: ListeningPrefs = ListeningPrefs(), a: AudioPrefs = AudioPrefs()) = SettingsState(Prefs(listening = l, audio = a), LibraryState(true, demoTracks = demo), MusicAccess.GRANTED, "0.14.0")
    @Test fun settingsAudio() = shot("40_settings_audio_fa", true) { SettingsDetail(SettingsPage.AUDIO, state(), SettingsActions(), PaddingValues()) }
    @Test fun settingsListening() = shot("41_settings_listening_en") { SettingsDetail(SettingsPage.LISTENING, state(), SettingsActions(), PaddingValues()) }
    @Test fun settingsMain() = shot("42_settings_main") { SettingsScreen(state(), SettingsActions(), PaddingValues()) }
}
