package org.michimusic.mobile.artist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.data.artist.*

class ArtistContextMembershipCommitTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private val profile = ArtistExternalProfile(id, "Artist")
    private val dest = ArtistContextDestination("lib", setOf(ArtistContextOccurrence("a", "t1"), ArtistContextOccurrence("b", "t2"), ArtistContextOccurrence("c", "t3")))
    private val receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(ArtistContextSnapshot("root", 1, 2, 3, "artist"), listOf(dest)), dest, "Artist")
    private val initial = ArtistContextMembershipSnapshot(
        ArtistEnrichmentRecord(libraryId = "lib", creditKey = "artist", albumGroupKey = "identity", confirmedMbid = id,
            profileJson = "old", savedAtMs = 1, staleAfterMs = 100, source = "musicbrainz-manual-selection",
            biographySourceUrl = null, portraitSourceUrl = null, portraitLicense = null, portraitLicenseUrl = null, portraitAttribution = null),
        DurableArtistAssociationRecord("lib", "artist", "group", "identity", 1, 1),
        listOf(binding("a", 1)), emptyList())
    private fun binding(album: String, time: Long) = ArtistAlbumCreditBindingRecord("lib", album, "artist", "group", "USER_EXPLICIT_BINDING", time)
    private fun request(albums: List<String> = listOf("b"), mode: ArtistContextMembershipMode = ArtistContextMembershipMode.BIND_PENDING) =
        ArtistContextMembershipRequest("lib", "Artist", dest.albumIds, albums, "group", id, mode)
    private class Transaction : ArtistLeaseCatalogueTransaction {
        @Volatile var held = false
        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            check(!held); held = true
            try { return block() } finally { held = false }
        }
    }
    private inner class Fixture {
        val tx = Transaction()
        var snapshot: ArtistContextMembershipSnapshot? = initial
        var rows: ArtistLeaseEvidence? = ArtistLeaseEvidence(emptyList())
        var live = true
        var reads = 0
        var writes = 0
        var captures = 0
        var purpose: ArtistBatchCommitPurpose? = null
        var afterWrite: (() -> Unit)? = null
        val store = object : ArtistContextMembershipCommitStore {
            override suspend fun readContextMembership(request: ArtistContextMembershipRequest): ArtistContextMembershipSnapshot? {
                check(!tx.held); reads++; return snapshot
            }
            override suspend fun commitContextMembership(request: ArtistContextMembershipRequest, root: String, epoch: Long,
                expected: ArtistContextMembershipSnapshot): ArtistContextMembershipResult {
                check(tx.held)
                requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.CONTEXT_MEMBERSHIP, request.libraryId, request.credit, request.visibleAlbums, root, epoch)
                check(snapshot == expected && artistContextMembershipBeforeAllowed(request, expected))
                val result = expected.copy(bindings = (expected.bindings.filterNot { it.albumKey in request.selectedAlbums } +
                    request.selectedAlbums.map { binding(it, 9) }).sortedBy { it.albumKey })
                check(artistContextMembershipAfterAllowed(request, expected, result))
                snapshot = result; writes++; afterWrite?.invoke()
                val remaining = request.visibleAlbums.filterNot { a -> result.bindings.any { it.albumKey == a } }
                return ArtistContextMembershipResult(result, PersistedArtistProfile(profile, false, "identity",
                    needsConfirmation = remaining.isNotEmpty(), unboundAlbumIds = remaining))
            }
        }
        fun engine(certified: Boolean = true) = ArtistContextMembershipMutator(receipt, store, ArtistBatchLeaseFactory {
            check(!tx.held); captures++
            ArtistVerifiedCommitLease(tx, requireNotNull(rows), { rows }, { live }, ArtistBatchCommitTarget.from(receipt), purpose)
        }, { live }, { check(!tx.held); check(live) }, certified)
        suspend fun prepare(albums: List<String> = listOf("b"), mode: ArtistContextMembershipMode = ArtistContextMembershipMode.BIND_PENDING) =
            engine().prepare("lib", "Artist", albums, "group", id, mode)
    }
    private suspend fun rejected(block: suspend () -> Unit) {
        try { block(); fail("Expected refusal") } catch (_: IllegalStateException) {} catch (_: ArtistBatchLeaseRevoked) {}
    }
    @Test fun gateClosedDoesNotRead() = runBlocking {
        val f = Fixture(); assertFalse(ArtistContextMembershipRelease.certified)
        rejected { f.engine(false).prepare("lib", "Artist", listOf("b"), "group", id, ArtistContextMembershipMode.BIND_PENDING) }
        assertEquals(0, f.reads); assertEquals(0, f.captures)
    }
    @Test fun onlySelectedPendingAlbumIsBound() = runBlocking {
        val f = Fixture(); val t = f.prepare(); val result = t.commit()
        assertEquals(listOf("c"), result.unboundAlbumIds); assertTrue(result.needsConfirmation)
        assertEquals(listOf(binding("a", 1), binding("b", 9)), f.snapshot!!.bindings)
        assertEquals(2, f.reads); assertEquals(1, f.writes); assertFalse(f.tx.held)
    }
    @Test fun reconfirmPreservesOtherRows() = runBlocking {
        val f = Fixture(); f.snapshot = initial.copy(bindings = listOf(binding("a", 1), binding("b", 2)))
        f.prepare(listOf("a"), ArtistContextMembershipMode.RECONFIRM_ONE).commit()
        assertEquals(listOf(binding("a", 9), binding("b", 2)), f.snapshot!!.bindings)
    }
    @Test fun cannotBindExistingOrReconfirmPending() = runBlocking {
        val f = Fixture(); rejected { f.prepare(listOf("a")) }
        rejected { f.prepare(listOf("b"), ArtistContextMembershipMode.RECONFIRM_ONE) }
        assertEquals(0, f.writes)
    }
    @Test fun invalidSubsetAndDuplicateRejectedBeforeRead() = runBlocking {
        val f = Fixture(); rejected { f.prepare(listOf("foreign")) }; rejected { f.prepare(listOf("b", "b")) }
        rejected { f.prepare(listOf("a", "b"), ArtistContextMembershipMode.RECONFIRM_ONE) }
        assertEquals(0, f.reads)
    }
    @Test fun wrongLibraryOrLiteralCreditRejected() = runBlocking {
        val f = Fixture(); rejected { f.engine().prepare("other", "Artist", listOf("b"), "group", id, ArtistContextMembershipMode.BIND_PENDING) }
        rejected { f.engine().prepare("lib", "artist", listOf("b"), "group", id, ArtistContextMembershipMode.BIND_PENDING) }
        assertEquals(0, f.reads)
    }
    @Test fun mixedAssociationAndOrphanCannotBind() = runBlocking {
        val f = Fixture(); f.snapshot = initial.copy(bindings = listOf(binding("a", 1).copy(associationId = "other")))
        rejected { f.prepare() }; f.snapshot = initial.copy(bindings = emptyList()); rejected { f.prepare() }
        assertEquals(0, f.writes)
    }
    @Test fun exactDecisionRequiresSeparateFlow() = runBlocking {
        val f = Fixture(); f.snapshot = initial.copy(resolutions = listOf(ArtistAssociationResolutionRecord("lib", "artist", "hash", "identity", id, "EXPLICIT", 2)))
        rejected { f.prepare() }; assertEquals(0, f.captures)
    }
    @Test fun concurrentSiblingBindingRejected() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.snapshot = initial.copy(bindings = initial.bindings + binding("c", 3))
        rejected { t.commit() }; assertEquals(0, f.writes)
    }
    @Test fun concurrentProfileRevisionRejected() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.snapshot = initial.copy(identity = initial.identity.copy(savedAtMs = 8))
        rejected { t.commit() }; assertEquals(0, f.writes)
    }
    @Test fun catalogueRevocationRejectsCommit() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.rows = null; rejected { t.commit() }; assertEquals(0, f.writes); assertFalse(f.tx.held)
    }
    @Test fun otherPurposeCannotWrite() = runBlocking {
        val f = Fixture(); f.purpose = ArtistBatchCommitPurpose.CONTEXT_PROFILE
        val t = f.prepare(); rejected { t.commit() }; assertEquals(0, f.writes)
    }
    @Test fun uncertainReadbackConsumesTicket() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.afterWrite = { f.snapshot = null }
        rejected { t.commit() }; rejected { t.commit() }; assertEquals(1, f.writes)
    }
    @Test fun revocationAfterDurableCommitDoesNotRetry() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.afterWrite = { f.live = false }
        rejected { t.commit() }; f.live = true; rejected { t.commit() }
        assertEquals(1, f.writes); assertEquals(listOf(binding("a", 1), binding("b", 9)), f.snapshot!!.bindings)
    }
    @Test fun cancellationAfterSimulatedCommitDoesNotRetry() = runBlocking {
        val f = Fixture(); val ticket = f.prepare()
        f.afterWrite = { throw kotlinx.coroutines.CancellationException("after local commit") }
        try { ticket.commit(); fail("Expected cancellation") } catch (_: kotlinx.coroutines.CancellationException) {}
        assertFalse(f.tx.held); assertEquals(1, f.writes)
        rejected { ticket.commit() }; assertEquals(1, f.writes)
    }
    @Test fun malformedIdentityAndNegativeBindingRevisionRejected() {
        val r = request()
        assertFalse(artistContextMembershipBeforeAllowed(r, initial.copy(identity = initial.identity.copy(albumGroupKey = ""),
            association = initial.association.copy(identityAssociationId = ""))))
        assertFalse(artistContextMembershipBeforeAllowed(r, initial.copy(bindings = listOf(binding("a", -1)))))
    }
    @Test fun readbackRejectsSiblingRevisionAndAdditionalWrite() {
        val r = request(); val after = initial.copy(bindings = initial.bindings + binding("b", 9))
        assertTrue(artistContextMembershipAfterAllowed(r, initial, after))
        assertFalse(artistContextMembershipAfterAllowed(r, initial, after.copy(bindings = listOf(binding("a", 9), binding("b", 9)))))
        assertFalse(artistContextMembershipAfterAllowed(r, initial, after.copy(bindings = after.bindings + binding("c", 9))))
    }
    @Test fun readbackRejectsReconfirmationWithoutRevisionIncrease() {
        val r = request(listOf("a"), ArtistContextMembershipMode.RECONFIRM_ONE)
        assertFalse(artistContextMembershipAfterAllowed(r, initial, initial))
        assertTrue(artistContextMembershipAfterAllowed(r, initial, initial.copy(bindings = listOf(binding("a", 2)))))
    }
    @Test fun configuredWrapperDoesNotFallBackAfterRejection() = runBlocking {
        val f = Fixture(); var legacy = 0
        val delegate = object : ArtistEnrichmentSelectionStore, ArtistMembershipBindingStore {
            override suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile? = null
            override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile) {}
            override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) {}
            override suspend fun bindAlbumsToAssociation(libraryId: String, credit: String, albumIds: List<String>, associationId: String, expectedMbid: String, evidenceType: ArtistMembershipEvidenceType): PersistedArtistProfile { legacy++; error("legacy") }
            override suspend fun bindUnboundAlbumsToAssociation(libraryId: String, credit: String, visibleAlbumIds: List<String>, associationId: String, expectedMbid: String): PersistedArtistProfile { legacy++; error("legacy") }
        }
        val wrapper = ArtistContextualSelectionStore(delegate, receipt, contextualMembership = f.engine(false)) {}
        rejected { wrapper.bindUnboundAlbumsToAssociation("lib", "Artist", listOf("b"), "group", id) }
        assertEquals(0, legacy); assertEquals(0, f.writes)
    }
}
