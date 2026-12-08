package org.michimusic.link.dto

import org.junit.Assert.*
import org.junit.Test

class UI9QueueRevisionTest {
    private val a = UI9QueueRevision("boot", "queue", 7, listOf("item1", "item2"), listOf("song", "song"))

    @Test fun repeatedTrackIdsAreDistinctOccurrences() {
        assertTrue(a.valid())
        assertTrue(a.jumpObserved(a.copy(version = 8), 1, 1, "item2"))
        assertFalse(a.jumpObserved(a, 1, 1, "item2"))
        assertFalse(a.jumpObserved(a.copy(version = 8), 1, 1, "item1"))
        assertFalse(a.jumpObserved(a.copy(version = 8), 1, 0, "item2"))
    }
    @Test fun revisionPreflightRejectsReorderRestartAndAba() {
        assertTrue(a.exact(a.copy()))
        assertFalse(a.exact(a.copy(version = 8)))
        assertFalse(a.exact(a.copy(bootId = "other")))
        assertFalse(a.exact(a.copy(itemIds = a.itemIds.reversed())))
        assertFalse(a.exact(null))
    }
    @Test fun readbackRejectsOlderVersionOrDifferentQueue() {
        assertFalse(a.jumpObserved(a.copy(version = 6), 1, 1, "item2"))
        assertFalse(a.jumpObserved(a.copy(queueId = "other"), 1, 1, "item2"))
        assertFalse(a.jumpObserved(a.copy(bootId = "other"), 1, 1, "item2"))
        assertTrue(a.jumpObserved(a.copy(version = 8), 1, 1, "item2"))
        assertFalse(a.jumpObserved(a.copy(version = 9), 1, 1, "item2"))
    }
    @Test fun missingOrAmbiguousOccurrenceEvidenceRejected() {
        assertFalse(a.copy(itemIds = listOf("item1", "item1")).valid())
        assertFalse(a.copy(itemIds = listOf("item1")).valid())
        assertFalse(a.copy(bootId = "").valid())
        assertFalse(a.copy(version = -1).valid())
        assertFalse(a.copy(trackIds = listOf("song", "")).valid())
    }
    @Test fun mutableCallerListsCannotChangeTheCapturedRevision() {
        val items = mutableListOf("item1", "item2")
        val tracks = mutableListOf("song", "song")
        val revision = UI9QueueRevision("boot", "queue", 7, items, tracks)
        items[1] = "other"
        tracks.clear()
        assertEquals(listOf("item1", "item2"), revision.itemIds)
        assertEquals(listOf("song", "song"), revision.trackIds)
        assertTrue(revision.valid())
    }

    @Test fun versionedObservationCannotDowngradeToLegacyOrContradictSameVersion() {
        assertFalse(a.acceptsObservation(null))
        assertFalse(a.acceptsObservation(a.copy(version = 6)))
        assertFalse(a.acceptsObservation(a.copy(itemIds = a.itemIds.reversed())))
        assertTrue(a.acceptsObservation(a.copy(version = 8)))
        assertTrue(a.acceptsObservation(a.copy(bootId = "new", version = 0)))
        assertFalse(a.acceptsObservation(a.copy(queueId = "old", version = 6)))
        assertFalse(a.acceptsObservation(a.copy(queueId = "other", version = 7)))
        assertTrue(a.acceptsObservation(a.copy(queueId = "new", version = 8)))
    }
}
