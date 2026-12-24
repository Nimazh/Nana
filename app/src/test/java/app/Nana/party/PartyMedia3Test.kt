package app.Nana.party

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.test.utils.FakeExtractorOutput
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Real Media3 on the guest side: the MP3 (VBR) and the M4A with its moov box at the end are parsed and played
 * through PartyDataSource over a real loopback TLS host, and must match reading the same file locally.
 */
@RunWith(AndroidJUnit4::class)
class PartyMedia3Test {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.forAllSupportedMimeTypes()

    private val clock = { System.nanoTime() / 1_000_000 }
    private val items = mapOf(
        "mp3" to (PartyItem("a", 1, "Tone", "Nana", 12_000, "audio/mpeg") to PartyTransportTest.fixture("tone_vbr.mp3")),
        "m4a" to (PartyItem("b", 1, "Tone", "Nana", 12_000, "audio/mp4") to PartyTransportTest.fixture("tone_moov_end.m4a")),
    )
    private lateinit var host: LocalPartyHost
    private lateinit var link: MediaLink

    @Before fun start() {
        val identity = SessionIdentity.create()
        host = LocalPartyHost(identity, { id, gen -> items.values.firstOrNull { it.first.id == id && it.first.generation == gen }?.second?.let(PartyTransportTest::fileReader) },
            object : LocalPartyHost.Listener { override fun onJoinRequests(requests: List<JoinRequest>) { requests.forEach { host.approve(it.guestId) } }; override fun onMembers(members: List<Member>) {} },
            clock, acceptFilter = { true })
        host.start()
        val welcome = java.util.concurrent.LinkedBlockingQueue<MediaLink>()
        LocalPartyGuest("127.0.0.1", host.port, identity.fingerprint, "Guest", null, object : LocalPartyGuest.Listener {
            override fun onVerificationCode(code: String) {}
            override fun onWelcome(link: PartyMediaOpener) { welcome.put(link as MediaLink) }
            override fun onState(state: RoomState) {}
            override fun onMembers(members: List<Member>) {}
            override fun onClockSample() {}
            override fun onClosed(reason: String) {}
            override fun onReconnecting() {}
        }, clock).connect()
        link = welcome.poll(10, java.util.concurrent.TimeUnit.SECONDS)!!
    }

    @After fun stop() { host.stop(); PartyMediaRouter.link = null }

    private fun extract(extractor: Extractor, ds: DataSource, uri: Uri): FakeExtractorOutput {
        val out = FakeExtractorOutput()
        extractor.init(out)
        val ph = PositionHolder()
        var pos = 0L
        var seeks = 0
        fun open(p: Long): DefaultExtractorInput { val n = ds.open(DataSpec.Builder().setUri(uri).setPosition(p).build()); return DefaultExtractorInput(ds, p, if (n == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong() else p + n) }
        var input = open(pos)
        try {
            while (true) {
                val r = extractor.read(input, ph)
                if (r == Extractor.RESULT_END_OF_INPUT) break
                if (r == Extractor.RESULT_SEEK) { ds.close(); seeks++; pos = ph.position; input = open(pos) }
            }
        } finally { ds.close() }
        return out
    }

    private fun compare(key: String, make: () -> Extractor) {
        val (item, file) = items.getValue(key)
        val local = extract(make(), FileDataSource(), Uri.fromFile(file))
        val remote = extract(make(), PartyDataSource { link }, PartyIds.uri(item))
        assertEquals(local.numberOfTracks, remote.numberOfTracks)
        val lt = local.trackOutputs.valueAt(0); val rt = remote.trackOutputs.valueAt(0)
        assertTrue("$key has samples", lt.sampleCount > 100)
        assertEquals("$key sample count", lt.sampleCount, rt.sampleCount)
        for (i in 0 until lt.sampleCount step 37) {
            assertEquals(lt.getSampleTimeUs(i), rt.getSampleTimeUs(i))
            assertArrayEquals(lt.getSampleData(i), rt.getSampleData(i))
        }
        assertEquals(local.seekMap!!.durationUs, remote.seekMap!!.durationUs)
        assertTrue("$key is seekable", remote.seekMap!!.isSeekable)
        assertTrue("$key duration ~12 s", remote.seekMap!!.durationUs in 11_500_000..12_500_000)
    }

    @Test fun mp3MatchesLocalRead() = compare("mp3") { Mp3Extractor() }

    @Suppress("DEPRECATION")
    @Test fun m4aWithMoovAtEndMatchesLocalRead() = compare("m4a") { Mp4Extractor() }

    private fun player(): ExoPlayer {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return androidx.media3.test.utils.TestExoPlayerBuilder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(PartyAwareDataSource.Factory(DefaultDataSource.Factory(ctx))))
            .build()
    }

    private fun playRemote(key: String) {
        PartyMediaRouter.link = link
        val (item, _) = items.getValue(key)
        val p = player()
        try {
            p.setMediaItem(androidx.media3.common.MediaItem.Builder().setMediaId(PartyIds.mediaId(item)).setUri(PartyIds.uri(item)).build())
            p.prepare()
            @Suppress("DEPRECATION") TestPlayerRunHelper.runUntilPlaybackState(p, Player.STATE_READY)
            assertEquals(12_000.0, p.duration.toDouble(), 300.0)
            p.seekTo(8_000)
            @Suppress("DEPRECATION") TestPlayerRunHelper.runUntilPendingCommandsAreFullyHandled(p)
            @Suppress("DEPRECATION") TestPlayerRunHelper.runUntilPlaybackState(p, Player.STATE_READY)
            assertEquals(8_000.0, p.currentPosition.toDouble(), 100.0)
            @Suppress("DEPRECATION") TestPlayerRunHelper.playUntilPosition(p, 0, 9_000)
            assertTrue("played through the remote stream to ${'$'}{p.currentPosition}", p.currentPosition >= 8_900)
            assertNull(p.playerError)
        } finally { p.release() }
    }

    @Test fun exoPlayerPlaysAndSeeksRemoteMp3() = playRemote("mp3")
    @Test fun exoPlayerPlaysAndSeeksRemoteM4a() = playRemote("m4a")

    @Test fun withoutALinkNothingOpens() {
        PartyMediaRouter.link = null
        val ds = PartyDataSource()
        assertThrows(java.io.IOException::class.java) { ds.open(DataSpec(PartyIds.uri(items.getValue("mp3").first))) }
    }
}
