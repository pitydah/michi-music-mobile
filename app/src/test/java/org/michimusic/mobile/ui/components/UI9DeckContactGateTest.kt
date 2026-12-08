package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9DeckContactGateTest {
    @Test fun settlingAtDownCannotBecomeTapAfterAnimationEnds() {
        val g = UI9DeckContactGate(); g.begin(true, 1); g.observe(false, 1, 0f, 8f)
        assertTrue(g.suppressRelease(false)); assertTrue(g.suppressRelease(true))
    }
    @Test fun rearToFrontCannotReauthorizeOldContact() {
        val g = UI9DeckContactGate(); g.begin(true, 1); g.observe(false, 1, 1f, 8f)
        assertTrue(g.suppressRelease(false))
    }
    @Test fun invalidatedFrontCannotReauthorizeAba() {
        val g = UI9DeckContactGate(); g.begin(false, 1); g.revoke(); g.observe(false, 1, 0f, 8f)
        assertTrue(g.suppressRelease(false))
    }
    @Test fun normalTapAndJitterAllowed() {
        val g = UI9DeckContactGate(); g.begin(false, 1); g.observe(false, 1, 7f, 8f)
        assertFalse(g.suppressRelease(false))
    }
    @Test fun movementWithoutOwnerCannotOpenCard() {
        val g = UI9DeckContactGate(); g.begin(false, 1); g.observe(false, 1, 9f, 8f); g.observe(false, 1, 0f, 8f)
        assertTrue(g.suppressRelease(false)); assertFalse(g.suppressRelease(true))
    }
    @Test fun multitouchInvalidatesEvenDirectionalOwner() {
        val g = UI9DeckContactGate(); g.begin(false, 1); g.observe(false, 2, 20f, 8f); g.observe(false, 1, 20f, 8f)
        assertTrue(g.suppressRelease(true))
    }
    @Test fun missingPrimaryOrNonfiniteGeometryFailsClosed() {
        val g = UI9DeckContactGate(); g.begin(false, 1); g.observe(false, 1, Float.NaN, 8f)
        assertTrue(g.suppressRelease(false)); g.reset(); g.begin(false, 1); g.observe(false, 1, 0f, 0f)
        assertTrue(g.suppressRelease(false))
    }
    @Test fun newContactRecoversAfterCancellation() {
        val g = UI9DeckContactGate(); g.begin(true, 1); g.reset(); assertFalse(g.suppressRelease(false))
        g.begin(false, 1); g.observe(false, 1, 0f, 8f); assertFalse(g.suppressRelease(false))
    }
}
