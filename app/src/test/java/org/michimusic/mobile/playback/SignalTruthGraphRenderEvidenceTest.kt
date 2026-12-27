package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.DspPipelineStatus
import org.michimusic.core.models.SignalEvidenceType
import org.michimusic.core.models.SignalLayer
import org.michimusic.core.models.SignalProvenanceItem

class SignalTruthGraphRenderEvidenceTest {
    private fun layers() = SignalLayer.values().map { layer ->
        SignalProvenanceItem(layer, layer.name, "No observado", SignalEvidenceType.UNKNOWN,
            "local_phone")
    }
    private fun graph(observed: Boolean, frames: Long, pending: Int) =
        SignalTruthGraphProjector.project(
            provenance = layers(),
            observation = AudioSignalObservation(dspStatus = DspPipelineStatus(
                isReplayGainActive = true, replayGainAppliedDb = -6f,
                replayGainPcmObserved = observed, replayGainFramesProcessed = frames,
                replayGainRampPendingFrames = pending,
            )),
            destination = SignalDestination.LOCAL, ownerKey = "track-1/epoch-1",
        )

    @Test fun selectedModeWithoutFramesIsConfiguredNotObserved() {
        val node = graph(false, 0, 0).nodes.single { it.stableId == "main:replaygain" }
        assertEquals(SignalEvidenceType.CONFIGURED, node.evidenceType)
        assertTrue(node.summary.contains("sin recibo PCM"))
    }
    @Test fun firstBufferInFadeCannotAdvertiseCompletedGain() {
        val node = graph(true, 240, 240).nodes.single { it.stableId == "main:replaygain" }
        assertEquals(SignalEvidenceType.CONFIGURED, node.evidenceType)
        assertTrue(node.summary.contains("transición"))
    }
    @Test fun settledCurrentRevisionCanAdvertiseLocalPcmObserved() {
        val node = graph(true, 480, 0).nodes.single { it.stableId == "main:replaygain" }
        assertEquals(SignalEvidenceType.OBSERVED, node.evidenceType)
        assertTrue(node.summary.contains("PCM procesado"))
        assertTrue(node.note!!.contains("no confirma AudioTrack"))
    }
    @Test fun observationFlagWithoutFramesFailsClosed() {
        val node = graph(true, 0, 0).nodes.single { it.stableId == "main:replaygain" }
        assertEquals(SignalEvidenceType.CONFIGURED, node.evidenceType)
    }
    @Test fun externalEndpointNeverInheritsLocalPcmProcessing() {
        val g = SignalTruthGraphProjector.project(layers(),
            AudioSignalObservation(dspStatus = DspPipelineStatus(
                isReplayGainActive = true, replayGainPcmObserved = true,
                replayGainFramesProcessed = 480)), SignalDestination.REMOTE_HOST, "remote")
        assertTrue(g.nodes.none { it.stableId == "main:replaygain" })
    }
    @Test fun streamReceiverAndPhysicalDacRemainUnverified() {
        val g = SignalTruthGraphProjector.project(layers(), AudioSignalObservation(),
            SignalDestination.MICHI_STREAM, "stream")
        assertEquals(SignalEvidenceType.CONFIGURED,
            g.nodes.single { it.stableId == "rtp:rtp" }.evidenceType)
        assertEquals(SignalEvidenceType.UNKNOWN,
            g.nodes.single { it.stableId == "rtp:physical" }.evidenceType)
    }

    @Test fun observedUnitGainIsPassThroughNotProcessingTransformation() {
        val dsp = DspPipelineStatus(
            isReplayGainActive = true, replayGainAppliedDb = 0f,
            replayGainPcmObserved = true, replayGainFramesProcessed = 483_840L,
        )
        val g = graphWithDsp(dsp)
        val node = g.nodes.single { it.stableId == "main:replaygain" }
        assertEquals(SignalEvidenceType.OBSERVED, node.evidenceType)
        assertFalse(node.effectiveTransformation)
        assertTrue(node.flowAccredited)
        assertFalse(node.summary.contains("PCM procesado"))
        val fourAxis = SignalTruthFourAxisProjector.project(
            AudioSignalObservation(dspStatus = dsp), g,
        )
        assertFalse(fourAxis.processing.value.contains("PCM procesado"))
        assertTrue(fourAxis.processing.value.contains("sin transformación"))
    }

