package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.player.UI9LocalControlResult

class UI9NoticeLeaseTest {
    @Test fun pendingGateReleasesOnlyAfterTerminalOrRetirement() {
        val lease = UI9NoticeLease()
        assertFalse(lease.pending())
        val attempt = lease.begin(); assertTrue(lease.pending())
        assertTrue(lease.finish(attempt)); assertFalse(lease.pending())
        lease.begin(); assertTrue(lease.pending()); lease.retire(); assertFalse(lease.pending())
    }
    @Test fun obsoleteCompletionCannotFinishNewAttempt() {
        val lease = UI9NoticeLease(); val old = lease.begin(); val next = lease.begin()
        assertFalse(lease.finish(old)); assertTrue(lease.finish(next)); assertFalse(lease.finish(next))
    }
    @Test fun timeoutAndCallbackAreMutuallyExclusive() {
        val lease = UI9NoticeLease(); val attempt = lease.begin()
        assertTrue(lease.finish(attempt)); assertFalse(lease.finish(attempt)); assertTrue(lease.current(attempt))
    }
    @Test fun retirementInvalidatesTerminalAndPending() {
        val lease = UI9NoticeLease(); val attempt = lease.begin(); lease.finish(attempt); lease.retire()
        assertFalse(lease.current(attempt)); assertFalse(lease.finish(attempt))
        val pending = lease.begin(); lease.retire(); assertFalse(lease.finish(pending))
    }
    @Test fun newOwnerCannotInheritOldAttempt() {
        val first = UI9NoticeLease(); val second = UI9NoticeLease(); val old = first.begin()
        second.begin(); assertFalse(second.finish(old))
    }
    @Test fun uncertaintyNeverPulsesAndNoticeIsExplicit() {
        assertNull(ui9SelectionReceiptFeedback(UI9LocalControlResult.ACCEPTED))
        assertTrue(ui9SelectionReceiptNotice(UI9LocalControlResult.ACCEPTED).contains("no confirmada"))
        assertEquals(UI9ResultFeedback.CONFIRMED, ui9SelectionReceiptFeedback(UI9LocalControlResult.CONFIRMED))
        assertEquals(UI9ResultFeedback.REJECTED, ui9SelectionReceiptFeedback(UI9LocalControlResult.REJECTED))
    }
}
