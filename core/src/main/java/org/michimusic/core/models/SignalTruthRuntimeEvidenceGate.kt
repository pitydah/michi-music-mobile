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
            epoch.queueEntryId == visibleQueueEntryId &&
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
                    flacMd5Status = SignalFlacIntegrityStatus.IDLE,
                    flacMd5SamplesVerified = 0L,
                    flacMd5ExpectedSamples = 0L,
                    flacMd5MediaEpoch = 0L,
                    lastPcmAdvanceElapsedMs = 0L,
                    observedHttpResponseContentType = null,
                    observedHttpResponseEpoch = 0L,
                    epistemicClass = if (ownedSource) SignalTruthEpistemicClass.E1_DECLARED else SignalTruthEpistemicClass.E9_UNKNOWN,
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
        val original = observation.dspStatus
        val hasValidMeasuredLevel = original.postDspLevelState == SignalLevelState.CERO_MEDIDO ||
            original.postDspLevelState == SignalLevelState.INVALIDO ||
            (original.postDspPeakDbfsDouble?.isFinite() == true) ||
            (original.postDspPeakSinceEpochDbfs?.isFinite() == true)
        val postDsp = pcm && postDspReceipt != null &&
            isCurrentlyObserved(observation, SignalTruthEvidenceStage.POST_DSP_PCM, nowElapsedMs) &&
            original.postDspPcmObserved &&
            original.postDspMediaEpoch == observation.mediaEpoch &&
            original.postDspObservedAtElapsedMs == postDspReceipt.observedAtElapsedMs &&
            original.postDspFramesProcessed > 0L &&
            hasValidMeasuredLevel
        val isMeasuredSilence = postDsp && original.postDspLevelState == SignalLevelState.CERO_MEDIDO
        val isInvalidLevel = postDsp && original.postDspLevelState == SignalLevelState.INVALIDO
        val safePeakFloat = original.postDspPeakSinceEpochDbfs.takeIf {
            postDsp && !isMeasuredSilence && !isInvalidLevel && it?.isFinite() == true
        }
        val safePeakDouble = original.postDspPeakDbfsDouble.takeIf {
            postDsp && !isMeasuredSilence && !isInvalidLevel && it?.isFinite() == true
        }
        val safeLevelState = when {
            !postDsp -> SignalLevelState.SIN_DATOS
            isMeasuredSilence -> SignalLevelState.CERO_MEDIDO
            isInvalidLevel -> SignalLevelState.INVALIDO
            safePeakDouble != null || safePeakFloat != null -> SignalLevelState.VALOR_FINITO
            else -> SignalLevelState.SIN_DATOS
        }
        val isSamplePeakOnly = original.postDspTruePeakMode == "SAMPLE_PEAK_ONLY"
        val safeTpWindow = original.postDspTruePeakWindowDbtp.takeIf {
            postDsp && !isSamplePeakOnly && !isMeasuredSilence && !isInvalidLevel && it?.isFinite() == true
        }
        val safeTpSegment = original.postDspTruePeakSegmentDbtp.takeIf {
            postDsp && !isSamplePeakOnly && !isMeasuredSilence && !isInvalidLevel && it?.isFinite() == true
        }
        val safeTpLevelState = when {
            !postDsp -> SignalLevelState.SIN_DATOS
            isSamplePeakOnly -> SignalLevelState.SIN_DATOS
            isInvalidLevel -> SignalLevelState.INVALIDO
            isMeasuredSilence -> SignalLevelState.CERO_MEDIDO
            safeTpWindow != null || safeTpSegment != null -> SignalLevelState.VALOR_FINITO
            else -> SignalLevelState.SIN_DATOS
        }
        val safeLoudnessState = if (postDsp) original.postDspLoudnessLevelState else SignalLevelState.SIN_DATOS
        val hasFiniteLoudness = postDsp && safeLoudnessState == SignalLevelState.VALOR_FINITO
        val safeMomentary = original.postDspMomentaryLufs.takeIf { hasFiniteLoudness && it?.isFinite() == true }
        val safeShortTerm = original.postDspShortTermLufs.takeIf { hasFiniteLoudness && it?.isFinite() == true }
        val safeIntegrated = original.postDspIntegratedLufs.takeIf { hasFiniteLoudness && it?.isFinite() == true }
        val safeTpMode = if (postDsp) original.postDspTruePeakMode?.takeIf {
            it in setOf("X4_POLYPHASE", "X2_POLYPHASE", "SAMPLE_PEAK_ONLY")
        } else null
        val safeCoverage = if (postDsp) original.postDspMeasurementCoverage else SignalMeasurementCoverage.NONE
        val sourceIsFlac = observation.sourceFormat?.codec?.contains("flac", ignoreCase = true) == true
        val flacEpochOk = sourceIsFlac && observation.mediaEpoch > 0L &&
            observation.flacMd5MediaEpoch == observation.mediaEpoch
        val safeFlacStatus = if (flacEpochOk) observation.flacMd5Status else SignalFlacIntegrityStatus.IDLE
        val mimeEpochOk = observation.mediaEpoch > 0L &&
            observation.observedStreamInputMimeEpoch == observation.mediaEpoch &&
            (pcm || postDsp)
        val safeObservedMime = if (mimeEpochOk) {
            observation.observedStreamInputMime?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotEmpty() }
        } else null
        val httpMimeEpochOk = observation.mediaEpoch > 0L &&
            observation.observedHttpResponseEpoch == observation.mediaEpoch
        val safeHttpMime = if (httpMimeEpochOk) {
            observation.observedHttpResponseContentType?.substringBefore(';')?.trim()
                ?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotEmpty() }
        } else null
        val safeLastAdvance = if ((pcm || postDsp) &&
            SignalTruthEvidencePolicy.isActivityFresh(observation.lastPcmAdvanceElapsedMs, nowElapsedMs)
        ) observation.lastPcmAdvanceElapsedMs else 0L
        val activeEpoch = observation.evidenceEpoch
        val computedEpistemic = when {
            postDsp || pcm || sink || dsp -> SignalTruthEpistemicClass.E4_OBSERVED
            activeEpoch != null && observation.evidenceReceipts.any {
                it.state == EvidenceState.CONFIGURED &&
                    SignalTruthEvidencePolicy.evaluate(it, activeEpoch, nowElapsedMs) ==
                    SignalTruthEvidenceVerdict.ACCEPTED
            } -> SignalTruthEpistemicClass.E3_CONFIGURED
            observation.sourceFormat != null -> SignalTruthEpistemicClass.E1_DECLARED
            else -> SignalTruthEpistemicClass.E9_UNKNOWN
        }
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
                postDspPeakSinceEpochDbfs = safePeakFloat,
                postDspNonFiniteSamples = if (postDsp) original.postDspNonFiniteSamples else 0L,
                postDspObservedAtElapsedMs = if (postDsp) original.postDspObservedAtElapsedMs else 0L,
                postDspLevelState = safeLevelState,
                postDspPeakDbfsDouble = safePeakDouble,
                postDspTruePeakWindowDbtp = safeTpWindow,
                postDspTruePeakSegmentDbtp = safeTpSegment,
                postDspTruePeakMode = safeTpMode,
                postDspTruePeakLevelState = safeTpLevelState,
                postDspMomentaryLufs = safeMomentary,
                postDspShortTermLufs = safeShortTerm,
                postDspIntegratedLufs = safeIntegrated,
                postDspLoudnessLevelState = safeLoudnessState,
                postDspMeasurementCoverage = safeCoverage,
            ),
            flacMd5Status = safeFlacStatus,
            flacMd5SamplesVerified = if (flacEpochOk) observation.flacMd5SamplesVerified else 0L,
            flacMd5ExpectedSamples = if (flacEpochOk) observation.flacMd5ExpectedSamples else 0L,
            flacMd5MediaEpoch = if (flacEpochOk) observation.flacMd5MediaEpoch else 0L,
            lastPcmAdvanceElapsedMs = safeLastAdvance,
            epistemicClass = computedEpistemic,
            observedStreamInputMime = safeObservedMime,
            observedStreamInputMimeEpoch = if (safeObservedMime != null) observation.observedStreamInputMimeEpoch else 0L,
            observedStreamInputSampleRateHz = if (safeObservedMime != null && observation.observedStreamInputSampleRateHz > 0)
                observation.observedStreamInputSampleRateHz else 0,
            observedStreamInputBitDepth = if (safeObservedMime != null && observation.observedStreamInputBitDepth > 0)
                observation.observedStreamInputBitDepth else 0,
            observedHttpResponseContentType = safeHttpMime,
            observedHttpResponseEpoch = if (safeHttpMime != null) observation.observedHttpResponseEpoch else 0L,
        )
    }
}
