package org.michimusic.player.wave2

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.michimusic.player.PeqBand
import org.michimusic.player.peqHeadroomDb

/** Advisory spectral model using the same coefficients as the production PEQ.
 * The finite grid is not a peak guarantee; never reduce production reserve from it.
 */
object Wave2PeqResponseEstimator {
    data class Estimate(
        val peakBoostDbSampled: Double,
        val recommendedPreampDb: Double,
        val conservativeBoundDb: Double,
        val gridPoints: Int,
    )

    fun estimate(bands: List<PeqBand>, sampleRateHz: Int, gridPoints: Int = 2048): Estimate {
        require(sampleRateHz in 8_000..384_000)
        require(gridPoints in 128..8192)
        require(bands.size <= 16)
        val safe = bands.map(PeqBand::safe)
        val conservative = peqHeadroomDb(safe).toDouble()
        if (safe.isEmpty() || conservative == 0.0) return Estimate(0.0, 0.0, conservative, gridPoints)
        val nyquist = sampleRateHz / 2.0
        val bank = safe.map { Wave2DspHeadroomOracle.designRbj(it.toOracleBand(), sampleRateHz) }
        fun at(hz: Double) = bank.sumOf { it.magnitudeDb(hz, sampleRateHz) }
        var maximum = max(0.0, max(at(0.0), at(nyquist)))
        for (point in 0 until gridPoints) {
            val hz = nyquist.pow(point / (gridPoints - 1.0)) // 1 Hz .. Nyquist
            maximum = max(maximum, at(hz))
        }
        // +1dB is advisory only, no claim of time-domain peak protection.
        val recommendation = min(conservative, maximum + 1.0).coerceAtLeast(0.0)
        return Estimate(maximum, recommendation, conservative, gridPoints)
    }
}
