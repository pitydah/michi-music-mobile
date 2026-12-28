package org.michimusic.player

enum class RemoteServerProtocol {
    LOCAL_FILE,
    UNKNOWN_REMOTE,
    SUBSONIC_LEGACY,
    OPENSUBSONIC_WITH_TRANSCODING_EXT,
    JELLYFIN,
}

enum class RemotePlayDeliveryKind {
    DIRECT_PLAY_VERIFIED,
    SERVER_DECLARED_DIRECT_PLAY,
    RECEIVED_FORMAT_CONFIRMED_UNVERIFIED,
    LOCAL_OR_UNATTRIBUTED_DISCREPANCY,
    REMUX_LOSSLESS_CONTAINER_CHANGE,
    SERVER_TRANSCODED_DECLARED,
    SERVER_TRANSCODED_SILENT_DETECTED,
    UNVERIFIED_PENDING_STREAM,
}

data class RemoteSourceTriangulationInput(
    val protocol: RemoteServerProtocol,
    val catalogFormatTag: String?,
    val catalogSampleRateHz: Int?,
    val catalogBitDepth: Int?,
    val serverDeclaredDirectPlay: Boolean?,
    val jellyfinPlayMethod: String? = null,
    val serverTranscodeReasons: List<String> = emptyList(),
    val httpResponseContentType: String? = null,
    val media3ObservedMime: String? = null,
    /** Decoded PCM sample rate observed locally (NOT encoded input). */
    val media3ObservedSampleRateHz: Int? = null,
    /** Decoded PCM bit depth observed locally (NOT encoded input). */
    val media3ObservedBitDepth: Int? = null,
    /** Encoded input stream sample rate when known from source format/header (null = unknown). */
    val encodedInputSampleRateHz: Int? = null,
    /** Encoded input stream bit depth when known from STREAMINFO/header/raw PCM (null = unknown). */
    val encodedInputBitDepth: Int? = null,
)

data class RemoteSourceTruthVerdict(
    val deliveryKind: RemotePlayDeliveryKind,
    val isLosslessPreservedFromServer: Boolean?,
    val headline: String,
    val technicalDetail: String,
)

object SignalTruthRemoteSourceTriangulator {
    private val losslessTags = setOf("flac", "alac", "wav", "wave", "aiff", "aif", "wv", "wavpack", "ape", "pcm", "raw")
    private val losslessMimes = setOf(
        "audio/flac", "audio/x-flac", "audio/alac", "audio/wav", "audio/x-wav",
        "audio/aiff", "audio/x-aiff", "audio/raw",
        "audio/x-wavpack", "audio/wavpack", "audio/x-ape", "audio/ape",
    )
    private val lossyMimes = setOf(
        "audio/mpeg", "audio/mp3", "audio/mp4a-latm", "audio/aac",
        "audio/opus", "audio/vorbis", "audio/ac3", "audio/eac3",
    )
    /** Containers whose MIME alone does not determine codec or losslessness (e.g. ALAC in mp4, FLAC in ogg). */
    private val ambiguousContainerMimes = setOf("audio/mp4", "audio/ogg", "video/mp4", "application/ogg")

    private fun canonicalLosslessFamilyFromTag(tag: String?): String? = when (tag?.lowercase()?.trim()) {
        "flac" -> "flac"
        "alac" -> "alac"
        "wav", "wave" -> "wav"
        "aiff", "aif" -> "aiff"
        "wv", "wavpack" -> "wavpack"
        "ape" -> "ape"
        "pcm", "raw" -> "raw"
        else -> null
    }

    private fun canonicalLosslessFamilyFromMime(mime: String): String? = when (mime) {
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/alac" -> "alac"
        "audio/wav", "audio/x-wav" -> "wav"
        "audio/aiff", "audio/x-aiff" -> "aiff"
        "audio/x-wavpack", "audio/wavpack" -> "wavpack"
        "audio/x-ape", "audio/ape" -> "ape"
        "audio/raw" -> "raw"
        else -> null
    }

