package org.michimusic.player.wave2

import org.junit.Assert.*
import org.junit.Test

/** Host regressions only; no HAL, USB or actual audio. */
class Wave2Tier2HalQualificationTest {
    private val profile = Tier2MixerProfileSpec(48000, 2, 12, true)
    private val context = Wave2Tier2OwnerRuntime.Context(1, "service", 2, 3, 9, "dac")
    private class Port(val profile: Tier2MixerProfileSpec) : Tier2PlatformMixerPort {
        var installed: Tier2MixerProfileSpec? = null
        var supported = listOf(profile)
        var writes = 0
        var clears = 0
        var setResult = true
        var clearResult = true
        var onSet: () -> Unit = {}
        var reported: (() -> Tier2MixerProfileSpec?)? = null
        override fun getSupportedMixerProfiles(deviceId: Int) = supported
        override fun setPreferredMixerProfile(deviceId: Int, profile: Tier2MixerProfileSpec): Boolean {
            writes++; installed = profile; onSet(); return setResult
        }
        override fun getPreferredMixerProfile(deviceId: Int) = reported?.invoke() ?: installed
        override fun clearPreferredMixerProfile(deviceId: Int): Boolean {
            clears++; if (clearResult) installed = null; return clearResult
        }
        override fun registerPreferredMixerListener(onChanged: (Int, Tier2MixerProfileSpec?) -> Unit) = true
        override fun unregisterPreferredMixerListener() {}
    }
    private fun runtime(port: Port) = Wave2Tier2OwnerRuntime(Wave2Tier2MixerRuntimeBridge(port))
    private fun qualify(rt: Wave2Tier2OwnerRuntime, stopped: () -> Boolean = { true }) =
        rt.qualifyStopped(context, profile, 34, { context }, stopped)

