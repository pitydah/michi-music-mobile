package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistEnrichmentFieldExclusionRecord
import org.michimusic.data.artist.ArtistEnrichmentSessionRecord
import org.michimusic.data.artist.ArtistEnrichmentUnitRecord
import org.michimusic.data.artist.ArtistIdentityAlbumBindingRecord
import org.michimusic.data.artist.ArtistIdentityVetoRecord
import kotlin.coroutines.coroutineContext
import org.michimusic.data.repository.MusicRootStamp
import org.michimusic.mobile.artist.artwork.ArtistArtworkCoordinator
import org.michimusic.mobile.artist.artwork.ArtistArtworkService
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkResolutionReport
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.artistIdentityAnchor
import java.io.IOException
import java.util.Locale
import java.util.UUID

/**
 * Durable, single-flight, generation-fenced batch coordinator for Artist Enrichment R5.1.
 *
 * Strictly owns:
 * - Mode isolation (`INTELLIGENT`, `IDENTIFY`, `UNIFY`, `DOWNLOAD`, `UPDATE`, `REPAIR`, `COMPLETE_NEW`).
 * - Per-capability consent (`allowIdentifyPending`, `allowSendTitlesForDisambiguation`, bio/portrait/hero).
 * - Internal pagination without exposing technical 16/32 page clicks to the user.
 * - Downloading ready confirmed profiles before waiting for pending proposals (E28/E52).
 * - Collective approval of reliable proposals with atomic Room bridge + readback.
 * - Independent per-field status, selective retry (E40), user exclusions (E65),
 *   quota/clock handling (E62), network pause/resume (E30), and storage pause (E63).
 */
/** Persisted local evidence per unit so cold resume never drops album/track/MBID/creditAlbums context. */
@kotlinx.serialization.Serializable
private data class PropagatedExclusionUndoSnapshot(
    val field: String,
    val migratedTargetKey: String,
    val sourceCtxKey: String,
    val ctxUpdatedAtMs: Long,
    val writtenAtMs: Long,
    // R5.1.5 AUD02 / T08–T10: Exact destination pre-state + unique per-operation write token.
    val existedBefore: Boolean = false,
    val priorExcluded: Boolean = false,
    val priorActive: Boolean = false,
    val priorUpdatedAtMs: Long = 0L,
    val writeToken: String = "",
    val ctxPriorExcluded: Boolean = true,
    val ctxPriorActive: Boolean = true,
)

@kotlinx.serialization.Serializable
private data class ArtistUnitLocalEvidencePayload(
    val albumTitles: List<String> = emptyList(),
    val trackTitles: List<String> = emptyList(),
    val trackDurationsMs: List<Long> = emptyList(),
    val embeddedArtistMbids: List<String> = emptyList(),
    val embeddedRecordingMbids: List<String> = emptyList(),
    val embeddedReleaseMbids: List<String> = emptyList(),
    val allTracksIndividuallyCorroborated: Boolean = false,
    val hasVerifiedLocalOwner: Boolean = true,
    val sourceReadOnly: Boolean = false,
    val tagReadFailed: Boolean = false,
    val tagsExplicitlyAbsent: Boolean = false,
    val creditAlbums: Map<String, List<String>> = emptyMap(),
    val creditTracks: Map<String, List<String>> = emptyMap(),
    val mergeJournalId: String? = null,
    val localMergeOperationId: String? = null,
    val deferredQuotaProvider: String? = null,
    val deferredQuotaUntilMs: Long = 0L,
    val deferredDiscovery: Boolean = false,
    val retryableDiscoveryError: Boolean = false,
    val retryableErrorKind: String? = null,
    val propagatedExclusions: List<PropagatedExclusionUndoSnapshot> = emptyList(),
)

/** Clean test/runtime seam for slot-scoped artwork downloads without subclassing coordinator. */
internal fun interface ArtistBatchSlotArtworkRunner {
    suspend fun resolveSlots(
        anchor: org.michimusic.mobile.artist.artwork.ArtistIdentityAnchor,
        albumIds: List<String>,
        requestedSlots: Set<ArtworkSlot>,
        repairOnly: Boolean,
        forceRefresh: Boolean,
        validateContext: suspend () -> Unit,
    ): ArtworkResolutionReport
}

