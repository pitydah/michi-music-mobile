package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.mobile.artist.artwork.*

class ArtistBatchAuditReadbackTest {
    private val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val other = "0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private val dest = ArtistContextDestination("phone", setOf(ArtistContextOccurrence("a","t1"),ArtistContextOccurrence("b","t2")))
    private val receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(ArtistContextSnapshot("root",1,2,3,"A"),listOf(dest)),dest,"A")
    private val saved = PersistedArtistProfile(ArtistExternalProfile(mbid,"A",biography="Bio"),false,"association")
    private fun photo(slot: ArtworkSlot) = ArtistArtworkSelection(slot,"sha256:${"a".repeat(64)}",mbid,"/private/img",ArtworkFocus(),true,1)
    private open class Store(val read: suspend (List<String>)->PersistedArtistProfile?) : ArtistEnrichmentSelectionStore {
        override suspend fun load(libraryId: String,credit: String,albumIds: List<String>) = read(albumIds)
        override suspend fun save(libraryId: String,credit: String,albumIds: List<String>,profile: ArtistExternalProfile) = error("write prohibited")
        override suspend fun clear(libraryId: String,credit: String,albumIds: List<String>) = error("write prohibited")
    }
    private class Art(val read: suspend (ArtistIdentityAnchor)->List<ArtistArtworkSelection>) : ArtistArtworkStore {
        override suspend fun load(anchor: ArtistIdentityAnchor) = read(anchor)
        override suspend fun loadAsset(assetId: String): ArtistArtworkSelection? = null
        override suspend fun save(anchor: ArtistIdentityAnchor,candidate: ArtistArtworkCandidate,slot: ArtworkSlot,downloaded: DownloadedArtwork,focus: ArtworkFocus,manuallyChosen: Boolean): ArtistArtworkSelection = error("write prohibited")
        override suspend fun updateFocus(anchor: ArtistIdentityAnchor,slot: ArtworkSlot,focus: ArtworkFocus): Boolean = error("write prohibited")
        override suspend fun clear(anchor: ArtistIdentityAnchor): Unit = error("write prohibited")
        override suspend fun counts() = 0 to 0
    }
    private suspend fun audit(store: Store = Store { saved }, art: Art = Art { ArtworkSlot.entries.map(::photo) }, verify: suspend (ArtistArtworkSelection)->ArtistArtworkSelection = {it}, guard: suspend ()->Unit = {}) = ArtistBatchAuditReadback(store,art,verify).execute(receipt,ArtistBatchMode.INTELLIGENT,guard)
    @Test fun completeRequiresAllFourFields() = runBlocking { assertEquals(ArtistBatchRowStatus.COMPLETE,audit().status) }
    @Test fun noProfileNoArtworkRead() = runBlocking { val r = audit(Store { null },Art { error("should not read") }); assertEquals(ArtistBatchRowStatus.REVIEW,r.status) }
    @Test fun explicitAggregateChoiceCannotHideDifferentAlbumIdentity() = runBlocking { val r = audit(Store { if(it==listOf("b")) saved.copy(profile=saved.profile.copy(mbid=other)) else saved }); assertEquals("MIXED_ALBUM_BINDINGS",r.reason); assertNull(r.coverage) }
    @Test fun sameMbidDifferentAssociationIsNotComplete() = runBlocking { assertEquals("MIXED_ALBUM_BINDINGS",audit(Store { if(it==listOf("b")) saved.copy(associationGroupKey="another") else saved }).reason) }
    @Test fun unboundAlbumCannotCountAsConfirmed() = runBlocking { assertEquals("INCOMPLETE_BINDING",audit(Store { saved.copy(needsConfirmation=true,unboundAlbumIds=listOf("a")) }).reason) }
    @Test fun corruptThumbDoesNotHideBiographyOrHero() = runBlocking { val r=audit(verify={if(it.slot==ArtworkSlot.ARTIST_THUMB) it.copy(status=ArtworkLoadStatus.CACHE_ERROR) else it}); assertEquals(ArtistBatchCoverage(true,true,false,true),r.coverage); assertEquals(ArtistBatchRowStatus.PARTIAL,r.status) }
    @Test fun forgedVerifierCannotSubstituteImage() = runBlocking { assertEquals(ArtistBatchRowStatus.FAILED,audit(verify={it.copy(assetId="forged")}).status) }
    @Test fun foreignPhotoRejected() = runBlocking { assertEquals("INCONSISTENT_ARTWORK",audit(art=Art { listOf(photo(ArtworkSlot.ARTIST_THUMB).copy(confirmedMbid=other)) }).reason) }
    @Test fun duplicateSlotRejected() = runBlocking { assertEquals("INCONSISTENT_ARTWORK",audit(art=Art { listOf(photo(ArtworkSlot.ARTIST_THUMB),photo(ArtworkSlot.ARTIST_THUMB)) }).reason) }
    @Test fun changedPhotoDuringReadRejected() = runBlocking { var n=0; val r=audit(art=Art { listOf(photo(ArtworkSlot.ARTIST_THUMB).copy(revision=(++n).toLong())) }); assertEquals("CACHE_CHANGED_DURING_READ",r.reason) }
    @Test fun changedAlbumDuringReadRejected() = runBlocking { var n=0; val r=audit(Store { if(it==listOf("b") && ++n>1) saved.copy(associationGroupKey="another") else saved }); assertEquals("IDENTITY_CHANGED_DURING_READ",r.reason) }
    @Test fun cancellationPropagates() = runBlocking { var cancelled=false; try { audit(guard={throw CancellationException("cancel")}) } catch(_:CancellationException) { cancelled=true }; assertTrue(cancelled) }
    @Test fun localErrorIsNotMissingIdentity() = runBlocking { assertEquals(ArtistBatchRowStatus.FAILED,audit(Store { error("room") }).status) }
    @Test fun incompletePersistedProfileDoesNotCountBio() = runBlocking { assertFalse(audit(Store { saved.copy(profilePersisted=false) }).coverage!!.biography) }
    private fun batchPlan() = ArtistBatchPlan(ArtistBatchStamp("root",1,2,3,"all"), listOf(
        ArtistBatchTask(ArtistBatchKey("A","phone"),receipt),
        ArtistBatchTask(ArtistBatchKey("Guest",null),null,ArtistDestinationBlock.PARTIAL_CREDIT)))
    @Test fun realCoordinatorAuditsOnlyOwnedDestination() = runBlocking {
        val plan = batchPlan(); val coordinator = ArtistForegroundBatch { 100L }
        val worker = ArtistBatchAuditReadback(Store { saved },Art { ArtworkSlot.entries.map(::photo) }) { it }
        val admitted = coordinator.run(plan,ArtistBatchConsent.explicit(plan,ArtistBatchMode.INTELLIGENT,true,100L)!!,
            {true},{plan.stamp},{true},worker)
        assertEquals(ArtistBatchAdmission.STARTED,admitted)
        assertEquals(listOf(ArtistBatchRowStatus.COMPLETE,ArtistBatchRowStatus.REVIEW),coordinator.state.value.rows.map { it.status })
        assertEquals(1,coordinator.state.value.auditTotals().identities)
    }
    @Test fun realCoordinatorRevocationDoesNotPublishCoverage() = runBlocking {
        val plan = batchPlan(); val coordinator = ArtistForegroundBatch { 100L }; var live = plan.stamp
        val worker = ArtistBatchAuditReadback(Store { live = live.copy(selection=4); saved },Art { error("should not read") }) { it }
        coordinator.run(plan,ArtistBatchConsent.explicit(plan,ArtistBatchMode.INTELLIGENT,true,100L)!!,
            {true},{live},{true},worker)
        assertEquals(ArtistBatchPhase.CONTEXT_CHANGED,coordinator.state.value.phase)
        assertEquals(0,coordinator.state.value.auditTotals().identities)
        assertEquals(2,coordinator.state.value.auditTotals().notExecuted)
    }
    @Test fun realCoordinatorKeepsReviewAndRetriesOnlyFailedContext() = runBlocking {
        val plan = batchPlan(); val coordinator = ArtistForegroundBatch { 100L }
        val broken = ArtistBatchAuditReadback(Store { error("local read") },Art { emptyList() }) { it }
        coordinator.run(plan,ArtistBatchConsent.explicit(plan,ArtistBatchMode.INTELLIGENT,true,100L)!!,
            {true},{plan.stamp},{true},broken)
        val prior = coordinator.state.value; val retry = artistAuditRetryPlan(plan,plan,prior)!!
        val repaired = ArtistBatchAuditReadback(Store { saved },Art { ArtworkSlot.entries.map(::photo) }) { it }
        coordinator.run(retry,ArtistBatchConsent.explicit(retry,ArtistBatchMode.INTELLIGENT,true,100L)!!,
            {true},{plan.stamp},{true},repaired)
        val merged = mergeArtistAuditRetry(prior,retry,coordinator.state.value)!!
        assertEquals(listOf(ArtistBatchRowStatus.COMPLETE,ArtistBatchRowStatus.REVIEW),merged.rows.map { it.status })
        assertEquals(2,merged.total)
    }
    @Test fun directBatchAuditRechecksBothSnapshotsAndAvoidsSingletonReads() = runBlocking {
        var aggregateReads=0;var directReads=0
        val store=object:Store({ ids -> assertEquals(listOf("a","b"),ids);aggregateReads++;saved }),ArtistBatchDirectReadStore {
            override suspend fun loadDirectBatchProfile(scope:ArtistProfileScope):PersistedArtistProfile? {directReads++;assertEquals(mbid,scope.expectedMbid);return saved}
        }
        assertEquals(ArtistBatchRowStatus.COMPLETE,audit(store).status);assertEquals(1,aggregateReads);assertEquals(3,directReads)
    }
    @Test fun directBatchAuditDoesNotPublishAfterBindingRevocation() = runBlocking {
        var directReads=0
        val store=object:Store({saved}),ArtistBatchDirectReadStore {
            override suspend fun loadDirectBatchProfile(scope:ArtistProfileScope):PersistedArtistProfile? = if(++directReads==1)saved else null
        }
        val result=audit(store);assertEquals("IDENTITY_CHANGED_DURING_READ",result.reason);assertNull(result.coverage)
    }
    @Test fun directBatchAuditRejectsBindingChangeDuringFinalArtworkRead() = runBlocking {
        var directReads=0
        val store=object:Store({saved}),ArtistBatchDirectReadStore {
            override suspend fun loadDirectBatchProfile(scope:ArtistProfileScope):PersistedArtistProfile? = if(++directReads<=2)saved else null
        }
        val result=audit(store);assertEquals("IDENTITY_CHANGED_DURING_READ",result.reason);assertNull(result.coverage)
    }
    @Test fun postDownloadReadbackUsesLocalAuditAndProtectsDamagedManualPhoto() = runBlocking {
        val full = batchPlan()
        val page = ArtistBatchDownloadPage(full.copy(tasks = full.tasks.take(1)), 1)
        val terminal = ArtistBatchState(ArtistBatchPhase.FINISHED, listOf(ArtistBatchRow(page.plan.tasks.single().key,
            ArtistBatchRowStatus.COMPLETE, ArtistBatchCoverage(true,true,true,true))))
        val local = ArtistBatchAuditReadback(Store { saved }, Art { ArtworkSlot.entries.map(::photo) }) {
            if (it.slot == ArtworkSlot.ARTIST_THUMB) it.copy(status = ArtworkLoadStatus.CACHE_ERROR) else it
        }
        val observation = requireNotNull(readArtistPostDownloadCoverage(full,page,terminal,{true},{true},
            { receipt, guard -> local.execute(receipt,ArtistBatchMode.INTELLIGENT,guard) }))
        assertEquals(ArtistBatchCoverage(true,true,false,true), observation.rows.single().coverage)
        assertTrue(terminal.rows.single().coverage!!.complete)
    }
    @Test fun postDownloadReadbackNeverReportsDeletedIdentityFromTerminalFlags() = runBlocking {
        val full = batchPlan()
        val page = ArtistBatchDownloadPage(full.copy(tasks = full.tasks.take(1)),1)
        val terminal = ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(page.plan.tasks.single().key,
            ArtistBatchRowStatus.COMPLETE,ArtistBatchCoverage(true,true,true,true))))
        val local = ArtistBatchAuditReadback(Store { null }, Art { error("should not read artwork") }) { it }
        val observed = requireNotNull(readArtistPostDownloadCoverage(full,page,terminal,{true},{true},
            { receipt, guard -> local.execute(receipt,ArtistBatchMode.INTELLIGENT,guard) }))
        assertEquals(ArtistBatchRowStatus.REVIEW, observed.rows.single().status)
        assertTrue(observed.requiresNewAudit); assertEquals(0,observed.totals.identities)
    }

}
