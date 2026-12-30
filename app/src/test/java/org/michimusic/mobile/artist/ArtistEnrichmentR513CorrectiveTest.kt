package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.michimusic.data.artist.ArtistIdentityAlbumBindingRecord
import org.michimusic.data.artist.ArtistIdentityGroupRecord
import org.michimusic.mobile.artist.artwork.ArtistArtworkCandidate
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtworkEvidence
import org.michimusic.mobile.artist.artwork.ArtworkFocus
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkResolutionReport
import org.michimusic.mobile.artist.artwork.ArtworkRights
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.ArtworkSource
import org.michimusic.mobile.artist.artwork.DownloadedArtwork
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * R5.1.3 corrective regression suite verifying R513-01 through R513-07 and R513-10
 * against real Room v22 on disk.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentR513CorrectiveTest {

    private lateinit var context: Context
    private lateinit var dbName: String
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: RoomArtistArtworkStore
    private lateinit var artworkDir: File
    private var nowMs: Long = 1_760_000_000_000L

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        dbName = "r513-${System.nanoTime()}.db"
        artworkDir = File(context.filesDir, "artist-artwork").apply { mkdirs() }
        db = openDb()
        store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        artworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
    }

    @After
    fun teardown() {
        db.close()
        context.deleteDatabase(dbName)
    }

    private fun openDb(): ArtistEnrichmentCacheDatabase =
        Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()

    private fun mbid(seed: Int): String = "%08x-0000-4000-8000-%012x".format(seed, seed)

    private fun makeArtworkRunner(onResolve: (() -> Unit)? = null) =
        ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
            validate()
            onResolve?.invoke()
            val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
            for (slot in requested) {
                val file = File(artworkDir, "${anchor.confirmedMbid}_${slot.name}.png").apply {
                    writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4))
                }
                val rel = "artist-artwork/${file.name}"
                val hash = "%064x".format((anchor.confirmedMbid + slot.name).hashCode().toLong() and 0xFFFFFFFFL)
                val cand = ArtistArtworkCandidate(
                    source = ArtworkSource.COMMONS_P18,
                    stableAssetId = "commons:${anchor.confirmedMbid}:$slot:$hash",
                    confirmedMbid = anchor.confirmedMbid,
                    verifiedQid = anchor.verifiedQid,
                    canonicalSourcePage = "https://commons.wikimedia.org/wiki/File:T.png",
                    imageUrl = "https://upload.wikimedia.org/T.png",
                    originalWidth = 1000,
                    originalHeight = 1000,
                    mimeType = "image/png",
                    licenseId = "CC BY 4.0",
                    licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
                    author = "Test",
                    attribution = "Test",
                    evidence = ArtworkEvidence.VERIFIED_QID_REFERENCE,
                    rights = ArtworkRights.VERIFIED_ALLOWED,
                    localRelativePath = rel,
                    downloadedSha256 = hash,
                )
                saved[slot] = artworkStore.save(
                    anchor, cand, slot,
                    DownloadedArtwork(rel, hash, 1000, 1000, "image/png"),
                    ArtworkFocus(), manuallyChosen = false,
                )
            }
            ArtworkResolutionReport(
                status = ArtworkLoadStatus.READY,
                outcomes = emptyList(),
                selectedAssets = saved.mapValues { it.value.assetId },
                selections = saved,
            )
        }

    @Test
    fun r513_01_renewConsentRefusesSilentBroadening_andAllowsExplicitOptIn() = runBlocking {
        val id = mbid(101)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = listOf(ArtistLookupCandidate(id, localCredit))
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Artist 101", biography = "Bio")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, clock = { nowMs }, consentTtlMs = 5_000L,
        )
        val restricted = ArtistEnrichmentPermissions(
            allowIdentifyPending = true,
            allowSendTitlesForDisambiguation = false,
            allowBiography = false,
            allowPortrait = false,
            allowHero = false,
        )
        val s1 = coord.startSession(
            "one:lib-c",
            ArtistEnrichmentRunMode.INTELLIGENT,
            restricted,
            listOf(
                ArtistBatchSourceContext(
                    "lib-c", "Artist 101", listOf("a1"), setOf("Album"), listOf("t1"), setOf("Track"),
                    embeddedArtistMbids = setOf(id),
                ),
            ),
            catalogueRevision = 2L,
            selectionEpoch = 3L,
        )
        val sessionId = s1.sessionId!!
        // Advance past consent TTL.
        nowMs += 10_000L
        val expired = coord.resumeSession(sessionId, renewConsentIfExpired = false, expectedScopeKey = "one:lib-c", expectedCatalogRevision = 2L, expectedSelectionEpoch = 3L)
        assertTrue(expired.requiresConsentRenewal)

        // Attempt to silently broaden permissions without allowBroadening = true -> MUST BE REFUSED.
        val broadened = ArtistEnrichmentPermissions(
            allowIdentifyPending = true,
            allowSendTitlesForDisambiguation = true,
            allowBiography = true,
            allowPortrait = true,
            allowHero = true,
        )
        val refused = coord.renewConsentAndResumeSession(
            sessionId = sessionId,
            permissions = broadened,
            expectedScopeKey = "one:lib-c",
            expectedCatalogRevision = 2L,
            expectedSelectionEpoch = 3L,
            allowBroadening = false,
        )
        assertTrue(refused.requiresConsentRenewal)
        assertFalse(db.artistEnrichmentSessionDao().getSession(sessionId)!!.allowBiography)
        assertFalse(db.artistEnrichmentSessionDao().getSession(sessionId)!!.allowSendTitlesForDisambiguation)

        // Renewing with same restricted permissions succeeds without broadening.
        val renewedSame = coord.renewConsentAndResumeSession(
            sessionId = sessionId,
            permissions = restricted,
            expectedScopeKey = "one:lib-c",
            expectedCatalogRevision = 2L,
            expectedSelectionEpoch = 3L,
            allowBroadening = false,
        )
        assertFalse(renewedSame.requiresConsentRenewal)
        assertFalse(db.artistEnrichmentSessionDao().getSession(sessionId)!!.allowBiography)

        // Explicit opt-in allowBroadening = true succeeds and updates permissions.
        val renewedBroad = coord.renewConsentAndResumeSession(
            sessionId = sessionId,
            permissions = broadened,
            expectedScopeKey = "one:lib-c",
            expectedCatalogRevision = 2L,
            expectedSelectionEpoch = 3L,
            allowBroadening = true,
        )
        assertFalse(renewedBroad.requiresConsentRenewal)
        assertTrue(db.artistEnrichmentSessionDao().getSession(sessionId)!!.allowBiography)
    }

    @Test
    fun r513_02_collectiveApprovalPersistsIntentBeforeConfirming_crashAt15Of33RecoversRemainingWithoutSecondApproval() = runBlocking {
        val count = 33
        val sources = (1..count).map { i ->
            ArtistBatchSourceContext(
                "lib-crash", "Artist $i", listOf("alb_$i"), setOf("Album $i"),
                listOf("trk_$i"), setOf("Track $i"), embeddedArtistMbids = setOf(mbid(200 + i)),
            )
        }
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                val i = localCredit.removePrefix("Artist ").toInt()
                return listOf(ArtistLookupCandidate(mbid(200 + i), localCredit))
            }
            override suspend fun confirmedProfile(mbid: String) =
                ArtistExternalProfile(
                    mbid, "Artist",
                    biography = "Bio $mbid",
                    biographySourceUrl = "https://en.wikipedia.org/wiki/Artist_$mbid",
                    biographyOutcome = ArtistMetadataOutcome.SUCCESS,
                )
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
        }
        val appliedBeforeCrash = AtomicInteger(0)
        val crashingCoord = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = artworkStore,
            gatewayProvider = { gw },
            artworkSlotRunnerProvider = { makeArtworkRunner() },
            clock = { nowMs },
            beforeApplyApprovedUnit = {
                val n = appliedBeforeCrash.incrementAndGet()
                if (n == 15) {
                    throw RuntimeException("Simulated crash at unit #15 of #33")
                }
            },
        )
        val awaiting = crashingCoord.startSession(
            "one:lib-crash",
            ArtistEnrichmentRunMode.INTELLIGENT,
            ArtistEnrichmentPermissions(allowBiography = true, allowPortrait = false, allowHero = false),
            sources,
        )
        val sessionId = awaiting.sessionId!!
        assertEquals(count, awaiting.reliableProposals.size)

        val approvedIds = awaiting.reliableProposals.map { it.unitId }.toSet()
        val crashed = runCatching {
            crashingCoord.approveProposals(sessionId, approvedIds)
        }.isFailure
        assertTrue("Expected simulated crash at #15", crashed)

        // Verify collective intent was durably persisted BEFORE #15: #15..#33 are APPROVED, approvalCount == 1!
        val unitsAfterCrash = db.artistEnrichmentSessionDao().getUnits(sessionId)
        val appliedCountAfterCrash = unitsAfterCrash.count { it.approvalState == ArtistEnrichmentUnitApproval.APPLIED.name }
        val approvedCountAfterCrash = unitsAfterCrash.count { it.approvalState == ArtistEnrichmentUnitApproval.APPROVED.name }
        assertEquals(14, appliedCountAfterCrash)
        assertEquals(count - 14, approvedCountAfterCrash)
        assertEquals(1, db.artistEnrichmentSessionDao().getSession(sessionId)!!.approvalCount)

        // Reopen DB cold and resume WITHOUT a second approveProposals() call.
        db.close()
        db = openDb()
        val freshStore = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        val freshArtStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
        val recoveryCoord = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = freshStore,
            artworkStore = freshArtStore,
            gatewayProvider = { gw },
            artworkSlotRunnerProvider = { makeArtworkRunner() },
            clock = { nowMs },
        )
        val recovered = recoveryCoord.resumeSession(sessionId)
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, recovered.status)
        assertEquals(count, recovered.progress.confirmedIdentities)
        assertEquals(1, recovered.progress.approvalCount)
        assertEquals(count, recovered.progress.fieldsReady)
    }

    @Test
    fun r513_03_fieldExclusionsAreContextScoped_noHomonymLeak_andMigrateOnConfirm_andClearOnReenable() = runBlocking {
        val mbidA = mbid(301)
        val mbidB = mbid(302)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = listOf(ArtistLookupCandidate(mbidA, localCredit))
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Genesis", biography = "Bio")
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, artworkSlotRunnerProvider = { makeArtworkRunner() }, clock = { nowMs },
        )
        // Two homonyms sharing exact literal credit "Genesis" in DIFFERENT album scopes.
        val s1 = coord.startSession(
            "one:lib-hom",
            ArtistEnrichmentRunMode.INTELLIGENT,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = true, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-hom", "Genesis", listOf("alb_uk"), setOf("Selling England"), listOf("t1"), setOf("Firth")),
                ArtistBatchSourceContext("lib-hom", "Genesis", listOf("alb_co"), setOf("Otra Genesis"), listOf("t2"), setOf("Otra")),
            ),
        )
        val units = db.artistEnrichmentSessionDao().getUnits(s1.sessionId!!)
        val unitUk = units.first { it.albumIdsJson.contains("alb_uk") }
        val unitCo = units.first { it.albumIdsJson.contains("alb_co") }

        // Exclude portrait on unresolved homonym UK -> MUST write ctx: key, NEVER bare credit: key!
        coord.setFieldExcludedByUser(s1.sessionId!!, unitUk.unitId, ArtistEnrichmentField.PORTRAIT, excluded = true)
        val activeExclusions = db.artistEnrichmentSessionDao().getActiveFieldExclusions("lib-hom")
        assertTrue(activeExclusions.isNotEmpty())
        assertTrue(activeExclusions.none { it.targetKey.startsWith("credit:") })
        assertTrue(activeExclusions.all { it.targetKey.startsWith("ctx:genesis:") })

        // Brand-new session containing BOTH homonyms with confirmed distinct MBIDs:
        // UK inherits exclusion (and migrates ctx -> id/mbid); CO does NOT leak UK's exclusion!
        val gw2 = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = listOf(
                ArtistLookupCandidate(mbidA, "Genesis"),
                ArtistLookupCandidate(mbidB, "Genesis"),
            )
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(
                mbid, "Genesis",
                biography = "Bio",
                biographySourceUrl = "https://en.wikipedia.org/wiki/Genesis",
                biographyOutcome = ArtistMetadataOutcome.SUCCESS,
            )
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
        }
        val coord2 = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw2 }, artworkSlotRunnerProvider = { makeArtworkRunner() }, clock = { nowMs },
        )
        val s2 = coord2.startSession(
            "one:lib-hom",
            ArtistEnrichmentRunMode.INTELLIGENT,
            ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = true, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-hom", "Genesis", listOf("alb_uk"), setOf("Selling England"), listOf("t1"), setOf("Firth"), embeddedArtistMbids = setOf(mbidA)),
                ArtistBatchSourceContext("lib-hom", "Genesis", listOf("alb_co"), setOf("Otra Genesis"), listOf("t2"), setOf("Otra"), embeddedArtistMbids = setOf(mbidB)),
            ),
        )
        val pUk = s2.units.first { it.albumIds == listOf("alb_uk") }
        val pCo = s2.units.first { it.albumIds == listOf("alb_co") }
        assertTrue("Homonym UK should inherit its own context-scoped exclusion", pUk.portraitExcludedByUser)
        assertFalse("Homonym CO must NOT inherit UK's exclusion", pCo.portraitExcludedByUser)

        // Confirm UK -> exclusion migrates to id:/mbid:, and CO still downloads portrait freely.
        val confirmedS2 = coord2.approveProposals(s2.sessionId!!, setOf(pUk.unitId, pCo.unitId))
        val afterUk = confirmedS2.units.first { it.unitId == pUk.unitId }
        val afterCo = confirmedS2.units.first { it.unitId == pCo.unitId }
        assertEquals(ArtistEnrichmentFieldStatus.EXCLUDED, afterUk.portraitStatus)
        assertEquals(ArtistEnrichmentFieldStatus.READY, afterCo.portraitStatus)
        val migratedKeys = db.artistEnrichmentSessionDao().getActiveFieldExclusions("lib-hom").map { it.targetKey }.toSet()
        assertTrue(migratedKeys.contains("mbid:$mbidA"))
        assertTrue(migratedKeys.contains("id:${afterUk.identityId}"))

        // Re-enabling UK clears BOTH id:/mbid: AND ctx: so it cannot resurrect later.
        coord2.setFieldExcludedByUser(s2.sessionId!!, pUk.unitId, ArtistEnrichmentField.PORTRAIT, excluded = false)
        assertTrue(db.artistEnrichmentSessionDao().getActiveFieldExclusions("lib-hom").isEmpty())
    }

    @Test
    fun r513_04_localUnifyAtomicAlbumBindings_undoRestoresPriorBindingAndPreservesLaterManualEdit() = runBlocking {
        // Seed a prior group + album binding for "a-ha" on "d1" so undo must RESTORE it instead of deleting!
        val priorGroup = ArtistIdentityGroupRecord(
            libraryId = "lib-u4",
            identityId = "aid_prior",
            preferredName = "a-ha prior",
            externalMbid = null,
            origin = "USER_LOCAL",
            provenance = "USER_CONFIRMED",
            evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
            userLocked = false,
            revision = 1L,
            updatedAtMs = nowMs - 10_000L,
        )
        db.artistIdentityDao().insertGroupIfAbsent(priorGroup)
        db.artistIdentityDao().upsertAlbumBindings(
            listOf(
                ArtistIdentityAlbumBindingRecord(
                    libraryId = "lib-u4",
                    albumKey = "d1",
                    creditKey = "a-ha",
                    literalCredit = "a-ha",
                    identityId = "aid_prior",
                    evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                    revision = 1L,
                    updatedAtMs = nowMs - 10_000L,
                ),
            ),
        )

        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            networkPermitted = { false }, clock = { nowMs },
        )
        val sources = listOf(
            ArtistBatchSourceContext("lib-u4", "a-ha", listOf("d1"), setOf("Hunting"), listOf("t1"), setOf("Take On Me")),
            ArtistBatchSourceContext("lib-u4", "A-ha", listOf("d2"), setOf("Scoundrel"), listOf("t2"), setOf("Cry Wolf")),
        )
        val unified = coord.startSession("one:lib-u4", ArtistEnrichmentRunMode.UNIFY, ArtistEnrichmentPermissions(), sources)
        val prop = unified.localVariantProposals.single()
        val applied = coord.approveProposals(unified.sessionId!!, setOf(prop.unitId), mapOf(prop.unitId to "a-ha"))
        val unit = applied.confirmedUnits.single()

        val bindingsAfterMerge = db.artistIdentityDao().getAlbumBindings("lib-u4").associateBy { it.albumKey to it.creditKey }
        assertEquals(2, bindingsAfterMerge.size)
        assertEquals(unit.identityId, bindingsAfterMerge["d1" to "a-ha"]?.identityId)
        assertEquals(unit.identityId, bindingsAfterMerge["d2" to "A-ha"]?.identityId)

        // Simulate a later manual edit on ("d2", "A-ha") -> revision bumped!
        db.artistIdentityDao().upsertAlbumBindings(
            listOf(
                ArtistIdentityAlbumBindingRecord(
                    libraryId = "lib-u4",
                    albumKey = "d2",
                    creditKey = "A-ha",
                    literalCredit = "A-ha",
                    identityId = "aid_prior",
                    evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                    revision = 99L,
                    updatedAtMs = nowMs + 500L,
                ),
            ),
        )

        // Undo MUST restore ("d1", "a-ha") to aid_prior AND preserve the later manual edit on ("d2", "A-ha")!
        val undoRes = coord.undoLocalMerge(unified.sessionId!!, unit.unitId)
        assertTrue(undoRes is ArtistUndoResult.Undone)
        assertTrue((undoRes as ArtistUndoResult.Undone).preservedManualEdits >= 1)
        val bindingsAfterUndo = db.artistIdentityDao().getAlbumBindings("lib-u4").associateBy { it.albumKey to it.creditKey }
        assertEquals("aid_prior", bindingsAfterUndo["d1" to "a-ha"]?.identityId)
        assertEquals(99L, bindingsAfterUndo["d2" to "A-ha"]?.revision)
    }

    @Test
    fun r513_05_centralizedQuotaEnforcedAcrossApproveProposalsConfirmManualCandidateAndRetryField() = runBlocking {
        val id1 = mbid(501)
        val id2 = mbid(502)
        val id3 = mbid(503)
        val profileCalls = AtomicInteger(0)
        val searchCalls = AtomicInteger(0)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                searchCalls.incrementAndGet()
                return when (localCredit) {
                    "First" -> listOf(ArtistLookupCandidate(id1, "First"))
                    "Second" -> listOf(ArtistLookupCandidate(id2, "Second"))
                    "Third" -> listOf(ArtistLookupCandidate(id3, "Third"))
                    else -> emptyList()
                }
            }
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                val n = profileCalls.incrementAndGet()
                if (n == 1) throw ArtistProviderQuotaException(
                    retryAfterMs = 60_000L,
                    providerScopeKey = ArtistProviderQuotaScope.Wikipedia.key,
                )
                return ArtistExternalProfile(mbid, "OK", biography = "Bio", biographySourceUrl = "https://en.wikipedia.org/wiki/OK", biographyOutcome = ArtistMetadataOutcome.SUCCESS)
            }
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-q",
            ArtistEnrichmentRunMode.INTELLIGENT,
            ArtistEnrichmentPermissions(allowBiography = true, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-q", "First", listOf("a1"), setOf("A1"), listOf("t1"), setOf("T1"), embeddedArtistMbids = setOf(id1)),
                ArtistBatchSourceContext("lib-q", "Second", listOf("a2"), setOf("A2"), listOf("t2"), setOf("T2"), embeddedArtistMbids = setOf(id2)),
            ),
        )
        // Approve both: unit #1 triggers 60s quota pause -> unit #2 MUST NOT hit provider!
        val paused = coord.approveProposals(s1.sessionId!!, s1.reliableProposals.map { it.unitId }.toSet())
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, paused.status)
        assertEquals(1, profileCalls.get())

        // Retry field inside quota window -> zero new provider calls!
        val u1 = paused.confirmedUnits.first()
        coord.retryField(s1.sessionId!!, u1.unitId, ArtistEnrichmentField.BIOGRAPHY)
        assertEquals(1, profileCalls.get())

        // Second brand-new session on the same coordinator with a NEW unconfirmed artist MUST also respect profileQuotaUntilMs!
        val s2 = coord.startSession(
            "one:lib-q",
            ArtistEnrichmentRunMode.INTELLIGENT,
            ArtistEnrichmentPermissions(allowBiography = true, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-q", "Third", listOf("a3"), setOf("A3"), listOf("t3"), setOf("T3"), embeddedArtistMbids = setOf(id3)),
            ),
            forceNew = true,
        )
        assertTrue(s2.reliableProposals.isNotEmpty())
        val s2Paused = coord.approveProposals(s2.sessionId!!, s2.reliableProposals.map { it.unitId }.toSet())
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, s2Paused.status)
        assertEquals("Centralized profile quota window must block external calls across sessions", 1, profileCalls.get())

        // Discovery quota isolation (DeepSeek P1 #2): 429 during findCandidates blocks subsequent discovery calls across sessions!
        val discCoord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = {
                object : ArtistEnrichmentGateway {
                    override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                        searchCalls.incrementAndGet()
                        throw ArtistProviderQuotaException(retryAfterMs = 60_000L)
                    }
                    override suspend fun confirmedProfile(mbid: String) = error("not called")
                }
            },
            clock = { nowMs },
        )
        searchCalls.set(0)
        val q1 = discCoord.startSession(
            "one:lib-qd",
            ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-qd", "Q1", listOf("qa1"), setOf("QA1"), listOf("qt1"), setOf("QT1"))),
        )
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, q1.status)
        assertEquals(1, searchCalls.get())
        discCoord.startSession(
            "one:lib-qd",
            ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-qd", "Q2", listOf("qa2"), setOf("QA2"), listOf("qt2"), setOf("QT2"))),
        )
        assertEquals("Discovery quota window must block findCandidates in brand-new sessions", 1, searchCalls.get())
    }

    @Test
    fun r513_02b_crashAfterConfirmBatchIdentity_recoversIdempotentlyWithoutOrphanGroups() = runBlocking {
        val targetMbid = mbid(299)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) =
                listOf(ArtistLookupCandidate(targetMbid, "Recoverable"))
            override suspend fun confirmedProfile(mbid: String) =
                ArtistExternalProfile(
                    mbid, "Recoverable",
                    biography = "Bio",
                    biographySourceUrl = "https://en.wikipedia.org/wiki/Recoverable",
                    biographyOutcome = ArtistMetadataOutcome.SUCCESS,
                )
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, clock = { nowMs },
        )
        val awaiting = coord.startSession(
            "one:lib-idemp",
            ArtistEnrichmentRunMode.INTELLIGENT,
            ArtistEnrichmentPermissions(allowBiography = true, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-idemp", "Recoverable", listOf("ra1"), setOf("RA1"), listOf("rt1"), setOf("RT1"), embeddedArtistMbids = setOf(targetMbid))),
        )
        val sessionId = awaiting.sessionId!!
        val prop = awaiting.reliableProposals.single()

        // Simulate crash AFTER confirmBatchArtistProfileIdentity succeeded in Room, while unit is still APPROVED with identityId == null!
        val firstConfirm = store.confirmBatchArtistProfileIdentity(
            libraryId = "lib-idemp",
            preferredName = "Recoverable",
            literalCredits = listOf("Recoverable"),
            albumIds = listOf("ra1"),
            creditAlbums = mapOf("Recoverable" to listOf("ra1")),
            mbid = targetMbid,
            evidenceLevel = ArtistIdentityEvidenceLevel.TRACK_CORROBORATED,
        )
        assertTrue(firstConfirm is BatchIdentityConfirmationResult.Confirmed)
        val origIdentityId = (firstConfirm as BatchIdentityConfirmationResult.Confirmed).identityId
        assertTrue(
            db.artistEnrichmentSessionDao().persistCollectiveApprovalIntent(
                sessionId = sessionId,
                expectedGeneration = awaiting.workerGeneration,
                approvedPreferredNames = mapOf(prop.unitId to "Recoverable"),
                excludedUnitIds = emptyList(),
                updatedAtMs = nowMs,
            ),
        )

        // Resume MUST reuse origIdentityId, create zero orphan groups, and reach COMPLETED!
        val recovered = coord.resumeSession(sessionId)
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, recovered.status)
        assertEquals(origIdentityId, recovered.confirmedUnits.single().identityId)
        assertEquals(1, db.artistIdentityDao().getGroups("lib-idemp").size)
        assertEquals(ArtistEnrichmentFieldStatus.READY, recovered.confirmedUnits.single().bioStatus)
    }

    @Test
    fun r513_06_regroupingFlattenPreservesExactCreditTracks_andFailsClosedWhenLegacyPayloadMissing() = runBlocking {
        val targetMbid = mbid(601)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) =
                listOf(ArtistLookupCandidate(targetMbid, "Artist 601"))
            override suspend fun confirmedProfile(mbid: String) =
                ArtistExternalProfile(mbid, "Artist 601", biography = "Bio")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, clock = { nowMs },
        )
        // First run groups "a-ha" (t1) and "A-ha" (t2).
        val s1 = coord.startSession(
            "one:lib-t",
            ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-t", "a-ha", listOf("d1"), setOf("Alb1"), listOf("t1"), setOf("S1"), embeddedArtistMbids = setOf(targetMbid)),
                ArtistBatchSourceContext("lib-t", "A-ha", listOf("d2"), setOf("Alb2"), listOf("t2"), setOf("S2"), embeddedArtistMbids = setOf(targetMbid)),
            ),
        )
        val sessionId = s1.sessionId!!
        val existingGroup = db.artistEnrichmentSessionDao().getUnits(sessionId).single()
        assertEquals(listOf("t1", "t2"), s1.reliableProposals.single().trackIds)

        // Append a third pending credit "a-HA" (t3) and resume -> regroup MUST preserve exact credit tracks!
        val thirdUnit = existingGroup.copy(
            unitId = "u_3_aha",
            unitKind = ArtistEnrichmentUnitKind.SINGLE_CREDIT.name,
            displayName = "a-HA",
            creditsJson = """["a-HA"]""",
            albumIdsJson = """["d3"]""",
            trackIdsJson = """["t3"]""",
            classification = ArtistIdentityResolutionClass.BLOQUEADA.name,
            evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
            proposedMbid = null,
            approvalState = ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name,
            explanationEs = "Pendiente de consulta externa autorizada.",
            localEvidenceJson = """{"hasVerifiedLocalOwner":true,"sourceReadOnly":false,"embeddedArtistMbids":["$targetMbid"],"creditAlbums":{"a-HA":["d3"]},"creditTracks":{"a-HA":["t3"]}}""",
        )
        db.artistEnrichmentSessionDao().upsertUnits(listOf(thirdUnit))
        val regrouped = coord.resumeSession(sessionId)
        val newGroup = regrouped.reliableProposals.single()
        assertEquals(listOf("t1", "t2", "t3"), newGroup.trackIds)

        // Now strip creditTracks from localEvidenceJson (simulating legacy pre-R5.1.3 group) -> MUST fail-closed and keep group intact!
        val legacyRow = db.artistEnrichmentSessionDao().getUnit(sessionId, newGroup.unitId)!!
        db.artistEnrichmentSessionDao().replaceUnit(
            legacyRow.copy(localEvidenceJson = """{"creditAlbums":{"a-ha":["d1"],"A-ha":["d2"],"a-HA":["d3"]}}"""),
        )
        val fourthUnit = thirdUnit.copy(
            unitId = "u_4_aha",
            creditsJson = """["A-HA"]""",
            albumIdsJson = """["d4"]""",
            trackIdsJson = """["t4"]""",
            localEvidenceJson = """{"embeddedArtistMbids":["$targetMbid"],"creditAlbums":{"A-HA":["d4"]},"creditTracks":{"A-HA":["t4"]}}""",
        )
        db.artistEnrichmentSessionDao().upsertUnits(listOf(fourthUnit))
        val afterLegacy = coord.resumeSession(sessionId)
        val keptLegacy = afterLegacy.reliableProposals.first { it.unitId == newGroup.unitId }
        assertEquals("Legacy group without creditTracks must not be flattened with mixed tracks", listOf("t1", "t2", "t3"), keptLegacy.trackIds)
    }

    @Test
    fun r513_07_cancelSessionOnlyCancelsMatchingSessionWorker_notUnrelatedSession() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val mbidA = mbid(701)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                started.complete(Unit)
                release.await()
                return listOf(ArtistLookupCandidate(mbidA, localCredit))
            }
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Live")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, clock = { nowMs },
        )
        val job = async {
            coord.startSession(
                "one:lib-w",
                ArtistEnrichmentRunMode.IDENTIFY,
                ArtistEnrichmentPermissions(allowBiography = false, allowPortrait = false, allowHero = false),
                listOf(ArtistBatchSourceContext("lib-w", "Live", listOf("a1"), setOf("A"), listOf("t1"), setOf("T"), embeddedArtistMbids = setOf(mbidA))),
            )
        }
        withTimeout(5_000) { started.await() }
        // Cancel an unrelated sessionId -> active worker MUST keep running!
        coord.cancelSession("aes_other_session")
        assertTrue(job.isActive)
        release.complete(Unit)
        val result = withTimeout(5_000) { job.await() }
        assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, result.status)
    }

    @Test
    fun r513_10_recordPageClickIncrementsProgressCounter() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        coord.recordPageClick()
        coord.recordPageClick()
        val snap = coord.startSession(
            "one:lib-p",
            ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(),
            listOf(ArtistBatchSourceContext("lib-p", "Solo", listOf("a1"), setOf("A"), listOf("t1"), setOf("T"))),
        )
        // startSession resets observedPageClicks for the new run; recording after start must increment!
        assertEquals(0, snap.progress.pageClicks)
        coord.recordPageClick()
        coord.recordPageClick()
        val after = coord.resumeSession(snap.sessionId!!)
        assertEquals(2, after.progress.pageClicks)
    }
}
