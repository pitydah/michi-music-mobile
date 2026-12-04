package org.michimusic.player.wave2

/**
 * R27.5-WIRED-D / BLOQUE-15 (DT-AUD-018, DT-AUD-005, P1-07):
 * Version saneada contra Android SDK oficial (BluetoothLeAudioCodecConfig):
 * - BITS_PER_SAMPLE_32 = 0x08 (corrige 0x04 erroneo de BLOQUE-14).
 * - SAMPLE_RATE_96000 = 0x200 protegido con guarda sdkInt >= 35.
 * - Mascaras multi-bit (capacidades combinadas) degradan fail-closed a null (DESCONOCIDO).
 */
enum class WirelessTransportKind {
    NONE,
    BLUETOOTH_A2DP,
    BLUETOOTH_LE_AUDIO_HEADSET,
    BLUETOOTH_LE_AUDIO_SPEAKER,
    BLUETOOTH_LE_AUDIO_BROADCAST,
}

enum class WirelessDiagnosticsState {
    INACTIVE_OR_NOT_BLUETOOTH,
    UNSUPPORTED_BELOW_API_33,
    PERMISSION_NOT_GRANTED,
    MULTI_ROUTE_ACTIVE_API36,
    MULTI_ROUTE_UNVERIFIABLE_API36,
    UNAVAILABLE_NO_EVENT_NON_STICKY,
    NEGOTIATION_EVENT_RECEIVED,
}

data class BtLeAudioPublicSample(
    val routeGeneration: Long,
    val codecName: String?,
    val sampleRateMask: Int,
    val bitsPerSampleMask: Int,
    val frameDurationUs: Int?,
    val octetsPerFrame: Int?,
    val channelCount: Int?,
)

data class WirelessDiagnosticsSnapshot(
    val state: WirelessDiagnosticsState,
    val transportKind: WirelessTransportKind,
    val routeGeneration: Long,
    val codecLabel: String,
    val negotiatedSampleRateHz: Int? = null,
    val negotiatedBitsPerSample: Int? = null,
    val frameDurationUs: Int? = null,
    val octetsPerFrame: Int? = null,
    val ldacQualityNote: String? = null,
    val canClaimLosslessBadge: Boolean = false,
    val timestampIsPhysicalNegotiationTime: Boolean = false,
    val playbackBlockedByPermission: Boolean = false,
    val disclaimer: String,
)

object Wave2LeAudioMaskDecoder {
    const val SAMPLE_RATE_8000 = 0x01
    const val SAMPLE_RATE_16000 = 0x04
    const val SAMPLE_RATE_24000 = 0x10
    const val SAMPLE_RATE_32000 = 0x20
    const val SAMPLE_RATE_44100 = 0x40
    const val SAMPLE_RATE_48000 = 0x80
    const val SAMPLE_RATE_96000_API35 = 0x200

    const val BITS_PER_SAMPLE_16 = 0x01
    const val BITS_PER_SAMPLE_24 = 0x02
    const val BITS_PER_SAMPLE_32 = 0x08

    fun decodeSampleRateHz(mask: Int, sdkInt: Int): Int? {
        if (mask <= 0 || mask.countOneBits() != 1) return null
        return when (mask) {
            SAMPLE_RATE_8000 -> 8_000
            SAMPLE_RATE_16000 -> 16_000
            SAMPLE_RATE_24000 -> 24_000
            SAMPLE_RATE_32000 -> 32_000
            SAMPLE_RATE_44100 -> 44_100
            SAMPLE_RATE_48000 -> 48_000
            SAMPLE_RATE_96000_API35 -> if (sdkInt >= 35) 96_000 else null
            else -> null
        }
    }

    fun decodeBitsPerSample(mask: Int): Int? {
        if (mask <= 0 || mask.countOneBits() != 1) return null
        return when (mask) {
            BITS_PER_SAMPLE_16 -> 16
            BITS_PER_SAMPLE_24 -> 24
            BITS_PER_SAMPLE_32 -> 32
            else -> null
        }
    }
}

