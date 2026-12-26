package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistArtworkAssetRecord
import org.michimusic.data.artist.ArtistArtworkSelectionRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistEnrichmentRecord
import org.michimusic.data.artist.ArtistIdentityMergeJournalRecord
import org.michimusic.data.cache.MichiDatabase
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistManualSlotJournalTest {
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var coordinator: ArtistIdentityMergeCoordinator
    private val json = Json { ignoreUnknownKeys = true }
    private val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
    private val mbid = "7364dea6-ca9a-48e3-be01-b44ad0d19852"

    @Before
    fun setUp() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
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

    @Test
    fun `e2e aha merge captures manual artwork and bio journal and undo preserves later manual edits`() = runBlocking {
        // Seed manual artwork selection + biography enrichment under normalized lowercase key "a-ha".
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
        db.artistEnrichmentDao().putArtworkAsset(
            ArtistArtworkAssetRecord(
                assetId = "asset-1",
                confirmedMbid = mbid,
                verifiedQid = null,
                source = "COMMONS",
                sourcePageUrl = "https://commons.wikimedia.org/wiki/File:Aha.jpg",
                imageUrl = "https://upload.wikimedia.org/aha.jpg",
                localRelativePath = "artist/asset-1.jpg",
                sha256 = "abc123",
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

        // 1) Engine classify step for orthographic variant a-ha / A-ha.
        val decision = ArtistIdentityResolutionEngine.classify(
            local = ArtistLocalEvidenceInput(
                libraryId = libId,
                literalCredit = "a-ha",
                albumTitles = setOf("Hunting High and Low"),
                trackTitles = setOf("Take On Me"),
                trackDurationsMs = listOf(225_000L),
                embeddedArtistMbids = emptySet(),
                embeddedRecordingMbids = emptySet(),
                embeddedReleaseMbids = emptySet(),
                hasVerifiedLocalOwner = true,
            ),
            candidates = listOf(
                ArtistExternalCandidateInput(
                    mbid = mbid,
                    name = "a-ha",
                    releaseGroupTitles = setOf("Hunting High and Low"),
                    recordingTitles = setOf("Take On Me"),
                ),
            ),
        )
        assertTrue(decision.proposedPreferredName.equals("a-ha", ignoreCase = true))

        // 2) Build preview + commit merge.
        val preview = coordinator.buildPreview(
            libraryId = libId,
            preferredName = "a-ha",
            credits = listOf(ArtistMergeCreditInput("a-ha", 1), ArtistMergeCreditInput("A-ha", 1)),
            catalogueEpoch = 5L,
        )!!
        val applied = coordinator.commitMerge(preview, catalogueEpoch = 5L) as ArtistMergeCommitResult.Applied

        // Verify affectedManualSlotsJson contains BOTH the manual artwork slot AND the independent biography slot.
        val journal = db.artistIdentityDao().getJournalEntry(applied.journalId)!!
        val snapshots = json.decodeFromString<List<ArtistManualSlotSnapshot>>(journal.affectedManualSlotsJson)
        assertEquals(2, snapshots.size)
        val thumbSnap = snapshots.single { it.slot == "ARTIST_THUMB" }
        assertTrue(thumbSnap.manuallyChosen)
        assertEquals("asset-1", thumbSnap.assetId)
        assertTrue(snapshots.any { it.slot == ArtistIdentityMergeCoordinator.BIOGRAPHY_PROFILE_SLOT })

        // 3) Verify Search & ArtistDetail projection reflects merged identity.
        val projection = ArtistIdentityProjectionMap.from(
            db.artistIdentityDao().getGroups(libId),
            db.artistIdentityDao().getAliases(libId),
        )
        val searchHits = projectSearchArtistResults(
            tracks = listOf(
                Track(id = "t1", title = "Take On Me", artist = "a-ha", source = TrackSource.LOCAL, sourceId = "ms"),
                Track(id = "t2", title = "Scoundrel Days", artist = "A-ha", source = TrackSource.LOCAL, sourceId = "ms"),
            ),
            normalizedQuery = "a-ha",
            projection = projection,
        )
        assertEquals(1, searchHits.size)
        assertEquals(2, searchHits[0].trackCount)
        val detail = resolveUnifiedArtistDetailProjection("A-ha", projection)!!
        assertEquals(listOf("a-ha", "A-ha"), detail.aliasCredits)

        // 4) Simulate a later manual focus edit AFTER merge commit.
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

        // 5) Undo restores aliases while preserving the later manual edit intact.
        val undone = coordinator.undoMerge(applied.journalId) as ArtistUndoResult.Undone
        assertEquals(1, undone.preservedManualEdits)
        val persistedAfterUndo = db.artistEnrichmentDao()
            .getAllArtworkSelectionsForCredits(libId, listOf("a-ha"))
            .single()
        assertEquals(0.25f, persistedAfterUndo.focusX, 0.001f)
        assertEquals(2L, persistedAfterUndo.revision)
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
        val result = coordinator.undoMerge("amj-corrupt")
        assertTrue(result is ArtistUndoResult.Conflict)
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
        val result = noEnrCoord.undoMerge("amj-no-enr")
        assertTrue(result is ArtistUndoResult.Conflict)
    }
}
