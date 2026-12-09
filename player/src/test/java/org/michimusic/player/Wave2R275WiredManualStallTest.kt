package org.michimusic.player

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/** Tests the same ticket/authorization and fenced renderer transaction used at runtime. */
class Wave2R275WiredManualStallTest {
    private fun identity(routeEpoch: Long = 1, uri: String = "content://audio/42", entry: String = "queue-42") =
        ManualStallPlaybackIdentity(
            mediaId="42", queueEntryId=entry, uri=uri, queueIndex=0, queueGeneration=1,
            ownerEndpointId="local_phone", ownerIsLocal=true, ownerRevision=2,
            intentGeneration=3, intentPermitted=true, hasPendingHandoff=false,
            routeGeneration=routeEpoch, routeDeviceId=10, isUsbRecoveryRequired=false,
        )

    @Test fun humanPlayReusesOneTicketWithoutAutoplay() {
        val gate=ManualStallRetryGate(); val id=identity()
        assertTrue(gate.offer(id, 10_000))
        assertEquals(ManualStallRetryDecision.REJECT_NON_HUMAN_OR_UNAUTHORIZED_ORIGIN,
            gate.consume(PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK,id,10_100))
        assertTrue(gate.hasPendingTicket())
        assertEquals(ManualStallRetryDecision.ALLOW_ONE_SHOT_RETRY,
            gate.consume(PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON,id,10_300))
        assertFalse(gate.hasPendingTicket())
        assertEquals(ManualStallRetryDecision.REJECT_NO_ACTIVE_TICKET,
            gate.consume(PlayCommandOrigin.IN_APP_UI_BUTTON,id,10_400))
    }

    @Test fun routeTopologyOrOccurrenceChangeRevokesBeforeRendererReset() {
        val gate=ManualStallRetryGate();val id=identity()
        gate.offer(id, 10_000)
        assertEquals(ManualStallRetryDecision.REJECT_IDENTITY_OR_ROUTE_CHANGED,
            gate.consume(PlayCommandOrigin.IN_APP_UI_BUTTON,identity(routeEpoch=2),10_100))
        assertFalse(gate.hasPendingTicket())
        gate.offer(id,10_200)
        assertEquals(ManualStallRetryDecision.REJECT_IDENTITY_OR_ROUTE_CHANGED,
            gate.consume(PlayCommandOrigin.IN_APP_UI_BUTTON,identity(entry="different"),10_300))
    }

    @Test fun anInAppControllerIdentityNeedsANewGestureLease() {
        val lease=ManualStallGestureLease(maxAgeMs=2_000)
        assertFalse(lease.consume(500))
        lease.arm(1_000)
        assertTrue(lease.consume(1_001))
        assertFalse(lease.consume(1_002))
        lease.arm(2_000)
        assertFalse(lease.consume(4_001))
        lease.arm(6_000)
        lease.invalidate()
        assertFalse(lease.consume(6_010))
    }

    @Test fun aRegressedClockCannotAuthorizeAnInAppGesture() {
        val lease=ManualStallGestureLease()
        lease.arm(2_000)
        assertFalse(lease.consume(1_999))
    }

    @Test fun anExplicitPauseRevokesTicketBeforeAnyStop() {
        val gate=ManualStallRetryGate();gate.offer(identity(),10_000)
        gate.onContextInvalidated()
        assertFalse(gate.hasPendingTicket())
    }

    @Test fun acceptedRendererResetIsFencedBeforeAndAfterEveryStep() {
        val steps=mutableListOf<String>();var valid=true
        val ok=UsbHotplugRendererRecovery.reinitialize(2,0,4312,
            requestSpeaker={ steps+="preserve route" },
            resetRenderer={ steps+="stop" },
            restorePosition={i,p-> steps+="seek:$i:$p" },
            prepare={steps+="prepare"},
            stillAuthorized={valid},
        )
        assertTrue(ok)
        assertEquals(listOf("preserve route","stop","seek:0:4312","prepare"),steps)
    }

    @Test fun supersededOwnerAfterStopForbidsSeekAndPrepare() {
        val steps=mutableListOf<String>();var valid=true
        val ok=UsbHotplugRendererRecovery.reinitialize(2,0,123,
            requestSpeaker={steps+="preserve"},
            resetRenderer={steps+="stop";valid=false},
            restorePosition={_,_->steps+="seek"},prepare={steps+="prepare"},stillAuthorized={valid},
        )
        assertFalse(ok)
        assertEquals(listOf("preserve","stop"),steps)
    }
}
