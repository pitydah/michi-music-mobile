package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
import org.michimusic.data.repository.MusicRootStamp
import org.michimusic.mobile.artist.artwork.ArtistArtworkCandidate
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * R5.1.2 corrective regression suite verifying AE01–AE08 against real Room v22 on disk:
 * - AE01: Offline UNIFY detects variants, creates reversible local-only group, supports
 *   idempotent undo (E23), Delta Undo preserving later manual edits (E24), and keeps
 *   stable internal identityId when accredited externally later (E20).
 * - AE02: Two-phase collective approval confirms ALL 33 proposals BEFORE downloads start;
 *   a 429/network/storage pause on unit #1 preserves all 33 confirmations and resumes with
 *   approvalCount == 1.
 * - AE03: Deterministic CompletableDeferred cancellation mid-discovery and mid-download;
 *   stale worker writes are fenced out by workerGeneration and cannot overwrite CANCELLED.
 * - AE04: Four distinct resume outcomes (valid resume, expired consent without auto-renew
 *   vs explicit renewal, changed catalogRevision/trackSet, foreign library/root).
 * - AE05: Real OkHttp interceptor proves transport-level stage isolation in
 *   ArtistEnrichmentRepository (portrait-only makes 0 Wikipedia calls; bio-only with
 *   direct Wikipedia rel makes 0 Wikidata/Commons calls).
 * - AE06: Structured bio error outcomes (HTTP_ERROR / TIMEOUT / NETWORK_ERROR) preserve
 *   prior healthy biography text and savedAtMs timestamp (E44).
 * - AE07: Field exclusions (E65) persist across brand-new sessions and cold DB reopen.
 * - AE08: Interrupted discovery followed by cold reopen + resume regroups old and new
 *   reliable matches into a single collective GROUP_PROPOSAL.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentR512CorrectiveTest {

    private lateinit var context: Context
    private lateinit var dbName: String
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: RoomArtistArtworkStore
    private lateinit var artworkDir: File
    private var nowMs: Long = 1_750_000_000_000L

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        dbName = "r512-${System.nanoTime()}.db"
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

    private fun makeArtworkRunner(failMbids: Set<String> = emptySet()) =
        ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
            validate()
            val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
            var failed = false
            for (slot in requested) {
                if (anchor.confirmedMbid in failMbids) {
                    failed = true
                    continue
                }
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
                status = if (failed) ArtworkLoadStatus.PROVIDER_ERROR else ArtworkLoadStatus.READY,
                outcomes = emptyList(),
                selectedAssets = saved.mapValues { it.value.assetId },
                selections = saved,
            )
        }

    @Test
    fun ae01_unifyOffline_detectsVariants_appliesLocalOnly_undoIsIdempotent_andExternalAccreditationKeepsInternalId() = runBlocking {
        var netCalls = 0
        val offlineGw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                netCalls++
                error("UNIFY must stay strictly offline")
            }
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                netCalls++
                error("UNIFY must stay strictly offline")
            }
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { offlineGw }, networkPermitted = { false }, clock = { nowMs },
        )
        val sources = listOf(
            ArtistBatchSourceContext("lib-u", "a-ha", listOf("d1"), setOf("Hunting High and Low"), listOf("t1"), setOf("Take On Me")),
            ArtistBatchSourceContext("lib-u", "A-ha", listOf("d2"), setOf("Stay on These Roads"), listOf("t2"), setOf("Stay on These Roads")),
            ArtistBatchSourceContext("lib-u", "Solo", listOf("d3"), setOf("Single"), listOf("t3"), setOf("One")),
        )
        val unified = coord.startSession("one:lib-u", ArtistEnrichmentRunMode.UNIFY, ArtistEnrichmentPermissions(), sources)
        assertEquals(0, netCalls)
        assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, unified.status)
        assertEquals(0, unified.reliableProposals.size)
        assertEquals(1, unified.localVariantProposals.size)
        val prop = unified.localVariantProposals.single()
        assertEquals(ArtistIdentityEvidenceLevel.LOCAL_ONLY, prop.evidenceLevel)
        assertNull(prop.proposedMbid)
        assertEquals(listOf("a-ha", "A-ha"), prop.credits)

        val applied = coord.approveProposals(unified.sessionId!!, setOf(prop.unitId), mapOf(prop.unitId to "a-ha"))
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, applied.status)
        assertEquals(0, netCalls)
        val unit = applied.confirmedUnits.single()
        val localIdentityId = unit.identityId
        assertNotNull(localIdentityId)
        assertNotNull(unit.mergeJournalId)
        assertEquals(ArtistIdentityResolutionClass.SOLO_LOCAL, unit.classification)
        assertNull(db.artistIdentityDao().getGroup("lib-u", localIdentityId!!)?.externalMbid)
        assertEquals(2, db.artistIdentityDao().getAlbumBindings("lib-u").size)

        // E23: undo then repeat undo is idempotent.
        val firstUndo = coord.undoLocalMerge(unified.sessionId!!, unit.unitId)
        assertTrue(firstUndo is ArtistUndoResult.Undone)
        assertTrue(db.artistIdentityDao().getAlbumBindings("lib-u").isEmpty())
        val secondUndo = coord.undoLocalMerge(unified.sessionId!!, unit.unitId)
        assertTrue(secondUndo is ArtistUndoResult.Conflict)

        // Re-apply and later accredit external MBID (E20) -> MUST keep exact same internal identityId!
        val reApplied = coord.approveProposals(unified.sessionId!!, setOf(prop.unitId), mapOf(prop.unitId to "a-ha"))
        val keptLocalId = reApplied.confirmedUnits.single().identityId!!
        val mbidA = mbid(901)
        val extConfirm = store.confirmBatchArtistProfileIdentity(
            libraryId = "lib-u",
            preferredName = "a-ha",
            literalCredits = listOf("a-ha", "A-ha"),
            albumIds = listOf("d1", "d2"),
            creditAlbums = mapOf("a-ha" to listOf("d1"), "A-ha" to listOf("d2")),
            mbid = mbidA,
            evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
            existingIdentityId = null, // verify auto-reuse of compatible local-only group!
        )
        assertTrue(extConfirm is BatchIdentityConfirmationResult.Confirmed)
        assertEquals(keptLocalId, (extConfirm as BatchIdentityConfirmationResult.Confirmed).identityId)
        assertEquals(mbidA, db.artistIdentityDao().getGroup("lib-u", keptLocalId)?.externalMbid)
    }

    @Test
    fun ae02_collectiveApprovalDecouplesAllConfirmationsFromQuotaPause_resumesWithSingleApproval() = runBlocking {
        var throwQuotaOnce = true
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                val idx = localCredit.removePrefix("Artist").toInt()
                return listOf(ArtistLookupCandidate(mbid(idx), localCredit))
            }
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                if (throwQuotaOnce) {
                    throwQuotaOnce = false
                    throw ArtistProviderQuotaException(5_000L, "HTTP 429")
                }
                return ArtistExternalProfile(
                    mbid = mbid, name = mbid,
                    biography = "Bio $mbid",
                    biographySourceUrl = "https://en.wikipedia.org/wiki/$mbid",
                    biographyOutcome = ArtistMetadataOutcome.SUCCESS,
                    wikidataQid = "Q${mbid.hashCode() and 0xFFFF}",
                )
            }
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
            override suspend fun refreshProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
        }
        val sources = (1..33).map { i ->
            val id = mbid(i)
            ArtistBatchSourceContext(
                libraryId = "lib-ae02",
                literalCredit = "Artist$i",
                albumIds = listOf("a$i"),
                albumTitles = setOf("Album $i"),
                trackIds = listOf("t$i"),
                trackTitles = setOf("Track $i"),
                embeddedArtistMbids = setOf(id),
            )
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, artworkSlotRunnerProvider = { makeArtworkRunner() },
            networkPermitted = { true }, storageAvailable = { true }, clock = { nowMs },
        )
        val disc = coord.startSession("one:lib-ae02", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), sources)
        assertEquals(33, disc.reliableProposals.size)

        val approved = coord.approveProposals(disc.sessionId!!, disc.reliableProposals.map { it.unitId }.toSet())
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, approved.status)
        // ALL 33 identities MUST already be confirmed in Room even though unit #1 hit HTTP 429!
        assertEquals(33, approved.progress.confirmedIdentities)
        assertEquals(0, approved.reliableProposals.size)
        assertEquals(1, approved.progress.approvalCount)

        // Advance clock past quota wait and resume -> completes remaining fields with approvalCount == 1!
        nowMs += 6_000L
        val resumed = coord.resumeSession(disc.sessionId!!)
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, resumed.status)
        assertEquals(1, resumed.progress.approvalCount)
        assertEquals(33, resumed.progress.confirmedIdentities)
        assertEquals(99, resumed.progress.fieldsReady)
    }

    @Test
    fun ae03_cancelMidDiscovery_fencesStaleWorkerWritesAndPreservesCancelledStatus() = runBlocking {
        val enteredNetwork = CompletableDeferred<Unit>()
        val releaseNetwork = CompletableDeferred<Unit>()
        val mbid1 = mbid(701)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                enteredNetwork.complete(Unit)
                releaseNetwork.await()
                return listOf(ArtistLookupCandidate(mbid1, localCredit))
            }
            override suspend fun confirmedProfile(mbid: String) = error("must not fetch profile")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, networkPermitted = { true }, clock = { nowMs },
        )
        val sources = listOf(
            ArtistBatchSourceContext("lib-c", "Blocked Band", listOf("alb1"), setOf("Alb1"), listOf("trk1"), setOf("Trk1")),
        )
        val job = async {
            coord.startSession("one:lib-c", ArtistEnrichmentRunMode.IDENTIFY, ArtistEnrichmentPermissions(), sources)
        }
        withTimeout(5_000) { enteredNetwork.await() }
        val activeSessionId = coord.state.value.sessionId!!
        coord.cancelSession(activeSessionId)
        releaseNetwork.complete(Unit)
        try {
            job.await()
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Expected cooperative cancellation from cancelSession().
        }

        val persistedSession = db.artistEnrichmentSessionDao().getSession(activeSessionId)!!
        assertEquals(ArtistEnrichmentSessionStatus.CANCELLED.name, persistedSession.status)
        val persistedUnit = db.artistEnrichmentSessionDao().getUnits(activeSessionId).single()
        assertNull("Stale cancelled worker must never write proposedMbid", persistedUnit.proposedMbid)
    }

    @Test
    fun ae04_resumeDistinguishesValid_expiredNoAutoRenew_explicitRenew_revisionChanged_andForeignLibrary() = runBlocking {
        val mbid1 = mbid(801)
        var profileCalls = 0
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = listOf(ArtistLookupCandidate(mbid1, localCredit))
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                profileCalls++
                return ArtistExternalProfile(mbid, "Band", biography = "Bio", biographySourceUrl = "https://en.wikipedia.org/wiki/Band", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q801")
            }
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
            override suspend fun refreshProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
        }
        var currentRoot = MusicRootStamp("root-a", 1L)
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, artworkSlotRunnerProvider = { makeArtworkRunner() },
            networkPermitted = { true }, rootStampProvider = { currentRoot }, clock = { nowMs },
            consentTtlMs = 10_000L,
        )
        val sources = listOf(
            ArtistBatchSourceContext("lib-r", "Band", listOf("alb1"), setOf("Alb1"), listOf("trk1"), setOf("Trk1"), embeddedArtistMbids = setOf(mbid1)),
        )
        val disc = coord.startSession("one:lib-r", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), sources, catalogueRevision = 5L, selectionEpoch = 7L)
        val sessionId = disc.sessionId!!

        // 1. Foreign scope rejected without network.
        val foreign = coord.resumeSession(sessionId, expectedScopeKey = "one:lib-other")
        assertTrue(foreign.foreignLibraryRejected)
        assertEquals(ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED, foreign.status)
        assertEquals(0, profileCalls)

        // 2. Changed catalogRevision requires reapproval without network.
        val changedRev = coord.resumeSession(sessionId, expectedScopeKey = "one:lib-r", expectedCatalogRevision = 6L, expectedSelectionEpoch = 7L)
        assertTrue(changedRev.requiresScopeReapproval)
        assertEquals(0, profileCalls)

        // 3. Expired consent with default renewConsentIfExpired=false MUST refuse silent renewal.
        nowMs += 20_000L
        val expired = coord.resumeSession(sessionId, expectedScopeKey = "one:lib-r", expectedCatalogRevision = 5L, expectedSelectionEpoch = 7L)
        assertTrue(expired.requiresConsentRenewal)
        assertEquals(ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED, expired.status)
        assertEquals(0, profileCalls)

        // 4. Explicit renewal with CHANGED revision MUST be rejected (DeepSeek P1).
        val renewChangedRev = coord.renewConsentAndResumeSession(
            sessionId, expectedScopeKey = "one:lib-r", expectedCatalogRevision = 99L, expectedSelectionEpoch = 7L,
        )
        assertTrue(renewChangedRev.requiresScopeReapproval)
        assertEquals(ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED, renewChangedRev.status)

        // 5. Explicit renewal with matching revision succeeds.
        val renewed = coord.renewConsentAndResumeSession(sessionId, expectedScopeKey = "one:lib-r", expectedCatalogRevision = 5L, expectedSelectionEpoch = 7L)
        assertFalse(renewed.requiresConsentRenewal)
        assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, renewed.status)

        // 6. Changed root stamp rejects renewal and persists CONTEXT_INVALIDATED.
        currentRoot = MusicRootStamp("root-b", 2L)
        val rootMismatch = coord.renewConsentAndResumeSession(sessionId)
        assertTrue(rootMismatch.foreignLibraryRejected)
        assertEquals(ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED, rootMismatch.status)
    }

    @Test
    fun ae05_repositoryStageIsolation_portraitOnlySkipsWikipedia_bioOnlySkipsWikidataAndCommons() = runBlocking {
        val id = mbid(555)
        val requestedUrls = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                requestedUrls += url
                val body = when {
                    url.contains("musicbrainz.org/ws/2/artist/") ->
                        """{"id":"$id","name":"Test Band","relations":[
                            {"type":"wikipedia","url":{"resource":"https://en.wikipedia.org/wiki/Test_Band"}},
                            {"type":"wikidata","url":{"resource":"https://www.wikidata.org/wiki/Q555"}}
                        ]}"""
                    url.contains("en.wikipedia.org/w/api.php") ->
                        """{"query":{"pages":{"1":{"extract":"Sample biography text."}}}}"""
                    url.contains("www.wikidata.org/w/api.php") ->
                        """{"entities":{"Q555":{"id":"Q555","claims":{},"sitelinks":{}}}}"""
                    else -> """{}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/json; charset=utf-8")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val repo = ArtistEnrichmentRepository(client)

        // Portrait only -> MUST NOT hit wikipedia.org!
        val portraitOnly = repo.refreshProfile(
            id,
            ArtistProfileFetchStages(includeBiography = false, includePortrait = true, includeWikidata = true),
        )
        assertTrue("Portrait-only must never call Wikipedia, saw: $requestedUrls", requestedUrls.none { it.contains("wikipedia.org") })
        assertTrue("Portrait-only should read Wikidata P18", requestedUrls.any { it.contains("wikidata.org") })
        assertNull(portraitOnly.biography)
        assertNull(portraitOnly.biographyOutcome)

        // Biography only (with direct Wikipedia relation) -> MUST NOT hit wikidata.org or commons!
        requestedUrls.clear()
        val bioOnly = repo.refreshProfile(
            id,
            ArtistProfileFetchStages(includeBiography = true, includePortrait = false, includeWikidata = false),
        )
        assertTrue("Bio-only with direct Wikipedia must call Wikipedia", requestedUrls.any { it.contains("wikipedia.org") })
        assertTrue("Bio-only with direct Wikipedia must not call Wikidata, saw: $requestedUrls", requestedUrls.none { it.contains("wikidata.org") })
        assertTrue("Bio-only must not call Commons, saw: $requestedUrls", requestedUrls.none { it.contains("commons.wikimedia.org") })
        assertEquals("Sample biography text.", bioOnly.biography)
        assertNull(bioOnly.portraitOutcome)
    }

    @Test
    fun ae06_structuredBioErrorOnRefresh_preservesPriorHealthyBiographyAndSavedAtTimestamp() = runBlocking {
        val id = mbid(606)
        var returnStructuredError = false
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = listOf(ArtistLookupCandidate(id, "Healthy"))
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile =
                ArtistExternalProfile(
                    mbid = mbid, name = "Healthy",
                    biography = if (returnStructuredError) null else "Original healthy biography.",
                    biographySourceUrl = if (returnStructuredError) null else "https://en.wikipedia.org/wiki/Healthy",
                    biographyOutcome = if (returnStructuredError) ArtistMetadataOutcome.HTTP_ERROR else ArtistMetadataOutcome.SUCCESS,
                    wikidataQid = "Q606",
                )
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
            override suspend fun refreshProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, artworkSlotRunnerProvider = { makeArtworkRunner() },
            networkPermitted = { true }, clock = { nowMs },
        )
        val src = listOf(ArtistBatchSourceContext("lib-e44", "Healthy", listOf("a1"), setOf("Alb"), listOf("t1"), setOf("Trk"), embeddedArtistMbids = setOf(id)))
        val disc = coord.startSession("one:lib-e44", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), src)
        val ok = coord.approveProposals(disc.sessionId!!, disc.reliableProposals.map { it.unitId }.toSet())
        val unit = ok.confirmedUnits.single()
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.bioStatus)

        val beforeRow = db.artistEnrichmentDao().get("lib-e44", "healthy", unit.associationId!!)!!
        val originalSavedAt = beforeRow.savedAtMs

        // Now advance clock and simulate structured HTTP_ERROR with biography=null (NO exception thrown!).
        nowMs += 60_000L
        returnStructuredError = true
        val refreshed = coord.retryField(disc.sessionId!!, unit.unitId, ArtistEnrichmentField.BIOGRAPHY)
        val refreshedUnit = refreshed.confirmedUnits.single()
        assertEquals(ArtistEnrichmentFieldStatus.ERROR, refreshedUnit.bioStatus)
        assertEquals("REFRESH_FAILED_PRESERVED", refreshedUnit.bioReason)

        val afterRow = db.artistEnrichmentDao().get("lib-e44", "healthy", unit.associationId!!)!!
        assertEquals(originalSavedAt, afterRow.savedAtMs)
        assertEquals("Original healthy biography.", store.load("lib-e44", "Healthy", listOf("a1"))?.profile?.biography)
    }

    @Test
    fun ae07_fieldExclusionsPersistAcrossBrandNewSessionsAndColdReopen() = runBlocking {
        val id = mbid(707)
        val requestedSlots = mutableListOf<ArtworkSlot>()
        val artRunner = ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
            validate()
            requestedSlots += requested
            makeArtworkRunner().resolveSlots(anchor, emptyList(), requested, false, false, validate)
        }
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = listOf(ArtistLookupCandidate(id, "Band"))
            override suspend fun confirmedProfile(mbid: String) =
                ArtistExternalProfile(mbid, "Band", biography = "Bio", biographySourceUrl = "https://en.wikipedia.org/wiki/Band", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q707")
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
            override suspend fun refreshProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
        }
        val src = listOf(ArtistBatchSourceContext("lib-e65", "Band", listOf("a1"), setOf("Alb"), listOf("t1"), setOf("Trk"), embeddedArtistMbids = setOf(id)))
        val coord1 = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, artworkSlotRunnerProvider = { artRunner },
            networkPermitted = { true }, clock = { nowMs },
        )
        val s1 = coord1.startSession("one:lib-e65", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(allowHero = false), src)
        val a1 = coord1.approveProposals(s1.sessionId!!, s1.reliableProposals.map { it.unitId }.toSet())
        val u1 = a1.confirmedUnits.single()
        coord1.setFieldExcludedByUser(s1.sessionId!!, u1.unitId, ArtistEnrichmentField.HERO, excluded = true)

        // Cold reopen DB and start a BRAND NEW session requesting hero -> HERO MUST remain EXCLUDED!
        db.close()
        requestedSlots.clear()
        val coldDb = openDb()
        try {
            val coldStore = RoomArtistEnrichmentSelectionStore(coldDb, clock = { nowMs })
            val coldArt = RoomArtistArtworkStore(coldDb, context, clock = { nowMs })
            val coord2 = ArtistEnrichmentBatchCoordinator(
                database = coldDb, selectionStore = coldStore, artworkStore = coldArt,
                gatewayProvider = { gw }, artworkSlotRunnerProvider = { artRunner },
                networkPermitted = { true }, clock = { nowMs },
            )
            val s2 = coord2.startSession("one:lib-e65", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(allowHero = true), src)
            val u2 = s2.confirmedUnits.single()
            assertTrue("New session must inherit persisted HERO exclusion", u2.heroExcludedByUser)
            assertEquals(ArtistEnrichmentFieldStatus.EXCLUDED, u2.heroStatus)
            assertFalse("Excluded hero must never be requested in new session", ArtworkSlot.ARTIST_HERO in requestedSlots)
        } finally {
            coldDb.close()
            db = openDb()
        }
    }

    @Test
    fun ae08_interruptedDiscovery_coldReopenAndResume_regroupsOldAndNewIntoOneCollectiveProposal() = runBlocking {
        val mbidA = mbid(808)
        var failSecondOnce = true
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                if (localCredit == "A-ha" && failSecondOnce) {
                    failSecondOnce = false
                    throw ArtistProviderQuotaException(2_000L, "HTTP 429")
                }
                return listOf(ArtistLookupCandidate(mbidA, "a-ha"))
            }
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int,
                preferredTrackTitles: Set<String>,
            ) = ArtistCandidateDiscographyEvidence(
                mbid,
                releaseGroups = listOf(
                    ArtistCandidateReleaseEvidence(mbid(8081), "Hunting High and Low"),
                    ArtistCandidateReleaseEvidence(mbid(8082), "Stay on These Roads"),
                ),
                recordings = listOf(
                    ArtistCandidateRecordingEvidence(mbid(8083), "Take On Me"),
                    ArtistCandidateRecordingEvidence(mbid(8084), "Stay on These Roads"),
                ),
            )
            override suspend fun confirmedProfile(mbid: String) = error("IDENTIFY must not download profiles")
        }
        val sources = listOf(
            ArtistBatchSourceContext("lib-ae08", "a-ha", listOf("d1"), setOf("Hunting High and Low"), listOf("t1"), setOf("Take On Me")),
            ArtistBatchSourceContext("lib-ae08", "A-ha", listOf("d2"), setOf("Stay on These Roads"), listOf("t2"), setOf("Stay on These Roads")),
        )
        val coord1 = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, networkPermitted = { true }, clock = { nowMs },
        )
        val paused = coord1.startSession("one:lib-ae08", ArtistEnrichmentRunMode.IDENTIFY, ArtistEnrichmentPermissions(), sources)
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, paused.status)
        assertEquals(1, paused.reliableProposals.size)

        // Cold reopen DB after quota expires and resume -> BOTH credits must regroup into ONE GROUP_PROPOSAL!
        db.close()
        nowMs += 3_000L
        val coldDb = openDb()
        try {
            val coldStore = RoomArtistEnrichmentSelectionStore(coldDb, clock = { nowMs })
            val coldCoord = ArtistEnrichmentBatchCoordinator(
                database = coldDb, selectionStore = coldStore, artworkStore = artworkStore,
                gatewayProvider = { gw }, networkPermitted = { true }, clock = { nowMs },
            )
            val resumed = coldCoord.resumeSession(paused.sessionId!!)
            assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, resumed.status)
            assertEquals(1, resumed.reliableProposals.size)
            val merged = resumed.reliableProposals.single()
            assertEquals(ArtistEnrichmentUnitKind.GROUP_PROPOSAL, merged.unitKind)
            assertEquals(setOf("a-ha", "A-ha"), merged.credits.toSet())
            assertEquals(setOf("t1", "t2"), merged.trackIds.toSet())
        } finally {
            coldDb.close()
            db = openDb()
        }
    }

    @Test
    fun ae03_cancelMidDownload_fencesStaleProfileWriteAndPreservesCancelledStatus() = runBlocking {
        val enteredProfile = CompletableDeferred<Unit>()
        val releaseProfile = CompletableDeferred<Unit>()
        val id = mbid(991)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = listOf(ArtistLookupCandidate(id, localCredit))
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                enteredProfile.complete(Unit)
                releaseProfile.await()
                return ArtistExternalProfile(
                    mbid = mbid, name = "Slow Band",
                    biography = "Late bio that must not overwrite cancelled state.",
                    biographySourceUrl = "https://en.wikipedia.org/wiki/Slow_Band",
                    biographyOutcome = ArtistMetadataOutcome.SUCCESS,
                    wikidataQid = "Q991",
                )
            }
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
            override suspend fun refreshProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, artworkSlotRunnerProvider = { makeArtworkRunner() },
            networkPermitted = { true }, storageAvailable = { true }, clock = { nowMs },
        )
        val src = listOf(
            ArtistBatchSourceContext("lib-cd", "Slow Band", listOf("alb_cd"), setOf("Alb"), listOf("t_cd"), setOf("Trk"), embeddedArtistMbids = setOf(id)),
        )
        val disc = coord.startSession("one:lib-cd", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), src)
        val sessionId = disc.sessionId!!
        val approveJob = async {
            coord.approveProposals(sessionId, disc.reliableProposals.map { it.unitId }.toSet())
        }
        withTimeout(5_000) { enteredProfile.await() }
        coord.cancelSession(sessionId)
        releaseProfile.complete(Unit)
        try {
            approveJob.await()
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Expected cooperative cancellation from cancelSession().
        }

        val persistedSession = db.artistEnrichmentSessionDao().getSession(sessionId)!!
        assertEquals(ArtistEnrichmentSessionStatus.CANCELLED.name, persistedSession.status)
        val persistedUnit = db.artistEnrichmentSessionDao().getUnits(sessionId).single()
        assertFalse(
            "Late profile write after cancel must never flip bioStatus to READY",
            persistedUnit.bioStatus == ArtistEnrichmentFieldStatus.READY.name,
        )
        assertNull(
            "Late biography must not be persisted after worker cancellation",
            store.load("lib-cd", "Slow Band", listOf("alb_cd"))?.profile?.biography,
        )
    }

    @Test
    fun ae01_e24_undoLocalMerge_refusesToClobberLaterManualAliasEdit() = runBlocking {
        val offlineGw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = error("offline")
            override suspend fun confirmedProfile(mbid: String) = error("offline")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { offlineGw }, networkPermitted = { false }, clock = { nowMs },
        )
        val sources = listOf(
            ArtistBatchSourceContext("lib-e24", "Björk", listOf("b1"), setOf("Debut"), listOf("bt1"), setOf("Human Behaviour")),
            ArtistBatchSourceContext("lib-e24", "Bjork", listOf("b2"), setOf("Post"), listOf("bt2"), setOf("Hyperballad")),
        )
        val unified = coord.startSession("one:lib-e24", ArtistEnrichmentRunMode.UNIFY, ArtistEnrichmentPermissions(), sources)
        val prop = unified.localVariantProposals.single()
        val applied = coord.approveProposals(unified.sessionId!!, setOf(prop.unitId), mapOf(prop.unitId to "Björk"))
        val unit = applied.confirmedUnits.single()

        // Simulate a later manual edit bumping the revision of alias "Bjork".
        val existingAlias = db.artistIdentityDao().getAliasesByCreditKeys("lib-e24", listOf("Bjork")).single()
        db.artistIdentityDao().upsertAliases(listOf(existingAlias.copy(revision = existingAlias.revision + 5L)))

        val undoRes = coord.undoLocalMerge(unified.sessionId!!, unit.unitId)
        assertTrue("Undo must detect conflict and preserve later edit (E24): $undoRes", undoRes is ArtistUndoResult.Conflict)
        val stillThere = db.artistIdentityDao().getAliasesByCreditKeys("lib-e24", listOf("Bjork")).single()
        assertEquals(existingAlias.revision + 5L, stillThere.revision)
    }
}
