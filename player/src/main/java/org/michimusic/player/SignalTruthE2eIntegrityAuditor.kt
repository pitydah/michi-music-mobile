package org.michimusic.player

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build

enum class SourceStreamIntegrity {
    MATCHES_CATALOG_OR_LOCAL,
    SERVER_SILENT_TRANSCODE_TO_LOSSY,
    UNKNOWN_STREAM_MIME,
}

enum class PipelineBitDepthIntegrity {
    PRESERVED_OR_PROMOTED_LOSSLESS,
    TRUNCATED_BY_PLAYER_PIPELINE,
    FLOAT32_QUANTIZES_INT32_MANTISSA,
    UNOBSERVED,
}

enum class SystemSpatializerState {
    NOT_SUPPORTED_BELOW_API_33,
    DISABLED_BY_APP_TRANSPARENT_POLICY,
    INACTIVE_OR_UNAVAILABLE,
    ACTIVE_PROCESSING_BY_OS,
}

enum class UsbAudioClassVersion { UNKNOWN, UAC_1_0, UAC_2_0, UAC_3_0 }

object SignalTruthE2eIntegrityAuditor {
    private val losslessCatalogTags = setOf("flac", "alac", "wav", "wave", "aiff", "aif", "wv", "wavpack", "ape", "pcm")
    private val lossyMimes = setOf(
        "audio/mpeg", "audio/mp3", "audio/mp4a-latm", "audio/aac",
        "audio/opus", "audio/vorbis", "audio/ogg", "audio/ac3", "audio/eac3",
    )

    fun evaluateServerTranscode(
        catalogFormatTag: String?,
        observedMedia3Mime: String?,
        isRemoteCatalogTrack: Boolean,
    ): Pair<SourceStreamIntegrity, String?> {
        val mime = observedMedia3Mime?.lowercase()?.trim().orEmpty()
        if (mime.isEmpty()) return SourceStreamIntegrity.UNKNOWN_STREAM_MIME to null
        val tag = catalogFormatTag?.lowercase()?.trim().orEmpty()
        if (isRemoteCatalogTrack && tag in losslessCatalogTags && mime in lossyMimes) {
            return SourceStreamIntegrity.SERVER_SILENT_TRANSCODE_TO_LOSSY to
                "Transcodificado por servidor: catálogo declara ${tag.uppercase()}, pero llegó $mime"
        }
        return SourceStreamIntegrity.MATCHES_CATALOG_OR_LOCAL to null
    }

    fun evaluateBitDepthIntegrity(
        sourceBitDepth: Int?,
        decodedBitDepth: Int?,
        outputBitDepth: Int?,
        outputIsFloat32: Boolean,
        decodedIsFloat32: Boolean = false,
        sourceIsFloat32: Boolean = false,
    ): Pair<PipelineBitDepthIntegrity, String?> {
        val src = sourceBitDepth?.takeIf { it in 1..32 } ?: return PipelineBitDepthIntegrity.UNOBSERVED to null
        val decoded = decodedBitDepth?.takeIf { it in 1..32 }
        val output = outputBitDepth?.takeIf { it in 1..32 }
        val narrowest = listOfNotNull(decoded, output).minOrNull()
            ?: return PipelineBitDepthIntegrity.UNOBSERVED to null
        if (narrowest < src) {
            return PipelineBitDepthIntegrity.TRUNCATED_BY_PLAYER_PIPELINE to
                "Profundidad observada reducida: $src bits -> $narrowest bits " +
                    "(decoder: ${decoded ?: "?"}; salida: ${output ?: "?"}); ampliar después no recupera información"
        }
        if (src > 24 && !sourceIsFloat32 && (decodedIsFloat32 || outputIsFloat32)) {
            val stage = if (decodedIsFloat32) "decoder" else "salida"
            return PipelineBitDepthIntegrity.FLOAT32_QUANTIZES_INT32_MANTISSA to
                "Float32 en $stage: 24 bits de precisión significativa; si la fuente es entera de $src bits, no conserva todos sus valores"
        }
        if (decoded == null || output == null) return PipelineBitDepthIntegrity.UNOBSERVED to null
        return PipelineBitDepthIntegrity.PRESERVED_OR_PROMOTED_LOSSLESS to null
    }

    fun detectUsbAudioClassWithoutPermission(device: UsbDevice?): UsbAudioClassVersion {
        if (device == null) return UsbAudioClassVersion.UNKNOWN
        var detected = UsbAudioClassVersion.UNKNOWN
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO && iface.interfaceSubclass == 1) {
                when (iface.interfaceProtocol) {
                    0x30 -> return UsbAudioClassVersion.UAC_3_0
                    0x20 -> detected = UsbAudioClassVersion.UAC_2_0
                    0x00 -> if (detected == UsbAudioClassVersion.UNKNOWN) detected = UsbAudioClassVersion.UAC_1_0
                }
            }
        }
        return detected
    }

    fun inspectSpatializer(
        audioManager: AudioManager?,
        audioAttributes: AudioAttributes?,
        audioFormat: AudioFormat?,
        appRequestedNeverSpatialize: Boolean,
    ): Pair<SystemSpatializerState, String?> {
        if (Build.VERSION.SDK_INT < 33) return SystemSpatializerState.NOT_SUPPORTED_BELOW_API_33 to null
        if (appRequestedNeverSpatialize) {
            return SystemSpatializerState.DISABLED_BY_APP_TRANSPARENT_POLICY to
                "Spatializer deshabilitado por política Sin efectos (SPATIALIZATION_BEHAVIOR_NEVER)"
        }
        val sp = runCatching { audioManager?.spatializer }.getOrNull()
            ?: return SystemSpatializerState.INACTIVE_OR_UNAVAILABLE to null
        val active = runCatching {
            sp.isAvailable && sp.isEnabled &&
                (audioAttributes == null || audioFormat == null || sp.canBeSpatialized(audioAttributes, audioFormat))
        }.getOrDefault(false)
        return if (active) {
            SystemSpatializerState.ACTIVE_PROCESSING_BY_OS to
                "Audio Espacial de Android activo sobre esta ruta (AudioFlinger modifica la señal)"
        } else {
            SystemSpatializerState.INACTIVE_OR_UNAVAILABLE to null
        }
    }
}
