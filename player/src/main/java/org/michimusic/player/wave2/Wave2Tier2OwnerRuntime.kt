package org.michimusic.player.wave2

import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicBoolean

/** Nonblocking permit carried by a single Media3 output instance. HAL work stays on the owner worker. */
interface Wave2Tier2RendererGuard {
    fun canInitialize(): Boolean
    fun permitsOutputConfig(sampleRate: Int, encoding: Int, channelMask: Int, offload: Boolean, tunneling: Boolean, playbackParameters: Boolean): Boolean
    fun acceptFormat(initialized: Boolean, sampleRate: Int, encoding: Int, channelMask: Int, channelIndexMask: Int): Boolean
    fun isCurrent(): Boolean
    /** Called once after play() and on routing callbacks, never per PCM frame. */
    fun acceptPlaybackRoute(deviceId: Int, address: String, usb: Boolean): Boolean
    fun fail()
    /** Revoke writes immediately; native release receipt is still outstanding. */
    fun beginRelease()
    fun release()
}

/** Owner-scoped admission for the existing HAL bridge. All operations run on the
 * route-owner worker. The context is an identity fence, never a DAC observation.
 * No method starts or resumes a renderer. */
internal class Wave2Tier2OwnerRuntime(private val bridge: Wave2Tier2MixerRuntimeBridge) {
    data class Context(val ownerRevision: Long, val serviceSessionId: String,
        val mediaEpoch: Long, val routeGeneration: Long, val deviceId: Int,
        val deviceAddress: String) {
        fun valid() = ownerRevision >= 0 && serviceSessionId.isNotBlank() && mediaEpoch >= 0 &&
            routeGeneration >= 0 && deviceId > 0 && deviceAddress.isNotBlank()
    }
    data class Request(val context: Context, val sdkInt: Int, val profile: Tier2MixerProfileSpec,
        val explicitUserConsent: Boolean, val hardwareVolumeVerified: Boolean,
        val rendererStopped: Boolean, val transparentNoDsp: Boolean, val singleUsbRoute: Boolean)
    private var admitted: Context? = null
    private var selected: Tier2MixerProfileSpec? = null
    private class Admission(val context: Context, val profile: Tier2MixerProfileSpec, val safetyCurrent: () -> Boolean) {
        val renderer = AtomicReference<Any?>(null)
        val failed = AtomicBoolean(false)
    }
    private var activeAdmission: Admission? = null
    private class Gate(val admission: Admission?, val blocked: Boolean,
        val preparing: Context? = null)
    private val gate = AtomicReference(Gate(null, false))

    /** Nonblocking owner snapshot. Never query the HAL or instrument here. */
    fun admissionCurrent(context: Context): Boolean {
        val observed = gate.get()
        val admission = observed.admission ?: return false
        return !observed.blocked && admission.context == context &&
            runCatching { admission.safetyCurrent() }.getOrDefault(false) && gate.get() === observed
    }

    /** Immediately stop authorizing writes, before asynchronous HAL cleanup. */
    fun invalidateRendererAdmission() { gate.set(Gate(null, true)) }

    /** Focus revocation must not block ordinary AudioTrack when no exclusive admission exists. */
    fun invalidateExclusiveForFocusLoss(): Boolean {
        while (true) {
            val current = gate.get()
            // PREPARING is a live reservation too. Replace its token even when
            // already blocked, otherwise a focus loss during Binder set/readback
            // lets prepare() commit the exact old token afterwards.
            if (current.preparing == null && current.blocked) return true
            if (current.admission == null && current.preparing == null) return false
            if (gate.compareAndSet(current, Gate(null, true))) return true
        }
    }

    /** A manual clear for another DAC must not revoke this owner's admission. */
    fun invalidateExclusiveForDevice(deviceId: Int?): Boolean {
        while (true) {
            val current = gate.get()
            val context = current.admission?.context ?: current.preparing ?: return current.blocked
            if (deviceId != null && context.deviceId != deviceId) return false
            if (gate.compareAndSet(current, Gate(null, true))) return true
        }
    }

