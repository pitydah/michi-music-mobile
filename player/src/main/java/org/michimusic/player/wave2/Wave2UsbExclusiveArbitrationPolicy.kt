package org.michimusic.player.wave2

/**
 * R28-USBFS (DT-AUD-006/007/008/009/032):
 * Arbitro unico entre Android Default (Tier 3A), Android 14+ Bit-Perfect (Tier 2)
 * y USBFS Exclusive (Tier 1 experimental, NO-GO por defecto en produccion).
 * Cierra regresiones de campo documentadas (Vesqen #289/#292/#294/#298 y Diretta v2.5.27).
 */
enum class UsbAudioOutputTier {
    TIER_3A_ANDROID_DEFAULT,
    TIER_2_ANDROID14_HAL_BIT_PERFECT,
    TIER_1_USBFS_EXCLUSIVE_LAB_ONLY,
}

enum class UsbTeardownStage {
    DISCARD_URBS,
    DRAIN_INFLIGHT_ZERO,
    JOIN_WORKER_THREAD,
    SET_INTERFACE_ALT0,
    CLOSE_FD,
}

enum class UsbArbitrationVerdict {
    ALLOW_TIER1_LAB_TAKEOVER,
    DENY_TIER1_NO_GO_DISABLED,
    DENY_NON_LOCAL_OR_PENDING_HANDOFF,
    DENY_EMPTY_QUEUE_OR_ZERO_FRAMES,
    DENY_CHANNEL_MISMATCH_MONO_ON_STEREO_ONLY,
    DENY_TIER2_STILL_ACTIVE_MUST_CLEAR_FIRST,
    DENY_DSP_OR_NON_TRANSPARENT,
    DENY_DEVICE_ALREADY_CLAIMED_BY_OTHER_GENERATION,
}

data class UsbArbitrationRequest(
    val deviceKey: String,
    val usbExclusiveFeatureFlagEnabled: Boolean = false,
    val isLocalPhoneOwner: Boolean,
    val hasPendingHandoff: Boolean,
    val isTransparentMode: Boolean,
    val anyLocalDspActive: Boolean,
    val queueHasActiveItem: Boolean,
    val sourceChannelCount: Int,
    val supportedDacChannelCounts: Set<Int>,
    val isTier2HalCurrentlyActive: Boolean,
    val syncModeSupportedByNativeRing: Boolean,
)

/** Exact integer PCM authorized for one lab claim. This is requested, not observed. */
data class UsbLabPcmSpec(val sampleRateHz: Int, val subslotBytes: Int, val validBits: Int,
    val serviceIntervalMicros: Int) {
    fun valid() = sampleRateHz in 8_000..384_000 && subslotBytes in 2..4 &&
        validBits in 1..(subslotBytes * 8) && serviceIntervalMicros in 125..16_000 && serviceIntervalMicros % 125 == 0
}

/** Immutable lab authorization. The provider must publish a new identity whenever
 * owner, queue, route or explicit consent changes. Never persist across process death. */
data class UsbLabClaimAuthorization(
    val request: UsbArbitrationRequest,
    val ownerRevision: Long,
    val queueEpoch: Long,
    val routeGeneration: Long,
    val consentRevision: Long,
    val pcm: UsbLabPcmSpec? = null,
    // Separate explicit laboratory consent to receive IN payload only for cadence.
    val allowImplicitFeedbackCapture: Boolean = false,
    val expectedDescriptorSha256: String? = null,
) {
    fun validFor(deviceKey: String): Boolean = request.deviceKey == deviceKey &&
        ownerRevision >= 0 && queueEpoch >= 0 && routeGeneration >= 0 && consentRevision > 0 &&
        (pcm == null || pcm.valid()) &&
        (expectedDescriptorSha256 == null || expectedDescriptorSha256.matches(Regex("[0-9a-f]{64}"))) &&
        Wave2UsbExclusiveArbitrationPolicy.preflightTier1Takeover(request).verdict ==
            UsbArbitrationVerdict.ALLOW_TIER1_LAB_TAKEOVER
}

data class UsbReclamationLease(
    val deviceKey: String,
    val sessionGeneration: Long,
    val tier: UsbAudioOutputTier,
)

data class UsbArbitrationDecision(
    val verdict: UsbArbitrationVerdict,
    val lease: UsbReclamationLease? = null,
    val mustClearTier2BeforeClaim: Boolean = false,
    val requiredTeardownOrder: List<UsbTeardownStage> = Wave2UsbExclusiveArbitrationPolicy.REQUIRED_TEARDOWN_ORDER,
    val detail: String,
)

class ProcessUsbReclamationRegistry {
    companion object { val shared = ProcessUsbReclamationRegistry() }
    private var generationCounter: Long = 0L
    private val activeLeases = HashMap<String, UsbReclamationLease>()

    @Synchronized
    fun tryAcquire(deviceKey: String, tier: UsbAudioOutputTier): UsbReclamationLease? {
        if (deviceKey.isBlank() || activeLeases.isNotEmpty() || generationCounter == Long.MAX_VALUE) return null
        val nextGen = ++generationCounter
        val lease = UsbReclamationLease(deviceKey = deviceKey, sessionGeneration = nextGen, tier = tier)
        activeLeases[deviceKey] = lease
        return lease
    }

    @Synchronized
    fun releaseIfOwned(lease: UsbReclamationLease): Boolean {
        val current = activeLeases[lease.deviceKey] ?: return false
        if (current !== lease) return false
        activeLeases.remove(lease.deviceKey)
        return true
    }

    /** Includes a quarantined descriptor-inspection reservation. */
    @Synchronized fun isQuiescent(): Boolean = activeLeases.isEmpty()

