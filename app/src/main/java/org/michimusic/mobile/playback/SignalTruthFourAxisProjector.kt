package org.michimusic.mobile.playback

import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.SignalEvidenceType
import org.michimusic.core.models.SignalTruthEpistemicClass

/** The four independent questions answered by the Signal Truth header.
 * This is a projection of receipts already admitted by the live graph. It never
 * interrogates hardware or upgrades a configured stage to observed status.
 */
internal data class SignalTruthAxis(
    val title: String,
    val value: String,
    val evidence: SignalEvidenceType,
    val caveat: String,
    val epistemicClass: SignalTruthEpistemicClass = when (evidence) {
        SignalEvidenceType.OBSERVED -> SignalTruthEpistemicClass.E4_OBSERVED
        SignalEvidenceType.CONFIGURED -> SignalTruthEpistemicClass.E3_CONFIGURED
        SignalEvidenceType.DECLARED -> SignalTruthEpistemicClass.E1_DECLARED
        SignalEvidenceType.UNKNOWN -> SignalTruthEpistemicClass.E9_UNKNOWN
    },
)

internal data class SignalTruthFourAxisSummary(
    val source: SignalTruthAxis,
    val processing: SignalTruthAxis,
    val conversion: SignalTruthAxis,
    val boundary: SignalTruthAxis,
) {
    val axes: List<SignalTruthAxis> get() = listOf(source, processing, conversion, boundary)
}

