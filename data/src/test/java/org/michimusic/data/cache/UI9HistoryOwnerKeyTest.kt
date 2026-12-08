package org.michimusic.data.cache

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

class UI9HistoryOwnerKeyTest {
    private val a = Track(id = "same", title = "A", sourceId = "safroot_a", filepath = "content://ui9/a")
    private val b = a.copy(sourceId = "safroot_b", title = "B")
    @Test fun sameIdInTwoLibrariesDoesNotInheritHistory() {
        val key = requireNotNull(ui9HistoryOwnerKey(a))
        assertEquals(a, ui9ResolveHistoryTrack(listOf(b, a), a.id, key))
        assertNull(ui9ResolveHistoryTrack(listOf(b), a.id, key))
        assertFalse(key == ui9HistoryOwnerKey(b))
    }
    @Test fun sameOwnerWithDifferentUriDoesNotInheritHistory() {
        val key = requireNotNull(ui9HistoryOwnerKey(a))
        assertNull(ui9ResolveHistoryTrack(listOf(a.copy(filepath = "content://ui9/new")), a.id, key))
    }
    @Test fun metadataEditOfSameIndexedIdentityKeepsHistory() {
        val changed = a.copy(title = "New title", size = 123, contentHash = "a".repeat(64))
        val key = requireNotNull(ui9HistoryOwnerKey(a))
        assertEquals(changed, ui9ResolveHistoryTrack(listOf(changed), a.id, key))
    }
    @Test fun unownedLegacyAndAmbiguousRowsNeverGuess() {
        val key = requireNotNull(ui9HistoryOwnerKey(a))
        assertNull(ui9ResolveHistoryTrack(listOf(a), a.id, ""))
        assertNull(ui9ResolveHistoryTrack(listOf(a, a.copy(title = "Other")), a.id, key))
        assertNull(ui9ResolveHistoryTrack(listOf(a), a.id, "not-a-key"))
    }
    @Test fun originAndFramingArePartOfIdentity() {
        assertFalse(ui9HistoryOwnerKey(a) == ui9HistoryOwnerKey(a.copy(source = TrackSource.SYNCED)))
        assertFalse(ui9HistoryOwnerKey(a.copy(id = "ab", sourceId = "c")) ==
            ui9HistoryOwnerKey(a.copy(id = "a", sourceId = "bc")))
        assertNull(ui9HistoryOwnerKey(a.copy(filepath = "")))
    }
}
