package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track

class UI9ActionIdentityTest {
    private val a = Track(id = "a", title = "A", sourceId = "root-a", filepath = "content://a")
    private val b = Track(id = "b", title = "B", sourceId = "root-b", filepath = "content://b")
    private fun stamp(tracks: List<Track> = listOf(a, b), entries: List<String> = listOf("e1", "e2"),
        epoch: Long = 1, remote: Boolean = false, endpoint: String = "phone") =
        ui9QueueActionStamp(epoch, endpoint, remote, tracks, entries)

    @Test fun durableRevisionChangeInvalidatesQueueAndRowEvidence() {
        val selected = a.copy(playbackCatalogRevision = 7L)
        val changed = selected.copy(playbackCatalogRevision = 8L)
        assertFalse(stamp(listOf(selected, b)).matches(stamp(listOf(changed, b))))
        assertNull(ui9ExactActionTrack(listOf(changed), listOf(changed), selected))
        assertNull(ui9ExactActionTrack(listOf(selected.copy(playbackCatalogRevision = null)),
            listOf(selected.copy(playbackCatalogRevision = null)), selected))
    }
    @Test fun rowSelectionRejectsReplacedFileAndHiddenIdCollision() {
        val other = a.copy(sourceId = "other", filepath = "content://other")
        assertNull(ui9ExactActionTrack(listOf(other), listOf(other), a))
        assertNull(ui9ExactActionTrack(listOf(a, other), listOf(a), a))
        assertNull(ui9ExactActionTrack(listOf(a), emptyList(), a))
        assertEquals(a, ui9ExactActionTrack(listOf(a, a), listOf(a), a))
    }

    @Test fun metadataRefreshDoesNotChangeFileIdentity() {
        val updated = a.copy(title = "Renamed")
        assertEquals(updated, ui9ExactActionTrack(listOf(updated), listOf(updated), a))
        assertEquals(ui9ActionIdentity(a).stableKey(), ui9ActionIdentity(updated).stableKey())
    }

    @Test fun queueRejectsChangedOccurrenceFileOrderAndEndpointEpoch() {
        val expected = stamp()
        assertTrue(expected.matches(stamp()))
        assertFalse(expected.matches(stamp(entries = listOf("e1", "new"))))
        assertFalse(expected.matches(stamp(tracks = listOf(a.copy(filepath = "content://new"), b))))
        assertFalse(expected.matches(stamp(tracks = listOf(b, a))))
        assertFalse(expected.matches(stamp(epoch = 3)))
        assertFalse(expected.matches(stamp(endpoint = "other")))
        assertFalse(expected.matches(stamp(remote = true)))
    }

    @Test fun missingOrDuplicateLocalOccurrencesCannotAuthorizeActions() {
        assertFalse(stamp(entries = emptyList()).valid())
        assertFalse(stamp(entries = listOf("e1", "e1")).valid())
        assertFalse(stamp(entries = listOf("e1", "")).valid())
        assertTrue(stamp(tracks = listOf(a, a)).valid())
    }

    @Test fun localEntryIdentityMustMatchDisplayedTrack() {
        val entries = listOf(a, b).mapIndexed { index, track -> org.michimusic.core.models.QueueEntry(
            entryId = "e$index", canonicalTrackId = track.id, track = track, position = index) }
        assertEquals(listOf("e0", "e1"), ui9LocalEntryIds(listOf(a, b), entries))
        assertTrue(ui9LocalEntryIds(listOf(b, a), entries).isEmpty())
        assertTrue(ui9LocalEntryIds(listOf(a.copy(filepath = "content://other"), b), entries).isEmpty())
    }

    @Test fun remoteJumpRequiresWholeOrderAndUnambiguousOccurrence() {
        val expected = listOf(a, b).map(::ui9ActionIdentity)
        assertTrue(ui9RemoteJumpMatches(expected, expected, 1))
        assertFalse(ui9RemoteJumpMatches(expected, expected.reversed(), 1))
        assertFalse(ui9RemoteJumpMatches(expected, expected, 2))
        val duplicate = listOf(a, a).map(::ui9ActionIdentity)
        assertFalse(ui9RemoteJumpMatches(duplicate, duplicate, 1))
    }
    @Test fun sameUriDifferentSizeRejectsStaleSelection() {
        val old = a.copy(size = 100L); val replacement = old.copy(size = 101L)
        assertNull(ui9ExactActionTrack(listOf(replacement), listOf(replacement), old))
    }
    @Test fun sameUriDifferentDigestRejectsHiddenCollision() {
        val old = a.copy(contentHash = "digest-a"); val replacement = old.copy(contentHash = "digest-b")
        assertNull(ui9ExactActionTrack(listOf(old,replacement), listOf(old), old))
        assertNull(ui9ExactActionTrack(listOf(replacement), listOf(replacement), old))
    }
    @Test fun queueRevisionRejectsChangedSizeAndDigestUnderSameUri() {
        val old = a.copy(size = 100L, contentHash = "hash-a")
        val expected = stamp(tracks = listOf(old, b))
        assertFalse(expected.matches(stamp(tracks = listOf(old.copy(size = 101L), b))))
        assertFalse(expected.matches(stamp(tracks = listOf(old.copy(contentHash = "hash-b"), b))))
        assertTrue(expected.matches(stamp(tracks = listOf(old.copy(title = "Edited"), b))))
    }
    @Test fun displayedQueueRejectsStaleCatalogEvidenceAndCanonicalId() {
        val old = a.copy(size = 100L, contentHash = "hash-a")
        val entry = org.michimusic.core.models.QueueEntry(entryId = "e", canonicalTrackId = old.id, track = old, position = 0)
        assertEquals(listOf("e"), ui9LocalEntryIds(listOf(old), listOf(entry)))
        assertTrue(ui9LocalEntryIds(listOf(old.copy(size = 101L)), listOf(entry)).isEmpty())
        assertTrue(ui9LocalEntryIds(listOf(old.copy(contentHash = "hash-b")), listOf(entry)).isEmpty())
        assertTrue(ui9LocalEntryIds(listOf(old), listOf(entry.copy(canonicalTrackId = "different"))).isEmpty())
    }
    @Test fun inconsistentOrIncompleteEvidenceCannotAuthorizeQueueAction() {
        val expected = stamp()
        assertFalse(expected.copy(fileEvidence = emptyList()).valid())
        assertFalse(expected.copy(fileEvidence = expected.fileEvidence.reversed()).valid())
        assertFalse(expected.matches(expected.copy(fileEvidence = emptyList())))
    }
    @Test fun remoteRenderedRevisionAlsoRejectsChangedEvidenceWithoutChangingWireIdentity() {
        val expected = stamp(remote = true)
        val changed = stamp(tracks = listOf(a.copy(contentHash = "new"), b), remote = true)
        assertEquals(expected.identities, changed.identities)
        assertFalse(expected.matches(changed))
    }
}
