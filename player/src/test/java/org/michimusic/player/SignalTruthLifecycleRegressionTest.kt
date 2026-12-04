package org.michimusic.player

import androidx.media3.common.C
import androidx.media3.common.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.PcmFormat
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

/** Targeted lifecycle negatives for the existing Media3 tracker authority. */
class SignalTruthLifecycleRegressionTest {
    @Test fun directTrackChangeCannotRetainPreviousDecodedPcm() {
        val tracker = SignalTruthTracker()
        tracker.onDecoderInputFormat(Format.Builder().setSampleMimeType("audio/flac")
            .setSampleRate(96000).setChannelCount(2).build())
        tracker.onPcmFormatDecoded(PcmFormat(sampleRate = 96000, channels = 2, bitDepth = 24, codec = "pcm_s24le"))
        tracker.onAudioTrackInitialized(96000, 2, C.ENCODING_PCM_16BIT, generation = 5L)
        val before = tracker.observation.value
        assertNotNull(before.decodedFormat)
        assertNotNull(before.outputConfig)
        tracker.onTrackChanged(Track(id = "next", title = "Next", artist = "Artist", source = TrackSource.LOCAL))
        val after = tracker.observation.value
        assertTrue(after.trackGeneration > before.trackGeneration)
        assertNull(after.sourceFormat)
        assertNull(after.decodedFormat)
        assertEquals(0L, after.decodedObservedAtMs)
        assertEquals(before.outputConfig, after.outputConfig)
        assertEquals(before.outputObservedAtMs, after.outputObservedAtMs)
    }

    @Test fun invalidDecodedPcmDoesNotPublishObservedTimestamp() {
        val tracker = SignalTruthTracker()
        tracker.onPcmFormatDecoded(PcmFormat(sampleRate = 0, channels = 2, bitDepth = 24, codec = "pcm"))
        assertNull(tracker.observation.value.decodedFormat)
        assertEquals(0L, tracker.observation.value.decodedObservedAtMs)
        tracker.onPcmFormatDecoded(PcmFormat(sampleRate = 48000, channels = 0, bitDepth = 24, codec = "pcm"))
        assertNull(tracker.observation.value.decodedFormat)
    }

    @Test fun invalidAudioTrackEncodingCannotProduceObservedOutput() {
        val tracker = SignalTruthTracker()
        tracker.onAudioTrackInitialized(48000, 2, -1, generation = 10L)
        assertNull(tracker.observation.value.outputConfig)
        assertEquals(0L, tracker.observation.value.outputObservedAtMs)
        tracker.onAudioTrackInitialized(48000, 2, C.ENCODING_PCM_16BIT, generation = 11L)
        assertNotNull(tracker.observation.value.outputConfig)
        tracker.onAudioTrackReleased(generation = 10L)
        assertNotNull(tracker.observation.value.outputConfig)
    }

    @Test fun mediaTransitionPublishesOwnerBeforeAsynchronousMetadata() {
        val tracker = SignalTruthTracker()
        tracker.onMediaItemTransitionPending("42")
        assertEquals("42", tracker.observation.value.trackIdentity)
        // The service normally guards metadata with transitionEpoch; the tracker
        // also refuses a different track once the new owner is known.
        tracker.onTrackFileMetadata(Track(id = "old", title = "Old", artist = "A",
            source = TrackSource.LOCAL), null, mediaEpoch = 0L)
        assertEquals("42", tracker.observation.value.trackIdentity)
        tracker.onTrackFileMetadata(Track(id = "42", title = "Current", artist = "A",
            source = TrackSource.LOCAL), null, mediaEpoch = 0L)
        assertEquals("42", tracker.observation.value.trackIdentity)
        tracker.onMediaItemTransitionPending()
        assertNull(tracker.observation.value.trackIdentity)
    }

    @Test fun pcmReceiptFromPreviousMediaEpochIsDiscarded() {
        val tracker = SignalTruthTracker()
        val pcm = PcmFormat(sampleRate = 48000, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        tracker.onMediaItemTransitionPending("a", mediaEpoch = 7L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 7L, receiptSequence = 1L)
        assertNotNull(tracker.observation.value.decodedFormat)
        tracker.onMediaItemTransitionPending("b", mediaEpoch = 8L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 7L, receiptSequence = 1L)
        assertNull(tracker.observation.value.decodedFormat)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 8L, receiptSequence = 2L)
        assertNotNull(tracker.observation.value.decodedFormat)
    }

