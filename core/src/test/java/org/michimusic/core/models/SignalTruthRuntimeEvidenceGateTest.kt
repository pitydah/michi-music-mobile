package org.michimusic.core.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Adversarial, source-level tests of the same gate invoked by the production sheet. */
class SignalTruthRuntimeEvidenceGateTest {
    private val epoch = SignalTruthEpoch(
        playbackSessionId = "session-actual", trackGeneration = 3L,
        decoderGeneration = 8L, audioTrackGeneration = 11L, routeGeneration = 2L,
        endpointId = "local_phone", mediaEpoch = 8L, sourceId = "source:5:saf-a",
        queueEntryId = "occurrence-8",
    )
    private fun receipt(stage: SignalTruthEvidenceStage, at: Long = 1000L, e: SignalTruthEpoch = epoch): SignalTruthReceipt {
        val authority = when (stage) {
            SignalTruthEvidenceStage.PCM_PROCESSOR -> EvidenceAuthority.PCM_PROCESSOR
            SignalTruthEvidenceStage.DSP_APPLIED -> EvidenceAuthority.DSP_FRAME_COUNTER
            SignalTruthEvidenceStage.POST_DSP_PCM -> EvidenceAuthority.PCM_PROCESSOR
            SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK -> EvidenceAuthority.AUDIOTRACK_EVENT
            else -> error("not used")
        }
        val ttl = when (stage) {
            SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK -> 5_000L
            SignalTruthEvidenceStage.POST_DSP_PCM -> 3_000L
            else -> 15_000L
        }
        return SignalTruthReceipt(e, stage, authority, EvidenceState.OBSERVED, at, at + ttl, "local samples")
    }
    private val audio = SignalFormat("pcm_s16le", 16, 48000, 2)
    private fun observation(vararg receipts: SignalTruthReceipt) = AudioSignalObservation(
        sourceFormat = audio, decodedFormat = audio, outputConfig = audio,
        trackIdentity = "song-x", trackSourceId = "saf-a", trackGeneration = 3L,
        audioTrackGeneration = 11L, routeGeneration = 2L, mediaEpoch = 8L,
        decodedObservedAtMs = 121L, outputObservedAtMs = 122L,
        dspStatus = DspPipelineStatus(replayGainPcmObserved = true, replayGainFramesProcessed = 12L,
            headphonePeqActive = true, headphoneFramesProcessed = 18L, headphonePeqAppliedRevision = 4L,
            headphonePeqObservedAtMs = 999L), evidenceEpoch = epoch, evidenceReceipts = receipts.toList(),
    )
    private fun filter(obs: AudioSignalObservation, now: Long = 1100L) =
        SignalTruthRuntimeEvidenceGate.filterForPresentation(obs, now)

