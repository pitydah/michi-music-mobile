package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

class UI9PartialPublishedBindingTest {
    private val a = Track(id = "same", title = "A", sourceId = "root-a", filepath = "content://test/a", size = 10L)
    private val b = a.copy(sourceId = "root-b", filepath = "content://test/b")
    @Test fun ownerOnlyCannotRetargetRenamedFile() {
        assertFalse(ui9PartialPublishedBindingMatches(listOf(a), a.copy(filepath = "content://test/new"), a.sourceId, null, null))
    }
    @Test fun originOnlyCannotRetargetAnotherOwner() {
        assertFalse(ui9PartialPublishedBindingMatches(listOf(a), b, null, TrackSource.LOCAL.name, null))
    }
    @Test fun uriOnlyCannotRetargetAnotherOwnerAtSameUri() {
        assertFalse(ui9PartialPublishedBindingMatches(listOf(a), b.copy(filepath = a.filepath), null, null, a.filepath))
    }
    @Test fun genuinePartialOwnerDisambiguatesPublishedRows() {
        assertTrue(ui9PartialPublishedBindingMatches(listOf(a,b), a, a.sourceId, null, null))
    }
    @Test fun missingHintsNeverHideConflictingPublishedFiles() {
        assertFalse(ui9PartialPublishedBindingMatches(listOf(a,b), a, null, TrackSource.LOCAL.name, null))
    }
    @Test fun changedRevisionAtSameUriRejected() {
        assertFalse(ui9PartialPublishedBindingMatches(listOf(a.copy(playbackCatalogRevision = 1L)),
            a.copy(playbackCatalogRevision = 2L), a.sourceId, null, null))
    }
    @Test fun noPublishedBindingRejected() { assertFalse(ui9PartialPublishedBindingMatches(emptyList(), a, a.sourceId, null, null)) }
}
