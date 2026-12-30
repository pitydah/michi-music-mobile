package org.michimusic.mobile.ui.components

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.ArtistBatchSlotArtworkRunner
import org.michimusic.mobile.artist.ArtistCandidateDiscographyEvidence
import org.michimusic.mobile.artist.ArtistCandidateRecordingEvidence
import org.michimusic.mobile.artist.ArtistCandidateReleaseEvidence
import org.michimusic.mobile.artist.ArtistEnrichmentBatchCoordinator
import org.michimusic.mobile.artist.ArtistEnrichmentFieldStatus
import org.michimusic.mobile.artist.ArtistEnrichmentGateway
import org.michimusic.mobile.artist.ArtistEnrichmentSessionStatus
import org.michimusic.mobile.artist.ArtistExternalProfile
import org.michimusic.mobile.artist.ArtistLookupCandidate
import org.michimusic.mobile.artist.ArtistMetadataOutcome
import org.michimusic.mobile.artist.RoomArtistEnrichmentSelectionStore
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
import org.michimusic.mobile.library.ArtistContextEpoch
import org.michimusic.mobile.library.ArtistIdentityMemberships
import org.michimusic.mobile.library.ArtistScopedCollection
import org.michimusic.mobile.ui.theme.MichiTheme
import java.io.File

/**
 * R5.1 instrumented E2E UI test on real Android Room + real ArtistBatchCenterHost dialog.
 * Exercises Catalog A straight from the primary CTA button through collective approval,
 * persistence, and offline cold-restart restoration.
 */
