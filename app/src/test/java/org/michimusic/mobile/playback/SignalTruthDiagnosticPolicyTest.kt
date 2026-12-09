package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.DspPipelineStatus
import org.michimusic.core.models.SignalFormat

class SignalTruthDiagnosticPolicyTest {
    private val pcm = SignalFormat("pcm_s16le", 16, 44100, 2)
    private val sink = SignalFormat("AudioTrack_PCM", 16, 48000, 2)

    @Test fun missingTimestampCannotExplainConversion() {
        assertNull(SignalTruthDiagnosticPolicy.conversionSummary(
            AudioSignalObservation(decodedFormat = pcm, outputConfig = sink,
                decodedObservedAtMs = 100L, outputObservedAtMs = 0L)))
    }

    @Test fun differingRatesDoNotInventConverterOrDacClock() {
        val explanation = SignalTruthDiagnosticPolicy.conversionSummary(
            AudioSignalObservation(decodedFormat = pcm, outputConfig = sink,
                decodedObservedAtMs = 100L, outputObservedAtMs = 101L))!!
        assertTrue(explanation.contains("44100 Hz"))
        assertTrue(explanation.contains("48000 Hz"))
        assertTrue(explanation.contains("no está verificado"))
        assertFalse(explanation.contains("SRC de Android"))
    }

    @Test fun identicalRatesDoNotMeanBitPerfect() {
        val explanation = SignalTruthDiagnosticPolicy.conversionSummary(
            AudioSignalObservation(decodedFormat = pcm, outputConfig = pcm,
                decodedObservedAtMs = 100L, outputObservedAtMs = 100L))!!
        assertTrue(explanation.contains("No demuestra identidad de muestras"))
    }

    @Test fun zeroClipWithoutReceiptIsUnmeasured() {
        assertEquals(SignalTruthClipState.NOT_MEASURED,
            SignalTruthDiagnosticPolicy.upstreamClipState(DspPipelineStatus()))
        assertEquals(SignalTruthClipState.NOT_MEASURED,
            SignalTruthDiagnosticPolicy.peqClipState(DspPipelineStatus(headphonePeqActive = true,
                headphoneFramesProcessed = 100L)))
    }

    @Test fun pcmClipStatesRequireReceiptAndFrames() {
        val measured = DspPipelineStatus(replayGainPcmObserved = true, replayGainFramesProcessed = 512L)
        assertEquals(SignalTruthClipState.NOT_DETECTED_IN_MEASURED_WINDOW,
            SignalTruthDiagnosticPolicy.upstreamClipState(measured))
        assertEquals(SignalTruthClipState.DETECTED,
            SignalTruthDiagnosticPolicy.upstreamClipState(measured.copy(upstreamPcmClipSamples = 2)))
    }

    @Test fun preampOnlyReceiptsReportClippingWithoutReplayGain() {
        val measured = DspPipelineStatus(isReplayGainActive = false, preampAppliedDb = 9f,
            upstreamPcmObserved = true, upstreamPcmFramesProcessed = 128L,
            upstreamPcmClipSamples = 3L)
        assertEquals(SignalTruthClipState.DETECTED,
            SignalTruthDiagnosticPolicy.upstreamClipState(measured))
        assertTrue(SignalTruthDiagnosticPolicy.processingSummary(measured, false).contains("3 recortes"))
    }

    @Test fun preampOnlyZeroClipsRequireFrames() {
        val noFrames = DspPipelineStatus(isReplayGainActive = false, preampAppliedDb = 3f,
            upstreamPcmObserved = true, upstreamPcmFramesProcessed = 0L)
        assertEquals(SignalTruthClipState.NOT_MEASURED,
            SignalTruthDiagnosticPolicy.upstreamClipState(noFrames))
        assertEquals(SignalTruthClipState.NOT_DETECTED_IN_MEASURED_WINDOW,
            SignalTruthDiagnosticPolicy.upstreamClipState(noFrames.copy(upstreamPcmFramesProcessed = 55L)))
    }

    @Test fun peqClipHasItsOwnRevisionBoundary() {
        val valid = DspPipelineStatus(headphonePeqActive = true,
            headphonePeqAppliedRevision = 7L, headphonePeqObservedAtMs = 100L,
            headphoneFramesProcessed = 2048L)
        assertEquals(SignalTruthClipState.NOT_DETECTED_IN_MEASURED_WINDOW,
            SignalTruthDiagnosticPolicy.peqClipState(valid))
        assertEquals(SignalTruthClipState.DETECTED,
            SignalTruthDiagnosticPolicy.peqClipState(valid.copy(headphoneClipSamples = 3)))
        assertEquals(SignalTruthClipState.NOT_MEASURED,
            SignalTruthDiagnosticPolicy.peqClipState(valid.copy(headphonePeqObservedAtMs = 0L)))
    }

    @Test fun noActiveDspDoesNotInventClippingDiagnostic() {
        assertEquals("", SignalTruthDiagnosticPolicy.processingSummary(DspPipelineStatus(), false))
        assertEquals("", SignalTruthDiagnosticPolicy.processingSummary(DspPipelineStatus(), true))
    }

    @Test fun remoteStreamDoesNotShowLocalPeqClipping() {
        val dsp = DspPipelineStatus(headphonePeqActive = true, headphonePeqAppliedRevision = 5L,
            headphonePeqObservedAtMs = 10L, headphoneFramesProcessed = 12L,
            headphoneClipSamples = 2L)
        val text = SignalTruthDiagnosticPolicy.processingSummary(dsp, true)
        assertFalse(text.contains("Se contaron 2 recortes en PEQ"))
    }
}
