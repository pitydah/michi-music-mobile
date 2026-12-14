package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** USB11: implicit feedback through an ISO IN endpoint with an unambiguous pair. */
class Wave2Usb11ImplicitFeedbackTest {
    private fun descriptor() = Wave2UsbDescriptors.uac2(
        includeFeedback = false, implicitFeedback = true, packetBytes = 288)

    private fun cadence(): Wave2UsbImplicitCadenceSpec =
        Wave2UsbImplicitCadenceSpec(2, 0x82, 32, 6, 48_000, 1000)

    @Test fun descriptorPairsTheOutputStreamWithASeparateImplicitInInterface() {
        val result = Wave2Uac2Topology.inspect(descriptor())
        assertTrue(result.error, result.valid)
        val out = result.alternates.single()
        assertEquals(1, out.interfaceNumber)
        assertEquals(1, out.endpointSyncType)
        assertNull(out.feedbackEndpointAddress)
        assertNull(out.feedbackPacketBytes)
        val implicit = out.implicitFeedback
        assertNotNull(implicit)
        assertEquals(2, implicit!!.interfaceNumber)
        assertEquals(0x82, implicit.endpointAddress)
        assertEquals(32, implicit.maxPayloadBytes)
        assertEquals(6, implicit.bytesPerPcmFrame)
        assertEquals(5, implicit.clockSourceId)
        assertEquals(1, implicit.intervalExponent)
        assertEquals(Wave2UsbExclusiveProfilePolicy.Cadence.IMPLICIT,
            Wave2UsbExclusiveProfilePolicy.cadence(out))
        // The implicit IN alternate is a pair, not a second PCM playback sink.
        assertFalse(result.isTransportReady)
    }

    @Test fun enginePreparesOnlyWhenTheHostClaimsTheExactPair() {
        val topology = Wave2Uac2Topology.inspect(descriptor())
        val iso = FakeUsbIso().apply { implicitSupported = true; implicitPreview = intArrayOf(288) }
        val host = FakeUsbHost(controlPort = FakeUsbControl(), implicitCadence = cadence())
        val engine = Wave2UsbExclusiveEngine(host, iso)
        assertEquals(Wave2UsbExclusivePhase.PREPARED,
            engine.prepare(Wave2UsbDescriptors.request(), topology).phase)
        val accepted = engine.submit(ByteArray(288), 0, 288, "usb:test", 4L)
        assertTrue(accepted.accepted)
        assertEquals(288, accepted.bytesConsumed)
        assertEquals(1, iso.implicitConfigured)
        assertEquals(1L, engine.state.packetsAcceptedByTransport)
    }

    @Test fun wrongOrMissingClaimedCadenceIsRejected() {
        val topology = Wave2Uac2Topology.inspect(descriptor())
        val iso = FakeUsbIso().apply { implicitSupported = true; implicitPreview = intArrayOf(288) }
        val wrong = cadence().copy(interfaceIn = 3)
        val engine = Wave2UsbExclusiveEngine(
            FakeUsbHost(controlPort = FakeUsbControl(), implicitCadence = wrong), iso)
        val state = engine.prepare(Wave2UsbDescriptors.request(), topology)
        assertEquals(Wave2UsbExclusivePhase.REJECTED, state.phase)
        assertEquals("implicit feedback pair not claimed and verified", state.reason)

        val missing = Wave2UsbExclusiveEngine(
            FakeUsbHost(controlPort = FakeUsbControl(), implicitCadence = null), iso)
        assertEquals(Wave2UsbExclusivePhase.REJECTED,
            missing.prepare(Wave2UsbDescriptors.request(), topology).phase)
    }

    @Test fun transportWithoutImplicitSupportRejectsTheSession() {
        val topology = Wave2Uac2Topology.inspect(descriptor())
        val iso = FakeUsbIso().apply { implicitSupported = false }
        val host = FakeUsbHost(controlPort = FakeUsbControl(), implicitCadence = cadence())
        val engine = Wave2UsbExclusiveEngine(host, iso)
        assertEquals(Wave2UsbExclusivePhase.REJECTED,
            engine.prepare(Wave2UsbDescriptors.request(), topology).phase)
    }

    @Test fun invalidNativeCadenceIsTerminalAndConsumesNothing() {
        val topology = Wave2Uac2Topology.inspect(descriptor())
        val iso = FakeUsbIso().apply {
            implicitSupported = true
            implicitPreview = intArrayOf(287) // not a whole 6-byte frame
        }
        val host = FakeUsbHost(controlPort = FakeUsbControl(), implicitCadence = cadence())
        val engine = Wave2UsbExclusiveEngine(host, iso)
        engine.prepare(Wave2UsbDescriptors.request(), topology)
        val accepted = engine.submit(ByteArray(288), 0, 288, "usb:test", 4L)
        assertFalse(accepted.accepted)
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)
        assertEquals("invalid implicit cadence", engine.state.reason)
        assertEquals(0L, engine.state.packetsAcceptedByTransport)
    }

    @Test fun sealingInputAlsoSealsTheImplicitCaptureOnlyAfterArm() {
        val topology = Wave2Uac2Topology.inspect(descriptor())
        val iso = FakeUsbIso().apply { implicitSupported = true; implicitPreview = intArrayOf(288) }
        val host = FakeUsbHost(controlPort = FakeUsbControl(), implicitCadence = cadence())
        val engine = Wave2UsbExclusiveEngine(host, iso)
        engine.prepare(Wave2UsbDescriptors.request(), topology)
        assertTrue(engine.sealPcmInput("usb:test", 4L))
        assertEquals(0, iso.implicitSealed) // never armed, so no capture ring existed
    }
}
