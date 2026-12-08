package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.mobile.screens.PlaylistItem

class UI9VisualEditSessionTest {
    private val playlist = PlaylistItem("p", "mix", 1, trackIds = listOf("a"))
    private fun session() = UI9VisualEditSession(playlist, PlaylistVisualState())
    @Test fun onlyOneAttemptCanBeInFlight() {
        val s = session(); val token = s.begin()!!
        assertTrue(s.permits(token)); assertTrue(s.busy); assertNull(s.begin()); assertFalse(s.tryClose())
        assertTrue(s.claimCommit(token)); assertFalse(s.claimCommit(token)); assertFalse(s.permits(token))
        assertTrue(s.finish(token, true)); assertFalse(s.permits(token)); assertNull(s.begin())
    }
    @Test fun rejectionCanRetryButOldAttemptCannotWriteOrComplete() {
        val s = session(); val old = s.begin()!!
        assertTrue(s.finish(old, false)); val next = s.begin()!!
        assertFalse(s.permits(old)); assertFalse(s.finish(old, true)); assertTrue(s.permits(next))
    }
    @Test fun disposalRevokesEvenAnInFlightWritePermit() {
        val s = session(); val token = s.begin()!!; s.invalidate()
        assertFalse(s.permits(token)); assertFalse(s.claimCommit(token)); assertFalse(s.finish(token, true)); assertNull(s.begin())
    }
    @Test fun reopenHasIndependentAuthority() {
        val old = session(); val token = old.begin()!!; old.invalidate()
        val fresh = session(); val next = fresh.begin()!!
        assertFalse(fresh.permits(token)); assertTrue(fresh.permits(next)); assertFalse(old.finish(token, true))
    }
    @Test fun twoWorkersCannotBothClaimTheSameCommit() {
        val s = session(); val token = s.begin()!!
        val start = java.util.concurrent.CountDownLatch(1)
        val winners = java.util.concurrent.atomic.AtomicInteger()
        val workers = List(2) { Thread { start.await(); if (s.claimCommit(token)) winners.incrementAndGet() } }
        workers.forEach { it.start() }; start.countDown(); workers.forEach { it.join() }
        assertEquals(1, winners.get()); assertTrue(s.finish(token, true))
    }
    @Test fun closedEditorCannotBeReused() {
        val s = session(); assertTrue(s.tryClose()); assertNull(s.begin()); assertFalse(s.tryClose())
    }
    @Test fun changedTargetRevokesPendingButDoesNotRevokeAdmittedCommit() {
        val s = session(); val first = s.begin()!!; s.revokeBeforeCommit()
        assertFalse(s.claimCommit(first)); assertTrue(s.finish(first, false))
        val next = s.begin()!!; assertTrue(s.claimCommit(next)); s.revokeBeforeCommit()
        assertTrue(s.finish(next, true))
    }
    @Test fun independentPlaylistsDoNotShareModalBusyState() {
        val first = session()
        val second = UI9VisualEditSession(playlist.copy(id="other"), PlaylistVisualState())
        val a = first.begin()!!; val b = second.begin()!!
        assertTrue(first.claimCommit(a)); assertTrue(second.claimCommit(b))
        first.invalidate(); assertTrue(second.finish(b, true))
    }
    @Test fun targetSnapshotRejectsChangedContentOrName() {
        val s = session(); assertTrue(s.matches(playlist)); assertFalse(s.matches(null))
        assertFalse(s.matches(playlist.copy(name="new")))
        assertFalse(s.matches(playlist.copy(trackIds=listOf("b"))))
    }
    @Test fun uncertainCommitRevokesPermitAndPreventsBlindRetry() {
        val s = session(); val token = s.begin()!!
        assertFalse(s.hasClaimedCommit(token)); assertTrue(s.claimCommit(token)); assertTrue(s.hasClaimedCommit(token))
        assertTrue(s.finishUncertain(token)); assertFalse(s.busy); assertFalse(s.permits(token)); assertFalse(s.hasClaimedCommit(token))
        assertNull(s.begin()); assertFalse(s.finish(token, true)); assertTrue(s.tryClose())
    }
    @Test fun staleUncertaintyCannotRevokeCurrentVisualAttempt() {
        val s = session(); val old = s.begin()!!; assertTrue(s.finish(old, false)); val fresh = s.begin()!!
        assertFalse(s.finishUncertain(old)); assertTrue(s.permits(fresh)); assertTrue(s.busy)
    }
    @Test fun observationExpiryBeforeCommitRevokesAuthorization() {
        val s = session(); val token = s.begin()!!
        assertTrue(s.finishUncertain(token)); assertFalse(s.claimCommit(token)); assertFalse(s.permits(token))
        assertFalse(s.finish(token,true)); assertTrue(s.tryClose())
    }
    @Test fun observationExpiryAfterClaimDoesNotReportLateSuccess() {
        val s = session(); val token = s.begin()!!
        assertTrue(s.claimCommit(token)); assertTrue(s.finishUncertain(token))
        assertFalse(s.finish(token,true)); assertNull(s.begin()); assertTrue(s.tryClose())
    }
}
