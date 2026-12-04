package org.michimusic.player.wave2

/** A lab instrument/fixture must supply an independent, fresh, route-bound safety
 * observation. No device name, Android software volume, or consent substitutes
 * for the actual external attenuation/volume evidence. Not exposed via intents. */
internal fun interface Wave2LabVolumeSafetyProbe {
    fun read(): Wave2LabVolumeSafetyObservation?
}
internal data class Wave2LabVolumeSafetyObservation(
    val deviceAddress: String,
    val observedElapsedMs: Long,
    val attenuationVerifiedByLab: Boolean,
    val singlePhysicalUsbRouteVerifiedByLab: Boolean,
    val calibratedSafeLimitDb: Double,
    val observedVolumeDb: Double,
    val usbDeviceKey: String? = null,
) {
    fun matches(address: String, nowElapsedMs: Long, expectedUsbKey: String? = null): Boolean =
        address.isNotBlank() && address == deviceAddress &&
            (expectedUsbKey == null || expectedUsbKey.isNotBlank() && usbDeviceKey == expectedUsbKey) && attenuationVerifiedByLab && singlePhysicalUsbRouteVerifiedByLab &&
            observedElapsedMs >= 0L && nowElapsedMs >= observedElapsedMs &&
            nowElapsedMs - observedElapsedMs <= 3_000L &&
            calibratedSafeLimitDb.isFinite() && calibratedSafeLimitDb <= 0.0 &&
            observedVolumeDb.isFinite() && observedVolumeDb <= calibratedSafeLimitDb
}

/** Shared one-shot, renewable evidence. Only a worker reads the instrument;
 * audio thread reads atomic immutable observations. Revocation is terminal. */
internal class Wave2LabVolumeEvidence(private val address: String,
    private val expectedUsbKey: String?, private val probe: Wave2LabVolumeSafetyProbe) {
    private sealed interface State {
        data object Empty : State
        data object Revoked : State
        data class Active(val value: Wave2LabVolumeSafetyObservation) : State
    }
    private val state = java.util.concurrent.atomic.AtomicReference<State>(State.Empty)
    fun revoke() { state.set(State.Revoked) }
    fun current(now: Long): Boolean {
        while (true) {
            val old = state.get()
            if (old === State.Revoked) return false
            if (old is State.Active && old.value.matches(address, now, expectedUsbKey)) return true
            if (state.compareAndSet(old, State.Revoked)) return false
        }
    }
    fun refresh(now: () -> Long): Boolean {
        val old = state.get()
        if (old === State.Revoked) return false
        val before = now()
        if (old is State.Active && !old.value.matches(address, before, expectedUsbKey)) {
            revoke(); return false
        }
        val next = runCatching { probe.read() }.getOrNull()
        val after = now()
        // Check at completion, not before the blocking IO. A late sample cannot
        // bridge an interval in which the previous evidence had already expired.
        if (after < before || next?.matches(address, after, expectedUsbKey) != true ||
            (old is State.Active && (!old.value.matches(address, after, expectedUsbKey) ||
                next.observedElapsedMs < old.value.observedElapsedMs ||
                next.calibratedSafeLimitDb > old.value.calibratedSafeLimitDb ||
                (next.observedElapsedMs == old.value.observedElapsedMs && next != old.value)))) {
            revoke(); return false
        }
        return state.compareAndSet(old, State.Active(next))
    }
}

/** A single explicit lab command, never persisted/replayed across owners. */
internal class Wave2Tier2LabEntry(
    val profile: Tier2MixerProfileSpec,
    val consent: Wave2Tier2OwnerRuntime.Context,
    internal val volumeProbe: Wave2LabVolumeSafetyProbe,
) {
    private val consumed = java.util.concurrent.atomic.AtomicBoolean(false)
    private val evidence = Wave2LabVolumeEvidence(consent.deviceAddress, null, volumeProbe)
    fun consume(): Boolean = consumed.compareAndSet(false, true)
    fun refreshVolume(nowElapsedMs: Long): Boolean = refreshVolume { nowElapsedMs }
    fun refreshVolume(now: () -> Long): Boolean = consumed.get() && evidence.refresh(now)
    fun cachedSafetyCurrent(nowElapsedMs: Long): Boolean = consumed.get() && evidence.current(nowElapsedMs)
    fun revoke() = evidence.revoke()
}
