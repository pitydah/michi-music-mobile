package org.michimusic.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiAuroraCyan
import org.michimusic.mobile.ui.theme.PureWhite
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import org.michimusic.mobile.playback.ControlFeedbackContext
import org.michimusic.mobile.playback.ControlReadbackEvidence
import org.michimusic.mobile.playback.SignalTruthEditorKind
import org.michimusic.mobile.playback.SignalTruthEditorsReadbackCoordinator
import org.michimusic.mobile.playback.SettingsReplayGainReadback
import org.michimusic.mobile.playback.SettingsReplayGainSnapshot
import org.michimusic.player.AudioRouteStatus
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import org.michimusic.mobile.playback.ReplayGainPreferenceModeObserver
import org.michimusic.mobile.playback.SettingsReplayGainGateway
import org.michimusic.mobile.playback.SettingsReplayGainEdit
import org.michimusic.mobile.playback.SettingsReplayGainSaveStatus
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import org.michimusic.core.models.AudioProcessingMode
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.player.PlayerDependencies
import org.michimusic.player.ReplayGainMode

/** Existing preference authority is SettingsScreen / michi_settings.
 * This panel submits local intents through one coordinator; it is not a second DSP.
 */
@Composable
internal fun SignalTruthReplayGainControls() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val outputAuthority by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    // Compose reads lifecycle-aware State, never StateFlow.value during composition.
    val audioModeState = PlayerDependencies.audioModeManager?.currentMode?.collectAsStateWithLifecycle()
    // Same application-scoped gateway and mutex as Settings > Reproducción.
    val gateway = remember(context) { SettingsReplayGainGateway.shared(context) }
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf(false) }
    // Read the one canonical preference store, including both preamps.
    val saved by produceState<SettingsReplayGainSnapshot?>(initialValue = null, key1 = gateway) {
        gateway.observe().collect { value = it }
    }
    val coordinator = remember { SignalTruthEditorsReadbackCoordinator() }
    val kind = SignalTruthEditorKind.REPLAY_GAIN_OR_PREAMP
    var proof by remember { mutableStateOf<Pair<SettingsReplayGainReadback, ControlFeedbackContext>?>(null) }
    var pcmLabel by remember { mutableStateOf("") }

    fun liveContext(): ControlFeedbackContext {
        val owner = PlayerDependencies.outputAuthority.value
        val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
        val manager = PlayerDependencies.usbDacManager
        return ControlFeedbackContext(
            isLocalPhoneOwner = owner.isLocal && owner.endpointId == "local_phone" &&
                occurrence.isBound && manager?.routeStatus?.value is AudioRouteStatus.Confirmed,
            ownerRevision = owner.revision, serviceSessionId = occurrence.sessionId,
            mediaEpoch = occurrence.mediaEpoch, routeGeneration = manager?.manualStallRouteGeneration ?: -1L,
        )
    }

    LaunchedEffect(proof, outputAuthority, audioModeState?.value, lifecycle) {
        pcmLabel = ""
        val (token, captured) = proof ?: return@LaunchedEffect
        coordinator.recordCommittedWrite(kind, captured, token.revision) ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        try {
        while (true) {
            val live = liveContext()
            if (live != captured || !live.isLocalPhoneOwner ||
                PlayerDependencies.replayGainProcessor !== token.processor ||
                PlayerDependencies.audioModeManager?.currentMode?.value == AudioProcessingMode.TRANSPARENT) {
                coordinator.clearEditor(kind)
                pcmLabel = ""
                proof = null
                break
            }
            val rendered = token.processor.currentCausalReadback(token.revision)
            pcmLabel = when {
                rendered != null && rendered.rampFramesRemaining > 0 -> "PCM local: transición de ganancia en curso."
                rendered?.bypassed == true -> "Guardado; ReplayGain omitido."
                rendered?.mode == ReplayGainMode.OFF -> "PCM local confirmado; ReplayGain desactivado."
                rendered != null && rendered.selectedTag == null -> "Guardado; pista aún no identificada."
                rendered != null && token.edit is SettingsReplayGainEdit.WithTags && rendered.selectedTag != true ->
                    "Preamp guardado; esta pista no usa etiquetas ReplayGain."
                rendered != null && token.edit is SettingsReplayGainEdit.WithoutTags && rendered.selectedTag != false ->
                    "Preamp guardado; esta pista usa etiquetas ReplayGain."
                rendered != null && rendered.renderedGain == 1f -> "PCM local confirmado; ganancia neta unitaria."
                else -> coordinator.projectForEditor(kind, live, ControlReadbackEvidence(
                    engineAcceptedConfig = true, appliedRevision = rendered?.revision ?: -1L,
                    framesProcessedInEpoch = rendered?.frames ?: 0L,
                    hasFreshPcmReceipt = rendered != null,
                )).statusLabel
            }
            delay(250L)
        }
        } finally {
            pcmLabel = ""
        }
        }
    }

    fun submit(edit: SettingsReplayGainEdit) {
        if (pending) return
        pending = true
        feedback = null
        proof = null
        pcmLabel = ""
        val lease = PlayerDependencies.outputAuthority.value
        val captured = liveContext()
        scope.launch {
            try {
                val current = PlayerDependencies.outputAuthority.value
                if (!lease.isLocal || lease.endpointId != "local_phone" || current != lease) {
                    feedback = "La salida cambió. No se envió ReplayGain."
                } else {
                    val (receipt, token) = gateway.saveWithReadback(edit)
                    val after = PlayerDependencies.outputAuthority.value
                    if (after != lease) {
                        feedback = "La salida cambió durante el ajuste. Comprueba el valor guardado."
                    } else {
                        feedback = when (receipt.status) {
                            SettingsReplayGainSaveStatus.CONFIGURED -> "Configurado y guardado."
                            SettingsReplayGainSaveStatus.SAVED_FOR_LOCAL -> "Guardado; procesador no confirmado."
                            SettingsReplayGainSaveStatus.ROLLED_BACK -> "Se restauró el estado anterior."
                            SettingsReplayGainSaveStatus.REJECTED -> "El cambio fue rechazado."
                            SettingsReplayGainSaveStatus.EXTERNAL_CHANGE -> "Otra pantalla modificó ReplayGain."
                            SettingsReplayGainSaveStatus.STATE_UNCERTAIN -> "No se pudo confirmar la persistencia."
                        }
                        if (token != null && captured.isLocalPhoneOwner && liveContext() == captured) {
                            proof = token to captured
                        }
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                feedback = "Error al cambiar ReplayGain; comprueba la configuración."
            } finally { pending = false }
        }
    }
    val preferenceObserver = remember(context) { ReplayGainPreferenceModeObserver(context) }
    // Saved preference and effective processor configuration are separate facts.
    val savedPreferenceMode by produceState<ReplayGainMode?>(initialValue = null, preferenceObserver) {
        preferenceObserver.observe().collect { value = it }
    }
    val processor = PlayerDependencies.replayGainProcessor
    val effectiveModeFlow = remember(processor) {
        processor?.modeState ?: MutableStateFlow(ReplayGainMode.OFF)
    }
    val effectiveMode by effectiveModeFlow.collectAsStateWithLifecycle()
    val active = effectiveMode.takeIf { processor != null }
    val enabled = active != null && outputAuthority.isLocal && outputAuthority.endpointId == "local_phone"
    val modes = listOf(ReplayGainMode.OFF, ReplayGainMode.TRACK,
        ReplayGainMode.ALBUM, ReplayGainMode.DYNAMIC)

    val highContrast = LocalVisualPreferences.current.highContrast
    val titleColor = PureWhite
    val bodyColor = if (highContrast) PureWhite else Color(0xFFD8E2ED)
    val mutedColor = if (highContrast) PureWhite.copy(alpha = 0.88f) else Color(0xFFAAB8C7)
    val activeAccent = if (highContrast) PureWhite else MichiAuroraCyan

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Normalización ReplayGain", style = MaterialTheme.typography.titleSmall, color = titleColor)
        savedPreferenceMode?.let { Text("Preferencia guardada: ${it.name.lowercase()}", color = bodyColor) }
        Text("Selecciona el modo del procesador local; no modifica el DAC físico.",
            style = MaterialTheme.typography.bodySmall, color = mutedColor)
        modes.chunked(2).forEach { rowModes ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                rowModes.forEach { mode ->
                    val title = when (mode) {
                        ReplayGainMode.OFF -> "Desactivado"
                        ReplayGainMode.TRACK -> "Pista"
                        ReplayGainMode.ALBUM -> "Álbum"
                        ReplayGainMode.DYNAMIC -> "Dinámico"
                    }
                    val selected = mode == active
                    OutlinedButton(
                        onClick = { submit(SettingsReplayGainEdit.Mode(mode)) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        enabled = enabled && !pending,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = when {
                                selected -> activeAccent
                                highContrast -> PureWhite.copy(alpha = 0.65f)
                                else -> Color.White.copy(alpha = 0.24f)
                            },
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selected && !highContrast) activeAccent.copy(alpha = 0.14f) else Color.Transparent,
                            contentColor = if (selected) activeAccent else titleColor,
                            disabledContentColor = if (highContrast) PureWhite.copy(alpha = 0.72f) else mutedColor.copy(alpha = 0.62f),
                        ),
                    ) { Text(if (selected) "✓ $title" else title) }
                }
            }
        }
        if (!enabled) {
            Text("Ajustes deshabilitados: procesador local o autorización de salida no disponible.",
                style = MaterialTheme.typography.bodySmall, color = mutedColor)
        } else if (audioModeState?.value == AudioProcessingMode.TRANSPARENT) {
            Text("Modo transparente: la selección se guarda, pero ReplayGain está omitido.",
                style = MaterialTheme.typography.bodySmall, color = mutedColor)
        }
        saved?.let { values ->
            listOf(true to values.withTagsDb, false to values.withoutTagsDb).forEach { (tagged, db) ->
                val valid = db.isFinite() && db in -15f..15f
                Text(if (tagged) "Preamp con etiquetas: ${db} dB" else "Preamp sin etiquetas: ${db} dB",
                    style = MaterialTheme.typography.bodySmall, color = titleColor)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(-1f, 1f).forEach { step ->
                        val next = (db + step).coerceIn(-15f, 15f)
                        OutlinedButton(
                            enabled = enabled && !pending && valid && next != db,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (highContrast) PureWhite.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.24f),
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = titleColor,
                                disabledContentColor = if (highContrast) PureWhite.copy(alpha = 0.72f) else mutedColor.copy(alpha = 0.62f),
                            ),
                            onClick = { submit(if (tagged) SettingsReplayGainEdit.WithTags(next)
                                else SettingsReplayGainEdit.WithoutTags(next)) },
                        ) { Text(if (step < 0) "−1 dB" else "+1 dB") }
                    }
                }
            }
        }
        if (pcmLabel.isNotBlank()) Text(pcmLabel, style = MaterialTheme.typography.bodySmall, color = bodyColor)
        val persistedMode = saved?.mode
        if (persistedMode != null && active != null && persistedMode != active) {
            Text("Preferencia guardada: ${persistedMode.name}; procesador actual: ${active.name}. " +
                "La configuración no es evidencia de efecto aplicado al audio.",
                style = MaterialTheme.typography.bodySmall, color = mutedColor)
        }
        feedback?.let { message ->
            Text(message, style = MaterialTheme.typography.bodySmall, color = bodyColor)
        }
    }
}
