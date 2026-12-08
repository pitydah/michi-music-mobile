package org.michimusic.link.dto

import org.junit.Assert.*
import org.junit.Test

class UI9AtomicQueueReceiptTest {
    private val before = UI9QueueRevision("boot", "q", 0, listOf("a1", "a2"), listOf("a", "a"))
    private val after = before.copy(version = 1, itemIds = listOf("n1", "n2"))
    private val receipt = QueueTransferResponse(accepted = true, sessionId = "session", queueId = "q",
        queueVersion = 1, serverBootId = "boot", itemIds = after.itemIds, currentIndex = 1, positionMs = 0)
    private fun observed(r: QueueTransferResponse = receipt, next: UI9QueueRevision = after) =
        ui9TransferRevision(before, r, listOf("a", "a"), 1, 0, next)
    @Test fun canonicalAcceptedAndFreshOccurrences() { assertTrue(observed()) }
    @Test fun wrongIndexPositionOrReceiptRejected() {
        assertFalse(observed(receipt.copy(currentIndex = 0)))
        assertFalse(observed(receipt.copy(positionMs = 1)))
        assertFalse(observed(receipt.copy(accepted = null, success = true)))
    }
    @Test fun replacedOccurrenceOrRevisionCannotAuthorizeStart() {
        assertFalse(observed(next = after.copy(itemIds = after.itemIds.reversed())))
        assertFalse(observed(next = after.copy(version = 2)))
        assertFalse(observed(next = after.copy(bootId = "new")))
        assertFalse(observed(receipt.copy(itemIds = before.itemIds), before.copy(version = 1)))
    }
    @Test fun clearReceiptNamesOldQueueAndReadbackNewEmptyQueue() {
        val ack = UI9AtomicClearReceipt("deleted", "q", 1, "boot")
        val empty = before.copy(queueId = "new", version = 1, itemIds = emptyList(), trackIds = emptyList())
        assertTrue(ack.observed(before, empty))
        assertFalse(ack.observed(before, empty.copy(queueId = "q")))
        assertFalse(ack.observed(before, empty.copy(version = 2)))
        assertFalse(ack.observed(before, empty.copy(bootId = "other")))
    }
    @Test fun jumpReceiptCorrelatesVersionItemAndPosition() {
        val ack = UI9VersionedJumpReceipt("ok", "q", "a2", "a", 1, 500, 1, "boot")
        assertTrue(ack.matches(before, 1, 500))
        assertFalse(ack.copy(itemId = "a1").matches(before, 1, 500))
        assertFalse(ack.copy(version = 2).matches(before, 1, 500))
        assertFalse(ack.matches(before, 1, 0))
    }
}
