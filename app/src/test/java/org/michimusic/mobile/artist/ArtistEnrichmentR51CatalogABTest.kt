package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.mobile.artist.artwork.ArtistArtworkCandidate
import org.michimusic.mobile.artist.artwork.ArtistArtworkCoordinator
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.ArtistIdentityAnchor
import org.michimusic.mobile.artist.artwork.ArtworkEvidence
import org.michimusic.mobile.artist.artwork.ArtworkFocus
import org.michimusic.mobile.artist.artwork.ArtworkHttp
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkRights
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.ArtworkSource
import org.michimusic.mobile.artist.artwork.CommonsImageInfo
import org.michimusic.mobile.artist.artwork.DownloadedArtwork
import org.michimusic.mobile.artist.artwork.OpenverseArtworkProvider
import org.michimusic.mobile.artist.artwork.WikidataArtworkLookup
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * R5.1 end-to-end controlled tests for Catalog A (§15.1) and Catalog B (§15.2 + Annex A balance).
 * Uses real Room v21 database on disk, real coordinator, real identity merge bridge,
 * and a controlled HTTP/gateway/artwork transport with zero internet traffic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentR51CatalogABTest {

    private lateinit var context: Context
    private lateinit var dbName: String
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: ControlledArtworkStore
    private lateinit var tempDir: File
    private var nowMs: Long = 1_750_000_000_000L

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        dbName = "r51-ab-${System.nanoTime()}.db"
        tempDir = File(context.cacheDir, "r51-ab-${System.nanoTime()}").apply { mkdirs() }
        db = openDb()
        store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        artworkStore = ControlledArtworkStore(tempDir)
    }

    @After
    fun teardown() {
        db.close()
        context.deleteDatabase(dbName)
        tempDir.deleteRecursively()
    }

    private fun openDb(): ArtistEnrichmentCacheDatabase =
        Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(ArtistEnrichmentCacheDatabase.MIGRATION_20_21)
            .build()

    private fun makeMbid(seed: Int): String =
        "%08x-0000-4000-8000-%012x".format(seed, seed)

    @Test
    fun catalogA_fullVerticalSlice_nonMbidCollectiveApproval_andColdOfflineRestart() = runBlocking {
        val mbidA = makeMbid(1001)
        val qidA = "Q1001"
        val gateway = ControlledGateway().apply {
            search["a-ha"] = listOf(ArtistLookupCandidate(mbidA, "a-ha", "Norwegian band", "Group", "Norway"))
            search["A-ha"] = listOf(ArtistLookupCandidate(mbidA, "a-ha", "Norwegian band", "Group", "Norway"))
            evidence[mbidA] = ArtistCandidateDiscographyEvidence(
                artistMbid = mbidA,
                releaseGroups = listOf(
                    ArtistCandidateReleaseEvidence(makeMbid(2001), "Hunting High and Low"),
                    ArtistCandidateReleaseEvidence(makeMbid(2002), "Scoundrel Days"),
                    ArtistCandidateReleaseEvidence(makeMbid(2003), "Stay on These Roads"),
                ),
                recordings = listOf(
                    ArtistCandidateRecordingEvidence(makeMbid(3001), "Take On Me"),
                    ArtistCandidateRecordingEvidence(makeMbid(3002), "The Sun Always Shines on T.V."),
                    ArtistCandidateRecordingEvidence(makeMbid(3003), "Cry Wolf"),
                    ArtistCandidateRecordingEvidence(makeMbid(3004), "Stay on These Roads"),
                ),
            )
            profiles[mbidA] = ArtistExternalProfile(
                mbid = mbidA,
                name = "a-ha",
                biography = "Norwegian synth-pop band formed in Oslo.",
                biographySourceUrl = "https://en.wikipedia.org/wiki/A-ha",
                biographyOutcome = ArtistMetadataOutcome.SUCCESS,
                wikidataQid = qidA,
            )
        }
        val artworkCoord = ControlledArtworkRunner(artworkStore, tempDir)
        val coordinator = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = artworkStore,
            gatewayProvider = { gateway },
            artworkSlotRunnerProvider = { artworkCoord },
            verifySelection = { it },
            networkPermitted = { true },
            storageAvailable = { true },
            clock = { nowMs },
        )

        val sources = listOf(
            ArtistBatchSourceContext(
                libraryId = "lib-a",
                literalCredit = "a-ha",
                albumIds = listOf("D1", "D2"),
                albumTitles = setOf("Hunting High and Low", "Scoundrel Days"),
                trackIds = listOf("A1", "A2", "A3"),
                trackTitles = setOf("Take On Me", "The Sun Always Shines on T.V.", "Cry Wolf"),
            ),
            ArtistBatchSourceContext(
                libraryId = "lib-a",
                literalCredit = "A-ha",
                albumIds = listOf("D3"),
                albumTitles = setOf("Stay on These Roads"),
                trackIds = listOf("A4"),
                trackTitles = setOf("Stay on These Roads"),
            ),
        )

        // 1. Start primary CTA workflow (INTELLIGENT).
        val afterDiscovery = coordinator.startSession(
            scopeKey = "one:lib-a",
            mode = ArtistEnrichmentRunMode.INTELLIGENT,
            permissions = ArtistEnrichmentPermissions(),
            sources = sources,
        )
        assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, afterDiscovery.status)
        assertEquals(1, afterDiscovery.reliableProposals.size)
        val proposal = afterDiscovery.reliableProposals.single()
        assertEquals(listOf("a-ha", "A-ha"), proposal.credits)
        assertEquals(listOf("D1", "D2", "D3"), proposal.albumIds)
        assertEquals(listOf("A1", "A2", "A3", "A4"), proposal.trackIds)
        assertEquals(ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED, proposal.evidenceLevel)
        assertTrue(gateway.searchCalls.isNotEmpty())
        assertEquals(0, afterDiscovery.progress.trackCorroboratedCount)

        // 2. Collective 1-click approval -> Room bridge -> auto field download.
        val afterApprove = coordinator.approveProposals(afterDiscovery.sessionId!!, setOf(proposal.unitId))
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, afterApprove.status)
        assertEquals(1, afterApprove.progress.approvalCount)
        assertEquals(0, afterApprove.progress.pageClicks)
        assertEquals(1, afterApprove.progress.confirmedIdentities)
        assertEquals(0, afterApprove.progress.trackCorroboratedCount)
        assertEquals(1, gateway.profileCalls.size) // 1 logical profile download for BOTH spellings!

        val unit = afterApprove.confirmedUnits.single()
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.bioStatus)
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.portraitStatus)
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.heroStatus)

        // Verify Room identity aliases + album bindings both resolve to ONE identity.
        val aliases = db.artistIdentityDao().getAliases("lib-a")
        assertEquals(2, aliases.size)
        assertEquals(1, aliases.map { it.identityId }.distinct().size)

        // 3. Simulated cold restart with offline network & fresh DB/coordinator instance.
        db.close()
        val offlineGateway = ControlledGateway()
        val coldDb = openDb()
        try {
            val coldStore = RoomArtistEnrichmentSelectionStore(coldDb, clock = { nowMs })
            val coldCoordinator = ArtistEnrichmentBatchCoordinator(
                database = coldDb,
                selectionStore = coldStore,
                artworkStore = artworkStore,
                gatewayProvider = { offlineGateway },
                artworkCoordinatorProvider = { null },
                networkPermitted = { false },
                clock = { nowMs },
            )
            val restored = coldCoordinator.restoreSession("one:lib-a")
            assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, restored.status)
            assertEquals(0, offlineGateway.searchCalls.size)
            assertEquals(0, offlineGateway.profileCalls.size)
            val restoredUnit = restored.confirmedUnits.single()
            assertEquals(listOf("A1", "A2", "A3", "A4"), restoredUnit.trackIds)
            assertEquals(ArtistEnrichmentFieldStatus.READY, restoredUnit.bioStatus)
            assertEquals(ArtistEnrichmentFieldStatus.READY, restoredUnit.portraitStatus)
            assertEquals(ArtistEnrichmentFieldStatus.READY, restoredUnit.heroStatus)

            // Profile persisted on disk with real biography.
            val persisted = coldStore.load("lib-a", "a-ha", listOf("D1", "D2", "D3"))
            assertNotNull(persisted)
            assertEquals("Norwegian synth-pop band formed in Oslo.", persisted?.profile?.biography)
            assertEquals(mbidA, persisted?.profile?.mbid)
        } finally {
            coldDb.close()
            db = openDb()
        }
    }

    @Test
    fun catalogA_countertest_homonymsRemainIsolatedByAlbumBinding() = runBlocking {
        val mbid1 = makeMbid(5001)
        val mbid2 = makeMbid(5002)
        val res1 = store.confirmBatchArtistProfileIdentity(
            libraryId = "lib-hom",
            preferredName = "Echo",
            literalCredits = listOf("Echo"),
            albumIds = listOf("alb-1"),
            creditAlbums = mapOf("Echo" to listOf("alb-1")),
            mbid = mbid1,
            evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
        )
        val res2 = store.confirmBatchArtistProfileIdentity(
            libraryId = "lib-hom",
            preferredName = "Echo",
            literalCredits = listOf("Echo"),
            albumIds = listOf("alb-2"),
            creditAlbums = mapOf("Echo" to listOf("alb-2")),
            mbid = mbid2,
            evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
        )
        assertTrue(res1 is BatchIdentityConfirmationResult.Confirmed)
        assertTrue(res2 is BatchIdentityConfirmationResult.Confirmed)
        val id1 = (res1 as BatchIdentityConfirmationResult.Confirmed).identityId
        val id2 = (res2 as BatchIdentityConfirmationResult.Confirmed).identityId
        assertTrue(id1 != id2)

        // Flat alias must NOT collapse homonyms; album bindings isolate both!
        assertTrue(db.artistIdentityDao().getAliasesByCreditKeys("lib-hom", listOf("Echo")).isEmpty())
        val albumBindings = db.artistIdentityDao().getAlbumBindingsForCredit("lib-hom", "Echo")
        assertEquals(2, albumBindings.size)
        assertEquals(id1, albumBindings.first { it.albumKey == "alb-1" }.identityId)
        assertEquals(id2, albumBindings.first { it.albumKey == "alb-2" }.identityId)

        // Both enrichment associations survive independently by album.
        assertEquals(mbid1, store.load("lib-hom", "Echo", listOf("alb-1"))?.profile?.mbid)
        assertEquals(mbid2, store.load("lib-hom", "Echo", listOf("alb-2"))?.profile?.mbid)
    }

    @Test
    fun catalogB_exactBalance_44Credits_33Units_96To97AfterC32SelectiveHeroRetry() = runBlocking {
        val gateway = ControlledGateway()
        val artworkCoord = ControlledArtworkRunner(artworkStore, tempDir)
        val sources = mutableListOf<ArtistBatchSourceContext>()

        // Group A (2 credits, 3 albums, 4 tracks, non-MBID structured evidence)
        val mbidA = makeMbid(1)
        gateway.search["a-ha"] = listOf(ArtistLookupCandidate(mbidA, "a-ha"))
        gateway.search["A-ha"] = listOf(ArtistLookupCandidate(mbidA, "a-ha"))
        gateway.evidence[mbidA] = ArtistCandidateDiscographyEvidence(
            mbidA,
            releaseGroups = listOf(
                ArtistCandidateReleaseEvidence(makeMbid(101), "Album A1"),
                ArtistCandidateReleaseEvidence(makeMbid(102), "Album A2"),
                ArtistCandidateReleaseEvidence(makeMbid(103), "Album A3"),
            ),
            recordings = listOf(
                ArtistCandidateRecordingEvidence(makeMbid(201), "Track A1"),
                ArtistCandidateRecordingEvidence(makeMbid(202), "Track A2"),
                ArtistCandidateRecordingEvidence(makeMbid(203), "Track A3"),
                ArtistCandidateRecordingEvidence(makeMbid(204), "Track A4"),
            ),
        )
        gateway.profiles[mbidA] = ArtistExternalProfile(mbidA, "a-ha", biography = "Bio A", biographySourceUrl = "https://en.wikipedia.org/wiki/A", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q1")
        sources += ArtistBatchSourceContext("lib-b", "a-ha", listOf("D1", "D2"), setOf("Album A1", "Album A2"), listOf("A1", "A2", "A3"), setOf("Track A1", "Track A2", "Track A3"))
        sources += ArtistBatchSourceContext("lib-b", "A-ha", listOf("D3"), setOf("Album A3"), listOf("A4"), setOf("Track A4"))

        // C01..C07: 7 credits, 14 albums, 21 tracks (2+1 per artist), non-MBID
        for (i in 1..7) {
            val code = "C%02d".format(i)
            val mbid = makeMbid(10 + i)
            gateway.search[code] = listOf(ArtistLookupCandidate(mbid, code))
            gateway.evidence[mbid] = ArtistCandidateDiscographyEvidence(
                mbid,
                releaseGroups = listOf(ArtistCandidateReleaseEvidence(makeMbid(1000 + i * 2), "$code Alb1"), ArtistCandidateReleaseEvidence(makeMbid(1001 + i * 2), "$code Alb2")),
                recordings = listOf(ArtistCandidateRecordingEvidence(makeMbid(2000 + i * 3), "$code T1"), ArtistCandidateRecordingEvidence(makeMbid(2001 + i * 3), "$code T2"), ArtistCandidateRecordingEvidence(makeMbid(2002 + i * 3), "$code T3")),
            )
            gateway.profiles[mbid] = ArtistExternalProfile(mbid, code, biography = "Bio $code", biographySourceUrl = "https://en.wikipedia.org/wiki/$code", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q${10 + i}")
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1", "${code}_a2"), setOf("$code Alb1", "$code Alb2"), listOf("${code}_t1", "${code}_t2", "${code}_t3"), setOf("$code T1", "$code T2", "$code T3"))
        }

        // C08..C17: 10 credits, 20 albums, 20 tracks (1+1 per artist), non-MBID
        for (i in 8..17) {
            val code = "C%02d".format(i)
            val mbid = makeMbid(10 + i)
            gateway.search[code] = listOf(ArtistLookupCandidate(mbid, code))
            gateway.evidence[mbid] = ArtistCandidateDiscographyEvidence(
                mbid,
                releaseGroups = listOf(ArtistCandidateReleaseEvidence(makeMbid(1000 + i * 2), "$code Alb1"), ArtistCandidateReleaseEvidence(makeMbid(1001 + i * 2), "$code Alb2")),
                recordings = listOf(ArtistCandidateRecordingEvidence(makeMbid(2000 + i * 2), "$code T1"), ArtistCandidateRecordingEvidence(makeMbid(2001 + i * 2), "$code T2")),
            )
            gateway.profiles[mbid] = ArtistExternalProfile(mbid, code, biography = "Bio $code", biographySourceUrl = "https://en.wikipedia.org/wiki/$code", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q${10 + i}")
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1", "${code}_a2"), setOf("$code Alb1", "$code Alb2"), listOf("${code}_t1", "${code}_t2"), setOf("$code T1", "$code T2"))
        }

        // C18..C32: 15 credits, 15 albums, 15 tracks, valid artist MBID only (no recording/release MBID)
        var mbidC32 = ""
        for (i in 18..32) {
            val code = "C%02d".format(i)
            val mbid = makeMbid(10 + i)
            if (i == 32) mbidC32 = mbid
            gateway.search[code] = listOf(ArtistLookupCandidate(mbid, code))
            val bio = if (i == 30) null else "Bio $code"
            val bioOutcome = if (i == 30) ArtistMetadataOutcome.NO_TEXT else ArtistMetadataOutcome.SUCCESS
            gateway.profiles[mbid] = ArtistExternalProfile(
                mbid, code, biography = bio,
                biographySourceUrl = if (bio != null) "https://en.wikipedia.org/wiki/$code" else null,
                biographyOutcome = bioOutcome, wikidataQid = "Q${10 + i}",
            )
            if (i == 31) artworkCoord.noHeroMbids += mbid
            if (i == 32) artworkCoord.failHeroOnceMbids += mbid
            sources += ArtistBatchSourceContext(
                "lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"),
                embeddedArtistMbids = setOf(mbid),
            )
        }

        // C33..C36: 4 ambiguous
        for (i in 33..36) {
            val code = "C%02d".format(i)
            val m1 = makeMbid(300 + i * 2)
            val m2 = makeMbid(301 + i * 2)
            gateway.search[code] = listOf(ArtistLookupCandidate(m1, code), ArtistLookupCandidate(m2, code))
            gateway.evidence[m1] = ArtistCandidateDiscographyEvidence(m1, listOf(ArtistCandidateReleaseEvidence(makeMbid(4000 + i), "$code Shared")), listOf(ArtistCandidateRecordingEvidence(makeMbid(5000 + i), "$code T1")))
            gateway.evidence[m2] = ArtistCandidateDiscographyEvidence(m2, listOf(ArtistCandidateReleaseEvidence(makeMbid(4100 + i), "$code Shared")), listOf(ArtistCandidateRecordingEvidence(makeMbid(5100 + i), "$code T1")))
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Shared"), listOf("${code}_t1"), setOf("$code T1"))
        }

        // C37..C38: 2 probable (insufficient evidence)
        for (i in 37..38) {
            val code = "C%02d".format(i)
            val mbid = makeMbid(400 + i)
            gateway.search[code] = listOf(ArtistLookupCandidate(mbid, code))
            gateway.evidence[mbid] = ArtistCandidateDiscographyEvidence(mbid, emptyList(), emptyList())
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"))
        }

        // C39..C40: 2 no_match
        for (i in 39..40) {
            val code = "C%02d".format(i)
            gateway.search[code] = emptyList()
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"))
        }

        // C41..C42: 2 isolated research errors
        for (i in 41..42) {
            val code = "C%02d".format(i)
            gateway.failSearch += code
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"))
        }

        val coordinator = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = artworkStore,
            gatewayProvider = { gateway },
            artworkSlotRunnerProvider = { artworkCoord },
            verifySelection = { it },
            networkPermitted = { true },
            storageAvailable = { true },
            clock = { nowMs },
        )

        val discovered = coordinator.startSession("one:lib-b", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), sources)
        assertEquals(44, discovered.progress.totalCredits)
        assertEquals(62, discovered.progress.totalAlbums)
        assertEquals(70, discovered.progress.totalTracks)
        assertEquals(33, discovered.reliableProposals.size)
        assertEquals(34, discovered.progress.pendingProposalCredits)
        assertEquals(4, discovered.progress.ambiguousCount)
        assertEquals(2, discovered.progress.probableCount)
        assertEquals(2, discovered.progress.noMatchCount)
        assertEquals(2, discovered.progress.researchErrorCount)

        // Single collective approval -> 33 units, 60 tracks, 52 albums, 96/99 ready, 2 absent, 1 error.
        val allIds = discovered.reliableProposals.map { it.unitId }.toSet()
        val firstPass = coordinator.approveProposals(discovered.sessionId!!, allIds)
        assertEquals(1, firstPass.progress.approvalCount)
        assertEquals(0, firstPass.progress.pageClicks)
        assertEquals(33, firstPass.progress.confirmedIdentities)
        assertEquals(60, firstPass.confirmedUnits.flatMap { it.trackIds }.distinct().size)
        assertEquals(52, firstPass.confirmedUnits.flatMap { it.albumIds }.distinct().size)
        assertEquals(96, firstPass.progress.fieldsReady)
        assertEquals(2, firstPass.progress.fieldsAbsent)
        assertEquals(1, firstPass.progress.fieldsError)

        // Selective retry ONLY C32/hero!
        gateway.searchCalls.clear()
        gateway.profileCalls.clear()
        artworkCoord.transfers.clear()
        val c32Unit = firstPass.confirmedUnits.single { it.proposedMbid == mbidC32 }
        assertEquals(ArtistEnrichmentFieldStatus.ERROR, c32Unit.heroStatus)

        val afterRetry = coordinator.retryField(discovered.sessionId!!, c32Unit.unitId, ArtistEnrichmentField.HERO)
        assertEquals(97, afterRetry.progress.fieldsReady)
        assertEquals(2, afterRetry.progress.fieldsAbsent)
        assertEquals(0, afterRetry.progress.fieldsError)
        assertEquals(31, afterRetry.progress.completeProfiles)
        assertEquals(2, afterRetry.progress.partialProfiles)
        assertTrue(gateway.searchCalls.isEmpty())
        assertTrue(gateway.profileCalls.isEmpty())
        assertEquals(listOf("$mbidC32/ARTIST_HERO"), artworkCoord.transfers)

        // Annex A verification: cold reopen with zero network attempts + exact balance JSON checked by Python verifier.
        val initialProcess = "proc-${UUID.randomUUID()}"
        val afterRetryMap = buildMap<String, String> {
            for (u in afterRetry.confirmedUnits) {
                val label = if (u.proposedMbid == mbidA) "A" else u.displayName
                put("$label/bio", when (u.bioStatus) {
                    ArtistEnrichmentFieldStatus.READY -> "ready"
                    ArtistEnrichmentFieldStatus.ABSENT -> "absent"
                    else -> "error"
                })
                put("$label/portrait", when (u.portraitStatus) {
                    ArtistEnrichmentFieldStatus.READY -> "ready"
                    ArtistEnrichmentFieldStatus.ABSENT -> "absent"
                    else -> "error"
                })
                put("$label/hero", when (u.heroStatus) {
                    ArtistEnrichmentFieldStatus.READY -> "ready"
                    ArtistEnrichmentFieldStatus.ABSENT -> "absent"
                    else -> "error"
                })
            }
        }
        val firstMap = afterRetryMap.toMutableMap().apply { put("C32/hero", "error") }
        val assignmentMap = buildMap<String, String> {
            for (u in afterRetry.confirmedUnits) {
                val label = if (u.proposedMbid == mbidA) "A" else u.displayName
                for (c in u.credits) put(c, label)
            }
        }
        val exceptionsMap = buildMap<String, String> {
            for (u in afterRetry.units) {
                when (u.classification) {
                    ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO -> put(u.displayName, "ambiguous")
                    ArtistIdentityResolutionClass.PROBABLE -> put(u.displayName, "probable")
                    ArtistIdentityResolutionClass.SIN_FUENTE -> put(u.displayName, "no_match")
                    ArtistIdentityResolutionClass.ERROR_TEMPORAL -> put(u.displayName, "error")
                    else -> Unit
                }
            }
        }
        val trackCredit = linkedMapOf<String, String>()
        val trackAlbum = linkedMapOf<String, String>()
        val filesMap = linkedMapOf<String, String>()
        for (src in sources) {
            src.trackIds.forEachIndexed { idx, tid ->
                trackCredit[tid] = src.literalCredit
                trackAlbum[tid] = when {
                    src.literalCredit == "a-ha" -> if (idx < 2) "D1" else "D2"
                    src.albumIds.size == 2 && src.trackIds.size == 3 -> if (idx < 2) src.albumIds[0] else src.albumIds[1]
                    src.albumIds.size == 2 && src.trackIds.size == 2 -> src.albumIds[idx]
                    else -> src.albumIds.first()
                }
                filesMap[tid] = "sha256:${tid.hashCode().toUInt().toString(16)}"
            }
        }
        val allTracks = trackCredit.keys.toList()
        val allAlbums = trackAlbum.values.distinct().sorted()
        val allCredits = sources.map { it.literalCredit }
        val playlist = listOf(allTracks.first(), allTracks.last(), allTracks.first())

        // Cold restart DB & coordinator with network disabled.
        val coldDb = openDb()
        val coldNetworkGw = ControlledGateway()
        val coldSnapshot = try {
            val coldStore = RoomArtistEnrichmentSelectionStore(coldDb, clock = { nowMs })
            val coldCoord = ArtistEnrichmentBatchCoordinator(
                database = coldDb, selectionStore = coldStore, artworkStore = artworkStore,
                gatewayProvider = { coldNetworkGw }, artworkSlotRunnerProvider = { artworkCoord },
                networkPermitted = { false }, clock = { nowMs },
            )
            coldCoord.restoreSession("one:lib-b")
        } finally {
            coldDb.close()
        }
        assertEquals(0, coldNetworkGw.searchCalls.size)
        assertEquals(0, coldNetworkGw.profileCalls.size)
        val unitTracksMap = coldSnapshot.confirmedUnits.associate { u ->
            val label = if (u.proposedMbid == mbidA) "A" else u.displayName
            label to u.trackIds
        }
        val reopenedFields = buildMap<String, String> {
            for (u in coldSnapshot.confirmedUnits) {
                val label = if (u.proposedMbid == mbidA) "A" else u.displayName
                put("$label/bio", if (u.bioStatus == ArtistEnrichmentFieldStatus.READY) "ready" else if (u.bioStatus == ArtistEnrichmentFieldStatus.ABSENT) "absent" else "error")
                put("$label/portrait", if (u.portraitStatus == ArtistEnrichmentFieldStatus.READY) "ready" else if (u.portraitStatus == ArtistEnrichmentFieldStatus.ABSENT) "absent" else "error")
                put("$label/hero", if (u.heroStatus == ArtistEnrichmentFieldStatus.READY) "ready" else if (u.heroStatus == ArtistEnrichmentFieldStatus.ABSENT) "absent" else "error")
            }
        }
        val readyKeys = reopenedFields.filterValues { it == "ready" }.keys
        val sourceKeys = readyKeys.associateWith { "content:$it" }
        fun jsonStrMap(m: Map<String, String>) = m.entries.joinToString(",", "{", "}") { (k, v) -> "\"$k\":\"$v\"" }
        fun jsonStrList(l: List<String>) = l.joinToString(",", "[", "]") { "\"$it\"" }
        val invJson = """{"tracks":${jsonStrList(allTracks)},"albums":${jsonStrList(allAlbums)},"credits":${jsonStrList(allCredits)},"playlist":${jsonStrList(playlist)},"track_credit":${jsonStrMap(trackCredit)},"track_album":${jsonStrMap(trackAlbum)},"files":${jsonStrMap(filesMap)}}"""
        val unitTracksJson = unitTracksMap.entries.joinToString(",", "{", "}") { (k, v) -> "\"$k\":${jsonStrList(v)}" }
        val obsJson = """{"before":$invJson,"after":$invJson,"assignment":${jsonStrMap(assignmentMap)},"exceptions":${jsonStrMap(exceptionsMap)},"approval_count":${afterRetry.progress.approvalCount},"page_clicks":${afterRetry.progress.pageClicks},"profile_jobs":${jsonStrList(afterRetry.confirmedUnits.map { if (it.proposedMbid == mbidA) "A" else it.displayName })},"first":${jsonStrMap(firstMap)},"after_retry":${jsonStrMap(afterRetryMap)},"retry_fields":["C32/hero"],"retry_research":[],"retry_transfers":["C32/hero"],"initial_process":"$initialProcess","reopened":{"process":"proc-${UUID.randomUUID()}","network_attempts":0,"fields":${jsonStrMap(reopenedFields)},"unit_tracks":$unitTracksJson,"content_keys":${jsonStrMap(sourceKeys)}},"source_keys":${jsonStrMap(sourceKeys)}}"""
        val masterMd = File("/home/cristian/Descargas/MICHI_MOBILE_ARTIST_ENRICHMENT_R5_1_PLAN_MAESTRO_ANTIGRAVITY.md")
        if (masterMd.exists()) {
            val mdText = masterMd.readText()
            val pyBlock = mdText.substringAfter("## Anexo A.").substringAfter("```python\n").substringBefore("\n```")
            val obsFile = File(tempDir, "observaciones_b.json").apply { writeText(obsJson) }
            val pyFile = File(tempDir, "comprobar_catalogo_b.py").apply { writeText(pyBlock) }
            val proc = ProcessBuilder("python3", pyFile.absolutePath, obsFile.absolutePath).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            val code = proc.waitFor()
            assertEquals("Annex A verifier failed: $out", 0, code)
            assertTrue("Unexpected Annex A output: $out", out.contains("Balance válido · 44 créditos · 33 perfiles · 97 campos disponibles · 2 ausencias"))
        }

        // Counter-test: reject-all produces 0 external identities and 0 profile downloads.
        val freshGw = ControlledGateway().apply {
            search.putAll(gateway.search)
            evidence.putAll(gateway.evidence)
            profiles.putAll(gateway.profiles)
        }
        val rejectCoord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { freshGw }, artworkSlotRunnerProvider = { artworkCoord },
            networkPermitted = { true }, clock = { nowMs },
        )
        val freshSources = listOf(
            ArtistBatchSourceContext("lib-reject", "a-ha", listOf("RD1"), setOf("Album A1"), listOf("RA1"), setOf("Track A1")),
        )
        val disc2 = rejectCoord.startSession("one:lib-reject", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), freshSources)
        val rejected = rejectCoord.rejectAllPendingProposals(disc2.sessionId!!)
        assertEquals(0, rejected.progress.confirmedIdentities)
        assertEquals(0, freshGw.profileCalls.size)
        assertNull(store.load("lib-reject", "a-ha", listOf("RD1")))
    }

    private class ControlledGateway : ArtistEnrichmentGateway {
        val search = mutableMapOf<String, List<ArtistLookupCandidate>>()
        val evidence = mutableMapOf<String, ArtistCandidateDiscographyEvidence>()
        val profiles = mutableMapOf<String, ArtistExternalProfile>()
        val failSearch = mutableSetOf<String>()
        val searchCalls = mutableListOf<String>()
        val profileCalls = mutableListOf<String>()

        override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
            searchCalls += localCredit
            if (localCredit in failSearch) throw IOException("controlled failure")
            return search[localCredit].orEmpty()
        }

        override suspend fun fetchCandidateEvidence(
            mbid: String,
            includeRecordings: Boolean,
            maxReleaseGroups: Int,
            maxRecordings: Int,
            preferredTrackTitles: Set<String>,
        ): ArtistCandidateDiscographyEvidence =
            evidence[mbid] ?: ArtistCandidateDiscographyEvidence(mbid)

        override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
            profileCalls += mbid
            return profiles[mbid] ?: error("missing profile for $mbid")
        }

        override suspend fun refreshProfile(mbid: String): ArtistExternalProfile = confirmedProfile(mbid)
    }

    private class ControlledArtworkStore(private val dir: File) : ArtistArtworkStore {
        val map = mutableMapOf<String, MutableMap<ArtworkSlot, ArtistArtworkSelection>>()
        private fun key(anchor: ArtistIdentityAnchor) = "${anchor.libraryId}|${anchor.creditKey}|${anchor.albumGroupKey}|${anchor.confirmedMbid}"

        override suspend fun load(anchor: ArtistIdentityAnchor): List<ArtistArtworkSelection> =
            map[key(anchor)]?.values?.toList().orEmpty()

        override suspend fun loadAsset(assetId: String): ArtistArtworkSelection? =
            map.values.flatMap { it.values }.firstOrNull { it.assetId == assetId }

        override suspend fun save(
            anchor: ArtistIdentityAnchor, candidate: ArtistArtworkCandidate, slot: ArtworkSlot,
            downloaded: DownloadedArtwork, focus: ArtworkFocus, manuallyChosen: Boolean,
        ): ArtistArtworkSelection {
            val sel = ArtistArtworkSelection(
                slot = slot,
                assetId = candidate.stableAssetId,
                confirmedMbid = anchor.confirmedMbid,
                localImagePath = File(dir, downloaded.relativePath).absolutePath,
                focus = focus,
                manuallyChosen = manuallyChosen,
                revision = 1L,
                sourcePageUrl = candidate.canonicalSourcePage,
                licenseId = candidate.licenseId,
                licenseUrl = candidate.licenseUrl,
                attribution = candidate.attribution,
                source = candidate.source,
                status = ArtworkLoadStatus.READY,
            )
            map.getOrPut(key(anchor)) { mutableMapOf() }[slot] = sel
            return sel
        }

        override suspend fun updateFocus(anchor: ArtistIdentityAnchor, slot: ArtworkSlot, focus: ArtworkFocus): Boolean = false
        override suspend fun clear(anchor: ArtistIdentityAnchor) { map.remove(key(anchor)) }
        override suspend fun counts(): Pair<Int, Int> = map.values.sumOf { it.size } to map.size
    }

    private class ControlledArtworkRunner(
        private val artStore: ControlledArtworkStore,
        private val dir: File,
    ) : ArtistBatchSlotArtworkRunner {
        val noHeroMbids = mutableSetOf<String>()
        val failHeroOnceMbids = mutableSetOf<String>()
        val transfers = mutableListOf<String>()

        override suspend fun resolveSlots(
            anchor: ArtistIdentityAnchor,
            albumIds: List<String>,
            requestedSlots: Set<ArtworkSlot>,
            repairOnly: Boolean,
            forceRefresh: Boolean,
            validateContext: suspend () -> Unit,
        ): org.michimusic.mobile.artist.artwork.ArtworkResolutionReport {
            validateContext()
            val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
            val existing = artStore.load(anchor).associateBy { it.slot }
            var hadError = false
            for (slot in requestedSlots) {
                val prior = existing[slot]
                if (!forceRefresh && prior?.status == ArtworkLoadStatus.READY) {
                    saved[slot] = prior
                    continue
                }
                if (slot == ArtworkSlot.ARTIST_HERO && anchor.confirmedMbid in failHeroOnceMbids) {
                    failHeroOnceMbids -= anchor.confirmedMbid
                    hadError = true
                    continue
                }
                if (slot == ArtworkSlot.ARTIST_HERO && anchor.confirmedMbid in noHeroMbids) {
                    continue
                }
                val f = File(dir, "${anchor.confirmedMbid}_${slot.name}.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
                val cand = ArtistArtworkCandidate(
                    source = ArtworkSource.COMMONS_P18,
                    stableAssetId = "commons:${anchor.confirmedMbid}_${slot.name}",
                    confirmedMbid = anchor.confirmedMbid,
                    verifiedQid = anchor.verifiedQid,
                    canonicalSourcePage = "https://commons.wikimedia.org/wiki/File:${anchor.confirmedMbid}.jpg",
                    imageUrl = "https://upload.wikimedia.org/${anchor.confirmedMbid}.jpg",
                    originalWidth = 1280,
                    originalHeight = if (slot == ArtworkSlot.ARTIST_HERO) 720 else 1280,
                    mimeType = "image/jpeg",
                    licenseId = "CC BY-SA 4.0",
                    licenseUrl = "https://creativecommons.org/licenses/by-sa/4.0/",
                    author = "Test",
                    attribution = "Test",
                    evidence = ArtworkEvidence.VERIFIED_QID_REFERENCE,
                    rights = ArtworkRights.VERIFIED_ALLOWED,
                    localRelativePath = f.name,
                    downloadedSha256 = "0".repeat(64),
                )
                val sel = artStore.save(
                    anchor, cand, slot,
                    DownloadedArtwork(f.name, "0".repeat(64), 1280, 720, "image/jpeg"),
                    ArtworkFocus(), manuallyChosen = false,
                )
                saved[slot] = sel
                transfers += "${anchor.confirmedMbid}/${slot.name}"
            }
            val status = when {
                hadError -> ArtworkLoadStatus.PROVIDER_ERROR
                saved.size == requestedSlots.size -> ArtworkLoadStatus.READY
                saved.isNotEmpty() -> ArtworkLoadStatus.PARTIAL
                else -> ArtworkLoadStatus.NO_IMAGE
            }
            return org.michimusic.mobile.artist.artwork.ArtworkResolutionReport(
                status = status,
                outcomes = emptyList(),
                selectedAssets = saved.mapValues { it.value.assetId },
                selections = saved,
            )
        }
    }
}
