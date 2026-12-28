package org.michimusic.mobile.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ripple
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import kotlinx.coroutines.launch
import org.michimusic.mobile.playback.SettingsReplayGainEdit
import org.michimusic.mobile.playback.SettingsReplayGainGateway
import org.michimusic.mobile.playback.SettingsReplayGainSnapshot
import org.michimusic.player.ReplayGainMode
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.lerp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.michimusic.mobile.ui.theme.AeroHairline
import org.michimusic.mobile.ui.theme.MichiAuroraCyan
import org.michimusic.mobile.ui.theme.MichiAuroraLavender
import org.michimusic.mobile.ui.theme.TextSecondary
import org.koin.compose.koinInject
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.player.PlayerDependencies
import org.michimusic.core.models.SignalEvidenceType
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.SignalDestination
import org.michimusic.mobile.playback.SignalGraphUi
import org.michimusic.mobile.playback.SignalStageAction
import org.michimusic.mobile.playback.SignalStageUi
import org.michimusic.mobile.playback.SignalTruthEvidencePolicy
import org.michimusic.mobile.playback.SignalTruthChainPresentation
import org.michimusic.mobile.playback.SignalTruthGraphProjector
import org.michimusic.mobile.playback.SignalTruthFourAxisProjector
import org.michimusic.mobile.playback.SignalTruthUsbBackend
import org.michimusic.mobile.playback.SignalTruthSurfaceReader
import org.michimusic.mobile.playback.SignalTruthResolver
import org.michimusic.mobile.playback.SignalSourcePresentation
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import org.michimusic.mobile.playback.formatSignalDisplayUnitsForDirection
import org.michimusic.mobile.playback.formatSignalRateKhz
import org.michimusic.mobile.playback.SignalTruthFlowModel
import org.michimusic.mobile.playback.SignalFlowTone
import org.michimusic.mobile.playback.SignalTruthUiSnapshot
import org.michimusic.mobile.playback.signalTruthHeaderSummary
import org.michimusic.mobile.ui.components.wave2.Wave2SignalTruthBackendSection
import org.michimusic.mobile.ui.components.premium.AeroFloatingSurface
import org.michimusic.mobile.ui.theme.AeroGraphite
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SecondaryPurple
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.UsbDacInfo
import org.michimusic.player.UsbDacManager
import org.michimusic.player.Wave2UsbExclusiveUiControls


/** One coherent sender-side sample, never a receiver or DAC acknowledgement. */
private data class SenderSample(val sessionId: String? = null, val packets: Long = 0L,
    val active: Boolean = false, val generation: Long = 0L, val ssrc: Long? = null,
    val senderReceipt: org.michimusic.core.models.SignalTruthReceipt? = null)

/** Immutable geometry of one real graph edge, reused across animation frames.
 * Sampling happens only when layout changes; onDraw never allocates PathMeasure. */
private const val NEON_FLOW_PATTERN_DP = 128f

private data class SignalRailGeometry(
    val fromId: String,
    val toId: String,
    val path: Path,
    val points: List<Offset>,
    val length: Float,
    val startDistancePx: Float,
) {
    val key: Pair<String, String> get() = fromId to toId
}

private fun signalRailPath(from: Offset, to: Offset): Path = Path().apply {
    moveTo(from.x, from.y)
    if (kotlin.math.abs(from.x - to.x) < 0.5f) {
        lineTo(to.x, to.y)
    } else {
        val midY = (from.y + to.y) / 2f
        cubicTo(from.x, midY, to.x, midY, to.x, to.y)
    }
}

/** Mobile-first inspector: real stages, one expanded stage, no playback side-effects.
 * DSP changes are delegated to the existing editor; mixer controls to UsbDacManager.
 * This is presentation, NOT a substitute for owner-bound playback evidence receipts.
 */
