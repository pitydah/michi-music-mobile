package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9OutputResumeGuardTest {
    @Test fun secondPauseRetiresPermitEvenForSameOccurrence() {
        val engine = Any()
        val guard = UI9OutputResumeGuard(engine, 4L, "same")
        assertTrue(guard.current(engine, 4L, "same"))
        assertFalse(guard.current(engine, 5L, "same"))
    }
    @Test fun restartAndOccurrenceChangesRetirePermit() {
        val engine = Any()
        val guard = UI9OutputResumeGuard(engine, 4L, "a")
        assertFalse(guard.current(Any(), 4L, "a"))
        assertFalse(guard.current(engine, 4L, "b"))
        assertFalse(guard.current(null, null, null))
    }
}