class ArtistEnrichmentBatchCoordinator internal constructor(
    private val database: ArtistEnrichmentCacheDatabase,
    private val selectionStore: RoomArtistEnrichmentSelectionStore,
    private val artworkStore: ArtistArtworkStore,
    private val gatewayProvider: () -> ArtistEnrichmentGateway = { ArtistEnrichmentService.gateway },
    private val artworkCoordinatorProvider: () -> ArtistArtworkCoordinator? = { null },
    private val artworkSlotRunnerProvider: () -> ArtistBatchSlotArtworkRunner? = { null },
    private val leaseFactoryProvider: () -> ArtistBatchLeaseFactory? = { null },
    private val verifySelection: suspend (org.michimusic.mobile.artist.artwork.ArtistArtworkSelection) ->
    org.michimusic.mobile.artist.artwork.ArtistArtworkSelection = { it },
    private val networkPermitted: () -> Boolean = { true },
    private val storageAvailable: () -> Boolean = { true },
    private val rootStampProvider: () -> MusicRootStamp? = { null },
    private val tagProbeProvider: () -> ArtistTagProbe? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
    private val consentTtlMs: Long = DEFAULT_CONSENT_TTL_MS,
    private val beforeApplyApprovedUnit: (suspend (ArtistEnrichmentUnitRecord) -> Unit)? = null,
    private val quotaAuthority: ArtistProviderQuotaAuthority =
        RoomArtistProviderQuotaAuthority(database.artistBulkProviderLeaseDao(), clock),
    private val beforeCommitLocalMerge: (suspend (ArtistEnrichmentUnitRecord) -> Unit)? = null,
    private val afterLocalMergeBeforeBookkeeping: (suspend (ArtistEnrichmentUnitRecord) -> Unit)? = null,
) {
    /** R5.1.5 AUD02 / T14: Optional test-only barrier invoked while local-merge Room transaction is open. */
    @androidx.annotation.VisibleForTesting
    @Volatile
    internal var onLocalMergeInsideTransaction: (suspend (ArtistEnrichmentUnitRecord) -> Unit)? = null

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    /** Application-owned scope so closing the Center dialog or rotating never kills active work (P0-5 / E29). */
    private val coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionDao get() = database.artistEnrichmentSessionDao()
    private val identityDao get() = database.artistIdentityDao()
    private val enrichmentDao get() = database.artistEnrichmentDao()
    private val singleFlight = Mutex()

    fun launchStartSession(
        scopeKey: String,
        mode: ArtistEnrichmentRunMode,
        permissions: ArtistEnrichmentPermissions,
        sources: List<ArtistBatchSourceContext>,
        catalogueRevision: Long = 0L,
        selectionEpoch: Long = 0L,
        forceNew: Boolean = false,
    ): Job = coordinatorScope.launch {
        startSession(scopeKey, mode, permissions, sources, catalogueRevision, selectionEpoch, forceNew = forceNew)
    }

    fun launchResumeSession(
        sessionId: String,
        renewConsentIfExpired: Boolean = false,
        expectedScopeKey: String? = null,
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
    ): Job = coordinatorScope.launch {
        resumeSession(
            sessionId = sessionId,
            renewConsentIfExpired = renewConsentIfExpired,
            expectedScopeKey = expectedScopeKey,
            expectedCatalogRevision = expectedCatalogRevision,
            expectedSelectionEpoch = expectedSelectionEpoch,
        )
    }

    fun launchRenewConsentAndResumeSession(
        sessionId: String,
        permissions: ArtistEnrichmentPermissions? = null,
        expectedScopeKey: String? = null,
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
        allowBroadening: Boolean = false,
    ): Job = coordinatorScope.launch {
        renewConsentAndResumeSession(
            sessionId = sessionId,
            permissions = permissions,
            expectedScopeKey = expectedScopeKey,
            expectedCatalogRevision = expectedCatalogRevision,
            expectedSelectionEpoch = expectedSelectionEpoch,
            allowBroadening = allowBroadening,
        )
    }

    fun launchUndoLocalMerge(
        sessionId: String,
        unitId: String,
        onDone: (ArtistUndoResult) -> Unit = {},
    ): Job = coordinatorScope.launch {
        val result = undoLocalMerge(sessionId, unitId)
        withContext(Dispatchers.Main.immediate) { onDone(result) }
    }

    fun launchApproveProposals(
        sessionId: String,
        approvedUnitIds: Set<String>,
        preferredNames: Map<String, String> = emptyMap(),
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
        expectedScopeKey: String? = null,
        onDone: () -> Unit = {},
    ): Job = coordinatorScope.launch {
        try {
            approveProposals(
                sessionId = sessionId,
                approvedUnitIds = approvedUnitIds,
                preferredNames = preferredNames,
                expectedCatalogRevision = expectedCatalogRevision,
                expectedSelectionEpoch = expectedSelectionEpoch,
                expectedScopeKey = expectedScopeKey,
            )
        } finally {
            withContext(Dispatchers.Main.immediate) { onDone() }
        }
    }

    fun launchRejectAllPendingProposals(sessionId: String): Job =
        coordinatorScope.launch { rejectAllPendingProposals(sessionId) }

    fun launchRetryField(sessionId: String, unitId: String, field: ArtistEnrichmentField): Job =
        coordinatorScope.launch { retryField(sessionId, unitId, field) }

    fun launchCancelSession(sessionId: String): Job =
        coordinatorScope.launch { cancelSession(sessionId) }

    fun launchConfirmManualCandidate(
        sessionId: String,
        unitId: String,
        candidateMbid: String,
        preferredName: String,
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
        expectedScopeKey: String? = null,
        onOutcome: (ArtistDecisionCommitOutcome) -> Unit = {},
    ): Job = coordinatorScope.launch {
        val outcome = try {
            confirmManualCandidateWithOutcome(
                sessionId = sessionId,
                unitId = unitId,
                candidateMbid = candidateMbid,
                preferredName = preferredName,
                expectedCatalogRevision = expectedCatalogRevision,
                expectedSelectionEpoch = expectedSelectionEpoch,
                expectedScopeKey = expectedScopeKey,
            ).second
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ArtistDecisionCommitOutcome.Uncertain("No se pudo confirmar la identidad. Verifica el estado antes de reintentar.")
        }
        withContext(Dispatchers.Main.immediate) { onOutcome(outcome) }
    }

    fun launchConfirmLocalOnly(
        sessionId: String,
        unitId: String,
        preferredName: String? = null,
        onOutcome: (ArtistDecisionCommitOutcome) -> Unit = {},
    ): Job = coordinatorScope.launch {
        val outcome = try {
            confirmLocalOnlyWithOutcome(sessionId, unitId, preferredName).second
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ArtistDecisionCommitOutcome.Uncertain("No se pudo guardar la identidad local. Verifica el estado antes de reintentar.")
        }
        withContext(Dispatchers.Main.immediate) { onOutcome(outcome) }
    }

    fun launchScopedComparisonDiscovery(
        scopeKey: String,
        targetLibraryId: String,
        literalCredits: List<String>,
        sources: List<ArtistBatchSourceContext>,
        permissions: ArtistEnrichmentPermissions,
        catalogueRevision: Long = 0L,
        selectionEpoch: Long = 0L,
        preferredMode: ArtistEnrichmentRunMode = ArtistEnrichmentRunMode.INTELLIGENT,
        onOutcome: (ArtistScopedDiscoveryOutcome) -> Unit = {},
    ): Job = coordinatorScope.launch {
        val outcome = try {
            startOrReuseScopedComparisonUnit(
                scopeKey = scopeKey,
                targetLibraryId = targetLibraryId,
                literalCredits = literalCredits,
                sources = sources,
                permissions = permissions,
                catalogueRevision = catalogueRevision,
                selectionEpoch = selectionEpoch,
                preferredMode = preferredMode,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ArtistScopedDiscoveryOutcome.Rejected("No se pudo completar la consulta acotada. Inténtalo de nuevo.")
        }
        withContext(Dispatchers.Main.immediate) { onOutcome(outcome) }
    }

    fun launchConfirmStandaloneLocalMerge(
        libraryId: String,
        preferredName: String,
        credits: List<ArtistMergeCreditInput>,
        creditAlbums: Map<String, List<String>>,
        catalogueEpoch: Long,
        onDone: (ArtistMergeCommitResult) -> Unit = {},
    ): Job = coordinatorScope.launch {
        val result = try {
            confirmStandaloneLocalMerge(
                libraryId = libraryId,
                preferredName = preferredName,
                credits = credits,
                creditAlbums = creditAlbums,
                catalogueEpoch = catalogueEpoch,
            )
        } catch (cancelled: CancellationException) {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) {
                onDone(ArtistMergeCommitResult.Rejected("Operación cancelada. No se modificó tu biblioteca."))
            }
            throw cancelled
        } catch (_: Exception) {
            ArtistMergeCommitResult.Rejected("No se pudo guardar la unificación local. Inténtalo de nuevo.")
        }
        withContext(Dispatchers.Main.immediate) { onDone(result) }
    }

    fun launchRetryFailedDiscoveryUnits(
        sessionId: String,
        unitIds: List<String>,
        expectedScopeKey: String? = null,
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
        explicitScopedConsent: Boolean = false,
    ): Job = coordinatorScope.launch {
        retryFailedDiscoveryUnits(
            sessionId = sessionId,
            unitIds = unitIds,
            expectedScopeKey = expectedScopeKey,
            expectedCatalogRevision = expectedCatalogRevision,
            expectedSelectionEpoch = expectedSelectionEpoch,
            explicitScopedConsent = explicitScopedConsent,
        )
    }

    fun launchSetFieldExcluded(
        sessionId: String,
        unitId: String,
        field: ArtistEnrichmentField,
        excluded: Boolean,
    ): Job = coordinatorScope.launch { setFieldExcludedByUser(sessionId, unitId, field, excluded) }

    fun launchKeepSeparate(
        libraryId: String,
        leftCredit: String,
        rightCredit: String,
        leftAlbumScope: String = "",
        rightAlbumScope: String = "",
        sessionId: String? = null,
        unitId: String? = null,
        onDone: (Boolean) -> Unit = {},
    ): Job = coordinatorScope.launch {
        val ok = keepSeparate(libraryId, leftCredit, rightCredit, leftAlbumScope, rightAlbumScope, sessionId, unitId)
        withContext(Dispatchers.Main.immediate) { onDone(ok) }
    }

    fun launchDeferUnit(
        sessionId: String,
        unitId: String,
        onDone: (Boolean) -> Unit = {},
    ): Job = coordinatorScope.launch {
        val ok = deferUnit(sessionId, unitId)
        withContext(Dispatchers.Main.immediate) { onDone(ok) }
    }

    fun launchDismissUnit(
        sessionId: String,
        unitId: String,
        onDone: (Boolean) -> Unit = {},
    ): Job = coordinatorScope.launch {
        val ok = dismissUnit(sessionId, unitId)
        withContext(Dispatchers.Main.immediate) { onDone(ok) }
    }

    fun launchStandalonePairDecision(
        scopeKey: String,
        targetLibraryId: String,
        literalCredits: List<String>,
        sources: List<ArtistBatchSourceContext>,
        approval: ArtistEnrichmentUnitApproval,
        catalogueRevision: Long = 0L,
        selectionEpoch: Long = 0L,
        onOutcome: (ArtistDecisionCommitOutcome) -> Unit = {},
    ): Job = coordinatorScope.launch {
        val outcome = try {
            persistStandalonePairDecision(
                scopeKey = scopeKey,
                targetLibraryId = targetLibraryId,
                literalCredits = literalCredits,
                sources = sources,
                approval = approval,
                catalogueRevision = catalogueRevision,
                selectionEpoch = selectionEpoch,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ArtistDecisionCommitOutcome.Uncertain("No se pudo guardar esta decisión. Inténtalo de nuevo.")
        }
        withContext(Dispatchers.Main.immediate) { onOutcome(outcome) }
    }

    fun launchResolveLegacyExclusion(
        libraryId: String,
        legacyTargetKey: String,
        field: ArtistEnrichmentField,
        targetUnitId: String,
        sessionId: String,
    ): Job = coordinatorScope.launch {
        resolveLegacyExclusionToUnit(libraryId, legacyTargetKey, field, targetUnitId, sessionId)
    }

    fun launchDismissLegacyExclusion(
        libraryId: String,
        legacyTargetKey: String,
        field: ArtistEnrichmentField,
        sessionId: String,
    ): Job = coordinatorScope.launch {
        dismissLegacyExclusion(libraryId, legacyTargetKey, field, sessionId)
    }

    private val _state = MutableStateFlow(ArtistEnrichmentSessionSnapshot())
    val state: StateFlow<ArtistEnrichmentSessionSnapshot> = _state.asStateFlow()

    private data class ActiveWorkerHandle(
        val sessionId: String,
        val generation: Long,
        val job: Job,
    )

    @Volatile
    private var cancelledSessionId: String? = null

    @Volatile
    private var activeWorker: ActiveWorkerHandle? = null

    private val observedPageClicks = java.util.concurrent.atomic.AtomicInteger(0)

    private class LocalMergeTransactionAbort(val reasonEs: String) : RuntimeException(reasonEs)

    fun recordPageClick() {
        observedPageClicks.incrementAndGet()
    }

    private fun quotaScopeForArtworkSource(
        source: org.michimusic.mobile.artist.artwork.ArtworkSource,
    ): ArtistProviderQuotaScope = when (source) {
        org.michimusic.mobile.artist.artwork.ArtworkSource.COMMONS_P18,
        org.michimusic.mobile.artist.artwork.ArtworkSource.COMMONS_P180,
        org.michimusic.mobile.artist.artwork.ArtworkSource.COMMONS_CATEGORY,
        org.michimusic.mobile.artist.artwork.ArtworkSource.COMMONS_GALLERY,
        -> ArtistProviderQuotaScope.Commons
        org.michimusic.mobile.artist.artwork.ArtworkSource.WIKIPEDIA_PAGEIMAGE -> ArtistProviderQuotaScope.Wikipedia
        org.michimusic.mobile.artist.artwork.ArtworkSource.OPENVERSE -> ArtistProviderQuotaScope.Openverse
        org.michimusic.mobile.artist.artwork.ArtworkSource.FANART_TV -> ArtistProviderQuotaScope.Fanart
        org.michimusic.mobile.artist.artwork.ArtworkSource.THEAUDIODB -> ArtistProviderQuotaScope.Host("www.theaudiodb.com")
    }

    private suspend fun effectiveQuotaForSession(
        session: ArtistEnrichmentSessionRecord,
        units: List<ArtistEnrichmentUnitRecord>,
    ): Triple<Long, String?, Int> {
        val now = clock()
        val cooldowns = quotaAuthority.activeCooldowns()
        var maxUntil = if (session.quotaRetryAtMs > now) session.quotaRetryAtMs else 0L
        var providerLabel: String? = null
        var deferredCount = 0
        for (unit in units) {
            if (unit.approvalState == ArtistEnrichmentUnitApproval.DISMISSED.name) continue
            val ev = decodeLocalEvidence(unit.localEvidenceJson)
            val fieldQuotaWaiting = unit.bioReason == "QUOTA_WAIT" ||
                unit.portraitReason == "QUOTA_WAIT" ||
                unit.heroReason == "QUOTA_WAIT"
            if (ev.deferredDiscovery || ev.deferredQuotaUntilMs > 0L || fieldQuotaWaiting) {
                deferredCount++
                val scopedDeadline = ev.deferredQuotaProvider?.let { key ->
                    cooldowns[ArtistProviderQuotaScope.fromKey(key)]
                } ?: ev.deferredQuotaUntilMs
                if (scopedDeadline > maxUntil) {
                    maxUntil = scopedDeadline
                    providerLabel = ev.deferredQuotaProvider?.let {
                        ArtistProviderQuotaScope.fromKey(it).displayNameEs
                    }
                }
            }
        }
        if (providerLabel == null && cooldowns.isNotEmpty()) {
            val longest = cooldowns.maxByOrNull { it.value }
            if (longest != null && longest.value > now) {
                maxUntil = maxOf(maxUntil, longest.value)
                providerLabel = longest.key.displayNameEs
            }
        }
        return Triple(maxUntil, providerLabel, deferredCount)
    }

    private suspend fun markUnitDeferredQuota(
        sessionId: String,
        unitId: String,
        scope: ArtistProviderQuotaScope,
        retryAtMs: Long,
        gen: Long,
        deferredDiscovery: Boolean = false,
    ): Boolean {
        val latest = sessionDao.getUnit(sessionId, unitId) ?: return false
        val ev = decodeLocalEvidence(latest.localEvidenceJson)
        val mergedUntil = maxOf(ev.deferredQuotaUntilMs, retryAtMs)
        val patched = latest.copy(
            localEvidenceJson = json.encodeToString(
                ev.copy(
                    deferredQuotaProvider = scope.key,
                    deferredQuotaUntilMs = mergedUntil,
                    deferredDiscovery = ev.deferredDiscovery || deferredDiscovery,
                ),
            ),
            updatedAtMs = clock(),
        )
        return sessionDao.replaceUnitIfGenerationMatches(sessionId, gen, patched)
    }

    private suspend fun clearUnitDeferredQuota(
        sessionId: String,
        unitId: String,
        gen: Long,
        clearDiscovery: Boolean = false,
    ) {
        val latest = sessionDao.getUnit(sessionId, unitId) ?: return
        val ev = decodeLocalEvidence(latest.localEvidenceJson)
        if (!ev.deferredDiscovery && ev.deferredQuotaProvider == null && ev.deferredQuotaUntilMs == 0L) return
        val stillHasQuotaField = latest.bioReason == "QUOTA_WAIT" ||
            latest.portraitReason == "QUOTA_WAIT" ||
            latest.heroReason == "QUOTA_WAIT"
        val nextDiscovery = if (clearDiscovery) false else ev.deferredDiscovery
        val patched = latest.copy(
            localEvidenceJson = json.encodeToString(
                ev.copy(
                    deferredQuotaProvider = if (stillHasQuotaField || nextDiscovery) ev.deferredQuotaProvider else null,
                    deferredQuotaUntilMs = if (stillHasQuotaField || nextDiscovery) ev.deferredQuotaUntilMs else 0L,
                    deferredDiscovery = nextDiscovery,
                ),
            ),
            updatedAtMs = clock(),
        )
        sessionDao.replaceUnitIfGenerationMatches(sessionId, gen, patched)
    }

    private suspend fun <T> withRegisteredWorker(
        sessionId: String,
        generation: Long,
        block: suspend () -> T,
    ): T {
        val currentJob = coroutineContext[Job]
        val handle = currentJob?.let { ActiveWorkerHandle(sessionId, generation, it) }
        if (handle != null) activeWorker = handle
        return try {
            block()
        } finally {
            if (handle != null && activeWorker === handle) activeWorker = null
        }
    }

    private fun albumScopeDigest(albumIds: List<String>): String {
        val canonical = albumIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
            .joinToString("\u0001")
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .take(8)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun contextExclusionKeys(
        credits: List<String>,
        albumIds: List<String>,
        creditAlbums: Map<String, List<String>> = emptyMap(),
    ): Set<String> {
        val wholeScopeHash = albumScopeDigest(albumIds)
        return buildSet {
            credits.forEach { c ->
                val norm = c.trim().lowercase(Locale.ROOT)
                if (norm.isNotEmpty()) {
                    add("ctx:$norm:$wholeScopeHash")
                    val perCreditAlbums = creditAlbums[c]
                    if (!perCreditAlbums.isNullOrEmpty()) {
                        add("ctx:$norm:${albumScopeDigest(perCreditAlbums)}")
                    }
                }
            }
        }
    }

    private fun identityExclusionKeys(identityId: String?, mbid: String?): Set<String> = buildSet {
        if (!identityId.isNullOrBlank()) add("id:$identityId")
        canonicalArtistMbid(mbid)?.let { add("mbid:$it") }
    }

    /**
     * R5.1.5 AUD03 / T16–T17: Strictly matches overlapping `ctx:` keys per EXACT credit using
     * `priorEv.creditTracks[credit]` (never global unit `trackIds`) and rejects transfer when
     * the reused track's embedded artist MBID changed (`MBID A -> MBID B`).
     */
    private suspend fun overlappingCtxExclusionKeys(
        libraryId: String,
        credits: List<String>,
        trackIds: List<String>,
        preloadedUnitsByNormCredit: Map<String, List<ArtistEnrichmentUnitRecord>>? = null,
        creditTracks: Map<String, List<String>> = emptyMap(),
        currentEmbeddedMbids: Set<String> = emptySet(),
    ): Set<String> {
        val normCredits = credits.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
        val unitTrackSet = trackIds.filter { it.isNotBlank() }.toSet()
        if (normCredits.isEmpty() || unitTrackSet.isEmpty()) return emptySet()
        val normCurrentMbids = currentEmbeddedMbids.mapNotNull(::canonicalArtistMbid).toSet()
        val candidateUnits = if (preloadedUnitsByNormCredit != null) {
            normCredits.flatMap { preloadedUnitsByNormCredit[it].orEmpty() }
        } else {
            sessionDao.getUnitsForLibrary(libraryId)
        }
        return buildSet {
            for (prior in candidateUnits) {
                val priorCredits = decodeStringList(prior.creditsJson)
                val matchingCredits = priorCredits.filter { it.trim().lowercase(Locale.ROOT) in normCredits }
                if (matchingCredits.isEmpty()) continue
                val priorEv = decodeLocalEvidence(prior.localEvidenceJson)
                // T16: Reject transfer when embedded artist MBID changed on reused URI/credit!
                val priorMbids = buildSet {
                    canonicalArtistMbid(prior.proposedMbid)?.let(::add)
                    priorEv.embeddedArtistMbids.mapNotNullTo(this, ::canonicalArtistMbid)
                }
                if (normCurrentMbids.isNotEmpty() && priorMbids.isNotEmpty() &&
                    normCurrentMbids.intersect(priorMbids).isEmpty()
                ) {
                    continue
                }
                val priorAlbums = decodeStringList(prior.albumIdsJson)
                if (priorAlbums.isEmpty()) continue
                for (mc in matchingCredits) {
                    val normMc = mc.trim().lowercase(Locale.ROOT)
                    // T17: Prefer exact per-credit trackIds; fall back to unit trackIds only when single-credit.
                    val priorMcTracks = (priorEv.creditTracks[mc]
                        ?: priorEv.creditTracks.entries.firstOrNull { it.key.trim().lowercase(Locale.ROOT) == normMc }?.value
                        ?: if (priorCredits.size == 1) decodeStringList(prior.trackIdsJson) else emptyList())
                        .filter { it.isNotBlank() }
                        .toSet()
                    val currentMcTracks = (creditTracks[mc]
                        ?: creditTracks.entries.firstOrNull { it.key.trim().lowercase(Locale.ROOT) == normMc }?.value
                        ?: if (credits.size == 1) trackIds else emptyList())
                        .filter { it.isNotBlank() }
                        .toSet()
                    if (priorMcTracks.isNotEmpty() && currentMcTracks.isNotEmpty() &&
                        priorMcTracks.intersect(currentMcTracks).isNotEmpty()
                    ) {
                        addAll(contextExclusionKeys(listOf(mc), priorAlbums, priorEv.creditAlbums))
                    }
                }
            }
        }
    }

    private suspend fun propagateCtxExclusionsToIdentity(
        libraryId: String,
        identityId: String?,
        mbid: String?,
        credits: List<String>,
        albumIds: List<String>,
        now: Long,
        creditAlbums: Map<String, List<String>> = emptyMap(),
        trackIds: List<String> = emptyList(),
        creditTracks: Map<String, List<String>> = emptyMap(),
        writeToken: String = "excl_${UUID.randomUUID()}",
    ): List<PropagatedExclusionUndoSnapshot> {
        val targetIdentityKeys = identityExclusionKeys(identityId, mbid)
        if (targetIdentityKeys.isEmpty()) return emptyList()
        val directCtxKeys = contextExclusionKeys(credits, albumIds, creditAlbums)
        val overlapCtxKeys = overlappingCtxExclusionKeys(
            libraryId = libraryId,
            credits = credits,
            trackIds = trackIds,
            creditTracks = creditTracks,
            currentEmbeddedMbids = setOfNotNull(canonicalArtistMbid(mbid)),
        )
        val ctxKeys = (directCtxKeys + overlapCtxKeys).distinct()
        if (ctxKeys.isEmpty()) return emptyList()
        val activeCtx = sessionDao.getFieldExclusionsForTargets(libraryId, ctxKeys)
        if (activeCtx.isEmpty()) return emptyList()
        // R5.1.5 AUD02 / T08–T10: Capture exact pre-state of every destination key BEFORE overwriting,
        // and deduplicate multi-source ctx keys writing to the same (targetKey, field).
        val existingIdStates = sessionDao.getFieldExclusionStatesForTargets(libraryId, targetIdentityKeys.toList())
        val existingByTargetField = existingIdStates.associateBy { it.targetKey to it.field }
        val toWriteByKey = linkedMapOf<Pair<String, String>, ArtistEnrichmentFieldExclusionRecord>()
        val destPreRecorded = mutableSetOf<Pair<String, String>>()
        val undoSnapshots = mutableListOf<PropagatedExclusionUndoSnapshot>()
        for (rec in activeCtx) {
            val latestExplicitReenable = existingIdStates
                .filter { it.field == rec.field && !it.excluded }
                .maxByOrNull { it.updatedAtMs }
            val supersededByReenable = latestExplicitReenable != null && latestExplicitReenable.updatedAtMs > rec.updatedAtMs
            val writtenTs = maxOf(now, rec.updatedAtMs)
            if (!supersededByReenable) {
                targetIdentityKeys.forEach { idKey ->
                    val destPair = idKey to rec.field
                    val priorDest = existingByTargetField[destPair]
                    // T08: If destination already holds identical active=true, excluded=true, skip fictitious write!
                    val alreadyIdentical = priorDest != null && priorDest.active && priorDest.excluded
                    if (!alreadyIdentical && destPreRecorded.add(destPair)) {
                        toWriteByKey[destPair] = ArtistEnrichmentFieldExclusionRecord(
                            libraryId = libraryId,
                            targetKey = idKey,
                            field = rec.field,
                            excluded = true,
                            updatedAtMs = writtenTs,
                            active = true,
                        )
                        undoSnapshots += PropagatedExclusionUndoSnapshot(
                            field = rec.field,
                            migratedTargetKey = idKey,
                            sourceCtxKey = rec.targetKey,
                            ctxUpdatedAtMs = rec.updatedAtMs,
                            writtenAtMs = writtenTs,
                            existedBefore = priorDest != null,
                            priorExcluded = priorDest?.excluded ?: false,
                            priorActive = priorDest?.active ?: false,
                            priorUpdatedAtMs = priorDest?.updatedAtMs ?: 0L,
                            writeToken = writeToken,
                            ctxPriorExcluded = rec.excluded,
                            ctxPriorActive = rec.active,
                        )
                    } else if (alreadyIdentical && destPreRecorded.add(destPair)) {
                        // Still track source ctx deactivation so undo restores the ctx row cleanly without touching dest.
                        undoSnapshots += PropagatedExclusionUndoSnapshot(
                            field = rec.field,
                            migratedTargetKey = "",
                            sourceCtxKey = rec.targetKey,
                            ctxUpdatedAtMs = rec.updatedAtMs,
                            writtenAtMs = writtenTs,
                            existedBefore = true,
                            priorExcluded = true,
                            priorActive = true,
                            priorUpdatedAtMs = priorDest.updatedAtMs,
                            writeToken = writeToken,
                            ctxPriorExcluded = rec.excluded,
                            ctxPriorActive = rec.active,
                        )
                    }
                }
            }
            // Deactivate migrated ctx: rows so later re-enabling cannot resurrect them.
            toWriteByKey[rec.targetKey to rec.field] = rec.copy(excluded = false, active = false, updatedAtMs = writtenTs)
        }
        if (toWriteByKey.isNotEmpty()) {
            sessionDao.upsertFieldExclusions(toWriteByKey.values.toList())
        }
        return undoSnapshots
    }

    /** Tracks whether the given session row still owns the active generation. */
    private suspend fun isGenerationCurrent(sessionId: String, expectedGeneration: Long): Boolean {
        if (cancelledSessionId == sessionId) return false
        return sessionDao.getSession(sessionId)?.workerGeneration == expectedGeneration
    }

    private fun rootMatchesSession(session: ArtistEnrichmentSessionRecord): Boolean =
        session.rootSourceId == "local" ||
            rootStampProvider()?.let {
                it.sourceId == session.rootSourceId && it.epoch == session.rootEpoch
            } == true

    private suspend fun loadExcludedFieldsForTarget(
        libraryId: String?,
        identityId: String?,
        mbid: String?,
        credits: List<String>,
        albumIds: List<String> = emptyList(),
        creditAlbums: Map<String, List<String>> = emptyMap(),
        trackIds: List<String> = emptyList(),
        preloadedUnitsByNormCredit: Map<String, List<ArtistEnrichmentUnitRecord>>? = null,
        creditTracks: Map<String, List<String>> = emptyMap(),
        currentEmbeddedMbids: Set<String> = emptySet(),
    ): Set<ArtistEnrichmentField> {
        if (libraryId.isNullOrBlank()) return emptySet()
        val idKeys = identityExclusionKeys(identityId, mbid)
        val ctxKeys = contextExclusionKeys(credits, albumIds, creditAlbums) +
            overlappingCtxExclusionKeys(
                libraryId = libraryId,
                credits = credits,
                trackIds = trackIds,
                preloadedUnitsByNormCredit = preloadedUnitsByNormCredit,
                creditTracks = creditTracks,
                currentEmbeddedMbids = currentEmbeddedMbids,
            )
        val keys = idKeys + ctxKeys
        if (keys.isEmpty()) return emptySet()
        // R514-AUD03: Read both active exclusions (excluded=true) and explicit re-enables (excluded=false).
        // Never reads bare `credit:` keys globally!
        val states = sessionDao.getFieldExclusionStatesForTargets(libraryId, keys.toList())
        if (states.isEmpty()) return emptySet()
        return states.groupBy { it.field }.mapNotNull { (fieldName, rows) ->
            val field = runCatching { ArtistEnrichmentField.valueOf(fieldName) }.getOrNull() ?: return@mapNotNull null
            val winning = rows.maxWithOrNull(
                compareBy<ArtistEnrichmentFieldExclusionRecord>(
                    { it.updatedAtMs },
                    { if (it.targetKey in idKeys) 1 else 0 },
                    { if (it.excluded) 1 else 0 },
                ),
            )
            field.takeIf { winning?.excluded == true }
        }.toSet()
    }

    /**
     * R514-AUD03: Reconciles historical bare `credit:<norm>` exclusions per library.
     * - Unambiguous match (1 unique identity/MBID OR 1 unique album-set): migrates safely to `id:`/`mbid:`/`ctx:`
     *   (respecting newer explicit re-enables) and deactivates the legacy `credit:` row.
     * - Ambiguous (2+ distinct identities or homonym album sets) or unmatched: leaves `credit:` untouched
     *   (`active=1, excluded=1`, NEVER read globally) so the UI exposes a discreet review card (`X12`).
     */
    private suspend fun reconcileLegacyCreditExclusions(libraryIds: Set<String>) {
        val now = clock()
        for (libId in libraryIds) {
            if (libId.isBlank()) continue
            val legacyRows = sessionDao.getActiveLegacyCreditExclusions(libId)
            if (legacyRows.isEmpty()) continue
            val libUnits = sessionDao.getUnitsForLibrary(libId)
            for (legacy in legacyRows) {
                val normCredit = legacy.targetKey.removePrefix("credit:").trim().lowercase(Locale.ROOT)
                if (normCredit.isEmpty()) continue
                val matchingUnits = libUnits.filter { u ->
                    decodeStringList(u.creditsJson).any { it.trim().lowercase(Locale.ROOT) == normCredit }
                }
                if (matchingUnits.isEmpty()) continue
                // R5.1.5 AUD03 / T18–T19: Only auto-migrate when evidence is contemporary to the legacy exclusion
                // (never allow a newer post-exclusion association/identity to backfill an older credit-only preference).
                val hasContemporaryEvidence = matchingUnits.all { u -> u.updatedAtMs <= legacy.updatedAtMs }
                if (!hasContemporaryEvidence) continue
                val distinctIdentities = matchingUnits
                    .mapNotNull { u ->
                        val id = u.identityId?.takeIf { it.isNotBlank() }
                        val mb = canonicalArtistMbid(u.proposedMbid)
                        if (id != null || mb != null) id to mb else null
                    }
                    .distinct()
                val distinctAlbumSets = matchingUnits
                    .map { decodeStringList(it.albumIdsJson).filter { a -> a.isNotBlank() }.distinct().sorted() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                val unambiguousIdentity = distinctIdentities.size == 1 &&
                    matchingUnits.all { u ->
                        val id = u.identityId?.takeIf { it.isNotBlank() }
                        val mb = canonicalArtistMbid(u.proposedMbid)
                        (id to mb) == distinctIdentities.single()
                    }
                val unambiguousAlbumCtx = distinctIdentities.isEmpty() && distinctAlbumSets.size == 1
                val targetKeys = when {
                    unambiguousIdentity -> {
                        val (id, mb) = distinctIdentities.single()
                        identityExclusionKeys(id, mb)
                    }
                    unambiguousAlbumCtx -> {
                        val sampleCredit = decodeStringList(matchingUnits.first().creditsJson)
                            .firstOrNull { it.trim().lowercase(Locale.ROOT) == normCredit }
                            ?: normCredit
                        contextExclusionKeys(listOf(sampleCredit), distinctAlbumSets.single())
                    }
                    else -> emptySet()
                }
                if (targetKeys.isEmpty()) continue
                val existingStates = sessionDao.getFieldExclusionStatesForTargets(libId, targetKeys.toList())
                val newerReenable = existingStates
                    .filter { it.field == legacy.field && !it.excluded }
                    .maxByOrNull { it.updatedAtMs }
                val toWrite = mutableListOf<ArtistEnrichmentFieldExclusionRecord>()
                if (newerReenable == null || newerReenable.updatedAtMs < legacy.updatedAtMs) {
                    targetKeys.forEach { tKey ->
                        toWrite += ArtistEnrichmentFieldExclusionRecord(
                            libraryId = libId,
                            targetKey = tKey,
                            field = legacy.field,
                            excluded = true,
                            updatedAtMs = legacy.updatedAtMs,
                            active = true,
                        )
                    }
                }
                toWrite += legacy.copy(excluded = false, active = false, updatedAtMs = now)
                sessionDao.upsertFieldExclusions(toWrite)
            }
        }
    }

    private suspend fun pendingLegacyExclusionReviews(libraryIds: Set<String>): List<ArtistLegacyFieldExclusionReview> {
        return buildList {
            for (libId in libraryIds.filter { it.isNotBlank() }.sorted()) {
                for (row in sessionDao.getActiveLegacyCreditExclusions(libId)) {
                    val field = runCatching { ArtistEnrichmentField.valueOf(row.field) }.getOrNull() ?: continue
                    add(
                        ArtistLegacyFieldExclusionReview(
                            libraryId = libId,
                            targetKey = row.targetKey,
                            creditDisplay = row.targetKey.removePrefix("credit:").trim(),
                            field = field,
                            updatedAtMs = row.updatedAtMs,
                        ),
                    )
                }
            }
        }
    }

    suspend fun resolveLegacyExclusionToUnit(
        libraryId: String,
        legacyTargetKey: String,
        field: ArtistEnrichmentField,
        targetUnitId: String,
        sessionId: String,
    ): ArtistEnrichmentSessionSnapshot {
        val now = clock()
        val unit = sessionDao.getUnit(sessionId, targetUnitId)
        val legacy = sessionDao.getActiveLegacyCreditExclusions(libraryId)
            .firstOrNull { it.targetKey == legacyTargetKey && it.field == field.name }
        if (unit != null && legacy != null && unit.libraryId == libraryId) {
            val ev = decodeLocalEvidence(unit.localEvidenceJson)
            val idKeys = identityExclusionKeys(unit.identityId, unit.proposedMbid)
            val ctxKeys = contextExclusionKeys(
                decodeStringList(unit.creditsJson),
                decodeStringList(unit.albumIdsJson),
                ev.creditAlbums,
            )
            val targetKeys = if (idKeys.isNotEmpty()) idKeys else ctxKeys
            if (targetKeys.isNotEmpty()) {
                val writes = targetKeys.map { tKey ->
                    ArtistEnrichmentFieldExclusionRecord(
                        libraryId = libraryId,
                        targetKey = tKey,
                        field = field.name,
                        excluded = true,
                        updatedAtMs = now,
                        active = true,
                    )
                } + legacy.copy(excluded = false, active = false, updatedAtMs = now)
                sessionDao.upsertFieldExclusions(writes)
                when (field) {
                    ArtistEnrichmentField.BIOGRAPHY -> sessionDao.setBioExcluded(sessionId, targetUnitId, true, now)
                    ArtistEnrichmentField.PORTRAIT -> sessionDao.setPortraitExcluded(sessionId, targetUnitId, true, now)
                    ArtistEnrichmentField.HERO -> sessionDao.setHeroExcluded(sessionId, targetUnitId, true, now)
                }
            }
        }
        val session = sessionDao.getSession(sessionId) ?: return _state.value
        return publish(session, "Exclusión histórica aplicada solo al artista seleccionado.", isBusy = singleFlight.isLocked)
    }

    suspend fun dismissLegacyExclusion(
        libraryId: String,
        legacyTargetKey: String,
        field: ArtistEnrichmentField,
        sessionId: String,
    ): ArtistEnrichmentSessionSnapshot {
        val now = clock()
        val legacy = sessionDao.getActiveLegacyCreditExclusions(libraryId)
            .firstOrNull { it.targetKey == legacyTargetKey && it.field == field.name }
        if (legacy != null) {
            sessionDao.upsertFieldExclusions(
                listOf(legacy.copy(excluded = false, active = false, updatedAtMs = now)),
            )
        }
        val session = sessionDao.getSession(sessionId) ?: return _state.value
        return publish(session, "Exclusión histórica descartada.", isBusy = singleFlight.isLocked)
    }

    /**
     * R514-AUD02: Reconciles any local-merge unit whose `mergeJournalId` is missing or stale
     * using the durable `localMergeOperationId` stored inside the journal. Never guesses when ambiguous.
     */
    suspend fun reconcileLocalMergeUnits(sessionId: String) {
        val session = sessionDao.getSession(sessionId) ?: return
        val units = sessionDao.getUnitsForSessionTx(sessionId)
        val mergeCoord = ArtistIdentityMergeCoordinator(dao = identityDao, enrichmentDao = enrichmentDao, clock = clock)
        val journalsByLib = mutableMapOf<String, List<org.michimusic.data.artist.ArtistIdentityMergeJournalRecord>>()
        val now = clock()
        var mutatedAny = false
        for (unit in units) {
            val isLocalUnit = unit.evidenceLevel == ArtistIdentityEvidenceLevel.LOCAL_ONLY.name &&
                unit.proposedMbid == null
            if (!isLocalUnit) continue
            val libId = unit.libraryId ?: continue
            val ev = decodeLocalEvidence(unit.localEvidenceJson)
            val journals = journalsByLib.getOrPut(libId) { identityDao.getJournalForLibrary(libId) }
            val currentJournal = ev.mergeJournalId?.let { jId -> journals.firstOrNull { it.journalId == jId } }
            val opMatches = ev.localMergeOperationId?.let { opId ->
                journals.filter { it.status == "APPLIED" && mergeCoord.readOperationId(it) == opId }
            }.orEmpty()

            val currentJournalOpId = currentJournal?.let { mergeCoord.readOperationId(it) }
            val currentJournalMatchesOp = currentJournal != null &&
                currentJournal.status == "APPLIED" &&
                (ev.localMergeOperationId == null || currentJournalOpId == ev.localMergeOperationId)
            if (currentJournalMatchesOp) continue

            if (opMatches.size == 1) {
                val matched = opMatches.single()
                if (sessionDao.replaceUnitIfGenerationMatches(
                        sessionId,
                        session.workerGeneration,
                        unit.copy(
                            approvalState = ArtistEnrichmentUnitApproval.APPLIED.name,
                            classification = ArtistIdentityResolutionClass.SOLO_LOCAL.name,
                            identityId = matched.targetIdentityId,
                            explanationEs = "Unificación local recuperada y enlazada al diario (${decodeStringList(unit.creditsJson).size} grafías).",
                            localEvidenceJson = json.encodeToString(ev.copy(mergeJournalId = matched.journalId)),
                            updatedAtMs = now,
                        ),
                    )
                ) {
                    mutatedAny = true
                }
            } else if (unit.approvalState == ArtistEnrichmentUnitApproval.APPLIED.name &&
                !currentJournalMatchesOp
            ) {
                // R514-AUD02 (DeepSeek P1): Never leave a unit APPLIED when its journal is missing, undone,
                // or belongs to a different localMergeOperationId.
                if (sessionDao.replaceUnitIfGenerationMatches(
                        sessionId,
                        session.workerGeneration,
                        unit.copy(
                            approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                            explanationEs = "Unificación local pendiente de revisar conflicto: diario no coincide o no está disponible.",
                            localEvidenceJson = json.encodeToString(ev.copy(mergeJournalId = null)),
                            updatedAtMs = now,
                        ),
                    )
                ) {
                    mutatedAny = true
                }
            }
        }
        // R5.1.5 AUD02 / T12: Recompute and persist session status whenever reconciliation changes units
        // (e.g. a COMPLETED session must reopen to AWAITING_APPROVAL when a unit reverts to PENDING).
        if (mutatedAny) {
            val latest = sessionDao.getSession(sessionId) ?: session
            val next = computeTerminalOrWaitingStatus(sessionId, latest)
            if (latest.status != next.name &&
                latest.status !in setOf(
                    ArtistEnrichmentSessionStatus.CANCELLED.name,
                    ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                )
            ) {
                sessionDao.updateSessionStatus(sessionId, next.name, latest.workerGeneration, now)
            }
        }
    }

    /** Restores the latest persisted session for [scopeKey] with ZERO network traffic (E34). */
    suspend fun restoreSession(scopeKey: String): ArtistEnrichmentSessionSnapshot {
        val record0 = sessionDao.latestSessionForScope(scopeKey) ?: return ArtistEnrichmentSessionSnapshot(
            scopeKey = scopeKey,
        ).also { _state.value = it }
        reconcileLocalMergeUnits(record0.sessionId)
        val record = sessionDao.getSession(record0.sessionId) ?: record0
        val rawUnits = sessionDao.getUnits(record.sessionId)
        reconcileLegacyCreditExclusions(rawUnits.mapNotNull { it.libraryId }.toSet())
        val units = rawUnits.map { it.toState() }
        val rootChanged = !rootMatchesSession(record)
        val nonTerminal = record.status in setOf(
            ArtistEnrichmentSessionStatus.AWAITING_APPROVAL.name,
            ArtistEnrichmentSessionStatus.PAUSED_NETWORK.name,
            ArtistEnrichmentSessionStatus.PAUSED_QUOTA.name,
            ArtistEnrichmentSessionStatus.PAUSED_STORAGE.name,
            ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
        )
        val consentExpired = nonTerminal && !rootChanged && clock() >= record.consentExpiresAtMs
        val scopeInvalidated = record.status == ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name &&
            !rootChanged && !consentExpired
        val (quotaUntil, quotaProviderEs, deferredCount) = effectiveQuotaForSession(record, rawUnits)
        val pendingLegacy = pendingLegacyExclusionReviews(rawUnits.mapNotNull { it.libraryId }.toSet())
        val snapshot = record.toSnapshot(
            units,
            isBusy = false,
            requiresConsentRenewal = consentExpired,
            requiresScopeReapproval = scopeInvalidated,
            foreignLibraryRejected = record.status == ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name && rootChanged,
            effectiveQuotaUntilMs = quotaUntil,
            activeQuotaProviderEs = quotaProviderEs,
            deferredTasksCount = deferredCount,
            pendingLegacyExclusions = pendingLegacy,
        )
        _state.value = snapshot
        return snapshot
    }

    /** Starts a fresh series for the given real scanned catalogue scope (single-flight, E29). */
    suspend fun startSession(
        scopeKey: String,
        mode: ArtistEnrichmentRunMode,
        permissions: ArtistEnrichmentPermissions,
        sources: List<ArtistBatchSourceContext>,
        catalogueRevision: Long = 0L,
        selectionEpoch: Long = 0L,
        noticeOverride: String? = null,
        forceNew: Boolean = false,
    ): ArtistEnrichmentSessionSnapshot {
        if (!singleFlight.tryLock()) {
            // Double-tap / second entry joins the active session for the same scope instead of duplicating.
            val active = _state.value
            return if (active.scopeKey == scopeKey || active.sessionId == null) active else restoreSession(scopeKey)
        }
        try {
            // R5.1.5 R02 / D04 / P05: Inspect ALL non-terminal sessions (no LIMIT 20 truncation!)
            // across modes and scopes (`All` vs `One`). Reuse identical active sessions, and expose
            // an explicit conflict descriptor when an overlapping session uses a different mode/scope.
            val terminalStatuses = listOf(
                ArtistEnrichmentSessionStatus.IDLE.name,
                ArtistEnrichmentSessionStatus.COMPLETED.name,
                ArtistEnrichmentSessionStatus.CANCELLED.name,
            )
            val requestedKeys = sources.mapNotNull { src ->
                val lib = src.libraryId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                lib to src.literalCredit.trim()
            }.toSet()
            val allActiveOrRecoverable = sessionDao.activeOrRecoverableSessions(terminalStatuses)
            val overlappingSessions = allActiveOrRecoverable.filter { candidate ->
                candidate.libraryScopeKey == scopeKey || (
                    requestedKeys.isNotEmpty() &&
                        sessionDao.getUnits(candidate.sessionId).any { u ->
                            val uLib = u.libraryId ?: return@any false
                            decodeStringList(u.creditsJson).any { c -> (uLib to c.trim()) in requestedKeys }
                        }
                )
            }
            if (!forceNew) {
                val exactMatch = overlappingSessions.firstOrNull {
                    it.libraryScopeKey == scopeKey && it.mode == mode.name
                }
                val sameModeOverlap = overlappingSessions.firstOrNull { it.mode == mode.name }
                val existingSameMode = exactMatch ?: sameModeOverlap
                if (existingSameMode != null && existingSameMode.libraryScopeKey == scopeKey) {
                    val nowCheck = clock()
                    val rootNow = rootStampProvider()
                    val sameRoot = existingSameMode.rootSourceId == "local" ||
                        (rootNow != null && rootNow.sourceId == existingSameMode.rootSourceId && rootNow.epoch == existingSameMode.rootEpoch)
                    if (!sameRoot) {
                        sessionDao.updateSessionStatus(
                            existingSameMode.sessionId,
                            ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                            existingSameMode.workerGeneration,
                            nowCheck,
                        )
                        return publish(
                            sessionDao.getSession(existingSameMode.sessionId) ?: existingSameMode,
                            "La raíz musical cambió. Revisa el alcance antes de continuar.",
                            isBusy = false,
                            requiresScopeReapproval = true,
                        )
                    }
                    if (nowCheck >= existingSameMode.consentExpiresAtMs) {
                        sessionDao.updateSessionStatus(
                            existingSameMode.sessionId,
                            ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                            existingSameMode.workerGeneration,
                            nowCheck,
                        )
                        return publish(
                            sessionDao.getSession(existingSameMode.sessionId) ?: existingSameMode,
                            "La autorización de esta sesión caducó. Renueva el permiso para continuar sin duplicar el trabajo.",
                            isBusy = false,
                            requiresConsentRenewal = true,
                        )
                    }
                    return publish(existingSameMode, noticeOverride ?: "Sesión existente recuperada para este alcance.", isBusy = false)
                }
                val conflicting = overlappingSessions.firstOrNull()
                if (conflicting != null) {
                    val existingUnits = sessionDao.getUnits(conflicting.sessionId).map { it.toState() }
                    val pendingCount = existingUnits.count {
                        it.isReliableProposal || it.isLocalVariantProposal || it.isExceptionForReview
                    }
                    val existingMode = runCatching { ArtistEnrichmentRunMode.valueOf(conflicting.mode) }
                        .getOrDefault(ArtistEnrichmentRunMode.INTELLIGENT)
                    val scopeChanged = conflicting.libraryScopeKey != scopeKey
                    val conflictReason = when {
                        scopeChanged -> "Ya hay una revisión abierta con un alcance distinto (${conflicting.libraryScopeKey})."
                        else -> "Ya hay una revisión abierta en modo ${existingMode.labelEs}."
                    }
                    val conflict = ArtistPendingScopeConflict(
                        existingSessionId = conflicting.sessionId,
                        existingScopeKey = conflicting.libraryScopeKey,
                        existingMode = existingMode,
                        requestedScopeKey = scopeKey,
                        requestedMode = mode,
                        pendingDecisionsCount = pendingCount,
                        reasonEs = conflictReason,
                    )
                    return publish(
                        conflicting,
                        conflictReason,
                        isBusy = false,
                        pendingScopeConflict = conflict,
                    )
                }
            } else {
                // P05: Explicitly starting a new review cleanly retires overlapping non-terminal sessions
                // while preserving all already-applied identities in Room.
                val retireNow = clock()
                for (prior in overlappingSessions) {
                    val priorGen = prior.workerGeneration
                    sessionDao.bumpWorkerGeneration(prior.sessionId, priorGen, retireNow)
                    val bumpedPrior = sessionDao.getSession(prior.sessionId) ?: prior
                    sessionDao.updateSessionStatus(
                        prior.sessionId,
                        ArtistEnrichmentSessionStatus.CANCELLED.name,
                        bumpedPrior.workerGeneration,
                        retireNow,
                    )
                    val handle = activeWorker
                    if (handle != null && handle.sessionId == prior.sessionId && handle.generation == priorGen) {
                        handle.job.cancel()
                        if (activeWorker === handle) activeWorker = null
                    }
                }
            }
            val now = clock()
            val root = rootStampProvider()
            val sessionId = "aes_${UUID.randomUUID()}"
            cancelledSessionId = null
            observedPageClicks.set(0)

            val session = ArtistEnrichmentSessionRecord(
                sessionId = sessionId,
                libraryScopeKey = scopeKey,
                mode = mode.name,
                allowIdentifyPending = permissions.allowIdentifyPending && mode != ArtistEnrichmentRunMode.UNIFY &&
                    mode != ArtistEnrichmentRunMode.DOWNLOAD && mode != ArtistEnrichmentRunMode.UPDATE &&
                    mode != ArtistEnrichmentRunMode.REPAIR,
                allowSendTitlesForDisambiguation = permissions.allowSendTitlesForDisambiguation,
                allowBiography = permissions.allowBiography && mode != ArtistEnrichmentRunMode.IDENTIFY &&
                    mode != ArtistEnrichmentRunMode.UNIFY,
                allowPortrait = permissions.allowPortrait && mode != ArtistEnrichmentRunMode.IDENTIFY &&
                    mode != ArtistEnrichmentRunMode.UNIFY,
                allowHero = permissions.allowHero && mode != ArtistEnrichmentRunMode.IDENTIFY &&
                    mode != ArtistEnrichmentRunMode.UNIFY,
                rootSourceId = root?.sourceId ?: "local",
                rootEpoch = root?.epoch ?: 0L,
                catalogRevision = catalogueRevision,
                selectionEpoch = selectionEpoch,
                status = ArtistEnrichmentSessionStatus.PLANNING.name,
                approvalCount = 0,
                consentIssuedAtMs = now,
                consentExpiresAtMs = now + consentTtlMs,
                quotaRetryAtMs = 0L,
                workerGeneration = 1L,
                createdAtMs = now,
                updatedAtMs = now,
            )

            reconcileLegacyCreditExclusions(
                sources.mapNotNull { it.libraryId?.takeIf { id -> id.isNotBlank() && id != "SCOPE_ALL" } }.toSet(),
            )
            val initialUnits = buildInventoryUnits(sessionId, session, sources, now)
            sessionDao.replaceSessionAndUnits(session, initialUnits)
            publish(session, noticeOverride, isBusy = true)

            return withRegisteredWorker(sessionId, session.workerGeneration) {
                executeSessionInternal(session, mode)
            }
        } finally {
            singleFlight.unlock()
        }
    }

    /**
     * Resumes only pending/paused work using the persisted session state (E30, E31, E32, E34, E62).
     * Never silently renews expired consent: callers must opt in explicitly via
     * [renewConsentAndResumeSession] after the user reviews the scope.
     */
    suspend fun resumeSession(
        sessionId: String,
        renewConsentIfExpired: Boolean = false,
        expectedScopeKey: String? = null,
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
        currentTrackIdsByUnit: Map<String, Set<String>>? = null,
    ): ArtistEnrichmentSessionSnapshot {
        if (!singleFlight.tryLock()) return _state.value
        try {
            var session = sessionDao.getSession(sessionId) ?: return _state.value
            val now = clock()
            // 1. Foreign library or changed music root -> reject strictly without network/writes (AE-AUD04 / E32).
            if ((expectedScopeKey != null && expectedScopeKey != session.libraryScopeKey) ||
                !rootMatchesSession(session)
            ) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(
                    sessionDao.getSession(sessionId) ?: session.copy(
                        status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                        updatedAtMs = now,
                    ),
                    "La sesión pertenece a otra biblioteca o cambió la raíz musical. No se modificó ningún dato.",
                    isBusy = false,
                    foreignLibraryRejected = true,
                )
            }
            // 2. Changed catalogue revision, selection epoch, or pending proposal track set -> require re-approval (E31, E58).
            val revChanged = (expectedCatalogRevision != null && expectedCatalogRevision != session.catalogRevision) ||
                (expectedSelectionEpoch != null && expectedSelectionEpoch != session.selectionEpoch)
            val pendingTrackSetChanged = if (currentTrackIdsByUnit != null) {
                sessionDao.getUnits(sessionId).any { u ->
                    val isPendingProp = u.classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA.name &&
                        u.approvalState == ArtistEnrichmentUnitApproval.PENDING.name
                    val expectedTracks = decodeStringList(u.trackIdsJson).toSet()
                    val liveTracks = currentTrackIdsByUnit[u.unitId]
                    isPendingProp && liveTracks != null && liveTracks != expectedTracks
                }
            } else false
            if (revChanged || pendingTrackSetChanged) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(
                    sessionDao.getSession(sessionId) ?: session.copy(
                        status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                        updatedAtMs = now,
                    ),
                    "El conjunto de canciones o la selección cambió. Revisa el alcance antes de continuar.",
                    isBusy = false,
                    requiresScopeReapproval = true,
                )
            }
            // 3. Expired consent MUST NOT be renewed silently (AE-AUD04 / E31 / E62).
            // Checked BEFORE quota wait so requiresConsentRenewal is never masked by an active quota window.
            if (now >= session.consentExpiresAtMs) {
                if (!renewConsentIfExpired) {
                    sessionDao.updateSessionStatus(
                        sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                        session.workerGeneration, now,
                    )
                    return publish(
                        sessionDao.getSession(sessionId) ?: session.copy(
                            status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                            updatedAtMs = now,
                        ),
                        "La autorización de esta serie caducó. Revisa el alcance y renueva explícitamente para continuar los pendientes.",
                        isBusy = false,
                        requiresConsentRenewal = true,
                    )
                }
                val renewed = sessionDao.renewConsentAndBumpGeneration(
                    sessionId, now, now + consentTtlMs, session.workerGeneration, now,
                )
                if (renewed != 1) return _state.value
                session = sessionDao.getSession(sessionId) ?: return _state.value
            } else {
                val bumped = sessionDao.bumpWorkerGeneration(sessionId, session.workerGeneration, now)
                if (bumped != 1) return _state.value
                session = sessionDao.getSession(sessionId) ?: return _state.value
            }
            // R514-AUD02 / AUD03: Reconcile any interrupted local merges and historical legacy exclusions before resuming.
            reconcileLocalMergeUnits(sessionId)
            reconcileLegacyCreditExclusions(sessionDao.getUnits(sessionId).mapNotNull { it.libraryId }.toSet())
            // DeepSeek #8: only clear cancellation if the latest session row isn't superseded by a newer cancel.
            if (cancelledSessionId == sessionId) {
                val latestCheck = sessionDao.getSession(sessionId)
                if (latestCheck != null && latestCheck.workerGeneration == session.workerGeneration) {
                    cancelledSessionId = null
                } else {
                    return _state.value
                }
            }
            val mode = runCatching { ArtistEnrichmentRunMode.valueOf(session.mode) }
                .getOrDefault(ArtistEnrichmentRunMode.INTELLIGENT)
            return withRegisteredWorker(sessionId, session.workerGeneration) {
                executeSessionInternal(session, mode)
            }
        } finally {
            singleFlight.unlock()
        }
    }

    /** Explicit consent renewal MUST NOT silently adopt a different catalogRevision, selectionEpoch, or root (DeepSeek P1/P3). */
    suspend fun renewConsentAndResumeSession(
        sessionId: String,
        permissions: ArtistEnrichmentPermissions? = null,
        expectedScopeKey: String? = null,
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
        currentTrackIdsByUnit: Map<String, Set<String>>? = null,
        allowBroadening: Boolean = false,
    ): ArtistEnrichmentSessionSnapshot {
        if (!singleFlight.tryLock()) return _state.value
        try {
            var session = sessionDao.getSession(sessionId) ?: return _state.value
            val now = clock()
            if ((expectedScopeKey != null && expectedScopeKey != session.libraryScopeKey) ||
                !rootMatchesSession(session)
            ) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(
                    sessionDao.getSession(sessionId) ?: session.copy(
                        status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                        updatedAtMs = now,
                    ),
                    "La biblioteca o raíz musical cambió. Inicia una serie nueva para este catálogo.",
                    isBusy = false,
                    foreignLibraryRejected = true,
                )
            }
            val revChanged = (expectedCatalogRevision != null && expectedCatalogRevision != session.catalogRevision) ||
                (expectedSelectionEpoch != null && expectedSelectionEpoch != session.selectionEpoch)
            val pendingTrackSetChanged = if (currentTrackIdsByUnit != null) {
                sessionDao.getUnits(sessionId).any { u ->
                    val isPendingProp = u.classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA.name &&
                        u.approvalState == ArtistEnrichmentUnitApproval.PENDING.name
                    val expectedTracks = decodeStringList(u.trackIdsJson).toSet()
                    val liveTracks = currentTrackIdsByUnit[u.unitId]
                    isPendingProp && liveTracks != null && liveTracks != expectedTracks
                }
            } else false
            if (revChanged || pendingTrackSetChanged) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(
                    sessionDao.getSession(sessionId) ?: session.copy(
                        status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                        updatedAtMs = now,
                    ),
                    "El catálogo o la selección cambiaron. Inicia una revisión actualizada antes de continuar.",
                    isBusy = false,
                    requiresScopeReapproval = true,
                )
            }
            val mode = runCatching { ArtistEnrichmentRunMode.valueOf(session.mode) }
                .getOrDefault(ArtistEnrichmentRunMode.INTELLIGENT)
            if (permissions != null) {
                val effIdentify = permissions.allowIdentifyPending && mode != ArtistEnrichmentRunMode.UNIFY &&
                    mode != ArtistEnrichmentRunMode.DOWNLOAD && mode != ArtistEnrichmentRunMode.UPDATE &&
                    mode != ArtistEnrichmentRunMode.REPAIR
                val effSendTitles = permissions.allowSendTitlesForDisambiguation
                val effBio = permissions.allowBiography && mode != ArtistEnrichmentRunMode.IDENTIFY &&
                    mode != ArtistEnrichmentRunMode.UNIFY
                val effPortrait = permissions.allowPortrait && mode != ArtistEnrichmentRunMode.IDENTIFY &&
                    mode != ArtistEnrichmentRunMode.UNIFY
                val effHero = permissions.allowHero && mode != ArtistEnrichmentRunMode.IDENTIFY &&
                    mode != ArtistEnrichmentRunMode.UNIFY
                val broadened = (effIdentify && !session.allowIdentifyPending) ||
                    (effSendTitles && !session.allowSendTitlesForDisambiguation) ||
                    (effBio && !session.allowBiography) ||
                    (effPortrait && !session.allowPortrait) ||
                    (effHero && !session.allowHero)
                if (broadened && !allowBroadening) {
                    return publish(
                        session,
                        "Los permisos seleccionados amplían el alcance autorizado anteriormente. Confirma explícitamente la ampliación antes de renovar.",
                        isBusy = false,
                        requiresConsentRenewal = true,
                    )
                }
            }
            val renewed = sessionDao.renewConsentAndUpdateContext(
                sessionId = sessionId,
                issuedAtMs = now,
                expiresAtMs = now + consentTtlMs,
                catalogRevision = session.catalogRevision,
                selectionEpoch = session.selectionEpoch,
                expectedGeneration = session.workerGeneration,
                updatedAtMs = now,
            )
            if (renewed != 1) return _state.value
            session = sessionDao.getSession(sessionId) ?: return _state.value
            if (permissions != null) {
                sessionDao.updateSessionPermissions(
                    sessionId = sessionId,
                    allowIdentifyPending = permissions.allowIdentifyPending && mode != ArtistEnrichmentRunMode.UNIFY &&
                        mode != ArtistEnrichmentRunMode.DOWNLOAD && mode != ArtistEnrichmentRunMode.UPDATE &&
                        mode != ArtistEnrichmentRunMode.REPAIR,
                    allowSendTitlesForDisambiguation = permissions.allowSendTitlesForDisambiguation,
                    allowBiography = permissions.allowBiography && mode != ArtistEnrichmentRunMode.IDENTIFY &&
                        mode != ArtistEnrichmentRunMode.UNIFY,
                    allowPortrait = permissions.allowPortrait && mode != ArtistEnrichmentRunMode.IDENTIFY &&
                        mode != ArtistEnrichmentRunMode.UNIFY,
                    allowHero = permissions.allowHero && mode != ArtistEnrichmentRunMode.IDENTIFY &&
                        mode != ArtistEnrichmentRunMode.UNIFY,
                    expectedGeneration = session.workerGeneration,
                    updatedAtMs = clock(),
                )
                session = sessionDao.getSession(sessionId) ?: return _state.value
            }
            if (cancelledSessionId == sessionId) {
                cancelledSessionId = null
            }
            return withRegisteredWorker(sessionId, session.workerGeneration) {
                executeSessionInternal(session, mode)
            }
        } finally {
            singleFlight.unlock()
        }
    }

    /**
     * Collective approval in two strictly decoupled phases (AE-AUD02 / E22 / E26 / E30 / E34 / E52 / E62):
     * - Phase 1 (zero network): persist selection & exclusions, confirm ALL compatible associations
     *   (local UNIFY merges or external MBID profiles), and enqueue durable per-field pending jobs.
     * - Phase 2 (independent downloads): execute authorized field downloads for confirmed external
     *   identities. If quota/network/storage interrupts unit #1, units #2..#N remain confirmed &
     *   queued so `resumeSession()` completes them without requesting a second approval.
     */
    suspend fun approveProposals(
        sessionId: String,
        approvedUnitIds: Set<String>,
        preferredNames: Map<String, String> = emptyMap(),
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
        expectedScopeKey: String? = null,
    ): ArtistEnrichmentSessionSnapshot {
        if (!singleFlight.tryLock()) return _state.value
        try {
            val session = sessionDao.getSession(sessionId) ?: return _state.value
            val gen = session.workerGeneration
            val now = clock()
            if ((expectedScopeKey != null && expectedScopeKey != session.libraryScopeKey) ||
                !rootMatchesSession(session)
            ) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name, gen, now,
                )
                return publish(
                    session.copy(status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name, updatedAtMs = now),
                    "La raíz musical o biblioteca cambió. Actualiza el catálogo antes de confirmar.",
                    isBusy = false,
                    foreignLibraryRejected = true,
                )
            }
            if ((expectedCatalogRevision != null && expectedCatalogRevision != session.catalogRevision) ||
                (expectedSelectionEpoch != null && expectedSelectionEpoch != session.selectionEpoch)
            ) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name, gen, now,
                )
                return publish(
                    session.copy(status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name, updatedAtMs = now),
                    "La revisión del catálogo cambió. Revisa las propuestas antes de confirmar.",
                    isBusy = false,
                    requiresScopeReapproval = true,
                )
            }
            if (now >= session.consentExpiresAtMs) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name, gen, now,
                )
                return publish(
                    session.copy(status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name, updatedAtMs = now),
                    "La autorización de esta serie caducó. Revisa el alcance y renueva para confirmar.",
                    isBusy = false,
                    requiresConsentRenewal = true,
                )
            }
            if (!storageAvailable()) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.PAUSED_STORAGE.name, gen, now,
                )
                return publish(
                    session.copy(status = ArtistEnrichmentSessionStatus.PAUSED_STORAGE.name, updatedAtMs = now),
                    "Espacio insuficiente. No se aplicaron cambios.",
                    isBusy = false,
                )
            }

            val units = sessionDao.getUnits(sessionId)
            val approvedPreferredNames = linkedMapOf<String, String?>()
            val excludedUnitIds = mutableListOf<String>()
            for (unit in units) {
                val isLocalUnifyProposal = unit.unitKind == ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name &&
                    unit.classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA.name &&
                    unit.evidenceLevel == ArtistIdentityEvidenceLevel.LOCAL_ONLY.name &&
                    unit.proposedMbid == null &&
                    unit.approvalState == ArtistEnrichmentUnitApproval.PENDING.name
                val isExternalProposal = unit.classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA.name &&
                    unit.proposedMbid != null &&
                    unit.approvalState == ArtistEnrichmentUnitApproval.PENDING.name
                if (!isExternalProposal && !isLocalUnifyProposal) continue
                if (unit.unitId in approvedUnitIds) {
                    val credits = decodeStringList(unit.creditsJson)
                    val preferred = preferredNames[unit.unitId]?.trim()?.takeIf { it.isNotEmpty() }
                        ?: unit.proposedPreferredName?.takeIf { it.isNotBlank() }
                        ?: credits.firstOrNull()
                    approvedPreferredNames[unit.unitId] = preferred
                } else {
                    excludedUnitIds += unit.unitId
                }
            }

            // R513-02: Persist the ENTIRE collective APPROVED/EXCLUDED decision + approvalCount atomically
            // BEFORE confirming unit #1 so a crash/process-kill at #15 of #33 leaves #15..#33 APPROVED
            // and recoverable on resume without asking for a second approval.
            val intentPersisted = sessionDao.persistCollectiveApprovalIntent(
                sessionId = sessionId,
                expectedGeneration = gen,
                approvedPreferredNames = approvedPreferredNames,
                excludedUnitIds = excludedUnitIds,
                updatedAtMs = now,
            )
            if (!intentPersisted) {
                return sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) } ?: _state.value
            }

            val phase1 = applyApprovedUnits(session, gen)
            if (phase1.generationSuperseded) {
                return sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) } ?: _state.value
            }

            val confirmedExternalUnits = phase1.confirmedExternalUnits
            var contextInvalidated = phase1.contextInvalidated
            var storagePaused = phase1.storagePaused
            var generationSuperseded = phase1.generationSuperseded

            // Publish intermediate durable state: all approved identities are ALREADY confirmed in Room!
            publish(sessionDao.getSession(sessionId) ?: session, null, isBusy = confirmedExternalUnits.isNotEmpty())

            // -------- Phase 2: Independent downloads for confirmed queued units --------
            val profileMemo = mutableMapOf<Pair<String, ArtistProfileFetchStages>, ArtistExternalProfile>()
            val downloadPreload = preloadUnitsByNormCredit(confirmedExternalUnits.mapNotNull { it.libraryId })
            var quotaPauseUntil = 0L
            var networkPaused = false
            withRegisteredWorker(sessionId, gen) {
                for (queuedUnit in confirmedExternalUnits) {
                    if (contextInvalidated || storagePaused || generationSuperseded) break
                    if (!isGenerationCurrent(sessionId, gen)) {
                        generationSuperseded = true
                        break
                    }
                    if (clock() >= session.consentExpiresAtMs || !rootMatchesSession(session)) {
                        contextInvalidated = true
                        break
                    }
                    val freshUnit = sessionDao.getUnit(sessionId, queuedUnit.unitId) ?: continue
                    val dlOutcome = downloadFieldsForUnit(
                        session = session,
                        unit = freshUnit,
                        forceRefresh = false,
                        repairOnly = false,
                        onlyField = null,
                        profileMemo = profileMemo,
                        preloadedUnitsByLib = downloadPreload,
                    )
                    when (dlOutcome) {
                        DownloadPauseReason.NETWORK -> {
                            networkPaused = true
                            break
                        }
                        DownloadPauseReason.STORAGE -> {
                            storagePaused = true
                            break
                        }
                        is DownloadPauseReason.QUOTA -> {
                            quotaPauseUntil = maxOf(quotaPauseUntil, dlOutcome.retryAtMs)
                            // R514-AUD01 (Q02/Q05): Keep advancing independent units/providers.
                        }
                        DownloadPauseReason.SUPERSEDED -> {
                            generationSuperseded = true
                            break
                        }
                        DownloadPauseReason.NONE -> Unit
                    }
                }
            }

            if (generationSuperseded || !isGenerationCurrent(sessionId, gen)) {
                return sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) } ?: _state.value
            }

            val latestSession = sessionDao.getSession(sessionId) ?: session
            val computedNext = computeTerminalOrWaitingStatus(sessionId, latestSession)
            val nextStatus = when {
                cancelledSessionId == sessionId -> ArtistEnrichmentSessionStatus.CANCELLED
                contextInvalidated -> ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED
                storagePaused -> ArtistEnrichmentSessionStatus.PAUSED_STORAGE
                networkPaused -> ArtistEnrichmentSessionStatus.PAUSED_NETWORK
                quotaPauseUntil > clock() -> ArtistEnrichmentSessionStatus.PAUSED_QUOTA
                else -> computedNext
            }
            val nowEnd = clock()
            if (nextStatus == ArtistEnrichmentSessionStatus.PAUSED_QUOTA) {
                val quotaDeadline = if (quotaPauseUntil > nowEnd) quotaPauseUntil
                else effectiveQuotaForSession(latestSession, sessionDao.getUnits(sessionId)).first
                sessionDao.updateSessionQuotaPause(sessionId, nextStatus.name, quotaDeadline, gen, nowEnd)
            } else {
                sessionDao.updateSessionStatus(sessionId, nextStatus.name, gen, nowEnd)
            }
            val finalSession = sessionDao.getSession(sessionId) ?: latestSession
            return publish(
                finalSession,
                when (nextStatus) {
                    ArtistEnrichmentSessionStatus.PAUSED_NETWORK -> "Conexión no permitida. Las identidades confirmadas y pendientes se conservaron."
                    ArtistEnrichmentSessionStatus.PAUSED_STORAGE -> "Espacio insuficiente. Se pausaron las descargas sin perder las identidades confirmadas."
                    ArtistEnrichmentSessionStatus.PAUSED_QUOTA -> "Proveedor en espera por límite temporal. Las demás identidades ya quedaron confirmadas."
                    else -> null
                },
                isBusy = false,
                requiresConsentRenewal = contextInvalidated && nowEnd >= session.consentExpiresAtMs,
            )
        } finally {
            singleFlight.unlock()
        }
    }

    private data class Phase1ApplyResult(
        val confirmedExternalUnits: List<ArtistEnrichmentUnitRecord>,
        val contextInvalidated: Boolean,
        val storagePaused: Boolean,
        val generationSuperseded: Boolean,
    )

    /**
     * Applies all durably-marked [ArtistEnrichmentUnitApproval.APPROVED] units for [sessionId].
     * Reused both right after [persistCollectiveApprovalIntent] AND on session resume after a
     * mid-Phase-1 crash/process-kill (R513-02).
     */
    private suspend fun applyApprovedUnits(
        session: ArtistEnrichmentSessionRecord,
        gen: Long,
    ): Phase1ApplyResult {
        val sessionId = session.sessionId
        val units = sessionDao.getUnits(sessionId)
            .filter { it.approvalState == ArtistEnrichmentUnitApproval.APPROVED.name }
        var contextInvalidated = false
        var storagePaused = false
        var generationSuperseded = false
        val confirmedExternalUnits = mutableListOf<ArtistEnrichmentUnitRecord>()

        for (unit in units) {
            if (!isGenerationCurrent(sessionId, gen)) {
                generationSuperseded = true
                break
            }
            if (clock() >= session.consentExpiresAtMs || !rootMatchesSession(session)) {
                contextInvalidated = true
                break
            }
            val isLocalUnifyProposal = unit.unitKind == ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name &&
                unit.evidenceLevel == ArtistIdentityEvidenceLevel.LOCAL_ONLY.name &&
                unit.proposedMbid == null
            val isExternalProposal = unit.proposedMbid != null
            if (!isExternalProposal && !isLocalUnifyProposal) continue

            val libraryId = unit.libraryId ?: continue
            val credits = decodeStringList(unit.creditsJson)
            val albumIds = decodeStringList(unit.albumIdsJson)
            val preferred = unit.proposedPreferredName?.trim()?.takeIf { it.isNotEmpty() }
                ?: credits.firstOrNull().orEmpty()
            val evidencePayload = decodeLocalEvidence(unit.localEvidenceJson)
            val creditAlbumMap = if (evidencePayload.creditAlbums.isNotEmpty()) {
                credits.associateWith { c -> evidencePayload.creditAlbums[c] ?: albumIds }
            } else {
                credits.associateWith { albumIds }
            }
            if (credits.any { (creditAlbumMap[it] ?: emptyList()).isEmpty() }) continue

            if (!storageAvailable()) {
                storagePaused = true
                break
            }

            beforeApplyApprovedUnit?.invoke(unit)
            if (!isGenerationCurrent(sessionId, gen)) {
                generationSuperseded = true
                break
            }

            if (isLocalUnifyProposal) {
                // R514-AUD02: ONE atomic Room transaction covering merge + exclusions + APPLIED + mergeJournalId/localMergeOperationId.
                val mergeCoord = ArtistIdentityMergeCoordinator(dao = identityDao, enrichmentDao = enrichmentDao, clock = clock)
                val mergeInputs = credits.map { c ->
                    ArtistMergeCreditInput(c, (creditAlbumMap[c] ?: albumIds).size.coerceAtLeast(1))
                }
                val unitTrackIds = decodeStringList(unit.trackIdsJson)
                val opId = evidencePayload.localMergeOperationId ?: "lmo_${sessionId}_${unit.unitId}_$gen"
                val txAborted = try {
                    database.withTransaction {
                        beforeCommitLocalMerge?.invoke(unit)
                        if (!isGenerationCurrent(sessionId, gen)) {
                            throw LocalMergeTransactionAbort("SUPERSEDED")
                        }
                        val existingLocalId = unit.identityId ?: credits.mapNotNull { c ->
                            identityDao.getAliasesByCreditKeys(libraryId, listOf(c)).firstOrNull()?.identityId
                        }.distinct().singleOrNull()?.takeIf { id ->
                            identityDao.getGroup(libraryId, id)?.externalMbid == null
                        }
                        val preview = mergeCoord.buildPreview(
                            libraryId = libraryId,
                            preferredName = preferred,
                            credits = mergeInputs,
                            accreditation = null,
                            existingTargetIdentityId = existingLocalId,
                            catalogueEpoch = session.catalogRevision,
                            creditAlbums = creditAlbumMap,
                        ) ?: throw LocalMergeTransactionAbort("PREVIEW_NULL")
                        val mergeRes = mergeCoord.commitMerge(
                            preview = preview,
                            catalogueEpoch = session.catalogRevision,
                            allowUnauditedWithoutEnrichmentStore = false,
                            localMergeOperationId = opId,
                        )
                        if (mergeRes !is ArtistMergeCommitResult.Applied) {
                            throw LocalMergeTransactionAbort("COMMIT_REJECTED")
                        }
                        val propagated = propagateCtxExclusionsToIdentity(
                            libraryId = libraryId,
                            identityId = mergeRes.targetIdentityId,
                            mbid = null,
                            credits = credits,
                            albumIds = albumIds,
                            now = clock(),
                            creditAlbums = creditAlbumMap,
                            trackIds = unitTrackIds,
                            creditTracks = evidencePayload.creditTracks,
                        )
                        val rows = sessionDao.applyUnitIdentityGuarded(
                            sessionId = sessionId,
                            unitId = unit.unitId,
                            approvalState = ArtistEnrichmentUnitApproval.APPLIED.name,
                            identityId = mergeRes.targetIdentityId,
                            associationId = null,
                            classification = ArtistIdentityResolutionClass.SOLO_LOCAL.name,
                            evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                            bioStatus = ArtistEnrichmentFieldStatus.NOT_REQUESTED.name,
                            portraitStatus = ArtistEnrichmentFieldStatus.NOT_REQUESTED.name,
                            heroStatus = ArtistEnrichmentFieldStatus.NOT_REQUESTED.name,
                            expectedGeneration = gen,
                            updatedAtMs = clock(),
                        )
                        if (rows != 1) throw LocalMergeTransactionAbort("SUPERSEDED")
                        onLocalMergeInsideTransaction?.invoke(unit)
                        afterLocalMergeBeforeBookkeeping?.invoke(unit)
                        val refreshed = sessionDao.getUnit(sessionId, unit.unitId)
                            ?: throw LocalMergeTransactionAbort("SUPERSEDED")
                        val updatedPayload = evidencePayload.copy(
                            mergeJournalId = mergeRes.journalId,
                            localMergeOperationId = opId,
                            propagatedExclusions = propagated,
                        )
                        val mergeJournalSaved = sessionDao.replaceUnitIfGenerationMatches(
                            sessionId,
                            gen,
                            refreshed.copy(
                                displayName = preferred,
                                proposedPreferredName = preferred,
                                explanationEs = "Unificación local confirmada (${credits.size} grafías, sin MBID externo).",
                                localEvidenceJson = json.encodeToString(updatedPayload),
                                updatedAtMs = clock(),
                            ),
                        )
                        if (!mergeJournalSaved) throw LocalMergeTransactionAbort("SUPERSEDED")
                    }
                    null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (abort: LocalMergeTransactionAbort) {
                    abort.reasonEs
                }
                if (txAborted == "SUPERSEDED") {
                    generationSuperseded = true
                    break
                } else if (txAborted != null) {
                    sessionDao.updateUnitApprovalGuarded(
                        sessionId, unit.unitId, ArtistEnrichmentUnitApproval.PENDING.name, null, gen, clock(),
                    )
                }
                continue
            }

            // External MBID proposal confirmation (AE02 + E20 stable internal ID reuse).
            val mbid = canonicalArtistMbid(unit.proposedMbid)
            if (mbid == null) {
                sessionDao.updateUnitApprovalGuarded(
                    sessionId, unit.unitId, ArtistEnrichmentUnitApproval.PENDING.name, null, gen, clock(),
                )
                continue
            }
            val evidence = runCatching { ArtistIdentityEvidenceLevel.valueOf(unit.evidenceLevel) }
                .getOrDefault(ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED)

            // E20 + R513-02: reuse compatible prior SOLO_LOCAL identityId OR already-confirmed same-MBID group
            // (so crash recovery between confirmBatchArtistProfileIdentity and applyUnitIdentityGuarded is idempotent).
            val reusableLocalId = unit.identityId ?: credits.mapNotNull { c ->
                val assigned = (creditAlbumMap[c] ?: albumIds).filter { it.isNotBlank() }
                val bindingIds = if (assigned.isNotEmpty()) {
                    assigned.chunked(400)
                        .flatMap { identityDao.getAlbumBindingsByAlbums(libraryId, it) }
                        .filter { it.creditKey == c }
                        .map { it.identityId }
                } else emptyList()
                val aliasId = identityDao.getAliasesByCreditKeys(libraryId, listOf(c)).firstOrNull()?.identityId
                (bindingIds + listOfNotNull(aliasId)).distinct().mapNotNull { id ->
                    identityDao.getGroup(libraryId, id)
                        ?.takeIf { it.externalMbid == null || it.externalMbid == mbid }
                        ?.identityId
                }.distinct().singleOrNull()
            }.distinct().singleOrNull()

            val commit = selectionStore.confirmBatchArtistProfileIdentity(
                libraryId = libraryId,
                preferredName = preferred,
                literalCredits = credits,
                albumIds = albumIds,
                creditAlbums = creditAlbumMap,
                mbid = mbid,
                evidenceLevel = evidence,
                existingIdentityId = reusableLocalId,
                expectedRootSource = session.rootSourceId.takeIf { it != "local" },
                expectedRootEpoch = session.rootEpoch.takeIf { session.rootSourceId != "local" },
            )
            if (commit !is BatchIdentityConfirmationResult.Confirmed) {
                sessionDao.updateUnitApprovalGuarded(
                    sessionId, unit.unitId, ArtistEnrichmentUnitApproval.PENDING.name, null, gen, clock(),
                )
                continue
            }
            propagateCtxExclusionsToIdentity(
                libraryId = libraryId,
                identityId = commit.identityId,
                mbid = mbid,
                credits = credits,
                albumIds = albumIds,
                now = clock(),
                creditAlbums = creditAlbumMap,
                trackIds = decodeStringList(unit.trackIdsJson),
            )
            val persistedExclusions = loadExcludedFieldsForTarget(
                libraryId = libraryId,
                identityId = commit.identityId,
                mbid = mbid,
                credits = credits,
                albumIds = albumIds,
                creditAlbums = creditAlbumMap,
                trackIds = decodeStringList(unit.trackIdsJson),
            )
            val bioExcl = unit.bioExcludedByUser || ArtistEnrichmentField.BIOGRAPHY in persistedExclusions
            val portraitExcl = unit.portraitExcludedByUser || ArtistEnrichmentField.PORTRAIT in persistedExclusions
            val heroExcl = unit.heroExcludedByUser || ArtistEnrichmentField.HERO in persistedExclusions
            val bioInit = when {
                bioExcl -> ArtistEnrichmentFieldStatus.EXCLUDED.name
                session.allowBiography -> ArtistEnrichmentFieldStatus.PENDING.name
                else -> ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
            }
            val portraitInit = when {
                portraitExcl -> ArtistEnrichmentFieldStatus.EXCLUDED.name
                session.allowPortrait -> ArtistEnrichmentFieldStatus.PENDING.name
                else -> ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
            }
            val heroInit = when {
                heroExcl -> ArtistEnrichmentFieldStatus.EXCLUDED.name
                session.allowHero -> ArtistEnrichmentFieldStatus.PENDING.name
                else -> ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
            }

            val appliedRows = sessionDao.applyUnitIdentityGuarded(
                sessionId = sessionId,
                unitId = unit.unitId,
                approvalState = ArtistEnrichmentUnitApproval.APPLIED.name,
                identityId = commit.identityId,
                associationId = commit.associationId,
                classification = ArtistIdentityResolutionClass.RESUELTA.name,
                evidenceLevel = evidence.name,
                bioStatus = bioInit,
                portraitStatus = portraitInit,
                heroStatus = heroInit,
                expectedGeneration = gen,
                updatedAtMs = clock(),
            )
            if (appliedRows != 1) {
                generationSuperseded = true
                break
            }
            sessionDao.getUnit(sessionId, unit.unitId)?.let { refreshed ->
                val patched = refreshed.copy(
                    displayName = preferred,
                    proposedPreferredName = preferred,
                    bioExcludedByUser = bioExcl,
                    portraitExcludedByUser = portraitExcl,
                    heroExcludedByUser = heroExcl,
                    updatedAtMs = clock(),
                )
                if (!sessionDao.replaceUnitIfGenerationMatches(sessionId, gen, patched)) {
                    generationSuperseded = true
                } else if (session.allowBiography || session.allowPortrait || session.allowHero) {
                    confirmedExternalUnits += patched
                }
            }
            if (generationSuperseded) break
        }
        return Phase1ApplyResult(confirmedExternalUnits, contextInvalidated, storagePaused, generationSuperseded)
    }

    /** Reverts a confirmed local-only merge atomically via Delta Undo (R514-AUD02 / M08-M10). */
    suspend fun undoLocalMerge(
        sessionId: String,
        unitId: String,
    ): ArtistUndoResult {
        if (!singleFlight.tryLock()) return ArtistUndoResult.Conflict("Hay otra operación en curso.")
        try {
            val mergeCoord = ArtistIdentityMergeCoordinator(
                dao = identityDao,
                enrichmentDao = enrichmentDao,
                clock = clock,
            )
            val txOutcome: Pair<ArtistUndoResult, ArtistEnrichmentSessionRecord?> = try {
                database.withTransaction {
                    val session = sessionDao.getSession(sessionId)
                        ?: throw LocalMergeTransactionAbort("Sesión no encontrada.")
                    val unit = sessionDao.getUnit(sessionId, unitId)
                        ?: throw LocalMergeTransactionAbort("Unidad no encontrada.")
                    val payload = decodeLocalEvidence(unit.localEvidenceJson)
                    val journalId = payload.mergeJournalId
                        ?: throw LocalMergeTransactionAbort("Esta unidad no tiene un diario de unificación local reversible.")
                    if (payload.localMergeOperationId != null) {
                        val journalEntry = identityDao.getJournalEntry(journalId)
                            ?: throw LocalMergeTransactionAbort("No se encontró el diario de unificación.")
                        if (mergeCoord.readOperationId(journalEntry) != payload.localMergeOperationId) {
                            throw LocalMergeTransactionAbort("El diario de unificación no coincide con la operación de esta unidad.")
                        }
                    }
                    if (!isGenerationCurrent(sessionId, session.workerGeneration)) {
                        throw LocalMergeTransactionAbort("La sesión cambió; vuelve a intentar.")
                    }
                    val result = mergeCoord.undoMerge(journalId)
                    if (result !is ArtistUndoResult.Undone) {
                        throw LocalMergeTransactionAbort(
                            (result as? ArtistUndoResult.Conflict)?.reasonEs ?: "No se pudo revertir la unificación local.",
                        )
                    }
                    val latestSession = sessionDao.getSession(sessionId)
                        ?: throw LocalMergeTransactionAbort("La sesión cambió durante la reversión.")
                    // R5.1.5 AUD02 / T08–T11: Exact pre-state Delta Undo preserving newer edits (even same-ms).
                    val libId = unit.libraryId
                    if (!libId.isNullOrBlank() && payload.propagatedExclusions.isNotEmpty()) {
                        val allExclRows = sessionDao.getAllFieldExclusionsForLibrary(libId)
                            .associateBy { Triple(it.targetKey, it.field, it.libraryId) }
                        val deltaWrites = mutableListOf<ArtistEnrichmentFieldExclusionRecord>()
                        val restoredDestKeys = mutableSetOf<Pair<String, String>>()
                        for (snap in payload.propagatedExclusions) {
                            if (snap.migratedTargetKey.isNotEmpty()) {
                                val destPair = snap.migratedTargetKey to snap.field
                                if (restoredDestKeys.add(destPair)) {
                                    val migrated = allExclRows[Triple(snap.migratedTargetKey, snap.field, libId)]
                                    if (migrated != null && migrated.active && migrated.excluded &&
                                        migrated.updatedAtMs == snap.writtenAtMs
                                    ) {
                                        if (snap.existedBefore) {
                                            deltaWrites += migrated.copy(
                                                active = snap.priorActive,
                                                excluded = snap.priorExcluded,
                                                updatedAtMs = snap.priorUpdatedAtMs,
                                            )
                                        } else {
                                            deltaWrites += migrated.copy(active = false, excluded = false, updatedAtMs = maxOf(clock(), snap.writtenAtMs + 1L))
                                        }
                                    }
                                }
                            }
                            val ctxRow = allExclRows[Triple(snap.sourceCtxKey, snap.field, libId)]
                            if (ctxRow != null && !ctxRow.active && ctxRow.updatedAtMs == snap.writtenAtMs) {
                                deltaWrites += ctxRow.copy(
                                    active = snap.ctxPriorActive,
                                    excluded = snap.ctxPriorExcluded,
                                    updatedAtMs = snap.ctxUpdatedAtMs,
                                )
                            }
                        }
                        if (deltaWrites.isNotEmpty()) {
                            sessionDao.upsertFieldExclusions(deltaWrites.distinctBy { Triple(it.libraryId, it.targetKey, it.field) })
                        }
                    }
                    val replaced = sessionDao.replaceUnitIfGenerationMatches(
                        sessionId,
                        latestSession.workerGeneration,
                        unit.copy(
                            approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                            classification = ArtistIdentityResolutionClass.ALTA_CONFIANZA.name,
                            evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                            identityId = null,
                            explanationEs = if (result.preservedManualEdits > 0) {
                                "Unificación revertida parcialmente. Se conservaron ${result.preservedManualEdits} edición(es) manual(es) posterior(es)."
                            } else {
                                "Unificación local revertida. Los créditos vuelven a estar separados."
                            },
                            localEvidenceJson = json.encodeToString(
                                payload.copy(
                                    mergeJournalId = null,
                                    localMergeOperationId = null,
                                    propagatedExclusions = emptyList(),
                                ),
                            ),
                            updatedAtMs = clock(),
                        ),
                    )
                    if (!replaced) {
                        throw LocalMergeTransactionAbort("La sesión cambió concurrentemente durante la reversión.")
                    }
                    // R5.1.5 AUD02 / T13: Recalculate & persist session status inside the same transaction.
                    val nextStatus = computeTerminalOrWaitingStatus(sessionId, latestSession)
                    sessionDao.updateSessionStatus(sessionId, nextStatus.name, latestSession.workerGeneration, clock())
                    val updatedSession = sessionDao.getSession(sessionId) ?: latestSession.copy(status = nextStatus.name)
                    result to updatedSession
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (abort: LocalMergeTransactionAbort) {
                ArtistUndoResult.Conflict(abort.reasonEs) to null
            }
            txOutcome.second?.let {
                publish(it, "Unificación local revertida.", isBusy = false)
            }
            return txOutcome.first
        } finally {
            singleFlight.unlock()
        }
    }

    /** Rejects all pending proposals without writing any external identity or downloading (Catálogo B counter-test). */
    suspend fun rejectAllPendingProposals(sessionId: String): ArtistEnrichmentSessionSnapshot {
        val session = sessionDao.getSession(sessionId) ?: return _state.value
        val now = clock()
        sessionDao.getUnits(sessionId)
            .filter {
                it.classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA.name &&
                    it.approvalState == ArtistEnrichmentUnitApproval.PENDING.name
            }
            .forEach { unit ->
                sessionDao.updateUnitApprovalGuarded(
                    sessionId, unit.unitId, ArtistEnrichmentUnitApproval.EXCLUDED.name,
                    null, session.workerGeneration, now,
                )
            }
        val next = computeTerminalOrWaitingStatus(sessionId, session)
        sessionDao.updateSessionStatus(sessionId, next.name, session.workerGeneration, now)
        return publish(sessionDao.getSession(sessionId) ?: session, "Propuestas conservadas sin aplicar.", isBusy = false)
    }

    fun launchRetrySingleDiscoveryUnit(
        sessionId: String,
        unitId: String,
        onDone: () -> Unit = {},
    ): Job = coordinatorScope.launch {
        retrySingleDiscoveryUnit(sessionId, unitId)
        withContext(Dispatchers.Main.immediate) { onDone() }
    }

    /**
     * R5.1.5 P01 / P02: Unified authorization gate for discovery retries and scoped Comparator searches.
     * Enforces session state, root/scope/revision/epoch, TTL, identify consent, operational mode,
     * owner/read-only safety, unit eligibility, network availability, and MusicBrainz quota cooldown.
     */
    private sealed interface DiscoveryAuthorizationResult {
        data object Allowed : DiscoveryAuthorizationResult
        data class Denied(
            val reasonEs: String,
            val requiresConsentRenewal: Boolean = false,
            val requiresScopeReapproval: Boolean = false,
            val invalidateSession: Boolean = false,
            val quotaUntilMs: Long = 0L,
        ) : DiscoveryAuthorizationResult
    }

    private fun modeAllowsExternalDiscovery(modeName: String): Boolean {
        val mode = runCatching { ArtistEnrichmentRunMode.valueOf(modeName) }.getOrNull() ?: return false
        return mode !in setOf(
            ArtistEnrichmentRunMode.UNIFY,
            ArtistEnrichmentRunMode.DOWNLOAD,
            ArtistEnrichmentRunMode.UPDATE,
            ArtistEnrichmentRunMode.REPAIR,
        )
    }

    private suspend fun authorizeDiscoveryRetry(
        session: ArtistEnrichmentSessionRecord,
        unit: ArtistEnrichmentUnitRecord?,
        now: Long,
        explicitScopedConsent: Boolean,
        expectedScopeKey: String? = null,
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
    ): DiscoveryAuthorizationResult {
        if (session.status == ArtistEnrichmentSessionStatus.CANCELLED.name) {
            return DiscoveryAuthorizationResult.Denied("La revisión fue cancelada. Inicia o reanuda una revisión vigente.")
        }
        if (session.status == ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name) {
            return DiscoveryAuthorizationResult.Denied(
                reasonEs = "La sesión requiere revisar y aprobar nuevamente el alcance antes de reintentar.",
                requiresScopeReapproval = true,
            )
        }
        if ((expectedScopeKey != null && expectedScopeKey != session.libraryScopeKey) || !rootMatchesSession(session)) {
            return DiscoveryAuthorizationResult.Denied(
                reasonEs = "La biblioteca o raíz musical cambió. Revisa el alcance antes de reintentar.",
                requiresScopeReapproval = true,
                invalidateSession = true,
            )
        }
        if ((expectedCatalogRevision != null && expectedCatalogRevision != session.catalogRevision) ||
            (expectedSelectionEpoch != null && expectedSelectionEpoch != session.selectionEpoch)
        ) {
            return DiscoveryAuthorizationResult.Denied(
                reasonEs = "El catálogo cambió desde el inicio de esta sesión. Revisa el alcance antes de reintentar.",
                requiresScopeReapproval = true,
                invalidateSession = true,
            )
        }
        if (!explicitScopedConsent && now >= session.consentExpiresAtMs) {
            return DiscoveryAuthorizationResult.Denied(
                reasonEs = "La autorización caducó. Renueva el alcance antes de reintentar.",
                requiresConsentRenewal = true,
                invalidateSession = true,
            )
        }
        if (!explicitScopedConsent && !session.allowIdentifyPending) {
            return DiscoveryAuthorizationResult.Denied(
                reasonEs = "La identificación externa no está autorizada en esta revisión.",
            )
        }
        if (!explicitScopedConsent && !modeAllowsExternalDiscovery(session.mode)) {
            return DiscoveryAuthorizationResult.Denied(
                reasonEs = "El modo actual no permite consultas externas de identificación.",
            )
        }
        if (!networkPermitted()) {
            return DiscoveryAuthorizationResult.Denied("Red no permitida o sin conexión.")
        }
        val mbUntil = quotaAuthority.activeCooldownUntil(ArtistProviderQuotaScope.MusicBrainz)
        if (mbUntil > now) {
            return DiscoveryAuthorizationResult.Denied(
                reasonEs = "MusicBrainz en espera por cuota temporal antes de consultar.",
                quotaUntilMs = mbUntil,
            )
        }
        if (unit != null) {
            val ev = decodeLocalEvidence(unit.localEvidenceJson)
            if (ev.sourceReadOnly || !ev.hasVerifiedLocalOwner || unit.libraryId.isNullOrBlank()) {
                return DiscoveryAuthorizationResult.Denied("Fuente de solo lectura o sin propietario verificable.")
            }
            if (unit.approvalState in setOf(
                    ArtistEnrichmentUnitApproval.APPLIED.name,
                    ArtistEnrichmentUnitApproval.DISMISSED.name,
                ) || unit.classification in setOf(
                    ArtistIdentityResolutionClass.RESUELTA.name,
                    ArtistIdentityResolutionClass.SOLO_LOCAL.name,
                )
            ) {
                return DiscoveryAuthorizationResult.Denied("Esta unidad ya fue resuelta o descartada y no debe volver a consultarse.")
            }
            val isRetryable = ev.retryableDiscoveryError ||
                unit.classification == ArtistIdentityResolutionClass.ERROR_TEMPORAL.name
            if (!explicitScopedConsent && !isRetryable) {
                return DiscoveryAuthorizationResult.Denied("Esta unidad no tiene una consulta pendiente reintentable.")
            }
        }
        return DiscoveryAuthorizationResult.Allowed
    }

    /**
     * R5.1.5 P01: Starts or reuses a strictly bounded discovery unit for Comparator search.
     * NEVER builds or queries credits outside `sources`, preserves caller's `preferredMode`,
     * and disables biography/portrait/hero downloads for the scoped search.
     */
    suspend fun startOrReuseScopedComparisonUnit(
        scopeKey: String,
        targetLibraryId: String,
        literalCredits: List<String>,
        sources: List<ArtistBatchSourceContext>,
        permissions: ArtistEnrichmentPermissions,
        catalogueRevision: Long = 0L,
        selectionEpoch: Long = 0L,
        preferredMode: ArtistEnrichmentRunMode = ArtistEnrichmentRunMode.INTELLIGENT,
    ): ArtistScopedDiscoveryOutcome {
        val cleanLib = targetLibraryId.trim().takeIf { it.isNotEmpty() && it != "SCOPE_ALL" }
            ?: return ArtistScopedDiscoveryOutcome.Rejected("La biblioteca cambió. Vuelve a revisar estos artistas.")
        if (!permissions.allowIdentifyPending) {
            return ArtistScopedDiscoveryOutcome.Rejected("La identificación externa no está autorizada.")
        }
        val cleanCredits = literalCredits.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val sourceCreditSet = sources.map { it.literalCredit.trim() }
        if (cleanCredits.isEmpty() ||
            sources.size != cleanCredits.size ||
            sourceCreditSet.distinct().size != cleanCredits.size ||
            sourceCreditSet.toSet() != cleanCredits.toSet()
        ) {
            return ArtistScopedDiscoveryOutcome.Rejected("La biblioteca cambió. Vuelve a revisar estos artistas.")
        }
        if (sources.any { it.libraryId != cleanLib || !it.hasVerifiedLocalOwner || it.sourceReadOnly }) {
            return ArtistScopedDiscoveryOutcome.Rejected("Fuente de solo lectura o sin propietario verificable.")
        }
        if (!networkPermitted()) {
            return ArtistScopedDiscoveryOutcome.Rejected("Red no permitida o sin conexión.")
        }
        val now = clock()
        val mbUntil = quotaAuthority.activeCooldownUntil(ArtistProviderQuotaScope.MusicBrainz)
        if (mbUntil > now) {
            return ArtistScopedDiscoveryOutcome.Rejected("MusicBrainz está en espera por cuota temporal.")
        }
        if (!singleFlight.tryLock()) {
            return ArtistScopedDiscoveryOutcome.Rejected("Hay otra operación en curso. Inténtalo en un momento.")
        }
        try {
            val root = rootStampProvider()
            val expectedAlbumIds = sources.flatMap { it.albumIds }.distinct().sorted()
            val expectedTrackIds = sources.flatMap { it.trackIds }.distinct().sorted()
            val creditAlbums = sources.associate { it.literalCredit.trim() to it.albumIds.distinct().sorted() }
            val creditTracks = sources.associate { it.literalCredit.trim() to it.trackIds.distinct().sorted() }
            val unitDigest = java.security.MessageDigest.getInstance("SHA-256")
                .digest("$cleanLib\u0000SCOPED\u0000${cleanCredits.sorted().joinToString("\u0001")}\u0000${expectedAlbumIds.joinToString("\u0001")}".toByteArray(Charsets.UTF_8))
                .take(8)
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            val deterministicUnitId = "cmp_$unitDigest"
            val terminalStatuses = listOf(
                ArtistEnrichmentSessionStatus.IDLE.name,
                ArtistEnrichmentSessionStatus.COMPLETED.name,
                ArtistEnrichmentSessionStatus.CANCELLED.name,
                ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
            )
            val activeForScope = sessionDao.activeOrRecoverableSessions(terminalStatuses)
                .filter { candidate ->
                    candidate.libraryScopeKey == scopeKey &&
                        (candidate.rootSourceId == "local" ||
                            (root != null && root.sourceId == candidate.rootSourceId && root.epoch == candidate.rootEpoch))
                }
            val existingSession = activeForScope.firstOrNull { candidate ->
                candidate.mode == ArtistEnrichmentRunMode.IDENTIFY.name && candidate.allowIdentifyPending
            }
            if (existingSession == null && activeForScope.isNotEmpty()) {
                return ArtistScopedDiscoveryOutcome.Rejected(
                    "Ya hay otra revisión abierta en un modo distinto para esta biblioteca. Termina o revisa esa sesión antes de buscar aquí.",
                )
            }
            val session = if (existingSession != null) {
                sessionDao.renewConsentAndBumpGeneration(
                    existingSession.sessionId,
                    issuedAtMs = now,
                    expiresAtMs = maxOf(existingSession.consentExpiresAtMs, now + consentTtlMs),
                    expectedGeneration = existingSession.workerGeneration,
                    updatedAtMs = now,
                )
                sessionDao.getSession(existingSession.sessionId) ?: return ArtistScopedDiscoveryOutcome.Rejected(
                    "La sesión cambió antes de buscar.",
                )
            } else {
                val created = ArtistEnrichmentSessionRecord(
                    sessionId = "aes_${UUID.randomUUID()}",
                    libraryScopeKey = scopeKey,
                    mode = ArtistEnrichmentRunMode.IDENTIFY.name,
                    allowIdentifyPending = true,
                    allowSendTitlesForDisambiguation = permissions.allowSendTitlesForDisambiguation,
                    allowBiography = false,
                    allowPortrait = false,
                    allowHero = false,
                    rootSourceId = root?.sourceId ?: "local",
                    rootEpoch = root?.epoch ?: 0L,
                    catalogRevision = catalogueRevision,
                    selectionEpoch = selectionEpoch,
                    status = ArtistEnrichmentSessionStatus.RUNNING.name,
                    approvalCount = 0,
                    consentIssuedAtMs = now,
                    consentExpiresAtMs = now + consentTtlMs,
                    quotaRetryAtMs = 0L,
                    workerGeneration = 1L,
                    createdAtMs = now,
                    updatedAtMs = now,
                )
                sessionDao.upsertSession(created)
                created
            }
            val existingUnit = sessionDao.getUnits(session.sessionId).firstOrNull { u ->
                u.libraryId == cleanLib &&
                    decodeStringList(u.creditsJson).map { it.trim() }.toSet() == cleanCredits.toSet() &&
                    decodeStringList(u.albumIdsJson).sorted() == expectedAlbumIds
            }
            val payload = ArtistUnitLocalEvidencePayload(
                albumTitles = sources.flatMap { it.albumTitles }.distinct().sorted(),
                trackTitles = sources.flatMap { it.trackTitles }.distinct().sorted(),
                trackDurationsMs = sources.flatMap { it.trackDurationsMs },
                embeddedArtistMbids = sources.flatMap { it.embeddedArtistMbids }.distinct().sorted(),
                embeddedRecordingMbids = sources.flatMap { it.embeddedRecordingMbids }.distinct().sorted(),
                embeddedReleaseMbids = sources.flatMap { it.embeddedReleaseMbids }.distinct().sorted(),
                allTracksIndividuallyCorroborated = sources.all { it.allTracksIndividuallyCorroborated },
                hasVerifiedLocalOwner = true,
                sourceReadOnly = false,
                creditAlbums = creditAlbums,
                creditTracks = creditTracks,
            )
            val baseUnit = existingUnit?.copy(
                workerGeneration = session.workerGeneration,
                localEvidenceJson = json.encodeToString(payload),
                updatedAtMs = now,
            ) ?: ArtistEnrichmentUnitRecord(
                sessionId = session.sessionId,
                unitId = deterministicUnitId,
                libraryId = cleanLib,
                unitKind = if (cleanCredits.size > 1) ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name
                else ArtistEnrichmentUnitKind.SINGLE_CREDIT.name,
                displayName = cleanCredits.joinToString(" · "),
                creditsJson = json.encodeToString(cleanCredits),
                albumIdsJson = json.encodeToString(expectedAlbumIds),
                trackIdsJson = json.encodeToString(expectedTrackIds),
                classification = ArtistIdentityResolutionClass.PROBABLE.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                explanationEs = "Búsqueda acotada solicitada desde el comparador.",
                localEvidenceJson = json.encodeToString(payload),
                workerGeneration = session.workerGeneration,
                updatedAtMs = now,
            )
            if (existingUnit == null) {
                sessionDao.replaceUnit(baseUnit)
            } else {
                sessionDao.replaceUnitIfGenerationMatches(session.sessionId, session.workerGeneration, baseUnit)
            }
            val effectiveDiscoverySession = session.copy(
                allowIdentifyPending = true,
                allowSendTitlesForDisambiguation = permissions.allowSendTitlesForDisambiguation,
                consentExpiresAtMs = maxOf(session.consentExpiresAtMs, now + consentTtlMs),
            )
            return withRegisteredWorker(session.sessionId, session.workerGeneration) {
                val outcome = discoverUnitAcrossCredits(
                    session = effectiveDiscoverySession,
                    unit = baseUnit,
                    persistedEvidence = payload,
                    explicitScopedConsent = true,
                    sourcesByCredit = sources.associateBy { it.literalCredit.trim() },
                )
                if (!isGenerationCurrent(session.sessionId, session.workerGeneration)) {
                    return@withRegisteredWorker ArtistScopedDiscoveryOutcome.Rejected(
                        "La sesión cambió durante la búsqueda.",
                    )
                }
                val finalUnit = outcome.unit.copy(
                    approvalState = if (outcome.unit.classification in setOf(
                            ArtistIdentityResolutionClass.ALTA_CONFIANZA.name,
                            ArtistIdentityResolutionClass.PROBABLE.name,
                            ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO.name,
                        )
                    ) ArtistEnrichmentUnitApproval.PENDING.name else outcome.unit.approvalState,
                )
                sessionDao.replaceUnitIfGenerationMatches(session.sessionId, session.workerGeneration, finalUnit)
                val next = if (outcome.quotaRetryAtMs > clock()) {
                    ArtistEnrichmentSessionStatus.PAUSED_QUOTA
                } else {
                    computeTerminalOrWaitingStatus(session.sessionId, session)
                }
                if (next == ArtistEnrichmentSessionStatus.PAUSED_QUOTA) {
                    sessionDao.updateSessionQuotaPause(session.sessionId, next.name, outcome.quotaRetryAtMs, session.workerGeneration, clock())
                } else {
                    sessionDao.updateSessionStatus(session.sessionId, next.name, session.workerGeneration, clock())
                }
                val snap = publish(
                    sessionDao.getSession(session.sessionId) ?: session,
                    outcome.unit.explanationEs,
                    isBusy = false,
                )
                ArtistScopedDiscoveryOutcome.Ready(
                    sessionId = session.sessionId,
                    unitId = finalUnit.unitId,
                    snapshot = snap,
                    noticeEs = outcome.unit.explanationEs,
                )
            }
        } finally {
            singleFlight.unlock()
        }
    }

    /**
     * R5.1.5 P04: Persists standalone `DEFERRED` or `DISMISSED` decisions from the Comparator
     * even when no full review session exists (`activeSid == null`) without scanning the catalogue
     * or issuing any network call.
     */
    suspend fun persistStandalonePairDecision(
        scopeKey: String,
        targetLibraryId: String,
        literalCredits: List<String>,
        sources: List<ArtistBatchSourceContext>,
        approval: ArtistEnrichmentUnitApproval,
        catalogueRevision: Long = 0L,
        selectionEpoch: Long = 0L,
    ): ArtistDecisionCommitOutcome {
        if (approval != ArtistEnrichmentUnitApproval.DEFERRED && approval != ArtistEnrichmentUnitApproval.DISMISSED) {
            return ArtistDecisionCommitOutcome.Rejected("Acción no permitida para persistencia rápida.")
        }
        val cleanLib = targetLibraryId.trim().takeIf { it.isNotEmpty() && it != "SCOPE_ALL" }
            ?: return ArtistDecisionCommitOutcome.Rejected("No hay una biblioteca verificable para guardar esta decisión.")
        val cleanCredits = literalCredits.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val sourceCreditSet = sources.map { it.literalCredit.trim() }
        if (cleanCredits.size < 2 ||
            sources.size != cleanCredits.size ||
            sourceCreditSet.distinct().size != cleanCredits.size ||
            sourceCreditSet.toSet() != cleanCredits.toSet() ||
            sources.any { it.sourceReadOnly || !it.hasVerifiedLocalOwner || it.libraryId != cleanLib }
        ) {
            return ArtistDecisionCommitOutcome.Rejected("No se pudo verificar el propietario de estos artistas.")
        }
        if (!singleFlight.tryLock()) {
            return ArtistDecisionCommitOutcome.Rejected("Hay otra operación en curso. Inténtalo de nuevo.")
        }
        try {
            val now = clock()
            val root = rootStampProvider()
            val albumIds = sources.flatMap { it.albumIds }.distinct().sorted()
            val trackIds = sources.flatMap { it.trackIds }.distinct().sorted()
            val creditAlbums = sources.associate { it.literalCredit.trim() to it.albumIds.distinct().sorted() }
            val creditTracks = sources.associate { it.literalCredit.trim() to it.trackIds.distinct().sorted() }
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest("$cleanLib\u0000PAIR\u0000${cleanCredits.sorted().joinToString("\u0001")}\u0000${albumIds.joinToString("\u0001")}".toByteArray(Charsets.UTF_8))
                .take(8)
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            val unitId = "pair_$digest"
            val existingSession = sessionDao.latestSessionForScope(scopeKey)
                ?.takeIf {
                    it.status != ArtistEnrichmentSessionStatus.CANCELLED.name &&
                        it.status != ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name &&
                        rootMatchesSession(it)
                }
            val session = if (existingSession != null) {
                existingSession
            } else {
                val created = ArtistEnrichmentSessionRecord(
                    sessionId = "aes_${UUID.randomUUID()}",
                    libraryScopeKey = scopeKey,
                    mode = ArtistEnrichmentRunMode.UNIFY.name,
                    allowIdentifyPending = false,
                    allowSendTitlesForDisambiguation = false,
                    allowBiography = false,
                    allowPortrait = false,
                    allowHero = false,
                    rootSourceId = root?.sourceId ?: "local",
                    rootEpoch = root?.epoch ?: 0L,
                    catalogRevision = catalogueRevision,
                    selectionEpoch = selectionEpoch,
                    status = ArtistEnrichmentSessionStatus.COMPLETED.name,
                    approvalCount = 0,
                    consentIssuedAtMs = now,
                    consentExpiresAtMs = now + consentTtlMs,
                    quotaRetryAtMs = 0L,
                    workerGeneration = 1L,
                    createdAtMs = now,
                    updatedAtMs = now,
                )
                sessionDao.upsertSession(created)
                created
            }
            val payload = ArtistUnitLocalEvidencePayload(
                albumTitles = sources.flatMap { it.albumTitles }.distinct().sorted(),
                trackTitles = sources.flatMap { it.trackTitles }.distinct().sorted(),
                creditAlbums = creditAlbums,
                creditTracks = creditTracks,
                hasVerifiedLocalOwner = true,
                sourceReadOnly = false,
            )
            val existingUnit = sessionDao.getUnit(session.sessionId, unitId)
            if (existingUnit != null && existingUnit.approvalState in setOf(
                    ArtistEnrichmentUnitApproval.APPLIED.name,
                    ArtistEnrichmentUnitApproval.APPROVED.name,
                )
            ) {
                return ArtistDecisionCommitOutcome.Rejected("Esta decisión ya fue aplicada y no puede sobrescribirse.")
            }
            val record = if (existingUnit != null) {
                val existingEv = decodeLocalEvidence(existingUnit.localEvidenceJson)
                existingUnit.copy(
                    approvalState = approval.name,
                    localEvidenceJson = if (approval == ArtistEnrichmentUnitApproval.DISMISSED) {
                        json.encodeToString(
                            existingEv.copy(
                                retryableDiscoveryError = false,
                                retryableErrorKind = null,
                                deferredDiscovery = false,
                                deferredQuotaProvider = null,
                                deferredQuotaUntilMs = 0L,
                            ),
                        )
                    } else {
                        existingUnit.localEvidenceJson
                    },
                    updatedAtMs = now,
                )
            } else {
                ArtistEnrichmentUnitRecord(
                    sessionId = session.sessionId,
                    unitId = unitId,
                    libraryId = cleanLib,
                    unitKind = ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name,
                    displayName = cleanCredits.joinToString(" · "),
                    creditsJson = json.encodeToString(cleanCredits),
                    albumIdsJson = json.encodeToString(albumIds),
                    trackIdsJson = json.encodeToString(trackIds),
                    classification = ArtistIdentityResolutionClass.PROBABLE.name,
                    evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                    approvalState = approval.name,
                    explanationEs = if (approval == ArtistEnrichmentUnitApproval.DEFERRED) {
                        "Decisión aplazada desde el comparador."
                    } else {
                        "Sugerencia descartada desde el comparador."
                    },
                    localEvidenceJson = json.encodeToString(payload),
                    workerGeneration = session.workerGeneration,
                    updatedAtMs = now,
                )
            }
            sessionDao.replaceUnit(record)
            val notice = if (approval == ArtistEnrichmentUnitApproval.DEFERRED) {
                "Decisión aplazada para después."
            } else {
                "Sugerencia descartada."
            }
            refreshSessionStatusAndPublish(session.sessionId, notice)
            return ArtistDecisionCommitOutcome.Persisted(identityId = null, unitId = unitId, noticeEs = notice)
        } finally {
            singleFlight.unlock()
        }
    }

    /**
     * R5.1.5 D04 / P02: Retries ALL specified failed discovery units sequentially through the
     * unified [authorizeDiscoveryRetry] gate and multi-credit [discoverUnitAcrossCredits].
     */
    suspend fun retryFailedDiscoveryUnits(
        sessionId: String,
        unitIds: List<String>,
        expectedScopeKey: String? = null,
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
        explicitScopedConsent: Boolean = false,
    ): ArtistEnrichmentSessionSnapshot {
        val cleanIds = unitIds.distinct().filter { it.isNotBlank() }
        if (cleanIds.isEmpty()) return _state.value
        if (!singleFlight.tryLock()) return _state.value
        try {
            val session = sessionDao.getSession(sessionId) ?: return _state.value
            val now = clock()
            val preAuth = authorizeDiscoveryRetry(
                session = session,
                unit = null,
                now = now,
                explicitScopedConsent = explicitScopedConsent,
                expectedScopeKey = expectedScopeKey,
                expectedCatalogRevision = expectedCatalogRevision,
                expectedSelectionEpoch = expectedSelectionEpoch,
            )
            if (preAuth is DiscoveryAuthorizationResult.Denied) {
                if (preAuth.invalidateSession) {
                    sessionDao.updateSessionStatus(
                        sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                        session.workerGeneration, now,
                    )
                }
                return publish(
                    sessionDao.getSession(sessionId) ?: session,
                    preAuth.reasonEs,
                    isBusy = false,
                    requiresConsentRenewal = preAuth.requiresConsentRenewal,
                    requiresScopeReapproval = preAuth.requiresScopeReapproval,
                )
            }
            val bumped = sessionDao.bumpWorkerGeneration(sessionId, session.workerGeneration, now)
            if (bumped != 1) return _state.value
            val fresh = sessionDao.getSession(sessionId) ?: return _state.value
            return withRegisteredWorker(sessionId, fresh.workerGeneration) {
                var retried = 0
                var deniedReason: String? = null
                var quotaPauseUntil = 0L
                for (id in cleanIds) {
                    if (!isGenerationCurrent(sessionId, fresh.workerGeneration)) {
                        return@withRegisteredWorker sessionDao.getSession(sessionId)?.let {
                            publish(it, null, isBusy = false)
                        } ?: _state.value
                    }
                    val unit = sessionDao.getUnit(sessionId, id) ?: continue
                    val unitAuth = authorizeDiscoveryRetry(
                        session = fresh,
                        unit = unit,
                        now = clock(),
                        explicitScopedConsent = explicitScopedConsent,
                        expectedScopeKey = expectedScopeKey,
                        expectedCatalogRevision = expectedCatalogRevision,
                        expectedSelectionEpoch = expectedSelectionEpoch,
                    )
                    if (unitAuth is DiscoveryAuthorizationResult.Denied) {
                        deniedReason = unitAuth.reasonEs
                        if (unitAuth.invalidateSession) {
                            sessionDao.updateSessionStatus(
                                sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                                fresh.workerGeneration, clock(),
                            )
                            return@withRegisteredWorker publish(
                                sessionDao.getSession(sessionId) ?: fresh,
                                unitAuth.reasonEs,
                                isBusy = false,
                                requiresConsentRenewal = unitAuth.requiresConsentRenewal,
                                requiresScopeReapproval = unitAuth.requiresScopeReapproval,
                            )
                        }
                        if (unitAuth.quotaUntilMs > clock()) {
                            quotaPauseUntil = unitAuth.quotaUntilMs
                            break
                        }
                        continue
                    }
                    val ev = decodeLocalEvidence(unit.localEvidenceJson)
                    val outcome = discoverUnitAcrossCredits(
                        session = fresh,
                        unit = unit.copy(workerGeneration = fresh.workerGeneration),
                        persistedEvidence = ev,
                        explicitScopedConsent = explicitScopedConsent,
                    )
                    if (!isGenerationCurrent(sessionId, fresh.workerGeneration)) {
                        return@withRegisteredWorker sessionDao.getSession(sessionId)?.let {
                            publish(it, null, isBusy = false)
                        } ?: _state.value
                    }
                    // DeepSeek #2 (P2): Preserve concurrent user manual exclusion flags written during network discovery.
                    val latestBeforeWrite = sessionDao.getUnit(sessionId, id)
                    val mergedOutcome = if (latestBeforeWrite != null) {
                        val bioExcl = outcome.unit.bioExcludedByUser || latestBeforeWrite.bioExcludedByUser
                        val portraitExcl = outcome.unit.portraitExcludedByUser || latestBeforeWrite.portraitExcludedByUser
                        val heroExcl = outcome.unit.heroExcludedByUser || latestBeforeWrite.heroExcludedByUser
                        outcome.unit.copy(
                            bioExcludedByUser = bioExcl,
                            portraitExcludedByUser = portraitExcl,
                            heroExcludedByUser = heroExcl,
                            bioStatus = if (bioExcl) ArtistEnrichmentFieldStatus.EXCLUDED.name else outcome.unit.bioStatus,
                            portraitStatus = if (portraitExcl) ArtistEnrichmentFieldStatus.EXCLUDED.name else outcome.unit.portraitStatus,
                            heroStatus = if (heroExcl) ArtistEnrichmentFieldStatus.EXCLUDED.name else outcome.unit.heroStatus,
                        )
                    } else outcome.unit
                    sessionDao.replaceUnitIfGenerationMatches(sessionId, fresh.workerGeneration, mergedOutcome)
                    retried++
                    if (outcome.quotaRetryAtMs > clock()) {
                        quotaPauseUntil = outcome.quotaRetryAtMs
                        break
                    }
                }
                val next = if (quotaPauseUntil > clock()) {
                    ArtistEnrichmentSessionStatus.PAUSED_QUOTA
                } else {
                    computeTerminalOrWaitingStatus(sessionId, fresh)
                }
                if (next == ArtistEnrichmentSessionStatus.PAUSED_QUOTA) {
                    sessionDao.updateSessionQuotaPause(sessionId, next.name, quotaPauseUntil, fresh.workerGeneration, clock())
                } else {
                    sessionDao.updateSessionStatus(sessionId, next.name, fresh.workerGeneration, clock())
                }
                val msg = when {
                    retried == 0 && deniedReason != null -> deniedReason
                    retried == 1 -> "1 consulta reintentada."
                    else -> "$retried consultas reintentadas."
                }
                publish(
                    sessionDao.getSession(sessionId) ?: fresh,
                    msg,
                    isBusy = false,
                )
            }
        } finally {
            singleFlight.unlock()
        }
    }

    /**
     * R5.1.5 R05 / P02: Retries ONLY one retryable failed discovery unit through the unified
     * [authorizeDiscoveryRetry] gate and multi-credit [discoverUnitAcrossCredits].
     */
    suspend fun retrySingleDiscoveryUnit(
        sessionId: String,
        unitId: String,
        explicitScopedConsent: Boolean = false,
        expectedScopeKey: String? = null,
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
    ): ArtistEnrichmentSessionSnapshot {
        if (!singleFlight.tryLock()) return _state.value
        try {
            val session = sessionDao.getSession(sessionId) ?: return _state.value
            val unit = sessionDao.getUnit(sessionId, unitId) ?: return _state.value
            val now = clock()
            val auth = authorizeDiscoveryRetry(
                session = session,
                unit = unit,
                now = now,
                explicitScopedConsent = explicitScopedConsent,
                expectedScopeKey = expectedScopeKey,
                expectedCatalogRevision = expectedCatalogRevision,
                expectedSelectionEpoch = expectedSelectionEpoch,
            )
            if (auth is DiscoveryAuthorizationResult.Denied) {
                if (auth.invalidateSession) {
                    sessionDao.updateSessionStatus(
                        sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                        session.workerGeneration, now,
                    )
                }
                return publish(
                    sessionDao.getSession(sessionId) ?: session,
                    auth.reasonEs,
                    isBusy = false,
                    requiresConsentRenewal = auth.requiresConsentRenewal,
                    requiresScopeReapproval = auth.requiresScopeReapproval,
                )
            }
            val ev = decodeLocalEvidence(unit.localEvidenceJson)
            val bumped = sessionDao.bumpWorkerGeneration(sessionId, session.workerGeneration, now)
            if (bumped != 1) return _state.value
            val fresh = sessionDao.getSession(sessionId) ?: return _state.value
            return withRegisteredWorker(sessionId, fresh.workerGeneration) {
                val outcome = discoverUnitAcrossCredits(
                    session = fresh,
                    unit = unit.copy(workerGeneration = fresh.workerGeneration),
                    persistedEvidence = ev,
                    explicitScopedConsent = explicitScopedConsent,
                )
                if (!isGenerationCurrent(sessionId, fresh.workerGeneration)) {
                    return@withRegisteredWorker sessionDao.getSession(sessionId)?.let {
                        publish(it, null, isBusy = false)
                    } ?: _state.value
                }
                // Preserve concurrent exclusion flags written during discovery.
                val latestBeforeWrite = sessionDao.getUnit(sessionId, unitId)
                val mergedOutcome = if (latestBeforeWrite != null) {
                    val bioExcl = outcome.unit.bioExcludedByUser || latestBeforeWrite.bioExcludedByUser
                    val portraitExcl = outcome.unit.portraitExcludedByUser || latestBeforeWrite.portraitExcludedByUser
                    val heroExcl = outcome.unit.heroExcludedByUser || latestBeforeWrite.heroExcludedByUser
                    outcome.unit.copy(
                        bioExcludedByUser = bioExcl,
                        portraitExcludedByUser = portraitExcl,
                        heroExcludedByUser = heroExcl,
                        bioStatus = if (bioExcl) ArtistEnrichmentFieldStatus.EXCLUDED.name else outcome.unit.bioStatus,
                        portraitStatus = if (portraitExcl) ArtistEnrichmentFieldStatus.EXCLUDED.name else outcome.unit.portraitStatus,
                        heroStatus = if (heroExcl) ArtistEnrichmentFieldStatus.EXCLUDED.name else outcome.unit.heroStatus,
                    )
                } else outcome.unit
                sessionDao.replaceUnitIfGenerationMatches(sessionId, fresh.workerGeneration, mergedOutcome)
                val next = if (outcome.quotaRetryAtMs > clock()) {
                    ArtistEnrichmentSessionStatus.PAUSED_QUOTA
                } else {
                    computeTerminalOrWaitingStatus(sessionId, fresh)
                }
                if (next == ArtistEnrichmentSessionStatus.PAUSED_QUOTA) {
                    sessionDao.updateSessionQuotaPause(sessionId, next.name, outcome.quotaRetryAtMs, fresh.workerGeneration, clock())
                } else {
                    sessionDao.updateSessionStatus(sessionId, next.name, fresh.workerGeneration, clock())
                }
                publish(sessionDao.getSession(sessionId) ?: fresh, mergedOutcome.explanationEs, isBusy = false)
            }
        } finally {
            singleFlight.unlock()
        }
    }

    /** Manually confirms a chosen candidate from an AMBIGUA_CONFLICTO / PROBABLE exception card (P1-4, P03, P04). */
    suspend fun confirmManualCandidate(
        sessionId: String,
        unitId: String,
        candidateMbid: String,
        preferredName: String,
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
        expectedScopeKey: String? = null,
    ): ArtistEnrichmentSessionSnapshot = confirmManualCandidateWithOutcome(
        sessionId = sessionId,
        unitId = unitId,
        candidateMbid = candidateMbid,
        preferredName = preferredName,
        expectedCatalogRevision = expectedCatalogRevision,
        expectedSelectionEpoch = expectedSelectionEpoch,
        expectedScopeKey = expectedScopeKey,
    ).first

    suspend fun confirmManualCandidateWithOutcome(
        sessionId: String,
        unitId: String,
        candidateMbid: String,
        preferredName: String,
        expectedCatalogRevision: Long? = null,
        expectedSelectionEpoch: Long? = null,
        expectedScopeKey: String? = null,
    ): Pair<ArtistEnrichmentSessionSnapshot, ArtistDecisionCommitOutcome> {
        if (!singleFlight.tryLock()) {
            return _state.value to ArtistDecisionCommitOutcome.Rejected("Hay otra operación en curso. Inténtalo de nuevo.")
        }
        try {
            val session = sessionDao.getSession(sessionId)
                ?: return _state.value to ArtistDecisionCommitOutcome.Rejected("La sesión ya no está disponible.")
            val unit = sessionDao.getUnit(sessionId, unitId)
                ?: return _state.value to ArtistDecisionCommitOutcome.Rejected("La unidad ya no está disponible.")
            val now = clock()
            val canonicalMbid = canonicalArtistMbid(candidateMbid)
                ?: return publish(session, "MBID de candidato inválido.", isBusy = false) to
                    ArtistDecisionCommitOutcome.Rejected("MBID de candidato inválido.")
            if ((expectedScopeKey != null && expectedScopeKey != session.libraryScopeKey) ||
                (expectedCatalogRevision != null && expectedCatalogRevision != session.catalogRevision) ||
                (expectedSelectionEpoch != null && expectedSelectionEpoch != session.selectionEpoch)
            ) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                val msg = "El catálogo o alcance cambió antes de confirmar. Revisa el alcance."
                return publish(
                    sessionDao.getSession(sessionId) ?: session,
                    msg,
                    isBusy = false,
                    requiresScopeReapproval = true,
                ) to ArtistDecisionCommitOutcome.Rejected(msg)
            }
            // R5.1.5 P1-4b: Reject swapping an already-confirmed different MBID on an existing identity.
            val existingMbid = canonicalArtistMbid(unit.proposedMbid)
            if (unit.classification == ArtistIdentityResolutionClass.RESUELTA.name &&
                existingMbid != null && existingMbid != canonicalMbid
            ) {
                val msg = "Esta identidad ya tiene un MBID confirmado diferente; no se permite sustituirlo."
                return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
            }
            if (unit.classification !in setOf(
                    ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO.name,
                    ArtistIdentityResolutionClass.PROBABLE.name,
                )
            ) {
                val msg = "Esta unidad no está pendiente de elección manual."
                return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
            }
            val candidateSummaries = runCatching {
                json.decodeFromString<List<ArtistEnrichmentCandidateSummary>>(unit.candidatesJson)
            }.getOrDefault(emptyList())
            val selectedCandidate = candidateSummaries.firstOrNull { canonicalArtistMbid(it.mbid) == canonicalMbid }
                ?: run {
                    val msg = "El candidato seleccionado no pertenece a esta unidad."
                    return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
                }
            if (now >= session.consentExpiresAtMs) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                val msg = "La autorización caducó. Renueva para confirmar."
                return publish(session, msg, isBusy = false, requiresConsentRenewal = true) to
                    ArtistDecisionCommitOutcome.Rejected(msg)
            }
            if (session.rootSourceId != "local" && rootStampProvider()?.let {
                    it.sourceId == session.rootSourceId && it.epoch == session.rootEpoch
                } != true
            ) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                val msg = "La raíz musical cambió. Actualiza el catálogo antes de confirmar."
                return publish(session, msg, isBusy = false, requiresScopeReapproval = true) to
                    ArtistDecisionCommitOutcome.Rejected(msg)
            }
            val evidencePayload = decodeLocalEvidence(unit.localEvidenceJson)
            // P03: Strict parity with confirmLocalOnly — reject read-only or unverified owners!
            if (evidencePayload.sourceReadOnly || !evidencePayload.hasVerifiedLocalOwner) {
                val msg = "Fuente de solo lectura o sin propietario verificable."
                return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
            }
            val libraryId = unit.libraryId ?: run {
                val msg = "Sin propietario local verificable."
                return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
            }
            val credits = decodeStringList(unit.creditsJson)
            val albumIds = decodeStringList(unit.albumIdsJson)
            if (credits.isEmpty() || albumIds.isEmpty()) {
                val msg = "Contexto local incompleto para confirmar esta identidad."
                return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
            }
            val creditAlbumMap = if (evidencePayload.creditAlbums.isNotEmpty()) {
                credits.associateWith { c -> evidencePayload.creditAlbums[c] ?: albumIds }
            } else {
                credits.associateWith { albumIds }
            }
            // P03: Evaluate every member in 3+ variant groups (no transitive A-B-C shortcuts!).
            if (credits.any { (creditAlbumMap[it] ?: emptyList()).isEmpty() }) {
                val msg = "Faltan álbumes verificables para uno o más créditos del grupo."
                return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
            }
            if (credits.size >= 2) {
                val activeVetoes = identityDao.getActiveVetoes(libraryId).map { it.vetoPairKey }.toSet()
                for (i in credits.indices) {
                    for (j in i + 1 until credits.size) {
                        val cLeft = credits[i]
                        val cRight = credits[j]
                        if (ArtistIdentityResolutionEngine.hasActivePairVeto(
                                activeVetoes = activeVetoes,
                                leftCredit = cLeft,
                                leftAlbumIds = creditAlbumMap[cLeft] ?: albumIds,
                                rightCredit = cRight,
                                rightAlbumIds = creditAlbumMap[cRight] ?: albumIds,
                            )
                        ) {
                            val msg = "Existe una decisión previa de mantener separados $cLeft y $cRight."
                            return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
                        }
                    }
                }
            }
            // P03: Honest evidence classification — never promote an uncorroborated manual choice!
            val selectedKey = ArtistIdentityResolutionEngine.discoveryKey(selectedCandidate.name)
            val hasExactNameRivals = candidateSummaries.count {
                ArtistIdentityResolutionEngine.discoveryKey(it.name) == selectedKey
            } > 1
            val textSignalsWeakEvidence = unit.explanationEs.contains("truncad", ignoreCase = true) ||
                unit.explanationEs.contains("parcial", ignoreCase = true) ||
                unit.explanationEs.contains("insuficient", ignoreCase = true) ||
                unit.explanationEs.contains("contradic", ignoreCase = true) ||
                unit.explanationEs.contains("incompatib", ignoreCase = true) ||
                unit.explanationEs.contains("homónim", ignoreCase = true)
            val hasEmbeddedArtistMatch = evidencePayload.embeddedArtistMbids.size == 1 &&
                evidencePayload.embeddedArtistMbids.single().equals(canonicalMbid, ignoreCase = true)
            val hasFullTrackProof = hasEmbeddedArtistMatch &&
                evidencePayload.allTracksIndividuallyCorroborated &&
                credits.size == 1
            val multiCreditUncorroborated = credits.size >= 3 && !hasEmbeddedArtistMatch
            val isManualUnverified = !hasFullTrackProof && (
                unit.classification == ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO.name ||
                    unit.evidenceLevel == ArtistIdentityEvidenceLevel.NONE.name ||
                    hasExactNameRivals ||
                    textSignalsWeakEvidence ||
                    multiCreditUncorroborated
                )
            val effectiveEvidence = when {
                hasFullTrackProof -> ArtistIdentityEvidenceLevel.TRACK_CORROBORATED
                isManualUnverified -> ArtistIdentityEvidenceLevel.NONE
                else -> ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED
            }
            val cleanName = preferredName.trim().ifBlank { credits.firstOrNull().orEmpty() }
            val commit = selectionStore.confirmBatchArtistProfileIdentity(
                libraryId = libraryId,
                preferredName = cleanName,
                literalCredits = credits,
                albumIds = albumIds,
                creditAlbums = creditAlbumMap,
                mbid = canonicalMbid,
                evidenceLevel = effectiveEvidence,
                existingIdentityId = unit.identityId,
                expectedRootSource = session.rootSourceId.takeIf { it != "local" },
                expectedRootEpoch = session.rootEpoch.takeIf { session.rootSourceId != "local" },
                userManualUnverified = isManualUnverified,
            )
            if (commit !is BatchIdentityConfirmationResult.Confirmed) {
                val msg = (commit as? BatchIdentityConfirmationResult.Rejected)?.reasonEs ?: "No se pudo confirmar."
                return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
            }
            val latestUnit = sessionDao.getUnit(sessionId, unitId) ?: run {
                val msg = "La identidad se guardó, pero la unidad cambió antes de actualizar la revisión."
                return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Uncertain(msg)
            }
            propagateCtxExclusionsToIdentity(
                libraryId = libraryId,
                identityId = commit.identityId,
                mbid = canonicalMbid,
                credits = credits,
                albumIds = albumIds,
                now = now,
                creditAlbums = creditAlbumMap,
                trackIds = decodeStringList(latestUnit.trackIdsJson),
            )
            val persistedExclusions = loadExcludedFieldsForTarget(
                libraryId = libraryId,
                identityId = commit.identityId,
                mbid = canonicalMbid,
                credits = credits,
                albumIds = albumIds,
                creditAlbums = creditAlbumMap,
                trackIds = decodeStringList(latestUnit.trackIdsJson),
            )
            val bioExcl = latestUnit.bioExcludedByUser || ArtistEnrichmentField.BIOGRAPHY in persistedExclusions
            val portraitExcl = latestUnit.portraitExcludedByUser || ArtistEnrichmentField.PORTRAIT in persistedExclusions
            val heroExcl = latestUnit.heroExcludedByUser || ArtistEnrichmentField.HERO in persistedExclusions
            val bioInit = when {
                bioExcl -> ArtistEnrichmentFieldStatus.EXCLUDED.name
                session.allowBiography -> ArtistEnrichmentFieldStatus.PENDING.name
                else -> ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
            }
            val portraitInit = when {
                portraitExcl -> ArtistEnrichmentFieldStatus.EXCLUDED.name
                session.allowPortrait -> ArtistEnrichmentFieldStatus.PENDING.name
                else -> ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
            }
            val heroInit = when {
                heroExcl -> ArtistEnrichmentFieldStatus.EXCLUDED.name
                session.allowHero -> ArtistEnrichmentFieldStatus.PENDING.name
                else -> ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
            }
            val updatedRows = sessionDao.applyUnitIdentityGuarded(
                sessionId = sessionId,
                unitId = unitId,
                approvalState = ArtistEnrichmentUnitApproval.APPLIED.name,
                identityId = commit.identityId,
                associationId = commit.associationId,
                classification = ArtistIdentityResolutionClass.RESUELTA.name,
                evidenceLevel = effectiveEvidence.name,
                bioStatus = bioInit,
                portraitStatus = portraitInit,
                heroStatus = heroInit,
                expectedGeneration = session.workerGeneration,
                updatedAtMs = now,
            )
            if (updatedRows != 1) {
                val msg = "La identidad se guardó, pero la sesión cambió antes de actualizar el estado. Actualiza la vista."
                return publish(sessionDao.getSession(sessionId) ?: session, msg, isBusy = false) to
                    ArtistDecisionCommitOutcome.Uncertain(msg)
            }
            // Update display/proposed fields while preserving any concurrent exclusion flags.
            val explanation = if (isManualUnverified) {
                "Vinculación elegida manualmente por el usuario (sin corroboración automática completa)."
            } else {
                latestUnit.explanationEs
            }
            sessionDao.getUnit(sessionId, unitId)?.let { refreshed ->
                sessionDao.replaceUnitIfGenerationMatches(
                    sessionId,
                    session.workerGeneration,
                    refreshed.copy(
                        proposedMbid = canonicalMbid,
                        proposedPreferredName = cleanName,
                        displayName = cleanName,
                        explanationEs = explanation,
                        bioExcludedByUser = bioExcl,
                        portraitExcludedByUser = portraitExcl,
                        heroExcludedByUser = heroExcl,
                        updatedAtMs = clock(),
                    ),
                )
            }
            val updated = sessionDao.getUnit(sessionId, unitId)
            val dlOutcome = when {
                updated == null || (!session.allowBiography && !session.allowPortrait && !session.allowHero) ->
                    DownloadPauseReason.NONE
                else -> withRegisteredWorker(sessionId, session.workerGeneration) {
                    downloadFieldsForUnit(
                        session = session,
                        unit = updated,
                        forceRefresh = false,
                        repairOnly = false,
                        onlyField = null,
                        profileMemo = mutableMapOf(),
                    )
                }
            }
            if (dlOutcome == DownloadPauseReason.SUPERSEDED || !isGenerationCurrent(sessionId, session.workerGeneration)) {
                val snap = sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) } ?: _state.value
                return snap to ArtistDecisionCommitOutcome.Persisted(
                    identityId = commit.identityId,
                    unitId = unitId,
                    noticeEs = "Identidad guardada.",
                )
            }
            val endNow = clock()
            val notice = when (dlOutcome) {
                DownloadPauseReason.NETWORK -> {
                    sessionDao.updateSessionStatus(sessionId, ArtistEnrichmentSessionStatus.PAUSED_NETWORK.name, session.workerGeneration, endNow)
                    "Identidad guardada; descarga pausada por red."
                }
                DownloadPauseReason.STORAGE -> {
                    sessionDao.updateSessionStatus(sessionId, ArtistEnrichmentSessionStatus.PAUSED_STORAGE.name, session.workerGeneration, endNow)
                    "Identidad guardada; descarga pausada por espacio insuficiente."
                }
                is DownloadPauseReason.QUOTA -> {
                    sessionDao.updateSessionQuotaPause(sessionId, ArtistEnrichmentSessionStatus.PAUSED_QUOTA.name, dlOutcome.retryAtMs, session.workerGeneration, endNow)
                    "Identidad guardada; descarga en espera por cuota del proveedor."
                }
                DownloadPauseReason.SUPERSEDED -> null
                DownloadPauseReason.NONE -> if (isManualUnverified) {
                    "Identidad elegida manualmente (sin corroboración automática completa)."
                } else {
                    "Identidad confirmada manualmente."
                }
            }
            val snap = publish(sessionDao.getSession(sessionId) ?: session, notice, isBusy = false)
            return snap to ArtistDecisionCommitOutcome.Persisted(
                identityId = commit.identityId,
                unitId = unitId,
                noticeEs = notice,
            )
        } finally {
            singleFlight.unlock()
        }
    }

    /** Marks a unit as local-only (`SOLO_LOCAL`) with zero external MBID and zero network calls (P1-4 / E20, P04). */
    suspend fun confirmLocalOnly(
        sessionId: String,
        unitId: String,
        preferredName: String? = null,
    ): ArtistEnrichmentSessionSnapshot = confirmLocalOnlyWithOutcome(
        sessionId = sessionId,
        unitId = unitId,
        preferredName = preferredName,
    ).first

    suspend fun confirmLocalOnlyWithOutcome(
        sessionId: String,
        unitId: String,
        preferredName: String? = null,
    ): Pair<ArtistEnrichmentSessionSnapshot, ArtistDecisionCommitOutcome> {
        if (!singleFlight.tryLock()) {
            return _state.value to ArtistDecisionCommitOutcome.Rejected("Hay otra operación en curso. Inténtalo de nuevo.")
        }
        try {
            val session = sessionDao.getSession(sessionId)
                ?: return _state.value to ArtistDecisionCommitOutcome.Rejected("La sesión ya no está disponible.")
            val unit = sessionDao.getUnit(sessionId, unitId)
                ?: return _state.value to ArtistDecisionCommitOutcome.Rejected("La unidad ya no está disponible.")
            val now = clock()
            if (now >= session.consentExpiresAtMs) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                val msg = "La autorización caducó. Renueva para guardar."
                return publish(session, msg, isBusy = false, requiresConsentRenewal = true) to
                    ArtistDecisionCommitOutcome.Rejected(msg)
            }
            if (session.rootSourceId != "local" && rootStampProvider()?.let {
                    it.sourceId == session.rootSourceId && it.epoch == session.rootEpoch
                } != true
            ) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                val msg = "La raíz musical cambió. Actualiza el catálogo antes de guardar."
                return publish(session, msg, isBusy = false, requiresScopeReapproval = true) to
                    ArtistDecisionCommitOutcome.Rejected(msg)
            }
            val evidencePayload = decodeLocalEvidence(unit.localEvidenceJson)
            if (evidencePayload.sourceReadOnly || !evidencePayload.hasVerifiedLocalOwner) {
                val msg = "Fuente de solo lectura o sin propietario verificable."
                return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
            }
            val libraryId = unit.libraryId ?: run {
                val msg = "Sin propietario local verificable."
                return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
            }
            val credits = decodeStringList(unit.creditsJson)
            if (credits.isEmpty()) {
                return _state.value to ArtistDecisionCommitOutcome.Rejected("No hay créditos válidos en esta unidad.")
            }
            val albumIds = decodeStringList(unit.albumIdsJson)
            val creditAlbumMap = if (evidencePayload.creditAlbums.isNotEmpty()) {
                credits.associateWith { c -> evidencePayload.creditAlbums[c] ?: albumIds }
            } else {
                credits.associateWith { albumIds }
            }
            if (credits.any { (creditAlbumMap[it] ?: emptyList()).isEmpty() }) {
                val msg = "Faltan álbumes verificables para uno o más créditos del grupo."
                return publish(session, msg, isBusy = false) to ArtistDecisionCommitOutcome.Rejected(msg)
            }
            val cleanName = preferredName?.trim()?.takeIf { it.isNotEmpty() } ?: credits.first()
            val coordinator = ArtistIdentityMergeCoordinator(dao = identityDao, enrichmentDao = enrichmentDao, clock = clock)
            val inputs = credits.map { ArtistMergeCreditInput(it, (creditAlbumMap[it] ?: albumIds).size.coerceAtLeast(1)) }
            val unitTrackIds = decodeStringList(unit.trackIdsJson)
            val gen = session.workerGeneration
            val opId = evidencePayload.localMergeOperationId ?: "lmo_${sessionId}_${unit.unitId}_$gen"
            var committedIdentityId: String? = null
            val txError = try {
                database.withTransaction {
                    beforeCommitLocalMerge?.invoke(unit)
                    if (!isGenerationCurrent(sessionId, gen)) {
                        throw LocalMergeTransactionAbort("La sesión cambió durante el guardado local.")
                    }
                    if (credits.size >= 2) {
                        val activeVetoes = identityDao.getActiveVetoes(libraryId).map { it.vetoPairKey }.toSet()
                        for (i in credits.indices) {
                            for (j in i + 1 until credits.size) {
                                val cLeft = credits[i]
                                val cRight = credits[j]
                                if (ArtistIdentityResolutionEngine.hasActivePairVeto(
                                        activeVetoes = activeVetoes,
                                        leftCredit = cLeft,
                                        leftAlbumIds = creditAlbumMap[cLeft] ?: albumIds,
                                        rightCredit = cRight,
                                        rightAlbumIds = creditAlbumMap[cRight] ?: albumIds,
                                    )
                                ) {
                                    throw LocalMergeTransactionAbort("Existe una decisión previa de mantener separados $cLeft y $cRight.")
                                }
                            }
                        }
                    }
                    val preview = coordinator.buildPreview(
                        libraryId = libraryId,
                        preferredName = cleanName,
                        credits = inputs,
                        accreditation = null,
                        catalogueEpoch = session.catalogRevision,
                        creditAlbums = creditAlbumMap,
                    ) ?: throw LocalMergeTransactionAbort("No se pudo preparar la identidad local.")
                    val commitRes = coordinator.commitMerge(
                        preview = preview,
                        catalogueEpoch = session.catalogRevision,
                        localMergeOperationId = opId,
                    )
                    val appliedMerge = commitRes as? ArtistMergeCommitResult.Applied
                        ?: throw LocalMergeTransactionAbort(
                            (commitRes as? ArtistMergeCommitResult.Rejected)?.reasonEs
                                ?: "No se pudo guardar la identidad local.",
                        )
                    committedIdentityId = appliedMerge.targetIdentityId
                    val propagated = propagateCtxExclusionsToIdentity(
                        libraryId = libraryId,
                        identityId = appliedMerge.targetIdentityId,
                        mbid = null,
                        credits = credits,
                        albumIds = albumIds,
                        now = clock(),
                        creditAlbums = creditAlbumMap,
                        trackIds = unitTrackIds,
                        creditTracks = evidencePayload.creditTracks,
                    )
                    onLocalMergeInsideTransaction?.invoke(unit)
                    afterLocalMergeBeforeBookkeeping?.invoke(unit)
                    val latest = sessionDao.getUnit(sessionId, unitId)
                        ?: throw LocalMergeTransactionAbort("La sesión cambió durante el guardado local.")
                    val saved = sessionDao.replaceUnitIfGenerationMatches(
                        sessionId,
                        gen,
                        latest.copy(
                            classification = ArtistIdentityResolutionClass.SOLO_LOCAL.name,
                            evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                            proposedMbid = null,
                            proposedPreferredName = cleanName,
                            displayName = cleanName,
                            identityId = appliedMerge.targetIdentityId,
                            approvalState = ArtistEnrichmentUnitApproval.APPLIED.name,
                            explanationEs = "Identidad local confirmada en Michi (sin MBID externo).",
                            localEvidenceJson = json.encodeToString(
                                decodeLocalEvidence(latest.localEvidenceJson).copy(
                                    mergeJournalId = appliedMerge.journalId,
                                    localMergeOperationId = opId,
                                    propagatedExclusions = propagated,
                                ),
                            ),
                            updatedAtMs = clock(),
                        ),
                    )
                    if (!saved) {
                        throw LocalMergeTransactionAbort("La sesión cambió durante el guardado local.")
                    }
                }
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (abort: LocalMergeTransactionAbort) {
                abort.reasonEs
            }
            if (txError != null) {
                return publish(sessionDao.getSession(sessionId) ?: session, txError, isBusy = false) to
                    ArtistDecisionCommitOutcome.Rejected(txError)
            }
            val notice = "Guardado solo en Michi."
            return publish(sessionDao.getSession(sessionId) ?: session, notice, isBusy = false) to
                ArtistDecisionCommitOutcome.Persisted(identityId = committedIdentityId, unitId = unitId, noticeEs = notice)
        } finally {
            singleFlight.unlock()
        }
    }

    /** Selective single-field retry (e.g. C32/hero ONLY — zero research, zero bio/portrait transfer, E40). */
    suspend fun retryField(
        sessionId: String,
        unitId: String,
        field: ArtistEnrichmentField,
    ): ArtistEnrichmentSessionSnapshot {
        if (!singleFlight.tryLock()) return _state.value
        try {
            val session = sessionDao.getSession(sessionId) ?: return _state.value
            val unit = sessionDao.getUnit(sessionId, unitId) ?: return _state.value
            val now = clock()
            // Audit #2: enforce TTL, quota window, root match, and per-field session consent!
            if (now >= session.consentExpiresAtMs) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(
                    session.copy(status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name, updatedAtMs = now),
                    "La autorización de esta serie caducó. Renueva para reintentar.",
                    isBusy = false,
                )
            }
            val fieldQuotaUntil = when (field) {
                ArtistEnrichmentField.BIOGRAPHY -> maxOf(
                    quotaAuthority.activeCooldownUntil(ArtistProviderQuotaScope.MusicBrainz),
                    quotaAuthority.activeCooldownUntil(ArtistProviderQuotaScope.Wikipedia),
                )
                ArtistEnrichmentField.PORTRAIT, ArtistEnrichmentField.HERO -> 0L
            }
            if (fieldQuotaUntil > now) {
                return publish(session, "Proveedor en espera de cuota.", isBusy = false)
            }
            if (!rootMatchesSession(session)) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(
                    session.copy(status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name, updatedAtMs = now),
                    "La raíz musical cambió. Actualiza el catálogo antes de reintentar.",
                    isBusy = false,
                    foreignLibraryRejected = true,
                )
            }
            val fieldPermitted = when (field) {
                ArtistEnrichmentField.BIOGRAPHY -> session.allowBiography && !unit.bioExcludedByUser
                ArtistEnrichmentField.PORTRAIT -> session.allowPortrait && !unit.portraitExcludedByUser
                ArtistEnrichmentField.HERO -> session.allowHero && !unit.heroExcludedByUser
            }
            if (!fieldPermitted) {
                return publish(session, "Este campo no está autorizado o fue excluido manualmente.", isBusy = false)
            }
            if (unit.proposedMbid.isNullOrBlank() || unit.associationId.isNullOrBlank()) {
                return publish(session, "Esta unidad no tiene una identidad confirmada.", isBusy = false)
            }
            sessionDao.updateSessionStatus(
                sessionId, ArtistEnrichmentSessionStatus.RUNNING.name, session.workerGeneration, now,
            )
            publish(session.copy(status = ArtistEnrichmentSessionStatus.RUNNING.name, updatedAtMs = now), null, isBusy = true)
            val fieldError = when (field) {
                ArtistEnrichmentField.BIOGRAPHY -> unit.bioStatus == ArtistEnrichmentFieldStatus.ERROR.name
                ArtistEnrichmentField.PORTRAIT -> unit.portraitStatus == ArtistEnrichmentFieldStatus.ERROR.name
                ArtistEnrichmentField.HERO -> unit.heroStatus == ArtistEnrichmentFieldStatus.ERROR.name
            }
            val outcome = withRegisteredWorker(sessionId, session.workerGeneration) {
                downloadFieldsForUnit(
                    session = session,
                    unit = unit,
                    forceRefresh = fieldError,
                    repairOnly = false,
                    onlyField = field,
                    profileMemo = mutableMapOf(),
                )
            }
            if (outcome == DownloadPauseReason.SUPERSEDED || !isGenerationCurrent(sessionId, session.workerGeneration)) {
                return sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) } ?: _state.value
            }
            val nextStatus = when (outcome) {
                DownloadPauseReason.NETWORK -> ArtistEnrichmentSessionStatus.PAUSED_NETWORK
                DownloadPauseReason.STORAGE -> ArtistEnrichmentSessionStatus.PAUSED_STORAGE
                is DownloadPauseReason.QUOTA -> ArtistEnrichmentSessionStatus.PAUSED_QUOTA
                DownloadPauseReason.SUPERSEDED -> ArtistEnrichmentSessionStatus.CANCELLED
                DownloadPauseReason.NONE -> computeTerminalOrWaitingStatus(sessionId, session)
            }
            val endNow = clock()
            if (outcome is DownloadPauseReason.QUOTA) {
                sessionDao.updateSessionQuotaPause(
                    sessionId, nextStatus.name, outcome.retryAtMs, session.workerGeneration, endNow,
                )
            } else {
                sessionDao.updateSessionStatus(sessionId, nextStatus.name, session.workerGeneration, endNow)
            }
            return publish(sessionDao.getSession(sessionId) ?: session, null, isBusy = false)
        } finally {
            singleFlight.unlock()
        }
    }

    /**
     * Marks a photo/bio slot as excluded by the user so in-flight retries AND future
     * sessions never resurrect it until explicitly re-enabled (AE-AUD07 / E65).
     */
    suspend fun setFieldExcludedByUser(
        sessionId: String,
        unitId: String,
        field: ArtistEnrichmentField,
        excluded: Boolean,
    ): ArtistEnrichmentSessionSnapshot {
        val now = clock()
        when (field) {
            ArtistEnrichmentField.BIOGRAPHY -> sessionDao.setBioExcluded(sessionId, unitId, excluded, now)
            ArtistEnrichmentField.PORTRAIT -> sessionDao.setPortraitExcluded(sessionId, unitId, excluded, now)
            ArtistEnrichmentField.HERO -> sessionDao.setHeroExcluded(sessionId, unitId, excluded, now)
        }
        val unit = sessionDao.getUnit(sessionId, unitId)
        val libraryId = unit?.libraryId
        if (!libraryId.isNullOrBlank()) {
            // R513-03: Never write bare `credit:<norm>` which leaks exclusions across homonyms.
            // Use `id:` / `mbid:` when identity is known; otherwise use `ctx:<norm>:<albumScopeHash>`.
            // When re-enabling (`excluded = false`), also clear any matching `ctx:` key so it cannot resurrect.
            val idKeys = identityExclusionKeys(unit.identityId, unit.proposedMbid)
            val evidencePayload = decodeLocalEvidence(unit.localEvidenceJson)
            val ctxKeys = contextExclusionKeys(
                credits = decodeStringList(unit.creditsJson),
                albumIds = decodeStringList(unit.albumIdsJson),
                creditAlbums = evidencePayload.creditAlbums,
            )
            val keys = when {
                !excluded -> idKeys + ctxKeys
                idKeys.isNotEmpty() -> idKeys
                else -> ctxKeys
            }
            if (keys.isNotEmpty()) {
                // R5.1.5 T09: Ensure every explicit manual write strictly advances updatedAtMs past any
                // existing row on the same key/field, preventing same-ms undo clobber without schema changes.
                val existingMaxTs = sessionDao.getAllFieldExclusionsForLibrary(libraryId)
                    .filter { it.field == field.name && it.targetKey in keys }
                    .maxOfOrNull { it.updatedAtMs } ?: 0L
                val writeTs = maxOf(now, existingMaxTs + 1L)
                val records = if (!excluded) {
                    // R514-AUD03 (X08): Persist explicit re-enable (active=1, excluded=0) on target keys
                    // and deactivate older ctx: rows so an earlier exclusion cannot resurrect.
                    val primaryKeys = if (idKeys.isNotEmpty()) idKeys else ctxKeys
                    primaryKeys.map { key ->
                        ArtistEnrichmentFieldExclusionRecord(
                            libraryId = libraryId,
                            targetKey = key,
                            field = field.name,
                            excluded = false,
                            updatedAtMs = writeTs,
                            active = true,
                        )
                    } + (if (idKeys.isNotEmpty()) {
                        ctxKeys.map { key ->
                            ArtistEnrichmentFieldExclusionRecord(
                                libraryId = libraryId,
                                targetKey = key,
                                field = field.name,
                                excluded = false,
                                updatedAtMs = writeTs,
                                active = false,
                            )
                        }
                    } else emptyList())
                } else {
                    keys.map { key ->
                        ArtistEnrichmentFieldExclusionRecord(
                            libraryId = libraryId,
                            targetKey = key,
                            field = field.name,
                            excluded = true,
                            updatedAtMs = writeTs,
                            active = true,
                        )
                    }
                }
                sessionDao.upsertFieldExclusions(records)
            }
        }
        val session = sessionDao.getSession(sessionId) ?: return _state.value
        return publish(session, null, isBusy = singleFlight.isLocked)
    }

    /**
     * R5.1.5 D03/D05: Unified transactional standalone local grouping path sharing the exact
     * same journal, operationId, and rollback guarantees as session-backed confirmLocalOnly.
     */
    suspend fun confirmStandaloneLocalMerge(
        libraryId: String,
        preferredName: String,
        credits: List<ArtistMergeCreditInput>,
        creditAlbums: Map<String, List<String>>,
        catalogueEpoch: Long,
    ): ArtistMergeCommitResult {
        if (libraryId.isBlank() || credits.size < 2) {
            return ArtistMergeCommitResult.Rejected("Se requieren al menos dos créditos de la misma biblioteca.")
        }
        if (!singleFlight.tryLock()) {
            return ArtistMergeCommitResult.Rejected("Otra operación de artistas está en curso. Inténtalo de nuevo.")
        }
        val opId = "lmo_standalone_${libraryId}_${UUID.randomUUID()}"
        val coordinator = ArtistIdentityMergeCoordinator(dao = identityDao, enrichmentDao = enrichmentDao, clock = clock)
        return try {
            database.withTransaction {
                val activeVetoes = identityDao.getActiveVetoes(libraryId).map { it.vetoPairKey }.toSet()
                val creditNames = credits.map { it.literalCredit.trim() }
                for (i in creditNames.indices) {
                    for (j in i + 1 until creditNames.size) {
                        val cLeft = creditNames[i]
                        val cRight = creditNames[j]
                        if (ArtistIdentityResolutionEngine.hasActivePairVeto(
                                activeVetoes = activeVetoes,
                                leftCredit = cLeft,
                                leftAlbumIds = creditAlbums[cLeft].orEmpty(),
                                rightCredit = cRight,
                                rightAlbumIds = creditAlbums[cRight].orEmpty(),
                            )
                        ) {
                            return@withTransaction ArtistMergeCommitResult.Rejected(
                                "Existe una decisión previa de mantener separados $cLeft y $cRight.",
                            )
                        }
                    }
                }
                val preview = coordinator.buildPreview(
                    libraryId = libraryId,
                    preferredName = preferredName.trim().ifBlank { credits.first().literalCredit },
                    credits = credits,
                    accreditation = null,
                    catalogueEpoch = catalogueEpoch,
                    creditAlbums = creditAlbums,
                ) ?: return@withTransaction ArtistMergeCommitResult.Rejected("No se pudo preparar la unificación local.")
                if (preview.credits.size < 2) {
                    return@withTransaction ArtistMergeCommitResult.Rejected("Se requieren al menos dos créditos distintos para unificar.")
                }
                coordinator.commitMerge(
                    preview = preview,
                    catalogueEpoch = catalogueEpoch,
                    localMergeOperationId = opId,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Exception) {
            ArtistMergeCommitResult.Rejected("No se pudo guardar la unificación local: ${err.message ?: "error de persistencia"}.")
        } finally {
            singleFlight.unlock()
        }
    }

    /** Persists a durable "Keep Separate" veto surviving rescans and new evidence (E21, E53). */
    suspend fun keepSeparate(
        libraryId: String,
        leftCredit: String,
        rightCredit: String,
        leftAlbumScope: String = "",
        rightAlbumScope: String = "",
        sessionId: String? = null,
        unitId: String? = null,
    ): Boolean {
        val cleanLib = libraryId.trim()
        val cleanLeft = leftCredit.trim()
        val cleanRight = rightCredit.trim()
        if (cleanLib.isEmpty() || cleanLeft.isEmpty() || cleanRight.isEmpty()) return false
        val canonicalLeftScope = ArtistIdentityResolutionEngine.canonicalAlbumScope(listOf(leftAlbumScope))
        val canonicalRightScope = ArtistIdentityResolutionEngine.canonicalAlbumScope(listOf(rightAlbumScope))
        val leftKey = "$cleanLeft\u0001$canonicalLeftScope"
        val rightKey = "$cleanRight\u0001$canonicalRightScope"
        val pairKey = ArtistIdentityResolutionEngine.vetoPairKey(leftKey, rightKey)
        val now = clock()
        return try {
            database.withTransaction {
                identityDao.upsertVeto(
                    ArtistIdentityVetoRecord(
                        libraryId = cleanLib,
                        vetoPairKey = pairKey,
                        leftCreditKey = cleanLeft,
                        rightCreditKey = cleanRight,
                        leftAlbumScope = canonicalLeftScope,
                        rightAlbumScope = canonicalRightScope,
                        reason = "USER_KEEP_SEPARATE",
                        createdAtMs = now,
                        active = true,
                    ),
                )
                if (sessionId != null && unitId != null) {
                    val existingUnit = sessionDao.getUnit(sessionId, unitId)
                        ?: throw IllegalStateException("Unidad inexistente")
                    if (existingUnit.approvalState in setOf(
                            ArtistEnrichmentUnitApproval.APPLIED.name,
                            ArtistEnrichmentUnitApproval.APPROVED.name,
                        )
                    ) throw IllegalStateException("No se puede sobrescribir una decisión ya aplicada")
                    val rows = sessionDao.updateUnitApproval(
                        sessionId, unitId, ArtistEnrichmentUnitApproval.KEPT_SEPARATE.name, null, now,
                    )
                    if (rows != 1) throw IllegalStateException("No se pudo actualizar la unidad")
                }
            }
            if (sessionId != null) {
                refreshSessionStatusAndPublish(sessionId, "Decisión «Mantener separados» guardada.")
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    suspend fun revokeKeepSeparate(libraryId: String, vetoPairKey: String) {
        identityDao.deactivateVeto(libraryId, vetoPairKey)
    }

    suspend fun deferUnit(sessionId: String, unitId: String): Boolean {
        return try {
            val existingUnit = sessionDao.getUnit(sessionId, unitId) ?: return false
            if (existingUnit.approvalState in setOf(
                    ArtistEnrichmentUnitApproval.APPLIED.name,
                    ArtistEnrichmentUnitApproval.APPROVED.name,
                )
            ) return false
            val rows = sessionDao.updateUnitApproval(
                sessionId, unitId, ArtistEnrichmentUnitApproval.DEFERRED.name, null, clock(),
            )
            if (rows != 1) return false
            refreshSessionStatusAndPublish(sessionId, "Decisión aplazada para después.")
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    suspend fun dismissUnit(sessionId: String, unitId: String): Boolean {
        return try {
            val existingUnit = sessionDao.getUnit(sessionId, unitId) ?: return false
            if (existingUnit.approvalState in setOf(
                    ArtistEnrichmentUnitApproval.APPLIED.name,
                    ArtistEnrichmentUnitApproval.APPROVED.name,
                )
            ) return false
            val now = clock()
            val cleanedEv = decodeLocalEvidence(existingUnit.localEvidenceJson)
                .copy(
                    retryableDiscoveryError = false,
                    retryableErrorKind = null,
                    deferredDiscovery = false,
                    deferredQuotaProvider = null,
                    deferredQuotaUntilMs = 0L,
                )
            sessionDao.replaceUnit(
                existingUnit.copy(
                    approvalState = ArtistEnrichmentUnitApproval.DISMISSED.name,
                    localEvidenceJson = json.encodeToString(cleanedEv),
                    updatedAtMs = now,
                ),
            )
            refreshSessionStatusAndPublish(sessionId, "Sugerencia descartada.")
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun refreshSessionStatusAndPublish(sessionId: String, noticeEs: String) {
        val session = sessionDao.getSession(sessionId) ?: return
        val next = computeTerminalOrWaitingStatus(sessionId, session)
        if (next.name != session.status) {
            sessionDao.updateSessionStatus(sessionId, next.name, session.workerGeneration, clock())
        }
        sessionDao.getSession(sessionId)?.let { publish(it, noticeEs, isBusy = singleFlight.isLocked) }
    }

    suspend fun cancelSession(sessionId: String) {
        val session = sessionDao.getSession(sessionId) ?: return
        val priorGen = session.workerGeneration
        cancelledSessionId = sessionId
        val now = clock()
        sessionDao.bumpWorkerGeneration(sessionId, priorGen, now)
        val updated = sessionDao.getSession(sessionId) ?: return
        sessionDao.updateSessionStatus(
            sessionId, ArtistEnrichmentSessionStatus.CANCELLED.name, updated.workerGeneration, now,
        )
        val handle = activeWorker
        if (handle != null && handle.sessionId == sessionId && handle.generation == priorGen) {
            handle.job.cancel()
            if (activeWorker === handle) activeWorker = null
        }
        publish(
            updated.copy(status = ArtistEnrichmentSessionStatus.CANCELLED.name, updatedAtMs = now),
            "Operación cancelada. Los resultados ya verificados se conservan.",
            isBusy = false,
        )
    }

    private sealed interface DownloadPauseReason {
        data object NONE : DownloadPauseReason
        data object NETWORK : DownloadPauseReason
        data object STORAGE : DownloadPauseReason
        data object SUPERSEDED : DownloadPauseReason
        data class QUOTA(val retryAtMs: Long) : DownloadPauseReason
    }

    private suspend fun executeSessionInternal(
        session: ArtistEnrichmentSessionRecord,
        mode: ArtistEnrichmentRunMode,
    ): ArtistEnrichmentSessionSnapshot {
        val sessionId = session.sessionId
        val nowStart = clock()
        sessionDao.updateSessionStatus(
            sessionId, ArtistEnrichmentSessionStatus.RUNNING.name, session.workerGeneration, nowStart,
        )
        publish(session.copy(status = ArtistEnrichmentSessionStatus.RUNNING.name), null, isBusy = true)

        if (mode == ArtistEnrichmentRunMode.UNIFY) {
            // R513-02: Recover any previously APPROVED local proposals interrupted before completion.
            val recoveredLocal = applyApprovedUnits(session, session.workerGeneration)
            if (recoveredLocal.generationSuperseded) {
                return sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) } ?: _state.value
            }
            if (recoveredLocal.contextInvalidated) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, clock(),
                )
                return sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) } ?: _state.value
            }
            if (recoveredLocal.storagePaused) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.PAUSED_STORAGE.name,
                    session.workerGeneration, clock(),
                )
                return sessionDao.getSession(sessionId)?.let { publish(it, "Espacio insuficiente. Las aprobaciones pendientes se conservan.", isBusy = false) } ?: _state.value
            }
            // AE-AUD01 / E03, E19, E20, E23, E24: Real strictly-offline local variant detection.
            // Zero network calls, zero downloads; emits reversible GROUP_PROPOSAL(LOCAL_ONLY) records.
            val allUnits = sessionDao.getUnits(sessionId)
            val eligibleUnits = allUnits.filter { unit ->
                val evidence = decodeLocalEvidence(unit.localEvidenceJson)
                unit.unitKind == ArtistEnrichmentUnitKind.SINGLE_CREDIT.name &&
                    unit.proposedMbid == null &&
                    !evidence.sourceReadOnly &&
                    evidence.hasVerifiedLocalOwner &&
                    !unit.libraryId.isNullOrBlank()
            }
            val vetoesByLibrary = mutableMapOf<String, Set<String>>()
            val replacedIds = mutableListOf<String>()
            val newProposals = mutableListOf<ArtistEnrichmentUnitRecord>()
            val groupedByKey = eligibleUnits.groupBy { u ->
                val credit = decodeStringList(u.creditsJson).firstOrNull().orEmpty()
                u.libraryId.orEmpty() to ArtistIdentityResolutionEngine.discoveryKey(credit)
            }
            for ((groupKey, members) in groupedByKey) {
                val (libId, discKey) = groupKey
                if (libId.isBlank() || discKey.isBlank() || members.size < 2) continue
                val distinctCredits = members.flatMap { decodeStringList(it.creditsJson) }.distinct()
                if (distinctCredits.size < 2) continue
                // Never auto-propose merges for compilations or collaborations ("feat.", "&", etc.).
                if (distinctCredits.any { ArtistIdentityResolutionEngine.isCompilationOrCollaboration(it) }) continue
                val vetoes = vetoesByLibrary.getOrPut(libId) {
                    identityDao.getActiveVetoes(libId).map { it.vetoPairKey }.toSet()
                }
                // Pairwise veto clustering (no transitive merges, E54).
                val clusters = mutableListOf<MutableList<ArtistEnrichmentUnitRecord>>()
                for (member in members) {
                    val mCredit = decodeStringList(member.creditsJson).firstOrNull().orEmpty()
                    val mAlbums = decodeStringList(member.albumIdsJson)
                    val targetCluster = clusters.firstOrNull { cluster ->
                        cluster.all { peer ->
                            val pCredit = decodeStringList(peer.creditsJson).firstOrNull().orEmpty()
                            val pAlbums = decodeStringList(peer.albumIdsJson)
                            !ArtistIdentityResolutionEngine.hasActivePairVeto(
                                activeVetoes = vetoes,
                                leftCredit = mCredit,
                                leftAlbumIds = mAlbums,
                                rightCredit = pCredit,
                                rightAlbumIds = pAlbums,
                            )
                        }
                    }
                    if (targetCluster != null) targetCluster += member
                    else clusters += mutableListOf(member)
                }
                for (cluster in clusters) {
                    val clusterCredits = cluster.flatMap { decodeStringList(it.creditsJson) }.distinct()
                    if (clusterCredits.size < 2) continue
                    cluster.forEach { replacedIds += it.unitId }
                    val mergedAlbums = cluster.flatMap { decodeStringList(it.albumIdsJson) }.distinct().sorted()
                    val mergedTracks = cluster.flatMap { decodeStringList(it.trackIdsJson) }.distinct().sorted()
                    val mergedCreditAlbums = linkedMapOf<String, List<String>>()
                    val mergedCreditTracks = linkedMapOf<String, List<String>>()
                    for (member in cluster) {
                        val mCredits = decodeStringList(member.creditsJson)
                        val mAlbums = decodeStringList(member.albumIdsJson)
                        val mTracks = decodeStringList(member.trackIdsJson)
                        val mEvidence = decodeLocalEvidence(member.localEvidenceJson)
                        for (c in mCredits) {
                            mergedCreditAlbums[c] = (mEvidence.creditAlbums[c] ?: mAlbums).distinct().sorted()
                            mergedCreditTracks[c] = (mEvidence.creditTracks[c] ?: mTracks).distinct().sorted()
                        }
                    }
                    val preferred = clusterCredits.first()
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                        .digest("$libId\u0000LOCAL\u0000${clusterCredits.sorted().joinToString("\u0001")}\u0000${mergedAlbums.joinToString("\u0001")}".toByteArray(Charsets.UTF_8))
                        .take(8)
                        .joinToString("") { "%02x".format(it.toInt() and 255) }
                    newProposals += ArtistEnrichmentUnitRecord(
                        sessionId = sessionId,
                        unitId = "lgrp_$digest",
                        libraryId = libId,
                        unitKind = ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name,
                        displayName = preferred,
                        creditsJson = json.encodeToString(clusterCredits),
                        albumIdsJson = json.encodeToString(mergedAlbums),
                        trackIdsJson = json.encodeToString(mergedTracks),
                        classification = ArtistIdentityResolutionClass.ALTA_CONFIANZA.name,
                        evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                        proposedMbid = null,
                        proposedPreferredName = preferred,
                        approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                        explanationEs = "Propuesta local sin conexión: ${clusterCredits.size} grafías compatibles (${clusterCredits.joinToString(" · ")}). Sin MBID externo.",
                        localEvidenceJson = json.encodeToString(
                            ArtistUnitLocalEvidencePayload(
                                creditAlbums = mergedCreditAlbums,
                                creditTracks = mergedCreditTracks,
                            ),
                        ),
                        workerGeneration = session.workerGeneration,
                        updatedAtMs = clock(),
                    )
                }
            }
            if (newProposals.isNotEmpty()) {
                if (!sessionDao.replaceGroupedUnitsIfGenerationMatches(
                        sessionId = sessionId,
                        expectedGeneration = session.workerGeneration,
                        deleteIds = replacedIds,
                        upsertUnitsList = newProposals,
                    )
                ) {
                    return sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) } ?: _state.value
                }
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.AWAITING_APPROVAL.name, session.workerGeneration, clock(),
                )
                return publish(
                    sessionDao.getSession(sessionId) ?: session,
                    "${newProposals.size} propuesta(s) de unificación local lista(s) para confirmar sin conexión.",
                    isBusy = false,
                )
            }
            sessionDao.updateSessionStatus(
                sessionId, ArtistEnrichmentSessionStatus.COMPLETED.name, session.workerGeneration, clock(),
            )
            return publish(
                sessionDao.getSession(sessionId) ?: session,
                "Análisis local completado sin conexión. No se detectaron variantes compatibles.",
                isBusy = false,
            )
        }

        val rootMatches = session.rootSourceId == "local" ||
            rootStampProvider()?.let { it.sourceId == session.rootSourceId && it.epoch == session.rootEpoch } == true
        if (!rootMatches) {
            sessionDao.updateSessionStatus(
                sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                session.workerGeneration, clock(),
            )
            return publish(
                session.copy(status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name),
                "La biblioteca o raíz musical cambió. Actualiza el catálogo antes de reanudar.",
                isBusy = false,
            )
        }
        val profileMemo = mutableMapOf<Pair<String, ArtistProfileFetchStages>, ArtistExternalProfile>()
        var networkPaused = false
        var storagePaused = false
        var contextInvalidated = false
        var generationSuperseded = false
        var quotaPauseUntil = 0L

        // R513-02: Recover any previously APPROVED collective intent interrupted mid-Phase-1
        // before running downloads or discovery (no second approval needed, approvalCount untouched).
        val recoveredPhase1 = applyApprovedUnits(session, session.workerGeneration)
        if (recoveredPhase1.generationSuperseded) {
            return sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) } ?: _state.value
        }
        if (recoveredPhase1.contextInvalidated) {
            contextInvalidated = true
        } else if (recoveredPhase1.storagePaused) {
            storagePaused = true
        }

        // Step 1: Download authorized fields for ALREADY-CONFIRMED identities FIRST (E28, E52).
        if (!contextInvalidated && !storagePaused &&
            mode != ArtistEnrichmentRunMode.IDENTIFY &&
            (session.allowBiography || session.allowPortrait || session.allowHero)
        ) {
            val confirmed = sessionDao.getUnits(sessionId).filter {
                it.classification == ArtistIdentityResolutionClass.RESUELTA.name &&
                    it.proposedMbid != null && it.associationId != null
            }
            val confirmedPreload = preloadUnitsByNormCredit(confirmed.mapNotNull { it.libraryId })
            for (unit in confirmed) {
                if (!isGenerationCurrent(sessionId, session.workerGeneration)) {
                    generationSuperseded = true
                    break
                }
                if (clock() >= session.consentExpiresAtMs || !rootMatchesSession(session)) {
                    contextInvalidated = true
                    break
                }
                if (mode == ArtistEnrichmentRunMode.COMPLETE_NEW &&
                    unit.bioStatus == ArtistEnrichmentFieldStatus.READY.name &&
                    unit.portraitStatus == ArtistEnrichmentFieldStatus.READY.name &&
                    unit.heroStatus == ArtistEnrichmentFieldStatus.READY.name
                ) {
                    continue
                }
                val pause = downloadFieldsForUnit(
                    session = session,
                    unit = unit,
                    forceRefresh = mode == ArtistEnrichmentRunMode.UPDATE,
                    repairOnly = mode == ArtistEnrichmentRunMode.REPAIR,
                    onlyField = null,
                    profileMemo = profileMemo,
                    preloadedUnitsByLib = confirmedPreload,
                )
                when (pause) {
                    DownloadPauseReason.NETWORK -> {
                        networkPaused = true
                        break
                    }
                    DownloadPauseReason.STORAGE -> {
                        storagePaused = true
                        break
                    }
                    DownloadPauseReason.SUPERSEDED -> {
                        generationSuperseded = true
                        break
                    }
                    is DownloadPauseReason.QUOTA -> {
                        quotaPauseUntil = maxOf(quotaPauseUntil, pause.retryAtMs)
                        // R514-AUD01 (Q02/Q05): Continue advancing independent confirmed units/providers.
                    }
                    DownloadPauseReason.NONE -> Unit
                }
            }
        }

        // Step 2: Discover & classify pending credits (if permitted and not paused).
        val mbCooldownUntil = quotaAuthority.activeCooldownUntil(ArtistProviderQuotaScope.MusicBrainz)
        if (!networkPaused && !storagePaused && !contextInvalidated && !generationSuperseded &&
            cancelledSessionId != sessionId &&
            session.allowIdentifyPending &&
            mode in setOf(
                ArtistEnrichmentRunMode.INTELLIGENT,
                ArtistEnrichmentRunMode.IDENTIFY,
                ArtistEnrichmentRunMode.COMPLETE_NEW,
            )
        ) {
            val allSessionUnits = sessionDao.getUnits(sessionId)
            val pendingDiscovery = allSessionUnits.filter {
                val ev = decodeLocalEvidence(it.localEvidenceJson)
                it.unitKind == ArtistEnrichmentUnitKind.SINGLE_CREDIT.name &&
                    it.proposedMbid == null &&
                    !ev.sourceReadOnly &&
                    ev.hasVerifiedLocalOwner &&
                    (
                        it.classification == ArtistIdentityResolutionClass.BLOQUEADA.name ||
                            (it.classification == ArtistIdentityResolutionClass.ERROR_TEMPORAL.name &&
                                (mbCooldownUntil <= clock() || ev.deferredDiscovery || ev.retryableDiscoveryError)) ||
                            ev.deferredDiscovery ||
                            ev.retryableDiscoveryError
                        )
            }
            if (mbCooldownUntil > clock() && pendingDiscovery.isNotEmpty()) {
                // R514-AUD01 (Q01/Q04): Defer only MusicBrainz-dependent discovery units; never false COMPLETED.
                quotaPauseUntil = maxOf(quotaPauseUntil, mbCooldownUntil)
                for (unit in pendingDiscovery) {
                    if (!isGenerationCurrent(sessionId, session.workerGeneration)) {
                        generationSuperseded = true
                        break
                    }
                    markUnitDeferredQuota(
                        sessionId = sessionId,
                        unitId = unit.unitId,
                        scope = ArtistProviderQuotaScope.MusicBrainz,
                        retryAtMs = mbCooldownUntil,
                        gen = session.workerGeneration,
                        deferredDiscovery = true,
                    )
                }
            }
            val discoveryResults = mutableListOf<ArtistEnrichmentUnitRecord>()
            val vetoesByLibrary = mutableMapOf<String, Set<String>>()

            if (mbCooldownUntil <= clock()) {
                for (unit in pendingDiscovery) {
                    if (!isGenerationCurrent(sessionId, session.workerGeneration)) {
                        generationSuperseded = true
                        break
                    }
                    if (clock() >= session.consentExpiresAtMs || !rootMatchesSession(session)) {
                        contextInvalidated = true
                        break
                    }
                    if (!networkPermitted()) {
                        networkPaused = true
                        break
                    }
                    val libId = unit.libraryId ?: continue
                    val credit = decodeStringList(unit.creditsJson).firstOrNull() ?: continue
                    val albumIds = decodeStringList(unit.albumIdsJson)
                    val persistedEvidence = decodeLocalEvidence(unit.localEvidenceJson)
                    val discovered = discoverAndClassifySingleCredit(
                        session = session,
                        unit = unit,
                        libraryId = libId,
                        credit = credit,
                        albumIds = albumIds,
                        persistedEvidence = persistedEvidence,
                    )
                    // AE-AUD03 + DeepSeek P2: preserve concurrent user exclusion flags when persisting discovery.
                    val latestUnitForExcl = sessionDao.getUnit(sessionId, unit.unitId)
                    val mergedDiscoveredUnit = if (latestUnitForExcl != null) {
                        discovered.unit.copy(
                            bioExcludedByUser = latestUnitForExcl.bioExcludedByUser,
                            portraitExcludedByUser = latestUnitForExcl.portraitExcludedByUser,
                            heroExcludedByUser = latestUnitForExcl.heroExcludedByUser,
                            bioStatus = if (latestUnitForExcl.bioExcludedByUser) ArtistEnrichmentFieldStatus.EXCLUDED.name else discovered.unit.bioStatus,
                            portraitStatus = if (latestUnitForExcl.portraitExcludedByUser) ArtistEnrichmentFieldStatus.EXCLUDED.name else discovered.unit.portraitStatus,
                            heroStatus = if (latestUnitForExcl.heroExcludedByUser) ArtistEnrichmentFieldStatus.EXCLUDED.name else discovered.unit.heroStatus,
                        )
                    } else discovered.unit
                    val persisted = sessionDao.replaceUnitIfGenerationMatches(
                        sessionId = sessionId,
                        expectedGeneration = session.workerGeneration,
                        unit = mergedDiscoveredUnit,
                    )
                    if (!persisted) {
                        generationSuperseded = true
                        break
                    }
                    discoveryResults += mergedDiscoveredUnit
                    vetoesByLibrary.getOrPut(libId) {
                        identityDao.getActiveVetoes(libId).map { it.vetoPairKey }.toSet()
                    }
                    if (discovered.quotaRetryAtMs > 0L) {
                        quotaPauseUntil = maxOf(quotaPauseUntil, discovered.quotaRetryAtMs)
                        // Defer remaining discovery units for this provider so none are falsely considered done.
                        val currentIdx = pendingDiscovery.indexOfFirst { it.unitId == unit.unitId }
                        if (currentIdx >= 0) {
                            for (remainingUnit in pendingDiscovery.drop(currentIdx + 1)) {
                                markUnitDeferredQuota(
                                    sessionId = sessionId,
                                    unitId = remainingUnit.unitId,
                                    scope = ArtistProviderQuotaScope.MusicBrainz,
                                    retryAtMs = discovered.quotaRetryAtMs,
                                    gen = session.workerGeneration,
                                    deferredDiscovery = true,
                                )
                            }
                        }
                        break
                    }
                }
            }

            // AE-AUD08: recover & regroup ALL pending ALTA_CONFIANZA proposals across interrupted runs
            // together with newly discovered credits (no transitive merges, veto-safe, generation-fenced).
            if (!generationSuperseded) {
                val priorReliableUnits = sessionDao.getUnits(sessionId).filter {
                    it.classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA.name &&
                        it.approvalState == ArtistEnrichmentUnitApproval.PENDING.name &&
                        canonicalArtistMbid(it.proposedMbid) != null
                }
                if (priorReliableUnits.isNotEmpty() || discoveryResults.isNotEmpty()) {
                    val existingIdsToReplace = mutableSetOf<String>()
                    val protectedLegacyMbids = mutableSetOf<Pair<String, String>>()
                    val combinedReliable = mutableMapOf<String, ArtistEnrichmentUnitRecord>()
                    for (existing in priorReliableUnits) {
                        val libId = existing.libraryId ?: continue
                        vetoesByLibrary.getOrPut(libId) {
                            identityDao.getActiveVetoes(libId).map { it.vetoPairKey }.toSet()
                        }
                        if (existing.unitKind == ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name) {
                            // Flatten prior group temporarily so a newly arrived alias joins it cleanly.
                            // R513-06: Require exact per-credit track ownership; if missing, fail-closed and keep group intact.
                            val mCredits = decodeStringList(existing.creditsJson)
                            val mAlbums = decodeStringList(existing.albumIdsJson)
                            val mEv = decodeLocalEvidence(existing.localEvidenceJson)
                            val hasExactCreditTracks = mCredits.all { c -> mEv.creditTracks[c] != null }
                            if (!hasExactCreditTracks) {
                                canonicalArtistMbid(existing.proposedMbid)?.let { protectedLegacyMbids += libId to it }
                                continue
                            }
                            existingIdsToReplace += existing.unitId
                            mCredits.forEachIndexed { idx, c ->
                                val cAlbums = (mEv.creditAlbums[c] ?: mAlbums).distinct().sorted()
                                val cTracks = requireNotNull(mEv.creditTracks[c]).distinct().sorted()
                                val flatId = "flat_${existing.unitId}_$idx"
                                combinedReliable[flatId] = existing.copy(
                                    unitId = flatId,
                                    unitKind = ArtistEnrichmentUnitKind.SINGLE_CREDIT.name,
                                    displayName = c,
                                    creditsJson = json.encodeToString(listOf(c)),
                                    albumIdsJson = json.encodeToString(cAlbums),
                                    trackIdsJson = json.encodeToString(cTracks),
                                    localEvidenceJson = json.encodeToString(
                                        mEv.copy(
                                            creditAlbums = mapOf(c to cAlbums),
                                            creditTracks = mapOf(c to cTracks),
                                        ),
                                    ),
                                )
                            }
                        } else {
                            combinedReliable[existing.unitId] = existing
                        }
                    }
                    for (fresh in discoveryResults) {
                        val freshMbid = canonicalArtistMbid(fresh.proposedMbid)
                        if (fresh.classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA.name &&
                            freshMbid != null &&
                            (fresh.libraryId.orEmpty() to freshMbid) !in protectedLegacyMbids
                        ) {
                            combinedReliable[fresh.unitId] = fresh
                        }
                    }
                    if (combinedReliable.isNotEmpty()) {
                        val grouped = groupReliableProposals(
                            session = session,
                            discovered = combinedReliable.values.toList(),
                            vetoesByLibrary = vetoesByLibrary,
                        )
                        val deleteIds = (existingIdsToReplace + grouped.replacedUnitIds).toList()
                        val kept = sessionDao.replaceGroupedUnitsIfGenerationMatches(
                            sessionId = sessionId,
                            expectedGeneration = session.workerGeneration,
                            deleteIds = deleteIds,
                            upsertUnitsList = grouped.finalUnits,
                        )
                        if (!kept) generationSuperseded = true
                    }
                }
            }
        }

        if (generationSuperseded || !isGenerationCurrent(sessionId, session.workerGeneration)) {
            return sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) } ?: _state.value
        }

        val latest = sessionDao.getSession(sessionId) ?: session
        val computedNext = computeTerminalOrWaitingStatus(sessionId, latest)
        val nextStatus = when {
            cancelledSessionId == sessionId -> ArtistEnrichmentSessionStatus.CANCELLED
            contextInvalidated -> ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED
            storagePaused -> ArtistEnrichmentSessionStatus.PAUSED_STORAGE
            networkPaused -> ArtistEnrichmentSessionStatus.PAUSED_NETWORK
            quotaPauseUntil > clock() -> ArtistEnrichmentSessionStatus.PAUSED_QUOTA
            else -> computedNext
        }
        val endNow = clock()
        if (nextStatus == ArtistEnrichmentSessionStatus.PAUSED_QUOTA) {
            val deadline = if (quotaPauseUntil > endNow) quotaPauseUntil
            else effectiveQuotaForSession(latest, sessionDao.getUnits(sessionId)).first
            sessionDao.updateSessionQuotaPause(
                sessionId, nextStatus.name, deadline, latest.workerGeneration, endNow,
            )
        } else {
            sessionDao.updateSessionStatus(sessionId, nextStatus.name, latest.workerGeneration, endNow)
        }
        return publish(
            sessionDao.getSession(sessionId) ?: latest,
            when (nextStatus) {
                ArtistEnrichmentSessionStatus.PAUSED_NETWORK -> "Red no permitida o sin conexión. Puedes continuar con acciones locales."
                ArtistEnrichmentSessionStatus.PAUSED_STORAGE -> "Espacio insuficiente en disco. Libera espacio para reanudar."
                ArtistEnrichmentSessionStatus.PAUSED_QUOTA -> "Límite temporal del proveedor alcanzado. Solo este caso queda en espera."
                ArtistEnrichmentSessionStatus.AWAITING_APPROVAL -> "Propuestas listas para revisar y confirmar."
                else -> null
            },
            isBusy = false,
        )
    }

    private data class DiscoveryUnitOutcome(
        val unit: ArtistEnrichmentUnitRecord,
        val quotaRetryAtMs: Long = 0L,
    )

    /**
     * R5.1.5 P02: Evaluates EVERY credit in a single- or multi-credit unit using each credit's own
     * album/track context (never `firstOrNull()` only). Merges candidates deterministically and
     * promotes to ALTA_CONFIANZA only if every member independently resolves to the same MBID
     * without active pairwise vetoes.
     */
    private suspend fun discoverUnitAcrossCredits(
        session: ArtistEnrichmentSessionRecord,
        unit: ArtistEnrichmentUnitRecord,
        persistedEvidence: ArtistUnitLocalEvidencePayload,
        explicitScopedConsent: Boolean = false,
        sourcesByCredit: Map<String, ArtistBatchSourceContext> = emptyMap(),
    ): DiscoveryUnitOutcome {
        val libId = unit.libraryId ?: return DiscoveryUnitOutcome(
            unit.copy(
                classification = ArtistIdentityResolutionClass.BLOQUEADA.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                explanationEs = "Sin biblioteca verificable.",
                updatedAtMs = clock(),
            ),
        )
        val credits = decodeStringList(unit.creditsJson).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (credits.isEmpty()) return DiscoveryUnitOutcome(unit)
        val albumIds = decodeStringList(unit.albumIdsJson)
        if (credits.size == 1) {
            return discoverAndClassifySingleCredit(
                session = session,
                unit = unit,
                libraryId = libId,
                credit = credits.single(),
                albumIds = persistedEvidence.creditAlbums[credits.single()] ?: albumIds,
                persistedEvidence = persistedEvidence,
                explicitScopedConsent = explicitScopedConsent,
                overrideContext = sourcesByCredit[credits.single()],
            )
        }
        val outcomes = mutableListOf<DiscoveryUnitOutcome>()
        var quotaUntil = 0L
        for (credit in credits) {
            val memberAlbums = persistedEvidence.creditAlbums[credit] ?: albumIds
            val memberSource = sourcesByCredit[credit]
            val memberEvidence = if (memberSource != null) {
                persistedEvidence.copy(
                    albumTitles = memberSource.albumTitles.toList().sorted(),
                    trackTitles = memberSource.trackTitles.toList().sorted(),
                    trackDurationsMs = memberSource.trackDurationsMs,
                    embeddedArtistMbids = memberSource.embeddedArtistMbids.toList().sorted(),
                    embeddedRecordingMbids = memberSource.embeddedRecordingMbids.toList().sorted(),
                    embeddedReleaseMbids = memberSource.embeddedReleaseMbids.toList().sorted(),
                    allTracksIndividuallyCorroborated = memberSource.allTracksIndividuallyCorroborated,
                )
            } else {
                persistedEvidence
            }
            val res = discoverAndClassifySingleCredit(
                session = session,
                unit = unit,
                libraryId = libId,
                credit = credit,
                albumIds = memberAlbums,
                persistedEvidence = memberEvidence,
                explicitScopedConsent = explicitScopedConsent,
                overrideContext = memberSource,
            )
            outcomes += res
            if (res.quotaRetryAtMs > clock()) {
                quotaUntil = maxOf(quotaUntil, res.quotaRetryAtMs)
                break
            }
        }
        val allCandidates = outcomes.flatMap { out ->
            runCatching { json.decodeFromString<List<ArtistEnrichmentCandidateSummary>>(out.unit.candidatesJson) }
                .getOrDefault(emptyList())
        }.distinctBy { canonicalArtistMbid(it.mbid) ?: it.mbid }
        val activeVetoes = identityDao.getActiveVetoes(libId).map { it.vetoPairKey }.toSet()
        val hasVeto = credits.indices.any { i ->
            (i + 1 until credits.size).any { j ->
                val l = credits[i]; val r = credits[j]
                ArtistIdentityResolutionEngine.hasActivePairVeto(
                    activeVetoes = activeVetoes,
                    leftCredit = l,
                    leftAlbumIds = persistedEvidence.creditAlbums[l] ?: albumIds,
                    rightCredit = r,
                    rightAlbumIds = persistedEvidence.creditAlbums[r] ?: albumIds,
                )
            }
        }
        val completedAll = outcomes.size == credits.size
        val anyQuota = quotaUntil > clock()
        val anyRetryableError = outcomes.any {
            val ev = decodeLocalEvidence(it.unit.localEvidenceJson)
            ev.retryableDiscoveryError || (it.unit.classification == ArtistIdentityResolutionClass.ERROR_TEMPORAL.name && !ev.deferredDiscovery)
        }
        val distinctHighMbids = outcomes.mapNotNull { canonicalArtistMbid(it.unit.proposedMbid) }.distinct()
        val allHighSameMbid = completedAll && !anyQuota && !anyRetryableError && !hasVeto &&
            outcomes.all { it.unit.classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA.name } &&
            distinctHighMbids.size == 1
        val anyMatch = outcomes.any { it.unit.classification in setOf(
            ArtistIdentityResolutionClass.ALTA_CONFIANZA.name,
            ArtistIdentityResolutionClass.PROBABLE.name,
            ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO.name,
        ) }
        val nextClass = when {
            anyQuota -> ArtistIdentityResolutionClass.ERROR_TEMPORAL
            anyRetryableError -> ArtistIdentityResolutionClass.ERROR_TEMPORAL
            allHighSameMbid -> ArtistIdentityResolutionClass.ALTA_CONFIANZA
            hasVeto || distinctHighMbids.size > 1 -> ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO
            anyMatch -> ArtistIdentityResolutionClass.PROBABLE
            outcomes.all { it.unit.classification == ArtistIdentityResolutionClass.SIN_FUENTE.name } -> ArtistIdentityResolutionClass.SIN_FUENTE
            else -> ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO
        }
        val nextEvidence = when {
            allHighSameMbid && outcomes.all { it.unit.evidenceLevel == ArtistIdentityEvidenceLevel.TRACK_CORROBORATED.name } ->
                ArtistIdentityEvidenceLevel.TRACK_CORROBORATED
            allHighSameMbid -> ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED
            else -> ArtistIdentityEvidenceLevel.NONE
        }
        val explanation = when {
            anyQuota -> "MusicBrainz en espera por cuota temporal antes de completar el grupo."
            anyRetryableError -> "Uno o más créditos del grupo fallaron temporalmente. Puedes reintentar."
            allHighSameMbid -> "Los ${credits.size} créditos coinciden independientemente con la misma identidad."
            hasVeto -> "Existe una decisión previa de mantener separados créditos de este grupo."
            distinctHighMbids.size > 1 -> "Los créditos del grupo apuntan a candidatos distintos; revisa manualmente."
            allCandidates.isNotEmpty() -> "Coincidencias parciales para ${credits.size} créditos. Revisa y elige manualmente."
            else -> "Sin coincidencias concluyentes para todos los créditos del grupo."
        }
        val updatedEvidence = persistedEvidence.copy(
            deferredQuotaProvider = if (anyQuota) ArtistProviderQuotaScope.MusicBrainz.key else null,
            deferredQuotaUntilMs = if (anyQuota) quotaUntil else 0L,
            deferredDiscovery = anyQuota,
            retryableDiscoveryError = anyRetryableError && !anyQuota,
            retryableErrorKind = if (anyRetryableError && !anyQuota) "MULTI_CREDIT_PARTIAL_ERROR" else null,
        )
        return DiscoveryUnitOutcome(
            unit = unit.copy(
                classification = nextClass.name,
                evidenceLevel = nextEvidence.name,
                proposedMbid = if (allHighSameMbid) distinctHighMbids.single() else null,
                proposedPreferredName = if (allHighSameMbid) outcomes.first().unit.proposedPreferredName else unit.proposedPreferredName,
                candidatesJson = json.encodeToString(allCandidates),
                approvalState = if (nextClass == ArtistIdentityResolutionClass.ALTA_CONFIANZA ||
                    nextClass == ArtistIdentityResolutionClass.PROBABLE ||
                    nextClass == ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO
                ) {
                    ArtistEnrichmentUnitApproval.PENDING.name
                } else {
                    ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name
                },
                explanationEs = explanation,
                localEvidenceJson = json.encodeToString(updatedEvidence),
                updatedAtMs = clock(),
            ),
            quotaRetryAtMs = quotaUntil,
        )
    }

    private suspend fun discoverAndClassifySingleCredit(
        session: ArtistEnrichmentSessionRecord,
        unit: ArtistEnrichmentUnitRecord,
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        persistedEvidence: ArtistUnitLocalEvidencePayload,
        explicitScopedConsent: Boolean = false,
        overrideContext: ArtistBatchSourceContext? = null,
    ): DiscoveryUnitOutcome {
        val now = clock()
        // Defense in depth: re-check authorization right before any external gateway call (P02).
        if (!explicitScopedConsent && (!session.allowIdentifyPending || !modeAllowsExternalDiscovery(session.mode) || now >= session.consentExpiresAtMs || !rootMatchesSession(session))) {
            return DiscoveryUnitOutcome(
                unit = unit.copy(
                    classification = ArtistIdentityResolutionClass.BLOQUEADA.name,
                    evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                    approvalState = ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name,
                    explanationEs = "Consulta externa no autorizada para esta sesión.",
                    updatedAtMs = now,
                ),
            )
        }
        val mbUntil = quotaAuthority.activeCooldownUntil(ArtistProviderQuotaScope.MusicBrainz)
        if (mbUntil > now) {
            return DiscoveryUnitOutcome(
                unit = unit.copy(
                    classification = ArtistIdentityResolutionClass.ERROR_TEMPORAL.name,
                    evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                    approvalState = ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name,
                    explanationEs = "MusicBrainz en espera por cuota temporal antes de consultar.",
                    localEvidenceJson = json.encodeToString(
                        persistedEvidence.copy(
                            deferredQuotaProvider = ArtistProviderQuotaScope.MusicBrainz.key,
                            deferredQuotaUntilMs = mbUntil,
                            deferredDiscovery = true,
                        ),
                    ),
                    updatedAtMs = now,
                ),
                quotaRetryAtMs = mbUntil,
            )
        }
        val gateway = gatewayProvider()
        val localCtx = overrideContext ?: pendingLocalContexts[unit.unitId]
        val localInput = ArtistLocalEvidenceInput(
            libraryId = libraryId,
            literalCredit = credit,
            albumTitles = localCtx?.albumTitles ?: persistedEvidence.albumTitles.toSet(),
            trackTitles = localCtx?.trackTitles ?: persistedEvidence.trackTitles.toSet(),
            trackDurationsMs = localCtx?.trackDurationsMs ?: persistedEvidence.trackDurationsMs,
            embeddedArtistMbids = localCtx?.embeddedArtistMbids ?: persistedEvidence.embeddedArtistMbids.toSet(),
            embeddedRecordingMbids = localCtx?.embeddedRecordingMbids ?: persistedEvidence.embeddedRecordingMbids.toSet(),
            embeddedReleaseMbids = localCtx?.embeddedReleaseMbids ?: persistedEvidence.embeddedReleaseMbids.toSet(),
            hasVerifiedLocalOwner = localCtx?.hasVerifiedLocalOwner ?: persistedEvidence.hasVerifiedLocalOwner,
            sourceReadOnly = localCtx?.sourceReadOnly ?: persistedEvidence.sourceReadOnly,
            tagReadFailed = localCtx?.tagReadFailed ?: persistedEvidence.tagReadFailed,
            tagsExplicitlyAbsent = localCtx?.tagsExplicitlyAbsent ?: persistedEvidence.tagsExplicitlyAbsent,
            allTracksIndividuallyCorroborated = localCtx?.allTracksIndividuallyCorroborated ?: persistedEvidence.allTracksIndividuallyCorroborated,
        )
        return try {
            val candidates = gateway.findCandidates(credit)
            val candidateSummaries = candidates.mapNotNull { cand ->
                val canon = canonicalArtistMbid(cand.mbid) ?: return@mapNotNull null
                ArtistEnrichmentCandidateSummary(canon, cand.name, cand.disambiguation, cand.type, cand.area)
            }
            val localDiscoveryKey = ArtistIdentityResolutionEngine.discoveryKey(credit)
            val allExactNameMbids = candidateSummaries
                .filter { ArtistIdentityResolutionEngine.discoveryKey(it.name) == localDiscoveryKey }
                .map { it.mbid }
            val evidenceTargetMbids = allExactNameMbids.take(3).toSet()
            // R5.1.5 R09: Only send local track titles in targeted queries when explicitly authorized.
            // Public MBID discography lookup remains available with preferredTrackTitles = emptySet()
            // so local albums/tracks are compared strictly on-device without leaking user titles!
            val preferredTitles = if (session.allowSendTitlesForDisambiguation) {
                localInput.trackTitles.take(3).toSet()
            } else {
                emptySet()
            }
            val externalInputs = candidateSummaries.map { cand ->
                val isExactName = cand.mbid in allExactNameMbids
                val shouldQuery = localInput.embeddedArtistMbids.isEmpty() && cand.mbid in evidenceTargetMbids
                val evidence = if (shouldQuery) {
                    gateway.fetchCandidateEvidence(
                        mbid = cand.mbid,
                        includeRecordings = true,
                        preferredTrackTitles = preferredTitles,
                    )
                } else {
                    ArtistCandidateDiscographyEvidence(
                        artistMbid = cand.mbid,
                        truncated = isExactName && localInput.embeddedArtistMbids.isEmpty(),
                    )
                }
                ArtistExternalCandidateInput(
                    mbid = cand.mbid,
                    name = cand.name,
                    disambiguation = cand.disambiguation,
                    artistType = cand.type,
                    country = cand.area,
                    releaseGroupTitles = evidence.releaseGroups.map { it.title }.toSet(),
                    recordingTitles = evidence.recordings.map { it.title }.toSet(),
                    releaseGroupMainRoleTitles = evidence.releaseGroups.filter { it.isMainArtistCredit }.map { it.title }.toSet(),
                    recordingMainRoleTitles = evidence.recordings.filter { it.isMainArtistCredit }.map { it.title }.toSet(),
                    evidenceTruncated = evidence.truncated,
                )
            }
            val decision = ArtistIdentityResolutionEngine.classify(
                local = localInput,
                candidates = externalInputs,
                networkAttemptFailed = false,
                searchCompleted = true,
            )
            DiscoveryUnitOutcome(
                unit.copy(
                    classification = decision.resolutionClass.name,
                    evidenceLevel = decision.evidenceLevel.name,
                    proposedMbid = decision.proposedMbid,
                    proposedPreferredName = decision.proposedPreferredName,
                    candidatesJson = json.encodeToString(candidateSummaries),
                    approvalState = if (decision.resolutionClass == ArtistIdentityResolutionClass.ALTA_CONFIANZA) {
                        ArtistEnrichmentUnitApproval.PENDING.name
                    } else {
                        ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name
                    },
                    explanationEs = decision.explanationEs,
                    localEvidenceJson = json.encodeToString(
                        persistedEvidence.copy(
                            deferredQuotaProvider = null,
                            deferredQuotaUntilMs = 0L,
                            deferredDiscovery = false,
                            retryableDiscoveryError = false,
                            retryableErrorKind = null,
                        ),
                    ),
                    updatedAtMs = now,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (quota: ArtistProviderQuotaException) {
            // R514-AUD01: Record durable floor for the exact failing provider scope (never global).
            val scope = quota.providerScope
            val retryAt = quotaAuthority.recordQuota(scope, quota.retryAfterMs)
            val retryNow = clock()
            DiscoveryUnitOutcome(
                unit = unit.copy(
                    classification = ArtistIdentityResolutionClass.ERROR_TEMPORAL.name,
                    evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                    approvalState = ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name,
                    explanationEs = "${scope.displayNameEs} solicitó esperar antes de reintentar.",
                    localEvidenceJson = json.encodeToString(
                        persistedEvidence.copy(
                            deferredQuotaProvider = scope.key,
                            deferredQuotaUntilMs = retryAt,
                            deferredDiscovery = true,
                        ),
                    ),
                    updatedAtMs = retryNow,
                ),
                quotaRetryAtMs = retryAt,
            )
        } catch (_: IOException) {
            DiscoveryUnitOutcome(
                unit.copy(
                    classification = ArtistIdentityResolutionClass.ERROR_TEMPORAL.name,
                    evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                    approvalState = ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name,
                    explanationEs = "Error temporal de red al consultar proveedor. Puedes reintentar.",
                    localEvidenceJson = json.encodeToString(
                        persistedEvidence.copy(
                            retryableDiscoveryError = true,
                            retryableErrorKind = "NETWORK",
                            deferredDiscovery = false,
                        ),
                    ),
                    updatedAtMs = now,
                ),
            )
        } catch (_: Exception) {
            DiscoveryUnitOutcome(
                unit.copy(
                    classification = ArtistIdentityResolutionClass.ERROR_TEMPORAL.name,
                    evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                    approvalState = ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name,
                    explanationEs = "Respuesta inválida del proveedor. Puedes reintentar.",
                    localEvidenceJson = json.encodeToString(
                        persistedEvidence.copy(
                            retryableDiscoveryError = true,
                            retryableErrorKind = "INVALID_RESPONSE",
                            deferredDiscovery = false,
                        ),
                    ),
                    updatedAtMs = now,
                ),
            )
        }
    }

    private data class GroupedResult(
        val replacedUnitIds: Set<String>,
        val finalUnits: List<ArtistEnrichmentUnitRecord>,
    )

    private fun groupReliableProposals(
        session: ArtistEnrichmentSessionRecord,
        discovered: List<ArtistEnrichmentUnitRecord>,
        vetoesByLibrary: Map<String, Set<String>>,
    ): GroupedResult {
        val reliable = discovered.filter {
            it.classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA.name &&
                canonicalArtistMbid(it.proposedMbid) != null
        }
        val others = discovered.filterNot { it in reliable }
        val replaced = mutableSetOf<String>()
        val output = mutableListOf<ArtistEnrichmentUnitRecord>()
        output += others

        // Group strictly by (libraryId, canonicalMbid) without transitive chaining (E54).
        val byOwnerAndMbid = reliable.groupBy {
            it.libraryId.orEmpty() to canonicalArtistMbid(it.proposedMbid).orEmpty()
        }
        for ((key, members) in byOwnerAndMbid) {
            val (libId, mbid) = key
            val vetoes = vetoesByLibrary[libId].orEmpty()
            if (members.size == 1) {
                output += members.single()
                continue
            }
            // Check pairwise vetoes; vetoed credits stay separated.
            val clusters = mutableListOf<MutableList<ArtistEnrichmentUnitRecord>>()
            for (member in members) {
                val mCredit = decodeStringList(member.creditsJson).firstOrNull().orEmpty()
                val mAlbums = decodeStringList(member.albumIdsJson).sorted().joinToString(",")
                val targetCluster = clusters.firstOrNull { cluster ->
                    cluster.all { peer ->
                        val pCredit = decodeStringList(peer.creditsJson).firstOrNull().orEmpty()
                        val pAlbums = decodeStringList(peer.albumIdsJson).sorted().joinToString(",")
                        ArtistIdentityResolutionEngine.shouldGroupIntoSingleProposal(
                            leftCredit = mCredit,
                            rightCredit = pCredit,
                            leftDecision = ArtistIdentityDecision(
                                ArtistIdentityResolutionClass.ALTA_CONFIANZA,
                                runCatching { ArtistIdentityEvidenceLevel.valueOf(member.evidenceLevel) }
                                    .getOrDefault(ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED),
                                mbid, member.proposedPreferredName.orEmpty(), emptySet(), "",
                            ),
                            rightDecision = ArtistIdentityDecision(
                                ArtistIdentityResolutionClass.ALTA_CONFIANZA,
                                runCatching { ArtistIdentityEvidenceLevel.valueOf(peer.evidenceLevel) }
                                    .getOrDefault(ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED),
                                mbid, peer.proposedPreferredName.orEmpty(), emptySet(), "",
                            ),
                            activeVetoKeys = vetoes,
                            leftAlbumScope = mAlbums,
                            rightAlbumScope = pAlbums,
                        )
                    }
                }
                if (targetCluster != null) targetCluster += member
                else clusters += mutableListOf(member)
            }
            for (cluster in clusters) {
                if (cluster.size == 1) {
                    output += cluster.single()
                } else {
                    cluster.forEach { replaced += it.unitId }
                    val mergedCredits = cluster.flatMap { decodeStringList(it.creditsJson) }.distinct()
                    val mergedAlbums = cluster.flatMap { decodeStringList(it.albumIdsJson) }.distinct().sorted()
                    val mergedTracks = cluster.flatMap { decodeStringList(it.trackIdsJson) }.distinct().sorted()
                    val preferred = cluster.first().proposedPreferredName?.takeIf { it.isNotBlank() }
                        ?: mergedCredits.first()
                    val bestEvidence = if (cluster.all { it.evidenceLevel == ArtistIdentityEvidenceLevel.TRACK_CORROBORATED.name }) {
                        ArtistIdentityEvidenceLevel.TRACK_CORROBORATED.name
                    } else {
                        ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED.name
                    }
                    val mergedCreditAlbums = linkedMapOf<String, List<String>>()
                    val mergedCreditTracks = linkedMapOf<String, List<String>>()
                    for (member in cluster) {
                        val mCredits = decodeStringList(member.creditsJson)
                        val mAlbums = decodeStringList(member.albumIdsJson)
                        val mTracks = decodeStringList(member.trackIdsJson)
                        val mEvidence = decodeLocalEvidence(member.localEvidenceJson)
                        for (c in mCredits) {
                            mergedCreditAlbums[c] = (mEvidence.creditAlbums[c] ?: mAlbums).distinct().sorted()
                            mergedCreditTracks[c] = (mEvidence.creditTracks[c] ?: mTracks).distinct().sorted()
                        }
                    }
                    val groupKeyDigest = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(
                            "$libId\u0000$mbid\u0000${mergedCredits.sorted().joinToString("\u0001")}\u0000${mergedAlbums.joinToString("\u0001")}"
                                .toByteArray(Charsets.UTF_8),
                        )
                        .take(8)
                        .joinToString("") { "%02x".format(it.toInt() and 255) }
                    val mergedBioExcl = cluster.any { it.bioExcludedByUser }
                    val mergedPortraitExcl = cluster.any { it.portraitExcludedByUser }
                    val mergedHeroExcl = cluster.any { it.heroExcludedByUser }
                    val mergedAlbumTitles = cluster.flatMap { decodeLocalEvidence(it.localEvidenceJson).albumTitles }.distinct().sorted()
                    val mergedTrackTitles = cluster.flatMap { decodeLocalEvidence(it.localEvidenceJson).trackTitles }.distinct().sorted()
                    val mergedTrackDurations = cluster.flatMap { decodeLocalEvidence(it.localEvidenceJson).trackDurationsMs }
                    val mergedEmbArtists = cluster.flatMap { decodeLocalEvidence(it.localEvidenceJson).embeddedArtistMbids }.distinct().sorted()
                    val mergedEmbRecs = cluster.flatMap { decodeLocalEvidence(it.localEvidenceJson).embeddedRecordingMbids }.distinct().sorted()
                    val mergedEmbRels = cluster.flatMap { decodeLocalEvidence(it.localEvidenceJson).embeddedReleaseMbids }.distinct().sorted()
                    output += ArtistEnrichmentUnitRecord(
                        sessionId = session.sessionId,
                        unitId = "grp_${mbid}_$groupKeyDigest",
                        libraryId = libId,
                        unitKind = ArtistEnrichmentUnitKind.GROUP_PROPOSAL.name,
                        displayName = preferred,
                        creditsJson = json.encodeToString(mergedCredits),
                        albumIdsJson = json.encodeToString(mergedAlbums),
                        trackIdsJson = json.encodeToString(mergedTracks),
                        classification = ArtistIdentityResolutionClass.ALTA_CONFIANZA.name,
                        evidenceLevel = bestEvidence,
                        proposedMbid = mbid,
                        proposedPreferredName = preferred,
                        candidatesJson = cluster.first().candidatesJson,
                        approvalState = ArtistEnrichmentUnitApproval.PENDING.name,
                        bioExcludedByUser = mergedBioExcl,
                        portraitExcludedByUser = mergedPortraitExcl,
                        heroExcludedByUser = mergedHeroExcl,
                        explanationEs = "Propuesta colectiva de ${mergedCredits.size} grafías verificadas hacia la misma identidad.",
                        localEvidenceJson = json.encodeToString(
                            ArtistUnitLocalEvidencePayload(
                                albumTitles = mergedAlbumTitles,
                                trackTitles = mergedTrackTitles,
                                trackDurationsMs = mergedTrackDurations,
                                embeddedArtistMbids = mergedEmbArtists,
                                embeddedRecordingMbids = mergedEmbRecs,
                                embeddedReleaseMbids = mergedEmbRels,
                                creditAlbums = mergedCreditAlbums,
                                creditTracks = mergedCreditTracks,
                            ),
                        ),
                        workerGeneration = session.workerGeneration,
                        updatedAtMs = clock(),
                    )
                }
            }
        }
        return GroupedResult(replaced, output)
    }

    private suspend fun preloadUnitsByNormCredit(
        libraryIds: List<String>,
    ): Map<String, Map<String, List<ArtistEnrichmentUnitRecord>>> {
        val out = mutableMapOf<String, Map<String, List<ArtistEnrichmentUnitRecord>>>()
        for (lib in libraryIds.filter { it.isNotBlank() && it != "SCOPE_ALL" }.distinct()) {
            val byCredit = mutableMapOf<String, MutableList<ArtistEnrichmentUnitRecord>>()
            for (priorUnit in sessionDao.getUnitsForLibrary(lib)) {
                for (c in decodeStringList(priorUnit.creditsJson)) {
                    val norm = c.trim().lowercase(Locale.ROOT)
                    if (norm.isNotEmpty()) {
                        byCredit.getOrPut(norm) { mutableListOf() }.add(priorUnit)
                    }
                }
            }
            out[lib] = byCredit
        }
        return out
    }

    private suspend fun downloadFieldsForUnit(
        session: ArtistEnrichmentSessionRecord,
        unit: ArtistEnrichmentUnitRecord,
        forceRefresh: Boolean,
        repairOnly: Boolean,
        onlyField: ArtistEnrichmentField?,
        profileMemo: MutableMap<Pair<String, ArtistProfileFetchStages>, ArtistExternalProfile>,
        preloadedUnitsByLib: Map<String, Map<String, List<ArtistEnrichmentUnitRecord>>>? = null,
    ): DownloadPauseReason {
        val libraryId = unit.libraryId ?: return DownloadPauseReason.NONE
        val mbid = canonicalArtistMbid(unit.proposedMbid) ?: return DownloadPauseReason.NONE
        val credits = decodeStringList(unit.creditsJson)
        val primaryCredit = credits.firstOrNull() ?: return DownloadPauseReason.NONE
        val albumIds = decodeStringList(unit.albumIdsJson)
        val associationId = unit.associationId ?: return DownloadPauseReason.NONE
        val gen = session.workerGeneration

        val evidencePayload = decodeLocalEvidence(unit.localEvidenceJson)
        val persistedExclusions = loadExcludedFieldsForTarget(
            libraryId = libraryId,
            identityId = unit.identityId,
            mbid = mbid,
            credits = credits,
            albumIds = albumIds,
            creditAlbums = evidencePayload.creditAlbums,
            trackIds = decodeStringList(unit.trackIdsJson),
            preloadedUnitsByNormCredit = preloadedUnitsByLib?.get(libraryId),
            creditTracks = evidencePayload.creditTracks,
            currentEmbeddedMbids = evidencePayload.embeddedArtistMbids.toSet() + setOfNotNull(mbid),
        )
        val bioExcluded = unit.bioExcludedByUser || ArtistEnrichmentField.BIOGRAPHY in persistedExclusions
        val portraitExcluded = unit.portraitExcludedByUser || ArtistEnrichmentField.PORTRAIT in persistedExclusions
        val heroExcluded = unit.heroExcludedByUser || ArtistEnrichmentField.HERO in persistedExclusions

        val wantBio = when (onlyField) {
            null -> session.allowBiography && !bioExcluded &&
                (forceRefresh || unit.bioStatus != ArtistEnrichmentFieldStatus.READY.name || unit.bioReason == "QUOTA_WAIT")
            ArtistEnrichmentField.BIOGRAPHY -> !bioExcluded
            else -> false
        }
        val wantPortrait = when (onlyField) {
            null -> session.allowPortrait && !portraitExcluded &&
                (forceRefresh || unit.portraitStatus != ArtistEnrichmentFieldStatus.READY.name || unit.portraitReason == "QUOTA_WAIT")
            ArtistEnrichmentField.PORTRAIT -> !portraitExcluded
            else -> false
        }
        val wantHero = when (onlyField) {
            null -> session.allowHero && !heroExcluded &&
                (forceRefresh || unit.heroStatus != ArtistEnrichmentFieldStatus.READY.name || unit.heroReason == "QUOTA_WAIT")
            ArtistEnrichmentField.HERO -> !heroExcluded
            else -> false
        }
        if (!wantBio && !wantPortrait && !wantHero) return DownloadPauseReason.NONE

        if (!isGenerationCurrent(session.sessionId, gen)) return DownloadPauseReason.SUPERSEDED
        if (!storageAvailable()) return DownloadPauseReason.STORAGE
        if (!networkPermitted()) return DownloadPauseReason.NETWORK

        val gateway = gatewayProvider()
        // DeepSeek P1/P2: fail-closed profile read (rethrow CancellationException; never overwrite on load error!).
        var currentProfile: ArtistExternalProfile? = try {
            selectionStore.load(libraryId, primaryCredit, albumIds)?.profile
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (wantBio) {
                sessionDao.updateBioStatusGuarded(
                    session.sessionId, unit.unitId, ArtistEnrichmentFieldStatus.ERROR.name,
                    "LOAD_FAILED_PRESERVED", gen, clock(),
                )
            }
            return DownloadPauseReason.NONE
        }

        // AE-AUD05: stage-isolated transport request! Never ask for biography when only portrait/hero is needed.
        var deferredQuotaUntil = 0L
        val needWikidataForArtwork = currentProfile?.wikidataQid.isNullOrBlank() && (wantPortrait || wantHero)
        if (wantBio || needWikidataForArtwork) {
            val mbCooldown = quotaAuthority.activeCooldownUntil(ArtistProviderQuotaScope.MusicBrainz)
            val wikiCooldown = if (wantBio) quotaAuthority.activeCooldownUntil(ArtistProviderQuotaScope.Wikipedia) else 0L
            val wdCooldown = if (needWikidataForArtwork) quotaAuthority.activeCooldownUntil(ArtistProviderQuotaScope.Wikidata) else 0L
            val blockingProfileQuota = maxOf(mbCooldown, wikiCooldown, wdCooldown)
            if (blockingProfileQuota > clock()) {
                val blockedScope = when {
                    mbCooldown == blockingProfileQuota -> ArtistProviderQuotaScope.MusicBrainz
                    wikiCooldown == blockingProfileQuota && wantBio -> ArtistProviderQuotaScope.Wikipedia
                    else -> ArtistProviderQuotaScope.Wikidata
                }
                if (wantBio) {
                    sessionDao.updateBioStatusGuarded(
                        session.sessionId, unit.unitId, ArtistEnrichmentFieldStatus.ERROR.name,
                        "QUOTA_WAIT", gen, clock(),
                    )
                }
                markUnitDeferredQuota(session.sessionId, unit.unitId, blockedScope, blockingProfileQuota, gen)
                deferredQuotaUntil = maxOf(deferredQuotaUntil, blockingProfileQuota)
            } else {
                val stages = ArtistProfileFetchStages(
                    includeBiography = wantBio,
                    includePortrait = wantPortrait,
                    includeWikidata = needWikidataForArtwork || wantPortrait || wantHero,
                )
                val memoKey = mbid to stages
                val fetched = try {
                    if (!forceRefresh) {
                        profileMemo[memoKey] ?: gateway.confirmedProfile(mbid, stages).also { profileMemo[memoKey] = it }
                    } else {
                        gateway.refreshProfile(mbid, stages).also { profileMemo[memoKey] = it }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (quota: ArtistProviderQuotaException) {
                    val scope = quota.providerScope
                    val retryAt = quotaAuthority.recordQuota(scope, quota.retryAfterMs)
                    if (wantBio) {
                        // R514-AUD01 (Q10): Preserve prior healthy bio even during quota wait.
                        val hasPriorBio = !currentProfile?.biography.isNullOrBlank()
                        sessionDao.updateBioStatusGuarded(
                            session.sessionId, unit.unitId,
                            if (hasPriorBio) ArtistEnrichmentFieldStatus.READY.name else ArtistEnrichmentFieldStatus.ERROR.name,
                            if (hasPriorBio) "QUOTA_WAIT" else "QUOTA_WAIT",
                            gen, clock(),
                        )
                    }
                    markUnitDeferredQuota(session.sessionId, unit.unitId, scope, retryAt, gen)
                    deferredQuotaUntil = maxOf(deferredQuotaUntil, retryAt)
                    null
                } catch (_: ArtistStorageExhaustedException) {
                    return DownloadPauseReason.STORAGE
                } catch (_: Exception) {
                    // E44: preserve existing healthy biography on refresh failure!
                    if (wantBio) {
                        val hasPriorBio = !currentProfile?.biography.isNullOrBlank()
                        sessionDao.updateBioStatusGuarded(
                            session.sessionId, unit.unitId,
                            ArtistEnrichmentFieldStatus.ERROR.name,
                            if (hasPriorBio) "REFRESH_FAILED_PRESERVED" else "PROVIDER_ERROR",
                            gen, clock(),
                        )
                    }
                    null
                }
                if (!isGenerationCurrent(session.sessionId, gen)) return DownloadPauseReason.SUPERSEDED
                if (fetched != null && canonicalArtistMbid(fetched.mbid) == mbid) {
                    // AE-AUD06 / E44: structured bio error (HTTP_ERROR / TIMEOUT / NETWORK_ERROR / DECODE_ERROR)
                    // MUST NEVER overwrite a prior healthy biography or bump its savedAtMs timestamp!
                    val bioStructuredError = wantBio && fetched.biography.isNullOrBlank() &&
                        fetched.biographyOutcome in setOf(
                            ArtistMetadataOutcome.HTTP_ERROR,
                            ArtistMetadataOutcome.TIMEOUT,
                            ArtistMetadataOutcome.NETWORK_ERROR,
                            ArtistMetadataOutcome.DECODE_ERROR,
                        )
                    val hasPriorHealthyBio = !currentProfile?.biography.isNullOrBlank()
                    val preservePriorBio = bioStructuredError && hasPriorHealthyBio

                    val mergedProfile = fetched.copy(
                        biography = if (wantBio && !preservePriorBio) fetched.biography else currentProfile?.biography,
                        biographySourceUrl = if (wantBio && !preservePriorBio) fetched.biographySourceUrl else currentProfile?.biographySourceUrl,
                        biographyOutcome = if (wantBio && !preservePriorBio) fetched.biographyOutcome else currentProfile?.biographyOutcome,
                        portrait = if (wantPortrait && fetched.portrait != null) fetched.portrait else currentProfile?.portrait,
                        portraitOutcome = if (wantPortrait && fetched.portraitOutcome != null) fetched.portraitOutcome else currentProfile?.portraitOutcome,
                        wikidataQid = fetched.wikidataQid ?: currentProfile?.wikidataQid,
                    )
                    if (!storageAvailable()) return DownloadPauseReason.STORAGE
                    if (!rootMatchesSession(session)) return DownloadPauseReason.NONE
                    if (!isGenerationCurrent(session.sessionId, gen)) return DownloadPauseReason.SUPERSEDED

                    // Skip writing artist_enrichment when bio refresh failed and we are preserving prior healthy bio
                    // (so savedAtMs does not pretend a refresh succeeded, E44), unless we genuinely gained a missing QID.
                    val gainedMissingWikidataQid = currentProfile?.wikidataQid.isNullOrBlank() &&
                        !fetched.wikidataQid.isNullOrBlank()
                    val shouldSkipPersistForBioPreservation = preservePriorBio && !gainedMissingWikidataQid
                    var aliasBioPersistFailed = false
                    if (!shouldSkipPersistForBioPreservation) {
                        try {
                            val primaryNormKey = primaryCredit.trim().lowercase(Locale.ROOT)
                            val normKeys = credits.map { it.trim().lowercase(Locale.ROOT) }.distinct()
                            val persistedOk = org.michimusic.mobile.artist.artwork.ArtistArtworkWriteGate.guarding {
                                if (!isGenerationCurrent(session.sessionId, gen)) return@guarding false
                                for (normKey in normKeys) {
                                    // R5.1.5 D05 / R10: Resolve EACH alias's own verified identityAssociationId
                                    // instead of reusing the primary credit's associationId!
                                    val aliasAssocId = if (normKey == primaryNormKey) {
                                        associationId
                                    } else {
                                        enrichmentDao.getDurableAssociationsForCredit(libraryId, normKey)
                                            .firstOrNull { assoc ->
                                                enrichmentDao.get(libraryId, normKey, assoc.identityAssociationId)?.confirmedMbid == mbid
                                            }?.identityAssociationId
                                    }
                                    if (aliasAssocId == null) {
                                        aliasBioPersistFailed = true
                                    } else {
                                        val refreshed = try {
                                            selectionStore.refreshProfile(libraryId, normKey, aliasAssocId, mergedProfile)
                                            true
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            false
                                        }
                                        if (!refreshed) aliasBioPersistFailed = true
                                    }
                                }
                                true
                            }
                            if (!persistedOk) return DownloadPauseReason.SUPERSEDED
                            if (!aliasBioPersistFailed) {
                                currentProfile = mergedProfile
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: IOException) {
                            return DownloadPauseReason.STORAGE
                        }
                    }
                    if (wantBio) {
                        val (bioStatus, bioReason) = when {
                            aliasBioPersistFailed ->
                                ArtistEnrichmentFieldStatus.ERROR to "ALIAS_BIO_REPAIR_PENDING"
                            preservePriorBio ->
                                ArtistEnrichmentFieldStatus.ERROR to "REFRESH_FAILED_PRESERVED"
                            !mergedProfile.biography.isNullOrBlank() ->
                                ArtistEnrichmentFieldStatus.READY to null
                            mergedProfile.biographyOutcome in setOf(
                                ArtistMetadataOutcome.NO_IDENTITY,
                                ArtistMetadataOutcome.NO_SITELINK,
                                ArtistMetadataOutcome.NO_TEXT,
                            ) -> ArtistEnrichmentFieldStatus.ABSENT to mergedProfile.biographyOutcome?.name
                            mergedProfile.biographyOutcome in setOf(
                                ArtistMetadataOutcome.HTTP_ERROR,
                                ArtistMetadataOutcome.TIMEOUT,
                                ArtistMetadataOutcome.NETWORK_ERROR,
                                ArtistMetadataOutcome.DECODE_ERROR,
                            ) -> ArtistEnrichmentFieldStatus.ERROR to mergedProfile.biographyOutcome?.name
                            else -> ArtistEnrichmentFieldStatus.ABSENT to "NO_BIOGRAPHY"
                        }
                        sessionDao.updateBioStatusGuarded(
                            session.sessionId, unit.unitId, bioStatus.name, bioReason, gen, clock(),
                        )
                        if (bioStatus != ArtistEnrichmentFieldStatus.ERROR) {
                            clearUnitDeferredQuota(session.sessionId, unit.unitId, gen)
                        }
                    }
                } else if (fetched != null) {
                    // Provider returned mismatched MBID — reject without corrupting local profile.
                    if (wantBio) {
                        sessionDao.updateBioStatusGuarded(
                            session.sessionId, unit.unitId, ArtistEnrichmentFieldStatus.ERROR.name,
                            "MBID_MISMATCH", gen, clock(),
                        )
                    }
                }
            }
        }

        // Artwork slots: Portrait & Hero are resolved independently and never cross-contaminate!
        val requestedSlots = buildSet {
            if (wantPortrait) add(ArtworkSlot.ARTIST_THUMB)
            if (wantHero) add(ArtworkSlot.ARTIST_HERO)
        }
        if (requestedSlots.isNotEmpty()) {
            if (!isGenerationCurrent(session.sessionId, gen)) return DownloadPauseReason.SUPERSEDED
            if (!storageAvailable()) return DownloadPauseReason.STORAGE
            if (!networkPermitted()) return DownloadPauseReason.NETWORK

            val profileForAnchor = currentProfile ?: ArtistExternalProfile(mbid = mbid, name = unit.displayName)
            val anchor = artistIdentityAnchor(libraryId, primaryCredit, albumIds, profileForAnchor, associationId)
            val existingSelections = if (anchor != null) {
                runCatching { artworkStore.load(anchor) }.getOrDefault(emptyList()).associateBy { it.slot }
            } else emptyMap()

            // Filter out manual slots when not explicitly allowed (E42, E64).
            val writableSlots = mutableSetOf<ArtworkSlot>()
            for (slot in requestedSlots) {
                val sel = existingSelections[slot]
                if (sel?.manuallyChosen == true) {
                    updateSlotStatus(session.sessionId, unit.unitId, slot, ArtistEnrichmentFieldStatus.PROTECTED_MANUAL, "MANUAL_PROTECTED", gen)
                } else {
                    writableSlots += slot
                }
            }

            if (writableSlots.isNotEmpty() && anchor != null) {
                val customRunner = artworkSlotRunnerProvider()
                val coordinator = artworkCoordinatorProvider()
                if (customRunner == null && coordinator == null) {
                    for (slot in writableSlots) {
                        updateSlotStatus(session.sessionId, unit.unitId, slot, ArtistEnrichmentFieldStatus.ERROR, "ARTWORK_UNAVAILABLE", gen)
                    }
                } else {
                    val report: ArtworkResolutionReport? = try {
                        val validate: suspend () -> Unit = {
                            if (!isGenerationCurrent(session.sessionId, gen)) throw CancellationException("SUPERSEDED")
                            if (!networkPermitted()) throw IOException("NETWORK_UNAVAILABLE")
                            if (!storageAvailable()) throw ArtistStorageExhaustedException()
                        }
                        if (customRunner != null) {
                            customRunner.resolveSlots(
                                anchor = anchor,
                                albumIds = albumIds,
                                requestedSlots = writableSlots,
                                repairOnly = repairOnly,
                                forceRefresh = forceRefresh,
                                validateContext = validate,
                            )
                        } else {
                            val lease = leaseFactoryProvider()?.let { factory ->
                                val receipt = buildSyntheticReceipt(session, unit)
                                receipt?.let { factory.capture(it) }
                            }
                            if (lease != null) {
                                coordinator!!.resolveRequestedSlots(
                                    anchor = anchor,
                                    albumIds = albumIds,
                                    requestedSlots = writableSlots,
                                    repairExistingOnly = repairOnly,
                                    validateContext = validate,
                                    lease = lease,
                                )
                            } else {
                                coordinator!!.resolveSelectedSlots(
                                    anchor = anchor,
                                    requestedSlots = writableSlots,
                                    repairExistingOnly = repairOnly,
                                    forceRefresh = forceRefresh,
                                    validateContext = validate,
                                )
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (quota: ArtistProviderQuotaException) {
                        val scope = quota.providerScope
                        val retryAt = quotaAuthority.recordQuota(scope, quota.retryAfterMs)
                        for (slot in writableSlots) {
                            val hasPrior = existingSelections[slot]?.let {
                                it.status == ArtworkLoadStatus.READY && !it.localImagePath.isNullOrBlank()
                            } == true
                            updateSlotStatus(
                                session.sessionId, unit.unitId, slot,
                                if (hasPrior) ArtistEnrichmentFieldStatus.READY else ArtistEnrichmentFieldStatus.ERROR,
                                "QUOTA_WAIT", gen,
                            )
                        }
                        markUnitDeferredQuota(session.sessionId, unit.unitId, scope, retryAt, gen)
                        return DownloadPauseReason.QUOTA(maxOf(deferredQuotaUntil, retryAt))
                    } catch (httpQuota: org.michimusic.mobile.artist.artwork.ArtworkHttpException) {
                        if (httpQuota.status == 429 || httpQuota.status == 503) {
                            val scope = httpQuota.providerScope
                            val waitMs = httpQuota.retryAfterMs.takeIf { it > 0L } ?: DEFAULT_QUOTA_FALLBACK_MS
                            val retryAt = quotaAuthority.recordQuota(scope, waitMs)
                            for (slot in writableSlots) {
                                val hasPrior = existingSelections[slot]?.let {
                                    it.status == ArtworkLoadStatus.READY && !it.localImagePath.isNullOrBlank()
                                } == true
                                updateSlotStatus(
                                    session.sessionId, unit.unitId, slot,
                                    if (hasPrior) ArtistEnrichmentFieldStatus.READY else ArtistEnrichmentFieldStatus.ERROR,
                                    "QUOTA_WAIT", gen,
                                )
                            }
                            markUnitDeferredQuota(session.sessionId, unit.unitId, scope, retryAt, gen)
                            return DownloadPauseReason.QUOTA(maxOf(deferredQuotaUntil, retryAt))
                        }
                        null
                    } catch (_: ArtistStorageExhaustedException) {
                        return DownloadPauseReason.STORAGE
                    } catch (_: Exception) {
                        null
                    }

                    if (!isGenerationCurrent(session.sessionId, gen)) return DownloadPauseReason.SUPERSEDED
                    val quotaOutcomes = report?.outcomes?.filter {
                        it.reason == "HTTP_429" || it.reason == "HTTP_503"
                    }.orEmpty()
                    if (quotaOutcomes.isNotEmpty()) {
                        var maxRetryAt = deferredQuotaUntil
                        var lastScope: ArtistProviderQuotaScope = ArtistProviderQuotaScope.Commons
                        for (qo in quotaOutcomes) {
                            val scope = quotaScopeForArtworkSource(qo.source)
                            lastScope = scope
                            val until = quotaAuthority.recordQuota(scope, DEFAULT_QUOTA_FALLBACK_MS)
                            maxRetryAt = maxOf(maxRetryAt, until)
                        }
                        // Only defer slots that did NOT succeed with verified artwork in this report.
                        for (slot in writableSlots) {
                            val sel = report?.selections?.get(slot)
                            val verified = sel?.let { runCatching { verifySelection(it) }.getOrNull() }
                            if (verified != null && verified.status == ArtworkLoadStatus.READY &&
                                !verified.localImagePath.isNullOrBlank()
                            ) {
                                updateSlotStatus(session.sessionId, unit.unitId, slot, ArtistEnrichmentFieldStatus.READY, null, gen)
                            } else {
                                val hasPrior = existingSelections[slot]?.let {
                                    it.status == ArtworkLoadStatus.READY && !it.localImagePath.isNullOrBlank()
                                } == true
                                updateSlotStatus(
                                    session.sessionId, unit.unitId, slot,
                                    if (hasPrior) ArtistEnrichmentFieldStatus.READY else ArtistEnrichmentFieldStatus.ERROR,
                                    "QUOTA_WAIT", gen,
                                )
                                markUnitDeferredQuota(session.sessionId, unit.unitId, lastScope, maxRetryAt, gen)
                            }
                        }
                        return DownloadPauseReason.QUOTA(maxRetryAt)
                    }

                    // P0-4: mirror verified artwork references onto secondary distinct normalized credit keys
                    // (e.g. "Björk" <-> "Bjork") with zero duplicate download or disk copy.
                    val primaryNormKey = primaryCredit.trim().lowercase(Locale.ROOT)
                    val secondaryCredits = credits.filter {
                        it.trim().lowercase(Locale.ROOT) != primaryNormKey
                    }.distinctBy { it.trim().lowercase(Locale.ROOT) }

                    for (slot in writableSlots) {
                        val sel = report?.selections?.get(slot)
                        val verified = sel?.let {
                            runCatching { verifySelection(it) }.getOrNull()
                        }
                        val noFailureOutcome = report != null && report.outcomes.none {
                            it.status == org.michimusic.mobile.artist.artwork.ArtworkProviderStatus.FAILURE
                        }
                        val (st, reason) = when {
                            verified != null && verified.status == ArtworkLoadStatus.READY &&
                                !verified.localImagePath.isNullOrBlank() -> {
                                // R5.1.5 D05 / R10: Never swallow mirror failures or report READY when an alias failed to mirror!
                                val evidenceMap = decodeLocalEvidence(unit.localEvidenceJson).creditAlbums
                                var allMirrored = true
                                for (aliasCredit in secondaryCredits) {
                                    val aliasNormKey = aliasCredit.trim().lowercase(Locale.ROOT)
                                    val aliasAlbums = evidenceMap[aliasCredit]?.takeIf { it.isNotEmpty() } ?: albumIds
                                    val aliasAssoc = enrichmentDao.getDurableAssociationsForCredit(libraryId, aliasNormKey)
                                        .firstOrNull { assoc ->
                                            enrichmentDao.get(libraryId, aliasNormKey, assoc.identityAssociationId)?.confirmedMbid == mbid
                                        }
                                    val aliasAnchor = aliasAssoc?.let {
                                        artistIdentityAnchor(libraryId, aliasCredit, aliasAlbums, profileForAnchor, it.associationId)
                                    }
                                    val mirrored = if (aliasAnchor != null) {
                                        runCatching {
                                            artworkStore.mirrorVerifiedSelection(anchor, aliasAnchor, slot)
                                        }.getOrDefault(false)
                                    } else {
                                        false
                                    }
                                    if (!mirrored) {
                                        allMirrored = false
                                    }
                                }
                                if (allMirrored) {
                                    ArtistEnrichmentFieldStatus.READY to null
                                } else {
                                    ArtistEnrichmentFieldStatus.ERROR to "MIRROR_REPAIR_PENDING"
                                }
                            }
                            report?.status == ArtworkLoadStatus.NO_IMAGE ->
                                ArtistEnrichmentFieldStatus.ABSENT to ArtworkLoadStatus.NO_IMAGE.name
                            report?.status == ArtworkLoadStatus.PARTIAL && noFailureOutcome ->
                                ArtistEnrichmentFieldStatus.ABSENT to ArtworkLoadStatus.NO_IMAGE.name
                            else ->
                                ArtistEnrichmentFieldStatus.ERROR to (report?.status?.name ?: "ARTWORK_DOWNLOAD_ERROR")
                        }
                        updateSlotStatus(session.sessionId, unit.unitId, slot, st, reason, gen)
                    }
                    if (deferredQuotaUntil == 0L) {
                        clearUnitDeferredQuota(session.sessionId, unit.unitId, gen)
                    }
                }
            }
        }
        return if (deferredQuotaUntil > 0L) DownloadPauseReason.QUOTA(deferredQuotaUntil) else DownloadPauseReason.NONE
    }

    private suspend fun updateSlotStatus(
        sessionId: String,
        unitId: String,
        slot: ArtworkSlot,
        status: ArtistEnrichmentFieldStatus,
        reason: String?,
        gen: Long,
    ) {
        if (slot == ArtworkSlot.ARTIST_THUMB) {
            sessionDao.updatePortraitStatusGuarded(sessionId, unitId, status.name, reason, gen, clock())
        } else {
            sessionDao.updateHeroStatusGuarded(sessionId, unitId, status.name, reason, gen, clock())
        }
    }

    private fun buildSyntheticReceipt(
        session: ArtistEnrichmentSessionRecord,
        unit: ArtistEnrichmentUnitRecord,
    ): ArtistDestinationReceipt? {
        val libId = unit.libraryId ?: return null
        val credit = decodeStringList(unit.creditsJson).firstOrNull() ?: return null
        val albums = decodeStringList(unit.albumIdsJson)
        val tracks = decodeStringList(unit.trackIdsJson)
        if (albums.isEmpty() || tracks.isEmpty()) return null
        val occurrences = tracks.mapIndexed { idx, trackId ->
            ArtistContextOccurrence(albums.getOrElse(idx) { albums.first() }, trackId)
        }.toSet()
        val dest = ArtistContextDestination(libId, occurrences)
        val plan = ArtistDestinationPlan.Ready(
            ArtistContextSnapshot(
                session.rootSourceId,
                session.rootEpoch,
                session.catalogRevision,
                session.selectionEpoch,
                "literal:$credit",
            ),
            listOf(dest),
        )
        return ArtistDestinationReceipt(plan, dest, credit)
    }

    /** Transient in-memory context map scoped to the current active run only. */
    private val pendingLocalContexts = java.util.concurrent.ConcurrentHashMap<String, ArtistBatchSourceContext>()

    private suspend fun buildInventoryUnits(
        sessionId: String,
        session: ArtistEnrichmentSessionRecord,
        sources: List<ArtistBatchSourceContext>,
        now: Long,
    ): List<ArtistEnrichmentUnitRecord> {
        pendingLocalContexts.clear()
        val preloadedUnitsByLib = mutableMapOf<String, Map<String, List<ArtistEnrichmentUnitRecord>>>()
        val distinctLibs = sources.mapNotNull { it.libraryId?.takeIf { id -> id.isNotBlank() && id != "SCOPE_ALL" } }.distinct()
        for (lib in distinctLibs) {
            val byCredit = mutableMapOf<String, MutableList<ArtistEnrichmentUnitRecord>>()
            for (priorUnit in sessionDao.getUnitsForLibrary(lib)) {
                for (c in decodeStringList(priorUnit.creditsJson)) {
                    val norm = c.trim().lowercase(Locale.ROOT)
                    if (norm.isNotEmpty()) {
                        byCredit.getOrPut(norm) { mutableListOf() }.add(priorUnit)
                    }
                }
            }
            preloadedUnitsByLib[lib] = byCredit
        }
        val units = mutableListOf<ArtistEnrichmentUnitRecord>()
        for ((index, sourceRaw) in sources.withIndex()) {
            // P1-1: inspect real embedded tags off the main thread when caller provided URIs and no pre-read MBIDs.
            val src = if (sourceRaw.embeddedArtistMbids.isEmpty() &&
                sourceRaw.trackUris.isNotEmpty() &&
                !sourceRaw.sourceReadOnly &&
                sourceRaw.hasVerifiedLocalOwner &&
                !sourceRaw.tagReadFailed &&
                !sourceRaw.tagsExplicitlyAbsent
            ) {
                val probe = tagProbeProvider()
                if (probe != null) {
                    runCatching { probe.inspect(sourceRaw.trackUris) }.fold(
                        onSuccess = { review ->
                            val trackMbids = review.trackEvidence.flatMap { it.tags.recordingMbids }.toSet()
                            val releaseMbids = review.trackEvidence.flatMap { it.tags.releaseMbids }.toSet()
                            val allEmpty = review.artistMbids.isEmpty() &&
                                trackMbids.isEmpty() && releaseMbids.isEmpty()
                            sourceRaw.copy(
                                embeddedArtistMbids = review.artistMbids,
                                embeddedRecordingMbids = trackMbids,
                                embeddedReleaseMbids = releaseMbids,
                                tagsExplicitlyAbsent = review.readableFiles > 0 && allEmpty,
                                tagReadFailed = review.inspectedFiles > 0 && review.readableFiles == 0,
                            )
                        },
                        onFailure = { sourceRaw.copy(tagReadFailed = true) },
                    )
                } else sourceRaw
            } else sourceRaw
            val libId = src.libraryId?.takeIf { it.isNotBlank() && it != "SCOPE_ALL" }
            val unitId = "u_${index}_${src.literalCredit.trim().hashCode()}_${libId.orEmpty().hashCode()}"
            val saved = if (libId != null && src.albumIds.isNotEmpty()) {
                runCatching { selectionStore.load(libId, src.literalCredit, src.albumIds) }.getOrNull()
            } else null
            val existingMbid = saved?.profile?.mbid?.let(::canonicalArtistMbid)

            val bioExisting = saved != null && !saved.profile.biography.isNullOrBlank()
            val anchor = if (saved != null && libId != null && saved.associationGroupKey != null) {
                artistIdentityAnchor(libId, src.literalCredit, src.albumIds, saved.profile, saved.associationGroupKey)
            } else null
            val existingSlots = if (anchor != null) {
                runCatching { artworkStore.load(anchor) }.getOrDefault(emptyList())
                    .map { sel ->
                        // R514-AUD04/AUD05 (S08/L03): Verify cached artwork file on disk before trusting READY.
                        runCatching { verifySelection(sel) }
                            .getOrDefault(sel.copy(status = ArtworkLoadStatus.CACHE_ERROR, localImagePath = null))
                    }
                    .associateBy { it.slot }
            } else emptyMap()
            val thumbSel = existingSlots[ArtworkSlot.ARTIST_THUMB]
            val heroSel = existingSlots[ArtworkSlot.ARTIST_HERO]

            val initialClass: ArtistIdentityResolutionClass
            val initialEvidence: ArtistIdentityEvidenceLevel
            val explanation: String
            when {
                !src.hasVerifiedLocalOwner || libId == null -> {
                    initialClass = ArtistIdentityResolutionClass.BLOQUEADA
                    initialEvidence = ArtistIdentityEvidenceLevel.NONE
                    explanation = "Pistas sin propietario local verificable. Usa Reconciliar biblioteca local."
                }
                src.sourceReadOnly -> {
                    initialClass = ArtistIdentityResolutionClass.BLOQUEADA
                    initialEvidence = ArtistIdentityEvidenceLevel.NONE
                    explanation = "Fuente de solo lectura; no se permite modificar identidades en este origen."
                }
                existingMbid != null -> {
                    initialClass = ArtistIdentityResolutionClass.RESUELTA
                    // R5.1.5 R08: TRACK_CORROBORATED requires per-track coherent artist+recording+release MBIDs.
                    val artistMbidMatches = src.embeddedArtistMbids.size == 1 &&
                        src.embeddedArtistMbids.single().equals(existingMbid, ignoreCase = true)
                    initialEvidence = if (artistMbidMatches && src.allTracksIndividuallyCorroborated) {
                        ArtistIdentityEvidenceLevel.TRACK_CORROBORATED
                    } else {
                        ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED
                    }
                    explanation = "Identidad confirmada previamente."
                }
                else -> {
                    pendingLocalContexts[unitId] = src
                    initialClass = ArtistIdentityResolutionClass.BLOQUEADA
                    initialEvidence = ArtistIdentityEvidenceLevel.NONE
                    explanation = "Pendiente de consulta externa autorizada."
                }
            }

            fun slotInit(
                sel: org.michimusic.mobile.artist.artwork.ArtistArtworkSelection?,
                allowed: Boolean,
                excludedByUser: Boolean,
            ): String = when {
                excludedByUser -> ArtistEnrichmentFieldStatus.EXCLUDED.name
                sel?.manuallyChosen == true -> ArtistEnrichmentFieldStatus.PROTECTED_MANUAL.name
                sel != null && sel.status == ArtworkLoadStatus.READY && !sel.localImagePath.isNullOrBlank() ->
                    ArtistEnrichmentFieldStatus.READY.name
                allowed && existingMbid != null -> ArtistEnrichmentFieldStatus.PENDING.name
                else -> ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
            }

            // AE-AUD07 / E65: inherit durable per-field exclusions across new sessions.
            val persistedExclusions = loadExcludedFieldsForTarget(
                libraryId = libId,
                identityId = null,
                mbid = existingMbid,
                credits = listOf(src.literalCredit.trim()),
                albumIds = src.albumIds,
                trackIds = src.trackIds,
                preloadedUnitsByNormCredit = libId?.let { preloadedUnitsByLib[it] },
                creditTracks = mapOf(src.literalCredit.trim() to src.trackIds.distinct().sorted()),
                currentEmbeddedMbids = src.embeddedArtistMbids + setOfNotNull(existingMbid),
            )
            val bioExcl = ArtistEnrichmentField.BIOGRAPHY in persistedExclusions
            val portraitExcl = ArtistEnrichmentField.PORTRAIT in persistedExclusions
            val heroExcl = ArtistEnrichmentField.HERO in persistedExclusions

            val persistedEvidence = ArtistUnitLocalEvidencePayload(
                albumTitles = src.albumTitles.toList().sorted(),
                trackTitles = src.trackTitles.toList().sorted(),
                trackDurationsMs = src.trackDurationsMs,
                embeddedArtistMbids = src.embeddedArtistMbids.toList().sorted(),
                embeddedRecordingMbids = src.embeddedRecordingMbids.toList().sorted(),
                embeddedReleaseMbids = src.embeddedReleaseMbids.toList().sorted(),
                allTracksIndividuallyCorroborated = src.allTracksIndividuallyCorroborated,
                hasVerifiedLocalOwner = src.hasVerifiedLocalOwner,
                sourceReadOnly = src.sourceReadOnly,
                tagReadFailed = src.tagReadFailed,
                tagsExplicitlyAbsent = src.tagsExplicitlyAbsent,
                creditAlbums = mapOf(src.literalCredit.trim() to src.albumIds.distinct().sorted()),
                creditTracks = mapOf(src.literalCredit.trim() to src.trackIds.distinct().sorted()),
            )
            units += ArtistEnrichmentUnitRecord(
                sessionId = sessionId,
                unitId = unitId,
                libraryId = libId,
                unitKind = if (existingMbid != null) ArtistEnrichmentUnitKind.CONFIRMED_IDENTITY.name
                else ArtistEnrichmentUnitKind.SINGLE_CREDIT.name,
                displayName = src.literalCredit.trim(),
                creditsJson = json.encodeToString(listOf(src.literalCredit.trim())),
                albumIdsJson = json.encodeToString(src.albumIds.distinct().sorted()),
                trackIdsJson = json.encodeToString(src.trackIds.distinct().sorted()),
                classification = initialClass.name,
                evidenceLevel = initialEvidence.name,
                proposedMbid = existingMbid,
                proposedPreferredName = src.literalCredit.trim(),
                approvalState = if (existingMbid != null) ArtistEnrichmentUnitApproval.APPLIED.name
                else ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name,
                associationId = saved?.associationGroupKey,
                bioStatus = when {
                    bioExcl -> ArtistEnrichmentFieldStatus.EXCLUDED.name
                    bioExisting -> ArtistEnrichmentFieldStatus.READY.name
                    session.allowBiography && existingMbid != null -> ArtistEnrichmentFieldStatus.PENDING.name
                    else -> ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
                },
                portraitStatus = slotInit(thumbSel, session.allowPortrait, portraitExcl),
                heroStatus = slotInit(heroSel, session.allowHero, heroExcl),
                bioExcludedByUser = bioExcl,
                portraitExcludedByUser = portraitExcl,
                heroExcludedByUser = heroExcl,
                explanationEs = explanation,
                localEvidenceJson = json.encodeToString(persistedEvidence),
                workerGeneration = session.workerGeneration,
                updatedAtMs = now,
            )
        }
        return units
    }

    private suspend fun computeTerminalOrWaitingStatus(
        sessionId: String,
        session: ArtistEnrichmentSessionRecord,
    ): ArtistEnrichmentSessionStatus {
        val units = sessionDao.getUnits(sessionId)
        val hasPendingProposals = units.any {
            val isPendingHumanClass = it.classification in setOf(
                ArtistIdentityResolutionClass.ALTA_CONFIANZA.name,
                ArtistIdentityResolutionClass.PROBABLE.name,
                ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO.name,
            ) && it.approvalState == ArtistEnrichmentUnitApproval.PENDING.name
            isPendingHumanClass || it.approvalState == ArtistEnrichmentUnitApproval.APPROVED.name
        }
        if (hasPendingProposals) return ArtistEnrichmentSessionStatus.AWAITING_APPROVAL
        // R514-AUD01 / D04: Never declare COMPLETED while any task is deferred for quota or has pending authorized fields.
        val hasQuotaDeferred = units.any { u ->
            val ev = decodeLocalEvidence(u.localEvidenceJson)
            val fieldDeferred = u.bioReason == "QUOTA_WAIT" ||
                u.portraitReason == "QUOTA_WAIT" ||
                u.heroReason == "QUOTA_WAIT"
            val discoveryDeferred = session.allowIdentifyPending && ev.deferredDiscovery
            val downloadPendingAuthorized =
                (session.allowBiography && !u.bioExcludedByUser && u.bioStatus == ArtistEnrichmentFieldStatus.PENDING.name) ||
                    (session.allowPortrait && !u.portraitExcludedByUser && u.portraitStatus == ArtistEnrichmentFieldStatus.PENDING.name) ||
                    (session.allowHero && !u.heroExcludedByUser && u.heroStatus == ArtistEnrichmentFieldStatus.PENDING.name)
            fieldDeferred || discoveryDeferred || (ev.deferredQuotaUntilMs > 0L && downloadPendingAuthorized)
        }
        if (hasQuotaDeferred) return ArtistEnrichmentSessionStatus.PAUSED_QUOTA
        val hasAuthorizedPendingField = units.any { u ->
            val repairReasons = setOf("MIRROR_REPAIR_PENDING", "ALIAS_BIO_REPAIR_PENDING")
            u.approvalState == ArtistEnrichmentUnitApproval.APPLIED.name &&
                !u.proposedMbid.isNullOrBlank() &&
                ((session.allowBiography && !u.bioExcludedByUser &&
                    (u.bioStatus == ArtistEnrichmentFieldStatus.PENDING.name ||
                        (u.bioStatus == ArtistEnrichmentFieldStatus.ERROR.name && u.bioReason in repairReasons))) ||
                    (session.allowPortrait && !u.portraitExcludedByUser &&
                        (u.portraitStatus == ArtistEnrichmentFieldStatus.PENDING.name ||
                            (u.portraitStatus == ArtistEnrichmentFieldStatus.ERROR.name && u.portraitReason in repairReasons))) ||
                    (session.allowHero && !u.heroExcludedByUser &&
                        (u.heroStatus == ArtistEnrichmentFieldStatus.PENDING.name ||
                            (u.heroStatus == ArtistEnrichmentFieldStatus.ERROR.name && u.heroReason in repairReasons))))
        }
        if (hasAuthorizedPendingField) return ArtistEnrichmentSessionStatus.PAUSED_NETWORK
        // R5.1.5 R05 / DS-05 / R2-06: Never declare COMPLETED while any active retryable discovery error remains!
        val hasRetryableDiscovery = units.any { u ->
            if (u.approvalState == ArtistEnrichmentUnitApproval.DISMISSED.name ||
                u.approvalState == ArtistEnrichmentUnitApproval.DEFERRED.name
            ) return@any false
            val ev = decodeLocalEvidence(u.localEvidenceJson)
            session.allowIdentifyPending &&
                (ev.retryableDiscoveryError ||
                    (u.classification == ArtistIdentityResolutionClass.ERROR_TEMPORAL.name &&
                        !ev.deferredDiscovery))
        }
        return if (hasRetryableDiscovery) ArtistEnrichmentSessionStatus.PAUSED_NETWORK
        else ArtistEnrichmentSessionStatus.COMPLETED
    }

    private suspend fun publish(
        session: ArtistEnrichmentSessionRecord,
        noticeEs: String?,
        isBusy: Boolean,
        requiresConsentRenewal: Boolean = false,
        requiresScopeReapproval: Boolean = false,
        foreignLibraryRejected: Boolean = false,
        pendingScopeConflict: ArtistPendingScopeConflict? = null,
    ): ArtistEnrichmentSessionSnapshot {
        val rawUnits = sessionDao.getUnits(session.sessionId)
        val units = rawUnits.map { it.toState() }
        val (quotaUntil, quotaProviderEs, deferredCount) = effectiveQuotaForSession(session, rawUnits)
        val pendingLegacy = pendingLegacyExclusionReviews(rawUnits.mapNotNull { it.libraryId }.toSet())
        val snap = session.toSnapshot(
            units = units,
            isBusy = isBusy,
            noticeEs = noticeEs,
            requiresConsentRenewal = requiresConsentRenewal,
            requiresScopeReapproval = requiresScopeReapproval,
            foreignLibraryRejected = foreignLibraryRejected,
            effectiveQuotaUntilMs = quotaUntil,
            activeQuotaProviderEs = quotaProviderEs,
            deferredTasksCount = deferredCount,
            pendingLegacyExclusions = pendingLegacy,
            pendingScopeConflict = pendingScopeConflict,
        )
        _state.value = snap
        return snap
    }

    private fun ArtistEnrichmentSessionRecord.toSnapshot(
        units: List<ArtistEnrichmentUnitState>,
        isBusy: Boolean,
        noticeEs: String? = null,
        requiresConsentRenewal: Boolean = false,
        requiresScopeReapproval: Boolean = false,
        foreignLibraryRejected: Boolean = false,
        effectiveQuotaUntilMs: Long = quotaRetryAtMs,
        activeQuotaProviderEs: String? = null,
        deferredTasksCount: Int = 0,
        pendingLegacyExclusions: List<ArtistLegacyFieldExclusionReview> = emptyList(),
        pendingScopeConflict: ArtistPendingScopeConflict? = null,
    ): ArtistEnrichmentSessionSnapshot = ArtistEnrichmentSessionSnapshot(
        sessionId = sessionId,
        scopeKey = libraryScopeKey,
        mode = runCatching { ArtistEnrichmentRunMode.valueOf(mode) }.getOrDefault(ArtistEnrichmentRunMode.INTELLIGENT),
        permissions = ArtistEnrichmentPermissions(
            allowIdentifyPending = allowIdentifyPending,
            allowSendTitlesForDisambiguation = allowSendTitlesForDisambiguation,
            allowBiography = allowBiography,
            allowPortrait = allowPortrait,
            allowHero = allowHero,
        ),
        status = runCatching { ArtistEnrichmentSessionStatus.valueOf(status) }.getOrDefault(ArtistEnrichmentSessionStatus.IDLE),
        units = units,
        progress = ArtistEnrichmentProgressSummary.compute(units, approvalCount, observedPageClicks.get()),
        noticeEs = noticeEs,
        quotaRetryAtMs = effectiveQuotaUntilMs,
        activeQuotaProviderEs = activeQuotaProviderEs,
        deferredTasksCount = deferredTasksCount,
        consentExpiresAtMs = consentExpiresAtMs,
        workerGeneration = workerGeneration,
        isBusy = isBusy,
        requiresConsentRenewal = requiresConsentRenewal,
        requiresScopeReapproval = requiresScopeReapproval,
        foreignLibraryRejected = foreignLibraryRejected,
        catalogRevision = catalogRevision,
        selectionEpoch = selectionEpoch,
        pendingLegacyExclusions = pendingLegacyExclusions,
        pendingScopeConflict = pendingScopeConflict,
    )

    private fun ArtistEnrichmentUnitRecord.toState(): ArtistEnrichmentUnitState {
        val ev = decodeLocalEvidence(localEvidenceJson)
        return ArtistEnrichmentUnitState(
            unitId = unitId,
            libraryId = libraryId,
            unitKind = runCatching { ArtistEnrichmentUnitKind.valueOf(unitKind) }.getOrDefault(ArtistEnrichmentUnitKind.SINGLE_CREDIT),
            displayName = displayName,
            credits = decodeStringList(creditsJson),
            albumIds = decodeStringList(albumIdsJson),
            trackIds = decodeStringList(trackIdsJson),
            classification = runCatching { ArtistIdentityResolutionClass.valueOf(classification) }
                .getOrDefault(ArtistIdentityResolutionClass.BLOQUEADA),
            evidenceLevel = runCatching { ArtistIdentityEvidenceLevel.valueOf(evidenceLevel) }
                .getOrDefault(ArtistIdentityEvidenceLevel.NONE),
            proposedMbid = proposedMbid,
            proposedPreferredName = proposedPreferredName,
            candidates = runCatching { json.decodeFromString<List<ArtistEnrichmentCandidateSummary>>(candidatesJson) }
                .getOrDefault(emptyList()),
            approvalState = runCatching { ArtistEnrichmentUnitApproval.valueOf(approvalState) }
                .getOrDefault(ArtistEnrichmentUnitApproval.NOT_APPLICABLE),
            identityId = identityId,
            associationId = associationId,
            bioStatus = runCatching { ArtistEnrichmentFieldStatus.valueOf(bioStatus) }
                .getOrDefault(ArtistEnrichmentFieldStatus.NOT_REQUESTED),
            portraitStatus = runCatching { ArtistEnrichmentFieldStatus.valueOf(portraitStatus) }
                .getOrDefault(ArtistEnrichmentFieldStatus.NOT_REQUESTED),
            heroStatus = runCatching { ArtistEnrichmentFieldStatus.valueOf(heroStatus) }
                .getOrDefault(ArtistEnrichmentFieldStatus.NOT_REQUESTED),
            bioReason = bioReason,
            portraitReason = portraitReason,
            heroReason = heroReason,
            bioExcludedByUser = bioExcludedByUser,
            portraitExcludedByUser = portraitExcludedByUser,
            heroExcludedByUser = heroExcludedByUser,
            explanationEs = explanationEs,
            updatedAtMs = updatedAtMs,
            mergeJournalId = ev.mergeJournalId,
            retryableDiscoveryError = ev.retryableDiscoveryError,
            deferredDiscovery = ev.deferredDiscovery,
            sourceReadOnly = ev.sourceReadOnly,
            hasVerifiedLocalOwner = ev.hasVerifiedLocalOwner,
            retryableErrorKind = ev.retryableErrorKind,
            allTracksIndividuallyCorroborated = ev.allTracksIndividuallyCorroborated,
            creditAlbums = ev.creditAlbums,
            creditTracks = ev.creditTracks,
        )
    }

    private fun decodeStringList(raw: String): List<String> =
        runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())

    private fun decodeLocalEvidence(raw: String): ArtistUnitLocalEvidencePayload =
        if (raw.isBlank()) {
            ArtistUnitLocalEvidencePayload(hasVerifiedLocalOwner = false, sourceReadOnly = true)
        } else {
            runCatching {
                val obj = json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
                    ?: return@runCatching ArtistUnitLocalEvidencePayload(hasVerifiedLocalOwner = false, sourceReadOnly = true)
                val parsed = json.decodeFromString<ArtistUnitLocalEvidencePayload>(raw)
                // R2-03: Fail closed if persisted JSON omits explicit ownership fields (e.g. "{}" or legacy blob).
                if (!obj.containsKey("hasVerifiedLocalOwner")) {
                    parsed.copy(hasVerifiedLocalOwner = false, sourceReadOnly = true)
                } else {
                    parsed
                }
            }.getOrElse {
                // DS-10: Fail closed when persisted evidence JSON is corrupt/unparseable!
                ArtistUnitLocalEvidencePayload(hasVerifiedLocalOwner = false, sourceReadOnly = true)
            }
        }

    companion object {
        const val DEFAULT_CONSENT_TTL_MS: Long = 30L * 60L * 1000L

        @Volatile
        private var instance: ArtistEnrichmentBatchCoordinator? = null

        @Volatile
        private var testingOverride: ArtistEnrichmentBatchCoordinator? = null

        fun from(context: Context): ArtistEnrichmentBatchCoordinator {
            testingOverride?.let { return it }
            val app = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: build(app).also { instance = it }
            }
        }

        private fun build(app: Context): ArtistEnrichmentBatchCoordinator {
            val db = ArtistEnrichmentPersistence.database(app)
            val quota = RoomArtistProviderQuotaAuthority(db.artistBulkProviderLeaseDao())
            ArtistEnrichmentService.quotaAuthority = quota
            val store = ArtistEnrichmentPersistence.from(app) as RoomArtistEnrichmentSelectionStore
            val artStore = org.michimusic.mobile.artist.artwork.ArtistArtworkPersistence.from(app)
            return ArtistEnrichmentBatchCoordinator(
                database = db,
                selectionStore = store,
                artworkStore = artStore,
                gatewayProvider = { ArtistEnrichmentService.gateway },
                artworkCoordinatorProvider = { ArtistArtworkService.from(app) },
                verifySelection = { org.michimusic.mobile.artist.artwork.verifyCachedArtwork(app, it) },
                networkPermitted = {
                    runCatching {
                        org.michimusic.mobile.artist.artwork.ArtistArtworkAutoNetwork.snapshot(app)
                            .let { it.connected && it.unmetered }
                    }.getOrDefault(false)
                },
                storageAvailable = {
                    runCatching { app.filesDir.usableSpace > 10L * 1024L * 1024L }.getOrDefault(true)
                },
                rootStampProvider = {
                    runCatching { org.michimusic.data.repository.MusicRootPreferences(app).currentRootStamp() }.getOrNull()
                },
                tagProbeProvider = { LocalArtistTagProbe(app) },
                quotaAuthority = quota,
            )
        }

        @androidx.annotation.VisibleForTesting
        fun setTestingOverride(override: ArtistEnrichmentBatchCoordinator?) {
            testingOverride = override
        }
    }
}
