package org.michimusic.mobile.artist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.mobile.artist.artwork.*
import org.michimusic.data.artist.*

class ArtistBatchConfirmedWorkerRegressionTest {
    private val mbid="bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val other="0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private val dest=ArtistContextDestination("phone",setOf(ArtistContextOccurrence("a","t1")))
    private val receipt=ArtistDestinationReceipt(ArtistDestinationPlan.Ready(ArtistContextSnapshot("root",1,2,3,"A"),listOf(dest)),dest,"A")
    private val base=PersistedArtistProfile(ArtistExternalProfile(mbid,"A",biography="Bio"),false,"assoc")
    private fun photo(slot: ArtworkSlot, status: ArtworkLoadStatus=ArtworkLoadStatus.READY, manual: Boolean=false)=ArtistArtworkSelection(slot,"sha256:${"a".repeat(64)}",mbid,"/private/img",ArtworkFocus(),manual,1,status=status)
    private open class Store(var profile:PersistedArtistProfile?) : ArtistEnrichmentSelectionStore, ArtistBatchProfileCommitStore {
        var commits=0
        override suspend fun load(libraryId:String,credit:String,albumIds:List<String>)=profile
        override suspend fun save(libraryId:String,credit:String,albumIds:List<String>,profile:ArtistExternalProfile):Unit=error("legacy save prohibited")
        override suspend fun clear(libraryId:String,credit:String,albumIds:List<String>):Unit=error("clear prohibited")
        override suspend fun refreshConfirmedBatchProfile(libraryId:String,credit:String,albumIds:List<String>,expectedRootSource:String,expectedRootEpoch:Long,expected:PersistedArtistProfile,replacement:ArtistExternalProfile) {
            check(profile==expected);check(expectedRootSource=="root" && expectedRootEpoch==1L);commits++;profile=expected.copy(profile=replacement,stale=false,profilePersisted=true)
        }
    }
    private class Art(var rows:List<ArtistArtworkSelection>):ArtistArtworkStore {
        var reads=0
        var onRead:(()->Unit)?=null
        override suspend fun load(anchor:ArtistIdentityAnchor):List<ArtistArtworkSelection>{reads++;onRead?.invoke();return rows}
        override suspend fun loadAsset(assetId:String):ArtistArtworkSelection?=null
        override suspend fun save(anchor:ArtistIdentityAnchor,candidate:ArtistArtworkCandidate,slot:ArtworkSlot,downloaded:DownloadedArtwork,focus:ArtworkFocus,manuallyChosen:Boolean):ArtistArtworkSelection=error("write prohibited")
        override suspend fun updateFocus(anchor:ArtistIdentityAnchor,slot:ArtworkSlot,focus:ArtworkFocus):Boolean=error("write prohibited")
        override suspend fun clear(anchor:ArtistIdentityAnchor):Unit=error("write prohibited")
        override suspend fun counts()=0 to 0
    }
    private class Gateway(val fetch:suspend(String)->ArtistExternalProfile):ArtistEnrichmentGateway {
        override suspend fun findCandidates(localCredit:String):List<ArtistLookupCandidate> = error("identity search prohibited")
        override suspend fun confirmedProfile(mbid:String)=fetch(mbid)
        override suspend fun refreshProfile(mbid:String)=fetch(mbid)
    }
    private suspend fun execute(store:Store, art:Art, mode:ArtistBatchMode=ArtistBatchMode.INTELLIGENT,
        allowed:Boolean=false, force:Boolean=false, fetch:suspend(String)->ArtistExternalProfile={error("network prohibited")},
        resolve:ArtistBatchArtworkResolver=ArtistBatchArtworkResolver{_,_,_,_,_,_->error("download prohibited")})=
        ArtistBatchConfirmedWorker(store,Gateway(fetch),resolve,art,{it},{allowed},{allowed},{force},
            ArtistBatchLeaseFactory { object : ArtistBatchCommitLease { override fun restricted(purpose:ArtistBatchCommitPurpose,permission:()->Boolean)=this; override suspend fun <T> commit(block:suspend () -> T):T = block() } }).execute(receipt,mode,{})
    @Test fun directBindingRevokedBeforeFinalAssociationReadNeverPublishesCoverage() = runBlocking {
        var directReads = 0
        val store = object : Store(base), ArtistBatchDirectReadStore {
            override suspend fun loadDirectBatchProfile(scope: ArtistProfileScope): PersistedArtistProfile? =
                if (++directReads == 1) base else null
        }
        val art = Art(ArtworkSlot.entries.map { photo(it) })
        val result = execute(store, art)
        assertEquals(ArtistBatchRowStatus.REVIEW, result.status)
        assertEquals("IDENTITY_CHANGED_DURING_READ", result.reason)
        assertNull(result.coverage); assertEquals(0, art.reads); assertEquals(2, directReads)
    }
    @Test fun healthyCacheSkipsProvider()=runBlocking {val store=Store(base);val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}));assertEquals(ArtistBatchRowStatus.SKIPPED,result.status);assertEquals(0,store.commits)}
    @Test fun deniedForcedRefreshIsNotComplete()=runBlocking {val store=Store(base);val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),ArtistBatchMode.COMPLETE,force=true);assertEquals(ArtistBatchRowStatus.PARTIAL,result.status);assertEquals("WORK_NOT_AUTHORIZED",result.reason);assertEquals(0,store.commits)}
    @Test fun repairOnlyRequestsDamagedExistingSlotAndDoesNotRefetchBio()=runBlocking {
        val store=Store(base);val art=Art(listOf(photo(ArtworkSlot.ARTIST_THUMB,ArtworkLoadStatus.CACHE_ERROR)));var slots:Set<ArtworkSlot>?=null
        val result=execute(store,art,ArtistBatchMode.REPAIR,allowed=true,resolve=ArtistBatchArtworkResolver{_,albums,requested,repairOnly,guard,_->assertEquals(listOf("a"),albums);guard();assertTrue(repairOnly);slots=requested;art.rows=listOf(photo(ArtworkSlot.ARTIST_THUMB));ArtworkResolutionReport(ArtworkLoadStatus.PARTIAL,emptyList())})
        assertEquals(setOf(ArtworkSlot.ARTIST_THUMB),slots);assertEquals(ArtistBatchRowStatus.PARTIAL,result.status);assertEquals(0,store.commits);assertFalse(result.coverage!!.hero)
    }
    @Test fun partialProviderFailureSurvivesAdapterAndRequiresExplicitRetry()=runBlocking {
        val art=Art(listOf(photo(ArtworkSlot.ARTIST_THUMB)))
        val result=execute(Store(base),art,allowed=true,resolve=ArtistBatchArtworkResolver{_,_,slots,_,guard,_->
            guard();assertEquals(setOf(ArtworkSlot.ARTIST_HERO),slots)
            ArtworkResolutionReport(ArtworkLoadStatus.PARTIAL,emptyList(),slotIssues=mapOf(ArtworkSlot.ARTIST_HERO to ArtworkRecoveryIssue.PROVIDER_RETRYABLE))
        })
        assertEquals(ArtistBatchRowStatus.PARTIAL,result.status);assertEquals("ARTWORK_PROVIDER_RETRYABLE",result.reason)
        assertTrue(ArtistBatchRow(ArtistBatchKey("A","phone"),result.status,result.coverage,result.reason).retryableDownload())
    }
    @Test fun noMatchIsNotRetryableAndDoesNotInventCoverage()=runBlocking {
        val result=execute(Store(base),Art(emptyList()),allowed=true,resolve=ArtistBatchArtworkResolver{_,_,_,_,_,_->
            ArtworkResolutionReport(ArtworkLoadStatus.NO_IMAGE,emptyList())})
        assertEquals("ARTWORK_NO_MATCH",result.reason);assertFalse(result.coverage!!.thumb);assertFalse(result.coverage!!.hero)
        assertFalse(ArtistBatchRow(ArtistBatchKey("A","phone"),result.status,result.coverage,result.reason).retryableDownload())
    }
    @Test fun persistedRecoveryWinsOverEarlierProviderFailure()=runBlocking {
        val art=Art(listOf(photo(ArtworkSlot.ARTIST_THUMB)))
        val result=execute(Store(base),art,allowed=true,resolve=ArtistBatchArtworkResolver{_,_,_,_,_,_->
            art.rows=ArtworkSlot.entries.map{photo(it)}
            ArtworkResolutionReport(ArtworkLoadStatus.PARTIAL,emptyList(),slotIssues=mapOf(ArtworkSlot.ARTIST_HERO to ArtworkRecoveryIssue.PROVIDER_RETRYABLE))})
        assertEquals(ArtistBatchRowStatus.COMPLETE,result.status);assertNull(result.reason)
    }
    @Test fun newManualChoiceSuppressesRetryOfFailedSlot()=runBlocking {
        val art=Art(listOf(photo(ArtworkSlot.ARTIST_THUMB)))
        val result=execute(Store(base),art,allowed=true,resolve=ArtistBatchArtworkResolver{_,_,_,_,_,_->
            art.rows=art.rows+photo(ArtworkSlot.ARTIST_HERO,ArtworkLoadStatus.CACHE_ERROR,true)
            ArtworkResolutionReport(ArtworkLoadStatus.PARTIAL,emptyList(),slotIssues=mapOf(ArtworkSlot.ARTIST_HERO to ArtworkRecoveryIssue.DOWNLOAD_ERROR))})
        assertEquals("MISSING_OR_PROTECTED_FIELDS",result.reason);assertFalse(result.coverage!!.hero)
    }
    @Test fun foreignPhotoIsReviewNotMissingSlot()=runBlocking {val result=execute(Store(base),Art(listOf(photo(ArtworkSlot.ARTIST_THUMB).copy(confirmedMbid=other))),allowed=true);assertEquals("INCONSISTENT_ARTWORK",result.reason)}
    @Test fun changingSelectionDuringReadIsRejected()=runBlocking {val art=Art(listOf(photo(ArtworkSlot.ARTIST_THUMB)));art.onRead={if(art.reads==2)art.rows=art.rows.map{it.copy(revision=2)}};assertEquals("CACHE_CHANGED_DURING_READ",execute(Store(base),art).reason)}
    @Test fun fullRefreshUsesSpecificCommitAndReadback()=runBlocking {val store=Store(base);val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),ArtistBatchMode.COMPLETE,allowed=true,force=true,fetch={base.profile.copy(biography="Updated")});assertEquals(1,store.commits);assertEquals("Updated",store.profile!!.profile.biography);assertEquals(ArtistBatchRowStatus.COMPLETE,result.status)}
    @Test fun wrongMbidCannotCommit()=runBlocking {val store=Store(base.copy(stale=true));val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),allowed=true,fetch={base.profile.copy(mbid=other)});assertEquals(0,store.commits);assertEquals(ArtistBatchRowStatus.PARTIAL,result.status)}
    @Test fun missingLeasePreventsAllProviderWork()=runBlocking {
        val store=Store(base.copy(stale=true));val art=Art(emptyList())
        val worker=ArtistBatchConfirmedWorker(store,Gateway{error("network prohibited")},
            ArtistBatchArtworkResolver{_,_,_,_,_,_->error("download prohibited")},art,{it},{true},{true})
        val result=worker.execute(receipt,ArtistBatchMode.INTELLIGENT,{})
        assertEquals("CATALOGUE_LEASE_UNAVAILABLE",result.reason);assertEquals(0,store.commits)
    }
    @Test fun downloadAdmissionDefaultsClosedThenRunsOnlyWithExplicitGrant()=runBlocking {
        val stamp=ArtistBatchStamp("root",1,2,3,"all")
        val plan=ArtistBatchPlan(stamp,listOf(ArtistBatchTask(ArtistBatchKey("A","phone"),receipt)))
        val audit=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(plan.tasks.single().key,
            ArtistBatchRowStatus.PARTIAL,ArtistBatchCoverage(true,false,true,true),"MISSING_LOCAL_FIELDS")))
        val page=artistDownloadPage(plan,audit,ArtistBatchState())!!
        val consent=ArtistBatchDownloadConsent.explicit(page,ArtistBatchMode.INTELLIGENT,ArtistBatchDownloadGrants(true,false),true,10)!!
        val store=Store(base.copy(stale=true));val art=Art(ArtworkSlot.entries.map{photo(it)});var calls=0;var leases=0
        val gateway=Gateway{calls++;base.profile.copy(biography="Updated")}
        val factory=ArtistBatchLeaseFactory { object:ArtistBatchCommitLease { override fun restricted(purpose:ArtistBatchCommitPurpose,permission:()->Boolean)=this; override suspend fun <T> commit(block:suspend () -> T):T {leases++;return block()} } }
        val batch=ArtistForegroundBatch{10L}
        suspend fun run(enabled:Boolean)=runArtistBatchDownload(batch,plan,audit,ArtistBatchState(),page,false,consent,{10L},
            {true},{stamp},{true},store,gateway,ArtistBatchArtworkResolver{_,_,_,_,_,_->error("artwork denied")},art,{it},factory,{true},{true},{enabled})
        assertEquals(ArtistBatchAdmission.REJECTED,run(false));assertEquals(0,calls)
        assertEquals(ArtistBatchAdmission.STARTED,run(true));assertEquals(1,calls);assertEquals(1,leases);assertEquals(1,store.commits)
        assertEquals(ArtistBatchRowStatus.COMPLETE,batch.state.value.rows.single().status)
        assertEquals(ArtistBatchAdmission.REJECTED,run(true));assertEquals(1,calls)
    }
    @Test fun intelligentPageReusesPublicResponseButCommitsEachOwnerSeparately()=runBlocking {
        val stamp=ArtistBatchStamp("root",1,2,3,"all")
        val second=dest.copy(libraryId="remote")
        val owners=receipt.plan.copy(destinations=listOf(dest,second))
        val plan=ArtistBatchPlan(stamp,listOf(dest,second).map{d->ArtistBatchTask(ArtistBatchKey("A",d.libraryId),ArtistDestinationReceipt(owners,d,"A"))})
        val audit=ArtistBatchState(ArtistBatchPhase.FINISHED,plan.tasks.map{ArtistBatchRow(it.key,ArtistBatchRowStatus.PARTIAL,ArtistBatchCoverage(true,false,true,true),"MISSING_LOCAL_FIELDS")})
        val page=artistDownloadPage(plan,audit,ArtistBatchState())!!
        val consent=ArtistBatchDownloadConsent.explicit(page,ArtistBatchMode.INTELLIGENT,ArtistBatchDownloadGrants(true,false),true,10)!!
        val profiles=mutableMapOf("phone" to base.copy(stale=true),"remote" to base.copy(stale=true,associationGroupKey="remote-assoc"))
        val commits=mutableListOf<String>();val leases=mutableListOf<String>();var calls=0
        val store=object:ArtistEnrichmentSelectionStore,ArtistBatchProfileCommitStore {
            override suspend fun load(libraryId:String,credit:String,albumIds:List<String>)=profiles[libraryId]
            override suspend fun save(libraryId:String,credit:String,albumIds:List<String>,profile:ArtistExternalProfile):Unit=error("legacy save prohibited")
            override suspend fun clear(libraryId:String,credit:String,albumIds:List<String>):Unit=error("clear prohibited")
            override suspend fun refreshConfirmedBatchProfile(libraryId:String,credit:String,albumIds:List<String>,expectedRootSource:String,expectedRootEpoch:Long,expected:PersistedArtistProfile,replacement:ArtistExternalProfile) {
                check(profiles[libraryId]==expected);commits+=libraryId;profiles[libraryId]=expected.copy(profile=replacement,stale=false)
            }
        }
        val factory=ArtistBatchLeaseFactory { r -> leases+=r.destination.libraryId;object:ArtistBatchCommitLease {override fun restricted(purpose:ArtistBatchCommitPurpose,permission:()->Boolean)=this;override suspend fun <T> commit(block:suspend ()->T):T=block()} }
        val batch=ArtistForegroundBatch{10L}
        val result=runArtistBatchDownload(batch,plan,audit,ArtistBatchState(),page,false,consent,{10L},{true},{stamp},{true},store,
            Gateway{calls++;base.profile.copy(biography="Updated")},ArtistBatchArtworkResolver{_,_,_,_,_,_->error("artwork denied")},
            Art(ArtworkSlot.entries.map{photo(it)}),{it},factory,{true},{true},{true})
        assertEquals(ArtistBatchAdmission.STARTED,result);assertEquals(1,calls);assertEquals(listOf("phone","remote"),leases);assertEquals(leases,commits)
        assertEquals("remote-assoc",profiles.getValue("remote").associationGroupKey);assertTrue(batch.state.value.rows.all{it.status==ArtistBatchRowStatus.COMPLETE})
    }
    @Test fun transientOptionalFailureRetainsPersistedProfile()=runBlocking {
        val store=Store(base.copy(stale=true)); val before=store.profile
        val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),allowed=true,
            fetch={base.profile.copy(biography=null,biographyOutcome=ArtistMetadataOutcome.TIMEOUT)})
        assertEquals(0,store.commits); assertEquals(before,store.profile)
        assertEquals(ArtistBatchRowStatus.PARTIAL,result.status)
    }
    private inner class ExactStore : Store(base.copy(stale=true)), ArtistContextProfileCommitStore {
        var snapshot: ArtistContextProfileSnapshot? = ArtistContextProfileSnapshot(requireNotNull(profile),
            ArtistEnrichmentRecord("phone","a","assoc",mbid,"old",1,100,"musicbrainz-manual-selection",
                null,null,null,null,null),
            DurableArtistAssociationRecord("phone","a","assoc","assoc",1,1),
            listOf(ArtistAlbumCreditBindingRecord("phone","a","a","assoc","EXPLICIT",1)),emptyList())
        var exactCommits=0
        var legacyAttempts=0
        var corruptReadback=false
        override suspend fun readContextProfile(scope: ArtistProfileScope): ArtistContextProfileSnapshot? = snapshot
        override suspend fun commitContextProfile(scope: ArtistProfileScope, root: String, epoch: Long,
            expected: ArtistContextProfileSnapshot, replacement: ArtistExternalProfile): ArtistContextProfileSnapshot = error("wrong authority")
        override suspend fun commitBatchProfileSnapshot(scope: ArtistProfileScope, root: String, epoch: Long,
            expected: ArtistContextProfileSnapshot, replacement: ArtistExternalProfile): ArtistContextProfileSnapshot {
            check(snapshot==expected && root=="root" && epoch==1L)
            exactCommits++
            val next=expected.copy(saved=expected.saved.copy(profile=replacement,stale=artistProfileReplacementPartial(replacement),profilePersisted=true),
                identity=expected.identity.copy(profileJson="new",savedAtMs=2,staleAfterMs=if (artistProfileReplacementPartial(replacement)) minOf(expected.identity.staleAfterMs,2L) else expected.identity.staleAfterMs))
            profile=next.saved
            snapshot=if(corruptReadback) next.copy(identity=next.identity.copy(savedAtMs=3)) else next
            return next
        }
        override suspend fun refreshConfirmedBatchProfile(libraryId:String,credit:String,albumIds:List<String>,
            expectedRootSource:String,expectedRootEpoch:Long,expected:PersistedArtistProfile,replacement:ArtistExternalProfile) {
            legacyAttempts++; error("legacy fallback prohibited")
        }
    }
    @Test fun exactBatchCasUsedInsteadOfLegacyPath()=runBlocking {
        val store=ExactStore()
        val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),allowed=true,fetch={base.profile.copy(biography="Updated")})
        assertEquals(1,store.exactCommits);assertEquals(0,store.legacyAttempts);assertEquals(ArtistBatchRowStatus.COMPLETE,result.status)
    }
    @Test fun exactBatchCasRejectsSameProfileNewVersion()=runBlocking {
        val store=ExactStore(); var downloads=0
        val result=execute(store,Art(listOf(photo(ArtworkSlot.ARTIST_THUMB))),allowed=true,fetch={
            store.snapshot=store.snapshot!!.let{it.copy(identity=it.identity.copy(savedAtMs=9))};base.profile.copy(biography="Updated")
        },resolve=ArtistBatchArtworkResolver{_,_,_,_,_,_->downloads++;error("must not download")})
        assertEquals(0,store.exactCommits);assertEquals(0,store.legacyAttempts);assertEquals(0,downloads)
        assertEquals(ArtistBatchRowStatus.PARTIAL,result.status)
    }
    @Test fun absentExactSnapshotPreventsProviderCall()=runBlocking {
        val store=ExactStore(); store.snapshot=null; var calls=0
        val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),allowed=true,fetch={calls++;base.profile})
        assertEquals(0,calls);assertEquals(0,store.legacyAttempts);assertEquals(ArtistBatchRowStatus.REVIEW,result.status)
    }
    @Test fun uncertainExactReadbackPreventsFurtherArtworkWrites()=runBlocking {
        val store=ExactStore();store.corruptReadback=true;var downloads=0
        val result=execute(store,Art(listOf(photo(ArtworkSlot.ARTIST_THUMB))),allowed=true,fetch={base.profile.copy(biography="Updated")},
            resolve=ArtistBatchArtworkResolver{_,_,_,_,_,_->downloads++;error("must not download")})
        assertEquals(1,store.exactCommits);assertEquals(0,downloads);assertEquals(0,store.legacyAttempts)
        assertEquals(ArtistBatchRowStatus.PARTIAL,result.status)
    }
    @Test fun freshKnownAbsenceDoesNotRepeatProvider()=runBlocking {
        val store=Store(base.copy(profile=base.profile.copy(biography=null,biographyOutcome=ArtistMetadataOutcome.NO_TEXT)))
        var calls=0
        val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),allowed=true,fetch={calls++;base.profile})
        assertEquals(0,calls);assertEquals(0,store.commits);assertEquals("PROFILE_NO_BIOGRAPHY",result.reason)
        assertFalse(result.coverage!!.biography)
    }
    @Test fun staleKnownAbsenceCanBeUpdated()=runBlocking {
        val store=Store(base.copy(stale=true,profile=base.profile.copy(biography=null,biographyOutcome=ArtistMetadataOutcome.NO_TEXT)))
        val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),allowed=true,fetch={base.profile})
        assertEquals(1,store.commits);assertEquals(ArtistBatchRowStatus.COMPLETE,result.status)
    }
    @Test fun repairRecognizesPersistedTransientStage()=runBlocking {
        val store=Store(base.copy(profile=base.profile.copy(portraitOutcome=ArtistMetadataOutcome.TIMEOUT)))
        var calls=0
        val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),ArtistBatchMode.REPAIR,allowed=true,fetch={calls++;base.profile})
        assertEquals(1,calls);assertEquals(1,store.commits);assertEquals(ArtistBatchRowStatus.COMPLETE,result.status)
    }
    @Test fun profileFailureHasSpecificRetryReason()=runBlocking {
        val store=Store(base.copy(stale=true))
        val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),allowed=true,fetch={throw java.io.IOException("offline")})
        assertEquals("PROFILE_PROVIDER_RETRYABLE",result.reason);assertEquals(0,store.commits)
    }
    @Test fun rejectedIdentityIsNotAProviderRetry()=runBlocking {
        val store=Store(base.copy(stale=true))
        val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),allowed=true,fetch={base.profile.copy(mbid=other)})
        assertEquals("PROFILE_RESPONSE_REJECTED",result.reason);assertEquals(0,store.commits)
    }
    @Test fun uncertainCommitIsNotRetryable()=runBlocking {
        val store=ExactStore();store.corruptReadback=true
        val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),allowed=true,fetch={base.profile.copy(biography="Updated")})
        assertEquals("PROFILE_COMMIT_UNCERTAIN",result.reason)
        assertFalse(ArtistBatchRow(ArtistBatchKey("A","phone"),result.status,result.coverage,result.reason).retryableDownload())
    }
    @Test fun artworkOnlyRetryDoesNotFetchStaleProfile()=runBlocking {
        val store=Store(base.copy(stale=true));val art=Art(listOf(photo(ArtworkSlot.ARTIST_THUMB)));var calls=0;var photos=0
        val worker=ArtistBatchConfirmedWorker(store,Gateway{calls++;base.profile},
            ArtistBatchArtworkResolver{_,_,slots,_,guard,_->guard();photos++;assertEquals(setOf(ArtworkSlot.ARTIST_HERO),slots);art.rows=ArtworkSlot.entries.map{photo(it)};ArtworkResolutionReport(ArtworkLoadStatus.READY,emptyList())},
            art,{it},{true},{true},{false},ArtistBatchLeaseFactory{object:ArtistBatchCommitLease{
                override fun restricted(purpose:ArtistBatchCommitPurpose,permission:()->Boolean)=this
                override suspend fun <T> commit(block:suspend()->T):T=block()
            }},retryFields={ArtistBatchRetryFields(false,true)})
        val result=worker.execute(receipt,ArtistBatchMode.INTELLIGENT,{})
        assertEquals(0,calls);assertEquals(1,photos);assertEquals(0,store.commits);assertEquals(ArtistBatchRowStatus.PARTIAL,result.status)
    }
    @Test fun profileOnlyRetryDoesNotDownloadMissingPhoto()=runBlocking {
        val store=Store(base.copy(stale=true));val art=Art(listOf(photo(ArtworkSlot.ARTIST_THUMB)));var photos=0
        val worker=ArtistBatchConfirmedWorker(store,Gateway{base.profile},
            ArtistBatchArtworkResolver{_,_,_,_,_,_->photos++;error("not requested")},art,{it},{true},{true},{false},
            ArtistBatchLeaseFactory{object:ArtistBatchCommitLease{
                override fun restricted(purpose:ArtistBatchCommitPurpose,permission:()->Boolean)=this
                override suspend fun <T> commit(block:suspend()->T):T=block()
            }},retryFields={ArtistBatchRetryFields(true,false)})
        val result=worker.execute(receipt,ArtistBatchMode.INTELLIGENT,{})
        assertEquals(1,store.commits);assertEquals(0,photos);assertFalse(result.coverage!!.hero)
    }

    @Test fun partialBatchPersistsVerifiedBiographyButRetainsRetry()=runBlocking {
        val store=ExactStore()
        val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),allowed=true,fetch={base.profile.copy(
            biography="New verified",biographySourceUrl="https://en.wikipedia.org/wiki/Artist",
            biographyOutcome=ArtistMetadataOutcome.SUCCESS,portraitOutcome=ArtistMetadataOutcome.TIMEOUT)})
        assertEquals(1,store.exactCommits);assertEquals(0,store.legacyAttempts)
        assertEquals("New verified",store.profile!!.profile.biography);assertTrue(store.profile!!.stale)
        assertEquals("PROFILE_PROVIDER_RETRYABLE",result.reason)
        assertEquals(ArtistBatchRowStatus.PARTIAL,result.status)
    }
    @Test fun partialBatchDoesNotUseLegacyProjectionCommit()=runBlocking {
        val store=Store(base.copy(stale=true))
        val result=execute(store,Art(ArtworkSlot.entries.map{photo(it)}),allowed=true,fetch={base.profile.copy(
            biography="New verified",biographySourceUrl="https://en.wikipedia.org/wiki/Artist",
            biographyOutcome=ArtistMetadataOutcome.SUCCESS,portraitOutcome=ArtistMetadataOutcome.TIMEOUT)})
        assertEquals(0,store.commits);assertEquals(base.profile,store.profile!!.profile)
        assertEquals("PROFILE_PROVIDER_RETRYABLE",result.reason)
    }

}
