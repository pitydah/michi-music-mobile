package org.michimusic.player

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.michimusic.data.cache.ReplayGainDao
import org.michimusic.data.cache.toTrack
import org.michimusic.player.wave2.Wave2CrossfeedAudioProcessor
import org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor
import kotlinx.coroutines.flow.sample
import org.michimusic.player.wave2.Wave2CuePersistencePolicy
import org.michimusic.player.wave2.Wave2SafAndroidRestorePreflight

@OptIn(UnstableApi::class)
@kotlin.OptIn(kotlinx.coroutines.FlowPreview::class)
class MichiPlaybackService : MediaLibraryService() {

    private var mediaLibrarySession: MediaLibrarySession? = null
    private var player: ExoPlayer? = null
    private var playerController: PlayerController? = null
    private lateinit var replayGainProcessor: ReplayGainAudioProcessor
    private lateinit var stateStore: PlaybackStateStore
    private val saveScopeJob = Job()
    private val saveScope = CoroutineScope(Dispatchers.IO + saveScopeJob)
    private var saveJob: Job? = null
    private val transitionEpoch = PlaybackTransitionEpoch()
    /** Advances on any Media3 timeline change, including external MediaControllers. */
    private val restoreTimelineEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    /** Per service lifetime; never reuse prior-service ownership tokens. */
    private val evidenceServiceSessionId = java.util.UUID.randomUUID().toString()
    private val serviceScopeJob = Job()
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + serviceScopeJob)
    /** Keep the Player exposed by MediaSession distinct from raw ExoPlayer used internally. */

    /** The exact Player handed to MediaLibrarySession (UI9 fence around the Wave2 gate). */
    private var sessionQueuePlayer: Player? = null

    override fun onCreate() {
        super.onCreate()
        try {
            // Resolve the very same Koin singleton observed by the Compose UI, or initialize fallback for tests
            replayGainProcessor = PlayerDependencies.replayGainProcessor ?: ReplayGainAudioProcessor().also {
                PlayerDependencies.replayGainProcessor = it
            }
            stateStore = PlaybackStateStore(applicationContext)

            val mode = ReplayGainConfig.getMode()
            val preAmp = ReplayGainConfig.getPreAmp()
            replayGainProcessor.configure(mode, preAmp)

            // Explicit source peak-independent ceiling: never boost pre-RTP/PEQ above unity.
            replayGainProcessor.setUpstreamUnityProtection(true)
            val replayGainDao = PlayerDependencies.replayGainDao
            val headphoneStore = PlayerDependencies.headphoneProfileStore ?: HeadphoneProfileStore(applicationContext).also {
                PlayerDependencies.headphoneProfileStore = it
            }
            val headphonePeq = PlayerDependencies.headphonePeqProcessor ?: HeadphonePeqAudioProcessor().also {
                PlayerDependencies.headphonePeqProcessor = it
            }
            // Wave 2 R3: optional local-only PCM stage, never upstream of the RTP tap.
            val crossfeed = Wave2CrossfeedAudioProcessor()
            PlayerDependencies.crossfeedProcessor = crossfeed
            val postDspPcmObserver = Wave2PostDspPcmObserver(
                elapsedClockMs = { android.os.SystemClock.elapsedRealtime() },
            )
            val signalTruthPcmPulse = SignalTruthReactivePulse()
            postDspPcmObserver.attachSignalTruthPulse(signalTruthPcmPulse)
            val audioEffects = PlayerDependencies.audioEffects
            val usbDacManager = PlayerDependencies.usbDacManager
            val rtpTap = RtpPcmAudioTap()
            PlayerDependencies.rtpPcmAudioTap = rtpTap

            val modeManager = PlayerDependencies.audioModeManager ?: AudioModeManager(
                context = this,
                audioEffects = audioEffects,
                replayGainProcessor = replayGainProcessor,
                usbDacManager = usbDacManager,
            ).also { PlayerDependencies.audioModeManager = it }

            val truthTracker = PlayerDependencies.signalTruthTracker ?: SignalTruthTracker(
                audioModeManager = modeManager,
                audioEffects = audioEffects,
                replayGainProcessor = replayGainProcessor,
                usbDacManager = usbDacManager,
                headphonePeq = headphonePeq,
                headphoneProfileStore = headphoneStore,
                crossfeed = crossfeed,
                postDspPcmObserver = postDspPcmObserver,
            ).also { PlayerDependencies.signalTruthTracker = it }
            truthTracker.attachServiceSession(
                sessionId = evidenceServiceSessionId,
                pulse = signalTruthPcmPulse,
                headphoneProfileStore = headphoneStore,
                crossfeed = crossfeed,
                postDspPcmObserver = postDspPcmObserver,
            )

            // New post-DSP PCM observations wake the existing Signal Truth tracker without starving bursts.
            serviceScope.launch {
                signalTruthPcmPulse.pulses.sample(150L).collect { truthTracker.recompute() }
            }
            truthTracker.clearPlayback(resetInstrumentation = true)
            modeManager.applyMode(modeManager.currentMode.value)
            // The route guard executes at every PCM buffer and revokes processing even if a
            // StateFlow collector has not yet processed a hotplug or controller handoff.
            val routeGate = HeadphonePeqAudioProcessor.RouteGate {
                val authority = PlayerDependencies.outputAuthority.value
                val state = headphoneStore.state.value
                authority.isLocal && authority.endpointId == "local_phone" &&
                    !rtpTap.isEnabled && headphonePeqEligible(
                        state, usbDacManager?.routeStatus?.value, modeManager.currentMode.value,
                    )
            }
            val crossfeedGate = Wave2CrossfeedAudioProcessor.RouteGate {
                val authority = PlayerDependencies.outputAuthority.value
                val state = headphoneStore.state.value
                authority.isLocal && authority.endpointId == "local_phone" &&
                    !rtpTap.isEnabled && crossfeedEligible(
                        state, usbDacManager?.routeStatus?.value, modeManager.currentMode.value,
                    )
            }
            val localDspProfileRevision = java.util.concurrent.atomic.AtomicLong(-1L)
            fun reconcileHeadphones() {
                localDspProfileRevision.set(-1L)
                val config = headphoneStore.state.value
                val allowed = routeGate.isAllowed()
                val crossfeedAllowed = crossfeedGate.isAllowed()
                // Never stack the Android session EQ/BassBoost with the personal PCM PEQ.
                // The user preference survives; only the effective Android session is bypassed.
                audioEffects?.isBypassedByHeadphoneProfile = allowed
                headphonePeq.setProfile(if (allowed) config.bands else emptyList(), allowed, routeGate,
                    requestedPreampDb = if (allowed) config.requestedPreampDb else 0f,
                    profileWriteRevision = config.processingWriteRevision,
                    protectTransientPeaks = allowed && config.transientProtectionEnabled)
                // ST-R04: Crossfeed depends on DSP mode, confirmed personal route, and its own opt-in,
                // independent of whether the personal PEQ bank is enabled.
                crossfeed.setEnabled(crossfeedAllowed, config.crossfeedAmount.toDouble().coerceIn(0.0, 0.30), crossfeedGate)
                if (allowed || crossfeedAllowed) localDspProfileRevision.set(config.localDspWriteRevision)
                truthTracker.recompute()
            }
            reconcileHeadphones()
            serviceScope.launch { headphoneStore.state.collect { reconcileHeadphones() } }
            serviceScope.launch { PlayerDependencies.outputAuthority.collect { reconcileHeadphones() } }

            // These collectors belong to the service lifetime, not a UI screen.
            serviceScope.launch {
                usbDacManager?.routeStatus?.collect {
                    modeManager.applyMode(modeManager.currentMode.value)
                    reconcileHeadphones()
                }
            }
            serviceScope.launch {
                modeManager.currentMode.collect { reconcileHeadphones() }
            }
            serviceScope.launch {
                audioEffects?.effectsState?.collect { state ->
                    // The DSP Studio preamp must affect the actual PCM path (also RTP),
                    // not merely its saved slider value. Transparent/AUTO bypass wins.
                    replayGainProcessor.setDspPreampDb(if (state.isEnabled) state.preampGainDb else 0f)
                    truthTracker.recompute()
                }
            }

            serviceScope.launch {
                rtpTap.formatReceipts.collect { receipt ->
                    truthTracker.onPcmFormatDecoded(receipt.format, receipt.mediaEpoch, receipt.sequence)
                }
            }

            // Producer-side graph receipt: capture the actual route and occurrence around each upstream PCM buffer.
            replayGainProcessor.attachGraphOwnerProvider {
                val owner = PlayerDependencies.outputAuthority.value
                val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
                val route = usbDacManager?.routeStatus?.value as? AudioRouteStatus.Confirmed
                val generation = usbDacManager?.manualStallRouteGeneration
                if (owner.isLocal && owner.endpointId == "local_phone" && occurrence.isBound &&
                    occurrence.sessionId == evidenceServiceSessionId && route != null && generation != null && !rtpTap.isEnabled) {
                    org.michimusic.player.wave2.Wave2StageOwnerFence.Owner(owner.revision, occurrence.sessionId,
                        occurrence.mediaEpoch, generation, route.device.androidDeviceId, route.observedAtMs,
                        modeManager.currentMode.value.name)
                } else null
            }

            val periodGains = Wave2PeriodGainRegistry()
            val localFloatDsp = Wave2LocalFloatDspAudioProcessor(headphonePeq, crossfeed,
                captureAuthority = {
                    val owner = PlayerDependencies.outputAuthority.value
                    val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
                    val profile = headphoneStore.state.value
                    val route = usbDacManager?.routeStatus?.value as? AudioRouteStatus.Confirmed
                    val topology = usbDacManager?.manualStallRouteGeneration
                    val local = topology != null && occurrence.isBound && owner.isLocal &&
                        owner.endpointId == "local_phone" && occurrence.sessionId == evidenceServiceSessionId && !rtpTap.isEnabled
                    val personalRoute = routeGate.isAllowed()
                    val crossfeedRoute = crossfeedGate.isAllowed()
                    // SRC is an explicit software preference for local DSP, independent of headphone binding.
                    // The topology generation survives an AudioTrack format rebuild, not a hot-unplug/selection.
                    val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
                    val srcAllowed = local && profile.srcTargetHz != 0 && !profile.legacyBandsTruncated &&
                        modeManager.currentMode.value == org.michimusic.core.models.AudioProcessingMode.DSP &&
                        usbDacManager?.isRecoveryRequired == false && !intent.pending && intent.localAllowed &&
                        !org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared.hasExclusiveClaim()
                    val profileReady = localDspProfileRevision.get() == profile.localDspWriteRevision
                    val personalBusAllowed = route != null && profileReady && (
                        (personalRoute && headphonePeqEligible(profile, route, modeManager.currentMode.value)) ||
                            (crossfeedRoute && crossfeedEligible(profile, route, modeManager.currentMode.value))
                        )
                    if (local && (personalBusAllowed || srcAllowed)) {
                        Wave2LocalFloatDspAudioProcessor.Authority(owner.revision, occurrence.sessionId,
                            occurrence.mediaEpoch, topology!!, route?.device?.androidDeviceId ?: -1,
                            route?.observedAtMs ?: 0L, profile.localDspWriteRevision, profile.tpdfEnabled,
                            if (srcAllowed) profile.srcTargetHz else 0)
                    } else null
                },
                processedByChild = { headphonePeq.lastBufferProcessed || crossfeed.lastBufferProcessed },
                resetChildState = { headphonePeq.resetForLocalBusBypass(); crossfeed.resetForLocalBusBypass() },
                seed = java.util.UUID.randomUUID().mostSignificantBits,
                upstream = Wave2PlaybackDspUpstream(replayGainProcessor, rtpTap) { periodId, sourceKey ->
                    val key = sourceKey as? Wave2PeriodGainRegistry.Key
                    val period = periodId as? androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
                    val owner = PlayerDependencies.outputAuthority.value
                    val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
                    val exclusive = org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared.hasExclusiveClaim()
                    val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
                    if (period == null || key == null || period.isAd() || period.periodUid != key.uid || period.windowSequenceNumber < 0 || !owner.isLocal || owner.endpointId != "local_phone" ||
                        occurrence.sessionId != evidenceServiceSessionId || exclusive || intent.pending || !intent.localAllowed) null else {
                        val now = android.os.SystemClock.elapsedRealtime()
                        val selected = periodGains.resolve(key, owner.revision, now)
                        val confirmed = selected?.song != null && periodGains.current(key, owner.revision, now) &&
                            PlayerDependencies.captureRendererPeriod(evidenceServiceSessionId)?.periodId == periodId &&
                            occurrence.queueEntryId == key.entry && occurrence.trackId == key.track && occurrence.sourceId == key.source
                        ReplayGainAudioProcessor.PeriodGain(selected?.song, confirmed, evidenceCurrent = {
                            PlayerDependencies.playbackEvidenceOccurrence.value == occurrence &&
                                PlayerDependencies.captureRendererPeriod(evidenceServiceSessionId)?.periodId == periodId
                        }) {
                            val latestOwner = PlayerDependencies.outputAuthority.value
                            val latestOccurrence = PlayerDependencies.playbackEvidenceOccurrence.value
                            val latest = periodGains.resolve(key, owner.revision, android.os.SystemClock.elapsedRealtime())
                            latestOwner == owner && latestOccurrence.sessionId == evidenceServiceSessionId && !rtpTap.isEnabled &&
                                org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot() == intent &&
                                !org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared.hasExclusiveClaim() &&
                                latest?.song == selected?.song && (selected == null || latest != null)
                        }
                    }
                },
                captureRendererPeriod = { PlayerDependencies.captureRendererPeriod(evidenceServiceSessionId) },
                authorizeRendererSource = { id, sourceKey ->
                    val period = id as? androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
                    val key = sourceKey as? Wave2PeriodGainRegistry.Key
                    val owner = PlayerDependencies.outputAuthority.value
                    val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
                    val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
                    period != null && key != null && !period.isAd() && period.windowSequenceNumber >= 0 &&
                        period.periodUid == key.uid && owner.isLocal && owner.endpointId == "local_phone" &&
                        occurrence.isBound && occurrence.sessionId == evidenceServiceSessionId && !rtpTap.isEnabled &&
                        !intent.pending && intent.localAllowed && usbDacManager?.isRecoveryRequired == false &&
                        !org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared.hasExclusiveClaim() &&
                        (periodGains.resolve(key, owner.revision, android.os.SystemClock.elapsedRealtime()) != null ||
                            (PlayerDependencies.captureRendererPeriod(evidenceServiceSessionId)?.periodId == period &&
                                occurrence.queueEntryId == key.entry && occurrence.trackId == key.track && occurrence.sourceId == key.source)) &&
                        PlayerDependencies.outputAuthority.value == owner &&
                        org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot() == intent
                },
                suppressChildEvidence = { headphonePeq.invalidateRenderEvidence(); crossfeed.invalidateOccurrenceEvidence() },
            )
            PlayerDependencies.registerLocalDsp(evidenceServiceSessionId, localFloatDsp)
            postDspPcmObserver.attachRendererEvidenceFence { localFloatDsp.rendererEvidenceAllowed() }
            headphonePeq.attachRendererEvidenceFence(evidenceServiceSessionId) { localFloatDsp.rendererEvidenceAllowed() }
            val controller = PlayerController(
                this,
                // One bus owns gain, legacy RTP and local processing. Local PCM16/24/float
                // gain runs in the private float domain; RTP retains its original integer path.
                listOf(localFloatDsp, postDspPcmObserver),
                replayGainDao,
                audioEffects,
                usbDacManager,
                truthTracker,
            )
            val exoPlayer = controller.getExoPlayer()
            playerController = controller
            player = exoPlayer
            Wave2ExclusiveLabAccess.bind(evidenceServiceSessionId, controller)
            serviceScope.launch {
                while (serviceScopeJob.isActive) {
                    delay(1200L)
                    if (exoPlayer.isPlaying) {
                        controller.sampleActiveAudioTrackForSignalTruth()
                        truthTracker.recompute()
                    }
                }
            }

            val sharedCatalog = PlayerDependencies.localMediaRepository
            val libraryProvider = LibraryProvider(this, sharedCatalog ?: controller.getRepository(),
                currentLocalCatalog = { sharedCatalog?.playbackCatalogSnapshot() },
                requireIndexedAuthority = true,
                localReferenceCurrent = { snapshot -> sharedCatalog?.playbackCatalogReferenceCurrent(snapshot) == true },
                selectedFileReadable = { track -> ui9SelectedFileReadable(this, track) })
            val callback = MichiMediaLibrarySessionCallback(
                libraryProvider, stateStore, saveScope,
                onExternalInterruption = controller::invalidateManualStallTicket,
            )

            setMediaNotificationProvider(DefaultMediaNotificationProvider(this))

            val guardedPlayer = Wave2MediaSessionPlayGatePlayer(
                delegate = exoPlayer,
                appPackageName = packageName,
                isUsbRecoveryRequired = controller::requiresSensitivePlayAuthorization,
                isLocalPhoneOwner = {
                    PlayerDependencies.outputAuthority.value.let { it.isLocal && it.endpointId == "local_phone" }
                },
                hasPendingHandoff = {
                    org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot().pending
                },
                onManualStallPlay = { origin ->
                    controller.onAuthorizedManualStallPlay(origin)
                },
                onManualStallPause = {
                    Wave2InAppManualPlayLease.invalidate()
                    controller.onUsbPlaybackPauseCommand()
                },
                onAuthorizeSpeakerRecovery = { false },
                onPerformSensitivePlay = controller::onAuthorizedSensitivePlay,
            )
            guardedPlayer.onStopCommand = {
                Wave2InAppManualPlayLease.invalidate()
                controller.invalidateManualStallTicket()
            }
            guardedPlayer.onSeekCommand = {
                Wave2InAppManualPlayLease.invalidate()
                controller.onUsbSeekCommand()
            }
            guardedPlayer.onSameItemSeekCommand = { index, position ->
                Wave2InAppManualPlayLease.invalidate()
                controller.onUsbSameItemSeekCommand(index, position)
            }
            // API 31/32 media keys bypass UI9SessionPlayer, so the gate itself must
            // consult the same external queue authority before any recovery/Play.
            guardedPlayer.legacyPlayAdmission = {
                callback.externalQueueAuthority.admitExplicitPlay(guardedPlayer)
            }
            guardedPlayer.legacyPlayCurrent = {
                callback.externalQueueAuthority.mayPlay(guardedPlayer)
            }
            // UI9 fences external queue replacement/edits before they reach the USB play gate.
            val sessionQueuePlayer = UI9SessionPlayer(guardedPlayer, callback.externalQueueAuthority)
            this.sessionQueuePlayer = sessionQueuePlayer
            mediaLibrarySession = MediaLibrarySession.Builder(this, sessionQueuePlayer, callback)
                .setSessionActivity(
                    PendingIntent.getActivity(
                        this,
                        0,
                        packageManager?.getLaunchIntentForPackage(packageName),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                )
                .build()
            guardedPlayer.sessionSupplier = { mediaLibrarySession }

            val localCommit = UI9LocalQueueCommit(
                exoPlayer,
                libraryProvider,
                callback.queueRequestEpoch,
                preflightMutation = controller::preflightLocalQueueMutation,
                admitPlay = controller::admitLocalPlay,
                rejectionReasonProvider = { controller.lastLocalPlayRejectionReason },
                onInterruption = controller::invalidateManualStallTicket,
            )
            UI9LocalQueueTransport.attach(this, localCommit)
            UI9LocalQueueTransport.attachRecoverySource(
                this, controller::awaitSensitiveRecoveryTerminal)
            val history = UI9ServiceHistory(serviceScope)
            val startupEpoch = callback.queueRequestEpoch.current()

            // Prepare at most one upcoming library row on IO. The cache is Main-confined and
            // never authorizes the renderer ahead of the audible service occurrence.
            data class GainKey(val queue: String, val track: String, val source: String, val uri: String, val ownerRevision: Long)
            val preparedGain = Wave2PreparedGainCache<GainKey, org.michimusic.core.models.Track>()
            var preparedGainJob: Job? = null
            fun gainKey(item: MediaItem?): GainKey? {
                val media = item ?: return null
                val extras = media.mediaMetadata.extras ?: return null
                if (extras.containsKey(PlaybackMediaMetadata.EXTRA_CUE_PHYSICAL_TRACK_ID)) return null
                val uri = media.localConfiguration?.uri ?: return null
                val id = SignalTruthPlayableMediaIdPolicy.resolve(media.mediaId, true, LibraryProvider.extractSongId(media.mediaId)) ?: return null
                val source = extras.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) ?: return null
                val entry = SignalTruthQueueEntryPolicy.verifiedEntryId(id, extras.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID), source,
                    extras.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID)) ?: return null
                // Do not speculate about preroll/trim of virtual or externally clipped media.
                if (media.clippingConfiguration != MediaItem.ClippingConfiguration.UNSET) return null
                val owner = PlayerDependencies.outputAuthority.value
                if (!owner.isLocal || owner.endpointId != "local_phone") return null
                return GainKey(entry, id, source, uri.toString(), owner.revision)
            }
            fun nextGainItem(): MediaItem? {
                val index = exoPlayer.nextMediaItemIndex
                return if (index in 0 until exoPlayer.mediaItemCount && index != exoPlayer.currentMediaItemIndex)
                    exoPlayer.getMediaItemAt(index) else null
            }
            fun periodKey(index: Int): Wave2PeriodGainRegistry.Key? {
                val timeline = exoPlayer.currentTimeline
                if (index !in 0 until timeline.windowCount) return null
                val w = timeline.getWindow(index, androidx.media3.common.Timeline.Window())
                if (w.firstPeriodIndex != w.lastPeriodIndex) return null
                return Wave2PeriodGainRegistry.keyOf(timeline, timeline.getUidOfPeriod(w.firstPeriodIndex))
            }
            fun clearPreparedGain() { preparedGainJob?.cancel(); preparedGainJob = null; preparedGain.clear(); periodGains.clearNext() }
            fun prepareNextGain() {
                val item = nextGainItem() ?: run { clearPreparedGain(); return }
                val key = gainKey(item) ?: run { clearPreparedGain(); return }
                val owner = PlayerDependencies.outputAuthority.value
                if (!owner.isLocal || owner.endpointId != "local_phone" || owner.revision != key.ownerRevision) { clearPreparedGain(); return }
                val now = android.os.SystemClock.elapsedRealtime()
                if (preparedGain.isPending(key) || preparedGain.isFresh(key, now)) return
                clearPreparedGain()
                val ticket = preparedGain.begin(key)
                val renderKey = periodKey(exoPlayer.nextMediaItemIndex)
                val timelineRevision = restoreTimelineEpoch.get()
                preparedGainJob = serviceScope.launch {
                    val track = try { withContext(Dispatchers.IO) {
                        val candidates = controller.getRepository().loadTracks().filter { it.id == key.track }
                        val fallback = if (candidates.isEmpty()) PlayerDependencies.trackDao?.getTracksById(key.track)
                            ?.map { it.toTrack() }.orEmpty() else emptyList()
                        SignalTruthTrackCandidatePolicy.chooseWithFallback(candidates, fallback, key.uri,
                            item.localConfiguration?.uri?.path)?.takeIf { it.sourceId == key.source }
                    } } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                    catch (_: Exception) { null }
                    if (restoreTimelineEpoch.get() == timelineRevision && gainKey(nextGainItem()) == key &&
                        PlayerDependencies.outputAuthority.value == owner) {
                        val completed = android.os.SystemClock.elapsedRealtime()
                        if (preparedGain.publish(ticket, track, completed) && renderKey != null &&
                            renderKey == periodKey(exoPlayer.nextMediaItemIndex) && renderKey.entry == key.queue &&
                            renderKey.track == key.track && renderKey.source == key.source && renderKey.uri == key.uri)
                            periodGains.publishNext(renderKey, key.ownerRevision, track, completed)
                    } else if (preparedGain.isPending(key)) {
                        preparedGain.publish(ticket, null, android.os.SystemClock.elapsedRealtime())
                    }
                }
            }
            // Prepare only near a known track end, refreshing at most every 30 s;
            // no blocking calls or waits are added to the playback thread.
            serviceScope.launch {
                while (serviceScopeJob.isActive) {
                    val duration = exoPlayer.duration
                    val remaining = if (duration > 0) duration - exoPlayer.currentPosition else Long.MAX_VALUE
                    if (exoPlayer.isPlaying && remaining in 0L..45_000L) prepareNextGain()
                    else clearPreparedGain()
                    delay(1_200L)
                }
            }

            // Bind the service occurrence to the complete Analytics MediaPeriodId.
            // The reading/loading period is NOT accepted as the playing period.
            exoPlayer.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                override fun onEvents(player: Player, events: androidx.media3.exoplayer.analytics.AnalyticsListener.Events) {
                    if (player !== exoPlayer) return
                    // UI9 verified-history observation shares the single Media3 event source.
                    if (events.contains(androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_IS_PLAYING_CHANGED) ||
                        events.contains(androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_MEDIA_ITEM_TRANSITION) ||
                        events.contains(androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_PLAYBACK_STATE_CHANGED)) history.observe(player)
                    val flags = listOf(
                        androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_MEDIA_ITEM_TRANSITION,
                        androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_POSITION_DISCONTINUITY,
                        androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_TIMELINE_CHANGED,
                        androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_TRACKS_CHANGED,
                        androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_AUDIO_POSITION_ADVANCING)
                    val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
                    if (!occurrence.isBound || occurrence.sessionId != evidenceServiceSessionId) return
                    val timeline = player.currentTimeline
                    val index = player.currentMediaItemIndex
                    val periodIndex = player.currentPeriodIndex
                    if (index !in 0 until timeline.windowCount || periodIndex !in 0 until timeline.periodCount) return
                    val window = timeline.getWindow(index, androidx.media3.common.Timeline.Window())
                    if (window.firstPeriodIndex != window.lastPeriodIndex || window.firstPeriodIndex != periodIndex) return
                    val extras = player.currentMediaItem?.mediaMetadata?.extras ?: return
                    if (extras.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID) != occurrence.queueEntryId ||
                        extras.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID) != occurrence.trackId ||
                        extras.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) != occurrence.sourceId) return
                    val ids = flags.filter { events.contains(it) }.mapNotNull { flag ->
                        val event = events.getEventTime(flag)
                        val id = event.currentMediaPeriodId ?: return@mapNotNull null
                        id.takeIf { !it.isAd() && it.windowSequenceNumber >= 0 && event.mediaPeriodId == it &&
                            event.timeline == timeline && event.currentTimeline == timeline &&
                            event.windowIndex == index && event.currentWindowIndex == index &&
                            it.periodUid == timeline.getUidOfPeriod(periodIndex) }
                    }.distinct()
                    if (ids.size == 1) PlayerDependencies.publishRendererPeriod(occurrence, ids.single())
                    else if (ids.size > 1) PlayerDependencies.clearRendererPeriodIfOwned(evidenceServiceSessionId)
                }
            })

            exoPlayer.addListener(object : Player.Listener {
                override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                    restoreTimelineEpoch.incrementAndGet()
                    clearPreparedGain()
                    periodGains.invalidateLookahead()
                    PlayerDependencies.clearRendererPeriodIfOwned(evidenceServiceSessionId)
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val generation = transitionEpoch.advance()
                    localCommit.observeTransition(mediaItem, reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                    // PlayerController uses raw track IDs; MediaLibrary/AudioController
                    // use song/... IDs. Only a playable URI may make a raw ID a track.
                    localFloatDsp.invalidateQuantizationEvidence()
                    val songId = SignalTruthPlayableMediaIdPolicy.resolve(
                        mediaItem?.mediaId, mediaItem?.localConfiguration?.uri != null,
                        mediaItem?.mediaId?.let { LibraryProvider.extractSongId(it) },
                    )
                    // Queue occurrence must be the exact row Media3 is playing.
                    // An untagged external MediaItem remains unprovable at the UI boundary.
                    val metadataExtras = mediaItem?.mediaMetadata?.extras
                    val queueOccurrence = SignalTruthQueueEntryPolicy.verifiedEntryId(
                        songId?.toString(),
                        metadataExtras?.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID),
                        metadataExtras?.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID),
                        metadataExtras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID),
                    )
                    // A gapless transition may retain the same AudioTrack. Never carry
                    // previous source/decoder evidence, but preserve a still-active sink.
                    if (mediaItem != null) {
                    // Publish the independent occurrence BEFORE recomputing the graph.
                    // This rejects old A -> A receipts even when trackId and QueueEntry repeat.
                    PlayerDependencies.publishPlaybackEvidenceOccurrence(
                        org.michimusic.core.models.SignalTruthPlaybackOccurrence(
                            sessionId = evidenceServiceSessionId,
                            mediaEpoch = generation,
                            queueEntryId = queueOccurrence,
                            trackId = songId?.toString(),
                            sourceId = metadataExtras?.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID),
                        ),
                    )
                        truthTracker.onMediaItemTransitionPending(
                            songId?.toString(), generation,
                            playbackSessionId = evidenceServiceSessionId,
                            playbackOccurrenceId = queueOccurrence,
                        )
                        rtpTap.beginMediaEpoch(generation)
                        postDspPcmObserver.beginMediaEpoch(generation)
                    } else {
                        // Null media item revokes the service occurrence synchronously.
                        PlayerDependencies.publishPlaybackEvidenceOccurrence(
                            org.michimusic.core.models.SignalTruthPlaybackOccurrence())
                        truthTracker.onTrackChanged(null)
                        rtpTap.beginMediaEpoch(generation)
                        postDspPcmObserver.beginMediaEpoch(generation)
                    }
                    truthTracker.setPlaybackActive(exoPlayer.isPlaying)
                    val transitionOwner = PlayerDependencies.outputAuthority.value
                    val prepared = preparedGain.consume(gainKey(mediaItem), android.os.SystemClock.elapsedRealtime())
                        ?.takeIf { transitionOwner.isLocal && transitionOwner.endpointId == "local_phone" && it.sourceId == metadataExtras?.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) }
                    preparedGainJob?.cancel(); preparedGainJob = null
                    val renderKey = periodKey(exoPlayer.currentMediaItemIndex)?.takeIf { it.entry == queueOccurrence &&
                        it.track == songId && it.source == metadataExtras?.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) &&
                        it.uri == mediaItem?.localConfiguration?.uri?.toString() }
                    periodGains.publishCurrent(renderKey, transitionOwner.revision, prepared, android.os.SystemClock.elapsedRealtime())
                    replayGainProcessor.onSongChanged(prepared)
                    if (prepared != null) truthTracker.onTrackFileMetadata(prepared, null, generation)
                    truthTracker.recompute()
                    if (songId != null) {
                        saveScope.launch {
                            // UI9: only a catalog-verified row with matching identity may
                            // contribute gain, artwork or file facts for this occurrence.
                            val verifiedItem = mediaItem ?: return@launch
                            val track = try {
                                libraryProvider.resolveVerifiedTrack(verifiedItem)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                            // Apply track gain as soon as the lightweight DAO lookup finishes.
                            // Never wait for MediaMetadataRetriever to open/read the media file.
                            withContext(Dispatchers.Main) {
                                if (transitionEpoch.isCurrent(generation) &&
                                    exoPlayer.currentMediaItem?.let { actual -> actual.mediaId == mediaItem?.mediaId &&
                                        actual.localConfiguration?.uri == mediaItem?.localConfiguration?.uri &&
                                        actual.mediaMetadata.extras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID) ==
                                            metadataExtras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID) &&
                                        actual.mediaMetadata.extras?.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) ==
                                            metadataExtras?.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) } == true) {
                                    if (renderKey != null && renderKey == periodKey(exoPlayer.currentMediaItemIndex) &&
                                        PlayerDependencies.outputAuthority.value == transitionOwner)
                                        periodGains.publishCurrent(renderKey, transitionOwner.revision, track, android.os.SystemClock.elapsedRealtime())
                                    if (track != prepared) replayGainProcessor.onSongChanged(track)
                                    if (track != null &&
                                        metadataExtras?.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) == track.sourceId) {
                                        truthTracker.onTrackFileMetadata(track, null, generation)
                                        controller.refreshArtwork(track, exoPlayer.currentMediaItemIndex)
                                    }
                                    truthTracker.recompute()
                                }
                            }
                            // Only technical file metadata belongs to the slower IO pass.
                            // Capturing the resolved track keeps both facts and identity non-null
                            // without a redundant second null check on the same value.
                            val resolvedTrack = track
                            if (resolvedTrack != null &&
                                metadataExtras?.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) == resolvedTrack.sourceId) {
                                val fileFacts = CurrentSourceMetadata.read(this@MichiPlaybackService, resolvedTrack)
                                if (fileFacts != null) withContext(Dispatchers.Main) {
                                    if (transitionEpoch.isCurrent(generation) &&
                                        exoPlayer.currentMediaItem?.mediaId == mediaItem?.mediaId) {
                                        truthTracker.onTrackFileMetadata(resolvedTrack, fileFacts, generation)
                                        truthTracker.recompute()
                                    }
                                }
                            }
                        }
                    }
                    deferSave()
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) deferSave()
                    if (state == Player.STATE_ENDED || state == Player.STATE_IDLE) {
                        // Reject metadata loaded after the queue has stopped/ended.
                        transitionEpoch.advance()
                        replayGainProcessor.onSongChanged(null)
                        truthTracker.onPlaybackStopped()
                    }
                }

                private var consecutiveErrorCount = 0
                private var playbackSuccessJob: kotlinx.coroutines.Job? = null
                private var lastFailedTrackId: String? = null

                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo, reason: Int) {
                    if (reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                        clearPreparedGain()
                        periodGains.invalidateLookahead()
                        PlayerDependencies.clearRendererPeriodIfOwned(evidenceServiceSessionId)
                    }
                    localFloatDsp.invalidateQuantizationEvidence()
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playbackSuccessJob?.cancel()
                    localFloatDsp.setObservationActive(isPlaying)
                    truthTracker.setPlaybackActive(isPlaying)
                    if (isPlaying) {
                        // Avoid resetting consecutiveErrorCount on transient isPlaying transitions.
                        // Only reset if playback sustains on the main thread for at least 2.5 seconds without error.
                        playbackSuccessJob = serviceScope.launch {
                            kotlinx.coroutines.delay(2500L)
                            consecutiveErrorCount = 0
                            lastFailedTrackId = null
                        }
                    } else {
                        deferSave()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    playbackSuccessJob?.cancel()
                    if (controller.onUsbPlaybackError()) {
                        truthTracker.recompute()
                        return
                    }
                    // A format-changing processor cannot emit original-rate bytes after revocation.
                    // Keep the current item and latest preference; await explicit Play.
                    if (generateSequence<Throwable>(error) { it.cause }.take(16).any {
                            it is Wave2LocalFloatDspAudioProcessor.SrcOutputFailure }) {
                        exoPlayer.pause()
                        android.util.Log.w("MichiPlaybackService", "Local PCM output failed or revoked; manual Play required")
                        localFloatDsp.invalidateQuantizationEvidence()
                        truthTracker.recompute()
                        return
                    }
                    // A disconnected DAC may invalidate AudioTrack. Never mistake an
                    // output failure for a corrupt file and jump to the next song.
                    // Keep current media item and seek position for a new *manual* Play.
                    if (UsbHotplugResumePolicy.isOutputFailure(error.errorCode)) {
                        android.util.Log.w("MichiPlaybackService",
                            "Audio output failed; awaiting explicit recovery, code=${error.errorCode}")
                        exoPlayer.pause()
                        // ERROR_DEAD_OBJECT can precede the USB device callback. Pause first,
                        // then refresh the existing manager so a missing DAC cannot retain its preference.
                        runCatching { PlayerDependencies.usbDacManager?.scanDevices() }
                            .onFailure { android.util.Log.w("MichiPlaybackService", "USB route rescan failed", it) }
                        return
                    }
                    val currentTrackId = exoPlayer.currentMediaItem?.mediaId
                    consecutiveErrorCount++
                    lastFailedTrackId = currentTrackId
                    android.util.Log.e(
                        "MichiPlaybackService",
                        "onPlayerError errorCode=${error.errorCode} message=${error.message} consecutiveErrors=$consecutiveErrorCount " +
                            "mediaId=$currentTrackId mediaItemCount=${exoPlayer.mediaItemCount}",
                    )
                    // Error skip is a low-priority recovery action, NOT a user Play.
                    // Capture source + destination occurrences before scheduling; a
                    // hot-unplug, pause, new controller queue or MI handoff revokes it.
                    fun identityAt(index: Int): UsbHotplugRecoveryIdentity? {
                        if (index !in 0 until exoPlayer.mediaItemCount) return null
                        val item = exoPlayer.getMediaItemAt(index)
                        val owner = PlayerDependencies.outputAuthority.value
                        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
                        return UsbHotplugRecoveryIdentity(
                            index, exoPlayer.mediaItemCount, item.mediaId,
                            item.mediaMetadata.extras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID),
                            item.localConfiguration?.uri?.toString(),
                            item.clippingConfiguration.startPositionMs,
                            item.clippingConfiguration.endPositionMs,
                            owner.revision, intent.generation,
                        )
                    }
                    val source = identityAt(exoPlayer.currentMediaItemIndex)
                    val destination = identityAt(exoPlayer.nextMediaItemIndex)
                    val ticket = if (source != null && destination != null) {
                        Wave2ErrorSkipFence.Ticket(
                            restoreTimelineEpoch.get(), source, destination, source.intentGeneration,
                        )
                    } else null
                    fun observe(): Wave2ErrorSkipFence.Observed {
                        val owner = PlayerDependencies.outputAuthority.value
                        val manager = PlayerDependencies.usbDacManager
                        return Wave2ErrorSkipFence.Observed(
                            timelineEpoch = restoreTimelineEpoch.get(),
                            current = identityAt(exoPlayer.currentMediaItemIndex),
                            next = identityAt(exoPlayer.nextMediaItemIndex),
                            playWhenReady = exoPlayer.playWhenReady,
                            ownerLocalPhone = owner.isLocal && owner.endpointId == "local_phone" &&
                                owner.revision == ticket?.source?.ownerRevision,
                            intentPermitsOriginalGeneration = ticket?.let {
                                org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(
                                    it.originalIntentGeneration)
                            } == true,
                            usbRecoveryRequired = manager?.isRecoveryRequired == true,
                            speakerRecoveryPending = manager?.speakerRecoveryPendingDeviceId != null,
                            serviceAlive = player === exoPlayer && mediaLibrarySession?.player === sessionQueuePlayer,
                            currentIsCue = Wave2CuePersistencePolicy.isTransientId(
                                exoPlayer.currentMediaItem?.mediaId.orEmpty()),
                        )
                    }
                    serviceScope.launch {
                        if (consecutiveErrorCount !in 1..3 ||
                            ticket == null ||
                            !exoPlayer.hasNextMediaItem() ||
                            !Wave2ErrorSkipFence.permitsBefore(ticket, observe())) {
                            exoPlayer.pause()
                            return@launch
                        }
                        // Explicitly select the captured destination, not an
                        // index recomputed from a shuffle queue after suspension.
                        exoPlayer.seekTo(ticket.destination.queueIndex, 0L)
                        if (!Wave2ErrorSkipFence.permitsAfterSeek(ticket, observe())) {
                            exoPlayer.pause()
                            return@launch
                        }
                        exoPlayer.prepare()
                        if (!Wave2ErrorSkipFence.permitsAfterSeek(ticket, observe())) {
                            exoPlayer.pause()
                            return@launch
                        }
                        exoPlayer.play()
                        // Media3 callbacks may synchronously revoke output/queue.
                        if (!Wave2ErrorSkipFence.permitsAfterSeek(ticket, observe())) {
                            exoPlayer.pause()
                        }
                    }
                }
            })
            // The timeline listener must be installed BEFORE IO begins to restore.
            saveScope.launch {
                restorePlaybackState(libraryProvider, callback.queueRequestEpoch, startupEpoch)
            }
        } catch (e: Exception) {
            UI9LocalQueueTransport.detach(this)
            Wave2ExclusiveLabAccess.unbind(evidenceServiceSessionId)
            val stillOwner = PlayerDependencies.signalTruthTracker?.isOwnedBySession(evidenceServiceSessionId) == true
            PlayerDependencies.unregisterLocalDsp(evidenceServiceSessionId)
            PlayerDependencies.headphonePeqProcessor?.clearRendererEvidenceFenceIfOwned(evidenceServiceSessionId)
            PlayerDependencies.clearPlaybackEvidenceOccurrenceIfOwned(evidenceServiceSessionId)
            PlayerDependencies.signalTruthTracker?.detachServiceSession(evidenceServiceSessionId)
            android.util.Log.e("MichiPlaybackService", "No se pudo iniciar servicio de audio", e)
            mediaLibrarySession?.release()
            mediaLibrarySession = null
            playerController?.release(ownerSessionId = evidenceServiceSessionId, releaseSharedAudioEffects = stillOwner)
            playerController = null
            player = null
            stopSelf() // fail closed instead of keeping a broken service visible
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveNow()
        val shouldStop = mediaLibrarySession?.player?.playWhenReady != true
        if (shouldStop) stopSelf()
    }

    override fun onDestroy() {
        UI9LocalQueueTransport.detach(this)
        transitionEpoch.advance() // invalidate in-flight metadata lookups
        saveNow()
        saveJob?.cancel()
        saveScopeJob.cancel()
        serviceScopeJob.cancel()
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        sessionQueuePlayer = null
        val controller = playerController
        playerController = null
        player = null
        val stillOwner = PlayerDependencies.signalTruthTracker?.isOwnedBySession(evidenceServiceSessionId) == true
        controller?.release(ownerSessionId = evidenceServiceSessionId, releaseSharedAudioEffects = stillOwner)
        Wave2ExclusiveLabAccess.unbind(evidenceServiceSessionId)
        if (stillOwner) {
            PlayerDependencies.audioEffects?.isBypassedByHeadphoneProfile = false
            PlayerDependencies.crossfeedProcessor?.setEnabled(false, 0.15, Wave2CrossfeedAudioProcessor.RouteGate { false })
            PlayerDependencies.crossfeedProcessor = null
            PlayerDependencies.stopPcmStreaming()
            PlayerDependencies.rtpPcmAudioTap = null
        }
        PlayerDependencies.unregisterLocalDsp(evidenceServiceSessionId)
        PlayerDependencies.headphonePeqProcessor?.clearRendererEvidenceFenceIfOwned(evidenceServiceSessionId)
        PlayerDependencies.clearPlaybackEvidenceOccurrenceIfOwned(evidenceServiceSessionId)
        PlayerDependencies.signalTruthTracker?.detachServiceSession(evidenceServiceSessionId)
        PlayerDependencies.replayGainProcessor?.takeIf { stillOwner }?.onSongChanged(null)
        super.onDestroy()
    }

    private fun restorationSnapshot(p: ExoPlayer): Wave2StartupRestoreFence.Snapshot {
        val owner = PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        return Wave2StartupRestoreFence.Snapshot(
            timelineEpoch = restoreTimelineEpoch.get(),
            mediaItemCount = p.mediaItemCount,
            hasCurrentMediaItem = p.currentMediaItem != null,
            playWhenReady = p.playWhenReady,
            playbackIdle = p.playbackState == Player.STATE_IDLE,
            repeatMode = p.repeatMode,
            shuffleMode = p.shuffleModeEnabled,
            ownerLocalPhone = owner.isLocal && owner.endpointId == "local_phone",
            ownerRevision = owner.revision,
            intentLocalAllowed = intent.localAllowed,
            intentPending = intent.pending,
            intentGeneration = intent.generation,
            serviceAlive = player === p && mediaLibrarySession?.player === sessionQueuePlayer,
        )
    }

    private suspend fun restorePlaybackState(
        provider: LibraryProvider,
        requestEpoch: UI9QueueRequestEpoch,
        startupEpoch: Long,
    ) {
        if (!requestEpoch.isCurrent(startupEpoch)) return
        val p = withContext(Dispatchers.Main) { player } ?: return
        val before = withContext(Dispatchers.Main) { restorationSnapshot(p) }
        if (!Wave2StartupRestoreFence.mayCommit(before, before)) return
        val saved = stateStore.restore()
        if (saved.mediaIds.isEmpty() ||
            Wave2CuePersistencePolicy.containsTransientId(saved.mediaIds) ||
            saved.startIndex !in saved.mediaIds.indices || saved.positionMs < 0L) return
        val receipt = try {
            // UI9 verifies the complete saved identity/catalog vector and resolves every
            // row through the indexed catalog authority; any mismatch rejects the queue.
            val resolved = provider.resolveSavedQueue(saved) ?: return
            val revalidated = provider.revalidateForCommit(resolved, saved.startIndex) ?: return
            // Read-only Android SAF preflight; IPC/opening providers happens on IO.
            // Persisted grants alone are never interpreted as authority or denial.
            val safCheck = Wave2SafAndroidRestorePreflight(this@MichiPlaybackService)
                .inspectResolved(revalidated.items)
            if (!safCheck.decision.mayRestore) {
                android.util.Log.w("MichiPlaybackService",
                    "Saved queue not restored: SAF failed=${safCheck.decision.rejected} " +
                        "unknown=${safCheck.decision.uncertain}")
                return
            }
            safCheck.grantBudget?.let { budget ->
                if (budget.approachingLimit) {
                    android.util.Log.w("MichiPlaybackService",
                        "SAF persisted grants near quota: ${budget.grantsUsed}/${budget.capacity}")
                }
            }
            revalidated
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            android.util.Log.w("MichiPlaybackService", "Saved queue could not be verified")
            null
        } ?: return
        withContext(Dispatchers.Main) {
            // Never overwrite an already installed queue or active playback request.
            if (player !== p || p.mediaItemCount != 0 || p.playWhenReady) return@withContext
            if (!Wave2StartupRestoreFence.mayCommit(before, restorationSnapshot(p))) return@withContext
            requestEpoch.publishIfCurrent(startupEpoch) {
                if (!receipt.isCurrent()) return@publishIfCurrent
                p.setMediaItems(receipt.items, saved.startIndex, saved.positionMs)
                if (!requestEpoch.isCurrent(startupEpoch) || !receipt.isCurrent()) return@publishIfCurrent
                p.repeatMode = saved.repeatMode
                if (!requestEpoch.isCurrent(startupEpoch) || !receipt.isCurrent()) return@publishIfCurrent
                p.shuffleModeEnabled = saved.shuffleMode
                if (requestEpoch.isCurrent(startupEpoch) && receipt.isCurrent()) p.prepare()
            }
        }
    }

    private fun deferSave() {
        saveJob?.cancel()
        saveJob = saveScope.launch {
            delay(3000)
            // saveScope runs on Dispatchers.IO, but ExoPlayer/Player must only be touched from
            // its application thread (main). Reading the snapshot has to happen on Main; only
            // the actual persistence (SharedPreferences write) is left on this IO-scoped
            // coroutine. See snapshotState()/saveNow() below.
            val state = withContext(Dispatchers.Main) { snapshotState() } ?: return@launch
            stateStore.save(state)
        }
    }

    // Called directly from onTaskRemoved()/onDestroy(), both of which the Android framework
    // already invokes on the main thread - so this stays a plain synchronous read+persist
    // for them, with no dispatcher hop needed.
    private fun saveNow() {
        val state = snapshotState() ?: return
        stateStore.save(state)
    }

    // The only part of saving that touches the Player. Must always be called from the
    // player's application thread (main) - see the callers above for how each one guarantees
    // that.
    private fun snapshotState(): PlaybackStateStore.SavedState? {
        val p = player ?: return null
        val count = p.mediaItemCount
        if (count == 0) return null
        val ids = (0 until count).map { p.getMediaItemAt(it).mediaId }
        // Clips carry ephemeral owner/queue receipts. They cannot be resumed
        // after process death, even if only one row in the playlist is virtual.
        // Write an empty state rather than leaving an unrelated older queue.
        if (Wave2CuePersistencePolicy.containsTransientId(ids)) return PlaybackStateStore.SavedState()
        val items = (0 until count).map { p.getMediaItemAt(it) }
        val identities = items.mapNotNull(::savedTrackIdentity)
        val committed = ui9CommitIdentities(items)
        return PlaybackStateStore.SavedState(
            mediaIds = ids,
            startIndex = p.currentMediaItemIndex,
            positionMs = p.currentPosition,
            repeatMode = p.repeatMode,
            shuffleMode = p.shuffleModeEnabled,
            // Never persist a compressed identity vector: it would shift occurrences.
            identities = identities.takeIf { it.size == items.size }.orEmpty(),
            catalogRevisionKey = committed?.let { UI9CatalogRevision.process.privateStateKey() },
            catalogRevisions = committed?.map { it.catalogRevision }.orEmpty(),
            indexRevisions = committed?.map { it.indexRevision }.orEmpty(),
        )
    }
}
