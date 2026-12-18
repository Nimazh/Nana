package app.luma.benchmark

import android.content.Intent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until

const val PACKAGE = "app.luma"
private const val WAIT = 5_000L

/** Starts Nana on the demo library with the requested glass mode. */
fun MacrobenchmarkScope.launch(glass: Boolean) {
    startActivityAndWait { i: Intent ->
        i.putExtra("nana.glass", if (glass) "on" else "off")
        i.putExtra("nana.skipOnboarding", true)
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

fun MacrobenchmarkScope.openLibrary() {
    device.findObject(By.desc("My Music"))?.click()
    device.waitForIdle()
}

/** Flings the library list down and back up. Load a large local library (300+ tracks) for a meaningful result. */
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
