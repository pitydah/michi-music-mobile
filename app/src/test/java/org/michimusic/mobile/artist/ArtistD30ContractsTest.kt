package org.michimusic.mobile.artist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.data.artist.*

class ArtistD30ContractsTest {
    private val id="11111111-1111-4111-8111-111111111111"
    private val other="22222222-2222-4222-8222-222222222222"
    private val profile=ArtistExternalProfile(id,"Artist")
    private val saved=PersistedArtistProfile(profile,false,"identity",profilePersisted=false)
    private val dest=ArtistContextDestination("lib",setOf(ArtistContextOccurrence("a","t")))
    private val receipt=ArtistDestinationReceipt(ArtistDestinationPlan.Ready(ArtistContextSnapshot("root",1,2,3,"card"),listOf(dest)),dest,"Artist")
    private val snapshot=ArtistContextProfileSnapshot(saved,ArtistEnrichmentRecord("lib","artist","identity",id,"old",1,100,"musicbrainz-manual-selection-pending",null,null,null,null,null),
        DurableArtistAssociationRecord("lib","artist","identity","identity",1,1),listOf(ArtistAlbumCreditBindingRecord("lib","a","artist","identity","EXPLICIT",1)),emptyList())
    private class Tx:ArtistLeaseCatalogueTransaction {
        override suspend fun <T> inTransaction(block:suspend ()->T):T=block()
    }
    private fun lease(target:ArtistBatchCommitTarget=ArtistBatchCommitTarget.from(receipt))=ArtistVerifiedCommitLease(Tx(),ArtistLeaseEvidence(emptyList()),{ArtistLeaseEvidence(emptyList())},{true},target)
    private inner class Store:ArtistContextProfileCommitStore {
        var row:ArtistContextProfileSnapshot?=null;var writes=0
        override suspend fun readContextProfile(scope:ArtistProfileScope)=row
        override suspend fun confirmContextIdentity(scope:ArtistProfileScope,root:String,epoch:Long):PersistedArtistProfile {
            requireArtistContextIdentityCommitTarget(scope.libraryId,scope.credit,scope.albumIds,root,epoch,requireNotNull(scope.expectedMbid));check(row==null)
            writes++;row=snapshot;return saved
        }
        override suspend fun commitContextProfile(scope:ArtistProfileScope,root:String,epoch:Long,expected:ArtistContextProfileSnapshot,replacement:ArtistExternalProfile):ArtistContextProfileSnapshot=error("unused")
        fun engine()=ArtistContextProfileRefresh(receipt,this,ArtistBatchLeaseFactory{lease()},{true},{},true)
    }
    private suspend fun denied(block:suspend ()->Unit){var refused=false;try{block()}catch(_:ArtistBatchLeaseRevoked){refused=true}catch(_:IllegalStateException){refused=true};assertTrue(refused)}
    @Test fun contextIdentityCreatedOnlyOnceAndExistingIdentityReadOnly()=runBlocking {
        val store=Store();assertEquals(saved,store.engine().resolveIdentity(id,null));assertEquals(1,store.writes)
        assertEquals(saved,store.engine().resolveIdentity(id,"identity"));assertEquals(1,store.writes)
        denied{store.engine().resolveIdentity(id,null)};assertEquals(1,store.writes)
    }
    @Test fun contextIdentityPurposeCannotBeForgedOrRetargeted()=runBlocking {
        denied{lease(ArtistBatchCommitTarget.from(receipt).copy(identityMbid=id)).restricted(ArtistBatchCommitPurpose.CONTEXT_IDENTITY){true}.commit{
            requireArtistContextIdentityCommitTarget("lib","Artist",listOf("a"),"root",1,id)}}
        denied{lease().contextualIdentity(id){true}.commit{requireArtistContextIdentityCommitTarget("lib","Artist",listOf("a"),"root",1,other)}}
        denied{lease().contextualIdentity(id){true}.commit{requireArtistIndividualCommitTarget("lib","Artist",listOf("a"),"root",1,id)}}
    }
    @Test fun creationRejectsEveryPreexistingIdentityEvidence() {
        val albums=(1..25).map{it.toString()};assertTrue(artistContextIdentityCreationAllowed(albums,id,false,false,false,false))
        assertFalse(artistContextIdentityCreationAllowed(albums,id,true,false,false,false));assertFalse(artistContextIdentityCreationAllowed(albums,id,false,true,false,false))
        assertFalse(artistContextIdentityCreationAllowed(albums,id,false,false,true,false));assertFalse(artistContextIdentityCreationAllowed(albums,id,false,false,false,true))
        assertFalse(artistContextIdentityCreationAllowed(albums+albums.first(),id,false,false,false,false))
    }
    @Test fun presentationSnapshotRequiresExactOrderedScopesAndIdentity() {
        val a=ArtistProfileScope("lib","Artist",listOf("a"),id);val b=ArtistProfileScope("nas","Artist",listOf("b"),id)
        val scopes=listOf(a,b);val rows=listOf(a to saved,b to saved)
        assertTrue(artistPresentationProfileSnapshotMatches(scopes,rows));assertFalse(artistPresentationProfileSnapshotMatches(scopes,rows.reversed()))
        assertFalse(artistPresentationProfileSnapshotMatches(scopes,listOf(a to saved,b to saved.copy(profile=profile.copy(mbid=other)))))
        assertFalse(artistPresentationProfileSnapshotMatches(scopes,listOf(a to saved,b to saved.copy(associationGroupKey=null))))
        assertFalse(artistPresentationProfileScopesValid(listOf(a,a.copy(albumIds=listOf("b")))))
        assertFalse(artistPresentationProfileScopesValid(listOf(a.copy(albumIds=listOf("a","a")))))
    }
    @Test fun partialReadbackCannotAdvanceWholeProfileFreshness() {
        val next=profile.copy(biography="New",biographySourceUrl="https://en.wikipedia.org/wiki/Artist",biographyOutcome=ArtistMetadataOutcome.SUCCESS,portraitOutcome=ArtistMetadataOutcome.TIMEOUT)
        val partial=snapshot.copy(saved=saved.copy(profile=next,stale=true,profilePersisted=true),identity=snapshot.identity.copy(savedAtMs=2,staleAfterMs=2))
        assertTrue(artistContextProfileReadbackMatches(snapshot,partial,partial,next))
        val fresh=partial.copy(saved=partial.saved.copy(stale=false));assertFalse(artistContextProfileReadbackMatches(snapshot,fresh,fresh,next))
        val extended=partial.copy(identity=partial.identity.copy(staleAfterMs=101));assertFalse(artistContextProfileReadbackMatches(snapshot,extended,extended,next))
    }
}
