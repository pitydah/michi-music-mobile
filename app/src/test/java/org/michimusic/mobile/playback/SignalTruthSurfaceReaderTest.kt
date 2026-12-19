package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.DspPipelineStatus
import org.michimusic.core.models.EvidenceAuthority
import org.michimusic.core.models.EvidenceState
import org.michimusic.core.models.QueueEntry
import org.michimusic.core.models.SignalFormat
import org.michimusic.core.models.SignalTruthEpoch
import org.michimusic.core.models.SignalTruthEvidenceStage
import org.michimusic.core.models.SignalTruthPlaybackOccurrence
import org.michimusic.core.models.SignalTruthReceipt
import org.michimusic.core.models.Track

/** Shared R01 reading boundary: capsule, sheet and stream/local ownership. */
class SignalTruthSurfaceReaderTest {
    private val audio = SignalFormat("pcm_s16le", 16, 48_000, 2)
    private val epoch = SignalTruthEpoch(
        playbackSessionId = "session-1", trackGeneration = 3L, decoderGeneration = 8L,
        audioTrackGeneration = 11L, routeGeneration = 2L, endpointId = "local_phone",
        mediaEpoch = 8L, sourceId = "source:3:saf", queueEntryId = "entry-8",
    )
    private val occurrence = SignalTruthPlaybackOccurrence(
        sessionId = epoch.playbackSessionId, mediaEpoch = epoch.mediaEpoch,
        queueEntryId = epoch.queueEntryId, trackId = "song-1", sourceId = "saf",
    )
    private fun receipt(stage: SignalTruthEvidenceStage = SignalTruthEvidenceStage.PCM_PROCESSOR) =
        SignalTruthReceipt(
            epoch, stage,
            when (stage) {
                SignalTruthEvidenceStage.DSP_APPLIED -> EvidenceAuthority.DSP_FRAME_COUNTER
                else -> EvidenceAuthority.PCM_PROCESSOR
            },
            EvidenceState.OBSERVED, 1000L, 15_000L, "observed local PCM",
        )
    private fun observation() = AudioSignalObservation(
        sourceFormat = audio, decodedFormat = audio,
        trackIdentity = "song-1", trackSourceId = "saf", trackGeneration = 3L,
        audioTrackGeneration = 11L, routeGeneration = 2L, mediaEpoch = 8L,
        decodedObservedAtMs = 1000L, sourceObservedAtMs = 500L,
        dspStatus = DspPipelineStatus(replayGainPcmObserved = true, replayGainFramesProcessed = 128L),
        evidenceEpoch = epoch,
        evidenceReceipts = listOf(receipt(), receipt(SignalTruthEvidenceStage.DSP_APPLIED)),
    )
    private fun track(id: String) = Track(id = id, title = "Song", artist = "Artist",
        album = "Album", filepath = "/music/$id.flac")

    @Test fun streamUsesItsOwnLocalQueueEntryWhileRemoteHostNeverBorrowsIt() {
        val entries = listOf(
            QueueEntry(entryId = "entry-7", track = track("other"), canonicalTrackId = "other"),
            QueueEntry(entryId = "entry-8", track = track("song-1"), canonicalTrackId = "song-1"),
        )
        assertEquals("entry-8", SignalTruthSurfaceReader.visibleQueueEntryId(
            isRemoteHost = false, currentTrackId = "song-1", entries = entries, queueIndex = 1))
        assertNull(SignalTruthSurfaceReader.visibleQueueEntryId(
            isRemoteHost = true, currentTrackId = "song-1", entries = entries, queueIndex = 1))
    }