    @Test fun playbackOwnerFromMetadataCarriesSourceId() {
        val tracker = SignalTruthTracker()
        tracker.onMediaItemTransitionPending("shared", mediaEpoch = 3L)
        tracker.onTrackFileMetadata(Track(id = "shared", title = "A", artist = "A",
            source = TrackSource.LOCAL, sourceId = "saf-a"), null, mediaEpoch = 3L)
        assertEquals("saf-a", tracker.observation.value.trackSourceId)
        tracker.onMediaItemTransitionPending("shared", mediaEpoch = 4L)
        assertNull(tracker.observation.value.trackSourceId)
    }
    @Test fun unownedDecoderCallbackAfterGaplessTransitionCannotReattributeSource() {
        val tracker = SignalTruthTracker()
        tracker.onMediaItemTransitionPending("shared", mediaEpoch = 11L)
        tracker.onDecoderInputFormat(Format.Builder().setSampleMimeType("audio/flac")
            .setSampleRate(96000).setChannelCount(2).build())
        assertNull(tracker.observation.value.sourceFormat)
        assertEquals(0L, tracker.observation.value.sourceObservedAtMs)
        tracker.onMediaItemTransitionPending("shared", mediaEpoch = 12L)
        // Delayed callback A arrives after B with the same mediaId.
        tracker.onDecoderInputFormat(Format.Builder().setSampleMimeType("audio/aac")
            .setSampleRate(44100).setChannelCount(2).build())
        assertNull(tracker.observation.value.sourceFormat)
        assertEquals(12L, tracker.observation.value.mediaEpoch)
        assertEquals(0L, tracker.observation.value.sourceObservedAtMs)
    }

    @Test fun sameIdAndSameLibraryMetadataFromPreviousEpochIsRejected() {
        val tracker = SignalTruthTracker()
        val shared = Track(id = "shared", title = "Repeat", artist = "Artist",
            source = TrackSource.LOCAL, sourceId = "saf")
        tracker.onMediaItemTransitionPending("shared", mediaEpoch = 15L)
        tracker.onTrackFileMetadata(shared, null, mediaEpoch = 15L)
        assertNotNull(tracker.observation.value.sourceFormat)
        tracker.onMediaItemTransitionPending("shared", mediaEpoch = 16L)
        tracker.onTrackFileMetadata(shared, null, mediaEpoch = 15L)
        assertNull(tracker.observation.value.sourceFormat)
        assertNull(tracker.observation.value.trackSourceId)
        tracker.onTrackFileMetadata(shared, null, mediaEpoch = 16L)
        assertNotNull(tracker.observation.value.sourceFormat)
        assertEquals("saf", tracker.observation.value.trackSourceId)
    }

    @Test fun missingEpochCannotBypassPendingMediaTransition() {
        val tracker = SignalTruthTracker()
        tracker.onMediaItemTransitionPending("shared", mediaEpoch = 22L)
        val shared = Track(id = "shared", title = "Repeat", artist = "Artist",
            source = TrackSource.LOCAL, sourceId = "saf")
        tracker.onTrackFileMetadata(shared, null)
        assertNull(tracker.observation.value.sourceFormat)
        assertNull(tracker.observation.value.trackSourceId)
    }

    @Test fun trackChangeWithoutPendingTransitionCanConsumeDirectMetadata() {
        val tracker = SignalTruthTracker()
        val shared = Track(id = "shared", title = "Repeat", artist = "Artist",
            source = TrackSource.LOCAL, sourceId = "saf")
        tracker.onTrackChanged(shared)
        tracker.onTrackFileMetadata(shared, null)
        assertNotNull(tracker.observation.value.sourceFormat)
    }

