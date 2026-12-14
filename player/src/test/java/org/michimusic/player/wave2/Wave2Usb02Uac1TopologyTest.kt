package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** USB02: UAC1 full-speed PCM subset and its endpoint-recipient rate negotiation. */
class Wave2Usb02Uac1TopologyTest {
    @Test fun descriptorYieldsOneFullSpeedTypeIPcmAlternate() {
        val result = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1())
        assertTrue(result.valid)
        assertNull(result.error)
        val a = result.alternates.single()
        assertEquals(1, a.interfaceNumber)
        assertEquals(1, a.alternate)
        assertEquals(1, a.endpoint)
        assertEquals(288, a.payload)
        assertEquals(1, a.interval)
        assertEquals(1, a.sync)
        assertEquals(0x81, a.feedback)
        assertEquals(2, a.channels)
        assertEquals(3, a.subslot)
        assertEquals(24, a.bits)
        assertEquals(listOf(44_100, 48_000), a.rates.discrete)
        assertTrue(a.samplingFrequencyControl)
        assertEquals(Wave2Uac2MasterVolumeTarget(0, 2, true, UacSpecVersion.UAC1), a.masterVolume)
        assertEquals(Wave2UsbExclusiveProfilePolicy.Cadence.EXPLICIT,
            Wave2UsbExclusiveProfilePolicy.cadence(a))
    }

    @Test fun malformedUac1DescriptorsFailClosed() {
        assertFalse(Wave2Uac1Topology.inspect(ByteArray(0)).valid)
        assertFalse(Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1().copyOf(40)).valid)
        // Without the required EP sampling-frequency control only one exact rate may pass;
        // a broad descriptor with sync feedback but no CS endpoint is still rejected.
        val missingControl = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1(samplingControl = false))
        assertTrue(missingControl.valid)
        assertTrue(missingControl.alternates.singleOrNull() == null)
    }

    @Test fun adaptiveUac1WithoutFeedbackStillSelectsOnlyDeclaredRate() {
        val result = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1(syncMode = 2))
        assertTrue(result.valid)
        val a = result.alternates.single()
        assertEquals(2, a.sync)
        assertNull(a.feedback)
        assertEquals(Wave2UsbExclusiveProfilePolicy.Cadence.ADAPTIVE,
            Wave2UsbExclusiveProfilePolicy.cadence(a))
    }

    @Test fun endpointClockWritesOnlyAfterAnAuthorizedReadback() {
        val topology = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1())
        val alternate = topology.alternates.single()
        val port = FakeUac1EndpointClock(currentRate = 44_100)
        assertTrue(Wave2Uac1EndpointClock.configure(port, alternate, 48_000) { true })
        assertEquals(listOf(48_000), port.sets)
        assertEquals(48_000, port.currentRate)
    }

    @Test fun endpointClockReadbackMismatchFailsWithoutSecondGuess() {
        val topology = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1())
        val port = FakeUac1EndpointClock(currentRate = 44_100, honorWrite = false)
        assertFalse(Wave2Uac1EndpointClock.configure(port, topology.alternates.single(), 48_000) { true })
        assertEquals(listOf(48_000), port.sets)
        assertEquals(44_100, port.currentRate)
    }

    @Test fun endpointClockRefusesUnauthorizedOrUnsupportedRate() {
        val topology = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1())
        val port = FakeUac1EndpointClock(currentRate = 44_100)
        assertFalse(Wave2Uac1EndpointClock.configure(port, topology.alternates.single(), 48_000) { false })
        assertTrue(port.sets.isEmpty())
        assertFalse(Wave2Uac1EndpointClock.configure(port, topology.alternates.single(), 96_000) { true })
        assertTrue(port.sets.isEmpty())
    }

    @Test fun engineRequiresObservedFullSpeedAndReadback() {
        val topology = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1())
        val control = FakeUac1EndpointClock(currentRate = 44_100)
        val host = FakeUsbHost(controlPort = control)
        val iso = FakeUsbIso(speed = 2)
        val engine = Wave2UsbExclusiveEngine(host, iso)
        val state = engine.prepareUac1(Wave2UsbDescriptors.request(), topology)
        assertEquals(Wave2UsbExclusivePhase.PREPARED, state.phase)
        assertEquals(listOf(48_000), control.sets)
        assertTrue(iso.begun)
        assertFalse(engine.state.bitPerfectVerified)
    }

    @Test fun engineRejectsFullSpeedViolationAfterNativeBegin() {
        val topology = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1())
        val host = FakeUsbHost(controlPort = FakeUac1EndpointClock(currentRate = 48_000))
        val iso = FakeUsbIso(speed = 3)
        val engine = Wave2UsbExclusiveEngine(host, iso)
        val state = engine.prepareUac1(Wave2UsbDescriptors.request(), topology)
        assertEquals(Wave2UsbExclusivePhase.REJECTED, state.phase)
        assertEquals("UAC1 requires observed full speed", state.reason)
        assertTrue(iso.stopped >= 1)
    }

    @Test fun engineRejectsUac1IntervalOtherThanOneMillisecond() {
        val topology = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1())
        val engine = Wave2UsbExclusiveEngine(FakeUsbHost(), FakeUsbIso())
        val state = engine.prepareUac1(Wave2UsbDescriptors.request(interval = 125), topology)
        assertEquals(Wave2UsbExclusivePhase.REJECTED, state.phase)
    }
}
