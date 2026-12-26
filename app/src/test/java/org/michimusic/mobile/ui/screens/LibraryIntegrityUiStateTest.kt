package org.michimusic.mobile.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.data.repository.DiagnosticCoverage
import org.michimusic.data.repository.DiagnosticOrigin
import org.michimusic.data.repository.GhostTrackProvenanceDiagnostics
import org.michimusic.data.repository.LibraryReferenceReconciler.LibraryIntegrityReport
import org.michimusic.data.repository.MusicRootStamp

class LibraryIntegrityUiStateTest {

    private val stampA = MusicRootStamp("device_music_root", 1L)
    private val stampB = MusicRootStamp("saf_b", 2L)

    private fun report(
        origin: DiagnosticOrigin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
        coverage: DiagnosticCoverage = DiagnosticCoverage.COMPLETE,
        capturedAtMs: Long = 100_000L,
        stagingVerifiable: Boolean = origin == DiagnosticOrigin.MEDIASTORE_PRIMARY,
    ) = LibraryIntegrityReport(
        totalTracks = 5,
        ghostReport = GhostTrackProvenanceDiagnostics.diagnoseRawRows(emptyList()),
        staleFavoriteIds = emptyList(),
        stalePlaylists = emptyList(),
        origin = origin,
        coverage = coverage,
        rootStamp = stampA,
        capturedAtMs = capturedAtMs,
        stagingVerifiable = stagingVerifiable,
        observedLiveRowCount = if (origin == DiagnosticOrigin.MEDIASTORE_PRIMARY) 5 else 0,
        indexOnlyUnverifiedRowCount = if (origin == DiagnosticOrigin.SAF_INDEX_CACHE) 5 else 0,
        includesHiddenRows = coverage == DiagnosticCoverage.COMPLETE,
    )

    @Test
    fun `R22_03_failed_rerun_demotes_prior_complete_report_to_historical_and_disables_export`() {
        val initial = LibraryIntegrityUiState.Idle
            .onAnalysisStarted()
            .onAnalysisSucceeded(report(), capturedRevision = 1L, capturedStamp = stampA)
        assertTrue(initial is LibraryIntegrityUiState.Complete)
        assertTrue(initial.canExport(liveRevision = 1L, liveStamp = stampA, nowMs = 105_000L))

        val analyzing = initial.onAnalysisStarted()
        assertTrue(analyzing is LibraryIntegrityUiState.Analyzing)
        assertNull(analyzing.activeReportOrNull())
        assertNotNull(analyzing.historicalReportOrNull())
        assertFalse(analyzing.canExport(liveRevision = 1L, liveStamp = stampA, nowMs = 105_000L))

        val failed = analyzing.onAnalysisFailed(isPermissionDenied = false, messageEs = "Error de prueba")
        assertTrue(failed is LibraryIntegrityUiState.Error)
        assertNull(failed.activeReportOrNull())
        assertNotNull(failed.historicalReportOrNull())
        assertFalse(failed.canExport(liveRevision = 1L, liveStamp = stampA, nowMs = 105_000L))
    }

    @Test
    fun `R22_03_freshness_root_stamp_and_partial_states_enforce_export_policy`() {
        val complete = LibraryIntegrityUiState.Complete(report(capturedAtMs = 100_000L), 1L, stampA)
        assertTrue(complete.canExport(1L, stampA, nowMs = 100_000L + 60_000L))
        // Stale by age (>5 min) must NOT export
        assertFalse(complete.canExport(1L, stampA, nowMs = 100_000L + 10 * 60_000L))
        // Null live stamp must NOT export
        assertFalse(complete.canExport(1L, null, nowMs = 105_000L))
        // Root change demotes to Historical
        val invalidated = complete.onRootInvalidated()
        assertTrue(invalidated is LibraryIntegrityUiState.Historical)
        assertFalse(invalidated.canExport(2L, stampB, nowMs = 105_000L))

        val safPartial = LibraryIntegrityUiState.Idle
            .onAnalysisSucceeded(report(origin = DiagnosticOrigin.SAF_INDEX_CACHE, coverage = DiagnosticCoverage.PARTIAL), 1L, stampA)
        assertTrue(safPartial is LibraryIntegrityUiState.Partial)
        assertFalse((safPartial as LibraryIntegrityUiState.Partial).report.stagingVerifiable)
        assertEquals(5, safPartial.report.indexOnlyUnverifiedRowCount)
    }

    @Test
    fun `R22_03_permission_denied_and_unknown_coverage_never_export`() {
        val denied = LibraryIntegrityUiState.Idle
            .onAnalysisSucceeded(report(coverage = DiagnosticCoverage.PERMISSION_DENIED), 1L, stampA)
        assertTrue(denied is LibraryIntegrityUiState.PermissionDenied)
        assertFalse(denied.canExport(1L, stampA, nowMs = 105_000L))

        val unknown = LibraryIntegrityUiState.Idle
            .onAnalysisSucceeded(report(coverage = DiagnosticCoverage.UNKNOWN), 1L, stampA)
        assertTrue(unknown is LibraryIntegrityUiState.Error)
        assertFalse(unknown.canExport(1L, stampA, nowMs = 105_000L))
        assertEquals("Sin fecha", formatDiagnosticCapturedTimestamp(0L))
        assertTrue(formatDiagnosticCapturedTimestamp(1_700_000_000_000L).contains("/"))
    }
}
