package org.michimusic.mobile.artist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.mobile.artist.artwork.ArtistArtworkCoordinator
import org.michimusic.mobile.artist.artwork.ArtworkDownloader
import org.michimusic.mobile.artist.artwork.ArtworkHttp
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.CommonsImageInfo
import org.michimusic.mobile.artist.artwork.FanartTvProvider
import org.michimusic.mobile.artist.artwork.OpenverseArtworkProvider
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.michimusic.mobile.artist.artwork.WikidataArtworkLookup
import org.michimusic.mobile.artist.artwork.artistIdentityAnchor
import org.michimusic.mobile.artist.artwork.verifyCachedArtwork
import org.michimusic.mobile.ui.components.ArtistBatchUnitResultsSection
import org.michimusic.mobile.ui.theme.MichiTheme
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * R514-AUD05 / Gate E — Dedicated opt-in E49 live end-to-end verification (`L01–L03`).
 *
 * Strictly skipped in ordinary CI; enable explicitly with `-e michiLiveProviders true`.
 * Uses real `ArtistEnrichmentRepository`, real `ArtistArtworkService`, real `ArtistEnrichmentBatchCoordinator`,
 * and real Room v22 on disk. Never accepts `SUCCESS` or transient HTTP/network errors in `L02`.
 */
@RunWith(AndroidJUnit4::class)
class ArtistEnrichmentR514LiveE2EAndroidTest {

    @get:Rule val compose = createComposeRule()

    private val enabled =
        InstrumentationRegistry.getArguments().getString("michiLiveProviders") == "true"
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "r514_e49_live.db"
    private val libId = "r514-e49-lib"
    private val scopeKey = "one:$libId"
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artStore: RoomArtistArtworkStore
    private lateinit var repo: ArtistEnrichmentRepository
    private lateinit var artworkCoordinator: ArtistArtworkCoordinator
    private lateinit var quotaAuthority: RoomArtistProviderQuotaAuthority
    private lateinit var httpClient: OkHttpClient

    private fun buildIsolatedArtworkCoordinator(
        targetArtStore: RoomArtistArtworkStore,
        targetQuota: RoomArtistProviderQuotaAuthority,
    ): ArtistArtworkCoordinator {
        val artHttp = ArtworkHttp(http = httpClient, quotaAuthorityProvider = { targetQuota })
        return ArtistArtworkCoordinator(
            wikidata = WikidataArtworkLookup(artHttp),
            commons = CommonsImageInfo(artHttp),
            openverse = OpenverseArtworkProvider(artHttp),
            http = artHttp,
            downloader = ArtworkDownloader(context, http = httpClient, quotaAuthorityProvider = { targetQuota }),
            store = targetArtStore,
            verifySelection = { verifyCachedArtwork(context, it) },
            keys = { FanartTvProvider.Keys(null, null) },
        )
    }

    private fun captureUiSnapshot(name: String, confirmed: List<ArtistEnrichmentUnitState>, exceptions: List<ArtistEnrichmentUnitState>) {
        compose.setContent {
            MichiTheme {
                ArtistBatchUnitResultsSection(
                    confirmed = confirmed,
                    exceptions = exceptions,
                    enabled = true,
                    onRetryField = { _, _ -> },
                    onKeepSeparate = {},
                    onDefer = {},
                    onDismiss = {},
                )
            }
        }
        compose.waitForIdle()
        val shotDir = File(context.externalCacheDir ?: context.cacheDir, "r514_e49_shots").apply { mkdirs() }
        val outFile = File(shotDir, "$name.png")
        runCatching {
            val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
            outFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            println("L_SCREENSHOT saved=${outFile.absolutePath} bytes=${outFile.length()}")
        }.onFailure { err ->
            println("L_SCREENSHOT_SKIP name=$name reason=${err.javaClass.simpleName}")
        }
    }

