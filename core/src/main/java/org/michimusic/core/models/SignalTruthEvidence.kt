package org.michimusic.core.models

import kotlinx.serialization.Serializable

/**
 * Versioned ownership fence for *one* audio playback observation.
 *
 * Do not confuse these generation numbers with RTP sequence/SSRC. In particular,
 * an observation with a different library/queue-entry identity must not survive
 * A -> B -> A when the same catalog track id is played again.
 *
 * v1 is intentionally additive and does not change AudioSignalObservation.
 * Session and endpoint identifiers must be opaque, never raw filesystem paths.
 */
@Serializable
data class SignalTruthEpoch(
    val playbackSessionId: String,
    val trackGeneration: Long,
    val decoderGeneration: Long,
    val audioTrackGeneration: Long,
    val routeGeneration: Long,
    val endpointId: String,
    val mediaEpoch: Long,
    val sourceId: String? = null,
    val queueEntryId: String? = null,
    /** RTP sender lease; never infer from packet counts. */
    val rtpSenderGeneration: Long = 0L,
    val rtpSsrc: Long? = null,
    val transportSessionId: String? = null,
    val schemaVersion: Int = 1,
)

@Serializable
enum class EvidenceAuthority {
    FILE_METADATA, MEDIA3_INPUT, PCM_PROCESSOR, AUDIOTRACK_EVENT,
    EFFECT_CONFIG, DSP_FRAME_COUNTER, ANDROID_ROUTE,
    RTP_SENDER, RTP_RECEIVER, REMOTE_SELF_REPORT, UNKNOWN,
}

@Serializable
enum class EvidenceState { DECLARED, CONFIGURED, OBSERVED, STALE, UNKNOWN }

/** Do not collapse RTP sent, RTP received, and physical DAC output into one layer. */
@Serializable
enum class SignalTruthEvidenceStage {
    SOURCE, DECODER_INPUT, PCM_PROCESSOR, DSP_APPLIED, POST_DSP_PCM, EFFECT_CONFIGURATION,
    ANDROID_AUDIO_TRACK, ANDROID_ROUTE, RTP_SENDER, RTP_RECEIVER, REMOTE_SELF_REPORT,
}

@Serializable
data class SignalTruthReceipt(
    val epoch: SignalTruthEpoch,
    val stage: SignalTruthEvidenceStage,
    val authority: EvidenceAuthority,
    val state: EvidenceState,
    /** Monotonic milliseconds from the same process clock (NOT wall-clock UTC). */
    val observedAtElapsedMs: Long?,
    val expiresAtElapsedMs: Long?,
    val claim: String,
    val invalidationReason: String? = null,
    val schemaVersion: Int = 1,
)

/** A rejected receipt never contributes a currently observed value. */
enum class SignalTruthEvidenceVerdict {
    ACCEPTED, STALE, UNKNOWN, WRONG_OWNER, WRONG_EPOCH,
    WRONG_AUTHORITY, INVALID_TIME, INVALID_CONTRACT, UNTRUSTED_RECEIVER,
}

/** Epistemic classification explaining HOW a claim was obtained (not a quality score). */
@Serializable
enum class SignalTruthEpistemicClass {
    E1_DECLARED,
    E2_REQUESTED,
    E3_CONFIGURED,
    E4_OBSERVED,
    E5_INFERRED,
    E6_REPORTED,
    E7_INDEPENDENT,
    E8_EXPIRED,
    E9_UNKNOWN,
}

/** Measurement coverage across window, segment, or whole track. */
@Serializable
enum class SignalMeasurementCoverage {
    NONE,
    WARMING_UP,
    PARTIAL,
    COMPLETE,
    DISCONTINUOUS,
}

/** Explicit signal-level state so measured digital silence is distinct from missing data. */
@Serializable
enum class SignalLevelState {
    SIN_DATOS,
    CALENTANDO,
    CERO_MEDIDO,
    VALOR_FINITO,
    BAJO_UMBRAL,
    INTERRUMPIDO,
    INVALIDO,
}

