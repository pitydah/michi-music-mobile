package org.michimusic.mobile.artist

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.*
import org.junit.Test

class ArtistIndividualCommitIsolationTest {
    private val id = "bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val other = "0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private val recording = "11111111-1111-4111-8111-111111111111"
    private val release = "22222222-2222-4222-8222-222222222222"
    private val occ = ArtistContextOccurrence("album", "track")
    private val destination = ArtistContextDestination("lib", setOf(occ))
    private val receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(
        ArtistContextSnapshot("root", 1, 2, 3, "literal:Artist"), listOf(destination)), destination, "Artist")
    private val plan = ArtistVariantConfirmationPlan(ArtistBatchStamp("root", 1, 2, 3, "all"),
        "lib", "artist", id, listOf(receipt), mapOf(occ to MusicBrainzCreditClaim(id, recording, release,
            VerifiedCreditRole.TRACK_ARTIST)), ArtistIdentityReviewKind.SINGLE_CREDIT)
    private val inputs = listOf(ArtistVariantTrackInput(occ, "Artist", EmbeddedArtistTags(
        artistMbids = setOf(id), creditedNames = listOf("Artist"), recordingMbids = setOf(recording), releaseMbids = setOf(release))))
    private class Tx : ArtistLeaseCatalogueTransaction {
        val mutex = Mutex()
        @Volatile var held = false
        override suspend fun <T> inTransaction(block: suspend () -> T): T = mutex.withLock {
            held = true
            try { block() } finally { held = false }
        }
    }
    private val evidence = ArtistLeaseEvidence(listOf(ArtistLeaseRow("track", "Artist", "Song", "Album", 100,
        null, 1, "CANONICAL_V1", listOf(ArtistLeaseLocation("loc", "track", "SAF", "content://track", null, null, "AVAILABLE")))))
    private fun lease(tx: Tx, purpose: ArtistBatchCommitPurpose = ArtistBatchCommitPurpose.INDIVIDUAL_IDENTITY,
        read: suspend () -> ArtistLeaseEvidence? = { evidence }, target: ArtistBatchCommitTarget = plan.target(),
        current: () -> Boolean = { true }) = ArtistVerifiedCommitLease(tx, evidence, read, current, target, purpose)
    private class Store(val tx: Tx, var result: PersistedArtistProfile) : ArtistIndividualIdentityCommitStore {
        var writes = 0
        override suspend fun confirmReviewedIndividualIdentity(libraryId: String, creditKey: String, albumIds: List<String>,
            expectedRootSource: String, expectedRootEpoch: Long, mbid: String): PersistedArtistProfile {
            check(tx.held)
            requireArtistIndividualCommitTarget(libraryId, creditKey, albumIds, expectedRootSource, expectedRootEpoch, mbid)
            writes++
            return result
        }
    }
    private fun store(tx: Tx) = Store(tx, PersistedArtistProfile(ArtistExternalProfile(id, "Artist"), false, "association"))
    private fun consent() = requireNotNull(ArtistVariantConfirmationConsent.explicit(plan, 1, 1, true))
    private suspend fun run(tx: Tx, store: Store, grant: ArtistVariantConfirmationConsent = consent(), certified: Boolean = true,
        current: () -> Boolean = { true }, clock: () -> Long = { 2 }, capture: suspend () -> ArtistBatchCommitLease? = { lease(tx) },
        reread: suspend () -> List<ArtistVariantTrackInput> = { inputs }, readback: suspend (PersistedArtistProfile) -> Boolean = { true }) =
        runArtistIndividualConfirmation(plan, grant, clock, current, capture, reread, store, readback, certified)
    @Test fun onlyEmptyCreditCanCreateEvenWithSameMbid() {
        val association = ArtistVariantBindingSnapshot("identity", "association", id, listOf("album"))
        assertEquals(ArtistVariantBindingDecision.Create, artistIndividualBindingDecision(listOf("album"), id, emptyList(), emptyList(), false, false))
        assertEquals(ArtistVariantBindingDecision.Blocked, artistIndividualBindingDecision(listOf("album"), id, listOf("identity"), listOf(association), true, false))
        assertEquals(ArtistVariantBindingDecision.Blocked, artistIndividualBindingDecision(listOf("album"), id, listOf("identity"), listOf(association), false, false))
    }
    @Test fun orphanBindingAndOrphanResolutionBlockWithoutVisibleRows() {
        for (binding in listOf(false, true)) for (resolution in listOf(false, true)) {
            assertEquals(if (binding || resolution) ArtistVariantBindingDecision.Blocked else ArtistVariantBindingDecision.Create,
                artistIndividualBindingDecision(listOf("album"), id, emptyList(), emptyList(), binding, resolution))
        }
    }
    @Test fun orphanIdentityAndMalformedRequestBlocked() {
        assertEquals(ArtistVariantBindingDecision.Blocked, artistIndividualBindingDecision(listOf("album"), id, listOf("orphan"), emptyList(), false, false))
        assertEquals(ArtistVariantBindingDecision.Blocked, artistIndividualBindingDecision(listOf("album", "album"), id, emptyList(), emptyList(), false, false))
        assertEquals(ArtistVariantBindingDecision.Blocked, artistIndividualBindingDecision(listOf("album"), "not-mbid", emptyList(), emptyList(), false, false))
    }
    @Test fun legacyVariantRunnerCannotConsumeIndividualGrant() = runBlocking {
        val grant = consent()
        val tx = Tx(); val s = store(tx)
        val wrongStore = object : ArtistVariantIdentityCommitStore {
            override suspend fun confirmReviewedVariantIdentity(libraryId: String, creditKey: String, albumIds: List<String>, expectedRootSource: String, expectedRootEpoch: Long, mbid: String): PersistedArtistProfile = error("must not write")
        }
        assertEquals(ArtistVariantConfirmationResult.BLOCKED, runArtistVariantConfirmation(plan, grant, {2}, {true}, {error("must not capture")}, {inputs}, wrongStore, {true}, true))
        assertEquals(ArtistVariantConfirmationResult.CONFIRMED, run(tx,s,grant))
        assertEquals(1,s.writes)
    }
    @Test fun closedReleaseDoesNotReadOrConsume() = runBlocking {
        val tx = Tx(); val s = store(tx); val grant = consent()
        assertEquals(ArtistVariantConfirmationResult.BLOCKED, run(tx,s,grant,certified=false,capture={error("must not capture")}))
        assertEquals(ArtistVariantConfirmationResult.CONFIRMED, run(tx,s,grant))
        assertEquals(1,s.writes)
    }
    @Test fun variantLeaseCannotAuthorizeIndividual() = runBlocking {
        val tx = Tx(); val s = store(tx)
        val outcome = runCatching { run(tx,s,capture={lease(tx,ArtistBatchCommitPurpose.IDENTITY)}) }
        assertTrue(outcome.exceptionOrNull() is ArtistBatchLeaseRevoked)
        assertEquals(0,s.writes)
    }
    @Test fun individualLeaseCannotAuthorizeVariantProfileOrArtwork() = runBlocking {
        val tx=Tx()
        lease(tx).commit {
            requireArtistIndividualCommitTarget("lib","artist",listOf("album"),"root",1,id)
            assertTrue(runCatching { requireArtistVariantCommitTarget("lib","artist",listOf("album"),"root",1,id) }.exceptionOrNull() is ArtistBatchLeaseRevoked)
            for(p in listOf(ArtistBatchCommitPurpose.PROFILE, ArtistBatchCommitPurpose.ARTWORK))
                assertTrue(runCatching { requireArtistBatchCommitTarget(p,"lib","artist",listOf("album"),"root",1) }.exceptionOrNull() is ArtistBatchLeaseRevoked)
        }
    }
    @Test fun wrongMbidAndRootAndAlbumBlocked() = runBlocking {
        val tx=Tx()
        lease(tx).commit {
            for((mbid,epoch,album) in listOf(Triple(other,1L,"album"),Triple(id,2L,"album"),Triple(id,1L,"other")))
                assertTrue(runCatching { requireArtistIndividualCommitTarget("lib","artist",listOf(album),"root",epoch,mbid) }.exceptionOrNull() is ArtistBatchLeaseRevoked)
        }
    }
    @Test fun copiedContextAuthorityExpiresWithTransaction() = runBlocking {
        val tx=Tx()
        val authority = lease(tx).commit { requireNotNull(currentCoroutineContext()[ArtistBatchCommitAuthority]) }
        assertFalse(tx.held)
        withContext(authority) {
            assertTrue(runCatching { requireArtistIndividualCommitTarget("lib","artist",listOf("album"),"root",1,id) }.exceptionOrNull() is ArtistBatchLeaseRevoked)
        }
    }
    @Test fun tagReadAndReadbackOutsideTransaction() = runBlocking {
        val tx=Tx(); val s=store(tx)
        assertEquals(ArtistVariantConfirmationResult.CONFIRMED,run(tx,s,reread={assertFalse(tx.held);inputs},readback={assertFalse(tx.held);true}))
        assertEquals(1,s.writes)
    }
    @Test fun membershipChangedAfterTagReadNeverWrites() = runBlocking {
        val tx=Tx(); val s=store(tx); var changed=false
        val result=runCatching { run(tx,s,capture={lease(tx,read={if(changed)null else evidence})},reread={changed=true;inputs}) }
        assertTrue(result.exceptionOrNull() is ArtistBatchLeaseRevoked);assertEquals(0,s.writes)
    }
    @Test fun expirationDuringTagReadPreventsWriteAndConsumesConsent() = runBlocking {
        val tx=Tx();val s=store(tx);val grant=consent();var now=2L
        assertEquals(ArtistVariantConfirmationResult.BLOCKED,run(tx,s,grant,clock={now},reread={now=60001L;inputs}))
        now=2L
        assertEquals(ArtistVariantConfirmationResult.BLOCKED,run(tx,s,grant,clock={now}))
        assertEquals(0,s.writes)
    }
    @Test fun incompletePersistedResultCannotClaimConfirmation() = runBlocking {
        val tx=Tx();val s=store(tx)
        val valid=s.result
        for(result in listOf(valid.copy(associationGroupKey=null),valid.copy(needsConfirmation=true),valid.copy(unboundAlbumIds=listOf("album")))) {
            s.result=result
            assertEquals(ArtistVariantConfirmationResult.RECHECK,run(tx,s,readback={error("not trustworthy")}))
        }
    }
    @Test fun falseReadbackIsUncertainAndCannotReuseConsent() = runBlocking {
        val tx=Tx();val s=store(tx);val grant=consent()
        assertEquals(ArtistVariantConfirmationResult.RECHECK,run(tx,s,grant,readback={false}))
        assertEquals(ArtistVariantConfirmationResult.BLOCKED,run(tx,s,grant))
        assertEquals(1,s.writes)
    }
    private class DirectStore(var actual: PersistedArtistProfile?) : ArtistEnrichmentSelectionStore, ArtistBatchDirectReadStore {
        var reads = 0
        var scope: ArtistProfileScope? = null
        override suspend fun loadDirectBatchProfile(scope: ArtistProfileScope): PersistedArtistProfile? {
            reads++; this.scope=scope; return actual
        }
        override suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile? = error("no legacy fallback")
        override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile) = error("read only")
        override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) = error("read only")
    }
    @Test fun directReadbackBindsExactNewAssociationAndSingletonAlbum() = runBlocking {
        val expected = store(Tx()).result
        val direct = DirectStore(expected)
        assertTrue(verifyArtistIndividualIdentityReadback(plan,expected,direct))
        assertEquals(ArtistProfileScope("lib","artist",listOf("album"),id),direct.scope)
        direct.actual = expected.copy(associationGroupKey="replacement")
        assertFalse(verifyArtistIndividualIdentityReadback(plan,expected,direct))
        direct.actual = null
        assertFalse(verifyArtistIndividualIdentityReadback(plan,expected,direct))
        assertEquals(3,direct.reads)
    }
    @Test fun legacyReadbackCannotSubstituteForDirectProof() = runBlocking {
        val expected = store(Tx()).result
        val legacy = object : ArtistEnrichmentSelectionStore {
            override suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile? = error("not direct evidence")
            override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile) = error("read only")
            override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) = error("read only")
        }
        assertFalse(verifyArtistIndividualIdentityReadback(plan,expected,legacy))
    }
    @Test fun readbackReceivesCommittedProfileNotPriorProposal() = runBlocking {
        val tx=Tx(); val s=store(tx)
        val committed=s.result
        assertEquals(ArtistVariantConfirmationResult.CONFIRMED,run(tx,s,readback={observed -> assertEquals(committed,observed); true}))
    }

}
