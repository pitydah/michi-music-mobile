package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArtistBatchDownloadHistoryTest {
    private val stamp = ArtistBatchStamp("private-root", 1, 2, 3, "all")
    private val partial = ArtistBatchCoverage(true, false, false, false)
    private val complete = ArtistBatchCoverage(true, true, true, true)
    private fun plan(vararg credits: String, s: ArtistBatchStamp = stamp): ArtistBatchPlan =
        (ArtistBatchPlanner.prepare(s, credits.map { credit ->
            val dest = ArtistContextDestination("private-library", setOf(ArtistContextOccurrence("album-$credit", "track-$credit")))
            ArtistBatchCredit(credit, ArtistDestinationPlan.Ready(ArtistContextSnapshot(s.root,s.epoch,s.revision,s.selection,"literal:$credit"),listOf(dest)))
        }) as ArtistBatchPlanning.Ready).plan
    private fun audit(p: ArtistBatchPlan) = ArtistBatchState(ArtistBatchPhase.FINISHED,
        p.tasks.map { ArtistBatchRow(it.key, ArtistBatchRowStatus.PARTIAL, partial, "MISSING_LOCAL_FIELDS") })
    private fun state(p: ArtistBatchPlan, phase: ArtistBatchPhase = ArtistBatchPhase.FINISHED) =
        ArtistBatchState(phase, listOf(ArtistBatchRow(p.tasks.first().key, ArtistBatchRowStatus.COMPLETE, complete)))
    private fun capture(p: ArtistBatchPlan, d: ArtistBatchState = state(p), a: ArtistBatchState = audit(p), now: Long = 1L) =
        ArtistBatchDownloadHistoryPolicy.capture(p,a,d,now)

    @Test fun sparseSeriesNeverClaimsUnobservedRows() {
        val p = plan("A","B","C"); val r = requireNotNull(capture(p))
        assertEquals(3,r.rows.size); assertEquals(1,r.observed); assertEquals(1,r.complete)
        assertTrue(r.rows.drop(1).all { it.status == ArtistBatchRowStatus.NOT_EXECUTED && it.coverage == null })
    }
    @Test fun domainsAreDifferentAndCodecKeepsNoNamesOrIds() {
        val p = plan("private-credit"); val r = requireNotNull(capture(p))
        assertNotEquals(ArtistBatchHistoryPolicy.key(p),r.key)
        val encoded = ArtistBatchHistoryPolicy.encode(listOf(r))
        assertFalse(encoded.contains("private")); assertFalse(encoded.contains("track-")); assertFalse(encoded.contains("album-"))
        assertEquals(listOf(r),ArtistBatchHistoryPolicy.decode(encoded)); assertTrue(ArtistBatchDownloadHistoryPolicy.matches(p,r))
    }
    @Test fun auditHistoryCannotBeInterpretedAsDownloadHistory() {
        val p=plan("A"); val r=ArtistBatchHistoryPolicy.capture(p,audit(p),ArtistBatchState(),1)!!
        assertFalse(ArtistBatchDownloadHistoryPolicy.matches(p,r))
    }
    @Test fun runningAndRevokedStatesCannotOverwriteHistory() {
        val p=plan("A"); for (phase in listOf(ArtistBatchPhase.RUNNING,ArtistBatchPhase.IDLE,ArtistBatchPhase.CONTEXT_CHANGED))
            assertNull(capture(p,state(p,phase)))
        assertNull(capture(p,now=0));assertNull(capture(p,state(p).copy(rows=emptyList())))
    }
    @Test fun incompleteOrUnconfirmedAuditDoesNotAuthorizeObservation() {
        val p=plan("A"); val a=audit(p)
        assertNull(capture(p,a=a.copy(phase=ArtistBatchPhase.RUNNING)))
        assertNull(capture(p,a=a.copy(rows=a.rows.map{it.copy(status=ArtistBatchRowStatus.REVIEW,coverage=null)})))
        assertNull(capture(p,a=a.copy(rows=emptyList())))
    }
    @Test fun duplicateForeignAndReorderedRowsRejected() {
        val p=plan("A","B"); val d=state(p)
        assertNull(capture(p,d.copy(rows=d.rows+d.rows)))
        assertNull(capture(p,d.copy(rows=listOf(d.rows.single().copy(key=ArtistBatchKey("other","lib"))))))
        val full=p.tasks.map{ArtistBatchRow(it.key,ArtistBatchRowStatus.COMPLETE,complete)}
        assertNull(capture(p,d.copy(rows=full.reversed())))
    }
    @Test fun falseCoverageAndResearchPayloadRejected() {
        val p=plan("A");val d=state(p);val row=d.rows.single()
        for (bad in listOf(row.copy(coverage=partial),row.copy(status=ArtistBatchRowStatus.FAILED),
            row.copy(status=ArtistBatchRowStatus.NOT_EXECUTED),row.copy(status=ArtistBatchRowStatus.ACTIVE),
            row.copy(coverage=complete.copy(identity=false)),row.copy(candidates=ArtistBatchCandidateFinding(emptyList()))))
            assertNull(capture(p,d.copy(rows=listOf(bad))))
    }
    @Test fun cancelledSeriesKeepsOnlyReadBackCoverage()=runBlocking {
        val p=plan("A","B","C");val b=ArtistForegroundBatch{10L};val consent=ArtistBatchConsent.explicit(p,ArtistBatchMode.INTELLIGENT,true,10)!!
        val outcome=runCatching { b.run(p,consent,{true},{p.stamp},{true},ArtistBatchWorker{r,_,_->
            if(r.credit=="B")throw CancellationException("cancel")
            ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE,complete)
        }) }
        assertTrue(outcome.exceptionOrNull() is CancellationException)
        val saved=requireNotNull(capture(p,b.state.value));assertEquals(ArtistBatchPhase.CANCELLED,saved.phase)
        assertEquals(1,saved.observed);assertEquals(1,saved.complete);assertNull(saved.rows[1].coverage)
    }
    @Test fun latestGroupMergeRetainsPreviousObservations() {
        val p=plan(*Array(20){"Artist %02d".format(it)});val a=audit(p)
        val page1=artistDownloadPage(p,a,ArtistBatchState())!!
        val previous=ArtistBatchState(ArtistBatchPhase.FINISHED,page1.plan.tasks.map { ArtistBatchRow(it.key,ArtistBatchRowStatus.COMPLETE,complete) })
        val page2=artistDownloadPage(p,a,previous)!!
        val latest=ArtistBatchState(ArtistBatchPhase.FINISHED,page2.plan.tasks.map { ArtistBatchRow(it.key,ArtistBatchRowStatus.PARTIAL,partial) })
        val merged=requireNotNull(mergeArtistDownload(p,previous,page2,latest));val saved=requireNotNull(capture(p,merged))
        assertEquals(20,saved.observed);assertEquals(16,saved.complete)
    }
    @Test fun historicalShapeSurvivesProcessCountersButNotRootOrMembershipChange() {
        val p=plan("A");val saved=capture(p)!!
        assertTrue(ArtistBatchDownloadHistoryPolicy.matches(plan("A",s=stamp.copy(revision=0,selection=0)),saved))
        assertFalse(ArtistBatchDownloadHistoryPolicy.matches(plan("A",s=stamp.copy(epoch=2)),saved))
        assertFalse(ArtistBatchDownloadHistoryPolicy.matches(plan("B"),saved))
        assertFalse(ArtistBatchDownloadHistoryPolicy.matches(p,saved.copy(rows=emptyList())))
    }
    @Test fun replacementDoesNotMixLatestSeriesWithEarlierCoverage() {
        val p=plan("A","B");val first=capture(p)!!
        val later=capture(p,state(p).copy(rows=listOf(ArtistBatchRow(p.tasks.last().key,ArtistBatchRowStatus.FAILED))),now=2)!!
        val saved=ArtistBatchHistoryPolicy.put(listOf(first),later).single()
        assertEquals(0,saved.complete);assertEquals(1,saved.observed);assertEquals(ArtistBatchRowStatus.NOT_EXECUTED,saved.rows.first().status)
    }
    @Test fun historicalReceiptDoesNotProvideLiveDownloadInputs() {
        val p=plan("A"); val record=capture(p)!!
        assertTrue(ArtistBatchDownloadHistoryPolicy.matches(p,record))
        assertNull(artistDownloadPage(p,ArtistBatchState(),ArtistBatchState()))
        assertFalse(artistDownloadControls(p,ArtistBatchState(),ArtistBatchState(),ArtistDownloadOptions(),true,true,false,true,true).canStart)
    }
}
