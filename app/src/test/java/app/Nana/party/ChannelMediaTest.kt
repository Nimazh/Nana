package app.Nana.party

import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import kotlin.random.Random

/** Song bytes over data channels: exactness, bounded memory, seeking, reconnects and real Media3 playback. */
@RunWith(AndroidJUnit4::class)
class ChannelMediaTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.forAllSupportedMimeTypes()
    private val big = File.createTempFile("party", ".bin").apply { writeBytes(Random(7).nextBytes(3_000_000)) }
    private val files = mapOf("big" to big, "mp3" to PartyTransportTest.fixture("tone_vbr.mp3"), "m4a" to PartyTransportTest.fixture("tone_moov_end.m4a"))
    private val source = PartyMediaSource { id, g -> if (g == 1) files[id]?.let(PartyTransportTest::fileReader) else null }
    private val client = ChannelMediaClient(attachWaitMs = 1_500, readTimeoutMs = 3_000)

    private inner class Pair(net: FakeNet = FakeNet()) {
        val ends: List<FakeNet.End>; val server: ChannelMediaServer; val guestChannel: PeerChannel
        init {
            val open = LinkedBlockingQueue<PeerChannel>(); val sides = arrayOfNulls<PeerEndpoint>(2)
            fun l(me: Int) = object : PeerListener {
                override fun onDescription(kind: String, sdp: String) { net.later(1) { sides[1 - me]!!.let { if (kind == "offer") it.acceptOffer(sdp) else it.acceptAnswer(sdp) } } }
                override fun onIce(ice: IceInfo) { net.later(1) { sides[1 - me]!!.addIce(ice) } }
                override fun onChannels(control: PeerChannel, media: PeerChannel) { if (me == 1) open.put(media) }
                override fun onState(state: PeerState) {}
            }
            sides[0] = net.factory.create(emptyList(), l(0)); sides[1] = net.factory.create(emptyList(), l(1)); sides[0]!!.offer(false)
            ends = sides.map { it as FakeNet.End }
            guestChannel = open.next(); server = ChannelMediaServer(ends[0].media, source); client.attach(guestChannel)
        }
    }
    @After fun done() { client.close(); PartyMediaRouter.link = null; big.delete() }

    @Test fun exactBytesFromAnyPosition() {
        Pair(); val b = big.readBytes()
        assertArrayEquals(b, readAll(client.open("big", 1, 0, -1), 70_000))
        assertArrayEquals(b.copyOfRange(1_234_567, 1_300_000), readAll(client.open("big", 1, 1_234_567, 65_433), 777))
        assertArrayEquals(b.copyOfRange(b.size - 5, b.size), readAll(client.open("big", 1, b.size - 5L, -1)))
        assertEquals(0L, client.open("big", 1, b.size.toLong(), -1).length)
    }

    @Test fun refusalsMatchLocal() {
        Pair(); fun why(id: String, g: Int, pos: Long) = assertThrows(PartyMediaRefused::class.java) { client.open(id, g, pos, 10) }.reason
        assertEquals("gone", why("other", 1, 0)); assertEquals("gone", why("big", 2, 0)); assertEquals("range", why("big", 1, 9_999_999)); assertEquals("range", why("big", 1, -5))
    }

    @Test fun aPlayerThatStopsReadingStopsTheHost() {
        val p = Pair(FakeNet(bytesPerMs = 100_000)); val s = client.open("big", 1, 0, -1); s.read(ByteArray(10), 0, 10)
        Thread.sleep(400); val sent = p.ends[0].media.messages.get(); Thread.sleep(300)
        assertEquals("nothing more is sent", sent, p.ends[0].media.messages.get())
        assertTrue("at most one window in flight: ${p.server.maxInFlight}", p.server.maxInFlight <= ChannelMedia.WINDOW)
        // Another range (a seek) is served while the first is stalled.
        assertArrayEquals(big.readBytes().copyOfRange(2_000_000, 2_100_000), readAll(client.open("big", 1, 2_000_000, 100_000)))
        assertEquals(big.length() - 10, readAll(object : PartyMediaStream by s { override val length = s.length - 10 }).size.toLong())
    }

    @Test fun aSlowLinkNeverBuffersMuch() {
        val p = Pair(FakeNet(bytesPerMs = 1_500)); val s = client.open("big", 1, 0, 1_500_000)
        assertEquals(1_500_000, readAll(s).size)
        val most = p.ends[0].media.maxBuffered.get(); assertTrue("buffered $most", most <= ChannelMedia.HIGH_WATER + ChannelMedia.MESSAGE)
    }

    @Test fun reconnectFailsTheReadAndTheNextOpenWaitsForTheNewChannel() {
        val a = Pair(); val s = client.open("big", 1, 0, -1); s.read(ByteArray(10), 0, 10)
        a.ends[0].close()
        assertThrows(IOException::class.java) { readAll(s) }
        val t = Thread { Thread.sleep(500); Pair() }.apply { start() }
        assertArrayEquals(big.readBytes().copyOfRange(100, 200), readAll(client.open("big", 1, 100, 100))); t.join()
        client.detach(); assertThrows(IOException::class.java) { client.open("big", 1, 0, 1) }
        client.close(); val t0 = System.nanoTime(); assertThrows(IOException::class.java) { client.open("big", 1, 0, 1) }; assertTrue("no waiting after leaving", System.nanoTime() - t0 < 500_000_000)
    }

    private fun play(key: String) {
        Pair(); PartyMediaRouter.link = client
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val p = TestExoPlayerBuilder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(PartyAwareDataSource.Factory(DefaultDataSource.Factory(ctx)))).build()
        try {
            p.setMediaItem(androidx.media3.common.MediaItem.fromUri(PartyIds.uri(PartyItem(key, 1, "", "", 12_000, "")))); p.prepare()
            @Suppress("DEPRECATION") TestPlayerRunHelper.runUntilPlaybackState(p, Player.STATE_READY)
            assertEquals(12_000.0, p.duration.toDouble(), 300.0)
            p.seekTo(8_000)
            @Suppress("DEPRECATION") TestPlayerRunHelper.runUntilPendingCommandsAreFullyHandled(p)
            @Suppress("DEPRECATION") TestPlayerRunHelper.playUntilPosition(p, 0, 9_000)
            assertTrue(p.currentPosition >= 8_900); assertNull(p.playerError)
        } finally { p.release() }
    }
    @Test fun exoPlayerPlaysAndSeeksMp3OverChannels() = play("mp3")
    @Test fun exoPlayerPlaysAndSeeksM4aOverChannels() = play("m4a")
}
