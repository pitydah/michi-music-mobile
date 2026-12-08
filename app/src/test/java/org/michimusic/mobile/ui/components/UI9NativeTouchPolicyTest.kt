package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9NativeTouchPolicyTest {
    private val p = UI9NativeTouchPolicy()
    @Test fun singleFingerDownMoveUpPreservesNativeScroll() {
        assertEquals(UI9NativeContactDecision.FORWARD, p.decide(UI9NativeContactEvent.DOWN,1))
        assertEquals(UI9NativeContactDecision.FORWARD, p.decide(UI9NativeContactEvent.MOVE,1))
        assertEquals(UI9NativeContactDecision.FORWARD, p.decide(UI9NativeContactEvent.UP,1))
    }
    @Test fun secondFingerCancelsOnceAndSuppressesRemainingStream() {
        p.decide(UI9NativeContactEvent.DOWN,1)
        assertEquals(UI9NativeContactDecision.CANCEL_AND_SUPPRESS, p.decide(UI9NativeContactEvent.POINTER_DOWN,2))
        assertEquals(UI9NativeContactDecision.SUPPRESS, p.decide(UI9NativeContactEvent.MOVE,2))
        assertEquals(UI9NativeContactDecision.SUPPRESS, p.decide(UI9NativeContactEvent.POINTER_UP,2))
        assertEquals(UI9NativeContactDecision.SUPPRESS, p.decide(UI9NativeContactEvent.UP,1))
        assertEquals(UI9NativeContactDecision.FORWARD,p.decide(UI9NativeContactEvent.DOWN,1))
        assertEquals(UI9NativeContactDecision.FORWARD,p.decide(UI9NativeContactEvent.UP,1))
    }
    @Test fun systemCancelPassesOnceAndOrphanUpIsDenied() {
        p.decide(UI9NativeContactEvent.DOWN,1)
        assertEquals(UI9NativeContactDecision.FORWARD_CANCEL,p.decide(UI9NativeContactEvent.CANCEL,1))
        assertEquals(UI9NativeContactDecision.SUPPRESS,p.decide(UI9NativeContactEvent.UP,1))
        assertEquals(UI9NativeContactDecision.FORWARD,p.decide(UI9NativeContactEvent.DOWN,1))
    }
    @Test fun cancelAfterMultitouchDoesNotDeliverSecondCancel() {
        p.decide(UI9NativeContactEvent.DOWN,1);p.decide(UI9NativeContactEvent.POINTER_DOWN,2)
        assertEquals(UI9NativeContactDecision.SUPPRESS,p.decide(UI9NativeContactEvent.CANCEL,2))
    }
    @Test fun unexpectedMultiPointerMoveAlsoCancels() {
        p.decide(UI9NativeContactEvent.DOWN,1)
        assertEquals(UI9NativeContactDecision.CANCEL_AND_SUPPRESS,p.decide(UI9NativeContactEvent.MOVE,2))
    }
    @Test fun hoverAndOtherInputNotConsumed() {
        assertEquals(UI9NativeContactDecision.FORWARD,p.decide(UI9NativeContactEvent.OTHER,0))
        p.decide(UI9NativeContactEvent.DOWN,1);p.decide(UI9NativeContactEvent.POINTER_DOWN,2)
        assertEquals(UI9NativeContactDecision.FORWARD,p.decide(UI9NativeContactEvent.OTHER,0))
    }
    @Test fun focusOrRouteInvalidationSuppressesTerminalUpAndAllowsFreshDown() {
        p.decide(UI9NativeContactEvent.DOWN,1)
        assertTrue(p.invalidate()); assertFalse(p.invalidate())
        assertEquals(UI9NativeContactDecision.SUPPRESS,p.decide(UI9NativeContactEvent.UP,1))
        assertEquals(UI9NativeContactDecision.FORWARD,p.decide(UI9NativeContactEvent.DOWN,1))
        assertEquals(UI9NativeContactDecision.FORWARD,p.decide(UI9NativeContactEvent.UP,1))
    }
    @Test fun initialMalformedDownDoesNotDispatchUp() {
        assertEquals(UI9NativeContactDecision.SUPPRESS,p.decide(UI9NativeContactEvent.DOWN,2))
        assertEquals(UI9NativeContactDecision.SUPPRESS,p.decide(UI9NativeContactEvent.UP,1))
    }
}
