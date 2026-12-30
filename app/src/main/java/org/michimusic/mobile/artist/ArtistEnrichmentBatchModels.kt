package org.michimusic.mobile.artist

import kotlinx.serialization.Serializable

/** Distinct operational modes required by R5.1 §3.2 & E03. */
enum class ArtistEnrichmentRunMode(val labelEs: String, val descriptionEs: String) {
    INTELLIGENT(
        "Inteligente",
        "Completa faltantes de identidades confirmadas, investiga pendientes y propone coincidencias fiables.",
    ),
    IDENTIFY(
        "Identificar",
        "Solo investiga candidatos y propone identidades. No descarga biografías ni imágenes.",
    ),
    UNIFY(
        "Unificar",
        "Detecta y gestiona variantes locales sin conexión a internet ni descargas.",
    ),
    DOWNLOAD(
        "Descargar",
        "Descarga campos autorizados únicamente para identidades ya confirmadas.",
    ),
    UPDATE(
        "Actualizar",
        "Revalida los campos autorizados conservando los datos válidos si falla la red.",
    ),
    REPAIR(
        "Reparar",
        "Repara únicamente perfiles o imágenes automáticas dañadas. Protege selecciones manuales.",
    ),
    COMPLETE_NEW(
        "Completar nuevos",
        "Procesa solo artistas nuevos o incompletos sin volver a consultar los que están al día.",
    ),
}

/** Independent per-capability permissions (R5.1 E37, E51, R5.1.5 R09). */
data class ArtistEnrichmentPermissions(
    val allowIdentifyPending: Boolean = true,
    val allowSendTitlesForDisambiguation: Boolean = false,
    val allowBiography: Boolean = true,
    val allowPortrait: Boolean = true,
    val allowHero: Boolean = true,
) {
    val allowsAnyDownload: Boolean get() = allowBiography || allowPortrait || allowHero
    val allowsAnyField: Boolean get() = allowIdentifyPending || allowsAnyDownload
}

enum class ArtistEnrichmentSessionStatus {
    IDLE,
    PLANNING,
    AWAITING_APPROVAL,
    RUNNING,
    PAUSED_NETWORK,
    PAUSED_QUOTA,
    PAUSED_STORAGE,
    CANCELLED,
    COMPLETED,
    CONTEXT_INVALIDATED,
}

enum class ArtistEnrichmentField {
    BIOGRAPHY,
    PORTRAIT,
    HERO,
}

enum class ArtistEnrichmentFieldStatus {
    NOT_REQUESTED,
    PENDING,
    READY,
    ABSENT,
    ERROR,
    PROTECTED_MANUAL,
    EXCLUDED,
    SKIPPED_CURRENT,
}

enum class ArtistEnrichmentUnitKind {
    GROUP_PROPOSAL,
    SINGLE_CREDIT,
    CONFIRMED_IDENTITY,
    EXCEPTION,
}

enum class ArtistEnrichmentUnitApproval {
    PENDING,
    APPROVED,
    EXCLUDED,
    DEFERRED,
    DISMISSED,
    KEPT_SEPARATE,
    APPLIED,
    NOT_APPLICABLE,
}

@Serializable
data class ArtistEnrichmentCandidateSummary(
    val mbid: String,
    val name: String,
    val disambiguation: String = "",
    val type: String = "",
    val area: String = "",
)

/** Input credit context fed from the repository's real scanned/scoped catalogue. */
data class ArtistBatchSourceContext(
    val libraryId: String?,
    val literalCredit: String,
    val albumIds: List<String>,
    val albumTitles: Set<String>,
    val trackIds: List<String>,
    val trackTitles: Set<String>,
    val trackDurationsMs: List<Long> = emptyList(),
    val embeddedArtistMbids: Set<String> = emptySet(),
    val embeddedRecordingMbids: Set<String> = emptySet(),
    val embeddedReleaseMbids: Set<String> = emptySet(),
    /** True ONLY when every track in this credit independently carries artist+recording+release MBIDs (R5.1.5 R08). */
    val allTracksIndividuallyCorroborated: Boolean = false,
    val hasVerifiedLocalOwner: Boolean = true,
    val sourceReadOnly: Boolean = false,
    val tagReadFailed: Boolean = false,
    val tagsExplicitlyAbsent: Boolean = false,
    val trackUris: List<String> = emptyList(),
)

