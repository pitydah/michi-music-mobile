package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.player.wave2.Wave2Tier2SessionExclusions

class Wave2R24GeminiBlock12RegressionTest {
    @Test fun classifiesNotificationHeadsetAndUnknownControllers() {
        assertEquals(PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON,
            Wave2MediaSessionPlayGatePlayer.classifyOrigin(true, "com.android.systemui"))
        assertEquals(PlayCommandOrigin.IN_APP_UI_BUTTON,
            Wave2MediaSessionPlayGatePlayer.classifyOrigin(false, "org.michimusic.mobile"))
        assertEquals(PlayCommandOrigin.WIRED_OR_BT_HEADSET_KEY,
            Wave2MediaSessionPlayGatePlayer.classifyOrigin(false, "com.android.bluetooth"))
        assertEquals(PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK,
            Wave2MediaSessionPlayGatePlayer.classifyOrigin(false, null))
        assertEquals(PlayCommandOrigin.UNKNOWN_EXTERNAL_CONTROLLER,
            Wave2MediaSessionPlayGatePlayer.classifyOrigin(false, "com.example.unknown"))
        // Not a verified notification controller; an arbitrary SystemUI package is not consent.
        assertEquals(PlayCommandOrigin.UNKNOWN_EXTERNAL_CONTROLLER,
            Wave2MediaSessionPlayGatePlayer.classifyOrigin(false, "com.android.systemui"))
    }

    @Test fun twoRejectedRatesRemainExcludedUntilUsbDetaches() {
        val exclusions = Wave2Tier2SessionExclusions()
        exclusions.markRejected(7, 88_200)
        exclusions.markRejected(7, 192_000)
        assertEquals(setOf(88_200, 192_000), exclusions.snapshotFor(7))
        assertFalse(exclusions.isRejected(8, 88_200))
        assertTrue(exclusions.isRejected(7, 192_000))
        exclusions.clearDevice(7)
        assertTrue(exclusions.snapshotFor(7).isEmpty())
    }

    @Test fun usbRecoveryPolicyDeniesBackgroundAndRemoteOwners() {
        assertFalse(UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
            PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK, true, false))
        assertFalse(UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
            PlayCommandOrigin.IN_APP_UI_BUTTON, false, false))
        assertFalse(UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
            PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON, true, true))
        assertTrue(UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
            PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON, true, false))
    }
}
