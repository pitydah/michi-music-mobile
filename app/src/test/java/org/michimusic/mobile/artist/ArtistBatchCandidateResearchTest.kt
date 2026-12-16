package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.mobile.artist.artwork.*

class ArtistBatchCandidateResearchTest {
    private val stamp = ArtistBatchStamp("root", 3, 5, 7, "all")
    private val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val candidate = ArtistLookupCandidate(mbid, "A", "group", "Group", "Chile")
    private fun task(credit: String, library: String): ArtistBatchTask {
        val dest = ArtistContextDestination(library, setOf(ArtistContextOccurrence("album-$credit", "track-$credit")))
        val receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(ArtistContextSnapshot(stamp.root, stamp.epoch, stamp.revision, stamp.selection, credit), listOf(dest)), dest, credit)
        return ArtistBatchTask(ArtistBatchKey(credit, library), receipt)
    }
    private fun plan(vararg tasks: ArtistBatchTask) = ArtistBatchPlan(stamp, tasks.toList())
    private fun audit(plan: ArtistBatchPlan) = ArtistBatchState(ArtistBatchPhase.FINISHED,
        plan.tasks.map { ArtistBatchRow(it.key, ArtistBatchRowStatus.REVIEW, reason = "IDENTITY_NOT_CONFIRMED") })
    private fun page(plan: ArtistBatchPlan) = requireNotNull(artistResearchPage(plan, audit(plan), ArtistBatchState()))
    private fun consent(page: ArtistBatchResearchPage) = requireNotNull(ArtistBatchResearchConsent.explicit(page, true, 100L))
    private class Store(val read: suspend (List<String>) -> PersistedArtistProfile?) : ArtistEnrichmentSelectionStore {
        override suspend fun load(libraryId: String, credit: String, albumIds: List<String>) = read(albumIds)
        override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile): Unit = error("write prohibited")
        override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>): Unit = error("write prohibited")
    }
    private val saved = PersistedArtistProfile(ArtistExternalProfile(mbid, "A"), false, "association")
    @Test fun conflictingDuplicateCandidateIsRejected() {
        assertNull(validatedArtistResearchCandidates(listOf(candidate, candidate.copy(name = "Other"))))
        assertEquals(listOf(candidate), validatedArtistResearchCandidates(listOf(candidate, candidate)))
    }
    @Test fun revokedNetworkNeverResumesWithinPage() {
        var allowed = true
        val guard = ArtistResearchNetworkGuard { allowed }
        assertTrue(guard.current()); allowed = false; assertFalse(guard.current())
        allowed = true; assertFalse(guard.current())
    }
    @Test fun noNetworkAtAdmissionMakesNoRequest() = runBlocking {
        val pg = page(plan(task("A", "phone")))
        val coordinator = ArtistForegroundBatch { 100L }
        val admission = runArtistBatchResearch(coordinator, pg, consent(pg), { 100L }, { true },
            { stamp }, { true }, Store { null }, { error("network prohibited") }, { true }, { false })
        assertEquals(ArtistBatchAdmission.REJECTED, admission)
        assertEquals(ArtistBatchPhase.IDLE, coordinator.state.value.phase)
    }
    @Test fun connectionLostDuringLookupDiscardsResultAndStopsFurtherRequests() = runBlocking {
        val pg = page(plan(task("A", "phone"), task("B", "phone")))
        val coordinator = ArtistForegroundBatch { 100L }
        var calls = 0; var allowed = true
        val admission = runArtistBatchResearch(coordinator, pg, consent(pg), { 100L }, { true },
            { stamp }, { true }, Store { null }, { calls++; allowed = false; listOf(candidate) }, { true }, { allowed })
        assertEquals(ArtistBatchAdmission.STARTED, admission)
        assertEquals(1, calls)
        assertTrue(coordinator.state.value.rows.all { it.candidates == null && it.reason == "RESEARCH_NETWORK_UNAVAILABLE" })
    }
    @Test fun noAuditNoResearch() { val p = plan(task("A", "phone")); assertNull(artistResearchPage(p, ArtistBatchState(), ArtistBatchState())) }
    @Test fun noConflictOrUnownedResearch() {
        val p = plan(task("A", "phone"), task("B", "phone"), ArtistBatchTask(ArtistBatchKey("Guest", null), null, ArtistDestinationBlock.PARTIAL_CREDIT))
        val rows = audit(p).rows.mapIndexed { i,r -> if(i==0) r.copy(reason="AMBIGUOUS_ASSOCIATION") else r }
        val next = artistResearchPage(p, ArtistBatchState(ArtistBatchPhase.FINISHED,rows), ArtistBatchState())!!
        assertEquals(listOf(p.tasks[1]), next.plan.tasks)
    }
    @Test fun auditMustCoverWholePlanInOrder() {
        val p=plan(task("A","phone"),task("B","phone")); val a=audit(p)
        assertNull(artistResearchPage(p,a.copy(rows=a.rows.reversed()),ArtistBatchState()))
        assertNull(artistResearchPage(p,a.copy(phase=ArtistBatchPhase.CANCELLED),ArtistBatchState()))
    }
    @Test fun boundedPageNeverSilentlyDropsRemainder() {
        val p=plan(*(1..65).map{task("A$it","phone")}.toTypedArray()); val a=audit(p); val next=page(p)
        assertEquals(32,next.plan.tasks.size); assertEquals(65,next.remaining)
        val first=ArtistBatchState(ArtistBatchPhase.FINISHED,next.plan.tasks.map{ArtistBatchRow(it.key,ArtistBatchRowStatus.REVIEW,reason="RESEARCH_NO_CANDIDATES")})
        val second=artistResearchPage(p,a,first)!!; assertEquals(33,second.remaining); assertEquals(32,second.plan.tasks.size)
        assertTrue(second.plan.tasks.none{ it in next.plan.tasks })
    }
    @Test fun mergeKeepsOriginalOrderAndRejectsReplacingSuccess() {
        val p=plan(task("A","phone"),task("B","phone")); val a=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(p.tasks[0].key,ArtistBatchRowStatus.REVIEW,reason="RESEARCH_CANDIDATES")))
        val second=p.copy(tasks=listOf(p.tasks[1]));val b=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(p.tasks[1].key,ArtistBatchRowStatus.REVIEW,reason="RESEARCH_NO_CANDIDATES")))
        assertEquals(p.tasks.map{it.key},mergeArtistResearch(p,a,ArtistBatchResearchPage(second,1),b)!!.rows.map{it.key})
        assertNull(mergeArtistResearch(p,a,ArtistBatchResearchPage(p.copy(tasks=listOf(p.tasks[0])),1),a))
    }
    @Test fun retryOnlyFailedOrUnexecuted() {
        val p=plan(task("A","phone"),task("B","phone"),task("C","phone")); val previous=ArtistBatchState(ArtistBatchPhase.CANCELLED,listOf(ArtistBatchRow(p.tasks[0].key,ArtistBatchRowStatus.REVIEW),ArtistBatchRow(p.tasks[1].key,ArtistBatchRowStatus.FAILED),ArtistBatchRow(p.tasks[2].key,ArtistBatchRowStatus.NOT_EXECUTED)))
        assertEquals(p.tasks.drop(1),artistResearchRetry(p,audit(p),previous)!!.plan.tasks)
    }
    @Test fun consentIsExplicitAndSingleUse() { val p=page(plan(task("A","phone"))); assertNull(ArtistBatchResearchConsent.explicit(p,false,100)); val c=consent(p); assertTrue(c.consume(p,100)); assertFalse(c.consume(p,101)) }
    @Test fun consentExpiresAndCannotBeRebound() { val p=page(plan(task("A","phone"))); val c=consent(p); assertFalse(c.consume(p.copy(plan=p.plan.copy(stamp=stamp.copy(selection=8))),100)); assertFalse(c.consume(p,60100)) }
    private suspend fun run(p: ArtistBatchPlan, store: Store = Store{null}, search: suspend (String)->List<ArtistLookupCandidate> = {listOf(candidate)}, verify: suspend (ArtistDestinationReceipt)->Boolean = {true}, live: suspend ()->ArtistBatchStamp? = {stamp}): ArtistBatchState {
        val page=page(p);val coordinator=ArtistForegroundBatch{100L}
        val admission=runArtistBatchResearch(coordinator,page,consent(page),{100L},{true},live,{true},store,search,verify,{true})
        assertEquals(ArtistBatchAdmission.STARTED,admission);return coordinator.state.value
    }
    @Test fun sameCreditAcrossOwnersUsesOneLookupButSeparateFindings()=runBlocking {
        var calls=0; val r=run(plan(task("A","phone"),task("A","nas")),search={calls++;listOf(candidate,candidate)})
        assertEquals(1,calls);assertEquals(2,r.rows.size);assertTrue(r.rows.all{it.candidates?.candidates==listOf(candidate) && it.coverage==null && it.status==ArtistBatchRowStatus.REVIEW})
    }
    @Test fun differentLiteralCreditsAreNotCombined()=runBlocking {var calls=0;run(plan(task("A","phone"),task("a","phone")),search={calls++;listOf(candidate)});assertEquals(2,calls)}
    @Test fun alreadyConfirmedDoesNotCallNetwork()=runBlocking {val r=run(plan(task("A","phone")),store=Store{saved},search={error("network prohibited")});assertEquals("RESEARCH_IDENTITY_CHANGED",r.rows.single().reason)}
    @Test fun membershipRevokedBeforeNetworkDoesNotCallNetwork()=runBlocking {val r=run(plan(task("A","phone")),verify={false},search={error("network prohibited")});assertEquals("RESEARCH_MEMBERSHIP_CHANGED",r.rows.single().reason)}
    @Test fun associationAppearsDuringNetworkRejectsCandidate()=runBlocking {var found=false;val r=run(plan(task("A","phone")),store=Store{if(found)saved else null},search={found=true;listOf(candidate)});assertNull(r.rows.single().candidates);assertEquals("RESEARCH_IDENTITY_CHANGED",r.rows.single().reason)}
    @Test fun membershipChangedAfterNetworkRejectsCandidate()=runBlocking {var n=0;val r=run(plan(task("A","phone")),verify={++n==1});assertNull(r.rows.single().candidates);assertEquals("RESEARCH_MEMBERSHIP_CHANGED",r.rows.single().reason)}
    @Test fun globalEpochChangeSuppressesCandidatePublication()=runBlocking {var live=stamp;val r=run(plan(task("A","phone")),live={live},search={live=stamp.copy(selection=8);listOf(candidate)});assertEquals(ArtistBatchPhase.CONTEXT_CHANGED,r.phase);assertNull(r.rows.single().candidates)}
    @Test fun providerFailureSharedNotMistakenForEmpty()=runBlocking {var n=0;val r=run(plan(task("A","phone"),task("A","nas")),search={n++;error("HTTP failed")});assertEquals(1,n);assertTrue(r.rows.all{it.status==ArtistBatchRowStatus.FAILED && it.candidates==null})}
    @Test fun emptyResponseIsOnlyReviewNotConfirmedAbsence()=runBlocking {val r=run(plan(task("A","phone")),search={emptyList()});assertEquals("RESEARCH_NO_CANDIDATES",r.rows.single().reason);assertEquals(emptyList<ArtistLookupCandidate>(),r.rows.single().candidates!!.candidates)}
    @Test fun malformedOrOverLimitCandidatesFailClosed()=runBlocking {val p=plan(task("A","phone"));assertEquals(ArtistBatchRowStatus.FAILED,run(p,search={listOf(candidate.copy(mbid="bogus"))}).rows.single().status);assertEquals(ArtistBatchRowStatus.FAILED,run(p,search={List(6){candidate}}).rows.single().status)}
    @Test fun cancellationPropagatesAndLeavesNoCandidate()=runBlocking {val p=plan(task("A","phone"));val pg=page(p);val c=ArtistForegroundBatch{100L};var cancelled=false;try{runArtistBatchResearch(c,pg,consent(pg),{100L},{true},{stamp},{true},Store{null},{throw CancellationException("cancel")},{true},{true})}catch(_:CancellationException){cancelled=true};assertTrue(cancelled);assertEquals(ArtistBatchPhase.CANCELLED,c.state.value.phase);assertNull(c.state.value.rows.single().candidates)}
    @Test fun onlyRepairDamagedAutomaticSlot() {
        val thumb=ArtistArtworkSelection(ArtworkSlot.ARTIST_THUMB,"sha256:${"a".repeat(64)}",mbid,"/private/img",ArtworkFocus(),false,1, status=ArtworkLoadStatus.CACHE_ERROR)
        assertEquals(setOf(ArtworkSlot.ARTIST_THUMB),artistBatchRequestedSlots(ArtistBatchMode.REPAIR,mapOf(thumb.slot to thumb)))
        assertEquals(ArtworkSlot.entries.toSet(),artistBatchRequestedSlots(ArtistBatchMode.INTELLIGENT,mapOf(thumb.slot to thumb)))
        assertTrue(artistBatchRequestedSlots(ArtistBatchMode.REPAIR,mapOf(thumb.slot to thumb.copy(manuallyChosen=true))).isEmpty())
    }
    @Test fun healthyAndManualSlotsNeverRequested() {
        val thumb=ArtistArtworkSelection(ArtworkSlot.ARTIST_THUMB,"sha256:${"a".repeat(64)}",mbid,"/private/img",ArtworkFocus(),false,1)
        val hero=thumb.copy(slot=ArtworkSlot.ARTIST_HERO,status=ArtworkLoadStatus.CACHE_ERROR,manuallyChosen=true)
        for(mode in ArtistBatchMode.entries) assertTrue(artistBatchRequestedSlots(mode,mapOf(thumb.slot to thumb,hero.slot to hero)).isEmpty())
    }
    @Test fun fullForcedRefreshIsDistinctFromHealthyIntelligentAndRepair() {
        assertTrue(artistBatchWorkPolicy(ArtistBatchMode.COMPLETE,true,false,true,false,forceRefreshAuthorized=true).refreshProfile)
        assertFalse(artistBatchWorkPolicy(ArtistBatchMode.INTELLIGENT,true,false,true,false,forceRefreshAuthorized=true).refreshProfile)
        assertFalse(artistBatchWorkPolicy(ArtistBatchMode.REPAIR,true,false,false,false).refreshProfile)
    }
}
