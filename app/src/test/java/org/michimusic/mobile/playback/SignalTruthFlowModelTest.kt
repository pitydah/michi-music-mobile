package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.SignalEvidenceType

class SignalTruthFlowModelTest {
    private fun stage(
        id: String,
        evidence: SignalEvidenceType,
        effective: Boolean = false,
        flowAccredited: Boolean = false,
        alertAnomaly: Boolean = false,
        summary: String = "PCM 16 bit · 44.1 kHz",
    ) = SignalStageUi(
        stableId = id,
        branchId = id.substringBefore(':'),
        label = id.substringAfter(':'),
        summary = summary,
        evidenceType = evidence,
        origin = "local_phone",
        freshnessMs = 100L,
        effectiveTransformation = effective,
        flowAccredited = flowAccredited,
        alertAnomaly = alertAnomaly,
    )

    private fun chainEdges() = listOf(
        SignalEdgeUi("main:source", "main:decode", "main"),
        SignalEdgeUi("main:decode", "main:replaygain", "main"),
        SignalEdgeUi("main:replaygain", "main:audio-track", "main"),
        SignalEdgeUi("main:audio-track", "main:route", "main"),
        SignalEdgeUi("main:route", "main:physical", "main"),
    )

    private fun graph(
        vararg stages: SignalStageUi,
        edges: List<SignalEdgeUi> = chainEdges(),
    ) = SignalGraphUi("owner", SignalDestination.LOCAL, stages.toList(), edges)

    @Test fun pausedPlaybackNeverAnimatesEvenWithObservedEdges() {
        val g = graph(
            stage("main:source", SignalEvidenceType.DECLARED),
            stage("main:decode", SignalEvidenceType.OBSERVED, flowAccredited = true),
            stage("main:replaygain", SignalEvidenceType.OBSERVED, effective = true, flowAccredited = true),
            stage("main:audio-track", SignalEvidenceType.OBSERVED, flowAccredited = true),
            stage("main:route", SignalEvidenceType.OBSERVED, flowAccredited = false),
            stage("main:physical", SignalEvidenceType.UNKNOWN),
        )
        assertTrue(SignalTruthFlowModel.eligibleEdges(g, playbackActive = false).isEmpty())
        val eligible = SignalTruthFlowModel.eligibleEdges(g, playbackActive = true)
        assertTrue(("main:source" to "main:decode") in eligible)
        assertTrue(("main:decode" to "main:replaygain") in eligible)
        assertTrue(("main:replaygain" to "main:audio-track") in eligible)
        // Route observation alone never proves incoming PCM edge flow.
        assertFalse(("main:audio-track" to "main:route") in eligible)
        assertFalse(("main:route" to "main:physical") in eligible)
    }

    @Test fun unknownConfiguredAndUnaccreditedDestinationsStayStaticWhilePassThroughKeepsPreservationTone() {
        val passThroughGraph = graph(
            stage("main:source", SignalEvidenceType.DECLARED, summary = "FLAC · 24 bit · 96 kHz"),
            stage("main:decode", SignalEvidenceType.OBSERVED, flowAccredited = true),
            stage("main:replaygain", SignalEvidenceType.OBSERVED, effective = false, flowAccredited = true),
            stage("main:audio-track", SignalEvidenceType.CONFIGURED, flowAccredited = false),
            stage("main:route", SignalEvidenceType.OBSERVED, flowAccredited = false),
            stage("main:physical", SignalEvidenceType.UNKNOWN),
        )
        val passThroughEligible = SignalTruthFlowModel.eligibleEdges(passThroughGraph, playbackActive = true)
        assertTrue(("main:decode" to "main:replaygain") in passThroughEligible)
        assertEquals(
            SignalFlowTone.PRESERVATION,
            SignalTruthFlowModel.edgeTone(
                passThroughGraph.nodes.single { it.stableId == "main:decode" },
                passThroughGraph.nodes.single { it.stableId == "main:replaygain" },
            ),
        )
        assertFalse(("main:replaygain" to "main:audio-track") in passThroughEligible)
        assertFalse(("main:audio-track" to "main:route") in passThroughEligible)

        val configuredRgGraph = graph(
            stage("main:source", SignalEvidenceType.DECLARED),
            stage("main:decode", SignalEvidenceType.OBSERVED, flowAccredited = true),
            stage("main:replaygain", SignalEvidenceType.CONFIGURED, effective = false, flowAccredited = false),
            stage("main:audio-track", SignalEvidenceType.OBSERVED, flowAccredited = true),
            stage("main:route", SignalEvidenceType.OBSERVED, flowAccredited = false),
            stage("main:physical", SignalEvidenceType.UNKNOWN),
        )
        val configuredEligible = SignalTruthFlowModel.eligibleEdges(configuredRgGraph, playbackActive = true)
        assertFalse(("main:decode" to "main:replaygain") in configuredEligible)
        assertFalse(("main:replaygain" to "main:audio-track") in configuredEligible)
        assertFalse(("main:audio-track" to "main:route") in configuredEligible)
    }

