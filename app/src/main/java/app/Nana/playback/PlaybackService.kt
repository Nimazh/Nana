package app.Nana.playback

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
import app.Nana.NanaApplication
import app.Nana.MainActivity
import app.Nana.PlaybackNotice
import app.Nana.R
import app.Nana.data.FocusMode
import app.Nana.data.NotificationAction
import app.Nana.data.Prefs
import app.Nana.diag.NanaLog
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Tracks
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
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
    private lateinit var widgets: app.Nana.widget.WidgetUpdater
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var fading: FadingPlayer
    private lateinit var guard: app.Nana.party.PartyGuardPlayer
    /** True while a Nana Party owns the player: the personal queue is neither saved nor counted in history. */
    @Volatile private var partyActive = false
    private class Personal(val items: List<MediaItem>, val index: Int, val positionMs: Long, val shuffle: Boolean, val repeat: Int)
    private var personal: Personal? = null
    private var prefs: Prefs = Prefs()
    private var likedIds: Set<String> = emptySet()
    private var noisyPausedAt = 0L
    private var gainTags: ReplayGain.Tags? = null
    private val audioManager by lazy { getSystemService(android.media.AudioManager::class.java) }
    private val container get() = (application as NanaApplication).container
    private var restoring = true
    private var consecutiveErrors = 0
    private var countedId: String? = null

    /** Everything 0.14.0 adds to playback: listening time and the audio path. */
    private lateinit var monitor: PlaybackMonitor
    @get:VisibleForTesting internal val monitorForTest: PlaybackMonitor get() = monitor

    @get:VisibleForTesting
    internal val playerForTest: Player get() = player
    /** Widget command tests connect a MediaController to this exact session (the app's single player). */
    @VisibleForTesting internal val sessionTokenForTest get() = session!!.token
    @get:VisibleForTesting
    internal val isRestoring: Boolean get() = restoring

    override fun onCreate() {
        super.onCreate()
        val policy = app.Nana.audio.OutputPolicy()
        player = ExoPlayer.Builder(this, app.Nana.audio.NanaRenderersFactory(this, policy) { f, rounded -> if (::monitor.isInitialized) monitor.onDecoded(f, rounded) })
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            // nanaparty:// items stream from a Local Party host into memory; everything else is Nana's normal source.
            .setMediaSourceFactory(
                androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                    app.Nana.party.PartyAwareDataSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(this)),
                    app.Nana.audio.AiffExtractor.Factory,
                ),
            )
            .build()
        player.addListener(listener)
        monitor = PlaybackMonitor(this, scope, container, player, policy, { partyActive }, { fading.gain })
        widgets = app.Nana.widget.WidgetUpdater(this, scope, { id -> container.repository.findTracks(listOf(id)).firstOrNull() }, { id -> id in likedIds })
        fading = FadingPlayer(player)
        container.effects.attach(player.audioSessionId)
        // Lets system and third-party equalizers attach to Nana's audio session.
        runCatching { sendBroadcast(AudioEffects.openIntent(player.audioSessionId, packageName)) }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        guard = app.Nana.party.PartyGuardPlayer(fading, container.party)
        session = MediaSession.Builder(this, guard)
            .setSessionActivity(open)
            .setCallback(SessionCallback())
            .build()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().also { it.setSmallIcon(R.drawable.ic_stat_nana) }
        )
        container.party.attach(partyBinding)
        scope.launch { restore() }
        scope.launch { container.prefs.flow.collect { applyPrefs(it) } }
        scope.launch { container.repository.likes.collect { likedIds = it.toHashSet(); updateButtons(); widgets.onPlayer(player) } }
        scope.launch { container.sleepTimer.state.collect { onSleepTimer(it) } }
        audioManager?.registerAudioDeviceCallback(deviceCallback, null)
        scope.launch {
            while (isActive) {
                delay(5_000)
                if (player.isPlaying) save()
            }
        }
        monitor.start()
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
        monitor.stop()
        container.party.detach(partyBinding)
        widgets.onStopped(player)
        audioManager?.unregisterAudioDeviceCallback(deviceCallback)
        runCatching { sendBroadcast(AudioEffects.closeIntent(player.audioSessionId, packageName)) }
        container.effects.release()
        if (::fading.isInitialized) fading.cancelFades()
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
        // During a party the player holds party items: never write them over the personal queue. The personal queue
        // was flushed when the party began, so a crash or cold start restores it (paused), not the party.
        if (restoring || !::player.isInitialized || partyActive) return
        saveJob?.cancel()
        val idx = player.currentMediaItemIndex
        val pos = player.currentPosition.coerceAtLeast(0)
        val shuffle = player.shuffleModeEnabled
        val repeat = player.repeatMode
        val ids = if (queueDirty) List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId } else null
        queueDirty = false
        app.Nana.perf.PerfTrace.hit("queue.save")
        ids?.let { repeat(it.size) { app.Nana.perf.PerfTrace.hit("queue.rowsWritten") } }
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
            // Home-screen widget: track change, play/pause, seek, queue change, metadata, errors. Throttled inside.
            if (events.containsAny(
                    Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                    Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_PLAYER_ERROR,
                    Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                )) widgets.onPlayer(p)
            when {
                // Pausing is when users leave: write immediately so the resume position is exact.
                events.contains(Player.EVENT_IS_PLAYING_CHANGED) && !p.isPlaying -> { if (queueChanged) queueDirty = true; save() }
                events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                ) -> scheduleSave(queueChanged)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { countedId = null; updateButtons() }

        override fun onAudioSessionIdChanged(audioSessionId: Int) { container.effects.attach(audioSessionId) }

        /** ReplayGain tags arrive with the selected tracks of each item. */
        override fun onTracksChanged(tracks: Tracks) {
            gainTags = replayGainTags(tracks)
            fading.gain = ReplayGain.factor(gainTags, active.playback.normalization)
            monitor.onProcessing(active, fading.gain)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                noisyPausedAt = android.os.SystemClock.elapsedRealtime()
                NanaLog.d("audio", "paused: headphones disconnected")
            }
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && container.sleepTimer.state.value?.endOfTrack == true) {
                container.sleepTimer.cancel()
                NanaLog.d("sleep", "paused at end of track")
            }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = updateButtons()
        override fun onRepeatModeChanged(repeatMode: Int) = updateButtons()

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) return
            consecutiveErrors = 0
            val id = player.currentMediaItem?.mediaId ?: return
            if (app.Nana.party.PartyIds.isParty(id)) return
            if (id != countedId) {
                countedId = id
                container.appScope.launch { runCatching { container.repository.recordPlay(id) } }
            }
        }

        /** Unreadable or missing files are skipped so the queue never stalls. */
        override fun onPlayerError(error: PlaybackException) {
            // The precise output path failed on this phone: go on with 16 bits at the same place instead of skipping the song.
            if (monitor.recoverFrom(error)) return
            if (partyActive) return // the party coordinator retries or reports; never skip through a party queue
            val title = player.currentMediaItem?.mediaMetadata?.title?.toString() ?: "This track"
            consecutiveErrors++
            NanaLog.d("player", "error ${error.errorCodeName} on $title: ${error.message}")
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
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(CMD_LIKE).add(CMD_SHUFFLE).add(CMD_REPEAT).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .setCustomLayout(buttons())
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: android.os.Bundle,
        ): ListenableFuture<SessionResult> {
            // In a party, shuffle and repeat belong to the room (one shared song); likes of party items are ignored.
            if (partyActive && customCommand.customAction != CMD_LIKE.customAction) return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            when (customCommand.customAction) {
                CMD_LIKE.customAction -> player.currentMediaItem?.mediaId?.let { id -> container.appScope.launch { container.repository.toggleLike(id) } }
                CMD_SHUFFLE.customAction -> player.shuffleModeEnabled = !player.shuffleModeEnabled
                CMD_REPEAT.customAction -> player.repeatMode = when (player.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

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

    // ---- settings ----

    /** The settings in force. Pure Audio switches processing off here, without touching what the user has saved. */
    private var active: Prefs = Prefs()
    private fun applyPrefs(saved: Prefs) {
        val old = active
        prefs = saved
        val p = AudioModes.effective(saved)
        active = p
        val pb = p.playback
        // A party uses one shared 1x timeline (the guest coordinator owns small speed corrections): personal speed,
        // pitch, silence skipping and fades are suspended and come back when the party ends.
        if (!partyActive && (player.playbackParameters.speed != pb.speed || player.playbackParameters.pitch != pb.pitch))
            player.playbackParameters = PlaybackParameters(pb.speed, pb.pitch)
        val skipSilence = pb.skipSilence && !partyActive
        if (player.skipSilenceEnabled != skipSilence) player.skipSilenceEnabled = skipSilence
        player.setHandleAudioBecomingNoisy(pb.pauseOnDisconnect)
        if (old.playback.focus != pb.focus || !focusApplied) {
            // Media3 pauses (instead of ducking) for short interruptions when content is speech-like; that is the
            // supported switch for "pause on short interruptions". Music otherwise ducks.
            val type = if (pb.focus == FocusMode.PAUSE) C.AUDIO_CONTENT_TYPE_SPEECH else C.AUDIO_CONTENT_TYPE_MUSIC
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(type).build(), true)
            focusApplied = true
        }
        fading.fadePlayPause = pb.fadePlayPause && !partyActive
        fading.fadeSkip = pb.fadeSkip && !partyActive
        fading.gain = ReplayGain.factor(gainTags, pb.normalization)
        if (old.eq != p.eq || !eqApplied) { container.effects.apply(p.eq); eqApplied = true }
        if (old.notificationActions != p.notificationActions) updateButtons()
        monitor.onPrefs(p, fading.gain)
    }
    private var focusApplied = false
    private var eqApplied = false

    @androidx.annotation.OptIn(markerClass = [UnstableApi::class])
    private fun replayGainTags(tracks: Tracks): ReplayGain.Tags? {
        val entries = ArrayList<Pair<String, String>>()
        for (g in tracks.groups) for (i in 0 until g.length) {
            val md = g.getTrackFormat(i).metadata ?: continue
            for (j in 0 until md.length()) when (val e = md.get(j)) {
                is TextInformationFrame -> e.description?.let { d -> entries += d to (e.values.firstOrNull() ?: "") }
                is InternalFrame -> entries += e.description to e.text
                is VorbisComment -> entries += e.key to e.value
            }
        }
        return if (entries.isEmpty()) null else ReplayGain.parse(entries)
    }

    // ---- Nana Party ----

    private val partyBinding = object : app.Nana.party.PartyPlayerBinding {
        override val player: Player get() = this@PlaybackService.player

        override fun beginParty() {
            if (partyActive) return
            val p = this@PlaybackService.player
            // Flush the personal queue (duplicates, index, position, shuffle, repeat) before anything changes.
            saveJob?.cancel()
            queueDirty = true
            save()
            personal = Personal(List(p.mediaItemCount) { p.getMediaItemAt(it) }, p.currentMediaItemIndex, p.currentPosition.coerceAtLeast(0), p.shuffleModeEnabled, p.repeatMode)
            partyActive = true
            // Streaming to or from other phones with the screen off needs the network awake too.
            this@PlaybackService.player.setWakeMode(C.WAKE_MODE_NETWORK)
            fading.cancelFades()
            p.pause()
            p.clearMediaItems()
            p.shuffleModeEnabled = false
            p.repeatMode = Player.REPEAT_MODE_OFF
            p.playbackParameters = PlaybackParameters.DEFAULT
            applyPrefs(prefs)
            monitor.onParty()
        }

        override fun endParty() {
            if (!partyActive) return
            val p = this@PlaybackService.player
            p.pause()
            p.clearMediaItems()
            partyActive = false
            this@PlaybackService.player.setWakeMode(C.WAKE_MODE_LOCAL)
            personal?.let { s ->
                if (s.items.isNotEmpty()) {
                    p.setMediaItems(s.items, s.index.coerceIn(0, s.items.lastIndex), s.positionMs)
                    p.shuffleModeEnabled = s.shuffle
                    p.repeatMode = s.repeat
                    p.playWhenReady = false
                    p.prepare()
                }
            }
            personal = null
            p.playbackParameters = PlaybackParameters(active.playback.speed, active.playback.pitch)
            applyPrefs(prefs)
            monitor.onParty()
            updateButtons()
        }

        override fun modeChanged() { if (::guard.isInitialized) guard.modeChanged() }
    }

    @get:VisibleForTesting internal val partyBindingForTest: app.Nana.party.PartyPlayerBinding get() = partyBinding
    @get:VisibleForTesting internal val partyActiveForTest: Boolean get() = partyActive

    // ---- sleep timer ----

    private var sleepJob: Job? = null
    private fun onSleepTimer(s: SleepState?) {
        sleepJob?.cancel()
        player.pauseAtEndOfMediaItems = s?.endOfTrack == true
        val end = s?.endsAtElapsed ?: return
        sleepJob = scope.launch {
            delay((end - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
            NanaLog.d("sleep", "timer finished")
            fading.fadeOutAndPause()
            container.sleepTimer.cancel()
        }
    }

    // ---- Bluetooth: resume after a reconnect (only after a pause caused by the disconnect, within 30 min) ----

    private val deviceCallback = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>) { monitor.onRoute() }
        override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>) {
            monitor.onRoute()
            if (!prefs.playback.resumeOnBluetooth || noisyPausedAt == 0L) return
            val bt = added.any { it.isSink && it.type in BT_TYPES }
            val recent = android.os.SystemClock.elapsedRealtime() - noisyPausedAt < 30 * 60_000L
            if (bt && recent && !player.playWhenReady && player.mediaItemCount > 0) {
                NanaLog.d("audio", "resuming: Bluetooth reconnected")
                noisyPausedAt = 0L
                fading.play()
            }
        }
    }

    // ---- notification and lock-screen buttons ----

    private fun buttons(): List<CommandButton> = prefs.notificationActions.sortedBy { it.ordinal }.map { a ->
        when (a) {
            NotificationAction.LIKE -> {
                val liked = player.currentMediaItem?.mediaId in likedIds
                CommandButton.Builder().setSessionCommand(CMD_LIKE)
                    .setIconResId(if (liked) R.drawable.ic_notif_favorite else R.drawable.ic_notif_favorite_border)
                    .setDisplayName(getString(if (liked) R.string.cd_unlike else R.string.cd_like)).build()
            }
            NotificationAction.SHUFFLE -> CommandButton.Builder().setSessionCommand(CMD_SHUFFLE)
                .setIconResId(if (player.shuffleModeEnabled) R.drawable.ic_notif_shuffle_on else R.drawable.ic_notif_shuffle)
                .setDisplayName(getString(R.string.cd_shuffle)).build()
            NotificationAction.REPEAT -> CommandButton.Builder().setSessionCommand(CMD_REPEAT)
                .setIconResId(when (player.repeatMode) { Player.REPEAT_MODE_ONE -> R.drawable.ic_notif_repeat_one; Player.REPEAT_MODE_ALL -> R.drawable.ic_notif_repeat_on; else -> R.drawable.ic_notif_repeat })
                .setDisplayName(getString(R.string.cd_repeat)).build()
        }
    }

    private fun updateButtons() { if (::player.isInitialized) session?.setCustomLayout(buttons()) }

    companion object {
        val CMD_LIKE = SessionCommand("app.Nana.LIKE", android.os.Bundle.EMPTY)
        val CMD_SHUFFLE = SessionCommand("app.Nana.SHUFFLE", android.os.Bundle.EMPTY)
        val CMD_REPEAT = SessionCommand("app.Nana.REPEAT", android.os.Bundle.EMPTY)
        private val BT_TYPES = setOf(
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26 /* BLE_HEADSET */, 27 /* BLE_SPEAKER */, 30 /* BLE_BROADCAST */,
        )
    }
}
