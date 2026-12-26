package org.michimusic.mobile.ui.screens

import org.michimusic.data.repository.DiagnosticCoverage
import org.michimusic.data.repository.LibraryReferenceReconciler.LibraryIntegrityReport
import org.michimusic.data.repository.MusicRootStamp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Explicit state machine for the DiagnosticsScreen library integrity card (R22-03).
 *
 * Guarantees:
 * - Analysis running, complete, partial, historical/stale, permission denied, and error
 *   are mutually exclusive states.
 * - A failing re-run NEVER leaves a previous report rendered as current/vigente: it is
 *   demoted to [Historical] with export disabled.
 * - Export is allowed ONLY when the state is [Complete] or [Partial], root stamp and
 *   revision still match, and the report is fresh within [MAX_FRESH_AGE_MS].
 */
sealed interface LibraryIntegrityUiState {
    data object Idle : LibraryIntegrityUiState

    data class Analyzing(
        val previousHistorical: Historical? = null,
    ) : LibraryIntegrityUiState

    data class Complete(
        val report: LibraryIntegrityReport,
        val capturedRevision: Long,
        val capturedStamp: MusicRootStamp,
    ) : LibraryIntegrityUiState

    data class Partial(
        val report: LibraryIntegrityReport,
        val capturedRevision: Long,
        val capturedStamp: MusicRootStamp,
    ) : LibraryIntegrityUiState

    data class Historical(
        val report: LibraryIntegrityReport,
        val reasonEs: String,
        val isExpired: Boolean = false,
    ) : LibraryIntegrityUiState

    data class PermissionDenied(
        val messageEs: String,
        val previousHistorical: Historical? = null,
    ) : LibraryIntegrityUiState

    data class Error(
        val messageEs: String,
        val previousHistorical: Historical? = null,
    ) : LibraryIntegrityUiState

    companion object {
        const val MAX_FRESH_AGE_MS: Long = 5 * 60 * 1_000L
        const val EXPIRED_REASON_ES: String = "informe vencido"
        const val REANALYSIS_REQUIRED_ES: String =
            "Se requiere un nuevo análisis para exportar un informe vigente."
    }
}

internal fun LibraryIntegrityUiState.Historical.statusLabelEs(): String =
    if (isExpired) "Histórico — $reasonEs" else "Histórico (no vigente) · $reasonEs"

internal fun LibraryIntegrityUiState.previousHistoricalOrDemote(
    reasonEs: String,
    isExpired: Boolean = false,
): LibraryIntegrityUiState.Historical? = when (this) {
    is LibraryIntegrityUiState.Complete -> LibraryIntegrityUiState.Historical(report, reasonEs, isExpired)
    is LibraryIntegrityUiState.Partial -> LibraryIntegrityUiState.Historical(report, reasonEs, isExpired)
    is LibraryIntegrityUiState.Historical -> this
    is LibraryIntegrityUiState.Analyzing -> previousHistorical
    is LibraryIntegrityUiState.PermissionDenied -> previousHistorical
    is LibraryIntegrityUiState.Error -> previousHistorical
    LibraryIntegrityUiState.Idle -> null
}

internal fun LibraryIntegrityUiState.onAnalysisStarted(): LibraryIntegrityUiState =
    LibraryIntegrityUiState.Analyzing(
        previousHistorical = previousHistoricalOrDemote("Análisis anterior (no vigente durante nueva lectura)"),
    )

