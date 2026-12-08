package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

class UI9QueueProposalIdentityTest {
    private val a = Track("id", "Title", filepath = "content://a", sourceId = "library-a", size = 20L)
    private val b = a.copy(id = "other", filepath = "content://b")
    private fun confirmation(tracks: List<Track>, index: Int = 0) =
        RemoteQueuePreflightPolicy.evaluate("host", "Host", 1, "Previous", true,
            tracks, index, 7L, "old") as RemoteQueuePreflightDecision.ConfirmationRequired

    @Test fun sameIdDifferentFileCannotUseTicket() {
        val ticket = confirmation(listOf(a)).ticket
        assertNull(ticket.ui9ProposalRejection(listOf(a), 0))
        assertTrue(ticket.ui9ProposalRejection(listOf(a.copy(filepath = "content://different")), 0) != null)
    }
    @Test fun sameIdDifferentLibraryOrOriginCannotUseTicket() {
        val ticket = confirmation(listOf(a)).ticket
        assertTrue(ticket.ui9ProposalRejection(listOf(a.copy(sourceId = "library-b")), 0) != null)
        assertTrue(ticket.ui9ProposalRejection(listOf(a.copy(source = TrackSource.SYNCED)), 0) != null)
    }
    @Test fun changedFileEvidenceRevokesAuthorization() {
        val ticket = confirmation(listOf(a.copy(contentHash = "hash-a"))).ticket
        assertTrue(ticket.ui9ProposalRejection(listOf(a.copy(contentHash = "hash-b")), 0) != null)
        assertTrue(ticket.ui9ProposalRejection(listOf(a.copy(contentHash = "hash-a", size = 21L)), 0) != null)
    }
    @Test fun editableDisplayTitleDoesNotBecomeFileIdentity() {
        assertNull(confirmation(listOf(a)).ticket.ui9ProposalRejection(listOf(a.copy(title = "New title")), 0))
    }
    @Test fun occurrenceOrderCountAndStartIndexAreBound() {
        val ticket = confirmation(listOf(a,b,a), 2).ticket
        assertNull(ticket.ui9ProposalRejection(listOf(a,b,a), 2))
        assertTrue(ticket.ui9ProposalRejection(listOf(a,a,b), 2) != null)
        assertTrue(ticket.ui9ProposalRejection(listOf(a,b), 1) != null)
        assertTrue(ticket.ui9ProposalRejection(listOf(a,b,a), 0) != null)
    }
    @Test fun delimitersAndUnicodeCannotAliasProposal() {
        val one = listOf(a.copy(id = "x,y"))
        val two = listOf(a.copy(id = "x"), a.copy(id = "y"))
        assertTrue(ui9QueueProposalFingerprint(one) != ui9QueueProposalFingerprint(two))
        assertTrue(ui9QueueProposalFingerprint(listOf(a.copy(filepath = "é:🐈"))) !=
            ui9QueueProposalFingerprint(listOf(a.copy(filepath = "e:🐈"))))
    }
    @Test fun proposalHashDoesNotExposeRawFilePath() {
        val fingerprint = ui9QueueProposalFingerprint(listOf(a))
        assertTrue(fingerprint.matches(Regex("ui9-v1:[0-9a-f]{64}")))
        assertFalse(fingerprint.contains(a.filepath))
    }
    @Test fun displayedProposalIsDetachedAndCannotBeEditedThroughAlias() {
        val input = mutableListOf(a,b)
        val conf = confirmation(input, 1)
        input[1] = a; input.clear()
        assertEquals(listOf(a,b), conf.proposedTracks)
        assertNull(conf.ticket.ui9ProposalRejection(conf.proposedTracks, 1))
        assertTrue(runCatching { (conf.proposedTracks as MutableList<Track>).clear() }.isFailure)
    }
    @Test fun legacyOrIncompleteAuthorizationIsRejected() {
        val legacy = RemoteQueueAuthorizationTicket(endpointId = "host", sessionEpoch = 7L, snapshotTrackCount = 1,
            proposedTracksFingerprint = a.id, proposedStartIndex = 0)
        assertTrue(legacy.ui9ProposalRejection(listOf(a), 0) != null)
        assertTrue(legacy.copy(proposedTracksFingerprint = null).ui9ProposalRejection(listOf(a), 0) != null)
        assertTrue(legacy.copy(proposedTracksFingerprint = ui9QueueProposalFingerprint(listOf(a)),
            proposedStartIndex = null).ui9ProposalRejection(listOf(a), 0) != null)
    }
    @Test fun invalidIndexNeverAuthorizesEvenWhenHostIsIdle() {
        assertTrue(RemoteQueuePreflightPolicy.evaluate("host","Host",0,null,false,listOf(a),-1)
            is RemoteQueuePreflightDecision.Rejected)
    }
    @Test fun hostSnapshotDoesNotAliasCommaDelimitedIds() {
        fun queue(vararg ids: String) = org.michimusic.link.dto.QueueDto(tracks = ids.map { org.michimusic.link.dto.QueueTrackDto(trackId = it) })
        assertTrue(ui9HostQueueFingerprint(queue("a,b", "c")) != ui9HostQueueFingerprint(queue("a", "b,c")))
        assertTrue(ui9HostQueueFingerprint(queue("a", "b")) != ui9HostQueueFingerprint(queue("b", "a")))
    }
    @Test fun hostQueueRevisionAndPublishedPathAreBoundWhenAvailable() {
        val row = org.michimusic.link.dto.QueueTrackDto(trackId = "a", downloadPath = "/a")
        val first = org.michimusic.link.dto.QueueDto(tracks = listOf(row), queueId = "r1")
        assertTrue(ui9HostQueueFingerprint(first) != ui9HostQueueFingerprint(first.copy(queueId = "r2")))
        assertTrue(ui9HostQueueFingerprint(first) != ui9HostQueueFingerprint(first.copy(tracks = listOf(row.copy(downloadPath = "/b")))))
        assertEquals(ui9HostQueueFingerprint(first), ui9HostQueueFingerprint(first.copy(currentIndex = 0)))
    }
}
