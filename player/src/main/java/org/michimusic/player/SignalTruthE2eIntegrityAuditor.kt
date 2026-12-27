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
    NOT_SUPPORTED_BELOW_API_32,
    DISABLED_BY_APP_TRANSPARENT_POLICY,
    INACTIVE_OR_UNAVAILABLE,
    UNKNOWN_FORMAT_ELIGIBILITY,
    ENABLED_FORMAT_COMPATIBLE,
    ACTIVE_PROCESSING_BY_OS,
}

enum class UsbAudioClassVersion { UNKNOWN, UAC_1_0, UAC_2_0, UAC_3_0 }

object SignalTruthE2eIntegrityAuditor {
    private val losslessCatalogTags = setOf("flac", "alac", "wav", "wave", "aiff", "aif", "wv", "wavpack", "ape", "pcm", "l16", "l24")
    private val lossyMimes = setOf(
        "audio/mpeg", "audio/mp3", "audio/mp4a-latm", "audio/aac", "audio/x-aac",
        "audio/opus", "audio/vorbis", "audio/ac3", "audio/eac3", "audio/ac4",
        "audio/vnd.dts", "audio/x-ms-wma", "audio/adpcm", "audio/x-adpcm",
    )
    private val ambiguousContainerMimes = setOf("audio/ogg", "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/webm", "audio/wav", "audio/x-wav", "audio/wave")
    private val lossyCodecTokens = setOf("opus", "vorbis", "mp4a", "aac", "mp3", "ac-3", "ec-3", "ac-4", "dtsc", "dtse", "dtsh", "dtsl", "adpcm")
    private val losslessCodecTokens = setOf("flac", "alac", "pcm", "lpcm", "s16", "s24", "s32", "f32", "f64", "twos", "sowt")

    private fun normalizeMimeAndCodec(raw: String?): Pair<String, String?> {
        val trimmed = raw?.lowercase(java.util.Locale.ROOT)?.trim().orEmpty()
        if (trimmed.isEmpty()) return "" to null
        val base = trimmed.substringBefore(';').trim()
        val codecMatch = Regex("""codecs\s*=\s*"?([^";]+)"?""").find(trimmed)
        val codec = codecMatch?.groupValues?.getOrNull(1)?.trim()
        return base to codec
    }

    fun evaluateServerTranscode(
        catalogFormatTag: String?,
        observedMedia3Mime: String?,
        isRemoteCatalogTrack: Boolean,
    ): Pair<SourceStreamIntegrity, String?> {
        val (mime, codecParam) = normalizeMimeAndCodec(observedMedia3Mime)
        if (mime.isEmpty()) return SourceStreamIntegrity.UNKNOWN_STREAM_MIME to null
        val tag = catalogFormatTag?.lowercase(java.util.Locale.ROOT)?.trim().orEmpty()
        val codecKnownLossy = codecParam != null && lossyCodecTokens.any { codecParam.startsWith(it) || codecParam.contains(".$it") }
        val codecKnownLossless = codecParam != null && losslessCodecTokens.any { codecParam.startsWith(it) || codecParam.contains(".$it") }
        if (mime in ambiguousContainerMimes && !codecKnownLossy && !codecKnownLossless) {
            return SourceStreamIntegrity.UNKNOWN_STREAM_MIME to
                "Contenedor $mime sin códec específico: no permite confirmar ni descartar transcodificación"
        }
        val effectiveLossy = mime in lossyMimes || codecKnownLossy
        if (isRemoteCatalogTrack && tag in losslessCatalogTags && effectiveLossy) {
            val detail = codecParam?.let { "$mime (codecs=$it)" } ?: mime
            return SourceStreamIntegrity.SERVER_SILENT_TRANSCODE_TO_LOSSY to
                "Transcodificado por servidor: catálogo declara ${tag.uppercase(java.util.Locale.ROOT)}, pero llegó $detail"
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

    /**
     * R42-AUD07: Resolve Android AudioFormat PCM encoding strictly from an explicit typed
     * encoding integer (C.ENCODING_PCM_* / AudioFormat.ENCODING_PCM_*). Never guesses
     * ENCODING_PCM_FLOAT for 32-bit integer PCM; returns null when unknown so callers
     * report UNKNOWN_FORMAT_ELIGIBILITY.
     */
    fun resolveAndroidSpatializerEncoding(pcmEncoding: Int?): Int? = when (pcmEncoding) {
        AudioFormat.ENCODING_PCM_16BIT -> AudioFormat.ENCODING_PCM_16BIT
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> AudioFormat.ENCODING_PCM_24BIT_PACKED
        AudioFormat.ENCODING_PCM_32BIT -> AudioFormat.ENCODING_PCM_32BIT
        AudioFormat.ENCODING_PCM_FLOAT -> AudioFormat.ENCODING_PCM_FLOAT
        else -> null
    }

    fun inspectSpatializer(
        audioManager: AudioManager?,
        audioAttributes: AudioAttributes?,
        audioFormat: AudioFormat?,
        appRequestedNeverSpatialize: Boolean,
    ): Pair<SystemSpatializerState, String?> {
        if (Build.VERSION.SDK_INT < 32) return SystemSpatializerState.NOT_SUPPORTED_BELOW_API_32 to null
        if (appRequestedNeverSpatialize) {
            return SystemSpatializerState.DISABLED_BY_APP_TRANSPARENT_POLICY to
                "Michi solicita omitir la espacialización"
        }
        val sp = runCatching { audioManager?.spatializer }.getOrNull()
            ?: return SystemSpatializerState.INACTIVE_OR_UNAVAILABLE to null
        val available = runCatching { sp.isAvailable }.getOrDefault(false)
        val enabled = runCatching { sp.isEnabled }.getOrDefault(false)
        if (!available || !enabled) {
            return SystemSpatializerState.INACTIVE_OR_UNAVAILABLE to null
        }
        if (audioAttributes == null || audioFormat == null) {
            return SystemSpatializerState.UNKNOWN_FORMAT_ELIGIBILITY to
                "Espacialización habilitada · elegibilidad de formato desconocida"
        }
        val compatible = runCatching { sp.canBeSpatialized(audioAttributes, audioFormat) }.getOrDefault(false)
        return if (compatible) {
            SystemSpatializerState.ENABLED_FORMAT_COMPATIBLE to
                "Espacialización habilitada · formato compatible"
        } else {
            SystemSpatializerState.INACTIVE_OR_UNAVAILABLE to null
        }
    }
}
