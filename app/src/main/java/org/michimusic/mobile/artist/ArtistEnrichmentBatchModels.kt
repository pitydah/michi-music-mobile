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

/** Independent per-capability permissions (R5.1 E37, E51). */
data class ArtistEnrichmentPermissions(
    val allowIdentifyPending: Boolean = true,
    val allowSendTitlesForDisambiguation: Boolean = true,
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
) {
    val isReliableProposal: Boolean
        get() = unitKind in setOf(ArtistEnrichmentUnitKind.GROUP_PROPOSAL, ArtistEnrichmentUnitKind.SINGLE_CREDIT) &&
            classification == ArtistIdentityResolutionClass.ALTA_CONFIANZA &&
            approvalState == ArtistEnrichmentUnitApproval.PENDING &&
            (proposedMbid != null ||
                (unitKind == ArtistEnrichmentUnitKind.GROUP_PROPOSAL &&
                    evidenceLevel == ArtistIdentityEvidenceLevel.LOCAL_ONLY))

    val isExceptionForReview: Boolean
        get() = classification in setOf(
            ArtistIdentityResolutionClass.PROBABLE,
            ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO,
            ArtistIdentityResolutionClass.SIN_FUENTE,
            ArtistIdentityResolutionClass.BLOQUEADA,
            ArtistIdentityResolutionClass.ERROR_TEMPORAL,
        ) && approvalState in setOf(
            ArtistEnrichmentUnitApproval.PENDING,
            ArtistEnrichmentUnitApproval.DEFERRED,
            ArtistEnrichmentUnitApproval.NOT_APPLICABLE,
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
    val ambiguousCount: Int = 0,
    val probableCount: Int = 0,
    val noMatchCount: Int = 0,
    val blockedCount: Int = 0,
    val researchErrorCount: Int = 0,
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
                ambiguousCount = units.count { it.classification == ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO },
                probableCount = units.count { it.classification == ArtistIdentityResolutionClass.PROBABLE },
                noMatchCount = units.count { it.classification == ArtistIdentityResolutionClass.SIN_FUENTE },
                blockedCount = units.count { it.classification == ArtistIdentityResolutionClass.BLOQUEADA },
                researchErrorCount = units.count { it.classification == ArtistIdentityResolutionClass.ERROR_TEMPORAL },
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
) {
    val reliableProposals: List<ArtistEnrichmentUnitState> get() = units.filter { it.isReliableProposal }
    val reviewUnits: List<ArtistEnrichmentUnitState> get() = units.filter { it.isExceptionForReview }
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