internal fun LibraryIntegrityUiState.onAnalysisSucceeded(
    report: LibraryIntegrityReport,
    capturedRevision: Long,
    capturedStamp: MusicRootStamp,
    nowMs: Long = System.currentTimeMillis(),
    maxAgeMs: Long = LibraryIntegrityUiState.MAX_FRESH_AGE_MS,
): LibraryIntegrityUiState {
    val candidate = when (report.coverage) {
        DiagnosticCoverage.COMPLETE -> LibraryIntegrityUiState.Complete(report, capturedRevision, capturedStamp)
        DiagnosticCoverage.PARTIAL, DiagnosticCoverage.EMPTY ->
            LibraryIntegrityUiState.Partial(report, capturedRevision, capturedStamp)
        DiagnosticCoverage.PERMISSION_DENIED -> LibraryIntegrityUiState.PermissionDenied(
            messageEs = "Permiso de lectura de audio no concedido.",
            previousHistorical = previousHistoricalOrDemote("Reemplazado por permiso denegado"),
        )
        DiagnosticCoverage.ERROR -> LibraryIntegrityUiState.Error(
            messageEs = "No se pudo completar el análisis de la biblioteca.",
            previousHistorical = previousHistoricalOrDemote("Reemplazado por error de lectura"),
        )
        DiagnosticCoverage.UNKNOWN -> LibraryIntegrityUiState.Error(
            messageEs = "No se pudo verificar la cobertura de la biblioteca.",
            previousHistorical = previousHistoricalOrDemote("Reemplazado por cobertura no verificable"),
        )
    }
    return candidate.reconcileValidity(
        liveRevision = capturedRevision,
        liveStamp = capturedStamp,
        nowMs = nowMs,
        maxAgeMs = maxAgeMs,
    )
}

internal fun LibraryIntegrityUiState.onAnalysisFailed(
    isPermissionDenied: Boolean,
    messageEs: String,
): LibraryIntegrityUiState {
    val demoted = previousHistoricalOrDemote("Reemplazado por fallo en nuevo análisis")
    return if (isPermissionDenied) {
        LibraryIntegrityUiState.PermissionDenied(messageEs = messageEs, previousHistorical = demoted)
    } else {
        LibraryIntegrityUiState.Error(messageEs = messageEs, previousHistorical = demoted)
    }
}

internal fun LibraryIntegrityUiState.onRootInvalidated(): LibraryIntegrityUiState = when (this) {
    is LibraryIntegrityUiState.Complete ->
        LibraryIntegrityUiState.Historical(report, "Obsoleto por cambio de raíz")
    is LibraryIntegrityUiState.Partial ->
        LibraryIntegrityUiState.Historical(report, "Obsoleto por cambio de raíz")
    is LibraryIntegrityUiState.Historical ->
        if (isExpired) copy(reasonEs = "Obsoleto por cambio de raíz", isExpired = false) else this
    is LibraryIntegrityUiState.Analyzing ->
        previousHistorical?.copy(reasonEs = "Obsoleto por cambio de raíz", isExpired = false) ?: LibraryIntegrityUiState.Idle
    is LibraryIntegrityUiState.PermissionDenied ->
        previousHistorical?.copy(reasonEs = "Obsoleto por cambio de raíz", isExpired = false) ?: LibraryIntegrityUiState.Idle
    is LibraryIntegrityUiState.Error ->
        previousHistorical?.copy(reasonEs = "Obsoleto por cambio de raíz", isExpired = false) ?: LibraryIntegrityUiState.Idle
    LibraryIntegrityUiState.Idle -> LibraryIntegrityUiState.Idle
}

internal fun LibraryIntegrityUiState.remainingFreshnessMs(
    nowMs: Long = System.currentTimeMillis(),
    maxAgeMs: Long = LibraryIntegrityUiState.MAX_FRESH_AGE_MS,
): Long? {
    val capturedAtMs = when (this) {
        is LibraryIntegrityUiState.Complete -> report.capturedAtMs
        is LibraryIntegrityUiState.Partial -> report.capturedAtMs
        else -> return null
    }
    if (capturedAtMs <= 0L || maxAgeMs < 0L) return 0L
    val ageMs = nowMs - capturedAtMs
    if (ageMs < 0L || ageMs > maxAgeMs) return 0L
    val delta = maxAgeMs - ageMs
    return if (delta == Long.MAX_VALUE) Long.MAX_VALUE else delta + 1L
}

