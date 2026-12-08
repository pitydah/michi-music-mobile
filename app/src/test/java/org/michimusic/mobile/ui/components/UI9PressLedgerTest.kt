package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9PressLedgerTest {
    @Test fun pressAndReleaseHaveDistinctTiming() {
        val l = UI9PressLedger<String>()
        assertTrue(l.phase.immediate)
        assertEquals(UI9PressPhase.PRESSED, l.press("a", true))
        assertTrue(l.phase.pressed); assertTrue(l.phase.immediate)
        assertEquals(UI9PressPhase.RELEASED, l.end("a", false))
        assertFalse(l.phase.pressed); assertFalse(l.phase.immediate)
    }
    @Test fun nativeCancelRestoresWithoutReleaseAnimation() {
        val l = UI9PressLedger<String>(); l.press("a", true)
        assertEquals(UI9PressPhase.CANCELLED, l.end("a", true))
        assertTrue(l.phase.immediate); assertFalse(l.phase.pressed)
    }
    @Test fun disabledCannotActivateAndOldReleaseCannotRevive() {
        val l = UI9PressLedger<String>()
        assertEquals(UI9PressPhase.CANCELLED, l.press("a", false))
        assertEquals(UI9PressPhase.CANCELLED, l.end("a", false))
    }
    @Test fun revocationClearsEveryActivePress() {
        val l = UI9PressLedger<String>(); l.press("a", true); l.press("b", true)
        l.revoke(); assertEquals(UI9PressPhase.CANCELLED, l.end("a", false))
        assertEquals(UI9PressPhase.CANCELLED, l.end("b", false))
    }
    @Test fun unrelatedEndCannotClearNewPress() {
        val l = UI9PressLedger<String>(); l.press("a", true); l.revoke(); l.press("b", true)
        assertEquals(UI9PressPhase.PRESSED, l.end("a", true))
        assertEquals(UI9PressPhase.RELEASED, l.end("b", false))
    }
    @Test fun overlappingTokensRetainPressUntilLastEnds() {
        val l = UI9PressLedger<String>(); l.press("a", true); l.press("b", true)
        assertEquals(UI9PressPhase.PRESSED, l.end("a", false))
        assertEquals(UI9PressPhase.CANCELLED, l.end("b", true))
    }
    @Test fun duplicateReleaseDoesNotRestartAnimation() {
        val l = UI9PressLedger<String>(); l.press("a", true); l.end("a", false)
        assertEquals(UI9PressPhase.RELEASED, l.end("a", true))
    }
    @Test fun newValidGestureAfterCancellationWorksNormally() {
        val l = UI9PressLedger<String>(); l.press("a", true); l.end("a", true)
        assertEquals(UI9PressPhase.PRESSED, l.press("b", true))
        assertEquals(UI9PressPhase.RELEASED, l.end("b", false))
    }
}
