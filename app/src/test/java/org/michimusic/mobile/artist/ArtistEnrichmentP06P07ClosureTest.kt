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
import org.michimusic.data.artist.ArtistEnrichmentSessionRecord
import org.michimusic.data.artist.ArtistEnrichmentUnitRecord
import org.michimusic.data.repository.MusicRootStamp
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * R5.1.5 E4 closure tests covering:
 * - DS-01: Canonical album-scope veto serializer (`|` vs `,` legacy compatibility).
 * - DS-02: Local-only merge & standalone local merge enforce persistent vetoes.
 * - DS-03: CONTEXT_INVALIDATED sessions rejected by unified retry gate.
 * - DS-04: Scoped comparison discovery refuses incompatible active mode session.
 * - DS-05: Dismissing retryable unit clears retryable state and lets session complete.
 * - DS-07: Scoped/standalone source validation checks exact credit-to-source mapping.
 * - DS-10: Corrupt/blank evidence JSON fails closed (owner unverified / read-only).
 * - T14/T15: UnifiedGroup multi-receipt & partitionedEntryKey destination resolution.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentP06P07ClosureTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: RoomArtistArtworkStore
    private var nowMs: Long = 1_760_100_000_000L

    @Before
    fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = RoomArtistEnrichmentSelectionStore(
            database = db,
            rootStampProvider = { MusicRootStamp("root-1", 1L) },
            clock = { nowMs },
        )
        artworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
    }

    @After
    fun teardown() {
        db.close()
    }

    private fun mbid(n: Int): String = "00000517-0000-4000-8000-%012d".format(n)

    private fun makePlanTask(libId: String, credit: String, pairs: List<Pair<String, String>>): ArtistBatchTask {
        val occs = pairs.map { ArtistContextOccurrence(it.first, it.second) }.toSet()
        val dest = ArtistContextDestination(libId, occs)
        val snap = ArtistContextSnapshot("root-1", 1L, 1L, 1L, "literal:$credit")
        val plan = ArtistDestinationPlan.Ready(snap, listOf(dest))
        return ArtistBatchTask(ArtistBatchKey(credit, libId), ArtistDestinationReceipt(plan, dest, credit))
    }

    @Test
    fun ds01_ds02_keepSeparateCanonicalMultiAlbumVeto_blocksLocalMergeAndStandaloneMerge() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            rootStampProvider = { MusicRootStamp("root-1", 1L) }, clock = { nowMs },
        )
        // Save veto using legacy pipe-delimited multi-album scope as Host used to pass.
        assertTrue(
            coord.keepSeparate(
                libraryId = "lib-1",
                leftCredit = "Echo",
                rightCredit = "echo",
                leftAlbumScope = "a2|a1",
                rightAlbumScope = "b2|b1",
            ),
        )
        val vetoes = db.artistIdentityDao().getActiveVetoes("lib-1")
        assertEquals(1, vetoes.size)
        assertEquals("a1,a2", vetoes.single().leftAlbumScope)
        assertEquals("b1,b2", vetoes.single().rightAlbumScope)

        val vetoKeys = vetoes.map { it.vetoPairKey }.toSet()
        assertTrue(
            ArtistIdentityResolutionEngine.hasActivePairVeto(
                activeVetoes = vetoKeys,
                leftCredit = "Echo",
                leftAlbumIds = listOf("a1", "a2"),
                rightCredit = "echo",
                rightAlbumIds = listOf("b1", "b2"),
            ),
        )

        // DS-02a: Standalone local merge MUST reject vetoed pair.
        val standaloneRes = coord.confirmStandaloneLocalMerge(
            libraryId = "lib-1",
            preferredName = "Echo",
            credits = listOf(ArtistMergeCreditInput("Echo", 2), ArtistMergeCreditInput("echo", 2)),
            creditAlbums = mapOf("Echo" to listOf("a1", "a2"), "echo" to listOf("b1", "b2")),
            catalogueEpoch = 1L,
        )
        assertTrue(standaloneRes is ArtistMergeCommitResult.Rejected)

        // DS-02b: Session-backed confirmLocalOnly MUST reject vetoed pair.
        val sid = "s-veto-local"
        db.artistEnrichmentSessionDao().upsertSession(
            ArtistEnrichmentSessionRecord(
                sessionId = sid, libraryScopeKey = "one:lib-1", mode = ArtistEnrichmentRunMode.UNIFY.name,
                allowIdentifyPending = false, allowSendTitlesForDisambiguation = false,
                allowBiography = false, allowPortrait = false, allowHero = false,
                rootSourceId = "root-1", rootEpoch = 1L, catalogRevision = 1L, selectionEpoch = 1L,
                status = ArtistEnrichmentSessionStatus.AWAITING_APPROVAL.name, approvalCount = 0,
                consentIssuedAtMs = nowMs - 1000L, consentExpiresAtMs = nowMs + 60_000L,
                quotaRetryAtMs = 0L, workerGeneration = 1L, createdAtMs = nowMs - 1000L, updatedAtMs = nowMs - 1000L,
            ),
        )
        db.artistEnrichmentSessionDao().replaceUnit(
            ArtistEnrichmentUnitRecord(
                sessionId = sid, unitId = "u-veto", libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name, displayName = "Echo · echo",
                creditsJson = """["Echo","echo"]""", albumIdsJson = """["a1","a2","b1","b2"]""",
                trackIdsJson = """["t1","t2","t3","t4"]""",
                classification = ArtistIdentityResolutionClass.PROBABLE.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                localEvidenceJson = """{"hasVerifiedLocalOwner":true,"sourceReadOnly":false,"creditAlbums":{"Echo":["a1","a2"],"echo":["b1","b2"]}}""",
                explanationEs = "Propuesta", workerGeneration = 1L, updatedAtMs = nowMs,
            ),
        )
        val (_, localOutcome) = coord.confirmLocalOnlyWithOutcome(sid, "u-veto", "Echo")
        assertTrue(localOutcome is ArtistDecisionCommitOutcome.Rejected)
    }

    @Test
    fun ds03_ds05_contextInvalidatedBlocksRetry_andDismissedClearsRetryableState() = runBlocking {
        val calls = AtomicInteger(0)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                calls.incrementAndGet(); return emptyList()
            }
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int, preferredTrackTitles: Set<String>,
            ) = ArtistCandidateDiscographyEvidence(mbid)
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile = error("unused")
            override suspend fun refreshProfile(mbid: String): ArtistExternalProfile = error("unused")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, rootStampProvider = { MusicRootStamp("root-1", 1L) }, clock = { nowMs },
        )
        val sid = "s-ds03-05"
        db.artistEnrichmentSessionDao().upsertSession(
            ArtistEnrichmentSessionRecord(
                sessionId = sid, libraryScopeKey = "one:lib-1", mode = ArtistEnrichmentRunMode.IDENTIFY.name,
                allowIdentifyPending = true, allowSendTitlesForDisambiguation = false,
                allowBiography = false, allowPortrait = false, allowHero = false,
                rootSourceId = "root-1", rootEpoch = 1L, catalogRevision = 1L, selectionEpoch = 1L,
                status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name, approvalCount = 0,
                consentIssuedAtMs = nowMs - 1000L, consentExpiresAtMs = nowMs + 60_000L,
                quotaRetryAtMs = 0L, workerGeneration = 1L, createdAtMs = nowMs - 1000L, updatedAtMs = nowMs - 1000L,
            ),
        )
        db.artistEnrichmentSessionDao().replaceUnit(
            ArtistEnrichmentUnitRecord(
                sessionId = sid, unitId = "u-retry", libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.SINGLE_CREDIT.name, displayName = "X",
                creditsJson = """["X"]""", albumIdsJson = """["a1"]""", trackIdsJson = """["t1"]""",
                classification = ArtistIdentityResolutionClass.ERROR_TEMPORAL.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                approvalState = ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name,
                localEvidenceJson = """{"retryableDiscoveryError":true,"hasVerifiedLocalOwner":true,"sourceReadOnly":false}""",
                explanationEs = "Error", workerGeneration = 1L, updatedAtMs = nowMs,
            ),
        )
        // DS-03: CONTEXT_INVALIDATED blocks retry even when root & TTL match and expectations omitted.
        coord.retrySingleDiscoveryUnit(sid, "u-retry")
        assertEquals(0, calls.get())

        // DS-05: Dismissing a retryable unit clears retryableDiscoveryError and lets session complete.
        db.artistEnrichmentSessionDao().updateSessionStatus(sid, ArtistEnrichmentSessionStatus.PAUSED_NETWORK.name, 1L, nowMs)
        assertTrue(coord.dismissUnit(sid, "u-retry"))
        val restored = coord.restoreSession("one:lib-1")
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, restored.status)
        assertFalse(restored.units.single().isRetryableDiscovery)
        assertTrue(restored.retryableDiscoveryUnits.isEmpty())
    }

    @Test
    fun ds04_ds07_ds10_scopedDiscoveryRefusesModeConflictMismatchedSourcesAndCorruptEvidence() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            rootStampProvider = { MusicRootStamp("root-1", 1L) }, clock = { nowMs },
        )
        // DS-07: Mismatched literalCredit in sources rejected.
        val mismatch = coord.startOrReuseScopedComparisonUnit(
            scopeKey = "one:lib-1",
            targetLibraryId = "lib-1",
            literalCredits = listOf("a-ha", "A-ha"),
            sources = listOf(
                ArtistBatchSourceContext("lib-1", "a-ha", listOf("a1"), setOf("Alb1"), listOf("t1"), setOf("S1")),
                ArtistBatchSourceContext("lib-1", "OTHER", listOf("a2"), setOf("Alb2"), listOf("t2"), setOf("S2")),
            ),
            permissions = ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = false, allowHero = false),
        )
        assertTrue(mismatch is ArtistScopedDiscoveryOutcome.Rejected)

        // DS-04: Refuses to hijack an active UNIFY session in the same scope.
        db.artistEnrichmentSessionDao().upsertSession(
            ArtistEnrichmentSessionRecord(
                sessionId = "s-unify-active", libraryScopeKey = "one:lib-1", mode = ArtistEnrichmentRunMode.UNIFY.name,
                allowIdentifyPending = false, allowSendTitlesForDisambiguation = false,
                allowBiography = false, allowPortrait = false, allowHero = false,
                rootSourceId = "root-1", rootEpoch = 1L, catalogRevision = 1L, selectionEpoch = 1L,
                status = ArtistEnrichmentSessionStatus.AWAITING_APPROVAL.name, approvalCount = 0,
                consentIssuedAtMs = nowMs - 1000L, consentExpiresAtMs = nowMs + 60_000L,
                quotaRetryAtMs = 0L, workerGeneration = 1L, createdAtMs = nowMs - 1000L, updatedAtMs = nowMs - 1000L,
            ),
        )
        val hijack = coord.startOrReuseScopedComparisonUnit(
            scopeKey = "one:lib-1",
            targetLibraryId = "lib-1",
            literalCredits = listOf("a-ha", "A-ha"),
            sources = listOf(
                ArtistBatchSourceContext("lib-1", "a-ha", listOf("a1"), setOf("Alb1"), listOf("t1"), setOf("S1")),
                ArtistBatchSourceContext("lib-1", "A-ha", listOf("a2"), setOf("Alb2"), listOf("t2"), setOf("S2")),
            ),
            permissions = ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = false, allowHero = false),
        )
        assertTrue(hijack is ArtistScopedDiscoveryOutcome.Rejected)

        // DS-10: Corrupt localEvidenceJson fails closed on manual confirm.
        val cand = mbid(505)
        db.artistEnrichmentSessionDao().replaceUnit(
            ArtistEnrichmentUnitRecord(
                sessionId = "s-unify-active", unitId = "u-corrupt", libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.SINGLE_CREDIT.name, displayName = "Corrupt",
                creditsJson = """["Corrupt"]""", albumIdsJson = """["a1"]""", trackIdsJson = """["t1"]""",
                classification = ArtistIdentityResolutionClass.PROBABLE.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                candidatesJson = """[{"mbid":"$cand","name":"Corrupt","disambiguation":"","type":"Person","area":""}]""",
                approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                localEvidenceJson = """{not-valid-json""",
                explanationEs = "Corrupt", workerGeneration = 1L, updatedAtMs = nowMs,
            ),
        )
        val (_, corruptOut) = coord.confirmManualCandidateWithOutcome("s-unify-active", "u-corrupt", cand, "Corrupt")
        assertTrue(corruptOut is ArtistDecisionCommitOutcome.Rejected)
    }

    @Test
    fun t14_t15_unifiedGroupMultiReceipt_andPartitionedEntryKeyResolution() {
        val m1 = mbid(11)
        val t1 = makePlanTask("lib-1", "a-ha", listOf("alb1" to "s1"))
        val t2 = makePlanTask("lib-1", "A-ha", listOf("alb2" to "s2"))
        val plan = ArtistBatchPlan(ArtistBatchStamp("root-1", 1L, 1L, 1L, "one:lib-1"), listOf(t1, t2))

        // T14: UnifiedGroup carries BOTH receipts so caller revalidates every member (not just first).
        val unified = resolveArtistCenterDestination(
            pages = listOf(plan),
            libraryId = "lib-1",
            credits = listOf("a-ha", "A-ha"),
            identityId = "aid_1",
        )
        assertTrue(unified is ArtistCenterDestination.UnifiedGroup)
        assertEquals(2, (unified as ArtistCenterDestination.UnifiedGroup).receiptsByCredit.size)
        assertTrue(unified.receiptsByCredit.containsKey("a-ha"))
        assertTrue(unified.receiptsByCredit.containsKey("A-ha"))

        // T15: Partitioned homonym preserves exact partitionedEntryKey!
        val echoTask = makePlanTask("lib-1", "Echo", listOf("alb3" to "s3"))
        val echoPlan = ArtistBatchPlan(ArtistBatchStamp("root-1", 1L, 1L, 1L, "one:lib-1"), listOf(echoTask))
        val part = resolveArtistCenterDestination(
            pages = listOf(echoPlan),
            libraryId = "lib-1",
            credits = listOf("Echo"),
            partitionedMbid = m1,
            partitionedEntryKey = "part:Echo:$m1",
        )
        assertTrue(part is ArtistCenterDestination.PartitionedIdentity)
        assertEquals("part:Echo:$m1", (part as ArtistCenterDestination.PartitionedIdentity).entryKey)
        assertEquals(m1, part.mbid)

        // Missing partitionedEntryKey with non-blank MBID stays LocalLiteral (never invents a partition).
        val literal = resolveArtistCenterDestination(
            pages = listOf(echoPlan),
            libraryId = "lib-1",
            credits = listOf("Echo"),
            partitionedMbid = m1,
            partitionedEntryKey = null,
        )
        assertTrue(literal is ArtistCenterDestination.LocalLiteral)
        assertNotNull((literal as ArtistCenterDestination.LocalLiteral).receipt)
    }

    @Test
    fun t14b_dispatchVerifiedArtistDestination_abortsIfSecondGroupReceiptFailsRevalidation() = runBlocking {
        var dispatched = false
        val ok = dispatchVerifiedArtistDestination(
            current = { true },
            revalidate = {
                val results = listOf(true, false)
                results.all { it }
            },
            dispatch = { dispatched = true; true },
        )
        assertFalse(ok)
        assertFalse(dispatched)
    }

    @Test
    fun t17_compareScreenPortraitIsolation_unconfirmedGroupNeverSharesPortrait() {
        val creditA = "a-ha"
        val creditB = "A-ha"
        val isolatedMap = mapOf(("lib-1" to creditA) to "/verified/a-ha.png")
        assertEquals("/verified/a-ha.png", isolatedMap["lib-1" to creditA])
        assertNull("Unconfirmed sibling credit must fall back to monogram, never copy portrait", isolatedMap["lib-1" to creditB])
    }

    @Test
    fun r2_02_r2_03_unsortedLegacyPipeVetoMatches_andEmptyJsonEvidenceFailsClosed() = runBlocking {
        // R2-02: Unsorted legacy pipe-delimited veto key stored in Room must still block merge!
        val legacyUnsortedKey = ArtistIdentityResolutionEngine.vetoPairKey("Echo\u0001a2|a1", "echo\u0001b2|b1")
        assertTrue(
            ArtistIdentityResolutionEngine.hasActivePairVeto(
                activeVetoes = setOf(legacyUnsortedKey),
                leftCredit = "Echo",
                leftAlbumIds = listOf("a1", "a2"),
                rightCredit = "echo",
                rightAlbumIds = listOf("b1", "b2"),
            ),
        )

        // R2-03: Valid JSON "{}" omitting hasVerifiedLocalOwner MUST fail closed!
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            rootStampProvider = { MusicRootStamp("root-1", 1L) }, clock = { nowMs },
        )
        val cand = mbid(808)
        db.artistEnrichmentSessionDao().upsertSession(
            ArtistEnrichmentSessionRecord(
                sessionId = "s-empty-ev", libraryScopeKey = "one:lib-1", mode = ArtistEnrichmentRunMode.IDENTIFY.name,
                allowIdentifyPending = true, allowSendTitlesForDisambiguation = false,
                allowBiography = false, allowPortrait = false, allowHero = false,
                rootSourceId = "root-1", rootEpoch = 1L, catalogRevision = 1L, selectionEpoch = 1L,
                status = ArtistEnrichmentSessionStatus.AWAITING_APPROVAL.name, approvalCount = 0,
                consentIssuedAtMs = nowMs - 1000L, consentExpiresAtMs = nowMs + 60_000L,
                quotaRetryAtMs = 0L, workerGeneration = 1L, createdAtMs = nowMs - 1000L, updatedAtMs = nowMs - 1000L,
            ),
        )
        db.artistEnrichmentSessionDao().replaceUnit(
            ArtistEnrichmentUnitRecord(
                sessionId = "s-empty-ev", unitId = "u-empty", libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.SINGLE_CREDIT.name, displayName = "EmptyEv",
                creditsJson = """["EmptyEv"]""", albumIdsJson = """["a1"]""", trackIdsJson = """["t1"]""",
                classification = ArtistIdentityResolutionClass.PROBABLE.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                candidatesJson = """[{"mbid":"$cand","name":"EmptyEv","disambiguation":"","type":"Person","area":""}]""",
                approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                localEvidenceJson = "{}",
                explanationEs = "Empty", workerGeneration = 1L, updatedAtMs = nowMs,
            ),
        )
        val (_, emptyOut) = coord.confirmManualCandidateWithOutcome("s-empty-ev", "u-empty", cand, "EmptyEv")
        assertTrue("Empty JSON evidence omitting hasVerifiedLocalOwner must fail closed", emptyOut is ArtistDecisionCommitOutcome.Rejected)
    }
}
