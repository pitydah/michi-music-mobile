package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.DspPipelineStatus
import org.michimusic.core.models.SignalEvidenceType
import org.michimusic.core.models.EvidenceAuthority
import org.michimusic.core.models.EvidenceState
import org.michimusic.core.models.SignalTruthEpoch
import org.michimusic.core.models.SignalTruthEvidenceStage
import org.michimusic.core.models.SignalTruthReceipt
import org.michimusic.core.models.SignalTruthRuntimeEvidenceGate

class SignalTruthR26PostDspGraphTest {
    private val epoch = SignalTruthEpoch(
        playbackSessionId = "session", trackGeneration = 5L, decoderGeneration = 8L,
        audioTrackGeneration = 1L, routeGeneration = 2L, endpointId = "local_phone",
        mediaEpoch = 8L, sourceId = SignalTruthRuntimeEvidenceGate.sourceOwnerId("saf"),
        queueEntryId = "row-8",
    )
    private val measured = AudioSignalObservation(
        trackIdentity = "song-1", trackSourceId = "saf", trackGeneration = 5L,
        audioTrackGeneration = 1L, routeGeneration = 2L, mediaEpoch = 8L,
        evidenceEpoch = epoch,
        evidenceReceipts = listOf(
            SignalTruthReceipt(epoch, SignalTruthEvidenceStage.POST_DSP_PCM,
                EvidenceAuthority.PCM_PROCESSOR, EvidenceState.OBSERVED,
                1500L, 4500L, "observed post-DSP PCM"),
            SignalTruthReceipt(epoch, SignalTruthEvidenceStage.PCM_PROCESSOR,
                EvidenceAuthority.PCM_PROCESSOR, EvidenceState.OBSERVED,
                1500L, 4500L, "observed PCM tap"),
        ),
        dspStatus = DspPipelineStatus(
            postDspPcmObserved = true, postDspMediaEpoch = 8L,
            postDspFramesProcessed = 4800L, postDspPeakSinceEpochDbfs = -0.7f,
            postDspNonFiniteSamples = 1L, postDspObservedAtElapsedMs = 1500L,
        ),
    )
    private fun graph(destination: SignalDestination, observation: AudioSignalObservation = measured) =
        SignalTruthGraphProjector.project(emptyList(), observation, destination, "owner/epoch/entry",
            nowElapsedMs = 1600L)

    @Test fun localGraphShowsMeasuredPostDspBeforeAudioTrack() {
        val g = graph(SignalDestination.LOCAL)
        val ids = g.nodes.map { it.stableId }
        assertTrue(ids.contains("main:post-dsp-pcm"))
        assertTrue(ids.indexOf("main:post-dsp-pcm") < ids.indexOf("main:audio-track"))
        assertTrue(g.nodes.single { it.stableId == "main:post-dsp-pcm" }
            .summary.contains("muestras float no finitas"))
        assertEquals(SignalEvidenceType.OBSERVED,
            g.nodes.single { it.stableId == "main:post-dsp-pcm" }.evidenceType)
    }
    @Test fun rtpSenderNeverInheritsPcmFromLocalHeadphoneOutput() {
        assertFalse(graph(SignalDestination.MICHI_STREAM).nodes.any { it.stableId == "main:post-dsp-pcm" })
    }
    @Test fun remoteHostHasNoPhonePcmTelemetry() {
        assertFalse(graph(SignalDestination.REMOTE_HOST).nodes.any { it.stableId == "main:post-dsp-pcm" })
    }
    @Test fun graphWithoutProducerReceiptCannotDisplayInventedPcm() {
        val invalid = measured.copy(evidenceReceipts = emptyList())
        assertFalse(graph(SignalDestination.LOCAL, invalid).nodes.any { it.stableId == "main:post-dsp-pcm" })
    }
    @Test fun invalidatedOrWrongMediaEpochNeverDrawsPostDsp() {
        assertFalse(graph(SignalDestination.LOCAL, measured.copy(
            dspStatus = measured.dspStatus.copy(postDspPcmObserved = false))).nodes.any {
                it.stableId == "main:post-dsp-pcm" })
        assertFalse(graph(SignalDestination.LOCAL, measured.copy(mediaEpoch = 9L)).nodes.any {
            it.stableId == "main:post-dsp-pcm" })
    }
}
