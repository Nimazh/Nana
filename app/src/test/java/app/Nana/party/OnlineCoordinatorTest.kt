package app.Nana.party

import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.common.C
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.test.utils.FakeRenderer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.Track
import app.Nana.data.TrackSource
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.atomic.AtomicInteger

/**
 * Two whole phones in one process: coordinator + ExoPlayer on each side, the real Worker between them, a simulated
 * peer link. Checks what people do in a party; says nothing about audible sync on hardware.
 */
@RunWith(AndroidJUnit4::class)
class OnlineCoordinatorTest {
    companion object { private val run = AtomicInteger(100) }
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val net = FakeNet(clock = { SystemClock.elapsedRealtime() }); private val n = run.incrementAndGet()
    private val phones = ArrayList<Phone>()

    private inner class Phone(uid: String) : PartyPlayerBinding {
        // Real extraction and buffering; the renderer only consumes samples, so the position follows device time exactly.
        override val player: ExoPlayer = ExoPlayer.Builder(ctx, RenderersFactory { _, _, _, _, _ -> arrayOf(FakeRenderer(C.TRACK_TYPE_AUDIO)) }).setMediaSourceFactory(DefaultMediaSourceFactory(PartyAwareDataSource.Factory(DefaultDataSource.Factory(ctx)))).build()
        var began = 0; var ended = 0
        override fun beginParty() { began++ }
        override fun endParty() { ended++ }
        override fun modeChanged() {}
        val c = PartyCoordinator(ctx, { SystemClock.elapsedRealtime() }, { PhoneNet("$uid-$n").api }, { net.factory })
        val ui get() = c.state.value
        init { phones += this; c.attach(this) }
    }
    private fun until(what: String, ms: Long = 15_000, ok: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000; var last = System.nanoTime()
        while (!ok()) {
            if (System.nanoTime() > end) throw AssertionError("timed out: $what; " + phones.map { "${it.ui.role} ${it.ui.phase} err=${it.ui.syncErrorMs} pos=${it.player.currentPosition} end=${it.ui.endReason}" })
            Thread.sleep(4); val now = System.nanoTime(); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofNanos(now - last)); last = now // device time follows real time
        }
    }
    private fun pass(ms: Long) { val t = System.nanoTime() + ms * 1_000_000; until("time") { System.nanoTime() >= t } }

    @Before fun service() = LocalService.require()
    @After fun stop() { phones.forEach { it.c.endHost(); it.c.leave() }; pass(500); phones.forEach { it.player.release() }; PartyMediaRouter.link = null }

    private val file = PartyTransportTest.fixture("tone_vbr.mp3")
    private val track = Track("ms:1", "file://" + file.path, "Tone", "Nana", "", "", 12_000, TrackSource.DEVICE, 0, null, fileName = "tone.mp3")

    @Test fun aWholePartyFromCodeToGoodbye() {
        val h = Phone("H"); val g = Phone("G")
        h.c.startOnlineHost("  نیما\u202E ")
        until("hosting") { h.ui.phase == PartyPhase.HOSTING && h.ui.invite != null }
        assertEquals("control characters are dropped", "نیما", h.ui.roomName)
        h.c.shareTrack(track); assertNull(h.ui.shareError)
        g.c.joinOnline(h.ui.invite!!.code, "سارا")
        until("asked") { g.ui.phase == PartyPhase.AWAITING_APPROVAL && h.ui.requests.size == 1 }
        assertEquals("نیما", g.ui.hostName); assertEquals("own music is untouched while waiting", 0, g.began)
        h.c.approve(h.ui.requests.single().guestId)
        until("in, song loaded") { g.ui.phase == PartyPhase.HOST_PAUSED && g.ui.item?.title == "Tone" }
        assertEquals(1, g.began); assertEquals(PartyGuardPlayer.Mode.GUEST, g.c.mode); assertEquals(false, g.ui.relayed)
        val label = g.player.currentMediaItem!!.localConfiguration!!.uri.toString(); assertTrue(label, label.startsWith("nanaparty://item/")); assertFalse(label.contains("tone"))

        h.c.hostPlay(); until("in sync") { g.ui.phase == PartyPhase.IN_SYNC }
        assertTrue("error ${g.ui.syncErrorMs}", kotlin.math.abs(g.ui.syncErrorMs!!) < 80)
        h.c.hostSeek(7_000); until("follows the seek") { g.ui.phase == PartyPhase.IN_SYNC && g.player.currentPosition in 7_000..10_500 }
        assertTrue(kotlin.math.abs(g.player.currentPosition - h.player.currentPosition) < 150)
        g.c.guestPause(); pass(300); assertTrue("a guest's pause is local", h.player.isPlaying); assertFalse(g.player.isPlaying)
        h.c.hostSeek(1_000); g.c.guestPlay(); until("rejoins the host") { g.ui.phase == PartyPhase.IN_SYNC && g.player.currentPosition in 1_000..6_000 }

        net.cut(failAfterMs = 100); until("shown") { g.ui.phase == PartyPhase.RECONNECTING }
        net.heal(); until("back in sync after a network change") { g.ui.phase == PartyPhase.IN_SYNC || g.ui.phase == PartyPhase.HOST_PAUSED }
        h.c.hostSeek(500); h.c.hostPause(); until("pause") { g.ui.phase == PartyPhase.HOST_PAUSED && !g.player.isPlaying }

        h.c.remove(h.ui.members.single().id); until("removed") { g.ui.endReason == PartyEndReason.REMOVED }
        assertEquals(1, g.ended); assertEquals(PartyMode.ONLINE, g.ui.mode); assertNull(PartyMediaRouter.link); assertEquals(0, g.player.mediaItemCount)
        h.c.endHost(); assertEquals(PartyEndReason.LEFT, h.ui.endReason); assertEquals(1, h.ended)
        // The old party's last events must not end a new one.
        h.c.startOnlineHost("again"); until("hosting again") { h.ui.phase == PartyPhase.HOSTING }; pass(1_200); assertEquals(PartyPhase.HOSTING, h.ui.phase)
        h.c.onSignedOut(); assertEquals(PartyEndReason.SIGN_IN, h.ui.endReason)
    }

    @Test fun wrongCodeAndMissingServiceLeaveMusicAlone() {
        val g = Phone("W"); g.c.joinOnline("22222222", "x"); until("answer") { g.ui.phase == PartyPhase.ENDED }
        assertEquals(PartyEndReason.BAD_CODE, g.ui.endReason); assertEquals(0, g.began)
        val none = PartyCoordinator(ctx); none.attach(g); none.startOnlineHost("x"); assertEquals(PartyEndReason.ONLINE_OFF, none.state.value.endReason); assertEquals(0, g.began)
    }
}
