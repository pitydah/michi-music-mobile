package org.michimusic.mobile.artist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArtistD32ContractsTest {
    private val stamp = ArtistBatchStamp("root", 1, 2, 3, "all")
    private val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val candidate = ArtistLookupCandidate(mbid, "Artist")
    private val a = ArtistContextDestination("phone", setOf(ArtistContextOccurrence("a", "t1")))
    private val b = ArtistContextDestination("nas", setOf(ArtistContextOccurrence("b", "t2")))
    private val snapshot = ArtistContextSnapshot("root", 1, 2, 3, "literal:Artist")
    private val graph = ArtistDestinationPlan.Ready(snapshot, listOf(b, a))
    private val receipt = ArtistDestinationReceipt(graph, a, "Artist")
    private fun task(dest: ArtistContextDestination, credit: String = "Artist", plan: ArtistDestinationPlan.Ready = graph) =
        ArtistBatchTask(ArtistBatchKey(credit, dest.libraryId), ArtistDestinationReceipt(plan, dest, credit))
    private val full = ArtistBatchPlan(stamp, listOf(task(a), task(b)))
    private val coverage = ArtistBatchCoverage(true, true, true, true)
    private val partial = ArtistBatchCoverage(true, false, false, false)
    private fun audit(plan: ArtistBatchPlan) = ArtistBatchState(ArtistBatchPhase.FINISHED,
        plan.tasks.map { ArtistBatchRow(it.key, ArtistBatchRowStatus.PARTIAL, partial, "MISSING_LOCAL_FIELDS") })
    private fun researchAudit(plan: ArtistBatchPlan) = ArtistBatchState(ArtistBatchPhase.FINISHED,
        plan.tasks.map { ArtistBatchRow(it.key, ArtistBatchRowStatus.REVIEW, reason = "IDENTITY_NOT_CONFIRMED") })
    private fun card(albums: List<String> = listOf("a", "b"), tracks: Int = 2) =
        ArtistBatchNavigationCard("entry", "Artist", listOf("Artist"), albums, tracks, null, false)
    @Test fun allSiblingOwnersMustBeStructurallyValid() {
        assertTrue(receipt.permits("phone", "Artist", listOf("a")))
        val broken = graph.copy(destinations = listOf(a, b.copy(libraryId = " SCOPE_ALL ")))
        assertFalse(receipt.copy(plan = broken).permits("phone", "Artist", listOf("a")))
        assertFalse(ArtistBatchPlan(stamp,listOf(task(a,plan=broken))).valid())
    }
    @Test fun duplicateSiblingAndSplitAlbumCannotGrantPermission() {
        assertFalse(graph.copy(destinations=listOf(a,a,b)).structurallyValid())
        assertFalse(graph.copy(destinations=listOf(a,b.copy(occurrences=setOf(ArtistContextOccurrence("a","t2"))))).structurallyValid())
        assertFalse(graph.copy(destinations=listOf(a,b.copy(occurrences=setOf(ArtistContextOccurrence("b","t1"))))).structurallyValid())
        assertTrue(graph.copy(destinations=listOf(a,b.copy(occurrences=a.occurrences))).structurallyValid())
    }
    @Test fun invalidEpochAndOneScopeWithForeignOwnerRefused() {
        assertFalse(graph.copy(snapshot=snapshot.copy(scopeGeneration=-1)).structurallyValid())
        assertFalse(full.copy(stamp=stamp.copy(scope="one:phone")).valid())
        val observed = snapshot.copy(rootEpoch=-1)
        assertEquals(ArtistContextResolution.Incomplete, ArtistContextResolver.resolve(observed, observed,
            a.occurrences, setOf("phone"), listOf(ArtistContextLibraryRead("phone",observed,a.occurrences)),ArtistContextReadState.READY))
    }
    @Test fun disjointOwnersOpenOnlyWholeAggregateLiteralCard() {
        assertEquals("entry",artistBatchResultEntryKey(receipt,graph,"all",listOf(card())))
        assertNull(artistBatchResultEntryKey(receipt,graph,"all",listOf(card(listOf("a"),1))))
        assertNull(artistBatchResultEntryKey(receipt,graph,"all",listOf(card().copy(partitioned=true))))
        assertNull(artistBatchResultEntryKey(receipt,graph,"all",listOf(card().copy(mergedCredits=listOf("Artist","artist")))))
        assertNull(artistBatchResultEntryKey(receipt,graph,"all",listOf(card(),card().copy(entryKey="other"))))
    }
    @Test fun staleOwnerGraphAndWrongScopeNeverNavigate() {
        assertNull(artistBatchResultEntryKey(receipt,graph.copy(snapshot=snapshot.copy(scopeGeneration=4)),"all",listOf(card())))
        assertNull(artistBatchResultEntryKey(receipt,graph,"one:phone",listOf(card(listOf("a"),1).copy(libraryId="phone"))))
        val single=graph.copy(destinations=listOf(a)); val own=receipt.copy(plan=single)
        assertEquals("entry",artistBatchResultEntryKey(own,single,"one:phone",listOf(card(listOf("a"),1).copy(libraryId="phone"))))
    }
    @Test fun terminalResearchCannotContainActiveOrMalformedFinding() {
        val page = ArtistBatchResearchPage(full.copy(tasks=listOf(full.tasks.first())),1)
        val row = ArtistBatchRow(page.plan.tasks.first().key, ArtistBatchRowStatus.ACTIVE)
        assertNull(mergeArtistResearch(full,ArtistBatchState(),page,ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(row))))
        assertNotNull(mergeArtistResearch(full,ArtistBatchState(),page,ArtistBatchState(ArtistBatchPhase.RUNNING,listOf(row))))
        val finding=row.copy(status=ArtistBatchRowStatus.REVIEW,reason="RESEARCH_CANDIDATES",candidates=ArtistBatchCandidateFinding(listOf(candidate,candidate.copy(name="Other"))))
        assertNull(mergeArtistResearch(full,ArtistBatchState(),page,ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(finding))))
        assertNull(mergeArtistResearch(full,ArtistBatchState(),page,ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(finding.copy(candidates=ArtistBatchCandidateFinding(emptyList()))))))
    }
    @Test fun downloadTerminalCannotPublishUnverifiedIdentity() {
        val page=ArtistBatchDownloadPage(full.copy(tasks=listOf(full.tasks.first())),1)
        val row=ArtistBatchRow(page.plan.tasks.first().key,ArtistBatchRowStatus.PARTIAL,partial.copy(identity=false),"error")
        assertNull(mergeArtistDownload(full,ArtistBatchState(),page,ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(row))))
        assertNull(mergeArtistDownload(full,ArtistBatchState(),page,ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(row.copy(status=ArtistBatchRowStatus.ACTIVE,coverage=null)))))
        assertNotNull(mergeArtistDownload(full,ArtistBatchState(),page,ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(row.copy(coverage=coverage)))))
    }
    @Test fun liveCoverageReplacesOnlyIndependentlyObservedAttempt() {
        val old=audit(full);val attempt=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(full.tasks.first().key,ArtistBatchRowStatus.COMPLETE,coverage)))
        val without=artistLivePageRows(full,ArtistLivePageEvidence(old,attempt,null))!!
        assertNull(without.first().coverage);assertEquals(partial,without.last().coverage)
        val post=ArtistPostDownloadCoverage(listOf(ArtistBatchRow(full.tasks.first().key,ArtistBatchRowStatus.COMPLETE,coverage)))
        val after=artistLivePageRows(full,ArtistLivePageEvidence(old,attempt,post))!!
        assertEquals(coverage,after.first().coverage);assertEquals(partial,after.last().coverage)
        assertEquals(old,audit(full)) // display has no write/admission effects
    }
    @Test fun crossPageCoverageKeepsUnvisitedPagesUnknownAndRejectsDuplicateKeys() {
        val p1=full.copy(tasks=listOf(full.tasks.first()));val p2=full.copy(tasks=listOf(full.tasks.last()))
        val attempt=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(p1.tasks.first().key,ArtistBatchRowStatus.COMPLETE,coverage)))
        val p1Evidence=ArtistLivePageEvidence(audit(p1),attempt,ArtistPostDownloadCoverage(attempt.rows))
        val result=artistLiveCatalogueCoverage(listOf(p1,p2),mapOf(0 to p1Evidence))!!
        assertEquals(2,result.total);assertEquals(1,result.observed);assertEquals(1,result.unknown);assertEquals(1,result.complete)
        assertNull(artistLiveCatalogueCoverage(listOf(p1,p1),mapOf(0 to p1Evidence)))
        val both=artistLiveCatalogueCoverage(listOf(p1,p2),mapOf(0 to p1Evidence,1 to ArtistLivePageEvidence(audit(p2),ArtistBatchState(),null)))!!
        assertEquals(2,both.observed);assertEquals(1,both.complete)
    }
    @Test fun malformedReadbackCannotInventCoverage() {
        val post=ArtistPostDownloadCoverage(listOf(ArtistBatchRow(full.tasks.first().key,ArtistBatchRowStatus.COMPLETE,coverage)))
        assertNull(artistLivePageRows(full,ArtistLivePageEvidence(audit(full),ArtistBatchState(),post)))
    }
    private class DirectAbsent(private val reads: suspend () -> Boolean) : ArtistEnrichmentSelectionStore, ArtistResearchAbsenceStore {
        override suspend fun isResearchCreditUnconfirmed(libraryId:String,credit:String,albumIds:List<String>)=reads()
        override suspend fun load(libraryId:String,credit:String,albumIds:List<String>):PersistedArtistProfile?=error("legacy read forbidden")
        override suspend fun save(libraryId:String,credit:String,albumIds:List<String>,profile:ArtistExternalProfile):Unit=error("write forbidden")
        override suspend fun clear(libraryId:String,credit:String,albumIds:List<String>):Unit=error("write forbidden")
    }
    private suspend fun runResearch(p:ArtistBatchPlan,store:ArtistEnrichmentSelectionStore,search:suspend (String)->List<ArtistLookupCandidate>):ArtistBatchState {
        val page=artistResearchPage(p,researchAudit(p),ArtistBatchState())!!
        val consent=ArtistBatchResearchConsent.explicit(page,true,100L)!!
        val batch=ArtistForegroundBatch{100L}
        assertEquals(ArtistBatchAdmission.STARTED,runArtistBatchResearch(batch,page,consent,{100L},{true},{stamp},{true},store,search,{true},{true}))
        return batch.state.value
    }
    @Test fun capableAbsenceStoreUsesTwoReadsWithoutLegacyFallback()=runBlocking {
        var reads=0;var calls=0
        val p=full.copy(tasks=listOf(full.tasks.first()))
        val state=runResearch(p,DirectAbsent{reads++;true}){calls++;listOf(candidate)}
        assertEquals(2,reads);assertEquals(1,calls);assertEquals(listOf(candidate),state.rows.single().candidates?.candidates)
        val denied=runResearch(p,DirectAbsent{false}){error("provider forbidden")}
        assertEquals("RESEARCH_IDENTITY_CHANGED",denied.rows.single().reason)
    }
    @Test fun absenceLostDuringProviderDiscardsFinding()=runBlocking {
        var absent=true;val p=full.copy(tasks=listOf(full.tasks.first()))
        val state=runResearch(p,DirectAbsent{absent}){absent=false;listOf(candidate)}
        assertNull(state.rows.single().candidates);assertEquals("RESEARCH_IDENTITY_CHANGED",state.rows.single().reason)
    }
    @Test fun researchToNavigationNeverBecomesDownloadPermissionAndRevocationStopsDispatch()=runBlocking {
        val state=runResearch(full,DirectAbsent{true}){listOf(candidate)}
        assertTrue(state.rows.all { it.candidates != null && it.coverage == null })
        assertNull(artistDownloadPage(full,state,ArtistBatchState()))
        val key=artistBatchResultEntryKey(receipt,graph,"all",listOf(card()))
        assertEquals("entry",key)
        var live=true;var calls=0
        assertFalse(dispatchVerifiedArtistDestination({live},{live=false;true},{calls++;true}))
        assertEquals(0,calls)
    }
}
