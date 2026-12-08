package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9ModalGateTest {
    @Test fun terminalActionConsumesOwner() {
        val gate = UI9ModalGate()
        assertTrue(gate.tryClose()); assertFalse(gate.tryClose()); assertNull(gate.begin())
    }
    @Test fun busyRejectsDismissAndReentry() {
        val gate = UI9ModalGate(); assertNotNull(gate.begin())
        assertTrue(gate.isBusy); assertNull(gate.begin()); assertFalse(gate.tryClose())
    }
    @Test fun failurePermitsRetryButSuccessConsumes() {
        val gate = UI9ModalGate(); val a = requireNotNull(gate.begin())
        assertTrue(gate.finish(a, false)); val b = requireNotNull(gate.begin())
        assertTrue(gate.finish(b, true)); assertNull(gate.begin()); assertFalse(gate.finish(b, false))
    }
    @Test fun disposedOwnerCannotPublishLateResult() {
        val gate = UI9ModalGate(); val a = requireNotNull(gate.begin()); gate.invalidate()
        assertFalse(gate.finish(a, true)); assertFalse(gate.tryClose()); assertNotNull(UI9ModalGate().begin())
    }
    @Test fun sameIdDoesNotShareModalIdentityAcrossSourcesOrFiles() {
        val a = UI9ModalTrackIdentity("id", "local", "LOCAL", "content://a", 20L, "digest-a")
        assertNotEquals(a, a.copy(sourceId = "other")); assertNotEquals(a, a.copy(origin = "STREAMING"))
        assertNotEquals(a, a.copy(uri = "content://b")); assertNotEquals(a, a.copy(size = 21L))
    }
    @Test fun previousAttemptFinallyCannotReleaseNewAttempt() {
        val gate = UI9ModalGate(); val a = requireNotNull(gate.begin())
        assertTrue(gate.finish(a, false)); val b = requireNotNull(gate.begin())
        assertFalse(gate.finish(a, false)); assertTrue(gate.isBusy); assertTrue(gate.finish(b, true))
    }
    @Test fun lateSuccessCannotConsumeRetry() {
        val gate = UI9ModalGate(); val a = requireNotNull(gate.begin()); gate.finish(a, false)
        val b = requireNotNull(gate.begin()); assertFalse(gate.finish(a, true)); assertTrue(gate.isBusy)
        assertTrue(gate.finish(b, false)); assertTrue(gate.isOpen)
    }
    @Test fun attemptFromDifferentOwnerCannotCompleteOperation() {
        val a = UI9ModalGate(); val b = UI9ModalGate()
        val at = requireNotNull(a.begin()); val bt = requireNotNull(b.begin())
        assertFalse(b.finish(at, true)); assertFalse(a.finish(bt, false)); assertTrue(a.isBusy && b.isBusy)
    }
    @Test fun replacementAtSameUriRetiresModalOwner() {
        val original = UI9ModalTrackIdentity("id", "local", "LOCAL", "content://a", 20L, "digest-a")
        val replacement = original.copy(digest = "digest-b")
        assertNotEquals(original, replacement)
        val oldGate = UI9ModalGate(); val attempt = requireNotNull(oldGate.begin())
        oldGate.invalidate()
        val newGate = UI9ModalGate(); val fresh = requireNotNull(newGate.begin())
        assertFalse(oldGate.finish(attempt, true)); assertFalse(newGate.finish(attempt, true))
        assertTrue(newGate.finish(fresh, true))
    }
    @Test fun staleOwnerCannotStartOrDismiss() {
        val a = UI9ModalGate(); val b = UI9ModalGate()
        assertNull(a.begin(ownerCurrent = false)); assertNull(a.begin())
        assertFalse(b.tryClose(ownerCurrent = false)); assertFalse(b.tryClose())
    }
    @Test fun staleOwnerCannotPublishEvenBeforeDisposal() {
        val a = UI9ModalGate(); val token = requireNotNull(a.begin())
        assertFalse(a.finish(token, true, ownerCurrent = false))
        assertFalse(a.finish(token, true)); assertNull(a.begin())
    }
    @Test fun staleTokenCannotInvalidateCurrentAttempt() {
        val a = UI9ModalGate(); val old = requireNotNull(a.begin())
        assertTrue(a.finish(old, false)); val current = requireNotNull(a.begin())
        assertFalse(a.finish(old, true, ownerCurrent = false)); assertTrue(a.isBusy)
        assertTrue(a.finish(current, true, ownerCurrent = true))
    }
    @Test fun uncertainWriteAllowsCloseButNeverRetryOrLateSuccess() {
        val gate = UI9ModalGate(); val token = requireNotNull(gate.begin())
        assertTrue(gate.finishUncertain(token)); assertFalse(gate.isBusy); assertFalse(gate.isOpen)
        assertNull(gate.begin()); assertFalse(gate.finish(token, true)); assertTrue(gate.tryClose())
        assertFalse(gate.tryClose())
    }
    @Test fun uncertainStaleTokenCannotUnlockNewWrite() {
        val gate = UI9ModalGate(); val old = requireNotNull(gate.begin()); gate.finish(old, false)
        val current = requireNotNull(gate.begin()); assertFalse(gate.finishUncertain(old, false))
        assertTrue(gate.isBusy); assertTrue(gate.finish(current, true))
    }
    @Test fun uncertainObsoleteOwnerCannotPublishOrCloseReplacement() {
        val gate = UI9ModalGate(); val token = requireNotNull(gate.begin()); val other = UI9ModalGate()
        assertFalse(gate.finishUncertain(token, false)); assertFalse(gate.tryClose()); assertTrue(other.isOpen)
    }
    @Test fun externalBusyBlocksNormalDismissButNotReview() {
        val gate = UI9ModalGate()
        assertFalse(gate.canDismiss(externalBusy = true))
        assertFalse(gate.tryClose(externalBusy = true))
        val token = requireNotNull(gate.begin())
        assertFalse(gate.canDismiss()); assertTrue(gate.finishUncertain(token))
        assertTrue(gate.requiresReview); assertTrue(gate.canDismiss(externalBusy = true))
        assertTrue(gate.tryClose(externalBusy = true)); assertFalse(gate.canDismiss())
    }
    @Test fun expiredAttemptCannotPublishAfterClosingOrReopening() {
        val gate = UI9ModalGate(); val token = requireNotNull(gate.begin())
        assertTrue(gate.finishUncertain(token)); assertFalse(gate.finish(token, true))
        assertTrue(gate.tryClose(externalBusy = true))
        val reopened = UI9ModalGate(); val fresh = requireNotNull(reopened.begin())
        assertFalse(reopened.finishUncertain(token)); assertFalse(reopened.finish(token,true))
        assertTrue(reopened.finish(fresh,true))
    }
}
