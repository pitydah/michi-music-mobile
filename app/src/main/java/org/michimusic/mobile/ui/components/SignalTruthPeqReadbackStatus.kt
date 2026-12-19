package org.michimusic.mobile.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.michimusic.core.models.AudioProcessingMode
import org.michimusic.mobile.playback.ControlFeedbackContext
import org.michimusic.mobile.playback.ControlReadbackEvidence
import org.michimusic.mobile.playback.SignalTruthEditorKind
import org.michimusic.mobile.playback.SignalTruthEditorsReadbackCoordinator
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.HeadphoneProfileState
import org.michimusic.player.PlayerDependencies
import org.michimusic.player.headphonePeqEligible
import org.michimusic.player.peqEffectiveHeadroomDb

/** Readback of a newly committed profile while this editor is visible.
 *  No ticket on initial composition or new track/route; no claim of physical output. */
@Composable
internal fun SignalTruthPeqReadbackStatus(
    state: HeadphoneProfileState,
    route: AudioRouteStatus?,
    mode: AudioProcessingMode,
) {
    SignalTruthQuantizationStatus(state, route, mode)
    SignalTruthCrossfeedStatus(state, route, mode)
    SignalTruthTransientProtectionStatus(state, route, mode)
    val owner by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val occurrence by PlayerDependencies.playbackEvidenceOccurrence.collectAsStateWithLifecycle()
    val confirmed = route as? AudioRouteStatus.Confirmed
    val topologyGeneration = PlayerDependencies.usbDacManager?.manualStallRouteGeneration ?: -1L
    val context = ControlFeedbackContext(
        isLocalPhoneOwner = owner.isLocal && owner.endpointId == "local_phone" && occurrence.isBound && confirmed != null,
        ownerRevision = owner.revision, serviceSessionId = occurrence.sessionId,
        mediaEpoch = occurrence.mediaEpoch, routeGeneration = topologyGeneration,
    )
    val kind = SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA
    val coordinator = remember { SignalTruthEditorsReadbackCoordinator() }
    var lastCommitted by remember { mutableStateOf(state.committedProcessingWriteRevision) }
    var lastContext by remember { mutableStateOf(context) }
    var lastRoute by remember { mutableStateOf(route) }
    var lastMode by remember { mutableStateOf(mode) }
    var label by remember(context, route, mode, state.processingWriteRevision, state.committedProcessingWriteRevision) {
        mutableStateOf("")
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(context, route, mode, state.processingWriteRevision,
        state.committedProcessingWriteRevision, lifecycle) {
        val committed = state.committedProcessingWriteRevision
        val newWrite = committed != lastCommitted
        val sameContext = lastContext == context && lastRoute == route && lastMode == mode
        lastCommitted = committed; lastContext = context; lastRoute = route; lastMode = mode
        if (!sameContext) coordinator.revokeAllOnSheetExitOrContextLoss()
        if (state.processingWriteRevision != committed) {
            coordinator.clearEditor(kind)
            label = "Ajustando; pendiente de guardar."
            return@LaunchedEffect
        }
        if (!context.isLocalPhoneOwner || !headphonePeqEligible(state, route, mode)) {
            coordinator.clearEditor(kind)
            label = if (newWrite) "Configurado; sin salida local autorizada para aplicar PEQ." else ""
            return@LaunchedEffect
        }
        if (state.bands.all { it.gainDb == 0f } && peqEffectiveHeadroomDb(state.bands, state.requestedPreampDb) == 0f) {
            coordinator.clearEditor(kind)
            label = if (newWrite) "Configurado: perfil neutro, sin procesamiento PEQ." else ""
            return@LaunchedEffect
        }
        if (newWrite && sameContext) coordinator.recordCommittedWrite(kind, context, committed)
        else return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    val manager = PlayerDependencies.usbDacManager
                    val liveOwner = PlayerDependencies.outputAuthority.value
                    val liveOccurrence = PlayerDependencies.playbackEvidenceOccurrence.value
                    val liveState = PlayerDependencies.headphoneProfileStore?.state?.value
                    if (liveOwner != owner || liveOccurrence != occurrence || manager?.routeStatus?.value != route ||
                        manager?.manualStallRouteGeneration != topologyGeneration ||
                        liveState == null || liveState.processingWriteRevision != committed || liveState.committedProcessingWriteRevision != committed) {
                        coordinator.clearEditor(kind); label = ""; break
                    }
                    val processor = PlayerDependencies.headphonePeqProcessor
                    val accepted = processor?.hasAcceptedProfileWrite(committed) == true
                    val receipt = processor?.currentProfileRenderReceipt(committed)
                    label = if (!accepted) "Guardado; esperando que el motor reciba este perfil."
                        else coordinator.projectForEditor(kind, context, ControlReadbackEvidence(
                            engineAcceptedConfig = true, appliedRevision = receipt?.writeRevision ?: -1L,
                            framesProcessedInEpoch = receipt?.frames ?: 0L, hasFreshPcmReceipt = receipt != null,
                        )).statusLabel
                    delay(250L)
                }
            } finally {
                label = ""
            }
        }
    }
    if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
}

