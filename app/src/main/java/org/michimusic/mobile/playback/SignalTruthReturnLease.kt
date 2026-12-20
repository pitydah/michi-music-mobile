package org.michimusic.mobile.playback

import java.util.Locale
import org.michimusic.core.models.AudioSignalObservation

/** Pure UI state snapshot preserved across canonical modal round-trips. */
data class SignalTruthUiSnapshot(
    val expandedStageId: String? = null,
    val showSettings: Boolean = false,
    val showTechnicalDetails: Boolean = false,
    val scrollPosition: Int = 0,
)

/**
 * Identity-scoped return lease when Signal Truth opens Equalizer or Output Routes.
 * Never persists preferences and is invalidated if owner, track, occurrence or
 * epoch changes before returning.
 */
internal data class SignalTruthReturnLease(
    val epoch: Long,
    val endpointId: String,
    val trackId: String?,
    val occurrenceId: String?,
    val snapshot: SignalTruthUiSnapshot,
) {
    fun isCompatibleWith(
        coherent: Boolean,
        epoch: Long,
        endpointId: String,
        trackId: String?,
        occurrenceId: String?,
    ): Boolean = coherent &&
        this.epoch == epoch &&
        this.endpointId == endpointId &&
        this.trackId == trackId &&
        this.occurrenceId == occurrenceId
}

private val srcRatePattern = Regex("""^(\d+)\s*→\s*(\d+)\s*Hz""")

private fun formatHeaderRate(hz: Int): String = if (hz % 1000 == 0) {
    "${hz / 1000} kHz"
} else {
    String.format(Locale.forLanguageTag("es-CL"), "%.3f", hz / 1000.0)
        .trimEnd('0').trimEnd(',') + " kHz"
}

private fun formatHeaderPcm(bitDepth: Int, sampleRateHz: Int): String {
    val rate = formatHeaderRate(sampleRateHz)
    return if (bitDepth > 0) "$bitDepth bit · $rate" else rate
}

/**
 * Domain-pure header summary for Signal Truth (AG-AUD-05).
 * Only emits an arrow when both endpoints are accredited PCM formats in the same
 * local domain and differ. Never mixes declared source codecs with stage names
 * or promotes post-DSP peak measurements as transformations.
 */
internal fun signalTruthHeaderSummary(
    sourceSummary: String?,
    observation: AudioSignalObservation,
    localDspRows: List<SignalTruthDspStageProjection.Row>,
    destination: SignalDestination,
): String {
    if (destination == SignalDestination.LOCAL) {
        val observedSrc = localDspRows.firstOrNull {
            it.id == "src" && it.state == SignalTruthDspStageProjection.State.OBSERVED
        }
        if (observedSrc != null) {
            val match = srcRatePattern.find(observedSrc.detail)
            val inRate = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            val outRate = match?.groupValues?.getOrNull(2)?.toIntOrNull()
            if (inRate != null && outRate != null && inRate > 0 && outRate > 0 && inRate != outRate) {
                return "${formatHeaderRate(inRate)} → ${formatHeaderRate(outRate)}"
            }
        }
        val decoded = observation.decodedFormat
        val output = observation.outputConfig
        val decodedOk = observation.decodedObservedAtMs > 0L && decoded != null && decoded.sampleRate > 0
        val outputOk = observation.outputObservedAtMs > 0L && output != null && output.sampleRate > 0
        if (decodedOk && outputOk) {
            val rateChanged = decoded!!.sampleRate != output!!.sampleRate
            val bitsKnown = decoded.bitDepth > 0 && output.bitDepth > 0
            val bitsChanged = bitsKnown && decoded.bitDepth != output.bitDepth
            if (rateChanged || bitsChanged) {
                val left = if (bitsChanged) formatHeaderPcm(decoded.bitDepth, decoded.sampleRate)
                else formatHeaderRate(decoded.sampleRate)
                val right = if (bitsChanged) formatHeaderPcm(output.bitDepth, output.sampleRate)
                else formatHeaderRate(output.sampleRate)
                return "$left → $right"
            }
        }
    }
    return sourceSummary.orEmpty()
}
