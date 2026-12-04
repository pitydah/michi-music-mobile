package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2R4UsbHostClassifierTest {
    private fun intf(subclass: Int, protocol: Int, type: Int, direction: Int) =
        Wave2UsbHostInterfaceFacts(1, subclass, protocol, 1,
            listOf(Wave2UsbHostEndpointFacts(type, direction)))

    @Test fun uac2IsoOutIsCandidateNotCertificate() {
        val result = Wave2UsbHostClassifier.classify(listOf(intf(2, 0x20, 1, 0)))
        assertTrue(result.advertisesUac2Protocol)
        assertTrue(result.hasIsoOutCandidate)
        assertEquals(1, result.isochronousOutputEndpoints)
        assertTrue(Wave2UsbHostDeviceEvidence(0x1234, 0xabcd, false, result).summary.contains("permiso"))
        assertTrue(Wave2UsbHostDeviceEvidence(0x1234, 0xabcd, true, result).summary.contains("sin negociación"))
    }

    @Test fun playbackCannotBeInferredFromOtherUsbEndpoints() {
        val result = Wave2UsbHostClassifier.classify(listOf(intf(2, 0x20, 2, 0), intf(2, 0x20, 1, 1)))
        assertFalse(result.hasIsoOutCandidate)
        assertEquals(2, result.audioStreamingAlternates)
    }

    @Test fun audioControlIsNotAudioStreaming() {
        val result = Wave2UsbHostClassifier.classify(listOf(intf(1, 0x20, 1, 0)))
        assertFalse(result.shouldInvestigate)
        assertEquals(0, result.audioStreamingAlternates)
    }

    @Test fun normalKeyboardNeverBecomesDac() {
        val hid = Wave2UsbHostInterfaceFacts(3, 1, 0, 0, listOf(Wave2UsbHostEndpointFacts(1, 0)))
        assertFalse(Wave2UsbHostClassifier.classify(listOf(hid)).hasIsoOutCandidate)
    }

    @Test fun noInterfaceDoesNotClaimHardwareCompatibility() {
        val snapshot = Wave2UsbHostSnapshot(true, listOf(Wave2UsbHostDeviceEvidence(1, 2, false,
            Wave2UsbHostClassifier.classify(emptyList()))))
        assertTrue(snapshot.audioCandidates.isEmpty())
    }

    @Test fun legacyUac1IsCandidateWithoutUac2Protocol() {
        val result = Wave2UsbHostClassifier.classify(listOf(intf(2, 0, 1, 0)))
        assertTrue(result.hasIsoOutCandidate)
        assertFalse(result.advertisesUac2Protocol)
    }

    @Test fun malformedOrOversizedDescriptorListIsBounded() {
        val zero = Wave2UsbHostInterfaceFacts(1, 2, 0, 1, emptyList())
        val populated = intf(2, 0x20, 1, 0)
        assertFalse(Wave2UsbHostClassifier.classify(List(64) { zero } + populated).hasIsoOutCandidate)
        assertEquals(32, Wave2UsbHostClassifier.classify(listOf(zero.copy(endpoints = List(100) {
            Wave2UsbHostEndpointFacts(1, 0)
        }))).isochronousOutputEndpoints)
    }
}
