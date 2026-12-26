package app.Nana.benchmark

import android.content.Intent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until

const val PACKAGE = "app.Nana"
private const val WAIT = 5_000L

/** Starts Nana on the demo library with the requested glass mode. */
fun MacrobenchmarkScope.launch(glass: Boolean, tracks: Int = 320) {
    startActivityAndWait { i: Intent ->
        i.putExtra("nana.glass", if (glass) "on" else "off")
        i.putExtra("nana.skipOnboarding", true)
        i.putExtra("nana.syntheticTracks", tracks)
    }
    device.wait(Until.hasObject(By.desc("Home")), WAIT)
}

/** Makes sure a track is loaded so the mini-player is in the dock. */
fun MacrobenchmarkScope.ensurePlaying() {
    if (device.hasObject(By.clickable(true).hasChild(By.desc("Pause")))) return
    device.findObject(By.desc("My Music"))?.click()
    device.wait(Until.hasObject(By.descStartsWith("Play")), WAIT)
    device.findObject(By.descStartsWith("Play"))?.click()
    device.waitForIdle()
}

/** Every song lives in the Tracks tab since 0.6.0. */
fun MacrobenchmarkScope.openLibrary() {
    device.findObject(By.desc("Tracks"))?.click()
    device.wait(Until.hasObject(By.text("Play all")), WAIT)
    device.waitForIdle()
}

/** Flings the 320-track synthetic library down and back up, while playing. */
fun MacrobenchmarkScope.flingLibrary(times: Int = 3) {
    val list = device.findObject(By.scrollable(true)) ?: return
    list.setGestureMargin(device.displayWidth / 5)
    repeat(times) {
        list.fling(Direction.DOWN)
        device.waitForIdle()
    }
    repeat(times) {
        list.fling(Direction.UP)
        device.waitForIdle()
    }
}

/** Taps the mini-player row in the dock (the clickable that holds the exact "Play"/"Pause" button). */
fun MacrobenchmarkScope.openNowPlaying(): Boolean {
    val mini = device.findObject(By.clickable(true).hasChild(By.desc("Pause")))
        ?: device.findObject(By.clickable(true).hasChild(By.desc("Play"))) ?: return false
    mini.click()
    return device.wait(Until.hasObject(By.desc("Queue")), WAIT) == true
}

/** Opens Now Playing and closes it again, alternating system Back and the on-screen Back button. */
fun MacrobenchmarkScope.toggleNowPlaying(times: Int = 5) {
    repeat(times) { n ->
        if (!openNowPlaying()) return
        if (n % 2 == 0) device.pressBack() else device.findObject(By.desc("Back"))?.click()
        device.waitForIdle()
    }
}

/** Seeks by swiping along the progress bar, skips tracks and opens the queue while the cover changes. */
fun MacrobenchmarkScope.scrubSkipQueue() {
    val seek = device.findObject(By.desc("Playback position"))
    if (seek != null) {
        val b = seek.visibleBounds
        device.swipe(b.left + b.width() / 6, b.centerY(), b.right - b.width() / 6, b.centerY(), 40)
        device.waitForIdle()
    }
    repeat(4) {
        device.findObject(By.desc("Next"))?.click()
        device.waitForIdle()
    }
    device.findObject(By.desc("Queue"))?.click()
    device.waitForIdle()
    device.pressBack()
    device.waitForIdle()
}

/**
 * Minimize on scroll: a short scroll down collapses the tab bar (the capsule becomes "Show tabs…"), a short scroll
 * up restores it. Repeated so FrameTimingMetric covers the spring in both directions while the list moves.
 */
fun MacrobenchmarkScope.collapseExpandDock(times: Int = 4) {
    val list = device.findObject(By.scrollable(true)) ?: return
    val b = list.visibleBounds
    repeat(times) {
        device.swipe(b.centerX(), b.top + b.height() * 2 / 3, b.centerX(), b.top + b.height() / 3, 24)
        device.wait(Until.hasObject(By.descStartsWith("Show tabs")), WAIT)
        device.swipe(b.centerX(), b.top + b.height() / 3, b.centerX(), b.top + b.height() * 2 / 3, 24)
        device.wait(Until.hasObject(By.desc("Home")), WAIT)
    }
}

/** Rapid skips from Now Playing while the artwork changes, then back to the library. */
fun MacrobenchmarkScope.rapidSkips(times: Int = 8) {
    if (!openNowPlaying()) return
    repeat(times) { device.findObject(By.desc("Next"))?.click() }
    device.waitForIdle()
    repeat(times / 2) { device.findObject(By.desc("Previous"))?.click() }
    device.waitForIdle()
    device.pressBack()
    device.waitForIdle()
}

/** Switches tabs: Home, My Music, Settings, Search circle and back to Home. */
fun MacrobenchmarkScope.switchTabs(rounds: Int = 3) {
    repeat(rounds) {
        listOf("My Music", "Settings", "Search", "Home").forEach { label ->
            device.findObject(By.desc(label))?.click()
            device.waitForIdle()
        }
    }
}


/** 0.9.0: swipe between the main tabs (Home → Tracks → My Music and back) on the content area. */
fun androidx.benchmark.macro.MacrobenchmarkScope.swipeTabs() {
    val w = device.displayWidth; val y = device.displayHeight / 6
    repeat(2) { device.swipe(w * 8 / 10, y, w / 10, y, 12); device.waitForIdle() }
    repeat(2) { device.swipe(w / 10, y, w * 8 / 10, y, 12); device.waitForIdle() }
}

/** 0.9.0: swipe the Now Playing cover left (next) and right (previous) while playing. */
fun androidx.benchmark.macro.MacrobenchmarkScope.swipeCover() {
    val cover = device.findObject(androidx.test.uiautomator.By.descContains("Cover of")) ?: return
    val b = cover.visibleBounds
    cover.swipe(androidx.test.uiautomator.Direction.LEFT, 0.6f); device.waitForIdle()
    device.swipe(b.left + b.width() / 6, b.centerY(), b.right - b.width() / 6, b.centerY(), 14); device.waitForIdle()
}

/** 0.12.0: tap the capsule to open, Back to close: both springs of the player. */
fun MacrobenchmarkScope.playerOpenClose(times: Int = 5) = repeat(times) { if (!openNowPlaying()) return; device.waitForIdle(); device.pressBack(); device.wait(Until.hasObject(By.desc("Home")), WAIT); device.waitForIdle() }

/** 0.12.0: a slow drag past the closing line, then a short flick, both from the top bar. */
fun MacrobenchmarkScope.playerDragDismiss(times: Int = 3) = repeat(times) {
    val x = device.displayWidth / 2; val y = device.displayHeight / 14
    if (!openNowPlaying()) return; device.waitForIdle(); device.swipe(x, y, x, device.displayHeight * 7 / 10, 60); device.waitForIdle()
    if (!openNowPlaying()) return; device.waitForIdle(); device.swipe(x, y, x, device.displayHeight * 4 / 10, 8); device.waitForIdle()
}

/** 0.12.0: lyrics unfold and fold, the cover flies to the top bar and back. The demo library's first songs have words. */
fun MacrobenchmarkScope.lyricsPanel(times: Int = 4) { if (!openNowPlaying()) return; repeat(times * 2) { device.findObject(By.desc("Lyrics"))?.click(); device.waitForIdle() }; device.pressBack(); device.waitForIdle() }
