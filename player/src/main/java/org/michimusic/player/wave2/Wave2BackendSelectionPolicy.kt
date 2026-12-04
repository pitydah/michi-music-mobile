package org.michimusic.player.wave2

/**
 * WAVE 2 / R0 — pure policy, NOT a USB implementation or playback command.
 *
 * This module deliberately does not depend on Android USB APIs, a player instance,
 * Compose or AudioTrack. The future coordinator owns the serialized side effects;
 * callers MUST NOT infer that [BackendSelectionDecision.target] is actually active.
 */
enum class BackendPreference {
    AUTOMATIC,
    ANDROID_AUDIO,
    MICHI_USB_EXCLUSIVE,
}

enum class AudioBackend {
    ANDROID_MEDIA3,
    MICHI_USB_EXCLUSIVE,
}

enum class BackendDecisionReason {
    SELECTED_ANDROID,
    AUTO_ANDROID_DEFAULT,
    AUTO_USB_EXPLICITLY_ENABLED,
    USB_EXCLUSIVE_READY,
    REMOTE_ENDPOINT_UNSUPPORTED,
    USB_DEVICE_NOT_PRESENT,
    USB_PERMISSION_REQUIRED,
    UAC_PROBE_NOT_PASSED,
    USB_DRIVER_NOT_READY,
    USB_EXCLUSIVE_LEASE_UNAVAILABLE,
}

/** Readiness of the *candidate*, never evidence of a running, bit-perfect stream. */
data class UsbCandidateReadiness(
    val deviceConnected: Boolean = false,
    val permissionGranted: Boolean = false,
    val uacProbePassed: Boolean = false,
    val nativeDriverReady: Boolean = false,
    val exclusiveLeaseAvailable: Boolean = false,
) {
    val readyForRequest: Boolean
        get() = deviceConnected && permissionGranted && uacProbePassed &&
            nativeDriverReady && exclusiveLeaseAvailable
}

data class BackendSelectionContext(
    val isLocalPlaybackAuthority: Boolean,
    val usb: UsbCandidateReadiness = UsbCandidateReadiness(),
    /** Auto mode is always Android unless the user explicitly opted into exclusive USB. */
    val automaticExclusiveOptIn: Boolean = false,
)

data class BackendSelectionDecision(
    val preference: BackendPreference,
    /**
     * A requested target, NOT an observed or verified output. Null means reject the
     * request and keep the current backend and transport untouched.
     */
    val target: AudioBackend?,
    val reason: BackendDecisionReason,
) {
    val accepted: Boolean get() = target != null
}

/**
 * No permission prompt, hotplug, decoder reinitialization or transport action here.
 * Missing permissions MUST trigger an explicit prompt from a user interaction later.
 */
object Wave2BackendSelectionPolicy {
    fun decide(
        preference: BackendPreference,
        context: BackendSelectionContext,
    ): BackendSelectionDecision {
        if (!context.isLocalPlaybackAuthority) {
            return reject(preference, BackendDecisionReason.REMOTE_ENDPOINT_UNSUPPORTED)
        }
        return when (preference) {
            BackendPreference.ANDROID_AUDIO -> BackendSelectionDecision(
                preference, AudioBackend.ANDROID_MEDIA3, BackendDecisionReason.SELECTED_ANDROID,
            )
            BackendPreference.AUTOMATIC -> {
                if (context.automaticExclusiveOptIn && context.usb.readyForRequest) {
                    BackendSelectionDecision(
                        preference, AudioBackend.MICHI_USB_EXCLUSIVE,
                        BackendDecisionReason.AUTO_USB_EXPLICITLY_ENABLED,
                    )
                } else {
                    BackendSelectionDecision(
                        preference, AudioBackend.ANDROID_MEDIA3,
                        BackendDecisionReason.AUTO_ANDROID_DEFAULT,
                    )
                }
            }
            BackendPreference.MICHI_USB_EXCLUSIVE -> {
                val usb = context.usb
                when {
                    !usb.deviceConnected -> reject(preference, BackendDecisionReason.USB_DEVICE_NOT_PRESENT)
                    !usb.permissionGranted -> reject(preference, BackendDecisionReason.USB_PERMISSION_REQUIRED)
                    !usb.uacProbePassed -> reject(preference, BackendDecisionReason.UAC_PROBE_NOT_PASSED)
                    !usb.nativeDriverReady -> reject(preference, BackendDecisionReason.USB_DRIVER_NOT_READY)
                    !usb.exclusiveLeaseAvailable -> reject(preference, BackendDecisionReason.USB_EXCLUSIVE_LEASE_UNAVAILABLE)
                    else -> BackendSelectionDecision(
                        preference, AudioBackend.MICHI_USB_EXCLUSIVE,
                        BackendDecisionReason.USB_EXCLUSIVE_READY,
                    )
                }
            }
        }
    }

