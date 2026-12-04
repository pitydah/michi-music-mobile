package org.michimusic.mobile.playback

import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.DspPipelineStatus

/** Diagnostic statements are read-only and never claim physical DAC measurements. */
internal enum class SignalTruthClipState { DETECTED, NOT_DETECTED_IN_MEASURED_WINDOW, NOT_MEASURED }

internal object SignalTruthDiagnosticPolicy {
    /** The output sample-rate is AudioTrack's input configuration, not the DAC clock. */
    fun conversionSummary(observation: AudioSignalObservation): String? {
        val decoded = observation.decodedFormat
        val sink = observation.outputConfig
        if (!SignalTruthEvidencePolicy.hasTimedTechnicalFormat(decoded, observation.decodedObservedAtMs) ||
            !SignalTruthEvidencePolicy.hasTimedTechnicalFormat(sink, observation.outputObservedAtMs)) return null
        val decodedHz = decoded!!.sampleRate
        val sinkHz = sink!!.sampleRate
        return if (decodedHz != sinkHz) {
            "PCM decodificado $decodedHz Hz; entrada de AudioTrack $sinkHz Hz. " +
                "Las frecuencias difieren; el responsable de la conversión no está verificado."
        } else {
            "PCM y entrada de AudioTrack coinciden a $decodedHz Hz. " +
                "No demuestra identidad de muestras ni frecuencia física del DAC."
        }
    }

    /** Upstream clipping counts are reset on song change. No receipt = not measured. */
    fun upstreamClipState(dsp: DspPipelineStatus): SignalTruthClipState = when {
        // Preamp-only PCM is measured by the same upstream processor. The
        // ReplayGain switch is not the owner of the clipping observation.
        !(dsp.upstreamPcmObserved || dsp.replayGainPcmObserved) ||
            (dsp.upstreamPcmFramesProcessed <= 0L && dsp.replayGainFramesProcessed <= 0L) ->
            SignalTruthClipState.NOT_MEASURED
        dsp.upstreamPcmClipSamples > 0L -> SignalTruthClipState.DETECTED
        else -> SignalTruthClipState.NOT_DETECTED_IN_MEASURED_WINDOW
    }

    /** PEQ receipt is tied to its applied revision and render evidence epoch. */
    fun peqClipState(dsp: DspPipelineStatus): SignalTruthClipState = when {
        !dsp.headphonePeqActive || dsp.headphonePeqAppliedRevision < 0L ||
            dsp.headphonePeqObservedAtMs <= 0L || dsp.headphoneFramesProcessed <= 0L ->
            SignalTruthClipState.NOT_MEASURED
        dsp.headphoneClipSamples > 0L -> SignalTruthClipState.DETECTED
        else -> SignalTruthClipState.NOT_DETECTED_IN_MEASURED_WINDOW
    }

    fun upstreamClipSummary(dsp: DspPipelineStatus): String = when (upstreamClipState(dsp)) {
        SignalTruthClipState.DETECTED ->
            "Se contaron ${dsp.upstreamPcmClipSamples} recortes en PCM anterior a PEQ. " +
                "Reducir la ganancia después no recupera muestras recortadas."
        SignalTruthClipState.NOT_DETECTED_IN_MEASURED_WINDOW ->
            "Sin recortes reportados durante los fotogramas PCM medidos antes de PEQ."
        SignalTruthClipState.NOT_MEASURED ->
            "Recorte PCM anterior a PEQ: sin medición válida para esta observación."
    }

    fun peqClipSummary(dsp: DspPipelineStatus): String = when (peqClipState(dsp)) {
        SignalTruthClipState.DETECTED ->
            "Se contaron ${dsp.headphoneClipSamples} recortes en PEQ local de la revisión observada."
        SignalTruthClipState.NOT_DETECTED_IN_MEASURED_WINDOW ->
            "Sin recortes reportados en los fotogramas PEQ medidos de esta revisión."
        SignalTruthClipState.NOT_MEASURED ->
            "Recorte PEQ: sin medición vigente; el perfil seleccionado no acredita procesamiento."
    }

    /** No extrapolation to true peak, analog distortion, or remote receiver output. */
    fun processingSummary(dsp: DspPipelineStatus, isStream: Boolean): String =
        listOfNotNull(
            upstreamClipSummary(dsp).takeIf {
                dsp.isReplayGainActive || dsp.replayGainPcmObserved ||
                    dsp.upstreamPcmClipSamples > 0L ||
                    (dsp.preampAppliedDb.isFinite() &&
                        kotlin.math.abs(dsp.preampAppliedDb) > 0.001f)
            },
            peqClipSummary(dsp).takeIf {
                !isStream && (dsp.headphonePeqConfigured || dsp.headphonePeqActive)
            },
        ).joinToString(" ")
}
