package app.luma.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.VisibleForTesting
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.luma.LumaApplication
import app.luma.MainActivity
import app.luma.PlaybackNotice
import app.luma.R
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*
import kotlinx.coroutines.guava.future
import kotlin.math.max

/**
 * The one authoritative player. Every screen, the notification, the lock screen and headset buttons
 * talk to this ExoPlayer through its MediaSession.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private val container get() = (application as LumaApplication).container
    private var restoring = true
    private var consecutiveErrors = 0
    private var countedId: String? = null

    @get:VisibleForTesting
    internal val playerForTest: Player get() = player
    @get:VisibleForTesting
    internal val isRestoring: Boolean get() = restoring

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.addListener(listener)
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(SessionCallback())
            .build()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().also { it.setSmallIcon(R.drawable.ic_stat_luma) }
        )
        scope.launch { restore() }
        scope.launch {
            while (isActive) {
                delay(5_000)
                if (player.isPlaying) save()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0 || p.playbackState == Player.STATE_ENDED) {
            save()
            stopSelf()
        }
    }

    override fun onDestroy() {
        save()
        session?.run {
            player.release()
            release()
        }
        session = null
        scope.cancel()
        super.onDestroy()
    }

    /** Puts back the last queue and position, prepared but paused. Never autoplays. */
    private suspend fun restore() {
        var restored = false
        try {
            val saved = container.repository.loadQueue() ?: return
            val tracks = container.repository.findTracks(saved.ids)
            if (tracks.isEmpty() || player.mediaItemCount > 0) return
            val idx = tracks.indexOfFirst { it.id == saved.ids.getOrNull(saved.index) }
            player.setMediaItems(tracks.map { it.toMediaItem() }, max(idx, 0), if (idx >= 0) saved.positionMs else 0L)
            player.shuffleModeEnabled = saved.shuffle
            player.repeatMode = saved.repeatMode
            player.playWhenReady = false
            player.prepare()
            restored = true
        } catch (e: Exception) {
            // A damaged saved queue must never block startup.
        } finally {
            restoring = false
            // Only a queue that came from the database is already saved; anything else must be written.
            if (restored) queueDirty = false
        }
    }

    private var saveJob: Job? = null
    private var queueDirty = true

    /** Coalesces bursts (rapid skips, scrubbing) into one write 600 ms after the last event. */
    private fun scheduleSave(queueChanged: Boolean) {
        if (queueChanged) queueDirty = true
        if (restoring) return
        saveJob?.cancel()
        saveJob = scope.launch { delay(600); save() }
    }

    private fun save() {
        if (restoring || !::player.isInitialized) return
        saveJob?.cancel()
        val idx = player.currentMediaItemIndex
        val pos = player.currentPosition.coerceAtLeast(0)
        val shuffle = player.shuffleModeEnabled
        val repeat = player.repeatMode
        val ids = if (queueDirty) List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId } else null
        queueDirty = false
        app.luma.perf.PerfTrace.hit("queue.save")
        ids?.let { repeat(it.size) { app.luma.perf.PerfTrace.hit("queue.rowsWritten") } }
        container.appScope.launch {
            runCatching {
                if (ids != null) container.repository.saveQueue(ids, idx, pos, shuffle, repeat)
                else container.repository.savePlaybackState(idx, pos, shuffle, repeat)
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(p: Player, events: Player.Events) {
            val queueChanged = events.contains(Player.EVENT_TIMELINE_CHANGED)
            when {
                // Pausing is when users leave: write immediately so the resume position is exact.
                events.contains(Player.EVENT_IS_PLAYING_CHANGED) && !p.isPlaying -> { if (queueChanged) queueDirty = true; save() }
                events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                ) -> scheduleSave(queueChanged)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { countedId = null }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) return
            consecutiveErrors = 0
            val id = player.currentMediaItem?.mediaId ?: return
            if (id != countedId) {
                countedId = id
                container.appScope.launch { runCatching { container.repository.recordPlay(id) } }
            }
        }

        /** Unreadable or missing files are skipped so the queue never stalls. */
        override fun onPlayerError(error: PlaybackException) {
            val title = player.currentMediaItem?.mediaMetadata?.title?.toString() ?: "This track"
            consecutiveErrors++
            val canSkip = player.mediaItemCount > 1 && consecutiveErrors < player.mediaItemCount
            container.playbackNotices.value = PlaybackNotice(title, skipped = canSkip)
            if (canSkip) {
                val next = if (player.hasNextMediaItem()) player.nextMediaItemIndex else 0
                player.seekToDefaultPosition(next)
                player.prepare()
            }
        }
    }

    @androidx.annotation.OptIn(markerClass = [UnstableApi::class])
    private inner class SessionCallback : MediaSession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = scope.future { resolve(mediaItems) }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val saved = container.repository.loadQueue() ?: throw UnsupportedOperationException("Nothing to resume")
            val tracks = container.repository.findTracks(saved.ids)
            if (tracks.isEmpty()) throw UnsupportedOperationException("Nothing to resume")
            val idx = tracks.indexOfFirst { it.id == saved.ids.getOrNull(saved.index) }
            MediaSession.MediaItemsWithStartPosition(tracks.map { it.toMediaItem() }, max(idx, 0), if (idx >= 0) saved.positionMs else 0L)
        }
    }

    @androidx.annotation.OptIn(markerClass = [UnstableApi::class])
    private suspend fun resolve(items: List<MediaItem>): MutableList<MediaItem> {
        val missing = items.filter { it.requestMetadata.mediaUri == null }.map { it.mediaId }
        val found = if (missing.isEmpty()) emptyMap() else container.repository.findTracks(missing).associateBy { it.id }
        return items.mapNotNull { item ->
            val uri = item.requestMetadata.mediaUri ?: found[item.mediaId]?.uri?.let(Uri::parse)
            uri?.let { item.buildUpon().setUri(it).build() }
        }.toMutableList()
    }
}