@Composable
fun SignalTruthMobileSheet(
    observation: AudioSignalObservation,
    activeEndpoint: PlaybackEndpoint,
    currentTrack: Track?,
    isRemote: Boolean,
    streamSelectedBySession: Boolean,
    queueEntryId: String? = null,
    evidenceNowMsOverride: Long? = null,
    playbackActive: Boolean = false,
    initialSnapshot: SignalTruthUiSnapshot? = null,
    onUiSnapshotChanged: ((SignalTruthUiSnapshot) -> Unit)? = null,
    onOpenEqualizer: () -> Unit,
    onOpenOutputRoutes: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isStream = SignalTruthEvidencePolicy.isMichiStream(isRemote, activeEndpoint, streamSelectedBySession)
    val destination = when {
        isStream -> SignalDestination.MICHI_STREAM
        isRemote -> SignalDestination.REMOTE_HOST
        else -> SignalDestination.LOCAL
    }
    val sheetLifecycle = LocalLifecycleOwner.current.lifecycle
    val koinAvailable = remember {
        org.koin.core.context.GlobalContext.getOrNull() != null
    }
    // These are *sender* receipts sampled from the live ReceiverLite session,
    // NEVER proof that the remote receiver rendered PCM or that its DAC is active.
    val streamManager = if (isStream && koinAvailable) {
        runCatching { koinInject<PlaybackSessionManager>() }.getOrNull()
    } else null
    var senderSample by remember(isStream, activeEndpoint.id) { mutableStateOf(SenderSample()) }
    LaunchedEffect(streamManager, isStream, activeEndpoint.id, sheetLifecycle) {
        if (isStream && streamManager != null) {
            sheetLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    while (true) {
                        val session = streamManager.sessionState.value
                        val liveId = streamManager.activeReceiverSessionId
                        val valid = session.isRemoteActive && session.activeEndpoint.id == activeEndpoint.id &&
                            streamManager.isStreamReceiver && !liveId.isNullOrBlank()
                        val generationBefore = streamManager.activeRtpSenderGeneration
                        val ssrcBefore = streamManager.activeReceiverRtpSsrc
                        val snapshot = if (valid) streamManager.getRtpMetrics() else null
                        // A sender rotation can occur during sampling. Reject mixed generations.
                        val active = valid && org.michimusic.mobile.playback.SignalTruthRtpSenderReceipt
                            .isBoundToActiveSender(
                                liveId, streamManager.activeReceiverSessionId,
                                generationBefore, streamManager.activeRtpSenderGeneration,
                                ssrcBefore, streamManager.activeReceiverRtpSsrc, snapshot,
                            )
                        val receipt = if (active) org.michimusic.mobile.playback.SignalTruthRtpSenderReceipt
                            .verifiedSenderReceipt(
                                destination, activeEndpoint.id,
                                liveId, streamManager.activeReceiverSessionId,
                                generationBefore, streamManager.activeRtpSenderGeneration,
                                ssrcBefore, streamManager.activeReceiverRtpSsrc, snapshot,
                                android.os.SystemClock.elapsedRealtime(),
                            ) else null
                        senderSample = if (receipt != null) SenderSample(
                            liveId, snapshot!!.packetsSent, true, generationBefore, ssrcBefore, receipt,
                        ) else SenderSample()
                        delay(1000L) // lifecycle cancellation stops polling when sheet closes/backgrounds
                    }
                } finally {
                    senderSample = SenderSample()
                }
            }
        } else {
            senderSample = SenderSample()
        }
    }
    // Do not inspect phone route or show USB controls while controlling a remote endpoint.
    val usbManager = if (destination == SignalDestination.LOCAL && koinAvailable) {
        runCatching { koinInject<UsbDacManager>() }.getOrNull()
    } else null
    val routeStatus by (usbManager?.routeStatus?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf<AudioRouteStatus>(AudioRouteStatus.NoDevice)
    })
    val dacInfo by (usbManager?.dacState?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(UsbDacInfo())
    })
    val routeEvidence = if (destination == SignalDestination.LOCAL) audioRouteEvidence(routeStatus) else null
    val usbConfirmed = routeStatus is AudioRouteStatus.Confirmed &&
        dacInfo.isConnected && (routeStatus as AudioRouteStatus.Confirmed).device.androidDeviceId == dacInfo.deviceId

    // Do not join local player evidence with a different visible track. This
    // is a conservative guard, not a full library/queue/epoch transport receipt.
    // Expire proofs even if StateFlow stops updating; this is not itself a producer receipt.
    var evidenceNowMs by remember { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(sheetLifecycle) {
        sheetLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                evidenceNowMs = android.os.SystemClock.elapsedRealtime()
                delay(1000L)
            }
        }
    }
    // A new service transition invalidates stale PCM receipts immediately, including
    // repeat-one A -> A where queueEntryId and trackId do not change.
    val liveOccurrence by PlayerDependencies.playbackEvidenceOccurrence.collectAsStateWithLifecycle()
    val effectiveEvidenceNowMs = evidenceNowMsOverride ?: SignalTruthSurfaceReader.evaluationNow(
        evidenceNowMs, android.os.SystemClock.elapsedRealtime(),
    )
    val safeObservation = SignalTruthSurfaceReader.read(
        observation = observation,
        visibleTrackId = currentTrack?.id,
        visibleSourceId = currentTrack?.sourceId,
        usesLocalDecoder = destination != SignalDestination.REMOTE_HOST,
        queueEntryId = queueEntryId,
        liveOccurrence = liveOccurrence,
        nowElapsedMs = effectiveEvidenceNowMs,
    )
    // Wake Compose when the 500 ms local PCM Neon Flow causal activity window expires
    // even if no other Flow/state update arrives. MICHI_STREAM uses the RTP sender receipt
    // TTL directly (polled at 1000 ms), avoiding a 1 Hz strobe against the 500 ms PCM cutoff.
    val rawLastAdvanceMs = if (destination == SignalDestination.LOCAL) {
        safeObservation.lastPcmAdvanceElapsedMs
    } else 0L
    LaunchedEffect(rawLastAdvanceMs, playbackActive, evidenceNowMsOverride, sheetLifecycle) {
        if (evidenceNowMsOverride != null || !playbackActive || rawLastAdvanceMs <= 0L) return@LaunchedEffect
        sheetLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val deadline = rawLastAdvanceMs + org.michimusic.core.models.SignalTruthEvidencePolicy.ACTIVITY_MAX_IDLE_MS
            val remaining = deadline - android.os.SystemClock.elapsedRealtime()
            if (remaining > 0L) {
                delay(remaining + 5L)
                evidenceNowMs = android.os.SystemClock.elapsedRealtime()
            }
        }
    }
    val provenanceItems = remember(safeObservation, activeEndpoint, currentTrack, isRemote, streamSelectedBySession) {
        SignalTruthResolver.resolveProvenance(safeObservation, activeEndpoint, currentTrack, isRemote,
            streamSelectedBySession)
    }
    // The queue entry/source/transport session disambiguate the UI expansion.
    // They are NOT independent receipts from the audio decoder or remote DAC.
    val liveStreamSession = if (isStream && streamManager != null) {
        streamManager.sessionState.collectAsStateWithLifecycle().value
    } else null
    val liveRtpEpoch = if (isStream && streamManager != null && liveStreamSession != null) {
        val sBefore = streamManager.activeReceiverSessionId
        val gBefore = streamManager.activeRtpSenderGeneration
        val ssrcBefore = streamManager.activeReceiverRtpSsrc
        val sAfter = streamManager.activeReceiverSessionId
        val gAfter = streamManager.activeRtpSenderGeneration
        val ssrcAfter = streamManager.activeReceiverRtpSsrc
        val activeRemote = liveStreamSession.isRemoteActive && liveStreamSession.activeEndpoint.id == activeEndpoint.id &&
            streamManager.isStreamReceiver
        if (activeRemote && !sBefore.isNullOrBlank() && sBefore == sAfter &&
            gBefore > 0L && gBefore == gAfter && ssrcBefore != null && ssrcBefore == ssrcAfter) {
            org.michimusic.core.models.SignalTruthEpoch(
                playbackSessionId = sBefore,
                trackGeneration = gBefore,
                decoderGeneration = 0L,
                audioTrackGeneration = 0L,
                routeGeneration = 0L,
                endpointId = activeEndpoint.id,
                mediaEpoch = gBefore,
                sourceId = "transport:rtp_sender",
                queueEntryId = "sender-lease:$gBefore",
                rtpSenderGeneration = gBefore,
                rtpSsrc = ssrcBefore,
                transportSessionId = sBefore,
            )
        } else null
    } else null
    val currentSenderSample = senderSample.takeIf { sample ->
        liveRtpEpoch != null &&
            sample.active && sample.senderReceipt != null &&
            org.michimusic.core.models.SignalTruthEvidencePolicy.isObserved(
                sample.senderReceipt, liveRtpEpoch, effectiveEvidenceNowMs,
            ) && sample.sessionId == liveRtpEpoch.playbackSessionId &&
            sample.generation > 0L && sample.generation == liveRtpEpoch.rtpSenderGeneration &&
            sample.ssrc != null && sample.ssrc == liveRtpEpoch.rtpSsrc
    } ?: SenderSample()
    val structuredOwnerKey = remember(
        activeEndpoint.id, currentTrack?.source, currentTrack?.sourceId, currentTrack?.id,
        queueEntryId, currentSenderSample.sessionId, observation.trackGeneration,
        observation.audioTrackGeneration, observation.routeGeneration,
    ) {
        org.michimusic.core.models.SignalTruthOwnerKey(
            endpointId = activeEndpoint.id,
            sourceKind = currentTrack?.source?.name ?: "unknown-source",
            sourceOwnerId = currentTrack?.sourceId ?: "unknown-owner",
            trackId = currentTrack?.id ?: "none",
            queueEntryId = queueEntryId ?: "unknown-entry",
            rtpSessionId = currentSenderSample.sessionId ?: "no-rtp-session",
            trackGeneration = observation.trackGeneration,
            audioTrackGeneration = observation.audioTrackGeneration,
            routeGeneration = observation.routeGeneration,
        )
    }
    val ownerKey = structuredOwnerKey.toStableKey()
    // Route evidence has its own instance/generation contract and must not depend
    // on a sink format timestamp; unknown DAC format remains a separate caveat.
    val routeIsObserved = routeEvidence?.hasCurrentEvidence == true
    val localDspRows = if (destination == SignalDestination.LOCAL) {
        rememberSignalTruthDspStageRows(queueEntryId, currentTrack?.id, currentTrack?.sourceId)
    } else emptyList()
    var usbExclusiveSnapshot by remember { mutableStateOf<Wave2UsbExclusiveUiControls.Snapshot?>(null) }
    LaunchedEffect(destination, activeEndpoint.id, sheetLifecycle) {
        if (destination != SignalDestination.LOCAL) {
            usbExclusiveSnapshot = null
            return@LaunchedEffect
        }
        sheetLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    usbExclusiveSnapshot = runCatching { Wave2UsbExclusiveUiControls.snapshot() }.getOrNull()
                    delay(500L)
                }
            } finally {
                usbExclusiveSnapshot = null
            }
        }
    }
    val usbBackendFact = usbExclusiveSnapshot?.let { snapshot ->
        val active = snapshot.status == Wave2UsbExclusiveUiControls.Status.PREPARED ||
            snapshot.status == Wave2UsbExclusiveUiControls.Status.PREPARING
        if (!active) null else SignalTruthUsbBackend(
            active = true,
            status = snapshot.status.name,
            sampleRateHz = snapshot.transport?.sampleRateHz ?: snapshot.offer?.sampleRateHz,
            validBits = snapshot.transport?.validBits ?: snapshot.offer?.validBits,
            wireBits = snapshot.transport?.wireBits ?: snapshot.offer?.wireBits,
            completedFrames = snapshot.transport?.completedFrames,
        )
    }
    val routeAndroidType = when (val r = routeStatus) {
        is AudioRouteStatus.Confirmed -> r.device.androidType
        is AudioRouteStatus.RoutedElsewhere -> r.actual.androidType
        else -> null
    }
    val graph = remember(provenanceItems, safeObservation, destination, ownerKey, routeEvidence, usbConfirmed,
        currentSenderSample, routeIsObserved, localDspRows, usbBackendFact, routeAndroidType, liveRtpEpoch) {
        SignalTruthGraphProjector.project(
            provenance = provenanceItems,
            observation = safeObservation,
            destination = destination,
            ownerKey = ownerKey,
            routeDescription = routeEvidence?.let { evidence ->
                if (evidence.hasCurrentEvidence) evidence.deviceLabel.takeIf { it.isNotBlank() }
                    ?: "Salida Android sin identificar"
                else null
            },
            routeObserved = routeIsObserved,
            canConfigureUsb = usbConfirmed,
            rtpSenderSessionId = currentSenderSample.sessionId,
            rtpPacketsSent = currentSenderSample.packets,
            rtpSenderActive = currentSenderSample.active,
            rtpSenderReceipt = currentSenderSample.senderReceipt,
            nowElapsedMs = effectiveEvidenceNowMs,
            dspStageRows = localDspRows,
            usbBackend = usbBackendFact,
            routeAndroidType = routeAndroidType,
            liveRtpEpoch = liveRtpEpoch,
            structuredOwnerKey = structuredOwnerKey,
        )
    }
    val modeManager = PlayerDependencies.audioModeManager
    val currentMode: org.michimusic.core.models.AudioProcessingMode? =
        if (modeManager != null) modeManager.currentMode.collectAsStateWithLifecycle().value else null
    val contextForSpatializer = LocalContext.current
    var spatializerDetail by remember(destination, currentMode, contextForSpatializer) {
        mutableStateOf<String?>(null)
    }
    val activeFormatForSpatializer = safeObservation.outputConfig ?: safeObservation.decodedFormat
    DisposableEffect(sheetLifecycle, destination, currentMode, contextForSpatializer, activeFormatForSpatializer) {
        fun refreshSpatializer() {
            spatializerDetail = if (destination != SignalDestination.LOCAL) null
            else {
                val am = contextForSpatializer.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
                val audioAttrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                val audioFmt = activeFormatForSpatializer?.takeIf {
                    it.sampleRate > 0 && it.channels in 1..2
                }?.let { fmt ->
                    val enc = org.michimusic.player.SignalTruthE2eIntegrityAuditor.resolveAndroidSpatializerEncoding(fmt.pcmEncoding)
                        ?: return@let null
                    val mask = if (fmt.channels == 1) android.media.AudioFormat.CHANNEL_OUT_MONO
                        else android.media.AudioFormat.CHANNEL_OUT_STEREO
                    runCatching {
                        android.media.AudioFormat.Builder()
                            .setSampleRate(fmt.sampleRate)
                            .setChannelMask(mask)
                            .setEncoding(enc)
                            .build()
                    }.getOrNull()
                }
                val (_, detail) = org.michimusic.player.SignalTruthE2eIntegrityAuditor.inspectSpatializer(
                    audioManager = am,
                    audioAttributes = audioAttrs,
                    audioFormat = audioFmt,
                    appRequestedNeverSpatialize = currentMode == org.michimusic.core.models.AudioProcessingMode.TRANSPARENT,
                )
                detail
            }
        }
        refreshSpatializer()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshSpatializer()
        }
        sheetLifecycle.addObserver(observer)
        onDispose { sheetLifecycle.removeObserver(observer) }
    }
    val remoteSourceVerdict = remember(
        destination,
        safeObservation.observedStreamInputMime,
        safeObservation.observedStreamInputMimeEpoch,
        safeObservation.observedStreamInputSampleRateHz,
        safeObservation.observedStreamInputBitDepth,
        safeObservation.observedHttpResponseContentType,
        safeObservation.observedHttpResponseEpoch,
        safeObservation.sourceFormat,
        safeObservation.decodedFormat,
        safeObservation.decodedObservedAtMs,
        currentTrack,
    ) {
        evaluateRemoteSourceForObservation(safeObservation, destination, currentTrack)
    }
    val audioTrackObservedRateHz = safeObservation.outputConfig
        ?.takeIf { safeObservation.outputObservedAtMs > 0L }
        ?.sampleRate?.takeIf { it > 0 }
    val halOutputAssessment = remember(destination, safeObservation.sourceFormat?.sampleRate, audioTrackObservedRateHz) {
        if (destination == SignalDestination.LOCAL) {
            val sr = safeObservation.sourceFormat?.sampleRate ?: 0
            org.michimusic.player.SignalTruthDapAndAAudioPolicy.assess(
                sourceSampleRateHz = sr,
                probe = null, // No native API 34+ AAudio probe wired yet; report honest non-verification.
                audioTrackObservedRateHz = audioTrackObservedRateHz,
            )
        } else null
    }
    val fourAxis = remember(safeObservation, graph, spatializerDetail, remoteSourceVerdict, halOutputAssessment) {
        SignalTruthFourAxisProjector.project(
            observation = safeObservation,
            graph = graph,
            remoteSourceVerdict = remoteSourceVerdict,
            spatializerDetail = spatializerDetail,
            halAssessmentExplanation = halOutputAssessment?.explanation,
        )
    }
    // Optional source summary or compatible accredited PCM endpoints only (AG-AUD-05).
    val sourceSummary = SignalSourcePresentation.describe(
        if (destination == SignalDestination.REMOTE_HOST) null else safeObservation.sourceFormat,
        currentTrack,
    )
    val headerSummary = remember(sourceSummary, safeObservation, localDspRows, destination) {
        signalTruthHeaderSummary(sourceSummary, safeObservation, localDspRows, destination)
    }
    val outputAuthority by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val modeAuthorityAvailable = destination == SignalDestination.LOCAL &&
        modeManager != null &&
        outputAuthority.isLocal &&
        outputAuthority.endpointId == "local_phone" &&
        currentMode != null
    val effectiveModeRow = localDspRows.firstOrNull {
        it.id == "mode" && it.state == org.michimusic.mobile.playback.SignalTruthDspStageProjection.State.OBSERVED
    }
    val modeDiffers = effectiveModeRow?.effectiveMode != null && currentMode != null &&
        effectiveModeRow.effectiveMode != currentMode.name
    var showModeControls by remember(graph.ownerKey, outputAuthority.revision, modeAuthorityAvailable) {
        mutableStateOf(false)
    }
    // Technical explanations and settings are progressive disclosure, closed initially
    // unless restored from an identity-compatible return lease.
    var showTechnicalDetails by remember(graph.ownerKey) {
        mutableStateOf(initialSnapshot?.showTechnicalDetails ?: false)
    }
    var showSettings by remember(graph.ownerKey) {
        mutableStateOf(initialSnapshot?.showSettings ?: false)
    }
    // Only one stage/setting can be expanded. A new track/epoch drops old expansion.
    var expandedStageId by remember(graph.ownerKey) {
        mutableStateOf(initialSnapshot?.expandedStageId)
    }
    LaunchedEffect(graph.nodes.map { it.stableId }, graph.controls.map { it.stableId }) {
        if (expandedStageId != null && (graph.nodes + graph.controls).none { it.stableId == expandedStageId }) {
            expandedStageId = null
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = true,
            dismissOnBackPress = true,
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            // Content-sized by default; only a tall chain reaches the 90% cap
            // and then scrolls internally. Small screens keep the same material.
            val maxPopupHeight = maxHeight * 0.90f
            // The scrim is a sibling behind the floating surface, not a clickable
            // parent. A full-size clickable parent would swallow every tap inside.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color(0xA6080C12))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClickLabel = "Cerrar",
                        onClick = onDismiss,
                    )
                    .semantics { contentDescription = "Tocar fuera para cerrar Signal Truth" }
                    .testTag("signal_truth_dismiss_scrim"),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = Color.Transparent,
                    shadowElevation = 14.dp,
                    border = if (LocalVisualPreferences.current.highContrast) {
                        BorderStroke(1.5.dp, PureWhite)
                    } else {
                        BorderStroke(1.dp, Color(0x526F7F91))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 420.dp)
                        .heightIn(max = maxPopupHeight)
                        .semantics { paneTitle = "Signal Truth" }
                        .testTag("signal_truth_popup"),
                ) {
        val sheetPrefs = LocalVisualPreferences.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxPopupHeight)
                .then(
                    if (sheetPrefs.highContrast) Modifier.background(SurfaceObsidian)
                    else Modifier.background(
                        Brush.linearGradient(
                            colorStops = arrayOf(
                                0.00f to Color(0xFF34404C),
                                0.34f to Color(0xFF2B3642),
                                1.00f to Color(0xFF232C36),
                            ),
                        ),
                    ),
                ),
        ) {
            if (!sheetPrefs.highContrast) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, Color(0x1CFFFFFF), Color.Transparent),
                            ),
                        ),
                )
            }
            val modeLabel = when {
                !modeAuthorityAvailable -> "Modo N/D"
                modeDiffers -> "${audioModeShortLabel(currentMode!!)}*"
                else -> audioModeShortLabel(currentMode!!)
            }
            val modeContentDescription = when {
                !modeAuthorityAvailable ->
                    "Modo de audio no disponible sin autoridad local"
                modeDiffers ->
                    "Modo solicitado ${currentMode!!.name}; el modo efectivo observado difiere"
                else -> "Cambiar modo de audio (${currentMode!!.name})"
            }
            val headerTrackTitle = currentTrack?.title?.takeIf { it.isNotBlank() }
                ?: when (destination) {
                    SignalDestination.LOCAL -> "Cómo llega la música a tu salida"
                    SignalDestination.MICHI_STREAM -> "Qué sale del teléfono hacia Michi Stream"
                    SignalDestination.REMOTE_HOST -> "Qué sabemos del host remoto"
                }
            val headerArtist = currentTrack?.artist?.takeIf { it.isNotBlank() }
            val hasAccreditedSrcChange = remember(safeObservation, localDspRows, destination) {
                if (destination != SignalDestination.LOCAL) return@remember false
                val observedSrc = localDspRows.any {
                    it.id == "src" && it.state == org.michimusic.mobile.playback.SignalTruthDspStageProjection.State.OBSERVED
                }
                if (observedSrc) return@remember true
                val dec = safeObservation.decodedFormat
                val out = safeObservation.outputConfig
                safeObservation.decodedObservedAtMs > 0L && safeObservation.outputObservedAtMs > 0L &&
                    dec != null && out != null && dec.sampleRate > 0 && out.sampleRate > 0 &&
                    (dec.sampleRate != out.sampleRate || (dec.bitDepth > 0 && out.bitDepth > 0 && dec.bitDepth != out.bitDepth))
            }
            val showHeaderConversion = hasAccreditedSrcChange
            val prefs = LocalVisualPreferences.current
            val headerAccent = if (prefs.highContrast) PureWhite else MichiAuroraCyan
            @Composable
            fun ModeSelectorPill(modifier: Modifier = Modifier) {
                Box(
                    modifier = modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 72.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            enabled = modeAuthorityAvailable,
                            role = Role.Button,
                            onClick = { showModeControls = !showModeControls },
                        )
                        .semantics(mergeDescendants = true) {
                            contentDescription = modeContentDescription
                            if (modeAuthorityAvailable) {
                                stateDescription = if (showModeControls) "Expandido" else "Contraído"
                            }
                        }
                        .testTag("signal_truth_mode_toggle"),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier
                            .background(
                                color = if (prefs.highContrast) SurfaceObsidian
                                else if (modeAuthorityAvailable) Color(0x8011272D)
                                else Color(0x4026343D),
                                shape = RoundedCornerShape(10.dp),
                            )
                            .border(
                                width = 1.dp,
                                color = if (prefs.highContrast) PureWhite.copy(alpha = 0.7f)
                                else if (modeAuthorityAvailable) Color(0x3D77D6DF)
                                else Color.White.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(10.dp),
                            )
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = modeLabel,
                            color = if (modeAuthorityAvailable) headerAccent else Color(0xFFAAB8C7),
                            fontSize = 13.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (modeAuthorityAvailable) {
                            SignalTruthChevronGlyph(
                                tint = headerAccent,
                                expanded = showModeControls,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (prefs.highContrast) Modifier.background(SurfaceObsidian)
                        else Modifier.background(
                            Brush.verticalGradient(
                                listOf(Color(0xF536414C), Color(0xEC343E49)),
                            ),
                        ),
                    )
                    .padding(start = 16.dp, end = 8.dp, top = 7.dp, bottom = 6.dp),
            ) {
                val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                val stackMode = maxWidth < 310.dp || fontScale >= 1.5f
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    // Band 1: Title + Close (always 48dp target)
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Signal Truth",
                            color = PureWhite,
                            modifier = Modifier.weight(1f).semantics { heading() },
                            fontSize = 20.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(48.dp).testTag("signal_truth_close"),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Cerrar Signal Truth", tint = PureWhite)
                        }
                    }
                    // Band 2: Track/Artist + single bordered [ DSP ▾ ] pill
                    if (stackMode) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = headerTrackTitle,
                                color = Color(0xFFEAF1F8),
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            headerArtist?.let {
                                Text(
                                    text = it,
                                    color = Color(0xFFAAB8C7),
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (showHeaderConversion) {
                                Text(
                                    text = formatSignalDisplayUnitsForDirection(headerSummary, LocalLayoutDirection.current == LayoutDirection.Rtl),
                                    color = headerAccent,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = androidx.compose.material3.LocalTextStyle.current.merge(
                                        androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("signal_truth_header_summary"),
                                )
                            }
                            if (destination == SignalDestination.LOCAL) {
                                ModeSelectorPill()
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = headerTrackTitle,
                                    color = Color(0xFFEAF1F8),
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                headerArtist?.let {
                                    Text(
                                        text = it,
                                        color = Color(0xFFAAB8C7),
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (showHeaderConversion) {
                                    Text(
                                        text = formatSignalDisplayUnitsForDirection(headerSummary, LocalLayoutDirection.current == LayoutDirection.Rtl),
                                        color = headerAccent,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.Medium,
                                        style = androidx.compose.material3.LocalTextStyle.current.merge(
                                            androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("signal_truth_header_summary"),
                                    )
                                }
                            }
                            if (destination == SignalDestination.LOCAL) {
                                ModeSelectorPill()
                            }
                        }
                    }
                }
            }
            // Crisp Aero hairline separating fixed header from clipped scroll viewport.
            Box(
                modifier = Modifier.fillMaxWidth().height(1.dp)
                    .background(if (prefs.highContrast) PureWhite.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.09f)),
            )
            val activityFresh = playbackActive && (
                (destination == SignalDestination.LOCAL &&
                    org.michimusic.core.models.SignalTruthEvidencePolicy.isActivityFresh(
                        safeObservation.lastPcmAdvanceElapsedMs, effectiveEvidenceNowMs,
                    )) ||
                    (destination == SignalDestination.MICHI_STREAM && currentSenderSample.active)
                )
            // The chain scrolls only when it exceeds the available height and NEVER bleeds under header.
            Box(modifier = Modifier.weight(1f, fill = false).fillMaxWidth().clipToBounds()) {
                SignalGraphList(graph, expandedStageId, onExpand = { stageId ->
                    expandedStageId = if (expandedStageId == stageId) null else stageId
                }, onOpenEqualizer = onOpenEqualizer, onOpenOutputRoutes = onOpenOutputRoutes,
                    showSettings = showSettings,
                    onToggleSettings = { showSettings = !showSettings },
                    showTechnicalDetails = showTechnicalDetails,
                    onToggleTechnicalDetails = { showTechnicalDetails = !showTechnicalDetails },
                    usbManager = usbManager, routeStatus = routeStatus,
                    destination = destination, playbackActive = playbackActive,
                    activityFresh = activityFresh,
                    modeControlsPanel = if (showModeControls && modeAuthorityAvailable) {
                        {
                            Column(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(bottom = 10.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .then(
                                        if (prefs.highContrast) {
                                            Modifier
                                                .background(SurfaceObsidian)
                                                .border(1.dp, PureWhite, RoundedCornerShape(14.dp))
                                        } else {
                                            Modifier.background(Color(0xF0343E49))
                                        },
                                    )
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                                    .testTag("signal_truth_mode_panel"),
                            ) {
                                SignalTruthAudioModeControls()
                            }
                        }
                    } else null,
                    modeControlsOpen = showModeControls && modeAuthorityAvailable,
                    initialScrollPosition = initialSnapshot?.scrollPosition ?: 0,
                    onUiSnapshotChanged = onUiSnapshotChanged,
                    modifier = Modifier.fillMaxWidth(),
                    fourAxis = fourAxis,
                    observation = safeObservation,
                    localDspRows = localDspRows,
                    localDspStagePanel = if (destination == SignalDestination.LOCAL) {
                        { SignalTruthDspStagePanel(queueEntryId, currentTrack?.id, currentTrack?.sourceId,
                            rows = localDspRows) }
                    } else null,
                    captureDiagnostic = if (destination == SignalDestination.LOCAL) {
                        {
                            val owner = PlayerDependencies.outputAuthority.value
                            val live = PlayerDependencies.playbackEvidenceOccurrence.value
                            val tracker = PlayerDependencies.signalTruthTracker
                            if (!owner.isLocal || owner.endpointId != "local_phone" || tracker == null) {
                                null
                            } else {
                                val snapshot = tracker.observation.value
                                val liveNowMs = android.os.SystemClock.elapsedRealtime()
                                // R45-AUD05: Compute export tokens from the SAME gated snapshot used by the exporter.
                                val gatedSnapshot = org.michimusic.core.models.SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(
                                    observation = snapshot,
                                    nowElapsedMs = liveNowMs,
                                    visibleQueueEntryId = queueEntryId,
                                    visibleTrackId = currentTrack?.id,
                                    visibleSourceId = currentTrack?.sourceId,
                                    liveOccurrence = live,
                                )
                                val (exportRemoteKind, exportHalToken) = deriveExportTokensForSnapshot(
                                    safeSnapshot = gatedSnapshot,
                                    destination = destination,
                                    currentTrack = currentTrack,
                                )
                                val report = org.michimusic.core.diagnostics.SignalTruthDiagnosticsExporter.createLocalReportIfStable(
                                    observation = snapshot,
                                    nowElapsedMs = liveNowMs,
                                    visibleQueueEntryId = queueEntryId,
                                    visibleTrackId = currentTrack?.id,
                                    visibleSourceId = currentTrack?.sourceId,
                                    occurrenceBefore = live,
                                    readCurrentOccurrence = { PlayerDependencies.playbackEvidenceOccurrence.value },
                                    remoteSourceDeliveryKind = exportRemoteKind,
                                    halOutputAssessmentToken = exportHalToken,
                                )
                                report?.takeIf { PlayerDependencies.outputAuthority.value == owner &&
                                    PlayerDependencies.signalTruthTracker === tracker }
                            }
                        }
                    } else null)
                // Top scroll-fade gradient is drawn inside SignalGraphList only when scrolled.
            }
        }
            }
        }
        }
    }
}

