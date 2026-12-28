package org.michimusic.mobile.artist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArtistIndividualCandidateReviewTest {
    private val mbid="bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val other="0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private val recording="11111111-1111-4111-8111-111111111111"
    private val release="22222222-2222-4222-8222-222222222222"
    private val stamp=ArtistBatchStamp("root",1,2,3,"all")
    private fun credit(name:String,owner:String="phone",n:Int=1):ArtistBatchCredit {
        val d=ArtistContextDestination(owner,(1..n).map { ArtistContextOccurrence("album-$name","track-$name-$it") }.toSet())
        return ArtistBatchCredit(name,ArtistDestinationPlan.Ready(ArtistContextSnapshot("root",1,2,3,"literal:$name"),listOf(d)))
    }
    private fun plan(vararg credits:ArtistBatchCredit)=(ArtistBatchPlanner.prepare(stamp,credits.toList()) as ArtistBatchPlanning.Ready).plan
    private fun audit(p:ArtistBatchPlan)=ArtistBatchState(ArtistBatchPhase.FINISHED,p.tasks.map{ArtistBatchRow(it.key,ArtistBatchRowStatus.REVIEW,reason="IDENTITY_NOT_CONFIRMED")})
    private fun finding(p:ArtistBatchPlan)=audit(p).rows.first().copy(reason="RESEARCH_CANDIDATES",candidates=ArtistBatchCandidateFinding(listOf(ArtistLookupCandidate(mbid,"Artist"),ArtistLookupCandidate(other,"Other"))))
    private fun request(p:ArtistBatchPlan=plan(credit("Artist")), catalogue:ArtistBatchPlanning=ArtistBatchPlanning.Ready(p),a:ArtistBatchState=audit(p),row:ArtistBatchRow=finding(p),id:String=mbid)=
        prepareArtistIndividualCandidate(catalogue,p,a,row,id)
    private fun report(r:ArtistIndividualCandidateRequest)=ArtistVariantTrackReport(r.mbid,r.expected.map{(occ,c)->ArtistVariantTrackReview(occ,c,ArtistVariantTrackStatus.CORROBORATED_FOR_REVIEW,claim=MusicBrainzCreditClaim(r.mbid,recording,release,VerifiedCreditRole.TRACK_ARTIST))},r.expected.size)
    private fun proposal():ArtistVariantConfirmationPlan {val r=request()!!;return prepareArtistIndividualConfirmation(r,report(r))!!}
    @Test fun oneAlbumOneTrackSupportedWithoutFabricatedVariant() {
        val r=request()!!;val p=prepareArtistIndividualConfirmation(r,report(r))!!
        assertEquals(ArtistIdentityReviewKind.SINGLE_CREDIT,p.kind);assertEquals(1,p.albumIds.size);assertEquals(1,p.claims.size);assertTrue(p.valid())
        assertFalse(p.copy(kind=ArtistIdentityReviewKind.CASE_VARIANTS).valid())
    }
    @Test fun onlyOfferedUniqueCandidateAccepted() {
        val p=plan(credit("Artist"));assertNull(request(p,id="00000000-0000-4000-8000-000000000000"));assertNotNull(request(p,id=other))
        val row=finding(p);assertNull(request(p,row=row.copy(candidates=ArtistBatchCandidateFinding(row.candidates!!.candidates+row.candidates.candidates.first()))))
    }
    @Test fun staleOrPreviouslyConfirmedAuditRejected() {
        val p=plan(credit("Artist"));val a=audit(p)
        assertNull(request(p,a=a.copy(phase=ArtistBatchPhase.RUNNING)))
        assertNull(request(p,a=a.copy(rows=a.rows.map{it.copy(status=ArtistBatchRowStatus.PARTIAL,coverage=ArtistBatchCoverage(true,false,false,false))})))
        assertNull(request(p,row=finding(p).copy(reason="RESEARCH_IDENTITY_CHANGED")))
        assertNull(request(p,row=finding(p).copy(key=ArtistBatchKey("Artist","other-owner"))))
    }
    @Test fun siblingCaseVariantRequiresA05EvenOnAnotherPage() {
        val p=plan(credit("Artist")); val sibling=plan(credit("ARTIST"))
        assertNull(request(p,ArtistBatchPlanning.Paged(listOf(p,sibling),2)))
        val foreign=plan(credit("ARTIST","other-owner"));assertNotNull(request(p,ArtistBatchPlanning.Paged(listOf(p,foreign),2)))
    }
    @Test fun unknownOwnerSiblingBlocksEvenIfOtherPage() {
        val p=plan(credit("Artist"));val unresolved=p.copy(tasks=listOf(ArtistBatchTask(ArtistBatchKey("ARTIST",null),null,ArtistDestinationBlock.NO_MEMBERSHIP)))
        assertNull(request(p,ArtistBatchPlanning.Paged(listOf(p,unresolved),2)))
    }
    @Test fun foreignPageOrDifferentGenerationNotAdmitted() {
        val p=plan(credit("Artist"));assertNull(request(p,ArtistBatchPlanning.Ready(plan(credit("Other")))))
        assertNull(request(p,ArtistBatchPlanning.Paged(listOf(p,p.copy(stamp=stamp.copy(epoch=2))),2)))
    }
    @Test fun unicodeAndMoreThan24TracksSupportedWithinSafeBudget() {
        assertNotNull(request(plan(credit("Artist",n=24))))
        assertNotNull(request(plan(credit("Artist",n=25))))
        assertNotNull(request(plan(credit("Björk"))))
        assertNull(request(plan(credit("Artist",n=8193))))
    }
    @Test fun reportMustProveAllExactOccurrences() {
        val r=request(plan(credit("Artist",n=2)))!!;val proof=report(r)
        assertNull(prepareArtistIndividualConfirmation(r,proof.copy(rows=proof.rows.dropLast(1))))
        assertNull(prepareArtistIndividualConfirmation(r,proof.copy(rows=listOf(proof.rows.first(),proof.rows.first()))))
        assertNull(prepareArtistIndividualConfirmation(r,proof.copy(rows=proof.rows.map{it.copy(credit="Other")})))
        assertNull(prepareArtistIndividualConfirmation(r,proof.copy(candidateMbid=other)))
        assertNull(prepareArtistIndividualConfirmation(r,proof.copy(rows=proof.rows.map{it.copy(status=ArtistVariantTrackStatus.MISSING_TAGS,claim=null)})))
    }
    @Test fun reportMustCarryStructuredClaimsNotJustCandidateName() {
        val r=request()!!;val proof=report(r)
        assertNull(prepareArtistIndividualConfirmation(r,proof.copy(rows=proof.rows.map{it.copy(claim=null)})))
        assertNull(prepareArtistIndividualConfirmation(r,proof.copy(rows=proof.rows.map{it.copy(claim=it.claim!!.copy(role=VerifiedCreditRole.ALBUM_ARTIST))})))
    }
    @Test fun oneAlbumBindingDecisionCannotOverwritePreviousAssociation() {
        assertEquals(ArtistVariantBindingDecision.Create,artistVariantBindingDecision(listOf("a"),mbid,emptyList(),emptyList(),emptyList(),false))
        val association=ArtistVariantBindingSnapshot("id","group",other,listOf("a"))
        assertEquals(ArtistVariantBindingDecision.Blocked,artistVariantBindingDecision(listOf("a"),mbid,listOf("id"),listOf(association),listOf("a" to "group"),false))
        assertEquals(ArtistVariantBindingDecision.Attach("group",emptyList()),artistVariantBindingDecision(listOf("a"),mbid,listOf("id"),listOf(association.copy(mbid=mbid)),listOf("a" to "group"),false))
    }
    @Test fun consentForFamilyCannotAuthorizeSingleAndProofExpires() {
        val p=proposal();val c=ArtistVariantConfirmationConsent.explicit(p,1,1,true)!!
        assertFalse(c.consume(p.copy(kind=ArtistIdentityReviewKind.CASE_VARIANTS),2));assertTrue(c.consume(p,2));assertFalse(c.consume(p,2))
        assertNull(ArtistVariantConfirmationConsent.explicit(p,1,300001,true));assertNull(ArtistVariantConfirmationConsent.explicit(p,1,2,false))
        assertTrue(ArtistIndividualConfirmationRelease.certified)
    }
    @Test fun selectedCandidateUsesRealCorroborationAndIdentityLease()=runBlocking {
        val r=request()!!;val inputs=r.expected.map{(occ,c)->ArtistVariantTrackInput(occ,c,EmbeddedArtistTags(artistMbids=setOf(mbid),creditedNames=listOf(c),recordingMbids=setOf(recording),releaseMbids=setOf(release)))}
        val gateway=object:ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit:String)=error("unexpected search")
            override suspend fun confirmedProfile(mbid:String)=error("unexpected profile")
            override suspend fun corroborateStructuredCredit(claim:MusicBrainzCreditClaim)=MusicBrainzCreditProofResult.CorroboratedForReview(claim.artistMbid,claim.role)
        }
        val proof=ArtistVariantTrackCorroboration(gateway).review(mbid,setOf(mbid),r.expected,inputs,true){true}
        val p=prepareArtistIndividualConfirmation(r,proof)!!;var writes=0
        val store=object:ArtistIndividualIdentityCommitStore {
            override suspend fun confirmReviewedIndividualIdentity(libraryId:String,creditKey:String,albumIds:List<String>,expectedRootSource:String,expectedRootEpoch:Long,mbid:String):PersistedArtistProfile {
                requireArtistIndividualCommitTarget(libraryId,creditKey,albumIds,expectedRootSource,expectedRootEpoch,mbid);writes++
                return PersistedArtistProfile(ArtistExternalProfile(mbid,creditKey),false,"group")
            }
        }
        val evidence=ArtistLeaseEvidence(emptyList());val tx=object:ArtistLeaseCatalogueTransaction{override suspend fun <T> inTransaction(block:suspend ()->T)=block()}
        suspend fun run(certified:Boolean,changed:Boolean=false,readback:Boolean=true)=runArtistIndividualConfirmation(p,ArtistVariantConfirmationConsent.explicit(p,1,1,true)!!,{2L},{true},
            {ArtistVerifiedCommitLease(tx,evidence,{evidence},{true},p.target(),ArtistBatchCommitPurpose.INDIVIDUAL_IDENTITY)},
            {if(changed)emptyList() else inputs},store,{readback},certified)
        assertEquals(ArtistVariantConfirmationResult.BLOCKED,run(false));assertEquals(0,writes)
        assertEquals(ArtistVariantConfirmationResult.BLOCKED,run(true,changed=true));assertEquals(0,writes)
        assertEquals(ArtistVariantConfirmationResult.CONFIRMED,run(true));assertEquals(1,writes)
        assertEquals(ArtistVariantConfirmationResult.RECHECK,run(true,readback=false));assertEquals(2,writes)
    }
}
