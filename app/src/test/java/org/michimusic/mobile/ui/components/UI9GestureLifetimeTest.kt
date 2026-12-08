package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9GestureLifetimeTest {
    @Test fun renderAuthorityCannotRecoverAcrossBackgroundAndWindowFocusAba() {
        val life = UI9GestureLifetime(); val window = UI9WindowContactAuthority()
        val activation = requireNotNull(life.capture()); val revision = window.revision
        val live = { life.current(activation) && window.current(revision) }
        assertTrue(live()); life.foreground(false); window.setWindowFocused(false)
        life.foreground(true); window.setWindowFocused(true)
        assertFalse(live()); assertTrue(life.current(requireNotNull(life.capture())))
        assertTrue(window.current(window.revision))
    }
    @Test fun reservationPreventsSiblingTapAndSemanticAction() {
        val a = UI9TouchArbiter(); a.begin(1)
        val drag = requireNotNull(a.capture()); val tap = requireNotNull(a.capture())
        assertTrue(drag.reserve()); assertFalse(tap.reserve()); assertFalse(a.claim(false))
        a.observe(1, true)
        assertFalse(tap.finish()); assertFalse(a.claim()); assertTrue(drag.finish()); assertFalse(drag.finish())
    }
    @Test fun staleContactCannotClaimNewGroup() {
        val a = UI9TouchArbiter(); a.begin(1); val old = requireNotNull(a.capture()); a.reset(); a.begin(1)
        val fresh = requireNotNull(a.capture()); a.observe(1,true)
        assertFalse(old.current()); assertFalse(old.finish()); assertTrue(fresh.finish())
    }
    @Test fun secondFingerRevokesReservedDragEvenAfterItLeaves() {
        val a = UI9TouchArbiter(); a.begin(1); val p = requireNotNull(a.capture()); assertTrue(p.reserve())
        a.observe(2,false); a.observe(1,true)
        assertFalse(p.current()); assertFalse(p.finish()); assertNull(a.capture())
    }
    @Test fun cancellationOfOwnedDragDoesNotAuthorizeSiblingRelease() {
        val a = UI9TouchArbiter(); a.begin(1); val drag = requireNotNull(a.capture()); val tap = requireNotNull(a.capture())
        assertTrue(drag.reserve()); drag.abandon(); a.observe(1,true); assertFalse(tap.finish())
        a.reset(); a.begin(1); val next = requireNotNull(a.capture()); a.observe(1,true); assertTrue(next.finish())
    }
    @Test fun unownedObserverDoesNotStealTap() {
        val a = UI9TouchArbiter(); a.begin(1); val observer = requireNotNull(a.capture()); val tap = requireNotNull(a.capture())
        observer.abandon(); a.observe(1,true); assertTrue(tap.finish())
    }
    @Test fun captureOnUpIsRejected() {
        val a = UI9TouchArbiter(); a.begin(1); a.observe(1,true); assertNull(a.capture())
    }
    @Test fun modalCoverAndUncoverInvalidatesDelayedCommit() {
        val w = UI9WindowContactAuthority(); val revision = w.revision; w.begin(1)
        val p = UI9GesturePermit({ w.current(revision) }, requireNotNull(w.capture()))
        assertTrue(p.reserve()); w.observe(1,true); assertTrue(p.finish()); w.reset(); assertTrue(p.lifetimeCurrent())
        val modal = Any(); w.childOpened(modal); w.childClosed(modal)
        assertFalse(p.lifetimeCurrent()); assertFalse(p.finish())
    }
    @Test fun navigationRevokesEntireTreeWithoutClosingIt() {
        val root = UI9WindowContactAuthority(); val child = UI9WindowContactAuthority(); root.childOpened(child)
        val revision = child.revision; child.begin(1); val p = requireNotNull(child.capture()); root.revokeInteractions()
        assertTrue(child.open); assertFalse(child.current(revision)); child.observe(1,true); assertFalse(p.finish())
        child.reset(); child.begin(1); val fresh = requireNotNull(child.capture()); child.observe(1,true); assertTrue(fresh.finish())
    }
    @Test fun backgroundResumeIsNotTheSameDestinationLifetime() {
        val life = UI9GestureLifetime(); val first = requireNotNull(life.capture()); life.foreground(false)
        assertNull(life.capture()); life.foreground(true); assertFalse(life.current(first))
        val fresh = requireNotNull(life.capture()); assertTrue(life.current(fresh)); life.retire(); assertNull(life.capture())
    }
    @Test fun postReleaseCommitExpiresOnLifecycleChangeButNotNextTap() {
        val life = UI9GestureLifetime(); val epoch = requireNotNull(life.capture())
        val a = UI9TouchArbiter(); a.begin(1); val p = UI9GesturePermit({ life.current(epoch) }, requireNotNull(a.capture()))
        assertTrue(p.reserve()); a.observe(1,true); assertTrue(p.finish()); a.reset(); a.begin(1)
        assertTrue(p.lifetimeCurrent()); life.foreground(false); life.foreground(true); assertFalse(p.lifetimeCurrent())
    }
    @Test fun independentlyHostedTestSurfaceStillHasOneShotReceipt() {
        val p = UI9GesturePermit({ true }, null); assertTrue(p.reserve()); assertTrue(p.finish()); assertFalse(p.finish())
    }
    @Test fun abandonedReceiptNeverReactivates() {
        val p = UI9GesturePermit({ true }, null); p.abandon(); assertFalse(p.current()); assertFalse(p.finish())
    }
}
