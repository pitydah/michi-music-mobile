package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Test

class Wave2CuePlaybackCommitPolicyTest {
    private val one = Wave2CuePlaybackCommitPolicy.Clip(
        "song/" + Wave2CueProgram.mediaIdFor(
            Wave2CueProgram.OwnedFile("album.flac", "", 120_000L), "album.flac", 1, 0L, 60_000L),
        "q1", "content://media/external/audio/1", 0L, 60_000L)
    private val two = Wave2CuePlaybackCommitPolicy.Clip(
        "song/" + Wave2CueProgram.mediaIdFor(
            Wave2CueProgram.OwnedFile("album.flac", "", 120_000L), "album.flac", 2, 60_000L, 120_000L),
        "q2", "content://media/external/audio/1", 60_000L, 120_000L)
    private val request = Wave2CuePlaybackCommitPolicy.Request(listOf(one, two), 0, 9, 4)
    private val ready = request.clips.map { Wave2CuePlaybackCommitPolicy.Observed(it, true) }
    private fun outcome(
        r: Wave2CuePlaybackCommitPolicy.Request = request,
        rows: List<Wave2CuePlaybackCommitPolicy.Observed> = ready,
        index: Int = 0, revision: Long = 9, generation: Long = 4,
    ) = Wave2CuePlaybackCommitPolicy.evaluate(r, rows, index, revision, generation)
    private val ACCEPTED = Wave2CuePlaybackCommitPolicy.Decision.ACCEPTED
    private val WAITING = Wave2CuePlaybackCommitPolicy.Decision.WAITING_FOR_SERVICE
    private val REJECTED = Wave2CuePlaybackCommitPolicy.Decision.REJECTED

    @Test fun completeServiceResolutionPermitsPlay() = assertEquals(ACCEPTED, outcome())
    @Test fun optimisticLocalTimelineIsNotServiceProof() = assertEquals(WAITING, outcome(rows = ready.map { it.copy(serviceVerified = false) }))
    @Test fun oldPhysicalTimelineIsIgnored() = assertEquals(WAITING, outcome(rows = emptyList()))
    @Test fun partialServiceProofRejectsWholeAlbum() = assertEquals(REJECTED, outcome(rows = listOf(ready.first())))
    @Test fun mixedServiceAndOptimisticRowsReject() = assertEquals(REJECTED, outcome(rows = listOf(ready.first(), ready.last().copy(serviceVerified = false))))
    @Test fun swappedClipOrderReject() = assertEquals(REJECTED, outcome(rows = ready.reversed()))
    @Test fun substitutedUriReject() = assertEquals(REJECTED, outcome(rows = listOf(ready.first().copy(clip=one.copy(uri="content://other")),ready.last())))
    @Test fun changedWindowReject() = assertEquals(REJECTED, outcome(rows = listOf(ready.first(),ready.last().copy(clip=two.copy(startMs=62_000L)))))
    @Test fun changedQueueOccurrenceReject() = assertEquals(REJECTED, outcome(rows = listOf(ready.first(),ready.last().copy(clip=two.copy(queueEntryId="q3")))))
    @Test fun wrongStartIndexReject() = assertEquals(REJECTED, outcome(index=1))
    @Test fun revocationOfOutputReject() = assertEquals(REJECTED, outcome(revision=10))
    @Test fun staleTransferIntentReject() = assertEquals(REJECTED, outcome(generation=5))
    @Test fun duplicateTicketInRequestRejected() = assertEquals(REJECTED, outcome(r=request.copy(clips=listOf(one,two.copy(queueEntryId="q1")))))
    @Test fun missingTicketInRequestRejected() = assertEquals(REJECTED, outcome(r=request.copy(clips=listOf(one,two.copy(queueEntryId="")))))
    @Test fun malformedTrackIdRejected() = assertEquals(REJECTED, outcome(r=request.copy(clips=listOf(one.copy(mediaId="song/cue-v1-?"),two))))
    @Test fun startIndexOutsideRequestRejected() = assertEquals(REJECTED, outcome(r=request.copy(startIndex=3)))
    @Test fun invalidClippingRejected() = assertEquals(REJECTED, outcome(r=request.copy(clips=listOf(one.copy(endMs=0L),two))))
    @Test fun emptyExpectedAlbumRejected() = assertEquals(REJECTED, outcome(r=request.copy(clips=emptyList())))
}
