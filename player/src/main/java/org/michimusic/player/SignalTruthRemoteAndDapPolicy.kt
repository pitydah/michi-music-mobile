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
    RECEIVED_FORMAT_CONFIRMED_UNVERIFIED,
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
    val media3ObservedSampleRateHz: Int? = null,
    val media3ObservedBitDepth: Int? = null,
)

data class RemoteSourceTruthVerdict(
    val deliveryKind: RemotePlayDeliveryKind,
    val isLosslessPreservedFromServer: Boolean?,
    val headline: String,
    val technicalDetail: String,
)

object SignalTruthRemoteSourceTriangulator {
    private val losslessTags = setOf("flac", "alac", "wav", "wave", "aiff", "aif", "wv", "wavpack", "ape", "pcm")
    private val losslessMimes = setOf("audio/flac", "audio/x-flac", "audio/alac", "audio/wav", "audio/x-wav", "audio/aiff", "audio/x-aiff", "audio/raw")
    private val lossyMimes = setOf(
        "audio/mpeg", "audio/mp3", "audio/mp4a-latm", "audio/aac", "audio/mp4",
        "audio/opus", "audio/vorbis", "audio/ogg", "audio/ac3", "audio/eac3",
    )

    private fun canonicalLosslessFamilyFromTag(tag: String?): String? = when (tag?.lowercase()?.trim()) {
        "flac" -> "flac"
        "alac" -> "alac"
        "wav", "wave" -> "wav"
        "aiff", "aif" -> "aiff"
        "pcm" -> "raw"
        else -> null
    }

    private fun canonicalLosslessFamilyFromMime(mime: String): String? = when (mime) {
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/alac" -> "alac"
        "audio/wav", "audio/x-wav" -> "wav"
        "audio/aiff", "audio/x-aiff" -> "aiff"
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
        val catalogIsLossless = input.catalogFormatTag?.lowercase()?.trim() in losslessTags
        val httpMime = input.httpResponseContentType?.substringBefore(';')?.lowercase()?.trim().orEmpty()
        val media3Mime = input.media3ObservedMime?.lowercase()?.trim().orEmpty()
        val effectiveMime = media3Mime.ifEmpty { httpMime }
        val observedLossy = media3Mime in lossyMimes || (media3Mime.isEmpty() && httpMime in lossyMimes)
        val observedLossless = media3Mime in losslessMimes || (media3Mime.isEmpty() && httpMime in losslessMimes)
        val jellyfinDirectStream =
            input.protocol == RemoteServerProtocol.JELLYFIN &&
                input.jellyfinPlayMethod.equals("DirectStream", ignoreCase = true)
        val jellyfinDirectPlay =
            input.protocol == RemoteServerProtocol.JELLYFIN &&
                input.jellyfinPlayMethod.equals("DirectPlay", ignoreCase = true)
        val hasAudioTranscodeReason = input.serverTranscodeReasons.any {
            it.contains("Audio", ignoreCase = true) ||
                (it.contains("Codec", ignoreCase = true) && !it.contains("Video", ignoreCase = true))
        }
        val jellyfinDirectStreamAudioTranscode = jellyfinDirectStream &&
            (!observedLossless || hasAudioTranscodeReason)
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
        // Validate sample rate, bit depth, and lossless family BEFORE allowing REMUX or DIRECT_PLAY_VERIFIED.
        if (observedLossless || (observedLossy && !catalogIsLossless)) {
            if (input.catalogSampleRateHz != null && input.media3ObservedSampleRateHz != null &&
                input.media3ObservedSampleRateHz != input.catalogSampleRateHz
            ) {
                val isDown = input.media3ObservedSampleRateHz < input.catalogSampleRateHz
                val headline = if (isDown) "Frecuencia reducida antes del decodificador local"
                    else "Remuestreo detectado antes del decodificador local"
                return RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, false,
                    headline,
                    "Catálogo: ${input.catalogSampleRateHz} Hz -> Recibido: ${input.media3ObservedSampleRateHz} Hz",
                )
            }
            if (catalogIsLossless &&
                input.catalogBitDepth != null && input.catalogBitDepth > 0 &&
                input.media3ObservedBitDepth != null && input.media3ObservedBitDepth > 0 &&
                input.media3ObservedBitDepth < input.catalogBitDepth
            ) {
                return RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, false,
                    "Integridad no preservada: profundidad reducida",
                    "Catálogo: ${input.catalogBitDepth} bits -> Recibido: ${input.media3ObservedBitDepth} bits",
                )
            }
            if (catalogIsLossless && observedLossless) {
                val catalogFamily = canonicalLosslessFamilyFromTag(input.catalogFormatTag)
                val observedFamily = canonicalLosslessFamilyFromMime(effectiveMime)
                if (catalogFamily != null && observedFamily != null && catalogFamily != observedFamily) {
                    return RemoteSourceTruthVerdict(
                        RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, null,
                        "Contenedor o códec distinto recibido ($effectiveMime)",
                        "Catálogo: ${input.catalogFormatTag?.uppercase()} -> Recibido: $effectiveMime (familia lossless distinta)",
                    )
                }
            }
            // Only treat container remux as lossless when protocol explicitly declares DirectStream AND checks passed.
            if (jellyfinDirectStream && observedLossless && !hasAudioTranscodeReason) {
                return RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.REMUX_LOSSLESS_CONTAINER_CHANGE,
                    catalogIsLossless,
                    "Remux sin pérdida en contenedor",
                    "Stream recibido: $effectiveMime",
                )
            }
            val serverConfirmedDirect = input.serverDeclaredDirectPlay == true ||
                (jellyfinDirectPlay && !hasAudioTranscodeReason)
            return if (serverConfirmedDirect) {
                RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.DIRECT_PLAY_VERIFIED,
                    if (catalogIsLossless) observedLossless else false,
                    "Direct Play verificado en recepción local",
                    "Stream recibido: $effectiveMime",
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
    fun assess(sourceSampleRateHz: Int, probe: AAudioHardwareProbeSnapshot?): DapAndAAudioOutputAssessment {
        if (probe == null || probe.apiLevel < 34 || probe.hardwareSampleRateHz == null || probe.hardwareSampleRateHz <= 0) {
            return DapAndAAudioOutputAssessment(
                null, false,
                "Tasa nativa entregada a Android; bypass OEM de DAP o ausencia de SRC HAL no verificables sin sonda API 34+.",
            )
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
