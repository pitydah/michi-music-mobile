package org.michimusic.mobile.playback

import android.media.AudioDeviceInfo
import android.os.Build
import org.michimusic.player.AudioOutputDevice
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.UsbDacInfo
import org.michimusic.player.UsbMixerState
import java.util.Locale

/**
 * Single pure presentation model for Aero Audio Output Signature (Annex A §§4–5).
 * Shared by AudioRouteDialog, AudioRouteScreen, NowPlaying route pill, and MiniPlayer label.
 *
 * Strictly separates:
 * - host identity vs physical output identity
 * - eligible selectable media routes vs raw diagnostic system routes (e.g. remote-submix)
 * - observed route evidence vs requested/detected/historical/unknown states
 * - API 34+ configurable mixer preferences vs declared DAC rates vs effective readback
 */
enum class AeroRouteKind {
    SPEAKER,
    WIRED_HEADPHONES,
    USB_DAC,
    USB_HEADSET,
    BLUETOOTH_MEDIA,
    HDMI_OR_DOCK,
    INTERNAL_OR_UNSUPPORTED,
}

enum class AeroRouteEvidenceLevel {
    OBSERVED_CURRENT,
    OBSERVED_PAUSED_HISTORICAL,
    REQUESTED_PENDING,
    DETECTED_UNCONFIRMED,
    ROUTED_ELSEWHERE,
    DISCONNECTED_RECOVERY,
    UNAVAILABLE,
}

data class AeroHostIdentity(
    val id: String,
    val name: String,
    val isLocal: Boolean,
    val ownerEpoch: Long,
)

data class AeroOutputOption(
    val stableUiId: String,
    val nativeId: Int,
    val attachGeneration: Long,
    val type: Int,
    val kind: AeroRouteKind,
    val displayName: String,
    val subtitle: String,
    val isEligibleForSelection: Boolean,
    val isObservedActive: Boolean,
    val isRequestedPending: Boolean,
    val isStagedRecoveryTarget: Boolean,
    val declaredRatesHz: List<Int>,
)

data class AeroMixerPresentation(
    val deviceId: Int?,
    val isApi34Supported: Boolean,
    val configurableRatesHz: List<Int>,
    val declaredRatesHz: List<Int>,
    val requestedRateHz: Int?,
    val statusMessage: String,
)

data class AeroRecoveryPresentation(
    val isRecoveryRequired: Boolean,
    val targetDisplayName: String?,
    val headline: String,
    val detail: String,
    val continueLabel: String,
    val canContinue: Boolean,
    val isDestinationRemoved: Boolean = false,
)

data class AeroAudioOutputUiState(
    val host: AeroHostIdentity,
    val evidenceLevel: AeroRouteEvidenceLevel,
    val heroOption: AeroOutputOption?,
    val heroEyebrow: String,
    val heroStatusText: String,
    val showActiveSignatureRail: Boolean,
    val otherEligibleOptions: List<AeroOutputOption>,
    val diagnosticInternalOptions: List<AeroOutputOption>,
    val mixer: AeroMixerPresentation?,
    val recovery: AeroRecoveryPresentation?,
    val compactPillLabel: String,
    val miniPlayerRouteLabel: String,
)

object AeroAudioOutputPresentation {

