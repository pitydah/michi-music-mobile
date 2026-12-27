package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.SignalEvidenceType
import org.michimusic.core.models.SignalFormat

class SignalTruthFourAxisProjectorTest {
    private fun stage(
        id: String,
        type: SignalEvidenceType,
        effectiveTransformation: Boolean = false,
        flowAccredited: Boolean = type == SignalEvidenceType.OBSERVED,
    ): SignalStageUi = SignalStageUi(
        stableId = id,
        branchId = id.substringBefore(':'),
        label = id.substringAfter(':'),
        summary = "",
        evidenceType = type,
        origin = "local_phone",
        freshnessMs = 100L,
        effectiveTransformation = effectiveTransformation,
        flowAccredited = flowAccredited,
    )
    private fun graph(dest: SignalDestination, vararg stages: SignalStageUi): SignalGraphUi =
        SignalGraphUi("session/occurrence", dest, stages.toList(), emptyList())

    private fun observation(decodedHz: Int, outputHz: Int) = AudioSignalObservation(
        sourceFormat = SignalFormat("audio/flac", 24, 96000, 2),
        decodedFormat = SignalFormat("pcm_s24le", 24, decodedHz, 2),
        outputConfig = SignalFormat("AudioTrack_PCM", 24, outputHz, 2),
        decodedObservedAtMs = 200L,
        outputObservedAtMs = 220L,
    )

    @Test fun differentSampleRatesDoNotClaimWhoResampled() {
        val s = SignalTruthFourAxisProjector.project(observation(96000, 48000),
            graph(SignalDestination.LOCAL,
                stage("main:source", SignalEvidenceType.DECLARED),
                stage("main:audio-track", SignalEvidenceType.OBSERVED),
                stage("main:route", SignalEvidenceType.OBSERVED)))
        assertEquals(SignalEvidenceType.OBSERVED, s.conversion.evidence)
        assertTrue(s.conversion.value.contains("96 → 48 kHz"))
        assertTrue(s.conversion.value.contains("causa no atribuida"))
        assertTrue(s.boundary.caveat.contains("DAC físico"))
        assertFalse(s.boundary.value.contains("bit-perfect", ignoreCase = true))
    }

    @Test fun sameRatesDoNotMeanBitPerfect() {
        val s = SignalTruthFourAxisProjector.project(observation(44100, 44100),
            graph(SignalDestination.LOCAL,
                stage("main:source", SignalEvidenceType.DECLARED),
                stage("main:audio-track", SignalEvidenceType.OBSERVED)))
        assertTrue(s.conversion.value.contains("44,1 kHz"))
        assertTrue(s.conversion.caveat.contains("no identidad de bits"))
        assertTrue(s.boundary.caveat.contains("DAC físico"))
    }

    @Test fun configuredDspIsNotReportedAsApplied() {
        val s = SignalTruthFourAxisProjector.project(observation(48000, 48000),
            graph(SignalDestination.LOCAL, stage("main:source", SignalEvidenceType.DECLARED),
                stage("main:replaygain", SignalEvidenceType.CONFIGURED),
                stage("main:peq", SignalEvidenceType.CONFIGURED)))
        assertEquals(SignalEvidenceType.CONFIGURED, s.processing.evidence)
        assertTrue(s.processing.value.contains("no confirmado"))
    }

    @Test fun appliedPcmReceiptIsLocalOnlyIncludingNewMegaWaveStages() {
        val s = SignalTruthFourAxisProjector.project(observation(96000, 96000),
            graph(SignalDestination.LOCAL,
                stage("main:replaygain", SignalEvidenceType.OBSERVED, effectiveTransformation = true),
                stage("main:peq", SignalEvidenceType.OBSERVED, effectiveTransformation = true),
                stage("main:crossfeed", SignalEvidenceType.OBSERVED, effectiveTransformation = true),
                stage("main:src", SignalEvidenceType.OBSERVED, effectiveTransformation = true)))
        assertEquals(SignalEvidenceType.OBSERVED, s.processing.evidence)
        assertTrue(s.processing.value.contains("crossfeed"))
        assertTrue(s.processing.value.contains("src"))
    }

    @Test fun appliedPcmReceiptIsLocalOnly() {
        val s = SignalTruthFourAxisProjector.project(observation(96000, 96000),
            graph(SignalDestination.LOCAL,
                stage("main:replaygain", SignalEvidenceType.OBSERVED, effectiveTransformation = true),
                stage("main:peq", SignalEvidenceType.OBSERVED, effectiveTransformation = true)))
        assertEquals(SignalEvidenceType.OBSERVED, s.processing.evidence)
        assertTrue(s.processing.value.contains("PCM procesado"))
        assertTrue(s.processing.caveat.contains("no en AudioTrack ni DAC"))
    }

