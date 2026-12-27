package org.michimusic.mobile.playback

import org.michimusic.core.models.SignalLevelState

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
        /** True only when an observed receipt proves a non-bypassed, effective transformation. */
        val transforms: Boolean = false,
        /** Typed quantization metadata so UI never parses localized display strings. */
        val tpdfApplied: Boolean = false,
        val pcmBits: Int = 0,
        /** Typed flag indicating a configured/requested stage is active (no localized string parsing). */
        val configuredActive: Boolean = false,
        /** Typed bypass flag for observed stages (e.g., ReplayGain bypass). */
        val isBypassed: Boolean = false,
        /** True when observed processor output disagrees with the requested configuration. */
        val mismatch: Boolean = false,
        /** Explicit measured level state for post-DSP observation. */
        val levelState: SignalLevelState = SignalLevelState.SIN_DATOS,
        /** High-precision Double peak dBFS when levelState == VALOR_FINITO (never NaN/Infinity). */
        val postDspPeakDbfsDouble: Double? = null,
        /** Typed effective mode identifier so UI never parses localized detail strings. */
        val effectiveMode: String? = null,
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
        val postDspFrames: Long = 0L, val postDspPeak: Float? = null,
        val postDspLevelState: SignalLevelState = SignalLevelState.SIN_DATOS,
        val postDspPeakDbfsDouble: Double? = null)
    fun project(before: Context?, after: Context?, requested: Requests, facts: Facts): List<Row> {
        if (before == null || before != after || before.ownerRevision < 0L || before.mediaEpoch <= 0L ||
            before.sessionId.isBlank() || before.queueId.isBlank() || before.trackId.isBlank() || before.routeId < 0 ||
            before.routeGeneration < 0 || before.routeObservedAt <= 0L || before.audioTrackGeneration <= 0L ||
            before.mode != requested.mode) return emptyList()
        val rows = ArrayList<Row>(8)
        fun add(
            id: String,
            label: String,
            observed: String?,
            configured: String?,
            transforms: Boolean = false,
            configuredActive: Boolean = false,
            isBypassed: Boolean = false,
            mismatch: Boolean = false,
            levelState: SignalLevelState = SignalLevelState.SIN_DATOS,
            postDspPeakDbfsDouble: Double? = null,
            effectiveMode: String? = null,
        ) {
            rows += when {
                observed != null -> Row(
                    id = id, label = label, state = State.OBSERVED, detail = observed,
                    transforms = transforms && !isBypassed, configuredActive = configuredActive,
                    isBypassed = isBypassed, mismatch = mismatch,
                    levelState = levelState, postDspPeakDbfsDouble = postDspPeakDbfsDouble,
                    effectiveMode = effectiveMode,
                )
                configured != null -> Row(
                    id = id, label = label, state = State.CONFIGURED, detail = configured,
                    transforms = false, configuredActive = configuredActive,
                    isBypassed = isBypassed, mismatch = mismatch,
                    levelState = levelState, postDspPeakDbfsDouble = postDspPeakDbfsDouble,
                    effectiveMode = effectiveMode,
                )
                else -> Row(id, label, State.UNKNOWN, "Sin evidencia PCM reciente", transforms = false, effectiveMode = effectiveMode)
            }
        }
        val gain = facts.gain?.takeIf { it.frames > 0 && it.gain.isFinite() && it.gain >= 0f && it.rampFrames >= 0 }
        val mode = facts.mode?.takeIf { it.mode == requested.mode && gain != null && it.gain == gain && gain.rampFrames == 0 &&
            it.bypassed == gain.bypassed && (!it.bypassed || gain.gain == 1f) }
        add(
            "mode", "Modo efectivo",
            mode?.let { "${it.mode}: ${if (it.bypassed) "etapa de ganancia omitida" else "etapa de ganancia habilitada"}" },
            requested.mode,
            transforms = false,
            configuredActive = requested.mode != "TRANSPARENT",
            isBypassed = mode?.bypassed == true,
            effectiveMode = mode?.mode,
        )
        val rgTransforms = gain != null && !gain.bypassed && !(gain.gain == 1f && gain.rampFrames == 0)
        add(
            "replaygain", "ReplayGain / preamp",
            gain?.let {
                if (it.bypassed) "Bypass PCM observado"
                else "${it.mode} · ganancia neta ${it.gain}× · ${it.frames} frames" + if (it.rampFrames > 0) " · rampa en curso" else ""
            },
            requested.replayGain,
            transforms = rgTransforms,
            configuredActive = requested.replayGain != "OFF",
            isBypassed = gain?.bypassed == true,
        )
        val peqFact = facts.peq?.takeIf { it.frames > 0 && it.headroomDb.isFinite() && it.headroomDb >= 0f }
        val peqMismatch = peqFact != null && !requested.peq
        add(
            "peq", "PEQ / OPRA",
            peqFact?.let {
                "${it.frames} frames · reserva ${it.headroomDb} dB" +
                    (if (it.transient) " · cota transitoria" else "") +
                    (if (peqMismatch) " · difiere de lo solicitado" else "")
            },
            if (requested.peq) "Perfil solicitado" else "Perfil omitido por configuración",
            transforms = peqFact != null,
            configuredActive = requested.peq,
            mismatch = peqMismatch,
        )
        val cfFact = facts.crossfeed?.takeIf { it.frames > 0 && it.amount in 0.0..0.30 }
        val cfMismatch = cfFact != null && ((cfFact.amount > 0.0) != requested.crossfeed)
        add(
            "crossfeed", "Crossfeed",
            cfFact?.let {
                "${(it.amount * 100).toInt()} % · ${it.frames} frames" +
                    (if (it.settled) "" else " · transición") +
                    (if (cfMismatch) " · difiere de lo solicitado" else "")
            },
            if (requested.crossfeed) "Solicitado" else "Desactivado",
            transforms = cfFact != null && cfFact.amount > 0.0,
            configuredActive = requested.crossfeed,
            mismatch = cfMismatch,
        )
        val srcFact = facts.src?.takeIf {
            it.frames > 0 && it.inputRate > 0 && it.outputRate > 0 &&
                it.inputRate != it.outputRate && it.saturated >= 0 &&
                it.encoding in setOf("PCM16", "PCM24", "PCM32", "Float32")
        }
        val srcMismatch = srcFact != null && srcFact.outputRate != requested.srcHz
        add(
            "src", "SRC",
            srcFact?.let {
                "${it.inputRate} → ${it.outputRate} Hz · ${it.encoding} · ${it.frames} frames" +
                    (if (it.encoding == "PCM32") " · ${it.saturated} saturadas" else "") +
                    (if (srcMismatch) " · difiere de lo solicitado (${requested.srcHz} Hz)" else "")
            },
            if (requested.srcHz == 0) "Frecuencia nativa solicitada" else "${requested.srcHz} Hz solicitados",
            transforms = srcFact != null,
            configuredActive = requested.srcHz != 0,
            mismatch = srcMismatch,
        )
        val quantFact = facts.quantization?.takeIf {
            it.frames > 0 && it.bits in setOf(16, 24, 32) && it.overRange >= 0
        }
        val quantMismatch = quantFact != null &&
            (if (quantFact.bits == 32) quantFact.dither else quantFact.dither != requested.dither)
        rows += when {
            quantFact != null -> Row(
                id = "quantization",
                label = "Cuantización final",
                state = State.OBSERVED,
                detail = if (quantFact.bits == 32) {
                    "PCM32 · redondeo final Double sin TPDF · ${quantFact.frames} frames · ${quantFact.overRange} saturadas" +
                        if (quantMismatch) " · TPDF no aplicable en PCM32" else ""
                } else {
                    "${quantFact.bits} bits ${if (quantFact.dither) "con" else "sin"} TPDF · ${quantFact.frames} frames · ${quantFact.overRange} sobre-rango" +
                        if (quantMismatch) " · difiere de lo solicitado" else ""
                },
                transforms = quantFact.overRange > 0L || (quantFact.bits != 32 && quantFact.dither),
                tpdfApplied = quantFact.bits != 32 && quantFact.dither,
                pcmBits = quantFact.bits,
                configuredActive = requested.dither,
                mismatch = quantMismatch,
            )
            else -> Row(
                id = "quantization",
                label = "Cuantización final",
                state = State.CONFIGURED,
                detail = if (requested.dither) "TPDF solicitado para PCM16/24" else "TPDF desactivado",
                transforms = false,
                configuredActive = requested.dither,
            )
        }
        val resolvedPeakDouble = facts.postDspPeakDbfsDouble?.takeIf { it.isFinite() }
            ?: facts.postDspPeak?.takeIf { it.isFinite() }?.toDouble()
        when {
            facts.postDspFrames > 0L && facts.postDspLevelState == SignalLevelState.INVALIDO -> add(
                "post-dsp", "PCM después del DSP",
                "Muestra float no válida · ${facts.postDspFrames} frames",
                null,
                transforms = false,
                levelState = SignalLevelState.INVALIDO,
                postDspPeakDbfsDouble = null,
            )
            facts.postDspFrames > 0L && facts.postDspLevelState == SignalLevelState.CERO_MEDIDO -> add(
                "post-dsp", "PCM después del DSP",
                "Silencio · −∞ dBFS · ${facts.postDspFrames} frames",
                null,
                transforms = false,
                levelState = SignalLevelState.CERO_MEDIDO,
                postDspPeakDbfsDouble = null,
            )
            facts.postDspFrames > 0L && resolvedPeakDouble != null -> add(
                "post-dsp", "PCM después del DSP",
                "${String.format(java.util.Locale.ROOT, "%.2f", resolvedPeakDouble)} dBFS pico de muestras · ${facts.postDspFrames} frames",
                null,
                transforms = false,
                levelState = SignalLevelState.VALOR_FINITO,
                postDspPeakDbfsDouble = resolvedPeakDouble,
            )
            else -> add("post-dsp", "PCM después del DSP", null, null, transforms = false)
        }
        // Android effects are NOT part of our measured PCM bus.
        add(
            "android-effects", "Efectos de sesión Android", null,
            requested.androidEffects?.let {
                if (it) "Habilitados según sesión; PCM no medido" else "Sin efecto activo reportado; PCM no medido"
            },
            configuredActive = requested.androidEffects == true,
        )
        return rows
    }
}
