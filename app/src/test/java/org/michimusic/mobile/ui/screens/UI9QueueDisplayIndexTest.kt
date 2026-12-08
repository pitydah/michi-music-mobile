package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test

class UI9QueueDisplayIndexTest {
    @Test fun duplicateIdsAreRejectedAtBothOccurrences() {
        val index = UI9QueueDisplayIndex(listOf("a", "b", "a"))
        assertTrue(index.hasDuplicates); assertFalse(index.removalUnambiguous(0))
        assertTrue(index.removalUnambiguous(1)); assertFalse(index.removalUnambiguous(2))
    }
    @Test fun outOfRangeAndEmptyAreRejected() {
        val index = UI9QueueDisplayIndex(emptyList())
        assertFalse(index.hasDuplicates); assertFalse(index.removalUnambiguous(0)); assertFalse(index.removalUnambiguous(-1))
    }
    @Test fun largeQueueBuildsOnceAndLooksUpAllRows() {
        val ids = List(50_000) { "track-$it" } + "track-100"
        val index = UI9QueueDisplayIndex(ids)
        assertTrue(index.hasDuplicates)
        assertEquals(49_999, ids.indices.count(index::removalUnambiguous))
    }
    @Test fun sameSizeReplacementRequiresFreshProjection() {
        val before = UI9QueueDisplayIndex(listOf("a", "a"))
        val after = UI9QueueDisplayIndex(listOf("a", "b"))
        assertFalse(before.removalUnambiguous(0)); assertTrue(after.removalUnambiguous(0))
        assertFalse(after.hasDuplicates)
    }
    @Test fun versionedDuplicateRowsHaveIndependentRemovalTargets() {
        val revision = org.michimusic.link.dto.UI9QueueRevision("boot", "queue", 7,
            listOf("item1", "item2"), listOf("song", "song"))
        val index = UI9QueueDisplayIndex(revision.trackIds, revision)
        assertFalse(index.hasDuplicates)
        assertTrue(index.removalUnambiguous(0))
        assertTrue(index.removalUnambiguous(1))
        assertEquals(revision.itemIds, index.versionedItemIds)
        val invalid = UI9QueueDisplayIndex(revision.trackIds, revision.copy(itemIds = listOf("item1", "item1")))
        assertTrue(invalid.hasDuplicates)
        assertFalse(invalid.removalUnambiguous(1))
    }
}