/** R45-AUD02/03/04: Shared remote triangulation helper separating encoded input from decoded PCM. */
internal fun evaluateRemoteSourceForObservation(
    safeObservation: AudioSignalObservation,
    destination: SignalDestination,
    currentTrack: Track?,
): org.michimusic.player.RemoteSourceTruthVerdict? {
    if (destination == SignalDestination.REMOTE_HOST ||
        currentTrack?.source != org.michimusic.core.models.TrackSource.STREAMING
    ) return null
    return org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
        org.michimusic.player.RemoteSourceTriangulationInput(
            protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
            catalogFormatTag = currentTrack.format.takeIf { it.isNotBlank() },
            catalogSampleRateHz = currentTrack.sampleRate.takeIf { it > 0 },
            catalogBitDepth = safeObservation.sourceFormat?.bitDepth?.takeIf { it > 0 },
            serverDeclaredDirectPlay = null,
            httpResponseContentType = safeObservation.observedHttpResponseContentType,
            media3ObservedMime = safeObservation.observedStreamInputMime,
            media3ObservedSampleRateHz = safeObservation.decodedFormat
                ?.takeIf { safeObservation.decodedObservedAtMs > 0L }
                ?.sampleRate?.takeIf { it > 0 },
            media3ObservedBitDepth = safeObservation.decodedFormat
                ?.takeIf { safeObservation.decodedObservedAtMs > 0L }
                ?.bitDepth?.takeIf { it > 0 },
            encodedInputSampleRateHz = safeObservation.observedStreamInputSampleRateHz.takeIf { it > 0 },
            encodedInputBitDepth = safeObservation.observedStreamInputBitDepth.takeIf { it > 0 },
        ),
    )
}

