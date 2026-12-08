package org.michimusic.data.repository

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

class UI9VisibilitySelectionIdentityTest {
    private val a = Track(id = "a", title = "A", sourceId = "root", source = TrackSource.LOCAL,
        filepath = "content://music/a", size = 10L, duration = 100L)
    private val b = a.copy(id = "b", filepath = "content://music/b")
    private fun verify(vararg catalog: Track) = ui9VerifiedVisibilitySelection(listOf(LocalVisibilitySelection.capture(a)), catalog.toList())

    @Test fun reusedIdInAnotherSourceOrUriRejects() {
        assertNull(verify(a.copy(sourceId = "other")))
        assertNull(verify(a.copy(filepath = "content://music/new")))
        assertNull(verify(a.copy(source = TrackSource.SYNCED)))
    }
    @Test fun duplicateIdsNeverSelectLastRowOrIdenticalDuplicate() {
        assertNull(verify(a, a.copy(filepath = "content://music/new")))
        assertNull(verify(a.copy(filepath = "content://music/new"), a))
        assertNull(verify(a, a))
    }
    @Test fun changedFileFingerprintRejectsButRetagDoesNot() {
        assertNull(verify(a.copy(size = 11L)))
        assertNull(verify(a.copy(duration = 101L)))
        val retagged = a.copy(title = "New title")
        assertEquals(listOf(retagged), verify(retagged))
    }
    @Test fun batchIsOrderedAndAllOrNothing() {
        val selection = listOf(LocalVisibilitySelection.capture(b), LocalVisibilitySelection.capture(a))
        assertEquals(listOf(b, a), ui9VerifiedVisibilitySelection(selection, listOf(a, b)))
        assertNull(ui9VerifiedVisibilitySelection(selection, listOf(a)))
        assertNull(ui9VerifiedVisibilitySelection(selection, listOf(a, b, b)))
    }
    @Test fun invalidOrDuplicateSelectionCannotAuthorize() {
        val expected = LocalVisibilitySelection.capture(a)
        assertNull(ui9VerifiedVisibilitySelection(emptyList(), listOf(a)))
        assertNull(ui9VerifiedVisibilitySelection(listOf(expected, expected), listOf(a)))
        assertNull(ui9VerifiedVisibilitySelection(listOf(expected.copy(uri = "")), listOf(a)))
    }
    @Test fun selectionDoesNotExposePrivateUriInToString() {
        assertFalse(LocalVisibilitySelection.capture(a).toString().contains(a.filepath))
    }
}
