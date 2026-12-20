package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import org.michimusic.player.AudioModeManager
import org.michimusic.player.AudioRouteStatus
import org.michimusic.mobile.playback.AudioModeQuickStatus
import org.michimusic.mobile.playback.ControlFeedbackContext
import org.michimusic.mobile.playback.ControlReadbackEvidence
import org.michimusic.mobile.playback.SignalTruthEditorKind
import org.michimusic.mobile.playback.SignalTruthEditorsReadbackCoordinator
import org.michimusic.mobile.playback.SignalTruthControlFeedbackState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import org.michimusic.core.models.AudioProcessingMode
import org.michimusic.mobile.playback.AudioModeQuickEngine
import org.michimusic.mobile.playback.AudioModeQuickResult
import org.michimusic.mobile.playback.SignalDestination
import org.michimusic.mobile.playback.SignalTruthAudioModeCoordinator
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.mobile.playback.SignalTruthLocalAuthorityLease
import org.michimusic.player.PlayerDependencies

/** Uses the live AudioModeManager; does not create a second mode preference. */
@Composable
internal fun SignalTruthAudioModeControls() {
    val manager = PlayerDependencies.audioModeManager
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val outputAuthority by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val current by (manager?.currentMode?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(AudioProcessingMode.DSP)
    })
    var modeTicket by remember(manager, outputAuthority.revision) { mutableStateOf<AudioModeManager.ModeWriteReceipt?>(null) }
    var proof by remember(manager, outputAuthority.revision) {
        mutableStateOf<Triple<AudioModeManager.ModeWriteReceipt, ControlFeedbackContext, Int>?>(null)
    }
    var pcmLabel by remember(manager, outputAuthority.revision) { mutableStateOf("") }
    val readback = remember(manager) { SignalTruthEditorsReadbackCoordinator() }
    val kind = SignalTruthEditorKind.AUDIO_PROCESSING_MODE
    fun liveContext(): ControlFeedbackContext {
        val owner = PlayerDependencies.outputAuthority.value
        val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
        val usb = PlayerDependencies.usbDacManager
        return ControlFeedbackContext(owner.isLocal && owner.endpointId == "local_phone" &&
            occurrence.isBound && usb?.routeStatus?.value is AudioRouteStatus.Confirmed,
            owner.revision, occurrence.sessionId, occurrence.mediaEpoch, usb?.manualStallRouteGeneration ?: -1L)
    }
    val observedRoute = PlayerDependencies.usbDacManager?.routeStatus?.collectAsStateWithLifecycle()
    val observedDeviceId = (observedRoute?.value as? AudioRouteStatus.Confirmed)?.device?.androidDeviceId
    LaunchedEffect(proof, manager, current, outputAuthority, observedDeviceId, lifecycle) {
        pcmLabel = ""
        val (ticket, captured, deviceId) = proof ?: return@LaunchedEffect
        if (current != ticket.mode) return@LaunchedEffect
        readback.recordCommittedWrite(kind, captured, ticket.revision) ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        try {
        while (true) {
            val live = liveContext()
            if (live != captured || PlayerDependencies.audioModeManager !== manager ||
                (PlayerDependencies.usbDacManager?.routeStatus?.value as? AudioRouteStatus.Confirmed)
                    ?.device?.androidDeviceId != deviceId) {
                readback.clearEditor(kind)
                proof = null
                break
            }
            val receipt = manager?.currentModeReadback(ticket, PlayerDependencies.replayGainProcessor)
            val projection = readback.projectForEditor(kind, live, ControlReadbackEvidence(
                engineAcceptedConfig = true, appliedRevision = receipt?.revision ?: -1L,
                framesProcessedInEpoch = receipt?.frames ?: 0L, hasFreshPcmReceipt = receipt != null))
            pcmLabel = if (projection.state == SignalTruthControlFeedbackState.APPLIED_CAUSAL) {
                if (ticket.expectedBypass) "ReplayGain/preamp: PCM local en bypass confirmado."
                else "ReplayGain/preamp: PCM local bajo el modo seleccionado confirmado."
            } else projection.statusLabel
            delay(250L)
        }
        } finally {
            pcmLabel = ""
        }
        }
    }
    val coordinator = remember(manager, outputAuthority.revision) {
        SignalTruthAudioModeCoordinator(object : AudioModeQuickEngine {
            override fun currentMode(): AudioProcessingMode? = manager?.currentMode?.value
            override fun configure(mode: AudioProcessingMode): Boolean {
                val target = manager ?: return false
                if (PlayerDependencies.audioModeManager !== target) return false
                modeTicket = target.setModeWithReadback(mode)
                PlayerDependencies.signalTruthTracker?.recompute()
                return target.currentMode.value == mode
            }
        }, hasLocalAuthority = { PlayerDependencies.outputAuthority.value.let {
            it.isLocal && it.endpointId == "local_phone"
        } }, authorityLease = { PlayerDependencies.outputAuthority.value.let {
                SignalTruthLocalAuthorityLease(it.endpointId, it.isLocal, it.revision)
            } })
    }
    var feedback by remember(outputAuthority.revision) { mutableStateOf<AudioModeQuickResult?>(null) }
    val enabled = manager != null && outputAuthority.isLocal && outputAuthority.endpointId == "local_phone"
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Modo de procesamiento", style = MaterialTheme.typography.titleSmall)
        Text("Transparente omite efectos del telefono; no significa bit-perfect.",
            style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val stacked = signalTruthStackThreeChoices(maxWidth.value, LocalDensity.current.fontScale)
            val modes = listOf(AudioProcessingMode.AUTO, AudioProcessingMode.TRANSPARENT,
                AudioProcessingMode.DSP)
            @Composable fun Choice(mode: AudioProcessingMode, modifier: Modifier) {
                val isSelected = current == mode
                androidx.compose.material3.Surface(
                    enabled = enabled,
                    onClick = {
                        modeTicket = null
                        proof = null
                        pcmLabel = ""
                        val captured = liveContext()
                        val deviceId = (PlayerDependencies.usbDacManager?.routeStatus?.value as? AudioRouteStatus.Confirmed)?.device?.androidDeviceId
                        feedback = coordinator.choose(SignalDestination.LOCAL, mode)
                        val ticket = modeTicket
                        if (feedback?.status == AudioModeQuickStatus.CONFIGURED && ticket != null &&
                            captured.isLocalPhoneOwner && liveContext() == captured && deviceId != null)
                            proof = Triple(ticket, captured, deviceId)
                    },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                    color = when {
                        !enabled -> androidx.compose.ui.graphics.Color(0x1825323E)
                        isSelected -> androidx.compose.ui.graphics.Color(0x2B64D5E3)
                        else -> androidx.compose.ui.graphics.Color(0x241C2833)
                    },
                    border = androidx.compose.foundation.BorderStroke(
                        width = if (isSelected) 1.25.dp else 1.dp,
                        color = when {
                            !enabled -> androidx.compose.ui.graphics.Color.White.copy(alpha = 0.10f)
                            isSelected -> androidx.compose.ui.graphics.Color(0xCC77D9E6)
                            else -> androidx.compose.ui.graphics.Color(0x368196A6)
                        },
                    ),
                    modifier = modifier.heightIn(min = 48.dp)
                        .semantics { selected = isSelected },
                ) {
                    androidx.compose.foundation.layout.Box(
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        Text(
                            text = (if (isSelected) "✓ " else "") + when (mode) {
                                AudioProcessingMode.AUTO -> "Auto"
                                AudioProcessingMode.TRANSPARENT -> "Sin efectos"
                                AudioProcessingMode.DSP -> "DSP"
                            },
                            color = when {
                                !enabled -> androidx.compose.ui.graphics.Color(0xFF7D8E9E)
                                isSelected -> androidx.compose.ui.graphics.Color(0xFFEAFDFF)
                                else -> androidx.compose.ui.graphics.Color(0xFFC9D7E3)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    modes.forEach { Choice(it, Modifier.fillMaxWidth()) }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    modes.forEach { Choice(it, Modifier.weight(1f)) }
                }
            }
        }
        feedback?.let { Text(it.message, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant) }
        if (pcmLabel.isNotBlank()) Text(pcmLabel, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
        if (!enabled) Text("Sin autoridad local o sin motor de audio disponible.",
            style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
    }
}
