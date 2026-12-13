package org.michimusic.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2LocalPlayAuthorityTest {
    private fun admitted(
        origin: PlayCommandOrigin = PlayCommandOrigin.IN_APP_UI_BUTTON,
        ownerIsLocal: Boolean = true,
        ownerEndpointId: String = "local_phone",
        intentLocalAllowed: Boolean = true,
        intentPending: Boolean = false,
        sensitiveRoute: Boolean = false,
    ) = localQueueMutationAdmitted(
        origin, ownerIsLocal, ownerEndpointId, intentLocalAllowed, intentPending, sensitiveRoute,
    )

    @Test fun nonSensitiveLocalMutationRequiresTheLocalOwnerAndPermittedIntent() {
        assertTrue(admitted())
        assertFalse(admitted(ownerIsLocal = false))
        assertFalse(admitted(ownerEndpointId = "desktop"))
        assertFalse(admitted(intentLocalAllowed = false))
        assertFalse(admitted(intentPending = true))
    }

    @Test fun sensitiveMutationAcceptsOnlyExplicitHumanOrigins() {
        assertTrue(admitted(sensitiveRoute = true))
        assertTrue(admitted(PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON, sensitiveRoute = true))
        assertTrue(admitted(PlayCommandOrigin.WIRED_OR_BT_HEADSET_KEY, sensitiveRoute = true))
        assertFalse(admitted(PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK, sensitiveRoute = true))
        assertFalse(admitted(PlayCommandOrigin.UNKNOWN_EXTERNAL_CONTROLLER, sensitiveRoute = true))
        assertFalse(admitted(PlayCommandOrigin.HANDOFF_PREPARATION, sensitiveRoute = true))
    }

    @Test fun handoffPreparationIsAuthorizedOnlyWhileATransferIsPending() {
        assertTrue(admitted(PlayCommandOrigin.HANDOFF_PREPARATION,
            ownerIsLocal = false, ownerEndpointId = "desktop", intentLocalAllowed = false,
            intentPending = true))
        assertFalse(admitted(PlayCommandOrigin.HANDOFF_PREPARATION,
            ownerIsLocal = false, ownerEndpointId = "desktop", intentLocalAllowed = false,
            intentPending = false))
    }

    @Test fun sensitivePlayLeaseIsReservedForExplicitHumanOrigins() {
        assertTrue(originMayConsumeSensitivePlayLease(PlayCommandOrigin.IN_APP_UI_BUTTON))
        assertTrue(originMayConsumeSensitivePlayLease(PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON))
        assertTrue(originMayConsumeSensitivePlayLease(PlayCommandOrigin.WIRED_OR_BT_HEADSET_KEY))
        assertFalse(originMayConsumeSensitivePlayLease(PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK))
        assertFalse(originMayConsumeSensitivePlayLease(PlayCommandOrigin.UNKNOWN_EXTERNAL_CONTROLLER))
        assertFalse(originMayConsumeSensitivePlayLease(PlayCommandOrigin.HANDOFF_PREPARATION))
    }
}
