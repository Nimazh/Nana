package app.luma

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.luma.perf.PerfTrace
import app.luma.playback.PlaybackService
import app.luma.playback.toMediaItem
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration

@RunWith(AndroidJUnit4::class)
class PlaybackPerfTest {
    @Test fun rapidSkipsPersistence() {
        val app = ApplicationProvider.getApplicationContext<LumaApplication>()
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        val service = controller.get()
        try {
            val main = shadowOf(Looper.getMainLooper())
            var guard = 0
            while (service.isRestoring && guard++ < 800) { main.idleFor(Duration.ofMillis(20)); Thread.sleep(5) }
            check(!service.isRestoring) { "restore did not finish" }
            val p = service.playerForTest
            val demo = app.container.repository.demoTracks
            val items = (0 until 120).map { demo[it % demo.size].toMediaItem().buildUpon().setMediaId("demo-skip-$it").build() }
            p.setMediaItems(items, 0, 0); main.idleFor(Duration.ofMillis(100))
            PerfTrace.enabled = true; PerfTrace.reset()
            println("DBG restoring=" + service.isRestoring + " count=" + p.mediaItemCount + " idx=" + p.currentMediaItemIndex)
            val skips = 20
            repeat(skips) { p.seekToNextMediaItem(); main.idleFor(Duration.ofMillis(60)) }
            main.idleFor(Duration.ofMillis(2_000))
            println("DBG after idx=" + p.currentMediaItemIndex + " restoring=" + service.isRestoring)
            val label = System.getProperty("perf.label") ?: "run"
            val f = File("build/perf/$label-service.json"); f.parentFile.mkdirs()
            f.writeText("{\"rapidSkips\":{\"skips\":$skips,\"queueLength\":120,\"queueSaves\":${PerfTrace.count("queue.save")},\"queueRowsWritten\":${PerfTrace.count("queue.rowsWritten")}}}")
            println("PERF " + f.readText())
        } finally { PerfTrace.enabled = false; controller.destroy() }
    }
}
