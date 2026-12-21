package app.Nana

import androidx.compose.ui.test.*

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.*
import app.Nana.playback.PlayerUiState
import app.Nana.playback.QueueEntry
import app.Nana.ui.components.*
import app.Nana.ui.screens.*
import app.Nana.ui.theme.Nana
import app.Nana.ui.theme.NanaTheme
import app.Nana.ui.theme.*
import com.github.takahirom.roborazzi.captureRoboImage
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the real screen composables with the demo catalogue. Live backdrop blur is not available in
 * Robolectric, so glass surfaces show their tinted-charcoal fallback here.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val demo by lazy { DemoLibrary.tracks(ctx) }
    private fun d(id: String) = demo.first { it.id == "demo:$id" }

    private fun demoLibrary(showDemo: Boolean = true) = LibraryState(
        loaded = true, demoTracks = if (showDemo) demo else emptyList(), likedIds = listOf("demo:low-tide-letters"),
        playlists = listOf(Playlist(1, "Late Night Drive", listOf(d("shab"), d("glasshouse"), d("paper-moons")), 0)),
    )

    /** Same catalogue presented as music found on the device, to show the populated library state. */
    private fun userLibrary(): LibraryState {
        val user = demo.map { it.copy(id = it.id.replace("demo:", "ms:"), source = TrackSource.DEVICE) }
        return LibraryState(true, user, emptyList(), likedIds = listOf("ms:low-tide-letters"),
            playlists = listOf(Playlist(1, "Late Night Drive", listOf(user[4], user[6], user[0]), 0)))
    }

    private fun playing(t: Track, tracks: List<Track>, playing: Boolean = true) = PlayerUiState(
        connected = true, currentId = t.id, currentIndex = tracks.indexOf(t), isPlaying = playing, playWhenReady = playing,
        durationMs = t.durationMs, repeatMode = Player.REPEAT_MODE_ALL,
        queue = tracks.mapIndexed { i, x -> QueueEntry(i, x.id, x.title, x.artist) },
    )

    @org.junit.Before fun syncImages() {
        RuntimeEnvironment.setFontScale(1f)
        // Decode covers inline so screenshots don't capture half-loaded images.
        coil.Coil.setImageLoader(coil.ImageLoader.Builder(ctx).dispatcher(kotlinx.coroutines.Dispatchers.Unconfined)
            .allowHardware(false).crossfade(false).build())
    }

    private var glassOn = false

    private fun shot(name: String, rtl: Boolean = false, palette: NanaPalette = NanaPalette.Default, content: @Composable () -> Unit) {
        compose.setContent {
            val haze = androidx.compose.runtime.remember { dev.chrisbanes.haze.HazeState() }
            androidx.compose.runtime.CompositionLocalProvider(
                LocalGlass provides GlassConfig(if (glassOn) haze else null, glassOn),
                androidx.compose.ui.platform.LocalLayoutDirection provides if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr,
            ) {
                NanaTheme(palette) { content() }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Composable
    private fun Home(lib: LibraryState, access: MusicAccess = MusicAccess.NOT_ASKED, mini: Track? = null, player: PlayerUiState = PlayerUiState(), collapsed: Boolean = false,
                     profile: app.Nana.profile.ProfileUi = app.Nana.profile.ProfileUi(name = "Nima")) =
        AppChrome(Tab.HOME, {}, mini, player.isPlaying, {}, {}, contentModifier = hazeMod(), dockState = dock(collapsed)) { pad ->
            HomeScreen(lib, player, profile.name, access, 0, {}, HomeActions(), pad, hour = 20, profile = profile)
        }

    @Composable
    private fun dock(collapsed: Boolean) = androidx.compose.runtime.remember { DockState().also { if (collapsed) it.collapse() } }

    @Composable
    private fun NowPlaying(t: Track, lyrics: Lyrics?, pos: Long, liked: Boolean = false, source: String = "All songs", background: androidx.compose.ui.graphics.Color? = null,
                           gradient: GradientColors? = null) =
        NowPlayingScreen(t, playing(t, demo), MutableStateFlow(pos), liked, lyrics,
            app.Nana.ui.rememberBackdrop(gradient ?: gradientFor(t, LocalPalette.current), background ?: LocalPalette.current.bg, reduceMotion = true),
            NowPlayingActions(), sourceLabel = source)

    @Composable
    private fun hazeMod(): Modifier {
        val st = LocalGlass.current.state
        return if (st != null) Modifier.haze(st, GlassStyle) else Modifier
    }

    private fun lyricsOf(t: Track) = t.lyricsAsset?.let { a -> ctx.assets.open(a).bufferedReader().use { LrcParser.parse(it.readText()) } }

    @Composable
    private fun MyMusic(lib: LibraryState, player: PlayerUiState, access: MusicAccess = MusicAccess.GRANTED, chip: Int = 0, notice: Notice? = null, collapsed: Boolean = false) {
        val current = player.currentId?.let { lib.byId[it] }
        AppChrome(Tab.LIBRARY, {}, current, player.isPlaying, {}, {}, notice = notice, contentModifier = hazeMod(), dockState = dock(collapsed)) { pad ->
            MyMusicScreen(lib, player, access, chip, {}, SortOrder.TITLE, showBack = true, actions = LibraryActions(), contentPadding = pad)
        }
    }

    @Test fun s01_home() { glassOn = true; shot("01_home") { Home(demoLibrary()) } }

    @Test fun s02_nowPlaying() {
        val t = d("low-tide-letters")
        shot("02_now_playing") { NowPlaying(t, lyricsOf(t), 25_000, liked = true, source = "Liked songs") }
    }

    @Test fun s03_myMusic() {
        val lib = userLibrary()
        glassOn = true
        shot("03_my_music") { MyMusic(lib, playing(lib.userTracks[1], lib.userTracks)) }
    }

    @Test fun s18_myMusicGlassOff() {
        val lib = userLibrary()
        glassOn = false
        shot("18_my_music_glass_off") { MyMusic(lib, playing(lib.userTracks[1], lib.userTracks)) }
    }

    @Test fun s19_nowPlayingBrightCover() = shot("19_now_playing_bright_cover") { NowPlaying(d("paper-moons"), null, 20_000) }

    @Test fun s20_nowPlayingDarkCover() = shot("20_now_playing_dark_cover") { NowPlaying(d("slow-signal"), null, 40_000, liked = true) }

    private fun mixedLibrary(): LibraryState {
        val titles = listOf(
            "Midnight Drive · رانندگی نیمه‌شب (Live at Vahdat Hall, 2026 Remaster)",
            "باران در Shibuya",
            "A Very Long English Title That Keeps Going Well Past The Edge Of The Row",
            "شب‌های بی‌پایان",
        )
        val user = demo.mapIndexed { i, t -> t.copy(id = "ms:mix$i", source = TrackSource.DEVICE,
            title = titles.getOrElse(i) { t.title }, artist = if (i % 2 == 0) "Nava Rahimi & Kavi" else "نوا رحیمی") }
        return LibraryState(true, user, emptyList())
    }

    @Test fun s21_mixedTitlesMyMusic() {
        val lib = mixedLibrary(); glassOn = true
        shot("21_mixed_titles_my_music") { MyMusic(lib, playing(lib.userTracks[0], lib.userTracks)) }
    }

    @Test fun s22_mixedTitleNowPlaying() {
        val t = mixedLibrary().userTracks[0]
        shot("22_mixed_title_now_playing") { NowPlaying(t, null, 30_000) }
    }

    @Test fun s03b_myMusicDemoFirstRun() = shot("03b_my_music_demo") { MyMusic(demoLibrary(), PlayerUiState(), MusicAccess.NOT_ASKED) }

    @Test fun s04_onboarding() = shot("04_onboarding") { OnboardingScreen({}, {}, {}) }

    @Test fun s05_permissionDenied() =
        shot("05_permission_denied") { MyMusic(demoLibrary(showDemo = false), PlayerUiState(), MusicAccess.DENIED_PERMANENTLY) }

    @Test fun s06_emptyLibrary() = shot("06_empty_library") { MyMusic(demoLibrary(showDemo = false), PlayerUiState(), MusicAccess.GRANTED) }

    @Test fun s07_noResults() = shot("07_search_no_results") {
        AppChrome(Tab.SEARCH, {}, null, false, {}, {}) { pad -> SearchScreen(demoLibrary(), PlayerUiState(), "Velvet Underground", {}, false, LibraryActions(), pad) }
    }

    @Test fun s08_missingArtwork() = shot("08_now_playing_missing_art") { NowPlaying(d("long-way-home"), null, 12_000) }

    @Test fun s09_persianPlainLyrics() {
        val t = d("shab")
        shot("09_now_playing_persian_plain_lyrics") { NowPlaying(t, lyricsOf(t), 9_000) }
    }

    @Test fun s10_homeLargeText() {
        RuntimeEnvironment.setFontScale(1.6f)
        shot("10_home_large_text") { Home(demoLibrary()) }
    }

    @Test fun s11_nowPlayingLargeText() {
        RuntimeEnvironment.setFontScale(1.6f)
        val t = d("low-tide-letters")
        shot("11_now_playing_large_text") { NowPlaying(t, lyricsOf(t), 25_000) }
    }

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun s12_myMusicNarrow() {
        val lib = userLibrary()
        shot("12_my_music_narrow_320dp") { MyMusic(lib, playing(lib.userTracks[4], lib.userTracks)) }
    }

    @Config(qualifiers = "w600dp-h960dp-xhdpi")
    @Test fun s13_homeWide() {
        val lib = userLibrary()
        shot("13_home_wide_600dp") { Home(lib, MusicAccess.GRANTED, lib.userTracks[1], playing(lib.userTracks[1], lib.userTracks)) }
    }

    @Test fun s14_queue() {
        val p = playing(d("low-tide-letters"), demo).copy(shuffle = false)
        shot("14_queue") {
            Box(Modifier.fillMaxSize().background(Nana.Bg)) {
                Column(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.82f)
                    .background(Nana.Sheet, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).padding(top = 22.dp)) {
                    QueueContent(p, { id -> demo.firstOrNull { it.id == id } }, QueueActions())
                }
            }
        }
    }

    @Test fun s15_playbackError() {
        val lib = userLibrary()
        shot("15_playback_error") {
            MyMusic(lib, playing(lib.userTracks[2], lib.userTracks), notice = Notice("Couldn't play “Broken file”. Skipped to the next track."))
        }
    }

    @Test fun s16_settings() = shot("16_settings") {
        AppChrome(Tab.SETTINGS, {}, null, false, {}, {}) { pad ->
            SettingsScreen(settingsState(Prefs(onboardingDone = true, userName = "Nima")), SettingsActions(), pad)
        }
    }

    @Test fun s17_albumDetail() {
        val lib = userLibrary()
        val album = albumsOf(lib.userTracks).first { it.title == "Orchard EP" }
        val p = playing(album.tracks[0], lib.userTracks, playing = false)
        shot("17_album_detail") {
            AppChrome(Tab.LIBRARY, {}, album.tracks[0], false, {}, {}) { pad ->
                DetailScreen(DetailKind.ALBUM, album.title, album.artist + " · 2 songs", album.art, album.tracks, p, DetailActions(), pad)
            }
        }
    }

    // ---- 0.4.0: Liquid Glass tab bar and vinyl Now Playing ----

    @Test fun s01c_homeCollapsed() { glassOn = true; shot("01c_home_collapsed") { Home(demoLibrary(), collapsed = true) } }

    @Test fun s01d_homePlayingExpanded() {
        val lib = userLibrary(); glassOn = true
        shot("01d_home_playing") { Home(lib, MusicAccess.GRANTED, lib.userTracks[1], playing(lib.userTracks[1], lib.userTracks)) }
    }

    @Test fun s03c_myMusicCollapsed() {
        val lib = userLibrary(); glassOn = true
        shot("03c_my_music_collapsed") { MyMusic(lib, playing(lib.userTracks[1], lib.userTracks), collapsed = true) }
    }

    @Test fun s07b_searchFocused() {
        glassOn = true
        shot("07b_search_focused") {
            AppChrome(Tab.SEARCH, {}, null, false, {}, {}, contentModifier = hazeMod()) { pad -> SearchScreen(demoLibrary(), PlayerUiState(), "", {}, true, LibraryActions(), pad) }
        }
    }

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun s23_nowPlayingNarrow() = shot("23_now_playing_narrow_320dp") { NowPlaying(d("low-tide-letters"), null, 25_000, source = "Tidelines") }

    @Config(qualifiers = "w600dp-h960dp-xhdpi")
    @Test fun s24_nowPlayingWide() = shot("24_now_playing_wide_600dp") { NowPlaying(d("neon-orchard"), null, 61_000, source = "Orchard EP") }

    @Test fun s25_myMusicRtl() {
        val lib = mixedLibrary(); glassOn = true
        shot("25_my_music_rtl", rtl = true) { MyMusic(lib, playing(lib.userTracks[3], lib.userTracks)) }
    }

    @Test fun s26_myMusicCollapsedRtl() {
        val lib = mixedLibrary(); glassOn = true
        shot("26_my_music_collapsed_rtl", rtl = true) { MyMusic(lib, playing(lib.userTracks[3], lib.userTracks), collapsed = true) }
    }

    @Test fun s27_homeCollapsedGlassOff() {
        val lib = userLibrary(); glassOn = false
        shot("27_home_collapsed_glass_off") { Home(lib, MusicAccess.GRANTED, lib.userTracks[1], playing(lib.userTracks[1], lib.userTracks), collapsed = true) }
    }

    // ---- 0.5.0: themes ----
    private val grayBlue = NanaPalette.from(ThemeChoice(AccentPreset.BLUE, background = BackgroundStyle.DARK_GRAY))
    private val blackAmber = NanaPalette.from(ThemeChoice(AccentPreset.AMBER))
    private val grayCustom = NanaPalette.from(ThemeChoice(AccentPreset.CUSTOM, 150f, BackgroundStyle.DARK_GRAY))

    @Test fun t01_homeGrayBlue() { glassOn = true; shot("01g_home_gray_blue", palette = grayBlue) { Home(demoLibrary()) } }
    @Test fun t02_homeBlackAmber() {
        val lib = userLibrary(); glassOn = true
        shot("01a_home_black_amber", palette = blackAmber) { Home(lib, MusicAccess.GRANTED, lib.userTracks[1], playing(lib.userTracks[1], lib.userTracks)) }
    }
    @Test fun t03_myMusicGrayBlue() {
        val lib = userLibrary(); glassOn = true
        shot("03g_my_music_gray_blue", palette = grayBlue) { MyMusic(lib, playing(lib.userTracks[1], lib.userTracks)) }
    }

    @Composable
    private fun Appearance(prefs: Prefs) = AppChrome(Tab.SETTINGS, {}, null, false, {}, {}) { pad ->
        val state = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = 3)
        SettingsDetail(SettingsPage.APPEARANCE, settingsState(prefs), SettingsActions(), pad, listState = state)
    }

    @Config(qualifiers = "w390dp-h1000dp-xxhdpi")
    @Test fun t04_appearanceBlackRed() = shot("16a_appearance_black_red") { Appearance(Prefs(onboardingDone = true, userName = "Nima")) }

    @Config(qualifiers = "w390dp-h1000dp-xxhdpi")
    @Test fun t05_appearanceGrayBlue() = shot("16g_appearance_gray_blue", palette = grayBlue) {
        Appearance(Prefs(onboardingDone = true, userName = "Nima", theme = grayBlue.choice, glassBlur = false))
    }

    @Config(qualifiers = "w390dp-h1000dp-xxhdpi")
    @Test fun t06_appearanceCustom() = shot("16c_appearance_gray_custom", palette = grayCustom) {
        Appearance(Prefs(onboardingDone = true, userName = "Nima", theme = grayCustom.choice, playerBackground = PlayerBackground.PLAIN_THEME))
    }

    @Test fun t07_nowPlayingGradientColorful() {
        val t = d("neon-orchard")
        shot("28_now_playing_gradient_colorful") { NowPlaying(t, null, 48_000, liked = true, source = "Orchard EP") }
    }

    @Test fun t08_nowPlayingGrayBlue() = shot("29_now_playing_gray_blue", palette = grayBlue) { NowPlaying(d("paper-moons"), null, 20_000, liked = true) }

    // ---- 0.6.0: Tracks, Settings, artwork gradient ----

    /** Same pipeline as the app (≈96 px decode → Palette → legibility clamp), computed inline so screenshots are deterministic. */
    private fun gradientFor(t: Track, p: NanaPalette): GradientColors {
        val art = t.art as? Art.Res ?: return NowPlayingGradient.fromAccent(p.accent, p.bg)
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 }
        val bmp = android.graphics.BitmapFactory.decodeResource(ctx.resources, art.id, opts)
        val pal = androidx.palette.graphics.Palette.from(bmp).maximumColorCount(16).generate()
        val dom = pal.vibrantSwatch ?: pal.darkVibrantSwatch ?: pal.dominantSwatch ?: return NowPlayingGradient.fromAccent(p.accent, p.bg)
        val comp = pal.darkMutedSwatch ?: pal.mutedSwatch ?: pal.darkVibrantSwatch
        return NowPlayingGradient.fromCover(androidx.compose.ui.graphics.Color(dom.rgb), comp?.let { androidx.compose.ui.graphics.Color(it.rgb) }, p.bg)
    }

    private fun bigUserLibrary(n: Int = 240): LibraryState {
        val names = listOf("Amber", "Bloom", "Cinder", "Drift", "Echo", "Fable", "Gale", "Harbor", "Ivory", "Juniper", "Kite", "Lumen", "Meadow",
            "Nocturne", "Orbit", "Prism", "Quiet", "River", "Saffron", "Tide", "Umber", "Vale", "Willow", "Yarrow", "Zephyr", "آرام", "باران", "پرواز", "دریا", "شب", "ماه")
        val user = (0 until n).map { i ->
            val d = demo[i % demo.size]
            d.copy(id = "ms:big$i", title = names[i % names.size] + " " + (i / names.size + 1), source = TrackSource.DEVICE,
                dateAdded = 1_760_000_000_000L + i * 3_600_000L, durationMs = 120_000L + (i * 7919L % 240_000L), year = 1990 + i % 35,
                trackNumber = i % 12 + 1, folder = if (i % 5 == 0) "Music/WhatsApp Audio/" else "Music/Albums/", volume = "external_primary")
        }
        return LibraryState(true, user, emptyList(), folders = mapOf("Music/Albums/" to n * 4 / 5, "Music/WhatsApp Audio/" to n / 5, "Recordings/" to 12),
            volumes = mapOf("external_primary" to n, "1a2b-3c4d" to 0))
    }

    private fun settingsState(prefs: Prefs, lib: LibraryState = bigUserLibrary()) = SettingsState(
        prefs, lib, MusicAccess.GRANTED, "0.6.0",
        effects = app.Nana.playback.EffectsCaps(true, listOf(60, 230, 910, 3600, 14000), -1500, 1500, bassSupported = true),
        systemEqAvailable = true, volumes = listOf("external_primary" to "Internal storage", "1a2b-3c4d" to "SanDisk SD card"), logBytes = 18_432,
    )

    @Composable
    private fun Tracks(lib: LibraryState, sort: TrackSort, asc: Boolean, selection: Set<String> = emptySet(), scroller: Float? = null) {
        val t = lib.userTracks[3]
        AppChrome(Tab.TRACKS, {}, t, true, {}, {}, contentModifier = hazeMod()) { pad ->
            TracksScreen(lib, playing(t, lib.userTracks), MusicAccess.GRANTED, sort, asc, TracksActions(), pad,
                initialSelection = selection, previewScrollerAt = scroller)
        }
    }

    private fun waitRows() = compose.waitUntil(10_000) {
        compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)).fetchSemanticsNodes().size > 3
    }

    private fun shotAsync(name: String, rtl: Boolean = false, palette: NanaPalette = NanaPalette.Default, content: @Composable () -> Unit) {
        compose.setContent {
            val haze = androidx.compose.runtime.remember { dev.chrisbanes.haze.HazeState() }
            androidx.compose.runtime.CompositionLocalProvider(
                LocalGlass provides GlassConfig(if (glassOn) haze else null, glassOn),
                androidx.compose.ui.platform.LocalLayoutDirection provides if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr,
            ) { NanaTheme(palette) { content() } }
        }
        compose.waitForIdle(); waitRows(); compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun u01_tracksTitle() { glassOn = true; shotAsync("30_tracks_title") { Tracks(bigUserLibrary(), TrackSort.TITLE, true) } }
    @Test fun u02_tracksArtist() { glassOn = true; shotAsync("31_tracks_artist") { Tracks(bigUserLibrary(), TrackSort.ARTIST, true) } }
    @Test fun u03_tracksDateAdded() { glassOn = true; shotAsync("32_tracks_date_added") { Tracks(bigUserLibrary(), TrackSort.DATE_ADDED, false) } }
    @Test fun u04_tracksDuration() { glassOn = true; shotAsync("33_tracks_duration") { Tracks(bigUserLibrary(), TrackSort.DURATION, false) } }
    @Test fun u05_tracksSelect() {
        val lib = bigUserLibrary(); glassOn = true
        shotAsync("34_tracks_multiselect") { Tracks(lib, TrackSort.TITLE, true, selection = setOf("ms:big0", "ms:big31", "ms:big62")) }
    }
    @Test fun u06_tracksScroller() { glassOn = true; shotAsync("35_tracks_fast_scroller") { Tracks(bigUserLibrary(), TrackSort.TITLE, true, scroller = 0.42f) } }
    @Test fun u07_tracksRtl() { glassOn = true; shotAsync("36_tracks_rtl", rtl = true) { Tracks(bigUserLibrary(), TrackSort.TITLE, false, scroller = 0.9f) } }
    @Test fun u08_tracksGlassOff() { glassOn = false; shotAsync("37_tracks_glass_off") { Tracks(bigUserLibrary(), TrackSort.TITLE, true) } }
    @Config(qualifiers = "w320dp-h700dp-xxhdpi")
    @Test fun u09_tracksNarrow() { glassOn = true; shotAsync("38_tracks_320dp") { Tracks(bigUserLibrary(), TrackSort.TITLE, true) } }

    @Config(qualifiers = "w390dp-h1000dp-xxhdpi")
    @Test fun v00_settingsMain() = shot("40_settings_main") {
        AppChrome(Tab.SETTINGS, {}, null, false, {}, {}) { pad -> SettingsScreen(settingsState(Prefs(onboardingDone = true, userName = "Nima")), SettingsActions(), pad) }
    }
    private fun page(p: SettingsPage, name: String, prefs: Prefs = Prefs(onboardingDone = true), rtl: Boolean = false) = shot(name, rtl = rtl) {
        AppChrome(Tab.SETTINGS, {}, null, false, {}, {}) { pad -> SettingsDetail(p, settingsState(prefs), SettingsActions(), pad) }
    }
    @Config(qualifiers = "w390dp-h1600dp-xxhdpi")
    @Test fun v01_playback() = page(SettingsPage.PLAYBACK, "41_settings_playback",
        Prefs(playback = PlaybackPrefs(fadeSkip = true, speed = 1.25f, normalization = Normalization.ALBUM)))
    @Config(qualifiers = "w390dp-h1600dp-xxhdpi")
    @Test fun v02_sound() = page(SettingsPage.SOUND, "42_settings_sound", Prefs(eq = EqPrefs(enabled = true, preset = "rock", bassBoost = 300)))
    @Config(qualifiers = "w390dp-h1600dp-xxhdpi")
    @Test fun v03_library() = page(SettingsPage.LIBRARY, "43_settings_library",
        Prefs(library = LibraryPrefs(excludedFolders = setOf("Music/WhatsApp Audio/"), separators = setOf(";", "&", "feat."))))
    @Config(qualifiers = "w390dp-h1200dp-xxhdpi")
    @Test fun v04_lyrics() = page(SettingsPage.LYRICS, "44_settings_lyrics", Prefs(lyrics = LyricsPrefs(offsetMs = 300, size = LyricsSize.LARGE)))
    @Config(qualifiers = "w390dp-h1400dp-xxhdpi")
    @Test fun v05_appearance() = page(SettingsPage.APPEARANCE, "45_settings_appearance")
    @Config(qualifiers = "w390dp-h1000dp-xxhdpi")
    @Test fun v06_notification() = page(SettingsPage.NOTIFICATION, "46_settings_notification")
    @Config(qualifiers = "w390dp-h1000dp-xxhdpi")
    @Test fun v07_backup() = page(SettingsPage.BACKUP, "47_settings_backup")
    @Config(qualifiers = "w390dp-h1000dp-xxhdpi")
    @Test fun v08_diagnostics() = page(SettingsPage.DIAGNOSTICS, "48_settings_diagnostics")
    @Config(qualifiers = "w390dp-h1000dp-xxhdpi")
    @Test fun v09_about() = page(SettingsPage.ABOUT, "49_settings_about")
    @Config(qualifiers = "w390dp-h1000dp-xxhdpi")
    @Test fun v10_licenses() = page(SettingsPage.LICENSES, "50_settings_licenses")
    @Config(qualifiers = "w390dp-h1600dp-xxhdpi")
    @Test fun v11_playbackRtl() = page(SettingsPage.PLAYBACK, "51_settings_playback_rtl", rtl = true)
    @Config(qualifiers = "w390dp-h1000dp-xxhdpi")
    @Test fun v12_soundUnsupported() = shot("52_settings_sound_unsupported") {
        AppChrome(Tab.SETTINGS, {}, null, false, {}, {}) { pad ->
            SettingsDetail(SettingsPage.SOUND, settingsState(Prefs()).copy(effects = app.Nana.playback.EffectsCaps(false, reason = "unsupported"), systemEqAvailable = false), SettingsActions(), pad)
        }
    }

    @Test fun w01_npBright() = shot("53_np_bright_cover") { NowPlaying(d("glasshouse"), null, 30_000, source = "Quiet Systems") }
    @Test fun w02_npDark() = shot("54_np_dark_cover") { NowPlaying(d("slow-signal"), null, 30_000, source = "Quiet Systems") }
    @Test fun w03_npColorful() = shot("55_np_colorful_cover") { NowPlaying(d("paper-moons"), null, 30_000, liked = true) }
    @Test fun w04_npNoArt() = shot("56_np_no_artwork") { NowPlaying(d("long-way-home"), null, 30_000) }
    @Test fun w05_npPlainBlack() = shot("57_np_plain_black") { NowPlaying(d("neon-orchard"), null, 30_000, gradient = NowPlayingGradient.flat(androidx.compose.ui.graphics.Color.Black), background = androidx.compose.ui.graphics.Color.Black) }
    @Test fun w06_npPersian() = shot("58_np_persian_title") { NowPlaying(d("shab"), null, 30_000, source = "شب") }
    @Config(qualifiers = "w320dp-h640dp-xxhdpi")
    @Test fun w07_np320() = shot("59_np_320dp") { NowPlaying(d("neon-orchard"), null, 30_000) }
    @Test fun w08_npGray() = shot("60_np_gradient_dark_gray", palette = NanaPalette.from(ThemeChoice(background = BackgroundStyle.DARK_GRAY))) { NowPlaying(d("tidelines".let { "low-tide-letters" }), null, 30_000) }

    // ---- 0.9.0: profile, avatars, cropper, swipes ----
    private val signedIn = app.Nana.auth.AuthState.SignedIn("uid1", "Nima Zohdi", "listener@example.com", null)
    private fun prof(name: String = "Nima", avatar: app.Nana.profile.AvatarChoice? = app.Nana.profile.AvatarChoice.Preset("nana_pfp_05"),
                     auth: app.Nana.auth.AuthState = app.Nana.auth.AuthState.Unavailable(app.Nana.auth.AuthState.Reason.NOT_CONFIGURED)) =
        app.Nana.profile.ProfileUi(name = name, avatar = avatar, auth = auth)
    @Composable private fun Profile(ui: app.Nana.profile.ProfileUi, picker: Boolean = false, sel: app.Nana.profile.AvatarChoice? = null, crop: android.graphics.Bitmap? = null) =
        app.Nana.ui.screens.ProfileScreen(ui, crop, null, app.Nana.ui.screens.ProfileActions(), androidx.compose.foundation.layout.PaddingValues(), initialPickerOpen = picker, initialSelection = sel)

    @Test fun p01_profileGuestUnconfigured() = shot("p01_profile_guest_unconfigured") { Profile(prof()) }
    @Test fun p02_profileGuestSignIn() = shot("p02_profile_guest_sign_in") { Profile(prof(avatar = null, auth = app.Nana.auth.AuthState.SignedOut)) }
    @Test fun p03_profileSignedIn() = shot("p03_profile_signed_in") { Profile(prof("Nima Zohdi", app.Nana.profile.AvatarChoice.Preset("nana_pfp_08"), signedIn)) }
    @Test fun p04_picker() = shot("p04_avatar_picker_4_columns") { Profile(prof(), picker = true, sel = app.Nana.profile.AvatarChoice.Preset("nana_pfp_05")) }
    @Config(qualifiers = "w320dp-h640dp-xxhdpi")
    @Test fun p05_pickerNarrow() = shot("p05_avatar_picker_3_columns_320dp") { Profile(prof(), picker = true, sel = app.Nana.profile.AvatarChoice.Preset("nana_pfp_11")) }
    @Test fun p06_cropper() {
        val b = android.graphics.Bitmap.createBitmap(1600, 1200, android.graphics.Bitmap.Config.ARGB_8888).apply {
            val c = android.graphics.Canvas(this); val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            p.shader = android.graphics.LinearGradient(0f, 0f, 1600f, 1200f, 0xFF2E4A62.toInt(), 0xFFE8A86B.toInt(), android.graphics.Shader.TileMode.CLAMP); c.drawRect(0f, 0f, 1600f, 1200f, p)
            p.shader = null; p.color = 0xFFF4E3C9.toInt(); c.drawCircle(820f, 560f, 260f, p); p.color = 0xFF1B2733.toInt(); c.drawRect(0f, 980f, 1600f, 1200f, p)
        }
        shot("p06_photo_cropper") { Profile(prof(), crop = b) }
    }
    @Test fun p07_persianRtl() = shot("p07_profile_persian_rtl", rtl = true) { Profile(prof("نیما زهدی", app.Nana.profile.AvatarChoice.Preset("nana_pfp_12"), signedIn.copy(name = "نیما زهدی"))) }
    @Test fun p08_largeText() { RuntimeEnvironment.setFontScale(1.5f); shot("p08_profile_large_text") { Profile(prof(avatar = app.Nana.profile.AvatarChoice.Preset("nana_pfp_01"))) } }
    @Test fun p09_homeAvatar() { glassOn = true; shot("p09_home_with_avatar") { Home(demoLibrary(), profile = prof(avatar = app.Nana.profile.AvatarChoice.Preset("nana_pfp_06"))) } }
    @Test fun p10_monogram() = shot("p10_profile_monogram") { Profile(prof(avatar = app.Nana.profile.AvatarChoice.None)) }

    /** Now Playing mid-swipe: the finger is down, the cover follows it and the next cover slides in. */
    @Test fun p11_nowPlayingMidSwipe() {
        val t = d("low-tide-letters"); val next = d("paper-moons"); val prev = d("neon-orchard")
        compose.setContent { NanaTheme { NowPlayingScreen(t, playing(t, demo), MutableStateFlow(25_000L), false, lyricsOf(t),
            app.Nana.ui.rememberBackdrop(gradientFor(t, LocalPalette.current), LocalPalette.current.bg, reduceMotion = true), NowPlayingActions(),
            previousTrack = prev, nextTrack = next) } }
        compose.waitForIdle()
        val cover = compose.onNodeWithContentDescription("Cover of Tidelines", substring = true)
        cover.performTouchInput { down(center); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(-width * 0.035f, 0f)) } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/p11_now_playing_mid_swipe.png")
        cover.performTouchInput { up() }
    }

    @Test fun s93_widgetDiagnostics() {
        val now = System.currentTimeMillis()
        val diag = app.Nana.widget.WidgetDiagnostics.Snapshot(1, 1, now - 42_000, "dark #12 DARK/full 170dp 642 KB", now - 65_000, "next on #12 → done",
            0L, null, now - 65_000, "connected in 38 ms")
        shot("93_settings_widget_diagnostics") {
            AppChrome(Tab.SETTINGS, {}, null, false, {}, {}) { pad ->
                val list = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = 3)
                SettingsDetail(SettingsPage.WIDGETS, settingsState(Prefs()).copy(widgetDiag = diag, playerConnected = true), SettingsActions(), pad, listState = list)
            }
        }
    }
}