    @Test fun epochlessPcmReceiptCannotClaimCurrentTrack() {
        val tracker = SignalTruthTracker()
        val pcm = PcmFormat(sampleRate = 48000, channels = 2, bitDepth = 24, codec = "pcm_s24le")
        tracker.onMediaItemTransitionPending("B", mediaEpoch = 23L)
        tracker.onPcmFormatDecoded(pcm) // no owner/epoch, cannot certify B
        assertNull(tracker.observation.value.decodedFormat)
        assertEquals(0L, tracker.observation.value.decodedObservedAtMs)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 23L, receiptSequence = 1L)
        assertNotNull(tracker.observation.value.decodedFormat)
        val timestamp = tracker.observation.value.decodedObservedAtMs
        tracker.onPcmFormatDecoded(null) // stale, epochless revocation cannot erase B
        assertNotNull(tracker.observation.value.decodedFormat)
        assertEquals(timestamp, tracker.observation.value.decodedObservedAtMs)
    }

    @Test fun wrongEpochPcmCannotClearCurrentMeasurement() {
        val tracker = SignalTruthTracker()
        val pcm = PcmFormat(sampleRate = 44100, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        tracker.onMediaItemTransitionPending("B", mediaEpoch = 30L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 30L, receiptSequence = 4L)
        val before = tracker.observation.value
        tracker.onPcmFormatDecoded(null, mediaEpoch = 29L, receiptSequence = 5L)
        assertEquals(before.decodedFormat, tracker.observation.value.decodedFormat)
        assertEquals(before.decodedObservedAtMs, tracker.observation.value.decodedObservedAtMs)
        tracker.onPcmFormatDecoded(null, mediaEpoch = 30L, receiptSequence = 6L)
        assertNull(tracker.observation.value.decodedFormat)
    }

    @Test fun unboundAudioTrackInitializeDoesNotOverwriteObservedSink() {
        val tracker = SignalTruthTracker()
        tracker.onAudioTrackInitialized(48000, 2, C.ENCODING_PCM_16BIT, generation = 80L)
        val before = tracker.observation.value
        tracker.onAudioTrackInitialized(96000, 1, C.ENCODING_PCM_24BIT) // unknown gen
        assertEquals(before.outputConfig, tracker.observation.value.outputConfig)
        assertEquals(before.audioTrackGeneration, tracker.observation.value.audioTrackGeneration)
        assertEquals(before.outputObservedAtMs, tracker.observation.value.outputObservedAtMs)
        tracker.onAudioTrackInitialized(96000, 1, C.ENCODING_PCM_24BIT, generation = 79L)
        assertEquals(before.outputConfig, tracker.observation.value.outputConfig)
    }

    @Test fun unboundAndFutureAudioTrackReleaseCannotEraseActualSink() {
        val tracker = SignalTruthTracker()
        tracker.onAudioTrackInitialized(48000, 2, C.ENCODING_PCM_16BIT, generation = 50L)
        val before = tracker.observation.value
        tracker.onAudioTrackReleased() // unbound, cannot identify instance
        tracker.onAudioTrackReleased(generation = 49L) // late older instance
        tracker.onAudioTrackReleased(generation = 51L) // unexpected future instance
        assertEquals(before.outputConfig, tracker.observation.value.outputConfig)
        assertEquals(before.outputObservedAtMs, tracker.observation.value.outputObservedAtMs)
        tracker.onAudioTrackReleased(generation = 50L)
        assertNull(tracker.observation.value.outputConfig)
        assertEquals(0L, tracker.observation.value.outputObservedAtMs)
    }

    @Test fun unknownAudioTrackGenerationCannotInventOutput() {
        val tracker = SignalTruthTracker()
        tracker.onAudioTrackInitialized(96000, 2, C.ENCODING_PCM_32BIT) // absent receipt
        assertNull(tracker.observation.value.outputConfig)
        assertEquals(0L, tracker.observation.value.outputObservedAtMs)
        tracker.onAudioTrackInitialized(96000, 2, C.ENCODING_PCM_32BIT, generation = -1L)
        assertNull(tracker.observation.value.outputConfig)
        tracker.onAudioTrackInitialized(96000, 2, C.ENCODING_PCM_32BIT, generation = 1L)
        assertNotNull(tracker.observation.value.outputConfig)
    }

    @Test fun staleNullFromSameEpochCannotRevokeNewerPcmReceipt() {
        val tracker = SignalTruthTracker()
        val pcm = PcmFormat(sampleRate = 48000, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        tracker.onMediaItemTransitionPending("A", mediaEpoch = 80L)
        tracker.onPcmFormatDecoded(null, mediaEpoch = 80L, receiptSequence = 10L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 80L, receiptSequence = 12L)
        assertNotNull(tracker.observation.value.decodedFormat)
        tracker.onPcmFormatDecoded(null, mediaEpoch = 80L, receiptSequence = 11L)
        assertNotNull(tracker.observation.value.decodedFormat)
        tracker.onPcmFormatDecoded(null, mediaEpoch = 80L, receiptSequence = 13L) // new flush is authoritative
        assertNull(tracker.observation.value.decodedFormat)
    }

    @Test fun unsequencedPcmCannotClearOwnerBoundPcm() {
        val tracker = SignalTruthTracker()
        val pcm = PcmFormat(sampleRate = 96000, channels = 2, bitDepth = 24, codec = "pcm_s24le")
        tracker.onMediaItemTransitionPending("A", mediaEpoch = 100L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 100L, receiptSequence = 19L)
        assertNotNull(tracker.observation.value.decodedFormat)
        tracker.onPcmFormatDecoded(null, mediaEpoch = 100L)
        assertNotNull(tracker.observation.value.decodedFormat)
    }

    @Test fun newTapAfterServiceRestartMustAcceptNewReceiptSequence() {
        val tracker = SignalTruthTracker()
        val pcm = PcmFormat(sampleRate = 48000, channels = 2, bitDepth = 24, codec = "pcm_s24le")
        tracker.onMediaItemTransitionPending("old", mediaEpoch = 100L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 100L, receiptSequence = 900L)
        assertNotNull(tracker.observation.value.decodedFormat)
        // A service restart reuses PlayerDependencies.signalTruthTracker, but creates a NEW tap.
        // RtpPcmAudioTap receipt sequences begin at 1 for the new source instance.
        tracker.clearPlayback(resetInstrumentation = true)
        tracker.onMediaItemTransitionPending("new", mediaEpoch = 1L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 1L, receiptSequence = 1L)
        assertNotNull(tracker.observation.value.decodedFormat)
        assertEquals(1L, tracker.observation.value.mediaEpoch)
    }

    @Test fun transientAmbiguousAudioTrackMustNotPoisonLaterTrack() {
        val tracker = SignalTruthTracker()
        val pcm = PcmFormat(sampleRate = 44100, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        tracker.onMediaItemTransitionPending("A", mediaEpoch = 41L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 41L, receiptSequence = 10L)
        assertNotNull(tracker.observation.value.decodedFormat)
        tracker.markInstrumentationDegraded() // callbacks ambiguous on A
        assertNull(tracker.observation.value.decodedFormat)
        tracker.onMediaItemTransitionPending("B", mediaEpoch = 42L)
        // Fresh owner-epoch receipt from the same tap should become eligible again.
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 42L, receiptSequence = 11L)
        assertNotNull(tracker.observation.value.decodedFormat)
    }

    @Test fun permanentRendererFallbackIsNotReenabledByTrackSwitch() {
        val tracker = SignalTruthTracker()
        val pcm = PcmFormat(sampleRate = 48000, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        tracker.onMediaItemTransitionPending("A", mediaEpoch = 11L)
        tracker.markInstrumentationDegraded(permanent = true)
        tracker.onMediaItemTransitionPending("B", mediaEpoch = 12L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 12L, receiptSequence = 20L)
        assertNull(tracker.observation.value.decodedFormat)
        tracker.onTrackChanged(Track(id = "C", title = "C"))
        tracker.onPcmFormatDecoded(pcm)
        assertNull(tracker.observation.value.decodedFormat)
        tracker.clearPlayback(resetInstrumentation = true)
        tracker.onMediaItemTransitionPending("D", mediaEpoch = 1L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 1L, receiptSequence = 1L)
        assertNotNull(tracker.observation.value.decodedFormat)
    }

    @Test fun ordinaryStopDoesNotAcceptOldTapReceiptSequence() {
        val tracker = SignalTruthTracker()
        val pcm = PcmFormat(sampleRate = 44100, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        tracker.onMediaItemTransitionPending("A", mediaEpoch = 9L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 9L, receiptSequence = 7L)
        tracker.onPlaybackStopped() // not a new service/tap
        tracker.onMediaItemTransitionPending("B", mediaEpoch = 10L)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 10L, receiptSequence = 6L)
        assertNull(tracker.observation.value.decodedFormat)
        tracker.onPcmFormatDecoded(pcm, mediaEpoch = 10L, receiptSequence = 8L)
        assertNotNull(tracker.observation.value.decodedFormat)
    }
}