/** Structured owner key replacing fragile '/'-joined strings. */
@Serializable
data class SignalTruthOwnerKey(
    val endpointId: String,
    val sourceKind: String,
    val sourceOwnerId: String,
    val trackId: String,
    val queueEntryId: String,
    val rtpSessionId: String,
    val trackGeneration: Long,
    val audioTrackGeneration: Long,
    val routeGeneration: Long,
) {
    fun toStableKey(): String = listOf(
        endpointId,
        sourceKind,
        sourceOwnerId,
        trackId,
        queueEntryId,
        rtpSessionId,
        trackGeneration.toString(),
        audioTrackGeneration.toString(),
        routeGeneration.toString(),
    ).joinToString("|") { part -> "${part.length}:$part" }
}

/** Pure, allocation-light v1 gate. Callers must supply *live* ownership and a monotonic clock. */
object SignalTruthEvidencePolicy {
    const val SCHEMA_VERSION = 1
    /** Maximum elapsed idle time since last real sample/frame advance for live motion. */
    const val ACTIVITY_MAX_IDLE_MS = 500L

    fun isActivityFresh(lastAdvanceElapsedMs: Long, nowElapsedMs: Long): Boolean {
        if (lastAdvanceElapsedMs <= 0L || nowElapsedMs < lastAdvanceElapsedMs) return false
        return nowElapsedMs - lastAdvanceElapsedMs < ACTIVITY_MAX_IDLE_MS
    }

    fun evaluate(
        receipt: SignalTruthReceipt,
        active: SignalTruthEpoch,
        nowElapsedMs: Long,
    ): SignalTruthEvidenceVerdict {
        val epoch = receipt.epoch
        if (receipt.schemaVersion != SCHEMA_VERSION ||
            epoch.schemaVersion != SCHEMA_VERSION || active.schemaVersion != SCHEMA_VERSION ||
            !validEpoch(epoch) || !validEpoch(active) || receipt.claim.isBlank() || nowElapsedMs < 0L
        ) return SignalTruthEvidenceVerdict.INVALID_CONTRACT

        if (epoch.playbackSessionId != active.playbackSessionId ||
            epoch.endpointId != active.endpointId ||
            epoch.sourceId != active.sourceId ||
            epoch.queueEntryId != active.queueEntryId
        ) return SignalTruthEvidenceVerdict.WRONG_OWNER

        if (epoch.trackGeneration != active.trackGeneration || epoch.mediaEpoch != active.mediaEpoch ||
            (needsTransport(receipt.stage) &&
                (epoch.rtpSenderGeneration <= 0L || epoch.rtpSenderGeneration != active.rtpSenderGeneration ||
                    epoch.rtpSsrc == null || epoch.rtpSsrc != active.rtpSsrc ||
                    epoch.transportSessionId.isNullOrBlank() || epoch.transportSessionId != active.transportSessionId)) ||
            (needsDecoder(receipt.stage) &&
                (epoch.decoderGeneration <= 0L || epoch.decoderGeneration != active.decoderGeneration)) ||
            (needsAudioTrack(receipt.stage) &&
                (epoch.audioTrackGeneration <= 0L || epoch.audioTrackGeneration != active.audioTrackGeneration)) ||
            (needsRoute(receipt.stage) &&
                (epoch.routeGeneration <= 0L || epoch.routeGeneration != active.routeGeneration))
        ) return SignalTruthEvidenceVerdict.WRONG_EPOCH

        // Current audio observations require a source and unique queue instance.
        // An unknown owner may be DECLARED/CONFIGURED, but never OBSERVED.
        if (receipt.state == EvidenceState.OBSERVED &&
            (epoch.sourceId.isNullOrBlank() || epoch.queueEntryId.isNullOrBlank())
        ) return SignalTruthEvidenceVerdict.INVALID_CONTRACT

        if (receipt.authority != authorityFor(receipt.stage)) {
            return SignalTruthEvidenceVerdict.WRONG_AUTHORITY
        }
        // The authority is a *type*, not a licence to claim an observation.
        // Metadata/configuration/self-report can NEVER become observed telemetry.
        if (!allowedState(receipt.stage, receipt.state)) {
            return SignalTruthEvidenceVerdict.INVALID_CONTRACT
        }
        // An invalidation is effective immediately, even inside the old TTL.
        // Empty reasons indicate a malformed receipt, not valid evidence.
        receipt.invalidationReason?.let { reason ->
            return if (reason.isBlank()) SignalTruthEvidenceVerdict.INVALID_CONTRACT
                else SignalTruthEvidenceVerdict.STALE
        }
        // No authenticated receiver-attestation adapter exists in the product yet.
        // A caller-controlled Boolean is NOT proof; fail closed even for a matching
        // session/SSRC. This may be relaxed only with a verified protocol-bound proof.
        if (receipt.stage == SignalTruthEvidenceStage.RTP_RECEIVER &&
            receipt.state == EvidenceState.OBSERVED
        ) return SignalTruthEvidenceVerdict.UNTRUSTED_RECEIVER

        if (receipt.state == EvidenceState.UNKNOWN) return SignalTruthEvidenceVerdict.UNKNOWN
        if (receipt.state == EvidenceState.STALE) return SignalTruthEvidenceVerdict.STALE

        val whenObserved = receipt.observedAtElapsedMs
        val expires = receipt.expiresAtElapsedMs
        if (whenObserved != null && (whenObserved < 0L || whenObserved > nowElapsedMs)) {
            return SignalTruthEvidenceVerdict.INVALID_TIME
        }
        if (expires != null && (whenObserved == null || expires < whenObserved)) {
            return SignalTruthEvidenceVerdict.INVALID_TIME
        }
        if (receipt.state == EvidenceState.OBSERVED) {
            if (whenObserved == null || expires == null) return SignalTruthEvidenceVerdict.INVALID_TIME
            // elapsed timestamps are >=0, so subtraction cannot overflow if
            // expires >= whenObserved. Observed evidence must have a finite TTL.
            if (expires <= whenObserved || expires - whenObserved > maxObservedTtlMs(receipt.stage)) {
                return SignalTruthEvidenceVerdict.INVALID_TIME
            }
        }
        if (expires != null && nowElapsedMs >= expires) return SignalTruthEvidenceVerdict.STALE
        return SignalTruthEvidenceVerdict.ACCEPTED
    }

