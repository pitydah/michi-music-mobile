package org.michimusic.player.metrology

import kotlin.math.abs

/**
 * Clean-room RFC 3550 §6.4.1 RTP interarrival jitter estimator.
 *
 * Computes smoothed transit-time variance in RTP timestamp units:
 *   D(i, j) = (R_j - R_i) - (S_j - S_i)
 *   J       = J + (|D(i-1, i)| - J) / 16
 *
 * Handles unsigned 32-bit RTP timestamp wrap-around cleanly via signed 32-bit delta.
 * Zero dependency on any proprietary streaming protocol.
 */
class SignalTruthRtpJitterEstimator {
    private var initialized = false
    private var lastRtpTimestamp: Long = 0L
    private var lastArrivalClockUnits: Long = 0L
    private var jitterEstimate: Double = 0.0
    private var sampleCount: Long = 0L

    val samplesObserved: Long get() = sampleCount
    val jitterRtpUnits: Double get() = jitterEstimate
    val isInitialized: Boolean get() = initialized

    fun reset() {
        initialized = false
        lastRtpTimestamp = 0L
        lastArrivalClockUnits = 0L
        jitterEstimate = 0.0
        sampleCount = 0L
    }

    /**
     * Record a packet arrival.
     *
     * @param rtpTimestamp32 32-bit unsigned RTP timestamp (lower 32 bits used).
     * @param arrivalInRtpUnits local monotonic arrival clock converted to RTP timestamp units.
     * @return updated jitter estimate in RTP timestamp units.
     */
    fun recordArrival(rtpTimestamp32: Long, arrivalInRtpUnits: Long): Double {
        val maskedTs = rtpTimestamp32 and 0xFFFF_FFFFL
        if (!initialized) {
            initialized = true
            lastRtpTimestamp = maskedTs
            lastArrivalClockUnits = arrivalInRtpUnits
            jitterEstimate = 0.0
            sampleCount = 1L
            return 0.0
        }
        // Signed 32-bit difference handles unsigned 2^32 wrap-around accurately.
        val senderDelta = (maskedTs - lastRtpTimestamp).toInt().toLong()
        val arrivalDelta = arrivalInRtpUnits - lastArrivalClockUnits
        val transitDelta = arrivalDelta - senderDelta
        jitterEstimate += (abs(transitDelta.toDouble()) - jitterEstimate) / 16.0
        lastRtpTimestamp = maskedTs
        lastArrivalClockUnits = arrivalInRtpUnits
        sampleCount++
        return jitterEstimate
    }

    /** Convenience overload converting monotonic nanoseconds directly to RTP timestamp units. */
    fun recordArrivalNs(rtpTimestamp32: Long, arrivalMonotonicNs: Long, clockRateHz: Int): Double {
        require(clockRateHz > 0) { "clockRateHz must be > 0" }
        val arrivalUnits = (arrivalMonotonicNs.toDouble() * clockRateHz.toDouble() / 1_000_000_000.0).toLong()
        return recordArrival(rtpTimestamp32, arrivalUnits)
    }

    /** Current jitter converted to milliseconds for the specified RTP clock rate, or null if invalid/empty. */
    fun jitterMs(clockRateHz: Int): Double? {
        if (clockRateHz <= 0 || sampleCount < 2L || !jitterEstimate.isFinite()) return null
        return (jitterEstimate * 1000.0) / clockRateHz.toDouble()
    }
}
