package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9QueueMutationTest {
    private val queue = listOf("A/1", "A/2", "B/1")
    @Test fun moveUsesOccurrenceNotTrack() {
        assertEquals(listOf("A/1", "B/1", "A/2"), ui9MutationResult(queue, UI9QueueMutation.Move(1, 2)))
        assertEquals(listOf("B/1", "A/1", "A/2"), ui9MutationResult(queue, UI9QueueMutation.Move(2, 0)))
    }
    @Test fun removeOnlySelectedOccurrence() {
        assertEquals(listOf("A/1", "B/1"), ui9MutationResult(queue, UI9QueueMutation.Remove(1)))
    }
    @Test fun invalidIndicesAndDuplicatesReject() {
        assertNull(ui9MutationResult(queue, UI9QueueMutation.Move(-1, 0)))
        assertNull(ui9MutationResult(queue, UI9QueueMutation.Remove(3)))
        assertNull(ui9MutationResult(queue, UI9QueueMutation.Jump(3)))
        assertNull(ui9MutationResult(listOf("a", "a"), UI9QueueMutation.Remove(1)))
    }
    @Test fun playNextRequiresObservedActiveIndex() {
        assertEquals(2, ui9InsertIndex(3, 1, true))
        assertEquals(3, ui9InsertIndex(3, 1, false))
        assertEquals(0, ui9InsertIndex(0, -1, true))
        assertNull(ui9InsertIndex(3, -1, true))
        assertNull(ui9InsertIndex(0, 0, true))
    }
    @Test fun cancellationDoesNotReopenPendingReplacement() {
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.beginReplacement()
        epoch.advance()
        assertFalse(epoch.completeReplacement(generation))
        assertFalse(epoch.canResume())
        val next = epoch.beginReplacement()
        assertTrue(epoch.completeReplacement(next))
        assertTrue(epoch.canResume())
    }
}
