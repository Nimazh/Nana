package app.Nana.benchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates a Baseline Profile for launch and the key playback journeys. Needs a rooted device or an emulator image
 * without Google Play, or Android 13+ with a userdebug build. Copy the generated
 * baseline-prof.txt over app/src/main/baseline-prof.txt (today a hand-written wildcard profile) and rebuild;
 * profileinstaller installs it.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test fun generate() = rule.collect(packageName = PACKAGE, includeInStartupProfile = true) {
        pressHome()
        launch(glass = true)
        ensurePlaying()
        openLibrary()
        flingLibrary(times = 2)
        toggleNowPlaying(times = 2)
        playerDragDismiss(times = 1)
        lyricsPanel(times = 1)
        queuePanel(times = 1)
        collapseExpandDock(times = 2)
        switchTabs(rounds = 1)
    }
}
