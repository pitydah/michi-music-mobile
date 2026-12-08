package org.michimusic.mobile.navigation

import org.junit.Assert.*
import org.junit.Test

class UI9FocusReturnLedgerTest {
    @Test fun exactKeyboardOpenerRestoresOnlyAfterNewActivationOnce() {
        val ledger = UI9FocusReturnLedger<String>(); val a = Any(); val b = Any()
        ledger.record("owner/song/file"); ledger.prepare(a) { it == "owner/song/file" }
        assertNull(ledger.takeOnReturn(a)); assertEquals("owner/song/file",ledger.takeOnReturn(b)); assertNull(ledger.takeOnReturn(Any()))
    }
    @Test fun touchAndDifferentSourceDoNotRestoreKeyboardFocus() {
        val ledger = UI9FocusReturnLedger<String>(); val a = Any()
        ledger.record(null); ledger.prepare(a) { true }; assertNull(ledger.takeOnReturn(Any()))
        ledger.record("owner-a/song"); ledger.prepare(a) { it == "owner-b/song" }; assertNull(ledger.takeOnReturn(Any()))
    }
    @Test fun cancelledOldLaunchCannotClearNewOwnerReceipt() {
        val ledger = UI9FocusReturnLedger<String>(); val a = Any(); val b = Any()
        ledger.record("first"); ledger.prepare(a) { true }
        ledger.record("second"); ledger.prepare(b) { true }; ledger.cancel(a)
        assertEquals("second",ledger.takeOnReturn(Any()))
    }
    @Test fun cancelAndDiscardNeverRestoreStaleMenu() {
        val ledger = UI9FocusReturnLedger<String>(); val a = Any()
        ledger.record("old"); ledger.discardCandidate(); ledger.prepare(a) { true }; assertNull(ledger.takeOnReturn(Any()))
        ledger.record("new"); ledger.prepare(a) { true }; ledger.cancel(a); assertNull(ledger.takeOnReturn(Any()))
    }
}
