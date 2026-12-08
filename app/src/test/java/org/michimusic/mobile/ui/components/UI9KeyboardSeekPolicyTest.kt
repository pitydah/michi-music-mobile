package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9KeyboardSeekPolicyTest {
    @Test fun fiveSecondStepsRespectChronologicalEndpoints() {
        assertEquals(15f, ui9KeyboardSeekTarget(10f, 60f, true)!!, 0f)
        assertEquals(5f, ui9KeyboardSeekTarget(10f, 60f, false)!!, 0f)
        assertEquals(60f, ui9KeyboardSeekTarget(58f, 60f, true)!!, 0f)
        assertEquals(0f, ui9KeyboardSeekTarget(2f, 60f, false)!!, 0f)
    }
    @Test fun endpointsAndInvalidTimesDoNotDispatch() {
        assertNull(ui9KeyboardSeekTarget(0f, 60f, false))
        assertNull(ui9KeyboardSeekTarget(60f, 60f, true))
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f)) {
            assertNull(ui9KeyboardSeekTarget(invalid, 60f, true))
            assertNull(ui9KeyboardSeekTarget(0f, invalid, true))
        }
        assertNull(ui9KeyboardSeekTarget(10f, 5f, true))
    }
    @Test fun largeDurationNeverProducesNonfiniteResult() {
        assertNull(ui9KeyboardSeekTarget(Float.MAX_VALUE, Float.MAX_VALUE, true))
        for (duration in 1..300) for (position in 0..duration) {
            val next = ui9KeyboardSeekTarget(position.toFloat(), duration.toFloat(), true)
            val previous = ui9KeyboardSeekTarget(position.toFloat(), duration.toFloat(), false)
            assertTrue(next == null || next > position && next <= duration)
            assertTrue(previous == null || previous < position && previous >= 0f)
        }
    }
}
