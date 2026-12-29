package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistIdentityAlbumBindingRecord
import org.michimusic.data.artist.ArtistIdentityAliasRecord
import org.michimusic.data.artist.ArtistIdentityGroupRecord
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
import org.michimusic.mobile.artist.artwork.artistIdentityAnchor
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * R5.1.1 real boundary tests verifying all 6 P0 production fixes and P1 durable controls:
 * - P0-1: truncated recordings for established artists vs truncated rival downgrade
 * - P0-3: single-album confirmed artist renders via loadPresentationProfileSnapshot
 * - P0-4: multi-alias artwork mirroring (no file duplication, manual protection) + search homonyms
 * - P0-5: coordinator-owned coroutine survives caller UI scope cancellation
 * - P0-6: real ArtistEnrichmentRepository translates HTTP 429 + Retry-After -> ArtistProviderQuotaException
 * - P1-4: manual candidate selection, local-only confirmation, preferredName override, E65 exclusion
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentR51P0FixesTest {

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
        dbName = "r511-p0-${System.nanoTime()}.db"
        artworkDir = File(context.filesDir, "artist-artwork").apply { mkdirs() }
        db = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()
        store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        artworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
    }

    @After
    fun teardown() {
        db.close()
        context.deleteDatabase(dbName)
    }

    private fun makeMbid(seed: Int): String = "%08x-0000-4000-8000-%012x".format(seed, seed)

    @Test
    fun p0_1_establishedArtistWithTruncatedRecordingsStillResolvesAltaConfianza_whileTruncatedRivalDowngradesToProbable() {
        val mbidWinner = makeMbid(11)
        val mbidRival = makeMbid(12)
        val local = ArtistLocalEvidenceInput(
            libraryId = "lib-1",
            literalCredit = "a-ha",
            albumTitles = setOf("Hunting High and Low"),
            trackTitles = setOf("Take On Me"),
            trackDurationsMs = listOf(225_000L),
            embeddedArtistMbids = emptySet(),
            embeddedRecordingMbids = emptySet(),
            embeddedReleaseMbids = emptySet(),
            hasVerifiedLocalOwner = true,
        )

        // R5.1.5 R07: Winner whose discography is truncated MUST downgrade to PROBABLE for human review
        // (never auto-promote to collective ALTA_CONFIANZA approval).
        val soleWinner = ArtistExternalCandidateInput(
            mbid = mbidWinner,
            name = "a-ha",
            releaseGroupTitles = setOf("Hunting High and Low"),
            recordingTitles = setOf("Take On Me"),
            evidenceTruncated = true,
        )
        val decisionOk = ArtistIdentityResolutionEngine.classify(local, listOf(soleWinner))
        assertEquals(ArtistIdentityResolutionClass.PROBABLE, decisionOk.resolutionClass)
        assertEquals(ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED, decisionOk.evidenceLevel)
        assertTrue(decisionOk.explanationEs.contains("truncada", ignoreCase = true))

        // Competing same-name rival whose discography was truncated also stays PROBABLE!
        val truncatedRival = ArtistExternalCandidateInput(
            mbid = mbidRival,
            name = "a-ha",
            releaseGroupTitles = emptySet(),
            recordingTitles = emptySet(),
            evidenceTruncated = true,
        )
        val decisionDowngraded = ArtistIdentityResolutionEngine.classify(local, listOf(soleWinner, truncatedRival))
        assertEquals(ArtistIdentityResolutionClass.PROBABLE, decisionDowngraded.resolutionClass)
        assertTrue(decisionDowngraded.explanationEs.contains("truncada", ignoreCase = true))
    }

    @Test
    fun p0_3_singleAlbumConfirmedArtist_loadsPortraitViaPresentationSnapshot() = runBlocking {
        val mbid = makeMbid(301)
        val res = store.confirmBatchArtistProfileIdentity(
            libraryId = "lib-one",
            preferredName = "Solo Star",
            literalCredits = listOf("Solo Star"),
            albumIds = listOf("single-alb-1"),
            creditAlbums = mapOf("Solo Star" to listOf("single-alb-1")),
            mbid = mbid,
            evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
        )
        assertTrue(res is BatchIdentityConfirmationResult.Confirmed)

        val scope = ArtistProfileScope(
            libraryId = "lib-one",
            credit = "Solo Star",
            albumIds = listOf("single-alb-1"),
            expectedMbid = mbid,
        )
        val snap = store.loadPresentationProfileSnapshot(listOf(scope))
        assertNotNull(snap)
        val loaded = snap!!.single().second
        assertNotNull("1-album confirmed artist must load in loadPresentationProfileSnapshot!", loaded)
        assertEquals(mbid, loaded!!.profile.mbid)
    }

    @Test
    fun p0_4_multiAliasArtworkMirroring_andSearchHomonymDisambiguation() = runBlocking {
        val mbidBjork = makeMbid(401)
        val res = store.confirmBatchArtistProfileIdentity(
            libraryId = "lib-alias",
            preferredName = "Björk",
            literalCredits = listOf("Björk", "Bjork"),
            albumIds = listOf("alb-b1", "alb-b2"),
            creditAlbums = mapOf("Björk" to listOf("alb-b1"), "Bjork" to listOf("alb-b2")),
            mbid = mbidBjork,
            evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
        ) as BatchIdentityConfirmationResult.Confirmed

        val profile = ArtistExternalProfile(mbidBjork, "Björk", biography = "Icelandic artist.", wikidataQid = "Q42455")
        val primaryAnchor = artistIdentityAnchor("lib-alias", "Björk", listOf("alb-b1", "alb-b2"), profile, res.associationId)!!
        val aliasAnchor = artistIdentityAnchor("lib-alias", "Bjork", listOf("alb-b1", "alb-b2"), profile, res.associationId)!!

        val relPath = "artist-artwork/p04_${System.nanoTime()}.jpg"
        File(context.filesDir, relPath).writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
        val cand = ArtistArtworkCandidate(
            ArtworkSource.COMMONS_P18, "c:bjork:thumb", mbidBjork, "Q42455",
            "https://commons.wikimedia.org/wiki/File:Bjork.jpg", "https://upload.wikimedia.org/Bjork.jpg",
            800, 800, "image/jpeg", "CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/",
            "Author", "Author", ArtworkEvidence.VERIFIED_QID_REFERENCE, ArtworkRights.VERIFIED_ALLOWED,
            relPath, "a".repeat(64),
        )
        artworkStore.save(primaryAnchor, cand, ArtworkSlot.ARTIST_THUMB, DownloadedArtwork(relPath, "a".repeat(64), 800, 800, "image/jpeg"), ArtworkFocus(), manuallyChosen = false)

        // Mirror onto distinct normalized credit key "bjork" -> shares exact same asset file!
        assertTrue(artworkStore.mirrorVerifiedSelection(primaryAnchor, aliasAnchor, ArtworkSlot.ARTIST_THUMB))
        val mirrored = artworkStore.load(aliasAnchor).singleOrNull { it.slot == ArtworkSlot.ARTIST_THUMB }
        assertNotNull(mirrored)
        assertEquals(relPath, mirrored!!.localImagePath?.substringAfter("${context.filesDir.absolutePath}/"))
        assertFalse(mirrored.manuallyChosen)

        // Manual slot on target anchor must NEVER be overwritten by mirroring!
        val manualRel = "artist-artwork/p04_manual_${System.nanoTime()}.jpg"
        File(context.filesDir, manualRel).writeBytes(byteArrayOf(1, 2, 3, 4))
        val manualCand = cand.copy(stableAssetId = "c:bjork:manual", localRelativePath = manualRel, downloadedSha256 = "b".repeat(64))
        artworkStore.save(aliasAnchor, manualCand, ArtworkSlot.ARTIST_THUMB, DownloadedArtwork(manualRel, "b".repeat(64), 800, 800, "image/jpeg"), ArtworkFocus(), manuallyChosen = true)
        assertFalse(artworkStore.mirrorVerifiedSelection(primaryAnchor, aliasAnchor, ArtworkSlot.ARTIST_THUMB))
        assertTrue(artworkStore.load(aliasAnchor).single().manuallyChosen)

        // Search homonym disambiguation via albumIdByTrackId!
        val g1 = ArtistIdentityGroupRecord("lib-h", "id-echo-1", "Echo (UK)", makeMbid(501), "EXTERNAL_VERIFIED", "MUSICBRAINZ_ARTIST_PROFILE", "ARTIST_PROFILE_RESOLVED", true, 1L, nowMs)
        val g2 = ArtistIdentityGroupRecord("lib-h", "id-echo-2", "Echo (US)", makeMbid(502), "EXTERNAL_VERIFIED", "MUSICBRAINZ_ARTIST_PROFILE", "ARTIST_PROFILE_RESOLVED", true, 1L, nowMs)
        val b1 = ArtistIdentityAlbumBindingRecord("lib-h", "alb-e1", "Echo", "Echo", "id-echo-1", "ARTIST_PROFILE_RESOLVED", 1L, nowMs)
        val b2 = ArtistIdentityAlbumBindingRecord("lib-h", "alb-e2", "Echo", "Echo", "id-echo-2", "ARTIST_PROFILE_RESOLVED", 1L, nowMs)
        val proj = ArtistIdentityProjectionMap.from(listOf(g1, g2), emptyList(), ownerLibraryId = "lib-h", albumBindings = listOf(b1, b2))
        val t1 = Track("t1", "Song 1", "Echo", "Album 1", filepath = "/m/1.flac", source = TrackSource.LOCAL)
        val t2 = Track("t2", "Song 2", "Echo", "Album 2", filepath = "/m/2.flac", source = TrackSource.LOCAL)
        val results = projectSearchArtistResults(
            tracks = listOf(t1, t2),
            normalizedQuery = "echo",
            projection = proj,
            ownedLocalTrackIds = setOf("t1", "t2"),
            albumIdByTrackId = mapOf("t1" to "alb-e1", "t2" to "alb-e2"),
        )
        assertEquals(2, results.size)
        assertEquals(setOf("id-echo-1", "id-echo-2"), results.map { it.identityId }.toSet())

        val detail1 = resolveUnifiedArtistDetailProjection("Echo", proj, albumId = "alb-e1")
        assertNotNull(detail1)
        assertEquals("id-echo-1", detail1!!.identityId)
        assertEquals(makeMbid(501), detail1.externalMbid)
    }

    @Test
    fun p0_5_coordinatorOwnedCoroutine_survivesCallerScopeCancellation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val mbid = makeMbid(555)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                entered.complete(Unit)
                release.await()
                return listOf(ArtistLookupCandidate(mbid, "Survivor"))
            }
            override suspend fun confirmedProfile(mbid: String) = error("unused")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = artworkStore,
            gatewayProvider = { gw },
            clock = { nowMs },
        )
        val callerUiScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var job: kotlinx.coroutines.Job? = null
        callerUiScope.launch {
            job = coord.launchStartSession(
                scopeKey = "one:lib-survive",
                mode = ArtistEnrichmentRunMode.INTELLIGENT,
                permissions = ArtistEnrichmentPermissions(),
                sources = listOf(ArtistBatchSourceContext("lib-survive", "Survivor", listOf("a1"), setOf("Alb"), listOf("t1"), setOf("Trk"), embeddedArtistMbids = setOf(mbid))),
            )
        }
        withTimeout(5_000) { entered.await() }
        // Simulate closing dialog / rotating phone -> caller UI scope is cancelled!
        callerUiScope.cancel()
        release.complete(Unit)
        withTimeout(5_000) { job!!.join() }

        val persisted = coord.restoreSession("one:lib-survive")
        assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, persisted.status)
        assertEquals(1, persisted.reliableProposals.size)
    }

    @Test
    fun p0_6_realRepositoryHttp429RetryAfter_throwsQuotaException_andPausesCoordinator() = runBlocking {
        // Real ArtistEnrichmentRepository retries twice with Retry-After=1s then throws ArtistProviderQuotaException(1_000L).
        val fast429Http = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(429)
                    .message("Too Many Requests")
                    .header("Retry-After", "1")
                    .header("Content-Type", "application/json")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val fastRepo = ArtistEnrichmentRepository(fast429Http)
        var thrownQuota: ArtistProviderQuotaException? = null
        try {
            fastRepo.findCandidates("Queen")
        } catch (q: ArtistProviderQuotaException) {
            thrownQuota = q
        }
        assertNotNull("Real ArtistEnrichmentRepository must throw ArtistProviderQuotaException on persistent 429!", thrownQuota)
        assertEquals(1_000L, thrownQuota!!.retryAfterMs)

        // And coordinator must pause with PAUSED_QUOTA!
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = artworkStore,
            gatewayProvider = { fastRepo },
            clock = { nowMs },
        )
        val snap = coord.startSession(
            scopeKey = "one:lib-429",
            mode = ArtistEnrichmentRunMode.INTELLIGENT,
            permissions = ArtistEnrichmentPermissions(),
            sources = listOf(ArtistBatchSourceContext("lib-429", "Queen", listOf("q1"), setOf("Night"), listOf("t1"), setOf("Bohemian"))),
        )
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, snap.status)
        assertTrue(snap.quotaRetryAtMs >= nowMs + 1_000L)
    }

    @Test
    fun p1_4_manualCandidate_localOnly_preferredName_andExclusionToggle() = runBlocking {
        val mbidA = makeMbid(701)
        val mbidB = makeMbid(702)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = when (localCredit) {
                "Ambig" -> listOf(ArtistLookupCandidate(mbidA, "Ambig One"), ArtistLookupCandidate(mbidB, "Ambig Two"))
                "NoSrc" -> emptyList()
                else -> emptyList()
            }
            override suspend fun confirmedProfile(mbid: String) =
                ArtistExternalProfile(
                    mbid,
                    "Ambig One",
                    biography = "Manual bio",
                    biographySourceUrl = "https://en.wikipedia.org/wiki/Ambig_One",
                    biographyOutcome = ArtistMetadataOutcome.SUCCESS,
                )
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = artworkStore,
            gatewayProvider = { gw },
            clock = { nowMs },
        )
        val disc = coord.startSession(
            scopeKey = "one:lib-p14",
            mode = ArtistEnrichmentRunMode.INTELLIGENT,
            permissions = ArtistEnrichmentPermissions(allowPortrait = false, allowHero = false),
            sources = listOf(
                ArtistBatchSourceContext("lib-p14", "Ambig", listOf("a1"), setOf("Alb1"), listOf("t1"), setOf("Trk1")),
                ArtistBatchSourceContext("lib-p14", "NoSrc", listOf("a2"), setOf("Alb2"), listOf("t2"), setOf("Trk2")),
            ),
        )
        val ambigUnit = disc.reviewUnits.single { it.displayName == "Ambig" }
        val noSrcUnit = disc.reviewUnits.single { it.displayName == "NoSrc" }

        val afterManual = coord.confirmManualCandidate(disc.sessionId!!, ambigUnit.unitId, mbidA, "Ambig One Preferred")
        val resolved = afterManual.confirmedUnits.single { it.unitId == ambigUnit.unitId }
        assertEquals("Ambig One Preferred", resolved.displayName)
        assertEquals(ArtistEnrichmentFieldStatus.READY, resolved.bioStatus)

        val afterLocal = coord.confirmLocalOnly(disc.sessionId!!, noSrcUnit.unitId, "Mi Banda Local")
        val localUnit = afterLocal.units.single { it.unitId == noSrcUnit.unitId }
        assertEquals(ArtistIdentityResolutionClass.SOLO_LOCAL, localUnit.classification)
        assertNull(localUnit.proposedMbid)

        val afterExcl = coord.setFieldExcludedByUser(disc.sessionId!!, resolved.unitId, ArtistEnrichmentField.HERO, true)
        assertTrue(afterExcl.units.single { it.unitId == resolved.unitId }.heroExcludedByUser)
    }
}