/** R45-AUD05: Derives exporter tokens from the SAME validated snapshot being serialized. */
internal fun deriveExportTokensForSnapshot(
    safeSnapshot: AudioSignalObservation,
    destination: SignalDestination,
    currentTrack: Track?,
): Pair<String?, String> {
    val remoteKind = evaluateRemoteSourceForObservation(safeSnapshot, destination, currentTrack)?.deliveryKind?.name
    val halToken = if (destination == SignalDestination.LOCAL) {
        val observedOutRate = safeSnapshot.outputConfig
            ?.takeIf { safeSnapshot.outputObservedAtMs > 0L }
            ?.sampleRate?.takeIf { it > 0 }
        val assessment = org.michimusic.player.SignalTruthDapAndAAudioPolicy.assess(
            sourceSampleRateHz = safeSnapshot.sourceFormat?.sampleRate ?: 0,
            probe = null,
            audioTrackObservedRateHz = observedOutRate,
        )
        when (assessment.halRateMatchesSource) {
            true -> "hal_rate_matches_source"
            false -> "hal_rate_mismatch"
            null -> "no_api34_probe"
        }
    } else "not_applicable"
    return remoteKind to halToken
}

/** Disclosure row matching R1.5 §17.6–17.7 and MICHI_SIGNAL_TRUTH_AERO_MAQUETA.html. */
@Composable
private fun SignalTruthDisclosureRow(
    title: String,
    expanded: Boolean,
    onClick: () -> Unit,
    testTag: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val prefs = LocalVisualPreferences.current
    val textColor = if (enabled) PureWhite else Color(0xFFAAB8C7)
    val chevronTint = when {
        prefs.highContrast -> PureWhite
        expanded -> MichiAuroraCyan
        else -> Color(0xFFAAB8C7)
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().height(1.dp)
                .background(if (prefs.highContrast) PureWhite.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.09f)),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .then(
                    if (enabled) Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = MichiAuroraCyan.copy(alpha = 0.20f)),
                        role = Role.Button,
                        onClick = onClick,
                    ) else Modifier,
                )
                .semantics(mergeDescendants = true) {
                    stateDescription = if (expanded) "Expandido" else "Contraído"
                }
                .testTag(testTag)
                .padding(horizontal = 2.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                color = textColor,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            SignalTruthChevronGlyph(
                tint = chevronTint,
                expanded = expanded,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private fun audioModeShortLabel(mode: org.michimusic.core.models.AudioProcessingMode): String = when (mode) {
    org.michimusic.core.models.AudioProcessingMode.AUTO -> "AUTO"
    org.michimusic.core.models.AudioProcessingMode.TRANSPARENT -> "TRANSPARENT"
    org.michimusic.core.models.AudioProcessingMode.DSP -> "DSP"
}

private data class SignalDiscColors(
    val glyph: Color,
    val border: Color,
    val background: Color,
    val innerGlow: Color,
)

private fun signalDiscColors(tone: SignalFlowTone, highContrast: Boolean): SignalDiscColors =
    if (highContrast) SignalDiscColors(PureWhite, PureWhite, SurfaceObsidian, SurfaceObsidian)
    else when (tone) {
        SignalFlowTone.LOSSY -> SignalDiscColors(Color(0xFFF5C98E), Color(0xFFE3B170), Color(0xFF39362F), Color(0xFF544C3D))
        SignalFlowTone.DSP -> SignalDiscColors(Color(0xFFAAF6FC), Color(0xFF79DCE9), Color(0xFF213A42), Color(0xFF315A65))
        SignalFlowTone.PRESERVATION -> SignalDiscColors(Color(0xFFE0CDFF), Color(0xFFB39BDE), Color(0xFF332D42), Color(0xFF4B4063))
        SignalFlowTone.ALERT -> SignalDiscColors(Color(0xFFF8B8C4), Color(0xFFEB8E9F), Color(0xFF3E262D), Color(0xFF5A343E))
        SignalFlowTone.NEUTRAL -> SignalDiscColors(Color(0xFFC4D2E1), Color(0xFF8C9CAE), Color(0xFF2E3945), Color(0xFF404E5D))
    }

private fun signalFlowToneColor(tone: SignalFlowTone, highContrast: Boolean): Color = when {
    highContrast -> PureWhite
    else -> when (tone) {
        SignalFlowTone.NEUTRAL -> Color(0xFF8799A9)
        SignalFlowTone.PRESERVATION -> Color(0xFFC6AAF8)
        SignalFlowTone.DSP -> Color(0xFF64D5E3)
        SignalFlowTone.LOSSY -> Color(0xFFEEB674)
        SignalFlowTone.ALERT -> Color(0xFFE88A9C)
    }
}

@Composable
private fun rememberSystemAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    var enabled by remember {
        mutableStateOf(systemAnimationsEnabledNow(context))
    }
    DisposableEffect(context) {
        val observer = object : android.database.ContentObserver(
            android.os.Handler(android.os.Looper.getMainLooper()),
        ) {
            override fun onChange(selfChange: Boolean) {
                enabled = systemAnimationsEnabledNow(context)
            }
        }
        val registered = runCatching {
            context.contentResolver.registerContentObserver(
                android.provider.Settings.Global.getUriFor(
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                ),
                false,
                observer,
            )
            true
        }.getOrDefault(false)
        onDispose {
            if (registered) runCatching {
                context.contentResolver.unregisterContentObserver(observer)
            }
        }
    }
    return enabled
}

private fun systemAnimationsEnabledNow(context: android.content.Context): Boolean {
    val scaleEnabled = runCatching {
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) != 0f
    }.getOrDefault(true)
    val animatorsEnabled = runCatching {
        android.animation.ValueAnimator.areAnimatorsEnabled()
    }.getOrDefault(true)
    return scaleEnabled && animatorsEnabled
}

/** A stable, scrollable signal chain. The rail is drawn only between successive
 * stages of the same real edge, never between unrelated output branches. */
