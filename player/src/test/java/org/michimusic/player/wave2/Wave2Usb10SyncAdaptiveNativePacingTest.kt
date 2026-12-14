package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * USB10: SYNC/ADAPTIVE endpoints must be paced by the *native* rational scheduler,
 * not only by the JVM packet planner. The engine may prepare such an endpoint only
 * when the transport exposes `supportsFixedRateScheduling`, and it must arm that
 * native scheduler exactly once before accepting PCM. The companion native harness
 * (`test_usbfs_ring.cpp#host-paced`) proves the ring owns the integer phase.
 */
class Wave2Usb10SyncAdaptiveNativePacingTest {
    private val adaptive = 0x09 // ISO (0x01) + adaptive (0x08)
    private val synchronous = 0x0D // ISO (0x01) + synchronous (0x0C)

    private fun topology(mode: Int) = Wave2Uac2Topology.inspect(
        Wave2UsbDescriptors.uac2(outAttributes = mode, includeFeedback = false, packetBytes = 288))

    private fun prepare(mode: Int, fixedSupported: Boolean):
        Triple<Wave2UsbExclusiveEngine, FakeUsbIso, Wave2UsbExclusiveState> {
        val iso = FakeUsbIso(interval = 1000, speed = 2, fixedSupported = fixedSupported)
        val engine = Wave2UsbExclusiveEngine(FakeUsbHost(controlPort = FakeUsbControl()), iso)
        val state = engine.prepare(Wave2UsbDescriptors.request(interval = 1000), topology(mode))
        return Triple(engine, iso, state)
    }

    @Test fun adaptiveEndpointRejectsWithoutTheNativeFixedRatePacer() {
        val (_, iso, state) = prepare(adaptive, fixedSupported = false)
        assertEquals(Wave2UsbExclusivePhase.REJECTED, state.phase)
        assertTrue(state.reason.orEmpty().contains("validated transport"))
        assertEquals(0, iso.fixedConfigured)
        assertFalse(iso.begun)
    }

    @Test fun adaptiveEndpointIsPacedByTheNativeScheduler() {
        val (engine, iso, state) = prepare(adaptive, fixedSupported = true)
        assertEquals(Wave2UsbExclusivePhase.PREPARED, state.phase)
        assertEquals(1, iso.fixedConfigured)
        val accepted = engine.submitExactDecodedPcm(
            ByteArray(288), 0, 288, "usb:test", 4L,
            Wave2UsbPcmInputContract(48_000, 2,
                Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0))
        assertTrue(accepted.accepted)
        assertEquals(288, iso.lastCount)
        assertEquals(1L, engine.state.packetsAcceptedByTransport)
    }

    @Test fun synchronousEndpointUsesTheSameNativeScheduler() {
        val (engine, iso, state) = prepare(synchronous, fixedSupported = true)
        assertEquals(Wave2UsbExclusivePhase.PREPARED, state.phase)
        assertEquals(1, iso.fixedConfigured)
        val accepted = engine.submitExactDecodedPcm(
            ByteArray(288), 0, 288, "usb:test", 4L,
            Wave2UsbPcmInputContract(48_000, 2,
                Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0))
        assertTrue(accepted.accepted)
        assertEquals(288, iso.lastCount)
    }

    @Test fun synchronousEndpointRejectsWithoutTheNativeFixedRatePacer() {
        val (_, iso, state) = prepare(synchronous, fixedSupported = false)
        assertEquals(Wave2UsbExclusivePhase.REJECTED, state.phase)
        assertEquals(0, iso.fixedConfigured)
    }

    @Test fun fixedPacingIsArmedOnceAndNeverMixedWithFeedback() {
        val (engine, iso, state) = prepare(adaptive, fixedSupported = true)
        assertEquals(Wave2UsbExclusivePhase.PREPARED, state.phase)
        // A second exact PCM write reuses the armed native scheduler; it is never
        // re-armed per packet and no feedback endpoint is involved.
        assertTrue(engine.submitExactDecodedPcm(ByteArray(288), 0, 288, "usb:test", 4L,
            Wave2UsbPcmInputContract(48_000, 2,
                Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0)).accepted)
        assertTrue(engine.submitExactDecodedPcm(ByteArray(288), 0, 288, "usb:test", 4L,
            Wave2UsbPcmInputContract(48_000, 2,
                Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0)).accepted)
        assertEquals(1, iso.fixedConfigured)
        assertEquals(0, iso.configuredFeedback)
    }

    @Test fun policyAndProfileAgreeWithTheProductiveEngineContract() {
        val adaptivePolicy = Wave2UsbSyncModePolicy.classify(
            UsbIsoEndpointDescriptorInfo(0x01, adaptive, 0))
        assertTrue(adaptivePolicy.supportedByCurrentNativeRing)
        assertFalse(adaptivePolicy.requiresExplicitFeedbackUrb)
        val syncPolicy = Wave2UsbSyncModePolicy.classify(
            UsbIsoEndpointDescriptorInfo(0x01, synchronous, 0))
        assertTrue(syncPolicy.supportedByCurrentNativeRing)
        val declared = topology(adaptive)
        assertTrue(declared.valid)
        val alternate = declared.alternates.single()
        assertEquals(Wave2UsbExclusiveProfilePolicy.Cadence.ADAPTIVE,
            Wave2UsbExclusiveProfilePolicy.cadence(alternate))
        val advertised = Wave2UsbExclusiveProfilePolicy.advertised(declared,
            Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1()))
        val profile = advertised.singleOrNull {
            it.cadence == Wave2UsbExclusiveProfilePolicy.Cadence.ADAPTIVE
        }
        assertNotNull(profile)
        assertEquals(2, profile!!.channels)
        assertEquals(3, profile.subslotBytes)
        assertEquals(24, profile.validBits)
        // UAC2 exposes no discrete rate list in the descriptor: negotiation must be read back.
        assertTrue(profile.rateRequiresReadback)
    }
}