@RunWith(AndroidJUnit4::class)
class ArtistEnrichmentR51UiE2EAndroidTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val libraryId = "r51-ui-e2e-${System.nanoTime()}"
    private val dbName = "r51-ui-e2e-${System.nanoTime()}.db"
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: UiTestArtworkStore
    private lateinit var dir: File
    private val mbidA = "000003e9-0000-4000-8000-0000000003e9"

    @Before
    fun setup() {
        dir = File(context.cacheDir, "r51-ui-${System.nanoTime()}").apply { mkdirs() }
        db = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()
        store = RoomArtistEnrichmentSelectionStore(db)
        artworkStore = UiTestArtworkStore(dir)
    }

    @After
    fun teardown() {
        ArtistEnrichmentBatchCoordinator.setTestingOverride(null)
        // Allow any in-flight restoreSession/IO read started by the Compose host to drain
        // before closing this test's isolated SQLite connection pool.
        Thread.sleep(500L)
        db.close()
        context.deleteDatabase(dbName)
        dir.deleteRecursively()
    }

    private fun track(id: String, title: String, artist: String, album: String) = Track(
        id = id, title = title, artist = artist, album = album,
        duration = 200_000L, trackNumber = 1, filepath = "/music/$id.flac",
        source = TrackSource.LOCAL,
    )

    @Test
    fun primaryCta_catalogA_collectiveApproval_toColdOfflineRestore() {
        val searchCalls = mutableListOf<String>()
        val profileCalls = mutableListOf<String>()
        val gateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                searchCalls += localCredit
                return listOf(ArtistLookupCandidate(mbidA, "a-ha", "Norwegian band", "Group", "Norway"))
            }
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int,
                preferredTrackTitles: Set<String>,
            ) = ArtistCandidateDiscographyEvidence(
                mbid,
                releaseGroups = listOf(
                    ArtistCandidateReleaseEvidence("11111111-1111-4111-8111-111111111111", "Hunting High and Low"),
                    ArtistCandidateReleaseEvidence("22222222-2222-4222-8222-222222222222", "Scoundrel Days"),
                    ArtistCandidateReleaseEvidence("33333333-3333-4333-8333-333333333333", "Stay on These Roads"),
                ),
                recordings = listOf(
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444441", "Take On Me"),
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444442", "The Sun Always Shines on T.V."),
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444443", "Cry Wolf"),
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444444", "Stay on These Roads"),
                ),
            )
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                profileCalls += mbid
                return ArtistExternalProfile(
                    mbid = mbid, name = "a-ha",
                    biography = "Norwegian synth-pop band formed in Oslo.",
                    biographySourceUrl = "https://en.wikipedia.org/wiki/A-ha",
                    biographyOutcome = ArtistMetadataOutcome.SUCCESS,
                    wikidataQid = "Q1001",
                )
            }
            override suspend fun refreshProfile(mbid: String) = confirmedProfile(mbid)
        }
        val artRunner = ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
            validate()
            val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
            for (slot in requested) {
                val f = File(dir, "${anchor.confirmedMbid}_${slot.name}.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
                val c = ArtistArtworkCandidate(
                    ArtworkSource.COMMONS_P18, "c:${anchor.confirmedMbid}:$slot", anchor.confirmedMbid, anchor.verifiedQid,
                    "https://commons.wikimedia.org/wiki/File:Aha.jpg", "https://upload.wikimedia.org/Aha.jpg",
                    1280, 720, "image/jpeg", "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/",
                    "Test", "Test", ArtworkEvidence.VERIFIED_QID_REFERENCE, ArtworkRights.VERIFIED_ALLOWED, f.name, "0".repeat(64),
                )
                saved[slot] = artworkStore.save(anchor, c, slot, DownloadedArtwork(f.name, "0".repeat(64), 1280, 720, "image/jpeg"), ArtworkFocus(), false)
            }
            ArtworkResolutionReport(ArtworkLoadStatus.READY, emptyList(), saved.mapValues { it.value.assetId }, saved)
        }
        val coordinator = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gateway }, artworkSlotRunnerProvider = { artRunner },
            verifySelection = { it }, networkPermitted = { true }, storageAvailable = { true },
        )
        ArtistEnrichmentBatchCoordinator.setTestingOverride(coordinator)

        val d1 = LocalAlbum(Album("D1", "Hunting High and Low", "a-ha", 1985, 2), listOf(track("A1", "Take On Me", "a-ha", "Hunting High and Low"), track("A2", "The Sun Always Shines on T.V.", "a-ha", "Hunting High and Low")))
        val d2 = LocalAlbum(Album("D2", "Scoundrel Days", "a-ha", 1986, 1), listOf(track("A3", "Cry Wolf", "a-ha", "Scoundrel Days")))
        val d3 = LocalAlbum(Album("D3", "Stay on These Roads", "A-ha", 1988, 1), listOf(track("A4", "Stay on These Roads", "A-ha", "Stay on These Roads")))
        val scoped = ArtistScopedCollection(
            ready = true, albums = listOf(d1, d2, d3),
            identityLibraryId = libraryId, scope = LibraryScope.One(libraryId),
        )
        val epoch = ArtistContextEpoch("root", 1, 1, 1)

        val openedReceipts = mutableListOf<String>()
        compose.setContent {
            MichiTheme {
                ArtistBatchCenterHost(
                    openRequestId = 1,
                    onOpenRequestConsumed = {},
                    scoped = scoped,
                    memberships = ArtistIdentityMemberships(true, emptyMap()),
                    epoch = epoch,
                    contextCurrent = { true },
                    selectionStore = store,
                    artworkStore = artworkStore,
                    libraryNames = mapOf(libraryId to "Mi biblioteca"),
                    revalidateDestination = { true },
                    onOpenArtist = { receipt ->
                        openedReceipts += receipt.credit
                        false // keep dialog open in isolated host test to verify UI15.b selection unchanged
                    },
                )
            }
        }

        // Wait for catalogue plan to become ready and tap primary CTA.
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_batch_primary_cta").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_batch_primary_cta").assertIsEnabled().performClick()

        // Wait for durable session to reach AWAITING_APPROVAL, then open Revisar tab!
        compose.waitUntil(10_000) {
            coordinator.state.value.status == ArtistEnrichmentSessionStatus.AWAITING_APPROVAL
        }
        compose.onNodeWithTag("artist_centre_tab_revisar").performClick()
        compose.waitForIdle()
        // R5.1.5 R02: Proposal MUST start unselected! Toggle it via row semantics (UI15.b).
        val proposal = coordinator.state.value.reliableProposals.single()
        assertTrue(compose.onAllNodesWithTag("artist_batch_approve_proposals").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_proposals_card"))
        compose.onNodeWithTag("artist_batch_proposals_card").assertExists()
        // Tap avatar button (sibling) -> P06 opens Comparator for unconfirmed multi-credit provisional
        // groups; tapping an individual avatar inside Comparator dispatches onOpenArtist without toggling
        // proposal selection (UI15.b).
        compose.onNodeWithTag("ae_proposal_avatar_${proposal.unitId}").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("ae_compare_screen").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("ae_compare_avatar_0").performClick()
        compose.waitForIdle()
        assertTrue("Comparator credit avatar tap must dispatch onOpenArtist", openedReceipts.isNotEmpty())
        compose.onNodeWithTag("ae_compare_back").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("ae_compare_screen").fetchSemanticsNodes().isEmpty()
        }
        assertTrue(
            "Avatar tap must NEVER toggle proposal selection (UI15.b)",
            compose.onAllNodesWithTag("artist_batch_approve_proposals").fetchSemanticsNodes().isEmpty(),
        )
        // Now toggle the sibling toggleable row area once -> fixed bottom CTA appears.
        compose.onNodeWithTag("ae_proposal_toggle_${proposal.unitId}").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_approve_proposals").assertIsEnabled().performClick()

        // Wait for completion and verify exact persisted state.
        compose.waitUntil(10_000) {
            coordinator.state.value.status == ArtistEnrichmentSessionStatus.COMPLETED &&
                coordinator.state.value.progress.fieldsReady == 3
        }
        val finalSnap = coordinator.state.value
        assertTrue(searchCalls.isNotEmpty())
        assertEquals(1, profileCalls.size)
        assertEquals(1, finalSnap.progress.confirmedIdentities)
        assertEquals(0, finalSnap.progress.trackCorroboratedCount)
        assertEquals(0, finalSnap.progress.pageClicks)

        // Confirmed unit card visible in Resultados tab (R5.1.5 3-tab model).
        val confirmedUnit = finalSnap.confirmedUnits.single()
        compose.onNodeWithTag("artist_centre_tab_resultados").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_confirmed_${confirmedUnit.unitId}"))
        compose.onNodeWithTag("artist_batch_confirmed_${confirmedUnit.unitId}").assertExists()

        // Cold restart restore offline -> zero network calls, 4 tracks & all 3 fields intact!
        val coldDb = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()
        try {
            val coldGwCalls = mutableListOf<String>()
            val offlineCoord = ArtistEnrichmentBatchCoordinator(
                database = coldDb, selectionStore = RoomArtistEnrichmentSelectionStore(coldDb),
                artworkStore = artworkStore,
                gatewayProvider = {
                    object : ArtistEnrichmentGateway {
                        override suspend fun findCandidates(localCredit: String) = error("offline").also { coldGwCalls += localCredit }
                        override suspend fun confirmedProfile(mbid: String) = error("offline").also { coldGwCalls += mbid }
                    }
                },
                networkPermitted = { false },
            )
            val restored = runBlocking { offlineCoord.restoreSession("one:$libraryId") }
            assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, restored.status)
            assertTrue(coldGwCalls.isEmpty())
            val unit = restored.confirmedUnits.single()
            assertEquals(listOf("A1", "A2", "A3", "A4"), unit.trackIds)
            assertEquals(ArtistEnrichmentFieldStatus.READY, unit.bioStatus)
            assertEquals(ArtistEnrichmentFieldStatus.READY, unit.portraitStatus)
            assertEquals(ArtistEnrichmentFieldStatus.READY, unit.heroStatus)
        } finally {
            coldDb.close()
        }
    }

    @Test
    fun identifyAction_switchesToIdentidades_andKeepsProgressAndPreferredNameChipVisible() {
        val gateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) =
                listOf(ArtistLookupCandidate(mbidA, "a-ha", "Norwegian band", "Group", "Norway"))
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int,
                preferredTrackTitles: Set<String>,
            ) = ArtistCandidateDiscographyEvidence(
                mbid,
                releaseGroups = listOf(
                    ArtistCandidateReleaseEvidence("11111111-1111-4111-8111-111111111111", "Hunting High and Low"),
                    ArtistCandidateReleaseEvidence("22222222-2222-4222-8222-222222222222", "Stay on These Roads"),
                ),
                recordings = listOf(
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444441", "Take On Me"),
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444444", "Stay on These Roads"),
                ),
            )
            override suspend fun confirmedProfile(mbid: String) = error("IDENTIFY must not download profiles")
        }
        val coordinator = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gateway }, verifySelection = { it },
            networkPermitted = { true }, storageAvailable = { true },
        )
        ArtistEnrichmentBatchCoordinator.setTestingOverride(coordinator)

        val d1 = LocalAlbum(Album("D1", "Hunting High and Low", "a-ha", 1985, 1), listOf(track("A1", "Take On Me", "a-ha", "Hunting High and Low")))
        val d2 = LocalAlbum(Album("D2", "Stay on These Roads", "A-ha", 1988, 1), listOf(track("A2", "Stay on These Roads", "A-ha", "Stay on These Roads")))
        val scoped = ArtistScopedCollection(true, listOf(d1, d2), libraryId, LibraryScope.One(libraryId))
        val epoch = ArtistContextEpoch("root", 1, 1, 1)

        val openedReceipts = mutableListOf<String>()
        compose.setContent {
            MichiTheme {
                ArtistBatchCenterHost(
                    openRequestId = 1,
                    onOpenRequestConsumed = {},
                    scoped = scoped,
                    memberships = ArtistIdentityMemberships(true, emptyMap()),
                    epoch = epoch,
                    contextCurrent = { true },
                    selectionStore = store,
                    artworkStore = artworkStore,
                    libraryNames = mapOf(libraryId to "Mi biblioteca"),
                    revalidateDestination = { true },
                    onOpenArtist = { receipt ->
                        openedReceipts += receipt.credit
                        false // keep dialog open in isolated host test to verify UI15.b selection unchanged
                    },
                )
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("ae_options_button").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("ae_options_button").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_batch_run_mode_IDENTIFY").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_batch_run_mode_IDENTIFY").performClick()
        compose.onNodeWithTag("ae_options_back").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_primary_cta").assertIsEnabled().performClick()

        // Open Revisar tab and select the proposal to verify preferred-name chip (R5.1.5 §3.2 D).
        compose.waitUntil(10_000) {
            coordinator.state.value.status == ArtistEnrichmentSessionStatus.AWAITING_APPROVAL
        }
        compose.onNodeWithTag("artist_centre_tab_revisar").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_proposals_card"))
        val prop = coordinator.state.value.reliableProposals.single()
        compose.onNodeWithTag("ae_proposal_toggle_${prop.unitId}").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_preferred_${prop.unitId}_1").assertExists().performClick()
        assertEquals(0, coordinator.state.value.progress.fieldsReady)
    }

    @Test
    fun expiredConsentRenewal_restoresRestrictedPermissions_andRequiresBroadeningOptIn() {
        val nowMs = 1_760_000_000_000L
        var currentNow = nowMs
        val gateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) =
                listOf(ArtistLookupCandidate(mbidA, "a-ha", "Norwegian band", "Group", "Norway"))
            override suspend fun confirmedProfile(mbid: String) =
                ArtistExternalProfile(mbid = mbid, name = "a-ha", biography = "Bio")
        }
        val coordinator = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gateway }, verifySelection = { it },
            networkPermitted = { true }, storageAvailable = { true },
            clock = { currentNow }, consentTtlMs = 5_000L,
        )
        ArtistEnrichmentBatchCoordinator.setTestingOverride(coordinator)

        val d1 = LocalAlbum(Album("D1", "Hunting High and Low", "a-ha", 1985, 1), listOf(track("A1", "Take On Me", "a-ha", "Hunting High and Low")))
        val scoped = ArtistScopedCollection(true, listOf(d1), libraryId, LibraryScope.One(libraryId))
        val epoch = ArtistContextEpoch("root", 1, 1, 1)

        val restricted = org.michimusic.mobile.artist.ArtistEnrichmentPermissions(
            allowIdentifyPending = true,
            allowSendTitlesForDisambiguation = false,
            allowBiography = false,
            allowPortrait = false,
            allowHero = false,
        )
        val started = runBlocking {
            coordinator.startSession(
                "one:$libraryId",
                org.michimusic.mobile.artist.ArtistEnrichmentRunMode.INTELLIGENT,
                restricted,
                listOf(
                    org.michimusic.mobile.artist.ArtistBatchSourceContext(
                        libraryId = libraryId, literalCredit = "a-ha",
                        albumIds = listOf("D1"), albumTitles = setOf("Hunting High and Low"),
                        trackIds = listOf("A1"), trackTitles = setOf("Take On Me"),
                        embeddedArtistMbids = setOf(mbidA),
                    ),
                ),
                catalogueRevision = 1L,
                selectionEpoch = 1L,
            )
        }
        currentNow += 10_000L
        runBlocking {
            coordinator.resumeSession(started.sessionId!!, renewConsentIfExpired = false, expectedScopeKey = "one:$libraryId", expectedCatalogRevision = 1L, expectedSelectionEpoch = 1L)
        }

        val openedReceipts = mutableListOf<String>()
        compose.setContent {
            MichiTheme {
                ArtistBatchCenterHost(
                    openRequestId = 1,
                    onOpenRequestConsumed = {},
                    scoped = scoped,
                    memberships = ArtistIdentityMemberships(true, emptyMap()),
                    epoch = epoch,
                    contextCurrent = { true },
                    selectionStore = store,
                    artworkStore = artworkStore,
                    libraryNames = mapOf(libraryId to "Mi biblioteca"),
                    revalidateDestination = { true },
                    onOpenArtist = { receipt ->
                        openedReceipts += receipt.credit
                        false // keep dialog open in isolated host test to verify UI15.b selection unchanged
                    },
                )
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_batch_durable_prior_scope").fetchSemanticsNodes().isNotEmpty()
        }
        // Wait for LaunchedEffect to restore restricted permissions from snapshot (no silent broadening warning!).
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithTag("artist_batch_durable_broaden_warning").fetchSemanticsNodes().isEmpty())

        // Toggling Biography ON must trigger broadening warning and disable renewal until explicit opt-in checkbox is checked.
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_perm_bio"))
        compose.onNodeWithTag("artist_batch_perm_bio").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_durable_broaden_warning"))
        compose.onNodeWithTag("artist_batch_durable_broaden_warning").assertExists()
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_durable_renew_consent"))
        compose.onNodeWithTag("artist_batch_durable_renew_consent").assertIsNotEnabled()
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_durable_broaden_consent"))
        compose.onNodeWithTag("artist_batch_durable_broaden_consent").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_durable_broaden_consent").assertIsOn()
        compose.onNodeWithTag("artist_batch_durable_renew_consent").assertIsEnabled()

        // Toggle Biography back OFF and renew with the original restricted scope.
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_perm_bio"))
        compose.onNodeWithTag("artist_batch_perm_bio").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_durable_renew_consent"))
        compose.onNodeWithTag("artist_batch_durable_renew_consent").assertIsEnabled().performClick()
        compose.waitUntil(10_000) {
            !coordinator.state.value.requiresConsentRenewal
        }
        val persisted = runBlocking { db.artistEnrichmentSessionDao().getSession(started.sessionId!!)!! }
        assertTrue("Biography must remain FALSE after renewing restricted session", !persisted.allowBiography)
        assertTrue("SendTitles must remain FALSE after renewing restricted session", !persisted.allowSendTitlesForDisambiguation)
    }

    @Test
    fun r514_q14_and_x12_quotaBannerAndAmbiguousLegacyExclusionCardUi() {
        val mbidB = "000003ea-0000-4000-8000-0000000003ea"
        val now = System.currentTimeMillis()
        val quota = org.michimusic.mobile.artist.RoomArtistProviderQuotaAuthority(
            db.artistBulkProviderLeaseDao(),
            clock = { now },
        )
        runBlocking {
            quota.recordQuota(org.michimusic.mobile.artist.ArtistProviderQuotaScope.MusicBrainz, 60_000L)
            store.confirmBatchArtistProfileIdentity(libraryId, "Mirage", listOf("Mirage"), listOf("D1"), mapOf("Mirage" to listOf("D1")), mbidA, org.michimusic.mobile.artist.ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED)
            store.confirmBatchArtistProfileIdentity(libraryId, "Mirage", listOf("Mirage"), listOf("D2"), mapOf("Mirage" to listOf("D2")), mbidB, org.michimusic.mobile.artist.ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED)
            db.artistEnrichmentSessionDao().upsertFieldExclusions(
                listOf(
                    org.michimusic.data.artist.ArtistEnrichmentFieldExclusionRecord(
                        libraryId = libraryId,
                        targetKey = "credit:mirage",
                        field = "PORTRAIT",
                        excluded = true,
                        updatedAtMs = now - 500L,
                        active = true,
                    ),
                ),
            )
        }
        val coordinator = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = artworkStore,
            quotaAuthority = quota,
            clock = { now },
        )
        ArtistEnrichmentBatchCoordinator.setTestingOverride(coordinator)

        val alb1 = LocalAlbum(Album("D1", "London", "Mirage", 1), listOf(track("A1", "Fog", "Mirage", "London")))
        val alb2 = LocalAlbum(Album("D2", "Desert", "Mirage", 1), listOf(track("A2", "Sun", "Mirage", "Desert")))
        val alb3 = LocalAlbum(Album("D3", "Unknown", "Pending Band", 1), listOf(track("A3", "Echo", "Pending Band", "Unknown")))
        val scoped = ArtistScopedCollection(
            ready = true,
            albums = listOf(alb1, alb2, alb3),
            identityLibraryId = libraryId,
            scope = LibraryScope.One(libraryId),
        )
        val epoch = ArtistContextEpoch("root", 1, 1, 1)

        runBlocking {
            coordinator.startSession(
                "one:$libraryId",
                org.michimusic.mobile.artist.ArtistEnrichmentRunMode.IDENTIFY,
                org.michimusic.mobile.artist.ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = false, allowHero = false),
                listOf(
                    org.michimusic.mobile.artist.ArtistBatchSourceContext(libraryId, "Mirage", listOf("D1"), setOf("London"), listOf("A1"), setOf("Fog")),
                    org.michimusic.mobile.artist.ArtistBatchSourceContext(libraryId, "Mirage", listOf("D2"), setOf("Desert"), listOf("A2"), setOf("Sun")),
                    org.michimusic.mobile.artist.ArtistBatchSourceContext(libraryId, "Pending Band", listOf("D3"), setOf("Unknown"), listOf("A3"), setOf("Echo")),
                ),
            )
        }

        val openedReceipts = mutableListOf<String>()
        compose.setContent {
            MichiTheme {
                ArtistBatchCenterHost(
                    openRequestId = 1,
                    onOpenRequestConsumed = {},
                    scoped = scoped,
                    memberships = ArtistIdentityMemberships(true, emptyMap()),
                    epoch = epoch,
                    contextCurrent = { true },
                    selectionStore = store,
                    artworkStore = artworkStore,
                    libraryNames = mapOf(libraryId to "Mi biblioteca"),
                    revalidateDestination = { true },
                    onOpenArtist = { receipt ->
                        openedReceipts += receipt.credit
                        false // keep dialog open in isolated host test to verify UI15.b selection unchanged
                    },
                )
            }
        }

        // Q14 / T07: Quota status banner visible in Resumen & primary CTA opens honest wait dialog without calling network.
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_batch_quota_status").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_batch_quota_status").assertExists()
        compose.onNodeWithTag("artist_batch_primary_cta").assertIsEnabled().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("ae_quota_wait_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("ae_quota_wait_dialog").assertExists()
        compose.onNodeWithTag("ae_quota_wait_check_now").performClick()
        compose.waitForIdle()

        // X12: Discreet legacy exclusion review card lives inside Revisar tab and resolves strictly to the chosen unit.
        compose.onNodeWithTag("artist_centre_tab_revisar").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_legacy_exclusions_card"))
        compose.onNodeWithTag("artist_batch_legacy_exclusions_card").assertExists()
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_legacy_dismiss_0"))
        compose.onNodeWithTag("artist_batch_legacy_dismiss_0").assertIsEnabled().performClick()
        compose.waitUntil(10_000) {
            coordinator.state.value.pendingLegacyExclusions.isEmpty()
        }
    }

    private class UiTestArtworkStore(private val dir: File) : ArtistArtworkStore {
        val map = mutableMapOf<String, MutableMap<ArtworkSlot, ArtistArtworkSelection>>()
        private fun key(a: ArtistIdentityAnchor) = "${a.libraryId}|${a.creditKey}|${a.albumGroupKey}|${a.confirmedMbid}"
        override suspend fun load(anchor: ArtistIdentityAnchor) = map[key(anchor)]?.values?.toList().orEmpty()
        override suspend fun loadAsset(assetId: String) = map.values.flatMap { it.values }.firstOrNull { it.assetId == assetId }
        override suspend fun save(
            anchor: ArtistIdentityAnchor, candidate: ArtistArtworkCandidate, slot: ArtworkSlot,
            downloaded: DownloadedArtwork, focus: ArtworkFocus, manuallyChosen: Boolean,
        ): ArtistArtworkSelection {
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
}