/** Readback is limited to fresh PCM at the final local quantizer, never DAC output. */
@Composable
private fun SignalTruthQuantizationStatus(state: HeadphoneProfileState, route: AudioRouteStatus?, mode: AudioProcessingMode) {
    val owner by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val occurrence by PlayerDependencies.playbackEvidenceOccurrence.collectAsStateWithLifecycle()
    var label by remember(owner, occurrence, route, mode, state.localDspWriteRevision) { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(owner, occurrence, route, mode, state.localDspWriteRevision, lifecycle) {
        val confirmed = route as? AudioRouteStatus.Confirmed ?: return@LaunchedEffect
        if (!owner.isLocal || owner.endpointId != "local_phone" || !occurrence.isBound ||
            !headphonePeqEligible(state, route, mode)) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    val live = PlayerDependencies.headphoneProfileStore?.state?.value
                    if (PlayerDependencies.outputAuthority.value != owner ||
                        PlayerDependencies.playbackEvidenceOccurrence.value != occurrence ||
                        PlayerDependencies.usbDacManager?.routeStatus?.value != route ||
                        PlayerDependencies.audioModeManager?.currentMode?.value != mode ||
                        live?.localDspWriteRevision != state.localDspWriteRevision) {
                        label = ""; break
                    }
                    val receipt = PlayerDependencies.currentLocalDspQuantizationReceipt()?.takeIf {
                        val a = it.authority
                        a.ownerRevision == owner.revision && a.sessionId == occurrence.sessionId &&
                            a.mediaEpoch == occurrence.mediaEpoch && a.routeId == confirmed.device.androidDeviceId &&
                            a.observedAtMs == confirmed.observedAtMs && a.profileRevision == state.localDspWriteRevision &&
                            a.dither == state.tpdfEnabled
                    }
                    label = when {
                        receipt == null && state.tpdfEnabled -> "TPDF solicitado; sin evidencia PCM reciente."
                        receipt == null -> ""
                        receipt.ditherApplied -> "TPDF observado en PCM local ${receipt.targetBits} bits · ${receipt.frames} frames."
                        receipt.targetBits == 32 -> "PCM32 · redondeo final Double sin TPDF · ${receipt.frames} frames · ${receipt.overRangeSamples} saturadas."
                        else -> "Cuantización local ${receipt.targetBits} bits observada, sin TPDF."
                    }
                    delay(250L)
                }
            } finally {
                label = ""
            }
        }
    }
    if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
}