    fun evaluate(input: RemoteSourceTriangulationInput): RemoteSourceTruthVerdict {
        if (input.protocol == RemoteServerProtocol.LOCAL_FILE) {
            return RemoteSourceTruthVerdict(
                RemotePlayDeliveryKind.DIRECT_PLAY_VERIFIED, null,
                "Archivo local", "Lectura directa sin servidor intermedio",
            )
        }
        val catalogFamily = canonicalLosslessFamilyFromTag(input.catalogFormatTag)
        val catalogIsLossless = input.catalogFormatTag?.lowercase()?.trim() in losslessTags
        val httpMime = input.httpResponseContentType?.substringBefore(';')?.lowercase()?.trim().orEmpty()
        val media3Mime = input.media3ObservedMime?.lowercase()?.trim().orEmpty()
        val effectiveMime = media3Mime.ifEmpty { httpMime }
        val isAmbiguousContainer = media3Mime in ambiguousContainerMimes ||
            (media3Mime.isEmpty() && httpMime in ambiguousContainerMimes)
        val observedLossy = media3Mime in lossyMimes || (media3Mime.isEmpty() && httpMime in lossyMimes)
        val observedLossless = media3Mime in losslessMimes || (media3Mime.isEmpty() && httpMime in losslessMimes)
        val jellyfinDirectStream =
            input.protocol == RemoteServerProtocol.JELLYFIN &&
                input.jellyfinPlayMethod.equals("DirectStream", ignoreCase = true)
        val jellyfinDirectPlay =
            input.protocol == RemoteServerProtocol.JELLYFIN &&
                input.jellyfinPlayMethod.equals("DirectPlay", ignoreCase = true)
        val hasAudioTranscodeReason = input.serverTranscodeReasons.any { raw ->
            val r = raw.trim().lowercase(java.util.Locale.ROOT)
            r.contains("audio") || r == "directplayerror"
        }
        // R46-AUD01: Only an explicit audio transcode reason declares DirectStream audio transcoding;
        // missing/ambiguous MIME alone never infers transcoding (lossy-on-lossless is handled explicitly below).
        val jellyfinDirectStreamAudioTranscode = jellyfinDirectStream && hasAudioTranscodeReason
        val reasonsLabel = input.serverTranscodeReasons.filter { it.isNotBlank() }
            .joinToString(", ").ifBlank { "motivo no declarado por el servidor" }

        if (catalogIsLossless && observedLossy) {
            val declared = input.serverDeclaredDirectPlay == false || jellyfinDirectStreamAudioTranscode
            val kind = if (declared) RemotePlayDeliveryKind.SERVER_TRANSCODED_DECLARED
                else RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED
            return RemoteSourceTruthVerdict(
                kind, false,
                "Transcodificado por servidor ($effectiveMime)",
                "Catálogo: ${input.catalogFormatTag?.uppercase()} -> Recibido: $effectiveMime ($reasonsLabel)",
            )
        }
        if (input.serverDeclaredDirectPlay == false || jellyfinDirectStreamAudioTranscode) {
            return RemoteSourceTruthVerdict(
                RemotePlayDeliveryKind.SERVER_TRANSCODED_DECLARED, false,
                "Servidor declaró transcodificación",
                "Protocolo ${input.protocol.name} ($reasonsLabel)",
            )
        }
        // R45-AUD03: Never classify ambiguous container MIMEs (mp4/ogg) as lossy or verified direct play.
        if (isAmbiguousContainer) {
            return RemoteSourceTruthVerdict(
                RemotePlayDeliveryKind.UNVERIFIED_PENDING_STREAM, null,
                "Contenedor ambiguo ($effectiveMime); esperando códec de audio real",
                "El MIME del contenedor no determina por sí solo si el audio es lossless o con pérdida",
            )
        }
        // Validate encoded input first (causal server attribution), then compare decoded PCM separately.
        if (observedLossless || (observedLossy && !catalogIsLossless)) {
            val observedFamily = canonicalLosslessFamilyFromMime(effectiveMime)
            // R45-AUD03: WAV/AIFF -> audio/raw is compatible with PCM extraction, NOT a transcode.
            val rawCompatibleWithCatalog = observedFamily == "raw" && catalogFamily in setOf("wav", "aiff", "raw")
            if (catalogIsLossless && observedFamily == "raw" && !rawCompatibleWithCatalog) {
                return RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.LOCAL_OR_UNATTRIBUTED_DISCREPANCY, null,
                    "Flujo PCM raw recibido; origen de decodificación no atribuido al servidor",
                    "Catálogo: ${input.catalogFormatTag?.uppercase()} -> Observado: audio/raw (requiere evidencia de origen del PCM)",
                )
            }
            if (input.catalogSampleRateHz != null && input.encodedInputSampleRateHz != null &&
                input.encodedInputSampleRateHz > 0 &&
                input.encodedInputSampleRateHz != input.catalogSampleRateHz
            ) {
                val isDown = input.encodedInputSampleRateHz < input.catalogSampleRateHz
                val headline = if (isDown) "Frecuencia reducida antes del decodificador local"
                    else "Remuestreo detectado antes del decodificador local"
                return RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, false,
                    headline,
                    "Catálogo: ${input.catalogSampleRateHz} Hz -> Entrada codificada: ${input.encodedInputSampleRateHz} Hz",
                )
            }
            if (catalogIsLossless &&
                input.catalogBitDepth != null && input.catalogBitDepth > 0 &&
                input.encodedInputBitDepth != null && input.encodedInputBitDepth > 0 &&
                input.encodedInputBitDepth < input.catalogBitDepth
            ) {
                return RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, false,
                    "Integridad no preservada: profundidad reducida en entrada",
                    "Catálogo: ${input.catalogBitDepth} bits -> Entrada codificada: ${input.encodedInputBitDepth} bits",
                )
            }
            if (catalogIsLossless && observedLossless && !rawCompatibleWithCatalog) {
                if (catalogFamily != null && observedFamily != null && catalogFamily != observedFamily) {
                    return RemoteSourceTruthVerdict(
                        RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, null,
                        "Contenedor o códec distinto recibido ($effectiveMime)",
                        "Catálogo: ${input.catalogFormatTag?.uppercase()} -> Recibido: $effectiveMime (familia lossless distinta)",
                    )
                }
            }
            // R45-AUD02: Decoded PCM mismatches MUST NOT blame the server when encoded input matches or is unknown.
            val decodedRateMismatch = input.catalogSampleRateHz != null &&
                input.media3ObservedSampleRateHz != null &&
                input.media3ObservedSampleRateHz > 0 &&
                input.media3ObservedSampleRateHz != input.catalogSampleRateHz
            val decodedDepthDrop = catalogIsLossless &&
                input.catalogBitDepth != null && input.catalogBitDepth > 0 &&
                input.media3ObservedBitDepth != null && input.media3ObservedBitDepth > 0 &&
                input.media3ObservedBitDepth < input.catalogBitDepth
            if (decodedRateMismatch || decodedDepthDrop) {
                val detail = buildString {
                    if (decodedRateMismatch) append("Catálogo: ${input.catalogSampleRateHz} Hz -> PCM decodificado: ${input.media3ObservedSampleRateHz} Hz")
                    if (decodedRateMismatch && decodedDepthDrop) append(" · ")
                    if (decodedDepthDrop) append("Catálogo: ${input.catalogBitDepth} bits -> PCM decodificado: ${input.media3ObservedBitDepth} bits")
                    if (input.encodedInputBitDepth == null && input.encodedInputSampleRateHz == null) {
                        append(" (entrada codificada sin propiedades verificadas)")
                    }
                }
                return RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.LOCAL_OR_UNATTRIBUTED_DISCREPANCY, null,
                    "Discrepancia local o de causa no atribuida",
                    detail,
                )
            }
            // R46-AUD02: Declared remux does not prove sample-for-sample identity without independent verification.
            if (jellyfinDirectStream && observedLossless && !hasAudioTranscodeReason) {
                return RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.REMUX_LOSSLESS_CONTAINER_CHANGE,
                    null,
                    "Remux declarado sin pérdida en contenedor · identidad de muestras no verificada",
                    "Stream recibido: $effectiveMime; remux declarado sin verificación independiente de muestras",
                )
            }
            // R45-AUD04: A server declaration never independently proves sample-for-sample identity.
            val serverConfirmedDirect = input.serverDeclaredDirectPlay == true ||
                (jellyfinDirectPlay && !hasAudioTranscodeReason)
            return if (serverConfirmedDirect) {
                RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.SERVER_DECLARED_DIRECT_PLAY,
                    null,
                    "Direct Play declarado por servidor · identidad de muestras no verificada",
                    "Recibido: $effectiveMime; confirmación del servidor sin verificación independiente de muestras",
                )
            } else {
                RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.RECEIVED_FORMAT_CONFIRMED_UNVERIFIED,
                    null,
                    "Formato recibido confirmado · entrega directa no verificada",
                    "Recibido: $effectiveMime; mismo formato no demuestra identidad de muestras sin confirmación del servidor",
                )
            }
        }
        return RemoteSourceTruthVerdict(
            RemotePlayDeliveryKind.UNVERIFIED_PENDING_STREAM, null,
            "Pendiente de observar bytes del stream remoto",
            "Esperando respuesta HTTP y onDecoderInputFormat de Media3",
        )
    }
}

