package org.michimusic.mobile.artist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.data.artist.*

class ArtistContextProfileCommitTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private val profile = ArtistExternalProfile(id, "Artist")
    private val saved = PersistedArtistProfile(profile, false, "identity")
    private val replacement = profile.copy(biography = "New biography")
    private val destination = ArtistContextDestination("lib", setOf(ArtistContextOccurrence("a", "t")))
    private val receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(
        ArtistContextSnapshot("root", 1, 2, 3, "artist"), listOf(destination)), destination, "Artist")
    private val scope = ArtistProfileScope("lib", "Artist", listOf("a"), id)
    private val initial = ArtistContextProfileSnapshot(saved,
        ArtistEnrichmentRecord(libraryId = "lib", creditKey = "artist", albumGroupKey = "identity",
            confirmedMbid = id, profileJson = "old", savedAtMs = 1, staleAfterMs = 100, source = "musicbrainz-manual-selection",
            biographySourceUrl = null, portraitSourceUrl = null, portraitLicense = null,
            portraitLicenseUrl = null, portraitAttribution = null),
        DurableArtistAssociationRecord("lib", "artist", "group", "identity", 1, 1),
        listOf(ArtistAlbumCreditBindingRecord("lib", "a", "artist", "group", "EXPLICIT", 1)), emptyList())
    private class Transaction : ArtistLeaseCatalogueTransaction {
        @Volatile var held = false
        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            check(!held); held = true
            try { return block() } finally { held = false }
        }
    }
    private inner class Fixture {
        val tx = Transaction()
        var live = true
        var rows: ArtistLeaseEvidence? = ArtistLeaseEvidence(emptyList())
        var snapshot: ArtistContextProfileSnapshot? = initial
        var writes = 0
        var reads = 0
        var captures = 0
        var checks = 0
        var afterWrite: (() -> Unit)? = null
        var purpose: ArtistBatchCommitPurpose? = null
        var failCapture = false
        val store = object : ArtistContextProfileCommitStore {
            override suspend fun readContextProfile(scope: ArtistProfileScope): ArtistContextProfileSnapshot? {
                check(!tx.held); reads++; return snapshot
            }
            override suspend fun commitContextProfile(scope: ArtistProfileScope, root: String, epoch: Long,
                expected: ArtistContextProfileSnapshot, replacement: ArtistExternalProfile): ArtistContextProfileSnapshot {
                check(tx.held)
                requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.CONTEXT_PROFILE,
                    scope.libraryId, scope.credit, scope.albumIds, root, epoch)
                check(snapshot == expected)
                writes++
                val result = expected.copy(saved = expected.saved.copy(profile = replacement, stale = false, profilePersisted = true),
                    identity = expected.identity.copy(profileJson = "new", savedAtMs = 2))
                snapshot = result
                afterWrite?.invoke()
                return result
            }
        }
        fun engine(certified: Boolean = true) = ArtistContextProfileRefresh(receipt, store,
            ArtistBatchLeaseFactory {
                check(!tx.held); captures++
                if (failCapture) null else ArtistVerifiedCommitLease(tx, requireNotNull(rows), { rows }, { live },
                    ArtistBatchCommitTarget.from(receipt), purpose)
            }, { live }, { check(!tx.held); checks++; check(live) }, certified)
    }
    private suspend fun rejected(block: suspend () -> Unit) {
        try { block(); fail("Expected refusal") } catch (_: IllegalStateException) {} catch (_: ArtistBatchLeaseRevoked) {}
    }
    @Test fun gateClosedDoesNotReadOrCapture() = runBlocking {
        val f = Fixture(); assertFalse(ArtistContextProfileRelease.certified)
        rejected { f.engine(false).prepare(saved) }; assertEquals(0, f.reads); assertEquals(0, f.captures)
    }
    @Test fun captureAndReadbackOutsideTransaction() = runBlocking {
        val f = Fixture(); val ticket = f.engine().prepare(saved)
        assertEquals(1, f.reads); assertEquals(1, f.captures); assertFalse(f.tx.held)
        ticket.commit(replacement); assertEquals(1, f.writes); assertEquals(2, f.reads); assertFalse(f.tx.held)
    }
    @Test fun changedProfileBeforeProviderRejected() = runBlocking {
        val f = Fixture(); f.snapshot = initial.copy(saved = saved.copy(stale = true))
        rejected { f.engine().prepare(saved) }; assertEquals(0, f.captures)
    }
    @Test fun absentDirectEvidenceRejected() = runBlocking {
        val f = Fixture(); f.snapshot = null
        rejected { f.engine().prepare(saved) }; assertEquals(0, f.captures)
    }
    @Test fun failedCatalogueCaptureDoesNotWrite() = runBlocking {
        val f = Fixture(); f.failCapture = true
        rejected { f.engine().prepare(saved) }; assertEquals(0, f.writes)
    }
    @Test fun sameMbidDifferentAssociationRejected() = runBlocking {
        val f = Fixture(); val t = f.engine().prepare(saved)
        f.snapshot = initial.copy(association = initial.association.copy(associationId = "other"))
        rejected { t.commit(replacement) }; assertEquals(0, f.writes)
    }
    @Test fun identicalProfileNewRevisionRejected() = runBlocking {
        val f = Fixture(); val t = f.engine().prepare(saved)
        f.snapshot = initial.copy(identity = initial.identity.copy(savedAtMs = 7))
        rejected { t.commit(replacement) }; assertEquals(0, f.writes)
    }
    @Test fun bindingEvidenceChangedRejected() = runBlocking {
        val f = Fixture(); val t = f.engine().prepare(saved)
        f.snapshot = initial.copy(bindings = initial.bindings.map { it.copy(confirmedAtMs = 9) })
        rejected { t.commit(replacement) }; assertEquals(0, f.writes)
    }
    @Test fun catalogueRevokedDuringProviderRejected() = runBlocking {
        val f = Fixture(); val t = f.engine().prepare(saved); f.rows = null
        rejected { t.commit(replacement) }; assertEquals(0, f.writes); assertFalse(f.tx.held)
    }
    @Test fun sessionRevokedDuringProviderRejected() = runBlocking {
        val f = Fixture(); val t = f.engine().prepare(saved); f.live = false
        rejected { t.commit(replacement) }; assertEquals(0, f.writes)
    }
    @Test fun unrelatedPurposeCannotWrite() = runBlocking {
        val f = Fixture(); f.purpose = ArtistBatchCommitPurpose.PROFILE
        val t = f.engine().prepare(saved); rejected { t.commit(replacement) }; assertEquals(0, f.writes)
    }
    @Test fun differentMbidRejectedBeforeWrite() = runBlocking {
        val f = Fixture(); val t = f.engine().prepare(saved)
        rejected { t.commit(replacement.copy(mbid = "22222222-2222-4222-8222-222222222222")) }; assertEquals(0, f.writes)
    }
    @Test fun ticketCannotBeReusedAfterSuccessOrFailure() = runBlocking {
        val f = Fixture(); val t = f.engine().prepare(saved); t.commit(replacement)
        rejected { t.commit(replacement) }; assertEquals(1, f.writes)
        val g = Fixture(); val failed = g.engine().prepare(saved); g.live = false
        rejected { failed.commit(replacement) }; g.live = true
        rejected { failed.commit(replacement) }; assertEquals(0, g.writes)
    }
    @Test fun uncertainReadbackDoesNotRetryCommit() = runBlocking {
        val f = Fixture(); val t = f.engine().prepare(saved); f.afterWrite = { f.snapshot = null }
        rejected { t.commit(replacement) }; rejected { t.commit(replacement) }; assertEquals(1, f.writes)
    }
    @Test fun readbackRejectsChangedResolutionAndIdentityMembership() {
        val after = initial.copy(saved = saved.copy(profile = replacement), identity = initial.identity.copy(savedAtMs = 2))
        assertTrue(artistContextProfileReadbackMatches(initial, after, after, replacement))
        val changed = after.copy(identity = after.identity.copy(albumIdsJson = "[\"foreign\"]"))
        assertFalse(artistContextProfileReadbackMatches(initial, changed, changed, replacement))
        val resolution = ArtistAssociationResolutionRecord("lib", "artist", "hash", "identity", id, "EXPLICIT", 2)
        val conflict = after.copy(resolutions = listOf(resolution))
        assertFalse(artistContextProfileReadbackMatches(initial, conflict, conflict, replacement))
    }
    @Test fun snapshotRejectsForeignRowsAndIncompleteBindings() {
        assertTrue(artistContextProfileSnapshotMatches(scope, initial))
        assertFalse(artistContextProfileSnapshotMatches(scope, initial.copy(identity = initial.identity.copy(libraryId = "nas"))))
        assertFalse(artistContextProfileSnapshotMatches(scope, initial.copy(bindings = emptyList())))
        assertFalse(artistContextProfileSnapshotMatches(scope, initial.copy(bindings = initial.bindings.map { it.copy(creditKey = "other") })))
        assertFalse(artistContextProfileSnapshotMatches(scope, initial.copy(saved = saved.copy(needsConfirmation = true))))
    }
    @Test fun configuredWrapperCannotBypassPreparedTicket() = runBlocking {
        val f = Fixture()
        var legacyWrites = 0
        val delegate = object : ArtistEnrichmentSelectionStore, ArtistProfileRefreshStore {
            override suspend fun load(libraryId: String, credit: String, albumIds: List<String>) = saved
            override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile) { legacyWrites++ }
            override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) { legacyWrites++ }
            override suspend fun refreshProfile(libraryId: String, credit: String, associationId: String, profile: ArtistExternalProfile) { legacyWrites++ }
        }
        val wrapper = ArtistContextualSelectionStore(delegate, receipt, f.engine()) {}
        rejected { wrapper.refreshProfile("lib", "Artist", "identity", replacement) }
        val ticket = requireNotNull(wrapper.prepareContextProfileRefresh(saved))
        f.rows = null
        rejected { ticket.commit(replacement) }
        rejected { wrapper.refreshProfile("lib", "Artist", "identity", replacement) }
        assertEquals(0, legacyWrites); assertEquals(0, f.writes)
    }

}
