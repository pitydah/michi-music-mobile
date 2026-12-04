package org.michimusic.mobile.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalTruthRtpSenderReceiptTest {
    @Test fun noSessionOrNoPacketsDoesNotClaimObservation() {
        assertFalse(SignalTruthRtpSenderReceipt.isValid(SignalDestination.MICHI_STREAM, null, 12L, true))
        assertFalse(SignalTruthRtpSenderReceipt.isValid(SignalDestination.MICHI_STREAM, "", 12L, true))
        assertFalse(SignalTruthRtpSenderReceipt.isValid(SignalDestination.MICHI_STREAM, "a", 0L, true))
        assertFalse(SignalTruthRtpSenderReceipt.isValid(SignalDestination.MICHI_STREAM, "a", -1L, true))
    }

    private fun metrics(epoch: Long = 11L, ssrc: Long = 9988L, active: Boolean = true) =
        org.michimusic.link.rtp.RtpMetrics(
            packetsSent = 4L, pcmBytesReceived = 512L, pcmBytesDropped = 0L,
            bufferOverflowsTotal = 0L, consecutiveOverflows = 0, socketErrors = 0L,
            isActive = active, senderGeneration = epoch, ssrc = ssrc,
        )

    @Test fun snapshotMustMatchCurrentSessionGenerationAndSsrc() {
        assertTrue(SignalTruthRtpSenderReceipt.isBoundToActiveSender(
            "session-a", "session-a", 11L, 11L, 9988L, 9988L, metrics()))
        assertFalse(SignalTruthRtpSenderReceipt.isBoundToActiveSender(
            "session-a", "session-b", 11L, 11L, 9988L, 9988L, metrics()))
        assertFalse(SignalTruthRtpSenderReceipt.isBoundToActiveSender(
            "session-a", "session-a", 11L, 12L, 9988L, 9988L, metrics()))
        assertFalse(SignalTruthRtpSenderReceipt.isBoundToActiveSender(
            "session-a", "session-a", 12L, 12L, 9988L, 9988L, metrics()))
        assertFalse(SignalTruthRtpSenderReceipt.isBoundToActiveSender(
            "session-a", "session-a", 11L, 11L, 9988L, 7766L, metrics()))
        assertFalse(SignalTruthRtpSenderReceipt.isBoundToActiveSender(
            "session-a", "session-a", 11L, 11L, 9988L, 9988L, metrics(ssrc = 7766L)))
        assertFalse(SignalTruthRtpSenderReceipt.isBoundToActiveSender(
            "session-a", "session-a", 11L, 11L, 9988L, 9988L, metrics(active = false)))
        assertFalse(SignalTruthRtpSenderReceipt.isBoundToActiveSender(
            "", "", 11L, 11L, 9988L, 9988L, metrics()))
        assertFalse(SignalTruthRtpSenderReceipt.isBoundToActiveSender(
            "session-a", "session-a", 0L, 0L, 9988L, 9988L, metrics(epoch = 0L)))
    }

    @Test fun senderDoesNotBorrowPacketsForHostOrPhone() {
        assertFalse(SignalTruthRtpSenderReceipt.isValid(SignalDestination.REMOTE_HOST, "session", 12L, true))
        assertFalse(SignalTruthRtpSenderReceipt.isValid(SignalDestination.LOCAL, "session", 12L, true))
    }

    @Test fun inactiveSenderCannotBorrowOldPackets() {
        assertFalse(SignalTruthRtpSenderReceipt.isValid(SignalDestination.MICHI_STREAM, "old", 150L, false))
    }

    @Test fun onlyLiveStreamSessionCanShowSenderPacketCount() {
        assertTrue(SignalTruthRtpSenderReceipt.isValid(SignalDestination.MICHI_STREAM, "session-a", 12L, true))
    }
}
