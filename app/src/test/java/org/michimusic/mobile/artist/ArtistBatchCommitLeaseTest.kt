package org.michimusic.mobile.artist

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.*
import org.junit.Test

class ArtistBatchCommitLeaseTest {
    private val a=ArtistContextOccurrence("a","t1")
    private val b=ArtistContextOccurrence("b","t2")
    private val dest=ArtistContextDestination("lib",setOf(a,b))
    private val receipt=ArtistDestinationReceipt(ArtistDestinationPlan.Ready(ArtistContextSnapshot("root",1,2,3,"artist"),listOf(dest)),dest,"Artist")
    private fun track(id:String,album:String)=ArtistLeaseTrack(id,"Artist","Song $id",album,100,"hash$id","content://$id")
    private val expected=mapOf(a to track("t1","First"),b to track("t2","Second"))
    private fun row(t:ArtistLeaseTrack)=ArtistLeaseRow(t.id,t.credit,t.title,t.album,t.duration,t.hash,1,"CANONICAL_V1",listOf(
        ArtistLeaseLocation("loc${t.id}",t.id,"SAF",t.uri,null,null,"AVAILABLE")))
    private val rows=expected.values.map(::row)
    private fun prove(r:List<ArtistLeaseRow> = rows,e:Map<ArtistContextOccurrence,ArtistLeaseTrack> = expected)=ArtistLeasePolicy.prove(receipt,e,r)
    @Test fun exactProofAndStableOrdering(){assertNotNull(prove());assertEquals(prove(),prove(rows.reversed()))}
    @Test fun missingOrAddedRowsRejected(){assertNull(prove(rows.dropLast(1)));assertNull(prove(rows+row(track("foreign","Third"))))}
    @Test fun duplicateTrackRejected(){assertNull(prove(listOf(rows.first(),rows.first())))}
    @Test fun creditChangeRejected(){assertNull(prove(listOf(rows.first().copy(credit="Homonym"),rows.last())))}
    @Test fun titleAlbumDurationHashChangesRejected(){val r=rows.first();for(changed in listOf(r.copy(title="Other"),r.copy(album="Other"),r.copy(duration=101),r.copy(hash="other")))assertNull(prove(listOf(changed,rows.last())))}
    @Test fun changedUriOrRevokedLocationRejected(){val r=rows.first();for(loc in listOf(r.locations.single().copy(uri="content://new"),r.locations.single().copy(availability="OFFLINE")))assertNull(prove(listOf(r.copy(locations=listOf(loc)),rows.last())))}
    @Test fun foreignLocationRejected(){assertNull(prove(listOf(rows.first().copy(locations=listOf(rows.first().locations.single().copy(trackId="other"))),rows.last())))}
    @Test fun duplicateAlbumTitlesRejectedEvenIfTracksMatch(){val altered=expected+(b to track("t2","FIRST"));assertNull(prove(altered.values.map(::row),altered))}
    @Test fun partialReceiptRejected(){assertNull(prove(rows.take(1),mapOf(a to expected.getValue(a))))}
    @Test fun reorderedLocationsAreSameEvidence(){val r=rows.first();val second=r.locations.single().copy(id="other",uri="content://alternate");val x=listOf(r.copy(locations=r.locations+second),rows.last());assertEquals(prove(x),prove(listOf(x.first().copy(locations=x.first().locations.reversed()),rows.last())))}
    private class Tx:ArtistLeaseCatalogueTransaction {
        val mutex=Mutex();var held=false
        override suspend fun <T> inTransaction(block:suspend () -> T):T=mutex.withLock {held=true;try{block()}finally{held=false}}
    }
    @Test fun leaseRejectsChangedSnapshotBeforeCommit()=runBlocking {
        val tx=Tx();val old=requireNotNull(prove());var writes=0
        val lease=ArtistVerifiedCommitLease(tx,old,{null},{true})
        try{lease.commit{writes++};fail("must reject")}catch(_:ArtistBatchLeaseRevoked){}
        assertEquals(0,writes);assertFalse(tx.held)
    }
    @Test fun leaseRejectsRevokedAuthority()=runBlocking {
        val tx=Tx();val old=requireNotNull(prove());var writes=0
        val lease=ArtistVerifiedCommitLease(tx,old,{old},{false})
        try{lease.commit{writes++};fail("must reject")}catch(_:ArtistBatchLeaseRevoked){}
        assertEquals(0,writes);assertFalse(tx.held)
    }
    @Test fun leaseHoldsTransactionUntilCommitReturns()=runBlocking {
        val tx=Tx();val old=requireNotNull(prove());val lease=ArtistVerifiedCommitLease(tx,old,{old},{true})
        val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val mutationEntered=CompletableDeferred<Unit>()
        val write=async{lease.commit{entered.complete(Unit);release.await();42}}
        entered.await();assertTrue(tx.held)
        val mutation=async{tx.mutex.withLock{mutationEntered.complete(Unit)}}
        yield();assertFalse(mutationEntered.isCompleted);release.complete(Unit);assertEquals(42,write.await());mutation.await();assertFalse(tx.held)
    }
    @Test fun cancellationWaitsForLocalCommitCleanup()=runBlocking {
        val tx=Tx();val old=requireNotNull(prove());val lease=ArtistVerifiedCommitLease(tx,old,{old},{true})
        val entered=CompletableDeferred<Unit>();val cleanup=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
        val write=launch{lease.commit{entered.complete(Unit);try{awaitCancellation()}finally{withContext(NonCancellable){cleanup.complete(Unit);release.await()}}}}
        entered.await();write.cancel();cleanup.await();assertTrue(tx.held);release.complete(Unit);write.join();assertFalse(tx.held)
    }
    @Test fun exceptionReleasesTransaction()=runBlocking {
        val tx=Tx();val old=requireNotNull(prove());val lease=ArtistVerifiedCommitLease(tx,old,{old},{true})
        try{lease.commit<Unit>{error("commit failed")};fail("must fail")}catch(_:IllegalStateException){}
        assertFalse(tx.held);assertEquals(3,lease.commit{3})
    }
    @Test fun livePermissionIsCheckedInsideCommit()=runBlocking {
        val tx=Tx();val old=requireNotNull(prove());var allowed=true;var writes=0
        val lease=ArtistVerifiedCommitLease(tx,old,{old},{true}).restricted(ArtistBatchCommitPurpose.PROFILE){allowed}
        try{lease.commit{allowed=false;requireArtistBatchCommitAuthority();writes++};fail("must reject")}catch(_:ArtistBatchLeaseRevoked){}
        assertEquals(0,writes);assertFalse(tx.held)
    }
    @Test fun directCommitWithoutAuthorityRejected()=runBlocking {
        try{requireArtistBatchCommitAuthority();fail("must reject")}catch(_:ArtistBatchLeaseRevoked){}
    }
    private suspend fun expectRevoked(block: suspend () -> Unit) {
        try { block(); fail("must reject") } catch (_: ArtistBatchLeaseRevoked) { }
    }
    @Test fun commitTargetRequiresExactLibraryCreditAlbumsAndRoot() = runBlocking {
        val target = ArtistBatchCommitTarget.from(receipt)
        assertTrue(target.matches("lib", "Artist", listOf("b", "a"), "root", 1))
        assertFalse(target.matches("other", "Artist", listOf("a", "b"), "root", 1))
        assertFalse(target.matches("lib", "Guest", listOf("a", "b"), "root", 1))
        assertFalse(target.matches("lib", "Artist", listOf("a"), "root", 1))
        assertFalse(target.matches("lib", "Artist", listOf("a", "a"), "root", 1))
        assertFalse(target.matches("lib", "Artist", listOf("a", "b"), "root", 2))
    }
    @Test fun unboundAuthorityCannotCommitConcreteTarget() = runBlocking {
        withContext(ArtistBatchCommitAuthority({ true })) {
            expectRevoked { requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.PROFILE, "lib", "Artist", listOf("a", "b"), "root", 1) }
        }
    }
    @Test fun wrongPurposeAndWrongTargetRejectedInsideLease() = runBlocking {
        val tx = Tx(); val old = requireNotNull(prove())
        val lease = ArtistVerifiedCommitLease(tx, old, { old }, { true }, ArtistBatchCommitTarget.from(receipt))
            .restricted(ArtistBatchCommitPurpose.PROFILE) { true }
        lease.commit {
            requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.PROFILE, "lib", "Artist", listOf("a", "b"), "root", 1)
            expectRevoked { requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.ARTWORK, "lib", "Artist", listOf("a", "b"), "root", 1) }
            expectRevoked { requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.PROFILE, "lib", "Artist", listOf("a"), "root", 1) }
        }
        assertFalse(tx.held)
    }
    @Test fun alreadyRestrictedLeaseCannotEscalatePurpose() = runBlocking {
        val tx = Tx(); val old = requireNotNull(prove())
        val lease = ArtistVerifiedCommitLease(tx, old, { old }, { true }, ArtistBatchCommitTarget.from(receipt))
            .restricted(ArtistBatchCommitPurpose.PROFILE) { true }.restricted(ArtistBatchCommitPurpose.ARTWORK) { true }
        expectRevoked { lease.commit { fail("must not enter") } }
        assertFalse(tx.held)
    }
    @Test fun nestedCommitFailsWithoutWaitingForParentTransaction() = runBlocking {
        val tx = Tx(); val old = requireNotNull(prove()); val lease = ArtistVerifiedCommitLease(tx, old, { old }, { true })
        withTimeout(1_000) { lease.commit { expectRevoked { lease.commit { fail("must not enter") } } } }
        assertFalse(tx.held)
    }

    @Test fun escapedBatchAuthorityIsRevokedAfterCatalogueTransaction() = runBlocking {
        val tx=Tx(); val old=requireNotNull(prove())
        val lease=ArtistVerifiedCommitLease(tx,old,{old},{true},ArtistBatchCommitTarget.from(receipt))
            .restricted(ArtistBatchCommitPurpose.PROFILE){true}
        val authority=lease.commit { requireNotNull(currentCoroutineContext()[ArtistBatchCommitAuthority]) }
        withContext(authority) { expectRevoked { requireArtistBatchCommitAuthority() } }
        assertFalse(tx.held)
    }

}
