package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2BackendSelectionPolicyTest {
    private val ready = UsbCandidateReadiness(
        deviceConnected = true,
        permissionGranted = true,
        uacProbePassed = true,
        nativeDriverReady = true,
        exclusiveLeaseAvailable = true,
    )

    @Test fun remoteEndpointRejectsAllLocalBackendChanges() {
        for (preference in BackendPreference.entries) {
            val decision = Wave2BackendSelectionPolicy.decide(
                preference, BackendSelectionContext(isLocalPlaybackAuthority = false, usb = ready),
            )
            assertFalse(decision.accepted)
            assertNull(decision.target)
            assertEquals(BackendDecisionReason.REMOTE_ENDPOINT_UNSUPPORTED, decision.reason)
        }
    }

    @Test fun androidCanBeChosenWithoutUsb() {
        val decision = Wave2BackendSelectionPolicy.decide(
            BackendPreference.ANDROID_AUDIO, BackendSelectionContext(isLocalPlaybackAuthority = true),
        )
        assertEquals(AudioBackend.ANDROID_MEDIA3, decision.target)
        assertEquals(BackendDecisionReason.SELECTED_ANDROID, decision.reason)
    }

    @Test fun exclusiveUsbNeedsDevicePermissionProbeDriverAndLease() {
        val cases = listOf(
            UsbCandidateReadiness() to BackendDecisionReason.USB_DEVICE_NOT_PRESENT,
            ready.copy(permissionGranted = false) to BackendDecisionReason.USB_PERMISSION_REQUIRED,
            ready.copy(uacProbePassed = false) to BackendDecisionReason.UAC_PROBE_NOT_PASSED,
            ready.copy(nativeDriverReady = false) to BackendDecisionReason.USB_DRIVER_NOT_READY,
            ready.copy(exclusiveLeaseAvailable = false) to BackendDecisionReason.USB_EXCLUSIVE_LEASE_UNAVAILABLE,
        )
        for ((candidate, expectedReason) in cases) {
            val decision = Wave2BackendSelectionPolicy.decide(
                BackendPreference.MICHI_USB_EXCLUSIVE,
                BackendSelectionContext(isLocalPlaybackAuthority = true, usb = candidate),
            )
            assertFalse(decision.accepted)
            assertEquals(expectedReason, decision.reason)
            assertNull(decision.target)
        }
    }

    @Test fun exclusiveUsbReadinessIsOnlyARequestNotPhysicalProof() {
        val decision = Wave2BackendSelectionPolicy.decide(
            BackendPreference.MICHI_USB_EXCLUSIVE,
            BackendSelectionContext(isLocalPlaybackAuthority = true, usb = ready),
        )
        assertTrue(decision.accepted)
        assertEquals(AudioBackend.MICHI_USB_EXCLUSIVE, decision.target)
        assertEquals(BackendDecisionReason.USB_EXCLUSIVE_READY, decision.reason)
    }

    @Test fun automaticNeverTakesExclusiveUsbByDefault() {
        val decision = Wave2BackendSelectionPolicy.decide(
            BackendPreference.AUTOMATIC,
            BackendSelectionContext(isLocalPlaybackAuthority = true, usb = ready),
        )
        assertEquals(AudioBackend.ANDROID_MEDIA3, decision.target)
    }

    @Test fun automaticRequiresOptInAndCompleteReadiness() {
        val optedIn = BackendSelectionContext(
            isLocalPlaybackAuthority = true, usb = ready, automaticExclusiveOptIn = true,
        )
        assertEquals(AudioBackend.MICHI_USB_EXCLUSIVE,
            Wave2BackendSelectionPolicy.decide(BackendPreference.AUTOMATIC, optedIn).target)
        assertEquals(AudioBackend.ANDROID_MEDIA3,
            Wave2BackendSelectionPolicy.decide(
                BackendPreference.AUTOMATIC, optedIn.copy(usb = ready.copy(permissionGranted = false)),
            ).target)
    }

    private val paused = Wave2PlaybackSnapshot(
        trackCanonicalId = "t-2",
        queueCanonicalIds = listOf("t-1", "t-2", "t-3"),
        queueIndex = 1,
        positionMs = 42000L,
        transport = Wave2TransportState.PAUSED,
        endpointId = "local_phone",
    )

    @Test fun switchingBackendMustNotPlayOrChangeTrack() {
        val result = Wave2TransitionInvariants.violations(
            paused, paused.copy(transport = Wave2TransportState.PLAYING, trackCanonicalId = "t-3"),
            positionToleranceMs = 500L,
        )
        assertTrue(Wave2TransitionViolation.TRANSPORT_CHANGED in result)
        assertTrue(Wave2TransitionViolation.TRACK_CHANGED in result)
    }

    @Test fun switchingBackendMustPreserveQueueEndpointAndPosition() {
        val after = paused.copy(
            queueCanonicalIds = listOf("t-1", "t-3"),
            queueIndex = 0,
            positionMs = 56000L,
            endpointId = "remote_server",
        )
        val result = Wave2TransitionInvariants.violations(paused, after, 700L)
        assertTrue(Wave2TransitionViolation.QUEUE_CHANGED in result)
        assertTrue(Wave2TransitionViolation.QUEUE_INDEX_CHANGED in result)
        assertTrue(Wave2TransitionViolation.POSITION_DRIFT in result)
        assertTrue(Wave2TransitionViolation.ENDPOINT_CHANGED in result)
    }

    @Test fun preservedPausedSnapshotPasses() {
        assertTrue(Wave2TransitionInvariants.violations(paused, paused, 0L).isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativePositionToleranceIsRejected() {
        Wave2TransitionInvariants.violations(paused, paused, -1L)
    }
}
