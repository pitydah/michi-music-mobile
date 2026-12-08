package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9TouchArbiterTest {
    @Test fun oneContactCanClaimOnlyOnRelease() {
        val a = UI9TouchArbiter()
        a.begin(1); assertFalse(a.claim()); a.observe(1, true)
        assertTrue(a.claim()); assertFalse(a.claim())
    }
    @Test fun simultaneousSiblingsBothRejectedUntilAllReleased() {
        val a = UI9TouchArbiter()
        a.begin(1); a.observe(2, false); a.observe(2, false); a.observe(1, true)
        assertTrue(a.blocked); assertFalse(a.claim()); assertFalse(a.claim())
        a.reset(); a.begin(1); a.observe(1, true); assertTrue(a.claim())
    }
    @Test fun twoContactsInInitialEventCannotClaim() {
        val a = UI9TouchArbiter()
        a.begin(2); a.observe(1, true); assertFalse(a.claim())
    }
    @Test fun canceledGroupDoesNotPoisonNextSemanticOrPhysicalAction() {
        val a = UI9TouchArbiter()
        a.begin(1); a.observe(2, false); a.reset(); assertFalse(a.blocked); assertTrue(a.claim())
        a.begin(1); a.observe(1, true); assertTrue(a.claim())
    }
    @Test fun directSemanticActionsWithoutContactAreNotDebounced() {
        val a = UI9TouchArbiter(); assertTrue(a.claim()); assertTrue(a.claim())
    }
    @Test fun pressedFeedbackImmediateAndReleaseAnimated() {
        assertEquals(UI9IconPressVisual(.9f, .6f, true), ui9IconPressVisual(true,true,false,false,false,false))
        assertEquals(UI9IconPressVisual(1f,1f,false), ui9IconPressVisual(false,true,false,false,false,false))
    }
    @Test fun cancellationLoadingDisabledAndReducedMotionRestoreImmediately() {
        val neutral = UI9IconPressVisual(1f,1f,true)
        assertEquals(neutral, ui9IconPressVisual(true,true,false,true,false,false))
        assertEquals(neutral, ui9IconPressVisual(true,true,true,false,false,false))
        assertEquals(neutral, ui9IconPressVisual(true,false,false,false,false,false))
        assertEquals(UI9IconPressVisual(1f,.6f,true), ui9IconPressVisual(true,true,false,false,true,false))
    }
    @Test fun highContrastRetainsMoreInk() {
        assertEquals(UI9IconPressVisual(.9f,.85f,true), ui9IconPressVisual(true,true,false,false,false,true))
    }
    @Test fun deepestNominatedTargetWinsEvenWhenParentClaimsFirst() {
        val a = UI9TouchArbiter(); val parent = Any(); val child = Any()
        a.begin(1); a.nominate(parent); a.nominate(child); a.observe(1, true)
        assertFalse(a.claim(true, parent)); assertTrue(a.claim(true, child)); assertFalse(a.claim(true, child))
    }
    @Test fun disabledOrRetiredChildDoesNotFallBackToParent() {
        val a = UI9TouchArbiter(); val parent = Any(); val child = Any()
        a.begin(1); a.nominate(parent); a.nominate(child); a.observe(1, true)
        assertFalse(a.claim(true, parent)); assertFalse(a.claim(false)); assertFalse(a.claim(true))
        a.reset(); a.begin(1); a.nominate(parent); a.observe(1, true); assertTrue(a.claim(true, parent))
    }
    @Test fun nominationAfterReleaseCannotStealContact() {
        val a = UI9TouchArbiter(); val parent = Any(); val replacement = Any()
        a.begin(1); a.nominate(parent); a.observe(1, true); a.nominate(replacement)
        assertFalse(a.claim(true, replacement)); assertTrue(a.claim(true, parent))
    }
    @Test fun valueEqualOwnersCannotShareContact() {
        data class Target(val id: String)
        val a = UI9TouchArbiter(); val old = Target("x"); val fresh = Target("x")
        a.begin(1); a.nominate(old); a.observe(1, true)
        assertFalse(a.claim(true, fresh)); assertTrue(a.claim(true, old))
    }
    @Test fun physicalOwnerWithoutNominationCannotClaim() {
        val arbiter = UI9TouchArbiter(); val owner = Any()
        arbiter.begin(1); arbiter.observe(1, true)
        assertFalse(arbiter.claim(true, owner))
        arbiter.reset(); arbiter.begin(1); arbiter.nominate(owner); arbiter.observe(1, true)
        assertFalse(arbiter.claim(true)); assertTrue(arbiter.claim(true, owner))
    }
    @Test fun nominatedChildOwnsCapturedReceiptEvenWhenParentFinishesFirst() {
        val a = UI9TouchArbiter(); val parent = Any(); val child = Any()
        a.begin(1); a.nominate(parent); val p = requireNotNull(a.capture(parent))
        a.nominate(child); val c = requireNotNull(a.capture(child)); a.observe(1, true)
        assertFalse(p.finish()); assertTrue(c.finish()); assertFalse(c.finish())
    }
    @Test fun genericDragMayReserveAfterSlopButCannotStealUnreservedTap() {
        val a = UI9TouchArbiter(); val row = Any()
        a.begin(1); val drag = requireNotNull(a.capture()); a.nominate(row)
        val tap = requireNotNull(a.capture(row)); a.observe(1, true)
        assertFalse(drag.finish()); assertTrue(tap.finish())
        a.begin(1); val secondDrag = requireNotNull(a.capture()); a.nominate(row)
        val secondTap = requireNotNull(a.capture(row)); assertTrue(secondDrag.reserve())
        a.observe(1, true); assertFalse(secondTap.finish()); assertTrue(secondDrag.finish())
    }
    @Test fun canceledReservedDragCannotFallBackToNominatedRow() {
        val a = UI9TouchArbiter(); val row = Any(); a.begin(1)
        val drag = requireNotNull(a.capture()); a.nominate(row); val tap = requireNotNull(a.capture(row))
        assertTrue(drag.reserve()); drag.abandon(); a.observe(1, true); assertFalse(tap.finish())
    }
}
