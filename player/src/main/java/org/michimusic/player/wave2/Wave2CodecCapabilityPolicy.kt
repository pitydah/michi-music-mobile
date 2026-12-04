package org.michimusic.player.wave2

/** Capability/selection policy only. It neither loads native libraries nor changes a decoder. */
enum class Wave2DecodeRoute {
    ANDROID_PLATFORM_FIRST,
    OPTIONAL_MEDIA3_FLAC_EXTENSION,
    OPTIONAL_MEDIA3_OPUS_EXTENSION,
    OPTIONAL_FFMPEG_FALLBACK,
    NEEDS_EXTRACTOR_AND_DECODER_VALIDATION,
    OUT_OF_SCOPE,
    UNKNOWN_FORMAT,
}

data class Wave2DecodeDecision(
    val container: String,
    val plannedRoute: Wave2DecodeRoute,
    val platformCandidateAvailable: Boolean,
    val note: String,
)

/** Do not conflate containers, bit depths, decoders and Bluetooth transport codecs. */
object Wave2CodecCapabilityPolicy {
    fun decide(fileExtension: String?): Wave2DecodeDecision {
        val ext = fileExtension.orEmpty().trim().removePrefix(".").lowercase(java.util.Locale.ROOT)
        return when (ext) {
            "flac" -> Wave2DecodeDecision("FLAC", Wave2DecodeRoute.ANDROID_PLATFORM_FIRST, true,
                "Priorizar Media3/plataforma. Extensión FLAC solo ante fallo medido del dispositivo.")
            "wav", "wave" -> Wave2DecodeDecision("WAV", Wave2DecodeRoute.ANDROID_PLATFORM_FIRST, true,
                "PCM sujeto a extractor y capacidades reales del dispositivo; Hi-Res no equivale a bit-perfect.")
            "opus", "ogg" -> Wave2DecodeDecision("Ogg/Opus (posible)", Wave2DecodeRoute.ANDROID_PLATFORM_FIRST, true,
                "El contenedor Ogg no prueba que su códec sea Opus; resolver del flujo, no del nombre.")
            "m4a", "mp4" -> Wave2DecodeDecision("MP4/M4A", Wave2DecodeRoute.ANDROID_PLATFORM_FIRST, true,
                "El contenedor puede incluir AAC o ALAC; identificar sample MIME y decoder observado.")
            "alac" -> Wave2DecodeDecision("ALAC", Wave2DecodeRoute.OPTIONAL_FFMPEG_FALLBACK, false,
                "Investigación: validar extractor, licencia, ABI, Media3 integration y PCM real antes de activar.")
            "aiff", "aif", "aifc" -> Wave2DecodeDecision("AIFF", Wave2DecodeRoute.NEEDS_EXTRACTOR_AND_DECODER_VALIDATION, false,
                "No basta FFmpeg para afirmar que Media3 extrae este contenedor.")
            "dsf", "dff", "dsd", "dop", "mqa" -> Wave2DecodeDecision(ext.uppercase(java.util.Locale.ROOT),
                Wave2DecodeRoute.OUT_OF_SCOPE, false, "Excluido por la política vigente de Michi Music Mobile.")
            else -> Wave2DecodeDecision(ext.ifBlank { "Desconocido" }, Wave2DecodeRoute.UNKNOWN_FORMAT, false,
                "Formato no certificado; no activar fallback nativo implícitamente.")
        }
    }

}
