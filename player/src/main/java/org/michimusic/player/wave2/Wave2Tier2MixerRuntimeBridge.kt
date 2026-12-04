package org.michimusic.player.wave2

/**
 * R28-DIAG (DT-AUD-032, DT-AUD-005/019):
 * Puente runtime desacoplado (testeable 100 % en JVM) hacia AudioManager API 34+
 * (getSupportedMixerAttributes, setPreferredMixerAttributes, getPreferredMixerAttributes,
 * clearPreferredMixerAttributes, add/removeOnPreferredMixerAttributesChangedListener).
 */
data class Tier2MixerProfileSpec(
    val sampleRateHz: Int,
    val encoding: Int, // Android AudioFormat encoding, NOT Media3 C encoding
    val channelMask: Int,
    val isBitPerfectBehavior: Boolean,
    val channelIndexMask: Int = 0,
)

interface Tier2PlatformMixerPort {
    fun getSupportedMixerProfiles(deviceId: Int): List<Tier2MixerProfileSpec>
    fun setPreferredMixerProfile(deviceId: Int, profile: Tier2MixerProfileSpec): Boolean
    fun getPreferredMixerProfile(deviceId: Int): Tier2MixerProfileSpec?
    fun clearPreferredMixerProfile(deviceId: Int): Boolean
    /** Verify cleanup of OWN mutations before releasing the lease. A platform port
     * that proves no claim or mutation was acquired may succeed without inspecting
     * or clearing a foreign preference. The legacy default checks actual absence. */
    fun clearAndVerifyPreferredMixerProfile(deviceId: Int): Boolean =
        clearPreferredMixerProfile(deviceId) && getPreferredMixerProfile(deviceId) == null
    fun registerPreferredMixerListener(onChanged: (deviceId: Int, activeProfile: Tier2MixerProfileSpec?) -> Unit): Boolean
    fun unregisterPreferredMixerListener()
}

enum class Tier2BridgeState {
    INACTIVE_HAL_UNKNOWN,
    ACTIVE_HAL_PREFERENCE_CONFIRMED,
    REVOKED_BY_SYSTEM_LISTENER,
    SAFE_PAUSED_RATE_EXCLUDED,
    BLOCKED_INELIGIBLE,
}

data class Tier2RuntimeDiagnosticsSnapshot(
    val state: Tier2BridgeState,
    val deviceId: Int?,
    val confirmedProfile: Tier2MixerProfileSpec?,
    val requiresFullScaleVolumeWarning: Boolean,
    val volumeWarningMessage: String,
    val halPreferenceOnlyNotPhysicalDac: Boolean = true,
    val detail: String,
    val cleanupPendingDeviceIds: Set<Int> = emptySet(),
)

/** Historical control-plane result only. Never authorizes PCM or physical bit-perfect. */
enum class Tier2HalQualification { REJECTED, READBACK_AND_CLEAR_CONFIRMED, CLEANUP_UNCERTAIN }

