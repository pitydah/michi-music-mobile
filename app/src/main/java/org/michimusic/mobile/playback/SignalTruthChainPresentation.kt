package org.michimusic.mobile.playback

import org.michimusic.core.models.SignalEvidenceType

/** Presentation-only grouping. Never adds edges or turns preferences into facts. */
internal data class SignalChainSection(
    val branchId: String,
    val stages: List<SignalStageUi>,
)

/** Three-level R1.5 display model: semantic title -> readable value -> scope/evidence note. */
internal data class SignalStageDisplay(
    val title: String,
    val value: String,
    val context: String?,
)

internal object SignalTruthChainPresentation {
    /** Keep causal order; an interleaved branch must never be silently merged. */
    fun sections(stages: List<SignalStageUi>): List<SignalChainSection> {
        if (stages.isEmpty()) return emptyList()
        val result = mutableListOf<SignalChainSection>()
        for (stage in stages) {
            val last = result.lastOrNull()
            if (last != null && last.branchId == stage.branchId) {
                result[result.lastIndex] = last.copy(stages = last.stages + stage)
            } else {
                result += SignalChainSection(stage.branchId, listOf(stage))
            }
        }
        return result
    }

    fun branchTitle(branchId: String): String = when (branchId) {
        "rtp" -> "Rama Michi Stream · envío RTP"
        "local" -> "Rama local · AudioTrack"
        else -> "Ruta de señal"
    }

    fun label(stage: SignalStageUi): String = when (stage.stableId.substringAfterLast(':')) {
        "source" -> "Archivo original"
        "decode" -> "Decodificación PCM"
        "audio-track" -> "AudioTrack Android"
        "route" -> if (stage.evidenceType == SignalEvidenceType.OBSERVED &&
            stage.summary.isNotBlank() && stage.summary != "Ruta actual no confirmada") stage.summary
            else "Salida de audio"
        "physical" -> "Dispositivo final"
        else -> stage.label
    }

    /** A missing observation stays unknown; only the phrasing is condensed. */
    fun summary(stage: SignalStageUi): String = when {
        stage.evidenceType == SignalEvidenceType.UNKNOWN &&
            stage.stableId.endsWith(":decode") && stage.summary == "No observado" ->
            "PCM pendiente de observación"
        stage.evidenceType == SignalEvidenceType.UNKNOWN &&
            stage.stableId.endsWith(":physical") && stage.summary == "No verificado" ->
            "Formato físico no medido"
        stage.stableId.endsWith(":route") && stage.evidenceType == SignalEvidenceType.OBSERVED ->
            "Ruta observada"
        else -> stage.summary
    }

