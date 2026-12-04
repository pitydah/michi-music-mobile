package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Wave2SoftwarePcmIntervalTest {
    private val initial = AudioRouteObserver.SoftwarePcm(3, 8, 96000, 21, 2, 12, 0, 4096, 8192, 10, 1_000_000_000L)
    private val later = initial.copy(underruns = 12, observedAtNanos = 2_000_000_000L)
    @Test fun countsOnlyNewUnderruns() {
        assertEquals(AudioRouteObserver.SoftwarePcmInterval(1000, 2), AudioRouteObserver.SoftwarePcmInterval.between(initial, later))
        assertEquals(AudioRouteObserver.SoftwarePcmInterval(1000, 0), AudioRouteObserver.SoftwarePcmInterval.between(initial, later.copy(underruns = 10)))
    }
    @Test fun rejectsResetAndDifferentOutput() {
        listOf(later.copy(underruns = 9), later.copy(trackGeneration = 4), later.copy(routeId = 9),
            later.copy(rate = 48000), later.copy(encoding = 2), later.copy(bufferFrames = 2048),
            later.copy(observedAtNanos = 1_100_000_000L), later.copy(observedAtNanos = 5_000_000_000L),
            later.copy(observedAtNanos = 0L)).forEach { assertNull(AudioRouteObserver.SoftwarePcmInterval.between(initial, it)) }
    }
}