data class ArtistEnrichmentUnitState(
    val unitId: String,
    val libraryId: String?,
    val unitKind: ArtistEnrichmentUnitKind,
    val displayName: String,
    val credits: List<String>,
    val albumIds: List<String>,
    val trackIds: List<String>,
    val classification: ArtistIdentityResolutionClass,
    val evidenceLevel: ArtistIdentityEvidenceLevel,
    val proposedMbid: String?,
    val proposedPreferredName: String?,
    val candidates: List<ArtistEnrichmentCandidateSummary>,
    val approvalState: ArtistEnrichmentUnitApproval,
    val identityId: String?,
    val associationId: String?,
    val bioStatus: ArtistEnrichmentFieldStatus,
    val portraitStatus: ArtistEnrichmentFieldStatus,
    val heroStatus: ArtistEnrichmentFieldStatus,
    val bioReason: String?,
    val portraitReason: String?,
    val heroReason: String?,
    val bioExcludedByUser: Boolean,
    val portraitExcludedByUser: Boolean,
    val heroExcludedByUser: Boolean,
    val explanationEs: String,
    val updatedAtMs: Long,
    val mergeJournalId: String? = null,
    val retryableDiscoveryError: Boolean = false,
    val deferredDiscovery: Boolean = false,
    val sourceReadOnly: Boolean = false,
    val hasVerifiedLocalOwner: Boolean = true,
    val retryableErrorKind: String? = null,
    val allTracksIndividuallyCorroborated: Boolean = false,
    val creditAlbums: Map<String, List<String>> = emptyMap(),
    val creditTracks: Map<String, List<String>> = emptyMap(),
) {
    /** External corroborated proposals eligible for collective approval (R5.1.5 R07: excludes LOCAL_ONLY). */
    val isReliableProposal: Boolean
        get() = unitKind in setOf(ArtistEnrichmentUnitKind.GROUP_PROPOSAL, ArtistEnrichmentUnitKind.SINGLE_CREDIT) &&
            classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA &&
            approvalState == ArtistEnrichmentUnitApproval.PENDING &&
            proposedMbid != null

    /** Local-only variant grouping proposal reviewed individually outside collective external batch (R5.1.5 R07). */
    val isLocalVariantProposal: Boolean
        get() = unitKind == ArtistEnrichmentUnitKind.GROUP_PROPOSAL &&
            classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA &&
            approvalState == ArtistEnrichmentUnitApproval.PENDING &&
            proposedMbid == null &&
            evidenceLevel == ArtistIdentityEvidenceLevel.LOCAL_ONLY

    /** True human identity decisions needing review (excludes queue/read-only BLOQUEADA and retryable ERROR_TEMPORAL, R5.1.5 R04; keeps SIN_FUENTE for R5.1 reviewUnits contract while UI filters it out of decision badges). */
    val isExceptionForReview: Boolean
        get() = classification in setOf(
            ArtistIdentityResolutionClass.PROBABLE,
            ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO,
            ArtistIdentityResolutionClass.SIN_FUENTE,
        ) && approvalState in setOf(
            ArtistEnrichmentUnitApproval.PENDING,
            ArtistEnrichmentUnitApproval.NOT_APPLICABLE,
        )

    /** Deferred identity cases shown in "Para después" (kept out of active review counter, R5.1.5 §6.1). */
    val isDeferredDecision: Boolean
        get() = approvalState == ArtistEnrichmentUnitApproval.DEFERRED

    /** Retryable discovery/network failure (shown in Resumen with single-unit retry, never as a human identity choice, R5.1.5 R05, DS-05, R2-06). */
    val isRetryableDiscovery: Boolean
        get() = approvalState != ArtistEnrichmentUnitApproval.DISMISSED &&
            approvalState != ArtistEnrichmentUnitApproval.DEFERRED && (
                retryableDiscoveryError ||
                    classification == ArtistIdentityResolutionClass.ERROR_TEMPORAL
                )

    val allRequestedFieldsReady: Boolean
        get() = listOf(bioStatus, portraitStatus, heroStatus)
            .filter { it != ArtistEnrichmentFieldStatus.NOT_REQUESTED && it != ArtistEnrichmentFieldStatus.EXCLUDED }
            .let { active ->
                active.isNotEmpty() && active.all {
                    it == ArtistEnrichmentFieldStatus.READY ||
                        it == ArtistEnrichmentFieldStatus.SKIPPED_CURRENT ||
                        it == ArtistEnrichmentFieldStatus.PROTECTED_MANUAL
                }
            }
}

