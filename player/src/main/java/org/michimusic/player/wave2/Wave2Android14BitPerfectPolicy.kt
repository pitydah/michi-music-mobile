package org.michimusic.player.wave2

import android.media.AudioFormat
import org.michimusic.core.models.AudioProcessingMode

data class HalBitPerfectProfileCandidate(
    val sampleRateHz: Int,
    val encoding: Int,
    val channelMask: Int,
    val isBitPerfectBehavior: Boolean,
)

enum class Tier2BitPerfectStatus {
    ACTIVE_REQUESTED_AND_CONFIRMED,
    BLOCKED_ANDROID_BELOW_34,
    BLOCKED_DSP_OR_NON_TRANSPARENT,
    BLOCKED_MULTIROUTE_ACTIVE,
    BLOCKED_NOT_USB_OUTPUT,
    UNAVAILABLE_ON_OEM_HAL,
    NO_MATCHING_SOURCE_FORMAT,
}

data class Tier2BitPerfectDecision(
    val status: Tier2BitPerfectStatus,
    val selectedProfile: HalBitPerfectProfileCandidate? = null,
    val softwareVolumeDisabledWarning: Boolean = false,
    val detail: String,
)

object Wave2Android14BitPerfectPolicy {
    // Only integer PCM of sufficient precision; never float or silent truncation.
    private fun encodingPriority(encoding: Int, sourceBitDepth: Int): Int {
        if (sourceBitDepth !in 1..32) return 99
        val bits = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 16
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
            AudioFormat.ENCODING_PCM_32BIT -> 32
            else -> return 99
        }
        return if (bits >= sourceBitDepth) bits - sourceBitDepth else 99
    }

    fun selectProfile(
        sdkInt: Int,
        isUsbOutput: Boolean,
        isMultiRouteApi36: Boolean,
        processingMode: AudioProcessingMode,
        anyLocalDspActive: Boolean,
        sourceSampleRateHz: Int,
        sourceBitDepth: Int,
        sourceChannelMask: Int,
        supportedProfiles: List<HalBitPerfectProfileCandidate>,
    ): Tier2BitPerfectDecision {
        if (sdkInt < 34) return Tier2BitPerfectDecision(Tier2BitPerfectStatus.BLOCKED_ANDROID_BELOW_34, detail = "Requiere Android 14 (API 34+)")
        if (!isUsbOutput) return Tier2BitPerfectDecision(Tier2BitPerfectStatus.BLOCKED_NOT_USB_OUTPUT, detail = "Solo aplica a salidas USB")
        if (isMultiRouteApi36) return Tier2BitPerfectDecision(Tier2BitPerfectStatus.BLOCKED_MULTIROUTE_ACTIVE, detail = "Multiruta API 36+ activa")
        if (processingMode != AudioProcessingMode.TRANSPARENT || anyLocalDspActive) {
            return Tier2BitPerfectDecision(Tier2BitPerfectStatus.BLOCKED_DSP_OR_NON_TRANSPARENT, detail = "Requiere modo Sin efectos (TRANSPARENT)")
        }
        val bp = supportedProfiles.filter { it.isBitPerfectBehavior }
        if (bp.isEmpty()) return Tier2BitPerfectDecision(Tier2BitPerfectStatus.UNAVAILABLE_ON_OEM_HAL, detail = "HAL OEM sin perfiles BIT_PERFECT")
        val match = bp.filter {
            it.sampleRateHz == sourceSampleRateHz && it.channelMask == sourceChannelMask && encodingPriority(it.encoding, sourceBitDepth) < 99
        }.minByOrNull { encodingPriority(it.encoding, sourceBitDepth) }
            ?: return Tier2BitPerfectDecision(Tier2BitPerfectStatus.NO_MATCHING_SOURCE_FORMAT, detail = "Sin coincidencia para $sourceSampleRateHz Hz / $sourceBitDepth bit")
        return Tier2BitPerfectDecision(
            Tier2BitPerfectStatus.ACTIVE_REQUESTED_AND_CONFIRMED, match, true,
            "Perfil candidato API 34+ seleccionado ($sourceSampleRateHz Hz); requiere set y readback, no certifica DAC",
        )
    }
}
