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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * R5.1 comprehensive JVM validation for Catalog C (§15.3 scale/boundaries),
 * Catalog E (§15.5 mixed session M1–M6), and matrix cases E01–E66.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentR51ScaleAndMatrixTest {

    private lateinit var context: Context
    private lateinit var dbName: String
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: TestArtworkStore
    private lateinit var tempDir: File
    private var nowMs: Long = 1_750_000_000_000L

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        dbName = "r51-scale-${System.nanoTime()}.db"
        tempDir = File(context.cacheDir, "r51-scale-${System.nanoTime()}").apply { mkdirs() }
        db = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()
        store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        artworkStore = TestArtworkStore(tempDir)
    }

    @After
    fun teardown() {
        db.close()
        context.deleteDatabase(dbName)
        tempDir.deleteRecursively()
    }

    private fun makeMbid(seed: Int): String = "%08x-0000-4000-8000-%012x".format(seed, seed)

    private fun newCoordinator(
        gateway: ArtistEnrichmentGateway,
        artRunner: ArtistBatchSlotArtworkRunner,
        network: () -> Boolean = { true },
        storage: () -> Boolean = { true },
        consentTtlMs: Long = ArtistEnrichmentBatchCoordinator.DEFAULT_CONSENT_TTL_MS,
    ) = ArtistEnrichmentBatchCoordinator(
        database = db,
        selectionStore = store,
        artworkStore = artworkStore,
        gatewayProvider = { gateway },
        artworkSlotRunnerProvider = { artRunner },
        verifySelection = { it },
        networkPermitted = network,
        storageAvailable = storage,
        clock = { nowMs },
        consentTtlMs = consentTtlMs,
    )

    // -----------------------------------------------------------------------
    // Catalog C (§15.3): Boundaries, 25 albums / 500 tracks, 65 & 600 scale
    // -----------------------------------------------------------------------
    @Test
    fun catalogC_boundarySizesAndLargeArtist_500Tracks_25Albums() = runBlocking {
        val boundaryCounts = listOf(0, 1, 15, 16, 17, 23, 24, 25, 31, 32, 33, 64, 65)
        for (count in boundaryCounts) {
            val gw = FakeGateway()
            val art = FakeArtworkRunner(artworkStore, tempDir)
            val sources = (1..count).map { idx ->
                val m = makeMbid(10_000 + count * 100 + idx)
                gw.search["Artist_$idx"] = listOf(ArtistLookupCandidate(m, "Artist_$idx"))
                gw.profiles[m] = ArtistExternalProfile(m, "Artist_$idx", biography = "Bio", biographySourceUrl = "https://en.wikipedia.org/wiki/A_$idx", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q$idx")
                ArtistBatchSourceContext("lib-c-$count", "Artist_$idx", listOf("alb_$idx"), setOf("Alb $idx"), listOf("t_$idx"), setOf("T $idx"), embeddedArtistMbids = setOf(m))
            }
            val coord = newCoordinator(gw, art)
            val disc = coord.startSession("one:lib-c-$count", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), sources)
            assertEquals("count=$count proposals", count, disc.reliableProposals.size)
            assertEquals(0, disc.progress.pageClicks)
            if (count > 0) {
                val done = coord.approveProposals(disc.sessionId!!, disc.reliableProposals.map { it.unitId }.toSet())
                assertEquals("count=$count confirmed", count, done.progress.confirmedIdentities)
                assertEquals(count * 3, done.progress.fieldsReady)
                assertEquals(1, done.progress.approvalCount)
                assertEquals(0, done.progress.pageClicks)
            }
        }

        // Single artist with 25 albums & 500 tracks (no 24-track truncation, E12).
        val bigMbid = makeMbid(99_999)
        val gwBig = FakeGateway().apply {
            search["Big Artist"] = listOf(ArtistLookupCandidate(bigMbid, "Big Artist"))
            profiles[bigMbid] = ArtistExternalProfile(bigMbid, "Big Artist", biography = "Big Bio", biographySourceUrl = "https://en.wikipedia.org/wiki/Big", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q999")
        }
        val bigSource = ArtistBatchSourceContext(
            libraryId = "lib-big",
            literalCredit = "Big Artist",
            albumIds = (1..25).map { "big_alb_$it" },
            albumTitles = (1..25).map { "Big Album $it" }.toSet(),
            trackIds = (1..500).map { "big_trk_$it" },
            trackTitles = (1..500).map { "Big Track $it" }.toSet(),
            embeddedArtistMbids = setOf(bigMbid),
        )
        val bigCoord = newCoordinator(gwBig, FakeArtworkRunner(artworkStore, tempDir))
        val bigDisc = bigCoord.startSession("one:lib-big", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), listOf(bigSource))
        assertEquals(1, bigDisc.reliableProposals.size)
        val bigDone = bigCoord.approveProposals(bigDisc.sessionId!!, setOf(bigDisc.reliableProposals.single().unitId))
        assertEquals(500, bigDone.confirmedUnits.single().trackIds.size)
        assertEquals(25, bigDone.confirmedUnits.single().albumIds.size)
    }

    @Test
    fun catalogC_600Identities_zeroPageClicks_andConsentTtlExpiry() = runBlocking {
        val gw = FakeGateway()
        val art = FakeArtworkRunner(artworkStore, tempDir)
        val sources = (1..600).map { i ->
            val m = makeMbid(60_000 + i)
            val name = "Scale_$i"
            gw.search[name] = listOf(ArtistLookupCandidate(m, name))
            gw.profiles[m] = ArtistExternalProfile(m, name, biography = "Bio $i", biographySourceUrl = "https://en.wikipedia.org/wiki/$name", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q${60_000 + i}")
            ArtistBatchSourceContext("lib-600", name, listOf("s_alb_$i"), setOf("SA $i"), listOf("s_t_$i"), setOf("ST $i"), embeddedArtistMbids = setOf(m))
        }
        val coord = newCoordinator(gw, art, consentTtlMs = 60_000L)
        val disc = coord.startSession("one:lib-600", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), sources)
        assertEquals(600, disc.reliableProposals.size)
        assertEquals(0, disc.progress.pageClicks)

        // Advance clock past TTL -> approval must be refused without mutating anything! (E31/E62)
        nowMs += 120_000L
        val expired = coord.approveProposals(disc.sessionId!!, disc.reliableProposals.map { it.unitId }.toSet())
        assertEquals(ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED, expired.status)
        assertEquals(0, expired.progress.confirmedIdentities)

        // Renew consent -> single collective approval completes all 600 with zero duplicates!
        val renewed = coord.resumeSession(disc.sessionId!!, renewConsentIfExpired = true)
        assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, renewed.status)
        val done = coord.approveProposals(disc.sessionId!!, renewed.reliableProposals.map { it.unitId }.toSet())
        assertEquals(600, done.progress.confirmedIdentities)
        assertEquals(1800, done.progress.fieldsReady)
        assertEquals(600, gw.profileCalls.distinct().size)
        assertEquals(600, gw.profileCalls.size)
        assertEquals(0, done.progress.pageClicks)
    }

    // -----------------------------------------------------------------------
    // Catalog E (§15.5): Mixed session M1–M6
    // -----------------------------------------------------------------------
    @Test
    fun catalogE_mixedSession_M2CompletesBeforeM3Accepted_M6WaitsForQuota() = runBlocking {
        val m1 = makeMbid(701)
        val m2 = makeMbid(702)
        val m3 = makeMbid(703)
        val m4a = makeMbid(7041)
        val m4b = makeMbid(7042)
        val m6 = makeMbid(706)

        // Seed M1 (complete + manual portrait) and M2 (confirmed, missing hero only).
        assertTrue(store.confirmBatchArtistProfileIdentity("lib-e", "M1", listOf("M1"), listOf("e_a1"), mapOf("M1" to listOf("e_a1")), m1, ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED) is BatchIdentityConfirmationResult.Confirmed)
        val m1Assoc = store.load("lib-e", "M1", listOf("e_a1"))!!.associationGroupKey!!
        val m1Prof = ArtistExternalProfile(m1, "M1", biography = "M1 Bio", biographySourceUrl = "https://en.wikipedia.org/wiki/M1", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q701")
        store.refreshProfile("lib-e", "m1", m1Assoc, m1Prof)
        val m1Anchor = org.michimusic.mobile.artist.artwork.artistIdentityAnchor("lib-e", "M1", listOf("e_a1"), m1Prof, m1Assoc)!!
        artworkStore.seedReady(m1Anchor, ArtworkSlot.ARTIST_THUMB, manual = true)
        artworkStore.seedReady(m1Anchor, ArtworkSlot.ARTIST_HERO, manual = false)

        assertTrue(store.confirmBatchArtistProfileIdentity("lib-e", "M2", listOf("M2"), listOf("e_a2"), mapOf("M2" to listOf("e_a2")), m2, ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED) is BatchIdentityConfirmationResult.Confirmed)
        val m2Assoc = store.load("lib-e", "M2", listOf("e_a2"))!!.associationGroupKey!!
        val m2Prof = ArtistExternalProfile(m2, "M2", biography = "M2 Bio", biographySourceUrl = "https://en.wikipedia.org/wiki/M2", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q702")
        store.refreshProfile("lib-e", "m2", m2Assoc, m2Prof)
        val m2Anchor = org.michimusic.mobile.artist.artwork.artistIdentityAnchor("lib-e", "M2", listOf("e_a2"), m2Prof, m2Assoc)!!
        artworkStore.seedReady(m2Anchor, ArtworkSlot.ARTIST_THUMB, manual = false)

        val gw = FakeGateway().apply {
            search["M3"] = listOf(ArtistLookupCandidate(m3, "M3"))
            evidence[m3] = ArtistCandidateDiscographyEvidence(m3, listOf(ArtistCandidateReleaseEvidence(makeMbid(7103), "M3 Album")), listOf(ArtistCandidateRecordingEvidence(makeMbid(7203), "M3 Song")))
            profiles[m3] = ArtistExternalProfile(m3, "M3", biography = "M3 Bio", biographySourceUrl = "https://en.wikipedia.org/wiki/M3", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q703")

            search["M4"] = listOf(ArtistLookupCandidate(m4a, "M4"), ArtistLookupCandidate(m4b, "M4"))
            evidence[m4a] = ArtistCandidateDiscographyEvidence(m4a, listOf(ArtistCandidateReleaseEvidence(makeMbid(7104), "M4 Shared")), listOf(ArtistCandidateRecordingEvidence(makeMbid(7204), "M4 Track")))
            evidence[m4b] = ArtistCandidateDiscographyEvidence(m4b, listOf(ArtistCandidateReleaseEvidence(makeMbid(7105), "M4 Shared")), listOf(ArtistCandidateRecordingEvidence(makeMbid(7205), "M4 Track")))

            quotaSearch["M6"] = 30_000L
        }
        val art = FakeArtworkRunner(artworkStore, tempDir)
        val coord = newCoordinator(gw, art)
        val sources = listOf(
            ArtistBatchSourceContext("lib-e", "M1", listOf("e_a1"), setOf("M1 Alb"), listOf("e_t1"), setOf("M1 T")),
            ArtistBatchSourceContext("lib-e", "M2", listOf("e_a2"), setOf("M2 Alb"), listOf("e_t2"), setOf("M2 T")),
            ArtistBatchSourceContext("lib-e", "M3", listOf("e_a3"), setOf("M3 Album"), listOf("e_t3"), setOf("M3 Song")),
            ArtistBatchSourceContext("lib-e", "M4", listOf("e_a4"), setOf("M4 Shared"), listOf("e_t4"), setOf("M4 Track")),
            ArtistBatchSourceContext("lib-e", "M5", listOf("e_a5"), setOf("M5 ReadOnly"), listOf("e_t5"), setOf("M5 T"), sourceReadOnly = true),
            ArtistBatchSourceContext("lib-e", "M6", listOf("e_a6"), setOf("M6 Alb"), listOf("e_t6"), setOf("M6 T")),
        )

        val disc = coord.startSession("one:lib-e", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), sources)
        // M1 untouched, M2 hero already fetched BEFORE M3 accepted!
        assertFalse("M1" in gw.searchCalls)
        assertFalse(m1 in gw.profileCalls)
        val m2Unit = disc.units.single { it.displayName == "M2" }
        assertEquals(ArtistEnrichmentFieldStatus.READY, m2Unit.heroStatus)
        val m1Unit = disc.units.single { it.displayName == "M1" }
        assertEquals(ArtistEnrichmentFieldStatus.PROTECTED_MANUAL, m1Unit.portraitStatus)
        assertEquals(ArtistIdentityResolutionClass.BLOQUEADA, disc.units.single { it.displayName == "M5" }.classification)
        assertEquals(ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO, disc.units.single { it.displayName == "M4" }.classification)
        assertEquals(ArtistIdentityResolutionClass.ERROR_TEMPORAL, disc.units.single { it.displayName == "M6" }.classification)
        assertFalse("M5" in gw.searchCalls)
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, disc.status)

        // Approve M3 while M6's 30s MusicBrainz cooldown is active (R5.1 §15.5 + R5.1.4 AUD01 Q03):
        // M3 is confirmed and downloads non-MB fields (portrait+hero=2), while M3 bio waits on MusicBrainz quota
        // (total 8/9 ready fields: M1=3, M2=3, M3=2).
        val m3Proposal = disc.reliableProposals.single { it.displayName == "M3" }
        val afterM3 = coord.approveProposals(disc.sessionId!!, setOf(m3Proposal.unitId))
        assertEquals(3, afterM3.progress.confirmedIdentities)
        assertEquals(8, afterM3.progress.fieldsReady)
        assertFalse(m3 in gw.profileCalls)
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, afterM3.status)
        assertEquals(1, afterM3.progress.ambiguousCount)
        assertEquals(1, afterM3.progress.blockedCount)
        assertEquals(1, afterM3.progress.researchErrorCount)

        // Early resume before quota window expires does NOT advance (E62).
        val stillPaused = coord.resumeSession(disc.sessionId!!)
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, stillPaused.status)
        assertEquals(8, stillPaused.progress.fieldsReady)
        assertFalse(m3 in gw.profileCalls)

        // After quota expires, resume completes M3 bio (9/9 ready) and resolves M6 as a bounded proposal
        // without touching M1!
        nowMs += 31_000L
        gw.quotaSearch.remove("M6")
        gw.search["M6"] = listOf(ArtistLookupCandidate(m6, "M6"))
        gw.evidence[m6] = ArtistCandidateDiscographyEvidence(m6, listOf(ArtistCandidateReleaseEvidence(makeMbid(7106), "M6 Alb")), listOf(ArtistCandidateRecordingEvidence(makeMbid(7206), "M6 T")))
        val afterExpiry = coord.resumeSession(disc.sessionId!!)
        assertEquals(3, afterExpiry.progress.confirmedIdentities)
        assertEquals(9, afterExpiry.progress.fieldsReady)
        assertTrue(m3 in gw.profileCalls)
        assertFalse("M1" in gw.searchCalls)
        assertFalse(m1 in gw.profileCalls)
        assertTrue(afterExpiry.reliableProposals.any { it.displayName == "M6" })
    }

    // -----------------------------------------------------------------------
    // Matrix Regressions: E01, E03, E09, E10, E14, E15, E21, E30, E51, E54, E55, E60, E63, E65
    // -----------------------------------------------------------------------
    @Test
    fun matrix_modeIsolation_privacy_unicode_veto_andResilience() = runBlocking {
        // E09: compilation/collaboration never auto-resolved
        val collab = ArtistIdentityResolutionEngine.classify(
            ArtistLocalEvidenceInput("lib", "Daft Punk feat. Pharrell", setOf("RAM"), setOf("Get Lucky"), emptyList(), emptySet(), emptySet(), emptySet(), true),
            listOf(ArtistExternalCandidateInput(makeMbid(801), "Daft Punk", releaseGroupTitles = setOf("RAM"))),
        )
        assertEquals(ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO, collab.resolutionClass)

        // E10: Unicode artists preserve literal credit (Björk, Sigur Rós, Japanese, Arabic)
        for (name in listOf("Björk", "Sigur Rós", "Los Ángeles Negros", "坂本龍一", "فيروز")) {
            val mb = makeMbid(810 + name.hashCode().and(0xFF))
            val d = ArtistIdentityResolutionEngine.classify(
                ArtistLocalEvidenceInput("lib", name, setOf("Alb $name"), setOf("Trk $name"), emptyList(), setOf(mb), emptySet(), emptySet(), true),
                listOf(ArtistExternalCandidateInput(mb, name)),
            )
            assertEquals(ArtistIdentityResolutionClass.ALTA_CONFIANZA, d.resolutionClass)
            assertEquals(ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED, d.evidenceLevel)
        }

        // E14 / E55: Role incompatibility downgrades to PROBABLE
        val wrongRole = ArtistIdentityResolutionEngine.classify(
            ArtistLocalEvidenceInput("lib", "Solo", setOf("One Alb"), setOf("One Trk"), emptyList(), emptySet(), emptySet(), emptySet(), true),
            listOf(ArtistExternalCandidateInput(makeMbid(855), "Solo", releaseGroupTitles = setOf("One Alb"), recordingTitles = setOf("One Trk"), releaseGroupMainRoleTitles = emptySet(), recordingMainRoleTitles = emptySet())),
        )
        assertEquals(ArtistIdentityResolutionClass.PROBABLE, wrongRole.resolutionClass)

        // E15: Order independence
        val candA = ArtistExternalCandidateInput(makeMbid(861), "Dup", releaseGroupTitles = setOf("Shared"), recordingTitles = setOf("Song"))
        val candB = ArtistExternalCandidateInput(makeMbid(862), "Dup", releaseGroupTitles = setOf("Shared"), recordingTitles = setOf("Song"))
        val local = ArtistLocalEvidenceInput("lib", "Dup", setOf("Shared"), setOf("Song"), emptyList(), emptySet(), emptySet(), emptySet(), true)
        assertEquals(
            ArtistIdentityResolutionEngine.classify(local, listOf(candA, candB)).resolutionClass,
            ArtistIdentityResolutionEngine.classify(local, listOf(candB, candA)).resolutionClass,
        )

        // E54: No transitive merge across distinct MBIDs
        val decA = ArtistIdentityDecision(ArtistIdentityResolutionClass.ALTA_CONFIANZA, ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED, makeMbid(871), "A", emptySet(), "")
        val decC = ArtistIdentityDecision(ArtistIdentityResolutionClass.ALTA_CONFIANZA, ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED, makeMbid(872), "C", emptySet(), "")
        assertFalse(ArtistIdentityResolutionEngine.shouldGroupIntoSingleProposal("A", "C", decA, decC, emptySet()))

        // E03 + E51: IDENTIFY mode downloads 0 fields; UNIFY makes 0 network calls; allowSendTitles=false skips fetchCandidateEvidence!
        val gw = FakeGateway().apply {
            val m = makeMbid(880)
            search["Quiet"] = listOf(ArtistLookupCandidate(m, "Quiet"))
            evidence[m] = ArtistCandidateDiscographyEvidence(m, listOf(ArtistCandidateReleaseEvidence(makeMbid(881), "Q Alb")))
        }
        val coord = newCoordinator(gw, FakeArtworkRunner(artworkStore, tempDir))
        val src = listOf(ArtistBatchSourceContext("lib-m", "Quiet", listOf("qa"), setOf("Q Alb"), listOf("qt"), setOf("Q T")))
        val unify = coord.startSession("one:lib-m", ArtistEnrichmentRunMode.UNIFY, ArtistEnrichmentPermissions(), src)
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, unify.status)
        assertTrue(gw.searchCalls.isEmpty())

        coord.startSession("one:lib-m", ArtistEnrichmentRunMode.IDENTIFY, ArtistEnrichmentPermissions(allowSendTitlesForDisambiguation = false), src)
        // R5.1.5 R09: Public MBID discography lookup is allowed ONLY with empty preferredTrackTitles (zero local titles sent).
        assertTrue(gw.evidenceCalls.isEmpty() || gw.preferredTitlesSent.all { it.isEmpty() })
        assertTrue(gw.profileCalls.isEmpty())

        // E30 & E63: Network unavailable pauses cleanly; storage full pauses cleanly.
        val netPaused = newCoordinator(gw, FakeArtworkRunner(artworkStore, tempDir), network = { false })
            .startSession("one:lib-net", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), src)
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_NETWORK, netPaused.status)

        val diskMbid = makeMbid(880)
        gw.search["Disk"] = listOf(ArtistLookupCandidate(diskMbid, "Disk"))
        val diskPaused = newCoordinator(gw, FakeArtworkRunner(artworkStore, tempDir), storage = { false })
            .startSession("one:lib-disk", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), listOf(
                ArtistBatchSourceContext("lib-disk", "Disk", listOf("da"), setOf("D Alb"), listOf("dt"), setOf("D T"), embeddedArtistMbids = setOf(diskMbid)),
            ))
        assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, diskPaused.status)
        val pausedApprove = newCoordinator(gw, FakeArtworkRunner(artworkStore, tempDir), storage = { false })
            .approveProposals(diskPaused.sessionId!!, diskPaused.reliableProposals.map { it.unitId }.toSet())
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_STORAGE, pausedApprove.status)

        // E21 / E53: Keep Separate veto persists across sessions!
        coord.keepSeparate("lib-veto", "band-x", "Band-X", "a1", "a2")
        val vetoKey = ArtistIdentityResolutionEngine.vetoPairKey("band-x\u0001a1", "Band-X\u0001a2")
        assertTrue(db.artistIdentityDao().getActiveVetoes("lib-veto").any { it.vetoPairKey == vetoKey })
        assertFalse(ArtistIdentityResolutionEngine.shouldGroupIntoSingleProposal("band-x", "Band-X", decA, decA, setOf(vetoKey), "a1", "a2"))

        // E65: User-excluded field blocks future retries!
        val excl = coord.setFieldExcludedByUser(diskPaused.sessionId!!, diskPaused.reliableProposals.single().unitId, ArtistEnrichmentField.HERO, true)
        assertTrue(excl.units.single().heroExcludedByUser)
        assertEquals(ArtistEnrichmentFieldStatus.EXCLUDED, excl.units.single().heroStatus)
    }

    private class FakeGateway : ArtistEnrichmentGateway {
        val search = mutableMapOf<String, List<ArtistLookupCandidate>>()
        val evidence = mutableMapOf<String, ArtistCandidateDiscographyEvidence>()
        val profiles = mutableMapOf<String, ArtistExternalProfile>()
        val quotaSearch = mutableMapOf<String, Long>()
        val searchCalls = mutableListOf<String>()
        val evidenceCalls = mutableListOf<String>()
        val preferredTitlesSent = mutableListOf<Set<String>>()
        val profileCalls = mutableListOf<String>()

        override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
            searchCalls += localCredit
            quotaSearch[localCredit]?.let { throw ArtistProviderQuotaException(it) }
            return search[localCredit].orEmpty()
        }

        override suspend fun fetchCandidateEvidence(mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int, preferredTrackTitles: Set<String>): ArtistCandidateDiscographyEvidence {
            evidenceCalls += mbid
            preferredTitlesSent += preferredTrackTitles
            return evidence[mbid] ?: ArtistCandidateDiscographyEvidence(mbid)
        }

        override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
            profileCalls += mbid
            return profiles[mbid] ?: error("missing $mbid")
        }

        override suspend fun refreshProfile(mbid: String): ArtistExternalProfile = confirmedProfile(mbid)
    }

    private class TestArtworkStore(private val dir: File) : ArtistArtworkStore {
        val map = mutableMapOf<String, MutableMap<ArtworkSlot, ArtistArtworkSelection>>()
        private fun key(a: ArtistIdentityAnchor) = "${a.libraryId}|${a.creditKey}|${a.albumGroupKey}|${a.confirmedMbid}"
        fun seedReady(anchor: ArtistIdentityAnchor, slot: ArtworkSlot, manual: Boolean) {
            val f = File(dir, "${anchor.confirmedMbid}_${slot.name}.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            map.getOrPut(key(anchor)) { mutableMapOf() }[slot] = ArtistArtworkSelection(
                slot = slot, assetId = "c:${anchor.confirmedMbid}:$slot", confirmedMbid = anchor.confirmedMbid,
                localImagePath = f.absolutePath, focus = ArtworkFocus(), manuallyChosen = manual,
                revision = 1L, source = ArtworkSource.COMMONS_P18, status = ArtworkLoadStatus.READY,
            )
        }
        override suspend fun load(anchor: ArtistIdentityAnchor) = map[key(anchor)]?.values?.toList().orEmpty()
        override suspend fun loadAsset(assetId: String) = map.values.flatMap { it.values }.firstOrNull { it.assetId == assetId }
        override suspend fun save(anchor: ArtistIdentityAnchor, candidate: ArtistArtworkCandidate, slot: ArtworkSlot, downloaded: DownloadedArtwork, focus: ArtworkFocus, manuallyChosen: Boolean): ArtistArtworkSelection {
            val s = ArtistArtworkSelection(
                slot = slot, assetId = candidate.stableAssetId, confirmedMbid = anchor.confirmedMbid,
                localImagePath = File(dir, downloaded.relativePath).absolutePath, focus = focus,
                manuallyChosen = manuallyChosen, revision = 1L, source = candidate.source, status = ArtworkLoadStatus.READY,
            )
            map.getOrPut(key(anchor)) { mutableMapOf() }[slot] = s
            return s
        }
        override suspend fun updateFocus(anchor: ArtistIdentityAnchor, slot: ArtworkSlot, focus: ArtworkFocus): Boolean = false
        override suspend fun clear(anchor: ArtistIdentityAnchor) { map.remove(key(anchor)) }
        override suspend fun counts(): Pair<Int, Int> = map.values.sumOf { it.size } to map.size
    }

    private class FakeArtworkRunner(private val artStore: TestArtworkStore, private val dir: File) : ArtistBatchSlotArtworkRunner {
        override suspend fun resolveSlots(
            anchor: ArtistIdentityAnchor,
            albumIds: List<String>,
            requestedSlots: Set<ArtworkSlot>,
            repairOnly: Boolean,
            forceRefresh: Boolean,
            validateContext: suspend () -> Unit,
        ): ArtworkResolutionReport {
            validateContext()
            val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
            for (slot in requestedSlots) {
                val f = File(dir, "${anchor.confirmedMbid}_${slot.name}.jpg").apply { writeBytes(byteArrayOf(9, 8, 7)) }
                val c = ArtistArtworkCandidate(ArtworkSource.COMMONS_P18, "c:${anchor.confirmedMbid}:$slot", anchor.confirmedMbid, anchor.verifiedQid, "https://commons.wikimedia.org/wiki/File:T.jpg", "https://upload.wikimedia.org/T.jpg", 1280, 720, "image/jpeg", "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/", "A", "A", ArtworkEvidence.VERIFIED_QID_REFERENCE, ArtworkRights.VERIFIED_ALLOWED, f.name, "0".repeat(64))
                saved[slot] = artStore.save(anchor, c, slot, DownloadedArtwork(f.name, "0".repeat(64), 1280, 720, "image/jpeg"), ArtworkFocus(), false)
            }
            return ArtworkResolutionReport(ArtworkLoadStatus.READY, emptyList(), saved.mapValues { it.value.assetId }, saved)
        }
    }
}
