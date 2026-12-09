package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2R2CodecAndWirelessTest {
    @Test fun flacKeepsPlatformAsFirstChoice() {
        val decision = Wave2CodecCapabilityPolicy.decide(".FLAC")
        assertEquals(Wave2DecodeRoute.ANDROID_PLATFORM_FIRST, decision.plannedRoute)
        assertTrue(decision.platformCandidateAvailable)
    }

    @Test fun alacIsNotMistakenForEveryM4aFile() {
        assertEquals(Wave2DecodeRoute.ANDROID_PLATFORM_FIRST,
            Wave2CodecCapabilityPolicy.decide("M4A").plannedRoute)
        assertFalse(Wave2CodecCapabilityPolicy.decide("alac").platformCandidateAvailable)
    }

    @Test fun aiffRequiresExtractionValidation() {
        assertEquals(Wave2DecodeRoute.NEEDS_EXTRACTOR_AND_DECODER_VALIDATION,
            Wave2CodecCapabilityPolicy.decide("aiff").plannedRoute)
    }

    @Test fun excludesMqaAndMobileDsd() {
        for (ext in listOf("mqa", "dsf", "dff", "dop")) {
            assertEquals(Wave2DecodeRoute.OUT_OF_SCOPE,
                Wave2CodecCapabilityPolicy.decide(ext).plannedRoute)
        }
    }

    @Test fun oggContainerDoesNotProveOpus() {
        assertTrue(Wave2CodecCapabilityPolicy.decide("ogg").note.contains("no prueba"))
    }

    @Test fun cannotInventLdacFromA2dpRoute() {
        val observed = Wave2WirelessSignalPolicy.describe(true,
            Wave2WirelessSignalObservation(Wave2WirelessTransport.A2DP, true))
        assertTrue(observed.isBluetoothRoute)
        assertTrue(observed.codecLabel.contains("no observable"))
        assertFalse(observed.isCodecVerified)
    }

    @Test fun userDeclaredCodecCannotBecomeObserved() {
        val described = Wave2WirelessSignalPolicy.describe(true,
            Wave2WirelessSignalObservation(Wave2WirelessTransport.A2DP, true, "LDAC", Wave2CodecEvidence.USER_DECLARED))
        assertFalse(described.isCodecVerified)
        assertFalse(described.codecLabel.contains("LDAC"))
    }

    @Test fun leAudioRouteDoesNotImplyLc3Negotiation() {
        val observed = Wave2WirelessSignalPolicy.describe(true,
            Wave2WirelessSignalObservation(Wave2WirelessTransport.LE_AUDIO, true))
        assertTrue(observed.routeLabel.contains("LE Audio"))
        assertFalse(observed.codecLabel.contains("LC3"))
    }

    @Test fun remoteHostMustNotInheritLocalCodec() {
        val observed = Wave2WirelessSignalPolicy.describe(false,
            Wave2WirelessSignalObservation(Wave2WirelessTransport.A2DP, true, "LDAC", Wave2CodecEvidence.EXTERNAL_MEASURED))
        assertEquals("No observado", observed.codecLabel)
        assertFalse(observed.isBluetoothRoute)
    }

    @Test fun detectedButNotConfirmedRouteIsUnknown() {
        val observed = Wave2WirelessSignalPolicy.describe(true,
            Wave2WirelessSignalObservation(Wave2WirelessTransport.A2DP, false))
        assertEquals("Ruta no confirmada", observed.routeLabel)
        assertFalse(observed.isBluetoothRoute)
    }

    @Test fun systemReportIsObservedNotExternallyVerified() {
        val result = Wave2WirelessSignalPolicy.describe(true,
            Wave2WirelessSignalObservation(Wave2WirelessTransport.A2DP, true, "AAC", Wave2CodecEvidence.SYSTEM_NEGOTIATED))
        assertEquals("AAC", result.codecLabel)
        assertFalse(result.isCodecVerified)
    }

    @Test fun measuredCodecDoesNotImplyBitPerfect() {
        val result = Wave2WirelessSignalPolicy.describe(true,
            Wave2WirelessSignalObservation(Wave2WirelessTransport.A2DP, true, "LDAC", Wave2CodecEvidence.EXTERNAL_MEASURED))
        assertTrue(result.isCodecVerified)
        assertTrue(result.confidenceNote.contains("no demuestra bit-perfect"))
    }

    @Test fun nonBluetoothRouteMustNotShowCodec() {
        val result = Wave2WirelessSignalPolicy.describe(true,
            Wave2WirelessSignalObservation(Wave2WirelessTransport.NON_BLUETOOTH, true))
        assertEquals("No aplica", result.codecLabel)
    }

    @Test fun malformedCodecLabelRejected() {
        val label = "A".repeat(35)
        val result = Wave2WirelessSignalPolicy.describe(true,
            Wave2WirelessSignalObservation(Wave2WirelessTransport.A2DP, true, label, Wave2CodecEvidence.SYSTEM_NEGOTIATED))
        assertFalse(result.codecLabel == label)
    }
}