    @Test fun exactReadbackIsImmediatelyClearedAndNeverAdmitsRenderer() {
        val p = Port(profile); val r = runtime(p)
        assertEquals(Tier2HalQualification.READBACK_AND_CLEAR_CONFIRMED, qualify(r))
        assertEquals(1, p.writes); assertEquals(1, p.clears); assertNull(p.installed)
        assertFalse(r.admissionCurrent(context)); assertNull(r.snapshot().confirmedProfile)
        assertNull(r.captureRendererGuard(1, { true }, {}))
    }
    @Test fun foreignOrAmbiguousProfileDoesNotWrite() {
        val p = Port(profile); val r = runtime(p)
        p.installed = profile.copy(isBitPerfectBehavior = false)
        assertEquals(Tier2HalQualification.REJECTED, qualify(r)); assertEquals(0, p.writes); assertEquals(0, p.clears)
        p.installed = null; p.supported = listOf(profile, profile)
        assertEquals(Tier2HalQualification.REJECTED, qualify(r)); assertEquals(0, p.writes)
    }
    @Test fun falseOrThrowingSetterStillRequiresOwnedCleanup() {
        val p = Port(profile); val r = runtime(p); p.setResult = false
        assertEquals(Tier2HalQualification.REJECTED, qualify(r)); assertEquals(1, p.clears); assertNull(p.installed)
        p.setResult = true; p.onSet = { error("partial Binder write") }
        assertEquals(Tier2HalQualification.REJECTED, qualify(r)); assertEquals(2, p.clears); assertNull(p.installed)
    }
    @Test fun mismatchInReadbackMaskIsRejectedAndCleared() {
        val p = Port(profile); val r = runtime(p)
        p.reported = { p.installed?.copy(channelMask = 4) }
        assertEquals(Tier2HalQualification.REJECTED, qualify(r)); assertEquals(1, p.clears); assertNull(p.installed)
    }
    @Test fun focusLossDuringSetInvalidatesExactPreparationToken() {
        val p = Port(profile); val r = runtime(p)
        p.onSet = { assertTrue(r.invalidateExclusiveForFocusLoss()) }
        assertEquals(Tier2HalQualification.REJECTED, qualify(r)); assertNull(p.installed)
        assertFalse(r.admissionCurrent(context)); assertNull(r.snapshot().confirmedProfile)
    }
    @Test fun stoppedFenceLostDuringWriteRejectsButClears() {
        val p = Port(profile); val r = runtime(p); var stopped = true
        p.onSet = { stopped = false }
        assertEquals(Tier2HalQualification.REJECTED, qualify(r) { stopped }); assertNull(p.installed)
    }
    @Test fun uncertainClearQuarantinesRendererAndAnotherQualification() {
        val p = Port(profile); val r = runtime(p); p.clearResult = false
        assertEquals(Tier2HalQualification.CLEANUP_UNCERTAIN, qualify(r))
        assertTrue(9 in r.snapshot().cleanupPendingDeviceIds)
        assertFalse(requireNotNull(r.captureRendererGuard(1, { true }, {})).canInitialize())
        assertEquals(Tier2HalQualification.REJECTED, qualify(r))
        p.clearResult = true; r.reconcile(null)
        assertNull(p.installed); assertTrue(r.snapshot().cleanupPendingDeviceIds.isEmpty())
    }
    @Test fun processFenceRetainsOldProviderNativeReceiptAfterDispose() {
        val shared = Wave2ProcessHalQualificationFence()
        val old = Wave2NativeOutputReleaseFence(shared); val successor = Wave2NativeOutputReleaseFence(shared)
        assertTrue(old.begin(1)); old.dispose()
        assertNull(successor.freezeForHalQualification())
        assertTrue(old.retire(1)); val ticket = requireNotNull(successor.freezeForHalQualification())
        val newer = Wave2NativeOutputReleaseFence(shared)
        assertFalse(newer.begin(1)); successor.dispose()
        assertFalse(successor.isCurrent(ticket)); assertFalse(newer.begin(1))
        assertTrue(successor.thaw(ticket)); assertTrue(newer.begin(1)); assertTrue(newer.retire(1))
    }
    @Test fun revokeImmediatelyBeforeSetterNeverInvokesCleanupPort() {
        val p = Port(profile); val bridge = Wave2Tier2MixerRuntimeBridge(p); var checks = 0
        assertEquals(Tier2HalQualification.REJECTED, bridge.qualifyStopped(9, profile) { ++checks < 4 })
        assertEquals(0, p.writes); assertEquals(0, p.clears)
        assertTrue(bridge.currentSnapshot().cleanupPendingDeviceIds.isEmpty())
    }
    @Test fun qualificationRevokeDoesNotOverwriteNewerBlockedGate() {
        val p = Port(profile); val r = runtime(p)
        p.onSet = { r.invalidateRendererAdmission() }
        assertEquals(Tier2HalQualification.REJECTED, qualify(r))
        assertFalse(requireNotNull(r.captureRendererGuard(1, { true }, {})).canInitialize())
        assertTrue(r.retryStoppedQualificationCleanup())
        assertNull(r.captureRendererGuard(2, { true }, {})); assertEquals(1, p.writes)
    }
    @Test fun explicitRetryNeverWritesAgainAndDoesNotMintAdmission() {
        val p = Port(profile); val r = runtime(p); p.clearResult = false
        assertEquals(Tier2HalQualification.CLEANUP_UNCERTAIN, qualify(r))
        assertFalse(r.retryStoppedQualificationCleanup()); assertEquals(1, p.writes)
        p.clearResult = true
        assertTrue(r.retryStoppedQualificationCleanup()); assertEquals(1, p.writes)
        assertNull(p.installed); assertFalse(r.admissionCurrent(context))
        assertNull(r.captureRendererGuard(1, { true }, {}))
    }
    @Test fun cleanupOnlyRetryCannotRetireAnActualAdmission() {
        val p = Port(profile); val r = runtime(p)
        assertTrue(r.prepare(Wave2Tier2OwnerRuntime.Request(context, 34, profile, true, true, true, true, true), { context }, { true }))
        assertFalse(r.retryStoppedQualificationCleanup()); assertEquals(0, p.clears)
        assertTrue(r.admissionCurrent(context)); r.revoke()
    }
    @Test fun guardRejectsRevocationInsideLiveCallback() {
        val p = Port(profile); val r = runtime(p)
        assertTrue(r.prepare(Wave2Tier2OwnerRuntime.Request(context, 34, profile, true, true, true, true, true), { context }, { true }))
        val g = requireNotNull(r.captureRendererGuard(1, { r.invalidateRendererAdmission(); true }, {}))
        assertFalse(g.canInitialize()); assertFalse(g.acceptFormat(true,48000,2,12,0))
        assertEquals(0, p.clears); g.release(); r.reconcile(null)
        assertNull(p.installed)
    }
    @Test fun qualificationReservationBlocksLocalExclusiveFreezeOnSuccessor() {
        val shared = Wave2ProcessHalQualificationFence()
        val a = Wave2NativeOutputReleaseFence(shared); val b = Wave2NativeOutputReleaseFence(shared)
        val t = requireNotNull(a.freezeForHalQualification())
        assertTrue(shared.isReserved()); assertNull(b.freezeIfQuiescent()); assertFalse(b.begin(1))
        assertTrue(a.thaw(t)); assertFalse(shared.isReserved()); assertNotNull(b.freezeIfQuiescent())
    }
    @Test fun localTransitionExcludesDiagnosticUntilExactRelease() {
        val shared = Wave2ProcessHalQualificationFence()
        val a = Wave2NativeOutputReleaseFence(shared); val b = Wave2NativeOutputReleaseFence(shared)
        val local = requireNotNull(a.freezeIfQuiescent())
        assertNull(b.freezeForHalQualification()); assertTrue(a.isCurrent(local))
        assertTrue(a.thaw(local)); val diagnostic = requireNotNull(b.freezeForHalQualification())
        assertNull(a.freezeIfQuiescent()); assertTrue(b.thaw(diagnostic))
        assertNotNull(a.freezeIfQuiescent()); a.dispose(); assertNotNull(b.freezeForHalQualification())
    }
    @Test fun untrackedRendererAndQualificationAreMutuallyExclusive() {
        val process = Wave2ProcessHalQualificationFence()
        val fence = Wave2NativeOutputReleaseFence(process)
        val t = requireNotNull(fence.freezeForHalQualification())
        assertFalse(process.registerUntrackedRenderer()); assertTrue(fence.thaw(t))
        assertTrue(process.registerUntrackedRenderer()); assertNull(fence.freezeForHalQualification())
        assertTrue(fence.begin(1)); assertTrue(fence.retire(1))
        assertNull(fence.freezeForHalQualification())
    }
    @Test fun disposedDiagnosticProviderRetainsCleanupOnlyCapability() {
        val shared = Wave2ProcessHalQualificationFence()
        val old = Wave2NativeOutputReleaseFence(shared)
        val successor = Wave2NativeOutputReleaseFence(shared)
        val t = requireNotNull(old.freezeForHalQualification())
        val handle = requireNotNull(old.cleanupHandle(t))
        old.dispose()
        assertFalse(old.isCurrent(t)); assertTrue(handle.isCurrent())
        assertFalse(successor.begin(1)); assertNull(successor.cleanupHandle(t))
        assertTrue(handle.thawAfterVerifiedCleanup()); assertFalse(handle.isCurrent())
        assertFalse(handle.thawAfterVerifiedCleanup()); assertTrue(successor.begin(1))
        assertTrue(successor.retire(1))
    }
    @Test fun localTransitionCannotProduceHalCleanupCapability() {
        val shared = Wave2ProcessHalQualificationFence()
        val fence = Wave2NativeOutputReleaseFence(shared)
        val t = requireNotNull(fence.freezeIfQuiescent())
        assertNull(fence.cleanupHandle(t)); assertTrue(fence.thaw(t))
    }
    @Test fun recoverySlotSerializesClaimsAndRejectsStaleCompletion() {
        val slot = Wave2HalRecoverySlot<Any>(); val a = Any(); val b = Any()
        assertTrue(slot.retain(a)); assertFalse(slot.retain(b)); assertSame(a, slot.peek())
        val c = requireNotNull(slot.claim(a)); assertNull(slot.claim(a)); assertNull(slot.claim(b))
        assertFalse(slot.complete(a, Any())); slot.release(a, c)
        assertSame(a, slot.peek()); val d = requireNotNull(slot.claim(a))
        assertFalse(slot.complete(a, c)); slot.release(a, c); assertTrue(slot.current(a, d))
        assertTrue(slot.complete(a, d)); assertNull(slot.peek()); assertTrue(slot.retain(b))
        assertFalse(slot.complete(a, d)); assertSame(b, slot.peek())
    }
    @Test fun simultaneousRetriesHaveOnlyOneClaim() {
        val slot = Wave2HalRecoverySlot<Any>(); val ticket = Any(); assertTrue(slot.retain(ticket))
        val start = java.util.concurrent.CountDownLatch(1)
        val winners = java.util.concurrent.atomic.AtomicInteger()
        val threads = (1..16).map { Thread { start.await(); if (slot.claim(ticket) != null) winners.incrementAndGet() }.apply { start() } }
        start.countDown(); threads.forEach { it.join() }; assertEquals(1, winners.get())
    }
    @Test fun untrackedRendererAndDiagnosticFreezeHaveOneConcurrentWinner() {
        repeat(100) {
            val process = Wave2ProcessHalQualificationFence()
            val start = java.util.concurrent.CountDownLatch(1)
            val winners = java.util.concurrent.atomic.AtomicInteger()
            val a = Thread { start.await(); if (process.freeze() != null) winners.incrementAndGet() }
            val b = Thread { start.await(); if (process.registerUntrackedRenderer()) winners.incrementAndGet() }
            a.start(); b.start(); start.countDown(); a.join(); b.join(); assertEquals(1, winners.get())
        }
    }
    @Test fun processFenceUsesProviderIdentityNotOnlyGeneration() {
        val shared = Wave2ProcessHalQualificationFence()
        val a = Wave2NativeOutputReleaseFence(shared); val b = Wave2NativeOutputReleaseFence(shared)
        val c = Wave2NativeOutputReleaseFence(shared)
        assertTrue(a.begin(1)); assertTrue(b.begin(1)); assertTrue(a.retire(1))
        assertNull(c.freezeForHalQualification()); assertTrue(b.retire(1))
        val t = requireNotNull(c.freezeForHalQualification()); assertFalse(a.begin(2)); assertTrue(c.thaw(t))
    }
}
