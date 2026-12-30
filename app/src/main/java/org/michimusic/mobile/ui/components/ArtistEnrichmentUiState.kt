package org.michimusic.mobile.ui.components

import org.michimusic.mobile.artist.ArtistEnrichmentPermissions
import org.michimusic.mobile.artist.ArtistEnrichmentRunMode
import org.michimusic.mobile.artist.ArtistEnrichmentSessionSnapshot
import org.michimusic.mobile.artist.ArtistEnrichmentSessionStatus
import org.michimusic.mobile.artist.ArtistEnrichmentUnitState
import org.michimusic.mobile.artist.ArtistVariantHint

/**
 * R5.1.5 E4 §3.1 & §6.1: Canonical 3-destination navigation inside Artist Enrichment.
 * Replaces the previous overlapping Resumen / Identidades / Descargas tabs.
 */
internal enum class ArtistEnrichmentTab(val id: String, val labelEs: String) {
    RESUMEN("resumen", "Resumen"),
    REVISAR("revisar", "Revisar"),
    RESULTADOS("resultados", "Resultados"),
}

internal enum class ArtistEnrichmentPrimaryActionKind {
    START_ANALYSIS,
    START_IDENTIFY_ONLY,
    SELECT_AT_LEAST_ONE_FIELD,
    VIEW_QUOTA_WAIT,
    RESUME_PENDING,
    RETRY_FAILED_DISCOVERY,
    REVIEW_DECISIONS,
    RENEW_CONSENT,
    REVIEW_SCOPE_CHANGE,
    RUNNING,
    VIEW_RESULTS,
    START_NEW_AFTER_CANCEL,
}

/**
 * Pure UI state projection for Artist Enrichment R5.1.5 E4.
 * Strictly separates automated queue/waits/retryable errors from human decisions
 * without string-matching presentation labels.
 */
internal data class ArtistEnrichmentUiProjection(
    val decisionCount: Int,
    val reliableProposals: List<ArtistEnrichmentUnitState>,
    val localVariantProposals: List<ArtistEnrichmentUnitState>,
    val reviewDecisions: List<ArtistEnrichmentUnitState>,
    val deferredDecisions: List<ArtistEnrichmentUnitState>,
    val retryableDiscoveryUnits: List<ArtistEnrichmentUnitState>,
    val confirmedResults: List<ArtistEnrichmentUnitState>,
    val primaryAction: ArtistEnrichmentPrimaryActionKind,
    val primaryActionLabelEs: String,
    val primaryActionEnabled: Boolean,
    val evaluatedCreditsCount: Int,
    val eligibleCreditsCount: Int,
    val pendingQueriesCount: Int,
    val isWaitingQuota: Boolean,
    val hasCompletedSession: Boolean,
    val hasActiveOrPausedSession: Boolean,
)

internal fun ArtistEnrichmentRunMode.userLabelEs(): String = when (this) {
    ArtistEnrichmentRunMode.INTELLIGENT -> "Analizar biblioteca"
    ArtistEnrichmentRunMode.IDENTIFY -> "Identificar artistas"
    ArtistEnrichmentRunMode.UNIFY -> "Organizar variantes"
    ArtistEnrichmentRunMode.DOWNLOAD -> "Completar información"
    ArtistEnrichmentRunMode.UPDATE -> "Actualizar información"
    ArtistEnrichmentRunMode.REPAIR -> "Reparar datos e imágenes"
    ArtistEnrichmentRunMode.COMPLETE_NEW -> "Analizar artistas nuevos"
}

