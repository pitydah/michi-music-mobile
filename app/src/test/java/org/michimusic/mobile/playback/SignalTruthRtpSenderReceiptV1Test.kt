package org.michimusic.mobile.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.SignalTruthEvidencePolicy
import org.michimusic.core.models.SignalTruthEvidenceStage
import org.michimusic.link.dto.ReceiverSessionEffectiveDto
import org.michimusic.link.rtp.RtpAudioSender
import org.michimusic.link.rtp.RtpMetrics
import java.net.DatagramPacket
import java.net.DatagramSocket

class SignalTruthRtpSenderReceiptV1Test {
    private fun m(age: Long?, generation: Long = 17L, ssrc: Long = 88L, packets: Long = 2L, active: Boolean = true) =
        RtpMetrics(packets, 1920L, 0, 0, 0, 0, active, generation, ssrc, age)
    private fun receipt(metrics: RtpMetrics?, before: String? = "session-a", after: String? = "session-a",
        beforeGen: Long = 17L, afterGen: Long = 17L, beforeSsrc: Long? = 88L, afterSsrc: Long? = 88L,
        now: Long = 9_000L, endpointId: String = "receiver-a") =
        SignalTruthRtpSenderReceipt.verifiedSenderReceipt(
            SignalDestination.MICHI_STREAM, endpointId, before, after,
            beforeGen, afterGen, beforeSsrc, afterSsrc, metrics, now,
        )
    @Test fun recentSuccessfulSendProducesV1SenderEvidence() {
        val r = receipt(m(500L))
        assertTrue(r != null)
        assertEquals(SignalTruthEvidenceStage.RTP_SENDER, r!!.stage)
        assertTrue(SignalTruthEvidencePolicy.isObserved(r, r.epoch, 9_000L))
    }
    @Test fun noFreshPacketRefusesHistoricalCounter() {
        assertEquals(null, receipt(m(3_000L)))
        assertEquals(null, receipt(m(60_000L)))
    }
    @Test fun unknownPacketAgeOrEmptyCounterRejects() {
        assertEquals(null, receipt(m(null)))
        assertEquals(null, receipt(m(0L, packets = 0L)))
    }
    @Test fun rotatingTransportSessionOrSenderGenerationRejects() {
        assertEquals(null, receipt(m(0L), after = "session-b"))
        assertEquals(null, receipt(m(0L), afterGen = 18L))
        assertEquals(null, receipt(m(0L, generation = 18L)))
    }
    @Test fun rotatingSsrcAndInactiveSenderRejects() {
        assertEquals(null, receipt(m(0L), afterSsrc = 99L))
        assertEquals(null, receipt(m(0L, ssrc = 99L)))
        assertEquals(null, receipt(m(0L, active = false)))
    }
    @Test fun noRemoteEndpointOrTimebaseCannotClaimObserved() {
        assertEquals(null, receipt(m(100L), endpointId = ""))
        assertEquals(null, receipt(m(10_000L), now = 9_000L))
    }
    @Test fun senderV1DoesNotProveRemoteReceivingOrDac() {
        val r = receipt(m(300L))!!
        assertEquals(SignalTruthEvidenceStage.RTP_SENDER, r.stage)
        assertFalse(r.stage == SignalTruthEvidenceStage.RTP_RECEIVER)
        assertEquals("sender-lease:17", r.epoch.queueEntryId)
        assertEquals("session-a", r.epoch.transportSessionId)
    }
    @Test fun socketSendIsOnlyFreshAfterDatagramTransmitted() {
        val sink = DatagramSocket()
        val sender = RtpAudioSender()
        try {
            sink.soTimeout = 3000
            val session = ReceiverSessionEffectiveDto(streamPort = sink.localPort, ssrc = 88L)
            sender.start("127.0.0.1", session, CoroutineScope(Dispatchers.IO + SupervisorJob()))
            val g = sender.currentSenderGeneration
            val before = sender.getMetrics()
            assertEquals(null, before.lastSentPacketAgeMs)
            assertTrue(sender.sendPcmChunkForGeneration(ByteArray(1920), g))
            val packet = DatagramPacket(ByteArray(2048), 2048)
            sink.receive(packet)
            var after = sender.getMetrics()
            repeat(30) { if (after.lastSentPacketAgeMs == null) {
                Thread.sleep(10)
                after = sender.getMetrics()
            } }
            assertTrue(after.lastSentPacketAgeMs != null)
            assertTrue(after.packetsSent > 0)
            val r = SignalTruthRtpSenderReceipt.verifiedSenderReceipt(
                SignalDestination.MICHI_STREAM, "receiver-a", "real", "real",
                g, g, 88L, 88L, after, 100_000L,
            )
            assertTrue(r != null)
        } finally { sender.stop(); sink.close() }
    }
    @Test fun stopRevokesSenderFreshnessAndLease() {
        val sink = DatagramSocket()
        val sender = RtpAudioSender()
        try {
            sender.start("127.0.0.1", ReceiverSessionEffectiveDto(streamPort=sink.localPort),
                CoroutineScope(Dispatchers.IO + SupervisorJob()))
            val old = sender.currentSenderGeneration
            sender.stop()
            val stopped = sender.getMetrics()
            assertFalse(stopped.isActive)
            assertEquals(null, stopped.lastSentPacketAgeMs)
            assertEquals(null, SignalTruthRtpSenderReceipt.verifiedSenderReceipt(
                SignalDestination.MICHI_STREAM, "receiver-a", "real", "real",
                old, old, 1001L, 1001L, stopped, 1000L,
            ))
        } finally { sender.stop(); sink.close() }
    }
}
