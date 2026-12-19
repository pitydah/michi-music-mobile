package org.michimusic.core.models

/** Production consumer of v1 receipts. A legacy display snapshot is not proof of PCM or hardware. */
object SignalTruthRuntimeEvidenceGate {
    /** Injective, namespace-scoped encoding: empty local source must never alias a real library ID. */
    fun sourceOwnerId(rawSourceId: String): String = "source:${rawSourceId.length}:$rawSourceId"

    fun isCurrentlyObserved(
        observation: AudioSignalObservation,
        stage: SignalTruthEvidenceStage,
        nowElapsedMs: Long,
    ): Boolean {
        val active = observation.evidenceEpoch ?: return false
        if (active.mediaEpoch <= 0L || observation.trackIdentity.isNullOrBlank() ||
            observation.trackSourceId == null ||
            active.sourceId != sourceOwnerId(observation.trackSourceId) ||
            active.endpointId != "local_phone" ||
            active.trackGeneration != observation.trackGeneration ||
            active.mediaEpoch != observation.mediaEpoch ||
            active.audioTrackGeneration != observation.audioTrackGeneration ||
            active.routeGeneration != observation.routeGeneration
        ) return false
        return observation.evidenceReceipts.any {
            it.stage == stage && SignalTruthEvidencePolicy.isObserved(it, active, nowElapsedMs)
        }
    }

    /** Cross-process owner fence: the visible queue row must be exactly the
     * Media3 item that the service observed, not merely the same song ID.
     * No row identity = no local playback telemetry. Route descriptions may
     * remain informative but are not PCM / DSP / DAC receipts.
     */
    fun filterForVisibleQueue(
        observation: AudioSignalObservation,
        nowElapsedMs: Long,
        visibleQueueEntryId: String?,
        visibleTrackId: String?,
        visibleSourceId: String?,
        liveOccurrence: SignalTruthPlaybackOccurrence? = null,
    ): AudioSignalObservation {
        val epoch = observation.evidenceEpoch
        // The current service epoch is a separate authority from this potentially stale
        // observation. Never default it from observation.evidenceEpoch itself.
        val verified = liveOccurrence?.isBound == true && epoch != null &&
            epoch.playbackSessionId == liveOccurrence.sessionId &&
            epoch.mediaEpoch == liveOccurrence.mediaEpoch &&
            liveOccurrence.queueEntryId == visibleQueueEntryId &&
            liveOccurrence.trackId == visibleTrackId &&
            liveOccurrence.sourceId == visibleSourceId &&
            !visibleQueueEntryId.isNullOrBlank() &&
            !visibleTrackId.isNullOrBlank() && visibleSourceId != null &&
            epoch != null && epoch.queueEntryId == visibleQueueEntryId &&
            epoch.sourceId == sourceOwnerId(visibleSourceId) &&
            observation.trackIdentity == visibleTrackId &&
            observation.trackSourceId == visibleSourceId
        if (!verified) {
            // Declared file metadata belongs to the visible track/source, not to the
            // audio receipt that failed. Losing PCM or queue proof must not erase a
            // legitimately owned source format; mismatched ownership still clears it.
            val ownedSource = visibleTrackId != null && visibleSourceId != null &&
                observation.trackIdentity == visibleTrackId &&
                observation.trackSourceId == visibleSourceId
            return filterForPresentation(
                observation.copy(
                    sourceFormat = observation.sourceFormat.takeIf { ownedSource },
                    sourceObservedAtMs = if (ownedSource) observation.sourceObservedAtMs else 0L,
                    decodedFormat = null, outputConfig = null,
                    decodedObservedAtMs = 0L, outputObservedAtMs = 0L,
                    evidenceEpoch = null, evidenceReceipts = emptyList(),
                    dspStatus = DspPipelineStatus(),
                ), nowElapsedMs,
            )
        }
        return filterForPresentation(observation, nowElapsedMs)
    }

    /** Fail closed at the last stage BEFORE UI provenance/graph projection.
     * In particular, active DSP settings are not equivalent to a rendered frame.
     * The source remains DECLARED, never OBSERVED, even when the receipt is present.
     */
    fun filterForPresentation(
        observation: AudioSignalObservation,
        nowElapsedMs: Long,
    ): AudioSignalObservation {
        val pcm = isCurrentlyObserved(observation, SignalTruthEvidenceStage.PCM_PROCESSOR, nowElapsedMs)
        val sink = isCurrentlyObserved(observation, SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, nowElapsedMs)
        val dsp = isCurrentlyObserved(observation, SignalTruthEvidenceStage.DSP_APPLIED, nowElapsedMs)
        val postDspReceipt = observation.evidenceEpoch?.let { owner ->
            observation.evidenceReceipts.firstOrNull { receipt ->
                receipt.stage == SignalTruthEvidenceStage.POST_DSP_PCM &&
                    SignalTruthEvidencePolicy.isObserved(receipt, owner, nowElapsedMs)
            }
        }
        val postDsp = pcm && postDspReceipt != null &&
            isCurrentlyObserved(observation, SignalTruthEvidenceStage.POST_DSP_PCM, nowElapsedMs) &&
            observation.dspStatus.postDspPcmObserved &&
            observation.dspStatus.postDspMediaEpoch == observation.mediaEpoch &&
            observation.dspStatus.postDspObservedAtElapsedMs == postDspReceipt.observedAtElapsedMs &&
            observation.dspStatus.postDspFramesProcessed > 0L &&
            observation.dspStatus.postDspPeakSinceEpochDbfs?.isFinite() == true
        val original = observation.dspStatus
        return observation.copy(
            decodedFormat = observation.decodedFormat.takeIf { pcm },
            decodedObservedAtMs = if (pcm) observation.decodedObservedAtMs else 0L,
            outputConfig = observation.outputConfig.takeIf { sink },
            outputObservedAtMs = if (sink) observation.outputObservedAtMs else 0L,
            observedAtMs = maxOf(observation.sourceObservedAtMs,
                if (pcm) observation.decodedObservedAtMs else 0L,
                if (sink) observation.outputObservedAtMs else 0L,
                observation.routeObservedAtMs),
            dspStatus = original.copy(
                replayGainPcmObserved = original.replayGainPcmObserved && dsp,
                replayGainFramesProcessed = if (dsp) original.replayGainFramesProcessed else 0L,
                upstreamPcmObserved = original.upstreamPcmObserved && dsp,
                upstreamPcmFramesProcessed = if (dsp) original.upstreamPcmFramesProcessed else 0L,
                headphonePeqActive = original.headphonePeqActive && dsp,
                headphoneFramesProcessed = if (dsp) original.headphoneFramesProcessed else 0L,
                headphonePeqAppliedRevision = if (dsp) original.headphonePeqAppliedRevision else -1L,
                headphonePeqObservedAtMs = if (dsp) original.headphonePeqObservedAtMs else 0L,
                crossfeedActive = original.crossfeedActive && dsp,
                crossfeedFramesProcessed = if (dsp) original.crossfeedFramesProcessed else 0L,
                postDspPcmObserved = postDsp && original.postDspPcmObserved,
                postDspMediaEpoch = if (postDsp) original.postDspMediaEpoch else 0L,
                postDspFramesProcessed = if (postDsp) original.postDspFramesProcessed else 0L,
                postDspPeakSinceEpochDbfs = original.postDspPeakSinceEpochDbfs.takeIf { postDsp },
                postDspNonFiniteSamples = if (postDsp) original.postDspNonFiniteSamples else 0L,
                postDspObservedAtElapsedMs = if (postDsp) original.postDspObservedAtElapsedMs else 0L,
            ),
        )
    }
}
