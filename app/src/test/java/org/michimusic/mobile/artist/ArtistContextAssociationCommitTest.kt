package org.michimusic.mobile.artist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.data.artist.*

class ArtistContextAssociationCommitTest {
    private val sourceMbid = "11111111-1111-4111-8111-111111111111"
    private val targetMbid = "22222222-2222-4222-8222-222222222222"
    private val dest = ArtistContextDestination("lib", setOf(ArtistContextOccurrence("a", "t1"), ArtistContextOccurrence("b", "t2"), ArtistContextOccurrence("c", "t3")))
    private val receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(ArtistContextSnapshot("root", 1, 2, 3, "artist"), listOf(dest)), dest, "Artist")
    private fun identity(id: String, mbid: String) = ArtistContextAssociationRows(
        DurableArtistAssociationRecord("lib", "artist", id, id, 1, 1),
        ArtistEnrichmentRecord("lib", "artist", id, mbid, "profile-$id", 1, 100, "manual", null, null, null, null, null))
    private fun binding(a: String, id: String, time: Long = 1, evidence: String = "USER_EXPLICIT_BINDING") =
        ArtistAlbumCreditBindingRecord("lib", a, "artist", id, evidence, time)
    private fun decision(albums: List<String>, id: String = "source", mbid: String = sourceMbid, time: Long = 2): ArtistContextExactDecision =
        ArtistContextExactDecision(ArtistAssociationResolutionRecord("lib", "artist", artistContextAssociationFingerprint(albums), id, mbid,
            "USER_EXPLICIT_CHOICE", time, albums.joinToString(prefix = "[\"", separator = "\",\"", postfix = "\"]")), albums)
    private val initial = ArtistContextAssociationSnapshot(mapOf("source" to identity("source", sourceMbid), "target" to identity("target", targetMbid)),
        listOf(binding("a", "source"), binding("b", "target"), binding("c", "source")), listOf(decision(listOf("a", "b")), decision(listOf("c"))))
    private fun replace(selected: List<String> = listOf("a")) = ArtistContextAssociationRequest("lib", "Artist", dest.albumIds, selected, "source", "target", targetMbid, ArtistContextAssociationMode.REPLACE)
    private fun resolve() = ArtistContextAssociationRequest("lib", "Artist", dest.albumIds, dest.albumIds, null, "target", targetMbid, ArtistContextAssociationMode.RESOLVE_VIEW)
    private fun after(r: ArtistContextAssociationRequest, before: ArtistContextAssociationSnapshot): ArtistContextAssociationSnapshot = when (r.mode) {
        ArtistContextAssociationMode.REPLACE -> before.copy(bindings = before.bindings.map { if (it.albumKey in r.selectedAlbums) binding(it.albumKey, r.targetId, 9, "USER_EXPLICIT_REPLACEMENT") else it },
            decisions = before.decisions.filterNot { d -> d.albums.any { it in r.selectedAlbums } })
        ArtistContextAssociationMode.RESOLVE_VIEW -> before.copy(decisions = before.decisions.filterNot { it.albums.toSet() == r.visibleAlbums.toSet() } + decision(r.visibleAlbums, r.targetId, r.targetMbid, 9))
    }
    private class Transaction : ArtistLeaseCatalogueTransaction {
        @Volatile var held = false
        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            check(!held); held = true
            try { return block() } finally { held = false }
        }
    }
    private inner class Fixture {
        val tx = Transaction(); var state: ArtistContextAssociationSnapshot? = initial
        var rows: ArtistLeaseEvidence? = ArtistLeaseEvidence(emptyList()); var live = true
        var writes = 0; var reads = 0; var purpose: ArtistBatchCommitPurpose? = null
        var afterWrite: (() -> Unit)? = null
        val store = object : ArtistContextAssociationCommitStore {
            override suspend fun readContextAssociation(request: ArtistContextAssociationRequest): ArtistContextAssociationSnapshot? {
                check(!tx.held); reads++; return state
            }
            override suspend fun commitContextAssociation(request: ArtistContextAssociationRequest, root: String, epoch: Long, expected: ArtistContextAssociationSnapshot): ArtistContextAssociationResult {
                check(tx.held); requireArtistBatchCommitTarget(request.purpose(), request.libraryId, request.credit, request.visibleAlbums, root, epoch)
                check(state == expected && artistContextAssociationBeforeAllowed(request, expected))
                val result = after(request, expected); check(artistContextAssociationAfterAllowed(request, expected, result))
                state = result; writes++; afterWrite?.invoke()
                return ArtistContextAssociationResult(result, PersistedArtistProfile(ArtistExternalProfile(targetMbid, "Artist"), false, "target", needsConfirmation = result.bindings.any { it.associationId != "target" }))
            }
        }
        fun engine(certified: Boolean = true) = ArtistContextAssociationMutator(receipt, store, ArtistBatchLeaseFactory {
            check(!tx.held); ArtistVerifiedCommitLease(tx, requireNotNull(rows), { rows }, { live }, ArtistBatchCommitTarget.from(receipt), purpose)
        }, { live }, { check(!tx.held); check(live) }, certified)
        suspend fun prepare(r: ArtistContextAssociationRequest = replace()) = engine().prepare(r.libraryId, r.credit, r.selectedAlbums, r.sourceId, r.targetId, r.targetMbid, r.mode)
    }
    private suspend fun rejected(block: suspend () -> Unit) {
        try { block(); fail("Expected refusal") } catch (_: IllegalStateException) {} catch (_: ArtistBatchLeaseRevoked) {}
    }
    @Test fun gateClosedDoesNotRead() = runBlocking {
        val f = Fixture(); assertFalse(ArtistContextAssociationRelease.certified)
        rejected { f.engine(false).prepare("lib", "Artist", listOf("a"), "source", "target", targetMbid, ArtistContextAssociationMode.REPLACE) }; assertEquals(0, f.reads)
    }
    @Test fun replacementOnlyTouchesSelectedAndOverlappingDecision() = runBlocking {
        val f = Fixture(); val saved = f.prepare().commit(); val actual = f.state!!
        assertEquals(initial.identities, actual.identities); assertEquals(listOf(binding("a", "target", 9, "USER_EXPLICIT_REPLACEMENT"), initial.bindings[1], initial.bindings[2]), actual.bindings)
        assertEquals(listOf(initial.decisions[1]), actual.decisions); assertTrue(saved.needsConfirmation); assertEquals(1, f.writes)
    }
    @Test fun movingLastSourceBindingKeepsSourceIdentity() = runBlocking {
        val f = Fixture(); val saved = f.prepare(replace(listOf("a", "c"))).commit()
        assertEquals(initial.identities, f.state!!.identities); assertFalse(saved.needsConfirmation); assertTrue(f.state!!.decisions.isEmpty())
    }
    @Test fun resolutionChangesViewOnly() = runBlocking {
        val f = Fixture(); val saved = f.prepare(resolve()).commit(); val actual = f.state!!
        assertEquals(initial.bindings, actual.bindings); assertEquals(initial.identities, actual.identities)
        assertEquals(initial.decisions + decision(dest.albumIds, "target", targetMbid, 9), actual.decisions); assertTrue(saved.needsConfirmation)
    }
    @Test fun resolutionUpdatesOnlyExactExistingDecision() {
        val r = resolve(); val before = initial.copy(decisions = initial.decisions + decision(dest.albumIds))
        assertTrue(artistContextAssociationAfterAllowed(r, before, after(r, before))); assertFalse(artistContextAssociationAfterAllowed(r, before, before))
    }
    @Test fun sameMbidRefused() {
        val changed = initial.copy(identities = initial.identities + ("source" to identity("source", targetMbid)))
        assertFalse(artistContextAssociationBeforeAllowed(replace(), changed)); assertFalse(artistContextAssociationBeforeAllowed(resolve(), changed))
    }
    @Test fun invalidSelectionRefused() = runBlocking {
        val f = Fixture(); rejected { f.prepare(replace(listOf("foreign"))) }; rejected { f.prepare(replace(listOf("a", "a"))) }
        assertEquals(0, f.reads); assertFalse(artistContextAssociationRequestValid(replace().copy(libraryId = " SCOPE_ALL "))); rejected { f.prepare(replace(listOf("b"))) }; rejected { f.prepare(replace(listOf("a", "b"))) }; assertEquals(0, f.writes)
    }
    @Test fun partialAndDuplicateBindingsRefused() {
        assertFalse(artistContextAssociationBeforeAllowed(replace(), initial.copy(bindings = initial.bindings.dropLast(1))))
        assertFalse(artistContextAssociationBeforeAllowed(resolve(), initial.copy(bindings = listOf(initial.bindings[0], initial.bindings[0], initial.bindings[2]))))
    }
    @Test fun malformedDecisionAndLegacyScopeRefused() {
        val d = initial.decisions.first()
        for (invalid in listOf(d.copy(row = d.row.copy(contextAlbumKeysJson = null)), d.copy(albums = listOf("c")), d.copy(albums = listOf("a", "a")), d.copy(row = d.row.copy(libraryId = "other"))))
            assertFalse(artistContextAssociationBeforeAllowed(replace(), initial.copy(decisions = listOf(invalid))))
    }
    @Test fun decisionOverflowRefused() {
        assertFalse(artistContextAssociationBeforeAllowed(replace(), initial.copy(decisions = (1..513).map { decision(listOf("x$it")) })))
    }
    @Test fun readbackRejectsSiblingChangeAndUnexpectedDecisionRemoval() {
        val r = replace(); val a = after(r, initial)
        assertFalse(artistContextAssociationAfterAllowed(r, initial, a.copy(bindings = a.bindings.map { if (it.albumKey == "c") it.copy(confirmedAtMs = 10) else it })))
        assertFalse(artistContextAssociationAfterAllowed(r, initial, a.copy(decisions = emptyList())))
        assertFalse(artistContextAssociationAfterAllowed(r, initial, a.copy(identities = a.identities - "source")))
    }
    @Test fun resolutionCannotRebindOrDeleteSiblingDecisions() {
        val r = resolve(); val a = after(r, initial)
        assertFalse(artistContextAssociationAfterAllowed(r, initial, a.copy(bindings = a.bindings.map { it.copy(associationId = "target") })))
        assertFalse(artistContextAssociationAfterAllowed(r, initial, a.copy(decisions = a.decisions.takeLast(1))))
    }
    @Test fun concurrentOriginIdentityChangeRejectsCommit() = runBlocking {
        val f = Fixture(); val t = f.prepare(); val s = initial.identities.getValue("source")
        f.state = initial.copy(identities = initial.identities + ("source" to s.copy(identity = s.identity.copy(savedAtMs = 2))))
        rejected { t.commit() }; assertEquals(0, f.writes)
    }
    @Test fun concurrentDecisionChangeRejectsCommit() = runBlocking {
        val f = Fixture(); val t = f.prepare(resolve()); f.state = initial.copy(decisions = emptyList()); rejected { t.commit() }; assertEquals(0, f.writes)
    }
    @Test fun purposeCannotBeExchanged() = runBlocking {
        val f = Fixture(); f.purpose = ArtistBatchCommitPurpose.CONTEXT_RESOLUTION
        val t = f.prepare(); rejected { t.commit() }; assertEquals(0, f.writes)
        val g = Fixture(); g.purpose = ArtistBatchCommitPurpose.CONTEXT_REPLACE
        val u = g.prepare(resolve()); rejected { u.commit() }; assertEquals(0, g.writes)
    }
    @Test fun catalogueRevocationBeforeCommit() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.rows = null; rejected { t.commit() }; assertEquals(0, f.writes); assertFalse(f.tx.held)
    }
    @Test fun lostReadbackConsumesTicket() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.afterWrite = { f.state = null }; rejected { t.commit() }; rejected { t.commit() }; assertEquals(1, f.writes)
    }
    @Test fun revocationAfterCommitDoesNotRetry() = runBlocking {
        val f = Fixture(); val t = f.prepare(); f.afterWrite = { f.live = false }; rejected { t.commit() }; f.live = true; rejected { t.commit() }; assertEquals(1, f.writes)
    }
    @Test fun reloadMixedViewDoesNotPromoteToConfirmedMembership() = runBlocking {
        val f = Fixture()
        val profile = PersistedArtistProfile(ArtistExternalProfile(targetMbid, "Artist"), false, "target")
        rejected { f.engine().reviewLoaded("lib", "Artist", dest.albumIds, profile) }
        f.state = initial.copy(decisions = initial.decisions + decision(dest.albumIds, "target", targetMbid))
        val reviewed = f.engine().reviewLoaded("lib", "Artist", dest.albumIds, profile)
        assertTrue(reviewed.needsConfirmation); assertEquals(0, f.writes)
        f.state = null
        rejected { f.engine().reviewLoaded("lib", "Artist", dest.albumIds, profile) }
    }
    @Test fun configuredWrapperDoesNotFallback() = runBlocking {
        var legacy = 0; val f = Fixture()
        val delegate = object : ArtistEnrichmentSelectionStore, ArtistMembershipReplacementStore, ArtistAssociationResolutionStore {
            override suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile? = null
            override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile) {}
            override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) {}
            override suspend fun replaceAlbumBindings(libraryId: String, credit: String, albumIds: List<String>, expectedCurrentAssociationId: String, replacementAssociationId: String, replacementMbid: String): PersistedArtistProfile { legacy++; error("legacy") }
            override suspend fun ambiguousAssociations(libraryId: String, credit: String, albumIds: List<String>): List<ArtistAssociationCandidate> = emptyList()
            override suspend fun resolveAssociation(libraryId: String, credit: String, albumIds: List<String>, chosenAssociationGroupKey: String, chosenMbid: String): PersistedArtistProfile { legacy++; error("legacy") }
        }
        val wrapper = ArtistContextualSelectionStore(delegate, receipt, contextualAssociation = f.engine(false)) {}
        rejected { wrapper.replaceAlbumBindings("lib", "Artist", listOf("a"), "source", "target", targetMbid) }
        rejected { wrapper.resolveAssociation("lib", "Artist", dest.albumIds, "target", targetMbid) }
        assertEquals(0, legacy); assertEquals(0, f.writes)
    }
}
