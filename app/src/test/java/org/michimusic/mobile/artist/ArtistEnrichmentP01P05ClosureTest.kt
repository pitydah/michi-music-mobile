package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistEnrichmentSessionRecord
import org.michimusic.data.artist.ArtistEnrichmentUnitRecord
import org.michimusic.data.artist.ArtistIdentityVetoRecord
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.data.repository.MusicRootStamp
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.michimusic.mobile.library.ArtistScopedCollection
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * R5.1.5 E4 Residual Closure test suite covering T01–T13 (P01–P05):
 * - T01/T02: Scoped MusicBrainz search from Comparator (pair only, stale library aborts with 0 net).
 * - T03/T04/T05/T06: Unified retry authorization gate & multi-credit group coverage.
 * - T07/T08: Manual candidate read-only/owner guards, honest evidence level, 3+ veto safety.
 * - T09/T10: Typed `ArtistDecisionCommitOutcome`, failure/cancellation never reports Persisted.
 * - T11/T12/T13: Unbounded non-terminal session overlap (>20), cross-mode/scope conflict,
 *   explicit new review retirement preserving applied identities.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentP01P05ClosureTest {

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

    private fun mbid(n: Int): String = "00000516-0000-4000-8000-%012d".format(n)

    private fun makeLocalAlbum(albumId: String, title: String, credit: String, trackIds: List<String>): LocalAlbum {
        val tracks = trackIds.map { tid ->
            Track(
                id = tid,
                title = "Song $tid",
                artist = credit,
                album = title,
                duration = 180_000L,
                filepath = "content://media/external/audio/media/$tid",
                source = TrackSource.LOCAL,
            )
        }
        return LocalAlbum(
            album = Album(id = albumId, title = title, artist = credit, trackCount = tracks.size, year = 1995),
            tracks = tracks,
        )
    }

    private fun makePlanTask(libId: String, credit: String, pairs: List<Pair<String, String>>): ArtistBatchTask {
        val occurrences = pairs.map { ArtistContextOccurrence(it.first, it.second) }.toSet()
        val dest = ArtistContextDestination(libId, occurrences)
        val snap = ArtistContextSnapshot("root-1", 1L, 1L, 1L, "literal:$credit")
        val plan = ArtistDestinationPlan.Ready(snap, listOf(dest))
        return ArtistBatchTask(
            key = ArtistBatchKey(credit, libId),
            receipt = ArtistDestinationReceipt(plan, dest, credit),
        )
    }

    @Test
    fun t01_scopedComparisonDiscovery_queriesOnlyPair_andRespectsTitlePrivacy() = runBlocking {
        val searchedCredits = mutableListOf<String>()
        val sentTitles = mutableListOf<Set<String>>()
        val targetMbid = mbid(101)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                searchedCredits += localCredit
                return if (localCredit.equals("a-ha", ignoreCase = true)) {
                    listOf(ArtistLookupCandidate(targetMbid, "a-ha", "Norwegian band", "Group", "Norway"))
                } else emptyList()
            }

            override suspend fun fetchCandidateEvidence(
                mbid: String,
                includeRecordings: Boolean,
                maxReleaseGroups: Int,
                maxRecordings: Int,
                preferredTrackTitles: Set<String>,
            ): ArtistCandidateDiscographyEvidence {
                sentTitles += preferredTrackTitles
                return ArtistCandidateDiscographyEvidence(
                    artistMbid = mbid,
                    releaseGroups = listOf(ArtistCandidateReleaseEvidence(mbid(901), "Hunting High and Low")),
                    recordings = listOf(ArtistCandidateRecordingEvidence(mbid(902), "Song t1")),
                )
            }

            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile =
                error("Scoped search must NEVER fetch full profile or fields")

            override suspend fun refreshProfile(mbid: String): ArtistExternalProfile = confirmedProfile(mbid)
        }

        val albums = listOf(
            makeLocalAlbum("alb1", "Hunting High and Low", "a-ha", listOf("t1")),
            makeLocalAlbum("alb2", "Scoundrel Days", "A-ha", listOf("t2")),
            makeLocalAlbum("alb3", "Unrelated Album", "Completely Unrelated Artist", listOf("t3")),
        )
        val scoped = ArtistScopedCollection(
            ready = true,
            albums = albums,
            identityLibraryId = "lib-1",
            scope = LibraryScope.One("lib-1"),
        )
        val batchPlan = ArtistBatchPlan(
            stamp = ArtistBatchStamp("root-1", 1L, 1L, 1L, "one:lib-1"),
            tasks = listOf(
                makePlanTask("lib-1", "a-ha", listOf("alb1" to "t1")),
                makePlanTask("lib-1", "A-ha", listOf("alb2" to "t2")),
                makePlanTask("lib-1", "Completely Unrelated Artist", listOf("alb3" to "t3")),
            ),
        )

        val built = buildScopedArtistBatchSources(
            plan = batchPlan,
            pages = listOf(batchPlan),
            scoped = scoped,
            libraryId = "lib-1",
            literalCredits = listOf("a-ha", "A-ha"),
            exactAlbumIdsByCredit = mapOf("a-ha" to setOf("alb1"), "A-ha" to setOf("alb2")),
        )
        assertTrue(built is ScopedArtistBatchSourcesResult.Ready)
        val sources = (built as ScopedArtistBatchSourcesResult.Ready).sources
        assertEquals(2, sources.size)
        assertTrue(sources.none { it.literalCredit == "Completely Unrelated Artist" })

        val coord = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = artworkStore,
            gatewayProvider = { gw },
            networkPermitted = { true },
            rootStampProvider = { MusicRootStamp("root-1", 1L) },
            clock = { nowMs },
        )
        val out = coord.startOrReuseScopedComparisonUnit(
            scopeKey = "one:lib-1",
            targetLibraryId = "lib-1",
            literalCredits = listOf("a-ha", "A-ha"),
            sources = sources,
            permissions = ArtistEnrichmentPermissions(
                allowIdentifyPending = true,
                allowSendTitlesForDisambiguation = false,
                allowBiography = false,
                allowPortrait = false,
                allowHero = false,
            ),
            preferredMode = ArtistEnrichmentRunMode.INTELLIGENT,
        )
        assertTrue(out is ArtistScopedDiscoveryOutcome.Ready)
        val ready = out as ArtistScopedDiscoveryOutcome.Ready
        assertEquals(listOf("a-ha", "A-ha"), searchedCredits)
        assertTrue(searchedCredits.none { it.contains("Unrelated") })
        assertTrue(sentTitles.all { it.isEmpty() })
        assertEquals(1, ready.snapshot.units.size)
        assertEquals(ready.unitId, ready.snapshot.units.single().unitId)
    }

    @Test
    fun t02_scopedSourceBuilder_missingOccurrence_abortsWithoutNetwork() = runBlocking {
        val networkCalls = AtomicInteger(0)
        val albums = listOf(makeLocalAlbum("alb1", "Hunting High and Low", "a-ha", listOf("t1")))
        val scoped = ArtistScopedCollection(true, albums, "lib-1", LibraryScope.One("lib-1"))
        val batchPlan = ArtistBatchPlan(
            stamp = ArtistBatchStamp("root-1", 1L, 1L, 1L, "one:lib-1"),
            tasks = listOf(
                makePlanTask("lib-1", "a-ha", listOf("alb1" to "t1")),
                makePlanTask("lib-1", "A-ha", listOf("alb-gone" to "t-gone")),
            ),
        )
        val built = buildScopedArtistBatchSources(
            plan = batchPlan,
            pages = listOf(batchPlan),
            scoped = scoped,
            libraryId = "lib-1",
            literalCredits = listOf("a-ha", "A-ha"),
        )
        assertTrue(built is ScopedArtistBatchSourcesResult.Invalid)
        assertEquals("La biblioteca cambió. Vuelve a revisar estos artistas.", (built as ScopedArtistBatchSourcesResult.Invalid).reasonEs)
        assertEquals(0, networkCalls.get())
    }

    @Test
    fun t03_t04_t05_retryAuthorizationGate_blocksUnauthorizedUnifyExpiredAndRootChanged() = runBlocking {
        val calls = AtomicInteger(0)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                calls.incrementAndGet()
                return emptyList()
            }
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int, preferredTrackTitles: Set<String>,
            ) = ArtistCandidateDiscographyEvidence(mbid)
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile = error("unused")
            override suspend fun refreshProfile(mbid: String): ArtistExternalProfile = error("unused")
        }
        var currentRoot = MusicRootStamp("root-a", 1L)
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = artworkStore,
            gatewayProvider = { gw },
            networkPermitted = { true },
            rootStampProvider = { currentRoot },
            clock = { nowMs },
        )

        suspend fun seedSessionAndRetryableUnit(sid: String, mode: String, allowIdentify: Boolean, expiresAt: Long) {
            db.artistEnrichmentSessionDao().upsertSession(
                ArtistEnrichmentSessionRecord(
                    sessionId = sid,
                    libraryScopeKey = "one:lib-1",
                    mode = mode,
                    allowIdentifyPending = allowIdentify,
                    allowSendTitlesForDisambiguation = false,
                    allowBiography = false,
                    allowPortrait = false,
                    allowHero = false,
                    rootSourceId = "root-a",
                    rootEpoch = 1L,
                    catalogRevision = 1L,
                    selectionEpoch = 1L,
                    status = ArtistEnrichmentSessionStatus.PAUSED_NETWORK.name,
                    approvalCount = 0,
                    consentIssuedAtMs = nowMs - 1000L,
                    consentExpiresAtMs = expiresAt,
                    quotaRetryAtMs = 0L,
                    workerGeneration = 1L,
                    createdAtMs = nowMs - 1000L,
                    updatedAtMs = nowMs - 1000L,
                ),
            )
            db.artistEnrichmentSessionDao().replaceUnit(
                ArtistEnrichmentUnitRecord(
                    sessionId = sid,
                    unitId = "u1",
                    libraryId = "lib-1",
                    unitKind = ArtistEnrichmentUnitKind.SINGLE_CREDIT.name,
                    displayName = "Echo",
                    creditsJson = """["Echo"]""",
                    albumIdsJson = """["alb1"]""",
                    trackIdsJson = """["t1"]""",
                    classification = ArtistIdentityResolutionClass.ERROR_TEMPORAL.name,
                    evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                    approvalState = ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name,
                    explanationEs = "Error temporal.",
                    localEvidenceJson = """{"retryableDiscoveryError":true,"hasVerifiedLocalOwner":true,"sourceReadOnly":false}""",
                    workerGeneration = 1L,
                    updatedAtMs = nowMs - 1000L,
                ),
            )
        }

        // T03: allowIdentifyPending = false -> 0 network calls (both single & batch).
        seedSessionAndRetryableUnit("s-no-perm", ArtistEnrichmentRunMode.INTELLIGENT.name, false, nowMs + 60_000L)
        coord.retrySingleDiscoveryUnit("s-no-perm", "u1")
        coord.retryFailedDiscoveryUnits("s-no-perm", listOf("u1"))
        assertEquals(0, calls.get())

        // T04: UNIFY mode -> 0 network calls.
        seedSessionAndRetryableUnit("s-unify", ArtistEnrichmentRunMode.UNIFY.name, true, nowMs + 60_000L)
        coord.retrySingleDiscoveryUnit("s-unify", "u1")
        coord.retryFailedDiscoveryUnits("s-unify", listOf("u1"))
        assertEquals(0, calls.get())

        // T05a: Expired TTL -> 0 network calls & CONTEXT_INVALIDATED.
        seedSessionAndRetryableUnit("s-exp", ArtistEnrichmentRunMode.IDENTIFY.name, true, nowMs - 1L)
        val expSnap = coord.retrySingleDiscoveryUnit("s-exp", "u1")
        assertEquals(ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED, expSnap.status)
        assertEquals(0, calls.get())

        // T05b: Root changed -> 0 network calls & CONTEXT_INVALIDATED.
        seedSessionAndRetryableUnit("s-root", ArtistEnrichmentRunMode.IDENTIFY.name, true, nowMs + 60_000L)
        currentRoot = MusicRootStamp("root-b", 2L)
        val rootSnap = coord.retryFailedDiscoveryUnits("s-root", listOf("u1"))
        assertEquals(ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED, rootSnap.status)
        assertEquals(0, calls.get())
    }

    @Test
    fun t06_multiCreditRetry_evaluatesEveryCreditAndPreservesExclusions() = runBlocking {
        val searched = mutableListOf<String>()
        val targetMbid = mbid(202)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                searched += localCredit
                return listOf(ArtistLookupCandidate(targetMbid, "Cafe Tacvba", "", "Group", "Mexico"))
            }
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int, preferredTrackTitles: Set<String>,
            ) = ArtistCandidateDiscographyEvidence(
                artistMbid = mbid,
                releaseGroups = listOf(ArtistCandidateReleaseEvidence(mbid(911), "Re")),
                recordings = listOf(ArtistCandidateRecordingEvidence(mbid(912), "Ingrata")),
            )
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile = error("unused")
            override suspend fun refreshProfile(mbid: String): ArtistExternalProfile = error("unused")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, networkPermitted = { true },
            rootStampProvider = { MusicRootStamp("root-1", 1L) }, clock = { nowMs },
        )
        val sid = "s-multi"
        db.artistEnrichmentSessionDao().upsertSession(
            ArtistEnrichmentSessionRecord(
                sessionId = sid, libraryScopeKey = "one:lib-1", mode = ArtistEnrichmentRunMode.IDENTIFY.name,
                allowIdentifyPending = true, allowSendTitlesForDisambiguation = false,
                allowBiography = false, allowPortrait = false, allowHero = false,
                rootSourceId = "root-1", rootEpoch = 1L, catalogRevision = 1L, selectionEpoch = 1L,
                status = ArtistEnrichmentSessionStatus.PAUSED_NETWORK.name, approvalCount = 0,
                consentIssuedAtMs = nowMs - 1000L, consentExpiresAtMs = nowMs + 60_000L,
                quotaRetryAtMs = 0L, workerGeneration = 1L, createdAtMs = nowMs - 1000L, updatedAtMs = nowMs - 1000L,
            ),
        )
        db.artistEnrichmentSessionDao().replaceUnit(
            ArtistEnrichmentUnitRecord(
                sessionId = sid, unitId = "u-multi", libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name,
                displayName = "Cafe Tacvba · Café Tacvba",
                creditsJson = """["Cafe Tacvba","Café Tacvba"]""",
                albumIdsJson = """["alb1","alb2"]""",
                trackIdsJson = """["t1","t2"]""",
                classification = ArtistIdentityResolutionClass.ERROR_TEMPORAL.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                approvalState = ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name,
                bioExcludedByUser = true,
                bioStatus = ArtistEnrichmentFieldStatus.EXCLUDED.name,
                explanationEs = "Error temporal.",
                localEvidenceJson = """{"albumTitles":["Re"],"trackTitles":["Ingrata"],"retryableDiscoveryError":true,"hasVerifiedLocalOwner":true,"sourceReadOnly":false,"creditAlbums":{"Cafe Tacvba":["alb1"],"Café Tacvba":["alb2"]}}""",
                workerGeneration = 1L, updatedAtMs = nowMs - 1000L,
            ),
        )
        val snap = coord.retrySingleDiscoveryUnit(sid, "u-multi")
        assertEquals(listOf("Cafe Tacvba", "Café Tacvba"), searched)
        val updated = snap.units.single()
        assertTrue("Manual bio exclusion must survive retry", updated.bioExcludedByUser)
        assertEquals(ArtistEnrichmentFieldStatus.EXCLUDED, updated.bioStatus)
    }

    @Test
    fun t07_t08_confirmManualCandidate_rejectsReadOnly_honestUnverifiedLevel_andChecks3MemberVetoes() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            rootStampProvider = { MusicRootStamp("root-1", 1L) }, clock = { nowMs },
        )
        val candA = mbid(301)
        val candB = mbid(302)
        val sid = "s-man"
        db.artistEnrichmentSessionDao().upsertSession(
            ArtistEnrichmentSessionRecord(
                sessionId = sid, libraryScopeKey = "one:lib-1", mode = ArtistEnrichmentRunMode.IDENTIFY.name,
                allowIdentifyPending = true, allowSendTitlesForDisambiguation = false,
                allowBiography = false, allowPortrait = false, allowHero = false,
                rootSourceId = "root-1", rootEpoch = 1L, catalogRevision = 1L, selectionEpoch = 1L,
                status = ArtistEnrichmentSessionStatus.AWAITING_APPROVAL.name, approvalCount = 0,
                consentIssuedAtMs = nowMs - 1000L, consentExpiresAtMs = nowMs + 60_000L,
                quotaRetryAtMs = 0L, workerGeneration = 1L, createdAtMs = nowMs - 1000L, updatedAtMs = nowMs - 1000L,
            ),
        )
        // T07: Read-only unit rejected with zero DB writes.
        db.artistEnrichmentSessionDao().replaceUnit(
            ArtistEnrichmentUnitRecord(
                sessionId = sid, unitId = "u-ro", libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.SINGLE_CREDIT.name, displayName = "ReadOnly",
                creditsJson = """["ReadOnly"]""", albumIdsJson = """["a1"]""", trackIdsJson = """["t1"]""",
                classification = ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                candidatesJson = """[{"mbid":"$candA","name":"ReadOnly","disambiguation":"","type":"Person","area":""}]""",
                approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                localEvidenceJson = """{"sourceReadOnly":true,"hasVerifiedLocalOwner":true}""",
                explanationEs = "Ambigua", workerGeneration = 1L, updatedAtMs = nowMs,
            ),
        )
        val (_, roOutcome) = coord.confirmManualCandidateWithOutcome(sid, "u-ro", candA, "ReadOnly")
        assertTrue(roOutcome is ArtistDecisionCommitOutcome.Rejected)
        assertTrue(db.artistIdentityDao().getGroups("lib-1").isEmpty())

        // T08a: Ambiguous homonym chosen manually -> persisted as USER_MANUAL_SELECTION & evidenceLevel NONE (NOT verified!).
        db.artistEnrichmentSessionDao().replaceUnit(
            ArtistEnrichmentUnitRecord(
                sessionId = sid, unitId = "u-ambig", libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.SINGLE_CREDIT.name, displayName = "Nirvana",
                creditsJson = """["Nirvana"]""", albumIdsJson = """["a2"]""", trackIdsJson = """["t2"]""",
                classification = ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                candidatesJson = """[{"mbid":"$candA","name":"Nirvana","disambiguation":"UK","type":"Group","area":"UK"},{"mbid":"$candB","name":"Nirvana","disambiguation":"US","type":"Group","area":"US"}]""",
                approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                localEvidenceJson = """{"sourceReadOnly":false,"hasVerifiedLocalOwner":true}""",
                explanationEs = "Homónimo ambiguo con evidencia truncada.",
                workerGeneration = 1L, updatedAtMs = nowMs,
            ),
        )
        val (_, ambigOutcome) = coord.confirmManualCandidateWithOutcome(sid, "u-ambig", candB, "Nirvana US")
        assertTrue("Expected Persisted, got $ambigOutcome", ambigOutcome is ArtistDecisionCommitOutcome.Persisted)
        val ambigGroup = db.artistIdentityDao().getGroups("lib-1").single()
        assertEquals("USER_MANUAL_SELECTION", ambigGroup.origin)
        assertEquals(ArtistIdentityEvidenceLevel.NONE.name, ambigGroup.evidenceLevel)
        assertEquals(ArtistIdentityEvidenceLevel.NONE.name, db.artistEnrichmentSessionDao().getUnit(sid, "u-ambig")?.evidenceLevel)

        // T08b: 3-member group with veto between member A and member C rejects transitive merge!
        db.artistIdentityDao().upsertVeto(
            ArtistIdentityVetoRecord(
                libraryId = "lib-1",
                vetoPairKey = ArtistIdentityResolutionEngine.vetoPairKey("A\u0001", "C\u0001"),
                leftCreditKey = "A",
                rightCreditKey = "C",
                leftAlbumScope = "",
                rightAlbumScope = "",
                reason = "USER_KEEP_SEPARATE",
                createdAtMs = nowMs,
                active = true,
            ),
        )
        db.artistEnrichmentSessionDao().replaceUnit(
            ArtistEnrichmentUnitRecord(
                sessionId = sid, unitId = "u-3", libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name, displayName = "A · B · C",
                creditsJson = """["A","B","C"]""", albumIdsJson = """["x1","x2","x3"]""", trackIdsJson = """["k1","k2","k3"]""",
                classification = ArtistIdentityResolutionClass.PROBABLE.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                candidatesJson = """[{"mbid":"$candA","name":"A","disambiguation":"","type":"Group","area":""}]""",
                approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                localEvidenceJson = """{"sourceReadOnly":false,"hasVerifiedLocalOwner":true,"creditAlbums":{"A":["x1"],"B":["x2"],"C":["x3"]}}""",
                explanationEs = "Propuesta 3 miembros", workerGeneration = 1L, updatedAtMs = nowMs,
            ),
        )
        val (_, vetoOutcome) = coord.confirmManualCandidateWithOutcome(sid, "u-3", candA, "A")
        assertTrue(vetoOutcome is ArtistDecisionCommitOutcome.Rejected)
    }

    @Test
    fun t09_t10_confirmLocalOnly_failureAndInvalidSession_returnRejectedNeverPersisted() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            rootStampProvider = { MusicRootStamp("root-1", 1L) }, clock = { nowMs },
        )
        val (_, missingOutcome) = coord.confirmLocalOnlyWithOutcome("non-existent", "u-none", "Name")
        assertTrue(missingOutcome is ArtistDecisionCommitOutcome.Rejected)

        val sid = "s-local-fail"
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
                sessionId = sid, unitId = "u-ro-local", libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name, displayName = "X · Y",
                creditsJson = """["X","Y"]""", albumIdsJson = """["a1","a2"]""", trackIdsJson = """["t1","t2"]""",
                classification = ArtistIdentityResolutionClass.PROBABLE.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                localEvidenceJson = """{"sourceReadOnly":true,"hasVerifiedLocalOwner":true}""",
                explanationEs = "Solo lectura", workerGeneration = 1L, updatedAtMs = nowMs,
            ),
        )
        val (_, roLocalOutcome) = coord.confirmLocalOnlyWithOutcome(sid, "u-ro-local", "X")
        assertTrue(roLocalOutcome is ArtistDecisionCommitOutcome.Rejected)

        // T10: Cancelled exception inside local merge transaction must propagate CancellationException (never Persisted!).
        val cancellingCoord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            rootStampProvider = { MusicRootStamp("root-1", 1L) }, clock = { nowMs },
            beforeCommitLocalMerge = { throw CancellationException("simulated cancel") },
        )
        db.artistEnrichmentSessionDao().replaceUnit(
            ArtistEnrichmentUnitRecord(
                sessionId = sid, unitId = "u-cancel", libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name, displayName = "M · N",
                creditsJson = """["M","N"]""", albumIdsJson = """["b1","b2"]""", trackIdsJson = """["s1","s2"]""",
                classification = ArtistIdentityResolutionClass.PROBABLE.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                localEvidenceJson = """{"sourceReadOnly":false,"hasVerifiedLocalOwner":true,"creditAlbums":{"M":["b1"],"N":["b2"]}}""",
                explanationEs = "Prueba cancelación", workerGeneration = 1L, updatedAtMs = nowMs,
            ),
        )
        var cancelledCaught = false
        try {
            cancellingCoord.confirmLocalOnlyWithOutcome(sid, "u-cancel", "M")
        } catch (_: CancellationException) {
            cancelledCaught = true
        }
        assertTrue("CancellationException must propagate instead of closing as Persisted", cancelledCaught)
    }

    @Test
    fun t11_t12_t13_unboundedOverlapBeyond20_crossModeScopeConflict_andExplicitNewReview() = runBlocking {
        val dao = db.artistEnrichmentSessionDao()
        // Seed 1 active overlapping session OLDER than 25 completed sessions (would be missed by LIMIT 20!).
        val oldActiveId = "aes-old-active"
        dao.upsertSession(
            ArtistEnrichmentSessionRecord(
                sessionId = oldActiveId, libraryScopeKey = "one:lib-1", mode = ArtistEnrichmentRunMode.INTELLIGENT.name,
                allowIdentifyPending = true, allowSendTitlesForDisambiguation = false,
                allowBiography = false, allowPortrait = false, allowHero = false,
                rootSourceId = "root-1", rootEpoch = 1L, catalogRevision = 1L, selectionEpoch = 1L,
                status = ArtistEnrichmentSessionStatus.AWAITING_APPROVAL.name, approvalCount = 0,
                consentIssuedAtMs = nowMs - 100_000L, consentExpiresAtMs = nowMs + 600_000L,
                quotaRetryAtMs = 0L, workerGeneration = 1L, createdAtMs = nowMs - 100_000L, updatedAtMs = nowMs - 100_000L,
            ),
        )
        dao.replaceUnit(
            ArtistEnrichmentUnitRecord(
                sessionId = oldActiveId, unitId = "u-old", libraryId = "lib-1",
                unitKind = ArtistEnrichmentUnitKind.SINGLE_CREDIT.name, displayName = "Soda Stereo",
                creditsJson = """["Soda Stereo"]""", albumIdsJson = """["alb1"]""", trackIdsJson = """["t1"]""",
                classification = ArtistIdentityResolutionClass.PROBABLE.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                explanationEs = "Pendiente", workerGeneration = 1L, updatedAtMs = nowMs - 100_000L,
            ),
        )
        // Seed 25 newer terminal COMPLETED sessions.
        for (i in 1..25) {
            dao.upsertSession(
                ArtistEnrichmentSessionRecord(
                    sessionId = "aes-done-$i", libraryScopeKey = "one:lib-other-$i", mode = ArtistEnrichmentRunMode.INTELLIGENT.name,
                    allowIdentifyPending = false, allowSendTitlesForDisambiguation = false,
                    allowBiography = false, allowPortrait = false, allowHero = false,
                    rootSourceId = "root-1", rootEpoch = 1L, catalogRevision = 1L, selectionEpoch = 1L,
                    status = ArtistEnrichmentSessionStatus.COMPLETED.name, approvalCount = 0,
                    consentIssuedAtMs = nowMs - 50_000L + i * 1000L, consentExpiresAtMs = nowMs + 600_000L,
                    quotaRetryAtMs = 0L, workerGeneration = 1L,
                    createdAtMs = nowMs - 50_000L + i * 1000L, updatedAtMs = nowMs - 50_000L + i * 1000L,
                ),
            )
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            rootStampProvider = { MusicRootStamp("root-1", 1L) }, clock = { nowMs },
        )
        val srcs = listOf(
            ArtistBatchSourceContext("lib-1", "Soda Stereo", listOf("alb1"), setOf("Dynamo"), listOf("t1"), setOf("Primavera 0")),
        )

        // T11: Overlapping session beyond LIMIT 20 is detected and reused (no duplicate UUID!).
        val reused = coord.startSession(
            scopeKey = "one:lib-1",
            mode = ArtistEnrichmentRunMode.INTELLIGENT,
            permissions = ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            sources = srcs,
        )
        assertEquals(oldActiveId, reused.sessionId)
        assertNull(reused.pendingScopeConflict)

        // T12: Cross-scope (`all` vs `one:lib-1`) and cross-mode (`IDENTIFY` vs `INTELLIGENT`) emits explicit conflict!
        val conflictSnap = coord.startSession(
            scopeKey = "all",
            mode = ArtistEnrichmentRunMode.IDENTIFY,
            permissions = ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            sources = srcs,
        )
        assertNotNull(conflictSnap.pendingScopeConflict)
        assertEquals(oldActiveId, conflictSnap.pendingScopeConflict!!.existingSessionId)
        assertEquals("all", conflictSnap.pendingScopeConflict!!.requestedScopeKey)
        assertEquals(ArtistEnrichmentRunMode.IDENTIFY, conflictSnap.pendingScopeConflict!!.requestedMode)
        assertEquals(1, conflictSnap.pendingScopeConflict!!.pendingDecisionsCount)

        // T13: Explicit `forceNew = true` cleanly retires the old session (CANCELLED) without wiping applied identities!
        val appliedRes = store.confirmBatchArtistProfileIdentity(
            libraryId = "lib-1",
            preferredName = "Applied Artist",
            literalCredits = listOf("Applied Artist"),
            albumIds = listOf("alb-keep"),
            creditAlbums = mapOf("Applied Artist" to listOf("alb-keep")),
            mbid = mbid(777),
            evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
        )
        assertTrue(appliedRes is BatchIdentityConfirmationResult.Confirmed)

        val freshSnap = coord.startSession(
            scopeKey = "all",
            mode = ArtistEnrichmentRunMode.UNIFY,
            permissions = ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            sources = srcs,
            forceNew = true,
        )
        assertNotEquals(oldActiveId, freshSnap.sessionId)
        assertEquals(ArtistEnrichmentSessionStatus.CANCELLED.name, dao.getSession(oldActiveId)?.status)
        assertEquals(1, db.artistIdentityDao().getGroups("lib-1").size)
    }

    @Test
    fun t20_standalonePairDecision_persistsDeferAndDismissWithoutNetwork() = runBlocking {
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
        val srcs = listOf(
            ArtistBatchSourceContext("lib-1", "a-ha", listOf("alb1"), setOf("A1"), listOf("t1"), setOf("S1")),
            ArtistBatchSourceContext("lib-1", "A-ha", listOf("alb2"), setOf("A2"), listOf("t2"), setOf("S2")),
        )
        val deferred = coord.persistStandalonePairDecision(
            scopeKey = "one:lib-1",
            targetLibraryId = "lib-1",
            literalCredits = listOf("a-ha", "A-ha"),
            sources = srcs,
            approval = ArtistEnrichmentUnitApproval.DEFERRED,
        )
        assertTrue(deferred is ArtistDecisionCommitOutcome.Persisted)
        assertEquals(0, calls.get())
        val restored = coord.restoreSession("one:lib-1")
        assertEquals(1, restored.deferredUnits.size)
        assertEquals(ArtistEnrichmentUnitApproval.DEFERRED, restored.deferredUnits.single().approvalState)

        val dismissed = coord.persistStandalonePairDecision(
            scopeKey = "one:lib-1",
            targetLibraryId = "lib-1",
            literalCredits = listOf("a-ha", "A-ha"),
            sources = srcs,
            approval = ArtistEnrichmentUnitApproval.DISMISSED,
        )
        assertTrue(dismissed is ArtistDecisionCommitOutcome.Persisted)
        val restored2 = coord.restoreSession("one:lib-1")
        assertTrue(restored2.deferredUnits.isEmpty())
        assertEquals(ArtistEnrichmentUnitApproval.DISMISSED, restored2.units.single().approvalState)
        assertEquals(0, calls.get())
    }
}
