package org.michimusic.mobile.ui.screens

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.michimusic.mobile.ui.components.GlassCard
import org.michimusic.mobile.ui.components.AeroSurface
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.components.audioRouteEvidence
import org.michimusic.mobile.ui.components.isObservedOutputInUse
import org.michimusic.mobile.ui.components.usbDacRouteLabel
import org.michimusic.mobile.ui.components.STREAM_PROVISIONING_GUIDANCE
import org.michimusic.mobile.ui.components.sampleRateLabel
import org.michimusic.mobile.ui.motion.AeroObservedText
import org.michimusic.mobile.ui.components.UsbDacMixerControls
import org.michimusic.mobile.ui.motion.AeroObservedRouteIcon
import org.michimusic.mobile.ui.motion.AeroRouteCertaintyLabel
import org.michimusic.player.AudioRouteStatus
import org.michimusic.mobile.ui.components.PremiumScreen
import org.michimusic.mobile.ui.theme.AccentCoral
import org.michimusic.mobile.ui.theme.TextPrimary
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.AeroGraphiteRaised

private sealed class AudioRoute {
    data object InternalSpeaker : AudioRoute()
    data object UsbDac : AudioRoute()
    data object UsbHeadset : AudioRoute()
    data class Bluetooth(val codec: String = "") : AudioRoute()
    data object Unknown : AudioRoute()
}

