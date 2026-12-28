package org.michimusic.core.models

import kotlinx.serialization.Serializable

/**
 * Modo de procesamiento de audio en la cadena de reproducción.
 */
@Serializable
enum class AudioProcessingMode {
    /** Ajuste automático según la salida (altavoz, auriculares, DAC USB). */
    AUTO,
    /** Bypass total de ecualizador, efectos de audio y ReplayGain para máxima fidelidad técnica. */
    TRANSPARENT,
    /** Ecualizador, efectos acústicos y ReplayGain habilitados según configuración del usuario. */
    DSP,
}

/**
 * Estado histórico de bit-perfect en la salida de audio.
 * @deprecated Conforme a la Decisión D-03 del Plan Maestro V5, Mobile no ofrece promesas
 * ni certificación bit-perfect. Este enum se preserva exclusivamente por compatibilidad binaria
 * y de serialización con esquemas compartidos previos.
 */
@Deprecated(
    message = "Michi Mobile no ofrece certificación bit-perfect (Decisión D-03). Modo Transparente es 'Sin efectos'.",
    replaceWith = ReplaceWith(""),
)
@Serializable
enum class BitPerfectStatus {
    NOT_REQUESTED,
    REQUESTED,
    VERIFIED,
    UNVERIFIABLE,
}

/**
 * Descriptores de formato de señal de audio.
 */
@Serializable
data class SignalFormat(
    val codec: String,
    val bitDepth: Int,
    val sampleRate: Int,
    val channels: Int,
    /** Compressed/source stream bitrate in bits/second, NEVER decoded PCM throughput. */
    val bitrateBps: Int = 0,
    /** FILE_AVG / AVERAGE / PEAK / UNKNOWN: avoid reporting peak as average. */
    val bitrateKind: String = "UNKNOWN",
    /** Typed Android AudioFormat / Media3 C.ENCODING_PCM_* when explicitly known; null otherwise. */
    val pcmEncoding: Int? = null,
)

/**
 * Estado de la cadena de efectos de software/hardware DSP.
 */
@Serializable
data class DspPipelineStatus(
    val isEqActive: Boolean = false,
    val isReplayGainActive: Boolean = false,
    val replayGainAppliedDb: Float = 0f,
    val bassBoostActive: Boolean = false,
    val virtualizerActive: Boolean = false,
    /** Effective gain in Michi's PCM path; separate from ReplayGain. */
    val preampAppliedDb: Float = 0f,
    val headphonePeqActive: Boolean = false,
    val headphoneHeadroomDb: Float = 0f,
    /** Counters belong to local PCM processor, not physical DAC telemetry. */
    val headphoneFramesProcessed: Long = 0L,
    val headphoneClipSamples: Long = 0L,
    val upstreamPcmClipSamples: Long = 0L,
    /** The upstream PCM processor rendered samples, even with ReplayGain disabled. */
    val upstreamPcmObserved: Boolean = false,
    val upstreamPcmFramesProcessed: Long = 0L,
    /** Applied gain reduction before RTP capture / PEQ (negative dB). */
    val upstreamSafetyReductionDb: Float = 0f,
    /** PCM processor receipt, not Android/DAC output proof. */
    val replayGainPcmObserved: Boolean = false,
    val replayGainRampPendingFrames: Int = 0,
    val replayGainFramesProcessed: Long = 0L,
    /** Profile selection is not evidence of local PCM processing. */
    val headphonePeqConfigured: Boolean = false,
    /** Revision that actually processed PCM; -1 means no valid receipt. */
    val headphonePeqAppliedRevision: Long = -1L,
    /** Timestamp for the PEQ PCM receipt, never reused from route. */
    val headphonePeqObservedAtMs: Long = 0L,
    /** Wave 2 local PCM stage; neither value attests the physical USB output. */
    val crossfeedActive: Boolean = false,
    val crossfeedFramesProcessed: Long = 0L,
    /** Local PCM observed AFTER all Michi DSP stages; NEVER a DAC/AudioFlinger meter. */
    val postDspPcmObserved: Boolean = false,
    /** Playback item epoch, not the renderer's internal flush revision. */
    val postDspMediaEpoch: Long = 0L,
    val postDspFramesProcessed: Long = 0L,
    val postDspPeakSinceEpochDbfs: Float? = null,
    /** Non-finite float PCM values, NOT proof of physical output clipping. */
    val postDspNonFiniteSamples: Long = 0L,
    /** Elapsed realtime clock; only useful when accompanied by owner-bound receipt. */
    val postDspObservedAtElapsedMs: Long = 0L,
    /** Explicit level state separating measured digital silence from missing/invalid data. */
    val postDspLevelState: SignalLevelState = SignalLevelState.SIN_DATOS,
    /** Double-precision peak dBFS for finite measured levels; null for silence/no-data (never NaN/Inf). */
    val postDspPeakDbfsDouble: Double? = null,
    /** R4.1 live True Peak (ITU-R BS.1770-5 polyphase FIR). Null when SAMPLE_PEAK_ONLY (>96 kHz) or unmeasured. */
    val postDspTruePeakWindowDbtp: Double? = null,
    val postDspTruePeakSegmentDbtp: Double? = null,
    val postDspTruePeakMode: String? = null,
    val postDspTruePeakLevelState: SignalLevelState = SignalLevelState.SIN_DATOS,
    /** R4.1 live K-weighted loudness (ITU-R BS.1770-5 / EBU Tech 3341). Null when unmeasured or unconfirmed layout. */
    val postDspMomentaryLufs: Double? = null,
    val postDspShortTermLufs: Double? = null,
    val postDspIntegratedLufs: Double? = null,
    val postDspLoudnessLevelState: SignalLevelState = SignalLevelState.SIN_DATOS,
    /** R4.1 measurement coverage across the current track occurrence. */
    val postDspMeasurementCoverage: SignalMeasurementCoverage = SignalMeasurementCoverage.NONE,
)

