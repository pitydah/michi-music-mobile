package org.michimusic.player.wave2

/**
 * R27.5-D (DT-AUD-018, DT-AUD-005):
 * Política Kotlin pura (sin dependencias Android ni reflexión @SystemApi) para proyectar
 * el estado de telemetría Bluetooth A2DP/LE desde broadcasts públicos `CODEC_CONFIG_CHANGED`.

 * Invariantes epistemológicos:
 * - Sin permiso `BLUETOOTH_CONNECT`: estado explícito sin bloquear reproducción.
 * - Sin evento en sesión activa (broadcast no-sticky): DESCONOCIDO.
 * - Timestamp de recepción nunca equivale a hora física de negociación (OEMs retienen en background).
 * - LDAC `codecSpecific1 == 1003`: ambiguo (Adaptativo o 990 kbps según equipo).
 * - `canClaimLosslessBadge` es SIEMPRE `false` (incluso aptX Lossless degrada bajo RF).
 * - Cambio de `routeGeneration` o desconexión revoca de inmediato a DESCONOCIDO.
 */
enum class BtCodecTruthState {
    UNSUPPORTED_BELOW_API_33,
    PERMISSION_NOT_GRANTED,
    UNAVAILABLE_NO_EVENT_NON_STICKY,
    NEGOTIATION_EVENT_RECEIVED,
    REVOKED_ROUTE_CHANGED,
}

data class BtPublicBroadcastSample(
    val routeGeneration: Long,
    val codecTypeId: Int,
    val extendedCodecNameApi35: String?,
    val negotiatedSampleRateHz: Int?,
    val negotiatedBitsPerSample: Int?,
    val codecSpecific1: Long,
)

data class BtCodecTruthSnapshot(
    val state: BtCodecTruthState,
    val codecLabel: String,
    val negotiatedSampleRateHz: Int? = null,
    val negotiatedBitsPerSample: Int? = null,
    val ldacQualityNote: String? = null,
    val canClaimLosslessBadge: Boolean = false,
    val timestampIsPhysicalNegotiationTime: Boolean = false,
    val disclaimer: String,
)

object Wave2BluetoothCodecTruthPolicy {
    const val SOURCE_CODEC_TYPE_SBC = 0
    const val SOURCE_CODEC_TYPE_AAC = 1
    const val SOURCE_CODEC_TYPE_APTX = 2
    const val SOURCE_CODEC_TYPE_APTX_HD = 3
    const val SOURCE_CODEC_TYPE_LDAC = 4
    const val SOURCE_CODEC_TYPE_LC3 = 5
    const val SOURCE_CODEC_TYPE_OPUS = 6

    fun evaluate(
        sdkInt: Int,
        isBluetoothRouteActive: Boolean,
        currentRouteGeneration: Long,
        hasBluetoothConnectPermission: Boolean,
        sample: BtPublicBroadcastSample?,
    ): BtCodecTruthSnapshot {
        if (!isBluetoothRouteActive || currentRouteGeneration <= 0L) {
            return BtCodecTruthSnapshot(
                state = BtCodecTruthState.REVOKED_ROUTE_CHANGED,
                codecLabel = "DESCONOCIDO",
                disclaimer = "Ruta Bluetooth no activa; telemetría inalámbrica revocada.",
            )
        }
        if (sdkInt < 33) {
            return BtCodecTruthSnapshot(
                state = BtCodecTruthState.UNSUPPORTED_BELOW_API_33,
                codecLabel = "DESCONOCIDO",
                disclaimer = "La inspección pública de códec A2DP requiere Android 13 (API 33+).",
            )
        }
        if (!hasBluetoothConnectPermission) {
            return BtCodecTruthSnapshot(
                state = BtCodecTruthState.PERMISSION_NOT_GRANTED,
                codecLabel = "DESCONOCIDO",
                disclaimer = "Permiso BLUETOOTH_CONNECT no concedido (opcional; la reproducción continúa normal).",
            )
        }
        if (sample == null) {
            return BtCodecTruthSnapshot(
                state = BtCodecTruthState.UNAVAILABLE_NO_EVENT_NON_STICKY,
                codecLabel = "DESCONOCIDO",
                disclaimer = "No disponible: el evento del sistema no es persistente si el auricular ya estaba conectado.",
            )
        }
        if (sample.routeGeneration != currentRouteGeneration) {
            return BtCodecTruthSnapshot(
                state = BtCodecTruthState.REVOKED_ROUTE_CHANGED,
                codecLabel = "DESCONOCIDO",
                disclaimer = "Evento de una ruta Bluetooth anterior descartado tras cambio de generación.",
            )
        }

        val codecName = resolveCodecName(sdkInt, sample.codecTypeId, sample.extendedCodecNameApi35)
        val ldacNote = if (sample.codecTypeId == SOURCE_CODEC_TYPE_LDAC) {
            when (sample.codecSpecific1) {
                1000L -> "LDAC 990 kbps (techo nominal; bitrate instantáneo no verificable)"
                1001L -> "LDAC 660 kbps (techo nominal; bitrate instantáneo no verificable)"
                1002L -> "LDAC 330 kbps (techo nominal; bitrate instantáneo no verificable)"
                1003L -> "LDAC adaptativo o 990 kbps (ambiguo según equipo)"
                else -> "LDAC modo no estándar (#${sample.codecSpecific1})"
            }
        } else null

        val disclaimer = if (codecName.contains("Lossless", ignoreCase = true)) {
            "Códec nominal con modo sin pérdida; puede degradar dinámicamente ante interferencia RF. Michi no certifica enlace inalámbrico sin pérdida."
        } else {
            "Negociación reportada por Android (el bitrate instantáneo, la hora física del evento y el DSP del auricular no son verificables)."
        }

        return BtCodecTruthSnapshot(
            state = BtCodecTruthState.NEGOTIATION_EVENT_RECEIVED,
            codecLabel = codecName,
            negotiatedSampleRateHz = sample.negotiatedSampleRateHz?.takeIf { it > 0 },
            negotiatedBitsPerSample = sample.negotiatedBitsPerSample?.takeIf { it > 0 },
            ldacQualityNote = ldacNote,
            canClaimLosslessBadge = false,
            timestampIsPhysicalNegotiationTime = false,
            disclaimer = disclaimer,
        )
    }

    private fun resolveCodecName(sdkInt: Int, codecTypeId: Int, extendedNameApi35: String?): String {
        if (sdkInt >= 35 && !extendedNameApi35.isNullOrBlank()) return extendedNameApi35.trim()
        return when (codecTypeId) {
            SOURCE_CODEC_TYPE_SBC -> "SBC"
            SOURCE_CODEC_TYPE_AAC -> "AAC"
            SOURCE_CODEC_TYPE_APTX -> "aptX"
            SOURCE_CODEC_TYPE_APTX_HD -> "aptX HD"
            SOURCE_CODEC_TYPE_LDAC -> "LDAC"
            SOURCE_CODEC_TYPE_LC3 -> "LC3"
            SOURCE_CODEC_TYPE_OPUS -> "Opus"
            else -> "Códec OEM (#$codecTypeId)"
        }
    }
}
