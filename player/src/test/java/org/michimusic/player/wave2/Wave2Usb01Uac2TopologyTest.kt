package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** USB01: UAC2 descriptor parsing and clock negotiation with a real readback round-trip. */
class Wave2Usb01Uac2TopologyTest {
    @Test fun descriptorYieldsOneExplicitPcmAlternateAndMasterTarget() {
        val result = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2())
        assertTrue(result.valid)
        assertTrue(result.declaredUac2)
        assertNull(result.error)
        assertEquals(0, result.controlInterfaceNumber)
        assertEquals(5, result.clocks.keys.single())
        assertTrue(result.clocks.getValue(5).frequencyControlReadable)
        val a = result.alternates.single()
        assertEquals(1, a.interfaceNumber)
        assertEquals(1, a.alternateSetting)
        assertEquals(1, a.endpointAddress)
        assertEquals(288, a.maxPayloadBytes)
        assertEquals(1, a.intervalExponent)
        assertEquals(1, a.endpointSyncType)
        assertEquals(0x81, a.feedbackEndpointAddress)
        assertEquals(3, a.feedbackPacketBytes)
        assertEquals(2, a.channelCount)
        assertEquals(3, a.subslotBytes)
        assertEquals(24, a.validBits)
        assertEquals(5, a.clockSourceId)
        // A descriptor is never transport readiness or a physical DAC certificate.
        assertFalse(result.isTransportReady)
        assertTrue(a.requiresClockNegotiation)
        val target = result.masterVolumeByTerminal[1]
        assertNotNull(target)
        assertEquals(Wave2Uac2MasterVolumeTarget(0, 2, true), target)
        assertEquals(Wave2UsbExclusiveProfilePolicy.Cadence.EXPLICIT,
            Wave2UsbExclusiveProfilePolicy.cadence(a))
    }

    @Test fun malformedOrAmbiguousDescriptorsFailClosed() {
        assertFalse(Wave2Uac2Topology.inspect(ByteArray(0)).valid)
        assertFalse(Wave2Uac2Topology.inspect(ByteArray(70_000)).valid)
        assertFalse(Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2(extraConfigurations = true)).valid)
        assertFalse(Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2().copyOf(12)).valid)
    }

    @Test fun nonPcmFormatIsNotOfferedAsPlayback() {
        val result = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2(formatType = 2))
        assertTrue(result.valid)
        assertTrue(result.alternates.isEmpty())
    }

    @Test fun writeOnlyClockCannotBeSelectedForNegotiation() {
        val result = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2(clockControls = 2))
        assertTrue(result.valid)
        assertFalse(result.clocks.getValue(5).frequencyControlReadable)
        assertNull(Wave2UsbExclusiveProfilePolicy.selectUac2(result,
            Wave2UsbDescriptors.request()))
    }

    @Test fun readOnlyClockCannotBeConfigured() {
        val result = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2(clockControls = 1))
        assertTrue(result.valid)
        assertTrue(result.clocks.getValue(5).frequencyControlReadable)
        val port = FakeUsbControl(currentRate = 44_100)
        val configure = Wave2Uac2ClockControl.configure(port, result.clocks.getValue(5), 0, 48_000,
            listOf(Wave2Uac2ClockControl.RateRange(44_100, 96_000, 100)))
        assertTrue(configure is Wave2Uac2ClockControl.ConfigureResult.Rejected)
        assertTrue(port.clockSets.isEmpty())
    }

    @Test fun clockRangeAndReadbackAreBoundedAndExact() {
        val port = FakeUsbControl(currentRate = 44_100)
        val ranges = Wave2Uac2ClockControl.readRanges(port, 5, 0)
        assertTrue(ranges is Wave2Uac2ClockControl.RangeResult.Available)
        val range = (ranges as Wave2Uac2ClockControl.RangeResult.Available).ranges.single()
        assertTrue(range.supports(48_000))
        assertFalse(range.supports(48_050))
        val clock = Wave2Uac2Topology.ClockSource(5, 3, 3)
        val confirmed = Wave2Uac2ClockControl.configure(port, clock, 0, 48_000, listOf(range))
        assertEquals(Wave2Uac2ClockControl.ConfigureResult.ConfirmedReadback(48_000), confirmed)
        assertEquals(listOf(48_000), port.clockSets)
        assertEquals(48_000, port.currentRate)
    }

    @Test fun unreadableRangeCountOrInvalidRangeIsRejected() {
        val zero = Wave2Uac2ClockControl.readRanges(FakeUsbControl(rangeCount = 0), 5, 0)
        assertEquals(Wave2Uac2ClockControl.RangeResult.Rejected("unbounded clock subrange count"), zero)
        val huge = Wave2Uac2ClockControl.readRanges(FakeUsbControl(rangeCount = 33), 5, 0)
        assertEquals(Wave2Uac2ClockControl.RangeResult.Rejected("unbounded clock subrange count"), huge)
        val belowFloor = Wave2Uac2ClockControl.readRanges(FakeUsbControl(rangeMinimum = 4_000), 5, 0)
        assertEquals(Wave2Uac2ClockControl.RangeResult.Rejected("invalid sample rate range"), belowFloor)
    }

    @Test fun readbackMismatchRejectsAndRestoresPreviousRate() {
        val port = FakeUsbControl(currentRate = 44_100, honorRateWrite = false)
        val clock = Wave2Uac2Topology.ClockSource(5, 3, 3)
        val result = Wave2Uac2ClockControl.configure(port, clock, 0, 48_000,
            listOf(Wave2Uac2ClockControl.RateRange(44_100, 96_000, 100)))
        assertEquals(Wave2Uac2ClockControl.ConfigureResult.Rejected(
            "clock readback mismatch; rollback attempted"), result)
        // First SET requests 48000, the rollback SET must restore the prior 44100.
        assertEquals(listOf(48_000, 44_100), port.clockSets)
    }

    @Test fun alreadyCurrentRateIsConfirmedWithoutWriting() {
        val port = FakeUsbControl(currentRate = 48_000)
        val clock = Wave2Uac2Topology.ClockSource(5, 3, 3)
        val result = Wave2Uac2ClockControl.configure(port, clock, 0, 48_000,
            listOf(Wave2Uac2ClockControl.RateRange(44_100, 96_000, 100)))
        assertEquals(Wave2Uac2ClockControl.ConfigureResult.ConfirmedReadback(48_000), result)
        assertTrue(port.clockSets.isEmpty())
    }

    @Test fun rateOutsideObservedRangesIsRejectedWithoutWrite() {
        val port = FakeUsbControl(currentRate = 44_100)
        val clock = Wave2Uac2Topology.ClockSource(5, 3, 3)
        val result = Wave2Uac2ClockControl.configure(port, clock, 0, 192_000,
            listOf(Wave2Uac2ClockControl.RateRange(44_100, 96_000, 100)))
        assertTrue(result is Wave2Uac2ClockControl.ConfigureResult.Rejected)
        assertTrue(port.clockSets.isEmpty())
    }
}
