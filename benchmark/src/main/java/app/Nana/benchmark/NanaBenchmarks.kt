package app.Nana.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * Device journeys for Nana. Run on a physical phone with the benchmark build:
 *   ./gradlew :benchmark:connectedBenchmarkAndroidTest
 * Results (JSON and Perfetto traces) land in benchmark/build/outputs/connected_android_test_additional_output.
 * Compare runs only on the same device, refresh rate, dataset and build.
 */
@RunWith(Parameterized::class)
class NanaBenchmarks(private val glass: Boolean) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "glass={0}")
        fun modes() = listOf(true, false)
    }

    @get:Rule val rule = MacrobenchmarkRule()

    private val compilation = CompilationMode.Partial()

    @Test fun coldStartup() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(StartupTimingMetric()), iterations = 10,
        startupMode = StartupMode.COLD, compilationMode = compilation,
    ) { launch(glass) }

    @Test fun warmReturnToPlayback() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(StartupTimingMetric(), FrameTimingMetric()), iterations = 10,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying(); pressHome() },
    ) { launch(glass) }

    @Test fun libraryScrollWhilePlaying() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 8,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying(); openLibrary() },
    ) { flingLibrary() }

    @Test fun nowPlayingExpandCollapse() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 8,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { toggleNowPlaying() }

    @Test fun scrubSkipAndQueue() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 8,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = {
            launch(glass); ensurePlaying()
            openNowPlaying()
        },
    ) { scrubSkipQueue() }

    @Test fun dockCollapseExpand() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 8,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying(); openLibrary() },
    ) { collapseExpandDock() }

    @Test fun rapidSkipsWhileArtworkChanges() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 8,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { rapidSkips() }

    @Test fun switchingTabs() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 8,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass) },
    ) { switchTabs() }

    /** Fast flings through 2,000 tracks in the Tracks tab while playing. */
    @Test fun tracksScroll2000() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 6,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass, tracks = 2000); ensurePlaying(); openLibrary() },
    ) { flingLibrary(times = 3) }

    /** 0.12.0: opening and closing the player. */
    @Test fun glassPlayerOpenClose() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 8,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { playerOpenClose() }

    /** 0.12.0: finger and spring frames of closing by hand. */
    @Test fun glassPlayerDragDismiss() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 8,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { playerDragDismiss() }

    /** 0.12.0: the lyrics panel. */
    @Test fun glassPlayerLyrics() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 8,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { lyricsPanel() }

    /** 0.13.0: thirty times open and close. */
    @Test fun elasticOpenClose30() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 3,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { playerOpenClose(30) }

    /** 0.13.0: reversals in the middle of the spring. */
    @Test fun elasticInterrupted() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 5,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { interruptPlayer() }

    /** 0.13.0: a slow finger. */
    @Test fun elasticSlowDrag() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 5,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { slowDrag() }

    /** 0.13.0: hard flicks and their landings. */
    @Test fun elasticFling() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 5,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { flingClose() }

    /** 0.13.0: lyrics open and close. */
    @Test fun lyricsOpenClose() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 5,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { playSongWithLyrics(glass) },
    ) { lyricsPanel(8) }

    /** 0.13.0: five minutes of synced words. */
    @Test fun lyricsFiveMinutes() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 1,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { playSongWithLyrics(glass) },
    ) { followLyrics(300) }

    /** 0.13.0: manual scrolling and both ways back. */
    @Test fun lyricsReading() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 3,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { playSongWithLyrics(glass) },
    ) { readLyrics() }

    /** 0.13.0: tapping lines. */
    @Test fun lyricsTapToSeek() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 5,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { playSongWithLyrics(glass) },
    ) { tapLyrics() }

    /** 0.13.0: songs change under open lyrics. */
    @Test fun lyricsSkipping() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 5,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { playSongWithLyrics(glass) },
    ) { skipWithLyrics() }

    /** 0.13.0: the queue panel. */
    @Test fun queueOpenClose() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 5,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { queuePanel() }

    /** 0.14.0: the dashboard while music plays. */
    @Test fun listeningDashboardScroll() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 5,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { listeningDashboard() }

    /** 0.14.0: badge and signal path. */
    @Test fun audioSignalPath() = rule.measureRepeated(
        packageName = PACKAGE, metrics = listOf(FrameTimingMetric()), iterations = 5,
        startupMode = StartupMode.WARM, compilationMode = compilation,
        setupBlock = { launch(glass); ensurePlaying() },
    ) { signalPath() }
}
