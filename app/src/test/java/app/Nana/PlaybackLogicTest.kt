package app.Nana

import app.Nana.data.Normalization
import app.Nana.playback.EqPresets
import app.Nana.playback.ReplayGain
import app.Nana.playback.SleepTimer
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class PlaybackLogicTest {
    @Test fun replayGainTagFormats() {
        val id3 = ReplayGain.parse(listOf("REPLAYGAIN_TRACK_GAIN" to "-6.54 dB", "REPLAYGAIN_TRACK_PEAK" to "0.988", "REPLAYGAIN_ALBUM_GAIN" to "-8.10 dB"))
        assertEquals(-6.54, id3.trackGainDb!!, 1e-6); assertEquals(0.988, id3.trackPeak!!, 1e-6); assertEquals(-8.1, id3.albumGainDb!!, 1e-6)
        val vorbis = ReplayGain.parse(listOf("replaygain_track_gain" to "+2,5 dB"))
        assertEquals(2.5, vorbis.trackGainDb!!, 1e-6)
        val mp4 = ReplayGain.parse(listOf("com.apple.iTunes:replaygain_track_gain" to "-3 dB"))
        assertEquals(-3.0, mp4.trackGainDb!!, 1e-6)
        val opus = ReplayGain.parse(listOf("R128_TRACK_GAIN" to "-512"))
        assertEquals(3.0, opus.trackGainDb!!, 1e-6)  // −2 dB vs −23 LUFS ≈ +3 dB vs ReplayGain
        assertNull(ReplayGain.parse(listOf("TITLE" to "x")).trackGainDb)
    }

    @Test fun replayGainNeverAmplifiesOrClips() {
        val loud = ReplayGain.Tags(-6.0, 1.0, -9.0, 1.0)
        assertEquals(0.501f, ReplayGain.factor(loud, Normalization.TRACK), 0.002f)
        assertEquals(0.355f, ReplayGain.factor(loud, Normalization.ALBUM), 0.002f)
        assertEquals(1f, ReplayGain.factor(loud, Normalization.OFF))
        assertEquals("no tags: unchanged", 1f, ReplayGain.factor(null, Normalization.TRACK))
        val quiet = ReplayGain.Tags(+6.0, 0.9, null, null)
        assertEquals("positive gain is capped at 1", 1f, ReplayGain.factor(quiet, Normalization.TRACK))
        assertEquals("album mode falls back to track gain", 1f, ReplayGain.factor(quiet, Normalization.ALBUM))
        for (g in -30..30) for (p in listOf(0.1, 0.5, 1.0, 1.4)) {
            val f = ReplayGain.factor(ReplayGain.Tags(g.toDouble(), p, null, null), Normalization.TRACK)
            assertTrue(f in 0.01f..1f); assertTrue("never clips", f * p <= 1.0001 || f == 0.01f)
        }
    }

    @Test fun eqPresetsMapOntoDeviceBands() {
        val five = listOf(60, 230, 910, 3600, 14000)
        assertEquals(listOf(0, 0, 0, 0, 0), EqPresets.levels("flat", five, -1500, 1500))
        assertEquals(listOf(600, 350, 0, 0, 0), EqPresets.levels("bass", five, -1500, 1500))
        val ten = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
        val rock = EqPresets.levels("rock", ten, -1200, 1200)
        assertEquals(10, rock.size); assertTrue(rock.all { it in -1200..1200 })
        assertEquals("clamped to the device range", listOf(300, 300, 0, 0, 0), EqPresets.levels("bass", five, -300, 300))
        assertEquals("unknown preset is flat", listOf(0, 0, 0, 0, 0), EqPresets.levels("nope", five, -1500, 1500))
    }

    @Test fun sleepTimer() {
        var now = 1_000L
        val s = SleepTimer { now }
        assertNull(s.state.value)
        s.start(30)
        assertEquals(30 * 60_000L, s.remainingMs())
        now += 10 * 60_000L
        assertEquals(20 * 60_000L, s.remainingMs())
        now += 40 * 60_000L
        assertEquals(0L, s.remainingMs())
        s.endOfTrack(); assertTrue(s.state.value!!.endOfTrack); assertNull(s.remainingMs())
        s.cancel(); assertNull(s.state.value)
    }
}
