package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9WindowContactAuthorityTest {
    @Test fun metadataHandoffWaitsForExactModalAndNativeFocus() {
        val root = UI9WindowContactAuthority(); val modal = UI9WindowContactAuthority()
        root.childOpened(modal); root.setWindowFocused(false)
        val permit = requireNotNull(root.captureHandoff()); assertTrue(permit.valid()); assertFalse(permit.consume())
        root.childClosed(modal); assertFalse(permit.consume())
        root.setWindowFocused(true); assertTrue(permit.consume()); assertFalse(permit.consume())
    }
    @Test fun replacementModalAndBackgroundInvalidateHandoffEvenAfterReturn() {
        val root = UI9WindowContactAuthority(); val a = UI9WindowContactAuthority(); root.childOpened(a)
        val first = requireNotNull(root.captureHandoff()); root.childClosed(a)
        val b = UI9WindowContactAuthority(); root.childOpened(b); root.childClosed(b)
        assertFalse(first.consume())
        val second = requireNotNull(root.captureHandoff()); root.setForeground(false); root.setForeground(true)
        assertFalse(second.consume())
    }
    @Test fun unrelatedTwoModalStackCannotAuthorizeDeferredNavigation() {
        val root = UI9WindowContactAuthority(); root.childOpened(UI9WindowContactAuthority()); root.childOpened(UI9WindowContactAuthority())
        assertNull(root.captureHandoff())
    }
    @Test fun nativeFocusLossDoesNotRevokeFocusedModal() {
        val parent = UI9WindowContactAuthority(); val modal = UI9WindowContactAuthority()
        parent.childOpened(modal); modal.begin(1)
        val permit = requireNotNull(modal.capture()); assertTrue(permit.reserve())
        parent.setWindowFocused(false)
        modal.observe(1,true); assertTrue(permit.finish())
        assertFalse(parent.open); assertTrue(modal.open)
    }
    @Test fun nativeFocusAbaRevokesOldGestureAndSemanticRevision() {
        val window = UI9WindowContactAuthority(); val old = window.revision
        window.begin(1); val permit = requireNotNull(window.capture())
        window.setWindowFocused(false); window.setWindowFocused(true)
        assertFalse(window.current(old)); window.observe(1,true); assertFalse(permit.finish())
        window.reset(); window.begin(1); val fresh = requireNotNull(window.capture())
        window.observe(1,true); assertTrue(fresh.finish())
    }
    @Test fun nativeDismissalAfterFocusLossStillBelongsToTopOwnerOnly() {
        val parent = UI9WindowContactAuthority(); val first = UI9WindowContactAuthority(); val second = UI9WindowContactAuthority()
        parent.childOpened(first); parent.childOpened(second); second.setWindowFocused(false)
        assertFalse(first.canDismiss); assertFalse(parent.canDismiss); assertTrue(second.canDismiss); assertFalse(second.open)
        parent.childClosed(second); assertFalse(second.canDismiss); assertTrue(first.canDismiss)
    }
    @Test fun nativeFocusNeverOverridesBackgroundLifecycle() {
        val window = UI9WindowContactAuthority(); window.setForeground(false); window.setWindowFocused(false); window.setWindowFocused(true)
        assertFalse(window.open); assertFalse(window.canDismiss); assertFalse(window.claim(false))
    }
    @Test fun revisionCallbackRunsEvenWhenOpenBooleanRemainsEqual() {
        var changed = 0; val window = UI9WindowContactAuthority(onRevisionChanged = { changed++ })
        val previous = window.revision; window.revokeInteractions(); assertTrue(window.open)
        assertFalse(window.current(previous)); assertEquals(1,changed)
    }
    @Test fun modalDoesNotInheritParentContact() {
        val parent = UI9WindowContactAuthority(); val child = UI9WindowContactAuthority()
        parent.begin(1); parent.childOpened(child)
        assertTrue(parent.blocked); assertFalse(parent.claim()); assertTrue(child.claim())
        child.begin(1); child.observe(1, true); assertTrue(child.claim()); assertFalse(child.claim())
    }
    @Test fun dismissingChildDoesNotReauthorizeOldParentRelease() {
        val parent = UI9WindowContactAuthority(); val child = Any()
        parent.begin(1); parent.childOpened(child); parent.childClosed(child)
        parent.observe(1, true); assertFalse(parent.claim())
        parent.reset(); parent.begin(1); parent.observe(1, true); assertTrue(parent.claim())
    }
    @Test fun twoChildrenRequireBothExactLeasesToClose() {
        val parent = UI9WindowContactAuthority(); val a = Any(); val b = Any()
        parent.childOpened(a); parent.childOpened(b); parent.childClosed(a); parent.childClosed(a)
        assertFalse(parent.claim()); parent.childClosed(b); assertTrue(parent.claim())
    }
    @Test fun equalTokensDoNotShareLease() {
        data class Token(val id: String)
        val parent = UI9WindowContactAuthority(); val a = Token("a"); val b = Token("a")
        parent.childOpened(a); parent.childClosed(b); assertFalse(parent.claim())
        parent.childClosed(a); assertTrue(parent.claim())
    }
    @Test fun gestureStartedBehindModalRemainsRevokedAfterDismissal() {
        val parent = UI9WindowContactAuthority(); val child = Any()
        parent.childOpened(child); parent.begin(1); parent.childClosed(child)
        parent.observe(1,true); assertFalse(parent.claim()); parent.reset(); assertTrue(parent.claim())
    }
    @Test fun modalSiblingsRejectMultitouchAndNextContactRecovers() {
        val child = UI9WindowContactAuthority()
        child.begin(1); child.observe(2,false); child.observe(1,true); assertFalse(child.claim())
        child.reset(); child.begin(1); child.observe(1,true); assertTrue(child.claim())
    }
    @Test fun retiredWindowNeverAdmitsLateSemanticOrPhysicalAction() {
        val child = UI9WindowContactAuthority(); child.retire(); child.reset()
        child.begin(1); child.observe(1,true); assertFalse(child.claim()); assertTrue(child.blocked)
        child.reset(); assertFalse(child.claim())
    }
    @Test fun nestedModalDoesNotReenableGrandparent() {
        val root = UI9WindowContactAuthority(); val child = UI9WindowContactAuthority(); val inner = Any()
        root.childOpened(child); child.childOpened(inner); assertFalse(root.claim()); assertFalse(child.claim())
        child.childClosed(inner); assertTrue(child.claim()); assertFalse(root.claim())
        child.retire(); root.childClosed(child); assertTrue(root.claim()); assertFalse(child.claim())
    }
    @Test fun destinationPauseResumeRevokesOldContact() {
        val row = UI9RowGesturePolicy("a", true)
        row.begin(); row.setForeground(false); row.setForeground(true); row.release()
        assertFalse(row.admit()); row.reset(); row.begin(); row.release(); assertTrue(row.admit())
    }
    @Test fun backgroundRejectsSemanticAndPhysicalUntilResumed() {
        val row = UI9RowGesturePolicy("a", true)
        row.setForeground(false); assertFalse(row.admit()); row.begin(); row.release(); assertFalse(row.admit())
        row.reset(); row.setForeground(true); assertTrue(row.admit())
    }
    @Test fun rowRetirementIsPermanentAcrossResume() {
        val row = UI9RowGesturePolicy("a", true); row.retire(); row.setForeground(true)
        row.begin(); row.release(); assertFalse(row.admit()); row.reset(); assertFalse(row.admit())
    }
    @Test fun onlyTopSiblingAndItsDescendantCanDispatch() {
        val root = UI9WindowContactAuthority(); val a = UI9WindowContactAuthority()
        val b = UI9WindowContactAuthority(); val inner = UI9WindowContactAuthority()
        root.childOpened(a); a.childOpened(inner); assertTrue(inner.claim())
        root.childOpened(b); assertFalse(inner.claim()); assertFalse(a.claim()); assertTrue(b.claim())
        root.childClosed(b); assertTrue(inner.claim()); assertFalse(a.claim()); assertFalse(b.claim())
    }
    @Test fun coveredSiblingReleaseNeverBecomesFreshTap() {
        val root = UI9WindowContactAuthority(); val a = UI9WindowContactAuthority(); val b = UI9WindowContactAuthority()
        root.childOpened(a); a.begin(1); root.childOpened(b); root.childClosed(b)
        a.observe(1,true); assertFalse(a.claim()); a.reset(); a.begin(1); a.observe(1,true); assertTrue(a.claim())
    }
    @Test fun closingCoveredSiblingDoesNotCancelTopGesture() {
        val root = UI9WindowContactAuthority(); val a = UI9WindowContactAuthority(); val b = UI9WindowContactAuthority()
        root.childOpened(a); root.childOpened(b); b.begin(1); root.childClosed(a)
        b.observe(1,true); assertTrue(b.claim()); assertFalse(a.claim())
    }
    @Test fun duplicateOpenDoesNotPromoteCoveredSibling() {
        val root = UI9WindowContactAuthority(); val a = UI9WindowContactAuthority(); val b = UI9WindowContactAuthority()
        root.childOpened(a); root.childOpened(b); root.childOpened(a)
        assertFalse(a.claim()); assertTrue(b.claim())
    }
    @Test fun parentRetirementRevokesEntireTree() {
        val root = UI9WindowContactAuthority(); val child = UI9WindowContactAuthority(); val inner = UI9WindowContactAuthority()
        root.childOpened(child); child.childOpened(inner); root.retire()
        assertFalse(root.claim()); assertFalse(child.claim()); assertFalse(inner.claim())
    }
    @Test fun blockedStateIsPublishedToCoveredAndRevealedBranches() {
        var blockedA = false; var blockedB = false
        val root = UI9WindowContactAuthority(); val a = UI9WindowContactAuthority { blockedA = it }
        val b = UI9WindowContactAuthority { blockedB = it }
        root.childOpened(a); assertFalse(blockedA); root.childOpened(b); assertTrue(blockedA); assertFalse(blockedB)
        root.childClosed(b); assertFalse(blockedA); assertTrue(blockedB)
    }
    @Test fun rejectsCyclesAndReusingRetiredChild() {
        val root = UI9WindowContactAuthority(); val child = UI9WindowContactAuthority()
        root.childOpened(child); child.childOpened(root); assertTrue(child.claim())
        root.childClosed(child); root.childOpened(child); assertTrue(root.claim()); assertFalse(child.claim())
    }
    @Test fun backgroundContactCannotResumeWithOldRelease() {
        val window = UI9WindowContactAuthority()
        window.begin(1)
        window.setForeground(false)
        window.setForeground(true)
        window.observe(1, true)
        assertFalse(window.claim(true))
        window.reset()
        assertTrue(window.claim(false))
    }
    @Test fun backgroundBlocksSemanticAndNativeDismissal() {
        val window = UI9WindowContactAuthority()
        window.setForeground(false)
        assertFalse(window.open)
        assertFalse(window.claim(false))
        window.setForeground(true)
        assertTrue(window.claim(false))
    }
    @Test fun backgroundAncestorRevokesDescendantEvenWithResumedChildLifecycle() {
        val parent = UI9WindowContactAuthority()
        val child = UI9WindowContactAuthority()
        parent.childOpened(child)
        child.begin(1)
        parent.setForeground(false)
        assertFalse(child.open)
        assertFalse(child.claim(false))
        parent.setForeground(true)
        child.observe(1, true)
        assertFalse(child.claim(true))
        child.reset()
        assertTrue(child.claim(false))
    }
    @Test fun retiredParentCannotCreateAnIndependentWindow() {
        val parent = UI9WindowContactAuthority()
        parent.retire()
        val child = UI9WindowContactAuthority()
        parent.childOpened(child)
        assertFalse(child.open)
        assertFalse(child.claim(false))
    }
    @Test fun openSignalIsIndependentFromBlockedContact() {
        var open = true
        val parent = UI9WindowContactAuthority(onOpenChanged = { open = it })
        parent.begin(2)
        assertTrue(open); assertTrue(parent.blocked)
        val child = UI9WindowContactAuthority()
        parent.childOpened(child)
        assertFalse(open); assertTrue(parent.blocked)
        parent.childClosed(child)
        assertTrue(open); assertTrue(parent.blocked)
    }
    @Test fun nominatedChildRemainsExclusiveAcrossRejectedParentClaim() {
        val root = UI9WindowContactAuthority(); val parent = Any(); val child = Any()
        root.begin(1); root.nominate(parent); root.nominate(child); root.observe(1, true)
        assertFalse(root.claim(true, parent)); assertTrue(root.claim(true, child))
    }
    @Test fun coveredNominatedTargetCannotDispatchAfterModalCloses() {
        val root = UI9WindowContactAuthority(); val target = Any(); val modal = Any()
        root.begin(1); root.nominate(target); root.childOpened(modal); root.childClosed(modal)
        root.observe(1, true); assertFalse(root.claim(true, target))
    }
}
