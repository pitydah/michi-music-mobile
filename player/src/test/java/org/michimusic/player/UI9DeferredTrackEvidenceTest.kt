package org.michimusic.player

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track

class UI9DeferredTrackEvidenceTest {
    private val a = Track(id = "a", title = "A", sourceId = "root", filepath = "content://a", size = 10L,
        contentHash = "old", playbackCatalogRevision = 7L)
    @Test fun sameUriDifferentDigestRejects() = runBlocking {
        assertNull(ui9ResolveDeferredTrackSelection(a, { true }) { listOf(a.copy(contentHash = "new")) })
    }
    @Test fun sameUriDifferentSizeRejects() = runBlocking {
        assertNull(ui9ResolveDeferredTrackSelection(a, { true }) { listOf(a.copy(size = 11L)) })
    }
    @Test fun knownClockCannotChangeOrDisappear() = runBlocking {
        assertNull(ui9ResolveDeferredTrackSelection(a, { true }) { listOf(a.copy(playbackCatalogRevision = 8L)) })
        assertNull(ui9ResolveDeferredTrackSelection(a, { true }) { listOf(a.copy(playbackCatalogRevision = null)) })
    }
    @Test fun absentClockMayAcquireCurrentClockButNotChangeFacts() = runBlocking {
        assertEquals(0, ui9ResolveDeferredTrackSelection(a.copy(playbackCatalogRevision = null), { true }) { listOf(a) }?.index)
        assertNull(ui9ResolveDeferredTrackSelection(a.copy(playbackCatalogRevision = null), { true }) { listOf(a.copy(size = 9L)) })
    }
    @Test fun ambiguousSamePhysicalIdentityCannotBeFilteredByRevision() = runBlocking {
        assertNull(ui9ResolveDeferredTrackSelection(a, { true }) { listOf(a, a.copy(playbackCatalogRevision = 8L)) })
    }
    @Test fun distinctOwnerDoesNotStealExactSelection() = runBlocking {
        val other = a.copy(sourceId = "other", filepath = "content://other")
        assertEquals(1, ui9ResolveDeferredTrackSelection(a, { true }) { listOf(other, a.copy(title = "New title")) }?.index)
    }
    @Test fun barePublishedIdNeverRetargetsToAnotherOwner() {
        assertFalse(ui9LegacyPublishedTrackMatches(listOf(a), a.copy(sourceId = "other")))
        assertFalse(ui9LegacyPublishedTrackMatches(emptyList(), a))
    }
    @Test fun formerlyAmbiguousBareIdDoesNotBecomeAuthorizedByDisappearance() {
        assertFalse(ui9LegacyPublishedTrackMatches(listOf(a, a.copy(sourceId = "other")), a))
    }
    @Test fun bareIdAllowsConsistentPublishedRowsOnly() {
        assertTrue(ui9LegacyPublishedTrackMatches(listOf(a, a.copy(title = "Old title")), a))
        assertFalse(ui9LegacyPublishedTrackMatches(listOf(a, a.copy(playbackCatalogRevision = 8L)), a))
    }
}
