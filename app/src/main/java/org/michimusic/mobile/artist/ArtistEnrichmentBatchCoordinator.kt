package org.michimusic.mobile.artist

import android.content.Context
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
import org.michimusic.data.artist.ArtistEnrichmentSessionRecord
import org.michimusic.data.artist.ArtistEnrichmentUnitRecord
import org.michimusic.data.artist.ArtistIdentityVetoRecord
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
private data class ArtistUnitLocalEvidencePayload(
    val albumTitles: List<String> = emptyList(),
    val trackTitles: List<String> = emptyList(),
    val trackDurationsMs: List<Long> = emptyList(),
    val embeddedArtistMbids: List<String> = emptyList(),
    val embeddedRecordingMbids: List<String> = emptyList(),
    val embeddedReleaseMbids: List<String> = emptyList(),
    val hasVerifiedLocalOwner: Boolean = true,
    val sourceReadOnly: Boolean = false,
    val tagReadFailed: Boolean = false,
    val tagsExplicitlyAbsent: Boolean = false,
    val creditAlbums: Map<String, List<String>> = emptyMap(),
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
) {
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
    ): Job = coordinatorScope.launch {
        startSession(scopeKey, mode, permissions, sources, catalogueRevision, selectionEpoch)
    }

    fun launchResumeSession(sessionId: String, renewConsentIfExpired: Boolean = true): Job =
        coordinatorScope.launch { resumeSession(sessionId, renewConsentIfExpired) }

    fun launchApproveProposals(
        sessionId: String,
        approvedUnitIds: Set<String>,
        preferredNames: Map<String, String> = emptyMap(),
        onDone: () -> Unit = {},
    ): Job = coordinatorScope.launch {
        try {
            approveProposals(sessionId, approvedUnitIds, preferredNames)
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
        onDone: () -> Unit = {},
    ): Job = coordinatorScope.launch {
        try {
            confirmManualCandidate(sessionId, unitId, candidateMbid, preferredName)
        } finally {
            withContext(Dispatchers.Main.immediate) { onDone() }
        }
    }

    fun launchConfirmLocalOnly(
        sessionId: String,
        unitId: String,
        preferredName: String? = null,
        onDone: () -> Unit = {},
    ): Job = coordinatorScope.launch {
        try {
            confirmLocalOnly(sessionId, unitId, preferredName)
        } finally {
            withContext(Dispatchers.Main.immediate) { onDone() }
        }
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
    ): Job = coordinatorScope.launch {
        keepSeparate(libraryId, leftCredit, rightCredit, leftAlbumScope, rightAlbumScope, sessionId, unitId)
    }

    fun launchDeferUnit(sessionId: String, unitId: String): Job =
        coordinatorScope.launch { deferUnit(sessionId, unitId) }

    fun launchDismissUnit(sessionId: String, unitId: String): Job =
        coordinatorScope.launch { dismissUnit(sessionId, unitId) }

    private val _state = MutableStateFlow(ArtistEnrichmentSessionSnapshot())
    val state: StateFlow<ArtistEnrichmentSessionSnapshot> = _state.asStateFlow()

    @Volatile
    private var cancelledSessionId: String? = null

    /** Restores the latest persisted session for [scopeKey] with ZERO network traffic (E34). */
    suspend fun restoreSession(scopeKey: String): ArtistEnrichmentSessionSnapshot {
        val record = sessionDao.latestSessionForScope(scopeKey) ?: return ArtistEnrichmentSessionSnapshot(
            scopeKey = scopeKey,
        ).also { _state.value = it }
        val units = sessionDao.getUnits(record.sessionId).map { it.toState() }
        val snapshot = record.toSnapshot(units, isBusy = false)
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
    ): ArtistEnrichmentSessionSnapshot {
        if (!singleFlight.tryLock()) {
            // Double-tap / second entry joins the active session instead of starting a duplicate.
            return _state.value
        }
        try {
            val now = clock()
            val root = rootStampProvider()
            val sessionId = "aes_${UUID.randomUUID()}"
            cancelledSessionId = null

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

            val initialUnits = buildInventoryUnits(sessionId, session, sources, now)
            sessionDao.replaceSessionAndUnits(session, initialUnits)
            publish(session, noticeOverride, isBusy = true)

            return executeSessionInternal(session, mode)
        } finally {
            singleFlight.unlock()
        }
    }

    /** Resumes only pending/paused work using the persisted session state (E30, E34, E62). */
    suspend fun resumeSession(
        sessionId: String,
        renewConsentIfExpired: Boolean = true,
    ): ArtistEnrichmentSessionSnapshot {
        if (!singleFlight.tryLock()) return _state.value
        try {
            var session = sessionDao.getSession(sessionId) ?: return _state.value
            val now = clock()
            // Respect persisted quota retry window (E62).
            if (session.quotaRetryAtMs > now) {
                return publish(
                    session,
                    "Proveedor en espera de cuota. Disponible tras ${session.quotaRetryAtMs - now} ms.",
                    isBusy = false,
                )
            }
            if (renewConsentIfExpired && now >= session.consentExpiresAtMs) {
                sessionDao.renewConsentAndBumpGeneration(
                    sessionId, now, now + consentTtlMs, session.workerGeneration, now,
                )
                session = sessionDao.getSession(sessionId) ?: return _state.value
            } else {
                sessionDao.bumpWorkerGeneration(sessionId, session.workerGeneration, now)
                session = sessionDao.getSession(sessionId) ?: return _state.value
            }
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
            return executeSessionInternal(session, mode)
        } finally {
            singleFlight.unlock()
        }
    }

    /** Collective approval of selected reliable proposals (1 click for all or a subset, E22/E26). */
    suspend fun approveProposals(
        sessionId: String,
        approvedUnitIds: Set<String>,
        preferredNames: Map<String, String> = emptyMap(),
    ): ArtistEnrichmentSessionSnapshot {
        if (!singleFlight.tryLock()) return _state.value
        try {
            val session = sessionDao.getSession(sessionId) ?: return _state.value
            val now = clock()
            if (now >= session.consentExpiresAtMs) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(
                    session.copy(status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name, updatedAtMs = now),
                    "La autorización de esta serie caducó. Renueva para continuar solo los pendientes.",
                    isBusy = false,
                )
            }
            if (session.rootSourceId != "local" && rootStampProvider()?.let {
                    it.sourceId == session.rootSourceId && it.epoch == session.rootEpoch
                } != true
            ) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(
                    session.copy(status = ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name, updatedAtMs = now),
                    "La raíz musical cambió. Actualiza el catálogo antes de confirmar.",
                    isBusy = false,
                )
            }
            sessionDao.incrementApprovalCount(sessionId, now)
            val units = sessionDao.getUnits(sessionId)
            val profileMemo = mutableMapOf<String, ArtistExternalProfile>()
            var quotaPauseUntil = 0L
            var networkPaused = false
            var storagePaused = false
            var contextInvalidated = false

            for (unit in units) {
                if (cancelledSessionId == sessionId) break
                if (clock() >= session.consentExpiresAtMs ||
                    (session.rootSourceId != "local" && rootStampProvider()?.let {
                        it.sourceId == session.rootSourceId && it.epoch == session.rootEpoch
                    } != true)
                ) {
                    contextInvalidated = true
                    break
                }
                val isProposal = unit.classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA.name &&
                    unit.proposedMbid != null &&
                    unit.approvalState == ArtistEnrichmentUnitApproval.PENDING.name
                if (!isProposal) continue

                if (unit.unitId !in approvedUnitIds) {
                    sessionDao.updateUnitApproval(
                        sessionId, unit.unitId, ArtistEnrichmentUnitApproval.EXCLUDED.name, null, clock(),
                    )
                    continue
                }

                val libraryId = unit.libraryId ?: continue
                val mbid = canonicalArtistMbid(unit.proposedMbid) ?: continue
                val credits = decodeStringList(unit.creditsJson)
                val albumIds = decodeStringList(unit.albumIdsJson)
                val preferred = preferredNames[unit.unitId]?.trim()?.takeIf { it.isNotEmpty() }
                    ?: unit.proposedPreferredName?.takeIf { it.isNotBlank() }
                    ?: credits.firstOrNull().orEmpty()
                val evidence = runCatching { ArtistIdentityEvidenceLevel.valueOf(unit.evidenceLevel) }
                    .getOrDefault(ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED)

                if (!storageAvailable()) {
                    storagePaused = true
                    break
                }

                val evidencePayload = decodeLocalEvidence(unit.localEvidenceJson)
                val creditAlbumMap = if (evidencePayload.creditAlbums.isNotEmpty()) {
                    credits.associateWith { c -> evidencePayload.creditAlbums[c] ?: albumIds }
                } else {
                    credits.associateWith { albumIds }
                }
                val commit = selectionStore.confirmBatchArtistProfileIdentity(
                    libraryId = libraryId,
                    preferredName = preferred,
                    literalCredits = credits,
                    albumIds = albumIds,
                    creditAlbums = creditAlbumMap,
                    mbid = mbid,
                    evidenceLevel = evidence,
                    existingIdentityId = unit.identityId,
                    expectedRootSource = session.rootSourceId.takeIf { it != "local" },
                    expectedRootEpoch = session.rootEpoch.takeIf { session.rootSourceId != "local" },
                )
                if (commit !is BatchIdentityConfirmationResult.Confirmed) {
                    sessionDao.updateUnitApproval(
                        sessionId, unit.unitId, ArtistEnrichmentUnitApproval.PENDING.name, null, clock(),
                    )
                    continue
                }
                val bioInit = if (session.allowBiography && !unit.bioExcludedByUser)
                    ArtistEnrichmentFieldStatus.PENDING.name else ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
                val portraitInit = if (session.allowPortrait && !unit.portraitExcludedByUser)
                    ArtistEnrichmentFieldStatus.PENDING.name else ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
                val heroInit = if (session.allowHero && !unit.heroExcludedByUser)
                    ArtistEnrichmentFieldStatus.PENDING.name else ArtistEnrichmentFieldStatus.NOT_REQUESTED.name

                sessionDao.applyUnitIdentityGuarded(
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
                    expectedGeneration = session.workerGeneration,
                    updatedAtMs = clock(),
                )

                val updatedUnit = sessionDao.getUnit(sessionId, unit.unitId) ?: continue
                val dlOutcome = downloadFieldsForUnit(
                    session = session,
                    unit = updatedUnit,
                    forceRefresh = false,
                    repairOnly = false,
                    onlyField = null,
                    profileMemo = profileMemo,
                )
                if (dlOutcome == DownloadPauseReason.NETWORK) {
                    networkPaused = true
                    break
                } else if (dlOutcome == DownloadPauseReason.STORAGE) {
                    storagePaused = true
                    break
                } else if (dlOutcome is DownloadPauseReason.QUOTA) {
                    quotaPauseUntil = maxOf(quotaPauseUntil, dlOutcome.retryAtMs)
                    break
                }
            }

            val latestSession = sessionDao.getSession(sessionId) ?: session
            val nextStatus = when {
                cancelledSessionId == sessionId -> ArtistEnrichmentSessionStatus.CANCELLED
                contextInvalidated -> ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED
                storagePaused -> ArtistEnrichmentSessionStatus.PAUSED_STORAGE
                networkPaused -> ArtistEnrichmentSessionStatus.PAUSED_NETWORK
                quotaPauseUntil > clock() -> ArtistEnrichmentSessionStatus.PAUSED_QUOTA
                else -> computeTerminalOrWaitingStatus(sessionId, latestSession)
            }
            val nowEnd = clock()
            if (nextStatus == ArtistEnrichmentSessionStatus.PAUSED_QUOTA) {
                sessionDao.updateSessionQuotaPause(
                    sessionId, nextStatus.name, quotaPauseUntil, latestSession.workerGeneration, nowEnd,
                )
            } else {
                sessionDao.updateSessionStatus(
                    sessionId, nextStatus.name, latestSession.workerGeneration, nowEnd,
                )
            }
            val finalSession = sessionDao.getSession(sessionId) ?: latestSession
            return publish(
                finalSession,
                when (nextStatus) {
                    ArtistEnrichmentSessionStatus.PAUSED_NETWORK -> "Conexión no permitida. Los resultados confirmados se conservaron."
                    ArtistEnrichmentSessionStatus.PAUSED_STORAGE -> "Espacio insuficiente. Se pausaron las descargas sin perder datos."
                    ArtistEnrichmentSessionStatus.PAUSED_QUOTA -> "Proveedor en espera por límite temporal. Los demás perfiles siguen disponibles."
                    else -> null
                },
                isBusy = false,
            )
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
                sessionDao.updateUnitApproval(
                    sessionId, unit.unitId, ArtistEnrichmentUnitApproval.EXCLUDED.name, null, now,
                )
            }
        val next = computeTerminalOrWaitingStatus(sessionId, session)
        sessionDao.updateSessionStatus(sessionId, next.name, session.workerGeneration, now)
        return publish(sessionDao.getSession(sessionId) ?: session, "Propuestas conservadas sin aplicar.", isBusy = false)
    }

    /** Manually confirms a chosen candidate from an AMBIGUA_CONFLICTO / PROBABLE exception card (P1-4, DeepSeek #5/#7). */
    suspend fun confirmManualCandidate(
        sessionId: String,
        unitId: String,
        candidateMbid: String,
        preferredName: String,
    ): ArtistEnrichmentSessionSnapshot {
        if (!singleFlight.tryLock()) return _state.value
        try {
            val session = sessionDao.getSession(sessionId) ?: return _state.value
            val unit = sessionDao.getUnit(sessionId, unitId) ?: return _state.value
            val now = clock()
            val canonicalMbid = canonicalArtistMbid(candidateMbid)
                ?: return publish(session, "MBID de candidato inválido.", isBusy = false)
            if (unit.classification !in setOf(
                    ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO.name,
                    ArtistIdentityResolutionClass.PROBABLE.name,
                )
            ) {
                return publish(session, "Esta unidad no está pendiente de elección manual.", isBusy = false)
            }
            val candidateSummaries = runCatching {
                json.decodeFromString<List<ArtistEnrichmentCandidateSummary>>(unit.candidatesJson)
            }.getOrDefault(emptyList())
            if (candidateSummaries.none { canonicalArtistMbid(it.mbid) == canonicalMbid }) {
                return publish(session, "El candidato seleccionado no pertenece a esta unidad.", isBusy = false)
            }
            if (now >= session.consentExpiresAtMs) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(session, "La autorización caducó. Renueva para confirmar.", isBusy = false)
            }
            if (session.rootSourceId != "local" && rootStampProvider()?.let {
                    it.sourceId == session.rootSourceId && it.epoch == session.rootEpoch
                } != true
            ) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(session, "La raíz musical cambió. Actualiza el catálogo antes de confirmar.", isBusy = false)
            }
            val libraryId = unit.libraryId ?: return publish(session, "Sin propietario local verificable.", isBusy = false)
            val credits = decodeStringList(unit.creditsJson)
            val albumIds = decodeStringList(unit.albumIdsJson)
            val cleanName = preferredName.trim().ifBlank { credits.firstOrNull().orEmpty() }
            val evidencePayload = decodeLocalEvidence(unit.localEvidenceJson)
            val creditAlbumMap = if (evidencePayload.creditAlbums.isNotEmpty()) {
                credits.associateWith { c -> evidencePayload.creditAlbums[c] ?: albumIds }
            } else {
                credits.associateWith { albumIds }
            }
            val commit = selectionStore.confirmBatchArtistProfileIdentity(
                libraryId = libraryId,
                preferredName = cleanName,
                literalCredits = credits,
                albumIds = albumIds,
                creditAlbums = creditAlbumMap,
                mbid = canonicalMbid,
                evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
                existingIdentityId = unit.identityId,
                expectedRootSource = session.rootSourceId.takeIf { it != "local" },
                expectedRootEpoch = session.rootEpoch.takeIf { session.rootSourceId != "local" },
            )
            if (commit !is BatchIdentityConfirmationResult.Confirmed) {
                val msg = (commit as? BatchIdentityConfirmationResult.Rejected)?.reasonEs ?: "No se pudo confirmar."
                return publish(session, msg, isBusy = false)
            }
            val latestUnit = sessionDao.getUnit(sessionId, unitId) ?: return publish(session, "Unidad ya no disponible.", isBusy = false)
            val bioInit = if (session.allowBiography && !latestUnit.bioExcludedByUser)
                ArtistEnrichmentFieldStatus.PENDING.name else ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
            val portraitInit = if (session.allowPortrait && !latestUnit.portraitExcludedByUser)
                ArtistEnrichmentFieldStatus.PENDING.name else ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
            val heroInit = if (session.allowHero && !latestUnit.heroExcludedByUser)
                ArtistEnrichmentFieldStatus.PENDING.name else ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
            val updatedRows = sessionDao.applyUnitIdentityGuarded(
                sessionId = sessionId,
                unitId = unitId,
                approvalState = ArtistEnrichmentUnitApproval.APPLIED.name,
                identityId = commit.identityId,
                associationId = commit.associationId,
                classification = ArtistIdentityResolutionClass.RESUELTA.name,
                evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED.name,
                bioStatus = bioInit,
                portraitStatus = portraitInit,
                heroStatus = heroInit,
                expectedGeneration = session.workerGeneration,
                updatedAtMs = now,
            )
            if (updatedRows != 1) {
                return publish(sessionDao.getSession(sessionId) ?: session, "La sesión cambió durante la confirmación.", isBusy = false)
            }
            // Update display/proposed fields while preserving any concurrent exclusion flags.
            sessionDao.getUnit(sessionId, unitId)?.let { refreshed ->
                sessionDao.replaceUnit(
                    refreshed.copy(
                        proposedMbid = canonicalMbid,
                        proposedPreferredName = cleanName,
                        displayName = cleanName,
                        updatedAtMs = clock(),
                    ),
                )
            }
            val updated = sessionDao.getUnit(sessionId, unitId)
            val dlOutcome = if (updated != null && (session.allowBiography || session.allowPortrait || session.allowHero)) {
                downloadFieldsForUnit(
                    session = session,
                    unit = updated,
                    forceRefresh = false,
                    repairOnly = false,
                    onlyField = null,
                    profileMemo = mutableMapOf(),
                )
            } else {
                DownloadPauseReason.NONE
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
                DownloadPauseReason.NONE -> "Identidad confirmada manualmente."
            }
            return publish(sessionDao.getSession(sessionId) ?: session, notice, isBusy = false)
        } finally {
            singleFlight.unlock()
        }
    }

    /** Marks a unit as local-only (`SOLO_LOCAL`) with zero external MBID and zero network calls (P1-4 / E20, DeepSeek #6). */
    suspend fun confirmLocalOnly(
        sessionId: String,
        unitId: String,
        preferredName: String? = null,
    ): ArtistEnrichmentSessionSnapshot {
        if (!singleFlight.tryLock()) return _state.value
        try {
            val session = sessionDao.getSession(sessionId) ?: return _state.value
            val unit = sessionDao.getUnit(sessionId, unitId) ?: return _state.value
            val now = clock()
            if (now >= session.consentExpiresAtMs) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(session, "La autorización caducó. Renueva para guardar.", isBusy = false)
            }
            if (session.rootSourceId != "local" && rootStampProvider()?.let {
                    it.sourceId == session.rootSourceId && it.epoch == session.rootEpoch
                } != true
            ) {
                sessionDao.updateSessionStatus(
                    sessionId, ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED.name,
                    session.workerGeneration, now,
                )
                return publish(session, "La raíz musical cambió. Actualiza el catálogo antes de guardar.", isBusy = false)
            }
            val evidencePayload = decodeLocalEvidence(unit.localEvidenceJson)
            if (evidencePayload.sourceReadOnly || !evidencePayload.hasVerifiedLocalOwner) {
                return publish(session, "Fuente de solo lectura o sin propietario verificable.", isBusy = false)
            }
            val libraryId = unit.libraryId ?: return publish(session, "Sin propietario local verificable.", isBusy = false)
            val credits = decodeStringList(unit.creditsJson)
            if (credits.isEmpty()) return _state.value
            val cleanName = preferredName?.trim()?.takeIf { it.isNotEmpty() } ?: credits.first()
            val coordinator = ArtistIdentityMergeCoordinator(dao = identityDao, enrichmentDao = enrichmentDao)
            val inputs = credits.map { ArtistMergeCreditInput(it, 1) }
            val preview = coordinator.buildPreview(
                libraryId = libraryId,
                preferredName = cleanName,
                credits = inputs,
                accreditation = null,
                catalogueEpoch = session.catalogRevision,
            ) ?: return publish(session, "No se pudo preparar la identidad local.", isBusy = false)
            val commitRes = coordinator.commitMerge(preview, session.catalogRevision)
            val localId = (commitRes as? ArtistMergeCommitResult.Applied)?.targetIdentityId
                ?: return publish(
                    session,
                    (commitRes as? ArtistMergeCommitResult.Rejected)?.reasonEs ?: "No se pudo guardar la identidad local.",
                    isBusy = false,
                )
            sessionDao.getUnit(sessionId, unitId)?.let { latest ->
                sessionDao.replaceUnit(
                    latest.copy(
                        classification = ArtistIdentityResolutionClass.SOLO_LOCAL.name,
                        evidenceLevel = ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                        proposedMbid = null,
                        proposedPreferredName = cleanName,
                        displayName = cleanName,
                        identityId = localId,
                        approvalState = ArtistEnrichmentUnitApproval.APPLIED.name,
                        explanationEs = "Identidad local confirmada en Michi (sin MBID externo).",
                        updatedAtMs = clock(),
                    ),
                )
            }
            return publish(sessionDao.getSession(sessionId) ?: session, "Guardado solo en Michi.", isBusy = false)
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
            if (session.quotaRetryAtMs > now) {
                return publish(session, "Proveedor en espera de cuota.", isBusy = false)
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
            val outcome = downloadFieldsForUnit(
                session = session,
                unit = unit,
                forceRefresh = fieldError,
                repairOnly = false,
                onlyField = field,
                profileMemo = mutableMapOf(),
            )
            val nextStatus = when (outcome) {
                DownloadPauseReason.NETWORK -> ArtistEnrichmentSessionStatus.PAUSED_NETWORK
                DownloadPauseReason.STORAGE -> ArtistEnrichmentSessionStatus.PAUSED_STORAGE
                is DownloadPauseReason.QUOTA -> ArtistEnrichmentSessionStatus.PAUSED_QUOTA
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

    /** Marks a photo/bio slot as excluded by the user so in-flight retries never resurrect it (E65). */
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
        val session = sessionDao.getSession(sessionId) ?: return _state.value
        return publish(session, null, isBusy = singleFlight.isLocked)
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
    ) {
        val leftKey = "$leftCredit\u0001$leftAlbumScope"
        val rightKey = "$rightCredit\u0001$rightAlbumScope"
        val pairKey = ArtistIdentityResolutionEngine.vetoPairKey(leftKey, rightKey)
        val now = clock()
        identityDao.upsertVeto(
            ArtistIdentityVetoRecord(
                libraryId = libraryId,
                vetoPairKey = pairKey,
                leftCreditKey = leftCredit.trim(),
                rightCreditKey = rightCredit.trim(),
                leftAlbumScope = leftAlbumScope,
                rightAlbumScope = rightAlbumScope,
                reason = "USER_KEEP_SEPARATE",
                createdAtMs = now,
                active = true,
            ),
        )
        if (sessionId != null && unitId != null) {
            sessionDao.updateUnitApproval(
                sessionId, unitId, ArtistEnrichmentUnitApproval.KEPT_SEPARATE.name, null, now,
            )
            sessionDao.getSession(sessionId)?.let { publish(it, "Decisión «Mantener separados» guardada.", isBusy = false) }
        }
    }

    suspend fun revokeKeepSeparate(libraryId: String, vetoPairKey: String) {
        identityDao.deactivateVeto(libraryId, vetoPairKey)
    }

    suspend fun deferUnit(sessionId: String, unitId: String) {
        sessionDao.updateUnitApproval(
            sessionId, unitId, ArtistEnrichmentUnitApproval.DEFERRED.name, null, clock(),
        )
        sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) }
    }

    suspend fun dismissUnit(sessionId: String, unitId: String) {
        sessionDao.updateUnitApproval(
            sessionId, unitId, ArtistEnrichmentUnitApproval.DISMISSED.name, null, clock(),
        )
        sessionDao.getSession(sessionId)?.let { publish(it, null, isBusy = false) }
    }

    suspend fun cancelSession(sessionId: String) {
        cancelledSessionId = sessionId
        val session = sessionDao.getSession(sessionId) ?: return
        val now = clock()
        sessionDao.bumpWorkerGeneration(sessionId, session.workerGeneration, now)
        val updated = sessionDao.getSession(sessionId) ?: return
        sessionDao.updateSessionStatus(
            sessionId, ArtistEnrichmentSessionStatus.CANCELLED.name, updated.workerGeneration, now,
        )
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
            // Strictly offline: zero network calls.
            sessionDao.updateSessionStatus(
                sessionId, ArtistEnrichmentSessionStatus.COMPLETED.name, session.workerGeneration, clock(),
            )
            return publish(
                sessionDao.getSession(sessionId) ?: session,
                "Análisis local completado sin conexión.",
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
        val profileMemo = mutableMapOf<String, ArtistExternalProfile>()
        var networkPaused = false
        var storagePaused = false
        var contextInvalidated = false
        var quotaPauseUntil = 0L

        // Step 1: Download authorized fields for ALREADY-CONFIRMED identities FIRST (E28, E52).
        if (mode != ArtistEnrichmentRunMode.IDENTIFY &&
            (session.allowBiography || session.allowPortrait || session.allowHero)
        ) {
            val confirmed = sessionDao.getUnits(sessionId).filter {
                it.classification == ArtistIdentityResolutionClass.RESUELTA.name &&
                    it.proposedMbid != null && it.associationId != null
            }
            for (unit in confirmed) {
                if (cancelledSessionId == sessionId) break
                if (clock() >= session.consentExpiresAtMs ||
                    (session.rootSourceId != "local" && rootStampProvider()?.let {
                        it.sourceId == session.rootSourceId && it.epoch == session.rootEpoch
                    } != true)
                ) {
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
                )
                if (pause == DownloadPauseReason.NETWORK) {
                    networkPaused = true
                    break
                } else if (pause == DownloadPauseReason.STORAGE) {
                    storagePaused = true
                    break
                } else if (pause is DownloadPauseReason.QUOTA) {
                    quotaPauseUntil = maxOf(quotaPauseUntil, pause.retryAtMs)
                    break
                }
            }
        }

        // Step 2: Discover & classify pending credits (if permitted and not paused).
        if (!networkPaused && !storagePaused && !contextInvalidated && quotaPauseUntil <= clock() &&
            cancelledSessionId != sessionId &&
            session.allowIdentifyPending &&
            mode in setOf(
                ArtistEnrichmentRunMode.INTELLIGENT,
                ArtistEnrichmentRunMode.IDENTIFY,
                ArtistEnrichmentRunMode.COMPLETE_NEW,
            )
        ) {
            val pendingDiscovery = sessionDao.getUnits(sessionId).filter {
                it.unitKind == ArtistEnrichmentUnitKind.SINGLE_CREDIT.name &&
                    it.proposedMbid == null &&
                    (
                        (it.classification == ArtistIdentityResolutionClass.BLOQUEADA.name &&
                            !it.explanationEs.startsWith("Fuente de solo lectura") &&
                            !it.explanationEs.startsWith("Pistas sin propietario")) ||
                            (it.classification == ArtistIdentityResolutionClass.ERROR_TEMPORAL.name &&
                                session.quotaRetryAtMs <= clock())
                        )
            }
            val discoveryResults = mutableListOf<ArtistEnrichmentUnitRecord>()
            val vetoesByLibrary = mutableMapOf<String, Set<String>>()

            for (unit in pendingDiscovery) {
                if (cancelledSessionId == sessionId) break
                if (clock() >= session.consentExpiresAtMs ||
                    (session.rootSourceId != "local" && rootStampProvider()?.let {
                        it.sourceId == session.rootSourceId && it.epoch == session.rootEpoch
                    } != true)
                ) {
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
                // Persist incrementally so a kill mid-discovery keeps already-fetched classifications (R5.1 audit #10).
                sessionDao.replaceUnit(discovered.unit)
                discoveryResults += discovered.unit
                vetoesByLibrary.getOrPut(libId) {
                    identityDao.getActiveVetoes(libId).map { it.vetoPairKey }.toSet()
                }
                if (discovered.quotaRetryAtMs > 0L) {
                    quotaPauseUntil = maxOf(quotaPauseUntil, discovered.quotaRetryAtMs)
                    break
                }
            }

            // Group compatible reliable matches by canonical MBID without transitive merges.
            if (discoveryResults.isNotEmpty()) {
                val grouped = groupReliableProposals(session, discoveryResults, vetoesByLibrary)
                val replacedIds = grouped.replacedUnitIds
                sessionDao.replaceGroupedUnits(
                    sessionId = sessionId,
                    deleteIds = replacedIds.toList(),
                    upsertUnitsList = grouped.finalUnits,
                )
            }
        }

        val latest = sessionDao.getSession(sessionId) ?: session
        val nextStatus = when {
            cancelledSessionId == sessionId -> ArtistEnrichmentSessionStatus.CANCELLED
            contextInvalidated -> ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED
            storagePaused -> ArtistEnrichmentSessionStatus.PAUSED_STORAGE
            networkPaused -> ArtistEnrichmentSessionStatus.PAUSED_NETWORK
            quotaPauseUntil > clock() -> ArtistEnrichmentSessionStatus.PAUSED_QUOTA
            else -> computeTerminalOrWaitingStatus(sessionId, latest)
        }
        val endNow = clock()
        if (nextStatus == ArtistEnrichmentSessionStatus.PAUSED_QUOTA) {
            sessionDao.updateSessionQuotaPause(
                sessionId, nextStatus.name, quotaPauseUntil, latest.workerGeneration, endNow,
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

    private suspend fun discoverAndClassifySingleCredit(
        session: ArtistEnrichmentSessionRecord,
        unit: ArtistEnrichmentUnitRecord,
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        persistedEvidence: ArtistUnitLocalEvidencePayload,
    ): DiscoveryUnitOutcome {
        val gateway = gatewayProvider()
        val now = clock()
        val localCtx = pendingLocalContexts[unit.unitId]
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
            val preferredTitles = localInput.trackTitles.take(3).toSet()
            val externalInputs = candidateSummaries.map { cand ->
                val isExactName = cand.mbid in allExactNameMbids
                // Privacy gate E51 + P0-1 targeted lookup: query discography only for top 3 exact-name
                // candidates when sending titles is authorized; mark any unqueried exact-name rivals as
                // evidenceTruncated = true (DeepSeek #1) so they cannot be ignored for ALTA_CONFIANZA!
                val shouldQuery = session.allowSendTitlesForDisambiguation &&
                    localInput.embeddedArtistMbids.isEmpty() &&
                    cand.mbid in evidenceTargetMbids
                val evidence = if (shouldQuery) {
                    gateway.fetchCandidateEvidence(
                        mbid = cand.mbid,
                        includeRecordings = true,
                        preferredTrackTitles = preferredTitles,
                    )
                } else {
                    ArtistCandidateDiscographyEvidence(
                        artistMbid = cand.mbid,
                        truncated = isExactName && localInput.embeddedArtistMbids.isEmpty() &&
                            session.allowSendTitlesForDisambiguation,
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
                    updatedAtMs = now,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (quota: ArtistProviderQuotaException) {
            // DeepSeek #2: use clock() AFTER retries/backoff elapsed, never pre-network `now`!
            val retryNow = clock()
            val retryAt = retryNow + quota.retryAfterMs.coerceAtLeast(1_000L)
            DiscoveryUnitOutcome(
                unit = unit.copy(
                    classification = ArtistIdentityResolutionClass.ERROR_TEMPORAL.name,
                    evidenceLevel = ArtistIdentityEvidenceLevel.NONE.name,
                    approvalState = ArtistEnrichmentUnitApproval.NOT_APPLICABLE.name,
                    explanationEs = "Proveedor solicitó esperar antes de reintentar.",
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
                    for (member in cluster) {
                        val mCredits = decodeStringList(member.creditsJson)
                        val mAlbums = decodeStringList(member.albumIdsJson)
                        val mEvidence = decodeLocalEvidence(member.localEvidenceJson)
                        for (c in mCredits) {
                            mergedCreditAlbums[c] = (mEvidence.creditAlbums[c] ?: mAlbums).distinct().sorted()
                        }
                    }
                    val groupKeyDigest = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(
                            "$libId\u0000$mbid\u0000${mergedCredits.sorted().joinToString("\u0001")}\u0000${mergedAlbums.joinToString("\u0001")}"
                                .toByteArray(Charsets.UTF_8),
                        )
                        .take(8)
                        .joinToString("") { "%02x".format(it.toInt() and 255) }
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
                        explanationEs = "Propuesta colectiva de ${mergedCredits.size} grafías verificadas hacia la misma identidad.",
                        localEvidenceJson = json.encodeToString(
                            ArtistUnitLocalEvidencePayload(creditAlbums = mergedCreditAlbums),
                        ),
                        workerGeneration = session.workerGeneration,
                        updatedAtMs = clock(),
                    )
                }
            }
        }
        return GroupedResult(replaced, output)
    }

    private suspend fun downloadFieldsForUnit(
        session: ArtistEnrichmentSessionRecord,
        unit: ArtistEnrichmentUnitRecord,
        forceRefresh: Boolean,
        repairOnly: Boolean,
        onlyField: ArtistEnrichmentField?,
        profileMemo: MutableMap<String, ArtistExternalProfile>,
    ): DownloadPauseReason {
        val libraryId = unit.libraryId ?: return DownloadPauseReason.NONE
        val mbid = canonicalArtistMbid(unit.proposedMbid) ?: return DownloadPauseReason.NONE
        val credits = decodeStringList(unit.creditsJson)
        val primaryCredit = credits.firstOrNull() ?: return DownloadPauseReason.NONE
        val albumIds = decodeStringList(unit.albumIdsJson)
        val associationId = unit.associationId ?: return DownloadPauseReason.NONE
        val gen = session.workerGeneration

        val wantBio = when (onlyField) {
            null -> session.allowBiography && !unit.bioExcludedByUser &&
                (forceRefresh || unit.bioStatus != ArtistEnrichmentFieldStatus.READY.name)
            ArtistEnrichmentField.BIOGRAPHY -> !unit.bioExcludedByUser
            else -> false
        }
        val wantPortrait = when (onlyField) {
            null -> session.allowPortrait && !unit.portraitExcludedByUser &&
                (forceRefresh || unit.portraitStatus != ArtistEnrichmentFieldStatus.READY.name)
            ArtistEnrichmentField.PORTRAIT -> !unit.portraitExcludedByUser
            else -> false
        }
        val wantHero = when (onlyField) {
            null -> session.allowHero && !unit.heroExcludedByUser &&
                (forceRefresh || unit.heroStatus != ArtistEnrichmentFieldStatus.READY.name)
            ArtistEnrichmentField.HERO -> !unit.heroExcludedByUser
            else -> false
        }
        if (!wantBio && !wantPortrait && !wantHero) return DownloadPauseReason.NONE

        if (!storageAvailable()) return DownloadPauseReason.STORAGE
        if (!networkPermitted()) return DownloadPauseReason.NETWORK

        val gateway = gatewayProvider()
        var currentProfile: ArtistExternalProfile? = runCatching {
            selectionStore.load(libraryId, primaryCredit, albumIds)?.profile
        }.getOrNull()

        // Fetch profile when bio requested OR when we need wikidataQid for artwork.
        if (wantBio || (currentProfile?.wikidataQid.isNullOrBlank() && (wantPortrait || wantHero))) {
            val fetched = try {
                if (!forceRefresh) {
                    profileMemo[mbid] ?: gateway.confirmedProfile(mbid).also { profileMemo[mbid] = it }
                } else {
                    gateway.refreshProfile(mbid).also { profileMemo[mbid] = it }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (quota: ArtistProviderQuotaException) {
                val retryAt = clock() + quota.retryAfterMs.coerceAtLeast(1_000L)
                if (wantBio) {
                    sessionDao.updateBioStatusGuarded(
                        session.sessionId, unit.unitId, ArtistEnrichmentFieldStatus.ERROR.name,
                        "QUOTA_WAIT", gen, clock(),
                    )
                }
                return DownloadPauseReason.QUOTA(retryAt)
            } catch (storage: ArtistStorageExhaustedException) {
                return DownloadPauseReason.STORAGE
            } catch (_: Exception) {
                // E44: preserve existing healthy biography on refresh failure!
                if (wantBio) {
                    val hasPriorBio = !currentProfile?.biography.isNullOrBlank()
                    val status = if (hasPriorBio && forceRefresh) ArtistEnrichmentFieldStatus.READY.name
                    else ArtistEnrichmentFieldStatus.ERROR.name
                    sessionDao.updateBioStatusGuarded(
                        session.sessionId, unit.unitId, status,
                        if (hasPriorBio && forceRefresh) "REFRESH_FAILED_PRESERVED" else "PROVIDER_ERROR",
                        gen, clock(),
                    )
                }
                null
            }
            if (fetched != null && canonicalArtistMbid(fetched.mbid) == mbid) {
                // Audit #1: strict per-field privacy! Never persist newly fetched bio/portrait when not authorized.
                val mergedProfile = fetched.copy(
                    biography = if (wantBio) fetched.biography else currentProfile?.biography,
                    biographySourceUrl = if (wantBio) fetched.biographySourceUrl else currentProfile?.biographySourceUrl,
                    biographyOutcome = if (wantBio) fetched.biographyOutcome else currentProfile?.biographyOutcome,
                    portrait = if (wantPortrait) fetched.portrait else currentProfile?.portrait,
                    portraitOutcome = if (wantPortrait) fetched.portraitOutcome else currentProfile?.portraitOutcome,
                )
                if (!storageAvailable()) return DownloadPauseReason.STORAGE
                if (session.rootSourceId != "local" && rootStampProvider()?.let {
                        it.sourceId == session.rootSourceId && it.epoch == session.rootEpoch
                    } != true
                ) {
                    return DownloadPauseReason.NONE
                }
                try {
                    val normKeys = credits.map { it.trim().lowercase(Locale.ROOT) }.distinct()
                    org.michimusic.mobile.artist.artwork.ArtistArtworkWriteGate.guarding {
                        for (normKey in normKeys) {
                            selectionStore.refreshProfile(libraryId, normKey, associationId, mergedProfile)
                        }
                    }
                    currentProfile = mergedProfile
                } catch (_: IOException) {
                    return DownloadPauseReason.STORAGE
                }
                if (wantBio) {
                    val (bioStatus, bioReason) = when {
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

        // Artwork slots: Portrait & Hero are resolved independently and never cross-contaminate!
        val requestedSlots = buildSet {
            if (wantPortrait) add(ArtworkSlot.ARTIST_THUMB)
            if (wantHero) add(ArtworkSlot.ARTIST_HERO)
        }
        if (requestedSlots.isNotEmpty()) {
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
                        return DownloadPauseReason.QUOTA(clock() + quota.retryAfterMs.coerceAtLeast(1_000L))
                    } catch (httpQuota: org.michimusic.mobile.artist.artwork.ArtworkHttpException) {
                        if (httpQuota.status == 429 || httpQuota.status == 503) {
                            return DownloadPauseReason.QUOTA(
                                clock() + (httpQuota.retryAfterMs.takeIf { it > 0L } ?: 15_000L),
                            )
                        }
                        null
                    } catch (_: ArtistStorageExhaustedException) {
                        return DownloadPauseReason.STORAGE
                    } catch (_: Exception) {
                        null
                    }

                    val quotaOutcome = report?.outcomes?.any {
                        it.reason == "HTTP_429" || it.reason == "HTTP_503"
                    } == true
                    if (quotaOutcome) {
                        return DownloadPauseReason.QUOTA(clock() + 15_000L)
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
                                for (aliasCredit in secondaryCredits) {
                                    val aliasAnchor = artistIdentityAnchor(
                                        libraryId, aliasCredit, albumIds, profileForAnchor, associationId,
                                    )
                                    if (aliasAnchor != null) {
                                        runCatching {
                                            artworkStore.mirrorVerifiedSelection(anchor, aliasAnchor, slot)
                                        }
                                    }
                                }
                                ArtistEnrichmentFieldStatus.READY to null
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
                }
            }
        }
        return DownloadPauseReason.NONE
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
                runCatching { artworkStore.load(anchor) }.getOrDefault(emptyList()).associateBy { it.slot }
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
                    // Audit #4: TRACK_CORROBORATED requires embedded artist MBID matching the confirmed MBID!
                    val artistMbidMatches = src.embeddedArtistMbids.size == 1 &&
                        src.embeddedArtistMbids.single().equals(existingMbid, ignoreCase = true)
                    initialEvidence = if (artistMbidMatches &&
                        src.embeddedRecordingMbids.isNotEmpty() &&
                        src.embeddedReleaseMbids.isNotEmpty()
                    ) {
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

            fun slotInit(sel: org.michimusic.mobile.artist.artwork.ArtistArtworkSelection?, allowed: Boolean): String = when {
                sel?.manuallyChosen == true -> ArtistEnrichmentFieldStatus.PROTECTED_MANUAL.name
                sel != null && sel.status == ArtworkLoadStatus.READY && !sel.localImagePath.isNullOrBlank() ->
                    ArtistEnrichmentFieldStatus.READY.name
                allowed && existingMbid != null -> ArtistEnrichmentFieldStatus.PENDING.name
                else -> ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
            }

            val persistedEvidence = ArtistUnitLocalEvidencePayload(
                albumTitles = src.albumTitles.toList().sorted(),
                trackTitles = src.trackTitles.toList().sorted(),
                trackDurationsMs = src.trackDurationsMs,
                embeddedArtistMbids = src.embeddedArtistMbids.toList().sorted(),
                embeddedRecordingMbids = src.embeddedRecordingMbids.toList().sorted(),
                embeddedReleaseMbids = src.embeddedReleaseMbids.toList().sorted(),
                hasVerifiedLocalOwner = src.hasVerifiedLocalOwner,
                sourceReadOnly = src.sourceReadOnly,
                tagReadFailed = src.tagReadFailed,
                tagsExplicitlyAbsent = src.tagsExplicitlyAbsent,
                creditAlbums = mapOf(src.literalCredit.trim() to src.albumIds.distinct().sorted()),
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
                    bioExisting -> ArtistEnrichmentFieldStatus.READY.name
                    session.allowBiography && existingMbid != null -> ArtistEnrichmentFieldStatus.PENDING.name
                    else -> ArtistEnrichmentFieldStatus.NOT_REQUESTED.name
                },
                portraitStatus = slotInit(thumbSel, session.allowPortrait),
                heroStatus = slotInit(heroSel, session.allowHero),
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
            it.classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA.name &&
                it.approvalState == ArtistEnrichmentUnitApproval.PENDING.name
        }
        return if (hasPendingProposals) ArtistEnrichmentSessionStatus.AWAITING_APPROVAL
        else ArtistEnrichmentSessionStatus.COMPLETED
    }

    private suspend fun publish(
        session: ArtistEnrichmentSessionRecord,
        noticeEs: String?,
        isBusy: Boolean,
    ): ArtistEnrichmentSessionSnapshot {
        val units = sessionDao.getUnits(session.sessionId).map { it.toState() }
        val snap = session.toSnapshot(units, isBusy = isBusy, noticeEs = noticeEs)
        _state.value = snap
        return snap
    }

    private fun ArtistEnrichmentSessionRecord.toSnapshot(
        units: List<ArtistEnrichmentUnitState>,
        isBusy: Boolean,
        noticeEs: String? = null,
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
        progress = ArtistEnrichmentProgressSummary.compute(units, approvalCount),
        noticeEs = noticeEs,
        quotaRetryAtMs = quotaRetryAtMs,
        consentExpiresAtMs = consentExpiresAtMs,
        workerGeneration = workerGeneration,
        isBusy = isBusy,
    )

    private fun ArtistEnrichmentUnitRecord.toState(): ArtistEnrichmentUnitState = ArtistEnrichmentUnitState(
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
    )

    private fun decodeStringList(raw: String): List<String> =
        runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())

    private fun decodeLocalEvidence(raw: String): ArtistUnitLocalEvidencePayload =
        runCatching { json.decodeFromString<ArtistUnitLocalEvidencePayload>(raw) }
            .getOrDefault(ArtistUnitLocalEvidencePayload())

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
            )
        }

        @androidx.annotation.VisibleForTesting
        fun setTestingOverride(override: ArtistEnrichmentBatchCoordinator?) {
            testingOverride = override
        }
    }
}