data class AAudioHardwareProbeSnapshot(
    val apiLevel: Int,
    val isMMapUsed: Boolean?,
    val isExclusiveSharingMode: Boolean?,
    val hardwareSampleRateHz: Int?,
    val hardwareFormatLabel: String?,
)

data class DapAndAAudioOutputAssessment(
    val halRateMatchesSource: Boolean?,
    val canClaimVerifiedBitPerfect: Boolean,
    val explanation: String,
)

object SignalTruthDapAndAAudioPolicy {
    fun assess(
        sourceSampleRateHz: Int,
        probe: AAudioHardwareProbeSnapshot?,
        audioTrackObservedRateHz: Int? = null,
    ): DapAndAAudioOutputAssessment {
        if (probe == null || probe.apiLevel < 34 || probe.hardwareSampleRateHz == null || probe.hardwareSampleRateHz <= 0) {
            val explanation = if (audioTrackObservedRateHz != null && audioTrackObservedRateHz > 0) {
                "Tasa observada en entrada de AudioTrack ($audioTrackObservedRateHz Hz); bypass OEM de DAP o ausencia de SRC HAL no verificables sin sonda API 34+."
            } else {
                "Entrada de AudioTrack no observada; tasa HAL y bypass OEM no comprobados sin sonda API 34+."
            }
            return DapAndAAudioOutputAssessment(null, false, explanation)
        }
        val matches = probe.hardwareSampleRateHz == sourceSampleRateHz
        return if (matches) {
            DapAndAAudioOutputAssessment(
                true, false,
                "Sonda AAudio API 34+ reporta HAL a ${probe.hardwareSampleRateHz} Hz (MMAP=${probe.isMMapUsed ?: "desconocido"}). Integridad en DAC no certificada por sí sola.",
            )
        } else {
            DapAndAAudioOutputAssessment(
                false, false,
                "Sonda AAudio API 34+ detecta remuestreo en HAL: fuente $sourceSampleRateHz Hz -> hardware ${probe.hardwareSampleRateHz} Hz.",
            )
        }
    }
}