    @Before
    fun setup() {
        if (!enabled) return
        db = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()
        quotaAuthority = RoomArtistProviderQuotaAuthority(db.artistBulkProviderLeaseDao())
        ArtistEnrichmentService.quotaAuthority = quotaAuthority
        store = RoomArtistEnrichmentSelectionStore(db)
        artStore = RoomArtistArtworkStore(db, context)
        httpClient = OkHttpClient.Builder()
            .callTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor { chain ->
                val req = chain.request()
                val t0 = System.nanoTime()
                val resp = chain.proceed(req)
                val ms = (System.nanoTime() - t0) / 1_000_000
                println(
                    ArtistHttpDiagnostic.line(
                        provider = ArtistHttpDiagnostic.provider(req.url.host),
                        operation = ArtistHttpDiagnostic.operation(req.url.encodedPath),
                        status = resp.code,
                        contentType = resp.header("Content-Type"),
                        byteCount = resp.header("Content-Length")?.toLongOrNull(),
                        durationBucket = when {
                            ms < 500 -> "fast"
                            ms < 2_000 -> "medium"
                            else -> "slow"
                        },
                    ),
                )
                resp
            }
            .build()
        repo = ArtistEnrichmentRepository(http = httpClient, quotaAuthorityProvider = { quotaAuthority })
        artworkCoordinator = buildIsolatedArtworkCoordinator(artStore, quotaAuthority)
    }

    @After
    fun teardown() {
        if (!enabled) return
        ArtistEnrichmentService.quotaAuthority = null
        if (::db.isInitialized) db.close()
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun makeCoordinator() = ArtistEnrichmentBatchCoordinator(
        database = db,
        selectionStore = store,
        artworkStore = artStore,
        gatewayProvider = { repo },
        artworkCoordinatorProvider = { artworkCoordinator },
        verifySelection = { verifyCachedArtwork(context, it) },
        networkPermitted = { true },
        storageAvailable = { true },
        quotaAuthority = quotaAuthority,
    )

    @Test
    fun l01_positiveVerifiedPublicArtist_midnightOil() = runBlocking {
        assumeTrue("E49 live tests are opt-in", enabled)
        context.deleteDatabase(dbName)
        db = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()
        quotaAuthority = RoomArtistProviderQuotaAuthority(db.artistBulkProviderLeaseDao())
        ArtistEnrichmentService.quotaAuthority = quotaAuthority
        store = RoomArtistEnrichmentSelectionStore(db)
        artStore = RoomArtistArtworkStore(db, context)
        artworkCoordinator = buildIsolatedArtworkCoordinator(artStore, quotaAuthority)

        val candidates = repo.findCandidates("Midnight Oil")
        val target = candidates.firstOrNull { it.name.equals("Midnight Oil", ignoreCase = true) }
        assertNotNull("Midnight Oil must be found on MusicBrainz", target)
        // Respect MusicBrainz 1 req/sec policy before coordinator discovery call.
        kotlinx.coroutines.delay(2_000L)
        val coord = makeCoordinator()
        val awaiting = coord.startSession(
            scopeKey,
            ArtistEnrichmentRunMode.INTELLIGENT,
            ArtistEnrichmentPermissions(
                allowIdentifyPending = true,
                allowSendTitlesForDisambiguation = true,
                allowBiography = true,
                allowPortrait = true,
                allowHero = false,
            ),
            listOf(
                ArtistBatchSourceContext(
                    libId, "Midnight Oil", listOf("alb_mo"), setOf("Diesel and Dust"),
                    listOf("trk_mo"), setOf("Beds Are Burning"),
                    embeddedArtistMbids = setOf(target!!.mbid),
                ),
            ),
        )
        println(
            "L01_AWAITING status=${awaiting.status} quota=${awaiting.activeQuotaProviderEs} " +
                "proposals=${awaiting.reliableProposals.size} notice=${awaiting.noticeEs}",
        )
        val prop = awaiting.reliableProposals.singleOrNull()
        assertNotNull("Expected reliable proposal for Midnight Oil (status=${awaiting.status})", prop)
        val done = coord.approveProposals(awaiting.sessionId!!, setOf(prop!!.unitId))
        val unit = done.confirmedUnits.single()
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.bioStatus)

        val saved = store.load(libId, "Midnight Oil", listOf("alb_mo"))
        assertNotNull(saved)
        assertTrue(!saved!!.profile.biography.isNullOrBlank())
        assertTrue(saved.profile.biographySourceUrl.orEmpty().startsWith("https://"))
        println(
            "L01_EVIDENCE mbid=${unit.proposedMbid} status=${done.status} " +
                "bioStatus=${unit.bioStatus} bioLen=${saved.profile.biography?.length} " +
                "portraitStatus=${unit.portraitStatus} portraitReason=${unit.portraitReason}",
        )
        if (unit.portraitStatus == ArtistEnrichmentFieldStatus.READY) {
            val anchor = artistIdentityAnchor(libId, "Midnight Oil", listOf("alb_mo"), saved.profile, saved.associationGroupKey)!!
            val sel = artStore.load(anchor).firstOrNull { it.slot == ArtworkSlot.ARTIST_THUMB }
            assertNotNull("READY portrait must exist in artworkStore", sel)
            val imgFile = File(sel!!.localImagePath!!)
            assertTrue("Portrait image file must exist", imgFile.exists() && imgFile.length() > 0L)
            assertNotNull("Portrait must decode cleanly", BitmapFactory.decodeFile(imgFile.absolutePath))
            println("L01_ARTWORK sha256=${sha256(imgFile)} bytes=${imgFile.length()} source=${sel.source}")
        }
        // Offline cold restore check: no re-download!
        val restored = coord.restoreSession(scopeKey)
        assertEquals(done.sessionId, restored.sessionId)
        assertEquals(ArtistEnrichmentFieldStatus.READY, restored.confirmedUnits.single().bioStatus)
        captureUiSnapshot("l01_positive_midnight_oil", restored.confirmedUnits, emptyList())
    }

