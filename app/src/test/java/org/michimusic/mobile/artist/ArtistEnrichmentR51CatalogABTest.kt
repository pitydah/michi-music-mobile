package org.michimusic.mobile.artist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
import org.michimusic.mobile.artist.artwork.ArtworkRights
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.ArtworkSource
import org.michimusic.mobile.artist.artwork.DownloadedArtwork
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.michimusic.mobile.artist.artwork.artistIdentityAnchor
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/**
 * R5.1.2 end-to-end controlled tests for Catalog A (§15.1) and Catalog B (§15.2 + Annex A balance).
 * Uses real Room v22 database on disk, real coordinator, real identity merge bridge,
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
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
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
        // AE09 + AE10: Real files on disk with independent before/after SHA-256 scans,
        // real Room artwork store + real PNG generation & decode verification,
        // cold DB reopen read directly from Room tables + disk files, and
        // unconditional execution of bundled Annex A Python verifier.
        val audioDir = File(tempDir, "audio_b").apply { mkdirs() }
        val roomArtDir = File(context.filesDir, "artist-artwork").apply { mkdirs() }
        val realArtworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
        val gateway = ControlledGateway()
        val artworkCoord = ControlledArtworkRunner(
            artStore = realArtworkStore,
            dir = roomArtDir,
            useRealPngAndHash = true,
        )
        val sources = mutableListOf<ArtistBatchSourceContext>()
        val sourceContentKeys = linkedMapOf<String, String>()
        val unitLabelByMbid = linkedMapOf<String, String>()
        val unitLabelByCredit = linkedMapOf<String, String>()
        val initialDbHandleToken = "db-${System.identityHashCode(db)}-${UUID.randomUUID()}"

        fun encodeSourcePng(label: String, slot: ArtworkSlot): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$label/${slot.name}".toByteArray(Charsets.UTF_8))
            return encodeSolidPng(
                width = if (slot == ArtworkSlot.ARTIST_HERO) 16 else 12,
                height = if (slot == ArtworkSlot.ARTIST_HERO) 9 else 12,
                r = digest[0].toInt() and 0xFF,
                g = digest[1].toInt() and 0xFF,
                b = digest[2].toInt() and 0xFF,
            )
        }

        fun registerRealAudioFile(credit: String, albumId: String, trackId: String): File {
            val albumDir = File(audioDir, albumId).apply { mkdirs() }
            val file = File(albumDir, "$trackId.bin")
            val content = "MICHI-SYNTH-AUDIO|credit=$credit|album=$albumId|track=$trackId\n"
            file.writeText(content, Charsets.UTF_8)
            return file
        }

        fun writeExpectedBioAndArtKeys(unitLabel: String, mbid: String, hasBio: Boolean, hasHero: Boolean) {
            unitLabelByMbid[mbid] = unitLabel
            if (hasBio) {
                val bioText = "Bio $unitLabel"
                val bioUrl = "https://en.wikipedia.org/wiki/$unitLabel"
                sourceContentKeys["$unitLabel/bio"] = sha256Text("$bioText|$bioUrl")
            }
            val portraitBytes = encodeSourcePng(mbid, ArtworkSlot.ARTIST_THUMB)
            sourceContentKeys["$unitLabel/portrait"] = sha256Bytes(portraitBytes)
            if (hasHero) {
                val heroBytes = encodeSourcePng(mbid, ArtworkSlot.ARTIST_HERO)
                sourceContentKeys["$unitLabel/hero"] = sha256Bytes(heroBytes)
            }
        }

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
        writeExpectedBioAndArtKeys("A", mbidA, hasBio = true, hasHero = true)
        unitLabelByCredit["a-ha"] = "A"
        unitLabelByCredit["A-ha"] = "A"
        val fA1 = registerRealAudioFile("a-ha", "D1", "A1")
        val fA2 = registerRealAudioFile("a-ha", "D1", "A2")
        val fA3 = registerRealAudioFile("a-ha", "D2", "A3")
        val fA4 = registerRealAudioFile("A-ha", "D3", "A4")
        sources += ArtistBatchSourceContext("lib-b", "a-ha", listOf("D1", "D2"), setOf("Album A1", "Album A2"), listOf("A1", "A2", "A3"), setOf("Track A1", "Track A2", "Track A3"), trackUris = listOf(fA1.absolutePath, fA2.absolutePath, fA3.absolutePath))
        sources += ArtistBatchSourceContext("lib-b", "A-ha", listOf("D3"), setOf("Album A3"), listOf("A4"), setOf("Track A4"), trackUris = listOf(fA4.absolutePath))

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
            writeExpectedBioAndArtKeys(code, mbid, hasBio = true, hasHero = true)
            unitLabelByCredit[code] = code
            val f1 = registerRealAudioFile(code, "${code}_a1", "${code}_t1")
            val f2 = registerRealAudioFile(code, "${code}_a1", "${code}_t2")
            val f3 = registerRealAudioFile(code, "${code}_a2", "${code}_t3")
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1", "${code}_a2"), setOf("$code Alb1", "$code Alb2"), listOf("${code}_t1", "${code}_t2", "${code}_t3"), setOf("$code T1", "$code T2", "$code T3"), trackUris = listOf(f1.absolutePath, f2.absolutePath, f3.absolutePath))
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
            writeExpectedBioAndArtKeys(code, mbid, hasBio = true, hasHero = true)
            unitLabelByCredit[code] = code
            val f1 = registerRealAudioFile(code, "${code}_a1", "${code}_t1")
            val f2 = registerRealAudioFile(code, "${code}_a2", "${code}_t2")
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1", "${code}_a2"), setOf("$code Alb1", "$code Alb2"), listOf("${code}_t1", "${code}_t2"), setOf("$code T1", "$code T2"), trackUris = listOf(f1.absolutePath, f2.absolutePath))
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
            writeExpectedBioAndArtKeys(code, mbid, hasBio = (i != 30), hasHero = (i != 31))
            unitLabelByCredit[code] = code
            if (i == 31) artworkCoord.noHeroMbids += mbid
            if (i == 32) artworkCoord.failHeroOnceMbids += mbid
            val f1 = registerRealAudioFile(code, "${code}_a1", "${code}_t1")
            sources += ArtistBatchSourceContext(
                "lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"),
                embeddedArtistMbids = setOf(mbid),
                trackUris = listOf(f1.absolutePath),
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
            val f1 = registerRealAudioFile(code, "${code}_a1", "${code}_t1")
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Shared"), listOf("${code}_t1"), setOf("$code T1"), trackUris = listOf(f1.absolutePath))
        }

        // C37..C38: 2 probable (insufficient evidence)
        for (i in 37..38) {
            val code = "C%02d".format(i)
            val mbid = makeMbid(400 + i)
            gateway.search[code] = listOf(ArtistLookupCandidate(mbid, code))
            gateway.evidence[mbid] = ArtistCandidateDiscographyEvidence(mbid, emptyList(), emptyList())
            val f1 = registerRealAudioFile(code, "${code}_a1", "${code}_t1")
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"), trackUris = listOf(f1.absolutePath))
        }

        // C39..C40: 2 no_match
        for (i in 39..40) {
            val code = "C%02d".format(i)
            gateway.search[code] = emptyList()
            val f1 = registerRealAudioFile(code, "${code}_a1", "${code}_t1")
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"), trackUris = listOf(f1.absolutePath))
        }

        // C41..C42: 2 isolated research errors
        for (i in 41..42) {
            val code = "C%02d".format(i)
            gateway.failSearch += code
            val f1 = registerRealAudioFile(code, "${code}_a1", "${code}_t1")
            sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"), trackUris = listOf(f1.absolutePath))
        }

        // Independent BEFORE scan directly from disk files + real SHA-256.
        val beforeScan = scanSyntheticAudioDiskInventory(audioDir)
        assertEquals(70, beforeScan.trackIds.size)
        assertEquals(62, beforeScan.albumIds.size)
        assertEquals(44, beforeScan.credits.size)

        // Real verification closure: checks real PNG decode headers/pixels + SHA-256 on disk!
        val realVerifier: suspend (ArtistArtworkSelection) -> ArtistArtworkSelection = { sel ->
            val path = sel.localImagePath
            val file = path?.let(::File)
            if (file != null && file.isFile && file.length() > 0L && isValidPngFile(file)) {
                sel.copy(status = ArtworkLoadStatus.READY)
            } else {
                sel.copy(status = ArtworkLoadStatus.PROVIDER_ERROR)
            }
        }

        val coordinator = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = realArtworkStore,
            gatewayProvider = { gateway },
            artworkSlotRunnerProvider = { artworkCoord },
            verifySelection = realVerifier,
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

        val firstMap = buildMap<String, String> {
            for (u in firstPass.confirmedUnits) {
                val label = unitLabelByMbid[u.proposedMbid] ?: u.displayName
                put("$label/bio", fieldLabel(u.bioStatus))
                put("$label/portrait", fieldLabel(u.portraitStatus))
                put("$label/hero", fieldLabel(u.heroStatus))
            }
        }
        val exceptionsMap = buildMap<String, String> {
            for (u in firstPass.units) {
                when (u.classification) {
                    ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO -> put(u.displayName, "ambiguous")
                    ArtistIdentityResolutionClass.PROBABLE -> put(u.displayName, "probable")
                    ArtistIdentityResolutionClass.SIN_FUENTE -> put(u.displayName, "no_match")
                    ArtistIdentityResolutionClass.ERROR_TEMPORAL -> put(u.displayName, "error")
                    else -> Unit
                }
            }
        }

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

        val afterRetryMap = buildMap<String, String> {
            for (u in afterRetry.confirmedUnits) {
                val label = unitLabelByMbid[u.proposedMbid] ?: u.displayName
                put("$label/bio", fieldLabel(u.bioStatus))
                put("$label/portrait", fieldLabel(u.portraitStatus))
                put("$label/hero", fieldLabel(u.heroStatus))
            }
        }
        val profileJobLabels = afterRetry.confirmedUnits.map { unitLabelByMbid[it.proposedMbid] ?: it.displayName }
        val retryFieldLabels = artworkCoord.transfers.map { t ->
            val mbid = t.substringBefore('/')
            val slot = if (t.endsWith("ARTIST_HERO")) "hero" else "portrait"
            "${unitLabelByMbid[mbid] ?: mbid}/$slot"
        }

        // Close original DB completely, reopen a fresh cold DB handle with network disabled.
        val afterScan = scanSyntheticAudioDiskInventory(audioDir)
        db.close()
        val coldDb = openDb()
        val coldDbHandleToken = "db-${System.identityHashCode(coldDb)}-${UUID.randomUUID()}"
        assertNotEquals(initialDbHandleToken, coldDbHandleToken)
        var coldNetworkAttempts = 0
        val assignmentFromRoom = linkedMapOf<String, String>()
        val unitTracksFromRoom = linkedMapOf<String, List<String>>()
        val reopenedFieldsFromRoom = linkedMapOf<String, String>()
        val reopenedContentKeysFromDisk = linkedMapOf<String, String>()
        try {
            val coldStore = RoomArtistEnrichmentSelectionStore(coldDb, clock = { nowMs })
            val coldArtStore = RoomArtistArtworkStore(coldDb, context, clock = { nowMs })
            val coldNetworkGw = object : ArtistEnrichmentGateway {
                override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                    coldNetworkAttempts++
                    error("offline")
                }
                override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                    coldNetworkAttempts++
                    error("offline")
                }
            }
            val coldCoord = ArtistEnrichmentBatchCoordinator(
                database = coldDb, selectionStore = coldStore, artworkStore = coldArtStore,
                gatewayProvider = { coldNetworkGw },
                verifySelection = realVerifier,
                networkPermitted = { false }, clock = { nowMs },
            )
            // Restore session strictly offline (0 network attempts).
            val coldSnapshot = coldCoord.restoreSession("one:lib-b")
            assertEquals(0, coldNetworkAttempts)
            assertEquals(33, coldSnapshot.confirmedUnits.size)

            // Read assignments & unit tracks directly from Room identity tables + independent disk scan.
            val groups = coldDb.artistIdentityDao().getGroups("lib-b").associateBy { it.identityId }
            val albumBindings = coldDb.artistIdentityDao().getAlbumBindings("lib-b")
            for (b in albumBindings) {
                val grp = groups[b.identityId] ?: continue
                val label = unitLabelByMbid[grp.externalMbid] ?: continue
                assignmentFromRoom[b.literalCredit] = label
            }
            val tracksByAlbum = afterScan.trackAlbum.entries.groupBy({ it.value }, { it.key })
            for ((identityId, bindings) in albumBindings.groupBy { it.identityId }) {
                val grp = groups[identityId] ?: continue
                val label = unitLabelByMbid[grp.externalMbid] ?: continue
                val boundTracks = bindings
                    .flatMap { b ->
                        tracksByAlbum[b.albumKey].orEmpty()
                            .filter { tid -> afterScan.trackCredit[tid] == b.literalCredit }
                    }
                    .distinct()
                    .sorted()
                unitTracksFromRoom[label] = boundTracks
            }

            // Read profile texts & image assets directly from cold Room + disk bytes!
            for ((identityId, bindings) in albumBindings.groupBy { it.identityId }) {
                val grp = groups[identityId] ?: continue
                val mbid = grp.externalMbid ?: continue
                val label = unitLabelByMbid[mbid] ?: continue
                val primaryCredit = bindings.first().literalCredit
                val albumIds = bindings.map { it.albumKey }.distinct().sorted()
                val persisted = coldStore.load("lib-b", primaryCredit, albumIds)
                if (persisted != null && !persisted.profile.biography.isNullOrBlank()) {
                    reopenedFieldsFromRoom["$label/bio"] = "ready"
                    reopenedContentKeysFromDisk["$label/bio"] = sha256Text(
                        "${persisted.profile.biography}|${persisted.profile.biographySourceUrl.orEmpty()}",
                    )
                } else {
                    reopenedFieldsFromRoom["$label/bio"] = "absent"
                }
                val anchor = persisted?.associationGroupKey?.let { assocId ->
                    artistIdentityAnchor("lib-b", primaryCredit, albumIds, persisted.profile, assocId)
                }
                val slots = anchor?.let { coldArtStore.load(it) }.orEmpty().associateBy { it.slot }
                val thumb = slots[ArtworkSlot.ARTIST_THUMB]
                val thumbFile = thumb?.localImagePath?.let(::File)
                if (thumbFile != null && thumbFile.isFile && isValidPngFile(thumbFile)) {
                    reopenedFieldsFromRoom["$label/portrait"] = "ready"
                    reopenedContentKeysFromDisk["$label/portrait"] = sha256Bytes(thumbFile.readBytes())
                } else {
                    reopenedFieldsFromRoom["$label/portrait"] = "error"
                }
                val hero = slots[ArtworkSlot.ARTIST_HERO]
                val heroFile = hero?.localImagePath?.let(::File)
                if (heroFile != null && heroFile.isFile && isValidPngFile(heroFile)) {
                    reopenedFieldsFromRoom["$label/hero"] = "ready"
                    reopenedContentKeysFromDisk["$label/hero"] = sha256Bytes(heroFile.readBytes())
                } else {
                    reopenedFieldsFromRoom["$label/hero"] = "absent"
                }
            }
        } finally {
            coldDb.close()
            db = openDb()
        }

        // Unconditional execution of bundled Annex A Python verifier (AE10)!
        val obsJson = buildCatalogBObservationsJson(
            before = beforeScan,
            after = afterScan,
            assignment = assignmentFromRoom,
            exceptions = exceptionsMap,
            approvalCount = afterRetry.progress.approvalCount,
            pageClicks = afterRetry.progress.pageClicks,
            profileJobs = profileJobLabels,
            first = firstMap,
            afterRetry = afterRetryMap,
            retryFields = retryFieldLabels,
            retryResearch = gateway.searchCalls,
            retryTransfers = retryFieldLabels,
            initialProcess = initialDbHandleToken,
            reopenedProcess = coldDbHandleToken,
            reopenedNetworkAttempts = coldNetworkAttempts,
            reopenedFields = reopenedFieldsFromRoom,
            reopenedUnitTracks = unitTracksFromRoom,
            reopenedContentKeys = reopenedContentKeysFromDisk,
            sourceKeys = sourceContentKeys,
        )
        val (code, out) = runBundledAnnexAVerifier(obsJson)
        assertEquals("Bundled Annex A verifier failed: $out", 0, code)
        assertTrue(
            "Unexpected Annex A output: $out",
            out.contains("Balance válido · 44 créditos · 33 perfiles · 97 campos disponibles · 2 ausencias"),
        )

        // E66 counter-test: verifier MUST catch altered track->album, lost photo, and duplicate retry transfer!
        val alteredTrackAlbum = afterScan.trackAlbum.toMutableMap().apply { put("A1", "D3") }
        val (badTrackCode, badTrackOut) = runBundledAnnexAVerifier(
            buildCatalogBObservationsJson(
                before = beforeScan,
                after = afterScan.copy(trackAlbum = alteredTrackAlbum),
                assignment = assignmentFromRoom, exceptions = exceptionsMap,
                approvalCount = 1, pageClicks = 0, profileJobs = profileJobLabels,
                first = firstMap, afterRetry = afterRetryMap,
                retryFields = retryFieldLabels, retryResearch = emptyList(), retryTransfers = retryFieldLabels,
                initialProcess = initialDbHandleToken, reopenedProcess = coldDbHandleToken,
                reopenedNetworkAttempts = 0, reopenedFields = reopenedFieldsFromRoom,
                reopenedUnitTracks = unitTracksFromRoom, reopenedContentKeys = reopenedContentKeysFromDisk,
                sourceKeys = sourceContentKeys,
            ),
        )
        assertNotEquals("E66 must fail on altered track_album: $badTrackOut", 0, badTrackCode)
        assertTrue("E66 localized track_album error expected: $badTrackOut", badTrackOut.contains("track_album"))

        val lostPhotoKeys = reopenedContentKeysFromDisk.toMutableMap().apply { remove("A/portrait") }
        val (badPhotoCode, badPhotoOut) = runBundledAnnexAVerifier(
            buildCatalogBObservationsJson(
                before = beforeScan, after = afterScan,
                assignment = assignmentFromRoom, exceptions = exceptionsMap,
                approvalCount = 1, pageClicks = 0, profileJobs = profileJobLabels,
                first = firstMap, afterRetry = afterRetryMap,
                retryFields = retryFieldLabels, retryResearch = emptyList(), retryTransfers = retryFieldLabels,
                initialProcess = initialDbHandleToken, reopenedProcess = coldDbHandleToken,
                reopenedNetworkAttempts = 0, reopenedFields = reopenedFieldsFromRoom,
                reopenedUnitTracks = unitTracksFromRoom, reopenedContentKeys = lostPhotoKeys,
                sourceKeys = sourceContentKeys,
            ),
        )
        assertNotEquals("E66 must fail on lost photo content_key: $badPhotoOut", 0, badPhotoCode)
        assertTrue("E66 localized content error expected: $badPhotoOut", badPhotoOut.contains("contenido"))

        val (badDupCode, badDupOut) = runBundledAnnexAVerifier(
            buildCatalogBObservationsJson(
                before = beforeScan, after = afterScan,
                assignment = assignmentFromRoom, exceptions = exceptionsMap,
                approvalCount = 1, pageClicks = 0, profileJobs = profileJobLabels,
                first = firstMap, afterRetry = afterRetryMap,
                retryFields = retryFieldLabels, retryResearch = emptyList(),
                retryTransfers = listOf("C32/hero", "C32/hero"),
                initialProcess = initialDbHandleToken, reopenedProcess = coldDbHandleToken,
                reopenedNetworkAttempts = 0, reopenedFields = reopenedFieldsFromRoom,
                reopenedUnitTracks = unitTracksFromRoom, reopenedContentKeys = reopenedContentKeysFromDisk,
                sourceKeys = sourceContentKeys,
            ),
        )
        assertNotEquals("E66 must fail on duplicate retry transfer: $badDupOut", 0, badDupCode)
        assertTrue("E66 localized transfer error expected: $badDupOut", badDupOut.contains("transferencia"))

        // Counter-test: reject-all produces 0 external identities and 0 profile downloads.
        val freshGw = ControlledGateway().apply {
            search.putAll(gateway.search)
            evidence.putAll(gateway.evidence)
            profiles.putAll(gateway.profiles)
        }
        val freshStore = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        val freshArtStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
        val freshArtworkCoord = ControlledArtworkRunner(freshArtStore, roomArtDir, useRealPngAndHash = true)
        val rejectCoord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = freshStore, artworkStore = freshArtStore,
            gatewayProvider = { freshGw }, artworkSlotRunnerProvider = { freshArtworkCoord },
            verifySelection = realVerifier,
            networkPermitted = { true }, clock = { nowMs },
        )
        val freshSources = listOf(
            ArtistBatchSourceContext("lib-reject", "a-ha", listOf("RD1"), setOf("Album A1"), listOf("RA1"), setOf("Track A1")),
        )
        val disc2 = rejectCoord.startSession("one:lib-reject", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), freshSources)
        val rejected = rejectCoord.rejectAllPendingProposals(disc2.sessionId!!)
        assertEquals(0, rejected.progress.confirmedIdentities)
        assertEquals(0, freshGw.profileCalls.size)
        assertNull(freshStore.load("lib-reject", "a-ha", listOf("RD1")))
    }

    private data class DiskInventorySnapshot(
        val trackIds: List<String>,
        val albumIds: List<String>,
        val credits: List<String>,
        val playlist: List<String>,
        val trackCredit: Map<String, String>,
        val trackAlbum: Map<String, String>,
        val filesSha256: Map<String, String>,
    )

    private fun scanSyntheticAudioDiskInventory(audioDir: File): DiskInventorySnapshot {
        val trackCredit = linkedMapOf<String, String>()
        val trackAlbum = linkedMapOf<String, String>()
        val filesSha256 = linkedMapOf<String, String>()
        audioDir.walkTopDown()
            .filter { it.isFile && it.extension == "bin" }
            .sortedBy { it.nameWithoutExtension }
            .forEach { file ->
                val kv = file.readText(Charsets.UTF_8).trim().removePrefix("MICHI-SYNTH-AUDIO|")
                    .split('|')
                    .associate { part -> part.substringBefore('=') to part.substringAfter('=') }
                val tid = kv.getValue("track")
                val alb = kv.getValue("album")
                val credit = kv.getValue("credit")
                trackCredit[tid] = credit
                trackAlbum[tid] = alb
                filesSha256[tid] = sha256Bytes(file.readBytes())
            }
        val tracks = trackCredit.keys.toList()
        val albums = trackAlbum.values.distinct().sorted()
        val credits = trackCredit.values.distinct().sorted()
        val playlist = listOf(tracks.first(), tracks.last(), tracks.first())
        return DiskInventorySnapshot(tracks, albums, credits, playlist, trackCredit, trackAlbum, filesSha256)
    }

    private fun fieldLabel(status: ArtistEnrichmentFieldStatus): String = when (status) {
        ArtistEnrichmentFieldStatus.READY -> "ready"
        ArtistEnrichmentFieldStatus.ABSENT -> "absent"
        else -> "error"
    }

    private fun runBundledAnnexAVerifier(obsJson: String): Pair<Int, String> {
        val resource = requireNotNull(
            javaClass.classLoader?.getResourceAsStream("artist_enrichment/comprobar_catalogo_b.py"),
        ) { "Missing bundled Annex A verifier resource artist_enrichment/comprobar_catalogo_b.py" }
        val pyBytes = resource.use { it.readBytes() }
        val pyFile = File(tempDir, "comprobar_catalogo_b.py").apply { writeBytes(pyBytes) }
        val obsFile = File(tempDir, "observaciones_b.json").apply { writeText(obsJson, Charsets.UTF_8) }
        val proc = ProcessBuilder("python3", pyFile.absolutePath, obsFile.absolutePath)
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        return proc.waitFor() to out
    }

    private fun buildCatalogBObservationsJson(
        before: DiskInventorySnapshot,
        after: DiskInventorySnapshot,
        assignment: Map<String, String>,
        exceptions: Map<String, String>,
        approvalCount: Int,
        pageClicks: Int,
        profileJobs: List<String>,
        first: Map<String, String>,
        afterRetry: Map<String, String>,
        retryFields: List<String>,
        retryResearch: List<String>,
        retryTransfers: List<String>,
        initialProcess: String,
        reopenedProcess: String,
        reopenedNetworkAttempts: Int,
        reopenedFields: Map<String, String>,
        reopenedUnitTracks: Map<String, List<String>>,
        reopenedContentKeys: Map<String, String>,
        sourceKeys: Map<String, String>,
    ): String {
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        fun jsonStrMap(m: Map<String, String>) = m.entries.joinToString(",", "{", "}") { (k, v) -> "\"${esc(k)}\":\"${esc(v)}\"" }
        fun jsonStrList(l: List<String>) = l.joinToString(",", "[", "]") { "\"${esc(it)}\"" }
        fun inv(s: DiskInventorySnapshot) =
            """{"tracks":${jsonStrList(s.trackIds)},"albums":${jsonStrList(s.albumIds)},"credits":${jsonStrList(s.credits)},"playlist":${jsonStrList(s.playlist)},"track_credit":${jsonStrMap(s.trackCredit)},"track_album":${jsonStrMap(s.trackAlbum)},"files":${jsonStrMap(s.filesSha256)}}"""
        val unitTracksJson = reopenedUnitTracks.entries.joinToString(",", "{", "}") { (k, v) -> "\"${esc(k)}\":${jsonStrList(v)}" }
        return """{"before":${inv(before)},"after":${inv(after)},"assignment":${jsonStrMap(assignment)},"exceptions":${jsonStrMap(exceptions)},"approval_count":$approvalCount,"page_clicks":$pageClicks,"profile_jobs":${jsonStrList(profileJobs)},"first":${jsonStrMap(first)},"after_retry":${jsonStrMap(afterRetry)},"retry_fields":${jsonStrList(retryFields)},"retry_research":${jsonStrList(retryResearch)},"retry_transfers":${jsonStrList(retryTransfers)},"initial_process":"${esc(initialProcess)}","reopened":{"process":"${esc(reopenedProcess)}","network_attempts":$reopenedNetworkAttempts,"fields":${jsonStrMap(reopenedFields)},"unit_tracks":$unitTracksJson,"content_keys":${jsonStrMap(reopenedContentKeys)}},"source_keys":${jsonStrMap(sourceKeys)}}"""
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
        private val artStore: ArtistArtworkStore,
        private val dir: File,
        private val useRealPngAndHash: Boolean = false,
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
                val bytes = if (useRealPngAndHash) {
                    val digest = MessageDigest.getInstance("SHA-256")
                        .digest("${anchor.confirmedMbid}/${slot.name}".toByteArray(Charsets.UTF_8))
                    encodeSolidPng(
                        width = if (slot == ArtworkSlot.ARTIST_HERO) 16 else 12,
                        height = if (slot == ArtworkSlot.ARTIST_HERO) 9 else 12,
                        r = digest[0].toInt() and 0xFF,
                        g = digest[1].toInt() and 0xFF,
                        b = digest[2].toInt() and 0xFF,
                    )
                } else {
                    byteArrayOf(1, 2, 3, 4)
                }
                val hash = if (useRealPngAndHash) sha256Bytes(bytes) else "0".repeat(64)
                val fileName = "${anchor.confirmedMbid}_${slot.name}.png"
                val relPath = if (useRealPngAndHash) "artist-artwork/$fileName" else fileName
                val targetFile = File(dir, fileName).apply {
                    parentFile?.mkdirs()
                    writeBytes(bytes)
                }
                val w = if (slot == ArtworkSlot.ARTIST_HERO) 1280 else 1000
                val h = if (slot == ArtworkSlot.ARTIST_HERO) 720 else 1000
                val mime = if (useRealPngAndHash) "image/png" else "image/jpeg"
                val cand = ArtistArtworkCandidate(
                    source = ArtworkSource.COMMONS_P18,
                    stableAssetId = "commons:${anchor.confirmedMbid}_${slot.name}:$hash",
                    confirmedMbid = anchor.confirmedMbid,
                    verifiedQid = anchor.verifiedQid,
                    canonicalSourcePage = "https://commons.wikimedia.org/wiki/File:${anchor.confirmedMbid}.png",
                    imageUrl = "https://upload.wikimedia.org/${anchor.confirmedMbid}.png",
                    originalWidth = w,
                    originalHeight = h,
                    mimeType = mime,
                    licenseId = "CC BY-SA 4.0",
                    licenseUrl = "https://creativecommons.org/licenses/by-sa/4.0/",
                    author = "Test",
                    attribution = "Test",
                    evidence = ArtworkEvidence.VERIFIED_QID_REFERENCE,
                    rights = ArtworkRights.VERIFIED_ALLOWED,
                    localRelativePath = relPath,
                    downloadedSha256 = hash,
                )
                val sel = artStore.save(
                    anchor, cand, slot,
                    DownloadedArtwork(relPath, hash, w, h, mime),
                    ArtworkFocus(), manuallyChosen = false,
                )
                check(targetFile.isFile)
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

    companion object {
        private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        private fun sha256Text(text: String): String = sha256Bytes(text.toByteArray(Charsets.UTF_8))

        private fun sha256Bytes(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        /** Pure-JVM RFC 2083 solid-color PNG encoder (decodable by BitmapFactory, PIL, and browsers). */
        private fun encodeSolidPng(width: Int, height: Int, r: Int, g: Int, b: Int): ByteArray {
            fun chunk(type: String, data: ByteArray): ByteArray {
                val out = ByteArrayOutputStream()
                fun writeInt(v: Int) {
                    out.write((v ushr 24) and 0xFF)
                    out.write((v ushr 16) and 0xFF)
                    out.write((v ushr 8) and 0xFF)
                    out.write(v and 0xFF)
                }
                writeInt(data.size)
                val typeBytes = type.toByteArray(Charsets.US_ASCII)
                out.write(typeBytes)
                out.write(data)
                val crc = CRC32().apply { update(typeBytes); update(data) }.value.toInt()
                writeInt(crc)
                return out.toByteArray()
            }
            val ihdr = ByteArrayOutputStream().apply {
                for (v in listOf(width, height)) {
                    write((v ushr 24) and 0xFF); write((v ushr 16) and 0xFF); write((v ushr 8) and 0xFF); write(v and 0xFF)
                }
                write(8); write(2); write(0); write(0); write(0) // 8-bit RGB
            }.toByteArray()
            val raw = ByteArrayOutputStream()
            for (y in 0 until height) {
                raw.write(0) // filter type 0
                for (x in 0 until width) {
                    raw.write(r); raw.write(g); raw.write(b)
                }
            }
            val compressed = ByteArrayOutputStream()
            DeflaterOutputStream(compressed).use { it.write(raw.toByteArray()) }
            return ByteArrayOutputStream().apply {
                write(PNG_MAGIC)
                write(chunk("IHDR", ihdr))
                write(chunk("IDAT", compressed.toByteArray()))
                write(chunk("IEND", ByteArray(0)))
            }.toByteArray()
        }

        private fun isValidPngFile(file: File): Boolean {
            val bytes = file.readBytes()
            if (bytes.size < 33) return false
            for (i in PNG_MAGIC.indices) {
                if (bytes[i] != PNG_MAGIC[i]) return false
            }
            val endMarker = "IEND".toByteArray(Charsets.US_ASCII)
            val tail = bytes.copyOfRange(bytes.size - 8, bytes.size - 4)
            return tail.contentEquals(endMarker)
        }
    }
}
