package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.michimusic.core.models.*

/** Actual SignalTruthTracker production code + v1 policy and UI consumer (JVM fakes for Android only). */
class SignalTruthRuntimeWiringTest {
    private var tick = 1000L
    private val track = Track("42", title = "Test", sourceId = "saf-a")
    private val pcm = PcmFormat(48000, 2, 16, "pcm_s16le")
    private fun owner(tracker: SignalTruthTracker, mediaEpoch: Long = 10L, occurrence: String = "a:10") {
        tracker.onMediaItemTransitionPending("42", mediaEpoch, "real-service", occurrence)
        tracker.onTrackFileMetadata(track, null, mediaEpoch)
        tracker.setPlaybackActive(true)
    }
    @Test fun livePcmInputProducesOwnerBoundObservedReceiptConsumedByUi() {
        val t = SignalTruthTracker(elapsedClockMs = { tick })
        owner(t)
        t.onPcmFormatDecoded(pcm, 10L, 1L)
        val o = t.observation.value
        assertEquals("a:10", o.evidenceEpoch?.queueEntryId)
        assertEquals("source:5:saf-a", o.evidenceEpoch?.sourceId)
        assertTrue(SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(o, SignalTruthEvidenceStage.PCM_PROCESSOR, tick))
        assertEquals(o.decodedFormat, SignalTruthRuntimeEvidenceGate.filterForPresentation(o, tick).decodedFormat)
    }
    @Test fun actualMetadataIsDeclaredAndCannotBeMistakenForPcm() {
        val t = SignalTruthTracker(elapsedClockMs = { tick })
        owner(t)
        val o = t.observation.value
        assertTrue(o.evidenceReceipts.any { it.stage == SignalTruthEvidenceStage.SOURCE &&
            it.state == EvidenceState.DECLARED })
        assertFalse(SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(o,
            SignalTruthEvidenceStage.PCM_PROCESSOR, tick))
        assertEquals(null, SignalTruthRuntimeEvidenceGate.filterForPresentation(o,tick).decodedFormat)
    }
    @Test fun noServiceOwnerCannotManufacturePcmReceipt() {
        val t = SignalTruthTracker(elapsedClockMs = { tick })
        t.onMediaItemTransitionPending("42", 10L)
        t.onTrackFileMetadata(track, null, 10L)
        t.setPlaybackActive(true)
        t.onPcmFormatDecoded(pcm, 10L, 1L)
        assertEquals(null, t.observation.value.evidenceEpoch)
        assertEquals(null, SignalTruthRuntimeEvidenceGate.filterForPresentation(t.observation.value,tick).decodedFormat)
    }
    @Test fun oldPcmReceiptCannotAttachToNewOccurrenceOfSameCatalogTrack() {
        val t = SignalTruthTracker(elapsedClockMs = { tick })
        owner(t)
        t.onPcmFormatDecoded(pcm, 10L, 1L)
        val old = t.observation.value
        tick += 20L
        owner(t, 11L, "b:11")
        t.onPcmFormatDecoded(pcm, 10L, 2L)
        assertEquals(null, SignalTruthRuntimeEvidenceGate.filterForPresentation(t.observation.value,tick).decodedFormat)
        t.onPcmFormatDecoded(pcm, 11L, 3L)
        val fresh = t.observation.value
        assertTrue(SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(fresh, SignalTruthEvidenceStage.PCM_PROCESSOR, tick))
        assertFalse(SignalTruthEvidencePolicy.isObserved(old.evidenceReceipts.first(), fresh.evidenceEpoch!!, tick))
    }
    @Test fun oldAudioTrackCannotRevivePhysicalEvidenceAfterRelease() {
        val t = SignalTruthTracker(elapsedClockMs = { tick })
        owner(t)
        t.onAudioTrackInitialized(48000, 2, androidx.media3.common.C.ENCODING_PCM_16BIT, 6L)
        t.onAudioTrackPlaybackSample(6L)
        assertTrue(SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(t.observation.value, SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, tick))
        t.onAudioTrackReleased(6L)
        t.onAudioTrackPlaybackSample(6L)
        assertEquals(null, SignalTruthRuntimeEvidenceGate.filterForPresentation(t.observation.value, tick).outputConfig)
    }
    @Test fun replacedGenerationCannotProduceObservedSink() {
        val t = SignalTruthTracker(elapsedClockMs = { tick })
        owner(t)
        t.onAudioTrackInitialized(48000, 2, androidx.media3.common.C.ENCODING_PCM_16BIT, 6L)
        t.onAudioTrackInitialized(96000, 2, androidx.media3.common.C.ENCODING_PCM_24BIT, 7L)
        t.onAudioTrackPlaybackSample(6L)
        assertEquals(null, SignalTruthRuntimeEvidenceGate.filterForPresentation(t.observation.value,tick).outputConfig)
        t.onAudioTrackPlaybackSample(7L)
        assertEquals(96000, SignalTruthRuntimeEvidenceGate.filterForPresentation(t.observation.value,tick).outputConfig?.sampleRate)
    }
    @Test fun receiptExpiresWhenNoActualInputIsProduced() {
        val t = SignalTruthTracker(elapsedClockMs = { tick })
        owner(t)
        t.onPcmFormatDecoded(pcm,10L,1L)
        val old = t.observation.value
        tick += 16000L
        assertEquals(null, SignalTruthRuntimeEvidenceGate.filterForPresentation(old,tick).decodedFormat)
        t.recompute()
        assertEquals(null, SignalTruthRuntimeEvidenceGate.filterForPresentation(t.observation.value,tick).decodedFormat)
    }
    @Test fun refreshedInputMakesCurrentReceiptValidAgain() {
        val t = SignalTruthTracker(elapsedClockMs = { tick })
        owner(t)
        t.onPcmFormatDecoded(pcm,10L,1L)
        tick += 16000L
        t.onPcmFormatDecoded(pcm,10L,2L)
        assertTrue(SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(t.observation.value, SignalTruthEvidenceStage.PCM_PROCESSOR,tick))
    }
    @Test fun pauseRevokesPcmAndAudioTrackReceiptsWithoutChangingConfiguredSource() {
        val t = SignalTruthTracker(elapsedClockMs = { tick })
        owner(t)
        t.onPcmFormatDecoded(pcm,10L,1L)
        t.onAudioTrackInitialized(48000,2,androidx.media3.common.C.ENCODING_PCM_16BIT,4L)
        t.onAudioTrackPlaybackSample(4L)
        t.setPlaybackActive(false)
        val o = SignalTruthRuntimeEvidenceGate.filterForPresentation(t.observation.value,tick)
        assertEquals(null,o.decodedFormat)
        assertEquals(null,o.outputConfig)
        assertTrue(o.sourceFormat != null)
    }
    @Test fun routeChangeImmediatelyRevokesPriorAudioTrackReceipt() {
        val routeFlow = kotlinx.coroutines.flow.MutableStateFlow<AudioRouteStatus>(AudioRouteStatus.NoDevice)
        val observer = object : AudioRouteObserver {
            override val routeStatus: kotlinx.coroutines.flow.StateFlow<AudioRouteStatus> = routeFlow
            override fun onDeviceRequested(descriptor: OutputDescriptor?) {
                routeFlow.value = descriptor?.let { AudioRouteStatus.Requested(it) } ?: AudioRouteStatus.NoDevice
            }
            override fun onDeviceDetected(descriptor: OutputDescriptor?) {
                routeFlow.value = descriptor?.let { AudioRouteStatus.Detected(it) } ?: AudioRouteStatus.NoDevice
            }
            override fun onRoutingFailed(deviceId: Int?, failure: RouteFailure) = Unit
            override fun attachAudioTrack(audioTrack: android.media.AudioTrack, generation: Long) = Unit
            override fun detachAudioTrack(audioTrack: android.media.AudioTrack?, generation: Long?) = Unit
            override fun release() = Unit
        }
        val manager = UsbDacManager(
            io.mockk.mockk(relaxed = true),
            null,
            observer,
        )
        val t = SignalTruthTracker(usbDacManager = manager, elapsedClockMs = { tick })
        owner(t)
        t.onAudioTrackInitialized(48000, 2, androidx.media3.common.C.ENCODING_PCM_16BIT, 12L)
        t.onAudioTrackPlaybackSample(12L)
        assertTrue(SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(t.observation.value,
            SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, tick))
        routeFlow.value = AudioRouteStatus.Requested(OutputDescriptor(99, "different speaker", 0))
        t.recompute()
        assertFalse(SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(t.observation.value,
            SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, tick))
        t.onAudioTrackPlaybackSample(12L)
        assertTrue(SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(t.observation.value,
            SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, tick))
    }
    @Test fun staleCallbackCannotReplaceNewSourceIdentity() {
        val t = SignalTruthTracker(elapsedClockMs = { tick })
        owner(t)
        t.onMediaItemTransitionPending("42",11L,"real-service","a:11")
        t.onTrackFileMetadata(track,null,10L)
        assertEquals(null, t.observation.value.evidenceEpoch)
        t.onTrackFileMetadata(track,null,11L)
        assertEquals("a:11",t.observation.value.evidenceEpoch?.queueEntryId)
    }
}
