package org.michimusic.mobile.ui.components

import org.michimusic.player.PeqBand
import kotlin.math.ln
import kotlin.math.min
import org.michimusic.player.wave2.Wave2DspHeadroomOracle

/** Frequency-domain simulation of the SAME typed biquad topology as HeadphonePeqAudioProcessor.
 * This is a calculated electrical transfer function, NOT a physical acoustic measurement.
 * [referenceSampleRate] must be clearly identified by the UI as a reference, not a measured route.
 */
data class PeqResponsePoint(val frequencyHz: Float, val gainDb: Float)

fun calculatedPeqResponse(
    bands: List<PeqBand>,
    referenceSampleRate: Int = 48_000,
    pointCount: Int = 97,
): List<PeqResponsePoint> {
    if (referenceSampleRate !in 8_000..384_000 || pointCount !in 16..512) return emptyList()
    val nyquistSafeMax = min(20_000.0, referenceSampleRate * 0.46)
    if (nyquistSafeMax <= 20.0) return emptyList()
    if (bands.size > org.michimusic.player.MICHI_PEQ_MAX_BAND_COUNT) return emptyList()
    val filters = bands.map { Wave2DspHeadroomOracle.designRbj(it.safe().toOracleBand(), referenceSampleRate) }
    val logSpan = ln(nyquistSafeMax / 20.0)
    return List(pointCount) { index ->
        val frequency = 20.0 * kotlin.math.exp(logSpan * index / (pointCount - 1))
        val totalDb = filters.sumOf { it.magnitudeDb(frequency, referenceSampleRate) }
        PeqResponsePoint(frequency.toFloat(), totalDb.takeIf(Double::isFinite)?.toFloat() ?: 0f)
    }
}