class Wave2Tier2MixerRuntimeBridge(
    private val port: Tier2PlatformMixerPort,
    private val exclusions: Wave2Tier2SessionExclusions = Wave2Tier2SessionExclusions(),
    private val onPreferenceRevoked: () -> Unit = {},
) {
    private val cleanupPending = linkedSetOf<Int>()
    private var listenerRegistered: Boolean = false
    private var listenerGeneration = 0L
    private var activeDeviceId: Int? = null
    private var confirmedProfile: Tier2MixerProfileSpec? = null
    private var state: Tier2BridgeState = Tier2BridgeState.INACTIVE_HAL_UNKNOWN
    private var lastDetail: String = "Sin negociacion Tier 2 activa."
    private var lastSafetyAdvisory: Tier2AudioSafetyAdvisory =
        Wave2Tier2MixerLifecyclePolicy.evaluateAudioSafety(hasControllableHardwareVolume = false)

    // Revoke evidence before calling the platform; a failed clear must not be
    // interpreted as a successful transition to the default mixer.
    private fun clearOwned(deviceId: Int): Boolean {
        if (activeDeviceId == deviceId) {
            activeDeviceId = null
            confirmedProfile = null
            state = Tier2BridgeState.INACTIVE_HAL_UNKNOWN
        }
        cleanupPending.add(deviceId)
        val cleared = try {
            port.clearAndVerifyPreferredMixerProfile(deviceId)
        } catch (_: RuntimeException) { false }
        if (cleared) cleanupPending.remove(deviceId)
        return cleared
    }

    private fun cleanupBlocked(): Tier2RuntimeDiagnosticsSnapshot {
        confirmedProfile = null
        activeDeviceId = null
        state = Tier2BridgeState.INACTIVE_HAL_UNKNOWN
        lastDetail = "No se pudo verificar la limpieza HAL; no instalar otra preferencia hasta resolverla."
        return snapshotLocked()
    }

    /** No-playback HAL transaction, distinct from negotiate/admission.
     * Caller supplies the stopped-owner reservation and checks it on every boundary.
     * Never publishes an active profile, never constructs an AudioTrack. */
    @Synchronized
    internal fun qualifyStopped(deviceId: Int, profile: Tier2MixerProfileSpec,
        stoppedCurrent: () -> Boolean): Tier2HalQualification {
        fun current() = runCatching { stoppedCurrent() }.getOrDefault(false)
        if (activeDeviceId != null || confirmedProfile != null || cleanupPending.isNotEmpty() || listenerRegistered ||
            deviceId <= 0 || !profile.isBitPerfectBehavior || profile.encoding !in setOf(2,21,22) ||
            profile.sampleRateHz !in 8_000..384_000 || profile.channelMask !in setOf(4,12) || profile.channelIndexMask != 0 ||
            exclusions.isRejected(deviceId, profile.sampleRateHz) || !current()) return Tier2HalQualification.REJECTED
        val eligible = runCatching {
            port.getSupportedMixerProfiles(deviceId).count { it == profile } == 1 &&
                current() && port.getPreferredMixerProfile(deviceId) == null && current()
        }.getOrDefault(false)
        // A revoked pre-write ticket must not call even the cleanup port:
        // no mutation was attempted, so there is no owned obligation.
        if (!eligible || !current()) return Tier2HalQualification.REJECTED
        var verified = false
        var cleaned = false
        // A false/throwing setter can have side effects. Always use the same
        // ownership-aware clear even when the platform rejects the operation.
        try {
            verified = port.setPreferredMixerProfile(deviceId, profile) && current() &&
                port.getPreferredMixerProfile(deviceId) == profile && current()
        } catch (_: RuntimeException) { verified = false }
        finally { cleaned = clearOwned(deviceId) }
        state = Tier2BridgeState.INACTIVE_HAL_UNKNOWN
        lastDetail = if (cleaned) "Calificacion HAL terminada sin AudioOutput ni permiso PCM."
            else "Calificacion HAL: limpieza incierta; no abrir otra salida."
        return when {
            !cleaned -> Tier2HalQualification.CLEANUP_UNCERTAIN
            verified && current() -> Tier2HalQualification.READBACK_AND_CLEAR_CONFIRMED
            else -> Tier2HalQualification.REJECTED
        }
    }

    @Synchronized
    fun negotiate(
        sdkInt: Int,
        deviceId: Int,
        isUsbOutput: Boolean,
        isMultiRouteApi36: Boolean,
        isTransparentMode: Boolean,
        anyLocalDspActive: Boolean,
        sourceSampleRateHz: Int,
        preferredIntegerEncodings: List<Int>,
        sourceChannelMask: Int,
        hasControllableHardwareVolume: Boolean,
    ): Tier2RuntimeDiagnosticsSnapshot {
        lastSafetyAdvisory = Wave2Tier2MixerLifecyclePolicy.evaluateAudioSafety(hasControllableHardwareVolume)
        for (pending in cleanupPending.toList()) {
            if (!clearOwned(pending)) return cleanupBlocked()
        }
        if (activeDeviceId != null && activeDeviceId != deviceId) {
            if (!clearOwned(activeDeviceId!!)) return cleanupBlocked()
            activeDeviceId = null
            confirmedProfile = null
            state = Tier2BridgeState.INACTIVE_HAL_UNKNOWN
        }
        if (sdkInt < 34 || deviceId <= 0 || !isUsbOutput || isMultiRouteApi36 ||
            !isTransparentMode || anyLocalDspActive || !hasControllableHardwareVolume || sourceSampleRateHz <= 0
        ) {
            if (activeDeviceId != null) {
                if (!clearOwned(activeDeviceId!!)) return cleanupBlocked()
            }
            confirmedProfile = null
            activeDeviceId = null
            state = Tier2BridgeState.BLOCKED_INELIGIBLE
            lastDetail = "Ruta no elegible para Tier 2 (requiere API 34+, USB unico, modo Sin efectos y 0 DSP)."
            return snapshotLocked()
        }
        if (exclusions.isRejected(deviceId, sourceSampleRateHz)) {
            if (activeDeviceId == deviceId && !clearOwned(deviceId)) return cleanupBlocked()
            activeDeviceId = null
            confirmedProfile = null
            state = Tier2BridgeState.BLOCKED_INELIGIBLE
            lastDetail = "Tasa $sourceSampleRateHz Hz excluida solo para Tier 2 en esta sesion USB; mixer estandar disponible."
            return snapshotLocked()
        }
        val supported = try { port.getSupportedMixerProfiles(deviceId) } catch (_: RuntimeException) {
            if (activeDeviceId == deviceId && !clearOwned(deviceId)) return cleanupBlocked()
            state = Tier2BridgeState.INACTIVE_HAL_UNKNOWN
            lastDetail = "HAL no permite consultar perfiles."
            return snapshotLocked()
        }
            .filter { it.isBitPerfectBehavior && it.encoding in setOf(2, 21, 22) &&
                it.sampleRateHz == sourceSampleRateHz && it.channelMask == sourceChannelMask && it.channelIndexMask == 0 }
        val chosen = preferredIntegerEncodings.firstNotNullOfOrNull { enc ->
            supported.firstOrNull { it.encoding == enc }
        }
        if (chosen == null) {
            if (activeDeviceId == deviceId && !clearOwned(deviceId)) return cleanupBlocked()
            activeDeviceId = null
            confirmedProfile = null
            state = Tier2BridgeState.INACTIVE_HAL_UNKNOWN
            lastDetail = "HAL OEM sin perfil entero BIT_PERFECT para $sourceSampleRateHz Hz."
            return snapshotLocked()
        }
        if (!listenerRegistered) {
            val generation = ++listenerGeneration
            listenerRegistered = try {
                port.registerPreferredMixerListener { changedDevId, newProfile ->
                    onRegisteredListenerEvent(generation, changedDevId, newProfile)
                }
            } catch (_: RuntimeException) { false }
        }
        if (!listenerRegistered) {
            confirmedProfile = null
            state = Tier2BridgeState.INACTIVE_HAL_UNKNOWN
            lastDetail = "Listener HAL no disponible: no se instala una preferencia sin revocacion observable."
            return snapshotLocked()
        }
        // A throwing set can still have side effects; always attempt cleanup.
        val applied = try { port.setPreferredMixerProfile(deviceId, chosen) } catch (_: RuntimeException) { false }
        val readback = if (applied) try { port.getPreferredMixerProfile(deviceId) } catch (_: RuntimeException) { null } else null
        val verified = applied && readback == chosen
        if (!verified) {
            if (!clearOwned(deviceId)) return cleanupBlocked()
            activeDeviceId = null
            confirmedProfile = null
            state = Tier2BridgeState.INACTIVE_HAL_UNKNOWN
            lastDetail = "HAL rechazo o no confirmo en readback MIXER_BEHAVIOR_BIT_PERFECT."
            return snapshotLocked()
        }
        activeDeviceId = deviceId
        confirmedProfile = readback
        state = Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED
        lastDetail = "Preferencia HAL API 34+ confirmada en readback ($sourceSampleRateHz Hz); no certifica silicio DAC."
        return snapshotLocked()
    }

    @Synchronized
    private fun onRegisteredListenerEvent(generation: Long, deviceId: Int, profile: Tier2MixerProfileSpec?) {
        if (listenerRegistered && generation == listenerGeneration) {
            onPlatformPreferredMixerChanged(deviceId, profile)
        }
    }

    @Synchronized
    fun onPlatformPreferredMixerChanged(deviceId: Int, activeProfile: Tier2MixerProfileSpec?): Tier2LifecycleDecision? {
        if (activeDeviceId == null || activeDeviceId != deviceId) return null
        val stillValid = confirmedProfile != null && activeProfile == confirmedProfile
        if (stillValid) return null
        val decision = Wave2Tier2MixerLifecyclePolicy.onLifecycleEvent(
            event = Tier2LifecycleEvent.PREFERRED_MIXER_LISTENER_REVOKED,
            tier2WasConfirmedActive = state == Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED,
            isUsbDetaching = false,
        )
        confirmedProfile = null
        state = Tier2BridgeState.REVOKED_BY_SYSTEM_LISTENER
        lastDetail = decision.reason
        // The owner schedules cleanup; never restart playback from a HAL callback.
        runCatching { onPreferenceRevoked() }
        return decision
    }

    @Synchronized
    fun onAudioTrackFailure(
        deviceId: Int,
        sampleRateHz: Int,
        isUninitialized: Boolean,
        isUsbDetaching: Boolean,
    ): Tier2LifecycleDecision {
        // Events from an older renderer/device must not revoke the new session.
        if (activeDeviceId != deviceId) {
            return Wave2Tier2MixerLifecyclePolicy.onLifecycleEvent(
                event = Tier2LifecycleEvent.PREFERRED_MIXER_LISTENER_REVOKED,
                tier2WasConfirmedActive = false,
                isUsbDetaching = false,
            )
        }
        val event = if (isUninitialized) Tier2LifecycleEvent.AUDIOTRACK_STATE_UNINITIALIZED
        else Tier2LifecycleEvent.AUDIOTRACK_INIT_OR_WRITE_FAILURE
        val decision = Wave2Tier2MixerLifecyclePolicy.onLifecycleEvent(
            event = event,
            tier2WasConfirmedActive = state == Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED && activeDeviceId == deviceId,
            isUsbDetaching = isUsbDetaching,
        )
        if (decision.mustClearPreferredMixerAttributes && deviceId > 0) {
            clearOwned(deviceId)
        }
        if (decision.excludeRateInTier2Only) {
            exclusions.markRejected(deviceId, sampleRateHz)
        }
        if (decision.clearAllExclusionsForDevice) {
            exclusions.clearDevice(deviceId)
        }
        confirmedProfile = null
        state = Tier2BridgeState.SAFE_PAUSED_RATE_EXCLUDED
        lastDetail = if (cleanupPending.isNotEmpty()) decision.reason + " Limpieza HAL pendiente." else decision.reason
        return decision
    }

    @Synchronized
    fun onUsbDetached(deviceId: Int): Tier2LifecycleDecision {
        val decision = Wave2Tier2MixerLifecyclePolicy.onLifecycleEvent(
            event = Tier2LifecycleEvent.USB_DEVICE_DETACHED,
            tier2WasConfirmedActive = state == Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED && activeDeviceId == deviceId,
            isUsbDetaching = true,
        )
        val wasActive = activeDeviceId == deviceId
        if (wasActive || deviceId in cleanupPending) clearOwned(deviceId)
        exclusions.clearDevice(deviceId)
        if (wasActive) {
            activeDeviceId = null
            confirmedProfile = null
            state = Tier2BridgeState.INACTIVE_HAL_UNKNOWN
            lastDetail = if (cleanupPending.isNotEmpty()) decision.reason + " Limpieza HAL pendiente." else decision.reason
        }
        return decision
    }

    @Synchronized
    fun close() { revokeKeepingExclusions(); exclusions.clearAll() }

    @Synchronized
    fun revokeKeepingExclusions() {
        activeDeviceId?.let { cleanupPending.add(it) }
        for (pending in cleanupPending.toList()) clearOwned(pending)
        ++listenerGeneration
        if (listenerRegistered) {
            listenerRegistered = false
            try { port.unregisterPreferredMixerListener() } catch (_: RuntimeException) { /* generation already invalidated */ }
        }
        activeDeviceId = null
        confirmedProfile = null
        state = Tier2BridgeState.INACTIVE_HAL_UNKNOWN
        lastDetail = if (cleanupPending.isEmpty()) "Puente Tier 2 cerrado; evidencia revocada."
        else "Puente cerrado; limpieza HAL no verificada."
    }

    /** Worker-only readback. Listener delivery is not a freshness guarantee.
     * Never clear here: a live AudioOutput can still own the release fence. */
    @Synchronized
    fun verifyCurrentPreference(deviceId: Int, expected: Tier2MixerProfileSpec): Boolean {
        if (state != Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED ||
            activeDeviceId != deviceId || confirmedProfile != expected) return false
        val actual = try { port.getPreferredMixerProfile(deviceId) } catch (_: RuntimeException) { null }
        if (actual != expected) {
            onPlatformPreferredMixerChanged(deviceId, actual)
            return false
        }
        return state == Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED &&
            activeDeviceId == deviceId && confirmedProfile == expected
    }

    @Synchronized
    fun currentSnapshot(): Tier2RuntimeDiagnosticsSnapshot = snapshotLocked()

    @Synchronized
    fun isRateExcludedInTier2(deviceId: Int, sampleRateHz: Int): Boolean =
        exclusions.isRejected(deviceId, sampleRateHz)

    private fun snapshotLocked(): Tier2RuntimeDiagnosticsSnapshot = Tier2RuntimeDiagnosticsSnapshot(
        state = state,
        deviceId = activeDeviceId,
        confirmedProfile = confirmedProfile,
        requiresFullScaleVolumeWarning = lastSafetyAdvisory.requiresFullScaleVolumeWarning,
        volumeWarningMessage = lastSafetyAdvisory.message,
        halPreferenceOnlyNotPhysicalDac = true,
        detail = lastDetail,
        cleanupPendingDeviceIds = cleanupPending.toSet(),
    )
}
