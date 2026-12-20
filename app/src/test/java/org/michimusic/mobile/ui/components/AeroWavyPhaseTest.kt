package org.michimusic.mobile.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AeroWavyPhaseTest {

    @Test
    fun phaseAdvancesSmoothlyAndWrapsWithoutSnap() {
        assertEquals(0f, aeroWavyPhase(0L, 1600L), 1e-5f)
        assertEquals(0.25f, aeroWavyPhase(400_000_000L, 1600L), 1e-5f)
        assertEquals(0.50f, aeroWavyPhase(800_000_000L, 1600L), 1e-5f)
        assertEquals(0.75f, aeroWavyPhase(1_200_000_000L, 1600L), 1e-5f)
        assertEquals(0.0f, aeroWavyPhase(1_600_000_000L, 1600L), 1e-5f)
        assertEquals(0.25f, aeroWavyPhase(2_000_000_000L, 1600L), 1e-5f)
    }

    @Test
    fun phaseChangesAcrossMultipleInstantsInsideOnePeriod() {
        val p0 = aeroWavyPhase(0L, 1600L)
        val p1 = aeroWavyPhase(250_000_000L, 1600L)
        val p2 = aeroWavyPhase(500_000_000L, 1600L)
        val p3 = aeroWavyPhase(750_000_000L, 1600L)
        assertTrue(p0 < p1 && p1 < p2 && p2 < p3)
    }

    @Test
    fun invalidOrNegativeInputsFailSafeToZero() {
        assertEquals(0f, aeroWavyPhase(-100L, 1600L), 1e-5f)
        assertEquals(0f, aeroWavyPhase(500_000_000L, 0L), 1e-5f)
        assertEquals(0f, aeroWavyPhase(500_000_000L, -1600L), 1e-5f)
    }
}
