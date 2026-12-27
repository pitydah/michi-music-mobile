package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.SignalEvidenceType

/** R02 causal stage projection: each stage keeps its own receipt/revision context. */
class SignalTruthDspStageProjectionTest {
    private val context = SignalTruthDspStageProjection.Context(
        ownerRevision = 4L, sessionId = "s1", mediaEpoch = 8L, queueId = "row-8",
        trackId = "song-1", sourceId = "saf", routeGeneration = 3L, routeId = 11,
        routeObservedAt = 1000L, profileRevision = 5L, peqRevision = 4L,
        mode = "DSP", audioTrackGeneration = 7L,
    )
    private val requests = SignalTruthDspStageProjection.Requests(
        mode = "DSP", replayGain = "TRACK", peq = true, crossfeed = true,
        srcHz = 48_000, dither = true, androidEffects = true,
    )
    private fun facts() = SignalTruthDspStageProjection.Facts(
        gain = SignalTruthDspStageProjection.Gain(480L, 1.2f, 0, false, "TRACK", true),
        mode = SignalTruthDspStageProjection.Mode("DSP", false, SignalTruthDspStageProjection.Gain(
            480L, 1.2f, 0, false, "TRACK", true)),
        peq = SignalTruthDspStageProjection.Peq(480L, 1.5f, false),
        crossfeed = SignalTruthDspStageProjection.Crossfeed(480L, 0.15, true),
        src = SignalTruthDspStageProjection.Src(480L, 44_100, 48_000, "PCM24", 0L),
        quantization = SignalTruthDspStageProjection.Quantization(480L, 24, true, 0L),
        postDspFrames = 480L, postDspPeak = -1.5f,
    )
    private fun rows(f: SignalTruthDspStageProjection.Facts = facts(),
        before: SignalTruthDspStageProjection.Context? = context,
        after: SignalTruthDspStageProjection.Context? = context,
        req: SignalTruthDspStageProjection.Requests = requests) =
        SignalTruthDspStageProjection.project(before, after, req, f)

    @Test fun observedStagesKeepIndependentRowsAndOrder() {
        val rows = rows()
        assertEquals(listOf("mode", "replaygain", "peq", "crossfeed", "src",
            "quantization", "post-dsp", "android-effects"), rows.map { it.id })
        assertTrue(rows.first { it.id == "replaygain" }.state == SignalTruthDspStageProjection.State.OBSERVED)
        assertTrue(rows.first { it.id == "crossfeed" }.detail.contains("15 %"))
        assertTrue(rows.first { it.id == "src" }.detail.contains("44100 → 48000"))
        assertTrue(rows.first { it.id == "quantization" }.detail.contains("con TPDF"))
        assertTrue(rows.first { it.id == "post-dsp" }.state == SignalTruthDspStageProjection.State.OBSERVED)
    }

    @Test fun changedOwnerRouteOrModeRejectsTheWholeIndependentCapture() {
        assertTrue(rows(after = context.copy(routeGeneration = 4L)).isEmpty())
        assertTrue(rows(after = context.copy(mediaEpoch = 9L)).isEmpty())
        assertTrue(rows(before = context.copy(mode = "AUTO")).isEmpty())
        assertTrue(rows(before = null).isEmpty())
    }

    @Test fun bypassAndRampAreNotReportedAsAppliedTarget() {
        val ramping = facts().copy(
            gain = SignalTruthDspStageProjection.Gain(120L, 1.0f, 9, false, "TRACK", true),
            mode = null,
        )
        val rows = rows(ramping)
        val gain = rows.first { it.id == "replaygain" }
        assertTrue(gain.detail.contains("rampa en curso"))
        assertEquals(SignalTruthDspStageProjection.State.CONFIGURED,
            rows.first { it.id == "mode" }.state)
        val bypass = rows(facts().copy(
            gain = SignalTruthDspStageProjection.Gain(120L, 1.0f, 0, true, "OFF", false),
        )).first { it.id == "replaygain" }
        assertTrue(bypass.detail.contains("Bypass PCM observado"))
    }

    @Test fun configuredStagesStayConfiguredWithoutCausalFacts() {
        val rows = rows(SignalTruthDspStageProjection.Facts())
        assertEquals(SignalTruthDspStageProjection.State.CONFIGURED,
            rows.first { it.id == "replaygain" }.state)
        assertEquals(SignalTruthDspStageProjection.State.CONFIGURED,
            rows.first { it.id == "crossfeed" }.state)
        assertEquals(SignalTruthDspStageProjection.State.CONFIGURED,
            rows.first { it.id == "src" }.state)
        assertEquals(SignalTruthDspStageProjection.State.CONFIGURED,
            rows.first { it.id == "quantization" }.state)
        assertFalse(rows.any { it.id == "post-dsp" && it.state == SignalTruthDspStageProjection.State.OBSERVED })
    }

    @Test fun staleOrWrongRateSrcAndWrongEncodingQuantizationAreRejected() {
        val invalid = facts().copy(
            src = SignalTruthDspStageProjection.Src(480L, 44_100, 44_100, "PCM24", 0L),
            quantization = SignalTruthDspStageProjection.Quantization(480L, 32, true, 0L),
        )
        val rows = rows(invalid)
        assertEquals(SignalTruthDspStageProjection.State.CONFIGURED,
            rows.first { it.id == "src" }.state)
        val quant = rows.first { it.id == "quantization" }
        assertEquals(SignalTruthDspStageProjection.State.OBSERVED, quant.state)
        assertTrue(quant.mismatch)
        assertFalse(quant.tpdfApplied)
        assertTrue(quant.detail.contains("TPDF no aplicable en PCM32"))
    }