    /** No Binder/monitor on the renderer. Each admission permits a single output instance. */
    fun captureRendererGuard(generation: Long, live: (Context) -> Boolean,
        schedule: (() -> Unit) -> Unit): Wave2Tier2RendererGuard? {
        val state = gate.get()
        val a = state.admission
        if (a == null && !state.blocked) return null // ordinary Android output
        val token = Any()
        val acquired = a != null && generation > 0 && gate.get() === state &&
            a.renderer.compareAndSet(null, token)
        return object : Wave2Tier2RendererGuard {
            @Volatile private var accepted = false
            private val finished = AtomicBoolean(false)
            private val failed = AtomicBoolean(false)
            private fun ownsToken() = acquired && a?.renderer?.get() === token
            private fun owns() = ownsToken() && gate.get() === state
            override fun canInitialize() = !finished.get() && !failed.get() && owns() &&
                runCatching { live(a!!.context) && a.safetyCurrent() }.getOrDefault(false) &&
                // A live/safety callback may synchronously revoke this generation.
                !finished.get() && !failed.get() && owns()
            override fun permitsOutputConfig(sampleRate: Int, encoding: Int, channelMask: Int,
                offload: Boolean, tunneling: Boolean, playbackParameters: Boolean): Boolean =
                canInitialize() && !offload && !tunneling && !playbackParameters &&
                    a?.profile?.let { it.sampleRateHz == sampleRate && it.encoding == encoding &&
                        it.channelMask == channelMask && it.channelIndexMask == 0 } == true
            override fun isCurrent() = accepted && canInitialize()
            override fun acceptPlaybackRoute(deviceId: Int, address: String, usb: Boolean): Boolean {
                val valid = isCurrent() && usb && a?.context?.let {
                    it.deviceId == deviceId && it.deviceAddress == address
                } == true
                if (!valid) fail()
                return valid
            }
            override fun acceptFormat(initialized: Boolean, sampleRate: Int, encoding: Int,
                channelMask: Int, channelIndexMask: Int): Boolean {
                val p = a?.profile
                accepted = canInitialize() && initialized && p != null && p.sampleRateHz == sampleRate &&
                    p.encoding == encoding && p.channelMask == channelMask && p.channelIndexMask == channelIndexMask &&
                    runCatching { live(a!!.context) }.getOrDefault(false) && canInitialize()
                if (!accepted) fail()
                return accepted
            }
            override fun fail() {
                if (!ownsToken() || finished.get() || !failed.compareAndSet(false, true)) return
                // A renderer error is not a release receipt. Keep its claim until the
                // exact delegate confirms release; a failed pause/flush cannot clear HAL.
                if (gate.compareAndSet(state, Gate(null, true)) &&
                    runCatching { live(a!!.context) }.getOrDefault(false)) a!!.failed.set(true)
                runCatching { schedule { finishRenderer(a!!) } }
            }
            override fun beginRelease() {
                if (ownsToken() && !finished.get()) gate.compareAndSet(state, Gate(null, true))
            }
            override fun release() {
                if (!ownsToken() || !finished.compareAndSet(false, true)) return
                // Only call after successful delegate release (or proof it was never created).
                gate.compareAndSet(state, Gate(null, true))
                if (a!!.renderer.compareAndSet(token, null)) {
                    runCatching { schedule { finishRenderer(a) } }
                }
            }
        }
    }

    @Synchronized private fun finishRenderer(a: Admission) {
        if (activeAdmission !== a || gate.get().admission != null) return
        revoke()
    }



    @Synchronized fun prepare(request: Request, live: () -> Context?, stillStopped: () -> Boolean,
        safetyCurrent: () -> Boolean = { true }, beforeNegotiate: () -> Boolean = { true }): Boolean {
        val c = request.context; val p = request.profile
        // No automatic retry, no API36 multi-route assumption, no full-scale trial.
        if (!c.valid() || request.sdkInt !in 34..35 || !request.explicitUserConsent ||
            !request.hardwareVolumeVerified || !request.rendererStopped || !request.transparentNoDsp ||
            !request.singleUsbRoute || !p.isBitPerfectBehavior || p.sampleRateHz !in 8_000..384_000 ||
            p.encoding !in setOf(2,21,22) || p.channelMask !in setOf(4,12) || p.channelIndexMask != 0 ||
            !runCatching { live() == c && stillStopped() && safetyCurrent() }.getOrDefault(false)) return false
        val idle = gate.get()
        if (admitted != null || idle.blocked || idle.admission != null) return false
        val preparing = Gate(null, true, c)
        if (!gate.compareAndSet(idle, preparing)) return false
        // Reserve the revocable preparation token BEFORE retiring the DEFAULT
        // preference. No cancellation during that external call may arm Tier2.
        if (!runCatching { beforeNegotiate() }.getOrDefault(false) || gate.get() !== preparing ||
            !runCatching { live() == c && stillStopped() && safetyCurrent() }.getOrDefault(false)) {
            revoke(); return false
        }
        val result = bridge.negotiate(request.sdkInt, c.deviceId, true, false, true, false,
            p.sampleRateHz, listOf(p.encoding), p.channelMask, true)
        if (result.state != Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED || result.confirmedProfile != p ||
            gate.get() !== preparing ||
            !runCatching { live() == c && stillStopped() && safetyCurrent() }.getOrDefault(false) ||
            !bridge.verifyCurrentPreference(c.deviceId, p)) {
            revoke(); return false
        }
        admitted = c; selected = p
        val next = Admission(c, p, safetyCurrent)
        activeAdmission = next
        if (!gate.compareAndSet(preparing, Gate(next, false))) { revoke(); return false }
        return true
    }

