package org.michimusic.player.wave2

/**
 * R28-USBFS (DT-AUD-006/008/031/037):
 * Clasificacion clean-room de los 4 modos de sincronizacion isocrona UAC1/UAC2 a partir
 * de bmAttributes y bSyncAddress, mas acumulador racional entero exacto sin deriva.
 */
enum class UsbIsoSyncMode {
    ASYNC_EXPLICIT_FEEDBACK,
    ASYNC_IMPLICIT_FEEDBACK,
    ADAPTIVE_HOST_PACED,
    SYNCHRONOUS_SOF_PACED,
    UNSUPPORTED_OR_AMBIGUOUS,
}

data class UsbIsoEndpointDescriptorInfo(
    val endpointAddress: Int,
    val bmAttributes: Int,
    val bSyncAddress: Int,
    val feedbackInEndpointAddress: Int? = null,
    val feedbackInMaxPacketSize: Int = 0,
    val captureInImplicitFbAttributes: Int? = null,
)

data class UsbSyncModeClassification(
    val mode: UsbIsoSyncMode,
    val supportedByCurrentNativeRing: Boolean,
    val requiresExplicitFeedbackUrb: Boolean,
    val requiresCaptureIsoRing: Boolean,
    val reason: String,
)

object Wave2UsbSyncModePolicy {
    const val TRANSFER_TYPE_MASK = 0x03
    const val TRANSFER_TYPE_ISO = 0x01
    const val SYNC_TYPE_MASK = 0x0C
    const val SYNC_ASYNC = 0x04
    const val SYNC_ADAPTIVE = 0x08
    const val SYNC_SYNCHRONOUS = 0x0C
    const val USAGE_TYPE_MASK = 0x30
    const val USAGE_DATA = 0x00
    const val USAGE_FEEDBACK = 0x10
    const val USAGE_IMPLICIT_FB = 0x20

    fun classify(info: UsbIsoEndpointDescriptorInfo): UsbSyncModeClassification {
        if ((info.bmAttributes and TRANSFER_TYPE_MASK) != TRANSFER_TYPE_ISO) {
            return UsbSyncModeClassification(
                mode = UsbIsoSyncMode.UNSUPPORTED_OR_AMBIGUOUS,
                supportedByCurrentNativeRing = false,
                requiresExplicitFeedbackUrb = false,
                requiresCaptureIsoRing = false,
                reason = "Endpoint no es isocrono.",
            )
        }
        val isOut = (info.endpointAddress and 0x80) == 0
        if (!isOut) {
            return UsbSyncModeClassification(
                mode = UsbIsoSyncMode.UNSUPPORTED_OR_AMBIGUOUS,
                supportedByCurrentNativeRing = false,
                requiresExplicitFeedbackUrb = false,
                requiresCaptureIsoRing = false,
                reason = "Endpoint de reproduccion debe tener direccion OUT.",
            )
        }
        val syncType = info.bmAttributes and SYNC_TYPE_MASK
        return when (syncType) {
            SYNC_ASYNC -> {
                val hasExplicitFb = info.feedbackInEndpointAddress != null &&
                    (info.feedbackInEndpointAddress and 0x80) != 0 &&
                    (info.feedbackInMaxPacketSize == 3 || info.feedbackInMaxPacketSize == 4)
                if (hasExplicitFb) {
                    return UsbSyncModeClassification(
                        mode = UsbIsoSyncMode.ASYNC_EXPLICIT_FEEDBACK,
                        supportedByCurrentNativeRing = true,
                        requiresExplicitFeedbackUrb = true,
                        requiresCaptureIsoRing = false,
                        reason = "Endpoint asincrono con feedback explicito ISO IN de ${info.feedbackInMaxPacketSize} bytes.",
                    )
                }
                val implicitUsage = info.captureInImplicitFbAttributes != null &&
                    (info.captureInImplicitFbAttributes and USAGE_TYPE_MASK) == USAGE_IMPLICIT_FB
                if (implicitUsage || (info.bSyncAddress and 0x80) != 0) {
                    return UsbSyncModeClassification(
                        mode = UsbIsoSyncMode.ASYNC_IMPLICIT_FEEDBACK,
                        supportedByCurrentNativeRing = false,
                        requiresExplicitFeedbackUrb = false,
                        requiresCaptureIsoRing = true,
                        reason = "Endpoint asincrono con feedback implicito; bloqueado hasta habilitar anillo ISO IN de captura.",
                    )
                }
                UsbSyncModeClassification(
                    mode = UsbIsoSyncMode.UNSUPPORTED_OR_AMBIGUOUS,
                    supportedByCurrentNativeRing = false,
                    requiresExplicitFeedbackUrb = false,
                    requiresCaptureIsoRing = false,
                    reason = "Endpoint asincrono sin feedback explicito ni implicito valido.",
                )
            }
            SYNC_ADAPTIVE -> UsbSyncModeClassification(
                mode = UsbIsoSyncMode.ADAPTIVE_HOST_PACED,
                supportedByCurrentNativeRing = true,
                requiresExplicitFeedbackUrb = false,
                requiresCaptureIsoRing = false,
                reason = "Endpoint adaptativo: anillo nativo con cadencia racional entera e independiente validada por fase.",
            )
            SYNC_SYNCHRONOUS -> UsbSyncModeClassification(
                mode = UsbIsoSyncMode.SYNCHRONOUS_SOF_PACED,
                supportedByCurrentNativeRing = true,
                requiresExplicitFeedbackUrb = false,
                requiresCaptureIsoRing = false,
                reason = "Endpoint sincrono SOF: anillo nativo con cadencia racional entera e independiente validada por fase.",
            )
            else -> UsbSyncModeClassification(
                mode = UsbIsoSyncMode.UNSUPPORTED_OR_AMBIGUOUS,
                supportedByCurrentNativeRing = false,
                requiresExplicitFeedbackUrb = false,
                requiresCaptureIsoRing = false,
                reason = "Tipo de sincronizacion USB desconocido (syncType=$syncType).",
            )
        }
    }
}

/**
 * Acumulador entero exacto para tasas racionales (ej. 44100 Hz a 8000 microframes/s
 * o 1000 frames/s) sin error acumulado ni aritmetica flotante en el hilo de audio.
 */
class Wave2UsbNominalCadenceAccumulator(
    val sampleRateHz: Int,
    val serviceIntervalsPerSecond: Int,
) {
    init {
        require(sampleRateHz in 8_000..768_000) { "sampleRateHz fuera de rango" }
        require(serviceIntervalsPerSecond in 1_000..8_000) { "serviceIntervalsPerSecond fuera de rango" }
    }

    private var remainder: Long = 0L
    private val baseFrames: Int = sampleRateHz / serviceIntervalsPerSecond
    private val numeratorMod: Long = (sampleRateHz % serviceIntervalsPerSecond).toLong()
    private val denominator: Long = serviceIntervalsPerSecond.toLong()

    @Synchronized
    fun nextIntervalFrames(): Int {
        remainder += numeratorMod
        return if (remainder >= denominator) {
            remainder -= denominator
            baseFrames + 1
        } else {
            baseFrames
        }
    }

    @Synchronized
    fun reset() {
        remainder = 0L
    }
}