    @Test fun replayGainAllSevenEvidenceCasesStayConsistentWithFourAxis() {
        // 1. OFF / 1x / frames observed via dspRows -> bypass pass-through
        val bypassRows = listOf(
            SignalTruthDspStageProjection.Row(
                "replaygain", "ReplayGain / preamp",
                SignalTruthDspStageProjection.State.OBSERVED,
                "Bypass PCM observado", transforms = false, isBypassed = true,
            ),
        )
        val bypassGraph = SignalTruthGraphProjector.project(
            layers(), AudioSignalObservation(), SignalDestination.LOCAL, "t/1",
            dspStageRows = bypassRows,
        )
        val bypassNode = bypassGraph.nodes.single { it.stableId == "main:replaygain" }
        assertEquals(SignalEvidenceType.OBSERVED, bypassNode.evidenceType)
        assertFalse(bypassNode.effectiveTransformation)
        assertTrue(bypassNode.summary.contains("Bypass PCM observado"))
        assertTrue(SignalTruthFourAxisProjector.project(AudioSignalObservation(), bypassGraph)
            .processing.value.contains("sin transformación"))

        // 2. ON with dspRows CONFIGURED (no PCM receipt) -> never claims Paso PCM / 1x / Bypass
        val configuredRows = listOf(
            SignalTruthDspStageProjection.Row(
                "replaygain", "ReplayGain / preamp",
                SignalTruthDspStageProjection.State.CONFIGURED,
                "TRACK", transforms = false,
            ),
        )
        val configuredDsp = DspPipelineStatus(isReplayGainActive = true, replayGainAppliedDb = 0f)
        val configuredGraph = SignalTruthGraphProjector.project(
            layers(), AudioSignalObservation(dspStatus = configuredDsp), SignalDestination.LOCAL, "t/2",
            dspStageRows = configuredRows,
        )
        val configuredNode = configuredGraph.nodes.single { it.stableId == "main:replaygain" }
        assertEquals(SignalEvidenceType.CONFIGURED, configuredNode.evidenceType)
        assertFalse(configuredNode.effectiveTransformation)
        assertFalse(configuredNode.flowAccredited)
        assertFalse(configuredNode.summary.contains("Paso PCM"))
        assertFalse(configuredNode.summary.contains("1×"))
        assertFalse(configuredNode.summary.contains("Bypass"))
        assertEquals(SignalEvidenceType.CONFIGURED,
            SignalTruthFourAxisProjector.project(AudioSignalObservation(dspStatus = configuredDsp), configuredGraph)
                .processing.evidence)

        // 3. Non-finite gain even with observed flag & frames -> never observed / never 1x / never NaN
        val nanDsp = DspPipelineStatus(
            isReplayGainActive = true, replayGainAppliedDb = Float.NaN,
            replayGainPcmObserved = true, replayGainFramesProcessed = 10_000L,
        )
        val nanGraph = graphWithDsp(nanDsp)
        val nanNode = nanGraph.nodes.single { it.stableId == "main:replaygain" }
        assertEquals(SignalEvidenceType.CONFIGURED, nanNode.evidenceType)
        assertFalse(nanNode.effectiveTransformation)
        assertFalse(nanNode.flowAccredited)
        assertFalse(nanNode.summary.contains("NaN"))
        assertFalse(nanNode.summary.contains("Paso PCM"))
        assertFalse(nanNode.summary.contains("1×"))
        assertEquals(SignalEvidenceType.CONFIGURED,
            SignalTruthFourAxisProjector.project(AudioSignalObservation(dspStatus = nanDsp), nanGraph)
                .processing.evidence)

        // 4. Crossfeed 0.0 observed -> not a transformation
        val ctx = SignalTruthDspStageProjection.Context(
            ownerRevision = 1L, sessionId = "s", mediaEpoch = 1L, queueId = "q",
            trackId = "t", sourceId = "saf", routeGeneration = 1L, routeId = 1,
            routeObservedAt = 100L, profileRevision = 1L, peqRevision = 1L,
            mode = "DSP", audioTrackGeneration = 1L,
        )
        val cfZeroRows = SignalTruthDspStageProjection.project(
            ctx, ctx,
            SignalTruthDspStageProjection.Requests("DSP", "OFF", false, true, 0, false, false),
            SignalTruthDspStageProjection.Facts(
                crossfeed = SignalTruthDspStageProjection.Crossfeed(480L, 0.0, true),
            ),
        )
        assertFalse(cfZeroRows.first { it.id == "crossfeed" }.transforms)
    }

    private fun graphWithDsp(dsp: DspPipelineStatus) = SignalTruthGraphProjector.project(
        provenance = layers(),
        observation = AudioSignalObservation(dspStatus = dsp),
        destination = SignalDestination.LOCAL, ownerKey = "track-1/epoch-1",
    )
}