class Wave2WirelessDiagnosticsCoordinator {
    private var activeTransport: WirelessTransportKind = WirelessTransportKind.NONE
    private var activeRouteGeneration: Long = 0L
    private var routedDeviceCount: Int = 0
    // Permission loss invalidates stored events, not just the displayed label.
    private var permissionDenied = false
    private var lastA2dpSample: BtPublicBroadcastSample? = null
    private var lastLeAudioSample: BtLeAudioPublicSample? = null

    @Synchronized
    fun onRouteChanged(transport: WirelessTransportKind, routeGeneration: Long, routedCount: Int) {
        if (transport != activeTransport || routeGeneration != activeRouteGeneration ||
            routedCount != routedDeviceCount || routedCount != 1
        ) {
            lastA2dpSample = null
            lastLeAudioSample = null
        }
        activeTransport = transport
        activeRouteGeneration = routeGeneration.coerceAtLeast(0L)
        routedDeviceCount = routedCount.coerceAtLeast(0)
    }

    /** Public route-only consumer. No codec callback is exposed to this entry point. A
     * legacy single-device observation cannot prove API36 simultaneous routing. */
    @Synchronized
    fun observePublicRoute(sdkInt: Int, localOwner: Boolean, transport: WirelessTransportKind,
        routeGeneration: Long, hasBluetoothConnectPermission: Boolean,
        api36SingleRouteObserved: Boolean = false): WirelessDiagnosticsSnapshot {
        // A snapshot sourced solely from AudioRouting must not inherit an earlier codec event.
        clearOnDetachOrStop()
        if (!localOwner || routeGeneration <= 0 || transport == WirelessTransportKind.NONE) {
            return snapshot(sdkInt, hasBluetoothConnectPermission)
        }
        if (sdkInt >= 36 && !api36SingleRouteObserved) {
            return WirelessDiagnosticsSnapshot(WirelessDiagnosticsState.MULTI_ROUTE_UNVERIFIABLE_API36,
                transport, routeGeneration, "DESCONOCIDO",
                disclaimer = "No se dispone de una observación única vigente de AudioRouting API 36. Códec de enlace no observable.")
        }
        onRouteChanged(transport, routeGeneration, 1)
        val result = snapshot(sdkInt, hasBluetoothConnectPermission)
        return result.copy(disclaimer = when (result.state) {
            WirelessDiagnosticsState.PERMISSION_NOT_GRANTED -> "Permiso Bluetooth no concedido; no se solicita ni bloquea la reproducción."
            WirelessDiagnosticsState.UNSUPPORTED_BELOW_API_33 -> "Ruta Android observada; sin telemetría pública de negociación."
            else -> "Ruta Android observada; la aplicación no dispone de una fuente pública autorizada del códec negociado."
        })
    }

    @Synchronized
    fun onA2dpBroadcastReceived(sample: BtPublicBroadcastSample) {
        if (!permissionDenied && routedDeviceCount == 1 &&
            activeTransport == WirelessTransportKind.BLUETOOTH_A2DP &&
            sample.routeGeneration > 0L && sample.routeGeneration == activeRouteGeneration
        ) {
            lastA2dpSample = sample
        }
    }

    @Synchronized
    fun onLeAudioBroadcastReceived(sample: BtLeAudioPublicSample) {
        val isLe = activeTransport == WirelessTransportKind.BLUETOOTH_LE_AUDIO_HEADSET ||
            activeTransport == WirelessTransportKind.BLUETOOTH_LE_AUDIO_SPEAKER ||
            activeTransport == WirelessTransportKind.BLUETOOTH_LE_AUDIO_BROADCAST
        if (!permissionDenied && routedDeviceCount == 1 && isLe && sample.routeGeneration > 0L && sample.routeGeneration == activeRouteGeneration) {
            lastLeAudioSample = sample
        }
    }