    @Synchronized fun hasExclusiveClaim(): Boolean =
        activeLeases.values.any { it.tier != UsbAudioOutputTier.TIER_3A_ANDROID_DEFAULT }

    @Synchronized
    fun currentLease(deviceKey: String): UsbReclamationLease? = activeLeases[deviceKey]

    @Synchronized
    fun isCurrentOwner(lease: UsbReclamationLease): Boolean =
        activeLeases[lease.deviceKey] === lease
}

object Wave2UsbExclusiveArbitrationPolicy {
    val REQUIRED_TEARDOWN_ORDER: List<UsbTeardownStage> = listOf(
        UsbTeardownStage.DISCARD_URBS,
        UsbTeardownStage.DRAIN_INFLIGHT_ZERO,
        UsbTeardownStage.JOIN_WORKER_THREAD,
        UsbTeardownStage.SET_INTERFACE_ALT0,
        UsbTeardownStage.CLOSE_FD,
    )

    /** Pure eligibility check: no process lease is created here. The actual host
     * acquires exactly once, immediately before opening/claiming the interface. */
    fun preflightTier1Takeover(request: UsbArbitrationRequest): UsbArbitrationDecision {
        if (!request.usbExclusiveFeatureFlagEnabled) {
            return UsbArbitrationDecision(
                verdict = UsbArbitrationVerdict.DENY_TIER1_NO_GO_DISABLED,
                detail = "USBFS Tier 1 permanece NO-GO en produccion hasta superar laboratorio fisico.",
            )
        }
        if (!request.isLocalPhoneOwner || request.hasPendingHandoff) {
            return UsbArbitrationDecision(
                verdict = UsbArbitrationVerdict.DENY_NON_LOCAL_OR_PENDING_HANDOFF,
                detail = "Solo propietario local sin handoff puede reclamar interfaz USB.",
            )
        }
        if (!request.isTransparentMode || request.anyLocalDspActive) {
            return UsbArbitrationDecision(
                verdict = UsbArbitrationVerdict.DENY_DSP_OR_NON_TRANSPARENT,
                detail = "Modo exclusivo exige TRANSPARENT y 0 DSP local activo.",
            )
        }
        if (!request.queueHasActiveItem) {
            return UsbArbitrationDecision(
                verdict = UsbArbitrationVerdict.DENY_EMPTY_QUEUE_OR_ZERO_FRAMES,
                detail = "Prohibido reclamar o anunciar USB exclusivo con cola vacia.",
            )
        }
        if (request.sourceChannelCount <= 0 || request.sourceChannelCount !in request.supportedDacChannelCounts ||
            !request.syncModeSupportedByNativeRing
        ) {
            return UsbArbitrationDecision(
                verdict = UsbArbitrationVerdict.DENY_CHANNEL_MISMATCH_MONO_ON_STEREO_ONLY,
                detail = "Canales de origen o modo de sincronizacion incompatibles con el DAC antes de claimInterface.",
            )
        }
        if (request.isTier2HalCurrentlyActive) {
            return UsbArbitrationDecision(
                verdict = UsbArbitrationVerdict.DENY_TIER2_STILL_ACTIVE_MUST_CLEAR_FIRST,
                mustClearTier2BeforeClaim = true,
                detail = "Debe ejecutarse clearPreferredMixerAttributes() de Tier 2 antes de tomar USBFS.",
            )
        }
        if (request.deviceKey.isBlank()) return UsbArbitrationDecision(
            verdict = UsbArbitrationVerdict.DENY_DEVICE_ALREADY_CLAIMED_BY_OTHER_GENERATION,
            detail = "Identidad USB ausente.")
        return UsbArbitrationDecision(
            verdict = UsbArbitrationVerdict.ALLOW_TIER1_LAB_TAKEOVER,
            detail = "Preflight de laboratorio elegible; aun no existe claim.")
    }

    /** Historical tests/standalone reservation only. Do not use before HostPort.claim:
     * the host owns the sole lease and must release it after kernel teardown. */
    @Deprecated("Use preflightTier1Takeover with the Android host, which owns its own lease")
    fun evaluateTier1Takeover(request: UsbArbitrationRequest,
        registry: ProcessUsbReclamationRegistry): UsbArbitrationDecision {
        val preflight = preflightTier1Takeover(request)
        if (preflight.verdict != UsbArbitrationVerdict.ALLOW_TIER1_LAB_TAKEOVER) return preflight
        val lease = registry.tryAcquire(request.deviceKey, UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY)
            ?: return UsbArbitrationDecision(
                verdict = UsbArbitrationVerdict.DENY_DEVICE_ALREADY_CLAIMED_BY_OTHER_GENERATION,
                detail = "El dispositivo USB ya posee un lease activo de otra generacion.",
            )
        return UsbArbitrationDecision(
            verdict = UsbArbitrationVerdict.ALLOW_TIER1_LAB_TAKEOVER,
            lease = lease,
            detail = "Lease de laboratorio USBFS concedido (gen=${lease.sessionGeneration}); sigue sin certificar playout fisico.",
        )
    }

    fun onLateTier2EventDuringUsbSession(
        usbExclusiveFeatureFlagEnabled: Boolean,
        activeLease: UsbReclamationLease?,
    ): UsbAudioOutputTier = when {
        // A feature flag cannot revoke an already acquired kernel/HAL resource.
        activeLease != null -> activeLease.tier
        !usbExclusiveFeatureFlagEnabled -> UsbAudioOutputTier.TIER_2_ANDROID14_HAL_BIT_PERFECT
        else -> UsbAudioOutputTier.TIER_2_ANDROID14_HAL_BIT_PERFECT
    }
}
