package org.michimusic.r275

import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.michimusic.player.*
import org.michimusic.player.wave2.*
import org.michimusic.mobile.playback.*

class R275HardeningTests {
    private fun identity(queue: Long = 0L) = ManualStallPlaybackIdentity(
        mediaId="m", queueEntryId="entry", uri="content://doc", queueIndex=0,
        queueGeneration=queue, ownerEndpointId="local_phone", ownerIsLocal=true,
        ownerRevision=0, intentGeneration=0, intentPermitted=true,
        hasPendingHandoff=false, routeGeneration=0, routeDeviceId=8,
        isUsbRecoveryRequired=false,
    )

    @Test fun initialZeroEpochIsNotMistakenForMissingIdentity() {
        assertNotNull(Wave2ManualStallRetryPolicy.issueTicket(identity(), 0))
    }

    @Test fun reissuedTicketWithNoOccurrenceDoesNotGrantPlay() {
        assertNull(Wave2ManualStallRetryPolicy.issueTicket(identity().copy(queueEntryId=""), 1000))
        assertNull(Wave2ManualStallRetryPolicy.issueTicket(identity().copy(uri=""), 1000))
    }

    @Test fun staleTicketCannotReplayThroughAtomicGate() {
        val gate=ManualStallRetryGate()
        assertTrue(gate.offer(identity(), 1000))
        assertEquals(ManualStallRetryDecision.ALLOW_ONE_SHOT_RETRY, gate.consume(PlayCommandOrigin.IN_APP_UI_BUTTON, identity(), 1010))
        assertEquals(ManualStallRetryDecision.REJECT_NO_ACTIVE_TICKET, gate.consume(PlayCommandOrigin.IN_APP_UI_BUTTON, identity(), 1020))
        assertFalse(gate.hasPendingTicket())
    }

    @Test fun automaticCallbackCannotConsumeManualTicket() {
        val gate=ManualStallRetryGate(); gate.offer(identity(), 1000)
        assertEquals(ManualStallRetryDecision.REJECT_NON_HUMAN_OR_UNAUTHORIZED_ORIGIN, gate.consume(PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK, identity(), 1010))
        assertTrue(gate.hasPendingTicket())
        gate.onContextInvalidated();assertFalse(gate.hasPendingTicket())
    }

    @Test fun queueChangeRevokesTicketAndBlocksManualRetry() {
        val gate=ManualStallRetryGate();gate.offer(identity(), 1000)
        assertEquals(ManualStallRetryDecision.REJECT_IDENTITY_OR_ROUTE_CHANGED, gate.consume(PlayCommandOrigin.IN_APP_UI_BUTTON, identity(1), 1010))
        assertFalse(gate.hasPendingTicket())
    }

    @Test fun clockRegressedOrExpiredRevokesWithoutAutoplay() {
        val gate=ManualStallRetryGate();gate.offer(identity(), 2000)
        assertEquals(ManualStallRetryDecision.REJECT_TICKET_EXPIRED_OR_CLOCK_REGRESSED, gate.consume(PlayCommandOrigin.IN_APP_UI_BUTTON, identity(), 1999))
        assertFalse(gate.hasPendingTicket())
    }

    @Test fun wifiLockInvalidTimeMustReleaseHeldLease() {
        val lease=Wave2RtpWifiLockLeasePolicy()
        assertEquals(WifiLockTransition.ACQUIRE,lease.reconcile(true,true,true,true,10))
        assertEquals(WifiLockTransition.RELEASE,lease.reconcile(true,true,true,true,-1))
        assertFalse(lease.isHeld)
    }

    @Test fun rtpHmacAndOccurrenceAreMandatoryForAdmission() {
        val bound=ActiveRtpSessionBinding(true,"a",1,1,null)
        val ack=IncomingRtpAckCandidate("a",1,1,10,false,100)
        assertEquals(RtpAckAdmissionOutcome.REJECTED_UNAUTHENTICATED,Wave2RtpNetworkAndAckPolicy.evaluateIncomingAck(bound,ack,200))
        assertEquals(RtpAckAdmissionOutcome.REJECTED_SESSION_OR_OCCURRENCE_MISMATCH,Wave2RtpNetworkAndAckPolicy.evaluateIncomingAck(bound,ack.copy(authenticatedByHmac=true,occurrenceId=2),200))
    }

    @Test fun securityExceptionNestedCauseMapsToStorageAccess() {
        val wrapped=IllegalStateException("Playback failed",SecurityException("SAF revoked"))
        val result=Wave2CodecFormatErrorPolicy.classifyThrowable(wrapped)
        assertEquals(CodecPlaybackErrorCategory.STORAGE_OR_SAF_ACCESS_DENIED,result.category)
        assertFalse(result.allowAutoSkipWithoutUserAction)
    }

    @Test fun missingAttributionLicenseAssetBlocksDistributionGate() {
        assertFalse(Wave2OpraAttributionPolicy.hasRequiredLicenseAssets(setOf("licenses/OPRA-ATTRIBUTION.txt")))
        assertTrue(Wave2OpraAttributionPolicy.hasRequiredLicenseAssets(setOf(
            "licenses/OPRA-ATTRIBUTION.txt", "licenses/CC-BY-SA-4.0-LICENSE.txt")))
    }

    @Test fun negativeFeedbackRevisionNeverPromotesToApplied() {
        val ctx=ControlFeedbackContext(true,0,"service",0,0)
        val invalid=ControlWriteTicket(SignalTruthEditorKind.REPLAY_GAIN_OR_PREAMP,ctx,-1)
        val evidence=ControlReadbackEvidence(true,-1,256,true)
        assertEquals(SignalTruthControlFeedbackState.REJECTED_OR_UNAVAILABLE,SignalTruthReadAfterWritePolicy.evaluate(invalid,ctx,evidence).state)
    }

    @Test fun alacMalformedFullboxCannotBeRecognizedAsRawCookie() {
        val fullbox=ByteArray(36)
        fullbox[3]=36;fullbox[4]= 'a'.code.toByte();fullbox[5]='l'.code.toByte();fullbox[6]='a'.code.toByte();fullbox[7]='c'.code.toByte()
        assertNull(Wave2AlacMagicCookieValidator.extractAndValidate(fullbox))
    }
}
