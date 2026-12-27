package org.michimusic.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import kotlinx.coroutines.delay
import org.michimusic.core.models.SignalTruthEvidenceStage
import org.michimusic.core.models.SignalTruthRuntimeEvidenceGate
import org.michimusic.mobile.playback.SignalTruthDspStageProjection as Projection
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.PlayerDependencies
import org.michimusic.player.ReplayGainAudioProcessor
import org.michimusic.player.headphonePeqEligible

/** One bounded producer-to-graph capture loop, shared by the chain projection and
 * the technical disclosure so the UI never polls the same producers per node. */
@Composable
internal fun rememberSignalTruthDspStageRows(
    queueId: String?,
    trackId: String?,
    sourceId: String?,
): List<Projection.Row> {
    val owner by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val occurrence by PlayerDependencies.playbackEvidenceOccurrence.collectAsStateWithLifecycle()
    val manager = PlayerDependencies.usbDacManager
    val modeManager = PlayerDependencies.audioModeManager
    val store = PlayerDependencies.headphoneProfileStore
    val route by (manager?.routeStatus?.collectAsStateWithLifecycle() ?: remember { mutableStateOf<AudioRouteStatus?>(null) })
    val profile by (store?.state?.collectAsStateWithLifecycle() ?: remember { mutableStateOf<org.michimusic.player.HeadphoneProfileState?>(null) })
    val mode by (modeManager?.currentMode?.collectAsStateWithLifecycle() ?: remember { mutableStateOf<org.michimusic.core.models.AudioProcessingMode?>(null) })
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var rows by remember(owner, occurrence, route, profile, mode, queueId, trackId, sourceId) {
        mutableStateOf(emptyList<Projection.Row>())
    }
    LaunchedEffect(owner, occurrence, route, profile, mode, queueId, trackId, sourceId, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    rows = captureLocalStages(queueId, trackId, sourceId,
                        android.os.SystemClock.elapsedRealtime())
                    delay(250L)
                }
            } finally {
                rows = emptyList()
            }
        }
    }
    return rows
}

