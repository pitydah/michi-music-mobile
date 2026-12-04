package org.michimusic.player

import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.michimusic.data.cache.HistoryEntity
import org.michimusic.core.models.Track
import org.michimusic.player.wave2.Wave2CueProgram
import org.michimusic.player.wave2.Wave2CuePersistencePolicy
import org.michimusic.player.wave2.Wave2CueQueueMutationPolicy
import org.michimusic.player.wave2.Wave2CuePlaybackCommitPolicy
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "MichiAudio"

@OptIn(UnstableApi::class)
class AudioController(
    private val context: Context,
    private val scope: CoroutineScope,
) : LocalPlaybackGateway {
    private var mediaController: MediaController? = null
    private var connectStarted = false
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()
    private val _isReady = MutableStateFlow(false)
    override val isReady: StateFlow<Boolean> = _isReady.asStateFlow()
    private var positionJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var lastRecordedTrackId: String? = null
    private var lastRecordedAt: Long = 0L
    // MI-03 consumes the same Media3 listener, without another observer.
    private val intelligenceBridge by lazy { MichiIntelligencePlaybackBridge(context, scope) }

    private var pendingQueueTracks: List<Track>? = null
    private var pendingStartIndex: Int = 0
    private var pendingAutoPlay: Boolean = false
    // Serializes asynchronous SQLite queue snapshots. An older IO completion
    // cannot overwrite a newer clear after an ephemeral CUE program starts.
    private val queueSaveEpoch = AtomicLong(0L)
    private val queueSaveMutex = Mutex()
    /** Remains set during asynchronous MediaSession acceptance of a CUE queue. */
    private var cueQueueNonDurable = false
    /** One-shot pending CUE auto-play, released only on a service-rebuilt timeline.
     * Never reused after a normal queue action, pause, or owner change.
     */
    private var pendingCueCommit: Wave2CuePlaybackCommitPolicy.Request? = null

    private fun isCueQueue(): Boolean = cueQueueNonDurable ||
        Wave2CueQueueMutationPolicy.isCueSession(_state.value.queue.map { it.id })

    private fun settleCueCommit(ctrl: MediaController) {
        val pending = pendingCueCommit ?: return
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        val count = ctrl.mediaItemCount
        val observed = if (count in 1..99) (0 until count).map { idx ->
            val item = ctrl.getMediaItemAt(idx)
            val extras = item.mediaMetadata.extras
            Wave2CuePlaybackCommitPolicy.Observed(
                Wave2CuePlaybackCommitPolicy.Clip(
                    mediaId = item.mediaId,
                    queueEntryId = extras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID).orEmpty(),
                    uri = item.localConfiguration?.uri?.toString().orEmpty(),
                    startMs = item.clippingConfiguration.startPositionMs,
                    endMs = item.clippingConfiguration.endPositionMs,
                ),
                serviceVerified = extras?.getBoolean(
                    PlaybackMediaMetadata.EXTRA_CUE_SERVICE_RESOLVED, false) == true,
            )
        } else emptyList()
        val decision = if (!owner.isLocal || owner.endpointId != "local_phone" ||
            !intent.localAllowed || intent.pending) {
            Wave2CuePlaybackCommitPolicy.Decision.REJECTED
        } else Wave2CuePlaybackCommitPolicy.evaluate(
            pending, observed, ctrl.currentMediaItemIndex, owner.revision, intent.generation,
        )
        when (decision) {
            Wave2CuePlaybackCommitPolicy.Decision.ACCEPTED -> {
                pendingCueCommit = null
                // A MediaSession resolution receipt, NOT a proof of DAC audio.
                ctrl.play()
            }
            Wave2CuePlaybackCommitPolicy.Decision.REJECTED -> {
                pendingCueCommit = null
                ctrl.pause() // never start an unverified or owner-stale CUE
                Log.w(TAG, "CUE resolution no longer matches the confirmed program")
            }
            Wave2CuePlaybackCommitPolicy.Decision.WAITING_FOR_SERVICE -> Unit
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            intelligenceBridge.onPlaying(isPlaying)
            val ctrl = mediaController
            val status = if (isPlaying) {
                PlaybackStatus.Playing
            } else {
                when (ctrl?.playbackState) {
                    Player.STATE_BUFFERING -> PlaybackStatus.Buffering
                    Player.STATE_ENDED -> PlaybackStatus.Ended
                    Player.STATE_IDLE -> ctrl.playerError?.let { PlaybackErrorMapper.mapPlaybackError(it) } ?: PlaybackStatus.Idle
                    else -> PlaybackStatus.Paused
                }
            }
            _state.value = _state.value.copy(
                isPlaying = isPlaying,
                playbackStatus = status,
            )
            if (isPlaying) startPositionUpdates() else stopPositionUpdates()
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            val ctrl = mediaController ?: return
            reconcileQueueFromController(ctrl)
            settleCueCommit(ctrl)
        }

        // A seek within the same media item can fake an end-of-song listen.
        // The existing Media3 listener invalidates that evidence without new polling.
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK &&
                oldPosition.mediaItemIndex == newPosition.mediaItemIndex &&
                oldPosition.mediaItem?.mediaId == newPosition.mediaItem?.mediaId
            ) intelligenceBridge.onSeekWithinTrack()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val ctrl = mediaController ?: return
            reconcileQueueFromController(ctrl)
            val queue = _state.value.queue
            val index = ctrl.currentMediaItemIndex
            val track = if (index in queue.indices) queue[index] else {
                mediaItem?.mediaId?.let { LibraryProvider.extractSongId(it) }?.let { id ->
                    queue.find { it.id == id }
                }
            }
            // CUE clips are ephemeral projections, not new physical library rows.
            // Never accumulate MI listening evidence under a virtual track ID.
            val isCueVirtual = track?.let { Wave2CueProgram.isCueMediaId(it.id) } == true
            val physicalListeningTrack = if (isCueVirtual) null else track
            intelligenceBridge.onTransition(
                if (isCueVirtual) null else mediaItem?.mediaId,
                physicalListeningTrack, queue, index, reason, ctrl.isPlaying,
            )
            if (track != null) {
                _state.value = _state.value.copy(
                    currentTrack = track,
                    queueIndex = if (index >= 0) index else queue.indexOf(track),
                    position = 0L,
                )
                if (!Wave2CueProgram.isCueMediaId(track.id)) recordPlayback(track)
            } else if (mediaItem == null && ctrl.mediaItemCount == 0) {
                _state.value = _state.value.copy(
                    currentTrack = null,
                    queueIndex = -1,
                    position = 0L,
                    isPlaying = false,
                    playbackStatus = PlaybackStatus.Idle,
                )
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ctrl = mediaController ?: return
            if (playbackState == Player.STATE_ENDED) intelligenceBridge.onEnded()
            val isPlaying = ctrl.isPlaying
            val status = when (playbackState) {
                Player.STATE_IDLE -> {
                    val err = ctrl.playerError?.let { PlaybackErrorMapper.mapPlaybackError(it) }
                    err ?: PlaybackStatus.Idle
                }
                Player.STATE_BUFFERING -> PlaybackStatus.Buffering
                Player.STATE_READY -> if (isPlaying) PlaybackStatus.Playing else PlaybackStatus.Paused
                Player.STATE_ENDED -> PlaybackStatus.Ended
                else -> PlaybackStatus.Idle
            }
            _state.value = _state.value.copy(
                playbackStatus = status,
                isPlaying = isPlaying,
                duration = if (playbackState == Player.STATE_READY) ctrl.duration.coerceAtLeast(0L) else _state.value.duration,
            )
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            pendingCueCommit = null
            intelligenceBridge.onError()
            val mapped = PlaybackErrorMapper.mapPlaybackError(error)
            _state.value = _state.value.copy(
                isPlaying = false,
                playbackStatus = mapped,
                lastError = mapped,
            )
            stopPositionUpdates()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _state.value = _state.value.copy(repeatMode = repeatMode)
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _state.value = _state.value.copy(shuffleMode = shuffleModeEnabled)
        }
    }

    init {
        Log.d(TAG, "AudioController created")
    }

    fun ensureConnected() {
        if (mediaController != null) return
        if (connectStarted) {
            Log.d(TAG, "ensureConnected ignored: already started")
            return
        }
        Log.d(TAG, "ensureConnected called")
        connectStarted = true
        val sessionToken = SessionToken(
            context,
            ComponentName(context, MichiPlaybackService::class.java),
        )
        val future = MediaController.Builder(context, sessionToken).buildAsync()
        future.addListener({
            try {
                val controller = future.get()
                mediaController = controller
                controller.addListener(listener)
                _isReady.value = true
                Log.d(TAG, "MediaController ready")
                executePendingPlayQueue()
                executePendingCommands()
            } catch (_: Exception) {
                _isReady.value = false
            }
        }, MoreExecutors.directExecutor())
    }

    private fun startPositionUpdates() {
        stopPositionUpdates()
        positionJob = scope.launch {
            while (isActive) {
                mediaController?.let { ctrl ->
                    _state.value = _state.value.copy(position = ctrl.currentPosition)
                }
                delay(250)
            }
        }
    }

    private fun stopPositionUpdates() {
        positionJob?.cancel()
        positionJob = null
    }

    override fun play() {
        ensureConnected()
        if (pendingCueCommit != null) return // do not bypass MediaSession validation
        Log.d(TAG, "play requested")
        mediaController?.play()
    }

    /** Only a direct Michi UI gesture may request recovery from USB hot-unplug.
     * True means MediaController accepted a local play request, not that AudioTrack
     * confirmed an audible route. All physical observations remain separate.
     */
    override fun playFromUserGesture(): Boolean {
        ensureConnected()
        val ctrl = mediaController ?: return false
        if (pendingCueCommit != null) return false
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        if (!owner.isLocal || owner.endpointId != "local_phone" || ctrl.mediaItemCount <= 0 ||
            !intent.localAllowed || intent.pending) {
            return false
        }
        val manager = PlayerDependencies.usbDacManager
        // Do not consume the USB latch in this client. MediaSession owns the whole transaction.
        val recoveryPending = manager?.isRecoveryRequired == true
        return try {
            // Only this dedicated UI path proves an in-app human gesture to MediaSession.
            Wave2InAppManualPlayLease.arm(android.os.SystemClock.elapsedRealtime())
            ctrl.play()
            // Media3 may remain IDLE after AudioTrack error even when
            // playWhenReady was already true (no fresh callback to prepare).
            // This is only reached after explicit user gesture and safe-route gate.
            if (!recoveryPending && !Wave2UsbExclusiveUiControls.hasPendingAuthorizedResume() && ctrl.playWhenReady &&
                UsbHotplugResumePolicy.needsPrepare(ctrl.playbackState, ctrl.mediaItemCount)) {
                ctrl.prepare()
            }
            // An explicit Play can synchronously trigger a remote handoff or
            // invalidate the queue. Do not report it as accepted after revocation.
            val after = PlayerDependencies.outputAuthority.value
            if (after != owner ||
                !org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(intent.generation)) {
                ctrl.pause()
                if (manager?.recoveredSpeakerDeviceId != null) manager.failSpeakerRecovery()
                false
            } else true
        } catch (error: RuntimeException) {
            Wave2InAppManualPlayLease.invalidate()
            // A synchronous rejection cannot be reported as an accepted play request.
            if (manager?.recoveredSpeakerDeviceId != null) manager.failSpeakerRecovery()
            Log.w(TAG, "Play no aceptado por MediaController", error)
            false
        }
    }

    /** UI toggle uses current MediaController intent, not a delayed isPlaying snapshot. */
    fun shouldPauseForUserToggle(): Boolean {
        // A second tap while rebuilding is Pause/cancel, never another Play.
        if (Wave2UsbExclusiveUiControls.hasPendingAuthorizedResume()) return true
        val ctrl = mediaController ?: return _state.value.isPlaying
        val playbackState = ctrl.playbackState
        return Wave2UserTogglePolicy.shouldPause(
            ctrl.isPlaying, ctrl.playWhenReady, playbackState == Player.STATE_BUFFERING,
            playbackState == Player.STATE_READY,
            PlayerDependencies.usbDacManager?.isRecoveryRequired == true,
            Wave2ManualStallUiHint.hasFreshTicket(android.os.SystemClock.elapsedRealtime()),
        )
    }

    override fun pause() {
        pendingCueCommit = null // explicit user pause cancels deferred CUE auto-play
        Wave2InAppManualPlayLease.invalidate()
        ensureConnected()
        Log.d(TAG, "pause requested")
        mediaController?.pause()
    }

    override fun seekTo(position: Long) {
        ensureConnected()
        // Fail closed before issuing any programmatic same-track seek.
        intelligenceBridge.onSeekWithinTrack()
        mediaController?.seekTo(position)
        _state.value = _state.value.copy(position = position)
    }

    override fun skipNext() {
        ensureConnected()
        Log.d(TAG, "skipNext requested")
        intelligenceBridge.markExplicitSkip()
        mediaController?.seekToNextMediaItem()
    }

    override fun skipPrevious() {
        ensureConnected()
        intelligenceBridge.markExplicitSkip()
        mediaController?.seekToPreviousMediaItem()
    }

    override fun skipToQueueIndex(index: Int) {
        ensureConnected()
        if (index in _state.value.queue.indices) {
            intelligenceBridge.markExplicitSkip()
            mediaController?.seekTo(index, 0L)
            _state.value = _state.value.copy(
                currentTrack = _state.value.queue[index],
                queueIndex = index,
                position = 0L,
            )
        }
    }

    override fun setRepeatMode(mode: Int) {
        ensureConnected()
        mediaController?.repeatMode = mode
    }

    override fun setShuffleMode(enabled: Boolean) {
        if (isCueQueue()) return // preserve the user-confirmed CUE track order
        ensureConnected()
        mediaController?.shuffleModeEnabled = enabled
    }

    override fun cycleRepeatMode() {
        val current = _state.value.repeatMode
        val next = when (current) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        setRepeatMode(next)
    }

    override fun toggleShuffle() {
        if (isCueQueue()) return
        ensureConnected()
        mediaController?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }

    override fun setSleepTimer(durationMs: Long) {
        sleepTimerJob?.cancel()
        if (durationMs <= 0L) {
            _state.value = _state.value.copy(sleepTimerRemainingMs = 0L)
            sleepTimerJob = null
            return
        }

        val endsAt = System.currentTimeMillis() + durationMs
        _state.value = _state.value.copy(sleepTimerRemainingMs = durationMs)
        sleepTimerJob = scope.launch {
            while (isActive) {
                val remaining = (endsAt - System.currentTimeMillis()).coerceAtLeast(0L)
                _state.value = _state.value.copy(sleepTimerRemainingMs = remaining)
                if (remaining <= 0L) {
                    pause()
                    sleepTimerJob = null
                    break
                }
                delay(1_000)
            }
        }
    }

    override fun cancelSleepTimer() {
        setSleepTimer(0L)
    }

    override fun playQueue(tracks: List<Track>, startIndex: Int) {
        pendingCueCommit = null
        cueQueueNonDurable = false // explicit normal queue supersedes a virtual program
        val sleepTimerRemainingMs = _state.value.sleepTimerRemainingMs
        val startTrack = tracks.getOrNull(startIndex)
        Log.d(TAG, "playQueue requested")
        if (mediaController == null) {
            Log.d(TAG, "playQueue deferred: MediaController not ready")
            pendingQueueTracks = tracks
            pendingStartIndex = startIndex
            pendingAutoPlay = true
            _state.value = PlayerState(
                currentTrack = startTrack,
                queue = tracks,
                queueIndex = startIndex,
                isPlaying = false,
                playbackStatus = PlaybackStatus.Preparing,
                duration = startTrack?.duration ?: 0L,
                sleepTimerRemainingMs = sleepTimerRemainingMs,
            )
            ensureConnected()
            return
        }
        executePlayQueue(tracks, startIndex, autoPlay = true, sleepTimerRemainingMs, startTrack)
    }

    /**
     * First working CUE entry point on the app's actual MediaController.
     * A caller must supply exact, already authorized LOCAL library rows.
     * Failures leave the existing session queue untouched; no deferred queue
     * commands, remote handoffs, automatic permissions or storage scans.
     * CUE discovery / SAF UI remains deliberately separate.
     */
    fun playCueProgram(
        cueText: String,
        verifiedLocalFiles: Map<String, Track>,
        startIndex: Int = 0,
    ): Boolean {
        val ctrl = mediaController ?: return false
        val projected = Wave2CueSessionFactory.project(
            cueText, verifiedLocalFiles, startIndex,
        ) ?: return false
        val before = _state.value
        val authority = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        if (!authority.isLocal || authority.endpointId != "local_phone" ||
            !intent.localAllowed || intent.pending) return false
        // This pending ticket is installed BEFORE setMediaItems can callback.
        // The original unverified client projection must never be auto-played.
        pendingCueCommit = Wave2CuePlaybackCommitPolicy.Request(
            clips = projected.items.mapIndexed { index, item ->
                Wave2CuePlaybackCommitPolicy.Clip(
                    mediaId = item.mediaId,
                    queueEntryId = projected.entries[index].entryId,
                    uri = item.localConfiguration?.uri?.toString().orEmpty(),
                    startMs = item.clippingConfiguration.startPositionMs,
                    endMs = item.clippingConfiguration.endPositionMs,
                )
            },
            startIndex = startIndex,
            outputRevision = authority.revision,
            intentGeneration = intent.generation,
        )
        cueQueueNonDurable = true
        // Publish the exact queue entries BEFORE Media3 can synchronously
        // callback onTimelineChanged. Otherwise reconciliation sees the old
        // queue, fabricates placeholder rows and saves virtual IDs to SQLite.
        _state.value = PlayerState(
            currentTrack = projected.tracks[startIndex],
            queue = projected.tracks,
            queueEntries = projected.entries,
            queueIndex = startIndex,
            isPlaying = false,
            playbackStatus = PlaybackStatus.Preparing,
            duration = projected.tracks[startIndex].duration,
            repeatMode = before.repeatMode,
            shuffleMode = before.shuffleMode,
            sleepTimerRemainingMs = before.sleepTimerRemainingMs,
        )
        // The MediaSession callback revalidates each clip against a physical
        // library row. Dispatch rejection is asynchronous, NOT proof of playback.
        try {
            ctrl.setMediaItems(projected.items, startIndex, 0L)
        } catch (failure: RuntimeException) {
            pendingCueCommit = null
            _state.value = before
            cueQueueNonDurable = Wave2CuePersistencePolicy.containsTransientId(before.queue.map { it.id })
            Log.w(TAG, "CUE queue dispatch was rejected synchronously", failure)
            return false
        }
        // A virtual queue is transient: actively invalidate the former saved
        // playlist even when no onTimelineChanged callback is emitted.
        saveCurrentQueueToDb()
        // Do NOT invoke ctrl.play() here: MediaSession resolution is asynchronous.
        // settleCueCommit() releases play after the service-rebuilt full timeline.
        return true
    }

    private fun executePendingPlayQueue() {
        pendingQueueTracks?.let { tracks ->
            Log.d(TAG, "Executing deferred playQueue")
            executePlayQueue(tracks, pendingStartIndex, pendingAutoPlay, 0L, tracks.getOrNull(pendingStartIndex))
            pendingQueueTracks = null
        }
    }

    private fun executePlayQueue(
        tracks: List<Track>,
        startIndex: Int,
        autoPlay: Boolean,
        sleepTimerRemainingMs: Long,
        startTrack: Track?,
    ) {
        val entries = tracks.mapIndexed { idx, t ->
            org.michimusic.core.models.QueueEntry(
                entryId = java.util.UUID.randomUUID().toString(),
                canonicalTrackId = t.id,
                track = t,
                position = idx,
            )
        }
        val mediaItems = tracks.mapIndexed { index, track ->
            MediaItem.Builder()
                .setMediaId(LibraryProvider.buildSongId(track.id))
                .setUri(track.filepath)
                .setMediaMetadata(PlaybackMediaMetadata.build(track, queueEntryId = entries[index].entryId))
                .build()
        }
        mediaController?.setMediaItems(mediaItems, startIndex, 0L)
        _state.value = PlayerState(
            currentTrack = startTrack,
            queue = tracks,
            queueEntries = entries,
            queueIndex = startIndex,
            isPlaying = false,
            playbackStatus = PlaybackStatus.Preparing,
            duration = startTrack?.duration ?: 0L,
            sleepTimerRemainingMs = sleepTimerRemainingMs,
        )
        startTrack?.let(::recordPlayback)
        saveCurrentQueueToDb()
        if (autoPlay) mediaController?.play()
    }

    private fun reconcileQueueFromController(ctrl: MediaController) {
        val count = ctrl.mediaItemCount
        if (count == 0) {
            if (_state.value.queue.isNotEmpty()) {
                _state.value = _state.value.copy(queue = emptyList(), queueEntries = emptyList(), queueIndex = -1)
                saveCurrentQueueToDb()
            }
            return
        }
        // Reconcile by the MediaItem's immutable occurrence token FIRST. ID-only
        // matching folds repeated tracks (including distinct library owners) into
        // the first queue row. Media3 carries the token during reorder/gapless.
        val old = _state.value
        val remaining = old.queueEntries.toMutableList()
        val reconciled = mutableListOf<Track>()
        val reconciledEntries = mutableListOf<org.michimusic.core.models.QueueEntry>()
        var modified = false
        for (i in 0 until count) {
            val item = ctrl.getMediaItemAt(i)
            val songId = LibraryProvider.extractSongId(item.mediaId) ?: item.mediaId
            val metadata = item.mediaMetadata.extras
            val sourceId = metadata?.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID)
            val token = SignalTruthQueueEntryPolicy.verifiedEntryId(
                songId, metadata?.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID),
                sourceId, metadata?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID),
            )
            // Untagged legacy items can be displayed, but never inherit PCM.
            val matchIndex = SignalTruthQueueEntryPolicy.findRow(
                remaining, songId, sourceId, token,
                { it.entryId }, { it.canonicalTrackId }, { it.track.sourceId },
            )
            val matched = matchIndex.takeIf { it >= 0 }?.let { remaining.removeAt(it) }
            val track = matched?.track ?: Track(
                id = songId,
                title = item.mediaMetadata.title?.toString() ?: "",
                artist = item.mediaMetadata.artist?.toString() ?: "",
                album = item.mediaMetadata.albumTitle?.toString() ?: "",
                filepath = item.localConfiguration?.uri?.toString() ?: "",
                duration = 0L,
                sourceId = sourceId ?: "",
            ).also { modified = true }
            reconciled += track
            reconciledEntries += (matched ?: org.michimusic.core.models.QueueEntry(
                entryId = token ?: java.util.UUID.randomUUID().toString(),
                canonicalTrackId = track.id, track = track, position = i,
            )).copy(position = i)
        }
        val rowOrderChanged = reconciledEntries.map { it.entryId } != old.queueEntries.map { it.entryId }
        if (modified || reconciled != old.queue || rowOrderChanged) {
            val activeIndex = ctrl.currentMediaItemIndex
            _state.value = old.copy(
                queue = reconciled,
                queueEntries = reconciledEntries,
                queueIndex = activeIndex,
                currentTrack = reconciled.getOrNull(activeIndex) ?: old.currentTrack,
            )
            saveCurrentQueueToDb()
        }
    }

    private sealed interface PendingQueueCommand {
        data class Add(val track: Track) : PendingQueueCommand
        data class PlayNext(val track: Track) : PendingQueueCommand
        data class Move(val trackId: String, val toIndex: Int, val fromIndex: Int = -1) : PendingQueueCommand
        data class Remove(val trackId: String, val index: Int = -1) : PendingQueueCommand
    }
    private val pendingCommands = mutableListOf<PendingQueueCommand>()

    private fun executePendingCommands() {
        val ctrl = mediaController ?: return
        if (pendingCommands.isEmpty()) return
        val commands = pendingCommands.toList()
        pendingCommands.clear()
        commands.forEach { cmd ->
            when (cmd) {
                is PendingQueueCommand.Add -> addToQueue(cmd.track)
                is PendingQueueCommand.PlayNext -> playNext(cmd.track)
                is PendingQueueCommand.Move -> {
                    val queue = _state.value.queue
                    val resolvedIndex = if (cmd.fromIndex in queue.indices && queue[cmd.fromIndex].id == cmd.trackId) {
                        cmd.fromIndex
                    } else {
                        queue.indexOfFirst { it.id == cmd.trackId }
                    }
                    if (resolvedIndex >= 0) {
                        moveQueueItem(resolvedIndex, cmd.toIndex)
                    }
                }
                is PendingQueueCommand.Remove -> {
                    val queue = _state.value.queue
                    val resolvedIndex = if (cmd.index in queue.indices && queue[cmd.index].id == cmd.trackId) {
                        cmd.index
                    } else {
                        queue.indexOfFirst { it.id == cmd.trackId }
                    }
                    if (resolvedIndex >= 0) {
                        removeFromQueue(resolvedIndex)
                    }
                }
            }
        }
    }

    override fun addToQueue(track: Track) {
        if (isCueQueue()) return
        val ctrl = mediaController
        if (ctrl == null) {
            pendingCommands.add(PendingQueueCommand.Add(track))
            ensureConnected()
            return
        }
        val newQueue = _state.value.queue + track
        val newEntries = _state.value.queueEntries + org.michimusic.core.models.QueueEntry(
            entryId = java.util.UUID.randomUUID().toString(),
            canonicalTrackId = track.id,
            track = track,
            position = newQueue.size - 1,
        )
        ctrl.addMediaItem(
            MediaItem.Builder()
                .setMediaId(LibraryProvider.buildSongId(track.id))
                .setUri(track.filepath)
                .setMediaMetadata(PlaybackMediaMetadata.build(track, queueEntryId = newEntries.last().entryId))
                .build(),
        )
        _state.value = _state.value.copy(queue = newQueue, queueEntries = newEntries)
        saveCurrentQueueToDb()
    }

    override fun playNext(track: Track) {
        if (isCueQueue()) return
        val ctrl = mediaController
        if (ctrl == null) {
            pendingCommands.add(PendingQueueCommand.PlayNext(track))
            ensureConnected()
            return
        }
        val currentQueue = _state.value.queue.toMutableList()
        val currentEntries = _state.value.queueEntries.toMutableList()
        val insertIndex = (ctrl.currentMediaItemIndex + 1).coerceIn(0, currentQueue.size)
        currentQueue.add(insertIndex, track)
        currentEntries.add(
            insertIndex,
            org.michimusic.core.models.QueueEntry(
                entryId = java.util.UUID.randomUUID().toString(),
                canonicalTrackId = track.id,
                track = track,
                position = insertIndex,
            ),
        )
        val reindexedEntries = currentEntries.mapIndexed { idx, e -> e.copy(position = idx) }
        ctrl.addMediaItem(
            insertIndex,
            MediaItem.Builder()
                .setMediaId(LibraryProvider.buildSongId(track.id))
                .setUri(track.filepath)
                .setMediaMetadata(PlaybackMediaMetadata.build(track, queueEntryId = currentEntries[insertIndex].entryId))
                .build(),
        )
        _state.value = _state.value.copy(queue = currentQueue, queueEntries = reindexedEntries)
        saveCurrentQueueToDb()
    }

    override fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        if (isCueQueue()) return
        val ctrl = mediaController
        if (ctrl == null) {
            val trackId = _state.value.queue.getOrNull(fromIndex)?.id
            if (trackId != null) {
                pendingCommands.add(PendingQueueCommand.Move(trackId, toIndex, fromIndex = fromIndex))
            }
            ensureConnected()
            return
        }
        val currentQueue = _state.value.queue.toMutableList()
        val currentEntries = _state.value.queueEntries.toMutableList()
        if (fromIndex in currentQueue.indices && toIndex in currentQueue.indices && fromIndex != toIndex) {
            val item = currentQueue.removeAt(fromIndex)
            currentQueue.add(toIndex, item)
            val entry = if (fromIndex in currentEntries.indices) {
                currentEntries.removeAt(fromIndex)
            } else {
                org.michimusic.core.models.QueueEntry(canonicalTrackId = item.id, track = item, position = toIndex)
            }
            currentEntries.add(toIndex.coerceIn(0, currentEntries.size), entry)
            val reindexedEntries = currentEntries.mapIndexed { idx, e -> e.copy(position = idx) }
            ctrl.moveMediaItem(fromIndex, toIndex)
            val activeIndex = ctrl.currentMediaItemIndex
            _state.value = _state.value.copy(queue = currentQueue, queueEntries = reindexedEntries, queueIndex = activeIndex)
            saveCurrentQueueToDb()
        }
    }

    override fun removeFromQueue(index: Int) {
        if (isCueQueue()) return
        val ctrl = mediaController
        if (ctrl == null) {
            val trackId = _state.value.queue.getOrNull(index)?.id
            if (trackId != null) {
                pendingCommands.add(PendingQueueCommand.Remove(trackId, index = index))
            }
            ensureConnected()
            return
        }
        val newQueue = _state.value.queue.toMutableList()
        val newEntries = _state.value.queueEntries.toMutableList()
        if (index in newQueue.indices) {
            newQueue.removeAt(index)
            if (index in newEntries.indices) {
                newEntries.removeAt(index)
            }
            val reindexedEntries = newEntries.mapIndexed { idx, e -> e.copy(position = idx) }
            ctrl.removeMediaItem(index)
            val activeIndex = ctrl.currentMediaItemIndex
            _state.value = _state.value.copy(queue = newQueue, queueEntries = reindexedEntries, queueIndex = activeIndex)
            saveCurrentQueueToDb()
        }
    }

    override fun clearQueue() {
        pendingCueCommit = null
        ensureConnected()
        Log.d(TAG, "clearQueue requested")
        pendingQueueTracks = null
        mediaController?.stop()
        mediaController?.clearMediaItems()
        cancelSleepTimer()
        cueQueueNonDurable = false
        _state.value = PlayerState()
        saveCurrentQueueToDb()
    }

    fun restoreQueue(
        tracks: List<Track>,
        startIndex: Int,
        positionMs: Long,
        repeatMode: Int,
        shuffleMode: Boolean,
        entryIds: List<String> = emptyList(),
        locationIds: List<String?> = emptyList(),
    ) {
        if (tracks.isEmpty()) return
        // A legacy build might have stored virtual CUE rows in SQLite. Never
        // turn those rows into apparently physical tracks after a cold start.
        if (Wave2CuePersistencePolicy.containsTransientId(tracks.map { it.id })) {
            saveCurrentQueueToDb() // clears the stale record on an empty startup queue
            return
        }
        pendingCueCommit = null
        cueQueueNonDurable = false // restored physical row queue is durable
        val entries = tracks.mapIndexed { idx, t ->
            val persistedEntryId = entryIds.getOrNull(idx)?.takeIf { it.isNotBlank() }
            val persistedLocationId = locationIds.getOrNull(idx)?.takeIf { it.isNotBlank() }
            org.michimusic.core.models.QueueEntry(
                entryId = persistedEntryId ?: java.util.UUID.randomUUID().toString(),
                canonicalTrackId = t.id,
                track = t,
                position = idx,
                locationId = persistedLocationId,
            )
        }
        _state.value = _state.value.copy(
            queue = tracks,
            queueEntries = entries,
            queueIndex = startIndex,
            currentTrack = tracks.getOrNull(startIndex),
            position = positionMs,
            repeatMode = repeatMode,
            shuffleMode = shuffleMode,
        )
    }

    fun release() {
        pendingCueCommit = null
        intelligenceBridge.release()
        stopPositionUpdates()
        cancelSleepTimer()
        mediaController?.release()
        mediaController = null
        connectStarted = false
        pendingQueueTracks = null
    }

    private fun saveCurrentQueueToDb() {
        val appDao = PlayerDependencies.appDao ?: return
        val s = _state.value
        val saveEpoch = queueSaveEpoch.incrementAndGet()
        val transient = cueQueueNonDurable ||
            Wave2CuePersistencePolicy.containsTransientId(s.queue.map { it.id })
        // No persistent reconstruction of a sliced physical file is possible.
        // Clear ALL queue columns atomically if any virtual CUE row is present.
        val record = org.michimusic.data.cache.QueueEntity(
            trackIds = if (transient) "" else s.queue.joinToString(",") { it.id },
            startIndex = if (transient) 0 else s.queueIndex.coerceAtLeast(0),
            positionMs = if (transient) 0L else s.position,
            repeatMode = if (transient) 0 else s.repeatMode,
            shuffleMode = if (transient) false else s.shuffleMode,
            entryIds = if (transient) "" else s.queueEntries.joinToString(",") { it.entryId },
            locationIds = if (transient) "" else s.queueEntries.joinToString(",") { it.locationId ?: "" },
        )
        scope.launch {
            withContext(Dispatchers.IO) {
                queueSaveMutex.withLock {
                    if (saveEpoch != queueSaveEpoch.get()) return@withLock
                    appDao.saveQueue(record)
                }
            }
        }
    }

    private fun recordPlayback(track: Track) {
        val appDao = PlayerDependencies.appDao ?: return
        val now = System.currentTimeMillis()
        if (lastRecordedTrackId == track.id && now - lastRecordedAt < 2_500L) return
        lastRecordedTrackId = track.id
        lastRecordedAt = now
        scope.launch {
            withContext(Dispatchers.IO) {
                val historyEnabled = appDao.getSetting("listening_history_enabled") != "false"
                if (!historyEnabled) return@withContext
                val playedAt = now
                appDao.insertHistory(HistoryEntity(trackId = track.id, playedAt = playedAt))
                appDao.incrementPlayCount(track.id, playedAt)
                appDao.trimHistory()
            }
        }
    }
}
