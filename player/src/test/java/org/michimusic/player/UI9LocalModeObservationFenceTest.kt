package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9LocalModeObservationFenceTest {
    @Test fun shuffleCannotInvertUnobservedPriorTarget() {
        val f = UI9LocalModeObservationFence()
        assertEquals(1,f.target(UI9LocalMode.SHUFFLE,0,null))
        f.dispatched(UI9LocalMode.SHUFFLE,1)
        assertNull(f.target(UI9LocalMode.SHUFFLE,0,null))
        assertEquals(0,f.target(UI9LocalMode.SHUFFLE,1,null))
    }
    @Test fun repeatPreservesFullCycle() {
        val f = UI9LocalModeObservationFence()
        for (i in 0..2) {
            val target = (i+1)%3
            assertEquals(target,f.target(UI9LocalMode.REPEAT_ONE_FIRST,i,null))
            f.dispatched(UI9LocalMode.REPEAT_ONE_FIRST,target)
            f.observed(UI9LocalMode.REPEAT_ONE_FIRST,target,target)
        }
    }
    @Test fun explicitValueCanSupersedeUncertainField() {
        val f = UI9LocalModeObservationFence()
        f.dispatched(UI9LocalMode.REPEAT_ONE_FIRST,1)
        assertEquals(2,f.target(UI9LocalMode.REPEAT_ALL_FIRST,0,2))
        f.dispatched(UI9LocalMode.REPEAT_ALL_FIRST,2)
        f.observed(UI9LocalMode.REPEAT_ONE_FIRST,1,1)
        assertNull(f.target(UI9LocalMode.REPEAT_ONE_FIRST,1,null))
    }
    @Test fun uncertaintyIsIndependentPerField() {
        val f = UI9LocalModeObservationFence()
        f.dispatched(UI9LocalMode.REPEAT_ONE_FIRST,1)
        assertEquals(1,f.target(UI9LocalMode.SHUFFLE,0,null))
        assertNull(f.target(UI9LocalMode.REPEAT_ONE_FIRST,0,null))
    }
    @Test fun missingReadbackDoesNotClearFence() {
        val f = UI9LocalModeObservationFence()
        f.dispatched(UI9LocalMode.SHUFFLE,1)
        f.observed(UI9LocalMode.SHUFFLE,1,null)
        assertNull(f.target(UI9LocalMode.SHUFFLE,0,null))
    }
    @Test fun invalidValuesDoNotDispatch() {
        val f = UI9LocalModeObservationFence()
        assertNull(f.target(UI9LocalMode.SHUFFLE,0,2))
        assertNull(f.target(UI9LocalMode.REPEAT_ONE_FIRST,-1,null))
    }

    @Test fun rapidPlayPauseUsesActualObservedIntent() {
        val f = UI9PlayIntentFence(); val service = Any()
        assertEquals(true, f.next(service,"a",false)); f.dispatched(true)
        assertNull(f.next(service,"a",false))
        assertEquals(false, f.next(service,"a",true)); f.dispatched(false)
        f.observed(false,false)
        assertEquals(true, f.next(service,"a",false))
    }
    @Test fun obsoleteOccurrenceDoesNotPoisonNewSelection() {
        val f = UI9PlayIntentFence(); val service = Any()
        assertEquals(true,f.next(service,"a",false)); f.dispatched(true)
        assertEquals(true,f.next(service,"b",false))
    }
    @Test fun explicitPauseCanSupersedeUncertainPlay() {
        val f = UI9PlayIntentFence(); val service = Any()
        assertEquals(true,f.next(service,"a",false)); f.dispatched(true)
        f.explicit()
        assertEquals(true,f.next(service,"a",false))
    }
}
