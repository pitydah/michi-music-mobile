package org.michimusic.core.models

/** Offline shape-only DTO for compiling the REAL runtime gate. Never packaged into Android. */
data class SignalFormat(
    val codec: String = "", val bitDepth: Int = 0, val sampleRate: Int = 0,
    val channels: Int = 0,
)
data class DspPipelineStatus(
    val replayGainPcmObserved: Boolean = false,
    val replayGainFramesProcessed: Long = 0L,
    val upstreamPcmObserved: Boolean = false,
    val upstreamPcmFramesProcessed: Long = 0L,
    val headphonePeqActive: Boolean = false,
    val headphoneFramesProcessed: Long = 0L,
    val headphonePeqAppliedRevision: Long = -1L,
    val headphonePeqObservedAtMs: Long = 0L,
    val crossfeedActive: Boolean = false,
    val crossfeedFramesProcessed: Long = 0L,
    val postDspPcmObserved: Boolean = false,
    val postDspMediaEpoch: Long = 0L,
    val postDspFramesProcessed: Long = 0L,
    val postDspPeakSinceEpochDbfs: Float? = null,
    val postDspNonFiniteSamples: Long = 0L,
    val postDspObservedAtElapsedMs: Long = 0L,
)
data class AudioSignalObservation(
    val sourceFormat: SignalFormat? = null,
    val decodedFormat: SignalFormat? = null,
    val outputConfig: SignalFormat? = null,
    val dspStatus: DspPipelineStatus = DspPipelineStatus(),
    val sourceObservedAtMs: Long = 0L,
    val decodedObservedAtMs: Long = 0L,
    val outputObservedAtMs: Long = 0L,
    val routeObservedAtMs: Long = 0L,
    val observedAtMs: Long = 0L,
    val trackGeneration: Long = 0L,
    val audioTrackGeneration: Long = 0L,
    val routeGeneration: Long = 0L,
    val trackIdentity: String? = null,
    val trackSourceId: String? = null,
    val mediaEpoch: Long = 0L,
    val evidenceEpoch: SignalTruthEpoch? = null,
    val evidenceReceipts: List<SignalTruthReceipt> = emptyList(),
)