    /** Never promote CONFIGURED or DECLARED into a claim of actual processing. */
    fun isObserved(
        receipt: SignalTruthReceipt,
        active: SignalTruthEpoch,
        nowElapsedMs: Long,
    ): Boolean = receipt.state == EvidenceState.OBSERVED &&
        evaluate(receipt, active, nowElapsedMs) == SignalTruthEvidenceVerdict.ACCEPTED

    private fun validEpoch(epoch: SignalTruthEpoch): Boolean =
        epoch.playbackSessionId.isNotBlank() && epoch.endpointId.isNotBlank() &&
            epoch.trackGeneration > 0L && epoch.mediaEpoch > 0L &&
            epoch.decoderGeneration >= 0L && epoch.audioTrackGeneration >= 0L &&
            epoch.routeGeneration >= 0L && epoch.rtpSenderGeneration >= 0L &&
            (epoch.transportSessionId == null || epoch.transportSessionId.isNotBlank()) &&
            (epoch.sourceId == null || epoch.sourceId.isNotBlank()) &&
            (epoch.queueEntryId == null || epoch.queueEntryId.isNotBlank())

    private fun needsTransport(stage: SignalTruthEvidenceStage): Boolean = when (stage) {
        SignalTruthEvidenceStage.RTP_SENDER, SignalTruthEvidenceStage.RTP_RECEIVER -> true
        else -> false
    }

    private fun needsDecoder(stage: SignalTruthEvidenceStage): Boolean = when (stage) {
        SignalTruthEvidenceStage.DECODER_INPUT,
        SignalTruthEvidenceStage.PCM_PROCESSOR,
        SignalTruthEvidenceStage.DSP_APPLIED,
        SignalTruthEvidenceStage.POST_DSP_PCM -> true
        else -> false
    }

    private fun needsAudioTrack(stage: SignalTruthEvidenceStage): Boolean = when (stage) {
        SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, SignalTruthEvidenceStage.ANDROID_ROUTE -> true
        else -> false
    }