    @Test fun allThreeActualReceiptsPermitLocalObservations() {
        val o = filter(observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR),
            receipt(SignalTruthEvidenceStage.DSP_APPLIED), receipt(SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK)))
        assertEquals(audio, o.decodedFormat)
        assertEquals(audio, o.outputConfig)
        assertTrue(o.dspStatus.replayGainPcmObserved)
        assertTrue(o.dspStatus.headphonePeqActive)
    }
    @Test fun aLegacySnapshotCannotClaimObservedPcmOrHardware() {
        val o = filter(observation().copy(evidenceEpoch = null))
        assertEquals(null, o.decodedFormat)
        assertEquals(null, o.outputConfig)
        assertFalse(o.dspStatus.headphonePeqActive)
    }
    @Test fun missingPcmReceiptDoesNotBorrowDspOrSinkReceipts() {
        val o = filter(observation(receipt(SignalTruthEvidenceStage.DSP_APPLIED), receipt(SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK)))
        assertEquals(null, o.decodedFormat)
        assertEquals(audio, o.outputConfig)
    }
    @Test fun configurationAndDeclaredMetadataAreNotPcmObservations() {
        val bogus = SignalTruthReceipt(epoch, SignalTruthEvidenceStage.SOURCE, EvidenceAuthority.FILE_METADATA,
            EvidenceState.DECLARED, null, null, "declared FLAC")
        assertEquals(null, filter(observation(bogus)).decodedFormat)
    }
    @Test fun staleEvidenceExpiresEvenWithoutNewStateFlowEvent() {
        val o = filter(observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR),
            receipt(SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK)), now = 17_000L)
        assertEquals(null, o.decodedFormat)
        assertEquals(null, o.outputConfig)
    }
    @Test fun noRevalidationOfWrongQueueOccurrence() {
        val wrong = epoch.copy(queueEntryId = "previous-occurrence")
        assertEquals(null, filter(observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR, e = wrong))).decodedFormat)
    }
    @Test fun noRevalidationOfOldMediaEpochAtoBtoA() {
        val wrong = epoch.copy(mediaEpoch = 7L)
        assertEquals(null, filter(observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR, e = wrong))).decodedFormat)
    }
    @Test fun noRevalidationOfDifferentSourceLibrary() {
        val wrong = epoch.copy(sourceId = "source:5:saf-b")
        assertEquals(null, filter(observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR, e = wrong))).decodedFormat)
    }
    @Test fun rejectsOldAudioTrackGenerationEvenWithCurrentFormat() {
        val wrong = epoch.copy(audioTrackGeneration = 10L)
        assertEquals(null, filter(observation(receipt(SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, e = wrong))).outputConfig)
    }
    @Test fun noFalsePositiveWhenSnapshotEpochDoesNotMatchLegacyGenerations() {
        assertEquals(null, filter(observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR))
            .copy(trackGeneration = 4L)).decodedFormat)
    }
    @Test fun sourceIdMismatchInsideDisplaySnapshotCannotBorrowReceipts() {
        val o = observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR)).copy(trackSourceId = "saf-b")
        assertEquals(null, filter(o).decodedFormat)
    }
    @Test fun blankLocalLibraryIdentityUsesDeterministicScopeOnly() {
        val e = epoch.copy(sourceId = "source:0:")
        val rec = receipt(SignalTruthEvidenceStage.PCM_PROCESSOR, e = e)
        val o = observation(rec).copy(evidenceEpoch = e, trackSourceId = "")
        assertEquals(audio, filter(o).decodedFormat)
    }
    @Test fun remoteEndpointNeverClaimsLocalPcm() {
        val e = epoch.copy(endpointId = "remote_host")
        val rec = receipt(SignalTruthEvidenceStage.PCM_PROCESSOR, e = e)
        val o = observation(rec).copy(evidenceEpoch = e)
        assertEquals(null, filter(o).decodedFormat)
    }
    @Test fun invalidationRevokesReceiptEvenWithinTtl() {
        val invalidated = receipt(SignalTruthEvidenceStage.PCM_PROCESSOR)
            .copy(invalidationReason = "MEDIA_REPLACED")
        assertEquals(null, filter(observation(invalidated)).decodedFormat)
    }
    @Test fun sourceRemainsDeclaredAfterObservedReceiptsHaveExpired() {
        val o = filter(observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR)), now = 17_000L)
        assertEquals(audio, o.sourceFormat)
        assertEquals(null, o.decodedFormat)
    }

    private fun postDspSnapshot(vararg present: SignalTruthReceipt): AudioSignalObservation =
        observation(*present).copy(dspStatus = DspPipelineStatus(
            postDspPcmObserved = true, postDspMediaEpoch = 8L,
            postDspFramesProcessed = 4096L, postDspPeakSinceEpochDbfs = -1.25f,
            postDspNonFiniteSamples = 2L, postDspObservedAtElapsedMs = 1000L,
        ))

    @Test fun postDspNeedsItsOwnCausalReceiptNotGenericDsp() {
        val filtered = filter(postDspSnapshot(receipt(SignalTruthEvidenceStage.DSP_APPLIED)))
        assertFalse(filtered.dspStatus.postDspPcmObserved)
        assertEquals(null, filtered.dspStatus.postDspPeakSinceEpochDbfs)
        assertEquals(0L, filtered.dspStatus.postDspNonFiniteSamples)
    }
    @Test fun postDspCannotBorrowPcmEpochWithoutUpstreamTapReceipt() {
        val filtered = filter(postDspSnapshot(receipt(SignalTruthEvidenceStage.POST_DSP_PCM)))
        assertFalse(filtered.dspStatus.postDspPcmObserved)
    }
    @Test fun freshPostDspReceiptPermitsOnlyLocalPCMValues() {
        val filtered = filter(postDspSnapshot(receipt(SignalTruthEvidenceStage.POST_DSP_PCM),
            receipt(SignalTruthEvidenceStage.PCM_PROCESSOR)))
        assertTrue(filtered.dspStatus.postDspPcmObserved)
        assertEquals(-1.25f, filtered.dspStatus.postDspPeakSinceEpochDbfs!!, 0.001f)
        assertEquals(2L, filtered.dspStatus.postDspNonFiniteSamples)
        assertEquals(4096L, filtered.dspStatus.postDspFramesProcessed)
        assertEquals(null, filtered.outputConfig)
    }
    @Test fun oldPostDspEpochIsRejectedEvenOnSameTrack() {
        val filtered = filter(postDspSnapshot(receipt(SignalTruthEvidenceStage.POST_DSP_PCM))
            .copy(dspStatus = DspPipelineStatus(postDspPcmObserved = true,
                postDspMediaEpoch = 7L, postDspFramesProcessed = 17L,
                postDspPeakSinceEpochDbfs = -2f)))
        assertFalse(filtered.dspStatus.postDspPcmObserved)
    }
    @Test fun postDspExpiresEvenIfStateflowDidNotUpdate() {
        val filtered = filter(postDspSnapshot(receipt(SignalTruthEvidenceStage.POST_DSP_PCM),
            receipt(SignalTruthEvidenceStage.PCM_PROCESSOR)), now = 4000L)
        assertFalse(filtered.dspStatus.postDspPcmObserved)
        assertEquals(0L, filtered.dspStatus.postDspFramesProcessed)
    }
    @Test fun postDspWithPreviousSourceIsRejected() {
        val mismatched = receipt(SignalTruthEvidenceStage.POST_DSP_PCM, e = epoch.copy(sourceId = "source:5:saf-b"))
        assertFalse(filter(postDspSnapshot(mismatched)).dspStatus.postDspPcmObserved)
    }
    @Test fun postDspRejectsReceiptAndMeterTimestampMismatch() {
        val filtered = filter(postDspSnapshot(receipt(SignalTruthEvidenceStage.POST_DSP_PCM),
            receipt(SignalTruthEvidenceStage.PCM_PROCESSOR))
            .copy(dspStatus = DspPipelineStatus(postDspPcmObserved = true,
                postDspMediaEpoch = 8L, postDspFramesProcessed = 100L,
                postDspPeakSinceEpochDbfs = -0.7f, postDspObservedAtElapsedMs = 999L)))
        assertFalse(filtered.dspStatus.postDspPcmObserved)
    }
    @Test fun postDspOwnerMismatchClearsPcmAtVisibleQueueGate() {
        val filtered = SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(
            postDspSnapshot(receipt(SignalTruthEvidenceStage.POST_DSP_PCM)), 1100L,
            "previous-occurrence", "song-x", "saf-a",
            SignalTruthPlaybackOccurrence(epoch.playbackSessionId, epoch.mediaEpoch,
                epoch.queueEntryId, "song-x", "saf-a"))
        assertFalse(filtered.dspStatus.postDspPcmObserved)
        assertEquals(null, filtered.dspStatus.postDspPeakSinceEpochDbfs)
    }
    @Test fun remoteHostNeverBorrowsLocalPostDspEvidence() {
        val remote = epoch.copy(endpointId = "remote_host")
        val filtered = filter(postDspSnapshot(receipt(SignalTruthEvidenceStage.POST_DSP_PCM, e = remote))
            .copy(evidenceEpoch = remote))
        assertFalse(filtered.dspStatus.postDspPcmObserved)
    }
    @Test fun postDspDoesNotAcceptDeclaredOrWrongAuthorityReceipt() {
        val wrong = receipt(SignalTruthEvidenceStage.POST_DSP_PCM)
            .copy(authority = EvidenceAuthority.AUDIOTRACK_EVENT)
        assertFalse(filter(postDspSnapshot(wrong)).dspStatus.postDspPcmObserved)
    }

    private fun visible(entry: String?, trackId: String? = "song-x", sourceId: String? = "saf-a") =
        SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(
            observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR),
                receipt(SignalTruthEvidenceStage.DSP_APPLIED),
                receipt(SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK)),
            1100L, entry, trackId, sourceId,
            SignalTruthPlaybackOccurrence(epoch.playbackSessionId, epoch.mediaEpoch,
                epoch.queueEntryId, "song-x", "saf-a"),
        )
    @Test fun matchingVisibleQueueRowRetainsCausalPcm() {
        val o = visible("occurrence-8")
        assertEquals(audio, o.decodedFormat)
        assertEquals(audio, o.outputConfig)
    }
    @Test fun replayOfIdenticalTrackInNewQueueRowIsNotReused() {
        val o = visible("occurrence-9")
        assertEquals(null, o.decodedFormat)
        assertEquals(null, o.outputConfig)
        // The visible track/source still owns its declared file metadata even when
        // the audio occurrence proof is for another queue row.
        assertEquals(audio, o.sourceFormat)
        assertFalse(o.dspStatus.headphonePeqActive)
    }
    @Test fun missingVisibleQueueEntryMustNotInheritServiceToken() {
        val o = visible(null)
        assertEquals(null, o.decodedFormat)
        assertEquals(null, o.outputConfig)
        assertEquals(audio, o.sourceFormat)
    }
    @Test fun ownedSourceMetadataSurvivesMissingPcmReceipts() {
        val snapshot = observation().copy(trackIdentity = "song-x", trackSourceId = "saf-a",
            sourceObservedAtMs = 77L, evidenceEpoch = null, evidenceReceipts = emptyList())
        val filtered = SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(
            snapshot, 1100L, "occurrence-8", "song-x", "saf-a",
            SignalTruthPlaybackOccurrence(epoch.playbackSessionId, epoch.mediaEpoch,
                epoch.queueEntryId, "song-x", "saf-a"))
        assertEquals(audio, filtered.sourceFormat)
        assertEquals(77L, filtered.sourceObservedAtMs)
        assertEquals(null, filtered.decodedFormat)
    }
    @Test fun foreignSourceMetadataIsNeverPreservedWhenQueueOwnerFails() {
        val snapshot = observation().copy(trackIdentity = "song-x", trackSourceId = "saf-a",
            sourceObservedAtMs = 77L)
        val filtered = SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(
            snapshot, 1100L, "occurrence-8", "song-x", "saf-b",
            SignalTruthPlaybackOccurrence(epoch.playbackSessionId, epoch.mediaEpoch,
                epoch.queueEntryId, "song-x", "saf-b"))
        assertEquals(null, filtered.sourceFormat)
        assertEquals(0L, filtered.sourceObservedAtMs)
    }
    @Test fun wrongLibraryOwnerCannotBorrowMatchingQueueEntry() {
        val o = visible("occurrence-8", sourceId = "saf-b")
        assertEquals(null, o.decodedFormat)
        assertEquals(null, o.sourceFormat)
    }
    @Test fun matchingEntryButWrongTrackIdFails() {
        val o = visible("occurrence-8", trackId = "song-y")
        assertEquals(null, o.decodedFormat)
    }
    @Test fun ownerMismatchDoesNotBecomeFreshWhenUiRendersAgain() {
        val o = SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(
            observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR)),
            1101L, "old-entry", "song-x", "saf-a",
            SignalTruthPlaybackOccurrence(epoch.playbackSessionId, epoch.mediaEpoch,
                epoch.queueEntryId, "song-x", "saf-a"),
        )
        assertEquals(null, o.decodedFormat)
        assertEquals(0L, o.decodedObservedAtMs)
        assertTrue(o.evidenceReceipts.isEmpty())
    }
    @Test fun identicalQueueRowReplayedMustRejectPreviousMediaEpoch() {
        val snapshot = observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR),
            receipt(SignalTruthEvidenceStage.DSP_APPLIED),
            receipt(SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK))
        val live = SignalTruthPlaybackOccurrence(epoch.playbackSessionId, 9L,
            "occurrence-8", "song-x", "saf-a")
        val filtered = SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(
            snapshot, 1100L, "occurrence-8", "song-x", "saf-a", live)
        assertEquals(null, filtered.decodedFormat)
        assertEquals(null, filtered.outputConfig)
        assertFalse(filtered.dspStatus.headphonePeqActive)
        assertFalse(filtered.dspStatus.crossfeedActive)
        assertTrue(filtered.evidenceReceipts.isEmpty())
    }

    @Test fun differentServiceWithSameQueueAndEpochMustBeRejected() {
        val live = SignalTruthPlaybackOccurrence("new-service", epoch.mediaEpoch,
            "occurrence-8", "song-x", "saf-a")
        val filtered = SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(
            observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR)),
            1100L, "occurrence-8", "song-x", "saf-a", live)
        assertEquals(null, filtered.decodedFormat)
    }

    @Test fun missingIndependentOccurrenceNeverBorrowsObservationEpoch() {
        val filtered = SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(
            observation(receipt(SignalTruthEvidenceStage.PCM_PROCESSOR)),
            1100L, "occurrence-8", "song-x", "saf-a")
        assertEquals(null, filtered.decodedFormat)
    }

    @Test fun crossfeedTelemetryExpiresWithDspReceipt() {
        val withCrossfeed = observation(receipt(SignalTruthEvidenceStage.DSP_APPLIED))
            .copy(dspStatus = DspPipelineStatus(crossfeedActive = true, crossfeedFramesProcessed = 22L))
        val filtered = SignalTruthRuntimeEvidenceGate.filterForPresentation(withCrossfeed, 17_000L)
        assertFalse(filtered.dspStatus.crossfeedActive)
        assertEquals(0L, filtered.dspStatus.crossfeedFramesProcessed)
    }

    @Test fun r31_measuredDigitalSilencePassesGateWithoutInfiniteFloat() {
        val silent = observation(
            receipt(SignalTruthEvidenceStage.POST_DSP_PCM),
            receipt(SignalTruthEvidenceStage.PCM_PROCESSOR),
        ).copy(
            dspStatus = DspPipelineStatus(
                postDspPcmObserved = true,
                postDspMediaEpoch = 8L,
                postDspFramesProcessed = 2048L,
                postDspPeakSinceEpochDbfs = null,
                postDspPeakDbfsDouble = null,
                postDspLevelState = SignalLevelState.CERO_MEDIDO,
                postDspObservedAtElapsedMs = 1000L,
            ),
        )
        val filtered = filter(silent, now = 1100L)
        assertTrue(filtered.dspStatus.postDspPcmObserved)
        assertEquals(SignalLevelState.CERO_MEDIDO, filtered.dspStatus.postDspLevelState)
        assertEquals(null, filtered.dspStatus.postDspPeakSinceEpochDbfs)
        assertEquals(null, filtered.dspStatus.postDspPeakDbfsDouble)
        assertEquals(2048L, filtered.dspStatus.postDspFramesProcessed)
    }

    @Test fun r31_activityFreshnessEnforces500msBoundary() {
        assertTrue(SignalTruthEvidencePolicy.isActivityFresh(1000L, 1499L))
        assertFalse(SignalTruthEvidencePolicy.isActivityFresh(1000L, 1500L))
        assertFalse(SignalTruthEvidencePolicy.isActivityFresh(1000L, 999L))
        assertFalse(SignalTruthEvidencePolicy.isActivityFresh(0L, 100L))
    }

    @Test fun r31_structuredOwnerKeyDistinguishesEmbeddedSlashes() {
        val a = SignalTruthOwnerKey("ep", "LOCAL", "lib/1", "t", "q", "r", 1L, 1L, 1L)
        val b = SignalTruthOwnerKey("ep", "LOCAL", "lib", "1/t", "q", "r", 1L, 1L, 1L)
        assertTrue(a.toStableKey() != b.toStableKey())
    }
}
