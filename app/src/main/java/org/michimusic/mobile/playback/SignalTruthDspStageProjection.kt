package org.michimusic.mobile.playback

/** Local software-stage graph, not a measurement of Android effects or physical DAC.
 * Identity must be captured twice around the producer reads. Each stage is
 * independently observed; no inferred propagation of another stage's receipt.
 */
internal object SignalTruthDspStageProjection {
    data class Context(val ownerRevision: Long, val sessionId: String, val mediaEpoch: Long,
        val queueId: String, val trackId: String, val sourceId: String, val routeGeneration: Long,
        val routeId: Int, val routeObservedAt: Long, val profileRevision: Long,
        val peqRevision: Long, val mode: String, val audioTrackGeneration: Long)
    enum class State { OBSERVED, CONFIGURED, UNKNOWN }
    data class Row(
        val id: String,
        val label: String,
        val state: State,
        val detail: String,
        /** False for an observed pass-through (for example ReplayGain OFF at unity). */
        val transforms: Boolean = state == State.OBSERVED,
        /** Typed quantization metadata so UI never parses localized display strings. */
        val tpdfApplied: Boolean = false,
        val pcmBits: Int = 0,
    )
    data class Gain(val frames: Long, val gain: Float, val rampFrames: Int, val bypassed: Boolean,
        val mode: String, val selectedTag: Boolean?)
    data class Mode(val mode: String, val bypassed: Boolean, val gain: Gain)
    data class Peq(val frames: Long, val headroomDb: Float, val transient: Boolean)
    data class Crossfeed(val frames: Long, val amount: Double, val settled: Boolean)
    data class Src(val frames: Long, val inputRate: Int, val outputRate: Int, val encoding: String, val saturated: Long)
    data class Quantization(val frames: Long, val bits: Int, val dither: Boolean, val overRange: Long)
    data class Requests(val mode: String, val replayGain: String, val peq: Boolean,
        val crossfeed: Boolean, val srcHz: Int, val dither: Boolean, val androidEffects: Boolean?)
    data class Facts(val gain: Gain? = null, val mode: Mode? = null, val peq: Peq? = null,
        val crossfeed: Crossfeed? = null, val src: Src? = null, val quantization: Quantization? = null,
        val postDspFrames: Long = 0L, val postDspPeak: Float? = null)
    fun project(before: Context?, after: Context?, requested: Requests, facts: Facts): List<Row> {
        if (before == null || before != after || before.ownerRevision < 0L || before.mediaEpoch <= 0L ||
            before.sessionId.isBlank() || before.queueId.isBlank() || before.trackId.isBlank() || before.routeId < 0 ||
            before.routeGeneration < 0 || before.routeObservedAt <= 0L || before.audioTrackGeneration <= 0L ||
            before.mode != requested.mode) return emptyList()
        val rows = ArrayList<Row>(8)
        fun add(id: String, label: String, observed: String?, configured: String?, transforms: Boolean = true) {
            rows += when {
                observed != null -> Row(id, label, State.OBSERVED, observed, transforms)
                configured != null -> Row(id, label, State.CONFIGURED, configured, transforms = false)
                else -> Row(id, label, State.UNKNOWN, "Sin evidencia PCM reciente", transforms = false)
            }
        }
        val gain = facts.gain?.takeIf { it.frames > 0 && it.gain.isFinite() && it.gain >= 0f && it.rampFrames >= 0 }
        val mode = facts.mode?.takeIf { it.mode == requested.mode && gain != null && it.gain == gain && gain.rampFrames == 0 &&
            it.bypassed == gain.bypassed && (!it.bypassed || gain.gain == 1f) }
        add("mode", "Modo efectivo", mode?.let { "${it.mode}: ${if(it.bypassed) "etapa de ganancia omitida" else "etapa de ganancia habilitada"}" }, requested.mode)
        add("replaygain", "ReplayGain / preamp", gain?.let {
            if (it.bypassed && it.gain == 1f && it.rampFrames == 0) "Bypass PCM observado"
            else "${it.mode} · ganancia neta ${it.gain}× · ${it.frames} frames" + if(it.rampFrames > 0) " · rampa en curso" else ""
        }, requested.replayGain, transforms = gain?.let { !(it.gain == 1f && it.rampFrames == 0) } ?: false)
        add("peq", "PEQ / OPRA", facts.peq?.takeIf { requested.peq && it.frames > 0 && it.headroomDb.isFinite() && it.headroomDb >= 0f }
            ?.let { "${it.frames} frames · reserva ${it.headroomDb} dB${if(it.transient) " · cota transitoria" else ""}" },
            if(requested.peq) "Perfil solicitado" else "Perfil omitido por configuración",
            transforms = facts.peq != null && requested.peq)
        add("crossfeed", "Crossfeed", facts.crossfeed?.takeIf { requested.crossfeed && it.frames > 0 && it.amount in 0.0..0.30 }
            ?.let { "${(it.amount * 100).toInt()} % · ${it.frames} frames${if(it.settled) "" else " · transición"}" },
            if(requested.crossfeed) "Solicitado" else "Desactivado",
            transforms = facts.crossfeed?.let { it.amount > 0.0 } ?: false)
        add("src", "SRC", facts.src?.takeIf { it.frames > 0 && it.outputRate == requested.srcHz && it.inputRate > 0 &&
            it.inputRate != it.outputRate && it.saturated >= 0 && it.encoding in setOf("PCM16", "PCM24", "PCM32", "Float32") }
            ?.let { "${it.inputRate} → ${it.outputRate} Hz · ${it.encoding} · ${it.frames} frames" +
                if(it.encoding == "PCM32") " · ${it.saturated} saturadas" else "" },
            if(requested.srcHz == 0) "Frecuencia nativa solicitada" else "${requested.srcHz} Hz solicitados")
        val quantFact = facts.quantization?.takeIf { it.frames > 0 && it.bits in setOf(16,24,32) &&
            (if (it.bits == 32) !it.dither else it.dither == requested.dither) && it.overRange >= 0 }
        rows += when {
            quantFact != null -> Row(
                id = "quantization",
                label = "Cuantización final",
                state = State.OBSERVED,
                detail = if (quantFact.bits == 32) "PCM32 · redondeo final Double sin TPDF · ${quantFact.frames} frames · ${quantFact.overRange} saturadas"
                else "${quantFact.bits} bits ${if(quantFact.dither) "con" else "sin"} TPDF · ${quantFact.frames} frames · ${quantFact.overRange} sobre-rango",
                transforms = true,
                tpdfApplied = quantFact.bits != 32 && quantFact.dither,
                pcmBits = quantFact.bits,
            )
            else -> Row(
                id = "quantization",
                label = "Cuantización final",
                state = State.CONFIGURED,
                detail = if(requested.dither) "TPDF solicitado para PCM16/24" else "TPDF desactivado",
                transforms = false,
            )
        }
        add("post-dsp", "PCM después del DSP", facts.postDspPeak?.takeIf { it.isFinite() && facts.postDspFrames > 0 }
            ?.let { "$it dBFS pico de muestras · ${facts.postDspFrames} frames" }, null, transforms = false)
        // Android effects are NOT part of our measured PCM bus.
        add("android-effects", "Efectos de sesión Android", null, requested.androidEffects?.let { if(it) "Habilitados según sesión; PCM no medido" else "Sin efecto activo reportado; PCM no medido" })
        return rows
    }
}
