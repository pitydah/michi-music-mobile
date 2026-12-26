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
    }
}

internal fun LibraryIntegrityUiState.previousHistoricalOrDemote(
    reasonEs: String,
): LibraryIntegrityUiState.Historical? = when (this) {
    is LibraryIntegrityUiState.Complete -> LibraryIntegrityUiState.Historical(report, reasonEs)
    is LibraryIntegrityUiState.Partial -> LibraryIntegrityUiState.Historical(report, reasonEs)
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
): LibraryIntegrityUiState = when (report.coverage) {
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
    is LibraryIntegrityUiState.Historical -> this
    is LibraryIntegrityUiState.Analyzing ->
        previousHistorical?.copy(reasonEs = "Obsoleto por cambio de raíz") ?: LibraryIntegrityUiState.Idle
    is LibraryIntegrityUiState.PermissionDenied ->
        previousHistorical?.copy(reasonEs = "Obsoleto por cambio de raíz") ?: LibraryIntegrityUiState.Idle
    is LibraryIntegrityUiState.Error ->
        previousHistorical?.copy(reasonEs = "Obsoleto por cambio de raíz") ?: LibraryIntegrityUiState.Idle
    LibraryIntegrityUiState.Idle -> LibraryIntegrityUiState.Idle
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
    return capturedAtMs > 0L && (nowMs - capturedAtMs) in 0L..maxAgeMs
}

internal fun LibraryIntegrityUiState.canExport(
    liveRevision: Long,
    liveStamp: MusicRootStamp?,
    nowMs: Long = System.currentTimeMillis(),
    maxAgeMs: Long = LibraryIntegrityUiState.MAX_FRESH_AGE_MS,
): Boolean {
    if (liveStamp == null) return false
    return when (this) {
        is LibraryIntegrityUiState.Complete ->
            report.coverage == DiagnosticCoverage.COMPLETE &&
                report.rootStamp == capturedStamp &&
                capturedRevision == liveRevision &&
                capturedStamp == liveStamp &&
                isFresh(nowMs, maxAgeMs)
        is LibraryIntegrityUiState.Partial ->
            report.coverage in setOf(DiagnosticCoverage.PARTIAL, DiagnosticCoverage.EMPTY) &&
                report.rootStamp == capturedStamp &&
                capturedRevision == liveRevision &&
                capturedStamp == liveStamp &&
                isFresh(nowMs, maxAgeMs)
        else -> false
    }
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