    /** DIAG04 only: transaction with NO AudioOutput, not an alternative safety authority.
     * Caller must hold the canonical native allocation reservation until cleanup.
     * A focus/route revoke replaces the preparing token even while Binder is in flight. */
    @Synchronized fun qualifyStopped(context: Context, profile: Tier2MixerProfileSpec, sdkInt: Int,
        live: () -> Context?, stillStopped: () -> Boolean): Tier2HalQualification {
        if (!context.valid() || sdkInt !in 34..36 || admitted != null || activeAdmission != null ||
            !runCatching { live() == context && stillStopped() }.getOrDefault(false))
            return Tier2HalQualification.REJECTED
        val idle = gate.get()
        if (idle.blocked || idle.admission != null) return Tier2HalQualification.REJECTED
        val pending = Gate(null, true, context)
        if (!gate.compareAndSet(idle, pending)) return Tier2HalQualification.REJECTED
        val result = try {
            bridge.qualifyStopped(context.deviceId, profile) {
                gate.get() === pending && live() == context && stillStopped()
            }
        } catch (failure: Throwable) {
            gate.compareAndSet(pending, Gate(null, true))
            throw failure
        }
        if (result == Tier2HalQualification.CLEANUP_UNCERTAIN ||
            bridge.currentSnapshot().cleanupPendingDeviceIds.isNotEmpty()) {
            invalidateRendererAdmission()
            return Tier2HalQualification.CLEANUP_UNCERTAIN
        }
        // No admission is minted. A successful clear allows ordinary allocation,
        // but only the controller may authorize a new explicit Play.
        val uninterrupted = gate.compareAndSet(pending, Gate(null, false))
        // Never overwrite a newer revocation. The owner may reconcile a
        // rejected transaction after the native reservation remains stopped.
        return if (uninterrupted) result else Tier2HalQualification.REJECTED
    }

    /** Cleanup-only for the exact provisional diagnostic owner. No new setter,
     * no PCM admission and no cleanup of a live or preparing admission. */
    @Synchronized fun retryStoppedQualificationCleanup(): Boolean {
        val observed = gate.get()
        if (admitted != null || activeAdmission != null || observed.preparing != null ||
            observed.admission != null) return false
        revoke()
        val after = gate.get()
        val snapshot = bridge.currentSnapshot()
        return !after.blocked && after.admission == null && after.preparing == null &&
            snapshot.confirmedProfile == null && snapshot.deviceId == null &&
            snapshot.cleanupPendingDeviceIds.isEmpty()
    }

    /** Call on owner/route/mode/occurrence changes. A revoked session cannot re-arm itself. */
    @Synchronized fun reconcile(live: Context?) {
        if (admitted != null && (gate.get().admission == null || admitted != live ||
            bridge.currentSnapshot().state != Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED ||
            !runCatching { activeAdmission?.safetyCurrent?.invoke() == true }.getOrDefault(false) ||
            !bridge.verifyCurrentPreference(admitted!!.deviceId, selected!!))) {
            revoke()
        } else if (admitted == null && (gate.get().blocked || bridge.currentSnapshot().cleanupPendingDeviceIds.isNotEmpty())) {
            revoke()
        }
    }
    @Synchronized fun revoke(deviceId: Int? = null) {
        val state = bridge.currentSnapshot()
        if (deviceId != null && admitted?.deviceId != deviceId && state.deviceId != deviceId &&
            deviceId !in state.cleanupPendingDeviceIds) return
        val clearing = Gate(null, true)
        gate.set(clearing)
        // Keep ownership and the process lease while the exact native output may
        // still exist. Neither a route event nor a stale worker may clear it early.
        val a = activeAdmission
        if (a?.renderer?.get() != null) return
        if (a?.failed?.get() == true) bridge.onAudioTrackFailure(a.context.deviceId, a.profile.sampleRateHz, false, false)
        admitted = null; selected = null; activeAdmission = null
        bridge.revokeKeepingExclusions()
        if (bridge.currentSnapshot().cleanupPendingDeviceIds.isEmpty())
            gate.compareAndSet(clearing, Gate(null, false))
    }
    @Synchronized fun onOutputFailure(deviceId: Int, sampleRate: Int) {
        if (admitted?.deviceId != deviceId || selected?.sampleRateHz != sampleRate) return
        invalidateRendererAdmission()
        activeAdmission?.failed?.set(true)
        revoke()
    }
    @Synchronized fun snapshot(): Tier2RuntimeDiagnosticsSnapshot {
        val actual = bridge.currentSnapshot()
        val a = activeAdmission
        if (gate.get().blocked && a != null) return actual.copy(
            state = Tier2BridgeState.INACTIVE_HAL_UNKNOWN, confirmedProfile = null,
            detail = "Renderer revocado; espera de liberacion antes de limpiar HAL.",
            cleanupPendingDeviceIds = actual.cleanupPendingDeviceIds + a.context.deviceId)
        return actual
    }
}