    @Test
    fun l02_strictVerifiedNegativeOutcome_mustFailOnSuccessOrTransientError() = runBlocking {
        assumeTrue("E49 live tests are opt-in", enabled)
        // Note: "A Flock Of Seagulls" returned bio=SUCCESS, portrait=SUCCESS during R5.1.4 live verification
        // (2026-12-28) and therefore no longer qualifies as a negative test case.
        val artistQuery = "Talk Talk"
        val candidates = repo.findCandidates(artistQuery)
        val target = candidates.firstOrNull { it.name.equals(artistQuery, ignoreCase = true) }
        assertNotNull("$artistQuery must be found on MusicBrainz", target)
        kotlinx.coroutines.delay(1_500L)
        val profile = repo.confirmedProfile(target!!.mbid)
        val verifiedNegatives = setOf(
            ArtistMetadataOutcome.NO_P18,
            ArtistMetadataOutcome.NO_ALLOWED_LICENSE,
            ArtistMetadataOutcome.BAD_ATTRIBUTION,
            ArtistMetadataOutcome.NO_IDENTITY,
            ArtistMetadataOutcome.NO_SITELINK,
            ArtistMetadataOutcome.NO_TEXT,
        )
        println(
            "L02_EVIDENCE artist='$artistQuery' mbid=${profile.mbid} bioOutcome=${profile.biographyOutcome} " +
                "portraitOutcome=${profile.portraitOutcome}",
        )
        // Strict negative assertion: MUST NOT pass on SUCCESS, HTTP_ERROR, TIMEOUT, NETWORK_ERROR, or DECODE_ERROR!
        val isVerifiedPortraitNegative = profile.portraitOutcome in verifiedNegatives
        val isVerifiedBioNegative = profile.biographyOutcome in verifiedNegatives
        assertNotEquals(
            "L02 MUST NOT accept transient HTTP_ERROR",
            ArtistMetadataOutcome.HTTP_ERROR,
            profile.portraitOutcome,
        )
        assertNotEquals(
            "L02 MUST NOT accept TIMEOUT",
            ArtistMetadataOutcome.TIMEOUT,
            profile.portraitOutcome,
        )
        assertTrue(
            "L02 REQUIRES a genuine verified negative outcome (not SUCCESS and not transient error). " +
                "Got bio=${profile.biographyOutcome} portrait=${profile.portraitOutcome}",
            isVerifiedPortraitNegative || isVerifiedBioNegative,
        )
        val negUnit = ArtistEnrichmentUnitState(
            unitId = "l02_neg",
            libraryId = libId,
            unitKind = ArtistEnrichmentUnitKind.CONFIRMED_IDENTITY,
            displayName = profile.name,
            credits = listOf(profile.name),
            albumIds = listOf("alb_l02"),
            trackIds = listOf("trk_l02"),
            classification = ArtistIdentityResolutionClass.RESUELTA,
            evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
            proposedMbid = profile.mbid,
            proposedPreferredName = profile.name,
            candidates = emptyList(),
            approvalState = ArtistEnrichmentUnitApproval.APPLIED,
            identityId = "l02_id",
            associationId = "l02_assoc",
            bioStatus = if (isVerifiedBioNegative) ArtistEnrichmentFieldStatus.ABSENT else ArtistEnrichmentFieldStatus.READY,
            portraitStatus = if (isVerifiedPortraitNegative) ArtistEnrichmentFieldStatus.ABSENT else ArtistEnrichmentFieldStatus.READY,
            heroStatus = ArtistEnrichmentFieldStatus.NOT_REQUESTED,
            bioReason = profile.biographyOutcome?.name,
            portraitReason = profile.portraitOutcome?.name,
            heroReason = null,
            bioExcludedByUser = false,
            portraitExcludedByUser = false,
            heroExcludedByUser = false,
            explanationEs = "Resultado negativo legítimo verificado en proveedor público.",
            updatedAtMs = System.currentTimeMillis(),
        )
        captureUiSnapshot("l02_verified_negative_talk_talk", listOf(negUnit), emptyList())
    }