@Composable
private fun SignalGraphList(
    graph: SignalGraphUi,
    expandedStageId: String?,
    onExpand: (String) -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenOutputRoutes: () -> Unit,
    showSettings: Boolean,
    onToggleSettings: () -> Unit,
    showTechnicalDetails: Boolean,
    onToggleTechnicalDetails: () -> Unit,
    usbManager: UsbDacManager?,
    routeStatus: AudioRouteStatus,
    destination: SignalDestination,
    playbackActive: Boolean,
    activityFresh: Boolean = playbackActive,
    modeControlsPanel: (@Composable () -> Unit)? = null,
    modeControlsOpen: Boolean = false,
    initialScrollPosition: Int = 0,
    onUiSnapshotChanged: ((SignalTruthUiSnapshot) -> Unit)? = null,
    modifier: Modifier = Modifier,
    fourAxis: org.michimusic.mobile.playback.SignalTruthFourAxisSummary,
    observation: AudioSignalObservation = AudioSignalObservation(),
    localDspRows: List<org.michimusic.mobile.playback.SignalTruthDspStageProjection.Row> = emptyList(),
    captureDiagnostic: (() -> String?)?,
    localDspStagePanel: (@Composable () -> Unit)?,
) {
    val sections = remember(graph.nodes) { SignalTruthChainPresentation.sections(graph.nodes) }
    val prefs = LocalVisualPreferences.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val activeEdges = remember(graph, playbackActive, activityFresh) {
        SignalTruthFlowModel.eligibleEdges(graph, playbackActive && activityFresh)
    }
    val systemAnimationsEnabled = rememberSystemAnimationsEnabled()
    val motionAllowed = !prefs.reducedMotion && !prefs.highContrast && systemAnimationsEnabled &&
        resumed && activeEdges.isNotEmpty()
    var phaseDp by remember(graph.ownerKey) { mutableFloatStateOf(0f) }
    LaunchedEffect(motionAllowed, graph.ownerKey) {
        if (!motionAllowed) {
            phaseDp = 0f
            return@LaunchedEffect
        }
        var lastFrame = withFrameNanos { it }
        var accumulated = 0f
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - lastFrame).coerceAtLeast(0L) / 1_000_000_000f).coerceAtMost(0.1f)
                accumulated = (accumulated + dt * 60f) % NEON_FLOW_PATTERN_DP
                phaseDp = accumulated
                lastFrame = now
            }
        }
    }
    val ids = remember(graph.nodes) { graph.nodes.map { it.stableId } }
    val anchors = remember(graph.ownerKey, ids) { mutableStateMapOf<String, Offset>() }
    LaunchedEffect(graph.ownerKey, ids) {
        val current = ids.toSet()
        anchors.keys.filter { it !in current }.forEach { anchors.remove(it) }
    }
    var rootOrigin by remember(graph.ownerKey) { mutableStateOf(Offset.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val anchorSnapshot = anchors.toMap()
    val railEdges = remember(graph.edges, anchorSnapshot, density) {
        val sampleSpacing = 5f * density
        val edgeLengths = mutableMapOf<Pair<String, String>, Float>()
        val raw = graph.edges.mapNotNull { edge ->
            val from = anchorSnapshot[edge.fromId] ?: return@mapNotNull null
            val to = anchorSnapshot[edge.toId] ?: return@mapNotNull null
            if (from == to) return@mapNotNull null
            val path = signalRailPath(from, to)
            val measure = PathMeasure()
            measure.setPath(path, false)
            val length = measure.length
            if (length <= 0f) return@mapNotNull null
            val count = ((length / sampleSpacing).toInt() + 1).coerceIn(2, 180)
            val points = List(count) { index ->
                measure.getPosition(length * index / (count - 1))
            }
            val key = edge.fromId to edge.toId
            edgeLengths[key] = length
            Triple(edge, path, points) to length
        }
        val roots = graph.nodes.map { it.stableId }.filter { id ->
            graph.edges.none { it.toId == id }
        }
        val startDistances = SignalTruthFlowModel.cumulativeStartDistances(
            graph.edges, edgeLengths, roots,
        )
        raw.map { (payload, length) ->
            val (edge, path, points) = payload
            val key = edge.fromId to edge.toId
            SignalRailGeometry(
                fromId = edge.fromId,
                toId = edge.toId,
                path = path,
                points = points,
                length = length,
                startDistancePx = startDistances[key] ?: 0f,
            )
        }
    }
    val activeEdgeKeys = remember(activeEdges) { activeEdges }
    val nodesById = remember(graph.nodes) { graph.nodes.associateBy { it.stableId } }
    val destinationStageId = remember(destination, graph.nodes) {
        if (destination == SignalDestination.LOCAL) {
            graph.nodes.firstOrNull { it.stableId == "main:route" }?.stableId
                ?: graph.nodes.firstOrNull { it.stableId == "main:usbfs-host" }?.stableId
        } else null
    }
    val scrollState = rememberScrollState(initial = initialScrollPosition)
    val replayGainDrawerBringIntoView = remember { BringIntoViewRequester() }
    val replayGainStageBringIntoView = remember { BringIntoViewRequester() }
    var previousExpandedStageId by remember(destination) { mutableStateOf(expandedStageId) }
    LaunchedEffect(expandedStageId, destination) {
        if (destination == SignalDestination.LOCAL) {
            if (expandedStageId == "main:replaygain" && previousExpandedStageId != "main:replaygain") {
                androidx.compose.runtime.withFrameNanos { }
                replayGainDrawerBringIntoView.bringIntoView()
            } else if (previousExpandedStageId == "main:replaygain" && expandedStageId != "main:replaygain") {
                androidx.compose.runtime.withFrameNanos { }
                replayGainStageBringIntoView.bringIntoView()
            }
        }
        previousExpandedStageId = expandedStageId
    }
    LaunchedEffect(modeControlsOpen) {
        if (modeControlsOpen && scrollState.value > 0) {
            if (prefs.reducedMotion) scrollState.scrollTo(0) else scrollState.animateScrollTo(0)
        }
    }
    val latestSnapshotCallback by rememberUpdatedState(onUiSnapshotChanged)
    LaunchedEffect(expandedStageId, showSettings, showTechnicalDetails, scrollState) {
        if (latestSnapshotCallback == null) return@LaunchedEffect
        snapshotFlow { scrollState.value }.distinctUntilChanged().collect { scroll ->
            latestSnapshotCallback?.invoke(
                SignalTruthUiSnapshot(
                    expandedStageId = expandedStageId,
                    showSettings = showSettings,
                    showTechnicalDetails = showTechnicalDetails,
                    scrollPosition = scroll,
                ),
            )
        }
    }
    Box(modifier = modifier.fillMaxWidth()) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 14.dp)
            .testTag("signal_truth_chain"),
    ) {
        val narrow = maxWidth < 300.dp
        val laneWidth = if (narrow) 36.dp else 44.dp
        val laneGap = if (narrow) 10.dp else 12.dp
        val discSize = if (narrow) 32.dp else 36.dp
        val glyphSize = if (narrow) 18.dp else 20.dp
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
        modeControlsPanel?.invoke()
        Box(
            modifier = Modifier.fillMaxWidth()
                .onGloballyPositioned { coordinates -> rootOrigin = coordinates.positionInRoot() },
        ) {
            Canvas(
                modifier = Modifier.matchParentSize().testTag("signal_truth_rail"),
            ) {
                val baseNeutral = if (prefs.highContrast) PureWhite.copy(alpha = 0.62f)
                else Color(0xFF8799A9).copy(alpha = 0.69f)
                if (railEdges.isNotEmpty()) {
                    railEdges.forEach { geometry ->
                        val active = geometry.key in activeEdgeKeys
                        val fromNode = nodesById[geometry.fromId]
                        val toNode = nodesById[geometry.toId]
                        val tone = if (fromNode != null && toNode != null) {
                            SignalTruthFlowModel.edgeTone(fromNode, toNode)
                        } else toNode?.let(SignalTruthFlowModel::tone) ?: SignalFlowTone.NEUTRAL
                        val toneColor = signalFlowToneColor(tone, prefs.highContrast)
                        drawPath(
                            geometry.path,
                            color = when {
                                prefs.highContrast && active -> PureWhite.copy(alpha = 0.88f)
                                active -> toneColor.copy(alpha = 0.92f)
                                tone != SignalFlowTone.NEUTRAL && !prefs.highContrast -> toneColor.copy(alpha = 0.56f)
                                else -> baseNeutral
                            },
                            style = Stroke(
                                width = if (active) 2.4.dp.toPx() else 2.15.dp.toPx(),
                                cap = StrokeCap.Round,
                            ),
                        )
                        if (active && !motionAllowed && !prefs.highContrast) {
                            // Subtle static luminous sheen for accredited edges when motion is paused/reduced.
                            drawPath(
                                geometry.path,
                                color = toneColor.copy(alpha = 0.16f),
                                style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
                            )
                            drawPath(
                                geometry.path,
                                color = Color(0xFFEAFFFC).copy(alpha = 0.28f),
                                style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    }
                    if (motionAllowed) {
                        val phasePx = phaseDp * density
                        val patternPx = NEON_FLOW_PATTERN_DP.dp.toPx()
                        val outerHazeWidth = 10.5.dp.toPx()
                        val haloWidth = 6.2.dp.toPx()
                        val coreWidth = 2.75.dp.toPx()
                        val highlight = Color(0xFFF0FFFD)
                        railEdges.forEach { geometry ->
                            if (geometry.key !in activeEdgeKeys) return@forEach
                            val fromNode = nodesById[geometry.fromId]
                            val toNode = nodesById[geometry.toId]
                            val tone = if (fromNode != null && toNode != null) {
                                SignalTruthFlowModel.edgeTone(fromNode, toNode)
                            } else toNode?.let(SignalTruthFlowModel::tone) ?: SignalFlowTone.NEUTRAL
                            val toneColor = signalFlowToneColor(tone, prefs.highContrast)
                            val points = geometry.points
                            var previous: Offset? = null
                            var previousIntensity = 0f
                            points.forEachIndexed { index, point ->
                                val localDistance = if (points.size > 1) {
                                    geometry.length * index / (points.size - 1)
                                } else 0f
                                val intensity = SignalTruthFlowModel.pulseIntensity(
                                    geometry.startDistancePx, localDistance, phasePx, patternPx,
                                )
                                val prev = previous
                                if (prev != null && (intensity > 0.015f || previousIntensity > 0.015f)) {
                                    val alpha = maxOf(intensity, previousIntensity)
                                    // 3-layer Aero Neon Flow: soft diffuse dispersion + focused mid halo + crisp Hi-Fi core.
                                    drawLine(
                                        color = lerp(toneColor, highlight, alpha * 0.24f)
                                            .copy(alpha = alpha * 0.19f),
                                        start = prev,
                                        end = point,
                                        strokeWidth = outerHazeWidth,
                                        cap = StrokeCap.Round,
                                    )
                                    drawLine(
                                        color = lerp(toneColor, highlight, alpha * 0.56f)
                                            .copy(alpha = alpha * 0.42f),
                                        start = prev,
                                        end = point,
                                        strokeWidth = haloWidth,
                                        cap = StrokeCap.Round,
                                    )
                                    drawLine(
                                        color = lerp(toneColor, highlight, alpha * 0.90f)
                                            .copy(alpha = (alpha * 0.96f).coerceIn(0f, 1f)),
                                        start = prev,
                                        end = point,
                                        strokeWidth = coreWidth,
                                        cap = StrokeCap.Round,
                                    )
                                }
                                previous = point
                                previousIntensity = intensity
                            }
                        }
                    }
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                sections.forEach { section ->
                    if (section.branchId != "main") {
                        Column(modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)) {
                            Text(SignalTruthChainPresentation.branchTitle(section.branchId),
                                style = MaterialTheme.typography.titleSmall, color = TertiaryCyan)
                            Text("Bifurcación desde el procesamiento PCM; no es una continuación física de la rama anterior.",
                                style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
                        }
                    }
                    section.stages.forEach { stage ->
                        key(stage.stableId) {
                            SignalGraphStage(
                                stage = stage,
                                expanded = expandedStageId == stage.stableId,
                                onExpand = { onExpand(stage.stableId) },
                                onOpenEqualizer = onOpenEqualizer,
                                onOpenOutputRoutes = onOpenOutputRoutes,
                                showTechnicalDetails = showTechnicalDetails,
                                usbManager = usbManager,
                                routeStatus = routeStatus,
                                laneWidth = laneWidth,
                                laneGap = laneGap,
                                discSize = discSize,
                                glyphSize = glyphSize,
                                destinationAction = destinationStageId != null &&
                                    stage.stableId == destinationStageId,
                                nodeModifier = (if (stage.stableId == "main:replaygain") {
                                    Modifier.bringIntoViewRequester(replayGainStageBringIntoView)
                                } else Modifier).onGloballyPositioned { coordinates ->
                                    val center = coordinates.positionInRoot() +
                                        Offset(coordinates.size.width / 2f, coordinates.size.height / 2f) -
                                        rootOrigin
                                    val previous = anchors[stage.stableId]
                                    if (previous == null ||
                                        kotlin.math.abs(previous.x - center.x) > 0.5f ||
                                        kotlin.math.abs(previous.y - center.y) > 0.5f) {
                                        anchors[stage.stableId] = center
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        // PHYS-AUD05: Render the ReplayGain editor outside signal_truth_rail so opening it
        // never stretches the vertical neon connector across the signal chain.
        if (expandedStageId == "main:replaygain" && destination == SignalDestination.LOCAL) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 4.dp)
                    .bringIntoViewRequester(replayGainDrawerBringIntoView)
                    .clip(RoundedCornerShape(14.dp))
                    .then(
                        if (prefs.highContrast) {
                            Modifier
                                .background(SurfaceObsidian)
                                .border(1.dp, PureWhite, RoundedCornerShape(14.dp))
                        } else {
                            Modifier
                                .background(Color(0xF02B343E))
                                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                        },
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("signal_truth_replaygain_drawer"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Editor de ReplayGain",
                            color = if (prefs.highContrast) PureWhite else MichiAuroraCyan,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Vinculado a la etapa ReplayGain",
                            color = if (prefs.highContrast) PureWhite else Color(0xFFD8E2ED),
                            fontSize = 11.sp,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .widthIn(min = 48.dp)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .semantics(mergeDescendants = true) {
                                contentDescription = "Cerrar editor de ReplayGain"
                            }
                            .clickable(role = Role.Button, onClick = { onExpand("main:replaygain") })
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Cerrar",
                            color = if (prefs.highContrast) PureWhite else Color(0xFFD8E2ED),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                SignalTruthReplayGainControls()
            }
        }
        if (destination == SignalDestination.LOCAL && destinationStageId == null) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .widthIn(min = 48.dp)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = MichiAuroraCyan.copy(alpha = 0.18f)),
                        role = Role.Button,
                        onClick = onOpenOutputRoutes,
                    )
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Cambiar salida de audio"
                    }
                    .testTag("signal_truth_change_output")
                    .padding(horizontal = 4.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("Salida de audio",
                    color = if (prefs.highContrast) PureWhite else MichiAuroraCyan,
                    fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                Text("Seleccionar ruta de salida",
                    color = if (prefs.highContrast) PureWhite.copy(alpha = 0.92f) else Color(0xFFD8E2ED),
                    fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
        if (graph.controls.isNotEmpty() || destination == SignalDestination.LOCAL) {
            Column(modifier = Modifier.padding(top = 6.dp)) {
                SignalTruthDisclosureRow(
                    title = "Ajustes de audio",
                    expanded = showSettings,
                    onClick = onToggleSettings,
                    testTag = "signal_truth_settings_toggle",
                    enabled = true,
                )
                if (showSettings) {
                    SignalGroupedSettingsBody(
                        controls = graph.controls,
                        expandedStageId = expandedStageId,
                        onExpand = onExpand,
                        onOpenEqualizer = onOpenEqualizer,
                        onOpenOutputRoutes = onOpenOutputRoutes,
                        usbManager = usbManager,
                        routeStatus = routeStatus,
                        destination = destination,
                        localDspRows = localDspRows,
                    )
                }
            }
        }
        SignalTruthDisclosureRow(
            title = "Detalles técnicos",
            expanded = showTechnicalDetails,
            onClick = onToggleTechnicalDetails,
            testTag = "signal_truth_technical_toggle",
        )
        if (showTechnicalDetails) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SignalTruthFourAxisPanel(fourAxis)
                if (showTechnicalDetails && destination == SignalDestination.LOCAL) {
                    SignalTruthLevelsAndIntegrityCards(observation)
                    Wave2SignalTruthBackendSection(isLocal = true)
                    localDspStagePanel?.invoke()
                    captureDiagnostic?.let { SignalTruthDiagnosticsExportControls(it) }
                } else {
                    Text(
                        "Observado: dato acreditado en su propio ámbito. Declarado: información del archivo. " +
                            "Sin verificar: no hay evidencia suficiente del receptor ni del DAC remoto.",
                        color = Color(0xFFAFBDCC), fontSize = 12.sp, lineHeight = 17.sp,
                    )
                }
            }
        }
        }
    }
    if (!prefs.highContrast && scrollState.value > 0) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(14.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF2E3945),
                            Color(0xFF2E3945).copy(alpha = 0f),
                        ),
                    ),
                ),
        )
    }
    }
}