    @Test fun remoteRtpDoesNotInheritLocalPeqOrClaimReceiverDelivery() {
        val s = SignalTruthFourAxisProjector.project(observation(96000, 96000),
            graph(SignalDestination.MICHI_STREAM,
                stage("main:replaygain", SignalEvidenceType.OBSERVED),
                stage("main:peq", SignalEvidenceType.OBSERVED),
                stage("rtp:rtp", SignalEvidenceType.OBSERVED),
                stage("rtp:remote-receiver", SignalEvidenceType.UNKNOWN)))
        assertFalse(s.processing.value.contains("peq"))
        assertEquals("UDP enviado desde el teléfono", s.boundary.value)
        assertTrue(s.boundary.caveat.contains("Recepción"))
        assertEquals(SignalEvidenceType.UNKNOWN, s.conversion.evidence)
    }

    @Test fun remoteHostNeverUsesPhoneAudioTrackEvidence() {
        val s = SignalTruthFourAxisProjector.project(observation(96000, 96000),
            graph(SignalDestination.REMOTE_HOST,
                stage("main:audio-track", SignalEvidenceType.OBSERVED),
                stage("main:route", SignalEvidenceType.OBSERVED)))
        assertEquals(SignalEvidenceType.UNKNOWN, s.processing.evidence)
        assertEquals(SignalEvidenceType.UNKNOWN, s.conversion.evidence)
        assertEquals(SignalEvidenceType.UNKNOWN, s.boundary.evidence)
    }

    @Test fun observedUsbfsTransportIsTheLocalBoundaryWithoutClaimingPhysicalDac() {
        val s = SignalTruthFourAxisProjector.project(observation(48000, 48000),
            graph(SignalDestination.LOCAL,
                stage("main:source", SignalEvidenceType.DECLARED),
                stage("main:usbfs-transport", SignalEvidenceType.OBSERVED)))
        assertEquals("Salida USBFS observada en el host", s.boundary.value)
        assertEquals(SignalEvidenceType.OBSERVED, s.boundary.evidence)
        assertTrue(s.boundary.caveat.contains("DAC físico"))
    }

    @Test fun declaredSourceGraphIsNotReportedAsMissingWithoutLocalFormat() {
        val remoteNode = SignalStageUi(
            stableId = "main:source", branchId = "main", label = "Archivo / fuente",
            summary = "flac · 96 kHz · 24 bit", evidenceType = SignalEvidenceType.DECLARED,
            origin = "remote_host", freshnessMs = 0L,
        )
        val s = SignalTruthFourAxisProjector.project(
            AudioSignalObservation(),
            graph(SignalDestination.REMOTE_HOST, remoteNode),
        )
        assertEquals("flac · 96 kHz · 24 bit", s.source.value)
        assertEquals(SignalEvidenceType.DECLARED, s.source.evidence)
    }

    @Test fun absentFormatAndRouteStayUnknown() {
        val s = SignalTruthFourAxisProjector.project(AudioSignalObservation(),
            graph(SignalDestination.LOCAL, stage("main:source", SignalEvidenceType.UNKNOWN)))
        assertEquals(SignalEvidenceType.UNKNOWN, s.source.evidence)
        assertEquals(SignalEvidenceType.UNKNOWN, s.conversion.evidence)
        assertEquals(SignalEvidenceType.UNKNOWN, s.boundary.evidence)
    }

    @Test fun lowSampleRatesAndDisplayUnitsNormalizeCleanlyWithoutSplitting() {
        val s = SignalTruthFourAxisProjector.project(observation(8000, 8000),
            graph(SignalDestination.LOCAL,
                stage("main:source", SignalEvidenceType.DECLARED),
                stage("main:audio-track", SignalEvidenceType.OBSERVED)))
        assertEquals("8 kHz hasta entrada de AudioTrack", s.conversion.value)
        assertEquals("8 kHz", formatSignalRateKhz(8000))
        assertEquals("44,1 kHz", formatSignalRateKhz(44100))
        assertEquals("96 → 48 kHz", formatSignalRateRange(96000, 48000))
        assertEquals("MP3 · 44,1\u00A0kHz · 320\u00A0kb/\u2060s", formatSignalDisplayUnits("MP3 · 44,1 kHz · 320 kb/s"))
        assertEquals("8\u00A0kHz hasta entrada", formatSignalDisplayUnits("8000 Hz hasta entrada"))
        assertEquals("96 → 48\u00A0kHz", formatSignalDisplayUnits("96000 → 48000 Hz"))
        // ST-UI-LOW-02: RTL isolation wraps compound numeric specs with LRI/PDI while preserving LTR output.
        assertEquals("48\u00A0kHz · 2 canales · 24\u00A0bits", formatSignalDisplayUnitsForDirection("48 kHz · 2 canales · 24 bits", isRtl = false))
        val rtl = formatSignalDisplayUnitsForDirection("48 kHz · 2 canales · 24 bits", isRtl = true)
        assertTrue("Expected LRI/PDI isolation in RTL: $rtl", rtl.startsWith("\u2066") && rtl.endsWith("\u2069"))
    }
}