internal object SignalTruthFourAxisProjector {
    fun project(
        observation: AudioSignalObservation,
        graph: SignalGraphUi,
        remoteSourceVerdict: org.michimusic.player.RemoteSourceTruthVerdict? = null,
        spatializerDetail: String? = null,
        halAssessmentExplanation: String? = null,
    ): SignalTruthFourAxisSummary {
        fun stage(id: String) = graph.nodes.firstOrNull { it.stableId == id }
        val sourceNode = stage("main:source")
        val format = observation.sourceFormat
        val sourceReady = format != null &&
            (format.codec.isNotBlank() || format.sampleRate > 0) &&
            sourceNode != null && sourceNode.evidenceType != SignalEvidenceType.UNKNOWN
        val sourceDeclaredFromGraph = !sourceReady && sourceNode != null &&
            sourceNode.evidenceType != SignalEvidenceType.UNKNOWN && sourceNode.summary.isNotBlank()
        val sourceText = when {
            sourceReady -> {
                val rawCodec = format!!.codec.trim().substringAfterLast('/').lowercase(java.util.Locale.ROOT)
                val codec = when {
                    rawCodec.isBlank() -> "Códec no identificado"
                    rawCodec == "mpeg" || rawCodec == "mp3" -> "MP3"
                    rawCodec == "mp4a-latm" || rawCodec == "aac" -> "AAC"
                    rawCodec == "flac" || rawCodec == "alac" || rawCodec == "opus" || rawCodec == "wav" ||
                        rawCodec == "aiff" || rawCodec == "vorbis" || rawCodec == "dsd" ->
                        rawCodec.uppercase(java.util.Locale.ROOT)
                    else -> format.codec.trim().uppercase(java.util.Locale.ROOT)
                }
                val hz = format.sampleRate.takeIf { it > 0 }?.let { rate ->
                    " · ${formatSignalRateKhz(rate)}"
                } ?: ""
                val bits = format.bitDepth.takeIf { it > 0 }?.let { " · $it bits" } ?: ""
                "$codec$hz$bits"
            }
            sourceDeclaredFromGraph -> sourceNode!!.summary
            else -> "Formato de origen no disponible"
        }
        val transcodeDeclared = remoteSourceVerdict?.takeIf {
            it.deliveryKind == org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_DECLARED
        }
        val transcodeSilent = remoteSourceVerdict?.takeIf {
            it.deliveryKind == org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED
        }
        val receivedFormatUnverified = remoteSourceVerdict?.takeIf {
            it.deliveryKind == org.michimusic.player.RemotePlayDeliveryKind.RECEIVED_FORMAT_CONFIRMED_UNVERIFIED
        }
        val serverDeclaredDirect = remoteSourceVerdict?.takeIf {
            it.deliveryKind == org.michimusic.player.RemotePlayDeliveryKind.SERVER_DECLARED_DIRECT_PLAY
        }
        val localOrUnattributed = remoteSourceVerdict?.takeIf {
            it.deliveryKind == org.michimusic.player.RemotePlayDeliveryKind.LOCAL_OR_UNATTRIBUTED_DISCREPANCY
        }
        val remuxLossless = remoteSourceVerdict?.takeIf {
            it.deliveryKind == org.michimusic.player.RemotePlayDeliveryKind.REMUX_LOSSLESS_CONTAINER_CHANGE
        }
        val sourceAxis = SignalTruthAxis(
            "Origen",
            when {
                transcodeSilent != null -> "$sourceText · entrega distinta"
                transcodeDeclared != null -> "$sourceText · transcodificado declarado"
                localOrUnattributed != null -> "$sourceText · discrepancia no atribuida"
                remuxLossless != null -> "$sourceText · remux sin pérdida"
                serverDeclaredDirect != null -> "$sourceText · direct play declarado"
                receivedFormatUnverified != null -> "$sourceText · formato confirmado"
                else -> sourceText
            },
            when {
                sourceReady || sourceDeclaredFromGraph -> sourceNode!!.evidenceType
                else -> SignalEvidenceType.UNKNOWN
            },
            when {
                transcodeSilent != null -> "Inferencia por entrada recibida: ${transcodeSilent.technicalDetail}"
                transcodeDeclared != null -> "Declarado por el servidor: ${transcodeDeclared.technicalDetail}"
                localOrUnattributed != null -> "Causa no atribuida al servidor: ${localOrUnattributed.technicalDetail}"
                remuxLossless != null -> "Remux declarado por protocolo: ${remuxLossless.technicalDetail}"
                serverDeclaredDirect != null ->
                    "Direct Play declarado por servidor (${serverDeclaredDirect.technicalDetail}); no prueba identidad independiente de muestras."
                receivedFormatUnverified != null ->
                    "Formato recibido confirmado (${receivedFormatUnverified.technicalDetail}); entrega directa no verificada sin evidencia del servidor."
                else -> "El contenedor o los metadatos no demuestran la identidad de los bits decodificados."
            },
        )

        // Android session effects are not receipts of PCM in the app. The RTP
        // branch must never inherit the local headphone PEQ / Android EQ.
        val dspNodes = when (graph.destination) {
            SignalDestination.LOCAL -> graph.nodes.filter {
                it.stableId in setOf("main:replaygain", "main:peq",
                    "main:crossfeed", "main:src", "main:quantization")
            }
            SignalDestination.MICHI_STREAM -> graph.nodes.filter {
                it.stableId == "main:replaygain"
            }
            SignalDestination.REMOTE_HOST -> emptyList()
        }
        val applied = dspNodes.filter {
            it.evidenceType == SignalEvidenceType.OBSERVED && it.effectiveTransformation
        }
        val observedPassThrough = dspNodes.filter {
            it.evidenceType == SignalEvidenceType.OBSERVED && !it.effectiveTransformation
        }
        val configured = dspNodes.filter { it.evidenceType == SignalEvidenceType.CONFIGURED }
        val otherSettings = graph.nodes.filter {
            it.stableId in setOf("main:preamp", "main:headroom", "main:eq", "main:bass", "main:virtualizer") &&
                it.evidenceType == SignalEvidenceType.CONFIGURED
        } + graph.controls.filter {
            it.stableId in setOf("settings:eq", "settings:bass", "settings:virtualizer") &&
                it.evidenceType == SignalEvidenceType.CONFIGURED &&
                it.isActiveEffect
        }
        val processingAxis = when {
            graph.destination == SignalDestination.REMOTE_HOST -> SignalTruthAxis(
                "Procesamiento", "DSP del host remoto desconocido", SignalEvidenceType.UNKNOWN,
                "La aplicación no observa las muestras ni los efectos del host.",
            )
            applied.isNotEmpty() -> SignalTruthAxis(
                "Procesamiento", applied.joinToString(" + ") { it.label } + " · PCM procesado",
                SignalEvidenceType.OBSERVED,
                "Observado en procesadores del teléfono, no en AudioTrack ni DAC; otros efectos pueden estar configurados.",
            )
            configured.isNotEmpty() || otherSettings.isNotEmpty() -> SignalTruthAxis(
                "Procesamiento", "Efectos configurados; PCM no confirmado",
                SignalEvidenceType.CONFIGURED,
                "Una preferencia o modo DSP no es un recibo de muestras procesadas.",
            )
            observedPassThrough.isNotEmpty() -> SignalTruthAxis(
                "Procesamiento", "Paso PCM sin transformación efectiva", SignalEvidenceType.OBSERVED,
                "ReplayGain/preamp en bypass o ganancia unitaria: no es una transformación y no confirma AudioTrack ni DAC.",
            )
            else -> SignalTruthAxis(
                "Procesamiento", "Sin DSP local acreditado", SignalEvidenceType.UNKNOWN,
                "No equivale a bit-perfect ni demuestra ausencia de efectos Android/OEM.",
            )
        }

        val decoded = observation.decodedFormat
        val output = observation.outputConfig
        val decodedObserved = observation.decodedObservedAtMs > 0L &&
            decoded != null && decoded.sampleRate > 0
        val outputObserved = observation.outputObservedAtMs > 0L &&
            output != null && output.sampleRate > 0
        val conversionAxis = when {
            graph.destination == SignalDestination.REMOTE_HOST -> SignalTruthAxis(
                "Conversión", "Formato del host remoto desconocido", SignalEvidenceType.UNKNOWN,
                "No aplicar la configuración de AudioTrack del teléfono a un host externo.",
            )
            graph.destination == SignalDestination.MICHI_STREAM -> SignalTruthAxis(
                "Conversión", "Formato RTP del receptor no verificado", SignalEvidenceType.UNKNOWN,
                "La tasa del PCM local no certifica decodificación ni playout remoto.",
            )
            !decodedObserved || !outputObserved -> SignalTruthAxis(
                "Conversión", "Sin comparación válida de PCM / AudioTrack", SignalEvidenceType.UNKNOWN,
                "Se requieren ambas observaciones actuales de formato.",
            )
            decoded!!.sampleRate != output!!.sampleRate -> SignalTruthAxis(
                "Conversión", "${formatSignalRateRange(decoded.sampleRate, output.sampleRate)} · causa no atribuida",
                SignalEvidenceType.OBSERVED,
                run {
                    val base = "Diferencia entre formatos observados; no identifica qué etapa remuestreó ni el DAC físico"
                    if (spatializerDetail != null) "$base · $spatializerDetail" else "$base."
                },
            )
            else -> SignalTruthAxis(
                "Conversión", "${formatSignalRateKhz(decoded.sampleRate)} hasta entrada de AudioTrack",
                SignalEvidenceType.OBSERVED,
                run {
                    val (bdState, bdNote) = org.michimusic.player.SignalTruthE2eIntegrityAuditor.evaluateBitDepthIntegrity(
                        sourceBitDepth = observation.sourceFormat?.bitDepth,
                        decodedBitDepth = decoded.bitDepth,
                        outputBitDepth = output.bitDepth,
                        outputIsFloat32 = output.codec.contains("float", ignoreCase = true) || output.codec.contains("f32", ignoreCase = true),
                        decodedIsFloat32 = decoded.codec.contains("float", ignoreCase = true) || decoded.codec.contains("f32", ignoreCase = true),
                        sourceIsFloat32 = observation.sourceFormat?.codec?.let {
                            it.contains("float", ignoreCase = true) || it.contains("f32", ignoreCase = true)
                        } == true,
                    )
                    val base = if (bdState in setOf(org.michimusic.player.PipelineBitDepthIntegrity.TRUNCATED_BY_PLAYER_PIPELINE,
                        org.michimusic.player.PipelineBitDepthIntegrity.FLOAT32_QUANTIZES_INT32_MANTISSA) && bdNote != null) bdNote
                        else "Coincidencia de tasas, no identidad de bits ni reloj físico verificado."
                    if (spatializerDetail != null) "$base · $spatializerDetail" else base
                },
            )
        }

        val boundaryAxis = when (graph.destination) {
            SignalDestination.MICHI_STREAM -> {
                val sent = stage("rtp:rtp")?.evidenceType == SignalEvidenceType.OBSERVED
                SignalTruthAxis("Última frontera",
                    if (sent) "UDP enviado desde el teléfono" else "Envío RTP no confirmado",
                    if (sent) SignalEvidenceType.OBSERVED else SignalEvidenceType.UNKNOWN,
                    "Recepción, reproducción y DAC remoto siguen sin verificar.")
            }
            SignalDestination.REMOTE_HOST -> SignalTruthAxis(
                "Última frontera", "Control de host remoto", SignalEvidenceType.UNKNOWN,
                "No hay telemetría de salida física del host.",
            )
            SignalDestination.LOCAL -> {
                val route = stage("main:route")?.evidenceType == SignalEvidenceType.OBSERVED
                val audioTrack = stage("main:audio-track")?.evidenceType == SignalEvidenceType.OBSERVED
                val usbfs = stage("main:usbfs-transport")?.evidenceType == SignalEvidenceType.OBSERVED
                SignalTruthAxis("Última frontera", when {
                    route -> "Ruta Android observada"
                    audioTrack -> "Entrada AudioTrack observada"
                    usbfs -> "Salida USBFS observada en el host"
                    else -> "Salida Android sin observación válida"
                }, if (route || audioTrack || usbfs) SignalEvidenceType.OBSERVED else SignalEvidenceType.UNKNOWN,
                    run {
                        val base = "Ni la ruta, AudioTrack ni la finalización de frames del host USBFS certifican el formato o los bits entregados al DAC físico."
                        if (!halAssessmentExplanation.isNullOrBlank()) "$base $halAssessmentExplanation" else base
                    })
            }
        }
        return SignalTruthFourAxisSummary(sourceAxis, processingAxis, conversionAxis, boundaryAxis)
    }
}