    @Synchronized
    fun clearOnDetachOrStop() {
        activeTransport = WirelessTransportKind.NONE
        activeRouteGeneration = 0L
        routedDeviceCount = 0
        lastA2dpSample = null
        lastLeAudioSample = null
    }

    @Synchronized
    fun snapshot(sdkInt: Int, hasBluetoothConnectPermission: Boolean): WirelessDiagnosticsSnapshot {
        permissionDenied = !hasBluetoothConnectPermission
        if (permissionDenied || sdkInt < 33 || routedDeviceCount != 1) {
            lastA2dpSample = null
            lastLeAudioSample = null
        }
        if (activeTransport == WirelessTransportKind.NONE || activeRouteGeneration <= 0L || routedDeviceCount == 0) {
            return WirelessDiagnosticsSnapshot(
                state = WirelessDiagnosticsState.INACTIVE_OR_NOT_BLUETOOTH,
                transportKind = activeTransport,
                routeGeneration = activeRouteGeneration,
                codecLabel = "DESCONOCIDO",
                disclaimer = "Ruta Bluetooth no activa; telemetria inalambrica revocada.",
            )
        }
        if (sdkInt >= 36 && routedDeviceCount > 1) {
            return WirelessDiagnosticsSnapshot(
                state = WirelessDiagnosticsState.MULTI_ROUTE_ACTIVE_API36,
                transportKind = activeTransport,
                routeGeneration = activeRouteGeneration,
                codecLabel = "MULTIRUTA_DESCONOCIDO",
                disclaimer = "AudioRouting API 36 reporta multiples destinos simultaneos; no se atribuye un unico codec.",
            )
        }
        if (activeTransport == WirelessTransportKind.BLUETOOTH_A2DP) {
            val a2dp = Wave2BluetoothCodecTruthPolicy.evaluate(
                sdkInt = sdkInt,
                isBluetoothRouteActive = true,
                currentRouteGeneration = activeRouteGeneration,
                hasBluetoothConnectPermission = hasBluetoothConnectPermission,
                sample = lastA2dpSample,
            )
            val mappedState = when (a2dp.state) {
                BtCodecTruthState.UNSUPPORTED_BELOW_API_33 -> WirelessDiagnosticsState.UNSUPPORTED_BELOW_API_33
                BtCodecTruthState.PERMISSION_NOT_GRANTED -> WirelessDiagnosticsState.PERMISSION_NOT_GRANTED
                BtCodecTruthState.UNAVAILABLE_NO_EVENT_NON_STICKY -> WirelessDiagnosticsState.UNAVAILABLE_NO_EVENT_NON_STICKY
                BtCodecTruthState.NEGOTIATION_EVENT_RECEIVED -> WirelessDiagnosticsState.NEGOTIATION_EVENT_RECEIVED
                BtCodecTruthState.REVOKED_ROUTE_CHANGED -> WirelessDiagnosticsState.INACTIVE_OR_NOT_BLUETOOTH
            }
            return WirelessDiagnosticsSnapshot(
                state = mappedState,
                transportKind = activeTransport,
                routeGeneration = activeRouteGeneration,
                codecLabel = a2dp.codecLabel,
                negotiatedSampleRateHz = a2dp.negotiatedSampleRateHz,
                negotiatedBitsPerSample = a2dp.negotiatedBitsPerSample,
                ldacQualityNote = a2dp.ldacQualityNote,
                canClaimLosslessBadge = false,
                timestampIsPhysicalNegotiationTime = false,
                playbackBlockedByPermission = false,
                disclaimer = a2dp.disclaimer,
            )
        }
        if (sdkInt < 33) {
            return WirelessDiagnosticsSnapshot(
                state = WirelessDiagnosticsState.UNSUPPORTED_BELOW_API_33,
                transportKind = activeTransport,
                routeGeneration = activeRouteGeneration,
                codecLabel = "DESCONOCIDO",
                disclaimer = "Inspeccion publica de LE Audio requiere Android 13 (API 33+).",
            )
        }
        if (!hasBluetoothConnectPermission) {
            return WirelessDiagnosticsSnapshot(
                state = WirelessDiagnosticsState.PERMISSION_NOT_GRANTED,
                transportKind = activeTransport,
                routeGeneration = activeRouteGeneration,
                codecLabel = "DESCONOCIDO",
                disclaimer = "Permiso BLUETOOTH_CONNECT no concedido (opcional; la reproduccion continua normal).",
            )
        }
        val le = lastLeAudioSample ?: return WirelessDiagnosticsSnapshot(
            state = WirelessDiagnosticsState.UNAVAILABLE_NO_EVENT_NON_STICKY,
            transportKind = activeTransport,
            routeGeneration = activeRouteGeneration,
            codecLabel = "DESCONOCIDO",
            disclaimer = "Ruta LE Audio observada; sin evento publico de codec en sesion activa (no-sticky).",
        )
        val decodedRate = Wave2LeAudioMaskDecoder.decodeSampleRateHz(le.sampleRateMask, sdkInt)
        val decodedBits = Wave2LeAudioMaskDecoder.decodeBitsPerSample(le.bitsPerSampleMask)
        val label = le.codecName?.trim()?.takeIf { it.isNotEmpty() } ?: "DESCONOCIDO"
        return WirelessDiagnosticsSnapshot(
            state = WirelessDiagnosticsState.NEGOTIATION_EVENT_RECEIVED,
            transportKind = activeTransport,
            routeGeneration = activeRouteGeneration,
            codecLabel = label,
            negotiatedSampleRateHz = decodedRate,
            negotiatedBitsPerSample = decodedBits,
            frameDurationUs = le.frameDurationUs?.takeIf { it > 0 },
            octetsPerFrame = le.octetsPerFrame?.takeIf { it > 0 },
            canClaimLosslessBadge = false,
            timestampIsPhysicalNegotiationTime = false,
            playbackBlockedByPermission = false,
            disclaimer = "Configuracion LE Audio reportada por Android; enlace inalambrico con perdida y sin certificacion fisica.",
        )
    }
}

