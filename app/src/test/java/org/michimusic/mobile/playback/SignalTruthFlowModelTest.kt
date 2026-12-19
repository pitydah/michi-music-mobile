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
        effective: Boolean = evidence == SignalEvidenceType.OBSERVED,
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
    )

    private fun graph(vararg stages: SignalStageUi, edges: List<SignalEdgeUi> = listOf(
        SignalEdgeUi("main:source", "main:decode", "main"),
        SignalEdgeUi("main:decode", "main:audio-track", "main"),
        SignalEdgeUi("main:audio-track", "main:route", "main"),
    )) = SignalGraphUi("owner", SignalDestination.LOCAL, stages.toList(), edges)

    @Test fun pausedPlaybackNeverAnimatesEvenWithObservedEdges() {
        val g = graph(
            stage("main:source", SignalEvidenceType.DECLARED),
            stage("main:decode", SignalEvidenceType.OBSERVED),
            stage("main:audio-track", SignalEvidenceType.OBSERVED),
            stage("main:route", SignalEvidenceType.OBSERVED),
        )
        assertTrue(SignalTruthFlowModel.eligibleEdges(g, playbackActive = false).isEmpty())
        assertEquals(3, SignalTruthFlowModel.eligibleEdges(g, playbackActive = true).size)
    }

    @Test fun unknownConfiguredAndPassThroughDestinationsStayStatic() {
        val g = graph(
            stage("main:source", SignalEvidenceType.DECLARED),
            stage("main:decode", SignalEvidenceType.UNKNOWN),
            stage("main:replaygain", SignalEvidenceType.OBSERVED, effective = false),
            stage("main:audio-track", SignalEvidenceType.CONFIGURED),
            stage("main:route", SignalEvidenceType.OBSERVED),
        )
        val eligible = SignalTruthFlowModel.eligibleEdges(graph = g, playbackActive = true)
        assertFalse(("main:source" to "main:decode") in eligible)
        assertTrue(eligible.none { (_, to) -> to == "main:decode" })
        assertTrue(eligible.none { (_, to) -> to == "main:replaygain" })
        assertTrue(eligible.none { (_, to) -> to == "main:audio-track" })
        assertTrue(eligible.any { (_, to) -> to == "main:route" })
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

        val earlyPeak = generateSequence(0f) { it + 1f }.take(133)
            .maxByOrNull { SignalTruthFlowModel.pulseIntensity(0f, 0f, it, 132f) }!!
        // Peak at local distance d occurs when phase == d modulo the pattern.
        val peakAt40 = generateSequence(0f) { it + 1f }.take(133)
            .first { SignalTruthFlowModel.pulseIntensity(0f, 40f, it, 132f) > 0.999f }
        assertEquals(40f, peakAt40, 0.01f)
        assertTrue(earlyPeak >= 0f)
        assertEquals(0f, SignalTruthFlowModel.pulseIntensity(0f, 0f, 0f, 0f), 0f)
    }

    @Test fun toneSeparatesLossySourceObservedTransformationAndUnknown() {
        assertEquals(SignalFlowTone.LOSSY,
            SignalTruthFlowModel.tone(stage("main:source", SignalEvidenceType.DECLARED,
                summary = "MP3 · 44.1 kHz · 320 kb/s")))
        assertEquals(SignalFlowTone.PRESERVATION,
            SignalTruthFlowModel.tone(stage("main:source", SignalEvidenceType.DECLARED,
                summary = "FLAC · 24 bit · 96 kHz")))
        assertEquals(SignalFlowTone.DSP,
            SignalTruthFlowModel.tone(stage("main:replaygain", SignalEvidenceType.OBSERVED)))
        assertEquals(SignalFlowTone.NEUTRAL,
            SignalTruthFlowModel.tone(stage("main:route", SignalEvidenceType.UNKNOWN)))
    }
}
