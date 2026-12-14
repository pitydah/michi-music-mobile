package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** USB06: claim lease, rollback and a provable close. */
class Wave2Usb06LeaseRollbackTest {
    private fun topology() = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2())

    @Test fun prepareAcquiresOneClaimAfterReleasingTheStaleSession() {
        val host = FakeUsbHost(controlPort = FakeUsbControl())
        val iso = FakeUsbIso()
        val engine = Wave2UsbExclusiveEngine(host, iso)
        assertEquals(Wave2UsbExclusivePhase.PREPARED,
            engine.prepare(Wave2UsbDescriptors.request(), topology()).phase)
        assertEquals(1, host.claims)
        assertEquals(1, host.releases) // the pre-prepare shutdown
        assertTrue(iso.begun)
    }

    @Test fun pcmLeaseCanOnlyBeBoundOncePerPreparedSession() {
        val engine = Wave2UsbExclusiveEngine(FakeUsbHost(controlPort = FakeUsbControl()), FakeUsbIso())
        engine.prepare(Wave2UsbDescriptors.request(), topology())
        val token = engine.bindPcmLease()
        assertTrue(engine.ownsPcmLease(token))
        try {
            engine.bindPcmLease()
            fail("a second PCM port must not bind the same lease")
        } catch (_: IllegalStateException) { }
    }

    @Test fun cleanCloseConfirmsCleanupAndReturnsToClosed() {
        val host = FakeUsbHost(controlPort = FakeUsbControl())
        val iso = FakeUsbIso()
        val engine = Wave2UsbExclusiveEngine(host, iso)
        engine.prepare(Wave2UsbDescriptors.request(), topology())
        val token = engine.bindPcmLease()
        engine.shutdown()
        assertTrue(token.cleanupConfirmed)
        assertEquals(Wave2UsbExclusivePhase.CLOSED, engine.state.phase)
        assertTrue(iso.stopped >= 1)
        assertEquals(2, host.releases)
    }

    @Test fun unconfirmedPlatformCleanupBlocksANewClaim() {
        val host = FakeUsbHost(controlPort = FakeUsbControl())
        val engine = Wave2UsbExclusiveEngine(host, FakeUsbIso())
        engine.prepare(Wave2UsbDescriptors.request(), topology())
        val token = engine.bindPcmLease()
        host.cleanupPending = true
        engine.shutdown()
        assertFalse(token.cleanupConfirmed)
        assertEquals(Wave2UsbExclusivePhase.FAILED, engine.state.phase)
        assertEquals("USB cleanup incomplete; new claim blocked", engine.state.reason)
    }

    @Test fun throwingReleaseIsAFailedCloseNotAnException() {
        val host = FakeUsbHost(controlPort = FakeUsbControl())
        val engine = Wave2UsbExclusiveEngine(host, FakeUsbIso())
        engine.prepare(Wave2UsbDescriptors.request(), topology())
        val token = engine.bindPcmLease()
        host.releaseThrows = true
        engine.shutdown()
        assertFalse(token.cleanupConfirmed)
        assertEquals(Wave2UsbExclusivePhase.FAILED, engine.state.phase)
    }

    @Test fun missingPermissionRejectsWithoutStartingNativeTransportAndRollsBack() {
        val host = FakeUsbHost(permission = false)
        val iso = FakeUsbIso()
        val engine = Wave2UsbExclusiveEngine(host, iso)
        val state = engine.prepare(Wave2UsbDescriptors.request(), topology())
        assertEquals(Wave2UsbExclusivePhase.REJECTED, state.phase)
        assertEquals("USB permission missing or device detached", state.reason)
        assertFalse(iso.begun)
        assertTrue(host.releases >= 1)
        assertTrue(host.claims == 0)
    }

    @Test fun failedClaimDoesNotBeginTransportOrRetainLease() {
        val host = FakeUsbHost(controlPort = FakeUsbControl(), claimResult = false)
        val iso = FakeUsbIso()
        val engine = Wave2UsbExclusiveEngine(host, iso)
        val state = engine.prepare(Wave2UsbDescriptors.request(), topology())
        assertEquals(Wave2UsbExclusivePhase.REJECTED, state.phase)
        assertEquals("USB interface cannot be claimed without force", state.reason)
        assertFalse(iso.begun)
        assertEquals(1, host.claims)
        assertTrue(host.releases >= 1)
    }

    @Test fun unconfirmedClockReadbackRollsBackTheClaimAndTheBearerPort() {
        val host = FakeUsbHost(controlPort = FakeUsbControl(currentRate = 44_100, honorRateWrite = false))
        val iso = FakeUsbIso()
        val engine = Wave2UsbExclusiveEngine(host, iso)
        val state = engine.prepare(Wave2UsbDescriptors.request(), topology())
        assertEquals(Wave2UsbExclusivePhase.REJECTED, state.phase)
        assertFalse(iso.begun)
        assertTrue(host.releases >= 1)
        assertNull(state.deviceKey)
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)
    }

    @Test fun mismatchedDecodedPcmRejectsAndClosesTheLease() {
        val host = FakeUsbHost(controlPort = FakeUsbControl())
        val iso = FakeUsbIso()
        val engine = Wave2UsbExclusiveEngine(host, iso)
        engine.prepare(Wave2UsbDescriptors.request(), topology())
        val accepted = engine.submitExactDecodedPcm(ByteArray(288), 0, 288, "usb:test", 4L,
            Wave2UsbPcmInputContract(44_100, 2, Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0))
        assertFalse(accepted.accepted)
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)
        assertEquals("decoded PCM differs from the exclusive transport contract", engine.state.reason)
        assertTrue(iso.stopped >= 1)
    }

    @Test fun exactDecodedPcmIsAcceptedOnlyInsideThePreparedLease() {
        var now = 0L
        val iso = FakeUsbIso()
        iso.feedbackObservation = { ((1L shl 32) or 786_432L) to now }
        val host = FakeUsbHost(controlPort = FakeUsbControl())
        val engine = Wave2UsbExclusiveEngine(host, iso) { now }
        engine.prepare(Wave2UsbDescriptors.request(), topology())
        val source = Wave2UsbPcmInputContract(48_000, 2,
            Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0)
        val accepted = engine.submitExactDecodedPcm(ByteArray(288), 0, 288, "usb:test", 4L, source)
        assertTrue(accepted.accepted)
        val token = engine.bindPcmLease()
        assertTrue(engine.ownsPcmLease(token))
    }

    @Test fun sealingInputIsOwnedOnceAndRejectsAForeignDevice() {
        val engine = Wave2UsbExclusiveEngine(FakeUsbHost(controlPort = FakeUsbControl()), FakeUsbIso())
        engine.prepare(Wave2UsbDescriptors.request(), topology())
        assertTrue(engine.sealPcmInput("usb:test", 4L))
        assertTrue(engine.sealPcmInput("usb:test", 4L))
        val other = Wave2UsbExclusiveEngine(FakeUsbHost(controlPort = FakeUsbControl()), FakeUsbIso())
        other.prepare(Wave2UsbDescriptors.request(), topology())
        assertFalse(other.sealPcmInput("other", 4L))
        // A foreign identity receives no authority; the real session is not torn down.
        assertEquals(Wave2UsbExclusivePhase.PREPARED, other.state.phase)
    }
}