@Composable
fun AudioRouteScreen(
    onBack: (() -> Unit)? = null,
    onNavigateToDevices: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    } ?: return
    val usbDacManager: org.michimusic.player.UsbDacManager? = runCatching {
        org.koin.compose.koinInject<org.michimusic.player.UsbDacManager>()
    }.getOrNull()
    val routeStatus by (usbDacManager?.routeStatus?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(org.michimusic.player.AudioRouteStatus.NoDevice)
    })
    val dacInfo by (usbDacManager?.dacState?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(org.michimusic.player.UsbDacInfo())
    })

    val outputDevices by (usbDacManager?.outputDevices?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(emptyList())
    })
    val selectedUsbId by (usbDacManager?.selectedDeviceId?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf<Int?>(null)
    })
    val recoveryState by (usbDacManager?.recoveryStateFlow?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(org.michimusic.player.UsbDacManager.UsbRecoveryUiState())
    })

    var pendingUsbConfirmation by remember { mutableStateOf<UsbPhysicalDescriptor?>(null) }
    val routeSession: org.michimusic.mobile.playback.PlaybackSessionManager? = runCatching {
        org.koin.compose.koinInject<org.michimusic.mobile.playback.PlaybackSessionManager>()
    }.getOrNull()
    val routeSessionState by (routeSession?.sessionState?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(org.michimusic.mobile.playback.PlaybackSessionState())
    })
    var outputAttempt by remember { mutableStateOf<org.michimusic.mobile.ui.components.UI9PhysicalRouteAttempt?>(null) }
    var outputNotice by remember { mutableStateOf<String?>(null) }
    val admitOutput = org.michimusic.mobile.ui.components.rememberUI9OutcomeAdmission()
    fun requestOutput(id: Int) {
        val manager = usbDacManager ?: return
        if (manager.isRecoveryRequired || recoveryState.isRecoveryRequired) {
            val staged = manager.selectRecoveryDestinationWhilePaused(id)
            outputNotice = if (staged) {
                "Destino listo: pulsa Continuar para reanudar"
            } else {
                "Esta salida ya no está disponible"
            }
            return
        }
        outputAttempt?.finish?.invoke(null)
        val attempt = org.michimusic.mobile.ui.components.UI9PhysicalRouteAttempt(id, manager.routeStatus.value,
            routeSession?.currentSessionEpoch, System.currentTimeMillis(), admitOutput())
        outputAttempt = attempt
        outputNotice = "Salida solicitada; esperando observación de Android"
        try { manager.selectDevice(id) }
        catch (error: kotlinx.coroutines.CancellationException) { throw error }
        catch (_: Exception) {
            if (outputAttempt === attempt) { outputAttempt = null; outputNotice = "Cambio de salida no verificado"; attempt.finish(null) }
        }
    }
    androidx.compose.runtime.LaunchedEffect(outputAttempt, selectedUsbId, routeStatus,
        routeSessionState.activeEndpoint.id, routeSessionState.isRemoteActive) {
        val attempt = outputAttempt ?: return@LaunchedEffect
        val result = org.michimusic.mobile.ui.components.ui9PhysicalRouteResult(attempt, selectedUsbId,
            routeStatus, routeSession != null && routeSessionState.activeEndpoint.isLocal && !routeSessionState.isRemoteActive,
            routeSession?.currentSessionEpoch) ?: return@LaunchedEffect
        if (outputAttempt === attempt) {
            outputAttempt = null
            outputNotice = result.message
            val live = routeSession?.sessionState?.value
            val current = usbDacManager?.routeStatus?.value == routeStatus &&
                usbDacManager?.selectedDeviceId?.value == selectedUsbId && routeSession?.currentSessionEpoch == attempt.epoch &&
                live?.activeEndpoint?.isLocal == true && !live.isRemoteActive
            attempt.finish(if (current) result.feedback else null)
        }
    }
    androidx.compose.runtime.LaunchedEffect(outputAttempt) {
        val attempt = outputAttempt ?: return@LaunchedEffect
        kotlinx.coroutines.delay(5000L)
        if (outputAttempt === attempt) {
            outputAttempt = null
            outputNotice = "Salida solicitada; enrutamiento todavía no verificado"
            attempt.finish(null)
        }
    }
    // UI-only disclosure: never persists route preferences or changes playback.
    var showTechnicalSpecs by rememberSaveable { mutableStateOf(false) }
    var systemDevices by remember {
        mutableStateOf(audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList())
    }

    DisposableEffect(audioManager) {
        val callback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                systemDevices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                systemDevices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            }
        }
        audioManager.registerAudioDeviceCallback(callback, android.os.Handler(android.os.Looper.getMainLooper()))
        onDispose {
            audioManager.unregisterAudioDeviceCallback(callback)
        }
    }

    val evidence = remember(routeStatus) { audioRouteEvidence(routeStatus) }
    // A device being present is not proof of an effective route. Only tracked
    // AudioTrack evidence is shown as the effective route in the top card.
    val activeDeviceType = when (val active = routeStatus) {
        is AudioRouteStatus.Confirmed -> active.device.androidType
        is AudioRouteStatus.RoutedElsewhere -> active.actual.androidType
        else -> null
    }
    val route = routeFromConfirmedType(activeDeviceType)

    PremiumScreen {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(MichiSpacing.screenHorizontal)
                .verticalScroll(rememberScrollState()),
        ) {
            if (onBack != null) {
                TextButton(
                    onClick = onBack,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("audio_route_back"),
                ) { Text("Volver") }
            }
            Text(text = "SIGNAL TRUTH", style = MichiTypography.screenEyebrowTechnical)
            Text(
                text = "Ruta de audio",
                style = MichiTypography.screenTitle,
                color = TextPrimary,
            )
            outputNotice?.let { notice ->
                Text(notice, style = MaterialTheme.typography.bodySmall, color = TextSecondary,
                    modifier = org.michimusic.mobile.ui.components.ui9LiveStatusModifier().testTag("ui9_audio_output_notice"))
            }
            Spacer(Modifier.height(12.dp))
            Text("ESTADO DE LA RUTA", style = MichiTypography.screenEyebrowTechnical,
                modifier = Modifier.testTag("audio_route_truth_heading"))
            Spacer(Modifier.height(8.dp))

            // Observed route receives material emphasis; it is not a bit-perfect claim.
            AeroSurface(role = AeroSurfaceRole.Raised, finish = AeroFinish.Anodized,
                modifier = Modifier.fillMaxWidth().testTag("audio_route_truth_card")) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(AeroGraphiteRaised),
                        contentAlignment = Alignment.Center,
                    ) {
                        AeroObservedRouteIcon(
                            observationKey = evidence.headline + evidence.deviceLabel,
                            icon = routeIcon(route),
                            tint = org.michimusic.mobile.ui.theme.PrimaryPinkContainer,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        AeroObservedText(
                            value = evidence.headline,
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                        )
                        Spacer(Modifier.height(4.dp))
                        AeroObservedText(
                            value = evidence.deviceLabel,
                            style = MaterialTheme.typography.bodyLarge,
                            color = org.michimusic.mobile.ui.theme.OnSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                        )
                        AeroObservedText(
                            value = evidence.explanation,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                            maxLines = 4,
                        )
                        AeroRouteCertaintyLabel(
                            status = routeStatus,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            // A saved preference belongs below the observed output, never above it.
            val preferredPresence = preferredPhysicalUsbPresence(
                selectedUsbId,
                systemDevices.associate { it.id to it.type },
                outputDevices.filter { it.isUsbDac || it.isUsbHeadset }.map { it.id }.toSet(),
            ) { type -> type in setOf(AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_USB_HEADSET) }
            preferredUsbGuidance(preferredPresence)?.let { guidance ->
                Text(guidance, style = MaterialTheme.typography.bodySmall,
                    color = if (preferredPresence == PreferredUsbPresence.DISCONNECTED)
                        org.michimusic.mobile.ui.theme.PrimaryPinkContainer else TextSecondary,
                    modifier = Modifier.testTag("audio_route_preferred_usb_status"))
            }
            if (selectedUsbId != null && usbDacManager != null && !recoveryState.isRecoveryRequired) {
                TextButton(
                    onClick = { usbDacManager.clearDeviceSelection() },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("audio_route_automatic"),
                ) { Text("Volver a ruta automática") }
                Text("Esto cambia una preferencia; la ruta efectiva debe verificarse otra vez.",
                    style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }

            // Real Android 14+ mixer controls are confined to a confirmed USB
            // AudioTrack route; the UI cannot certify physical DAC delivery.
            usbDacManager?.let { manager ->
                UsbDacMixerControls(manager = manager, routeStatus = routeStatus)
                Spacer(Modifier.height(16.dp))
            }

            val eligibleSystemDevices = remember(systemDevices) {
                systemDevices.filter {
                    org.michimusic.mobile.playback.AeroAudioOutputPresentation.isEligibleMediaRoute(it.type)
                }
            }
            val internalSystemDevices = remember(systemDevices) {
                systemDevices.filterNot {
                    org.michimusic.mobile.playback.AeroAudioOutputPresentation.isEligibleMediaRoute(it.type)
                }
            }
            Text("SALIDAS DE AUDIO (${eligibleSystemDevices.size})",
                style = MichiTypography.screenEyebrowTechnical,
                modifier = Modifier.testTag("audio_route_inventory_heading"))
            Text("Detectada no significa en uso; solo AudioTrack confirma una ruta.",
                style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            TextButton(
                onClick = { showTechnicalSpecs = !showTechnicalSpecs },
                modifier = Modifier.heightIn(min = 48.dp).testTag("audio_route_toggle_specs"),
            ) { Text(if (showTechnicalSpecs) "Ocultar especificaciones" else "Ver especificaciones") }
            if (eligibleSystemDevices.isEmpty()) {
                Text("No hay una salida disponible. Conecta un dispositivo o revisa la conexión.", color = TextSecondary,
                    modifier = Modifier.testTag("audio_route_inventory_empty"))
            }
            Spacer(Modifier.height(8.dp))

            eligibleSystemDevices.forEach { device ->
                val usbType = device.type in setOf(AudioDeviceInfo.TYPE_USB_DEVICE,
                    AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_USB_HEADSET)
                val canSelect = canRequestPhysicalUsbOutput(
                    deviceId = device.id,
                    isUsbType = usbType,
                    managerPresent = usbDacManager != null,
                    physicalOutputIds = systemDevices.map { it.id }.toSet(),
                    managedUsbOutputIds = outputDevices.filter { it.isUsbDac || it.isUsbHeadset }
                        .map { it.id }.toSet(),
                )
                val observedHere = isObservedOutputInUse(routeStatus, device.id)
                // A mismatch still has a requested device, but not an observed route.
                val requestedHere = when (val state = routeStatus) {
                    is AudioRouteStatus.Requested -> state.device.androidDeviceId == device.id
                    is AudioRouteStatus.RoutedElsewhere -> state.requested.androidDeviceId == device.id
                    else -> false
                }
                val deviceName = device.productName?.toString().takeIf { !it.isNullOrBlank() } ?: "Salida disponible"
                val typeName = when (device.type) {
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Altavoz integrado"
                    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Auricular telefónico integrado"
                    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Auriculares con cable (con micro)"
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Auriculares con cable (estéreo)"
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
                    AudioDeviceInfo.TYPE_USB_DEVICE -> "Dispositivo USB (DAC / Interfaz)"
                    AudioDeviceInfo.TYPE_USB_HEADSET -> "Auriculares USB"
                    AudioDeviceInfo.TYPE_USB_ACCESSORY -> "Accesorio USB Audio"
                    AudioDeviceInfo.TYPE_DOCK -> "Base / Dock de audio"
                    else -> "Tipo ${device.type}"
                }
                // Only a real USB output can request a preferred route. Bluetooth and
                // speakers remain informational. A request is never labelled confirmed.
                AeroSurface(
                    role = AeroSurfaceRole.Content,
                    finish = if (observedHere) AeroFinish.Satin else AeroFinish.Plain,
                    modifier = Modifier.fillMaxWidth().testTag("audio_route_output_${device.id}"),
                    onClick = if (canSelect) ({
                        // Recheck BOTH device inventories at tap time: hot-plug events can
                        // invalidate the composition's cached list before the next frame.
                        val liveDevices = runCatching {
                            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
                        }.getOrDefault(emptyList())
                        val liveTypes = liveDevices.associate { it.id to it.type }
                        val displayed = UsbPhysicalDescriptor(
                            device.id, device.type, device.address.orEmpty(),
                            device.productName?.toString().orEmpty(),
                        )
                        val live = liveDevices.firstOrNull { it.id == device.id }?.let {
                            UsbPhysicalDescriptor(it.id, it.type, it.address.orEmpty(),
                                it.productName?.toString().orEmpty())
                        }
                        val managed = usbDacManager?.outputDevices?.value.orEmpty()
                            .filter { it.isUsbDac || it.isUsbHeadset }.map { it.id }.toSet()
                        // Android may recycle a numeric ID after hot unplug.
                        // Never select a different physical type from the displayed row.
                        if (usbDacManager != null && canRequestSamePhysicalUsbOutput(
                                device.id, device.type, liveTypes, managed,
                                isUsbAudioType = { type -> type in setOf(
                                    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY,
                                    AudioDeviceInfo.TYPE_USB_HEADSET) },
                            )) {
                            if (matchingUsbDescriptor(displayed, live)) {
                                if (usbNeedsConfirmation(displayed)) pendingUsbConfirmation = displayed
                                else requestOutput(device.id)
                            }
                        }
                    }) else null,
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text(deviceName, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        Text(typeName, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        if (usbType) Text(usbDacRouteLabel(routeStatus, device.id),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (observedHere) org.michimusic.mobile.ui.theme.PrimaryPinkContainer else TextSecondary)
                        else if (observedHere) Text("EN USO · ruta AudioTrack observada",
                            style = MaterialTheme.typography.labelSmall,
                            color = org.michimusic.mobile.ui.theme.PrimaryPinkContainer)
                        // No duplicate observed/requested sentence beneath its status.
                        compactAudioRouteHint(usbType, canSelect, observedHere, requestedHere,
                            preferredHere = selectedUsbId == device.id)?.let { hint ->
                            Text(hint, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        if (showTechnicalSpecs) {
                            // No announced-rate string building while details are hidden.
                            val sampleRatesStr = if (device.sampleRates.isNotEmpty()) {
                                "Frecuencias anunciadas: " + device.sampleRates.asSequence().distinct().sorted()
                                    .mapNotNull { sampleRateLabel(it) }.take(12).joinToString(", ").ifBlank { "No disponibles" }
                            } else {
                                "Frecuencias: Según mixer de Android"
                            }
                            Text(sampleRatesStr, style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.testTag("audio_route_specs_${device.id}"),
                                color = TextSecondary.copy(alpha = 0.7f))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            if (internalSystemDevices.isNotEmpty()) {
                var showInternalRoutes by rememberSaveable { mutableStateOf(false) }
                TextButton(
                    onClick = { showInternalRoutes = !showInternalRoutes },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("audio_route_toggle_internal"),
                ) {
                    Text(
                        if (showInternalRoutes) "Ocultar rutas internas del sistema (${internalSystemDevices.size})"
                        else "Rutas internas del sistema (${internalSystemDevices.size})",
                        color = TextSecondary,
                    )
                }
                if (showInternalRoutes) {
                    internalSystemDevices.forEach { internal ->
                        val label = internal.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Ruta interna"
                        Text(
                            "$label · tipo ${internal.type} (solo lectura)",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary.copy(alpha = 0.7f),
                            modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            AeroSurface(role = AeroSurfaceRole.Raised, finish = AeroFinish.Satin,
                modifier = Modifier.fillMaxWidth().testTag("audio_route_stream_guidance")) {
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    Text("Michi Music Stream", style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary)
                    Text(STREAM_PROVISIONING_GUIDANCE,
                        style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    Text("Una salida de red se gestiona en Dispositivos, no como DAC USB del teléfono.",
                        style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    if (onNavigateToDevices != null) {
                        TextButton(
                            onClick = onNavigateToDevices,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("audio_route_open_devices"),
                        ) { Text("Abrir Dispositivos") }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // Supplemental theory may be hidden; route certainty never is.
            SettingsDisclosureNote(
                title = "Qué puede confirmar Android",
                detail = "Las tasas anunciadas por un dispositivo no son medidas de la señal física. " +
                    "La aplicación no certifica salida bit-perfect ni la frecuencia que recibe un DAC.",
                testTag = "audio_route_evidence_explanation",
            )
        }
    }

        pendingUsbConfirmation?.let { candidate ->
            AlertDialog(
                onDismissRequest = { pendingUsbConfirmation = null },
                title = { Text("Confirmar salida USB") },
                text = { Text("Android no entrega una dirección estable para esta salida. " +
                    "Verifica el DAC conectado: ${candidate.product.ifBlank { "USB Audio" }}. " +
                    "Esto solicita la preferencia, no confirma la ruta de AudioTrack.") },
                confirmButton = {
                    TextButton(onClick = {
                        val live = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                            .firstOrNull { it.id == candidate.id } }.getOrNull()
                        val liveDesc = live?.let { UsbPhysicalDescriptor(it.id, it.type,
                            it.address.orEmpty(), it.productName?.toString().orEmpty()) }
                        val managed = usbDacManager?.outputDevices?.value.orEmpty()
                            .any { it.id == candidate.id && (it.isUsbDac || it.isUsbHeadset) }
                        if (managed && matchingUsbDescriptor(candidate, liveDesc)) {
                            requestOutput(candidate.id)
                        } else outputNotice = "La salida USB cambió; solicitud no enviada"
                        pendingUsbConfirmation = null
                    }, modifier = Modifier.testTag("audio_route_confirm_usb")) { Text("Solicitar salida") }
                },
                dismissButton = { TextButton(onClick = { pendingUsbConfirmation = null }) {
                    Text("Cancelar")
                } },
            )
        }
}

private fun routeName(route: AudioRoute): String = when (route) {
    is AudioRoute.InternalSpeaker -> "Altavoz / Salida estándar"
    is AudioRoute.UsbDac -> "Dispositivo USB (DAC / Interfaz)"
    is AudioRoute.UsbHeadset -> "Auriculares USB"
    is AudioRoute.Bluetooth -> "Bluetooth (${route.codec})"
    is AudioRoute.Unknown -> "Salida no verificada"
}

private fun routeIcon(route: AudioRoute) = when (route) {
    is AudioRoute.InternalSpeaker -> Icons.Rounded.Speaker
    is AudioRoute.UsbDac -> Icons.Rounded.Usb
    is AudioRoute.UsbHeadset -> Icons.Rounded.Headphones
    is AudioRoute.Bluetooth -> Icons.Rounded.BluetoothAudio
    is AudioRoute.Unknown -> Icons.Rounded.Headphones
}

/** Never infer the active audio route from available system devices. */
private fun routeFromConfirmedType(type: Int?): AudioRoute = when (type) {
    AudioDeviceInfo.TYPE_USB_HEADSET -> AudioRoute.UsbHeadset
    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_ACCESSORY,
    AudioDeviceInfo.TYPE_DOCK -> AudioRoute.UsbDac
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> AudioRoute.Bluetooth("A2DP")
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_WIRED_HEADSET -> AudioRoute.InternalSpeaker
    else -> AudioRoute.Unknown
}