@Composable
private fun SignalStageEditor(
    action: SignalStageAction,
    onOpenEqualizer: () -> Unit,
    onOpenOutputRoutes: () -> Unit,
    usbManager: UsbDacManager?,
    routeStatus: AudioRouteStatus,
    destination: SignalDestination = SignalDestination.LOCAL,
    localDspRows: List<org.michimusic.mobile.playback.SignalTruthDspStageProjection.Row> = emptyList(),
) {
    when (action) {
        SignalStageAction.OPEN_EQ -> OutlinedButton(onClick = onOpenEqualizer,
            modifier = Modifier.heightIn(min = 48.dp)) { Text("Abrir ecualizador") }
        SignalStageAction.USB_MIXER -> if (usbManager != null) {
            UsbDacMixerControls(manager = usbManager, routeStatus = routeStatus)
        }
        SignalStageAction.REPLAY_GAIN -> SignalTruthReplayGainControls()
        SignalStageAction.HEADPHONE_PROFILE -> SignalTruthHeadphoneControls(
            onOpenOutputRoutes = onOpenOutputRoutes)
        SignalStageAction.CROSSFEED, SignalStageAction.SRC, SignalStageAction.TPDF ->
            SignalTruthHeadphoneControls(onOpenOutputRoutes = onOpenOutputRoutes)
        SignalStageAction.NONE -> Unit
    }
}

private fun signalEvidenceWord(evidenceType: SignalEvidenceType): String = when (evidenceType) {
    SignalEvidenceType.OBSERVED -> "Observado"
    SignalEvidenceType.DECLARED -> "Declarado"
    SignalEvidenceType.CONFIGURED -> "Configurado"
    SignalEvidenceType.UNKNOWN -> "Sin verificar"
}

/**
 * R1.5 semantic stage row: 36dp circular disc with uniform outline vector glyph
 * centered strictly on the 3-level reading block (title -> value -> context).
 * Expanded inline editor sits below indented to the text column, keeping anchors exact.
 */
@Composable
private fun SignalGraphStage(
    stage: SignalStageUi,
    expanded: Boolean,
    onExpand: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenOutputRoutes: () -> Unit,
    showTechnicalDetails: Boolean,
    usbManager: UsbDacManager?,
    routeStatus: AudioRouteStatus,
    laneWidth: androidx.compose.ui.unit.Dp = 44.dp,
    laneGap: androidx.compose.ui.unit.Dp = 12.dp,
    discSize: androidx.compose.ui.unit.Dp = 36.dp,
    glyphSize: androidx.compose.ui.unit.Dp = 20.dp,
    destinationAction: Boolean = false,
    nodeModifier: Modifier = Modifier,
) {
    val prefs = LocalVisualPreferences.current
    val tone = SignalTruthFlowModel.tone(stage)
    val disc = signalDiscColors(tone, prefs.highContrast)
    val stateWord = signalEvidenceWord(stage.evidenceType)
    val actionLabel = if (destinationAction) "Cambiar salida de audio"
        else SignalTruthChainPresentation.actionLabel(stage.action)
    val actionable = stage.action != SignalStageAction.NONE || destinationAction
    val info = remember(stage) { SignalTruthChainPresentation.display(stage) }
    val titleColor = if (actionable && !prefs.highContrast) MichiAuroraCyan else PureWhite
    val valueColor = if (prefs.highContrast) PureWhite else Color(0xFFE7F0F9)
    val contextColor = if (prefs.highContrast) PureWhite.copy(alpha = 0.88f) else Color(0xFFAAB8C7)
    val hasActiveNodeGlow = !prefs.highContrast &&
        tone != SignalFlowTone.NEUTRAL &&
        stage.evidenceType != SignalEvidenceType.UNKNOWN &&
        (stage.evidenceType == SignalEvidenceType.OBSERVED || stage.effectiveTransformation)
    fun onClick() {
        when {
            destinationAction -> onOpenOutputRoutes()
            stage.action == SignalStageAction.OPEN_EQ -> onOpenEqualizer()
            else -> onExpand()
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth()
            .then(if (prefs.reducedMotion) Modifier else Modifier.animateContentSize())
            .testTag("signal_stage_${stage.stableId}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(laneGap),
        ) {
            Box(
                modifier = Modifier.width(laneWidth),
                contentAlignment = Alignment.Center,
            ) {
                if (hasActiveNodeGlow) {
                    Box(
                        modifier = Modifier
                            .size(discSize + 8.dp)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(disc.border.copy(alpha = 0.24f), Color.Transparent),
                                ),
                                CircleShape,
                            ),
                    )
                }
                Box(
                    modifier = nodeModifier
                        .size(discSize)
                        .background(
                            if (prefs.highContrast) {
                                Brush.radialGradient(listOf(disc.background, disc.background))
                            } else {
                                Brush.radialGradient(listOf(disc.innerGlow, disc.background))
                            },
                            CircleShape,
                        )
                        .border(1.25.dp, disc.border, CircleShape)
                        .testTag("signal_stage_node_${stage.stableId}")
                        .padding(1.25.dp)
                        .border(
                            width = 0.75.dp,
                            color = if (prefs.highContrast) Color.Transparent else Color.White.copy(alpha = 0.08f),
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    SignalTruthGlyph(
                        kind = stage.iconKind,
                        tint = disc.glyph,
                        discBackground = disc.background,
                        modifier = Modifier.size(glyphSize),
                    )
                }
            }
            val semanticsText = listOfNotNull(
                info.title, info.value, info.context, stateWord, actionLabel,
            ).joinToString(". ")
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .then(
                        if (actionable) Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(color = MichiAuroraCyan.copy(alpha = 0.18f)),
                            role = Role.Button,
                            onClick = ::onClick,
                        ) else Modifier,
                    )
                    .semantics(mergeDescendants = true) {
                        contentDescription = semanticsText
                        if (actionable && !destinationAction && stage.action != SignalStageAction.OPEN_EQ) {
                            stateDescription = if (expanded) "Expandido" else "Contraído"
                        }
                    }
                    .testTag(
                        if (destinationAction) "signal_truth_change_output"
                        else "signal_action_${stage.stableId}",
                    )
                    .padding(horizontal = 2.dp, vertical = 1.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
            ) {
                Text(
                    text = info.title,
                    color = titleColor,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.18).sp,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = formatSignalDisplayUnitsForDirection(info.value, LocalLayoutDirection.current == LayoutDirection.Rtl),
                    color = valueColor,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Medium,
                    style = androidx.compose.material3.LocalTextStyle.current.merge(
                        androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    ),
                )
                info.context?.takeIf { it.isNotBlank() }?.let { ctx ->
                    Text(
                        text = formatSignalDisplayUnitsForDirection(ctx, LocalLayoutDirection.current == LayoutDirection.Rtl),
                        color = contextColor,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Normal,
                    )
                }
            }
        }
        if (expanded && !destinationAction) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = laneWidth + laneGap, top = 4.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.09f)))
                if (showTechnicalDetails) {
                    stage.note?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = contextColor, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                    Text(
                        when (stage.evidenceType) {
                            SignalEvidenceType.OBSERVED ->
                                "Etapa con observación registrada en su propio ámbito."
                            SignalEvidenceType.CONFIGURED ->
                                "Configuración solicitada; no acredita efecto PCM por sí sola."
                            SignalEvidenceType.DECLARED ->
                                "Dato declarado por los metadatos del archivo."
                            SignalEvidenceType.UNKNOWN ->
                                "Esta etapa no tiene evidencia verificable en la sesión actual."
                        },
                        color = contextColor, fontSize = 12.sp, lineHeight = 16.sp,
                    )
                }
                if (stage.action != SignalStageAction.NONE &&
                    stage.action != SignalStageAction.OPEN_EQ &&
                    stage.stableId != "main:replaygain"
                ) {
                    SignalStageEditor(stage.action, onOpenEqualizer, onOpenOutputRoutes, usbManager, routeStatus)
                }
            }
        }
    }
}

