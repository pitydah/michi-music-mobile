package org.michimusic.data.repository

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

class UI9PlaylistAppendTest {
    private val a = Track(id = "a", title = "A", filepath = "content://media/a", sourceId = "root", size = 10L, contentHash = "one")
    private val b = a.copy(id = "b", filepath = "content://media/b", contentHash = "two")
    private fun e(t: Track) = UI9PlaylistTrackEvidence.capture(t)
    @Test fun orderedAppendRetainsMissingAndRepeatedExistingOccurrences() {
        assertEquals(listOf("old", "gone", "old", "b", "a"), ui9AppendedPlaylistIds(listOf("old", "gone", "old"), listOf(e(b), e(a))))
    }
    @Test fun currentMetadataOnlyEditDoesNotChangeFileEvidence() {
        assertTrue(ui9PlaylistAppendMatches(listOf(e(a)), listOf(a.copy(title = "New"))))
    }
    @Test fun refusesDifferentOwnerOriginUriSizeOrDigest() {
        for (replacement in listOf(a.copy(sourceId = "else"), a.copy(source = TrackSource.SYNCED), a.copy(filepath = "content://media/new"), a.copy(size = 11L), a.copy(contentHash = "new"))) {
            assertFalse(ui9PlaylistAppendMatches(listOf(e(a)), listOf(replacement)))
        }
    }
    @Test fun duplicateIdsNeverResolveEvenIfOneOrBothMatch() {
        assertFalse(ui9PlaylistAppendMatches(listOf(e(a)), listOf(a, a.copy(sourceId = "else"))))
        assertFalse(ui9PlaylistAppendMatches(listOf(e(a)), listOf(a, a)))
    }
    @Test fun missingMemberRejectsWholeBatch() {
        assertFalse(ui9PlaylistAppendMatches(listOf(e(b), e(a)), listOf(a)))
    }
    @Test fun cannotAppendAlreadyPresentId() {
        assertNull(ui9AppendedPlaylistIds(listOf("a"), listOf(e(a), e(b))))
    }
    @Test fun duplicateRequestedIdRejectsWholeBatch() {
        assertNull(ui9AppendedPlaylistIds(emptyList(), listOf(e(a), e(a))))
        assertFalse(ui9PlaylistAppendMatches(listOf(e(a), e(a)), listOf(a)))
    }
    @Test fun malformedIdentityIsNotSilentlyNormalized() {
        for (t in listOf(a.copy(id = " a"), a.copy(id = "a,b"), a.copy(id = ""), a.copy(filepath = ""), a.copy(size = -1L), a.copy(source = TrackSource.STREAMING))) {
            assertFalse(e(t).valid())
            assertNull(ui9AppendedPlaylistIds(emptyList(), listOf(e(t))))
        }
    }
    @Test fun appendDefensivelyCopiesSelection() {
        val list = mutableListOf(e(b), e(a)); val edit = UI9PlaylistEdit.Append(list); list.reverse(); list.clear()
        assertEquals(listOf(e(b), e(a)), edit.selection)
    }
    @Test fun emptySelectionNeverWrites() {
        assertFalse(ui9PlaylistAppendMatches(emptyList(), listOf(a)))
        assertNull(ui9AppendedPlaylistIds(listOf("old"), emptyList()))
    }
}
