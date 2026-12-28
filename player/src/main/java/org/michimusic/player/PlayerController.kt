package org.michimusic.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.media.AudioDeviceInfo
import org.michimusic.core.models.Track
import org.michimusic.data.cache.ReplayGainDao
import org.michimusic.data.cache.ReplayGainEntity
import org.michimusic.data.repository.LocalMediaRepository
import java.io.File
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "PlayerController"

@OptIn(UnstableApi::class)
class PlayerController(
    private val context: Context,
    audioProcessors: List<AudioProcessor> = emptyList(),
    replayGainDao: ReplayGainDao? = null,
    private val audioEffects: MichiAudioEffects? = null,
    private val usbDacManager: UsbDacManager? = null,
    private val signalTruthTracker: SignalTruthTracker? = null,
) {

    private val controllerJob = SupervisorJob()
    private val controllerScope = CoroutineScope(controllerJob + Dispatchers.Main.immediate)
    private val artworkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueGeneration = AtomicLong(0L)
    private val observedOccurrences = UI9OccurrenceLedger<UI9CommitIdentity>()
    private var installingEntries = emptyList<org.michimusic.core.models.QueueEntry>()

    private fun nextQueueGeneration(): Long = queueGeneration.incrementAndGet()

    private val repository = replayGainDao?.let { LocalMediaRepository(context, it) }
        ?: LocalMediaRepository(context, createNoopReplayGainDao())

    private val routeObserver = usbDacManager?.getAudioRouteObserver()
    private var ownedUsbDisconnectCallback: (() -> Unit)? = null
    /** Guards against reentrant Media3 playWhenReady callbacks while rebuilding the sink. */
    private var speakerRecoveryRearming = false
    @Volatile private var sensitiveResumeRequiresGesture = false
    @Volatile private var exclusiveLabTransition = false
    @Volatile private var exclusiveLabEverRequested = false
    private class HalQualificationQuarantine(val manager: UsbDacManager,
        val handle: org.michimusic.player.wave2.Wave2NativeOutputReleaseFence.CleanupHandle,
        @Volatile var cleanupConfirmed: Boolean)
    // Retain no PlayerController or AudioOutputProvider: only the original
    // manager and cleanup-only native fence capability survive recreation.
    private object HalRecovery {
        val slot = org.michimusic.player.wave2.Wave2HalRecoverySlot<HalQualificationQuarantine>()
    }
    internal fun hasPendingHalQualificationCleanup() = !controllerReleased && canonicalRendererInstalled &&
        HalRecovery.slot.peek()?.handle?.isCurrent() == true
    internal fun halQualificationBlocked() = HalRecovery.slot.peek() != null ||
        org.michimusic.player.wave2.Wave2ProcessHalQualificationFence.shared.isReserved()
    @Volatile private var usbLabInstalled = false
    @Volatile private var usbLabHandoffConfirmed = false
    private var usbLabRecoveryDeliveryAttempted = false
    private var usbTerminalStopEntry: org.michimusic.player.wave2.Wave2UsbLabEntry? = null
    private var usbReentryOccurrence: UsbHotplugRecoveryIdentity? = null
    private var usbReentryInitialQueue = -1L
    private var usbReentryInProgress = false
    // Main-confined, separate from a one-shot transport lease. Never armed by a callback.
    private var usbAlbumContinuation: UsbAlbumContinuation<org.michimusic.player.wave2.Wave2UsbLabEntry>? = null
    // Only a controlled pause of the exact installed production entry can arm this.
    // A subsequent human Play obtains a NEW admission; this is not a transport grant.
    private var usbResumeAfterPauseEntry: org.michimusic.player.wave2.Wave2UsbLabEntry? = null
    @Volatile private var usbResumeInProgress = false
    private data class UsbSeekResumeIntent(val entry: org.michimusic.player.wave2.Wave2UsbLabEntry,
        val occurrence: UsbHotplugRecoveryIdentity, val fromMs: Long, val targetMs: Long, val generation: Long,
        val queueEpoch: Long, var observed: Boolean = false)
    private var usbSeekResumeIntent: UsbSeekResumeIntent? = null
    private var usbResumeAfterSeekTarget: Long? = null
    private fun seekResumeStillCurrent(seek: UsbSeekResumeIntent): Boolean =
        !controllerReleased && usbLabEntry === seek.entry && !exclusiveLabTransition && !usbResumeInProgress &&
            manualStallCancellationGeneration.get() == seek.generation && queueGeneration.get() == seek.queueEpoch &&
            seek.occurrence.remainsTheSame(captureStallOccurrence()) && !player.playWhenReady &&
            player.currentPosition == seek.targetMs
    @Volatile private var usbHandoffAttempt: org.michimusic.player.wave2.Wave2UsbHandoffAttempt? = null
    private var usbHandoffReservation: org.michimusic.player.wave2.Wave2NativeOutputReleaseFence.Reservation? = null
    @Volatile private var tier2LabEntry: org.michimusic.player.wave2.Wave2Tier2LabEntry? = null
    @Volatile private var tier2LabLive: (() -> Boolean)? = null
    private fun tier2LabCurrent() = runCatching { tier2LabLive?.invoke() == true }.getOrDefault(false)
    private fun exclusiveLabRevoked() = (usbLabEntry != null && !usbLabCurrent()) ||
        (tier2LabEntry != null && !tier2LabCurrent())
    @Volatile private var usbLabEntry: org.michimusic.player.wave2.Wave2UsbLabEntry? = null
    @Volatile private var usbLabProvider: org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider? = null
    @Volatile private var usbLabLive: (() -> Boolean)? = null
    private fun usbLabCurrent() = runCatching { usbLabLive?.invoke() == true }.getOrDefault(false)

    internal data class AudioTrackRecord(
        val track: android.media.AudioTrack,
        val generation: Long,
        val configKey: String,
        val sampleRate: Int,
        val channelCount: Int,
        val encoding: Int,
        var isInitialized: Boolean = false,
        var isReleased: Boolean = false,
    )

    private val pendingGenerationsLock = Any()
    @Volatile private var controllerReleased = false
    private val trackRecords = mutableListOf<AudioTrackRecord>()
    /** The provider owns instance leases; config-only renderer callbacks must never retire them. */
    private val providerOwnsAudioTrackLifecycle: Boolean = true
    @Volatile private var canonicalRendererInstalled = true
    @Volatile private var activeTrackGeneration: Long = 0L

    private fun configKey(config: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig): String {
        return "${config.encoding}_${config.sampleRate}_${config.channelConfig}_${config.tunneling}_${config.offload}_${config.bufferSize}"
    }

    internal fun registerCreatedAudioTrack(track: android.media.AudioTrack, config: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig): Long {
        return synchronized(pendingGenerationsLock) {
            // Old renderer callbacks cannot acquire a route lease after this controller closes.
            if (controllerReleased) return@synchronized 0L
            val next = SignalTruthAudioRouteGenerationPolicy.nextProviderGeneration()
            val rec = AudioTrackRecord(
                track = track,
                generation = next,
                configKey = configKey(config),
                sampleRate = config.sampleRate,
                channelCount = java.lang.Integer.bitCount(config.channelConfig),
                encoding = config.encoding,
            )
            trackRecords.add(rec)
            // Serialize assignment and route attachment with release(), otherwise
            // a closed controller could attach a stale AudioTrack after its teardown.
            routeObserver?.attachAudioTrack(track, rec.generation)
            rec.generation
        }
    }

    /** The Android output provider is the sole creator/owner of AudioTrack instances.
     * Its generation is the same identity consumed by Signal Truth and the route observer.
     */
    private fun registerProviderAudioTrack(track: android.media.AudioTrack, generation: Long) {
        synchronized(pendingGenerationsLock) {
            if (controllerReleased || generation <= 0L) return
            trackRecords.add(AudioTrackRecord(
                track = track,
                generation = generation,
                configKey = "provider:$generation",
                sampleRate = track.sampleRate,
                channelCount = track.channelCount,
                encoding = track.format.encoding,
                isInitialized = true,
            ))
            activeTrackGeneration = generation
            if (trackRecords.size > 20) trackRecords.removeAll { it.isReleased }
        }
    }

    private fun releaseProviderAudioTrack(generation: Long) {
        synchronized(pendingGenerationsLock) {
            trackRecords.firstOrNull { it.generation == generation }?.isReleased = true
            if (activeTrackGeneration == generation) activeTrackGeneration = 0L
        }
    }

    // media3 1.9 added the Context to this SAM. CameraX's camera-video pulls
    // media3-muxer 1.9+, which raises the whole media3 graph to 1.9 at runtime,
    // so the compiled shape has to match that version or the lambda is missing
    // the abstract method and audio playback dies with AbstractMethodError.
    private val audioTrackProvider = DefaultAudioSink.AudioTrackProvider { config, attr, sessionId, trackContext ->
        val track = DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, attr, sessionId, trackContext)
        registerCreatedAudioTrack(track, config)
        track
    }

    @Volatile private var switchingOutputProvider = newAndroidOutputProvider()
    private fun newAndroidOutputProvider() = org.michimusic.player.wave2.Wave2SwitchingAudioOutputProvider(
        context = context,
        routeObserver = routeObserver,
        signalTruthTracker = signalTruthTracker,
        // USBFS remains disabled; this provider still observes the normal Android path.
        isUsbExclusiveAuthorized = { false },
        onAndroidTrackCreated = ::registerProviderAudioTrack,
        onAndroidTrackReleased = ::releaseProviderAudioTrack,
        captureTier2Guard = { generation -> usbDacManager?.captureTier2RendererGuard(generation) },
        requiresTier2Admission = { tier2LabEntry != null },
    )

    private val audioSink = try {
        org.michimusic.player.wave2.Wave2PrecisionSinkFactory.create(
            context, switchingOutputProvider, audioProcessors.toTypedArray())
    } catch (e: Exception) {
        // The precision build must never silently downgrade its DSP contract.
        if (org.michimusic.player.wave2.Wave2PrecisionSinkFactory.isPrecisionEnabled() || Wave2ExclusiveLabAccess.enabled()) throw e
        Log.w(TAG, "Custom AudioSink unavailable; PCM instrumentation will be degraded", e)
        signalTruthTracker?.markInstrumentationDegraded(permanent = true)
        DefaultAudioSink.Builder(context)
            .setAudioOutputProvider(switchingOutputProvider)
            .build()
    }

    internal val audioRendererEventListener = object : androidx.media3.exoplayer.audio.AudioRendererEventListener {
        override fun onAudioInputFormatChanged(
            format: androidx.media3.common.Format,
            decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
        ) {
            signalTruthTracker?.onDecoderInputFormat(format)
        }

        override fun onAudioTrackInitialized(audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) {
            // The provider's concrete AudioTrack callback already owns the lease.
            // Media3's config-only event is not a safe second physical identity.
            if (providerOwnsAudioTrackLifecycle) return
            val key = configKey(audioTrackConfig)
            val record = synchronized(pendingGenerationsLock) {
                val generation = SignalTruthAudioTrackReceiptPolicy.initializationGeneration(
                    key,
                    trackRecords.map { record ->
                        SignalTruthAudioTrackCandidate(record.generation, record.configKey,
                            record.isInitialized, record.isReleased, nativeUninitialized = false)
                    },
                )
                trackRecords.firstOrNull { it.generation == generation }?.also { it.isInitialized = true }
            }
            if (record == null) {
                // Renderer callbacks contain a config, NOT the provider instance identity.
                // Never substitute activeTrackGeneration for an uncorrelated event.
                signalTruthTracker?.markInstrumentationDegraded()
                return
            }
            signalTruthTracker?.onAudioTrackInitialized(
                sampleRate = audioTrackConfig.sampleRate,
                channelCount = java.lang.Integer.bitCount(audioTrackConfig.channelConfig),
                encoding = audioTrackConfig.encoding,
                generation = record.generation,
            )
        }

        override fun onAudioTrackReleased(audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) {
            // The provider releases by instance and generation; ignore ambiguous
            // legacy config-only lifecycle events to prevent double retirement.
            if (providerOwnsAudioTrackLifecycle) return
            val key = configKey(audioTrackConfig)
            val record = synchronized(pendingGenerationsLock) {
                val generation = SignalTruthAudioTrackReceiptPolicy.releaseGeneration(
                    key,
                    trackRecords.map { candidate ->
                        SignalTruthAudioTrackCandidate(candidate.generation, candidate.configKey,
                            candidate.isInitialized, candidate.isReleased,
                            nativeUninitialized = runCatching {
                                candidate.track.state == android.media.AudioTrack.STATE_UNINITIALIZED
                            }.getOrDefault(false))
                    },
                )
                trackRecords.firstOrNull { it.generation == generation }?.also { matched ->
                    matched.isReleased = true
                    if (trackRecords.size > 20) trackRecords.removeAll { it.isReleased }
                }
            }
            if (record == null) {
                // No authenticated physical instance. Never detach an arbitrary AudioTrack.
                signalTruthTracker?.markInstrumentationDegraded()
                return
            }
            signalTruthTracker?.onAudioTrackReleased(record.generation)
            routeObserver?.detachAudioTrack(audioTrack = record.track, generation = record.generation)
        }
    }

    private val renderersFactory = RenderersFactory { handler, videoListener, audioListener, textOutput, metadataOutput ->
        try {
            arrayOf(
                if (org.michimusic.player.wave2.Wave2PrecisionSinkFactory.isPrecisionEnabled())
                    org.michimusic.player.wave2.Wave2PrecisionCodecAudioRenderer(
                        context, MediaCodecSelector.DEFAULT, handler, audioRendererEventListener, audioSink,
                    ).also { renderer ->
                        signalTruthTracker?.attachFlacMd5Verifier(renderer.flacMd5Verifier)
                        signalTruthTracker?.attachObservedStreamMimeTracker(renderer.observedStreamMimeTracker)
                    }
                else {
                    signalTruthTracker?.attachFlacMd5Verifier(null)
                    signalTruthTracker?.attachObservedStreamMimeTracker(null)
                    MediaCodecAudioRenderer(
                        context,
                        MediaCodecSelector.DEFAULT,
                        handler,
                        audioRendererEventListener,
                        audioSink,
                    )
                },
            )
        } catch (e: Exception) {
            if (Wave2ExclusiveLabAccess.enabled() ||
                org.michimusic.player.wave2.Wave2PrecisionSinkFactory.isPrecisionEnabled()) throw e
            Log.e(TAG, "Custom audio renderer unavailable; using the standard Media3 factory", e)
            // Register before the stock factory can construct an untracked
            // renderer. The process monitor arbitrates against qualification.
            if (!org.michimusic.player.wave2.Wave2ProcessHalQualificationFence.shared.registerUntrackedRenderer()) throw e
            canonicalRendererInstalled = false
            signalTruthTracker?.attachFlacMd5Verifier(null)
            signalTruthTracker?.attachObservedStreamMimeTracker(null)
            signalTruthTracker?.markInstrumentationDegraded(permanent = true)
            DefaultRenderersFactory(context).createRenderers(
                handler, videoListener, audioListener, textOutput, metadataOutput,
            ).filter { it.trackType == C.TRACK_TYPE_AUDIO }.toTypedArray().also {
                check(it.isNotEmpty()) { "Media3 fallback did not supply an audio renderer" }
            }
        }
    }

    private val player: ExoPlayer = ExoPlayer.Builder(context, renderersFactory)
        .setMediaSourceFactory(
            Wave2CueExactMediaSourceFactory(
                context = context,
                onHttpResponseContentType = { uri, contentType ->
                    signalTruthTracker?.onHttpResponseContentTypeObserved(uri, contentType)
                },
            ),
        )
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()
    private var positionJob: Job? = null
    private var bufferingObservationJob: Job? = null
    private val bufferingStallWatchdog = Wave2BufferingStallWatchdog()
    private val manualStallRetryGate = ManualStallRetryGate().also(Wave2ManualStallUiHint::attach)
    private var manualStallRetryInProgress = false
    private val manualStallCancellationGeneration = AtomicLong(0L)
    internal val sensitiveRecoveryTransactions = SensitiveRecoveryTransactions()
    private val sensitiveRecoveryLifecycle = SensitiveRecoveryLifecycle(sensitiveRecoveryTransactions)

    init {
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo, reason: Int) {
                usbAlbumContinuation?.let { plan ->
                    if (!plan.observeSeek(oldPosition.mediaItemIndex, newPosition.mediaItemIndex,
                            newPosition.positionMs, reason == Player.DISCONTINUITY_REASON_SEEK)) cancelUsbAlbumContinuation()
                }
                val seek = usbSeekResumeIntent ?: return
                if (reason == Player.DISCONTINUITY_REASON_SEEK && !seek.observed &&
                    oldPosition.mediaItemIndex == seek.occurrence.queueIndex &&
                    newPosition.mediaItemIndex == seek.occurrence.queueIndex && oldPosition.positionMs == seek.fromMs &&
                    newPosition.positionMs == seek.targetMs &&
                    seekResumeStillCurrent(seek)) seek.observed = true
                else usbSeekResumeIntent = null
            }

            override fun onEvents(player: Player, events: Player.Events) {
                // The fence belongs to the USB provider lifetime, not the optional album plan.
                if (usbLabInstalled && !exclusiveLabTransition &&
                    (!this@PlayerController.player.pauseAtEndOfMediaItems ||
                        (events.contains(Player.EVENT_TIMELINE_CHANGED) && captureUsbRendererPeriodUid() == null))) {
                    invalidateManualStallTicket()
                    stopRevokedUsbLab()
                    return
                }
                usbAlbumContinuation?.let { plan ->
                    val discontinuity = events.contains(Player.EVENT_POSITION_DISCONTINUITY)
                    val transition = events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)
                    if (events.contains(Player.EVENT_PLAYER_ERROR) || !usbAlbumLive(plan) ||
                        ((discontinuity || transition) && !plan.observeSeekBatch(captureStallOccurrence(), discontinuity)))
                        cancelUsbAlbumContinuation()
                }
                if (events.contains(Player.EVENT_POSITION_DISCONTINUITY) ||
                    events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                    events.contains(Player.EVENT_TIMELINE_CHANGED)) {
                    cancelDecoderProbe()
                    // Invalidate pending evidence even for A -> B -> A between polling ticks.
                    manualStallRetryGate.onContextInvalidated()
                    bufferingStallWatchdog.reset()
                    if (usbReentryInProgress || usbResumeInProgress) manualStallCancellationGeneration.incrementAndGet()
                    if (events.contains(Player.EVENT_POSITION_DISCONTINUITY) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                        val seek = usbSeekResumeIntent
                        usbSeekResumeIntent = null
                        usbResumeAfterPauseEntry = seek?.takeIf { it.observed &&
                            !events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) && !events.contains(Player.EVENT_TIMELINE_CHANGED) &&
                            seekResumeStillCurrent(it) }?.entry
                        usbResumeAfterSeekTarget = if (usbResumeAfterPauseEntry != null) seek?.targetMs else null
                    } else if (events.contains(Player.EVENT_TIMELINE_CHANGED) &&
                        (usbSeekResumeIntent != null || usbResumeAfterSeekTarget != null)) {
                        usbSeekResumeIntent = null
                        usbResumeAfterSeekTarget = null
                        usbResumeAfterPauseEntry = null
                    }
                    // Discontinuity while USB is installed invalidates the PCM epoch even
                    // if the media occurrence is unchanged (seek A -> A).
                    if (usbLabInstalled && !exclusiveLabTransition &&
                        (events.contains(Player.EVENT_POSITION_DISCONTINUITY) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION))) {
                        usbLabEntry?.interrupt("Seek o transición de pista")
                        stopRevokedUsbLab()
                    }
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                cancelUsbAlbumContinuation()
                _state.value = _state.value.copy(repeatMode = repeatMode)
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                cancelUsbAlbumContinuation()
                _state.value = _state.value.copy(shuffleMode = shuffleModeEnabled)
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) {
                    onSensitiveOutputFocusLoss()
                }
                // NONE / focus gain must never manufacture a Play gesture.
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) {
                    cancelDecoderProbe()
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && handleUsbAlbumBoundary()) {
                        stopBufferingStallObservation()
                        return
                    }
                    cancelUsbAlbumContinuation()
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                        onSensitiveOutputFocusLoss()
                    }
                    stopBufferingStallObservation()
                    // Initial pause inside prepare/handoff is not a user interruption.
                    if (usbLabInstalled && !exclusiveLabTransition) {
                        usbLabEntry?.interrupt("Pause o pérdida de Play")
                        stopRevokedUsbLab()
                    }
                    return
                }
                if (usbReentryInProgress || usbResumeInProgress) manualStallCancellationGeneration.incrementAndGet()
                if (player.playbackState == Player.STATE_BUFFERING) startBufferingStallObservation()
                val manager = usbDacManager
                if (manager?.isRecoveryRequired == true) {
                    // Programmatic play and audio focus callbacks are not explicit consent.
                    Log.w(TAG, "USB desconectado: Play bloqueado hasta acción explícita en Michi")
                    player.pause()
                    return
                }
                if (manager?.speakerRecoveryPendingDeviceId != null || sensitiveResumeRequiresGesture || exclusiveLabTransition || exclusiveLabRevoked()) {
                    // A raw callback is never a fresh human gesture. The synchronous
                    // MediaSession command performs recovery before exposing Play.
                    if (manager?.speakerRecoveryPendingDeviceId != null && !speakerRecoveryRearming) {
                        manager.failSpeakerRecovery()
                    }
                    player.pause()
                    return
                }
                if (usbLabEntry != null && (!player.pauseAtEndOfMediaItems || captureUsbRendererPeriodUid() == null)) {
                    stopRevokedUsbLab()
                    return
                }
                if (UsbHotplugResumePolicy.needsPrepare(player.playbackState, player.mediaItemCount)) {
                    player.prepare() // ordinary play path, no USB recovery latch
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                reconcilePlayerTimeline()
                val actual = player.isPlaying
                routeObserver?.onPlaybackStateChanged(actual)
                signalTruthTracker?.setPlaybackActive(actual)
                if (actual) startPositionUpdates() else stopPositionUpdates()
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                reconcilePlayerTimeline()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                reconcilePlayerTimeline()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                reconcilePlayerTimeline()
                // Observe stalled buffering; never auto-stop/seek/prepare/play.
                if (playbackState == Player.STATE_BUFFERING && player.playWhenReady) {
                    startBufferingStallObservation()
                } else {
                    stopBufferingStallObservation()
                }
                if (playbackState == Player.STATE_READY) {
                    // A new AudioTrack may have been installed during a seamless item
                    // transition without another onIsPlayingChanged(true) event.
                    routeObserver?.onPlaybackStateChanged(player.isPlaying)
                    if (player.audioSessionId != 0) audioEffects?.bindAudioSession(player.audioSessionId)
                } else if (player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE) {
                    signalTruthTracker?.onPlaybackStopped()
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (player.playerError !== error) return
                reconcilePlayerTimeline()
                stopPositionUpdates()
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (audioSessionId != 0) {
                    audioEffects?.bindAudioSession(audioSessionId)
                }
            }
        })

        if (player.audioSessionId != 0) {
            audioEffects?.bindAudioSession(player.audioSessionId)
        }

        if (usbDacManager != null) {
            val disconnectCallback: () -> Unit = {
                invalidateManualStallTicket()
                // Buffering with playWhenReady=true must also be paused before Android
                // switches the pending audio to the built-in speaker.
                if (player.playWhenReady) {
                    Log.i(TAG, "USB desconectado; pausando reproducción activa/pendiente")
                    pause()
                }
            }
            ownedUsbDisconnectCallback = disconnectCallback
            usbDacManager.onUsbDisconnectedListener = disconnectCallback
            controllerScope.launch {
                usbDacManager.routeStatus.collect { route ->
                    // A collected StateFlow value can be from the renderer that stop() just replaced.
                    val generation = activeTrackGeneration
                    if (route is AudioRouteStatus.RoutedElsewhere &&
                        routeObserver?.isCurrentRouteObservation(route, generation) != true) return@collect
                    val usbMismatch = usbRouteMismatchRequiresPause(
                        route,
                        setOf(AudioDeviceInfo.TYPE_USB_DEVICE,
                            AudioDeviceInfo.TYPE_USB_HEADSET,
                            AudioDeviceInfo.TYPE_USB_ACCESSORY),
                    )
                    val speakerMismatch = generation >= usbDacManager.recoveredSpeakerMinGeneration &&
                        UsbHotplugResumePolicy.recoveredSpeakerMismatch(
                        route, usbDacManager.recoveredSpeakerDeviceId)
                    if (speakerMismatch) {
                        // Re-arm even while paused: a later Play must not inherit this route.
                        if (player.playWhenReady) player.pause()
                        usbDacManager.failSpeakerRecovery()
                    } else if (player.playWhenReady && usbMismatch) {
                        Log.w(TAG, "Ruta USB solicitada distinta a salida observada; pausando")
                        player.pause()
                    }
                }
            }
            controllerScope.launch {
                // A controller may be constructed with a partial USB authority in
                // tests or during teardown; absence is not a preferred route.
                try {
                    usbDacManager?.preferredDeviceFlow?.collect { preferredDevice ->
                        try {
                            player.setPreferredAudioDevice(preferredDevice)
                        } catch (e: Exception) {
                            Log.w(TAG, "Error aplicando dispositivo de audio en ExoPlayer", e)
                            val requestedId = usbDacManager.selectedDeviceId.value
                                ?: usbDacManager.dacState.value.deviceId.takeIf { it != 0 }
                            routeObserver?.onRoutingFailed(requestedId, RouteFailure.ROUTING_REJECTED)
                            if (requestedId == usbDacManager.recoveredSpeakerDeviceId) usbDacManager.failSpeakerRecovery()
                            if (player.playWhenReady && requestedId != null) player.pause()
                        }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    // A failed observation feed must never crash playback control.
                    Log.w(TAG, "USB preferred-device flow stopped", failure)
                }
            }
        }
    }

    private fun startPositionUpdates() {
        stopPositionUpdates()
        positionJob = controllerScope.launch {
            while (isActive) {
                val live = _state.value
                val active = live.queueEntries.getOrNull(live.queueIndex)
                if (active != null && ui9EngineOccurrenceMatches(player, active, live.queueIndex, live.queueEntries.size)) {
                    _state.value = live.copy(position = player.currentPosition.coerceAtLeast(0L))
                } else reconcilePlayerTimeline()
                delay(250)
            }
        }
    }

    private fun stopPositionUpdates() {
        positionJob?.cancel()
        positionJob = null
    }

    internal fun captureTier2LabConsent(): org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context? =
        if (Wave2ExclusiveLabAccess.tier2Enabled() && !controllerReleased && !exclusiveLabTransition && !exclusiveLabEverRequested && !halQualificationBlocked())
            usbDacManager?.captureTier2LabConsentContext() else null

    /** Main-thread anchor. A new renderer may assign a new window sequence, but
     * its first processed period must still be the exact timeline period selected here. */
    private fun captureUsbRendererPeriodUid(): Any? {
        // Only the app-owned exact native FLAC/ALAC source can offer a CUE clip.
        // Rounded legacy clips and arbitrary externally constructed clips remain denied.
        val item = player.currentMediaItem?.takeIf { candidate -> candidate.localConfiguration?.let { local -> local.uri.scheme in setOf("file", "content") && local.drmConfiguration == null && local.adsConfiguration == null && local.subtitleConfigurations.isEmpty() && local.streamKeys.isEmpty() } == true } ?: return null
        if (item.clippingConfiguration != androidx.media3.common.MediaItem.ClippingConfiguration.UNSET &&
            !Wave2CueExactMediaSourceFactory.isExact(item)) return null
        val timeline = player.currentTimeline
        val index = player.currentMediaItemIndex
        if (timeline.windowCount != player.mediaItemCount || player.currentPeriodIndex != index) return null
        return captureUsbSinglePeriodUid(timeline, index)
    }

    /** Media3 1.9.0 sets its pause-at-end fence from the PLAYING period, not the
     * reading period (#3583). USB leases only admit one period per window; each
     * source can then be finalized without depending on its successor. */
    private fun captureUsbSinglePeriodUid(timeline: androidx.media3.common.Timeline, windowIndex: Int): Any? {
        if (windowIndex !in 0 until timeline.windowCount || timeline.periodCount != timeline.windowCount) return null
        val window = timeline.getWindow(windowIndex, androidx.media3.common.Timeline.Window())
        val period = timeline.getPeriod(windowIndex, androidx.media3.common.Timeline.Period())
        if (!UsbExclusiveSinglePeriodFence.accepts(timeline.windowCount, timeline.periodCount, windowIndex,
                window.firstPeriodIndex, window.lastPeriodIndex, period.windowIndex)) return null
        return timeline.getUidOfPeriod(windowIndex)
    }

    /** USB source admission is independent of Tier2's DEBUG-only command surface. */
    internal fun captureUsbUiConsent(): org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context? =
        if (Wave2ExclusiveLabAccess.usbEnabled() && !controllerReleased && !exclusiveLabTransition && !exclusiveLabEverRequested && !halQualificationBlocked())
            usbDacManager?.captureTier2LabConsentContext() else null

    private var pendingDecoderProbe: org.michimusic.player.wave2.Wave2DecodedPcmProbe.Ticket? = null
    private data class UsbCompressedOfferEvidence(
        val selection: org.michimusic.player.wave2.Wave2UsbCompressedSelection, val current: () -> Boolean)
    private var usbCompressedEvidence: UsbCompressedOfferEvidence? = null
    private fun cancelDecoderProbe() { usbCompressedEvidence = null; pendingDecoderProbe?.cancel(); pendingDecoderProbe = null }
    private fun usbLosslessSignature(f: androidx.media3.common.Format): String? =
        if (f.sampleMimeType == "audio/raw") {
            if (f.codecs?.startsWith("michi-exact-raw/") == true)
                org.michimusic.player.wave2.Wave2RendererStreamEpoch.rawExactSignature(f.sampleMimeType,
                    f.codecs,f.pcmEncoding,f.sampleRate,f.channelCount,f.encoderDelay,f.encoderPadding,
                    f.drmInitData == null && f.cryptoType == C.CRYPTO_TYPE_NONE,f.initializationData.isEmpty())
            else if (org.michimusic.player.BuildConfig.WAVE2_NATIVE_LOSSLESS && org.michimusic.player.wave2.Wave2NativeLossless.available)
                org.michimusic.player.wave2.Wave2NativeLossless.projectedSignature(f) else null
        } else org.michimusic.player.wave2.Wave2RendererStreamEpoch.losslessSourceSignature(f.sampleMimeType,
            f.initializationData, f.sampleRate, f.channelCount, f.encoderDelay, f.encoderPadding,
            f.drmInitData == null && f.cryptoType == C.CRYPTO_TYPE_NONE)
    internal fun captureUsbCompressedSelection(): org.michimusic.player.wave2.Wave2UsbCompressedSelection? {
        val cached = usbCompressedEvidence ?: return null
        if (!cached.selection.fresh(android.os.SystemClock.elapsedRealtime()) || !cached.current()) {
            cancelDecoderProbe(); return null
        }
        return cached.selection
    }
    private fun usbEntryMatchesFormat(entry: org.michimusic.player.wave2.Wave2UsbLabEntry,
        f: androidx.media3.common.Format): Boolean {
        val compressed = entry.compressedSelection
        return if (compressed == null) f.drmInitData == null && f.cryptoType == C.CRYPTO_TYPE_NONE &&
            f.codecs?.startsWith(org.michimusic.player.wave2.Wave2NativeLossless.PROJECTED_CODEC) != true &&
            f.codecs?.startsWith("michi-exact-raw/") != true &&
            entry.matchesRawSource(f.sampleMimeType, f.pcmEncoding, f.sampleRate, f.channelCount, f.encoderDelay, f.encoderPadding)
        else usbLosslessSignature(f) == compressed.signature && compressed.source == entry.source &&
            f.encoderDelay == entry.source.encoderDelay && f.encoderPadding == entry.source.encoderPadding
    }

    /** Explicit observation under a stable occurrence. It can select a profile for
     * a fresh offer, never authorize a USB write or start playback by itself. */
    internal suspend fun inspectCompressedDecoderPcm(): String? = withContext(Dispatchers.Main.immediate) {
        captureUsbCompressedSelection()?.let { return@withContext "Perfil PCM lossless observado; requiere confirmación y revalidación del nuevo renderer." }
        if (pendingDecoderProbe != null || controllerReleased || exclusiveLabTransition || exclusiveLabEverRequested ||
            !org.michimusic.player.wave2.Wave2PrecisionSinkFactory.isPrecisionEnabled() || !player.isPlaying ||
            player.mediaItemCount <= 0 || player.repeatMode != Player.REPEAT_MODE_OFF) return@withContext null
        val format = player.audioFormat ?: return@withContext null
        if (captureUsbRendererPeriodUid() == null || format.sampleMimeType !in setOf("audio/flac", "audio/alac", "audio/raw") ||
            !org.michimusic.player.wave2.Wave2RendererStreamEpoch.validUsbTrim(format.encoderDelay,format.encoderPadding)) return@withContext null
        val signature = usbLosslessSignature(format) ?: return@withContext null
        val projected = signature.startsWith("native:")
        val rawExact = signature.startsWith("rawcue:")
        val exact = Wave2CueSessionFactory.exactPcmTag(player.currentMediaItem)
        if (rawExact && exact !is Wave2CueSessionFactory.ExactRawTag) return@withContext null
        if (exact != null) {
            val proved = when (exact) {
                is Wave2CueSessionFactory.ExactNativeTag -> projected && exact.acceptsSignature(signature) && exact.expectedFrames(signature) != null
                is Wave2CueSessionFactory.ExactRawTag -> rawExact && exact.expectedFrames(signature, format.sampleRate,
                    format.channelCount, signature.split(':')[2].toInt()) != null
            }
            if (!proved || format.encoderDelay != 0 || format.encoderPadding != 0) return@withContext null
        }
        val bits = if (projected || rawExact) signature.split(':')[2].toInt() else
            org.michimusic.player.wave2.Wave2NativeLossless.contract(format)?.bits ?: return@withContext null
        val occurrence = captureStallOccurrence() ?: return@withContext null
        val consent = captureUsbUiConsent() ?: return@withContext null
        val queue = queueGeneration.get()
        val generation = manualStallCancellationGeneration.get()
        val evidence = PlayerDependencies.playbackEvidenceOccurrence.value
        val owner = PlayerDependencies.outputAuthority.value
        if (!evidence.isBound || evidence.sessionId != consent.serviceSessionId || evidence.mediaEpoch != consent.mediaEpoch ||
            owner.revision != consent.ownerRevision || !owner.isLocal || owner.endpointId != "local_phone") return@withContext null
        val periodBinding = PlayerDependencies.captureRendererPeriod(evidence.sessionId) ?: return@withContext null
        val ticket = org.michimusic.player.wave2.Wave2DecodedPcmProbe.Ticket()
        pendingDecoderProbe = ticket
        fun live() = pendingDecoderProbe === ticket && !controllerReleased && !exclusiveLabTransition &&
            !exclusiveLabEverRequested && player.isPlaying && player.mediaItemCount > 0 &&
            player.repeatMode == Player.REPEAT_MODE_OFF && player.audioFormat == format &&
            player.audioFormat?.let(::usbLosslessSignature) == signature &&
            queueGeneration.get() == queue && manualStallCancellationGeneration.get() == generation &&
            captureUsbUiConsent() == consent && occurrence.remainsTheSame(captureStallOccurrence()) &&
            PlayerDependencies.playbackEvidenceOccurrence.value == evidence && PlayerDependencies.outputAuthority.value == owner &&
            PlayerDependencies.captureRendererPeriod(evidence.sessionId) == periodBinding
        var retained = false
        try {
            val armed = kotlinx.coroutines.CompletableDeferred<Boolean>()
            player.createMessage { _, _ ->
                armed.complete(org.michimusic.player.wave2.Wave2PrecisionSinkFactory.armDecodedPcmProbe(audioSink, ticket))
            }.send()
            val receipt = kotlinx.coroutines.withTimeoutOrNull(1_000L) {
                if (!armed.await()) return@withTimeoutOrNull null
                while (live()) {
                    ticket.observation()?.let { return@withTimeoutOrNull it }
                    delay(20L)
                }
                null
            } ?: return@withContext null
            if (!live() || !receipt.fresh(android.os.SystemClock.elapsedRealtime(), 500L) ||
                receipt.rate != format.sampleRate || receipt.channels != format.channelCount ||
                receipt.delay != format.encoderDelay || receipt.padding != format.encoderPadding ||
                receipt.streamEpoch.periodId != periodBinding.periodId ||
                player.currentPeriodIndex !in 0 until player.currentTimeline.periodCount || (receipt.streamEpoch.periodId as? androidx.media3.exoplayer.source.MediaSource.MediaPeriodId)?.periodUid != player.currentTimeline.getUidOfPeriod(player.currentPeriodIndex) || ticket.observation() !== receipt) return@withContext null
            val now = android.os.SystemClock.elapsedRealtime()
            val selection = (if (rawExact) org.michimusic.player.wave2.Wave2UsbCompressedSelection.observedRawExact(signature,
                receipt.streamEpoch.sourceSignature, format.sampleRate, format.channelCount,
                receipt.rate, receipt.channels, receipt.encoding, receipt.frames, receipt.observedAtMs, now, receipt.delay, receipt.padding)
            else if (projected) org.michimusic.player.wave2.Wave2UsbCompressedSelection.observedNative(signature,
                receipt.streamEpoch.sourceSignature, bits, format.sampleRate, format.channelCount,
                receipt.rate, receipt.channels, receipt.encoding, receipt.frames, receipt.observedAtMs, now, receipt.delay, receipt.padding)
            else org.michimusic.player.wave2.Wave2UsbCompressedSelection.observed(signature,
                receipt.streamEpoch.sourceSignature, bits, format.sampleRate, format.channelCount,
                receipt.rate, receipt.channels, receipt.encoding, receipt.frames, receipt.observedAtMs, now, receipt.delay, receipt.padding))
                ?: return@withContext "PCM observado no coincide con el contrato entero declarado; USB no admitido."
            usbCompressedEvidence = UsbCompressedOfferEvidence(selection) { live() && ticket.observation() === receipt }
            retained = true
            "PCM lossless observado: ${receipt.rate} Hz / ${selection.source.encoding.validBits} bits / ${receipt.channels} canales. " +
                "Perfil candidato; no es permiso USB ni evidencia bit-perfect."
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            null
        } finally {
            if (!retained) {
                ticket.cancel()
                if (pendingDecoderProbe === ticket) pendingDecoderProbe = null
            }
        }
    }

    /** Exact current source; offer only, not a renderer or permission grant. */
    internal fun captureUsbUiSource(): org.michimusic.player.wave2.Wave2UsbPcmInputContract? {
        if (captureUsbUiConsent() == null || captureUsbRendererPeriodUid() == null || !org.michimusic.player.wave2.Wave2PrecisionSinkFactory.isPrecisionEnabled() ||
            usbDacManager?.hasNoTier2LabHistory() != true || usbDacManager?.isRecoveryRequired != false ||
            player.volume != 1f || player.skipSilenceEnabled || player.mediaItemCount <= 0 ||
            player.playbackParameters != androidx.media3.common.PlaybackParameters.DEFAULT ||
            PlayerDependencies.rtpPcmAudioTap?.isEnabled == true ||
            PlayerDependencies.audioModeManager?.currentMode?.value != org.michimusic.core.models.AudioProcessingMode.TRANSPARENT) return null
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        if (!intent.localAllowed || intent.pending) return null
        val f = player.audioFormat ?: return null
        val tag = Wave2CueSessionFactory.exactPcmTag(player.currentMediaItem)
        if (tag != null) {
            val selection = captureUsbCompressedSelection() ?: return null
            if (usbLosslessSignature(f) != selection.signature || selection.source.hasTrim) return null
            val source = selection.source
            val frames = when (tag) {
                is Wave2CueSessionFactory.ExactNativeTag -> tag.expectedFrames(selection.signature).takeIf { selection.nativeProjection }
                is Wave2CueSessionFactory.ExactRawTag -> tag.expectedFrames(selection.signature,source.sampleRateHz,
                    source.channelCount,source.encoding.validBits).takeIf { selection.rawExact }
            }
            return source.takeIf { frames != null }
        }
        if (f.codecs?.startsWith("michi-exact-raw/") == true) return null
        if (f.sampleMimeType != "audio/raw" || f.codecs?.startsWith(org.michimusic.player.wave2.Wave2NativeLossless.PROJECTED_CODEC) == true)
            return captureUsbCompressedSelection()?.source
        if (f.drmInitData != null || f.cryptoType != C.CRYPTO_TYPE_NONE ||
            f.codecs?.startsWith(org.michimusic.player.wave2.Wave2NativeLossless.PROJECTED_CODEC) == true ||
            f.sampleRate !in 8_000..384_000 || f.channelCount !in 1..2 ||
            !org.michimusic.player.wave2.Wave2RendererStreamEpoch.validUsbTrim(f.encoderDelay,f.encoderPadding)) return null
        val e = org.michimusic.player.wave2.Wave2UsbPcmInputContract.Encoding.entries.singleOrNull {
            it.media3Encoding == f.pcmEncoding && it.nativePaddingBytes == 0 && it.validBits in setOf(16, 24, 32) && it.media3Encoding != C.ENCODING_PCM_FLOAT
        } ?: return null
        return org.michimusic.player.wave2.Wave2UsbPcmInputContract(f.sampleRate, f.channelCount, e, 0,
            encoderDelay = f.encoderDelay, encoderPadding = f.encoderPadding)
    }
    internal fun ownsUsbUiEntry(entry: org.michimusic.player.wave2.Wave2UsbLabEntry) = usbLabEntry === entry
    internal fun isUsbUiEntryCurrent(entry: org.michimusic.player.wave2.Wave2UsbLabEntry) =
        !controllerReleased && ownsUsbUiEntry(entry) && usbLabInstalled && usbLabCurrent()
    internal fun cancelUsbFromUi(entry: org.michimusic.player.wave2.Wave2UsbLabEntry) {
        entry.revoke()
        if (!controllerReleased && ownsUsbUiEntry(entry)) {
            cancelUsbAlbumContinuation()
            usbSeekResumeIntent = null
            usbResumeAfterSeekTarget = null
            usbResumeAfterPauseEntry = null
            Wave2InAppManualPlayLease.invalidate()
        manualStallCancellationGeneration.incrementAndGet()
            stopRevokedUsbLab()
        }
    }

    /** Exact stopped rebuild anchor; no old clock or PCM credit is reused. */
    internal data class UsbReentryAnchor(
        val consent: org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context,
        val positionMs: Long, val cancellation: Long, val queueEpoch: Long,
        val occurrence: UsbHotplugRecoveryIdentity, val periodUid: Any, val differentOccurrence: Boolean,
    )
    internal fun captureUsbReentryAnchor(previous: org.michimusic.player.wave2.Wave2UsbLabEntry,
        allowDifferentOccurrence: Boolean = false): UsbReentryAnchor? {
        val manager = usbDacManager ?: return null
        if (controllerReleased || exclusiveLabTransition || !ownsUsbUiEntry(previous) || !previous.production ||
            !usbLabInstalled || !usbLabHandoffConfirmed || !player.pauseAtEndOfMediaItems || usbLabRecoveryDeliveryAttempted || usbLabCurrent() ||
            usbLabProvider == null || tier2LabEntry != null || manager.isRecoveryRequired ||
            manager.speakerRecoveryPendingDeviceId != null || player.playWhenReady || player.playbackState != Player.STATE_IDLE ||
            player.volume != 1f || player.skipSilenceEnabled ||
            player.playbackParameters != androidx.media3.common.PlaybackParameters.DEFAULT ||
            PlayerDependencies.rtpPcmAudioTap?.isEnabled == true ||
            PlayerDependencies.audioModeManager?.currentMode?.value != org.michimusic.core.models.AudioProcessingMode.TRANSPARENT ||
            usbReentryInitialQueue != queueGeneration.get()) return null
        val prior = usbReentryOccurrence ?: return null
        val target = captureStallOccurrence() ?: return null
        val periodUid = captureUsbRendererPeriodUid() ?: return null
        val differentOccurrence = !prior.remainsTheSame(target)
        // Only a separate explicit prepare gesture may change queue occurrence.
        // Never carry implicit IN consent or generic Play across an occurrence.
        if (differentOccurrence && (!allowDifferentOccurrence || previous.allowImplicitFeedbackCapture ||
            !prior.canPrepareDifferentUsbOccurrence(target))) return null
        val consent = manager.captureUsbReentryContext(previous.consent) ?: return null
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        if (!intent.localAllowed || intent.pending || player.currentPosition < 0L) return null
        // Stopped audioFormat may describe the old decoder. Never use it to
        // select a different occurrence; retrieve that exact local item's metadata
        // after the old transport has acknowledged closure.
        if (!differentOccurrence) player.audioFormat?.let { f ->
            if (!usbEntryMatchesFormat(previous, f)) return null
        }
        return UsbReentryAnchor(consent, player.currentPosition, manualStallCancellationGeneration.get(), queueGeneration.get(),
            target, periodUid, differentOccurrence)
    }

    internal fun canRestoreUsbUiAfterReentry(previous: org.michimusic.player.wave2.Wave2UsbLabEntry): Boolean =
        ownsUsbUiEntry(previous) && !usbLabRecoveryDeliveryAttempted && !controllerReleased

    /** Metadata-only inspection of the exact target, no second ExoPlayer, decoder,
     * playback, USB claim or network source. The result is a provisional contract;
     * a newly installed renderer must still confirm actual PCM and source signature. */
    @Suppress("DEPRECATION")
    private suspend fun inspectStoppedUsbTarget(item: androidx.media3.common.MediaItem):
        org.michimusic.player.wave2.Wave2UsbReentryProfile? = withContext(Dispatchers.IO) {
        val exactCue = Wave2CueSessionFactory.exactNativeTag(item)
        val exactRaw = Wave2CueSessionFactory.exactPcmTag(item) as? Wave2CueSessionFactory.ExactRawTag
        if (item.clippingConfiguration != androidx.media3.common.MediaItem.ClippingConfiguration.UNSET &&
            !Wave2CueExactMediaSourceFactory.isExact(item)) return@withContext null
        val local = item.localConfiguration ?: return@withContext null
        if (local.uri.scheme !in setOf("file", "content") || local.drmConfiguration != null ||
            local.adsConfiguration != null || local.subtitleConfigurations.isNotEmpty() || local.streamKeys.isNotEmpty())
            return@withContext null
        try {
            // API pinned to Media3 1.9.0 exoplayer.MetadataRetriever.Builder.
            // Explicit progressive source and local DataSource: no manifest/HTTP fallback.
            val app = context.applicationContext
            if (exactRaw != null) {
                val geometry = org.michimusic.player.wave2.Wave2RawLocalInspection.inspect(app,local.uri,exactRaw.kind,exactRaw.window)
                    ?: return@withContext null
                if (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) return@withContext null
                val signature = exactRaw.stageReentry(geometry) ?: return@withContext null
                return@withContext org.michimusic.player.wave2.Wave2UsbReentryProfile.exactRaw(signature,geometry.bits,
                    geometry.bounds.rate,geometry.channels)
            }
            val data = androidx.media3.datasource.DataSource.Factory {
                if (local.uri.scheme == "content") androidx.media3.datasource.ContentDataSource(app)
                else androidx.media3.datasource.FileDataSource()
            }
            val media = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(data)
            androidx.media3.exoplayer.MetadataRetriever.Builder(app, item).setMediaSourceFactory(media).build().use { retriever ->
                val future = retriever.retrieveTrackGroups()
                try {
                    val groups = kotlinx.coroutines.withTimeoutOrNull(3_000L) {
                        while (!future.isDone) delay(20L)
                        future.get()
                    } ?: return@withContext null
                    // Single audio track only: no arbitrary choice of alternate.
                    val formats = (0 until groups.length).flatMap { i ->
                        val group = groups.get(i)
                        (0 until group.length).map { j -> group.getFormat(j) }
                    }.filter { it.sampleMimeType?.startsWith("audio/") == true }
                    val f = formats.singleOrNull() ?: return@withContext null
                    if (f.drmInitData != null || f.cryptoType != C.CRYPTO_TYPE_NONE ||
                        !org.michimusic.player.wave2.Wave2RendererStreamEpoch.validUsbTrim(f.encoderDelay,f.encoderPadding) ||
                        f.codecs?.startsWith(org.michimusic.player.wave2.Wave2NativeLossless.PROJECTED_CODEC) == true)
                        return@withContext null
                    if (exactCue != null && (f.sampleMimeType != "audio/${exactCue.codec}" || f.encoderDelay != 0 || f.encoderPadding != 0))
                        return@withContext null
                    if (f.sampleMimeType == "audio/raw")
                        org.michimusic.player.wave2.Wave2UsbReentryProfile.raw(f.sampleRate, f.channelCount, f.pcmEncoding, f.encoderDelay, f.encoderPadding)
                    else {
                        val declared = org.michimusic.player.wave2.Wave2NativeLossless.contract(f) ?: return@withContext null
                        if (exactCue != null) {
                            if (declared.name != exactCue.codec || declared.bits !in setOf(16,24,32)) return@withContext null
                            val total = when (exactCue) {
                                is Wave2CueSessionFactory.ExactFlacTag -> {
                                    if (declared.codec != 2) return@withContext null
                                    var frames = (declared.init[13].toInt() and 15).toLong()
                                    for (i in 14..17) frames = (frames shl 8) or (declared.init[i].toLong() and 255L)
                                    frames
                                }
                                is Wave2CueSessionFactory.ExactAlacTag -> {
                                    // Metadata-only proposal, never a decoder observation.
                                    val proof = org.michimusic.player.wave2.Wave2AlacLocalInspection.inspect(app,local.uri)
                                        ?: return@withContext null
                                    if (declared.codec != 1 || !exactCue.acceptsInspectedMetadata(proof.metadataDigest) ||
                                        !proof.matchesCookie(f.initializationData.single()) || proof.timing.rate != declared.rate ||
                                        proof.timing.maxPacketFrames != declared.maxFrames) return@withContext null
                                    proof.timing.totalFrames
                                }
                            }
                            if (runCatching { exactCue.window.resolve(declared.rate,total) }.isFailure) return@withContext null
                        }
                        if (org.michimusic.player.BuildConfig.WAVE2_NATIVE_LOSSLESS) {
                            if (!org.michimusic.player.wave2.Wave2NativeLossless.available) return@withContext null
                            org.michimusic.player.wave2.Wave2UsbReentryProfile.nativeLossless(
                                org.michimusic.player.wave2.Wave2NativeLossless.declaredProjectionSignature(f,declared),
                                declared.bits, declared.rate, declared.channels, f.encoderDelay, f.encoderPadding)
                        } else org.michimusic.player.wave2.Wave2UsbReentryProfile.lossless(
                            usbLosslessSignature(f), declared.bits, declared.rate, declared.channels, f.encoderDelay, f.encoderPadding)
                    }
                } finally { if (!future.isDone) future.cancel(true) }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }

    /** Main-thread capture only after reaching a stopped anchor. The proof is
     * read later on Playback from the exact occurrence's native extractor tag.
     * No pre-EOS sealing for partial windows or unknown-length sources. */
    private fun captureUsbRawOccurrenceProof(entry: org.michimusic.player.wave2.Wave2UsbLabEntry): (() -> Boolean)? {
        val tag = Wave2CueSessionFactory.exactPcmTag(player.currentMediaItem) as? Wave2CueSessionFactory.ExactRawTag ?: return null
        val selection = entry.compressedSelection?.takeIf { it.rawExact } ?: return null
        val source = entry.source
        return { tag.expectedFrames(selection.signature,source.sampleRateHz,source.channelCount,source.encoding.validBits) != null }
    }
    private fun captureUsbExactFrameBudget(entry: org.michimusic.player.wave2.Wave2UsbLabEntry): (() -> Long?)? {
        if (!entry.production || !entry.usesOperationalClock || player.currentPosition != 0L) return null
        val tag = Wave2CueSessionFactory.exactPcmTag(player.currentMediaItem) ?: return null
        val selection = entry.compressedSelection ?: return null
        val signature = selection.signature
        if (entry.source.hasTrim) return null
        return when (tag) {
            is Wave2CueSessionFactory.ExactNativeTag -> if (selection.nativeProjection && tag.acceptsSignature(signature))
                ({ tag.expectedFrames(signature) }) else null
            is Wave2CueSessionFactory.ExactRawTag -> if (selection.rawExact &&
                (if (selection.metadataOnly) tag.proposedFrames(signature,entry.source.sampleRateHz,entry.source.channelCount,entry.source.encoding.validBits)
                 else tag.expectedFrames(signature,entry.source.sampleRateHz,entry.source.channelCount,entry.source.encoding.validBits)) != null)
                ({ tag.expectedFrames(signature,entry.source.sampleRateHz,entry.source.channelCount,entry.source.encoding.validBits) }) else null
        }
    }

    /** Direct USB-to-USB rebuild, initiated only by an explicit UI gesture. The old
     * terminal provider stays installed until a new exclusive provider is ready. */
    internal suspend fun reprepareUsbFromUi(previous: org.michimusic.player.wave2.Wave2UsbLabEntry,
        anchor: UsbReentryAnchor,
        freshEntry: suspend (org.michimusic.player.wave2.Wave2UsbReentryProfile) -> org.michimusic.player.wave2.Wave2UsbLabEntry?): Boolean = withContext(Dispatchers.Main.immediate) {
        if (captureUsbReentryAnchor(previous, anchor.differentOccurrence) != anchor) return@withContext false
        val manager = usbDacManager ?: return@withContext false
        val oldProvider = usbLabProvider ?: return@withContext false
        val renderer = (0 until player.rendererCount).filter { player.getRendererType(it) == C.TRACK_TYPE_AUDIO }
            .singleOrNull()?.let { player.getRenderer(it) } ?: return@withContext false
        val owner = PlayerDependencies.outputAuthority.value
        val evidence = PlayerDependencies.playbackEvidenceOccurrence.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        val occurrence = anchor.occurrence
        val expectedPeriodUid = anchor.periodUid
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        var next: org.michimusic.player.wave2.Wave2UsbLabEntry? = null
        var messageAttempt: org.michimusic.player.wave2.Wave2UsbHandoffAttempt? = null
        var prepared = false
        exclusiveLabTransition = true
        usbReentryInProgress = true
        sensitiveResumeRequiresGesture = true
        fun liveSnapshot() = !cancelled.get() && !controllerReleased &&
            manualStallCancellationGeneration.get() == anchor.cancellation && queueGeneration.get() == anchor.queueEpoch &&
            PlayerDependencies.outputAuthority.value == owner && PlayerDependencies.playbackEvidenceOccurrence.value == evidence &&
            manager.manualStallRouteGeneration == anchor.consent.routeGeneration && !manager.isRecoveryRequired &&
            manager.hasNoTier2LabHistory() && PlayerDependencies.rtpPcmAudioTap?.isEnabled != true &&
            PlayerDependencies.audioModeManager?.currentMode?.value == org.michimusic.core.models.AudioProcessingMode.TRANSPARENT &&
            org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(intent.generation)
        fun stopped() = exclusiveLabTransition && liveSnapshot() && !player.playWhenReady &&
            player.pauseAtEndOfMediaItems && player.playbackState == Player.STATE_IDLE && player.currentPosition == anchor.positionMs &&
            occurrence.remainsTheSame(captureStallOccurrence()) && captureUsbRendererPeriodUid() == expectedPeriodUid &&
            player.volume == 1f && !player.skipSilenceEnabled &&
            player.playbackParameters == androidx.media3.common.PlaybackParameters.DEFAULT &&
            manager.captureUsbReentryContext(previous.consent) == anchor.consent
        try {
            val barrier = kotlinx.coroutines.CompletableDeferred<Boolean>()
            player.createMessage { _, _ ->
                barrier.complete(runCatching { liveSnapshot() && usbLabEntry === previous &&
                    usbLabProvider === oldProvider && oldProvider.closeForExplicitAndroidRecovery() }.getOrDefault(false))
            }.send()
            if (kotlinx.coroutines.withTimeoutOrNull(2_500L) { barrier.await() } != true || !stopped()) return@withContext false
            val targetItem = player.currentMediaItem ?: return@withContext false
            val renewRaw = Wave2CueSessionFactory.exactPcmTag(targetItem) is Wave2CueSessionFactory.ExactRawTag
            val targetProfile = if (anchor.differentOccurrence || renewRaw) {
                val item = player.currentMediaItem ?: return@withContext false
                if (item.localConfiguration?.uri?.toString() != occurrence.uri || item.mediaId != occurrence.mediaId)
                    return@withContext false
                inspectStoppedUsbTarget(item) ?: return@withContext false
            } else org.michimusic.player.wave2.Wave2UsbReentryProfile(previous.source, previous.compressedSelection)
            if (!stopped() || usbLabEntry !== previous || usbLabProvider !== oldProvider) return@withContext false
            val replacementEntry = freshEntry(targetProfile) ?: return@withContext false
            next = replacementEntry
            if (!stopped() || usbLabEntry !== previous || usbLabProvider !== oldProvider ||
                !replacementEntry.production || replacementEntry.consent != anchor.consent ||
                !targetProfile.matches(replacementEntry.source, replacementEntry.compressedSelection) ||
                (anchor.differentOccurrence && replacementEntry.allowImplicitFeedbackCapture) ||
                replacementEntry.deviceKey != previous.deviceKey ||
                replacementEntry.descriptorSha256 != previous.descriptorSha256 ||
                !replacementEntry.consume(precision = true) ||
                !Wave2ExclusiveLabAccess.usbAdmissionEnabled(replacementEntry)) return@withContext false
            val rawProof = captureUsbRawOccurrenceProof(replacementEntry)
            val rawSelection = replacementEntry.compressedSelection?.takeIf { it.rawExact }
            if (rawSelection != null) {
                val tag = Wave2CueSessionFactory.exactPcmTag(player.currentMediaItem) as? Wave2CueSessionFactory.ExactRawTag
                    ?: return@withContext false
                val source = replacementEntry.source
                if (rawProof == null || (if (rawSelection.metadataOnly)
                        tag.proposedFrames(rawSelection.signature,source.sampleRateHz,source.channelCount,source.encoding.validBits) == null
                    else !rawProof.invoke())) return@withContext false
            }
            val exactSourceFrames = captureUsbExactFrameBudget(replacementEntry)
            if (Wave2CueSessionFactory.exactPcmTag(player.currentMediaItem) != null &&
                player.currentPosition == 0L && exactSourceFrames == null) return@withContext false
            val ready = withContext(Dispatchers.IO) {
                liveSnapshot() && manager.clearOwnedDefaultMixerForExclusive(anchor.consent, ::liveSnapshot) &&
                    liveSnapshot() && replacementEntry.refreshVolume { android.os.SystemClock.elapsedRealtime() }
            }
            if (!ready || !stopped()) return@withContext false
            val attempt = org.michimusic.player.wave2.Wave2UsbHandoffAttempt()
            messageAttempt = attempt
            check(attempt.queue())
            usbLabRecoveryDeliveryAttempted = true // unknown delivery cannot be retried
            val installed = kotlinx.coroutines.CompletableDeferred<Boolean>()
            val message = player.createMessage { _, _ ->
                if (!attempt.begin()) { installed.complete(false); return@createMessage }
                var candidate: org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider? = null
                var cleanup = true
                var swapped = false
                fun preparing() = liveSnapshot() && usbLabEntry === previous && usbLabProvider === oldProvider
                fun replacementLive() = liveSnapshot() && (usbLabEntry === previous || usbLabEntry === replacementEntry)
                try {
                    if (preparing() && oldProvider.closeForExplicitAndroidRecovery()) {
                        candidate = org.michimusic.player.wave2.Wave2UsbLabProviderFactory.open(context, replacementEntry,
                            expectedPeriodUid, ::replacementLive, exactSourceFrames, rawProof) { cleanup = it }
                        if (candidate != null && preparing() && replacementEntry.current(android.os.SystemClock.elapsedRealtime()) && attempt.beginSwap()) {
                            usbLabHandoffAttemptForReentry(attempt, replacementEntry, candidate) {
                                liveSnapshot() && usbLabEntry === replacementEntry && replacementEntry.current(android.os.SystemClock.elapsedRealtime())
                            }
                            renderer.handleMessage(androidx.media3.exoplayer.Renderer.MSG_SET_AUDIO_OUTPUT_PROVIDER, candidate)
                            usbLabHandoffConfirmed = true
                            swapped = true
                        }
                    }
                } catch (error: Exception) { Log.w(TAG, "USB direct rebuild rejected", error) }
                finally {
                    if (!swapped) {
                        val closing = candidate
                        val clean = if (closing == null) cleanup else runCatching {
                            closing.release(); closing.closeForExplicitAndroidRecovery()
                        }.getOrDefault(false)
                        attempt.finishBeforeSwap(clean && org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared.isQuiescent())
                    }
                    installed.complete(swapped && usbLabCurrent())
                }
            }.send()
            prepared = kotlinx.coroutines.withTimeoutOrNull(5_000L) { installed.await() } == true &&
                stopped() && usbLabEntry === replacementEntry && usbLabCurrent()
            if (!prepared) { cancelled.set(true); message.cancel() }
            else {
                usbTerminalStopEntry = null
                usbLabRecoveryDeliveryAttempted = false
                usbReentryOccurrence = occurrence
                usbReentryInitialQueue = anchor.queueEpoch
                monitorExclusiveLab({ usbLabEntry === replacementEntry && usbLabCurrent() },
                    { replacementEntry.refreshVolume { android.os.SystemClock.elapsedRealtime() } }) {
                    replacementEntry.revoke()
                    if (usbLabEntry === replacementEntry) stopRevokedUsbLab()
                }
            }
            prepared
        } finally {
            if (!prepared) {
                cancelled.set(true)
                messageAttempt?.cancelBeforeExecution()
                next?.revoke()
                // Retry/recover only after an acknowledged clean pre-swap rejection.
                if (messageAttempt?.cleanWithoutSwap() == true && usbLabEntry === previous && usbLabProvider === oldProvider)
                    usbLabRecoveryDeliveryAttempted = false
                if (!controllerReleased) stopRevokedUsbLab()
            }
            usbReentryInProgress = false
            exclusiveLabTransition = false
            if (!controllerReleased && player.playWhenReady) player.pause()
        }
    }

    // Playback-thread publication before the irreversible renderer swap. Never reopen
    // Android allocation on a failed/late delivery; Main commits only the exact result.
    private fun usbLabHandoffAttemptForReentry(attempt: org.michimusic.player.wave2.Wave2UsbHandoffAttempt,
        entry: org.michimusic.player.wave2.Wave2UsbLabEntry,
        provider: org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider, live: () -> Boolean) {
        usbHandoffAttempt = attempt
        usbLabHandoffConfirmed = false
        usbLabEntry = entry
        usbLabProvider = provider
        usbLabLive = live
    }

    /** Explicit UI command: recover to a NEW ordinary provider, still paused.
     * A stopped player or a timeout is never treated as native cleanup evidence.
     * The old provider remains terminal. No raw Play or implicit fallback here. */
    internal suspend fun recoverAndroidAfterUsbFromUi(entry: org.michimusic.player.wave2.Wave2UsbLabEntry): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val manager = usbDacManager ?: return@withContext false
            if (isUsbAlbumBoundaryPending()) return@withContext false
            if (ownsUsbUiEntry(entry) && !usbLabHandoffConfirmed)
                return@withContext recoverRejectedUsbHandoff(entry, manager)
            val oldProvider = usbLabProvider ?: return@withContext false
            if (controllerReleased || exclusiveLabTransition || !ownsUsbUiEntry(entry) ||
                !usbLabHandoffConfirmed || usbLabRecoveryDeliveryAttempted || usbLabCurrent() ||
                tier2LabEntry != null || !manager.hasNoTier2LabHistory()) return@withContext false
            val owner = PlayerDependencies.outputAuthority.value
            val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
            if (!owner.isLocal || owner.endpointId != "local_phone" || !intent.localAllowed || intent.pending)
                return@withContext false
            val renderer = (0 until player.rendererCount).filter { player.getRendererType(it) == C.TRACK_TYPE_AUDIO }
                .singleOrNull()?.let { player.getRenderer(it) } ?: return@withContext false
            val cancelEpoch = manualStallCancellationGeneration.get()
            val queueEpoch = queueGeneration.get()
            val routeEpoch = manager.manualStallRouteGeneration
            val evidence = PlayerDependencies.playbackEvidenceOccurrence.value
            val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
            exclusiveLabTransition = true
            sensitiveResumeRequiresGesture = true
            entry.revoke()
            fun live() = !cancelled.get() && !controllerReleased && usbLabEntry === entry && usbLabProvider === oldProvider &&
                manualStallCancellationGeneration.get() == cancelEpoch && queueGeneration.get() == queueEpoch &&
                manager.manualStallRouteGeneration == routeEpoch && PlayerDependencies.outputAuthority.value == owner &&
                PlayerDependencies.playbackEvidenceOccurrence.value == evidence &&
                org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(intent.generation)
            fun stopped() = live() && !player.playWhenReady && player.playbackState == Player.STATE_IDLE
            try {
                player.pause(); player.stop()
                val barrier = kotlinx.coroutines.CompletableDeferred<Boolean>()
                player.createMessage { _, _ ->
                    barrier.complete(runCatching { live() && oldProvider.closeForExplicitAndroidRecovery() }.getOrDefault(false))
                }.send()
                if (kotlinx.coroutines.withTimeoutOrNull(2_500L) { barrier.await() } != true || !stopped()) return@withContext false
                // Once a replacement is sent, an uncertain delivery cannot be retried
                // on this controller. A late message must not enable an AudioTrack.
                usbLabRecoveryDeliveryAttempted = true
                val replacement = newAndroidOutputProvider()
                val reservation = replacement.freezeStoppedAndroidOutput() ?: return@withContext false
                val delivered = kotlinx.coroutines.CompletableDeferred<Boolean>()
                val message = player.createMessage { _, _ ->
                    var swapped = false
                    try {
                        if (live() && replacement.stoppedReservationCurrent(reservation) && oldProvider.closeForExplicitAndroidRecovery()) {
                            renderer.handleMessage(androidx.media3.exoplayer.Renderer.MSG_SET_AUDIO_OUTPUT_PROVIDER, replacement)
                            swapped = true
                        }
                    } catch (error: Exception) {
                        Log.w(TAG, "USB recovery provider installation rejected", error)
                    } finally {
                        // Even a successful late swap stays fenced/paused until Main commits.
                        if (!swapped) runCatching { replacement.release() }
                        delivered.complete(swapped)
                    }
                }.send()
                if (kotlinx.coroutines.withTimeoutOrNull(5_000L) { delivered.await() } != true || !stopped()) {
                    cancelled.set(true); message.cancel(); return@withContext false
                }
                if (!replacement.resumeAndroidAllocation(reservation)) return@withContext false
                switchingOutputProvider = replacement
                usbLabInstalled = false
                usbLabHandoffConfirmed = false
                usbLabProvider = null
                usbLabLive = null
                usbLabEntry = null
                usbTerminalStopEntry = null
                usbLabRecoveryDeliveryAttempted = false
                usbHandoffAttempt = null
                usbHandoffReservation = null
                exclusiveLabEverRequested = false
                cancelUsbAlbumContinuation()
                player.setPauseAtEndOfMediaItems(false)
                // Do not prepare or play. The existing sensitive Play/hotplug policy
                // will re-evaluate the ordinary route after a separate user gesture.
                true
            } finally {
                cancelled.set(true)
                exclusiveLabTransition = false
                if (!controllerReleased && player.playWhenReady) player.pause()
            }
        }

    /** Recovery before any provider swap. The original provider was never replaced;
     * thaw only the exact reservation after a playback-thread barrier and an explicit
     * clean rollback receipt. No automatic prepare, Play, or release on timeout. */
    private suspend fun recoverRejectedUsbHandoff(entry: org.michimusic.player.wave2.Wave2UsbLabEntry,
        manager: UsbDacManager): Boolean {
        val attempt = usbHandoffAttempt ?: return false
        val original = switchingOutputProvider
        val registry = org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared
        if (controllerReleased || exclusiveLabTransition || usbLabInstalled || usbLabHandoffConfirmed ||
            usbLabRecoveryDeliveryAttempted || !ownsUsbUiEntry(entry) || usbLabCurrent() ||
            !attempt.cleanWithoutSwap() || !registry.isQuiescent() ||
            tier2LabEntry != null || !manager.hasNoTier2LabHistory()) return false
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        if (!owner.isLocal || owner.endpointId != "local_phone" || !intent.localAllowed || intent.pending) return false
        val cancellation = manualStallCancellationGeneration.get()
        val queue = queueGeneration.get()
        val route = manager.manualStallRouteGeneration
        val evidence = PlayerDependencies.playbackEvidenceOccurrence.value
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        exclusiveLabTransition = true
        sensitiveResumeRequiresGesture = true
        entry.revoke()
        fun live() = !cancelled.get() && !controllerReleased && usbLabEntry === entry &&
            usbHandoffAttempt === attempt && switchingOutputProvider === original &&
            !usbLabInstalled && attempt.cleanWithoutSwap() && registry.isQuiescent() &&
            cancellation == manualStallCancellationGeneration.get() && queue == queueGeneration.get() &&
            route == manager.manualStallRouteGeneration && PlayerDependencies.outputAuthority.value == owner &&
            PlayerDependencies.playbackEvidenceOccurrence.value == evidence &&
            org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(intent.generation)
        try {
            player.pause(); player.stop()
            val barrier = kotlinx.coroutines.CompletableDeferred<Boolean>()
            player.createMessage { _, _ -> barrier.complete(live()) }.send()
            if (kotlinx.coroutines.withTimeoutOrNull(2_500L) { barrier.await() } != true ||
                !live() || player.playWhenReady || player.playbackState != Player.STATE_IDLE) return false
            val token = usbHandoffReservation ?: original.freezeStoppedAndroidOutput()?.also {
                usbHandoffReservation = it
            } ?: return false
            if (!live() || !original.stoppedReservationCurrent(token) ||
                !original.resumeAndroidAllocation(token)) return false
            usbHandoffReservation = null
            usbHandoffAttempt = null
            usbLabEntry = null
            usbTerminalStopEntry = null
            usbLabProvider = null
            usbLabLive = null
            exclusiveLabEverRequested = false
            cancelUsbAlbumContinuation()
            player.setPauseAtEndOfMediaItems(false)
            return true
        } finally {
            cancelled.set(true)
            exclusiveLabTransition = false
            if (!controllerReleased && player.playWhenReady) player.pause()
        }
    }

    /** Explicit HAL-only diagnostic. Stop the canonical renderer, wait for exact
     * native release, then hold an in-process allocation fence through readback
     * and cleanup. Never create an output, admit PCM or resume automatically. */
    @androidx.annotation.RequiresApi(34)
    internal suspend fun qualifyTier2Hal(
        profile: org.michimusic.player.wave2.Tier2MixerProfileSpec,
        routeGeneration: Long, deviceId: Int, bindingCurrent: () -> Boolean,
    ): org.michimusic.player.wave2.Tier2HalQualification = withContext(Dispatchers.Main.immediate) {
        val rejected = org.michimusic.player.wave2.Tier2HalQualification.REJECTED
        val uncertain = org.michimusic.player.wave2.Tier2HalQualification.CLEANUP_UNCERTAIN
        val manager = usbDacManager ?: return@withContext rejected
        if (android.os.Build.VERSION.SDK_INT !in 34..36 || !canonicalRendererInstalled || controllerReleased || exclusiveLabTransition || halQualificationBlocked() ||
            exclusiveLabEverRequested || usbLabEntry != null || tier2LabEntry != null || !bindingCurrent() ||
            !manager.hasNoTier2LabHistory() || player.mediaItemCount <= 0 || manager.isRecoveryRequired ||
            PlayerDependencies.rtpPcmAudioTap?.isEnabled == true ||
            PlayerDependencies.audioModeManager?.currentMode?.value != org.michimusic.core.models.AudioProcessingMode.TRANSPARENT)
            return@withContext rejected
        val expected = manager.captureTier2LabConsentContext()?.takeIf {
            it.deviceId == deviceId && it.routeGeneration == routeGeneration
        } ?: return@withContext rejected
        val occurrence = captureStallOccurrence() ?: return@withContext rejected
        val owner = PlayerDependencies.outputAuthority.value
        val evidence = PlayerDependencies.playbackEvidenceOccurrence.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        if (!owner.isLocal || owner.endpointId != "local_phone" || !intent.localAllowed || intent.pending)
            return@withContext rejected
        val provider = switchingOutputProvider
        val cancelEpoch = manualStallCancellationGeneration.get()
        val queueEpoch = queueGeneration.get()
        exclusiveLabTransition = true
        var stoppedByCommand = false
        var token: org.michimusic.player.wave2.Wave2NativeOutputReleaseFence.Reservation? = null
        var result = rejected
        var cleanupConfirmed = false
        var cleanupHandle: org.michimusic.player.wave2.Wave2NativeOutputReleaseFence.CleanupHandle? = null
        fun liveSnapshot() = !controllerReleased && exclusiveLabTransition && bindingCurrent() && switchingOutputProvider === provider &&
            manualStallCancellationGeneration.get() == cancelEpoch && queueGeneration.get() == queueEpoch &&
            PlayerDependencies.outputAuthority.value == owner && PlayerDependencies.playbackEvidenceOccurrence.value == evidence &&
            manager.manualStallRouteGeneration == routeGeneration && !manager.isRecoveryRequired &&
            PlayerDependencies.rtpPcmAudioTap?.isEnabled != true &&
            PlayerDependencies.audioModeManager?.currentMode?.value == org.michimusic.core.models.AudioProcessingMode.TRANSPARENT &&
            org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(intent.generation)
        fun stopped() = liveSnapshot() && !player.playWhenReady && player.playbackState == Player.STATE_IDLE &&
            occurrence.remainsTheSame(captureStallOccurrence())
        try {
            val available = withContext(Dispatchers.IO) { manager.canQualifyTier2Profile(expected, profile) }
            if (!available || !liveSnapshot() || !occurrence.remainsTheSame(captureStallOccurrence())) return@withContext rejected
            sensitiveResumeRequiresGesture = true
            stoppedByCommand = true
            player.pause(); player.stop()
            val barrier = kotlinx.coroutines.CompletableDeferred<Unit>()
            player.createMessage { _, _ -> barrier.complete(Unit) }.send()
            if (kotlinx.coroutines.withTimeoutOrNull(2_500L) { barrier.await(); true } != true || !stopped())
                return@withContext rejected
            val frozen = kotlinx.coroutines.withTimeoutOrNull(2_500L) {
                while (token == null && stopped()) {
                    token = provider.freezeForHalQualification()
                    if (token == null) delay(25L)
                }
                token != null
            } == true
            if (!frozen) return@withContext rejected
            val reservation = requireNotNull(token)
            val handle = provider.qualificationCleanupHandle(reservation) ?: return@withContext rejected
            cleanupHandle = handle
            if (!stopped()) return@withContext rejected
            // The mutation and owned cleanup must finish even if Compose cancels
            // its coroutine. If any exception escapes, retain global quarantine.
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                result = uncertain
                result = manager.qualifyTier2ForStoppedOwner(expected, profile, handle) {
                    liveSnapshot() && provider.stoppedReservationCurrent(reservation)
                }
            }
            if (result != uncertain) {
                // A successful HAL clear is not proof that the exact process
                // reservation was returned. Keep it recoverable if thaw fails.
                if (org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared.isQuiescent() &&
                    provider.resumeAndroidAllocation(reservation)) token = null
                else {
                    // Leave the exact token for the finally block to publish.
                    result = uncertain
                    cleanupConfirmed = true
                }
            }
            if (result == uncertain || stopped()) result else rejected
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: RuntimeException) {
            Log.w(TAG, "HAL qualification rejected or cleanup uncertain", error)
            if (result == uncertain) uncertain else rejected
        } finally {
            // Retain the original owner + provider + token even if the UI
            // cancels. Only verified cleanup may release this quarantine.
            token?.let { reserved ->
                if (result == uncertain || !org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared.isQuiescent() ||
                    !provider.resumeAndroidAllocation(reserved)) {
                    val handle = cleanupHandle ?: provider.qualificationCleanupHandle(reserved)
                    // If the exact handle cannot be recovered, the process
                    // reservation still fails closed. Never replace another ticket.
                    if (handle == null || !HalRecovery.slot.retain(HalQualificationQuarantine(
                            manager, handle, cleanupConfirmed || result != uncertain))) {
                        Log.w(TAG, "HAL recovery capability unavailable; allocation remains blocked")
                    }
                }
            }
            exclusiveLabTransition = false
            if (stoppedByCommand && !controllerReleased && player.playWhenReady) player.pause()
        }
    }

    /** Explicit cleanup retry. It cannot negotiate a profile, create an output,
     * authorize listening, or play. A canonical successor may coordinate only
     * cleanup through the original manager and exact fence capability. */
    internal suspend fun recoverHalQualificationCleanup(manager: UsbDacManager,
        bindingCurrent: () -> Boolean): Boolean = withContext(Dispatchers.Main.immediate) {
        val ticket = HalRecovery.slot.peek() ?: return@withContext false
        if (controllerReleased || !canonicalRendererInstalled || exclusiveLabTransition || exclusiveLabEverRequested ||
            usbLabEntry != null || tier2LabEntry != null ||
            usbDacManager !== manager || !bindingCurrent() || !ticket.handle.isCurrent()) return@withContext false
        val currentProvider = switchingOutputProvider
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        if (!owner.isLocal || owner.endpointId != "local_phone" || !intent.localAllowed || intent.pending) return@withContext false
        val cancelEpoch = manualStallCancellationGeneration.get()
        val queueEpoch = queueGeneration.get()
        val claim = HalRecovery.slot.claim(ticket) ?: return@withContext false
        exclusiveLabTransition = true
        sensitiveResumeRequiresGesture = true
        fun current() = !controllerReleased && canonicalRendererInstalled && exclusiveLabTransition &&
            HalRecovery.slot.current(ticket, claim) && bindingCurrent() && switchingOutputProvider === currentProvider &&
            PlayerDependencies.usbDacManager === manager && PlayerDependencies.outputAuthority.value == owner &&
            manualStallCancellationGeneration.get() == cancelEpoch && queueGeneration.get() == queueEpoch &&
            org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(intent.generation) &&
            ticket.handle.isCurrent()
        fun stopped() = current() && !player.playWhenReady && player.playbackState == Player.STATE_IDLE
        try {
            player.pause(); player.stop()
            val barrier = kotlinx.coroutines.CompletableDeferred<Unit>()
            player.createMessage { _, _ -> barrier.complete(Unit) }.send()
            if (kotlinx.coroutines.withTimeoutOrNull(2_500L) { barrier.await(); true } != true || !stopped()) return@withContext false
            if (!ticket.cleanupConfirmed) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    // Call the original owner even after a manager replacement;
                    // the successor never receives the old runtime or lease.
                    ticket.cleanupConfirmed = ticket.manager.retryStoppedTier2QualificationCleanup(ticket.handle) { current() }
                }
            }
            if (!ticket.cleanupConfirmed || !stopped() ||
                !org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared.isQuiescent() ||
                !ticket.handle.thawAfterVerifiedCleanup()) return@withContext false
            HalRecovery.slot.complete(ticket, claim)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: RuntimeException) {
            Log.w(TAG, "HAL qualification cleanup retry failed", error)
            false
        } finally {
            HalRecovery.slot.release(ticket, claim)
            exclusiveLabTransition = false
            if (!controllerReleased && player.playWhenReady) player.pause()
        }
    }

    /** UI preflight only. The existing transaction revalidates everything after consent. */
    internal fun tier2UiProfileAllowed(profile: org.michimusic.player.wave2.Tier2MixerProfileSpec): Boolean {
        if (captureTier2LabConsent() == null || !Wave2ExclusiveLabAccess.tier2ProfileAllowed(profile) || android.os.Build.VERSION.SDK_INT !in 34..35 ||
            player.volume != 1f || player.skipSilenceEnabled ||
            player.playbackParameters != androidx.media3.common.PlaybackParameters.DEFAULT ||
            PlayerDependencies.rtpPcmAudioTap?.isEnabled == true) return false
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        if (!intent.localAllowed || intent.pending || player.mediaItemCount <= 0) return false
        val source = player.audioFormat ?: return false
        return org.michimusic.player.wave2.Wave2Tier2PcmContract.sourceMatches(
            source.sampleMimeType, source.pcmEncoding, source.sampleRate, source.channelCount, profile,
            org.michimusic.player.wave2.Wave2PrecisionSinkFactory.isPrecisionEnabled())
    }

    internal fun ownsTier2UiEntry(entry: org.michimusic.player.wave2.Wave2Tier2LabEntry) = tier2LabEntry === entry
    internal fun isTier2UiEntryCurrent(entry: org.michimusic.player.wave2.Wave2Tier2LabEntry) =
        !controllerReleased && ownsTier2UiEntry(entry) && tier2LabCurrent()
    internal fun cancelTier2FromUi(entry: org.michimusic.player.wave2.Wave2Tier2LabEntry) {
        entry.revoke()
        if (controllerReleased || !ownsTier2UiEntry(entry)) return
        sensitiveResumeRequiresGesture = true
        usbDacManager?.clearTier2BitPerfect(entry.consent.deviceId)
        player.pause(); player.stop()
    }

    /** Explicit in-process laboratory action. Never called by hotplug, saved prefs,
     * MediaSession Play or the production mixer. Stop, wait for the playback-thread
     * barrier and exact native release receipts, then negotiate HAL off-main.
     * No timeout or user consent can manufacture a native release receipt. */
    @androidx.annotation.RequiresApi(34)
    internal suspend fun prepareTier2FromLab(entry: org.michimusic.player.wave2.Wave2Tier2LabEntry): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val manager = usbDacManager ?: return@withContext false
            if (!Wave2ExclusiveLabAccess.tier2AdmissionEnabled(entry) ||
                android.os.Build.VERSION.SDK_INT !in 34..35 || controllerReleased || exclusiveLabTransition || exclusiveLabEverRequested || halQualificationBlocked() ||
                manager.captureTier2LabConsentContext() != entry.consent || !entry.consume()) return@withContext false
            val occurrence = captureStallOccurrence() ?: return@withContext false
            val owner = PlayerDependencies.outputAuthority.value
            val evidence = PlayerDependencies.playbackEvidenceOccurrence.value
            val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
            val cancelEpoch = manualStallCancellationGeneration.get()
            val queueEpoch = queueGeneration.get()
            if (!owner.isLocal || owner.endpointId != "local_phone" || !intent.localAllowed || intent.pending ||
                manager.isRecoveryRequired || player.mediaItemCount <= 0 || player.volume != 1f ||
                PlayerDependencies.rtpPcmAudioTap?.isEnabled == true ||
                PlayerDependencies.audioModeManager?.currentMode?.value != org.michimusic.core.models.AudioProcessingMode.TRANSPARENT ||
                player.playbackParameters != androidx.media3.common.PlaybackParameters.DEFAULT) return@withContext false
            // Native raw integer PCM only; stock remains restricted to PCM16.
            val source = player.audioFormat ?: return@withContext false
            if (!org.michimusic.player.wave2.Wave2Tier2PcmContract.sourceMatches(
                    source.sampleMimeType, source.pcmEncoding, source.sampleRate, source.channelCount, entry.profile,
                    org.michimusic.player.wave2.Wave2PrecisionSinkFactory.isPrecisionEnabled()) ||
                player.skipSilenceEnabled) return@withContext false
            exclusiveLabEverRequested = true
            exclusiveLabTransition = true
            sensitiveResumeRequiresGesture = true
            tier2LabEntry = entry
            var token: org.michimusic.player.wave2.Wave2NativeOutputReleaseFence.Reservation? = null
            var prepared = false
            fun liveSnapshot() = !controllerReleased && tier2LabEntry === entry &&
                Wave2ExclusiveLabAccess.tier2AdmissionEnabled(entry) &&
                manualStallCancellationGeneration.get() == cancelEpoch && queueGeneration.get() == queueEpoch &&
                PlayerDependencies.outputAuthority.value == owner && PlayerDependencies.playbackEvidenceOccurrence.value == evidence &&
                manager.manualStallRouteGeneration == entry.consent.routeGeneration && !manager.isRecoveryRequired &&
                PlayerDependencies.rtpPcmAudioTap?.isEnabled != true &&
                PlayerDependencies.audioModeManager?.currentMode?.value == org.michimusic.core.models.AudioProcessingMode.TRANSPARENT &&
                org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(intent.generation)
            fun mainStillStopped() = exclusiveLabTransition && liveSnapshot() && !player.playWhenReady && player.playbackState == Player.STATE_IDLE &&
                player.volume == 1f && !player.skipSilenceEnabled &&
                player.playbackParameters == androidx.media3.common.PlaybackParameters.DEFAULT &&
                occurrence.remainsTheSame(captureStallOccurrence())
            try {
                player.pause()
                player.stop()
                val barrier = kotlinx.coroutines.CompletableDeferred<Unit>()
                player.createMessage { _, _ -> barrier.complete(Unit) }.send()
                if (kotlinx.coroutines.withTimeoutOrNull(2_500L) { barrier.await(); true } != true || !mainStillStopped())
                    return@withContext false
                token = kotlinx.coroutines.withTimeoutOrNull(2_500L) {
                    var acquired: org.michimusic.player.wave2.Wave2NativeOutputReleaseFence.Reservation? = null
                    while (acquired == null && mainStillStopped()) {
                        acquired = switchingOutputProvider.freezeStoppedAndroidOutput()
                        if (acquired == null) delay(25L)
                    }
                    acquired
                } ?: return@withContext false
                val reservation = requireNotNull(token)
                if (!mainStillStopped()) return@withContext false
                val accepted = withContext(Dispatchers.IO) {
                    if (!liveSnapshot() || !switchingOutputProvider.stoppedReservationCurrent(reservation) ||
                        !entry.refreshVolume { android.os.SystemClock.elapsedRealtime() }) false
                    else manager.prepareTier2ForStoppedOwner(
                        org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Request(
                            entry.consent, android.os.Build.VERSION.SDK_INT, entry.profile,
                            explicitUserConsent = true, hardwareVolumeVerified = true,
                            rendererStopped = true, transparentNoDsp = true, singleUsbRoute = true),
                        safetyCurrent = { entry.cachedSafetyCurrent(android.os.SystemClock.elapsedRealtime()) },
                    ) { liveSnapshot() && switchingOutputProvider.stoppedReservationCurrent(reservation) }
                }
                prepared = accepted && mainStillStopped() && switchingOutputProvider.stoppedReservationCurrent(reservation) &&
                    entry.cachedSafetyCurrent(android.os.SystemClock.elapsedRealtime())
                if (prepared) {
                    tier2LabLive = { liveSnapshot() && manager.isTier2LabAdmissionCurrent(entry.consent) }
                    monitorExclusiveLab(::tier2LabCurrent, {
                        entry.refreshVolume { android.os.SystemClock.elapsedRealtime() } &&
                            manager.renewTier2HalEvidence(entry.consent)
                    }) {
                        entry.revoke()
                        manager.clearTier2BitPerfect(entry.consent.deviceId)
                        sensitiveResumeRequiresGesture = true
                        player.pause(); player.stop()
                    }
                }
                prepared
            } finally {
                if (!prepared) { entry.revoke(); manager.clearTier2BitPerfect(entry.consent.deviceId) }
                token?.let { switchingOutputProvider.resumeAndroidAllocation(it) }
                exclusiveLabTransition = false
                // A separately authorized fresh Play is still required; never auto-resume.
                if (!controllerReleased && player.playWhenReady) player.pause()
            }
        }

    /** Shared USBFS composition in the actual renderer. Lab and distribution have
     * separate admission authorities; neither may revive an uncertain swap. */
    internal suspend fun prepareUsbFromLab(entry: org.michimusic.player.wave2.Wave2UsbLabEntry): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val manager = usbDacManager ?: return@withContext false
            if (!Wave2ExclusiveLabAccess.usbAdmissionEnabled(entry) || controllerReleased || exclusiveLabTransition || exclusiveLabEverRequested || halQualificationBlocked() ||
                !org.michimusic.player.wave2.Wave2PrecisionSinkFactory.isPrecisionEnabled() ||
                !manager.hasNoTier2LabHistory() || manager.captureTier2LabConsentContext() != entry.consent ||
                !entry.consume(precision = true)) return@withContext false
            val occurrence = captureStallOccurrence() ?: return@withContext false
            val expectedPeriodUid = captureUsbRendererPeriodUid() ?: return@withContext false
            val owner = PlayerDependencies.outputAuthority.value
            val evidence = PlayerDependencies.playbackEvidenceOccurrence.value
            val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
            val cancelEpoch = manualStallCancellationGeneration.get()
            val queueEpoch = queueGeneration.get()
            if (!owner.isLocal || owner.endpointId != "local_phone" || !intent.localAllowed || intent.pending ||
                manager.isRecoveryRequired || player.mediaItemCount <= 0 || player.volume != 1f ||
                PlayerDependencies.rtpPcmAudioTap?.isEnabled == true ||
                PlayerDependencies.audioModeManager?.currentMode?.value != org.michimusic.core.models.AudioProcessingMode.TRANSPARENT ||
                player.playbackParameters != androidx.media3.common.PlaybackParameters.DEFAULT) return@withContext false
            // Only the precision sink has the exclusive integer path without a ramp.
            // Do not infer a raw decoder format from compressed source metadata.
            val sourceFormat = player.audioFormat ?: return@withContext false
            if (!usbEntryMatchesFormat(entry, sourceFormat) || captureUsbUiSource() != entry.source ||
                captureUsbCompressedSelection() !== entry.compressedSelection || player.skipSilenceEnabled) return@withContext false
            // Exact ALAC uses the ordinary operational-clock authority only. It
            // must not borrow a previously qualified independent FLAC session.
            val exactTag = Wave2CueSessionFactory.exactPcmTag(player.currentMediaItem)
            if ((exactTag is Wave2CueSessionFactory.ExactAlacTag || exactTag is Wave2CueSessionFactory.ExactRawTag) &&
                (!entry.production || !entry.usesOperationalClock)) return@withContext false
            // The probe is not a playback grant. It must still be live at this stopped
            // handoff boundary; pause/stop will invalidate it. The replacement renderer
            // independently verifies the source signature and actual integer PCM.
            val renderer = (0 until player.rendererCount).filter { player.getRendererType(it) == C.TRACK_TYPE_AUDIO }
                .singleOrNull()?.let { player.getRenderer(it) } ?: return@withContext false
            exclusiveLabEverRequested = true
            exclusiveLabTransition = true
            sensitiveResumeRequiresGesture = true
            usbLabEntry = entry
            usbReentryOccurrence = occurrence
            usbReentryInitialQueue = queueEpoch
            usbTerminalStopEntry = null
            val attempt = org.michimusic.player.wave2.Wave2UsbHandoffAttempt()
            usbHandoffAttempt = attempt
            usbHandoffReservation = null
            val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
            var token: org.michimusic.player.wave2.Wave2NativeOutputReleaseFence.Reservation? = null
            var prepared = false
            fun liveSnapshot() = Wave2ExclusiveLabAccess.usbAdmissionEnabled(entry) && !cancelled.get() && !controllerReleased && usbLabEntry === entry &&
                manualStallCancellationGeneration.get() == cancelEpoch && queueGeneration.get() == queueEpoch &&
                PlayerDependencies.outputAuthority.value == owner && PlayerDependencies.playbackEvidenceOccurrence.value == evidence &&
                manager.manualStallRouteGeneration == entry.consent.routeGeneration && !manager.isRecoveryRequired &&
                manager.hasNoTier2LabHistory() && PlayerDependencies.rtpPcmAudioTap?.isEnabled != true &&
                PlayerDependencies.audioModeManager?.currentMode?.value == org.michimusic.core.models.AudioProcessingMode.TRANSPARENT &&
                org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(intent.generation)
            fun mainStillStopped() = exclusiveLabTransition && liveSnapshot() && !player.playWhenReady && player.playbackState == Player.STATE_IDLE &&
                player.volume == 1f && !player.skipSilenceEnabled &&
                player.playbackParameters == androidx.media3.common.PlaybackParameters.DEFAULT &&
                occurrence.remainsTheSame(captureStallOccurrence()) && captureUsbRendererPeriodUid() == expectedPeriodUid &&
                player.pauseAtEndOfMediaItems
            try {
                player.pause(); player.stop()
                // Set on the stopped player BEFORE the playback-thread barrier/provider swap.
                // Keep it even for a rejected handoff until explicit clean Android recovery.
                player.setPauseAtEndOfMediaItems(true)
                val barrier = kotlinx.coroutines.CompletableDeferred<Unit>()
                player.createMessage { _, _ -> barrier.complete(Unit) }.send()
                if (kotlinx.coroutines.withTimeoutOrNull(2_500L) { barrier.await(); true } != true || !mainStillStopped()) return@withContext false
                token = kotlinx.coroutines.withTimeoutOrNull(2_500L) {
                    var acquired: org.michimusic.player.wave2.Wave2NativeOutputReleaseFence.Reservation? = null
                    while (acquired == null && mainStillStopped()) {
                        acquired = switchingOutputProvider.freezeStoppedAndroidOutput()
                        if (acquired == null) delay(25L)
                    }
                    acquired
                } ?: return@withContext false
                val reservation = requireNotNull(token)
                usbHandoffReservation = reservation
                // Release only our exact DEFAULT mixer preference before claiming USBFS.
                val ready = withContext(Dispatchers.IO) {
                    fun stoppedAuthority() = liveSnapshot() && switchingOutputProvider.stoppedReservationCurrent(reservation)
                    stoppedAuthority() && manager.clearOwnedDefaultMixerForExclusive(entry.consent, ::stoppedAuthority) &&
                        stoppedAuthority() && entry.refreshVolume { android.os.SystemClock.elapsedRealtime() }
                }
                if (!ready || !mainStillStopped()) return@withContext false
                // Preferred Android device is not a USBFS route. The new provider
                // rejects a subsequent Android-device request rather than falling back.
                player.setPreferredAudioDevice(null)
                val rawProof = captureUsbRawOccurrenceProof(entry)
                if (entry.compressedSelection?.rawExact == true && rawProof?.invoke() != true) return@withContext false
                val exactSourceFrames = captureUsbExactFrameBudget(entry)
                if (entry.production && entry.usesOperationalClock && player.currentPosition == 0L &&
                    Wave2CueSessionFactory.exactPcmTag(player.currentMediaItem) != null && exactSourceFrames == null)
                    return@withContext false
                val installed = kotlinx.coroutines.CompletableDeferred<Boolean>()
                check(attempt.queue())
                val message = player.createMessage { _, _ ->
                    if (!attempt.begin()) { installed.complete(false); return@createMessage }
                    var provider: org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider? = null
                    var rejectedCleanup = true
                    var handedOff = false
                    try {
                        if (liveSnapshot() && switchingOutputProvider.stoppedReservationCurrent(reservation)) {
                            provider = org.michimusic.player.wave2.Wave2UsbLabProviderFactory.open(context, entry, expectedPeriodUid, ::liveSnapshot, exactSourceFrames, rawProof) {
                                rejectedCleanup = it
                            }
                            if (provider != null && liveSnapshot() && switchingOutputProvider.stoppedReservationCurrent(reservation) && attempt.beginSwap()) {
                                usbLabLive = { liveSnapshot() && entry.current(android.os.SystemClock.elapsedRealtime()) }
                                // A late/failed setAudioOutputProvider may already have disposed the old provider.
                                // Mark terminal before delivery, and never revive Android on failure.
                                usbLabInstalled = true
                                usbLabProvider = provider
                                renderer.handleMessage(androidx.media3.exoplayer.Renderer.MSG_SET_AUDIO_OUTPUT_PROVIDER, provider)
                                usbLabHandoffConfirmed = true
                                handedOff = true
                            }
                        }
                    } catch (error: Exception) {
                        Log.w(TAG, "USB lab provider installation rejected", error)
                    } finally {
                        try {
                            if (!handedOff) {
                                val closing = provider
                                val clean = if (closing == null) rejectedCleanup else
                                    runCatching { closing.release(); closing.closeForExplicitAndroidRecovery() }.getOrDefault(false)
                                attempt.finishBeforeSwap(clean &&
                                    org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared.isQuiescent())
                            }
                        } finally { installed.complete(handedOff && usbLabCurrent()) }
                    }
                }.send()
                prepared = kotlinx.coroutines.withTimeoutOrNull(5_000L) { installed.await() } == true &&
                    mainStillStopped() && usbLabCurrent()
                if (!prepared) { cancelled.set(true); message.cancel() }
                else monitorExclusiveLab({ usbLabEntry === entry && usbLabCurrent() },
                    { entry.refreshVolume { android.os.SystemClock.elapsedRealtime() } }) {
                    entry.revoke()
                    if (usbLabEntry === entry) stopRevokedUsbLab()
                }
                prepared
            } finally {
                if (!prepared) {
                    cancelled.set(true)
                    attempt.cancelBeforeExecution()
                    entry.revoke()
                    if (!controllerReleased) stopRevokedUsbLab()
                }
                // Retain the fence after any attempted takeover. Only the explicit
                // recovery command may thaw it after a clean pre-swap rollback.
                exclusiveLabTransition = false
                if (!controllerReleased && player.playWhenReady) player.pause()
            }
        }

    /** Refresh on IO, monitor on main independently so a hung probe cannot
     * extend permission. Never restart on renewal or after revocation. */
    private fun monitorExclusiveLab(current: () -> Boolean, refresh: () -> Boolean, stop: () -> Unit) {
        controllerScope.launch {
            val renewal = controllerScope.launch(Dispatchers.IO) {
                while (!controllerReleased && current()) {
                    delay(500L)
                    if (!current() || !refresh()) break
                }
            }
            try {
                while (!controllerReleased && current() && player.volume == 1f && !player.skipSilenceEnabled &&
                    player.playbackParameters == androidx.media3.common.PlaybackParameters.DEFAULT) delay(100L)
                if (!controllerReleased) stop()
            } finally { renewal.cancel() }
        }
    }

    private fun captureUsbAlbumQueue(): List<UsbHotplugRecoveryIdentity>? {
        if (player.mediaItemCount !in 1..4096) return null
        return (0 until player.mediaItemCount).map { index ->
            val item = player.getMediaItemAt(index)
            if ((item.clippingConfiguration != androidx.media3.common.MediaItem.ClippingConfiguration.UNSET &&
                    !Wave2CueExactMediaSourceFactory.isExact(item)) ||
                item.localConfiguration?.drmConfiguration != null || item.localConfiguration?.adsConfiguration != null) return null
            captureStallOccurrence(index) ?: return null
        }
    }
    /** Capture Media3's actual window traversal with repeat OFF to obtain a
     * finite permutation. Repeat policy is bound separately and cannot change
     * during a pending USB transition. A malformed traversal fails closed.
     */
    private fun captureUsbAlbumOrder(): UsbAlbumContinuation.Order? {
        val timeline = player.currentTimeline
        val count = player.mediaItemCount
        if (count !in 1..4096 || timeline.windowCount != count ||
            (0 until count).any { captureUsbSinglePeriodUid(timeline, it) == null }) return null
        val shuffled = player.shuffleModeEnabled
        val repeat = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> UsbAlbumContinuation.Order.Repeat.OFF
            Player.REPEAT_MODE_ONE -> UsbAlbumContinuation.Order.Repeat.ONE
            Player.REPEAT_MODE_ALL -> UsbAlbumContinuation.Order.Repeat.ALL
            else -> return null
        }
        val indices = ArrayList<Int>(count)
        val seen = BooleanArray(count)
        var index = timeline.getFirstWindowIndex(shuffled)
        while (index != C.INDEX_UNSET) {
            if (index !in 0 until count || seen[index]) return null
            seen[index] = true
            indices.add(index)
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, shuffled)
        }
        return UsbAlbumContinuation.Order(indices, repeat, shuffled).takeIf { it.valid(count) }
    }
    private fun usbAlbumStamp(): UsbAlbumContinuation.Stamp? {
        val manager = usbDacManager ?: return null
        if (manager.isRecoveryRequired || manager.speakerRecoveryPendingDeviceId != null) return null
        return UsbAlbumContinuation.Stamp(queueGeneration.get(), manualStallCancellationGeneration.get(), manager.manualStallRouteGeneration)
    }
    private fun usbAlbumLive(plan: UsbAlbumContinuation<org.michimusic.player.wave2.Wave2UsbLabEntry>): Boolean {
        val stamp = usbAlbumStamp() ?: return false
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        return usbAlbumContinuation === plan && !controllerReleased && !halQualificationBlocked() &&
            player.pauseAtEndOfMediaItems && captureUsbRendererPeriodUid() != null &&
            owner.isLocal && owner.endpointId == "local_phone" && intent.localAllowed && !intent.pending &&
            PlayerDependencies.rtpPcmAudioTap?.isEnabled != true &&
            PlayerDependencies.audioModeManager?.currentMode?.value == org.michimusic.core.models.AudioProcessingMode.TRANSPARENT &&
            player.volume == 1f && !player.skipSilenceEnabled && player.playerError == null &&
            player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            player.playbackParameters == androidx.media3.common.PlaybackParameters.DEFAULT &&
            plan.matches(captureUsbAlbumQueue(), stamp, captureUsbAlbumOrder())
    }
    private fun cancelUsbAlbumContinuation() {
        val plan = usbAlbumContinuation ?: return
        usbAlbumContinuation = null
        if (plan.pendingBoundary() != null) manualStallCancellationGeneration.incrementAndGet()
        plan.cancel()
        // Cancelling continuation is NOT permission to read the next window.
        // Clear pause-at-end only after explicit, acknowledged Android recovery.
    }
    /** ONLY from the origin-checked user Play. The next boundary is not a new Play origin. */
    private fun armUsbAlbumContinuation(entry: org.michimusic.player.wave2.Wave2UsbLabEntry) {
        cancelUsbAlbumContinuation()
        if (!entry.production || entry.allowImplicitFeedbackCapture || !isUsbUiEntryCurrent(entry) ||
            !player.pauseAtEndOfMediaItems || captureUsbRendererPeriodUid() == null) return
        val cue = Wave2CueSessionFactory.exactPcmTag(player.currentMediaItem)
        // Partial resumes cannot authorize a whole CUE window. A raw preflight
        // may arm a provisional plan only; actual PCM and natural EOS must still
        // corroborate its budget before any internal seek or new transport.
        if (cue != null && (player.currentPosition != 0L || captureUsbExactFrameBudget(entry) == null)) return
        if (cue is Wave2CueSessionFactory.ExactNativeTag &&
            cue.expectedFrames(entry.compressedSelection?.signature) == null) return
        val queue = captureUsbAlbumQueue() ?: return
        val current = captureStallOccurrence() ?: return
        val stamp = usbAlbumStamp() ?: return
        val order = captureUsbAlbumOrder() ?: return
        val plan = UsbAlbumContinuation.begin(queue, current, entry, stamp, order) ?: return
        usbAlbumContinuation = plan
        if (!usbAlbumLive(plan)) cancelUsbAlbumContinuation()
    }
    internal fun isUsbAlbumBoundaryPending(): Boolean = usbAlbumContinuation?.pendingBoundary() != null
    internal fun isUsbAlbumReentryAuthorized(previous: org.michimusic.player.wave2.Wave2UsbLabEntry,
        anchor: UsbReentryAnchor): Boolean {
        val plan = usbAlbumContinuation ?: return false
        val boundary = plan.pendingBoundary() ?: return false
        return boundary.previous === previous && usbAlbumLive(plan) &&
            anchor.differentOccurrence == (boundary.from.queueIndex != boundary.target.queueIndex) &&
            plan.canRebuild(boundary, anchor.occurrence) && anchor.positionMs == 0L && usbLabEntry === previous &&
            captureUsbReentryAnchor(previous, true) == anchor
    }
    /** A natural Media3 end-pause is necessary but insufficient: require an exact
     * terminal host receipt and stopped playback-thread barrier before seeking.
     * No resume after errors, focus loss, disconnect or ambiguous callback order. */
    private fun handleUsbAlbumBoundary(): Boolean {
        val plan = usbAlbumContinuation ?: return false
        val previous = usbLabEntry ?: return false
        if (!usbAlbumLive(plan) || previous.interruptionReason() != null || player.playWhenReady ||
            usbResumeInProgress || exclusiveLabTransition || !usbLabInstalled || !usbLabHandoffConfirmed) return false
        val provider = usbLabProvider ?: return false
        val exactCue = Wave2CueSessionFactory.exactPcmTag(player.currentMediaItem)
        val signature = previous.compressedSelection?.signature
        val source = previous.source
        // Snapshot the actually observed budget before teardown or nonce renewal;
        // never use a metadata-only proposal as evidence of completed PCM.
        val expectedCueFrames = when (exactCue) {
            is Wave2CueSessionFactory.ExactNativeTag -> exactCue.expectedFrames(signature)
            is Wave2CueSessionFactory.ExactRawTag -> exactCue.expectedFrames(signature, source.sampleRateHz,
                source.channelCount, source.encoding.validBits)
            null -> null
        }
        if (exactCue != null && expectedCueFrames == null) return false
        val boundary = plan.claimEnd(previous, captureStallOccurrence()) ?: return false
        previous.interrupt("Fin de pista · transición USB")
        stopRevokedUsbLab()
        controllerScope.launch(Dispatchers.Main) {
            var fresh: org.michimusic.player.wave2.Wave2UsbLabEntry? = null
            var committed = false
            var ownsResumeLatch = false
            fun pending() = usbAlbumLive(plan) && plan.pendingBoundary() === boundary &&
                !player.playWhenReady && player.playbackState == Player.STATE_IDLE
            try {
                if (!pending() || usbLabEntry !== previous || usbLabProvider !== provider ||
                    !boundary.from.remainsTheSame(captureStallOccurrence())) return@launch
                val closed = kotlinx.coroutines.CompletableDeferred<Boolean>()
                player.createMessage { _, _ ->
                    closed.complete(runCatching { usbLabEntry === previous && usbLabProvider === provider &&
                        provider.closeForExplicitAndroidRecovery() }.getOrDefault(false))
                }.send()
                if (kotlinx.coroutines.withTimeoutOrNull(2_500L) { closed.await() } != true || !pending() ||
                    usbLabEntry !== previous || !boundary.from.remainsTheSame(captureStallOccurrence())) return@launch
                val receipt = previous.terminalPcmSnapshot()
                val wireFrameBytes = previous.source.channelCount * previous.wireSubslotBytes
                val complete = if (exactCue == null) receipt?.completeHostTransferForContinuation(wireFrameBytes) == true
                    else receipt?.completeExactHostTransferForContinuation(wireFrameBytes, expectedCueFrames) == true
                if (!plan.requestSeek(boundary, complete) || !pending()) return@launch
                player.seekTo(boundary.target.queueIndex, 0L)
                // Media3 may deliver the position and the onEvents batch asynchronously.
                // Only the exact internally requested SEEK may authorize the replacement.
                val observed = kotlinx.coroutines.withTimeoutOrNull(1_000L) {
                    while (pending() && !plan.canRebuild(boundary, captureStallOccurrence())) delay(10L)
                    pending() && plan.canRebuild(boundary, captureStallOccurrence())
                } == true
                if (!observed || player.currentPosition != 0L || usbLabEntry !== previous) return@launch
                val anchor = captureUsbReentryAnchor(previous, true) ?: return@launch
                if (!isUsbAlbumReentryAuthorized(previous, anchor)) return@launch
                usbResumeInProgress = true
                ownsResumeLatch = true
                fresh = Wave2UsbExclusiveUiControls.reprepareForAlbumContinuation(this@PlayerController, previous, anchor, context)
                val replacement = fresh ?: return@launch
                if (!pending() || !isUsbUiEntryCurrent(replacement) || player.currentPosition != 0L ||
                    !plan.commit(boundary, replacement, captureStallOccurrence())) return@launch
                usbResumeInProgress = false
                ownsResumeLatch = false
                fun stillAuthorized() = usbAlbumLive(plan) && plan.owns(replacement, captureStallOccurrence()) &&
                    isUsbUiEntryCurrent(replacement) && usbDacManager?.captureUsbReentryContext(replacement.consent) == anchor.consent
                if (!stillAuthorized()) return@launch
                player.prepare()
                if (!stillAuthorized() || player.playWhenReady) return@launch
                sensitiveResumeRequiresGesture = false
                player.play()
                committed = stillAuthorized() && player.playWhenReady && !sensitiveResumeRequiresGesture
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: RuntimeException) { Log.w(TAG, "USB album continuation rejected", error) }
            finally {
                if (ownsResumeLatch) usbResumeInProgress = false
                if (!committed && !controllerReleased) {
                    val ownsFailedTransition = usbAlbumContinuation === plan || usbLabEntry === previous ||
                        (fresh != null && usbLabEntry === fresh)
                    if (usbAlbumContinuation === plan) cancelUsbAlbumContinuation()
                    fresh?.takeIf { ownsUsbUiEntry(it) }?.let { cancelUsbFromUi(it) }
                    if (ownsFailedTransition) {
                        sensitiveResumeRequiresGesture = true
                        if (player.playWhenReady) player.pause()
                    }
                }
            }
        }
        return true
    }
    /** USB errors cannot enter the ordinary service error-skip/play path. */
    internal fun onUsbPlaybackError(): Boolean {
        if (controllerReleased || usbLabEntry == null) return false
        invalidateManualStallTicket()
        stopRevokedUsbLab()
        return true
    }

    private fun stopRevokedUsbLab() {
        val entry = usbLabEntry ?: return
        entry.revoke()
        sensitiveResumeRequiresGesture = true
        // Main-thread idempotence: pause/stop can synchronously notify listeners.
        if (usbTerminalStopEntry === entry) return
        usbTerminalStopEntry = entry
        player.pause(); player.stop()
        // Capture exact attempt; a late stop message cannot close a replacement.
        player.createMessage { _, _ ->
            if (usbLabEntry === entry) usbLabProvider?.revoke()
        }.send()
    }

    /** Called synchronously by the existing MediaSession player gate, before any raw Play. */
    internal fun requiresSensitivePlayAuthorization(): Boolean = usbResumeInProgress || exclusiveLabTransition || halQualificationBlocked() || exclusiveLabRevoked() || speakerRecoveryRearming || sensitiveResumeRequiresGesture ||
        usbDacManager?.isRecoveryRequired == true || usbDacManager?.speakerRecoveryPendingDeviceId != null

    /**
     * Non-consuming authority check before a local queue mutation.
     *
     * A queue install is not audible by itself, but it must still never replace the
     * engine queue after the output authority moved away from this local phone or a
     * pending handoff revoked local intent. Sensitive recovery additionally requires
     * an explicit human origin; the one-shot lease is consumed only by the final
     * [admitLocalPlay], never by this preflight.
     */
    internal fun preflightLocalQueueMutation(origin: PlayCommandOrigin): Boolean {
        if (controllerReleased) return false
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        return localQueueMutationAdmitted(
            origin = origin,
            ownerIsLocal = owner.isLocal,
            ownerEndpointId = owner.endpointId,
            intentLocalAllowed = intent.localAllowed,
            intentPending = intent.pending,
            sensitiveRoute = requiresSensitivePlayAuthorization(),
        )
    }

    /**
     * One admission for local UI9 queue playback and direct engine resumes.
     *
     * MediaSession commands pass through [Wave2MediaSessionPlayGatePlayer]; local
     * UI9 commands reach ExoPlayer directly and therefore need this same Mega Wave
     * route/USB/manual-stall authority before any Play. A false result never means
     * "pause": sensitive recovery or a one-shot manual-stall retry may own the
     * final Play, and the caller must not overwrite it.
     */
    @Volatile internal var lastLocalPlayRejectionReason: LocalPlayRejectionReason? = null
        private set

    private fun logRecovery(message: String) {
        if (BuildConfig.DEBUG) Log.d(TAG, message)
    }

    private fun rejectLocalPlay(reason: LocalPlayRejectionReason): LocalPlayAdmission {
        lastLocalPlayRejectionReason = reason
        logRecovery("AOR_RECOVERY_REJECT reason=${reason.name} t=${android.os.SystemClock.elapsedRealtime()}")
        return LocalPlayAdmission.Rejected
    }

    private fun revokeLocalPlay(reason: LocalPlayRejectionReason): LocalPlayAdmission {
        lastLocalPlayRejectionReason = reason
        logRecovery("AOR_RECOVERY_REVOKE reason=${reason.name} t=${android.os.SystemClock.elapsedRealtime()}")
        return LocalPlayAdmission.Revoked
    }

    internal fun admitLocalPlay(origin: PlayCommandOrigin): LocalPlayAdmission {
        if (!speakerRecoveryRearming) lastLocalPlayRejectionReason = null
        if (controllerReleased) return revokeLocalPlay(LocalPlayRejectionReason.SERVICE_DISCONNECTED)
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        if (!owner.isLocal || owner.endpointId != "local_phone") {
            return rejectLocalPlay(LocalPlayRejectionReason.OWNER_CHANGED)
        }
        if (!intent.localAllowed || intent.pending) {
            return rejectLocalPlay(LocalPlayRejectionReason.QUEUE_SNAPSHOT_STALE)
        }
        if (player.mediaItemCount <= 0) {
            return rejectLocalPlay(LocalPlayRejectionReason.OCCURRENCE_CHANGED)
        }
        if (requiresSensitivePlayAuthorization()) {
            // AOR-AUD-01: Consuming Wave2InAppManualPlayLease proves a genuine in-app
            // human tap — if false, demote origin (matching Wave2MediaSessionPlayGatePlayer)
            // so double-taps or unleased internal callers fail closed with GESTURE_REQUIRED.
            val effectiveOrigin = if (originMayConsumeSensitivePlayLease(origin)) {
                val mgr = usbDacManager
                val consumed = if (mgr != null) {
                    Wave2InAppManualPlayLease.consume(
                        android.os.SystemClock.elapsedRealtime(),
                        ManualPlayLeaseContext(
                            ownerRevision = owner.revision,
                            routeGeneration = mgr.manualStallRouteGeneration,
                            attachGeneration = mgr.routeAttachGeneration,
                        ),
                    )
                } else {
                    Wave2InAppManualPlayLease.consume(android.os.SystemClock.elapsedRealtime())
                }
                if (!consumed) PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK else origin
            } else {
                origin
            }
            logRecovery("AOR_RECOVERY_ADMIT origin=${effectiveOrigin.name} recoveryRequired=${usbDacManager?.isRecoveryRequired} pendingSpeaker=${usbDacManager?.speakerRecoveryPendingDeviceId} t=${android.os.SystemClock.elapsedRealtime()}")
            return when (val outcome = onAuthorizedSensitivePlayResult(effectiveOrigin)) {
                SensitivePlayOutcome.Dispatched,
                SensitivePlayOutcome.Handled -> {
                    lastLocalPlayRejectionReason = null
                    LocalPlayAdmission.PlaybackHandled
                }
                SensitivePlayOutcome.Rejected -> LocalPlayAdmission.Rejected
                SensitivePlayOutcome.Revoked -> LocalPlayAdmission.Revoked
                is SensitivePlayOutcome.RecoveryPending ->
                    LocalPlayAdmission.RecoveryPending(outcome.transactionId)
            }
        }
        return when (onAuthorizedManualStallPlay(origin)) {
            ManualStallPlayOutcome.NO_TICKET -> {
                lastLocalPlayRejectionReason = null
                LocalPlayAdmission.Allowed
            }
            ManualStallPlayOutcome.RETRY_SUCCEEDED -> {
                lastLocalPlayRejectionReason = null
                LocalPlayAdmission.PlaybackHandled
            }
            ManualStallPlayOutcome.RETRY_REJECTED -> rejectLocalPlay(LocalPlayRejectionReason.PREPARE_FAILED)
        }
    }

    /** MediaSession Pause fence. A repeated pause or any unrelated invalidation
     * cancels a pending rebuild. Never preserve admission or volume receipts. */
    internal fun onUsbPlaybackPauseCommand() {
        val entry = usbLabEntry?.takeIf { !usbResumeInProgress && !exclusiveLabTransition &&
            it.production && usbLabInstalled && usbLabHandoffConfirmed && usbLabCurrent() && player.playWhenReady }
        invalidateManualStallTicket()
        usbResumeAfterPauseEntry = entry
    }

    internal fun isUsbResumePending(): Boolean = !controllerReleased && usbResumeInProgress

    /** Terminal result for a pending sensitive recovery, or null when unknown/expired. */
    internal fun sensitiveRecoveryTerminal(transactionId: Long): SensitiveRecoveryTerminal? =
        sensitiveRecoveryTransactions.terminal(transactionId)

    /** Await a recovery result only for the transaction this caller was given. */
    internal fun awaitSensitiveRecoveryTerminal(transactionId: Long) =
        sensitiveRecoveryTransactions.await(transactionId)

    /** Cancel before a normal MediaSession seek; the player still owns position.
     * Do not re-open or play from a discontinuity callback. */
    internal fun onUsbSeekCommand() {
        if (usbLabEntry != null || usbResumeInProgress || exclusiveLabTransition || halQualificationBlocked()) invalidateManualStallTicket()
    }

    /** Same-item absolute Seek is a controlled interruption, not a Play grant.
     * MediaSession delegates here only for explicit target overloads. Stop the old
     * transport first, then let Media3 own the position. Only its matching SEEK
     * discontinuity can arm a later separately authorized Play. */
    internal fun onUsbSameItemSeekCommand(index: Int, positionMs: Long): Boolean {
        val entry = usbLabEntry ?: return false
        val occurrence = captureStallOccurrence() ?: return false
        if (controllerReleased || exclusiveLabTransition || usbResumeInProgress || !entry.production ||
            entry.allowImplicitFeedbackCapture || !usbLabInstalled || !usbLabHandoffConfirmed ||
            usbLabRecoveryDeliveryAttempted || index != occurrence.queueIndex || positionMs < 0L ||
            positionMs == player.currentPosition || !player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) ||
            (player.duration != C.TIME_UNSET && positionMs > player.duration) ||
            usbReentryOccurrence?.remainsTheSame(occurrence) != true ||
            (!usbLabCurrent() && usbResumeAfterPauseEntry !== entry && usbSeekResumeIntent?.entry !== entry)) return false
        invalidateManualStallTicket()
        stopRevokedUsbLab()
        if (controllerReleased || usbLabEntry !== entry || !occurrence.remainsTheSame(captureStallOccurrence()) ||
            player.playWhenReady || player.playbackState != Player.STATE_IDLE) {
            Log.w(TAG, "USB seek stopped: target context or IDLE state changed")
            return true
        }
        val seek = UsbSeekResumeIntent(entry, occurrence, player.currentPosition, positionMs,
            manualStallCancellationGeneration.get(), queueGeneration.get())
        usbSeekResumeIntent = seek
        try { player.seekTo(positionMs) }
        catch (error: RuntimeException) {
            usbSeekResumeIntent = null
            usbResumeAfterSeekTarget = null
            usbResumeAfterPauseEntry = null
            Log.w(TAG, "USB seek rejected after controlled stop", error)
        }
        return true
    }

    internal fun nextSensitiveRecoveryTransaction(): Long = sensitiveRecoveryTransaction.incrementAndGet()

    /** Called exclusively from the origin-checked MediaSession Play command. */
    private fun resumeUsbAfterControlledPause(
        origin: PlayCommandOrigin,
        previous: org.michimusic.player.wave2.Wave2UsbLabEntry,
    ): Long? {
        if (usbResumeInProgress || usbResumeAfterPauseEntry !== previous || previous.allowImplicitFeedbackCapture) return null
        if (usbResumeAfterSeekTarget?.let { it != player.currentPosition } == true) {
            usbResumeAfterPauseEntry = null
            usbResumeAfterSeekTarget = null
            return null
        }
        val anchor = captureUsbReentryAnchor(previous) ?: return null
        val transaction = nextSensitiveRecoveryTransaction()
        sensitiveRecoveryTransactions.open(transaction)
        usbResumeAfterPauseEntry = null // one-shot; no automatic retries or focus resume
        usbResumeAfterSeekTarget = null
        usbResumeInProgress = true
        controllerScope.launch(Dispatchers.Main.immediate) {
            var replacement: org.michimusic.player.wave2.Wave2UsbLabEntry? = null
            var committed = false
            var dispatchedPlay = false
            var terminal: SensitiveRecoveryTerminal? = null
            var failure: Throwable? = null
            try {
                replacement = Wave2UsbExclusiveUiControls.reprepareForAuthorizedPlay(this@PlayerController, previous, anchor, context)
                val fresh = replacement ?: return@launch
                if (controllerReleased || usbLabEntry !== fresh || !isUsbUiEntryCurrent(fresh) ||
                    manualStallCancellationGeneration.get() != anchor.cancellation || queueGeneration.get() != anchor.queueEpoch ||
                    player.playWhenReady || player.playbackState != Player.STATE_IDLE || player.currentPosition != anchor.positionMs ||
                    usbDacManager?.captureUsbReentryContext(fresh.consent) != anchor.consent ||
                    usbReentryOccurrence?.remainsTheSame(captureStallOccurrence()) != true) return@launch
                // The synchronous sensitive-Play path performs its own full revalidation.
                // Clear only this in-flight latch, never the underlying route/gesture gate.
                usbResumeInProgress = false
                val dispatched = onAuthorizedSensitivePlayResult(origin)
                dispatchedPlay = dispatched == SensitivePlayOutcome.Dispatched
                committed = dispatchedPlay && isUsbUiEntryCurrent(fresh)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                terminal = SensitiveRecoveryTerminal.Cancelled(transaction)
                throw cancelled
            } catch (error: RuntimeException) {
                failure = error
                Log.w(TAG, "USB resume transaction rejected", error)
            } finally {
                sensitiveRecoveryLifecycle.settle(
                    transactionId = transaction,
                    explicit = terminal,
                    inputs = SensitiveRecoveryLifecycle.Inputs(
                        dispatched = dispatchedPlay,
                        released = controllerReleased,
                        prepared = replacement != null,
                        failure = failure,
                    ),
                    onSettled = { usbResumeInProgress = false },
                    cleanup = {
                        if (!committed && !controllerReleased) replacement?.let { cancelUsbFromUi(it) }
                    },
                )
            }
        }
        return transaction
    }

    internal fun onAuthorizedSensitivePlay(origin: PlayCommandOrigin) {
        onAuthorizedSensitivePlayResult(origin)
    }

    internal fun onAuthorizedSensitivePlayResult(origin: PlayCommandOrigin): SensitivePlayOutcome {
        val manager = usbDacManager ?: run {
            lastLocalPlayRejectionReason = LocalPlayRejectionReason.SERVICE_DISCONNECTED
            return SensitivePlayOutcome.Rejected
        }
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        if (controllerReleased) {
            lastLocalPlayRejectionReason = LocalPlayRejectionReason.SERVICE_DISCONNECTED
            return SensitivePlayOutcome.Revoked
        }
        if (speakerRecoveryRearming) {
            lastLocalPlayRejectionReason = LocalPlayRejectionReason.RECOVERY_IN_PROGRESS
            return SensitivePlayOutcome.Rejected
        }
        if (halQualificationBlocked()) {
            lastLocalPlayRejectionReason = LocalPlayRejectionReason.UNSUPPORTED_MODE
            return SensitivePlayOutcome.Rejected
        }
        if (player.mediaItemCount <= 0) {
            lastLocalPlayRejectionReason = LocalPlayRejectionReason.OCCURRENCE_CHANGED
            return SensitivePlayOutcome.Rejected
        }
        if (!intent.localAllowed ||
            !UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
                origin, owner.isLocal && owner.endpointId == "local_phone", intent.pending)) {
            lastLocalPlayRejectionReason = if (!owner.isLocal || owner.endpointId != "local_phone") {
                LocalPlayRejectionReason.OWNER_CHANGED
            } else {
                LocalPlayRejectionReason.GESTURE_REQUIRED
            }
            return SensitivePlayOutcome.Rejected
        }
        if (usbAlbumContinuation?.pendingBoundary() != null) {
            invalidateManualStallTicket()
            lastLocalPlayRejectionReason = LocalPlayRejectionReason.MODE_RELEASE_PENDING
            return SensitivePlayOutcome.Rejected
        }
        if (usbResumeInProgress) {
            // An in-flight USB album continuation owns the Play only for the
            // occurrence it is recovering. A different request is not handled by it.
            val boundary = usbAlbumContinuation?.pendingBoundary()
            val occurrence = captureStallOccurrence()
            val sameOccurrence = boundary != null && occurrence != null &&
                (boundary.from.remainsTheSame(occurrence) || boundary.target.remainsTheSame(occurrence))
            if (!sameOccurrence) lastLocalPlayRejectionReason = LocalPlayRejectionReason.RECOVERY_IN_PROGRESS
            return if (sameOccurrence) SensitivePlayOutcome.Handled else SensitivePlayOutcome.Rejected
        }
        // A lab transition by itself does not prove that this request belongs to
        // an acquired recovery transaction. Never report it as handled.
        if (exclusiveLabTransition) {
            lastLocalPlayRejectionReason = LocalPlayRejectionReason.MODE_RELEASE_PENDING
            return SensitivePlayOutcome.Rejected
        }
        val expectedUsbEntry = usbLabEntry
        if (exclusiveLabRevoked()) {
            if (expectedUsbEntry != null && tier2LabEntry == null && !manager.isRecoveryRequired &&
                manager.speakerRecoveryPendingDeviceId == null) {
                val transaction = resumeUsbAfterControlledPause(origin, expectedUsbEntry)
                    ?: run {
                        lastLocalPlayRejectionReason = LocalPlayRejectionReason.MODE_RELEASE_PENDING
                        return SensitivePlayOutcome.Rejected
                    }
                return SensitivePlayOutcome.RecoveryPending(transaction)
            }
            lastLocalPlayRejectionReason = LocalPlayRejectionReason.MODE_RELEASE_PENDING
            return SensitivePlayOutcome.Rejected // never route this request to AudioTrack or the speaker
        }
        if (expectedUsbEntry != null && (!usbLabInstalled || !usbLabCurrent() || manager.isRecoveryRequired ||
            manager.speakerRecoveryPendingDeviceId != null)) {
            lastLocalPlayRejectionReason = LocalPlayRejectionReason.DESTINATION_REMOVED
            return SensitivePlayOutcome.Revoked
        }
        // Claim the single transaction before the manager can emit route callbacks.
        speakerRecoveryRearming = true
        logRecovery("AOR_RECOVERY_BEGIN gen=${manager.routeAttachGeneration} recoveryRequired=${manager.isRecoveryRequired} t=${android.os.SystemClock.elapsedRealtime()}")
        try {
            if (manager.isRecoveryRequired) {
                val recoveryResult = if (manager.selectedRecoveryDestinationId != null ||
                    manager.isRecoveryDestinationRemoved
                ) {
                    manager.recoverAfterManualPlayDetailed(requireStagedOrSpeaker = true)
                } else {
                    if (manager.recoverToSpeakerAfterManualPlay()) {
                        UsbDacManager.RecoveryAttemptResult.RECOVERED
                    } else {
                        UsbDacManager.RecoveryAttemptResult.NO_MEDIA_DESTINATION
                    }
                }
                if (recoveryResult != UsbDacManager.RecoveryAttemptResult.RECOVERED &&
                    recoveryResult != UsbDacManager.RecoveryAttemptResult.ALREADY_CLEAR
                ) {
                    val reason = if (recoveryResult == UsbDacManager.RecoveryAttemptResult.DESTINATION_REMOVED) {
                        LocalPlayRejectionReason.DESTINATION_REMOVED
                    } else {
                        LocalPlayRejectionReason.NO_MEDIA_DESTINATION
                    }
                    lastLocalPlayRejectionReason = reason
                    logRecovery("AOR_RECOVERY_END result=${reason.name} t=${android.os.SystemClock.elapsedRealtime()}")
                    return SensitivePlayOutcome.Rejected
                }
            }
            val pendingSpeaker = manager.speakerRecoveryPendingDeviceId
            if (pendingSpeaker == null) {
                // Focus/noisy recovery on the existing route: fresh Play, never focus-gain autoplay.
                if (!sensitiveResumeRequiresGesture) return SensitivePlayOutcome.Rejected
                val cancellation = manualStallCancellationGeneration.get()
                val route = manager.manualStallRouteGeneration
                val occurrence = captureStallOccurrence() ?: return SensitivePlayOutcome.Rejected
                fun current() = !controllerReleased && !manager.isRecoveryRequired &&
                    usbLabEntry === expectedUsbEntry && (expectedUsbEntry == null ||
                        (usbLabCurrent() && player.pauseAtEndOfMediaItems && captureUsbRendererPeriodUid() != null)) &&
                    manualStallCancellationGeneration.get() == cancellation && manager.manualStallRouteGeneration == route &&
                    occurrence.remainsTheSame(captureStallOccurrence()) && PlayerDependencies.outputAuthority.value == owner &&
                    org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(intent.generation)
                try {
                    if (player.playWhenReady) player.pause()
                    if (!current()) return SensitivePlayOutcome.Revoked
                    expectedUsbEntry?.let { armUsbAlbumContinuation(it) }
                    if (!current()) {
                        cancelUsbAlbumContinuation()
                        player.pause()
                        return SensitivePlayOutcome.Revoked
                    }
                    if (UsbHotplugResumePolicy.needsPrepare(player.playbackState, player.mediaItemCount)) player.prepare()
                    if (!current() || player.playWhenReady) {
                        cancelUsbAlbumContinuation()
                        player.pause()
                        return SensitivePlayOutcome.Revoked
                    }
                    sensitiveResumeRequiresGesture = false
                    player.play()
                    if (!current() || sensitiveResumeRequiresGesture) {
                        cancelUsbAlbumContinuation()
                        sensitiveResumeRequiresGesture = true
                        player.pause()
                        return SensitivePlayOutcome.Revoked
                    }
                    return SensitivePlayOutcome.Dispatched
                } catch (error: RuntimeException) {
                    sensitiveResumeRequiresGesture = true
                    player.pause()
                    lastLocalPlayRejectionReason = LocalPlayRejectionReason.PREPARE_FAILED
                    Log.w(TAG, "Sensitive route resume aborted", error)
                    return SensitivePlayOutcome.Revoked
                }
            }
            // A PLAY request after USB detach is the only entry point. Never
            // re-arm a stale AudioTrack on an automatic route/focus callback.
            val native = manager.preferredDeviceFlow.value
            val expectedType = manager.recoveredOutputType ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            val targetMatchesNative = native != null && native.id == pendingSpeaker && native.type == expectedType
            if (!targetMatchesNative) {
                manager.failSpeakerRecovery()
                player.pause()
                lastLocalPlayRejectionReason = LocalPlayRejectionReason.DESTINATION_REMOVED
                logRecovery("AOR_RECOVERY_END result=DESTINATION_REMOVED t=${android.os.SystemClock.elapsedRealtime()}")
                return SensitivePlayOutcome.Rejected
            }
            try {
                val queueEpoch = queueGeneration.get()
                val routeEpoch = manager.manualStallRouteGeneration
                val cancellationEpoch = manualStallCancellationGeneration.get()
                val itemCount = player.mediaItemCount
                val expectedSpeaker = pendingSpeaker
                // A queue may be replaced with a different track at the same
                // index/count even when the local queue-generation was unchanged
                // (for example by an external MediaSession controller).
                fun captureRecoveryIdentity(): UsbHotplugRecoveryIdentity? {
                    val item = player.currentMediaItem ?: return null
                    val ownerNow = PlayerDependencies.outputAuthority.value
                    val intentNow = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
                    return UsbHotplugRecoveryIdentity(
                        player.currentMediaItemIndex, player.mediaItemCount,
                        item.mediaId,
                        item.mediaMetadata.extras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID),
                        item.localConfiguration?.uri?.toString(),
                        item.clippingConfiguration.startPositionMs,
                        item.clippingConfiguration.endPositionMs,
                        ownerNow.revision, intentNow.generation,
                    )
                }
                val recoveryIdentity = captureRecoveryIdentity()
                val recovered = UsbHotplugRendererRecovery.reinitializePaused(
                    mediaItemCount = itemCount,
                    mediaItemIndex = player.currentMediaItemIndex,
                    positionMs = player.currentPosition,
                    pausePlayback = { player.pause() },
                    isPlayRequested = { player.playWhenReady },
                    requestSpeaker = { player.setPreferredAudioDevice(native) },
                    resetRenderer = { player.stop() },
                    restorePosition = { index, position -> player.seekTo(index, position) },
                    prepare = { player.prepare() },
                    stillAuthorized = {
                        val owner = PlayerDependencies.outputAuthority.value
                        !controllerReleased && queueGeneration.get() == queueEpoch &&
                            manager.manualStallRouteGeneration == routeEpoch &&
                            manualStallCancellationGeneration.get() == cancellationEpoch &&
                            recoveryIdentity?.remainsTheSame(captureRecoveryIdentity()) == true &&
                            org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(
                                recoveryIdentity.intentGeneration) &&
                            manager.speakerRecoveryPendingDeviceId == expectedSpeaker &&
                            manager.recoveredSpeakerDeviceId == expectedSpeaker &&
                            !manager.isRecoveryRequired &&
                            manager.preferredDeviceFlow.value?.let { it.id == expectedSpeaker && it.type == expectedType } == true &&
                            owner.isLocal && owner.endpointId == "local_phone"
                    },
                )
                if (!recovered) {
                    val ownerNow = PlayerDependencies.outputAuthority.value
                    lastLocalPlayRejectionReason = when {
                        !ownerNow.isLocal || ownerNow.endpointId != "local_phone" -> LocalPlayRejectionReason.OWNER_CHANGED
                        manualStallCancellationGeneration.get() != cancellationEpoch -> LocalPlayRejectionReason.REVOKED_BY_PAUSE
                        manager.manualStallRouteGeneration != routeEpoch -> LocalPlayRejectionReason.DESTINATION_REMOVED
                        else -> LocalPlayRejectionReason.PREPARE_FAILED
                    }
                    manager.failSpeakerRecovery()
                    player.pause()
                    return SensitivePlayOutcome.Rejected
                }
                // Acknowledges the preference REQUEST only. Actual routing must
                // still be verified from the new AudioTrack route observer.
                manager.markSpeakerPreferenceRequested()
                // markSpeakerPreferenceRequested consumes the pending speaker
                // ID; the pre-prepare fence is no longer usable here. Observe
                // an independent COMMIT fence both before and after play():
                // the latter can invoke reentrant Media3/session callbacks.
                val committedGesture = recoveryIdentity?.let { identity ->
                    UsbHotplugResumeCompletion.Expected(queueEpoch, expectedSpeaker, identity,
                        routeEpoch, cancellationEpoch)
                }
                fun resumeStillAuthorized(): Boolean {
                    val expected = committedGesture ?: return false
                    val owner = PlayerDependencies.outputAuthority.value
                    return UsbHotplugResumeCompletion.permits(
                        expected,
                        UsbHotplugResumeCompletion.Observed(
                            queueGeneration.get(),
                            manager.speakerRecoveryPendingDeviceId,
                            manager.recoveredSpeakerDeviceId,
                            manager.isRecoveryRequired,
                            manager.preferredDeviceFlow.value?.let { it.id == expectedSpeaker && it.type == expectedType } == true,
                            owner.isLocal && owner.endpointId == "local_phone" &&
                                owner.revision == expected.track.ownerRevision,
                            org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(
                                expected.track.intentGeneration),
                            captureRecoveryIdentity(),
                            controllerReleased,
                            manager.manualStallRouteGeneration,
                            manualStallCancellationGeneration.get(),
                        ),
                    )
                }
                if (player.playWhenReady || !resumeStillAuthorized()) {
                    val ownerNow = PlayerDependencies.outputAuthority.value
                    lastLocalPlayRejectionReason = when {
                        !ownerNow.isLocal || ownerNow.endpointId != "local_phone" -> LocalPlayRejectionReason.OWNER_CHANGED
                        manager.manualStallRouteGeneration != routeEpoch -> LocalPlayRejectionReason.DESTINATION_REMOVED
                        player.playWhenReady || manualStallCancellationGeneration.get() != cancellationEpoch ->
                            LocalPlayRejectionReason.REVOKED_BY_PAUSE
                        else -> LocalPlayRejectionReason.OCCURRENCE_CHANGED
                    }
                    manager.failSpeakerRecovery()
                    player.pause()
                    return SensitivePlayOutcome.Revoked
                }
                // Only this already-authorized explicit gesture may arm playback.
                sensitiveResumeRequiresGesture = false
                player.play()
                if (sensitiveResumeRequiresGesture || !resumeStillAuthorized()) {
                    val ownerNow = PlayerDependencies.outputAuthority.value
                    lastLocalPlayRejectionReason = when {
                        !ownerNow.isLocal || ownerNow.endpointId != "local_phone" -> LocalPlayRejectionReason.OWNER_CHANGED
                        manager.manualStallRouteGeneration != routeEpoch -> LocalPlayRejectionReason.DESTINATION_REMOVED
                        sensitiveResumeRequiresGesture || manualStallCancellationGeneration.get() != cancellationEpoch ->
                            LocalPlayRejectionReason.REVOKED_BY_PAUSE
                        else -> LocalPlayRejectionReason.OCCURRENCE_CHANGED
                    }
                    manager.failSpeakerRecovery()
                    player.pause()
                    return SensitivePlayOutcome.Revoked
                }
                lastLocalPlayRejectionReason = null
                return SensitivePlayOutcome.Dispatched
            } catch (error: RuntimeException) {
                Log.w(TAG, "USB: no se pudo reconstruir AudioTrack en altavoz", error)
                lastLocalPlayRejectionReason = LocalPlayRejectionReason.PREPARE_FAILED
                manager.failSpeakerRecovery()
                player.pause()
                return SensitivePlayOutcome.Revoked
            }
        } catch (error: RuntimeException) {
            sensitiveResumeRequiresGesture = true
            lastLocalPlayRejectionReason = LocalPlayRejectionReason.PREPARE_FAILED
            manager.failSpeakerRecovery()
            player.pause()
            Log.w(TAG, "Sensitive route authorization aborted", error)
            return SensitivePlayOutcome.Revoked
        } finally {
            speakerRecoveryRearming = false
        }
        return SensitivePlayOutcome.Rejected
    }

    /** Preserve Media3's normal AudioFocus manager. USB/recovery sessions fail closed on loss. */
    private fun onSensitiveOutputFocusLoss() {
        cancelUsbAlbumContinuation()
        cancelDecoderProbe()
        usbSeekResumeIntent = null
        usbResumeAfterSeekTarget = null
        usbResumeAfterPauseEntry = null
        if (usbResumeInProgress) manualStallCancellationGeneration.incrementAndGet()
        usbLabEntry?.revoke()
        tier2LabEntry?.revoke()
        val owner = PlayerDependencies.outputAuthority.value
        val manager = usbDacManager ?: return
        if (!owner.isLocal || owner.endpointId != "local_phone" || controllerReleased) return
        val exclusiveRevoked = manager.revokeTier2OnFocusLoss()
        val speakerRecovery = manager.isSpeakerRecoveryUnconfirmed
        val selectedUsb = manager.preferredDeviceFlow.value?.let { manager.isUsbAudioDevice(it) } == true
        val observed = (manager.routeStatus.value as? AudioRouteStatus.Confirmed)?.device
        val observedUsb = observed?.androidType in setOf(AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY)
        if (!UsbHotplugResumeCompletion.requireFreshPlayAfterFocusLoss(true,
                speakerRecovery || manager.isRecoveryRequired || selectedUsb || observedUsb,
                exclusiveRevoked, true)) return
        sensitiveResumeRequiresGesture = true
        invalidateManualStallTicket()
        if (speakerRecovery) manager.failSpeakerRecovery()
        if (player.playWhenReady) player.pause()
    }

    private fun captureBufferingStallSample(identity: ManualStallPlaybackIdentity?): Wave2BufferingStallWatchdog.Sample {
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        val item = player.currentMediaItem
        return Wave2BufferingStallWatchdog.Sample(
            identity = item?.let { media -> identity?.let { route ->
                Wave2BufferingStallWatchdog.Identity(
                    route.queueGeneration, player.mediaItemCount, route.queueIndex,
                    route.mediaId, route.queueEntryId, route.uri, route.ownerRevision, route.intentGeneration,
                    route.routeGeneration, route.routeDeviceId, media.clippingConfiguration.startPositionMs,
                    media.clippingConfiguration.endPositionMs,
                )
            } },
            nowElapsedMs = android.os.SystemClock.elapsedRealtime(),
            positionMs = player.currentPosition,
            bufferedDurationMs = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0L),
            buffering = player.playbackState == Player.STATE_BUFFERING,
            playWhenReady = player.playWhenReady,
            localPhoneOwner = owner.isLocal && owner.endpointId == "local_phone",
            handoffPending = intent.pending,
            usbRecoveryRequired = usbDacManager?.isRecoveryRequired == true,
        )
    }

    private fun startBufferingStallObservation() {
        if (bufferingObservationJob?.isActive == true) return
        bufferingObservationJob = controllerScope.launch {
            // Continue observing AFTER offering; a stall is not permanent consent.
            while (isActive && player.playbackState == Player.STATE_BUFFERING && player.playWhenReady) {
                val identity = captureManualStallIdentity()
                val sample = captureBufferingStallSample(identity)
                val verdict = bufferingStallWatchdog.observe(sample)
                if (!bufferingStallWatchdog.isCurrentStall(sample)) {
                    manualStallRetryGate.onContextInvalidated()
                } else if (verdict == Wave2BufferingStallWatchdog.Observation.SUSPECTED_STALL_REQUIRES_USER_ACTION) {
                    if (identity != null && manualStallRetryGate.offer(identity, sample.nowElapsedMs)) {
                        Log.w(TAG, "Media3 stall: a fresh human Play may request a one-shot guarded recovery")
                    } else {
                        Log.w(TAG, "Media3 stall: identity or route cannot be proven; no retry ticket issued")
                    }
                } else if (manualStallRetryGate.hasPendingTicket() &&
                    !manualStallRetryGate.retainCurrent(identity, sample.nowElapsedMs)) {
                    // Expiry requires a fresh full stationary window.
                    bufferingStallWatchdog.reset()
                }
                delay(250L)
            }
        }
    }

    /** Physical output identity must be observed; a preference alone never grants a retry. */
    private fun captureManualStallIdentity(): ManualStallPlaybackIdentity? {
        val manager = usbDacManager ?: return null
        val outputId = when (val route = manager.routeStatus.value) {
            is AudioRouteStatus.Confirmed -> route.device.androidDeviceId
            is AudioRouteStatus.LastObserved -> route.device.androidDeviceId
            else -> return null
        }
        if (outputId <= 0 || manager.isRecoveryRequired ||
            manager.outputDevices.value.none { it.id == outputId } ||
            (manager.selectedDeviceId.value != null && manager.selectedDeviceId.value != outputId)
        ) return null
        val item = player.currentMediaItem ?: return null
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        val revision = manager.manualStallRouteGeneration
        return ManualStallPlaybackIdentity(
            mediaId = item.mediaId,
            queueEntryId = item.mediaMetadata.extras?.getString(
                PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID).orEmpty(),
            uri = item.localConfiguration?.uri?.toString().orEmpty(),
            queueIndex = player.currentMediaItemIndex,
            queueGeneration = queueGeneration.get(),
            ownerEndpointId = owner.endpointId,
            ownerIsLocal = owner.isLocal,
            ownerRevision = owner.revision,
            intentGeneration = intent.generation,
            intentPermitted = intent.localAllowed && !intent.pending &&
                org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(intent.generation),
            hasPendingHandoff = intent.pending,
            routeGeneration = revision,
            routeDeviceId = outputId,
            isUsbRecoveryRequired = manager.isRecoveryRequired,
        ).takeIf { it.isEligibleForLocalStallRetry() }
    }

    /** The exact media occurrence includes count and clip bounds (A->B->A protection). */
    private fun captureStallOccurrence(index: Int = player.currentMediaItemIndex): UsbHotplugRecoveryIdentity? {
        if (index !in 0 until player.mediaItemCount) return null
        val item = player.getMediaItemAt(index)
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        return UsbHotplugRecoveryIdentity(
            index, player.mediaItemCount, item.mediaId,
            item.mediaMetadata.extras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID),
            item.localConfiguration?.uri?.toString(),
            item.clippingConfiguration.startPositionMs,
            item.clippingConfiguration.endPositionMs,
            owner.revision, intent.generation,
        )
    }

    /** Called ONLY from the MediaSession wrapper during a synchronous Play command. */
    internal fun onAuthorizedManualStallPlay(origin: PlayCommandOrigin): ManualStallPlayOutcome {
        // Reentrant Play must not bypass the transaction after its ticket was consumed.
        if (manualStallRetryInProgress) return ManualStallPlayOutcome.RETRY_REJECTED
        if (!manualStallRetryGate.hasPendingTicket()) return ManualStallPlayOutcome.NO_TICKET
        if (controllerReleased || usbDacManager?.isRecoveryRequired != false) {
            manualStallRetryGate.onContextInvalidated()
            return ManualStallPlayOutcome.RETRY_REJECTED
        }
        val identity = captureManualStallIdentity()
        val sample = captureBufferingStallSample(identity)
        if (!bufferingStallWatchdog.isCurrentStall(sample) || identity == null ||
            !manualStallRetryGate.retainCurrent(identity, sample.nowElapsedMs)) {
            manualStallRetryGate.onContextInvalidated()
            bufferingStallWatchdog.reset()
            return ManualStallPlayOutcome.RETRY_REJECTED
        }
        if (manualStallRetryGate.consume(
                origin, identity, android.os.SystemClock.elapsedRealtime()) !=
                ManualStallRetryDecision.ALLOW_ONE_SHOT_RETRY) {
            return ManualStallPlayOutcome.RETRY_REJECTED
        }
        val expectedOccurrence = captureStallOccurrence() ?: return ManualStallPlayOutcome.RETRY_REJECTED
        val expectedIndex = player.currentMediaItemIndex
        val expectedCount = player.mediaItemCount
        val expectedPosition = player.currentPosition.coerceAtLeast(0L)
        val cancellationGeneration = manualStallCancellationGeneration.get()
        fun authorized(): Boolean = !controllerReleased &&
            manualStallCancellationGeneration.get() == cancellationGeneration &&
            usbDacManager?.isRecoveryRequired == false &&
            captureManualStallIdentity()?.let { now ->
                Wave2ManualStallRetryPolicy.stepStillAuthorized(identity, now)
            } == true &&
            expectedOccurrence.remainsTheSame(captureStallOccurrence()) &&
            org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(
                identity.intentGeneration)
        manualStallRetryInProgress = true
        return try {
            // Pause BEFORE stop/prepare; playWhenReady=true can otherwise resume during prepare.
            // Reuse the established, step-fenced Media3 renderer transaction. No route mutation.
            val prepared = UsbHotplugRendererRecovery.reinitializePaused(
                mediaItemCount = expectedCount,
                mediaItemIndex = expectedIndex,
                positionMs = expectedPosition,
                pausePlayback = { player.pause() },
                isPlayRequested = { player.playWhenReady },
                resetRenderer = { player.stop() },
                restorePosition = { index, position -> player.seekTo(index, position) },
                prepare = { player.prepare() },
                stillAuthorized = ::authorized,
            )
            if (!prepared || !authorized() || player.playWhenReady) {
                player.pause()
                ManualStallPlayOutcome.RETRY_REJECTED
            } else {
                // This invocation belongs to the verified human Play; no background task plays.
                player.play()
                if (!authorized()) {
                    player.pause()
                    ManualStallPlayOutcome.RETRY_REJECTED
                } else ManualStallPlayOutcome.RETRY_SUCCEEDED
            }
        } catch (error: RuntimeException) {
            Log.w(TAG, "Manual stall retry aborted; staying safely paused", error)
            player.pause()
            ManualStallPlayOutcome.RETRY_REJECTED
        } finally {
            manualStallRetryInProgress = false
        }
    }

    internal fun invalidateManualStallTicket() {
        cancelUsbAlbumContinuation()
        cancelDecoderProbe()
        usbSeekResumeIntent = null
        usbResumeAfterSeekTarget = null
        usbResumeAfterPauseEntry = null
        usbLabEntry?.interrupt("Comando o cambio de ruta")
        tier2LabEntry?.revoke()
        Wave2InAppManualPlayLease.invalidate()
        manualStallCancellationGeneration.incrementAndGet()
        manualStallRetryGate.onContextInvalidated()
        bufferingStallWatchdog.reset()
    }

    private fun stopBufferingStallObservation() {
        bufferingObservationJob?.cancel()
        bufferingObservationJob = null
        bufferingStallWatchdog.reset()
        manualStallRetryGate.onContextInvalidated()
    }

    @Suppress("unused")
    fun getRepository(): LocalMediaRepository = repository

    @Suppress("unused")
    fun getExoPlayer(): ExoPlayer = player

    private fun resolveUri(track: Track): Uri {
        val path = track.filepath
        return when {
            path.startsWith("content://") || path.startsWith("http://") || path.startsWith("https://") ->
                path.toUri()
            path.startsWith("/") -> Uri.fromFile(File(path))
            else -> path.toUri()
        }
    }

    private fun reconcilePlayerTimeline() {
        val snapshot = _state.value
        val observed = ui9EnginePresentation(player, snapshot.queueEntries + installingEntries, observedOccurrences)
        val error = player.playerError?.let { PlaybackErrorMapper.mapPlaybackError(it) }
        _state.value = if (observed == null) snapshot.copy(queue = emptyList(), queueEntries = emptyList(),
            queueIndex = -1, currentTrack = null, position = 0L, duration = 0L, isPlaying = false,
            playbackStatus = error ?: PlaybackStatus.Idle, lastError = error)
        else snapshot.copy(queue = observed.entries.map { it.track }, queueEntries = observed.entries,
            queueIndex = observed.index, currentTrack = observed.entries.getOrNull(observed.index)?.track,
            position = observed.position, duration = observed.duration, isPlaying = observed.playing,
            playbackStatus = observed.status, repeatMode = observed.repeat, shuffleMode = observed.shuffle,
            lastError = error)
    }

    fun playQueue(tracks: List<Track>, startIndex: Int = 0) {
        if (startIndex !in tracks.indices) return
        // A new queue selection retires any one-shot recovery context from the
        // previous transport intention before the engine is touched.
        invalidateManualStallTicket()
        val generation = nextQueueGeneration()
        val entries = tracks.mapIndexed { idx, t -> org.michimusic.core.models.QueueEntry(track = t, position = idx) }
        val mediaItems = tracks.mapIndexed { index, track ->
            MediaItem.Builder()
                .setMediaId(LibraryProvider.buildSongId(track.id))
                .setUri(resolveUri(track))
                .setRequestMetadata(ui9RequestMetadata(resolveUri(track).toString(), entries[index].entryId))
                .setMediaMetadata(PlaybackMediaMetadata.build(track, queueEntryId = entries[index].entryId))
                .build()
        }
        installingEntries = entries
        try {
            if (ui9InstallVerifiedQueue(player, entries, mediaItems, startIndex, 0L, true,
                    preflightMutation = {
                        preflightLocalQueueMutation(PlayCommandOrigin.IN_APP_UI_BUTTON)
                    },
                    admitPlay = { admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON) },
                    current = { queueGeneration.get() == generation })) {
                enrichArtworkWindow(tracks, startIndex, generation)
            }
        } finally {
            if (installingEntries === entries) installingEntries = emptyList()
            reconcilePlayerTimeline()
        }
    }

    /**
     * Plays a CUE program whose FILE records have ALREADY been resolved by the
     * library owner to individually authorized local tracks. This method never
     * interprets a CUE filename as a filesystem path or SAF URI and never scans
     * arbitrary storage. It does not grant permissions, index CUE into the library,
     * or promise sample-exact gapless transitions.
     *
     * Return false without changing the queue if CUE, owner, source or timeline
     * validation fails. Physical source metadata must include the full observed
     * duration: guessing the last clip's end could play the wrong part of a file.
     * The app's CUE discovery/UI layer is separate and must supply verified files.
     */
    fun playCueProgram(
        cueText: String,
        verifiedLocalFiles: Map<String, Track>,
        startIndex: Int = 0,
    ): Boolean {
        // CUE is never a back door into remote or pending-handoff playback.
        val authority = PlayerDependencies.outputAuthority.value
        if (!authority.isLocal || authority.endpointId != "local_phone" ||
            !org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits()) return false
        val projected = Wave2CueSessionFactory.project(
            cueText, verifiedLocalFiles, startIndex,
            exactNativeFlac = Wave2CueExactMediaSourceFactory.enabled(),
        ) ?: return false
        // A verified CUE selection is a new transport intention; it must not
        // inherit a manual-stall ticket from the previous queue.
        invalidateManualStallTicket()
        val generation = nextQueueGeneration()
        player.setMediaItems(projected.items, startIndex, 0L)
        enrichArtworkWindow(projected.tracks, startIndex, generation)
        _state.value = PlayerState(
            currentTrack = projected.tracks[startIndex],
            queue = projected.tracks,
            queueEntries = projected.entries,
            queueIndex = startIndex,
            isPlaying = false,
            duration = projected.tracks[startIndex].duration,
            playbackStatus = PlaybackStatus.Buffering,
        )
        // The existing USB safety latch still blocks this programmatic play
        // after DAC unplug; CUE does NOT bypass the manual recovery gesture.
        player.prepare()
        player.play()
        return true
    }

    /**
     * Enriches local/SAF/synced items with embedded artwork off the main thread.
     * The mediaId guard prevents a late cover from being applied to the next
     * song after a fast queue change.
     */
    private fun enrichArtworkWindow(tracks: List<Track>, center: Int, generation: Long) {
        if (tracks.isEmpty()) return
        val from = (center - 1).coerceAtLeast(0)
        val to = (center + 2).coerceAtMost(tracks.lastIndex)
        for (index in from..to) enrichArtworkAt(index, tracks[index], generation)
    }

    /** Refreshing a cover must not invalidate neighbours' in-flight requests.
     * Mutations of the actual queue increment queueGeneration separately. */
    fun refreshArtwork(track: Track, index: Int) {
        enrichArtworkAt(index, track, queueGeneration.get())
    }

    private fun enrichArtworkAt(index: Int, track: Track, generation: Long) {
        if (track.filepath.isBlank() || index !in 0 until player.mediaItemCount || queueGeneration.get() != generation) return
        val initial = player.getMediaItemAt(index)
        val expected = ui9CommitIdentities(listOf(initial))?.singleOrNull() ?: return
        if (ui9ObservedIdentity(initial) != ui9TrackIdentity(track) || !ui9CatalogRevisionMatches(track, initial) ||
            !ui9IndexRevisionMatches(track.playbackCatalogRevision, ui9ItemIndexRevision(initial)?.takeIf { it >= 0L })) return
        artworkScope.launch {
            val bytes = EmbeddedArtwork.load(context, track) ?: return@launch
            withContext(Dispatchers.Main.immediate) {
                if (index !in 0 until player.mediaItemCount || queueGeneration.get() != generation) return@withContext
                val current = player.getMediaItemAt(index)
                if (ui9CommitIdentities(listOf(current))?.singleOrNull() != expected) return@withContext
                player.replaceMediaItem(index, current.buildUpon().setMediaMetadata(
                    current.mediaMetadata.buildUpon().setArtworkData(bytes,
                        androidx.media3.common.MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()).build())
            }
        }
    }

    private fun currentDirectSelection(): Boolean {
        val state = _state.value
        val active = state.queueEntries.getOrNull(state.queueIndex) ?: return false
        return ui9EngineOccurrenceMatches(player, active, state.queueIndex, state.queueEntries.size) &&
            ui9ExpectedEngineVector(player, state.queueEntries) != null
    }

    fun play() {
        if (!currentDirectSelection()) return
        nextQueueGeneration()
        player.play()
        reconcilePlayerTimeline()
    }

    fun pause() {
        nextQueueGeneration()
        player.pause()
        reconcilePlayerTimeline()
    }

    fun skipNext() {
        if (!currentDirectSelection()) return
        nextQueueGeneration()
        player.seekToNextMediaItem()
        reconcilePlayerTimeline()
    }

    fun skipPrevious() {
        if (!currentDirectSelection()) return
        nextQueueGeneration()
        player.seekToPreviousMediaItem()
        reconcilePlayerTimeline()
    }

    fun seekTo(position: Long) {
        val live = _state.value
        val active = live.queueEntries.getOrNull(live.queueIndex) ?: return
        if (position < 0L || !ui9EngineOccurrenceMatches(player, active, live.queueIndex, live.queueEntries.size)) return
        nextQueueGeneration()
        player.seekTo(position)
        reconcilePlayerTimeline()
    }

    fun addToQueue(track: Track) {
        insertDirect(track, next = false)
    }

    fun playNext(track: Track) {
        insertDirect(track, next = true)
    }

    private fun insertDirect(track: Track, next: Boolean) {
        val snapshot = _state.value
        val entries = snapshot.queueEntries
        if (ui9ExpectedEngineVector(player, entries) == null) return
        if (next && entries.isNotEmpty() && !currentDirectSelection()) return
        val index = if (next) (snapshot.queueIndex + 1).coerceIn(0, entries.size) else entries.size
        val entry = org.michimusic.core.models.QueueEntry(track = track, position = index)
        val item = MediaItem.Builder()
            .setMediaId(LibraryProvider.buildSongId(track.id))
            .setUri(resolveUri(track))
            .setRequestMetadata(ui9RequestMetadata(resolveUri(track).toString(), entry.entryId))
            .setMediaMetadata(PlaybackMediaMetadata.build(track, queueEntryId = entry.entryId))
            .build()
        if (!ui9EntryMatches(entry, item)) return
        val generation = nextQueueGeneration()
        val pending = listOf(entry)
        installingEntries = pending
        try {
            player.addMediaItem(index, item)
            if (queueGeneration.get() == generation) enrichArtworkAt(index, track, generation)
        } finally {
            if (installingEntries === pending) installingEntries = emptyList()
            reconcilePlayerTimeline()
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val entries = _state.value.queueEntries
        if (fromIndex !in entries.indices || toIndex !in entries.indices || fromIndex == toIndex ||
            ui9ExpectedEngineVector(player, entries) == null) return
        nextQueueGeneration()
        player.moveMediaItem(fromIndex, toIndex)
        reconcilePlayerTimeline()
    }

    fun removeFromQueue(index: Int) {
        val entries = _state.value.queueEntries
        if (index !in entries.indices || ui9ExpectedEngineVector(player, entries) == null) return
        nextQueueGeneration()
        player.removeMediaItem(index)
        reconcilePlayerTimeline()
    }

    fun clearQueue() {
        val generation = nextQueueGeneration()
        installingEntries = emptyList()
        signalTruthTracker?.onPlaybackStopped()
        player.stop()
        if (queueGeneration.get() != generation) return
        player.clearMediaItems()
        reconcilePlayerTimeline()
    }

    fun setRepeatMode(mode: Int) {
        nextQueueGeneration()
        player.repeatMode = mode
        reconcilePlayerTimeline()
    }

    fun toggleShuffle() {
        nextQueueGeneration()
        player.shuffleModeEnabled = !player.shuffleModeEnabled
        reconcilePlayerTimeline()
    }

    /** Sample only the current initialized physical instance while actively playing. */
    fun sampleActiveAudioTrackForSignalTruth() {
        if (!player.isPlaying) return
        val candidate = synchronized(pendingGenerationsLock) {
            if (controllerReleased) null else trackRecords.lastOrNull {
                it.isInitialized && !it.isReleased && it.generation == activeTrackGeneration
            }
        } ?: return
        val playing = runCatching {
            candidate.track.playState == android.media.AudioTrack.PLAYSTATE_PLAYING
        }.getOrDefault(false)
        // Double-check after accessing the platform object: a concurrent release
        // must never stamp a new owner with a recently retired AudioTrack.
        val stillCurrent = synchronized(pendingGenerationsLock) {
            !controllerReleased && !candidate.isReleased && candidate.isInitialized &&
                candidate.generation == activeTrackGeneration
        }
        if (playing && stillCurrent) signalTruthTracker?.onAudioTrackPlaybackSample(candidate.generation)
    }

    fun release(ownerSessionId: String? = null, releaseSharedAudioEffects: Boolean = true) {
        sensitiveRecoveryTransactions.cancelAll { SensitiveRecoveryTerminal.Revoked(it) }
        cancelUsbAlbumContinuation()
        cancelDecoderProbe()
        usbSeekResumeIntent = null
        usbResumeAfterSeekTarget = null
        usbResumeAfterPauseEntry = null
        usbLabEntry?.revoke()
        tier2LabEntry?.revoke()
        val ownedTrack = synchronized(pendingGenerationsLock) {
            controllerReleased = true
            trackRecords.lastOrNull { !it.isReleased }
        }
        manualStallRetryGate.onContextInvalidated()
        Wave2ManualStallUiHint.detach(manualStallRetryGate)
        nextQueueGeneration()
        artworkScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        signalTruthTracker?.onPlaybackStoppedIfOwned(ownerSessionId)
        stopPositionUpdates()
        // A previous PlayerController may release after a successor installed its
        // disconnect safety callback. Only clear the listener we registered.
        usbDacManager?.clearUsbDisconnectedListenerIfOwned(ownedUsbDisconnectCallback)
        ownedUsbDisconnectCallback = null
        // Never detach another controller's newly installed AudioTrack on an
        // overlapping service restart. No receipt means no authorized detach.
        if (ownedTrack != null) {
            routeObserver?.detachAudioTrack(audioTrack = ownedTrack.track, generation = ownedTrack.generation)
        }
        controllerJob.cancel()
        player.release()
        if (releaseSharedAudioEffects) audioEffects?.release()
    }

    private companion object {
        /** Process-wide monotonic identity; a recreated service cannot reuse an old number. */
        val sensitiveRecoveryTransaction = AtomicLong(0L)

        fun createNoopReplayGainDao(): ReplayGainDao {
            return object : ReplayGainDao {
                override suspend fun getReplayGain(trackId: String) = null
                override suspend fun getAllReplayGains() = emptyList<ReplayGainEntity>()
                override suspend fun upsert(entity: ReplayGainEntity) {}
                override suspend fun upsertAll(entities: List<ReplayGainEntity>) {}
            }
        }
    }
}
