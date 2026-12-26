package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistIdentityResolutionAndMergeTest {

    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var coordinator: ArtistIdentityMergeCoordinator

    @Before
    fun setUp() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, ArtistEnrichmentCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        coordinator = ArtistIdentityMergeCoordinator(
            dao = db.artistIdentityDao(),
            enrichmentDao = db.artistEnrichmentDao(),
        ) { 1_000L }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `NFD diacritic folding matches Bjork and Björk for discovery without auto merge`() {
        assertEquals("bjork", ArtistIdentityResolutionEngine.discoveryKey("Björk"))
        assertEquals("bjork", ArtistIdentityResolutionEngine.discoveryKey("Bjork"))
        assertEquals("aha", ArtistIdentityResolutionEngine.discoveryKey("a-ha"))
        assertEquals("aha", ArtistIdentityResolutionEngine.discoveryKey("A-ha"))
        assertEquals("jose", ArtistIdentityResolutionEngine.discoveryKey("José"))
    }

    @Test
    fun `non-MBID a-ha with structured album and track match yields ALTA_CONFIANZA artist profile level`() {
        val local = ArtistLocalEvidenceInput(
            libraryId = "lib_device_local",
            literalCredit = "a-ha",
            albumTitles = setOf("Hunting High and Low"),
            trackTitles = setOf("Take On Me", "The Sun Always Shines"),
            trackDurationsMs = listOf(225_000L, 306_000L),
            embeddedArtistMbids = emptySet(),
            embeddedRecordingMbids = emptySet(),
            embeddedReleaseMbids = emptySet(),
            hasVerifiedLocalOwner = true,
        )
        val cand = ArtistExternalCandidateInput(
            mbid = "7364dea6-ca9a-48e3-be01-b44ad0d19852",
            name = "a-ha",
            artistType = "Group",
            country = "NO",
            releaseGroupTitles = setOf("Hunting High & Low"),
            recordingTitles = setOf("Take on Me"),
        )
        val decision = ArtistIdentityResolutionEngine.classify(local, listOf(cand))
        assertEquals(ArtistIdentityResolutionClass.ALTA_CONFIANZA, decision.resolutionClass)
        assertEquals(ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED, decision.evidenceLevel)
        assertEquals(cand.mbid, decision.proposedMbid)
    }

    @Test
    fun `collaborations homonyms and transient errors never auto merge or report SIN_FUENTE`() {
        val collab = ArtistLocalEvidenceInput(
            libraryId = "lib_device_local",
            literalCredit = "a-ha feat. Guest",
            albumTitles = setOf("Test"),
            trackTitles = setOf("Song"),
            trackDurationsMs = listOf(200_000L),
            embeddedArtistMbids = emptySet(),
            embeddedRecordingMbids = emptySet(),
            embeddedReleaseMbids = emptySet(),
            hasVerifiedLocalOwner = true,
        )
        assertEquals(
            ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO,
            ArtistIdentityResolutionEngine.classify(collab, emptyList()).resolutionClass,
        )

        val unowned = collab.copy(literalCredit = "a-ha", hasVerifiedLocalOwner = false)
        assertEquals(
            ArtistIdentityResolutionClass.BLOQUEADA,
            ArtistIdentityResolutionEngine.classify(unowned, emptyList()).resolutionClass,
        )

        val clean = collab.copy(literalCredit = "a-ha")
        assertEquals(
            ArtistIdentityResolutionClass.ERROR_TEMPORAL,
            ArtistIdentityResolutionEngine.classify(clean, emptyList(), networkAttemptFailed = true).resolutionClass,
        )
        assertEquals(
            ArtistIdentityResolutionClass.SIN_FUENTE,
            ArtistIdentityResolutionEngine.classify(clean, emptyList(), networkAttemptFailed = false).resolutionClass,
        )
    }

    @Test
    fun `reversible offline merge preserves all 4 occurrences alias search and CAS delta undo`() = runBlocking {
        val preview = coordinator.buildPreview(
            libraryId = "lib_device_local",
            preferredName = "a-ha",
            credits = listOf(
                ArtistMergeCreditInput("a-ha", 3),
                ArtistMergeCreditInput("A-ha", 1),
            ),
            accreditation = null, // offline SOLO_LOCAL — zero pseudo-MBID!
            catalogueEpoch = 7L,
        )!!
        assertTrue(preview.isLocalOnly)
        assertNull(preview.externalMbid)
        assertEquals(4, preview.totalOccurrences)

        val committed = coordinator.commitMerge(preview, catalogueEpoch = 7L)
        assertTrue(committed is ArtistMergeCommitResult.Applied)
        val applied = committed as ArtistMergeCommitResult.Applied
        assertEquals(2, applied.mergedCredits)
        assertEquals(4, applied.preservedOccurrences)

        // Searching by either alias finds the unified identity.
        assertEquals(setOf(applied.targetIdentityId), coordinator.searchIdentityIds("lib_device_local", "A-ha"))
        assertEquals(setOf(applied.targetIdentityId), coordinator.searchIdentityIds("lib_device_local", "a-ha"))

        // Undo cleanly restores prior state and removes the empty target group.
        val undone = coordinator.undoMerge(applied.journalId)
        assertTrue(undone is ArtistUndoResult.Undone)
        assertTrue(db.artistIdentityDao().getAliases("lib_device_local").isEmpty())
        assertTrue(db.artistIdentityDao().getGroups("lib_device_local").isEmpty())

        // Second undo is rejected cleanly.
        assertTrue(coordinator.undoMerge(applied.journalId) is ArtistUndoResult.Conflict)
    }

    @Test
    fun `commitMergeAtomic rejects overwriting existing group when expectedGroupRevision is null and alias CAS mismatch`() = runBlocking {
        val dao = db.artistIdentityDao()
        val preview1 = coordinator.buildPreview(
            libraryId = "lib_device_local",
            preferredName = "Existing Group",
            credits = listOf(ArtistMergeCreditInput("Alpha", 2)),
            existingTargetIdentityId = "aid_fixed",
            catalogueEpoch = 1L,
        )!!
        assertTrue(coordinator.commitMerge(preview1, catalogueEpoch = 1L) is ArtistMergeCommitResult.Applied)

        // Direct DAO call simulating a stale preview assuming group did not exist (expectedGroupRevision = null).
        val staleGroup = org.michimusic.data.artist.ArtistIdentityGroupRecord(
            libraryId = "lib_device_local",
            identityId = "aid_fixed",
            preferredName = "Hijacked Name",
            externalMbid = null,
            origin = "LOCAL_USER_MERGED",
            provenance = "stale",
            evidenceLevel = "LOCAL_ONLY",
            userLocked = false,
            revision = 1L,
            updatedAtMs = 999L,
        )
        val staleJournal = org.michimusic.data.artist.ArtistIdentityMergeJournalRecord(
            journalId = "amj_stale",
            libraryId = "lib_device_local",
            targetIdentityId = "aid_fixed",
            beforeBindingsJson = "[]",
            afterBindingsJson = "[]",
            affectedManualSlotsJson = "[]",
            catalogueEpoch = 1L,
            status = "APPLIED",
            createdAtMs = 999L,
        )
        val overwritten = dao.commitMergeAtomic(
            group = staleGroup,
            expectedGroupRevision = null,
            expectedAliasRevisions = mapOf("Alpha" to null),
            aliases = listOf(org.michimusic.data.artist.ArtistIdentityAliasRecord("lib_device_local", "Alpha", "Alpha", "aid_fixed", 9, revision = 1L)),
            journal = staleJournal,
        )
        assertFalse(overwritten)
        assertEquals("Existing Group", dao.getGroup("lib_device_local", "aid_fixed")?.preferredName)
    }

    @Test
    fun `undoMerge recreates deleted prior group via snapshot without FK crash and rejects empty journal`() = runBlocking {
        val dao = db.artistIdentityDao()
        // First merge puts "a-ha" under group G1.
        val g1Preview = coordinator.buildPreview(
            libraryId = "lib_device_local",
            preferredName = "a-ha Original",
            credits = listOf(ArtistMergeCreditInput("a-ha", 3)),
            existingTargetIdentityId = "aid_g1",
            catalogueEpoch = 1L,
        )!!
        assertTrue(coordinator.commitMerge(g1Preview, catalogueEpoch = 1L) is ArtistMergeCommitResult.Applied)

        // Second merge moves "a-ha" from G1 into G2 (snapshots G1 inside beforeBindingsJson).
        val g2Preview = coordinator.buildPreview(
            libraryId = "lib_device_local",
            preferredName = "a-ha Unified",
            credits = listOf(ArtistMergeCreditInput("a-ha", 3)),
            existingTargetIdentityId = "aid_g2",
            catalogueEpoch = 2L,
        )!!
        val appliedG2 = coordinator.commitMerge(g2Preview, catalogueEpoch = 2L) as ArtistMergeCommitResult.Applied

        // Simulate G1 being deleted externally after the move.
        dao.deleteGroup("lib_device_local", "aid_g1")
        assertEquals(null, dao.getGroup("lib_device_local", "aid_g1"))

        // Undo G2 must recreate G1 from previousGroupSnapshot and restore "a-ha" cleanly (no FK exception!).
        val undoG2 = coordinator.undoMerge(appliedG2.journalId)
        assertTrue(undoG2 is ArtistUndoResult.Undone)
        assertEquals("a-ha Original", dao.getGroup("lib_device_local", "aid_g1")?.preferredName)
        assertEquals("aid_g1", dao.getAliasesByCreditKeys("lib_device_local", listOf("a-ha")).single().identityId)

        // Empty expectedAfterKeysAndRevs must always fail closed.
        assertFalse(
            dao.undoMergeAtomic(
                journalId = appliedG2.journalId,
                libraryId = "lib_device_local",
                targetIdentityId = "aid_g2",
                expectedAfterKeysAndRevs = emptyMap(),
                restoreAliases = emptyList(),
                deleteCreditKeys = emptyList(),
                undoneAtMs = 1_000L,
            ),
        )
    }

    @Test
    fun `bare UUID without accreditation and stale preview revisions or epoch are rejected`() = runBlocking {
        // Forged preview carrying a bare UUID with null accreditation must be rejected.
        val localPreview = coordinator.buildPreview(
            libraryId = "lib_device_local",
            preferredName = "a-ha",
            credits = listOf(ArtistMergeCreditInput("a-ha", 3)),
            catalogueEpoch = 5L,
        )!!
        val forged = localPreview.copy(
            externalMbid = "7364dea6-ca9a-48e3-be01-b44ad0d19852",
            isLocalOnly = false,
            accreditation = null,
        )
        assertTrue(coordinator.commitMerge(forged, catalogueEpoch = 5L) is ArtistMergeCommitResult.Rejected)

        // Valid accreditation with wrong library or NONE evidence must be rejected at preview time.
        val validMbid = "7364dea6-ca9a-48e3-be01-b44ad0d19852"
        val badLib = ArtistExternalMbidAccreditation(
            libraryId = "other_lib",
            mbid = validMbid,
            provenance = ArtistExternalMbidProvenance.MUSICBRAINZ_ARTIST_PROFILE,
            receipt = ArtistExternalMbidReceipt("rcpt-1", "other_lib", validMbid, ArtistExternalMbidProvenance.MUSICBRAINZ_ARTIST_PROFILE, 100L),
            evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
        )
        assertNull(coordinator.buildPreview("lib_device_local", "a-ha", listOf(ArtistMergeCreditInput("a-ha", 3)), accreditation = badLib, catalogueEpoch = 5L))

        val noneEvidence = badLib.copy(
            libraryId = "lib_device_local",
            receipt = badLib.receipt.copy(libraryId = "lib_device_local"),
            evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
        )
        assertNull(coordinator.buildPreview("lib_device_local", "a-ha", listOf(ArtistMergeCreditInput("a-ha", 3)), accreditation = noneEvidence, catalogueEpoch = 5L))

        // Valid accredited merge succeeds and rejects mismatched epoch on commit.
        val good = noneEvidence.copy(evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED)
        val goodPreview = coordinator.buildPreview("lib_device_local", "a-ha", listOf(ArtistMergeCreditInput("a-ha", 3)), accreditation = good, catalogueEpoch = 5L)!!
        assertTrue(coordinator.commitMerge(goodPreview, catalogueEpoch = 6L) is ArtistMergeCommitResult.Rejected)
        assertTrue(coordinator.commitMerge(goodPreview, catalogueEpoch = 5L) is ArtistMergeCommitResult.Applied)

        // Reusing the same preview after commit must fail CAS (never rebases to live revisions).
        assertTrue(coordinator.commitMerge(goodPreview, catalogueEpoch = 5L) is ArtistMergeCommitResult.Rejected)
    }
}