/** Independent crossfeed receipt, tied to the current local profile revision, not a PEQ/TPDF claim. */
@Composable
private fun SignalTruthCrossfeedStatus(state: HeadphoneProfileState, route: AudioRouteStatus?, mode: AudioProcessingMode) {
    val owner by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val occurrence by PlayerDependencies.playbackEvidenceOccurrence.collectAsStateWithLifecycle()
    var label by remember(owner, occurrence, route, mode, state.localDspWriteRevision) { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(owner, occurrence, route, mode, state.localDspWriteRevision, lifecycle) {
        val confirmed = route as? AudioRouteStatus.Confirmed ?: return@LaunchedEffect
        val topology = PlayerDependencies.usbDacManager?.manualStallRouteGeneration ?: return@LaunchedEffect
        if (!owner.isLocal || owner.endpointId != "local_phone" || !occurrence.isBound ||
            !state.crossfeedEnabled || state.crossfeedAmount <= 0f || !headphonePeqEligible(state, route, mode)) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    val manager = PlayerDependencies.usbDacManager
                    val live = PlayerDependencies.headphoneProfileStore?.state?.value
                    if (PlayerDependencies.outputAuthority.value != owner ||
                        PlayerDependencies.playbackEvidenceOccurrence.value != occurrence || manager?.routeStatus?.value != route ||
                        manager?.manualStallRouteGeneration != topology || PlayerDependencies.audioModeManager?.currentMode?.value != mode ||
                        live?.localDspWriteRevision != state.localDspWriteRevision) { label = ""; break }
                    val receipt = PlayerDependencies.currentLocalDspCrossfeedReceipt()?.takeIf {
                        val a = it.authority
                        a.ownerRevision == owner.revision && a.sessionId == occurrence.sessionId &&
                            a.mediaEpoch == occurrence.mediaEpoch && a.routeGeneration == topology &&
                            a.routeId == confirmed.device.androidDeviceId && a.observedAtMs == confirmed.observedAtMs &&
                            a.profileRevision == state.localDspWriteRevision && it.targetAmount == state.crossfeedAmount.toDouble().coerceIn(0.0, 0.30)
                    }
                    label = when {
                        receipt == null -> "Crossfeed solicitado; sin evidencia PCM reciente de este ajuste."
                        !receipt.settled -> "Crossfeed observado en PCM; transición de intensidad en curso."
                        else -> "Crossfeed observado en PCM local · ${receipt.frames} frames · ${receipt.sampleRateHz} Hz."
                    }
                    delay(250L)
                }
            } finally {
                label = ""
            }
        }
    }
    if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
}

/** Exact committed PEQ revision and a fresh renderer receipt, not physical peak measurement. */
@Composable
private fun SignalTruthTransientProtectionStatus(state: HeadphoneProfileState, route: AudioRouteStatus?, mode: AudioProcessingMode) {
    val owner by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val occurrence by PlayerDependencies.playbackEvidenceOccurrence.collectAsStateWithLifecycle()
    var label by remember(owner, occurrence, route, mode, state.processingWriteRevision) { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(owner, occurrence, route, mode, state.processingWriteRevision,
        state.committedProcessingWriteRevision, lifecycle) {
        if (!state.transientProtectionEnabled || !owner.isLocal || owner.endpointId != "local_phone" ||
            !occurrence.isBound || !headphonePeqEligible(state, route, mode) ||
            state.processingWriteRevision != state.committedProcessingWriteRevision) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    val manager = PlayerDependencies.usbDacManager
                    val live = PlayerDependencies.headphoneProfileStore?.state?.value
                    if (PlayerDependencies.outputAuthority.value != owner || PlayerDependencies.playbackEvidenceOccurrence.value != occurrence ||
                        manager?.routeStatus?.value != route || PlayerDependencies.audioModeManager?.currentMode?.value != mode ||
                        live?.processingWriteRevision != state.processingWriteRevision) { label = ""; break }
                    val receipt = PlayerDependencies.headphonePeqProcessor?.currentProfileRenderReceipt(state.processingWriteRevision)
                        ?.takeIf { it.transientProtection }
                    label = if (receipt != null) "Reserva transitoria PEQ observada: −${"%.1f".format(java.util.Locale.ROOT, receipt.headroomDb)} dB; válida para entrada de pico unitario, no SRC ni DAC."
                        else "Protección transitoria solicitada; sin recibo PEQ estable reciente."
                    delay(250L)
                }
            } finally {
                label = ""
            }
        }
    }
    if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
}
