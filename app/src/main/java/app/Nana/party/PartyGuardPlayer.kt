package app.Nana.party

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The player Nana's MediaSession exposes, so every controller (the app's own MediaController, the widgets'
 * MediaController, the notification, the lock screen, Bluetooth and headset buttons) passes through one policy:
 *
 *  - No party: everything goes straight to the normal player.
 *  - Host: play, pause and seek become room commands (scheduled for everyone); queue edits and skips are refused
 *    because a party shares one host-chosen song in this version.
 *  - Guest: only a LOCAL pause/resume is possible (resume rejoins the host's position); seeking, skipping, queue,
 *    shuffle, repeat and speed are refused, so nothing on a guest can drive the room or the host's player.
 */
@UnstableApi
class PartyGuardPlayer(player: Player, private val policy: Policy) : ForwardingPlayer(player) {
    enum class Mode { OFF, HOST, GUEST }

    interface Policy {
        val mode: Mode
        fun hostPlay(); fun hostPause(); fun hostSeek(positionMs: Long)
        fun guestPlay(); fun guestPause()
    }

    private val listeners = CopyOnWriteArraySet<Player.Listener>()
    private val mode get() = policy.mode

    override fun addListener(listener: Player.Listener) { listeners.add(listener); super.addListener(listener) }
    override fun removeListener(listener: Player.Listener) { listeners.remove(listener); super.removeListener(listener) }

    /** Re-announces the available commands so the notification, lock screen and controllers update their buttons. */
    fun modeChanged() { val c = availableCommands; listeners.forEach { it.onAvailableCommandsChanged(c) } }

    override fun getAvailableCommands(): Player.Commands {
        val base = super.getAvailableCommands()
        return when (mode) {
            Mode.OFF -> base
            Mode.HOST -> base.buildUpon().removeAll(*QUEUE_AND_SKIP).build()
            Mode.GUEST -> base.buildUpon().removeAll(*QUEUE_AND_SKIP).removeAll(*SEEK).build()
        }
    }
    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

    override fun play() = when (mode) { Mode.OFF -> super.play(); Mode.HOST -> policy.hostPlay(); Mode.GUEST -> policy.guestPlay() }
    override fun pause() = when (mode) { Mode.OFF -> super.pause(); Mode.HOST -> policy.hostPause(); Mode.GUEST -> policy.guestPause() }
    override fun setPlayWhenReady(playWhenReady: Boolean) { if (mode == Mode.OFF) super.setPlayWhenReady(playWhenReady) else if (playWhenReady) play() else pause() }

    override fun seekTo(positionMs: Long) = when (mode) { Mode.OFF -> super.seekTo(positionMs); Mode.HOST -> policy.hostSeek(positionMs); Mode.GUEST -> Unit }
    override fun seekTo(mediaItemIndex: Int, positionMs: Long) = when (mode) {
        Mode.OFF -> super.seekTo(mediaItemIndex, positionMs)
        Mode.HOST -> if (mediaItemIndex == currentMediaItemIndex) policy.hostSeek(positionMs) else Unit
        Mode.GUEST -> Unit
    }
    override fun seekBack() { if (mode == Mode.OFF) super.seekBack() else if (mode == Mode.HOST) policy.hostSeek((currentPosition - seekBackIncrement).coerceAtLeast(0)) }
    override fun seekForward() { if (mode == Mode.OFF) super.seekForward() else if (mode == Mode.HOST) policy.hostSeek(currentPosition + seekForwardIncrement) }
    override fun seekToDefaultPosition() { if (mode == Mode.OFF) super.seekToDefaultPosition() else if (mode == Mode.HOST) policy.hostSeek(0) }
    override fun seekToDefaultPosition(mediaItemIndex: Int) { if (mode == Mode.OFF) super.seekToDefaultPosition(mediaItemIndex) }
    override fun seekToNext() { if (mode == Mode.OFF) super.seekToNext() }
    override fun seekToPrevious() { if (mode == Mode.OFF) super.seekToPrevious() else if (mode == Mode.HOST) policy.hostSeek(0) }
    override fun seekToNextMediaItem() { if (mode == Mode.OFF) super.seekToNextMediaItem() }
    override fun seekToPreviousMediaItem() { if (mode == Mode.OFF) super.seekToPreviousMediaItem() }
    override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) { if (mode == Mode.OFF) super.setShuffleModeEnabled(shuffleModeEnabled) }
    override fun setRepeatMode(repeatMode: Int) { if (mode == Mode.OFF) super.setRepeatMode(repeatMode) }
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) { if (mode == Mode.OFF) super.setPlaybackParameters(playbackParameters) }
    override fun setPlaybackSpeed(speed: Float) { if (mode == Mode.OFF) super.setPlaybackSpeed(speed) }
    override fun stop() { if (mode == Mode.OFF) super.stop() else pause() }

    override fun setMediaItem(mediaItem: MediaItem) { if (mode == Mode.OFF) super.setMediaItem(mediaItem) }
    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) { if (mode == Mode.OFF) super.setMediaItem(mediaItem, startPositionMs) }
    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) { if (mode == Mode.OFF) super.setMediaItem(mediaItem, resetPosition) }
    override fun setMediaItems(mediaItems: MutableList<MediaItem>) { if (mode == Mode.OFF) super.setMediaItems(mediaItems) }
    override fun setMediaItems(mediaItems: MutableList<MediaItem>, resetPosition: Boolean) { if (mode == Mode.OFF) super.setMediaItems(mediaItems, resetPosition) }
    override fun setMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) { if (mode == Mode.OFF) super.setMediaItems(mediaItems, startIndex, startPositionMs) }
    override fun addMediaItem(mediaItem: MediaItem) { if (mode == Mode.OFF) super.addMediaItem(mediaItem) }
    override fun addMediaItem(index: Int, mediaItem: MediaItem) { if (mode == Mode.OFF) super.addMediaItem(index, mediaItem) }
    override fun addMediaItems(mediaItems: MutableList<MediaItem>) { if (mode == Mode.OFF) super.addMediaItems(mediaItems) }
    override fun addMediaItems(index: Int, mediaItems: MutableList<MediaItem>) { if (mode == Mode.OFF) super.addMediaItems(index, mediaItems) }
    override fun moveMediaItem(currentIndex: Int, newIndex: Int) { if (mode == Mode.OFF) super.moveMediaItem(currentIndex, newIndex) }
    override fun moveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int) { if (mode == Mode.OFF) super.moveMediaItems(fromIndex, toIndex, newIndex) }
    override fun replaceMediaItem(index: Int, mediaItem: MediaItem) { if (mode == Mode.OFF) super.replaceMediaItem(index, mediaItem) }
    override fun replaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: MutableList<MediaItem>) { if (mode == Mode.OFF) super.replaceMediaItems(fromIndex, toIndex, mediaItems) }
    override fun removeMediaItem(index: Int) { if (mode == Mode.OFF) super.removeMediaItem(index) }
    override fun removeMediaItems(fromIndex: Int, toIndex: Int) { if (mode == Mode.OFF) super.removeMediaItems(fromIndex, toIndex) }
    override fun clearMediaItems() { if (mode == Mode.OFF) super.clearMediaItems() }

    companion object {
        private val QUEUE_AND_SKIP = intArrayOf(
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SET_MEDIA_ITEM,
            Player.COMMAND_SET_SHUFFLE_MODE, Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SPEED_AND_PITCH,
        )
        private val SEEK = intArrayOf(
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_BACK,
            Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SEEK_TO_DEFAULT_POSITION, Player.COMMAND_STOP,
        )
    }
}