internal fun LibraryIntegrityUiState.reconcileValidity(
    liveRevision: Long,
    liveStamp: MusicRootStamp?,
    nowMs: Long = System.currentTimeMillis(),
    maxAgeMs: Long = LibraryIntegrityUiState.MAX_FRESH_AGE_MS,
): LibraryIntegrityUiState = when (this) {
    is LibraryIntegrityUiState.Complete -> when {
        liveStamp == null -> LibraryIntegrityUiState.Historical(
            report = report,
            reasonEs = "autoridad de raíz no disponible",
            isExpired = false,
        )
        capturedRevision != liveRevision || capturedStamp != liveStamp || report.rootStamp != capturedStamp ->
            LibraryIntegrityUiState.Historical(
                report = report,
                reasonEs = "Obsoleto por cambio de raíz",
                isExpired = false,
            )
        report.coverage != DiagnosticCoverage.COMPLETE -> LibraryIntegrityUiState.Historical(
            report = report,
            reasonEs = "cobertura no vigente",
            isExpired = false,
        )
        !isFresh(nowMs, maxAgeMs) -> LibraryIntegrityUiState.Historical(
            report = report,
            reasonEs = LibraryIntegrityUiState.EXPIRED_REASON_ES,
            isExpired = true,
        )
        else -> this
    }
    is LibraryIntegrityUiState.Partial -> when {
        liveStamp == null -> LibraryIntegrityUiState.Historical(
            report = report,
            reasonEs = "autoridad de raíz no disponible",
            isExpired = false,
        )
        capturedRevision != liveRevision || capturedStamp != liveStamp || report.rootStamp != capturedStamp ->
            LibraryIntegrityUiState.Historical(
                report = report,
                reasonEs = "Obsoleto por cambio de raíz",
                isExpired = false,
            )
        report.coverage !in setOf(DiagnosticCoverage.PARTIAL, DiagnosticCoverage.EMPTY) ->
            LibraryIntegrityUiState.Historical(
                report = report,
                reasonEs = "cobertura no vigente",
                isExpired = false,
            )
        !isFresh(nowMs, maxAgeMs) -> LibraryIntegrityUiState.Historical(
            report = report,
            reasonEs = LibraryIntegrityUiState.EXPIRED_REASON_ES,
            isExpired = true,
        )
        else -> this
    }
    else -> this
}

internal fun LibraryIntegrityUiState.isFresh(
    nowMs: Long = System.currentTimeMillis(),
    maxAgeMs: Long = LibraryIntegrityUiState.MAX_FRESH_AGE_MS,
): Boolean {
    val capturedAtMs = when (this) {
        is LibraryIntegrityUiState.Complete -> report.capturedAtMs
        is LibraryIntegrityUiState.Partial -> report.capturedAtMs
        else -> return false
    }
    return capturedAtMs > 0L && maxAgeMs >= 0L && (nowMs - capturedAtMs) in 0L..maxAgeMs
}

internal fun LibraryIntegrityUiState.canExport(
    liveRevision: Long,
    liveStamp: MusicRootStamp?,
    nowMs: Long = System.currentTimeMillis(),
    maxAgeMs: Long = LibraryIntegrityUiState.MAX_FRESH_AGE_MS,
): Boolean = when (reconcileValidity(liveRevision, liveStamp, nowMs, maxAgeMs)) {
    is LibraryIntegrityUiState.Complete,
    is LibraryIntegrityUiState.Partial,
    -> true
    else -> false
}

internal fun LibraryIntegrityUiState.activeReportOrNull(): LibraryIntegrityReport? = when (this) {
    is LibraryIntegrityUiState.Complete -> report
    is LibraryIntegrityUiState.Partial -> report
    else -> null
}

internal fun LibraryIntegrityUiState.historicalReportOrNull(): LibraryIntegrityUiState.Historical? = when (this) {
    is LibraryIntegrityUiState.Historical -> this
    is LibraryIntegrityUiState.Analyzing -> previousHistorical
    is LibraryIntegrityUiState.PermissionDenied -> previousHistorical
    is LibraryIntegrityUiState.Error -> previousHistorical
    else -> null
}

private val DIAGNOSTIC_DATE_FORMAT = ThreadLocal.withInitial {
    SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
}

internal fun formatDiagnosticCapturedTimestamp(capturedAtMs: Long): String {
    if (capturedAtMs <= 0L) return "Sin fecha"
    return DIAGNOSTIC_DATE_FORMAT.get()?.format(Date(capturedAtMs)) ?: "Sin fecha"
}
