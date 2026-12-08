package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9LocalControlPolicyTest {
    @Test fun shuffleAlternatesWithoutMirrorLag() {
        var observed = 0
        repeat(10) { observed = requireNotNull(ui9LocalModeTarget(UI9LocalMode.SHUFFLE, observed, null)); assertEquals((it + 1) % 2, observed) }
    }
    @Test fun canonicalMobileRepeatCycle() {
        assertEquals(1, ui9LocalModeTarget(UI9LocalMode.REPEAT_ONE_FIRST, 0, null))
        assertEquals(2, ui9LocalModeTarget(UI9LocalMode.REPEAT_ONE_FIRST, 1, null))
        assertEquals(0, ui9LocalModeTarget(UI9LocalMode.REPEAT_ONE_FIRST, 2, null))
    }
    @Test fun directGatewayPreservesLegacyCycle() {
        assertEquals(2, ui9LocalModeTarget(UI9LocalMode.REPEAT_ALL_FIRST, 0, null))
        assertEquals(1, ui9LocalModeTarget(UI9LocalMode.REPEAT_ALL_FIRST, 2, null))
        assertEquals(0, ui9LocalModeTarget(UI9LocalMode.REPEAT_ALL_FIRST, 1, null))
    }
    @Test fun invalidModeCannotBeDispatched() {
        assertNull(ui9LocalModeTarget(UI9LocalMode.SHUFFLE, 0, 2)); assertNull(ui9LocalModeTarget(UI9LocalMode.REPEAT_ONE_FIRST, 0, -1))
        assertNull(ui9LocalModeTarget(UI9LocalMode.REPEAT_ONE_FIRST, 3, null))
    }
    @Test fun explicitValidModeRecoversUnknownState() { assertEquals(1, ui9LocalModeTarget(UI9LocalMode.SHUFFLE, -1, 1)) }
    @Test fun observedExactFieldOnlyConfirms() {
        assertEquals(UI9LocalControlResult.REJECTED, ui9LocalControlResult(false, true, 1, 1))
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9LocalControlResult(true, false, 1, 1))
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9LocalControlResult(true, true, 0, 1))
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9LocalControlResult(true, true, null, 1))
        assertEquals(UI9LocalControlResult.CONFIRMED, ui9LocalControlResult(true, true, 1, 1))
    }
    @Test fun seekDoesNotCoerceToDifferentPosition() {
        assertFalse(ui9ValidSeek(0, 0)); assertFalse(ui9ValidSeek(-1, 0)); assertFalse(ui9ValidSeek(100, -1)); assertFalse(ui9ValidSeek(100, 101))
        assertTrue(ui9ValidSeek(100, 0)); assertTrue(ui9ValidSeek(100, 100))
    }
}
