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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.michimusic.core.models.Track
import org.michimusic.player.wave2.Wave2CuePersistencePolicy
import org.michimusic.player.wave2.Wave2CuePlaybackCommitPolicy
import org.michimusic.player.wave2.Wave2CueProgram
import org.michimusic.player.wave2.Wave2CueQueueMutationPolicy
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "MichiAudio"

@OptIn(UnstableApi::class)
enum class HandoffRecoveryState {
    DISPATCHED, REJECTED, REVOKED, CANCELLED, FAILED, UNKNOWN,
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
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
    // MI-03 consumes the same Media3 listener, without another observer.
    private val intelligenceBridge by lazy { MichiIntelligencePlaybackBridge(context, scope) }

    private val selectionEpoch = UI9QueueRequestEpoch()
    private val resumeFence = UI9ResumeFence()
    private var selectionJob: Job? = null
    private var selectionFeedbackJob: Job? = null
    private var pendingSelection: Long? = null
    private var selectionServiceStamp: Pair<UI9LocalQueueCommit, Long>? = null
    private val _selectionPending = MutableStateFlow(false)
    val selectionPending: StateFlow<Boolean> = _selectionPending.asStateFlow()
    private var selectionEntries: List<org.michimusic.core.models.QueueEntry> = emptyList()
    private var preparedHandoffToken: String? = null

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
            val ctrl = mediaController ?: return
            reconcileQueueFromController(ctrl)
            val observed = _state.value.isPlaying
            intelligenceBridge.onPlaying(observed)
            if (observed) startPositionUpdates() else stopPositionUpdates()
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
            mediaController?.let(::reconcileQueueFromController)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val ctrl = mediaController ?: return
            reconcileQueueFromController(ctrl)
            if (isCueQueue()) {
                val queue = _state.value.queue
                val index = ctrl.currentMediaItemIndex
                val track = queue.getOrNull(index)
                // CUE clips are ephemeral projections, not new physical library rows.
                // Never accumulate MI listening evidence under a virtual track ID.
                val isCueVirtual = track?.let { Wave2CueProgram.isCueMediaId(it.id) } == true
                intelligenceBridge.onTransition(
                    if (isCueVirtual) null else mediaItem?.mediaId,
                    if (isCueVirtual) null else track, queue, index, reason, ctrl.isPlaying,
                )
                if (track != null) {
                    _state.value = _state.value.copy(currentTrack = track, queueIndex = index, position = 0L)
                }
                return
            }
            val snapshot = _state.value
            val index = snapshot.queueIndex
            val entry = snapshot.queueEntries.getOrNull(index)
            if (mediaItem != null && (entry == null || !ui9EntryMatches(entry, mediaItem))) return
            if (mediaItem == null && entry != null) return
            intelligenceBridge.onTransition(mediaItem?.mediaId, entry?.track, snapshot.queue, index, reason, snapshot.isPlaying)
            if (mediaItem == null && snapshot.queue.isEmpty()) {
                stopPositionUpdates()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ctrl = mediaController ?: return
            reconcileQueueFromController(ctrl)
            if (isCueQueue()) {
                val status = when (playbackState) {
                    Player.STATE_IDLE -> ctrl.playerError?.let { PlaybackErrorMapper.mapPlaybackError(it) } ?: PlaybackStatus.Idle
                    Player.STATE_BUFFERING -> PlaybackStatus.Buffering
                    Player.STATE_READY -> if (ctrl.isPlaying) PlaybackStatus.Playing else PlaybackStatus.Paused
                    Player.STATE_ENDED -> PlaybackStatus.Ended
                    else -> PlaybackStatus.Idle
                }
                _state.value = _state.value.copy(
                    playbackStatus = status,
                    isPlaying = ctrl.isPlaying,
                    duration = if (playbackState == Player.STATE_READY) ctrl.duration.coerceAtLeast(0L) else _state.value.duration,
                )
            }
            if (playbackState == Player.STATE_ENDED && _state.value.playbackStatus == PlaybackStatus.Ended) intelligenceBridge.onEnded()
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            pendingCueCommit = null
            val ctrl = mediaController ?: return
            reconcileQueueFromController(ctrl)
            val mapped = PlaybackErrorMapper.mapPlaybackError(error)
            _state.value = _state.value.copy(
                isPlaying = false,
                playbackStatus = mapped,
                lastError = mapped,
            )
            intelligenceBridge.onError()
            stopPositionUpdates()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            mediaController?.let(::reconcileQueueFromController)
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            mediaController?.let(::reconcileQueueFromController)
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
                reconcileQueueFromController(controller)
                if (_state.value.isPlaying) startPositionUpdates()
            } catch (_: Exception) {
                _isReady.value = false
            }
        }, MoreExecutors.directExecutor())
    }

    private fun startPositionUpdates() {
        stopPositionUpdates()
        positionJob = scope.launch(Dispatchers.Main.immediate) {
            while (isActive) {
                mediaController?.let { ctrl ->
                    val snapshot = _state.value
                    val entry = snapshot.queueEntries.getOrNull(snapshot.queueIndex)
                    val position = entry?.let { UI9LocalQueueTransport.position(it, snapshot.queueIndex, snapshot.queueEntries.size) }
                    if (position != null) _state.value = snapshot.copy(position = position)
                    else reconcileQueueFromController(ctrl)
                }
                delay(250)
            }
        }
    }

    private fun stopPositionUpdates() {
        positionJob?.cancel()
        positionJob = null
    }

    private val ui9PlayIntentFence = UI9PlayIntentFence()

    override fun play() {
        ui9PlayIntentFence.explicit()
        if (pendingSelection != null || !resumeFence.allowed || pendingCueCommit != null) return
        ensureConnected()
        Log.d(TAG, "play requested")
        val ctrl = mediaController ?: return
        resumeObserved(ctrl, PlayCommandOrigin.IN_APP_UI_BUTTON) { true }
    }

    /** Resume without claiming a human gesture; sensitive recovery remains locked. */
    fun resumeAutomatically(): Boolean {
        if (pendingSelection != null || !resumeFence.allowed || pendingCueCommit != null) return false
        ensureConnected()
        val ctrl = mediaController ?: return false
        return resumeObserved(ctrl, PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK) { true }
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

    /** Receiver resume must not report dispatch when the verified queue fence refused it. */
    fun resumeVerifiedOutput(expectedOccurrence: String? = null): Boolean =
        resumeVerifiedOutput(expectedOccurrence) { true }

    fun resumeVerifiedOutput(expectedOccurrence: String?, current: () -> Boolean): Boolean {
        if (pendingSelection != null || !resumeFence.allowed || !current()) return false
        ensureConnected()
        val ctrl = mediaController ?: return false
        return resumeObserved(ctrl, PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK) {
            current() && (expectedOccurrence == null ||
                _state.value.let { it.queueEntries.getOrNull(it.queueIndex)?.entryId } == expectedOccurrence)
        }
    }

    /** Capture authority AFTER the temporary pause. A second pause, external
     * seek, replacement or service restart must revoke the automatic resume. */
    fun capturePausedOutputResume(expectedOccurrence: String?): (() -> Boolean)? {
        if (expectedOccurrence.isNullOrBlank() || verifiedPlayWhenReady(expectedOccurrence) != false) return null
        val stamp = UI9LocalQueueTransport.selectionStamp() ?: return null
        val owner = UI9OutputResumeGuard(stamp.first, stamp.second, expectedOccurrence)
        return {
            val live = UI9LocalQueueTransport.selectionStamp()
            val state = _state.value
            pendingSelection == null && owner.current(live?.first, live?.second,
                state.queueEntries.getOrNull(state.queueIndex)?.entryId)
        }
    }

    /** Local UI toggle is relative to the real service playWhenReady, not the lagging isPlaying mirror.
     * CONFIRMED here means the intent field was observed, never physical audio. */
    fun togglePlaybackVerified(expectedOccurrence: String): UI9LocalControlResult {
        if (pendingSelection != null || !resumeFence.allowed) return UI9LocalControlResult.REJECTED
        val ctrl = mediaController ?: return UI9LocalControlResult.REJECTED
        val snapshot = _state.value
        val index = snapshot.queueIndex
        val entry = snapshot.queueEntries.getOrNull(index) ?: return UI9LocalControlResult.REJECTED
        if (entry.entryId != expectedOccurrence) return UI9LocalControlResult.REJECTED
        val output = PlayerDependencies.outputAuthority.value
        if (!output.isLocal || output.endpointId != "local_phone") return UI9LocalControlResult.REJECTED
        val service = UI9LocalQueueTransport.selectionStamp() ?: return UI9LocalControlResult.REJECTED
        fun current() = pendingSelection == null && PlayerDependencies.outputAuthority.value == output &&
            UI9LocalQueueTransport.selectionStamp()?.first === service.first &&
            _state.value.let { it.queueEntries.getOrNull(it.queueIndex)?.entryId } == expectedOccurrence
        val playing = UI9LocalQueueTransport.playWhenReady(entry, index, snapshot.queueEntries.size)
            ?: return UI9LocalControlResult.REJECTED
        if (!current()) return UI9LocalControlResult.REJECTED
        val target = ui9PlayIntentFence.next(service.first, expectedOccurrence, playing)
            ?: return UI9LocalControlResult.REJECTED
        ui9PlayIntentFence.dispatched(target)
        val result = if (!target) {
            UI9LocalQueueTransport.pauseCurrent(entry, index, snapshot.queueEntries.size, ::current)
        } else {
            // Retain the existing USB recovery path for an explicit gesture.
            var uncertain = false
            if (!playFromUserGesture(::current) { uncertain = true }) {
                if (uncertain) UI9LocalControlResult.ACCEPTED else UI9LocalControlResult.REJECTED
            }
            else ui9LocalControlResult(true, current(),
                UI9LocalQueueTransport.playWhenReady(entry, index, snapshot.queueEntries.size)?.let { if (it) 1 else 0 }, 1)
        }
        if (result == UI9LocalControlResult.REJECTED) ui9PlayIntentFence.explicit()
        else if (current()) ui9PlayIntentFence.observed(target,
            UI9LocalQueueTransport.playWhenReady(entry, index, snapshot.queueEntries.size))
        if (result != UI9LocalControlResult.REJECTED) reconcileQueueFromController(ctrl)
        return result
    }

    /** Typed rejection reason from the most recent local play/recovery attempt. */
    fun lastLocalPlayRejectionReason(): LocalPlayRejectionReason? =
        UI9LocalQueueTransport.lastRejectionReason()

    /** Only a direct Michi UI gesture may request recovery from USB hot-unplug.
     * True means MediaController accepted a local play request, not that AudioTrack
     * confirmed an audible route. All physical observations remain separate.
     *
     * Recovery state mutation belongs exclusively to PlayerController.admitLocalPlay
     * -> onAuthorizedSensitivePlayResult inside the serialized speakerRecoveryRearming
     * transaction (never mutate UsbDacManager recovery state eagerly here).
     */
    override fun playFromUserGesture(): Boolean = playFromUserGesture({ true })

    private fun playFromUserGesture(current: () -> Boolean, onDispatchUncertain: () -> Unit = {}): Boolean {
        if (!current() || pendingSelection != null || !resumeFence.allowed || pendingCueCommit != null) return false
        ensureConnected()
        val ctrl = mediaController ?: return false
        val owner = PlayerDependencies.outputAuthority.value
        if (!owner.isLocal || owner.endpointId != "local_phone" || ctrl.mediaItemCount <= 0) {
            return false
        }
        return try {
            // Only this dedicated UI path proves an in-app human gesture to PlayerController
            // and MediaSession. PlayerController owns the atomic USB detach recovery transaction.
            val mgr = PlayerDependencies.usbDacManager
            if (mgr != null) {
                Wave2InAppManualPlayLease.arm(
                    android.os.SystemClock.elapsedRealtime(),
                    ManualPlayLeaseContext(
                        ownerRevision = owner.revision,
                        routeGeneration = mgr.manualStallRouteGeneration,
                        attachGeneration = mgr.routeAttachGeneration,
                    ),
                )
            } else {
                Wave2InAppManualPlayLease.arm(android.os.SystemClock.elapsedRealtime())
            }
            val accepted = resumeObserved(ctrl, PlayCommandOrigin.IN_APP_UI_BUTTON) {
                current() && PlayerDependencies.outputAuthority.value == owner
            }
            if (!accepted) Wave2InAppManualPlayLease.invalidate()
            accepted
        } catch (error: RuntimeException) {
            Wave2InAppManualPlayLease.invalidate()
            onDispatchUncertain() // The service may already have applied play.
            Log.w(TAG, "Play no aceptado por MediaController", error)
            false
        }
    }

    override fun pause() {
        pendingCueCommit = null // explicit user pause cancels deferred CUE auto-play
        Wave2InAppManualPlayLease.invalidate()
        ui9PlayIntentFence.explicit()
        cancelSelection()
        ensureConnected()
        Log.d(TAG, "pause requested")
        if (!UI9LocalQueueTransport.cancelAndPause()) mediaController?.pause()
    }

    override fun seekTo(position: Long) {
        if (pendingSelection != null) return
        ensureConnected()
        // Fail closed before issuing any programmatic same-track seek.
        intelligenceBridge.onSeekWithinTrack()
        mediaController?.seekTo(position)
    }

    /** Seeker release is valid only for the actual current controller occurrence. */
    fun seekToOccurrence(expectedEntryId: String, position: Long): Boolean {
        if (pendingSelection != null) return false
        val snapshot = _state.value
        val entry = snapshot.queueEntries.getOrNull(snapshot.queueIndex) ?: return false
        if (entry.entryId != expectedEntryId) return false
        return UI9LocalQueueTransport.seekWithin(entry, snapshot.queueIndex, snapshot.queueEntries.size, position) {
            intelligenceBridge.onSeekWithinTrack()
        } // dispatch with exact service occurrence, no optimistic position
    }

    fun seekOccurrenceVerified(expectedEntryId: String, position: Long): UI9LocalControlResult {
        val rejected = UI9LocalControlResult.REJECTED
        if (pendingSelection != null) return rejected
        val snapshot = _state.value
        val index = snapshot.queueIndex
        if (snapshot.queueEntries.getOrNull(index)?.entryId != expectedEntryId) return rejected
        val output = PlayerDependencies.outputAuthority.value
        val service = UI9LocalQueueTransport.selectionStamp() ?: return rejected
        return UI9LocalQueueTransport.seekVerified(snapshot.queueEntries, index, position, {
            pendingSelection == null && PlayerDependencies.outputAuthority.value == output &&
                UI9LocalQueueTransport.selectionStamp()?.first === service.first
        }) { intelligenceBridge.onSeekWithinTrack() }
    }

    fun jumpQueueVerified(index: Int, expectedEntryId: String): UI9RelativeControlReceipt {
        val rejected = UI9RelativeControlReceipt(UI9LocalControlResult.REJECTED)
        if (pendingSelection != null) return rejected
        val ctrl = mediaController ?: return rejected
        val snapshot = _state.value
        if (snapshot.queueEntries.getOrNull(index)?.entryId != expectedEntryId) return rejected
        val output = PlayerDependencies.outputAuthority.value
        val service = UI9LocalQueueTransport.selectionStamp() ?: return rejected
        if (!output.isLocal || output.endpointId != "local_phone") return rejected
        val receipt = UI9LocalQueueTransport.jumpVerified(snapshot.queueEntries, snapshot.queueIndex, index, {
            pendingSelection == null && PlayerDependencies.outputAuthority.value == output &&
                UI9LocalQueueTransport.selectionStamp()?.first === service.first
        }) { intelligenceBridge.markExplicitSkip() }
        if (receipt.result != UI9LocalControlResult.REJECTED) reconcileQueueFromController(ctrl)
        return receipt
    }

    override fun skipNext() {
        val snapshot = _state.value
        val occurrence = snapshot.queueEntries.getOrNull(snapshot.queueIndex)?.entryId ?: return
        if (skipRelativeVerified(occurrence, true).result == UI9LocalControlResult.REJECTED) reportQueueEditRejection()
    }

    override fun skipPrevious() {
        val snapshot = _state.value
        val occurrence = snapshot.queueEntries.getOrNull(snapshot.queueIndex)?.entryId ?: return
        if (skipRelativeVerified(occurrence, false).result == UI9LocalControlResult.REJECTED) reportQueueEditRejection()
    }

    /** Same service thread and exact occurrence; no optimistic index update. */
    fun skipRelativeVerified(expectedOccurrence: String, next: Boolean): UI9RelativeControlReceipt {
        val rejected = UI9RelativeControlReceipt(UI9LocalControlResult.REJECTED)
        if (pendingSelection != null || expectedOccurrence.isBlank()) return rejected
        val ctrl = mediaController ?: return rejected
        val snapshot = _state.value
        val index = snapshot.queueIndex
        if (snapshot.queueEntries.getOrNull(index)?.entryId != expectedOccurrence) return rejected
        val output = PlayerDependencies.outputAuthority.value
        val service = UI9LocalQueueTransport.selectionStamp() ?: return rejected
        // A receiver cannot silently turn a relative skip into a local file command.
        if (!output.isLocal || output.endpointId != "local_phone") return rejected
        val result = UI9LocalQueueTransport.skipRelative(snapshot.queueEntries, index, next, {
            pendingSelection == null && PlayerDependencies.outputAuthority.value == output &&
                UI9LocalQueueTransport.selectionStamp()?.first === service.first
        }) { intelligenceBridge.markExplicitSkip() }
        if (result.result != UI9LocalControlResult.REJECTED) reconcileQueueFromController(ctrl)
        return result
    }

    override fun skipToQueueIndex(index: Int) {
        val selected = _state.value.queueEntries.getOrNull(index)?.entryId ?: return
        when (jumpQueueVerified(index, selected).result) {
            UI9LocalControlResult.REJECTED -> reportQueueEditRejection()
            UI9LocalControlResult.CONFIRMED -> UI9LocalDiagnostics.record(UI9DiagnosticEvent.QUEUE_EDIT_CONFIRMED)
            UI9LocalControlResult.ACCEPTED -> Unit
        }
    }

    override fun setRepeatMode(mode: Int) {
        changeRepeatVerified(mode)
    }

    override fun setShuffleMode(enabled: Boolean) {
        if (isCueQueue()) return // preserve the user-confirmed CUE track order
        changeShuffleVerified(if (enabled) 1 else 0)
    }

    override fun cycleRepeatMode() {
        changeRepeatVerified(null, oneFirst = false)
    }

    override fun toggleShuffle() {
        if (isCueQueue()) return // preserve the user-confirmed CUE track order
        changeShuffleVerified(null)
    }

    fun verifiedPlayWhenReady(expectedOccurrence: String?): Boolean? {
        if (pendingSelection != null || expectedOccurrence == null) return null
        val snapshot = _state.value
        val entry = snapshot.queueEntries.getOrNull(snapshot.queueIndex) ?: return null
        if (entry.entryId != expectedOccurrence) return null
        return UI9LocalQueueTransport.playWhenReady(entry, snapshot.queueIndex, snapshot.queueEntries.size)
    }

    fun changeRepeatVerified(mode: Int?, oneFirst: Boolean = true): UI9LocalControlResult =
        changeModeVerified(if (oneFirst) UI9LocalMode.REPEAT_ONE_FIRST else UI9LocalMode.REPEAT_ALL_FIRST, mode)

    fun changeShuffleVerified(mode: Int?): UI9LocalControlResult =
        if (isCueQueue()) UI9LocalControlResult.REJECTED
        else changeModeVerified(UI9LocalMode.SHUFFLE, mode)

    private fun changeModeVerified(action: UI9LocalMode, mode: Int?): UI9LocalControlResult {
        if (pendingSelection != null) return UI9LocalControlResult.REJECTED
        val ctrl = mediaController ?: return UI9LocalControlResult.REJECTED
        val snapshot = _state.value
        val entry = snapshot.queueEntries.getOrNull(snapshot.queueIndex) ?: return UI9LocalControlResult.REJECTED
        val result = UI9LocalQueueTransport.applyMode(entry, snapshot.queueIndex, snapshot.queueEntries.size, action, mode)
        if (result != UI9LocalControlResult.REJECTED) reconcileQueueFromController(ctrl)
        return result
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

    private fun resumeObserved(ctrl: MediaController,
        origin: PlayCommandOrigin,
        current: () -> Boolean): Boolean {
        val snapshot = _state.value
        val index = snapshot.queueIndex
        val entry = snapshot.queueEntries.getOrNull(index) ?: return false
        if (ctrl.currentMediaItemIndex != index || ctrl.mediaItemCount != snapshot.queueEntries.size ||
            ctrl.currentMediaItem?.let { ui9EntryMatches(entry, it) } != true) return false
        val authority = PlayerDependencies.outputAuthority.value
        return UI9LocalQueueTransport.resumeCurrent(entry, index, snapshot.queueEntries.size, origin) {
            resumeFence.allowed && pendingSelection == null && current() && PlayerDependencies.outputAuthority.value == authority
        }
    }

    private fun cancelSelection() {
        if (pendingSelection != null || preparedHandoffToken != null) {
            UI9LocalDiagnostics.record(UI9DiagnosticEvent.SELECTION_CANCELLED)
        }
        Wave2InAppManualPlayLease.invalidate()
        resumeFence.cancel()
        selectionEpoch.advance()
        selectionJob?.cancel()
        selectionJob = null
        selectionFeedbackJob?.cancel()
        selectionFeedbackJob = null
        selectionServiceStamp = null
        pendingSelection = null
        _selectionPending.value = false
        selectionEntries = emptyList()
        preparedHandoffToken = null
    }

    private fun beginSelection(): Long {
        cancelSelection()
        UI9LocalDiagnostics.record(UI9DiagnosticEvent.SELECTION_REQUESTED)
        _state.value = _state.value.copy(lastError = null)
        return selectionEpoch.current().also {
            resumeFence.begin(it)
            selectionServiceStamp = UI9LocalQueueTransport.reserveSelection()
            pendingSelection = it
            _selectionPending.value = true
        }
    }

    override fun playQueue(tracks: List<Track>, startIndex: Int) =
        playQueueWithFeedback(tracks, startIndex, null)

    fun playQueueWithFeedback(tracks: List<Track>, startIndex: Int,
        feedback: ((UI9SelectionPlaybackReceipt) -> Unit)?) {
        if (startIndex !in tracks.indices) {
            cancelSelection()
            val rejectedGeneration = selectionEpoch.current()
            reportSelectionRejection()
            Log.w(TAG, "playQueue rejected: invalid selection index")
            val outcome = ui9SelectionFeedbackResult(false, selectionEpoch.isCurrent(rejectedGeneration), false, true)
            if (outcome != null) feedback?.invoke(UI9SelectionPlaybackReceipt(outcome) {
                selectionEpoch.isCurrent(rejectedGeneration)
            })
            return
        }
        val snapshot = tracks.toList()
        val authority = PlayerDependencies.outputAuthority.value
        val ticket = beginSelection()
        selectionJob = scope.launch(Dispatchers.Main.immediate) {
            submitSelection(snapshot, startIndex, 0L, true, ticket, PlayCommandOrigin.IN_APP_UI_BUTTON, feedback) {
                PlayerDependencies.outputAuthority.value == authority
            }
        }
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

    suspend fun requestVerifiedQueue(tracks: List<Track>, startIndex: Int,
                                     authorityCurrent: () -> Boolean): Boolean =
        requestVerifiedQueueWithFeedback(tracks, startIndex, null, authorityCurrent)

    suspend fun requestVerifiedQueueWithFeedback(tracks: List<Track>, startIndex: Int,
        feedback: ((UI9SelectionPlaybackReceipt) -> Unit)?, authorityCurrent: () -> Boolean): Boolean =
        withContext(Dispatchers.Main.immediate) {
        if (startIndex !in tracks.indices || !authorityCurrent()) return@withContext false
        val authority = PlayerDependencies.outputAuthority.value
        val ticket = beginSelection()
        submitSelection(tracks.toList(), startIndex, 0L, true, ticket, PlayCommandOrigin.IN_APP_UI_BUTTON, feedback) {
            authorityCurrent() && PlayerDependencies.outputAuthority.value == authority
        }
    }

    /** Reserve the selection BEFORE loading a collection, rather than when slow IO completes. */
    suspend fun requestDeferredVerifiedQueue(selected: Track, load: suspend () -> List<Track>): Boolean =
        requestDeferredVerifiedQueueWithFeedback(selected, load, null)

    suspend fun requestDeferredVerifiedQueueWithFeedback(selected: Track, load: suspend () -> List<Track>,
        feedback: ((UI9SelectionPlaybackReceipt) -> Unit)?): Boolean =
        requestDeferredQueue({ current ->
            ui9ResolveDeferredTrackSelection(selected, current, load)
        }, { true }, feedback)

    /** The caller supplies an already validated complete playlist snapshot; never skip a slot. */
    suspend fun requestDeferredPlaylistQueue(load: suspend () -> List<Track>,
                                             authorityCurrent: () -> Boolean): Boolean =
        requestDeferredPlaylistQueueWithFeedback(load, authorityCurrent, null)

    suspend fun requestDeferredPlaylistQueueWithFeedback(load: suspend () -> List<Track>,
        authorityCurrent: () -> Boolean, feedback: ((UI9SelectionPlaybackReceipt) -> Unit)?): Boolean =
        requestDeferredQueue({ current -> ui9ResolveDeferredQueue(current, load) }, authorityCurrent, feedback)

    private suspend fun requestDeferredQueue(
        resolve: suspend (() -> Boolean) -> UI9DeferredSelection<Track>?,
        authorityCurrent: () -> Boolean,
        feedback: ((UI9SelectionPlaybackReceipt) -> Unit)?,
    ): Boolean = withContext(Dispatchers.Main.immediate) {
            if (!authorityCurrent()) return@withContext false
            val authority = PlayerDependencies.outputAuthority.value
            val ticket = beginSelection()
            var resolvingService = selectionServiceStamp
            val caller = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
            fun current() = caller?.isActive != false && authorityCurrent() && selectionEpoch.isCurrent(ticket) &&
                PlayerDependencies.outputAuthority.value == authority
            try {
                ensureConnected()
                if (mediaController == null) {
                    val ready = kotlinx.coroutines.withTimeoutOrNull(10_000L) { isReady.first { it } } == true
                    if (!current()) return@withContext false
                    if (!ready || mediaController == null) {
                        reportSelectionRejection()
                        return@withContext false
                    }
                }
                if (!current()) return@withContext false
                val service = serviceReservation(ticket) ?: run {
                    if (current()) reportSelectionRejection()
                    return@withContext false
                }
                resolvingService = service
                fun resolving() = current() && UI9LocalQueueTransport.selectionStamp() == service
                val result = resolve(::resolving)
                if (!resolving()) return@withContext false
                if (result == null) {
                    reportSelectionRejection()
                    val outcome = ui9SelectionFeedbackResult(false, resolving(), false, true)
                    if (outcome != null) feedback?.invoke(UI9SelectionPlaybackReceipt(outcome) {
                        selectionEpoch.isCurrent(ticket) && authorityCurrent() &&
                            PlayerDependencies.outputAuthority.value == authority && UI9LocalQueueTransport.selectionStamp() == service
                    })
                    return@withContext false
                }
                // No suspension before service submit: it now owns its own replacement generation.
                submitSelection(result.tracks, result.index, 0L, true, ticket,
                    PlayCommandOrigin.IN_APP_UI_BUTTON, feedback,
                    { authorityCurrent() && PlayerDependencies.outputAuthority.value == authority }, ::current)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current() && UI9LocalQueueTransport.selectionStamp() == resolvingService)
                    reportSelectionRejection()
                false
            } finally {
                if (selectionEpoch.isCurrent(ticket)) {
                    selectionServiceStamp = null
                    pendingSelection = null
                    _selectionPending.value = false
                }
            }
        }

    /** Used only after the remote pause succeeds. Does not start the phone. */
    suspend fun prepareQueueForHandoff(tracks: List<Track>, startIndex: Int, positionMs: Long,
                                       authorityCurrent: () -> Boolean): Boolean = withContext(Dispatchers.Main.immediate) {
        if (startIndex !in tracks.indices || positionMs < 0 || !authorityCurrent()) return@withContext false
        val ticket = beginSelection()
        submitSelection(tracks.toList(), startIndex, positionMs, false, ticket,
            PlayCommandOrigin.HANDOFF_PREPARATION, null, authorityCurrent = authorityCurrent)
    }

    /** Do not reacquire a replaced service or a newer selection after suspension. */
    private fun serviceReservation(ticket: Long): Pair<UI9LocalQueueCommit, Long>? {
        if (!selectionEpoch.isCurrent(ticket) || pendingSelection != ticket) return null
        val admitted = selectionServiceStamp
        if (admitted != null) return admitted.takeIf { UI9LocalQueueTransport.selectionStamp() == it }
        // A service that was not attached at admission can only be reserved once,
        // when connection completes. No claim is made about prior absent services.
        val reservation = UI9LocalQueueTransport.reserveSelection() ?: return null
        if (!selectionEpoch.isCurrent(ticket) || pendingSelection != ticket) return null
        selectionServiceStamp = reservation
        return reservation
    }

    private suspend fun submitSelection(tracks: List<Track>, index: Int, positionMs: Long,
                                        autoPlay: Boolean, ticket: Long, origin: PlayCommandOrigin,
                                        feedback: ((UI9SelectionPlaybackReceipt) -> Unit)? = null,
                                        observationAuthority: (() -> Boolean)? = null,
                                        authorityCurrent: () -> Boolean): Boolean {
        fun current() = selectionEpoch.isCurrent(ticket) && authorityCurrent() && selectionEpoch.isCurrent(ticket)
        try {
            if (!current()) return false
            val entries = ui9SelectionEntries(tracks)
            selectionEntries = entries
            ensureConnected()
            if (mediaController == null) {
                val ready = kotlinx.coroutines.withTimeoutOrNull(10_000L) {
                    isReady.first { it }
                } ?: false
                if (!current()) return false
                if (!ready) {
                    reportSelectionRejection()
                    return false
                }
            }
            if (!current()) return false
            val reservation = serviceReservation(ticket) ?: run {
                if (current()) reportSelectionRejection()
                return false
            }
            var playbackProof: (() -> Boolean)? = null
            val receiveProof: ((() -> Boolean) -> Unit)? = if (feedback == null) null else { proof -> playbackProof = proof }
            val armedLease = autoPlay && origin == PlayCommandOrigin.IN_APP_UI_BUTTON
            if (armedLease) {
                val mgr = PlayerDependencies.usbDacManager
                val ownerNow = PlayerDependencies.outputAuthority.value
                if (mgr != null) {
                    Wave2InAppManualPlayLease.arm(
                        android.os.SystemClock.elapsedRealtime(),
                        ManualPlayLeaseContext(
                            ownerRevision = ownerNow.revision,
                            routeGeneration = mgr.manualStallRouteGeneration,
                            attachGeneration = mgr.routeAttachGeneration,
                        ),
                    )
                } else {
                    Wave2InAppManualPlayLease.arm(android.os.SystemClock.elapsedRealtime())
                }
            }
            val installed = try {
                UI9LocalQueueTransport.submit(
                    entries, index, positionMs, autoPlay, reservation, origin, receiveProof, ::current,
                )
            } catch (error: Throwable) {
                if (armedLease) Wave2InAppManualPlayLease.invalidate()
                throw error
            }
            if (!installed && armedLease) Wave2InAppManualPlayLease.invalidate()
            if (!installed && current()) reportSelectionRejection()
            if (installed && current()) {
                UI9LocalDiagnostics.record(UI9DiagnosticEvent.SELECTION_INSTALLED)
                if (autoPlay) {
                    resumeFence.complete(ticket)
                    if (feedback != null) {
                        val proof = playbackProof
                        if (proof != null) observeSelectionPlayback(ticket, reservation, entries[index].entryId,
                            observationAuthority ?: authorityCurrent, proof, feedback)
                    }
                } else preparedHandoffToken = entries[index].entryId
            }
            return installed && current()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (current()) reportSelectionRejection()
            return false
        } finally {
            if (selectionEpoch.isCurrent(ticket)) {
                selectionServiceStamp = null
                pendingSelection = null
                _selectionPending.value = false
            }
        }
    }

    /** One bounded, event-driven observation per explicit selection; no polling or
     * worker. A successful install is not a confirmed playback. */
    private fun observeSelectionPlayback(ticket: Long, reservation: Pair<UI9LocalQueueCommit, Long>,
        occurrence: String, authorityCurrent: () -> Boolean, proof: () -> Boolean,
        feedback: (UI9SelectionPlaybackReceipt) -> Unit) {
        fun live() = selectionEpoch.isCurrent(ticket) && authorityCurrent() &&
            UI9LocalQueueTransport.selectionStamp() == reservation
        fun confirmed() = live() && proof() && live()
        selectionFeedbackJob?.cancel()
        val observation = scope.launch(Dispatchers.Main.immediate, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            // Avoid recomputing the full engine vector on every position tick while buffering.
            val observed = ui9AwaitSelectionPlayback(_state, 5_000L, ::live, { state ->
                state.isPlaying && state.queueEntries.getOrNull(state.queueIndex)?.entryId == occurrence
            }, proof)
            val outcome = ui9SelectionTerminalResult(live(), observed)
            if (outcome != null) {
                val current = if (outcome == UI9LocalControlResult.CONFIRMED) ::confirmed else ::live
                if (current()) try { feedback(UI9SelectionPlaybackReceipt(outcome, current)) }
                catch (_: Exception) { /* Optional UI effect; never retry the command. */ }
            }
        }
        selectionFeedbackJob = observation
        observation.start()
    }

    /**
     * Typed result for a prepared handoff resume. The caller can distinguish a
     * dispatched Play, an already-owned Play and an asynchronous recovery from a
     * rejection without turning a pending transaction into a Boolean success.
     */
    data class HandoffResumeResult(
        val resumed: Boolean,
        val playDispatched: Boolean,
        val recoveryPending: Boolean,
        val transactionId: Long?,
        /** Exact selection that owns a pending recovery; a newer selection invalidates it. */
        val selectionGeneration: Long? = null,
    )

    /** Only the selection that produced a pending recovery may consume its terminal. */
    fun isSelectionCurrent(generation: Long): Boolean = selectionEpoch.isCurrent(generation)

    /**
     * Await exactly one terminal for a recovery transaction that a handoff
     * resume returned. No polling: the service registry completes the deferred.
     */
    suspend fun awaitHandoffRecoveryTerminal(transactionId: Long): HandoffRecoveryState {
        val deferred = UI9LocalQueueTransport.awaitRecoveryTerminal(transactionId)
            ?: return HandoffRecoveryState.UNKNOWN
        return when (deferred.await()) {
            is SensitiveRecoveryTerminal.Dispatched -> HandoffRecoveryState.DISPATCHED
            is SensitiveRecoveryTerminal.Rejected -> HandoffRecoveryState.REJECTED
            is SensitiveRecoveryTerminal.Revoked -> HandoffRecoveryState.REVOKED
            is SensitiveRecoveryTerminal.Cancelled -> HandoffRecoveryState.CANCELLED
            is SensitiveRecoveryTerminal.Failed -> HandoffRecoveryState.FAILED
        }
    }

    /**
     * A handoff recovery that really dispatched its Play completes the fence of
     * the exact selection that owns it, so later local Play/resume calls are not
     * blocked by a fence whose transaction already succeeded. Only this explicit
     * call opens it: a rejected, revoked, cancelled or failed recovery is not
     * permission to resume, and [UI9ResumeFence.complete] ignores stale tickets.
     */
    fun onHandoffRecoveryDispatched(generation: Long) {
        resumeFence.complete(generation)
    }

    /** Main-thread only; a prepared transfer is not a general Play permission. */
    fun resumePreparedHandoffResult(authorityCurrent: () -> Boolean): HandoffResumeResult {
        val token = preparedHandoffToken ?: return HandoffResumeResult(false, false, false, null)
        preparedHandoffToken = null
        val ticket = selectionEpoch.current()
        fun current() = selectionEpoch.isCurrent(ticket) && authorityCurrent() && selectionEpoch.isCurrent(ticket)
        val outcome = if (pendingSelection == null) UI9LocalQueueTransport.resumePreparedOutcome(
            token, PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK, ::current,
        ) else UI9ResumeOutcome.NotResumed
        if (!current()) return HandoffResumeResult(false, false, false, null)
        return when (outcome) {
            is UI9ResumeOutcome.Resumed -> {
                if (outcome.playDispatched) resumeFence.complete(ticket)
                val pending = outcome.admission as? LocalPlayAdmission.RecoveryPending
                HandoffResumeResult(
                    resumed = true,
                    playDispatched = outcome.playDispatched,
                    recoveryPending = pending != null,
                    transactionId = pending?.transactionId,
                    selectionGeneration = ticket,
                )
            }
            UI9ResumeOutcome.NotResumed -> {
                reportSelectionRejection()
                HandoffResumeResult(false, false, false, null)
            }
        }
    }

    /** Boolean compatibility view; pending recovery remains resumed (no second Play). */
    fun resumePreparedHandoff(authorityCurrent: () -> Boolean): Boolean =
        resumePreparedHandoffResult(authorityCurrent).resumed

    private fun reportSelectionRejection() {
        UI9LocalDiagnostics.record(UI9DiagnosticEvent.SELECTION_REJECTED)
        resumeFence.reject()
        selectionEntries = emptyList()
        val error = PlaybackStatus.Error(PlaybackErrorType.MEDIA_STORE_UNAVAILABLE,
            "No se pudo verificar la canción seleccionada. Vuelve a seleccionarla.")
        _state.value = _state.value.copy(lastError = error, playbackStatus = error)
    }

    private fun reconcileQueueFromController(ctrl: MediaController) = reconcileQueueFromController(ctrl, emptyList())

    private fun reconcileQueueFromController(ctrl: MediaController, extra: List<org.michimusic.core.models.QueueEntry>) {
        if (ctrl !== mediaController) return
        if (isCueQueue()) {
            reconcileCueQueueFromController(ctrl)
            return
        }
        val snapshot = _state.value
        val candidates = extra + snapshot.queueEntries + selectionEntries
        val observed = UI9LocalQueueTransport.presentation(candidates)
        if (observed == null) {
            // Do not publish a masked IPC timeline or persist it as a destructive empty queue.
            _state.value = snapshot.copy(queue = emptyList(), queueEntries = emptyList(),
                queueIndex = -1, currentTrack = null, position = 0L, duration = 0L, isPlaying = false,
                playbackStatus = PlaybackStatus.Idle)
            return
        }
        val entries = observed.entries
        val queue = entries.map { it.track }
        val index = observed.index
        val active = queue.getOrNull(index)
        val changed = entries != snapshot.queueEntries || queue != snapshot.queue
        _state.value = snapshot.copy(queue = queue, queueEntries = entries, queueIndex = index,
            currentTrack = active, position = observed.position, duration = observed.duration,
            isPlaying = observed.playing, playbackStatus = observed.status,
            repeatMode = observed.repeat, shuffleMode = observed.shuffle,
            lastError = (observed.status as? PlaybackStatus.Error) ?: snapshot.lastError)
        if (selectionEntries.isNotEmpty() && entries.map { it.entryId } == selectionEntries.map { it.entryId }) {
            selectionEntries = emptyList()
        }
        if (changed) saveCurrentQueueToDb()
    }

    /**
     * CUE clips are service-resolved virtual projections, not UI9 physical queue
     * identities. Reconstruct the visible queue from the MediaController items
     * instead of asking the UI9 transport to verify IDs it never issued.
     */
    private fun reconcileCueQueueFromController(ctrl: MediaController) {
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

    // Queue edits are never replayed against a different controller or an ID-only match.
    private fun reportQueueEditRejection() {
        UI9LocalDiagnostics.record(UI9DiagnosticEvent.QUEUE_EDIT_REJECTED)
        val error = PlaybackStatus.Error(PlaybackErrorType.MEDIA_STORE_UNAVAILABLE,
            "La cola cambió o no está disponible. Vuelve a intentar la acción.")
        _state.value = _state.value.copy(lastError = error)
    }

    private fun editQueue(track: Track, next: Boolean) {
        if (isCueQueue()) return // CUE order is user-confirmed and never mutated
        if (pendingSelection != null || mediaController == null) {
            ensureConnected()
            reportQueueEditRejection()
            return
        }
        val snapshot = _state.value
        val authority = PlayerDependencies.outputAuthority.value
        val generation = selectionEpoch.current()
        val entry = ui9SelectionEntries(listOf(track)).single()
        scope.launch(Dispatchers.Main.immediate) {
            fun current() = pendingSelection == null && selectionEpoch.isCurrent(generation) &&
                PlayerDependencies.outputAuthority.value == authority
            if (!current()) return@launch
            val accepted = try {
                UI9LocalQueueTransport.insert(snapshot.queueEntries, snapshot.queueIndex, entry, next, ::current)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (!current()) return@launch
            if (!accepted) reportQueueEditRejection()
            else UI9LocalDiagnostics.record(UI9DiagnosticEvent.QUEUE_EDIT_CONFIRMED)
            mediaController?.let { reconcileQueueFromController(it, listOf(entry)) }
        }
    }

    fun editQueueWithFeedback(track: Track, next: Boolean, finish: (UI9QueueEditReceipt) -> Unit) {
        val generation = selectionEpoch.current()
        val authority = PlayerDependencies.outputAuthority.value
        val ctrl = mediaController
        fun current() = selectionEpoch.isCurrent(generation) && PlayerDependencies.outputAuthority.value == authority && mediaController === ctrl
        if (pendingSelection != null || ctrl == null) {
            finish(UI9QueueEditReceipt(UI9LocalControlResult.REJECTED, proof = ::current))
            return
        }
        val snapshot = _state.value
        val entry = ui9SelectionEntries(listOf(track)).single()
        scope.launch(Dispatchers.Main.immediate) {
            val receipt = UI9LocalQueueTransport.insertReceipt(snapshot.queueEntries, snapshot.queueIndex, entry, next) {
                current() && pendingSelection == null
            }
            if (!current()) return@launch
            reconcileQueueFromController(ctrl, listOf(entry))
            if (receipt.result == UI9LocalControlResult.REJECTED) reportQueueEditRejection()
            if (receipt.result == UI9LocalControlResult.CONFIRMED) UI9LocalDiagnostics.record(UI9DiagnosticEvent.QUEUE_EDIT_CONFIRMED)
            finish(receipt.guarded(::current))
        }
    }

    private fun mutateQueueWithReceipt(mutation: UI9QueueMutation): UI9QueueEditReceipt {
        val generation = selectionEpoch.current()
        val authority = PlayerDependencies.outputAuthority.value
        val ctrl = mediaController
        fun current() = selectionEpoch.isCurrent(generation) && PlayerDependencies.outputAuthority.value == authority && mediaController === ctrl
        if (pendingSelection != null || ctrl == null) return UI9QueueEditReceipt(UI9LocalControlResult.REJECTED, proof = ::current)
        val receipt = UI9LocalQueueTransport.mutateReceipt(_state.value.queueEntries, mutation)
        if (current()) reconcileQueueFromController(ctrl)
        if (receipt.result == UI9LocalControlResult.REJECTED && current()) reportQueueEditRejection()
        if (receipt.result == UI9LocalControlResult.CONFIRMED) UI9LocalDiagnostics.record(UI9DiagnosticEvent.QUEUE_EDIT_CONFIRMED)
        return receipt.guarded(::current)
    }
    fun moveQueueWithReceipt(from: Int, to: Int): UI9QueueEditReceipt = mutateQueueWithReceipt(UI9QueueMutation.Move(from, to))
    fun removeQueueWithReceipt(index: Int): UI9QueueEditReceipt = mutateQueueWithReceipt(UI9QueueMutation.Remove(index))
    fun clearQueueWithReceipt(): UI9QueueEditReceipt {
        if (isCueQueue()) return UI9QueueEditReceipt(UI9LocalControlResult.REJECTED, proof = { false })
        cancelSelection()
        val generation = selectionEpoch.current()
        val authority = PlayerDependencies.outputAuthority.value
        val ctrl = mediaController
        fun current() = selectionEpoch.isCurrent(generation) && PlayerDependencies.outputAuthority.value == authority && mediaController === ctrl
        val receipt = UI9LocalQueueTransport.clearReceipt()
        if (current() && receipt.isCurrent() && receipt.verified) {
            resumeFence.begin(generation)
            resumeFence.complete(generation)
            cancelSleepTimer()
            UI9LocalDiagnostics.record(UI9DiagnosticEvent.QUEUE_EDIT_CONFIRMED)
        }
        if (current()) ctrl?.let(::reconcileQueueFromController)
        return receipt.guarded(::current)
    }

    override fun addToQueue(track: Track) = editQueue(track, false)

    override fun playNext(track: Track) = editQueue(track, true)

    override fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        if (isCueQueue()) return // preserve the user-confirmed CUE track order
        if (pendingSelection != null || mediaController == null || !UI9LocalQueueTransport.mutate(
                _state.value.queueEntries, UI9QueueMutation.Move(fromIndex, toIndex))) reportQueueEditRejection()
        else UI9LocalDiagnostics.record(UI9DiagnosticEvent.QUEUE_EDIT_CONFIRMED)
        mediaController?.let(::reconcileQueueFromController)
    }

    override fun removeFromQueue(index: Int) {
        if (isCueQueue()) return // preserve the user-confirmed CUE track order
        if (pendingSelection != null || mediaController == null || !UI9LocalQueueTransport.mutate(
                _state.value.queueEntries, UI9QueueMutation.Remove(index))) reportQueueEditRejection()
        else UI9LocalDiagnostics.record(UI9DiagnosticEvent.QUEUE_EDIT_CONFIRMED)
        mediaController?.let(::reconcileQueueFromController)
    }

    override fun clearQueue() {
        if (isCueQueue()) {
            pendingCueCommit = null
            ensureConnected()
            Log.d(TAG, "clearQueue requested")
            mediaController?.stop()
            mediaController?.clearMediaItems()
            cancelSleepTimer()
            cueQueueNonDurable = false
            _state.value = PlayerState()
            saveCurrentQueueToDb()
            return
        }
        cancelSelection()
        if (!UI9LocalQueueTransport.cancelAndClear()) {
            reportQueueEditRejection()
            return
        }
        resumeFence.begin(selectionEpoch.current())
        resumeFence.complete(selectionEpoch.current())
        UI9LocalDiagnostics.record(UI9DiagnosticEvent.QUEUE_EDIT_CONFIRMED)
        cancelSleepTimer()
        mediaController?.let(::reconcileQueueFromController)
    }

    // Legacy snapshot is only a candidate for the real service timeline, never a publication.
    fun restoreQueue(
        tracks: List<Track>,
        startIndex: Int,
        positionMs: Long,
        repeatMode: Int,
        shuffleMode: Boolean,
        entryIds: List<String> = emptyList(),
        locationIds: List<String?> = emptyList(),
    ) {
        if (tracks.isEmpty() || startIndex !in tracks.indices || positionMs < 0L) return
        // A legacy build might have stored virtual CUE rows in SQLite. Never
        // turn those rows into apparently physical tracks after a cold start.
        if (Wave2CuePersistencePolicy.containsTransientId(tracks.map { it.id })) {
            saveCurrentQueueToDb() // clears the stale record on an empty startup queue
            return
        }
        pendingCueCommit = null
        cueQueueNonDurable = false // restored physical row queue is durable
        val entries = tracks.mapIndexed { idx, track ->
            org.michimusic.core.models.QueueEntry(
                entryId = entryIds.getOrNull(idx)?.takeIf { it.isNotBlank() }
                    ?: java.util.UUID.randomUUID().toString(),
                canonicalTrackId = track.id,
                track = track,
                position = idx,
                locationId = locationIds.getOrNull(idx)?.takeIf { it.isNotBlank() },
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
        // The service timeline remains the authority once a controller exists.
        mediaController?.let(::reconcileQueueFromController)
    }

    fun release() {
        pendingCueCommit = null
        cancelSelection()
        intelligenceBridge.release()
        stopPositionUpdates()
        cancelSleepTimer()
        mediaController?.release()
        mediaController = null
        connectStarted = false
        _isReady.value = false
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

}