/** Separated, honest counters distinguishing inventory, identity, downloads, availability & errors. */
data class ArtistEnrichmentProgressSummary(
    val totalCredits: Int = 0,
    val totalAlbums: Int = 0,
    val totalTracks: Int = 0,
    val confirmedIdentities: Int = 0,
    val pendingProposals: Int = 0,
    val pendingProposalCredits: Int = 0,
    val pendingLocalVariants: Int = 0,
    val ambiguousCount: Int = 0,
    val probableCount: Int = 0,
    val noMatchCount: Int = 0,
    val blockedCount: Int = 0,
    val researchErrorCount: Int = 0,
    val retryableDiscoveryCount: Int = 0,
    val decisionCount: Int = 0,
    val localOnlyCount: Int = 0,
    val fieldsReady: Int = 0,
    val fieldsAbsent: Int = 0,
    val fieldsError: Int = 0,
    val fieldsProtectedManual: Int = 0,
    val fieldsPending: Int = 0,
    val completeProfiles: Int = 0,
    val partialProfiles: Int = 0,
    val trackCorroboratedCount: Int = 0,
    val approvalCount: Int = 0,
    val pageClicks: Int = 0,
) {
    companion object {
        fun compute(
            units: List<ArtistEnrichmentUnitState>,
            approvalCount: Int,
            pageClicks: Int = 0,
        ): ArtistEnrichmentProgressSummary {
            val allCredits = units.flatMap { it.credits }.distinct()
            val allAlbums = units.flatMap { it.albumIds }.distinct()
            val allTracks = units.flatMap { it.trackIds }.distinct()
            val confirmed = units.filter {
                it.classification == ArtistIdentityResolutionClass.RESUELTA ||
                    it.approvalState == ArtistEnrichmentUnitApproval.APPLIED
            }
            val proposals = units.filter { it.isReliableProposal }
            val localVariants = units.filter { it.isLocalVariantProposal }
            val reviewDecisions = units.filter { it.isExceptionForReview }
            val retryableDiscoveries = units.count { it.isRetryableDiscovery && !it.deferredDiscovery }
            val allFields = confirmed.flatMap { listOf(it.bioStatus, it.portraitStatus, it.heroStatus) }
                .filter { it != ArtistEnrichmentFieldStatus.NOT_REQUESTED && it != ArtistEnrichmentFieldStatus.EXCLUDED }
            val ready = allFields.count {
                it == ArtistEnrichmentFieldStatus.READY || it == ArtistEnrichmentFieldStatus.SKIPPED_CURRENT ||
                    it == ArtistEnrichmentFieldStatus.PROTECTED_MANUAL
            }
            val complete = confirmed.count { it.allRequestedFieldsReady }
            return ArtistEnrichmentProgressSummary(
                totalCredits = allCredits.size,
                totalAlbums = allAlbums.size,
                totalTracks = allTracks.size,
                confirmedIdentities = confirmed.size,
                pendingProposals = proposals.size,
                pendingProposalCredits = proposals.sumOf { it.credits.size },
                pendingLocalVariants = localVariants.size,
                ambiguousCount = units.count { it.classification == ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO },
                probableCount = units.count { it.classification == ArtistIdentityResolutionClass.PROBABLE },
                noMatchCount = units.count { it.classification == ArtistIdentityResolutionClass.SIN_FUENTE },
                blockedCount = units.count { it.classification == ArtistIdentityResolutionClass.BLOQUEADA },
                researchErrorCount = units.count { it.classification == ArtistIdentityResolutionClass.ERROR_TEMPORAL },
                retryableDiscoveryCount = retryableDiscoveries,
                decisionCount = proposals.size + localVariants.size + reviewDecisions.size,
                localOnlyCount = units.count { it.classification == ArtistIdentityResolutionClass.SOLO_LOCAL },
                fieldsReady = ready,
                fieldsAbsent = allFields.count { it == ArtistEnrichmentFieldStatus.ABSENT },
                fieldsError = allFields.count { it == ArtistEnrichmentFieldStatus.ERROR },
                fieldsProtectedManual = allFields.count { it == ArtistEnrichmentFieldStatus.PROTECTED_MANUAL },
                fieldsPending = allFields.count { it == ArtistEnrichmentFieldStatus.PENDING },
                completeProfiles = complete,
                partialProfiles = (confirmed.size - complete).coerceAtLeast(0),
                trackCorroboratedCount = confirmed.count {
                    it.evidenceLevel == ArtistIdentityEvidenceLevel.TRACK_CORROBORATED
                },
                approvalCount = approvalCount,
                pageClicks = pageClicks,
            )
        }
    }
}

@Serializable
data class ArtistLegacyFieldExclusionReview(
    val libraryId: String,
    val targetKey: String,
    val creditDisplay: String,
    val field: ArtistEnrichmentField,
    val updatedAtMs: Long,
)

/**
 * R5.1.5 P04: Typed commit outcome for Comparator / review decisions so UI closes
 * only when persistence actually succeeded — never unconditionally inside `finally`.
 */