@Serializable
enum class SignalFlacIntegrityStatus {
    IDLE,
    VERIFYING,
    MATCH,
    MISMATCH,
    NOT_COMPLETE,
    NO_REFERENCE,
    DECODE_ERROR,
    UNSUPPORTED_FORMAT,
}

/**
 * Observación integral y veraz de la señal de audio en sus diferentes etapas.
 * Los campos no verificables o no medidos permanecen como null o UNVERIFIABLE.
 */
@Serializable
data class AudioSignalObservation(
    val sourceFormat: SignalFormat? = null,
    val decodedFormat: SignalFormat? = null,
    val dspStatus: DspPipelineStatus = DspPipelineStatus(),
    val routeStatus: String = "DESCONOCIDO",
    val outputConfig: SignalFormat? = null,
    val bitPerfect: BitPerfectStatus = BitPerfectStatus.UNVERIFIABLE,
    val observedAtMs: Long = 0L,
    val sourceObservedAtMs: Long = 0L,
    val decodedObservedAtMs: Long = 0L,
    val outputObservedAtMs: Long = 0L,
    val routeObservedAtMs: Long = 0L,
    val trackGeneration: Long = 0L,
    val audioTrackGeneration: Long = 0L,
    val routeGeneration: Long = 0L,
    /** Origin track id, not a complete source/library/queue ownership receipt. */
    val trackIdentity: String? = null,
    /** Source owner emitted by the playback service, NOT inferred from UI labels. */
    val trackSourceId: String? = null,
    /** Playback transition epoch. Decoder and PCM receipts must match this epoch. */
    val mediaEpoch: Long = 0L,
    /** Runtime v1 receipts are optional for legacy snapshots, but legacy snapshots never prove OBSERVED. */
    val evidenceEpoch: SignalTruthEpoch? = null,
    val evidenceReceipts: List<SignalTruthReceipt> = emptyList(),
    /** R4.1 FLAC STREAMINFO MD5 verification state bound to [flacMd5MediaEpoch]. */
    val flacMd5Status: SignalFlacIntegrityStatus = SignalFlacIntegrityStatus.IDLE,
    val flacMd5SamplesVerified: Long = 0L,
    val flacMd5ExpectedSamples: Long = 0L,
    val flacMd5MediaEpoch: Long = 0L,
    /** R4.1 monotonic elapsedRealtime of last real PCM frame advance (for 500 ms Neon Flow causal gate). */
    val lastPcmAdvanceElapsedMs: Long = 0L,
    /** R4.1 computable epistemic classification of the current local observation. */
    val epistemicClass: SignalTruthEpistemicClass = SignalTruthEpistemicClass.E9_UNKNOWN,
    /** R4.4 occurrence-bound Media3 input stream MIME observed by Wave2PrecisionCodecAudioRenderer. */
    val observedStreamInputMime: String? = null,
    val observedStreamInputMimeEpoch: Long = 0L,
    /** R4.6 encoded input stream properties (0 = unknown), strictly separate from decodedFormat. */
    val observedStreamInputSampleRateHz: Int = 0,
    val observedStreamInputBitDepth: Int = 0,
    /** R4.7 HTTP Content-Type header observed for the active stream URI and media epoch. */
    val observedHttpResponseContentType: String? = null,
    val observedHttpResponseEpoch: Long = 0L,
)

@Serializable
enum class SignalEvidenceType {
    DECLARED,
    OBSERVED,
    CONFIGURED,
    UNKNOWN,
}

@Serializable
enum class SignalLayer {
    SOURCE,
    DECODING,
    PROCESSING,
    ANDROID_OUTPUT,
    PHYSICAL_DEVICE,
}

@Serializable
data class SignalProvenanceItem(
    val layer: SignalLayer,
    val label: String,
    val value: String,
    val evidenceType: SignalEvidenceType,
    val originEndpointId: String,
    val freshnessMs: Long = 0L,
    val confidenceNote: String? = null,
)

