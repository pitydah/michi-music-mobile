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
        @Suppress("UNCHECKED_CAST")
        assertTrue(runCatching {
            (revision.itemIds as MutableList<String>).add("injected")
        }.isFailure)
    }

    @Test fun canonicalWireProjectsRepeatedTracksAndPreservesModernQueueFields() {
        val wire = UI9VersionedQueueWire("boot", "queue", 7, currentIndex = 1,
            currentItemId = "item2", items = listOf(UI9VersionedQueueItem("item1", "song", 0),
                UI9VersionedQueueItem("item2", "song", 1)))
        val projected = requireNotNull(wire.project())
        assertEquals(a, projected.ui9Revision)
        assertEquals("item2", projected.ui9CurrentItemId)
        assertEquals("item2", projected.currentItemId)
        assertEquals(7L, projected.queueVersion)
        assertEquals("boot", projected.serverBootId)
        assertEquals(listOf("item1", "item2"), projected.itemIds)
        assertEquals(listOf(0, 1), projected.itemPositions)
        assertEquals("song", projected.currentTrackId)
        assertNull(wire.copy(currentItemId = "item1").project())
        assertNull(wire.copy(items = wire.items?.reversed()).project())
        assertNull(wire.copy(degraded = true).project())
        assertNull(wire.copy(items = listOf(UI9VersionedQueueItem("item1", "", 0))).project())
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