/**
 * Grouped Ajustes de audio matching R1.5 §17.6 + HTML/PNG middle panel:
 * Nivel / Auriculares y procesamiento / Efectos Android / Salida (non-empty only).
 * Disjoint hitboxes for inline Aero switches vs expandable textual links.
 */
@Composable
private fun SignalGroupedSettingsBody(
    controls: List<SignalStageUi>,
    expandedStageId: String?,
    onExpand: (String) -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenOutputRoutes: () -> Unit,
    usbManager: UsbDacManager?,
    routeStatus: AudioRouteStatus,
    destination: SignalDestination = SignalDestination.LOCAL,
    localDspRows: List<org.michimusic.mobile.playback.SignalTruthDspStageProjection.Row> = emptyList(),
) {
    val prefs = LocalVisualPreferences.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val outputAuthority by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val localAuth = outputAuthority.isLocal && outputAuthority.endpointId == "local_phone"
    val store = PlayerDependencies.headphoneProfileStore
    val profileState by (store?.state?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(org.michimusic.player.HeadphoneProfileState())
    })
    val rgGateway = remember(context) { SettingsReplayGainGateway.shared(context) }
    val rgSaved by produceState<SettingsReplayGainSnapshot?>(initialValue = null, rgGateway) {
        rgGateway.observe().collect { value = it }
    }
    val rgProcessor = PlayerDependencies.replayGainProcessor
    val rgChecked = (rgSaved?.mode ?: ReplayGainMode.OFF) != ReplayGainMode.OFF
    val rgSwitchEnabled = localAuth && rgProcessor != null
    val cfSwitchEnabled = localAuth && store != null && !profileState.legacyBandsTruncated
    val tpdfSwitchEnabled = localAuth && store != null && !profileState.legacyBandsTruncated
    val quantObservedGlobal = localDspRows.firstOrNull {
        it.id == "quantization" && it.state == org.michimusic.mobile.playback.SignalTruthDspStageProjection.State.OBSERVED
    }
    val tpdfUnavailableOnPcm32Global = quantObservedGlobal != null &&
        quantObservedGlobal.pcmBits == 32 && !quantObservedGlobal.tpdfApplied

    if (controls.isEmpty()) {
        Text(
            "No hay ajustes de audio disponibles para esta ruta.",
            fontSize = 12.sp,
            color = Color(0xFFAAB8C7),
            modifier = Modifier.padding(vertical = 8.dp),
        )
        return
    }
    val byId = controls.associateBy { it.stableId }
    val levelItems = listOfNotNull(byId["settings:replaygain"])
    val headphoneItems = listOfNotNull(
        byId["settings:headphones"],
        byId["settings:crossfeed"],
        byId["settings:src"],
        byId["settings:tpdf"],
    )
    val androidItems = listOfNotNull(
        byId["settings:eq"],
        byId["settings:bass"],
        byId["settings:virtualizer"],
    )
    val outputItems = listOfNotNull(byId["settings:usb-mixer"])
    val knownIds = (levelItems + headphoneItems + androidItems + outputItems).map { it.stableId }.toSet()
    val otherItems = controls.filter { it.stableId !in knownIds }

    val dspById = remember(localDspRows) { localDspRows.associateBy { it.id } }
    val rgDspRow = dspById["replaygain"]
    val cfDspRow = dspById["crossfeed"]
    val srcDspRow = dspById["src"]
    val quantDspRow = dspById["quantization"]
    val peqDspRow = dspById["peq"]

    val families = listOf(
        "Nivel" to levelItems,
        "Auriculares y procesamiento" to headphoneItems,
        "Efectos Android" to androidItems,
        "Salida" to outputItems,
        "Otros" to otherItems,
    ).filter { it.second.isNotEmpty() }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        families.forEach { (familyTitle, items) ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (prefs.highContrast) SurfaceObsidian else Color(0x281B2732),
                border = BorderStroke(
                    1.dp,
                    if (prefs.highContrast) PureWhite.copy(alpha = 0.6f) else Color(0x228499A9),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = familyTitle,
                        color = if (prefs.highContrast) PureWhite else Color(0xFFC9D7E3),
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.1.sp,
                        modifier = Modifier.padding(top = 2.dp, bottom = 4.dp).semantics { heading() },
                    )
                    items.forEachIndexed { idx, stage ->
                        if (idx > 0) {
                            Box(
                                Modifier.fillMaxWidth().height(1.dp)
                                    .background(if (prefs.highContrast) PureWhite.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f)),
                            )
                        }
                        val switchSpec: Triple<Boolean, Boolean, (Boolean) -> Unit>? = when (stage.stableId) {
                            "settings:replaygain" -> Triple(rgChecked, rgSwitchEnabled) { checked ->
                                val live = PlayerDependencies.outputAuthority.value
                                if (live == outputAuthority && live.isLocal && live.endpointId == "local_phone") {
                                    val restoreMode = rgSaved?.lastEnabledMode?.takeIf { it != ReplayGainMode.OFF }
                                        ?: ReplayGainMode.TRACK
                                    val nextMode = if (checked) restoreMode else ReplayGainMode.OFF
                                    scope.launch { runCatching { rgGateway.saveWithReadback(SettingsReplayGainEdit.Mode(nextMode)) } }
                                }
                            }
                            "settings:crossfeed" -> Triple(profileState.crossfeedEnabled, cfSwitchEnabled) { checked ->
                                val live = PlayerDependencies.outputAuthority.value
                                if (live == outputAuthority && live.isLocal && live.endpointId == "local_phone" &&
                                    PlayerDependencies.headphoneProfileStore === store) {
                                    store?.setCrossfeedEnabled(checked)
                                }
                            }
                            "settings:tpdf" -> Triple(profileState.tpdfEnabled, tpdfSwitchEnabled && !tpdfUnavailableOnPcm32Global) { checked ->
                                val live = PlayerDependencies.outputAuthority.value
                                if (live == outputAuthority && live.isLocal && live.endpointId == "local_phone" &&
                                    PlayerDependencies.headphoneProfileStore === store) {
                                    store?.setTpdfEnabled(checked)
                                }
                            }
                            else -> null
                        }
                        val rgObserved = rgDspRow?.takeIf {
                            it.state == org.michimusic.mobile.playback.SignalTruthDspStageProjection.State.OBSERVED
                        }
                        val cfObserved = cfDspRow?.takeIf {
                            it.state == org.michimusic.mobile.playback.SignalTruthDspStageProjection.State.OBSERVED
                        }
                        val srcObserved = srcDspRow?.takeIf {
                            it.state == org.michimusic.mobile.playback.SignalTruthDspStageProjection.State.OBSERVED
                        }
                        val quantObserved = quantDspRow?.takeIf {
                            it.state == org.michimusic.mobile.playback.SignalTruthDspStageProjection.State.OBSERVED
                        }
                        val peqObserved = peqDspRow?.takeIf {
                            it.state == org.michimusic.mobile.playback.SignalTruthDspStageProjection.State.OBSERVED
                        }
                        val tpdfApplied = quantObserved != null && profileState.tpdfEnabled && quantObserved.tpdfApplied
                        // ST-UI-LOW-01: Explain PCM32 omission even when the toggle is currently OFF.
                        val tpdfUnavailableOnPcm32 = quantObserved != null &&
                            quantObserved.pcmBits == 32 && !quantObserved.tpdfApplied

                        val isSettingAvailable = when (stage.stableId) {
                            "settings:replaygain" -> rgSwitchEnabled || destination != SignalDestination.LOCAL
                            "settings:crossfeed" -> cfSwitchEnabled || destination != SignalDestination.LOCAL
                            "settings:tpdf" -> (tpdfSwitchEnabled && !tpdfUnavailableOnPcm32) || destination != SignalDestination.LOCAL
                            else -> true
                        }
                        val statusOverride: String? = when (stage.stableId) {
                            "settings:replaygain" -> {
                                val modeLabel = if (rgSaved?.mode == ReplayGainMode.ALBUM) "Álbum" else "Pista"
                                when {
                                    !isSettingAvailable -> "No disponible sin autoridad local"
                                    rgChecked && rgObserved != null && rgObserved.transforms -> "Aplicado · ${rgObserved.detail}"
                                    rgChecked && rgObserved != null -> "Solicitado ($modeLabel) · bypass observado"
                                    rgChecked -> "Solicitado ($modeLabel) · pendiente"
                                    rgObserved != null -> "Desactivado · bypass observado"
                                    else -> "Desactivado"
                                }
                            }
                            "settings:headphones" -> when {
                                peqObserved != null && peqObserved.transforms -> "Aplicado · ${peqObserved.detail}"
                                else -> null
                            }
                            "settings:crossfeed" -> when {
                                !isSettingAvailable -> "No disponible"
                                profileState.crossfeedEnabled && cfObserved != null && cfObserved.transforms -> "Aplicado · ${cfObserved.detail}"
                                profileState.crossfeedEnabled -> "Solicitado · pendiente"
                                else -> "Desactivado"
                            }
                            "settings:tpdf" -> when {
                                tpdfApplied -> "Aplicado · ${quantObserved?.detail.orEmpty()}"
                                tpdfUnavailableOnPcm32 -> "Omitido en PCM32 · ${quantObserved?.detail.orEmpty()}"
                                !isSettingAvailable -> "No disponible"
                                profileState.tpdfEnabled -> "Solicitado · pendiente"
                                else -> "Desactivado"
                            }
                            "settings:src" -> when {
                                profileState.srcTargetHz > 0 && srcObserved != null && srcObserved.transforms -> "Aplicado · ${srcObserved.detail}"
                                profileState.srcTargetHz == 0 -> "Sin conversión configurada"
                                else -> "Objetivo: ${formatSignalRateKhz(profileState.srcTargetHz)} · pendiente"
                            }
                            else -> null
                        }
                        val isEffectiveObserved = when (stage.stableId) {
                            "settings:replaygain" -> rgObserved?.transforms == true
                            "settings:headphones" -> peqObserved?.transforms == true
                            "settings:crossfeed" -> cfObserved?.transforms == true
                            "settings:tpdf" -> tpdfApplied
                            "settings:src" -> srcObserved?.transforms == true
                            else -> false
                        }
                        val isCurrentGeneration = when (stage.stableId) {
                            "settings:replaygain", "settings:crossfeed", "settings:tpdf", "settings:src" ->
                                destination == SignalDestination.LOCAL
                            else -> destination != SignalDestination.LOCAL ||
                                localDspRows.isNotEmpty() ||
                                stage.evidenceType == SignalEvidenceType.CONFIGURED
                        }
                        val visualStatus = resolveSignalSettingVisualStatus(
                            stableId = stage.stableId,
                            evidenceType = stage.evidenceType,
                            isCurrentGeneration = isCurrentGeneration,
                            replayGainEnabled = rgChecked,
                            crossfeedEnabled = profileState.crossfeedEnabled,
                            tpdfEnabled = profileState.tpdfEnabled,
                            srcTargetHz = profileState.srcTargetHz,
                            isError = stage.alertAnomaly,
                            isEffectiveObserved = isEffectiveObserved,
                            isAvailable = isSettingAvailable,
                        )
                        key(stage.stableId) {
                            SignalSettingRow(
                                stage = stage,
                                statusOverride = statusOverride,
                                visualStatus = visualStatus,
                                switchSpec = switchSpec,
                                expanded = expandedStageId == stage.stableId,
                                onExpand = { onExpand(stage.stableId) },
                                onOpenEqualizer = onOpenEqualizer,
                                onOpenOutputRoutes = onOpenOutputRoutes,
                                usbManager = usbManager,
                                routeStatus = routeStatus,
                            )
                        }
                    }
                }
            }
        }
    }
}

