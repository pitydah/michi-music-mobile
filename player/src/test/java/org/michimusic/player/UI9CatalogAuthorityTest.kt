package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

class UI9CatalogAuthorityTest {
    private val local = Track(id = "a", title = "A", filepath = "content://media/a")
    private val saf = local.copy(id = "b", sourceId = "safroot_a", filepath = "content://tree/b")
    private val remote = local.copy(source = TrackSource.STREAMING, sourceId = "host", filepath = "https://host/a")
    private fun candidates(local: List<Track>, indexed: List<Track>?) =
        ui9CurrentCatalogCandidates(local, indexed, "lib_device_local")

    @Test fun removedIndexedRowCannotBeResurrected() {
        assertEquals(emptyList<Track>(), candidates(listOf(saf), emptyList()))
    }
    @Test fun changedUriDoesNotAuthorizeOldSafOrNewUnseenUri() {
        assertEquals(emptyList<Track>(), candidates(listOf(saf), listOf(saf.copy(filepath = "content://tree/new"))))
    }
    @Test fun changedLegacyOwnerUriCannotBypassDurableIndex() {
        val changed = local.copy(filepath = "content://media/replaced")
        assertEquals(emptyList<Track>(), candidates(listOf(local), listOf(changed)))
    }
    @Test fun conflictingOwnerRowCannotBeHiddenByExactMatch() {
        assertEquals(emptyList<Track>(), candidates(listOf(local), listOf(local, local.copy(filepath = "content://media/other"))))
    }
    @Test fun separateOwnerDoesNotInvalidateLocalRow() {
        assertEquals(listOf(local, remote), candidates(listOf(local), listOf(remote)))
    }
    @Test fun exactSafRetainsRichVisibleTrack() {
        assertEquals(listOf(saf), candidates(listOf(saf), listOf(saf.copy(title = "indexed"))))
    }
    @Test fun deviceMirrorDoesNotCreateAnotherSource() {
        assertEquals(listOf(local), candidates(listOf(local), listOf(remote.copy(sourceId = "lib_device_local"))))
    }
    @Test fun remoteUsesDurableRowNotOldSnapshot() {
        val updated = remote.copy(filepath = "https://host/new")
        assertEquals(listOf(updated), candidates(listOf(remote), listOf(updated)))
    }
    @Test fun hiddenOrDifferentRootSafCannotBeRestoredFromIndex() {
        assertEquals(emptyList<Track>(), candidates(emptyList(), listOf(saf)))
    }
    @Test fun mediaStoreAndRemoteSameIdRemainDistinct() {
        assertEquals(listOf(local, remote), candidates(listOf(local), listOf(remote)))
    }
    @Test fun emptyIndexIsDifferentFromStandaloneWithoutIndex() {
        assertEquals(listOf(saf), candidates(listOf(saf), null))
        assertEquals(emptyList<Track>(), candidates(listOf(saf), emptyList()))
    }
    @Test fun indexDigestOrSizeChangeUnderSameIdentityRejectsVisibleFile() {
        val known = saf.copy(size = 100L, contentHash = "old")
        assertEquals(emptyList<Track>(), candidates(listOf(known), listOf(known.copy(contentHash = "new"))))
        assertEquals(emptyList<Track>(), candidates(listOf(known), listOf(known.copy(size = 101L))))
    }
    @Test fun conflictingDurableDuplicateCannotBeHiddenByMatchingRow() {
        val known = saf.copy(size = 100L, contentHash = "old")
        assertEquals(emptyList<Track>(), candidates(listOf(known), listOf(known, known.copy(contentHash = "new"))))
    }
    @Test fun conflictingVisibleDuplicateCannotBeHiddenByMatchingIndexedRow() {
        val known = saf.copy(size = 100L, contentHash = "old")
        assertEquals(emptyList<Track>(), candidates(listOf(known, known.copy(contentHash = "new")), listOf(known)))
    }
    @Test fun sameOwnerDifferentVisibleUrisRejectBothEvenWithoutIndex() {
        val conflicting = local.copy(filepath = "content://media/other")
        assertEquals(emptyList<Track>(), candidates(listOf(local, conflicting), null))
        assertEquals(emptyList<Track>(), candidates(listOf(local, conflicting), emptyList()))
    }
    @Test fun sameOwnerDifferentIndexedUrisRejectBoth() {
        assertEquals(emptyList<Track>(), candidates(emptyList(), listOf(remote, remote.copy(filepath = "https://host/other"))))
    }
    @Test fun visibleLocalAndRemoteCannotClaimSameOwnerKey() {
        val other = remote.copy(sourceId = saf.sourceId, id = saf.id)
        assertEquals(emptyList<Track>(), candidates(listOf(saf), listOf(other)))
    }
    @Test fun durableClockIsMergedIntoVisibleTrackWithoutChangingTitle() {
        val indexed = saf.copy(title = "index", playbackCatalogRevision = 7L)
        assertEquals(listOf(saf.copy(playbackCatalogRevision = 7L)), candidates(listOf(saf), listOf(indexed)))
    }
    @Test fun differentDurableClockCannotAuthorizeAStaleObservedRow() {
        val old = saf.copy(playbackCatalogRevision = 7L)
        assertEquals(emptyList<Track>(), candidates(listOf(old), listOf(old.copy(playbackCatalogRevision = 8L))))
    }
    @Test fun conflictingDurableClocksRejectBothRows() {
        val one = remote.copy(playbackCatalogRevision = 7L)
        assertEquals(emptyList<Track>(), candidates(emptyList(), listOf(one, one.copy(playbackCatalogRevision = 8L))))
    }
    @Test fun matchingRevisionAllowsMetadataRefresh() {
        val known = saf.copy(size = 100L, contentHash = "old")
        assertEquals(listOf(known), candidates(listOf(known), listOf(known.copy(title = "Updated"))))
    }
    @Test fun missingIndexedDigestIsNotAContradictionButKnownDigestMustAgree() {
        val known = saf.copy(size = 100L, contentHash = "known")
        assertEquals(listOf(known), candidates(listOf(known), listOf(known.copy(contentHash = ""))))
        assertEquals(emptyList<Track>(), candidates(listOf(known.copy(contentHash = "")), listOf(known)))
    }
}
