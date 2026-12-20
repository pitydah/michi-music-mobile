package org.michimusic.mobile.ui.screens

import org.junit.Assert.assertEquals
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
    fun fallsBackToUniqueOwnerAndIdWhenFilepathDiffers() {
        val original = track("1", "Song", filepath = "content://media/1")
        val updatedPath = original.copy(filepath = "content://media/1-relocated")
        val snapshot = listOf(track("0", "Other"), original)

        assertEquals(1, resolveHomeTrackQueueIndex(snapshot, updatedPath))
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
}