    private fun reject(preference: BackendPreference, reason: BackendDecisionReason) =
        BackendSelectionDecision(preference, target = null, reason = reason)
}

/** A transport identity snapshot; positions are monotonic only within one source. */
enum class Wave2TransportState { PLAYING, PAUSED, STOPPED }

data class Wave2PlaybackSnapshot(
    val trackCanonicalId: String?,
    val queueCanonicalIds: List<String>,
    val queueIndex: Int,
    val positionMs: Long,
    val transport: Wave2TransportState,
    val endpointId: String,
) {
    init { require(positionMs >= 0L) { "Position must be nonnegative" } }
}

enum class Wave2TransitionViolation {
    TRACK_CHANGED,
    QUEUE_CHANGED,
    QUEUE_INDEX_CHANGED,
    TRANSPORT_CHANGED,
    ENDPOINT_CHANGED,
    POSITION_DRIFT,
}

/**
 * A coordinator MUST validate its before/after snapshots before reporting success.
 * The position tolerance is an explicit policy parameter, never implicit autoplay.
 * A playing source advances normally; choose tolerance from measured transition time.
 */
object Wave2TransitionInvariants {
    /**
     * Offset-aware preservation check for a handoff observed after elapsed audible time.
     * PAUSED/STOPPED must remain at the original position (no synthetic progression).
     * elapsedAudibleMs is measured by the caller, NEVER inferred from wall clock.
     */
    fun violationsWithElapsed(
        before: Wave2PlaybackSnapshot,
        after: Wave2PlaybackSnapshot,
        elapsedAudibleMs: Long,
        positionToleranceMs: Long,
    ): Set<Wave2TransitionViolation> {
        require(elapsedAudibleMs >= 0 && positionToleranceMs >= 0)
        val expectedProgress = if (before.transport == Wave2TransportState.PLAYING) elapsedAudibleMs else 0L
        val expectedPosition = if (Long.MAX_VALUE - before.positionMs < expectedProgress) Long.MAX_VALUE
            else before.positionMs + expectedProgress
        val structural = violations(before, after, Long.MAX_VALUE) - Wave2TransitionViolation.POSITION_DRIFT
        val positionDistance = if (after.positionMs >= expectedPosition) after.positionMs - expectedPosition
            else expectedPosition - after.positionMs
        return if (positionDistance > positionToleranceMs) structural + Wave2TransitionViolation.POSITION_DRIFT
            else structural
    }

    fun violations(
        before: Wave2PlaybackSnapshot,
        after: Wave2PlaybackSnapshot,
        positionToleranceMs: Long,
    ): Set<Wave2TransitionViolation> {
        require(positionToleranceMs >= 0L) { "Tolerance cannot be negative" }
        val issues = mutableSetOf<Wave2TransitionViolation>()
        if (before.trackCanonicalId != after.trackCanonicalId) issues += Wave2TransitionViolation.TRACK_CHANGED
        if (before.queueCanonicalIds != after.queueCanonicalIds) issues += Wave2TransitionViolation.QUEUE_CHANGED
        if (before.queueIndex != after.queueIndex) issues += Wave2TransitionViolation.QUEUE_INDEX_CHANGED
        if (before.transport != after.transport) issues += Wave2TransitionViolation.TRANSPORT_CHANGED
        if (before.endpointId != after.endpointId) issues += Wave2TransitionViolation.ENDPOINT_CHANGED
        val distance = if (after.positionMs >= before.positionMs) {
            after.positionMs - before.positionMs
        } else {
            before.positionMs - after.positionMs
        }
        if (distance > positionToleranceMs) issues += Wave2TransitionViolation.POSITION_DRIFT
        return issues
    }
}
