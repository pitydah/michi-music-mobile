package org.michimusic.mobile.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

class HomeLibraryGhostTrackIsolationTest {

    private fun track(
        id: String,
        title: String,
        source: TrackSource = TrackSource.LOCAL,
        sourceId: String = "local",
        filepath: String = "content://media/external/audio/media/$id",
    ) = Track(
        id = id,
        title = title,
        artist = "Artist",
        source = source,
        sourceId = sourceId,
        filepath = filepath,
    )

    @Test
    fun resolvesExactIdentityMatchFirst() {
        val t1 = track("1", "A", filepath = "content://media/1")
        val t1Alias = track("1", "A alt", filepath = "content://media/1-alt")
        val t2 = track("2", "B", filepath = "content://media/2")
        val snapshot = listOf(t1, t1Alias, t2)

        assertEquals(1, resolveHomeTrackQueueIndex(snapshot, t1Alias))
        assertEquals(0, resolveHomeTrackQueueIndex(snapshot, t1))
        assertEquals(2, resolveHomeTrackQueueIndex(snapshot, t2))
    }

    @Test
    fun rejectsSubstitutedUriEvenWhenOwnerAndIdMatchUniquely() {
        // AUD02: a changed URI does not prove file equivalence; fail closed.
        val original = track("1", "Song", filepath = "content://media/1")
        val substituted = original.copy(filepath = "content://media/1-relocated")
        val snapshot = listOf(track("0", "Other"), original)

        assertEquals(-1, resolveHomeTrackQueueIndex(snapshot, substituted))
    }

    @Test
    fun returnsMinusOneOnAmbiguousCollisionMissingOrBlankId() {
        val a = track("1", "Song", filepath = "content://media/a")
        val b = track("1", "Song", filepath = "content://media/b")
        val stale = track("1", "Song", filepath = "content://media/stale")
        val missing = track("999", "Missing")
        val blank = track("", "Blank")

        assertEquals(-1, resolveHomeTrackQueueIndex(listOf(a, b), stale))
        assertEquals(-1, resolveHomeTrackQueueIndex(listOf(a, b), missing))
        assertEquals(-1, resolveHomeTrackQueueIndex(listOf(a, b), blank))
        assertEquals(-1, resolveHomeTrackQueueIndex(emptyList(), a))
    }

    @Test
    fun distinguishesSameIdAcrossDifferentSourcesOrOwners() {
        val local = track("42", "Track", source = TrackSource.LOCAL, sourceId = "dev-a", filepath = "content://42")
        val otherOwner = track("42", "Track", source = TrackSource.LOCAL, sourceId = "dev-b", filepath = "content://42")
        val snapshot = listOf(local, otherOwner)

        assertEquals(0, resolveHomeTrackQueueIndex(snapshot, local))
        assertEquals(1, resolveHomeTrackQueueIndex(snapshot, otherOwner))
        assertEquals(-1, resolveHomeTrackQueueIndex(snapshot, local.copy(sourceId = "dev-c")))
    }

    @Test
    fun eligibleHomePlaybackSnapshotFiltersInvalidAndExactDuplicatesButKeepsRemoteAndCue() {
        // AUD01 / AUD04: shared eligible queue excludes invalid local rows and exact aliases,
        // keeps remote tracks with empty filepath and distinct virtual CUE segments.
        val validLocal = track("1", "Valid", filepath = "content://media/1")
        val exactDuplicate = validLocal.copy()
        val blankId = track("", "No ID", filepath = "content://media/x")
        val localBlankPath = track("2", "Orphan", source = TrackSource.LOCAL, filepath = "")
        val remoteEmptyPath = track("srv-1", "Remote", source = TrackSource.STREAMING, sourceId = "host-1", filepath = "")
        val cue1 = track("cue-v1-0123456789abcdef0123456789abcdef-1", "Track 1", filepath = "content://media/album.flac")
        val cue2 = track("cue-v1-fedcba9876543210fedcba9876543210-2", "Track 2", filepath = "content://media/album.flac")

        val eligible = eligibleHomePlaybackSnapshot(
            listOf(validLocal, exactDuplicate, blankId, localBlankPath, remoteEmptyPath, cue1, cue2),
        )
        assertEquals(listOf(validLocal, remoteEmptyPath, cue1, cue2), eligible)
        assertEquals(1, resolveHomeTrackQueueIndex(eligible, remoteEmptyPath))
        assertEquals(2, resolveHomeTrackQueueIndex(eligible, cue1))
        assertEquals(3, resolveHomeTrackQueueIndex(eligible, cue2))
        assertTrue(homeTrackIdentityKey(cue1) != homeTrackIdentityKey(cue2))
    }

    @Test
    fun eligibleHomeCollectionAgainstCatalogBlocksStaleAndCrossSourceRowsButKeepsRepeatsAndCue() {
        val liveA = track("1", "Live A", source = TrackSource.LOCAL, sourceId = "dev-a", filepath = "content://media/1")
        val liveCue = track("cue-v1-aaaa-1", "Cue 1", source = TrackSource.LOCAL, sourceId = "dev-a", filepath = "content://media/album.flac")
        val deletedFav = track("2", "Deleted", source = TrackSource.LOCAL, sourceId = "dev-a", filepath = "content://media/2")
        val crossSource = liveA.copy(sourceId = "dev-b")
        val relocatedUri = liveA.copy(filepath = "content://media/1-relocated")

        val catalog = eligibleHomePlaybackSnapshot(listOf(liveA, liveCue))
        val collection = listOf(liveA, deletedFav, crossSource, relocatedUri, liveCue, liveA)

        assertEquals(listOf(liveA, liveCue, liveA), eligibleHomeCollectionAgainstCatalog(collection, catalog))
        assertTrue(eligibleHomeCollectionAgainstCatalog(collection, emptyList()).isEmpty())

        // R13-02: stale secondary metadata MUST be replaced by the canonical live Track snapshot.
        val staleCopy = liveA.copy(title = "Stale Title", artist = "Stale Artist")
        val projected = eligibleHomeCollectionAgainstCatalog(listOf(staleCopy), catalog)
        assertEquals(1, projected.size)
        assertEquals("Live A", projected.single().title)
        assertEquals("Artist", projected.single().artist)
    }
}
