package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** USB04: explicit asynchronous feedback, its freshness window and session expiry. */
class Wave2Usb04FeedbackSessionTest {
    private val fsWord = 786_432L // 48000 samples/s in 10.14 per 1 ms
    private val hsWord = 393_216L // 48000 samples/s in 16.16 per 125 us

    @Test fun fullSpeedFeedbackIsAcceptedAndPacedExactly() {
        var now = 0L
        val pacer = Wave2Uac2FeedbackPacer(48_000, 6, 1_000, 288, 2) { now }
        assertTrue(pacer.observe((1L shl 32) or fsWord, 0))
        assertTrue(pacer.hasObservedFeedback)
        assertEquals(Wave2Uac2FeedbackPacer.Packet(0, 48, 288), pacer.next(288))
        assertEquals(1L, pacer.packetNumber)
        assertEquals(listOf(1L, 2L), pacer.previewBatch(576, 3, false).map { it.number })
    }

    @Test fun highSpeedFeedbackUsesA16BitWordAnd125usIntervals() {
        var now = 0L
        val pacer = Wave2Uac2FeedbackPacer(48_000, 6, 125, 36, 3) { now }
        assertTrue(pacer.observe((1L shl 32) or hsWord, 0))
        assertEquals(Wave2Uac2FeedbackPacer.Packet(0, 6, 36), pacer.next(36))
    }

    @Test fun staleOldSequenceAndOutOfToleranceFeedbackAreIgnored() {
        var now = 0L
        val pacer = Wave2Uac2FeedbackPacer(48_000, 6, 1_000, 288, 2) { now }
        assertTrue(pacer.observe((1L shl 32) or fsWord, 0))
        now = 33_000_000L
        assertFalse(pacer.observe((2L shl 32) or fsWord, 0))
        now = 0L
        assertFalse(pacer.observe((1L shl 32) or fsWord, 0))
        assertFalse(pacer.observe((2L shl 32) or (fsWord * 105 / 100), 0))
        assertFalse(pacer.observe((2L shl 32), 0))
    }

    @Test fun startupAndActiveDeadlinesAreBounded() {
        var now = 0L
        val pacer = Wave2Uac2FeedbackPacer(48_000, 6, 1_000, 288, 2) { now }
        now = 499_999_999L
        assertFalse(pacer.feedbackDeadlineExceeded())
        now = 500_000_000L
        assertTrue(pacer.feedbackDeadlineExceeded())
        now = 0L
        assertTrue(pacer.observe((1L shl 32) or fsWord, 0))
        now = 249_999_999L
        assertFalse(pacer.feedbackDeadlineExceeded())
        now = 250_000_000L
        assertTrue(pacer.feedbackDeadlineExceeded())
    }

    @Test fun feedbackNotReplacedByNominalRateAfterThirtyTwoIntervals() {
        var now = 0L
        val pacer = Wave2Uac2FeedbackPacer(48_000, 6, 1_000, 288, 2) { now }
        assertTrue(pacer.observe((1L shl 32) or fsWord, 0))
        repeat(32) { assertNotNull(pacer.next(288)) }
        assertEquals(32L, pacer.packetNumber)
        assertNull(pacer.next(288))
        assertNull(pacer.propose(288))
    }

    @Test fun unsupportedSpeedOrIntervalFailsClosedOnConstruction() {
        assertTrue(runCatching { Wave2Uac2FeedbackPacer(48_000, 6, 1_000, 288, 4) }.isFailure)
        assertTrue(runCatching { Wave2Uac2FeedbackPacer(48_000, 6, 100, 288, 2) }.isFailure)
        assertTrue(runCatching { Wave2Uac2FeedbackPacer(48_000, 6, 1_000, 0, 2) }.isFailure)
    }

    @Test fun engineRejectsTheSessionWhenFeedbackNeverArrives() {
        var now = 1_000_000_000L
        val topology = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2())
        val iso = FakeUsbIso()
        val engine = Wave2UsbExclusiveEngine(FakeUsbHost(controlPort = FakeUsbControl()), iso) { now }
        assertEquals(Wave2UsbExclusivePhase.PREPARED,
            engine.prepare(Wave2UsbDescriptors.request(), topology).phase)
        assertFalse(engine.submit(ByteArray(288), 0, 288, "usb:test", 4L).accepted)
        assertEquals(Wave2UsbExclusivePhase.PREPARED, engine.state.phase)
        now += 500_000_000L
        assertNull(engine.completedPcmBytes("usb:test", 4L))
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)
        assertEquals("USB explicit feedback deadline exceeded", engine.state.reason)
        assertTrue(iso.stopped >= 1)
    }

    @Test fun engineSubmitsOnlyPacketsDerivedFromObservedFeedback() {
        var now = 1_000_000_000L
        val topology = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2())
        val iso = FakeUsbIso()
        iso.feedbackObservation = { ((2L shl 32) or fsWord) to now }
        val engine = Wave2UsbExclusiveEngine(FakeUsbHost(controlPort = FakeUsbControl()), iso) { now }
        engine.prepare(Wave2UsbDescriptors.request(), topology)
        val acceptance = engine.submit(ByteArray(288), 0, 288, "usb:test", 4L)
        assertTrue(acceptance.accepted)
        assertEquals(288, acceptance.bytesConsumed)
        assertEquals(0L, acceptance.packetNumber)
        assertEquals(1, iso.configuredFeedback)
        assertEquals(1L, engine.state.packetsAcceptedByTransport)
    }

    @Test fun detachedOrRevokedAuthorityClosesTheSession() {
        val topology = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2())
        val host = FakeUsbHost(controlPort = FakeUsbControl())
        val engine = Wave2UsbExclusiveEngine(host, FakeUsbIso())
        engine.prepare(Wave2UsbDescriptors.request(), topology)
        assertTrue(engine.hasLivePcmAuthority("usb:test", 4L))
        host.attachedFlag = false
        assertFalse(engine.hasLivePcmAuthority("usb:test", 4L))
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)
        assertEquals("USB PCM authority revoked", engine.state.reason)
    }

    @Test fun generationChangeDuringSessionRevokesPcmAuthority() {
        val topology = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2())
        val host = FakeUsbHost(controlPort = FakeUsbControl())
        val engine = Wave2UsbExclusiveEngine(host, FakeUsbIso())
        engine.prepare(Wave2UsbDescriptors.request(), topology)
        host.generation = 8L
        assertFalse(engine.hasLivePcmAuthority("usb:test", 4L))
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)
    }
}