internal enum class SignalSettingVisualStatus {
    OBSERVED_CURRENT,
    ACTIVE_CURRENT,
    REQUESTED_PENDING,
    CONFIGURED_NOT_EFFECTIVE,
    OFF,
    UNAVAILABLE,
    HISTORICAL,
    UNKNOWN,
    ERROR,
}

internal fun resolveSignalSettingVisualStatus(
    stableId: String,
    evidenceType: SignalEvidenceType,
    isCurrentGeneration: Boolean = true,
    replayGainEnabled: Boolean = false,
    crossfeedEnabled: Boolean = false,
    tpdfEnabled: Boolean = false,
    srcTargetHz: Int = 0,
    isError: Boolean = false,
    isEffectiveObserved: Boolean = false,
    isAvailable: Boolean = true,
): SignalSettingVisualStatus {
    if (isError) return SignalSettingVisualStatus.ERROR
    if (!isAvailable) return SignalSettingVisualStatus.UNAVAILABLE
    if (!isCurrentGeneration) {
        return if (evidenceType == SignalEvidenceType.OBSERVED) SignalSettingVisualStatus.HISTORICAL
        else SignalSettingVisualStatus.UNKNOWN
    }
    return when (stableId) {
        "settings:replaygain" -> when {
            !replayGainEnabled -> SignalSettingVisualStatus.OFF
            isEffectiveObserved -> SignalSettingVisualStatus.ACTIVE_CURRENT
            else -> SignalSettingVisualStatus.REQUESTED_PENDING
        }
        "settings:crossfeed" -> when {
            !crossfeedEnabled -> SignalSettingVisualStatus.OFF
            isEffectiveObserved -> SignalSettingVisualStatus.ACTIVE_CURRENT
            else -> SignalSettingVisualStatus.REQUESTED_PENDING
        }
        "settings:tpdf" -> when {
            !tpdfEnabled -> SignalSettingVisualStatus.OFF
            isEffectiveObserved -> SignalSettingVisualStatus.ACTIVE_CURRENT
            else -> SignalSettingVisualStatus.REQUESTED_PENDING
        }
        "settings:src" -> when {
            srcTargetHz <= 0 -> SignalSettingVisualStatus.OFF
            isEffectiveObserved -> SignalSettingVisualStatus.ACTIVE_CURRENT
            else -> SignalSettingVisualStatus.REQUESTED_PENDING
        }
        "settings:headphones" -> when {
            isEffectiveObserved -> SignalSettingVisualStatus.ACTIVE_CURRENT
            evidenceType == SignalEvidenceType.OBSERVED -> SignalSettingVisualStatus.OBSERVED_CURRENT
            evidenceType == SignalEvidenceType.CONFIGURED -> SignalSettingVisualStatus.CONFIGURED_NOT_EFFECTIVE
            else -> SignalSettingVisualStatus.UNKNOWN
        }
        else -> when (evidenceType) {
            SignalEvidenceType.OBSERVED -> SignalSettingVisualStatus.OBSERVED_CURRENT
            SignalEvidenceType.CONFIGURED -> SignalSettingVisualStatus.CONFIGURED_NOT_EFFECTIVE
            SignalEvidenceType.DECLARED -> SignalSettingVisualStatus.UNKNOWN
            SignalEvidenceType.UNKNOWN -> SignalSettingVisualStatus.UNKNOWN
        }
    }
}

internal fun signalSettingStatusColor(status: SignalSettingVisualStatus, highContrast: Boolean): Pair<Color?, Color> {
    if (highContrast) return null to PureWhite.copy(alpha = 0.9f)
    return when (status) {
        SignalSettingVisualStatus.OBSERVED_CURRENT -> Color(0xFF75E5EF) to Color(0xFF9BEBF2)
        SignalSettingVisualStatus.ACTIVE_CURRENT -> Color(0xFFC6AAF8) to Color(0xFFD5C1FA)
        SignalSettingVisualStatus.REQUESTED_PENDING,
        SignalSettingVisualStatus.CONFIGURED_NOT_EFFECTIVE,
        -> Color(0xFFEFBA75) to Color(0xFFE7C79B)
        SignalSettingVisualStatus.ERROR -> Color(0xFFF5A0B1) to Color(0xFFF5A0B1)
        SignalSettingVisualStatus.OFF,
        SignalSettingVisualStatus.UNAVAILABLE,
        SignalSettingVisualStatus.HISTORICAL,
        SignalSettingVisualStatus.UNKNOWN,
        -> null to Color(0xFF98A8B8)
    }
}

/** Settings row: disjoint hitboxes for inline Aero Switch vs expandable textual link. */
@Composable
private fun SignalSettingRow(
    stage: SignalStageUi,
    expanded: Boolean,
    onExpand: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenOutputRoutes: () -> Unit,
    usbManager: UsbDacManager?,
    routeStatus: AudioRouteStatus,
    statusOverride: String? = null,
    visualStatus: SignalSettingVisualStatus = resolveSignalSettingVisualStatus(stage.stableId, stage.evidenceType),
    switchSpec: Triple<Boolean, Boolean, (Boolean) -> Unit>? = null,
) {
    val prefs = LocalVisualPreferences.current
    val actionable = stage.action != SignalStageAction.NONE
    val title = SignalTruthChainPresentation.label(stage)
    val summary = statusOverride ?: stage.summary
    val stateWord = when (visualStatus) {
        SignalSettingVisualStatus.OFF -> "Desactivado"
        SignalSettingVisualStatus.UNAVAILABLE -> "No disponible"
        SignalSettingVisualStatus.ERROR -> "Error"
        SignalSettingVisualStatus.HISTORICAL -> "Histórico"
        SignalSettingVisualStatus.ACTIVE_CURRENT -> "Activo"
        SignalSettingVisualStatus.OBSERVED_CURRENT -> "Observado"
        SignalSettingVisualStatus.REQUESTED_PENDING -> "Pendiente"
        SignalSettingVisualStatus.CONFIGURED_NOT_EFFECTIVE -> "Configurado"
        SignalSettingVisualStatus.UNKNOWN -> signalEvidenceWord(stage.evidenceType)
    }
    val hasSwitch = switchSpec != null
    val titleColor = when {
        prefs.highContrast -> PureWhite
        actionable && !hasSwitch -> MichiAuroraCyan
        else -> Color(0xFFE6EDF4)
    }
    fun onClick() {
        if (stage.action == SignalStageAction.OPEN_EQ) onOpenEqualizer() else onExpand()
    }
    Column(
        modifier = Modifier.fillMaxWidth()
            .then(if (prefs.reducedMotion) Modifier else Modifier.animateContentSize()),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .then(
                        if (actionable) Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(color = MichiAuroraCyan.copy(alpha = 0.18f)),
                            role = Role.Button,
                            onClick = ::onClick,
                        ) else Modifier,
                    )
                    .semantics(mergeDescendants = true) {
                        val duplicateState = summary.contains(stateWord, ignoreCase = true)
                        contentDescription = (if (duplicateState) "$title. $summary" else "$title. $summary. $stateWord") +
                            (SignalTruthChainPresentation.actionLabel(stage.action)?.let { ". $it" } ?: "")
                        if (actionable && stage.action != SignalStageAction.OPEN_EQ) {
                            stateDescription = if (expanded) "Expandido" else "Contraído"
                        }
                    }
                    .testTag("signal_action_${stage.stableId}")
                    .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                Text(
                    text = title,
                    color = titleColor,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                val (statusDotColor, statusTextColor) = signalSettingStatusColor(visualStatus, prefs.highContrast)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (statusDotColor != null) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(statusDotColor, CircleShape),
                        )
                    }
                    Text(
                        text = formatSignalDisplayUnitsForDirection(summary, LocalLayoutDirection.current == LayoutDirection.Rtl),
                        color = statusTextColor,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        style = androidx.compose.material3.LocalTextStyle.current.merge(
                            androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                        ),
                    )
                }
            }
            if (switchSpec != null) {
                val (checked, enabled, onCheckedChange) = switchSpec
                Switch(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    enabled = enabled,
                    colors = if (prefs.highContrast) {
                        SwitchDefaults.colors(
                            checkedThumbColor = SurfaceObsidian,
                            checkedTrackColor = PureWhite,
                            checkedBorderColor = PureWhite,
                            uncheckedThumbColor = PureWhite,
                            uncheckedTrackColor = SurfaceObsidian,
                            uncheckedBorderColor = PureWhite,
                            disabledCheckedThumbColor = SurfaceObsidian.copy(alpha = 0.6f),
                            disabledCheckedTrackColor = PureWhite.copy(alpha = 0.6f),
                            disabledUncheckedThumbColor = PureWhite.copy(alpha = 0.5f),
                            disabledUncheckedTrackColor = SurfaceObsidian,
                        )
                    } else {
                        SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFFE9FAFF),
                            checkedTrackColor = Color(0xFF3E8A98),
                            checkedBorderColor = Color(0xFFA0EEF4),
                            uncheckedThumbColor = Color(0xFFD2DCE6),
                            uncheckedTrackColor = Color(0xFF283440),
                            uncheckedBorderColor = Color(0xFF93A7B9),
                            disabledCheckedThumbColor = Color(0x88E9FAFF),
                            disabledCheckedTrackColor = Color(0x553E8A98),
                            disabledUncheckedThumbColor = Color(0x77B3BECA),
                            disabledUncheckedTrackColor = Color(0x44465360),
                        )
                    },
                    modifier = Modifier
                        .size(width = 52.dp, height = 48.dp)
                        .semantics {
                            val includeState = visualStatus in setOf(
                                SignalSettingVisualStatus.UNAVAILABLE,
                                SignalSettingVisualStatus.ERROR,
                                SignalSettingVisualStatus.HISTORICAL,
                            ) && !summary.contains(stateWord, ignoreCase = true)
                            contentDescription = if (includeState) "$title: $summary ($stateWord)"
                            else "$title: $summary"
                        }
                        .testTag("signal_switch_${stage.stableId}"),
                )
            }
        }
        if (expanded && stage.action != SignalStageAction.NONE && stage.action != SignalStageAction.OPEN_EQ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.09f)))
                SignalStageEditor(stage.action, onOpenEqualizer, onOpenOutputRoutes, usbManager, routeStatus)
            }
        }
    }
}