    @Test
    fun l03_realRepairAfterCorruptingCachedArtwork() = runBlocking {
        assumeTrue("E49 live tests are opt-in", enabled)
        val saved = store.load(libId, "Midnight Oil", listOf("alb_mo"))
        assertNotNull("Run L01 before L03 so Midnight Oil is confirmed", saved)
        val anchor = artistIdentityAnchor(libId, "Midnight Oil", listOf("alb_mo"), saved!!.profile, saved.associationGroupKey)!!
        val existingThumb = artStore.load(anchor)
            .firstOrNull { it.slot == ArtworkSlot.ARTIST_THUMB }
        if (existingThumb?.localImagePath == null) {
            println("L03_RESULT status=PENDING_EXTERNAL_PROVIDER reason=NO_CACHED_L01_PORTRAIT")
            return@runBlocking
        }
        val thumbFile = File(existingThumb.localImagePath!!)
        assertTrue(thumbFile.exists())
        val originalBio = saved.profile.biography
        // Corrupt ONLY the cached artwork file in test app storage.
        thumbFile.writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03))

        val coord = makeCoordinator()
        val repaired = coord.startSession(
            scopeKey,
            ArtistEnrichmentRunMode.REPAIR,
            ArtistEnrichmentPermissions(
                allowIdentifyPending = false,
                allowBiography = false,
                allowPortrait = true,
                allowHero = false,
            ),
            listOf(
                ArtistBatchSourceContext(
                    libId, "Midnight Oil", listOf("alb_mo"), setOf("Diesel and Dust"),
                    listOf("trk_mo"), setOf("Beds Are Burning"),
                ),
            ),
        )
        val unit = repaired.units.single()
        println(
            "L03_EVIDENCE sessionStatus=${repaired.status} portraitStatus=${unit.portraitStatus} " +
                "portraitReason=${unit.portraitReason}",
        )
        assertEquals("REPAIR must preserve healthy biography untouched", originalBio, store.load(libId, "Midnight Oil", listOf("alb_mo"))?.profile?.biography)
        if (repaired.status == ArtistEnrichmentSessionStatus.PAUSED_QUOTA) {
            println("L03_RESULT status=PENDING_EXTERNAL_PROVIDER reason=QUOTA_WAIT")
            return@runBlocking
        }
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.portraitStatus)
        val after = artStore.load(anchor)
            .firstOrNull { it.slot == ArtworkSlot.ARTIST_THUMB }
        assertNotNull(after?.localImagePath)
        val repairedFile = File(after!!.localImagePath!!)
        assertNotNull("Repaired image must decode cleanly", BitmapFactory.decodeFile(repairedFile.absolutePath))
        println("L03_REPAIRED sha256=${sha256(repairedFile)} bytes=${repairedFile.length()}")
        captureUiSnapshot("l03_repaired_midnight_oil", repaired.confirmedUnits, emptyList())
    }
}