/** Technical disclosure inside the existing graph. No DSP mutation or hardware access. */
@Composable
internal fun SignalTruthDspStagePanel(
    queueId: String?,
    trackId: String?,
    sourceId: String?,
    rows: List<Projection.Row>? = null,
) {
    val currentRows = rows ?: rememberSignalTruthDspStageRows(queueId, trackId, sourceId)
    SignalTruthSpecCard(title = "Procesamiento y evidencia") {
        if (currentRows.isEmpty()) {
            Text(
                text = "Sin evidencia vinculada a la pista y salida actuales.",
                style = MaterialTheme.typography.bodySmall,
                color = OnSurfaceVariant,
            )
        }
        currentRows.forEachIndexed { index, row ->
            if (index > 0) {
                androidx.compose.foundation.layout.Box(
                    modifier = androidx.compose.ui.Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.06f)),
                )
            }
            val (stateLabel, dotColor) = when (row.state) {
                Projection.State.OBSERVED -> "Observado" to androidx.compose.ui.graphics.Color(0xFF75E5EF)
                Projection.State.CONFIGURED -> "Configurado" to androidx.compose.ui.graphics.Color(0xFFEFBA75)
                Projection.State.UNKNOWN -> "Sin verificar" to androidx.compose.ui.graphics.Color(0xFF98A8B8)
            }
            val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            androidx.compose.foundation.layout.BoxWithConstraints(
                modifier = androidx.compose.ui.Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .semantics(mergeDescendants = true) {},
            ) {
                val stacked = maxWidth < 264.dp || fontScale >= 1.30f
                Column(
                    modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (stacked) {
                        Text(
                            text = row.label,
                            color = androidx.compose.ui.graphics.Color(0xFF96A9BB),
                            fontSize = androidx.compose.ui.unit.TextUnit(12.5f, androidx.compose.ui.unit.TextUnitType.Sp),
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        )
                        androidx.compose.foundation.layout.Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            androidx.compose.foundation.layout.Box(
                                modifier = androidx.compose.ui.Modifier
                                    .size(6.dp)
                                    .background(dotColor, androidx.compose.foundation.shape.CircleShape),
                            )
                            Text(
                                text = stateLabel,
                                color = dotColor,
                                fontSize = androidx.compose.ui.unit.TextUnit(11.5f, androidx.compose.ui.unit.TextUnitType.Sp),
                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            )
                        }
                    } else {
                        androidx.compose.foundation.layout.Row(
                            modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Text(
                                text = row.label,
                                color = androidx.compose.ui.graphics.Color(0xFF96A9BB),
                                fontSize = androidx.compose.ui.unit.TextUnit(12.5f, androidx.compose.ui.unit.TextUnitType.Sp),
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                                modifier = androidx.compose.ui.Modifier.weight(1f),
                            )
                            androidx.compose.foundation.layout.Row(
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            ) {
                                androidx.compose.foundation.layout.Box(
                                    modifier = androidx.compose.ui.Modifier
                                        .size(6.dp)
                                        .background(dotColor, androidx.compose.foundation.shape.CircleShape),
                                )
                                Text(
                                    text = stateLabel,
                                    color = dotColor,
                                    fontSize = androidx.compose.ui.unit.TextUnit(11.5f, androidx.compose.ui.unit.TextUnitType.Sp),
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    Text(
                        text = org.michimusic.mobile.playback.formatSignalDisplayUnits(row.detail),
                        color = androidx.compose.ui.graphics.Color(0xFFEEF4FA),
                        fontSize = androidx.compose.ui.unit.TextUnit(13f, androidx.compose.ui.unit.TextUnitType.Sp),
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }
        androidx.compose.foundation.layout.Box(
            modifier = androidx.compose.ui.Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.08f)),
        )
        Text(
            text = "Declarado: metadatos del archivo. Configurado: estado del motor. Observado: dato acreditado en su propio ámbito. No mide el reloj físico del DAC.",
            style = MaterialTheme.typography.bodySmall,
            color = OnSurfaceVariant,
        )
    }
}
private fun gainValue(r: ReplayGainAudioProcessor.CausalReadback) = Projection.Gain(r.frames, r.renderedGain,
    r.rampFramesRemaining, r.bypassed, r.mode.name, r.selectedTag)
private fun captureLocalStages(
    queueId: String?,
    trackId: String?,
    sourceId: String?,
    nowElapsedMs: Long,
): List<Projection.Row> {
    if (queueId == null || trackId == null || sourceId == null) return emptyList()
    val manager = PlayerDependencies.usbDacManager ?: return emptyList()
    val store = PlayerDependencies.headphoneProfileStore ?: return emptyList()
    val modeManager = PlayerDependencies.audioModeManager ?: return emptyList()
    val tracker = PlayerDependencies.signalTruthTracker ?: return emptyList()
    val rg = PlayerDependencies.replayGainProcessor ?: return emptyList()
    val peq = PlayerDependencies.headphonePeqProcessor
    fun context(): Projection.Context? {
        if (PlayerDependencies.usbDacManager !== manager || PlayerDependencies.headphoneProfileStore !== store ||
            PlayerDependencies.audioModeManager !== modeManager || PlayerDependencies.signalTruthTracker !== tracker ||
            PlayerDependencies.replayGainProcessor !== rg || PlayerDependencies.headphonePeqProcessor !== peq ||
            PlayerDependencies.rtpPcmAudioTap?.isEnabled == true) return null
        val owner = PlayerDependencies.outputAuthority.value
        val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
        val route = manager.routeStatus.value as? AudioRouteStatus.Confirmed ?: return null
        val mode = modeManager.currentMode.value
        val profile = store.state.value
        val raw = tracker.observation.value
        val observed = SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(raw, nowElapsedMs,
            queueId, trackId, sourceId, occurrence)
        if (!owner.isLocal || owner.endpointId != "local_phone" || !occurrence.isBound ||
            observed.evidenceEpoch == null || !SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(observed,
                SignalTruthEvidenceStage.PCM_PROCESSOR, nowElapsedMs)) return null
        return Projection.Context(owner.revision, occurrence.sessionId, occurrence.mediaEpoch, queueId, trackId,
            sourceId, manager.manualStallRouteGeneration, route.device.androidDeviceId, route.observedAtMs,
            profile.localDspWriteRevision, profile.processingWriteRevision, mode.name, observed.audioTrackGeneration)
    }
    val before = context() ?: return emptyList()
    val profile = store.state.value
    val mode = modeManager.currentMode.value
    val route = manager.routeStatus.value
    val eligible = headphonePeqEligible(profile, route, mode)
    val crossfeedAllowed = org.michimusic.player.crossfeedEligible(profile, route, mode)
    val observation = SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(tracker.observation.value,
        nowElapsedMs, queueId, trackId, sourceId, PlayerDependencies.playbackEvidenceOccurrence.value)
    fun matches(a: org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor.Authority) =
        a.ownerRevision == before.ownerRevision && a.sessionId == before.sessionId && a.mediaEpoch == before.mediaEpoch &&
            a.routeGeneration == before.routeGeneration && a.routeId == before.routeId &&
            a.observedAtMs == before.routeObservedAt && a.profileRevision == before.profileRevision
    val expected = org.michimusic.player.wave2.Wave2StageOwnerFence.Owner(before.ownerRevision,
        before.sessionId,before.mediaEpoch,before.routeGeneration,before.routeId,before.routeObservedAt,before.mode)
    val modeReceipt = modeManager.currentEffectiveModeReadback(rg, expected)
    val gain = modeReceipt?.pcm ?: rg.currentGraphReadback(expected)
    val peqReceipt = if (eligible) peq?.currentProfileRenderReceipt(before.peqRevision) else null
    val cross = PlayerDependencies.currentLocalDspCrossfeedReceipt()?.takeIf { matches(it.authority) }
    val src = PlayerDependencies.currentLocalDspSrcReceipt()?.takeIf { matches(it.authority) }
    val quant = PlayerDependencies.currentLocalDspQuantizationReceipt()?.takeIf { matches(it.authority) }
    val dsp = observation.dspStatus
    val post = dsp.takeIf { it.postDspPcmObserved && it.postDspMediaEpoch == before.mediaEpoch &&
        observation.evidenceEpoch?.playbackSessionId == before.sessionId &&
        observation.audioTrackGeneration == before.audioTrackGeneration }
    val requests = Projection.Requests(mode.name, rg.currentMode.name, eligible,
        crossfeedAllowed, profile.srcTargetHz,
        profile.tpdfEnabled, dsp.isEqActive.takeIf { observation.evidenceEpoch != null })
    val facts = Projection.Facts(gain?.let(::gainValue), modeReceipt?.let { Projection.Mode(it.mode.name, it.bypassed, gainValue(it.pcm)) },
        peqReceipt?.let { Projection.Peq(it.frames,it.headroomDb,it.transientProtection) },
        cross?.let { Projection.Crossfeed(it.frames,it.endAmount,it.settled) },
        src?.let { Projection.Src(it.outputFrames,it.inputRateHz,it.outputRateHz,when(it.pcmEncoding) {
            C.ENCODING_PCM_16BIT -> "PCM16"; C.ENCODING_PCM_24BIT -> "PCM24"; C.ENCODING_PCM_32BIT -> "PCM32";
            C.ENCODING_PCM_FLOAT -> "Float32"; else -> "Unknown"
        },it.pcm32SaturatedSamples) }, quant?.let { Projection.Quantization(it.frames,it.targetBits,it.ditherApplied,it.overRangeSamples) },
        post?.postDspFramesProcessed ?: 0L, post?.postDspPeakSinceEpochDbfs,
        post?.postDspLevelState ?: org.michimusic.core.models.SignalLevelState.SIN_DATOS,
        post?.postDspPeakDbfsDouble)
    // Same live control/route and processor instances; do not join two owners or generations.
    val after = context()
    return Projection.project(before, after, requests, facts)
}
