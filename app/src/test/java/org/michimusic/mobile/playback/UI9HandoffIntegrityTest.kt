package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.link.dto.*

class UI9HandoffIntegrityTest {
    @Test fun transferRequiresExplicitPositivePayload() {
        assertFalse(ui9TransferAccepted(null))
        assertFalse(ui9TransferAccepted(QueueTransferResponse(success = false)))
        assertTrue(ui9TransferAccepted(QueueTransferResponse(success = true)))
    }
    private val digest = "ab".repeat(32)
    private val other = "cd".repeat(32)
    private val local = Track("local", "Song", artist = "Artist", filepath = "content://song", size = 10L, contentHash = digest)
    private val candidate = TrackResponseDto(id = "remote", title = "Song", artist = "Artist", size = 10L, contentHash = digest.uppercase())
    private val remote = local.copy(id = "remote", source = TrackSource.STREAMING, sourceId = "host", filepath = "https://host/api/v1/stream/remote")
    private fun resolve(track: Track = local, rows: List<TrackResponseDto> = listOf(candidate)) =
        ui9HandoffCatalogId(track, "host", "https://host/api/v1/stream/${track.id}", rows)
    @Test fun directTrackRequiresExactOwnerAndOrigin() {
        assertEquals("remote", resolve(remote, emptyList()))
        assertEquals("remote", resolve(remote.copy(filepath = ""), emptyList()))
        assertNull(resolve(remote.copy(sourceId = "other"), emptyList()))
        assertNull(resolve(remote.copy(filepath = "https://another/song"), emptyList()))
        assertNull(resolve(remote.copy(source = TrackSource.LOCAL), emptyList()))
    }
    @Test fun uniqueDigestOverridesMetadataAndNotViceVersa() {
        assertEquals("remote", resolve(rows = listOf(candidate.copy(title = "Other title"))))
        assertNull(resolve(local.copy(contentHash = "")))
        assertNull(resolve(rows = listOf(candidate.copy(contentHash = other))))
        assertNull(resolve(local.copy(contentHash = "fake-hash")))
    }
    @Test fun ambiguousDigestRejectsEvenWhenMetadataMatches() {
        assertNull(resolve(rows = listOf(candidate, candidate.copy(id = "second"))))
        assertNull(resolve(rows = listOf(candidate, candidate)))
    }
    @Test fun sameIdWithDifferentDigestRejects() {
        assertNull(resolve(rows = listOf(candidate, candidate.copy(contentHash = other))))
    }
    @Test fun contradictoryIdAliasesRejectButSingleAliasWorks() {
        assertNull(resolve(rows = listOf(candidate.copy(trackId = "different"))))
        assertEquals("remote", resolve(rows = listOf(candidate.copy(id = "", trackId = "remote"))))
        assertNull(resolve(rows = listOf(candidate.copy(id = "", trackId = ""))))
    }
    @Test fun sizeConflictRejects() {
        assertNull(resolve(rows = listOf(candidate.copy(size = 11L))))
    }
    @Test fun noLocalUriCanBeUsedAsHostId() {
        for (id in listOf("content://song", "file:///song", "/secret/path", " remote", "bad\nID", "")) {
            assertFalse(ui9WireTrackId(id))
            assertNull(resolve(rows = listOf(candidate.copy(id = id))))
            assertNull(resolve(remote.copy(id = id, filepath = ""), emptyList()))
        }
    }
    private val b = local.copy(id = "b", filepath = "content://b")
    private fun source(queue: List<Track> = listOf(local, b), index: Int = 0,
                       track: Track? = queue.getOrNull(index), playing: Boolean = true,
                       occurrence: String? = "entry-a") = ActivePlaybackPresentation(
        currentTrack = track, isPlaying = playing, position = 100L, duration = 1000L,
        queue = queue, queueIndex = index, repeatMode = 0, shuffleMode = 0,
        endpoint = PlaybackEndpoint.LocalPhone, isRemoteActive = false, isStreamReceiver = false,
        endpointDescription = "phone", occurrenceId = occurrence)
    @Test fun sourceClockAndDisplayMetadataCanAdvance() {
        val s = source(); val token = requireNotNull(UI9HandoffSource.capture(s))
        assertTrue(token.matches(s.copy(position = 200L)))
        val renamed = local.copy(title = "Renamed")
        assertTrue(token.matches(source(listOf(renamed,b))))
    }
    @Test fun sourceQueueAndFileEvidenceCannotChange() {
        val token = requireNotNull(UI9HandoffSource.capture(source()))
        assertFalse(token.matches(source(listOf(b,local))))
        assertFalse(token.matches(source(listOf(local.copy(contentHash = other),b))))
        assertFalse(token.matches(source(listOf(local.copy(filepath = "content://replacement"),b))))
        assertFalse(token.matches(source(listOf(local.copy(size = 11),b))))
    }
    @Test fun staleIndexOccurrenceAndPauseAreRejected() {
        val token = requireNotNull(UI9HandoffSource.capture(source()))
        assertFalse(token.matches(source(index = 1)))
        assertFalse(token.matches(source(occurrence = "entry-new")))
        assertFalse(token.matches(source(playing = false)))
        assertFalse(token.matches(source().copy(transportLoading = true)))
        assertFalse(token.matches(source().copy(transportAuthorityReady = false)))
    }
    @Test fun unknownOrInconsistentOriginCannotBeCaptured() {
        assertNull(UI9HandoffSource.capture(source(emptyList(), -1)))
        assertNull(UI9HandoffSource.capture(source(track = b)))
        assertNull(UI9HandoffSource.capture(source(index = -1)))
        assertNull(UI9HandoffSource.capture(source().copy(transportAuthorityReady = false)))
        assertNull(UI9HandoffSource.capture(source(listOf(local,local), occurrence = null)))
    }
    @Test fun emptyHostNeedsConsistentIdleObservation() {
        val queue = QueueDto()
        assertTrue(ui9HandoffTargetIdle(PlaybackStateDto(), queue))
        assertFalse(ui9HandoffTargetIdle(PlaybackStateDto(playing = true), queue))
        assertFalse(ui9HandoffTargetIdle(PlaybackStateDto(state = "buffering"), queue))
        assertFalse(ui9HandoffTargetIdle(PlaybackStateDto(trackId = "old"), queue))
        assertFalse(ui9HandoffTargetIdle(PlaybackStateDto(queueSize = 1), queue))
        assertFalse(ui9HandoffTargetIdle(PlaybackStateDto(), QueueDto(tracks = listOf(QueueTrackDto("a")))))
    }
    @Test fun exactReadbackRequiresBothQueueAndState() {
        val ids = listOf("a","b"); val q = QueueDto(tracks = ids.map { QueueTrackDto(it) }, currentIndex = 1, queueId = "q")
        val state = PlaybackStateDto(trackId = "b", queueIndex = 1, queueSize = 2, queueId = "q")
        assertTrue(ui9HandoffReadbackMatches(ids,1,state,q))
        assertFalse(ui9HandoffReadbackMatches(ids,0,state,q))
        assertFalse(ui9HandoffReadbackMatches(ids,1,state.copy(trackId = "a"),q))
        assertFalse(ui9HandoffReadbackMatches(ids,1,state,q.copy(tracks = q.tracks.reversed())))
        assertFalse(ui9HandoffReadbackMatches(ids,1,state,q.copy(queueId = "another")))
        assertFalse(ui9HandoffReadbackMatches(ids,1,state.copy(currentTrack = CurrentTrackDto(id = "a")),q))
    }
    @Test fun repeatedOccurrenceRequiresHostIndexEvidence() {
        val ids = listOf("a","a"); val q = QueueDto(tracks = ids.map { QueueTrackDto(it) }, currentIndex = -1)
        val st = PlaybackStateDto(trackId = "a", queueIndex = 1)
        assertFalse(ui9HandoffReadbackMatches(ids,1,st,q))
        assertTrue(ui9HandoffReadbackMatches(ids,1,st,q.copy(currentIndex = 1)))
    }
}
