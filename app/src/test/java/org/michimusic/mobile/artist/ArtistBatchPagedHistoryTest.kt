package org.michimusic.mobile.artist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArtistBatchPagedHistoryTest {
    private val stamp = ArtistBatchStamp("root", 1, 2, 3, "all")
    private val coverage = ArtistBatchCoverage(true, true, true, true)
    private fun credit(name: String, libraries: List<String> = listOf("phone"), s: ArtistBatchStamp = stamp,
        rows: Set<ArtistContextOccurrence> = setOf(ArtistContextOccurrence("a-$name", "t-$name"))) =
        ArtistBatchCredit(name, ArtistDestinationPlan.Ready(ArtistContextSnapshot(s.root,s.epoch,s.revision,s.selection,name),
            libraries.map { ArtistContextDestination(it, rows) }))
    private fun plan(vararg names: String) = (ArtistBatchPlanner.prepare(stamp, names.map { credit(it) }) as ArtistBatchPlanning.Ready).plan
    private fun audit(p: ArtistBatchPlan) = ArtistBatchState(ArtistBatchPhase.FINISHED,
        p.tasks.map { ArtistBatchRow(it.key, ArtistBatchRowStatus.COMPLETE, coverage) })
    private fun history(p: ArtistBatchPlan, now: Long = 1) = requireNotNull(ArtistBatchHistoryPolicy.capture(p,audit(p),ArtistBatchState(),now))
    @Test fun legacyAdmissionRemainsBounded() {
        assertEquals(ArtistBatchPlanning.Limit(513),ArtistBatchPlanner.prepare(stamp,(1..513).map{credit("A$it")}))
    }
    @Test fun pagesConserveAllContextsAndOrder() {
        val input=(1..1025).map{credit("A$it")}
        val p=ArtistBatchPlanner.prepare(stamp,input,paged=true) as ArtistBatchPlanning.Paged
        assertEquals(1025,p.contexts);assertEquals(listOf(512,512,1),p.pages.map{it.tasks.size})
        assertTrue(p.pages.all{it.valid()});assertEquals(input.map{it.credit}.sorted(),p.pages.flatMap{it.tasks}.map{it.key.credit})
    }
    @Test fun pagingPreservesMultipleOwnersAndBlockedCredits() {
        val input=(1..511).map{credit("A%04d".format(it))}+credit("B",listOf("phone","nas"))+
            ArtistBatchCredit("C",ArtistDestinationPlan.Blocked(ArtistDestinationBlock.PARTIAL_CREDIT))
        val p=ArtistBatchPlanner.prepare(stamp,input,paged=true) as ArtistBatchPlanning.Paged
        assertEquals(514,p.contexts);assertEquals(listOf(ArtistBatchKey("B","nas"),ArtistBatchKey("B","phone"),ArtistBatchKey("C",null)),p.pages.flatMap{it.tasks}.takeLast(3).map{it.key})
    }
    @Test fun maximumCatalogueIsNotTruncated() {
        val input=(1..8193).map{ArtistBatchCredit("A$it",ArtistDestinationPlan.Blocked(ArtistDestinationBlock.NO_MEMBERSHIP))}
        assertEquals(ArtistBatchPlanning.Limit(8193),ArtistBatchPlanner.prepare(stamp,input,paged=true))
        val p=ArtistBatchPlanner.prepare(stamp,input.dropLast(1),paged=true) as ArtistBatchPlanning.Paged
        assertEquals(16,p.pages.size);assertEquals(8192,p.pages.sumOf{it.tasks.size})
    }
    @Test fun invalidLastCreditBlocksWholeCatalogue() {
        val input=(1..513).map{credit("A$it")}+ArtistBatchCredit("Z",ArtistDestinationPlan.Blocked(ArtistDestinationBlock.STALE))
        assertEquals(ArtistBatchPlanning.NotReady,ArtistBatchPlanner.prepare(stamp,input,paged=true))
    }
    @Test fun differentPagesNeedSeparateConsent()=runBlocking {
        val p=ArtistBatchPlanner.prepare(stamp,(1..513).map{credit("A$it")},paged=true) as ArtistBatchPlanning.Paged
        val consent=ArtistBatchConsent.explicit(p.pages.first(),ArtistBatchMode.INTELLIGENT,true,100)!!
        val b=ArtistForegroundBatch{100};var calls=0
        val worker=ArtistBatchWorker{_,_,_->calls++;ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE,coverage)}
        assertEquals(ArtistBatchAdmission.REJECTED,b.run(p.pages.last(),consent,{true},{stamp},{true},worker));assertEquals(0,calls)
    }
    @Test fun noCrossPageRetry() {
        val a=plan("A");val b=plan("B")
        assertNull(artistAuditRetryPlan(a,b,audit(a)))
    }
    @Test fun historicalCodecRoundTripsAndKeepsCoverage() {
        val record=history(plan("A","B"));assertEquals(listOf(record),ArtistBatchHistoryPolicy.decode(ArtistBatchHistoryPolicy.encode(listOf(record))))
        assertEquals(2,record.complete);assertEquals(2,record.observed)
    }
    @Test fun recordsOnlyCandidateCountNotIdentityOrName() {
        val p=plan("private-credit");val a=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(p.tasks.single().key,ArtistBatchRowStatus.REVIEW,reason="IDENTITY_NOT_CONFIRMED")))
        val mbid="bd6d4f63-5cd0-4d78-a292-167997794c21"
        val r=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(a.rows.single().copy(reason="RESEARCH_CANDIDATES",candidates=ArtistBatchCandidateFinding(listOf(ArtistLookupCandidate(mbid,"private-provider-name"))))))
        val saved=ArtistBatchHistoryPolicy.capture(p,a,r,1)!!;val encoded=ArtistBatchHistoryPolicy.encode(listOf(saved))
        assertEquals(1,saved.candidateContexts);assertFalse(encoded.contains(mbid));assertFalse(encoded.contains("private"));assertFalse(encoded.contains("phone"));assertEquals(1,ArtistBatchHistoryPolicy.decode(encoded)!!.single().rows.single().candidateCount)
    }
    @Test fun invalidOrRunningObservationNeverPersists() {
        val p=plan("A");val a=audit(p)
        assertNull(ArtistBatchHistoryPolicy.capture(p,a.copy(phase=ArtistBatchPhase.RUNNING),ArtistBatchState(),1))
        assertNull(ArtistBatchHistoryPolicy.capture(p,a.copy(phase=ArtistBatchPhase.CONTEXT_CHANGED),ArtistBatchState(),1))
        assertNull(ArtistBatchHistoryPolicy.capture(p,a.copy(rows=a.rows.map{it.copy(status=ArtistBatchRowStatus.ACTIVE)}),ArtistBatchState(),1))
    }
    @Test fun missingOrReorderedRowsRejected() {
        val p=plan("A","B");val a=audit(p)
        assertNull(ArtistBatchHistoryPolicy.capture(p,a.copy(rows=a.rows.reversed()),ArtistBatchState(),1))
        assertNull(ArtistBatchHistoryPolicy.capture(p,a.copy(rows=a.rows.dropLast(1)),ArtistBatchState(),1))
    }
    @Test fun falseCompleteAndForeignResearchRejected() {
        val p=plan("A");val a=audit(p);val r=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(ArtistBatchKey("B","nas"),ArtistBatchRowStatus.REVIEW)))
        assertNull(ArtistBatchHistoryPolicy.capture(p,a,r,1))
        assertNull(ArtistBatchHistoryPolicy.capture(p,a.copy(rows=a.rows.map{it.copy(coverage=coverage.copy(hero=false))}),ArtistBatchState(),1))
    }
    @Test fun interruptedHistoryDoesNotCountUnexecuted() {
        val p=plan("A","B");val a=audit(p);val r=ArtistBatchHistoryPolicy.capture(p,a.copy(phase=ArtistBatchPhase.CANCELLED,rows=listOf(a.rows[0],a.rows[1].copy(status=ArtistBatchRowStatus.NOT_EXECUTED,coverage=null))),ArtistBatchState(),1)!!
        assertEquals(1,r.observed);assertEquals(1,r.complete)
    }
    @Test fun shapeKeyChangesWithTrackRootAndScope() {
        val p=plan("A");val t=p.tasks.single();val receipt=t.receipt!!;val d=receipt.destination.copy(occurrences=setOf(ArtistContextOccurrence("a-A","other")))
        val q=p.copy(tasks=listOf(t.copy(receipt=receipt.copy(destination=d,plan=receipt.plan.copy(destinations=listOf(d))))))
        assertFalse(ArtistBatchHistoryPolicy.key(p)==ArtistBatchHistoryPolicy.key(q))
        val scoped=p.copy(stamp=stamp.copy(scope="one:phone"));assertFalse(ArtistBatchHistoryPolicy.key(p)==ArtistBatchHistoryPolicy.key(scoped))
        val root=stamp.copy(epoch=2);val changed=(ArtistBatchPlanner.prepare(root,listOf(credit("A",s=root))) as ArtistBatchPlanning.Ready).plan
        assertFalse(ArtistBatchHistoryPolicy.key(p)==ArtistBatchHistoryPolicy.key(changed))
    }
    @Test fun historyLookupSurvivesProcessCountersButNotAuthority() {
        val p=plan("A");val newer=stamp.copy(revision=0,selection=0)
        val q=(ArtistBatchPlanner.prepare(newer,listOf(credit("A",s=newer))) as ArtistBatchPlanning.Ready).plan
        assertEquals(ArtistBatchHistoryPolicy.key(p),ArtistBatchHistoryPolicy.key(q));assertFalse(p==q)
        assertNull(artistAuditRetryPlan(p,q,audit(p)))
    }
    @Test fun siblingOwnerChangeInvalidatesHistoricalShape() {
        val p=(ArtistBatchPlanner.prepare(stamp,listOf(credit("A",listOf("nas","phone")))) as ArtistBatchPlanning.Ready).plan
        val task=p.tasks.first();val r=task.receipt!!;val new=r.plan.destinations.map{if(it.libraryId==r.destination.libraryId)it else it.copy(occurrences=setOf(ArtistContextOccurrence("a-A","other")))}
        val first=p.copy(tasks=listOf(task));val malformed=first.copy(tasks=listOf(task.copy(receipt=r.copy(plan=r.plan.copy(destinations=new)))))
        assertFalse(malformed.valid())
        val disjoint=new.map{if(it.libraryId==r.destination.libraryId)it else it.copy(occurrences=setOf(ArtistContextOccurrence("a-other","other")))}
        val changed=first.copy(tasks=listOf(task.copy(receipt=r.copy(plan=r.plan.copy(destinations=disjoint)))))
        assertTrue(changed.valid());assertFalse(ArtistBatchHistoryPolicy.key(first)==ArtistBatchHistoryPolicy.key(changed))
    }
    @Test fun frameBoundariesCannotAlias() {
        val a=(ArtistBatchPlanner.prepare(stamp,listOf(credit("A",rows=setOf(ArtistContextOccurrence("ab","c"))))) as ArtistBatchPlanning.Ready).plan
        val b=(ArtistBatchPlanner.prepare(stamp,listOf(credit("A",rows=setOf(ArtistContextOccurrence("a","bc"))))) as ArtistBatchPlanning.Ready).plan
        assertFalse(ArtistBatchHistoryPolicy.key(a)==ArtistBatchHistoryPolicy.key(b))
    }
    @Test fun historyBoundAndReplacementFollowInsertionOrder() {
        var rows=emptyList<ArtistBatchHistory>();for(i in 1..17)rows=ArtistBatchHistoryPolicy.put(rows,history(plan("A$i"),100L-i))
        assertEquals(16,rows.size);assertEquals(history(plan("A17"),83),rows.first());assertTrue(rows.none{it.key==history(plan("A1")).key})
        val latest=history(plan("A4"),1);rows=ArtistBatchHistoryPolicy.put(rows,latest);assertEquals(latest,rows.first());assertEquals(16,rows.map{it.key}.distinct().size)
    }
    @Test fun corruptedOrOversizedHistoryFailsClosed() {
        val s=ArtistBatchHistoryPolicy.encode(listOf(history(plan("A"))))
        assertNull(ArtistBatchHistoryPolicy.decode(s.dropLast(1)));assertNull(ArtistBatchHistoryPolicy.decode(s+"\n"+s.substringAfter('\n')))
        assertNull(ArtistBatchHistoryPolicy.decode("x".repeat(65537)));assertNull(ArtistBatchHistoryPolicy.decode(s.replace("ARTIST_HISTORY_1","ARTIST_HISTORY_2")))
        assertNull(ArtistBatchHistoryPolicy.decode(s.dropLast(3)+"0g6")) // queued status forbidden
    }
}
