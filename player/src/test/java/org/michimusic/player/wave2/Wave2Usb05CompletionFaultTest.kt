package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** USB05: USBFS ring completion receipts and terminal fault propagation. */
class Wave2Usb05CompletionFaultTest {
    private fun prepared(): Pair<Wave2UsbExclusiveEngine, FakeUsbIso> {
        val topology = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2())
        val iso = FakeUsbIso()
        val engine = Wave2UsbExclusiveEngine(FakeUsbHost(controlPort = FakeUsbControl()), iso)
        assertEquals(Wave2UsbExclusivePhase.PREPARED,
            engine.prepare(Wave2UsbDescriptors.request(), topology).phase)
        return engine to iso
    }

    @Test fun completedWireBytesAndClockReceiptAreForwardedWithAuthority() {
        val (engine, iso) = prepared()
        iso.completed = 576L
        iso.receipt = Wave2UsbHostClockReceipt(576, 576, 1_000L, 0, 2_000L)
        assertEquals(576L, engine.completedPcmBytes("usb:test", 4L))
        assertEquals(Wave2UsbHostClockReceipt(576, 576, 1_000L, 0, 2_000L),
            engine.clockReceipt("usb:test", 4L))
        assertEquals(Wave2UsbExclusivePhase.PREPARED, engine.state.phase)
    }

    @Test fun absentCompletionReceiptClosesTheSession() {
        val (engine, iso) = prepared()
        iso.completed = -1L
        assertNull(engine.completedPcmBytes("usb:test", 4L))
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)
        assertEquals("USB completion receipt missing or authority revoked", engine.state.reason)
    }

    @Test fun terminalNativeFaultIsNeverReportedAsSuccess() {
        val (engine, iso) = prepared()
        iso.completed = 576L
        iso.receipt = Wave2UsbHostClockReceipt(576, 576, 1_000L, 0, 2_000L)
        iso.fault = "USBFS ring reaped a terminal error"
        assertNull(engine.completedPcmBytes("usb:test", 4L))
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)
        assertEquals("USBFS ring reaped a terminal error", engine.state.reason)
    }

    @Test fun staleDeviceOrEpochCannotReadAnotherSessionCompletion() {
        val (engine, iso) = prepared()
        iso.completed = 576L
        assertNull(engine.completedPcmBytes("other", 4L))
        assertNull(engine.completedPcmBytes("usb:test", 5L))
        assertEquals(Wave2UsbExclusivePhase.PREPARED, engine.state.phase)
    }

    @Test fun detachClosesTheLeaseAndRevokesCompletion() {
        val (engine, iso) = prepared()
        iso.completed = 576L
        engine.onDetached("usb:test")
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)
        assertNull(engine.completedPcmBytes("usb:test", 4L))
    }

    @Test fun terminalLedgerRequiresAnExactPartition() {
        val raw = longArrayOf(600, 300, 60, 240, 0, 300, 1, 300, 60, 60, 180)
        val receipt = Wave2UsbNativeTerminalReceipt.parse(raw, 6)
        assertNotNull(receipt)
        receipt!!
        assertEquals(600L, receipt.submittedWireBytes)
        assertEquals(300L, receipt.fullCompletionWireBytes)
        assertEquals(60L, receipt.zeroCancellationWireBytes)
        assertEquals(240L, receipt.otherReapedWireBytes)
        assertEquals(0L, receipt.unreapedWireBytes)
        assertEquals(300L, receipt.contiguousWireBytes)
        assertTrue(receipt.cleanupConfirmed)
    }

    @Test fun ledgerRejectsMisalignedUnbalancedOrDirtyReceipts() {
        assertNull(Wave2UsbNativeTerminalReceipt.parse(null, 6))
        assertNull(Wave2UsbNativeTerminalReceipt.parse(longArrayOf(600, 300, 60, 240, 0, 300), 6))
        assertNull(Wave2UsbNativeTerminalReceipt.parse(
            longArrayOf(600, 301, 60, 239, 0, 300, 1, 300, 60, 60, 180), 6))
        assertNull(Wave2UsbNativeTerminalReceipt.parse(
            longArrayOf(600, 300, 60, 240, 1, 300, 1, 300, 60, 59, 180), 6))
        assertNull(Wave2UsbNativeTerminalReceipt.parse(
            longArrayOf(600, 300, 60, 240, 0, 301, 1, 300, 60, 60, 180), 6))
        assertNull(Wave2UsbNativeTerminalReceipt.parse(
            longArrayOf(600, 300, 60, 240, 0, 300, 2, 300, 60, 60, 180), 6))
        assertNull(Wave2UsbNativeTerminalReceipt.parse(
            longArrayOf(600, 300, 60, 240, 0, 300, 1, 300, 60, 60, 179), 6))
    }

    @Test fun shutdownCapturesTheTerminalNativeReceiptOnTheLease() {
        val (engine, iso) = prepared()
        val token = engine.bindPcmLease()
        val raw = Wave2UsbNativeTerminalReceipt.parse(
            longArrayOf(600, 300, 60, 240, 0, 300, 1, 300, 60, 60, 180), 6)!!
        iso.nativeReceipt = raw
        engine.shutdown()
        assertEquals(raw, token.nativeTerminalReceipt)
        assertTrue(token.cleanupConfirmed)
        assertEquals(Wave2UsbExclusivePhase.CLOSED, engine.state.phase)
    }

    @Test fun failedNativeStopCannotMintACleanTerminalReceipt() {
        val topology = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2())
        val iso = FakeUsbIso()
        val engine = Wave2UsbExclusiveEngine(FakeUsbHost(controlPort = FakeUsbControl()), iso)
        engine.prepare(Wave2UsbDescriptors.request(), topology)
        val token = engine.bindPcmLease()
        iso.stopThrows = true
        iso.nativeReceipt = Wave2UsbNativeTerminalReceipt.parse(
            longArrayOf(600, 300, 60, 240, 0, 300, 1, 300, 60, 60, 180), 6)
        engine.shutdown()
        assertNull(token.nativeTerminalReceipt)
        assertFalse(token.cleanupConfirmed)
        assertEquals(Wave2UsbExclusivePhase.FAILED, engine.state.phase)
    }
}