    @Test fun contiguousEdgesSharePhaseAtTheirCommonNode() {
        val edges = listOf(
            SignalEdgeUi("a", "b", "main"),
            SignalEdgeUi("b", "c", "main"),
        )
        val lengths = mapOf(("a" to "b") to 100f, ("b" to "c") to 80f)
        val starts = SignalTruthFlowModel.cumulativeStartDistances(edges, lengths, listOf("a"))
        assertEquals(0f, starts["a" to "b"]!!, 0f)
        assertEquals(100f, starts["b" to "c"]!!, 0f)
        for (phase in listOf(0f, 17f, 64f, 132f, 400f)) {
            val atEnd = SignalTruthFlowModel.pulseIntensity(0f, 100f, phase, 132f)
            val atStart = SignalTruthFlowModel.pulseIntensity(100f, 0f, phase, 132f)
            assertEquals("Continuous phase across edges at phase=$phase", atEnd, atStart, 1e-5f)
        }
    }

    @Test fun branchesInheritForkDistanceAndPulseAdvancesOriginToDestination() {
        val edges = listOf(
            SignalEdgeUi("root", "fork", "main"),
            SignalEdgeUi("fork", "left", "rtp"),
            SignalEdgeUi("fork", "right", "local"),
        )
        val lengths = mapOf(
            ("root" to "fork") to 30f,
            ("fork" to "left") to 20f,
            ("fork" to "right") to 40f,
        )
        val starts = SignalTruthFlowModel.cumulativeStartDistances(edges, lengths, listOf("root"))
        assertEquals(30f, starts["fork" to "left"]!!, 0f)
        assertEquals(30f, starts["fork" to "right"]!!, 0f)

        val peakAt40 = generateSequence(0f) { it + 0.05f }.take(2641)
            .first { SignalTruthFlowModel.pulseIntensity(0f, 40f, it, 132f) > 0.99999f }
        // A-R13 smoothstep profile peaks at u = 0.30 of patternPx (40 - 0.30 * 132 = 0.4px).
        assertEquals(0.4f, peakAt40, 0.1f)
        assertEquals(1.0f, SignalTruthFlowModel.pulseIntensity(0f, 40f, 0.4f, 132f), 1e-4f)
        assertEquals(0.0f, SignalTruthFlowModel.pulseIntensity(0f, 0f, 0f, 100f), 0.001f)
        assertEquals(0.10f, SignalTruthFlowModel.pulseIntensity(0f, 14f, 0f, 100f), 0.005f)
        assertEquals(1.00f, SignalTruthFlowModel.pulseIntensity(0f, 30f, 0f, 100f), 0.005f)
        assertEquals(0.55f, SignalTruthFlowModel.pulseIntensity(0f, 48f, 0f, 100f), 0.005f)
        assertEquals(0.10f, SignalTruthFlowModel.pulseIntensity(0f, 76f, 0f, 100f), 0.005f)
        assertEquals(0f, SignalTruthFlowModel.pulseIntensity(0f, 0f, 0f, 0f), 0f)
    }

    @Test fun toneSeparatesLossyPreservationDspNeutralAndAlert() {
        val lossySource = stage("main:source", SignalEvidenceType.DECLARED,
            summary = "MP3 · 44.1 kHz · 320 kb/s")
        val losslessSource = stage("main:source", SignalEvidenceType.DECLARED,
            summary = "FLAC · 24 bit · 96 kHz")
        val decodeObserved = stage("main:decode", SignalEvidenceType.OBSERVED, flowAccredited = true)
        val audioTrackObserved = stage("main:audio-track", SignalEvidenceType.OBSERVED, flowAccredited = true)
        val routeObserved = stage("main:route", SignalEvidenceType.OBSERVED)
        val peqApplied = stage("main:peq", SignalEvidenceType.OBSERVED, effective = true, flowAccredited = true)
        val configured = stage("main:replaygain", SignalEvidenceType.CONFIGURED)
        val unknown = stage("main:physical", SignalEvidenceType.UNKNOWN)
        val postDspAlert = stage("main:post-dsp-pcm", SignalEvidenceType.OBSERVED,
            flowAccredited = true, alertAnomaly = true)

        assertEquals(SignalFlowTone.LOSSY, SignalTruthFlowModel.tone(lossySource))
        assertEquals(SignalFlowTone.PRESERVATION, SignalTruthFlowModel.tone(losslessSource))
        // R1.5 PNG alignment: decode node stays neutral while audio-track carries preservation cyan.
        assertEquals(SignalFlowTone.NEUTRAL, SignalTruthFlowModel.tone(decodeObserved))
        assertEquals(SignalFlowTone.PRESERVATION, SignalTruthFlowModel.tone(audioTrackObserved))
        // Route observation alone does not accredit flow, so node tone stays neutral.
        assertEquals(SignalFlowTone.NEUTRAL, SignalTruthFlowModel.tone(routeObserved))
        assertEquals(SignalFlowTone.DSP, SignalTruthFlowModel.tone(peqApplied))
        assertEquals(SignalFlowTone.NEUTRAL, SignalTruthFlowModel.tone(configured))
        assertEquals(SignalFlowTone.NEUTRAL, SignalTruthFlowModel.tone(unknown))
        assertEquals(SignalFlowTone.ALERT, SignalTruthFlowModel.tone(postDspAlert))

        assertEquals(SignalFlowTone.LOSSY, SignalTruthFlowModel.edgeTone(lossySource, decodeObserved))
        assertEquals(SignalFlowTone.NEUTRAL, SignalTruthFlowModel.edgeTone(losslessSource, decodeObserved))
        assertEquals(SignalFlowTone.DSP, SignalTruthFlowModel.edgeTone(decodeObserved, peqApplied))
        assertEquals(SignalFlowTone.ALERT, SignalTruthFlowModel.edgeTone(peqApplied, postDspAlert))
    }
}
