package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.mobile.artist.artwork.ArtistArtworkCandidate
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.ArtistIdentityAnchor
import org.michimusic.mobile.artist.artwork.ArtworkEvidence
import org.michimusic.mobile.artist.artwork.ArtworkFocus
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkResolutionReport
import org.michimusic.mobile.artist.artwork.ArtworkRights
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.ArtworkSource
import org.michimusic.mobile.artist.artwork.DownloadedArtwork
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.michimusic.mobile.ui.components.ArtistEnrichmentPrimaryActionKind
import org.michimusic.mobile.ui.components.projectArtistEnrichmentUi
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Red-first regression suite for Artist Enrichment R5.1.5 E4 Delta Audit (D01–D05).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentR515DeltaContractTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: RoomArtistArtworkStore
    private var nowMs: Long = 1_760_000_000_000L

    @Before
    fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        artworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
    }

    @After
    fun teardown() {
        db.close()
    }

    private fun mbid(n: Int): String = "00000d00-0000-4000-8000-%012d".format(n)

    private fun receiptFor(libraryId: String, credit: String, albumId: String, trackId: String): ArtistDestinationReceipt {
        val stamp = ArtistBatchStamp("root", 1L, 1L, 1L, "one:$libraryId")
        val dest = ArtistContextDestination(libraryId, setOf(ArtistContextOccurrence(albumId, trackId)))
        val snap = ArtistContextSnapshot(stamp.root, stamp.epoch, stamp.revision, stamp.selection, credit)
        val plan = ArtistDestinationPlan.Ready(snap, listOf(dest))
        return ArtistDestinationReceipt(plan, dest, credit)
    }

    @Test
    fun d02_crossPageGroupRejectsIncompleteCoverage_noAlphabeticalFallback() {
        val rA = receiptFor("lib-a", "a-ha", "D1", "A1")
        val stamp = ArtistBatchStamp("root", 1L, 1L, 1L, "one:lib-a")
        val page1 = ArtistBatchPlan(
            stamp = stamp,
            tasks = listOf(ArtistBatchTask(ArtistBatchKey("a-ha", "lib-a"), rA)),
        )
        // Asking for BOTH ["a-ha", "A-ha"] when only "a-ha" exists in pages MUST return null.
        val resolved = artistCrossPageDestinationReceipt(listOf(page1), "lib-a", listOf("a-ha", "A-ha"))
        assertNull("Incomplete multi-credit group must NOT silently fall back to alphabetical single credit", resolved)
    }

    @Test
    fun d04_startSessionExpiredConsentReusesSameSessionForRenewalInsteadOfMintingDuplicate() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val srcs = listOf(
            ArtistBatchSourceContext("lib-d04", "Cafe", listOf("a1"), setOf("Alb1"), listOf("t1"), setOf("S1")),
            ArtistBatchSourceContext("lib-d04", "Café", listOf("a2"), setOf("Alb2"), listOf("t2"), setOf("S2")),
        )
        val perms = ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false)
        val s1 = coord.startSession("one:lib-d04", ArtistEnrichmentRunMode.UNIFY, perms, srcs)
        assertNotNull(s1.sessionId)

        // Expire consent TTL.
        nowMs += ArtistEnrichmentBatchCoordinator.DEFAULT_CONSENT_TTL_MS + 10_000L
        val s2 = coord.startSession("one:lib-d04", ArtistEnrichmentRunMode.UNIFY, perms, srcs)
        assertEquals("Expired consent must request renewal on the SAME sessionId, not mint a duplicate", s1.sessionId, s2.sessionId)
        assertTrue("Expired session must flag requiresConsentRenewal", s2.requiresConsentRenewal)
    }

    @Test
    fun d04_uiProjectionDoesNotShowViewResultsWhenPendingDecisionsRemain() {
        val unit = ArtistEnrichmentUnitState(
            unitId = "u1",
            libraryId = "lib-1",
            unitKind = ArtistEnrichmentUnitKind.EXCEPTION,
            displayName = "Mercury",
            credits = listOf("Mercury"),
            albumIds = listOf("alb1"),
            trackIds = listOf("t1"),
            classification = ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO,
            evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
            proposedMbid = null,
            proposedPreferredName = null,
            candidates = listOf(ArtistEnrichmentCandidateSummary(mbid(1), "Mercury A")),
            approvalState = ArtistEnrichmentUnitApproval.PENDING,
            identityId = null,
            associationId = null,
            bioStatus = ArtistEnrichmentFieldStatus.NOT_REQUESTED,
            portraitStatus = ArtistEnrichmentFieldStatus.NOT_REQUESTED,
            heroStatus = ArtistEnrichmentFieldStatus.NOT_REQUESTED,
            bioReason = null,
            portraitReason = null,
            heroReason = null,
            bioExcludedByUser = false,
            portraitExcludedByUser = false,
            heroExcludedByUser = false,
            explanationEs = "Candidatos ambiguos",
            updatedAtMs = nowMs,
        )
        val snap = ArtistEnrichmentSessionSnapshot(
            sessionId = "s1",
            status = ArtistEnrichmentSessionStatus.COMPLETED,
            units = listOf(unit),
        )
        val proj = projectArtistEnrichmentUi(
            snapshot = snap,
            mode = ArtistEnrichmentRunMode.INTELLIGENT,
            permissions = ArtistEnrichmentPermissions(),
            variantHints = emptyList(),
            hasCatalogueTasks = true,
            nowMs = nowMs,
        )
        assertTrue(
            "Pending human review decision must NOT direct primary CTA to VIEW_RESULTS",
            proj.primaryAction != ArtistEnrichmentPrimaryActionKind.VIEW_RESULTS,
        )
    }

    @Test
    fun d05_mirrorFailurePreventsMarkingSlotReady() = runBlocking<Unit> {
        val failingMirrorStore = object : ArtistArtworkStore by artworkStore {
            override suspend fun mirrorVerifiedSelection(
                sourceAnchor: ArtistIdentityAnchor,
                targetAnchor: ArtistIdentityAnchor,
                slot: ArtworkSlot,
            ): Boolean = false
        }
        val artDir = File(context.filesDir, "artist-artwork").apply { mkdirs() }
        val artFile = File(artDir, "d05_thumb.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val relPath = "artist-artwork/${artFile.name}"
        val sha = "1111111111111111111111111111111111111111111111111111111111111111"
        val runnerCalled = AtomicBoolean(false)
        val idA = mbid(10)

        val gateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = listOf(
                ArtistLookupCandidate(idA, "Björk", "Icelandic singer", "Person", "Iceland"),
            )
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int, preferredTrackTitles: Set<String>,
            ) = ArtistCandidateDiscographyEvidence(
                artistMbid = mbid,
                releaseGroups = listOf(
                    ArtistCandidateReleaseEvidence("11111111-1111-4111-8111-111111111111", "Debut"),
                    ArtistCandidateReleaseEvidence("22222222-2222-4222-8222-222222222222", "Post"),
                ),
                recordings = listOf(
                    ArtistCandidateRecordingEvidence("33333333-3333-4333-8333-333333333331", "Venus as a Boy"),
                    ArtistCandidateRecordingEvidence("33333333-3333-4333-8333-333333333332", "Hyperballad"),
                ),
            )
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(
                mbid = mbid, name = "Björk", biography = "Bio", biographySourceUrl = "https://example.org",
                biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q1010",
            )
        }
        val runner = ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
            runnerCalled.set(true)
            validate()
            val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
            for (slot in requested) {
                val cand = ArtistArtworkCandidate(
                    ArtworkSource.COMMONS_P18, "c:${anchor.confirmedMbid}:$slot", anchor.confirmedMbid,
                    anchor.verifiedQid, "https://commons.wikimedia.org/File:Test.png",
                    "https://upload.wikimedia.org/Test.png", 100, 100, "image/png", "CC0",
                    "https://creativecommons.org/publicdomain/zero/1.0/", "Lab", "Lab",
                    ArtworkEvidence.VERIFIED_QID_REFERENCE, ArtworkRights.VERIFIED_ALLOWED, relPath, sha,
                )
                saved[slot] = failingMirrorStore.save(
                    anchor, cand, slot, DownloadedArtwork(relPath, sha, 100, 100, "image/png"), ArtworkFocus(), false,
                )
            }
            ArtworkResolutionReport(ArtworkLoadStatus.READY, emptyList(), saved.mapValues { it.value.assetId }, saved)
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = failingMirrorStore,
            gatewayProvider = { gateway },
            artworkSlotRunnerProvider = { runner },
            verifySelection = { it },
            networkPermitted = { true },
            storageAvailable = { true },
            clock = { nowMs },
        )
        val srcs = listOf(
            ArtistBatchSourceContext("lib-d05", "Bjork", listOf("D1"), setOf("Debut"), listOf("A1"), setOf("Venus as a Boy")),
            ArtistBatchSourceContext("lib-d05", "Björk", listOf("D2"), setOf("Post"), listOf("A2"), setOf("Hyperballad")),
        )
        val perms = ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = true, allowHero = false)
        val s1 = coord.startSession("one:lib-d05", ArtistEnrichmentRunMode.INTELLIGENT, perms, srcs)
        val prop = s1.reliableProposals.singleOrNull()
        assertNotNull("Expected reliable multi-alias proposal", prop)
        val after = coord.approveProposals(s1.sessionId!!, setOf(prop!!.unitId))
        assertTrue(runnerCalled.get())
        val updated = after.units.single { it.unitId == prop.unitId }
        assertEquals(
            "When alias artwork mirror fails, slot MUST be marked ERROR (MIRROR_REPAIR_PENDING), never READY",
            ArtistEnrichmentFieldStatus.ERROR,
            updated.portraitStatus,
        )
        assertEquals("MIRROR_REPAIR_PENDING", updated.portraitReason)
        artFile.delete()
    }

    @Test
    fun d05_multiAliasBioAndArtwork_resolveDistinctAssociationsWithoutFailure() = runBlocking<Unit> {
        val artDir = File(context.filesDir, "artist-artwork").apply { mkdirs() }
        val artFile = File(artDir, "d05_ok_thumb.png").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }
        val relPath = "artist-artwork/${artFile.name}"
        val sha = "2222222222222222222222222222222222222222222222222222222222222222"
        val idB = mbid(11)
        val gateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = listOf(
                ArtistLookupCandidate(idB, "Björk", "Icelandic singer", "Person", "Iceland"),
            )
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int, preferredTrackTitles: Set<String>,
            ) = ArtistCandidateDiscographyEvidence(
                artistMbid = mbid,
                releaseGroups = listOf(
                    ArtistCandidateReleaseEvidence("11111111-1111-4111-8111-111111111111", "Debut"),
                    ArtistCandidateReleaseEvidence("22222222-2222-4222-8222-222222222222", "Post"),
                ),
                recordings = listOf(
                    ArtistCandidateRecordingEvidence("33333333-3333-4333-8333-333333333331", "Venus as a Boy"),
                    ArtistCandidateRecordingEvidence("33333333-3333-4333-8333-333333333332", "Hyperballad"),
                ),
            )
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(
                mbid = mbid, name = "Björk", biography = "Verified Bio", biographySourceUrl = "https://en.wikipedia.org/wiki/Bj%C3%B6rk",
                biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q2020",
            )
        }
        val runner = ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
            validate()
            val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
            for (slot in requested) {
                val cand = ArtistArtworkCandidate(
                    ArtworkSource.COMMONS_P18, "c:${anchor.confirmedMbid}:$slot", anchor.confirmedMbid,
                    anchor.verifiedQid, "https://commons.wikimedia.org/File:Ok.png",
                    "https://upload.wikimedia.org/Ok.png", 100, 100, "image/png", "CC0",
                    "https://creativecommons.org/publicdomain/zero/1.0/", "Lab", "Lab",
                    ArtworkEvidence.VERIFIED_QID_REFERENCE, ArtworkRights.VERIFIED_ALLOWED, relPath, sha,
                )
                saved[slot] = artworkStore.save(
                    anchor, cand, slot, DownloadedArtwork(relPath, sha, 100, 100, "image/png"), ArtworkFocus(), false,
                )
            }
            ArtworkResolutionReport(ArtworkLoadStatus.READY, emptyList(), saved.mapValues { it.value.assetId }, saved)
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gateway }, artworkSlotRunnerProvider = { runner },
            verifySelection = { it }, networkPermitted = { true }, storageAvailable = { true }, clock = { nowMs },
        )
        val srcs = listOf(
            ArtistBatchSourceContext("lib-d05b", "Bjork", listOf("D1"), setOf("Debut"), listOf("A1"), setOf("Venus as a Boy")),
            ArtistBatchSourceContext("lib-d05b", "Björk", listOf("D2"), setOf("Post"), listOf("A2"), setOf("Hyperballad")),
        )
        val perms = ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = true, allowPortrait = true, allowHero = false)
        val s1 = coord.startSession("one:lib-d05b", ArtistEnrichmentRunMode.INTELLIGENT, perms, srcs)
        val prop = s1.reliableProposals.single()
        val after = coord.approveProposals(s1.sessionId!!, setOf(prop.unitId))
        val updated = after.units.single { it.unitId == prop.unitId }
        assertEquals("bioReason=${updated.bioReason}", ArtistEnrichmentFieldStatus.READY, updated.bioStatus)
        assertEquals("portraitReason=${updated.portraitReason}", ArtistEnrichmentFieldStatus.READY, updated.portraitStatus)
        val enrDao = db.artistEnrichmentDao()
        val keyA = "Bjork".trim().lowercase(java.util.Locale.ROOT)
        val keyB = "Björk".trim().lowercase(java.util.Locale.ROOT)
        assertTrue(enrDao.getDurableAssociationsForCredit("lib-d05b", keyA).isNotEmpty())
        assertTrue(enrDao.getDurableAssociationsForCredit("lib-d05b", keyB).isNotEmpty())
        artFile.delete()
    }

    @Test
    fun d02_resolveArtistCenterEntryKey_matchesLocalLiteralEvenWithMultipleTracksInOneAlbum() {
        val stamp = ArtistBatchStamp("root", 1L, 1L, 1L, "one:lib-a")
        val dest = ArtistContextDestination(
            "lib-a",
            setOf(ArtistContextOccurrence("D1", "A1"), ArtistContextOccurrence("D1", "A2")),
        )
        val plan = ArtistDestinationPlan.Ready(
            ArtistContextSnapshot(stamp.root, stamp.epoch, stamp.revision, stamp.selection, "a-ha"),
            listOf(dest),
        )
        val receipt = ArtistDestinationReceipt(plan, dest, "a-ha")
        val resolved = ArtistCenterDestination.LocalLiteral("lib-a", "a-ha", receipt)
        val card = ArtistBatchNavigationCard(
            entryKey = "a-ha",
            credit = "a-ha",
            mergedCredits = listOf("a-ha"),
            albumIds = listOf("D1"),
            trackCount = 2,
            libraryId = "lib-a",
            partitioned = false,
        )
        assertEquals("a-ha", resolveArtistCenterEntryKey(resolved, "one:lib-a", listOf(card)))
        assertEquals("a-ha", resolveArtistCenterEntryKey(resolved, "all", listOf(card)))
        assertNull("Wrong single-library scope must be rejected", resolveArtistCenterEntryKey(resolved, "one:lib-b", listOf(card)))
    }

    @Test
    fun d02_resolveArtistCenterEntryKey_matchesConfirmedUnifiedGroupCard() {
        val rLower = receiptFor("lib-a", "a-ha", "D1", "A1")
        val rUpper = receiptFor("lib-a", "A-ha", "D2", "A2")
        val unified = ArtistCenterDestination.UnifiedGroup(
            libraryId = "lib-a",
            identityId = "aid-1",
            credits = listOf("a-ha", "A-ha"),
            receiptsByCredit = mapOf("a-ha" to rLower, "A-ha" to rUpper),
            expectedAlbumIds = setOf("D1", "D2"),
            expectedTrackCount = 2,
        )
        val mergedCard = ArtistBatchNavigationCard(
            entryKey = "unified:aid-1",
            credit = "a-ha",
            mergedCredits = listOf("a-ha", "A-ha"),
            albumIds = listOf("D1", "D2"),
            trackCount = 2,
            libraryId = "lib-a",
            partitioned = false,
        )
        val wrongIdCard = mergedCard.copy(entryKey = "unified:aid-other")
        assertEquals("unified:aid-1", resolveArtistCenterEntryKey(unified, "one:lib-a", listOf(mergedCard)))
        assertEquals("unified:aid-1", resolveArtistCenterEntryKey(unified, "all", listOf(mergedCard)))
        assertNull("Mismatched identityId must be rejected", resolveArtistCenterEntryKey(unified, "all", listOf(wrongIdCard)))
        assertNull("Wrong single-library scope must be rejected", resolveArtistCenterEntryKey(unified, "one:lib-b", listOf(mergedCard)))
    }
}