sealed interface ArtistDecisionCommitOutcome {
    data class Persisted(
        val identityId: String? = null,
        val unitId: String? = null,
        val noticeEs: String? = null,
    ) : ArtistDecisionCommitOutcome

    data class Rejected(
        val reasonEs: String,
    ) : ArtistDecisionCommitOutcome

    data class Uncertain(
        val reasonEs: String,
    ) : ArtistDecisionCommitOutcome
}

/**
 * R5.1.5 P01: Result of starting or reusing a strictly scoped MusicBrainz search from Comparator.
 */
sealed interface ArtistScopedDiscoveryOutcome {
    data class Ready(
        val sessionId: String,
        val unitId: String,
        val snapshot: ArtistEnrichmentSessionSnapshot,
        val noticeEs: String? = null,
    ) : ArtistScopedDiscoveryOutcome

    data class Rejected(
        val reasonEs: String,
    ) : ArtistScopedDiscoveryOutcome
}

/**
 * R5.1.5 P05: Explicit conflict descriptor when a non-terminal session overlaps requested
 * `(libraryId, credit)` occurrences under a different mode or scope (`All` vs `One`).
 */
data class ArtistPendingScopeConflict(
    val existingSessionId: String,
    val existingScopeKey: String,
    val existingMode: ArtistEnrichmentRunMode,
    val requestedScopeKey: String,
    val requestedMode: ArtistEnrichmentRunMode,
    val pendingDecisionsCount: Int,
    val reasonEs: String,
)

data class ArtistEnrichmentSessionSnapshot(
    val sessionId: String? = null,
    val scopeKey: String = "",
    val mode: ArtistEnrichmentRunMode = ArtistEnrichmentRunMode.INTELLIGENT,
    val permissions: ArtistEnrichmentPermissions = ArtistEnrichmentPermissions(),
    val status: ArtistEnrichmentSessionStatus = ArtistEnrichmentSessionStatus.IDLE,
    val units: List<ArtistEnrichmentUnitState> = emptyList(),
    val progress: ArtistEnrichmentProgressSummary = ArtistEnrichmentProgressSummary(),
    val noticeEs: String? = null,
    val quotaRetryAtMs: Long = 0L,
    val activeQuotaProviderEs: String? = null,
    val deferredTasksCount: Int = 0,
    val consentExpiresAtMs: Long = 0L,
    val workerGeneration: Long = 0L,
    val activeUnitName: String? = null,
    val isBusy: Boolean = false,
    val requiresConsentRenewal: Boolean = false,
    val requiresScopeReapproval: Boolean = false,
    val foreignLibraryRejected: Boolean = false,
    val catalogRevision: Long = 0L,
    val selectionEpoch: Long = 0L,
    val pendingLegacyExclusions: List<ArtistLegacyFieldExclusionReview> = emptyList(),
    val pendingScopeConflict: ArtistPendingScopeConflict? = null,
) {
    val reliableProposals: List<ArtistEnrichmentUnitState> get() = units.filter { it.isReliableProposal }
    val localVariantProposals: List<ArtistEnrichmentUnitState> get() = units.filter { it.isLocalVariantProposal }
    val reviewUnits: List<ArtistEnrichmentUnitState> get() = units.filter { it.isExceptionForReview }
    val deferredUnits: List<ArtistEnrichmentUnitState> get() = units.filter { it.isDeferredDecision }
    val retryableDiscoveryUnits: List<ArtistEnrichmentUnitState> get() = units.filter { it.isRetryableDiscovery }
    val confirmedUnits: List<ArtistEnrichmentUnitState>
        get() = units.filter {
            it.classification == ArtistIdentityResolutionClass.RESUELTA ||
                it.approvalState == ArtistEnrichmentUnitApproval.APPLIED
        }
}

/** Optional IOException carrying a provider-requested retry delay for quota/429 handling (E62 / R514-AUD01). */
class ArtistProviderQuotaException(
    val retryAfterMs: Long,
    message: String = "Proveedor solicitó espera temporal",
    val providerScopeKey: String = ArtistProviderQuotaScope.MusicBrainz.key,
    val providerHost: String? = null,
    val statusCode: Int = 429,
) : java.io.IOException(message) {
    val providerScope: ArtistProviderQuotaScope
        get() = providerHost?.let { ArtistProviderQuotaScope.forHost(it) }
            ?: ArtistProviderQuotaScope.fromKey(providerScopeKey)
}

/** Explicit storage-exhaustion marker so the coordinator pauses cleanly without fake success (E63). */
class ArtistStorageExhaustedException(
    message: String = "Espacio insuficiente para guardar datos o imágenes",
) : java.io.IOException(message)
