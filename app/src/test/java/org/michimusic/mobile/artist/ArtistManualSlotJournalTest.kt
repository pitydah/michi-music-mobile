package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistArtworkAssetRecord
import org.michimusic.data.artist.ArtistArtworkLinkRecord
import org.michimusic.data.artist.ArtistArtworkSelectionRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistEnrichmentRecord
import org.michimusic.data.artist.ArtistIdentityMergeJournalRecord
import org.michimusic.data.cache.MichiDatabase
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistManualSlotJournalTest {
    private lateinit var ctx: Context
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var coordinator: ArtistIdentityMergeCoordinator
    private val json = Json { ignoreUnknownKeys = true }
    private val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
    private val mbid = "7364dea6-ca9a-48e3-be01-b44ad0d19852"
    private val mbid2 = "11111111-2222-4333-8444-555555555555"

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, ArtistEnrichmentCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        coordinator = ArtistIdentityMergeCoordinator(
            dao = db.artistIdentityDao(),
            enrichmentDao = db.artistEnrichmentDao(),
            clock = { 20_000L },
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun seedAsset(assetId: String = "asset-1", targetMbid: String = mbid) {
        db.artistEnrichmentDao().putArtworkAsset(
            ArtistArtworkAssetRecord(
                assetId = assetId,
                confirmedMbid = targetMbid,
                verifiedQid = null,
                source = "COMMONS",
                sourcePageUrl = "https://commons.wikimedia.org/wiki/File:$assetId.jpg",
                imageUrl = "https://upload.wikimedia.org/$assetId.jpg",
                localRelativePath = "artist/$assetId.jpg",
                sha256 = "sha-$assetId",
                mimeType = "image/jpeg",
                width = 800,
                height = 800,
                licenseId = "CC-BY-SA-4.0",
                licenseUrl = "https://creativecommons.org/licenses/by-sa/4.0/",
                attribution = "Author",
                evidence = "USER_EXPLICIT",
                downloadedAtMs = 1_000L,
            ),
        )
    }

    @Test
    fun `e2e aha merge captures V2 journal and undo preserves later manual edits`() = runBlocking {
        db.artistEnrichmentDao().put(
            ArtistEnrichmentRecord(
                libraryId = libId,
                creditKey = "a-ha",
                albumGroupKey = "assoc-1",
                confirmedMbid = mbid,
                profileJson = """{"bio":"Initial"}""",
                savedAtMs = 1_000L,
                staleAfterMs = 99_999L,
                source = "MUSICBRAINZ",
                biographySourceUrl = "https://musicbrainz.org/artist/$mbid",
                portraitSourceUrl = null,
                portraitLicense = null,
                portraitLicenseUrl = null,
                portraitAttribution = null,
            ),
        )
        seedAsset("asset-1")
        db.artistEnrichmentDao().putArtworkSelection(
            ArtistArtworkSelectionRecord(
                libraryId = libId,
                creditKey = "a-ha",
                albumGroupKey = "assoc-1",
                slot = "ARTIST_THUMB",
                assetId = "asset-1",
                confirmedMbid = mbid,
                focusX = 0.5f,
                focusY = 0.5f,
                manuallyChosen = true,
                revision = 1L,
                updatedAtMs = 1_000L,
            ),
        )

        val preview = coordinator.buildPreview(
            libraryId = libId,
            preferredName = "a-ha",
            credits = listOf(ArtistMergeCreditInput("a-ha", 1), ArtistMergeCreditInput("A-ha", 1)),
            catalogueEpoch = 5L,
        )!!
        val applied = coordinator.commitMerge(preview, catalogueEpoch = 5L) as ArtistMergeCommitResult.Applied

        val journal = db.artistIdentityDao().getJournalEntry(applied.journalId)!!
        val envelope = json.decodeFromString<ArtistManualSlotsJournalV2>(journal.affectedManualSlotsJson)
        assertEquals(2, envelope.schemaVersion)
        assertTrue(envelope.auditedWithEnrichmentStore)
        assertEquals(2, envelope.slots.size)
        val thumbSnap = envelope.slots.single { it.slot == "ARTIST_THUMB" }
        assertTrue(thumbSnap.manuallyChosen)
        assertTrue(thumbSnap.selectionPresent)
        assertEquals("asset-1", thumbSnap.assetId)
        val bioSnap = envelope.slots.single { it.slot == ArtistIdentityMergeCoordinator.BIOGRAPHY_PROFILE_SLOT }
        assertTrue(!bioSnap.profileDigestSha256.isNullOrBlank())

        // Later manual focus edit after merge commit
        db.artistEnrichmentDao().putArtworkSelection(
            ArtistArtworkSelectionRecord(
                libraryId = libId,
                creditKey = "a-ha",
                albumGroupKey = "assoc-1",
                slot = "ARTIST_THUMB",
                assetId = "asset-1",
                confirmedMbid = mbid,
                focusX = 0.25f,
                focusY = 0.75f,
                manuallyChosen = true,
                revision = 2L,
                updatedAtMs = 30_000L,
            ),
        )

        val undone = coordinator.undoMerge(applied.journalId) as ArtistUndoResult.Undone
        assertEquals(1, undone.preservedManualEdits)
        assertFalse(undone.manualSlotAuditLimited)
        val persistedAfterUndo = db.artistEnrichmentDao()
            .getAllArtworkSelectionsForCredits(libId, listOf("a-ha"))
            .single()
        assertEquals(0.25f, persistedAfterUndo.focusX, 0.001f)
        assertEquals(2L, persistedAfterUndo.revision)
    }

    @Test
    fun `A02_T2_link_replacement_with_same_count_and_max_timestamp_is_detected`() = runBlocking {
        seedAsset("asset-1", mbid)
        seedAsset("asset-2", mbid2)
        val link1 = ArtistArtworkLinkRecord(
            libraryId = libId,
            creditKey = "a-ha",
            albumGroupKey = "assoc-1",
            slot = "ARTIST_THUMB",
            confirmedMbid = mbid,
            assetId = "asset-1",
            verifiedQid = null,
            source = "COMMONS",
            sourcePageUrl = "https://example.org/1",
            imageUrl = "https://example.org/1.jpg",
            licenseId = "CC0",
            licenseUrl = "https://creativecommons.org/publicdomain/zero/1.0/",
            attribution = "A",
            evidence = "USER",
            linkedAtMs = 5_000L,
        )
        db.artistEnrichmentDao().putArtworkLink(link1)

        val preview = coordinator.buildPreview(libId, "a-ha", listOf(ArtistMergeCreditInput("a-ha", 1)), catalogueEpoch = 1L)!!
        val applied = coordinator.commitMerge(preview, 1L) as ArtistMergeCommitResult.Applied

        // Replace link1 with link2 preserving exact same count (1) and max timestamp (5_000L).
        db.artistEnrichmentDao().clearArtworkLinks(libId, "a-ha", "assoc-1", mbid)
        db.artistEnrichmentDao().putArtworkLink(
            link1.copy(confirmedMbid = mbid2, assetId = "asset-2", sourcePageUrl = "https://example.org/2"),
        )
        val undone = coordinator.undoMerge(applied.journalId) as ArtistUndoResult.Undone
        assertEquals(1, undone.preservedManualEdits)
        assertEquals(
            listOf("asset-2"),
            db.artistEnrichmentDao().getAllArtworkLinksForCredits(libId, listOf("a-ha")).map { it.assetId },
        )
    }

    @Test
    fun `A02_T3_biography_digest_detects_profileJson_change_with_identical_timestamp_and_mbid`() = runBlocking {
        val bio = ArtistEnrichmentRecord(
            libraryId = libId,
            creditKey = "a-ha",
            albumGroupKey = "assoc-1",
            confirmedMbid = mbid,
            profileJson = """{"bio":"Original"}""",
            savedAtMs = 1_000L,
            staleAfterMs = 99_999L,
            source = "MUSICBRAINZ",
            biographySourceUrl = null,
            portraitSourceUrl = null,
            portraitLicense = null,
            portraitLicenseUrl = null,
            portraitAttribution = null,
        )
        db.artistEnrichmentDao().put(bio)
        val preview = coordinator.buildPreview(libId, "a-ha", listOf(ArtistMergeCreditInput("a-ha", 1)), catalogueEpoch = 1L)!!
        val applied = coordinator.commitMerge(preview, 1L) as ArtistMergeCommitResult.Applied

        // Edit profileJson while keeping savedAtMs and confirmedMbid identical.
        db.artistEnrichmentDao().put(bio.copy(profileJson = """{"bio":"Updated"}"""))
        val undone = coordinator.undoMerge(applied.journalId) as ArtistUndoResult.Undone
        assertEquals(1, undone.preservedManualEdits)
        assertEquals(
            """{"bio":"Updated"}""",
            db.artistEnrichmentDao().getAllEnrichmentsForCredits(libId, listOf("a-ha")).single().profileJson,
        )
    }

    @Test
    fun `A02_T4_commit_rejects_missing_enrichment_dao_and_undo_rejects_unknown_version_or_bad_keys`() = runBlocking {
        val noEnrCoord = ArtistIdentityMergeCoordinator(dao = db.artistIdentityDao(), enrichmentDao = null)
        val preview = noEnrCoord.buildPreview(libId, "a-ha", listOf(ArtistMergeCreditInput("a-ha", 1)), catalogueEpoch = 1L)!!
        assertTrue(noEnrCoord.commitMerge(preview, 1L) is ArtistMergeCommitResult.Rejected)

        // Unknown schemaVersion fails closed.
        db.artistIdentityDao().insertJournal(
            ArtistIdentityMergeJournalRecord(
                journalId = "amj-v99",
                libraryId = libId,
                targetIdentityId = "id-1",
                beforeBindingsJson = """[{"creditKey":"a-ha","literalCredit":"a-ha","previousIdentityId":null,"occurrenceCount":1,"previousRevision":null,"newRevision":1}]""",
                afterBindingsJson = "[]",
                affectedManualSlotsJson = """{"schemaVersion":99,"libraryId":"$libId","auditedWithEnrichmentStore":true,"slots":[]}""",
                catalogueEpoch = 1L,
                status = "APPLIED",
                createdAtMs = 1_000L,
            ),
        )
        assertTrue(coordinator.undoMerge("amj-v99") is ArtistUndoResult.Conflict)

        // Legacy [] is marked audit-limited on undo (never misrepresented as V2 audited empty).
        db.artistIdentityDao().insertGroupIfAbsent(
            org.michimusic.data.artist.ArtistIdentityGroupRecord(libId, "id-legacy", "a-ha", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1_000L),
        )
        db.artistIdentityDao().upsertAliases(
            listOf(org.michimusic.data.artist.ArtistIdentityAliasRecord(libId, "a-ha", "a-ha", "id-legacy", 1, 1L)),
        )
        db.artistIdentityDao().insertJournal(
            ArtistIdentityMergeJournalRecord(
                journalId = "amj-legacy-empty",
                libraryId = libId,
                targetIdentityId = "id-legacy",
                beforeBindingsJson = """[{"creditKey":"a-ha","literalCredit":"a-ha","previousIdentityId":null,"occurrenceCount":1,"previousRevision":null,"newRevision":1}]""",
                afterBindingsJson = "[]",
                affectedManualSlotsJson = "[]",
                catalogueEpoch = 1L,
                status = "APPLIED",
                createdAtMs = 1_000L,
            ),
        )
        val legacyUndo = coordinator.undoMerge("amj-legacy-empty") as ArtistUndoResult.Undone
        assertTrue(legacyUndo.manualSlotAuditLimited)

        // Snapshot credit not belonging to merged set fails closed.
        db.artistIdentityDao().insertJournal(
            ArtistIdentityMergeJournalRecord(
                journalId = "amj-foreign-credit",
                libraryId = libId,
                targetIdentityId = "id-foreign",
                beforeBindingsJson = """[{"creditKey":"a-ha","literalCredit":"a-ha","previousIdentityId":null,"occurrenceCount":1,"previousRevision":null,"newRevision":1}]""",
                afterBindingsJson = "[]",
                affectedManualSlotsJson = """{"schemaVersion":2,"libraryId":"$libId","auditedWithEnrichmentStore":true,"slots":[{"libraryId":"$libId","normalizedCreditKey":"other-artist","albumGroupKey":"g","slot":"ARTIST_THUMB"}]}""",
                catalogueEpoch = 1L,
                status = "APPLIED",
                createdAtMs = 1_000L,
            ),
        )
        assertTrue(coordinator.undoMerge("amj-foreign-credit") is ArtistUndoResult.Conflict)

        // Missing schemaVersion must fail closed (never defaulted to V2).
        db.artistIdentityDao().insertJournal(
            ArtistIdentityMergeJournalRecord(
                journalId = "amj-no-version",
                libraryId = libId,
                targetIdentityId = "id-nov",
                beforeBindingsJson = """[{"creditKey":"a-ha","literalCredit":"a-ha","previousIdentityId":null,"occurrenceCount":1,"previousRevision":null,"newRevision":1}]""",
                afterBindingsJson = "[]",
                affectedManualSlotsJson = """{"libraryId":"$libId","auditedWithEnrichmentStore":true,"slots":[]}""",
                catalogueEpoch = 1L,
                status = "APPLIED",
                createdAtMs = 1_000L,
            ),
        )
        assertTrue(coordinator.undoMerge("amj-no-version") is ArtistUndoResult.Conflict)
    }

    @Test
    fun `A02_T4_more_than_400_credits_chunked_cleanly`() = runBlocking {
        val credits = (1..420).map { ArtistMergeCreditInput("artist-$it", 1) }
        val preview = coordinator.buildPreview(libId, "Bulk Artist", credits, catalogueEpoch = 1L)!!
        val applied = coordinator.commitMerge(preview, 1L) as ArtistMergeCommitResult.Applied
        assertEquals(420, applied.mergedCredits)
        val undone = coordinator.undoMerge(applied.journalId) as ArtistUndoResult.Undone
        assertEquals(420, undone.restoredCredits)
    }

    @Test
    fun `A02_T5_file_backed_room_reopen_preserves_v2_journal_and_undo`() = runBlocking {
        val dbFile = File.createTempFile("art02-reopen-", ".db")
        try {
            val firstDb = Room.databaseBuilder(ctx, ArtistEnrichmentCacheDatabase::class.java, dbFile.absolutePath)
                .allowMainThreadQueries()
                .build()
            val firstCoord = ArtistIdentityMergeCoordinator(firstDb.artistIdentityDao(), firstDb.artistEnrichmentDao()) { 10_000L }
            val preview = firstCoord.buildPreview(libId, "a-ha", listOf(ArtistMergeCreditInput("a-ha", 1)), catalogueEpoch = 1L)!!
            val applied = firstCoord.commitMerge(preview, 1L) as ArtistMergeCommitResult.Applied
            firstDb.close()

            val reopenedDb = Room.databaseBuilder(ctx, ArtistEnrichmentCacheDatabase::class.java, dbFile.absolutePath)
                .allowMainThreadQueries()
                .build()
            try {
                val secondCoord = ArtistIdentityMergeCoordinator(reopenedDb.artistIdentityDao(), reopenedDb.artistEnrichmentDao()) { 12_000L }
                val undone = secondCoord.undoMerge(applied.journalId) as ArtistUndoResult.Undone
                assertFalse(undone.manualSlotAuditLimited)
                assertEquals(1, undone.restoredCredits)
            } finally {
                reopenedDb.close()
            }
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun `corrupt manual slot journal fails closed on undo`() = runBlocking {
        db.artistIdentityDao().insertJournal(
            ArtistIdentityMergeJournalRecord(
                journalId = "amj-corrupt",
                libraryId = libId,
                targetIdentityId = "id-1",
                beforeBindingsJson = """[{"creditKey":"a-ha","literalCredit":"a-ha","previousIdentityId":null,"occurrenceCount":1,"previousRevision":null,"newRevision":1}]""",
                afterBindingsJson = "[]",
                affectedManualSlotsJson = "{not-valid-json",
                catalogueEpoch = 1L,
                status = "APPLIED",
                createdAtMs = 1_000L,
            ),
        )
        assertTrue(coordinator.undoMerge("amj-corrupt") is ArtistUndoResult.Conflict)
    }

    @Test
    fun `A02_T3_selection_present_with_null_asset_deleted_is_detected`() = runBlocking {
        db.artistIdentityDao().insertGroupIfAbsent(
            org.michimusic.data.artist.ArtistIdentityGroupRecord(libId, "id-null-asset", "a-ha", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1_000L),
        )
        db.artistIdentityDao().upsertAliases(
            listOf(org.michimusic.data.artist.ArtistIdentityAliasRecord(libId, "a-ha", "a-ha", "id-null-asset", 1, 1L)),
        )
        db.artistIdentityDao().insertJournal(
            ArtistIdentityMergeJournalRecord(
                journalId = "amj-null-asset-sel",
                libraryId = libId,
                targetIdentityId = "id-null-asset",
                beforeBindingsJson = """[{"creditKey":"a-ha","literalCredit":"a-ha","previousIdentityId":null,"occurrenceCount":1,"previousRevision":null,"newRevision":1}]""",
                afterBindingsJson = "[]",
                affectedManualSlotsJson = """{"schemaVersion":2,"libraryId":"$libId","auditedWithEnrichmentStore":true,"slots":[{"libraryId":"$libId","normalizedCreditKey":"a-ha","albumGroupKey":"assoc-1","slot":"ARTIST_THUMB","manuallyChosen":true,"assetId":null,"selectionPresent":true}]}""",
                catalogueEpoch = 1L,
                status = "APPLIED",
                createdAtMs = 1_000L,
            ),
        )
        // Selection row is absent in live DB, while journal recorded selectionPresent=true with assetId=null.
        val undone = coordinator.undoMerge("amj-null-asset-sel") as ArtistUndoResult.Undone
        assertEquals(1, undone.preservedManualEdits)
        assertFalse(undone.manualSlotAuditLimited)
    }

    @Test
    fun `A02_T6_concurrent_alias_revision_bump_blocks_commit_and_undo_with_barrier`() = runBlocking {
        val preview = coordinator.buildPreview(libId, "a-ha", listOf(ArtistMergeCreditInput("a-ha", 1)), catalogueEpoch = 1L)!!
        val bumpStarted = CompletableDeferred<Unit>()
        val releaseCommit = CompletableDeferred<Unit>()
        val bumper = async {
            bumpStarted.complete(Unit)
            db.artistIdentityDao().insertGroupIfAbsent(
                org.michimusic.data.artist.ArtistIdentityGroupRecord(libId, "other-id", "a-ha", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1_000L),
            )
            db.artistIdentityDao().upsertAliases(
                listOf(org.michimusic.data.artist.ArtistIdentityAliasRecord(libId, "a-ha", "a-ha", "other-id", 1, 9L)),
            )
            releaseCommit.complete(Unit)
        }
        bumpStarted.await()
        releaseCommit.await()
        bumper.await()
        assertTrue(coordinator.commitMerge(preview, 1L) is ArtistMergeCommitResult.Rejected)

        // Fresh preview on rev 9 -> commit (rev 10) -> concurrent bump to rev 11 -> undo conflicts without clobbering.
        val preview2 = coordinator.buildPreview(libId, "a-ha", listOf(ArtistMergeCreditInput("a-ha", 1)), catalogueEpoch = 2L)!!
        val applied = coordinator.commitMerge(preview2, 2L) as ArtistMergeCommitResult.Applied
        db.artistIdentityDao().upsertAliases(
            listOf(org.michimusic.data.artist.ArtistIdentityAliasRecord(libId, "a-ha", "a-ha", preview2.targetIdentityId, 1, 11L)),
        )
        assertTrue(coordinator.undoMerge(applied.journalId) is ArtistUndoResult.Conflict)
        assertEquals(11L, db.artistIdentityDao().getAliasesByCreditKeys(libId, listOf("a-ha")).single().revision)
    }

    @Test
    fun `undo fails closed when manual slots exist but enrichmentDao is unavailable`() = runBlocking {
        val noEnrCoord = ArtistIdentityMergeCoordinator(dao = db.artistIdentityDao(), enrichmentDao = null)
        db.artistIdentityDao().insertJournal(
            ArtistIdentityMergeJournalRecord(
                journalId = "amj-no-enr",
                libraryId = libId,
                targetIdentityId = "id-1",
                beforeBindingsJson = """[{"creditKey":"a-ha","literalCredit":"a-ha","previousIdentityId":null,"occurrenceCount":1,"previousRevision":null,"newRevision":1}]""",
                afterBindingsJson = "[]",
                affectedManualSlotsJson = """[{"libraryId":"$libId","normalizedCreditKey":"a-ha","albumGroupKey":"assoc-1","slot":"ARTIST_THUMB","manuallyChosen":true,"assetId":"a1"}]""",
                catalogueEpoch = 1L,
                status = "APPLIED",
                createdAtMs = 1_000L,
            ),
        )
        assertTrue(noEnrCoord.undoMerge("amj-no-enr") is ArtistUndoResult.Conflict)
    }
}
