package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9PositionReceiptTest {
    @Test fun seekOnlyConfirmsChangedExactPosition() {
        assertEquals(UI9LocalControlResult.CONFIRMED, ui9PositionReceipt(true, true, 10, 20, 20))
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9PositionReceipt(true, true, 20, 20, 20))
    }
    @Test fun absentOrDifferentReadbackIsUncertain() {
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9PositionReceipt(true, true, 10, null, 20))
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9PositionReceipt(true, true, 10, 21, 20))
    }
    @Test fun lostAuthorityCannotConfirm() {
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9PositionReceipt(true, false, 10, 20, 20))
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9JumpReceipt(true, false, 0, 1, 1))
    }
    @Test fun rejectOnlyBeforeDispatch() {
        assertEquals(UI9LocalControlResult.REJECTED, ui9PositionReceipt(false, true, 10, 20, 20))
        assertEquals(UI9LocalControlResult.REJECTED, ui9JumpReceipt(false, true, 0, 1, 1))
    }
    @Test fun sameOccurrenceDoesNotProveRestart() {
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9JumpReceipt(true, true, 1, 1, 1))
        assertEquals(UI9LocalControlResult.CONFIRMED, ui9JumpReceipt(true, true, 0, 1, 1))
    }
}