    /** Three-level display copy aligned to R1.5 §§16.2, 17.3 and the HTML mockup. */
    fun display(stage: SignalStageUi): SignalStageDisplay {
        val title = label(stage)
        val raw = stage.summary.trim()
        val id = stage.stableId.substringAfterLast(':')
        fun localizeRate(hz: Int): String = if (hz % 1000 == 0) "${hz / 1000} kHz"
            else String.format(java.util.Locale.forLanguageTag("es-CL"), "%.3f", hz / 1000.0)
                .trimEnd('0').trimEnd(',') + " kHz"
        val isLossySource = listOf("MP3", "AAC", "Opus", "Vorbis", "WMA", "ADPCM")
            .any { raw.contains(it, ignoreCase = true) }
        return when (id) {
            "source" -> when (stage.evidenceType) {
                SignalEvidenceType.DECLARED -> SignalStageDisplay(
                    title = title,
                    value = raw.replace(" (promedio)", "").replace(" (pico)", " (pico)"),
                    context = when {
                        isLossySource -> "Compresión con pérdida"
                        raw.contains("FLAC", true) || raw.contains("ALAC", true) || raw.contains("PCM", true) -> "Audio sin pérdida"
                        else -> "Metadatos declarados"
                    },
                )
                else -> SignalStageDisplay(title, raw.ifBlank { "Sin formato declarado" }, null)
            }
            "decode" -> when (stage.evidenceType) {
                SignalEvidenceType.OBSERVED -> {
                    val m = Regex("""PCM\s+(\d+)\s*/\s*([0-9.,]+)""").find(raw)
                    val formatted = if (m != null) {
                        val bits = m.groupValues[1]
                        val rate = m.groupValues[2].replace('.', ',')
                        "PCM · $bits bits · $rate kHz"
                    } else raw
                    SignalStageDisplay(title, formatted, "Observado en el decodificador")
                }
                else -> SignalStageDisplay(title, "Pendiente de observación", null)
            }
            "replaygain" -> {
                val localized = raw.replace(Regex("""([+-]\d+)\.(\d+)"""), "$1,$2")
                    .replace("-", "−")
                val value = localized
                    .replace(" · PCM procesado", " · Ganancia neta")
                    .replace(" · solicitado; sin recibo PCM", "")
                val context = when {
                    stage.evidenceType == SignalEvidenceType.OBSERVED && stage.effectiveTransformation ->
                        "Transformación aplicada"
                    stage.evidenceType == SignalEvidenceType.OBSERVED ->
                        if (raw.startsWith("Bypass", ignoreCase = true)) "Bypass observado"
                        else "Sin cambio de muestras"
                    else -> "Solicitado · sin recibo PCM"
                }
                SignalStageDisplay(title, value, context)
            }
            "audio-track" -> {
                val m = Regex("""(\d+)\s*Hz\s*·\s*(\d+\s*canal(?:es)?)\s*·\s*(\d+\s*bits)""").find(raw)
                val value = if (m != null) {
                    val rate = m.groupValues[1].toIntOrNull()?.let(::localizeRate) ?: "${m.groupValues[1]} Hz"
                    "$rate · ${m.groupValues[2]} · ${m.groupValues[3]}"
                } else raw.removePrefix("AudioTrack · ").substringBefore(" (configuración")
                val context = when (stage.evidenceType) {
                    SignalEvidenceType.OBSERVED -> "Observado en el motor"
                    SignalEvidenceType.CONFIGURED -> "Configuración del motor"
                    else -> "Sin lectura del motor"
                }
                SignalStageDisplay(title, value, context)
            }
            "route" -> when (stage.evidenceType) {
                SignalEvidenceType.OBSERVED -> SignalStageDisplay(title, "Ruta observada", null)
                else -> SignalStageDisplay(
                    title = title,
                    value = raw.ifBlank { "Salida Android sin identificar" },
                    context = stage.note?.takeIf { it.isNotBlank() },
                )
            }
            "physical" -> SignalStageDisplay(title, summary(stage), null)
            else -> {
                val ctx = when {
                    stage.effectiveTransformation -> "Transformación aplicada"
                    stage.evidenceType == SignalEvidenceType.OBSERVED -> "Observado"
                    stage.evidenceType == SignalEvidenceType.CONFIGURED -> "Configurado"
                    stage.evidenceType == SignalEvidenceType.DECLARED -> "Declarado"
                    else -> null
                }
                SignalStageDisplay(title, summary(stage), ctx)
            }
        }
    }

    fun actionLabel(action: SignalStageAction): String? = when (action) {
        SignalStageAction.NONE -> null
        SignalStageAction.OPEN_EQ -> "Editar ecualizador"
        SignalStageAction.REPLAY_GAIN -> "Ajustar ReplayGain"
        SignalStageAction.HEADPHONE_PROFILE -> "Elegir perfil"
        SignalStageAction.CROSSFEED -> "Ajustar crossfeed"
        SignalStageAction.SRC -> "Ajustar SRC"
        SignalStageAction.TPDF -> "Ajustar TPDF"
        SignalStageAction.USB_MIXER -> "Ajustar mezclador USB"
    }
}
