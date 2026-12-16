package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistBatchDownloadSessionTest {
    private val stamp=ArtistBatchStamp("root",1,2,3,"all")
    private fun plan(n:Int):ArtistBatchPlan = (ArtistBatchPlanner.prepare(stamp,(1..n).map { i ->
        val credit="Artist %03d".format(i);val d=ArtistContextDestination("lib",setOf(ArtistContextOccurrence("a$i","t$i")))
        ArtistBatchCredit(credit,ArtistDestinationPlan.Ready(ArtistContextSnapshot("root",1,2,3,credit),listOf(d)))
    }) as ArtistBatchPlanning.Ready).plan
    private fun audit(p:ArtistBatchPlan)=ArtistBatchState(ArtistBatchPhase.FINISHED,p.tasks.map{
        ArtistBatchRow(it.key,ArtistBatchRowStatus.PARTIAL,ArtistBatchCoverage(true,false,false,false),"MISSING_LOCAL_FIELDS")})
    @Test fun boundedPageNoSilentTruncation(){val p=plan(35);val page=artistDownloadPage(p,audit(p),ArtistBatchState())!!;assertEquals(16,page.plan.tasks.size);assertEquals(35,page.remaining)}
    @Test fun unfinishedOrReorderedAuditDenied(){val p=plan(2);val a=audit(p);assertNull(artistDownloadPage(p,a.copy(phase=ArtistBatchPhase.RUNNING),ArtistBatchState()));assertNull(artistDownloadPage(p,a.copy(rows=a.rows.reversed()),ArtistBatchState()))}
    @Test fun unknownIdentityAndResearchAreNotDownloadAuthority(){val p=plan(2);val a=audit(p);val x=a.copy(rows=a.rows.map{it.copy(status=ArtistBatchRowStatus.REVIEW,coverage=null,reason="IDENTITY_NOT_CONFIRMED")});assertNull(artistDownloadPage(p,x,ArtistBatchState()))}
    @Test fun remainingAndRetryAreIndependent(){val p=plan(20);val a=audit(p);val first=artistDownloadPage(p,a,ArtistBatchState())!!;val previous=ArtistBatchState(ArtistBatchPhase.FINISHED,first.plan.tasks.mapIndexed{i,t->ArtistBatchRow(t.key,if(i==0)ArtistBatchRowStatus.FAILED else ArtistBatchRowStatus.SKIPPED, reason=if(i==0)"PROFILE_PROVIDER_RETRYABLE" else "CURRENT_CACHE")});assertEquals(4,artistDownloadPage(p,a,previous)!!.remaining);assertEquals(listOf(first.plan.tasks.first()),artistDownloadPage(p,a,previous,true)!!.plan.tasks)}
    @Test fun staleOrUnknownPreviousResultsDenied(){val p=plan(2);val a=audit(p);val old=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(ArtistBatchKey("Other","lib"),ArtistBatchRowStatus.FAILED)));assertNull(artistDownloadPage(p,a,old));assertNull(artistDownloadPage(p,a,old.copy(phase=ArtistBatchPhase.CONTEXT_CHANGED)))}
    @Test fun consentIsOneShotAndPurposeSpecific(){val p=plan(2);val page=artistDownloadPage(p,audit(p),ArtistBatchState())!!;val grants=ArtistBatchDownloadGrants(true,false);assertNull(ArtistBatchDownloadConsent.explicit(page,ArtistBatchMode.INTELLIGENT,grants,false,10));val c=ArtistBatchDownloadConsent.explicit(page,ArtistBatchMode.INTELLIGENT,grants,true,10)!!;assertFalse(c.consume(page.copy(remaining=3),11));assertTrue(c.consume(page,11));assertFalse(c.consume(page,11))}
    @Test fun forceRequiresCompleteAndProfileConsent(){val p=plan(1);val page=artistDownloadPage(p,audit(p),ArtistBatchState())!!;assertNull(ArtistBatchDownloadConsent.explicit(page,ArtistBatchMode.REPAIR,ArtistBatchDownloadGrants(true,true,true),true,1));assertNull(ArtistBatchDownloadConsent.explicit(page,ArtistBatchMode.COMPLETE,ArtistBatchDownloadGrants(false,true,true),true,1));assertNotNull(ArtistBatchDownloadConsent.explicit(page,ArtistBatchMode.COMPLETE,ArtistBatchDownloadGrants(true,false,true),true,1))}
    @Test fun expiredConsentAndNoProviderGrantDenied(){val p=plan(1);val page=artistDownloadPage(p,audit(p),ArtistBatchState())!!;assertNull(ArtistBatchDownloadConsent.explicit(page,ArtistBatchMode.INTELLIGENT,ArtistBatchDownloadGrants(false,false),true,1));val c=ArtistBatchDownloadConsent.explicit(page,ArtistBatchMode.INTELLIGENT,ArtistBatchDownloadGrants(true,false),true,1)!!;assertFalse(c.consume(page,60_001))}
    @Test fun mergePreservesEarlierRowsAndRefusesFalseComplete(){
        val p=plan(20);val a=audit(p);val first=artistDownloadPage(p,a,ArtistBatchState())!!
        val old=ArtistBatchState(ArtistBatchPhase.FINISHED,first.plan.tasks.map{ArtistBatchRow(it.key,ArtistBatchRowStatus.SKIPPED,ArtistBatchCoverage(true,true,true,true),"CURRENT_CACHE")})
        val next=artistDownloadPage(p,a,old)!!;val latest=ArtistBatchState(ArtistBatchPhase.FINISHED,next.plan.tasks.map{ArtistBatchRow(it.key,ArtistBatchRowStatus.COMPLETE,ArtistBatchCoverage(true,true,true,true))})
        assertEquals(20,mergeArtistDownload(p,old,next,latest)!!.rows.size)
        assertNull(mergeArtistDownload(p,old,next,latest.copy(rows=latest.rows.map{it.copy(coverage=null)})))
        assertNull(mergeArtistDownload(p,old,first,old))
    }
    @Test fun sessionDeadlineAndClockReversalFailClosed(){val p=plan(1);val page=artistDownloadPage(p,audit(p),ArtistBatchState())!!;val c=ArtistBatchDownloadConsent.explicit(page,ArtistBatchMode.INTELLIGENT,ArtistBatchDownloadGrants(true,false),true,1)!!;assertTrue(c.sessionCurrent(1_800_000));assertFalse(c.sessionCurrent(1_800_001));assertFalse(c.sessionCurrent(0))}
    @Test fun partialProviderFailureIsExplicitlyRetryableButMissingFieldsAreNot() {
        val p=plan(4);val a=audit(p);val previous=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(
            ArtistBatchRow(p.tasks[0].key,ArtistBatchRowStatus.PARTIAL,ArtistBatchCoverage(true,true,false,true),"PROVIDER_OR_PERSISTENCE_ERROR"),
            ArtistBatchRow(p.tasks[1].key,ArtistBatchRowStatus.PARTIAL,ArtistBatchCoverage(true,true,false,true),"MISSING_OR_PROTECTED_FIELDS"),
            ArtistBatchRow(p.tasks[2].key,ArtistBatchRowStatus.PARTIAL,ArtistBatchCoverage(true,true,false,true),"WORK_NOT_AUTHORIZED")))
        val retry=artistDownloadPage(p,a,previous,true)!!;assertEquals(listOf(p.tasks[0]),retry.plan.tasks)
        assertEquals(listOf(p.tasks[3]),artistDownloadPage(p,a,previous)!!.plan.tasks)
        val latest=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(p.tasks[0].key,ArtistBatchRowStatus.COMPLETE,ArtistBatchCoverage(true,true,true,true))))
        assertEquals(ArtistBatchRowStatus.COMPLETE,mergeArtistDownload(p,previous,retry,latest)!!.rows.first().status)
        assertNull(mergeArtistDownload(p,previous,ArtistBatchDownloadPage(p.copy(tasks=listOf(p.tasks[1])),1),latest.copy(rows=listOf(latest.rows.single().copy(key=p.tasks[1].key)))))
    }
    @Test fun artworkRetriesRespectCauseIdentityAndGrant() {
        val p=plan(7);val a=audit(p)
        val reasons=listOf("ARTWORK_PROVIDER_RETRYABLE","ARTWORK_CACHE_ERROR","ARTWORK_DOWNLOAD_ERROR","ARTWORK_NO_MATCH","ARTWORK_REJECTED","ARTWORK_PROVIDER_FAILURE","ARTWORK_PROVIDER_RETRYABLE")
        val previous=ArtistBatchState(ArtistBatchPhase.FINISHED,p.tasks.mapIndexed{i,t->ArtistBatchRow(t.key,ArtistBatchRowStatus.PARTIAL,ArtistBatchCoverage(i!=6,true,true,false),reasons[i])})
        assertEquals(p.tasks.take(3),artistDownloadPage(p,a,previous,true)!!.plan.tasks)
        assertNull(artistDownloadPage(p,a,previous,true,grants=ArtistBatchDownloadGrants(true,false)))
        val revoked=a.copy(rows=a.rows.mapIndexed{i,row->if(i==0)row.copy(status=ArtistBatchRowStatus.REVIEW,coverage=null) else row})
        assertNull(artistDownloadPage(p,revoked,previous,true))
    }
    @Test fun partialErrorWithoutConfirmedIdentityCannotRetry() { val p=plan(1);val a=audit(p);val previous=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(p.tasks.single().key,ArtistBatchRowStatus.PARTIAL,ArtistBatchCoverage(false,true,false,false),"PROVIDER_OR_PERSISTENCE_ERROR")));assertNull(artistDownloadPage(p,a,previous,true)) }
    @Test fun interruptedSeriesCannotBypassNewAuditThroughSessionApi() {
        val p=plan(1);val a=audit(p)
        for (phase in listOf(ArtistBatchPhase.CANCELLED,ArtistBatchPhase.CONTEXT_CHANGED,ArtistBatchPhase.FAILED)) {
            val previous=ArtistBatchState(phase,listOf(ArtistBatchRow(p.tasks.single().key,ArtistBatchRowStatus.NOT_EXECUTED)))
            assertNull(artistDownloadPage(p,a,previous,true));assertNull(artistDownloadPage(p,a,previous,false))
        }
    }
    @Test fun typedProfileRetryRespectsGrantAndCombinesRecoverableFields() {
        val p=plan(4);val a=audit(p)
        val reasons=listOf("PROFILE_PROVIDER_RETRYABLE","ARTWORK_PROVIDER_RETRYABLE","PROFILE_AND_ARTWORK_RETRYABLE","PROFILE_RESPONSE_REJECTED")
        val previous=ArtistBatchState(ArtistBatchPhase.FINISHED,p.tasks.mapIndexed{i,t->ArtistBatchRow(t.key,ArtistBatchRowStatus.PARTIAL,ArtistBatchCoverage(true,false,true,false),reasons[i])})
        assertEquals(listOf(p.tasks[0],p.tasks[2]),artistDownloadPage(p,a,previous,true,grants=ArtistBatchDownloadGrants(true,false))!!.plan.tasks)
        assertEquals(listOf(p.tasks[1],p.tasks[2]),artistDownloadPage(p,a,previous,true,grants=ArtistBatchDownloadGrants(false,true))!!.plan.tasks)
    }
    @Test fun uncertainMutationRequiresNewAuditEvenWithCompleteCoverage() {
        val p=plan(2);val a=audit(p)
        for(reason in listOf("PROFILE_COMMIT_UNCERTAIN","ARTWORK_OPERATION_FAILED","ARTWORK_READBACK_UNVERIFIED")) {
            val previous=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(p.tasks[0].key,ArtistBatchRowStatus.PARTIAL,ArtistBatchCoverage(true,true,true,true),reason)))
            assertNull(artistDownloadPage(p,a,previous));assertNull(artistDownloadPage(p,a,previous,true))
        }
    }

}
