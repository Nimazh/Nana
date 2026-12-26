package app.Nana.party

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.NanaApplication
import app.Nana.audio.*
import app.Nana.data.*
import app.Nana.listening.IntervalEntity
import app.Nana.playback.AudioModes
import app.Nana.playback.PlaybackService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** Listening time and the audio path in the real service with the real ExoPlayer; only the phone's codecs are simulated. */
@RunWith(AndroidJUnit4::class)
class ListeningServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<NanaApplication>()
    @get:org.junit.Rule val codecs = androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig.forAllSupportedMimeTypes()
    private fun until(ms: Long = 8_000, done: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!done() && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); Thread.sleep(3) } }
    private fun pass(ms: Long) { var left = ms; while (left > 0) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); Thread.sleep(1); left -= 50 } }
    private fun rows(): List<IntervalEntity> = runBlocking { app.container.listening.flush(); app.container.listening.dao.page(Long.MIN_VALUE, 1_000) }
    private fun service(ids: List<String>, block: (PlaybackService, Player) -> Unit) {
        runBlocking { app.container.repository.saveQueue(ids, 0, 0, false, Player.REPEAT_MODE_OFF) }
        val c = Robolectric.buildService(PlaybackService::class.java).create(); try { until { !c.get().isRestoring }; until(1_500) { app.container.audioPath.state.value.mediaId == ids[0] && c.get().monitorForTest.tracker.currentPlayId.isNotEmpty() }; block(c.get(), c.get().playerForTest) } finally { c.destroy(); runBlocking { app.container.listening.flush() } }
    }

    @Test fun playingIsRecordedAndPausingIsNot() = service(listOf("demo:paper-moons", "demo:shab")) { s, p ->
        p.play(); until { p.isPlaying }; assertTrue(p.isPlaying); until(2_000) { s.monitorForTest.tracker.recording }; val t0 = android.os.SystemClock.elapsedRealtime(); pass(3_000); p.pause(); val real = android.os.SystemClock.elapsedRealtime() - t0; pass(2_000)
        val a = rows(); assertEquals("exactly the time that passed", real.toDouble(), a.sumOf { it.listenedMs }.toDouble(), 120.0); assertEquals("demo:paper-moons", a.single().trackId); assertEquals("codec read from the file, whose name only says .ogg", "Opus", a.single().codec); assertEquals(48_000, a.single().sampleRate)
        p.seekTo(40_000); pass(500); assertEquals("a seek adds nothing", a.sumOf { it.listenedMs }, rows().sumOf { it.listenedMs })
        p.play(); until { p.isPlaying }; pass(1_000); p.seekToNextMediaItem(); until { p.isPlaying && p.currentMediaItemIndex == 1 }; pass(1_000); p.pause(); val b = rows(); assertEquals(setOf("demo:paper-moons", "demo:shab"), b.map { it.trackId }.toSet()); assertEquals("one session", 1, b.map { it.sessionId }.toSet().size); assertEquals("two playings", 2, b.map { it.playId }.toSet().size)
        assertEquals("names are kept for later", setOf("Paper Moons", "شب‌های بی‌پایان"), runBlocking { app.container.listening.dao.allTracks() }.map { it.title }.toSet())
    }
    @Test fun privateListeningAndPartiesLeaveNoTrace() = service(listOf("demo:paper-moons")) { s, p ->
        runBlocking { app.container.prefs.setListening(ListeningPrefs(private = true)) }; pass(500); p.play(); until { p.isPlaying }; pass(2_000); assertTrue("private", rows().isEmpty()); assertFalse(s.monitorForTest.tracker.recording)
        assertNotNull("remembered as not recorded", runBlocking { app.container.listening.dao.openPause() })
        runBlocking { app.container.prefs.setListening(ListeningPrefs()) }; until { s.monitorForTest.tracker.recording }; pass(1_000); assertTrue(s.monitorForTest.tracker.recording); s.partyBindingForTest.beginParty(); val before = rows().sumOf { it.listenedMs }; assertTrue(before > 0)
        p.setMediaItem(MediaItem.Builder().setMediaId("party:x1").setUri(app.container.repository.demoTracks[0].uri).build()); p.prepare(); p.play(); until { p.isPlaying }; pass(2_000); assertEquals("party time is nobody's statistic", before, rows().sumOf { it.listenedMs }); assertTrue(rows().none { it.trackId.startsWith("party:") }); s.partyBindingForTest.endParty(); assertTrue(app.container.audioPath.state.value.party.not())
    }
    @Test fun clearingWhilePlayingStartsFromZero() = service(listOf("demo:paper-moons")) { s, p -> p.play(); until { s.monitorForTest.tracker.recording }; pass(3_000); s.monitorForTest.tracker.checkpoint(); assertTrue(rows().sumOf { it.listenedMs } > 2_500)
        val job = app.container.appScope.launch { app.container.listening.clear() }; until { job.isCompleted }; assertTrue(rows().isEmpty()); pass(1_000); p.pause(); val now = rows().sumOf { it.listenedMs }; assertTrue("$now", now in 500..1_800) }

    @Test fun theSignalPathDescribesTheSongThatPlays() = service(listOf("demo:paper-moons")) { _, p -> p.play(); until { app.container.audioPath.state.value.let { it.out != null && it.decoded?.pcm != 0 && it.decoded != null } }
        val s = app.container.audioPath.state.value; println("PATH $s"); assertEquals("demo:paper-moons", s.mediaId); assertEquals("audio/opus", s.decoded!!.mime); assertEquals(48_000, s.decoded!!.sampleRate); assertTrue(s.decoded!!.decoder.isNotEmpty()); assertEquals(2, s.out!!.channels); assertEquals(android.media.AudioFormat.ENCODING_PCM_16BIT, s.out!!.encoding); assertTrue(s.processing.untouched) }

    @Test fun pureAudioBypassesAndRestores() = service(listOf("demo:paper-moons")) { _, p ->
        val mine = PlaybackPrefs(fadeSkip = true, speed = 1.25f, pitch = 0.9f, normalization = Normalization.TRACK); val eq = EqPrefs(true, "bass", bassBoost = 400); runBlocking { app.container.prefs.setPlayback(mine); app.container.prefs.setEq(eq) }; until { p.playbackParameters.speed == 1.25f }; assertEquals(1.25f, p.playbackParameters.speed, 0f)
        runBlocking { app.container.prefs.setAudio(AudioPrefs(AudioMode.PURE)) }; until { p.playbackParameters.speed == 1f }; assertEquals(1f, p.playbackParameters.pitch, 0f); until { app.container.audioPath.state.value.mode == AudioMode.PURE }; assertTrue(app.container.audioPath.state.value.processing.untouched)
        val saved = runBlocking { app.container.prefs.current() }; assertEquals("nothing the user chose was overwritten", mine, saved.playback); assertEquals(eq, saved.eq); runBlocking { app.container.prefs.setAudio(AudioPrefs(AudioMode.AUTOMATIC)) }; until { p.playbackParameters.speed == 1.25f }; assertEquals(1.25f, p.playbackParameters.speed, 0f); assertTrue(app.container.audioPath.state.value.processing.equalizer)
    }
    @Test fun modesDecideWhoKeepsMoreThan16Bits() {
        fun p(m: AudioMode, f: (PlaybackPrefs) -> PlaybackPrefs = { it }) = Prefs(audio = AudioPrefs(m), playback = f(PlaybackPrefs()))
        assertFalse(AudioModes.precise(p(AudioMode.AUTOMATIC), RouteKind.SPEAKER)); assertTrue(AudioModes.precise(p(AudioMode.AUTOMATIC), RouteKind.USB)); assertTrue(AudioModes.precise(p(AudioMode.HIGH_FIDELITY), RouteKind.SPEAKER)); assertFalse(AudioModes.precise(p(AudioMode.COMPATIBILITY), RouteKind.USB)); assertFalse("speed needs the other path", AudioModes.precise(p(AudioMode.HIGH_FIDELITY) { it.copy(speed = 1.5f) }, RouteKind.USB))
        assertTrue("Pure Audio ignores the saved speed", AudioModes.precise(AudioModes.effective(p(AudioMode.PURE) { it.copy(speed = 1.5f, skipSilence = true) }), RouteKind.USB))
    }
}
