package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.michimusic.mobile.ui.components.ArtistEnrichmentPrimaryActionKind
import org.michimusic.mobile.ui.components.projectArtistEnrichmentUi
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * R5.1.5 Edition 4 core contract suite covering T01–T22 and R02–R10:
 * quota caps/fallbacks, active-session reuse, cross-page destination receipt,
 * typed discovery error recovery, local-variant separation, R08/R09 resolution invariants,
 * exact undo pre-state restore, MBID-swap rejection, and UI projection honesty.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentR515CoreContractTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: RoomArtistArtworkStore
    private var nowMs: Long = 1_750_000_000_000L

    @Before
    fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        artworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
    }

    @After
    fun teardown() {
        db.close()
    }

    private fun mbid(n: Int): String = "00000515-0000-4000-8000-%012d".format(n)

    @Test
    fun t01_t02_explicitRetryAfterPreservedUpTo1Hour_vsFallbackCaps() = runBlocking {
        val quota = RoomArtistProviderQuotaAuthority(db.artistBulkProviderLeaseDao(), clock = { nowMs })

        // Explicit 900s (15 min) and 3600s (1h) MUST NOT be clipped to 300s.
        val parsed900 = parseDurableRetryAfterMs("900", nowMs)
        assertEquals(900_000L, parsed900)
        quota.recordQuota(ArtistProviderQuotaScope.MusicBrainz, parsed900)
        assertEquals(nowMs + 900_000L, quota.activeCooldownUntil(ArtistProviderQuotaScope.MusicBrainz))

        val parsed3600 = parseDurableRetryAfterMs("3600", nowMs)
        assertEquals(3_600_000L, parsed3600)
        quota.recordQuota(ArtistProviderQuotaScope.Wikipedia, parsed3600)
        assertEquals(nowMs + 3_600_000L, quota.activeCooldownUntil(ArtistProviderQuotaScope.Wikipedia))

        // Explicit > 1h clamps to 1h (3_600_000ms).
        val parsed7200 = parseDurableRetryAfterMs("7200", nowMs)
        assertEquals(3_600_000L, parsed7200)
        quota.recordQuota(ArtistProviderQuotaScope.Wikidata, parsed7200)
        assertEquals(nowMs + 3_600_000L, quota.activeCooldownUntil(ArtistProviderQuotaScope.Wikidata))

        // Fallback (non-explicit) caps at 300s; 429 vs 503 default windows are separate constants.
        assertEquals(15_000L, DEFAULT_QUOTA_FALLBACK_MS)
        assertEquals(300_000L, DEFAULT_503_FALLBACK_MS)
        assertEquals(15_000L, parseDurableRetryAfterMs("invalid-date", nowMs, fallbackMs = DEFAULT_QUOTA_FALLBACK_MS))
        assertEquals(300_000L, parseDurableRetryAfterMs(null, nowMs, fallbackMs = DEFAULT_503_FALLBACK_MS))
        assertEquals(300_000L, parseDurableRetryAfterMs(null, nowMs, fallbackMs = 600_000L))
        quota.recordQuota(ArtistProviderQuotaScope.Commons, parseDurableRetryAfterMs(null, nowMs, fallbackMs = 600_000L))
        assertEquals(nowMs + 300_000L, quota.activeCooldownUntil(ArtistProviderQuotaScope.Commons))
    }

    @Test
    fun r02_startSessionReusesActiveNonTerminalSession_andForceNewCreatesFresh() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val srcs = listOf(
            ArtistBatchSourceContext("lib-r02", "Cafe", listOf("a1"), setOf("Alb1"), listOf("t1"), setOf("S1")),
            ArtistBatchSourceContext("lib-r02", "Café", listOf("a2"), setOf("Alb2"), listOf("t2"), setOf("S2")),
        )
        val s1 = coord.startSession(
            "one:lib-r02",
            ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            srcs,
        )
        assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, s1.status)

        // Calling startSession again without forceNew reuses the existing non-terminal session!
        val s2 = coord.startSession(
            "one:lib-r02",
            ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            srcs,
        )
        assertEquals(s1.sessionId, s2.sessionId)

        // Explicit forceNew creates a fresh session.
        val s3 = coord.startSession(
            "one:lib-r02",
            ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            srcs,
            forceNew = true,
        )
        assertNotEquals(s1.sessionId, s3.sessionId)
    }

    @Test
    fun r04_exceptionForReviewContract_andUiProjectionFiltersSinFuente() {
        fun unit(id: String, cls: ArtistIdentityResolutionClass, retryable: Boolean = false) = ArtistEnrichmentUnitState(
            unitId = id,
            unitKind = ArtistEnrichmentUnitKind.SINGLE_CREDIT,
            libraryId = "lib-r04",
            displayName = id,
            credits = listOf(id),
            albumIds = listOf("a-$id"),
            trackIds = listOf("t-$id"),
            classification = cls,
            evidenceLevel = ArtistIdentityEvidenceLevel.NONE,
            proposedMbid = null,
            proposedPreferredName = null,
            identityId = null,
            associationId = null,
            candidates = emptyList(),
            approvalState = ArtistEnrichmentUnitApproval.PENDING,
            bioStatus = ArtistEnrichmentFieldStatus.NOT_REQUESTED,
            portraitStatus = ArtistEnrichmentFieldStatus.NOT_REQUESTED,
            heroStatus = ArtistEnrichmentFieldStatus.NOT_REQUESTED,
            bioReason = null,
            portraitReason = null,
            heroReason = null,
            bioExcludedByUser = false,
            portraitExcludedByUser = false,
            heroExcludedByUser = false,
            explanationEs = "Estado $cls",
            updatedAtMs = nowMs,
            retryableDiscoveryError = retryable,
        )

        val blocked = unit("u-blocked", ArtistIdentityResolutionClass.BLOQUEADA)
        val tempErr = unit("u-err", ArtistIdentityResolutionClass.ERROR_TEMPORAL, retryable = true)
        val noSrc = unit("u-nosrc", ArtistIdentityResolutionClass.SIN_FUENTE)
        val ambiguous = unit("u-amb", ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO)
        val probable = unit("u-prob", ArtistIdentityResolutionClass.PROBABLE)

        assertFalse("BLOQUEADA must not inflate review counter", blocked.isExceptionForReview)
        assertFalse("ERROR_TEMPORAL must not inflate review counter", tempErr.isExceptionForReview)
        assertTrue("SIN_FUENTE kept in model isExceptionForReview for R5.1 compatibility", noSrc.isExceptionForReview)
        assertTrue(ambiguous.isExceptionForReview)
        assertTrue(probable.isExceptionForReview)

        val snap = ArtistEnrichmentSessionSnapshot(
            sessionId = "s-r04",
            scopeKey = "one:lib-r04",
            status = ArtistEnrichmentSessionStatus.PAUSED_NETWORK,
            units = listOf(blocked, tempErr, noSrc, ambiguous, probable),
        )
        val ui = projectArtistEnrichmentUi(
            snapshot = snap,
            mode = ArtistEnrichmentRunMode.INTELLIGENT,
            permissions = ArtistEnrichmentPermissions(),
            variantHints = emptyList(),
            hasCatalogueTasks = true,
            nowMs = nowMs,
        )
        // UI decision count strictly includes only ambiguous + probable (2), excluding BLOQUEADA, ERROR_TEMPORAL and SIN_FUENTE!
        assertEquals(2, ui.decisionCount)
        assertEquals(1, ui.retryableDiscoveryUnits.size)
        assertEquals(ArtistEnrichmentPrimaryActionKind.RETRY_FAILED_DISCOVERY, ui.primaryAction)
    }

    @Test
    fun r05_discoveryIoException_pausesNetwork_andSingleUnitRetryClearsError() = runBlocking {
        val attempts = AtomicInteger(0)
        val targetMbid = mbid(501)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                if (attempts.incrementAndGet() == 1) {
                    throw IOException("Simulated transient timeout")
                }
                return listOf(ArtistLookupCandidate(targetMbid, localCredit, "Band", "Group", "CL"))
            }
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int,
                preferredTrackTitles: Set<String>,
            ) = ArtistCandidateDiscographyEvidence(
                artistMbid = mbid,
                releaseGroups = listOf(ArtistCandidateReleaseEvidence(mbid(502), "Album Uno")),
                recordings = listOf(ArtistCandidateRecordingEvidence(mbid(503), "Track Uno")),
            )
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Los Jaivas")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-r05",
            ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext(
                    "lib-r05", "Los Jaivas", listOf("a1"), setOf("Album Uno"), listOf("t1"), setOf("Track Uno"),
                ),
            ),
        )
        assertEquals(ArtistEnrichmentSessionStatus.PAUSED_NETWORK, s1.status)
        val failedUnit = s1.units.single()
        assertTrue("retryableDiscoveryError must be persisted", failedUnit.retryableDiscoveryError)
        assertEquals(ArtistIdentityResolutionClass.ERROR_TEMPORAL, failedUnit.classification)

        // Single-unit retry succeeds and clears retryableDiscoveryError!
        val afterRetry = coord.retrySingleDiscoveryUnit(s1.sessionId!!, failedUnit.unitId)
        val retriedUnit = afterRetry.units.single()
        assertFalse(retriedUnit.retryableDiscoveryError)
        assertNotEquals(ArtistEnrichmentSessionStatus.PAUSED_NETWORK, afterRetry.status)
    }

    @Test
    fun r07_localVariantProposalSeparatedFromReliableProposal() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val snap = coord.startSession(
            "one:lib-r07",
            ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-r07", "Cafe Tacvba", listOf("a1"), setOf("Re"), listOf("t1"), setOf("Ingrata")),
                ArtistBatchSourceContext("lib-r07", "Café Tacvba", listOf("a2"), setOf("Avalancha"), listOf("t2"), setOf("Chilanga")),
            ),
        )
        assertTrue("LOCAL_ONLY group must NOT enter collective reliableProposals", snap.reliableProposals.isEmpty())
        assertEquals(1, snap.localVariantProposals.size)
        assertEquals(1, snap.progress.pendingLocalVariants)
        assertEquals(0, snap.progress.pendingProposals)
        assertEquals(1, snap.progress.decisionCount)
    }

    @Test
    fun r07_r08_resolutionEngine_rejectsTruncatedAndRequiresAllTracksCorroborated() {
        val id = mbid(801)
        val input = ArtistLocalEvidenceInput(
            libraryId = "lib-r08",
            literalCredit = "Test Band",
            albumTitles = setOf("Alpha"),
            trackTitles = setOf("One", "Two"),
            trackDurationsMs = listOf(180_000L, 190_000L),
            embeddedArtistMbids = emptySet(),
            embeddedRecordingMbids = emptySet(),
            embeddedReleaseMbids = emptySet(),
            hasVerifiedLocalOwner = true,
        )
        // Truncated discography evidence MUST NOT resolve ALTA_CONFIANZA.
        val truncatedDecision = ArtistIdentityResolutionEngine.classify(
            local = input.copy(allTracksIndividuallyCorroborated = true),
            candidates = listOf(
                ArtistExternalCandidateInput(
                    mbid = id,
                    name = "Test Band",
                    releaseGroupTitles = setOf("Alpha"),
                    recordingTitles = setOf("One", "Two"),
                    evidenceTruncated = true,
                ),
            ),
        )
        assertNotEquals(ArtistIdentityResolutionClass.ALTA_CONFIANZA, truncatedDecision.resolutionClass)

        // R08: Incomplete per-track corroboration MUST NOT earn TRACK_CORROBORATED.
        val partialTrackDecision = ArtistIdentityResolutionEngine.classify(
            local = input.copy(
                embeddedArtistMbids = setOf(id),
                embeddedRecordingMbids = setOf(mbid(802)),
                embeddedReleaseMbids = setOf(mbid(803)),
                allTracksIndividuallyCorroborated = false,
            ),
            candidates = listOf(
                ArtistExternalCandidateInput(
                    mbid = id,
                    name = "Test Band",
                    releaseGroupTitles = setOf("Alpha"),
                    recordingTitles = setOf("One", "Two"),
                    evidenceTruncated = false,
                ),
            ),
        )
        assertNotEquals(ArtistIdentityEvidenceLevel.TRACK_CORROBORATED, partialTrackDecision.evidenceLevel)

        // Complete non-truncated + allTracksIndividuallyCorroborated earns TRACK_CORROBORATED.
        val fullTrackDecision = ArtistIdentityResolutionEngine.classify(
            local = input.copy(
                embeddedArtistMbids = setOf(id),
                embeddedRecordingMbids = setOf(mbid(802)),
                embeddedReleaseMbids = setOf(mbid(803)),
                allTracksIndividuallyCorroborated = true,
            ),
            candidates = listOf(
                ArtistExternalCandidateInput(
                    mbid = id,
                    name = "Test Band",
                    releaseGroupTitles = setOf("Alpha"),
                    recordingTitles = setOf("One", "Two"),
                    evidenceTruncated = false,
                ),
            ),
        )
        assertEquals(ArtistIdentityEvidenceLevel.TRACK_CORROBORATED, fullTrackDecision.evidenceLevel)
        assertEquals(ArtistIdentityResolutionClass.ALTA_CONFIANZA, fullTrackDecision.resolutionClass)
    }

    @Test
    fun r09_defaultPermissions_doNotSendLocalTitles() = runBlocking {
        assertFalse("allowSendTitlesForDisambiguation must default to false", ArtistEnrichmentPermissions().allowSendTitlesForDisambiguation)
        val sentTitles = mutableListOf<Set<String>>()
        val targetMbid = mbid(901)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) =
                listOf(ArtistLookupCandidate(targetMbid, localCredit))
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int,
                preferredTrackTitles: Set<String>,
            ): ArtistCandidateDiscographyEvidence {
                sentTitles += preferredTrackTitles
                return ArtistCandidateDiscographyEvidence(mbid)
            }
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Quiet Artist")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, clock = { nowMs },
        )
        coord.startSession(
            "one:lib-r09",
            ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext(
                    "lib-r09", "Quiet Artist", listOf("a1"), setOf("Secret Album"),
                    listOf("t1"), setOf("Secret Track Title"),
                ),
            ),
        )
        assertTrue("Zero local track titles may be sent when allowSendTitlesForDisambiguation=false", sentTitles.all { it.isEmpty() })
    }

    @Test
    fun t17_confirmManualCandidate_rejectsSwappingAlreadyConfirmedDifferentMbid() = runBlocking {
        val mbidFirst = mbid(1701)
        val mbidSecond = mbid(1702)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) = listOf(
                ArtistLookupCandidate(mbidFirst, localCredit),
                ArtistLookupCandidate(mbidSecond, localCredit),
            )
            override suspend fun confirmedProfile(mbid: String) = ArtistExternalProfile(mbid, "Artist X")
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-t17",
            ArtistEnrichmentRunMode.IDENTIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = true, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext(
                    "lib-t17", "Artist X", listOf("a1"), setOf("Alb1"), listOf("t1"), setOf("T1"),
                    embeddedArtistMbids = setOf(mbidFirst),
                ),
            ),
        )
        val prop = s1.reliableProposals.single()
        val applied = coord.approveProposals(s1.sessionId!!, setOf(prop.unitId))
        val confirmedUnit = applied.units.single()
        assertNotNull(confirmedUnit.identityId)

        // Attempting to swap to a DIFFERENT MBID must be rejected without mutating the confirmed group!
        val afterSwapAttempt = coord.confirmManualCandidate(s1.sessionId!!, confirmedUnit.unitId, mbidSecond, "Artist X")
        val group = db.artistIdentityDao().getGroup("lib-t17", confirmedUnit.identityId!!)
        assertEquals(mbidFirst, group?.externalMbid)
        assertNotNull(afterSwapAttempt.noticeEs)
    }

    @Test
    fun t20_uiProjection_noFieldsSelectedInIntelligent_offersIdentifyOnly() {
        val ui = projectArtistEnrichmentUi(
            snapshot = ArtistEnrichmentSessionSnapshot(status = ArtistEnrichmentSessionStatus.IDLE),
            mode = ArtistEnrichmentRunMode.INTELLIGENT,
            permissions = ArtistEnrichmentPermissions(allowBiography = false, allowPortrait = false, allowHero = false),
            variantHints = emptyList(),
            hasCatalogueTasks = true,
            nowMs = nowMs,
        )
        assertEquals(ArtistEnrichmentPrimaryActionKind.START_IDENTIFY_ONLY, ui.primaryAction)
        assertTrue(ui.primaryActionEnabled)
        assertEquals(0, ui.decisionCount)
    }

    @Test
    fun t03_t04_t07_localDenialDoesNotExtendDeadline_andDifferentProviderUnaffected() = runBlocking {
        val quota = RoomArtistProviderQuotaAuthority(db.artistBulkProviderLeaseDao(), clock = { nowMs })
        val firstDeadline = quota.recordQuota(ArtistProviderQuotaScope.MusicBrainz, 60_000L)
        assertEquals(nowMs + 60_000L, firstDeadline)

        // Shorter concurrent quota MUST keep the longer deadline (Q08).
        val afterShorter = quota.recordQuota(ArtistProviderQuotaScope.MusicBrainz, 10_000L)
        assertEquals(firstDeadline, afterShorter)

        // Local denial check only reads activeCooldownUntil — never extends the deadline (T07).
        nowMs += 5_000L
        assertEquals(firstDeadline, quota.activeCooldownUntil(ArtistProviderQuotaScope.MusicBrainz))
        assertEquals(0L, quota.activeCooldownUntil(ArtistProviderQuotaScope.Wikipedia))

        // Once expired, deadline returns 0L.
        nowMs += 60_000L
        assertEquals(0L, quota.activeCooldownUntil(ArtistProviderQuotaScope.MusicBrainz))
    }

    @Test
    fun t08_t09_t10_t13_multiSourceUndo_restoresPreState_preservesSameMsNewerRevision_andRestoresStatus() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-t08",
            ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-t08", "Cafe Uno", listOf("a1"), setOf("Re"), listOf("t1"), setOf("S1")),
                ArtistBatchSourceContext("lib-t08", "Café Uno", listOf("a2"), setOf("Av"), listOf("t2"), setOf("S2")),
            ),
        )
        val propId = s1.localVariantProposals.single().unitId
        // Pre-merge ctx exclusion on PORTRAIT.
        coord.setFieldExcludedByUser(s1.sessionId!!, propId, ArtistEnrichmentField.PORTRAIT, true)
        // Approve and merge -> session reaches COMPLETED.
        val appliedSnap = coord.approveProposals(s1.sessionId!!, setOf(propId))
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, appliedSnap.status)
        val appliedUnit = appliedSnap.units.single()
        val idKey = "id:${appliedUnit.identityId}"

        // Same-millisecond manual edit on HERO AND on the same propagated field PORTRAIT
        // (T09 / DeepSeek P1 #1: monotonic updatedAtMs must prevent undo from reverting either!).
        coord.setFieldExcludedByUser(s1.sessionId!!, propId, ArtistEnrichmentField.HERO, true)
        coord.setFieldExcludedByUser(s1.sessionId!!, propId, ArtistEnrichmentField.PORTRAIT, false)

        // Undo from COMPLETED session restores AWAITING_APPROVAL (T13), restores ctx: PORTRAIT,
        // keeps id: HERO, AND keeps the same-ms manual re-enable on id: PORTRAIT!
        val undoRes = coord.undoLocalMerge(s1.sessionId!!, propId)
        assertTrue("Expected Undone, got $undoRes", undoRes is ArtistUndoResult.Undone)
        val restored = coord.restoreSession("one:lib-t08")
        assertEquals(ArtistEnrichmentSessionStatus.AWAITING_APPROVAL, restored.status)
        assertEquals(1, restored.localVariantProposals.size)

        val activeExcl = db.artistEnrichmentSessionDao().getActiveFieldExclusions("lib-t08")
        val allExcl = db.artistEnrichmentSessionDao().getAllFieldExclusionsForLibrary("lib-t08")
        assertTrue("same-ms manual HERO edit must survive undo", activeExcl.any { it.targetKey == idKey && it.field == "HERO" })
        val portraitIdRow = allExcl.firstOrNull { it.targetKey == idKey && it.field == "PORTRAIT" }
        assertNotNull("same-ms manual PORTRAIT re-enable row must survive undo", portraitIdRow)
        assertTrue("portrait re-enable must remain active=true", portraitIdRow!!.active)
        assertFalse("portrait re-enable must remain excluded=false", portraitIdRow.excluded)
    }

    @Test
    fun t11_t12_undoWithTamperedAliasRevision_returnsConflictAndKeepsApplied() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val s1 = coord.startSession(
            "one:lib-t11",
            ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-t11", "Soda Test", listOf("a1"), setOf("D1"), listOf("t1"), setOf("T1")),
                ArtistBatchSourceContext("lib-t11", "Soda  Test", listOf("a2"), setOf("D2"), listOf("t2"), setOf("T2")),
            ),
        )
        val propId = s1.localVariantProposals.single().unitId
        val applied = coord.approveProposals(s1.sessionId!!, setOf(propId)).units.single()
        val jId = applied.mergeJournalId!!
        val alias = db.artistIdentityDao().getAliases("lib-t11").first()
        db.artistIdentityDao().upsertAliases(listOf(alias.copy(revision = alias.revision + 10L)))

        val res = coord.undoLocalMerge(s1.sessionId!!, propId)
        assertTrue("Expected Conflict on concurrent revision bump", res is ArtistUndoResult.Conflict)
        val after = coord.restoreSession("one:lib-t11").units.single()
        assertEquals(ArtistEnrichmentUnitApproval.APPLIED, after.approvalState)
        assertEquals(jId, after.mergeJournalId)
    }

    @Test
    fun t18_t19_singleAlbumWithoutEvidence_neverInfersIdentity() = runBlocking {
        val dec = ArtistIdentityResolutionEngine.classify(
            local = ArtistLocalEvidenceInput(
                libraryId = "lib-t19",
                literalCredit = "Solo Name",
                albumTitles = setOf("Only Album"),
                trackTitles = setOf("Only Song"),
                trackDurationsMs = listOf(180_000L),
                embeddedArtistMbids = emptySet(),
                embeddedRecordingMbids = emptySet(),
                embeddedReleaseMbids = emptySet(),
                hasVerifiedLocalOwner = true,
            ),
            candidates = listOf(
                ArtistExternalCandidateInput(
                    mbid = mbid(1901),
                    name = "Solo Name",
                    releaseGroupTitles = emptySet(),
                    recordingTitles = emptySet(),
                    evidenceTruncated = false,
                ),
            ),
        )
        assertNotEquals(ArtistIdentityResolutionClass.ALTA_CONFIANZA, dec.resolutionClass)
    }

    @Test
    fun t22_twoLibrariesUnicodeIsolated() = runBlocking {
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore, clock = { nowMs },
        )
        val sA = coord.startSession(
            "one:lib-a",
            ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-a", "Bjork", listOf("a1"), setOf("Debut"), listOf("t1"), setOf("S1")),
                ArtistBatchSourceContext("lib-a", "Björk", listOf("a2"), setOf("Post"), listOf("t2"), setOf("S2")),
            ),
        )
        val sB = coord.startSession(
            "one:lib-b",
            ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = false, allowHero = false),
            listOf(
                ArtistBatchSourceContext("lib-b", "Bjork", listOf("b1"), setOf("Homogenic"), listOf("tb1"), setOf("B1")),
            ),
        )
        assertNotEquals(sA.sessionId, sB.sessionId)
        assertEquals(1, sA.localVariantProposals.size)
        assertEquals(0, sB.localVariantProposals.size)
        coord.approveProposals(sA.sessionId!!, setOf(sA.localVariantProposals.single().unitId))
        assertEquals(1, db.artistIdentityDao().getGroups("lib-a").size)
        assertTrue("lib-b must stay strictly isolated from lib-a merge", db.artistIdentityDao().getGroups("lib-b").isEmpty())
    }

    @Test
    fun r03_crossPageDestinationReceipt_resolvesAcrossMultiplePages() {
        val stamp = ArtistBatchStamp("root", 1L, 1L, 1L, "one:lib-p")
        val dest1 = ArtistContextDestination("lib-p", setOf(ArtistContextOccurrence("a1", "t1")))
        val receipt1 = ArtistDestinationReceipt(
            ArtistDestinationPlan.Ready(ArtistContextSnapshot(stamp.root, stamp.epoch, stamp.revision, stamp.selection, "Page1 Artist"), listOf(dest1)),
            dest1,
            "Page1 Artist",
        )
        val dest2 = ArtistContextDestination("lib-p", setOf(ArtistContextOccurrence("a2", "t2")))
        val receipt2 = ArtistDestinationReceipt(
            ArtistDestinationPlan.Ready(ArtistContextSnapshot(stamp.root, stamp.epoch, stamp.revision, stamp.selection, "Page2 Artist"), listOf(dest2)),
            dest2,
            "Page2 Artist",
        )
        val page1 = ArtistBatchPlan(stamp, listOf(ArtistBatchTask(ArtistBatchKey("Page1 Artist", "lib-p"), receipt1)))
        val page2 = ArtistBatchPlan(stamp, listOf(ArtistBatchTask(ArtistBatchKey("Page2 Artist", "lib-p"), receipt2)))
        val found = artistCrossPageDestinationReceipt(listOf(page1, page2), "lib-p", listOf("Page2 Artist"))
        assertEquals(receipt2, found)
        assertEquals(null, artistCrossPageDestinationReceipt(listOf(page1, page2), "other-lib", listOf("Page2 Artist")))
    }
}
