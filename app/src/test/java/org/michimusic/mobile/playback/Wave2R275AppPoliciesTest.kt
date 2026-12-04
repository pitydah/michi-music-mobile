package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2R275AppPoliciesTest {

    @Test fun rtpAckPolicyRejectsLateAckAfterLocalReturnOrRoamingGenerationBump() {
        val binding = ActiveRtpSessionBinding(true, "sess-9", 4L, 2L, 999L)
        val valid = IncomingRtpAckCandidate("sess-9", 4L, 2L, 999L, true, 10_000L)
        assertEquals(RtpAckAdmissionOutcome.ACCEPTED_FRESH, Wave2RtpNetworkAndAckPolicy.evaluateIncomingAck(binding, valid, 12_000L))
        assertEquals(RtpAckAdmissionOutcome.REJECTED_EXPIRED_OR_CLOCK_REGRESSED, Wave2RtpNetworkAndAckPolicy.evaluateIncomingAck(binding, valid, 14_000L))
        assertEquals(
            RtpAckAdmissionOutcome.REJECTED_GENERATION_OR_SSRC_MISMATCH,
            Wave2RtpNetworkAndAckPolicy.evaluateIncomingAck(binding.copy(senderGeneration = 3L), valid, 11_000L),
        )
        assertEquals(
            RtpAckAdmissionOutcome.REJECTED_OWNER_NOT_RTP,
            Wave2RtpNetworkAndAckPolicy.evaluateIncomingAck(binding.copy(isRtpOwnerActive = false), valid, 11_000L),
        )
    }

    @Test fun wifiLockLeaseAcquiresOnlyInActiveRtpAndReleasesOnOutagePauseOrDestroy() {
        val lease = Wave2RtpWifiLockLeasePolicy(maxNetworkOutageHoldMs = 15_000L)
        assertEquals(WifiLockTransition.NO_OP, lease.reconcile(false, true, true, true, 1_000L))
        assertEquals(WifiLockTransition.ACQUIRE, lease.reconcile(true, true, true, true, 2_000L))
        assertTrue(lease.isHeld)
        assertEquals(WifiLockTransition.NO_OP, lease.reconcile(true, true, false, true, 5_000L))
        assertEquals(WifiLockTransition.RELEASE, lease.reconcile(true, true, false, true, 21_000L))
        assertFalse(lease.isHeld)
        assertEquals(WifiLockTransition.ACQUIRE, lease.reconcile(true, true, true, true, 22_000L))
        assertEquals(WifiLockTransition.RELEASE, lease.forceReleaseOnDestroy())
        assertFalse(lease.isHeld)
    }

    @Test fun readAfterWritePolicyUnifiesPcmEditorsUsbHalAndRevokesOnOwnerChange() {
        val ctx = ControlFeedbackContext(true, 10L, "srv-1", 5L, 3L)
        val peqTicket = ControlWriteTicket(SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA, ctx, requestedRevision = 4L)

        val pending = SignalTruthReadAfterWritePolicy.evaluate(
            peqTicket, ctx, ControlReadbackEvidence(engineAcceptedConfig = true, appliedRevision = 3L, framesProcessedInEpoch = 0L),
        )
        assertEquals(SignalTruthControlFeedbackState.PCM_PENDING, pending.state)

        val applied = SignalTruthReadAfterWritePolicy.evaluate(
            peqTicket, ctx, ControlReadbackEvidence(engineAcceptedConfig = true, appliedRevision = 4L, framesProcessedInEpoch = 512L, hasFreshPcmReceipt = true),
        )
        assertEquals(SignalTruthControlFeedbackState.APPLIED_CAUSAL, applied.state)

        val revoked = SignalTruthReadAfterWritePolicy.evaluate(
            peqTicket, ctx.copy(ownerRevision = 11L), ControlReadbackEvidence(engineAcceptedConfig = true, appliedRevision = 4L, framesProcessedInEpoch = 512L, hasFreshPcmReceipt = true),
        )
        assertEquals(SignalTruthControlFeedbackState.REVOKED_CONTEXT_CHANGED, revoked.state)

        val usbTicket = ControlWriteTicket(SignalTruthEditorKind.USB_MIXER_OR_TIER2, ctx, requestedRevision = 1L, requestedAudioTrackGeneration = 8L, requestedSampleRateHz = 96_000)
        val usbApplied = SignalTruthReadAfterWritePolicy.evaluate(
            usbTicket, ctx, ControlReadbackEvidence(engineAcceptedConfig = true, halReadbackMatchesRequest = true, observedAudioTrackGeneration = 9L, observedAudioTrackSampleRateHz = 96_000),
        )
        assertEquals(SignalTruthControlFeedbackState.APPLIED_HAL_REQUESTED_NOT_PHYSICAL_DAC, usbApplied.state)
    }
}