/** Public profile events are not codec negotiation or evidence of Michi playout.
 * Addresses are compared transiently; only the non-identifying event is kept. */
object Wave2PublicBluetoothProfileEvidence {
    enum class Event { CONNECTING, CONNECTED, DISCONNECTING, DISCONNECTED, PROFILE_PLAYING, PROFILE_NOT_PLAYING }
    private val mac = Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}")
    fun sameAddress(route: String?, event: String?): Boolean {
        if (route == null || event == null || !mac.matches(route) || !mac.matches(event)) return false
        if (route.equals("00:00:00:00:00:00", true) || route.equals("02:00:00:00:00:00", true) ||
            route.equals("FF:FF:FF:FF:FF:FF", true)) return false
        return route.equals(event, ignoreCase = true)
    }
    fun queryCurrent(startMs: Long, completedMs: Long): Boolean =
        startMs >= 0 && completedMs >= startMs && completedMs - startMs <= 2_000L
    fun fresh(receivedAtMs: Long, nowMs: Long): Boolean =
        receivedAtMs >= 0 && nowMs >= receivedAtMs && nowMs - receivedAtMs <= 5_000L
    fun label(event: Event): String = when (event) {
        Event.CONNECTING -> "Perfil Bluetooth: evento de conexión en curso"
        Event.CONNECTED -> "Perfil Bluetooth: evento de conexión"
        Event.DISCONNECTING -> "Perfil Bluetooth: evento de desconexión en curso"
        Event.DISCONNECTED -> "Perfil Bluetooth: evento de desconexión"
        Event.PROFILE_PLAYING -> "A2DP: evento de actividad del perfil (no playout de Michi)"
        Event.PROFILE_NOT_PLAYING -> "A2DP: evento de inactividad del perfil"
    }
}
