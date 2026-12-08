package org.michimusic.mobile.playback

import org.junit.Test
import org.junit.Assert.*

class UI9HandoffReceiptTest {
    @Test fun preparedLocalIsNotAnObservedHost() {
        val gate = UI9HandoffReceiptAuthority()
        val a = gate.begin(10, "host", "phone")
        val result = gate.finish(a, 11, 11, "phone", UI9HandoffKind.LOCAL_PREPARED, true, "prepared")!!
        assertEquals(UI9HandoffKind.LOCAL_PREPARED, result.kind)
        assertTrue(gate.current(result, 11, "phone"))
        assertFalse(gate.current(result, 12, "phone"))
    }
    @Test fun confirmationRequiredRemainsDistinct() {
        val gate = UI9HandoffReceiptAuthority()
        val a = gate.begin(4, "phone", "host")
        val result = gate.finish(a, 5, 5, "host", UI9HandoffKind.CONFIRMATION_REQUIRED, true, "confirm")!!
        assertEquals(UI9HandoffKind.CONFIRMATION_REQUIRED, result.kind)
        assertTrue(result.legacySuccess)
    }
    @Test fun newerAttemptRevokesOldEvenAtSameEpochAndEndpoint() {
        val gate = UI9HandoffReceiptAuthority()
        val a = gate.begin(3, "phone", "host")
        gate.begin(3, "phone", "host")
        val result = gate.finish(a, 4, 4, "host", UI9HandoffKind.HOST_OBSERVED, true, "observed")!!
        assertEquals(UI9HandoffKind.OBSOLETE, result.kind)
        assertFalse(result.legacySuccess)
        assertFalse(gate.current(result, 4, "host"))
    }
    @Test fun externalEpochChangeCannotAuthorizeLateSuccess() {
        val gate = UI9HandoffReceiptAuthority()
        val a = gate.begin(3, "phone", "host")
        val result = gate.finish(a, 4, 5, "host", UI9HandoffKind.HOST_OBSERVED, true, "observed")!!
        assertEquals(UI9HandoffKind.OBSOLETE, result.kind)
    }
    @Test fun wrongDestinationCannotBeConfirmed() {
        val gate = UI9HandoffReceiptAuthority()
        val a = gate.begin(3, "phone", "host")
        val result = gate.finish(a, 3, 3, "phone", UI9HandoffKind.RECEIVER_STARTED, true, "RTP")!!
        assertEquals(UI9HandoffKind.OBSOLETE, result.kind)
    }
    @Test fun callbackConsumesAttemptOnlyOnce() {
        val gate = UI9HandoffReceiptAuthority()
        val a = gate.begin(3, "phone", "host")
        assertNotNull(gate.finish(a, 3, 3, "phone", UI9HandoffKind.NOT_VERIFIED, false, "failure"))
        assertNull(gate.finish(a, 4, 4, "host", UI9HandoffKind.HOST_OBSERVED, true, "observed"))
    }
    @Test fun newerAttemptRetiresPreviouslyDeliveredReceipt() {
        val gate = UI9HandoffReceiptAuthority()
        val a = gate.begin(3, "phone", "host")
        val result = gate.finish(a, 4, 4, "host", UI9HandoffKind.HOST_OBSERVED, true, "observed")!!
        assertTrue(gate.current(result, 4, "host"))
        gate.begin(4, "host", "phone")
        assertFalse(gate.current(result, 4, "host"))
    }
    @Test fun onlyExplicitHostObservationCanConfirmEffect() {
        val gate = UI9HandoffReceiptAuthority()
        var observed = true
        val a = gate.begin(2, "phone", "host")
        val receipt = gate.finish(a, 3, 3, "host", UI9HandoffKind.HOST_OBSERVED, true, "readback") { observed }!!
        assertTrue(gate.observedEffect(receipt, 3, "host"))
        observed = false
        assertFalse(gate.observedEffect(receipt, 3, "host"))
        val next = gate.begin(4, "host", "phone")
        val prepared = gate.finish(next, 5, 5, "phone", UI9HandoffKind.LOCAL_PREPARED, true, "prepared") { true }!!
        assertFalse(gate.observedEffect(prepared, 5, "phone"))
    }
    @Test fun reentrantProofCannotConfirmRetiredAttempt() {
        val gate = UI9HandoffReceiptAuthority()
        val a = gate.begin(1, "phone", "host")
        val receipt = gate.finish(a, 2, 2, "host", UI9HandoffKind.HOST_OBSERVED, true, "readback") {
            gate.begin(2, "host", "phone"); true
        }!!
        assertFalse(gate.observedEffect(receipt, 2, "host"))
    }
    @Test fun receiverStartedDoesNotClaimPhysicalPlayback() {
        val gate = UI9HandoffReceiptAuthority()
        val a = gate.begin(8, "phone", "receiver")
        val receipt = gate.finish(a, 8, 8, "receiver", UI9HandoffKind.RECEIVER_STARTED, true, "session")!!
        assertEquals(UI9HandoffKind.RECEIVER_STARTED, receipt.kind)
        assertTrue(gate.current(receipt, 8, "receiver"))
    }
}
