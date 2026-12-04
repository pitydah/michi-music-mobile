package org.michimusic.player.wave2

/**
 * R27.5-E (Responde pregunta abierta de R27.3 en deuda_tecnica.md):
 * Clasifica los IOException y errores de extracción/decodificación (especialmente variantes
 * AIFF-C legítimas rechazadas por MichiAiffCleanRoomExtractor) para mostrar copy honesto en UI
 * sin etiquetar falsamente archivos válidos como "corruptos" ni activar saltos automáticos inseguros.
 */
enum class CodecPlaybackErrorCategory {
    UNSUPPORTED_FORMAT_VARIANT,
    MALFORMED_OR_TRUNCATED_CONTAINER,
    STORAGE_OR_SAF_ACCESS_DENIED,
    DECODER_OR_OUTPUT_FAILURE,
}

data class CodecPlaybackErrorPresentation(
    val category: CodecPlaybackErrorCategory,
    val userMessage: String,
    val allowAutoSkipWithoutUserAction: Boolean = false,
)

object Wave2CodecFormatErrorPolicy {

    private val unsupportedVariantMarkers = listOf(
        "unsupported aiff",
        "unsupported compression",
        "fl32",
        "fl64",
        "mac3",
        "blocksize",
        "comm after ssnd",
        "ssnd before comm",
        "header exceeds",
        "chunk limit",
        "alac decoder unavailable",
        "32-bit flac",
    )

    private val storageAccessMarkers = listOf(
        "permission denied",
        "securityexception",
        "filenotfound",
        "enoent",
        "saf",
        "revoked",
        "openassetfiledescriptor",
    )

    private val malformedMarkers = listOf(
        "truncated",
        "eof",
        "invalid form",
        "invalid comm",
        "sample rate",
        "non-finite",
        "nan",
        "corrupt",
        "malformed",
    )

    /** Throwable-first bridge for the caller's Media3/SAF error adapter.
     * Unknown IOException messages remain heuristic; do not infer file corruption
     * from a generic error or silently skip the current track.
     */
    fun classifyThrowable(
        failure: Throwable?,
        outputOrAudioTrackError: Boolean = false,
        unsupportedVariant: Boolean = false,
    ): CodecPlaybackErrorPresentation {
        val causes = generateSequence(failure) { previous ->
            previous.cause?.takeIf { it !== previous }
        }.take(8).toList()
        val storage = causes.any { it is SecurityException || it is java.io.FileNotFoundException }
        return if (unsupportedVariant && !storage && !outputOrAudioTrackError) {
            classify("unsupported compression", isStorageOrSecurityError = false)
        } else {
            classify(
                causes.firstOrNull()?.message,
                isOutputOrAudioTrackError = outputOrAudioTrackError,
                isStorageOrSecurityError = storage,
            )
        }
    }

    fun classify(
        errorMessage: String?,
        isOutputOrAudioTrackError: Boolean = false,
        isStorageOrSecurityError: Boolean = false,
    ): CodecPlaybackErrorPresentation {
        if (isOutputOrAudioTrackError) {
            return CodecPlaybackErrorPresentation(
                category = CodecPlaybackErrorCategory.DECODER_OR_OUTPUT_FAILURE,
                userMessage = "Error en la salida de audio o decodificador; pausa segura aplicada.",
                allowAutoSkipWithoutUserAction = false,
            )
        }
        val normalized = errorMessage.orEmpty().lowercase()
        if (isStorageOrSecurityError || storageAccessMarkers.any { normalized.contains(it) }) {
            return CodecPlaybackErrorPresentation(
                category = CodecPlaybackErrorCategory.STORAGE_OR_SAF_ACCESS_DENIED,
                userMessage = "No se pudo leer el archivo (permiso SAF revocado o archivo movido).",
                allowAutoSkipWithoutUserAction = false,
            )
        }
        if (unsupportedVariantMarkers.any { normalized.contains(it) }) {
            return CodecPlaybackErrorPresentation(
                category = CodecPlaybackErrorCategory.UNSUPPORTED_FORMAT_VARIANT,
                userMessage = "Variante o formato de audio no compatible en esta versión (el archivo no necesariamente está dañado).",
                allowAutoSkipWithoutUserAction = false,
            )
        }
        if (malformedMarkers.any { normalized.contains(it) }) {
            return CodecPlaybackErrorPresentation(
                category = CodecPlaybackErrorCategory.MALFORMED_OR_TRUNCATED_CONTAINER,
                userMessage = "El archivo de audio parece incompleto o con cabecera dañada.",
                allowAutoSkipWithoutUserAction = false,
            )
        }
        return CodecPlaybackErrorPresentation(
            category = CodecPlaybackErrorCategory.DECODER_OR_OUTPUT_FAILURE,
            userMessage = "No se pudo decodificar este archivo; reproducción pausada de forma segura.",
            allowAutoSkipWithoutUserAction = false,
        )
    }
}