    private fun needsRoute(stage: SignalTruthEvidenceStage): Boolean = when (stage) {
        SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK,
        SignalTruthEvidenceStage.ANDROID_ROUTE,
        SignalTruthEvidenceStage.EFFECT_CONFIGURATION -> true
        else -> false
    }

    /** Explicit stage × allowed-state policy. UNKNOWN/STALE carry no live evidence. */
    private fun allowedState(stage: SignalTruthEvidenceStage, state: EvidenceState): Boolean {
        if (state == EvidenceState.UNKNOWN || state == EvidenceState.STALE) return true
        return when (stage) {
            SignalTruthEvidenceStage.SOURCE -> state == EvidenceState.DECLARED
            SignalTruthEvidenceStage.EFFECT_CONFIGURATION -> state == EvidenceState.CONFIGURED
            SignalTruthEvidenceStage.REMOTE_SELF_REPORT ->
                state == EvidenceState.DECLARED || state == EvidenceState.CONFIGURED
            SignalTruthEvidenceStage.DECODER_INPUT,
            SignalTruthEvidenceStage.ANDROID_ROUTE -> state == EvidenceState.OBSERVED
            SignalTruthEvidenceStage.PCM_PROCESSOR,
            SignalTruthEvidenceStage.DSP_APPLIED,
            SignalTruthEvidenceStage.POST_DSP_PCM,
            SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK,
            SignalTruthEvidenceStage.RTP_SENDER,
            SignalTruthEvidenceStage.RTP_RECEIVER ->
                state == EvidenceState.OBSERVED || state == EvidenceState.CONFIGURED
        }
    }

    /** Conservative, stage-scoped monotonic freshness ceilings (NOT a DAC proof). */
    private fun maxObservedTtlMs(stage: SignalTruthEvidenceStage): Long = when (stage) {
        SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK,
        SignalTruthEvidenceStage.ANDROID_ROUTE -> 5_000L
        SignalTruthEvidenceStage.RTP_SENDER,
        SignalTruthEvidenceStage.RTP_RECEIVER -> 3_000L
        SignalTruthEvidenceStage.POST_DSP_PCM -> 3_000L
        SignalTruthEvidenceStage.PCM_PROCESSOR,
        SignalTruthEvidenceStage.DSP_APPLIED,
        SignalTruthEvidenceStage.DECODER_INPUT -> 15_000L
        SignalTruthEvidenceStage.SOURCE,
        SignalTruthEvidenceStage.EFFECT_CONFIGURATION,
        SignalTruthEvidenceStage.REMOTE_SELF_REPORT -> 0L // never OBSERVED
    }

    private fun authorityFor(stage: SignalTruthEvidenceStage): EvidenceAuthority = when (stage) {
        SignalTruthEvidenceStage.SOURCE -> EvidenceAuthority.FILE_METADATA
        SignalTruthEvidenceStage.DECODER_INPUT -> EvidenceAuthority.MEDIA3_INPUT
        SignalTruthEvidenceStage.PCM_PROCESSOR -> EvidenceAuthority.PCM_PROCESSOR
        SignalTruthEvidenceStage.DSP_APPLIED -> EvidenceAuthority.DSP_FRAME_COUNTER
        SignalTruthEvidenceStage.POST_DSP_PCM -> EvidenceAuthority.PCM_PROCESSOR
        SignalTruthEvidenceStage.EFFECT_CONFIGURATION -> EvidenceAuthority.EFFECT_CONFIG
        SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK -> EvidenceAuthority.AUDIOTRACK_EVENT
        SignalTruthEvidenceStage.ANDROID_ROUTE -> EvidenceAuthority.ANDROID_ROUTE
        SignalTruthEvidenceStage.RTP_SENDER -> EvidenceAuthority.RTP_SENDER
        SignalTruthEvidenceStage.RTP_RECEIVER -> EvidenceAuthority.RTP_RECEIVER
        SignalTruthEvidenceStage.REMOTE_SELF_REPORT -> EvidenceAuthority.REMOTE_SELF_REPORT
    }
}
