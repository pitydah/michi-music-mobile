package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9PlaybackObservationFenceTest {
    @Test fun sameObservationDoesNotRevokeReceipt() {
        val fence = UI9PlaybackObservationFence<String>()
        val a = fence.observe("a")
        assertEquals(a, fence.observe("a"))
        assertTrue(fence.current(a, "a"))
    }
    @Test fun naturalABARevokesReceiptEvenWhenNeverPolled() {
        val fence = UI9PlaybackObservationFence<String>()
        val old = fence.observe("a")
        fence.observe("b")
        val fresh = fence.observe("a")
        assertFalse(fence.current(old, "a"))
        assertTrue(fence.current(fresh, "a"))
    }
    @Test fun disappearanceAndReturnCannotReviveReceipt() {
        val fence = UI9PlaybackObservationFence<String>()
        val old = fence.observe("a")
        fence.observe(null)
        fence.observe("a")
        assertFalse(fence.current(old, "a"))
    }
    @Test fun repeatOfSameOccurrenceIsNewObservation() {
        val fence = UI9PlaybackObservationFence<String>()
        val old = fence.observe("a")
        val fresh = fence.observe("a", restart = true)
        assertFalse(fence.current(old, "a"))
        assertTrue(fence.current(fresh, "a"))
    }
    @Test fun identicalIdsWithDifferentOccurrenceDoNotMatch() {
        val fence = UI9PlaybackObservationFence<Pair<String, Int>>()
        val old = fence.observe("same" to 1)
        fence.observe("same" to 2)
        assertFalse(fence.current(old, "same" to 1))
    }
    @Test fun playbackFlagRequiresReadyAndNoError() {
        for (playing in listOf(false, true)) for (ready in listOf(false, true)) for (error in listOf(false, true))
            assertEquals(playing && ready && !error, ui9PlaybackObserved(playing, ready, error))
    }
}
