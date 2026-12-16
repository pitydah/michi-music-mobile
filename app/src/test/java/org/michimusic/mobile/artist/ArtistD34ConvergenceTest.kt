package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ArtistD34ConvergenceTest {
    private val id = "bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val other = "0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private val rows = listOf(ArtistMembershipOccurrence("phone", "a", "Artist", "t1", id),
        ArtistMembershipOccurrence("phone", "b", "Artist", "t2", other))
    private val choice = ArtistVariantReviewChoice("Artist", "phone", listOf("a"), id, true, 1)
    private val entry = ArtistPresentationEntry("Artist", listOf("Artist"), listOf("a"), 1,
        "phone", id, "partition-a", true)
    @Test fun exactVerifiedPartitionOpensOnlyItsOwnCard() {
        assertEquals("partition-a", artistReviewEntryKey(choice,listOf(entry),rows))
        assertNull(artistReviewEntryKey(choice.copy(verifiedMbid=other),listOf(entry),rows))
        assertNull(artistReviewEntryKey(choice.copy(albumIds=listOf("a","b")),listOf(entry),rows))
        assertNull(artistReviewEntryKey(choice.copy(libraryId="nas"),listOf(entry),rows))
        assertNull(artistReviewEntryKey(choice,listOf(entry.copy(identityPartitioned=false)),rows))
    }
    @Test fun unresolvedSiblingOrRepeatedTrackNeverMintsPartition() {
        assertNull(artistReviewEntryKey(choice,listOf(entry),rows.map { if(it.albumId=="b") it.copy(verifiedMbid=null) else it }))
        assertNull(artistReviewEntryKey(choice,listOf(entry),rows+rows.first()))
        assertNull(artistReviewEntryKey(choice.copy(memberCount=2),listOf(entry),rows))
    }
    @Test fun mixedAlbumRequiresEveryExactTrackConfirmation() {
        val overlap = rows.map { it.copy(albumId="a") }
        assertNull(artistReviewEntryKey(choice,listOf(entry),overlap))
        assertEquals("partition-a", artistReviewEntryKey(choice,listOf(entry),overlap.map { it.copy(exactTrackConfirmed=true) }))
        assertNull(artistReviewEntryKey(choice,listOf(entry),overlap.mapIndexed { i,r -> r.copy(exactTrackConfirmed=i==0) }))
    }
    @Test fun normalAliasCannotOpenMergedOrDuplicateCard() {
        val literal = choice.copy(conflictingEvidence=false,memberCount=0)
        val card = entry.copy(identityPartitioned=false,presentationKey="literal")
        assertEquals("literal", artistReviewEntryKey(literal,listOf(card),rows.take(1)))
        assertNull(artistReviewEntryKey(literal,listOf(card.copy(mergedCredits=listOf("Artist","artist"))),rows.take(1)))
        assertNull(artistReviewEntryKey(literal,listOf(card,card.copy(presentationKey="second")),rows.take(1)))
        assertNull(artistReviewEntryKey(literal,listOf(card),rows))
    }
    @Test fun aggregateProjectionCannotBorrowConcreteLibrary() {
        val all = choice.copy(libraryId=null)
        assertNull(artistReviewEntryKey(all,listOf(entry),rows))
        assertEquals("partition-a", artistReviewEntryKey(all,listOf(entry.copy(libraryId=null)),rows.map { it.copy(libraryId=null) }))
    }
    @Test fun permissionRevocationCannotResumeWithOldConsent() {
        var live=true; var calls=0
        val guard=ArtistDownloadPermissionGuard { calls++;live }
        assertTrue(guard.current()); live=false;assertFalse(guard.current());live=true
        assertFalse(guard.current());assertEquals(2,calls)
    }
    @Test fun permissionExceptionsFailClosedAndCancellationPropagates() {
        val error=ArtistDownloadPermissionGuard { error("unavailable") }
        assertFalse(error.current());assertFalse(error.current())
        var cancelled=false
        val guard=ArtistDownloadPermissionGuard { throw CancellationException("cancel") }
        try { guard.current() } catch (_:CancellationException) { cancelled=true }
        assertTrue(cancelled);assertFalse(guard.current())
    }
    private val stamp=ArtistBatchStamp("root",1,2,3,"all")
    private val full=(ArtistBatchPlanner.prepare(stamp,listOf("A","B").map { credit ->
        val dest=ArtistContextDestination("phone",setOf(ArtistContextOccurrence("a$credit","t$credit")))
        ArtistBatchCredit(credit,ArtistDestinationPlan.Ready(ArtistContextSnapshot("root",1,2,3,credit),listOf(dest)))
    }) as ArtistBatchPlanning.Ready).plan
    private val audit=ArtistBatchState(ArtistBatchPhase.FINISHED,full.tasks.map {
        ArtistBatchRow(it.key,ArtistBatchRowStatus.REVIEW,reason="IDENTITY_NOT_CONFIRMED") })
    private val failures=ArtistBatchState(ArtistBatchPhase.FINISHED,full.tasks.map {
        ArtistBatchRow(it.key,ArtistBatchRowStatus.FAILED,reason="RESEARCH_PROVIDER_ERROR") })
    @Test fun researchMergeRequiresExactRetryCauseAndPreservesSibling() {
        val page=artistResearchRetry(full,audit,failures,full.tasks.last().key)!!
        val found=ArtistBatchRow(page.plan.tasks.single().key,ArtistBatchRowStatus.REVIEW,
            reason="RESEARCH_NO_CANDIDATES",candidates=ArtistBatchCandidateFinding(emptyList()))
        val latest=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(found))
        val merged=mergeArtistResearch(full,failures,page,latest)!!
        assertEquals(listOf(failures.rows.first(),found),merged.rows)
        val changed=failures.copy(rows=failures.rows.dropLast(1)+failures.rows.last().copy(reason="RESEARCH_NETWORK_UNAVAILABLE"))
        assertNull(mergeArtistResearch(full,changed,page,latest))
        assertNull(mergeArtistResearch(full,failures,page.copy(retryBasis=emptyList()),latest))
        assertNull(mergeArtistResearch(full,failures,page.copy(remaining=0),latest))
    }
}
