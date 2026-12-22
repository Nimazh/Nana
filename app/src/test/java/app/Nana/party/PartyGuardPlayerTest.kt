package app.Nana.party

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PartyGuardPlayerTest {
    private class FakePolicy : PartyGuardPlayer.Policy {
        override var mode = PartyGuardPlayer.Mode.OFF
        val calls = mutableListOf<String>()
        override fun hostPlay() { calls += "hostPlay" }
        override fun hostPause() { calls += "hostPause" }
        override fun hostSeek(positionMs: Long) { calls += "hostSeek:$positionMs" }
        override fun guestPlay() { calls += "guestPlay" }
        override fun guestPause() { calls += "guestPause" }
    }

    private fun setup(): Triple<ExoPlayer, PartyGuardPlayer, FakePolicy> {
        val exo = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        exo.setMediaItems(listOf(MediaItem.fromUri("file:///a.mp3"), MediaItem.fromUri("file:///b.mp3")))
        val pol = FakePolicy()
        return Triple(exo, PartyGuardPlayer(exo, pol), pol)
    }

    @Test fun offPassesThrough() {
        val (exo, g, pol) = setup()
        g.seekToNextMediaItem(); assertEquals(1, exo.currentMediaItemIndex)
        g.setShuffleModeEnabled(true); assertTrue(exo.shuffleModeEnabled)
        assertTrue(pol.calls.isEmpty())
        exo.release()
    }

    @Test fun guestCanOnlyPauseOrRejoinLocally() {
        val (exo, g, pol) = setup()
        pol.mode = PartyGuardPlayer.Mode.GUEST
        var announced: Player.Commands? = null
        g.addListener(object : Player.Listener { override fun onAvailableCommandsChanged(c: Player.Commands) { announced = c } })
        g.modeChanged()
        for (cmd in listOf(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SET_SHUFFLE_MODE, Player.COMMAND_SET_SPEED_AND_PITCH)) {
            assertFalse("command $cmd hidden", g.isCommandAvailable(cmd))
            assertFalse(announced!!.contains(cmd))
        }
        assertTrue(g.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))
        g.seekToNextMediaItem(); g.seekTo(5_000); g.seekTo(1, 0); g.setShuffleModeEnabled(true); g.setRepeatMode(Player.REPEAT_MODE_ALL)
        g.setMediaItems(mutableListOf(MediaItem.fromUri("file:///c.mp3"))); g.clearMediaItems(); g.setPlaybackSpeed(2f)
        assertEquals(0, exo.currentMediaItemIndex); assertEquals(2, exo.mediaItemCount); assertFalse(exo.shuffleModeEnabled)
        assertEquals(1f, exo.playbackParameters.speed)
        g.play(); g.pause(); g.playWhenReady = true
        assertEquals(listOf("guestPlay", "guestPause", "guestPlay"), pol.calls)
        exo.release()
    }

    @Test fun hostTransportBecomesRoomCommands() {
        val (exo, g, pol) = setup()
        pol.mode = PartyGuardPlayer.Mode.HOST
        g.play(); g.seekTo(42_000); g.seekTo(0, 7_000); g.pause()
        g.seekToNextMediaItem(); g.removeMediaItem(0)
        assertEquals(listOf("hostPlay", "hostSeek:42000", "hostSeek:7000", "hostPause"), pol.calls)
        assertEquals(2, exo.mediaItemCount)
        assertEquals("the host keeps seeking", exo.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM), g.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertTrue(g.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))
        assertFalse(g.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
        exo.release()
    }
}
