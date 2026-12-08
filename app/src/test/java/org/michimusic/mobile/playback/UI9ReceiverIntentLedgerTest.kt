package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test

class UI9ReceiverIntentLedgerTest {
    private val authority = UI9ReceiverAuthority(UI9ReceiverCommandStamp(8, "stream", "token"), "session", "queue-a")
    private fun UI9ReceiverIntentLedger.tap(playing: Boolean = false, owner: UI9ReceiverAuthority = authority) =
        requireNotNull(reserve(owner, UI9ReceiverAction.TOGGLE, playing, "occurrence"))

    @Test fun rapidTogglesUsePendingIntentRatherThanStalePresentation() {
        val ledger = UI9ReceiverIntentLedger()
        val a = ledger.tap(); val b = ledger.tap(); val c = ledger.tap()
        assertFalse(a.paused); assertTrue(b.paused); assertFalse(c.paused)
    }
    @Test fun explicitPauseAndPlayPreserveTheirTarget() {
        val ledger = UI9ReceiverIntentLedger()
        val a = requireNotNull(ledger.reserve(authority, UI9ReceiverAction.PAUSE, false, "one"))
        val b = requireNotNull(ledger.reserve(authority, UI9ReceiverAction.PLAY, true, "two"))
        assertTrue(a.paused); assertFalse(b.paused); assertEquals("two", b.occurrence)
    }
    @Test fun idleToggleUsesObservedDecoder() {
        val ledger = UI9ReceiverIntentLedger()
        val a = ledger.tap(); ledger.finish(a)
        assertTrue(ledger.tap(playing = true).paused)
    }
    @Test fun foreignSessionCannotBorrowPendingIntent() {
        val ledger = UI9ReceiverIntentLedger(); ledger.tap()
        assertFalse(ledger.tap(owner = authority.copy(sessionId = "other")).paused)
    }
    @Test fun queueReplacementCannotBorrowPendingIntent() {
        val ledger = UI9ReceiverIntentLedger(); ledger.tap()
        assertFalse(ledger.tap(owner = authority.copy(queueIntent = "queue-b")).paused)
    }
    @Test fun epochAndTokenChangesInvalidatePendingBasis() {
        val ledger = UI9ReceiverIntentLedger(); ledger.tap()
        assertFalse(ledger.tap(owner = authority.copy(stamp = authority.stamp.copy(epoch = 9))).paused)
        assertFalse(ledger.tap(owner = authority.copy(stamp = authority.stamp.copy(token = "new"))).paused)
    }
    @Test fun missingTokenOrSessionRejectsWithoutReservation() {
        val ledger = UI9ReceiverIntentLedger(1)
        assertNull(ledger.reserve(authority.copy(sessionId = ""), UI9ReceiverAction.PLAY, false, null))
        assertNull(ledger.reserve(authority.copy(stamp = authority.stamp.copy(token = null)), UI9ReceiverAction.PLAY, false, null))
        assertNotNull(ledger.tap())
    }
    @Test fun capacityAndCompletionAreBounded() {
        val ledger = UI9ReceiverIntentLedger(1); val a = ledger.tap()
        assertNull(ledger.reserve(authority, UI9ReceiverAction.PLAY, false, null))
        ledger.finish(a); assertNotNull(ledger.tap())
    }
    @Test fun duplicateFinishCannotRetireAnotherReceipt() {
        val ledger = UI9ReceiverIntentLedger(1); val a = ledger.tap(); ledger.finish(a)
        ledger.tap(); ledger.finish(a)
        assertNull(ledger.reserve(authority, UI9ReceiverAction.PLAY, false, null))
    }
    @Test fun completingOlderRequestLeavesLatestPendingBasis() {
        val ledger = UI9ReceiverIntentLedger(); val a = ledger.tap(); val b = ledger.tap()
        ledger.finish(a); assertFalse(ledger.tap(playing = true).paused); ledger.finish(b)
    }
    @Test fun stopPreservesExactOccurrenceAndExplicitPause() {
        val ledger = UI9ReceiverIntentLedger(); val stop = requireNotNull(ledger.reserve(authority, UI9ReceiverAction.STOP, false, "exact"))
        assertTrue(stop.paused); assertEquals("exact", stop.occurrence)
        assertFalse(ledger.tap().paused)
    }
    @Test fun missingDecoderObservationRejectsRelativeButNotExplicitIntent() {
        val ledger = UI9ReceiverIntentLedger()
        assertNull(ledger.reserve(authority, UI9ReceiverAction.TOGGLE, null, null))
        val explicit = requireNotNull(ledger.reserve(authority, UI9ReceiverAction.PAUSE, null, null))
        assertTrue(explicit.paused)
        assertFalse(requireNotNull(ledger.reserve(authority, UI9ReceiverAction.TOGGLE, null, null)).paused)
    }
    @Test fun acknowledgementRequiresExactSessionAndPausedField() {
        val ledger = UI9ReceiverIntentLedger(); val pause = requireNotNull(ledger.reserve(authority, UI9ReceiverAction.PAUSE, true, "x"))
        assertFalse(ui9ReceiverAckMatches(pause, "", true)); assertFalse(ui9ReceiverAckMatches(pause, "other", true))
        assertFalse(ui9ReceiverAckMatches(pause, "session", false)); assertTrue(ui9ReceiverAckMatches(pause, "session", true))
    }
}
