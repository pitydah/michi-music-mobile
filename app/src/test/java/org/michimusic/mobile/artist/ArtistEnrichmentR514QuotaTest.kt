package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.mobile.artist.artwork.ArtistArtworkCandidate
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtworkEvidence
import org.michimusic.mobile.artist.artwork.ArtworkFocus
import org.michimusic.mobile.artist.artwork.ArtworkHttpException
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkProviderOutcome
import org.michimusic.mobile.artist.artwork.ArtworkProviderStatus
import org.michimusic.mobile.artist.artwork.ArtworkResolutionReport
import org.michimusic.mobile.artist.artwork.ArtworkRights
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.ArtworkSource
import org.michimusic.mobile.artist.artwork.DownloadedArtwork
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger

/**
 * R5.1.4 Gate A — AUD01 durable per-provider quota authority, scheduler,
 * retry-after parsing, clock-regression guard, and honest session status (`Q01–Q14`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentR514QuotaTest {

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
        dbName = "r514-quota-${System.nanoTime()}.db"
        artworkDir = File(context.filesDir, "artist-artwork").apply { mkdirs() }
        db = openDb()
        store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        artworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
    }

    @After
    fun teardown() {
        ArtistEnrichmentService.quotaAuthority = null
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

    private fun authority(targetDb: ArtistEnrichmentCacheDatabase = db) =
        RoomArtistProviderQuotaAuthority(targetDb.artistBulkProviderLeaseDao(), clock = { nowMs })

    private fun mbid(seed: Int): String = "%08x-0000-4000-8000-%012x".format(seed, seed)

    private fun makeArtworkRunner(
        onResolve: (Set<ArtworkSlot>) -> ArtworkResolutionReport?,
    ) = ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
        validate()
        onResolve(requested) ?: ArtworkResolutionReport(
            status = ArtworkLoadStatus.READY,
            outcomes = emptyList(),
            selectedAssets = emptyMap(),
            selections = emptyMap(),
        )
    }

    private suspend fun saveDummyArtwork(
        anchor: org.michimusic.mobile.artist.artwork.ArtistIdentityAnchor,
        slot: ArtworkSlot,
    ): ArtistArtworkSelection {
        val file = File(artworkDir, "r514_${anchor.confirmedMbid}_${slot.name}.png").apply {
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
        return artworkStore.save(
            anchor, cand, slot,
            DownloadedArtwork(rel, hash, 1000, 1000, "image/png"),
            ArtworkFocus(), manuallyChosen = false,
        )
    }

    private fun seedConfirmedArtist(libId: String, credit: String, artistMbid: String, qid: String? = "Q123", bio: String? = null) = runBlocking {
        store.confirmBatchArtistProfileIdentity(
            libraryId = libId,
            preferredName = credit,
            literalCredits = listOf(credit),
            albumIds = listOf("a_$artistMbid"),
            creditAlbums = mapOf(credit to listOf("a_$artistMbid")),
            mbid = artistMbid,
            evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
        ).also { res ->
            if (res is BatchIdentityConfirmationResult.Confirmed && (bio != null || qid != null)) {
                store.refreshProfile(
                    libId,
                    credit.lowercase(),
                    res.associationId,
                    ArtistExternalProfile(
                        mbid = artistMbid,
                        name = credit,
                        biography = bio,
                        biographySourceUrl = if (bio != null) "https://es.wikipedia.org/wiki/Test" else null,
                        biographyOutcome = if (bio != null) ArtistMetadataOutcome.SUCCESS else null,
                        wikidataQid = qid,
                    ),
                )
            }
        }
    }

    @Test
    fun q01_discoveryInQuota_unifyRunsWithZeroNetworkCalls() = runBlocking {
        val quota = authority()
        quota.recordQuota(ArtistProviderQuotaScope.MusicBrainz, 60_000L)
        val calls = AtomicInteger(0)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                calls.incrementAndGet()
                return emptyList()
            }
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Unused")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, quotaAuthority = quota, clock = { nowMs },
        )
        val snap = coord.startSession(
            "one:lib-q01",
            ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-q01", "Bjork", listOf("a1"), setOf("Debut"), listOf("t1"), setOf("Human")),
                ArtistBatchSourceContext("lib-q01", "Björk", listOf("a2"), setOf("Post"), listOf("t2"), setOf("Army")),
            ),
        )
        assertEquals(0, calls.get())
        assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, snap.status)
        assertEquals(0, snap.reliableProposals.size)
        assertEquals(1, snap.localVariantProposals.size)
        val approved = coord.approveProposals(snap.sessionId!!, setOf(snap.localVariantProposals.single().unitId))
        assertEquals(0, calls.get())
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, approved.status)
    }

    @Test
    fun q02_wikipediaLimited_artworkContinuesIndependently() = runBlocking {
        val quota = authority()
        val id = mbid(2)
        seedConfirmedArtist("lib-q02", "Artist Q02", id, qid = "Q202")
        quota.recordQuota(ArtistProviderQuotaScope.Wikipedia, 60_000L)
        val bioCalls = AtomicInteger(0)
        val artCalls = AtomicInteger(0)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = emptyList<ArtistLookupCandidate>()
            override suspend fun confirmedProfile(mbid: String) = confirmedProfile(mbid, ArtistProfileFetchStages())
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages): ArtistExternalProfile {
                bioCalls.incrementAndGet()
                return ArtistExternalProfile(mbid, "Artist Q02", biography = "Bio", wikidataQid = "Q202")
            }
        }
        val runner = ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
            validate()
            artCalls.incrementAndGet()
            val saved = requested.associateWith { saveDummyArtwork(anchor, it) }
            ArtworkResolutionReport(ArtworkLoadStatus.READY, emptyList(), saved.mapValues { it.value.assetId }, saved)
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, artworkSlotRunnerProvider = { runner },
            quotaAuthority = quota, clock = { nowMs },
        )
        val snap = coord.startSession(
            "one:lib-q02",
            ArtistEnrichmentRunMode.DOWNLOAD,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = true, allowPortrait = true, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-q02", "Artist Q02", listOf("a_$id"), setOf("Alb"), listOf("t1"), setOf("Trk"))),
        )
        assertEquals(0, bioCalls.get())
        assertEquals(1, artCalls.get())
        val unit = snap.units.single()
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.portraitStatus)
        assertEquals("QUOTA_WAIT", unit.bioReason)
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, snap.status)
    }

    @Test
    fun q03_twoRoutesSharingMusicBrainzBudget_bothRespectSameBlock() = runBlocking {
        val quota = authority()
        ArtistEnrichmentService.quotaAuthority = quota
        val interceptorHits = AtomicInteger(0)
        val fakeClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                interceptorHits.incrementAndGet()
                val body = """{"error":"rate limit"}""".toResponseBody("application/json".toMediaType())
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(429)
                    .message("Too Many Requests")
                    .header("Retry-After", "90")
                    .header("Content-Type", "application/json")
                    .body(body)
                    .build()
            }
            .build()
        val repo = ArtistEnrichmentRepository(
            http = fakeClient,
            quotaAuthorityProvider = { quota },
            clock = { nowMs },
        )
        val thrown = runCatching { repo.findCandidates("Alpha") }.exceptionOrNull()
        assertTrue("Expected ArtistProviderQuotaException, got $thrown", thrown is ArtistProviderQuotaException)
        assertEquals(1, interceptorHits.get())
        assertTrue(quota.activeCooldownUntil(ArtistProviderQuotaScope.MusicBrainz) >= nowMs + 90_000L)
        assertEquals(0L, quota.activeCooldownUntil(ArtistProviderQuotaScope.Commons))

        // Second call via real repository must be blocked BEFORE hitting OkHttp interceptor!
        val secondThrown = runCatching { repo.findCandidates("Beta") }.exceptionOrNull()
        assertTrue(secondThrown is ArtistProviderQuotaException)
        assertEquals(1, interceptorHits.get())

        val calls = AtomicInteger(0)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                calls.incrementAndGet()
                return emptyList()
            }
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Unused")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, quotaAuthority = quota, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-q03a", ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-q03a", "Alpha", listOf("a1"), setOf("A"), listOf("t1"), setOf("T"))),
        )
        val s2 = coord.startSession(
            "one:lib-q03b", ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-q03b", "Beta", listOf("a2"), setOf("B"), listOf("t2"), setOf("U"))),
        )
        assertEquals(0, calls.get())
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, s1.status)
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, s2.status)
    }

    @Test
    fun q04_discoverySkippedByQuota_neverMarkedCompleted() = runBlocking {
        val quota = authority()
        quota.recordQuota(ArtistProviderQuotaScope.MusicBrainz, 45_000L)
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            quotaAuthority = quota, clock = { nowMs },
        )
        val snap = coord.startSession(
            "one:lib-q04", ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-q04", "New Artist", listOf("a1"), setOf("X"), listOf("t1"), setOf("Y"))),
        )
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, snap.status)
        assertEquals(1, snap.deferredTasksCount)
        assertTrue(snap.quotaRetryAtMs >= nowMs + 45_000L)
        assertEquals("MusicBrainz", snap.activeQuotaProviderEs)
    }

    @Test
    fun q05_q12_partialDeferredWork_resumesOnlyPendingAfterExpiry() = runBlocking {
        val quota = authority()
        val idA = mbid(51)
        val idB = mbid(52)
        seedConfirmedArtist("lib-q05", "Artist A", idA, qid = "Q51")
        seedConfirmedArtist("lib-q05", "Artist B", idB, qid = "Q52")
        val artCalls = mutableMapOf<String, Int>()
        var failCommons = true
        val runner = ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
            validate()
            artCalls[anchor.confirmedMbid] = (artCalls[anchor.confirmedMbid] ?: 0) + 1
            if (anchor.confirmedMbid == idA && failCommons) {
                return@ArtistBatchSlotArtworkRunner ArtworkResolutionReport(
                    status = ArtworkLoadStatus.PARTIAL,
                    outcomes = listOf(ArtworkProviderOutcome(ArtworkSource.COMMONS_P18, ArtworkProviderStatus.FAILURE, "HTTP_429")),
                    selectedAssets = emptyMap(),
                    selections = emptyMap(),
                )
            }
            val saved = requested.associateWith { saveDummyArtwork(anchor, it) }
            ArtworkResolutionReport(ArtworkLoadStatus.READY, emptyList(), saved.mapValues { it.value.assetId }, saved)
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            artworkSlotRunnerProvider = { runner }, quotaAuthority = quota, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-q05", ArtistEnrichmentRunMode.DOWNLOAD,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = true, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-q05", "Artist A", listOf("a_$idA"), setOf("A"), listOf("t1"), setOf("T1")),
                ArtistBatchSourceContext("lib-q05", "Artist B", listOf("a_$idB"), setOf("B"), listOf("t2"), setOf("T2")),
            ),
        )
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, s1.status)
        assertEquals(1, artCalls[idA])
        assertEquals(1, artCalls[idB])
        assertEquals(ArtistEnrichmentFieldStatus.READY, s1.units.first { it.proposedMbid == idB }.portraitStatus)
        assertEquals("QUOTA_WAIT", s1.units.first { it.proposedMbid == idA }.portraitReason)

        // Advance past quota window; resume runs ONLY Artist A (not Artist B!).
        failCommons = false
        nowMs += 20_000L
        val s2 = coord.resumeSession(s1.sessionId!!)
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, s2.status)
        assertEquals(2, artCalls[idA])
        assertEquals(1, artCalls[idB])
        assertEquals(0, s2.deferredTasksCount)
    }

    @Test
    fun q06_q11_newInstanceAfterProcessDeath_zeroPrematureCallsAndRepeatedResumeSafe() = runBlocking {
        val quota1 = authority()
        val calls = AtomicInteger(0)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                calls.incrementAndGet()
                throw ArtistProviderQuotaException(60_000L, providerScopeKey = ArtistProviderQuotaScope.MusicBrainz.key)
            }
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Unused")
        }
        val coord1 = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, quotaAuthority = quota1, clock = { nowMs },
        )
        val s1 = coord1.startSession(
            "one:lib-q06", ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-q06", "Solo", listOf("a1"), setOf("Alb"), listOf("t1"), setOf("Trk"))),
        )
        assertEquals(1, calls.get())
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, s1.status)
        db.close()

        // Simulate cold restart with fresh DB instance & coordinator.
        val db2 = openDb()
        try {
            val quota2 = authority(db2)
            val store2 = RoomArtistEnrichmentSelectionStore(db2, clock = { nowMs })
            val art2 = RoomArtistArtworkStore(db2, context, clock = { nowMs })
            val coord2 = ArtistEnrichmentBatchCoordinator(
                database = db2, selectionStore = store2, artworkStore = art2,
                gatewayProvider = { gw }, quotaAuthority = quota2, clock = { nowMs },
            )
            val restored = coord2.restoreSession("one:lib-q06")
            assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, restored.status)
            assertEquals(1, restored.deferredTasksCount)
            // Repeat manual resumes before deadline -> 0 extra calls!
            nowMs += 5_000L
            coord2.resumeSession(restored.sessionId!!)
            coord2.resumeSession(restored.sessionId!!)
            assertEquals(1, calls.get())
        } finally {
            db2.close()
            db = openDb()
            store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
            artworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
        }
    }

    @Test
    fun q07_parseRetryAfter_seconds_httpDate_invalid_overflow_andClockRegressionGuard() = runBlocking {
        val base = 1_760_000_000_000L
        assertEquals(45_000L, parseDurableRetryAfterMs("45", base))
        assertEquals(MAX_DURABLE_QUOTA_WINDOW_MS, parseDurableRetryAfterMs("999999999999", base))
        assertEquals(DEFAULT_QUOTA_FALLBACK_MS, parseDurableRetryAfterMs("not-a-date", base))
        assertEquals(DEFAULT_QUOTA_FALLBACK_MS, parseDurableRetryAfterMs("-5", base))
        assertEquals(DEFAULT_QUOTA_FALLBACK_MS, parseDurableRetryAfterMs("", base))

        val futureDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(base + 30_000L), ZoneOffset.UTC),
        )
        assertEquals(30_000L, parseDurableRetryAfterMs(futureDate, base))

        val rfc850Date = DateTimeFormatter.ofPattern("EEEE, dd-MMM-yy HH:mm:ss 'GMT'", java.util.Locale.US).format(
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(base + 25_000L), ZoneOffset.UTC),
        )
        assertEquals(25_000L, parseDurableRetryAfterMs(rfc850Date, base))

        val asctimeDate = DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss yyyy", java.util.Locale.US).format(
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(base + 35_000L), ZoneOffset.UTC),
        )
        assertEquals(35_000L, parseDurableRetryAfterMs(asctimeDate, base))

        val pastDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(base - 30_000L), ZoneOffset.UTC),
        )
        assertEquals(DEFAULT_QUOTA_FALLBACK_MS, parseDurableRetryAfterMs(pastDate, base))

        // Backward wall-clock jump must NOT bypass remaining cooldown!
        val quota = authority()
        nowMs = base
        quota.recordQuota(ArtistProviderQuotaScope.Openverse, 60_000L)
        nowMs = base - 120_000L
        val guarded = quota.activeCooldownUntil(ArtistProviderQuotaScope.Openverse)
        assertTrue(guarded > nowMs)
        assertEquals(nowMs + 60_000L, guarded)

        // Verify real ArtworkHttp 503 + RFC 9110 HTTP-date Retry-After writes to RoomArtistProviderQuotaAuthority
        // and blocks a second ArtworkHttp request on the same Commons host without hitting the interceptor again!
        nowMs = base
        val commonsHits = AtomicInteger(0)
        val commonsDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(base + 40_000L), ZoneOffset.UTC),
        )
        val commonsClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                commonsHits.incrementAndGet()
                val body = """{}""".toResponseBody("application/json".toMediaType())
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .header("Retry-After", commonsDate)
                    .header("Content-Type", "application/json")
                    .body(body)
                    .build()
            }
            .build()
        val artHttp = org.michimusic.mobile.artist.artwork.ArtworkHttp(
            http = commonsClient,
            quotaAuthorityProvider = { quota },
            clock = { nowMs },
        )
        val artErr1 = runCatching {
            artHttp.readJson(
                url = "https://commons.wikimedia.org/w/api.php?action=query&format=json",
                allowedHosts = setOf("commons.wikimedia.org"),
            )
        }.exceptionOrNull()
        assertTrue("Expected ArtworkHttpException 503, got $artErr1", artErr1 is ArtworkHttpException && artErr1.status == 503)
        assertEquals(1, commonsHits.get())
        assertTrue(quota.activeCooldownUntil(ArtistProviderQuotaScope.Commons) >= base + 40_000L)

        // Second Commons call blocked BEFORE hitting interceptor; MusicBrainz remains unaffected.
        val artErr2 = runCatching {
            artHttp.readJson(
                url = "https://commons.wikimedia.org/w/api.php?action=query&format=json",
                allowedHosts = setOf("commons.wikimedia.org"),
            )
        }.exceptionOrNull()
        assertTrue(artErr2 is ArtworkHttpException)
        assertEquals(1, commonsHits.get())
        assertEquals(0L, quota.activeCooldownUntil(ArtistProviderQuotaScope.MusicBrainz))
    }

    @Test
    fun q08_concurrentRecordQuota_keepsMonotonicMaximum() = runBlocking {
        val quota = authority()
        coroutineScope {
            val d1 = async { quota.recordQuota(ArtistProviderQuotaScope.Commons, 20_000L) }
            val d2 = async { quota.recordQuota(ArtistProviderQuotaScope.Commons, 120_000L) }
            val d3 = async { quota.recordQuota(ArtistProviderQuotaScope.Commons, 5_000L) }
            d1.await(); d2.await(); d3.await()
        }
        assertEquals(nowMs + 120_000L, quota.activeCooldownUntil(ArtistProviderQuotaScope.Commons))
    }

    @Test
    fun q09_quotaExpiresButConsentExpiredOrRootChanged_doesNotCallNetwork() = runBlocking {
        val quota = authority()
        val calls = AtomicInteger(0)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                calls.incrementAndGet()
                throw ArtistProviderQuotaException(5_000L)
            }
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Unused")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, quotaAuthority = quota, clock = { nowMs }, consentTtlMs = 10_000L,
        )
        val s1 = coord.startSession(
            "one:lib-q09", ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-q09", "X", listOf("a1"), setOf("A"), listOf("t1"), setOf("T"))),
        )
        assertEquals(1, calls.get())
        // Both quota (5s) and consent (10s) expire!
        nowMs += 15_000L
        val resumed = coord.resumeSession(s1.sessionId!!, renewConsentIfExpired = false)
        assertTrue(resumed.requiresConsentRenewal)
        assertEquals(1, calls.get())
    }

    @Test
    fun q10_healthyProfileRefreshHitsQuota_preservesPriorBio() = runBlocking {
        val quota = authority()
        val id = mbid(10)
        seedConfirmedArtist("lib-q10", "Artist Q10", id, qid = "Q100", bio = "Healthy original biography")
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = emptyList<ArtistLookupCandidate>()
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Artist Q10", wikidataQid = "Q100")
            override suspend fun refreshProfile(mbid: String, stages: ArtistProfileFetchStages): ArtistExternalProfile {
                throw ArtistProviderQuotaException(60_000L, providerScopeKey = ArtistProviderQuotaScope.Wikipedia.key)
            }
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, quotaAuthority = quota, clock = { nowMs },
        )
        val snap = coord.startSession(
            "one:lib-q10", ArtistEnrichmentRunMode.UPDATE,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = true, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-q10", "Artist Q10", listOf("a_$id"), setOf("A"), listOf("t1"), setOf("T"))),
        )
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, snap.status)
        val persisted = store.load("lib-q10", "Artist Q10", listOf("a_$id"))
        assertEquals("Healthy original biography", persisted?.profile?.biography)
    }

    @Test
    fun q13_q14_retryFieldAndSnapshotFieldsReflectDurableQuotaAndKeepLocalEnabled() = runBlocking {
        val quota = authority()
        val id = mbid(13)
        seedConfirmedArtist("lib-q13", "Artist Q13", id, qid = "Q130")
        quota.recordQuota(ArtistProviderQuotaScope.Wikipedia, 50_000L)
        val calls = AtomicInteger(0)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = emptyList<ArtistLookupCandidate>()
            override suspend fun confirmedProfile(mbid: String) = confirmedProfile(mbid, ArtistProfileFetchStages())
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages): ArtistExternalProfile {
                calls.incrementAndGet()
                return ArtistExternalProfile(mbid, "Artist Q13", biography = "New bio", wikidataQid = "Q130")
            }
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, quotaAuthority = quota, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-q13", ArtistEnrichmentRunMode.DOWNLOAD,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = true, allowPortrait = false, allowHero = false),
            listOf(ArtistBatchSourceContext("lib-q13", "Artist Q13", listOf("a_$id"), setOf("A"), listOf("t1"), setOf("T"))),
        )
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_QUOTA, s1.status)
        assertEquals("Wikipedia", s1.activeQuotaProviderEs)
        assertEquals(1, s1.deferredTasksCount)
        assertTrue(s1.quotaRetryAtMs >= nowMs + 50_000L)
        // Manual retryField respects the same durable authority.
        coord.retryField(s1.sessionId!!, s1.units.single().unitId, ArtistEnrichmentField.BIOGRAPHY)
        assertEquals(0, calls.get())
        // Unknown HTTPS host gets isolated key (never collapses unrelated providers).
        val customScope = ArtistProviderQuotaScope.forHost("cdn.example.org")
        assertEquals("r514:host:cdn.example.org", customScope.key)
        assertNotNull(ArtworkHttpException(429, 15_000L, providerHost = "cdn.example.org").providerScope)
    }
}
