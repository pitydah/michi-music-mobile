package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.data.artist.*

class ArtistContextDeleteCommitTest {
    private val mbid = "11111111-1111-4111-8111-111111111111"
    private val other = "22222222-2222-4222-8222-222222222222"
    private val dest = ArtistContextDestination("lib", setOf(ArtistContextOccurrence("a", "t1"), ArtistContextOccurrence("b", "t2")))
    private val receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(ArtistContextSnapshot("root", 1, 2, 3, "artist"), listOf(dest)), dest, "Artist")
    private val req = ArtistContextDeleteRequest("lib", "Artist", listOf("a", "b"), "group", mbid)
    private val hash = "a".repeat(64)
    private val asset = ArtistArtworkAssetRecord("sha256:$hash", other, null, "COMMONS_P18", "page", "image", "artist-artwork/$hash.jpg", hash, "image/jpeg", 800, 600, "CC BY", "license", "author", "VERIFIED_QID_REFERENCE", 2)
    private val identity = ArtistEnrichmentRecord("lib", "artist", "group", mbid, "profile", 1, 100, "confirmed", null, null, null, null, null)
    private val group = DurableArtistAssociationRecord("lib", "artist", "group", "group", 1, 1)
    private val sibling = DurableArtistAssociationRecord("lib", "artist", "sibling", "other", 1, 1)
    private val bindings = listOf("a", "b").map { ArtistAlbumCreditBindingRecord("lib", it, "artist", "group", "USER_EXPLICIT_BINDING", 1) }
    private fun decision(albums: List<String>, target: String, id: String) = ArtistContextExactDecision(
        ArtistAssociationResolutionRecord("lib", "artist", artistContextAssociationFingerprint(albums), target, id, "USER_EXPLICIT_CHOICE", 2, "json"), albums)
    private val affected = decision(listOf("b", "c"), "sibling", other)
    private val chosen = decision(listOf("a", "b"), "group", mbid)
    private val unaffected = decision(listOf("c"), "sibling", other)
    private val selections = listOf("ARTIST_HERO", "ARTIST_THUMB").map { ArtistArtworkSelectionRecord("lib", "artist", "group", it, asset.assetId, mbid, .5f, .5f, true, 2, 2) }
    private val links = selections.map { ArtistArtworkLinkRecord("lib", "artist", "group", it.slot, mbid, it.assetId, null, "COMMONS_P18", "page", "image", "CC BY", "license", "author", "VERIFIED_QID_REFERENCE", 2) }
    private val initial = ArtistContextDeleteSnapshot(identity, listOf(group, sibling), bindings, bindings, listOf(affected, chosen, unaffected).sortedBy { it.row.membershipFingerprint }, selections, links, listOf(asset))
    private fun removed(s: ArtistContextDeleteSnapshot): ArtistContextDeleteResult {
        val survivors = s.associations.filterNot { it.associationId == "group" }
        val after = s.copy(identity = if (survivors.any { it.identityAssociationId == "group" }) s.identity else null,
            associations = survivors, visibleBindings = emptyList(), ownedBindings = emptyList(),
            decisions = s.decisions.filterNot { artistContextDeleteAffected(req, it) }, selections = emptyList(), links = emptyList(), assets = emptyList())
        return ArtistContextDeleteResult(after, "cleanup", s.assets.map { ArtistArtworkCleanupRecord("cleanup", "lib", "artist", "group", it.assetId, it.localRelativePath, it.sha256, 10, "PENDING") })
    }
    private class Transaction : ArtistLeaseCatalogueTransaction {
        @Volatile var held = false
        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            check(!held); held = true
            try { return block() } finally { held = false }
        }
    }
    private inner class Fixture {
        val tx = Transaction(); var snapshot = initial; var result: ArtistContextDeleteResult? = null
        var live = true; var reads = 0; var writes = 0; var schedules = 0; var captures = 0; var now = 0L
        var evidence: ArtistLeaseEvidence? = ArtistLeaseEvidence(emptyList())
        var purpose: ArtistBatchCommitPurpose? = null
        var afterWrite: (() -> Unit)? = null
        var failSchedule = false; var failReadback = false
        var readback: ((ArtistContextDeleteResult) -> ArtistContextDeleteResult)? = null
        val store = object : ArtistContextDeleteCommitStore {
            override suspend fun readContextDeletion(request: ArtistContextDeleteRequest): ArtistContextDeleteSnapshot {
                check(!tx.held); reads++; return snapshot
            }
            override suspend fun commitContextDeletion(request: ArtistContextDeleteRequest, root: String, epoch: Long, expected: ArtistContextDeleteSnapshot): ArtistContextDeleteResult {
                check(tx.held); requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.CONTEXT_DELETE, request.libraryId, request.credit, request.albums, root, epoch)
                check(snapshot == expected && artistContextDeleteBeforeAllowed(request, expected))
                val r = removed(expected); check(artistContextDeleteAfterAllowed(request, expected, r, true))
                snapshot = r.snapshot; result = r; writes++; afterWrite?.invoke(); return r
            }
            override suspend fun readContextDeletionResult(request: ArtistContextDeleteRequest, cleanupId: String): ArtistContextDeleteResult? {
                check(!tx.held); reads++; if (failReadback) return null
                return result?.let { readback?.invoke(it) ?: it }
            }
            override suspend fun requestContextDeletionCleanup() { check(!tx.held); check(kotlinx.coroutines.currentCoroutineContext()[ArtistBatchCommitAuthority] == null); schedules++; check(!failSchedule) }
        }
        fun engine(certified: Boolean = true) = ArtistContextDeleteMutator(receipt, store, ArtistBatchLeaseFactory {
            check(!tx.held); captures++; ArtistVerifiedCommitLease(tx, requireNotNull(evidence), { evidence }, { live }, ArtistBatchCommitTarget.from(receipt), purpose)
        }, { live }, { check(!tx.held); check(live) }, certified, { now })
        suspend fun prepare() = engine().prepare(req.libraryId, req.credit, req.albums, req.associationId, req.mbid)
    }
    private suspend fun rejected(block: suspend () -> Unit) {
        try { block(); fail("Expected refusal") } catch (_: IllegalStateException) {} catch (_: CancellationException) {} catch (_: IllegalArgumentException) {}
    }
    @Test fun gateClosedDoesNotRead() = runBlocking {
        val f = Fixture(); assertFalse(ArtistContextDeleteRelease.certified); rejected { f.engine(false).prepare("lib", "Artist", req.albums, "group", mbid) }; assertEquals(0, f.reads)
    }
    @Test fun prepareDoesNotMutateOrSchedule() = runBlocking {
        val f = Fixture(); f.prepare(); assertEquals(initial, f.snapshot); assertEquals(0, f.writes); assertEquals(0, f.schedules); assertEquals(1, f.captures)
    }
    @Test fun deletesOnlyExactGroupAndDeduplicatesJournal() = runBlocking {
        val f = Fixture(); assertEquals(ArtistDeletionCleanupStatus.CLEANUP_PENDING, f.prepare().commit()); assertEquals(listOf(sibling), f.snapshot.associations); assertEquals(listOf(unaffected), f.snapshot.decisions); assertNull(f.snapshot.identity); assertEquals(1, f.result!!.journal.size); assertEquals(asset.assetId, f.result!!.journal.single().assetId); assertEquals(1, f.schedules)
    }
    @Test fun noPhotosDoesNotSchedule() = runBlocking {
        val f = Fixture(); f.snapshot = initial.copy(selections = emptyList(), links = emptyList(), assets = emptyList()); assertEquals(ArtistDeletionCleanupStatus.COMPLETE, f.prepare().commit()); assertEquals(0, f.schedules)
    }
    @Test fun sharedIdentityRowPreserved() = runBlocking {
        val f = Fixture(); f.snapshot = initial.copy(associations = listOf(group, sibling.copy(identityAssociationId = "group"))); f.prepare().commit(); assertEquals(identity, f.snapshot.identity)
    }
    @Test fun subsetOrForeignCreditCannotPrepare() = runBlocking {
        val f = Fixture(); for (r in listOf(req.copy(albums = listOf("a")), req.copy(credit = "artist"), req.copy(libraryId = "SCOPE_ALL"), req.copy(albums = listOf("a", "a")))) rejected { f.engine().prepare(r.libraryId, r.credit, r.albums, r.associationId, r.mbid) }; assertEquals(0, f.reads)
    }
    @Test fun hiddenOwnedAlbumBlocks() = runBlocking {
        val f = Fixture(); f.snapshot = initial.copy(ownedBindings = bindings + bindings.first().copy(albumKey = "hidden")); rejected { f.prepare() }; assertEquals(0, f.writes)
    }
    @Test fun mixedBindingAndOrphanAssociationBlock() = runBlocking {
        val f = Fixture(); val mixed = listOf(bindings.first(), bindings.last().copy(associationId = "sibling")); f.snapshot = initial.copy(visibleBindings = mixed, ownedBindings = mixed); rejected { f.prepare() }; f.snapshot = initial.copy(associations = listOf(sibling)); rejected { f.prepare() }
    }
    @Test fun staleIdentityRevisionBlocksCommit() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.snapshot = initial.copy(identity = identity.copy(savedAtMs = 3)); rejected { t.commit() }; assertEquals(0, f.writes)
    }
    @Test fun changedManualPhotoFocusBlocksCommit() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.snapshot = initial.copy(selections = listOf(selections.first().copy(focusX = .2f), selections.last())); rejected { t.commit() }; assertEquals(0, f.writes)
    }
    @Test fun changedProvenanceAtSameRevisionBlocksCommit() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.snapshot = initial.copy(links = listOf(links.first().copy(attribution = "other"), links.last())); rejected { t.commit() }; assertEquals(0, f.writes)
    }
    @Test fun foreignPhotoOrMissingLinkBlocks() = runBlocking {
        val f = Fixture(); f.snapshot = initial.copy(links = listOf(links.first().copy(confirmedMbid = other), links.last())); rejected { f.prepare() }; f.snapshot = initial.copy(links = emptyList()); rejected { f.prepare() }
    }
    @Test fun changedAssetPathOrMissingAssetBlocks() = runBlocking {
        val f = Fixture(); f.snapshot = initial.copy(assets = listOf(asset.copy(localRelativePath = "../music.mp3"))); rejected { f.prepare() }; f.snapshot = initial.copy(assets = emptyList()); rejected { f.prepare() }
    }
    @Test fun globalContentAssetMbidNotUsedAsOwnership() { assertTrue(artistContextDeleteBeforeAllowed(req, initial)); assertEquals(other, asset.confirmedMbid) }
    @Test fun malformedLegacyDecisionBlocks() = runBlocking {
        val f = Fixture(); f.snapshot = initial.copy(decisions = listOf(chosen.copy(row = chosen.row.copy(contextAlbumKeysJson = null)))); rejected { f.prepare() }; f.snapshot = initial.copy(decisions = listOf(chosen.copy(albums = listOf("z")))); rejected { f.prepare() }
    }
    @Test fun siblingRevisionChangeBlocksCommit() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.snapshot = initial.copy(associations = listOf(group, sibling.copy(updatedAtMs = 9))); rejected { t.commit() }; assertEquals(0, f.writes)
    }
    @Test fun catalogueRevocationConsumesTicket() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.evidence = null; rejected { t.commit() }; f.evidence = ArtistLeaseEvidence(emptyList()); rejected { t.commit() }; assertEquals(0, f.writes)
    }
    @Test fun otherPurposeCannotDelete() = runBlocking {
        val f = Fixture(); f.purpose = ArtistBatchCommitPurpose.CONTEXT_REPLACE; rejected { f.prepare().commit() }; assertEquals(0, f.writes)
    }
    @Test fun expiredConsentCannotDelete() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.now = 120_000_000_001; rejected { t.commit() }; assertEquals(0, f.writes)
    }
    @Test fun consumedAfterSuccessfulCommit() = runBlocking {
        val f = Fixture(); val t = f.prepare(); t.commit(); rejected { t.commit() }; assertEquals(1, f.writes)
    }
    @Test fun uncertainReadbackDoesNotReplay() = runBlocking {
        val f = Fixture(); f.failReadback = true; val t = f.prepare(); rejected { t.commit() }; assertEquals(1, f.writes); assertEquals(1, f.schedules); rejected { t.commit() }; assertEquals(1, f.writes)
    }
    @Test fun postCommitRevocationStillSchedulesBeforeRefusingPublication() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.afterWrite = { f.live = false }; rejected { t.commit() }; assertEquals(1, f.writes); assertEquals(1, f.schedules)
    }
    @Test fun schedulerFailureDoesNotUndoJournal() = runBlocking {
        val f = Fixture(); f.failSchedule = true; assertEquals(ArtistDeletionCleanupStatus.CLEANUP_PENDING, f.prepare().commit()); assertEquals(1, f.result!!.journal.size)
    }
    @Test fun terminalJournalStateAllowedButNotRewrittenReceipt() = runBlocking {
        val f = Fixture(); f.readback = { it.copy(journal = it.journal.map { j -> j.copy(state = "RETAINED_SHARED") }) }; assertEquals(ArtistDeletionCleanupStatus.CLEANUP_PENDING, f.prepare().commit()); val g = Fixture(); g.readback = { it.copy(journal = it.journal.map { j -> j.copy(createdAtMs = 11) }) }; rejected { g.prepare().commit() }; assertEquals(1, g.writes)
    }
    @Test fun incorrectReadbackOfSiblingOrJournalRejected() {
        val r = removed(initial); assertFalse(artistContextDeleteAfterAllowed(req, initial, r.copy(snapshot = r.snapshot.copy(associations = emptyList())), false)); assertFalse(artistContextDeleteAfterAllowed(req, initial, r.copy(journal = emptyList()), false))
    }
    @Test fun orphanProvenanceLinkIsJournalled() = runBlocking {
        val f = Fixture(); f.snapshot = initial.copy(selections = emptyList()); assertEquals(ArtistDeletionCleanupStatus.CLEANUP_PENDING, f.prepare().commit()); assertEquals(1, f.result!!.journal.size)
    }
}
