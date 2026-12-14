package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class Wave2R2711DiagnosticsTest {
    private val le = WirelessTransportKind.BLUETOOTH_LE_AUDIO_HEADSET
    private val a2dp = WirelessTransportKind.BLUETOOTH_A2DP
    private fun leSample(name: String? = "LC3") = BtLeAudioPublicSample(9L, name, 0x80, 0x08, 10000, 110, 2)
    private fun a2dpSample() = BtPublicBroadcastSample(9L, 4, null, 96000, 24, 1003L)
    private val unknown = WirelessDiagnosticsState.UNAVAILABLE_NO_EVENT_NON_STICKY
    private val observed = WirelessDiagnosticsState.NEGOTIATION_EVENT_RECEIVED

    @Test fun multiRouteDoesNotResurrectLeEvent() {
        val c = Wave2WirelessDiagnosticsCoordinator()
        c.onRouteChanged(le, 9L, 1)
        c.onLeAudioBroadcastReceived(leSample())
        assertEquals(observed, c.snapshot(36, true).state)
        c.onRouteChanged(le, 9L, 2)
        c.onLeAudioBroadcastReceived(leSample())
        assertEquals(WirelessDiagnosticsState.MULTI_ROUTE_ACTIVE_API36, c.snapshot(36, true).state)
        c.onRouteChanged(le, 9L, 1)
        assertEquals(unknown, c.snapshot(36, true).state)
    }
    @Test fun zeroRouteDoesNotResurrectA2dpEvent() {
        val c = Wave2WirelessDiagnosticsCoordinator()
        c.onRouteChanged(a2dp, 9L, 1)
        c.onA2dpBroadcastReceived(a2dpSample())
        assertEquals(observed, c.snapshot(36, true).state)
        c.onRouteChanged(a2dp, 9L, 0)
        c.onA2dpBroadcastReceived(a2dpSample())
        assertEquals(WirelessDiagnosticsState.INACTIVE_OR_NOT_BLUETOOTH, c.snapshot(36, true).state)
        c.onRouteChanged(a2dp, 9L, 1)
        assertEquals(unknown, c.snapshot(36, true).state)
    }
    @Test fun permissionLossClearsA2dpAndRequiresFreshEvent() {
        val c = Wave2WirelessDiagnosticsCoordinator()
        c.onRouteChanged(a2dp, 9L, 1)
        c.onA2dpBroadcastReceived(a2dpSample())
        assertEquals(observed, c.snapshot(35, true).state)
        val denied = c.snapshot(35, false)
        assertFalse(denied.playbackBlockedByPermission)
        c.onA2dpBroadcastReceived(a2dpSample())
        assertEquals(unknown, c.snapshot(35, true).state)
        c.onA2dpBroadcastReceived(a2dpSample())
        assertEquals(observed, c.snapshot(35, true).state)
    }
    @Test fun permissionLossClearsLeAndUnknownNameStaysUnknown() {
        val c = Wave2WirelessDiagnosticsCoordinator()
        c.onRouteChanged(le, 9L, 1)
        c.onLeAudioBroadcastReceived(leSample())
        c.snapshot(35, false)
        c.onLeAudioBroadcastReceived(leSample())
        assertEquals(unknown, c.snapshot(35, true).state)
        c.onLeAudioBroadcastReceived(leSample(null))
        assertEquals("DESCONOCIDO", c.snapshot(35, true).codecLabel)
    }

    private class Port : Tier2PlatformMixerPort {
        var profile = Tier2MixerProfileSpec(96000, 21, 12, true)
        var actual: Tier2MixerProfileSpec? = null
        var corruptMask = false
        var clearFails = false
        var clearThrows = false
        var clearLies = false
        var setThrows = false
        var setCalls = 0
        var callback: ((Int, Tier2MixerProfileSpec?) -> Unit)? = null
        override fun getSupportedMixerProfiles(deviceId: Int) = listOf(profile)
        override fun setPreferredMixerProfile(deviceId: Int, profile: Tier2MixerProfileSpec): Boolean {
            setCalls++
            actual = if (corruptMask) profile.copy(channelMask = 4) else profile
            if (setThrows) throw IllegalStateException("set")
            return true
        }
        override fun getPreferredMixerProfile(deviceId: Int) = actual
        override fun clearPreferredMixerProfile(deviceId: Int): Boolean {
            if (clearThrows) throw SecurityException("clear")
            if (clearFails) return false
            if (!clearLies) actual = null
            return true
        }
        override fun registerPreferredMixerListener(onChanged: (Int, Tier2MixerProfileSpec?) -> Unit): Boolean { callback = onChanged; return true }
        override fun unregisterPreferredMixerListener() { callback = null }
    }
    private fun negotiate(b: Wave2Tier2MixerRuntimeBridge) = b.negotiate(34, 11, true, false, true, false, 96000, listOf(21), 12, true)
    @Test fun mismatchedChannelMaskCannotConfirmHal() {
        val p = Port(); p.corruptMask = true
        val b = Wave2Tier2MixerRuntimeBridge(p)
        val result = negotiate(b)
        assertEquals(Tier2BridgeState.INACTIVE_HAL_UNKNOWN, result.state)
        assertNull(result.confirmedProfile)
        assertNull(p.actual)
    }
    @Test fun changedChannelMaskRevokesHal() {
        val p = Port(); val b = Wave2Tier2MixerRuntimeBridge(p)
        negotiate(b)
        p.callback!!.invoke(11, p.profile.copy(channelMask = 4))
        assertEquals(Tier2BridgeState.REVOKED_BY_SYSTEM_LISTENER, b.currentSnapshot().state)
        assertNull(b.currentSnapshot().confirmedProfile)
    }
    @Test fun queuedCallbackFromClosedRegistrationCannotRevokeNewSession() {
        val p = Port(); val b = Wave2Tier2MixerRuntimeBridge(p)
        negotiate(b)
        val old = p.callback!!
        b.close()
        negotiate(b)
        old.invoke(11, null)
        assertEquals(Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED, b.currentSnapshot().state)
        p.callback!!.invoke(11, null)
        assertEquals(Tier2BridgeState.REVOKED_BY_SYSTEM_LISTENER, b.currentSnapshot().state)
    }
    @Test fun floatCannotBeSelectedEvenIfCallerRequestsIt() {
        val p = Port(); p.profile = p.profile.copy(encoding = 4)
        val b = Wave2Tier2MixerRuntimeBridge(p)
        val result = b.negotiate(34, 11, true, false, true, false, 96000, listOf(4), 12, true)
        assertNull(result.confirmedProfile); assertEquals(0, p.setCalls)
    }
    @Test fun failedClearBlocksNewPreferenceUntilVerifiedCleanup() {
        val p = Port(); val b = Wave2Tier2MixerRuntimeBridge(p)
        negotiate(b); p.clearFails = true; b.close()
        assertEquals(setOf(11), b.currentSnapshot().cleanupPendingDeviceIds)
        assertNull(b.currentSnapshot().confirmedProfile)
        assertNull(negotiate(b).confirmedProfile); assertEquals(1, p.setCalls)
        p.clearFails = false
        assertEquals(Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED, negotiate(b).state)
        assertEquals(emptySet<Int>(), b.currentSnapshot().cleanupPendingDeviceIds)
    }
    @Test fun clearSuccessWithoutNullReadbackStillBlocks() {
        val p = Port(); val b = Wave2Tier2MixerRuntimeBridge(p)
        negotiate(b); p.clearLies = true; b.close()
        assertEquals(setOf(11), b.currentSnapshot().cleanupPendingDeviceIds)
        assertNull(negotiate(b).confirmedProfile)
    }
    @Test fun thrownClearRevokesEvidenceAndRetainsCleanup() {
        val p = Port(); val b = Wave2Tier2MixerRuntimeBridge(p)
        negotiate(b); p.clearThrows = true; b.close()
        assertNull(b.currentSnapshot().confirmedProfile)
        assertEquals(setOf(11), b.currentSnapshot().cleanupPendingDeviceIds)
    }
    @Test fun thrownSetWithSideEffectsIsCleaned() {
        val p = Port(); val b = Wave2Tier2MixerRuntimeBridge(p)
        p.setThrows = true
        assertNull(negotiate(b).confirmedProfile); assertNull(p.actual)
    }
    @Test fun failedRenegotiationDropsPreviousDeviceIdentity() {
        val p = Port(); val b = Wave2Tier2MixerRuntimeBridge(p)
        negotiate(b)
        p.corruptMask = true
        val result = negotiate(b)
        assertNull(result.deviceId)
        assertNull(result.confirmedProfile)
    }
    @Test fun defaultMixerFailureNeverExcludesARate() {
        val p = Port(); val b = Wave2Tier2MixerRuntimeBridge(p)
        negotiate(b)
        // Drop the HAL confirmation; a later failure is no longer a Tier2 failure.
        b.onPlatformPreferredMixerChanged(11, null)
        val decision = b.onAudioTrackFailure(11, 96000, isUninitialized = false, isUsbDetaching = false)
        assertEquals(Tier2PostAction.CLEAR_HAL_AND_CLEAR_DEVICE_EXCLUSIONS, decision.action)
        assertFalse(decision.excludeRateInTier2Only)
        assertFalse(b.isRateExcludedInTier2(11, 96000))
    }
    @Test fun staleRendererGenerationCannotRevokeTheNewTier2Session() {
        val p = Port(); val b = Wave2Tier2MixerRuntimeBridge(p)
        negotiate(b)
        // A failure from another device/generation is evidence-only, never a revocation
        // of the current HAL preference or an exclusion for the new session.
        val decision = b.onAudioTrackFailure(12, 96000, isUninitialized = true, isUsbDetaching = false)
        assertEquals(Tier2PostAction.REVOKE_EVIDENCE_ONLY_NO_AUTO_RESTART, decision.action)
        assertEquals(Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED, b.currentSnapshot().state)
        assertFalse(b.isRateExcludedInTier2(12, 96000))
    }
}