internal fun projectArtistEnrichmentUi(
    snapshot: ArtistEnrichmentSessionSnapshot,
    mode: ArtistEnrichmentRunMode,
    permissions: ArtistEnrichmentPermissions,
    variantHints: List<ArtistVariantHint>,
    hasCatalogueTasks: Boolean,
    nowMs: Long = System.currentTimeMillis(),
): ArtistEnrichmentUiProjection {
    val reliable = snapshot.reliableProposals
    val localVariants = snapshot.localVariantProposals
    val reviewDecisions = snapshot.reviewUnits.filter {
        it.classification != org.michimusic.mobile.artist.ArtistIdentityResolutionClass.SIN_FUENTE
    }
    val deferred = snapshot.deferredUnits
    val retryable = snapshot.retryableDiscoveryUnits.filter {
        !it.deferredDiscovery && it.approvalState != org.michimusic.mobile.artist.ArtistEnrichmentUnitApproval.DEFERRED
    }
    val confirmed = snapshot.confirmedUnits

    val sessionActive = snapshot.status in setOf(
        ArtistEnrichmentSessionStatus.PLANNING,
        ArtistEnrichmentSessionStatus.RUNNING,
        ArtistEnrichmentSessionStatus.AWAITING_APPROVAL,
        ArtistEnrichmentSessionStatus.PAUSED_NETWORK,
        ArtistEnrichmentSessionStatus.PAUSED_QUOTA,
        ArtistEnrichmentSessionStatus.PAUSED_STORAGE,
        ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED,
    )
    val completed = snapshot.status == ArtistEnrichmentSessionStatus.COMPLETED &&
        reliable.isEmpty() && localVariants.isEmpty() && reviewDecisions.isEmpty() &&
        snapshot.pendingLegacyExclusions.isEmpty() && retryable.isEmpty()

    val legacyCount = snapshot.pendingLegacyExclusions.size
    val variantDecisionCount = if (snapshot.sessionId == null) variantHints.size else 0
    val decisionCount = reliable.size + localVariants.size + reviewDecisions.size + legacyCount + variantDecisionCount

    val eligibleUnits = snapshot.units.filter { !it.sourceReadOnly && it.hasVerifiedLocalOwner }
    val evaluatedCount = eligibleUnits.count { u ->
        !u.deferredDiscovery &&
            !u.retryableDiscoveryError &&
            !(u.classification == org.michimusic.mobile.artist.ArtistIdentityResolutionClass.BLOQUEADA &&
                u.proposedMbid == null)
    }
    val pendingQueriesCount = if (snapshot.deferredTasksCount > 0) {
        snapshot.deferredTasksCount
    } else {
        eligibleUnits.count { it.deferredDiscovery }
    }
    val isWaitingQuota = snapshot.status == ArtistEnrichmentSessionStatus.PAUSED_QUOTA &&
        snapshot.quotaRetryAtMs > nowMs

    val noFieldsSelected = !permissions.allowBiography && !permissions.allowPortrait && !permissions.allowHero
    val (kind, label, enabled) = when {
        snapshot.isBusy -> Triple(
            ArtistEnrichmentPrimaryActionKind.RUNNING,
            "Análisis en curso…",
            false,
        )
        snapshot.requiresConsentRenewal -> Triple(
            ArtistEnrichmentPrimaryActionKind.RENEW_CONSENT,
            "Revisar permisos y renovar",
            true,
        )
        snapshot.requiresScopeReapproval || snapshot.foreignLibraryRejected -> Triple(
            ArtistEnrichmentPrimaryActionKind.REVIEW_SCOPE_CHANGE,
            "Revisar alcance",
            true,
        )
        isWaitingQuota -> Triple(
            ArtistEnrichmentPrimaryActionKind.VIEW_QUOTA_WAIT,
            "Ver tiempo de espera",
            true,
        )
        snapshot.status == ArtistEnrichmentSessionStatus.PAUSED_QUOTA && snapshot.quotaRetryAtMs <= nowMs -> Triple(
            ArtistEnrichmentPrimaryActionKind.RESUME_PENDING,
            "Continuar pendientes",
            true,
        )
        retryable.isNotEmpty() && snapshot.status == ArtistEnrichmentSessionStatus.PAUSED_NETWORK -> Triple(
            ArtistEnrichmentPrimaryActionKind.RETRY_FAILED_DISCOVERY,
            if (retryable.size == 1) "Reintentar consulta pendiente" else "Reintentar ${retryable.size} consultas",
            true,
        )
        snapshot.status in setOf(
            ArtistEnrichmentSessionStatus.PAUSED_NETWORK,
            ArtistEnrichmentSessionStatus.PAUSED_STORAGE,
        ) -> Triple(
            ArtistEnrichmentPrimaryActionKind.RESUME_PENDING,
            "Continuar pendientes",
            true,
        )
        snapshot.status == ArtistEnrichmentSessionStatus.CANCELLED -> Triple(
            ArtistEnrichmentPrimaryActionKind.START_NEW_AFTER_CANCEL,
            "Iniciar nueva revisión",
            hasCatalogueTasks,
        )
        snapshot.status == ArtistEnrichmentSessionStatus.AWAITING_APPROVAL && decisionCount == 0 && snapshot.sessionId != null -> Triple(
            ArtistEnrichmentPrimaryActionKind.RESUME_PENDING,
            "Continuar pendientes",
            true,
        )
        decisionCount > 0 && snapshot.sessionId != null && snapshot.status in setOf(
            ArtistEnrichmentSessionStatus.AWAITING_APPROVAL,
            ArtistEnrichmentSessionStatus.COMPLETED,
        ) -> Triple(
            ArtistEnrichmentPrimaryActionKind.REVIEW_DECISIONS,
            if (decisionCount == 1) "Revisar 1 decisión" else "Revisar $decisionCount decisiones",
            true,
        )
        completed -> Triple(
            ArtistEnrichmentPrimaryActionKind.VIEW_RESULTS,
            "Ver resultados",
            true,
        )
        mode == ArtistEnrichmentRunMode.UNIFY -> Triple(
            ArtistEnrichmentPrimaryActionKind.START_ANALYSIS,
            "Buscar variantes locales",
            hasCatalogueTasks,
        )
        mode == ArtistEnrichmentRunMode.IDENTIFY -> Triple(
            ArtistEnrichmentPrimaryActionKind.START_IDENTIFY_ONLY,
            "Identificar artistas",
            hasCatalogueTasks,
        )
        noFieldsSelected && mode in setOf(
            ArtistEnrichmentRunMode.INTELLIGENT,
            ArtistEnrichmentRunMode.COMPLETE_NEW,
        ) -> Triple(
            ArtistEnrichmentPrimaryActionKind.START_IDENTIFY_ONLY,
            "Solo identificar",
            hasCatalogueTasks,
        )
        noFieldsSelected -> Triple(
            ArtistEnrichmentPrimaryActionKind.SELECT_AT_LEAST_ONE_FIELD,
            "Selecciona al menos un campo",
            false,
        )
        else -> Triple(
            ArtistEnrichmentPrimaryActionKind.START_ANALYSIS,
            mode.userLabelEs(),
            hasCatalogueTasks,
        )
    }

    return ArtistEnrichmentUiProjection(
        decisionCount = decisionCount,
        reliableProposals = reliable,
        localVariantProposals = localVariants,
        reviewDecisions = reviewDecisions,
        deferredDecisions = deferred,
        retryableDiscoveryUnits = retryable,
        confirmedResults = confirmed,
        primaryAction = kind,
        primaryActionLabelEs = label,
        primaryActionEnabled = enabled,
        evaluatedCreditsCount = evaluatedCount,
        eligibleCreditsCount = eligibleUnits.size,
        pendingQueriesCount = pendingQueriesCount,
        isWaitingQuota = isWaitingQuota,
        hasCompletedSession = completed,
        hasActiveOrPausedSession = sessionActive,
    )
}
