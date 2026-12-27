package org.michimusic.player.metrology

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Clean-room RFC 3550 interarrival jitter estimator tests (ST-17/ST-18 RTP vectors). */
class SignalTruthRtpJitterEstimatorTest {

    @Test fun constantArrivalSpacingProducesZeroJitter() {
        val est = SignalTruthRtpJitterEstimator()
        assertNull(est.jitterMs(48_000))
        for (i in 0 until 100) {
            val ts = i * 960L // 20 ms @ 48 kHz
            val arrival = i * 960L
            est.recordArrival(ts, arrival)
        }
        assertEquals(100L, est.samplesObserved)
        assertEquals(0.0, est.jitterMs(48_000)!!, 1e-12)
    }

    @Test fun alternatingTransitDelayConvergesPerRfc3550() {
        val est = SignalTruthRtpJitterEstimator()
        // 48 kHz clock: 480 units = 10 ms. Alternate arrival by +480 / 0 units -> |D| = 480 every step.
        for (i in 0 until 200) {
            val ts = i * 960L
            val offset = if (i % 2 == 0) 0L else 480L
            est.recordArrival(ts, ts + offset)
        }
        // RFC 3550 first-order IIR (1/16) converges within < 0.01% after 200 packets.
        assertEquals(10.0, est.jitterMs(48_000)!!, 0.05)
    }

    @Test fun unsigned32BitTimestampWrapAroundProducesZeroJitter() {
        val est = SignalTruthRtpJitterEstimator()
        val nearWrap = 0xFFFF_FE00L
        var arrival = 0L
        for (i in 0 until 10) {
            val ts = (nearWrap + i * 960L) and 0xFFFF_FFFFL
            est.recordArrival(ts, arrival)
            arrival += 960L
        }
        assertEquals(0.0, est.jitterMs(48_000)!!, 1e-12)
    }

    @Test fun resetAndInvalidClockRateHandledSafely() {
        val est = SignalTruthRtpJitterEstimator()
        est.recordArrivalNs(0L, 0L, 48_000)
        est.recordArrivalNs(960L, 30_000_000L, 48_000)
        assertTrue(est.jitterMs(48_000)!! > 0.0)
        assertNull(est.jitterMs(0))
        assertNull(est.jitterMs(-48_000))
        est.reset()
        assertFalse(est.isInitialized)
        assertEquals(0L, est.samplesObserved)
        assertNull(est.jitterMs(48_000))
    }
}
