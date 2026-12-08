package org.michimusic.data.repository

import org.junit.Assert.*
import org.junit.Test

class UI9PlaylistEditTest {
    @Test fun orderedMembershipIsPartOfConfirmation() {
        val s = UI9PlaylistEditSnapshot("p", "mix", 2, listOf("a", "b"))
        assertTrue(s.matches("p", "mix", 2, listOf("a", "b")))
        assertFalse(s.matches("p", "mix", 2, listOf("b", "a")))
        assertFalse(s.matches("p", "mix", 2, listOf("a", "c")))
    }
    @Test fun changedNameCountOrOwnerIdRejects() {
        val s = UI9PlaylistEditSnapshot("p", "mix", 1, listOf("a"))
        assertFalse(s.matches("other", "mix", 1, listOf("a")))
        assertFalse(s.matches("p", "other", 1, listOf("a")))
        assertFalse(s.matches("p", "mix", 2, listOf("a")))
    }
    @Test fun inputListCannotMutateSnapshot() {
        val ids = mutableListOf("a", "b")
        val s = UI9PlaylistEditSnapshot("p", "mix", 2, ids)
        ids.reverse()
        assertTrue(s.matches("p", "mix", 2, listOf("a", "b")))
    }
    @Test fun removalPreservesUnresolvedSlotsAndOrder() {
        assertEquals(listOf("a", "missing", "c"), ui9RemovedPlaylistIds(listOf("a", "missing", "b", "c"), "b"))
    }
    @Test fun ambiguousOrMissingMembershipNeverMutates() {
        assertNull(ui9RemovedPlaylistIds(listOf("a", "a", "b"), "a"))
        assertNull(ui9RemovedPlaylistIds(listOf("a", "b"), "c"))
        assertNull(ui9RemovedPlaylistIds(listOf("", "b"), ""))
    }
    @Test fun removeCarriesImmutableFileEvidenceNotOnlyTrackId() {
        val track = org.michimusic.core.models.Track(id = "a", title = "A", filepath = "content://a", size = 10L)
        val edit = UI9PlaylistEdit.Remove(UI9PlaylistTrackEvidence.capture(track))
        assertTrue(ui9PlaylistAppendMatches(listOf(edit.track), listOf(track)))
        assertFalse(ui9PlaylistAppendMatches(listOf(edit.track), listOf(track.copy(filepath = "content://replacement"))))
        assertFalse(ui9PlaylistAppendMatches(listOf(edit.track), listOf(track, track)))
    }
}
