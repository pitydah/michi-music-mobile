package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.michimusic.mobile.playback.HeadphoneQuickEngine
import org.michimusic.mobile.playback.HeadphoneQuickResult
import org.michimusic.mobile.playback.HeadphoneQuickSnapshot
import org.michimusic.mobile.playback.SignalDestination
import org.michimusic.core.models.AudioProcessingMode
import org.michimusic.player.AudioRouteStatus
import org.michimusic.mobile.playback.SignalTruthHeadphoneCoordinator
import org.michimusic.mobile.playback.SignalTruthHeadphoneRoutePolicy
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.playback.SignalTruthLocalAuthorityLease
import org.michimusic.player.PlayerDependencies

/** Presets only. Enabling or binding PEQ to a route stays with Headphone Studio. */
@Composable
internal fun SignalTruthHeadphoneControls(onOpenOutputRoutes: (() -> Unit)? = null) {
    val store = PlayerDependencies.headphoneProfileStore
    val outputAuthority by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val state by (store?.state?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(org.michimusic.player.HeadphoneProfileState())
    })
    val route by (PlayerDependencies.usbDacManager?.routeStatus?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf<AudioRouteStatus>(AudioRouteStatus.NoDevice)
    })
    val mode by (PlayerDependencies.audioModeManager?.currentMode?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(AudioProcessingMode.AUTO)
    })
    val coordinator = remember(store) {
        SignalTruthHeadphoneCoordinator(object : HeadphoneQuickEngine {
            override fun snapshot(): HeadphoneQuickSnapshot? = store?.state?.value?.let {
                HeadphoneQuickSnapshot(it.preset, it.enabled, it.legacyBandsTruncated, it.bands.size)
            }
            override fun selectPreset(preset: String): Boolean {
                val target = store ?: return false
                target.selectPreset(preset)
                return target.state.value.preset == preset
            }
            override fun disableProfile(): Boolean {
                val target = store ?: return false
                target.enable(false)
                return !target.state.value.enabled
            }
            override fun enableForRoute(deviceId: Int, observedAtMs: Long): Boolean {
                val target = store ?: return false
                target.selectRoute(deviceId, observedAtMs)
                return target.state.value.let {
                    it.enabled && it.selectedRouteId == deviceId && it.selectedObservedAtMs == observedAtMs
                }
            }
        }, currentRoute = { PlayerDependencies.usbDacManager?.routeStatus?.value },
        hasLocalAuthority = { PlayerDependencies.outputAuthority.value.let {
            it.isLocal && it.endpointId == "local_phone"
        } }, authorityLease = { PlayerDependencies.outputAuthority.value.let {
                SignalTruthLocalAuthorityLease(it.endpointId, it.isLocal, it.revision)
            } })
    }
    var feedback by remember { mutableStateOf<HeadphoneQuickResult?>(null) }
    val enabled = store != null && outputAuthority.isLocal && outputAuthority.endpointId == "local_phone"
    val snapshot = HeadphoneQuickSnapshot(
        state.preset, state.enabled, state.legacyBandsTruncated, state.bands.size)
    val confirmed = route as? AudioRouteStatus.Confirmed
    val genericUsbDac = SignalTruthHeadphoneRoutePolicy.requiresGenericUsbConsent(route)
    // Explicit consent expires on every route observation or output authority change.
    var genericUsbConsent by remember(confirmed?.device?.androidDeviceId,
        confirmed?.observedAtMs, outputAuthority.revision) { mutableStateOf(false) }
    val eligibleRoute = SignalTruthHeadphoneRoutePolicy.eligible(
        route, AudioProcessingMode.DSP, snapshot, genericUsbConsent)
    val eligible = eligibleRoute && mode == AudioProcessingMode.DSP
    val boundToCurrentRoute = state.enabled && confirmed != null &&
        state.selectedRouteId == confirmed.device.androidDeviceId &&
        state.selectedObservedAtMs == confirmed.observedAtMs
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Perfil de auriculares", style = MaterialTheme.typography.titleSmall)
        Text("${state.headphoneName} · ${if (boundToCurrentRoute) "Vinculado a la ruta actual; PCM pendiente" else
            if (state.enabled) "Configurado, pero esta salida necesita confirmación" else "Desactivado"}",
            style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
        Text("Seleccionar un preset no activa auriculares, ni certifica PEQ aplicado.",
            style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
        SignalTruthPeqReadbackStatus(state, route, mode)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Checkbox(checked = state.transientProtectionEnabled, enabled = enabled && !state.legacyBandsTruncated,
                onCheckedChange = { value ->
                    val live = PlayerDependencies.outputAuthority.value
                    if (live == outputAuthority && live.isLocal && live.endpointId == "local_phone" &&
                        PlayerDependencies.headphoneProfileStore === store) store?.setTransientProtection(value)
                })
            Text("Reserva PEQ de picos transitorios (opt-in). Puede reducir notablemente el nivel; no protege SRC ni DAC.",
                style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
        }
        SignalTruthSrcControls(state, mode, enabled && !state.legacyBandsTruncated) { rate ->
            val live = PlayerDependencies.outputAuthority.value
            if (live == outputAuthority && live.isLocal && live.endpointId == "local_phone" &&
                PlayerDependencies.headphoneProfileStore === store) store?.setSrcTargetHz(rate)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Checkbox(checked = state.tpdfEnabled, enabled = enabled && !state.legacyBandsTruncated,
                onCheckedChange = { value ->
                    val live = PlayerDependencies.outputAuthority.value
                    if (live == outputAuthority && live.isLocal && live.endpointId == "local_phone" &&
                        PlayerDependencies.headphoneProfileStore === store) store?.setTpdfEnabled(value)
                })
            Text("TPDF al cuantizar PCM local 16/24 bits procesado. Preferencia; no prueba de PCM ni DAC.",
                style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Checkbox(checked = state.crossfeedEnabled, enabled = enabled && !state.legacyBandsTruncated,
                onCheckedChange = { value ->
                    val live = PlayerDependencies.outputAuthority.value
                    if (live == outputAuthority && live.isLocal && live.endpointId == "local_phone" &&
                        PlayerDependencies.headphoneProfileStore === store) store?.setCrossfeedEnabled(value)
                })
            Text("Crossfeed estéreo local. Preferencia separada del PEQ; no se aplica en Michi Stream ni certifica PCM.",
                style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
        }
        Text("Intensidad Crossfeed: ${(state.crossfeedAmount * 100f).toInt()} %",
            style = MaterialTheme.typography.bodySmall, color = PureWhite)
        MichiFineSlider(
            value = state.crossfeedAmount,
            valueRange = 0f..0.30f,
            onValueChange = { amount ->
                val live = PlayerDependencies.outputAuthority.value
                if (live == outputAuthority && live.isLocal && live.endpointId == "local_phone" &&
                    PlayerDependencies.headphoneProfileStore === store) {
                    store?.setCrossfeedAmount(amount, persist = false)
                }
            },
            onValueChangeFinished = {
                val live = PlayerDependencies.outputAuthority.value
                if (live == outputAuthority && live.isLocal && live.endpointId == "local_phone" &&
                    PlayerDependencies.headphoneProfileStore === store) store?.persistCurrent()
            },
            enabled = enabled && !state.legacyBandsTruncated,
            modifier = Modifier.testTag("signal_truth_crossfeed_strength"),
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val stacked = signalTruthStackThreeChoices(maxWidth.value, LocalDensity.current.fontScale)
            val presets = listOf("Neutral", "Warm", "Voice")
            @Composable fun Choice(preset: String, modifier: Modifier) {
                OutlinedButton(
                    onClick = { feedback = coordinator.choosePreset(SignalDestination.LOCAL, preset) },
                    enabled = enabled, modifier = modifier.heightIn(min = 48.dp)
                        .semantics { selected = state.preset == preset },
                ) { Text((if (state.preset == preset) "✓ " else "") + preset) }
            }
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { Choice(it, Modifier.fillMaxWidth()) }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { Choice(it, Modifier.weight(1f)) }
                }
            }
        }
        if (!boundToCurrentRoute) {
            if (genericUsbDac) {
                Row(modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Checkbox(checked = genericUsbConsent,
                        onCheckedChange = { genericUsbConsent = it },
                        enabled = enabled && mode == AudioProcessingMode.DSP,
                        modifier = Modifier.semantics {
                            contentDescription = "Confirmo que conecté mis auriculares a la salida del DAC USB"
                        })
                    Text("Confirmo que mis auriculares están conectados al DAC USB. " +
                        "Android solo identifica el DAC; no comprueba su salida analógica.",
                        style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
                }
            }
            OutlinedButton(
                onClick = { feedback = coordinator.enableOnObservedRoute(
                    SignalDestination.LOCAL, mode, genericUsbConsent,
                    consentedRoute = if (genericUsbConsent) confirmed else null,
                    consentedAuthorityRevision = if (genericUsbConsent) outputAuthority.revision else null) },
                enabled = enabled && eligible,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(if (state.enabled) "Vincular perfil a la salida actual"
                else if (genericUsbDac) "Activar perfil en este DAC USB"
                else "Activar perfil en estos auriculares") }
            if (!eligibleRoute && !genericUsbDac && onOpenOutputRoutes != null) {
                OutlinedButton(onClick = onOpenOutputRoutes,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Seleccionar salida de auriculares")
                }
            }
            if (route !is AudioRouteStatus.Confirmed) {
                Text("Para activar: conecta los auriculares, selecciónalos como salida " +
                    "y comienza a reproducir hasta confirmar la ruta.",
                    style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
            } else if (mode != AudioProcessingMode.DSP) {
                Text("Para aplicar el perfil, cambia el modo de procesamiento a DSP.",
                    style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
            } else if (genericUsbDac && !genericUsbConsent) {
                Text("Para esta salida USB genérica hace falta tu confirmación explícita.",
                    style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
            } else if (!eligible) {
                Text("Esta salida no es compatible con PEQ de auriculares, o el perfil está incompleto.",
                    style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
            }
        }
        if (state.enabled) OutlinedButton(
            enabled = enabled, onClick = { feedback = coordinator.disable(SignalDestination.LOCAL) },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text("Desactivar PEQ") }
        if (state.legacyBandsTruncated) Text("Perfil antiguo incompleto; elige uno nuevo para recuperar seis filtros.",
            style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant)
        feedback?.let { Text(it.message, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariant) }
    }
}