    @Test fun queueEntryIdRejectsIndexRowForAnotherTrackAndBlankToken() {
        val entries = listOf(
            QueueEntry(entryId = "entry-7", track = track("other"), canonicalTrackId = "other"),
            QueueEntry(entryId = "   ", track = track("song-1"), canonicalTrackId = "song-1"),
        )
        assertNull(SignalTruthSurfaceReader.visibleQueueEntryId(
            isRemoteHost = false, currentTrackId = "song-1", entries = entries, queueIndex = 0))
        assertNull(SignalTruthSurfaceReader.visibleQueueEntryId(
            isRemoteHost = false, currentTrackId = "song-1", entries = entries, queueIndex = 1))
        assertNull(SignalTruthSurfaceReader.visibleQueueEntryId(
            isRemoteHost = false, currentTrackId = "song-1", entries = entries, queueIndex = 5))
    }

    @Test fun streamWithLocalDecoderRetainsCausalPcmForItsExactOccurrence() {
        val read = SignalTruthSurfaceReader.read(
            observation = observation(), visibleTrackId = "song-1", visibleSourceId = "saf",
            usesLocalDecoder = true, queueEntryId = "entry-8",
            liveOccurrence = occurrence, nowElapsedMs = 1100L,
        )
        assertEquals(audio, read.decodedFormat)
        assertEquals(audio, read.sourceFormat)
    }

    @Test fun remoteHostCannotInheritTheLocalDecodersPcmOrDsp() {
        val read = SignalTruthSurfaceReader.read(
            observation = observation(), visibleTrackId = "song-1", visibleSourceId = "saf",
            usesLocalDecoder = false, queueEntryId = null,
            liveOccurrence = occurrence, nowElapsedMs = 1100L,
        )
        assertNull(read.decodedFormat)
        assertEquals(false, read.dspStatus.replayGainPcmObserved)
        // The source belongs to the visible track and remains declared metadata.
        assertEquals(audio, read.sourceFormat)
    }

    @Test fun evaluationClockNeverRunsBehindAFreshReceiptTimestamp() {
        val fresh = SignalTruthReceipt(
            epoch, SignalTruthEvidenceStage.PCM_PROCESSOR, EvidenceAuthority.PCM_PROCESSOR,
            EvidenceState.OBSERVED, 2000L, 15_000L, "fresh local PCM after cached tick",
        )
        val freshObservation = observation().copy(
            decodedObservedAtMs = 2000L,
            evidenceReceipts = listOf(fresh, receipt(SignalTruthEvidenceStage.DSP_APPLIED)),
        )
        val evaluation = SignalTruthSurfaceReader.evaluationNow(cachedTickMs = 1500L, actualNowMs = 2000L)
        val read = SignalTruthSurfaceReader.read(
            observation = freshObservation, visibleTrackId = "song-1", visibleSourceId = "saf",
            usesLocalDecoder = true, queueEntryId = "entry-8",
            liveOccurrence = occurrence, nowElapsedMs = evaluation,
        )
        assertEquals(2000L, evaluation)
        assertEquals(audio, read.decodedFormat)
        assertEquals(1500L, SignalTruthSurfaceReader.evaluationNow(1500L, 1200L))
    }

    @Test fun queueMismatchDropsPcmButPreservesOwnedSourceAndRejectsForeignSource() {
        val sameOwner = SignalTruthSurfaceReader.read(
            observation = observation(), visibleTrackId = "song-1", visibleSourceId = "saf",
            usesLocalDecoder = true, queueEntryId = "entry-other",
            liveOccurrence = occurrence, nowElapsedMs = 1100L,
        )
        assertNull(sameOwner.decodedFormat)
        assertEquals(audio, sameOwner.sourceFormat)
        assertEquals(500L, sameOwner.sourceObservedAtMs)

        val foreign = SignalTruthSurfaceReader.read(
            observation = observation(), visibleTrackId = "song-1", visibleSourceId = "saf-other",
            usesLocalDecoder = true, queueEntryId = "entry-8",
            liveOccurrence = occurrence, nowElapsedMs = 1100L,
        )
        assertNull(foreign.decodedFormat)
        assertNull(foreign.sourceFormat)
        assertEquals(0L, foreign.sourceObservedAtMs)
    }
}
