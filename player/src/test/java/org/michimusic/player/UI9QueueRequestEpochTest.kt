package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9QueueRequestEpochTest {
    @Test fun latestReplacementWinsEvenInABA() {
        val gate = UI9QueueRequestEpoch()
        val a1 = gate.advance()
        val b = gate.advance()
        val a2 = gate.advance()
        val published = mutableListOf<Long>()
        assertFalse(gate.publishIfCurrent(b) { published += b })
        assertFalse(gate.publishIfCurrent(a1) { published += a1 })
        assertTrue(gate.publishIfCurrent(a2) { published += a2 })
        assertEquals(listOf(a2), published)
    }

    @Test fun reentrantPublicationDoesNotReportCurrent() {
        val epoch = UI9QueueRequestEpoch()
        val a = epoch.beginReplacement()
        assertFalse(epoch.publishIfCurrent(a) { epoch.beginReplacement() })
        assertFalse(epoch.canResume())
    }
    @Test fun finalConfirmationCannotOpenReentrantNewFence() {
        val epoch = UI9QueueRequestEpoch()
        val a = epoch.beginReplacement()
        var b = -1L
        assertFalse(epoch.confirmReplacement(a) { b = epoch.beginReplacement(); true })
        assertFalse(epoch.canResume())
        assertTrue(epoch.confirmReplacement(b) { true })
        assertTrue(epoch.canResume())
    }
    @Test fun failedConfirmationRemainsBlockedAndCannotBeConsumedTwice() {
        val epoch = UI9QueueRequestEpoch()
        val a = epoch.beginReplacement()
        assertFalse(epoch.confirmReplacement(a) { false })
        assertFalse(epoch.canResume())
        assertTrue(epoch.confirmReplacement(a) { true })
        assertFalse(epoch.confirmReplacement(a) { true })
    }
    @Test fun localReservationRevokesOlderExternalBeforeIo() {
        val epoch = UI9QueueRequestEpoch()
        val external = epoch.beginReplacement()
        val local = epoch.reserveLocalReplacement()
        assertFalse(epoch.isCurrent(external))
        assertFalse(epoch.canResume())
        assertFalse(epoch.completeReplacement(local))
        assertFalse(epoch.confirmReplacement(local) { true })
        assertTrue(epoch.consumeLocalReplacement(local))
        assertFalse(epoch.consumeLocalReplacement(local))
        assertTrue(epoch.confirmReplacement(local) { true })
    }
    @Test fun newerExternalCannotBeOvertakenByOlderDeferredLocal() {
        val epoch = UI9QueueRequestEpoch()
        val deferred = epoch.reserveLocalReplacement()
        val external = epoch.beginReplacement()
        assertFalse(epoch.consumeLocalReplacement(deferred))
        assertTrue(epoch.confirmReplacement(external) { true })
    }
    @Test fun newerLocalReservationAndPauseInvalidateEarlierLoad() {
        val epoch = UI9QueueRequestEpoch()
        val a = epoch.reserveLocalReplacement()
        val b = epoch.reserveLocalReplacement()
        assertFalse(epoch.consumeLocalReplacement(a))
        epoch.advance()
        assertFalse(epoch.consumeLocalReplacement(b))
        assertFalse(epoch.canResume())
        val c = epoch.reserveLocalReplacement()
        assertTrue(epoch.consumeLocalReplacement(c))
        assertTrue(epoch.confirmReplacement(c) { true })
    }
    @Test fun controlRevokesEarlierObservationWithoutOpeningBlockedReplacement() {
        val epoch = UI9QueueRequestEpoch()
        val old = epoch.current()
        val admitted = epoch.admitControl { true }!!
        assertFalse(epoch.isCurrent(old))
        assertTrue(epoch.isCurrent(admitted))
        val pending = epoch.beginReplacement()
        assertNull(epoch.admitControl { fail("Must not inspect older queue"); true })
        assertTrue(epoch.isCurrent(pending))
        assertFalse(epoch.canResume())
    }
    @Test fun reentrantControlCannotSupersedeNewReplacement() {
        val epoch = UI9QueueRequestEpoch()
        var latest = -1L
        assertNull(epoch.admitControl { latest = epoch.beginReplacement(); true })
        assertTrue(epoch.isCurrent(latest))
        assertFalse(epoch.canResume())
    }
    @Test fun startupAndAppendSnapshotsAreRevokedByReplacement() {
        val gate = UI9QueueRequestEpoch()
        val startup = gate.current()
        val append = gate.current()
        val selected = gate.advance()
        assertFalse(gate.isCurrent(startup))
        assertFalse(gate.publishIfCurrent(append) { fail("Obsolete append") })
        assertTrue(gate.isCurrent(selected))
    }
}
