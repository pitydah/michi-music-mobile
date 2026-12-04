package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2Bloque15SanitizedPlayerTest {

    @Test fun leAudioMaskDecoderUsesSdk0x08For32BitRejectsMultiBitAndGuardsApi35For96k() {
        assertEquals(32, Wave2LeAudioMaskDecoder.decodeBitsPerSample(0x08))
        assertNull(Wave2LeAudioMaskDecoder.decodeBitsPerSample(0x04))
        assertNull(Wave2LeAudioMaskDecoder.decodeBitsPerSample(0x01 or 0x02))
        assertNull(Wave2LeAudioMaskDecoder.decodeSampleRateHz(0x40 or 0x80, sdkInt = 35))
        assertNull(Wave2LeAudioMaskDecoder.decodeSampleRateHz(0x200, sdkInt = 34))
        assertEquals(96_000, Wave2LeAudioMaskDecoder.decodeSampleRateHz(0x200, sdkInt = 35))

        val coord = Wave2WirelessDiagnosticsCoordinator()
        coord.onRouteChanged(WirelessTransportKind.BLUETOOTH_LE_AUDIO_HEADSET, routeGeneration = 3L, routedCount = 1)
        coord.onLeAudioBroadcastReceived(
            BtLeAudioPublicSample(3L, "LC3", sampleRateMask = 0x200, bitsPerSampleMask = 0x08, frameDurationUs = 10_000, octetsPerFrame = 155, channelCount = 2),
        )
        val api34 = coord.snapshot(sdkInt = 34, hasBluetoothConnectPermission = true)
        assertNull(api34.negotiatedSampleRateHz)
        assertEquals(32, api34.negotiatedBitsPerSample)
        val api35 = coord.snapshot(sdkInt = 35, hasBluetoothConnectPermission = true)
        assertEquals(96_000, api35.negotiatedSampleRateHz)
        assertFalse(api35.canClaimLosslessBadge)
    }

    @Test fun usbIsoErrorPolicyAllowsExpectedCancelDuringTeardownWithoutPoisoningSession() {
        val policy = Wave2UsbIsoErrorAndHealthPolicy(maxConsecutiveErrorUrbs = 3, maxErrorsInWindow = 10, windowDurationMs = 2_000L)
        val cancelEnoent = policy.onUrbReaped(
            UsbIsoUrbReapReport(Wave2UsbIsoErrorAndHealthPolicy.ERRNO_ENOENT, 8, 8, Wave2UsbIsoErrorAndHealthPolicy.ERRNO_ENOENT, 0, 1_000L, isTeardownInProgress = true),
        )
        assertEquals(UsbIsoReapAction.CONTINUE_TEARDOWN_CANCEL_EXPECTED, cancelEnoent.action)
        assertFalse(cancelEnoent.mustPauseWithoutAutoplay)
        assertFalse(cancelEnoent.provesPhysicalDacPlayout)

        val cancelConnReset = policy.onUrbReaped(
            UsbIsoUrbReapReport(Wave2UsbIsoErrorAndHealthPolicy.ERRNO_ECONNRESET, 8, 8, Wave2UsbIsoErrorAndHealthPolicy.ERRNO_ECONNRESET, 0, 1_010L, isTeardownInProgress = true),
        )
        assertEquals(UsbIsoReapAction.CONTINUE_TEARDOWN_CANCEL_EXPECTED, cancelConnReset.action)

        val streamingEnoent = policy.onUrbReaped(
            UsbIsoUrbReapReport(Wave2UsbIsoErrorAndHealthPolicy.ERRNO_ENOENT, 8, 8, Wave2UsbIsoErrorAndHealthPolicy.ERRNO_ENOENT, 0, 1_050L, isTeardownInProgress = false),
        )
        assertEquals(UsbIsoReapAction.FATAL_DETACH_CLOSE_AND_SAFE_PAUSE, streamingEnoent.action)
        assertTrue(streamingEnoent.mustPauseWithoutAutoplay)
    }
}
