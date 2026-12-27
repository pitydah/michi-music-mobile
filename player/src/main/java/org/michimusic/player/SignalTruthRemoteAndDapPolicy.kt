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
)

data class RemoteSourceTruthVerdict(
    val deliveryKind: RemotePlayDeliveryKind,
    val isLosslessPreservedFromServer: Boolean?,
    val headline: String,
    val technicalDetail: String,
)

object SignalTruthRemoteSourceTriangulator {
    private val losslessTags = setOf("flac", "alac", "wav", "wave", "aiff", "aif", "wv", "wavpack", "ape", "pcm")
    private val losslessMimes = setOf("audio/flac", "audio/x-flac", "audio/alac", "audio/wav", "audio/x-wav", "audio/aiff", "audio/raw")
    private val lossyMimes = setOf(
        "audio/mpeg", "audio/mp3", "audio/mp4a-latm", "audio/aac", "audio/mp4",
        "audio/opus", "audio/vorbis", "audio/ogg", "audio/ac3", "audio/eac3",
    )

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
        val observedLossy = media3Mime in lossyMimes || (media3Mime.isEmpty() && httpMime in lossyMimes)
        val observedLossless = media3Mime in losslessMimes || (media3Mime.isEmpty() && httpMime in losslessMimes)
        val jellyfinDirectStream =
            input.protocol == RemoteServerProtocol.JELLYFIN &&
                input.jellyfinPlayMethod.equals("DirectStream", ignoreCase = true)
        val hasAudioTranscodeReason = input.serverTranscodeReasons.any {
            it.contains("Audio", ignoreCase = true) || it.contains("Codec", ignoreCase = true)
        }
        val jellyfinDirectStreamAudioTranscode = jellyfinDirectStream &&
            (!observedLossless || hasAudioTranscodeReason)
        val reasonsLabel = input.serverTranscodeReasons.filter { it.isNotBlank() }
            .joinToString(", ").ifBlank { "motivo no declarado por el servidor" }

        if (catalogIsLossless && observedLossy) {
            val declared = input.serverDeclaredDirectPlay == false || jellyfinDirectStreamAudioTranscode
            val kind = if (declared) RemotePlayDeliveryKind.SERVER_TRANSCODED_DECLARED
                else RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED
            val effectiveMime = media3Mime.ifEmpty { httpMime }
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
        // DeepSeek LOW-8: Distinguish Jellyfin DirectStream lossless container remux from transcode.
        if (jellyfinDirectStream && observedLossless && !hasAudioTranscodeReason) {
            return RemoteSourceTruthVerdict(
                RemotePlayDeliveryKind.REMUX_LOSSLESS_CONTAINER_CHANGE,
                catalogIsLossless,
                "Remux sin pérdida en contenedor",
                "Stream recibido: ${media3Mime.ifEmpty { httpMime }}",
            )
        }
        // DeepSeek MED-4: Only accept explicitly classified lossless/lossy MIMEs as verified delivery.
        if (observedLossless || (observedLossy && !catalogIsLossless)) {
            val downsampled = input.catalogSampleRateHz != null &&
                input.media3ObservedSampleRateHz != null &&
                input.media3ObservedSampleRateHz < input.catalogSampleRateHz
            if (downsampled) {
                return RemoteSourceTruthVerdict(
                    RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, false,
                    "Frecuencia reducida antes del decodificador local",
                    "Catálogo: ${input.catalogSampleRateHz} Hz -> Recibido: ${input.media3ObservedSampleRateHz} Hz",
                )
            }
            return RemoteSourceTruthVerdict(
                RemotePlayDeliveryKind.DIRECT_PLAY_VERIFIED,
                if (catalogIsLossless) observedLossless else false,
                "Direct Play verificado en recepción local",
                "Stream recibido: ${media3Mime.ifEmpty { httpMime }}",
            )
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
