package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.link.dto.CurrentTrackDto
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.dto.QueueDto
import org.michimusic.link.dto.QueueTrackDto

class UI9RemoteObservationTest {
    private val a = QueueTrackDto("a", "A", "Artist A", "Album A", 1000L, "cover-a")
    private val b = QueueTrackDto("b", "B", "Artist B", "Album B", 2000L, "cover-b")
    private val queue = QueueDto(listOf(a, b), currentIndex = 0, queueId = "q1")
    private val state = PlaybackStateDto(state = "playing", trackId = "a", queueIndex = 0,
        queueSize = 2, queueId = "q1", positionMs = 300L)

    @Test fun exactAgreementEnrichesOnlyTheActiveTrack() {
        val observed = ui9RemoteObservation(state, queue)
        assertEquals("a", observed.active?.id)
        assertEquals("cover-a", observed.active?.coverId)
        assertEquals("Album A", observed.active?.album)
        assertEquals(0, observed.index)
        assertEquals(300L, observed.position)
        assertEquals(1000L, observed.duration)
        assertTrue(observed.playing)
    }
    @Test fun titleWithoutIdDoesNotInventIdentity() {
        val observed = ui9RemoteObservation(state.copy(trackId = "", title = "A"), queue)
        assertNull(observed.active); assertEquals(-1, observed.index)
        assertEquals(0L, observed.position); assertFalse(observed.playing)
    }
    @Test fun flatAndNestedIdConflictRejectsActiveTrack() {
        val observed = ui9RemoteObservation(state.copy(currentTrack = CurrentTrackDto(trackId = "b")), queue)
        assertNull(observed.active); assertEquals(-1, observed.index)
    }
    @Test fun nestedAliasesConflictRejectsActiveTrack() {
        assertNull(ui9RemoteStateId(state.copy(trackId = "", currentTrack = CurrentTrackDto(trackId = "a", id = "b"))))
    }
    @Test fun nestedOnlyUsesItsOwnMetadataNotUnidentifiedFlatCover() {
        val observed = ui9RemoteObservation(state.copy(trackId = "", coverId = "old", title = "Old",
            currentTrack = CurrentTrackDto(trackId = "a", title = "Nested", coverId = "new")), queue)
        assertEquals("Nested", observed.active?.title); assertEquals("new", observed.active?.coverId)
    }
    @Test fun queueIndexMismatchDoesNotBorrowOtherCoverOrDuration() {
        val observed = ui9RemoteObservation(state.copy(trackId = "b", title = "B"), queue)
        assertEquals("b", observed.active?.id); assertEquals(-1, observed.index)
        assertEquals("", observed.active?.coverId); assertEquals(0L, observed.duration)
    }
    @Test fun queueCurrentIndexMismatchRejectsEnrichment() {
        assertEquals(-1, ui9RemoteObservedIndex(state, queue.copy(currentIndex = 1)))
    }
    @Test fun revisionMismatchDropsQueueButNotIndependentState() {
        val observed = ui9RemoteObservation(state.copy(title = "A"), queue.copy(queueId = "q2"))
        assertTrue(observed.queue.isEmpty()); assertEquals(-1, observed.index)
        assertEquals("A", observed.active?.title)
    }
    @Test fun missingQueueNeverReusesOldRows() {
        val observed = ui9RemoteObservation(state, null)
        assertTrue(observed.queue.isEmpty()); assertEquals(-1, observed.index)
        assertEquals("", observed.active?.coverId)
    }
    @Test fun conflictingQueueSizeDropsQueue() {
        assertTrue(ui9RemoteObservation(state.copy(queueSize = 9), queue).queue.isEmpty())
    }
    @Test fun duplicateWithoutQueueIndexIsAmbiguous() {
        val repeated = queue.copy(tracks = listOf(a, a), currentIndex = -1)
        assertEquals(-1, ui9RemoteObservedIndex(state, repeated))
    }
    @Test fun duplicateWithBothIndicesAgreedRetainsObservedIndex() {
        val repeated = queue.copy(tracks = listOf(a, a), currentIndex = 1)
        assertEquals(1, ui9RemoteObservedIndex(state.copy(queueIndex = 1), repeated))
    }
    @Test fun emptyIdentityInQueueCannotBePresentedAsVerified() {
        assertTrue(ui9RemoteObservation(state, queue.copy(tracks = listOf(a, b.copy(trackId = "")))).queue.isEmpty())
    }
    @Test fun explicitPauseAndPositionBounds() {
        val observed = ui9RemoteObservation(state.copy(state = "paused", playing = true, positionMs = 9999L), queue)
        assertFalse(observed.playing); assertEquals(1000L, observed.position)
    }
    @Test fun noActiveTrackClearsAllDependentTiming() {
        val observed = ui9RemoteObservation(PlaybackStateDto(positionMs = 400L, durationMs = 900L), queue)
        assertNull(observed.active); assertEquals(0L, observed.position); assertEquals(0L, observed.duration)
    }
    private val revision = org.michimusic.link.dto.UI9QueueRevision("boot", "q1", 0,
        listOf("item1", "item2"), listOf("a", "a"))
    private val versioned = queue.copy(tracks = listOf(a, a), currentIndex = 1,
        ui9Revision = revision, ui9CurrentItemId = "item2")
    private val stateV = state.copy(queueIndex = -1, ui9CurrentIndex = 1, ui9CurrentItemId = "item2",
        ui9QueueVersion = 0, ui9ServerBootId = "boot")
    @Test fun canonicalIndexAndVersionZeroAreRealEvidence() {
        assertTrue(ui9RemoteQueueCompatible(stateV, versioned))
        assertEquals(1, ui9RemoteObservedIndex(stateV, versioned))
    }
    @Test fun missingVersionIsNotVersionZero() {
        assertFalse(ui9RemoteQueueCompatible(stateV.copy(ui9QueueVersion = null), versioned))
    }
    @Test fun differentBootVersionOrQueueRejectEvenIdenticalTracks() {
        assertFalse(ui9RemoteQueueCompatible(stateV.copy(ui9ServerBootId = "other"), versioned))
        assertFalse(ui9RemoteQueueCompatible(stateV.copy(ui9QueueVersion = 1), versioned))
        assertFalse(ui9RemoteQueueCompatible(stateV.copy(queueId = "other"), versioned))
    }
    @Test fun duplicateTrackCannotBorrowAnotherOccurrence() {
        assertFalse(ui9RemoteQueueCompatible(stateV.copy(ui9CurrentItemId = "item1"), versioned))
        assertFalse(ui9RemoteQueueCompatible(stateV.copy(ui9CurrentItemId = null), versioned))
        assertEquals(-1, ui9RemoteObservedIndex(stateV.copy(queueIndex = 0), versioned))
    }
    @Test fun versionedStateNeverBorrowsLegacyVector() {
        assertFalse(ui9RemoteQueueCompatible(stateV, queue))
    }
    @Test fun emptyVersionedQueueRequiresNoActiveTrack() {
        val empty = versioned.copy(tracks = emptyList(), currentIndex = -1,
            ui9Revision = revision.copy(trackIds = emptyList(), itemIds = emptyList()), ui9CurrentItemId = null)
        val stopped = stateV.copy(trackId = "", queueSize = 0, ui9CurrentIndex = -1, ui9CurrentItemId = null)
        assertTrue(ui9RemoteQueueCompatible(stopped, empty))
        assertFalse(ui9RemoteQueueCompatible(stopped.copy(trackId = "a"), empty))
    }

}
