package org.michimusic.mobile.ui.components

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.michimusic.mobile.playback.ControlFeedbackContext
import org.michimusic.mobile.playback.SignalTruthEditorKind
import org.michimusic.mobile.playback.SignalTruthEditorsReadbackCoordinator
import org.michimusic.mobile.playback.UsbMixerTrackEvidence
import org.michimusic.player.PlayerDependencies
import org.michimusic.player.Wave2Tier2UiControls
import org.michimusic.player.UsbMixerReadbackFence
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import org.michimusic.mobile.playback.usbMixerControlAvailability
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.UsbDacManager

/** Configures only the Android default USB mixer preference, not DAC firmware. */
@Composable
fun UsbDacMixerControls(
    manager: UsbDacManager,
    routeStatus: AudioRouteStatus,
    modifier: Modifier = Modifier,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mixer by manager.mixerState.collectAsStateWithLifecycle()
    val availability = usbMixerControlAvailability(Build.VERSION.SDK_INT, routeStatus, mixer)
    val owner by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val local = owner.isLocal && owner.endpointId == "local_phone"
    val coordinator = remember(manager) { SignalTruthEditorsReadbackCoordinator() }
    val kind = SignalTruthEditorKind.USB_MIXER_OR_TIER2
    val scope = rememberCoroutineScope()
    var pending by remember(manager) { mutableStateOf(false) }
    var label by remember(manager, owner.revision) { mutableStateOf("") }
    val tier2Route = (routeStatus as? AudioRouteStatus.Confirmed)?.device?.androidDeviceId
    val uiOccurrence by PlayerDependencies.playbackEvidenceOccurrence.collectAsStateWithLifecycle()
    var tier2Profiles by remember(manager, owner.revision, routeStatus, uiOccurrence) { mutableStateOf<Pair<List<org.michimusic.player.wave2.Tier2MixerProfileSpec>, Long>?>(null) }
    var tier2Qualification by remember(manager, owner.revision, routeStatus, uiOccurrence) {
        mutableStateOf<Wave2Tier2UiControls.QualificationOffer?>(null)
    }
    var tier2Loading by remember(manager, owner.revision, tier2Route) { mutableStateOf(false) }
    var tier2Snapshot by remember(manager) { mutableStateOf(Wave2Tier2UiControls.Snapshot(Wave2Tier2UiControls.Status.UNAVAILABLE)) }
    val tier2Status = tier2Snapshot.status
    var tier2Inspection by remember(manager, owner.revision, routeStatus, uiOccurrence) { mutableStateOf<Wave2Tier2UiControls.Inspection?>(null) }
    var tier2Offer by remember(manager, owner.revision, routeStatus, uiOccurrence) { mutableStateOf<Wave2Tier2UiControls.Offer?>(null) }
    var tier2ActionPending by remember { mutableStateOf(false) }
    var tier2Message by remember(manager, owner.revision, routeStatus, uiOccurrence) { mutableStateOf("") }
    val tier2BlocksMixer = tier2ActionPending || tier2Snapshot.qualificationBlocked || tier2Status in setOf(Wave2Tier2UiControls.Status.PREPARING,
        Wave2Tier2UiControls.Status.HAL_CONFIRMED, Wave2Tier2UiControls.Status.REVOKED)
    LaunchedEffect(manager, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { tier2Snapshot = Wave2Tier2UiControls.snapshot(); delay(500L) }
        }
    }
    LaunchedEffect(tier2Qualification, tier2Offer, tier2Inspection, lifecycle) {
        // Refresh the dialog availability even if no playback state changes.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (tier2Qualification != null || tier2Offer != null || tier2Inspection != null) {
                if (tier2Qualification?.isFresh() == false || tier2Offer?.isFresh() == false) {
                    tier2Qualification = null; tier2Offer = null
                    tier2Message = "Confirmación caducada. Consulta de nuevo."
                }
                if (tier2Inspection?.offers?.let { it.isNotEmpty() && it.none { offer -> offer.isFresh() } } == true)
                    tier2Inspection = null
                delay(500L)
            }
        }
    }
    var proof by remember(manager, owner.revision) {
        mutableStateOf<Triple<UsbMixerReadbackFence.Ticket, ControlFeedbackContext, Long>?>(null)
    }
    fun context(): ControlFeedbackContext {
        val liveOwner = PlayerDependencies.outputAuthority.value
        val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
        return ControlFeedbackContext(liveOwner.isLocal && liveOwner.endpointId == "local_phone" &&
            occurrence.isBound && manager.routeStatus.value is AudioRouteStatus.Confirmed &&
            PlayerDependencies.usbDacManager === manager, liveOwner.revision, occurrence.sessionId,
            occurrence.mediaEpoch, manager.manualStallRouteGeneration)
    }
    fun submit(rate: Int?) {
        if (pending || tier2BlocksMixer || !local || !availability.editable) return
        val captured = context()
        val dev = (manager.routeStatus.value as? AudioRouteStatus.Confirmed)?.device ?: return
        if (PlayerDependencies.usbDacManager !== manager) { label = "Gestor de salida no vigente."; return }
        val generation = PlayerDependencies.signalTruthTracker?.observation?.value?.audioTrackGeneration ?: 0L
        val request = UsbMixerReadbackFence.Context(captured.ownerRevision, captured.routeGeneration, dev.androidDeviceId)
        pending = true; proof = null; label = "Confirmando preferencia en Android…"
        scope.launch {
            try {
                val ticket = withContext(Dispatchers.IO) { manager.requestMixerRateWithReadback(rate, request) }
                if (ticket != null && context() == captured) {
                    if (captured.isLocalPhoneOwner) proof = Triple(ticket, captured, generation)
                    else label = "Preferencia HAL confirmada; no hay ocurrencia PCM verificable."
                } else label = "Preferencia no confirmada en el contexto actual."
            } finally { pending = false }
        }
    }
    LaunchedEffect(proof, owner, manager, lifecycle) {
        val (ticket, captured, generation) = proof ?: return@LaunchedEffect
        coordinator.recordCommittedWrite(kind, captured, ticket.revision, generation,
            ticket.profile?.sampleRate) ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        try {
        while (true) {
            if (context() != captured) { coordinator.clearEditor(kind); proof = null; label = ""; break }
            val confirmed = withContext(Dispatchers.IO) { manager.isMixerReadbackCurrent(ticket) }
            val live = context()
            if (live != captured) { coordinator.clearEditor(kind); proof = null; label = ""; break }
            if (!confirmed) { coordinator.clearEditor(kind); proof = null; label = "Preferencia HAL revocada o no verificable."; break }
            val observation = PlayerDependencies.signalTruthTracker?.observation?.value
            val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
            val evidence = UsbMixerTrackEvidence.project(observation, occurrence,
                android.os.SystemClock.elapsedRealtime(), confirmed)
            label = coordinator.projectForEditor(kind, live, evidence).statusLabel
            delay(1000L)
        }
        } finally {
            label = ""
        }
        }
    }
    AeroSurface(role = AeroSurfaceRole.Content, finish = AeroFinish.Plain,
        modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("DAC USB · mezclador Android", style = MaterialTheme.typography.titleMedium)
            Text(availability.explanation, style = MaterialTheme.typography.bodySmall)
            Text("Última preferencia solicitada: " +
                (mixer.requestedRate?.let { sampleRateLabel(it) } ?: "Automático"),
                style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(
                onClick = { submit(null) },
                enabled = availability.editable && local && !pending && !tier2BlocksMixer,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Usar selección automática de Android") }
            mixer.supportedRates.forEach { rate ->
                OutlinedButton(
                    onClick = { submit(rate) },
                    enabled = availability.editable && local && !pending && !tier2BlocksMixer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Solicitar " + (sampleRateLabel(rate) ?: "$rate Hz") +
                        if (mixer.requestedRate == rate) " · solicitado" else "")
                }
            }
            if (mixer.message.isNotBlank()) {
                Text(mixer.message, style = MaterialTheme.typography.bodySmall)
            }
            if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.bodySmall)
            if (tier2Snapshot.qualificationBlocked) {
                Text(if (tier2Snapshot.qualificationCleanupPending) "Limpieza HAL pendiente: reproducción bloqueada."
                    else "Reserva HAL en curso o perteneciente a otra sesión; salida bloqueada.",
                    style = MaterialTheme.typography.bodySmall)
                if (tier2Snapshot.qualificationCleanupPending) {
                    OutlinedButton(enabled = local && !pending && !tier2ActionPending, onClick = {
                        tier2ActionPending = true
                        scope.launch {
                            try {
                                val recovered = Wave2Tier2UiControls.recoverQualification(manager)
                                tier2Message = if (recovered) "Limpieza y reserva verificadas. Pulsa Play por separado."
                                    else "No se pudo verificar la limpieza y la reserva originales. Salida bloqueada."
                                tier2Snapshot = Wave2Tier2UiControls.snapshot()
                            } finally { tier2ActionPending = false }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Reintentar limpieza HAL (sin audio)") }
                }
            }
            OutlinedButton(enabled = availability.editable && local && !tier2Loading && !tier2BlocksMixer && tier2Route != null,
                onClick = {
                    val captured = context()
                    tier2Loading = true
                    scope.launch {
                        try {
                            val profiles = withContext(Dispatchers.IO) { manager.inspectTier2Profiles() }
                            if (context() == captured) tier2Profiles = profiles to captured.routeGeneration
                        } finally { tier2Loading = false }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Consultar capacidades Tier 2 (sin activar)") }
            tier2Profiles?.let { (profiles, queriedGeneration) ->
                Text(if (profiles.isEmpty()) "Sin perfiles Tier 2 verificables en este contexto"
                    else "Perfiles HAL anunciados (no activos):", style = MaterialTheme.typography.bodySmall)
                profiles.take(24).forEach { profile ->
                    Text("${profile.sampleRateHz} Hz · PCM${when (profile.encoding) { 2 -> 16; 21 -> 24; 22 -> 32; else -> 0 }} · máscara ${profile.channelMask}", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(enabled = local && !pending && !tier2BlocksMixer && !tier2Loading && tier2Route != null &&
                        manager.manualStallRouteGeneration == queriedGeneration,
                        onClick = {
                            val id = tier2Route
                            if (id != null) tier2Qualification = Wave2Tier2UiControls.offerQualification(manager, profile, queriedGeneration, id)
                            if (tier2Qualification == null) tier2Message = "Ruta u ocurrencia no vigente. Consulta de nuevo."
                        },
                        modifier = Modifier.fillMaxWidth()) { Text("Comprobar transacción HAL sin audio") }
                }
                if (profiles.size > 24) Text("${profiles.size - 24} perfiles adicionales")
            }
            tier2Qualification?.let { offer ->
                val profile = offer.profile
                AlertDialog(onDismissRequest = { tier2Qualification = null },
                    title = { Text("Comprobación HAL sin reproducción") },
                    text = { Text("${profile.sampleRateHz} Hz. Se detendrá la reproducción y se solicitará y retirará la preferencia HAL. No se abrirá AudioTrack ni se autorizará BIT_PERFECT para escuchar. Usa la salida sin auriculares ni altavoces conectados durante esta comprobación. Se requiere Play manual después de una limpieza verificada.") },
                    dismissButton = { TextButton(onClick = { tier2Qualification = null }) { Text("Cancelar") } },
                    confirmButton = { TextButton(enabled = offer.isFresh() && !pending && !tier2BlocksMixer && local,
                        onClick = {
                            tier2Qualification = null; tier2ActionPending = true; tier2Message = ""
                            scope.launch {
                                try {
                                    val result = Wave2Tier2UiControls.qualifyHal(offer)
                                    tier2Snapshot = Wave2Tier2UiControls.snapshot()
                                    tier2Message = when (result) {
                                        org.michimusic.player.wave2.Tier2HalQualification.READBACK_AND_CLEAR_CONFIRMED -> "Transacción HAL confirmada y retirada. Sin AudioOutput; no certifica DAC ni autoriza Tier 2."
                                        org.michimusic.player.wave2.Tier2HalQualification.CLEANUP_UNCERTAIN -> "Limpieza HAL incierta. Salida bloqueada; no reanudar."
                                        org.michimusic.player.wave2.Tier2HalQualification.REJECTED -> "Comprobación rechazada o contexto cambiado. No se autoriza Tier 2."
                                    }
                                } finally { tier2ActionPending = false }
                            }
                        }) { Text("Detener y comprobar") } })
            }
            Text("Tier 2 · control exclusivo", style = MaterialTheme.typography.titleSmall)
            Text(when (tier2Status) {
                Wave2Tier2UiControls.Status.UNAVAILABLE -> "Diagnóstico HAL disponible sin instrumento. Reproducción BIT_PERFECT aún restringida a laboratorio autorizado."
                Wave2Tier2UiControls.Status.IDLE -> "Sin autorización exclusiva."
                Wave2Tier2UiControls.Status.PREPARING -> "Deteniendo y comprobando la salida…"
                Wave2Tier2UiControls.Status.HAL_CONFIRMED -> "Preferencia HAL confirmada. No certifica audio físico. Pulsa Play por separado."
                Wave2Tier2UiControls.Status.REVOKED -> "Autorización revocada. Requiere una sesión nueva; sin fallback automático."
            }, style = MaterialTheme.typography.bodySmall)
            Text("El consentimiento no sustituye la medición independiente de atenuación. No subas el volumen para habilitar este modo.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = local && availability.editable && !pending && !tier2BlocksMixer &&
                tier2Status == Wave2Tier2UiControls.Status.IDLE && !tier2Loading,
                onClick = {
                    tier2ActionPending = true; tier2Message = ""; tier2Offer = null
                    val captured = context()
                    scope.launch {
                        try {
                            val inspected = Wave2Tier2UiControls.inspect()
                            if (context() == captured) tier2Inspection = inspected
                        } finally { tier2ActionPending = false }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Comprobar requisitos de activación") }
            tier2Inspection?.let { inspection ->
                Text(inspection.explanation, style = MaterialTheme.typography.bodySmall)
                inspection.offers.take(24).forEach { offer ->
                    OutlinedButton(enabled = local && !pending && !tier2BlocksMixer && offer.isFresh(),
                        onClick = { tier2Offer = offer }, modifier = Modifier.fillMaxWidth()) {
                        Text("Preparar ${offer.profile.sampleRateHz} Hz · PCM${when (offer.profile.encoding) { 2 -> 16; 21 -> 24; 22 -> 32; else -> "?" }} · ${if (offer.profile.channelMask == 4) "mono" else "estéreo"}")
                    }
                }
            }
            if (tier2Status == Wave2Tier2UiControls.Status.PREPARING ||
                tier2Status == Wave2Tier2UiControls.Status.HAL_CONFIRMED) {
                OutlinedButton(onClick = {
                    val expected = tier2Snapshot.offer
                    scope.launch {
                    if (expected != null) Wave2Tier2UiControls.revoke(expected)
                    tier2Inspection = null; tier2Offer = null
                    tier2Snapshot = Wave2Tier2UiControls.snapshot()
                } }, modifier = Modifier.fillMaxWidth()) { Text("Revocar Tier 2 y detener audio") }
            }
            if (tier2Message.isNotBlank()) Text(tier2Message, style = MaterialTheme.typography.bodySmall)
            tier2Offer?.let { offer ->
                AlertDialog(onDismissRequest = { tier2Offer = null },
                    title = { Text("Confirmar preparación Tier 2") },
                    text = { Text("Perfil: ${offer.profile.sampleRateHz} Hz · PCM${when (offer.profile.encoding) { 2 -> 16; 21 -> 24; 22 -> 32; else -> "?" }}. Se detendrá la reproducción y se verificará la atenuación hardware. No se iniciará audio automáticamente. Si cambia la ruta o caduca la autorización, se rechazará.") },
                    dismissButton = { TextButton(onClick = { tier2Offer = null }) { Text("Cancelar") } },
                    confirmButton = { TextButton(enabled = offer.isFresh() && local && !pending && !tier2BlocksMixer,
                        onClick = {
                            tier2Offer = null; tier2Inspection = null; tier2ActionPending = true
                            scope.launch {
                                try {
                                    tier2Message = if (Wave2Tier2UiControls.confirm(offer))
                                        "" else "No autorizado. Comprueba los requisitos de nuevo."
                                } finally {
                                    tier2ActionPending = false
                                    tier2Snapshot = Wave2Tier2UiControls.snapshot()
                                }
                            }
                        }) { Text("Confirmar y detener") } })
            }
            Text("La preferencia puede requerir recrear la salida. " +
                "La confirmación de AudioTrack no mide el DAC físico.",
                style = MaterialTheme.typography.bodySmall)
            Text("Volumen HID, ganancia analógica, filtros del chip, DSD/DoP, MQA " +
                "y modo exclusivo requieren soporte/driver verificado del hardware. " +
                "No se exponen como interruptores genéricos.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