    fun classifyRouteKind(type: Int): AeroRouteKind = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
        -> AeroRouteKind.SPEAKER
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        -> AeroRouteKind.WIRED_HEADPHONES
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY,
        -> AeroRouteKind.USB_DAC
        AudioDeviceInfo.TYPE_USB_HEADSET -> AeroRouteKind.USB_HEADSET
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_HEARING_AID,
        -> AeroRouteKind.BLUETOOTH_MEDIA
        AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_ARC,
        AudioDeviceInfo.TYPE_HDMI_EARC,
        AudioDeviceInfo.TYPE_DOCK,
        AudioDeviceInfo.TYPE_DOCK_ANALOG,
        -> AeroRouteKind.HDMI_OR_DOCK
        else -> when {
            Build.VERSION.SDK_INT >= 31 &&
                (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER) ->
                AeroRouteKind.BLUETOOTH_MEDIA
            Build.VERSION.SDK_INT >= 33 && type == AudioDeviceInfo.TYPE_BLE_BROADCAST ->
                AeroRouteKind.BLUETOOTH_MEDIA
            else -> AeroRouteKind.INTERNAL_OR_UNSUPPORTED
        }
    }

    fun isEligibleMediaRoute(type: Int): Boolean =
        classifyRouteKind(type) != AeroRouteKind.INTERNAL_OR_UNSUPPORTED

    fun normalizeSortedRates(raw: List<Int>): List<Int> =
        raw.filter { it > 0 }.distinct().sorted()

    fun formatRateKhz(hz: Int): String {
        if (hz <= 0) return "—"
        val khz = hz / 1000.0
        val whole = hz % 1000 == 0
        return if (whole) {
            "${hz / 1000} kHz"
        } else {
            String.format(Locale.forLanguageTag("es-ES"), "%.1f kHz", khz)
        }
    }

    private fun subtitleForKind(kind: AeroRouteKind): String = when (kind) {
        AeroRouteKind.SPEAKER -> "Salida integrada"
        AeroRouteKind.WIRED_HEADPHONES -> "Auriculares con cable"
        AeroRouteKind.USB_DAC -> "DAC USB externo"
        AeroRouteKind.USB_HEADSET -> "Auriculares USB"
        AeroRouteKind.BLUETOOTH_MEDIA -> "Audio Bluetooth"
        AeroRouteKind.HDMI_OR_DOCK -> "Salida digital / dock"
        AeroRouteKind.INTERNAL_OR_UNSUPPORTED -> "Ruta interna del sistema"
    }

    private fun defaultDisplayName(kind: AeroRouteKind, rawName: String): String {
        val trimmed = rawName.trim()
        return when (kind) {
            AeroRouteKind.SPEAKER -> "Altavoz del teléfono"
            AeroRouteKind.USB_DAC -> if (trimmed.isNotBlank()) trimmed else "DAC USB externo"
            AeroRouteKind.USB_HEADSET -> if (trimmed.isNotBlank()) trimmed else "Auriculares USB"
            AeroRouteKind.WIRED_HEADPHONES -> if (trimmed.isNotBlank()) trimmed else "Auriculares con cable"
            AeroRouteKind.BLUETOOTH_MEDIA -> if (trimmed.isNotBlank()) trimmed else "Dispositivo Bluetooth"
            AeroRouteKind.HDMI_OR_DOCK -> if (trimmed.isNotBlank()) trimmed else "Salida digital"
            AeroRouteKind.INTERNAL_OR_UNSUPPORTED -> if (trimmed.isNotBlank()) trimmed else "Ruta interna"
        }
    }

    fun build(
        host: AeroHostIdentity,
        rawDevices: List<AudioOutputDevice>,
        selectedDeviceId: Int?,
        stagedRecoveryDeviceId: Int?,
        routeStatus: AudioRouteStatus,
        dacInfo: UsbDacInfo,
        mixerState: UsbMixerState?,
        isPlaying: Boolean,
        isRecoveryRequired: Boolean,
        attachGeneration: Long,
        sdkInt: Int = Build.VERSION.SDK_INT,
        reducedMotion: Boolean = false,
        recoveryDestinationRemoved: Boolean = false,
    ): AeroAudioOutputUiState {
        if (!host.isLocal) {
            return AeroAudioOutputUiState(
                host = host,
                evidenceLevel = AeroRouteEvidenceLevel.UNAVAILABLE,
                heroOption = null,
                heroEyebrow = "REPRODUCTOR REMOTO",
                heroStatusText = "Reproducción en ${host.name}",
                showActiveSignatureRail = false,
                otherEligibleOptions = emptyList(),
                diagnosticInternalOptions = emptyList(),
                mixer = null,
                recovery = null,
                compactPillLabel = host.name,
                miniPlayerRouteLabel = host.name,
            )
        }

        val observedDeviceId = when (routeStatus) {
            is AudioRouteStatus.Confirmed -> routeStatus.device.androidDeviceId
            is AudioRouteStatus.RoutedElsewhere -> routeStatus.actual.androidDeviceId
            else -> null
        }
        val lastObservedDeviceId = (routeStatus as? AudioRouteStatus.LastObserved)?.device?.androidDeviceId
        val requestedDeviceId = when (routeStatus) {
            is AudioRouteStatus.Requested -> routeStatus.device.androidDeviceId
            is AudioRouteStatus.RoutedElsewhere -> routeStatus.requested.androidDeviceId
            else -> selectedDeviceId
        }

        // Disambiguate duplicate OEM names without merging distinct physical IDs.
        val nameCounts = rawDevices.groupingBy { "${classifyRouteKind(it.type)}|${it.name.trim()}" }.eachCount()
        val seenPerName = mutableMapOf<String, Int>()

        val mapped = rawDevices.map { dev ->
            val kind = classifyRouteKind(dev.type)
            val baseName = defaultDisplayName(kind, dev.name)
            val groupKey = "$kind|${dev.name.trim()}"
            val uniqueName = if ((nameCounts[groupKey] ?: 0) > 1 && kind != AeroRouteKind.SPEAKER) {
                val ordinal = (seenPerName[groupKey] ?: 0) + 1
                seenPerName[groupKey] = ordinal
                "$baseName ($ordinal)"
            } else baseName
            AeroOutputOption(
                stableUiId = "${kind.name.lowercase(Locale.ROOT)}_${dev.id}_g$attachGeneration",
                nativeId = dev.id,
                attachGeneration = attachGeneration,
                type = dev.type,
                kind = kind,
                displayName = uniqueName,
                subtitle = subtitleForKind(kind),
                isEligibleForSelection = kind != AeroRouteKind.INTERNAL_OR_UNSUPPORTED,
                isObservedActive = observedDeviceId == dev.id && isPlaying,
                isRequestedPending = requestedDeviceId == dev.id && observedDeviceId != dev.id && !isRecoveryRequired,
                isStagedRecoveryTarget = isRecoveryRequired && stagedRecoveryDeviceId == dev.id,
                declaredRatesHz = normalizeSortedRates(dev.sampleRates),
            )
        }

        // Keep at most one built-in speaker in the selectable list.
        var speakerIncluded = false
        val eligible = mapped.filter { opt ->
            if (!opt.isEligibleForSelection) return@filter false
            if (opt.kind == AeroRouteKind.SPEAKER) {
                if (speakerIncluded) false else { speakerIncluded = true; true }
            } else true
        }
        val diagnostics = mapped.filter { !it.isEligibleForSelection }

        val heroOption = eligible.firstOrNull { it.nativeId == observedDeviceId }
            ?: eligible.firstOrNull { it.nativeId == lastObservedDeviceId }
            ?: eligible.firstOrNull { it.nativeId == requestedDeviceId }
            ?: eligible.firstOrNull { it.kind == AeroRouteKind.USB_DAC || it.kind == AeroRouteKind.USB_HEADSET }
            ?: eligible.firstOrNull { it.kind == AeroRouteKind.SPEAKER }
            ?: eligible.firstOrNull()

        val otherEligible = eligible.filter { it.nativeId != heroOption?.nativeId }

        val evidenceLevel = when {
            isRecoveryRequired -> AeroRouteEvidenceLevel.DISCONNECTED_RECOVERY
            eligible.isEmpty() -> AeroRouteEvidenceLevel.UNAVAILABLE
            routeStatus is AudioRouteStatus.RoutedElsewhere -> AeroRouteEvidenceLevel.ROUTED_ELSEWHERE
            routeStatus is AudioRouteStatus.Confirmed && isPlaying -> AeroRouteEvidenceLevel.OBSERVED_CURRENT
            routeStatus is AudioRouteStatus.LastObserved || (routeStatus is AudioRouteStatus.Confirmed && !isPlaying) ->
                AeroRouteEvidenceLevel.OBSERVED_PAUSED_HISTORICAL
            routeStatus is AudioRouteStatus.Requested -> AeroRouteEvidenceLevel.REQUESTED_PENDING
            else -> AeroRouteEvidenceLevel.DETECTED_UNCONFIRMED
        }

        val (eyebrow, statusText) = when (evidenceLevel) {
            AeroRouteEvidenceLevel.OBSERVED_CURRENT ->
                "SALIDA ACTUAL" to "Ruta observada por Android"
            AeroRouteEvidenceLevel.OBSERVED_PAUSED_HISTORICAL ->
                "ÚLTIMA SALIDA" to "Última salida observada · reproducción en pausa"
            AeroRouteEvidenceLevel.ROUTED_ELSEWHERE -> {
                val actualName = heroOption?.displayName ?: "otra salida"
                "SALIDA ACTUAL" to "Android usa $actualName; cambio no confirmado"
            }
            AeroRouteEvidenceLevel.REQUESTED_PENDING ->
                "SALIDA SELECCIONADA" to "Solicitando salida…"
            AeroRouteEvidenceLevel.DISCONNECTED_RECOVERY ->
                "DAC USB DESCONECTADO" to "Reproducción pausada de forma segura · canción y posición conservadas"
            AeroRouteEvidenceLevel.UNAVAILABLE ->
                "SALIDA NO CONFIRMADA" to "No hay una salida disponible. Conecta un dispositivo o revisa la conexión"
            AeroRouteEvidenceLevel.DETECTED_UNCONFIRMED ->
                "DISPOSITIVO DETECTADO" to "Salida por confirmar"
        }

        val recovery = if (isRecoveryRequired) {
            val stagedOption = stagedRecoveryDeviceId?.let { id -> eligible.firstOrNull { it.nativeId == id } }
            val stagedMissing = recoveryDestinationRemoved || (stagedRecoveryDeviceId != null && stagedOption == null)
            val targetOption = when {
                stagedMissing -> null
                stagedOption != null -> stagedOption
                else -> eligible.firstOrNull { it.kind == AeroRouteKind.SPEAKER }
            }
            val targetName = targetOption?.let {
                if (it.kind == AeroRouteKind.SPEAKER) "este teléfono" else it.displayName
            }
            val canContinue = targetOption != null && !stagedMissing
            // PHYS-AUD06: Avoid repeating "Tu reproducción está en pausa." under the hero status text.
            val detailText = when {
                stagedMissing -> "El destino seleccionado ya no está disponible. Elige otra salida."
                targetOption == null -> "No hay una salida de audio disponible. Conecta un dispositivo o revisa la conexión."
                else -> ""
            }
            val ctaLabel = when {
                stagedMissing -> "Elige otra salida"
                targetName == null -> "Sin salida disponible"
                else -> "Continuar en $targetName"
            }
            AeroRecoveryPresentation(
                isRecoveryRequired = true,
                targetDisplayName = targetName,
                headline = if (stagedMissing) "Destino seleccionado desconectado" else "DAC USB desconectado",
                detail = detailText,
                continueLabel = ctaLabel,
                canContinue = canContinue,
                isDestinationRemoved = stagedMissing,
            )
        } else null

        val isUsbHero = heroOption != null &&
            (heroOption.kind == AeroRouteKind.USB_DAC || heroOption.kind == AeroRouteKind.USB_HEADSET)
        val mixer = if (!isRecoveryRequired && isUsbHero && dacInfo.isConnected) {
            val api34 = sdkInt >= 34
            val configurable = if (api34) normalizeSortedRates(mixerState?.supportedRates.orEmpty()) else emptyList()
            val declared = normalizeSortedRates(dacInfo.sampleRates)
            val requestedRate = mixerState?.requestedRate
            val msg = when {
                !api34 -> "Android 14 o superior permite configurar el mezclador USB cuando el dispositivo es compatible"
                configurable.isEmpty() -> "Android no ofrece preferencias para esta salida"
                !mixerState?.message.isNullOrBlank() -> mixerState!!.message
                requestedRate != null -> "Preferencia solicitada: ${formatRateKhz(requestedRate)}"
                else -> "Mezclador automático"
            }
            AeroMixerPresentation(
                deviceId = dacInfo.deviceId.takeIf { it > 0 },
                isApi34Supported = api34,
                configurableRatesHz = configurable,
                declaredRatesHz = declared,
                requestedRateHz = mixerState?.requestedRate,
                statusMessage = msg,
            )
        } else null

        val compactPill = when {
            isRecoveryRequired -> "Salida en pausa"
            heroOption == null -> "Salida por confirmar"
            heroOption.kind == AeroRouteKind.SPEAKER -> "Altavoz"
            heroOption.kind == AeroRouteKind.USB_DAC || heroOption.kind == AeroRouteKind.USB_HEADSET ->
                heroOption.displayName
            else -> heroOption.displayName
        }

        val miniLabel = when {
            isRecoveryRequired -> "DAC desconectado · Pausa"
            heroOption == null -> host.name
            heroOption.kind == AeroRouteKind.USB_DAC || heroOption.kind == AeroRouteKind.USB_HEADSET ->
                if (evidenceLevel == AeroRouteEvidenceLevel.OBSERVED_CURRENT ||
                    evidenceLevel == AeroRouteEvidenceLevel.OBSERVED_PAUSED_HISTORICAL
                ) "${heroOption.displayName} · USB" else "${heroOption.displayName} · USB (detectado)"
            heroOption.kind == AeroRouteKind.BLUETOOTH_MEDIA -> "${heroOption.displayName} · BT"
            heroOption.kind == AeroRouteKind.SPEAKER -> "Altavoz del teléfono"
            else -> heroOption.displayName
        }

        return AeroAudioOutputUiState(
            host = host,
            evidenceLevel = evidenceLevel,
            heroOption = heroOption,
            heroEyebrow = eyebrow,
            heroStatusText = statusText,
            showActiveSignatureRail = evidenceLevel == AeroRouteEvidenceLevel.OBSERVED_CURRENT && isPlaying && !reducedMotion,
            otherEligibleOptions = otherEligible,
            diagnosticInternalOptions = diagnostics,
            mixer = mixer,
            recovery = recovery,
            compactPillLabel = compactPill,
            miniPlayerRouteLabel = miniLabel,
        )
    }
}