    @Test fun graphIncludesCausalCrossfeedSrcAndQuantizationStagesInOrder() {
        val graph = SignalTruthGraphProjector.project(
            provenance = emptyList(),
            observation = AudioSignalObservation(),
            destination = SignalDestination.LOCAL,
            ownerKey = "owner",
            dspStageRows = rows(),
        )
        val ids = graph.nodes.map { it.stableId }
        assertTrue(ids.indexOf("main:peq") < ids.indexOf("main:crossfeed"))
        assertTrue(ids.indexOf("main:crossfeed") < ids.indexOf("main:src"))
        assertTrue(ids.indexOf("main:src") < ids.indexOf("main:quantization"))
        assertTrue(ids.indexOf("main:quantization") < ids.indexOf("main:audio-track"))
        assertEquals(SignalEvidenceType.OBSERVED,
            graph.nodes.first { it.stableId == "main:crossfeed" }.evidenceType)
        assertEquals(SignalStageAction.CROSSFEED,
            graph.nodes.first { it.stableId == "main:crossfeed" }.action)
        assertEquals(SignalStageAction.SRC,
            graph.nodes.first { it.stableId == "main:src" }.action)
        assertEquals(SignalStageAction.TPDF,
            graph.nodes.first { it.stableId == "main:quantization" }.action)
        // Stream never inherits local PEQ/crossfeed/SRC/quantization stages.
        val stream = SignalTruthGraphProjector.project(
            provenance = emptyList(), observation = AudioSignalObservation(),
            destination = SignalDestination.MICHI_STREAM, ownerKey = "owner", dspStageRows = rows(),
        )
        assertFalse(stream.nodes.any { it.stableId in setOf(
            "main:peq", "main:crossfeed", "main:src", "main:quantization") })
    }

    @Test fun r31_bypassedNonUnityGainNeverClaimsTransformation() {
        val bypassed = rows(facts().copy(
            gain = SignalTruthDspStageProjection.Gain(240L, 0.5f, 0, true, "TRACK", true),
            mode = null,
        )).first { it.id == "replaygain" }
        assertEquals(SignalTruthDspStageProjection.State.OBSERVED, bypassed.state)
        assertTrue(bypassed.isBypassed)
        assertFalse(bypassed.transforms)
    }

    @Test fun r31_divergentObservedSrcIsSurfacedAsMismatchInsteadOfHidden() {
        val divergent = rows(facts().copy(
            src = SignalTruthDspStageProjection.Src(480L, 44_100, 96_000, "PCM24", 0L),
        )).first { it.id == "src" }
        assertEquals(SignalTruthDspStageProjection.State.OBSERVED, divergent.state)
        assertTrue(divergent.mismatch)
        assertTrue(divergent.detail.contains("difiere de lo solicitado"))
    }

    @Test fun r31_measuredDigitalSilenceIsObservedWithCeroMedidoState() {
        val silence = rows(facts().copy(
            postDspFrames = 960L,
            postDspPeak = null,
            postDspLevelState = org.michimusic.core.models.SignalLevelState.CERO_MEDIDO,
            postDspPeakDbfsDouble = null,
        )).first { it.id == "post-dsp" }
        assertEquals(SignalTruthDspStageProjection.State.OBSERVED, silence.state)
        assertEquals(org.michimusic.core.models.SignalLevelState.CERO_MEDIDO, silence.levelState)
        assertTrue(silence.detail.contains("Silencio"))
    }

    @Test fun r31_invalidFloatLevelNeverRendersMinus120Dbfs() {
        val invalid = rows(facts().copy(
            postDspFrames = 960L,
            postDspPeak = -120f,
            postDspLevelState = org.michimusic.core.models.SignalLevelState.INVALIDO,
            postDspPeakDbfsDouble = null,
        )).first { it.id == "post-dsp" }
        assertEquals(SignalTruthDspStageProjection.State.OBSERVED, invalid.state)
        assertEquals(org.michimusic.core.models.SignalLevelState.INVALIDO, invalid.levelState)
        assertFalse(invalid.detail.contains("-120"))
        assertTrue(invalid.detail.contains("no válida"))
    }

    @Test fun r31_crossfeedWorksIndependentlyOfPeqRequest() {
        val reqNoPeq = requests.copy(peq = false, crossfeed = true)
        val cross = rows(facts().copy(peq = null), req = reqNoPeq).first { it.id == "crossfeed" }
        assertEquals(SignalTruthDspStageProjection.State.OBSERVED, cross.state)
        assertTrue(cross.transforms)
        assertFalse(cross.mismatch)
    }

    @Test fun r31_usbfsActivePreservesPreUsbfsStagesAndOmitsAudioTrack() {
        val g = SignalTruthGraphProjector.project(
            provenance = emptyList(),
            observation = AudioSignalObservation(),
            destination = SignalDestination.LOCAL,
            ownerKey = "owner",
            dspStageRows = rows(),
            usbBackend = SignalTruthUsbBackend(
                active = true, status = "PREPARED", sampleRateHz = 96_000,
                validBits = 24, wireBits = 32, completedFrames = 1024L,
            ),
        )
        val ids = g.nodes.map { it.stableId }
        assertTrue("Expected decode stage before USBFS", "main:decode" in ids)
        assertTrue("Expected usbfs-transport stage", "main:usbfs-transport" in ids)
        assertFalse("Must not emit AudioTrack when USBFS active", "main:audio-track" in ids)
    }
}
