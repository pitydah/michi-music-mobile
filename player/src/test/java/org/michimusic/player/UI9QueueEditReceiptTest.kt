package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9QueueEditReceiptTest {
    @Test fun noDispatchCannotBeConfirmed() {
        for (exact in listOf(false, true)) for (changed in listOf(false, true))
            assertEquals(UI9LocalControlResult.REJECTED, ui9QueueEditResult(false, exact, changed))
    }
    @Test fun uncertainAfterDispatchIsNeverRejection() {
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9QueueEditResult(true, false, true))
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9QueueEditResult(true, true, false))
        assertEquals(UI9LocalControlResult.CONFIRMED, ui9QueueEditResult(true, true, true))
    }
    @Test fun receiptRevokesOnChangedEngineOrService() {
        var engine = true; var service = true
        val receipt = UI9QueueEditReceipt(UI9LocalControlResult.CONFIRMED) { engine }.guarded { service }
        assertTrue(receipt.isCurrent()); engine = false; assertFalse(receipt.isCurrent())
        service = false; engine = true; assertFalse(receipt.isCurrent())
    }
    @Test fun reentrantServiceChangeDuringReadbackIsRejected() {
        var service = true
        val receipt = UI9QueueEditReceipt(UI9LocalControlResult.CONFIRMED) { service = false; true }.guarded { service }
        assertFalse(receipt.isCurrent())
    }
    @Test fun proofExceptionDoesNotBecomeSuccess() {
        assertFalse(UI9QueueEditReceipt(UI9LocalControlResult.CONFIRMED) { error("detached") }.isCurrent())
    }
}
