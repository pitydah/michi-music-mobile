package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.SignalEvidenceType

/**
 * R3.1 ST-P04: Deterministic phase & eligibility test for Neon Flow (128 dp pattern, 60 dp/s).
 */
class SignalTruthNeonFlowPhaseTest {
    private val patternDp = 128f
    private val speedDpPerSec = 60f

    private fun phaseAtMs(ms: Long): Float = ((ms / 1000f) * speedDpPerSec) % patternDp

    @Test fun deterministicPhaseWrapsAt128Dp() {
        val p0 = phaseAtMs(0L)
        val p250 = phaseAtMs(250L)
        val p500 = phaseAtMs(500L)
        val p1000 = phaseAtMs(1000L)
        val p2134 = phaseAtMs(2134L)

        assertEquals(0.0f, p0, 1e-4f)
        assertEquals(15.0f, p250, 1e-4f)
        assertEquals(30.0f, p500, 1e-4f)
        assertEquals(60.0f, p1000, 1e-4f)
        // 2134 ms * 60 dp/s = 128.04 dp -> wraps cleanly to 0.04 dp!
        assertEquals(0.04f, p2134, 1e-2f)

        // Peak at u = 0.30 (38.4 dp downstream of phase)
        val peak = SignalTruthFlowModel.pulseIntensity(0f, 38.4f, p0, patternDp)
        assertEquals(1.0f, peak, 1e-4f)
        // Same peak shifts to 38.4 + 30.0 = 68.4 dp at t = 500 ms
        val peakAt500 = SignalTruthFlowModel.pulseIntensity(0f, 68.4f, p500, patternDp)
        assertEquals(1.0f, peakAt500, 1e-4f)
        // Pattern wraps seamlessly across 2134 ms
        val wrapped = SignalTruthFlowModel.pulseIntensity(0f, 38.44f, p2134, patternDp)
        assertEquals(1.0f, wrapped, 1e-2f)
    }

    @Test fun inactivePlaybackAndUnaccreditedEdgesStayStatic() {
        val src = SignalStageUi("main:source", "main", "Archivo", "FLAC", SignalEvidenceType.DECLARED, "local", 0L)
        val dec = SignalStageUi("main:decode", "main", "PCM", "48 kHz", SignalEvidenceType.OBSERVED, "local", 0L, flowAccredited = true)
        val cfg = SignalStageUi("main:peq", "main", "PEQ", "Solicitado", SignalEvidenceType.CONFIGURED, "local", 0L)
        val unk = SignalStageUi("main:physical", "main", "DAC", "Sin medir", SignalEvidenceType.UNKNOWN, "local", 0L)
        val graph = SignalGraphUi(
            ownerKey = "owner",
            destination = SignalDestination.LOCAL,
            nodes = listOf(src, dec, cfg, unk),
            edges = listOf(
                SignalEdgeUi("main:source", "main:decode", "main"),
                SignalEdgeUi("main:decode", "main:peq", "main"),
                SignalEdgeUi("main:peq", "main:physical", "main"),
            ),
        )
        assertTrue(SignalTruthFlowModel.eligibleEdges(graph, playbackActive = false).isEmpty())
        val active = SignalTruthFlowModel.eligibleEdges(graph, playbackActive = true)
        assertEquals(setOf("main:source" to "main:decode"), active)
    }

    @Test fun invalidGeometryInputsReturnZeroIntensity() {
        assertEquals(0f, SignalTruthFlowModel.pulseIntensity(Float.NaN, 0f, 0f, patternDp), 0f)
        assertEquals(0f, SignalTruthFlowModel.pulseIntensity(0f, 0f, 0f, 0f), 0f)
        assertEquals(0f, SignalTruthFlowModel.pulseIntensity(0f, 0f, 0f, -10f), 0f)
    }
}
